package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class HomeFeedCacheStoreTest {

    private static final class NoTouchControllers implements HomeControllerProvider {
        private AssertionError touched() {
            return new AssertionError("should not touch controllers");
        }

        @Override public LiveTabController live() { throw touched(); }
        @Override public HotController hot() { throw touched(); }
        @Override public RankController rank() { throw touched(); }
        @Override public SearchController search() { throw touched(); }
        @Override public LiveTabController liveIfCreated() { throw touched(); }
        @Override public HotController hotIfCreated() { throw touched(); }
        @Override public RankController rankIfCreated() { throw touched(); }
        @Override public SearchController searchIfCreated() { throw touched(); }
    }

    @Test
    public void keysForSimpleTabsDoNotTouchControllers() {
        HomeFeedCacheStore store = new HomeFeedCacheStore();
        HomeControllerProvider c = new NoTouchControllers();
        assertEquals("rcmd", store.keyFor(MainActivity.TAB_RCMD, "", c));
        assertEquals("dynamic", store.keyFor(MainActivity.TAB_DYNAMIC, "", c));
        assertEquals("history", store.keyFor(MainActivity.TAB_HISTORY, "", c));
        assertEquals("fav", store.keyFor(MainActivity.TAB_FAV, "", c));
        assertEquals("tab:99", store.keyFor(99, "", c));
    }

    @Test
    public void storesAndClearsEntries() {
        HomeFeedCacheStore store = new HomeFeedCacheStore();
        HomeFeedCache.Entry e = new HomeFeedCache.Entry();
        CardItem card = new CardItem();
        card.bvid = "BV1";
        e.items.add(card);
        e.nextPage = 2;
        store.put("rcmd", e);
        assertNotNull(store.get("rcmd"));
        assertEquals(1, store.get("rcmd").items.size());
        assertEquals(2, store.get("rcmd").nextPage);

        store.remove("rcmd");
        assertNull(store.get("rcmd"));

        store.put("rcmd", e);
        store.clear();
        assertNull(store.get("rcmd"));
    }
}