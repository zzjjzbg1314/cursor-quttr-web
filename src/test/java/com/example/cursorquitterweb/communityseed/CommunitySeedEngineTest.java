package com.example.cursorquitterweb.communityseed;

import com.example.cursorquitterweb.entity.Post;
import com.example.cursorquitterweb.service.CommentService;
import com.example.cursorquitterweb.service.CommunityContentTranslationService;
import com.example.cursorquitterweb.service.PostLikeService;
import com.example.cursorquitterweb.service.PostService;
import com.example.cursorquitterweb.service.impl.CommunityContentTranslationServiceImpl;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.DeepSeekApiUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommunitySeedEngineTest {

    @Mock
    private CloudflareD1Util d1Util;

    @Mock
    private DeepSeekApiUtil deepSeekApiUtil;

    @Mock
    private CommunitySeedPersonaService personaService;

    @Mock
    private PostService postService;

    @Mock
    private CommentService commentService;

    @Mock
    private PostLikeService postLikeService;

    @Mock
    private CommunityContentTranslationService translationServiceMock;

    @Spy
    private CommunitySeedProperties properties = new CommunitySeedProperties();

    @InjectMocks
    private CommunitySeedOrchestratorService orchestratorService;

    @InjectMocks
    private CommunityContentTranslationServiceImpl batchTranslationService;

    @Test
    void personaCatalogHas40UniquePersonasWith60PercentEnglishAnd40PercentMultilang() {
        List<SeedPersonaCatalog.PersonaDefinition> personas = SeedPersonaCatalog.getAll();
        assertEquals(40, personas.size());

        Set<String> keys = new HashSet<>();
        Set<UUID> userIds = new HashSet<>();
        Set<String> nicknames = new HashSet<>();
        Set<String> nonEnglishLangs = new HashSet<>();
        int enCount = 0;

        for (SeedPersonaCatalog.PersonaDefinition p : personas) {
            assertTrue(keys.add(p.getPersonaKey()), "Duplicate key: " + p.getPersonaKey());
            assertTrue(userIds.add(p.getUserId()), "Duplicate userId: " + p.getUserId());
            assertTrue(nicknames.add(p.getNickname()), "Duplicate nickname: " + p.getNickname());
            assertNotNull(p.getEmojiCountry());
            assertFalse(p.getEmojiCountry().trim().isEmpty());
            assertTrue(p.getInitialStreakDays() <= p.getInitialBestRecord());
            if ("en".equals(p.getLanguageCode())) {
                enCount++;
            } else {
                nonEnglishLangs.add(p.getLanguageCode());
            }
        }

        assertEquals(24, enCount);
        assertEquals(16, personas.size() - enCount);
        assertTrue(nonEnglishLangs.containsAll(Arrays.asList("de", "es", "pt", "fr", "it", "ko", "ja", "nl", "pl")));
    }

    @Test
    void qualityGuardRejectsAiClichesDuplicateOpeningsAndMetaTalk() {
        assertFalse(CommunityContentQualityGuard.validate(
            "That's a huge step, and you should be really proud of yourself!",
            Collections.<String>emptyList(), 10, 300, true
        ).isValid());

        assertFalse(CommunityContentQualityGuard.validate(
            "Really proud of you for speaking up about this today.",
            Collections.<String>emptyList(), 10, 300, true
        ).isValid());

        assertFalse(CommunityContentQualityGuard.validate(
            "Sure, here's a natural community post: Day 4 has been rough.",
            Collections.<String>emptyList(), 10, 300, false
        ).isValid());

        // 同帖前 4 词撞车必须拦截
        List<String> existing = Collections.singletonList("day 4 was always the hardest part for me when I quit");
        assertFalse(CommunityContentQualityGuard.validate(
            "Day 4 was always brutal for me too, hang in there man.",
            existing, 10, 300, true
        ).isValid());

        // 感叹号刷屏在短评中拦截
        assertFalse(CommunityContentQualityGuard.validate(
            "Keep going! You can do it! Stay focused!",
            Collections.<String>emptyList(), 10, 300, true
        ).isValid());

        // 真实口语短帖应通过并剥离外层引号
        CommunityContentQualityGuard.ValidationResult ok = CommunityContentQualityGuard.validate(
            "\"day 6 rn and evening boredom hit out of nowhere. put my phone on the kitchen counter and went for a quick walk instead.\"",
            existing, 18, 400, false
        );
        assertTrue(ok.isValid());
        assertFalse(ok.getCleanedContent().startsWith("\""));
        assertTrue(ok.getCleanedContent().contains("kitchen counter"));
    }

    @Test
    void batchTranslationUsesSingleCallAndFallsBackOnlyForMissingLanguage() {
        UUID postId = UUID.randomUUID();
        Map<String, String> batch = new HashMap<>();
        String[] langs = {"zh", "ko", "de", "fr", "pt", "es", "it", "pl", "id", "nl", "sv"};
        for (String lang : langs) {
            batch.put(lang, "batch-" + lang);
        }
        // 故意缺失 "ja"，验证只对缺失语种单语回退
        when(deepSeekApiUtil.translateCommunityTextBatch(eq("day 9 feels steadier"), eq("post"), eq("en"), anyList()))
            .thenReturn(batch);
        when(deepSeekApiUtil.translateCommunityText(eq("day 9 feels steadier"), eq("post"), eq("ja"), eq(null)))
            .thenReturn("fallback-ja");

        batchTranslationService.translatePostAsync(postId, "day 9 feels steadier", "en");

        verify(deepSeekApiUtil, times(1)).translateCommunityTextBatch(eq("day 9 feels steadier"), eq("post"), eq("en"), anyList());
        verify(deepSeekApiUtil, times(1)).translateCommunityText(eq("day 9 feels steadier"), eq("post"), eq("ja"), eq(null));
        verify(deepSeekApiUtil, never()).translateCommunityText(anyString(), anyString(), eq("de"), any());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("posts"), payloadCaptor.capture(), eq("post_id"), eq(postId.toString()));
        Map<String, Object> finalPayload = payloadCaptor.getAllValues().get(1);
        assertEquals("day 9 feels steadier", finalPayload.get("content_en"));
        assertEquals("batch-de", finalPayload.get("content_de"));
        assertEquals("fallback-ja", finalPayload.get("content_ja"));
        assertEquals("completed", finalPayload.get("translation_status"));
    }

    @Test
    void planDailyPostsRespectsMultiNodeIdempotencyLock() {
        properties.setEnabled(true);
        // 模拟另一台节点已抢先写入当日 marker，本节点 INSERT OR IGNORE 返回 0
        when(d1Util.execute(contains("INSERT OR IGNORE INTO community_drip_jobs"), any())).thenReturn(0);

        int scheduled = orchestratorService.planDailyPostsIfNeeded();
        assertEquals(0, scheduled);
        verify(personaService, never()).pickPostAuthor(any(Boolean.class), any(), any());
    }

    @Test
    void realPostWarmupSkipsIfRealUserAlreadyCommented() {
        properties.setEnabled(true);
        UUID postId = UUID.randomUUID();
        SeedPersonaCatalog.PersonaDefinition def = SeedPersonaCatalog.findByKey("us_marcus_k");
        CommunitySeedPersonaService.PersonaState helper = new CommunitySeedPersonaService.PersonaState(
            def.getPersonaKey(), def.getUserId(), def.getNickname(), "", def.getCountryCode(),
            def.getEmojiCountry(), def.getLanguageCode(), def.getArchetype(), def.getToneNotes(),
            def.getAge(), def.getTimezoneOffsetHours(), 14, 29, 3, null, null, null
        );

        Map<String, Object> jobRow = new HashMap<>();
        jobRow.put("job_id", "warmup-comment-" + postId);
        jobRow.put("job_type", CommunitySeedOrchestratorService.JOB_REAL_WARMUP_COMMENT);
        jobRow.put("persona_key", def.getPersonaKey());
        jobRow.put("target_post_id", postId.toString());
        jobRow.put("payload_json", "{\"targetLanguage\":\"en\"}");
        jobRow.put("attempt_count", 0);

        Post realPost = new Post();
        realPost.setPostId(postId);
        realPost.setUserId(UUID.randomUUID());
        realPost.setUserNickname("real_guy");
        realPost.setContent("Relapsed after 6 days, feeling rough tonight.");
        realPost.setOriginalLanguage("en");
        realPost.setCreatedAt(OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(40));

        when(d1Util.queryList(contains("FROM community_drip_jobs WHERE status = ?"), any()))
            .thenReturn(Collections.singletonList(jobRow));
        when(d1Util.execute(contains("UPDATE community_drip_jobs SET status = ?"), any())).thenReturn(1);
        when(personaService.findByKey(def.getPersonaKey())).thenReturn(helper);
        when(postService.findById(postId)).thenReturn(Optional.of(realPost));
        // 已有 1 条真实评论
        Map<String, Object> countRow = new HashMap<>();
        countRow.put("cnt", 1L);
        when(d1Util.queryOne(contains("SELECT COUNT(*) AS cnt FROM comments"), eq(postId.toString()), eq(false)))
            .thenReturn(countRow);

        int ran = orchestratorService.executeDueDripJobs();
        assertEquals(1, ran);
        verify(deepSeekApiUtil, never()).generateRealisticSeedComment(any());
        verify(commentService, never()).createComment(anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString(), anyString());
    }

    @Test
    void realisticPostTimesAreStaggeredAndWithin23Hours() {
        Instant now = Instant.parse("2026-12-09T12:00:00Z");
        for (int i = 0; i < 20; i++) {
            Instant t1 = orchestratorService.pickRealisticPostTime(now, -5, Collections.<Instant>emptyList());
            Instant t2 = orchestratorService.pickRealisticPostTime(now, 1, Collections.singletonList(t1));

            assertTrue(t1.isAfter(now));
            assertTrue(t2.isAfter(now));
            assertTrue(Duration.between(now, t1).toHours() <= 23);
            assertTrue(Duration.between(now, t2).toHours() <= 23);
            assertTrue(Math.abs(Duration.between(t1, t2).toMinutes()) >= 180,
                "Expected >= 180 min gap, got " + Math.abs(Duration.between(t1, t2).toMinutes()));
        }
    }

    @Test
    void adaptiveCapFollowsRealPostThresholds() {
        assertEquals(2, orchestratorService.computeAdaptiveCandidateSlots());
        assertEquals(2, orchestratorService.computeAdaptiveSeedCap(0));
        assertEquals(1, orchestratorService.computeAdaptiveSeedCap(1));
        assertEquals(1, orchestratorService.computeAdaptiveSeedCap(2));
        assertEquals(0, orchestratorService.computeAdaptiveSeedCap(3));
        assertEquals(0, orchestratorService.computeAdaptiveSeedCap(10));
    }

    @Test
    void seedPostSkipsAutomaticallyWhenRealUsersPosted3InLast24Hours() {
        properties.setEnabled(true);
        properties.setAdaptiveBackfillEnabled(true);
        SeedPersonaCatalog.PersonaDefinition def = SeedPersonaCatalog.findByKey("us_dan99");
        CommunitySeedPersonaService.PersonaState author = new CommunitySeedPersonaService.PersonaState(
            def.getPersonaKey(), def.getUserId(), def.getNickname(), "", def.getCountryCode(),
            def.getEmojiCountry(), def.getLanguageCode(), def.getArchetype(), def.getToneNotes(),
            def.getAge(), def.getTimezoneOffsetHours(), 5, 11, 2, null, null, null
        );

        Map<String, Object> jobRow = new HashMap<>();
        jobRow.put("job_id", "seed-post-busy-day");
        jobRow.put("job_type", CommunitySeedOrchestratorService.JOB_SEED_POST);
        jobRow.put("persona_key", def.getPersonaKey());
        jobRow.put("attempt_count", 0);

        OffsetDateTime nowUtc = OffsetDateTime.now(ZoneOffset.UTC);
        List<Map<String, Object>> recentRows = Arrays.asList(
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(1)),
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(5)),
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(12))
        );

        when(d1Util.queryList(contains("FROM community_drip_jobs WHERE status = ?"), any()))
            .thenReturn(Collections.singletonList(jobRow));
        when(d1Util.execute(contains("UPDATE community_drip_jobs SET status = ?"), any())).thenReturn(1);
        when(personaService.findByKey(def.getPersonaKey())).thenReturn(author);
        when(d1Util.queryList(contains("SELECT user_id, created_at FROM posts"), eq(false)))
            .thenReturn(recentRows);
        when(personaService.isSeedUserId(any(UUID.class))).thenReturn(false);

        int ran = orchestratorService.executeDueDripJobs();
        assertEquals(1, ran);
        verify(deepSeekApiUtil, never()).generateRealisticSeedPost(any());
        verify(postService, never()).createPost(any(), any(), any(), any(), any(), any(), any());
        verify(d1Util, times(1)).execute(
            contains("UPDATE community_drip_jobs SET status = ?, last_error = ?"),
            eq(CommunitySeedOrchestratorService.STATUS_SKIPPED),
            contains("adaptive_throttled:window=24h,real=3,seed=0,cap=0"),
            anyString(),
            eq("seed-post-busy-day")
        );
    }

    @Test
    void seedPostCapsAtOneWhenRealUsersPosted1AndIgnoresPostsOlderThan24Hours() {
        properties.setEnabled(true);
        properties.setAdaptiveBackfillEnabled(true);
        SeedPersonaCatalog.PersonaDefinition def = SeedPersonaCatalog.findByKey("us_dan99");
        UUID otherSeedUserId = SeedPersonaCatalog.findByKey("us_marcus_k").getUserId();
        CommunitySeedPersonaService.PersonaState author = new CommunitySeedPersonaService.PersonaState(
            def.getPersonaKey(), def.getUserId(), def.getNickname(), "", def.getCountryCode(),
            def.getEmojiCountry(), def.getLanguageCode(), def.getArchetype(), def.getToneNotes(),
            def.getAge(), def.getTimezoneOffsetHours(), 5, 11, 2, null, null, null
        );

        Map<String, Object> jobRow = new HashMap<>();
        jobRow.put("job_id", "seed-post-second-slot");
        jobRow.put("job_type", CommunitySeedOrchestratorService.JOB_SEED_POST);
        jobRow.put("persona_key", def.getPersonaKey());
        jobRow.put("attempt_count", 0);

        OffsetDateTime nowUtc = OffsetDateTime.now(ZoneOffset.UTC);
        // 24h 内：1 篇真人 + 1 篇种子；30h 前的 3 篇旧真人帖必须被忽略不计入
        List<Map<String, Object>> recentRows = Arrays.asList(
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(2)),
            buildPostActivityRow(otherSeedUserId, nowUtc.minusHours(6)),
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(30)),
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(35)),
            buildPostActivityRow(UUID.randomUUID(), nowUtc.minusHours(40))
        );

        when(d1Util.queryList(contains("FROM community_drip_jobs WHERE status = ?"), any()))
            .thenReturn(Collections.singletonList(jobRow));
        when(d1Util.execute(contains("UPDATE community_drip_jobs SET status = ?"), any())).thenReturn(1);
        when(personaService.findByKey(def.getPersonaKey())).thenReturn(author);
        when(d1Util.queryList(contains("SELECT user_id, created_at FROM posts"), eq(false)))
            .thenReturn(recentRows);
        when(personaService.isSeedUserId(any(UUID.class))).thenAnswer(inv -> {
            UUID uid = inv.getArgument(0);
            return otherSeedUserId.equals(uid);
        });

        int ran = orchestratorService.executeDueDripJobs();
        assertEquals(1, ran);
        verify(deepSeekApiUtil, never()).generateRealisticSeedPost(any());
        verify(postService, never()).createPost(any(), any(), any(), any(), any(), any(), any());
        verify(d1Util, times(1)).execute(
            contains("UPDATE community_drip_jobs SET status = ?, last_error = ?"),
            eq(CommunitySeedOrchestratorService.STATUS_SKIPPED),
            contains("adaptive_throttled:window=24h,real=1,seed=1,cap=1"),
            anyString(),
            eq("seed-post-second-slot")
        );
    }

    private Map<String, Object> buildPostActivityRow(UUID userId, OffsetDateTime createdAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("user_id", userId.toString());
        row.put("created_at", createdAt.toString());
        return row;
    }

    @Test
    void seedPostMarksDoneImmediatelyAfterCreateEvenIfDownstreamSchedulingFails() {
        properties.setEnabled(true);
        UUID postId = UUID.randomUUID();
        SeedPersonaCatalog.PersonaDefinition def = SeedPersonaCatalog.findByKey("us_dan99");
        CommunitySeedPersonaService.PersonaState author = new CommunitySeedPersonaService.PersonaState(
            def.getPersonaKey(), def.getUserId(), def.getNickname(), "", def.getCountryCode(),
            def.getEmojiCountry(), def.getLanguageCode(), def.getArchetype(), def.getToneNotes(),
            def.getAge(), def.getTimezoneOffsetHours(), 0, 11, 5, null, null, null
        );

        Map<String, Object> jobRow = new HashMap<>();
        jobRow.put("job_id", "seed-post-test-1");
        jobRow.put("job_type", CommunitySeedOrchestratorService.JOB_SEED_POST);
        jobRow.put("persona_key", def.getPersonaKey());
        jobRow.put("attempt_count", 0);

        Post created = new Post();
        created.setPostId(postId);
        created.setUserId(author.getUserId());
        created.setUserNickname(author.getNickname());
        created.setContent("back to day 0 after 6 days. tired of resetting.");

        when(d1Util.queryList(contains("FROM community_drip_jobs WHERE status = ?"), any()))
            .thenReturn(Collections.singletonList(jobRow));
        when(d1Util.queryList(contains("SELECT user_id, created_at FROM posts"), eq(false)))
            .thenReturn(Collections.singletonList(buildPostActivityRow(UUID.randomUUID(), OffsetDateTime.now(ZoneOffset.UTC).minusHours(3))));
        when(d1Util.queryList(contains("SELECT content FROM posts"), any())).thenReturn(Collections.<Map<String, Object>>emptyList());
        when(d1Util.queryList(contains("SELECT user_stage, content"), any())).thenReturn(Collections.<Map<String, Object>>emptyList());
        when(d1Util.execute(contains("UPDATE community_drip_jobs SET status = ?"), any())).thenReturn(1);
        when(personaService.findByKey(def.getPersonaKey())).thenReturn(author);
        when(personaService.isSeedUserId(any(UUID.class))).thenReturn(false);
        when(deepSeekApiUtil.generateRealisticSeedPost(any()))
            .thenReturn("back to day 0 after 6 days. honestly just tired of resetting.");
        when(postService.createPost(eq(author.getUserId()), eq(author.getNickname()), eq("0"), anyString(), anyString(), eq("en"), eq(author.getEmojiCountry())))
            .thenReturn(created);
        // 模拟下游 markPosted 抛异常：绝不能把 SEED_POST 回滚成 PENDING 导致重复发帖
        org.mockito.Mockito.doThrow(new RuntimeException("D1 transient blip"))
            .when(personaService).markPosted(eq(def.getPersonaKey()), any());

        int ran = orchestratorService.executeDueDripJobs();
        assertEquals(1, ran);
        verify(d1Util, times(1)).execute(
            contains("UPDATE community_drip_jobs SET status = ?, last_error = ?"),
            eq(CommunitySeedOrchestratorService.STATUS_DONE),
            eq(null),
            anyString(),
            eq("seed-post-test-1")
        );
    }

    @Test
    void realPostWarmupKeepsPersonaNativeLanguageWhenPostLangNotInPersonaPool() {
        properties.setEnabled(true);
        properties.setWarmupRealPostsEnabled(true);
        UUID realPostId = UUID.randomUUID();
        UUID realUserId = UUID.randomUUID();
        SeedPersonaCatalog.PersonaDefinition def = SeedPersonaCatalog.findByKey("us_marcus_k");
        CommunitySeedPersonaService.PersonaState helper = new CommunitySeedPersonaService.PersonaState(
            def.getPersonaKey(), def.getUserId(), def.getNickname(), "", def.getCountryCode(),
            def.getEmojiCountry(), def.getLanguageCode(), def.getArchetype(), def.getToneNotes(),
            def.getAge(), def.getTimezoneOffsetHours(), 14, 29, 3, null, null, null
        );

        Map<String, Object> postRow = new HashMap<>();
        postRow.put("post_id", realPostId.toString());
        postRow.put("user_id", realUserId.toString());
        postRow.put("user_nickname", "indo_user");
        postRow.put("content", "Hari ke 3 sangat berat malam ini, butuh semangat");
        postRow.put("original_language", "id");
        postRow.put("created_at", OffsetDateTime.now(ZoneOffset.UTC).minusMinutes(45).toString());

        Map<String, Object> zeroCount = new HashMap<>();
        zeroCount.put("cnt", 0L);

        when(d1Util.queryList(contains("FROM posts WHERE is_deleted = ?"), eq(false)))
            .thenReturn(Collections.singletonList(postRow));
        when(personaService.isSeedUserId(realUserId)).thenReturn(false);
        when(d1Util.queryOne(contains("SELECT COUNT(*) AS cnt FROM comments"), eq(realPostId.toString()), eq(false)))
            .thenReturn(zeroCount);
        when(translationServiceMock.normalizeOriginalLanguage(eq("id"), anyString())).thenReturn("id");
        when(personaService.pickCommenter(eq("id"), any(), eq(true), any())).thenReturn(helper);
        when(d1Util.execute(contains("INSERT OR IGNORE INTO community_drip_jobs"), any())).thenReturn(1);

        int scheduled = orchestratorService.scanAndScheduleRealPostWarmup();
        assertEquals(1, scheduled);

        // 验证传给 warmup comment 的 targetLanguage 是 helper 母语 "en" 而非 "id"，避免 🇺🇸 国旗发印尼语原文
        ArgumentCaptor<Object> argsCaptor = ArgumentCaptor.forClass(Object.class);
        verify(d1Util, times(3)).execute(contains("INSERT OR IGNORE INTO community_drip_jobs"), argsCaptor.capture());
        boolean foundEnTargetLang = false;
        for (Object arg : argsCaptor.getAllValues()) {
            if (arg != null && arg.toString().contains("\"targetLanguage\":\"en\"")) {
                foundEnTargetLang = true;
                break;
            }
        }
        assertTrue(foundEnTargetLang, "Expected en targetLanguage in warmup comment payload");
    }
}
