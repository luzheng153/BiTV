package com.dsfish.bilitv.ui;

import android.animation.ObjectAnimator;
import android.view.View;

/** 焦点缩放动画：遥控器选中卡片时放大并加边框 */
public class FocusEffect implements View.OnFocusChangeListener {

    private static final float SCALE = 1.06f;
    private static final long DUR = 160L;

    @Override
    public void onFocusChange(View v, boolean hasFocus) {

        float target = hasFocus ? SCALE : 1.0f;
        v.animate()
                .scaleX(target)
                .scaleY(target)
                .setDuration(DUR)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .start();
        v.setSelected(hasFocus);
        // 放大后需抬高，避免被相邻卡片裁掉
        v.setElevation(hasFocus ? 12f : 0f);
    }
}
