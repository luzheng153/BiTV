package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.R;
import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;
import com.dsfish.bilitv.util.Async;
import com.dsfish.bilitv.util.Diag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 首页各 Tab 的列表加载与分页状态。
 *
 * 负责接口分支选择、分页游标 / 加载代际、旧结果丢弃、收藏夹列表与追加数据后的列表更新；
 * 当前 Tab 与搜索关键词由 Host 提供，焦点与滚动还原交给 HomeFocusNavigator。
 */
final class HomeFeedLoader {

    interface Host {
        boolean isUiAlive();

        int getCurrentTab();

        String getKeyword();

        /** 推荐页首次请求回来后通知外层，此时再创建其余 Tab 控制器。 */
        void onRecommendLoaded();
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final RecyclerView recycler;
    private final CardAdapter adapter;
    private final TextView emptyView;
    private final HomeFocusNavigator focusNav;
    private final HomeControllerProvider controllers;

    /** 正在加载数据的 Tab（-1 = 空闲）。按 Tab 记而不是一个全局 boolean */
    private int loadingTab = -1;
    /** 列表加载代际：切 Tab / 换分类 / 换排序 / 点当前 Tab 刷新时自增 */
    private int listSeq = 0;
    private boolean hasMore = true;
    private int pageNo = 1;
    private String dynOffset = "";
    private boolean firstLoad = true;
    /** 搜索关键词、历史翻页游标 */
    private long hisMax = 0;
    private long hisViewAt = 0;
    private String hisBusiness = "";
    /** 在最后一行按下键触发了加载：数据回来后自动往下翻一行 */
    private boolean pendingDownAfterLoad = false;
    /** 在飞的列表 / 收藏夹请求：切 Tab、换分类或页面销毁时立刻取消 */
    private Async.Job favJob;
    private Async.Job listJob;

    // ---------- 首页各 Tab 内存缓存（先显示缓存，再后台刷新第 1 页） ----------
    private final HomeFeedCache feedCache = new HomeFeedCache();
    /** 当前列表来自缓存，等 loadMore() 发起第 1 页刷新 */
    private boolean restoringCache = false;
    /** 第 1 页刷新请求已经在路上 */
    private boolean refreshingCache = false;
    /** 用户主动切换 Tab / 分类后，等这一页数据落盘再把焦点交给列表第一格 */
    private boolean focusListWhenLoaded = false;
    /** 各 Tab（按缓存 key 区分分类/搜索/分区）离开时的首个可见项位置，切回来时恢复 */
    private final Map<String, int[]> savedPositions = new HashMap<>();

    HomeFeedLoader(AppCompatActivity activity, Host host,
                   RecyclerView recycler, CardAdapter adapter, TextView emptyView,
                   HomeFocusNavigator focusNav, HomeControllerProvider controllers) {
        this.activity = activity;
        this.host = host;
        this.recycler = recycler;
        this.adapter = adapter;
        this.emptyView = emptyView;
        this.focusNav = focusNav;
        this.controllers = controllers;
    }

    int getLoadingTab() {
        return loadingTab;
    }

    boolean hasMore() {
        return hasMore;
    }

    void setPendingDownAfterLoad(boolean pending) {
        pendingDownAfterLoad = pending;
    }

    void setHasMore(boolean more) {
        hasMore = more;
    }

    void setFocusListWhenLoaded(boolean focus) {
        focusListWhenLoaded = focus;
    }

    /** 切 Tab / 点当前 Tab 刷新：旧请求作废，分页与历史游标全部复位。 */
    void resetForTab() {
        listSeq++;
        cancelJobs();
        loadingTab = -1;
        pendingDownAfterLoad = false;
        restoringCache = false;
        refreshingCache = false;
        focusListWhenLoaded = false;
        pageNo = 1;
        dynOffset = "";
        hisMax = 0;
        hisViewAt = 0;
        hisBusiness = "";
        hasMore = true;
        firstLoad = true;
    }

    /** 清空列表，从第 1 页重拉（换分类 / 排序 / 频道共用）。 */
    void reloadCurrentList() {
        reloadCurrentList(false);
    }

    /**
     * @param focusList 用户主动切换分类 / 排序 / 搜索结果时传 true：
     *                  菜单行会被重建、焦点容易掉，等新数据回来后把焦点放到列表第一格
     */
    void reloadCurrentList(boolean focusList) {
        listSeq++;
        cancelJobs();
        loadingTab = -1;
        restoringCache = false;
        refreshingCache = false;
        adapter.clear();
        pendingDownAfterLoad = false;
        pageNo = 1;
        dynOffset = "";
        hisMax = 0;
        hisViewAt = 0;
        hisBusiness = "";
        hasMore = true;
        firstLoad = true;
        focusListWhenLoaded = focusList;
        hideEmpty();
        loadMore();
    }

