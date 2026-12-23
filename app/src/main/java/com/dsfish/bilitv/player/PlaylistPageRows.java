package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;

/**
 * 播放列表面板上半区的分 P / 合集剧集行渲染与翻页状态。
 * 只负责当前页行的展示、分页指示和点击选择；标题、相关推荐和自动连播由 PlaylistController 协调。
 */
final class PlaylistPageRows {

    interface Host {
        void playPage(int page);
    }

    private final Activity activity;
    private final LinearLayout nextItems;
    private final ScrollView nextScroll;
    private final TextView nextPageView;
    private final PlaylistPages pages;
    private final Host host;

    private int listPage = 0;
    /** 用户手动左右翻过页：再次打开面板时停留在上次翻到的页 */
    private boolean listPageRemembered = false;

    PlaylistPageRows(Activity activity, LinearLayout nextItems, ScrollView nextScroll,
                     TextView nextPageView, PlaylistPages pages, Host host) {
        this.activity = activity;
        this.nextItems = nextItems;
        this.nextScroll = nextScroll;
        this.nextPageView = nextPageView;
        this.pages = pages;
        this.host = host;
    }

    int getListPage() {
        return listPage;
    }

    /** 打开面板时定位到当前集所在页；用户手动翻过页则记住上次翻到的页。 */
    void prepareForShow() {
        int pageCount = Math.max(1, (pages.size() + PlaylistPages.PAGE_SIZE - 1) / PlaylistPages.PAGE_SIZE);
        if (listPageRemembered && pages.size() > PlaylistPages.PAGE_SIZE) {
            listPage = Math.max(0, Math.min(listPage, pageCount - 1));
        } else {
            listPage = pages.size() > 1 ? (pages.curPage() - 1) / PlaylistPages.PAGE_SIZE : 0;
        }
    }

    void onPagesLoaded() {
        listPageRemembered = false;
    }

    void resetForVideo() {
        listPage = 0;
        listPageRemembered = false;
    }

    /** 左右键整页翻；返回 true 表示页码已改变，需要调用方重新渲染面板。 */
    boolean turnPage(boolean next) {
        if (pages.size() <= PlaylistPages.PAGE_SIZE) return false;
        int pageCount = (pages.size() + PlaylistPages.PAGE_SIZE - 1) / PlaylistPages.PAGE_SIZE;
        int target = listPage + (next ? 1 : -1);
        if (target < 0 || target >= pageCount) return false;
        listPage = target;
        listPageRemembered = true;
        return true;
    }

    /** 分P 列表：只渲染当前页（PAGE_SIZE 条），左右键整页翻。 */
    void fillRows() {
        final int total = pages.size();
        final int from = listPage * PlaylistPages.PAGE_SIZE;
        final int to = Math.min(total, from + PlaylistPages.PAGE_SIZE);
        if (nextPageView != null) {
            nextPageView.setVisibility(View.VISIBLE);
            int pageCount = Math.max(1, (total + PlaylistPages.PAGE_SIZE - 1) / PlaylistPages.PAGE_SIZE);
            nextPageView.setText("第 " + (listPage + 1) + " / " + pageCount + " 页"
                    + " · " + (from + 1) + "-" + to + " / " + total + " 集"
                    + " · 左右键翻页");
        }
        View curRow = null;
        for (int i = from; i < to; i++) {
            final BiliApi.Pg g = pages.get(i);
            final boolean cur = g.page == pages.curPage();
            String name;
            if (pages.isSeason()) {
                name = "第" + g.page + "集" + (TextUtils.isEmpty(g.part) ? "" : " " + g.part);
            } else {
                name = TextUtils.isEmpty(g.part) ? ("P" + g.page) : ("P" + g.page + " " + g.part);
            }
            String sub = g.durationMs > 0 ? BiliApi.formatDuration(g.durationMs / 1000) : "";
            TextView row = new TextView(activity);
            row.setTag(cur ? Boolean.TRUE : null);
            row.setSelected(cur);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            sb.append(cur ? "▶ " : "   ").append(name);
            if (!sub.isEmpty()) {
                int st = sb.length();
                sb.append("   ").append(sub);
                sb.setSpan(new ForegroundColorSpan(0xFFAAAAAA),
                        st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new AbsoluteSizeSpan(dp(12)),
                        st, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            row.setText(sb);
            row.setTextSize(16);
            row.setTextColor(cur ? 0xFFFFFFFF : 0xFFE8E8E8);
            row.setMaxLines(1);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setPadding(dp(14), dp(11), dp(14), dp(11));
            row.setBackgroundResource(R.drawable.bg_playlist_row);
            row.setFocusable(true);
            // v2.7：手指 / 鼠标点在某一集上，焦点也落到那一集，遥控器接着上下走
            row.setFocusableInTouchMode(true);
            row.setId(View.generateViewId());
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!cur) host.playPage(g.page);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(2);
            nextItems.addView(row, lp);
            if (cur) curRow = row;
        }
        // 上下焦点不越出本页顶部；末格 ↓ 留给焦点系统（下面还接着「相关视频」）
        int n = nextItems.getChildCount();
        for (int i = 0; i < n; i++) {
            View v = nextItems.getChildAt(i);
            if (i == 0) v.setNextFocusUpId(v.getId());
        }
        if (nextScroll != null) nextScroll.scrollTo(0, 0);
        final View focus = curRow != null ? curRow : (n > 0 ? nextItems.getChildAt(0) : null);
        if (focus != null) focus.post(new Runnable() {
            @Override
            public void run() {
                focus.requestFocus();
            }
        });
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}