package com.nexaplay.video;

import android.content.ContentUris;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import dev.jdtech.mpv.MPVLib;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Single-engine playback holder powered exclusively by libmpv (dev.jdtech.mpv).
 * Optimized for low-end Android devices, fast keyframe/exact seeking, zero startup
 * click/pop sound, HW/HW+/SW decoding with Auto HW-to-SW fallback, and Private Vault FDs.
 */
public final class NexaPlaybackEngineHolder {

    public interface AttachedPlayerCallbacks {
        void onServicePlayPause();
        void onServiceNext();
        void onServicePrev();
        void onServiceCloseRequested();
    }

    public static final class MpvTrack {
        public final int id;
        public final String type; // "video", "audio", "sub"
        public final String lang;
        public final String title;
        public final String codec;
        public final int channels;
        public final boolean selected;
        public final boolean external;

        public MpvTrack(int id, String type, String lang, String title, String codec,
                        int channels, boolean selected, boolean external) {
            this.id = id;
            this.type = type != null ? type : "";
            this.lang = lang != null ? lang : "";
            this.title = title != null ? title : "";
            this.codec = codec != null ? codec : "";
            this.channels = channels;
            this.selected = selected;
            this.external = external;
        }

        public boolean isBitmapSub() {
            return EmbeddedSubtitleExtractor.isBitmapSubtitleMime(codec);
        }

        public String displayLabel() {
            StringBuilder sb = new StringBuilder();
            if (!title.trim().isEmpty()) {
                sb.append(title.trim());
            }
            if (!lang.trim().isEmpty() && !"und".equalsIgnoreCase(lang.trim())) {
                String langDisplay = lang.trim().toUpperCase(Locale.US);
                try {
                    String full = new Locale(lang.trim()).getDisplayLanguage();
                    if (full != null && !full.trim().isEmpty() && !full.equalsIgnoreCase(lang.trim())) {
                        langDisplay = full;
                    }
                } catch (Exception ignored) {}
                if (sb.length() > 0) sb.append(" (").append(langDisplay).append(')');
                else sb.append(langDisplay);
            }
            if (sb.length() == 0) {
                sb.append("audio".equals(type) ? "Audio Track " : "Subtitle Track ").append(id);
            }
            if ("audio".equals(type) && channels > 0) {
                sb.append(" • ").append(channels).append("ch");
            }
            if (!codec.trim().isEmpty()) {
                sb.append(" [").append(codec.trim().toUpperCase(Locale.US)).append(']');
            }
            return sb.toString();
        }
    }

    private static final NexaPlaybackEngineHolder INSTANCE = new NexaPlaybackEngineHolder();

    public static NexaPlaybackEngineHolder get() {
        return INSTANCE;
    }

    private NexaPlaybackEngineHolder() {}

    @Nullable public MPVLib mpv;
    public boolean mpvInitialized = false;
    public boolean surfaceAttached = false;

    @Nullable public MediaSession mediaSession;
    @Nullable public AudioManager.OnAudioFocusChangeListener focusListener;
    @Nullable public Object audioFocusRequestObj;

    public boolean bgServiceActive = false;
    public boolean activityInForeground = false;
    public boolean hasActiveSession = false;
    public boolean hasAudioFocus = false;
    public boolean isPausedByUser = false;
    public boolean isMuted = false;
    public boolean isEnded = false;

    @Nullable public String activePlayPath;
    @Nullable public String activeKeyPath;
    @Nullable public String activeTitle;
    @Nullable public String activeFolderName;

