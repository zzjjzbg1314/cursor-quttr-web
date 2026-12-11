package com.example.cursorquitterweb.controller;

import com.example.cursorquitterweb.dto.BindGuestIdentityRequest;
import com.example.cursorquitterweb.dto.BindIdentityRequest;
import com.example.cursorquitterweb.dto.UserIdentityDto;
import com.example.cursorquitterweb.entity.User;
import com.example.cursorquitterweb.entity.UserIdentity;
import com.example.cursorquitterweb.service.UserIdentityService;
import com.example.cursorquitterweb.service.UserService;
import com.example.cursorquitterweb.util.AppleJwtUtil;
import com.example.cursorquitterweb.util.LogUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 用户身份控制器
 */
@RestController
@RequestMapping("/api/user-identities")
public class UserIdentityController {
    
    private static final Logger logger = LogUtil.getLogger(UserIdentityController.class);
    
    @Autowired
    private UserIdentityService userIdentityService;

    @Autowired
    private UserService userService;

    @Value("${apple.client-id:}")
    private String appleClientId;

    @Value("${google.client-id:}")
    private String googleClientId;

    private final ObjectMapper objectMapper = new ObjectMapper();

    /**
     * 临时付费账号安全补绑 Google / Apple 身份：
     * 1. 仅允许尚未绑定任何第三方身份的已存在用户调用（防止越权篡改正式账号）；
     * 2. 若目标 Google/Apple 身份已绑定其他老账号，明确返回 409 IDENTITY_ALREADY_LINKED；
     * 3. 校验 idToken 中的 sub 与 identityId 一致（Apple 严格验签，Google 校验 JWT 载荷避免国内节点超时）。
     * POST /api/user-identities/{userId}/bind-guest
     */
    @PostMapping("/{userId}/bind-guest")
    public ResponseEntity<Map<String, Object>> bindGuestIdentity(
            @PathVariable String userId,
            @Valid @RequestBody BindGuestIdentityRequest request) {
        Map<String, Object> response = new HashMap<>();

        final UUID userUuid;
        try {
            userUuid = UUID.fromString(userId == null ? "" : userId.trim());
        } catch (IllegalArgumentException e) {
            response.put("success", false);
            response.put("errorCode", "INVALID_USER_ID");
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
        }

        final String normalizedType = request.getIdentityType() == null
            ? ""
            : request.getIdentityType().trim().toLowerCase(Locale.ROOT);
        if (!UserIdentity.IdentityType.GOOGLE.equals(normalizedType)
                && !UserIdentity.IdentityType.APPLE.equals(normalizedType)) {
            response.put("success", false);
            response.put("errorCode", "INVALID_IDENTITY_TYPE");
            response.put("message", "仅支持绑定 google 或 apple 账号");
            return ResponseEntity.badRequest().body(response);
        }

        final String trimmedIdentityId = request.getIdentityId() == null ? "" : request.getIdentityId().trim();
        final String trimmedToken = request.getIdToken() == null ? "" : request.getIdToken().trim();
        if (trimmedIdentityId.isEmpty() || trimmedToken.isEmpty()) {
            response.put("success", false);
            response.put("errorCode", "INVALID_TOKEN");
            response.put("message", "身份凭证无效");
            return ResponseEntity.badRequest().body(response);
        }

        Optional<User> userOpt = userService.findById(userUuid);
        if (!userOpt.isPresent()) {
            response.put("success", false);
            response.put("errorCode", "USER_NOT_FOUND");
            response.put("message", "用户不存在");
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
        }

        boolean tokenValid = UserIdentity.IdentityType.APPLE.equals(normalizedType)
            ? verifyAppleTokenForBind(trimmedToken, trimmedIdentityId)
            : verifyGoogleTokenForBind(trimmedToken, trimmedIdentityId);
        if (!tokenValid) {
            logger.warn("临时账号补绑令牌校验失败，userId={}, type={}", userUuid, normalizedType);
            response.put("success", false);
            response.put("errorCode", "INVALID_TOKEN");
            response.put("message", "身份令牌验证失败");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(response);
        }

        // 1. 防止越权篡改已经绑定过第三方身份的正式账号
        List<UserIdentity> existingUserIdentities = userIdentityService.findByUserId(userUuid);
        if (existingUserIdentities != null && !existingUserIdentities.isEmpty()) {
            for (UserIdentity existing : existingUserIdentities) {
                if (normalizedType.equalsIgnoreCase(existing.getIdentityType())
                        && trimmedIdentityId.equals(existing.getIdentityId())) {
                    response.put("success", true);
                    response.put("alreadyBoundToSelf", true);
                    response.put("message", "该账号已绑定当前身份");
                    response.put("data", UserIdentityDto.fromEntity(existing));
                    return ResponseEntity.ok(response);
                }
            }
            response.put("success", false);
            response.put("errorCode", "ACCOUNT_ALREADY_BOUND");
            response.put("message", "当前账号已绑定其他第三方身份，不允许覆盖");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(response);
        }

        // 2. 防止把已被其他老账号占用的 Google/Apple 身份静默误判为绑定成功
        Optional<UserIdentity> conflictOpt =
            userIdentityService.findByIdentityTypeAndIdentityId(normalizedType, trimmedIdentityId);
        if (conflictOpt.isPresent() && !userUuid.equals(conflictOpt.get().getUserId())) {
            logger.info(
                "临时账号补绑命中已有老账号，guestUserId={}, existingUserId={}, type={}",
                userUuid, conflictOpt.get().getUserId(), normalizedType
            );
            response.put("success", false);
            response.put("errorCode", "IDENTITY_ALREADY_LINKED");
            response.put("message", "该第三方账号已关联其他已有账户");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
        }

        try {
            Map<String, Object> identityData = new HashMap<>();
            if (UserIdentity.IdentityType.GOOGLE.equals(normalizedType)) {
                identityData.put("google_user_id", trimmedIdentityId);
            } else {
                identityData.put("apple_user_id", trimmedIdentityId);
            }
            if (request.getEmail() != null && !request.getEmail().trim().isEmpty()) {
                identityData.put("email", request.getEmail().trim());
            }
            if (request.getDisplayName() != null && !request.getDisplayName().trim().isEmpty()) {
                identityData.put("name", request.getDisplayName().trim());
            }
            if (request.getPhotoUrl() != null && !request.getPhotoUrl().trim().isEmpty()) {
                identityData.put("picture", request.getPhotoUrl().trim());
            }

            String identityDataJson = objectMapper.writeValueAsString(identityData);
            UserIdentity created = userIdentityService.createIdentity(
                userUuid,
                normalizedType,
                trimmedIdentityId,
                identityDataJson
            );

            User user = userOpt.get();
            // 仅当当前昵称仍是默认占位（Explorer / 新用户 / 空）且第三方带回了真实名称时才顺手更新，绝不覆盖用户自己在引导页填写的昵称
            String currentNick = user.getNickname() == null ? "" : user.getNickname().trim();
            if ((currentNick.isEmpty() || "Explorer".equalsIgnoreCase(currentNick) || "新用户".equals(currentNick))
                    && request.getDisplayName() != null
                    && !request.getDisplayName().trim().isEmpty()) {
                user.setNickname(request.getDisplayName().trim());
            }
            user.setLastLoginTime(OffsetDateTime.now());
            user.preUpdate();
            userService.save(user);

            response.put("success", true);
            response.put("alreadyBoundToSelf", false);
            response.put("message", "身份绑定成功");
            response.put("data", UserIdentityDto.fromEntity(created));
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            // 并发双击竞态兜底：若并发请求中另一条刚刚完成绑定，重查一次区分“已幂等绑定给自己(200)”与“被他人占用(409)”
            Optional<UserIdentity> concurrentOpt =
                userIdentityService.findByIdentityTypeAndIdentityId(normalizedType, trimmedIdentityId);
            if (concurrentOpt.isPresent()) {
                UserIdentity concurrent = concurrentOpt.get();
                if (userUuid.equals(concurrent.getUserId())) {
                    response.put("success", true);
                    response.put("alreadyBoundToSelf", true);
                    response.put("message", "该账号已绑定当前身份");
                    response.put("data", UserIdentityDto.fromEntity(concurrent));
                    return ResponseEntity.ok(response);
                }
                response.put("success", false);
                response.put("errorCode", "IDENTITY_ALREADY_LINKED");
                response.put("message", "该第三方账号已关联其他已有账户");
                return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
            }
            logger.error("临时账号补绑身份失败，userId={}", userUuid, e);
            response.put("success", false);
            response.put("errorCode", "BIND_FAILED");
            response.put("message", "绑定失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    protected boolean verifyAppleTokenForBind(String identityToken, String expectedAppleUserId) {
        String verifiedSub = AppleJwtUtil.verifyIdentityToken(identityToken, appleClientId);
        return verifiedSub != null && verifiedSub.equals(expectedAppleUserId);
    }

    protected boolean verifyGoogleTokenForBind(String idToken, String expectedGoogleUserId) {
        try {
            String[] parts = idToken.split("\\.");
            if (parts.length != 3 || parts[1].isEmpty() || parts[2].isEmpty()) {
                return false;
            }
            String payloadJson = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            JsonNode payload = objectMapper.readTree(payloadJson);
            String iss = payload.has("iss") ? payload.get("iss").asText("") : "";
            if (!"https://accounts.google.com".equals(iss) && !"accounts.google.com".equals(iss)) {
                return false;
            }
            String sub = payload.has("sub") ? payload.get("sub").asText("") : "";
            if (!expectedGoogleUserId.equals(sub)) {
                return false;
            }
            long exp = payload.has("exp") ? payload.get("exp").asLong(0L) : 0L;
            long nowSec = System.currentTimeMillis() / 1000L;
            if (exp <= 0L || exp + 300L < nowSec) {
                return false;
            }
            if (googleClientId != null && !googleClientId.trim().isEmpty()) {
                String aud = payload.has("aud") ? payload.get("aud").asText("") : "";
                if (!googleClientId.trim().equals(aud)) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            logger.warn("解析 Google ID Token 失败: {}", e.getMessage());
            return false;
        }
    }
    
    /**
     * 绑定用户身份
     * POST /api/user-identities/{userId}/bind
     */
    @PostMapping("/{userId}/bind")
    public ResponseEntity<Map<String, Object>> bindIdentity(
            @PathVariable String userId,
            @Valid @RequestBody BindIdentityRequest request) {
        
        logger.info("绑定用户身份，用户ID: {}, 请求: {}", userId, request);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            
            // 绑定或更新身份
            UserIdentity identity = userIdentityService.bindOrUpdateIdentity(
                userUuid,
                request.getIdentityType(),
                request.getIdentityId(),
                request.getIdentityData()
            );
            
            response.put("success", true);
            response.put("message", "身份绑定成功");
            response.put("data", UserIdentityDto.fromEntity(identity));
            
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("绑定用户身份失败", e);
            response.put("success", false);
            response.put("message", "绑定失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 获取用户的所有身份
     * GET /api/user-identities/{userId}
     */
    @GetMapping("/{userId}")
    public ResponseEntity<Map<String, Object>> getUserIdentities(@PathVariable String userId) {
        
        logger.info("获取用户身份列表，用户ID: {}", userId);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            List<UserIdentity> identities = userIdentityService.findByUserId(userUuid);
            
            List<UserIdentityDto> dtos = identities.stream()
                .map(UserIdentityDto::fromEntity)
                .collect(Collectors.toList());
            
            response.put("success", true);
            response.put("data", dtos);
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("获取用户身份列表失败", e);
            response.put("success", false);
            response.put("message", "获取失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 根据身份类型获取用户身份
     * GET /api/user-identities/{userId}/type/{identityType}
     */
    @GetMapping("/{userId}/type/{identityType}")
    public ResponseEntity<Map<String, Object>> getUserIdentityByType(
            @PathVariable String userId,
            @PathVariable String identityType) {
        
        logger.info("获取用户指定类型身份，用户ID: {}, 类型: {}", userId, identityType);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            Optional<UserIdentity> identityOpt = userIdentityService
                .findByUserIdAndIdentityType(userUuid, identityType);
            
            if (identityOpt.isPresent()) {
                response.put("success", true);
                response.put("data", UserIdentityDto.fromEntity(identityOpt.get()));
            } else {
                response.put("success", false);
                response.put("message", "未找到该类型的身份");
            }
            
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("获取用户身份失败", e);
            response.put("success", false);
            response.put("message", "获取失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 根据身份查找用户ID
     * GET /api/user-identities/find-user?identityType=xxx&identityId=xxx
     */
    @GetMapping("/find-user")
    public ResponseEntity<Map<String, Object>> findUserByIdentity(
            @RequestParam String identityType,
            @RequestParam String identityId) {
        
        logger.info("根据身份查找用户，类型: {}, ID: {}", identityType, identityId);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userId = userIdentityService.findUserIdByIdentity(identityType, identityId);
            
            if (userId != null) {
                response.put("success", true);
                response.put("userId", userId.toString());
            } else {
                response.put("success", false);
                response.put("message", "未找到对应的用户");
            }
            
            return ResponseEntity.ok(response);
            
        } catch (Exception e) {
            logger.error("查找用户失败", e);
            response.put("success", false);
            response.put("message", "查找失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 删除用户的指定类型身份
     * DELETE /api/user-identities/{userId}/type/{identityType}
     */
    @DeleteMapping("/{userId}/type/{identityType}")
    public ResponseEntity<Map<String, Object>> deleteIdentityByType(
            @PathVariable String userId,
            @PathVariable String identityType) {
        
        logger.info("删除用户指定类型身份，用户ID: {}, 类型: {}", userId, identityType);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            userIdentityService.deleteByUserIdAndIdentityType(userUuid, identityType);
            
            response.put("success", true);
            response.put("message", "删除成功");
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("删除用户身份失败", e);
            response.put("success", false);
            response.put("message", "删除失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 删除用户的所有身份
     * DELETE /api/user-identities/{userId}
     */
    @DeleteMapping("/{userId}")
    public ResponseEntity<Map<String, Object>> deleteAllIdentities(@PathVariable String userId) {
        
        logger.info("删除用户所有身份，用户ID: {}", userId);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            userIdentityService.deleteByUserId(userUuid);
            
            response.put("success", true);
            response.put("message", "删除成功");
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("删除用户所有身份失败", e);
            response.put("success", false);
            response.put("message", "删除失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
    
    /**
     * 统计用户的身份数量
     * GET /api/user-identities/{userId}/count
     */
    @GetMapping("/{userId}/count")
    public ResponseEntity<Map<String, Object>> countUserIdentities(@PathVariable String userId) {
        
        logger.info("统计用户身份数量，用户ID: {}", userId);
        
        Map<String, Object> response = new HashMap<>();
        
        try {
            UUID userUuid = UUID.fromString(userId);
            long count = userIdentityService.countByUserId(userUuid);
            
            response.put("success", true);
            response.put("count", count);
            return ResponseEntity.ok(response);
            
        } catch (IllegalArgumentException e) {
            logger.error("用户ID格式错误: {}", userId);
            response.put("success", false);
            response.put("message", "用户ID格式错误");
            return ResponseEntity.badRequest().body(response);
            
        } catch (Exception e) {
            logger.error("统计用户身份数量失败", e);
            response.put("success", false);
            response.put("message", "统计失败: " + e.getMessage());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }
}

