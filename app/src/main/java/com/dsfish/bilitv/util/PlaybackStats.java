package com.dsfish.bilitv.util;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 本地播放质量统计：只在设备上累计，不上传；设置页「缓存 / 诊断」可查看和清空。
 * 同时维护「本次播放会话」（进程内存）与「累计」（SharedPreferences 落盘）。
 */
public final class PlaybackStats {

    public static final String REASON_BUFFER_TIMEOUT = "缓冲超时";
    public static final String REASON_PLAYBACK_IO = "播放中断";
    public static final String REASON_LIVE_IO = "直播中断";
    public static final String REASON_LIVE_BEHIND = "直播落后窗口";
    public static final String REASON_LIVE_END = "直播流结束";
    public static final String REASON_LIVE_WATCHDOG = "直播画面长时间未更新";
    public static final String REASON_DECODE = "解码失败";

    private static final String K_SESSIONS = "ps_sessions";
    private static final String K_TTFF_SUM = "ps_ttff_sum";
    private static final String K_TTFF_COUNT = "ps_ttff_count";
    private static final String K_REBUFFER_COUNT = "ps_rebuf_count";
    private static final String K_REBUFFER_MS = "ps_rebuf_ms";
    private static final String K_RETRY = "ps_retry";
    private static final String K_LIVE_STALL = "ps_live_stall";
    private static final String K_VOD_STALL = "ps_vod_stall";
    private static final String K_DROPPED = "ps_dropped";
    private static final String K_NET_CHANGE = "ps_net_change";
    private static final String K_PREFETCH_DONE = "ps_pf_done";
    private static final String K_PREFETCH_HIT = "ps_pf_hit";
    private static final String K_PREFETCH_FAIL = "ps_pf_fail";
    private static final String K_LAST_QUALITY = "ps_last_quality";
    private static final String K_LAST_SIZE = "ps_last_size";

    private static final String[] REASON_LABELS = {
            REASON_BUFFER_TIMEOUT, REASON_PLAYBACK_IO, REASON_LIVE_IO,
            REASON_LIVE_BEHIND, REASON_LIVE_END, REASON_LIVE_WATCHDOG, REASON_DECODE, "其他"
    };
    private static final String[] REASON_KEYS = {
            "ps_reason_buf", "ps_reason_io", "ps_reason_live_io",
            "ps_reason_live_behind", "ps_reason_live_end",
            "ps_reason_live_watchdog", "ps_reason_decode", "ps_reason_other"
    };

    private static final Object LOCK = new Object();

    // 本次播放会话（静态内存，新开 PlayerActivity 时清零）
    private static long sStartupMs;
    private static boolean sHasStartup;
    private static long sRebufCount;
    private static long sRebufMs;
    private static long sRetry;
    private static long sLiveStall;
    private static long sVodStall;
    private static long sDropped;
    private static long sNetChange;
    private static long sPfDone;
    private static long sPfHit;
    private static long sPfFail;
    private static String sQuality = "";
    private static String sSize = "";
    private static final Map<String, Long> sReasons = new LinkedHashMap<>();

    private PlaybackStats() {
    }

    private static void add(String key, long delta) {
        Sp.putLong(key, Sp.getLong(key, 0) + delta);
    }

    private static int reasonIndex(String reason) {
        if (reason == null) return REASON_KEYS.length - 1;
        for (int i = 0; i < REASON_LABELS.length - 1; i++) {
            if (REASON_LABELS[i].equals(reason)) return i;
        }
        return REASON_LABELS.length - 1;
    }

    /** 开始一次新的播放会话：累计会话数 +1，并清空本次会话统计。 */
    public static void recordSession() {
        synchronized (LOCK) {
            add(K_SESSIONS, 1);
            resetSession();
        }
    }

    private static void resetSession() {
        sStartupMs = 0;
        sHasStartup = false;
        sRebufCount = 0;
        sRebufMs = 0;
        sRetry = 0;
        sLiveStall = 0;
        sVodStall = 0;
        sDropped = 0;
        sNetChange = 0;
        sPfDone = 0;
        sPfHit = 0;
        sPfFail = 0;
        sQuality = "";
        sSize = "";
        sReasons.clear();
    }

