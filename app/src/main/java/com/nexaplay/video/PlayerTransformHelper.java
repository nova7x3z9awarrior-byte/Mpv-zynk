package com.nexaplay.video;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import androidx.annotation.Nullable;

public final class PlayerTransformHelper {
    private PlayerTransformHelper() {}

    public static int[] computeTargetSize(
            int cw,
            int ch,
            int videoWidth,
            int videoHeight,
            float pixelRatio,
            int ratioMode) {
        if (cw <= 0 || ch <= 0) return new int[]{0, 0};
        float intrinsicRatio = (videoWidth > 0 && videoHeight > 0)
                ? ((videoWidth * pixelRatio) / (float) videoHeight)
                : (cw / (float) ch);

        int tw = cw;
        int th = ch;
        if (ratioMode == 7) {
            tw = cw;
            th = ch;
        } else if (ratioMode == 6) {
            if (cw / (float) ch < intrinsicRatio) {
                th = ch;
                tw = Math.round(ch * intrinsicRatio);
            } else {
                tw = cw;
                th = Math.round(cw / intrinsicRatio);
            }
        } else {
            float targetRatio = intrinsicRatio;
            switch (ratioMode) {
                case 1: targetRatio = 16f / 9f; break;
                case 2: targetRatio = 4f / 3f; break;
                case 3: targetRatio = 1f; break;
                case 4: targetRatio = 21f / 9f; break;
                case 5: targetRatio = 18f / 9f; break;
                default: break;
            }
            if (cw / (float) ch > targetRatio) {
                th = ch;
                tw = Math.round(ch * targetRatio);
            } else {
                tw = cw;
                th = Math.round(cw / targetRatio);
            }
        }
        return new int[]{tw, th};
    }

    public static void applyResize(
            @Nullable View target,
            @Nullable FrameLayout container,
            int videoWidth,
            int videoHeight,
            float pixelRatio,
            int ratioMode) {
        if (target == null || container == null) return;
        int cw = container.getWidth();
        int ch = container.getHeight();
        if (cw <= 0 || ch <= 0) return;

        int[] size = computeTargetSize(cw, ch, videoWidth, videoHeight, pixelRatio, ratioMode);
        int tw = size[0];
        int th = size[1];
        ViewGroup.LayoutParams rawLp = target.getLayoutParams();
        FrameLayout.LayoutParams lp = rawLp instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) rawLp
                : new FrameLayout.LayoutParams(tw, th, Gravity.CENTER);
        lp.gravity = Gravity.CENTER;
        if (lp.width != tw || lp.height != th) {
            lp.width = tw;
            lp.height = th;
            target.setLayoutParams(lp);
        }
    }

    public static void applyTransform(
            @Nullable View target,
            @Nullable FrameLayout container,
            int videoRotationDeg,
            boolean isMirrored,
            float zoomScale,
            boolean isVlcEngine,
            int ratioMode,
            boolean inPip) {
        if (target == null) return;
        if (target.getWidth() > 0 && target.getHeight() > 0) {
            target.setPivotX(target.getWidth() * 0.5f);
            target.setPivotY(target.getHeight() * 0.5f);
        }
        target.setRotation(videoRotationDeg);
        float fitFactor = 1.0f;
        int w = container != null && container.getWidth() > 0 ? container.getWidth() : target.getWidth();
        int h = container != null && container.getHeight() > 0 ? container.getHeight() : target.getHeight();
        if ((videoRotationDeg == 90 || videoRotationDeg == 270) && w > 0 && h > 0) {
            fitFactor = Math.min(w / (float) h, h / (float) w);
        }
        float effectiveZoom;
        if (inPip) {
            effectiveZoom = 1.0f;
        } else if (isVlcEngine && ratioMode == 6 && Math.abs(zoomScale - 1.0f) <= 0.02f) {
            effectiveZoom = 1.35f;
        } else {
            effectiveZoom = zoomScale;
        }
        target.setScaleX((isMirrored && !inPip ? -1f : 1f) * fitFactor * effectiveZoom);
        target.setScaleY(fitFactor * effectiveZoom);
    }
}
