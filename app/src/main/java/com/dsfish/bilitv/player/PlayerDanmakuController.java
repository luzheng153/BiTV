package com.dsfish.bilitv.player;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;

import com.dsfish.bilitv.api.Danmaku;
import com.dsfish.bilitv.api.LiveDanmaku;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.DmSettings;

import java.util.List;

/**
 * 弹幕会话：普通视频/番剧按 cid 拉取弹幕，直播维护 WebSocket 长连接与直播时间轴。
 * 不参与播放器起播和页面交互。
 */
final class PlayerDanmakuController {

    interface Host {
        boolean isLive();

        long getRoomId();

        boolean isForeground();

        boolean isDestroyed();

        boolean isFinishing();

        /** 每帧回调：弹幕位置 + 底部进度条刷新 */
        void onFrame(long frameTimeNanos);
    }

    private final Activity activity;
    private final DanmakuView view;
    private final Host host;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private boolean loopRunning = false;
    private final android.view.Choreographer.FrameCallback frameCallback =
            new android.view.Choreographer.FrameCallback() {
                @Override
                public void doFrame(long frameTimeNanos) {
                    host.onFrame(frameTimeNanos);
                    if (loopRunning) {
                        android.view.Choreographer.getInstance().postFrameCallback(this);
                    }
                }
            };

    private LiveDanmaku liveDanmaku;
    private Async.Job danmakuJob;
    /** 直播弹幕的时间轴起点（直播没有可用播放进度，用系统时钟）。 */
    private long liveClockStart = 0;
    /** 当前弹幕 oid（cid）；0 = 没有弹幕。 */
    private long dmOid = 0;
    private boolean dmLoaded = false;

    PlayerDanmakuController(Activity activity, DanmakuView view, Host host) {
        this.activity = activity;
        this.view = view;
        this.host = host;
    }

    /** 跟随屏幕垂直同步开始逐帧刷新（重复调用安全）。 */
    void startLoop() {
        if (loopRunning) return;
        loopRunning = true;
        android.view.Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    void stopLoop() {
        loopRunning = false;
        android.view.Choreographer.getInstance().removeFrameCallback(frameCallback);
    }

    void applySettings(boolean on, int sizeSp, int alpha, int max) {
        if (view != null) view.applySettings(on, sizeSp, alpha, max);
    }

    void update(long pos) {
        if (view != null) view.update(pos);
    }

    /** 换 P / 换视频：清空弹幕，下一次按新的 oid 重新拉。 */
    void resetVideoState() {
        if (danmakuJob != null) {
            danmakuJob.cancel();
            danmakuJob = null;
        }
        dmOid = 0;
        dmLoaded = false;
        if (view != null) view.clear();
    }

    long getLiveClockStart() {
        return liveClockStart;
    }

    /** 视频 / 番剧弹幕：按 cid 拉弹幕列表。 */
    void loadVideo(final long oid) {
        if (view == null || oid <= 0 || host.isLive()) return;
        if (oid == dmOid && dmLoaded) return;      // 同一集只是换清晰度，不用重拉
        dmOid = oid;
        dmLoaded = false;
        if (danmakuJob != null) danmakuJob.cancel();
        view.clear();
        danmakuJob = Async.go(activity, new Async.Task<List<Danmaku.Item>>() {
            @Override
            public List<Danmaku.Item> run() throws Exception {
                return Danmaku.list(oid);
            }
        }, new Async.Callback<List<Danmaku.Item>>() {
            @Override
            public void onSuccess(List<Danmaku.Item> items) {
                if (host.isDestroyed() || oid != dmOid || view == null) return;
                dmLoaded = true;
                view.setData(items);
                com.dsfish.bilitv.AppLog.i("BiliTV", "danmaku oid=" + oid + " total=" + items.size()
                        + " " + DmSettings.summary());
            }

            @Override
            public void onError(Exception e) {
                com.dsfish.bilitv.AppLog.w("BiliTV", "danmaku load failed oid=" + oid + " " + e);
            }
        });
    }

    /** 直播实时弹幕：WebSocket 长连接，收到就上屏。 */
    void startLive() {
        if (view == null || !host.isLive() || host.getRoomId() <= 0) return;
        if (!host.isForeground() || host.isDestroyed() || host.isFinishing()) return;
        if (liveDanmaku != null) return;            // 普通 resume 不重复连；重载/切网走 reconnectLive()
        view.clear();
        liveClockStart = android.os.SystemClock.elapsedRealtime();
        liveDanmaku = new LiveDanmaku();
        liveDanmaku.start(host.getRoomId(), new LiveDanmaku.Listener() {
            @Override
            public void onDanmaku(final String text, final int mode, final int color) {
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (view == null) return;
                        Danmaku.Item it = new Danmaku.Item();
                        it.timeMs = android.os.SystemClock.elapsedRealtime() - liveClockStart;
                        it.mode = mode;
                        it.color = color;
                        it.text = text;
                        view.addItem(it);
                    }
                });
            }

            @Override
            public void onState(String state) {
                com.dsfish.bilitv.AppLog.i("BiliTV", "live danmaku " + state);
            }
        });
    }

    /** 网络切换 / 直播重载后重建直播弹幕 WebSocket（旧连接可能已失效）。 */
    void reconnectLive() {
        if (view == null || !host.isLive() || host.getRoomId() <= 0) return;
        if (!host.isForeground() || host.isDestroyed() || host.isFinishing()) return;
        stopLive();
        startLive();
    }

    void stopLive() {
        if (liveDanmaku != null) {
            liveDanmaku.stop();
            liveDanmaku = null;
        }
    }

    void releaseCache() {
        if (view != null) view.releaseCache();
    }

    void destroy() {
        stopLoop();
        if (danmakuJob != null) {
            danmakuJob.cancel();
            danmakuJob = null;
        }
        stopLive();
        handler.removeCallbacksAndMessages(null);
    }
}
