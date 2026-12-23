package com.dsfish.bilitv.util;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class RecommendSettingsTest {

    @Before
    public void setUp() throws Exception {
        TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void defaultsToDesktopWithoutStoredValue() {
        assertEquals(2, RecommendSettings.DEFAULT_INDEX);
        assertEquals(2, RecommendSettings.index());
        assertTrue(RecommendSettings.NAMES[RecommendSettings.index()].contains("桌面端"));
        assertTrue(RecommendSettings.summary().contains("桌面端"));
    }

    @Test
    public void savesAndReadsEachSource() {
        RecommendSettings.save(0);
        assertEquals(0, RecommendSettings.index());
        RecommendSettings.save(1);
        assertEquals(1, RecommendSettings.index());
        RecommendSettings.save(2);
        assertEquals(2, RecommendSettings.index());
    }

    @Test
    public void outOfRangeSaveFallsBackToDefault() {
        RecommendSettings.save(99);
        assertEquals(2, RecommendSettings.index());
        RecommendSettings.save(-1);
        assertEquals(2, RecommendSettings.index());
    }

    @Test
    public void outOfRangeStoredValueFallsBackToDefault() {
        Sp.putLong(RecommendSettings.K_RCMD_SOURCE, 99);
        assertEquals(2, RecommendSettings.index());
    }
}