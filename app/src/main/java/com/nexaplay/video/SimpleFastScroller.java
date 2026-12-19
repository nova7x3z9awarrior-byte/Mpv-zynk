package com.nexaplay.video;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * Simple, minimal, theme-aware vertical fast-scroll bar with no preview bubble.
 */
public class SimpleFastScroller extends View {
    private static final String TAG = "SimpleFastScroller";
    private static final long AUTO_HIDE_DELAY_MS = 1400L;
    private static final long FADE_IN_MS = 110L;
    private static final long FADE_OUT_MS = 260L;

    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF thumbRect = new RectF();
    private final RectF trackRect = new RectF();

    @Nullable
    private RecyclerView recyclerView;
    private boolean darkMode = true;
    private int accentColor = 0xFF3B82F6;

    private float thumbWidthIdlePx;
    private float thumbWidthDragPx;
    private float trackWidthPx;
    private float edgeMarginPx;
    private float minThumbHeightPx;
    private float maxThumbHeightPx;
    private float minScrollableDeltaPx;

    private float currentThumbWidthPx;
    private float thumbTopPx = 0f;
    private float thumbHeightPx = 0f;
    private boolean scrollable = false;
    private boolean dragging = false;
    private boolean barVisible = false;
    private float dragGrabOffsetPx = 0f;
    private float barAlpha = 0f;

    @Nullable
    private ValueAnimator alphaAnimator;
    @Nullable
    private ValueAnimator widthAnimator;

    private final Runnable hideRunnable = this::fadeOut;