    private void cancelJobs() {
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
        if (favJob != null) {
            favJob.cancel();
            favJob = null;
        }
    }

    void destroy() {
        listSeq++;
        cancelJobs();
    }

    /** 退出登录时清空首页缓存，避免上一个账号的收藏 / 历史 / 动态残留。 */
    void clearCache() {
        feedCache.clear();
        savedPositions.clear();
        restoringCache = false;
        refreshingCache = false;
    }

    /** 离开当前 Tab 前记下首个可见卡片的位置，切回来时恢复上次停留位置。 */
    void rememberCurrentPosition() {
        if (adapter.getItemCount() == 0) return;
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return;
        LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        int pos = lm.findFirstVisibleItemPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        View first = lm.findViewByPosition(pos);
        int top = first == null ? 0 : first.getTop() - recycler.getPaddingTop();
        savedPositions.put(cacheKeyForCurrentTab(), new int[]{pos, top});
    }

    private void restoreRememberedPosition() {
        final int[] saved = savedPositions.get(cacheKeyForCurrentTab());
        if (saved == null || recycler == null || adapter == null || adapter.getItemCount() == 0) return;
        final int target = Math.min(saved[0], adapter.getItemCount() - 1);
        final int top = saved[1];
        recycler.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
                if (anyLm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) anyLm).scrollToPositionWithOffset(target, top);
                }
            }
        });
    }

    private String cacheKeyForCurrentTab() {
        int tab = host.getCurrentTab();
        switch (tab) {
            case MainActivity.TAB_RCMD:
                return "rcmd";
            case MainActivity.TAB_HOT: {
                HotController hot = controllers.hot();
                return "hot:" + hot.getMode() + ":"
                        + (hot.getMode() == HotController.MODE_WEEKLY ? hot.weeklyNumber() : 0);
            }
            case MainActivity.TAB_RANK:
                return "rank:" + controllers.rank().getIdx();
            case MainActivity.TAB_LIVE: {
                LiveTabController live = controllers.live();
                int p = live.getParentIdx();
                int c = live.getChildIdx();
                List<BiliApi.LiveArea> areas = live.getAreas();
                long areaId = 0;
                int childId = 0;
                if (p >= 0 && p < areas.size()) {
                    BiliApi.LiveArea area = areas.get(p);
                    areaId = area.id;
                    if (c > 0 && c <= area.children.size()) childId = area.children.get(c - 1).id;
                }
                return "live:" + p + ":" + c + ":" + areaId + ":" + childId;
            }
            case MainActivity.TAB_FOLLOW:
                return "follow";
            case MainActivity.TAB_BANGUMI:
                return "bangumi";
            case MainActivity.TAB_FILM:
                return "film";
            case MainActivity.TAB_DYNAMIC:
                return "dynamic";
            case MainActivity.TAB_HISTORY:
                return "history";
            case MainActivity.TAB_SEARCH: {
                SearchController search = controllers.search();
                return "search:" + host.getKeyword() + ":" + search.getType() + ":"
                        + search.getOrder();
            }
            case MainActivity.TAB_FAV:
                return "fav";
            default:
                return "tab:" + tab;
        }
    }

    /**
     * 切 Tab 时先恢复内存缓存（立即显示），并保留缓存里的分页游标；
     * 随后 loadMore() 会从第 1 页后台刷新，成功后整份替换，失败则保留缓存并继续可用。
     */
    boolean restoreCacheForCurrentTab(boolean focusList) {
        HomeFeedCache.Entry c = feedCache.get(cacheKeyForCurrentTab());
        if (c == null || c.items == null || c.items.isEmpty()) return false;
        adapter.clear();
        adapter.addAll(new ArrayList<>(c.items));
        hideEmpty();
        hasMore = c.hasMore;
        pageNo = Math.max(1, c.nextPage);
        dynOffset = c.nextOffset == null ? "" : c.nextOffset;
        hisMax = c.hisMax;
        hisViewAt = c.hisViewAt;
        hisBusiness = c.hisBusiness == null ? "" : c.hisBusiness;
        firstLoad = false;
        restoringCache = true;
        refreshingCache = false;
        focusListWhenLoaded = false;
        if (focusList) {
            // 缓存数据已经填进 adapter：等布局完成再聚焦首项（focusItemAt 内部会再 post 一拍）
            focusNav.focusItemAt(0);
        } else {
            restoreRememberedPosition();
        }
        if (host.getCurrentTab() == MainActivity.TAB_RCMD) {
            notifyRecommendLoaded(MainActivity.TAB_RCMD);
        }
        return true;
    }

    private void saveCacheForTab(int tab) {
        if (host.getCurrentTab() != tab) return;
        HomeFeedCache.Entry c = new HomeFeedCache.Entry();
        c.items = new ArrayList<>(adapter.getData());
        c.hasMore = hasMore;
        c.nextPage = pageNo;
        c.nextOffset = dynOffset;
        c.hisMax = hisMax;
        c.hisViewAt = hisViewAt;
        c.hisBusiness = hisBusiness;
        feedCache.put(cacheKeyForCurrentTab(), c);
    }

    void showEmpty(String text) {
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
        recycler.setVisibility(View.GONE);
    }

    void hideEmpty() {
        emptyView.setVisibility(View.GONE);
        recycler.setVisibility(View.VISIBLE);
    }

    /**
     * 收藏 Tab：拉登录账号的收藏夹列表（自己创建的 + 收藏别人的，接口一次给全）。
     * created 列表本身不带封面，补贴前 16 个的封面（够铺 4 列 4 行，一般一屏看完）。
     */
    void loadFavFolders(final boolean focusList) {
        if (loadingTab == MainActivity.TAB_FAV) return;
        loadingTab = MainActivity.TAB_FAV;
        final int lSeq = listSeq;
        if (firstLoad && adapter.getItemCount() == 0) {
            showEmpty(activity.getString(R.string.loading));
        }

        if (favJob != null) favJob.cancel();
        favJob = Async.go(activity, new Async.Task<List<BiliApi.FavFolder>>() {
            @Override
            public List<BiliApi.FavFolder> run() throws Exception {
                List<BiliApi.FavFolder> fs = BiliApi.favFolders();
                int n = Math.min(fs.size(), 16);
                for (int i = 0; i < n; i++) {
                    BiliApi.FavFolder f = fs.get(i);
                    if (TextUtils.isEmpty(f.cover)) f.cover = BiliApi.favFolderCover(f.id);
                }
                return fs;
            }
        }, new Async.Callback<List<BiliApi.FavFolder>>() {
            @Override
            public void onSuccess(List<BiliApi.FavFolder> fs) {
                if (!host.isUiAlive() || lSeq != listSeq) return;
                if (loadingTab == MainActivity.TAB_FAV) loadingTab = -1;
                if (host.getCurrentTab() != MainActivity.TAB_FAV) return;
                List<CardItem> items = new ArrayList<>();
                for (BiliApi.FavFolder f : fs) {
                    CardItem c = new CardItem();
                    c.type = CardItem.TYPE_FOLDER;
                    c.mediaId = f.id;
                    c.title = f.title;
                    c.cover = f.cover;
                    c.priv = f.priv;
                    // 作者位：别人的收藏夹标出收藏者，自己的留空
                    c.author = f.mine ? "" : ("@" + (f.upperName == null ? "" : f.upperName));
                    // 时长位拿来显示视频数
                    c.badge = f.mediaCount + " 个视频";
                    if (!f.mine) c.corner = "收藏";
                    else if (f.priv) c.corner = "私密";
                    items.add(c);
                }
                if (items.isEmpty()) {
                    feedCache.remove(cacheKeyForCurrentTab());
                    showEmpty("还没有收藏夹");
                    emptyView.requestFocus();
                    return;
                }
                hideEmpty();
                int favFocus = focusNav.focusedItemPosition();
                adapter.clear();
                adapter.addAll(items);
                firstLoad = false;
                hasMore = false;
                pageNo = 1;
                saveCacheForTab(MainActivity.TAB_FAV);
                if (favFocus >= 0) {
                    focusNav.focusItemAt(Math.min(favFocus, adapter.getItemCount() - 1));
                } else if (focusList) {
                    focusNav.focusItemAt(0);
                }
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive() || lSeq != listSeq) return;
                Diag.recordApiError("收藏夹", e);
                if (loadingTab == MainActivity.TAB_FAV) loadingTab = -1;
                if (host.getCurrentTab() != MainActivity.TAB_FAV) return;
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(UiTexts.loadFailed(activity, msg));
                    emptyView.requestFocus();
                } else {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    void loadMore() {
        final int currentTab = host.getCurrentTab();
        if (currentTab == MainActivity.TAB_FAV) return;   // 收藏走 loadFavFolders()
        final boolean refreshFirstPage = restoringCache && !refreshingCache;
        if (loadingTab == currentTab || (!hasMore && !refreshFirstPage)) return;
        if (refreshFirstPage) {
            refreshingCache = true;
            restoringCache = false;
        }
        loadingTab = currentTab;
        if (firstLoad && adapter.getItemCount() == 0) {
            showEmpty(activity.getString(R.string.loading));
        }

        final int tab = currentTab;
        final int pn = refreshFirstPage ? 1 : pageNo;
        final String offset = refreshFirstPage ? "" : dynOffset;
        final long hMax = refreshFirstPage ? 0 : hisMax;
        final long hViewAt = refreshFirstPage ? 0 : hisViewAt;
        final String hBiz = refreshFirstPage ? "" : hisBusiness;
        // 列表代际：切 Tab / 换分类 / 换排序 / 换频道后，旧请求回来对不上就整份丢弃
        final int lSeq = listSeq;
        // 请求参数在发起请求时锁定成快照，后台线程不再直接读会被主线程改的字段
        final HomeFeedQuery query = HomeFeedQuery.capture(
                tab, pn, offset, hMax, hViewAt, hBiz, controllers);

        if (listJob != null) listJob.cancel();
        listJob = Async.go(activity, new Async.Task<BiliApi.Page>() {
            @Override
            public BiliApi.Page run() throws Exception {
                return query.fetch();
            }
        }, new Async.Callback<BiliApi.Page>() {
            @Override
            public void onSuccess(BiliApi.Page page) {
                if (!host.isUiAlive()) return;
                // 切 Tab / 换分类 / 换排序 / 换频道后回来的旧结果：整份丢弃（loadingTab 也不碰）
                if (lSeq != listSeq) return;
                // 排行榜切了分类：在飞的旧分类结果整份丢弃（连 loadingTab 都不碰，那是新请求的）
                if (query.rankStale(controllers)) return;
                // 热门切了模式 / 期号：在飞的旧结果同样丢弃
                if (query.hotStale(controllers)) return;
                boolean sameTab = tab == host.getCurrentTab();
                if (sameTab && loadingTab == tab) loadingTab = -1;
                if (sameTab) firstLoad = false;
                if (!sameTab) return;   // 期间切了 Tab，丢弃（loadingTab 也不能碰，那是新 Tab 的）
                final boolean wasCacheRefresh = refreshingCache;
                refreshingCache = false;
                final boolean wantFocusList = focusListWhenLoaded;
                focusListWhenLoaded = false;

                List<CardItem> items = page.items;
                if (items.isEmpty() && (wasCacheRefresh || adapter.getItemCount() == 0)) {
                    if (wasCacheRefresh) adapter.clear();
                    // 空页不能把旧的分页游标 / firstLoad 留着：否则点空态会拿旧页码 / 旧 offset 再请求
                    pageNo = 1;
                    dynOffset = "";
                    hisMax = 0;
                    hisViewAt = 0;
                    hisBusiness = "";
                    hasMore = true;      // 允许点空态从第 1 页重试
                    firstLoad = true;
                    focusListWhenLoaded = false;
                    feedCache.remove(cacheKeyForCurrentTab());
                    showEmpty(emptyTextFor(tab));
                    notifyRecommendLoaded(tab);
                    return;
                }
                hideEmpty();
                int keepFocus = focusNav.focusedItemPosition();
                final int anchorPos = focusNav.firstVisiblePosition();
                final int anchorTop = focusNav.firstChildTop();
                // 云端历史翻页时相邻两页可能重一条，按 bvid / epId 去重；
                // 关注开播按 roomid 去重（2.8.2：接口有时回重复房间，列表不能重复堆卡）
                HomeFeedDedupe.Result deduped = HomeFeedDedupe.filter(
                        tab, items, adapter.getData(), wasCacheRefresh);
                items = deduped.items;
                if (deduped.followExhausted) hasMore = false;
                if (wasCacheRefresh) {
                    // 后台刷新成功：整份替换缓存，保留用户当前卡片焦点（按位置夹到新列表范围）
                    adapter.clear();
                    adapter.addAll(items);
                    if (keepFocus >= 0 && adapter.getItemCount() > 0) {
                        focusNav.focusItemAt(Math.min(keepFocus, adapter.getItemCount() - 1));
                    } else if (anchorPos >= 0 && adapter.getItemCount() > 0) {
                        focusNav.restoreAfterInsert(
                                Math.min(anchorPos, adapter.getItemCount() - 1), anchorTop, -1);
                    }
                } else {
                    adapter.addAll(items);
                    // 追加数据会让 RecyclerView 重排：电视上焦点常掉回列表顶部，视野直接跳到开头。
                    // 记下追加前的可视锚点（第一条的位置 + 偏移）和焦点位置，插完原样还原。
                    focusNav.restoreAfterInsert(anchorPos, anchorTop, keepFocus);
                }
                // 关注开播已经「一页全拉完」，任何情况下都不再往下翻（否则会反复请求同一批数据）
                hasMore = tab == MainActivity.TAB_FOLLOW ? false : page.hasMore;
                if (pendingDownAfterLoad) {
                    pendingDownAfterLoad = false;
                    if (hasMore || adapter.getItemCount() > keepFocus + MainActivity.SPAN) {
                        View f = activity.getCurrentFocus();
                        View itemView = f == null ? null : recycler.findContainingItemView(f);
                        View target = itemView;
                        if (target == null && recycler.getChildCount() > 0) {
                            target = recycler.getChildAt(0);
                        }
                        if (target != null) {
                            final int p0 = recycler.getChildAdapterPosition(target);
                            final int targetPos = p0 + MainActivity.SPAN;
                            if (p0 >= 0 && targetPos < adapter.getItemCount()) {
                                // 等恢复锚点的那次 post 执行完，再平滑滚到新一页的第一行
                                recycler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        RecyclerView.LayoutManager lmx = recycler.getLayoutManager();
                                        if (!(lmx instanceof LinearLayoutManager)) return;
                                        View from = ((LinearLayoutManager) lmx).findViewByPosition(p0);
                                        if (from == null) {
                                            View cf = activity.getCurrentFocus();
                                            from = cf == null ? null : recycler.findContainingItemView(cf);
                                        }
                                        if (from != null) focusNav.smoothScrollNextRowIntoView(targetPos, from);
                                    }
                                }, 80);
                            }
                        }
                    }
                }
                pageNo = page.nextPage > 0 ? page.nextPage : pn + 1;
                dynOffset = page.nextOffset;
                if (tab == MainActivity.TAB_HISTORY) {
                    try {
                        hisMax = Long.parseLong(page.nextOffset);
                    } catch (Exception ignored) {
                    }
                    hisViewAt = page.nextViewAt;
                    hisBusiness = page.nextBusiness == null ? "" : page.nextBusiness;
                }
                saveCacheForTab(tab);

                if (wantFocusList) {
                    // 用户主动切 Tab / 换分类 / 提交搜索：数据回来后直接把焦点交给列表第一格
                    recycler.post(new Runnable() {
                        @Override
                        public void run() {
                            focusNav.focusFirstItem();
                        }
                    });
                } else if (!wasCacheRefresh && adapter.getItemCount() == items.size()) {
                    // 用户已用返回键把焦点退回顶部栏时，数据回来不要再抢回卡片。
                    // post 一次等 LayoutManager 布局完成，否则 findViewByPosition(0) 为 null、
                    // 焦点落到 RecyclerView 本身，上下键就跳到顶部 Tab 而不是二级菜单。
                    View ff = activity.getCurrentFocus();
                    if (ff == null || focusNav.inContentArea(ff)) {
                        recycler.post(new Runnable() {
                            @Override
                            public void run() {
                                focusNav.focusFirstItem();
                            }
                        });
                    }
                }
                notifyRecommendLoaded(tab);
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive()) return;
                if (lSeq != listSeq) return;
                if (query.rankStale(controllers)) return;
                if (query.hotStale(controllers)) return;
                Diag.recordApiError(HomeFeedQuery.labelForDiag(tab), e);
                boolean sameTab = tab == host.getCurrentTab();
                if (sameTab && loadingTab == tab) loadingTab = -1;
                if (sameTab) {
                    firstLoad = false;
                    refreshingCache = false;
                    focusListWhenLoaded = false;
                }
                if (!sameTab) return;   // 别的 Tab 的失败别弹到当前 Tab 上，loadingTab 也不碰
                String msg = e.getMessage() == null ? e.toString() : e.getMessage();
                if (adapter.getItemCount() == 0) {
                    showEmpty(UiTexts.loadFailed(activity, msg));
                } else {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                }
                notifyRecommendLoaded(tab);
            }
        });
    }

    private void notifyRecommendLoaded(int tab) {
        if (tab == MainActivity.TAB_RCMD) host.onRecommendLoaded();
    }

    private String emptyTextFor(int tab) {
        switch (tab) {
            case MainActivity.TAB_SEARCH: return "没有找到相关" + controllers.search().typeName();
            case MainActivity.TAB_HISTORY: return activity.getString(R.string.history_empty);
            default: return activity.getString(R.string.empty_default);
        }
    }
}