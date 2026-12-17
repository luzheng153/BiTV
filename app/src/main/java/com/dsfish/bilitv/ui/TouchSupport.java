package com.dsfish.bilitv.ui;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ScrollView;

import androidx.recyclerview.widget.RecyclerView;

/**
 * v2.7 触摸 / 鼠标的公共部分。
 *
 * RecyclerView 自己在手指拖动时会滚，但鼠标滚轮（ACTION_SCROLL）在电视盒子上
 * 默认是丢给「当前焦点控件」的，指针底下是什么就滚什么这件事得自己补。
 * 这里的做法：按指针位置在视图树里找最内层可滚容器，竖向滚轮滚它，
 * 顶层 Tab / 排行榜 / 每周必看那几行横向滚动条遇到滚轮就当横向用。
 *
 * 焦点部分不在这里做：卡片、Tab、设置行在布局里都开了 focusableInTouchMode，
 * 手指点到即拿焦点，随后按遥控器方向键就从那里接着走，不会跳回上一次的老位置。
 */
public final class TouchSupport {

    /** 滚轮一格滚多远（dp）：约等于一行卡片的高度 */
    private static final int WHEEL_DP = 110;

    private TouchSupport() {
    }

    /**
     * 处理鼠标滚轮。命中就返回 true，调用方的 dispatchGenericMotionEvent 直接吞掉。
     *
     * @param fallback 指针底下没有可滚容器时退回去滚这一个（一般是内容区列表）
     */
    public static boolean handleWheel(Activity a, MotionEvent ev, View fallback) {
        if (ev.getAction() != MotionEvent.ACTION_SCROLL) return false;
        float v = ev.getAxisValue(MotionEvent.AXIS_VSCROLL);
        float h = ev.getAxisValue(MotionEvent.AXIS_HSCROLL);
        if (v == 0f && h == 0f) return false;
        View target = findScrollable(a.getWindow().getDecorView(), ev.getX(), ev.getY());
        if (target == null) target = fallback;
        return scroll(target, v, h, a.getResources().getDisplayMetrics().density);
    }

    private static boolean scroll(View target, float v, float h, float density) {
        if (target == null || target.getVisibility() != View.VISIBLE) return false;
        int step = Math.max(1, Math.round(WHEEL_DP * density));
        if (target instanceof RecyclerView) {
            RecyclerView rv = (RecyclerView) target;
            RecyclerView.LayoutManager lm = rv.getLayoutManager();
            if (lm == null) return false;
            if (lm.canScrollVertically()) {
                rv.scrollBy(0, Math.round(-v * step));
                return true;
            }
            if (lm.canScrollHorizontally()) {
                // 横向网格（目前没有）也认滚轮
                rv.scrollBy(Math.round(-v * step), 0);
                return true;
            }
            return false;
        }
        if (target instanceof HorizontalScrollView) {
            // 横向那一行（顶部 Tab、排行榜 21 个分类、每周必看期数）：竖向滚轮当横向用
            float d = v != 0f ? v : h;
            ((HorizontalScrollView) target).scrollBy(Math.round(-d * step), 0);
            return true;
        }
        if (target instanceof ScrollView) {
            ((ScrollView) target).scrollBy(0, Math.round(-v * step));
            return true;
        }
        return false;
    }

    /** 从深到浅找指针底下最内层的可滚容器（子控件在上层，先问子控件） */
    private static View findScrollable(View root, float x, float y) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View child = g.getChildAt(i);
                if (!inside(child, x, y)) continue;
                View r = findScrollable(child, x, y);
                if (r != null) return r;
            }
            // 子控件里没有可滚的（比如点在卡片的边距上）→ 滚自己
            if (isScrollable(root) && root.isShown()) return root;
            return null;
        }
        return isScrollable(root) && root.isShown() ? root : null;
    }

    private static boolean isScrollable(View v) {
        return v instanceof RecyclerView
                || v instanceof HorizontalScrollView
                || v instanceof ScrollView;
    }

    private static boolean inside(View v, float x, float y) {
        if (v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationInWindow(loc);
        return x >= loc[0] && x < loc[0] + v.getWidth()
                && y >= loc[1] && y < loc[1] + v.getHeight();
    }

    /**
     * 找出指针底下最内层的可聚焦控件（不含 RecyclerView 自己）。
     * 主界面用它做「手指点到哪儿、焦点跟到哪儿」，这样点完 Tab 之后遥控器就从那个 Tab 接着走。
     */
    public static View findFocusableUnder(View root, float x, float y) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View child = g.getChildAt(i);
                if (!inside(child, x, y)) continue;
                View r = findFocusableUnder(child, x, y);
                if (r != null) return r;
            }
        }
        if (root.isFocusable() && !isScrollable(root) && root.isShown()) return root;
        return null;
    }
}