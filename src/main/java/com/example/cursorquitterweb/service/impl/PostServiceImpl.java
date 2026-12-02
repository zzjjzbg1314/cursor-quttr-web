package com.example.cursorquitterweb.service.impl;

import com.example.cursorquitterweb.entity.Post;
import com.example.cursorquitterweb.entity.User;
import com.example.cursorquitterweb.dto.PostPageResult;
import com.example.cursorquitterweb.dto.PostWithUpvotesDto;
import com.example.cursorquitterweb.service.PostService;
import com.example.cursorquitterweb.service.PostLikeService;
import com.example.cursorquitterweb.service.CommentService;
import com.example.cursorquitterweb.service.CommunityContentTranslationService;
import com.example.cursorquitterweb.service.UserService;
import com.example.cursorquitterweb.util.CloudflareD1Util;
import com.example.cursorquitterweb.util.EntityMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * 帖子服务实现类
 * 使用 CloudflareD1Util 进行数据库操作
 */
@Service
public class PostServiceImpl implements PostService {
    
    @Autowired
    private CloudflareD1Util d1Util;
    
    @Autowired
    private PostLikeService postLikeService;
    
    @Autowired
    private CommentService commentService;

    @Autowired
    private CommunityContentTranslationService communityContentTranslationService;

    @Autowired
    private UserService userService;

    private static final String VISIBLE_POST_COUNT_CACHE_KEY = "visible_posts_count";
    private final Cache<String, Long> visiblePostCountCache =
        Caffeine.newBuilder()
            .maximumSize(2)
            .expireAfterWrite(Duration.ofSeconds(60))
            .build();
    
    @Override
    public Optional<Post> findById(UUID postId) {
        String sql = "SELECT * FROM posts WHERE post_id = ? AND is_deleted = ? LIMIT 1";
        Map<String, Object> row = d1Util.queryOne(sql, EntityMapper.uuidToString(postId), false);
        return row != null ? Optional.of(mapToPost(row)) : Optional.empty();
    }
    
    @Override
    public Optional<PostWithUpvotesDto> findByIdWithUpvotes(UUID postId) {
        Optional<Post> postOpt = findById(postId);
        if (postOpt.isPresent()) {
            PostWithUpvotesDto postWithUpvotes = convertToPostWithUpvotesDto(postOpt.get());
            return Optional.of(postWithUpvotes);
        }
        return Optional.empty();
    }
    
    @Override
    public Post createPost(UUID userId, String userNickname, String userStage, String content) {
        return createPost(userId, userNickname, userStage, null, content, null, null);
    }
    
    @Override
    public Post createPost(UUID userId, String userNickname, String userStage, String avatarUrl, String content) {
        return createPost(userId, userNickname, userStage, avatarUrl, content, null, null);
    }

    @Override
    public Post createPost(UUID userId, String userNickname, String userStage, String avatarUrl, String content,
                           String originalLanguage, String emojiCountry) {
        Post post = new Post(userId, userNickname, userStage, avatarUrl, content);
        String normalizedLanguage = communityContentTranslationService.normalizeOriginalLanguage(originalLanguage, content);
        post.setOriginalLanguage(normalizedLanguage);
        post.setEmojiCountry(resolveEmojiCountry(emojiCountry, userId, normalizedLanguage));
        setOriginalLanguageContent(post);
        Post savedPost = savePost(post);
        visiblePostCountCache.invalidateAll();
        communityContentTranslationService.translatePostAsync(savedPost.getPostId(), savedPost.getContent(), savedPost.getOriginalLanguage());
        return savedPost;
    }
    
    @Override
    public Post updatePost(UUID postId, String content) {
        Optional<Post> optionalPost = findById(postId);
        if (optionalPost.isPresent()) {
            Post post = optionalPost.get();
            post.setContent(content);
            post.setOriginalLanguage(communityContentTranslationService.normalizeOriginalLanguage(null, content));
            post.setTranslationStatus("pending");
            post.setTranslatedAt(null);
            clearTranslatedContent(post);
            setOriginalLanguageContent(post);
            post.preUpdate();
            Post savedPost = savePost(post);
            communityContentTranslationService.translatePostAsync(savedPost.getPostId(), savedPost.getContent(), savedPost.getOriginalLanguage());
            return savedPost;
        }
        throw new RuntimeException("帖子不存在或已被删除");
    }
    
