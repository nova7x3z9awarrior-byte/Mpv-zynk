package com.nexaplay.video;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.Dialog;
import android.app.PictureInPictureParams;
import android.content.BroadcastReceiver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import is.xyz.mpv.MPV;
import is.xyz.mpv.MPVNode;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single-engine video player powered by mpv-android-lib (io.github.abdallahmehiz).
 * Preserves all existing UI, gestures, subtitle customizations, audio controls,
 * PiP, background playback, and Private Vault encrypted FD streaming.
 */
public class PlayerActivity extends AppCompatActivity implements PlayerOverlayHelper.Host, PlayerSleepBookmarkHelper.Host {

    private static final String ACTION_PIP_CONTROL = "com.nexaplay.video.PIP_CONTROL";
    private static final String EXTRA_PIP_CMD = "pip_cmd";
    private static final int PIP_CMD_PLAY_PAUSE = 1;
    private static final int PIP_CMD_PREV = 2;
    private static final int PIP_CMD_NEXT = 3;
    private static final int REQ_POST_NOTIF_BG = 501;
    private static final int REQ_WRITE_SCREENSHOT = 502;
    private static final long DRAG_SEEK_THROTTLE_MS = 85L;
    private static final long HW_FALLBACK_WATCHDOG_MS = 5500L;
    private static final long DEFAULT_ANTI_POP_RAMP_MS = 40L;
    private static final long PAUSE_FADE_OUT_MS = 35L;
    private static final long SEEK_RESUME_FADE_MS = 40L;
    private static final long AUTO_SAVE_INTERVAL_MS = 5000L;

    // Single mpv-android-lib engine
    @Nullable private MPV mpv;
    private boolean mpvObserverAttached = false;
    private boolean surfaceCreated = false;
    private int surfaceWidth = 0;
    private int surfaceHeight = 0;
    private boolean pendingResumeOnSurfaceAttach = false;
    @Nullable private Surface lastAttachedSurface = null;
    @Nullable private ValueAnimator volumeRampAnimator = null;
    private float currentAppliedVolume = 0f;
    private boolean pauseFadePending = false;
    private boolean filtersWereDefault = true;

    // Views
    private FrameLayout videoStageContainer;
    private SurfaceView mpvSurfaceView;
    private View touchOverlay;
    private PrefsManager prefs;
    private VaultManager vaultManager;

    private RelativeLayout controlsOverlay, lockOverlay, topActionsRow, bottomTransportRow;
    private LinearLayout topArea, topTitleRow, topLeftActionsGroup, topRightActionsGroup, topHudPill, seekHudContainer, floatingActionsRow, centerTransportGroup, timeRow;
    private LinearLayout btnStartOver, btnStartOverMain, bottomControls, btnFloatSpeed;
    private FrameLayout seekBarRow;
    @Nullable private View btnDecoderBadgeWrap;
    private View nightOverlay;
    private SubtitleOverlayView subtitleOverlay;
    private TextView tvPlayerTitle, tvDecoderBadge, tvSpeedLabel, tvCurrentTime, tvRemainingTime, tvGestureHud, tvFastBadge, tvAbBadge;
    private TextView tvTopHudPercent, tvSeekTarget, tvSeekDelta, tvLeftSeekHud, tvRightSeekHud, tvResumeFromTime;
    private ImageView btnPlayPause, btnLockScreen, btnUnlock, ivTopHudIcon, ivStartOverRefresh;
    private ImageView btnPrevVideo, btnNextVideo, btnFullscreen;
    private ImageView btnPlayerBack, btnPlayerQueue, btnScreenshot, btnPlayerMute, btnPlayerRotate;
    private ImageView btnFloatAudio, btnFloatSub, btnFloatBgPlay, btnFloatPip, ivFloatSpeedIcon, btnFloatTools;
    private ImageView btnResumeSettings, btnDismissStartOver;
    private SeekBar seekBar;

    // Playback & UI state
    private boolean isLocked = false, kidsLock = false, isBgPlay = false, isNightMode = false, isMirrored = false;
    private boolean isMuted = false, isDraggingSeek = false, isSwipeSeeking = false, isLongPressing = false;
    private volatile boolean pendingResumeApplied = false;
    private boolean launchedFromResume = false;
    private boolean isModalOpen = false, hasStartedPlayback = false;
    private boolean resumeSeekPending = false, startOverAvailable = false;
    private boolean voutReceived = false, fallbackAttempted = false, autoLangApplied = false;
    private volatile boolean isPausedByUser = false;
    private boolean videoDisplayEnabled = true, shortcutsEnabled = true;
    private boolean pausedByTransientFocus = false;
    private volatile boolean isEnded = false;
    private boolean hasAudioFocus = false;
    private boolean leftToBackground = false, resumeAfterBackground = false, pendingPausedFrameRefresh = false;
    private boolean wasInPipMode = false, pendingPipExitCheck = false, detachedToBgService = false;
    private boolean pipSessionActive = false, showControlsAfterPipExpand = false;
    private boolean hudControlsShowing = false;
    private boolean wasBgPlayBeforePip = false;
    private boolean bgNotifPromptedThisLaunch = false;
    private boolean activeSubIsBitmap = false;
    private boolean activeSubIsMpvExternal = false;
    private boolean audioMutedForStartupRamp = false;
    private boolean startupRampTriggered = false;
    private boolean startArgPassedInLoadfile = false;
    private boolean mpvMediaEndedSent = false;
    private boolean triedMediaStoreUriFallback = false;
    private long lastAppliedAudioDelayMs = 0L;
    private long lastAppliedSubDelayMs = 0L;
    private int lastAppliedSubSpeedPercent = 100;
    @Nullable private String lastAppliedHwdec = null;
    @Nullable private String lastAppliedVf = null;
    @Nullable private String lastAppliedAspectOverride = null;
    @Nullable private Boolean lastAppliedKeepAspect = null;
    private double lastAppliedPanscan = Double.NaN;
    private double lastAppliedVideoZoom = Double.NaN;
    private double lastAppliedPanX = Double.NaN;
    private double lastAppliedPanY = Double.NaN;
    private int lastAppliedVideoRotate = -1;
    private boolean lastAppliedSubVisibility = false;
    @Nullable private String lastAppliedSubCodepage = null;
    @Nullable private String lastAppliedSubFont = null;
    @Nullable private Boolean lastAppliedPitchCorrection = null;
    private double lastAppliedSpeed = Double.NaN;
    private boolean swPerfTuningApplied = false;
    @Nullable private Boolean lastAppliedSwPerfTuning = null;
    private boolean hudPreviewActive = false;
    private boolean startOverPreviewTempShown = false;
    private int lastAppliedAccentColor = 0;
    private int lastBadgeDecoderMode = -1;
    private int lastBadgeAccent = 0;
    private int lastHudObstacleTopPx = -1;
    private int lastStageHeightPx = 0;
    private final int[] tmpLocA = new int[2];
    private final int[] tmpLocB = new int[2];
    private boolean hasAdjustedBrightnessThisSession = false;
    private float lastGestureBrightness = -1f;
    private long lastDisplayedPosSec = -1L;
    private int activeMpvSubId = -1;
    private int activeExternalMpvSubId = -1;
    private String lastMpvSourceType = "file";
    private String currentMpvSubText = "";
    private int videoWidth = 0, videoHeight = 0;
    private float pixelRatio = 1.0f;
    private volatile String activePlayPath = null;
    private volatile String activeKeyPath = null;
    @Nullable private String lastPlaybackErrorMsg = null;
    private int lastPlaybackErrorCode = 0;
    private final ArrayList<WeakReference<Dialog>> activeDialogs = new ArrayList<>();
    private android.animation.ObjectAnimator startOverAlphaAnim = null, startOverTransYAnim = null;
    private int modalToken = 0, lastTopInset = 0, lastBottomInset = 0, lastLeftInset = 0, lastRightInset = 0;
    private volatile long pendingResumeMs = 0;
    private long audioDelayMs = 0, subDelayMs = 0;
    private volatile long totalLen = 0;
    private volatile long lastKnownPosMs = 0L;
    private long lastAutoSaveElapsedMs = 0L;
    private long abStartMs = -1L, abEndMs = -1L;
    private long lastSwitchAtMs = 0, dblTapAccumMs = 0, dblTapExpireAt = 0;
    private long lastDragSeekDispatchMs = 0L;
    private int dblTapDir = 0, playbackSeq = 0, subSpeedPercent = 100;
    private int decoderMode = MediaProbeHelper.DECODER_HW;
    private int activeDecoder = MediaProbeHelper.DECODER_HW;
    private int activeEngineSlot = MediaProbeHelper.SLOT_MPV_HW;
    private int triedDecoderSlotsMask = 0;
    private int repeatMode = 0, ratioMode = 0, volumeBoost = 100, eqPresetIndex = 0, videoRotationDeg = 0;
    private float zoomScale = 1.0f, panX = 0f, panY = 0f, currentSpeed = 1.0f;
    private VideoItem activeVaultItem = null;
    private MediaProbeHelper.ProbeInfo currentProbe = null;
    private List<SubtitleCueParser.Cue> activeExternalCues = null;
    private String externalSubtitleName = null;
    private boolean usingExternalSubtitle = false;
    @Nullable private List<SubtitleCueParser.Cue> lastPickedExternalSubCues = null;
    @Nullable private File lastPickedExternalSubFile = null;
    private boolean lastPickedExternalIsLibass = false;
    @Nullable private String lastPickedExternalSubSpec = null;
    private PreloadedSubtitles lastPreloadedSubs = null;
    @Nullable private String pendingExternalAudioPath = null;
    @Nullable private String activeExternalAudioPath = null;
    @Nullable private File pendingExternalSubFile = null;
    @Nullable private String pendingExternalSubName = null;
    private int lastAppliedAoMode = -1;
    @Nullable private Boolean lastAppliedSwAudioDecoder = null;
    private volatile boolean loadingMediaInFlight = false;
    private volatile boolean internalPauseForTransition = false;
    private volatile boolean expectingUnpause = false;
    private long expectingUnpauseUntilMs = 0L;
    private final ArrayList<ParcelFileDescriptor> pendingClosePfds = new ArrayList<>();
    @Nullable private View playerSecurityShield;
    private boolean securityGateBlocking = false;
    private boolean securityPromptShowing = false;
    private boolean pendingPlayAfterGate = false;
    private boolean pendingAttachAfterGate = false;
    private boolean suppressBgDetachForPicker = false;

    static boolean shouldApplyPauseEvent(
            boolean value,
            boolean isPausedByUser,
            boolean pendingPausedFrameRefresh,
            boolean internalPauseForTransition,
            boolean pendingResumeOnSurfaceAttach,
            boolean expectingUnpause,
            boolean loadingMediaInFlight,
            long nowElapsedMs,
            long expectingUnpauseUntilMs) {
        if (pendingPausedFrameRefresh) return false;
        if (!value) return true;
        if (internalPauseForTransition || pendingResumeOnSurfaceAttach) return false;
        if (loadingMediaInFlight && !isPausedByUser) return false;
        if (expectingUnpause && !isPausedByUser && nowElapsedMs < expectingUnpauseUntilMs) return false;
        return true;
    }

    private static final class PreloadedSubtitles {
        final ArrayList<File> files;
        @Nullable final File primaryFile;
        @Nullable final List<SubtitleCueParser.Cue> primaryCues;

        PreloadedSubtitles(ArrayList<File> files, @Nullable File primaryFile, @Nullable List<SubtitleCueParser.Cue> primaryCues) {
            this.files = files;
            this.primaryFile = primaryFile;
            this.primaryCues = primaryCues;
        }
    }

    private static final class RestoreContext {
        final long posMs;
        final boolean autoPlay;
        final int ratioMode;
        final float zoomScale;
        final int rotationDeg;
        final boolean mirrored;
        final long audioDelayMs;
        final long subDelayMs;
        final boolean startOverAvailable;
        final int forcedDecoder;
        @Nullable final List<SubtitleCueParser.Cue> externalCues;
        @Nullable final String externalSubtitleName;
        final boolean usingExternalSubtitle;
        @Nullable final PreloadedSubtitles preloadedSubs;
        @Nullable final String pendingAudioPath;
        final int activeMpvSubId;
        final boolean activeSubIsBitmap;
        final boolean activeSubIsMpvExternal;
        final float panX;
        final float panY;

        RestoreContext(long posMs, boolean autoPlay, int ratioMode, float zoomScale, int rotationDeg,
                       boolean mirrored, long audioDelayMs, long subDelayMs, boolean startOverAvailable,
                       int forcedDecoder, @Nullable List<SubtitleCueParser.Cue> externalCues,
                       @Nullable String externalSubtitleName, boolean usingExternalSubtitle,
                       @Nullable PreloadedSubtitles preloadedSubs, @Nullable String pendingAudioPath) {
            this(posMs, autoPlay, ratioMode, zoomScale, rotationDeg, mirrored, audioDelayMs, subDelayMs,
                    startOverAvailable, forcedDecoder, externalCues, externalSubtitleName,
                    usingExternalSubtitle, preloadedSubs, pendingAudioPath, -1, false, false, 0f, 0f);
        }

        RestoreContext(long posMs, boolean autoPlay, int ratioMode, float zoomScale, int rotationDeg,
                       boolean mirrored, long audioDelayMs, long subDelayMs, boolean startOverAvailable,
                       int forcedDecoder, @Nullable List<SubtitleCueParser.Cue> externalCues,
                       @Nullable String externalSubtitleName, boolean usingExternalSubtitle,
                       @Nullable PreloadedSubtitles preloadedSubs, @Nullable String pendingAudioPath,
                       int activeMpvSubId, boolean activeSubIsBitmap, boolean activeSubIsMpvExternal,
                       float panX, float panY) {
            this.posMs = posMs;
            this.autoPlay = autoPlay;
            this.ratioMode = ratioMode;
            this.zoomScale = zoomScale;
            this.rotationDeg = rotationDeg;
            this.mirrored = mirrored;
            this.audioDelayMs = audioDelayMs;
            this.subDelayMs = subDelayMs;
            this.startOverAvailable = startOverAvailable;
            this.forcedDecoder = forcedDecoder;
            this.externalCues = externalCues;
            this.externalSubtitleName = externalSubtitleName;
            this.usingExternalSubtitle = usingExternalSubtitle;
            this.preloadedSubs = preloadedSubs;
            this.pendingAudioPath = pendingAudioPath;
            this.activeMpvSubId = activeMpvSubId;
            this.activeSubIsBitmap = activeSubIsBitmap;
            this.activeSubIsMpvExternal = activeSubIsMpvExternal;
            this.panX = panX;
            this.panY = panY;
        }
    }

