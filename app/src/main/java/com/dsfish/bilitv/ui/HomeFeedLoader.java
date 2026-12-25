package com.dsfish.bilitv.ui;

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

    /** 空态点击意图：显示空态时由调用方明确指定，不再用「是否登录 / 当前 Tab」反推 */
    static final int EMPTY_NONE = 0;
    static final int EMPTY_RETRY = 1;
    static final int EMPTY_LOGIN = 2;
    static final int EMPTY_SEARCH_INPUT = 3;
    int emptyMode = EMPTY_NONE;

    interface Host {
        boolean isUiAlive();

        int getCurrentTab();

        String getKeyword();

        /** 推荐页首次请求回来后通知外层，此时再创建其余 Tab 控制器。 */
        void onRecommendLoaded();
    }

    final AppCompatActivity activity;
    final Host host;
    final RecyclerView recycler;
    final CardAdapter adapter;
    final TextView emptyView;
    final HomeFocusNavigator focusNav;
    private final HomeControllerProvider controllers;

    /** 正在加载数据的 Tab（-1 = 空闲）。按 Tab 记而不是一个全局 boolean */
    int loadingTab = -1;
    /** 列表加载代际：切 Tab / 换分类 / 换排序 / 点当前 Tab 刷新时自增 */
    private int listSeq = 0;
    boolean hasMore = true;
    int pageNo = 1;
    String dynOffset = "";
    boolean firstLoad = true;
    /** 搜索关键词、历史翻页游标 */
    long hisMax = 0;
    long hisViewAt = 0;
    String hisBusiness = "";
    /** 在最后一行按下键触发了加载：数据回来后自动往下翻一行 */
    boolean pendingDownAfterLoad = false;
    /** 在飞的列表 / 收藏夹请求：切 Tab、换分类或页面销毁时立刻取消 */
    private final HomeFavFolderLoader favLoader = new HomeFavFolderLoader();
    private Async.Job listJob;

    // ---------- 首页各 Tab 内存缓存（先显示缓存，再后台刷新第 1 页） ----------
    final HomeFeedCacheStore cacheStore = new HomeFeedCacheStore();
    /** 当前列表来自缓存，等 loadMore() 发起第 1 页刷新 */
    boolean restoringCache = false;
    /** 第 1 页刷新请求已经在路上 */
    boolean refreshingCache = false;
    /** 用户主动切换 Tab / 分类后，等这一页数据落盘再把焦点交给列表第一格 */
    boolean focusListWhenLoaded = false;
    /** 各 Tab（按缓存 key 区分分类/搜索/分区）离开时的首个可见项位置，切回来时恢复 */
    private final Map<String, int[]> savedPositions = new HashMap<>();
    private final HomeFeedPageApplier pageApplier;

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
        this.pageApplier = new HomeFeedPageApplier(this);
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

    /**
     * 盒子休眠唤醒 / 网络恢复后刷新当前页：有内容时保留旧卡片做后台第 1 页刷新，
     * 避免清空列表导致焦点丢失；空列表则重新走正常首屏加载。
     */
    void refreshCurrentTab() {
        final int tab = host.getCurrentTab();
        if (tab == MainActivity.TAB_SEARCH && android.text.TextUtils.isEmpty(host.getKeyword())) {
            return;
        }
        if ((tab == MainActivity.TAB_DYNAMIC || tab == MainActivity.TAB_FOLLOW
                || tab == MainActivity.TAB_HISTORY || tab == MainActivity.TAB_FAV)
                && !com.dsfish.bilitv.util.Sp.isLogin()) {
            return;
        }
        if (tab == MainActivity.TAB_FAV) {
            listSeq++;
            cancelJobs();
            loadingTab = -1;
            loadFavFolders(false);
            return;
        }
        if (adapter.getItemCount() == 0) {
            reloadCurrentList(false);
            return;
        }
        listSeq++;
        cancelJobs();
        loadingTab = -1;
        restoringCache = true;
        refreshingCache = false;
        pendingDownAfterLoad = false;
        pageNo = 1;
        dynOffset = "";
        hisMax = 0;
        hisViewAt = 0;
        hisBusiness = "";
        hasMore = true;
        firstLoad = false;
        focusListWhenLoaded = false;
        loadMore();
    }

    private void cancelJobs() {
        if (listJob != null) {
            listJob.cancel();
            listJob = null;
        }
        favLoader.cancel();
    }

    void destroy() {
        listSeq++;
        cancelJobs();
    }

    /** 退出登录时清空首页缓存，避免上一个账号的收藏 / 历史 / 动态残留。 */
    void clearCache() {
        cacheStore.clear();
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

    String cacheKeyForCurrentTab() {
        return cacheStore.keyFor(host.getCurrentTab(), host.getKeyword(), controllers);
    }

    /**
     * 切 Tab 时先恢复内存缓存（立即显示），并保留缓存里的分页游标；
     * 随后 loadMore() 会从第 1 页后台刷新，成功后整份替换，失败则保留缓存并继续可用。
     */
    boolean restoreCacheForCurrentTab(boolean focusList) {
        HomeFeedCache.Entry c = cacheStore.get(cacheKeyForCurrentTab());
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

    void saveCacheForTab(int tab) {
        if (host.getCurrentTab() != tab) return;
        HomeFeedCache.Entry c = new HomeFeedCache.Entry();
        c.items = new ArrayList<>(adapter.getData());
        c.hasMore = hasMore;
        c.nextPage = pageNo;
        c.nextOffset = dynOffset;
        c.hisMax = hisMax;
        c.hisViewAt = hisViewAt;
        c.hisBusiness = hisBusiness;
        cacheStore.put(cacheKeyForCurrentTab(), c);
    }

    void showEmpty(String text) {
        showEmpty(text, EMPTY_NONE);
    }

    void showEmpty(String text, int mode) {
        emptyMode = mode;
        emptyView.setText(text);
        emptyView.setVisibility(View.VISIBLE);
        recycler.setVisibility(View.GONE);
    }

    void hideEmpty() {
        emptyMode = EMPTY_NONE;
        emptyView.setVisibility(View.GONE);
        recycler.setVisibility(View.VISIBLE);
    }

    /** 失败空态出现后把焦点放到空态上；只从空焦点 / 内容区接管，不抢顶栏和菜单的焦点。 */
    private void focusEmptyIfNeeded() {
        View cur = activity.getCurrentFocus();
        if (cur == null || focusNav.inContentArea(cur)) {
            emptyView.requestFocus();
        }
    }

    /** 空态页按确定：按显示空态时记录的意图重试当前 Tab（第 1 页重新拉取 / 收藏夹重拉）。 */
    void retryCurrentList() {
        int tab = host.getCurrentTab();
        if (tab == MainActivity.TAB_FAV) {
            if (!com.dsfish.bilitv.util.Sp.isLogin()) {
                showEmpty(UiTexts.loginRequired("收藏"), EMPTY_LOGIN);
                emptyView.requestFocus();
                return;
            }
            adapter.clear();
            firstLoad = true;
            hideEmpty();
            loadFavFolders(true);
            return;
        }
        reloadCurrentList(true);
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
            showEmpty(activity.getString(R.string.loading), EMPTY_NONE);
        }
        favLoader.load(activity, new HomeFavFolderLoader.Callback() {
            @Override
            public void onLoaded(List<CardItem> items) {
                if (!host.isUiAlive() || lSeq != listSeq) return;
                if (loadingTab == MainActivity.TAB_FAV) loadingTab = -1;
                if (host.getCurrentTab() != MainActivity.TAB_FAV) return;
                if (items.isEmpty()) {
                    cacheStore.remove(cacheKeyForCurrentTab());
                    showEmpty("还没有收藏夹", EMPTY_NONE);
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
                    showEmpty(UiTexts.loadFailed(activity, msg), EMPTY_RETRY);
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
            showEmpty(activity.getString(R.string.loading), EMPTY_NONE);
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
                pageApplier.apply(tab, pn, page);
            }

            @Override
            public void onError(Exception e) {
                if (!host.isUiAlive()) return;
                if (lSeq != listSeq) return;
                if (query.rankStale(controllers)) return;
                if (query.hotStale(controllers)) return;
                Diag.recordApiError(HomeFeedQuery.labelForDiag(tab), e);
                com.dsfish.bilitv.AppLog.w("BiliTV", "feed " + tab + " load failed: " + e.getMessage());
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
                    showEmpty(UiTexts.loadFailed(activity, msg), EMPTY_RETRY);
                    focusEmptyIfNeeded();
                } else {
                    Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
                }
                notifyRecommendLoaded(tab);
            }
        });
    }

    void notifyRecommendLoaded(int tab) {
        if (tab == MainActivity.TAB_RCMD) host.onRecommendLoaded();
    }

    String emptyTextFor(int tab) {
        switch (tab) {
            case MainActivity.TAB_SEARCH: return "没有找到相关" + controllers.search().typeName();
            case MainActivity.TAB_HISTORY: return activity.getString(R.string.history_empty);
            default: return activity.getString(R.string.empty_default);
        }
    }
}