    @Override
    public void deletePost(UUID postId) {
        String sql = "UPDATE posts SET is_deleted = ?, updated_at = ? WHERE post_id = ?";
        d1Util.execute(sql, true, EntityMapper.offsetDateTimeToString(OffsetDateTime.now()), EntityMapper.uuidToString(postId));
        visiblePostCountCache.invalidateAll();
    }
    
    @Override
    public List<Post> findByUserId(UUID userId) {
        String sql = "SELECT * FROM posts WHERE user_id = ? AND is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, EntityMapper.uuidToString(userId), false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public List<Post> findByUserId(UUID userId, int page, int size) {
        String sql = "SELECT * FROM posts WHERE user_id = ? AND is_deleted = ? ORDER BY created_at DESC";
        return d1Util.queryPage(sql, page + 1, size, EntityMapper.uuidToString(userId), false).stream()
            .map(this::mapToPost)
            .collect(Collectors.toList());
    }
    
    @Override
    public List<PostWithUpvotesDto> findByUserIdWithUpvotes(UUID userId, int page, int size) {
        List<Post> posts = findByUserId(userId, page, size);
        Map<UUID, Integer> likeCounts = new HashMap<>();
        Map<UUID, Long> commentCounts = new HashMap<>();
        // 分批控制 SQL 参数数量，兼容旧客户端的大分页；评论查询还需一个删除标记参数。
        final int batchSize = 90;
        for (int offset = 0; offset < posts.size(); offset += batchSize) {
            List<UUID> ids = posts.subList(offset, Math.min(offset + batchSize, posts.size()))
                    .stream().map(Post::getPostId).collect(Collectors.toList());
            likeCounts.putAll(postLikeService.getLikeCountsBatch(ids));
            commentCounts.putAll(commentService.countByPostIdsBatch(ids));
        }
        return posts.stream()
                .map(post -> convertToPostWithUpvotesDto(post, likeCounts, commentCounts))
                .collect(Collectors.toList());
    }
    
    @Override
    public List<Post> findByUserNickname(String userNickname) {
        String sql = "SELECT * FROM posts WHERE user_nickname = ? AND is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, userNickname, false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public List<Post> findByUserStage(String userStage) {
        String sql = "SELECT * FROM posts WHERE user_stage = ? AND is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, userStage, false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public List<Post> searchByContent(String content) {
        String sql = "SELECT * FROM posts WHERE LOWER(content) LIKE LOWER(?) AND is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, "%" + content + "%", false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public List<Post> getAllPosts(int page, int size) {
        String sql = "SELECT * FROM posts WHERE is_deleted = ? ORDER BY created_at DESC";
        return d1Util.queryPage(sql, page + 1, size, false).stream()
            .map(this::mapToPost)
            .collect(Collectors.toList());
    }
    
    /**
     * 获取所有帖子（分页，支持排序）
     */
    private List<Post> getAllPosts(int page, int size, String sortBy, String sortDir) {
        // 验证排序字段，防止SQL注入
        String validSortBy = validateSortField(sortBy);
        String validSortDir = sortDir.equalsIgnoreCase("asc") ? "ASC" : "DESC";
        
        String sql = String.format("SELECT * FROM posts WHERE is_deleted = ? ORDER BY %s %s", validSortBy, validSortDir);
        return d1Util.queryPage(sql, page + 1, size, false).stream()
            .map(this::mapToPost)
            .collect(Collectors.toList());
    }
    
    /**
     * 验证排序字段，防止SQL注入
     */
    private String validateSortField(String sortBy) {
        // 允许的排序字段列表
        String[] allowedFields = {"created_at", "updated_at", "user_nickname", "user_stage"};
        for (String field : allowedFields) {
            if (field.equalsIgnoreCase(sortBy)) {
                return field;
            }
        }
        // 默认返回 created_at
        return "created_at";
    }
    
