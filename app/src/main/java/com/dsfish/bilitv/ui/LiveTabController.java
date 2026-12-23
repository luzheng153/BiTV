package com.dsfish.bilitv.ui;

import com.dsfish.bilitv.AppLog;

import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Diag;

import java.util.ArrayList;
import java.util.List;

/**
 * 首页「直播」Tab 的频道 / 分区菜单。
 *
 * 负责分区树加载、一二级菜单的渲染与选中样式、横向焦点移动与滚动跟焦、菜单显隐；列表内容由 Host 刷新。
 */
final class LiveTabController {

    interface Host {
        boolean isUiAlive();

        void reloadList();
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final LinearLayout liveTabs;
    private final LinearLayout liveSubTabs;

    private List<BiliApi.LiveArea> liveAreas = new ArrayList<>();
    private int liveParentIdx = -1;
    private int liveChildIdx = 0;
    private boolean liveAreasLoaded = false;
    private List<TextView> liveParentViews = new ArrayList<>();
    private List<TextView> liveChildViews = new ArrayList<>();
    /** 焦点落在第几个频道 / 分区上（用于跨级返回时定位；和「已选中的」可以不同） */
    private int liveParentFocusIdx = -1;
    private int liveChildFocusIdx = 0;
    private int liveAreasReqSeq = 0;
    private Async.Job areasJob;

    LiveTabController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.liveTabs = activity.findViewById(R.id.live_tabs);
        this.liveSubTabs = activity.findViewById(R.id.live_sub_tabs);
    }

    /** 当前页面顶栏下面是否有直播频道菜单 */
    boolean hasVisibleMenu() {
        return liveTabs != null && liveTabs.getVisibility() == View.VISIBLE && !liveParentViews.isEmpty();
    }

    /** 直播页且分区已加载、菜单可见时，菜单键可循环切换频道 */
    boolean canCycleChannels() {
        return liveTabs != null && liveTabs.getVisibility() == View.VISIBLE && !liveAreas.isEmpty();
    }

    int getParentIdx() {
        return liveParentIdx;
    }

    int getChildIdx() {
        return liveChildIdx;
    }

    List<BiliApi.LiveArea> getAreas() {
        return liveAreas;
    }

    int areaCount() {
        return liveAreas.size();
    }

    String areaName(int idx) {
        return liveAreas.get(idx).name;
    }

    boolean isSubMenuVisible() {
        return liveSubTabs != null && liveSubTabs.getVisibility() == View.VISIBLE
                && !liveChildViews.isEmpty();
    }

    /** 切 Tab 时同步整块菜单与两行横向滚动条的显隐；首次进入直播 Tab 才拉分区树。 */
    void onTabVisibility(boolean showLive) {
        if (liveTabs != null) liveTabs.setVisibility(showLive ? View.VISIBLE : View.GONE);
        View liveScroll = activity.findViewById(R.id.live_tabs_scroll);
        if (liveScroll != null) liveScroll.setVisibility(showLive ? View.VISIBLE : View.GONE);
        View liveSubScroll = activity.findViewById(R.id.live_sub_tabs_scroll);
        if (liveSubScroll != null) {
            liveSubScroll.setVisibility(showLive && liveParentIdx >= 0
                    ? View.VISIBLE : View.GONE);
        }
        if (liveSubTabs != null) {
            liveSubTabs.setVisibility(showLive && liveParentIdx >= 0 ? View.VISIBLE : View.GONE);
        }
        if (showLive && !liveAreasLoaded) {
            liveAreasLoaded = true;
            loadLiveAreas();
        }
    }