    public int volumeBoost = 100;
    public int eqPresetIndex = 0;
    public int activeDecoder = MediaProbeHelper.DECODER_AUTO;
    public int repeatMode = 0;
    public int ratioMode = 0;
    public int videoRotationDeg = 0;
    public boolean isMirrored = false;
    public float zoomScale = 1.0f;
    public float currentSpeed = 1.0f;
    public long audioDelayMs = 0L;
    public long subDelayMs = 0L;
    public int subSpeedPercent = 100;
    public long totalLen = 0L;
    public long lastPosMs = 0L;
    public int videoWidth = 0;
    public int videoHeight = 0;
    public float pixelRatio = 1.0f;
    @Nullable public String hwdecCurrent;
    public boolean usingExternalSubtitle = false;
    @Nullable public String externalSubtitleName;
    @Nullable public List<SubtitleCueParser.Cue> activeExternalCues;

    public boolean activeIsVaultItem = false;
    @Nullable public ParcelFileDescriptor activeVaultPfd;
    @Nullable public ParcelFileDescriptor activeContentPfd;
    @Nullable public File tempSubFile;
    @Nullable public File tempAudioFile;
    @Nullable public File tempIntentVideoFile;

    @Nullable public AttachedPlayerCallbacks attachedCallbacks;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable private Context appContext;
    private boolean headlessMode = false;
    @Nullable private MPVLib.EventObserver headlessObserver;

    public String lastAppliedAf = "";
    public String lastAppliedVo = "gpu";

    public static String mpvAudioOutputValue(int audioOutMode) {
        switch (audioOutMode) {
            case 1: return "opensles,audiotrack";
            case 2: return "audiotrack";
            case 0:
            default: return "audiotrack,aaudio,opensles";
        }
    }

