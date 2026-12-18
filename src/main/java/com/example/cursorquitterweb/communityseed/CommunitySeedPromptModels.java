package com.example.cursorquitterweb.communityseed;

import java.util.Collections;
import java.util.List;

/**
 * 社区拟真内容生成的结构化上下文模型，确保每次调用 DeepSeek 都携带完整人设、天数、题材与历史防重信息。
 */
public final class CommunitySeedPromptModels {

    private CommunitySeedPromptModels() {
    }

    public static final class SeedPostRequest {
        private final String nickname;
        private final String languageCode;
        private final String countryCode;
        private final int age;
        private final int streakDays;
        private final int bestRecord;
        private final int restartCount;
        private final String archetype;
        private final String toneNotes;
        private final String topicType;
        private final String topicInstruction;
        private final String lengthInstruction;
        private final String localTimeContext;
        private final List<String> recentPostPreviews;
        private final List<String> authorOwnPreviousPosts;

        public SeedPostRequest(String nickname,
                               String languageCode,
                               String countryCode,
                               int age,
                               int streakDays,
                               int bestRecord,
                               int restartCount,
                               String archetype,
                               String toneNotes,
                               String topicType,
                               String topicInstruction,
                               String lengthInstruction,
                               String localTimeContext,
                               List<String> recentPostPreviews) {
            this(nickname, languageCode, countryCode, age, streakDays, bestRecord, restartCount,
                archetype, toneNotes, topicType, topicInstruction, lengthInstruction, localTimeContext,
                recentPostPreviews, Collections.<String>emptyList());
        }

        public SeedPostRequest(String nickname,
                               String languageCode,
                               String countryCode,
                               int age,
                               int streakDays,
                               int bestRecord,
                               int restartCount,
                               String archetype,
                               String toneNotes,
                               String topicType,
                               String topicInstruction,
                               String lengthInstruction,
                               String localTimeContext,
                               List<String> recentPostPreviews,
                               List<String> authorOwnPreviousPosts) {
            this.nickname = nickname;
            this.languageCode = languageCode;
            this.countryCode = countryCode;
            this.age = age;
            this.streakDays = streakDays;
            this.bestRecord = bestRecord;
            this.restartCount = restartCount;
            this.archetype = archetype;
            this.toneNotes = toneNotes;
            this.topicType = topicType;
            this.topicInstruction = topicInstruction;
            this.lengthInstruction = lengthInstruction;
            this.localTimeContext = localTimeContext;
            this.recentPostPreviews = recentPostPreviews == null ? Collections.emptyList() : recentPostPreviews;
            this.authorOwnPreviousPosts = authorOwnPreviousPosts == null ? Collections.emptyList() : authorOwnPreviousPosts;
        }

        public String getNickname() { return nickname; }
        public String getLanguageCode() { return languageCode; }
        public String getCountryCode() { return countryCode; }
        public int getAge() { return age; }
        public int getStreakDays() { return streakDays; }
        public int getBestRecord() { return bestRecord; }
        public int getRestartCount() { return restartCount; }
        public String getArchetype() { return archetype; }
        public String getToneNotes() { return toneNotes; }
        public String getTopicType() { return topicType; }
        public String getTopicInstruction() { return topicInstruction; }
        public String getLengthInstruction() { return lengthInstruction; }
        public String getLocalTimeContext() { return localTimeContext; }
        public List<String> getRecentPostPreviews() { return recentPostPreviews; }
        public List<String> getAuthorOwnPreviousPosts() { return authorOwnPreviousPosts; }
    }

    public static final class SeedCommentRequest {
        private final String commenterNickname;
        private final String commenterLanguage;
        private final int commenterStreakDays;
        private final String commenterArchetype;
        private final String commenterToneNotes;
        private final String targetLanguage;
        private final String postAuthorNickname;
        private final String postContent;
        private final String commentAngle;
        private final String lengthInstruction;
        private final List<String> existingComments;
        private final boolean realUserWarmup;

        public SeedCommentRequest(String commenterNickname,
                                  String commenterLanguage,
                                  int commenterStreakDays,
                                  String commenterArchetype,
                                  String commenterToneNotes,
                                  String targetLanguage,
                                  String postAuthorNickname,
                                  String postContent,
                                  String commentAngle,
                                  String lengthInstruction,
                                  List<String> existingComments,
                                  boolean realUserWarmup) {
            this.commenterNickname = commenterNickname;
            this.commenterLanguage = commenterLanguage;
            this.commenterStreakDays = commenterStreakDays;
            this.commenterArchetype = commenterArchetype;
            this.commenterToneNotes = commenterToneNotes;
            this.targetLanguage = targetLanguage;
            this.postAuthorNickname = postAuthorNickname;
            this.postContent = postContent;
            this.commentAngle = commentAngle;
            this.lengthInstruction = lengthInstruction;
            this.existingComments = existingComments == null ? Collections.emptyList() : existingComments;
            this.realUserWarmup = realUserWarmup;
        }

