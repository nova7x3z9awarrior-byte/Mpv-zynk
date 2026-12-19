package com.nexaplay.video;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.res.ResourcesCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

final class NexaTheme {
    private static Typeface interBase;
    private static Typeface interRegular;
    private static Typeface interMedium;
    private static Typeface interSemiBold;
    private static Typeface interBold;

    private NexaTheme() {}

    static int bgPlain(boolean dark) { return dark ? 0xFF0F0F0F : 0xFFF8F8F8; }
    static int surfaceElevated(boolean dark) { return dark ? 0xFF1A1A1A : 0xFFFFFFFF; }
    static int surfaceHover(boolean dark) { return dark ? 0xFF222222 : 0xFFEFEFED; }
    static int pillBg(boolean dark) { return dark ? 0xFF1E1E1E : 0xFFEFEFED; }
    static int pillActiveBg(boolean dark) { return dark ? 0xFFF8F8F8 : 0xFF0F0F0F; }
    static int pillActiveInk(boolean dark) { return dark ? 0xFF0F0F0F : 0xFFFFFFFF; }
    static int inkPrimary(boolean dark) { return dark ? 0xFFF8F8F8 : 0xFF0F0F0F; }
    static int inkSecondary(boolean dark) { return dark ? 0xFF9E9EA4 : 0xFF6E6E73; }
    static int textPrimary(boolean dark) { return inkPrimary(dark); }
    static int textSecondary(boolean dark) { return inkSecondary(dark); }
    static int accent(int idx) {
        int i = (idx >= 0 && idx < PrefsManager.ACCENT_COLORS.length) ? idx : 0;
        return PrefsManager.ACCENT_COLORS[i];
    }
    static int accentSoft(int idx) {
        int i = (idx >= 0 && idx < PrefsManager.ACCENT_SOFT_COLORS.length) ? idx : 0;
        return PrefsManager.ACCENT_SOFT_COLORS[i];
    }
    static int inkMuted(boolean dark) { return dark ? 0xFF5A5A60 : 0xFFC4C4C0; }
    static int lineSubtle(boolean dark) { return dark ? 0xFF242424 : 0xFFEAEAE6; }
    static int borderPopover(boolean dark) { return dark ? 0xFF2C2C2E : 0xFFE5E5E0; }
    static int folderBack(boolean dark) { return dark ? 0xFF2A2A2D : 0xFF141414; }
    static int folderFront(boolean dark) { return dark ? 0xFF18181A : 0xFFEFEFED; }
    static int folderStroke(boolean dark) { return dark ? 0xFF38383C : 0xFF141414; }
    static int folderDot(boolean dark) { return dark ? 0xFFF8F8F8 : 0xFF141414; }
    static int folderStripMuted(boolean dark) { return dark ? 0xFF3A3A3E : 0xFF3A3A3C; }
    static int thumbBg(boolean dark) { return dark ? 0xFF1E1E20 : 0xFF141414; }
    static int toggleOff(boolean dark) { return dark ? 0xFF3A3A3E : 0xFFD1D1CE; }
    static int toastBg(boolean dark) { return dark ? 0xFFF8F8F8 : 0xFF0F0F0F; }
    static int toastInk(boolean dark) { return dark ? 0xFF0F0F0F : 0xFFFFFFFF; }

    static Typeface inter(Context ctx, int weight) {
        if (interBase == null && ctx != null) {
            try {
                interBase = ResourcesCompat.getFont(ctx, R.font.inter);
            } catch (Exception ignored) {}
            if (interBase == null) {
                interBase = Typeface.DEFAULT;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                interRegular = Typeface.create(interBase, 400, false);
                interMedium = Typeface.create(interBase, 500, false);
                interSemiBold = Typeface.create(interBase, 600, false);
                interBold = Typeface.create(interBase, 700, false);
            } else {
                interRegular = interBase;
                interMedium = interBase;
                interSemiBold = Typeface.create(interBase, Typeface.BOLD);
                interBold = Typeface.create(interBase, Typeface.BOLD);
            }
        }
        if (interBase == null) return weight >= 600 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
        if (weight >= 700) return interBold;
        if (weight >= 600) return interSemiBold;
        if (weight >= 500) return interMedium;
        return interRegular;
    }

    static GradientDrawable roundedShape(int fillColor, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static GradientDrawable roundedStrokeShape(int fillColor, int strokeColor, int strokePx, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setStroke(strokePx, strokeColor);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static GradientDrawable topSheetShape(int fillColor, float topRadiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadii(new float[]{
                topRadiusPx, topRadiusPx,
                topRadiusPx, topRadiusPx,
                0f, 0f,
                0f, 0f
        });
        return d;
    }

    static GradientDrawable ovalShape(int fillColor) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        return d;
    }

    static GradientDrawable ovalStrokeShape(int fillColor, int strokeColor, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fillColor);
        d.setStroke(strokePx, strokeColor);
        return d;
    }

