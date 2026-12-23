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
import android.os.SystemClock;
import android.provider.MediaStore;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import is.xyz.mpv.MPV;
import is.xyz.mpv.MPVNode;
import is.xyz.mpv.Utils;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Single-engine playback holder powered by mpv-android-lib (io.github.abdallahmehiz).
 * Configured with Neo-X GPU/OpenGL ES rendering, MediaCodec HW + FFmpeg SW fallback,
 * fast keyframe/exact seeking, zero startup click/pop sound, and Private Vault FDs.
 */
public final class NexaPlaybackEngineHolder {

    public interface AttachedPlayerCallbacks {
        void onServicePlayPause();
        void onServiceNext();
        void onServicePrev();
        void onServiceCloseRequested();
        void onServiceSleepTimerExpired(boolean closePlayer);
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

    private static final Object ASSETS_LOCK = new Object();
    private static boolean assetsCopied = false;

    private NexaPlaybackEngineHolder() {}

    public final Object mpvLock = new Object();

    public static void prewarmAssets(@NonNull Context context) {
        Context appCtx = context.getApplicationContext();
        synchronized (ASSETS_LOCK) {
            if (assetsCopied) return;
            try {
                Utils.INSTANCE.copyAssets(appCtx);
                assetsCopied = true;
            } catch (Throwable ignored) {}
        }
    }

    public static void prewarmAssetsAsync(@NonNull Context context) {
        synchronized (ASSETS_LOCK) {
            if (assetsCopied) return;
        }
        final Context appCtx = context.getApplicationContext();
        Thread t = new Thread(() -> prewarmAssets(appCtx), "zynk-mpv-assets");
        t.setDaemon(true);
        t.start();
    }

    @Nullable public volatile MPV mpv;
    public volatile boolean mpvInitialized = false;
    public volatile boolean surfaceAttached = false;

    @Nullable public MediaSession mediaSession;
    @Nullable public AudioManager.OnAudioFocusChangeListener focusListener;
    @Nullable public Object audioFocusRequestObj;

    public volatile boolean bgServiceActive = false;
    public volatile boolean activityInForeground = false;
    public volatile boolean hasActiveSession = false;
    public volatile boolean hasAudioFocus = false;
    public volatile boolean isPausedByUser = false;
    public volatile boolean isMuted = false;
    public volatile boolean isEnded = false;
    public volatile boolean pendingResumeApplied = true;
    public volatile boolean loadingMediaInFlight = false;
    public volatile boolean internalPauseForTransition = false;

    @Nullable public String activePlayPath;
    @Nullable public String activeKeyPath;
    @Nullable public String activeTitle;
    @Nullable public String activeFolderName;

    public int volumeBoost = 100;
    public int eqPresetIndex = 0;
    public int activeDecoder = MediaProbeHelper.DECODER_HW;
    public int repeatMode = 0;
    public int ratioMode = 0;
    public int videoRotationDeg = 0;
    public boolean isMirrored = false;
    public boolean isNightMode = false;
    public float zoomScale = 1.0f;
    public float panX = 0f;
    public float panY = 0f;
    public float currentSpeed = 1.0f;
    public long audioDelayMs = 0L;
    public long subDelayMs = 0L;
    public int subSpeedPercent = 100;
    public long abStartMs = -1L;
    public long abEndMs = -1L;
    public volatile long totalLen = 0L;
    public volatile long lastPosMs = 0L;
    public int videoWidth = 0;
    public int videoHeight = 0;
    public float pixelRatio = 1.0f;
    @Nullable public String hwdecCurrent;
    public boolean usingExternalSubtitle = false;
    @Nullable public String externalSubtitleName;
    @Nullable public List<SubtitleCueParser.Cue> activeExternalCues;
    @Nullable public String activeExternalAudioPath;
    @Nullable private String pendingHeadlessExternalAudioPath;

