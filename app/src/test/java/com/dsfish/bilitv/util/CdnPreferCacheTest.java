package com.dsfish.bilitv.util;

import java.util.List;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CdnPreferCacheTest {

    @Test
    public void hostOfHandlesSchemePortAndUserInfo() {
        assertEquals("upos-sz-mirrorcos.bilivideo.com",
                CdnPreferCache.hostOf("https://upos-sz-mirrorcos.bilivideo.com:4483/upgcxcode/x/1.mp4?x=1"));
        assertEquals("127.0.0.1", CdnPreferCache.hostOf("http://user:pass@127.0.0.1:8080/a"));
        assertEquals("example.com", CdnPreferCache.hostOf("example.com/path"));
    }

    @Test
    public void hostKeyIgnoresOrderAndDuplicates() {
        List<String> a = java.util.Arrays.asList(
                "https://b.test/1.mp4", "https://a.test/2.mp4", "https://b.test/3.mp4");
        List<String> b = java.util.Arrays.asList(
                "https://a.test/9.mp4?sig=1", "https://b.test/8.mp4?sig=2");
        assertEquals(CdnPreferCache.hostKey(a), CdnPreferCache.hostKey(b));
        assertEquals("a.test,b.test", CdnPreferCache.hostKey(a));
    }

    @Test
    public void remembersHostAndMatchesNewSignedUrl() {
        CdnPreferCache cache = new CdnPreferCache(60_000L, 8);
        List<String> first = new java.util.ArrayList<>(java.util.Arrays.asList(
                "https://slow.test/1.mp4?sig=old", "https://fast.test/1.mp4?sig=old"));
        cache.rememberPreferred(first, "https://fast.test/1.mp4?sig=old", 1000L);

        // 同一组 host，签名 URL 变了：应该按 host 匹配，并把 fast 提到最前
        List<String> second = new java.util.ArrayList<>(java.util.Arrays.asList(
                "https://slow.test/1.mp4?sig=new", "https://fast.test/1.mp4?sig=new"));
        String picked = cache.takePreferred(second, 2000L);
        assertEquals("https://fast.test/1.mp4?sig=new", picked);
        assertEquals(picked, second.get(0));
    }

    @Test
    public void expiresAfterTtlAndClears() {
        CdnPreferCache cache = new CdnPreferCache(1000L, 8);
        List<String> urls = new java.util.ArrayList<>(java.util.Arrays.asList(
                "https://fast.test/a.mp4", "https://slow.test/a.mp4"));
        cache.rememberPreferred(urls, "https://fast.test/a.mp4", 1000L);
        assertTrue(cache.takePreferred(urls, 1500L) != null);
        assertNull(cache.takePreferred(urls, 3000L));

        cache.rememberPreferred(urls, "https://fast.test/a.mp4", 4000L);
        cache.clear();
        assertNull(cache.takePreferred(urls, 4100L));
        assertEquals(0, cache.size());
    }

    @Test
    public void evictsOldestBeyondMaxEntries() {
        CdnPreferCache cache = new CdnPreferCache(60_000L, 2);
        List<String> u1 = java.util.Arrays.asList("https://h1.test/a");
        List<String> u2 = java.util.Arrays.asList("https://h2.test/a");
        List<String> u3 = java.util.Arrays.asList("https://h3.test/a");
        cache.rememberPreferred(u1, "https://h1.test/a", 1L);
        cache.rememberPreferred(u2, "https://h2.test/a", 2L);
        cache.rememberPreferred(u3, "https://h3.test/a", 3L);
        assertEquals(2, cache.size());
        assertNull(cache.takePreferred(new java.util.ArrayList<>(u1), 10L));
        assertTrue(cache.takePreferred(new java.util.ArrayList<>(u2), 10L) != null);
        assertTrue(cache.takePreferred(new java.util.ArrayList<>(u3), 10L) != null);
    }

    @Test
    public void missingCandidateHostReturnsNull() {
        CdnPreferCache cache = new CdnPreferCache(60_000L, 8);
        List<String> urls = new java.util.ArrayList<>(java.util.Arrays.asList(
                "https://a.test/1.mp4", "https://b.test/1.mp4"));
        cache.rememberPreferred(urls, "https://a.test/1.mp4", 0L);
        List<String> other = new java.util.ArrayList<String>();
        other.add("https://c.test/1.mp4");
        other.add("https://d.test/1.mp4");
        assertNull(cache.takePreferred(other, 10L));
        assertEquals("https://c.test/1.mp4", other.get(0));
    }
}