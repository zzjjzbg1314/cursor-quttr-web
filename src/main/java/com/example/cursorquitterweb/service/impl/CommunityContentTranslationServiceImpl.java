package com.example.cursorquitterweb.service.impl;

import com.example.cursorquitterweb.service.CommunityContentTranslationService;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.EntityMapper;
import com.example.cursorquitterweb.util.DeepSeekApiUtil;
import com.example.cursorquitterweb.util.LogUtil;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class CommunityContentTranslationServiceImpl implements CommunityContentTranslationService {

    private static final Logger logger = LogUtil.getLogger(CommunityContentTranslationServiceImpl.class);
    private static final String[] SUPPORTED_LANGUAGES = {"zh", "en", "ja", "ko", "de", "fr", "pt", "es", "it", "pl", "id", "nl", "sv"};
    private static final int MAX_TRANSLATION_RETRY_COUNT = 5;
    private static final int MAX_TRANSLATION_ATTEMPT_COUNT = MAX_TRANSLATION_RETRY_COUNT + 1;
    private static final long RETRY_BASE_DELAY_MILLIS = 1000L;

    @Autowired
    private CloudflareD1Util d1Util;

    @Autowired
    private DeepSeekApiUtil deepSeekApiUtil;

    @Override
    public String normalizeOriginalLanguage(String originalLanguage, String content) {
        if (originalLanguage != null && !originalLanguage.trim().isEmpty()) {
            String lang = originalLanguage.trim().toLowerCase(Locale.ROOT).replace('_', '-');
            int separatorIndex = lang.indexOf('-');
            if (separatorIndex > 0) {
                lang = lang.substring(0, separatorIndex);
            }
            if ("in".equals(lang)) {
                lang = "id";
            }
            for (String supportedLanguage : SUPPORTED_LANGUAGES) {
                if (supportedLanguage.equals(lang)) {
                    return lang;
                }
            }
        }
        if (containsScript(content, Character.UnicodeScript.HAN)) {
            return "zh";
        }
        if (containsScript(content, Character.UnicodeScript.HIRAGANA)
            || containsScript(content, Character.UnicodeScript.KATAKANA)) {
            return "ja";
        }
        if (containsScript(content, Character.UnicodeScript.HANGUL)) {
            return "ko";
        }
        return "en";
    }

    @Async("communityTranslationExecutor")
    @Override
    public void translatePostAsync(UUID postId, String content, String originalLanguage) {
        translateAsync("posts", "post_id", postId, content, originalLanguage, "post");
    }

    @Async("communityTranslationExecutor")
    @Override
    public void translateCommentAsync(UUID commentId, String content, String originalLanguage) {
        translateAsync("comments", "comment_id", commentId, content, originalLanguage, "comment");
    }

    private void translateAsync(String tableName, String idColumn, UUID id, String content, String originalLanguage, String contentType) {
        if (id == null || content == null || content.trim().isEmpty()) {
            return;
        }

        String normalizedLanguage = normalizeOriginalLanguage(originalLanguage, content);
        markTranslationProcessing(tableName, idColumn, id);

        Exception lastException = null;
        for (int attempt = 1; attempt <= MAX_TRANSLATION_ATTEMPT_COUNT; attempt++) {
            try {
                Map<String, Object> translations = buildTranslations(content, normalizedLanguage, contentType);
                translations.put("translation_status", "completed");
                translations.put("translated_at", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
                translations.put("updated_at", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
                d1Util.updateById(tableName, translations, idColumn, EntityMapper.uuidToString(id));
                if (attempt > 1) {
                    logger.info("社区内容翻译重试成功，table: {}, id: {}, attempt: {}", tableName, id, attempt);
                }
                return;
            } catch (Exception e) {
                lastException = e;
                if (attempt >= MAX_TRANSLATION_ATTEMPT_COUNT) {
                    break;
                }
                logger.warn("社区内容翻译失败，准备重试，table: {}, id: {}, attempt: {}/{}",
                        tableName, id, attempt, MAX_TRANSLATION_ATTEMPT_COUNT, e);
                waitBeforeRetry(attempt);
            }
        }

        logger.error("社区内容翻译最终失败，table: {}, id: {}, retryCount: {}",
                tableName, id, MAX_TRANSLATION_RETRY_COUNT, lastException);
        markTranslationFailed(tableName, idColumn, id);
    }

    private Map<String, Object> buildTranslations(String content, String normalizedLanguage, String contentType) {
        Map<String, Object> translations = new HashMap<>();
        List<String> targetLanguages = new ArrayList<>();
        for (String targetLanguage : SUPPORTED_LANGUAGES) {
            if (normalizedLanguage.equals(targetLanguage)) {
                translations.put("content_" + targetLanguage, content);
            } else {
                targetLanguages.add(targetLanguage);
            }
        }

        // 优先单次批量翻译 12 语种，失败或缺失项再逐语种兜底（兼容旧单测与异常恢复）。
        Map<String, String> batchResults = Collections.emptyMap();
        if (!targetLanguages.isEmpty()) {
            try {
                Map<String, String> response = deepSeekApiUtil.translateCommunityTextBatch(
                    content, contentType, normalizedLanguage, targetLanguages);
                if (response != null) {
                    batchResults = response;
                }
            } catch (Exception e) {
                logger.warn("批量翻译调用异常，回退逐语种翻译，contentType: {}, err: {}", contentType, e.getMessage());
            }
        }

        for (String targetLanguage : targetLanguages) {
            String translatedContent = batchResults.get(targetLanguage);
            if (translatedContent == null || translatedContent.trim().isEmpty()) {
                translatedContent = deepSeekApiUtil.translateCommunityText(content, contentType, targetLanguage, null);
            }
            translations.put("content_" + targetLanguage, translatedContent);
        }
        return translations;
    }

    private void markTranslationProcessing(String tableName, String idColumn, UUID id) {
        try {
            Map<String, Object> data = new HashMap<>();
            data.put("translation_status", "processing");
            data.put("updated_at", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
            d1Util.updateById(tableName, data, idColumn, EntityMapper.uuidToString(id));
        } catch (Exception e) {
            logger.warn("更新翻译处理中状态失败，table: {}, id: {}", tableName, id, e);
        }
    }

    private void markTranslationFailed(String tableName, String idColumn, UUID id) {
        try {
            Map<String, Object> failed = new HashMap<>();
            failed.put("translation_status", "failed");
            failed.put("updated_at", EntityMapper.offsetDateTimeToString(OffsetDateTime.now()));
            d1Util.updateById(tableName, failed, idColumn, EntityMapper.uuidToString(id));
        } catch (Exception e) {
            logger.error("更新翻译失败状态失败，table: {}, id: {}", tableName, id, e);
        }
    }

    private void waitBeforeRetry(int failedAttempt) {
        try {
            Thread.sleep(RETRY_BASE_DELAY_MILLIS * failedAttempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean containsScript(String text, Character.UnicodeScript script) {
        if (text == null) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            if (Character.UnicodeScript.of(text.charAt(i)) == script) {
                return true;
            }
        }
        return false;
    }
}
