package com.example.cursorquitterweb.communityseed;

import com.example.cursorquitterweb.entity.Comment;
import com.example.cursorquitterweb.entity.Post;
import com.example.cursorquitterweb.service.CommentService;
import com.example.cursorquitterweb.service.CommunityContentTranslationService;
import com.example.cursorquitterweb.service.PostLikeService;
import com.example.cursorquitterweb.service.PostService;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.DeepSeekApiUtil;
import com.example.cursorquitterweb.util.EntityMapper;
import com.example.cursorquitterweb.util.LogUtil;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * 拟真社区内容编排、延迟滴灌执行与真实用户冷帖温暖托底服务。
 *
 * 核心防穿帮机制：
 * 1. 多节点分布式幂等：每日编排、冷帖托底、任务认领全部通过 Cloudflare D1 主键/条件更新原子抢占；
 * 2. 人设连续性：从 40 位固定全球人设池按冷却期抽人，帖子天数与用户资料页星球徽章严格一致；
 * 3. 时间滴灌：帖子按作者当地时间活跃窗口随机发布，评论/楼主回复/点赞分散在 10 分钟 ~ 8 小时内逐步落库；
 * 4. 质量闸门：全量传递上下文与既有评论，通过 CommunityContentQualityGuard 拦截 AI 鸡汤套话与撞车开头；
 * 5. 真人托底：扫描 20~240 分钟内仍 0 评论的真实用户帖子，仅托底 1 条紧扣正文的暖评与 2~4 个赞（若已有真人留言则自动跳过）。
 */
@Service
public class CommunitySeedOrchestratorService {

    private static final Logger logger = LogUtil.getLogger(CommunitySeedOrchestratorService.class);

    static final String JOB_DAILY_PLAN_MARKER = "DAILY_PLAN_MARKER";
    static final String JOB_SEED_POST = "SEED_POST";
    static final String JOB_SEED_COMMENT = "SEED_COMMENT";
    static final String JOB_SEED_REPLY = "SEED_REPLY";
    static final String JOB_SEED_LIKE = "SEED_LIKE";
    static final String JOB_REAL_WARMUP_COMMENT = "REAL_POST_WARMUP_COMMENT";
    static final String JOB_REAL_WARMUP_LIKE = "REAL_POST_WARMUP_LIKE";

    static final String STATUS_PENDING = "PENDING";
    static final String STATUS_RUNNING = "RUNNING";
    static final String STATUS_DONE = "DONE";
    static final String STATUS_SKIPPED = "SKIPPED";
    static final String STATUS_FAILED = "FAILED";

    private static final int MAX_JOB_ATTEMPTS = 3;
    private static final int MAX_GEN_ATTEMPTS = 3;
    private static final DateTimeFormatter UTC_ISO_FORMATTER =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    // 官方 Kiko 戒色导师多样化互动视角：每条都能根据原帖是破戒/冲动/打卡/提问自然适配，彻底杜绝复读同一招
    private static final List<String> KIKO_MENTOR_ANGLES = Collections.unmodifiableList(Arrays.asList(
        "Warm validation & gentle reframe: acknowledge the exact feeling or moment they shared without judging, and offer ONE grounded perspective shift that eases pressure or guilt.",
        "Notice their real progress: spotlight one concrete sign of self-awareness, honesty, or effort in what they wrote, and keep the encouragement calm and personal.",
        "One tailored tiny next step: reflect their exact situation first, then suggest ONE small, low-pressure action suited ONLY to what they described (never generic phone-in-kitchen clichés).",
        "Caring companion check-in: respond directly to their post with warmth, then ask ONE gentle, natural follow-up question that invites them to share how they are feeling right now.",
        "Quiet steady presence: keep it extra brief and warm (1-2 short natural sentences) so they feel genuinely heard and supported right now without being overwhelmed with advice."
    ));

    private static final List<String> COMMENT_ANGLES = Collections.unmodifiableList(Arrays.asList(
        "Brief grounded empathy: relate directly to one concrete feeling or situation in the post without preaching.",
        "Practical tip: share ONE small concrete habit or boundary that worked for you — match the exact trigger in the post (do NOT give generic advice unrelated to the post).",
        "Shared experience: briefly mention a similar day or mood you went through and how it turned out.",
        "Ultra-casual one-liner: a relaxed 4-10 word human reaction or quick nod (zero advice, zero preaching).",
        "Quick genuine follow-up question: ask ONE casual 5-14 word question about something specific they mentioned (sleep, mood, routine, or how it's going now).",
        "Gentle different experience: respectfully mention that one thing worked slightly differently for you (e.g. a different time of day or approach suited you better) — friendly and grounded, never argumentative."
    ));

    private static final List<String> STRUGGLE_SCENARIOS = Collections.unmodifiableList(Arrays.asList(
        "coming home exhausted from work or classes to an empty apartment and feeling the urge to numb out",
        "unexpected midday boredom while working or studying alone at a desk",
        "getting triggered by suggestive posts while casually browsing social media",
        "feeling irritable and restless on a Friday or Saturday night when everyone else is out",
        "waking up early on a weekend morning and lingering alone in bed too long",
        "a sudden spike in restlessness right after a heavy workout or hot shower",
        "dealing with work/exam stress and noticing the brain immediately craving an easy escape",
        "insomnia / tossing and turning at night with a racing mind",
        "feeling emotionally flat, unmotivated, or low-energy around week 1-3 (flatline)",
        "having a couple drinks with friends and noticing willpower drop once getting home"
    ));

    private static final List<String> PRACTICAL_QUESTION_SCENARIOS = Collections.unmodifiableList(Arrays.asList(
        "how others deal with flatline / low mood and zero motivation around week 2",
        "what people actually do on lonely Sunday afternoons when boredom hits hard",
        "whether deleting Instagram/TikTok completely helped or if just muting/limiting was enough",
        "how to handle stress after a brutal workday without defaulting to old habits",
        "whether working out in the evening helps urges or accidentally spikes energy at night",
        "how long it took others before morning brain fog or weird dreams settled down",
        "how to stop one small peek or scrolling slip from spiraling into a full relapse",
        "what people do in the first 10 minutes right after waking up to avoid staying in bed"
    ));

    private static final List<String> MILESTONE_SHIFTS = Collections.unmodifiableList(Arrays.asList(
        "waking up without that heavy mental fog for the first time in a while",
        "noticing I'm actually finishing tasks at work/study instead of tab-switching every 5 minutes",
        "feeling way less anxious and more eye-contact comfortable in normal conversations",
        "realizing I went most of the day without even thinking about checking my streak",
        "sleep finally feeling deeper even though urges still pop up randomly",
        "having noticeably more patience instead of snapping when small things go wrong"
    ));

    private static final List<String> RELAPSE_TRIGGERS = Collections.unmodifiableList(Arrays.asList(
        "staying up past midnight after an exhausting shift and letting my guard down",
        "convincing myself 'just a quick peek' wouldn't count and sliding straight back",
        "a stressful argument or bad day where I just wanted to shut my brain off",
        "lazy weekend morning scrolling with nothing planned for the day",
        "getting overconfident after feeling fine for several days and dropping my routines"
    ));

    private static final List<String> NEAR_MISS_OBSERVATIONS = Collections.unmodifiableList(Arrays.asList(
        "catching myself right before slipping by getting up and walking outside for 10 minutes",
        "realizing boredom hits me way harder than actual stress",
        "noticing how much calmer my evenings feel once I actually plan something small after dinner",
        "deleting a social app that kept feeding me soft triggers and feeling immediate relief",
        "noticing that the first 15 minutes of an urge feel intense, then it fades if I change rooms"
    ));

    private static final Set<Integer> MILESTONE_DAYS = Collections.unmodifiableSet(
        new HashSet<>(Arrays.asList(3, 5, 7, 10, 14, 21, 30, 40, 45))
    );

    @Autowired
    private CommunitySeedProperties properties;

    @Autowired
    private CommunitySeedPersonaService personaService;

    @Autowired
    private PostService postService;

    @Autowired
    private CommentService commentService;

    @Autowired
    private PostLikeService postLikeService;

    @Autowired
    private CommunityContentTranslationService translationService;

    @Autowired
    private DeepSeekApiUtil deepSeekApiUtil;

    @Autowired
    private CloudflareD1Util d1Util;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private final Random random = new Random();

