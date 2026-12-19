package com.nexaplay.video;

import androidx.annotation.Nullable;
import java.util.Locale;

/**
 * Pure-Java 10-band equalizer definitions & libmpv audio filter builders.
 * Avoids Android AudioSession dependencies so EQ + Volume Boost
 * work consistently across OpenSL ES and AudioTrack on all Android devices.
 */
final class NexaAudioFxHelper {

    static final float[] EQ_FREQS_HZ = {
            31.25f, 62.5f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
    };

    static final String[] PRESET_NAMES = {
            "Flat", "Classical", "Club", "Dance", "Full Bass", "Full Bass and Treble",
            "Full Treble", "Headphones", "Large Hall", "Live", "Party", "Pop",
            "Reggae", "Rock", "Ska", "Soft", "Soft Rock", "Techno"
    };

    private static final float[] PRESET_PREAMPS = {
            12f, 12f, 6f, 5f, 5f, 4f, 3f, 4f, 5f, 7f, 6f, 6f, 8f, 5f, 6f, 5f, 7f, 5f
    };

    private static final float[][] PRESET_BANDS = {
            {0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f},               // Flat
            {0f, 0f, 0f, 0f, 0f, 0f, -7.2f, -7.2f, -7.2f, -9.6f},   // Classical
            {0f, 0f, 8f, 5.6f, 5.6f, 5.6f, 3.2f, 0f, 0f, 0f},       // Club
            {9.6f, 7.2f, 2.4f, 0f, 0f, -5.6f, -7.2f, -7.2f, 0f, 0f},// Dance
            {-8f, 9.6f, 9.6f, 5.6f, 1.6f, -4f, -8f, -10.4f, -11.2f, -11.2f}, // Full Bass
            {7.2f, 5.6f, 0f, -7.2f, -4.8f, 1.6f, 8f, 11.2f, 12f, 12f},       // Full Bass and Treble
            {-9.6f, -9.6f, -9.6f, -4f, 2.4f, 11.2f, 16f, 16f, 16f, 16.8f},   // Full Treble
            {4.8f, 11.2f, 5.6f, -3.2f, -2.4f, 1.6f, 4.8f, 9.6f, 12.8f, 14.4f}, // Headphones
            {10.4f, 10.4f, 5.6f, 5.6f, 0f, -4.8f, -4.8f, -4.8f, 0f, 0f},     // Large Hall
            {-4.8f, 0f, 4f, 5.6f, 5.6f, 5.6f, 4f, 2.4f, 2.4f, 2.4f},         // Live
            {7.2f, 7.2f, 0f, 0f, 0f, 0f, 0f, 0f, 7.2f, 7.2f},                // Party
            {-1.6f, 4.8f, 7.2f, 8f, 5.6f, 0f, -2.4f, -2.4f, -1.6f, -1.6f},   // Pop
            {0f, 0f, 0f, -5.6f, 0f, 6.4f, 6.4f, 0f, 0f, 0f},                 // Reggae
            {8f, 4.8f, -5.6f, -8f, -3.2f, 4f, 8.8f, 11.2f, 11.2f, 11.2f},    // Rock
            {-2.4f, -4.8f, -4f, 0f, 4f, 5.6f, 8.8f, 9.6f, 11.2f, 9.6f},      // Ska
            {4.8f, 1.6f, 0f, -2.4f, 0f, 4f, 8f, 9.6f, 11.2f, 12f},           // Soft
            {4f, 4f, 2.4f, 0f, -4f, -5.6f, -3.2f, 0f, 2.4f, 8.8f},           // Soft Rock
            {8f, 5.6f, 0f, -5.6f, -4.8f, 0f, 8f, 9.6f, 9.6f, 8.8f}           // Techno
    };

    static int safeEqBandCount() {
        return EQ_FREQS_HZ.length;
    }

    static float safeEqBandFrequency(int index) {
        if (index >= 0 && index < EQ_FREQS_HZ.length) return EQ_FREQS_HZ[index];
        return 1000f;
    }

    static int safeEqPresetCount() {
        return PRESET_NAMES.length;
    }

    static String safeEqPresetName(int presetIndex) {
        if (presetIndex >= 0 && presetIndex < PRESET_NAMES.length) {
            return PRESET_NAMES[presetIndex];
        }
        return "Preset " + (presetIndex + 1);
    }

    static float[] safeEqPresetBands(int presetIndex, int bandCount, @Nullable float[] preAmpOut) {
        int safeBands = Math.max(1, bandCount);
        float[] out = new float[safeBands];
        if (presetIndex >= 0 && presetIndex < PRESET_BANDS.length) {
            if (preAmpOut != null && preAmpOut.length > 0) preAmpOut[0] = PRESET_PREAMPS[presetIndex];
            float[] src = PRESET_BANDS[presetIndex];
            System.arraycopy(src, 0, out, 0, Math.min(safeBands, src.length));
        } else if (preAmpOut != null && preAmpOut.length > 0) {
            preAmpOut[0] = 12f;
        }
        return out;
    }

    /**
     * Builds an mpv "af" filter chain string combining optional mono downmix and 10-band EQ.
     * Returns empty string when flat + stereo so zero extra CPU is spent on low-end devices.
     */
    static String buildMpvAudioFilter(boolean mono, int presetIdx, float preAmpDb, @Nullable float[] bandAmps10) {
        StringBuilder af = new StringBuilder();
        if (mono) {
            // aformat uses libswresample matrices so 1ch mono, stereo, and 5.1/7.1 all downmix safely
            af.append("lavfi=[aformat=channel_layouts=mono]");
        }
        if (presetIdx != 0 && bandAmps10 != null && bandAmps10.length > 0) {
            StringBuilder eq = new StringBuilder();
            float preOffset = (preAmpDb - 12f) * 0.25f;
            float maxBoost = 0f;
            int n = Math.min(EQ_FREQS_HZ.length, bandAmps10.length);
            for (int i = 0; i < n; i++) {
                float gain = Math.max(-18f, Math.min(18f, bandAmps10[i] + preOffset));
                if (Math.abs(gain) < 0.05f) continue;
                if (gain > maxBoost) maxBoost = gain;
                if (eq.length() > 0) eq.append(',');
                eq.append(String.format(Locale.US, "equalizer=f=%.2f:t=o:w=1.0:g=%.2f", EQ_FREQS_HZ[i], gain));
            }
            if (eq.length() > 0) {
                if (af.length() > 0) af.append(',');
                if (maxBoost > 0.5f) {
                    af.append(String.format(Locale.US, "lavfi=[volume=%.2fdB,%s]", -maxBoost, eq));
                } else {
                    af.append("lavfi=[").append(eq).append(']');
                }
            }
        }
        return af.toString();
    }

    void release() {
        // Native audio filters live inside the mpv instance and are released with mpv.destroy().
    }
}
