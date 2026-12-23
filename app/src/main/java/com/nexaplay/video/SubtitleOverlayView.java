package com.nexaplay.video;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.text.HtmlCompat;

public class SubtitleOverlayView extends AppCompatTextView {

    public interface Listener {
        void onSubtitleSizePinched(int newSizeSp);
        void onSubtitlePositionChanged(float xNorm, float yNorm);
        void onSubtitleTapped();
    }

    private PrefsManager prefs;
    private Listener listener;
    private String currentRawText = "";
    private String currentStyledHtml = "";
    private boolean hudVisible = false;
    private int hudSeekBarTopPx = -1;
    private boolean inPipMode = false;
    private int stageWidthPx = 0;
    private int stageHeightPx = 0;

    private final Handler touchHandler = new Handler(Looper.getMainLooper());
    private ScaleGestureDetector scaleDetector;
    private boolean isDragging = false;
    private boolean isPinching = false;
    private boolean isPositionAnimating = false;
    private boolean interactionLocked = false;
    private float downRawX = 0f, downRawY = 0f;
    private float startTransX = 0f, startTransY = 0f;
    private float lastScaledSizeSp = 20f;
    private final int touchSlop;
    private final Runnable applyPosRun = () -> applyPosition(false);

    private final Runnable longPressRun = () -> {
        if (!isPinching && getVisibility() == VISIBLE) {
            isDragging = true;
            isPositionAnimating = false;
            animate().cancel();
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            animate().scaleX(1.04f).scaleY(1.04f).setDuration(85).start();
        }
    };

    public SubtitleOverlayView(Context context) {
        this(context, null);
    }