    /** 从发起取流到首次 READY 的耗时（毫秒） */
    public static void recordStartup(long ms) {
        if (ms <= 0) return;
        synchronized (LOCK) {
            add(K_TTFF_SUM, ms);
            add(K_TTFF_COUNT, 1);
            sStartupMs = ms;
            sHasStartup = true;
        }
    }

    public static void recordRebufferStart() {
        synchronized (LOCK) {
            add(K_REBUFFER_COUNT, 1);
            sRebufCount++;
        }
    }

    public static void recordRebufferDuration(long ms) {
        if (ms <= 0) return;
        synchronized (LOCK) {
            add(K_REBUFFER_MS, ms);
            sRebufMs += ms;
        }
    }

    public static void recordRetry() {
        synchronized (LOCK) {
            add(K_RETRY, 1);
            sRetry++;
        }
    }

    public static void recordLiveStall() {
        synchronized (LOCK) {
            add(K_LIVE_STALL, 1);
            sLiveStall++;
        }
    }

    public static void recordVodStall() {
        synchronized (LOCK) {
            add(K_VOD_STALL, 1);
            sVodStall++;
        }
    }

    /** 点播缓冲 / 换源 / 直播重连 / 解码回退的卡顿原因计数。 */
    public static void recordStallReason(String reason) {
        if (reason == null || reason.isEmpty()) return;
        synchronized (LOCK) {
            int idx = reasonIndex(reason);
            String label = REASON_LABELS[idx];
            Long old = sReasons.get(label);
            sReasons.put(label, (old == null ? 0 : old) + 1);
            add(REASON_KEYS[idx], 1);
        }
    }

    /** 实际播放的清晰度与实际分辨率（例如 1080P 高码率 / 1920x1080）。 */
    public static void recordActualVideo(String quality, int width, int height) {
        synchronized (LOCK) {
            if (quality != null && !quality.isEmpty()) {
                sQuality = quality;
                Sp.put(K_LAST_QUALITY, quality);
            }
            if (width > 0 && height > 0) {
                String size = width + "x" + height;
                sSize = size;
                Sp.put(K_LAST_SIZE, size);
            }
        }
    }

    public static void addDroppedFrames(int droppedFrames) {
        if (droppedFrames <= 0) return;
        synchronized (LOCK) {
            add(K_DROPPED, droppedFrames);
            sDropped += droppedFrames;
        }
    }

    public static void recordNetworkChange() {
        synchronized (LOCK) {
            add(K_NET_CHANGE, 1);
            sNetChange++;
        }
    }

    public static void recordPrefetchDone() {
        synchronized (LOCK) {
            add(K_PREFETCH_DONE, 1);
            sPfDone++;
        }
    }

    public static void recordPrefetchHit() {
        synchronized (LOCK) {
            add(K_PREFETCH_HIT, 1);
            sPfHit++;
        }
    }

    public static void recordPrefetchFail() {
        synchronized (LOCK) {
            add(K_PREFETCH_FAIL, 1);
            sPfFail++;
        }
    }

    private static String fmtSec(long ms) {
        return String.format(Locale.US, "%.1f 秒", ms / 1000.0);
    }

    private static String qualityText(String quality, String size) {
        String q = quality == null ? "" : quality;
        String s = size == null ? "" : size;
        if (q.isEmpty() && s.isEmpty()) return "--";
        if (s.isEmpty()) return q;
        if (q.isEmpty()) return s;
        return q + " " + s;
    }

