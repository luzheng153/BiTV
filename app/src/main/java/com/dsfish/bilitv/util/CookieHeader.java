package com.dsfish.bilitv.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * 登录 Cookie 的解析、合并与过期判断（纯 Java，无 Android 依赖，便于单元测试）。
 *
 * 约定：只持久化 B 站登录相关字段；服务端下发空值 / deleted / Max-Age=0 / 已过期时，
 * 视为要求删除该 Cookie，不能原样写回本地。
 */
public final class CookieHeader {

    /** 需要落盘的字段（与旧版 Http.saveCookies 一致） */
    private static final String[] TRACKED = {"SESSDATA", "bili_jct", "DedeUserID", "sid", "buvid3"};

    private CookieHeader() {
    }

    /** 取某个 Cookie 的值；不存在返回空串。 */
    public static String value(String cookies, String name) {
        if (cookies == null || name == null || cookies.isEmpty()) return "";
        for (String c : cookies.split(";")) {
            String t = c.trim();
            if (t.startsWith(name + "=")) return t.substring(name.length() + 1).trim();
        }
        return "";
    }

    /** 是否持有有效的 SESSDATA（非空且不是 deleted）。 */
    public static boolean hasValidSession(String cookies) {
        String v = value(cookies, "SESSDATA");
        return !v.isEmpty() && !"deleted".equalsIgnoreCase(v);
    }

    /**
     * 把一次响应的 Set-Cookie 合并进已保存的 Cookie 串。
     *
     * @param saved           本地已保存的 Cookie 串
     * @param setCookieHeaders 响应头 Set-Cookie 列表
     * @param nowMs           当前时间，用于判断 Expires 是否已过期
     * @return 合并后的 Cookie 串（不修改入参）
     */
    public static String merge(String saved, List<String> setCookieHeaders, long nowMs) {
        String out = saved == null ? "" : saved;
        if (setCookieHeaders == null || setCookieHeaders.isEmpty()) return out;
        for (String h : setCookieHeaders) {
            if (h == null) continue;
            String[] parts = h.split(";");
            if (parts.length == 0) continue;
            String pair = parts[0].trim();
            int eq = pair.indexOf('=');
            if (eq <= 0) continue;
            String name = pair.substring(0, eq).trim();
            if (!isTracked(name)) continue;
            String val = pair.substring(eq + 1).trim();
            out = remove(out, name);
            boolean drop = val.isEmpty() || "deleted".equalsIgnoreCase(val) || isExpired(parts, nowMs);
            if (!drop) {
                out = out.isEmpty() ? name + "=" + val : out + "; " + name + "=" + val;
            }
        }
        return out;
    }

    /** 从 Cookie 串里移除某个字段（保持其余字段原顺序）。 */
    public static String remove(String cookies, String name) {
        if (cookies == null || cookies.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String c : cookies.split(";")) {
            String t = c.trim();
            if (t.isEmpty() || t.startsWith(name + "=")) continue;
            if (sb.length() > 0) sb.append("; ");
            sb.append(t);
        }
        return sb.toString();
    }

    private static boolean isTracked(String name) {
        for (String n : TRACKED) {
            if (n.equals(name)) return true;
        }
        return false;
    }

    private static boolean isExpired(String[] parts, long nowMs) {
        for (int i = 1; i < parts.length; i++) {
            String attr = parts[i].trim();
            int eq = attr.indexOf('=');
            if (eq <= 0) continue;
            String k = attr.substring(0, eq).trim().toLowerCase(Locale.US);
            String v = attr.substring(eq + 1).trim();
            if ("max-age".equals(k)) {
                try {
                    if (Long.parseLong(v) <= 0) return true;
                } catch (NumberFormatException ignored) {
                }
            } else if ("expires".equals(k)) {
                long at = parseHttpDate(v);
                if (at > 0 && at <= nowMs) return true;
            }
        }
        return false;
    }

    private static long parseHttpDate(String v) {
        if (v == null || v.isEmpty()) return 0;
        try {
            SimpleDateFormat fmt = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US);
            fmt.setTimeZone(TimeZone.getTimeZone("GMT"));
            Date d = fmt.parse(v);
            return d == null ? 0 : d.getTime();
        } catch (Exception e) {
            return 0;
        }
    }
}