package com.dsfish.bilitv.util;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局偏好：Cookie、buvid、wbi key 缓存 */
public class Sp {
    private static SharedPreferences sp;

    public static void init(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("bilitv", Context.MODE_PRIVATE);
    }

    public static String get(String k, String def) {
        return sp == null ? def : sp.getString(k, def);
    }

    public static void put(String k, String v) {
        if (sp != null) sp.edit().putString(k, v).apply();
    }

    /**
     * 同步落盘。只有「崩溃标记」这种断电/被杀也必须存下来的键才用它：
     * apply() 是异步写，进程被杀时可能还没写进去。
     */
    public static void putSync(String k, String v) {
        if (sp != null) sp.edit().putString(k, v).commit();
    }

    /** 同步落盘（迁移标记这类「只该写一次」的键） */
    public static void putSyncLong(String k, long v) {
        if (sp != null) sp.edit().putLong(k, v).commit();
    }

    public static long getLong(String k, long def) {
        return sp == null ? def : sp.getLong(k, def);
    }

    public static void putLong(String k, long v) {
        if (sp != null) sp.edit().putLong(k, v).apply();
    }

    public static boolean getBool(String k, boolean def) {
        return sp == null ? def : sp.getBoolean(k, def);
    }

    public static void putBool(String k, boolean v) {
        if (sp != null) sp.edit().putBoolean(k, v).apply();
    }

    public static void clearLogin() {
        if (sp != null) {
            sp.edit().remove("cookie").remove("uid").remove("uname").remove("face").apply();
        }
    }

    public static boolean isLogin() {
        String c = get("cookie", "");
        return c.contains("SESSDATA");
    }
}
