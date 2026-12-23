package com.dsfish.bilitv.util;

/** 观看历史续播判断（纯逻辑，方便单测） */
public final class HistoryProgress {

    private HistoryProgress() {
    }

    /**
     * 是否已看完：看到片尾 5 秒内，或进度 ≥ 98%。
     * 与旧版 BiliApi.history 内联判断保持一致。
     */
    public static boolean isFinished(long durationSec, long progressSec) {
        if (durationSec <= 0 || progressSec <= 0) return false;
        return progressSec >= durationSec - 5 || progressSec >= durationSec * 0.98;
    }

    /** 历史卡片点击后的续播位置（毫秒）；已看完返回 0 = 从头播放 */
    public static long resumeMs(long durationSec, long progressSec) {
        if (isFinished(durationSec, progressSec)) return 0;
        return Math.max(0, progressSec * 1000L);
    }
}