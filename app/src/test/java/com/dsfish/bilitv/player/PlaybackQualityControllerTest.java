package com.dsfish.bilitv.player;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PlaybackQualityControllerTest {

    @Test
    public void defaultsBeforeAnyPlayback() {
        PlaybackQualityController q = new PlaybackQualityController(7);
        assertEquals(PlayerQuality.DEFAULT_VIDEO_QN, q.requestQn(false));
        assertEquals(PlayerQuality.LIVE_QNS[0], q.requestQn(true));
        assertEquals(7, q.requestCodec());
        assertFalse(q.lowerOneQn(false));
        assertFalse(q.lowerOneQn(true));
    }

    @Test
    public void videoPlaybackFiltersAboveLimitAndSortsDescending() {
        PlaybackQualityController q = new PlaybackQualityController(7);
        q.applyVideoPlayback(80, 12, "FLAC", Arrays.asList(116, 80, 32, 16, 80, 200));
        assertEquals(Arrays.asList(116, 80, 32, 16), q.getVideoQns());
        assertEquals(1, q.getQnIndex());
        assertEquals(80, q.getCurrentVideoQn());
        assertEquals(12, q.getCurrentCodec());
        assertEquals("FLAC", q.getCurrentAudioCodec());
        assertTrue(q.lowerOneQn(false));
        assertEquals(32, q.requestQn(false));
        assertTrue(q.lowerOneQn(false));
        assertEquals(16, q.requestQn(false));
        assertFalse(q.lowerOneQn(false));
    }

    @Test
    public void emptyAcceptFallsBackToDefaultLadder() {
        PlaybackQualityController q = new PlaybackQualityController(7);
        q.applyVideoPlayback(64, 7, null, Collections.<Integer>emptyList());
        assertEquals("AAC", q.getCurrentAudioCodec());
        assertEquals(Arrays.asList(PlayerQuality.DEFAULT_VIDEO_QN, 80, 64, 32, 16), q.getVideoQns());
        assertEquals(2, q.getQnIndex());
    }

    @Test
    public void codecOverrideAndResetKeepSessionBehavior() {
        PlaybackQualityController q = new PlaybackQualityController(7);
        q.applyVideoPlayback(80, 12, "AAC", Arrays.asList(80, 32));
        q.setReloadCodecOverride(12);
        assertEquals(12, q.requestCodec());
        q.setReloadCodecOverride(0);
        assertEquals(7, q.requestCodec());
        q.setCodecPref(12);
        assertEquals(12, q.requestCodec());
        q.setNoDolby(true);
        assertTrue(q.hasSessionAudioOverride());
        q.resetForNewItem();
        assertFalse(q.isNoDolby());
        assertEquals(PlayerQuality.DEFAULT_VIDEO_QN, q.getCurrentVideoQn());
        assertTrue(q.getVideoQns().isEmpty());
        assertEquals(0, q.getQnIndex());
        assertEquals(12, q.requestCodec());
    }

    @Test
    public void livePlaybackRecordsCodecAndAudioWithoutTouchingVideoQn() {
        PlaybackQualityController q = new PlaybackQualityController(7);
        q.applyLivePlayback(12, null);
        assertEquals(12, q.getCurrentCodec());
        assertEquals("AAC", q.getCurrentAudioCodec());
        assertEquals(PlayerQuality.DEFAULT_VIDEO_QN, q.getCurrentVideoQn());
    }
}