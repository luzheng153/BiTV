package com.dsfish.bilitv.ui;

import android.content.Context;

import com.dsfish.bilitv.R;

/** 首页 / 列表页统一文案：登录引导、加载失败提示，避免各页面各写一套。 */
final class UiTexts {

    private UiTexts() {
    }

    /** 未登录空态：<功能>需要登录，按确定键登录 */
    static String loginRequired(String feature) {
        return feature + "需要登录，按确定键登录";
    }

    /** 加载失败空态：第一行统一重试提示，第二行给接口原因 */
    static String loadFailed(Context context, String message) {
        return context.getString(R.string.load_failed) + "\n" + message;
    }
}