package com.dsfish.bilitv.util;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * CDN 优选结果缓存（纯 Java，可单测）：
 * 以候选 URL 的 host 集合为 key，记住上次探测最快的地址；TTL 内再次取流时把同 host 的
 * 当前地址提到最前（B 站直链每次签名都会变，所以优先按 host 匹配）。
 */
public final class CdnPreferCache {

    public static final long DEFAULT_TTL_MS = 10 * 60 * 1000L;
    public static final int DEFAULT_MAX_ENTRIES = 8;

    private final long ttlMs;
    private final int maxEntries;
    private final LinkedHashMap<String, PrefEntry> cache;

    private static final class PrefEntry {
        final String url;
        final long expireAt;

        PrefEntry(String url, long expireAt) {
            this.url = url;
            this.expireAt = expireAt;
        }
    }

    public CdnPreferCache() {
        this(DEFAULT_TTL_MS, DEFAULT_MAX_ENTRIES);
    }

    public CdnPreferCache(long ttlMs, int maxEntries) {
        this.ttlMs = ttlMs;
        this.maxEntries = Math.max(1, maxEntries);
        this.cache = new LinkedHashMap<String, PrefEntry>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(java.util.Map.Entry<String, PrefEntry> eldest) {
                return size() > CdnPreferCache.this.maxEntries;
            }
        };
    }

    /** 候选 URL 的 host 集合（顺序无关）；取不到 host 时用原 URL 兜底。 */
    public static String hostKey(List<String> urls) {
        if (urls == null || urls.isEmpty()) return "";
        TreeSet<String> hosts = new TreeSet<>();
        for (String u : urls) {
            if (u == null || u.isEmpty()) continue;
            String h = hostOf(u);
            hosts.add(h.isEmpty() ? u : h);
        }
        return join(hosts);
    }

    /** 从 URL 中解析 host（不依赖 Android Uri，纯 Java 可测）。 */
    public static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        int scheme = url.indexOf("://");
        int start = scheme >= 0 ? scheme + 3 : 0;
        int slash = url.indexOf('/', start);
        String authority = slash >= 0 ? url.substring(start, slash) : url.substring(start);
        int at = authority.lastIndexOf('@');
        if (at >= 0) authority = authority.substring(at + 1);
        if (authority.startsWith("[")) {
            int close = authority.indexOf(']');
            return close > 0 ? authority.substring(0, close + 1) : authority;
        }
        int colon = authority.indexOf(':');
        if (colon >= 0) authority = authority.substring(0, colon);
        return authority;
    }

    private static String join(TreeSet<String> hosts) {
        StringBuilder sb = new StringBuilder();
        for (String h : hosts) {
            if (sb.length() > 0) sb.append(',');
            sb.append(h);
        }
        return sb.toString();
    }

    /** 命中缓存且候选列表仍包含该 host 时，把对应 URL 提到最前并返回；否则返回 null。 */
    public synchronized String takePreferred(List<String> urls, long now) {
        String key = hostKey(urls);
        if (key.isEmpty()) return null;
        PrefEntry e = cache.get(key);
        if (e == null) return null;
        if (e.expireAt <= now) {
            cache.remove(key);
            return null;
        }
        for (String u : urls) {
            if (e.url.equals(u)) {
                moveToFront(urls, u);
                return u;
            }
        }
        String wantHost = hostOf(e.url);
        for (String u : urls) {
            if (wantHost.equals(hostOf(u))) {
                moveToFront(urls, u);
                return u;
            }
        }
        return null;
    }

    public synchronized void rememberPreferred(List<String> urls, String winnerUrl, long now) {
        if (winnerUrl == null || winnerUrl.isEmpty()) return;
        String key = hostKey(urls);
        if (key.isEmpty()) return;
        cache.put(key, new PrefEntry(winnerUrl, now + ttlMs));
    }

    public synchronized void clear() {
        cache.clear();
    }

    public synchronized int size() {
        return cache.size();
    }

    private static void moveToFront(List<String> list, String first) {
        if (list == null || list.size() < 2 || first == null || first.isEmpty()) return;
        int idx = list.indexOf(first);
        if (idx > 0) {
            list.remove(idx);
            list.add(0, first);
        }
    }
}