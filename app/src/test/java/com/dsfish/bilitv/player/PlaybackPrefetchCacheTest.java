package com.dsfish.bilitv.player;

import org.junit.After;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class PlaybackPrefetchCacheTest {

    @After
    public void tearDown() {
        PlaybackPrefetchCache.clear();
    }

    private static PlaybackSource source(String url) {
        PlaybackSource s = new PlaybackSource();
        s.url = url;
        return s;
    }

    @Test
    public void putAndTakeOnce() {
        PlaybackSource s = source("https://cdn.test/a.m3u8");
        PlaybackPrefetchCache.putAt("k1", s, 1000L);
        assertTrue(PlaybackPrefetchCache.containsAt("k1", 1001L));
        assertSame(s, PlaybackPrefetchCache.takeAt("k1", 1002L));
        // 命中后立即删除：同一份预取只能用一次
        assertFalse(PlaybackPrefetchCache.containsAt("k1", 1003L));
        assertNull(PlaybackPrefetchCache.takeAt("k1", 1004L));
    }

    @Test
    public void expiresAfterTtl() {
        PlaybackSource s = source("https://cdn.test/b.m3u8");
        PlaybackPrefetchCache.putAt("k2", s, 0L);
        long ttl = 30 * 60 * 1000L;
        assertTrue(PlaybackPrefetchCache.containsAt("k2", ttl - 1));
        assertFalse(PlaybackPrefetchCache.containsAt("k2", ttl));
        assertNull(PlaybackPrefetchCache.takeAt("k2", ttl + 1));
    }

    @Test
    public void ignoresInvalidKeyOrSource() {
        PlaybackPrefetchCache.putAt(null, source("u"), 0L);
        PlaybackPrefetchCache.putAt("k3", null, 0L);
        assertFalse(PlaybackPrefetchCache.containsAt(null, 0L));
        assertFalse(PlaybackPrefetchCache.containsAt("k3", 0L));
        assertNull(PlaybackPrefetchCache.takeAt(null, 0L));
    }

    @Test
    public void evictsWhenOverMaxEntries() {
        for (int i = 0; i < 6; i++) {
            PlaybackPrefetchCache.putAt("k" + i, source("https://cdn.test/" + i), 1000L + i);
        }
        // MAX_ENTRIES = 4，最早的两条被淘汰
        assertFalse(PlaybackPrefetchCache.containsAt("k0", 2000L));
        assertFalse(PlaybackPrefetchCache.containsAt("k1", 2000L));
        assertNotNull(PlaybackPrefetchCache.takeAt("k5", 2000L));
    }

    @Test
    public void clearRemovesAll() {
        PlaybackPrefetchCache.putAt("kz", source("https://cdn.test/z"), 1000L);
        PlaybackPrefetchCache.clear();
        assertFalse(PlaybackPrefetchCache.containsAt("kz", 1001L));
    }
}