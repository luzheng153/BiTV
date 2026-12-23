package com.dsfish.bilitv.player;

import android.os.Handler;
import android.os.Looper;

import com.dsfish.bilitv.util.PlaySettings;

/**
 * 播放结束后的自动连播调度：0 秒立即切下一条，其余秒数在面板上倒计时切换。
 * 只负责倒计时与触发，实际切集/刷新列表通过 Host 回到 PlaylistController。
 */
final class PlaylistAutoNextController {

    interface Host {
        boolean isAlive();

        boolean isVideoMode();

        boolean hasNextItem();

        void playNextInList();

        void showPlaylist();

        void showAutoNextTitle(int seconds);

        boolean isPanelVisible();
    }

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    /** 播完自动切下一条的倒计时（秒），0 = 没在倒计时 */
    private int autoNextLeft = 0;

    private final Runnable autoNextNow = new Runnable() {
        @Override
        public void run() {
            if (!host.isAlive()) return;
            // v3.2.1：0 秒档不再要求面板可见 —— 播完直接切下一条，不闪面板
            host.playNextInList();
        }
    };

    private final Runnable autoNextTick = new Runnable() {
        @Override
        public void run() {
            if (!host.isAlive() || !host.isPanelVisible() || autoNextLeft <= 0) {
                return;
            }
            autoNextLeft--;
            if (autoNextLeft <= 0) {
                autoNextLeft = 0;
                host.playNextInList();
                return;
            }
            updateAutoNextTitle();
            handler.postDelayed(this, 1000);
        }
    };

    PlaylistAutoNextController(Host host) {
        this.host = host;
    }

    boolean isCounting() {
        return autoNextLeft > 0;
    }

    /** 播完后的自动连播 / 面板展示策略。 */
    void onPlaybackEnded() {
        if (!host.isVideoMode()) return;
        int autoSec = PlaySettings.autoNextSec();
        if (host.hasNextItem() && autoSec == 0) {
            // v3.2.1：0 秒档 = 播完立刻切下一条，不铺面板（以前会闪一帧面板）
            // 用 post 而不是在 ExoPlayer 状态回调里直接 load，避开 stop() 的重入
            handler.post(autoNextNow);
        } else {
            host.showPlaylist();
            if (host.hasNextItem() && autoSec > 0) {
                startAutoNext();   // 按设置延迟自动切下一条（关闭则只停在面板）
            }
        }
    }

    /** 播完自动切下一条：按用户设置的秒数倒计时（0 秒立即切换，关闭则只停在面板）。 */
    private void startAutoNext() {
        stop();
        int delay = PlaySettings.autoNextSec();
        if (delay < 0) return;
        if (delay == 0) {
            // 用 post 而不是在 ExoPlayer 状态回调里直接 load，避开 stop() 的重入
            handler.post(autoNextNow);
            return;
        }
        autoNextLeft = delay;
        updateAutoNextTitle();
        handler.postDelayed(autoNextTick, 1000);
    }

    void stop() {
        autoNextLeft = 0;
        handler.removeCallbacks(autoNextTick);
        handler.removeCallbacks(autoNextNow);
    }

    private void updateAutoNextTitle() {
        if (autoNextLeft <= 0) return;
        host.showAutoNextTitle(autoNextLeft);
    }

    void destroy() {
        stop();
        handler.removeCallbacksAndMessages(null);
    }
}