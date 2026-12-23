package com.dsfish.bilitv.player;

import android.os.Handler;
import android.os.Looper;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Sp;

/**
 * B 站观看历史心跳与上报。
 * 直播不报；未登录不报；进入后先看 15 秒再报，避免点进去立刻退出留下记录。
 */
final class PlayerHistoryReporter {

    interface Host {
        boolean isLive();

        long getAid();

        long getCid();

        long getEpId();

        /** 当前可上报的播放位置（毫秒）；播放器未就绪或为空时返回 -1。 */
        long getCurrentPositionMs();
    }

    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean on = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            reportProgress();
            if (on) handler.postDelayed(this, 15_000);
        }
    };

    PlayerHistoryReporter(Host host) {
        this.host = host;
    }

    /** 起播 / 继续播放时启动心跳；直播不报。 */
    void start() {
        if (host.isLive() || !Sp.isLogin()) return;
        on = true;
        handler.removeCallbacks(tick);
        // 先看 15 秒再报，点进去立刻退出不会留下记录
        handler.postDelayed(tick, 15_000);
    }

    void stop() {
        on = false;
        handler.removeCallbacks(tick);
    }

    /** 把当前进度上报一次。 */
    void reportProgress() {
        long posMs = host.getCurrentPositionMs();
        if (posMs <= 0) return;
        reportSec(posMs / 1000);
    }

    /** 把指定秒数上报一次（后台线程，失败静默，不影响播放）。 */
    void reportSec(long sec) {
        if (host.isLive() || !Sp.isLogin()) return;
        final long aid = host.getAid();
        final long c = host.getCid();
        final long ep = host.getEpId();
        if (aid <= 0 && ep <= 0) return;
        final long safeSec = Math.max(0, sec);
        // 走后台专用线程：上报失败要重试好几秒，不能占着列表/取流的线程
        Async.fire(new Async.Task<Void>() {
            @Override
            public Void run() throws Exception {
                BiliApi.reportHistory(aid, c, ep, safeSec);
                return null;
            }
        });
    }

    void destroy() {
        stop();
        handler.removeCallbacksAndMessages(null);
    }
}