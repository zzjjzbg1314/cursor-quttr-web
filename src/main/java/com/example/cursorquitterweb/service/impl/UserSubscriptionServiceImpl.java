package com.example.cursorquitterweb.service.impl;

import com.example.cursorquitterweb.config.RevenueCatConfig;
import com.example.cursorquitterweb.dto.RevenueCatWebhookResult;
import com.example.cursorquitterweb.dto.UserSubscriptionDto;
import com.example.cursorquitterweb.service.UserSubscriptionService;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.EntityMapper;
import com.example.cursorquitterweb.util.LogUtil;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestTemplate;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * RevenueCat 订阅 Webhook 幂等落库、单用户查询及历史存量同步服务实现。
 * 仅操作新增的 user_subscriptions 与 revenuecat_webhook_events 表，不影响任何已有业务表与索引。
 */
@Service
public class UserSubscriptionServiceImpl implements UserSubscriptionService {

    private static final Logger logger = LogUtil.getLogger(UserSubscriptionServiceImpl.class);

    private static final int MAX_RAW_PAYLOAD_LENGTH = 16000;
    private static final int MAX_BATCH_SYNC_SIZE = 100;
    private static final long CLIENT_SYNC_COOLDOWN_MS = 15_000L;
    private static final long CLIENT_SYNC_NONE_COOLDOWN_MS = 3_000L;
    private static final int MAX_COOLDOWN_CACHE_SIZE = 4096;

    private static final String SELECT_USER_EXISTS_SQL =
        "SELECT 1 FROM users WHERE id = ? LIMIT 1";

    private static final String INSERT_EVENT_SQL =
        "INSERT OR IGNORE INTO revenuecat_webhook_events (" +
        "event_id, event_type, user_id, original_app_user_id, product_id, store, environment, period_type, " +
        "purchased_at, expires_at, country_code, currency, price_usd, price_in_purchased_currency, " +
        "event_timestamp_ms, raw_payload, received_at" +
        ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String SELECT_SUBSCRIPTION_BY_USER_SQL =
        "SELECT user_id, original_app_user_id, status, entitlement_id, is_active, is_trial, will_renew, " +
        "product_id, store, environment, period_type, purchased_at, expires_at, country_code, currency, " +
        "price_usd, price_in_purchased_currency, cancel_reason, expiration_reason, original_transaction_id, " +
        "last_event_id, last_event_type, last_event_at, last_event_timestamp_ms, created_at, updated_at " +
        "FROM user_subscriptions WHERE user_id = ? LIMIT 1";

