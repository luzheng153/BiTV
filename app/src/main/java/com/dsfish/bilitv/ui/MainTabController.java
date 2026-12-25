package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.util.Sp;

/**
 * 首页 Tab 状态与切换：
 * - Tab 栏点击 / 聚焦样式、当前 Tab、切页时菜单显隐与列表复位；
 * - 返回键逐级回退与推荐页双击退出；
 * - 菜单键循环切 Tab。
 *
 * 列表加载交给 {@link HomeFeedLoader}，焦点导航交给 {@link HomeFocusNavigator}。
 */
final class MainTabController {

    interface Host {
        void openSearchInput();
    }

    /**
     * Tab 栏的**显示顺序**（和 activity_main.xml 里的 TextView 顺序一一对应）。
     * 实际功能仍用 MainActivity.TAB_* 常量，这样调整位置不用动接口逻辑。
     * 顺序：搜索 / 推荐 / 动态 / 关注开播 / 直播 / 历史 / 收藏 / 热门 / 排行榜 / 番剧 / 影视
     */
    private static final int[] TAB_IDS = {
            MainActivity.TAB_SEARCH, MainActivity.TAB_RCMD, MainActivity.TAB_DYNAMIC,
            MainActivity.TAB_FOLLOW, MainActivity.TAB_LIVE, MainActivity.TAB_HISTORY,
            MainActivity.TAB_FAV, MainActivity.TAB_HOT, MainActivity.TAB_RANK,
            MainActivity.TAB_BANGUMI, MainActivity.TAB_FILM
    };

    private final AppCompatActivity activity;
    private final Host host;
    private final RecyclerView recycler;
    private final CardAdapter adapter;
    private final TextView emptyView;
    private final TextView[] tabs;
    private final HomeControllerProvider controllers;
    private final HomeFeedLoader feed;
    private final HomeFocusNavigator focusNav;

    private int currentTab = -1;
    /** 推荐页两次返回退出的时间戳 */
    private long lastBackAt = 0;

    MainTabController(AppCompatActivity activity, Host host,
                      RecyclerView recycler, CardAdapter adapter, TextView emptyView,
                      TextView[] tabs, HomeControllerProvider controllers,
                      HomeFeedLoader feed, HomeFocusNavigator focusNav) {
        this.activity = activity;
        this.host = host;
        this.recycler = recycler;
        this.adapter = adapter;
        this.emptyView = emptyView;
        this.tabs = tabs;
        this.controllers = controllers;
        this.feed = feed;
        this.focusNav = focusNav;
        bindTabs();
        applyFavTabVisibility();
    }

