package com.dsfish.bilitv.ui;

import android.content.Context;
import android.widget.TextView;

import com.dsfish.bilitv.R;

/** 首页二级菜单标签（排行榜分类 / 每周必看 / 直播频道 / 搜索分类与排序）的统一外观。 */
final class SubTabStyle {

    private SubTabStyle() {
    }

    static void apply(Context context, TextView tv, boolean on) {
        tv.setTextSize(17);
        tv.setPadding(dp(context, 16), dp(context, 7), dp(context, 16), dp(context, 7));
        tv.setMaxLines(1);
        tv.setSingleLine(true);
        tv.setBackgroundResource(R.drawable.bg_tab);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(false);
        tv.setSelected(on);
        tv.setAlpha(on ? 1.0f : 0.6f);
        tv.setTextColor(on ? 0xFFFF9EC4 : 0xFFEDEDED);
    }

    static int dp(Context context, int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}