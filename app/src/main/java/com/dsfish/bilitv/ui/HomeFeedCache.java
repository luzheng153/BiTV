package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 首页各 Tab 的内存分页缓存：按缓存 key 保存列表与分页游标，LRU 限制最多 12 份。
 * 只负责存取，列表恢复 / 后台刷新策略由 HomeFeedLoader 负责。
 */
final class HomeFeedCache {

    static final class Entry {
        List<CardItem> items = new ArrayList<>();
        boolean hasMore = true;
        int nextPage = 1;
        String nextOffset = "";
        long hisMax;
        long hisViewAt;
        String hisBusiness = "";
    }

    private static final int CACHE_MAX_ENTRIES = 12;

    private final Map<String, Entry> entries = new LinkedHashMap<String, Entry>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, HomeFeedCache.Entry> eldest) {
            return size() > CACHE_MAX_ENTRIES;
        }
    };

    Entry get(String key) {
        return entries.get(key);
    }

    void put(String key, Entry entry) {
        entries.put(key, entry);
    }

    void remove(String key) {
        entries.remove(key);
    }

    void clear() {
        entries.clear();
    }
}