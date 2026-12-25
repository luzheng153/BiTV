package com.dsfish.bilitv.ui;

import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.api.BiliApi;
import com.dsfish.bilitv.model.CardItem;

import java.util.List;

/**
 * 首页分页结果应用：列表替换 / 追加、缓存刷新、焦点与滚动锚点恢复、分页游标更新。
 * 从 HomeFeedLoader 的成功回调中拆出，让请求状态机与列表渲染职责分离。
 */
final class HomeFeedPageApplier {

    private final HomeFeedLoader loader;

    HomeFeedPageApplier(HomeFeedLoader loader) {
        this.loader = loader;
    }

    void apply(final int tab, final int pn, BiliApi.Page page) {
        final boolean wasCacheRefresh = loader.refreshingCache;
        loader.refreshingCache = false;
        final boolean wantFocusList = loader.focusListWhenLoaded;
        loader.focusListWhenLoaded = false;

        List<CardItem> items = page.items;
        if (items.isEmpty() && (wasCacheRefresh || loader.adapter.getItemCount() == 0)) {
            if (wasCacheRefresh) loader.adapter.clear();
            // 空页不能把旧的分页游标 / firstLoad 留着：否则点空态会拿旧页码 / 旧 offset 再请求
            loader.pageNo = 1;
            loader.dynOffset = "";
            loader.hisMax = 0;
            loader.hisViewAt = 0;
            loader.hisBusiness = "";
            loader.hasMore = page.hasMore;   // 空页没有下一页；点空态重试走 retryCurrentList() 重新从第 1 页拉
            loader.firstLoad = true;
            loader.focusListWhenLoaded = false;
            loader.cacheStore.remove(loader.cacheKeyForCurrentTab());
            loader.showEmpty(loader.emptyTextFor(tab), HomeFeedLoader.EMPTY_RETRY);
            loader.notifyRecommendLoaded(tab);
            return;
        }
        loader.hideEmpty();
        int keepFocus = loader.focusNav.focusedItemPosition();
        final int anchorPos = loader.focusNav.firstVisiblePosition();
        final int anchorTop = loader.focusNav.firstChildTop();
        // 云端历史翻页时相邻两页可能重一条，按 bvid / epId 去重；
        // 关注开播按 roomid 去重（2.8.2：接口有时回重复房间，列表不能重复堆卡）
        HomeFeedDedupe.Result deduped = HomeFeedDedupe.filter(
                tab, items, loader.adapter.getData(), wasCacheRefresh);
        items = deduped.items;
        if (deduped.followExhausted) loader.hasMore = false;
        if (wasCacheRefresh) {
            // 后台刷新成功：整份替换缓存，保留用户当前卡片焦点（按位置夹到新列表范围）
            loader.adapter.clear();
            loader.adapter.addAll(items);
            if (keepFocus >= 0 && loader.adapter.getItemCount() > 0) {
                loader.focusNav.focusItemAt(Math.min(keepFocus, loader.adapter.getItemCount() - 1));
            } else if (anchorPos >= 0 && loader.adapter.getItemCount() > 0) {
                loader.focusNav.restoreAfterInsert(
                        Math.min(anchorPos, loader.adapter.getItemCount() - 1), anchorTop, -1);
            }
        } else {
            loader.adapter.addAll(items);
            // 追加数据会让 RecyclerView 重排：电视上焦点常掉回列表顶部，视野直接跳到开头。
            // 记下追加前的可视锚点（第一条的位置 + 偏移）和焦点位置，插完原样还原。
            loader.focusNav.restoreAfterInsert(anchorPos, anchorTop, keepFocus);
        }
        // 关注开播已经「一页全拉完」，任何情况下都不再往下翻（否则会反复请求同一批数据）
        loader.hasMore = tab == MainActivity.TAB_FOLLOW ? false : page.hasMore;
        if (loader.pendingDownAfterLoad) {
            loader.pendingDownAfterLoad = false;
            if (loader.hasMore || loader.adapter.getItemCount() > keepFocus + MainActivity.SPAN) {
                View f = loader.activity.getCurrentFocus();
                View itemView = f == null ? null : loader.recycler.findContainingItemView(f);
                View target = itemView;
                if (target == null && loader.recycler.getChildCount() > 0) {
                    target = loader.recycler.getChildAt(0);
                }
                if (target != null) {
                    final int p0 = loader.recycler.getChildAdapterPosition(target);
                    final int targetPos = p0 + MainActivity.SPAN;
                    if (p0 >= 0 && targetPos < loader.adapter.getItemCount()) {
                        // 等恢复锚点的那次 post 执行完，再平滑滚到新一页的第一行
                        loader.recycler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                RecyclerView.LayoutManager lmx = loader.recycler.getLayoutManager();
                                if (!(lmx instanceof LinearLayoutManager)) return;
                                View from = ((LinearLayoutManager) lmx).findViewByPosition(p0);
                                if (from == null) {
                                    View cf = loader.activity.getCurrentFocus();
                                    from = cf == null ? null : loader.recycler.findContainingItemView(cf);
                                }
                                if (from != null) {
                                    loader.focusNav.smoothScrollNextRowIntoView(targetPos, from);
                                }
                            }
                        }, 80);
                    }
                }
            }
        }
        loader.pageNo = page.nextPage > 0 ? page.nextPage : pn + 1;
        loader.dynOffset = page.nextOffset;
        if (tab == MainActivity.TAB_HISTORY) {
            try {
                loader.hisMax = Long.parseLong(page.nextOffset);
            } catch (Exception ignored) {
            }
            loader.hisViewAt = page.nextViewAt;
            loader.hisBusiness = page.nextBusiness == null ? "" : page.nextBusiness;
        }
        loader.saveCacheForTab(tab);

        if (wantFocusList) {
            // 用户主动切 Tab / 换分类 / 提交搜索：数据回来后直接把焦点交给列表第一格
            loader.recycler.post(new Runnable() {
                @Override
                public void run() {
                    loader.focusNav.focusFirstItem();
                }
            });
        } else if (!wasCacheRefresh && loader.adapter.getItemCount() == items.size()) {
            // 用户已用返回键把焦点退回顶部栏时，数据回来不要再抢回卡片。
            // post 一次等 LayoutManager 布局完成，否则 findViewByPosition(0) 为 null、
            // 焦点落到 RecyclerView 本身，上下键就跳到顶部 Tab 而不是二级菜单。
            View ff = loader.activity.getCurrentFocus();
            if (ff == null || loader.focusNav.inContentArea(ff)) {
                loader.recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        loader.focusNav.focusFirstItem();
                    }
                });
            }
        }
        loader.notifyRecommendLoaded(tab);
    }
}