package com.dsfish.bilitv.util;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class LiveStreamRulesTest {

    @Test
    public void mapsSupportedProtocolAndFormat() {
        assertEquals(LiveStreamRules.KIND_HLS_TS, LiveStreamRules.streamKind("http_hls", "ts"));
        assertEquals(LiveStreamRules.KIND_HLS_FMP4, LiveStreamRules.streamKind("http_hls", "fmp4"));
        assertEquals(LiveStreamRules.KIND_FLV, LiveStreamRules.streamKind("http_stream", "flv"));
    }

    @Test
    public void rejectsUnsupportedOrUnknownStream() {
        assertNull(LiveStreamRules.streamKind("http_hls", "flv"));
        assertNull(LiveStreamRules.streamKind("http_stream", "ts"));
        assertNull(LiveStreamRules.streamKind("http_hls", "av1"));
        assertNull(LiveStreamRules.streamKind(null, "ts"));
        assertNull(LiveStreamRules.streamKind("", ""));
    }

    @Test
    public void codecOrderFollowsPreferenceWithFallback() {
        assertArrayEquals(new String[]{"avc", "hevc"}, LiveStreamRules.codecOrder(7));
        assertArrayEquals(new String[]{"hevc", "avc"}, LiveStreamRules.codecOrder(12));
        assertArrayEquals(new String[]{"avc", "hevc"}, LiveStreamRules.codecOrder(0));
    }

    @Test
    public void fullUrlConcatenatesHostBaseAndExtra() {
        assertEquals("https://cn-gotcha01.bilivideo.com/live-bvc/123.m3u8?expires=1&sign=abc",
                LiveStreamRules.fullUrl("https://cn-gotcha01.bilivideo.com",
                        "/live-bvc/123.m3u8", "?expires=1&sign=abc"));
        assertEquals("https://host/a.m3u8", LiveStreamRules.fullUrl("https://host", "/a.m3u8", null));
    }

    @Test
    public void fullUrlReturnsNullWhenHostOrBaseMissing() {
        assertNull(LiveStreamRules.fullUrl("", "/a.m3u8", "?x=1"));
        assertNull(LiveStreamRules.fullUrl("https://host", "", "?x=1"));
    }
}