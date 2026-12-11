package com.example.cursorquitterweb.service;

import com.example.cursorquitterweb.dto.RevenueCatWebhookResult;
import com.example.cursorquitterweb.dto.UserSubscriptionDto;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 用户订阅状态管理与 RevenueCat 同步服务接口。
 */
public interface UserSubscriptionService {

    /**
     * 判断 Webhook / 管理接口鉴权令牌是否已配置。
     */
    boolean isWebhookAuthConfigured();

    /**
     * 恒定时间校验 Authorization 请求头（支持裸令牌或 Bearer 前缀）。
     */
    boolean verifyAuthorizationHeader(String authorizationHeader);

    /**
     * 幂等处理 RevenueCat Webhook 回调并更新 user_subscriptions。
     */
    RevenueCatWebhookResult handleRevenueCatWebhook(String rawPayload);

    /**
     * 按主键查询单个用户的当前订阅快照（1 row read）。
     */
    Optional<UserSubscriptionDto> getUserSubscription(String userId);

    /**
     * 汇总订阅状态分布（可按 environment=PRODUCTION/SANDBOX 过滤）。
     */
    Map<String, Object> getSubscriptionSummary(String environment);

    /**
     * 通过 RevenueCat REST API v1 主动拉取并同步单个用户订阅状态（用于历史存量补刷或异常核对）。
     */
    UserSubscriptionDto syncUserFromRevenueCatApi(String userId);

    /**
     * 客户端在匿名购买并执行 Purchases.logIn(userId) 后主动触发的轻量同步：
     * 校验 userId 为有效已存在用户、做短时防抖，并将订阅快照从匿名 ID 及时对齐到正式 userId。
     */
    UserSubscriptionDto syncUserAfterClientLogin(String userId);

    /**
     * 批量同步多个用户的历史存量订阅状态（单批最多 100 人）。
     */
    Map<String, Object> syncUsersBatchFromRevenueCatApi(List<String> userIds);
}