    public volatile boolean activeIsVaultItem = false;
    public volatile long activeVaultSessionGen = -1L;
    @Nullable public ParcelFileDescriptor activeVaultPfd;
    @Nullable public ParcelFileDescriptor activeContentPfd;
    @Nullable public File tempSubFile;
    @Nullable public File tempAudioFile;
    @Nullable public File tempIntentVideoFile;

    @Nullable public AttachedPlayerCallbacks attachedCallbacks;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    @Nullable private Context appContext;
    private volatile boolean headlessMode = false;
    @Nullable private MPV.EventObserver headlessObserver;
    private long sleepDeadlineElapsedMs = 0L;
    private boolean sleepAtEnd = false;
    private boolean sleepAtQueueEnd = false;
    private final Runnable sleepTimerRun = this::handleSleepTimerExpired;

    public String lastAppliedAf = "";
    public String lastAppliedVo = "null";
    public boolean vidDisabledForDetach = false;
    @Nullable public String savedVidBeforeDetach = null;
    @Nullable public Boolean lastAppliedHdrToneMapping;
    public int lastAppliedAudioBufferMode = -1;
    public int lastAppliedCacheProfileMode = -1;

    public static String mpvAudioOutputValue(int audioOutMode) {
        return MpvPlaybackConfig.mpvAudioOutputValue(audioOutMode);
    }

    @Nullable
    public String refreshHwdecCurrent() {
        MPV instance = mpv;
        if (instance == null || !mpvInitialized) return hwdecCurrent;
        synchronized (mpvLock) {
            if (instance != mpv || !mpvInitialized || !instance.isInitialized()) return hwdecCurrent;
            try {
                String live = instance.getPropertyString("hwdec-current");
                if (live != null) {
                    hwdecCurrent = live;
                }
            } catch (Throwable ignored) {}
        }
        return hwdecCurrent;
    }

    @Nullable
    public MPV ensureMpv(@NonNull Context context, @NonNull PrefsManager prefs) {
        appContext = context.getApplicationContext();
        synchronized (mpvLock) {
            if (mpv != null && mpvInitialized) {
                return mpv;
            }
            try {
                prewarmAssets(appContext);
                String configDir = MpvPlaybackConfig.ensureMpvConfigDir(appContext);
                String cacheDir = MpvPlaybackConfig.ensureShaderCacheDir(appContext);
                MPV instance = new MPV(appContext, configDir, cacheDir);
                Map<String, String> options = MpvPlaybackConfig.buildOptions(appContext, prefs);
                for (Map.Entry<String, String> entry : options.entrySet()) {
                    instance.setOptionString(entry.getKey(), entry.getValue());
                }

                // Observe core properties once for the lifetime of the mpv instance
                instance.observeProperty("time-pos", MPV.mpvFormat.MPV_FORMAT_DOUBLE);
                instance.observeProperty("duration", MPV.mpvFormat.MPV_FORMAT_DOUBLE);
                instance.observeProperty("pause", MPV.mpvFormat.MPV_FORMAT_FLAG);
                instance.observeProperty("eof-reached", MPV.mpvFormat.MPV_FORMAT_FLAG);
                instance.observeProperty("hwdec-current", MPV.mpvFormat.MPV_FORMAT_STRING);
                instance.observeProperty("sub-text", MPV.mpvFormat.MPV_FORMAT_STRING);
                instance.observeProperty("video-params/w", MPV.mpvFormat.MPV_FORMAT_INT64);
                instance.observeProperty("video-params/h", MPV.mpvFormat.MPV_FORMAT_INT64);
                instance.observeProperty("video-params/par", MPV.mpvFormat.MPV_FORMAT_DOUBLE);
                instance.observeProperty("track-list/count", MPV.mpvFormat.MPV_FORMAT_INT64);

                mpv = instance;
                mpvInitialized = instance.isInitialized();
                surfaceAttached = false;
                lastAppliedVo = "null";
                vidDisabledForDetach = false;
                savedVidBeforeDetach = null;
                lastAppliedHdrToneMapping = prefs.isHdrToneMappingEnabled();
                lastAppliedAudioBufferMode = prefs.getAudioBufferMode();
                lastAppliedCacheProfileMode = prefs.getCacheProfileMode();
                return mpvInitialized ? instance : null;
            } catch (Throwable t) {
                mpv = null;
                mpvInitialized = false;
                surfaceAttached = false;
                lastAppliedVo = "null";
                return null;
            }
        }
    }

