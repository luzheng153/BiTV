package com.dsfish.bilitv.util;

import android.content.SharedPreferences;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CdnSettingsTest {

    private SharedPreferences prefs;

    @Before
    public void setUp() throws Exception {
        prefs = TestPrefs.install();
    }

    @After
    public void tearDown() throws Exception {
        TestPrefs.clear();
    }

    @Test
    public void freshInstallDefaultsTo08h() {
        assertEquals(2, CdnSettings.DEFAULT_INDEX);
        assertEquals(2, CdnSettings.index());
        assertEquals(CdnSettings.HOSTS[2], CdnSettings.host());
        assertTrue(CdnSettings.host().contains("08h"));
        assertFalse(prefs.contains(CdnSettings.K_CDN));
        assertEquals(1L, prefs.getLong(CdnSettings.K_MIGRATED, 0));
        assertEquals(1L, prefs.getLong(CdnSettings.K_DEFAULT_V401, 0));
    }

    @Test
    public void oldPersistedAliyunDefaultMigratesTo08h() {
        prefs.edit().putLong(CdnSettings.K_MIGRATED, 1).putLong(CdnSettings.K_CDN, 0).commit();
        assertEquals(2, CdnSettings.index());
        assertEquals(2L, prefs.getLong(CdnSettings.K_CDN, -1));
        assertEquals(1L, prefs.getLong(CdnSettings.K_DEFAULT_V401, 0));
    }

    @Test
    public void explicitlySelectedOtherLineIsPreserved() {
        prefs.edit().putLong(CdnSettings.K_MIGRATED, 1).putLong(CdnSettings.K_CDN, 4).commit();
        assertEquals(4, CdnSettings.index());
        assertEquals(4L, prefs.getLong(CdnSettings.K_CDN, -1));
        assertEquals(1L, prefs.getLong(CdnSettings.K_DEFAULT_V401, 0));
    }

    @Test
    public void oldFourItemTencentMigratesToCosIndex() {
        prefs.edit().putLong(CdnSettings.K_CDN, 1).commit();
        assertEquals(4, CdnSettings.index());
        assertEquals(4L, prefs.getLong(CdnSettings.K_CDN, -1));
        assertEquals(1L, prefs.getLong(CdnSettings.K_MIGRATED, 0));
    }

    @Test
    public void oldFourItemAliyunFallsThroughToNewDefault() {
        prefs.edit().putLong(CdnSettings.K_CDN, 0).commit();
        assertEquals(2, CdnSettings.index());
        assertEquals(2L, prefs.getLong(CdnSettings.K_CDN, -1));
    }

    @Test
    public void manualAliyunSelectionAfterMigrationSticks() {
        CdnSettings.index(); // run one-time migrations
        CdnSettings.save(0);
        assertEquals(0, CdnSettings.index());
        assertEquals(CdnSettings.HOSTS[0], CdnSettings.host());
    }

    @Test
    public void invalidStoredOrSavedIndexFallsBackToDefault() {
        prefs.edit().putLong(CdnSettings.K_MIGRATED, 1)
                .putLong(CdnSettings.K_DEFAULT_V401, 1)
                .putLong(CdnSettings.K_CDN, 99).commit();
        assertEquals(2, CdnSettings.index());
        CdnSettings.save(99);
        assertEquals(2, CdnSettings.index());
    }
}