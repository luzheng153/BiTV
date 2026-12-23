package com.dsfish.bilitv.ui;

import android.view.KeyEvent;
import android.view.View;

import androidx.recyclerview.widget.RecyclerView;

/**
 * 首页顶栏下方二级菜单（直播 / 排行榜 / 热门 / 搜索）的遥控器焦点链路由：
 * 上下键在顶部 Tab、各级菜单、网格之间逐级跳转，左右键在菜单行内移动。
 * 只负责路由与调用菜单的焦点方法，不发起数据请求。
 */
final class HomeMenuFocusRouter {

    interface Host {
        int getCurrentTab();

        boolean inTopBar(View v);

        boolean isFirstGridRow(View v);

        void focusTab(int tabId);

        void focusFirstGridItem();

        RecyclerView recycler();
    }

    private final Host host;
    private final HomeControllerProvider controllers;

    HomeMenuFocusRouter(Host host, HomeControllerProvider controllers) {
        this.host = host;
        this.controllers = controllers;
    }

    /** 返回 true 表示这次按键已经被某个菜单焦点链消费。 */
    boolean handleKeyEvent(KeyEvent event, View f) {
        int tab = host.getCurrentTab();
        // 直播分区页焦点链：顶部 Tab ↓ → 一级频道 ↓ → 二级分区 ↓ → 列表；↑ 逐级反向
        if (tab == MainActivity.TAB_LIVE) {
            LiveTabController live = controllers.live();
            return live.hasVisibleMenu() && handleLive(event, f, live);
        }
        // 排行榜页焦点链：顶部Tab ↓ → 分类行 ↓ → 网格；↑ 反向；分类行内 ←→ 移动焦点
        if (tab == MainActivity.TAB_RANK) {
            RankController rank = controllers.rank();
            return rank.hasVisibleMenu() && handleRank(event, f, rank);
        }
        // 热门页焦点链：顶部Tab ↓ → 二级菜单 ↓（每周必看再多一层期数行）→ 网格；↑ 反向
        if (tab == MainActivity.TAB_HOT) {
            HotController hot = controllers.hot();
            return hot.isHotMenuVisible() && handleHot(event, f, hot);
        }
        if (tab == MainActivity.TAB_SEARCH) {
            SearchController search = controllers.search();
            return search.hasVisibleMenu() && handleSearch(event, f, search);
        }
        return false;
    }

