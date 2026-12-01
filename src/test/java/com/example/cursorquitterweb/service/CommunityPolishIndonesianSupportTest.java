package com.example.cursorquitterweb.service;

import com.example.cursorquitterweb.dto.PostPageResult;
import com.example.cursorquitterweb.dto.PostWithUpvotesDto;
import com.example.cursorquitterweb.entity.Comment;
import com.example.cursorquitterweb.entity.Post;
import com.example.cursorquitterweb.service.impl.CommentServiceImpl;
import com.example.cursorquitterweb.service.impl.CommunityContentTranslationServiceImpl;
import com.example.cursorquitterweb.service.impl.PostServiceImpl;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.DeepSeekApiUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommunityPolishIndonesianSupportTest {

    @Mock
    private CloudflareD1Util d1Util;

    @Mock
    private DeepSeekApiUtil deepSeekApiUtil;

    @InjectMocks
    private CommunityContentTranslationServiceImpl translationService;

    @Test
    void normalizeOriginalLanguageRecognizesPolishAndIndonesianVariants() {
        assertEquals("pl", translationService.normalizeOriginalLanguage("pl", "Dzisiaj zachowuję spokój"));
        assertEquals("pl", translationService.normalizeOriginalLanguage("pl-PL", "Dzień 7 bez nawrotu"));
        assertEquals("pl", translationService.normalizeOriginalLanguage("pl_PL", "Trzymajmy się mocno"));

        assertEquals("id", translationService.normalizeOriginalLanguage("id", "Hari ini aku tetap kuat"));
        assertEquals("id", translationService.normalizeOriginalLanguage("id-ID", "Hari ke-7 tanpa kambuh"));
        assertEquals("id", translationService.normalizeOriginalLanguage("id_ID", "Tetap semangat teman-teman"));
        assertEquals("id", translationService.normalizeOriginalLanguage("in", "Tetap fokus hari ini"));
        assertEquals("id", translationService.normalizeOriginalLanguage("in_ID", "Langkah kecil setiap hari"));
    }

    @Test
    void translatePostAsyncWritesContentPlAndIdAndSkipsSelfTranslationForPolishSource() {
        UUID postId = UUID.randomUUID();
        when(deepSeekApiUtil.translateCommunityText(anyString(), eq("post"), anyString(), any()))
                .thenAnswer(inv -> "tr-" + inv.getArgument(2));

        translationService.translatePostAsync(postId, "Dzisiaj zostaję silny", "pl-PL");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("posts"), captor.capture(), eq("post_id"), eq(postId.toString()));

        verify(deepSeekApiUtil, never()).translateCommunityText(anyString(), eq("post"), eq("pl"), any());
        verify(deepSeekApiUtil, times(12)).translateCommunityText(anyString(), eq("post"), anyString(), any());

        Map<String, Object> processingPayload = captor.getAllValues().get(0);
        assertEquals("processing", processingPayload.get("translation_status"));

        Map<String, Object> payload = captor.getAllValues().get(1);
        assertEquals("Dzisiaj zostaję silny", payload.get("content_pl"));
        assertEquals("tr-id", payload.get("content_id"));
        assertEquals("tr-en", payload.get("content_en"));
        assertEquals("tr-it", payload.get("content_it"));
        assertEquals("completed", payload.get("translation_status"));
        assertTrue(payload.containsKey("content_pl"));
        assertTrue(payload.containsKey("content_id"));
    }

    @Test
    void translateCommentAsyncWritesContentPlAndIdAndSkipsSelfTranslationForIndonesianSource() {
        UUID commentId = UUID.randomUUID();
        when(deepSeekApiUtil.translateCommunityText(anyString(), eq("comment"), anyString(), any()))
                .thenAnswer(inv -> "tr-" + inv.getArgument(2));

        translationService.translateCommentAsync(commentId, "Tetap kuat dan jangan menyerah", "id-ID");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("comments"), captor.capture(), eq("comment_id"), eq(commentId.toString()));

        verify(deepSeekApiUtil, never()).translateCommunityText(anyString(), eq("comment"), eq("id"), any());
        verify(deepSeekApiUtil, times(12)).translateCommunityText(anyString(), eq("comment"), anyString(), any());

        Map<String, Object> payload = captor.getAllValues().get(1);
        assertEquals("Tetap kuat dan jangan menyerah", payload.get("content_id"));
        assertEquals("tr-pl", payload.get("content_pl"));
        assertEquals("tr-en", payload.get("content_en"));
        assertEquals("completed", payload.get("translation_status"));
    }

    @Test
    void deepSeekLanguageNameMapsPolishAndIndonesian() throws Exception {
        DeepSeekApiUtil util = new DeepSeekApiUtil();
        Method method = DeepSeekApiUtil.class.getDeclaredMethod("languageName", String.class);
        method.setAccessible(true);

        assertEquals("Polish", method.invoke(util, "pl"));
        assertEquals("Polish", method.invoke(util, "PL"));
        assertEquals("Polish", method.invoke(util, "pl-PL"));

        assertEquals("Indonesian", method.invoke(util, "id"));
        assertEquals("Indonesian", method.invoke(util, "ID"));
        assertEquals("Indonesian", method.invoke(util, "id-ID"));
        assertEquals("Indonesian", method.invoke(util, "in"));
        assertEquals("Indonesian", method.invoke(util, "in_ID"));
    }

    @Test
    void postAndDtoAndCommentCarryContentPlAndIdAndDefaultFlags() throws Exception {
        Post post = new Post();
        post.setOriginalLanguage("pl");
        post.setContent("Dasz radę dzisiaj");
        post.setContentPl("Dasz radę dzisiaj");
        post.setContentId("Kamu pasti bisa hari ini");

        PostWithUpvotesDto dto = new PostWithUpvotesDto().withTranslationsFrom(post);
        assertEquals("Dasz radę dzisiaj", dto.getContentPl());
        assertEquals("Kamu pasti bisa hari ini", dto.getContentId());

        PostServiceImpl postService = new PostServiceImpl();

        Method postToMap = PostServiceImpl.class.getDeclaredMethod("postToMap", Post.class);
        postToMap.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> postData = (Map<String, Object>) postToMap.invoke(postService, post);
        assertEquals("Dasz radę dzisiaj", postData.get("content_pl"));
        assertEquals("Kamu pasti bisa hari ini", postData.get("content_id"));

        Method postApply = PostServiceImpl.class.getDeclaredMethod("applyTranslationFields", Post.class, Map.class);
        postApply.setAccessible(true);
        Map<String, Object> postRow = new HashMap<>();
        postRow.put("original_language", "id");
        postRow.put("content_pl", "Treść po polsku");
        postRow.put("content_id", "Konten bahasa Indonesia");
        Post mappedPost = new Post();
        postApply.invoke(postService, mappedPost, postRow);
        assertEquals("Treść po polsku", mappedPost.getContentPl());
        assertEquals("Konten bahasa Indonesia", mappedPost.getContentId());

        Method postSetOrig = PostServiceImpl.class.getDeclaredMethod("setOriginalLanguageContent", Post.class);
        postSetOrig.setAccessible(true);
        Method postClear = PostServiceImpl.class.getDeclaredMethod("clearTranslatedContent", Post.class);
        postClear.setAccessible(true);

        postClear.invoke(postService, mappedPost);
        assertNull(mappedPost.getContentPl());
        assertNull(mappedPost.getContentId());

        mappedPost.setContent("Konten baru");
        mappedPost.setOriginalLanguage("id");
        postSetOrig.invoke(postService, mappedPost);
        assertEquals("Konten baru", mappedPost.getContentId());
        assertNull(mappedPost.getContentPl());

        mappedPost.setContent("Nowa treść");
        mappedPost.setOriginalLanguage("pl");
        postClear.invoke(postService, mappedPost);
        postSetOrig.invoke(postService, mappedPost);
        assertEquals("Nowa treść", mappedPost.getContentPl());
        assertNull(mappedPost.getContentId());

        Method postFlag = PostServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        postFlag.setAccessible(true);
        assertEquals("\uD83C\uDDF5\uD83C\uDDF1", postFlag.invoke(postService, "pl"));
        assertEquals("\uD83C\uDDEE\uD83C\uDDE9", postFlag.invoke(postService, "id"));

        CommentServiceImpl commentService = new CommentServiceImpl();

        Comment comment = new Comment();
        comment.setOriginalLanguage("id");
        comment.setContent("Semangat terus");
        comment.setContentPl("Tak trzymaj");
        comment.setContentId("Semangat terus");

        Method commentToMap = CommentServiceImpl.class.getDeclaredMethod("commentToMap", Comment.class);
        commentToMap.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> commentData = (Map<String, Object>) commentToMap.invoke(commentService, comment);
        assertEquals("Tak trzymaj", commentData.get("content_pl"));
        assertEquals("Semangat terus", commentData.get("content_id"));

        Method commentApply = CommentServiceImpl.class.getDeclaredMethod("applyTranslationFields", Comment.class, Map.class);
        commentApply.setAccessible(true);
        Map<String, Object> commentRow = new HashMap<>();
        commentRow.put("original_language", "pl");
        commentRow.put("content_pl", "Komentarz po polsku");
        commentRow.put("content_id", "Komentar bahasa Indonesia");
        Comment mappedComment = new Comment();
        commentApply.invoke(commentService, mappedComment, commentRow);
        assertEquals("Komentarz po polsku", mappedComment.getContentPl());
        assertEquals("Komentar bahasa Indonesia", mappedComment.getContentId());

        Method commentSetOrig = CommentServiceImpl.class.getDeclaredMethod("setOriginalLanguageContent", Comment.class);
        commentSetOrig.setAccessible(true);
        Method commentClear = CommentServiceImpl.class.getDeclaredMethod("clearTranslatedContent", Comment.class);
        commentClear.setAccessible(true);

        commentClear.invoke(commentService, mappedComment);
        assertNull(mappedComment.getContentPl());
        assertNull(mappedComment.getContentId());

        mappedComment.setContent("Komentarz");
        mappedComment.setOriginalLanguage("pl");
        commentSetOrig.invoke(commentService, mappedComment);
        assertEquals("Komentarz", mappedComment.getContentPl());
        assertNull(mappedComment.getContentId());

        mappedComment.setContent("Komentar");
        mappedComment.setOriginalLanguage("id");
        commentClear.invoke(commentService, mappedComment);
        commentSetOrig.invoke(commentService, mappedComment);
        assertEquals("Komentar", mappedComment.getContentId());
        assertNull(mappedComment.getContentPl());

        Method commentFlag = CommentServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        commentFlag.setAccessible(true);
        assertEquals("\uD83C\uDDF5\uD83C\uDDF1", commentFlag.invoke(commentService, "pl"));
        assertEquals("\uD83C\uDDEE\uD83C\uDDE9", commentFlag.invoke(commentService, "id"));
    }

    @Test
    void getAllPostsWithUpvotesAndCountSelectsAndMapsContentPlAndId() throws Exception {
        PostServiceImpl postService = new PostServiceImpl();
        Field d1Field = PostServiceImpl.class.getDeclaredField("d1Util");
        d1Field.setAccessible(true);
        d1Field.set(postService, d1Util);

        UUID postId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Map<String, Object> row = new HashMap<>();
        row.put("post_id", postId.toString());
        row.put("user_id", userId.toString());
        row.put("user_nickname", "tester");
        row.put("user_stage", "day-7");
        row.put("content", "Stay strong");
        row.put("original_language", "en");
        row.put("content_pl", "Bądź silny");
        row.put("content_id", "Tetap kuat");
        row.put("is_deleted", 0);
        row.put("upvotes", 3);
        row.put("comment_count", 2L);
        row.put("total_count", 1L);

        when(d1Util.queryList(anyString(), eq(false), eq(10), eq(0), eq(false), eq(false)))
                .thenReturn(Collections.singletonList(row));

        PostPageResult pageResult = postService.getAllPostsWithUpvotesAndCount(0, 10, "created_at", "desc");

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(d1Util).queryList(sqlCaptor.capture(), eq(false), eq(10), eq(0), eq(false), eq(false));
        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("p.content_pl"), "Paged posts SQL should select p.content_pl");
        assertTrue(sql.contains("p.content_id"), "Paged posts SQL should select p.content_id");

        assertEquals(1, pageResult.getContent().size());
        PostWithUpvotesDto dto = pageResult.getContent().get(0);
        assertEquals("Bądź silny", dto.getContentPl());
        assertEquals("Tetap kuat", dto.getContentId());
    }
}