    @Nullable
    public MPVLib ensureMpv(@NonNull Context context, @NonNull PrefsManager prefs) {
        appContext = context.getApplicationContext();
        if (mpv != null && mpvInitialized) {
            return mpv;
        }
        try {
            MPVLib instance = MPVLib.create(appContext);
            // Core rendering: Android GPU OpenGL ES with low-end friendly scalers
            instance.setOptionString("config", "no");
            instance.setOptionString("vo", "gpu");
            instance.setOptionString("gpu-context", "android");
            instance.setOptionString("opengl-es", "yes");
            instance.setOptionString("force-window", "yes");
            instance.setOptionString("idle", "yes");
            instance.setOptionString("keep-open", "yes");
            instance.setOptionString("osc", "no");
            instance.setOptionString("osd-level", "0");
            instance.setOptionString("input-default-bindings", "no");
            instance.setOptionString("input-vo-keyboard", "no");
            instance.setOptionString("save-position-on-quit", "no");

            // Low-end & 10-bit HDR GPU optimization
            instance.setOptionString("profile", "fast");
            instance.setOptionString("gpu-dumb-mode", "yes");
            instance.setOptionString("opengl-pbo", "no");
            instance.setOptionString("scale", "bilinear");
            instance.setOptionString("cscale", "bilinear");
            instance.setOptionString("dscale", "bilinear");
            instance.setOptionString("dither-depth", "no");
            instance.setOptionString("correct-downscaling", "no");
            instance.setOptionString("linear-downscaling", "no");
            instance.setOptionString("sigmoid-upscaling", "no");
            instance.setOptionString("deband", "no");
            instance.setOptionString("hdr-compute-peak", "no");
            instance.setOptionString("tone-mapping", "clip");
            instance.setOptionString("target-colorspace-hint", "no");
            instance.setOptionString("framedrop", "vo");
            instance.setOptionString("video-sync", "audio");
            int swThreads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
            instance.setOptionString("vd-lavc-threads", String.valueOf(swThreads));
            instance.setOptionString("vd-lavc-fast", "yes");
            instance.setOptionString("vd-lavc-dr", "yes");
            instance.setOptionString("sws-fast", "yes");

            // Persistent GPU shader cache avoids recompiling GLSL shaders on every start
            try {
                File shaderCacheDir = new File(appContext.getCacheDir(), "mpv-shaders");
                if (!shaderCacheDir.exists()) shaderCacheDir.mkdirs();
                if (shaderCacheDir.isDirectory()) {
                    instance.setOptionString("gpu-shader-cache-dir", shaderCacheDir.getAbsolutePath());
                }
            } catch (Throwable ignored) {}

            // Fast startup probing and smooth seeking without stalling local playback
            instance.setOptionString("demuxer-lavf-probesize", "1048576");
            instance.setOptionString("demuxer-lavf-analyzeduration", "0.5");
            instance.setOptionString("cache", "yes");
            instance.setOptionString("demuxer-max-bytes", "32MiB");
            instance.setOptionString("demuxer-max-back-bytes", "16MiB");
            instance.setOptionString("demuxer-readahead-secs", "5");
            instance.setOptionString("demuxer-seekable-cache", "yes");
            instance.setOptionString("cache-pause", "no");
            instance.setOptionString("hr-seek", "no");
            instance.setOptionString("hr-seek-framedrop", "yes");

            // HW/SW decoding (Auto prefers MediaCodec zero-copy -> copy -> SW)
            instance.setOptionString("hwdec", MediaProbeHelper.mpvHwdecValue(prefs.getDecoderMode()));
            instance.setOptionString("hwdec-codecs", "all");
            instance.setOptionString("hwdec-software-fallback", "yes");

            // Audio: stereo output avoids slow Android 5.1->2.0 AudioFlinger mixer stalls on start/resume
            instance.setOptionString("ao", mpvAudioOutputValue(prefs.getAudioOutputMode()));
            instance.setOptionString("audio-channels", "stereo");
            instance.setOptionString("audio-stream-silence", "no");
            instance.setOptionString("audio-wait-open", "0");
            instance.setOptionString("audio-buffer", "0.2");
            instance.setOptionString("volume-max", "200");
            instance.setOptionString("audio-pitch-correction", "no");
            if (prefs.isSwAudioDecoder()) {
                instance.setOptionString("ad-lavc-threads", "0");
            }

            // Subtitles: enable ASS parsing and track decoding cleanly
            instance.setOptionString("sub-auto", "no"); // Zynk manages folder auto-load & customization
            instance.setOptionString("sub-visibility", "no"); // Shown via SubtitleOverlayView for text tracks
            instance.setOptionString("secondary-sid", "no");
            instance.setOptionString("sub-ass", "yes");
            instance.setOptionString("sub-codepage", prefs.getSubEncoding());

            instance.requestLogMessages("warn");
            instance.init();

            // Observe core properties once for the lifetime of the mpv instance
            instance.observeProperty("time-pos", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
            instance.observeProperty("duration", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
            instance.observeProperty("pause", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
            instance.observeProperty("eof-reached", MPVLib.MpvFormat.MPV_FORMAT_FLAG);
            instance.observeProperty("hwdec-current", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            instance.observeProperty("sub-text", MPVLib.MpvFormat.MPV_FORMAT_STRING);
            instance.observeProperty("video-params/w", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            instance.observeProperty("video-params/h", MPVLib.MpvFormat.MPV_FORMAT_INT64);
            instance.observeProperty("video-params/par", MPVLib.MpvFormat.MPV_FORMAT_DOUBLE);
            instance.observeProperty("track-list/count", MPVLib.MpvFormat.MPV_FORMAT_INT64);

            mpv = instance;
            mpvInitialized = true;
            lastAppliedVo = "gpu";
            return instance;
        } catch (Throwable t) {
            mpv = null;
            mpvInitialized = false;
            return null;
        }
    }

    public static List<MpvTrack> parseTrackList(@Nullable MPVLib instance, @Nullable String wantType) {
        ArrayList<MpvTrack> out = new ArrayList<>();
        if (instance == null) return out;
        try {
            String json = instance.getPropertyString("track-list");
            if (json == null || json.isEmpty()) return out;
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String type = o.optString("type", "");
                if (wantType != null && !wantType.equals(type)) continue;
                int id = o.optInt("id", -1);
                if (id < 0) continue;
                String lang = o.optString("lang", "");
                String title = o.optString("title", "");
                String codec = o.optString("codec", "");
                int ch = o.optInt("demux-channel-count", 0);
                boolean sel = o.optBoolean("selected", false);
                boolean ext = o.optBoolean("external", false);
                out.add(new MpvTrack(id, type, lang, title, codec, ch, sel, ext));
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public void setHeadlessMode(@Nullable Context context, boolean enabled) {
        if (context != null) appContext = context.getApplicationContext();
        headlessMode = enabled;
        MPVLib instance = mpv;
        if (instance == null) return;
        if (headlessObserver != null) {
            try { instance.removeObserver(headlessObserver); } catch (Throwable ignored) {}
        }
        if (enabled && (attachedCallbacks == null || !activityInForeground)) {
            if (headlessObserver == null) {
                headlessObserver = new MPVLib.EventObserver() {
                    @Override public void eventProperty(@NonNull String property, double value) {
                        if ("time-pos".equals(property) && !Double.isNaN(value) && value >= 0.0) {
                            lastPosMs = Math.round(value * 1000.0);
                        } else if ("duration".equals(property) && !Double.isNaN(value) && value > 0.0) {
                            totalLen = Math.round(value * 1000.0);
                        }
                    }

                    @Override public void eventProperty(@NonNull String property, boolean value) {
                        if (!headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                        mainHandler.post(() -> {
                            if (!headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                            if ("pause".equals(property)) {
                                isPausedByUser = value;
                                updateSessionState(value ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING);
                                if (appContext != null) NexaPlaybackService.updateIfRunning(appContext);
                            } else if ("eof-reached".equals(property) && value && !isEnded) {
                                isEnded = true;
                                handleHeadlessPlaybackEnded();
                            }
                        });
                    }

                    @Override public void eventEndFile(int reason, int error) {
                        if (!headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                        mainHandler.post(() -> {
                            if (!headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                            if (reason == MPVLib.MpvEndFileReason.MPV_END_FILE_REASON_ERROR) {
                                isPausedByUser = true;
                                updateSessionState(PlaybackState.STATE_ERROR);
                                if (appContext != null) NexaPlaybackService.updateIfRunning(appContext);
                            }
                        });
                    }
                };
            }
            try { instance.addObserver(headlessObserver); } catch (Throwable ignored) {}
        }
    }

    public void applyAudioFilter(@Nullable PrefsManager prefs) {
        MPVLib instance = mpv;
        if (instance == null || prefs == null) return;
        try {
            int preset = prefs.getEqPresetIndex();
            eqPresetIndex = preset;
            int bandCount = NexaAudioFxHelper.safeEqBandCount();
            float[] amps = null;
            float[] preOut = {12f};
            if (preset > 0 && preset <= NexaAudioFxHelper.safeEqPresetCount()) {
                amps = NexaAudioFxHelper.safeEqPresetBands(preset - 1, bandCount, preOut);
            } else if (preset < 0) {
                amps = prefs.getEqBandAmps(bandCount);
                preOut[0] = prefs.getEqPreAmp();
            }
            String af = NexaAudioFxHelper.buildMpvAudioFilter(prefs.isStereoMono(), preset, preOut[0], amps);
            if (!af.equals(lastAppliedAf)) {
                instance.setPropertyString("af", af);
                lastAppliedAf = af;
            }
        } catch (Throwable ignored) {}
    }

    private void handleHeadlessPlaybackEnded() {
        Context ctx = appContext;
        if (ctx == null) return;
        PrefsManager pm = new PrefsManager(ctx.getApplicationContext());
        VideoItem finished = getCurrentPlaylistItem();
        if (finished != null && !finished.isVaultItem && finished.path != null) {
            pm.savePosition(finished.path, 0L);
            pm.setCompleted(finished.path, true);
        }
        boolean hasList = PlaylistHolder.currentList != null && !PlaylistHolder.currentList.isEmpty();
        boolean hasNext = hasList && PlaylistHolder.currentIndex + 1 < PlaylistHolder.currentList.size();
        if (repeatMode == 1 && hasList) {
            playHeadlessCurrentIndex(ctx);
        } else if (hasNext && (pm.isAutoNext() || repeatMode == 2)) {
            PlaylistHolder.currentIndex++;
            playHeadlessCurrentIndex(ctx);
        } else if (repeatMode == 2 && hasList) {
            PlaylistHolder.currentIndex = 0;
            playHeadlessCurrentIndex(ctx);
        } else {
            isEnded = true;
            isPausedByUser = true;
            updateSessionState(PlaybackState.STATE_STOPPED);
            NexaPlaybackService.updateIfRunning(ctx);
        }
    }

    public void setActiveVaultPfd(@Nullable ParcelFileDescriptor pfd) {
        if (activeVaultPfd != null && activeVaultPfd != pfd) {
            try { activeVaultPfd.close(); } catch (Exception ignored) {}
        }
        activeVaultPfd = pfd;
    }

    public void closeActiveVaultPfd() {
        if (activeVaultPfd != null) {
            try { activeVaultPfd.close(); } catch (Exception ignored) {}
            activeVaultPfd = null;
        }
    }

    public void setActiveContentPfd(@Nullable ParcelFileDescriptor pfd) {
        if (activeContentPfd != null && activeContentPfd != pfd) {
            try { activeContentPfd.close(); } catch (Exception ignored) {}
        }
        activeContentPfd = pfd;
    }

    public void closeActiveContentPfd() {
        if (activeContentPfd != null) {
            try { activeContentPfd.close(); } catch (Exception ignored) {}
            activeContentPfd = null;
        }
    }

    @Nullable
    public static Uri resolveMediaStoreUri(@Nullable VideoItem item) {
        if (item == null || item.isVaultItem) return null;
        if (item.path != null && item.path.startsWith("content://")) {
            return Uri.parse(item.path);
        }
        if (item.id == null || item.id.trim().isEmpty()) return null;
        try {
            long mediaId = Long.parseLong(item.id.trim());
            if (mediaId <= 0L) return null;
            return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, mediaId);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public void replaceTempSubFile(@Nullable File f) {
        if (tempSubFile != null && !tempSubFile.equals(f) && tempSubFile.exists()) {
            tempSubFile.delete();
        }
        tempSubFile = f;
    }

    public void replaceTempAudioFile(@Nullable File f) {
        if (tempAudioFile != null && !tempAudioFile.equals(f) && tempAudioFile.exists()) {
            tempAudioFile.delete();
        }
        tempAudioFile = f;
    }

    public void replaceTempIntentVideoFile(@Nullable File f) {
        if (tempIntentVideoFile != null && !tempIntentVideoFile.equals(f) && tempIntentVideoFile.exists()) {
            tempIntentVideoFile.delete();
        }
        tempIntentVideoFile = f;
    }

    public void cleanupTempFiles() {
        closeActiveVaultPfd();
        closeActiveContentPfd();
        if (tempSubFile != null && tempSubFile.exists()) tempSubFile.delete();
        tempSubFile = null;
        if (tempAudioFile != null && tempAudioFile.exists()) tempAudioFile.delete();
        tempAudioFile = null;
        if (tempIntentVideoFile != null && tempIntentVideoFile.exists()) tempIntentVideoFile.delete();
        tempIntentVideoFile = null;
    }

    public boolean isSessionAliveFor(@Nullable String keyPath) {
        if (!hasActiveSession || keyPath == null || activeKeyPath == null) return false;
        return keyPath.equals(activeKeyPath) && mpv != null && mpvInitialized;
    }

    public boolean isPlaybackRunning() {
        MPVLib instance = mpv;
        if (instance == null || !mpvInitialized) return false;
        try {
            Boolean paused = instance.getPropertyBoolean("pause");
            Boolean eof = instance.getPropertyBoolean("eof-reached");
            return Boolean.FALSE.equals(paused) && !Boolean.TRUE.equals(eof);
        } catch (Throwable ignored) {
            return false;
        }
    }

    public long getCurrentPositionMs() {
        MPVLib instance = mpv;
        if (instance != null && mpvInitialized) {
            try {
                Double pos = instance.getPropertyDouble("time-pos");
                if (pos != null && !pos.isNaN() && pos >= 0.0) {
                    lastPosMs = Math.round(pos * 1000.0);
                    return lastPosMs;
                }
            } catch (Throwable ignored) {}
        }
        return Math.max(0L, lastPosMs);
    }

    public long getTotalDurationMs() {
        MPVLib instance = mpv;
        if (instance != null && mpvInitialized) {
            try {
                Double d = instance.getPropertyDouble("duration");
                if (d != null && !d.isNaN() && d > 0.0) {
                    totalLen = Math.round(d * 1000.0);
                    return totalLen;
                }
            } catch (Throwable ignored) {}
        }
        return Math.max(0L, totalLen);
    }

    public void savePositionIfPossible(Context context) {
        if (context == null || activeKeyPath == null || activeIsVaultItem) return;
        VideoItem item = getCurrentPlaylistItem();
        if (item != null && item.isVaultItem) return;
        long pos = getCurrentPositionMs();
        long dur = getTotalDurationMs();
        PrefsManager pm = new PrefsManager(context.getApplicationContext());
        if (dur > 0 && pos >= Math.max(0, dur - 1500L)) {
            pm.savePosition(activeKeyPath, 0L);
            pm.setCompleted(activeKeyPath, true);
        } else if (pos > 0L) {
            pm.savePosition(activeKeyPath, pos);
        }
    }

    @Nullable
    public VideoItem getCurrentPlaylistItem() {
        if (PlaylistHolder.currentList != null
                && PlaylistHolder.currentIndex >= 0
                && PlaylistHolder.currentIndex < PlaylistHolder.currentList.size()) {
            return PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
        }
        return null;
    }

    public void handlePlayPauseFromService(Context context) {
        if (context != null) appContext = context.getApplicationContext();
        AttachedPlayerCallbacks cb = attachedCallbacks;
        if (cb != null) {
            cb.onServicePlayPause();
            return;
        }
        MPVLib instance = mpv;
        if (instance == null || !mpvInitialized) return;
        if (isPlaybackRunning() || (!isPausedByUser && !isEnded)) {
            isPausedByUser = true;
            try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
            abandonAudioFocusCompat(context);
            updateSessionState(PlaybackState.STATE_PAUSED);
        } else {
            boolean wasEnded = isEnded;
            isPausedByUser = false;
            isEnded = false;
            syncHeadlessAudioFocus(context, true);
            try {
                if (wasEnded) {
                    instance.command(new String[]{"seek", "0", "absolute+exact"});
                }
                instance.setPropertyDouble("volume", isMuted ? 0.0 : volumeBoost);
                instance.setPropertyBoolean("pause", false);
            } catch (Throwable ignored) {}
            updateSessionState(PlaybackState.STATE_PLAYING);
        }
        savePositionIfPossible(context);
        NexaPlaybackService.updateIfRunning(context);
    }

    public void handleNextFromService(Context context) {
        AttachedPlayerCallbacks cb = attachedCallbacks;
        if (cb != null) {
            cb.onServiceNext();
            return;
        }
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) return;
        if (PlaylistHolder.currentIndex + 1 < PlaylistHolder.currentList.size()) {
            savePositionIfPossible(context);
            PlaylistHolder.currentIndex++;
            playHeadlessCurrentIndex(context);
        }
    }

    public void handlePrevFromService(Context context) {
        AttachedPlayerCallbacks cb = attachedCallbacks;
        if (cb != null) {
            cb.onServicePrev();
            return;
        }
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) return;
        if (PlaylistHolder.currentIndex > 0) {
            savePositionIfPossible(context);
            PlaylistHolder.currentIndex--;
            playHeadlessCurrentIndex(context);
        }
    }

    private void updateSessionMetadata(VideoItem item) {
        if (mediaSession == null || item == null) return;
        try {
            String title = item.isVaultItem ? "Private Video" : (item.title != null ? item.title : "Media");
            String artist = item.isVaultItem ? "Private Vault" : (item.folderName != null ? item.folderName : "Zynk Player");
            MediaMetadata md = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, Math.max(totalLen, item.duration))
                    .build();
            mediaSession.setMetadata(md);
        } catch (Exception ignored) {}
    }

    private void playHeadlessCurrentIndex(Context context) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        VideoItem item = getCurrentPlaylistItem();
        if (item == null) return;
        PrefsManager pm = new PrefsManager(appContext);
        MPVLib instance = ensureMpv(appContext, pm);
        if (instance == null) return;

        boolean isVault = item.isVaultItem && item.vaultFileName != null && !item.vaultFileName.isEmpty();
        if (!isVault && (item.path == null || item.path.isEmpty())) return;

        closeActiveVaultPfd();
        closeActiveContentPfd();
        activeIsVaultItem = isVault;
        String playPath = isVault
                ? VaultCipherDataSource.buildUri(item.vaultFileName).toString()
                : item.path;
        String keyPath = (item.path != null && !item.path.isEmpty()) ? item.path : playPath;
        activeKeyPath = keyPath;
        activePlayPath = playPath;
        activeTitle = item.title != null ? item.title : "Media";
        activeFolderName = item.folderName;
        totalLen = Math.max(0L, item.duration);
        lastPosMs = 0L;
        isPausedByUser = false;
        isEnded = false;
        PlaylistHolder.lastPlayedPath = item.path;

        long startPos = 0L;
        if (!isVault) {
            pm.addHistory(item.path, item.title);
            pm.markWatched(item.path);
            startPos = pm.isResumeEnabled() ? PrefsManager.computeResumeBackstepMs(pm.getPosition(item.path), item.duration) : 0L;
        }
        updateSessionMetadata(item);
        syncHeadlessAudioFocus(appContext, true);

        try {
            String loadTarget;
            if (isVault) {
                VaultManager vm = new VaultManager(appContext);
                ParcelFileDescriptor pfd = vm.openSeekableVaultFd(item);
                if (pfd == null) return;
                setActiveVaultPfd(pfd);
                loadTarget = "fd://" + pfd.getFd();
            } else {
                Uri contentUri = playPath.startsWith("content://") ? Uri.parse(playPath) : null;
                if (contentUri == null) {
                    File rawFile = new File(playPath);
                    if (!rawFile.exists() || !rawFile.canRead()) {
                        contentUri = resolveMediaStoreUri(item);
                    }
                }
                if (contentUri != null) {
                    ParcelFileDescriptor pfd = appContext.getContentResolver().openFileDescriptor(contentUri, "r");
                    if (pfd == null) return;
                    setActiveContentPfd(pfd);
                    loadTarget = "fd://" + pfd.getFd();
                } else {
                    loadTarget = playPath;
                }
            }
            instance.setPropertyDouble("speed", currentSpeed);
            instance.setPropertyDouble("volume", isMuted ? 0.0 : volumeBoost);
            instance.setPropertyBoolean("audio-pitch-correction", pm.isPitchPreserveSpeed());
            applyAudioFilter(pm);
            if (startPos >= 2000L) {
                instance.command(new String[]{
                        "loadfile", loadTarget, "replace", "-1",
                        "start=" + String.format(Locale.US, "%.3f", startPos / 1000.0)
                });
            } else {
                instance.command(new String[]{"loadfile", loadTarget, "replace"});
            }
            instance.setPropertyBoolean("pause", false);
            updateSessionState(PlaybackState.STATE_PLAYING);
        } catch (Throwable ignored) {}
        NexaPlaybackService.updateIfRunning(appContext);
    }

    private void syncHeadlessAudioFocus(@Nullable Context context, boolean playing) {
        if (context == null) return;
        appContext = context.getApplicationContext();
        boolean wantFocus = new PrefsManager(appContext).isAudioFocus();
        if (wantFocus && playing) {
            AudioManager am = (AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            if (focusListener == null) {
                focusListener = focusChange -> {
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                            || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        MPVLib instance = mpv;
                        if (instance != null && mpvInitialized) {
                            try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                        }
                        isPausedByUser = true;
                        updateSessionState(PlaybackState.STATE_PAUSED);
                        if (appContext != null) NexaPlaybackService.updateIfRunning(appContext);
                    }
                };
            }
            int res;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (!(audioFocusRequestObj instanceof AudioFocusRequest)) {
                    AudioAttributes sysAttrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build();
                    audioFocusRequestObj = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(sysAttrs)
                            .setAcceptsDelayedFocusGain(false)
                            .setWillPauseWhenDucked(false)
                            .setOnAudioFocusChangeListener(focusListener)
                            .build();
                }
                res = am.requestAudioFocus((AudioFocusRequest) audioFocusRequestObj);
            } else {
                res = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
            hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        } else if (!wantFocus) {
            abandonAudioFocusCompat(context);
        }
    }

    private void abandonAudioFocusCompat(@Nullable Context context) {
        if (context == null) return;
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequestObj instanceof AudioFocusRequest) {
                    am.abandonAudioFocusRequest((AudioFocusRequest) audioFocusRequestObj);
                } else if (focusListener != null) {
                    am.abandonAudioFocus(focusListener);
                }
            } catch (Exception ignored) {}
        }
        hasAudioFocus = false;
    }

    public void updateSessionState(int state) {
        if (mediaSession == null) return;
        try {
            PlaybackState ps = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_SEEK_TO)
                    .setState(state, getCurrentPositionMs(), currentSpeed)
                    .build();
            mediaSession.setPlaybackState(ps);
        } catch (Exception ignored) {}
    }

    public void handleCloseFromService(Context context) {
        savePositionIfPossible(context);
        AttachedPlayerCallbacks cb = attachedCallbacks;
        if (cb != null) {
            cb.onServiceCloseRequested();
            return;
        }
        stopAndReleaseAll(context);
    }

    public void stopAndReleasePlayerOnly() {
        headlessMode = false;
        mainHandler.removeCallbacksAndMessages(null);
        MPVLib instance = mpv;
        if (instance != null) {
            if (headlessObserver != null) {
                try { instance.removeObserver(headlessObserver); } catch (Throwable ignored) {}
            }
            try { instance.setPropertyDouble("volume", 0.0); } catch (Throwable ignored) {}
            try { instance.command(new String[]{"stop"}); } catch (Throwable ignored) {}
            if (surfaceAttached) {
                try { instance.detachSurface(); } catch (Throwable ignored) {}
                surfaceAttached = false;
            }
            try { instance.destroy(); } catch (Throwable ignored) {}
            mpv = null;
        }
        mpvInitialized = false;
        hasActiveSession = false;
        activeIsVaultItem = false;
        activePlayPath = null;
        activeKeyPath = null;
        activeExternalCues = null;
        externalSubtitleName = null;
        usingExternalSubtitle = false;
        hwdecCurrent = null;
        lastAppliedAf = "";
        lastAppliedVo = "gpu";
        lastPosMs = 0L;
        cleanupTempFiles();
    }

    public void stopAndReleaseAll(@Nullable Context context) {
        if (context != null) {
            savePositionIfPossible(context);
            NexaPlaybackService.stopService(context);
            abandonAudioFocusCompat(context);
            focusListener = null;
            audioFocusRequestObj = null;
        }
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); } catch (Exception ignored) {}
            mediaSession = null;
        }
        stopAndReleasePlayerOnly();
        bgServiceActive = false;
    }
}
