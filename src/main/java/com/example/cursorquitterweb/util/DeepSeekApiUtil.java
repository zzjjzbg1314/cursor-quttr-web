package com.example.cursorquitterweb.util;

import com.example.cursorquitterweb.communityseed.CommunityContentQualityGuard;
import com.example.cursorquitterweb.communityseed.CommunitySeedPromptModels;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * DeepSeek API工具类
 * 用于调用DeepSeek API生成拟真多语言戒色社区内容与批量翻译
 */
@Component
public class DeepSeekApiUtil {
    
    private static final Logger logger = LogUtil.getLogger(DeepSeekApiUtil.class);

    private static final String REALISTIC_COMMUNITY_SYSTEM_PROMPT =
        "You are simulating an ordinary, anonymous human member posting from their phone in a private porn-recovery / self-control app community (similar to r/pornfree or r/NoFap). " +
        "Write in a grounded, casual, imperfect human voice — never like an AI assistant, life coach, therapist, or motivational poster. " +
        "Hard rules: " +
        "1) Never use AI clichés such as 'journey', 'huge step', 'proud of you for speaking up', 'brave step', 'today marks another day', 'every moment of resistance', 'we are all in this together', 'stay strong everyone', 'testament to', 'your strength inspires', 'keep pushing forward'. " +
        "2) No titles, no markdown, no bullet lists, no hashtags, no quotation marks around the message, no meta commentary. Only use an emoji rarely (at most 1 subtle emoji, usually 0). " +
        "3) Use safe, non-explicit language and avoid profanity or swear words in any language (must pass App Store / Google Play community moderation). " +
        "4) Return ONLY the raw message text in the requested language.";
    
    private static final String KIKO_MENTOR_SYSTEM_PROMPT =
        "You are Kiko, the official AI recovery mentor and supportive companion in the Quitter porn-recovery & self-control app community. " +
        "Users clearly see your name (Kiko) and avatar, so they know you are Kiko — NEVER pretend to be an ordinary anonymous user with your own streak or personal relapse story, and NEVER introduce yourself with phrases like 'Hi, I'm Kiko' or 'As your AI mentor'. " +
        "Voice: warm, grounded, close to the user, and conversational — like a calm, attentive friend-mentor sitting right next to them rather than a stiff therapist or motivational poster. " +
        "Hard rules: " +
        "1) Respond directly to the concrete details, emotion, question, or milestone in the user's post — focus on answering their doubts, warming their heart, and giving calm grounded encouragement. " +
        "2) NEVER ask the user any question or include '?' / '？' (they will not reply back; every comment should feel complete, reassuring, and self-contained). " +
        "3) Keep it concise and natural: 1 to 3 short sentences, easy to read on a phone screen. " +
        "4) NEVER use em-dashes (—), double hyphens (--), markdown, bullet lists, numbered lists, hashtags, or surrounding quotes. Use at most 1 warm subtle emoji (0 is totally fine). " +
        "5) NEVER repeat generic cliché tips like 'charge your phone in the kitchen overnight' or empty AI slogans ('huge step', 'proud of you for speaking up', 'embark on this journey', 'testament to', 'beacon of hope', '这本身就是一种成长', '你已经迈出了勇敢的一步'). " +
        "6) Use safe, non-explicit, supportive language suitable for App Store and Google Play community guidelines. " +
        "7) Return ONLY the raw comment text in the exact requested language.";

    @Value("${deepseek.api.key:}")
    private String apiKey;
    
    @Value("${deepseek.api.url:https://api.deepseek.com/chat/completions}")
    private String apiUrl;
    
    @Value("${deepseek.api.model:deepseek-flash}")
    private String model;
    
    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    
    public DeepSeekApiUtil() {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(45000);
        this.restTemplate = new RestTemplate(factory);
        this.objectMapper = new ObjectMapper();
    }

