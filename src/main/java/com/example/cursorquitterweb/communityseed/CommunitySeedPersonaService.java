package com.example.cursorquitterweb.communityseed;

import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.EntityMapper;
import com.example.cursorquitterweb.util.LogUtil;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 管理社区种子人设池的建表、幂等初始化、连续戒色天数推进与防刷屏选人。
 */
@Service
public class CommunitySeedPersonaService {

    private static final Logger logger = LogUtil.getLogger(CommunitySeedPersonaService.class);

    public static final class PersonaState {
        private final String personaKey;
        private final UUID userId;
        private final String nickname;
        private final String avatarUrl;
        private final String countryCode;
        private final String emojiCountry;
        private final String languageCode;
        private final String archetype;
        private final String toneNotes;
        private final int age;
        private final int timezoneOffsetHours;
        private final int streakDays;
        private final int bestRecord;
        private final int restartCount;
        private final OffsetDateTime lastPostAt;
        private final OffsetDateTime lastCommentAt;
        private final String lastStreakTickDate;

        public PersonaState(String personaKey,
                            UUID userId,
                            String nickname,
                            String avatarUrl,
                            String countryCode,
                            String emojiCountry,
                            String languageCode,
                            String archetype,
                            String toneNotes,
                            int age,
                            int timezoneOffsetHours,
                            int streakDays,
                            int bestRecord,
                            int restartCount,
                            OffsetDateTime lastPostAt,
                            OffsetDateTime lastCommentAt,
                            String lastStreakTickDate) {
            this.personaKey = personaKey;
            this.userId = userId;
            this.nickname = nickname;
            this.avatarUrl = avatarUrl;
            this.countryCode = countryCode;
            this.emojiCountry = emojiCountry;
            this.languageCode = languageCode;
            this.archetype = archetype;
            this.toneNotes = toneNotes;
            this.age = age;
            this.timezoneOffsetHours = timezoneOffsetHours;
            this.streakDays = streakDays;
            this.bestRecord = bestRecord;
            this.restartCount = restartCount;
            this.lastPostAt = lastPostAt;
            this.lastCommentAt = lastCommentAt;
            this.lastStreakTickDate = lastStreakTickDate;
        }

        public String getPersonaKey() { return personaKey; }
        public UUID getUserId() { return userId; }
        public String getNickname() { return nickname; }
        public String getAvatarUrl() { return avatarUrl; }
        public String getCountryCode() { return countryCode; }
        public String getEmojiCountry() { return emojiCountry; }
        public String getLanguageCode() { return languageCode; }
        public String getArchetype() { return archetype; }
        public String getToneNotes() { return toneNotes; }
        public int getAge() { return age; }
        public int getTimezoneOffsetHours() { return timezoneOffsetHours; }
        public int getStreakDays() { return streakDays; }
        public int getBestRecord() { return bestRecord; }
        public int getRestartCount() { return restartCount; }
        public OffsetDateTime getLastPostAt() { return lastPostAt; }
        public OffsetDateTime getLastCommentAt() { return lastCommentAt; }
        public String getLastStreakTickDate() { return lastStreakTickDate; }
    }

    @Autowired
    private CloudflareD1Util d1Util;

    @Autowired
    private CommunitySeedProperties properties;

    private volatile boolean initialized = false;
    private final Object initLock = new Object();
    private final Random random = new Random();

    /**
     * 幂等初始化 D1 表、官方 Kiko 导师账号；仅在开启假人发帖时才初始化 40 位全球假人人设。
     */
    public void ensureReady() {
        if (initialized) {
            return;
        }
        synchronized (initLock) {
            if (initialized) {
                return;
            }
            createTablesIfNotExist();
            ensureKikoMentorReady();
            if (properties != null && properties.isSeedPostsEnabled()) {
                seedMissingPersonas();
            }
            initialized = true;
        }
    }

