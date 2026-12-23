package com.nexaplay.video;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.Formatter;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import java.util.ArrayList;
import java.util.Locale;

public class SettingsActivity extends AppCompatActivity {
    private PrefsManager prefs;
    private View settingsRoot;
    private View settingsDivider;
    private View searchSettingsPillBox;
    private View tvSettingsEmpty;
    private ImageView btnSettingsBack, ivSettingsSearchIcon, btnClearSettingsSearch;
    private TextView tvSettingsTitle, btnResetSettings, tvSettingsEmptyTitle, tvSettingsEmptySub;
    private EditText etSearchSettings;
    private ScrollView settingsScrollView;
    private LinearLayout container;
    private LinearLayout currentSectionList;
    private final ArrayList<SectionHolder> sections = new ArrayList<>();
    private String currentQuery = "";

    private static final class SectionHolder {
        final TextView header;
        final LinearLayout list;
        final ArrayList<View> items = new ArrayList<>();
        SectionHolder(TextView header, LinearLayout list) {
            this.header = header;
            this.list = list;
        }
    }

    private final ActivityResultLauncher<Uri> safFolderLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocumentTree(), uri -> {
                if (uri == null) return;
                try {
                    getContentResolver().takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {
                    try {
                        getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    } catch (Exception ignored2) {}
                }
                String name = resolveTreeDisplayName(uri);
                prefs.addSafFolder(uri.toString(), name);
                MainActivity.markLibraryDirty();
                buildRows();
                Toast.makeText(this, "Added folder: " + name, Toast.LENGTH_SHORT).show();
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_settings);

        prefs = new PrefsManager(this);
        settingsRoot = findViewById(R.id.settingsRoot);
        settingsDivider = findViewById(R.id.settingsDivider);
        searchSettingsPillBox = findViewById(R.id.searchSettingsPillBox);
        btnSettingsBack = findViewById(R.id.btnSettingsBack);
        ivSettingsSearchIcon = findViewById(R.id.ivSettingsSearchIcon);
        btnClearSettingsSearch = findViewById(R.id.btnClearSettingsSearch);
        tvSettingsTitle = findViewById(R.id.tvSettingsTitle);
        btnResetSettings = findViewById(R.id.btnResetSettings);
        etSearchSettings = findViewById(R.id.etSearchSettings);
        settingsScrollView = findViewById(R.id.settingsScrollView);
        container = findViewById(R.id.settingsContainer);
        tvSettingsEmpty = findViewById(R.id.tvSettingsEmpty);
        tvSettingsEmptyTitle = findViewById(R.id.tvSettingsEmptyTitle);
        tvSettingsEmptySub = findViewById(R.id.tvSettingsEmptySub);

        ViewCompat.setOnApplyWindowInsetsListener(settingsRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        btnSettingsBack.setOnClickListener(v -> finish());
        btnResetSettings.setOnClickListener(v -> UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Reset Settings")
                .setMessage("Restore all Settings preferences to defaults? Favorites, playlists, history, and Private Vault will remain intact.")
                .setPositiveButton("Reset", (d, w) -> {
                    prefs.resetAll();
                    AppCompatDelegate.setDefaultNightMode(prefs.getAppCompatNightMode());
                    MainActivity.markLibraryDirty();
                    applyThemeSurface();
                    buildRows();
                    Toast.makeText(this, "Settings reset to defaults", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)));

        btnClearSettingsSearch.setOnClickListener(v -> {
            etSearchSettings.setText("");
            etSearchSettings.requestFocus();
        });

        etSearchSettings.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                currentQuery = s == null ? "" : s.toString();
                btnClearSettingsSearch.setVisibility(currentQuery.isEmpty() ? View.GONE : View.VISIBLE);
                filterSettings(currentQuery);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        applyThemeSurface();
        buildRows();
    }

    private void applyThemeSurface() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int bg = NexaTheme.bgPlain(dark);

        NexaTheme.applySystemBars(this, dark, bg, bg);
        settingsRoot.setBackgroundColor(bg);
        settingsDivider.setBackgroundColor(NexaTheme.lineSubtle(dark));

        btnSettingsBack.setImageTintList(ColorStateList.valueOf(NexaTheme.inkPrimary(dark)));
        tvSettingsTitle.setTextColor(NexaTheme.inkPrimary(dark));
        tvSettingsTitle.setTypeface(NexaTheme.inter(this, 700));
        btnResetSettings.setTextColor(accent);
        btnResetSettings.setTypeface(NexaTheme.inter(this, 600));

        searchSettingsPillBox.setBackground(NexaTheme.roundedShape(NexaTheme.pillBg(dark), UiHelper.dp(this, 16)));
        ivSettingsSearchIcon.setImageTintList(ColorStateList.valueOf(NexaTheme.inkSecondary(dark)));
        etSearchSettings.setTextColor(NexaTheme.inkPrimary(dark));
        etSearchSettings.setHintTextColor(NexaTheme.inkSecondary(dark));
        etSearchSettings.setTypeface(NexaTheme.inter(this, 400));

        btnClearSettingsSearch.setBackground(NexaTheme.ovalShape(NexaTheme.surfaceElevated(dark)));
        btnClearSettingsSearch.setImageTintList(ColorStateList.valueOf(NexaTheme.inkPrimary(dark)));

        tvSettingsEmptyTitle.setTextColor(NexaTheme.inkPrimary(dark));
        tvSettingsEmptyTitle.setTypeface(NexaTheme.inter(this, 600));
        tvSettingsEmptySub.setTextColor(NexaTheme.inkSecondary(dark));
        tvSettingsEmptySub.setTypeface(NexaTheme.inter(this, 400));
    }

    private void rebuildPreservingScroll() {
        int scrollY = settingsScrollView != null ? settingsScrollView.getScrollY() : 0;
        applyThemeSurface();
        buildRows();
        if (settingsScrollView != null) {
            settingsScrollView.post(() -> settingsScrollView.scrollTo(0, scrollY));
        }
    }

    private void filterSettings(String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.toLowerCase(Locale.ROOT).trim();
        int visibleCount = 0;
        for (SectionHolder sec : sections) {
            int secMatches = 0;
            String secTitle = sec.header.getText() != null ? sec.header.getText().toString().toLowerCase(Locale.ROOT) : "";
            boolean secMatchesQuery = !q.isEmpty() && secTitle.contains(q);
            for (View child : sec.items) {
                Object tagObj = child.getTag();
                String tag = tagObj != null ? tagObj.toString().toLowerCase(Locale.ROOT) : "";
                boolean match = q.isEmpty() || secMatchesQuery || tag.contains(q);
                child.setVisibility(match ? View.VISIBLE : View.GONE);
                if (match) {
                    secMatches++;
                    visibleCount++;
                }
            }
            // Show/hide hairline dividers cleanly between visible rows
            boolean seenVisible = false;
            for (int i = 0; i < sec.list.getChildCount(); i++) {
                View v = sec.list.getChildAt(i);
                if (Boolean.TRUE.equals(v.getTag())) {
                    // divider view; check if next row is visible
                    View nextRow = (i + 1 < sec.list.getChildCount()) ? sec.list.getChildAt(i + 1) : null;
                    boolean showDiv = seenVisible && nextRow != null && nextRow.getVisibility() == View.VISIBLE;
                    v.setVisibility(showDiv ? View.VISIBLE : View.GONE);
                } else if (v.getVisibility() == View.VISIBLE) {
                    seenVisible = true;
                }
            }
            boolean showSec = secMatches > 0;
            sec.header.setVisibility(showSec ? View.VISIBLE : View.GONE);
            sec.list.setVisibility(showSec ? View.VISIBLE : View.GONE);
        }
        tvSettingsEmpty.setVisibility(visibleCount == 0 ? View.VISIBLE : View.GONE);
    }

    private void buildRows() {
        container.removeAllViews();
        sections.clear();
        currentSectionList = null;

        addH("Playback");
        addS(R.drawable.ic_headphone, "Background audio", "Keep playing audio when minimized", prefs.isBgAudioDefault(), v -> prefs.raw().edit().putBoolean("bg_audio", v).apply());
        addS(R.drawable.ic_next, "Auto-play next video", "Automatically start next item in folder", prefs.isAutoNext(), v -> prefs.raw().edit().putBoolean("auto_next", v).apply());
        addC(R.drawable.ic_touch_outline, "Double-tap to seek", new String[]{"5s", "10s", "15s", "20s", "30s", "60s"}, idx(new int[]{5, 10, 15, 20, 30, 60}, prefs.getSeekSec()), i -> prefs.raw().edit().putInt("seek_sec", new int[]{5, 10, 15, 20, 30, 60}[i]).apply());
        addC(R.drawable.ic_play_circle_outline, "Resume playback", new String[]{"Ask every time", "Always resume playback", "Always start over"}, prefs.getResumeBehavior(), i -> prefs.setResumeBehavior(i));
        String[] speedOpts = {"0.75x", "1.0x (Default)", "1.25x", "1.5x", "2.0x"};
        float[] speedVals = {0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        int speedIdx = 1;
        for (int i = 0; i < speedVals.length; i++) if (Math.abs(speedVals[i] - prefs.getDefaultSpeed()) < 0.05f) { speedIdx = i; break; }
        addC(R.drawable.ic_speed, "Default playback speed", speedOpts, speedIdx, i -> prefs.setDefaultSpeed(speedVals[i]));
        addS(R.drawable.ic_speed, "Pitch preservation", "Keep natural voice tone when changing speed", prefs.isPitchPreserveSpeed(), v -> prefs.raw().edit().putBoolean("pitch_preserve", v).apply());

        addH("Display & Interface");
        addC(R.drawable.ic_moon, "App theme", PrefsManager.THEME_NAMES, prefs.getThemeMode(), i -> {
            prefs.setThemeMode(i);
            AppCompatDelegate.setDefaultNightMode(prefs.getAppCompatNightMode());
            rebuildPreservingScroll();
        });
        addC(R.drawable.ic_customize, "Accent Color", PrefsManager.ACCENT_NAMES, prefs.getAccentIndex(), i -> {
            prefs.setAccentIndex(i);
            rebuildPreservingScroll();
        });
        addC(R.drawable.ic_rotate, "Screen orientation", new String[]{"Auto (Match Video)", "Landscape", "Portrait", "System Sensor"}, prefs.getOrientationMode(), i -> prefs.raw().edit().putInt("orient_mode", i).apply());
        addS(R.drawable.ic_play_circle_outline, "Show floating play button", "Tap the quick play button to resume last video", prefs.isShowResumeFab(), v -> prefs.raw().edit().putBoolean("show_resume_fab", v).apply());
        addS(R.drawable.ic_eye_outline, "Detailed video badges", "Show NEW, SRT, 4K, Completed & progress", prefs.isShowVideoBadges(), v -> prefs.raw().edit().putBoolean("show_video_badges", v).apply());
        addS(R.drawable.ic_history, "Show remaining time", "Display -00:00 instead of total duration", prefs.isShowRemainingTime(), v -> prefs.raw().edit().putBoolean("show_rem_time", v).apply());
        addS(R.drawable.ic_history, "Show clock with controls", "Display current clock in player HUD", prefs.isShowPlayerClock(), v -> prefs.raw().edit().putBoolean("show_player_clock", v).apply());
        addA(R.drawable.ic_customize, "Reset HUD layout", "Restore default size and position for all player controls", "Reset", () -> {
            prefs.resetAllControlTransforms();
            Toast.makeText(this, "Player HUD layout reset", Toast.LENGTH_SHORT).show();
        });

        addH("Subtitles");
        String[] langCodes = {"", "en", "ur", "hi", "ar", "ja", "es"};
        String[] langLabels = {"No language preference", "English (en)", "Urdu (ur)", "Hindi (hi)", "Arabic (ar)", "Japanese (ja)", "Spanish (es)"};
        addS(R.drawable.ic_sub, "Auto-load subtitles", "Match .srt / .ass / .vtt files in folder", prefs.isSubAutoLoad(), v -> prefs.raw().edit().putBoolean("sub_auto", v).apply());
        int sLangIdx = 0;
        for (int i = 0; i < langCodes.length; i++) if (langCodes[i].equals(prefs.getPreferredSubLang())) { sLangIdx = i; break; }
        addC(R.drawable.ic_globe_outline, "Preferred subtitle language", langLabels, sLangIdx, i -> prefs.setPreferredSubLang(langCodes[i]));
        addC(R.drawable.ic_sub, "Subtitle font", new String[]{"Roboto", "Outfit", "Plus Jakarta Sans", "System Sans"}, prefs.getSubFont(), i -> prefs.setSubFont(i));
        int[] subSizeVals = {14, 20, 26, 32, 38, 44};
        String[] subSizeLabels = {"14sp", "20sp (Default)", "26sp", "32sp", "38sp", "44sp"};
        addC(R.drawable.ic_sub, "Subtitle font size", subSizeLabels, idx(subSizeVals, prefs.getSubSize()), i -> prefs.setSubSize(subSizeVals[i]));
        int[] subColors = {0xFFFFFF, 0xFACC15, 0x38BDF8, 0x4ADE80};
        String[] subColorNames = {"White", "Yellow", "Cyan", "Green"};
        addC(R.drawable.ic_sub, "Subtitle color", subColorNames, idx(subColors, prefs.getSubColor()), i -> prefs.setSubColor(subColors[i]));
        int[] bgOps = {0, 110, 180, 235};
        addC(R.drawable.ic_sub, "Subtitle background box", new String[]{"Off", "Light", "Medium", "Strong"}, idx(bgOps, prefs.getSubBgOpacity()), i -> prefs.setSubBgOpacity(bgOps[i]));
        addC(R.drawable.ic_sub, "Subtitle outline thickness", new String[]{"None", "Thin", "Medium", "Thick"}, Math.min(3, prefs.getSubOutlineThickness()), i -> prefs.setSubOutlineThickness(i));
        addS(R.drawable.ic_sub, "Subtitle drop shadow", "Render dark shadow behind text", prefs.isSubShadowEnabled(), v -> prefs.setSubShadowEnabled(v));
        addS(R.drawable.ic_sub, "Bold subtitle text", "Use bold weight for subtitle font", prefs.isSubBold(), v -> prefs.setSubBold(v));
        String[] subEncs = {"UTF-8", "ISO-8859-1", "Windows-1256"};
        int subEncIdx = 0;
        String curEnc = prefs.getSubEncoding();
        for (int i = 0; i < subEncs.length; i++) if (subEncs[i].equals(curEnc)) { subEncIdx = i; break; }
        addC(R.drawable.ic_sub, "Subtitle encoding", subEncs, subEncIdx, i -> prefs.raw().edit().putString("sub_enc", subEncs[i]).apply());

        addH("Audio & Decoder");
        addC(R.drawable.ic_decoder, "Default decoder", new String[]{"Auto (HW + auto SW fallback)", "HW (MediaCodec)", "HW+ (MediaCodec Copy)", "SW (FFmpeg Software)"}, prefs.getDecoderMode(), i -> prefs.setDecoderMode(i));
        addS(R.drawable.ic_decoder, "Auto HW-to-SW fallback", "Recover automatically if hardware decoder drops frames", prefs.isAutoHwToSwFallback(), v -> prefs.raw().edit().putBoolean("auto_hw_sw_fallback", v).apply());
        addS(R.drawable.ic_decoder, "10-bit / HDR tone-mapping", "Off by default for fast GPU startup (Mobius when enabled)", prefs.isHdrToneMappingEnabled(), v -> prefs.setHdrToneMappingEnabled(v));
        addC(R.drawable.ic_volume, "Audio output engine", new String[]{"Auto (AudioTrack + OpenSL ES)", "OpenSL ES (Low Latency)", "AudioTrack Direct"}, prefs.getAudioOutputMode(), i -> prefs.setAudioOutputMode(i));
        addC(R.drawable.ic_volume, "Audio buffer latency", new String[]{"Low Latency (50 ms)", "Ultra-Low (30 ms)", "Balanced (150 ms, Default)"}, prefs.getAudioBufferMode(), i -> prefs.setAudioBufferMode(i));
        addC(R.drawable.ic_decoder, "Buffering & demuxer cache", new String[]{"Auto (RAM-aware)", "Compact (16 MB / 12s)", "Balanced / Neo-x (40 MB / 25s)", "Large (64 MB / 40s)"}, prefs.getCacheProfileMode(), i -> prefs.setCacheProfileMode(i));
        addS(R.drawable.ic_equalizer, "Anti-pop startup fade-in", "Smooth fade to eliminate playback and seek click", prefs.isStartupFadeEnabled(), v -> prefs.setStartupFadeEnabled(v));
        int[] fadeDurations = {120, 280, 450, 650};
        String[] fadeLabels = {"Fast (120 ms)", "Balanced (280 ms)", "Smooth (450 ms)", "Cinema (650 ms)"};
        addC(R.drawable.ic_equalizer, "Startup & seek fade duration", fadeLabels, idx(fadeDurations, prefs.getStartupFadeMs()), i -> prefs.setStartupFadeMs(fadeDurations[i]));
        int[] boostVals = {100, 125, 150, 175, 200};
        String[] limitOpts = {"100% (Default)", "125%", "150%", "175%", "200%"};
        addC(R.drawable.ic_volume, "Maximum volume limit", limitOpts, idx(boostVals, prefs.getMaxVolumeLimit()), i -> {
            prefs.setMaxVolumeLimit(boostVals[i]);
            rebuildPreservingScroll();
        });
        int maxLimit = prefs.getMaxVolumeLimit();
        int allowedCount = 1;
        for (int i = 1; i < boostVals.length; i++) if (boostVals[i] <= maxLimit) allowedCount++;
        String[] availBoostOpts = new String[allowedCount];
        int[] availBoostVals = new int[allowedCount];
        for (int i = 0; i < allowedCount; i++) {
            availBoostOpts[i] = limitOpts[i];
            availBoostVals[i] = boostVals[i];
        }
        addC(R.drawable.ic_volume, "Default volume level", availBoostOpts, idx(availBoostVals, prefs.getDefaultVolumeBoost()), i -> prefs.setDefaultVolumeBoost(availBoostVals[i]));
        int aLangIdx = 0;
        for (int i = 0; i < langCodes.length; i++) if (langCodes[i].equals(prefs.getPreferredAudioLang())) { aLangIdx = i; break; }
        addC(R.drawable.ic_globe_outline, "Preferred audio language", langLabels, aLangIdx, i -> prefs.setPreferredAudioLang(langCodes[i]));
        addS(R.drawable.ic_headphone, "Pause when headphones unplug", "Auto-pause on audio becoming noisy", prefs.isPauseOnNoisy(), v -> prefs.raw().edit().putBoolean("pause_on_noisy", v).apply());
        addS(R.drawable.ic_volume, "Pause other audio apps", "Stop music or other players on play (Audio focus)", prefs.isAudioFocus(), v -> prefs.setAudioFocus(v));
        addS(R.drawable.ic_volume, "Mono audio output", "Combine stereo channels to mono", prefs.isStereoMono(), v -> prefs.raw().edit().putBoolean("mono_audio", v).apply());
        addC(R.drawable.ic_sleep, "Sleep timer default action", new String[]{"Pause Playback", "Pause & Close Player"}, prefs.getSleepTimerAction(), i -> prefs.setSleepTimerAction(i));

        addH("Controls & Gestures");
        addC(R.drawable.ic_touch_outline, "Swipe seek span", new String[]{"60s", "120s", "180s", "300s", "600s"}, idx(new int[]{60, 120, 180, 300, 600}, prefs.getSwipeSeekSpanSec()), i -> prefs.raw().edit().putInt("swipe_span_sec", new int[]{60, 120, 180, 300, 600}[i]).apply());
        addC(R.drawable.ic_history, "Auto-hide controls", new String[]{"2s", "4s", "6s", "10s"}, idx(new int[]{2000, 4000, 6000, 10000}, prefs.getAutoHideMs()), i -> prefs.raw().edit().putInt("autohide_ms", new int[]{2000, 4000, 6000, 10000}[i]).apply());
        addC(R.drawable.ic_touch_outline, "Volume swipe side", new String[]{"Left Side", "Right Side"}, prefs.getVolumeSide(), i -> {
            prefs.raw().edit().putInt("vol_side", i).putInt("bright_side", i == 0 ? 1 : 0).apply();
            rebuildPreservingScroll();
        });
        addC(R.drawable.ic_touch_outline, "Brightness swipe side", new String[]{"Left Side", "Right Side"}, prefs.getBrightSide(), i -> {
            prefs.raw().edit().putInt("bright_side", i).putInt("vol_side", i == 0 ? 1 : 0).apply();
            rebuildPreservingScroll();
        });
        addC(R.drawable.ic_touch_outline, "Volume & brightness sensitivity", new String[]{"Normal (1x)", "High (2.5x)", "Ultra (3.5x)"}, prefs.getVerticalSensitivity() < 1.5f ? 0 : prefs.getVerticalSensitivity() > 3.0f ? 2 : 1, i -> prefs.raw().edit().putFloat("v_sens", new float[]{1.0f, 2.5f, 3.5f}[i]).apply());
        float curPinch = prefs.getPinchSensitivity();
        int pinchIdx = curPinch < 1.3f ? 0 : curPinch < 2.0f ? 1 : curPinch < 3.0f ? 2 : 3;
        addC(R.drawable.ic_touch_outline, "Pinch to zoom sensitivity", new String[]{"Low (1x)", "Normal (1.6x)", "High (2.4x)", "Ultra (3.5x)"}, pinchIdx, i -> prefs.raw().edit().putFloat("pinch_sens", new float[]{1.0f, 1.6f, 2.4f, 3.5f}[i]).apply());
        float lpSpd = prefs.getLongPressSpeed();
        int lpIdx = lpSpd < 1.75f ? 0 : lpSpd > 2.5f ? 2 : 1;
        addC(R.drawable.ic_speed, "Long-press fast speed", new String[]{"1.5x", "2.0x (Default)", "3.0x"}, lpIdx, i -> prefs.raw().edit().putFloat("long_press_speed", new float[]{1.5f, 2.0f, 3.0f}[i]).apply());
        addS(R.drawable.ic_touch_outline, "Tap show/hide controls", "Single tap player overlay", prefs.isGestureTap(), v -> prefs.raw().edit().putBoolean("g_tap", v).apply());
        addS(R.drawable.ic_touch_outline, "Double-tap seek/play", "Left/Center/Right actions", prefs.isGestureDblTap(), v -> prefs.raw().edit().putBoolean("g_dbl", v).apply());
        addS(R.drawable.ic_touch_outline, "Horizontal swipe seek", "Drag left/right to seek", prefs.isGestureSwipeSeek(), v -> prefs.raw().edit().putBoolean("g_seek", v).apply());
        addS(R.drawable.ic_brightness, "Brightness & volume gestures", "Swipe vertically on left/right side of player", prefs.isGestureBright() || prefs.isGestureVol(), v -> prefs.raw().edit().putBoolean("g_bright", v).putBoolean("g_vol", v).apply());
        addS(R.drawable.ic_brightness, "Remember brightness", "Apply last used player brightness to all videos", prefs.isRememberBrightness(), v -> prefs.setRememberBrightness(v));
        addS(R.drawable.ic_touch_outline, "Pinch to zoom", "Scale video size", prefs.isGesturePinch(), v -> prefs.raw().edit().putBoolean("g_pinch", v).apply());
        addS(R.drawable.ic_speed, "Long-press fast speed enabled", "Hold video to speed up temporarily", prefs.isGestureLongPress(), v -> prefs.raw().edit().putBoolean("g_long", v).apply());
        addS(R.drawable.ic_vault, "Start player with Kid Lock", "Lock controls automatically on playback start", prefs.isKidLockDefault(), v -> prefs.raw().edit().putBoolean("kid_lock_def", v).apply());

        addH("Library, Folders & Privacy");
        addC(R.drawable.ic_folder_outline, "Short clip threshold", new String[]{"Under 30s", "Under 60s (Default)", "Under 120s"}, idx(new int[]{30, 60, 120}, prefs.getShortClipMaxSec()), i -> prefs.raw().edit().putInt("short_clip_sec", new int[]{30, 60, 120}[i]).apply());
        addC(R.drawable.ic_folder_outline, "Long clip threshold", new String[]{"Over 10 min", "Over 20 min (Default)", "Over 45 min"}, idx(new int[]{10, 20, 45}, prefs.getLongClipMinMin()), i -> prefs.raw().edit().putInt("long_clip_min", new int[]{10, 20, 45}[i]).apply());
        addA(R.drawable.ic_folder_add, "Add custom folder (SAF / SD Card)", "Pick any folder or external storage directory", "Add", () -> {
            try {
                NexaApp.suppressNextBackgroundLock();
                safFolderLauncher.launch(null);
            } catch (Exception e) {
                NexaApp.clearBackgroundLockSuppression();
            }
        });
        ArrayList<CustomFolderEntry> safFolders = prefs.getSafFolders();
        addA(R.drawable.ic_folder_outline, "Manage SAF folders", safFolders.isEmpty() ? "No custom SAF folders added" : "Tap to remove custom SAF folders", safFolders.size() + " added", () -> showManageSafDialog(safFolders));
        addS(R.drawable.ic_eye_outline, "Show hidden files", "Include dot-prefixed folders", prefs.isShowHidden(), v -> {
            prefs.setShowHidden(v);
            MainActivity.markLibraryDirty();
        });
        addS(R.drawable.ic_eye_outline, "Show file extensions", "Display .mp4 / .mkv / .webm", prefs.isShowExt(), v -> prefs.raw().edit().putBoolean("show_ext", v).apply());
        addA(R.drawable.ic_folder_outline, "Unhide all hidden folders", "Restore hidden library folders", "Restore", () -> {
            prefs.clearExcludedFolders();
            MainActivity.markLibraryDirty();
            Toast.makeText(this, "Hidden folders restored", Toast.LENGTH_SHORT).show();
        });
        final TextView thumbSubTv = addA(R.drawable.ic_delete,
                getString(R.string.settings_clear_cache_title),
                "Cached thumbnails on disk (Calculating...)",
                "Clear",
                this::confirmClearThumbnailCache);
        final Context appCtx = getApplicationContext();
        Thread cacheSizeThread = new Thread(() -> {
            long thumbBytes = ThumbnailCache.getDiskCacheSizeBytes(appCtx);
            String thumbSizeLabel = Formatter.formatFileSize(appCtx, Math.max(0L, thumbBytes));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || thumbSubTv == null) return;
                thumbSubTv.setText("Cached thumbnails on disk (" + thumbSizeLabel + ")");
            });
        }, "nexa-cache-size");
        cacheSizeThread.setDaemon(true);
        cacheSizeThread.start();
        addA(R.drawable.ic_history,
                getString(R.string.settings_clear_history_title),
                getString(R.string.settings_clear_history_sub),
                "Clear",
                this::confirmClearWatchHistory);
        addProtectedBiometricSwitch(R.drawable.ic_vault,
                "Biometric App Lock",
                "Require device biometric unlock when opening Zynk Player",
                prefs.isAppLockEnabled(),
                enabled -> prefs.setAppLockEnabled(enabled));
        addProtectedBiometricSwitch(R.drawable.ic_fingerprint,
                "Vault biometric unlock",
                "Auto-prompt fingerprint when opening Private Vault",
                prefs.isVaultBiometricEnabled(),
                enabled -> prefs.setVaultBiometricEnabled(enabled));
        addA(R.drawable.ic_info,
                getString(R.string.settings_privacy_licenses_title),
                getString(R.string.settings_privacy_licenses_sub),
                "View",
                this::showPrivacyAndLicensesDialog);
        addI(R.drawable.ic_info, "Offline Engine Info",
                "Zynk Player v" + BuildConfig.VERSION_NAME + " • 100% Offline • libmpv");
        addA(R.drawable.ic_info, "View diagnostic log", "Check, copy, share or clear crash & playback logs", "View",
                this::showDiagnosticLogDialog);

