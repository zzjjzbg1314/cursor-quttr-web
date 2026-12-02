-- Quittr RevenueCat 订阅状态与 Webhook 审计表（纯增量，不改动任何已有表及索引）
-- 适用数据库：Cloudflare D1 (nofap)

CREATE TABLE IF NOT EXISTS user_subscriptions (
    user_id TEXT PRIMARY KEY,
    original_app_user_id TEXT,
    status TEXT NOT NULL,
    entitlement_id TEXT,
    is_active INTEGER NOT NULL DEFAULT 0,
    is_trial INTEGER NOT NULL DEFAULT 0,
    will_renew INTEGER NOT NULL DEFAULT 0,
    product_id TEXT,
    store TEXT,
    environment TEXT,
    period_type TEXT,
    purchased_at TEXT,
    expires_at TEXT,
    country_code TEXT,
    currency TEXT,
    price_usd REAL,
    price_in_purchased_currency REAL,
    cancel_reason TEXT,
    expiration_reason TEXT,
    original_transaction_id TEXT,
    last_event_id TEXT,
    last_event_type TEXT,
    last_event_at TEXT,
    last_event_timestamp_ms INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_user_subscriptions_active_env_expires
    ON user_subscriptions(is_active, environment, expires_at DESC);

CREATE INDEX IF NOT EXISTS idx_user_subscriptions_status_updated
    ON user_subscriptions(status, updated_at DESC);

CREATE INDEX IF NOT EXISTS idx_user_subscriptions_original_app_user
    ON user_subscriptions(original_app_user_id);

CREATE TABLE IF NOT EXISTS revenuecat_webhook_events (
    event_id TEXT PRIMARY KEY,
    event_type TEXT NOT NULL,
    user_id TEXT,
    original_app_user_id TEXT,
    product_id TEXT,
    store TEXT,
    environment TEXT,
    period_type TEXT,
    purchased_at TEXT,
    expires_at TEXT,
    country_code TEXT,
    currency TEXT,
    price_usd REAL,
    price_in_purchased_currency REAL,
    event_timestamp_ms INTEGER,
    raw_payload TEXT,
    received_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_rc_events_user_ts
    ON revenuecat_webhook_events(user_id, event_timestamp_ms DESC);

CREATE INDEX IF NOT EXISTS idx_rc_events_type_ts
    ON revenuecat_webhook_events(event_type, event_timestamp_ms DESC);