    /**
     * 确保官方 Kiko 导师在 D1 users 表中有稳定且完整的资料行（不写 lastlogin_time，避免挤占排行榜）。
     * 若配置更新了昵称或固定头像地址，启动初始化时自动同步刷新。
     */
    public void ensureKikoMentorReady() {
        String kikoUserId = SeedPersonaCatalog.KIKO_MENTOR_USER_ID.toString();
        String kikoNickname = resolveKikoNickname();
        String kikoAvatarUrl = resolveKikoAvatarUrl();
        OffsetDateTime nowUtc = OffsetDateTime.now(ZoneOffset.UTC);
        String nowStr = EntityMapper.offsetDateTimeToString(nowUtc);

        Map<String, Object> existingUser = d1Util.queryOne(
            "SELECT id, nickname, avatar_url FROM users WHERE id = ? LIMIT 1",
            kikoUserId
        );
        if (existingUser == null) {
            OffsetDateTime regTime = nowUtc.minusDays(365);
            String regStr = EntityMapper.offsetDateTimeToString(regTime);
            d1Util.execute(
                "INSERT OR IGNORE INTO users (" +
                    "id, nickname, avatar_url, gender, countryCode, emojiCountry, language, " +
                    "registration_time, challenge_reset_time, best_record, quit_reason, age, restart_count, created_at, updated_at" +
                ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                kikoUserId,
                kikoNickname,
                kikoAvatarUrl,
                0,
                "AI",
                SeedPersonaCatalog.KIKO_DEFAULT_EMOJI_COUNTRY,
                "en",
                regStr,
                regStr,
                365,
                "Kiko · Your 24/7 AI recovery mentor",
                25,
                0,
                regStr,
                nowStr
            );
            LogUtil.logInfo(logger, "已初始化官方 Kiko 戒色导师账号: userId={}, nickname={}, avatar={}",
                kikoUserId, kikoNickname, kikoAvatarUrl);
            return;
        }

        String currentNickname = EntityMapper.getString(existingUser, "nickname");
        String currentAvatar = EntityMapper.getString(existingUser, "avatar_url");
        if (!kikoNickname.equals(currentNickname) || !kikoAvatarUrl.equals(currentAvatar)) {
            d1Util.execute(
                "UPDATE users SET nickname = ?, avatar_url = ?, emojiCountry = ?, updated_at = ? WHERE id = ?",
                kikoNickname, kikoAvatarUrl, SeedPersonaCatalog.KIKO_DEFAULT_EMOJI_COUNTRY, nowStr, kikoUserId
            );
            LogUtil.logInfo(logger, "已同步刷新官方 Kiko 戒色导师头像与昵称: nickname={}, avatar={}",
                kikoNickname, kikoAvatarUrl);
        }
    }

    /**
     * 获取官方 Kiko 导师资料对象，供真实用户帖子暖评使用。
     */
    public PersonaState getKikoMentorProfile() {
        ensureReady();
        return new PersonaState(
            SeedPersonaCatalog.KIKO_MENTOR_KEY,
            SeedPersonaCatalog.KIKO_MENTOR_USER_ID,
            resolveKikoNickname(),
            resolveKikoAvatarUrl(),
            "AI",
            SeedPersonaCatalog.KIKO_DEFAULT_EMOJI_COUNTRY,
            "en",
            "KIKO_RECOVERY_MENTOR",
            "warm, grounded, perceptive recovery companion who talks beside the user naturally without lecturing",
            25,
            0,
            365,
            365,
            0,
            null,
            null,
            null
        );
    }

    private String resolveKikoNickname() {
        if (properties != null && properties.getKikoNickname() != null && !properties.getKikoNickname().trim().isEmpty()) {
            return properties.getKikoNickname().trim();
        }
        return SeedPersonaCatalog.KIKO_DEFAULT_NICKNAME;
    }

    private String resolveKikoAvatarUrl() {
        if (properties != null && properties.getKikoAvatarUrl() != null && !properties.getKikoAvatarUrl().trim().isEmpty()) {
            return properties.getKikoAvatarUrl().trim();
        }
        return SeedPersonaCatalog.KIKO_DEFAULT_AVATAR_URL;
    }

