package com.nexaplay.video;

import android.app.ActivityManager;
import android.content.Context;
import android.os.Build;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import is.xyz.mpv.MPVNode;
import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Centralizes Neo-X-aligned mpv-android-lib (0.2.2) configuration with RAM-aware demuxer
 * cache limits and MPV_EVENT_END_FILE node parsing.
 */
public final class MpvPlaybackConfig {

    public static final long NEO_X_DEMUXER_MAX_BYTES = 41943040L;       // 40 MiB
    public static final long NEO_X_DEMUXER_MAX_BACK_BYTES = 25165824L;  // 24 MiB
    public static final int NEO_X_DEMUXER_READAHEAD_SECS = 25;

    public static final long MID_RAM_DEMUXER_MAX_BYTES = 25165824L;     // 24 MiB
    public static final long MID_RAM_DEMUXER_MAX_BACK_BYTES = 16777216L;// 16 MiB
    public static final int MID_RAM_DEMUXER_READAHEAD_SECS = 18;

    public static final long LOW_RAM_DEMUXER_MAX_BYTES = 16777216L;     // 16 MiB
    public static final long LOW_RAM_DEMUXER_MAX_BACK_BYTES = 8388608L; // 8 MiB
    public static final int LOW_RAM_DEMUXER_READAHEAD_SECS = 12;

    private static final long TWO_GIB_BYTES = 2L * 1024L * 1024L * 1024L;
    private static final long THREE_GIB_BYTES = 3L * 1024L * 1024L * 1024L;

    public static final class CacheProfile {
        public final long demuxerMaxBytes;
        public final long demuxerMaxBackBytes;
        public final int demuxerReadaheadSecs;
        @NonNull public final String tierLabel;

        public CacheProfile(long demuxerMaxBytes, long demuxerMaxBackBytes,
                            int demuxerReadaheadSecs, @NonNull String tierLabel) {
            this.demuxerMaxBytes = demuxerMaxBytes;
            this.demuxerMaxBackBytes = demuxerMaxBackBytes;
            this.demuxerReadaheadSecs = demuxerReadaheadSecs;
            this.tierLabel = tierLabel;
        }
    }

    public static final class EndFileInfo {
        public final boolean isEof;
        public final boolean isError;
        public final int errorCode;
        @NonNull public final String reason;
        @Nullable public final String errorMessage;

        public EndFileInfo(boolean isEof, boolean isError, int errorCode,
                           @NonNull String reason, @Nullable String errorMessage) {
            this.isEof = isEof;
            this.isError = isError;
            this.errorCode = errorCode;
            this.reason = reason;
            this.errorMessage = errorMessage;
        }
    }

    private MpvPlaybackConfig() {}

    @NonNull
    public static EndFileInfo parseEndFileEvent(@Nullable MPVNode data) {
        if (data == null) {
            return new EndFileInfo(false, false, 0, "unknown", null);
        }
        String reason = "unknown";
        boolean isEof = false;
        boolean isError = false;
        int errorCode = 0;
        String errorMessage = null;

        try {
            MPVNode reasonNode = data.get("reason");
            if (reasonNode != null) {
                String rStr = reasonNode.asString();
                Long rInt = reasonNode.asInt();
                if (rStr != null && !rStr.isEmpty()) {
                    reason = rStr;
                    isEof = "eof".equalsIgnoreCase(rStr);
                    isError = "error".equalsIgnoreCase(rStr);
                } else if (rInt != null) {
                    reason = String.valueOf(rInt);
                    isEof = (rInt == 0L);
                    isError = (rInt == 4L);
                }
            }
            MPVNode fileErr = data.get("file_error");
            MPVNode errNode = fileErr != null ? fileErr : data.get("error");
            if (errNode != null) {
                String eStr = errNode.asString();
                Long eInt = errNode.asInt();
                if (eStr != null && !eStr.isEmpty()) {
                    errorMessage = eStr;
                    errorCode = -1;
                } else if (eInt != null) {
                    errorCode = eInt.intValue();
                }
            }
        } catch (Throwable ignored) {}

        return new EndFileInfo(isEof, isError, errorCode, reason, errorMessage);
    }

