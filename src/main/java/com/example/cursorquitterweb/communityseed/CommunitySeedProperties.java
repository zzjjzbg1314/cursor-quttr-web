package com.example.cursorquitterweb.communityseed;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.UUID;

/**
 * 拟真社区种子运营引擎配置项。
 * 默认关闭（enabled=false），多节点部署时仅在主节点通过环境变量 APP_COMMUNITY_SEED_ENABLED=true 开启。
 */
@Component
@ConfigurationProperties(prefix = "app.community-seed")
public class CommunitySeedProperties {

    private boolean enabled = false;
    private int minDailyPosts = 1;
    private int maxDailyPosts = 2;
    private boolean adaptiveBackfillEnabled = true;
    private int adaptiveWindowHours = 24;
    private int adaptiveZeroRealCap = 2;
    private int adaptiveLowRealCap = 1;
    private int adaptiveMuteRealThreshold = 3;
    private double englishRatio = 0.60;
    private boolean warmupRealPostsEnabled = true;
    private int warmupMinAgeMinutes = 20;
    private int warmupMaxAgeMinutes = 240;
    private int warmupMaxPerScan = 3;
    private int dripBatchSize = 8;
    private int staleLockMinutes = 15;
    private int personaPostCooldownHours = 96;
    private int personaCommentCooldownHours = 6;
    private String nodeId = resolveDefaultNodeId();

    private static String resolveDefaultNodeId() {
        try {
            String host = InetAddress.getLocalHost().getHostName();
            if (host != null && !host.trim().isEmpty()) {
                return host.trim() + "-" + UUID.randomUUID().toString().substring(0, 8);
            }
        } catch (Exception ignored) {
        }
        return "node-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public int getMinDailyPosts() { return minDailyPosts; }
    public void setMinDailyPosts(int minDailyPosts) { this.minDailyPosts = Math.max(0, minDailyPosts); }

    public int getMaxDailyPosts() { return maxDailyPosts; }
    public void setMaxDailyPosts(int maxDailyPosts) { this.maxDailyPosts = Math.max(this.minDailyPosts, maxDailyPosts); }

    public boolean isAdaptiveBackfillEnabled() { return adaptiveBackfillEnabled; }
    public void setAdaptiveBackfillEnabled(boolean adaptiveBackfillEnabled) { this.adaptiveBackfillEnabled = adaptiveBackfillEnabled; }

    public int getAdaptiveWindowHours() { return adaptiveWindowHours; }
    public void setAdaptiveWindowHours(int adaptiveWindowHours) { this.adaptiveWindowHours = Math.max(1, adaptiveWindowHours); }

    public int getAdaptiveZeroRealCap() { return adaptiveZeroRealCap; }
    public void setAdaptiveZeroRealCap(int adaptiveZeroRealCap) { this.adaptiveZeroRealCap = Math.max(0, adaptiveZeroRealCap); }

    public int getAdaptiveLowRealCap() { return adaptiveLowRealCap; }
    public void setAdaptiveLowRealCap(int adaptiveLowRealCap) { this.adaptiveLowRealCap = Math.max(0, adaptiveLowRealCap); }

    public int getAdaptiveMuteRealThreshold() { return adaptiveMuteRealThreshold; }
    public void setAdaptiveMuteRealThreshold(int adaptiveMuteRealThreshold) { this.adaptiveMuteRealThreshold = Math.max(1, adaptiveMuteRealThreshold); }

    public double getEnglishRatio() { return englishRatio; }
    public void setEnglishRatio(double englishRatio) { this.englishRatio = Math.max(0.0, Math.min(1.0, englishRatio)); }

    public boolean isWarmupRealPostsEnabled() { return warmupRealPostsEnabled; }
    public void setWarmupRealPostsEnabled(boolean warmupRealPostsEnabled) { this.warmupRealPostsEnabled = warmupRealPostsEnabled; }

    public int getWarmupMinAgeMinutes() { return warmupMinAgeMinutes; }
    public void setWarmupMinAgeMinutes(int warmupMinAgeMinutes) { this.warmupMinAgeMinutes = Math.max(5, warmupMinAgeMinutes); }

    public int getWarmupMaxAgeMinutes() { return warmupMaxAgeMinutes; }
    public void setWarmupMaxAgeMinutes(int warmupMaxAgeMinutes) { this.warmupMaxAgeMinutes = Math.max(this.warmupMinAgeMinutes + 10, warmupMaxAgeMinutes); }

    public int getWarmupMaxPerScan() { return warmupMaxPerScan; }
    public void setWarmupMaxPerScan(int warmupMaxPerScan) { this.warmupMaxPerScan = Math.max(1, warmupMaxPerScan); }

    public int getDripBatchSize() { return dripBatchSize; }
    public void setDripBatchSize(int dripBatchSize) { this.dripBatchSize = Math.max(1, dripBatchSize); }

    public int getStaleLockMinutes() { return staleLockMinutes; }
    public void setStaleLockMinutes(int staleLockMinutes) { this.staleLockMinutes = Math.max(3, staleLockMinutes); }

    public int getPersonaPostCooldownHours() { return personaPostCooldownHours; }
    public void setPersonaPostCooldownHours(int personaPostCooldownHours) { this.personaPostCooldownHours = Math.max(1, personaPostCooldownHours); }

    public int getPersonaCommentCooldownHours() { return personaCommentCooldownHours; }
    public void setPersonaCommentCooldownHours(int personaCommentCooldownHours) { this.personaCommentCooldownHours = Math.max(0, personaCommentCooldownHours); }

    public String getNodeId() { return nodeId; }
    public void setNodeId(String nodeId) {
        if (nodeId != null && !nodeId.trim().isEmpty()) {
            this.nodeId = nodeId.trim();
        }
    }
}
