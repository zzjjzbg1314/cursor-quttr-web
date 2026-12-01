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
class CommunityDutchSwedishSupportTest {

    @Mock
    private CloudflareD1Util d1Util;

    @Mock
    private DeepSeekApiUtil deepSeekApiUtil;

    @InjectMocks
    private CommunityContentTranslationServiceImpl translationService;

    @Test
    void normalizeOriginalLanguageRecognizesDutchAndSwedishVariants() {
        assertEquals("nl", translationService.normalizeOriginalLanguage("nl", "Vandaag blijf ik rustig"));
        assertEquals("nl", translationService.normalizeOriginalLanguage("nl-NL", "Dag 7 zonder terugval"));
        assertEquals("nl", translationService.normalizeOriginalLanguage("nl_BE", "Blijf sterk iedereen"));

        assertEquals("sv", translationService.normalizeOriginalLanguage("sv", "Idag håller jag mig stark"));
        assertEquals("sv", translationService.normalizeOriginalLanguage("sv-SE", "Dag 7 utan återfall"));
        assertEquals("sv", translationService.normalizeOriginalLanguage("sv_FI", "Fortsätt kämpa vänner"));
    }

    @Test
    void translatePostAsyncWritesContentNlAndSvAndSkipsSelfTranslationForDutchSource() {
        UUID postId = UUID.randomUUID();
        when(deepSeekApiUtil.translateCommunityText(anyString(), eq("post"), anyString(), any()))
                .thenAnswer(inv -> "tr-" + inv.getArgument(2));

        translationService.translatePostAsync(postId, "Vandaag blijf ik sterk", "nl-NL");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("posts"), captor.capture(), eq("post_id"), eq(postId.toString()));

        verify(deepSeekApiUtil, never()).translateCommunityText(anyString(), eq("post"), eq("nl"), any());
        verify(deepSeekApiUtil, times(12)).translateCommunityText(anyString(), eq("post"), anyString(), any());

        Map<String, Object> processingPayload = captor.getAllValues().get(0);
        assertEquals("processing", processingPayload.get("translation_status"));

