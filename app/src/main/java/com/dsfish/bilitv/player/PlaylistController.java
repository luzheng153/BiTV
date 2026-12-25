package com.dsfish.bilitv.player;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;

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

    /** 播放列表分页由 PlaylistPageRows 处理，这里只保留对外入口。 */

    private final Activity activity;
    private final View playerView;
    private final Host host;
    private final PlaylistRelatedController related;
    private final PlaylistAutoNextController autoNext;
    private final PlaylistPages pages = new PlaylistPages();
    private final PlaylistPageRows pageRows;

    private final LinearLayout nextPanel;
    private final LinearLayout nextItems;
    private final TextView nextTitle;
    private final TextView nextPageView;
    private final TextView nextHint;

    PlaylistController(Activity activity, View root, View playerView, Host host) {
        this.activity = activity;
        this.playerView = playerView;
        this.host = host;
        nextPanel = root.findViewById(R.id.next_panel);
        nextItems = root.findViewById(R.id.next_items);
        nextTitle = root.findViewById(R.id.next_title);
        nextPageView = root.findViewById(R.id.next_page);
        nextHint = root.findViewById(R.id.next_hint);
        pageRows = new PlaylistPageRows(activity, nextItems,
                root.findViewById(R.id.next_scroll), nextPageView, pages,
                new PlaylistPageRows.Host() {
                    @Override
                    public void playPage(int page) {
                        PlaylistController.this.host.playPage(page);
                    }
                });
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
        return pages.curPage();
    }

    int getPageCount() {
        return pages.size();
    }

    boolean isPagesSeason() {
        return pages.isSeason();
    }

    boolean isAutoNextCounting() {
        return autoNext.isCounting();
    }

    void setCurPage(int page) {
        pages.setCurPage(page);
    }

    /** 全量滚动列表使用分页展示：当前页从 1 开始。 */
    int getListPage() {
        return pageRows.getListPage();
    }

    /** 当前播放内容的完整标题：合集时带上「第 N 集 分集名」。 */
    String fullTitle(String title) {
        return pages.fullTitle(title);
    }

    /** 右侧面板：播放列表（按 P）+ 相关视频。单 P 视频没有分 P 时整个面板就是相关视频。 */
    void show(String titleText) {
        if (nextPanel == null) return;
        if (!host.isVideoMode()) {
            if ("播放列表".equals(titleText)) host.showHud("只有普通视频有播放列表");
            return;
        }
        if (pages.size() > 1) {
            String unit = pages.isSeason()
                    ? " 集（当前 第" + pages.curPage() + "集）"
                    : " P（当前 P" + pages.curPage() + "）";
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
        pageRows.prepareForShow();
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
        return pages.hasNextItem();
    }

    /**
     * 当前视频的下一 P / 合集下一集。与 playNextInList 的跳转规则保持一致：
     * 同一视频的分P带 cid；合集下一集走 playVideo(bvid)，cid 置 0。
     */
    NextTarget nextPageTarget() {
        BiliApi.Pg g = pages.nextPage();
        if (g == null) return null;
        if (!TextUtils.isEmpty(g.bvid)) {
            return new NextTarget(g.bvid, 0);
        }
        if (TextUtils.isEmpty(pages.bvid())) return null;
        return new NextTarget(pages.bvid(), g.cid);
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

    /** 同 requestFirstRelated，但跳过 exclude 里的 bvid（充电专属自动跳过期用）。 */
    void requestFirstRelatedExcluding(final OnFirstRelated cb, final java.util.Set<String> exclude) {
        if (cb == null) return;
        related.requestFirstRelatedExcluding(new PlaylistRelatedController.OnFirstRelated() {
            @Override
            public void onFirstRelated(CardItem item) {
                cb.onFirstRelated(item);
            }
        }, exclude);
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
        String next = pages.nextItemTitle();
        nextTitle.setText("接下来播放：" + next + "（" + autoNextLeft + " 秒后自动切换）");
    }

    /** 播完（或用户没操作）时切下一条：只按 P 顺序走。 */
    private void playNextInList() {
        if (pages.hasNextItem()) {
            host.playPage(pages.curPage() + 1);
            return;
        }
        stopAutoNext();
        if (nextTitle != null) nextTitle.setText("没有下一条了");
    }

    private void fillNextRows() {
        nextItems.removeAllViews();
        // 多 P：先列分 P，下面再挂「相关视频」；单 P：直接列相关视频
        if (pages.size() > 1) {
            pageRows.fillRows();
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

    /** 播放列表左右翻页。 */
    void turnListPage(boolean next) {
        if (!pageRows.turnPage(next)) return;
        fillNextRows();
        if (nextItems.getChildCount() > 0) nextItems.getChildAt(0).requestFocus();
    }

    /** 取流成功后刷新分 P / 合集列表。 */
    void onPagesLoaded(String bvid, long oid, List<BiliApi.Pg> loadedPages) {
        if (!pages.setLoaded(bvid, oid, loadedPages)) return;
        pageRows.onPagesLoaded();
    }

    /** 换了一个视频：清空旧分 P 与相关推荐，取消自动连播。 */
    void resetForVideo() {
        pages.clear();
        pageRows.resetForVideo();
        related.resetForVideo();
        stopAutoNext();
    }

    /** 取当前页的分 P 列表，供 Activity 切 P 使用。 */
    BiliApi.Pg findPage(int page) {
        return pages.findPage(page);
    }

    boolean isPagesEmpty() {
        return pages.isEmpty();
    }

    void destroy() {
        related.destroy();
        autoNext.destroy();
    }
}