    /**
     * 每日假人发帖编排（默认已通过 seedPostsEnabled=false 关闭）：
     * 仅在显式开启假人发帖时，才推进假人人设天数并排期 SEED_POST。
     */
    public int planDailyPostsIfNeeded() {
        if (!properties.isEnabled() || !properties.isSeedPostsEnabled()) {
            return 0;
        }
        personaService.ensureReady();

        Instant now = Instant.now();
        LocalDate utcDate = now.atZone(ZoneOffset.UTC).toLocalDate();
        personaService.tickDailyStreaksIfNeeded(utcDate);

        String planDateStr = utcDate.toString();
        String markerJobId = "daily-plan-" + planDateStr;
        String nowUtcStr = formatUtc(now);

        int claimed = d1Util.execute(
            "INSERT OR IGNORE INTO community_drip_jobs (" +
                "job_id, plan_date, job_type, status, scheduled_at, locked_by, locked_at, created_at, updated_at" +
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            markerJobId, planDateStr, JOB_DAILY_PLAN_MARKER, STATUS_DONE, nowUtcStr,
            properties.getNodeId(), nowUtcStr, nowUtcStr, nowUtcStr
        );
        if (claimed <= 0) {
            return 0;
        }

        // 顺手清理 30 天前已完结的滴灌历史记录（保留每日 marker 之外的历史明细，避免表无限增长）
        cleanupOldCompletedJobs(utcDate.minusDays(30));

        // 开启自适应补位时，每天预排候选槽位（默认 2 个错峰时段），真正到期执行时按滚动 24h 真人发帖数实时裁决发或跳过
        int dailyTarget = properties.isAdaptiveBackfillEnabled()
            ? computeAdaptiveCandidateSlots()
            : pickDailyPostCount(utcDate.getDayOfWeek());
        if (dailyTarget <= 0) {
            LogUtil.logInfo(logger, "今日 ({}) 规划发帖数为 0，跳过编排", planDateStr);
            return 0;
        }

        Set<String> chosenKeys = new HashSet<>();
        List<Instant> scheduledTimes = new ArrayList<>();
        int scheduledCount = 0;

        for (int i = 0; i < dailyTarget; i++) {
            boolean wantEnglish = random.nextDouble() < properties.getEnglishRatio();
            CommunitySeedPersonaService.PersonaState author = personaService.pickPostAuthor(wantEnglish, chosenKeys, now);
            if (author == null) {
                break;
            }
            chosenKeys.add(author.getPersonaKey());

            Instant postTime = pickRealisticPostTime(now, author.getTimezoneOffsetHours(), scheduledTimes);
            scheduledTimes.add(postTime);

            String jobId = "seed-post-" + planDateStr + "-" + UUID.randomUUID().toString().substring(0, 8);
            Map<String, Object> payload = new HashMap<>();
            payload.put("authorLanguage", author.getLanguageCode());
            payload.put("slotIndex", i + 1);

            insertPendingJob(jobId, planDateStr, JOB_SEED_POST, postTime, author.getPersonaKey(), null, null, payload, now);
            scheduledCount++;
        }

        LogUtil.logInfo(logger, "已完成今日 ({}) 社区发帖编排：计划 {} 篇（节点 {}），时间分布: {}",
            planDateStr, scheduledCount, properties.getNodeId(), scheduledTimes);
        return scheduledCount;
    }

    /**
     * 滴灌执行器：每 3 分钟扫描并原子认领到期任务，按时间顺序逐步落库帖子、评论、回复与点赞。
     */
    public int executeDueDripJobs() {
        if (!properties.isEnabled()) {
            return 0;
        }
        personaService.ensureReady();

        Instant now = Instant.now();
        recoverStaleRunningJobs(now);

        String nowUtcStr = formatUtc(now);
        List<Map<String, Object>> dueJobs = d1Util.queryList(
            "SELECT * FROM community_drip_jobs WHERE status = ? AND scheduled_at <= ? ORDER BY scheduled_at ASC LIMIT ?",
            STATUS_PENDING, nowUtcStr, properties.getDripBatchSize()
        );
        if (dueJobs == null || dueJobs.isEmpty()) {
            return 0;
        }

        int executed = 0;
        for (Map<String, Object> jobRow : dueJobs) {
            String jobId = EntityMapper.getString(jobRow, "job_id");
            if (jobId == null) {
                continue;
            }
            if (!claimJobAtomically(jobId, now)) {
                continue;
            }
            executed++;
            try {
                processClaimedJob(jobRow, now);
            } catch (Exception e) {
                int attempts = defaultInt(EntityMapper.getInteger(jobRow, "attempt_count"), 0) + 1;
                handleJobFailure(jobId, attempts, e);
            }
        }
        return executed;
    }

    /**
     * 真人冷帖温暖托底扫描器：
     * 找出发布在 1 ~ 240 分钟内、非种子/非 Kiko 账号所发、且评论数仍为 0 的真实用户帖子，
     * 默认幂等安排 1 条官方 Kiko 戒色导师的原帖母语暖评（不再发假人刷赞）。
     */
    public int scanAndScheduleRealPostWarmup() {
        if (!properties.isEnabled() || !properties.isWarmupRealPostsEnabled()) {
            return 0;
        }
        personaService.ensureReady();

        Instant now = Instant.now();
        List<Map<String, Object>> recentPosts = d1Util.queryList(
            "SELECT post_id, user_id, user_nickname, content, original_language, created_at " +
                "FROM posts WHERE is_deleted = ? ORDER BY created_at DESC LIMIT 40",
            false
        );
        if (recentPosts == null || recentPosts.isEmpty()) {
            return 0;
        }

        int scheduled = 0;
        String todayStr = now.atZone(ZoneOffset.UTC).toLocalDate().toString();

        for (Map<String, Object> row : recentPosts) {
            if (scheduled >= properties.getWarmupMaxPerScan()) {
                break;
            }
            UUID postId = EntityMapper.getUUID(row, "post_id");
            UUID authorId = EntityMapper.getUUID(row, "user_id");
            String content = EntityMapper.getString(row, "content");
            OffsetDateTime createdAt = EntityMapper.getOffsetDateTime(row, "created_at");
            if (postId == null || authorId == null || createdAt == null || content == null || content.trim().length() < 2) {
                continue;
            }
            // 仅托底真实用户帖，跳过历史假人人设帖与 Kiko 自身
            if (personaService.isSeedUserId(authorId)) {
                continue;
            }

            long ageMinutes = Duration.between(createdAt.toInstant(), now).toMinutes();
            if (ageMinutes < properties.getWarmupMinAgeMinutes() || ageMinutes > properties.getWarmupMaxAgeMinutes()) {
                continue;
            }

            // 已有任何评论则绝不插嘴，优先把互动空间留给真实社区成员
            if (countActiveComments(postId) > 0) {
                continue;
            }

            String postLang = translationService.normalizeOriginalLanguage(
                EntityMapper.getString(row, "original_language"), content);
            String warmupCommentJobId = "warmup-comment-" + postId.toString();

            if (properties.isWarmupUseKikoMentor()) {
                // Kiko 官方导师身份：100% 跟随发帖用户母语，1~3 分钟内温暖回应
                Instant commentTime = now.plus(45 + random.nextInt(135), ChronoUnit.SECONDS);
                Map<String, Object> commentPayload = new HashMap<>();
                commentPayload.put("mode", "kiko_mentor");
                commentPayload.put("targetLanguage", postLang);
                commentPayload.put("angle", pickRandom(KIKO_MENTOR_ANGLES));

                boolean inserted = insertPendingJob(
                    warmupCommentJobId, todayStr, JOB_REAL_WARMUP_COMMENT, commentTime,
                    SeedPersonaCatalog.KIKO_MENTOR_KEY, postId.toString(), null, commentPayload, now
                );
                if (!inserted) {
                    continue;
                }

                if (properties.isWarmupRealPostLikesEnabled()) {
                    scheduleWarmupLikeBursts(postId, todayStr, now);
                }

                scheduled++;
                LogUtil.logInfo(logger, "已为真实用户帖子 {}（已发 {} 分钟，0 评论，语种 {}）排期 Kiko 导师暖评",
                    postId, ageMinutes, postLang);
                continue;
            }

            CommunitySeedPersonaService.PersonaState helper =
                personaService.pickCommenter(postLang, Collections.<String>emptySet(), true, now);
            if (helper == null) {
                continue;
            }
            String commentLang = helper.getLanguageCode().equalsIgnoreCase(postLang)
                ? postLang
                : helper.getLanguageCode();

            Instant commentTime = now.plus(3 + random.nextInt(15), ChronoUnit.MINUTES);
            Map<String, Object> commentPayload = new HashMap<>();
            commentPayload.put("targetLanguage", commentLang);
            commentPayload.put("angle", COMMENT_ANGLES.get(random.nextInt(2)));

            boolean inserted = insertPendingJob(
                warmupCommentJobId, todayStr, JOB_REAL_WARMUP_COMMENT, commentTime,
                helper.getPersonaKey(), postId.toString(), null, commentPayload, now
            );
            if (!inserted) {
                continue;
            }

            if (properties.isWarmupRealPostLikesEnabled()) {
                scheduleWarmupLikeBursts(postId, todayStr, now);
            }

            scheduled++;
            LogUtil.logInfo(logger, "已为真实用户冷帖 {}（已发 {} 分钟，0 评论，语种 {}）排期温暖托底任务，人设: {}",
                postId, ageMinutes, postLang, helper.getNickname());
        }

        return scheduled;
    }

