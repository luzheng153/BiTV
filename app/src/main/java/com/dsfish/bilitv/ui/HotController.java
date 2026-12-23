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
 * 首页「热门」Tab：热门视频 / 每周必看二级菜单与期数行。
 *
 * 负责期数列表加载与缓存、二级菜单与期数行的渲染、选中样式、焦点路由与期数切换防抖；
 * 列表数据刷新（清空 + 重新 loadMore）通过 Host 回到 MainActivity。
 */
final class HotController {

    static final int MODE_VIDEO = 0;
    static final int MODE_WEEKLY = 1;

    interface Host {
        boolean isUiAlive();

        boolean isCurrentTabHot();

        void reloadHotList();

        void showLoadingEmpty();
    }

    /** 期数行：只铺最新 24 期（接口一共 402 期，遥控器走不完） */
    private static final int WEEKLY_MAX = 24;

    private final AppCompatActivity activity;
    private final Host host;

    private final LinearLayout hotTabs;
    private final LinearLayout weeklyTabs;
    private final TextView hotVideoTab;
    private final TextView hotWeeklyTab;
    private final List<TextView> weeklyTabViews = new ArrayList<>();

    private int hotMode = MODE_VIDEO;
    private List<BiliApi.Series> weeklySeries = null;
    private int weeklyIdx = 0;
    /** 焦点停留的期数（仅焦点，不切数据；按确定键才真正切换） */
    private int weeklyFocusIdx = 0;
    private boolean weeklyLoading = false;
    private int weeklyReqSeq = 0;
    private Async.Job weeklyJob;
    /** 热门列表代际：换模式 / 换期时自增，晚回来的旧请求结果丢弃 */
    private int hotSeq = 0;

    HotController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.hotTabs = activity.findViewById(R.id.hot_tabs);
        this.weeklyTabs = activity.findViewById(R.id.weekly_tabs);
        this.hotVideoTab = activity.findViewById(R.id.hot_video);
        this.hotWeeklyTab = activity.findViewById(R.id.hot_weekly);

        hotVideoTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectHotMode(MODE_VIDEO);
            }
        });
        hotVideoTab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
            }
        });
        hotWeeklyTab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectHotMode(MODE_WEEKLY);
            }
        });
        hotWeeklyTab.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View v, boolean hasFocus) {
                FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
            }
        });
        updateHotTabStyle();
    }

    int getMode() {
        return hotMode;
    }

    int getSeq() {
        return hotSeq;
    }

    /** 当前选中的期号；期数还没拉回来时返回 0，loadMore 会退回普通热门 */
    int weeklyNumber() {
        if (weeklySeries == null || weeklySeries.isEmpty()) return 0;
        if (weeklyIdx < 0 || weeklyIdx >= weeklySeries.size()) return 0;
        return weeklySeries.get(weeklyIdx).number;
    }

    boolean isHotMenuVisible() {
        return hotTabs != null && hotTabs.getVisibility() == View.VISIBLE;
    }

    boolean isWeeklyRowVisible() {
        return hotMode == MODE_WEEKLY && weeklyTabs != null
                && weeklyTabs.getVisibility() == View.VISIBLE && !weeklyTabViews.isEmpty();
    }

    /** 切 Tab 时同步热门菜单 / 周期间隔行显隐；离开热门时取消还没发出的期数切换请求。 */
    void onTabVisibility(boolean showHot) {
        boolean showWeekly = showHot && hotMode == MODE_WEEKLY;
        if (hotTabs != null) hotTabs.setVisibility(showHot ? View.VISIBLE : View.GONE);
        if (weeklyTabs != null) weeklyTabs.setVisibility(showWeekly ? View.VISIBLE : View.GONE);
        View weeklyScroll = activity.findViewById(R.id.weekly_tabs_scroll);
        if (weeklyScroll != null) weeklyScroll.setVisibility(showWeekly ? View.VISIBLE : View.GONE);
    }

    /** 点二级菜单：切「热门视频」/「每周必看」 */
    void selectHotMode(int m) {
        if (m == hotMode) return;
        hotMode = m;
        hotSeq++;                                  // 在飞的旧结果作废
        updateHotTabStyle();
        boolean weekly = m == MODE_WEEKLY;
        if (weeklyTabs != null) weeklyTabs.setVisibility(weekly ? View.VISIBLE : View.GONE);
        View weeklyScroll = activity.findViewById(R.id.weekly_tabs_scroll);
        if (weeklyScroll != null) weeklyScroll.setVisibility(weekly ? View.VISIBLE : View.GONE);
        if (weekly) loadWeeklySeries();            // 有缓存就直接渲染，不再请求
        // 期数还没到就先显示「加载中」，别先闪一屏热门视频；到了再由 onSuccess 重拉
        if (!weekly || weeklySeries != null) host.reloadHotList();
        else host.showLoadingEmpty();
        Toast.makeText(activity, weekly ? "每周必看" : "热门视频", Toast.LENGTH_SHORT).show();
    }

    /** 期数列表只拉一次，之后缓存在内存里；切 Tab 不会重复请求 */
    private void loadWeeklySeries() {
        if (weeklySeries != null) {
            renderWeeklyTabs();
            return;
        }
        if (weeklyLoading) return;
        weeklyLoading = true;
        final int seq = ++weeklyReqSeq;
        if (weeklyJob != null) weeklyJob.cancel();
        weeklyJob = Async.go(activity, new Async.Task<List<BiliApi.Series>>() {
            @Override
            public List<BiliApi.Series> run() throws Exception {
                return BiliApi.popularSeriesList();
            }
        }, new Async.Callback<List<BiliApi.Series>>() {
            @Override
            public void onSuccess(List<BiliApi.Series> list) {
                if (!host.isUiAlive() || seq != weeklyReqSeq) return;
                weeklyLoading = false;
                if (list == null || list.isEmpty()) {
                    weeklySeries = null;
                    if (hotMode == MODE_WEEKLY) {
                        fallbackToVideo("每周必看期数获取失败，已切回热门视频");
                    }
                    return;
                }
                weeklySeries = list;
                AppLog.i("BiliTV", "weekly series n=" + weeklySeries.size()
                        + " first=" + weeklySeries.get(0).name);
                renderWeeklyTabs();
                // 期数回来之前不知道拉哪一期，这里补一次
                if (host.isCurrentTabHot() && hotMode == MODE_WEEKLY) host.reloadHotList();
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive() || seq != weeklyReqSeq) return;
                weeklyLoading = false;
                Diag.recordApiError("每周必看期数", e);
                weeklySeries = null;       // 失败不缓存空结果，下次切「每周必看」还能重试
                if (hotMode == MODE_WEEKLY) {
                    String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                    fallbackToVideo("每周必看：" + msg + "，已切回热门视频");
                }
            }
        });
    }

    /** 每周必看失败 / 空数据时退回普通热门，别让整页停在「加载中」或错把热门当每周必看。 */
    private void fallbackToVideo(String message) {
        weeklySeries = null;
        weeklyLoading = false;
        hotMode = MODE_VIDEO;
        hotSeq++;
        updateHotTabStyle();
        if (weeklyTabs != null) {
            weeklyTabs.removeAllViews();
            weeklyTabs.setVisibility(View.GONE);
        }
        weeklyTabViews.clear();
        View ws = activity.findViewById(R.id.weekly_tabs_scroll);
        if (ws != null) ws.setVisibility(View.GONE);
        if (message != null && host.isUiAlive()) {
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        }
        if (host.isCurrentTabHot()) host.reloadHotList();
    }

    /** 期数行：只铺最新 WEEKLY_MAX 期（接口一共 402 期，遥控器走不完） */
    private void renderWeeklyTabs() {
        if (weeklyTabs == null) return;
        weeklyTabs.removeAllViews();
        weeklyTabViews.clear();
        if (weeklySeries == null || weeklySeries.isEmpty()) return;
        int n = Math.min(weeklySeries.size(), WEEKLY_MAX);
        for (int i = 0; i < n; i++) {
            final int idx = i;
            BiliApi.Series s = weeklySeries.get(i);
            TextView tv = new TextView(activity);
            tv.setText("第" + s.number + "期");
            SubTabStyle.apply(activity, tv, i == weeklyIdx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectWeekly(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        weeklyFocusIdx = idx;
                        scrollWeeklyIntoView(v);
                    }
                }
            });
            weeklyTabs.addView(tv);
            weeklyTabViews.add(tv);
        }
        updateWeeklyTabStyle();
    }

    /** 点某一期：换期 + 重拉第一页 */
    void selectWeekly(int idx) {
        if (weeklySeries == null || idx < 0 || idx >= weeklySeries.size()) return;
        if (idx == weeklyIdx) return;
        weeklyIdx = idx;
        weeklyFocusIdx = idx;
        hotSeq++;
        updateWeeklyTabStyle();
        host.reloadHotList();
        BiliApi.Series s = weeklySeries.get(idx);
        Toast.makeText(activity, "第" + s.number + "期 " + s.subject, Toast.LENGTH_SHORT).show();
    }

    /** 二级菜单选中态：选中粉色加粗，其余半透明 */
    private void updateHotTabStyle() {
        if (hotVideoTab == null || hotWeeklyTab == null) return;
        hotVideoTab.setSelected(hotMode == MODE_VIDEO);
        hotVideoTab.setAlpha(hotMode == MODE_VIDEO ? 1.0f : 0.6f);
        hotVideoTab.setTextColor(hotMode == MODE_VIDEO ? 0xFFFF9EC4 : 0xFFEDEDED);
        hotWeeklyTab.setSelected(hotMode == MODE_WEEKLY);
        hotWeeklyTab.setAlpha(hotMode == MODE_WEEKLY ? 1.0f : 0.6f);
        hotWeeklyTab.setTextColor(hotMode == MODE_WEEKLY ? 0xFFFF9EC4 : 0xFFEDEDED);
    }

    /** 期数选中态 */
    private void updateWeeklyTabStyle() {
        for (int i = 0; i < weeklyTabViews.size(); i++) {
            TextView tv = weeklyTabViews.get(i);
            if (tv == null) continue;
            boolean on = i == weeklyIdx;
            tv.setSelected(on);
            tv.setAlpha(on ? 1.0f : 0.6f);
            tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    boolean inHotTabs(View v) {
        return v != null && hotTabs != null && v.getParent() == hotTabs;
    }

    boolean inWeeklyTabs(View v) {
        while (v != null) {
            if (v == weeklyTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 期数行内左右移动焦点；只移动焦点，按确定键才切换并刷新 */
    void moveWeeklyFocus(int delta) {
        int idx = weeklyFocusIdx + delta;
        if (idx < 0 || idx >= weeklyTabViews.size()) return;
        weeklyFocusIdx = idx;
        weeklyTabViews.get(idx).requestFocus();
    }

    /** 二级菜单只有两格，左右手工互切 */
    void moveHotFocus(View current) {
        TextView target = current == hotVideoTab ? hotWeeklyTab : hotVideoTab;
        if (target != null) target.requestFocus();
    }

    /** 把焦点放到当前停留的期上 */
    void focusWeeklyTab() {
        int idx = weeklyFocusIdx;
        if (idx >= 0 && idx < weeklyTabViews.size()) {
            weeklyTabViews.get(idx).requestFocus();
        } else if (weeklyTabs != null && weeklyTabs.getChildCount() > 0) {
            weeklyTabs.getChildAt(0).requestFocus();
        }
    }

    /** 把焦点放到二级菜单当前项上 */
    void focusHotTab() {
        TextView t = hotMode == MODE_WEEKLY ? hotWeeklyTab : hotVideoTab;
        if (t != null) t.requestFocus();
    }

    /** 期数标签滚进可视范围 */
    private void scrollWeeklyIntoView(View v) {
        View sc = activity.findViewById(R.id.weekly_tabs_scroll);
        if (!(sc instanceof HorizontalScrollView) || v == null) return;
        HorizontalScrollView hs = (HorizontalScrollView) sc;
        int left = v.getLeft() - SubTabStyle.dp(activity, 24);
        int right = v.getRight() + SubTabStyle.dp(activity, 24);
        int viewLeft = hs.getScrollX();
        int viewRight = viewLeft + hs.getWidth();
        if (left < viewLeft) {
            hs.smoothScrollTo(Math.max(0, left), 0);
        } else if (right > viewRight) {
            hs.smoothScrollTo(Math.max(0, right - hs.getWidth()), 0);
        }
    }

    void destroy() {
        weeklyReqSeq++;
        weeklyLoading = false;
        if (weeklyJob != null) {
            weeklyJob.cancel();
            weeklyJob = null;
        }
    }
}


