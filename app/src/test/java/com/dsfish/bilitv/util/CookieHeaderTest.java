package com.dsfish.bilitv.util;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CookieHeaderTest {

    private static final long NOW = 1_700_000_000_000L;

    @Test
    public void mergeReplacesTrackedCookieAndKeepsOthers() {
        String saved = "SESSDATA=old; bili_jct=jct1; DedeUserID=123";
        List<String> set = Arrays.asList(
                "SESSDATA=new%2Cvalue; Path=/; Expires=Wed, 21 Oct 2099 07:28:00 GMT",
                "bili_jct=jct2; Path=/",
                "untracked=zzz; Path=/");
        String merged = CookieHeader.merge(saved, set, NOW);
        assertEquals("DedeUserID=123; SESSDATA=new%2Cvalue; bili_jct=jct2", merged);
    }

    @Test
    public void mergeDropsDeletedEmptyMaxAgeZeroAndExpiredCookies() {
        String saved = "SESSDATA=old; bili_jct=jct1; DedeUserID=123; sid=s1; buvid3=b3";
        List<String> set = Arrays.asList(
                "SESSDATA=deleted; Path=/",
                "bili_jct=; Path=/",
                "DedeUserID=123; Max-Age=0; Path=/",
                "sid=s1; Expires=Wed, 21 Oct 2015 07:28:00 GMT; Path=/");
        String merged = CookieHeader.merge(saved, set, NOW);
        assertEquals("buvid3=b3", merged);
    }

    @Test
    public void mergeKeepsFutureExpiresCookie() {
        String merged = CookieHeader.merge("", Arrays.asList(
                "SESSDATA=abc; Expires=Wed, 21 Oct 2099 07:28:00 GMT; Path=/"), NOW);
        assertEquals("SESSDATA=abc", merged);
    }

    @Test
    public void mergeHandlesNullInputs() {
        assertEquals("", CookieHeader.merge(null, null, NOW));
        assertEquals("SESSDATA=a", CookieHeader.merge("SESSDATA=a", null, NOW));
    }

    @Test
    public void hasValidSessionRequiresNonEmptyNonDeletedSessdata() {
        assertTrue(CookieHeader.hasValidSession("SESSDATA=abc; bili_jct=x"));
        assertFalse(CookieHeader.hasValidSession(""));
        assertFalse(CookieHeader.hasValidSession(null));
        assertFalse(CookieHeader.hasValidSession("bili_jct=x"));
        assertFalse(CookieHeader.hasValidSession("SESSDATA=deleted"));
        assertFalse(CookieHeader.hasValidSession("SESSDATA=; bili_jct=x"));
        assertFalse(CookieHeader.hasValidSession("X_SESSDATA=abc"));
    }

    @Test
    public void valueExtractsTrimmedCookie() {
        assertEquals("abc", CookieHeader.value("SESSDATA= abc ; bili_jct=x", "SESSDATA"));
        assertEquals("", CookieHeader.value("bili_jct=x", "SESSDATA"));
    }
}