    private void scheduleWarmupLikeBursts(UUID postId, String todayStr, Instant now) {
        Map<String, Object> likePayload1 = new HashMap<>();
        likePayload1.put("burstCount", 1 + random.nextInt(2));
        insertPendingJob(
            "warmup-like-1-" + postId.toString(), todayStr, JOB_REAL_WARMUP_LIKE,
            now.plus(2 + random.nextInt(12), ChronoUnit.MINUTES),
            null, postId.toString(), null, likePayload1, now
        );

        Map<String, Object> likePayload2 = new HashMap<>();
        likePayload2.put("burstCount", 1 + random.nextInt(2));
        insertPendingJob(
            "warmup-like-2-" + postId.toString(), todayStr, JOB_REAL_WARMUP_LIKE,
            now.plus(35 + random.nextInt(75), ChronoUnit.MINUTES),
            null, postId.toString(), null, likePayload2, now
        );
    }

    private void processClaimedJob(Map<String, Object> jobRow, Instant now) throws Exception {
        String jobId = EntityMapper.getString(jobRow, "job_id");
        String jobType = EntityMapper.getString(jobRow, "job_type");
        String personaKey = EntityMapper.getString(jobRow, "persona_key");
        String targetPostIdStr = EntityMapper.getString(jobRow, "target_post_id");
        String targetCommentIdStr = EntityMapper.getString(jobRow, "target_comment_id");
        Map<String, Object> payload = parsePayload(EntityMapper.getString(jobRow, "payload_json"));

        if (JOB_SEED_POST.equals(jobType)) {
            if (!properties.isSeedPostsEnabled()) {
                markJobStatus(jobId, STATUS_SKIPPED, "seed_posts_disabled", now);
                return;
            }
            executeSeedPostJob(jobId, personaKey, now);
        } else if (JOB_SEED_COMMENT.equals(jobType)) {
            if (!properties.isSeedPostsEnabled()) {
                markJobStatus(jobId, STATUS_SKIPPED, "seed_posts_disabled", now);
                return;
            }
            executeSeedCommentJob(jobId, personaKey, targetPostIdStr, payload, now);
        } else if (JOB_SEED_REPLY.equals(jobType)) {
            if (!properties.isSeedPostsEnabled()) {
                markJobStatus(jobId, STATUS_SKIPPED, "seed_posts_disabled", now);
                return;
            }
            executeSeedReplyJob(jobId, personaKey, targetPostIdStr, targetCommentIdStr, payload, now);
        } else if (JOB_SEED_LIKE.equals(jobType)) {
            if (!properties.isSeedPostsEnabled()) {
                markJobStatus(jobId, STATUS_SKIPPED, "seed_posts_disabled", now);
                return;
            }
            executeLikeJob(jobId, targetPostIdStr, payload, now);
        } else if (JOB_REAL_WARMUP_LIKE.equals(jobType)) {
            if (!properties.isWarmupRealPostLikesEnabled()) {
                markJobStatus(jobId, STATUS_SKIPPED, "warmup_likes_disabled", now);
                return;
            }
            executeLikeJob(jobId, targetPostIdStr, payload, now);
        } else if (JOB_REAL_WARMUP_COMMENT.equals(jobType)) {
            executeRealPostWarmupCommentJob(jobId, personaKey, targetPostIdStr, payload, now);
        } else {
            markJobStatus(jobId, STATUS_SKIPPED, "unknown_job_type:" + jobType, now);
        }
    }

    private void executeSeedPostJob(String jobId, String personaKey, Instant now) {
        CommunitySeedPersonaService.PersonaState author = personaService.findByKey(personaKey);
        if (author == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "persona_not_found:" + personaKey, now);
            return;
        }

        // 按滚动 24 小时真实用户发帖热度实时裁决，避免真人已经活跃时种子帖喧宾夺主（跳过时不调 DeepSeek，零 token 浪费）
        if (properties.isAdaptiveBackfillEnabled()) {
            RecentPostActivity activity = inspectRecentPostActivity(now, properties.getAdaptiveWindowHours());
            int allowedSeedPosts = computeAdaptiveSeedCap(activity.realPosts);
            if (activity.seedPosts >= allowedSeedPosts) {
                String reason = String.format(
                    "adaptive_throttled:window=%dh,real=%d,seed=%d,cap=%d",
                    properties.getAdaptiveWindowHours(), activity.realPosts, activity.seedPosts, allowedSeedPosts
                );
                markJobStatus(jobId, STATUS_SKIPPED, reason, now);
                LogUtil.logInfo(logger, "⏸ 真实社区近期已有活跃，按需跳过种子发帖: jobId={}, {}", jobId, reason);
                return;
            }
        }

