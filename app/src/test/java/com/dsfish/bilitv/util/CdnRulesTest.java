package com.dsfish.bilitv.util;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class CdnRulesTest {

    private static final String UPOS =
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/video.m4s?e=abc&uipk=5";

    @Test
    public void swapHostKeepsPathAndQuery() {
        String swapped = CdnRules.cdnUrl(UPOS, "upos-sz-mirrorali.bilivideo.com");
        assertEquals("https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/video.m4s?e=abc&uipk=5",
                swapped);
    }

    @Test
    public void sameHostAndAkamaiAreNotSwapped() {
        assertNull(CdnRules.cdnUrl(UPOS, "upos-sz-mirrorcos.bilivideo.com"));
        assertNull(CdnRules.cdnUrl(
                "https://upos-hz-mirrorakam.akamaized.net/upgcxcode/1/2/video.m4s", "upos-sz-mirrorali.bilivideo.com"));
    }

    @Test
    public void nonVideoPathIsNotSwapped() {
        assertNull(CdnRules.cdnUrl("https://example.com/a/b.mp4", "upos-sz-mirrorali.bilivideo.com"));
    }

    @Test
    public void pcdnMcdnGoesThroughTfProxy() {
        String mcdn = "https://xy1x2x3x4xy.mcdn.bilivideo.cn:4483/upgcxcode/1/2/video.m4s?e=1&x=2";
        assertTrue(CdnRules.isMcdnUrl(mcdn));
        String proxied = CdnRules.cdnUrl(mcdn, "upos-sz-mirrorali.bilivideo.com");
        assertTrue(proxied.startsWith("https://proxy-tf-all-ws.bilivideo.com/?url="));
        assertTrue(proxied.contains("mcdn.bilivideo.cn%3A4483"));
    }

    @Test
    public void rawIpWithPortIsPcdnButPlainHostIsNot() {
        assertTrue(CdnRules.isMcdnUrl("https://1.2.3.4:8080/x.m4s"));
        assertFalse(CdnRules.isMcdnUrl("https://upos-sz-mirrorcos.bilivideo.com/x.m4s"));
    }

    @Test
    public void szbdydUsesXyUsourceHost() {
        String url = "https://szbdyd.com/upgcxcode/1/video.m4s?xy_usource=upos-sz-mirrorhw.bilivideo.com&e=1";
        assertEquals("upos-sz-mirrorhw.bilivideo.com", CdnRules.szbdydHost(url));
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/video.m4s?xy_usource=upos-sz-mirrorhw.bilivideo.com&e=1",
                CdnRules.cdnUrl(url, "upos-sz-mirrorali.bilivideo.com"));
    }

    @Test
    public void speedTestUrlMatchesSameHostAndBuildsAlternative() {
        assertEquals(UPOS, CdnRules.speedTestUrl(UPOS, "upos-sz-mirrorcos.bilivideo.com"));
        assertEquals("https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/video.m4s?e=abc&uipk=5",
                CdnRules.speedTestUrl(UPOS, "upos-sz-mirrorhw.bilivideo.com"));
        assertNull(CdnRules.speedTestUrl("https://example.com/a.mp4", "upos-sz-mirrorhw.bilivideo.com"));
    }

    @Test
    public void encodeParamUsesPercent20InsteadOfPlus() {
        assertEquals("https%3A%2F%2Fx%2Fa%20b", CdnRules.encodeParam("https://x/a b"));
    }
}