    private void createTablesIfNotExist() {
        // 使用 d1Util.query 执行 DDL：任何 D1/网络报错都会显式抛异常，避免 execute() 静默吞异常导致误标记 initialized=true
        d1Util.query(
            "CREATE TABLE IF NOT EXISTS community_seed_personas (" +
                "persona_key TEXT PRIMARY KEY," +
                "user_id TEXT NOT NULL UNIQUE," +
                "nickname TEXT NOT NULL," +
                "avatar_url TEXT," +
                "country_code TEXT NOT NULL," +
                "emoji_country TEXT NOT NULL," +
                "language_code TEXT NOT NULL," +
                "archetype TEXT NOT NULL," +
                "tone_notes TEXT NOT NULL," +
                "age INTEGER NOT NULL," +
                "timezone_offset_hours INTEGER NOT NULL DEFAULT 0," +
                "streak_days INTEGER NOT NULL DEFAULT 1," +
                "best_record INTEGER NOT NULL DEFAULT 1," +
                "restart_count INTEGER NOT NULL DEFAULT 0," +
                "last_post_at TEXT," +
                "last_comment_at TEXT," +
                "last_streak_tick_date TEXT," +
                "is_active INTEGER NOT NULL DEFAULT 1," +
                "created_at TEXT NOT NULL," +
                "updated_at TEXT NOT NULL" +
            ")",
            Collections.emptyList()
        );
        d1Util.query(
            "CREATE INDEX IF NOT EXISTS idx_community_seed_personas_active_lang " +
                "ON community_seed_personas(is_active, language_code, last_post_at)",
            Collections.emptyList()
        );
        d1Util.query(
            "CREATE TABLE IF NOT EXISTS community_drip_jobs (" +
                "job_id TEXT PRIMARY KEY," +
                "plan_date TEXT NOT NULL," +
                "job_type TEXT NOT NULL," +
                "status TEXT NOT NULL," +
                "scheduled_at TEXT NOT NULL," +
                "persona_key TEXT," +
                "target_post_id TEXT," +
                "target_comment_id TEXT," +
                "payload_json TEXT," +
                "attempt_count INTEGER NOT NULL DEFAULT 0," +
                "last_error TEXT," +
                "locked_by TEXT," +
                "locked_at TEXT," +
                "created_at TEXT NOT NULL," +
                "updated_at TEXT NOT NULL" +
            ")",
            Collections.emptyList()
        );
        d1Util.query(
            "CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_due " +
                "ON community_drip_jobs(status, scheduled_at ASC)",
            Collections.emptyList()
        );
        d1Util.query(
            "CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_plan_type " +
                "ON community_drip_jobs(plan_date, job_type)",
            Collections.emptyList()
        );
        d1Util.query(
            "CREATE INDEX IF NOT EXISTS idx_community_drip_jobs_target_post " +
                "ON community_drip_jobs(target_post_id, job_type)",
            Collections.emptyList()
        );
    }

    private void seedMissingPersonas() {
        List<Map<String, Object>> existingRows = d1Util.queryList("SELECT persona_key FROM community_seed_personas");
        Set<String> existingKeys = new HashSet<>();
        if (existingRows != null) {
            for (Map<String, Object> row : existingRows) {
                String key = EntityMapper.getString(row, "persona_key");
                if (key != null) {
                    existingKeys.add(key);
                }
            }
        }

        List<SeedPersonaCatalog.PersonaDefinition> allDefs = SeedPersonaCatalog.getAll();
        if (existingKeys.size() >= allDefs.size()) {
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String todayStr = now.toLocalDate().toString();
        String nowStr = EntityMapper.offsetDateTimeToString(now);
        int insertedCount = 0;

        for (int i = 0; i < allDefs.size(); i++) {
            SeedPersonaCatalog.PersonaDefinition def = allDefs.get(i);
            if (existingKeys.contains(def.getPersonaKey())) {
                continue;
            }
            ensureUserRowExists(def, now, i);

            String insertPersonaSql =
                "INSERT OR IGNORE INTO community_seed_personas (" +
                    "persona_key, user_id, nickname, avatar_url, country_code, emoji_country, language_code, " +
                    "archetype, tone_notes, age, timezone_offset_hours, streak_days, best_record, restart_count, " +
                    "last_streak_tick_date, is_active, created_at, updated_at" +
                ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)";
            d1Util.execute(
                insertPersonaSql,
                def.getPersonaKey(),
                def.getUserId().toString(),
                def.getNickname(),
                "",
                def.getCountryCode(),
                def.getEmojiCountry(),
                def.getLanguageCode(),
                def.getArchetype(),
                def.getToneNotes(),
                def.getAge(),
                def.getTimezoneOffsetHours(),
                def.getInitialStreakDays(),
                def.getInitialBestRecord(),
                def.getInitialRestartCount(),
                todayStr,
                nowStr,
                nowStr
            );
            insertedCount++;
        }

        if (insertedCount > 0) {
            LogUtil.logInfo(logger, "已幂等初始化 {} 位社区拟真种子人设（总目录 {} 位）", insertedCount, allDefs.size());
        }
    }

