package com.dsfish.bilitv.player;

/**
 * 直播重连策略：最多重新拉流 3 次；每次重试前指数退避 800ms → 1.6s → 3.2s → 6.4s（封顶 8s）。
 * 纯状态逻辑，不依赖 Android，方便单测。
 */
final class LiveRetryPolicy {

    static final int MAX_RELOADS = 3;
    private static final long BACKOFF_BASE_MS = 800L;
    private static final long BACKOFF_MAX_MS = 8_000L;

    private int reloadCount = 0;
    private int failCount = 0;

    boolean canReload() {
        return reloadCount < MAX_RELOADS;
    }

    int reloadCount() {
        return reloadCount;
    }

    /** 记录一次重试尝试，并返回这次要等待的退避时间。 */
    long nextDelayMs() {
        failCount++;
        int shift = Math.min(Math.max(failCount - 1, 0), 4);
        return Math.min(BACKOFF_MAX_MS, BACKOFF_BASE_MS * (1L << shift));
    }

    void onReload() {
        reloadCount++;
    }

    /** 一次连续失败恢复稳定后全部归零。 */
    void reset() {
        reloadCount = 0;
        failCount = 0;
    }

    /** 用户主动换台 / 回前台 / 新视频：只清退避计数，保留重连上限。 */
    void resetFailures() {
        failCount = 0;
    }
}