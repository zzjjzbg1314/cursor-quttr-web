package com.example.cursorquitterweb.controller;

import com.example.cursorquitterweb.dto.BindGuestIdentityRequest;
import com.example.cursorquitterweb.entity.User;
import com.example.cursorquitterweb.entity.UserIdentity;
import com.example.cursorquitterweb.service.RecoverJourneyService;
import com.example.cursorquitterweb.service.UserIdentityService;
import com.example.cursorquitterweb.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class UserIdentityGuestBindTest {

    private static final UUID GUEST_UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
    private static final UUID OLD_USER_UUID = UUID.fromString("11111111-2222-3333-4444-555566667777");

    @Mock
    private UserIdentityService userIdentityService;

    @Mock
    private UserService userService;

    @Mock
    private RecoverJourneyService recoverJourneyService;

    private TestableUserIdentityController controller;
    private UserController userController;
    private MockMvc mockMvc;

    static class TestableUserIdentityController extends UserIdentityController {
        boolean appleTokenValid = true;

        @Override
        protected boolean verifyAppleTokenForBind(String identityToken, String expectedAppleUserId) {
            return appleTokenValid;
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        controller = new TestableUserIdentityController();
        injectField(controller, "userIdentityService", userIdentityService);
        injectField(controller, "userService", userService);
        injectField(controller, "googleClientId", "");
        injectField(controller, "appleClientId", "");

        userController = new UserController();
        injectField(userController, "userService", userService);
        injectField(userController, "recoverJourneyService", recoverJourneyService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller, userController).build();
    }

    private static void injectField(Object target, String name, Object value) throws Exception {
        Class<?> cls = target.getClass();
        while (cls != null) {
            try {
                Field f = cls.getDeclaredField(name);
                f.setAccessible(true);
                f.set(target, value);
                return;
            } catch (NoSuchFieldException ignored) {
                cls = cls.getSuperclass();
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String buildGoogleJwt(String sub, long expEpochSec) {
        String header = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"alg\":\"RS256\",\"kid\":\"k1\"}".getBytes(StandardCharsets.UTF_8));
        String payloadJson = "{\"iss\":\"https://accounts.google.com\",\"sub\":\"" + sub + "\",\"exp\":" + expEpochSec + "}";
        String payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payloadJson.getBytes(StandardCharsets.UTF_8));
        String sig = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("dummy-signature".getBytes(StandardCharsets.UTF_8));
        return header + "." + payload + "." + sig;
    }

    private static User mockUser(UUID id, String nickname) {
        User u = User.initUser();
        u.setId(id);
        u.setNickname(nickname);
        return u;
    }

    @Test
    void mockMvcBindsFreshGoogleIdentityUpgradesPlaceholderNicknameAndPreservesCustomNickname() throws Exception {
        // 场景 A：默认占位昵称 Explorer 补绑后可顺手升级为 Google displayName
        User placeholderGuest = mockUser(GUEST_UUID, "Explorer");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(placeholderGuest));
        when(userIdentityService.findByUserId(GUEST_UUID)).thenReturn(Collections.emptyList());
        when(userIdentityService.findByIdentityTypeAndIdentityId("google", "g_sub_123"))
            .thenReturn(Optional.empty());
        UserIdentity created = new UserIdentity(GUEST_UUID, "google", "g_sub_123");
        created.setId(99L);
        when(userIdentityService.createIdentity(eq(GUEST_UUID), eq("google"), eq("g_sub_123"), anyString()))
            .thenReturn(created);
        when(userService.save(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        String jwt = buildGoogleJwt("g_sub_123", Instant.now().getEpochSecond() + 3600);
        String body = "{\"identityType\":\"Google\",\"identityId\":\"g_sub_123\",\"idToken\":\"" + jwt + "\","
            + "\"email\":\"alice@gmail.com\",\"displayName\":\"Alice\"}";

        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.alreadyBoundToSelf").value(false));

        assertEquals("Alice", placeholderGuest.getNickname());
        assertNotNull(placeholderGuest.getLastLoginTime());

        // 场景 B：用户在引导页自己填了自定义昵称 “林屿”，补绑时绝不覆盖
        User customGuest = mockUser(GUEST_UUID, "林屿");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(customGuest));
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isOk());
        assertEquals("林屿", customGuest.getNickname());
    }

    @Test
    void returns409ConflictWhenGoogleIdentityBelongsToExistingAccount() throws Exception {
        User guest = mockUser(GUEST_UUID, "Explorer");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(guest));
        when(userIdentityService.findByUserId(GUEST_UUID)).thenReturn(Collections.emptyList());
        UserIdentity existingOther = new UserIdentity(OLD_USER_UUID, "google", "g_sub_old");
        when(userIdentityService.findByIdentityTypeAndIdentityId("google", "g_sub_old"))
            .thenReturn(Optional.of(existingOther));

        String jwt = buildGoogleJwt("g_sub_old", Instant.now().getEpochSecond() + 3600);
        String body = "{\"identityType\":\"google\",\"identityId\":\"g_sub_old\",\"idToken\":\"" + jwt + "\"}";

        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.errorCode").value("IDENTITY_ALREADY_LINKED"));
        verify(userIdentityService, never()).createIdentity(any(), any(), any(), any());
    }

    @Test
    void returns403ForbiddenWhenTargetUserAlreadyBoundToAnotherIdentity() throws Exception {
        User formalUser = mockUser(GUEST_UUID, "Owner");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(formalUser));
        UserIdentity alreadyGoogle = new UserIdentity(GUEST_UUID, "google", "g_existing_owner");
        when(userIdentityService.findByUserId(GUEST_UUID)).thenReturn(Collections.singletonList(alreadyGoogle));

        String jwt = buildGoogleJwt("g_attacker_sub", Instant.now().getEpochSecond() + 3600);
        String body = "{\"identityType\":\"google\",\"identityId\":\"g_attacker_sub\",\"idToken\":\"" + jwt + "\"}";

        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.errorCode").value("ACCOUNT_ALREADY_BOUND"));
        verify(userIdentityService, never()).createIdentity(any(), any(), any(), any());
    }

    @Test
    void rejectsExpiredMismatchedOrMalformedTokensAndMissingParams() throws Exception {
        User guest = mockUser(GUEST_UUID, "Explorer");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(guest));

        // 1. 过期超过 5 分钟的 Google JWT -> 401
        String expiredJwt = buildGoogleJwt("g_sub_1", Instant.now().getEpochSecond() - 600);
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"google\",\"identityId\":\"g_sub_1\",\"idToken\":\"" + expiredJwt + "\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        // 2. sub 与 identityId 不一致 -> 401
        String mismatchJwt = buildGoogleJwt("g_other", Instant.now().getEpochSecond() + 3600);
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"google\",\"identityId\":\"g_claimed\",\"idToken\":\"" + mismatchJwt + "\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.errorCode").value("INVALID_TOKEN"));

        // 3. 畸形 JWT -> 401
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"google\",\"identityId\":\"g_sub_1\",\"idToken\":\"not-a-jwt\"}"))
            .andExpect(status().isUnauthorized());

        // 4. @Valid 缺少必填字段 -> 400
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"google\"}"))
            .andExpect(status().isBadRequest());

        // 5. 不支持的 identityType -> 400
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", GUEST_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"wechat\",\"identityId\":\"wx_1\",\"idToken\":\"tok\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.errorCode").value("INVALID_IDENTITY_TYPE"));

        // 6. 不存在的 userId -> 404
        when(userService.findById(OLD_USER_UUID)).thenReturn(Optional.empty());
        mockMvc.perform(post("/api/user-identities/{userId}/bind-guest", OLD_USER_UUID.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"identityType\":\"google\",\"identityId\":\"g_sub_1\",\"idToken\":\"" + mismatchJwt + "\"}"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.errorCode").value("USER_NOT_FOUND"));
    }

    @Test
    void handlesConcurrentDoubleTapRaceIdempotentlyForSelfAnd409ForOther() {
        User guest = mockUser(GUEST_UUID, "Explorer");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(guest));
        when(userIdentityService.findByUserId(GUEST_UUID)).thenReturn(Collections.emptyList());

        // 模拟并发：首次查为空，但 createIdentity 抛出“该身份已被绑定”，随后重查发现已被自己绑定 -> 200 幂等成功
        UserIdentity boundToSelf = new UserIdentity(GUEST_UUID, "google", "g_race_1");
        boundToSelf.setId(55L);
        when(userIdentityService.findByIdentityTypeAndIdentityId("google", "g_race_1"))
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of(boundToSelf));
        when(userIdentityService.createIdentity(eq(GUEST_UUID), eq("google"), eq("g_race_1"), anyString()))
            .thenThrow(new RuntimeException("该身份已被绑定"));

        BindGuestIdentityRequest req = new BindGuestIdentityRequest();
        req.setIdentityType("google");
        req.setIdentityId("g_race_1");
        req.setIdToken(buildGoogleJwt("g_race_1", Instant.now().getEpochSecond() + 3600));

        ResponseEntity<Map<String, Object>> selfRace = controller.bindGuestIdentity(GUEST_UUID.toString(), req);
        assertEquals(HttpStatus.OK, selfRace.getStatusCode());
        assertEquals(Boolean.TRUE, selfRace.getBody().get("alreadyBoundToSelf"));

        // 模拟并发被其他老账号抢占 -> 409 CONFLICT（绝不返 500）
        UserIdentity boundToOther = new UserIdentity(OLD_USER_UUID, "google", "g_race_2");
        when(userIdentityService.findByIdentityTypeAndIdentityId("google", "g_race_2"))
            .thenReturn(Optional.empty())
            .thenReturn(Optional.of(boundToOther));
        when(userIdentityService.createIdentity(eq(GUEST_UUID), eq("google"), eq("g_race_2"), anyString()))
            .thenThrow(new RuntimeException("该身份已被绑定"));

        req.setIdentityId("g_race_2");
        req.setIdToken(buildGoogleJwt("g_race_2", Instant.now().getEpochSecond() + 3600));

        ResponseEntity<Map<String, Object>> otherRace = controller.bindGuestIdentity(GUEST_UUID.toString(), req);
        assertEquals(HttpStatus.CONFLICT, otherRace.getStatusCode());
        assertEquals("IDENTITY_ALREADY_LINKED", otherRace.getBody().get("errorCode"));
        assertFalse((Boolean) otherRace.getBody().get("success"));
    }

    @Test
    void supportsIdempotentSelfBindAndAppleVerification() {
        User guest = mockUser(GUEST_UUID, "Explorer");
        when(userService.findById(GUEST_UUID)).thenReturn(Optional.of(guest));
        UserIdentity existingSelf = new UserIdentity(GUEST_UUID, "apple", "apple_sub_1");
        existingSelf.setId(7L);
        when(userIdentityService.findByUserId(GUEST_UUID)).thenReturn(Collections.singletonList(existingSelf));

        BindGuestIdentityRequest req = new BindGuestIdentityRequest();
        req.setIdentityType("apple");
        req.setIdentityId("apple_sub_1");
        req.setIdToken("valid-apple-jwt");

        ResponseEntity<Map<String, Object>> resp = controller.bindGuestIdentity(GUEST_UUID.toString(), req);
        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertTrue((Boolean) resp.getBody().get("alreadyBoundToSelf"));

        controller.appleTokenValid = false;
        ResponseEntity<Map<String, Object>> invalidApple = controller.bindGuestIdentity(GUEST_UUID.toString(), req);
        assertEquals(HttpStatus.UNAUTHORIZED, invalidApple.getStatusCode());
    }

    @Test
    void initUserStoresOverseasLanguageCountryAndLastLoginTimeSafely() throws Exception {
        when(userService.save(any(User.class))).thenAnswer(inv -> {
            User u = inv.getArgument(0);
            if (u.getId() == null) u.setId(GUEST_UUID);
            return u;
        });

        mockMvc.perform(post("/api/users/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"nickname\":\"Alex\",\"age\":22,\"gender\":1,\"countryCode\":\"US\",\"emojiCountry\":\"🇺🇸\",\"language\":\"en\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.language").value("en"))
            .andExpect(jsonPath("$.data.countryCode").value("US"))
            .andExpect(jsonPath("$.data.nickname").value("Alex"));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userService).save(captor.capture());
        assertEquals("en", captor.getValue().getLanguage());
        assertNotNull(captor.getValue().getLastLoginTime());

        // 空请求体 / 缺字段兜底不抛 NPE
        mockMvc.perform(post("/api/users/init")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.nickname").value("Explorer"));
    }
}
