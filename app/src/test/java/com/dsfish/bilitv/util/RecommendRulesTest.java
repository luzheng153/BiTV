package com.dsfish.bilitv.util;

import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class RecommendRulesTest {

    @Test
    public void acceptsNormalVideoAndDeduplicates() {
        Set<String> seen = new HashSet<>();
        assertTrue(RecommendRules.acceptCandidate("av", false, "BV1xx", seen));
        assertFalse(RecommendRules.acceptCandidate("av", false, "BV1xx", seen));
        assertTrue(RecommendRules.acceptCandidate("av", false, "BV1yy", seen));
        assertEquals(2, seen.size());
    }

    @Test
    public void rejectsAdAndNonVideoCandidates() {
        Set<String> seen = new HashSet<>();
        assertFalse(RecommendRules.acceptCandidate("av", true, "BV1ad", seen));
        assertFalse(RecommendRules.acceptCandidate("live", false, "BV1live", seen));
        assertFalse(RecommendRules.acceptCandidate("bangumi", false, "BV1ep", seen));
        assertFalse(RecommendRules.acceptCandidate("av", false, "", seen));
        assertFalse(RecommendRules.acceptCandidate("av", false, null, seen));
        assertTrue(seen.isEmpty());
    }

    @Test
    public void fetchesSecondPageWhenFirstPageUnderTwelve() {
        assertTrue(RecommendRules.shouldFetchWebNext(1, 11));
        assertTrue(RecommendRules.shouldFetchWebNext(1, 0));
    }

    @Test
    public void stopsWhenFirstPageReachesTwelveOrRequestsExhausted() {
        assertFalse(RecommendRules.shouldFetchWebNext(1, 12));
        assertFalse(RecommendRules.shouldFetchWebNext(1, 20));
        assertFalse(RecommendRules.shouldFetchWebNext(2, 3));
    }

    @Test
    public void webPolicyKeepsTwoPageWindowAndTwentyCap() {
        assertEquals(12, RecommendRules.WEB_MIN_COUNT);
        assertEquals(20, RecommendRules.WEB_MAX_COUNT);
        assertEquals(2, RecommendRules.WEB_MAX_REQUESTS);
    }
}