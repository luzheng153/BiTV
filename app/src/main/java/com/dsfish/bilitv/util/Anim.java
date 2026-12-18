package com.dsfish.bilitv.util;

import android.app.Activity;
import android.content.Context;

import com.dsfish.bilitv.R;

/**
 * 过渡动画统一入口（v3.2.1）。
 *
 * 全部走 overridePendingTransition，行为在 Android 6（小米盒子4）上确定可控：
 * - 子页面（搜索 / 登录 / UP 主空间 / 收藏夹 / 剧集详情）：右侧滑入 + 淡入，返回时反向滑出；
 * - 播放页 / 直播页：一律 NONE（overridePendingTransition(0, 0)），进出场和页内面板、弹窗都不带任何动画，
 *   保持原来的即时切换效果，也避免视频画面跟随窗口位移掉帧；
 * - 弹窗：R.style.DialogAnim（见 styles.xml），在主页各 dialog.show() 前 setWindowAnimations。
 *
 * 出问题时把 ENABLED 改成 false 即可整体退回无动画，不影响任何功能逻辑。
 */
public final class Anim {

    private Anim() {
    }

    /** 总开关：false = 所有页面切换动画关闭 */
    public static boolean ENABLED = true;

    /** 子页面滑入（从右侧进） */
    public static final int PAGE_IN = 0;
    /** 子页面滑出（向右退） */
    public static final int PAGE_OUT = 1;
    /** 明确不要任何窗口动画（播放页 / 直播页进出场用） */
    public static final int NONE = 2;

    private static Activity act(Context c) {
        return c instanceof Activity ? (Activity) c : null;
    }

    /** startActivity / startActivityForResult 之后立刻调用 */
    public static void open(Context c, int kind) {
        Activity a = act(c);
        if (a == null || a.isFinishing()) return;
        try {
            if (kind == NONE) {
                // 无动画不受总开关影响：播放页永远保持即时切换
                a.overridePendingTransition(0, 0);
                return;
            }
            if (!ENABLED) return;
            if (kind == PAGE_IN) {
                a.overridePendingTransition(R.anim.page_in_enter, R.anim.page_in_exit);
            }
        } catch (Exception ignored) {
        }
    }

    /** finish() 之后立刻调用；kind 是「这个页面以哪种方式退场」 */
    public static void close(Activity a, int kind) {
        // 注意：finish() 之后 isFinishing() 已经是 true，这里不能拿它当守卫
        if (a == null || a.isDestroyed()) return;
        try {
            if (kind == NONE) {
                a.overridePendingTransition(0, 0);
                return;
            }
            if (!ENABLED) return;
            if (kind == PAGE_OUT) {
                a.overridePendingTransition(R.anim.page_out_enter, R.anim.page_out_exit);
            }
        } catch (Exception ignored) {
        }
    }

    /** 子页面统一「返回」：finish + 反向滑出 */
    public static void backOut(Activity a) {
        if (a == null) return;
        a.finish();
        close(a, PAGE_OUT);
    }
}