    public static String summary() {
        synchronized (LOCK) {
            long sessions = Sp.getLong(K_SESSIONS, 0);
            long ttffSum = Sp.getLong(K_TTFF_SUM, 0);
            long ttffCount = Sp.getLong(K_TTFF_COUNT, 0);
            long rebufCount = Sp.getLong(K_REBUFFER_COUNT, 0);
            long rebufMs = Sp.getLong(K_REBUFFER_MS, 0);
            long retry = Sp.getLong(K_RETRY, 0);
            long liveStall = Sp.getLong(K_LIVE_STALL, 0);
            long vodStall = Sp.getLong(K_VOD_STALL, 0);
            long dropped = Sp.getLong(K_DROPPED, 0);
            long netChange = Sp.getLong(K_NET_CHANGE, 0);
            long pfDone = Sp.getLong(K_PREFETCH_DONE, 0);
            long pfHit = Sp.getLong(K_PREFETCH_HIT, 0);
            long pfFail = Sp.getLong(K_PREFETCH_FAIL, 0);
            String lastQuality = Sp.get(K_LAST_QUALITY, "");
            String lastSize = Sp.get(K_LAST_SIZE, "");

            String avgStartup = ttffCount > 0
                    ? fmtSec(ttffSum / ttffCount)
                    : "--";
            String sessionStartup = sHasStartup ? fmtSec(sStartupMs) : "--";
            StringBuilder sb = new StringBuilder();
            sb.append("播放统计（仅本机）\n");
            sb.append("本次：起播 ").append(sessionStartup)
                    .append(" · 卡顿 ").append(sRebufCount).append(" 次");
            if (sRebufMs > 0) sb.append("（").append(fmtSec(sRebufMs)).append("）");
            sb.append(" · 丢帧 ").append(sDropped)
                    .append(" · 实播 ").append(qualityText(sQuality, sSize));
            sb.append("\n累计：播放 ").append(sessions).append(" 次 · 平均起播 ").append(avgStartup)
                    .append(" · 卡顿 ").append(rebufCount).append(" 次");
            if (rebufMs > 0) sb.append("（").append(fmtSec(rebufMs)).append("）");
            sb.append(" · 丢帧 ").append(dropped)
                    .append(" · 实播 ").append(qualityText(lastQuality, lastSize));
            sb.append("\n预取：完成 ").append(pfDone).append(" / 命中 ").append(pfHit).append(" / 失败 ")
                    .append(pfFail).append("（本次 ").append(sPfDone).append("/")
                    .append(sPfHit).append("/").append(sPfFail).append("）");
            sb.append("\n重试：换源 ").append(retry).append(" 次 · 直播卡死 ").append(liveStall)
                    .append(" 次 · 点播缓冲超时 ").append(vodStall).append(" 次 · 网络切换 ")
                    .append(netChange).append(" 次");
            sb.append("\n卡顿原因（本次/累计）：");
            boolean any = false;
            for (int i = 0; i < REASON_LABELS.length; i++) {
                long s = 0;
                Long v = sReasons.get(REASON_LABELS[i]);
                if (v != null) s = v;
                long c = Sp.getLong(REASON_KEYS[i], 0);
                if (s <= 0 && c <= 0) continue;
                if (any) sb.append("、");
                sb.append(REASON_LABELS[i]).append(" ").append(s).append("/").append(c);
                any = true;
            }
            if (!any) sb.append("无");
            return sb.toString();
        }
    }

    public static void reset() {
        synchronized (LOCK) {
            Sp.putLong(K_SESSIONS, 0);
            Sp.putLong(K_TTFF_SUM, 0);
            Sp.putLong(K_TTFF_COUNT, 0);
            Sp.putLong(K_REBUFFER_COUNT, 0);
            Sp.putLong(K_REBUFFER_MS, 0);
            Sp.putLong(K_RETRY, 0);
            Sp.putLong(K_LIVE_STALL, 0);
            Sp.putLong(K_VOD_STALL, 0);
            Sp.putLong(K_DROPPED, 0);
            Sp.putLong(K_NET_CHANGE, 0);
            Sp.putLong(K_PREFETCH_DONE, 0);
            Sp.putLong(K_PREFETCH_HIT, 0);
            Sp.putLong(K_PREFETCH_FAIL, 0);
            for (String key : REASON_KEYS) Sp.putLong(key, 0);
            Sp.put(K_LAST_QUALITY, "");
            Sp.put(K_LAST_SIZE, "");
            resetSession();
        }
    }
}