package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;

/**
 * 首页「搜索结果」Tab 的两行二级菜单：结果类型（视频/直播/用户/番剧/影视）与排序（默认/播放量/最新）。
 *
 * 只负责菜单状态、样式、确定键/点击选中与列表刷新通知；焦点移动只做焦点样式，实际请求与列表由 Host 回到 MainActivity。
 */
final class SearchController {

    interface Host {
        void reloadSearchList(boolean moveFocus);
    }

    /** 搜索结果的二级菜单：视频 / 直播 / 用户 / 番剧 / 影视 */
    static final String[] TYPES = {
            "video", "live", "bili_user", "media_bangumi", "media_ft"};
    static final String[] NAMES = {"视频", "直播", "用户", "番剧", "影视"};

    /** 搜索排序：综合 / 播放量 / 最新发布 */
    static final String[] ORDERS = {"totalrank", "click", "pubdate"};
    static final String[] ORDER_NAMES = {"默认排序", "播放量", "最新发布"};

    private final AppCompatActivity activity;
    private final Host host;

    private int searchType = 0;
    private int searchOrder = 0;
    /** 搜索关键词（只由搜索输入页回填，加载请求会锁定当时的值） */
    private String keyword = "";
    private final LinearLayout searchTabs;
    private final LinearLayout searchSortTabs;
    private final TextView[] searchTabViews;
    private final TextView[] searchOrderViews;

    SearchController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;

        // 搜索结果二级菜单：视频 / 直播 / 用户 / 番剧 / 影视
        searchTabs = activity.findViewById(R.id.search_tabs);
        int[] stIds = {R.id.st_video, R.id.st_live, R.id.st_user, R.id.st_bangumi, R.id.st_film};
        searchTabViews = new TextView[stIds.length];
        for (int i = 0; i < stIds.length; i++) {
            final int st = i;
            TextView tv = activity.findViewById(stIds[i]);
            searchTabViews[i] = tv;
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSearchType(st);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                }
            });
        }
        updateSearchTabStyle();

        // 搜索排序行：默认排序 / 播放量 / 最新发布
        searchSortTabs = activity.findViewById(R.id.search_sort_tabs);
        int[] soIds = {R.id.so_default, R.id.so_click, R.id.so_pubdate};
        searchOrderViews = new TextView[soIds.length];
        for (int i = 0; i < soIds.length; i++) {
            final int so = i;
            TextView tv = activity.findViewById(soIds[i]);
            searchOrderViews[i] = tv;
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectSearchOrder(so);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                }
            });
        }
        updateSearchOrderStyle();
    }

    int getType() {
        return searchType;
    }

    String getKeyword() {
        return keyword == null ? "" : keyword;
    }

    void setKeyword(String keyword) {
        this.keyword = keyword == null ? "" : keyword;
    }

    int getOrder() {
        return searchOrder;
    }

    String typeName() {
        return NAMES[searchType];
    }

    /** 新关键词进来：分类回到「视频」、排序回到默认。 */
    void resetForNewKeyword() {
        searchType = 0;
        searchOrder = 0;
        updateSearchTabStyle();
        updateSearchOrderStyle();
    }

    /** 切 Tab 时同步两行菜单显隐（外层 scroll 容器由 XML 与 Tab 一起控制）。 */
    void onTabVisibility(boolean showSub) {
        if (searchTabs != null) searchTabs.setVisibility(showSub ? View.VISIBLE : View.GONE);
        if (searchSortTabs != null) searchSortTabs.setVisibility(showSub ? View.VISIBLE : View.GONE);
    }

    boolean hasVisibleMenu() {
        return searchTabs != null && searchTabs.getVisibility() == View.VISIBLE;
    }

    boolean isSortVisible() {
        return searchSortTabs != null && searchSortTabs.getVisibility() == View.VISIBLE;
    }

    /** 切换搜索结果的二级分类：清空列表重新从第 1 页拉 */
    void selectSearchType(int st) {
        if (st == searchType) return;
        searchType = st;
        updateSearchTabStyle();
        // 和 selectRank / reloadHotList / reloadSearchList 同一套：作废旧请求并清 loadingTab，
        // 以前这里不清，旧请求在飞时切分类会卡住新请求、旧结果回来还会覆盖新列表
        host.reloadSearchList(true);   // 按确定键/点击切换后把焦点交给新列表第一格
    }

    /** 切换搜索排序：清空列表重新从第 1 页拉 */
    void selectSearchOrder(int so) {
        if (so == searchOrder) return;
        searchOrder = so;
        updateSearchOrderStyle();
        host.reloadSearchList(false);
        Toast.makeText(activity, "排序：" + ORDER_NAMES[so], Toast.LENGTH_SHORT).show();
    }

    /** 菜单键循环切换结果类型，返回当前类型名供宿主 Toast。 */
    String cycleType() {
        selectSearchType((searchType + 1) % TYPES.length);
        return NAMES[searchType];
    }

    /** 二级菜单选中态：选中的粉色加粗，其余半透明 */
    private void updateSearchTabStyle() {
        if (searchTabViews == null) return;
        for (int i = 0; i < searchTabViews.length; i++) {
            if (searchTabViews[i] == null) continue;
            boolean on = i == searchType;
            searchTabViews[i].setSelected(on);
            searchTabViews[i].setAlpha(on ? 1.0f : 0.6f);
            searchTabViews[i].setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    /** 排序行选中态：选中的粉色加粗，其余半透明 */
    private void updateSearchOrderStyle() {
        if (searchOrderViews == null) return;
        for (int i = 0; i < searchOrderViews.length; i++) {
            if (searchOrderViews[i] == null) continue;
            boolean on = i == searchOrder;
            searchOrderViews[i].setSelected(on);
            searchOrderViews[i].setAlpha(on ? 1.0f : 0.6f);
            searchOrderViews[i].setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    boolean inSearchTabs(View v) {
        while (v != null) {
            if (v == searchTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    boolean inSearchOrderTabs(View v) {
        while (v != null) {
            if (v == searchSortTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    void focusTypeTab() {
        if (searchTabViews == null || searchType < 0 || searchType >= searchTabViews.length) return;
        TextView tv = searchTabViews[searchType];
        if (tv != null) tv.requestFocus();
    }

    void focusOrderTab() {
        if (searchOrderViews == null || searchOrder < 0 || searchOrder >= searchOrderViews.length) return;
        TextView tv = searchOrderViews[searchOrder];
        if (tv != null) tv.requestFocus();
    }
}
