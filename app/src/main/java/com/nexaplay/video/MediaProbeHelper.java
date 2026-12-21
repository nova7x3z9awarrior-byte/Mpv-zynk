package com.nexaplay.video;

import android.content.Context;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import androidx.annotation.Nullable;
import java.io.File;
import java.util.ArrayList;
import java.util.Locale;

public final class MediaProbeHelper {
    public static final int DECODER_AUTO = 0;
    public static final int DECODER_HW = 1;
    public static final int DECODER_HW_PLUS = 2;
    public static final int DECODER_SW = 3;

    // Single libmpv engine decoder slots
    public static final int SLOT_MPV_HW = 0;
    public static final int SLOT_MPV_HW_PLUS = 1;
    public static final int SLOT_MPV_SW = 2;

    public static String mpvHwdecValue(int decoderMode) {
        switch (decoderMode) {
            case DECODER_HW: return "mediacodec";
            case DECODER_HW_PLUS: return "mediacodec-copy";
            case DECODER_SW: return "no";
            case DECODER_AUTO:
            default: return "mediacodec,mediacodec-copy,no";
        }
    }

    public static int decoderModeFromHwdecCurrent(@Nullable String hwdecCurrent, int requestedMode) {
        if (hwdecCurrent == null || hwdecCurrent.trim().isEmpty()) {
            return requestedMode;
        }
        String h = hwdecCurrent.trim().toLowerCase(Locale.US);
        if ("no".equals(h) || "none".equals(h)) {
            return DECODER_SW;
        }
        if (h.contains("copy")) {
            return DECODER_HW_PLUS;
        }
        if (h.contains("mediacodec") || h.contains("hw") || h.contains("vaapi") || h.contains("vulkan")) {
            return DECODER_HW;
        }
        return requestedMode;
    }

    public static int slotForDecoder(int decoderMode) {
        if (decoderMode == DECODER_HW_PLUS) return SLOT_MPV_HW_PLUS;
        if (decoderMode == DECODER_SW) return SLOT_MPV_SW;
        return SLOT_MPV_HW;
    }

    public static int decoderForSlot(int slot) {
        switch (slot) {
            case SLOT_MPV_HW_PLUS: return DECODER_HW_PLUS;
            case SLOT_MPV_SW: return DECODER_SW;
            case SLOT_MPV_HW:
            default: return DECODER_HW;
        }
    }

    public static int nextFallbackSlot(int currentSlot, int triedMask) {
        int maskWithCurrent = triedMask | (1 << currentSlot);
        int[] order;
        switch (currentSlot) {
            case SLOT_MPV_HW:
                order = new int[]{SLOT_MPV_HW_PLUS, SLOT_MPV_SW};
                break;
            case SLOT_MPV_HW_PLUS:
                order = new int[]{SLOT_MPV_SW, SLOT_MPV_HW};
                break;
            case SLOT_MPV_SW:
            default:
                return -1;
        }
        for (int candidate : order) {
            if ((maskWithCurrent & (1 << candidate)) == 0) {
                return candidate;
            }
        }
        return -1;
    }

    public static String slotLabel(int slot) {
        switch (slot) {
            case SLOT_MPV_HW: return "libmpv HW (MediaCodec)";
            case SLOT_MPV_HW_PLUS: return "libmpv HW+ (Copy)";
            case SLOT_MPV_SW: return "libmpv SW (FFmpeg)";
            default: return "libmpv Auto";
        }
    }

    public static final class ProbeInfo {
        public int width;
        public int height;
        public int rotation;
        public long durationMs;
        public String videoMime = "";
        public String audioMime = "";
        public String videoCodec = "";
        public String audioCodec = "";
        public int videoProfile = 0;
        public float frameRate = 0f;
        public int bitrate = 0;
        public int audioChannels = 0;
        public int audioSampleRate = 0;
        public boolean hasVideo = false;
        public boolean hasAudio = false;

        public boolean isAudioOnly() {
            return !hasVideo && hasAudio;
        }

        public boolean isHevcOrModernCodec() {
            String m = videoMime.toLowerCase(Locale.US);
            String c = videoCodec.toLowerCase(Locale.US);
            return m.contains("hevc") || c.contains("hevc") || c.contains("265")
                    || m.contains("av01") || c.contains("av1")
                    || m.contains("vp9") || c.contains("vp9");
        }

