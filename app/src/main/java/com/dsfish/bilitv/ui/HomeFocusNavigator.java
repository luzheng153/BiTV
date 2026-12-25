package com.dsfish.bilitv.ui;

import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;

/**
 * 首页遥控器焦点导航入口：处理顶栏与网格的通用方位路由，并把
 * 二级菜单焦点链与列表滚动/焦点操作分别委托给 HomeMenuFocusRouter、HomeListController。
 * 业务数据与 Tab 状态通过 Host 回读，不在这里发起请求。
 */
final class HomeFocusNavigator {

    interface Host {
        int getCurrentTab();

        int getLoadingTab();

        boolean hasMore();

        void setPendingDownAfterLoad(boolean pending);

        void loadMore();

        TextView findTabViewById(int tabId);
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final RecyclerView recycler;
    private final CardAdapter adapter;
    private final TextView emptyView;
    private final TextView[] tabs;
    private final View userArea;
    private final HomeControllerProvider controllers;
    private final HomeListController list;
    private final HomeMenuFocusRouter menuRouter;

    HomeFocusNavigator(AppCompatActivity activity, Host host,
                       RecyclerView recycler, CardAdapter adapter, TextView emptyView,
                       TextView[] tabs, View userArea,
                       HomeControllerProvider controllers) {
        this.activity = activity;
        this.host = host;
        this.recycler = recycler;
        this.adapter = adapter;
        this.emptyView = emptyView;
        this.tabs = tabs;
        this.userArea = userArea;
        this.controllers = controllers;
        this.list = new HomeListController(activity, new HomeListController.Host() {
            @Override
            public int getCurrentTab() {
                return HomeFocusNavigator.this.host.getCurrentTab();
            }

            @Override
            public int getLoadingTab() {
                return HomeFocusNavigator.this.host.getLoadingTab();
            }

            @Override
            public boolean hasMore() {
                return HomeFocusNavigator.this.host.hasMore();
            }

            @Override
            public void loadMore() {
                HomeFocusNavigator.this.host.loadMore();
            }

            @Override
            public void setPendingDownAfterLoad(boolean pending) {
                HomeFocusNavigator.this.host.setPendingDownAfterLoad(pending);
            }
        }, recycler, adapter, emptyView);
        this.menuRouter = new HomeMenuFocusRouter(new HomeMenuFocusRouter.Host() {
            @Override
            public int getCurrentTab() {
                return HomeFocusNavigator.this.host.getCurrentTab();
            }

            @Override
            public boolean inTopBar(View v) {
                return HomeFocusNavigator.this.inTopBar(v);
            }

            @Override
            public boolean isFirstGridRow(View v) {
                return HomeFocusNavigator.this.isFirstGridRow(v);
            }

            @Override
            public void focusTab(int tabId) {
                HomeFocusNavigator.this.focusTab(tabId);
            }

            @Override
            public void focusFirstGridItem() {
                HomeFocusNavigator.this.focusFirstGridItem();
            }

            @Override
            public RecyclerView recycler() {
                return recycler;
            }
        }, controllers);
    }

    /** 手指按下 / 非「下」键时取消尚未完成的平滑翻行接力。 */
    void cancelPendingFocus() {
        list.cancelPendingFocus();
    }

