package com.dsfish.bilitv.player;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 播放地址预取缓存：只存已经解析好的直链与选轨结果（不包含解码器 / 播放器实例，也不预下载媒体流）。
 * 跨 PlayerActivity 存活，所以番剧回到详情页再选下一集时也能命中。
 */
final class PlaybackPrefetchCache {

    /** B 站直链有效期通常约 2 小时；本地缓存保守取 30 分钟，过期自动丢弃。 */
    private static final long TTL_MS = 30 * 60 * 1000L;
    private static final int MAX_ENTRIES = 4;

    private static final class LruCache extends LinkedHashMap<String, Item> {
        LruCache() {
            super(8, 0.75f, true);
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Item> eldest) {
            return size() > MAX_ENTRIES;
        }
    }

    private static final LruCache CACHE = new LruCache();

    private static final class Item {
        final PlaybackSource source;
        final long expireAt;

        Item(PlaybackSource source, long expireAt) {
            this.source = source;
            this.expireAt = expireAt;
        }
    }

    private PlaybackPrefetchCache() {
    }

    static synchronized boolean contains(String key) {
        return containsAt(key, System.currentTimeMillis());
    }

    static synchronized void put(String key, PlaybackSource source) {
        putAt(key, source, System.currentTimeMillis());
    }

    /** 取走一次（命中后立即删除）：切集只用一次，失败重试会重新向接口取最新地址。 */
    static synchronized PlaybackSource take(String key) {
        return takeAt(key, System.currentTimeMillis());
    }

    // 下面三个带时间参数的重载只用于纯逻辑单测（注入“当前时间”）
    static synchronized boolean containsAt(String key, long now) {
        if (key == null) return false;
        return getValid(key, now) != null;
    }

    static synchronized void putAt(String key, PlaybackSource source, long now) {
        if (key == null || source == null) return;
        CACHE.put(key, new Item(source, now + TTL_MS));
    }

    static synchronized PlaybackSource takeAt(String key, long now) {
        if (key == null) return null;
        Item e = getValid(key, now);
        CACHE.remove(key);
        return e == null ? null : e.source;
    }

    private static Item getValid(String key, long now) {
        Item e = CACHE.get(key);
        if (e == null) return null;
        if (e.expireAt <= now) {
            CACHE.remove(key);
            return null;
        }
        return e;
    }

    static synchronized void clear() {
        CACHE.clear();
    }
}