        Map<String, Object> payload = captor.getAllValues().get(1);
        assertEquals("Vandaag blijf ik sterk", payload.get("content_nl"));
        assertEquals("tr-sv", payload.get("content_sv"));
        assertEquals("tr-en", payload.get("content_en"));
        assertEquals("tr-pl", payload.get("content_pl"));
        assertEquals("tr-id", payload.get("content_id"));
        assertEquals("completed", payload.get("translation_status"));
        assertTrue(payload.containsKey("content_nl"));
        assertTrue(payload.containsKey("content_sv"));
    }

    @Test
    void translateCommentAsyncWritesContentNlAndSvAndSkipsSelfTranslationForSwedishSource() {
        UUID commentId = UUID.randomUUID();
        when(deepSeekApiUtil.translateCommunityText(anyString(), eq("comment"), anyString(), any()))
                .thenAnswer(inv -> "tr-" + inv.getArgument(2));

        translationService.translateCommentAsync(commentId, "Håll ut och ge inte upp", "sv-SE");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("comments"), captor.capture(), eq("comment_id"), eq(commentId.toString()));

        verify(deepSeekApiUtil, never()).translateCommunityText(anyString(), eq("comment"), eq("sv"), any());
        verify(deepSeekApiUtil, times(12)).translateCommunityText(anyString(), eq("comment"), anyString(), any());

        Map<String, Object> payload = captor.getAllValues().get(1);
        assertEquals("Håll ut och ge inte upp", payload.get("content_sv"));
        assertEquals("tr-nl", payload.get("content_nl"));
        assertEquals("tr-en", payload.get("content_en"));
        assertEquals("completed", payload.get("translation_status"));
    }

    @Test
    void deepSeekLanguageNameMapsDutchAndSwedish() throws Exception {
        DeepSeekApiUtil util = new DeepSeekApiUtil();
        Method method = DeepSeekApiUtil.class.getDeclaredMethod("languageName", String.class);
        method.setAccessible(true);

        assertEquals("Dutch", method.invoke(util, "nl"));
        assertEquals("Dutch", method.invoke(util, "NL"));
        assertEquals("Dutch", method.invoke(util, "nl-NL"));
        assertEquals("Dutch", method.invoke(util, "nl_BE"));

        assertEquals("Swedish", method.invoke(util, "sv"));
        assertEquals("Swedish", method.invoke(util, "SV"));
        assertEquals("Swedish", method.invoke(util, "sv-SE"));
        assertEquals("Swedish", method.invoke(util, "sv_FI"));
    }

    @Test
    void postAndDtoAndCommentCarryContentNlAndSvAndDefaultFlags() throws Exception {
        Post post = new Post();
        post.setOriginalLanguage("nl");
        post.setContent("Je kunt het vandaag");
        post.setContentNl("Je kunt het vandaag");
        post.setContentSv("Du klarar det idag");

        PostWithUpvotesDto dto = new PostWithUpvotesDto().withTranslationsFrom(post);
        assertEquals("Je kunt het vandaag", dto.getContentNl());
        assertEquals("Du klarar det idag", dto.getContentSv());

        PostServiceImpl postService = new PostServiceImpl();

        Method postToMap = PostServiceImpl.class.getDeclaredMethod("postToMap", Post.class);
        postToMap.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> postData = (Map<String, Object>) postToMap.invoke(postService, post);
        assertEquals("Je kunt het vandaag", postData.get("content_nl"));
        assertEquals("Du klarar det idag", postData.get("content_sv"));

        Method postApply = PostServiceImpl.class.getDeclaredMethod("applyTranslationFields", Post.class, Map.class);
        postApply.setAccessible(true);
        Map<String, Object> postRow = new HashMap<>();
        postRow.put("original_language", "sv");
        postRow.put("content_nl", "Nederlandse inhoud");
        postRow.put("content_sv", "Svenskt innehåll");
        Post mappedPost = new Post();
        postApply.invoke(postService, mappedPost, postRow);
        assertEquals("Nederlandse inhoud", mappedPost.getContentNl());
        assertEquals("Svenskt innehåll", mappedPost.getContentSv());

        Method postSetOrig = PostServiceImpl.class.getDeclaredMethod("setOriginalLanguageContent", Post.class);
        postSetOrig.setAccessible(true);
        Method postClear = PostServiceImpl.class.getDeclaredMethod("clearTranslatedContent", Post.class);
        postClear.setAccessible(true);

        postClear.invoke(postService, mappedPost);
        assertNull(mappedPost.getContentNl());
        assertNull(mappedPost.getContentSv());

        mappedPost.setContent("Nytt innehåll");
        mappedPost.setOriginalLanguage("sv");
        postSetOrig.invoke(postService, mappedPost);
        assertEquals("Nytt innehåll", mappedPost.getContentSv());
        assertNull(mappedPost.getContentNl());

        mappedPost.setContent("Nieuwe inhoud");
        mappedPost.setOriginalLanguage("nl");
        postClear.invoke(postService, mappedPost);
        postSetOrig.invoke(postService, mappedPost);
        assertEquals("Nieuwe inhoud", mappedPost.getContentNl());
        assertNull(mappedPost.getContentSv());

        Method postFlag = PostServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        postFlag.setAccessible(true);
        assertEquals("\uD83C\uDDF3\uD83C\uDDF1", postFlag.invoke(postService, "nl"));
        assertEquals("\uD83C\uDDF8\uD83C\uDDEA", postFlag.invoke(postService, "sv"));

        CommentServiceImpl commentService = new CommentServiceImpl();

        Comment comment = new Comment();
        comment.setOriginalLanguage("sv");
        comment.setContent("Fortsätt så");
        comment.setContentNl("Ga zo door");
        comment.setContentSv("Fortsätt så");

        Method commentToMap = CommentServiceImpl.class.getDeclaredMethod("commentToMap", Comment.class);
        commentToMap.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Object> commentData = (Map<String, Object>) commentToMap.invoke(commentService, comment);
        assertEquals("Ga zo door", commentData.get("content_nl"));
        assertEquals("Fortsätt så", commentData.get("content_sv"));

        Method commentApply = CommentServiceImpl.class.getDeclaredMethod("applyTranslationFields", Comment.class, Map.class);
        commentApply.setAccessible(true);
        Map<String, Object> commentRow = new HashMap<>();
        commentRow.put("original_language", "nl");
        commentRow.put("content_nl", "Nederlandse reactie");
        commentRow.put("content_sv", "Svensk kommentar");
        Comment mappedComment = new Comment();
        commentApply.invoke(commentService, mappedComment, commentRow);
        assertEquals("Nederlandse reactie", mappedComment.getContentNl());
        assertEquals("Svensk kommentar", mappedComment.getContentSv());

        Method commentSetOrig = CommentServiceImpl.class.getDeclaredMethod("setOriginalLanguageContent", Comment.class);
        commentSetOrig.setAccessible(true);
        Method commentClear = CommentServiceImpl.class.getDeclaredMethod("clearTranslatedContent", Comment.class);
        commentClear.setAccessible(true);

        commentClear.invoke(commentService, mappedComment);
        assertNull(mappedComment.getContentNl());
        assertNull(mappedComment.getContentSv());

        mappedComment.setContent("Reactie");
        mappedComment.setOriginalLanguage("nl");
        commentSetOrig.invoke(commentService, mappedComment);
        assertEquals("Reactie", mappedComment.getContentNl());
        assertNull(mappedComment.getContentSv());

        mappedComment.setContent("Kommentar");
        mappedComment.setOriginalLanguage("sv");
        commentClear.invoke(commentService, mappedComment);
        commentSetOrig.invoke(commentService, mappedComment);
        assertEquals("Kommentar", mappedComment.getContentSv());
        assertNull(mappedComment.getContentNl());

        Method commentFlag = CommentServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        commentFlag.setAccessible(true);
        assertEquals("\uD83C\uDDF3\uD83C\uDDF1", commentFlag.invoke(commentService, "nl"));
        assertEquals("\uD83C\uDDF8\uD83C\uDDEA", commentFlag.invoke(commentService, "sv"));
    }

    @Test
    void getAllPostsWithUpvotesAndCountSelectsAndMapsContentNlAndSv() throws Exception {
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
        row.put("content_nl", "Blijf sterk");
        row.put("content_sv", "Håll dig stark");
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
        assertTrue(sql.contains("p.content_nl"), "Paged posts SQL should select p.content_nl");
        assertTrue(sql.contains("p.content_sv"), "Paged posts SQL should select p.content_sv");

        assertEquals(1, pageResult.getContent().size());
        PostWithUpvotesDto dto = pageResult.getContent().get(0);
        assertEquals("Blijf sterk", dto.getContentNl());
        assertEquals("Håll dig stark", dto.getContentSv());
    }
}