        if (!currentQuery.trim().isEmpty()) {
            filterSettings(currentQuery);
        }
    }

    private void addProtectedBiometricSwitch(@DrawableRes int iconRes,
                                             String title,
                                             String sub,
                                             boolean currentValue,
                                             java.util.function.Consumer<Boolean> onChanged) {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        LinearLayout r = plainSettingRow(iconRes);
        r.addView(buildTitleSubColumn(title, sub));

        final boolean[] checkedState = {currentValue};
        FrameLayout sw = NexaTheme.buildPillSwitch(this, currentValue, dark, accent);
        r.addView(sw);

        View.OnClickListener toggleListener = v -> {
            boolean target = !checkedState[0];
            if (target) {
                if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        != BiometricManager.BIOMETRIC_SUCCESS) {
                    Toast.makeText(this, "No biometric lock enrolled on this device", Toast.LENGTH_SHORT).show();
                    checkedState[0] = false;
                    NexaTheme.updatePillSwitch(sw, false, prefs.isDarkMode(), prefs.getAccentColor(), true);
                    onChanged.accept(false);
                    return;
                }
                checkedState[0] = true;
                NexaTheme.updatePillSwitch(sw, true, prefs.isDarkMode(), prefs.getAccentColor(), true);
                onChanged.accept(true);
            } else {
                confirmBiometricBeforeDisable(title, () -> {
                    checkedState[0] = false;
                    NexaTheme.updatePillSwitch(sw, false, prefs.isDarkMode(), prefs.getAccentColor(), true);
                    onChanged.accept(false);
                });
            }
        };
        r.setOnClickListener(toggleListener);
        sw.setOnClickListener(toggleListener);

        r.setTag(title + " " + sub);
        appendRowToSection(r);
    }

    void confirmBiometricBeforeDisable(String featureName, Runnable onConfirmed) {
        if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                != BiometricManager.BIOMETRIC_SUCCESS) {
            // No biometric hardware/enrollment left; allow turning off so user isn't locked in a broken toggle
            onConfirmed.run();
            return;
        }
        try {
            new BiometricPrompt(this, ContextCompat.getMainExecutor(this),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                            onConfirmed.run();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                            Toast.makeText(SettingsActivity.this,
                                    "Authentication required to turn off " + featureName,
                                    Toast.LENGTH_SHORT).show();
                        }
                    }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Confirm identity")
                    .setSubtitle("Verify biometric to turn off " + featureName)
                    .setNegativeButtonText("Cancel")
                    .build());
        } catch (Exception e) {
            Toast.makeText(this, "Authentication unavailable", Toast.LENGTH_SHORT).show();
        }
    }

    void confirmClearThumbnailCache() {
        long bytes = ThumbnailCache.getDiskCacheSizeBytes(this);
        String sizeStr = Formatter.formatFileSize(this, Math.max(0L, bytes));
        UiHelper.showConfirmPillDialog(
                this,
                prefs,
                getString(R.string.settings_clear_cache_title),
                getString(R.string.settings_clear_cache_confirm_msg) + "\n\nCurrent size: " + sizeStr,
                "Clear",
                false,
                () -> {
                    ThumbnailCache.clearDiskCache(this);
                    rebuildPreservingScroll();
                    Toast.makeText(this, "Thumbnail cache cleared", Toast.LENGTH_SHORT).show();
                });
    }

    void confirmClearWatchHistory() {
        UiHelper.showConfirmPillDialog(
                this,
                prefs,
                getString(R.string.settings_clear_history_title),
                getString(R.string.settings_clear_history_confirm_msg),
                "Clear",
                true,
                () -> {
                    prefs.clearWatchHistory();
                    MainActivity.markLibraryDirty();
                    Toast.makeText(this, "Watch history cleared", Toast.LENGTH_SHORT).show();
                });
    }

    void showPrivacyAndLicensesDialog() {
        UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle(R.string.settings_privacy_licenses_title)
                .setMessage(R.string.settings_privacy_licenses_body)
                .setPositiveButton("Close", null));
    }

    String buildDiagnosticLogText() {
        return "Zynk Player v" + BuildConfig.VERSION_NAME
                + "\n\n=== Last Crash ===\n" + prefs.getLastCrash()
                + "\n\n=== Recent Playback Errors ===\n" + prefs.getPlaybackErrorLog();
    }

    void clearAllDiagnosticLogs() {
        prefs.clearPlaybackErrorLog();
        prefs.clearLastCrash();
    }

    void showDiagnosticLogDialog() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 20), UiHelper.dp(this, 18), UiHelper.dp(this, 20), UiHelper.dp(this, 16));

        TextView title = new TextView(this);
        title.setText(R.string.diag_log_title);
        title.setTextColor(inkPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(NexaTheme.inter(this, 700));
        root.addView(title);

        final String logText = buildDiagnosticLogText();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(NexaTheme.roundedShape(NexaTheme.pillBg(dark), UiHelper.dp(this, 12)));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 260));
        slp.topMargin = UiHelper.dp(this, 12);

        TextView msgTv = new TextView(this);
        msgTv.setText(logText);
        msgTv.setTextColor(inkSecondary);
        msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        msgTv.setTypeface(Typeface.MONOSPACE);
        msgTv.setTextIsSelectable(true);
        int pad = UiHelper.dp(this, 12);
        msgTv.setPadding(pad, pad, pad, pad);
        scroll.addView(msgTv);
        root.addView(scroll, slp);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.topMargin = UiHelper.dp(this, 14);

        final AlertDialog dlg = UiHelper.dialogBuilder(this).setView(root).create();

        TextView btnCopy = buildLogActionPill(getString(R.string.diag_log_copy), accent, false, dark);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("Zynk Player Diagnostic Log", logText));
            }
            Toast.makeText(this, R.string.diag_log_copied, Toast.LENGTH_SHORT).show();
        });

        TextView btnShare = buildLogActionPill(getString(R.string.diag_log_share), accent, false, dark);
        btnShare.setOnClickListener(v -> {
            try {
                NexaApp.suppressNextBackgroundLock();
                Intent share = new Intent(Intent.ACTION_SEND);
                share.setType("text/plain");
                share.putExtra(Intent.EXTRA_SUBJECT, "Zynk Player Diagnostic Log");
                share.putExtra(Intent.EXTRA_TEXT, logText);
                startActivity(Intent.createChooser(share, getString(R.string.diag_log_share)));
            } catch (Exception e) {
                NexaApp.clearBackgroundLockSuppression();
                Toast.makeText(this, "No app available to share logs", Toast.LENGTH_SHORT).show();
            }
        });

        TextView btnClear = buildLogActionPill(getString(R.string.diag_log_clear_all), 0xFFF43F5E, true, dark);
        btnClear.setOnClickListener(v -> {
            clearAllDiagnosticLogs();
            msgTv.setText(buildDiagnosticLogText());
            Toast.makeText(this, R.string.diag_log_cleared, Toast.LENGTH_SHORT).show();
        });

        LinearLayout.LayoutParams pillLp1 = new LinearLayout.LayoutParams(0, UiHelper.dp(this, 48), 1f);
        pillLp1.setMarginEnd(UiHelper.dp(this, 8));
        LinearLayout.LayoutParams pillLp2 = new LinearLayout.LayoutParams(0, UiHelper.dp(this, 48), 1f);
        pillLp2.setMarginEnd(UiHelper.dp(this, 8));
        LinearLayout.LayoutParams pillLp3 = new LinearLayout.LayoutParams(0, UiHelper.dp(this, 48), 1.15f);
        actions.addView(btnCopy, pillLp1);
        actions.addView(btnShare, pillLp2);
        actions.addView(btnClear, pillLp3);
        root.addView(actions, alp);

        TextView btnClose = buildLogActionPill("Close", inkSecondary, false, dark);
        btnClose.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(this, 48));
        closeLp.topMargin = UiHelper.dp(this, 8);
        root.addView(btnClose, closeLp);

        dlg.show();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(NexaTheme.roundedShape(
                    NexaTheme.surfaceElevated(dark), UiHelper.dp(this, 26)));
        }
    }

    private TextView buildLogActionPill(String label, int color, boolean filled, boolean dark) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(NexaTheme.inter(this, 600));
        tv.setMinimumHeight(UiHelper.dp(this, 48));
        if (filled) {
            tv.setTextColor(Color.WHITE);
            tv.setBackground(NexaTheme.roundedShape(color, UiHelper.dp(this, 14)));
        } else {
            tv.setTextColor(color);
            tv.setBackground(NexaTheme.roundedStrokeShape(
                    Color.TRANSPARENT, NexaTheme.borderPopover(dark), UiHelper.dp(this, 1), UiHelper.dp(this, 14)));
        }
        return tv;
    }

    private void showManageSafDialog(ArrayList<CustomFolderEntry> safFolders) {
        if (safFolders.isEmpty()) {
            Toast.makeText(this, "No custom SAF folders added yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[safFolders.size()];
        for (int i = 0; i < safFolders.size(); i++) {
            labels[i] = "Remove: " + safFolders.get(i).displayName;
        }
        UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Custom SAF Folders")
                .setItems(labels, (d, w) -> {
                    CustomFolderEntry target = safFolders.get(w);
                    prefs.removeSafFolder(target.treeUri);
                    MainActivity.markLibraryDirty();
                    rebuildPreservingScroll();
                    Toast.makeText(this, "Removed " + target.displayName, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null));
    }

    private String resolveTreeDisplayName(Uri treeUri) {
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            if (docId != null) {
                int colon = docId.indexOf(':');
                String sub = colon >= 0 ? docId.substring(colon + 1) : docId;
                int slash = sub.lastIndexOf('/');
                String name = slash >= 0 ? sub.substring(slash + 1) : sub;
                if (!name.trim().isEmpty()) return name.trim();
            }
        } catch (Exception ignored) {}
        String seg = treeUri.getLastPathSegment();
        return seg != null && !seg.isEmpty() ? seg : "SAF Folder";
    }

    private int idx(int[] a, int v) {
        for (int i = 0; i < a.length; i++) if (a[i] == v) return i;
        return 0;
    }

    private void addH(String t) {
        boolean dark = prefs.isDarkMode();
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setAllCaps(true);
        tv.setTextColor(NexaTheme.inkSecondary(dark));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setLetterSpacing(0.06f);
        tv.setTypeface(NexaTheme.inter(this, 700));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.topMargin = UiHelper.dp(this, sections.isEmpty() ? 4 : 22);
        hlp.bottomMargin = UiHelper.dp(this, 6);
        container.addView(tv, hlp);

        currentSectionList = new LinearLayout(this);
        currentSectionList.setOrientation(LinearLayout.VERTICAL);
        currentSectionList.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        currentSectionList.setBackgroundColor(Color.TRANSPARENT);
        container.addView(currentSectionList);
        sections.add(new SectionHolder(tv, currentSectionList));
    }

    private void appendRowToSection(View row) {
        boolean dark = prefs.isDarkMode();
        SectionHolder cur = sections.get(sections.size() - 1);
        if (!cur.items.isEmpty()) {
            View divider = new View(this);
            divider.setBackgroundColor(NexaTheme.lineSubtle(dark));
            divider.setTag(Boolean.TRUE);
            cur.list.addView(divider, new LinearLayout.LayoutParams(-1, UiHelper.dp(this, 1)));
        }
        cur.list.addView(row);
        cur.items.add(row);
    }

    private LinearLayout plainSettingRow(@DrawableRes int iconRes) {
        boolean dark = prefs.isDarkMode();
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        r.setPadding(0, UiHelper.dp(this, 14), 0, UiHelper.dp(this, 14));

        TypedValue ripple = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        r.setBackgroundResource(ripple.resourceId);

        FrameLayout badge = new FrameLayout(this);
        int badgeSz = UiHelper.dp(this, 32);
        badge.setBackground(NexaTheme.roundedShape(NexaTheme.pillBg(dark), UiHelper.dp(this, 11)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(badgeSz, badgeSz);
        blp.setMarginEnd(UiHelper.dp(this, 12));

        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(NexaTheme.inkPrimary(dark)));
        int iconSz = UiHelper.dp(this, 17);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(iconSz, iconSz, Gravity.CENTER);
        badge.addView(iv, ilp);

        r.addView(badge, blp);
        return r;
    }

    private LinearLayout buildTitleSubColumn(String title, @Nullable String sub) {
        boolean dark = prefs.isDarkMode();
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
        clp.setMarginEnd(UiHelper.dp(this, 12));
        c.setLayoutParams(clp);

        TextView t1 = new TextView(this);
        t1.setText(title);
        t1.setTextColor(NexaTheme.inkPrimary(dark));
        t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        t1.setTypeface(NexaTheme.inter(this, 600));
        c.addView(t1);

        if (sub != null && !sub.isEmpty()) {
            TextView t2 = new TextView(this);
            t2.setText(sub);
            t2.setTextColor(NexaTheme.inkSecondary(dark));
            t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            t2.setTypeface(NexaTheme.inter(this, 400));
            t2.setPadding(0, UiHelper.dp(this, 2), 0, 0);
            c.addView(t2);
        }
        return c;
    }

    private void addS(@DrawableRes int iconRes, String t, String s, boolean def, java.util.function.Consumer<Boolean> cb) {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        LinearLayout r = plainSettingRow(iconRes);
        LinearLayout col = buildTitleSubColumn(t, s);
        r.addView(col);

        final boolean[] checkedState = {def};
        FrameLayout sw = NexaTheme.buildPillSwitch(this, def, dark, accent);
        r.addView(sw);

        View.OnClickListener toggleListener = v -> {
            checkedState[0] = !checkedState[0];
            NexaTheme.updatePillSwitch(sw, checkedState[0], prefs.isDarkMode(), prefs.getAccentColor(), true);
            cb.accept(checkedState[0]);
        };
        r.setOnClickListener(toggleListener);
        sw.setOnClickListener(toggleListener);

        r.setTag(t + " " + s);
        appendRowToSection(r);
    }

    private void addC(@DrawableRes int iconRes, String t, String[] o, int cur, java.util.function.IntConsumer cb) {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int safeCur = Math.max(0, Math.min(cur, o.length - 1));
        String curVal = o[safeCur];

        LinearLayout r = plainSettingRow(iconRes);
        LinearLayout col = buildTitleSubColumn(t, null);
        TextView tSub = new TextView(this);
        tSub.setText(curVal);
        tSub.setTextColor(NexaTheme.inkSecondary(dark));
        tSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tSub.setTypeface(NexaTheme.inter(this, 400));
        tSub.setPadding(0, UiHelper.dp(this, 2), 0, 0);
        col.addView(tSub);
        r.addView(col);

        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.HORIZONTAL);
        right.setGravity(Gravity.CENTER_VERTICAL);
        TextView tvVal = new TextView(this);
        tvVal.setText(shortValueLabel(curVal));
        tvVal.setTextColor(accent);
        tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvVal.setTypeface(NexaTheme.inter(this, 600));
        tvVal.setMaxWidth(UiHelper.dp(this, 135));
        tvVal.setSingleLine(true);
        right.addView(tvVal);

        ImageView chev = new ImageView(this);
        chev.setImageResource(R.drawable.ic_chevron_right);
        chev.setImageTintList(ColorStateList.valueOf(accent));
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(UiHelper.dp(this, 14), UiHelper.dp(this, 14));
        chlp.setMarginStart(UiHelper.dp(this, 4));
        right.addView(chev, chlp);
        r.addView(right);

        final int[] curIdx = {safeCur};
        r.setTag(t + " " + curVal);
        r.setOnClickListener(v -> UiHelper.showChoiceSheet(this, prefs, t, o, curIdx[0], w -> {
            curIdx[0] = w;
            tSub.setText(o[w]);
            tvVal.setText(shortValueLabel(o[w]));
            r.setTag(t + " " + o[w]);
            cb.accept(w);
        }));
        appendRowToSection(r);
    }

    private static String shortValueLabel(String full) {
        if (full == null) return "";
        int paren = full.indexOf(" (");
        if (paren > 0) return full.substring(0, paren);
        return full;
    }

    @Nullable
    private TextView addA(@DrawableRes int iconRes, String t, String s, String actionLabel, Runnable a) {
        boolean dark = prefs.isDarkMode();
        LinearLayout r = plainSettingRow(iconRes);
        LinearLayout col = buildTitleSubColumn(t, s);
        r.addView(col);

        if (actionLabel != null && !actionLabel.isEmpty()) {
            TextView tvAct = new TextView(this);
            tvAct.setText(actionLabel);
            tvAct.setTextColor(NexaTheme.inkSecondary(dark));
            tvAct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvAct.setTypeface(NexaTheme.inter(this, 600));
            r.addView(tvAct);
        }

        r.setTag(t + " " + s + " " + actionLabel);
        r.setOnClickListener(v -> a.run());
        appendRowToSection(r);
        return col.getChildCount() > 1 ? (TextView) col.getChildAt(1) : null;
    }

    private void addI(@DrawableRes int iconRes, String t, String s) {
        LinearLayout r = plainSettingRow(iconRes);
        r.addView(buildTitleSubColumn(t, s));
        r.setClickable(false);
        r.setTag(t + " " + s);
        appendRowToSection(r);
    }
}
