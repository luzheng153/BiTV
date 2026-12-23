package com.dsfish.bilitv.player;

import com.google.android.exoplayer2.Player;

/**
 * 播放过程监控：长视频临近片尾强制刷新下一集预取 + 直播卡死看门狗。
 * 从 PlayerActivity 拆出，Activity 的逐帧 tick 只负责转交当前进度。
 */
final class PlayerPlaybackMonitor {

    interface Host {
        boolean isPrepared();

        boolean isForeground();

        boolean isDestroyed();

        boolean isLive();

        com.google.android.exoplayer2.ExoPlayer getPlayer();

        long getTotalDurationMs();

        void onNearEndPrefetch();

        void onLiveStall();

        void onVodStall();
    }

    private static final long NEAR_END_WINDOW_MS = 60_000L;
    private static final long LIVE_WATCHDOG_MS = 8_000L;
    /** 点播已起播后处于 BUFFERING 且播放位置连续 15 秒不动 = 缓冲卡死 */
    private static final long VOD_WATCHDOG_MS = 15_000L;

    private final Host host;

    /** 临近片尾已强制刷新过一次预取（回到 60 秒以外会复位） */
    private boolean nearEndPrefetched = false;
    // 直播看门狗：播放位置连续 8 秒不动就按断流重连
    private long lastLiveWatchAt = 0;
    private long lastLivePos = -1;
    private long lastLiveProgressAt = 0;
    // 点播缓冲看门狗：BUFFERING 状态持续且位置不动超过阈值就换源重试
    private long lastVodWatchAt = 0;
    private long lastVodPos = -1;
    private long lastVodProgressAt = 0;

    PlayerPlaybackMonitor(Host host) {
        this.host = host;
    }

    /** 新的一条流开始加载：两个监控状态都从头计。 */
    void resetForNewLoad() {
        nearEndPrefetched = false;
        resetLiveWatchdog();
        resetVodWatchdog();
    }

    void resetLiveWatchdog() {
        lastLiveWatchAt = 0;
        lastLivePos = -1;
        lastLiveProgressAt = 0;
    }

    void resetVodWatchdog() {
        lastVodWatchAt = 0;
        lastVodPos = -1;
        lastVodProgressAt = 0;
    }

    /**
     * 逐帧调用，但内部按 1 秒 / 阈值节流。
     * 点播：剩余 60 秒以内触发一次强制预取；直播：位置 8 秒不动触发卡死重连。
     */
    void tick(long actualPos) {
        if (host.isDestroyed() || !host.isForeground() || !host.isPrepared()) return;
        if (host.isLive()) {
            checkLiveWatchdog();
        } else {
            checkNearEndPrefetch(actualPos);
            checkVodWatchdog();
        }
    }

    private void checkNearEndPrefetch(long pos) {
        com.google.android.exoplayer2.ExoPlayer player = host.getPlayer();
        if (player == null) return;
        long dur = host.getTotalDurationMs();
        if (dur <= 0) dur = player.getDuration();
        if (dur <= 0) return;
        long remaining = dur - pos;
        if (remaining > NEAR_END_WINDOW_MS) {
            nearEndPrefetched = false;
            return;
        }
        if (nearEndPrefetched) return;
        nearEndPrefetched = true;
        com.dsfish.bilitv.AppLog.i("BiliTV", "near end remaining=" + remaining + "ms, refresh prefetch");
        host.onNearEndPrefetch();
    }

    private void checkLiveWatchdog() {
        com.google.android.exoplayer2.ExoPlayer player = host.getPlayer();
        if (player == null) return;
        if (!player.getPlayWhenReady()) {
            resetLiveWatchdog();
            return;
        }
        int state = player.getPlaybackState();
        if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastLiveWatchAt < 1000) return;
        lastLiveWatchAt = now;
        long pos = player.getCurrentPosition();
        if (pos != lastLivePos) {
            lastLivePos = pos;
            lastLiveProgressAt = now;
            return;
        }
        if (lastLiveProgressAt == 0) {
            lastLiveProgressAt = now;
            return;
        }
        if (now - lastLiveProgressAt >= LIVE_WATCHDOG_MS) {
            lastLiveProgressAt = now;
            lastLivePos = -1;
            com.dsfish.bilitv.AppLog.w("BiliTV", "live watchdog: position stuck " + LIVE_WATCHDOG_MS + "ms");
            host.onLiveStall();
        }
    }

    /**
     * 点播缓冲看门狗：只在已起播后、正在播放且处于 BUFFERING 时计时；
     * 暂停 / 回归 READY / 正常播放都会复位，避免误触发。卡死 15 秒交给引擎换源重试。
     */
    private void checkVodWatchdog() {
        com.google.android.exoplayer2.ExoPlayer player = host.getPlayer();
        if (player == null) return;
        if (!player.getPlayWhenReady()
                || player.getPlaybackState() != Player.STATE_BUFFERING) {
            resetVodWatchdog();
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastVodWatchAt < 1000) return;
        lastVodWatchAt = now;
        long pos = player.getCurrentPosition();
        if (pos != lastVodPos) {
            lastVodPos = pos;
            lastVodProgressAt = now;
            return;
        }
        if (lastVodProgressAt == 0) {
            lastVodProgressAt = now;
            return;
        }
        if (now - lastVodProgressAt >= VOD_WATCHDOG_MS) {
            lastVodProgressAt = now;
            lastVodPos = -1;
            com.dsfish.bilitv.AppLog.w("BiliTV", "vod watchdog: buffering stuck "
                    + VOD_WATCHDOG_MS + "ms pos=" + pos);
            host.onVodStall();
        }
    }
}
