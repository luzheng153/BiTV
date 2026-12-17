package com.dsfish.bilitv.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * 固定宽高比的容器：宽度跟随父布局，高度 = 宽度 / ratio。
 * 用于视频封面，保证任何分辨率、任何列数下都是标准 16:9，不会变成 4:3 或拉伸。
 */
public class RatioFrame extends FrameLayout {

    /** 宽 / 高，默认 16:9 */
    private float ratio = 16f / 9f;

    public RatioFrame(Context context) {
        super(context);
    }

    public RatioFrame(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RatioFrame(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setRatio(float widthOverHeight) {
        if (widthOverHeight > 0) {
            ratio = widthOverHeight;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int mode = MeasureSpec.getMode(widthMeasureSpec);
        if (w > 0 && mode != MeasureSpec.UNSPECIFIED) {
            int h = Math.round(w / ratio);
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            return;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
