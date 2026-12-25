package com.dsfish.bilitv;

import android.util.Log;

/**
 * 统一日志门面：Debug 构建输出全部级别；Release 构建静默 verbose/debug/info，
 * 保留 warn 与 error（warn 用于线上定位失败原因），verbose/debug/info 由 proguard 规则在 R8 中移除。
 */
public final class AppLog {

    private AppLog() {
    }

    public static int v(String tag, String msg) {
        return BuildConfig.DEBUG ? Log.v(tag, msg) : 0;
    }

    public static int d(String tag, String msg) {
        return BuildConfig.DEBUG ? Log.d(tag, msg) : 0;
    }

    public static int i(String tag, String msg) {
        return BuildConfig.DEBUG ? Log.i(tag, msg) : 0;
    }

    public static int w(String tag, String msg) {
        return Log.w(tag, msg);
    }

    public static int w(String tag, String msg, Throwable tr) {
        return Log.w(tag, msg, tr);
    }

    public static int e(String tag, String msg) {
        return Log.e(tag, msg);
    }

    public static int e(String tag, String msg, Throwable tr) {
        return Log.e(tag, msg, tr);
    }
}