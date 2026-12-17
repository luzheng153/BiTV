package com.dsfish.bilitv.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/**
 * 屏幕最底部那条细进度条。
 *
 * 之所以不用系统 ProgressBar：水平样式的 progressDrawable 自带内边距，
 * 高度压到 3~4dp 时在 Android 6 上基本看不见。这里直接画两条矩形，
 * 想要多细就多细，而且没有按钮、没有图标、不吃按键。
 */
public class ThinProgressBar extends View {

    private final Paint paint = new Paint();
    private float ratio = 0f;

    public ThinProgressBar(Context context) {
        super(context);
        init();
    }

    public ThinProgressBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ThinProgressBar(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.FILL);
        // 只有 1.8dp 高，开抗锯齿才不会有断线感
        paint.setAntiAlias(true);
        paint.setDither(true);
    }

    /** 0 ~ 1 */
    public void setRatio(float r) {
        if (r < 0f) r = 0f;
        if (r > 1f) r = 1f;
        if (Math.abs(r - ratio) < 0.0005f) return;
        ratio = r;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        // 轨道：半透明白（0x33）。用黑色轨道在黑边/黑底上会直接看不见，
        // 整条进度条看起来就“没和屏幕对齐”了，所以这里用白色，亮度低到不刺眼
        paint.setColor(0x40FFFFFF);
        canvas.drawRect(0, 0, w, h, paint);
        // 已播放部分：B 站粉 #FF6699，半透明（透明度同样 +50%）
        paint.setColor(0x80FF6699);
        canvas.drawRect(0, 0, w * ratio, h, paint);
    }
}