    private void bindTabs() {
        for (int i = 0; i < tabs.length; i++) {
            final int idx = TAB_IDS[i];
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 搜索图标：直接进输入页，不再经过「按确定键输入」的空态页；
                    // 只有真的输入了关键词（onActivityResult）才切到搜索结果页
                    if (idx == MainActivity.TAB_SEARCH) {
                        host.openSearchInput();
                        return;
                    }
                    // 点当前 Tab 也刷新
                    // v2.8：Tab 只认「确定键 / 点一下」，按完焦点仍留在 Tab 上，
                    // 不再自动把焦点丢进下面的列表（要不要进列表由用户按 ↓ 决定）
                    switchTab(idx, false, true);
                }
            });
            tabs[i].setOnFocusChangeListener(FocusEffect.INSTANCE);
        }
    }

    int currentTab() {
        return currentTab;
    }

    /** 按逻辑 Tab id 拿到对应的标签控件（显示顺序和 id 不再一致） */
    TextView tabView(int id) {
        for (int i = 0; i < TAB_IDS.length; i++) {
            if (TAB_IDS[i] == id) return tabs[i];
        }
        return null;
    }

    boolean isTab(View v) {
        for (TextView t : tabs) {
            if (t == v) return true;
        }
        return false;
    }

    void switchTab(int idx, boolean focusList) {
        switchTab(idx, focusList, false);
    }

    /**
     * @param force 已处于该 Tab 时也强制重载（点当前 Tab 刷新用）
     */
    void switchTab(int idx, boolean focusList, boolean force) {
        if (idx == currentTab && !force) return;
        // 切 Tab / 点当前 Tab 刷新：上一个请求还在飞的整份作废（listSeq 对不上直接丢弃），
        // loadingTab 一并复位；否则点当前 Tab 时 loadMore() 会被 loadingTab == currentTab 直接挡掉
        if (focusNav != null) focusNav.cancelPendingFocus();
        if (currentTab >= 0 && idx != currentTab) feed.rememberCurrentPosition();
        feed.resetForTab();
        currentTab = idx;
        // 二级菜单只在搜索结果页出现
        boolean showSub = idx == MainActivity.TAB_SEARCH
                && !TextUtils.isEmpty(controllers.search().getKeyword());
        boolean showLive = idx == MainActivity.TAB_LIVE;
        boolean showRank = idx == MainActivity.TAB_RANK;
        boolean showHot = idx == MainActivity.TAB_HOT;
        if (showSub) {
            controllers.search().onTabVisibility(true);
        } else {
            SearchController search = controllers.searchIfCreated();
            if (search != null) search.onTabVisibility(false);
        }
        // 热门的二级菜单行 + 每周必看期数行（外层 HorizontalScrollView 也要显隐）
        if (showHot) {
            controllers.hot().onTabVisibility(true);
        } else {
            HotController hot = controllers.hotIfCreated();
            if (hot != null) hot.onTabVisibility(false);
        }
        // 排行榜分类行（外层 HorizontalScrollView 也要显隐，否则内层 VISIBLE 也看不见）
        if (showRank) {
            controllers.rank().onTabVisibility(true);
        } else {
            RankController rank = controllers.rankIfCreated();
            if (rank != null) rank.onTabVisibility(false);
        }
        // 外层 scroll 容器也要跟着显隐（XML 初始都是 gone），否则内层 VISIBLE 也看不见；
        // 首次进直播 Tab 由控制器拉分区树。未创建过的菜单保持 XML 初始 gone，不反向触发创建。
        if (showLive) {
            controllers.live().onTabVisibility(true);
        } else {
            LiveTabController live = controllers.liveIfCreated();
            if (live != null) live.onTabVisibility(false);
        }
        for (int i = 0; i < tabs.length; i++) {
            boolean on = TAB_IDS[i] == idx;
            tabs[i].setSelected(on);
            tabs[i].setAlpha(on ? 1.0f : 0.55f);
        }

        // 动态只展示投稿视频，用网格卡片布局
        // v3.2.1：GridLayoutManager 只在第一次切 Tab 时创建，复用同一个实例，
        // 不再每切一次 Tab 就 new 一个（省掉重新布局 + 焦点状态重建的开销）；
        // 换 Tab 需要回到列表顶部，用 scrollToPosition(0) 显式复位。
        if (!(recycler.getLayoutManager() instanceof GridLayoutManager)) {
            recycler.setLayoutManager(new GridLayoutManager(activity, MainActivity.SPAN));
        } else {
            recycler.scrollToPosition(0);
        }

        adapter.clear();
        adapter.setDynamicMode(false);

        if (idx == MainActivity.TAB_DYNAMIC && !Sp.isLogin()) {
            showEmpty(UiTexts.loginRequired("动态"), HomeFeedLoader.EMPTY_LOGIN);
            emptyView.requestFocus();
            return;
        }
        if (idx == MainActivity.TAB_FOLLOW && !Sp.isLogin()) {
            showEmpty(UiTexts.loginRequired("关注开播"), HomeFeedLoader.EMPTY_LOGIN);
            emptyView.requestFocus();
            return;
        }
        if (idx == MainActivity.TAB_HISTORY && !Sp.isLogin()) {
            showEmpty(UiTexts.loginRequired("播放历史"), HomeFeedLoader.EMPTY_LOGIN);
            emptyView.requestFocus();
            return;
        }
        if (idx == MainActivity.TAB_SEARCH) {
            if (TextUtils.isEmpty(controllers.search().getKeyword())) {
                showEmpty(activity.getString(R.string.search_hint), HomeFeedLoader.EMPTY_SEARCH_INPUT);
                emptyView.requestFocus();
                return;
            }
            // 标签上保持放大镜图标，不把关键词显示到 UI 上
        }
        if (idx == MainActivity.TAB_FAV) {
            if (!Sp.isLogin()) {
                showEmpty(UiTexts.loginRequired("收藏"), HomeFeedLoader.EMPTY_LOGIN);
                emptyView.requestFocus();
                return;
            }
            // 收藏夹是一整份列表，没有分页，别让滚动监听再往下翻
            feed.setHasMore(false);
            feed.restoreCacheForCurrentTab(focusList);
            feed.loadFavFolders(focusList);
            return;
        }

        // 首页各 Tab：先显示内存缓存（如果有），再后台刷新第 1 页
        boolean restored = feed.restoreCacheForCurrentTab(focusList);
        // 没命中缓存时，等第 1 页数据回来再聚焦第一格（避免数据还没到就 post 抢焦点落空）
        if (focusList && !restored) feed.setFocusListWhenLoaded(true);
        feed.loadMore();
    }

    /** 返回键 = 焦点反向回退一级（TV 遥控器惯例，和方向上键对称）。 */
    void handleBackHome() {
        View f = activity.getCurrentFocus();

        // v2.8.1：菜单行也算「内容区下面那一级」，退回「当前」Tab（原来是掉到推荐 Tab，整页被切走）
        if (focusNav.inContentArea(f) || focusNav.inAnyMenuRow(f)) {
            TextView ct = tabView(currentTab);
            if (ct != null) {
                ct.requestFocus();
                return;
            }
        }

        // 焦点在 Tab 栏（含左上角搜索 / 头像 / 设置）或焦点丢失 → 回到推荐 Tab（主页）。
        // 焦点已经在推荐标签上 → 双击退出。
        TextView rcmdTab = tabView(MainActivity.TAB_RCMD);
        if (f == rcmdTab && f != null) {
            doubleBackExit();
            return;
        }
        if (currentTab != MainActivity.TAB_RCMD) {
            switchTab(MainActivity.TAB_RCMD, false, false);
        }
        // switchTab 里未登录时会把焦点给空态页，这里再显式抢回到推荐标签
        if (rcmdTab != null) rcmdTab.requestFocus();
    }

    /** 推荐主页连按两次返回才退出 */
    private void doubleBackExit() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBackAt <= 2000) {
            activity.finish();
            return;
        }
        lastBackAt = now;
        Toast.makeText(activity, "再按一次返回退出", Toast.LENGTH_SHORT).show();
    }

    /** 菜单键循环切 Tab（跳过设置里被隐藏的 Tab，否则会切到看不见的收藏页） */
    void cycleTabAndFocus() {
        int pos = 0;
        for (int i = 0; i < TAB_IDS.length; i++) {
            if (TAB_IDS[i] == currentTab) pos = i;
        }
        int next = currentTab;
        for (int step = 1; step <= TAB_IDS.length; step++) {
            int cand = TAB_IDS[(pos + step) % TAB_IDS.length];
            if (cand == MainActivity.TAB_FAV && Sp.getBool("fav_tab_hidden", false)) continue;
            next = cand;
            break;
        }
        switchTab(next, true);
        TextView nt = tabView(next);
        if (nt != null) nt.requestFocus();
    }

    /** 搜索输入页提交关键词后：重置分类/排序并进入搜索结果页。 */
    void switchToSearchResults() {
        currentTab = -1;
        switchTab(MainActivity.TAB_SEARCH, true, true);
    }

    /** 账号菜单等入口重新打开当前 Tab（先复位 currentTab 让 switchTab 真正执行）。 */
    void reopenTab(int tab) {
        currentTab = -1;
        switchTab(tab, false);
    }

    /** 搜索输入页取消返回：等 onResume 完成再把焦点抢回推荐标签。 */
    void focusRcmdTabDelayed() {
        recycler.postDelayed(new Runnable() {
            @Override
            public void run() {
                TextView rcmd = tabView(MainActivity.TAB_RCMD);
                if (rcmd != null) rcmd.requestFocus();
            }
        }, 300);
    }

    /** 设置里「隐藏收藏 Tab」：整格 GONE，焦点搜索会自动跳过；正在收藏页则退回推荐页 */
    void applyFavTabVisibility() {
        boolean hidden = Sp.getBool("fav_tab_hidden", false);
        if (tabs != null) {
            for (int i = 0; i < tabs.length && i < TAB_IDS.length; i++) {
                if (TAB_IDS[i] == MainActivity.TAB_FAV && tabs[i] != null) {
                    tabs[i].setVisibility(hidden ? View.GONE : View.VISIBLE);
                }
            }
        }
        if (hidden && currentTab == MainActivity.TAB_FAV) {
            switchTab(MainActivity.TAB_RCMD, false, true);
        }
    }

    /** 未登录等空态文案交给列表加载器统一展示；mode 决定空态按确定键时的动作。 */
    private void showEmpty(String text, int mode) {
        feed.showEmpty(text, mode);
    }
}