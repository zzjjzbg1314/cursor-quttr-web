package com.example.cursorquitterweb.task;

import com.example.cursorquitterweb.communityseed.CommunitySeedOrchestratorService;
import com.example.cursorquitterweb.communityseed.CommunitySeedProperties;
import com.example.cursorquitterweb.util.LogUtil;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 社区 Kiko 导师暖评定时调度入口（假人发帖任务已永久移除）：
 * 1. 每 1 分钟执行到期滴灌任务（Kiko 暖评落库；历史遗留的假人任务自动跳过）；
 * 2. 每 2 分钟扫描发布 1~240 分钟内仍 0 评论的真实用户帖子，安排 Kiko 导师用原帖母语温暖回复。
 *
 * 引擎总开关默认关闭，仅在主节点通过环境变量 APP_COMMUNITY_SEED_ENABLED=true 启用。
 */
@Component
public class AutoPostGenerationTask {

    private static final Logger logger = LogUtil.getLogger(AutoPostGenerationTask.class);

    @Autowired
    private CommunitySeedProperties properties;

    @Autowired
    private CommunitySeedOrchestratorService orchestratorService;

    /**
     * 延迟滴灌执行器（默认每 1 分钟检查并原子认领到期任务）。
     */
    @Scheduled(initialDelay = 60000L, fixedDelayString = "${app.community-seed.drip-poll-interval-ms:60000}")
    public void processDripQueue() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            orchestratorService.executeDueDripJobs();
        } catch (Exception e) {
            LogUtil.logError(logger, "社区延迟滴灌任务执行失败", e);
        }
    }

    /**
     * 真实用户 0 评论冷帖 Kiko 暖评扫描器（默认每 2 分钟扫描一次）。
     */
    @Scheduled(initialDelay = 90000L, fixedDelayString = "${app.community-seed.warmup-scan-interval-ms:120000}")
    public void warmupRealUserColdPosts() {
        if (!properties.isEnabled() || !properties.isWarmupRealPostsEnabled()) {
            return;
        }
        try {
            orchestratorService.scanAndScheduleRealPostWarmup();
        } catch (Exception e) {
            LogUtil.logError(logger, "真实用户冷帖温暖托底扫描失败", e);
        }
    }
}
