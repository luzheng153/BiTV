package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class HomeFeedDedupeTest {

    private static CardItem video(String bvid) {
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_VIDEO;
        c.bvid = bvid;
        return c;
    }

    private static CardItem live(long roomId) {
        CardItem c = new CardItem();
        c.type = CardItem.TYPE_LIVE;
        c.roomId = roomId;
        return c;
    }

    @Test
    public void historyDedupesAgainstExistingAndWithinPage() {
        List<CardItem> existing = new ArrayList<>(Arrays.asList(video("BV1"), video("BV2")));
        List<CardItem> incoming = Arrays.asList(video("BV2"), video("BV3"), video("BV3"));
        HomeFeedDedupe.Result r = HomeFeedDedupe.filter(
                MainActivity.TAB_HISTORY, incoming, existing, false);
        assertEquals(1, r.items.size());
        assertEquals("BV3", r.items.get(0).bvid);
        assertFalse(r.followExhausted);
    }

    @Test
    public void cacheRefreshDoesNotDedupeAgainstExisting() {
        List<CardItem> existing = new ArrayList<>(Arrays.asList(video("BV1")));
        List<CardItem> incoming = Arrays.asList(video("BV1"), video("BV2"));
        HomeFeedDedupe.Result r = HomeFeedDedupe.filter(
                MainActivity.TAB_HISTORY, incoming, existing, true);
        assertEquals(2, r.items.size());
    }

    @Test
    public void followDedupesByRoomIdAndMarksExhaustedWhenPageAllDuplicates() {
        List<CardItem> existing = new ArrayList<>(Arrays.asList(live(1001), live(1002)));
        List<CardItem> incoming = Arrays.asList(live(1002), live(1001));
        HomeFeedDedupe.Result r = HomeFeedDedupe.filter(
                MainActivity.TAB_FOLLOW, incoming, existing, false);
        assertEquals(0, r.items.size());
        assertTrue(r.followExhausted);
    }

    @Test
    public void followPageWithNewRoomIsNotExhausted() {
        List<CardItem> existing = new ArrayList<>(Arrays.asList(live(1001)));
        List<CardItem> incoming = Arrays.asList(live(1001), live(1002));
        HomeFeedDedupe.Result r = HomeFeedDedupe.filter(
                MainActivity.TAB_FOLLOW, incoming, existing, false);
        assertEquals(1, r.items.size());
        assertEquals(1002, r.items.get(0).roomId);
        assertFalse(r.followExhausted);
    }

    @Test
    public void nonHistoryTabsPassThroughUnchanged() {
        List<CardItem> incoming = Arrays.asList(video("BV1"), video("BV1"));
        HomeFeedDedupe.Result r = HomeFeedDedupe.filter(
                MainActivity.TAB_RCMD, incoming, new ArrayList<CardItem>(), false);
        assertEquals(2, r.items.size());
        assertFalse(r.followExhausted);
    }

    @Test
    public void keyUsesLiveBvidOrEpId() {
        assertEquals("l:88", HomeFeedDedupe.key(live(88)));
        assertEquals("b:BV9", HomeFeedDedupe.key(video("BV9")));
        CardItem pgc = new CardItem();
        pgc.epId = 77;
        assertEquals("e:77", HomeFeedDedupe.key(pgc));
        assertEquals("", HomeFeedDedupe.key(null));
    }
}