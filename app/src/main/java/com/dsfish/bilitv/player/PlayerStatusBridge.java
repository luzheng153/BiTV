package com.dsfish.bilitv.player;

/**
 * 播放状态桥：把会话状态提供给弹幕控制器与观看历史上报器。
 * 两者只读状态，不参与播放器控制。
 */
final class PlayerStatusBridge implements PlayerDanmakuController.Host,
        PlayerHistoryReporter.Host {

    private final PlayerActivity activity;
    private final PlayerSession session;

    PlayerStatusBridge(PlayerActivity activity, PlayerSession session) {
        this.activity = activity;
        this.session = session;
    }

    // ================= PlayerDanmakuController.Host =================

    @Override
    public boolean isLive() {
        return session.isLive();
    }

    @Override
    public long getRoomId() {
        return session.roomId;
    }

    @Override
    public boolean isForeground() {
        return session.foreground;
    }

    @Override
    public boolean isDestroyed() {
        return session.destroyed;
    }

    @Override
    public boolean isFinishing() {
        return activity.isFinishing();
    }

    @Override
    public void onFrame(long frameTimeNanos) {
        activity.tick(frameTimeNanos);
    }

    // ================= PlayerHistoryReporter.Host =================

    @Override
    public long getAid() {
        return session.historyAid;
    }

    @Override
    public long getCid() {
        return session.cid;
    }

    @Override
    public long getEpId() {
        return session.epId;
    }

    @Override
    public long getCurrentPositionMs() {
        if (session.player == null || !session.prepared) return -1;
        return session.player.getCurrentPosition();
    }
}