package com.dsfish.bilitv.player;

import android.app.Activity;
import android.widget.FrameLayout;

import com.dsfish.bilitv.util.AspectSettings;
import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.PlayerView;

/**
 * 播放画面的显示方式与原始宽高比。
 *
 * 负责应用「自适应 / 拉伸 / 裁剪 / 4:3」设置，以及竖屏投稿/直播按原始宽高强制画面框比例，
 * 避免盒子解码器把带 SAR 的竖屏流误报成接近 1:1。
 */
final class PlayerViewportController {

    private final Activity activity;
    private final PlayerView playerView;
    /** 当前视频投稿原始宽高 / 直播接口 media_info 宽高（0 = 未知）。 */
    private int sourceWidth = 0;
    private int sourceHeight = 0;

    PlayerViewportController(Activity activity, PlayerView playerView) {
        this.activity = activity;
        this.playerView = playerView;
    }

    void clearSourceSize() {
        sourceWidth = 0;
        sourceHeight = 0;
    }

    void setSourceSize(int width, int height) {
        sourceWidth = width;
        sourceHeight = height;
    }

    /**
     * 竖屏视频按投稿原始宽高比、竖屏直播按接口 media_info 宽高显示，忽略播放流里的 SAR
     * （盒子解码器会把 1080x1920 的竖屏流误报成 1080x1088）。
     * ExoPlayer 2.18 的 PlayerView 不公开改 AspectRatioFrameLayout 的接口，
     * 反射拿到内部 contentFrame 后 setAspectRatio；在视频尺寸回调和 READY 时各调一次。
     */
    void forceSourceAspectIfDefault() {
        if (AspectSettings.index() == 0) forceSourceAspect();
    }

    private void forceSourceAspect() {
        if (playerView == null || sourceWidth <= 0 || sourceHeight <= 0) return;
        // 只要明显竖屏（高 > 宽 * 1.2），横屏视频不干预
        if (sourceHeight < sourceWidth * 6 / 5) return;
        try {
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
            java.lang.reflect.Field f = PlayerView.class.getDeclaredField("contentFrame");
            f.setAccessible(true);
            AspectRatioFrameLayout frame = (AspectRatioFrameLayout) f.get(playerView);
            if (frame != null) {
                frame.setAspectRatio((float) sourceWidth / (float) sourceHeight);
            }
        } catch (Exception e) {
            com.dsfish.bilitv.AppLog.w("BiliTV", "force source aspect failed: " + e.getMessage());
        }
    }

    /**
     * 画面比例 / 显示方式。0 自适应 / 1 拉伸铺满 / 2 裁剪铺满 / 3 固定 4:3。
     * FIT 完整显示留黑边，FILL 拉伸，ZOOM 等比裁剪铺满。
     */
    void applyAspect() {
        if (playerView == null) return;
        int idx = AspectSettings.index();
        if (idx == 3) {
            // 4:3 要按屏幕高度算：16:9 屏上是 1440x1080 居中，左右留黑边。
            // 按宽度算会得到 1920x1440（比屏幕还高），反而看不出黑边。
            int sw = activity.getResources().getDisplayMetrics().widthPixels;
            int sh = activity.getResources().getDisplayMetrics().heightPixels;
            int w = Math.round(sh * 4f / 3f);
            int h = sh;
            if (w > sw) {
                w = sw;
                h = Math.round(sw * 3f / 4f);
            }
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    w, h, android.view.Gravity.CENTER));
            playerView.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        } else {
            playerView.setLayoutParams(new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            int mode = AspectRatioFrameLayout.RESIZE_MODE_FIT;
            if (idx == 1) mode = AspectRatioFrameLayout.RESIZE_MODE_FILL;
            else if (idx == 2) mode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM;
            playerView.setResizeMode(mode);
        }
    }
}
