package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;

public class PlaybackSourceResolverTest {

    private static PlaybackSourceResolver.Request videoReq(String bvid, long cid, int qn,
                                                          int codec, boolean dolby) {
        return new PlaybackSourceResolver.Request(false, false, bvid, 0, 0, cid,
                qn, codec, dolby, null, new HashSet<String>());
    }

    @Test
    public void cacheKeyEmptyForNullAndLive() {
        assertEquals("", PlaybackSourceResolver.cacheKey(null));
        PlaybackSourceResolver.Request live = new PlaybackSourceResolver.Request(
                true, false, "", 123L, 0, 0, 80, 7, false, null, new HashSet<String>());
        assertEquals("", PlaybackSourceResolver.cacheKey(live));
    }

    @Test
    public void cacheKeyEncodesAllRequestParameters() {
        PlaybackSourceResolver.Request a = videoReq("BV1xx", 456L, 80, 7, false);
        assertEquals("V|ep=0|bv=BV1xx|cid=456|qn=80|codec=7|dolby=0",
                PlaybackSourceResolver.cacheKey(a));

        PlaybackSourceResolver.Request b = videoReq("BV1xx", 456L, 116, 7, false);
        assertNotEquals(PlaybackSourceResolver.cacheKey(a), PlaybackSourceResolver.cacheKey(b));

        PlaybackSourceResolver.Request c = videoReq("BV1xx", 456L, 80, 12, false);
        assertNotEquals(PlaybackSourceResolver.cacheKey(a), PlaybackSourceResolver.cacheKey(c));

        PlaybackSourceResolver.Request d = videoReq("BV1xx", 456L, 80, 7, true);
        assertNotEquals(PlaybackSourceResolver.cacheKey(a), PlaybackSourceResolver.cacheKey(d));

        PlaybackSourceResolver.Request pgc = new PlaybackSourceResolver.Request(
                false, true, "", 0, 789L, 0, 112, 12, true, null, new HashSet<String>());
        assertEquals("P|ep=789|bv=|cid=0|qn=112|codec=12|dolby=1",
                PlaybackSourceResolver.cacheKey(pgc));
    }

    @Test
    public void nullBvidDoesNotProduceLiteralNull() {
        PlaybackSourceResolver.Request req = videoReq(null, 0, 80, 7, false);
        assertEquals("V|ep=0|bv=|cid=0|qn=80|codec=7|dolby=0",
                PlaybackSourceResolver.cacheKey(req));
    }

    @Test
    public void nextCandReturnsNullForNullOrEmpty() {
        assertNull(PlaybackSourceResolver.nextCand(null, 0));
        assertNull(PlaybackSourceResolver.nextCand(Collections.<String>emptyList(), 3));
    }

    @Test
    public void nextCandWrapsBothDirections() {
        ArrayList<String> list = new ArrayList<>(Arrays.asList("a", "b", "c"));
        assertEquals("a", PlaybackSourceResolver.nextCand(list, 0));
        assertEquals("b", PlaybackSourceResolver.nextCand(list, 1));
        assertEquals("a", PlaybackSourceResolver.nextCand(list, 3));
        assertEquals("c", PlaybackSourceResolver.nextCand(list, -1));
        assertEquals("b", PlaybackSourceResolver.nextCand(list, -5));
    }
}