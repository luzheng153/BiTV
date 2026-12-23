package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.api.BiliApi;

import java.util.List;

/**
 * 首页各 Tab 列表缓存与缓存 key 生成。
 * 只负责按当前 Tab / 分类 / 搜索 / 分区生成 key 以及缓存条目的存取，
 * 列表恢复、后台刷新与分页状态仍由 HomeFeedLoader 负责。
 */
final class HomeFeedCacheStore {

    private final HomeFeedCache cache = new HomeFeedCache();

    /** 根据当前 Tab 及其二级条件生成唯一缓存 key。只访问当前 Tab 对应的控制器。 */
    String keyFor(int tab, String keyword, HomeControllerProvider controllers) {
        switch (tab) {
            case MainActivity.TAB_RCMD:
                return "rcmd";
            case MainActivity.TAB_HOT: {
                HotController hot = controllers.hot();
                return "hot:" + hot.getMode() + ":"
                        + (hot.getMode() == HotController.MODE_WEEKLY ? hot.weeklyNumber() : 0);
            }
            case MainActivity.TAB_RANK:
                return "rank:" + controllers.rank().getIdx();
            case MainActivity.TAB_LIVE: {
                LiveTabController live = controllers.live();
                int p = live.getParentIdx();
                int c = live.getChildIdx();
                List<BiliApi.LiveArea> areas = live.getAreas();
                long areaId = 0;
                int childId = 0;
                if (p >= 0 && p < areas.size()) {
                    BiliApi.LiveArea area = areas.get(p);
                    areaId = area.id;
                    if (c > 0 && c <= area.children.size()) childId = area.children.get(c - 1).id;
                }
                return "live:" + p + ":" + c + ":" + areaId + ":" + childId;
            }
            case MainActivity.TAB_FOLLOW:
                return "follow";
            case MainActivity.TAB_BANGUMI:
                return "bangumi";
            case MainActivity.TAB_FILM:
                return "film";
            case MainActivity.TAB_DYNAMIC:
                return "dynamic";
            case MainActivity.TAB_HISTORY:
                return "history";
            case MainActivity.TAB_SEARCH: {
                SearchController search = controllers.search();
                return "search:" + keyword + ":" + search.getType() + ":"
                        + search.getOrder();
            }
            case MainActivity.TAB_FAV:
                return "fav";
            default:
                return "tab:" + tab;
        }
    }

    HomeFeedCache.Entry get(String key) {
        return cache.get(key);
    }

    void put(String key, HomeFeedCache.Entry entry) {
        cache.put(key, entry);
    }

    void remove(String key) {
        cache.remove(key);
    }

    void clear() {
        cache.clear();
    }
}