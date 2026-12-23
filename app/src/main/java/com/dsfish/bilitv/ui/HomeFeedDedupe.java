package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 首页列表去重规则：历史翻页按 bvid / epId 去重，关注开播按 roomId 去重；
 * 关注开播整页都是已存在卡片时，说明已经翻到底。
 */
final class HomeFeedDedupe {

    static final class Result {
        final List<CardItem> items;
        final boolean followExhausted;

        Result(List<CardItem> items, boolean followExhausted) {
            this.items = items;
            this.followExhausted = followExhausted;
        }
    }

    static Result filter(int tab, List<CardItem> items, List<CardItem> existing,
                         boolean cacheRefresh) {
        if (tab != MainActivity.TAB_HISTORY && tab != MainActivity.TAB_FOLLOW) {
            return new Result(items, false);
        }
        Set<String> seen = new HashSet<>();
        if (!cacheRefresh && existing != null) {
            for (CardItem c : existing) seen.add(key(c));
        }
        List<CardItem> uniq = new ArrayList<>(items == null ? 0 : items.size());
        if (items != null) {
            for (CardItem c : items) {
                if (seen.add(key(c))) uniq.add(c);
            }
        }
        boolean followExhausted = tab == MainActivity.TAB_FOLLOW
                && uniq.isEmpty() && items != null && !items.isEmpty();
        return new Result(uniq, followExhausted);
    }

    /** 历史条目去重用的键：投稿用 bvid，番剧用 epId；直播用 roomId */
    static String key(CardItem c) {
        if (c == null) return "";
        if (c.type == CardItem.TYPE_LIVE && c.roomId > 0) return "l:" + c.roomId;
        if (c.bvid != null && c.bvid.length() > 0) return "b:" + c.bvid;
        return "e:" + c.epId;
    }

    private HomeFeedDedupe() {
    }
}