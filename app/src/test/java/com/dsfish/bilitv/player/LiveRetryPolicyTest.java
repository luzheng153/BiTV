package com.dsfish.bilitv.player;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LiveRetryPolicyTest {

    @Test
    public void backoffDoublesAndCaps() {
        LiveRetryPolicy p = new LiveRetryPolicy();
        assertEquals(800L, p.nextDelayMs());
        assertEquals(1600L, p.nextDelayMs());
        assertEquals(3200L, p.nextDelayMs());
        assertEquals(6400L, p.nextDelayMs());
        assertEquals(8000L, p.nextDelayMs());
        assertEquals(8000L, p.nextDelayMs());
    }

    @Test
    public void maxThreeReloads() {
        LiveRetryPolicy p = new LiveRetryPolicy();
        assertTrue(p.canReload());
        p.onReload();
        p.onReload();
        p.onReload();
        assertEquals(3, p.reloadCount());
        assertFalse(p.canReload());
    }

    @Test
    public void resetRestoresRearmAndBackoff() {
        LiveRetryPolicy p = new LiveRetryPolicy();
        p.onReload();
        p.onReload();
        p.onReload();
        assertFalse(p.canReload());
        assertEquals(800L, p.nextDelayMs());
        assertEquals(1600L, p.nextDelayMs());
        p.resetFailures();
        assertEquals(800L, p.nextDelayMs());
        assertFalse(p.canReload());
        p.reset();
        assertTrue(p.canReload());
        assertEquals(0, p.reloadCount());
        assertEquals(800L, p.nextDelayMs());
    }
}