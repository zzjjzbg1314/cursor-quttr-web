package com.example.cursorquitterweb.service;

import com.example.cursorquitterweb.config.RevenueCatConfig;
import com.example.cursorquitterweb.config.WebConfig;
import com.example.cursorquitterweb.controller.RevenueCatSubscriptionController;
import com.sun.net.httpserver.HttpServer;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.conn.PoolingHttpClientConnectionManager;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;
import com.example.cursorquitterweb.dto.ApiResponse;
import com.example.cursorquitterweb.dto.RevenueCatWebhookResult;
import com.example.cursorquitterweb.dto.UserSubscriptionDto;
import com.example.cursorquitterweb.service.impl.UserSubscriptionServiceImpl;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestTemplate;

import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Field;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RevenueCatSubscriptionServiceTest {

    private static final long FIXED_NOW_MS = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli();
    private static final long FUTURE_EXP_MS = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli();
    private static final long PAST_EXP_MS = Instant.parse("2026-12-01T10:00:00Z").toEpochMilli();
    private static final String USER_UUID = "eaf31111-2222-3333-4444-55556666a3c8";

    @Mock
    private RestTemplate restTemplate;

    private InMemorySubscriptionD1Util d1Util;
    private RevenueCatConfig config;
    private TestableUserSubscriptionService service;
    private RevenueCatSubscriptionController controller;

    static class TestableUserSubscriptionService extends UserSubscriptionServiceImpl {
        private long nowMs = FIXED_NOW_MS;

        void setNowMs(long nowMs) {
            this.nowMs = nowMs;
        }

        @Override
        protected long currentTimeMillis() {
            return nowMs;
        }
    }

    /**
     * 轻量内存 D1 桩：真实模拟 revenuecat_webhook_events 主键去重与 user_subscriptions UPSERT/查询，
     * 完整覆盖整个订阅状态机而无需访问真实线上数据库。
     */
    static class InMemorySubscriptionD1Util extends CloudflareD1Util {
        final Set<String> seenEventIds = new HashSet<>();
        final Map<String, Map<String, Object>> subscriptions = new HashMap<>();
        final Set<String> existingUsers = new HashSet<>();
        int totalDbCalls = 0;

        @Override
        public int execute(String sql, Object... params) {
            totalDbCalls++;
            if (sql.contains("INSERT OR IGNORE INTO revenuecat_webhook_events")) {
                String eventId = (String) params[0];
                return seenEventIds.add(eventId) ? 1 : 0;
            }
            if (sql.contains("INSERT INTO user_subscriptions")) {
                String userId = (String) params[0];
                Map<String, Object> existing = subscriptions.get(userId);
                Map<String, Object> row = existing != null ? new HashMap<>(existing) : new HashMap<>();
                row.put("user_id", userId);
                putCoalesce(row, "original_app_user_id", params[1]);
                row.put("status", params[2]);
                putCoalesce(row, "entitlement_id", params[3]);
                row.put("is_active", params[4]);
                row.put("is_trial", params[5]);
                row.put("will_renew", params[6]);
                putCoalesce(row, "product_id", params[7]);
                putCoalesce(row, "store", params[8]);
                putCoalesce(row, "environment", params[9]);
                putCoalesce(row, "period_type", params[10]);
                putCoalesce(row, "purchased_at", params[11]);
                putCoalesce(row, "expires_at", params[12]);
                putCoalesce(row, "country_code", params[13]);
                putCoalesce(row, "currency", params[14]);
                putCoalesce(row, "price_usd", params[15]);
                putCoalesce(row, "price_in_purchased_currency", params[16]);
                row.put("cancel_reason", params[17]);
                row.put("expiration_reason", params[18]);
                putCoalesce(row, "original_transaction_id", params[19]);
                row.put("last_event_id", params[20]);
                row.put("last_event_type", params[21]);
                row.put("last_event_at", params[22]);
                row.put("last_event_timestamp_ms", params[23]);
                if (!row.containsKey("created_at")) {
                    row.put("created_at", params[24]);
                }
                row.put("updated_at", params[25]);
                subscriptions.put(userId, row);
                return 1;
            }
            if (sql.contains("SET status = 'transferred'")) {
                if (sql.contains("original_transaction_id = ?")) {
                    String txId = (String) params[4];
                    int updated = 0;
                    for (Map.Entry<String, Map<String, Object>> entry : subscriptions.entrySet()) {
                        Map<String, Object> row = entry.getValue();
                        if (entry.getKey().startsWith("$RCAnonymousID:")
                            && txId.equals(row.get("original_transaction_id"))
                            && Integer.valueOf(1).equals(row.get("is_active"))) {
                            row.put("status", "transferred");
                            row.put("is_active", 0);
                            row.put("will_renew", 0);
                            row.put("last_event_id", params[0]);
                            row.put("last_event_type", "ALIAS_SYNC");
                            row.put("last_event_at", params[1]);
                            row.put("last_event_timestamp_ms", params[2]);
                            row.put("updated_at", params[3]);
                            updated++;
                        }
                    }
                    return updated;
                }
                String userId = (String) params[4];
                Map<String, Object> row = subscriptions.get(userId);
                if (row != null && (!sql.contains("AND is_active = 1") || Integer.valueOf(1).equals(row.get("is_active")))) {
                    row.put("status", "transferred");
                    row.put("is_active", 0);
                    row.put("will_renew", 0);
                    row.put("last_event_id", params[0]);
                    row.put("last_event_type", sql.contains("'ALIAS_SYNC'") ? "ALIAS_SYNC" : "TRANSFER");
                    row.put("last_event_at", params[1]);
                    row.put("last_event_timestamp_ms", params[2]);
                    row.put("updated_at", params[3]);
                    return 1;
                }
                return 0;
            }
            throw new UnsupportedOperationException("Unexpected execute SQL: " + sql);
        }

        @Override
        public Map<String, Object> queryOne(String sql, Object... params) {
            totalDbCalls++;
            if (sql.contains("FROM users WHERE id = ?")) {
                String uid = (String) params[0];
                if (existingUsers.contains(uid)) {
                    Map<String, Object> row = new HashMap<>();
                    row.put("1", 1);
                    return row;
                }
                return null;
            }
            if (sql.contains("FROM user_subscriptions WHERE user_id = ?")) {
                Map<String, Object> row = subscriptions.get(params[0]);
                return row != null ? new HashMap<>(row) : null;
            }
            throw new UnsupportedOperationException("Unexpected queryOne SQL: " + sql);
        }

        @Override
        public List<Map<String, Object>> queryList(String sql, Object... params) {
            totalDbCalls++;
            if (sql.contains("GROUP BY status, is_active, is_trial")) {
                String filterEnv = (params != null && params.length > 0) ? (String) params[0] : null;
                Map<String, Map<String, Object>> grouped = new HashMap<>();
                for (Map<String, Object> row : subscriptions.values()) {
                    if (filterEnv != null && !filterEnv.equals(row.get("environment"))) {
                        continue;
                    }
                    String key = row.get("status") + "|" + row.get("is_active") + "|" + row.get("is_trial");
                    Map<String, Object> bucket = grouped.get(key);
                    if (bucket == null) {
                        bucket = new HashMap<>();
                        bucket.put("status", row.get("status"));
                        bucket.put("is_active", row.get("is_active"));
                        bucket.put("is_trial", row.get("is_trial"));
                        bucket.put("cnt", 0L);
                        grouped.put(key, bucket);
                    }
                    bucket.put("cnt", ((Long) bucket.get("cnt")).longValue() + 1L);
                }
                return new ArrayList<>(grouped.values());
            }
            throw new UnsupportedOperationException("Unexpected queryList SQL: " + sql);
        }

        @Override
        public long queryLong(String sql, Object... params) {
            totalDbCalls++;
            if (sql.contains("FROM user_subscriptions") && sql.contains("is_active = 1")) {
                String filterEnv = params.length == 2 ? (String) params[0] : null;
                String nowIso = params.length == 2 ? (String) params[1] : (String) params[0];
                long count = 0;
                for (Map<String, Object> row : subscriptions.values()) {
                    if (!Integer.valueOf(1).equals(row.get("is_active"))) {
                        continue;
                    }
                    if (filterEnv != null && !filterEnv.equals(row.get("environment"))) {
                        continue;
                    }
                    String expiresAt = (String) row.get("expires_at");
                    if (expiresAt == null || expiresAt.compareTo(nowIso) > 0) {
                        count++;
                    }
                }
                return count;
            }
            throw new UnsupportedOperationException("Unexpected queryLong SQL: " + sql);
        }

        private static void putCoalesce(Map<String, Object> row, String key, Object incoming) {
            if (incoming != null) {
                row.put(key, incoming);
            }
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        d1Util = new InMemorySubscriptionD1Util();
        config = new RevenueCatConfig();
        config.setWebhookAuthToken("rc_secret_token_123");
        config.setApiSecretKey("sk_test_key");
        config.setEntitlementId("pro");
        config.setAllowSandbox(true);

        service = new TestableUserSubscriptionService();
        injectField(UserSubscriptionServiceImpl.class, service, "d1Util", d1Util);
        injectField(UserSubscriptionServiceImpl.class, service, "revenueCatConfig", config);
        injectField(UserSubscriptionServiceImpl.class, service, "restTemplate", restTemplate);

        controller = new RevenueCatSubscriptionController();
        injectField(RevenueCatSubscriptionController.class, controller, "userSubscriptionService", service);
    }

    private static void injectField(Class<?> clazz, Object target, String fieldName, Object value) throws Exception {
        Field field = clazz.getDeclaredField(fieldName);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void verifyAuthorizationSupportsBareAndBearerAndFailsClosedWhenUnconfigured() {
        assertTrue(service.isWebhookAuthConfigured());
        assertTrue(service.verifyAuthorizationHeader("rc_secret_token_123"));
        assertTrue(service.verifyAuthorizationHeader("Bearer rc_secret_token_123"));
        assertTrue(service.verifyAuthorizationHeader("bearer rc_secret_token_123"));
        assertFalse(service.verifyAuthorizationHeader("Bearer wrong_token"));
        assertFalse(service.verifyAuthorizationHeader(null));
        assertFalse(service.verifyAuthorizationHeader(""));

        config.setWebhookAuthToken("   ");
        assertFalse(service.isWebhookAuthConfigured());
        assertFalse(service.verifyAuthorizationHeader("Bearer rc_secret_token_123"));
    }

    @Test
    void testEventAcknowledgesWithoutTouchingDatabase() {
        String payload = "{\"api_version\":\"1.0\",\"event\":{\"id\":\"evt_test_1\",\"type\":\"TEST\"}}";

        ResponseEntity<ApiResponse<RevenueCatWebhookResult>> resp =
            controller.receiveRevenueCatWebhook("Bearer rc_secret_token_123", payload);

        assertEquals(HttpStatus.OK, resp.getStatusCode());
        assertNotNull(resp.getBody());
        assertTrue(resp.getBody().isSuccess());
        assertEquals("ignored_test", resp.getBody().getData().getAction());
        assertEquals(0, d1Util.totalDbCalls);
    }

    @Test
    void fullSubscriptionLifecycleWithUuidAliasResolutionAndIdempotency() {
        // 1. 试用购买（app_user_id 为匿名 ID，aliases 中带真实 users.id UUID）
        String initPayload =
            "{\"api_version\":\"1.0\",\"event\":{" +
            "\"id\":\"evt_init_1\"," +
            "\"type\":\"INITIAL_PURCHASE\"," +
            "\"app_user_id\":\"$RCAnonymousID:abcdef123456\"," +
            "\"original_app_user_id\":\"$RCAnonymousID:abcdef123456\"," +
            "\"aliases\":[\"$RCAnonymousID:abcdef123456\",\"" + USER_UUID + "\"]," +
            "\"entitlement_ids\":[\"pro\"]," +
            "\"product_id\":\"pro_year\"," +
            "\"period_type\":\"TRIAL\"," +
            "\"purchased_at_ms\":" + (FIXED_NOW_MS - 1000L) + "," +
            "\"expiration_at_ms\":" + FUTURE_EXP_MS + "," +
            "\"store\":\"PLAY_STORE\"," +
            "\"environment\":\"PRODUCTION\"," +
            "\"country_code\":\"KE\"," +
            "\"currency\":\"KES\"," +
            "\"price\":0.0," +
            "\"price_in_purchased_currency\":0.0," +
            "\"event_timestamp_ms\":" + FIXED_NOW_MS +
            "}}";

        RevenueCatWebhookResult initRes = service.handleRevenueCatWebhook(initPayload);
        assertEquals("processed", initRes.getAction());
        assertEquals("trial", initRes.getStatus());
        assertEquals(USER_UUID, initRes.getUserId());

        Optional<UserSubscriptionDto> afterInit = service.getUserSubscription(USER_UUID);
        assertTrue(afterInit.isPresent());
        assertEquals("trial", afterInit.get().getStatus());
        assertTrue(afterInit.get().isActive());
        assertTrue(afterInit.get().isCurrentlyActive());
        assertTrue(afterInit.get().isTrial());
        assertTrue(afterInit.get().isWillRenew());
        assertEquals("KE", afterInit.get().getCountryCode());

        // 2. 相同 event_id 重复投递，幂等忽略
        RevenueCatWebhookResult dupRes = service.handleRevenueCatWebhook(initPayload);
        assertEquals("duplicate", dupRes.getAction());

        // 3. 试用转正式续费
        long renewedExpMs = FUTURE_EXP_MS + 365L * 24 * 3600 * 1000L;
        String renewalPayload =
            "{\"event\":{\"id\":\"evt_renew_1\",\"type\":\"RENEWAL\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"entitlement_ids\":[\"pro\"],\"product_id\":\"pro_year\",\"period_type\":\"NORMAL\"," +
            "\"expiration_at_ms\":" + renewedExpMs + ",\"store\":\"PLAY_STORE\",\"environment\":\"PRODUCTION\"," +
            "\"price\":12.99,\"event_timestamp_ms\":" + (FIXED_NOW_MS + 2000L) + "}}";
        assertEquals("active", service.handleRevenueCatWebhook(renewalPayload).getStatus());

        UserSubscriptionDto afterRenew = service.getUserSubscription(USER_UUID).get();
        assertEquals("active", afterRenew.getStatus());
        assertFalse(afterRenew.isTrial());
        assertTrue(afterRenew.isActive());
        assertTrue(afterRenew.isWillRenew());
        assertEquals("KE", afterRenew.getCountryCode()); // COALESCE 保留原有国家码

        // 4. 取消自动续费（仍在有效期内）
        String cancelPayload =
            "{\"event\":{\"id\":\"evt_cancel_1\",\"type\":\"CANCELLATION\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"cancel_reason\":\"UNSUBSCRIBE\",\"expiration_at_ms\":" + renewedExpMs + "," +
            "\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + (FIXED_NOW_MS + 3000L) + "}}";
        assertEquals("cancelled_active", service.handleRevenueCatWebhook(cancelPayload).getStatus());
        UserSubscriptionDto afterCancel = service.getUserSubscription(USER_UUID).get();
        assertTrue(afterCancel.isActive());
        assertFalse(afterCancel.isWillRenew());

        // 5. 客服退款立即失效
        String refundPayload =
            "{\"event\":{\"id\":\"evt_refund_1\",\"type\":\"CANCELLATION\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"cancel_reason\":\"CUSTOMER_SUPPORT\",\"expiration_at_ms\":" + renewedExpMs + "," +
            "\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + (FIXED_NOW_MS + 4000L) + "}}";
        assertEquals("refunded", service.handleRevenueCatWebhook(refundPayload).getStatus());
        UserSubscriptionDto afterRefund = service.getUserSubscription(USER_UUID).get();
        assertFalse(afterRefund.isActive());
        assertFalse(afterRefund.isCurrentlyActive());
    }

    @Test
    void guardsBlockSandboxOverProductionAndOutOfOrderAndStaleExpiration() {
        String prodInit =
            "{\"event\":{\"id\":\"evt_prod_1\",\"type\":\"INITIAL_PURCHASE\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"product_id\":\"pro_year\",\"period_type\":\"NORMAL\",\"expiration_at_ms\":" + FUTURE_EXP_MS + "," +
            "\"store\":\"APP_STORE\",\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + FIXED_NOW_MS + "}}";
        assertEquals("processed", service.handleRevenueCatWebhook(prodInit).getAction());

        // 1. SANDBOX 不允许覆盖 PRODUCTION
        String sandboxPayload =
            "{\"event\":{\"id\":\"evt_sb_1\",\"type\":\"EXPIRATION\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"environment\":\"SANDBOX\",\"event_timestamp_ms\":" + (FIXED_NOW_MS + 5000L) + "}}";
        assertEquals("ignored_sandbox_over_prod", service.handleRevenueCatWebhook(sandboxPayload).getAction());

        // 2. 乱序旧时间戳事件被忽略
        String olderPayload =
            "{\"event\":{\"id\":\"evt_old_1\",\"type\":\"CANCELLATION\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + (FIXED_NOW_MS - 5000L) + "}}";
        assertEquals("ignored_out_of_order", service.handleRevenueCatWebhook(olderPayload).getAction());

        // 3. 迟到的旧周期 EXPIRATION 不覆盖新到期日
        String staleExpPayload =
            "{\"event\":{\"id\":\"evt_exp_old\",\"type\":\"EXPIRATION\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"environment\":\"PRODUCTION\",\"expiration_at_ms\":" + PAST_EXP_MS + "," +
            "\"event_timestamp_ms\":" + (FIXED_NOW_MS + 1000L) + "}}";
        assertEquals("ignored_stale_expiration", service.handleRevenueCatWebhook(staleExpPayload).getAction());

        // 确认最终仍保持 PRODUCTION active
        UserSubscriptionDto current = service.getUserSubscription(USER_UUID).get();
        assertEquals("active", current.getStatus());
        assertEquals("PRODUCTION", current.getEnvironment());
        assertTrue(current.isActive());
    }

    @Test
    void transferEventMovesActiveSubscriptionToTargetUuidAndMarksSourceTransferred() {
        String oldAnonId = "$RCAnonymousID:old123";
        String anonBuy =
            "{\"event\":{\"id\":\"evt_anon_1\",\"type\":\"INITIAL_PURCHASE\",\"app_user_id\":\"" + oldAnonId + "\"," +
            "\"product_id\":\"pro_year\",\"period_type\":\"NORMAL\",\"expiration_at_ms\":" + FUTURE_EXP_MS + "," +
            "\"store\":\"APP_STORE\",\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + FIXED_NOW_MS + "}}";
        assertEquals("processed", service.handleRevenueCatWebhook(anonBuy).getAction());

        String transferPayload =
            "{\"event\":{\"id\":\"evt_tx_1\",\"type\":\"TRANSFER\"," +
            "\"transferred_from\":[\"" + oldAnonId + "\"]," +
            "\"transferred_to\":[\"" + USER_UUID + "\"]," +
            "\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + (FIXED_NOW_MS + 1000L) + "}}";
        RevenueCatWebhookResult txRes = service.handleRevenueCatWebhook(transferPayload);

        assertEquals("processed", txRes.getAction());
        assertEquals(USER_UUID, txRes.getUserId());
        assertEquals("active", txRes.getStatus());

        UserSubscriptionDto target = service.getUserSubscription(USER_UUID).get();
        assertTrue(target.isActive());
        assertEquals("pro_year", target.getProductId());

        UserSubscriptionDto oldSource = service.getUserSubscription(oldAnonId).get();
        assertEquals("transferred", oldSource.getStatus());
        assertFalse(oldSource.isActive());
    }

    @Test
    void getUserSubscriptionComputesCurrentlyActiveAgainstClockAndSummaryWorks() {
        String initPayload =
            "{\"event\":{\"id\":\"evt_clock_1\",\"type\":\"INITIAL_PURCHASE\",\"app_user_id\":\"" + USER_UUID + "\"," +
            "\"product_id\":\"pro_year\",\"period_type\":\"NORMAL\",\"expiration_at_ms\":" + FUTURE_EXP_MS + "," +
            "\"environment\":\"PRODUCTION\",\"event_timestamp_ms\":" + FIXED_NOW_MS + "}}";
        service.handleRevenueCatWebhook(initPayload);

        assertTrue(service.getUserSubscription(USER_UUID).get().isCurrentlyActive());

        Map<String, Object> summaryBefore = service.getSubscriptionSummary("PRODUCTION");
        assertEquals(1L, summaryBefore.get("totalRecords"));
        assertEquals(1L, summaryBefore.get("currentlyValidCount"));
        assertEquals(1L, summaryBefore.get("paidActive"));

        // 推进时钟到过期时间之后，即便 EXPIRATION 回调尚未到达，currentlyActive 也应为 false
        service.setNowMs(FUTURE_EXP_MS + 60_000L);
        assertFalse(service.getUserSubscription(USER_UUID).get().isCurrentlyActive());
        assertEquals(0L, service.getSubscriptionSummary("PRODUCTION").get("currentlyValidCount"));

        // 未订阅用户通过 Controller 查询返回 status=none 且 HTTP 200
        ResponseEntity<ApiResponse<UserSubscriptionDto>> noneResp = controller.getUserSubscription("non-sub-user");
        assertEquals(HttpStatus.OK, noneResp.getStatusCode());
        assertEquals("none", noneResp.getBody().getData().getStatus());
        assertFalse(noneResp.getBody().getData().isCurrentlyActive());
    }

    @Test
    void syncUserAndBatchFromRevenueCatApiParsesSubscriberAndUpserts() {
        String apiJson =
            "{\"subscriber\":{" +
            "\"original_app_user_id\":\"" + USER_UUID + "\"," +
            "\"entitlements\":{\"pro\":{\"product_identifier\":\"pro_year\",\"purchase_date\":\"2026-12-01T10:00:00Z\",\"expires_date\":\"2026-12-09T10:00:00Z\"}}," +
            "\"subscriptions\":{\"pro_year\":{\"period_type\":\"trial\",\"purchase_date\":\"2026-12-01T10:00:00Z\",\"expires_date\":\"2026-12-09T10:00:00Z\",\"store\":\"play_store\",\"is_sandbox\":false,\"store_transaction_id\":\"GPA.1234\"}}" +
            "}}";

        when(restTemplate.exchange(
            eq("https://api.revenuecat.com/v1/subscribers/" + USER_UUID),
            eq(HttpMethod.GET),
            any(HttpEntity.class),
            eq(String.class)
        )).thenReturn(new ResponseEntity<>(apiJson, HttpStatus.OK));

        when(restTemplate.exchange(
            eq("https://api.revenuecat.com/v1/subscribers/missing-user"),
            eq(HttpMethod.GET),
            any(HttpEntity.class),
            eq(String.class)
        )).thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));

        Map<String, Object> batch = service.syncUsersBatchFromRevenueCatApi(Arrays.asList(USER_UUID, "missing-user"));
        assertEquals(2, batch.get("total"));
        assertEquals(1, batch.get("synced"));
        assertEquals(1, batch.get("noSubscription"));
        assertEquals(0, batch.get("failed"));

        UserSubscriptionDto dto = service.getUserSubscription(USER_UUID).get();
        assertEquals("trial", dto.getStatus());
        assertTrue(dto.isActive());
        assertTrue(dto.isCurrentlyActive());
        assertTrue(dto.isTrial());
        assertEquals("PLAY_STORE", dto.getStore());
        assertEquals("PRODUCTION", dto.getEnvironment());
        assertEquals(OffsetDateTime.parse("2026-12-09T10:00:00Z").toInstant(), Instant.parse(dto.getExpiresAt()));
    }

    @Test
    void controllerEnforcesAuthAndReturnsProperHttpStatuses() {
        ResponseEntity<ApiResponse<RevenueCatWebhookResult>> unauthorized =
            controller.receiveRevenueCatWebhook("Bearer invalid", "{\"event\":{\"type\":\"TEST\"}}");
        assertEquals(HttpStatus.UNAUTHORIZED, unauthorized.getStatusCode());

        ResponseEntity<ApiResponse<RevenueCatWebhookResult>> badJson =
            controller.receiveRevenueCatWebhook("Bearer rc_secret_token_123", "{not-json");
        assertEquals(HttpStatus.BAD_REQUEST, badJson.getStatusCode());

        config.setWebhookAuthToken("");
        ResponseEntity<ApiResponse<RevenueCatWebhookResult>> unconfigured =
            controller.receiveRevenueCatWebhook("Bearer rc_secret_token_123", "{\"event\":{\"type\":\"TEST\"}}");
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, unconfigured.getStatusCode());
    }

    @Test
    void clientPostLoginSyncMergesAnonymousRowInheritsFinancialsAndHandlesCooldownAndHttp() throws Exception {
        String anonId = "$RCAnonymousID:anon_prepay_001";
        d1Util.existingUsers.add(USER_UUID);

        // 1. 匿名下单先通过 Webhook 落库到 $RCAnonymousID（含地区/币种/美元价格财务字段）
        String anonBuy =
            "{\"event\":{\"id\":\"evt_anon_prepay\",\"type\":\"INITIAL_PURCHASE\",\"app_user_id\":\"" + anonId + "\"," +
            "\"product_id\":\"pro_year\",\"period_type\":\"TRIAL\",\"expiration_at_ms\":" + FUTURE_EXP_MS + "," +
            "\"country_code\":\"US\",\"currency\":\"USD\",\"price\":4.99,\"price_in_purchased_currency\":4.99," +
            "\"original_transaction_id\":\"GPA.PREPAY.001\",\"store\":\"PLAY_STORE\",\"environment\":\"PRODUCTION\"," +
            "\"event_timestamp_ms\":" + FIXED_NOW_MS + "}}";
        assertEquals("processed", service.handleRevenueCatWebhook(anonBuy).getAction());
        assertTrue(service.getUserSubscription(anonId).get().isActive());
        assertFalse(service.getUserSubscription(USER_UUID).isPresent());

        // 2. 首次调用遇到 RevenueCat 502 异常：不应写冷却期，紧接着重试必须立即放行！
        String apiJson =
            "{\"subscriber\":{" +
            "\"original_app_user_id\":\"" + anonId + "\"," +
            "\"entitlements\":{\"pro\":{\"product_identifier\":\"pro_year\",\"purchase_date\":\"2026-12-02T10:00:00Z\",\"expires_date\":\"2026-12-09T10:00:00Z\"}}," +
            "\"subscriptions\":{\"pro_year\":{\"period_type\":\"trial\",\"purchase_date\":\"2026-12-02T10:00:00Z\",\"expires_date\":\"2026-12-09T10:00:00Z\",\"store\":\"play_store\",\"is_sandbox\":false,\"store_transaction_id\":\"GPA.PREPAY.001..0\"}}" +
            "}}";
        when(restTemplate.exchange(
            eq("https://api.revenuecat.com/v1/subscribers/" + USER_UUID),
            eq(HttpMethod.GET),
            any(HttpEntity.class),
            eq(String.class)
        ))
            .thenThrow(HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "Bad Gateway", null, null, null))
            .thenReturn(new ResponseEntity<>(apiJson, HttpStatus.OK));

        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller).build();

        // 首次 502 返回 500，且不写冷却
        mockMvc.perform(post("/api/users/{userId}/subscription/sync", USER_UUID.toUpperCase()))
            .andExpect(status().isInternalServerError())
            .andExpect(jsonPath("$.success").value(false));

        // 1 秒后用大写 UUID 重试 -> 正常命中 RevenueCat 并继承原匿名行的 US/USD/4.99 财务字段！
        service.setNowMs(FIXED_NOW_MS + 1000L);
        mockMvc.perform(post("/api/users/{userId}/subscription/sync", USER_UUID.toUpperCase()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.status").value("trial"))
            .andExpect(jsonPath("$.data.currentlyActive").value(true))
            .andExpect(jsonPath("$.data.countryCode").value("US"))
            .andExpect(jsonPath("$.data.currency").value("USD"))
            .andExpect(jsonPath("$.data.priceUsd").value(4.99));

        // 旧匿名行被标为 transferred / is_active=0，汇总不重复计数
        UserSubscriptionDto oldAnonRow = service.getUserSubscription(anonId).get();
        assertEquals("transferred", oldAnonRow.getStatus());
        assertFalse(oldAnonRow.isActive());
        Map<String, Object> summary = service.getSubscriptionSummary("PRODUCTION");
        assertEquals(1L, summary.get("currentlyValidCount"));
        assertEquals(1L, summary.get("trialActive"));

        // 3. 15 秒冷却期内再次同步直接返回 D1 快照，不重复打 RevenueCat API（仍维持 2 次调用）
        service.setNowMs(FIXED_NOW_MS + 5000L);
        mockMvc.perform(post("/api/users/{userId}/subscription/sync", USER_UUID))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.currentlyActive").value(true));
        verify(restTemplate, times(2)).exchange(
            eq("https://api.revenuecat.com/v1/subscribers/" + USER_UUID),
            eq(HttpMethod.GET),
            any(HttpEntity.class),
            eq(String.class)
        );

        // 4. 非法 UUID 或不存在的用户通过真实 HTTP 返回 400
        mockMvc.perform(post("/api/users/not-a-uuid/subscription/sync"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.success").value(false));
        mockMvc.perform(post("/api/users/11111111-2222-3333-4444-555566667777/subscription/sync"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void webConfigRestTemplateNeverRequestsUnsupportedBrotliAndDecompressesRealGzipRevenueCatResponse() throws Exception {
        WebConfig webConfig = new WebConfig();
        PoolingHttpClientConnectionManager cm = webConfig.poolingHttpClientConnectionManager();
        CloseableHttpClient httpClient = webConfig.httpClient(cm);
        RestTemplate realRestTemplate = webConfig.restTemplate(httpClient);

        AtomicReference<String> seenAcceptEncoding = new AtomicReference<>();
        String payload =
            "{\"subscriber\":{" +
            "\"original_app_user_id\":\"" + USER_UUID + "\"," +
            "\"entitlements\":{\"pro\":{\"product_identifier\":\"pro_year\",\"purchase_date\":\"2026-12-01T10:00:00Z\",\"expires_date\":\"2027-12-01T10:00:00Z\"}}," +
            "\"subscriptions\":{\"pro_year\":{\"period_type\":\"normal\",\"purchase_date\":\"2026-12-01T10:00:00Z\",\"expires_date\":\"2027-12-01T10:00:00Z\",\"store\":\"play_store\",\"is_sandbox\":false,\"store_transaction_id\":\"GPA.GZIP.REAL.001\"}}" +
            "}}";
        ByteArrayOutputStream gzBuf = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(gzBuf)) {
            gz.write(payload.getBytes(StandardCharsets.UTF_8));
        }
        byte[] gzipped = gzBuf.toByteArray();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/subscribers/", exchange -> {
            seenAcceptEncoding.set(exchange.getRequestHeaders().getFirst("Accept-Encoding"));
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            exchange.sendResponseHeaders(200, gzipped.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(gzipped);
            }
        });
        server.start();
        try {
            d1Util.existingUsers.add(USER_UUID);
            config.setApiBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
            injectField(UserSubscriptionServiceImpl.class, service, "restTemplate", realRestTemplate);

            UserSubscriptionDto dto = service.syncUserFromRevenueCatApi(USER_UUID);
            assertNotNull(dto);
            assertTrue(dto.isCurrentlyActive());
            assertEquals("active", dto.getStatus());
            assertEquals("pro_year", dto.getProductId());

            String acceptEncoding = seenAcceptEncoding.get();
            assertNotNull(acceptEncoding);
            assertTrue(acceptEncoding.toLowerCase().contains("gzip"), "Expected gzip in Accept-Encoding: " + acceptEncoding);
            assertFalse(acceptEncoding.toLowerCase().contains("br"), "Apache HttpClient 4.5 cannot auto-decompress Brotli: " + acceptEncoding);
        } finally {
            server.stop(0);
            httpClient.close();
            cm.close();
        }
    }
}
