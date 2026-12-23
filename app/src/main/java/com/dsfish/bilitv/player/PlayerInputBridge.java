package com.dsfish.bilitv.player;

import android.text.TextUtils;
import android.view.View;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Anim;
import com.dsfish.bilitv.util.Async;

/**
 * 播放页输入桥：遥控器按键、触摸手势、长按快进快退三套输入的 Host 实现与动作落地。
 *
 * 保持原有行为：所有按键 / 触摸副作用统一收敛在这里，
 * 不负责手势识别（PlayerTouchController）和按键分发（PlayerKeyDispatcher）。
 */
final class PlayerInputBridge implements PlayerKeyDispatcher.Host,
        PlayerTouchController.Host, PlayerKeySeekController.Host {

    private final PlayerActivity activity;
    private final PlayerSession session;
    private final View playerView;
    private final PlayerOverlayController overlay;
    private final PlayerHistoryReporter historyReporter;
    private final PlaylistController playlist;

    private Async.Job upInfoJob;

    PlayerInputBridge(PlayerActivity activity, PlayerSession session, View playerView,
                      PlayerOverlayController overlay, PlayerHistoryReporter historyReporter,
                      PlaylistController playlist) {
        this.activity = activity;
        this.session = session;
        this.playerView = playerView;
        this.overlay = overlay;
        this.historyReporter = historyReporter;
        this.playlist = playlist;
    }

    void destroy() {
        if (upInfoJob != null) {
            upInfoJob.cancel();
            upInfoJob = null;
        }
    }

    // ================= PlayerKeyDispatcher.Host =================

    @Override
    public boolean isPrepared() {
        return session.prepared;
    }

    @Override
    public boolean isLive() {
        return session.isLive();
    }

    @Override
    public boolean isPgc() {
        return session.isPgc();
    }

    @Override
    public View getCurrentFocusView() {
        return activity.getCurrentFocus();
    }

    @Override
    public void togglePlayback() {
        togglePlayByTouch();
    }

    @Override
    public void openUpSpace() {
        openSpace();
    }

    @Override
    public void showSettingsDialog() {
        activity.showSettingsDialog();
    }

    @Override
    public void finishWithAnim() {
        activity.finish();
        Anim.close(activity, Anim.NONE);
    }

    // ================= PlayerTouchController.Host =================

    @Override
    public boolean hasPlayer() {
        return session.player != null;
    }

    @Override
    public long getPlayerDurationMs() {
        return session.player == null ? 0 : session.player.getDuration();
    }

    @Override
    public long getTotalDurationMs() {
        return session.totalDurationMs;
    }

    @Override
    public long getCurrentPositionMs() {
        return session.player == null ? 0 : session.player.getCurrentPosition();
    }

    @Override
    public void seekTo(long ms) {
        if (session.player != null) session.player.seekTo(ms);
    }

    @Override
    public void togglePlayByTouch() {
        togglePlayCore();
    }

    @Override
    public void seekByTouch(long deltaMs) {
        seekTouch(deltaMs);
    }

    @Override
    public void updateTouchSeekUi(long seekMs, long dur, float ratio) {
        overlay.updateTouchSeekUi(seekMs, dur, ratio);
    }

    @Override
    public void commitTouchSeek(long seekMs) {
        if (session.player != null) session.player.seekTo(seekMs);
        // 松手后 3 秒内继续显示「已播放 / 总时长」，和遥控器拖动后的表现一致
        overlay.seekFeedback();
        overlay.showHud("跳转到 " + PlayerTimeFormat.fmtMinSec(seekMs / 1000));
    }

    @Override
    public void openPlaylistByTouch() {
        openPlaylist();
    }

    @Override
    public int getContentWidth() {
        return playerView == null ? 0 : playerView.getWidth();
    }

    @Override
    public int getContentHeight() {
        if (playerView != null && playerView.getHeight() > 0) return playerView.getHeight();
        return activity.getResources().getDisplayMetrics().heightPixels;
    }

    // ================= PlayerKeySeekController.Host =================

    @Override
    public void showHud(String text) {
        overlay.showHud(text);
    }

    @Override
    public void onSeekFeedback() {
        overlay.seekFeedback();
    }

    // ================= 动作 =================

    /** 单击：暂停 / 继续，和确定键同一套副作用（暂停上报历史、继续重启心跳） */
    private void togglePlayCore() {
        if (!session.prepared || session.player == null) return;
        if (session.player.getPlayWhenReady()) {
            session.player.setPlayWhenReady(false);
            historyReporter.reportProgress();
            historyReporter.stop();
            overlay.hideHudNow();
        } else {
            session.player.setPlayWhenReady(true);
            overlay.clearSeekFeedback();
            historyReporter.start();
            overlay.showHud("播放中");
        }
    }

    private void seekTouch(long deltaMs) {
        if (!session.prepared || session.player == null || session.isLive()) return;
        long pos = session.player.getCurrentPosition() + deltaMs;
        long dur = session.player.getDuration();
        if (pos < 0) pos = 0;
        if (dur > 0 && pos > dur) pos = dur;
        session.player.seekTo(pos);
        overlay.seekFeedback();
        overlay.showHud(deltaMs > 0 ? "快进 15 秒" : "快退 15 秒");
    }

    /** 长按：播放列表（和按下键完全一样；直播 / 番剧按各自规则提示） */
    private void openPlaylist() {
        if (session.isLive()) {
            overlay.showHud("直播没有播放列表");
            return;
        }
        if (!session.prepared) return;
        playlist.show("播放列表");
    }

    /** 打开 UP 主空间；mid 未知时先查 */
    private void openSpace() {
        if (session.upMid > 0) {
            com.dsfish.bilitv.ui.SpaceActivity.start(activity, session.upMid, "");
            return;
        }
        if (TextUtils.isEmpty(session.bvid)) {
            overlay.showHud("无法获取 UP 主信息");
            return;
        }
        overlay.showHud("正在获取 UP 主信息…");
        if (upInfoJob != null) upInfoJob.cancel();
        upInfoJob = Async.go(activity, new Async.Task<Long>() {
            @Override
            public Long run() throws Exception {
                return BiliApi.videoMid(session.bvid);
            }
        }, new Async.Callback<Long>() {
            @Override
            public void onSuccess(Long mid) {
                if (session.destroyed || activity.isFinishing()) return;
                session.upMid = mid == null ? 0 : mid;
                if (session.upMid > 0) {
                    com.dsfish.bilitv.ui.SpaceActivity.start(activity, session.upMid, "");
                } else {
                    overlay.showHud("无法获取 UP 主信息");
                }
            }

            @Override
            public void onError(Exception e) {
                if (session.destroyed || activity.isFinishing()) return;
                overlay.showHud("获取 UP 主信息失败");
            }
        });
    }
}