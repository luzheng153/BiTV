package com.dsfish.bilitv.ui;

import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 首页网格列表的焦点与滚动操作：平滑翻行接力、翻行自动加载、焦点/可视锚点恢复、
 * 卡片底部留白等。控件与数据由 Host 提供，不负责菜单行路由和接口请求。
 */
final class HomeListController {

    interface Host {
        int getCurrentTab();

        int getLoadingTab();

        boolean hasMore();

        void loadMore();

        void setPendingDownAfterLoad(boolean pending);
    }

    private final AppCompatActivity activity;
    private final Host host;
    private final RecyclerView recycler;
    private final CardAdapter adapter;
    private final TextView emptyView;

    /** 目标行还没布局出来时先平滑滚出一小段，再由 onScrolled 接力聚焦 */
    private int pendingFocusPos = -1;

    HomeListController(AppCompatActivity activity, Host host,
                       RecyclerView recycler, CardAdapter adapter, TextView emptyView) {
        this.activity = activity;
        this.host = host;
        this.recycler = recycler;
        this.adapter = adapter;
        this.emptyView = emptyView;
    }

    /** 手指按下 / 非「下」键时取消尚未完成的平滑翻行接力。 */
    void cancelPendingFocus() {
        pendingFocusPos = -1;
    }

    /** 列表滚动回调：平滑翻行的焦点接力 + 接近底部自动加载下一页。 */
    void onListScrolled(RecyclerView rv, int dy) {
        RecyclerView.LayoutManager anyLm = rv.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return;
        final LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        // v3.0.2：平滑滚出目标行后接力聚焦（不再用 scrollToPositionWithOffset 瞬间跳一整行）
        if (pendingFocusPos >= 0) {
            View pv = lm.findViewByPosition(pendingFocusPos);
            if (pv != null) {
                final int target = pendingFocusPos;
                pendingFocusPos = -1;
                // 在 onScrolled 里直接 requestFocus 会重入 ViewFlinger，post 到下一拍更稳
                recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        RecyclerView.LayoutManager lm3 = recycler.getLayoutManager();
                        if (!(lm3 instanceof LinearLayoutManager)) return;
                        View tv = lm3.findViewByPosition(target);
                        if (tv != null) tv.requestFocus();
                    }
                });
            }
        }
        if (dy <= 0) return;
        int last = lm.findLastVisibleItemPosition();
        if (last >= adapter.getItemCount() - 5) {
            host.loadMore();
        }
    }

    /** 焦点是不是在列表（网格卡片或 RecyclerView 本身）里 */
    boolean inGrid(View f) {
        if (f == null || recycler == null) return false;
        return f == recycler || recycler.findContainingItemView(f) != null;
    }

    /**
     * 焦点是不是落在网格真正的第 0 行（列表最上面那一行）。
     * 不能用「第一可见行」：列表滚下去后第一可见行在中间，从那里按 ↑ 直接回菜单/顶栏会跳过
     * 上面还没看到的几行；中间行按 ↑ 应该逐行往上走，只有回到第 0 行再按 ↑ 才离开列表。
     */
    boolean isFirstGridRow(View f) {
        if (f == null || recycler == null) return false;
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (!(anyLm instanceof LinearLayoutManager)) return false;
        LinearLayoutManager lm = (LinearLayoutManager) anyLm;
        if (f == recycler) return lm.findFirstVisibleItemPosition() == 0;
        View item = recycler.findContainingItemView(f);
        if (item == null) return false;
        int pos = recycler.getChildAdapterPosition(item);
        return pos >= 0 && pos < MainActivity.SPAN;
    }

    /** 焦点是不是在内容区（卡片、RecyclerView 本身、空态页） */
    boolean inContentArea(View v) {
        if (v == null) return false;
        if (v == recycler || v == emptyView) return true;
        View p = v;
        while (p != null) {
            if (p == recycler) return true;
            Object parent = p.getParent();
            if (!(parent instanceof View)) return false;
            p = (View) parent;
        }
        return false;
    }

    /** 把焦点放到网格第一可见行的第一格（菜单行按 ↓ 进列表就落这儿） */
    void focusFirstGridItem() {
        if (recycler == null || adapter == null) return;
        if (emptyView != null && emptyView.getVisibility() == View.VISIBLE) {
            emptyView.requestFocus();
            return;
        }
        RecyclerView.LayoutManager anyLm = recycler.getLayoutManager();
        if (anyLm instanceof LinearLayoutManager) {
            LinearLayoutManager lm = (LinearLayoutManager) anyLm;
            int first = lm.findFirstVisibleItemPosition();
            if (first == RecyclerView.NO_POSITION) first = 0;
            int rowStart = first - (first % MainActivity.SPAN);
            View v = lm.findViewByPosition(rowStart);
            if (v != null) {
                v.requestFocus();
                return;
            }
        }
        if (recycler.getChildCount() > 0) recycler.getChildAt(0).requestFocus();
    }

    int focusedItemPosition() {
        View f = activity.getCurrentFocus();
        if (f == null || recycler == null) return -1;
        View item = recycler.findContainingItemView(f);
        if (item == null) return -1;
        return recycler.getChildAdapterPosition(item);
    }

    /**
     * 删除卡片后的焦点接力：优先落到原位置（下一张补上来），越界落最后一张。
     * 目标可见时直接聚焦，不滚动；不可见才滚到目标再聚焦，避免整页跳回顶部。
     */
    void focusAfterRemoval(final int preferredPos) {
        if (recycler == null || adapter == null) return;
        recycler.post(new Runnable() {
            @Override
            public void run() {
                if (adapter.getItemCount() == 0) {
                    recycler.requestFocus();
                    return;
                }
                final int target = Math.max(0, Math.min(preferredPos, adapter.getItemCount() - 1));
                RecyclerView.LayoutManager lm = recycler.getLayoutManager();
                if (lm instanceof LinearLayoutManager) {
                    View v = lm.findViewByPosition(target);
                    if (v != null) {
                        v.requestFocus();
                        return;
                    }
                    ((LinearLayoutManager) lm).scrollToPosition(target);
                }
                recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (adapter.getItemCount() == 0) return;
                        RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                        if (!(lm2 instanceof LinearLayoutManager)) return;
                        int t = Math.max(0, Math.min(target, adapter.getItemCount() - 1));
                        View v2 = lm2.findViewByPosition(t);
                        if (v2 != null) v2.requestFocus();
                    }
                });
            }
        });
    }

    /** 列表整份刷新后把焦点放回原来的位置（越界则夹到最后一格），等布局完成再聚焦。 */
    void focusItemAt(final int pos) {
        if (recycler == null || adapter == null || pos < 0) return;
        recycler.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.LayoutManager lm = recycler.getLayoutManager();
                if (lm == null || adapter.getItemCount() == 0) return;
                int target = Math.min(pos, adapter.getItemCount() - 1);
                if (lm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) lm).scrollToPositionWithOffset(target, 0);
                }
                recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                        if (lm2 == null || adapter.getItemCount() == 0) return;
                        int target2 = Math.min(pos, adapter.getItemCount() - 1);
                        View v = lm2.findViewByPosition(target2);
                        if (v != null) v.requestFocus();
                    }
                });
            }
        });
    }

    /** 列表第一个子项的顶部偏移（相对列表顶部） */
    int firstChildTop() {
        if (recycler == null || recycler.getChildCount() == 0) return 0;
        return recycler.getChildAt(0).getTop();
    }

    /** 追加数据后把可视锚点和焦点还原，避免列表跳回顶部 */
    void restoreAfterInsert(final int anchorPos, final int anchorTop, final int focusPos) {
        if (recycler == null) return;
        // v3.0.2：scrollToPositionWithOffset 的 offset 会再加一次 paddingTop + item 上边距，
        // 直接传 child.getTop() 会让列表每次加载完都往下“回弹”16px；这里预先扣掉
        int topMargin = 0;
        if (recycler.getChildCount() > 0) {
            android.view.ViewGroup.LayoutParams raw = recycler.getChildAt(0).getLayoutParams();
            if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
                topMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).topMargin;
            }
        }
        final int restoreOffset = anchorTop - recycler.getPaddingTop() - topMargin;
        recycler.post(new Runnable() {
            @Override
            public void run() {
                RecyclerView.LayoutManager lm = recycler.getLayoutManager();
                if (lm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) lm).scrollToPositionWithOffset(anchorPos, restoreOffset);
                }
                recycler.post(new Runnable() {
                    @Override
                    public void run() {
                        RecyclerView.LayoutManager lm2 = recycler.getLayoutManager();
                        if (lm2 == null || focusPos < 0) return;
                        View fv = lm2.findViewByPosition(focusPos);
                        if (fv == null || fv.isFocused()) return;
                        // 焦点已经被用户移到别的卡片 / 顶部栏时不要抢回来
                        View cf = activity.getCurrentFocus();
                        if (cf == null || cf == recycler) fv.requestFocus();
                    }
                });
            }
        });
    }

    /**
     * 网格里按「上」：不在第 0 行时逐行往上走；上一行还没布局出来就先平滑往上滚一行再接力聚焦。
     * 返回 false 表示已经在第 0 行（交给上层回菜单 / 顶栏）。
     */
    boolean stepUpInList(View focused) {
        if (recycler == null) return false;
        View item = recycler.findContainingItemView(focused);
        if (item == null) return false;
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return false;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos < MainActivity.SPAN) return false;
        int prev = pos - MainActivity.SPAN;
        View target = lm.findViewByPosition(prev);
        if (target == null) {
            smoothScrollPrevRowIntoView(prev, item);
            return true;
        }
        target.requestFocus();
        return true;
    }

    /** 上一行还没布局出来时，先平滑往上滚一行高度，布局好后由 onScrolled 接力聚焦。 */
    private void smoothScrollPrevRowIntoView(final int pos, View fromItem) {
        if (recycler == null || fromItem == null) return;
        int topMargin = 0, bottomMargin = 0;
        android.view.ViewGroup.LayoutParams raw = fromItem.getLayoutParams();
        if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
            topMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).topMargin;
            bottomMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).bottomMargin;
        }
        int rowH = fromItem.getHeight() + topMargin + bottomMargin;
        if (rowH <= 0) rowH = fromItem.getHeight();
        pendingFocusPos = pos;
        recycler.smoothScrollBy(0, -(rowH + 2));
    }

    /** 网格里按「下」：目标行还没布局出来时自己滚过去，别让原生焦点搜索把焦点弹回顶部 */
    boolean stepDownInList(View focused) {
        if (recycler == null) return false;
        View item = recycler.findContainingItemView(focused);
        if (item == null) return false;
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm == null) return false;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos < 0) return false;

        int next = pos + MainActivity.SPAN;
        if (next < adapter.getItemCount()) {
            if (lm.findViewByPosition(next) == null) {
                // 目标行在视口外：平滑滚到它，再聚焦
                smoothScrollNextRowIntoView(next, item);
                return true;
            }
            return false;   // 已经可见，交给系统正常处理
        }
        // 已经在最后一行
        if (host.hasMore() && host.getLoadingTab() != host.getCurrentTab()) {
            host.setPendingDownAfterLoad(true);
            host.loadMore();
            return true;
        }
        return false;
    }

    /**
     * v3.0.1：焦点卡片会放大 1.06 倍，底边比布局边界多出 3% 高度，落在最下面那一行时
     * 底部粉色光圈会被屏幕下沿裁掉。这里把列表往上滚一点，让整张卡片（含底部光圈）完整露出来。
     */
    void keepCardAboveBottom(View item) {
        if (recycler == null || item == null) return;
        if (item.getParent() != recycler) return;      // 已经回收滚出屏幕的卡片不处理
        int rvH = recycler.getHeight();
        int cardH = item.getHeight();
        if (rvH <= 0 || cardH <= 0) return;
        // 焦点放大 1.06 倍（见 FocusEffect.SCALE）：卡片底边只多出 3% 高度（实测约 11px）；
        // 列表底部留了 6dp（12px）padding，系统滚动一般已留出余量，这里只兜底补最小的差额，
        // 不再整屏往上顶（只在真的会被屏幕下沿裁掉时挪一点点）
        int over = (int) Math.ceil(cardH * 0.03f);
        int dy = item.getBottom() + over - rvH;
        if (dy > 0) recycler.smoothScrollBy(0, dy);
    }

    /**
     * v3.0.2：目标行还没布局出来时，先平滑滚出一小段让它的顶边进入视口，
     * 布局出来后由 onScrolled 里接力 requestFocus，剩下交给 RecyclerView 原生焦点平滑滚动。
     * 以前用 scrollToPositionWithOffset 直接整行瞬移，用户按下键停手时会看到卡片 UI 猛地上跳一整格。
     */
    void smoothScrollNextRowIntoView(final int pos, View fromItem) {
        if (recycler == null || fromItem == null) return;
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (!(lm instanceof LinearLayoutManager)) return;
        View already = lm.findViewByPosition(pos);
        if (already != null) {
            already.requestFocus();
            return;
        }
        int topMargin = 0, bottomMargin = 0;
        android.view.ViewGroup.LayoutParams raw = fromItem.getLayoutParams();
        if (raw instanceof android.view.ViewGroup.MarginLayoutParams) {
            topMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).topMargin;
            bottomMargin = ((android.view.ViewGroup.MarginLayoutParams) raw).bottomMargin;
        }
        int nextTopEst = fromItem.getBottom() + bottomMargin + topMargin;
        int visibleBottom = recycler.getHeight() - recycler.getPaddingBottom();
        int gap = nextTopEst - visibleBottom + 2;   // 多带 2px，确保下一行进入布局
        if (gap < 2) gap = 2;
        pendingFocusPos = pos;
        recycler.smoothScrollBy(0, gap);
    }

    void maybeLoadMoreByFocus() {
        if (!host.hasMore() || host.getLoadingTab() == host.getCurrentTab()) return;
        View f = activity.getCurrentFocus();
        if (f == null || recycler == null) return;
        View item = recycler.findContainingItemView(f);
        if (item == null) return;
        int pos = recycler.getChildAdapterPosition(item);
        if (pos >= 0 && pos >= adapter.getItemCount() - MainActivity.SPAN - 1) {
            host.loadMore();
        }
    }

    void focusFirstItem() {
        if (recycler == null || adapter == null) return;
        if (adapter.getItemCount() == 0) {
            recycler.requestFocus();
            return;
        }
        // 等 RecyclerView 完成一次布局再找 position 0，避免刚 addAll / 刚显示列表时
        // findViewByPosition 为 null 导致焦点落到 RecyclerView 本身
        focusItemAt(0);
    }

    int firstVisiblePosition() {
        RecyclerView.LayoutManager lm = recycler.getLayoutManager();
        if (lm instanceof GridLayoutManager) {
            return ((GridLayoutManager) lm).findFirstVisibleItemPosition();
        }
        if (lm instanceof LinearLayoutManager) {
            return ((LinearLayoutManager) lm).findFirstVisibleItemPosition();
        }
        return 0;
    }
}