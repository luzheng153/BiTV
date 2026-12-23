package com.dsfish.bilitv.player;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;

/**
 * 播放页触摸 / 鼠标手势控制器。
 *
 * 只负责识别手势与拖动状态，不直接改播放器或视图：
 * 单击 / 双击 / 长按 / 右键 / 滚轮 / 底部进度条拖动均通过 Host 交回 PlayerActivity。
 *
 *   · 底部进度条：最下面 56dp 为热区，按下即跳、按住左右拖动跟手，松手生效
 *   · 单击画面 = 暂停 / 继续（等同确定键）
 *   · 双击画面左 / 右半边 = 快退 / 快进 15 秒（等同左右键）
 *   · 长按画面 = 播放列表（等同下键）
 *   · 鼠标右键 = 播放设置面板（等同菜单键）；滚轮 = 快进 / 快退 15 秒
 */
final class PlayerTouchController {

    interface Host {
        boolean isLive();

        boolean isPrepared();

        boolean hasPlayer();

        long getPlayerDurationMs();

        long getTotalDurationMs();

        long getCurrentPositionMs();

        void seekTo(long ms);

        void togglePlayByTouch();

        void seekByTouch(long deltaMs);

        void updateTouchSeekUi(long seekMs, long dur, float ratio);

        void commitTouchSeek(long seekMs);

        void openPlaylistByTouch();

        void showSettingsDialog();

        int getContentWidth();

        int getContentHeight();
    }

    /** 单击必须等这么久，避免双击的第一下就把视频暂停了 */
    private static final int SINGLE_TAP_MS = 350;
    /** 两次抬手间隔在这之内算双击 */
    private static final int DOUBLE_TAP_MS = 300;
    /** 按住这么久算长按（开播放列表） */
    private static final int LONG_PRESS_MS = 550;
    /** 底部进度条的触摸热区高度：条本身仍只有 1.8dp，外观一点没动，只是手指好按 */
    private static final int SEEK_TOUCH_DP = 56;
    /** 双击快进快退、鼠标滚轮快进快退的步长，和遥控器左右键一致 */
    static final long TOUCH_SEEK_STEP = 15_000;

    private final float density;
    private final Host host;
    /** 手势判定（自己算，不用 GestureDetector：注入的点击事件时间戳不稳，单/双击容易判错） */
    private final Handler touchHandler = new Handler(Looper.getMainLooper());
    private Runnable tapRunnable;
    private Runnable longPressRunnable;
    private float touchDownX, touchDownY;
    private long touchDownAt;
    private long lastTapUpAt;
    private float lastTapX;
    private boolean doubleTapPending;

    /** 手指/鼠标正按在底部进度条上拖动：此时进度条跟手，tick() 不再覆盖它 */
    private boolean touchSeeking = false;
    /** 拖动中的目标位置（毫秒） */
    private long touchSeekMs = 0;

    PlayerTouchController(Context context, Host host) {
        this.density = context.getResources().getDisplayMetrics().density;
        this.host = host;
    }

    boolean isTouchSeeking() {
        return touchSeeking;
    }

    long getTouchSeekMs() {
        return touchSeekMs;
    }

    /** 手指/鼠标事件入口：右键设置、底部进度条拖动、单击/双击/长按。 */
    boolean dispatchTouchEvent(MotionEvent ev) {
        final int action = ev.getActionMasked();

        // 鼠标右键 = 菜单键（播放设置面板）
        if (action == MotionEvent.ACTION_DOWN
                && (ev.getButtonState() & MotionEvent.BUTTON_SECONDARY) != 0) {
            host.showSettingsDialog();
            return true;
        }

        // 底部进度条热区：按下就开始拖，松手才 seek（拖动过程只改画面上的进度条）
        if (action == MotionEvent.ACTION_DOWN && inSeekZone(ev.getY()) && canTouchSeek()) {
            touchSeeking = true;
            updateTouchSeek(ev.getX());
            return true;
        }
        if (touchSeeking) {
            if (action == MotionEvent.ACTION_MOVE) {
                updateTouchSeek(ev.getX());
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                endTouchSeek(action == MotionEvent.ACTION_UP);
            }
            return true;
        }

        // 其余手势：单击暂停 / 双击左右两侧 ±15 秒 / 长按播放列表
        return handleTapGesture(ev);
    }

