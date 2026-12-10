-- Quitter 社区拟真种子人设与延迟滴灌任务表（纯增量，不改动任何已有表与历史帖子）
-- 适用数据库：Cloudflare D1 (nofap)

CREATE TABLE IF NOT EXISTS community_seed_personas (
    persona_key TEXT PRIMARY KEY,
    user_id TEXT NOT NULL UNIQUE,
    nickname TEXT NOT NULL,
    avatar_url TEXT,
    country_code TEXT NOT NULL,
    emoji_country TEXT NOT NULL,
    language_code TEXT NOT NULL,
    archetype TEXT NOT NULL,
    tone_notes TEXT NOT NULL,
    age INTEGER NOT NULL,
    timezone_offset_hours INTEGER NOT NULL DEFAULT 0,
    streak_days INTEGER NOT NULL DEFAULT 1,
    best_record INTEGER NOT NULL DEFAULT 1,
    restart_count INTEGER NOT NULL DEFAULT 0,
    last_post_at TEXT,
    last_comment_at TEXT,
    last_streak_tick_date TEXT,
    is_active INTEGER NOT NULL DEFAULT 1,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_community_seed_personas_active_lang
    ON community_seed_personas(is_active, language_code, last_post_at);

CREATE TABLE IF NOT EXISTS community_drip_jobs (
    job_id TEXT PRIMARY KEY,
    plan_date TEXT NOT NULL,
    job_type TEXT NOT NULL,
    status TEXT NOT NULL,
    scheduled_at TEXT NOT NULL,
    persona_key TEXT,
    target_post_id TEXT,
    target_comment_id TEXT,
    payload_json TEXT,
    attempt_count INTEGER NOT NULL DEFAULT 0,
    last_error TEXT,
    locked_by TEXT,
    locked_at TEXT,
    created_at TEXT NOT NULL,
    updated_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_due
    ON community_drip_jobs(status, scheduled_at ASC);

CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_plan_type
    ON community_drip_jobs(plan_date, job_type);

CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_target_post
    ON community_drip_jobs(target_post_id, job_type);
