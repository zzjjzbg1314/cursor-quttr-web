package com.example.cursorquitterweb.service;

import com.example.cursorquitterweb.dto.PostPageResult;
import com.example.cursorquitterweb.dto.UserRelapseHistoryResponse;
import com.example.cursorquitterweb.service.impl.GlPostServiceImpl;
import com.example.cursorquitterweb.service.impl.PostServiceImpl;
import com.example.cursorquitterweb.service.impl.UserServiceImpl;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.EntityMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class D1ReadOptimizationTest {

    @Mock
    private CloudflareD1Util d1Util;

    private UserServiceImpl userService;
    private PostServiceImpl postService;
    private GlPostServiceImpl glPostService;

    @BeforeEach
    void setUp() throws Exception {
        userService = new UserServiceImpl();
        injectField(userService, "d1Util", d1Util);

        postService = new PostServiceImpl();
        injectField(postService, "d1Util", d1Util);

        glPostService = new GlPostServiceImpl();
        injectField(glPostService, "d1Util", d1Util);
    }

    private static void injectField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Map<String, Object> userSnapshotRow(String id, String resetTime, String createdAt) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("challenge_reset_time", resetTime);
        row.put("created_at", createdAt);
        return row;
    }

    private static Map<String, Object> postRow(UUID postId, UUID userId, Long totalCount) {
        Map<String, Object> row = new HashMap<>();
        row.put("post_id", postId.toString());
        row.put("user_id", userId.toString());
        row.put("user_nickname", "tester");
        row.put("user_stage", "day-7");
        row.put("content", "Stay strong");
        row.put("is_deleted", 0);
        row.put("upvotes", 5);
        row.put("comment_count", 2L);
        if (totalCount != null) {
            row.put("total_count", totalCount);
        }
        return row;
    }

    @Test
    void rankSnapshotMatchesExactSqlTieBreakingAndReusesCache() {
        UUID u1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID u2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID u3 = UUID.fromString("00000000-0000-0000-0000-000000000003");
        UUID u4 = UUID.fromString("00000000-0000-0000-0000-000000000004");

        // Deliberately unsorted input testing:
        // u1: earliest challenge_reset_time -> rank 1
        // u2: same reset_time as u3, null created_at falls back to reset_time ("2026-11-10T10:00:00Z")
        // u3: same reset_time, earlier created_at ("2026-11-01T00:00:00Z") -> rank 2 (before u2!)
        // u4: same reset_time & effective created_at as u2, larger UUID -> rank 4 (after u2!)
        when(d1Util.queryList(anyString(), anyString())).thenReturn(Arrays.asList(
            userSnapshotRow(u4.toString(), "2026-11-10T10:00:00Z", "2026-11-10T10:00:00Z"),
            userSnapshotRow(u2.toString(), "2026-11-10T10:00:00Z", null),
            userSnapshotRow(u1.toString(), "2026-11-01T08:00:00Z", "2026-11-01T08:00:00Z"),
            userSnapshotRow(u3.toString(), "2026-11-10T10:00:00Z", "2026-11-01T00:00:00Z")
        ));

        assertEquals(1L, userService.getUserRankByChallengeResetTime(u1));
        assertEquals(2L, userService.getUserRankByChallengeResetTime(u3));
        assertEquals(3L, userService.getUserRankByChallengeResetTime(u2));
        assertEquals(4L, userService.getUserRankByChallengeResetTime(u4));

        // All 4 rank lookups share ONE single covering-index D1 query.
        verify(d1Util, times(1)).queryList(anyString(), anyString());
        verify(d1Util, never()).queryOne(anyString(), any());
    }

    @Test
    void rankFallsBackToSingleRowForNewResetAndInactiveUsers() {
        UUID u1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID u2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID uNew = UUID.fromString("00000000-0000-0000-0000-000000000099");
        UUID uInactive = UUID.fromString("00000000-0000-0000-0000-000000000088");

        when(d1Util.queryList(anyString(), anyString())).thenReturn(Arrays.asList(
            userSnapshotRow(u1.toString(), "2026-11-01T08:00:00Z", "2026-11-01T08:00:00Z"),
            userSnapshotRow(u2.toString(), "2026-11-15T08:00:00Z", "2026-11-15T08:00:00Z")
        ));

        // Prime snapshot
        assertEquals(1L, userService.getUserRankByChallengeResetTime(u1));

        // 1. Brand-new active user between u1 and u2 -> binary search returns rank 2 via 1-row lookup
        Map<String, Object> newUserRow = new HashMap<>();
        newUserRow.put("id", uNew.toString());
        newUserRow.put("challenge_reset_time", "2026-11-10T08:00:00Z");
        newUserRow.put("created_at", "2026-11-10T08:00:00Z");
        newUserRow.put("lastlogin_time", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
        when(d1Util.queryOne(anyString(), eq(uNew.toString()))).thenReturn(newUserRow);
        assertEquals(2L, userService.getUserRankByChallengeResetTime(uNew));

        // 2. Inactive user (>30d ago) -> returns null
        Map<String, Object> inactiveRow = new HashMap<>();
        inactiveRow.put("id", uInactive.toString());
        inactiveRow.put("challenge_reset_time", "2026-11-01T00:00:00Z");
        inactiveRow.put("created_at", "2026-11-01T00:00:00Z");
        inactiveRow.put("lastlogin_time", EntityMapper.offsetDateTimeToString(OffsetDateTime.now().minusDays(45)));
        when(d1Util.queryOne(anyString(), eq(uInactive.toString()))).thenReturn(inactiveRow);
        assertNull(userService.getUserRankByChallengeResetTime(uInactive));

        // 3. u1 resets challenge -> marked dirty -> single-row fallback excludes stale rank 1 slot, returns rank 2 (after u2)
        Map<String, Object> u1FullRow = new HashMap<>();
        u1FullRow.put("id", u1.toString());
        u1FullRow.put("challenge_reset_time", "2026-11-01T08:00:00Z");
        when(d1Util.findById("users", "id", u1.toString())).thenReturn(u1FullRow);
        when(d1Util.execute(anyString(), any(), any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(d1Util.execute(anyString(), any(), any(), eq(u1.toString()))).thenReturn(1);
        userService.resetUserChallengeTime(u1);

        Map<String, Object> u1AfterResetRow = new HashMap<>();
        u1AfterResetRow.put("id", u1.toString());
        u1AfterResetRow.put("challenge_reset_time", "2026-12-01T00:00:00Z");
        u1AfterResetRow.put("created_at", "2026-11-01T08:00:00Z");
        u1AfterResetRow.put("lastlogin_time", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
        when(d1Util.queryOne(anyString(), eq(u1.toString()))).thenReturn(u1AfterResetRow);
        assertEquals(2L, userService.getUserRankByChallengeResetTime(u1));

        // Still only ONE snapshot query total!
        verify(d1Util, times(1)).queryList(anyString(), anyString());
    }

    @Test
    void relapseHistoryCachesTotalUsersCountAndInvalidatesOnDelete() {
        UUID u1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        Map<String, Object> u1Row = new HashMap<>();
        u1Row.put("id", u1.toString());
        u1Row.put("restart_count", 2);
        when(d1Util.findById("users", "id", u1.toString())).thenReturn(u1Row);
        when(d1Util.queryList(contains("FROM users"), anyString())).thenReturn(
            Collections.singletonList(userSnapshotRow(u1.toString(), "2026-11-01T08:00:00Z", "2026-11-01T08:00:00Z"))
        );
        when(d1Util.queryList(contains("FROM challenge_relapse_records"), eq(u1.toString()), eq(10)))
            .thenReturn(Collections.emptyList());
        when(d1Util.countTable("users")).thenReturn(21000L, 20999L);

        UserRelapseHistoryResponse first = userService.getUserRelapseHistory(u1, 10);
        UserRelapseHistoryResponse second = userService.getUserRelapseHistory(u1, 10);
        assertEquals(21000L, first.getTotalUsers());
        assertEquals(21000L, second.getTotalUsers());
        verify(d1Util, times(1)).countTable("users");

        // Deleting a user invalidates cached total count
        userService.deleteUser(UUID.randomUUID());
        UserRelapseHistoryResponse third = userService.getUserRelapseHistory(u1, 10);
        assertEquals(20999L, third.getTotalUsers());
        verify(d1Util, times(2)).countTable("users");
    }

    @Test
    void postPaginationCachesTotalCountSkipsFullCountSubqueryAndInvalidatesOnDelete() {
        UUID postId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        // 1st call (cache miss): 5-param SQL with COUNT(*)
        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(0), eq(false), eq(false)))
            .thenReturn(Collections.singletonList(postRow(postId, userId, 2128L)));
        // 2nd call (cache hit): lean 4-param SQL without COUNT(*)
        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(10), eq(false)))
            .thenReturn(Collections.singletonList(postRow(postId, userId, null)));
        // 3rd call (empty page on cache hit): keeps legacy 0 total contract
        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(5000), eq(false)))
            .thenReturn(Collections.emptyList());

        PostPageResult page0 = postService.getAllPostsWithUpvotesAndCount(0, 10, "created_at", "desc");
        PostPageResult page1 = postService.getAllPostsWithUpvotesAndCount(1, 10, "created_at", "desc");
        PostPageResult emptyPage = postService.getAllPostsWithUpvotesAndCount(500, 10, "created_at", "desc");

        assertEquals(2128L, page0.getTotalElements());
        assertEquals(2128L, page1.getTotalElements());
        assertEquals(0L, emptyPage.getTotalElements());

        ArgumentCaptor<String> leanSqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(d1Util).queryList(leanSqlCaptor.capture(), eq(false), eq(10), eq(10), eq(false));
        assertFalse(leanSqlCaptor.getValue().contains("SELECT COUNT(*) FROM posts"),
            "Cache-hit pagination SQL must skip full posts COUNT(*) subquery");

        // Deleting a post invalidates cache -> next call refreshes with 5-param SQL
        postService.deletePost(postId);
        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(0), eq(false), eq(false)))
            .thenReturn(Collections.singletonList(postRow(postId, userId, 2127L)));
        PostPageResult afterDelete = postService.getAllPostsWithUpvotesAndCount(0, 10, "created_at", "desc");
        assertEquals(2127L, afterDelete.getTotalElements());
    }

    @Test
    void glPostPaginationUsesPagedCteWithoutWindowFunctionAndCachesTotalCount() {
        UUID postId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(0), eq(false), eq(false)))
            .thenReturn(Collections.singletonList(postRow(postId, userId, 350L)));
        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(10), eq(false)))
            .thenReturn(Collections.singletonList(postRow(postId, userId, null)));

        PostPageResult first = glPostService.getAllPostsWithUpvotesAndCount(0, 10, "created_at", "desc");
        PostPageResult second = glPostService.getAllPostsWithUpvotesAndCount(1, 10, "created_at", "desc");

        assertEquals(350L, first.getTotalElements());
        assertEquals(350L, second.getTotalElements());

        ArgumentCaptor<String> missSql = ArgumentCaptor.forClass(String.class);
        verify(d1Util).queryList(missSql.capture(), eq(false), eq(10), eq(0), eq(false), eq(false));
        assertTrue(missSql.getValue().contains("WITH paged_posts AS"));
        assertFalse(missSql.getValue().contains("COUNT(*) OVER()"));

        ArgumentCaptor<String> hitSql = ArgumentCaptor.forClass(String.class);
        verify(d1Util).queryList(hitSql.capture(), eq(false), eq(10), eq(10), eq(false));
        assertFalse(hitSql.getValue().contains("SELECT COUNT(*) FROM posts_gl"));
    }
}
