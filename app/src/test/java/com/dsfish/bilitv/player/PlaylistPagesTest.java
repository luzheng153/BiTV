package com.dsfish.bilitv.player;

import com.dsfish.bilitv.api.BiliApi;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlaylistPagesTest {

    private static BiliApi.Pg pg(int page, long cid, String part) {
        BiliApi.Pg g = new BiliApi.Pg();
        g.page = page;
        g.cid = cid;
        g.part = part;
        return g;
    }

    @Test
    public void multiPageVideoLocatesCurrentPageByCid() {
        PlaylistPages pages = new PlaylistPages();
        List<BiliApi.Pg> loaded = Arrays.asList(pg(1, 11L, "开场"), pg(2, 22L, "正片"));
        assertTrue(pages.setLoaded("BV1xx", 22L, loaded));
        assertEquals(2, pages.size());
        assertFalse(pages.isSeason());
        assertEquals(2, pages.curPage());
        assertFalse(pages.hasNextItem());
        assertNull(pages.nextPage());
        assertEquals("BV1xx", pages.bvid());
        assertTrue(pages.fullTitle("标题").contains("P2 正片"));
        assertEquals("暂无下一条", pages.nextItemTitle());
        pages.setCurPage(1);
        assertTrue(pages.hasNextItem());
        assertEquals(2, pages.nextPage().page);
        assertEquals("P2 正片", pages.nextItemTitle());
    }

    @Test
    public void seasonLocatesEpisodeByBvidAndReportsNext() {
        BiliApi.Pg ep1 = pg(1, 11L, "第一集");
        ep1.bvid = "BVep1";
        BiliApi.Pg ep2 = pg(2, 22L, "第二集");
        ep2.bvid = "BVep2";
        BiliApi.Pg ep3 = pg(3, 33L, "第三集");
        ep3.bvid = "BVep3";

        PlaylistPages pages = new PlaylistPages();
        assertTrue(pages.setLoaded("BVep1", 0L, Arrays.asList(ep1, ep2, ep3)));
        assertTrue(pages.isSeason());
        assertEquals(1, pages.curPage());
        assertTrue(pages.hasNextItem());
        assertEquals(2, pages.nextPage().page);
        assertEquals("第2集 第二集", pages.nextItemTitle());
        assertTrue(pages.fullTitle("标题").contains("第1集 第一集"));
        assertEquals(2, pages.findPage(2).page);
        assertNull(pages.findPage(99));
    }

    @Test
    public void duplicateOrEmptyLoadIsIgnored() {
        PlaylistPages pages = new PlaylistPages();
        assertFalse(pages.setLoaded("BV1", 1L, null));
        assertFalse(pages.setLoaded("BV1", 1L, new ArrayList<BiliApi.Pg>()));
        assertFalse(pages.setLoaded(null, 1L, Arrays.asList(pg(1, 1L, ""))));

        assertTrue(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "A"))));
        assertFalse(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "B"))));
        assertEquals("BV1", pages.bvid());
        assertEquals(1, pages.size());
    }

    @Test
    public void clearResetsAllState() {
        PlaylistPages pages = new PlaylistPages();
        assertTrue(pages.setLoaded("BV1", 1L, Arrays.asList(pg(1, 1L, "A"), pg(2, 2L, "B"))));
        pages.setCurPage(2);
        pages.clear();
        assertTrue(pages.isEmpty());
        assertEquals("", pages.bvid());
        assertEquals(1, pages.curPage());
        assertFalse(pages.isSeason());
        assertFalse(pages.hasNextItem());
    }
}