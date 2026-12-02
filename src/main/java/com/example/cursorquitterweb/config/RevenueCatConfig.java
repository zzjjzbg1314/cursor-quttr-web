package com.example.cursorquitterweb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * RevenueCat 订阅 Webhook 与 REST API 配置。
 */
@Configuration
@ConfigurationProperties(prefix = "revenuecat")
public class RevenueCatConfig {

    /**
     * RevenueCat Webhook Authorization 头鉴权令牌。
     * 未配置时 Webhook 与管理同步接口默认 fail-closed 拒绝写入。
     */
    private String webhookAuthToken;

    /**
     * RevenueCat Secret API Key（sk_...），用于单用户及历史存量主动同步。
     */
    private String apiSecretKey;

    /**
     * RevenueCat REST API v1 基础地址。
     */
    private String apiBaseUrl = "https://api.revenuecat.com/v1";

    /**
     * 客户端权益标识（与 Flutter SubscriptionConfig.entitlementId 对齐）。
     */
    private String entitlementId = "pro";

    /**
     * 是否记录 SANDBOX 环境回调（记录时仍严禁覆盖已有 PRODUCTION 订阅）。
     */
    private boolean allowSandbox = true;

    public String getWebhookAuthToken() {
        return webhookAuthToken;
    }

    public void setWebhookAuthToken(String webhookAuthToken) {
        this.webhookAuthToken = webhookAuthToken;
    }

    public String getApiSecretKey() {
        return apiSecretKey;
    }

    public void setApiSecretKey(String apiSecretKey) {
        this.apiSecretKey = apiSecretKey;
    }

    public String getApiBaseUrl() {
        return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
        this.apiBaseUrl = apiBaseUrl;
    }

    public String getEntitlementId() {
        return entitlementId;
    }

    public void setEntitlementId(String entitlementId) {
        this.entitlementId = entitlementId;
    }

    public boolean isAllowSandbox() {
        return allowSandbox;
    }

    public void setAllowSandbox(boolean allowSandbox) {
        this.allowSandbox = allowSandbox;
    }
}