    public SubtitleOverlayView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SubtitleOverlayView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        init(context);
    }

    private void init(Context ctx) {
        setGravity(Gravity.CENTER);
        setTextAlignment(TEXT_ALIGNMENT_CENTER);
        setIncludeFontPadding(false);
        setLetterSpacing(0f);
        setLineSpacing(dp(2f), 1.08f);
        setPadding(dp(12f), dp(5f), dp(12f), dp(5f));
        try {
            Typeface roboto = ResourcesCompat.getFont(ctx, R.font.roboto);
            if (roboto != null) {
                setTypeface(roboto, Typeface.BOLD);
            } else {
                setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
            }
        } catch (Exception e) {
            setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        }
        setTextColor(Color.WHITE);
        setShadowLayer(dp(4.8f), 0f, dp(1.5f), 0xEE000000);

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                if (inPipMode) return false;
                touchHandler.removeCallbacks(longPressRun);
                isPinching = true;
                isDragging = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                lastScaledSizeSp = prefs != null ? prefs.getSubSize() : 20f;
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                lastScaledSizeSp = Math.max(12f, Math.min(56f, lastScaledSizeSp * factor));
                int rounded = Math.round(lastScaledSizeSp);
                setTextSize(TypedValue.COMPLEX_UNIT_SP, rounded);
                if (prefs != null && prefs.getSubSize() != rounded) {
                    prefs.setSubSize(rounded);
                    if (listener != null) listener.onSubtitleSizePinched(rounded);
                }
                post(() -> applyPosition(false));
                return true;
            }

            @Override public void onScaleEnd(ScaleGestureDetector detector) {
                isPinching = false;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
            }
        });
    }

    public void attachPrefs(PrefsManager prefsManager, @Nullable Listener l) {
        this.prefs = prefsManager;
        this.listener = l;
        applyAppearance();
    }

    public void setInteractionLocked(boolean locked) {
        this.interactionLocked = locked;
        if (locked) {
            touchHandler.removeCallbacks(longPressRun);
            if (isDragging) {
                isDragging = false;
                animate().scaleX(1f).scaleY(1f).setDuration(85).start();
            }
            isPinching = false;
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(false);
            }
        }
    }

    public void setDisplayScaleContext(boolean pipMode, int stageW, int stageH) {
        boolean changed = (this.inPipMode != pipMode)
                || (stageW > 0 && Math.abs(this.stageWidthPx - stageW) > 4)
                || (stageH > 0 && Math.abs(this.stageHeightPx - stageH) > 4);
        this.inPipMode = pipMode;
        if (stageW > 0) this.stageWidthPx = stageW;
        if (stageH > 0) this.stageHeightPx = stageH;
        if (changed) {
            applyAppearance();
        }
    }

    private Typeface resolveSubTypeface(int fontIdx) {
        try {
            switch (fontIdx) {
                case 1: {
                    Typeface t = ResourcesCompat.getFont(getContext(), R.font.outfit);
                    return t != null ? t : Typeface.SANS_SERIF;
                }
                case 2: {
                    Typeface t = ResourcesCompat.getFont(getContext(), R.font.plus_jakarta_sans);
                    return t != null ? t : Typeface.SANS_SERIF;
                }
                case 3:
                    return Typeface.SANS_SERIF;
                case 0:
                default: {
                    Typeface t = ResourcesCompat.getFont(getContext(), R.font.roboto);
                    return t != null ? t : Typeface.SANS_SERIF;
                }
            }
        } catch (Exception e) {
            return Typeface.SANS_SERIF;
        }
    }

    public void applyAppearance() {
        if (prefs == null) return;
        int baseSp = prefs.getSubSize();
        lastScaledSizeSp = baseSp;
        float effectiveSp;
        if (inPipMode) {
            effectiveSp = Math.max(8f, Math.min(11f, baseSp * 0.45f));
            setPadding(dp(5f), dp(2f), dp(5f), dp(2f));
            setLineSpacing(dp(1f), 1.02f);
        } else {
            setPadding(dp(12f), dp(5f), dp(12f), dp(5f));
            setLineSpacing(dp(2f), 1.08f);
            float scale = 1.0f;
            if (stageWidthPx > 0 && stageHeightPx > 0) {
                float density = Math.max(1f, getResources().getDisplayMetrics().density);
                float shortDp = Math.min(stageWidthPx, stageHeightPx) / density;
                if (shortDp < 330f) {
                    scale = Math.max(0.76f, shortDp / 360f);
                } else if (shortDp > 520f) {
                    scale = Math.min(1.22f, 1.0f + ((shortDp - 520f) / 1400f));
                }
            }
            effectiveSp = Math.max(10f, Math.min(58f, baseSp * scale));
        }
        setTextSize(TypedValue.COMPLEX_UNIT_SP, effectiveSp);

        int rgb = prefs.getSubColor() & 0x00FFFFFF;
        setTextColor(0xFF000000 | rgb);

        Typeface base = resolveSubTypeface(prefs.getSubFont());
        int style = prefs.isSubBold() ? Typeface.BOLD : Typeface.NORMAL;
        setTypeface(base, style);

        int outline = prefs.getSubOutlineThickness();
        if (prefs.isSubShadowEnabled() || outline > 0) {
            float radiusDp;
            switch (outline) {
                case 0: radiusDp = 2.6f; break;
                case 1: radiusDp = 3.6f; break;
                case 3: radiusDp = 6.4f; break;
                case 2:
                default: radiusDp = 4.8f; break;
            }
            setShadowLayer(dp(radiusDp), 0f, dp(1.4f), 0xEE000000);
        } else {
            setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT);
        }

        int bgOp = prefs.getSubBgOpacity();
        if (bgOp > 0) {
            GradientDrawable bg = new GradientDrawable();
            int alpha = Math.max(0, Math.min(255, bgOp));
            bg.setColor(Color.argb(alpha, 10, 12, 16));
            bg.setCornerRadius(dp(6f));
            setBackground(bg);
        } else {
            setBackground(null);
        }
        removeCallbacks(applyPosRun);
        post(applyPosRun);
    }

    public void setSubtitleText(@Nullable String text) {
        setSubtitleContent(text, null);
    }

    public void setSubtitleContent(@Nullable String text, @Nullable String styledHtml) {
        String next = text == null ? "" : text.trim();
        String nextHtml = styledHtml == null ? "" : styledHtml.trim();
        if (TextUtils.equals(next, currentRawText) && TextUtils.equals(nextHtml, currentStyledHtml)) {
            return;
        }
        currentRawText = next;
        currentStyledHtml = nextHtml;
        if (next.isEmpty()) {
            removeCallbacks(applyPosRun);
            animate().cancel();
            isPositionAnimating = false;
            setText("");
            setVisibility(GONE);
        } else {
            if (!nextHtml.isEmpty()) {
                setText(HtmlCompat.fromHtml(nextHtml, HtmlCompat.FROM_HTML_MODE_COMPACT));
            } else {
                setText(next);
            }
            setVisibility(VISIBLE);
            removeCallbacks(applyPosRun);
            post(() -> {
                if (!isDragging && !isPinching) {
                    applyPosition(isPositionAnimating);
                }
            });
        }
    }

    public void updateHudClearance(int seekBarTopInParentPx, boolean hudVisible, boolean animate) {
        removeCallbacks(applyPosRun);
        boolean changed = (this.hudVisible != hudVisible) || (this.hudSeekBarTopPx != seekBarTopInParentPx);
        this.hudVisible = hudVisible;
        this.hudSeekBarTopPx = seekBarTopInParentPx;
        if (changed || getVisibility() == VISIBLE) {
            if (getWidth() > 0 && getHeight() > 0) {
                applyPosition(animate);
            } else if (getVisibility() == VISIBLE) {
                post(() -> applyPosition(animate));
            }
        }
    }

    public void resetPosition() {
        if (prefs != null) prefs.resetSubPosNorm();
        applyPosition(true);
    }

    public void applyPosition(boolean animate) {
        if (!(getParent() instanceof View)) return;
        View parent = (View) getParent();
        int pw = parent.getWidth();
        int ph = parent.getHeight();
        int w = getWidth();
        int h = getHeight();
        if (pw <= 0 || ph <= 0 || w <= 0 || h <= 0) return;

        float xNorm = (inPipMode || prefs == null) ? 0.5f : prefs.getSubPosXNorm();
        float yNorm = (inPipMode || prefs == null) ? -1f : prefs.getSubPosYNorm();

        float targetCenterX = pw * Math.max(0.08f, Math.min(0.92f, xNorm));
        float minX = dp(inPipMode ? 4f : 12f);
        float maxX = Math.max(minX, pw - w - dp(inPipMode ? 4f : 12f));
        float targetX = Math.max(minX, Math.min(maxX, targetCenterX - (w / 2f)));

        float baseBottomMargin = dp(inPipMode ? 6 : (prefs != null ? Math.max(20, prefs.getSubBottomMargin()) : 36));
        float defaultBottomY = ph - baseBottomMargin - h;
        float targetY = yNorm >= 0f
                ? (yNorm * ph) - (h / 2f)
                : defaultBottomY;

        if (!inPipMode && hudVisible && hudSeekBarTopPx > 0) {
            // Auto-lift 3px (or user configured gap) above floating actions bar / progress bar top
            int gapPx = dp(prefs != null ? prefs.getSubHudLiftGap() : 3);
            float clearedBottomY = hudSeekBarTopPx - gapPx - h;
            if (targetY > clearedBottomY) {
                targetY = clearedBottomY;
            }
        }

        float minY = dp(inPipMode ? 4f : 18f);
        float maxY = Math.max(minY, ph - h - dp(inPipMode ? 4f : 16f));
        targetY = Math.max(minY, Math.min(maxY, targetY));

        float transX = targetX - getLeft();
        float transY = targetY - getTop();
        animate().cancel();
        if (animate && getVisibility() == VISIBLE) {
            isPositionAnimating = true;
            animate().translationX(transX).translationY(transY).setDuration(140)
                    .withEndAction(() -> isPositionAnimating = false)
                    .start();
        } else {
            isPositionAnimating = false;
            setTranslationX(transX);
            setTranslationY(transY);
        }
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (changed && getWidth() > 0 && getHeight() > 0 && !isDragging && !isPinching) {
            applyPosition(isPositionAnimating);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0 && !isDragging && !isPinching) {
            applyPosition(isPositionAnimating);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (interactionLocked || getVisibility() != VISIBLE || inPipMode) return false;
        scaleDetector.onTouchEvent(event);
        if (isPinching || event.getPointerCount() >= 2) {
            touchHandler.removeCallbacks(longPressRun);
            return true;
        }

        int action = event.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                startTransX = getTranslationX();
                startTransY = getTranslationY();
                isDragging = false;
                touchHandler.removeCallbacks(longPressRun);
                touchHandler.postDelayed(longPressRun, 260L);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                touchHandler.removeCallbacks(longPressRun);
                isDragging = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!isDragging) {
                    if (Math.hypot(dx, dy) > touchSlop * 1.5f) {
                        touchHandler.removeCallbacks(longPressRun);
                    }
                    return true;
                }
                if (getParent() instanceof View) {
                    View p = (View) getParent();
                    float nx = startTransX + dx;
                    float ny = startTransY + dy;
                    float minTx = dp(12f) - getLeft();
                    float maxTx = Math.max(minTx, p.getWidth() - getWidth() - dp(12f) - getLeft());
                    float minTy = dp(16f) - getTop();
                    float maxTy = Math.max(minTy, p.getHeight() - getHeight() - dp(16f) - getTop());
                    setTranslationX(Math.max(minTx, Math.min(maxTx, nx)));
                    setTranslationY(Math.max(minTy, Math.min(maxTy, ny)));
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                touchHandler.removeCallbacks(longPressRun);
                if (isDragging) {
                    isDragging = false;
                    animate().scaleX(1f).scaleY(1f).setDuration(85).start();
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    saveNormalizedPosition();
                    return true;
                }
                if (action == MotionEvent.ACTION_UP && !isPinching) {
                    float dxUp = event.getRawX() - downRawX;
                    float dyUp = event.getRawY() - downRawY;
                    if (Math.hypot(dxUp, dyUp) <= touchSlop * 1.5f && listener != null) {
                        listener.onSubtitleTapped();
                    }
                }
                return true;
        }
        return super.onTouchEvent(event);
    }

    private void saveNormalizedPosition() {
        if (prefs == null || !(getParent() instanceof View)) return;
        View p = (View) getParent();
        int pw = p.getWidth();
        int ph = p.getHeight();
        if (pw <= 0 || ph <= 0) return;
        float centerX = getLeft() + getTranslationX() + (getWidth() / 2f);
        float centerY = getTop() + getTranslationY() + (getHeight() / 2f);
        float xNorm = Math.max(0.08f, Math.min(0.92f, centerX / pw));
        float yNorm = Math.max(0.06f, Math.min(0.94f, centerY / ph));
        prefs.setSubPosNorm(xNorm, yNorm);
        if (listener != null) listener.onSubtitlePositionChanged(xNorm, yNorm);
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
