package com.dsfish.bilitv.ui;

import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.dsfish.bilitv.model.CardItem;

/** 首页输入分发：遥控器按键、触摸点击跟焦与鼠标滚轮。 */
final class MainInputRouter {

    /** 推荐卡片长按菜单入口（由 Activity 接到 RecommendCardMenuController）。 */
    interface CardMenuHost {
        boolean isCardMenuShowing();

        boolean showRecommendCardMenu(CardItem item);
    }

    private final AppCompatActivity activity;
    private final RecyclerView recycler;
    private final TextView emptyView;
    private final MainTabController tabs;
    private final HomeFocusNavigator focusNav;
    private final HomeControllerProvider controllers;
    private final CardMenuHost cardMenuHost;

    /** v2.7：手指按下点（用来区分「点一下」和「拖动滚动」） */
    private float touchDownX, touchDownY;

    /** 长按确定键手势状态：首次按下交给卡片正常点击，重复/超时后才弹菜单。 */
    private int confirmKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    private boolean confirmLongPressHandled;
    private View confirmPressedCard;

    MainInputRouter(AppCompatActivity activity, RecyclerView recycler, TextView emptyView,
                    MainTabController tabs, HomeFocusNavigator focusNav,
                    HomeControllerProvider controllers, CardMenuHost cardMenuHost) {
        this.activity = activity;
        this.recycler = recycler;
        this.emptyView = emptyView;
        this.tabs = tabs;
        this.focusNav = focusNav;
        this.controllers = controllers;
        this.cardMenuHost = cardMenuHost;
    }

    /** 焦点导航优先处理方向键链；推荐卡片长按确定键也在这里拦。返回 true 表示已消费。 */
    boolean dispatchKeyEvent(KeyEvent event) {
        if (focusNav.handleKeyEvent(event)) return true;
        return handleRecommendLongPress(event);
    }

    private static boolean isConfirmKey(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_CENTER
                || keyCode == KeyEvent.KEYCODE_ENTER
                || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
                || keyCode == KeyEvent.KEYCODE_BUTTON_A;
    }

    private boolean isLongPressElapsed(KeyEvent event) {
        return event.getEventTime() - event.getDownTime()
                >= ViewConfiguration.getLongPressTimeout();
    }

    private boolean handleRecommendLongPress(KeyEvent event) {
        if (cardMenuHost == null) return false;
        final int keyCode = event.getKeyCode();
        if (!isConfirmKey(keyCode)) return false;

        final int action = event.getAction();
        if (action == KeyEvent.ACTION_DOWN) {
            if (event.getRepeatCount() == 0) {
                confirmKeyCode = keyCode;
                confirmLongPressHandled = false;
                confirmPressedCard = null;
                return false;   // 首次按下仍交给卡片，短按的点击行为不变
            }
            if (keyCode != confirmKeyCode) return false;
            if (confirmLongPressHandled) return true;
            // 收到连发说明已经按住一段时间；部分合成/厂商事件的时长会差几毫秒，不重复卡阈值
            if (triggerRecommendCardMenu()) {
                confirmLongPressHandled = true;
                return true;
            }
            // 当前焦点不在推荐视频卡片上：不拦截，维持原来的按键行为
            resetConfirmGesture();
            return false;
        }

        if (action == KeyEvent.ACTION_UP) {
            if (keyCode != confirmKeyCode) return false;
            boolean consumed = confirmLongPressHandled;
            // 有些遥控器长按不连发，只在抬起时给一次事件：按按住时长兜底
            if (!consumed && isLongPressElapsed(event) && triggerRecommendCardMenu()) {
                consumed = true;
            }
            resetConfirmGesture();
            return consumed;
        }

        return false;
    }

    /** 只有焦点在推荐 Tab 的普通视频卡片上才弹菜单。 */
    private boolean triggerRecommendCardMenu() {
        if (tabs.currentTab() != MainActivity.TAB_RCMD) return false;
        if (recycler == null) return false;
        RecyclerView.Adapter<?> raw = recycler.getAdapter();
        if (!(raw instanceof CardAdapter)) return false;
        CardAdapter adapter = (CardAdapter) raw;
        View focused = activity.getCurrentFocus();
        if (focused == null) return false;
        View card = recycler.findContainingItemView(focused);
        if (card == null || !card.hasFocus()) return false;
        int pos = recycler.getChildAdapterPosition(card);
        if (pos == RecyclerView.NO_POSITION || pos >= adapter.getItemCount()) return false;
        CardItem item = adapter.getData().get(pos);
        if (item == null || item.type != CardItem.TYPE_VIDEO
                || item.isPgc() || TextUtils.isEmpty(item.bvid)) return false;
        if (cardMenuHost.isCardMenuShowing()) return true;

        card.setPressed(false);
        confirmPressedCard = card;
        return cardMenuHost.showRecommendCardMenu(item);
    }

    private void resetConfirmGesture() {
        if (confirmPressedCard != null) {
            confirmPressedCard.setPressed(false);
            confirmPressedCard = null;
        }
        confirmKeyCode = KeyEvent.KEYCODE_UNKNOWN;
        confirmLongPressHandled = false;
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
                View focused = activity.getCurrentFocus();
                // 不在网格第 0 行：先逐行往上挪，别跳过上面几行直接回菜单 / 顶栏
                if (focused != null && focusNav.stepUpInList(focused)) return true;
                // 网格第 0 行按上 → 焦点回 Tab 栏（有菜单行的页面由上面的 dispatchKeyEvent 逐级回退）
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