    public void applyRuntimeHdrAndAudioOptions(@Nullable PrefsManager prefs) {
        applyRuntimeHdrAndAudioOptions(appContext, prefs);
    }

    public void applyRuntimeHdrAndAudioOptions(@Nullable Context context, @Nullable PrefsManager prefs) {
        MPV instance = mpv;
        if (instance == null || !mpvInitialized || prefs == null) return;
        synchronized (mpvLock) {
            if (instance != mpv || !mpvInitialized || !instance.isInitialized()) return;
            try {
                boolean wantHdr = prefs.isHdrToneMappingEnabled();
                if (lastAppliedHdrToneMapping == null || lastAppliedHdrToneMapping != wantHdr) {
                    Map<String, String> hdrOpts = MpvPlaybackConfig.buildHdrToneMappingOptions(wantHdr);
                    for (Map.Entry<String, String> e : hdrOpts.entrySet()) {
                        instance.setPropertyString(e.getKey(), e.getValue());
                    }
                    lastAppliedHdrToneMapping = wantHdr;
                }
                int wantBufMode = prefs.getAudioBufferMode();
                if (lastAppliedAudioBufferMode != wantBufMode) {
                    instance.setPropertyString("audio-buffer", MpvPlaybackConfig.mpvAudioBufferValue(wantBufMode));
                    lastAppliedAudioBufferMode = wantBufMode;
                }
                int wantCacheMode = prefs.getCacheProfileMode();
                if (lastAppliedCacheProfileMode != wantCacheMode) {
                    MpvPlaybackConfig.CacheProfile cp = MpvPlaybackConfig.resolveCacheProfile(
                            context != null ? context : appContext, wantCacheMode);
                    instance.setPropertyString("demuxer-readahead-secs", String.valueOf(cp.demuxerReadaheadSecs));
                    instance.setPropertyString("demuxer-max-bytes", String.valueOf(cp.demuxerMaxBytes));
                    instance.setPropertyString("demuxer-max-back-bytes", String.valueOf(cp.demuxerMaxBackBytes));
                    lastAppliedCacheProfileMode = wantCacheMode;
                }
            } catch (Throwable ignored) {}
        }
    }

