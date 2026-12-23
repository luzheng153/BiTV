package com.dsfish.bilitv.api;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WbiTest {

    @Test
    public void md5MatchesKnownVector() {
        assertEquals("900150983cd24fb0d6963f7d28e17f72", Wbi.md5("abc"));
    }

    @Test
    public void mixinKeyMatchesBilibiliExample() {
        String key = Wbi.mixinKey("7cd084941338484aae1ad9425b84077c",
                "4932caff0ff746eab6f01bf08b70ac45");
        assertEquals("ea1db124af3c7062474693fa704f4ff8", key);
    }

    @Test
    public void signSortsParamsFiltersCharsAndAppendsWrid() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("z", "last");
        params.put("a", "hello world!");
        String q = Wbi.sign(params, "0123456789abcdef0123456789abcdef", 1700000000L);
        assertTrue(q.startsWith("a=hello%20world&wts=1700000000&z=last"));
        assertFalse(q.contains("!"));
        String query = q.substring(0, q.indexOf("&w_rid="));
        String rid = q.substring(q.indexOf("&w_rid=") + 7);
        assertEquals(32, rid.length());
        assertEquals(Wbi.md5(query + "0123456789abcdef0123456789abcdef"), rid);
    }

    @Test
    public void signOmitsFilteredSpecialCharacters() {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("q", "a!b'c(d)e*f");
        String q = Wbi.sign(params, "k", 123L);
        assertTrue(q.contains("q=abcdef"));
    }
}