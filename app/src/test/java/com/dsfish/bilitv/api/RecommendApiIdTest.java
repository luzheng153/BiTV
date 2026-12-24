package com.dsfish.bilitv.api;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class RecommendApiIdTest {

    @Test
    public void bv2avMatchesKnownPairs() {
        assertEquals(170001L, RecommendApi.bv2av("BV17x411w7KC"));
        assertEquals(2L, RecommendApi.bv2av("BV1xx411c7mD"));
        assertEquals(79677524L, RecommendApi.bv2av("BV1uJ411r7hL"));
        assertEquals(116871982483221L, RecommendApi.bv2av("BV1XBTQ6XE7F"));
    }

    @Test
    public void av2bvRoundTrips() {
        long[] aids = {2L, 170001L, 79677524L, 116871982483221L};
        for (long aid : aids) {
            String bvid = RecommendApi.av2bv(aid);
            assertEquals(aid, RecommendApi.bv2av(bvid));
        }
    }

    @Test
    public void invalidBvReturnsZero() {
        assertEquals(0L, RecommendApi.bv2av(null));
        assertEquals(0L, RecommendApi.bv2av(""));
        assertEquals(0L, RecommendApi.bv2av("av170001"));
        assertEquals(0L, RecommendApi.bv2av("BV17x411w7K!"));
        assertEquals(0L, RecommendApi.bv2av("BV17x411w7KC0"));
    }
}