    @Override
    public List<Post> getAllPosts() {
        String sql = "SELECT * FROM posts WHERE is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public List<PostWithUpvotesDto> getAllPostsWithUpvotes(int page, int size) {
        List<Post> posts = getAllPosts(page, size);
        return posts.stream()
                .map(this::convertToPostWithUpvotesDto)
                .collect(Collectors.toList());
    }
    
    @Override
    public List<PostWithUpvotesDto> getAllPostsWithUpvotes(int page, int size, String sortBy, String sortDir) {
        List<Post> posts = getAllPosts(page, size, sortBy, sortDir);
        return posts.stream()
                .map(this::convertToPostWithUpvotesDto)
                .collect(Collectors.toList());
    }
    
    @Override
    public PostPageResult getAllPostsWithUpvotesAndCount(int page, int size, String sortBy, String sortDir) {
        // 保持单次 SQL 查询，避免分页后逐条获取统计。
        String validSortBy = validateSortField(sortBy);
        String validSortDir = sortDir.equalsIgnoreCase("asc") ? "ASC" : "DESC";
        
        // 先取本页再聚合评论；60 秒内复用缓存总数，避免每次翻页重复扫全表 COUNT(*)。
        Long cachedTotal = visiblePostCountCache.getIfPresent(VISIBLE_POST_COUNT_CACHE_KEY);
        int offset = page * size;
        List<Map<String, Object>> rows;
        long totalElements = 0;

        if (cachedTotal == null) {
            String sql = String.format(
                "WITH paged_posts AS (SELECT p.post_id, p.user_id, p.user_nickname, p.user_stage, p.avatar_url, p.content, p.is_deleted, p.created_at, p.updated_at, p.original_language, p.content_zh, p.content_en, p.content_ja, p.content_ko, p.content_de, p.content_fr, p.content_pt, p.content_es, p.content_it, p.content_pl, p.content_id, p.content_nl, p.content_sv, p.translation_status, p.translated_at, p.emojiCountry, COALESCE(pl.like_count, 0) as upvotes" +
                " FROM posts p" +
                " LEFT JOIN post_likes pl ON p.post_id = pl.post_id" +
                " WHERE p.is_deleted = ?" +
                " ORDER BY p.%s %s LIMIT ? OFFSET ?) SELECT p.*, (SELECT COUNT(*) FROM posts WHERE is_deleted = ?) as total_count, COALESCE(comment_counts.comment_count, 0) as comment_count" +
                " FROM paged_posts p" +
                " LEFT JOIN (SELECT post_id, COUNT(*) as comment_count" +
                " FROM comments" +
                " WHERE is_deleted = ? AND post_id IN (SELECT post_id" +
                " FROM paged_posts) GROUP BY post_id) comment_counts ON p.post_id = comment_counts.post_id" +
                " ORDER BY p.%s %s",
                validSortBy, validSortDir, validSortBy, validSortDir
            );
            rows = d1Util.queryList(sql, false, size, offset, false, false);
        } else {
            String sql = String.format(
                "WITH paged_posts AS (SELECT p.post_id, p.user_id, p.user_nickname, p.user_stage, p.avatar_url, p.content, p.is_deleted, p.created_at, p.updated_at, p.original_language, p.content_zh, p.content_en, p.content_ja, p.content_ko, p.content_de, p.content_fr, p.content_pt, p.content_es, p.content_it, p.content_pl, p.content_id, p.content_nl, p.content_sv, p.translation_status, p.translated_at, p.emojiCountry, COALESCE(pl.like_count, 0) as upvotes" +
                " FROM posts p" +
                " LEFT JOIN post_likes pl ON p.post_id = pl.post_id" +
                " WHERE p.is_deleted = ?" +
                " ORDER BY p.%s %s LIMIT ? OFFSET ?) SELECT p.*, COALESCE(comment_counts.comment_count, 0) as comment_count" +
                " FROM paged_posts p" +
                " LEFT JOIN (SELECT post_id, COUNT(*) as comment_count" +
                " FROM comments" +
                " WHERE is_deleted = ? AND post_id IN (SELECT post_id" +
                " FROM paged_posts) GROUP BY post_id) comment_counts ON p.post_id = comment_counts.post_id" +
                " ORDER BY p.%s %s",
                validSortBy, validSortDir, validSortBy, validSortDir
            );
            rows = d1Util.queryList(sql, false, size, offset, false);
            if (!rows.isEmpty()) {
                totalElements = cachedTotal;
            }
        }
        
        List<PostWithUpvotesDto> content = new ArrayList<>();
        
        for (Map<String, Object> row : rows) {
            // 从第一行获取总数（缓存未命中时回填 60 秒短缓存）
            if (totalElements == 0 && row.get("total_count") != null) {
                totalElements = ((Number) row.get("total_count")).longValue();
                visiblePostCountCache.put(VISIBLE_POST_COUNT_CACHE_KEY, totalElements);
            }
            
            // 直接使用查询结果构建Post对象，避免额外的Map转换
            Post post = new Post();
            post.setPostId(EntityMapper.getUUID(row, "post_id"));
            post.setUserId(EntityMapper.getUUID(row, "user_id"));
            post.setUserNickname(EntityMapper.getString(row, "user_nickname"));
            post.setUserStage(EntityMapper.getString(row, "user_stage"));
            post.setAvatarUrl(EntityMapper.getString(row, "avatar_url"));
            post.setContent(EntityMapper.getString(row, "content"));
            applyTranslationFields(post, row);
            Object isDeletedObj = row.get("is_deleted");
            if (isDeletedObj instanceof Boolean) {
                post.setIsDeleted((Boolean) isDeletedObj);
            } else if (isDeletedObj instanceof Number) {
                post.setIsDeleted(((Number) isDeletedObj).intValue() != 0);
            } else {
                post.setIsDeleted(false);
            }
            post.setCreatedAt(EntityMapper.getOffsetDateTime(row, "created_at"));
            post.setUpdatedAt(EntityMapper.getOffsetDateTime(row, "updated_at"));
            
            // 获取点赞数和评论数
            Integer upvotes = row.get("upvotes") != null ? 
                ((Number) row.get("upvotes")).intValue() : 0;
            Long commentCountLong = row.get("comment_count") != null ? 
                ((Number) row.get("comment_count")).longValue() : 0L;
            Integer commentCount = commentCountLong.intValue();
            
            // 直接构建DTO，避免额外的转换
            PostWithUpvotesDto dto = new PostWithUpvotesDto(
                post.getPostId(),
                post.getUserId(),
                post.getUserNickname(),
                post.getUserStage(),
                post.getAvatarUrl(),
                post.getContent(),
                post.getIsDeleted(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                upvotes,
                commentCount
            );
            applyTranslationFields(dto, post);
            
            content.add(dto);
        }
        
        return new PostPageResult(content, totalElements);
    }
    
    @Override
    public List<PostWithUpvotesDto> getAllPostsWithUpvotes() {
        List<Post> posts = getAllPosts();
        return posts.stream()
                .map(this::convertToPostWithUpvotesDto)
                .collect(Collectors.toList());
    }
    
    @Override
    public List<Post> findByTimeRange(OffsetDateTime startTime, OffsetDateTime endTime) {
        String sql = "SELECT * FROM posts WHERE created_at >= ? AND created_at <= ? AND is_deleted = ? ORDER BY created_at DESC";
        List<Map<String, Object>> rows = d1Util.queryList(sql, 
            EntityMapper.offsetDateTimeToString(startTime), 
            EntityMapper.offsetDateTimeToString(endTime), 
            false);
        return rows.stream().map(this::mapToPost).collect(Collectors.toList());
    }
    
    @Override
    public long countByUserId(UUID userId) {
        String sql = "SELECT COUNT(*) as count FROM posts WHERE user_id = ? AND is_deleted = ?";
        return d1Util.queryLong(sql, EntityMapper.uuidToString(userId), false);
    }
    
    @Override
    public long countByTimeRange(OffsetDateTime startTime, OffsetDateTime endTime) {
        String sql = "SELECT COUNT(*) as count FROM posts WHERE created_at >= ? AND created_at <= ? AND is_deleted = ?";
        return d1Util.queryLong(sql, 
            EntityMapper.offsetDateTimeToString(startTime), 
            EntityMapper.offsetDateTimeToString(endTime), 
            false);
    }
    
    @Override
    public long count() {
        String sql = "SELECT COUNT(*) as count FROM posts WHERE is_deleted = ?";
        return d1Util.queryLong(sql, false);
    }
    
    @Override
    public boolean existsByContent(String content) {
        String sql = "SELECT COUNT(*) as count FROM posts WHERE content = ? AND is_deleted = ?";
        long count = d1Util.queryLong(sql, content, false);
        return count > 0;
    }
    
    /**
     * 保存帖子
     */
    private Post savePost(Post post) {
        if (post.getPostId() == null) {
            // 插入新记录前，再次检查内容是否重复（避免竞态条件）
            if (post.getContent() != null && existsByContent(post.getContent())) {
                throw new RuntimeException("帖子内容已存在，无法重复创建");
            }
            
            // 插入新记录
            post.setPostId(UUID.randomUUID());
            post.setCreatedAt(OffsetDateTime.now());
            post.setUpdatedAt(OffsetDateTime.now());
            post.setIsDeleted(false);
            Map<String, Object> data = postToMap(post);
            d1Util.insert("posts", data);
            return post;
        } else {
            // 更新记录
            Map<String, Object> data = postToMap(post);
            d1Util.updateById("posts", data, "post_id", EntityMapper.uuidToString(post.getPostId()));
            return post;
        }
    }
    
    /**
     * 将 Map 转换为 Post 实体
     */
    private Post mapToPost(Map<String, Object> row) {
        Post post = new Post();
        post.setPostId(EntityMapper.getUUID(row, "post_id"));
        post.setUserId(EntityMapper.getUUID(row, "user_id"));
        post.setUserNickname(EntityMapper.getString(row, "user_nickname"));
        post.setUserStage(EntityMapper.getString(row, "user_stage"));
        post.setAvatarUrl(EntityMapper.getString(row, "avatar_url"));
        post.setContent(EntityMapper.getString(row, "content"));
        applyTranslationFields(post, row);
        Object isDeletedObj = row.get("is_deleted");
        if (isDeletedObj instanceof Boolean) {
            post.setIsDeleted((Boolean) isDeletedObj);
        } else if (isDeletedObj instanceof Number) {
            post.setIsDeleted(((Number) isDeletedObj).intValue() != 0);
        } else {
            post.setIsDeleted(false);
        }
        post.setCreatedAt(EntityMapper.getOffsetDateTime(row, "created_at"));
        post.setUpdatedAt(EntityMapper.getOffsetDateTime(row, "updated_at"));
        return post;
    }
    
    /**
     * 将 Post 实体转换为 Map（用于数据库操作）
     */
    private Map<String, Object> postToMap(Post post) {
        Map<String, Object> data = new HashMap<>();
        EntityMapper.putIfNotNull(data, "post_id", post.getPostId());
        EntityMapper.putIfNotNull(data, "user_id", post.getUserId());
        EntityMapper.putIfNotNull(data, "user_nickname", post.getUserNickname());
        EntityMapper.putIfNotNull(data, "user_stage", post.getUserStage());
        EntityMapper.putIfNotNull(data, "avatar_url", post.getAvatarUrl());
        EntityMapper.putIfNotNull(data, "content", post.getContent());
        EntityMapper.putIfNotNull(data, "original_language", post.getOriginalLanguage());
        data.put("content_zh", post.getContentZh());
        data.put("content_en", post.getContentEn());
        data.put("content_ja", post.getContentJa());
        data.put("content_ko", post.getContentKo());
        data.put("content_de", post.getContentDe());
        data.put("content_fr", post.getContentFr());
        data.put("content_pt", post.getContentPt());
        data.put("content_es", post.getContentEs());
        data.put("content_it", post.getContentIt());
        data.put("content_pl", post.getContentPl());
        data.put("content_id", post.getContentId());
        data.put("content_nl", post.getContentNl());
        data.put("content_sv", post.getContentSv());
        EntityMapper.putIfNotNull(data, "translation_status", post.getTranslationStatus());
        if (post.getTranslatedAt() != null) {
            EntityMapper.putIfNotNull(data, "translated_at", post.getTranslatedAt());
        } else {
            data.put("translated_at", null);
        }
        EntityMapper.putIfNotNull(data, "emojiCountry", post.getEmojiCountry());
        EntityMapper.putIfNotNull(data, "is_deleted", post.getIsDeleted());
        EntityMapper.putIfNotNull(data, "created_at", post.getCreatedAt());
        EntityMapper.putIfNotNull(data, "updated_at", post.getUpdatedAt());
        return data;
    }
    
    /**
     * 将Post实体转换为PostWithUpvotesDto（使用单个查询，性能较低）
     */
    private PostWithUpvotesDto convertToPostWithUpvotesDto(Post post) {
        // 获取点赞数，如果查不到默认为0
        Integer upvotes = postLikeService.getLikeCount(post.getPostId());
        
        // 获取评论数，如果查不到默认为0
        long commentCountLong = commentService.countByPostId(post.getPostId());
        Integer commentCount = (int) commentCountLong;
        
        return new PostWithUpvotesDto(
                post.getPostId(),
                post.getUserId(),
                post.getUserNickname(),
                post.getUserStage(),
                post.getAvatarUrl(),
                post.getContent(),
                post.getIsDeleted(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                upvotes,
                commentCount
        ).withTranslationsFrom(post);
    }
    
    /**
     * 将Post实体转换为PostWithUpvotesDto（使用批量查询结果，性能优化）
     * @param post 帖子实体
     * @param likeCountsMap 点赞数Map（key为postId，value为点赞数）
     * @param commentCountsMap 评论数Map（key为postId，value为评论数）
     */
    private PostWithUpvotesDto convertToPostWithUpvotesDto(Post post, Map<UUID, Integer> likeCountsMap, Map<UUID, Long> commentCountsMap) {
        // 从Map中获取点赞数，如果查不到默认为0
        Integer upvotes = likeCountsMap.getOrDefault(post.getPostId(), 0);
        
        // 从Map中获取评论数，如果查不到默认为0
        Long commentCountLong = commentCountsMap.getOrDefault(post.getPostId(), 0L);
        Integer commentCount = commentCountLong.intValue();
        
        return new PostWithUpvotesDto(
                post.getPostId(),
                post.getUserId(),
                post.getUserNickname(),
                post.getUserStage(),
                post.getAvatarUrl(),
                post.getContent(),
                post.getIsDeleted(),
                post.getCreatedAt(),
                post.getUpdatedAt(),
                upvotes,
                commentCount
        ).withTranslationsFrom(post);
    }

    private void applyTranslationFields(Post post, Map<String, Object> row) {
        post.setOriginalLanguage(EntityMapper.getString(row, "original_language"));
        post.setContentZh(EntityMapper.getString(row, "content_zh"));
        post.setContentEn(EntityMapper.getString(row, "content_en"));
        post.setContentJa(EntityMapper.getString(row, "content_ja"));
        post.setContentKo(EntityMapper.getString(row, "content_ko"));
        post.setContentDe(EntityMapper.getString(row, "content_de"));
        post.setContentFr(EntityMapper.getString(row, "content_fr"));
        post.setContentPt(EntityMapper.getString(row, "content_pt"));
        post.setContentEs(EntityMapper.getString(row, "content_es"));
        post.setContentIt(EntityMapper.getString(row, "content_it"));
        post.setContentPl(EntityMapper.getString(row, "content_pl"));
        post.setContentId(EntityMapper.getString(row, "content_id"));
        post.setContentNl(EntityMapper.getString(row, "content_nl"));
        post.setContentSv(EntityMapper.getString(row, "content_sv"));
        post.setTranslationStatus(EntityMapper.getString(row, "translation_status"));
        post.setTranslatedAt(EntityMapper.getOffsetDateTime(row, "translated_at"));
        post.setEmojiCountry(EntityMapper.getString(row, "emojiCountry"));
    }

    private void applyTranslationFields(PostWithUpvotesDto dto, Post post) {
        dto.withTranslationsFrom(post);
    }

    private void setOriginalLanguageContent(Post post) {
        if (post.getOriginalLanguage() == null || post.getContent() == null) {
            return;
        }
        switch (post.getOriginalLanguage()) {
            case "zh":
                post.setContentZh(post.getContent());
                break;
            case "en":
                post.setContentEn(post.getContent());
                break;
            case "ja":
                post.setContentJa(post.getContent());
                break;
            case "ko":
                post.setContentKo(post.getContent());
                break;
            case "de":
                post.setContentDe(post.getContent());
                break;
            case "fr":
                post.setContentFr(post.getContent());
                break;
            case "pt":
                post.setContentPt(post.getContent());
                break;
            case "es":
                post.setContentEs(post.getContent());
                break;
            case "it":
                post.setContentIt(post.getContent());
                break;
            case "pl":
                post.setContentPl(post.getContent());
                break;
            case "id":
                post.setContentId(post.getContent());
                break;
            case "nl":
                post.setContentNl(post.getContent());
                break;
            case "sv":
                post.setContentSv(post.getContent());
                break;
            default:
                break;
        }
    }

    private void clearTranslatedContent(Post post) {
        post.setContentZh(null);
        post.setContentEn(null);
        post.setContentJa(null);
        post.setContentKo(null);
        post.setContentDe(null);
        post.setContentFr(null);
        post.setContentPt(null);
        post.setContentEs(null);
        post.setContentIt(null);
        post.setContentPl(null);
        post.setContentId(null);
        post.setContentNl(null);
        post.setContentSv(null);
    }

    private String resolveEmojiCountry(String requestEmojiCountry, UUID userId, String originalLanguage) {
        if (requestEmojiCountry != null && !requestEmojiCountry.trim().isEmpty()) {
            return requestEmojiCountry.trim();
        }
        if (userId != null) {
            Optional<User> userOpt = userService.findById(userId);
            if (userOpt.isPresent()) {
                String userEmojiCountry = userOpt.get().getEmojiCountry();
                if (userEmojiCountry != null && !userEmojiCountry.trim().isEmpty()) {
                    return userEmojiCountry.trim();
                }
            }
        }
        return defaultEmojiCountryByLanguage(originalLanguage);
    }

    private String defaultEmojiCountryByLanguage(String originalLanguage) {
        if (originalLanguage == null) {
            return null;
        }
        switch (originalLanguage) {
            case "zh":
                return "\uD83C\uDDE8\uD83C\uDDF3";
            case "en":
                return "\uD83C\uDDFA\uD83C\uDDF8";
            case "ja":
                return "\uD83C\uDDEF\uD83C\uDDF5";
            case "ko":
                return "\uD83C\uDDF0\uD83C\uDDF7";
            case "de":
                return "\uD83C\uDDE9\uD83C\uDDEA";
            case "fr":
                return "\uD83C\uDDEB\uD83C\uDDF7";
            case "pt":
                return "\uD83C\uDDF5\uD83C\uDDF9";
            case "es":
                return "\uD83C\uDDEA\uD83C\uDDF8";
            case "it":
                return "\uD83C\uDDEE\uD83C\uDDF9";
            case "pl":
                return "\uD83C\uDDF5\uD83C\uDDF1";
            case "id":
                return "\uD83C\uDDEE\uD83C\uDDE9";
            case "nl":
                return "\uD83C\uDDF3\uD83C\uDDF1";
            case "sv":
                return "\uD83C\uDDF8\uD83C\uDDEA";
            default:
                return null;
        }
    }
}