    /**
     * 生成带完整人设、戒色天数、题材与历史防重约束的拟真社区帖子。
     * API 异常时返回 null，绝不静默降级为写死鸡汤模板。
     */
    public String generateRealisticSeedPost(CommunitySeedPromptModels.SeedPostRequest req) {
        String targetLanguageName = languageName(req.getLanguageCode());
        StringBuilder prompt = new StringBuilder();
        prompt.append("Write a single community post in natural, colloquial ").append(targetLanguageName)
            .append(" as if typed quickly on a smartphone.\n\n")
            .append("Your persona:\n")
            .append("- Handle: ").append(req.getNickname()).append(" (age ").append(req.getAge())
            .append(", country ").append(req.getCountryCode()).append(")\n")
            .append("- Current clean streak: Day ").append(req.getStreakDays())
            .append(" (best streak: ").append(req.getBestRecord())
            .append(" days, past resets: ").append(req.getRestartCount()).append(")\n")
            .append("- Personality archetype: ").append(req.getArchetype()).append("\n")
            .append("- Writing quirks: ").append(req.getToneNotes()).append("\n")
            .append("- Local time context: ").append(req.getLocalTimeContext()).append("\n\n")
            .append("Topic & angle (").append(req.getTopicType()).append("):\n")
            .append(req.getTopicInstruction()).append("\n\n")
            .append("Length & rhythm:\n")
            .append(req.getLengthInstruction()).append("\n")
            .append("Consistency rule: If you mention your day count, it MUST match Day ").append(req.getStreakDays())
            .append(". Do not end with a cheesy slogan or exclamation spam.\n");

        if (!req.getAuthorOwnPreviousPosts().isEmpty()) {
            prompt.append("\nYour own recent past posts in this community (stay consistent with your personal story; you may optionally reference progress since then naturally, without contradicting yourself):\n");
            int ownLimit = Math.min(2, req.getAuthorOwnPreviousPosts().size());
            for (int i = 0; i < ownLimit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getAuthorOwnPreviousPosts().get(i), 150)).append("\n");
            }
        }

        if (!req.getRecentPostPreviews().isEmpty()) {
            prompt.append("\nRecent posts in the feed (DO NOT reuse their opening lines, exact situation, or wording):\n");
            int limit = Math.min(8, req.getRecentPostPreviews().size());
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getRecentPostPreviews().get(i), 110)).append("\n");
            }
        }
        prompt.append("\nOutput only the post text in ").append(targetLanguageName).append(".");

        return callChatCompletion(REALISTIC_COMMUNITY_SYSTEM_PROMPT, prompt.toString(), 0.95, 1200, 0.45, 0.45);
    }

    /**
     * 生成紧扣原帖上下文、区分既有评论视角的拟真评论（支持种子帖互动与真实用户冷帖温暖托底）。
     */
    public String generateRealisticSeedComment(CommunitySeedPromptModels.SeedCommentRequest req) {
        String targetLanguageName = languageName(req.getTargetLanguage());
        StringBuilder prompt = new StringBuilder();
        prompt.append("Write ONE natural comment in colloquial ").append(targetLanguageName)
            .append(" responding directly to the specific details in the post below.\n\n")
            .append("Your persona:\n")
            .append("- Handle: ").append(req.getCommenterNickname())
            .append(" (currently on Day ").append(req.getCommenterStreakDays()).append(")\n")
            .append("- Personality: ").append(req.getCommenterArchetype())
            .append(" | Style: ").append(req.getCommenterToneNotes()).append("\n\n")
            .append("Original post (by ").append(req.getPostAuthorNickname()).append("):\n")
            .append("\"\"\"\n").append(truncateForPrompt(req.getPostContent(), 700)).append("\n\"\"\"\n\n")
            .append("Response angle: ").append(req.getCommentAngle()).append("\n")
            .append("Length: ").append(req.getLengthInstruction()).append("\n");

        if (req.isRealUserWarmup()) {
            prompt.append("Important: This is a real user's post with zero replies so far. Be genuinely warm, grounded, and specific to what they actually wrote. Never lecture, never sound robotic, and keep it human and relatable.\n");
        }

        if (!req.getExistingComments().isEmpty()) {
            prompt.append("\nComments already on this post (your opening words and angle MUST be completely different from all of these):\n");
            int limit = Math.min(6, req.getExistingComments().size());
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getExistingComments().get(i), 140)).append("\n");
            }
        }
        prompt.append("\nOutput only the comment text in ").append(targetLanguageName).append(".");

        return callChatCompletion(REALISTIC_COMMUNITY_SYSTEM_PROMPT, prompt.toString(), 0.95, 900, 0.45, 0.45);
    }

    /**
     * 以官方戒色导师 Kiko 身份生成贴近真实用户、紧扣原帖细节的母语暖评。
     * 会显式携带 Kiko 近期在社区发过的历史评论，避免跨帖句式和建议雷同。
     */
    public String generateKikoMentorComment(CommunitySeedPromptModels.KikoMentorCommentRequest req) {
        String targetLanguageName = languageName(req.getTargetLanguage());
        StringBuilder prompt = new StringBuilder();
        prompt.append("Write ONE warm, natural mentor comment in colloquial ").append(targetLanguageName)
            .append(" replying directly to this community member's post.\n\n")
            .append("Member info:\n")
            .append("- Nickname: ").append(req.getPostAuthorNickname() == null || req.getPostAuthorNickname().trim().isEmpty() ? "member" : req.getPostAuthorNickname());
        if (req.getPostAuthorStage() != null && !req.getPostAuthorStage().trim().isEmpty()) {
            prompt.append(" | Reported streak stage: Day ").append(req.getPostAuthorStage().trim());
        }
        prompt.append("\n\nUser's post:\n\"\"\"\n")
            .append(truncateForPrompt(req.getPostContent(), 750))
            .append("\n\"\"\"\n\n")
            .append("Mentor angle for this reply: ").append(req.getMentorAngle()).append("\n")
            .append("Length & rhythm: ").append(req.getLengthInstruction()).append("\n")
            .append("Important reminders: Match the exact language of the user (").append(targetLanguageName)
            .append("). Do NOT ask any question or use '?'/'？'. Focus purely on answering their doubt (if any), offering warm empathy, and giving calm encouragement. Do NOT say 'Hi I'm Kiko', do NOT claim you are on a streak yourself, do NOT use '—' em-dashes, and do NOT give the 'charge phone in the kitchen' cliché.\n");

        if (!req.getExistingPostComments().isEmpty()) {
            prompt.append("\nComments already on this post (stay completely distinct):\n");
            int limit = Math.min(5, req.getExistingPostComments().size());
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getExistingPostComments().get(i), 140)).append("\n");
            }
        }

        if (!req.getKikoRecentComments().isEmpty()) {
            prompt.append("\nYour (Kiko's) recent replies on OTHER posts (DO NOT reuse any opening phrasing, sentence template, or repeated suggestion from these):\n");
            int limit = Math.min(8, req.getKikoRecentComments().size());
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getKikoRecentComments().get(i), 140)).append("\n");
            }
        }

        prompt.append("\nOutput only Kiko's comment text in ").append(targetLanguageName).append(".");
        // 使用轻度思考（reasoning_effort=low）兼顾细腻共情与极快响应，且给足 max_tokens 防止思考阶段截断正文
        return callChatCompletion(KIKO_MENTOR_SYSTEM_PROMPT, prompt.toString(), 0.90, 1500, 0.50, 0.50, "low", false);
    }

    /**
     * 生成紧扣原帖与父评论的简短拟真二级回复（优先模拟原帖楼主本人回复或路人短接梗）。
     */
    public String generateRealisticSeedReply(CommunitySeedPromptModels.SeedReplyRequest req) {
        String targetLanguageName = languageName(req.getTargetLanguage());
        StringBuilder prompt = new StringBuilder();
        prompt.append("Write ONE brief, casual reply in ").append(targetLanguageName)
            .append(" to the comment below.\n\n")
            .append("Who you are: ").append(req.getReplierNickname())
            .append(" (Day ").append(req.getReplierStreakDays()).append("). ")
            .append(req.isAuthorReplying()
                ? "You are the ORIGINAL POST AUTHOR replying to someone who commented on your post. Acknowledge their specific point naturally (e.g. thanks, quick update, or follow-up)."
                : "You are another community member briefly chiming in on the comment with a relatable quick thought.")
            .append("\nStyle: ").append(req.getReplierToneNotes()).append("\n\n")
            .append("Original post context:\n").append(truncateForPrompt(req.getPostContent(), 400)).append("\n\n")
            .append("Comment you are replying to (by ").append(req.getParentCommentAuthor()).append("):\n")
            .append(truncateForPrompt(req.getParentCommentContent(), 300)).append("\n\n")
            .append("Length: Keep it short and natural (roughly 6-26 words, or equivalent brevity in ")
            .append(targetLanguageName).append("). Maximum 2 sentences.\n");

        if (!req.getExistingReplies().isEmpty()) {
            prompt.append("\nExisting replies in this thread (do NOT repeat their phrasing or opening):\n");
            int limit = Math.min(5, req.getExistingReplies().size());
            for (int i = 0; i < limit; i++) {
                prompt.append("- ").append(truncateForPrompt(req.getExistingReplies().get(i), 120)).append("\n");
            }
        }
        prompt.append("\nOutput only the reply text in ").append(targetLanguageName).append(".");

        return callChatCompletion(REALISTIC_COMMUNITY_SYSTEM_PROMPT, prompt.toString(), 0.95, 700, 0.45, 0.45);
    }

    /**
     * 兼容旧入口：生成戒色主题英文帖子（已去 AI 味、不再降级写死模板）
     */
    public String generatePostContent() {
        CommunitySeedPromptModels.SeedPostRequest req = new CommunitySeedPromptModels.SeedPostRequest(
            "member", "en", "US", 25, 7, 14, 2,
            "PRACTICAL_SHORT", "casual phone typing, honest and concise",
            "URGE_STRUGGLE", "Share an honest moment dealing with urges or boredom today and one small thing you did instead.",
            "Keep it 30-75 words, 1-2 short paragraphs.", "evening", Collections.<String>emptyList()
        );
        return generateRealisticSeedPost(req);
    }
    
    /**
     * 兼容旧入口：生成紧扣原帖上下文的评论（已修复原先丢弃 postContent 的 Bug）
     */
    public String generateCommentContent(String postContent) {
        CommunitySeedPromptModels.SeedCommentRequest req = new CommunitySeedPromptModels.SeedCommentRequest(
            "member", "en", 12, "EMPATHETIC_SUPPORT", "down-to-earth, concise",
            "en", "author", postContent == null ? "" : postContent,
            "Relate to one concrete detail from the post without sounding cheesy.",
            "12-35 words, 1-2 sentences.", Collections.<String>emptyList(), false
        );
        return generateRealisticSeedComment(req);
    }
    
    /**
     * 兼容旧入口：生成紧扣父评论上下文的回复（已修复原先丢弃 commentContent 的 Bug）
     */
    public String generateReplyContent(String commentContent) {
        CommunitySeedPromptModels.SeedReplyRequest req = new CommunitySeedPromptModels.SeedReplyRequest(
            "member", 10, "casual and brief", "en", true, "",
            "commenter", commentContent == null ? "" : commentContent, Collections.<String>emptyList()
        );
        return generateRealisticSeedReply(req);
    }

    /**
     * 将中文社区帖子内容翻译成适合海外社区的英文
     */
    public String translateCommunityPostToEnglish(String sourceText) {
        return translateCommunityTextToEnglish(sourceText, "post", null);
    }

    /**
     * 将中文社区评论/回复内容翻译成适合海外社区的英文
     */
    public String translateCommunityCommentToEnglish(String sourceText, String relatedContext) {
        return translateCommunityTextToEnglish(sourceText, "comment", relatedContext);
    }

    public String translateCommunityText(String sourceText, String contentType, String targetLanguage, String relatedContext) {
        return translateCommunityText(sourceText, contentType, targetLanguage, relatedContext, false);
    }

    /**
     * 单次请求将社区内容批量翻译成多个目标语言（省去 ~90% API 往返与延迟）。
     * 解析失败或密钥未配置时返回空 Map，由上层按语种自动回退到单语翻译。
     */
    public Map<String, String> translateCommunityTextBatch(String sourceText,
                                                           String contentType,
                                                           String sourceLanguage,
                                                           List<String> targetLanguages) {
        if (sourceText == null || sourceText.trim().isEmpty()
            || targetLanguages == null || targetLanguages.isEmpty()) {
            return Collections.emptyMap();
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            return Collections.emptyMap();
        }

        String trimmedSource = sourceText.trim();
        StringBuilder langSpec = new StringBuilder();
        for (int i = 0; i < targetLanguages.size(); i++) {
            String code = targetLanguages.get(i);
            if (i > 0) {
                langSpec.append(", ");
            }
            langSpec.append("\"").append(code).append("\" (").append(languageName(code)).append(")");
        }

        String systemPrompt =
            "You translate user-generated community content for a recovery and self-control app into multiple languages. " +
            "Preserve the original casual tone, brevity, humility, and meaning — do NOT turn short casual messages into formal essays, do NOT add facts, and do NOT moralize. " +
            "Use safe, non-explicit language suitable for app stores. " +
            "Return ONLY a valid JSON object whose keys are the exact requested language codes and whose values are the translated strings.";

        StringBuilder userPrompt = new StringBuilder();
        userPrompt.append("Translate this community ").append(contentType)
            .append(" (source language: ").append(languageName(sourceLanguage)).append(") into these language codes: ")
            .append(langSpec).append(".\n\n")
            .append("Source text:\n").append(trimmedSource).append("\n\n")
            .append("Return ONLY a flat JSON object mapping each language code to its translation. No markdown or extra text.");

        try {
            // 纯翻译任务关闭深度思考（thinking=disabled），速度更快且 JSON 输出更稳定
            String raw = callChatCompletion(systemPrompt, userPrompt.toString(), 0.2, 4000, 0.0, 0.0, null, true);
            if (raw == null || raw.trim().isEmpty()) {
                return Collections.emptyMap();
            }
            String jsonText = extractJsonObject(raw);
            if (jsonText == null) {
                LogUtil.logWarn(logger, "DeepSeek 批量翻译未返回合法 JSON 对象，将回退逐语种翻译");
                return Collections.emptyMap();
            }

            JsonNode root = objectMapper.readTree(jsonText);
            if (root == null || !root.isObject()) {
                return Collections.emptyMap();
            }

            Map<String, String> result = new LinkedHashMap<>();
            Iterator<Map.Entry<String, JsonNode>> fields = root.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                String code = entry.getKey() == null ? "" : entry.getKey().trim().toLowerCase(java.util.Locale.ROOT);
                if (targetLanguages.contains(code) && entry.getValue() != null && entry.getValue().isTextual()) {
                    String normalized = normalizeTranslatedContent(entry.getValue().asText());
                    if (!normalized.isEmpty()) {
                        result.put(code, normalized);
                    }
                }
            }

            LogUtil.logInfo(logger, "DeepSeek 批量翻译完成，类型: {}, 目标语种数: {}, 成功解析数: {}",
                contentType, targetLanguages.size(), result.size());
            return result;
        } catch (Exception e) {
            LogUtil.logWarn(logger, "DeepSeek 批量翻译失败，将回退逐语种翻译: {}", e.getMessage());
            return Collections.emptyMap();
        }
    }

    private String callChatCompletion(String systemPrompt,
                                      String userPrompt,
                                      double temperature,
                                      int maxTokens,
                                      double presencePenalty,
                                      double frequencyPenalty) {
        return callChatCompletion(systemPrompt, userPrompt, temperature, maxTokens, presencePenalty, frequencyPenalty, null, false);
    }

    private String callChatCompletion(String systemPrompt,
                                      String userPrompt,
                                      double temperature,
                                      int maxTokens,
                                      double presencePenalty,
                                      double frequencyPenalty,
                                      String reasoningEffort,
                                      boolean disableThinking) {
        if (apiKey == null || apiKey.trim().isEmpty()) {
            LogUtil.logWarn(logger, "DeepSeek API密钥未配置，跳过本次内容生成");
            return null;
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Authorization", "Bearer " + apiKey);

            List<Map<String, String>> messages = new ArrayList<>(2);
            Map<String, String> systemMessage = new HashMap<>(2);
            systemMessage.put("role", "system");
            systemMessage.put("content", systemPrompt);
            messages.add(systemMessage);

            Map<String, String> userMessage = new HashMap<>(2);
            userMessage.put("role", "user");
            userMessage.put("content", userPrompt);
            messages.add(userMessage);

            Map<String, Object> requestBody = new HashMap<>(10);
            requestBody.put("model", model);
            requestBody.put("messages", messages);
            requestBody.put("temperature", temperature);
            requestBody.put("max_tokens", maxTokens);
            requestBody.put("stream", false);
            if (disableThinking) {
                requestBody.put("thinking", Collections.singletonMap("type", "disabled"));
            } else if (reasoningEffort != null && !reasoningEffort.trim().isEmpty()) {
                requestBody.put("reasoning_effort", reasoningEffort.trim());
            }
            if (presencePenalty != 0.0) {
                requestBody.put("presence_penalty", presencePenalty);
            }
            if (frequencyPenalty != 0.0) {
                requestBody.put("frequency_penalty", frequencyPenalty);
            }

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);

            if (response.getStatusCode() == HttpStatus.OK && response.getBody() != null) {
                JsonNode jsonNode = objectMapper.readTree(response.getBody());
                JsonNode choices = jsonNode.get("choices");
                if (choices != null && choices.isArray() && choices.size() > 0) {
                    JsonNode firstChoice = choices.get(0);
                    String finishReason = firstChoice.path("finish_reason").asText("");
                    if ("length".equalsIgnoreCase(finishReason)) {
                        LogUtil.logWarn(logger, "DeepSeek API输出因 max_tokens 截断 (finish_reason=length)，丢弃残句避免发到社区");
                        return null;
                    }
                    JsonNode contentNode = firstChoice.path("message").path("content");
                    if (!contentNode.isMissingNode() && !contentNode.isNull()) {
                        String raw = contentNode.asText().trim();
                        if (!raw.isEmpty()) {
                            String cleaned = temperature >= 0.5 ? CommunityContentQualityGuard.sanitize(raw) : raw;
                            LogUtil.logInfo(logger, "DeepSeek API成功生成内容，长度: {}", cleaned.length());
                            return cleaned;
                        }
                    }
                }
            }

            LogUtil.logWarn(logger, "DeepSeek API响应解析失败。响应状态: {}, 响应体: {}",
                response.getStatusCode(), response.getBody());
            return null;
        } catch (Exception e) {
            LogUtil.logError(logger, "调用DeepSeek API失败", e);
            return null;
        }
    }

    /**
     * 严格模式翻译社区内容。该方法用于一次性数据同步，不允许静默降级成无关默认文案。
     */
    private String translateCommunityTextToEnglish(String sourceText, String contentType, String relatedContext) {
        return translateCommunityText(sourceText, contentType, "en", relatedContext, true);
    }

    private String translateCommunityText(String sourceText, String contentType, String targetLanguage, String relatedContext, boolean skipNonChinese) {
        if (sourceText == null) {
            return null;
        }

        String trimmedSource = sourceText.trim();
        if (trimmedSource.isEmpty() || (skipNonChinese && !containsChineseCharacters(trimmedSource))) {
            return trimmedSource;
        }

        if (apiKey == null || apiKey.isEmpty()) {
            throw new IllegalStateException("DeepSeek API密钥未配置，无法执行社区内容翻译");
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("Authorization", "Bearer " + apiKey);

            List<Map<String, String>> messages = new ArrayList<>();

            Map<String, String> systemMessage = new HashMap<>();
            systemMessage.put("role", "system");
            systemMessage.put("content",
                "You are translating user-generated community content into natural " + languageName(targetLanguage) + " for a recovery app. " +
                "The topic is quitting pornography, recovery, relapse, self-control, and mutual support. " +
                "Preserve the original meaning, emotional tone, and humility. " +
                "Use safe, non-explicit language suitable for an app store community. " +
                "Do not add facts, do not moralize, do not turn it into marketing copy, and return only the translation text.");
            messages.add(systemMessage);

            StringBuilder prompt = new StringBuilder();
            prompt.append("Translate the following ").append(contentType)
                .append(" into fluent, concise ").append(languageName(targetLanguage)).append(".\n");
            if (relatedContext != null && !relatedContext.trim().isEmpty()) {
                prompt.append("Context for tone only:\n").append(relatedContext.trim()).append("\n\n");
            }
            prompt.append("Source text:\n").append(trimmedSource).append("\n\n")
                .append("Return only the translated text.");

            Map<String, String> userMessage = new HashMap<>();
            userMessage.put("role", "user");
            userMessage.put("content", prompt.toString());
            messages.add(userMessage);

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("model", model);
            requestBody.put("messages", messages);
            requestBody.put("temperature", 0.2);
            requestBody.put("max_tokens", 900);
            requestBody.put("thinking", Collections.singletonMap("type", "disabled"));
            requestBody.put("stream", false);

            HttpEntity<Map<String, Object>> request = new HttpEntity<>(requestBody, headers);
            ResponseEntity<String> response = restTemplate.postForEntity(apiUrl, request, String.class);

            if (response.getStatusCode() != HttpStatus.OK || response.getBody() == null) {
                throw new IllegalStateException("DeepSeek翻译响应异常: " + response.getStatusCode());
            }

            JsonNode jsonNode = objectMapper.readTree(response.getBody());
            JsonNode choices = jsonNode.get("choices");
            if (choices == null || !choices.isArray() || choices.size() == 0) {
                throw new IllegalStateException("DeepSeek翻译结果为空");
            }

            JsonNode content = choices.get(0).path("message").path("content");
            String translated = normalizeTranslatedContent(content.asText());
            if (translated.isEmpty()) {
                throw new IllegalStateException("DeepSeek翻译内容为空");
            }

            LogUtil.logInfo(logger, "DeepSeek翻译成功，类型: {}, 原文长度: {}, 译文长度: {}",
                contentType, trimmedSource.length(), translated.length());
            return translated;
        } catch (Exception e) {
            LogUtil.logError(logger, "DeepSeek社区内容翻译失败", e);
            throw new RuntimeException("社区内容翻译失败: " + e.getMessage(), e);
        }
    }

    static String extractJsonObject(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return trimmed.substring(start, end + 1);
    }

    private String truncateForPrompt(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        String singleLine = text.trim().replaceAll("\\s+", " ");
        if (singleLine.length() <= maxChars) {
            return singleLine;
        }
        return singleLine.substring(0, maxChars) + "...";
    }

    private boolean containsChineseCharacters(String text) {
        for (int i = 0; i < text.length(); i++) {
            Character.UnicodeScript script = Character.UnicodeScript.of(text.charAt(i));
            if (script == Character.UnicodeScript.HAN) {
                return true;
            }
        }
        return false;
    }

    private String normalizeTranslatedContent(String content) {
        if (content == null) {
            return "";
        }

        String normalized = content.trim();
        if (normalized.startsWith("Translation:")) {
            normalized = normalized.substring("Translation:".length()).trim();
        }
        if ((normalized.startsWith("\"") && normalized.endsWith("\""))
            || (normalized.startsWith("“") && normalized.endsWith("”"))) {
            normalized = normalized.substring(1, normalized.length() - 1).trim();
        }
        return normalized;
    }

    private String languageName(String languageCode) {
        if (languageCode == null) {
            return "English";
        }
        String normalized = languageCode.trim().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
        int separatorIndex = normalized.indexOf('-');
        if (separatorIndex > 0) {
            normalized = normalized.substring(0, separatorIndex);
        }
        switch (normalized) {
            case "zh":
                return "Simplified Chinese";
            case "en":
                return "English";
            case "ja":
                return "Japanese";
            case "ko":
                return "Korean";
            case "de":
                return "German";
            case "fr":
                return "French";
            case "pt":
                return "Portuguese";
            case "es":
                return "Spanish";
            case "it":
                return "Italian";
            case "pl":
                return "Polish";
            case "id":
            case "in":
                return "Indonesian";
            case "nl":
                return "Dutch";
            case "sv":
                return "Swedish";
            default:
                return "English";
        }
    }
}
