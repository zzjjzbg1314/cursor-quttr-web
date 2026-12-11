package com.example.cursorquitterweb.controller;

import com.example.cursorquitterweb.dto.ApiResponse;
import com.example.cursorquitterweb.dto.RevenueCatWebhookResult;
import com.example.cursorquitterweb.dto.UserSubscriptionDto;
import com.example.cursorquitterweb.service.UserSubscriptionService;
import com.example.cursorquitterweb.util.LogUtil;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * RevenueCat 订阅 Webhook 与用户订阅状态查询控制器。
 */
@RestController
public class RevenueCatSubscriptionController {

    private static final Logger logger = LogUtil.getLogger(RevenueCatSubscriptionController.class);

    @Autowired
    private UserSubscriptionService userSubscriptionService;

    /**
     * RevenueCat Webhook 回调入口。
     * 在 RevenueCat Dashboard -> Integrations -> Webhooks 配置：
     * - URL: https://globalkejiapi.top/api/webhooks/revenuecat
     * - Authorization header value: Bearer <REVENUECAT_WEBHOOK_AUTH_TOKEN>
     */
    @PostMapping("/api/webhooks/revenuecat")
    public ResponseEntity<ApiResponse<RevenueCatWebhookResult>> receiveRevenueCatWebhook(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @RequestBody(required = false) String rawPayload
    ) {
        if (!userSubscriptionService.isWebhookAuthConfigured()) {
            logger.error("拒绝 RevenueCat Webhook：未配置 REVENUECAT_WEBHOOK_AUTH_TOKEN");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("RevenueCat Webhook 鉴权令牌未配置"));
        }
        if (!userSubscriptionService.verifyAuthorizationHeader(authorization)) {
            logger.warn("拒绝 RevenueCat Webhook：Authorization 鉴权失败");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error("Webhook 鉴权失败"));
        }

        try {
            RevenueCatWebhookResult result = userSubscriptionService.handleRevenueCatWebhook(rawPayload);
            return ResponseEntity.ok(ApiResponse.success("Webhook 处理成功", result));
        } catch (IllegalArgumentException e) {
            logger.warn("RevenueCat Webhook 参数无效: {}", e.getMessage());
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            logger.error("处理 RevenueCat Webhook 失败", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("处理 Webhook 失败: " + e.getMessage()));
        }
    }

    /**
     * 查询单个用户的订阅快照（主键单行查询，1 row read）。
     * 未订阅过的用户返回 status=none、isActive=false，不影响已有用户接口。
     */
    @GetMapping("/api/users/{userId}/subscription")
    public ResponseEntity<ApiResponse<UserSubscriptionDto>> getUserSubscription(@PathVariable String userId) {
        try {
            Optional<UserSubscriptionDto> subOpt = userSubscriptionService.getUserSubscription(userId);
            UserSubscriptionDto dto = subOpt.orElseGet(() -> UserSubscriptionDto.none(userId));
            return ResponseEntity.ok(ApiResponse.success("查询用户订阅状态成功", dto));
        } catch (Exception e) {
            logger.error("查询用户订阅状态失败，userId={}", userId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("查询用户订阅状态失败: " + e.getMessage()));
        }
    }

    /**
     * 客户端登录/匿名转正合并后的轻量订阅同步入口：
     * 校验 userId 为已存在 UUID 并内置防抖，消除匿名 Alias 合并后 Webhook 未触发导致的后端 7 天状态滞后。
     */
    @PostMapping("/api/users/{userId}/subscription/sync")
    public ResponseEntity<ApiResponse<UserSubscriptionDto>> syncUserSubscriptionAfterLogin(
        @PathVariable String userId
    ) {
        try {
            UserSubscriptionDto dto = userSubscriptionService.syncUserAfterClientLogin(userId);
            return ResponseEntity.ok(ApiResponse.success("同步用户订阅成功", dto));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            logger.error("客户端登录后同步用户订阅失败，userId={}", userId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("同步用户订阅失败: " + e.getMessage()));
        }
    }

    /**
     * 查询订阅状态汇总（需携带与 Webhook 一致的 Authorization 令牌）。
     */
    @GetMapping("/api/subscriptions/summary")
    public ResponseEntity<ApiResponse<Map<String, Object>>> getSubscriptionSummary(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @RequestParam(value = "environment", required = false) String environment
    ) {
        ResponseEntity<ApiResponse<Map<String, Object>>> authFailure = checkAdminAuth(authorization);
        if (authFailure != null) {
            return authFailure;
        }
        try {
            Map<String, Object> summary = userSubscriptionService.getSubscriptionSummary(environment);
            return ResponseEntity.ok(ApiResponse.success("查询订阅汇总成功", summary));
        } catch (Exception e) {
            logger.error("查询订阅汇总失败", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("查询订阅汇总失败: " + e.getMessage()));
        }
    }

    /**
     * 通过 RevenueCat REST API 主动同步单个用户订阅状态（需鉴权）。
     */
    @PostMapping("/api/subscriptions/sync/{userId}")
    public ResponseEntity<ApiResponse<UserSubscriptionDto>> syncSingleUser(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @PathVariable String userId
    ) {
        ResponseEntity<ApiResponse<UserSubscriptionDto>> authFailure = checkAdminAuth(authorization);
        if (authFailure != null) {
            return authFailure;
        }
        try {
            UserSubscriptionDto dto = userSubscriptionService.syncUserFromRevenueCatApi(userId);
            return ResponseEntity.ok(ApiResponse.success("同步用户订阅成功", dto));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            logger.error("同步用户订阅失败，userId={}", userId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("同步用户订阅失败: " + e.getMessage()));
        }
    }

    /**
     * 批量回刷历史存量用户订阅状态（单批最多 100 个 userId，需鉴权）。
     * 请求体格式：{"userIds": ["uuid1", "uuid2"]}
     */
    @PostMapping("/api/subscriptions/sync/batch")
    public ResponseEntity<ApiResponse<Map<String, Object>>> syncUsersBatch(
        @RequestHeader(value = "Authorization", required = false) String authorization,
        @RequestBody(required = false) Map<String, List<String>> body
    ) {
        ResponseEntity<ApiResponse<Map<String, Object>>> authFailure = checkAdminAuth(authorization);
        if (authFailure != null) {
            return authFailure;
        }
        try {
            List<String> userIds = body != null ? body.get("userIds") : null;
            Map<String, Object> result = userSubscriptionService.syncUsersBatchFromRevenueCatApi(userIds);
            return ResponseEntity.ok(ApiResponse.success("批量同步完成", result));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(ApiResponse.error(e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(ApiResponse.error(e.getMessage()));
        } catch (Exception e) {
            logger.error("批量同步用户订阅失败", e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("批量同步用户订阅失败: " + e.getMessage()));
        }
    }

    private <T> ResponseEntity<ApiResponse<T>> checkAdminAuth(String authorization) {
        if (!userSubscriptionService.isWebhookAuthConfigured()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("RevenueCat 鉴权令牌未配置"));
        }
        if (!userSubscriptionService.verifyAuthorizationHeader(authorization)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error("鉴权失败"));
        }
        return null;
    }
}
