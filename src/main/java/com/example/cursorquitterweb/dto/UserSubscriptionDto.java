package com.example.cursorquitterweb.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 用户订阅状态快照 DTO（对应 D1 表 user_subscriptions）。
 */
public class UserSubscriptionDto {

    @JsonProperty("userId")
    private String userId;

    @JsonProperty("originalAppUserId")
    private String originalAppUserId;

    @JsonProperty("status")
    private String status;

    @JsonProperty("entitlementId")
    private String entitlementId;

    @JsonProperty("isActive")
    private boolean isActive;

    /**
     * 结合当前实时时间与 expiresAt 推导的是否仍在有效期内。
     */
    @JsonProperty("currentlyActive")
    private boolean currentlyActive;

    @JsonProperty("isTrial")
    private boolean isTrial;

    @JsonProperty("willRenew")
    private boolean willRenew;

    @JsonProperty("productId")
    private String productId;

    @JsonProperty("store")
    private String store;

    @JsonProperty("environment")
    private String environment;

    @JsonProperty("periodType")
    private String periodType;

    @JsonProperty("purchasedAt")
    private String purchasedAt;

    @JsonProperty("expiresAt")
    private String expiresAt;

    @JsonProperty("countryCode")
    private String countryCode;

    @JsonProperty("currency")
    private String currency;

    @JsonProperty("priceUsd")
    private Double priceUsd;

    @JsonProperty("priceInPurchasedCurrency")
    private Double priceInPurchasedCurrency;

    @JsonProperty("cancelReason")
    private String cancelReason;

    @JsonProperty("expirationReason")
    private String expirationReason;

    @JsonProperty("originalTransactionId")
    private String originalTransactionId;

    @JsonProperty("lastEventId")
    private String lastEventId;

    @JsonProperty("lastEventType")
    private String lastEventType;

    @JsonProperty("lastEventAt")
    private String lastEventAt;

    @JsonProperty("updatedAt")
    private String updatedAt;

    public static UserSubscriptionDto none(String userId) {
        UserSubscriptionDto dto = new UserSubscriptionDto();
        dto.setUserId(userId);
        dto.setStatus("none");
        dto.setActive(false);
        dto.setCurrentlyActive(false);
        dto.setTrial(false);
        dto.setWillRenew(false);
        return dto;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getOriginalAppUserId() {
        return originalAppUserId;
    }

    public void setOriginalAppUserId(String originalAppUserId) {
        this.originalAppUserId = originalAppUserId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getEntitlementId() {
        return entitlementId;
    }

    public void setEntitlementId(String entitlementId) {
        this.entitlementId = entitlementId;
    }

    public boolean isActive() {
        return isActive;
    }

    public void setActive(boolean active) {
        isActive = active;
    }

    public boolean isCurrentlyActive() {
        return currentlyActive;
    }

    public void setCurrentlyActive(boolean currentlyActive) {
        this.currentlyActive = currentlyActive;
    }

    public boolean isTrial() {
        return isTrial;
    }

    public void setTrial(boolean trial) {
        isTrial = trial;
    }

    public boolean isWillRenew() {
        return willRenew;
    }

    public void setWillRenew(boolean willRenew) {
        this.willRenew = willRenew;
    }

    public String getProductId() {
        return productId;
    }

    public void setProductId(String productId) {
        this.productId = productId;
    }

    public String getStore() {
        return store;
    }

    public void setStore(String store) {
        this.store = store;
    }

    public String getEnvironment() {
        return environment;
    }

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    public String getPeriodType() {
        return periodType;
    }

    public void setPeriodType(String periodType) {
        this.periodType = periodType;
    }

    public String getPurchasedAt() {
        return purchasedAt;
    }

    public void setPurchasedAt(String purchasedAt) {
        this.purchasedAt = purchasedAt;
    }

    public String getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(String expiresAt) {
        this.expiresAt = expiresAt;
    }

    public String getCountryCode() {
        return countryCode;
    }

    public void setCountryCode(String countryCode) {
        this.countryCode = countryCode;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public Double getPriceUsd() {
        return priceUsd;
    }

    public void setPriceUsd(Double priceUsd) {
        this.priceUsd = priceUsd;
    }

    public Double getPriceInPurchasedCurrency() {
        return priceInPurchasedCurrency;
    }

    public void setPriceInPurchasedCurrency(Double priceInPurchasedCurrency) {
        this.priceInPurchasedCurrency = priceInPurchasedCurrency;
    }

    public String getCancelReason() {
        return cancelReason;
    }

    public void setCancelReason(String cancelReason) {
        this.cancelReason = cancelReason;
    }

    public String getExpirationReason() {
        return expirationReason;
    }

    public void setExpirationReason(String expirationReason) {
        this.expirationReason = expirationReason;
    }

    public String getOriginalTransactionId() {
        return originalTransactionId;
    }

    public void setOriginalTransactionId(String originalTransactionId) {
        this.originalTransactionId = originalTransactionId;
    }

    public String getLastEventId() {
        return lastEventId;
    }

    public void setLastEventId(String lastEventId) {
        this.lastEventId = lastEventId;
    }

    public String getLastEventType() {
        return lastEventType;
    }

    public void setLastEventType(String lastEventType) {
        this.lastEventType = lastEventType;
    }

    public String getLastEventAt() {
        return lastEventAt;
    }

    public void setLastEventAt(String lastEventAt) {
        this.lastEventAt = lastEventAt;
    }

    public String getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(String updatedAt) {
        this.updatedAt = updatedAt;
    }
}
