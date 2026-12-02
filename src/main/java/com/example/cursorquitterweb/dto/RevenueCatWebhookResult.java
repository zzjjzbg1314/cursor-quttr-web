package com.example.cursorquitterweb.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * RevenueCat Webhook 处理结果响应 DTO。
 */
public class RevenueCatWebhookResult {

    @JsonProperty("eventId")
    private String eventId;

    @JsonProperty("eventType")
    private String eventType;

    @JsonProperty("userId")
    private String userId;

    @JsonProperty("action")
    private String action;

    @JsonProperty("status")
    private String status;

    public RevenueCatWebhookResult() {}

    public RevenueCatWebhookResult(String eventId, String eventType, String userId, String action, String status) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.userId = userId;
        this.action = action;
        this.status = status;
    }

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String eventId) {
        this.eventId = eventId;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }
}
