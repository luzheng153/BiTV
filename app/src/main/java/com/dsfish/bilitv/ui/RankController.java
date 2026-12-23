package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.dsfish.bilitv.R;

import java.util.ArrayList;
import java.util.List;

/**
 * 首页「排行榜」Tab 的分类菜单。
 *
 * 负责 21 个排行榜分类的静态表、菜单渲染、选中样式、焦点路由、连按防抖；列表刷新通过 Host 回到 MainActivity。
 */
final class RankController {

    interface Host {
        void reloadRankList();
    }

    /**
     * 排行榜分类：完全照抄 PiliPlus 的 lib/models/common/rank_type.dart（21 项，顺序一致）。
     * KIND 决定走哪个接口（PiliPlus lib/pages/rank/zone/controller.dart 的三分支）：
     *   0 = rid 有值 → /x/web-interface/ranking/v2?rid=VALUE&type=all
     *   1 = seasonType == 1（番剧）→ /pgc/web/rank/list?day=3&season_type=VALUE，读 result.list
     *   2 = 其余 seasonType → /pgc/season/rank/web/list?day=3&season_type=VALUE，读 data.list
     * PiliPlus 的 rid 是 1001~1024 这套新分区号，不是网页版侧栏的 1/3/4/5/36…
     */
    static final String[] NAMES = {
            "全站", "番剧", "国创", "动画", "音乐", "舞蹈", "游戏", "知识", "科技",
            "运动", "汽车", "美食", "动物", "鬼畜", "时尚", "娱乐", "影视",
            "记录", "电影", "剧集", "综艺"
    };
    static final int[] KIND = {
            0, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 2, 2
    };
    static final int[] VALUE = {
            0, 1, 4, 1005, 1003, 1004, 1008, 1010, 1012,
            1018, 1013, 1020, 1024, 1007, 1014, 1002, 1001,
            3, 2, 5, 7
    };
    static final int DEFAULT = 0;   // 默认「全站」

    private final AppCompatActivity activity;
    private final Host host;

    private final LinearLayout rankTabs;
    private final List<TextView> rankTabViews = new ArrayList<>();
    private int rankIdx = DEFAULT;
    /** 焦点停留的分类（仅焦点，不切换数据；按确定键才真正换榜） */
    private int rankFocusIdx = DEFAULT;
    /** 分类切换序号：晚回来的旧分类结果靠这个丢弃 */
    private int rankSeq = 0;

    RankController(AppCompatActivity activity, Host host) {
        this.activity = activity;
        this.host = host;
        this.rankTabs = activity.findViewById(R.id.rank_tabs);
        renderRankTabs();
    }

    int getIdx() {
        return rankIdx;
    }

    int getSeq() {
        return rankSeq;
    }

    boolean hasVisibleMenu() {
        return rankTabs != null && rankTabs.getVisibility() == View.VISIBLE && !rankTabViews.isEmpty();
    }

    /** 切 Tab 时同步分类行显隐；离开排行榜时取消还没发出的分类切换请求。 */
    void onTabVisibility(boolean showRank) {
        if (rankTabs != null) rankTabs.setVisibility(showRank ? View.VISIBLE : View.GONE);
        View rankScroll = activity.findViewById(R.id.rank_tabs_scroll);
        if (rankScroll != null) rankScroll.setVisibility(showRank ? View.VISIBLE : View.GONE);
    }

    private void renderRankTabs() {
        if (rankTabs == null) return;
        rankTabs.removeAllViews();
        rankTabViews.clear();
        for (int i = 0; i < NAMES.length; i++) {
            final int idx = i;
            TextView tv = new TextView(activity);
            tv.setText(NAMES[i]);
            SubTabStyle.apply(activity, tv, i == rankIdx);
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectRank(idx);
                }
            });
            tv.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    FocusEffect.INSTANCE.onFocusChange(v, hasFocus);
                    if (hasFocus) {
                        rankFocusIdx = idx;
                        scrollRankIntoView(v);
                    }
                }
            });
            rankTabs.addView(tv);
            rankTabViews.add(tv);
        }
    }

    /** 点分类：换榜 + 重拉第一页（同 Tab 内切换，不能被 loadingTab 挡掉） */
    void selectRank(int idx) {
        if (idx < 0 || idx >= NAMES.length) return;
        boolean changed = idx != rankIdx;
        rankIdx = idx;
        rankFocusIdx = idx;
        rankSeq++;               // 让在飞的旧分类结果作废
        updateRankTabStyle();
        host.reloadRankList();
        if (changed) {
            Toast.makeText(activity, "排行榜：" + NAMES[idx], Toast.LENGTH_SHORT).show();
        }
    }

    /** 分类选中态：选中的粉色，其余半透明（和影视二级菜单同款） */
    private void updateRankTabStyle() {
        if (rankTabViews == null) return;
        for (int i = 0; i < rankTabViews.size(); i++) {
            TextView tv = rankTabViews.get(i);
            if (tv == null) continue;
            boolean on = i == rankIdx;
            tv.setSelected(on);
            tv.setAlpha(on ? 1.0f : 0.6f);
            tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
        }
    }

    boolean inRankTabs(View v) {
        while (v != null) {
            if (v == rankTabs) return true;
            if (!(v.getParent() instanceof View)) return false;
            v = (View) v.getParent();
        }
        return false;
    }

    /** 分类行内左右移动焦点；只移动焦点，按确定键才换榜并刷新 */
    void moveRankFocus(int delta) {
        int idx = rankFocusIdx + delta;
        if (idx < 0 || idx >= rankTabViews.size()) return;
        rankFocusIdx = idx;
        scrollRankIntoView(rankTabViews.get(idx));
        rankTabViews.get(idx).requestFocus();
    }

    /** 把焦点放到当前停留的分类上 */
    void focusRankTab() {
        int idx = rankFocusIdx;
        if (idx >= 0 && idx < rankTabViews.size()) {
            rankTabViews.get(idx).requestFocus();
        } else if (rankTabs != null && rankTabs.getChildCount() > 0) {
            rankTabs.getChildAt(0).requestFocus();
        }
    }

    /** 分类标签滚进可视范围，左右各留 24dp 余量 */
    private void scrollRankIntoView(View v) {
        View sc = activity.findViewById(R.id.rank_tabs_scroll);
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
    }
}