    @NonNull
    public static CacheProfile resolveCacheProfile(@Nullable Context context) {
        if (context == null) {
            return resolveCacheProfile(false, 0L, 0);
        }
        try {
            ActivityManager am = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                boolean lowRam = am.isLowRamDevice();
                int memClassMb = am.getMemoryClass();
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                long totalMem = Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN ? mi.totalMem : 0L;
                return resolveCacheProfile(lowRam, totalMem, memClassMb);
            }
        } catch (Throwable ignored) {}
        return resolveCacheProfile(false, 0L, 0);
    }

    @NonNull
    public static CacheProfile resolveCacheProfile(boolean isLowRamDevice, long totalMemoryBytes, int memoryClassMb) {
        if (isLowRamDevice
                || (totalMemoryBytes > 0L && totalMemoryBytes <= TWO_GIB_BYTES)
                || (memoryClassMb > 0 && memoryClassMb <= 128)) {
            return new CacheProfile(
                    LOW_RAM_DEMUXER_MAX_BYTES,
                    LOW_RAM_DEMUXER_MAX_BACK_BYTES,
                    LOW_RAM_DEMUXER_READAHEAD_SECS,
                    "low_ram");
        }
        if ((totalMemoryBytes > 0L && totalMemoryBytes <= THREE_GIB_BYTES)
                || (memoryClassMb > 0 && memoryClassMb <= 192)) {
            return new CacheProfile(
                    MID_RAM_DEMUXER_MAX_BYTES,
                    MID_RAM_DEMUXER_MAX_BACK_BYTES,
                    MID_RAM_DEMUXER_READAHEAD_SECS,
                    "mid_ram");
        }
        return new CacheProfile(
                NEO_X_DEMUXER_MAX_BYTES,
                NEO_X_DEMUXER_MAX_BACK_BYTES,
                NEO_X_DEMUXER_READAHEAD_SECS,
                "standard");
    }

    @NonNull
    public static String ensureMpvConfigDir(@Nullable Context context) {
        if (context == null) return "";
        try {
            File dir = new File(context.getFilesDir(), "mpv-config");
            if (!dir.exists()) dir.mkdirs();
            if (dir.isDirectory()) return dir.getAbsolutePath();
        } catch (Throwable ignored) {}
        return "";
    }

    @NonNull
    public static String ensureShaderCacheDir(@Nullable Context context) {
        if (context == null) return "";
        try {
            File dir = new File(context.getCacheDir(), "mpv-shaders");
            if (!dir.exists()) dir.mkdirs();
            if (dir.isDirectory()) return dir.getAbsolutePath();
        } catch (Throwable ignored) {}
        return "";
    }

    public static final String AUDIO_BUFFER_LOW_LATENCY = "0.05"; // 50 ms
    public static final String AUDIO_BUFFER_ULTRA_LOW = "0.03";   // 30 ms
    public static final String AUDIO_BUFFER_BALANCED = "0.15";    // 150 ms

    @NonNull
    public static Map<String, String> buildOptions(@NonNull Context context, @NonNull PrefsManager prefs) {
        return buildOptions(
                prefs.getDecoderMode(),
                prefs.getAudioOutputMode(),
                prefs.getAudioBufferMode(),
                prefs.isHdrToneMappingEnabled(),
                prefs.isPitchPreserveSpeed(),
                prefs.isSwAudioDecoder(),
                prefs.isSubAutoLoad(),
                prefs.getSubEncoding(),
                resolveCacheProfile(context),
                ensureShaderCacheDir(context));
    }

    @NonNull
    public static String mpvAudioOutputValue(int audioOutMode) {
        switch (audioOutMode) {
            case 1: return "opensles,audiotrack";
            case 2: return "audiotrack";
            case 0:
            default: return "audiotrack,opensles";
        }
    }

    @NonNull
    public static String mpvAudioBufferValue(int audioBufferMode) {
        switch (audioBufferMode) {
            case 1: return AUDIO_BUFFER_ULTRA_LOW;
            case 2: return AUDIO_BUFFER_BALANCED;
            case 0:
            default: return AUDIO_BUFFER_LOW_LATENCY;
        }
    }

    @NonNull
    public static Map<String, String> buildHdrToneMappingOptions(boolean hdrToneMapping) {
        LinkedHashMap<String, String> opts = new LinkedHashMap<>();
        if (hdrToneMapping) {
            // Disable gpu-dumb-mode so OpenGL ES shader pipeline handles 10-bit & HDR tone-mapping
            opts.put("gpu-dumb-mode", "no");
            opts.put("tone-mapping", "bt.2390");
            // Keep compute peak off for stable, flicker-free mobile OpenGL ES performance
            opts.put("hdr-compute-peak", "no");
            opts.put("target-colorspace-hint", "yes");
            opts.put("gamut-mapping-mode", "perceptual");
            opts.put("dither-depth", "auto");
            opts.put("fbo-format", "auto");
        } else {
            opts.put("gpu-dumb-mode", "yes");
        }
        return opts;
    }

    @NonNull
    public static Map<String, String> buildOptions(
            int decoderMode,
            int audioOutputMode,
            boolean pitchPreserve,
            boolean swAudioDecoder,
            boolean subAutoLoad,
            @Nullable String subCodepage,
            @NonNull CacheProfile cacheProfile,
            @Nullable String shaderCacheDirPath) {
        return buildOptions(
                decoderMode,
                audioOutputMode,
                0,
                true,
                pitchPreserve,
                swAudioDecoder,
                subAutoLoad,
                subCodepage,
                cacheProfile,
                shaderCacheDirPath);
    }

    @NonNull
    public static Map<String, String> buildOptions(
            int decoderMode,
            int audioOutputMode,
            int audioBufferMode,
            boolean hdrToneMapping,
            boolean pitchPreserve,
            boolean swAudioDecoder,
            boolean subAutoLoad,
            @Nullable String subCodepage,
            @NonNull CacheProfile cacheProfile,
            @Nullable String shaderCacheDirPath) {
        LinkedHashMap<String, String> opts = new LinkedHashMap<>();

        // Libmpv embedding hygiene
        opts.put("config", "no");
        opts.put("idle", "yes");
        opts.put("osc", "no");
        opts.put("osd-level", "0");
        opts.put("input-default-bindings", "no");
        opts.put("input-vo-keyboard", "no");
        opts.put("force-window", "no");

        // Apply profile=fast before explicit GPU/HDR options so explicit settings always win
        opts.put("profile", "fast");
        opts.put("vo", "gpu");
        opts.put("gpu-context", "android");
        opts.put("opengl-es", "yes");
        opts.putAll(buildHdrToneMappingOptions(hdrToneMapping));
        opts.put("interpolation", "no");
        opts.put("scale", "bilinear");
        opts.put("cscale", "bilinear");
        opts.put("dscale", "bilinear");
        opts.put("framedrop", "vo");
        opts.put("video-sync", "audio");
        opts.put("autosync", "30");
        opts.put("correct-pts", "yes");
        if (shaderCacheDirPath != null && !shaderCacheDirPath.isEmpty()) {
            opts.put("gpu-shader-cache-dir", shaderCacheDirPath);
        }

        // Decoder & multi-threaded software fallback pipeline (HW / HW+ / FFmpeg SW)
        opts.put("hwdec", MediaProbeHelper.mpvHwdecValue(decoderMode));
        opts.put("hwdec-codecs", "all");
        opts.put("hwdec-software-fallback", "yes");
        opts.put("vd-lavc-threads", "0");
        opts.put("vd-lavc-fast", "yes");
        opts.put("vd-lavc-framedrop", "nonref");
        opts.put("vd-lavc-skiploopfilter", "nonref");

        // Fast seeking
        opts.put("hr-seek", "no");
        opts.put("hr-seek-framedrop", "yes");

        // Low-latency AudioTrack / OpenSL ES output
        opts.put("ao", mpvAudioOutputValue(audioOutputMode));
        opts.put("audio-channels", "auto-safe");
        opts.put("audio-stream-silence", "no");
        opts.put("audio-wait-open", "0");
        opts.put("audio-buffer", mpvAudioBufferValue(audioBufferMode));
        opts.put("audio-pitch-correction", pitchPreserve ? "yes" : "no");
        opts.put("volume-max", "200");
        if (swAudioDecoder) {
            opts.put("ad-lavc-threads", "0");
        }

        // Buffering & demuxer cache (RAM-capped on low-memory devices)
        opts.put("cache", "yes");
        opts.put("demuxer-seekable-cache", "yes");
        opts.put("demuxer-readahead-secs", String.valueOf(cacheProfile.demuxerReadaheadSecs));
        opts.put("demuxer-max-bytes", String.valueOf(cacheProfile.demuxerMaxBytes));
        opts.put("demuxer-max-back-bytes", String.valueOf(cacheProfile.demuxerMaxBackBytes));

        // Lifecycle & subtitle defaults (.srt / .ass / .vtt via libass)
        opts.put("keep-open", "yes");
        opts.put("save-position-on-quit", "no");
        opts.put("sub-auto", subAutoLoad ? "fuzzy" : "no");
        opts.put("blend-subtitles", "no");
        // mpv-android-lib 0.2.2 bundles mpv 0.39+ where sub-border-size was renamed to sub-outline-size
        opts.put("sub-outline-size", "3");
        opts.put("sub-shadow-offset", "1");
        opts.put("sub-visibility", "no");
        opts.put("secondary-sid", "no");
        opts.put("sub-ass", "yes");
        opts.put("sub-codepage", (subCodepage != null && !subCodepage.isEmpty()) ? subCodepage : "UTF-8");

        return opts;
    }
}