        public String getCommenterNickname() { return commenterNickname; }
        public String getCommenterLanguage() { return commenterLanguage; }
        public int getCommenterStreakDays() { return commenterStreakDays; }
        public String getCommenterArchetype() { return commenterArchetype; }
        public String getCommenterToneNotes() { return commenterToneNotes; }
        public String getTargetLanguage() { return targetLanguage; }
        public String getPostAuthorNickname() { return postAuthorNickname; }
        public String getPostContent() { return postContent; }
        public String getCommentAngle() { return commentAngle; }
        public String getLengthInstruction() { return lengthInstruction; }
        public List<String> getExistingComments() { return existingComments; }
        public boolean isRealUserWarmup() { return realUserWarmup; }
    }

    public static final class SeedReplyRequest {
        private final String replierNickname;
        private final int replierStreakDays;
        private final String replierToneNotes;
        private final String targetLanguage;
        private final boolean authorReplying;
        private final String postContent;
        private final String parentCommentAuthor;
        private final String parentCommentContent;
        private final List<String> existingReplies;

        public SeedReplyRequest(String replierNickname,
                                int replierStreakDays,
                                String replierToneNotes,
                                String targetLanguage,
                                boolean authorReplying,
                                String postContent,
                                String parentCommentAuthor,
                                String parentCommentContent,
                                List<String> existingReplies) {
            this.replierNickname = replierNickname;
            this.replierStreakDays = replierStreakDays;
            this.replierToneNotes = replierToneNotes;
            this.targetLanguage = targetLanguage;
            this.authorReplying = authorReplying;
            this.postContent = postContent;
            this.parentCommentAuthor = parentCommentAuthor;
            this.parentCommentContent = parentCommentContent;
            this.existingReplies = existingReplies == null ? Collections.emptyList() : existingReplies;
        }

        public String getReplierNickname() { return replierNickname; }
        public int getReplierStreakDays() { return replierStreakDays; }
        public String getReplierToneNotes() { return replierToneNotes; }
        public String getTargetLanguage() { return targetLanguage; }
        public boolean isAuthorReplying() { return authorReplying; }
        public String getPostContent() { return postContent; }
        public String getParentCommentAuthor() { return parentCommentAuthor; }
        public String getParentCommentContent() { return parentCommentContent; }
        public List<String> getExistingReplies() { return existingReplies; }
    }

    /**
     * Kiko 官方戒色导师针对真实用户帖子的暖评请求上下文。
     */
    public static final class KikoMentorCommentRequest {
        private final String targetLanguage;
        private final String postAuthorNickname;
        private final String postAuthorStage;
        private final String postContent;
        private final String mentorAngle;
        private final String lengthInstruction;
        private final List<String> existingPostComments;
        private final List<String> kikoRecentComments;

        public KikoMentorCommentRequest(String targetLanguage,
                                        String postAuthorNickname,
                                        String postAuthorStage,
                                        String postContent,
                                        String mentorAngle,
                                        String lengthInstruction,
                                        List<String> existingPostComments,
                                        List<String> kikoRecentComments) {
            this.targetLanguage = targetLanguage;
            this.postAuthorNickname = postAuthorNickname;
            this.postAuthorStage = postAuthorStage;
            this.postContent = postContent;
            this.mentorAngle = mentorAngle;
            this.lengthInstruction = lengthInstruction;
            this.existingPostComments = existingPostComments == null ? Collections.<String>emptyList() : existingPostComments;
            this.kikoRecentComments = kikoRecentComments == null ? Collections.<String>emptyList() : kikoRecentComments;
        }

        public String getTargetLanguage() { return targetLanguage; }
        public String getPostAuthorNickname() { return postAuthorNickname; }
        public String getPostAuthorStage() { return postAuthorStage; }
        public String getPostContent() { return postContent; }
        public String getMentorAngle() { return mentorAngle; }
        public String getLengthInstruction() { return lengthInstruction; }
        public List<String> getExistingPostComments() { return existingPostComments; }
        public List<String> getKikoRecentComments() { return kikoRecentComments; }
    }
}
