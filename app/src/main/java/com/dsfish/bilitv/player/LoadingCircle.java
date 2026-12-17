package com.dsfish.bilitv.player;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 加载 / 缓冲圈：画面正中一个「肥嘟嘟」的圆环，30% 不透明的乳白。
 *
 * 环本身很粗（线宽 = 直径的 14%）、两个端头是圆的，看起来胖乎乎的；
 * 环上留一道 90° 的缺口，整圈匀速转，一眼就能看出是在转、在加载。
 * 只在可见时转，隐藏 / 离开窗口就停掉动画，不吃电量。
 */
public class LoadingCircle extends View {

    /** 30% 不透明的乳白，和暂停水印同色 */
    private static final int CREAM_30 = 0x4DFDF8F0;
    /** 环扫过的角度：留个 90° 缺口才看得出在转 */
    private static final float SWEEP = 270f;
    /** 线宽占控件边长的比例，0.14 才「肥」 */
    private static final float LINE_RATIO = 0.14f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF oval = new RectF();

    private ValueAnimator anim;
    private float angle;

    public LoadingCircle(Context context) {
        super(context);
        init();
    }

    public LoadingCircle(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public LoadingCircle(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setClickable(false);
        setFocusable(false);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(CREAM_30);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        float size = Math.min(w, h);
        float line = size * LINE_RATIO;
        paint.setStrokeWidth(line);

        float r = (size - line) / 2f;
        float cx = w / 2f;
        float cy = h / 2f;
        oval.set(cx - r, cy - r, cx + r, cy + r);
        canvas.drawArc(oval, angle, SWEEP, false, paint);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncAnim();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncAnim();
    }

    private void syncAnim() {
        boolean run = getVisibility() == VISIBLE
                && getWindowVisibility() == VISIBLE
                && isAttachedToWindow();
        if (run) startAnim(); else stopAnim();
    }

    private void startAnim() {
        if (anim != null && anim.isRunning()) return;
        anim = ValueAnimator.ofFloat(0f, 360f);
        anim.setDuration(1000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                angle = (Float) a.getAnimatedValue();
                invalidate();
            }
        });
        anim.start();
    }

    private void stopAnim() {
        if (anim == null) return;
        anim.cancel();
        anim = null;
    }
}