        List<String> recentPreviews = fetchRecentPostContents(10);
        List<String> authorOwnHistory = fetchAuthorRecentPosts(author.getUserId(), 2);
        OffsetDateTime nowUtc = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);

        // 贴合真实戒色社区分布（约 28%~32% 为失败/破戒倾诉帖）：
        // 若人设本身不在 Day 0~1，按 ~26% 概率规划实时破戒帖；先通过 DeepSeek 生成且过质量闸门后，再真正落库归零，
        // 避免 API 临时报错重试时白白把人设提前归零或重复增加 restart_count。
        int brokenStreakDays = 0;
        boolean triggerLiveRelapse = false;
        boolean forceRelapseTopic = false;
        if (author.getStreakDays() <= 1) {
            forceRelapseTopic = true;
            brokenStreakDays = Math.max(2, Math.min(author.getBestRecord(), 3 + random.nextInt(12)));
        } else if (author.getStreakDays() <= 28 && random.nextDouble() < 0.26) {
            brokenStreakDays = author.getStreakDays();
            triggerLiveRelapse = true;
            forceRelapseTopic = true;
        }

        int effectiveStreakDays = triggerLiveRelapse ? 0 : author.getStreakDays();
        int effectiveBestRecord = Math.max(author.getBestRecord(), author.getStreakDays());
        int effectiveRestartCount = triggerLiveRelapse ? author.getRestartCount() + 1 : author.getRestartCount();

        TopicSpec topic = forceRelapseTopic
            ? pickRelapseTopic(effectiveStreakDays, brokenStreakDays)
            : pickTopicForPersona(author);
        LengthSpec lengthSpec = pickPostLengthSpec(topic.type);
        String localTimeLabel = describeLocalTime(now, author.getTimezoneOffsetHours());

        CommunitySeedPromptModels.SeedPostRequest req = new CommunitySeedPromptModels.SeedPostRequest(
            author.getNickname(),
            author.getLanguageCode(),
            author.getCountryCode(),
            author.getAge(),
            effectiveStreakDays,
            effectiveBestRecord,
            effectiveRestartCount,
            author.getArchetype(),
            author.getToneNotes(),
            topic.type,
            topic.instruction,
            lengthSpec.instruction,
            localTimeLabel,
            recentPreviews,
            authorOwnHistory
        );

        String validContent = generateValidatedText(
            () -> deepSeekApiUtil.generateRealisticSeedPost(req),
            recentPreviews,
            lengthSpec.minChars,
            lengthSpec.maxChars,
            false
        );

        if (validContent == null) {
            throw new IllegalStateException("DeepSeek未能生成通过质量闸门的帖子内容");
        }

        if (triggerLiveRelapse) {
            author = personaService.recordLiveRelapse(author, nowUtc);
        }

        Post savedPost = postService.createPost(
            author.getUserId(),
            author.getNickname(),
            String.valueOf(author.getStreakDays()),
            author.getAvatarUrl(),
            validContent,
            author.getLanguageCode(),
            author.getEmojiCountry()
        );
        if (savedPost == null || savedPost.getPostId() == null) {
            throw new IllegalStateException("帖子落库失败");
        }

        // 帖子一旦成功落库立即标记 DONE，避免后续排期子任务偶发失败触发 SEED_POST 重试造成重复发帖！
        markJobStatus(jobId, STATUS_DONE, null, now);
        try {
            personaService.markPosted(author.getPersonaKey(), nowUtc);
            scheduleDownstreamEngagementForSeedPost(savedPost, author, topic.type, now);
        } catch (Exception downstreamErr) {
            LogUtil.logWarn(logger, "帖子 {} 已发布但后续滴灌排期部分异常（不会重复发帖）: {}",
                savedPost.getPostId(), downstreamErr.getMessage());
        }

        LogUtil.logInfo(logger, "✓ 拟真种子帖发布成功: postId={}, author={} ({} {}, Day {}), topic={}, len={}",
            savedPost.getPostId(), author.getNickname(), author.getCountryCode(), author.getLanguageCode(),
            author.getStreakDays(), topic.type, validContent.length());
    }

    private void scheduleDownstreamEngagementForSeedPost(Post post,
                                                         CommunitySeedPersonaService.PersonaState author,
                                                         String topicType,
                                                         Instant now) {
        String planDate = now.atZone(ZoneOffset.UTC).toLocalDate().toString();
        String postIdStr = post.getPostId().toString();

        // 根据题材决定自然评论数：短打卡允许 0~2 条，求助/复发/提问 2~4 条
        int commentCount;
        if ("SHORT_CHECKIN".equals(topicType) || "MILESTONE_CHECKIN".equals(topicType)) {
            int roll = random.nextInt(100);
            commentCount = roll < 20 ? 0 : (roll < 65 ? 1 : 2);
        } else {
            int roll = random.nextInt(100);
            commentCount = roll < 35 ? 2 : (roll < 80 ? 3 : 4);
        }

        Set<String> usedCommenters = new HashSet<>();
        usedCommenters.add(author.getPersonaKey());

        List<String> shuffledAngles = new ArrayList<>(COMMENT_ANGLES);
        Collections.shuffle(shuffledAngles, random);

        int cumulativeMinutes = 0;
        for (int i = 0; i < commentCount; i++) {
            boolean preferSameLang = random.nextDouble() < 0.65;
            CommunitySeedPersonaService.PersonaState commenter =
                personaService.pickCommenter(author.getLanguageCode(), usedCommenters, preferSameLang, now);
            if (commenter == null) {
                break;
            }
            usedCommenters.add(commenter.getPersonaKey());

            // 递增自然间隔：前几条在 12m ~ 4h，第 3~4 条有概率跨时区拖到 +6 ~ 16 小时（隔夜尾评更真实）
            int stepMinutes;
            if (i == 0) {
                stepMinutes = 12 + random.nextInt(32);
            } else if (i >= 2 && random.nextDouble() < 0.55) {
                stepMinutes = 240 + random.nextInt(480);
            } else {
                stepMinutes = 35 + random.nextInt(95 + i * 35);
            }
            cumulativeMinutes += stepMinutes;
            Instant commentScheduledAt = now.plus(cumulativeMinutes, ChronoUnit.MINUTES);

            String commentLang = preferSameLang && commenter.getLanguageCode().equalsIgnoreCase(author.getLanguageCode())
                ? author.getLanguageCode()
                : commenter.getLanguageCode();

            String chosenAngle = shuffledAngles.get(i % shuffledAngles.size());
            boolean ultraShortComment = chosenAngle.startsWith("Ultra-casual") || chosenAngle.startsWith("Quick genuine");
            Map<String, Object> payload = new HashMap<>();
            payload.put("authorPersonaKey", author.getPersonaKey());
            payload.put("targetLanguage", commentLang);
            payload.put("angle", chosenAngle);
            payload.put("shortStyle", ultraShortComment || random.nextDouble() < 0.55);
            payload.put("ultraShortComment", ultraShortComment);

            String commentJobId = "seed-comment-" + postIdStr + "-" + (i + 1);
            insertPendingJob(commentJobId, planDate, JOB_SEED_COMMENT, commentScheduledAt,
                commenter.getPersonaKey(), postIdStr, null, payload, now);
        }

        // 自然点赞滴灌：总赞数 3 ~ 12（且保证至少比评论数多 1~3 个，彻底消除“多评零赞”）
        int totalLikes = Math.max(commentCount + 2, 3 + random.nextInt(9));
        int remaining = totalLikes;
        int burstIndex = 0;
        int likeOffsetMinutes = 8;
        while (remaining > 0 && burstIndex < 4) {
            burstIndex++;
            int burst = (burstIndex == 4 || remaining <= 2) ? remaining : (1 + random.nextInt(Math.min(3, remaining)));
            remaining -= burst;
            // 最后一批赞允许落在 +6~18 小时跨时区长尾，避免所有帖子 4 小时后就彻底静默
            if (burstIndex == 1) {
                likeOffsetMinutes += random.nextInt(18);
            } else if (burstIndex >= 3) {
                likeOffsetMinutes += 180 + random.nextInt(420);
            } else {
                likeOffsetMinutes += 30 + random.nextInt(95);
            }

            Map<String, Object> likePayload = new HashMap<>();
            likePayload.put("burstCount", burst);
            insertPendingJob(
                "seed-like-" + postIdStr + "-" + burstIndex, planDate, JOB_SEED_LIKE,
                now.plus(likeOffsetMinutes, ChronoUnit.MINUTES),
                null, postIdStr, null, likePayload, now
            );
        }
    }

    private void executeSeedCommentJob(String jobId,
                                       String personaKey,
                                       String targetPostIdStr,
                                       Map<String, Object> payload,
                                       Instant now) {
        CommunitySeedPersonaService.PersonaState commenter = personaService.findByKey(personaKey);
        UUID postId = parseUuid(targetPostIdStr);
        if (commenter == null || postId == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "missing_commenter_or_post", now);
            return;
        }
        Optional<Post> postOpt = postService.findById(postId);
        if (!postOpt.isPresent()) {
            markJobStatus(jobId, STATUS_SKIPPED, "post_deleted_or_missing", now);
            return;
        }
        Post post = postOpt.get();
        List<String> existingComments = fetchPostCommentContents(postId);

        boolean shortStyle = Boolean.TRUE.equals(payload.get("shortStyle"));
        boolean ultraShortComment = Boolean.TRUE.equals(payload.get("ultraShortComment"));
        String targetLang = asString(payload.get("targetLanguage"), commenter.getLanguageCode());
        String angle = asString(payload.get("angle"), COMMENT_ANGLES.get(0));
        String lengthHint;
        int minChars;
        int maxChars;
        if (ultraShortComment) {
            lengthHint = "Keep it super brief and relaxed: 4-12 words (or equivalent brevity in target language), 1 single casual sentence, no lecturing.";
            minChars = isCjkLanguage(targetLang) ? 3 : 8;
            maxChars = 120;
        } else if (shortStyle) {
            lengthHint = "Keep it short and casual: 10-22 words (or equivalent brevity in target language), 1 sentence.";
            minChars = isCjkLanguage(targetLang) ? 4 : 12;
            maxChars = 190;
        } else {
            lengthHint = "Keep it concise and conversational: 20-42 words (or equivalent in target language), 1-2 short sentences.";
            minChars = isCjkLanguage(targetLang) ? 6 : 15;
            maxChars = 340;
        }

        CommunitySeedPromptModels.SeedCommentRequest req = new CommunitySeedPromptModels.SeedCommentRequest(
            commenter.getNickname(),
            commenter.getLanguageCode(),
            commenter.getStreakDays(),
            commenter.getArchetype(),
            commenter.getToneNotes(),
            targetLang,
            post.getUserNickname(),
            post.getContent(),
            angle,
            lengthHint,
            existingComments,
            false
        );

        String validComment = generateValidatedText(
            () -> deepSeekApiUtil.generateRealisticSeedComment(req),
            existingComments,
            minChars,
            maxChars,
            true
        );
        if (validComment == null) {
            throw new IllegalStateException("DeepSeek未能生成通过质量闸门的评论内容");
        }

        Comment saved = commentService.createComment(
            postId.toString(),
            commenter.getUserId().toString(),
            commenter.getNickname(),
            String.valueOf(commenter.getStreakDays()),
            commenter.getAvatarUrl(),
            validComment,
            targetLang,
            commenter.getEmojiCountry()
        );

        // 评论一旦成功落库立即标记 DONE，避免后续排期回复异常触发重复评论
        markJobStatus(jobId, STATUS_DONE, null, now);
        try {
            OffsetDateTime nowUtc = OffsetDateTime.ofInstant(now, ZoneOffset.UTC);
            personaService.markCommented(commenter.getPersonaKey(), nowUtc);

            // 38% 概率安排 1 条自然二级回复（其中 65% 由原帖作者本人亲自回复！）
            if (saved != null && saved.getCommentId() != null && random.nextDouble() < 0.38) {
                String authorPersonaKey = asString(payload.get("authorPersonaKey"), null);
                boolean authorReplies = authorPersonaKey != null && random.nextDouble() < 0.65;
                String replierKey = authorReplies ? authorPersonaKey : null;
                if (replierKey == null) {
                    Set<String> exclude = new HashSet<>();
                    exclude.add(commenter.getPersonaKey());
                    if (authorPersonaKey != null) {
                        exclude.add(authorPersonaKey);
                    }
                    CommunitySeedPersonaService.PersonaState bystander =
                        personaService.pickCommenter(targetLang, exclude, true, now);
                    if (bystander != null) {
                        replierKey = bystander.getPersonaKey();
                    }
                }
                if (replierKey != null) {
                    Instant replyAt = now.plus(14 + random.nextInt(82), ChronoUnit.MINUTES);
                    Map<String, Object> replyPayload = new HashMap<>();
                    replyPayload.put("authorReplying", authorReplies);
                    replyPayload.put("targetLanguage", authorReplies
                        ? defaultString(post.getOriginalLanguage(), targetLang)
                        : targetLang);

                    insertPendingJob(
                        "seed-reply-" + saved.getCommentId().toString(),
                        now.atZone(ZoneOffset.UTC).toLocalDate().toString(),
                        JOB_SEED_REPLY,
                        replyAt,
                        replierKey,
                        postId.toString(),
                        saved.getCommentId().toString(),
                        replyPayload,
                        now
                    );
                }
            }
        } catch (Exception downstreamErr) {
            LogUtil.logWarn(logger, "评论已发布但后续回复排期异常（不会重复评论）: {}", downstreamErr.getMessage());
        }
        LogUtil.logInfo(logger, "✓ 拟真评论落库: postId={}, commenter={} ({}), len={}",
            postId, commenter.getNickname(), targetLang, validComment.length());
    }

    private void executeSeedReplyJob(String jobId,
                                     String personaKey,
                                     String targetPostIdStr,
                                     String targetCommentIdStr,
                                     Map<String, Object> payload,
                                     Instant now) {
        CommunitySeedPersonaService.PersonaState replier = personaService.findByKey(personaKey);
        UUID postId = parseUuid(targetPostIdStr);
        UUID commentId = parseUuid(targetCommentIdStr);
        if (replier == null || postId == null || commentId == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "missing_reply_target", now);
            return;
        }

        Optional<Post> postOpt = postService.findById(postId);
        Optional<Comment> parentOpt = commentService.findById(commentId);
        if (!postOpt.isPresent() || !parentOpt.isPresent()) {
            markJobStatus(jobId, STATUS_SKIPPED, "post_or_comment_deleted", now);
            return;
        }
        Post post = postOpt.get();
        Comment parent = parentOpt.get();

        List<String> existingThreadTexts = fetchPostCommentContents(postId);
        boolean authorReplying = Boolean.TRUE.equals(payload.get("authorReplying"));
        String targetLang = asString(payload.get("targetLanguage"), replier.getLanguageCode());
        int minChars = isCjkLanguage(targetLang) ? 3 : 8;

        CommunitySeedPromptModels.SeedReplyRequest req = new CommunitySeedPromptModels.SeedReplyRequest(
            replier.getNickname(),
            replier.getStreakDays(),
            replier.getToneNotes(),
            targetLang,
            authorReplying,
            post.getContent(),
            parent.getUserNickname(),
            parent.getContent(),
            existingThreadTexts
        );

        String validReply = generateValidatedText(
            () -> deepSeekApiUtil.generateRealisticSeedReply(req),
            existingThreadTexts,
            minChars,
            220,
            true
        );
        if (validReply == null) {
            throw new IllegalStateException("DeepSeek未能生成通过质量闸门的回复内容");
        }

        commentService.createReplyComment(
            postId.toString(),
            replier.getUserId().toString(),
            replier.getNickname(),
            String.valueOf(replier.getStreakDays()),
            replier.getAvatarUrl(),
            validReply,
            parent.getCommentId().toString(),
            parent.getUserId().toString(),
            parent.getUserNickname(),
            parent.getCommentId().toString(),
            targetLang,
            replier.getEmojiCountry()
        );

        personaService.markCommented(replier.getPersonaKey(), OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        markJobStatus(jobId, STATUS_DONE, null, now);
        LogUtil.logInfo(logger, "✓ 拟真回复落库: postId={}, parentCommentId={}, replier={} (authorReplying={})",
            postId, commentId, replier.getNickname(), authorReplying);
    }

    private void executeRealPostWarmupCommentJob(String jobId,
                                                 String personaKey,
                                                 String targetPostIdStr,
                                                 Map<String, Object> payload,
                                                 Instant now) {
        UUID postId = parseUuid(targetPostIdStr);
        if (postId == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "missing_warmup_target", now);
            return;
        }

        Optional<Post> postOpt = postService.findById(postId);
        if (!postOpt.isPresent()) {
            markJobStatus(jobId, STATUS_SKIPPED, "real_post_deleted", now);
            return;
        }
        // 二次兜底：若等待期间已有真实用户留言，则彻底放弃插嘴
        if (countActiveComments(postId) > 0) {
            markJobStatus(jobId, STATUS_SKIPPED, "already_has_comment", now);
            return;
        }

        Post post = postOpt.get();
        // 开启 Kiko 导师模式时，即便队列里残留旧版假人排期的 REAL_POST_WARMUP_COMMENT 任务，也统一转由 Kiko 身份暖评
        if (properties.isWarmupUseKikoMentor() || SeedPersonaCatalog.KIKO_MENTOR_KEY.equals(personaKey)) {
            executeKikoMentorWarmupCommentJob(jobId, post, payload, now);
            return;
        }

        CommunitySeedPersonaService.PersonaState helper = personaService.findByKey(personaKey);
        if (helper == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "missing_warmup_target", now);
            return;
        }

        String targetLang = asString(payload.get("targetLanguage"),
            translationService.normalizeOriginalLanguage(post.getOriginalLanguage(), post.getContent()));
        String angle = asString(payload.get("angle"), COMMENT_ANGLES.get(0));
        int minChars = isCjkLanguage(targetLang) ? 5 : 15;

        CommunitySeedPromptModels.SeedCommentRequest req = new CommunitySeedPromptModels.SeedCommentRequest(
            helper.getNickname(),
            helper.getLanguageCode(),
            helper.getStreakDays(),
            helper.getArchetype(),
            helper.getToneNotes(),
            targetLang,
            post.getUserNickname(),
            post.getContent(),
            angle,
            "Keep it sincere, grounded, and concise: 15-40 words (or equivalent in target language), 1-2 short sentences.",
            Collections.<String>emptyList(),
            true
        );

        String validComment = generateValidatedText(
            () -> deepSeekApiUtil.generateRealisticSeedComment(req),
            Collections.singletonList(post.getContent()),
            minChars,
            320,
            true
        );
        if (validComment == null) {
            throw new IllegalStateException("DeepSeek未能生成通过质量闸门的真人冷帖暖评");
        }

        commentService.createComment(
            postId.toString(),
            helper.getUserId().toString(),
            helper.getNickname(),
            String.valueOf(helper.getStreakDays()),
            helper.getAvatarUrl(),
            validComment,
            targetLang,
            helper.getEmojiCountry()
        );

        personaService.markCommented(helper.getPersonaKey(), OffsetDateTime.ofInstant(now, ZoneOffset.UTC));
        markJobStatus(jobId, STATUS_DONE, null, now);
        LogUtil.logInfo(logger, "✓ 真人冷帖暖评落库: postId={}, helper={} ({})",
            postId, helper.getNickname(), targetLang);
    }

    /**
     * 以官方 Kiko 导师身份执行真实用户帖子暖评：
     * - 昵称固定为 Kiko，头像固定为 Kiko 宇宙机器人高清图，userStage 传空串（旧版 App 自动隐藏星球/国旗假徽章）；
     * - 严格使用发帖人母语回复，并结合 Kiko 最近 10 条历史评论防重，杜绝复读机。
     */
    private void executeKikoMentorWarmupCommentJob(String jobId,
                                                   Post post,
                                                   Map<String, Object> payload,
                                                   Instant now) {
        UUID postId = post.getPostId();
        CommunitySeedPersonaService.PersonaState kiko = personaService.getKikoMentorProfile();
        if (kiko == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "missing_kiko_profile", now);
            return;
        }

        // 强制按原帖正文/语种确定回复语言，彻底解决“跨语种错配”问题
        String targetLang = translationService.normalizeOriginalLanguage(post.getOriginalLanguage(), post.getContent());
        String rawAngle = asString(payload.get("angle"), null);
        String mentorAngle = (rawAngle != null && KIKO_MENTOR_ANGLES.contains(rawAngle))
            ? rawAngle
            : pickRandom(KIKO_MENTOR_ANGLES);
        int minChars = isCjkLanguage(targetLang) ? 6 : 16;

        List<String> kikoRecentComments = fetchAuthorRecentComments(kiko.getUserId(), 10);
        List<String> guardExisting = new ArrayList<>(kikoRecentComments.size() + 1);
        if (post.getContent() != null && !post.getContent().trim().isEmpty()) {
            guardExisting.add(post.getContent().trim());
        }
        guardExisting.addAll(kikoRecentComments);

        CommunitySeedPromptModels.KikoMentorCommentRequest req = new CommunitySeedPromptModels.KikoMentorCommentRequest(
            targetLang,
            post.getUserNickname(),
            post.getUserStage(),
            post.getContent(),
            mentorAngle,
            "Keep it warm, natural, and conversational: 1-3 short sentences (roughly 18-55 words in English, or natural equivalent in target language).",
            Collections.<String>emptyList(),
            kikoRecentComments
        );

        String validComment = generateValidatedKikoComment(
            () -> deepSeekApiUtil.generateKikoMentorComment(req),
            guardExisting,
            minChars,
            360
        );
        if (validComment == null) {
            throw new IllegalStateException("DeepSeek未能生成通过 Kiko 导师质量闸门的暖评内容");
        }

        // userStage 传空串：存量 iOS/Android 客户端自动不展示“月球/国旗”假标签，仅清爽展示 Kiko 机器人头像 + Kiko 昵称
        commentService.createComment(
            postId.toString(),
            kiko.getUserId().toString(),
            kiko.getNickname(),
            "",
            kiko.getAvatarUrl(),
            validComment,
            targetLang,
            kiko.getEmojiCountry()
        );

        // 评论落库后立即标记 DONE，避免附带点赞波动引发重复评论
        markJobStatus(jobId, STATUS_DONE, null, now);
        if (properties.isKikoSupportLikeEnabled()) {
            try {
                postLikeService.likePost(postId);
            } catch (Exception likeErr) {
                LogUtil.logWarn(logger, "Kiko 暖评已落库，但附带鼓励赞异常（不影响主评论）: postId={}, err={}",
                    postId, likeErr.getMessage());
            }
        }
        LogUtil.logInfo(logger, "✓ Kiko 导师暖评落库: postId={}, nickname={}, lang={}, len={}",
            postId, kiko.getNickname(), targetLang, validComment.length());
    }

    private void executeLikeJob(String jobId, String targetPostIdStr, Map<String, Object> payload, Instant now) {
        UUID postId = parseUuid(targetPostIdStr);
        if (postId == null) {
            markJobStatus(jobId, STATUS_SKIPPED, "invalid_post_id", now);
            return;
        }
        Optional<Post> postOpt = postService.findById(postId);
        if (!postOpt.isPresent()) {
            markJobStatus(jobId, STATUS_SKIPPED, "post_deleted_or_missing", now);
            return;
        }
        int burstCount = 1;
        Object burstObj = payload.get("burstCount");
        if (burstObj instanceof Number) {
            burstCount = Math.max(1, Math.min(5, ((Number) burstObj).intValue()));
        }
        for (int i = 0; i < burstCount; i++) {
            postLikeService.likePost(postId);
        }
        markJobStatus(jobId, STATUS_DONE, null, now);
    }

    private interface TextSupplier {
        String get();
    }

    private String generateValidatedText(TextSupplier supplier,
                                         List<String> existingTexts,
                                         int minChars,
                                         int maxChars,
                                         boolean strictExclamationLimit) {
        for (int attempt = 1; attempt <= MAX_GEN_ATTEMPTS; attempt++) {
            String candidate = supplier.get();
            CommunityContentQualityGuard.ValidationResult check =
                CommunityContentQualityGuard.validate(candidate, existingTexts, minChars, maxChars, strictExclamationLimit);
            if (check.isValid()) {
                return check.getCleanedContent();
            }
            LogUtil.logWarn(logger, "生成文案未通过拟真闸门 ({}/{}), 原因: {}", attempt, MAX_GEN_ATTEMPTS, check.getRejectReason());
        }
        return null;
    }

    private String generateValidatedKikoComment(TextSupplier supplier,
                                                List<String> existingTexts,
                                                int minChars,
                                                int maxChars) {
        for (int attempt = 1; attempt <= MAX_GEN_ATTEMPTS; attempt++) {
            String candidate = supplier.get();
            CommunityContentQualityGuard.ValidationResult check =
                CommunityContentQualityGuard.validateKikoMentorComment(candidate, existingTexts, minChars, maxChars);
            if (check.isValid()) {
                return check.getCleanedContent();
            }
            LogUtil.logWarn(logger, "Kiko 导师评论未通过质量闸门 ({}/{}), 原因: {}", attempt, MAX_GEN_ATTEMPTS, check.getRejectReason());
        }
        return null;
    }

    static final class RecentPostActivity {
        final int realPosts;
        final int seedPosts;

        RecentPostActivity(int realPosts, int seedPosts) {
            this.realPosts = realPosts;
            this.seedPosts = seedPosts;
        }
    }

    int computeAdaptiveCandidateSlots() {
        int peakCap = Math.max(properties.getAdaptiveZeroRealCap(), properties.getAdaptiveLowRealCap());
        return Math.max(0, Math.min(properties.getMaxDailyPosts(), peakCap));
    }

    int computeAdaptiveSeedCap(int realPostsInWindow) {
        int maxAllowed = properties.getMaxDailyPosts();
        if (maxAllowed <= 0) {
            return 0;
        }
        int rawCap;
        if (realPostsInWindow >= properties.getAdaptiveMuteRealThreshold()) {
            rawCap = 0;
        } else if (realPostsInWindow >= 1) {
            rawCap = properties.getAdaptiveLowRealCap();
        } else {
            rawCap = properties.getAdaptiveZeroRealCap();
        }
        return Math.max(0, Math.min(maxAllowed, rawCap));
    }

    RecentPostActivity inspectRecentPostActivity(Instant now, int windowHours) {
        Instant cutoff = now.minus(Math.max(1, windowHours), ChronoUnit.HOURS);
        List<Map<String, Object>> rows = d1Util.queryList(
            "SELECT user_id, created_at FROM posts WHERE is_deleted = ? ORDER BY created_at DESC LIMIT 80",
            false
        );
        if (rows == null || rows.isEmpty()) {
            return new RecentPostActivity(0, 0);
        }
        int realCount = 0;
        int seedCount = 0;
        for (Map<String, Object> row : rows) {
            OffsetDateTime createdAt = EntityMapper.getOffsetDateTime(row, "created_at");
            if (createdAt == null || createdAt.toInstant().isBefore(cutoff)) {
                continue;
            }
            UUID userId = EntityMapper.getUUID(row, "user_id");
            if (userId == null) {
                continue;
            }
            if (personaService.isSeedUserId(userId)) {
                seedCount++;
            } else {
                realCount++;
            }
        }
        return new RecentPostActivity(realCount, seedCount);
    }

    int pickDailyPostCount(DayOfWeek dayOfWeek) {
        int min = properties.getMinDailyPosts();
        int max = properties.getMaxDailyPosts();
        if (min >= max) {
            return min;
        }
        // 默认 1~3 篇时：工作日偏向 2 篇（25%/55%/20%），周末偏向 2~3 篇（10%/50%/40%）
        if (min == 1 && max == 3) {
            boolean weekend = dayOfWeek == DayOfWeek.FRIDAY || dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY;
            int roll = random.nextInt(100);
            if (weekend) {
                return roll < 10 ? 1 : (roll < 60 ? 2 : 3);
            }
            return roll < 25 ? 1 : (roll < 80 ? 2 : 3);
        }
        return min + random.nextInt(max - min + 1);
    }

    Instant pickRealisticPostTime(Instant now, int timezoneOffsetHours, List<Instant> existingToday) {
        // 70% 落在作者当地时间晚间/深夜 (19:00 ~ 01:30)，30% 落在早晨/午间打卡 (07:30 ~ 13:30)
        int localHour;
        if (random.nextDouble() < 0.70) {
            int[] eveningHours = {19, 20, 21, 22, 23, 0, 1};
            localHour = eveningHours[random.nextInt(eveningHours.length)];
        } else {
            localHour = 7 + random.nextInt(7);
        }
        int minute = random.nextInt(60);
        int second = random.nextInt(60);

        ZoneOffset zone = ZoneOffset.ofHours(Math.max(-12, Math.min(14, timezoneOffsetHours)));
        OffsetDateTime localNow = now.atOffset(zone);
        OffsetDateTime candidate = localNow.withHour(localHour).withMinute(minute).withSecond(second).withNano(0);
        if (!candidate.toInstant().isAfter(now.plus(5, ChronoUnit.MINUTES))) {
            candidate = candidate.plusDays(1);
        }
        // 确保与今日已排期的其他帖子充分错开（双槽位日至少 3 小时，多槽位至少 90 分钟）
        int minGapMinutes = existingToday.size() == 1 ? 180 : 90;
        Instant result = candidate.toInstant();
        for (int tries = 0; tries < 6; tries++) {
            boolean tooClose = false;
            for (Instant other : existingToday) {
                if (Math.abs(Duration.between(result, other).toMinutes()) < minGapMinutes) {
                    tooClose = true;
                    break;
                }
            }
            if (!tooClose) {
                break;
            }
            result = result.plus(minGapMinutes + 15 + random.nextInt(70), ChronoUnit.MINUTES);
        }
        // 兜底控制在未来 23 小时内，不跨过多天，且避免回绕后与已有槽位撞车
        Instant cap = now.plus(23, ChronoUnit.HOURS);
        if (result.isAfter(cap)) {
            Instant fallback = now.plus(30 + random.nextInt(10 * 60), ChronoUnit.MINUTES);
            if (!existingToday.isEmpty()) {
                Instant first = existingToday.get(0);
                if (Math.abs(Duration.between(fallback, first).toMinutes()) < minGapMinutes) {
                    long firstOffsetMin = Duration.between(now, first).toMinutes();
                    if (firstOffsetMin < 11 * 60) {
                        fallback = now.plus(Math.min(22 * 60, firstOffsetMin + minGapMinutes + 30 + random.nextInt(120)), ChronoUnit.MINUTES);
                    } else {
                        fallback = now.plus(Math.max(20, firstOffsetMin - minGapMinutes - 30 - random.nextInt(120)), ChronoUnit.MINUTES);
                    }
                }
            }
            result = fallback;
        }
        return result;
    }

    private static final class TopicSpec {
        final String type;
        final String instruction;
        TopicSpec(String type, String instruction) {
            this.type = type;
            this.instruction = instruction;
        }
    }

    private static final class LengthSpec {
        final String instruction;
        final int minChars;
        final int maxChars;
        LengthSpec(String instruction, int minChars, int maxChars) {
            this.instruction = instruction;
            this.minChars = minChars;
            this.maxChars = maxChars;
        }
    }

    private TopicSpec pickRelapseTopic(int effectiveStreakDays, int brokenStreakDays) {
        String trigger = pickRandom(RELAPSE_TRIGGERS);
        int roll = random.nextInt(100);
        if (roll < 30) {
            return new TopicSpec("RELAPSE_RAW_VENT",
                "Admit bluntly that you just failed and broke your " + brokenStreakDays + "-day streak because of: " + trigger +
                    ". Express genuine frustration, disappointment, or exhaustion with hitting reset again. Do NOT force a silver lining, do NOT end with 'I got this' or a motivational slogan — just an honest human vent.");
        } else if (roll < 55) {
            return new TopicSpec("RELAPSE_ONE_LINER",
                "Post an ultra-short, defeated-but-honest Day 0 confession about failing after " + brokenStreakDays +
                    " days (1-2 blunt sentences, no advice, no positive spin, no question).");
        } else if (roll < 80) {
            return new TopicSpec("RELAPSE_CHASER_TRAP",
                "Admit you failed after " + brokenStreakDays + " days (trigger: " + trigger +
                    ") and are worried about spiraling / the chaser effect over the next 24 hours. Ask one short, honest question about how others stop a single failure from turning into a multi-day binge.");
        } else {
            return new TopicSpec("RELAPSE_HONEST",
                "Admit candidly that you failed and reset back to Day " + effectiveStreakDays +
                    " after " + brokenStreakDays + " days because of: " + trigger + ". Keep it grounded and self-honest, not preachy.");
        }
    }

    private TopicSpec pickTopicForPersona(CommunitySeedPersonaService.PersonaState persona) {
        int days = persona.getStreakDays();
        if (days <= 1) {
            return pickRelapseTopic(days, Math.max(2, persona.getBestRecord()));
        }
        if (MILESTONE_DAYS.contains(days)) {
            if (random.nextDouble() < 0.55) {
                String shift = pickRandom(MILESTONE_SHIFTS);
                return new TopicSpec("MILESTONE_CHECKIN",
                    "Share a grounded check-in about hitting Day " + days + ". Mention this specific realistic shift: " + shift +
                        ". Do NOT exaggerate into superhero claims or add a wrap-up slogan.");
            }
            String trigger = pickRandom(STRUGGLE_SCENARIOS);
            return new TopicSpec("URGE_STRUGGLE",
                "Talk about hitting an unexpected urge around Day " + days + " in this specific situation: " + trigger + ".");
        }

        int roll = random.nextInt(100);
        if (roll < 30) {
            String trigger = pickRandom(STRUGGLE_SCENARIOS);
            return new TopicSpec("URGE_STRUGGLE",
                "Share an honest moment dealing with urges or restlessness today in this specific situation: " + trigger +
                    ". Mention how you're handling it right now (keep it ordinary and realistic).");
        } else if (roll < 50) {
            String q = pickRandom(PRACTICAL_QUESTION_SCENARIOS);
            return new TopicSpec("PRACTICAL_QUESTION",
                "Ask the community ONE concrete practical question about: " + q + ". Keep it natural like a quick Reddit question.");
        } else if (roll < 72) {
            return new TopicSpec("SHORT_CHECKIN",
                "Post an ultra-casual, no-frills Day " + days + " check-in. Just a raw 1-2 sentence thought — no question, no advice, no wrap-up.");
        } else if (roll < 88) {
            String obs = pickRandom(NEAR_MISS_OBSERVATIONS);
            return new TopicSpec("RELAPSE_REFLECTION",
                "Share a brief reflection based on: " + obs + ". Keep it personal and grounded, not preachy.");
        } else {
            String shift = pickRandom(MILESTONE_SHIFTS);
            return new TopicSpec("QUIET_OBSERVATION",
                "Share one low-key everyday observation on Day " + days + ": " + shift + ". Calm and understated.");
        }
    }

    private LengthSpec pickPostLengthSpec(String topicType) {
        if ("SHORT_CHECKIN".equals(topicType) || "DAY_ONE_DECISION".equals(topicType)
            || "RELAPSE_ONE_LINER".equals(topicType)
            || ("MILESTONE_CHECKIN".equals(topicType) && random.nextDouble() < 0.45)) {
            return new LengthSpec("Keep it ultra-short like a quick one-liner check-in: 8-24 words (or equivalent brevity in target language), 1-2 short sentences, no closing slogan.", 10, 240);
        }
        if (random.nextDouble() < 0.50) {
            return new LengthSpec("Keep it short to medium: 25-60 words (or equivalent in target language), 1 short paragraph.", 22, 480);
        }
        return new LengthSpec("Keep it medium conversational length: 55-105 words (or equivalent in target language), 1-2 short paragraphs.", 38, 780);
    }

    private String pickRandom(List<String> items) {
        return items.get(random.nextInt(items.size()));
    }

    private String describeLocalTime(Instant now, int timezoneOffsetHours) {
        ZoneOffset zone = ZoneOffset.ofHours(Math.max(-12, Math.min(14, timezoneOffsetHours)));
        int hour = now.atOffset(zone).getHour();
        if (hour >= 22 || hour <= 2) {
            return "late night";
        }
        if (hour >= 18) {
            return "evening after work/school";
        }
        if (hour >= 6 && hour <= 11) {
            return "morning";
        }
        return "afternoon";
    }

    private boolean insertPendingJob(String jobId,
                                     String planDate,
                                     String jobType,
                                     Instant scheduledAt,
                                     String personaKey,
                                     String targetPostId,
                                     String targetCommentId,
                                     Map<String, Object> payload,
                                     Instant now) {
        String nowStr = formatUtc(now);
        String payloadJson = null;
        if (payload != null && !payload.isEmpty()) {
            try {
                payloadJson = objectMapper.writeValueAsString(payload);
            } catch (Exception ignored) {
            }
        }
        int inserted = d1Util.execute(
            "INSERT OR IGNORE INTO community_drip_jobs (" +
                "job_id, plan_date, job_type, status, scheduled_at, persona_key, target_post_id, target_comment_id, " +
                "payload_json, attempt_count, created_at, updated_at" +
            ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)",
            jobId, planDate, jobType, STATUS_PENDING, formatUtc(scheduledAt),
            personaKey, targetPostId, targetCommentId, payloadJson, nowStr, nowStr
        );
        return inserted > 0;
    }

    private boolean claimJobAtomically(String jobId, Instant now) {
        String nowStr = formatUtc(now);
        int updated = d1Util.execute(
            "UPDATE community_drip_jobs SET status = ?, locked_by = ?, locked_at = ?, updated_at = ? " +
                "WHERE job_id = ? AND status = ?",
            STATUS_RUNNING, properties.getNodeId(), nowStr, nowStr, jobId, STATUS_PENDING
        );
        return updated > 0;
    }

    private void recoverStaleRunningJobs(Instant now) {
        String cutoff = formatUtc(now.minus(properties.getStaleLockMinutes(), ChronoUnit.MINUTES));
        String nowStr = formatUtc(now);
        d1Util.execute(
            "UPDATE community_drip_jobs SET status = ?, locked_by = NULL, locked_at = NULL, updated_at = ? " +
                "WHERE status = ? AND locked_at IS NOT NULL AND locked_at < ? AND attempt_count < ?",
            STATUS_PENDING, nowStr, STATUS_RUNNING, cutoff, MAX_JOB_ATTEMPTS
        );
    }

    private void markJobStatus(String jobId, String status, String error, Instant now) {
        d1Util.execute(
            "UPDATE community_drip_jobs SET status = ?, last_error = ?, updated_at = ? WHERE job_id = ?",
            status, truncateError(error), formatUtc(now), jobId
        );
    }

    private void handleJobFailure(String jobId, int nextAttempts, Exception e) {
        Instant now = Instant.now();
        String err = truncateError(e.getMessage());
        if (nextAttempts < MAX_JOB_ATTEMPTS) {
            Instant retryAt = now.plus(10L * nextAttempts, ChronoUnit.MINUTES);
            d1Util.execute(
                "UPDATE community_drip_jobs SET status = ?, attempt_count = ?, scheduled_at = ?, locked_by = NULL, locked_at = NULL, last_error = ?, updated_at = ? WHERE job_id = ?",
                STATUS_PENDING, nextAttempts, formatUtc(retryAt), err, formatUtc(now), jobId
            );
            LogUtil.logWarn(logger, "社区滴灌任务 {} 执行失败，已排期重试 ({}/{}): {}", jobId, nextAttempts, MAX_JOB_ATTEMPTS, err);
        } else {
            d1Util.execute(
                "UPDATE community_drip_jobs SET status = ?, attempt_count = ?, last_error = ?, updated_at = ? WHERE job_id = ?",
                STATUS_FAILED, nextAttempts, err, formatUtc(now), jobId
            );
            LogUtil.logError(logger, "社区滴灌任务 {} 超过最大重试次数，已标记 FAILED: {}", jobId, err, e);
        }
    }

    private void cleanupOldCompletedJobs(LocalDate cutoffDate) {
        try {
            d1Util.execute(
                "DELETE FROM community_drip_jobs WHERE plan_date < ? AND status IN (?, ?, ?) AND job_type != ?",
                cutoffDate.toString(), STATUS_DONE, STATUS_SKIPPED, STATUS_FAILED, JOB_DAILY_PLAN_MARKER
            );
        } catch (Exception e) {
            LogUtil.logWarn(logger, "清理 30 天前滴灌历史任务失败（可忽略）: {}", e.getMessage());
        }
    }

    private List<String> fetchRecentPostContents(int limit) {
        List<Map<String, Object>> rows = d1Util.queryList(
            "SELECT content FROM posts WHERE is_deleted = ? ORDER BY created_at DESC LIMIT ?",
            false, limit
        );
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> contents = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String c = EntityMapper.getString(row, "content");
            if (c != null && !c.trim().isEmpty()) {
                contents.add(c.trim());
            }
        }
        return contents;
    }

    /**
     * 拉取同一人设自己近期发过的历史帖子，赋予账号跨天/跨周的连续个人记忆。
     */
    private List<String> fetchAuthorRecentPosts(UUID authorUserId, int limit) {
        if (authorUserId == null) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> rows = d1Util.queryList(
            "SELECT user_stage, content, created_at FROM posts WHERE user_id = ? AND is_deleted = ? ORDER BY created_at DESC LIMIT ?",
            authorUserId.toString(), false, limit
        );
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> history = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String stage = EntityMapper.getString(row, "user_stage");
            String c = EntityMapper.getString(row, "content");
            if (c != null && !c.trim().isEmpty()) {
                history.add("(Day " + (stage == null ? "?" : stage) + "): " + c.trim());
            }
        }
        return history;
    }

    private List<String> fetchPostCommentContents(UUID postId) {
        List<Map<String, Object>> rows = d1Util.queryList(
            "SELECT content FROM comments WHERE post_id = ? AND is_deleted = ? ORDER BY created_at ASC LIMIT 20",
            postId.toString(), false
        );
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> contents = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String c = EntityMapper.getString(row, "content");
            if (c != null && !c.trim().isEmpty()) {
                contents.add(c.trim());
            }
        }
        return contents;
    }

    /**
     * 拉取指定账号（如 Kiko 官方导师）近期在社区发表的评论，防止跨帖复读同一句式或建议。
     */
    private List<String> fetchAuthorRecentComments(UUID authorUserId, int limit) {
        if (authorUserId == null) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> rows = d1Util.queryList(
            "SELECT content FROM comments WHERE user_id = ? AND is_deleted = ? ORDER BY created_at DESC LIMIT ?",
            authorUserId.toString(), false, limit
        );
        if (rows == null || rows.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> contents = new ArrayList<>(rows.size());
        for (Map<String, Object> row : rows) {
            String c = EntityMapper.getString(row, "content");
            if (c != null && !c.trim().isEmpty()) {
                contents.add(c.trim());
            }
        }
        return contents;
    }

    private long countActiveComments(UUID postId) {
        Map<String, Object> row = d1Util.queryOne(
            "SELECT COUNT(*) AS cnt FROM comments WHERE post_id = ? AND is_deleted = ?",
            postId.toString(), false
        );
        if (row == null) {
            return 0L;
        }
        Long cnt = EntityMapper.getLong(row, "cnt");
        return cnt != null ? cnt : 0L;
    }

    private Map<String, Object> parsePayload(String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            return Collections.emptyMap();
        }
    }

    private String formatUtc(Instant instant) {
        return UTC_ISO_FORMATTER.format(instant);
    }

    private UUID parseUuid(String s) {
        if (s == null || s.trim().isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private String asString(Object val, String fallback) {
        if (val == null) {
            return fallback;
        }
        String s = val.toString().trim();
        return s.isEmpty() ? fallback : s;
    }

    private String defaultString(String val, String fallback) {
        return (val == null || val.trim().isEmpty()) ? fallback : val.trim();
    }

    private int defaultInt(Integer val, int fallback) {
        return val != null ? val : fallback;
    }

    private boolean isCjkLanguage(String lang) {
        if (lang == null) {
            return false;
        }
        String l = lang.toLowerCase(java.util.Locale.ROOT);
        return l.startsWith("zh") || l.startsWith("ja") || l.startsWith("ko");
    }

    private String truncateError(String err) {
        if (err == null) {
            return null;
        }
        return err.length() <= 400 ? err : err.substring(0, 400);
    }
}