    static GradientDrawable ovalStrokeShape(int fillColor, int strokeColor, int strokePx, int sizePx) {
        GradientDrawable d = ovalStrokeShape(fillColor, strokeColor, strokePx);
        d.setSize(sizePx, sizePx);
        return d;
    }

    @SuppressWarnings("deprecation")
    static void applySystemBars(Activity act, boolean dark, int statusBarColor, int navBarColor) {
        if (act == null) return;
        Window w = act.getWindow();
        if (w == null) return;
        if (Build.VERSION.SDK_INT < 35) {
            w.setStatusBarColor(statusBarColor);
            w.setNavigationBarColor(navBarColor);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            w.setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(w, w.getDecorView());
        if (controller != null) {
            controller.setAppearanceLightStatusBars(!dark);
            controller.setAppearanceLightNavigationBars(!dark);
        }
    }

    static FrameLayout buildPillSwitch(Context ctx, boolean checked, boolean dark, int accent) {
        int trackW = UiHelper.dp(ctx, 44);
        int trackH = UiHelper.dp(ctx, 24);
        int knobSz = UiHelper.dp(ctx, 20);
        int pad = UiHelper.dp(ctx, 2);

        FrameLayout track = new FrameLayout(ctx);
        track.setLayoutParams(new ViewGroup.LayoutParams(trackW, trackH));
        track.setPadding(pad, pad, pad, pad);
        track.setBackground(roundedShape(checked ? accent : toggleOff(dark), trackH / 2f));

        View knob = new View(ctx);
        knob.setBackground(ovalShape(Color.WHITE));
        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(knobSz, knobSz);
        klp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        knob.setTranslationX(checked ? UiHelper.dp(ctx, 20) : 0f);
        track.addView(knob, klp);
        track.setTag(knob);
        return track;
    }

    static void updatePillSwitch(FrameLayout track, boolean checked, boolean dark, int accent, boolean animate) {
        if (track == null) return;
        int trackH = UiHelper.dp(track.getContext(), 24);
        track.setBackground(roundedShape(checked ? accent : toggleOff(dark), trackH / 2f));
        Object tag = track.getTag();
        if (tag instanceof View) {
            View knob = (View) tag;
            float targetX = checked ? UiHelper.dp(track.getContext(), 20) : 0f;
            if (animate) {
                knob.animate().translationX(targetX).setDuration(180L).start();
            } else {
                knob.animate().cancel();
                knob.setTranslationX(targetX);
            }
        }
    }

    static void applyFontRecursive(View view, Context ctx, int defaultWeight) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            Typeface cur = tv.getTypeface();
            int weight = (cur != null && cur.isBold()) ? 700 : defaultWeight;
            tv.setTypeface(inter(ctx, weight));
        } else if (view instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) view;
            for (int i = 0; i < vg.getChildCount(); i++) {
                applyFontRecursive(vg.getChildAt(i), ctx, defaultWeight);
            }
        }
    }

    /**
     * Renders the bespoke 46x40 HTML folder vector cleanly with dynamic Dark/Light & Accent colors.
     */
    static final class FolderIconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path backPath = new Path();
        private final Path playPath = new Path();
        private final RectF stripRect = new RectF();
        private final RectF frontRect = new RectF();
        private final boolean dark;
        private final boolean highlighted;
        private final int accentColor;

        FolderIconDrawable(boolean dark, boolean highlighted, int accentColor) {
            this.dark = dark;
            this.highlighted = highlighted;
            this.accentColor = accentColor;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float sx = b.width() / 46f;
            float sy = b.height() / 40f;
            canvas.save();
            canvas.translate(b.left, b.top);
            canvas.scale(sx, sy);

            // Back tab folder body: (2,3) -> (44,37)
            backPath.reset();
            backPath.moveTo(2f, 8.5f);
            backPath.quadTo(2f, 3f, 7.5f, 3f);
            backPath.lineTo(16.8f, 3f);
            backPath.cubicTo(18.15f, 3f, 19.44f, 3.55f, 20.38f, 4.52f);
            backPath.lineTo(22.4f, 6.6f);
            backPath.lineTo(38.5f, 6.6f);
            backPath.quadTo(44f, 6.6f, 44f, 12.1f);
            backPath.lineTo(44f, 31.5f);
            backPath.quadTo(44f, 37f, 38.5f, 37f);
            backPath.lineTo(7.5f, 37f);
            backPath.quadTo(2f, 37f, 2f, 31.5f);
            backPath.close();

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(folderBack(dark));
            canvas.drawPath(backPath, paint);

            // Inner accent/muted strip
            stripRect.set(6f, 9.5f, 40f, 14.5f);
            paint.setColor(highlighted ? accentColor : folderStripMuted(dark));
            canvas.drawRoundRect(stripRect, 2.5f, 2.5f, paint);

            // Front card
            frontRect.set(2f, 12.5f, 44f, 37f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(folderFront(dark));
            canvas.drawRoundRect(frontRect, 6.5f, 6.5f, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f);
            paint.setColor(folderStroke(dark));
            canvas.drawRoundRect(frontRect, 6.5f, 6.5f, paint);

            // 4 dots on right
            paint.setStyle(Paint.Style.FILL);
            int dotMain = folderDot(dark);
            int dotAlt = highlighted ? accentColor : dotMain;
            paint.setColor(dotMain);
            canvas.drawCircle(31.5f, 22.5f, 1.4f, paint);
            canvas.drawCircle(36.5f, 27.5f, 1.4f, paint);
            paint.setColor(dotAlt);
            canvas.drawCircle(36.5f, 22.5f, 1.4f, paint);
            canvas.drawCircle(31.5f, 27.5f, 1.4f, paint);

            // Tiny play triangle on left
            playPath.reset();
            playPath.moveTo(10.5f, 21.8f);
            playPath.lineTo(16.5f, 25.2f);
            playPath.lineTo(10.5f, 28.6f);
            playPath.close();
            paint.setColor(dotMain);
            canvas.drawPath(playPath, paint);

            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) { paint.setColorFilter(colorFilter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 46; }
        @Override public int getIntrinsicHeight() { return 40; }
    }

    /**
     * Scaled Zynk Player folder graphic with a centered lock emblem and subtle accents
     * for the All Files Access popup and empty permission screen.
     */
    static final class FolderPermissionIconDrawable extends Drawable {
        private final FolderIconDrawable baseFolder;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF lockBody = new RectF();
        private final RectF shackleRect = new RectF();
        private final Rect folderBounds = new Rect();
        private final Path sparklePath = new Path();
        private final boolean dark;
        private final int accentColor;

        FolderPermissionIconDrawable(boolean dark, int accentColor) {
            this.dark = dark;
            this.accentColor = accentColor;
            this.baseFolder = new FolderIconDrawable(dark, true, accentColor);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float sx = b.width() / 120f;
            float sy = b.height() / 100f;
            float s = Math.min(sx, sy);
            float ox = b.left + (b.width() - 120f * s) / 2f;
            float oy = b.top + (b.height() - 100f * s) / 2f;

            canvas.save();
            canvas.translate(ox, oy);
            canvas.scale(s, s);

            // Subtle decorative accents around Zynk folder
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(dark ? 0x33FFFFFF : 0x260F172A);
            canvas.drawLine(14f, 12f, 20f, 26f, paint);
            canvas.drawLine(98f, 14f, 92f, 26f, paint);
            canvas.drawLine(104f, 18f, 99f, 28f, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            paint.setColor(accentColor);
            canvas.drawCircle(60f, 10f, 2.8f, paint);

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accentColor);
            canvas.drawCircle(18f, 70f, 4.2f, paint);

            // Tiny sparkle star at top-right
            sparklePath.reset();
            sparklePath.moveTo(101f, 34f);
            sparklePath.lineTo(102.6f, 38.4f);
            sparklePath.lineTo(107f, 40f);
            sparklePath.lineTo(102.6f, 41.6f);
            sparklePath.lineTo(101f, 46f);
            sparklePath.lineTo(99.4f, 41.6f);
            sparklePath.lineTo(95f, 40f);
            sparklePath.lineTo(99.4f, 38.4f);
            sparklePath.close();
            paint.setColor(accentColor);
            canvas.drawPath(sparklePath, paint);

            // Zynk Player's own folder icon centered
            folderBounds.set(22, 22, 98, 88);
            baseFolder.setBounds(folderBounds);
            baseFolder.draw(canvas);

            // Lock badge centered on the folder front card
            float cx = 60f;
            float cy = 62f;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(dark ? 0xCC12141A : 0xEBFFFFFF);
            canvas.drawCircle(cx, cy, 13.5f, paint);

            // Lock shackle
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.4f);
            paint.setColor(accentColor);
            shackleRect.set(cx - 4.4f, cy - 9.2f, cx + 4.4f, cy + 0.4f);
            canvas.drawArc(shackleRect, 180f, 180f, false, paint);

            // Lock body
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(accentColor);
            lockBody.set(cx - 6.8f, cy - 2.6f, cx + 6.8f, cy + 7.6f);
            canvas.drawRoundRect(lockBody, 2.4f, 2.4f, paint);

            // Keyhole
            paint.setColor(dark ? 0xFF12141A : 0xFFFFFFFF);
            canvas.drawCircle(cx, cy + 1.8f, 1.5f, paint);
            canvas.drawRect(cx - 0.8f, cy + 2.2f, cx + 0.8f, cy + 5.1f, paint);

            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); baseFolder.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            baseFolder.setColorFilter(colorFilter);
        }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        @Override public int getIntrinsicWidth() { return 120; }
        @Override public int getIntrinsicHeight() { return 100; }
    }
}
