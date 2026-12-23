package com.dsfish.bilitv.player;

import android.os.SystemClock;
import android.view.KeyEvent;

/**
 * 遥控器长按左右键的预览快进/快退。
 *
 * 按住时只推进画面上的预览位置，松手才真正 seek；速度按按住时长分段加速，
 * 并按视频总时长封顶，避免短视频一按就冲到片尾。
 */
final class PlayerKeySeekController {

    interface Host {
        boolean hasPlayer();

        boolean isPrepared();

        boolean isLive();

        long getPlayerDurationMs();

        long getTotalDurationMs();

        long getCurrentPositionMs();

        void seekTo(long ms);

        void showHud(String text);

        /** 松手完成后给进度时间文字续 3 秒显示。 */
        void onSeekFeedback();
    }

    /** 遥控器单击左右键的基础步长（也是长按预览的起步步长）。 */
    private static final long KEY_SEEK_TAP_STEP = 10_000;
    /** 长按期间预览推进的刷新间隔。 */
    private static final long KEY_SEEK_UI_INTERVAL_MS = 50;

    private final Host host;

    private boolean active = false;
    private int direction = 0;
    private long startPos = 0;
    private long previewPos = 0;
    private long downAt = 0;
    private long lastUiAt = 0;
    private String hudText = "";

    PlayerKeySeekController(Host host) {
        this.host = host;
    }

    boolean isActive() {
        return active;
    }

    long getPreviewPosition() {
        return previewPos;
    }

    /** 每帧推进预览；内部按 50ms 节流，避免每帧都改 HUD。 */
    void tick() {
        updatePreview(false);
    }

    /**
     * 处理方向键 / 媒体快进快退键的按下。
     * 返回 true 表示该键属于长按快进快退（即使当前直播/未起播，也由播放器吞掉）。
     */
    boolean handleKeyDown(int keyCode, KeyEvent event) {
        int dir = directionForKey(keyCode);
        if (dir == 0) return false;
        if (!host.isPrepared() || host.isLive()) return true;
        // 首次按下进入预览；长按的重复事件不重复触发，由 tick() 按按住时间推进预览
        if (!active && event.getRepeatCount() == 0) start(dir);
        return true;
    }

    /** 处理方向键 / 媒体键抬起；只有当前长按方向对应的键抬起才提交。 */
    boolean handleKeyUp(int keyCode) {
        if (!active) return false;
        int dir = directionForKey(keyCode);
        if (dir != 0 && dir == direction) {
            finish();
            return true;
        }
        return false;
    }

    void cancel() {
        active = false;
        direction = 0;
        hudText = "";
    }

    private static int directionForKey(int keyCode) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) {
            return 1;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT
                || keyCode == KeyEvent.KEYCODE_MEDIA_REWIND) {
            return -1;
        }
        return 0;
    }

    /**
     * 长按时间对应的预览偏移量（毫秒）。
     * 0~2 秒：30 秒/秒；2~5 秒：60 秒/秒；5 秒后：120 秒/秒。
     * 按视频总时长封顶速度：≤10 分钟最高 30 秒/秒，10~30 分钟最高 60 秒/秒，更长才到 120 秒/秒。
     * 最短保持单击步长 10 秒。
     */
    static long keySeekOffsetFor(long heldMs, long durationMs) {
        long maxRate;
        if (durationMs > 0 && durationMs <= 10 * 60_000L) {
            maxRate = 30;
        } else if (durationMs > 0 && durationMs <= 30 * 60_000L) {
            maxRate = 60;
        } else {
            maxRate = 120;
        }
        long offset = Math.min(Math.max(0, heldMs), 2_000) * 30;
        long second = Math.min(Math.max(heldMs - 2_000, 0), 3_000);
        offset += second * Math.min(60, maxRate);
        long third = Math.max(heldMs - 5_000, 0);
        offset += third * maxRate;
        if (offset < KEY_SEEK_TAP_STEP) offset = KEY_SEEK_TAP_STEP;
        return offset;
    }

    private static String deltaText(long deltaMs) {
        long sec = Math.max(0, deltaMs) / 1000;
        if (sec < 60) return sec + " 秒";
        return PlayerTimeFormat.fmtMinSec(sec);
    }

    private void updatePreview(boolean force) {
        if (!active || !host.hasPlayer()) return;
        long now = SystemClock.elapsedRealtime();
        if (!force && lastUiAt > 0 && now - lastUiAt < KEY_SEEK_UI_INTERVAL_MS) return;
        lastUiAt = now;
        long dur = host.getPlayerDurationMs();
        if (dur <= 0) dur = host.getTotalDurationMs();
        long held = Math.max(0, now - downAt);
        long offset = keySeekOffsetFor(held, dur);
        long target = startPos + direction * offset;
        if (target < 0) target = 0;
        if (dur > 0 && target > dur) target = dur;
        previewPos = target;
        long delta = target - startPos;
        String text = (delta >= 0 ? "快进 " : "快退 ") + deltaText(Math.abs(delta));
        if (!text.equals(hudText)) {
            hudText = text;
            host.showHud(text);
        }
    }

    private void start(int dir) {
        if (!host.isPrepared() || !host.hasPlayer() || host.isLive()) return;
        long dur = host.getPlayerDurationMs();
        if (dur <= 0) dur = host.getTotalDurationMs();
        long pos = Math.max(0, host.getCurrentPositionMs());
        if (dur > 0 && pos > dur) pos = dur;
        active = true;
        direction = dir;
        startPos = pos;
        previewPos = pos;
        downAt = SystemClock.elapsedRealtime();
        lastUiAt = 0;
        hudText = "";
        updatePreview(true);
    }

    private void finish() {
        if (!active) return;
        updatePreview(true);
        long target = previewPos;
        long delta = target - startPos;
        active = false;
        hudText = "";
        if (host.hasPlayer() && host.isPrepared()) {
            host.seekTo(target);
        }
        host.onSeekFeedback();
        host.showHud((delta >= 0 ? "快进 " : "快退 ") + deltaText(Math.abs(delta)));
    }
}