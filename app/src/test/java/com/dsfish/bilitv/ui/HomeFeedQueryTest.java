package com.dsfish.bilitv.ui;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

public class HomeFeedQueryTest {

    private static final class NoTouchControllers implements HomeControllerProvider {
        private AssertionError touched(String name) {
            return new AssertionError("should not touch controller: " + name);
        }

        @Override
        public LiveTabController live() {
            throw touched("live");
        }

        @Override
        public HotController hot() {
            throw touched("hot");
        }

        @Override
        public RankController rank() {
            throw touched("rank");
        }

        @Override
        public SearchController search() {
            throw touched("search");
        }

        @Override
        public LiveTabController liveIfCreated() {
            throw touched("liveIfCreated");
        }

        @Override
        public HotController hotIfCreated() {
            throw touched("hotIfCreated");
        }

        @Override
        public RankController rankIfCreated() {
            throw touched("rankIfCreated");
        }

        @Override
        public SearchController searchIfCreated() {
            throw touched("searchIfCreated");
        }
    }

    @Test
    public void recommendSnapshotLocksRequestParametersWithoutTouchingControllers() {
        HomeControllerProvider controllers = new NoTouchControllers();
        HomeFeedQuery q = HomeFeedQuery.capture(
                MainActivity.TAB_RCMD, 3, "offset-x", 100L, 200L, "biz", controllers);

        assertEquals(MainActivity.TAB_RCMD, q.tab);
        assertEquals(3, q.pageNo);
        assertEquals("offset-x", q.offset);
        assertEquals(100L, q.hisMax);
        assertEquals(200L, q.hisViewAt);
        assertEquals("biz", q.hisBusiness);
        assertEquals(-1, q.liveParentIdx);
        assertEquals(0, q.liveChildIdx);
        assertNull(q.liveAreas);
        assertEquals("", q.searchKeyword);
        assertEquals(0, q.searchType);
        assertEquals(0, q.searchOrder);
        assertEquals(0, q.hotMode);
        assertEquals(0, q.hotSeq);
        assertEquals(0, q.hotSeriesNumber);
        assertEquals(0, q.rankSeq);
        assertEquals(RankController.DEFAULT, q.rankIdx);
        assertEquals(RankController.KIND[RankController.DEFAULT], q.rankKind);
        assertEquals(RankController.VALUE[RankController.DEFAULT], q.rankVal);
        assertEquals(RankController.NAMES[RankController.DEFAULT], q.rankLabel);
    }

    @Test
    public void nonRankAndNonHotQueriesShortCircuitWithoutTouchingControllers() {
        HomeControllerProvider controllers = new NoTouchControllers();
        HomeFeedQuery q = HomeFeedQuery.capture(
                MainActivity.TAB_RCMD, 1, "", 0L, 0L, "", controllers);
        assertFalse(q.rankStale(controllers));
        assertFalse(q.hotStale(controllers));
    }

    @Test
    public void diagLabelsCoverMainTabs() {
        assertEquals("首页推荐", HomeFeedQuery.labelForDiag(MainActivity.TAB_RCMD));
        assertEquals("直播", HomeFeedQuery.labelForDiag(MainActivity.TAB_LIVE));
        assertEquals("搜索", HomeFeedQuery.labelForDiag(MainActivity.TAB_SEARCH));
        assertEquals("列表", HomeFeedQuery.labelForDiag(-1));
    }
}