    private static final String UPSERT_SUBSCRIPTION_SQL =
        "INSERT INTO user_subscriptions (" +
        "user_id, original_app_user_id, status, entitlement_id, is_active, is_trial, will_renew, " +
        "product_id, store, environment, period_type, purchased_at, expires_at, country_code, currency, " +
        "price_usd, price_in_purchased_currency, cancel_reason, expiration_reason, original_transaction_id, " +
        "last_event_id, last_event_type, last_event_at, last_event_timestamp_ms, created_at, updated_at" +
        ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) " +
        "ON CONFLICT(user_id) DO UPDATE SET " +
        "original_app_user_id = COALESCE(excluded.original_app_user_id, user_subscriptions.original_app_user_id), " +
        "status = excluded.status, " +
        "entitlement_id = COALESCE(excluded.entitlement_id, user_subscriptions.entitlement_id), " +
        "is_active = excluded.is_active, " +
        "is_trial = excluded.is_trial, " +
        "will_renew = excluded.will_renew, " +
        "product_id = COALESCE(excluded.product_id, user_subscriptions.product_id), " +
        "store = COALESCE(excluded.store, user_subscriptions.store), " +
        "environment = COALESCE(excluded.environment, user_subscriptions.environment), " +
        "period_type = COALESCE(excluded.period_type, user_subscriptions.period_type), " +
        "purchased_at = COALESCE(excluded.purchased_at, user_subscriptions.purchased_at), " +
        "expires_at = COALESCE(excluded.expires_at, user_subscriptions.expires_at), " +
        "country_code = COALESCE(excluded.country_code, user_subscriptions.country_code), " +
        "currency = COALESCE(excluded.currency, user_subscriptions.currency), " +
        "price_usd = COALESCE(excluded.price_usd, user_subscriptions.price_usd), " +
        "price_in_purchased_currency = COALESCE(excluded.price_in_purchased_currency, user_subscriptions.price_in_purchased_currency), " +
        "cancel_reason = excluded.cancel_reason, " +
        "expiration_reason = excluded.expiration_reason, " +
        "original_transaction_id = COALESCE(excluded.original_transaction_id, user_subscriptions.original_transaction_id), " +
        "last_event_id = excluded.last_event_id, " +
        "last_event_type = excluded.last_event_type, " +
        "last_event_at = excluded.last_event_at, " +
        "last_event_timestamp_ms = excluded.last_event_timestamp_ms, " +
        "updated_at = excluded.updated_at";

    private static final String MARK_TRANSFERRED_SQL =
        "UPDATE user_subscriptions SET status = 'transferred', is_active = 0, will_renew = 0, " +
        "last_event_id = ?, last_event_type = 'TRANSFER', last_event_at = ?, last_event_timestamp_ms = ?, updated_at = ? " +
        "WHERE user_id = ?";

    private static final String MARK_ANONYMOUS_ALIAS_MERGED_BY_ID_SQL =
        "UPDATE user_subscriptions SET status = 'transferred', is_active = 0, will_renew = 0, " +
        "last_event_id = ?, last_event_type = 'ALIAS_SYNC', last_event_at = ?, last_event_timestamp_ms = ?, updated_at = ? " +
        "WHERE user_id = ? AND is_active = 1";

    private static final String MARK_ANONYMOUS_ALIAS_MERGED_BY_TX_SQL =
        "UPDATE user_subscriptions SET status = 'transferred', is_active = 0, will_renew = 0, " +
        "last_event_id = ?, last_event_type = 'ALIAS_SYNC', last_event_at = ?, last_event_timestamp_ms = ?, updated_at = ? " +
        "WHERE user_id LIKE '$RCAnonymousID:%' AND original_transaction_id = ? AND is_active = 1";

    @Autowired
    private CloudflareD1Util d1Util;

    @Autowired
    private RevenueCatConfig revenueCatConfig;

    @Autowired
    private RestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConcurrentHashMap<String, Long> clientSyncNextAllowedAtMs = new ConcurrentHashMap<>();

    protected long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    @Override
    public boolean isWebhookAuthConfigured() {
        String configured = revenueCatConfig != null ? revenueCatConfig.getWebhookAuthToken() : null;
        return configured != null && !configured.trim().isEmpty();
    }

    @Override
    public boolean verifyAuthorizationHeader(String authorizationHeader) {
        if (!isWebhookAuthConfigured() || authorizationHeader == null) {
            return false;
        }
        String expected = revenueCatConfig.getWebhookAuthToken().trim();
        String provided = authorizationHeader.trim();
        if (provided.isEmpty()) {
            return false;
        }
        if (constantTimeEquals(expected, provided)) {
            return true;
        }
        String normalizedExpected = stripBearerPrefix(expected);
        String normalizedProvided = stripBearerPrefix(provided);
        return !normalizedExpected.isEmpty() && constantTimeEquals(normalizedExpected, normalizedProvided);
    }

    @Override
    public RevenueCatWebhookResult handleRevenueCatWebhook(String rawPayload) {
        if (rawPayload == null || rawPayload.trim().isEmpty()) {
            throw new IllegalArgumentException("Webhook 请求体不能为空");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawPayload);
        } catch (Exception e) {
            throw new IllegalArgumentException("Webhook JSON 解析失败: " + e.getMessage(), e);
        }
        if (root == null || !root.isObject()) {
            throw new IllegalArgumentException("Webhook JSON 格式无效");
        }

        JsonNode event = root.has("event") && root.get("event").isObject() ? root.get("event") : root;
        String eventType = normalizeUpper(readText(event, "type"));
        if (eventType == null) {
            throw new IllegalArgumentException("Webhook 缺少 event.type");
        }

        String eventId = readText(event, "id");
        if (eventId == null) {
            eventId = "rc_auto_" + UUID.randomUUID().toString();
        }

        if ("TEST".equals(eventType)) {
            logger.info("收到 RevenueCat TEST 连通性回调，eventId={}", eventId);
            return new RevenueCatWebhookResult(eventId, eventType, null, "ignored_test", "ok");
        }

        long nowMs = currentTimeMillis();
        String nowIso = toUtcIsoString(nowMs);
        Long eventTimestampMs = readLong(event, "event_timestamp_ms");
        long effectiveEventTs = eventTimestampMs != null ? eventTimestampMs.longValue() : nowMs;
        String eventAtIso = toUtcIsoString(effectiveEventTs);

        String environment = normalizeUpper(readText(event, "environment"));
        if (environment == null) {
            environment = "PRODUCTION";
        }

        String originalAppUserId = readText(event, "original_app_user_id");
        String userId = "TRANSFER".equals(eventType)
            ? resolvePreferredId(readStringList(event.get("transferred_to")), originalAppUserId)
            : resolvePrimaryUserId(event);

        String productId = readText(event, "product_id");
        String store = normalizeUpper(readText(event, "store"));
        String periodType = normalizeUpper(readText(event, "period_type"));
        Long purchasedAtMs = readLong(event, "purchased_at_ms");
        Long expirationAtMs = readLong(event, "expiration_at_ms");
        String purchasedAtIso = purchasedAtMs != null ? toUtcIsoString(purchasedAtMs.longValue()) : null;
        String expiresAtIso = expirationAtMs != null ? toUtcIsoString(expirationAtMs.longValue()) : null;
        String countryCode = normalizeUpper(readText(event, "country_code"));
        String currency = normalizeUpper(readText(event, "currency"));
        Double priceUsd = readDouble(event, "price");
        Double priceInPurchasedCurrency = readDouble(event, "price_in_purchased_currency");
        String cancelReason = normalizeUpper(readText(event, "cancel_reason"));
        String expirationReason = normalizeUpper(readText(event, "expiration_reason"));
        String originalTransactionId = readText(event, "original_transaction_id");
        String entitlementId = resolveEntitlementId(event);

        // 1. 原子幂等写入审计流水表（event_id 为主键）
        String truncatedPayload = rawPayload.length() > MAX_RAW_PAYLOAD_LENGTH
            ? rawPayload.substring(0, MAX_RAW_PAYLOAD_LENGTH)
            : rawPayload;
        int inserted = d1Util.execute(
            INSERT_EVENT_SQL,
            eventId,
            eventType,
            userId,
            originalAppUserId,
            productId,
            store,
            environment,
            periodType,
            purchasedAtIso,
            expiresAtIso,
            countryCode,
            currency,
            priceUsd,
            priceInPurchasedCurrency,
            effectiveEventTs,
            truncatedPayload,
            nowIso
        );
        if (inserted == 0) {
            logger.info("忽略重复的 RevenueCat Webhook 事件，eventId={}, type={}, userId={}", eventId, eventType, userId);
            return new RevenueCatWebhookResult(eventId, eventType, userId, "duplicate", null);
        }

        if ("SANDBOX".equals(environment) && revenueCatConfig != null && !revenueCatConfig.isAllowSandbox()) {
            logger.info("按配置忽略 SANDBOX 订阅状态落库，仅记录流水，eventId={}, userId={}", eventId, userId);
            return new RevenueCatWebhookResult(eventId, eventType, userId, "ignored_sandbox", null);
        }

        if ("TRANSFER".equals(eventType)) {
            return handleTransferEvent(event, eventId, userId, environment, eventAtIso, effectiveEventTs, nowIso);
        }

        if (userId == null) {
            logger.warn("RevenueCat Webhook 缺少有效用户标识，仅记录流水，eventId={}, type={}", eventId, eventType);
            return new RevenueCatWebhookResult(eventId, eventType, null, "ignored_no_user_id", null);
        }

        // 2. 查当前用户快照（主键单行查询，1 row read）
        Map<String, Object> existingRow = d1Util.queryOne(SELECT_SUBSCRIPTION_BY_USER_SQL, userId);
        if (existingRow != null && !existingRow.isEmpty()) {
            String existingEnv = normalizeUpper(EntityMapper.getString(existingRow, "environment"));
            if ("PRODUCTION".equals(existingEnv) && "SANDBOX".equals(environment)) {
                logger.info("跳过 SANDBOX 事件覆盖已有 PRODUCTION 订阅，userId={}, eventId={}", userId, eventId);
                return new RevenueCatWebhookResult(
                    eventId, eventType, userId, "ignored_sandbox_over_prod", EntityMapper.getString(existingRow, "status")
                );
            }

            Long existingEventTs = EntityMapper.getLong(existingRow, "last_event_timestamp_ms");
            if (existingEventTs != null && existingEventTs.longValue() > 0 && effectiveEventTs < existingEventTs.longValue()) {
                logger.info("跳过乱序旧事件，userId={}, eventId={}, incomingTs={}, existingTs={}",
                    userId, eventId, effectiveEventTs, existingEventTs);
                return new RevenueCatWebhookResult(
                    eventId, eventType, userId, "ignored_out_of_order", EntityMapper.getString(existingRow, "status")
                );
            }

            if ("EXPIRATION".equals(eventType) && expirationAtMs != null) {
                Long existingExpiresMs = parseIsoToEpochMs(EntityMapper.getString(existingRow, "expires_at"));
                if (existingExpiresMs != null && expirationAtMs.longValue() < existingExpiresMs.longValue()) {
                    logger.info("跳过旧周期迟到的 EXPIRATION 事件，userId={}, eventId={}", userId, eventId);
                    return new RevenueCatWebhookResult(
                        eventId, eventType, userId, "ignored_stale_expiration", EntityMapper.getString(existingRow, "status")
                    );
                }
            }
        }

        // 3. 推导订阅状态
        DerivedSubscriptionState derived = deriveStateFromWebhook(
            eventType, periodType, cancelReason, expirationAtMs, nowMs, existingRow
        );
        if (derived == null) {
            logger.info("非核心状态变更事件仅落审计流水，eventId={}, type={}, userId={}", eventId, eventType, userId);
            return new RevenueCatWebhookResult(eventId, eventType, userId, "recorded_only", null);
        }

        // 4. 原子 UPSERT 到 user_subscriptions
        d1Util.execute(
            UPSERT_SUBSCRIPTION_SQL,
            userId,
            originalAppUserId,
            derived.status,
            entitlementId,
            derived.isActive ? 1 : 0,
            derived.isTrial ? 1 : 0,
            derived.willRenew ? 1 : 0,
            productId,
            store,
            environment,
            periodType,
            purchasedAtIso,
            expiresAtIso,
            countryCode,
            currency,
            priceUsd,
            priceInPurchasedCurrency,
            cancelReason,
            expirationReason,
            originalTransactionId,
            eventId,
            eventType,
            eventAtIso,
            effectiveEventTs,
            nowIso,
            nowIso
        );

        logger.info("已更新用户订阅快照，userId={}, eventType={}, status={}, active={}, trial={}, env={}",
            userId, eventType, derived.status, derived.isActive, derived.isTrial, environment);
        return new RevenueCatWebhookResult(eventId, eventType, userId, "processed", derived.status);
    }

    private RevenueCatWebhookResult handleTransferEvent(
        JsonNode event,
        String eventId,
        String toUserId,
        String environment,
        String eventAtIso,
        long effectiveEventTs,
        String nowIso
    ) {
        List<String> fromIds = readStringList(event.get("transferred_from"));
        if (toUserId == null || fromIds.isEmpty()) {
            return new RevenueCatWebhookResult(eventId, "TRANSFER", toUserId, "recorded_only", null);
        }

        Map<String, Object> sourceRow = null;
        String sourceUserId = null;
        for (String candidate : fromIds) {
            if (candidate == null || candidate.trim().isEmpty() || candidate.equals(toUserId)) {
                continue;
            }
            Map<String, Object> row = d1Util.queryOne(SELECT_SUBSCRIPTION_BY_USER_SQL, candidate);
            if (row != null && !row.isEmpty()) {
                sourceRow = row;
                sourceUserId = candidate;
                break;
            }
        }

        if (sourceRow == null) {
            logger.info("TRANSFER 事件源账号尚未落库，仅记录流水，eventId={}, toUserId={}", eventId, toUserId);
            return new RevenueCatWebhookResult(eventId, "TRANSFER", toUserId, "recorded_only", null);
        }

        String sourceStatus = EntityMapper.getString(sourceRow, "status");
        if (sourceStatus == null || sourceStatus.trim().isEmpty()) {
            sourceStatus = "active";
        }
        String sourceEnv = EntityMapper.getString(sourceRow, "environment");
        String effectiveEnv = sourceEnv != null ? sourceEnv : environment;

        d1Util.execute(
            UPSERT_SUBSCRIPTION_SQL,
            toUserId,
            EntityMapper.getString(sourceRow, "original_app_user_id"),
            sourceStatus,
            EntityMapper.getString(sourceRow, "entitlement_id"),
            toIntFlag(sourceRow.get("is_active")),
            toIntFlag(sourceRow.get("is_trial")),
            toIntFlag(sourceRow.get("will_renew")),
            EntityMapper.getString(sourceRow, "product_id"),
            EntityMapper.getString(sourceRow, "store"),
            effectiveEnv,
            EntityMapper.getString(sourceRow, "period_type"),
            EntityMapper.getString(sourceRow, "purchased_at"),
            EntityMapper.getString(sourceRow, "expires_at"),
            EntityMapper.getString(sourceRow, "country_code"),
            EntityMapper.getString(sourceRow, "currency"),
            toDoubleObject(sourceRow.get("price_usd")),
            toDoubleObject(sourceRow.get("price_in_purchased_currency")),
            EntityMapper.getString(sourceRow, "cancel_reason"),
            EntityMapper.getString(sourceRow, "expiration_reason"),
            EntityMapper.getString(sourceRow, "original_transaction_id"),
            eventId,
            "TRANSFER",
            eventAtIso,
            effectiveEventTs,
            nowIso,
            nowIso
        );

        d1Util.execute(MARK_TRANSFERRED_SQL, eventId, eventAtIso, effectiveEventTs, nowIso, sourceUserId);
        logger.info("已完成订阅 TRANSFER 迁移，fromUserId={}, toUserId={}, status={}", sourceUserId, toUserId, sourceStatus);
        return new RevenueCatWebhookResult(eventId, "TRANSFER", toUserId, "processed", sourceStatus);
    }

    @Override
    public Optional<UserSubscriptionDto> getUserSubscription(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> row = d1Util.queryOne(SELECT_SUBSCRIPTION_BY_USER_SQL, userId.trim());
        if (row == null || row.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(mapRowToDto(row, currentTimeMillis()));
    }

    @Override
    public Map<String, Object> getSubscriptionSummary(String environment) {
        String normalizedEnv = normalizeUpper(environment);
        List<Map<String, Object>> rows;
        if (normalizedEnv != null) {
            String sql =
                "SELECT status, is_active, is_trial, COUNT(*) AS cnt " +
                "FROM user_subscriptions WHERE environment = ? " +
                "GROUP BY status, is_active, is_trial";
            rows = d1Util.queryList(sql, normalizedEnv);
        } else {
            String sql =
                "SELECT status, is_active, is_trial, COUNT(*) AS cnt " +
                "FROM user_subscriptions " +
                "GROUP BY status, is_active, is_trial";
            rows = d1Util.queryList(sql);
        }

        long totalRecords = 0L;
        long activeTotal = 0L;
        long trialActive = 0L;
        long paidActive = 0L;
        Map<String, Long> byStatus = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String status = EntityMapper.getString(row, "status");
            if (status == null) {
                status = "unknown";
            }
            Long cntObj = EntityMapper.getLong(row, "cnt");
            long cnt = cntObj != null ? cntObj.longValue() : 0L;
            totalRecords += cnt;
            byStatus.put(status, (byStatus.containsKey(status) ? byStatus.get(status).longValue() : 0L) + cnt);
            boolean active = toIntFlag(row.get("is_active")) == 1;
            boolean trial = toIntFlag(row.get("is_trial")) == 1;
            if (active) {
                activeTotal += cnt;
                if (trial) {
                    trialActive += cnt;
                } else {
                    paidActive += cnt;
                }
            }
        }

        String nowIso = toUtcIsoString(currentTimeMillis());
        long currentlyValidCount;
        if (normalizedEnv != null) {
            currentlyValidCount = d1Util.queryLong(
                "SELECT COUNT(*) AS cnt FROM user_subscriptions " +
                "WHERE is_active = 1 AND environment = ? AND (expires_at IS NULL OR expires_at > ?)",
                normalizedEnv, nowIso
            );
        } else {
            currentlyValidCount = d1Util.queryLong(
                "SELECT COUNT(*) AS cnt FROM user_subscriptions " +
                "WHERE is_active = 1 AND (expires_at IS NULL OR expires_at > ?)",
                nowIso
            );
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("environment", normalizedEnv != null ? normalizedEnv : "ALL");
        summary.put("totalRecords", totalRecords);
        summary.put("currentlyValidCount", currentlyValidCount);
        summary.put("activeTotal", activeTotal);
        summary.put("paidActive", paidActive);
        summary.put("trialActive", trialActive);
        summary.put("byStatus", byStatus);
        summary.put("checkedAt", nowIso);
        return summary;
    }

    @Override
    public UserSubscriptionDto syncUserFromRevenueCatApi(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new IllegalArgumentException("userId 不能为空");
        }
        String apiKey = revenueCatConfig != null ? revenueCatConfig.getApiSecretKey() : null;
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalStateException("未配置 revenuecat.api-secret-key（环境变量 REVENUECAT_SECRET_API_KEY）");
        }
        String trimmedUserId = userId.trim();
        String baseUrl = revenueCatConfig.getApiBaseUrl();
        if (baseUrl == null || baseUrl.trim().isEmpty()) {
            baseUrl = "https://api.revenuecat.com/v1";
        }
        if (baseUrl.endsWith("/")) {
            baseUrl = baseUrl.substring(0, baseUrl.length() - 1);
        }
        String url = baseUrl + "/subscribers/" + urlEncode(trimmedUserId);

        HttpHeaders headers = new HttpHeaders();
        headers.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        headers.set("Accept-Encoding", "gzip, deflate");
        headers.set("Authorization", "Bearer " + apiKey.trim());
        HttpEntity<Void> entity = new HttpEntity<>(headers);

        ResponseEntity<String> response;
        try {
            response = restTemplate.exchange(url, HttpMethod.GET, entity, String.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode() == HttpStatus.NOT_FOUND) {
                return UserSubscriptionDto.none(trimmedUserId);
            }
            throw new RuntimeException("调用 RevenueCat API 失败: HTTP " + e.getStatusCode(), e);
        }

        if (!response.getStatusCode().is2xxSuccessful() || response.getBody() == null) {
            throw new RuntimeException("调用 RevenueCat API 返回异常状态: " + response.getStatusCode());
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(response.getBody());
        } catch (Exception e) {
            logger.error(
                "解析 RevenueCat Subscriber 响应失败: userId={}, contentEncoding={}, contentType={}, bodyLen={}",
                trimmedUserId,
                response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING),
                response.getHeaders().getContentType(),
                response.getBody().length(),
                e
            );
            throw new RuntimeException("解析 RevenueCat Subscriber 响应失败", e);
        }

        JsonNode subscriber = root.get("subscriber");
        if (subscriber == null || !subscriber.isObject()) {
            return UserSubscriptionDto.none(trimmedUserId);
        }

        JsonNode entitlements = subscriber.get("entitlements");
        JsonNode subscriptions = subscriber.get("subscriptions");
        String configuredEntitlement = revenueCatConfig.getEntitlementId();
        if (configuredEntitlement == null || configuredEntitlement.trim().isEmpty()) {
            configuredEntitlement = "pro";
        }

        JsonNode targetEntitlement = null;
        String resolvedEntitlementId = null;
        if (entitlements != null && entitlements.isObject()) {
            if (entitlements.has(configuredEntitlement) && entitlements.get(configuredEntitlement).isObject()) {
                targetEntitlement = entitlements.get(configuredEntitlement);
                resolvedEntitlementId = configuredEntitlement;
            } else {
                Iterator<Map.Entry<String, JsonNode>> it = entitlements.fields();
                if (it.hasNext()) {
                    Map.Entry<String, JsonNode> entry = it.next();
                    if (entry.getValue() != null && entry.getValue().isObject()) {
                        resolvedEntitlementId = entry.getKey();
                        targetEntitlement = entry.getValue();
                    }
                }
            }
        }

        String productId = targetEntitlement != null ? readText(targetEntitlement, "product_identifier") : null;
        JsonNode subNode = null;
        if (subscriptions != null && subscriptions.isObject()) {
            if (productId != null && subscriptions.has(productId) && subscriptions.get(productId).isObject()) {
                subNode = subscriptions.get(productId);
            } else {
                // 选择到期时间最晚（或永久）的订阅项
                long bestExp = Long.MIN_VALUE;
                Iterator<Map.Entry<String, JsonNode>> it = subscriptions.fields();
                while (it.hasNext()) {
                    Map.Entry<String, JsonNode> entry = it.next();
                    JsonNode candidate = entry.getValue();
                    if (candidate == null || !candidate.isObject()) {
                        continue;
                    }
                    Long expMs = parseIsoToEpochMs(readText(candidate, "expires_date"));
                    long score = expMs == null ? Long.MAX_VALUE : expMs.longValue();
                    if (subNode == null || score > bestExp) {
                        subNode = candidate;
                        productId = entry.getKey();
                        bestExp = score;
                    }
                }
            }
        }

        if (targetEntitlement == null && subNode == null) {
            return UserSubscriptionDto.none(trimmedUserId);
        }

        long nowMs = currentTimeMillis();
        String nowIso = toUtcIsoString(nowMs);
        String originalAppUserId = readText(subscriber, "original_app_user_id");
        String purchasedAt = subNode != null ? readText(subNode, "purchase_date")
            : (targetEntitlement != null ? readText(targetEntitlement, "purchase_date") : null);
        String expiresAt = subNode != null ? readText(subNode, "expires_date")
            : (targetEntitlement != null ? readText(targetEntitlement, "expires_date") : null);
        Long expiresAtMs = parseIsoToEpochMs(expiresAt);

        String periodType = subNode != null ? normalizeUpper(readText(subNode, "period_type")) : null;
        String store = subNode != null ? normalizeUpper(readText(subNode, "store")) : null;
        boolean isSandbox = subNode != null && subNode.has("is_sandbox") && subNode.get("is_sandbox").asBoolean(false);
        String environment = isSandbox ? "SANDBOX" : "PRODUCTION";

        String refundedAt = subNode != null ? readText(subNode, "refunded_at") : null;
        String unsubscribeDetectedAt = subNode != null ? readText(subNode, "unsubscribe_detected_at") : null;
        String billingIssuesDetectedAt = subNode != null ? readText(subNode, "billing_issues_detected_at") : null;
        String gracePeriodExpires = subNode != null ? readText(subNode, "grace_period_expires_date") : null;
        Long gracePeriodMs = parseIsoToEpochMs(gracePeriodExpires);
        String originalTxId = subNode != null ? readText(subNode, "store_transaction_id") : null;

        boolean isTrial = "TRIAL".equals(periodType) || "INTRO".equals(periodType);
        boolean unexpired = (expiresAtMs == null) || (expiresAtMs.longValue() > nowMs);
        boolean inGrace = gracePeriodMs != null && gracePeriodMs.longValue() > nowMs;

        String status;
        boolean isActive;
        boolean willRenew;
        if (refundedAt != null && !refundedAt.isEmpty()) {
            status = "refunded";
            isActive = false;
            willRenew = false;
        } else if (!unexpired && !inGrace) {
            status = "expired";
            isActive = false;
            willRenew = false;
        } else if (billingIssuesDetectedAt != null && !billingIssuesDetectedAt.isEmpty()) {
            status = "billing_issue";
            isActive = true;
            willRenew = true;
        } else if (unsubscribeDetectedAt != null && !unsubscribeDetectedAt.isEmpty()) {
            status = "cancelled_active";
            isActive = true;
            willRenew = false;
        } else {
            status = isTrial ? "trial" : "active";
            isActive = true;
            willRenew = true;
        }

        // 不允许 SANDBOX 同步覆盖已有 PRODUCTION 记录
        Map<String, Object> existingRow = d1Util.queryOne(SELECT_SUBSCRIPTION_BY_USER_SQL, trimmedUserId);
        if (existingRow != null && !existingRow.isEmpty()) {
            String existingEnv = normalizeUpper(EntityMapper.getString(existingRow, "environment"));
            if ("PRODUCTION".equals(existingEnv) && "SANDBOX".equals(environment)) {
                return mapRowToDto(existingRow, nowMs);
            }
        }

        // 若该订阅最初通过匿名 $RCAnonymousID 下单（Webhook 已落过地区/币种/金额），
        // RevenueCat v1 Subscriber API 不返回财务字段，合并到正式 userId 前先从旧匿名行继承财务元数据。
        String inheritedCountryCode = null;
        String inheritedCurrency = null;
        Double inheritedPriceUsd = null;
        Double inheritedPriceLocal = null;
        String effectiveOriginalTxId = originalTxId;
        if (!trimmedUserId.startsWith("$RCAnonymousID:")
            && originalAppUserId != null
            && originalAppUserId.startsWith("$RCAnonymousID:")
            && !originalAppUserId.equals(trimmedUserId)) {
            Map<String, Object> anonRow = d1Util.queryOne(SELECT_SUBSCRIPTION_BY_USER_SQL, originalAppUserId);
            if (anonRow != null && !anonRow.isEmpty()) {
                inheritedCountryCode = EntityMapper.getString(anonRow, "country_code");
                inheritedCurrency = EntityMapper.getString(anonRow, "currency");
                inheritedPriceUsd = toDoubleObject(anonRow.get("price_usd"));
                inheritedPriceLocal = toDoubleObject(anonRow.get("price_in_purchased_currency"));
                if (effectiveOriginalTxId == null || effectiveOriginalTxId.trim().isEmpty()) {
                    effectiveOriginalTxId = EntityMapper.getString(anonRow, "original_transaction_id");
                }
            }
        }

        String syncEventId = "api_sync:" + trimmedUserId + ":" + nowMs;
        d1Util.execute(
            UPSERT_SUBSCRIPTION_SQL,
            trimmedUserId,
            originalAppUserId,
            status,
            resolvedEntitlementId,
            isActive ? 1 : 0,
            isTrial ? 1 : 0,
            willRenew ? 1 : 0,
            productId,
            store,
            environment,
            periodType,
            purchasedAt,
            expiresAt,
            inheritedCountryCode,
            inheritedCurrency,
            inheritedPriceUsd,
            inheritedPriceLocal,
            refundedAt != null ? "CUSTOMER_SUPPORT" : (unsubscribeDetectedAt != null ? "UNSUBSCRIBE" : null),
            !unexpired ? "EXPIRED" : null,
            effectiveOriginalTxId,
            syncEventId,
            "API_SYNC",
            nowIso,
            nowMs,
            nowIso,
            nowIso
        );

        // 匿名下单后调用 Purchases.logIn(userId) 触发静默 Alias 合并时，RevenueCat 不会下发 TRANSFER Webhook；
        // 主动同步写入正式 userId 后，顺手把对应的旧 $RCAnonymousID 活跃行标记为 transferred，防止汇总统计重复计数。
        if (!trimmedUserId.startsWith("$RCAnonymousID:")) {
            if (originalAppUserId != null
                && originalAppUserId.startsWith("$RCAnonymousID:")
                && !originalAppUserId.equals(trimmedUserId)) {
                d1Util.execute(
                    MARK_ANONYMOUS_ALIAS_MERGED_BY_ID_SQL,
                    syncEventId,
                    nowIso,
                    nowMs,
                    nowIso,
                    originalAppUserId
                );
            }
            if (effectiveOriginalTxId != null && !effectiveOriginalTxId.trim().isEmpty()) {
                String txTrimmed = effectiveOriginalTxId.trim();
                d1Util.execute(
                    MARK_ANONYMOUS_ALIAS_MERGED_BY_TX_SQL,
                    syncEventId,
                    nowIso,
                    nowMs,
                    nowIso,
                    txTrimmed
                );
                // Google Play 续费订单号形如 GPA.xxx..0，同步剥离续费后缀再兜底清理初始匿名订单行
                int dotDotIdx = txTrimmed.indexOf("..");
                if (dotDotIdx > 0) {
                    d1Util.execute(
                        MARK_ANONYMOUS_ALIAS_MERGED_BY_TX_SQL,
                        syncEventId,
                        nowIso,
                        nowMs,
                        nowIso,
                        txTrimmed.substring(0, dotDotIdx)
                    );
                }
            }
        }

        UserSubscriptionDto dto = new UserSubscriptionDto();
        dto.setUserId(trimmedUserId);
        dto.setOriginalAppUserId(originalAppUserId);
        dto.setStatus(status);
        dto.setEntitlementId(resolvedEntitlementId);
        dto.setActive(isActive);
        dto.setCurrentlyActive(isActive && (unexpired || inGrace));
        dto.setTrial(isTrial);
        dto.setWillRenew(willRenew);
        dto.setProductId(productId);
        dto.setStore(store);
        dto.setEnvironment(environment);
        dto.setPeriodType(periodType);
        dto.setPurchasedAt(purchasedAt);
        dto.setExpiresAt(expiresAt);
        dto.setCountryCode(inheritedCountryCode);
        dto.setCurrency(inheritedCurrency);
        dto.setPriceUsd(inheritedPriceUsd);
        dto.setPriceInPurchasedCurrency(inheritedPriceLocal);
        dto.setOriginalTransactionId(effectiveOriginalTxId);
        dto.setLastEventId(syncEventId);
        dto.setLastEventType("API_SYNC");
        dto.setLastEventAt(nowIso);
        dto.setUpdatedAt(nowIso);
        return dto;
    }

    @Override
    public UserSubscriptionDto syncUserAfterClientLogin(String userId) {
        if (userId == null || userId.trim().isEmpty()) {
            throw new IllegalArgumentException("userId 不能为空");
        }
        String trimmedUserId = userId.trim().toLowerCase(Locale.ROOT);
        if (!isValidUuid(trimmedUserId)) {
            throw new IllegalArgumentException("userId 格式无效");
        }
        Map<String, Object> userRow = d1Util.queryOne(SELECT_USER_EXISTS_SQL, trimmedUserId);
        if (userRow == null || userRow.isEmpty()) {
            throw new IllegalArgumentException("用户不存在");
        }

        long nowMs = currentTimeMillis();
        Long nextAllowedMs = clientSyncNextAllowedAtMs.get(trimmedUserId);
        if (nextAllowedMs != null && nowMs < nextAllowedMs.longValue()) {
            return getUserSubscription(trimmedUserId)
                .orElseGet(() -> UserSubscriptionDto.none(trimmedUserId));
        }

        // 先执行同步，成功后再按结果写入差异化冷却：
        // - 命中有效/历史订阅：15 秒防抖；
        // - 暂未查到订阅（可能 RevenueCat Alias 刚提交存在毫秒级传播延迟）：仅 3 秒短防抖，方便客户端快速重试；
        // - 网络/5xx 异常：不写冷却，允许立即重试。
        UserSubscriptionDto dto = syncUserFromRevenueCatApi(trimmedUserId);
        if (clientSyncNextAllowedAtMs.size() >= MAX_COOLDOWN_CACHE_SIZE) {
            clientSyncNextAllowedAtMs.clear();
        }
        long cooldownMs = (dto != null && !"none".equalsIgnoreCase(dto.getStatus()))
            ? CLIENT_SYNC_COOLDOWN_MS
            : CLIENT_SYNC_NONE_COOLDOWN_MS;
        clientSyncNextAllowedAtMs.put(trimmedUserId, nowMs + cooldownMs);
        return dto;
    }

    @Override
    public Map<String, Object> syncUsersBatchFromRevenueCatApi(List<String> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            throw new IllegalArgumentException("userIds 不能为空");
        }
        if (userIds.size() > MAX_BATCH_SYNC_SIZE) {
            throw new IllegalArgumentException("单次批量同步最多支持 " + MAX_BATCH_SYNC_SIZE + " 个用户");
        }
        int synced = 0;
        int noSubscription = 0;
        int failed = 0;
        List<Map<String, String>> errors = new ArrayList<>();

        for (String userId : userIds) {
            if (userId == null || userId.trim().isEmpty()) {
                continue;
            }
            try {
                UserSubscriptionDto dto = syncUserFromRevenueCatApi(userId);
                if ("none".equals(dto.getStatus())) {
                    noSubscription++;
                } else {
                    synced++;
                }
            } catch (Exception e) {
                failed++;
                Map<String, String> err = new HashMap<>();
                err.put("userId", userId);
                err.put("error", e.getMessage());
                errors.add(err);
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", userIds.size());
        result.put("synced", synced);
        result.put("noSubscription", noSubscription);
        result.put("failed", failed);
        result.put("errors", errors);
        return result;
    }

    private DerivedSubscriptionState deriveStateFromWebhook(
        String eventType,
        String periodType,
        String cancelReason,
        Long expirationAtMs,
        long nowMs,
        Map<String, Object> existingRow
    ) {
        boolean isTrialPeriod = "TRIAL".equals(periodType) || "INTRO".equals(periodType);
        if (periodType == null && existingRow != null) {
            isTrialPeriod = toIntFlag(existingRow.get("is_trial")) == 1;
        }
        boolean unexpired = (expirationAtMs == null) || (expirationAtMs.longValue() > nowMs);

        if ("INITIAL_PURCHASE".equals(eventType)
            || "RENEWAL".equals(eventType)
            || "UNCANCELLATION".equals(eventType)
            || "PRODUCT_CHANGE".equals(eventType)
            || "SUBSCRIPTION_EXTENDED".equals(eventType)
            || "TEMPORARY_ENTITLEMENT_GRANT".equals(eventType)
            || "NON_RENEWING_PURCHASE".equals(eventType)) {
            if (!unexpired) {
                return new DerivedSubscriptionState("expired", false, isTrialPeriod, false);
            }
            boolean willRenew = !"NON_RENEWING_PURCHASE".equals(eventType);
            String status = isTrialPeriod ? "trial" : "active";
            return new DerivedSubscriptionState(status, true, isTrialPeriod, willRenew);
        }

        if ("CANCELLATION".equals(eventType)) {
            if ("CUSTOMER_SUPPORT".equals(cancelReason)) {
                return new DerivedSubscriptionState("refunded", false, isTrialPeriod, false);
            }
            if (expirationAtMs != null && expirationAtMs.longValue() > nowMs) {
                return new DerivedSubscriptionState("cancelled_active", true, isTrialPeriod, false);
            }
            return new DerivedSubscriptionState("expired", false, isTrialPeriod, false);
        }

        if ("BILLING_ISSUE".equals(eventType)) {
            return new DerivedSubscriptionState("billing_issue", unexpired, isTrialPeriod, true);
        }

        if ("SUBSCRIPTION_PAUSED".equals(eventType)) {
            boolean activeNow = expirationAtMs != null && expirationAtMs.longValue() > nowMs;
            return new DerivedSubscriptionState("paused", activeNow, isTrialPeriod, false);
        }

        if ("EXPIRATION".equals(eventType)) {
            return new DerivedSubscriptionState("expired", false, isTrialPeriod, false);
        }

        return null;
    }

    private UserSubscriptionDto mapRowToDto(Map<String, Object> row, long nowMs) {
        UserSubscriptionDto dto = new UserSubscriptionDto();
        dto.setUserId(EntityMapper.getString(row, "user_id"));
        dto.setOriginalAppUserId(EntityMapper.getString(row, "original_app_user_id"));
        dto.setStatus(EntityMapper.getString(row, "status"));
        dto.setEntitlementId(EntityMapper.getString(row, "entitlement_id"));
        boolean isActive = toIntFlag(row.get("is_active")) == 1;
        dto.setActive(isActive);
        dto.setTrial(toIntFlag(row.get("is_trial")) == 1);
        dto.setWillRenew(toIntFlag(row.get("will_renew")) == 1);
        dto.setProductId(EntityMapper.getString(row, "product_id"));
        dto.setStore(EntityMapper.getString(row, "store"));
        dto.setEnvironment(EntityMapper.getString(row, "environment"));
        dto.setPeriodType(EntityMapper.getString(row, "period_type"));
        dto.setPurchasedAt(EntityMapper.getString(row, "purchased_at"));
        String expiresAt = EntityMapper.getString(row, "expires_at");
        dto.setExpiresAt(expiresAt);
        Long expiresAtMs = parseIsoToEpochMs(expiresAt);
        dto.setCurrentlyActive(isActive && (expiresAtMs == null || expiresAtMs.longValue() > nowMs));
        dto.setCountryCode(EntityMapper.getString(row, "country_code"));
        dto.setCurrency(EntityMapper.getString(row, "currency"));
        dto.setPriceUsd(toDoubleObject(row.get("price_usd")));
        dto.setPriceInPurchasedCurrency(toDoubleObject(row.get("price_in_purchased_currency")));
        dto.setCancelReason(EntityMapper.getString(row, "cancel_reason"));
        dto.setExpirationReason(EntityMapper.getString(row, "expiration_reason"));
        dto.setOriginalTransactionId(EntityMapper.getString(row, "original_transaction_id"));
        dto.setLastEventId(EntityMapper.getString(row, "last_event_id"));
        dto.setLastEventType(EntityMapper.getString(row, "last_event_type"));
        dto.setLastEventAt(EntityMapper.getString(row, "last_event_at"));
        dto.setUpdatedAt(EntityMapper.getString(row, "updated_at"));
        return dto;
    }

    private String resolvePrimaryUserId(JsonNode event) {
        List<String> candidates = new ArrayList<>();
        String appUserId = readText(event, "app_user_id");
        String originalAppUserId = readText(event, "original_app_user_id");
        if (appUserId != null) {
            candidates.add(appUserId);
        }
        if (originalAppUserId != null) {
            candidates.add(originalAppUserId);
        }
        candidates.addAll(readStringList(event.get("aliases")));
        return resolvePreferredId(candidates, null);
    }

    private String resolvePreferredId(List<String> candidates, String fallback) {
        if (candidates != null) {
            // 第一优先级：有效的 users.id UUID
            for (String candidate : candidates) {
                if (isValidUuid(candidate)) {
                    return candidate.trim();
                }
            }
            // 第二优先级：非匿名自定义 ID
            for (String candidate : candidates) {
                if (candidate != null && !candidate.trim().isEmpty() && !candidate.startsWith("$RCAnonymousID:")) {
                    return candidate.trim();
                }
            }
            // 第三优先级：保底记录匿名 ID，不丢单
            for (String candidate : candidates) {
                if (candidate != null && !candidate.trim().isEmpty()) {
                    return candidate.trim();
                }
            }
        }
        return (fallback != null && !fallback.trim().isEmpty()) ? fallback.trim() : null;
    }

    private String resolveEntitlementId(JsonNode event) {
        String preferred = revenueCatConfig != null && revenueCatConfig.getEntitlementId() != null
            ? revenueCatConfig.getEntitlementId().trim()
            : "pro";
        List<String> ids = readStringList(event.get("entitlement_ids"));
        if (!ids.isEmpty()) {
            for (String id : ids) {
                if (preferred.equalsIgnoreCase(id)) {
                    return id;
                }
            }
            return ids.get(0);
        }
        return readText(event, "entitlement_id");
    }

    private static List<String> readStringList(JsonNode node) {
        if (node == null || !node.isArray()) {
            return Collections.emptyList();
        }
        List<String> list = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && item.isTextual()) {
                String value = item.asText().trim();
                if (!value.isEmpty()) {
                    list.add(value);
                }
            }
        }
        return list;
    }

    private static String readText(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        String value = node.get(field).asText();
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static Long readLong(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode child = node.get(field);
        if (child.isNumber()) {
            return child.longValue();
        }
        if (child.isTextual()) {
            try {
                return Long.parseLong(child.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static Double readDouble(JsonNode node, String field) {
        if (node == null || !node.has(field) || node.get(field).isNull()) {
            return null;
        }
        JsonNode child = node.get(field);
        if (child.isNumber()) {
            return child.doubleValue();
        }
        if (child.isTextual()) {
            try {
                return Double.parseDouble(child.asText().trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private static String normalizeUpper(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed.toUpperCase(Locale.ROOT);
    }

    private static boolean isValidUuid(String value) {
        if (value == null || value.trim().isEmpty()) {
            return false;
        }
        try {
            UUID.fromString(value.trim());
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String toUtcIsoString(long epochMs) {
        return OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZoneOffset.UTC).toString();
    }

    private static Long parseIsoToEpochMs(String iso) {
        if (iso == null || iso.trim().isEmpty()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(iso.trim()).toInstant().toEpochMilli();
        } catch (Exception e) {
            try {
                return Instant.parse(iso.trim()).toEpochMilli();
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    private static int toIntFlag(Object value) {
        if (value == null) {
            return 0;
        }
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue() ? 1 : 0;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0 ? 1 : 0;
        }
        String s = value.toString().trim();
        return ("1".equals(s) || "true".equalsIgnoreCase(s)) ? 1 : 0;
    }

    private static Double toDoubleObject(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        try {
            return Double.parseDouble(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String stripBearerPrefix(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 7 && trimmed.substring(0, 7).equalsIgnoreCase("Bearer ")) {
            return trimmed.substring(7).trim();
        }
        return trimmed;
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(
            a.getBytes(StandardCharsets.UTF_8),
            b.getBytes(StandardCharsets.UTF_8)
        );
    }

    private static String urlEncode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final class DerivedSubscriptionState {
        final String status;
        final boolean isActive;
        final boolean isTrial;
        final boolean willRenew;

        DerivedSubscriptionState(String status, boolean isActive, boolean isTrial, boolean willRenew) {
            this.status = status;
            this.isActive = isActive;
            this.isTrial = isTrial;
            this.willRenew = willRenew;
        }
    }
}