    private void ensureUserRowExists(SeedPersonaCatalog.PersonaDefinition def, OffsetDateTime nowUtc, int index) {
        Map<String, Object> existingUser = d1Util.queryOne("SELECT id FROM users WHERE id = ? LIMIT 1", def.getUserId().toString());
        if (existingUser != null) {
            return;
        }
        // 让注册时间自然分散在过去 35 ~ 160 天，避免 40 个号同秒建号
        int regDaysAgo = 35 + ((index * 19) % 125);
        OffsetDateTime regTime = nowUtc.minusDays(regDaysAgo).minusHours((index * 5) % 24);
        OffsetDateTime challengeResetTime = nowUtc.minusDays(def.getInitialStreakDays()).minusHours((index * 3) % 12);

        // 不写 lastlogin_time，确保种子账号不会挤占真实用户的 Top 200 挑战排行榜，但点击主页资料与历史帖子完全正常
        // 使用 INSERT OR IGNORE 防止极小概率下的多节点并发首次建号冲突
        d1Util.execute(
            "INSERT OR IGNORE INTO users (" +
                "id, nickname, avatar_url, gender, countryCode, emojiCountry, language, " +
                "registration_time, challenge_reset_time, best_record, quit_reason, age, restart_count, created_at, updated_at" +
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
            def.getUserId().toString(),
            def.getNickname(),
            "",
            1,
            def.getCountryCode(),
            def.getEmojiCountry(),
            def.getLanguageCode(),
            EntityMapper.offsetDateTimeToString(regTime),
            EntityMapper.offsetDateTimeToString(challengeResetTime),
            def.getInitialBestRecord(),
            def.getQuitReason(),
            def.getAge(),
            def.getInitialRestartCount(),
            EntityMapper.offsetDateTimeToString(regTime),
            EntityMapper.offsetDateTimeToString(nowUtc)
        );
    }

    /**
     * 每日自然推进种子人设的戒色天数（偶尔模拟真实复发归零，且控制上限不霸占排行榜前排）。
     */
    public void tickDailyStreaksIfNeeded(LocalDate utcDate) {
        ensureReady();
        String todayStr = utcDate.toString();
        List<Map<String, Object>> dueRows = d1Util.queryList(
            "SELECT * FROM community_seed_personas WHERE is_active = 1 AND (last_streak_tick_date IS NULL OR last_streak_tick_date < ?)",
            todayStr
        );
        if (dueRows == null || dueRows.isEmpty()) {
            return;
        }

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        String nowStr = EntityMapper.offsetDateTimeToString(now);

        for (Map<String, Object> row : dueRows) {
            PersonaState state = mapRow(row);
            int nextStreak;
            int nextBest = state.getBestRecord();
            int nextRestart = state.getRestartCount();

            // 贴合真实戒色曲线：前 14 天复发率明显更高 (~9%/天)，稳定期后降至 ~3.5%/天，保证人设池里常驻 Day 0~1 的真实失败者
            double relapseProb = state.getStreakDays() <= 14 ? 0.09 : 0.035;
            boolean naturalRelapse = state.getStreakDays() >= 48
                || (state.getStreakDays() >= 2 && random.nextDouble() < relapseProb);
            if (naturalRelapse) {
                nextStreak = 0;
                nextRestart = nextRestart + 1;
                nextBest = Math.max(nextBest, state.getStreakDays());
            } else {
                nextStreak = state.getStreakDays() + 1;
                nextBest = Math.max(nextBest, nextStreak);
            }

            d1Util.execute(
                "UPDATE community_seed_personas SET streak_days = ?, best_record = ?, restart_count = ?, last_streak_tick_date = ?, updated_at = ? " +
                    "WHERE persona_key = ? AND (last_streak_tick_date IS NULL OR last_streak_tick_date < ?)",
                nextStreak, nextBest, nextRestart, todayStr, nowStr, state.getPersonaKey(), todayStr
            );

            OffsetDateTime newResetTime = now.minusDays(nextStreak).minusHours(random.nextInt(8));
            d1Util.execute(
                "UPDATE users SET challenge_reset_time = ?, best_record = ?, restart_count = ?, updated_at = ? WHERE id = ?",
                EntityMapper.offsetDateTimeToString(newResetTime), nextBest, nextRestart, nowStr, state.getUserId().toString()
            );
        }
        LogUtil.logInfo(logger, "已完成 {} 位社区种子人设的每日连续天数自然演进（日期 {}）", dueRows.size(), todayStr);
    }