    private boolean handleLive(KeyEvent event, View f, LiveTabController live) {
        boolean subVisible = live.isSubMenuVisible();
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            if (host.isFirstGridRow(f)) {            // 列表第一行 ↑ → 二级分区 → 一级频道
                if (subVisible) live.focusChildTab();
                else live.focusParentTab();
                return true;
            }
            if (subVisible && live.inSubTabs(f)) {
                live.focusParentTab();
                return true;
            }
            if (live.inParentTabs(f)) {          // 一级频道 ↑ → 顶部「直播」Tab
                host.focusTab(MainActivity.TAB_LIVE);
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (host.inTopBar(f)) {                   // 顶部 Tab ↓ → 一级频道
                live.focusParentTab();
                return true;
            }
            if (live.inParentTabs(f)) {           // 一级频道 ↓ → 二级分区（推荐没有二级就直接进列表）
                if (subVisible) live.focusChildTab();
                else host.focusFirstGridItem();
                return true;
            }
            if (subVisible && live.inSubTabs(f)) { // 二级分区 ↓ → 列表第一行
                host.focusFirstGridItem();
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            // 菜单行内的左右焦点移动手动路由（系统焦点搜索在动态标签上会静默失败）
            int delta = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
            if (live.inParentTabs(f)) {
                live.moveParentFocus(f, delta);
                return true;
            }
            if (subVisible && live.inSubTabs(f)) {
                live.moveChildFocus(f, delta);
                return true;
            }
        }
        return false;
    }

    private boolean handleRank(KeyEvent event, View f, RankController rank) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            if (host.isFirstGridRow(f)) {             // 网格第一行 ↑ → 分类行（停在当前焦点项上）
                rank.focusRankTab();
                return true;
            }
            if (rank.inRankTabs(f)) {                 // 分类行 ↑ → 顶部「排行」Tab
                host.focusTab(MainActivity.TAB_RANK);
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (host.inTopBar(f)) {                   // 顶部栏（Tab / 设置 / 头像）↓ → 分类行
                rank.focusRankTab();
                return true;
            }
            if (rank.inRankTabs(f)) {                 // 分类行 ↓ → 网格
                host.focusFirstGridItem();
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            // 21 项一屏放不下，左右由我们手工路由（系统焦点搜索在动态标签上会静默失败）
            if (rank.inRankTabs(f)) {
                rank.moveRankFocus(event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                return true;
            }
        }
        return false;
    }

    private boolean handleHot(KeyEvent event, View f, HotController hot) {
        boolean weeklyRow = hot.isWeeklyRowVisible();
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            // 网格第一行 ↑ → 期数行（每周必看）或二级菜单
            if (host.isFirstGridRow(f)) {
                if (weeklyRow) hot.focusWeeklyTab();
                else hot.focusHotTab();
                return true;
            }
            // 期数行 ↑ → 二级菜单
            if (weeklyRow && hot.inWeeklyTabs(f)) {
                hot.focusHotTab();
                return true;
            }
            // 二级菜单 ↑ → 顶部「热门」Tab
            if (hot.inHotTabs(f)) {
                host.focusTab(MainActivity.TAB_HOT);
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            // 焦点落在 RecyclerView 本身时 ↓ 回菜单行（别让系统往下滚）
            if (f == host.recycler()) {
                if (weeklyRow) hot.focusWeeklyTab();
                else hot.focusHotTab();
                return true;
            }
            // 顶部 Tab ↓ → 二级菜单
            if (host.inTopBar(f)) {
                hot.focusHotTab();
                return true;
            }
            // 二级菜单 ↓ → 期数行（每周必看）或网格
            if (hot.inHotTabs(f)) {
                if (weeklyRow) hot.focusWeeklyTab();
                else host.focusFirstGridItem();
                return true;
            }
            // 期数行 ↓ → 网格
            if (weeklyRow && hot.inWeeklyTabs(f)) {
                host.focusFirstGridItem();
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT
                || event.getKeyCode() == KeyEvent.KEYCODE_DPAD_LEFT) {
            int delta = event.getKeyCode() == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
            // 期数行 24 项，左右手工移动焦点（按确定键才切换期数）
            if (weeklyRow && hot.inWeeklyTabs(f)) {
                hot.moveWeeklyFocus(delta);
                return true;
            }
            // 二级菜单只有两格，左右手工移动焦点（按确定键才切换）
            if (hot.inHotTabs(f)) {
                hot.moveHotFocus(f);
                return true;
            }
        }
        return false;
    }

    private boolean handleSearch(KeyEvent event, View f, SearchController search) {
        boolean sortVisible = search.isSortVisible();
        if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            // 列表第一行 ↑ → 排序行（没有排序行就回二级菜单）
            if (host.isFirstGridRow(f)) {
                if (sortVisible) search.focusOrderTab();
                else search.focusTypeTab();
                return true;
            }
            // 排序行 ↑ → 二级菜单
            if (sortVisible && search.inSearchOrderTabs(f)) {
                search.focusTypeTab();
                return true;
            }
            // 二级菜单 ↑ → 顶部 Tab
            if (search.inSearchTabs(f)) {
                host.focusTab(host.getCurrentTab());
                return true;
            }
        } else if (event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            // 焦点落在 RecyclerView 本身（搜索刚回来时常发生）↓ → 二级菜单
            if (f == host.recycler()) {
                search.focusTypeTab();
                return true;
            }
            // 顶部 Tab ↓ → 二级菜单
            if (host.inTopBar(f)) {
                search.focusTypeTab();
                return true;
            }
            // 二级菜单 ↓ → 排序行（没有排序行就回网格）
            if (search.inSearchTabs(f)) {
                if (sortVisible) search.focusOrderTab();
                else host.focusFirstGridItem();
                return true;
            }
            // 排序行 ↓ → 网格
            if (sortVisible && search.inSearchOrderTabs(f)) {
                host.focusFirstGridItem();
                return true;
            }
        }
        return false;
    }
}
