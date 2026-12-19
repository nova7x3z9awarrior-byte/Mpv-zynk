package com.nexaplay.video;

import android.content.Context;
import android.util.AttributeSet;
import androidx.core.widget.NestedScrollView;

public class MaxHeightScrollView extends NestedScrollView {
    private float maxHeightFraction = 0f;

    public MaxHeightScrollView(Context context) {
        super(context);
        setNestedScrollingEnabled(true);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setNestedScrollingEnabled(true);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setNestedScrollingEnabled(true);
    }

    public void setMaxHeightFraction(float fraction) {
        if (this.maxHeightFraction != fraction) {
            this.maxHeightFraction = fraction;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (maxHeightFraction > 0f) {
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int maxH = Math.max(1, Math.round(screenH * maxHeightFraction));
            int mode = MeasureSpec.getMode(heightMeasureSpec);
            int size = MeasureSpec.getSize(heightMeasureSpec);
            int cappedSize = (mode == MeasureSpec.UNSPECIFIED) ? maxH : Math.min(size, maxH);
            heightMeasureSpec = MeasureSpec.makeMeasureSpec(cappedSize, MeasureSpec.AT_MOST);
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }
}