    public List<PersonaState> listActivePersonas() {
        ensureReady();
        List<Map<String, Object>> rows = d1Util.queryList("SELECT * FROM community_seed_personas WHERE is_active = 1");
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<PersonaState> result = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            result.add(mapRow(row));
        }
        return result;
    }

    public PersonaState findByKey(String personaKey) {
        if (personaKey == null || personaKey.trim().isEmpty()) {
            return null;
        }
        ensureReady();
        Map<String, Object> row = d1Util.queryOne(
            "SELECT * FROM community_seed_personas WHERE persona_key = ? LIMIT 1",
            personaKey
        );
        return row == null ? null : mapRow(row);
    }

    public boolean isSeedUserId(UUID userId) {
        if (userId == null) {
            return false;
        }
        return SeedPersonaCatalog.getAllSeedUserIds().contains(userId)
            || SeedPersonaCatalog.isKikoMentorUserId(userId);
    }

    /**
     * 按语言偏好与冷却期抽取发帖作者。
     */
    public PersonaState pickPostAuthor(boolean wantEnglish, Set<String> excludeKeys, Instant now) {
        List<PersonaState> all = listActivePersonas();
        if (all.isEmpty()) {
            return null;
        }
        long cooldownSeconds = properties.getPersonaPostCooldownHours() * 3600L;
        List<PersonaState> primary = new ArrayList<>();
        List<PersonaState> relaxedLanguage = new ArrayList<>();

        for (PersonaState p : all) {
            if (excludeKeys != null && excludeKeys.contains(p.getPersonaKey())) {
                continue;
            }
            boolean isEn = "en".equalsIgnoreCase(p.getLanguageCode());
            boolean cooledDown = p.getLastPostAt() == null
                || p.getLastPostAt().toInstant().plusSeconds(cooldownSeconds).isBefore(now);
            if (isEn == wantEnglish && cooledDown) {
                primary.add(p);
            } else if (cooledDown) {
                relaxedLanguage.add(p);
            }
        }

        List<PersonaState> pool = !primary.isEmpty() ? primary : (!relaxedLanguage.isEmpty() ? relaxedLanguage : all);
        return pool.get(random.nextInt(pool.size()));
    }

    /**
     * 为帖子抽取评论人设（支持优先同语种，兼顾冷却与不重复）。
     */
    public PersonaState pickCommenter(String preferredLanguage,
                                      Set<String> excludePersonaKeys,
                                      boolean preferSameLanguage,
                                      Instant now) {
        List<PersonaState> all = listActivePersonas();
        if (all.isEmpty()) {
            return null;
        }
        long cooldownSeconds = properties.getPersonaCommentCooldownHours() * 3600L;
        List<PersonaState> sameLangCooled = new ArrayList<>();
        List<PersonaState> anyCooled = new ArrayList<>();
        List<PersonaState> anyEligible = new ArrayList<>();

        for (PersonaState p : all) {
            if (excludePersonaKeys != null && excludePersonaKeys.contains(p.getPersonaKey())) {
                continue;
            }
            anyEligible.add(p);
            boolean cooled = p.getLastCommentAt() == null
                || p.getLastCommentAt().toInstant().plusSeconds(cooldownSeconds).isBefore(now);
            if (cooled) {
                anyCooled.add(p);
                if (preferredLanguage != null && preferredLanguage.equalsIgnoreCase(p.getLanguageCode())) {
                    sameLangCooled.add(p);
                }
            }
        }

        if (preferSameLanguage && !sameLangCooled.isEmpty()) {
            return sameLangCooled.get(random.nextInt(sameLangCooled.size()));
        }
        if (!anyCooled.isEmpty()) {
            return anyCooled.get(random.nextInt(anyCooled.size()));
        }
        if (!anyEligible.isEmpty()) {
            return anyEligible.get(random.nextInt(anyEligible.size()));
        }
        return all.get(random.nextInt(all.size()));
    }

    public void markPosted(String personaKey, OffsetDateTime now) {
        String nowStr = EntityMapper.offsetDateTimeToString(now);
        d1Util.execute(
            "UPDATE community_seed_personas SET last_post_at = ?, updated_at = ? WHERE persona_key = ?",
            nowStr, nowStr, personaKey
        );
    }

    /**
     * 模拟一次真实的实时破戒归零：同步把 community_seed_personas 与 users 表的重置时间、复发次数归零到 Day 0，
     * 返回更新后的最新状态，确保失败帖正文、个人主页与星球徽章 100% 一致。
     */
    public PersonaState recordLiveRelapse(PersonaState current, OffsetDateTime nowUtc) {
        if (current == null) {
            return null;
        }
        int nextBest = Math.max(current.getBestRecord(), current.getStreakDays());
        int nextRestart = current.getRestartCount() + 1;
        String nowStr = EntityMapper.offsetDateTimeToString(nowUtc);
        String todayStr = nowUtc.toLocalDate().toString();

        d1Util.execute(
            "UPDATE community_seed_personas SET streak_days = 0, best_record = ?, restart_count = ?, last_streak_tick_date = ?, updated_at = ? WHERE persona_key = ?",
            nextBest, nextRestart, todayStr, nowStr, current.getPersonaKey()
        );
        d1Util.execute(
            "UPDATE users SET challenge_reset_time = ?, best_record = ?, restart_count = ?, updated_at = ? WHERE id = ?",
            nowStr, nextBest, nextRestart, nowStr, current.getUserId().toString()
        );
        return new PersonaState(
            current.getPersonaKey(), current.getUserId(), current.getNickname(), current.getAvatarUrl(),
            current.getCountryCode(), current.getEmojiCountry(), current.getLanguageCode(),
            current.getArchetype(), current.getToneNotes(), current.getAge(), current.getTimezoneOffsetHours(),
            0, nextBest, nextRestart, current.getLastPostAt(), current.getLastCommentAt(), todayStr
        );
    }

    public void markCommented(String personaKey, OffsetDateTime now) {
        String nowStr = EntityMapper.offsetDateTimeToString(now);
        d1Util.execute(
            "UPDATE community_seed_personas SET last_comment_at = ?, updated_at = ? WHERE persona_key = ?",
            nowStr, nowStr, personaKey
        );
    }

    private PersonaState mapRow(Map<String, Object> row) {
        return new PersonaState(
            EntityMapper.getString(row, "persona_key"),
            EntityMapper.getUUID(row, "user_id"),
            EntityMapper.getString(row, "nickname"),
            EntityMapper.getString(row, "avatar_url"),
            EntityMapper.getString(row, "country_code"),
            EntityMapper.getString(row, "emoji_country"),
            EntityMapper.getString(row, "language_code"),
            EntityMapper.getString(row, "archetype"),
            EntityMapper.getString(row, "tone_notes"),
            defaultInt(EntityMapper.getInteger(row, "age"), 25),
            defaultInt(EntityMapper.getInteger(row, "timezone_offset_hours"), 0),
            defaultInt(EntityMapper.getInteger(row, "streak_days"), 1),
            defaultInt(EntityMapper.getInteger(row, "best_record"), 1),
            defaultInt(EntityMapper.getInteger(row, "restart_count"), 0),
            EntityMapper.getOffsetDateTime(row, "last_post_at"),
            EntityMapper.getOffsetDateTime(row, "last_comment_at"),
            EntityMapper.getString(row, "last_streak_tick_date")
        );
    }

    private int defaultInt(Integer value, int fallback) {
        return value != null ? value : fallback;
    }
}
