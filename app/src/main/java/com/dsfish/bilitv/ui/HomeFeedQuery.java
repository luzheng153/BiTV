package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.api.BiliApi;

import java.util.List;

/**
 * 一次首页列表请求的参数快照与数据源分发：
 * 在发起请求时锁定 Tab / 分区 / 搜索 / 热门 / 排行榜条件，后台线程只读快照，避免读到主线程后续改动。
 */
final class HomeFeedQuery {

    final int tab;
    final int pageNo;
    final String offset;
    final long hisMax;
    final long hisViewAt;
    final String hisBusiness;

    final int liveParentIdx;
    final int liveChildIdx;
    final List<BiliApi.LiveArea> liveAreas;
    final String searchKeyword;
    final int searchType;
    final int searchOrder;
    final int hotMode;
    final int hotSeq;
    final int hotSeriesNumber;
    final int rankSeq;
    final int rankIdx;
    final int rankKind;
    final int rankVal;
    final String rankLabel;

    private HomeFeedQuery(int tab, int pageNo, String offset,
                          long hisMax, long hisViewAt, String hisBusiness,
                          int liveParentIdx, int liveChildIdx, List<BiliApi.LiveArea> liveAreas,
                          String searchKeyword, int searchType, int searchOrder,
                          int hotMode, int hotSeq, int hotSeriesNumber,
                          int rankSeq, int rankIdx, int rankKind, int rankVal, String rankLabel) {
        this.tab = tab;
        this.pageNo = pageNo;
        this.offset = offset;
        this.hisMax = hisMax;
        this.hisViewAt = hisViewAt;
        this.hisBusiness = hisBusiness;
        this.liveParentIdx = liveParentIdx;
        this.liveChildIdx = liveChildIdx;
        this.liveAreas = liveAreas;
        this.searchKeyword = searchKeyword;
        this.searchType = searchType;
        this.searchOrder = searchOrder;
        this.hotMode = hotMode;
        this.hotSeq = hotSeq;
        this.hotSeriesNumber = hotSeriesNumber;
        this.rankSeq = rankSeq;
        this.rankIdx = rankIdx;
        this.rankKind = rankKind;
        this.rankVal = rankVal;
        this.rankLabel = rankLabel;
    }

    static HomeFeedQuery capture(int tab, int pageNo, String offset,
                                 long hisMax, long hisViewAt, String hisBusiness,
                                 LiveTabController live, HotController hot,
                                 RankController rank, SearchController search) {
        int lParentIdx = live.getParentIdx();
        int lChildIdx = live.getChildIdx();
        List<BiliApi.LiveArea> lAreas = live.getAreas();
        String sKeyword = search.getKeyword();
        int sType = search.getType();
        int sOrder = search.getOrder();
        int hMode = hot.getMode();
        int hSeq = hot.getSeq();
        int hNumber = hot.weeklyNumber();
        int rSeq = rank.getSeq();
        int rIdx = rank.getIdx();
        int rKind = (rIdx >= 0 && rIdx < RankController.KIND.length) ? RankController.KIND[rIdx] : 0;
        int rVal = (rIdx >= 0 && rIdx < RankController.VALUE.length) ? RankController.VALUE[rIdx] : 0;
        String rLabel = (rIdx >= 0 && rIdx < RankController.NAMES.length) ? RankController.NAMES[rIdx] : "";
        return new HomeFeedQuery(tab, pageNo, offset, hisMax, hisViewAt, hisBusiness,
                lParentIdx, lChildIdx, lAreas, sKeyword, sType, sOrder,
                hMode, hSeq, hNumber, rSeq, rIdx, rKind, rVal, rLabel);
    }

    BiliApi.Page fetch() throws Exception {
        switch (tab) {
            case MainActivity.TAB_RCMD:
                return BiliApi.recommend(pageNo);
            case MainActivity.TAB_HOT:
                if (hotMode == HotController.MODE_WEEKLY && hotSeriesNumber > 0) {
                    return BiliApi.popularSeriesOne(hotSeriesNumber);
                }
                return BiliApi.popular(pageNo);
            case MainActivity.TAB_RANK:
                // 分类由 PiliPlus 的三分支决定：视频榜 / PGC 总榜（番剧）/ PGC 分类榜
                if (rankKind == 1) return BiliApi.pgcRank(rankVal, pageNo, rankLabel);
                if (rankKind == 2) return BiliApi.pgcSeasonRank(rankVal, rankLabel, pageNo);
                return BiliApi.ranking(rankVal, pageNo);
            case MainActivity.TAB_LIVE:
                // 选了分区就拉分区直播间，否则走系统推荐流
                if (liveParentIdx >= 0 && liveAreas != null && liveParentIdx < liveAreas.size()) {
                    BiliApi.LiveArea p = liveAreas.get(liveParentIdx);
                    int cid = 0;
                    if (liveChildIdx > 0 && liveChildIdx <= p.children.size()) {
                        cid = p.children.get(liveChildIdx - 1).id;
                    }
                    return BiliApi.liveAreaRooms(p.id, cid, pageNo);
                }
                // 2.4 起推荐位走 PiliPlus 同款 App feed 接口（失败自动退回旧 liveList）
                return BiliApi.liveRecommend(pageNo);
            case MainActivity.TAB_FOLLOW:
                return BiliApi.liveFollow(pageNo);
            case MainActivity.TAB_BANGUMI:
                return BiliApi.pgcRank(1, pageNo);
            case MainActivity.TAB_FILM:
                return BiliApi.pgcRank(2, pageNo);
            case MainActivity.TAB_DYNAMIC:
                return BiliApi.dynamic(offset);
            case MainActivity.TAB_SEARCH:
                return BiliApi.search(searchKeyword, SearchController.TYPES[searchType],
                        SearchController.ORDERS[searchOrder], pageNo);
            case MainActivity.TAB_HISTORY:
                return BiliApi.history(hisMax, hisViewAt, hisBusiness);
            default:
                return new BiliApi.Page();
        }
    }

    /** 排行榜切了分类：在飞的旧分类结果整份丢弃。 */
    boolean rankStale(RankController rank) {
        return tab == MainActivity.TAB_RANK && rankSeq != rank.getSeq();
    }

    /** 热门切了模式 / 期号：在飞的旧结果整份丢弃。 */
    boolean hotStale(HotController hot) {
        return tab == MainActivity.TAB_HOT && hotSeq != hot.getSeq();
    }

    static String labelForDiag(int tab) {
        switch (tab) {
            case MainActivity.TAB_RCMD: return "首页推荐";
            case MainActivity.TAB_HOT: return "热门";
            case MainActivity.TAB_RANK: return "排行榜";
            case MainActivity.TAB_LIVE: return "直播";
            case MainActivity.TAB_FOLLOW: return "关注开播";
            case MainActivity.TAB_BANGUMI: return "番剧";
            case MainActivity.TAB_FILM: return "影视";
            case MainActivity.TAB_DYNAMIC: return "动态";
            case MainActivity.TAB_SEARCH: return "搜索";
            case MainActivity.TAB_HISTORY: return "历史";
            case MainActivity.TAB_FAV: return "收藏";
            default: return "列表";
        }
    }
}