    public static List<MpvTrack> parseTrackList(@Nullable MPV instance, @Nullable String wantType) {
        ArrayList<MpvTrack> out = new ArrayList<>();
        if (instance == null || !instance.isInitialized()) return out;
        try {
            String json;
            synchronized (INSTANCE.mpvLock) {
                json = instance.getPropertyString("track-list");
            }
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
        MPV instance = mpv;
        if (instance == null) return;
        synchronized (mpvLock) {
            if (instance != mpv) return;
            if (headlessObserver != null) {
                try { instance.removeObserver(headlessObserver); } catch (Throwable ignored) {}
            }
            if (enabled && (attachedCallbacks == null || !activityInForeground)) {
                if (headlessObserver == null) {
                    headlessObserver = new MPV.EventObserver() {
                        @Override public void eventProperty(@NonNull String property) {}

                        @Override public void eventProperty(@NonNull String property, long value) {}

                        @Override public void eventProperty(@NonNull String property, @NonNull String value) {}

                        @Override public void eventProperty(@NonNull String property, @NonNull MPVNode value) {}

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
                                    if (value && (internalPauseForTransition || loadingMediaInFlight)) {
                                        return;
                                    }
                                    if (!value) {
                                        internalPauseForTransition = false;
                                    }
                                    isPausedByUser = value;
                                    updateSessionState(value ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING);
                                    if (appContext != null) NexaPlaybackService.updateIfRunning(appContext);
                                } else if ("eof-reached".equals(property) && value && !isEnded) {
                                    isEnded = true;
                                    handleHeadlessPlaybackEnded();
                                }
                            });
                        }

                        @Override public void event(int eventId, @Nullable MPVNode data) {
                            if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) {
                                mainHandler.post(() -> {
                                    loadingMediaInFlight = false;
                                    pendingResumeApplied = true;
                                    internalPauseForTransition = false;
                                    applyHeadlessAudioTrackOnLoad();
                                });
                                return;
                            }
                            if (eventId != MPV.mpvEvent.MPV_EVENT_END_FILE) return;
                            MpvPlaybackConfig.EndFileInfo info = MpvPlaybackConfig.parseEndFileEvent(data);
                            if (!info.isError || !headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                            mainHandler.post(() -> {
                                if (!headlessMode || (attachedCallbacks != null && activityInForeground)) return;
                                loadingMediaInFlight = false;
                                pendingResumeApplied = true;
                                internalPauseForTransition = false;
                                isPausedByUser = true;
                                updateSessionState(PlaybackState.STATE_ERROR);
                                if (appContext != null) NexaPlaybackService.updateIfRunning(appContext);
                            });
                        }
                    };
                }
                try { instance.addObserver(headlessObserver); } catch (Throwable ignored) {}
            }
        }
    }

    public void applyAudioFilter(@Nullable PrefsManager prefs) {
        MPV instance = mpv;
        if (instance == null || !mpvInitialized || prefs == null) return;
        synchronized (mpvLock) {
            if (instance != mpv || !mpvInitialized || !instance.isInitialized()) return;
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
        if (sleepAtEnd) {
            sleepAtEnd = false;
            isEnded = true;
            handleSleepTimerExpired();
            return;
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
        } else if (sleepAtQueueEnd) {
            sleepAtQueueEnd = false;
            isEnded = true;
            handleSleepTimerExpired();
        } else {
            isEnded = true;
            isPausedByUser = true;
            updateSessionState(PlaybackState.STATE_STOPPED);
            NexaPlaybackService.updateIfRunning(ctx);
        }
    }

    public void scheduleSleepTimer(@Nullable Context context, long delayMs, boolean atEndOfVideo, boolean atEndOfQueue) {
        if (context != null) appContext = context.getApplicationContext();
        mainHandler.removeCallbacks(sleepTimerRun);
        sleepAtEnd = atEndOfVideo;
        sleepAtQueueEnd = atEndOfQueue;
        if (!atEndOfVideo && !atEndOfQueue && delayMs > 0L) {
            sleepDeadlineElapsedMs = SystemClock.elapsedRealtime() + delayMs;
            mainHandler.postDelayed(sleepTimerRun, delayMs);
        } else {
            sleepDeadlineElapsedMs = 0L;
        }
    }

    public void cancelSleepTimer() {
        mainHandler.removeCallbacks(sleepTimerRun);
        sleepDeadlineElapsedMs = 0L;
        sleepAtEnd = false;
        sleepAtQueueEnd = false;
    }

    public long getSleepTimerRemainingMs() {
        if (sleepDeadlineElapsedMs <= 0L) return 0L;
        return Math.max(0L, sleepDeadlineElapsedMs - SystemClock.elapsedRealtime());
    }

    public boolean isSleepAtEnd() { return sleepAtEnd; }

    public boolean isSleepAtQueueEnd() { return sleepAtQueueEnd; }

    private void handleSleepTimerExpired() {
        mainHandler.removeCallbacks(sleepTimerRun);
        sleepDeadlineElapsedMs = 0L;
        sleepAtEnd = false;
        sleepAtQueueEnd = false;
        Context ctx = appContext;
        boolean closePlayer = ctx != null && new PrefsManager(ctx.getApplicationContext()).getSleepTimerAction() == 1;
        AttachedPlayerCallbacks cb = attachedCallbacks;
        if (cb != null) {
            cb.onServiceSleepTimerExpired(closePlayer);
            return;
        }
        MPV instance = mpv;
        if (instance != null && mpvInitialized) {
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
        }
        isPausedByUser = true;
        abandonAudioFocusCompat(ctx);
        savePositionIfPossible(ctx);
        updateSessionState(PlaybackState.STATE_PAUSED);
        if (ctx != null) {
            NexaPlaybackService.updateIfRunning(ctx);
            if (closePlayer) {
                stopAndReleaseAll(ctx);
            }
        }
    }

    private void applyHeadlessAudioTrackOnLoad() {
        MPV instance = mpv;
        Context ctx = appContext;
        if (instance == null || !mpvInitialized || ctx == null) return;
        String extPath = pendingHeadlessExternalAudioPath;
        pendingHeadlessExternalAudioPath = null;
        if (extPath != null && !extPath.isEmpty()) {
            File extFile = new File(extPath);
            if (extFile.exists() && extFile.canRead()) {
                synchronized (mpvLock) {
                    if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                        try {
                            instance.command(new String[]{"audio-add", extPath, "select"});
                            activeExternalAudioPath = extPath;
                            return;
                        } catch (Throwable ignored) {}
                    }
                }
            }
        }
        PrefsManager pm = new PrefsManager(ctx.getApplicationContext());
        String savedAud = (!activeIsVaultItem && activeKeyPath != null) ? pm.getSavedAudioTrackSpec(activeKeyPath) : null;
        List<MpvTrack> audioTracks = parseTrackList(instance, "audio");
        if ("DISABLE".equals(savedAud)) {
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try { instance.setPropertyString("aid", "no"); } catch (Throwable ignored) {}
                }
            }
            return;
        }
        if (savedAud != null && !savedAud.isEmpty() && !savedAud.startsWith("EXT_FILE:")) {
            String[] parts = savedAud.split("\\|", -1);
            int wantId = -1;
            String wantName = parts.length >= 3 ? parts[2].trim().toLowerCase(Locale.US) : "";
            if (savedAud.startsWith("MPV|") && parts.length >= 2) {
                try { wantId = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
            }
            int matchId = -1;
            for (MpvTrack t : audioTracks) {
                if (!wantName.isEmpty() && t.displayLabel().trim().toLowerCase(Locale.US).equals(wantName)) {
                    matchId = t.id;
                    break;
                }
            }
            if (matchId < 0 && wantId >= 0) {
                for (MpvTrack t : audioTracks) {
                    if (t.id == wantId) { matchId = t.id; break; }
                }
            }
            if (matchId >= 0) {
                synchronized (mpvLock) {
                    if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                        try { instance.setPropertyInt("aid", matchId); } catch (Throwable ignored) {}
                    }
                }
            }
            return;
        }
        String alang = pm.getPreferredAudioLang().trim().toLowerCase(Locale.US);
        if (!alang.isEmpty()) {
            for (MpvTrack t : audioTracks) {
                if ((t.lang.toLowerCase(Locale.US).contains(alang)
                        || t.title.toLowerCase(Locale.US).contains(alang)) && !t.selected) {
                    synchronized (mpvLock) {
                        if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                            try { instance.setPropertyInt("aid", t.id); } catch (Throwable ignored) {}
                        }
                    }
                    break;
                }
            }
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
        if (!hasActiveSession || isEnded || keyPath == null || activeKeyPath == null) return false;
        return keyPath.equals(activeKeyPath) && mpv != null && mpvInitialized;
    }

    public boolean isPlaybackRunning() {
        MPV instance = mpv;
        if (instance == null || !mpvInitialized) return false;
        synchronized (mpvLock) {
            if (instance != mpv || !mpvInitialized || !instance.isInitialized()) return false;
            try {
                Boolean paused = instance.getPropertyBoolean("pause");
                Boolean eof = instance.getPropertyBoolean("eof-reached");
                return Boolean.FALSE.equals(paused) && !Boolean.TRUE.equals(eof);
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    public long getCurrentPositionMs() {
        MPV instance = mpv;
        if (instance != null && mpvInitialized) {
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try {
                        Double pos = instance.getPropertyDouble("time-pos");
                        if (pos != null && !pos.isNaN() && pos >= 0.0) {
                            lastPosMs = Math.round(pos * 1000.0);
                            return lastPosMs;
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        return Math.max(0L, lastPosMs);
    }

    public long getTotalDurationMs() {
        MPV instance = mpv;
        if (instance != null && mpvInitialized) {
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try {
                        Double d = instance.getPropertyDouble("duration");
                        if (d != null && !d.isNaN() && d > 0.0) {
                            totalLen = Math.round(d * 1000.0);
                            return totalLen;
                        }
                    } catch (Throwable ignored) {}
                }
            }
        }
        return Math.max(0L, totalLen);
    }

    public void savePositionIfPossible(Context context) {
        if (context == null || activeKeyPath == null || activeIsVaultItem) return;
        VideoItem item = getCurrentPlaylistItem();
        if (item != null && item.isVaultItem) return;
        if (loadingMediaInFlight || !pendingResumeApplied) return;
        PrefsManager pm = new PrefsManager(context.getApplicationContext());
        if (isEnded) {
            pm.savePosition(activeKeyPath, 0L);
            pm.setCompleted(activeKeyPath, true);
            return;
        }
        long pos = getCurrentPositionMs();
        long dur = getTotalDurationMs();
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
        MPV instance = mpv;
        if (instance == null || !mpvInitialized) return;
        if (isPlaybackRunning()) {
            isPausedByUser = true;
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
            abandonAudioFocusCompat(context);
            updateSessionState(PlaybackState.STATE_PAUSED);
        } else {
            boolean wasEnded = isEnded;
            isPausedByUser = false;
            isEnded = false;
            syncHeadlessAudioFocus(context, true);
            synchronized (mpvLock) {
                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                    try {
                        if (wasEnded) {
                            instance.command(new String[]{"seek", "0", "absolute+exact"});
                        }
                        instance.setPropertyDouble("volume", isMuted ? 0.0 : volumeBoost);
                        instance.setPropertyBoolean("pause", false);
                    } catch (Throwable ignored) {}
                }
            }
            updateSessionState(PlaybackState.STATE_PLAYING);
        }
        savePositionIfPossible(context);
        NexaPlaybackService.updateIfRunning(context);
    }

    public void pauseForNoisyAudio(@Nullable Context context) {
        if (context != null) appContext = context.getApplicationContext();
        MPV instance = mpv;
        if (instance == null || !mpvInitialized) return;
        if (!isPlaybackRunning()) return;
        isPausedByUser = true;
        synchronized (mpvLock) {
            if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
            }
        }
        if (context != null) {
            abandonAudioFocusCompat(context);
            savePositionIfPossible(context);
            NexaPlaybackService.updateIfRunning(context);
        }
        updateSessionState(PlaybackState.STATE_PAUSED);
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
        MPV instance = ensureMpv(appContext, pm);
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
        activeExternalCues = null;
        externalSubtitleName = null;
        usingExternalSubtitle = false;
        activeExternalAudioPath = null;
        pendingHeadlessExternalAudioPath = null;
        abStartMs = -1L;
        abEndMs = -1L;
        panX = 0f;
        panY = 0f;
        totalLen = Math.max(0L, item.duration);
        lastPosMs = 0L;
        isPausedByUser = false;
        isEnded = false;
        PlaylistHolder.lastPlayedPath = item.path;

        if (!isVault && keyPath != null) {
            String savedAud = pm.getSavedAudioTrackSpec(keyPath);
            if (savedAud != null && savedAud.startsWith("EXT_FILE:")) {
                String path = savedAud.substring("EXT_FILE:".length());
                File af = new File(path);
                if (af.exists() && af.canRead()) {
                    pendingHeadlessExternalAudioPath = af.getAbsolutePath();
                }
            }
        }

        long startPos = 0L;
        if (!isVault) {
            pm.addHistory(item.path, item.title);
            pm.markWatched(item.path);
            if (pm.getResumeBehavior() == PrefsManager.RESUME_ALWAYS) {
                startPos = PrefsManager.computeResumeBackstepMs(pm.getPosition(item.path), item.duration);
            }
        }
        loadingMediaInFlight = true;
        internalPauseForTransition = true;
        pendingResumeApplied = (startPos <= 0L);
        if (startPos > 0L) {
            lastPosMs = startPos;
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
            synchronized (mpvLock) {
                instance.setPropertyDouble("speed", currentSpeed);
                instance.setPropertyDouble("volume", isMuted ? 0.0 : volumeBoost);
                instance.setPropertyBoolean("audio-pitch-correction", pm.isPitchPreserveSpeed());
                applyAudioFilter(pm);
                String startOpt = (startPos > 500L) ? String.format(Locale.US, "%.2f", startPos / 1000.0) : "none";
                instance.setPropertyString("start", startOpt);
                instance.command(new String[]{"loadfile", loadTarget, "replace"});
                instance.setPropertyBoolean("pause", false);
            }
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
                        MPV instance = mpv;
                        if (instance != null && mpvInitialized) {
                            synchronized (mpvLock) {
                                if (instance == mpv && mpvInitialized && instance.isInitialized()) {
                                    try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                                }
                            }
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
        cancelSleepTimer();
        mainHandler.removeCallbacksAndMessages(null);
        MPV instance;
        MPV.EventObserver obs;
        boolean wasSurfaceAttached;
        synchronized (mpvLock) {
            instance = mpv;
            obs = headlessObserver;
            wasSurfaceAttached = surfaceAttached;
            mpv = null;
            mpvInitialized = false;
            surfaceAttached = false;
            vidDisabledForDetach = false;
            savedVidBeforeDetach = null;
            lastAppliedVo = "null";
            if (instance != null) {
                if (obs != null) {
                    try { instance.removeObserver(obs); } catch (Throwable ignored) {}
                }
                if (instance.isInitialized()) {
                    try { instance.command(new String[]{"stop"}); } catch (Throwable ignored) {}
                    if (wasSurfaceAttached) {
                        try {
                            instance.setPropertyString("vo", "null");
                            instance.setPropertyString("force-window", "no");
                            instance.detachSurface();
                        } catch (Throwable ignored) {}
                    }
                }
            }
        }
        // Destroy native mpv strictly outside mpvLock to prevent event-thread deadlock
        if (instance != null) {
            try { instance.close(); } catch (Throwable ignored) {}
        }
        hasActiveSession = false;
        activeIsVaultItem = false;
        activeVaultSessionGen = -1L;
        isPausedByUser = false;
        isEnded = false;
        isNightMode = false;
        abStartMs = -1L;
        abEndMs = -1L;
        panX = 0f;
        panY = 0f;
        pendingResumeApplied = true;
        loadingMediaInFlight = false;
        internalPauseForTransition = false;
        totalLen = 0L;
        activeTitle = null;
        activeFolderName = null;
        activePlayPath = null;
        activeKeyPath = null;
        activeExternalCues = null;
        externalSubtitleName = null;
        usingExternalSubtitle = false;
        activeExternalAudioPath = null;
        pendingHeadlessExternalAudioPath = null;
        hwdecCurrent = null;
        lastAppliedAf = "";
        lastAppliedVo = "null";
        lastAppliedHdrToneMapping = null;
        lastAppliedAudioBufferMode = -1;
        lastAppliedCacheProfileMode = -1;
        lastPosMs = 0L;
        cleanupTempFiles();
    }

    public void releaseMediaSessionAndFocus(@Nullable Context context) {
        if (context != null) {
            abandonAudioFocusCompat(context);
        }
        focusListener = null;
        audioFocusRequestObj = null;
        if (mediaSession != null) {
            try { mediaSession.setActive(false); mediaSession.release(); } catch (Exception ignored) {}
            mediaSession = null;
        }
    }

    public void stopAndReleaseAll(@Nullable Context context) {
        if (context != null) {
            savePositionIfPossible(context);
            NexaPlaybackService.stopService(context);
        }
        releaseMediaSessionAndFocus(context);
        stopAndReleasePlayerOnly();
        bgServiceActive = false;
    }
}
