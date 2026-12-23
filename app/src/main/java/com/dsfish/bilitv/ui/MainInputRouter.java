package com.dsfish.bilitv.ui;

import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

/** 首页输入分发：遥控器按键、触摸点击跟焦与鼠标滚轮。 */
final class MainInputRouter {

    private final AppCompatActivity activity;
    private final RecyclerView recycler;
    private final TextView emptyView;
    private final MainTabController tabs;
    private final HomeFocusNavigator focusNav;
    private final HomeControllerProvider controllers;

    /** v2.7：手指按下点（用来区分「点一下」和「拖动滚动」） */
    private float touchDownX, touchDownY;

    MainInputRouter(AppCompatActivity activity, RecyclerView recycler, TextView emptyView,
                    MainTabController tabs, HomeFocusNavigator focusNav,
                    HomeControllerProvider controllers) {
        this.activity = activity;
        this.recycler = recycler;
        this.emptyView = emptyView;
        this.tabs = tabs;
        this.focusNav = focusNav;
        this.controllers = controllers;
    }

    /** 焦点导航优先处理方向键链；返回 true 表示已消费。 */
    boolean dispatchKeyEvent(KeyEvent event) {
        return focusNav.handleKeyEvent(event);
    }

    /** 在 Activity 完成 super.dispatchTouchEvent 之后调用：处理点击跟焦与按下取消滚动接力。 */
    void afterTouch(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
            float dx = ev.getX() - touchDownX;
            float dy = ev.getY() - touchDownY;
            // 拖动过（滚动列表）就不抢焦点，只有「点一下」才跟
            if (dx * dx + dy * dy <= 40f * 40f) {
                View target = TouchSupport.findFocusableUnder(
                        activity.getWindow().getDecorView(), ev.getX(), ev.getY());
                if (target != null && target != activity.getCurrentFocus()) {
                    target.requestFocusFromTouch();
                }
            }
        } else if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchDownX = ev.getX();
            touchDownY = ev.getY();
            focusNav.cancelPendingFocus();
        }
    }

    /** v2.7：鼠标滚轮 = 滚指针底下的列表 / 横向菜单行（手指拖动 RecyclerView 本身就能滚） */
    boolean dispatchGenericMotionEvent(MotionEvent ev) {
        return TouchSupport.handleWheel(activity, ev, recycler);
    }

    /**
     * 遥控器按键：菜单键切分类/频道/Tab，上键回 Tab 栏，下键进菜单或列表，返回键逐级回退。
     * 返回 false 时交回 Activity 走 super.onKeyDown。
     */
    boolean handleKeyDown(int keyCode, KeyEvent event) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_MENU: {
                // 搜索结果页：菜单键循环切换 视频/直播/用户/番剧/影视
                if (tabs.currentTab() == MainActivity.TAB_SEARCH) {
                    SearchController search = controllers.search();
                    if (search.hasVisibleMenu()) {
                        String sn = search.cycleType();
                        Toast.makeText(activity, "搜索分类：" + sn,
                                Toast.LENGTH_SHORT).show();
                        return true;
                    }
                }
                // 直播页：菜单键循环切换 一级频道（推荐 → 各频道 → 推荐）
                if (tabs.currentTab() == MainActivity.TAB_LIVE) {
                    LiveTabController live = controllers.live();
                    if (live.canCycleChannels()) {
                        int next = live.getParentIdx() + 1;
                        if (next >= live.areaCount()) next = -1;
                        live.selectLiveParent(next);
                        Toast.makeText(activity, "频道：" + (next < 0 ? "推荐" : live.areaName(next)),
                                Toast.LENGTH_SHORT).show();
                        return true;
                    }
                }
                // 其余页面：循环切换 Tab（跳过设置里被隐藏的收藏页）
                tabs.cycleTabAndFocus();
                return true;
            }
            case KeyEvent.KEYCODE_DPAD_UP: {
                // 列表第一行按上 → 焦点回 Tab 栏。
                // v2.8：只看「当前第一可见行」，并且只有页面没有菜单行时才回 Tab；
                // 有菜单行（直播/排行榜/热门/搜索）的页面已经在上面的 dispatchKeyEvent 里逐级回退过了。
                View focused = activity.getCurrentFocus();
                if (!focusNav.pageHasMenuRows() && focusNav.isFirstGridRow(focused) && focusNav.inGrid(focused)) {
                    TextView ct = tabs.tabView(tabs.currentTab());
                    if (ct != null) {
                        ct.requestFocus();
                        return true;
                    }
                }
                break;
            }
            case KeyEvent.KEYCODE_DPAD_DOWN: {
                // 在 Tab 栏按下 → 有菜单行先进菜单，没有菜单行落到正下方那一列
                View focused = activity.getCurrentFocus();
                if (focused != null && tabs.isTab(focused)) {
                    if (focusNav.pageHasMenuRows()) {
                        int current = tabs.currentTab();
                        if (current == MainActivity.TAB_LIVE) {
                            controllers.live().focusParentTab();
                        } else if (current == MainActivity.TAB_RANK) {
                            controllers.rank().focusRankTab();
                        } else if (current == MainActivity.TAB_HOT) {
                            controllers.hot().focusHotTab();
                        } else if (current == MainActivity.TAB_SEARCH) {
                            controllers.search().focusTypeTab();
                        }
                        return true;
                    }
                    if (emptyView.getVisibility() == View.VISIBLE) {
                        emptyView.requestFocus();
                    } else if (!focusNav.focusGridUnderTopBar(focused)) {
                        focusNav.focusFirstItem();
                    }
                    return true;
                }
                if (focused != null && focusNav.stepDownInList(focused)) {
                    return true;
                }
                // 焦点已经到列表最后几项时补货：滚动到底时 onScrolled 不会再来，
                // 光靠滚动监听会卡在最后一页（历史记录尤其明显）
                focusNav.maybeLoadMoreByFocus();
                break;
            }
            case KeyEvent.KEYCODE_BACK: {
                // 按住不放会连发 ACTION_DOWN：以前第二次就满足「2 秒内两次」直接退出
                if (event.getRepeatCount() > 0) return true;
                tabs.handleBackHome();
                return true;
            }
            default:
                break;
        }
        return false;
    }
}