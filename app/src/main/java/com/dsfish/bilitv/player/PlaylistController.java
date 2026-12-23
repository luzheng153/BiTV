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
import com.dsfish.bilitv.model.CardItem;

import java.util.ArrayList;
import java.util.List;

/**
 * 播放页右侧「播放列表 / 接下来播放」面板。
 *
 * 职责：分 P / 合集剧集列表、整页翻页、面板显示与标题；相关推荐由
 * PlaylistRelatedController 负责，自动连播倒计时由 PlaylistAutoNextController 负责。
 * 不直接改播放器状态：切集/换视频通过 Host 回到 PlayerActivity 处理。
 */
final class PlaylistController {

    interface Host {
        boolean isVideoMode();

        String getBvid();

        void playPage(int page);

        void playVideo(String bvid, String title);

        void setUpMid(long mid);

        void showHud(String text);

        boolean isAlive();
    }

    interface OnFirstRelated {
        void onFirstRelated(CardItem item);
    }

    /** 预取目标：下一 P 的 cid，或合集下一集的 bvid（换视频时 cid 由新视频自己决定）。 */
    static final class NextTarget {
        final String bvid;
        final long cid;

        NextTarget(String bvid, long cid) {
            this.bvid = bvid;
            this.cid = cid;
        }
    }

    /** 播放列表分页：一页 14 条，左右键整页翻 */
    private static final int PAGE_SIZE = 14;

    private final Activity activity;
    private final View playerView;
    private final Host host;
    private final PlaylistRelatedController related;
    private final PlaylistAutoNextController autoNext;

    private final LinearLayout nextPanel;
    private final ScrollView nextScroll;
    private final LinearLayout nextItems;
    private final TextView nextTitle;
    private final TextView nextPageView;
    private final TextView nextHint;

    private int listPage = 0;
    /** 用户手动左右翻过页：再次打开面板时停留在上次翻到的页 */
    private boolean listPageRemembered = false;
    /** 当前视频的分P 列表（播放列表的唯一数据源，不再混相关推荐） */
    private final List<BiliApi.Pg> pages = new ArrayList<>();
    private String pagesBvid = "";
    private int curPage = 1;
    /** pages 是「合集」的剧集（换集要换 bvid），不是同一视频的分P */
    private boolean pagesIsSeason = false;

    PlaylistController(Activity activity, View root, View playerView, Host host) {
        this.activity = activity;
        this.playerView = playerView;
        this.host = host;
        nextPanel = root.findViewById(R.id.next_panel);
        nextScroll = root.findViewById(R.id.next_scroll);
        nextItems = root.findViewById(R.id.next_items);
        nextTitle = root.findViewById(R.id.next_title);
        nextPageView = root.findViewById(R.id.next_page);
        nextHint = root.findViewById(R.id.next_hint);
        this.related = new PlaylistRelatedController(activity, nextItems,
                new PlaylistRelatedController.Host() {
                    @Override
                    public boolean isVideoMode() {
                        return PlaylistController.this.host.isVideoMode();
                    }

                    @Override
                    public String getBvid() {
                        return PlaylistController.this.host.getBvid();
                    }

                    @Override
                    public boolean isAlive() {
                        return PlaylistController.this.host.isAlive();
                    }

                    @Override
                    public boolean isPanelOpen() {
                        return isPanelVisible();
                    }

                    @Override
                    public void playVideo(String bvid, String title) {
                        PlaylistController.this.host.playVideo(bvid, title);
                    }

                    @Override
                    public void setUpMid(long mid) {
                        PlaylistController.this.host.setUpMid(mid);
                    }
                });
        this.autoNext = new PlaylistAutoNextController(new PlaylistAutoNextController.Host() {
            @Override
            public boolean isAlive() {
                return PlaylistController.this.host.isAlive();
            }

            @Override
            public boolean isVideoMode() {
                return PlaylistController.this.host.isVideoMode();
            }

            @Override
            public boolean hasNextItem() {
                return PlaylistController.this.hasNextItem();
            }

            @Override
            public void playNextInList() {
                PlaylistController.this.playNextInList();
            }

            @Override
            public void showPlaylist() {
                PlaylistController.this.show("接下来播放");
            }

            @Override
            public void showAutoNextTitle(int seconds) {
                updateAutoNextTitle(seconds);
            }

            @Override
            public boolean isPanelVisible() {
                return PlaylistController.this.isPanelVisible();
            }
        });
    }

    boolean isPanelVisible() {
        return nextPanel != null && nextPanel.getVisibility() == View.VISIBLE;
    }

    int getPanelLeft() {
        return nextPanel == null ? 0 : nextPanel.getLeft();
    }

    boolean isRelatedTag(Object tag) {
        return related.isRelatedTag(tag);
    }

