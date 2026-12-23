package com.dsfish.bilitv.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HistoryProgressTest {

    @Test
    public void normalProgressResumesAtLastPosition() {
        assertFalse(HistoryProgress.isFinished(600, 120));
        assertEquals(120_000L, HistoryProgress.resumeMs(600, 120));
    }

    @Test
    public void lastFiveSecondsCountsAsFinished() {
        assertTrue(HistoryProgress.isFinished(600, 595));
        assertEquals(0L, HistoryProgress.resumeMs(600, 595));
    }

    @Test
    public void ninetyEightPercentCountsAsFinished() {
        assertTrue(HistoryProgress.isFinished(1000, 980));
        assertEquals(0L, HistoryProgress.resumeMs(1000, 980));
        assertFalse(HistoryProgress.isFinished(1000, 970));
        assertEquals(970_000L, HistoryProgress.resumeMs(1000, 970));
    }

    @Test
    public void lastFiveSecondsAlsoWinsForShortVideos() {
        assertTrue(HistoryProgress.isFinished(100, 95));
        assertTrue(HistoryProgress.isFinished(100, 96));
        assertFalse(HistoryProgress.isFinished(100, 94));
    }

    @Test
    public void missingDurationOrProgressIsNotFinished() {
        assertFalse(HistoryProgress.isFinished(0, 100));
        assertFalse(HistoryProgress.isFinished(600, 0));
        assertEquals(100_000L, HistoryProgress.resumeMs(0, 100));
        assertEquals(0L, HistoryProgress.resumeMs(600, 0));
    }

    @Test
    public void negativeProgressClampsToZero() {
        assertEquals(0L, HistoryProgress.resumeMs(600, -20));
    }
}