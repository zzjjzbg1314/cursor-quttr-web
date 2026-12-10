package com.example.cursorquitterweb.task;

import com.example.cursorquitterweb.communityseed.CommunitySeedOrchestratorService;
import com.example.cursorquitterweb.communityseed.CommunitySeedProperties;
import com.example.cursorquitterweb.util.LogUtil;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 拟真社区运营定时调度入口（已重构替代旧版 12:30 固定 40 秒灌水脚本）：
 * 1. 每 30 分钟检查当日编排（通过 D1 主键锁保证全球多节点每天仅编排 1 次，默认预排 2 个错峰候选槽位，实际到期时按滚动 24h 真人发帖数自适应补位：0 篇补 <=2、1~2 篇补 <=1、>=3 篇静默不发）；
 * 2. 每 3 分钟执行到期滴灌任务（帖子、延迟评论、楼主回复、分批点赞与真人冷帖暖评）；
 * 3. 每 15 分钟扫描发布 20~240 分钟仍 0 评论的真实用户帖子，安排 1 条紧扣正文的暖评托底。
 *
 * 默认关闭，仅在主节点通过环境变量 APP_COMMUNITY_SEED_ENABLED=true 启用。
 */
@Component
public class AutoPostGenerationTask {

    private static final Logger logger = LogUtil.getLogger(AutoPostGenerationTask.class);

    @Autowired
    private CommunitySeedProperties properties;

    @Autowired
    private CommunitySeedOrchestratorService orchestratorService;

    /**
     * 每日发帖编排检查（每 30 分钟检查一次，靠 D1 日期幂等锁确保每天仅编排 1 次，服务重启不漏排）。
     */
    @Scheduled(initialDelay = 45000L, fixedDelayString = "${app.community-seed.plan-check-interval-ms:1800000}")
    public void generateDailyPosts() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            orchestratorService.planDailyPostsIfNeeded();
        } catch (Exception e) {
            LogUtil.logError(logger, "社区每日发帖编排执行失败", e);
        }
    }

    /**
     * 延迟滴灌执行器（每 3 分钟检查并原子认领到期任务）。
     */
    @Scheduled(initialDelay = 60000L, fixedDelayString = "${app.community-seed.drip-poll-interval-ms:180000}")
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
     * 真实用户 0 评论冷帖温暖托底扫描器（每 15 分钟扫描一次）。
     */
    @Scheduled(initialDelay = 90000L, fixedDelayString = "${app.community-seed.warmup-scan-interval-ms:900000}")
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