    /** 遥控器按键焦点路由；返回 true 表示已消费，false 交回 Activity 默认处理。 */
    boolean handleKeyEvent(KeyEvent event) {
        boolean first = event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0;
        // 按了不是「上 / 下」的键：取消还没完成的平滑翻行接力，免得焦点被旧目标抢走
        if (first && event.getKeyCode() != KeyEvent.KEYCODE_DPAD_DOWN
                && event.getKeyCode() != KeyEvent.KEYCODE_DPAD_UP) {
            list.cancelPendingFocus();
        }
        // v2.7 + v2.8：顶栏按 ↓
        //   页面下面有菜单行（直播 / 排行榜 / 热门 / 搜索）→ 先落到一级菜单，再 ↓ 到二级菜单，再 ↓ 进列表
        //   没有菜单行（推荐 / 动态 / 历史 / 收藏 / 番剧 / 影视 …）→ 直接落到「正下方」那一列卡片
        if (first && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_DOWN) {
            View topFocus = activity.getCurrentFocus();
            if (inTopBar(topFocus) && !pageHasMenuRows() && focusGridUnderTopBar(topFocus)) return true;
        }
        // 网格里按 ↑：不在第 0 行先逐行往上挪（上一行没露出来就平滑滚一行再接力聚焦）；
        // 只有已经在第 0 行时才回顶栏（无菜单行页面）或交给菜单逐级回退
        if (first && event.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {
            View cur = activity.getCurrentFocus();
            if (inGrid(cur) && stepUpInList(cur)) return true;
            if (!pageHasMenuRows() && inGrid(cur) && isFirstGridRow(cur) && focusTopBarAboveCard(cur)) {
                return true;
            }
        }
        if (first) {
            View f = activity.getCurrentFocus();
            if (menuRouter.handleKeyEvent(event, f)) return true;
        }
        return false;
    }

    /** 列表滚动回调：平滑翻行的焦点接力 + 接近底部自动加载下一页。 */
    void onListScrolled(RecyclerView rv, int dy) {
        list.onListScrolled(rv, dy);
    }

    /** 焦点是不是顶部整条栏里（Tab 标签 / 搜索图标 / 设置 / 头像都算） */
    boolean inTopBar(View v) {
        while (v != null) {
            if (v.getId() == R.id.tab_bar) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 当前页面顶栏下面有没有菜单行（直播 / 排行榜 / 热门 / 搜索），只看当前 Tab，避免反向创建其它控制器 */
    boolean pageHasMenuRows() {
        int tab = host.getCurrentTab();
        if (tab == MainActivity.TAB_LIVE) return controllers.live().hasVisibleMenu();
        if (tab == MainActivity.TAB_RANK) return controllers.rank().hasVisibleMenu();
        if (tab == MainActivity.TAB_HOT) return controllers.hot().isHotMenuVisible();
        if (tab == MainActivity.TAB_SEARCH) return controllers.search().hasVisibleMenu();
        return false;
    }

    /** 焦点是不是在列表（网格卡片或 RecyclerView 本身）里 */
    boolean inGrid(View f) {
        return list.inGrid(f);
    }

    /**
     * 焦点是不是落在网格「当前第一可见行」里。
     * 用第一可见行而不是第 0 行：列表滚下去以后，屏幕上最上面那一行才是「第一行」。
     */
    boolean isFirstGridRow(View f) {
        return list.isFirstGridRow(f);
    }

    /** 焦点是不是在内容区（卡片、RecyclerView 本身、空态页） */
    boolean inContentArea(View v) {
        return list.inContentArea(v);
    }

    /** 推荐卡片被移除后把焦点交给原位置补上来的卡片。 */
    void focusAfterRemoval(int preferredPos) {
        list.focusAfterRemoval(preferredPos);
    }

    /** 焦点是否在当前 Tab 的二级菜单行里（直播 / 排行榜 / 热门 / 搜索） */
    boolean inAnyMenuRow(View v) {
        if (v == null) return false;
        int tab = host.getCurrentTab();
        if (tab == MainActivity.TAB_LIVE) {
            LiveTabController live = controllers.live();
            return live.inParentTabs(v) || live.inSubTabs(v);
        }
        if (tab == MainActivity.TAB_RANK) {
            return controllers.rank().inRankTabs(v);
        }
        if (tab == MainActivity.TAB_HOT) {
            HotController hot = controllers.hot();
            return hot.inWeeklyTabs(v) || hot.inHotTabs(v);
        }
        if (tab == MainActivity.TAB_SEARCH) {
            SearchController search = controllers.search();
            return search.inSearchTabs(v) || search.inSearchOrderTabs(v);
        }
        return false;
    }

    /**
     * v2.7：顶栏按下键 → 落到网格第一行「正下方」那一列。
     * 按顶栏控件横向中心落在第几列来算，方向和落点是一条直线。
     */
    boolean focusGridUnderTopBar(View from) {
        if (from == null || recycler == null || adapter == null) return false;
        if (adapter.getItemCount() == 0) return false;
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return false;
        LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        int first = lm.findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) return false;
        int rowStart = first - (first % MainActivity.SPAN);
        int target = Math.min(adapter.getItemCount() - 1, rowStart + columnUnderTopBar(from));
        View v = lm.findViewByPosition(target);
        if (v == null) return false;
        v.requestFocus();
        return true;
    }

    /** 顶栏按下 ↑ 的镜像：第一行卡片往上，回到「正上方」那个 Tab（同样讲方位，不横跳） */
    boolean focusTopBarAboveCard(View card) {
        if (card == null) return false;
        int[] cl = new int[2];
        card.getLocationInWindow(cl);
        float cx = cl[0] + card.getWidth() / 2f;

        View best = null;
        float bestDist = Float.MAX_VALUE;
        if (tabs != null) {
            for (TextView t : tabs) {
                if (t == null || t.getVisibility() != View.VISIBLE) continue;
                float d = Math.abs(centerX(t) - cx);
                if (d < bestDist) { bestDist = d; best = t; }
            }
        }
        View settings = activity.findViewById(R.id.settings_btn);
        if (settings != null && settings.getVisibility() == View.VISIBLE) {
            float d = Math.abs(centerX(settings) - cx);
            if (d < bestDist) { bestDist = d; best = settings; }
        }
        if (userArea != null && userArea.getVisibility() == View.VISIBLE) {
            float d = Math.abs(centerX(userArea) - cx);
            if (d < bestDist) { bestDist = d; best = userArea; }
        }
        if (best == null) return false;
        best.requestFocus();
        return true;
    }

    private float centerX(View v) {
        int[] l = new int[2];
        v.getLocationInWindow(l);
        return l[0] + v.getWidth() / 2f;
    }

    /** 顶栏控件横向中心落在网格的第几列（0 起）：压在哪个格子上就是哪一格 */
    private int columnUnderTopBar(View from) {
        int[] fl = new int[2];
        from.getLocationInWindow(fl);
        float cx = fl[0] + from.getWidth() / 2f;

        int[] rl = new int[2];
        recycler.getLocationInWindow(rl);
        int left = rl[0] + recycler.getPaddingLeft();
        int usable = recycler.getWidth() - recycler.getPaddingLeft() - recycler.getPaddingRight();
        if (usable <= 0) return 0;
        float cellW = usable / (float) MainActivity.SPAN;
        int col = (int) Math.floor((cx - left) / cellW);
        if (col < 0) col = 0;
        if (col > MainActivity.SPAN - 1) col = MainActivity.SPAN - 1;
        return col;
    }

    /** 把焦点放到顶部某个 Tab 上 */
    void focusTab(int tabId) {
        TextView t = host.findTabViewById(tabId);
        if (t != null) t.requestFocus();
    }

    /** 把焦点放到网格第一可见行的第一格（菜单行按 ↓ 进列表就落这儿） */
    void focusFirstGridItem() {
        list.focusFirstGridItem();
    }

    int focusedItemPosition() {
        return list.focusedItemPosition();
    }

    /** 列表整份刷新后把焦点放回原来的位置（越界则夹到最后一格），等布局完成再聚焦。 */
    void focusItemAt(final int pos) {
        list.focusItemAt(pos);
    }

    /** 列表第一个子项的顶部偏移（相对列表顶部） */
    int firstChildTop() {
        return list.firstChildTop();
    }

    /** 追加数据后把可视锚点和焦点还原，避免列表跳回顶部 */
    void restoreAfterInsert(final int anchorPos, final int anchorTop, final int focusPos) {
        list.restoreAfterInsert(anchorPos, anchorTop, focusPos);
    }

    /** 网格里按「上」逐行回退：不在第 0 行时消费掉按键，上一行不可见就先滚出来 */
    boolean stepUpInList(View focused) {
        return list.stepUpInList(focused);
    }

    /** 网格里按「下」：目标行还没布局出来时自己滚过去 */
    boolean stepDownInList(View focused) {
        return list.stepDownInList(focused);
    }

    /** 焦点卡片贴底时补一点滚动，避免放大后的底边被屏幕裁掉 */
    void keepCardAboveBottom(View item) {
        list.keepCardAboveBottom(item);
    }

    /** 目标行还没布局出来时先平滑滚一小段，布局好后在 onScrolled 里接力聚焦 */
    void smoothScrollNextRowIntoView(final int pos, View fromItem) {
        list.smoothScrollNextRowIntoView(pos, fromItem);
    }

    void maybeLoadMoreByFocus() {
        list.maybeLoadMoreByFocus();
    }

    void focusFirstItem() {
        list.focusFirstItem();
    }

    int firstVisiblePosition() {
        return list.firstVisiblePosition();
    }
}