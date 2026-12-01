package com.example.cursorquitterweb.service;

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

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CommunityItalianSupportTest {

    @Mock
    private CloudflareD1Util d1Util;

    @Mock
    private DeepSeekApiUtil deepSeekApiUtil;

    @InjectMocks
    private CommunityContentTranslationServiceImpl translationService;

    @Test
    void normalizeOriginalLanguageRecognizesItalianVariants() {
        assertEquals("it", translationService.normalizeOriginalLanguage("it", "Ce la posso fare oggi"));
        assertEquals("it", translationService.normalizeOriginalLanguage("it-IT", "Giorno 5 senza ricadute"));
        assertEquals("it", translationService.normalizeOriginalLanguage("it_IT", "Restiamo forti"));
    }

    @Test
    void translatePostAsyncWritesContentItAndSkipsSelfTranslationForItalianSource() {
        UUID postId = UUID.randomUUID();
        when(deepSeekApiUtil.translateCommunityText(anyString(), eq("post"), anyString(), any()))
                .thenAnswer(inv -> "tr-" + inv.getArgument(2));

        translationService.translatePostAsync(postId, "Oggi resto lucido", "it-IT");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> captor = ArgumentCaptor.forClass(Map.class);
        verify(d1Util, times(2)).updateById(eq("posts"), captor.capture(), eq("post_id"), eq(postId.toString()));

        Map<String, Object> processingPayload = captor.getAllValues().get(0);
        assertEquals("processing", processingPayload.get("translation_status"));

        Map<String, Object> payload = captor.getAllValues().get(1);
        assertEquals("Oggi resto lucido", payload.get("content_it"));
        assertEquals("tr-en", payload.get("content_en"));
        assertEquals("tr-es", payload.get("content_es"));
        assertEquals("completed", payload.get("translation_status"));
        assertTrue(payload.containsKey("content_it"));
    }

    @Test
    void deepSeekLanguageNameMapsItalian() throws Exception {
        DeepSeekApiUtil util = new DeepSeekApiUtil();
        Method method = DeepSeekApiUtil.class.getDeclaredMethod("languageName", String.class);
        method.setAccessible(true);
        assertEquals("Italian", method.invoke(util, "it"));
        assertEquals("Italian", method.invoke(util, "IT"));
    }

    @Test
    void postAndDtoAndCommentCarryContentItAndItalianDefaultFlag() throws Exception {
        Post post = new Post();
        post.setOriginalLanguage("it");
        post.setContent("Forza ragazzi");
        post.setContentIt("Forza ragazzi");

        PostWithUpvotesDto dto = new PostWithUpvotesDto().withTranslationsFrom(post);
        assertEquals("Forza ragazzi", dto.getContentIt());

        PostServiceImpl postService = new PostServiceImpl();
        Method postApply = PostServiceImpl.class.getDeclaredMethod("applyTranslationFields", Post.class, Map.class);
        postApply.setAccessible(true);
        Map<String, Object> postRow = new HashMap<>();
        postRow.put("original_language", "it");
        postRow.put("content_it", "Contenuto italiano");
        Post mappedPost = new Post();
        postApply.invoke(postService, mappedPost, postRow);
        assertEquals("Contenuto italiano", mappedPost.getContentIt());

        Method postFlag = PostServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        postFlag.setAccessible(true);
        assertEquals("\uD83C\uDDEE\uD83C\uDDF9", postFlag.invoke(postService, "it"));

        CommentServiceImpl commentService = new CommentServiceImpl();
        Method commentApply = CommentServiceImpl.class.getDeclaredMethod("applyTranslationFields", Comment.class, Map.class);
        commentApply.setAccessible(true);
        Map<String, Object> commentRow = new HashMap<>();
        commentRow.put("original_language", "it");
        commentRow.put("content_it", "Commento italiano");
        Comment mappedComment = new Comment();
        commentApply.invoke(commentService, mappedComment, commentRow);
        assertEquals("Commento italiano", mappedComment.getContentIt());

        Method commentFlag = CommentServiceImpl.class.getDeclaredMethod("defaultEmojiCountryByLanguage", String.class);
        commentFlag.setAccessible(true);
        assertEquals("\uD83C\uDDEE\uD83C\uDDF9", commentFlag.invoke(commentService, "it"));
        assertNotNull(mappedComment.getContentIt());
    }
}
