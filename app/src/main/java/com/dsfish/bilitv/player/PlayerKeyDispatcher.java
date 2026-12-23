package com.dsfish.bilitv.player;

import android.os.SystemClock;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;

/**
 * 播放页遥控器按键分发：播放列表面板导航、暂停/继续、快进快退、播放列表、设置、返回退出。
 * 只做按键路由与状态判断，不直接持有播放器或界面控件。
 */
final class PlayerKeyDispatcher {

    static final int RESULT_IGNORED = 0;
    static final int RESULT_CONSUMED = 1;
    static final int RESULT_SUPER = -1;

    interface Host {
        boolean isPrepared();

        boolean isLive();

        boolean isPgc();

        View getCurrentFocusView();

        void togglePlayback();

        void openUpSpace();

        void showSettingsDialog();

        void finishWithAnim();
    }

    /** 2 秒内连按两次返回键才退出，单次只提示 */
    private static final long DOUBLE_BACK_MS = 2000;

    private final Host host;
    private final PlayerOverlayController overlay;
    private final PlaylistController playlist;
    private final PlayerKeySeekController keySeek;
    private final PlayerHistoryReporter historyReporter;

    private long lastBackAt = 0;

    PlayerKeyDispatcher(Host host, PlayerOverlayController overlay, PlaylistController playlist,
                        PlayerKeySeekController keySeek, PlayerHistoryReporter historyReporter) {
        this.host = host;
        this.overlay = overlay;
        this.playlist = playlist;
        this.keySeek = keySeek;
        this.historyReporter = historyReporter;
    }

    int onKeyDown(int keyCode, KeyEvent event) {
        // 列表面板开着时，方向键和确定键都交给焦点系统，
        // 不要触发快进快退、暂停和 UP 主空间
        if (playlist.isPanelVisible()) {
            // 左右键：整页翻；上下键和确定键交给焦点系统。
            // 焦点已经落在「相关视频」行上时左右键不翻分P页，避免把正在选的相关视频顶掉
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                View f = host.getCurrentFocusView();
                if (f != null && playlist.isRelatedTag(f.getTag())) return RESULT_CONSUMED;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                playlist.turnListPage(false);
                return RESULT_CONSUMED;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                playlist.turnListPage(true);
                return RESULT_CONSUMED;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP
                    || keyCode == KeyEvent.KEYCODE_DPAD_DOWN
                    || keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                    || keyCode == KeyEvent.KEYCODE_ENTER) {
                return RESULT_SUPER;
            }
        }
        // 遥控器按住不放会连发重复的 ACTION_DOWN：返回键不能被当成「第二次返回」，
        // 确定 / 空格 / 菜单 / 播放暂停也不能反复触发。面板里的方向键已在上面交给焦点系统。
        if (event.getRepeatCount() > 0) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_BACK:
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_SPACE:
                case KeyEvent.KEYCODE_MENU:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_DPAD_UP:
                case KeyEvent.KEYCODE_DPAD_DOWN:
                    return RESULT_CONSUMED;
                default:
                    break;
            }
        }
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_SPACE: {
                // 按一下暂停，再按一下继续
                if (!host.isPrepared()) return RESULT_CONSUMED;
                host.togglePlayback();
                return RESULT_CONSUMED;
            }
            case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_DPAD_LEFT:
            case KeyEvent.KEYCODE_MEDIA_REWIND: {
                return keySeek.handleKeyDown(keyCode, event) ? RESULT_CONSUMED : RESULT_IGNORED;
            }
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: {
                if (host.isPrepared()) {
                    host.togglePlayback();
                }
                return RESULT_CONSUMED;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                // 下键 = 播放列表（分P 视频）= 相关推荐（单 P），播放中也能直接开
                if (playlist.isPanelVisible()) {
                    return RESULT_SUPER;
                }
                if (!host.isPrepared()) return RESULT_CONSUMED;
                if (host.isLive()) {
                    overlay.showHud("直播没有播放列表");
                    return RESULT_CONSUMED;
                }
                playlist.show("播放列表");
                return RESULT_CONSUMED;
            }
            case KeyEvent.KEYCODE_DPAD_UP: {
                // 上键统一打开 UP 主空间；列表开着时交给 super 给焦点系统
                if (playlist.isPanelVisible()) {
                    return RESULT_SUPER;
                }
                if (host.isLive() || host.isPgc()) {
                    overlay.showHud("直播/番剧不支持查看 UP 主空间");
                    return RESULT_CONSUMED;
                }
                host.openUpSpace();
                return RESULT_CONSUMED;
            }
            case KeyEvent.KEYCODE_MENU: {
                // 面板开着 → 先关掉
                if (playlist.isPanelVisible()) {
                    playlist.hide();
                    return RESULT_CONSUMED;
                }
                // 菜单键固定是「清晰度 / 解码 / 弹幕 / 画面比例」设置面板
                host.showSettingsDialog();
                return RESULT_CONSUMED;
            }
            case KeyEvent.KEYCODE_BACK: {
                if (playlist.isPanelVisible()) {
                    boolean counting = playlist.isAutoNextCounting();
                    playlist.hide();
                    if (counting) overlay.showHud("已取消自动播放");
                    return RESULT_CONSUMED;
                }
                long now = SystemClock.elapsedRealtime();
                if (now - lastBackAt <= DOUBLE_BACK_MS) {
                    host.finishWithAnim();
                    return RESULT_CONSUMED;
                }
                lastBackAt = now;
                overlay.showHud("再按一次返回键退出");
                return RESULT_CONSUMED;
            }
            default:
                break;
        }
        return RESULT_SUPER;
    }

    /** KeySeek 的按键抬起（长按松开提交 seek）优先；未处理时交回 Activity 走 super。 */
    int onKeyUp(int keyCode) {
        return keySeek.handleKeyUp(keyCode) ? RESULT_CONSUMED : RESULT_SUPER;
    }
}