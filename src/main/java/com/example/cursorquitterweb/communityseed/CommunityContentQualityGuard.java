package com.example.cursorquitterweb.communityseed;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * 社区拟真内容质量校验器：
 * 1. 清洗引号、标签与 Markdown 残留；
 * 2. 拦截常见 AI 鸡汤套话与元话术；
 * 3. 拦截与已有帖子/同帖评论雷同的开头句式，彻底杜绝复读机。
 */
public final class CommunityContentQualityGuard {

    private static final List<String> AI_META_PHRASES = Collections.unmodifiableList(Arrays.asList(
        "as an ai",
        "as a language model",
        "here is a ",
        "here's a ",
        "here’s a ",
        "sure, here",
        "certainly!",
        "of course!",
        "translation:",
        "note:"
    ));

    private static final List<String> BANNED_CLICHES = Collections.unmodifiableList(Arrays.asList(
        "proud of you for speaking",
        "that's a huge step",
        "that’s a huge step",
        "that is a huge step",
        "really brave step",
        "today marks another day",
        "every moment of resistance",
        "we're all in this together",
        "we’re all in this together",
        "stay strong, everyone",
        "your strength inspires",
        "i completely agree. keep up",
        "testament to your",
        "beacon of hope",
        "embark on this journey",
        "journey towards self-improvement",
        "remember you're not alone in this journey",
        "remember you’re not alone in this journey",
        "you've got this! keep pushing",
        "you’ve got this! keep pushing",
        "every day is a victory",
        "thank you for sharing your journey",
        "truly inspiring",
        "incredible resilience",
        "keep shining",
        // 拦截高频复读的“手机放厨房充电”类模板建议与中式 AI 鸡汤套话
        "charging my phone in the kitchen",
        "charge my phone in the kitchen",
        "charging your phone in the kitchen",
        "charge your phone in the kitchen",
        "phone in the kitchen overnight",
        "leave your phone in the kitchen",
        "put your phone in the kitchen",
        "这本身就是一种成长",
        "你已经迈出了勇敢的一步",
        "这段旅程",
        "为你感到骄傲"
    ));

    // Kiko 导师专用拦截：禁止假装自己也在戒色计数，也禁止生硬自我介绍
    private static final List<String> KIKO_FORBIDDEN_PHRASES = Collections.unmodifiableList(Arrays.asList(
        "i'm on day ",
        "i’m on day ",
        "i am on day ",
        "my own streak",
        "when i relapsed",
        "i broke my streak",
        "hi, i'm kiko",
        "hi, i’m kiko",
        "hello, i'm kiko",
        "hello, i’m kiko",
        "i'm kiko",
        "i’m kiko",
        "i am kiko",
        "as kiko",
        "as your ai mentor",
        "as your mentor",
        "你好，我是kiko",
        "你好,我是kiko",
        "嗨，我是kiko",
        "我是kiko",
        "我也在第"
    ));

    private CommunityContentQualityGuard() {
    }

    public static final class ValidationResult {
        private final boolean valid;
        private final String cleanedContent;
        private final String rejectReason;

        private ValidationResult(boolean valid, String cleanedContent, String rejectReason) {
            this.valid = valid;
            this.cleanedContent = cleanedContent;
            this.rejectReason = rejectReason;
        }

        public static ValidationResult ok(String cleanedContent) {
            return new ValidationResult(true, cleanedContent, null);
        }

        public static ValidationResult reject(String reason) {
            return new ValidationResult(false, "", reason);
        }

        public boolean isValid() {
            return valid;
        }

        public String getCleanedContent() {
            return cleanedContent;
        }

        public String getRejectReason() {
            return rejectReason;
        }
    }