    /** 鼠标滚轮：一格 15 秒，方向与遥控器左右键一致（往上滚 = 快进） */
    boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (ev.getAction() == MotionEvent.ACTION_SCROLL) {
            float v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (v != 0f) {
                host.seekByTouch(v > 0 ? TOUCH_SEEK_STEP : -TOUCH_SEEK_STEP);
                return true;
            }
        }
        return false;
    }

    /** 页面暂停时取消尚未触发的延时判定，避免后台偷偷暂停 / 弹面板。 */
    void onPause() {
        cancelSingleTap();
        cancelLongPress();
        doubleTapPending = false;
    }

    void destroy() {
        cancelSingleTap();
        cancelLongPress();
        touchHandler.removeCallbacksAndMessages(null);
    }

    /** 手指/鼠标按下：抬起来还是按着不动，决定是单击、双击还是长按 */
    private boolean handleTapGesture(MotionEvent ev) {
        final int action = ev.getActionMasked();
        long now = SystemClock.elapsedRealtime();
        float slop = dp(24);
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = ev.getX();
                touchDownY = ev.getY();
                touchDownAt = now;
                // 上一次抬手还不到 300ms：这一次就算双击的一半，先把「单击暂停」撤掉
                if (lastTapUpAt > 0 && now - lastTapUpAt <= DOUBLE_TAP_MS
                        && Math.abs(ev.getX() - lastTapX) <= dp(96)) {
                    cancelSingleTap();
                    doubleTapPending = true;
                }
                scheduleLongPress();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(ev.getX() - touchDownX) > slop
                        || Math.abs(ev.getY() - touchDownY) > slop) {
                    cancelLongPress();
                }
                return true;
            case MotionEvent.ACTION_UP:
                cancelLongPress();
                float dx2 = ev.getX() - touchDownX;
                float dy2 = ev.getY() - touchDownY;
                boolean tap = dx2 * dx2 + dy2 * dy2 <= slop * slop
                        && now - touchDownAt <= 600;
                if (tap) {
                    if (doubleTapPending) {
                        doubleTapPending = false;
                        lastTapUpAt = 0;
                        int w = host.getContentWidth();
                        host.seekByTouch(ev.getX() < w / 2f ? -TOUCH_SEEK_STEP : TOUCH_SEEK_STEP);
                    } else {
                        lastTapX = ev.getX();
                        lastTapUpAt = now;
                        scheduleSingleTap();
                    }
                } else {
                    doubleTapPending = false;
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                cancelLongPress();
                cancelSingleTap();
                doubleTapPending = false;
                return true;
            default:
                return true;
        }
    }

    private void scheduleSingleTap() {
        cancelSingleTap();
        tapRunnable = new Runnable() {
            @Override
            public void run() {
                tapRunnable = null;
                host.togglePlayByTouch();
            }
        };
        touchHandler.postDelayed(tapRunnable, SINGLE_TAP_MS);
    }

    private void cancelSingleTap() {
        if (tapRunnable != null) {
            touchHandler.removeCallbacks(tapRunnable);
            tapRunnable = null;
        }
    }

    private void scheduleLongPress() {
        cancelLongPress();
        longPressRunnable = new Runnable() {
            @Override
            public void run() {
                longPressRunnable = null;
                doubleTapPending = false;
                lastTapUpAt = 0;
                host.openPlaylistByTouch();
            }
        };
        touchHandler.postDelayed(longPressRunnable, LONG_PRESS_MS);
    }

    private void cancelLongPress() {
        if (longPressRunnable != null) {
            touchHandler.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    private boolean inSeekZone(float y) {
        return y >= host.getContentHeight() - dp(SEEK_TOUCH_DP);
    }

    /** 直播没有可拖的进度；没起播 / 时长还没拿到时也不接 */
    private boolean canTouchSeek() {
        if (host.isLive()) return false;
        if (!host.isPrepared() || !host.hasPlayer()) return false;
        return touchDurationMs() > 0;
    }

    private long touchDurationMs() {
        long dur = host.getTotalDurationMs() > 0
                ? host.getTotalDurationMs()
                : (host.hasPlayer() ? host.getPlayerDurationMs() : 0);
        return dur > 0 ? dur : 0;
    }

    /** 拖动中：进度条跟手 + 左下角小字实时显示目标时间（不新加任何控件） */
    private void updateTouchSeek(float x) {
        int w = host.getContentWidth();
        long dur = touchDurationMs();
        if (w <= 0 || dur <= 0) return;
        float ratio = x / (float) w;
        if (ratio < 0f) ratio = 0f;
        if (ratio > 1f) ratio = 1f;
        touchSeekMs = (long) (ratio * dur);
        host.updateTouchSeekUi(touchSeekMs, dur, ratio);
    }

    private void endTouchSeek(boolean commit) {
        touchSeeking = false;
        if (!commit || !host.hasPlayer()) return;
        host.commitTouchSeek(touchSeekMs);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}