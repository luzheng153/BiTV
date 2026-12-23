package com.dsfish.bilitv.util;

import android.content.Context;
import android.text.TextUtils;

import com.dsfish.bilitv.BuildConfig;

import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 本地诊断信息：只记录最近一次接口错误、播放错误和播放源，不记录 Cookie / 账号信息。
 * 设置页「缓存 / 关于」里展示，方便电视端不方便接 ADB 时排查问题。
 */
public final class Diag {

    private static final String K_API_ERR = "diag_last_api_error";
    private static final String K_API_AT = "diag_last_api_at";
    private static final String K_PLAY_ERR = "diag_last_play_error";
    private static final String K_PLAY_ERR_AT = "diag_last_play_at";
    private static final String K_PLAY_SRC = "diag_last_play_source";
    private static final String K_PLAY_SRC_AT = "diag_last_play_source_at";

    private Diag() {
    }

    public static void recordApiError(String where, Throwable e) {
        if (e == null || isCanceled(e)) return;
        String msg = e.getMessage();
        if (TextUtils.isEmpty(msg)) msg = e.getClass().getSimpleName();
        record(K_API_ERR, K_API_AT, (where == null ? "接口" : where) + "：" + msg);
    }

    /** 切 Tab / 离开页面主动取消的请求不是真的接口错误，别污染诊断记录。 */
    private static boolean isCanceled(Throwable e) {
        Throwable t = e;
        int guard = 0;
        while (t != null && guard++ < 6) {
            if (t instanceof java.io.InterruptedIOException
                    || t instanceof java.util.concurrent.CancellationException
                    || t instanceof InterruptedException) {
                return true;
            }
            String msg = t.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.US);
                if (lower.contains("canceled") || lower.contains("cancelled")
                        || lower.contains("interrupted")) {
                    return true;
                }
            }
            t = t.getCause();
        }
        return false;
    }

    /** 从完整 URL 提取可读接口路径，去掉 host 和 query，避免记录敏感参数 */
    public static String apiLabel(String url) {
        try {
            String path = new URL(url).getPath();
            return "接口 " + (TextUtils.isEmpty(path) ? url : path);
        } catch (Exception e) {
            return "接口";
        }
    }

    public static void recordPlaySource(String source) {
        if (TextUtils.isEmpty(source)) return;
        Sp.put(K_PLAY_SRC, clip(source, 260));
        Sp.putLong(K_PLAY_SRC_AT, System.currentTimeMillis());
    }

    public static void recordPlayError(String error) {
        record(K_PLAY_ERR, K_PLAY_ERR_AT, error);
    }

    private static void record(String msgKey, String timeKey, String value) {
        if (TextUtils.isEmpty(value)) return;
        Sp.put(msgKey, clip(value, 260));
        Sp.putLong(timeKey, System.currentTimeMillis());
    }

    public static String summary(Context ctx) {
        StringBuilder sb = new StringBuilder();
        sb.append("版本：BiTV v").append(BuildConfig.VERSION_NAME)
                .append("（versionCode ").append(BuildConfig.VERSION_CODE).append("）")
                .append(BuildConfig.PREFER_HEVC ? " · HEVC 构建" : " · AVC 构建");
        sb.append("\n最近播放源：").append(entry(K_PLAY_SRC, K_PLAY_SRC_AT));
        sb.append("\n最近播放错误：").append(entry(K_PLAY_ERR, K_PLAY_ERR_AT));
        sb.append("\n最近接口错误：").append(entry(K_API_ERR, K_API_AT));
        return sb.toString();
    }

    private static String entry(String msgKey, String timeKey) {
        String msg = Sp.get(msgKey, "");
        if (TextUtils.isEmpty(msg)) return "暂无记录";
        long at = Sp.getLong(timeKey, 0);
        if (at <= 0) return msg;
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        return fmt.format(new Date(at)) + " · " + msg;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        String oneLine = s.replace('\n', ' ').replace('\r', ' ').trim();
        return oneLine.length() > max ? oneLine.substring(0, max) + "…" : oneLine;
    }
}