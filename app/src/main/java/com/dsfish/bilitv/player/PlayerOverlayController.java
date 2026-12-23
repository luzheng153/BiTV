package com.dsfish.bilitv.player;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.dsfish.bilitv.R;
import com.google.android.exoplayer2.Player;

/**
 * 播放画面叠加层：进度条、时间文字、系统时钟、暂停水印与标题、加载圈、HUD 和错误提示。
 * 只负责把播放器状态画到界面上，不决策换源、选集或按键行为。
 */
final class PlayerOverlayController {

    interface TitleProvider {
        String baseTitle();

        int currentPage();

        int pageCount();

        boolean pagesIsSeason();

        String fullTitle();
    }

    private final Activity activity;
    private final TitleProvider titleProvider;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final View loading;
    private final TextView infoText;
    private final TextView hudText;
    /** 屏幕最底部那条细进度条 */
    private final ThinProgressBar bottomBar;
    /** 进度条左上方的小字：已播放 / 总时长 */
    private final TextView timeText;
    /** 画面右上角的系统时间（暂停时、整点时显示） */
    private final TextView clockText;
    /** 暂停水印（小电视 + 两根竖条） */
    private final PauseWatermark pauseMark;
    /** 暂停时左上角的完整标题（不省略） */
    private final TextView titleText;

    private long clockShownMin = -1;
    private final java.text.SimpleDateFormat clockFmt =
            new java.text.SimpleDateFormat("HH:mm", java.util.Locale.US);
    /** 上次显示过的秒数，只在变化时刷新文字 */
    private long timeShownSec = -1;
    /** 拖动进度条后临时显示时长的时间戳（elapsedRealtime） */
    private long timeShowUntil = 0;
    /** 上一次渲染标题用的 key，避免每帧重建字符串 */
    private String titleKey = "";
    /** 上次算过「是否整点」的秒，避免每帧都读 Calendar */
    private long clockCalcSec = -1;
    private boolean clockTopOfHour = false;

    private final Runnable hideHud = new Runnable() {
        @Override
        public void run() {
            if (hudText != null) hudText.setVisibility(View.GONE);
        }
    };

    PlayerOverlayController(Activity activity, View root, TitleProvider titleProvider) {
        this.activity = activity;
        this.titleProvider = titleProvider;
        loading = root.findViewById(R.id.loading);
        infoText = root.findViewById(R.id.info_text);
        hudText = root.findViewById(R.id.hud_text);
        bottomBar = root.findViewById(R.id.bottom_progress);
        timeText = root.findViewById(R.id.time_text);
        clockText = root.findViewById(R.id.clock_text);
        pauseMark = root.findViewById(R.id.pause_watermark);
        titleText = root.findViewById(R.id.title_text);
    }

    void setLoadingVisible(boolean visible) {
        if (loading == null) return;
        int want = visible ? View.VISIBLE : View.GONE;
        if (loading.getVisibility() != want) loading.setVisibility(want);
    }

    void showInfo(String s) {
        if (infoText == null) return;
        infoText.setText(s);
        infoText.setVisibility(TextUtils.isEmpty(s) ? View.GONE : View.VISIBLE);
    }

