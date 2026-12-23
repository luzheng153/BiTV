package com.dsfish.bilitv.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SubtitleTimelineTest {
    private static final long[] STARTS = {0, 1000, 5000, 9000};
    private static final long[] ENDS = {800, 4500, 6500, 10000};

    @Test
    public void findsCurrentCue() {
        assertEquals(-1, SubtitleTimeline.find(-1, STARTS, ENDS));
        assertEquals(0, SubtitleTimeline.find(0, STARTS, ENDS));
        assertEquals(0, SubtitleTimeline.find(799, STARTS, ENDS));
        assertEquals(-1, SubtitleTimeline.find(800, STARTS, ENDS));
        assertEquals(1, SubtitleTimeline.find(1000, STARTS, ENDS));
        assertEquals(1, SubtitleTimeline.find(4499, STARTS, ENDS));
        assertEquals(-1, SubtitleTimeline.find(4500, STARTS, ENDS));
        assertEquals(2, SubtitleTimeline.find(5000, STARTS, ENDS));
        assertEquals(3, SubtitleTimeline.find(9999, STARTS, ENDS));
        assertEquals(-1, SubtitleTimeline.find(10000, STARTS, ENDS));
    }

    @Test
    public void handlesEmptyOrMalformedInput() {
        assertEquals(-1, SubtitleTimeline.find(0, null, null));
        assertEquals(-1, SubtitleTimeline.find(0, new long[0], new long[0]));
        assertEquals(-1, SubtitleTimeline.find(0, new long[]{1}, new long[]{1, 2}));
    }
}