        public boolean is10BitHevc() {
            if (!videoMime.toLowerCase(Locale.US).contains("hevc")) return false;
            return videoProfile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10
                    || videoProfile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                    || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    && videoProfile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus);
        }
    }

    private MediaProbeHelper() {}

    public static ProbeInfo probeMediaDataSource(android.media.MediaDataSource dataSource) {
        ProbeInfo info = new ProbeInfo();
        if (dataSource == null) return info;
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(dataSource);
            extractTracksFromExtractor(extractor, info);
        } catch (Exception ignored) {
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
        }
        if ((info.hasVideo && (info.width <= 0 || info.height <= 0)) || info.durationMs <= 0 || (!info.hasVideo && !info.hasAudio)) {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(dataSource);
                fillFromMetadataRetriever(mmr, info);
            } catch (Exception ignored) {
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
        }
        normalizeRotationDimensions(info);
        return info;
    }

    public static ProbeInfo probeMedia(Context ctx, String path) {
        ProbeInfo info = new ProbeInfo();
        if (path == null || path.isEmpty()) return info;

        MediaExtractor extractor = new MediaExtractor();
        try {
            if (path.startsWith("content://")) {
                extractor.setDataSource(ctx, Uri.parse(path), null);
            } else {
                extractor.setDataSource(path);
            }
            extractTracksFromExtractor(extractor, info);
        } catch (Exception ignored) {
        } finally {
            try { extractor.release(); } catch (Exception ignored) {}
        }

        if ((info.hasVideo && (info.width <= 0 || info.height <= 0)) || info.durationMs <= 0 || (!info.hasVideo && !info.hasAudio)) {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                if (path.startsWith("content://")) {
                    mmr.setDataSource(ctx, Uri.parse(path));
                } else {
                    mmr.setDataSource(path);
                }
                fillFromMetadataRetriever(mmr, info);
            } catch (Exception ignored) {
            } finally {
                try { mmr.release(); } catch (Exception ignored) {}
            }
        }

        normalizeRotationDimensions(info);
        return info;
    }

    private static void extractTracksFromExtractor(MediaExtractor extractor, ProbeInfo info) {
        int count = extractor.getTrackCount();
        for (int i = 0; i < count; i++) {
            MediaFormat fmt = extractor.getTrackFormat(i);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime == null) continue;
            if (mime.startsWith("video/") && !info.hasVideo) {
                info.hasVideo = true;
                info.videoMime = mime;
                info.videoCodec = friendlyCodec(mime);
                if (fmt.containsKey(MediaFormat.KEY_WIDTH)) info.width = fmt.getInteger(MediaFormat.KEY_WIDTH);
                if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) info.height = fmt.getInteger(MediaFormat.KEY_HEIGHT);
                if (fmt.containsKey("rotation-degrees")) info.rotation = fmt.getInteger("rotation-degrees");
                if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                    try { info.frameRate = fmt.getFloat(MediaFormat.KEY_FRAME_RATE); }
                    catch (Exception e) { info.frameRate = fmt.getInteger(MediaFormat.KEY_FRAME_RATE); }
                }
                if (fmt.containsKey(MediaFormat.KEY_PROFILE)) {
                    info.videoProfile = fmt.getInteger(MediaFormat.KEY_PROFILE);
                }
                if (fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                    info.bitrate = Math.max(info.bitrate, fmt.getInteger(MediaFormat.KEY_BIT_RATE));
                }
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    info.durationMs = Math.max(info.durationMs, fmt.getLong(MediaFormat.KEY_DURATION) / 1000L);
                }
            } else if (mime.startsWith("audio/") && !info.hasAudio) {
                info.hasAudio = true;
                info.audioMime = mime;
                info.audioCodec = friendlyCodec(mime);
                if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) info.audioChannels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) info.audioSampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                if (fmt.containsKey(MediaFormat.KEY_BIT_RATE) && info.bitrate <= 0) {
                    info.bitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE);
                }
                if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                    info.durationMs = Math.max(info.durationMs, fmt.getLong(MediaFormat.KEY_DURATION) / 1000L);
                }
            }
        }
    }

    private static void fillFromMetadataRetriever(MediaMetadataRetriever mmr, ProbeInfo info) {
        String hv = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO);
        String ha = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
        if ("yes".equalsIgnoreCase(hv)) info.hasVideo = true;
        if ("yes".equalsIgnoreCase(ha)) info.hasAudio = true;

        String sw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH);
        String sh = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT);
        String rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION);
        String sdur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
        String sbr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);

        if (sw != null && sh != null && info.width <= 0 && info.height <= 0) {
            info.width = Integer.parseInt(sw.trim());
            info.height = Integer.parseInt(sh.trim());
        }
        if (rot != null && info.rotation == 0) {
            info.rotation = Math.abs(Integer.parseInt(rot.trim())) % 360;
        }
        if (sdur != null && info.durationMs <= 0) {
            info.durationMs = Long.parseLong(sdur.trim());
        }
        if (sbr != null && info.bitrate <= 0) {
            info.bitrate = Integer.parseInt(sbr.trim());
        }
    }

    private static void normalizeRotationDimensions(ProbeInfo info) {
        if (info.rotation == 90 || info.rotation == 270) {
            int tmp = info.width;
            info.width = info.height;
            info.height = tmp;
        }
    }

    public static int resolveAutoDecoderDecision(
            int userDecoderMode,
            @Nullable ProbeInfo probe,
            long durationMs,
            boolean hasVideoFilters) {
        if (userDecoderMode == DECODER_SW) return DECODER_SW;
        if (userDecoderMode == DECODER_HW_PLUS) return DECODER_HW_PLUS;
        if (userDecoderMode == DECODER_HW) return DECODER_HW;

        if (hasVideoFilters) return DECODER_SW;
        if (probe != null && probe.isAudioOnly()) return DECODER_SW;

        int maxDim = probe != null ? Math.max(probe.width, probe.height) : 0;
        boolean modernOrHevc = probe != null && probe.isHevcOrModernCodec();

        boolean tinySdShortClip = durationMs > 0L
                && durationMs <= 15_000L
                && maxDim > 0
                && maxDim < 1280
                && !modernOrHevc;
        if (tinySdShortClip) return DECODER_SW;
        return DECODER_HW;
    }

    public static String friendlyCodec(String mime) {
        if (mime == null) return "Unknown";
        String m = mime.toLowerCase(Locale.US);
        if (m.contains("avc") || m.contains("h264")) return "H.264 / AVC";
        if (m.contains("hevc") || m.contains("h265")) return "H.265 / HEVC";
        if (m.contains("av01")) return "AV1";
        if (m.contains("x-vnd.on2.vp9") || m.contains("vp9")) return "VP9";
        if (m.contains("x-vnd.on2.vp8") || m.contains("vp8")) return "VP8";
        if (m.contains("mp4v-es")) return "MPEG-4";
        if (m.contains("mp4a-latm") || m.contains("aac")) return "AAC";
        if (m.contains("opus")) return "Opus";
        if (m.contains("vorbis")) return "Vorbis";
        if (m.contains("flac")) return "FLAC";
        if (m.contains("mpeg")) return "MP3 / MPEG";
        if (m.contains("ac3")) return "AC-3";
        if (m.contains("eac3")) return "E-AC-3";
        int slash = m.indexOf('/');
        return slash >= 0 ? m.substring(slash + 1).toUpperCase(Locale.US) : m.toUpperCase(Locale.US);
    }

    public static ArrayList<File> findMatchingSubtitles(String videoPath) {
        ArrayList<File> matches = new ArrayList<>();
        if (videoPath == null || videoPath.startsWith("content://")) return matches;
        File vf = new File(videoPath);
        File dir = vf.getParentFile();
        if (dir == null || !dir.isDirectory()) return matches;
        String name = vf.getName();
        int dot = name.lastIndexOf('.');
        String stem = (dot > 0 ? name.substring(0, dot) : name).toLowerCase(Locale.US);
        File[] children = dir.listFiles();
        if (children == null) return matches;
        for (File f : children) {
            if (!f.isFile()) continue;
            String fn = f.getName().toLowerCase(Locale.US);
            if (!(fn.endsWith(".srt") || fn.endsWith(".ass") || fn.endsWith(".ssa") || fn.endsWith(".vtt") || fn.endsWith(".sub"))) {
                continue;
            }
            if (fn.startsWith(stem + ".") || fn.startsWith(stem + "_") || fn.startsWith(stem + "-")) {
                matches.add(f);
            }
        }
        return matches;
    }

    public static String buildDiagnosticsText(
            VideoItem item,
            @Nullable ProbeInfo probe,
            @Nullable String liveStatsText,
            int activeDecoder,
            int userDecoderMode,
            int audioOutMode,
            float speed) {
        return buildDiagnosticsText(item, probe, liveStatsText, activeDecoder, userDecoderMode, audioOutMode, speed, true);
    }

    public static String buildDiagnosticsText(
            VideoItem item,
            @Nullable ProbeInfo probe,
            @Nullable String liveStatsText,
            int activeDecoder,
            int userDecoderMode,
            int audioOutMode,
            float speed,
            boolean hdrToneMappingEnabled) {
        StringBuilder sb = new StringBuilder();
        String title = item != null && item.title != null ? item.title : "Unknown";
        sb.append("File: ").append(title).append('\n');

        long size = item != null ? item.size : 0L;
        if (size > 0L) {
            double mb = size / (1024.0 * 1024.0);
            sb.append("Size: ").append(mb >= 1024.0
                    ? String.format(Locale.US, "%.2f GB", mb / 1024.0)
                    : String.format(Locale.US, "%.1f MB", mb)).append('\n');
        }

        String vCodec = probe != null && !probe.videoCodec.isEmpty() ? probe.videoCodec
                : (item != null && item.videoCodec != null ? item.videoCodec : "");
        String aCodec = probe != null && !probe.audioCodec.isEmpty() ? probe.audioCodec
                : (item != null && item.audioCodec != null ? item.audioCodec : "");

        int w = probe != null && probe.width > 0 ? probe.width : (item != null ? item.width : 0);
        int h = probe != null && probe.height > 0 ? probe.height : (item != null ? item.height : 0);
        if (item == null || !item.isAudioOnly) {
            sb.append("Resolution: ").append(w > 0 && h > 0 ? (w + " x " + h) : "Unknown").append('\n');
        }
        if (!vCodec.isEmpty()) {
            sb.append("Video Codec: ").append(vCodec);
            if (probe != null && probe.is10BitHevc()) sb.append(" (10-bit)");
            if (probe != null && probe.frameRate > 0f) {
                sb.append(String.format(Locale.US, " @ %.2f fps", probe.frameRate));
            }
            sb.append('\n');
        }
        if (!aCodec.isEmpty()) {
            sb.append("Audio Codec: ").append(aCodec);
            if (probe != null && probe.audioChannels > 0) sb.append(" (").append(probe.audioChannels).append("ch");
            if (probe != null && probe.audioSampleRate > 0) sb.append(", ").append(probe.audioSampleRate).append(" Hz");
            if (probe != null && (probe.audioChannels > 0 || probe.audioSampleRate > 0)) sb.append(')');
            sb.append('\n');
        }
        if (probe != null && probe.bitrate > 0) {
            sb.append("Bitrate: ").append(probe.bitrate / 1000).append(" kbps\n");
        }

        String[] decNames = {"Auto", "HW", "HW+", "SW"};
        String[] aoutNames = {"Auto (AudioTrack + OpenSL)", "OpenSL ES", "AudioTrack Direct"};
        sb.append("Engine: mpv-android-lib 0.2.2 (FFmpeg + libass)\n");
        sb.append("Video Output: ").append(hdrToneMappingEnabled
                ? "OpenGL ES GPU (10-bit / BT.2390 HDR tone-mapping)\n"
                : "OpenGL ES GPU (standard SDR / fast mode)\n");
        sb.append("Active Decoder: ").append(decNames[Math.max(0, Math.min(3, activeDecoder))])
                .append(" (Setting: ").append(decNames[Math.max(0, Math.min(3, userDecoderMode))]).append(")\n");
        sb.append("Audio Output: ").append(aoutNames[Math.max(0, Math.min(2, audioOutMode))]).append('\n');
        sb.append("Speed: ").append(String.format(Locale.US, "%.2fx", speed)).append('\n');

        if (liveStatsText != null && !liveStatsText.isEmpty()) {
            sb.append('\n').append(liveStatsText);
        }

        if (item != null && item.path != null) {
            sb.append("\nPath: ").append(item.path);
        }
        return sb.toString();
    }
}
