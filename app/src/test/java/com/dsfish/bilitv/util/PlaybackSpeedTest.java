package com.dsfish.bilitv.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class PlaybackSpeedTest {
    @Test
    public void matchesNearestPreset() {
        assertEquals(1, PlaybackSpeed.indexOf(1.0f));
        assertEquals(1, PlaybackSpeed.indexOf(0.97f));
        assertEquals(3, PlaybackSpeed.indexOf(1.48f));
        assertEquals(4, PlaybackSpeed.indexOf(1.9f));
        assertEquals(0, PlaybackSpeed.indexOf(0.7f));
    }

    @Test
    public void parsesStringsAndFallback() {
        assertEquals(2, PlaybackSpeed.indexOf("1.25"));
        assertEquals(1, PlaybackSpeed.indexOf("bad"));
        assertEquals(1, PlaybackSpeed.indexOf((String) null));
    }

    @Test
    public void outOfRangeFallsBackToDefault() {
        assertEquals(1.0f, PlaybackSpeed.valueAt(-1), 0.0001f);
        assertEquals(2.0f, PlaybackSpeed.valueAt(4), 0.0001f);
        assertEquals(1.0f, PlaybackSpeed.valueAt(99), 0.0001f);
        assertEquals(PlaybackSpeed.NAMES[1], PlaybackSpeed.labelAt(99));
    }
}