    private AudioManager.OnAudioFocusChangeListener focusListener;
    @Nullable private AudioFocusRequest audioFocusRequestObj;
    private MediaSession mediaSession;
    private boolean noisyReceiverRegistered = false;
    private boolean pipReceiverRegistered = false;

    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent != null ? intent.getAction() : null)) {
                if (prefs != null && prefs.isPauseOnNoisy() && isPlaybackRunning()) {
                    pausePlayback();
                    showHud("Headphones disconnected — Paused");
                }
            }
        }
    };

    private final BroadcastReceiver pipControlReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent == null || !ACTION_PIP_CONTROL.equals(intent.getAction())) return;
            int cmd = intent.getIntExtra(EXTRA_PIP_CMD, 0);
            if (cmd == PIP_CMD_PLAY_PAUSE) {
                if (isPlaybackRunning() || (!isPausedByUser && !isEnded)) pausePlayback();
                else resumePlayback();
            } else if (cmd == PIP_CMD_PREV) {
                switchPrevVideo();
            } else if (cmd == PIP_CMD_NEXT) {
                switchNextVideo();
            }
        }
    };

    private final ExecutorService playerBgExec = Executors.newSingleThreadExecutor();
    private final SeekCoordinator seekCoordinator = new SeekCoordinator();
    private Runnable pendingPlayStartRun = null;
    private final Runnable seekFlushRun = this::flushPendingSeek;
    private final Runnable hwFallbackWatchdogRun = this::checkHwFallbackWatchdog;
    private final Runnable audioFallbackWatchdogRun = this::checkAudioFallbackWatchdog;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final NexaPlaybackEngineHolder.AttachedPlayerCallbacks holderCallbacks =
            new NexaPlaybackEngineHolder.AttachedPlayerCallbacks() {
                @Override public void onServicePlayPause() {
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || !hasActivePlayer()) return;
                        if (isPlaybackRunning() || (!isPausedByUser && !isEnded)) pausePlayback();
                        else resumePlayback();
                        if (NexaPlaybackEngineHolder.get().bgServiceActive) {
                            NexaPlaybackService.updateIfRunning(PlayerActivity.this);
                        }
                    });
                }
                @Override public void onServiceNext() { runOnUiThread(PlayerActivity.this::switchNextVideo); }
                @Override public void onServicePrev() { runOnUiThread(PlayerActivity.this::switchPrevVideo); }
                @Override public void onServiceCloseRequested() {
                    runOnUiThread(() -> {
                        detachedToBgService = false;
                        NexaPlaybackEngineHolder.get().stopAndReleaseAll(PlayerActivity.this);
                        finishAndRemoveTask();
                    });
                }
                @Override public void onServiceSleepTimerExpired(boolean closePlayer) {
                    runOnUiThread(() -> applySleepTimerExpiredAction(closePlayer));
                }
            };

    private final SurfaceHolder.Callback mpvSurfaceCallback = new SurfaceHolder.Callback() {
        @Override public void surfaceCreated(@NonNull SurfaceHolder holder) {
            surfaceCreated = true;
            android.graphics.Rect frame = holder.getSurfaceFrame();
            int fw = frame != null ? frame.width() : 0;
            int fh = frame != null ? frame.height() : 0;
            if (fw <= 0 || fh <= 0) {
                fw = mpvSurfaceView != null ? mpvSurfaceView.getWidth() : 0;
                fh = mpvSurfaceView != null ? mpvSurfaceView.getHeight() : 0;
            }
            surfaceWidth = fw;
            surfaceHeight = fh;
            if (fw > 0 && fh > 0) {
                attachMpvSurface(holder.getSurface(), fw, fh);
                if (pendingPlayStartRun != null) {
                    pendingPlayStartRun.run();
                }
            }
        }

        @Override public void surfaceChanged(@NonNull SurfaceHolder holder, int format, int width, int height) {
            int prevW = surfaceWidth;
            int prevH = surfaceHeight;
            surfaceWidth = width;
            surfaceHeight = height;
            if (mpv != null && mpv.isInitialized() && surfaceCreated && width > 0 && height > 0) {
                Surface s = holder.getSurface();
                NexaPlaybackEngineHolder eng = NexaPlaybackEngineHolder.get();
                if (!eng.surfaceAttached || lastAttachedSurface != s || "null".equals(eng.lastAppliedVo)) {
                    attachMpvSurface(s, width, height);
                    applyMpvRatioAndTransform();
                } else if ((width != prevW || height != prevH) && mpvSurfaceView != null) {
                    final int w = width;
                    final int h = height;
                    final MPV targetMpv = mpv;
                    mpvSurfaceView.post(() -> {
                        if (isFinishing() || isDestroyed() || targetMpv != mpv || !eng.surfaceAttached) return;
                        synchronized (eng.mpvLock) {
                            if (targetMpv == mpv && eng.surfaceAttached && targetMpv.isInitialized()) {
                                try { targetMpv.setPropertyString("android-surface-size", w + "x" + h); } catch (Throwable ignored) {}
                            }
                        }
                        applyMpvRatioAndTransform();
                        if ((pendingResumeOnSurfaceAttach || internalPauseForTransition)
                                && !isPausedByUser && !isEnded && !pendingPausedFrameRefresh
                                && pendingPlayStartRun == null && eng.activityInForeground
                                && eng.surfaceAttached && !"null".equals(eng.lastAppliedVo)) {
                            pendingResumeOnSurfaceAttach = false;
                            handler.removeCallbacks(surfaceResumeRun);
                            handler.post(surfaceResumeRun);
                        }
                    });
                }
            }
            if (pendingPlayStartRun != null && width > 0 && height > 0) {
                pendingPlayStartRun.run();
            }
        }

        @Override public void surfaceDestroyed(@NonNull SurfaceHolder holder) {
            surfaceCreated = false;
            surfaceWidth = 0;
            surfaceHeight = 0;
            detachMpvSurface();
        }
    };

    private final MPV.EventObserver mpvEventObserver = new MPV.EventObserver() {
        @Override public void eventProperty(@NonNull String property) {}

        @Override public void eventProperty(@NonNull String property, @NonNull MPVNode value) {}

        @Override public void event(int eventId, @Nullable MPVNode data) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
                if (eventId == MPV.mpvEvent.MPV_EVENT_START_FILE) {
                    // Close superseded PFDs only after mpv starts reading the replacement file (exact Neo-x pattern)
                    drainPendingClosePfds();
                } else if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) {
                    handleMpvFileLoaded();
                } else if (eventId == MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART) {
                    handleMpvPlaybackRestart();
                } else if (eventId == MPV.mpvEvent.MPV_EVENT_VIDEO_RECONFIG) {
                    handleMpvVideoReconfig();
                } else if (eventId == MPV.mpvEvent.MPV_EVENT_SHUTDOWN) {
                    if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_play);
                } else if (eventId == MPV.mpvEvent.MPV_EVENT_END_FILE) {
                    MpvPlaybackConfig.EndFileInfo info = MpvPlaybackConfig.parseEndFileEvent(data);
                    if (info.isError) {
                        handler.removeCallbacks(hwFallbackWatchdogRun);
                        handler.removeCallbacks(audioFallbackWatchdogRun);
                        lastPlaybackErrorCode = info.errorCode;
                        lastPlaybackErrorMsg = info.errorMessage != null && !info.errorMessage.isEmpty()
                                ? info.errorMessage
                                : classifyMpvErrorMessage(info.errorCode, lastMpvSourceType);
                        recordMpvDiagnostic("END_FILE_ERROR", lastMpvSourceType, info.errorCode, info.errorMessage);

                        VideoItem cur = getCurrentItem();
                        if (!triedMediaStoreUriFallback && cur != null && !cur.isVaultItem
                                && activePlayPath != null && !activePlayPath.startsWith("content://")) {
                            Uri msUri = NexaPlaybackEngineHolder.resolveMediaStoreUri(cur);
                            if (msUri != null) {
                                triedMediaStoreUriFallback = true;
                                long pos = getCurrentPositionMs();
                                if (pos <= 0L && !pendingResumeApplied && pendingResumeMs > 0L) pos = pendingResumeMs;
                                RestoreContext ctx = captureCurrentRestoreContext(pos, !isPausedByUser && !isEnded, activeDecoder);
                                loadMediaInMpv(msUri.toString(), resolveKeyPath(cur), cur, currentProbe, ++playbackSeq, lastPreloadedSubs, ctx);
                                return;
                            }
                        }

                        if (!triggerNextDecoderFallback("mpv_end_file_error")) {
                            Toast.makeText(PlayerActivity.this,
                                    lastPlaybackErrorMsg != null ? lastPlaybackErrorMsg : "Playback error — cannot play this video",
                                    Toast.LENGTH_SHORT).show();
                        }
                    } else if (info.isEof && !mpvMediaEndedSent) {
                        mpvMediaEndedSent = true;
                        handlePlaybackEnded();
                    }
                }
            });
        }

        @Override public void eventProperty(@NonNull String property, long value) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
                if ("video-params/w".equals(property)) {
                    if (value > 0) {
                        videoWidth = (int) value;
                        onVideoDimensionsReady();
                    }
                } else if ("video-params/h".equals(property)) {
                    if (value > 0) {
                        videoHeight = (int) value;
                        onVideoDimensionsReady();
                    }
                } else if ("track-list/count".equals(property) && value > 0 && !autoLangApplied) {
                    applyMpvPreferredLanguages();
                }
            });
        }

        @Override public void eventProperty(@NonNull String property, double value) {
            if (Double.isNaN(value) || value < 0.0) return;
            final long ms = Math.round(value * 1000.0);
            if ("time-pos".equals(property)) {
                if (!pendingResumeApplied && pendingResumeMs >= 2500L && ms < 1500L) return;
                if (seekCoordinator.shouldIgnoreTimeChanged(ms, SystemClock.elapsedRealtime())) return;
                lastKnownPosMs = ms;
                NexaPlaybackEngineHolder.get().lastPosMs = ms;
            }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
                if ("duration".equals(property)) {
                    if (ms > 0L && ms != totalLen) {
                        totalLen = ms;
                        NexaPlaybackEngineHolder.get().totalLen = ms;
                        if (seekBar != null) seekBar.setMax((int) ms);
                        if (tvRemainingTime != null && !isDraggingSeek && !isSwipeSeeking) {
                            tvRemainingTime.setText(formatEndTime(lastKnownPosMs, totalLen));
                        }
                    }
                } else if ("time-pos".equals(property)) {
                    handleMpvTimePos(ms);
                } else if ("video-params/par".equals(property)) {
                    if (value > 0.05 && value < 20.0) {
                        pixelRatio = (float) value;
                        NexaPlaybackEngineHolder.get().pixelRatio = pixelRatio;
                    }
                }
            });
        }

        @Override public void eventProperty(@NonNull String property, boolean value) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
                if ("pause".equals(property)) {
                    long now = SystemClock.elapsedRealtime();
                    if (!shouldApplyPauseEvent(
                            value,
                            isPausedByUser,
                            pendingPausedFrameRefresh,
                            internalPauseForTransition,
                            pendingResumeOnSurfaceAttach,
                            expectingUnpause,
                            loadingMediaInFlight,
                            now,
                            expectingUnpauseUntilMs)) {
                        return;
                    }
                    if (!value) {
                        expectingUnpause = false;
                        internalPauseForTransition = false;
                    }
                    isPausedByUser = value;
                    if (btnPlayPause != null) btnPlayPause.setImageResource(value ? R.drawable.ic_play : R.drawable.ic_pause);
                    updateMediaSessionState(value ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING);
                    syncStateToEngineHolder();
                    if (NexaPlaybackEngineHolder.get().bgServiceActive) {
                        NexaPlaybackService.updateIfRunning(PlayerActivity.this);
                    }
                    updatePipParams();
                } else if ("eof-reached".equals(property) && value && !mpvMediaEndedSent && !isEnded) {
                    mpvMediaEndedSent = true;
                    handlePlaybackEnded();
                }
            });
        }

        @Override public void eventProperty(@NonNull String property, @NonNull String value) {
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
                if ("hwdec-current".equals(property)) {
                    NexaPlaybackEngineHolder.get().hwdecCurrent = value;
                    int fileOverride = (activeKeyPath != null && prefs != null) ? prefs.getFileDecoderMode(activeKeyPath) : -1;
                    int reqMode = fileOverride >= 0 ? fileOverride : decoderMode;
                    String trimmed = value != null ? value.trim().toLowerCase(Locale.US) : "";
                    // Ignore transient "no"/"none" emitted before MediaCodec finishes attaching so fallback stays armed
                    if (("no".equals(trimmed) || "none".equals(trimmed) || trimmed.isEmpty())
                            && !voutReceived && reqMode != MediaProbeHelper.DECODER_SW) {
                        return;
                    }
                    int liveMode = MediaProbeHelper.decoderModeFromHwdecCurrent(value, reqMode);
                    if (liveMode != activeDecoder) {
                        activeDecoder = liveMode;
                        activeEngineSlot = MediaProbeHelper.slotForDecoder(liveMode);
                        NexaPlaybackEngineHolder.get().activeDecoder = liveMode;
                        applySwPerformanceTuning(liveMode == MediaProbeHelper.DECODER_SW);
                        updateDecoderBadgeUi();
                    }
                } else if ("sub-text".equals(property)) {
                    currentMpvSubText = value != null ? value : "";
                    if (!usingExternalSubtitle && !activeSubIsBitmap && !activeSubIsMpvExternal && subtitleOverlay != null) {
                        subtitleOverlay.setSubtitleText(currentMpvSubText);
                    }
                }
            });
        }
    };

    private final MPV.LogObserver mpvLogObserver = new MPV.LogObserver() {
        @Override
        public void logMessage(@NonNull String prefix, int level, @NonNull String text) {
            if (level > MPV.mpvLogLevel.MPV_LOG_LEVEL_ERROR) return;
            String msg = "[" + prefix + "] " + text;
            if (level <= MPV.mpvLogLevel.MPV_LOG_LEVEL_FATAL) {
                Log.e("ZynkMpv", msg);
            } else {
                Log.w("ZynkMpv", msg);
            }
            String low = text != null ? text.toLowerCase(Locale.US) : "";
            boolean isHwDecodeError = ("vd".equals(prefix) || "ffmpeg".equals(prefix) || "vo".equals(prefix))
                    && (low.contains("mediacodec") || low.contains("hwdec") || low.contains("failed to initialize decoder")
                    || low.contains("no valid frame"));
            if (isHwDecodeError && !voutReceived && !isCurrentMediaAudioOnly()
                    && prefs != null && prefs.isAutoHwToSwFallback()
                    && activeDecoder != MediaProbeHelper.DECODER_SW && !fallbackAttempted) {
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed() && !voutReceived && !fallbackAttempted) {
                        recordMpvDiagnostic("HW_LOG_ERROR", lastMpvSourceType, 0, msg);
                        triggerNextDecoderFallback("mpv_hw_log_error");
                    }
                });
            }
        }
    };

    private final Runnable surfaceResumeRun = () -> {
        if (isFinishing() || isDestroyed() || mpv == null || !mpv.isInitialized()) return;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if (!holder.surfaceAttached || "null".equals(holder.lastAppliedVo) || !holder.activityInForeground) return;
        if (isEnded || isPausedByUser) return;
        internalPauseForTransition = false;
        resumePlayback();
    };
    private final Runnable hideUnlockRun = () -> {
        if (!isFinishing() && !isDestroyed() && btnUnlock != null && isLocked) {
            btnUnlock.setVisibility(View.GONE);
        }
    };
    private final Runnable hideStartOverRun = () -> hideStartOverPill(true);
    private final Runnable hideRun = () -> {
        if (!isFinishing() && !isDestroyed() && !isModalOpen && !hudPreviewActive
                && controlsOverlay != null && isPlaybackRunning()) {
            hudControlsShowing = false;
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(1f);
            controlsOverlay.setVisibility(View.GONE);
            updateStartOverPosition(true);
            updateSubtitleHudClearanceForState(false, true);
            hideSystemUI();
        }
    };
    private final Runnable hideHudRun = () -> {
        if (!isDestroyed()) {
            topHudPill.setVisibility(View.GONE);
            seekHudContainer.setVisibility(View.GONE);
            tvGestureHud.setVisibility(View.GONE);
            tvLeftSeekHud.setVisibility(View.GONE);
            tvRightSeekHud.setVisibility(View.GONE);
        }
    };

    private void applySleepTimerExpiredAction(boolean closePlayer) {
        if (isFinishing() || isDestroyed()) return;
        if (isPlaybackRunning()) {
            pausePlayback(true);
        }
        if (closePlayer) {
            detachedToBgService = false;
            NexaPlaybackEngineHolder.get().stopAndReleaseAll(this);
            finish();
        } else if (NexaPlaybackEngineHolder.get().activityInForeground) {
            showHud("Sleep Timer Paused Playback");
            showControls();
        } else {
            saveCurrentPos();
            if (NexaPlaybackEngineHolder.get().bgServiceActive) {
                NexaPlaybackService.updateIfRunning(this);
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new PrefsManager(this);
        applyInitialLaunchOrientation(getIntent());
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        setContentView(R.layout.activity_player);

        vaultManager = new VaultManager(this);
        decoderMode = prefs.getDecoderMode();
        volumeBoost = Math.min(prefs.getDefaultVolumeBoost(), prefs.getMaxVolumeLimit());
        eqPresetIndex = prefs.getEqPresetIndex();
        isBgPlay = prefs.isBgAudioDefault() || PlaylistHolder.startInBg;
        currentSpeed = prefs.getDefaultSpeed();
        if (prefs.isKidLockDefault()) {
            isLocked = true;
            kidsLock = true;
        }

        videoStageContainer = findViewById(R.id.videoStageContainer);
        mpvSurfaceView = findViewById(R.id.mpvSurfaceView);
        touchOverlay = findViewById(R.id.touchOverlay);
        nightOverlay = findViewById(R.id.nightOverlay);
        subtitleOverlay = findViewById(R.id.subtitleOverlay);
        controlsOverlay = findViewById(R.id.controlsOverlay);
        lockOverlay = findViewById(R.id.lockOverlay);
        topArea = findViewById(R.id.topArea);
        topTitleRow = findViewById(R.id.topTitleRow);
        topActionsRow = findViewById(R.id.topActionsRow);
        topLeftActionsGroup = findViewById(R.id.topLeftActionsGroup);
        topRightActionsGroup = findViewById(R.id.topRightActionsGroup);
        btnDecoderBadgeWrap = findViewById(R.id.btnDecoderBadgeWrap);
        tvDecoderBadge = findViewById(R.id.tvDecoderBadge);
        tvPlayerTitle = findViewById(R.id.tvPlayerTitle);
        btnPlayerBack = findViewById(R.id.btnPlayerBack);
        btnPlayerQueue = findViewById(R.id.btnPlayerQueue);
        btnScreenshot = findViewById(R.id.btnScreenshot);
        btnPlayerMute = findViewById(R.id.btnPlayerMute);
        btnPlayerRotate = findViewById(R.id.btnPlayerRotate);
        topHudPill = findViewById(R.id.topHudPill);
        tvTopHudPercent = findViewById(R.id.tvTopHudPercent);
        ivTopHudIcon = findViewById(R.id.ivTopHudIcon);
        seekHudContainer = findViewById(R.id.seekHudContainer);
        tvSeekTarget = findViewById(R.id.tvSeekTarget);
        tvSeekDelta = findViewById(R.id.tvSeekDelta);
        tvLeftSeekHud = findViewById(R.id.tvLeftSeekHud);
        tvRightSeekHud = findViewById(R.id.tvRightSeekHud);
        tvCurrentTime = findViewById(R.id.tvCurrentTime);
        tvRemainingTime = findViewById(R.id.tvRemainingTime);
        timeRow = findViewById(R.id.timeRow);
        tvGestureHud = findViewById(R.id.tvGestureHud);
        tvFastBadge = findViewById(R.id.tvFastBadge);
        tvAbBadge = findViewById(R.id.tvAbBadge);
        btnPlayPause = findViewById(R.id.btnPlayPause);
        btnLockScreen = findViewById(R.id.btnLockScreen);
        btnUnlock = findViewById(R.id.btnUnlock);
        btnStartOver = findViewById(R.id.btnStartOver);
        btnStartOverMain = findViewById(R.id.btnStartOverMain);
        ivStartOverRefresh = findViewById(R.id.ivStartOverRefresh);
        tvResumeFromTime = findViewById(R.id.tvResumeFromTime);
        btnResumeSettings = findViewById(R.id.btnResumeSettings);
        btnDismissStartOver = findViewById(R.id.btnDismissStartOver);
        bottomControls = findViewById(R.id.bottomControls);
        floatingActionsRow = findViewById(R.id.floatingActionsRow);
        btnFloatAudio = findViewById(R.id.btnFloatAudio);
        btnFloatSub = findViewById(R.id.btnFloatSub);
        btnFloatBgPlay = findViewById(R.id.btnFloatBgPlay);
        btnFloatPip = findViewById(R.id.btnFloatPip);
        btnFloatSpeed = findViewById(R.id.btnFloatSpeed);
        ivFloatSpeedIcon = findViewById(R.id.ivFloatSpeedIcon);
        tvSpeedLabel = findViewById(R.id.tvSpeedLabel);
        btnFloatTools = findViewById(R.id.btnFloatTools);
        seekBarRow = findViewById(R.id.seekBarRow);
        bottomTransportRow = findViewById(R.id.bottomTransportRow);
        centerTransportGroup = findViewById(R.id.centerTransportGroup);
        btnPrevVideo = findViewById(R.id.btnPrevVideo);
        btnNextVideo = findViewById(R.id.btnNextVideo);
        btnFullscreen = findViewById(R.id.btnFullscreen);
        seekBar = findViewById(R.id.seekBar);
        playerSecurityShield = findViewById(R.id.playerSecurityShield);

        // Eliminate Android UI tap/click sounds on video surface & player controls
        disableTapSounds(
                videoStageContainer, mpvSurfaceView, touchOverlay,
                btnPlayPause, btnPrevVideo, btnNextVideo, btnFullscreen,
                btnLockScreen, btnUnlock, btnStartOverMain, seekBar
        );

        if (mpvSurfaceView != null) {
            mpvSurfaceView.getHolder().addCallback(mpvSurfaceCallback);
        }

        applyPlayerThemeColors();
        if (btnStartOver != null) btnStartOver.bringToFront();
        if (videoStageContainer != null) {
            videoStageContainer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if ((r - l) != (or - ol) || (b - t) != (ob - ot)) {
                    applyMpvRatioAndTransform();
                    if (subtitleOverlay != null) {
                        boolean pipNow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
                        subtitleOverlay.setDisplayScaleContext(pipNow, r - l, b - t);
                    }
                    updatePipParams();
                }
            });
        }
        if (subtitleOverlay != null) {
            subtitleOverlay.attachPrefs(prefs, new SubtitleOverlayView.Listener() {
                @Override public void onSubtitleSizePinched(int newSizeSp) {
                    syncMpvNativeSubtitleStyle();
                    showHud("Subtitle Size: " + newSizeSp + "sp");
                }
                @Override public void onSubtitlePositionChanged(float xNorm, float yNorm) {
                    syncMpvNativeSubtitleStyle();
                }
                @Override public void onSubtitleTapped() {
                    handleSingleTapSurface();
                }
            });
            subtitleOverlay.setInteractionLocked(isLocked);
        }
        if (bottomControls != null) {
            bottomControls.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (hudControlsShowing && controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE
                        && ((b - t) != (ob - ot) || t != ot)) {
                    updateSubtitleHudClearance(false);
                    updateStartOverPosition(false);
                }
            });
        }
        if (seekBar != null) {
            seekBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                if (hudControlsShowing && controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE
                        && ((b - t) != (ob - ot) || t != ot)) {
                    updateSubtitleHudClearance(false);
                }
            });
        }

        tvFastBadge.setTextColor(prefs.getAccentColor());
        if (tvAbBadge != null) tvAbBadge.setVisibility(View.GONE);

        applyTransparentPlayerSystemBars();

        View rootView = controlsOverlay.getParent() instanceof View ? (View) controlsOverlay.getParent() : controlsOverlay;
        ViewCompat.setOnApplyWindowInsetsListener(rootView, (v, insets) -> {
            Insets sys = insets.getInsetsIgnoringVisibility(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            lastTopInset = sys.top;
            lastBottomInset = sys.bottom;
            lastLeftInset = sys.left;
            lastRightInset = sys.right;

            int lPad = sys.left > 0 ? sys.left + UiHelper.dp(this, 6) : UiHelper.dp(this, 14);
            int rPad = sys.right > 0 ? sys.right + UiHelper.dp(this, 4) : UiHelper.dp(this, 14);
            if (topArea != null) {
                topArea.setPadding(lPad, Math.max(UiHelper.dp(this, 10), sys.top + UiHelper.dp(this, 4)), rPad, UiHelper.dp(this, 4));
            }
            int lockMarginStart = lPad;
            int lockMarginBottom = sys.bottom + UiHelper.dp(this, 4);
            if (bottomControls != null) {
                int bPad = lockMarginBottom + getResources().getDimensionPixelSize(R.dimen.player_bottom_controls_padding_bottom);
                bottomControls.setPadding(lPad, 0, rPad, bPad);
            }
            if (btnUnlock != null && btnUnlock.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                RelativeLayout.LayoutParams ulp = (RelativeLayout.LayoutParams) btnUnlock.getLayoutParams();
                ulp.setMarginStart(lockMarginStart);
                ulp.bottomMargin = Math.max(UiHelper.dp(this, 14), lockMarginBottom + UiHelper.dp(this, 8));
                btnUnlock.setLayoutParams(ulp);
            }
            if (btnStartOver != null && btnStartOver.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                RelativeLayout.LayoutParams slp = (RelativeLayout.LayoutParams) btnStartOver.getLayoutParams();
                slp.setMarginStart(lPad);
                slp.bottomMargin = sys.bottom + UiHelper.dp(this, 18);
                btnStartOver.setLayoutParams(slp);
            }
            updateTopHudPosition();
            applyOrientationHudLayout();
            applyResponsivePlayerPanelLayout();
            updateSubtitleHudClearance(false);
            return insets;
        });
        hideControlsImmediately();

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBackNavigation();
            }
        });
        boolean reattachIntent = getIntent() != null && getIntent().getBooleanExtra("reattach_bg_session", false);
        if (getIntent() != null) getIntent().removeExtra("reattach_bg_session");
        handleLaunchIntent(getIntent());
        setupButtons();
        if (btnLockScreen != null) {
            btnLockScreen.setImageResource(isLocked ? R.drawable.ic_lock_padlock : R.drawable.ic_lock_open);
        }
        applyHudTransforms();
        registerNoisyReceiver();
        registerPipControlReceiver();
        setupGestures();
        applyRememberedBrightness();

        NexaPlaybackEngineHolder.get().attachedCallbacks = holderCallbacks;

        if (needsAppLockAuth() || needsVaultReauth()) {
            boolean wantAttach = reattachIntent || NexaPlaybackEngineHolder.get().hasActiveSession;
            enforceSecurityGateIfNeeded(wantAttach, !wantAttach);
            return;
        }

        if (tryAttachExistingBackgroundSession(reattachIntent)) {
            updateBgPlayTint();
            applyOrientationHudLayout();
            applyResponsivePlayerPanelLayout();
            if (isBgPlay) ensureBgNotificationPermissionIfNeeded();
            if (isLocked) {
                hideControlsImmediately();
                hideStartOverPill(false);
                showUnlockBtnTemporarily();
            }
            return;
        }

        NexaPlaybackEngineHolder launchHolder = NexaPlaybackEngineHolder.get();
        if (launchHolder.mpv != null && launchHolder.mpvInitialized) {
            // Reuse warm libmpv instance (Neo-x style) to avoid cold teardown/re-init stall on launch
            NexaPlaybackService.stopService(this);
            launchHolder.releaseMediaSessionAndFocus(this);
            launchHolder.bgServiceActive = false;
            launchHolder.isPausedByUser = false;
            launchHolder.isEnded = false;
            launchHolder.isNightMode = false;
            launchHolder.panX = 0f;
            launchHolder.panY = 0f;
            launchHolder.abStartMs = -1L;
            launchHolder.abEndMs = -1L;
            launchHolder.activeExternalCues = null;
            launchHolder.externalSubtitleName = null;
            launchHolder.usingExternalSubtitle = false;
            launchHolder.activeExternalAudioPath = null;
            launchHolder.cancelSleepTimer();
            launchHolder.lastAppliedAf = "";
            launchHolder.closeActiveVaultPfd();
            launchHolder.closeActiveContentPfd();
            launchHolder.setHeadlessMode(getApplicationContext(), false);
            synchronized (launchHolder.mpvLock) {
                try { launchHolder.mpv.setPropertyString("vo", "null"); } catch (Throwable ignored) {}
                try { launchHolder.mpv.setPropertyString("force-window", "no"); } catch (Throwable ignored) {}
                if (launchHolder.surfaceAttached) {
                    try { launchHolder.mpv.detachSurface(); } catch (Throwable ignored) {}
                }
                try { launchHolder.mpv.command(new String[]{"stop"}); } catch (Throwable ignored) {}
            }
            launchHolder.hasActiveSession = false;
            launchHolder.surfaceAttached = false;
            launchHolder.lastAppliedVo = "null";
            launchHolder.loadingMediaInFlight = false;
            videoDisplayEnabled = true;
            lastAppliedAoMode = -1;
            lastAppliedSwAudioDecoder = null;
        } else {
            launchHolder.stopAndReleaseAll(this);
        }
        ensureMpvEngine();
        setupMediaSession();
        updateBgPlayTint();
        applyOrientationHudLayout();
        applyResponsivePlayerPanelLayout();
        if (isBgPlay) ensureBgNotificationPermissionIfNeeded();

        if (isLocked) {
            hideControlsImmediately();
            hideStartOverPill(false);
            showUnlockBtnTemporarily();
        }

        playCurrentIndex();
    }

    private static void disableTapSounds(View... views) {
        if (views == null) return;
        for (View v : views) {
            if (v != null) {
                v.setSoundEffectsEnabled(false);
            }
        }
    }

    // --- LIBMPV ENGINE LIFECYCLE ---

    @Nullable
    private MPV ensureMpvEngine() {
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        MPV prevMpv = mpv;
        mpv = holder.ensureMpv(this, prefs);
        if (mpv != prevMpv) {
            lastAppliedHwdec = null;
            lastAppliedVf = null;
            lastAppliedAspectOverride = null;
            lastAppliedKeepAspect = null;
            lastAppliedPanscan = Double.NaN;
            lastAppliedVideoZoom = Double.NaN;
            lastAppliedPanX = Double.NaN;
            lastAppliedPanY = Double.NaN;
            lastAppliedVideoRotate = -1;
            lastAppliedSubVisibility = false;
            lastAppliedSubCodepage = null;
            lastAppliedSubFont = null;
            lastAppliedPitchCorrection = null;
            lastAppliedSwAudioDecoder = null;
            lastAppliedSpeed = Double.NaN;
            lastAppliedAudioDelayMs = 0L;
            lastAppliedSubDelayMs = 0L;
            lastAppliedSubSpeedPercent = 100;
            swPerfTuningApplied = false;
            lastAppliedSwPerfTuning = null;
        }
        if (mpv != null && !mpvObserverAttached) {
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized() && !mpvObserverAttached) {
                    try {
                        mpv.addObserver(mpvEventObserver);
                        mpv.addLogObserver(mpvLogObserver);
                        mpvObserverAttached = true;
                    } catch (Throwable ignored) {}
                }
            }
        }
        Surface validSurface = getValidMpvSurface();
        if (!securityGateBlocking && mpv != null && mpv.isInitialized() && surfaceCreated && validSurface != null
                && !holder.surfaceAttached) {
            attachMpvSurface(validSurface, mpvSurfaceView.getWidth(), mpvSurfaceView.getHeight());
        }
        return mpv;
    }

    @Nullable
    private Surface getValidMpvSurface() {
        if (mpvSurfaceView == null) return null;
        SurfaceHolder sh = mpvSurfaceView.getHolder();
        if (sh == null) return null;
        Surface s = sh.getSurface();
        return (s != null && s.isValid()) ? s : null;
    }

    private void detachMpvObservers() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpvObserverAttached) {
                try { mpv.removeObserver(mpvEventObserver); } catch (Throwable ignored) {}
                try { mpv.removeLogObserver(mpvLogObserver); } catch (Throwable ignored) {}
            }
            mpvObserverAttached = false;
        }
    }

    private void attachMpvSurface(@Nullable Surface surface, int width, int height) {
        if (securityGateBlocking) return;
        MPV instance = mpv;
        if (instance == null || surface == null || !surface.isValid()) return;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        int effW = width > 0 ? width : (mpvSurfaceView != null ? mpvSurfaceView.getWidth() : 0);
        int effH = height > 0 ? height : (mpvSurfaceView != null ? mpvSurfaceView.getHeight() : 0);
        // Wait for non-zero dimensions from surfaceCreated/surfaceChanged before attaching EGL surface
        if (effW <= 0 || effH <= 0) return;
        boolean needAttach = !holder.surfaceAttached || lastAttachedSurface != surface;
        boolean needRestoreVo = videoDisplayEnabled && "null".equals(holder.lastAppliedVo);
        boolean shouldResumeAfterAttach = (needAttach || needRestoreVo || internalPauseForTransition)
                && (pendingResumeOnSurfaceAttach || internalPauseForTransition)
                && !isPausedByUser && !isEnded && !pendingPausedFrameRefresh && holder.activityInForeground;
        synchronized (holder.mpvLock) {
            if (instance != mpv || !instance.isInitialized()) return;
            try {
                if (needAttach) {
                    // Exact Neo-x (KinoXMpvView.kt) attach order: attachSurface -> android-surface-size -> force-window -> vo
                    instance.attachSurface(surface);
                    lastAttachedSurface = surface;
                    holder.surfaceAttached = true;
                    instance.setPropertyString("android-surface-size", effW + "x" + effH);
                    instance.setOptionString("force-window", "yes");
                } else {
                    instance.setPropertyString("android-surface-size", effW + "x" + effH);
                }
                if (videoDisplayEnabled) {
                    instance.setPropertyString("vo", "gpu");
                    holder.lastAppliedVo = "gpu";
                } else {
                    instance.setPropertyString("vo", "null");
                    holder.lastAppliedVo = "null";
                }
            } catch (Throwable ignored) {}
        }
        applyMpvRatioAndTransform();
        if (shouldResumeAfterAttach && pendingPlayStartRun == null) {
            pendingResumeOnSurfaceAttach = false;
            handler.removeCallbacks(surfaceResumeRun);
            handler.post(surfaceResumeRun);
        }
    }

    private void setMpvVo(boolean enabled) {
        MPV instance = mpv;
        if (instance == null) return;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        String wantVo = (enabled && holder.surfaceAttached) ? "gpu" : "null";
        if (wantVo.equals(holder.lastAppliedVo)) return;
        synchronized (holder.mpvLock) {
            if (instance != mpv || !instance.isInitialized()) return;
            try {
                instance.setPropertyString("vo", wantVo);
                holder.lastAppliedVo = wantVo;
            } catch (Throwable ignored) {}
        }
    }

    private void detachMpvSurface() {
        handler.removeCallbacks(surfaceResumeRun);
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        MPV instance = mpv;
        synchronized (holder.mpvLock) {
            if (instance != null && instance.isInitialized() && holder.surfaceAttached) {
                try {
                    if (!isBgPlay && !isPausedByUser) {
                        internalPauseForTransition = true;
                        if (!isEnded && hasStartedPlayback) {
                            pendingResumeOnSurfaceAttach = true;
                        }
                        try { instance.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                    }
                    // Exact Neo-x detach order: vo=null -> force-window=no -> detachSurface
                    instance.setPropertyString("vo", "null");
                    instance.setPropertyString("force-window", "no");
                    instance.detachSurface();
                } catch (Throwable ignored) {}
            }
            holder.lastAppliedVo = "null";
            holder.surfaceAttached = false;
            holder.vidDisabledForDetach = false;
            holder.savedVidBeforeDetach = null;
            lastAttachedSurface = null;
        }
    }

    // --- LIBMPV EVENTS ---

    private void handleMpvFileLoaded() {
        if (mpv == null) return;
        mpvMediaEndedSent = false;
        isEnded = false;
        long dur = queryMpvDurationMs();
        if (dur > 0L) {
            totalLen = dur;
            if (seekBar != null) seekBar.setMax((int) dur);
            if (tvRemainingTime != null) tvRemainingTime.setText(formatEndTime(lastKnownPosMs, totalLen));
        }

        applyMpvVideoFilters();
        applyMpvRatioAndTransform();
        updateSpeedBadgeUi();
        if (audioDelayMs != lastAppliedAudioDelayMs) applyMpvAudioDelay();
        if (subDelayMs != lastAppliedSubDelayMs || subSpeedPercent != lastAppliedSubSpeedPercent) {
            applyMpvSubDelayAndSpeed();
        }
        NexaPlaybackEngineHolder.get().applyAudioFilter(prefs);

        loadingMediaInFlight = false;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if (pendingExternalAudioPath != null && !pendingExternalAudioPath.isEmpty()) {
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try {
                        mpv.command(new String[]{"audio-add", pendingExternalAudioPath, "select"});
                        activeExternalAudioPath = pendingExternalAudioPath;
                    } catch (Throwable ignored) {}
                }
            }
            pendingExternalAudioPath = null;
        }

        if (pendingExternalSubFile != null) {
            File sf = pendingExternalSubFile;
            String sn = pendingExternalSubName != null ? pendingExternalSubName : sf.getName();
            pendingExternalSubFile = null;
            pendingExternalSubName = null;
            activateExternalSubtitleInMpv(sf, sn);
        } else if (activeMpvSubId >= 0 && (activeSubIsBitmap || activeSubIsMpvExternal)) {
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try {
                        mpv.setPropertyInt("sid", activeMpvSubId);
                        setMpvSubVisibility(true);
                        syncMpvNativeSubtitleStyle();
                    } catch (Throwable ignored) {}
                }
            }
        }

        applyMpvPreferredLanguages();

        // Clear start property after file load and avoid redundant fallback seek within keyframe tolerance
        synchronized (holder.mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try { mpv.setPropertyString("start", "none"); } catch (Throwable ignored) {}
            }
        }
        if (!pendingResumeApplied && pendingResumeMs > 0L && (totalLen <= 0L || pendingResumeMs < totalLen - 1000L)) {
            pendingResumeApplied = true;
            resumeSeekPending = false;
            Double actualPosSec = null;
            Boolean isMpvSeeking = null;
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { actualPosSec = mpv.getPropertyDouble("time-pos"); } catch (Throwable ignored) {}
                    try { isMpvSeeking = mpv.getPropertyBoolean("seeking"); } catch (Throwable ignored) {}
                }
            }
            final long resumeTargetMs = pendingResumeMs;
            if (startArgPassedInLoadfile && Boolean.TRUE.equals(isMpvSeeking)) {
                final int loadSeq = playbackSeq;
                handler.postDelayed(() -> {
                    if (isFinishing() || isDestroyed() || loadSeq != playbackSeq || mpv == null || !mpv.isInitialized()) return;
                    Double settledPosSec = null;
                    synchronized (holder.mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { settledPosSec = mpv.getPropertyDouble("time-pos"); } catch (Throwable ignored) {}
                        }
                    }
                    if (shouldDispatchFallbackResumeSeek(true, resumeTargetMs, settledPosSec)) {
                        dispatchMpvSeek(resumeTargetMs, false);
                    }
                }, 220L);
            } else if (shouldDispatchFallbackResumeSeek(startArgPassedInLoadfile, resumeTargetMs, actualPosSec)) {
                dispatchMpvSeek(resumeTargetMs, false);
            } else if (actualPosSec != null && !Double.isNaN(actualPosSec) && actualPosSec >= 0.0) {
                long actualMs = Math.round(actualPosSec * 1000.0);
                lastKnownPosMs = actualMs;
                holder.lastPosMs = actualMs;
                if (!isDraggingSeek && !isSwipeSeeking) {
                    updateSeekUi(actualMs, totalLen);
                }
            }
        } else {
            boolean nearEofStart = !pendingResumeApplied && pendingResumeMs > 0L && totalLen > 0L && pendingResumeMs >= totalLen - 1000L;
            pendingResumeApplied = true;
            resumeSeekPending = false;
            if (nearEofStart) {
                pendingResumeMs = 0L;
                lastKnownPosMs = 0L;
                holder.lastPosMs = 0L;
                if (startArgPassedInLoadfile) {
                    dispatchMpvSeek(0L, false);
                }
            }
        }

        if (pendingPausedFrameRefresh) {
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
            isPausedByUser = true;
            pendingPausedFrameRefresh = false;
            if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_play);
            updateMediaSessionState(PlaybackState.STATE_PAUSED);
        } else if (!isPausedByUser && (!pendingResumeOnSurfaceAttach
                || isCurrentMediaAudioOnly() || !videoDisplayEnabled
                || (holder.surfaceAttached && !"null".equals(holder.lastAppliedVo)))) {
            pendingResumeOnSurfaceAttach = false;
            internalPauseForTransition = false;
            expectingUnpause = true;
            expectingUnpauseUntilMs = SystemClock.elapsedRealtime() + 1500L;
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try {
                        if (Boolean.TRUE.equals(mpv.getPropertyBoolean("pause"))) {
                            mpv.setPropertyBoolean("pause", false);
                        }
                    } catch (Throwable ignored) {}
                }
            }
            if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_pause);
            updateMediaSessionState(PlaybackState.STATE_PLAYING);
            triggerStartupAudioRampIfNeeded();
        }

        syncActiveDecoderFromMpv();
        syncStateToEngineHolder();
        updatePipParams();
    }

    static boolean shouldDispatchFallbackResumeSeek(
            boolean startArgPassed,
            long pendingResumeMs,
            @Nullable Double actualPosSec) {
        if (pendingResumeMs < 500L) return false;
        if (!startArgPassed || actualPosSec == null || Double.isNaN(actualPosSec) || actualPosSec < 0.0) {
            return true;
        }
        double actualMs = actualPosSec * 1000.0;
        if (actualMs < 500.0 && pendingResumeMs >= 2500L) {
            return true;
        }
        return Math.abs(actualMs - pendingResumeMs) > 15_000.0;
    }

    private void handleMpvPlaybackRestart() {
        voutReceived = true;
        handler.removeCallbacks(hwFallbackWatchdogRun);
        if (pendingPausedFrameRefresh && mpv != null) {
            pendingPausedFrameRefresh = false;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
            isPausedByUser = true;
            if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_play);
            updateMediaSessionState(PlaybackState.STATE_PAUSED);
        } else if (!isPausedByUser && !pendingResumeOnSurfaceAttach && !isMuted) {
            triggerStartupAudioRampIfNeeded();
        }
        syncActiveDecoderFromMpv();
        onVideoDimensionsReady();
    }

    private void handleMpvVideoReconfig() {
        if (mpv == null) return;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                Integer w = mpv.getPropertyInt("video-params/w");
                Integer h = mpv.getPropertyInt("video-params/h");
                Double par = mpv.getPropertyDouble("video-params/par");
                if (w != null && w > 0) videoWidth = w;
                if (h != null && h > 0) videoHeight = h;
                if (par != null && !par.isNaN() && par > 0.05 && par < 20.0) {
                    pixelRatio = par.floatValue();
                }
            } catch (Throwable ignored) {}
        }
        onVideoDimensionsReady();
    }

    private void onVideoDimensionsReady() {
        if (videoWidth > 0 && videoHeight > 0) {
            voutReceived = true;
            handler.removeCallbacks(hwFallbackWatchdogRun);
            syncActiveDecoderFromMpv();
            updateItemDimensionsFromEngine(videoWidth, videoHeight);
            syncStateToEngineHolder();
            updatePipParams();
        }
    }

    private void syncActiveDecoderFromMpv() {
        if (mpv == null) return;
        try {
            String liveHw;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv == null || !mpv.isInitialized()) return;
                liveHw = mpv.getPropertyString("hwdec-current");
            }
            if (liveHw == null) return;
            NexaPlaybackEngineHolder.get().hwdecCurrent = liveHw;
            int fileOverride = (activeKeyPath != null && prefs != null) ? prefs.getFileDecoderMode(activeKeyPath) : -1;
            int reqMode = fileOverride >= 0 ? fileOverride : decoderMode;
            String trimmed = liveHw.trim().toLowerCase(Locale.US);
            if (("no".equals(trimmed) || "none".equals(trimmed) || trimmed.isEmpty())
                    && !voutReceived && reqMode != MediaProbeHelper.DECODER_SW) {
                return;
            }
            int liveMode = MediaProbeHelper.decoderModeFromHwdecCurrent(liveHw, reqMode);
            if (liveMode != activeDecoder) {
                activeDecoder = liveMode;
                activeEngineSlot = MediaProbeHelper.slotForDecoder(liveMode);
                NexaPlaybackEngineHolder.get().activeDecoder = liveMode;
                applySwPerformanceTuning(liveMode == MediaProbeHelper.DECODER_SW);
                updateDecoderBadgeUi();
            }
        } catch (Throwable ignored) {}
    }

    private void handleMpvTimePos(long posMs) {
        if (abStartMs >= 0L && abEndMs > abStartMs + 500L && posMs >= abEndMs) {
            requestSeek(abStartMs, true, false, true);
            posMs = abStartMs;
        }
        if (usingExternalSubtitle && activeExternalCues != null) {
            updateOverlaySubtitleAt(posMs);
        }
        long now = SystemClock.elapsedRealtime();
        if (hasStartedPlayback && !isEnded && pendingResumeApplied && posMs > 3000L
                && now - lastAutoSaveElapsedMs >= AUTO_SAVE_INTERVAL_MS
                && activeKeyPath != null && prefs != null) {
            VideoItem cur = getCurrentItem();
            if (cur != null && !cur.isVaultItem) {
                long len = Math.max(totalLen, cur.duration);
                if (len <= 3000L || posMs < len - 1500L) {
                    prefs.savePosition(activeKeyPath, posMs);
                    lastAutoSaveElapsedMs = now;
                }
            }
        }
        if (hudControlsShowing && !isDraggingSeek && !isSwipeSeeking && !seekCoordinator.shouldIgnoreTimeChanged(posMs, now)) {
            if (seekBar != null) seekBar.setProgress((int) posMs);
            long sec = Math.max(0L, posMs) / 1000L;
            if (sec != lastDisplayedPosSec) {
                lastDisplayedPosSec = sec;
                if (tvCurrentTime != null) tvCurrentTime.setText(fmt(posMs));
                if (tvRemainingTime != null) tvRemainingTime.setText(formatEndTime(posMs, totalLen));
            }
        }
    }

    // --- ZERO-POP AUDIO RAMP ---

    private void cancelVolumeRamp() {
        pauseFadePending = false;
        if (volumeRampAnimator != null) {
            volumeRampAnimator.cancel();
            volumeRampAnimator = null;
        }
    }

    private void applyVolumeImmediate(double vol) {
        cancelVolumeRamp();
        float clamped = (float) Math.max(0.0, Math.min(200.0, vol));
        currentAppliedVolume = clamped;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                mpv.setPropertyDouble("volume", clamped);
            } catch (Throwable ignored) {}
        }
    }

    private long resolveAntiPopRampMs(long fallbackMs) {
        if (prefs != null && prefs.isStartupFadeEnabled()) {
            return Math.max(60L, Math.min(650L, prefs.getStartupFadeMs()));
        }
        return fallbackMs;
    }

    private void triggerStartupAudioRampIfNeeded() {
        if (!audioMutedForStartupRamp || startupRampTriggered || mpv == null) return;
        if (isDraggingSeek || isSwipeSeeking) {
            // Defer ramp until the user finishes dragging instead of latching permanently muted
            return;
        }
        startupRampTriggered = true;
        audioMutedForStartupRamp = false;
        if (isMuted || isPausedByUser) {
            applyVolumeImmediate(0.0);
            return;
        }
        final float targetVol = Math.max(0f, Math.min(200f, volumeBoost));
        rampVolumeTo(0f, targetVol, resolveAntiPopRampMs(DEFAULT_ANTI_POP_RAMP_MS));
    }

    private void rampVolumeTo(float fromVol, float targetVol, long durationMs) {
        cancelVolumeRamp();
        if (mpv == null) return;
        float safeFrom = Math.max(0f, Math.min(200f, fromVol));
        float safeTo = Math.max(0f, Math.min(200f, targetVol));
        if (durationMs <= 0L || Math.abs(safeTo - safeFrom) < 0.5f) {
            applyVolumeImmediate(safeTo);
            return;
        }
        currentAppliedVolume = safeFrom;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try { mpv.setPropertyDouble("volume", safeFrom); } catch (Throwable ignored) {}
            }
        }
        final long[] lastPushMs = {SystemClock.elapsedRealtime()};
        volumeRampAnimator = ValueAnimator.ofFloat(safeFrom, safeTo);
        volumeRampAnimator.setDuration(durationMs);
        // Gentle ease-in avoids the sharp initial step that causes clicks on startup/resume
        volumeRampAnimator.setInterpolator(new android.view.animation.AccelerateInterpolator(1.4f));
        volumeRampAnimator.addUpdateListener(anim -> {
            if (mpv == null || (safeTo > safeFrom && (isMuted || isPausedByUser))) {
                cancelVolumeRamp();
                return;
            }
            float val = (float) anim.getAnimatedValue();
            boolean isFinal = anim.getAnimatedFraction() >= 0.999f;
            long now = SystemClock.elapsedRealtime();
            if (!isFinal && now - lastPushMs[0] < 30L) {
                return;
            }
            lastPushMs[0] = now;
            currentAppliedVolume = val;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyDouble("volume", val); } catch (Throwable ignored) {}
                }
            }
        });
        volumeRampAnimator.start();
    }

    private void fadeOutAndPause(Runnable onComplete) {
        cancelVolumeRamp();
        if (mpv == null || isMuted || currentAppliedVolume <= 1f) {
            onComplete.run();
            return;
        }
        pauseFadePending = true;
        float startVol = Math.max(0f, Math.min(200f, currentAppliedVolume));
        final long[] lastPushMs = {SystemClock.elapsedRealtime()};
        volumeRampAnimator = ValueAnimator.ofFloat(startVol, 0f);
        volumeRampAnimator.setDuration(PAUSE_FADE_OUT_MS);
        volumeRampAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator());
        volumeRampAnimator.addUpdateListener(anim -> {
            if (!pauseFadePending || mpv == null) return;
            float val = (float) anim.getAnimatedValue();
            boolean isFinal = anim.getAnimatedFraction() >= 0.999f;
            long now = SystemClock.elapsedRealtime();
            if (!isFinal && now - lastPushMs[0] < 30L) {
                return;
            }
            lastPushMs[0] = now;
            currentAppliedVolume = val;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyDouble("volume", val); } catch (Throwable ignored) {}
                }
            }
        });
        volumeRampAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean cancelled = false;
            @Override public void onAnimationCancel(android.animation.Animator animation) {
                cancelled = true;
            }
            @Override public void onAnimationEnd(android.animation.Animator animation) {
                if (!cancelled && pauseFadePending) {
                    pauseFadePending = false;
                    onComplete.run();
                }
            }
        });
        volumeRampAnimator.start();
    }

    private void applySwPerformanceTuning(boolean isSw) {
        if (lastAppliedSwPerfTuning != null && lastAppliedSwPerfTuning == isSw) return;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                mpv.setPropertyString("vd-lavc-skiploopfilter", isSw ? "nonref" : "default");
                mpv.setPropertyString("vd-lavc-framedrop", isSw ? "nonref" : "none");
                mpv.setPropertyString("framedrop", "vo");
                swPerfTuningApplied = isSw;
                lastAppliedSwPerfTuning = isSw;
            } catch (Throwable ignored) {}
        }
    }

    // --- MEDIA SESSION & RECEIVERS ---

    private void setupMediaSession() {
        mediaSession = PlayerMediaSessionHelper.createMediaSession(this, new PlayerMediaSessionHelper.SessionActions() {
            @Override public void onPlay() { resumePlayback(); }
            @Override public void onPause() { pausePlayback(); }
            @Override public void onSkipToNext() { switchNextVideo(); }
            @Override public void onSkipToPrevious() { switchPrevVideo(); }
            @Override public void onFastForward() { stepSeekBy(prefs.getSeekSec() * 1000L); }
            @Override public void onRewind() { stepSeekBy(-prefs.getSeekSec() * 1000L); }
            @Override public void onSeekTo(long pos) { seekToPosition(pos); }
        });
        if (mediaSession != null) {
            NexaPlaybackEngineHolder.get().mediaSession = mediaSession;
        }
    }

    private void updateMediaSessionState(int state) {
        PlayerMediaSessionHelper.updateMediaSessionState(mediaSession, state, getCurrentPositionMs(), currentSpeed);
    }

    private void updateMediaSessionMetadata(VideoItem item) {
        PlayerMediaSessionHelper.updateMediaSessionMetadata(mediaSession, item, totalLen);
    }

    private void registerNoisyReceiver() {
        if (noisyReceiverRegistered) return;
        try {
            IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            ContextCompat.registerReceiver(this, noisyReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
            noisyReceiverRegistered = true;
        } catch (Exception ignored) {}
    }

    private void registerPipControlReceiver() {
        if (pipReceiverRegistered) return;
        try {
            IntentFilter f = new IntentFilter(ACTION_PIP_CONTROL);
            ContextCompat.registerReceiver(this, pipControlReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED);
            pipReceiverRegistered = true;
        } catch (Exception ignored) {}
    }

    // --- LAUNCH & ORIENTATION ---

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        boolean reattachIntent = intent != null && intent.getBooleanExtra("reattach_bg_session", false);
        if (intent != null) intent.removeExtra("reattach_bg_session");
        handleLaunchIntent(intent);
        if (needsAppLockAuth() || needsVaultReauth()) {
            boolean wantAttach = reattachIntent || NexaPlaybackEngineHolder.get().hasActiveSession;
            enforceSecurityGateIfNeeded(wantAttach, !wantAttach);
            return;
        }
        if (tryAttachExistingBackgroundSession(reattachIntent)) {
            updateBgPlayTint();
            applyOrientationHudLayout();
            applyResponsivePlayerPanelLayout();
            applyHudTransforms();
            return;
        }
        videoDisplayEnabled = true;
        NexaPlaybackEngineHolder.get().loadingMediaInFlight = false;
        playCurrentIndex();
    }

    private boolean isCurrentOrHolderVaultItem() {
        VideoItem cur = getCurrentItem();
        if (cur != null && cur.isVaultItem) return true;
        if (activeVaultItem != null) return true;
        return NexaPlaybackEngineHolder.get().activeIsVaultItem;
    }

    private boolean needsAppLockAuth() {
        return prefs != null && prefs.isAppLockEnabled() && !MainActivity.isAppSessionUnlocked();
    }

    private boolean needsVaultReauth() {
        return isCurrentOrHolderVaultItem()
                && NexaPlaybackEngineHolder.get().activeVaultSessionGen != NexaApp.getSessionGeneration();
    }

    private void enforceSecurityGateIfNeeded(boolean attachPending, boolean playPending) {
        boolean needApp = needsAppLockAuth();
        boolean needVault = needsVaultReauth();
        if (!needApp && !needVault) {
            if (securityGateBlocking) releaseSecurityGate();
            return;
        }
        securityGateBlocking = true;
        if (attachPending) pendingAttachAfterGate = true;
        if (playPending) pendingPlayAfterGate = true;
        updateVaultSecurityFlagsByFlag(isCurrentOrHolderVaultItem() || needApp);
        if (playerSecurityShield != null) {
            playerSecurityShield.setVisibility(View.VISIBLE);
            playerSecurityShield.bringToFront();
        }
        if (mpvSurfaceView != null) {
            mpvSurfaceView.setVisibility(View.INVISIBLE);
        }
        detachMpvSurface();
        promptSecurityGateStep();
    }

    private void promptSecurityGateStep() {
        if (securityPromptShowing || isFinishing() || isDestroyed()) return;
        if (needsAppLockAuth()) {
            try {
                if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        != BiometricManager.BIOMETRIC_SUCCESS) {
                    MainActivity.markAppSessionUnlocked();
                    promptSecurityGateStep();
                    return;
                }
                securityPromptShowing = true;
                new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                        securityPromptShowing = false;
                        MainActivity.markAppSessionUnlocked();
                        promptSecurityGateStep();
                    }
                    @Override public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                        securityPromptShowing = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_USER_CANCELED) {
                            finish();
                        } else {
                            UiHelper.showDialog(UiHelper.dialogBuilder(PlayerActivity.this)
                                    .setTitle("Zynk Player Locked")
                                    .setMessage("Verify biometrics to continue playback.")
                                    .setCancelable(false)
                                    .setPositiveButton("Unlock", (d, w) -> promptSecurityGateStep())
                                    .setNegativeButton("Exit", (d, w) -> finish()));
                        }
                    }
                }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                        .setTitle("Unlock Zynk Player")
                        .setSubtitle("Verify to access your playback session")
                        .setNegativeButtonText("Exit")
                        .build());
            } catch (Exception ignored) {
                securityPromptShowing = false;
                finish();
            }
            return;
        }
        if (needsVaultReauth()) {
            if (vaultManager == null || !vaultManager.hasPin()) {
                NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
                releaseSecurityGate();
                return;
            }
            boolean canBio = false;
            try {
                canBio = prefs != null && prefs.isVaultBiometricEnabled()
                        && BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        == BiometricManager.BIOMETRIC_SUCCESS;
            } catch (Exception ignored) {}
            if (canBio) {
                securityPromptShowing = true;
                try {
                    new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
                        @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                            securityPromptShowing = false;
                            vaultManager.resetPinLockout();
                            NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
                            releaseSecurityGate();
                        }
                        @Override public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                            securityPromptShowing = false;
                            if (isFinishing() || isDestroyed()) return;
                            if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) {
                                showVaultPinReauthDialog();
                            } else if (errorCode == BiometricPrompt.ERROR_USER_CANCELED) {
                                finish();
                            } else {
                                showVaultPinReauthDialog();
                            }
                        }
                    }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                            .setTitle("Private Vault Locked")
                            .setSubtitle("Authenticate to resume private video")
                            .setNegativeButtonText("Enter Vault PIN")
                            .build());
                    return;
                } catch (Exception ignored) {
                    securityPromptShowing = false;
                }
            }
            showVaultPinReauthDialog();
            return;
        }
        releaseSecurityGate();
    }

    private void showVaultPinReauthDialog() {
        if (securityPromptShowing || isFinishing() || isDestroyed()) return;
        securityPromptShowing = true;
        final EditText etPin = UiHelper.styledInput(this, "4-digit Vault PIN", null);
        etPin.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        etPin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});

        final AlertDialog dlg = UiHelper.dialogBuilder(this)
                .setTitle("Private Vault PIN Required")
                .setMessage("Enter your Vault PIN to continue playback.")
                .setView(UiHelper.wrapDialogInput(this, etPin))
                .setCancelable(false)
                .setPositiveButton("Unlock", null)
                .setNegativeButton("Exit", (d, w) -> {
                    securityPromptShowing = false;
                    finish();
                })
                .create();
        registerActiveDialog(dlg);
        dlg.setOnShowListener(d -> {
            android.widget.Button okBtn = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            if (okBtn == null) return;
            okBtn.setOnClickListener(v -> {
                String pin = etPin.getText() != null ? etPin.getText().toString().trim() : "";
                if (pin.length() != 4) {
                    etPin.setError("Enter 4-digit PIN");
                    return;
                }
                okBtn.setEnabled(false);
                playerBgExec.execute(() -> {
                    VaultManager.PinCheckResult res = vaultManager.checkPinWithLockout(pin);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        okBtn.setEnabled(true);
                        if (res.success) {
                            dlg.dismiss();
                            securityPromptShowing = false;
                            NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
                            releaseSecurityGate();
                        } else if (res.lockedOut) {
                            long secs = Math.max(1L, (res.lockoutRemainingMs + 999L) / 1000L);
                            etPin.setText("");
                            etPin.setError("Too many wrong attempts. Wait " + secs + "s");
                        } else {
                            etPin.setText("");
                            etPin.setError("Incorrect PIN (" + res.remainingAttempts + " attempts left)");
                        }
                    });
                });
            });
        });
        try { dlg.show(); } catch (Exception ignored) { securityPromptShowing = false; }
    }

    private void releaseSecurityGate() {
        securityGateBlocking = false;
        securityPromptShowing = false;
        if (playerSecurityShield != null) {
            playerSecurityShield.setVisibility(View.GONE);
        }
        if (mpvSurfaceView != null) {
            mpvSurfaceView.setVisibility(View.VISIBLE);
        }
        updateVaultSecurityFlagsByFlag(isCurrentOrHolderVaultItem());
        boolean doPlay = pendingPlayAfterGate;
        boolean doAttach = pendingAttachAfterGate;
        pendingPlayAfterGate = false;
        pendingAttachAfterGate = false;
        if (doPlay) {
            playCurrentIndex();
            return;
        }
        if (doAttach) {
            if (!hasStartedPlayback && tryAttachExistingBackgroundSession(true)) {
                updateBgPlayTint();
                applyOrientationHudLayout();
                applyResponsivePlayerPanelLayout();
                if (isBgPlay) ensureBgNotificationPermissionIfNeeded();
                return;
            }
            NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
            Surface validSurface = getValidMpvSurface();
            if (mpv != null && mpv.isInitialized() && surfaceCreated && validSurface != null && !h.surfaceAttached) {
                attachMpvSurface(validSurface, mpvSurfaceView.getWidth(), mpvSurfaceView.getHeight());
            }
            updateBgPlayTint();
            applyOrientationHudLayout();
            applyResponsivePlayerPanelLayout();
        }
    }

    static boolean isSafeExternalFilePath(Context ctx, @Nullable String rawPath) {
        if (ctx == null || rawPath == null || rawPath.isEmpty()) return false;
        try {
            String target = new File(rawPath).getCanonicalPath();
            File filesDir = ctx.getFilesDir();
            if (filesDir != null) {
                String filesCanon = filesDir.getCanonicalPath();
                if (target.equals(filesCanon) || target.startsWith(filesCanon + File.separator)) return false;
            }
            String dataDir = ctx.getApplicationInfo().dataDir;
            if (dataDir != null && !dataDir.isEmpty()) {
                String dataCanon = new File(dataDir).getCanonicalPath();
                if (target.equals(dataCanon) || target.startsWith(dataCanon + File.separator)) return false;
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void handleLaunchIntent(Intent intent) {
        if (intent == null) return;
        launchedFromResume = intent.getBooleanExtra("from_resume", false);
        Uri data = intent.getData();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && data != null) {
            VideoItem ext = new VideoItem();
            ext.title = resolveDisplayName(data);
            if ("file".equalsIgnoreCase(data.getScheme()) && data.getPath() != null) {
                if (!isSafeExternalFilePath(this, data.getPath())) {
                    Toast.makeText(this, "Access to private app path denied", Toast.LENGTH_SHORT).show();
                    finish();
                    return;
                }
                ext.path = data.getPath();
            } else {
                ext.path = data.toString();
            }
            PlaylistHolder.currentList = new ArrayList<>();
            PlaylistHolder.currentList.add(ext);
            PlaylistHolder.currentIndex = 0;
        } else if (PlaylistHolder.currentList.isEmpty() && intent.hasExtra("fallback_path")) {
            VideoItem fb = new VideoItem();
            String fbPath = intent.getStringExtra("fallback_path");
            if (fbPath != null && fbPath.startsWith("/") && !isSafeExternalFilePath(this, fbPath)) {
                return;
            }
            fb.path = fbPath;
            fb.title = intent.getStringExtra("fallback_title");
            PlaylistHolder.currentList.add(fb);
            PlaylistHolder.currentIndex = 0;
        }
    }

    private String resolveDisplayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) return n;
            }
        } catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last != null && !last.isEmpty() ? last : "Media";
    }

    private File copyUriToCache(Uri uri, String fileName) {
        long maxBytes = (fileName != null && fileName.startsWith("ext_sub_"))
                ? (20L * 1024L * 1024L)
                : (256L * 1024L * 1024L);
        String safeName = (fileName != null ? fileName : "media").replaceAll("[^a-zA-Z0-9._-]", "_");
        String uriPrefix;
        try {
            byte[] dig = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(12);
            for (int i = 0; i < 6; i++) {
                sb.append(Character.forDigit((dig[i] >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(dig[i] & 0xF, 16));
            }
            uriPrefix = sb.toString() + "_";
        } catch (Exception e) {
            uriPrefix = Integer.toHexString(uri.toString().hashCode()) + "_";
        }
        File out = new File(getCacheDir(), uriPrefix + safeName);
        long copied = 0L;
        try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream fos = new FileOutputStream(out)) {
            if (in == null) return null;
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) {
                copied += n;
                if (copied > maxBytes) {
                    out.delete();
                    return null;
                }
                fos.write(buf, 0, n);
            }
            return out;
        } catch (Exception e) {
            out.delete();
            return null;
        }
    }

    private static final String[] DECODER_NAMES = {"Auto", "HW", "HW+", "SW"};

    private void applyPlayerThemeColors() {
        if (prefs == null) return;
        int accent = prefs.getAccentColor();
        if (lastAppliedAccentColor != accent) {
            lastAppliedAccentColor = accent;
            if (btnPlayPause != null) {
                btnPlayPause.setBackground(ContextCompat.getDrawable(this, R.drawable.bg_player_btn_press));
                btnPlayPause.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            }
            if (btnUnlock != null) {
                btnUnlock.setBackground(NexaTheme.ovalShape(accent));
                btnUnlock.setImageTintList(ColorStateList.valueOf(Color.WHITE));
            }
            if (tvFastBadge != null) tvFastBadge.setTextColor(accent);
            if (tvAbBadge != null) tvAbBadge.setTextColor(accent);
            if (ivStartOverRefresh != null) ivStartOverRefresh.setImageTintList(ColorStateList.valueOf(accent));
            if (seekBar != null) {
                android.graphics.drawable.GradientDrawable trackBg = NexaTheme.roundedShape(0x40FFFFFF, UiHelper.dp(this, 3));
                android.graphics.drawable.GradientDrawable progFill = NexaTheme.roundedShape(accent, UiHelper.dp(this, 3));
                android.graphics.drawable.ClipDrawable clipProg = new android.graphics.drawable.ClipDrawable(
                        progFill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
                android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(
                        new android.graphics.drawable.Drawable[]{trackBg, clipProg});
                layers.setId(0, android.R.id.background);
                layers.setId(1, android.R.id.progress);
                seekBar.setProgressDrawable(layers);
                int thumbSizePx = UiHelper.dp(this, 16);
                int sidePadPx = UiHelper.dp(this, 11);
                seekBar.setPadding(sidePadPx, 0, sidePadPx, 0);
                seekBar.setThumb(NexaTheme.ovalStrokeShape(accent, 0xFFF8F8F8, UiHelper.dp(this, 2.5f), thumbSizePx));
                seekBar.setThumbOffset(thumbSizePx / 2);
            }
        }
        updateDecoderBadgeUi();
        updateSpeedBadgeUi();
        updateBgPlayTint();
        syncMuteUiOnly();
        applyNightModeOverlay();
    }

    private void updateDecoderBadgeUi() {
        if (tvDecoderBadge == null || prefs == null) return;
        int accent = prefs.getAccentColor();
        int d = getActiveDecoderMode();
        if (d == lastBadgeDecoderMode && accent == lastBadgeAccent) return;
        lastBadgeDecoderMode = d;
        lastBadgeAccent = accent;
        int accentSoft = prefs.getAccentSoftColor();
        String lbl = (d >= 0 && d < DECODER_NAMES.length) ? DECODER_NAMES[d] : "Auto";
        tvDecoderBadge.setText(lbl);
        tvDecoderBadge.setTextColor(accent);
        tvDecoderBadge.setBackground(NexaTheme.roundedShape(accentSoft, UiHelper.dp(this, 4)));
    }

    private void updateSpeedBadgeUi() {
        if (tvSpeedLabel == null || prefs == null) return;
        boolean customSpeed = Math.abs(currentSpeed - 1.0f) > 0.02f;
        if (customSpeed) {
            tvSpeedLabel.setTextColor(prefs.getAccentColor());
            String s = Math.abs(currentSpeed - Math.round(currentSpeed)) < 0.02f
                    ? (Math.round(currentSpeed) + "x")
                    : (String.format(Locale.US, "%.2fx", currentSpeed).replaceAll("0+x$", "x"));
            tvSpeedLabel.setText(s);
            tvSpeedLabel.setVisibility(View.VISIBLE);
            if (ivFloatSpeedIcon != null) ivFloatSpeedIcon.setVisibility(View.GONE);
        } else {
            tvSpeedLabel.setVisibility(View.GONE);
            if (ivFloatSpeedIcon != null) ivFloatSpeedIcon.setVisibility(View.VISIBLE);
        }
    }

    private void applyNightModeOverlay() {
        if (nightOverlay == null) return;
        if (!isNightMode) {
            nightOverlay.setVisibility(View.GONE);
            return;
        }
        int pct = prefs != null ? prefs.getNightModeIntensity() : 40;
        int alpha = Math.max(25, Math.min(220, Math.round(pct * 2.55f)));
        nightOverlay.setBackgroundColor(Color.argb(alpha, 25, 7, 0));
        nightOverlay.setVisibility(View.VISIBLE);
    }

    private void updateTitleUi(@Nullable String title) {
        String safe = (title != null && !title.isEmpty()) ? title : "Media";
        if (tvPlayerTitle != null) tvPlayerTitle.setText(safe);
    }

    private void updateBgPlayTint() {
        int accent = prefs != null ? prefs.getAccentColor() : NexaTheme.accent(PrefsManager.ACCENT_ORANGE);
        int color = isBgPlay ? accent : 0xE6F8F8F8;
        if (btnFloatBgPlay != null) {
            btnFloatBgPlay.setImageTintList(ColorStateList.valueOf(color));
        }
    }

    private void syncMuteUiOnly() {
        int accent = prefs != null ? prefs.getAccentColor() : NexaTheme.accent(PrefsManager.ACCENT_ORANGE);
        int res = isMuted ? R.drawable.ic_mute : R.drawable.ic_volume;
        int tint = isMuted ? accent : 0xFFF8F8F8;
        if (btnPlayerMute != null) {
            btnPlayerMute.setImageResource(res);
            btnPlayerMute.setImageTintList(ColorStateList.valueOf(tint));
        }
    }

    private void syncStateToEngineHolder() {
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        if (mediaSession != null) h.mediaSession = mediaSession;
        h.focusListener = focusListener;
        h.audioFocusRequestObj = audioFocusRequestObj;
        h.hasAudioFocus = hasAudioFocus;
        h.hasActiveSession = hasActivePlayer();
        h.isPausedByUser = isPausedByUser;
        h.isMuted = isMuted;
        h.isEnded = isEnded;
        h.pendingResumeApplied = pendingResumeApplied;
        h.loadingMediaInFlight = loadingMediaInFlight;
        h.internalPauseForTransition = internalPauseForTransition;
        h.volumeBoost = volumeBoost;
        h.eqPresetIndex = eqPresetIndex;
        h.activeDecoder = activeDecoder;
        h.repeatMode = repeatMode;
        h.ratioMode = ratioMode;
        h.videoRotationDeg = videoRotationDeg;
        h.isMirrored = isMirrored;
        h.isNightMode = isNightMode;
        h.zoomScale = zoomScale;
        h.panX = panX;
        h.panY = panY;
        h.currentSpeed = currentSpeed;
        h.audioDelayMs = audioDelayMs;
        h.subDelayMs = subDelayMs;
        h.subSpeedPercent = subSpeedPercent;
        h.abStartMs = abStartMs;
        h.abEndMs = abEndMs;
        h.totalLen = totalLen;
        h.lastPosMs = lastKnownPosMs;
        h.videoWidth = videoWidth;
        h.videoHeight = videoHeight;
        h.pixelRatio = pixelRatio;
        h.activePlayPath = activePlayPath;
        h.usingExternalSubtitle = usingExternalSubtitle;
        h.externalSubtitleName = externalSubtitleName;
        h.activeExternalCues = activeExternalCues;
        h.activeExternalAudioPath = activeExternalAudioPath;
        VideoItem cur = getCurrentItem();
        if (cur != null) {
            h.activeIsVaultItem = cur.isVaultItem;
            h.activeKeyPath = cur.path;
            h.activeTitle = cur.title;
            h.activeFolderName = resolveFolderName(cur);
        } else {
            h.activeIsVaultItem = false;
        }
    }

    private void updateVaultSecurityFlagsByFlag(boolean isVaultItem) {
        if (isVaultItem) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    private void ensureBgNotificationPermissionIfNeeded() {
        if (bgNotifPromptedThisLaunch || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            bgNotifPromptedThisLaunch = true;
            NexaApp.suppressNextBackgroundLock();
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_POST_NOTIF_BG);
        }
    }

    private boolean tryAttachExistingBackgroundSession(boolean fromNotifIntent) {
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        if (!h.hasActiveSession || h.mpv == null || !h.mpvInitialized) return false;
        VideoItem cur = getCurrentItem();
        String keyPath = cur != null ? cur.path : h.activeKeyPath;
        if (fromNotifIntent) {
            if (h.activeKeyPath == null || h.activeKeyPath.isEmpty()) return false;
            if (cur != null && cur.path != null && !cur.path.equals(h.activeKeyPath)) return false;
        } else if (!h.isSessionAliveFor(keyPath)) {
            return false;
        }

        mpv = h.mpv;
        if (!mpvObserverAttached) {
            synchronized (h.mpvLock) {
                if (mpv != null && mpv.isInitialized() && !mpvObserverAttached) {
                    try {
                        mpv.addObserver(mpvEventObserver);
                        mpv.addLogObserver(mpvLogObserver);
                        mpvObserverAttached = true;
                    } catch (Throwable ignored) {}
                }
            }
        }
        mediaSession = h.mediaSession;
        focusListener = h.focusListener;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && h.audioFocusRequestObj instanceof AudioFocusRequest) {
            audioFocusRequestObj = (AudioFocusRequest) h.audioFocusRequestObj;
        }
        hasAudioFocus = h.hasAudioFocus;
        isPausedByUser = h.isPausedByUser;
        isMuted = h.isMuted;
        isEnded = h.isEnded;
        volumeBoost = h.volumeBoost;
        eqPresetIndex = h.eqPresetIndex;
        activeDecoder = h.activeDecoder;
        activeEngineSlot = MediaProbeHelper.slotForDecoder(activeDecoder);
        repeatMode = h.repeatMode;
        ratioMode = h.ratioMode;
        videoRotationDeg = h.videoRotationDeg;
        isMirrored = h.isMirrored;
        isNightMode = h.isNightMode;
        zoomScale = h.zoomScale;
        panX = h.panX;
        panY = h.panY;
        currentSpeed = h.currentSpeed;
        audioDelayMs = h.audioDelayMs;
        subDelayMs = h.subDelayMs;
        subSpeedPercent = h.subSpeedPercent;
        abStartMs = h.abStartMs;
        abEndMs = h.abEndMs;
        totalLen = Math.max(h.totalLen, h.getTotalDurationMs());
        lastKnownPosMs = h.getCurrentPositionMs();
        videoWidth = h.videoWidth;
        videoHeight = h.videoHeight;
        pixelRatio = h.pixelRatio;
        activePlayPath = h.activePlayPath;
        activeKeyPath = h.activeKeyPath;
        usingExternalSubtitle = h.usingExternalSubtitle;
        externalSubtitleName = h.externalSubtitleName;
        activeExternalCues = h.activeExternalCues;
        activeExternalAudioPath = h.activeExternalAudioPath;
        hasStartedPlayback = true;
        pendingResumeApplied = true;
        pendingResumeMs = 0L;
        resumeSeekPending = false;
        detachedToBgService = false;
        isBgPlay = h.bgServiceActive || (prefs != null && prefs.isBgAudioDefault());

        h.setHeadlessMode(getApplicationContext(), false);
        updateVaultSecurityFlagsByFlag(cur != null ? cur.isVaultItem : h.activeIsVaultItem);
        if (mediaSession == null) setupMediaSession();
        String displayTitle = cur != null && cur.title != null ? cur.title : h.activeTitle;
        updateTitleUi(displayTitle);
        if (cur != null) applyResolvedOrientation(cur);

        Surface validSurface = getValidMpvSurface();
        if (surfaceCreated && validSurface != null) {
            attachMpvSurface(validSurface, mpvSurfaceView.getWidth(), mpvSurfaceView.getHeight());
        }
        applyMpvRatioAndTransform();
        applyMpvVideoFilters();
        long pos = getCurrentPositionMs();
        long dur = getTotalLengthMs();
        totalLen = dur;
        if (seekBar != null) {
            seekBar.setMax((int) Math.max(1000L, dur));
            seekBar.setProgress((int) pos);
        }
        if (tvCurrentTime != null) tvCurrentTime.setText(fmt(pos));
        if (tvRemainingTime != null) tvRemainingTime.setText(formatEndTime(pos, dur));
        boolean playing = h.isPlaybackRunning();
        if (!playing && !h.isPausedByUser && !h.isEnded) {
            isPausedByUser = false;
            pendingResumeOnSurfaceAttach = !h.surfaceAttached || "null".equals(h.lastAppliedVo);
            if (!pendingResumeOnSurfaceAttach) {
                resumePlayback();
            }
        } else {
            isPausedByUser = !playing;
        }
        boolean showPlayingUi = playing || (!isPausedByUser && !isEnded);
        if (btnPlayPause != null) btnPlayPause.setImageResource(showPlayingUi ? R.drawable.ic_pause : R.drawable.ic_play);
        syncAudioFocusPolicy(showPlayingUi);
        syncMuteUiOnly();
        updateDecoderBadgeUi();
        updateSpeedBadgeUi();
        applyNightModeOverlay();
        updateAbBadgeUi();
        updateBgPlayTint();
        updatePipParams();
        return true;
    }

    // --- AUDIO FOCUS POLICY ---

    private void ensureAudioFocusListener() {
        if (focusListener != null) return;
        focusListener = focusChange -> {
            if (isFinishing() || isDestroyed()) return;
            if (prefs != null && !prefs.isAudioFocus()) return;
            if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
                pausedByTransientFocus = false;
                hasAudioFocus = false;
                if (isPlaybackRunning() || !isPausedByUser) {
                    pausePlayback();
                }
            } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
                if (isPlaybackRunning()) {
                    pausedByTransientFocus = true;
                    pausePlayback();
                }
            } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
                hasAudioFocus = true;
                if (pausedByTransientFocus && isPausedByUser) {
                    pausedByTransientFocus = false;
                    resumePlayback();
                }
            }
        };
    }

    private void requestAudioFocusIfEnabled() {
        boolean wantFocus = prefs == null || prefs.isAudioFocus();
        if (!wantFocus) {
            abandonManualAudioFocus();
            return;
        }
        if (hasAudioFocus) return;
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        ensureAudioFocusListener();
        int res;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequestObj == null) {
                android.media.AudioAttributes sysAttrs = new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build();
                audioFocusRequestObj = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(sysAttrs)
                        .setAcceptsDelayedFocusGain(false)
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusListener, handler)
                        .build();
            }
            res = am.requestAudioFocus(audioFocusRequestObj);
        } else {
            res = am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasAudioFocus = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
        NexaPlaybackEngineHolder.get().focusListener = focusListener;
        NexaPlaybackEngineHolder.get().audioFocusRequestObj = audioFocusRequestObj;
        NexaPlaybackEngineHolder.get().hasAudioFocus = hasAudioFocus;
    }

    private void abandonManualAudioFocus() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequestObj != null) {
                    am.abandonAudioFocusRequest(audioFocusRequestObj);
                } else if (focusListener != null) {
                    am.abandonAudioFocus(focusListener);
                }
            } catch (Exception ignored) {}
        }
        hasAudioFocus = false;
        NexaPlaybackEngineHolder.get().hasAudioFocus = false;
    }

    private void syncAudioFocusPolicy(boolean currentlyStartingOrPlaying) {
        boolean wantFocus = prefs == null || prefs.isAudioFocus();
        if (wantFocus && currentlyStartingOrPlaying) {
            requestAudioFocusIfEnabled();
        } else if (!wantFocus) {
            abandonManualAudioFocus();
        }
    }

    // --- PLAY / PAUSE / RESUME ---

    private boolean isPlaybackRunning() {
        return NexaPlaybackEngineHolder.get().isPlaybackRunning();
    }

    private void pausePlayback() {
        pausePlayback(false);
    }

    private void pausePlayback(boolean immediate) {
        isPausedByUser = true;
        internalPauseForTransition = false;
        expectingUnpause = false;
        expectingUnpauseUntilMs = 0L;
        pendingResumeOnSurfaceAttach = false;
        pendingPausedFrameRefresh = false;
        handler.removeCallbacks(surfaceResumeRun);
        handler.removeCallbacks(hideRun);
        if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_play);
        updateMediaSessionState(PlaybackState.STATE_PAUSED);
        final Runnable doPause = () -> {
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized() && isPausedByUser) {
                    try { mpv.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
            if (!pausedByTransientFocus) {
                abandonManualAudioFocus();
            }
            if (NexaPlaybackEngineHolder.get().bgServiceActive) {
                NexaPlaybackService.updateIfRunning(this);
            }
            updatePipParams();
        };
        if (immediate || mpv == null || isMuted || !isPlaybackRunning()) {
            cancelVolumeRamp();
            doPause.run();
        } else {
            fadeOutAndPause(doPause);
        }
    }

    private void resumePlayback() {
        handler.removeCallbacks(surfaceResumeRun);
        internalPauseForTransition = false;
        pendingResumeOnSurfaceAttach = false;
        expectingUnpause = true;
        expectingUnpauseUntilMs = SystemClock.elapsedRealtime() + 1500L;
        boolean useFade = prefs != null && prefs.isStartupFadeEnabled();
        if (isEnded) {
            isEnded = false;
            mpvMediaEndedSent = false;
            if (mpv != null && mpv.isInitialized()) {
                syncAudioFocusPolicy(true);
                dispatchMpvSeek(0L, true);
                isPausedByUser = false;
                if (isMuted) {
                    applyVolumeImmediate(0.0);
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                        }
                    }
                } else {
                    audioMutedForStartupRamp = false;
                    startupRampTriggered = true;
                    if (useFade) {
                        applyVolumeImmediate(0.0);
                        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                            if (mpv != null && mpv.isInitialized()) {
                                try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                            }
                        }
                        rampVolumeTo(0f, volumeBoost, resolveAntiPopRampMs(DEFAULT_ANTI_POP_RAMP_MS));
                    } else {
                        applyVolumeImmediate(volumeBoost);
                        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                            if (mpv != null && mpv.isInitialized()) {
                                try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
                if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_pause);
                updateMediaSessionState(PlaybackState.STATE_PLAYING);
                syncStateToEngineHolder();
                updatePipParams();
                return;
            }
            playCurrentIndex();
            return;
        }
        isPausedByUser = false;
        pausedByTransientFocus = false;
        pendingPausedFrameRefresh = false;
        syncAudioFocusPolicy(true);
        if (mpv != null && mpv.isInitialized()) {
            // Keep af graph untouched on resume to avoid audible buffer discontinuities
            if (isMuted || isDraggingSeek || isSwipeSeeking) {
                applyVolumeImmediate(0.0);
                synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                    if (mpv != null && mpv.isInitialized()) {
                        try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                    }
                }
            } else if (pauseFadePending) {
                audioMutedForStartupRamp = false;
                startupRampTriggered = true;
                cancelVolumeRamp();
                if (useFade) {
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                        }
                    }
                    rampVolumeTo(currentAppliedVolume, volumeBoost, resolveAntiPopRampMs(SEEK_RESUME_FADE_MS));
                } else {
                    applyVolumeImmediate(volumeBoost);
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                        }
                    }
                }
            } else {
                audioMutedForStartupRamp = false;
                startupRampTriggered = true;
                if (useFade) {
                    applyVolumeImmediate(0.0);
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                        }
                    }
                    rampVolumeTo(0f, volumeBoost, resolveAntiPopRampMs(DEFAULT_ANTI_POP_RAMP_MS));
                } else {
                    applyVolumeImmediate(volumeBoost);
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyBoolean("pause", false); } catch (Throwable ignored) {}
                        }
                    }
                }
            }
        }
        if (btnPlayPause != null) btnPlayPause.setImageResource(R.drawable.ic_pause);
        updateMediaSessionState(PlaybackState.STATE_PLAYING);
        syncStateToEngineHolder();
        if (NexaPlaybackEngineHolder.get().bgServiceActive) {
            NexaPlaybackService.updateIfRunning(this);
        }
        updatePipParams();
    }

    private void applyMuteState() {
        if (mpv != null) {
            if (!isMuted && !isPausedByUser) {
                NexaPlaybackEngineHolder.get().applyAudioFilter(prefs);
            }
            applyVolumeImmediate((isMuted || isPausedByUser) ? 0.0 : volumeBoost);
        }
        syncMuteUiOnly();
        syncStateToEngineHolder();
    }

    // --- ORIENTATION ---

    private void applyInitialLaunchOrientation(@Nullable Intent intent) {
        if (prefs == null) return;
        VideoItem item = null;
        if (PlaylistHolder.currentList != null && PlaylistHolder.currentIndex >= 0
                && PlaylistHolder.currentIndex < PlaylistHolder.currentList.size()) {
            item = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
        }
        if (item == null && intent != null) {
            int kw = intent.getIntExtra("known_width", 0);
            int kh = intent.getIntExtra("known_height", 0);
            if (kw > 0 && kh > 0) {
                VideoItem temp = new VideoItem();
                temp.width = kw;
                temp.height = kh;
                item = temp;
            }
        } else if (item != null && (item.width <= 0 || item.height <= 0) && intent != null) {
            int kw = intent.getIntExtra("known_width", 0);
            int kh = intent.getIntExtra("known_height", 0);
            if (kw > 0 && kh > 0) {
                item.width = kw;
                item.height = kh;
            }
        }
        applyResolvedOrientation(item);
    }

    private String resolveFolderName(VideoItem item) {
        if (item == null) return null;
        if (item.folderName != null && !item.folderName.isEmpty()) return item.folderName;
        if (item.path == null || item.path.startsWith("content://")) return null;
        File parent = new File(item.path).getParentFile();
        return parent != null ? parent.getName() : null;
    }

    private Boolean applyResolvedOrientation(VideoItem item) {
        int om = prefs.getOrientationMode();
        if (om == 1) {
            if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }
            return Boolean.FALSE;
        }
        if (om == 2) {
            if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
            }
            return Boolean.TRUE;
        }
        if (om == 3) {
            if (getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_SENSOR) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR);
            }
            return null;
        }
        if (item != null && item.width > 0 && item.height > 0) {
            boolean portrait = item.height > item.width;
            int targetOrient = portrait
                    ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                    : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
            if (getRequestedOrientation() != targetOrient) {
                setRequestedOrientation(targetOrient);
            }
            return portrait;
        }
        return null;
    }

    private void updateItemDimensionsFromEngine(int vw, int vh) {
        if (vw <= 0 || vh <= 0) return;
        if (prefs.getOrientationMode() == 0 && PlaylistHolder.currentList != null
                && PlaylistHolder.currentIndex >= 0 && PlaylistHolder.currentIndex < PlaylistHolder.currentList.size()) {
            VideoItem cur = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
            if (cur.width <= 0 || cur.height <= 0) {
                cur.width = vw;
                cur.height = vh;
                cur.orientationVerified = true;
                int targetOrient = vh > vw
                        ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
                if (getRequestedOrientation() != targetOrient) {
                    setRequestedOrientation(targetOrient);
                }
            }
        }
    }

    // --- HUD & LAYOUT HELPERS ---

    private static void applyTouchTargetSizeAndMargin(@Nullable View view, int touchSz, int marginStart) {
        if (view != null && view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            if (lp.width != touchSz || lp.height != touchSz || lp.getMarginStart() != marginStart) {
                lp.width = touchSz;
                lp.height = touchSz;
                lp.setMarginStart(marginStart);
                view.setLayoutParams(lp);
            }
        }
    }

    private void applyOrientationHudLayout() {
        boolean isPortrait = getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        int touchSz = UiHelper.dp(this, 48);
        if (floatingActionsRow != null) {
            floatingActionsRow.setVisibility(shortcutsEnabled ? View.VISIBLE : View.GONE);
            int gap = UiHelper.dp(this, isPortrait ? 0 : 4);
            for (int i = 0; i < floatingActionsRow.getChildCount(); i++) {
                View c = floatingActionsRow.getChildAt(i);
                if (c.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) c.getLayoutParams();
                    int wantW = (c == btnFloatSpeed) ? ViewGroup.LayoutParams.WRAP_CONTENT : touchSz;
                    int wantMargin = i == 0 ? 0 : gap;
                    if (lp.width != wantW || lp.height != touchSz || lp.getMarginStart() != wantMargin) {
                        lp.width = wantW;
                        lp.height = touchSz;
                        lp.setMarginStart(wantMargin);
                        c.setLayoutParams(lp);
                    }
                }
            }
        }
        int topIconGap = UiHelper.dp(this, isPortrait ? 0 : 4);
        applyTouchTargetSizeAndMargin(btnScreenshot, touchSz, 0);
        applyTouchTargetSizeAndMargin(btnPlayerMute, touchSz, topIconGap);
        applyTouchTargetSizeAndMargin(btnPlayerRotate, touchSz, topIconGap);
        applyTransportButtonSpacing(isPortrait);
        updateTopHudPosition();
        updateBgPlayTint();
        syncMuteUiOnly();
        updateDecoderBadgeUi();
        updateSpeedBadgeUi();
    }

    private void updateTopHudPosition() {
        if (topHudPill == null) return;
        ViewGroup.LayoutParams rawLp = topHudPill.getLayoutParams();
        if (!(rawLp instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) rawLp;
        int baseTop = Math.max(UiHelper.dp(this, 10), lastTopInset + UiHelper.dp(this, 4));
        int titleBottom = (topArea != null && topTitleRow != null && topTitleRow.getHeight() > 0)
                ? (topArea.getTop() + topTitleRow.getTop() + topTitleRow.getHeight())
                : (baseTop + UiHelper.dp(this, 20));
        int desiredTop = titleBottom + UiHelper.dp(this, 6);
        if (lp.topMargin != desiredTop) {
            lp.topMargin = desiredTop;
            topHudPill.setLayoutParams(lp);
        }
    }

    private void applyTransportButtonSpacing(boolean isPortrait) {
        int playGap = UiHelper.dp(this, isPortrait ? 20 : 28);
        if (btnPlayPause != null && btnPlayPause.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) btnPlayPause.getLayoutParams();
            if (lp.getMarginStart() != playGap || lp.getMarginEnd() != playGap) {
                lp.setMarginStart(playGap);
                lp.setMarginEnd(playGap);
                btnPlayPause.setLayoutParams(lp);
            }
        }
    }

    private void applyResponsivePlayerPanelLayout() { updateStartOverPosition(false); }

    private void cancelStartOverAlphaAnim() {
        if (startOverAlphaAnim != null) {
            startOverAlphaAnim.cancel();
            startOverAlphaAnim = null;
        }
    }

    private void cancelStartOverTransYAnim() {
        if (startOverTransYAnim != null) {
            startOverTransYAnim.cancel();
            startOverTransYAnim = null;
        }
    }

    private void showStartOverPillIfNeeded() {
        handler.removeCallbacks(hideStartOverRun);
        if (btnStartOver == null) return;
        if (!startOverAvailable || isLocked || isModalOpen
                || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode())) {
            cancelStartOverAlphaAnim();
            cancelStartOverTransYAnim();
            btnStartOver.setVisibility(View.GONE);
            btnStartOver.setTranslationY(0f);
            return;
        }
        if (tvResumeFromTime != null) {
            boolean isLand = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
            if (pendingResumeMs > 0L) {
                tvResumeFromTime.setText(isLand ? ("from " + fmt(pendingResumeMs)) : fmt(pendingResumeMs));
                tvResumeFromTime.setVisibility(View.VISIBLE);
            } else {
                tvResumeFromTime.setVisibility(View.GONE);
            }
        }
        float pillOffY = prefs != null ? UiHelper.dp(this, prefs.getControlOffsetY("resume_pill")) : 0f;
        cancelStartOverAlphaAnim();
        cancelStartOverTransYAnim();
        btnStartOver.setTranslationY(pillOffY);
        btnStartOver.setAlpha(0f);
        btnStartOver.setVisibility(View.VISIBLE);
        btnStartOver.bringToFront();
        startOverAlphaAnim = android.animation.ObjectAnimator.ofFloat(btnStartOver, View.ALPHA, 0f, 1f);
        startOverAlphaAnim.setDuration(180L);
        startOverAlphaAnim.start();
        updateStartOverPosition(false);
        handler.postDelayed(hideStartOverRun, 5000L);
    }

    private void hideStartOverPill(boolean animate) {
        handler.removeCallbacks(hideStartOverRun);
        if (btnStartOver == null || btnStartOver.getVisibility() != View.VISIBLE) return;
        float pillOffY = prefs != null ? UiHelper.dp(this, prefs.getControlOffsetY("resume_pill")) : 0f;
        cancelStartOverAlphaAnim();
        if (animate) {
            startOverAlphaAnim = android.animation.ObjectAnimator.ofFloat(btnStartOver, View.ALPHA, btnStartOver.getAlpha(), 0f);
            startOverAlphaAnim.setDuration(180L);
            startOverAlphaAnim.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (btnStartOver != null && btnStartOver.getAlpha() <= 0.05f) {
                        btnStartOver.setVisibility(View.GONE);
                        btnStartOver.setAlpha(1f);
                        btnStartOver.setTranslationY(pillOffY);
                    }
                }
            });
            startOverAlphaAnim.start();
        } else {
            cancelStartOverTransYAnim();
            btnStartOver.setVisibility(View.GONE);
            btnStartOver.setAlpha(1f);
            btnStartOver.setTranslationY(pillOffY);
        }
    }

    private void updateStartOverPosition(boolean animate) {
        if (btnStartOver == null || btnStartOver.getVisibility() != View.VISIBLE) return;
        final float pillOffY = prefs != null ? UiHelper.dp(this, prefs.getControlOffsetY("resume_pill")) : 0f;
        if (!hudControlsShowing || controlsOverlay == null || controlsOverlay.getVisibility() != View.VISIBLE) {
            cancelStartOverTransYAnim();
            if (animate && Math.abs(btnStartOver.getTranslationY() - pillOffY) > 0.5f) {
                startOverTransYAnim = android.animation.ObjectAnimator.ofFloat(btnStartOver, View.TRANSLATION_Y, btnStartOver.getTranslationY(), pillOffY);
                startOverTransYAnim.setDuration(130L);
                startOverTransYAnim.start();
            } else {
                btnStartOver.setTranslationY(pillOffY);
            }
            return;
        }
        btnStartOver.post(() -> {
            if (isFinishing() || isDestroyed() || btnStartOver == null || btnStartOver.getVisibility() != View.VISIBLE) return;
            float postOffY = prefs != null ? UiHelper.dp(this, prefs.getControlOffsetY("resume_pill")) : 0f;
            if (!hudControlsShowing || controlsOverlay == null || controlsOverlay.getVisibility() != View.VISIBLE) {
                cancelStartOverTransYAnim();
                btnStartOver.setTranslationY(postOffY);
                return;
            }
            btnStartOver.getLocationInWindow(tmpLocA);
            float restingBottomY = (tmpLocA[1] - btnStartOver.getTranslationY()) + btnStartOver.getHeight();
            int gap = UiHelper.dp(this, 10);
            float targetBottomY = restingBottomY;

            boolean needClearFloat = floatingActionsRow != null
                    && floatingActionsRow.getVisibility() == View.VISIBLE
                    && floatingActionsRow.getHeight() > 0
                    && (btnStartOver.getWidth() + floatingActionsRow.getWidth() + UiHelper.dp(this, 44) > controlsOverlay.getWidth());

            if (needClearFloat) {
                floatingActionsRow.getLocationInWindow(tmpLocB);
                targetBottomY = tmpLocB[1] - gap;
            } else if (seekBarRow != null && seekBarRow.getHeight() > 0) {
                seekBarRow.getLocationInWindow(tmpLocB);
                targetBottomY = tmpLocB[1] - gap;
            }
            float desiredTransY = Math.min(0f, targetBottomY - restingBottomY) + postOffY;
            cancelStartOverTransYAnim();
            if (animate) {
                startOverTransYAnim = android.animation.ObjectAnimator.ofFloat(btnStartOver, View.TRANSLATION_Y, btnStartOver.getTranslationY(), desiredTransY);
                startOverTransYAnim.setDuration(180L);
                startOverTransYAnim.start();
            } else {
                btnStartOver.setTranslationY(desiredTransY);
            }
        });
    }

    private void updateSubtitleHudClearance(boolean animate) {
        updateSubtitleHudClearanceForState(hudControlsShowing, animate);
    }

    private void updateSubtitleHudClearanceForState(boolean hudShown, boolean animate) {
        if (subtitleOverlay == null) return;
        if (hudShown && seekBar != null && subtitleOverlay.getParent() instanceof View) {
            View parent = (View) subtitleOverlay.getParent();
            int pw = parent.getWidth();
            int ph = parent.getHeight();
            boolean layoutValid = seekBar.getHeight() > 0 && ph > 0 && seekBar.isLaidOut()
                    && bottomControls != null && bottomControls.isShown() && !bottomControls.isLayoutRequested();
            if (layoutValid) {
                parent.getLocationInWindow(tmpLocA);
                int parentTop = tmpLocA[1];
                seekBar.getLocationInWindow(tmpLocB);
                int topObstacle = tmpLocB[1] - parentTop;
                if (seekBarRow != null && seekBarRow.getHeight() > 0) {
                    seekBarRow.getLocationInWindow(tmpLocB);
                    topObstacle = Math.min(topObstacle, tmpLocB[1] - parentTop);
                }
                if (floatingActionsRow != null && floatingActionsRow.getVisibility() == View.VISIBLE && floatingActionsRow.getHeight() > 0) {
                    floatingActionsRow.getLocationInWindow(tmpLocB);
                    topObstacle = Math.min(topObstacle, tmpLocB[1] - parentTop);
                }
                if (topObstacle > ph * 0.25f && topObstacle < ph) {
                    lastStageHeightPx = ph;
                    lastHudObstacleTopPx = topObstacle;
                    subtitleOverlay.updateHudClearance(topObstacle, true, animate);
                    if (activeSubIsBitmap || activeSubIsMpvExternal) syncMpvNativeSubtitleStyle();
                    return;
                }
            }
            if (pw > 0 && ph > 0 && bottomControls != null) {
                bottomControls.measure(
                        View.MeasureSpec.makeMeasureSpec(pw, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(ph, View.MeasureSpec.AT_MOST));
                int measuredBottomH = bottomControls.getMeasuredHeight();
                int predictedTop = Math.max(0, ph - measuredBottomH + bottomControls.getPaddingTop());
                lastStageHeightPx = ph;
                lastHudObstacleTopPx = predictedTop;
                subtitleOverlay.updateHudClearance(predictedTop, true, animate);
                if (activeSubIsBitmap || activeSubIsMpvExternal) syncMpvNativeSubtitleStyle();
            }
            seekBar.post(() -> {
                if (isFinishing() || isDestroyed() || subtitleOverlay == null) return;
                if (!hudControlsShowing || controlsOverlay == null || controlsOverlay.getVisibility() != View.VISIBLE) {
                    lastHudObstacleTopPx = -1;
                    subtitleOverlay.updateHudClearance(-1, false, true);
                    if (activeSubIsBitmap || activeSubIsMpvExternal) syncMpvNativeSubtitleStyle();
                    return;
                }
                View p = (View) subtitleOverlay.getParent();
                if (p != null && seekBar.getHeight() > 0) {
                    p.getLocationInWindow(tmpLocA);
                    int parentTop = tmpLocA[1];
                    seekBar.getLocationInWindow(tmpLocB);
                    int topObstacle = tmpLocB[1] - parentTop;
                    if (seekBarRow != null && seekBarRow.getHeight() > 0) {
                        seekBarRow.getLocationInWindow(tmpLocB);
                        topObstacle = Math.min(topObstacle, tmpLocB[1] - parentTop);
                    }
                    if (floatingActionsRow != null && floatingActionsRow.getVisibility() == View.VISIBLE && floatingActionsRow.getHeight() > 0) {
                        floatingActionsRow.getLocationInWindow(tmpLocB);
                        topObstacle = Math.min(topObstacle, tmpLocB[1] - parentTop);
                    }
                    if (topObstacle > p.getHeight() * 0.25f && topObstacle < p.getHeight()) {
                        lastStageHeightPx = p.getHeight();
                        lastHudObstacleTopPx = topObstacle;
                        subtitleOverlay.updateHudClearance(topObstacle, true, false);
                        if (activeSubIsBitmap || activeSubIsMpvExternal) syncMpvNativeSubtitleStyle();
                    }
                }
            });
        } else {
            lastHudObstacleTopPx = -1;
            subtitleOverlay.updateHudClearance(-1, false, animate);
            if (activeSubIsBitmap || activeSubIsMpvExternal) syncMpvNativeSubtitleStyle();
        }
    }

    private void hideControlsImmediately() {
        handler.removeCallbacks(hideRun);
        hudControlsShowing = false;
        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(1f);
            controlsOverlay.setVisibility(View.GONE);
        }
        updateStartOverPosition(false);
        updateSubtitleHudClearanceForState(false, true);
        hideSystemUI();
    }

    private void hideControlsOnTap() {
        handler.removeCallbacks(hideRun);
        hudControlsShowing = false;
        updateSubtitleHudClearanceForState(false, true);
        updateStartOverPosition(true);
        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) {
            controlsOverlay.animate().cancel();
            controlsOverlay.animate()
                    .alpha(0f)
                    .setDuration(130L)
                    .withEndAction(() -> {
                        if (!isFinishing() && !isDestroyed() && controlsOverlay != null) {
                            if (!hudControlsShowing) {
                                controlsOverlay.setVisibility(View.GONE);
                                controlsOverlay.setAlpha(1f);
                                updateSubtitleHudClearanceForState(false, false);
                                updateStartOverPosition(false);
                            }
                        }
                    })
                    .start();
        }
        hideSystemUI();
    }

    @SuppressWarnings("deprecation")
    private void applyTransparentPlayerSystemBars() {
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION
                | WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().setStatusBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat ic = WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        if (ic != null) {
            ic.setAppearanceLightStatusBars(false);
            ic.setAppearanceLightNavigationBars(false);
        }
    }

    private void hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    private void showSystemBars() {
        applyTransparentPlayerSystemBars();
        boolean showClock = prefs == null || prefs.isShowPlayerClock();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                if (showClock) c.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                else {
                    c.hide(WindowInsets.Type.statusBars());
                    c.show(WindowInsets.Type.navigationBars());
                }
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
            if (!showClock) flags |= View.SYSTEM_UI_FLAG_FULLSCREEN;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        }
    }

    @Override
    public int beginModal() {
        handler.removeCallbacks(hideRun);
        handler.removeCallbacks(hideHudRun);
        isModalOpen = true;
        hudControlsShowing = false;
        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(1f);
            controlsOverlay.setVisibility(View.GONE);
        }
        hideStartOverPill(false);
        updateSubtitleHudClearanceForState(false, false);
        if (topHudPill != null) topHudPill.setVisibility(View.GONE);
        if (seekHudContainer != null) seekHudContainer.setVisibility(View.GONE);
        if (tvGestureHud != null) tvGestureHud.setVisibility(View.GONE);
        if (tvLeftSeekHud != null) tvLeftSeekHud.setVisibility(View.GONE);
        if (tvRightSeekHud != null) tvRightSeekHud.setVisibility(View.GONE);
        hideSystemUI();
        int tok = ++modalToken;
        updatePipParams();
        return tok;
    }

    @Override
    public void endModal(int token) {
        if (token != modalToken) return;
        isModalOpen = false;
        if (isFinishing() || isDestroyed()) return;
        if (!isPlaybackRunning() && !isLocked) showControls();
        else {
            hudControlsShowing = false;
            if (controlsOverlay != null) {
                controlsOverlay.animate().cancel();
                controlsOverlay.setAlpha(1f);
                controlsOverlay.setVisibility(View.GONE);
            }
            updateSubtitleHudClearanceForState(false, true);
            hideSystemUI();
        }
        updatePipParams();
    }

    @Override
    public void registerActiveDialog(Dialog dialog) {
        if (dialog == null) return;
        for (int i = activeDialogs.size() - 1; i >= 0; i--) {
            Dialog existing = activeDialogs.get(i).get();
            if (existing == null || !existing.isShowing()) {
                activeDialogs.remove(i);
            }
        }
        activeDialogs.add(new WeakReference<>(dialog));
    }

    private void dismissAllActiveDialogs() {
        modalToken++;
        isModalOpen = false;
        hudPreviewActive = false;
        PlayerOverlayHelper.dismissAllOverlays(this, this);
        for (int i = activeDialogs.size() - 1; i >= 0; i--) {
            Dialog d = activeDialogs.get(i).get();
            if (d != null && d.isShowing()) {
                try {
                    d.dismiss();
                } catch (Exception ignored) {}
            }
        }
        activeDialogs.clear();
    }

    // --- MEDIA LOADING & PLAYBACK START ---

    static boolean isLibassStyledSubtitle(@Nullable String fileName) {
        if (fileName == null) return false;
        String lower = fileName.toLowerCase(Locale.US);
        return lower.endsWith(".ass") || lower.endsWith(".ssa");
    }

    private PreloadedSubtitles preloadSubtitlesForPath(@Nullable String playPath) {
        if (prefs == null || !prefs.isSubAutoLoad() || playPath == null || playPath.startsWith("content://")) return null;
        try {
            ArrayList<File> subs = MediaProbeHelper.findMatchingSubtitles(playPath);
            if (subs.isEmpty()) return null;
            File primarySub = subs.get(0);
            // Let libass render .ass/.ssa natively so positioning, fonts, and karaoke styles are preserved
            List<SubtitleCueParser.Cue> parsed = isLibassStyledSubtitle(primarySub.getName())
                    ? null
                    : SubtitleCueParser.parse(primarySub, prefs.getSubEncoding());
            return new PreloadedSubtitles(subs, primarySub, parsed);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void playCurrentIndex() {
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) { finish(); return; }
        if (PlaylistHolder.currentIndex < 0) PlaylistHolder.currentIndex = 0;
        if (PlaylistHolder.currentIndex >= PlaylistHolder.currentList.size()) PlaylistHolder.currentIndex = 0;

        dismissAllActiveDialogs();
        if (isLocked) hideControlsImmediately();
        if (prefs != null && !prefs.isRepoHydrated()) {
            final PrefsManager pm = prefs;
            if (!playerBgExec.isShutdown()) {
                playerBgExec.execute(pm::ensureRepoHydrated);
            }
        }

        final int seq = ++playbackSeq;
        pendingPlayStartRun = null;
        pendingResumeOnSurfaceAttach = false;
        internalPauseForTransition = false;
        expectingUnpause = false;
        expectingUnpauseUntilMs = 0L;
        handler.removeCallbacks(seekFlushRun);
        handler.removeCallbacks(hwFallbackWatchdogRun);
        handler.removeCallbacks(audioFallbackWatchdogRun);
        cancelVolumeRamp();
        seekCoordinator.reset();

        abStartMs = -1L;
        abEndMs = -1L;
        updateAbBadgeUi();

        volumeBoost = prefs != null ? Math.min(prefs.getDefaultVolumeBoost(), prefs.getMaxVolumeLimit()) : 100;
        hasStartedPlayback = false;
        isEnded = false;
        mpvMediaEndedSent = false;
        pausedByTransientFocus = false;
        voutReceived = false;
        fallbackAttempted = false;
        lastPlaybackErrorMsg = null;
        lastPlaybackErrorCode = 0;
        triedMediaStoreUriFallback = false;
        lastMpvSourceType = "file";
        activeEngineSlot = MediaProbeHelper.SLOT_MPV_HW;
        triedDecoderSlotsMask = 0;
        autoLangApplied = false;
        currentProbe = null;
        lastPreloadedSubs = null;
        activeExternalCues = null;
        externalSubtitleName = null;
        usingExternalSubtitle = false;
        lastPickedExternalSubCues = null;
        lastPickedExternalSubFile = null;
        lastPickedExternalIsLibass = false;
        lastPickedExternalSubSpec = null;
        activeSubIsBitmap = false;
        activeSubIsMpvExternal = false;
        activeMpvSubId = -1;
        activeExternalMpvSubId = -1;
        currentMpvSubText = "";
        pendingExternalAudioPath = null;
        activeExternalAudioPath = null;
        videoWidth = 0;
        videoHeight = 0;
        pixelRatio = 1.0f;
        lastKnownPosMs = 0L;
        lastAutoSaveElapsedMs = 0L;
        if (subtitleOverlay != null) subtitleOverlay.setSubtitleContent("", null);

        // Neo-x instant track switch: skip pausing/stopping before loadfile replace so no stale pause event fires
        videoRotationDeg = 0;
        isMirrored = false;
        zoomScale = 1.0f;
        panX = 0f;
        panY = 0f;

        VideoItem item = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
        updateVaultSecurityFlagsByFlag(item.isVaultItem);
        PlaylistHolder.lastPlayedPath = item.path;
        updateTitleUi(item.title);
        dblTapExpireAt = 0;
        seekHudContainer.setVisibility(View.GONE);
        seekBar.setProgress(0);
        seekBar.setMax((int) Math.max(1000L, item.duration));
        totalLen = Math.max(0L, item.duration);
        tvCurrentTime.setText("00:00");
        tvRemainingTime.setText(formatEndTime(0, totalLen));
        cleanupVaultPlay();

        if (!item.isVaultItem && item.path != null) {
            prefs.addHistory(item.path, item.title);
            String folderKey = resolveFolderName(item);
            if (folderKey != null) prefs.setFolderLastVideo(folderKey, item.path);
            prefs.markWatched(item.path);
        }

        if (item.isVaultItem) {
            final String vaultPlayUri = resolvePlayPath(item);
            final String keyPath = resolveKeyPath(item);
            updateMediaSessionMetadata(item);
            applyResolvedOrientation(item);
            playerBgExec.execute(() -> {
                android.media.MediaDataSource mds = vaultManager.openMediaDataSource(item);
                final boolean readable = mds != null;
                MediaProbeHelper.ProbeInfo probe = null;
                if (mds != null) {
                    try {
                        probe = MediaProbeHelper.probeMediaDataSource(mds);
                    } finally {
                        try { mds.close(); } catch (Exception ignored) {}
                    }
                }
                applyProbeToItem(item, probe);
                final MediaProbeHelper.ProbeInfo finalProbe = probe;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                    if (!readable) {
                        Toast.makeText(this, "Decryption failed", Toast.LENGTH_SHORT).show();
                        finish();
                        return;
                    }
                    activeVaultItem = item;
                    currentProbe = finalProbe;
                    lastPreloadedSubs = null;
                    if (item.duration > 0L) {
                        totalLen = item.duration;
                        seekBar.setMax((int) Math.max(1000L, item.duration));
                        tvRemainingTime.setText(formatEndTime(0, totalLen));
                    }
                    updateMediaSessionMetadata(item);
                    applyResolvedOrientation(item);
                    loadMediaInMpv(vaultPlayUri, keyPath, item, finalProbe, seq, null, null);
                });
            });
        } else if (item.path != null) {
            long rawSavedFast = prefs.getPosition(item.path);
            long backstepFast = PrefsManager.computeResumeBackstepMs(rawSavedFast, item.duration);
            boolean mightAskResume = prefs.getResumeBehavior() == PrefsManager.RESUME_ASK
                    && !launchedFromResume
                    && backstepFast >= 3000L
                    && (item.duration <= 0L || backstepFast < item.duration - 1500L);

            if (!mightAskResume) {
                updateMediaSessionMetadata(item);
                applyResolvedOrientation(item);
                loadMediaInMpv(item.path, item.path, item, null, seq, null, null);
                // Run lightweight folder subtitle scan immediately in parallel so subtitles apply before first frame flash
                playerBgExec.execute(() -> {
                    if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                    PreloadedSubtitles preSubs = preloadSubtitlesForPath(item.path);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                        lastPreloadedSubs = preSubs;
                        applyPreloadedSubtitlesIfNeeded(item.path, preSubs, seq);
                    });
                });
                if (item.duration <= 0L || item.width <= 0 || item.height <= 0) {
                    handler.postDelayed(() -> {
                        if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                        playerBgExec.execute(() -> {
                            MediaProbeHelper.ProbeInfo probe = MediaProbeHelper.probeMedia(this, item.path);
                            applyProbeToItem(item, probe);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                                currentProbe = probe;
                                if (item.duration > 0L && item.duration != totalLen) {
                                    totalLen = item.duration;
                                    seekBar.setMax((int) Math.max(1000L, item.duration));
                                    tvRemainingTime.setText(formatEndTime(getCurrentPositionMs(), totalLen));
                                }
                                updateMediaSessionMetadata(item);
                                if (videoWidth <= 0 || videoHeight <= 0) {
                                    applyResolvedOrientation(item);
                                }
                            });
                        });
                    }, 1500L);
                }
            } else {
                playerBgExec.execute(() -> {
                    MediaProbeHelper.ProbeInfo probe = MediaProbeHelper.probeMedia(this, item.path);
                    applyProbeToItem(item, probe);
                    PreloadedSubtitles preSubs = preloadSubtitlesForPath(item.path);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || seq != playbackSeq) return;
                        currentProbe = probe;
                        lastPreloadedSubs = preSubs;
                        if (item.duration > 0L) {
                            totalLen = item.duration;
                            seekBar.setMax((int) Math.max(1000L, item.duration));
                            tvRemainingTime.setText(formatEndTime(0, totalLen));
                        }
                        updateMediaSessionMetadata(item);
                        applyResolvedOrientation(item);
                        long itemDur = item.duration > 0L ? item.duration : (probe != null ? probe.durationMs : 0L);
                        long rawSaved = prefs.getPosition(item.path);
                        long backstep = PrefsManager.computeResumeBackstepMs(rawSaved, itemDur);
                        if (prefs.getResumeBehavior() == PrefsManager.RESUME_ASK
                                && !launchedFromResume
                                && backstep >= 3000L
                                && (itemDur <= 0L || backstep < itemDur - 1500L)) {
                            promptResumeDecision(item, probe, seq, preSubs, backstep);
                        } else {
                            loadMediaInMpv(item.path, item.path, item, probe, seq, preSubs, null);
                        }
                    });
                });
            }
        } else {
            finish();
        }
    }

    private void applyPreloadedSubtitlesIfNeeded(String keyPath, @Nullable PreloadedSubtitles preSubs, int seq) {
        if (preSubs == null || preSubs.files == null || preSubs.files.isEmpty()) return;
        if (usingExternalSubtitle || isFinishing() || isDestroyed() || seq != playbackSeq) return;
        String savedSubSpec = keyPath != null ? prefs.getSavedSubTrackSpec(keyPath) : null;
        if (savedSubSpec != null && !savedSubSpec.startsWith("EXT_PRE:")) return;
        File chosenFile = null;
        if (savedSubSpec != null && savedSubSpec.startsWith("EXT_PRE:")) {
            String wantName = savedSubSpec.substring("EXT_PRE:".length());
            for (File pf : preSubs.files) {
                if (wantName.equals(pf.getName())) { chosenFile = pf; break; }
            }
        }
        if (chosenFile != null && chosenFile != preSubs.primaryFile) {
            final File targetPre = chosenFile;
            if (isLibassStyledSubtitle(targetPre.getName())) {
                if (loadingMediaInFlight) {
                    pendingExternalSubFile = targetPre;
                    pendingExternalSubName = targetPre.getName();
                } else {
                    activateExternalSubtitleInMpv(targetPre, targetPre.getName());
                }
            } else {
                playerBgExec.execute(() -> {
                    List<SubtitleCueParser.Cue> parsed = SubtitleCueParser.parse(targetPre, prefs.getSubEncoding());
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed() || seq != playbackSeq || usingExternalSubtitle) return;
                        if (!parsed.isEmpty()) {
                            removeActiveExternalMpvSubTrack();
                            activeExternalCues = parsed;
                            externalSubtitleName = targetPre.getName();
                            usingExternalSubtitle = true;
                            disableEmbeddedSubtitleTrack();
                            updateOverlaySubtitleAt(getCurrentPositionMs());
                        } else if (mpv != null) {
                            if (loadingMediaInFlight) {
                                pendingExternalSubFile = targetPre;
                                pendingExternalSubName = targetPre.getName();
                            } else {
                                activateExternalSubtitleInMpv(targetPre, targetPre.getName());
                            }
                        }
                    });
                });
            }
        } else if (preSubs.primaryCues != null && !preSubs.primaryCues.isEmpty() && preSubs.primaryFile != null) {
            activeExternalCues = preSubs.primaryCues;
            externalSubtitleName = preSubs.primaryFile.getName();
            usingExternalSubtitle = true;
            disableEmbeddedSubtitleTrack();
            updateOverlaySubtitleAt(getCurrentPositionMs());
        } else if (preSubs.primaryFile != null && mpv != null) {
            if (loadingMediaInFlight) {
                pendingExternalSubFile = preSubs.primaryFile;
                pendingExternalSubName = preSubs.primaryFile.getName();
            } else {
                activateExternalSubtitleInMpv(preSubs.primaryFile, preSubs.primaryFile.getName());
            }
        }
    }

    private void promptResumeDecision(
            VideoItem item,
            @Nullable MediaProbeHelper.ProbeInfo probe,
            int seq,
            @Nullable PreloadedSubtitles preSubs,
            long savedPosMs) {
        // Pause any previous video playing behind the Resume confirmation dialog
        if (mpv != null && mpv.isInitialized()) {
            cancelVolumeRamp();
            internalPauseForTransition = true;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyBoolean("pause", true); } catch (Throwable ignored) {}
                }
            }
        }
        final int token = beginModal();
        final boolean[] decided = {false};
        AlertDialog dlg = UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Resume playback?")
                .setMessage("Continue \"" + (item.title != null ? item.title : "Video") + "\" from " + fmt(savedPosMs) + "?")
                .setPositiveButton("Resume", (d, w) -> {
                    decided[0] = true;
                    if (seq != playbackSeq || isFinishing() || isDestroyed()) return;
                    RestoreContext ctx = new RestoreContext(
                            savedPosMs, true, ratioMode, zoomScale, videoRotationDeg, isMirrored,
                            audioDelayMs, subDelayMs, true, -1, null, null, false, preSubs, null);
                    loadMediaInMpv(item.path, item.path, item, probe, seq, preSubs, ctx);
                    showStartOverPillIfNeeded();
                })
                .setNegativeButton("Start over", (d, w) -> {
                    decided[0] = true;
                    if (seq != playbackSeq || isFinishing() || isDestroyed()) return;
                    prefs.savePosition(item.path, 0L);
                    RestoreContext ctx = new RestoreContext(
                            0L, true, ratioMode, zoomScale, videoRotationDeg, isMirrored,
                            audioDelayMs, subDelayMs, false, -1, null, null, false, preSubs, null);
                    loadMediaInMpv(item.path, item.path, item, probe, seq, preSubs, ctx);
                })
                .setOnCancelListener(d -> {
                    if (!decided[0] && seq == playbackSeq && !isFinishing() && !isDestroyed()) {
                        RestoreContext ctx = new RestoreContext(
                                savedPosMs, true, ratioMode, zoomScale, videoRotationDeg, isMirrored,
                                audioDelayMs, subDelayMs, true, -1, null, null, false, preSubs, null);
                        loadMediaInMpv(item.path, item.path, item, probe, seq, preSubs, ctx);
                        showStartOverPillIfNeeded();
                    }
                }));
        registerActiveDialog(dlg);
        dlg.setOnDismissListener(d -> endModal(token));
    }

    private static void applyProbeToItem(VideoItem item, @Nullable MediaProbeHelper.ProbeInfo probe) {
        if (item == null || probe == null) return;
        if (probe.width > 0 && probe.height > 0) {
            item.width = probe.width;
            item.height = probe.height;
        }
        if (probe.durationMs > 0L && item.duration <= 0L) item.duration = probe.durationMs;
        if (!probe.videoCodec.isEmpty()) item.videoCodec = probe.videoCodec;
        if (!probe.audioCodec.isEmpty()) item.audioCodec = probe.audioCodec;
        if (probe.frameRate > 0f) item.frameRate = probe.frameRate;
        if (probe.bitrate > 0) item.bitrate = probe.bitrate;
        if (probe.audioChannels > 0) item.audioChannels = probe.audioChannels;
        if (probe.audioSampleRate > 0) item.audioSampleRate = probe.audioSampleRate;
        item.orientationVerified = true;
    }

    private RestoreContext captureCurrentRestoreContext(long posMs, boolean autoPlay, int forcedDecoder) {
        return new RestoreContext(
                posMs, autoPlay, ratioMode, zoomScale, videoRotationDeg, isMirrored,
                audioDelayMs, subDelayMs, startOverAvailable, forcedDecoder,
                activeExternalCues, externalSubtitleName, usingExternalSubtitle, lastPreloadedSubs,
                activeExternalAudioPath, activeMpvSubId, activeSubIsBitmap, activeSubIsMpvExternal,
                panX, panY);
    }

    private boolean isCurrentMediaAudioOnly() {
        VideoItem cur = getCurrentItem();
        if (cur != null && cur.isAudioOnly) return true;
        return currentProbe != null && currentProbe.isAudioOnly();
    }

    private boolean triggerNextDecoderFallback(String reason) {
        if (isFinishing() || isDestroyed()) return false;
        boolean fatalError = "mpv_end_file_error".equals(reason) || "mpv_open_error".equals(reason);
        if (!fatalError && prefs != null && !prefs.isAutoHwToSwFallback()) {
            return false;
        }
        VideoItem cur = getCurrentItem();
        if (cur == null) return false;
        String playPath = resolvePlayPath(cur);
        if (playPath == null || playPath.isEmpty()) return false;

        int nextSlot = MediaProbeHelper.nextFallbackSlot(activeEngineSlot, triedDecoderSlotsMask);
        if (nextSlot < 0) {
            fallbackAttempted = true;
            return false;
        }
        triedDecoderSlotsMask |= (1 << activeEngineSlot);
        fallbackAttempted = true;

        long pos = getCurrentPositionMs();
        if (pos <= 0L && !pendingResumeApplied && pendingResumeMs > 0L) {
            pos = pendingResumeMs;
        }
        boolean wantPlay = !isPausedByUser && !isEnded;
        int nextDec = MediaProbeHelper.decoderForSlot(nextSlot);
        RestoreContext ctx = captureCurrentRestoreContext(pos, wantPlay, nextDec);
        loadMediaInMpv(playPath, resolveKeyPath(cur), cur, currentProbe, ++playbackSeq, lastPreloadedSubs, ctx);
        showHud("Switched to " + MediaProbeHelper.slotLabel(nextSlot));
        return true;
    }

    private void loadMediaInMpv(
            String playPath,
            String keyPath,
            VideoItem item,
            @Nullable MediaProbeHelper.ProbeInfo probe,
            int seq,
            @Nullable PreloadedSubtitles preSubs,
            @Nullable RestoreContext restoreCtx) {
        MPV instance = ensureMpvEngine();
        if (instance == null) {
            recordMpvDiagnostic("mpv_init_failed", lastMpvSourceType, 0, null);
            Toast.makeText(this, "libmpv engine failed to initialize", Toast.LENGTH_SHORT).show();
            return;
        }

        handler.removeCallbacks(seekFlushRun);
        handler.removeCallbacks(hwFallbackWatchdogRun);
        handler.removeCallbacks(audioFallbackWatchdogRun);
        cancelVolumeRamp();
        seekCoordinator.reset();

        activePlayPath = playPath;
        activeKeyPath = keyPath;
        isEnded = false;
        mpvMediaEndedSent = false;
        leftToBackground = false;
        resumeAfterBackground = false;
        resumeSeekPending = false;
        startArgPassedInLoadfile = false;
        lastAutoSaveElapsedMs = 0L;
        voutReceived = false;
        autoLangApplied = false;
        loadingMediaInFlight = true;
        pendingExternalSubFile = null;
        pendingExternalSubName = null;

        int fileOverride = keyPath != null ? prefs.getFileDecoderMode(keyPath) : -1;
        int userMode = fileOverride >= 0 ? fileOverride : decoderMode;
        int resolvedDecoder;
        if (restoreCtx != null && restoreCtx.forcedDecoder >= 0) {
            resolvedDecoder = restoreCtx.forcedDecoder;
        } else {
            resolvedDecoder = userMode;
        }
        activeDecoder = resolvedDecoder;
        activeEngineSlot = MediaProbeHelper.slotForDecoder(resolvedDecoder);
        triedDecoderSlotsMask |= (1 << activeEngineSlot);

        if (restoreCtx != null) {
            isPausedByUser = !restoreCtx.autoPlay;
            pendingPausedFrameRefresh = !restoreCtx.autoPlay;
            ratioMode = restoreCtx.ratioMode;
            zoomScale = restoreCtx.zoomScale;
            panX = restoreCtx.panX;
            panY = restoreCtx.panY;
            videoRotationDeg = restoreCtx.rotationDeg;
            isMirrored = restoreCtx.mirrored;
            audioDelayMs = restoreCtx.audioDelayMs;
            subDelayMs = restoreCtx.subDelayMs;
            startOverAvailable = restoreCtx.startOverAvailable;
            activeExternalCues = restoreCtx.externalCues;
            externalSubtitleName = restoreCtx.externalSubtitleName;
            usingExternalSubtitle = restoreCtx.usingExternalSubtitle;
            pendingExternalAudioPath = restoreCtx.pendingAudioPath;
            activeExternalAudioPath = restoreCtx.pendingAudioPath;
            activeMpvSubId = restoreCtx.activeMpvSubId;
            activeSubIsBitmap = restoreCtx.activeSubIsBitmap;
            activeSubIsMpvExternal = restoreCtx.activeSubIsMpvExternal;
            if (preSubs == null) preSubs = restoreCtx.preloadedSubs;
        } else {
            isPausedByUser = false;
            pendingPausedFrameRefresh = false;
            panX = 0f;
            panY = 0f;
            pendingExternalAudioPath = null;
            activeExternalAudioPath = null;
            activeExternalCues = null;
            externalSubtitleName = null;
            usingExternalSubtitle = false;
            lastPickedExternalSubCues = null;
            lastPickedExternalSubFile = null;
            lastPickedExternalIsLibass = false;
            lastPickedExternalSubSpec = null;
            activeSubIsBitmap = false;
            activeSubIsMpvExternal = false;
            activeMpvSubId = -1;
            activeExternalMpvSubId = -1;
            currentMpvSubText = "";
            if (subtitleOverlay != null) subtitleOverlay.setSubtitleContent("", null);
            if (item != null && !item.isVaultItem && keyPath != null && prefs != null) {
                String savedAudSpec = prefs.getSavedAudioTrackSpec(keyPath);
                if (savedAudSpec != null && savedAudSpec.startsWith("EXT_FILE:")) {
                    File savedAudFile = new File(savedAudSpec.substring("EXT_FILE:".length()));
                    if (savedAudFile.exists() && savedAudFile.canRead()) {
                        pendingExternalAudioPath = savedAudFile.getAbsolutePath();
                    }
                }
            }
        }

        // Subtitle restore / preload
        String savedSubSpec = keyPath != null ? prefs.getSavedSubTrackSpec(keyPath) : null;
        if (restoreCtx == null && savedSubSpec != null && savedSubSpec.startsWith("EXT_FILE:")) {
            restoreSavedExternalSubFileAsync(savedSubSpec.substring("EXT_FILE:".length()), seq);
        } else if (preSubs != null && preSubs.files != null && !preSubs.files.isEmpty()) {
            applyPreloadedSubtitlesIfNeeded(keyPath, preSubs, seq);
        }

        long itemDuration = item != null ? item.duration : (probe != null ? probe.durationMs : 0L);
        if (restoreCtx != null) {
            pendingResumeApplied = false;
            pendingResumeMs = Math.max(0L, restoreCtx.posMs);
            resumeSeekPending = pendingResumeMs > 0L && (itemDuration <= 0L || pendingResumeMs < itemDuration - 1000L);
        } else {
            boolean allowResume = launchedFromResume || prefs.getResumeBehavior() != PrefsManager.RESUME_START_OVER;
            long rawSaved = (allowResume && keyPath != null) ? prefs.getPosition(keyPath) : 0L;
            pendingResumeApplied = false;
            pendingResumeMs = PrefsManager.computeResumeBackstepMs(rawSaved, itemDuration);
            resumeSeekPending = pendingResumeMs > 0L && (itemDuration <= 0L || pendingResumeMs < itemDuration - 1500L);
            startOverAvailable = resumeSeekPending;
        }

        hasStartedPlayback = true;
        updateDecoderBadgeUi();
        updateSpeedBadgeUi();
        syncMuteUiOnly();
        if (resumeSeekPending && pendingResumeMs > 0L) {
            lastKnownPosMs = pendingResumeMs;
            NexaPlaybackEngineHolder.get().lastPosMs = pendingResumeMs;
            updateSeekUi(pendingResumeMs, Math.max(totalLen, itemDuration));
        }

        // Only run the startup mute/ramp animation when anti-pop fade-in is enabled; otherwise restore volume directly
        boolean useStartupFade = prefs != null && prefs.isStartupFadeEnabled();
        audioMutedForStartupRamp = useStartupFade && !isPausedByUser && !pendingPausedFrameRefresh && !isMuted;
        startupRampTriggered = !useStartupFade;
        applyVolumeImmediate((audioMutedForStartupRamp || isMuted || isPausedByUser) ? 0.0 : volumeBoost);

        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        ParcelFileDescriptor oldVaultPfd = holder.activeVaultPfd;
        ParcelFileDescriptor oldContentPfd = holder.activeContentPfd;

        try {
            String loadTarget;
            boolean isVaultStream = playPath.startsWith(VaultCipherDataSource.SCHEME + "://");
            if (isVaultStream && item != null && item.isVaultItem) {
                lastMpvSourceType = "vault_fd";
                ParcelFileDescriptor newVaultPfd = vaultManager.openSeekableVaultFd(item);
                if (newVaultPfd == null) {
                    lastPlaybackErrorMsg = "Cannot decrypt private video";
                    recordMpvDiagnostic("vault_fd_null", lastMpvSourceType, 0, null);
                    if (!triggerNextDecoderFallback("mpv_open_error")) {
                        Toast.makeText(this, lastPlaybackErrorMsg, Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                holder.activeVaultPfd = newVaultPfd;
                holder.activeContentPfd = null;
                loadTarget = "fd://" + newVaultPfd.getFd();
            } else {
                Uri contentUri = playPath.startsWith("content://") ? Uri.parse(playPath) : null;
                boolean fileMissing = false;
                if (contentUri == null) {
                    File rawFile = new File(playPath);
                    if (!rawFile.exists() || !rawFile.canRead()) {
                        contentUri = NexaPlaybackEngineHolder.resolveMediaStoreUri(item);
                        if (contentUri == null) {
                            fileMissing = true;
                        }
                    }
                }
                if (contentUri != null) {
                    ParcelFileDescriptor newContentPfd = getContentResolver().openFileDescriptor(contentUri, "r");
                    if (newContentPfd == null) {
                        lastMpvSourceType = "content_fd";
                        lastPlaybackErrorMsg = "Cannot read video from storage";
                        recordMpvDiagnostic("open_fd_null", lastMpvSourceType, 0, null);
                        if (!triggerNextDecoderFallback("mpv_open_error")) {
                            Toast.makeText(this, lastPlaybackErrorMsg, Toast.LENGTH_SHORT).show();
                        }
                        return;
                    }
                    lastMpvSourceType = "content_fd";
                    holder.activeContentPfd = newContentPfd;
                    holder.activeVaultPfd = null;
                    loadTarget = "fd://" + newContentPfd.getFd();
                } else {
                    lastMpvSourceType = fileMissing ? "missing_file" : "file";
                    holder.activeContentPfd = null;
                    holder.activeVaultPfd = null;
                    loadTarget = playPath;
                }
            }

            // Apply decoder, audio, and subtitle options before loadfile under mpvLock
            synchronized (holder.mpvLock) {
                String wantHwdec = MediaProbeHelper.mpvHwdecValue(resolvedDecoder);
                if (!wantHwdec.equals(lastAppliedHwdec)) {
                    instance.setPropertyString("hwdec", wantHwdec);
                    lastAppliedHwdec = wantHwdec;
                }
                int aoMode = prefs.getAudioOutputMode();
                if (aoMode != lastAppliedAoMode) {
                    instance.setPropertyString("ao", NexaPlaybackEngineHolder.mpvAudioOutputValue(aoMode));
                    lastAppliedAoMode = aoMode;
                }
                String wantCodepage = MpvPlaybackConfig.normalizeSubCodepage(prefs.getSubEncoding());
                if (!wantCodepage.equals(lastAppliedSubCodepage)) {
                    instance.setPropertyString("sub-codepage", wantCodepage);
                    lastAppliedSubCodepage = wantCodepage;
                }
                boolean pitchNeeded = prefs.isPitchPreserveSpeed();
                if (lastAppliedPitchCorrection == null || lastAppliedPitchCorrection != pitchNeeded) {
                    instance.setPropertyBoolean("audio-pitch-correction", pitchNeeded);
                    lastAppliedPitchCorrection = pitchNeeded;
                }
                if (Double.isNaN(lastAppliedSpeed) || Math.abs(lastAppliedSpeed - currentSpeed) > 0.001) {
                    instance.setPropertyDouble("speed", currentSpeed);
                    lastAppliedSpeed = currentSpeed;
                }
                boolean wantSwAud = prefs.isSwAudioDecoder();
                if (lastAppliedSwAudioDecoder == null || lastAppliedSwAudioDecoder != wantSwAud) {
                    instance.setPropertyString("ad-lavc-threads", wantSwAud ? "0" : "1");
                    instance.setPropertyString("audio-spdif", wantSwAud ? "" : "ac3,eac3,dts,dts-hd,truehd");
                    lastAppliedSwAudioDecoder = wantSwAud;
                }
            }
            holder.applyRuntimeHdrAndAudioOptions(this, prefs);
            setMpvVo(videoDisplayEnabled);
            applySwPerformanceTuning(resolvedDecoder == MediaProbeHelper.DECODER_SW);
            applyMpvVideoFilters();
            applyMpvRatioAndTransform();
            syncMpvNativeSubtitleStyle();
            holder.applyAudioFilter(prefs);

            final String finalTarget = loadTarget;
            final long startMs = (resumeSeekPending && pendingResumeMs > 500L) ? pendingResumeMs : 0L;
            final ParcelFileDescriptor toCloseVault = (oldVaultPfd != holder.activeVaultPfd) ? oldVaultPfd : null;
            final ParcelFileDescriptor toCloseContent = (oldContentPfd != holder.activeContentPfd) ? oldContentPfd : null;
            if (toCloseVault != null) pendingClosePfds.add(toCloseVault);
            if (toCloseContent != null) pendingClosePfds.add(toCloseContent);

            pendingPlayStartRun = () -> {
                if (isFinishing() || isDestroyed() || seq != playbackSeq || mpv == null || !mpv.isInitialized()) {
                    closeAndRemovePendingPfd(toCloseVault);
                    closeAndRemovePendingPfd(toCloseContent);
                    return;
                }
                pendingPlayStartRun = null;
                boolean needSurfaceFirst = !isCurrentMediaAudioOnly() && videoDisplayEnabled
                        && (!holder.surfaceAttached || "null".equals(holder.lastAppliedVo));
                boolean startPaused = (isPausedByUser && !pendingPausedFrameRefresh) || needSurfaceFirst;
                if (needSurfaceFirst && !isPausedByUser && !pendingPausedFrameRefresh) {
                    pendingResumeOnSurfaceAttach = true;
                    internalPauseForTransition = true;
                    expectingUnpause = false;
                } else if (!startPaused) {
                    pendingResumeOnSurfaceAttach = false;
                    internalPauseForTransition = false;
                    expectingUnpause = true;
                    expectingUnpauseUntilMs = SystemClock.elapsedRealtime() + 1800L;
                    syncAudioFocusPolicy(true);
                } else {
                    internalPauseForTransition = false;
                    expectingUnpause = false;
                }
                try {
                    synchronized (holder.mpvLock) {
                        if (mpv == null || !mpv.isInitialized()) return;
                        // Exact Neo-x (KinoXMpvView.kt) loadMedia sequence: start -> loadfile replace -> pause
                        String startOpt = (startMs > 500L) ? String.format(Locale.US, "%.2f", startMs / 1000.0) : "none";
                        startArgPassedInLoadfile = (startMs > 500L);
                        mpv.setPropertyString("start", startOpt);
                        mpv.command(new String[]{"loadfile", finalTarget, "replace"});
                        mpv.setPropertyBoolean("pause", startPaused);
                    }
                } catch (Throwable t) {
                    startArgPassedInLoadfile = false;
                    loadingMediaInFlight = false;
                    internalPauseForTransition = false;
                    expectingUnpause = false;
                    closeAndRemovePendingPfd(toCloseVault);
                    closeAndRemovePendingPfd(toCloseContent);
                    recordMpvDiagnostic("mpv_loadfile_error", lastMpvSourceType, 0, t.getMessage());
                }
                if (btnPlayPause != null) btnPlayPause.setImageResource(isPausedByUser ? R.drawable.ic_play : R.drawable.ic_pause);
                updateMediaSessionState(isPausedByUser ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_PLAYING);
                syncStateToEngineHolder();

                if (!startPaused) {
                    if (!isCurrentMediaAudioOnly() && activeDecoder != MediaProbeHelper.DECODER_SW) {
                        handler.removeCallbacks(hwFallbackWatchdogRun);
                        handler.postDelayed(hwFallbackWatchdogRun, HW_FALLBACK_WATCHDOG_MS);
                    }
                    handler.removeCallbacks(audioFallbackWatchdogRun);
                    handler.postDelayed(audioFallbackWatchdogRun, 2600L);
                }
            };

            if ((surfaceCreated && holder.surfaceAttached && !"null".equals(holder.lastAppliedVo))
                    || isCurrentMediaAudioOnly() || !videoDisplayEnabled || mpvSurfaceView == null) {
                pendingPlayStartRun.run();
            }
            // Otherwise pendingPlayStartRun stays queued and fires immediately once SurfaceView
            // creates/changes with non-zero dimensions or onStart() attaches a valid surface (no 600ms blind timeout).

            if (restoreCtx == null) {
                if (!isModalOpen) hideControlsImmediately();
                showStartOverPillIfNeeded();
            }
        } catch (Exception e) {
            closePfdQuietly(oldVaultPfd != holder.activeVaultPfd ? oldVaultPfd : null);
            closePfdQuietly(oldContentPfd != holder.activeContentPfd ? oldContentPfd : null);
            recordMpvDiagnostic("mpv_open_error", lastMpvSourceType, 0, e.getMessage());
            boolean fatalSourceError = (e instanceof SecurityException) || (e instanceof java.io.FileNotFoundException);
            if (e instanceof SecurityException) {
                lastPlaybackErrorMsg = "Storage permission denied for this video";
            } else if (e instanceof java.io.FileNotFoundException) {
                lastPlaybackErrorMsg = "File not found or was moved";
            }
            if (fatalSourceError || !triggerNextDecoderFallback("mpv_open_error")) {
                Toast.makeText(this,
                        lastPlaybackErrorMsg != null ? lastPlaybackErrorMsg : "Cannot open media",
                        Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void closeAndRemovePendingPfd(@Nullable ParcelFileDescriptor pfd) {
        if (pfd == null) return;
        pendingClosePfds.remove(pfd);
        closePfdQuietly(pfd);
    }

    private void drainPendingClosePfds() {
        for (ParcelFileDescriptor pfd : pendingClosePfds) {
            closePfdQuietly(pfd);
        }
        pendingClosePfds.clear();
    }

    private static void closePfdQuietly(@Nullable ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try { pfd.close(); } catch (Exception ignored) {}
        }
    }

    private void checkHwFallbackWatchdog() {
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if (isFinishing() || isDestroyed() || voutReceived || isPausedByUser || isEnded) return;
        if (!holder.activityInForeground || !holder.surfaceAttached || !videoDisplayEnabled) return;
        if (isCurrentMediaAudioOnly() || mpv == null) return;
        if (activeDecoder == MediaProbeHelper.DECODER_SW) return;
        if (prefs != null && !prefs.isAutoHwToSwFallback()) return;
        try {
            List<NexaPlaybackEngineHolder.MpvTrack> vTracks = NexaPlaybackEngineHolder.parseTrackList(mpv, "video");
            if (vTracks.isEmpty() && (currentProbe == null || !currentProbe.hasVideo)) {
                return;
            }
        } catch (Throwable ignored) {}
        triggerNextDecoderFallback("mpv_no_vout");
    }

    private void checkAudioFallbackWatchdog() {
        if (isFinishing() || isDestroyed() || isPausedByUser || isEnded || isMuted || mpv == null) return;
        String savedAud = activeKeyPath != null ? prefs.getSavedAudioTrackSpec(activeKeyPath) : null;
        if ("DISABLE".equals(savedAud)) return;
        boolean expectedAudio = currentProbe != null && currentProbe.hasAudio;
        if (!expectedAudio) return;
        try {
            List<NexaPlaybackEngineHolder.MpvTrack> aTracks = NexaPlaybackEngineHolder.parseTrackList(mpv, "audio");
            if (aTracks.isEmpty()) {
                // Do not tear down healthy video decoding by switching hwdec; log audio issue cleanly
                recordMpvDiagnostic("mpv_no_audio", lastMpvSourceType, 0, "expected audio track missing in libmpv");
            }
        } catch (Throwable ignored) {}
    }

    private void recordMpvDiagnostic(String event, String sourceType, int errCode, @Nullable String detail) {
        String slot = MediaProbeHelper.slotLabel(activeEngineSlot);
        String name = safeMediaLabel(activeKeyPath != null ? activeKeyPath : activePlayPath);
        String msg = "MPV [" + event + "] code=" + errCode + " slot=" + slot + " src=" + sourceType + " file=" + name
                + (detail != null && !detail.isEmpty() ? " msg=" + detail : "");
        Log.e("ZynkPlayer", msg);
        if (prefs != null) prefs.recordPlaybackError(msg);
    }

    static String safeMediaLabel(@Nullable String pathOrUri) {
        if (pathOrUri == null || pathOrUri.isEmpty()) return "unknown";
        int slash = pathOrUri.lastIndexOf('/');
        return (slash >= 0 && slash + 1 < pathOrUri.length()) ? pathOrUri.substring(slash + 1) : pathOrUri;
    }

    static String classifyMpvErrorMessage(int errorCode, @Nullable String sourceType) {
        if ("vault_fd".equals(sourceType)) {
            return "Cannot decrypt or play private video";
        }
        if ("content_fd".equals(sourceType)) {
            return "Cannot read video from storage";
        }
        if ("missing_file".equals(sourceType)) {
            return "File not found or was moved";
        }
        if (errorCode < 0) {
            return "Playback error — format or codec not supported";
        }
        return "Playback error — cannot play this video";
    }

    // --- TRACKS & SUBTITLES ---

    private void applyMpvPreferredLanguages() {
        if (autoLangApplied || mpv == null) return;
        List<NexaPlaybackEngineHolder.MpvTrack> allTracks = NexaPlaybackEngineHolder.parseTrackList(mpv, null);
        if (allTracks.isEmpty()) return;
        ArrayList<NexaPlaybackEngineHolder.MpvTrack> audioTracks = new ArrayList<>();
        ArrayList<NexaPlaybackEngineHolder.MpvTrack> subTracks = new ArrayList<>();
        for (NexaPlaybackEngineHolder.MpvTrack t : allTracks) {
            if ("audio".equals(t.type)) audioTracks.add(t);
            else if ("sub".equals(t.type)) subTracks.add(t);
        }
        if (audioTracks.isEmpty() && subTracks.isEmpty()) return;
        autoLangApplied = true;

        String savedAud = activeKeyPath != null ? prefs.getSavedAudioTrackSpec(activeKeyPath) : null;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if ("DISABLE".equals(savedAud)) {
            synchronized (holder.mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try { mpv.setPropertyString("aid", "no"); } catch (Throwable ignored) {}
                }
            }
        } else if (savedAud != null && savedAud.startsWith("EXT_FILE:")) {
            // Already handled in handleMpvFileLoaded() when external audio file is readable
        } else if (savedAud != null && !savedAud.isEmpty()) {
            int matchId = findMatchingMpvTrackId(audioTracks, savedAud);
            if (matchId >= 0) {
                boolean alreadySelected = false;
                for (NexaPlaybackEngineHolder.MpvTrack t : audioTracks) {
                    if (t.id == matchId) { alreadySelected = t.selected; break; }
                }
                if (!alreadySelected) {
                    synchronized (holder.mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try { mpv.setPropertyInt("aid", matchId); } catch (Throwable ignored) {}
                        }
                    }
                }
            }
        } else {
            String alang = prefs.getPreferredAudioLang().trim().toLowerCase(Locale.US);
            if (!alang.isEmpty()) {
                for (NexaPlaybackEngineHolder.MpvTrack t : audioTracks) {
                    if (t.lang.toLowerCase(Locale.US).contains(alang)
                            || t.title.toLowerCase(Locale.US).contains(alang)) {
                        if (!t.selected) {
                            synchronized (holder.mpvLock) {
                                if (mpv != null && mpv.isInitialized()) {
                                    try { mpv.setPropertyInt("aid", t.id); } catch (Throwable ignored) {}
                                }
                            }
                        }
                        break;
                    }
                }
            }
        }

        String savedSub = activeKeyPath != null ? prefs.getSavedSubTrackSpec(activeKeyPath) : null;
        if (usingExternalSubtitle || "DISABLE".equals(savedSub)) {
            boolean anySubSelected = false;
            for (NexaPlaybackEngineHolder.MpvTrack t : subTracks) {
                if (t.selected) { anySubSelected = true; break; }
            }
            if (anySubSelected) disableEmbeddedSubtitleTrack();
            return;
        }
        int chosenSubId = -1;
        NexaPlaybackEngineHolder.MpvTrack chosenSubTrack = null;
        if (savedSub != null && !savedSub.isEmpty() && !savedSub.startsWith("EXT_")) {
            int matchId = findMatchingMpvTrackId(subTracks, savedSub);
            if (matchId >= 0) {
                chosenSubId = matchId;
                for (NexaPlaybackEngineHolder.MpvTrack t : subTracks) {
                    if (t.id == matchId) { chosenSubTrack = t; break; }
                }
            }
        } else {
            String slang = prefs.getPreferredSubLang().trim().toLowerCase(Locale.US);
            if (!slang.isEmpty()) {
                for (NexaPlaybackEngineHolder.MpvTrack t : subTracks) {
                    if (t.lang.toLowerCase(Locale.US).contains(slang)
                            || t.title.toLowerCase(Locale.US).contains(slang)) {
                        chosenSubId = t.id;
                        chosenSubTrack = t;
                        break;
                    }
                }
            }
            if (chosenSubId < 0) {
                for (NexaPlaybackEngineHolder.MpvTrack t : subTracks) {
                    if (t.selected) {
                        chosenSubId = t.id;
                        chosenSubTrack = t;
                        break;
                    }
                }
            }
        }
        if (chosenSubId >= 0 && chosenSubTrack != null) {
            activateMpvEmbeddedSubTrack(chosenSubTrack);
        } else {
            boolean anySubSelected = false;
            for (NexaPlaybackEngineHolder.MpvTrack t : subTracks) {
                if (t.selected) { anySubSelected = true; break; }
            }
            if (anySubSelected) disableEmbeddedSubtitleTrack();
        }
    }

    private void activateMpvEmbeddedSubTrack(@NonNull NexaPlaybackEngineHolder.MpvTrack track) {
        if (mpv == null) return;
        activeMpvSubId = track.id;
        activeSubIsMpvExternal = false;
        activeSubIsBitmap = track.isBitmapSub();
        usingExternalSubtitle = false;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    if (!track.selected) {
                        mpv.setPropertyInt("sid", track.id);
                    }
                    // Text tracks render through SubtitleOverlayView for full customization (font, color, pinch, drag).
                    // Bitmap tracks (PGS, VobSub, DVD/DVB) render natively via libmpv.
                    setMpvSubVisibility(activeSubIsBitmap);
                } catch (Throwable ignored) {}
            }
        }
        if (activeSubIsBitmap) {
            currentMpvSubText = "";
            if (subtitleOverlay != null) subtitleOverlay.setSubtitleText("");
            syncMpvNativeSubtitleStyle();
        }
        if (subDelayMs != lastAppliedSubDelayMs || subSpeedPercent != lastAppliedSubSpeedPercent) {
            applyMpvSubDelayAndSpeed();
        }
    }

    private void removeActiveExternalMpvSubTrack() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized() && activeExternalMpvSubId >= 0) {
                try {
                    mpv.command(new String[]{"sub-remove", String.valueOf(activeExternalMpvSubId)});
                } catch (Throwable ignored) {}
            }
        }
        activeExternalMpvSubId = -1;
    }

    private void activateExternalSubtitleInMpv(@NonNull File subFile, @NonNull String displayName) {
        if (mpv == null) return;
        removeActiveExternalMpvSubTrack();
        activeExternalCues = null;
        externalSubtitleName = displayName;
        usingExternalSubtitle = false;
        activeSubIsMpvExternal = true;
        activeSubIsBitmap = false;
        currentMpvSubText = "";
        if (subtitleOverlay != null) subtitleOverlay.setSubtitleText("");
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                int prevSid = activeMpvSubId;
                mpv.command(new String[]{"sub-add", subFile.getAbsolutePath(), "select"});
                Integer sid = mpv.getPropertyInt("sid");
                if (sid == null || sid < 0 || sid == prevSid) {
                    List<NexaPlaybackEngineHolder.MpvTrack> subs = NexaPlaybackEngineHolder.parseTrackList(mpv, "sub");
                    int resolved = -1;
                    for (NexaPlaybackEngineHolder.MpvTrack tr : subs) {
                        if (tr.external && tr.selected) {
                            resolved = tr.id;
                            break;
                        }
                        if (tr.external && tr.id > resolved) {
                            resolved = tr.id;
                        }
                    }
                    if (resolved >= 0) sid = resolved;
                }
                if (sid != null && sid >= 0) {
                    activeMpvSubId = sid;
                    activeExternalMpvSubId = sid;
                }
                setMpvSubVisibility(true);
                syncMpvNativeSubtitleStyle();
                applyMpvSubDelayAndSpeed();
            } catch (Throwable ignored) {}
        }
    }

    private void syncMpvNativeSubtitleStyle() {
        if (mpv == null || prefs == null) return;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                int subSize = prefs.getSubSize();
                double scale = Math.max(0.5, Math.min(2.5, subSize / 20.0));
                mpv.setPropertyDouble("sub-scale", scale);
                String wantFont = MpvPlaybackConfig.mpvSubFontName(prefs.getSubFont());
                if (!wantFont.equals(lastAppliedSubFont)) {
                    mpv.setPropertyString("sub-font", wantFont);
                    lastAppliedSubFont = wantFont;
                }
                mpv.setPropertyString("sub-color", String.format(Locale.US, "#%06X", prefs.getSubColor() & 0xFFFFFF));
                int bgOp = Math.max(0, Math.min(255, prefs.getSubBgOpacity()));
                mpv.setPropertyString("sub-back-color", String.format(Locale.US, "#%02X000000", bgOp));
                mpv.setPropertyDouble("sub-outline-size", Math.max(0.0, prefs.getSubOutlineThickness() * 1.5));
                mpv.setPropertyDouble("sub-shadow-offset", prefs.isSubShadowEnabled() ? 1.0 : 0.0);
                mpv.setPropertyBoolean("sub-bold", prefs.isSubBold());
                int posPct;
                if (hudControlsShowing && lastHudObstacleTopPx > 0 && lastStageHeightPx > 0) {
                    int obstaclePct = Math.round((lastHudObstacleTopPx * 100f) / lastStageHeightPx) - 3;
                    posPct = clampInt(obstaclePct, 15, 96);
                } else {
                    float yNorm = prefs.getSubPosYNorm();
                    if (yNorm >= 0.1f && yNorm <= 0.98f) {
                        posPct = Math.round(yNorm * 100f);
                    } else {
                        posPct = Math.max(70, Math.min(97, 100 - Math.round(prefs.getSubBottomMargin() / 6f)));
                    }
                }
                mpv.setPropertyInt("sub-pos", posPct);
            } catch (Throwable ignored) {}
        }
    }

    private void applyMpvAudioDelay() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                mpv.setPropertyDouble("audio-delay", audioDelayMs / 1000.0);
                lastAppliedAudioDelayMs = audioDelayMs;
            } catch (Throwable ignored) {}
        }
    }

    private void applyMpvSubDelayAndSpeed() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                mpv.setPropertyDouble("sub-delay", subDelayMs / 1000.0);
                mpv.setPropertyDouble("sub-speed", Math.max(0.5, Math.min(2.0, subSpeedPercent / 100.0)));
                lastAppliedSubDelayMs = subDelayMs;
                lastAppliedSubSpeedPercent = subSpeedPercent;
            } catch (Throwable ignored) {}
        }
    }

    private void applyMpvVideoFilters() {
        if (mpv == null || prefs == null) return;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                int bri = clampInt(Math.round((prefs.getVideoBrightness() - 1.0f) * 100f), -100, 100);
                int con = clampInt(Math.round((prefs.getVideoContrast() - 1.0f) * 100f), -100, 100);
                int sat = clampInt(Math.round((prefs.getVideoSaturation() - 1.0f) * 100f), -100, 100);
                int gam = clampInt(Math.round((prefs.getVideoGamma() - 1.0f) * 100f), -100, 100);
                int hue = clampInt(Math.round(prefs.getVideoHue() * (100f / 180f)), -100, 100);
                int deint = prefs.getDeinterlaceMode();
                boolean isDefault = (bri == 0 && con == 0 && sat == 0 && gam == 0 && hue == 0 && deint == 0);
                if (isDefault && filtersWereDefault) return;
                filtersWereDefault = isDefault;
                mpv.setPropertyInt("brightness", bri);
                mpv.setPropertyInt("contrast", con);
                mpv.setPropertyInt("saturation", sat);
                mpv.setPropertyInt("gamma", gam);
                mpv.setPropertyInt("hue", hue);
                String deintVal = (deint == 1) ? "auto" : ((deint == 2) ? "yes" : "no");
                mpv.setPropertyString("deinterlace", deintVal);
            } catch (Throwable ignored) {}
        }
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private void updateOverlaySubtitleAt(long mediaTimeMs) {
        if (subtitleOverlay == null) return;
        if (usingExternalSubtitle && activeExternalCues != null) {
            long subTimeMs = Math.round((mediaTimeMs - subDelayMs) * (subSpeedPercent / 100.0));
            String plain = SubtitleCueParser.findActiveText(activeExternalCues, subTimeMs);
            String styled = SubtitleCueParser.findActiveStyledHtml(activeExternalCues, subTimeMs);
            subtitleOverlay.setSubtitleContent(plain, styled);
        }
    }

    private static int findMatchingMpvTrackId(@NonNull List<NexaPlaybackEngineHolder.MpvTrack> tracks, @NonNull String spec) {
        String[] parts = spec.split("\\|", -1);
        if (spec.startsWith("MPV|") && parts.length >= 3) {
            int wantId = -1;
            try { wantId = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
            String wantName = parts[2].trim().toLowerCase(Locale.US);
            for (NexaPlaybackEngineHolder.MpvTrack t : tracks) {
                if (!wantName.isEmpty() && t.displayLabel().trim().toLowerCase(Locale.US).equals(wantName)) {
                    return t.id;
                }
            }
            for (NexaPlaybackEngineHolder.MpvTrack t : tracks) {
                if (t.id == wantId) return t.id;
            }
        } else if (spec.startsWith("VLC|") && parts.length >= 3) {
            String wantName = parts[2].trim().toLowerCase(Locale.US);
            for (NexaPlaybackEngineHolder.MpvTrack t : tracks) {
                String lbl = t.displayLabel().toLowerCase(Locale.US);
                if (!wantName.isEmpty() && (lbl.contains(wantName) || wantName.contains(t.lang.toLowerCase(Locale.US)))) {
                    return t.id;
                }
            }
        } else if (spec.startsWith("EXO|") && parts.length >= 6) {
            String wantLang = parts[1].trim().toLowerCase(Locale.US);
            String wantLabel = parts[2].trim().toLowerCase(Locale.US);
            for (NexaPlaybackEngineHolder.MpvTrack t : tracks) {
                String lbl = t.displayLabel().toLowerCase(Locale.US);
                if ((!wantLabel.isEmpty() && lbl.contains(wantLabel))
                        || (!wantLang.isEmpty() && t.lang.equalsIgnoreCase(wantLang))) {
                    return t.id;
                }
            }
        }
        return -1;
    }

    private void restoreSavedExternalSubFileAsync(@NonNull String filePath, int seq) {
        File saved = new File(filePath);
        if (!saved.exists() || !saved.canRead()) return;
        lastPickedExternalSubFile = saved;
        lastPickedExternalSubSpec = "EXT_FILE:" + saved.getAbsolutePath();
        if (isLibassStyledSubtitle(saved.getName())) {
            lastPickedExternalIsLibass = true;
            lastPickedExternalSubCues = null;
            activateExternalSubtitleInMpv(saved, saved.getName());
            return;
        }
        playerBgExec.execute(() -> {
            List<SubtitleCueParser.Cue> parsed = SubtitleCueParser.parse(saved, prefs.getSubEncoding());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !hasActivePlayer() || seq != playbackSeq) return;
                if (!parsed.isEmpty()) {
                    removeActiveExternalMpvSubTrack();
                    activeExternalCues = parsed;
                    lastPickedExternalSubCues = parsed;
                    lastPickedExternalIsLibass = false;
                    externalSubtitleName = saved.getName();
                    usingExternalSubtitle = true;
                    activeSubIsBitmap = false;
                    activeSubIsMpvExternal = false;
                    activeMpvSubId = -1;
                    disableEmbeddedSubtitleTrack();
                    updateOverlaySubtitleAt(getCurrentPositionMs());
                } else {
                    lastPickedExternalIsLibass = true;
                    lastPickedExternalSubCues = null;
                    activateExternalSubtitleInMpv(saved, saved.getName());
                }
            });
        });
    }

    private void handlePlaybackEnded() {
        isPausedByUser = true;
        cancelVolumeRamp();
        btnPlayPause.setImageResource(R.drawable.ic_play);
        updateMediaSessionState(PlaybackState.STATE_STOPPED);
        if (PlaylistHolder.currentList != null && PlaylistHolder.currentIndex >= 0 && PlaylistHolder.currentIndex < PlaylistHolder.currentList.size()) {
            VideoItem fin = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
            if (!fin.isVaultItem && fin.path != null) {
                prefs.savePosition(fin.path, 0L);
                prefs.setCompleted(fin.path, true);
            }
        }
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if (holder.isSleepAtEnd()) {
            holder.cancelSleepTimer();
            isEnded = true;
            boolean closePlayer = prefs != null && prefs.getSleepTimerAction() == 1;
            applySleepTimerExpiredAction(closePlayer);
            return;
        }
        boolean hasNext = PlaylistHolder.currentIndex + 1 < PlaylistHolder.currentList.size();
        launchedFromResume = false;
        if (repeatMode == 1) {
            playCurrentIndex();
        } else if (hasNext && (prefs.isAutoNext() || repeatMode == 2)) {
            PlaylistHolder.currentIndex++;
            playCurrentIndex();
        } else if (repeatMode == 2) {
            PlaylistHolder.currentIndex = 0;
            playCurrentIndex();
        } else if (holder.isSleepAtQueueEnd()) {
            holder.cancelSleepTimer();
            isEnded = true;
            boolean closePlayer = prefs != null && prefs.getSleepTimerAction() == 1;
            applySleepTimerExpiredAction(closePlayer);
        } else {
            isEnded = true;
            updatePipParams();
        }
    }

    // --- FAST SMOOTH SEEKING ---

    private String formatEndTime(long posMs, long totalMs) {
        if (prefs != null && !prefs.isShowRemainingTime()) return fmt(Math.max(0, totalMs));
        return "-" + fmt(Math.max(0, totalMs - posMs));
    }

    private void updateSeekUi(long targetMs, long lengthMs) {
        if (!isDraggingSeek && seekBar != null) seekBar.setProgress((int) targetMs);
        if (tvCurrentTime != null) tvCurrentTime.setText(fmt(targetMs));
        if (tvRemainingTime != null) tvRemainingTime.setText(formatEndTime(targetMs, lengthMs));
    }

    private void dispatchMpvSeek(long targetMs, boolean exact) {
        isEnded = false;
        mpvMediaEndedSent = false;
        lastKnownPosMs = targetMs;
        NexaPlaybackEngineHolder.get().lastPosMs = targetMs;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    String secStr = String.format(Locale.US, "%.3f", Math.max(0L, targetMs) / 1000.0);
                    mpv.command(new String[]{"seek", secStr, exact ? "absolute+exact" : "absolute+keyframes"});
                } catch (Throwable ignored) {}
            }
        }
        updateOverlaySubtitleAt(targetMs);
    }

    private void requestSeek(long positionMs, boolean updateUi, boolean fastSeek, boolean fromRelease) {
        if (!hasActivePlayer()) return;
        long length = getTotalLengthMs();
        long now = SystemClock.elapsedRealtime();
        SeekCoordinator.SeekAction action = seekCoordinator.requestSeek(positionMs, length, now, fromRelease);
        if (updateUi) updateSeekUi(action.targetMs, length);
        if (action.dispatchNow) {
            handler.removeCallbacks(seekFlushRun);
            // Match Neo-x: use fast keyframe seeks during scrub drag/release; reserve exact seeks for explicit jumps
            boolean useExact = !fastSeek;
            dispatchMpvSeek(action.targetMs, useExact);
        } else if (action.scheduleFlushDelayMs > 0L) {
            handler.removeCallbacks(seekFlushRun);
            handler.postDelayed(seekFlushRun, action.scheduleFlushDelayMs);
        }
    }

    private void flushPendingSeek() {
        if (isFinishing() || isDestroyed() || !hasActivePlayer()) return;
        SeekCoordinator.SeekAction action = seekCoordinator.popPendingFlush(SystemClock.elapsedRealtime());
        if (action.dispatchNow && action.targetMs >= 0L) {
            updateSeekUi(action.targetMs, getTotalLengthMs());
            dispatchMpvSeek(action.targetMs, false);
        }
    }

    private void seekToPosition(long positionMs) {
        requestSeek(positionMs, true, true, false);
    }

    private void stepSeekBy(long deltaMs) {
        if (!hasActivePlayer()) return;
        long max = getTotalLengthMs();
        long cur = getCurrentPositionMs();
        long t = max > 0 ? Math.max(0L, Math.min(max, cur + deltaMs)) : Math.max(0L, cur + deltaMs);
        requestSeek(t, true, true, true);
        showSeekHud(t, deltaMs);
    }

    private void switchPrevVideo() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastSwitchAtMs < 160L) return;
        lastSwitchAtMs = now;
        if (PlaylistHolder.currentIndex > 0) {
            launchedFromResume = false;
            saveCurrentPos();
            PlaylistHolder.currentIndex--;
            playCurrentIndex();
        } else {
            showHud("First item in queue");
        }
    }

    private void switchNextVideo() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastSwitchAtMs < 160L) return;
        lastSwitchAtMs = now;
        if (PlaylistHolder.currentIndex + 1 < PlaylistHolder.currentList.size()) {
            launchedFromResume = false;
            saveCurrentPos();
            PlaylistHolder.currentIndex++;
            playCurrentIndex();
        } else {
            showHud("Last item in queue");
        }
    }

    // --- BUTTONS & CONTROLS ---

    private void setupButtons() {
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) {
                if (u) {
                    tvCurrentTime.setText(fmt(p));
                    tvRemainingTime.setText(formatEndTime(p, totalLen));
                    long now = SystemClock.elapsedRealtime();
                    if (now - lastDragSeekDispatchMs >= DRAG_SEEK_THROTTLE_MS) {
                        lastDragSeekDispatchMs = now;
                        requestSeek(p, false, true, false);
                    }
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {
                isDraggingSeek = true;
                lastDragSeekDispatchMs = 0L;
                handler.removeCallbacks(hideRun);
                if (!isMuted && !isPausedByUser) {
                    applyVolumeImmediate(0.0);
                }
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                isDraggingSeek = false;
                requestSeek(sb.getProgress(), true, true, true);
                if (audioMutedForStartupRamp && !isPausedByUser && !isMuted) {
                    triggerStartupAudioRampIfNeeded();
                } else if (!isPausedByUser && !isMuted) {
                    if (prefs != null && prefs.isStartupFadeEnabled()) {
                        rampVolumeTo(0f, volumeBoost, resolveAntiPopRampMs(SEEK_RESUME_FADE_MS));
                    } else {
                        applyVolumeImmediate(volumeBoost);
                    }
                }
                scheduleHide();
            }
        });

        View decoderTapTarget = btnDecoderBadgeWrap != null ? btnDecoderBadgeWrap : tvDecoderBadge;
        if (decoderTapTarget != null) decoderTapTarget.setOnClickListener(v -> PlayerOverlayHelper.showDecoderSheet(this, this));
        if (tvAbBadge != null) {
            tvAbBadge.setOnClickListener(v -> {
                setAbRange(-1L, -1L);
                updateAbBadgeUi();
                showHud("A-B Repeat Off");
            });
            tvAbBadge.setOnLongClickListener(v -> {
                PlayerSleepBookmarkHelper.showAbRepeatSheet(this, this);
                return true;
            });
        }
        if (btnPlayerBack != null) btnPlayerBack.setOnClickListener(v -> handleBackNavigation());
        if (btnPlayerQueue != null) btnPlayerQueue.setOnClickListener(v -> PlayerOverlayHelper.showPlayingQueueSheet(this, this));
        if (btnScreenshot != null) btnScreenshot.setOnClickListener(v -> onScreenshotClicked());
        if (btnPlayerMute != null) btnPlayerMute.setOnClickListener(v -> onMuteClicked());
        if (btnPlayerRotate != null) btnPlayerRotate.setOnClickListener(v -> onRotateClicked());

        if (btnFloatAudio != null) btnFloatAudio.setOnClickListener(v -> PlayerOverlayHelper.showAudioSheet(this, this));
        if (btnFloatSub != null) btnFloatSub.setOnClickListener(v -> PlayerOverlayHelper.showSubtitleSheet(this, this));
        if (btnFloatBgPlay != null) btnFloatBgPlay.setOnClickListener(v -> onBgPlayClicked());
        if (btnFloatPip != null) btnFloatPip.setOnClickListener(v -> enterPipSmoothly());
        if (btnFloatSpeed != null) btnFloatSpeed.setOnClickListener(v -> PlayerOverlayHelper.showSpeedSheet(this, this));
        if (btnFloatTools != null) btnFloatTools.setOnClickListener(v -> PlayerOverlayHelper.showPlaybackToolsSheet(this, this));

        btnPlayPause.setOnClickListener(v -> {
            if (hasActivePlayer()) {
                if (!isPausedByUser) pausePlayback();
                else {
                    resumePlayback();
                    scheduleHide();
                }
            }
        });

        btnFullscreen.setOnClickListener(v -> {
            cycleAspectRatio();
            scheduleHide();
        });
        btnFullscreen.setOnLongClickListener(v -> {
            toggleOrientation();
            scheduleHide();
            return true;
        });

        btnPrevVideo.setOnClickListener(v -> { switchPrevVideo(); scheduleHide(); });
        btnNextVideo.setOnClickListener(v -> { switchNextVideo(); scheduleHide(); });

        View.OnClickListener toggleTimeMode = v -> {
            boolean showRem = !prefs.isShowRemainingTime();
            prefs.setShowRemainingTime(showRem);
            long cur = getCurrentPositionMs();
            long len = getTotalLengthMs();
            tvRemainingTime.setText(formatEndTime(cur, len));
            showHud(showRem ? "Showing remaining time" : "Showing total duration");
            scheduleHide();
        };
        tvCurrentTime.setOnClickListener(toggleTimeMode);
        tvRemainingTime.setOnClickListener(toggleTimeMode);

        View.OnClickListener startOverAction = v -> {
            startOverAvailable = false;
            pendingResumeMs = 0L;
            pendingResumeApplied = true;
            resumeSeekPending = false;
            hideStartOverPill(true);
            requestSeek(0L, true, true, true);
            if (isPausedByUser || isEnded) {
                resumePlayback();
            }
            showHud("Started from beginning");
            if (controlsOverlay.getVisibility() == View.VISIBLE) scheduleHide();
        };
        if (btnStartOverMain != null) btnStartOverMain.setOnClickListener(startOverAction);
        if (btnResumeSettings != null) {
            btnResumeSettings.setOnClickListener(v -> {
                hideStartOverPill(true);
                PlayerOverlayHelper.showResumeModeSheet(this, this);
            });
        }
        if (btnDismissStartOver != null) {
            btnDismissStartOver.setOnClickListener(v -> {
                startOverAvailable = false;
                hideStartOverPill(true);
            });
        }
        View.OnTouchListener holdPillTouch = (v, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                handler.removeCallbacks(hideStartOverRun);
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(hideStartOverRun);
                handler.postDelayed(hideStartOverRun, 5000L);
            }
            return false;
        };
        if (btnStartOver != null) btnStartOver.setOnTouchListener(holdPillTouch);
        if (btnStartOverMain != null) btnStartOverMain.setOnTouchListener(holdPillTouch);
        if (btnResumeSettings != null) btnResumeSettings.setOnTouchListener(holdPillTouch);
        if (btnDismissStartOver != null) btnDismissStartOver.setOnTouchListener(holdPillTouch);

        btnLockScreen.setOnClickListener(v -> {
            setLockState(true, false);
            hideControlsImmediately();
            hideStartOverPill(false);
            showUnlockBtnTemporarily();
        });
        btnLockScreen.setOnLongClickListener(v -> {
            setLockState(true, true);
            hideControlsImmediately();
            hideStartOverPill(false);
            showUnlockBtnTemporarily();
            showHud("Kids Lock Active (Long-press to unlock)");
            return true;
        });

        btnUnlock.setOnClickListener(v -> {
            if (!kidsLock) {
                setLockState(false, false);
                handler.removeCallbacks(hideUnlockRun);
                btnUnlock.setVisibility(View.GONE);
                showControls();
            } else {
                showHud("Long-press lock to exit");
                showUnlockBtnTemporarily();
            }
        });
        btnUnlock.setOnLongClickListener(v -> {
            setLockState(false, false);
            handler.removeCallbacks(hideUnlockRun);
            btnUnlock.setVisibility(View.GONE);
            showControls();
            return true;
        });
    }

    private void setLockState(boolean locked, boolean kids) {
        isLocked = locked;
        kidsLock = kids;
        if (btnLockScreen != null) {
            btnLockScreen.setImageResource(locked ? R.drawable.ic_lock_padlock : R.drawable.ic_lock_open);
        }
        if (subtitleOverlay != null) {
            subtitleOverlay.setInteractionLocked(locked);
        }
    }

    // --- PICTURE IN PICTURE ---

    private PictureInPictureParams buildPipParams() {
        boolean playing = isPlaybackRunning() || (!isPausedByUser && !isEnded);
        boolean autoEnter = !isBgPlay && !isModalOpen && playing && !isLocked && hasStartedPlayback;
        return PlayerMediaSessionHelper.buildPipParams(
                this, getCurrentItem(), videoWidth, videoHeight, videoRotationDeg,
                videoStageContainer, playing, autoEnter,
                ACTION_PIP_CONTROL, EXTRA_PIP_CMD, PIP_CMD_PREV, PIP_CMD_PLAY_PAUSE, PIP_CMD_NEXT);
    }

    private void updatePipParams() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                && !isFinishing() && !isDestroyed()) {
            try {
                PictureInPictureParams params = buildPipParams();
                if (params != null) setPictureInPictureParams(params);
            } catch (Exception ignored) {}
        }
    }

    private void enterPipSmoothly() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            try {
                wasBgPlayBeforePip = isBgPlay;
                isBgPlay = false;
                updateBgPlayTint();
                pipSessionActive = true;
                hidePipIncompatibleOverlays();
                PictureInPictureParams params = buildPipParams();
                if (params != null) enterPictureInPictureMode(params);
            } catch (Exception e) {
                isBgPlay = wasBgPlayBeforePip;
                wasBgPlayBeforePip = false;
                updateBgPlayTint();
                pipSessionActive = false;
                showHud("PiP unavailable");
            }
        } else {
            showHud("PiP not supported");
        }
    }

    private void hidePipIncompatibleOverlays() {
        dismissAllActiveDialogs();
        hudControlsShowing = false;
        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setVisibility(View.GONE);
        }
        hideStartOverPill(false);
        updateSubtitleHudClearanceForState(false, false);
        if (topHudPill != null) topHudPill.setVisibility(View.GONE);
        if (seekHudContainer != null) seekHudContainer.setVisibility(View.GONE);
        if (tvGestureHud != null) tvGestureHud.setVisibility(View.GONE);
        if (tvFastBadge != null) tvFastBadge.setVisibility(View.GONE);
        if (tvAbBadge != null) tvAbBadge.setVisibility(View.GONE);
        if (tvLeftSeekHud != null) tvLeftSeekHud.setVisibility(View.GONE);
        if (tvRightSeekHud != null) tvRightSeekHud.setVisibility(View.GONE);
        if (btnUnlock != null) btnUnlock.setVisibility(View.GONE);
    }

    private void terminatePipSessionAndAudio() {
        cancelVolumeRamp();
        pipSessionActive = false;
        wasInPipMode = false;
        pendingPipExitCheck = false;
        showControlsAfterPipExpand = false;
        wasBgPlayBeforePip = false;
        isBgPlay = false;
        resumeAfterBackground = false;
        detachedToBgService = false;
        isPausedByUser = true;
        detachMpvObservers();
        NexaPlaybackEngineHolder.get().stopAndReleaseAll(this);
        mpv = null;
        finishAndRemoveTask();
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            if (!isBgPlay && !isLocked && !isPausedByUser && isPlaybackRunning() && !isModalOpen && !isFinishing()) {
                enterPipSmoothly();
            }
        }
    }

    @Override
    public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        wasInPipMode = isInPictureInPictureMode;
        pendingPipExitCheck = !isInPictureInPictureMode;
        if (isInPictureInPictureMode) {
            if (!pipSessionActive) {
                wasBgPlayBeforePip = wasBgPlayBeforePip || isBgPlay;
            }
            pipSessionActive = true;
            showControlsAfterPipExpand = false;
            isBgPlay = false;
            updateBgPlayTint();
            hidePipIncompatibleOverlays();
            applyMpvRatioAndTransformForPip(true);
            if (subtitleOverlay != null) {
                int sw = videoStageContainer != null ? videoStageContainer.getWidth() : 0;
                int sh = videoStageContainer != null ? videoStageContainer.getHeight() : 0;
                subtitleOverlay.setDisplayScaleContext(true, sw, sh);
            }
        } else {
            showControlsAfterPipExpand = !isLocked;
            if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                isBgPlay = wasBgPlayBeforePip;
                wasBgPlayBeforePip = false;
                updateBgPlayTint();
            }
            if (subtitleOverlay != null) {
                int sw = videoStageContainer != null ? videoStageContainer.getWidth() : 0;
                int sh = videoStageContainer != null ? videoStageContainer.getHeight() : 0;
                subtitleOverlay.setDisplayScaleContext(false, sw, sh);
            }
            applyOrientationHudLayout();
            applyResponsivePlayerPanelLayout();
            applyMpvRatioAndTransform();
            if (!getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                boolean screenOn = pm == null || pm.isInteractive();
                if (screenOn && !isChangingConfigurations()) {
                    terminatePipSessionAndAudio();
                }
            }
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyOrientationHudLayout();
        applyResponsivePlayerPanelLayout();
        applyHudTransforms();
        updateStartOverPosition(false);
        updateSubtitleHudClearance(false);
        if (videoStageContainer != null) {
            videoStageContainer.post(this::applyMpvRatioAndTransform);
        }
        updatePipParams();
    }

    // --- CUSTOMIZATION & SHEETS ---

    private void applyDecoderMode(int mode, boolean onlyThisFile) {
        if (!hasActivePlayer() || PlaylistHolder.currentList.isEmpty()) return;
        VideoItem it = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
        if (onlyThisFile && it.path != null) {
            prefs.setFileDecoderMode(it.path, mode);
        } else {
            decoderMode = mode;
            prefs.setDecoderMode(mode);
            if (it.path != null) prefs.setFileDecoderMode(it.path, -1);
        }
        triedDecoderSlotsMask = 0;
        fallbackAttempted = false;
        activeDecoder = mode;
        activeEngineSlot = MediaProbeHelper.slotForDecoder(mode);
        if (mpv != null) {
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try {
                        String wantHwdec = MediaProbeHelper.mpvHwdecValue(mode);
                        mpv.setPropertyString("hwdec", wantHwdec);
                        lastAppliedHwdec = wantHwdec;
                    } catch (Throwable ignored) {}
                }
            }
            applySwPerformanceTuning(mode == MediaProbeHelper.DECODER_SW);
            applyMpvRatioAndTransform();
            // Re-seek gently so the decoder swap takes effect on the next frame immediately
            long pos = getCurrentPositionMs();
            if (pos > 0L) dispatchMpvSeek(pos, true);
        }
        updateDecoderBadgeUi();
        syncStateToEngineHolder();
        if (isMirrored && (mode == MediaProbeHelper.DECODER_HW || mode == MediaProbeHelper.DECODER_AUTO)) {
            showHud("HW+ (Copy) active for Mirror Flip");
        } else {
            showHud((onlyThisFile ? "File Decoder: " : "Decoder: ") + new String[]{"Auto", "HW", "HW+", "SW"}[clampInt(mode, 0, 3)]);
        }
    }

    private void toggleOrientation() {
        setRequestedOrientation(getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE
                ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }

    private void applySpeedToActiveEngine() {
        applySpecificSpeedToActiveEngine(currentSpeed);
        updateSpeedBadgeUi();
    }

    private void applySpecificSpeedToActiveEngine(float speed) {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                boolean pitchNeeded = prefs == null || prefs.isPitchPreserveSpeed();
                if (lastAppliedPitchCorrection == null || lastAppliedPitchCorrection != pitchNeeded) {
                    mpv.setPropertyBoolean("audio-pitch-correction", pitchNeeded);
                    lastAppliedPitchCorrection = pitchNeeded;
                }
                if (Double.isNaN(lastAppliedSpeed) || Math.abs(lastAppliedSpeed - speed) > 0.001) {
                    mpv.setPropertyDouble("speed", speed);
                    lastAppliedSpeed = speed;
                }
            } catch (Throwable ignored) {}
        }
    }

    @Override
    protected void onActivityResult(int req, int res, @Nullable Intent data) {
        super.onActivityResult(req, res, data);
        suppressBgDetachForPicker = false;
        if (res != RESULT_OK || data == null || data.getData() == null || !hasActivePlayer()) return;
        final Uri uri = data.getData();
        final int seq = playbackSeq;
        if (req == 202) {
            playerBgExec.execute(() -> {
                String name = resolveDisplayName(uri);
                if (!name.contains(".")) name += ".srt";
                final String finalName = name;
                final File copied = copyUriToCache(uri, "ext_sub_" + System.currentTimeMillis() + "_" + finalName);
                if (copied == null) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) showHud("Failed to open subtitle file");
                    });
                    return;
                }
                NexaPlaybackEngineHolder.get().replaceTempSubFile(copied);
                final boolean useLibass = isLibassStyledSubtitle(finalName);
                final List<SubtitleCueParser.Cue> parsed = useLibass
                        ? Collections.emptyList()
                        : SubtitleCueParser.parse(copied, prefs.getSubEncoding());
                final String savedSpec = (useLibass || !parsed.isEmpty())
                        ? savePersistentExternalSubtitle(copied, finalName)
                        : null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !hasActivePlayer() || seq != playbackSeq) return;
                    if (!useLibass && !parsed.isEmpty()) {
                        removeActiveExternalMpvSubTrack();
                        activeExternalCues = parsed;
                        lastPickedExternalSubCues = parsed;
                        lastPickedExternalSubFile = copied;
                        lastPickedExternalIsLibass = false;
                        lastPickedExternalSubSpec = savedSpec;
                        externalSubtitleName = finalName;
                        usingExternalSubtitle = true;
                        activeSubIsBitmap = false;
                        activeSubIsMpvExternal = false;
                        activeMpvSubId = -1;
                        disableEmbeddedSubtitleTrack();
                        updateOverlaySubtitleAt(getCurrentPositionMs());
                        showHud("Subtitle loaded");
                    } else if (mpv != null) {
                        lastPickedExternalSubCues = null;
                        lastPickedExternalSubFile = copied;
                        lastPickedExternalIsLibass = true;
                        lastPickedExternalSubSpec = savedSpec;
                        activateExternalSubtitleInMpv(copied, finalName);
                        showHud("Subtitle loaded");
                    } else {
                        showHud("Unsupported subtitle file");
                    }
                });
            });
        } else if (req == 203) {
            playerBgExec.execute(() -> {
                String name = resolveDisplayName(uri);
                final File copied = copyUriToCache(uri, "ext_aud_" + System.currentTimeMillis() + "_" + name);
                if (copied == null) {
                    runOnUiThread(() -> {
                        if (!isFinishing() && !isDestroyed()) showHud("Unable to add audio track");
                    });
                    return;
                }
                final File persisted = savePersistentExternalAudio(copied, name);
                final File target = persisted != null ? persisted : copied;
                NexaPlaybackEngineHolder.get().replaceTempAudioFile(target);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !hasActivePlayer() || seq != playbackSeq) return;
                    synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                        if (mpv != null && mpv.isInitialized()) {
                            try {
                                mpv.command(new String[]{"audio-add", target.getAbsolutePath(), "select"});
                                activeExternalAudioPath = target.getAbsolutePath();
                                syncStateToEngineHolder();
                                showHud("Audio track loaded");
                            } catch (Throwable t) {
                                showHud("Unable to add audio track");
                            }
                        }
                    }
                });
            });
        }
    }

    // --- ASPECT RATIO, TRANSFORM & SCREENSHOT ---

    private static final String[] ASPECT_NAMES = {"Best Fit", "16:9", "4:3", "1:1", "21:9 Cinema", "18:9", "Crop (Fill)", "Stretch"};

    private void applyMpvRatioAndTransform() {
        boolean inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
        applyMpvRatioAndTransformForPip(inPip);
    }

    private void applyMpvRatioAndTransformForPip(boolean inPip) {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                String aspectOverride;
                switch (ratioMode) {
                    case 1: aspectOverride = "16:9"; break;
                    case 2: aspectOverride = "4:3"; break;
                    case 3: aspectOverride = "1:1"; break;
                    case 4: aspectOverride = "21:9"; break;
                    case 5: aspectOverride = "18:9"; break;
                    case 0:
                    case 6:
                    case 7:
                    default: aspectOverride = "-1"; break;
                }
                if (!aspectOverride.equals(lastAppliedAspectOverride)) {
                    mpv.setPropertyString("video-aspect-override", aspectOverride);
                    lastAppliedAspectOverride = aspectOverride;
                }
                boolean keepAspect = inPip || ratioMode != 7;
                if (lastAppliedKeepAspect == null || lastAppliedKeepAspect != keepAspect) {
                    mpv.setPropertyBoolean("keepaspect", keepAspect);
                    lastAppliedKeepAspect = keepAspect;
                }
                double panscan = (!inPip && ratioMode == 6) ? 1.0 : 0.0;
                if (Double.isNaN(lastAppliedPanscan) || Math.abs(lastAppliedPanscan - panscan) > 0.0001) {
                    mpv.setPropertyDouble("panscan", panscan);
                    lastAppliedPanscan = panscan;
                }

                double effectiveZoom = inPip ? 1.0 : Math.max(0.5, Math.min(4.0, zoomScale));
                double mpvZoom = Math.log(effectiveZoom) / Math.log(2.0);
                if (Double.isNaN(lastAppliedVideoZoom) || Math.abs(lastAppliedVideoZoom - mpvZoom) > 0.0001) {
                    mpv.setPropertyDouble("video-zoom", mpvZoom);
                    lastAppliedVideoZoom = mpvZoom;
                }

                double maxPan = (!inPip && effectiveZoom > 1.02)
                        ? Math.min(0.45, (effectiveZoom - 1.0) / (2.0 * effectiveZoom))
                        : 0.0;
                if (maxPan <= 0.0) {
                    panX = 0f;
                    panY = 0f;
                } else {
                    float fMax = (float) maxPan;
                    panX = Math.max(-fMax, Math.min(fMax, panX));
                    panY = Math.max(-fMax, Math.min(fMax, panY));
                }
                double targetPanX = inPip ? 0.0 : panX;
                double targetPanY = inPip ? 0.0 : panY;
                if (Double.isNaN(lastAppliedPanX) || Math.abs(lastAppliedPanX - targetPanX) > 0.0005) {
                    mpv.setPropertyDouble("video-pan-x", targetPanX);
                    lastAppliedPanX = targetPanX;
                }
                if (Double.isNaN(lastAppliedPanY) || Math.abs(lastAppliedPanY - targetPanY) > 0.0005) {
                    mpv.setPropertyDouble("video-pan-y", targetPanY);
                    lastAppliedPanY = targetPanY;
                }

                int rot = ((videoRotationDeg % 360) + 360) % 360;
                if (rot != lastAppliedVideoRotate) {
                    mpv.setPropertyInt("video-rotate", rot);
                    lastAppliedVideoRotate = rot;
                }
                boolean mirrorActive = !inPip && isMirrored;
                String wantVf = mirrorActive ? "hflip" : "";
                boolean vfChanged = !wantVf.equals(lastAppliedVf);
                if (mirrorActive && (activeDecoder == MediaProbeHelper.DECODER_HW || activeDecoder == MediaProbeHelper.DECODER_AUTO)) {
                    // CPU/GPU video filter hflip requires non-zero-copy frames on Android MediaCodec
                    String copyHwdec = "mediacodec-copy";
                    if (!copyHwdec.equals(lastAppliedHwdec)) {
                        mpv.setPropertyString("hwdec", copyHwdec);
                        lastAppliedHwdec = copyHwdec;
                    }
                } else if (!mirrorActive && vfChanged && "hflip".equals(lastAppliedVf)) {
                    int fileOverride = (activeKeyPath != null && prefs != null) ? prefs.getFileDecoderMode(activeKeyPath) : -1;
                    int baseMode = fileOverride >= 0 ? fileOverride : decoderMode;
                    int restoreMode = fallbackAttempted ? activeDecoder : baseMode;
                    String wantHwdec = MediaProbeHelper.mpvHwdecValue(restoreMode);
                    if (!wantHwdec.equals(lastAppliedHwdec)) {
                        mpv.setPropertyString("hwdec", wantHwdec);
                        lastAppliedHwdec = wantHwdec;
                    }
                }
                if (vfChanged) {
                    mpv.setPropertyString("vf", wantVf);
                    lastAppliedVf = wantVf;
                }
            } catch (Throwable ignored) {}
        }
    }

    private void cycleAspectRatio() {
        if (!hasActivePlayer()) return;
        ratioMode = (ratioMode + 1) % ASPECT_NAMES.length;
        zoomScale = 1.0f;
        panX = 0f;
        panY = 0f;
        applyMpvRatioAndTransform();
        syncStateToEngineHolder();
        showHud("Ratio: " + ASPECT_NAMES[ratioMode]);
    }

    private void saveScreenshotBitmap(Bitmap bmp) {
        final Context appCtx = getApplicationContext();
        playerBgExec.execute(() -> {
            Uri uri = null;
            boolean ok = false;
            try {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, "ZynkPlayer_" + System.currentTimeMillis() + ".jpg");
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/ZynkPlayer");
                    cv.put(MediaStore.Images.Media.IS_PENDING, 1);
                }
                uri = appCtx.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri != null) {
                    try (OutputStream os = appCtx.getContentResolver().openOutputStream(uri)) {
                        if (os != null) {
                            ok = bmp.compress(Bitmap.CompressFormat.JPEG, 95, os);
                        }
                    }
                    if (ok && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ContentValues done = new ContentValues();
                        done.put(MediaStore.Images.Media.IS_PENDING, 0);
                        appCtx.getContentResolver().update(uri, done, null, null);
                    }
                }
            } catch (Exception ignored) {
                ok = false;
            } finally {
                if (!ok && uri != null) {
                    try { appCtx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                }
                if (!bmp.isRecycled()) {
                    bmp.recycle();
                }
            }
            final boolean savedOk = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Toast.makeText(
                        this,
                        savedOk ? "Saved to Pictures/ZynkPlayer" : "Screenshot failed",
                        Toast.LENGTH_SHORT).show();
            });
        });
    }

    private void takeScreenshot() {
        VideoItem cur = getCurrentItem();
        if (cur != null && cur.isVaultItem) {
            Toast.makeText(this, "Screenshots are disabled for Private Vault videos", Toast.LENGTH_SHORT).show();
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            NexaApp.suppressNextBackgroundLock();
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_WRITE_SCREENSHOT);
            return;
        }
        try {
            if (mpvSurfaceView == null || mpvSurfaceView.getWidth() <= 0 || mpvSurfaceView.getHeight() <= 0
                    || getValidMpvSurface() == null) {
                Toast.makeText(this, "Screenshot unavailable", Toast.LENGTH_SHORT).show();
                return;
            }
            Bitmap bmp = Bitmap.createBitmap(mpvSurfaceView.getWidth(), mpvSurfaceView.getHeight(), Bitmap.Config.ARGB_8888);
            PixelCopy.request(mpvSurfaceView, bmp, res -> {
                if (res == PixelCopy.SUCCESS) {
                    saveScreenshotBitmap(bmp);
                } else {
                    if (!bmp.isRecycled()) bmp.recycle();
                    Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show();
                }
            }, handler);
        } catch (Exception e) {
            Toast.makeText(this, "Screenshot failed", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_POST_NOTIF_BG) {
            if (granted && NexaPlaybackEngineHolder.get().bgServiceActive) {
                NexaPlaybackService.updateIfRunning(this);
            }
        } else if (requestCode == REQ_WRITE_SCREENSHOT) {
            if (granted) {
                takeScreenshot();
            } else {
                showHud("Storage permission needed to save screenshot");
            }
        }
    }

    static int resolveDoubleTapZone(float x, float width) {
        if (width <= 0f) return 0;
        float third = width / 3f;
        if (x < third) return -1;
        if (x > third * 2f) return 1;
        return 0;
    }

    // --- TOUCH GESTURES ---

    private void setupGestures() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        ScaleGestureDetector sgd = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            float prevFocusX, prevFocusY;
            @Override public boolean onScaleBegin(ScaleGestureDetector d) {
                if (!prefs.isGesturePinch() || isLocked || !hasActivePlayer()) return false;
                prevFocusX = d.getFocusX();
                prevFocusY = d.getFocusY();
                return true;
            }
            @Override public boolean onScale(ScaleGestureDetector d) {
                if (!prefs.isGesturePinch() || isLocked || !hasActivePlayer()) return false;
                float sens = prefs.getPinchSensitivity();
                float adjFactor = Math.max(0.5f, 1.0f + (d.getScaleFactor() - 1.0f) * sens);
                zoomScale = Math.max(0.5f, Math.min(4.0f, zoomScale * adjFactor));
                float curFx = d.getFocusX(), curFy = d.getFocusY();
                if (zoomScale > 1.02f && touchOverlay != null) {
                    int w = Math.max(1, touchOverlay.getWidth());
                    int h = Math.max(1, touchOverlay.getHeight());
                    panX += (curFx - prevFocusX) / (w * zoomScale);
                    panY += (curFy - prevFocusY) / (h * zoomScale);
                } else {
                    panX = 0f;
                    panY = 0f;
                }
                prevFocusX = curFx;
                prevFocusY = curFy;
                applyMpvRatioAndTransform();
                showHud("Zoom: " + Math.round(zoomScale * 100f) + "%");
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) {
                syncStateToEngineHolder();
            }
        });
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                handleSingleTapSurface();
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (isLocked || !prefs.isGestureDblTap() || !hasActivePlayer()) return true;
                float x = e.getX(), w = Math.max(1, touchOverlay.getWidth());
                int zone = resolveDoubleTapZone(x, w);
                long step = prefs.getSeekSec() * 1000L;
                long now = SystemClock.elapsedRealtime();
                long basePos = seekCoordinator.getAnchorTime(getCurrentPositionMs(), now);
                if (zone < 0) {
                    if (now < dblTapExpireAt && dblTapDir == -1) dblTapAccumMs += step;
                    else { dblTapDir = -1; dblTapAccumMs = step; }
                    dblTapExpireAt = now + 750L;
                    long tgt = Math.max(0, basePos - step);
                    requestSeek(tgt, true, true, true);
                    showSideSeekHud(false, "-" + (dblTapAccumMs / 1000L) + "s");
                } else if (zone > 0) {
                    if (now < dblTapExpireAt && dblTapDir == 1) dblTapAccumMs += step;
                    else { dblTapDir = 1; dblTapAccumMs = step; }
                    dblTapExpireAt = now + 750L;
                    long maxL = getTotalLengthMs();
                    long tgt = maxL > 0 ? Math.min(maxL, basePos + step) : basePos + step;
                    requestSeek(tgt, true, true, true);
                    showSideSeekHud(true, "+" + (dblTapAccumMs / 1000L) + "s");
                } else {
                    dblTapDir = 0;
                    dblTapAccumMs = 0L;
                    dblTapExpireAt = 0L;
                    if (isPlaybackRunning() || !isPausedByUser) {
                        pausePlayback();
                        showHud("Pause");
                    } else {
                        resumePlayback();
                        showHud("Play");
                        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) {
                            scheduleHide();
                        }
                    }
                }
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                if (!isLocked && prefs.isGestureLongPress() && hasActivePlayer()) {
                    isLongPressing = true;
                    float lpSpeed = prefs.getLongPressSpeed();
                    applySpecificSpeedToActiveEngine(lpSpeed);
                    tvFastBadge.setText(String.format(Locale.US, "%.2gx Fast Play", lpSpeed));
                    tvFastBadge.setVisibility(View.VISIBLE);
                }
            }
        });

        touchOverlay.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy, sb, startVolPct, prevTouchX, prevTouchY;
            int mode = 0; // 0=none, 1=bright, 2=vol, 3=swipeSeek, 4=pan
            long startTimePos = 0, lastSwipeTarget = 0;
            boolean wasPinching = false;

            @Override public boolean onTouch(View v, MotionEvent e) {
                sgd.onTouchEvent(e);
                if (e.getPointerCount() > 1 || sgd.isInProgress()) {
                    wasPinching = true;
                    if (isSwipeSeeking) {
                        isSwipeSeeking = false;
                        requestSeek(lastSwipeTarget, true, true, true);
                        if (audioMutedForStartupRamp && !isPausedByUser && !isMuted) {
                            triggerStartupAudioRampIfNeeded();
                        } else if (!isPausedByUser && !isMuted) {
                            applyVolumeImmediate(volumeBoost);
                        }
                    }
                    mode = 0;
                    if (isLongPressing) {
                        isLongPressing = false;
                        applySpeedToActiveEngine();
                        tvFastBadge.setVisibility(View.GONE);
                    }
                    return true;
                }
                gd.onTouchEvent(e);
                int maskedAction = e.getActionMasked();
                if ((maskedAction == MotionEvent.ACTION_UP || maskedAction == MotionEvent.ACTION_CANCEL) && isLongPressing) {
                    isLongPressing = false;
                    applySpeedToActiveEngine();
                    tvFastBadge.setVisibility(View.GONE);
                }
                if (isLocked || !hasActivePlayer()) return true;
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    wasPinching = false;
                    sx = e.getX(); sy = e.getY(); prevTouchX = sx; prevTouchY = sy; mode = 0;
                    int maxLimit = prefs != null ? prefs.getMaxVolumeLimit() : 100;
                    int mv = am != null ? Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) : 15;
                    int sv = am != null ? am.getStreamVolume(AudioManager.STREAM_MUSIC) : 0;
                    startVolPct = Math.min(maxLimit, Math.round((sv / (float) mv) * 100f) + Math.max(0, volumeBoost - 100));
                    float b = getWindow().getAttributes().screenBrightness;
                    if (b < 0f) {
                        try {
                            int sysB = Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, 128);
                            sb = Math.max(0.01f, Math.min(1f, sysB / 255f));
                        } catch (Exception ignored) { sb = 0.5f; }
                    } else sb = b;
                    startTimePos = getCurrentPositionMs();
                    lastSwipeTarget = startTimePos;
                    return true;
                }
                if (wasPinching) {
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) wasPinching = false;
                    return true;
                }
                int w = Math.max(1, v.getWidth()), h = Math.max(1, v.getHeight());
                long spanMs = prefs.getSwipeSeekSpanSec() * 1000L;
                float sens = prefs.getVerticalSensitivity();
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = e.getX() - sx, dy = sy - e.getY();
                    if (mode == 0 && (Math.abs(dx) > 28 || Math.abs(dy) > 22)) {
                        boolean onVerticalEdge = sx < w * 0.14f || sx > w * 0.86f;
                        if (zoomScale > 1.05f && !(onVerticalEdge && Math.abs(dy) > Math.abs(dx))) {
                            mode = 4;
                        } else if (Math.abs(dy) > Math.abs(dx)) {
                            int touchSide = sx < w / 2f ? 0 : 1;
                            if (prefs.isGestureVol() && touchSide == prefs.getVolumeSide()) mode = 2;
                            else if (prefs.isGestureBright() && touchSide == prefs.getBrightSide()) mode = 1;
                        } else if (prefs.isGestureSwipeSeek()) {
                            mode = 3;
                            isSwipeSeeking = true;
                            lastDragSeekDispatchMs = 0L;
                            if (!isMuted && !isPausedByUser) {
                                applyVolumeImmediate(0.0);
                            }
                        }
                    }
                    if (mode == 1) {
                        float nb = Math.max(0.01f, Math.min(1f, sb + (dy / h) * sens));
                        WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.screenBrightness = nb;
                        getWindow().setAttributes(lp);
                        hasAdjustedBrightnessThisSession = true;
                        lastGestureBrightness = nb;
                        showTopHud(false, Math.round(nb * 100));
                    } else if (mode == 2 && am != null) {
                        if (isMuted) {
                            isMuted = false;
                            applyMuteState();
                        }
                        int maxLimit = prefs != null ? prefs.getMaxVolumeLimit() : 100;
                        int mv = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                        int effPct = Math.max(0, Math.min(maxLimit, Math.round(startVolPct + (dy / h) * sens * 140f)));
                        if (effPct <= 100) {
                            int nv = Math.max(0, Math.min(mv, Math.round((effPct / 100f) * mv)));
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, nv, 0);
                            if (volumeBoost != 100) {
                                volumeBoost = 100;
                                applyMuteState();
                            }
                        } else {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, mv, 0);
                            if (volumeBoost != effPct) {
                                volumeBoost = effPct;
                                applyVolumeImmediate(effPct);
                            }
                        }
                        showTopHud(true, effPct);
                    } else if (mode == 3) {
                        long maxL = getTotalLengthMs();
                        long dt = (long) ((dx / w) * spanMs);
                        lastSwipeTarget = maxL > 0 ? Math.max(0, Math.min(maxL, startTimePos + dt)) : Math.max(0, startTimePos + dt);
                        showSeekHud(lastSwipeTarget, lastSwipeTarget - startTimePos);
                        updateSeekUi(lastSwipeTarget, maxL);
                        long now = SystemClock.elapsedRealtime();
                        if (now - lastDragSeekDispatchMs >= DRAG_SEEK_THROTTLE_MS) {
                            lastDragSeekDispatchMs = now;
                            requestSeek(lastSwipeTarget, false, true, false);
                        }
                    } else if (mode == 4) {
                        float stepX = e.getX() - prevTouchX;
                        float stepY = e.getY() - prevTouchY;
                        panX += stepX / (w * Math.max(1.0f, zoomScale));
                        panY += stepY / (h * Math.max(1.0f, zoomScale));
                        applyMpvRatioAndTransform();
                    }
                    prevTouchX = e.getX();
                    prevTouchY = e.getY();
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (mode == 1 && lastGestureBrightness >= 0.01f && prefs != null && prefs.isRememberBrightness()) {
                        prefs.setSavedBrightness(lastGestureBrightness);
                    }
                    if (mode == 3) {
                        isSwipeSeeking = false;
                        requestSeek(lastSwipeTarget, true, true, true);
                        if (audioMutedForStartupRamp && !isPausedByUser && !isMuted) {
                            triggerStartupAudioRampIfNeeded();
                        } else if (!isPausedByUser && !isMuted) {
                            if (prefs != null && prefs.isStartupFadeEnabled()) {
                                rampVolumeTo(0f, volumeBoost, resolveAntiPopRampMs(SEEK_RESUME_FADE_MS));
                            } else {
                                applyVolumeImmediate(volumeBoost);
                            }
                        }
                    } else if (mode == 4) {
                        syncStateToEngineHolder();
                    }
                    if (mode != 0) {
                        handler.removeCallbacks(hideHudRun);
                        handler.postDelayed(hideHudRun, 450);
                        if (controlsOverlay != null && controlsOverlay.getVisibility() == View.VISIBLE) scheduleHide();
                    }
                }
                return true;
            }
        });
    }

    private void showSideSeekHud(boolean right, String text) {
        handler.removeCallbacks(hideHudRun);
        topHudPill.setVisibility(View.GONE);
        seekHudContainer.setVisibility(View.GONE);
        tvGestureHud.setVisibility(View.GONE);
        if (right) {
            tvLeftSeekHud.setVisibility(View.GONE);
            tvRightSeekHud.setText(text);
            tvRightSeekHud.setVisibility(View.VISIBLE);
        } else {
            tvRightSeekHud.setVisibility(View.GONE);
            tvLeftSeekHud.setText(text);
            tvLeftSeekHud.setVisibility(View.VISIBLE);
        }
        handler.postDelayed(hideHudRun, 750);
    }

    private void showTopHud(boolean isVol, int pct) {
        handler.removeCallbacks(hideHudRun);
        int maxPct = isVol ? (prefs != null ? prefs.getMaxVolumeLimit() : 100) : 100;
        int clamped = Math.max(0, Math.min(maxPct, pct));
        updateTopHudPosition();
        topHudPill.setVisibility(View.VISIBLE);
        topHudPill.bringToFront();
        seekHudContainer.setVisibility(View.GONE);
        tvGestureHud.setVisibility(View.GONE);
        tvLeftSeekHud.setVisibility(View.GONE);
        tvRightSeekHud.setVisibility(View.GONE);
        tvTopHudPercent.setText(clamped + "%");
        ivTopHudIcon.setImageResource(isVol ? (clamped == 0 ? R.drawable.ic_mute : R.drawable.ic_volume) : R.drawable.ic_brightness);
        handler.postDelayed(hideHudRun, 700);
    }

    private void showSeekHud(long targetMs, long deltaMs) {
        handler.removeCallbacks(hideHudRun);
        seekHudContainer.setVisibility(View.VISIBLE);
        topHudPill.setVisibility(View.GONE);
        tvGestureHud.setVisibility(View.GONE);
        tvLeftSeekHud.setVisibility(View.GONE);
        tvRightSeekHud.setVisibility(View.GONE);
        tvSeekTarget.setText(fmt(targetMs));
        tvSeekDelta.setText("[" + (deltaMs >= 0 ? "+" : "-") + fmt(Math.abs(deltaMs)) + "]");
        handler.postDelayed(hideHudRun, 800);
    }

    private void handleSingleTapSurface() {
        if (PlayerOverlayHelper.isAnyOverlayOpen(this)) {
            PlayerOverlayHelper.dismissAllOverlays(this, this);
            return;
        }
        if (isLocked) {
            if (btnUnlock.getVisibility() == View.VISIBLE) {
                handler.removeCallbacks(hideUnlockRun);
                btnUnlock.setVisibility(View.GONE);
            } else showUnlockBtnTemporarily();
            return;
        }
        if (!prefs.isGestureTap()) return;
        if (controlsOverlay.getVisibility() == View.VISIBLE) hideControlsOnTap();
        else showControls();
    }

    private void showUnlockBtnTemporarily() {
        handler.removeCallbacks(hideUnlockRun);
        btnUnlock.setVisibility(View.VISIBLE);
        handler.postDelayed(hideUnlockRun, 3000L);
    }

    private void showControls() {
        if (isModalOpen || isLocked || PlayerOverlayHelper.isAnyOverlayOpen(this)) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) return;
        handler.removeCallbacks(hideRun);
        hudControlsShowing = true;
        lastDisplayedPosSec = -1L;
        updateSeekUi(getCurrentPositionMs(), getTotalLengthMs());
        showSystemBars();
        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(0f);
            controlsOverlay.setVisibility(View.VISIBLE);
        }
        updateSubtitleHudClearanceForState(true, true);
        applyHudTransforms();
        updateStartOverPosition(true);
        if (controlsOverlay != null) {
            controlsOverlay.animate().alpha(1f).setDuration(130L).setStartDelay(90L).start();
        }
        if (topHudPill != null && topHudPill.getVisibility() == View.VISIBLE) {
            updateTopHudPosition();
            topHudPill.bringToFront();
        }
        scheduleHide();
    }

    @Override
    public void showHud(String t) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode()) return;
        handler.removeCallbacks(hideHudRun);
        tvGestureHud.setText(t);
        tvGestureHud.setVisibility(View.VISIBLE);
        topHudPill.setVisibility(View.GONE);
        seekHudContainer.setVisibility(View.GONE);
        tvLeftSeekHud.setVisibility(View.GONE);
        tvRightSeekHud.setVisibility(View.GONE);
        handler.postDelayed(hideHudRun, 800);
    }

    private void scheduleHide() {
        handler.removeCallbacks(hideRun);
        handler.postDelayed(hideRun, prefs.getAutoHideMs());
    }

    private String fmt(long ms) {
        if (ms <= 0) return "00:00";
        long s = ms / 1000, hr = s / 3600, m = (s % 3600) / 60, sc = s % 60;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, m, sc) : String.format(Locale.US, "%02d:%02d", m, sc);
    }

    private long queryMpvPositionMs() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    Double pos = mpv.getPropertyDouble("time-pos");
                    if (pos != null && !pos.isNaN() && pos >= 0.0) {
                        lastKnownPosMs = Math.round(pos * 1000.0);
                        return lastKnownPosMs;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return Math.max(0L, lastKnownPosMs);
    }

    private long queryMpvDurationMs() {
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    Double dur = mpv.getPropertyDouble("duration");
                    if (dur != null && !dur.isNaN() && dur > 0.0) {
                        totalLen = Math.round(dur * 1000.0);
                        return totalLen;
                    }
                } catch (Throwable ignored) {}
            }
        }
        return Math.max(0L, totalLen);
    }

    private void saveCurrentPos() {
        if (!hasActivePlayer() || !hasStartedPlayback || PlaylistHolder.currentList == null || PlaylistHolder.currentIndex < 0
                || PlaylistHolder.currentIndex >= PlaylistHolder.currentList.size()) return;
        VideoItem vi = PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
        if (!vi.isVaultItem && vi.path != null) {
            if (isEnded) {
                prefs.savePosition(vi.path, 0L);
                prefs.setCompleted(vi.path, true);
                return;
            }
            if (!pendingResumeApplied && pendingResumeMs > 0L) return;
            long t = getCurrentPositionMs();
            long len = Math.max(getTotalLengthMs(), vi.duration);
            if (t <= 0L) return;
            if (len > 3000 && t >= len - 1500) {
                prefs.savePosition(vi.path, 0L);
                prefs.setCompleted(vi.path, true);
            } else {
                prefs.savePosition(vi.path, t);
            }
        }
    }

    @Nullable
    private String resolvePlayPath(@Nullable VideoItem item) {
        if (item == null) return null;
        if (item.isVaultItem && item.vaultFileName != null && !item.vaultFileName.isEmpty()) {
            return VaultCipherDataSource.buildUri(item.vaultFileName).toString();
        }
        return item.path;
    }

    @Nullable
    private String resolveKeyPath(@Nullable VideoItem item) {
        if (item == null) return null;
        if (item.path != null && !item.path.isEmpty()) return item.path;
        return resolvePlayPath(item);
    }

    private void cleanupVaultPlay() {
        if (activeVaultItem != null) { vaultManager.reLockIfNeeded(activeVaultItem); activeVaultItem = null; }
        NexaPlaybackEngineHolder.get().closeActiveVaultPfd();
    }

    private void setMpvSubVisibility(boolean visible) {
        if (lastAppliedSubVisibility == visible) return;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv == null || !mpv.isInitialized()) return;
            try {
                mpv.setPropertyBoolean("sub-visibility", visible);
                lastAppliedSubVisibility = visible;
            } catch (Throwable ignored) {}
        }
    }

    private void disableEmbeddedSubtitleTrack() {
        activeMpvSubId = -1;
        activeSubIsBitmap = false;
        activeSubIsMpvExternal = false;
        currentMpvSubText = "";
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    mpv.setPropertyString("sid", "no");
                    setMpvSubVisibility(false);
                } catch (Throwable ignored) {}
            }
        }
    }

    // --- PlayerDialogsHelper.Host / PlayerOverlayHelper.Host implementation ---

    @Override public PrefsManager getPrefs() { return prefs; }
    @Override public boolean hasActivePlayer() {
        return mpv != null && NexaPlaybackEngineHolder.get().mpvInitialized;
    }

    @Override public List<PlayerDialogsHelper.TrackEntry> getTrackEntries(boolean isAudio) {
        ArrayList<PlayerDialogsHelper.TrackEntry> entries = new ArrayList<>();
        if (mpv != null) {
            String type = isAudio ? "audio" : "sub";
            List<NexaPlaybackEngineHolder.MpvTrack> tracks = NexaPlaybackEngineHolder.parseTrackList(mpv, type);
            for (NexaPlaybackEngineHolder.MpvTrack t : tracks) {
                if (!isAudio && activeSubIsMpvExternal && activeExternalMpvSubId >= 0 && t.id == activeExternalMpvSubId) {
                    continue;
                }
                boolean sel = isAudio ? t.selected : (!isUsingExternalSubtitle() && t.selected);
                entries.add(new PlayerDialogsHelper.TrackEntry(t.id, -1, -1, t.displayLabel(), sel));
            }
        }
        if (!isAudio && lastPreloadedSubs != null && lastPreloadedSubs.files != null) {
            for (int i = 0; i < lastPreloadedSubs.files.size(); i++) {
                File pf = lastPreloadedSubs.files.get(i);
                boolean sel = isUsingExternalSubtitle() && pf.getName().equals(externalSubtitleName);
                entries.add(new PlayerDialogsHelper.TrackEntry(1000 + i, -2, i, pf.getName(), sel));
            }
        }
        return entries;
    }

    @Override public void selectTrackEntry(boolean isAudio, @Nullable PlayerDialogsHelper.TrackEntry entry) {
        if (!isAudio && entry != null && entry.groupIndex == -2
                && lastPreloadedSubs != null && lastPreloadedSubs.files != null
                && entry.trackIndex >= 0 && entry.trackIndex < lastPreloadedSubs.files.size()) {
            final File target = lastPreloadedSubs.files.get(entry.trackIndex);
            final int seq = playbackSeq;
            if (isLibassStyledSubtitle(target.getName())) {
                lastPickedExternalSubFile = target;
                lastPickedExternalIsLibass = true;
                lastPickedExternalSubCues = null;
                lastPickedExternalSubSpec = "EXT_PRE:" + target.getName();
                activateExternalSubtitleInMpv(target, target.getName());
                if (activeKeyPath != null && prefs != null) {
                    prefs.saveSubTrackSpec(activeKeyPath, "EXT_PRE:" + target.getName());
                }
                return;
            }
            playerBgExec.execute(() -> {
                List<SubtitleCueParser.Cue> parsed = SubtitleCueParser.parse(target, prefs.getSubEncoding());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !hasActivePlayer() || seq != playbackSeq) return;
                    if (!parsed.isEmpty()) {
                        removeActiveExternalMpvSubTrack();
                        activeExternalCues = parsed;
                        lastPickedExternalSubCues = parsed;
                        lastPickedExternalSubFile = target;
                        lastPickedExternalIsLibass = false;
                        lastPickedExternalSubSpec = "EXT_PRE:" + target.getName();
                        externalSubtitleName = target.getName();
                        usingExternalSubtitle = true;
                        activeSubIsBitmap = false;
                        activeSubIsMpvExternal = false;
                        activeMpvSubId = -1;
                        disableEmbeddedSubtitleTrack();
                        if (activeKeyPath != null && prefs != null) {
                            prefs.saveSubTrackSpec(activeKeyPath, "EXT_PRE:" + target.getName());
                        }
                        updateOverlaySubtitleAt(getCurrentPositionMs());
                    } else if (mpv != null) {
                        lastPickedExternalSubFile = target;
                        lastPickedExternalIsLibass = true;
                        lastPickedExternalSubCues = null;
                        lastPickedExternalSubSpec = "EXT_PRE:" + target.getName();
                        activateExternalSubtitleInMpv(target, target.getName());
                        if (activeKeyPath != null && prefs != null) {
                            prefs.saveSubTrackSpec(activeKeyPath, "EXT_PRE:" + target.getName());
                        }
                    }
                });
            });
            return;
        }
        if (!isAudio) {
            usingExternalSubtitle = false;
            activeSubIsMpvExternal = false;
            activeExternalCues = null;
            if (subtitleOverlay != null) subtitleOverlay.setSubtitleText("");
        }
        String savedSpec = "DISABLE";
        if (mpv != null) {
            int id = entry == null ? -1 : entry.id;
            if (isAudio) {
                activeExternalAudioPath = null;
                synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                    if (mpv != null && mpv.isInitialized()) {
                        try {
                            if (id < 0) mpv.setPropertyString("aid", "no");
                            else mpv.setPropertyInt("aid", id);
                        } catch (Throwable ignored) {}
                    }
                }
                syncStateToEngineHolder();
            } else {
                if (id < 0) {
                    removeActiveExternalMpvSubTrack();
                    disableEmbeddedSubtitleTrack();
                } else {
                    if (id != activeExternalMpvSubId) {
                        removeActiveExternalMpvSubTrack();
                    }
                    List<NexaPlaybackEngineHolder.MpvTrack> subs = NexaPlaybackEngineHolder.parseTrackList(mpv, "sub");
                    NexaPlaybackEngineHolder.MpvTrack match = null;
                    for (NexaPlaybackEngineHolder.MpvTrack t : subs) {
                        if (t.id == id) { match = t; break; }
                    }
                    if (match != null) {
                        activateMpvEmbeddedSubTrack(match);
                    } else {
                        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                            if (mpv != null && mpv.isInitialized()) {
                                try {
                                    mpv.setPropertyInt("sid", id);
                                    setMpvSubVisibility(false);
                                } catch (Throwable ignored) {}
                            }
                        }
                    }
                }
            }
            savedSpec = id < 0 ? "DISABLE" : ("MPV|" + id + "|" + (entry.label != null ? entry.label.trim() : ""));
        }
        if (activeKeyPath != null && prefs != null) {
            if (isAudio) prefs.saveAudioTrackSpec(activeKeyPath, savedSpec);
            else prefs.saveSubTrackSpec(activeKeyPath, savedSpec);
        }
    }

    @Nullable
    private File savePersistentExternalAudio(@NonNull File srcFile, @NonNull String displayName) {
        VideoItem cur = getCurrentItem();
        if ((cur != null && cur.isVaultItem) || activeKeyPath == null || prefs == null) return null;
        try {
            File dir = new File(getFilesDir(), "saved_aud");
            if (!dir.exists()) dir.mkdirs();
            String safeName = displayName.replaceAll("[^A-Za-z0-9._-]", "_");
            String keyDigest = stableSubKeyDigest(activeKeyPath);
            File dst = new File(dir, "aud_" + keyDigest + "_" + safeName);
            try (java.io.InputStream in = new java.io.FileInputStream(srcFile);
                 java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            prefs.saveAudioTrackSpec(activeKeyPath, "EXT_FILE:" + dst.getAbsolutePath());
            return dst;
        } catch (Exception ignored) {
            return null;
        }
    }

    @Nullable
    private String savePersistentExternalSubtitle(@NonNull File srcFile, @NonNull String displayName) {
        if (activeKeyPath == null || prefs == null) return null;
        try {
            File dir = new File(getFilesDir(), "saved_subs");
            if (!dir.exists()) dir.mkdirs();
            String safeName = displayName.replaceAll("[^A-Za-z0-9._-]", "_");
            String keyDigest = stableSubKeyDigest(activeKeyPath);
            File dst = new File(dir, "sub_" + keyDigest + "_" + safeName);
            try (java.io.InputStream in = new java.io.FileInputStream(srcFile);
                 java.io.OutputStream out = new java.io.FileOutputStream(dst)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            String spec = "EXT_FILE:" + dst.getAbsolutePath();
            prefs.saveSubTrackSpec(activeKeyPath, spec);
            return spec;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String stableSubKeyDigest(@NonNull String key) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format(Locale.US, "%02x", bytes[i] & 0xFF));
            }
            return sb.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(key.hashCode());
        }
    }

    @Override public long getCurrentPositionMs() {
        return seekCoordinator.getAnchorTime(queryMpvPositionMs(), SystemClock.elapsedRealtime());
    }

    @Override public long getTotalLengthMs() {
        return Math.max(totalLen, queryMpvDurationMs());
    }

    @Override public VideoItem getCurrentItem() {
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentIndex < 0
                || PlaylistHolder.currentIndex >= PlaylistHolder.currentList.size()) return null;
        return PlaylistHolder.currentList.get(PlaylistHolder.currentIndex);
    }

    @Override public void seekImmediate(long posMs) {
        requestSeek(posMs, true, true, true);
        showHud("Jumped to " + fmt(posMs));
    }

    @Override public void applyEqualizerConfig(int presetIdx, float preAmp, float[] bandAmps) {
        eqPresetIndex = presetIdx;
        NexaPlaybackEngineHolder.get().applyAudioFilter(prefs);
    }

    @Override public void onSubtitleStyleChanged() {
        if (subtitleOverlay != null) subtitleOverlay.applyAppearance();
        syncMpvNativeSubtitleStyle();
        showHud("Subtitle Style Applied");
    }

    @Override public void onSubtitlePreviewChanged() {
        if (subtitleOverlay != null) subtitleOverlay.applyAppearance();
        syncMpvNativeSubtitleStyle();
    }

    @Override public void onVideoFilterChanged() {
        applyMpvVideoFilters();
        showHud("Picture Filters Updated");
    }

    @Override public void onVideoRotationChanged(int degrees) {
        videoRotationDeg = degrees % 360;
        applyMpvRatioAndTransform();
        updatePipParams();
    }

    @Override public void scheduleSleepTimer(long delayMs, boolean atEndOfVideo, boolean atEndOfQueue) {
        NexaPlaybackEngineHolder.get().scheduleSleepTimer(this, delayMs, atEndOfVideo, atEndOfQueue);
    }

    @Override public void cancelSleepTimer() {
        NexaPlaybackEngineHolder.get().cancelSleepTimer();
    }

    @Override public long getSleepTimerRemainingMs() {
        return NexaPlaybackEngineHolder.get().getSleepTimerRemainingMs();
    }
    @Override public boolean isSleepAtEnd() { return NexaPlaybackEngineHolder.get().isSleepAtEnd(); }
    @Override public boolean isSleepAtQueueEnd() { return NexaPlaybackEngineHolder.get().isSleepAtQueueEnd(); }
    @Override public int getVideoRotationDeg() { return videoRotationDeg; }

    @Override public String buildDiagnosticsText() {
        StringBuilder live = new StringBuilder();
        if (mpv != null) {
            String hwCur = null;
            String vCodec = null;
            String aCodec = null;
            Double fps = null;
            Integer drops = null;
            Integer decDrops = null;
            Double cacheDur = null;
            synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
                if (mpv != null && mpv.isInitialized()) {
                    try {
                        hwCur = mpv.getPropertyString("hwdec-current");
                        vCodec = mpv.getPropertyString("video-codec");
                        aCodec = mpv.getPropertyString("audio-codec-name");
                        fps = mpv.getPropertyDouble("estimated-vf-fps");
                        drops = mpv.getPropertyInt("frame-drop-count");
                        decDrops = mpv.getPropertyInt("decoder-frame-drop-count");
                        cacheDur = mpv.getPropertyDouble("demuxer-cache-duration");
                    } catch (Throwable ignored) {}
                }
            }
            if (hwCur != null && !hwCur.isEmpty()) {
                boolean isSwLive = "no".equalsIgnoreCase(hwCur.trim()) || "none".equalsIgnoreCase(hwCur.trim());
                live.append("HWDec Current: ").append(isSwLive ? "no (FFmpeg SW)" : hwCur).append('\n');
            }
            if (vCodec != null && !vCodec.isEmpty()) live.append("Live Video: ").append(vCodec).append('\n');
            if (aCodec != null && !aCodec.isEmpty()) live.append("Live Audio: ").append(aCodec).append('\n');
            if (fps != null && !fps.isNaN() && fps > 0) {
                live.append(String.format(Locale.US, "Output FPS: %.2f\n", fps));
            }
            if (drops != null || decDrops != null) {
                live.append("Dropped Frames: ").append(drops != null ? drops : 0)
                        .append(" (decoder: ").append(decDrops != null ? decDrops : 0).append(")\n");
            }
            if (cacheDur != null && !cacheDur.isNaN() && cacheDur >= 0) {
                live.append(String.format(Locale.US, "Cache Ahead: %.1f s\n", cacheDur));
            }
        }
        return MediaProbeHelper.buildDiagnosticsText(
                getCurrentItem(), currentProbe, live.length() > 0 ? live.toString().trim() : null,
                activeDecoder, decoderMode, prefs.getAudioOutputMode(), currentSpeed,
                prefs != null && prefs.isHdrToneMappingEnabled());
    }

    @Override public String formatTime(long ms) { return fmt(ms); }
    @Override public long getAudioDelayMs() { return audioDelayMs; }
    @Override public void setAudioDelayMs(long ms) {
        audioDelayMs = ms;
        applyMpvAudioDelay();
        syncStateToEngineHolder();
    }
    @Override public long getSubDelayMs() { return subDelayMs; }
    @Override public void setSubDelayMs(long ms) {
        subDelayMs = ms;
        applyMpvSubDelayAndSpeed();
        updateOverlaySubtitleAt(getCurrentPositionMs());
        syncStateToEngineHolder();
    }
    @Override public int getRatioMode() { return ratioMode; }
    @Override public float getZoomScale() { return zoomScale; }
    @Override public void applyRatioAndZoom(int newRatioMode, float newZoomScale) {
        ratioMode = Math.max(0, Math.min(ASPECT_NAMES.length - 1, newRatioMode));
        zoomScale = Math.max(0.5f, Math.min(4.0f, newZoomScale));
        if (zoomScale <= 1.02f) {
            panX = 0f;
            panY = 0f;
        }
        applyMpvRatioAndTransform();
        syncStateToEngineHolder();
    }
    @Override public String[] getAspectNames() { return ASPECT_NAMES; }
    @Override public void openExternalSubtitlePicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        suppressBgDetachForPicker = true;
        NexaApp.suppressNextBackgroundLock();
        try {
            startActivityForResult(i, 202);
        } catch (Exception e) {
            suppressBgDetachForPicker = false;
            NexaApp.clearBackgroundLockSuppression();
            showHud("Unable to open file picker");
        }
    }

    @Override public void onOverlayDrawerOpened() {
        handler.removeCallbacks(hideRun);
        hudControlsShowing = false;
        if (controlsOverlay != null) {
            controlsOverlay.animate().cancel();
            controlsOverlay.setAlpha(1f);
            controlsOverlay.setVisibility(View.GONE);
        }
        hideStartOverPill(false);
        updateSubtitleHudClearanceForState(false, false);
        hideSystemUI();
    }
    @Override public void onOverlayDrawerClosed() { hideControlsImmediately(); }
    @Override public void onSpeedClicked() { PlayerOverlayHelper.showSpeedSheet(this, this); }
    @Override public void onPlaybackSpeedSelected(float speed) {
        currentSpeed = Math.max(0.25f, Math.min(4.0f, speed));
        applySpeedToActiveEngine();
        prefs.setDefaultSpeed(currentSpeed);
        syncStateToEngineHolder();
    }
    @Override public void onBgPlayClicked() {
        isBgPlay = !isBgPlay;
        if (isBgPlay) ensureBgNotificationPermissionIfNeeded();
        updateBgPlayTint();
        showHud(isBgPlay ? "Background Play: ON" : "Background Play: OFF");
        scheduleHide();
    }
    @Override public void onMuteClicked() {
        isMuted = !isMuted;
        applyMuteState();
        showHud(isMuted ? "Muted" : "Unmuted");
        scheduleHide();
    }
    @Override public void onRotateClicked() { toggleOrientation(); scheduleHide(); }
    @Override public void onScreenshotClicked() { scheduleHide(); takeScreenshot(); }
    @Override public void onNightModeClicked() {
        isNightMode = !isNightMode;
        applyNightModeOverlay();
        syncStateToEngineHolder();
        showHud(isNightMode ? "Night Mode: ON" : "Night Mode: OFF");
        scheduleHide();
    }
    @Override public void setNightModeActive(boolean enabled) {
        isNightMode = enabled;
        applyNightModeOverlay();
        syncStateToEngineHolder();
    }
    @Override public int getNightModeIntensity() {
        return prefs != null ? prefs.getNightModeIntensity() : 40;
    }
    @Override public void setNightModeIntensity(int pct) {
        if (prefs != null) prefs.setNightModeIntensity(pct);
        applyNightModeOverlay();
    }
    @Override public void onMirrorClicked() {
        isMirrored = !isMirrored;
        applyMpvRatioAndTransform();
        syncStateToEngineHolder();
        showHud(isMirrored ? "Mirror Flip: ON" : "Mirror Flip: OFF");
        scheduleHide();
    }
    @Override public void onQueueClicked() { PlayerOverlayHelper.showPlayingQueueSheet(this, this); }
    @Override public int getRepeatMode() { return repeatMode; }
    @Override public void onToggleRepeatMode() {
        repeatMode = (repeatMode + 1) % 3;
        syncStateToEngineHolder();
        showHud("Loop: " + new String[]{"Off", "One", "All"}[repeatMode]);
    }
    @Override public void onShuffleQueueClicked() {
        if (PlaylistHolder.currentList != null && PlaylistHolder.currentList.size() > 1) {
            int curIdx = Math.max(0, Math.min(PlaylistHolder.currentIndex, PlaylistHolder.currentList.size() - 1));
            VideoItem cur = PlaylistHolder.currentList.get(curIdx);
            Collections.shuffle(PlaylistHolder.currentList);
            int nextIdx = cur != null ? PlaylistHolder.currentList.indexOf(cur) : 0;
            PlaylistHolder.currentIndex = Math.max(0, nextIdx);
            showHud("Queue Shuffled");
        }
    }
    @Override public void onQueueItemSelected(int index) {
        if (PlaylistHolder.currentList == null || index < 0 || index >= PlaylistHolder.currentList.size()) return;
        saveCurrentPos();
        PlaylistHolder.currentIndex = index;
        playCurrentIndex();
    }
    @Override public void onQueueMoved(int from, int to) {
        if (NexaPlaybackEngineHolder.get().bgServiceActive) {
            NexaPlaybackService.updateIfRunning(this);
        }
    }
    @Override public void onQueueItemRemoved(int index, boolean wasActive) {
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) {
            detachedToBgService = false;
            NexaPlaybackEngineHolder.get().stopAndReleaseAll(this);
            finish();
            return;
        }
        if (wasActive) {
            playCurrentIndex();
        } else if (NexaPlaybackEngineHolder.get().bgServiceActive) {
            NexaPlaybackService.updateIfRunning(this);
        }
    }
    @Override public void onClearQueueClicked() {
        saveCurrentPos();
        detachedToBgService = false;
        if (PlaylistHolder.currentList != null) PlaylistHolder.currentList.clear();
        PlaylistHolder.currentIndex = 0;
        NexaPlaybackEngineHolder.get().stopAndReleaseAll(this);
        finish();
    }
    @Override public void onSaveQueueAsPlaylistClicked() {
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) {
            showHud("Queue is empty");
            return;
        }
        ArrayList<VideoItem> saveable = new ArrayList<>();
        for (VideoItem it : PlaylistHolder.currentList) {
            if (it != null && !it.isVaultItem && it.path != null) saveable.add(it);
        }
        if (saveable.isEmpty()) {
            showHud("No public videos to save");
            return;
        }
        promptNewPlaylistForCurrent(saveable);
    }
    @Override public void onOpenAbRepeat() { PlayerSleepBookmarkHelper.showAbRepeatSheet(this, this); }
    @Override public void onOpenBookmarks() { PlayerSleepBookmarkHelper.showBookmarksSheet(this, this); }
    @Override public void onOpenSubtitleAppearance() { PlayerDialogsHelper.showSubtitleAppearanceSheet(this, this); }
    @Override public void onShareClicked() {
        VideoItem item = getCurrentItem();
        if (item == null || item.path == null || item.isVaultItem) {
            showHud("Cannot share this item");
            return;
        }
        try {
            Uri uri = item.path.startsWith("content://")
                    ? Uri.parse(item.path)
                    : FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", new File(item.path));
            Intent sh = new Intent(Intent.ACTION_SEND);
            sh.setType("video/*");
            sh.putExtra(Intent.EXTRA_STREAM, uri);
            sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            suppressBgDetachForPicker = true;
            NexaApp.suppressNextBackgroundLock();
            startActivity(Intent.createChooser(sh, "Share Video"));
        } catch (Exception e) {
            suppressBgDetachForPicker = false;
            NexaApp.clearBackgroundLockSuppression();
            showHud("Unable to share video");
        }
    }
    @Override public void onAddToPlaylistClicked() {
        VideoItem item = getCurrentItem();
        if (item == null || item.path == null || item.isVaultItem) {
            showHud("Private Vault videos cannot be added to playlists");
            return;
        }
        final int token = beginModal();
        ArrayList<VideoItem> single = new ArrayList<>();
        single.add(item);
        ArrayList<String> existing = prefs.getPlaylistNames();
        if (!existing.isEmpty()) {
            String[] opts = new String[existing.size() + 1];
            for (int i = 0; i < existing.size(); i++) opts[i] = existing.get(i);
            opts[existing.size()] = "+ Create new playlist";
            AlertDialog dlg = UiHelper.showDialog(UiHelper.dialogBuilder(this)
                    .setTitle("Add to Playlist")
                    .setItems(opts, (d, w) -> {
                        if (w < existing.size()) {
                            prefs.addToPlaylist(existing.get(w), single);
                            showHud("Added to " + existing.get(w));
                        } else promptNewPlaylistForCurrent(single);
                    }));
            registerActiveDialog(dlg);
            dlg.setOnDismissListener(d -> endModal(token));
        } else {
            endModal(token);
            promptNewPlaylistForCurrent(single);
        }
    }
    private void promptNewPlaylistForCurrent(ArrayList<VideoItem> single) {
        final int token = beginModal();
        android.widget.EditText et = UiHelper.styledInput(this, "Playlist name", null);
        AlertDialog dlg = UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("New Playlist")
                .setView(UiHelper.wrapDialogInput(this, et))
                .setPositiveButton("Add", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (!n.isEmpty()) {
                        prefs.addToPlaylist(n, single);
                        showHud("Added to " + n);
                    }
                })
                .setNegativeButton("Cancel", null));
        registerActiveDialog(dlg);
        dlg.setOnDismissListener(d -> endModal(token));
    }
    @Override public void onToggleFavouriteClicked() {
        VideoItem item = getCurrentItem();
        if (item == null || item.path == null || item.isVaultItem) {
            showHud("Favourites are disabled for Private Vault");
            return;
        }
        prefs.toggleFavorite(item.path);
        boolean fav = prefs.isFavorite(item.path);
        showHud(fav ? "Added to Favourites" : "Removed from Favourites");
    }
    @Override public void onRefreshQuickTools() {
        updateBgPlayTint();
        syncMuteUiOnly();
    }
    @Override public boolean isBgPlayActive() { return isBgPlay; }
    @Override public boolean isMutedActive() { return isMuted; }
    @Override public boolean isNightModeActive() { return isNightMode; }
    @Override public boolean isMirroredActive() { return isMirrored; }
    @Override public int getActiveDecoderMode() { return activeDecoder; }
    @Override public void onDecoderSelected(int mode, boolean fileOnly) { applyDecoderMode(mode, fileOnly); }
    @Override public boolean isVideoDisplayEnabled() { return videoDisplayEnabled; }
    @Override public void setVideoDisplayEnabled(boolean enabled) {
        videoDisplayEnabled = enabled;
        setMpvVo(enabled);
        showHud(enabled ? "Video Display: ON" : "Video Display: OFF (Audio Only)");
    }
    @Override public boolean areShortcutsEnabled() { return shortcutsEnabled; }
    @Override public void setShortcutsEnabled(boolean enabled) {
        shortcutsEnabled = enabled;
        if (floatingActionsRow != null) floatingActionsRow.setVisibility(enabled ? View.VISIBLE : View.GONE);
        updateSubtitleHudClearance(false);
        showHud(enabled ? "Shortcuts: ON" : "Shortcuts: OFF");
    }
    @Override public float getCurrentSpeed() { return currentSpeed; }
    @Override public int getVolumeBoost() { return volumeBoost; }
    @Override public void setVolumeBoost(int boost) {
        int limit = prefs != null ? prefs.getMaxVolumeLimit() : 100;
        volumeBoost = Math.max(100, Math.min(limit, boost));
        isMuted = false;
        applyMuteState();
    }
    @Override public void onToggleSwAudioDecoder(boolean enabled) {
        prefs.setSwAudioDecoder(enabled);
        lastAppliedSwAudioDecoder = enabled;
        synchronized (NexaPlaybackEngineHolder.get().mpvLock) {
            if (mpv != null && mpv.isInitialized()) {
                try {
                    mpv.setPropertyString("ad-lavc-threads", enabled ? "0" : "1");
                    mpv.setPropertyString("audio-spdif", enabled ? "" : "ac3,eac3,dts,dts-hd,truehd");
                    Integer curAid = mpv.getPropertyInt("aid");
                    if (curAid != null && curAid >= 0) {
                        mpv.setPropertyString("aid", "no");
                        mpv.setPropertyInt("aid", curAid);
                    }
                } catch (Throwable ignored) {}
            }
        }
        showHud(enabled ? "SW Audio Decoder: ON" : "SW Audio Decoder: OFF");
    }
    @Override public void onToggleStereoMono() {
        boolean next = !prefs.isStereoMono();
        prefs.raw().edit().putBoolean("mono_audio", next).apply();
        NexaPlaybackEngineHolder.get().applyAudioFilter(prefs);
        showHud(next ? "Stereo Mode: Mono" : "Stereo Mode: Stereo");
    }
    @Override public void openExternalAudioPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/*");
        suppressBgDetachForPicker = true;
        NexaApp.suppressNextBackgroundLock();
        try {
            startActivityForResult(i, 203);
        } catch (Exception e) {
            suppressBgDetachForPicker = false;
            NexaApp.clearBackgroundLockSuppression();
            showHud("Unable to open file picker");
        }
    }
    @Override public @Nullable String getExternalSubtitleName() { return externalSubtitleName; }
    @Override public boolean isUsingExternalSubtitle() { return usingExternalSubtitle || activeSubIsMpvExternal; }
    @Override public void selectExternalSubtitle() {
        if (lastPickedExternalIsLibass && lastPickedExternalSubFile != null && lastPickedExternalSubFile.exists()) {
            String name = externalSubtitleName != null ? externalSubtitleName : lastPickedExternalSubFile.getName();
            activateExternalSubtitleInMpv(lastPickedExternalSubFile, name);
            if (activeKeyPath != null && prefs != null) {
                String spec = lastPickedExternalSubSpec != null ? lastPickedExternalSubSpec : ("EXT_FILE:" + lastPickedExternalSubFile.getAbsolutePath());
                prefs.saveSubTrackSpec(activeKeyPath, spec);
            }
            return;
        }
        removeActiveExternalMpvSubTrack();
        if (lastPickedExternalSubCues != null && !lastPickedExternalSubCues.isEmpty()) {
            activeExternalCues = lastPickedExternalSubCues;
        }
        usingExternalSubtitle = true;
        activeSubIsBitmap = false;
        activeSubIsMpvExternal = false;
        activeMpvSubId = -1;
        disableEmbeddedSubtitleTrack();
        if (activeKeyPath != null && prefs != null && externalSubtitleName != null) {
            String spec = lastPickedExternalSubSpec != null ? lastPickedExternalSubSpec : ("EXT_PRE:" + externalSubtitleName);
            prefs.saveSubTrackSpec(activeKeyPath, spec);
        }
        updateOverlaySubtitleAt(getCurrentPositionMs());
    }
    @Override public int getSubSpeedPercent() { return subSpeedPercent; }
    @Override public void setSubSpeedPercent(int pct) {
        subSpeedPercent = Math.max(50, Math.min(200, pct));
        applyMpvSubDelayAndSpeed();
        updateOverlaySubtitleAt(getCurrentPositionMs());
        syncStateToEngineHolder();
    }
    @Override public void resetSubtitlePosition() {
        if (subtitleOverlay != null) subtitleOverlay.resetPosition();
        syncMpvNativeSubtitleStyle();
    }

    @Override public void updateAbBadgeUi() {
        if (tvAbBadge == null) return;
        if (abStartMs >= 0L && abEndMs > abStartMs + 500L) {
            tvAbBadge.setText("A-B Loop: " + fmt(abStartMs) + " \u2013 " + fmt(abEndMs) + "  \u2715");
            tvAbBadge.setVisibility(View.VISIBLE);
        } else if (abStartMs >= 0L) {
            tvAbBadge.setText("A-B Point A: " + fmt(abStartMs) + "  \u2715");
            tvAbBadge.setVisibility(View.VISIBLE);
        } else {
            tvAbBadge.setVisibility(View.GONE);
        }
        syncStateToEngineHolder();
    }

    @Override public Handler getMainHandler() { return handler; }
    @Override public boolean isFinishingOrDestroyed() { return isFinishing() || isDestroyed(); }
    @Override public void seekImmediateSilent(long posMs) { requestSeek(posMs, true, true, true); }
    @Override public long getAbStartMs() { return abStartMs; }
    @Override public long getAbEndMs() { return abEndMs; }
    @Override public void setAbRange(long startMs, long endMs) {
        abStartMs = startMs;
        abEndMs = endMs;
        syncStateToEngineHolder();
    }

    @Override
    public void applyHudTransforms() {
        if (prefs == null) return;
        applySingleControlTransform(topTitleRow, "top_title", 0.5f, 0.5f, true);
        applySingleControlTransform(topLeftActionsGroup, "top_left", 0f, 0.5f, true);
        applySingleControlTransform(topRightActionsGroup, "top_right", 1f, 0.5f, true);
        applySingleControlTransform(floatingActionsRow, "float_6", 1f, 0.5f, true);
        applySingleControlTransform(seekBarRow, "seek_bar", 0.5f, 0.5f, true);
        applySingleControlTransform(tvCurrentTime, "time_current", 0f, 0.5f, true);
        applySingleControlTransform(tvRemainingTime, "time_total", 1f, 0.5f, true);
        applySingleControlTransform(btnLockScreen, "lock_btn", 0f, 0.5f, true);
        applySingleControlTransform(btnFullscreen, "aspect_btn", 1f, 0.5f, true);
        applySingleControlTransform(btnStartOver, "resume_pill", 0f, 1f, false);
        if (btnStartOver != null && btnStartOver.getVisibility() == View.VISIBLE) {
            updateStartOverPosition(false);
        }
    }

    private void applySingleControlTransform(
            @Nullable View v, String id, float pivotFracX, float pivotFracY, boolean applyYTranslation) {
        if (v == null || prefs == null) return;
        float sc = prefs.getControlScale(id);
        float offX = UiHelper.dp(this, prefs.getControlOffsetX(id));
        v.setScaleX(sc);
        v.setScaleY(sc);
        v.setTranslationX(offX);
        if (applyYTranslation) {
            v.setTranslationY(UiHelper.dp(this, prefs.getControlOffsetY(id)));
        }
        v.setTag(R.id.controlsOverlay, new float[]{pivotFracX, pivotFracY});
        if (!Boolean.TRUE.equals(v.getTag(R.id.topArea))) {
            v.setTag(R.id.topArea, Boolean.TRUE);
            v.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
                Object p = view.getTag(R.id.controlsOverlay);
                if (p instanceof float[] && view.getWidth() > 0 && view.getHeight() > 0) {
                    float[] fracs = (float[]) p;
                    view.setPivotX(view.getWidth() * fracs[0]);
                    view.setPivotY(view.getHeight() * fracs[1]);
                }
            });
        }
        if (v.getWidth() > 0 && v.getHeight() > 0) {
            v.setPivotX(v.getWidth() * pivotFracX);
            v.setPivotY(v.getHeight() * pivotFracY);
        }
    }

    @Override
    public void setHudPreviewMode(boolean active, @Nullable String focusControlId) {
        hudPreviewActive = active;
        if (active) {
            handler.removeCallbacks(hideRun);
            handler.removeCallbacks(hideStartOverRun);
            hudControlsShowing = true;
            if (controlsOverlay != null) {
                controlsOverlay.animate().cancel();
                controlsOverlay.setAlpha(1f);
                controlsOverlay.setVisibility(View.VISIBLE);
            }
            if (btnStartOver != null) {
                if ("resume_pill".equals(focusControlId) || startOverAvailable) {
                    if (btnStartOver.getVisibility() != View.VISIBLE && "resume_pill".equals(focusControlId)) {
                        startOverPreviewTempShown = true;
                        if (tvResumeFromTime != null && pendingResumeMs <= 0L) {
                            tvResumeFromTime.setText("from 01:23");
                            tvResumeFromTime.setVisibility(View.VISIBLE);
                        }
                    }
                    cancelStartOverAlphaAnim();
                    btnStartOver.setAlpha(1f);
                    btnStartOver.setVisibility(View.VISIBLE);
                } else if (startOverPreviewTempShown) {
                    startOverPreviewTempShown = false;
                    hideStartOverPill(false);
                }
            }
            applyHudTransforms();
            updateSubtitleHudClearanceForState(true, false);
        } else {
            if (startOverPreviewTempShown) {
                startOverPreviewTempShown = false;
                if (tvResumeFromTime != null && pendingResumeMs <= 0L) {
                    tvResumeFromTime.setVisibility(View.GONE);
                }
                if (!startOverAvailable) {
                    hideStartOverPill(false);
                }
            }
            applyHudTransforms();
        }
    }

    @Override
    public void resetHudControlTransform(String id) {
        if (prefs != null) prefs.resetControlTransform(id);
        applyHudTransforms();
    }

    @Override
    public void resetAllHudTransforms() {
        if (prefs != null) prefs.resetAllControlTransforms();
        applyHudTransforms();
    }

    private void handleBackNavigation() {
        if (PlayerOverlayHelper.isAnyOverlayOpen(this)) {
            PlayerOverlayHelper.dismissAllOverlays(this, this);
            return;
        }
        if (isBgPlay && hasActivePlayer() && !isEnded) {
            detachToBackgroundService();
            finish();
            return;
        }
        detachedToBgService = false;
        finish();
    }

    // --- LIFECYCLE & PIP / BACKGROUND CLEANUP ---

    private void detachToBackgroundService() {
        saveCurrentPos();
        syncStateToEngineHolder();
        detachedToBgService = true;
        detachMpvObservers();
        detachMpvSurface();
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        if (h.attachedCallbacks == holderCallbacks) {
            h.attachedCallbacks = null;
        }
        h.setHeadlessMode(getApplicationContext(), true);
        NexaPlaybackService.startOrUpdate(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (needsAppLockAuth() || needsVaultReauth()) {
            if (isPlaybackRunning()) pausePlayback(true);
            enforceSecurityGateIfNeeded(true, false);
            return;
        }
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        h.activityInForeground = true;
        h.attachedCallbacks = holderCallbacks;
        h.setHeadlessMode(getApplicationContext(), false);
        if (!mpvObserverAttached) {
            synchronized (h.mpvLock) {
                if (mpv != null && mpv.isInitialized() && !mpvObserverAttached) {
                    try {
                        mpv.addObserver(mpvEventObserver);
                        mpv.addLogObserver(mpvLogObserver);
                        mpvObserverAttached = true;
                    } catch (Throwable ignored) {}
                }
            }
        }
        Surface validSurface = getValidMpvSurface();
        if (!securityGateBlocking && mpv != null && mpv.isInitialized() && surfaceCreated && validSurface != null && !h.surfaceAttached) {
            attachMpvSurface(validSurface, mpvSurfaceView.getWidth(), mpvSurfaceView.getHeight());
        }
        if (pendingPlayStartRun != null && (
                (surfaceCreated && h.surfaceAttached && !"null".equals(h.lastAppliedVo))
                        || isCurrentMediaAudioOnly() || !videoDisplayEnabled || mpvSurfaceView == null)) {
            pendingPlayStartRun.run();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        suppressBgDetachForPicker = false;
        if (needsAppLockAuth() || needsVaultReauth()) {
            enforceSecurityGateIfNeeded(true, false);
            return;
        }
        wasInPipMode = false;
        pendingPipExitCheck = false;
        pipSessionActive = false;
        leftToBackground = false;
        applyRememberedBrightness();
        applyPlayerThemeColors();
        applyHudTransforms();
        updateStartOverPosition(false);
        updateSubtitleHudClearance(false);
        if (subtitleOverlay != null) {
            int sw = videoStageContainer != null ? videoStageContainer.getWidth() : 0;
            int sh = videoStageContainer != null ? videoStageContainer.getHeight() : 0;
            subtitleOverlay.setDisplayScaleContext(false, sw, sh);
        }
        if (isMuted) applyMuteState();
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        boolean waitingForVideoSurface = hasStartedPlayback && !isCurrentMediaAudioOnly()
                && videoDisplayEnabled && (!h.surfaceAttached || "null".equals(h.lastAppliedVo));
        if (resumeAfterBackground && hasStartedPlayback) {
            resumeAfterBackground = false;
            internalPauseForTransition = false;
            if (waitingForVideoSurface) {
                isPausedByUser = false;
                pendingResumeOnSurfaceAttach = true;
                expectingUnpause = true;
                expectingUnpauseUntilMs = SystemClock.elapsedRealtime() + 2000L;
            } else {
                resumePlayback();
            }
        } else if (hasStartedPlayback && !isPausedByUser && !isEnded && !isPlaybackRunning()) {
            internalPauseForTransition = false;
            if (waitingForVideoSurface) {
                pendingResumeOnSurfaceAttach = true;
                expectingUnpause = true;
                expectingUnpauseUntilMs = SystemClock.elapsedRealtime() + 2000L;
            } else {
                resumePlayback();
            }
        } else {
            syncAudioFocusPolicy(isPlaybackRunning() || (!isPausedByUser && !isEnded && hasStartedPlayback));
        }
        if (showControlsAfterPipExpand) {
            showControlsAfterPipExpand = false;
            if (!isLocked) showControls();
        }
    }

    private void applyRememberedBrightness() {
        if (prefs == null) return;
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        if (prefs.isRememberBrightness()) {
            float saved = prefs.getSavedBrightness();
            if (saved >= 0.01f && saved <= 1.0f) {
                if (Math.abs(lp.screenBrightness - saved) > 0.001f) {
                    lp.screenBrightness = saved;
                    getWindow().setAttributes(lp);
                }
            }
        } else if (!hasAdjustedBrightnessThisSession && lp.screenBrightness >= 0f) {
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getWindow().setAttributes(lp);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        pendingPausedFrameRefresh = false;
        pendingResumeOnSurfaceAttach = false;
        handler.removeCallbacks(surfaceResumeRun);
        if (hasAdjustedBrightnessThisSession && lastGestureBrightness >= 0.01f
                && prefs != null && prefs.isRememberBrightness()) {
            prefs.setSavedBrightness(lastGestureBrightness);
        }
        saveCurrentPos();
        boolean pip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
        if (!isBgPlay && !pip && !pipSessionActive && !isChangingConfigurations()) {
            boolean wasPlaying = isPlaybackRunning() || !isPausedByUser;
            if (!leftToBackground) resumeAfterBackground = wasPlaying;
            if (isPlaybackRunning() || pauseFadePending) pausePlayback(true);
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        NexaPlaybackEngineHolder h = NexaPlaybackEngineHolder.get();
        if (h.attachedCallbacks != holderCallbacks) {
            return;
        }
        h.activityInForeground = false;
        if (hasActivePlayer() && !isChangingConfigurations()) {
            saveCurrentPos();
        }
        boolean pip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInPictureInPictureMode();
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean screenOn = pm == null || pm.isInteractive();
        if ((pendingPipExitCheck || wasInPipMode || pipSessionActive) && screenOn && !isChangingConfigurations()) {
            terminatePipSessionAndAudio();
            return;
        }
        if (isBgPlay && !suppressBgDetachForPicker && hasActivePlayer() && !pip && !isChangingConfigurations() && !isFinishing()) {
            syncStateToEngineHolder();
            detachMpvSurface();
            h.setHeadlessMode(getApplicationContext(), true);
            NexaPlaybackService.startOrUpdate(this);
        } else if (!pip && !isChangingConfigurations() && (!isBgPlay || suppressBgDetachForPicker)) {
            if (!suppressBgDetachForPicker) leftToBackground = true;
            detachMpvSurface();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        playbackSeq++;
        pendingPausedFrameRefresh = false;
        pendingResumeOnSurfaceAttach = false;
        lastAttachedSurface = null;
        pendingPlayStartRun = null;
        loadingMediaInFlight = false;
        cancelVolumeRamp();
        handler.removeCallbacksAndMessages(null);
        drainPendingClosePfds();
        playerBgExec.shutdownNow();
        if (mpvSurfaceView != null) {
            mpvSurfaceView.getHolder().removeCallback(mpvSurfaceCallback);
        }
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        boolean ownsHolder = (holder.attachedCallbacks == holderCallbacks);
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
            noisyReceiverRegistered = false;
        }
        if (pipReceiverRegistered) {
            try { unregisterReceiver(pipControlReceiver); } catch (Exception ignored) {}
            pipReceiverRegistered = false;
        }
        if (!ownsHolder) {
            detachMpvObservers();
            mpv = null;
            mediaSession = null;
            focusListener = null;
            audioFocusRequestObj = null;
            hasAudioFocus = false;
            return;
        }

        holder.activityInForeground = false;
        holder.attachedCallbacks = null;
        saveCurrentPos();
        detachMpvObservers();
        if (detachedToBgService || isChangingConfigurations()) {
            detachMpvSurface();
            syncStateToEngineHolder();
            return;
        }

        holder.mediaSession = mediaSession;
        holder.focusListener = focusListener;
        holder.audioFocusRequestObj = audioFocusRequestObj;
        holder.stopAndReleaseAll(this);

        mpv = null;
        mediaSession = null;
        focusListener = null;
        audioFocusRequestObj = null;
        hasAudioFocus = false;
        cleanupVaultPlay();
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, R.anim.player_fade_out);
    }
}