    public static String sanitize(String raw) {
        if (raw == null) {
            return "";
        }
        String text = raw.trim();
        // 剥离模型偶发的代码块或标签前缀
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            if (firstNewline > 0) {
                text = text.substring(firstNewline + 1);
            }
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3);
            }
            text = text.trim();
        }
        String[] prefixes = {"Post:", "Comment:", "Reply:", "Title:", "Message:"};
        for (String prefix : prefixes) {
            if (text.length() > prefix.length()
                && text.substring(0, prefix.length()).equalsIgnoreCase(prefix)) {
                text = text.substring(prefix.length()).trim();
            }
        }
        // 剥离整段外层引号
        while ((text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2)
            || (text.startsWith("“") && text.endsWith("”") && text.length() >= 2)
            || (text.startsWith("'") && text.endsWith("'") && text.length() >= 2)) {
            text = text.substring(1, text.length() - 1).trim();
        }
        // 清理 Markdown 加粗与标题符
        text = text.replace("**", "").replace("__", "");
        text = text.replaceAll("(?m)^#{1,4}\\s+", "");
        text = text.replaceAll("\\n{3,}", "\n\n").trim();
        return text;
    }

    public static ValidationResult validate(String raw,
                                            List<String> existingContents,
                                            int minChars,
                                            int maxChars,
                                            boolean strictExclamationLimit) {
        String cleaned = sanitize(raw);
        if (cleaned.isEmpty()) {
            return ValidationResult.reject("empty_content");
        }
        if (cleaned.length() < minChars) {
            return ValidationResult.reject("too_short:" + cleaned.length());
        }
        if (cleaned.length() > maxChars) {
            return ValidationResult.reject("too_long:" + cleaned.length());
        }

        String lower = cleaned.toLowerCase(Locale.ROOT);
        for (String meta : AI_META_PHRASES) {
            if (lower.startsWith(meta) || lower.contains("\n" + meta) || lower.contains("as an ai")) {
                return ValidationResult.reject("ai_meta_phrase:" + meta);
            }
        }
        for (String cliche : BANNED_CLICHES) {
            if (lower.contains(cliche)) {
                return ValidationResult.reject("banned_cliche:" + cliche);
            }
        }
        if (strictExclamationLimit && countChar(cleaned, '!') >= 3) {
            return ValidationResult.reject("excessive_exclamations");
        }

        if (existingContents != null && !existingContents.isEmpty()) {
            String normalizedCandidate = normalizeForCompare(cleaned);
            String candidateLead = extractOpeningSignature(cleaned);
            for (String existing : existingContents) {
                if (existing == null || existing.trim().isEmpty()) {
                    continue;
                }
                String normalizedExisting = normalizeForCompare(existing);
                if (normalizedCandidate.equals(normalizedExisting)) {
                    return ValidationResult.reject("exact_duplicate");
                }
                String existingLead = extractOpeningSignature(existing);
                if (!candidateLead.isEmpty() && candidateLead.equals(existingLead)) {
                    return ValidationResult.reject("duplicate_opening:" + candidateLead);
                }
            }
        }

        return ValidationResult.ok(cleaned);
    }

    /**
     * Kiko 官方导师评论专用质量闸门：
     * 除复用通用套话/防重校验外，额外拦截 AI 破折号（—）、列表说教、生硬自我介绍及假装自己也在打卡的穿帮话术。
     */
    public static ValidationResult validateKikoMentorComment(String raw,
                                                             List<String> existingContents,
                                                             int minChars,
                                                             int maxChars) {
        ValidationResult base = validate(raw, existingContents, minChars, maxChars, true);
        if (!base.isValid()) {
            return base;
        }
        String cleaned = base.getCleanedContent();
        if (cleaned.indexOf('?') >= 0 || cleaned.indexOf('？') >= 0) {
            return ValidationResult.reject("kiko_contains_question");
        }
        if (cleaned.contains("—") || cleaned.contains(" -- ")) {
            return ValidationResult.reject("kiko_em_dash_style");
        }
        if (cleaned.contains("\n- ") || cleaned.contains("\n* ") || cleaned.contains("\n1. ")) {
            return ValidationResult.reject("kiko_list_lecturing");
        }
        String lower = cleaned.toLowerCase(Locale.ROOT);
        for (String forbidden : KIKO_FORBIDDEN_PHRASES) {
            if (lower.contains(forbidden)) {
                return ValidationResult.reject("kiko_forbidden_phrase:" + forbidden);
            }
        }
        return ValidationResult.ok(cleaned);
    }

    static String extractOpeningSignature(String text) {
        String normalized = normalizeForCompare(text);
        if (normalized.isEmpty()) {
            return "";
        }
        String[] words = normalized.split("\\s+");
        if (words.length >= 4) {
            return words[0] + " " + words[1] + " " + words[2] + " " + words[3];
        }
        // 对中日韩等无空格语种按前 12 个字符检测开头撞车
        int len = Math.min(12, normalized.length());
        return len >= 6 ? normalized.substring(0, len) : normalized;
    }

    private static String normalizeForCompare(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.toLowerCase(Locale.ROOT)
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"');
        // 保留字母、数字、常见非拉丁文字和空白
        String stripped = lower.replaceAll("[^\\p{L}\\p{N}'\\s]", " ");
        return stripped.replaceAll("\\s+", " ").trim();
    }

    private static int countChar(String s, char target) {
        int count = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == target) {
                count++;
            }
        }
        return count;
    }
}
