package com.dsfish.bilitv;

import android.util.Log;

/**
 * 统一日志门面：Debug 构建照常输出，Release 构建静默 info/warn，
 * 只保留 error 便于线上排查真正失败；配合 proguard 规则可在 R8 中移除调用。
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
        return BuildConfig.DEBUG ? Log.w(tag, msg) : 0;
    }

    public static int w(String tag, String msg, Throwable tr) {
        return BuildConfig.DEBUG ? Log.w(tag, msg, tr) : 0;
    }

    public static int e(String tag, String msg) {
        return Log.e(tag, msg);
    }

    public static int e(String tag, String msg, Throwable tr) {
        return Log.e(tag, msg, tr);
    }
}