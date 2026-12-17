package com.dsfish.bilitv.player;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

/**
 * 暂停水印：画面正中两根「肥嘟嘟」的竖条，30% 不透明的乳白，不带任何外框。
 *
 * 就是最直白的暂停号：两根胶囊形竖条，圆头圆脑、够粗够胖（宽 = 高 × 0.2），
 * 颜色淡到不抢画面，但一眼能看出「停在这儿了」。
 * 不动、不吃按键，只在暂停时显示。
 */
public class PauseWatermark extends View {

    /** 30% 不透明的乳白 */
    private static final int CREAM_30 = 0x4DFDF8F0;

    /** 竖条高度 / 控件高度 */
    private static final float BAR_H_RATIO = 0.62f;
    /** 竖条宽度 / 控件高度：0.2 才够肥（老版 0.14 看着像两条细缝） */
    private static final float BAR_W_RATIO = 0.20f;
    /** 两根竖条之间的空隙 / 控件高度 */
    private static final float GAP_RATIO = 0.15f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public PauseWatermark(Context context) {
        super(context);
        init();
    }

    public PauseWatermark(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public PauseWatermark(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(CREAM_30);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float barH = h * BAR_H_RATIO;
        float barW = h * BAR_W_RATIO;
        float gap = h * GAP_RATIO;
        float radius = barW * 0.5f;              // 半圆头：胶囊形，才「嘟嘟」
        float totalW = barW * 2 + gap;
        float left = (w - totalW) / 2f;
        float top = (h - barH) / 2f;

        rect.set(left, top, left + barW, top + barH);
        canvas.drawRoundRect(rect, radius, radius, paint);
        rect.set(left + barW + gap, top, left + totalW, top + barH);
        canvas.drawRoundRect(rect, radius, radius, paint);
    }
}