    private final RecyclerView.OnScrollListener scrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
            updateThumbFromRecyclerView();
            if (scrollable && (dy != 0 || dragging)) {
                showBar();
                if (!dragging) {
                    scheduleHide();
                }
            } else if (!scrollable && !dragging) {
                hideImmediate();
            }
        }

        @Override
        public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE && !dragging) {
                scheduleHide();
            } else if (newState != RecyclerView.SCROLL_STATE_IDLE && scrollable) {
                showBar();
            }
        }
    };

    public SimpleFastScroller(Context context) {
        super(context);
        init(context);
    }

    public SimpleFastScroller(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public SimpleFastScroller(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(Context ctx) {
        float d = ctx.getResources().getDisplayMetrics().density;
        thumbWidthIdlePx = 3.5f * d;
        thumbWidthDragPx = 6f * d;
        trackWidthPx = 2f * d;
        edgeMarginPx = 3.5f * d;
        minThumbHeightPx = 36f * d;
        maxThumbHeightPx = 84f * d;
        minScrollableDeltaPx = 28f * d;
        currentThumbWidthPx = thumbWidthIdlePx;
        updatePaints();
        setWillNotDraw(false);
        setAlpha(0f);
        setVisibility(View.VISIBLE);
    }

    public void applyTheme(boolean dark, int accent) {
        this.darkMode = dark;
        this.accentColor = accent;
        updatePaints();
        invalidate();
    }

    private void updatePaints() {
        int thumbBase = dragging
                ? accentColor
                : ColorUtils.setAlphaComponent(accentColor, darkMode ? 0xCC : 0xB8);
        thumbPaint.setColor(thumbBase);
        thumbPaint.setStyle(Paint.Style.FILL);

        int trackBase = darkMode ? 0x24FFFFFF : 0x1A000000;
        trackPaint.setColor(trackBase);
        trackPaint.setStyle(Paint.Style.FILL);
    }

    public void attachToRecyclerView(@Nullable RecyclerView rv) {
        if (this.recyclerView == rv) return;
        if (this.recyclerView != null) {
            this.recyclerView.removeOnScrollListener(scrollListener);
        }
        this.recyclerView = rv;
        if (rv != null) {
            rv.addOnScrollListener(scrollListener);
            rv.post(this::updateThumbFromRecyclerView);
        } else {
            hideImmediate();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(hideRunnable);
        cancelAnimators();
        if (recyclerView != null) {
            recyclerView.removeOnScrollListener(scrollListener);
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateThumbFromRecyclerView();
    }

    private float getTrackTop() {
        return getPaddingTop();
    }

    private float getTrackBottom() {
        return Math.max(getTrackTop(), getHeight() - getPaddingBottom());
    }

    private void updateThumbFromRecyclerView() {
        if (recyclerView == null || getHeight() <= 0) {
            scrollable = false;
            return;
        }
        int range = recyclerView.computeVerticalScrollRange();
        int extent = recyclerView.computeVerticalScrollExtent();
        int offset = recyclerView.computeVerticalScrollOffset();
        float trackLen = getTrackBottom() - getTrackTop();

        if (trackLen <= minThumbHeightPx || range <= extent + minScrollableDeltaPx) {
            scrollable = false;
            if (!dragging) hideImmediate();
            invalidate();
            return;
        }
        scrollable = true;
        float ratio = extent / (float) Math.max(1, range);
        thumbHeightPx = Math.max(minThumbHeightPx, Math.min(maxThumbHeightPx, trackLen * ratio));
        float maxThumbTravel = Math.max(1f, trackLen - thumbHeightPx);
        float maxScrollOffset = Math.max(1f, range - extent);
        float fraction = Math.max(0f, Math.min(1f, offset / maxScrollOffset));
        if (!dragging) {
            thumbTopPx = getTrackTop() + (fraction * maxThumbTravel);
        }
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (!scrollable || barAlpha <= 0.01f) return;

        float trackTop = getTrackTop();
        float trackBottom = getTrackBottom();
        float right = getWidth() - getPaddingEnd() - edgeMarginPx;

        if (dragging) {
            float trackLeft = right - (currentThumbWidthPx + trackWidthPx) * 0.5f;
            trackRect.set(trackLeft, trackTop, trackLeft + trackWidthPx, trackBottom);
            int prevTrackAlpha = trackPaint.getAlpha();
            trackPaint.setAlpha(Math.round(prevTrackAlpha * barAlpha));
            float tr = trackWidthPx * 0.5f;
            canvas.drawRoundRect(trackRect, tr, tr, trackPaint);
            trackPaint.setAlpha(prevTrackAlpha);
        }

        float thumbLeft = right - currentThumbWidthPx;
        thumbRect.set(thumbLeft, thumbTopPx, right, thumbTopPx + thumbHeightPx);
        int prevThumbAlpha = thumbPaint.getAlpha();
        thumbPaint.setAlpha(Math.round(prevThumbAlpha * barAlpha));
        float radius = currentThumbWidthPx * 0.5f;
        canvas.drawRoundRect(thumbRect, radius, radius, thumbPaint);
        thumbPaint.setAlpha(prevThumbAlpha);
    }

    @Override
    public boolean onTouchEvent(@NonNull MotionEvent event) {
        if (recyclerView == null || !scrollable) return false;

        int action = event.getActionMasked();
        float y = event.getY();

        switch (action) {
            case MotionEvent.ACTION_DOWN: {
                if (barAlpha <= 0.05f) return false;
                float touchPad = thumbHeightPx * 0.25f + dp(12);
                if (y < getTrackTop() - dp(8) || y > getTrackBottom() + dp(8)) return false;
                boolean insideThumb = y >= thumbTopPx - touchPad && y <= thumbTopPx + thumbHeightPx + touchPad;
                dragging = true;
                removeCallbacks(hideRunnable);
                showBar();
                updatePaints();
                animateThumbWidth(thumbWidthDragPx);
                dragGrabOffsetPx = insideThumb ? (y - thumbTopPx) : (thumbHeightPx * 0.5f);
                ViewParent parent = getParent();
                if (parent != null) parent.requestDisallowInterceptTouchEvent(true);
                scrollToTouchY(y);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) return false;
                scrollToTouchY(y);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) return false;
                dragging = false;
                updatePaints();
                animateThumbWidth(thumbWidthIdlePx);
                ViewParent parent = getParent();
                if (parent != null) parent.requestDisallowInterceptTouchEvent(false);
                scheduleHide();
                return true;
            }
            default:
                return dragging;
        }
    }

    private void scrollToTouchY(float y) {
        if (recyclerView == null) return;
        float trackTop = getTrackTop();
        float trackBottom = getTrackBottom();
        float maxTravel = Math.max(1f, (trackBottom - trackTop) - thumbHeightPx);
        float newTop = Math.max(trackTop, Math.min(trackTop + maxTravel, y - dragGrabOffsetPx));
        thumbTopPx = newTop;
        float fraction = (newTop - trackTop) / maxTravel;

        RecyclerView.Adapter<?> adapter = recyclerView.getAdapter();
        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (adapter == null || lm == null) {
            invalidate();
            return;
        }
        int itemCount = adapter.getItemCount();
        if (itemCount <= 1) {
            invalidate();
            return;
        }

        if (lm instanceof GridLayoutManager) {
            GridLayoutManager glm = (GridLayoutManager) lm;
            int span = Math.max(1, glm.getSpanCount());
            int totalRows = (itemCount + span - 1) / span;
            int targetRow = Math.min(totalRows - 1, Math.max(0, Math.round(fraction * (totalRows - 1))));
            int targetPos = Math.min(itemCount - 1, targetRow * span);
            glm.scrollToPositionWithOffset(targetPos, 0);
        } else if (lm instanceof LinearLayoutManager) {
            LinearLayoutManager llm = (LinearLayoutManager) lm;
            int targetPos = Math.min(itemCount - 1, Math.max(0, Math.round(fraction * (itemCount - 1))));
            llm.scrollToPositionWithOffset(targetPos, 0);
        } else {
            int targetPos = Math.min(itemCount - 1, Math.max(0, Math.round(fraction * (itemCount - 1))));
            recyclerView.scrollToPosition(targetPos);
        }
        invalidate();
    }

    private void showBar() {
        removeCallbacks(hideRunnable);
        if (barVisible && barAlpha >= 0.99f) return;
        barVisible = true;
        animateAlpha(1f, FADE_IN_MS);
    }

    private void scheduleHide() {
        removeCallbacks(hideRunnable);
        postDelayed(hideRunnable, AUTO_HIDE_DELAY_MS);
    }

    private void fadeOut() {
        if (dragging) return;
        barVisible = false;
        animateAlpha(0f, FADE_OUT_MS);
    }

    private void hideImmediate() {
        removeCallbacks(hideRunnable);
        barVisible = false;
        if (alphaAnimator != null) alphaAnimator.cancel();
        barAlpha = 0f;
        setAlpha(0f);
        invalidate();
    }

    private void animateAlpha(float target, long durationMs) {
        if (alphaAnimator != null) alphaAnimator.cancel();
        alphaAnimator = ValueAnimator.ofFloat(barAlpha, target);
        alphaAnimator.setDuration(durationMs);
        alphaAnimator.addUpdateListener(anim -> {
            barAlpha = (float) anim.getAnimatedValue();
            setAlpha(barAlpha);
            invalidate();
        });
        alphaAnimator.start();
    }

    private void animateThumbWidth(float targetWidth) {
        if (widthAnimator != null) widthAnimator.cancel();
        widthAnimator = ValueAnimator.ofFloat(currentThumbWidthPx, targetWidth);
        widthAnimator.setDuration(120L);
        widthAnimator.addUpdateListener(anim -> {
            currentThumbWidthPx = (float) anim.getAnimatedValue();
            invalidate();
        });
        widthAnimator.start();
    }

    private void cancelAnimators() {
        if (alphaAnimator != null) alphaAnimator.cancel();
        if (widthAnimator != null) widthAnimator.cancel();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    public boolean isDragging() {
        return dragging;
    }

    public boolean isBarScrollable() {
        return scrollable;
    }

    public int getCurrentAccentColor() {
        return accentColor;
    }
}