    void showHud(String s) {
        if (hudText == null) return;
        hudText.setText(s);
        hudText.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideHud);
        handler.postDelayed(hideHud, 4000);
    }

    void hideHudNow() {
        handler.removeCallbacks(hideHud);
        if (hudText != null) hudText.setVisibility(View.GONE);
    }

    /** 拖动 / 快进结束后让时间文字继续显示 3 秒。 */
    void seekFeedback() {
        timeShowUntil = SystemClock.elapsedRealtime() + 3_000;
    }

    /** 继续播放时立刻隐藏时间文字。 */
    void clearSeekFeedback() {
        timeShowUntil = 0;
    }

    void resetTimeTextCache() {
        timeShownSec = -1;
    }

    /** 手指拖进度条时，进度条跟手 + 左下角小字实时显示目标时间。 */
    void updateTouchSeekUi(long targetMs, long durMs, float ratio) {
        if (bottomBar != null) {
            if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
            bottomBar.setRatio(ratio);
        }
        if (timeText != null) {
            long posSec = targetMs / 1000;
            long durSec = durMs / 1000;
            if (posSec != timeShownSec) {
                timeShownSec = posSec;
                timeText.setText(PlayerTimeFormat.fmtMinSec(posSec) + " / "
                        + PlayerTimeFormat.fmtMinSec(durSec));
            }
            timeText.setVisibility(View.VISIBLE);
        }
    }

    /** 每帧刷新叠加层。 */
    void render(Player player, boolean live, boolean prepared, long totalDurationMs,
                long actualPos, boolean keySeekActive, long keySeekPreviewPos,
                boolean touchSeeking, long touchSeekMs) {
        long displayPos = keySeekActive ? keySeekPreviewPos : actualPos;
        updateBottomProgress(player, live, touchSeeking, totalDurationMs, displayPos);
        updateTimeText(player, live, prepared, totalDurationMs, keySeekActive,
                keySeekPreviewPos, touchSeeking, touchSeekMs, displayPos);
        updateClock(player, prepared);
        updatePauseMark(player, prepared);
        // 控制条关了之后自带的缓冲圈也没了，这里自己补一个。
        // 只在 visibility 真变时写（每帧 setVisibility 会在布局属性每帧变化的盒子上
        // 触发无谓的 requestLayout / 属性动画同步）
        if (loading != null && prepared) {
            boolean buffering = player.getPlaybackState() == Player.STATE_BUFFERING;
            setLoadingVisible(buffering);
        }
    }

    /** 暂停时显示小电视水印 + 完整标题，播放中隐藏。 */
    private void updatePauseMark(Player player, boolean prepared) {
        if (pauseMark == null) return;
        // 缓冲中优先显示「加载」那只小电视：两个图标都画在画面正中，同时出来会叠成一坨
        boolean buffering = player != null && player.getPlaybackState() == Player.STATE_BUFFERING;
        boolean paused = prepared && player != null && !player.getPlayWhenReady() && !buffering;
        int want = paused ? View.VISIBLE : View.GONE;
        if (pauseMark.getVisibility() != want) pauseMark.setVisibility(want);

        // 暂停时左上角显示完整标题（自动换行，最多 4 行）
        if (titleText != null) {
            if (paused) {
                // 每帧都会调用，只有标题/集数变了才重建字符串
                String base = titleProvider.baseTitle();
                String key = (base == null ? "" : base) + "#"
                        + titleProvider.currentPage() + "#"
                        + titleProvider.pageCount() + "#"
                        + titleProvider.pagesIsSeason();
                if (!key.equals(titleKey)) {
                    titleKey = key;
                    String t = titleProvider.fullTitle();
                    titleText.setText(TextUtils.isEmpty(t) ? "" : t);
                }
            }
            if (titleText.getVisibility() != want) titleText.setVisibility(want);
        }
        // 标题占了左上角，把顶部的提示（已暂停 / 清晰度 等）压到标题下方
        alignHudUnderTitle(paused);
    }

    /** 暂停时标题在左上角，顶部提示条自动挪到标题下面，避免叠在一起。 */
    private void alignHudUnderTitle(boolean paused) {
        if (hudText == null) return;
        android.view.ViewGroup.LayoutParams lp = hudText.getLayoutParams();
        if (!(lp instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) lp;
        int want = dp(32);
        if (paused && titleText != null && titleText.getVisibility() == View.VISIBLE
                && titleText.getHeight() > 0) {
            want = Math.max(dp(32), titleText.getTop() + titleText.getHeight() + dp(10));
        }
        if (flp.topMargin != want) {
            flp.topMargin = want;
            hudText.setLayoutParams(flp);
        }
    }

    /** 底部细进度条：直播不显示。 */
    private void updateBottomProgress(Player player, boolean live, boolean touchSeeking,
                                       long totalDurationMs, long pos) {
        if (bottomBar == null) return;
        // 手指/鼠标正在拖这条进度条：位置由 updateTouchSeek 给，别被播放进度每帧拽回去
        if (touchSeeking) return;
        if (live) {
            if (bottomBar.getVisibility() != View.GONE) bottomBar.setVisibility(View.GONE);
            return;
        }
        // 播完了直接走满：接口给的时长和实际时长有几百毫秒差，按比例算会停在 99%
        if (player != null && player.getPlaybackState() == Player.STATE_ENDED) {
            if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
            bottomBar.setRatio(1f);
            return;
        }
        long dur = totalDurationMs > 0 ? totalDurationMs : player.getDuration();
        if (dur <= 0) {
            if (bottomBar.getVisibility() != View.GONE) bottomBar.setVisibility(View.GONE);
            return;
        }
        if (bottomBar.getVisibility() != View.VISIBLE) bottomBar.setVisibility(View.VISIBLE);
        bottomBar.setRatio(dur <= 0 ? 0f : (float) pos / (float) dur);
    }

    /**
     * 进度条左上方的小字：已播放 / 总时长，格式 mm:ss。
     * 只在「暂停、拖动进度后 3 秒内、播完」时显示，正常播放时隐藏。
     * 秒数没变化时不刷新文字。
     */
    private void updateTimeText(Player player, boolean live, boolean prepared,
                                long totalDurationMs, boolean keySeekActive, long keySeekPreviewPos,
                                boolean touchSeeking, long touchSeekMs, long pos) {
        if (timeText == null) return;
        if (live) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }
        long dur = totalDurationMs > 0 ? totalDurationMs
                : (player == null ? 0 : player.getDuration());
        if (dur <= 0 || !prepared || player == null) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }
        // 遥控器长按快进中：显示预览目标位置，而不是当前实际播放位置
        if (keySeekActive) {
            long s = keySeekPreviewPos / 1000;
            if (s != timeShownSec) {
                timeShownSec = s;
                timeText.setText(PlayerTimeFormat.fmtMinSec(s) + " / "
                        + PlayerTimeFormat.fmtMinSec(dur / 1000));
            }
            if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
            return;
        }
        // 触摸拖动进度条中：显示的是手指指向的位置，不是当前播放位置
        if (touchSeeking) {
            long s = touchSeekMs / 1000;
            if (s != timeShownSec) {
                timeShownSec = s;
                timeText.setText(PlayerTimeFormat.fmtMinSec(s) + " / "
                        + PlayerTimeFormat.fmtMinSec(dur / 1000));
            }
            if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
            return;
        }

        boolean ended = player.getPlaybackState() == Player.STATE_ENDED;
        boolean paused = !player.getPlayWhenReady();
        boolean recentSeek = SystemClock.elapsedRealtime() < timeShowUntil;
        if (!ended && !paused && !recentSeek) {
            if (timeText.getVisibility() != View.GONE) timeText.setVisibility(View.GONE);
            return;
        }

        // 播完按满时长显示，跟进度条走满保持一致
        if (ended) pos = dur;
        long posSec = Math.max(0, pos) / 1000;
        long durSec = dur / 1000;
        if (posSec != timeShownSec) {
            timeShownSec = posSec;
            timeText.setText(PlayerTimeFormat.fmtMinSec(posSec) + " / "
                    + PlayerTimeFormat.fmtMinSec(durSec));
        }
        if (timeText.getVisibility() != View.VISIBLE) timeText.setVisibility(View.VISIBLE);
    }

    /** 画面右上角系统时间：暂停时一直显示，整点（00 分 00~10 秒）也显示 10 秒。 */
    private void updateClock(Player player, boolean prepared) {
        if (clockText == null) return;
        long now = System.currentTimeMillis();
        long sec = now / 1000;
        if (sec != clockCalcSec) {
            clockCalcSec = sec;
            java.util.Calendar c = java.util.Calendar.getInstance();
            clockTopOfHour = c.get(java.util.Calendar.MINUTE) == 0
                    && c.get(java.util.Calendar.SECOND) < 10;
        }
        boolean paused = prepared && player != null && !player.getPlayWhenReady();
        if (!paused && !clockTopOfHour) {
            if (clockText.getVisibility() != View.GONE) clockText.setVisibility(View.GONE);
            clockShownMin = -1;
            return;
        }
        // 只显示到分，分钟没变就不刷新文字
        long minute = now / 60_000;
        if (minute != clockShownMin) {
            clockShownMin = minute;
            clockText.setText(clockFmt.format(new java.util.Date(now)));
        }
        if (clockText.getVisibility() != View.VISIBLE) clockText.setVisibility(View.VISIBLE);
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }

    void destroy() {
        handler.removeCallbacksAndMessages(null);
    }
}