    /** 首次进直播 Tab 拉分区树，渲染一级菜单（推荐 + 各频道） */
    private void loadLiveAreas() {
        final int seq = ++liveAreasReqSeq;
        if (areasJob != null) areasJob.cancel();
        areasJob = Async.go(activity, new Async.Task<List<BiliApi.LiveArea>>() {
            @Override
            public List<BiliApi.LiveArea> run() throws Exception {
                return BiliApi.liveAreaList();
            }
        }, new Async.Callback<List<BiliApi.LiveArea>>() {
            @Override
            public void onSuccess(List<BiliApi.LiveArea> areas) {
                if (!host.isUiAlive() || seq != liveAreasReqSeq) return;
                liveAreas = areas == null ? new ArrayList<BiliApi.LiveArea>() : areas;
                AppLog.i("BiliTV", "liveAreas loaded n=" + liveAreas.size()
                        + " thread=" + Thread.currentThread().getName());
                renderLiveParentTabs();
                renderLiveSubTabs();
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive() || seq != liveAreasReqSeq) return;
                // 失败要把标记放回去，否则「直播分区」这一栏永远空着，只能重启 App
                liveAreasLoaded = false;
                Diag.recordApiError("直播分区", e);
                Toast.makeText(activity, "分区列表获取失败", Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 一级菜单：第一项「推荐」（原有推荐流），后面是各频道 */
    private void renderLiveParentTabs() {
        if (liveTabs == null) return;
        AppLog.i("BiliTV", "renderLiveParent n=" + (liveAreas.size() + 1)
                + " vis=" + liveTabs.getVisibility() + " thread=" + Thread.currentThread().getName());
        liveTabs.removeAllViews();
        liveParentViews.clear();
        String[] names = new String[liveAreas.size() + 1];
        names[0] = "推荐";
        for (int i = 0; i < liveAreas.size(); i++) names[i + 1] = liveAreas.get(i).name;
        for (int i = 0; i < names.length; i++) {
            final int idx = i - 1;      // 0 = 推荐 = liveParentIdx -1
            TextView tv = new TextView(activity);
            tv.setText(names[i]);
            SubTabStyle.apply(activity, tv, liveParentIdx == idx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectLiveParent(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        liveParentFocusIdx = idx;
                        scrollLiveIntoView(R.id.live_tabs_scroll, v);   // v3.0：只跟焦点滚，不刷列表
                    }
                }
            });
            tv.setPadding(tv.getPaddingLeft(), SubTabStyle.dp(activity, 6),
                    tv.getPaddingRight(), SubTabStyle.dp(activity, 6));
            liveTabs.addView(tv);
            liveParentViews.add(tv);
        }
        AppLog.i("BiliTV", "renderLiveParent children=" + liveTabs.getChildCount());
    }

    /** 二级菜单：「全部」+ 该频道下的二级分区 */
    private void renderLiveSubTabs() {
        if (liveSubTabs == null) return;
        liveSubTabs.removeAllViews();
        liveChildViews.clear();
        if (liveParentIdx < 0 || liveParentIdx >= liveAreas.size()) return;
        BiliApi.LiveArea parent = liveAreas.get(liveParentIdx);
        String[] names = new String[parent.children.size() + 1];
        names[0] = "全部";
        for (int i = 0; i < parent.children.size(); i++) names[i + 1] = parent.children.get(i).name;
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            TextView tv = new TextView(activity);
            tv.setText(names[i]);
            SubTabStyle.apply(activity, tv, liveChildIdx == idx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectLiveChild(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        liveChildFocusIdx = idx;
                        scrollLiveIntoView(R.id.live_sub_tabs_scroll, v);   // v3.0：只跟焦点滚，不刷列表
                    }
                }
            });
            liveSubTabs.addView(tv);
            liveChildViews.add(tv);
        }
    }

    /** 菜单行内左右移动焦点；目标越界不动 */
    void moveParentFocus(View current, int delta) {
        moveLiveFocus(liveParentViews, current, delta);
    }

    void moveChildFocus(View current, int delta) {
        moveLiveFocus(liveChildViews, current, delta);
    }

    private void moveLiveFocus(List<TextView> views, View current, int delta) {
        int idx = views.indexOf(current);
        if (idx < 0) return;
        int target = idx + delta;
        if (target < 0 || target >= views.size()) return;
        views.get(target).requestFocus();
    }

    /** 把焦点放到二级分区菜单「焦点停过的那一格」上（v3.0：不跟着选中走） */
    void focusChildTab() {
        int i = (liveChildFocusIdx >= 0 && liveChildFocusIdx < liveChildViews.size())
                ? liveChildFocusIdx : liveChildIdx;
        if (i >= 0 && i < liveChildViews.size()) {
            liveChildViews.get(i).requestFocus();
        } else if (!liveChildViews.isEmpty()) {
            liveChildViews.get(0).requestFocus();
        }
    }

    /** 把焦点放到一级菜单焦点所在的那一格（v3.0：焦点不再等于选中，回来按焦点格恢复） */
    void focusParentTab() {
        int i = (liveParentFocusIdx >= 0 ? liveParentFocusIdx : liveParentIdx) + 1;
        if (i < 0) i = liveParentIdx + 1;
        if (i >= 0 && i < liveParentViews.size()) {
            liveParentViews.get(i).requestFocus();
        } else if (liveTabs != null && liveTabs.getChildCount() > 0) {
            liveTabs.getChildAt(0).requestFocus();
        }
    }

    /**
     * 换一级频道（v2.8：焦点滑过去就换，按确定键也换）。
     * 焦点原样留在菜单行上——用户是「在菜单里逛」，不该被丢进下面的列表。
     */
    void selectLiveParent(int idx) {
        if (idx == liveParentIdx) return;
        boolean keepFocus = inParentTabs(activity.getCurrentFocus());
        liveParentIdx = idx;
        liveChildIdx = 0;
        liveChildFocusIdx = 0;
        liveParentFocusIdx = idx;
        View parentScroll = activity.findViewById(R.id.live_tabs_scroll);
        int keepScrollX = parentScroll == null ? 0 : parentScroll.getScrollX();
        renderLiveParentTabs();
        renderLiveSubTabs();
        // 重建后横向滚动会被冲回 0，按原位置放回去，别让整行「刷」一下跳到最左
        if (parentScroll != null) parentScroll.scrollTo(keepScrollX, 0);
        View liveSubScroll = activity.findViewById(R.id.live_sub_tabs_scroll);
        if (liveSubScroll != null) {
            liveSubScroll.setVisibility(idx >= 0 ? View.VISIBLE : View.GONE);
        }
        if (liveSubTabs != null) {
            liveSubTabs.setVisibility(idx >= 0 ? View.VISIBLE : View.GONE);
        }
        host.reloadList();
        // 重建过菜单行，焦点会掉到窗口默认位置，放回原来那一格
        if (keepFocus) {
            int i = idx + 1;
            if (i >= 0 && i < liveParentViews.size()) liveParentViews.get(i).requestFocus();
        }
    }

    void selectLiveChild(int idx) {
        if (liveParentIdx < 0 || idx == liveChildIdx) return;
        liveChildIdx = idx;
        liveChildFocusIdx = idx;
        updateLiveTabStyles();
        host.reloadList();
    }

    /** 只改一二级菜单的选中样式，不重建行（重建会把横向滚动和焦点一起冲掉） */
    private void updateLiveTabStyles() {
        for (int i = 0; i < liveParentViews.size(); i++)
            SubTabStyle.apply(activity, liveParentViews.get(i), liveParentIdx == i - 1);
        for (int i = 0; i < liveChildViews.size(); i++)
            SubTabStyle.apply(activity, liveChildViews.get(i), liveChildIdx == i);
    }

    /** 焦点是否在直播一级频道菜单里 */
    boolean inParentTabs(View v) {
        while (v != null) {
            if (v == liveTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 焦点是否在直播二级分区菜单里 */
    boolean inSubTabs(View v) {
        while (v != null) {
            if (v == liveSubTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 横向菜单行：让拿到焦点的那一格滚进可视范围，且与左右边缘始终保持一格距离（v3.0） */
    private void scrollLiveIntoView(int scrollId, View v) {
        View sc = activity.findViewById(scrollId);
        if (!(sc instanceof HorizontalScrollView) || v == null) return;
        HorizontalScrollView hs = (HorizontalScrollView) sc;
        int width = hs.getWidth();
        if (width <= 0) return;
        int margin = Math.max(SubTabStyle.dp(activity, 24), v.getWidth());   // 预滚一格，焦点永远差一个 tab 到边
        int left = v.getLeft() - margin;
        int right = v.getRight() + margin;
        int viewLeft = hs.getScrollX();
        int viewRight = viewLeft + width;
        if (left < viewLeft) {
            hs.smoothScrollTo(Math.max(0, left), 0);
        } else if (right > viewRight) {
            hs.smoothScrollTo(Math.max(0, right - width), 0);
        }
    }

    void destroy() {
        liveAreasReqSeq++;
        if (areasJob != null) {
            areasJob.cancel();
            areasJob = null;
        }
    }
}

