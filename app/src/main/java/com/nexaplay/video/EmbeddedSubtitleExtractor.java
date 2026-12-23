package com.nexaplay.video;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Lightweight subtitle track model, disk cache helper, and bitmap-codec detector.
 * Embedded subtitle demuxing is now handled natively by libmpv ("sub-text" for overlay
 * text styling, native libass/bitmap rendering for PGS/VobSub/DVB).
 */
public final class EmbeddedSubtitleExtractor {

    private static final int CACHE_MAGIC = 0x5A594E4B; // "ZYNK"
    private static final int CACHE_VERSION = 1;

    public static final class ExtractedTrack {
        public final int ordinal;
        public final int containerTrackId;
        public String language = "";
        public String label = "";
        public String mimeType = "";
        public boolean isBitmap = false;
        private final ArrayList<SubtitleCueParser.Cue> cues = new ArrayList<>();

        public ExtractedTrack(int ordinal, int containerTrackId) {
            this.ordinal = ordinal;
            this.containerTrackId = containerTrackId;
        }

        public synchronized void addCue(@NonNull SubtitleCueParser.Cue cue) {
            if (cue.text == null || cue.text.isEmpty() || cue.endMs <= cue.startMs) return;
            int n = cues.size();
            if (n == 0 || cue.startMs >= cues.get(n - 1).startMs) {
                cues.add(cue);
                return;
            }
            int pos = n - 1;
            while (pos > 0 && cues.get(pos - 1).startMs > cue.startMs) {
                pos--;
            }
            cues.add(pos, cue);
        }

        public synchronized void addSequentialRawCue(long startMs, long fallbackDurMs, @NonNull String text) {
            if (text.isEmpty() || fallbackDurMs <= 0L) return;
            int n = cues.size();
            if (n > 0) {
                SubtitleCueParser.Cue prev = cues.get(n - 1);
                if (prev.startMs < startMs && prev.endMs > startMs) {
                    long clampedEnd = Math.max(prev.startMs + 250L, startMs);
                    cues.set(n - 1, new SubtitleCueParser.Cue(prev.startMs, clampedEnd, prev.text));
                }
            }
            addCue(new SubtitleCueParser.Cue(startMs, startMs + fallbackDurMs, text));
        }

        public synchronized int getCueCount() {
            return cues.size();
        }

        public synchronized List<SubtitleCueParser.Cue> getCuesSnapshot() {
            return new ArrayList<>(cues);
        }

        @Nullable
        public synchronized String findActiveText(long timeMs) {
            return SubtitleCueParser.findActiveText(cues, timeMs);
        }
    }

    public interface Listener {
        void onTracksDiscovered(@NonNull List<ExtractedTrack> textTracks);
        void onExtractionCompleted(@NonNull List<ExtractedTrack> textTracks);
    }

    public static final class ExtractionHandle {
        private volatile boolean cancelled = false;
        public void cancel() { cancelled = true; }
        public boolean isCancelled() { return cancelled; }
    }

    private EmbeddedSubtitleExtractor() {}

    public static boolean isBitmapSubtitleMime(@Nullable String codecOrMime) {
        if (codecOrMime == null || codecOrMime.isEmpty()) return false;
        String m = codecOrMime.toLowerCase(Locale.US);
        return m.contains("pgs")
                || m.contains("pgssub")
                || m.contains("hdmv_pgs")
                || m.contains("vobsub")
                || m.contains("dvd_subtitle")
                || m.contains("dvdsub")
                || m.contains("dvbsub")
                || m.contains("dvb_subtitle")
                || m.contains("xsub");
    }

    static String buildCacheKey(@NonNull String playPath, long size, long lastModified) {
        String raw = playPath + "|" + size + "|" + lastModified;
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    static File cacheFileForKey(@NonNull File cacheDir, @NonNull String key) {
        if (!cacheDir.exists()) cacheDir.mkdirs();
        return new File(cacheDir, key + ".subcache");
    }

    static boolean writeCacheFile(@NonNull File target, @NonNull List<ExtractedTrack> tracks) {
        File parent = target.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(target.getAbsolutePath() + ".tmp");
        try (DataOutputStream dos = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            dos.writeInt(CACHE_MAGIC);
            dos.writeInt(CACHE_VERSION);
            dos.writeInt(tracks.size());
            for (ExtractedTrack track : tracks) {
                dos.writeInt(track.ordinal);
                dos.writeInt(track.containerTrackId);
                dos.writeUTF(track.language != null ? track.language : "");
                dos.writeUTF(track.label != null ? track.label : "");
                dos.writeUTF(track.mimeType != null ? track.mimeType : "");
                dos.writeBoolean(track.isBitmap);
                List<SubtitleCueParser.Cue> cues = track.getCuesSnapshot();
                dos.writeInt(cues.size());
                for (SubtitleCueParser.Cue cue : cues) {
                    dos.writeLong(cue.startMs);
                    dos.writeLong(cue.endMs);
                    dos.writeUTF(truncateUtf8ForWriteUtf(cue.text));
                }
            }
            dos.flush();
            if (target.exists() && !target.delete()) {
                // ignore, renameTo below may still replace
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            if (tmp.exists()) tmp.delete();
            return false;
        }
    }

    @Nullable
    static List<ExtractedTrack> readCacheFile(@NonNull File file) {
        if (!file.exists() || !file.isFile() || file.length() < 12L) return null;
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            if (dis.readInt() != CACHE_MAGIC) return null;
            if (dis.readInt() != CACHE_VERSION) return null;
            int trackCount = dis.readInt();
            if (trackCount < 0 || trackCount > 256) return null;
            ArrayList<ExtractedTrack> out = new ArrayList<>(trackCount);
            for (int i = 0; i < trackCount; i++) {
                int ordinal = dis.readInt();
                int containerTrackId = dis.readInt();
                ExtractedTrack track = new ExtractedTrack(ordinal, containerTrackId);
                track.language = dis.readUTF();
                track.label = dis.readUTF();
                track.mimeType = dis.readUTF();
                track.isBitmap = dis.readBoolean();
                int cueCount = dis.readInt();
                if (cueCount < 0 || cueCount > 200_000) return null;
                for (int c = 0; c < cueCount; c++) {
                    long startMs = dis.readLong();
                    long endMs = dis.readLong();
                    String text = dis.readUTF();
                    track.addCue(new SubtitleCueParser.Cue(startMs, endMs, text));
                }
                out.add(track);
            }
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    static void trimCacheIfNeeded(@NonNull File cacheDir, long maxBytes) {
        if (!cacheDir.isDirectory()) return;
        File[] files = cacheDir.listFiles();
        if (files == null || files.length == 0) return;
        long total = 0L;
        for (File f : files) {
            if (f.isFile()) total += f.length();
        }
        if (total <= maxBytes) return;
        Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (total <= maxBytes) break;
            if (f.isFile()) {
                long len = f.length();
                if (f.delete()) {
                    total -= len;
                }
            }
        }
    }

    private static String truncateUtf8ForWriteUtf(@Nullable String s) {
        if (s == null || s.isEmpty()) return "";
        int bytes = 0;
        int i = 0;
        int len = s.length();
        while (i < len) {
            char c = s.charAt(i);
            int charBytes = (c >= 0x0001 && c <= 0x007F) ? 1 : (c > 0x07FF ? 3 : 2);
            if (bytes + charBytes > 65000) {
                return s.substring(0, i);
            }
            bytes += charBytes;
            i++;
        }
        return s;
    }
}