    int getCurPage() {
        return curPage;
    }

    int getPageCount() {
        return pages.size();
    }

    boolean isPagesSeason() {
        return pagesIsSeason;
    }

    boolean isAutoNextCounting() {
        return autoNext.isCounting();
    }

    void setCurPage(int page) {
        curPage = page;
    }

    /** 全量滚动列表使用分页展示：当前页从 1 开始。 */
    int getListPage() {
        return listPage;
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」。 */
    String fullTitle(String title) {
        StringBuilder sb = new StringBuilder();
        if (!TextUtils.isEmpty(title)) sb.append(title);
        if (pages.size() > 1 && curPage >= 1 && curPage <= pages.size()) {
            BiliApi.Pg g = pages.get(curPage - 1);
            String ep = pagesIsSeason
                    ? ("第" + g.page + "集")
                    : ("P" + g.page);
            if (!TextUtils.isEmpty(g.part) && !sb.toString().contains(g.part)) {
                sb.append(sb.length() > 0 ? "\n" : "").append(ep).append(" ").append(g.part);
            }
        }
        return sb.toString();
    }

    /** 右侧面板：播放列表（按 P）+ 相关视频。单 P 视频没有分 P 时整个面板就是相关视频。 */
    void show(String titleText) {
        if (nextPanel == null) return;
        if (!host.isVideoMode()) {
            if ("播放列表".equals(titleText)) host.showHud("只有普通视频有播放列表");
            return;
        }
        if (pages.size() > 1) {
            String unit = pagesIsSeason ? " 集（当前 第" + curPage + "集）" : " P（当前 P" + curPage + "）";
            titleText = (titleText == null ? "播放列表" : titleText)
                    + " · 共 " + pages.size() + unit;
        } else {
            // 单 P / 非分P 视频：面板显示相关视频
            titleText = "接下来播放".equals(titleText) ? "接下来播放 · 相关视频" : "相关视频";
        }
        nextTitle.setText(titleText);
        if (nextPageView != null) {
            nextPageView.setVisibility(pages.size() > 1 ? View.VISIBLE : View.GONE);
        }
        if (nextHint != null) {
            nextHint.setText(pages.size() > 1
                    ? "上下键选集/相关视频 · 左右键翻页 · 菜单键关闭"
                    : "上下键选择 · 确定播放 · 菜单键关闭");
        }
        // 打开时定位到当前集所在页；用户手动翻过页则记住上次翻到的页
        int pageCount = Math.max(1, (pages.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (listPageRemembered && pages.size() > PAGE_SIZE) {
            listPage = Math.max(0, Math.min(listPage, pageCount - 1));
        } else {
            listPage = pages.size() > 1 ? (curPage - 1) / PAGE_SIZE : 0;
        }
        related.loadIfNeeded();
        fillNextRows();
        // 播放页 / 直播页不加任何过渡动画：面板直接显示（保持原效果）
        nextPanel.setVisibility(View.VISIBLE);
        // 焦点默认落在当前 P 上（单 P 视频落在相关视频第一条），方便就近选下一集
        View focus = null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.getTag() != null && Boolean.TRUE.equals(v.getTag())) {
                focus = v;
                break;
            }
        }
        if (focus == null) focus = firstFocusableInNextItems();
        if (focus != null) focus.requestFocus();
    }

    void hide() {
        if (nextPanel == null) return;
        stopAutoNext();
        nextPanel.setVisibility(View.GONE);
        if (playerView != null) playerView.requestFocus();
    }

    /** 还有没有下一 P（单 P / 最后一个 P 都没有下一条）。 */
    boolean hasNextItem() {
        return pages.size() > 1 && curPage < pages.size();
    }

    /**
     * 当前视频的下一 P / 合集下一集。与 playNextInList 的跳转规则保持一致：
     * 同一视频的分P带 cid；合集下一集走 playVideo(bvid)，cid 置 0。
     */
    NextTarget nextPageTarget() {
        if (pages.size() <= 1 || curPage >= pages.size()) return null;
        BiliApi.Pg g = pages.get(curPage);
        if (g == null) return null;
        if (!TextUtils.isEmpty(g.bvid)) {
            return new NextTarget(g.bvid, 0);
        }
        if (TextUtils.isEmpty(pagesBvid)) return null;
        return new NextTarget(pagesBvid, g.cid);
    }

    /** 单 P / 最后一 P 播完后，下一条是相关推荐第一条；这里提前触发相关推荐加载并回调第一条。 */
    void requestFirstRelated(final OnFirstRelated cb) {
        if (cb == null) return;
        related.requestFirstRelated(new PlaylistRelatedController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                cb.onFirstRelated(item);
            }
        });
    }

    /** 播完后的自动连播 / 面板展示策略。 */
    void onPlaybackEnded() {
        autoNext.onPlaybackEnded();
    }

    void stopAutoNext() {
        autoNext.stop();
    }

    private void updateAutoNextTitle(int autoNextLeft) {
        if (nextTitle == null || autoNextLeft <= 0) return;
        String next = nextItemTitle();
        nextTitle.setText("接下来播放：" + next + "（" + autoNextLeft + " 秒后自动切换）");
    }

    /** 下一条的标题：只认下一个 P。 */
    private String nextItemTitle() {
        if (pages.size() > 1 && curPage < pages.size()) {
            BiliApi.Pg g = pages.get(curPage);       // 列表下标 = page - 1
            if (pagesIsSeason) {
                return "第" + g.page + "集" + (TextUtils.isEmpty(g.part) ? "" : " " + g.part);
            }
            return TextUtils.isEmpty(g.part) ? ("P" + g.page) : ("P" + g.page + " " + g.part);
        }
        return "暂无下一条";
    }

    /** 播完（或用户没操作）时切下一条：只按 P 顺序走。 */
    private void playNextInList() {
        if (pages.size() > 1 && curPage < pages.size()) {
            host.playPage(curPage + 1);
            return;
        }
        stopAutoNext();
        if (nextTitle != null) nextTitle.setText("没有下一条了");
    }

    private void fillNextRows() {
        nextItems.removeAllViews();
        // 多 P：先列分 P，下面再挂「相关视频」；单 P：直接列相关视频
        if (pages.size() > 1) {
            fillPageRows();
            related.append(true);
            return;
        }
        if (nextPageView != null) nextPageView.setVisibility(View.GONE);
        related.append(false);
    }

    private View firstFocusableInNextItems() {
        if (nextItems == null) return null;
        for (int i = 0; i < nextItems.getChildCount(); i++) {
            View v = nextItems.getChildAt(i);
            if (v.isFocusable()) return v;
        }
        return null;
    }

    /** 分P 列表：只渲染当前页（PAGE_SIZE 条），左右键整页翻。 */
    private void fillPageRows() {
        final int total = pages.size();
        final int from = listPage * PAGE_SIZE;
        final int to = Math.min(total, from + PAGE_SIZE);
        if (nextPageView != null) {
            nextPageView.setVisibility(View.VISIBLE);
            int pageCount = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            nextPageView.setText("第 " + (listPage + 1) + " / " + pageCount + " 页"
                    + " · " + (from + 1) + "-" + to + " / " + total + " 集"
                    + " · 左右键翻页");
        }
        View curRow = null;
        for (int i = from; i < to; i++) {
            final BiliApi.Pg g = pages.get(i);
            final boolean cur = g.page == curPage;
            String name;
            if (pagesIsSeason) {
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
            @Override public void run() { focus.requestFocus(); }
        });
    }

    /** 播放列表左右翻页。 */
    void turnListPage(boolean next) {
        if (pages.size() <= PAGE_SIZE) return;
        int pageCount = (pages.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        int target = listPage + (next ? 1 : -1);
        if (target < 0 || target >= pageCount) return;
        listPage = target;
        listPageRemembered = true;
        fillNextRows();
        if (nextItems.getChildCount() > 0) nextItems.getChildAt(0).requestFocus();
    }

    /** 取流成功后刷新分 P / 合集列表。 */
    void onPagesLoaded(String bvid, long oid, List<BiliApi.Pg> loadedPages) {
        if (loadedPages == null || loadedPages.isEmpty()
                || bvid == null || bvid.equals(pagesBvid)) return;
        pagesBvid = bvid;
        listPageRemembered = false;
        pages.clear();
        pages.addAll(loadedPages);
        pagesIsSeason = !pages.isEmpty()
                && !TextUtils.isEmpty(pages.get(0).bvid);
        curPage = 1;
        for (BiliApi.Pg g : pages) {
            // 合集按 bvid 认当前是哪一集，分P 按 cid
            if (pagesIsSeason ? bvid.equals(g.bvid) : g.cid == oid) {
                curPage = g.page;
                break;
            }
        }
    }

    /** 换了一个视频：清空旧分 P 与相关推荐，取消自动连播。 */
    void resetForVideo() {
        pages.clear();
        pagesBvid = "";
        pagesIsSeason = false;
        curPage = 1;
        listPage = 0;
        listPageRemembered = false;
        related.resetForVideo();
        stopAutoNext();
    }

    /** 取当前页的分 P 列表，供 Activity 切 P 使用。 */
    BiliApi.Pg findPage(int page) {
        for (BiliApi.Pg g : pages) {
            if (g.page == page) return g;
        }
        return null;
    }

    boolean isPagesEmpty() {
        return pages.isEmpty();
    }

    void destroy() {
        related.destroy();
        autoNext.destroy();
    }

    private int dp(float v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}