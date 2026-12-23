package com.nexaplay.video;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import org.json.JSONArray;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

public class PrefsManager {
    private final Context appCtx;
    private final SharedPreferences p;
    private final com.nexaplay.video.data.ZynkMediaRepository repo;

    public PrefsManager(Context ctx) {
        this.appCtx = ctx.getApplicationContext();
        p = appCtx.getSharedPreferences("nexa_cfg", Context.MODE_PRIVATE);
        repo = com.nexaplay.video.data.ZynkMediaRepository.getInstance(appCtx);
    }

    public void ensureRepoHydrated() { if (!repo.isHydrated()) repo.ensureHydratedBlocking(); }
    public void addHydrationListener(Runnable listener) { if (listener != null) repo.addHydrationListener(listener); }
    public void removeHydrationListener(Runnable listener) { if (listener != null) repo.removeHydrationListener(listener); }

    public SharedPreferences raw() { return p; }
    public static final int ACCENT_ORANGE = 0;
    public static final int[] ACCENT_COLORS = {
            0xFFFF4D1A, // Orange (Default)
            0xFF84E11E, // Lime Green
            0xFF3B82F6, // Electric Blue
            0xFF06B6D4, // Cyan
            0xFFA855F7, // Violet
            0xFFF43F5E  // Rose
    };
    public static final int[] ACCENT_SOFT_COLORS = {
            0x26FF4D1A,
            0x2684E11E,
            0x263B82F6,
            0x2606B6D4,
            0x26A855F7,
            0x26F43F5E
    };
    public static final String[] ACCENT_NAMES = {
            "Orange (Default)",
            "Lime Green",
            "Electric Blue",
            "Cyan",
            "Violet",
            "Rose"
    };

    public static final int THEME_ADAPTIVE = 0;
    public static final int THEME_LIGHT = 1;
    public static final int THEME_DARK = 2;
    public static final String[] THEME_NAMES = {
            "Adaptive (System)",
            "Light",
            "Dark"
    };

    public int getThemeMode() {
        int m = p.getInt("theme_mode", THEME_ADAPTIVE);
        if (m < THEME_ADAPTIVE || m > THEME_DARK) return THEME_ADAPTIVE;
        return m;
    }

    public void setThemeMode(int mode) {
        int safe = (mode < THEME_ADAPTIVE || mode > THEME_DARK) ? THEME_ADAPTIVE : mode;
        SharedPreferences.Editor ed = p.edit().putInt("theme_mode", safe);
        if (safe == THEME_ADAPTIVE) {
            ed.remove("theme_dark_v3");
        } else {
            ed.putBoolean("theme_dark_v3", safe == THEME_DARK);
        }
        ed.apply();
    }

    public int getAppCompatNightMode() {
        int mode = getThemeMode();
        if (mode == THEME_LIGHT) return AppCompatDelegate.MODE_NIGHT_NO;
        if (mode == THEME_DARK) return AppCompatDelegate.MODE_NIGHT_YES;
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }

    public boolean isDarkMode() {
        int mode = getThemeMode();
        if (mode == THEME_LIGHT) return false;
        if (mode == THEME_DARK) return true;
        int night = appCtx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }

    public void setDarkMode(boolean dark) {
        setThemeMode(dark ? THEME_DARK : THEME_LIGHT);
    }
    public int getOrientationMode() { return p.getInt("orient_mode", 0); }
    public int getVolumeSide() { return p.getInt("vol_side", 1); }
    public int getBrightSide() { return p.getInt("bright_side", 0); }
    public float getVerticalSensitivity() { return p.getFloat("v_sens", 1.0f); }
    public float getPinchSensitivity() { return p.getFloat("pinch_sens", 1.6f); }
    public static String sortScopeKey(FolderItem openFolder, int category) {
        if (openFolder != null) return "F:" + openFolder.uniqueKey();
        if (category > 0) return "C:" + category;
        return "__HOME__";
    }
    private static String normalizeSortScope(String scopeKey) {
        return (scopeKey == null || scopeKey.isEmpty()) ? "__HOME__" : scopeKey;
    }
    public int getSortMode() { return getSortMode("__HOME__"); }
    public boolean isSortAsc() { return isSortAsc("__HOME__"); }
    public void setSort(int m, boolean asc) { setSort("__HOME__", m, asc); }
    public int getSortMode(String scopeKey) {
        String key = "sort_m_" + normalizeSortScope(scopeKey);
        if (p.contains(key)) {
            return p.getInt(key, 0);
        }
        if (p.contains("sort_m_global")) {
            return p.getInt("sort_m_global", 0);
        }
        return p.getInt("sort_m___HOME__", 0);
    }
    public boolean isSortAsc(String scopeKey) {
        String key = "sort_a_" + normalizeSortScope(scopeKey);
        if (p.contains(key)) {
            return p.getBoolean(key, true);
        }
        if (p.contains("sort_a_global")) {
            return p.getBoolean("sort_a_global", true);
        }
        return p.getBoolean("sort_a___HOME__", true);
    }
    public void setSort(String scopeKey, int m, boolean asc) {
        String norm = normalizeSortScope(scopeKey);
        p.edit().putInt("sort_m_" + norm, m).putBoolean("sort_a_" + norm, asc).apply();
    }
    public float getDefaultSpeed() { return p.getFloat("def_speed", 1.0f); }
    public void setDefaultSpeed(float s) { p.edit().putFloat("def_speed", s).apply(); }
    public static final int RESUME_ASK = 0;
    public static final int RESUME_ALWAYS = 1;
    public static final int RESUME_START_OVER = 2;
    public int getResumeBehavior() {
        if (p.contains("resume_behavior_v2")) {
            return Math.max(0, Math.min(2, p.getInt("resume_behavior_v2", RESUME_ALWAYS)));
        }
        return p.getBoolean("resume_play", true) ? RESUME_ALWAYS : RESUME_START_OVER;
    }
    public void setResumeBehavior(int mode) {
        int clamped = Math.max(0, Math.min(2, mode));
        p.edit()
                .putInt("resume_behavior_v2", clamped)
                .putBoolean("resume_play", clamped != RESUME_START_OVER)
                .apply();
    }
    public boolean isResumeEnabled() { return getResumeBehavior() != RESUME_START_OVER; }
    public boolean isAutoNext() { return p.getBoolean("auto_next", true); }
    public int getSeekSec() { return p.getInt("seek_sec", 10); }
    public int getSwipeSeekSpanSec() { return p.getInt("swipe_span_sec", 180); }
    public int getAutoHideMs() { return p.getInt("autohide_ms", 4000); }
    public int getDecoderMode() { return p.getInt("decoder_mode", MediaProbeHelper.DECODER_HW); }
    public void setDecoderMode(int d) { p.edit().putInt("decoder_mode", d).apply(); }
    public boolean isBgAudioDefault() { return p.getBoolean("bg_audio", false); }
    public boolean isAudioFocus() { return p.getBoolean("audio_focus", true); }
    public void setAudioFocus(boolean v) { p.edit().putBoolean("audio_focus", v).apply(); }
    public boolean isStereoMono() { return p.getBoolean("mono_audio", false); }
    public boolean isSubAutoLoad() { return p.getBoolean("sub_auto", true); }
    public int getSubSize() { return p.getInt("sub_size", 20); }
    public String getSubEncoding() { return p.getString("sub_enc", "UTF-8"); }
    public int getSubFont() { return p.getInt("sub_font", 0); } // 0=Roboto, 1=Outfit, 2=Plus Jakarta, 3=Sans
    public void setSubFont(int fontIdx) { p.edit().putInt("sub_font", Math.max(0, Math.min(3, fontIdx))).apply(); }
    public boolean isGestureTap() { return p.getBoolean("g_tap", true); }
    public boolean isGestureDblTap() { return p.getBoolean("g_dbl", true); }
    public boolean isGestureSwipeSeek() { return p.getBoolean("g_seek", true); }
    public boolean isGestureBright() { return p.getBoolean("g_bright", true); }
    public boolean isGestureVol() { return p.getBoolean("g_vol", true); }
    public boolean isGesturePinch() { return p.getBoolean("g_pinch", true); }
    public boolean isGestureLongPress() { return p.getBoolean("g_long", true); }
    public boolean isGridView() { return p.getBoolean("grid_view", false); }
    public void setGridView(boolean g) { p.edit().putBoolean("grid_view", g).apply(); }
    public boolean isShowHidden() { return p.getBoolean("show_hidden", false); }
    public void setShowHidden(boolean v) { p.edit().putBoolean("show_hidden", v).apply(); }
    public boolean isShowExt() { return p.getBoolean("show_ext", true); }
    public int getAccentIndex() {
        int idx = p.getInt("accent_idx_v2", 0);
        return (idx >= 0 && idx < ACCENT_COLORS.length) ? idx : 0;
    }
    public void setAccentIndex(int idx) {
        int clamped = (idx >= 0 && idx < ACCENT_COLORS.length) ? idx : 0;
        p.edit().putInt("accent_idx_v2", clamped).apply();
    }
    public String getAccentName() { return ACCENT_NAMES[getAccentIndex()]; }
    public int getAccentColor() { return ACCENT_COLORS[getAccentIndex()]; }
    public int getAccentSoftColor() { return ACCENT_SOFT_COLORS[getAccentIndex()]; }
    public boolean isShowResumeFab() { return p.getBoolean("show_resume_fab", true); }
    public boolean isShowVideoBadges() { return p.getBoolean("show_video_badges", true); }
    public int getGridColumns() { return p.getInt("grid_cols", 2); }
    public boolean isShowRemainingTime() { return p.getBoolean("show_rem_time", true); }
    public void setShowRemainingTime(boolean v) { p.edit().putBoolean("show_rem_time", v).apply(); }
    public boolean isShowPlayerClock() { return p.getBoolean("show_player_clock", true); }

    // --- Audio Output & Reliability ---
    // 0 = Auto (AudioTrack + OpenSL ES), 1 = OpenSL ES, 2 = AudioTrack Direct
    public int getAudioOutputMode() { return p.getInt("audio_output_mode", 0); }
    public void setAudioOutputMode(int m) { p.edit().putInt("audio_output_mode", m).apply(); }
    // 0 = Low Latency (50 ms), 1 = Ultra-Low (30 ms), 2 = Balanced (150 ms)
    public int getAudioBufferMode() { return p.getInt("audio_buffer_mode", 2); }
    public void setAudioBufferMode(int m) { p.edit().putInt("audio_buffer_mode", Math.max(0, Math.min(2, m))).apply(); }
    // 0 = Auto (RAM-aware), 1 = Compact (16 MB), 2 = Balanced / Neo-x (40 MB), 3 = Large (64 MB)
    public int getCacheProfileMode() { return Math.max(0, Math.min(3, p.getInt("cache_profile_mode", MpvPlaybackConfig.CACHE_PROFILE_AUTO))); }
    public void setCacheProfileMode(int m) { p.edit().putInt("cache_profile_mode", Math.max(0, Math.min(3, m))).apply(); }
    public boolean isHdrToneMappingEnabled() { return p.getBoolean("hdr_tone_mapping", false); }
    public void setHdrToneMappingEnabled(boolean v) { p.edit().putBoolean("hdr_tone_mapping", v).apply(); }
    public boolean isStartupFadeEnabled() { return p.getBoolean("startup_fade_in_v2", false); }
    public void setStartupFadeEnabled(boolean v) { p.edit().putBoolean("startup_fade_in_v2", v).apply(); }
    public int getStartupFadeMs() { return p.getInt("startup_fade_ms", 160); }
    public void setStartupFadeMs(int ms) { p.edit().putInt("startup_fade_ms", Math.max(80, Math.min(800, ms))).apply(); }
    public boolean isPauseOnNoisy() { return p.getBoolean("pause_on_noisy", true); }
    public boolean isPitchPreserveSpeed() { return p.getBoolean("pitch_preserve", true); }
    public float getLongPressSpeed() { return p.getFloat("long_press_speed", 2.0f); }
    public boolean isIncludeAudioFiles() { return false; }
    public boolean isAutoHwToSwFallback() { return p.getBoolean("auto_hw_sw_fallback", true); }
    public String getPreferredAudioLang() { return p.getString("pref_audio_lang", "en"); }
    public void setPreferredAudioLang(String l) { p.edit().putString("pref_audio_lang", l == null ? "" : l).apply(); }
    public String getPreferredSubLang() { return p.getString("pref_sub_lang", "en"); }
    public void setPreferredSubLang(String l) { p.edit().putString("pref_sub_lang", l == null ? "" : l).apply(); }
    public int getMaxVolumeLimit() { return Math.max(100, Math.min(200, p.getInt("max_vol_limit_v3", 100))); }
    public void setMaxVolumeLimit(int v) {
        int clamped = Math.max(100, Math.min(200, v));
        SharedPreferences.Editor ed = p.edit().putInt("max_vol_limit_v3", clamped);
        if (getDefaultVolumeBoost() > clamped) {
            ed.putInt("default_vol_boost_v2", clamped);
        }
        ed.apply();
    }
    public int getDefaultVolumeBoost() {
        return Math.min(getMaxVolumeLimit(), Math.max(100, p.getInt("default_vol_boost_v2", 100)));
    }
    public void setDefaultVolumeBoost(int v) {
        int clamped = Math.max(100, Math.min(getMaxVolumeLimit(), v));
        p.edit().putInt("default_vol_boost_v2", clamped).apply();
    }

    // --- Equalizer ---
    public int getEqPresetIndex() { return p.getInt("eq_preset_idx", 0); }
    public void setEqPresetIndex(int idx) { p.edit().putInt("eq_preset_idx", idx).apply(); }
    public float getEqPreAmp() { return p.getFloat("eq_preamp", 12f); }
    public void setEqPreAmp(float preAmp) { p.edit().putFloat("eq_preamp", preAmp).apply(); }
    public float[] getEqBandAmps(int bandCount) {
        float[] out = new float[Math.max(1, bandCount)];
        try {
            JSONArray arr = new JSONArray(p.getString("eq_custom_bands", "[]"));
            for (int i = 0; i < Math.min(out.length, arr.length()); i++) {
                out[i] = (float) arr.optDouble(i, 0.0);
            }
        } catch (Exception ignored) {}
        return out;
    }
    public void setEqBandAmps(float[] amps) {
        try {
            JSONArray arr = new JSONArray();
            if (amps != null) for (float f : amps) arr.put((double) f);
            p.edit().putString("eq_custom_bands", arr.toString()).apply();
        } catch (Exception ignored) {}
    }
    public ArrayList<String> getEqCustomPresetNames() {
        ArrayList<String> out = new ArrayList<>();
        try {
            JSONObject o = new JSONObject(p.getString("eq_saved_presets", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) out.add(it.next());
        } catch (Exception ignored) {}
        return out;
    }
    public void saveEqCustomPreset(String name, float preAmp, float[] bands) {
        if (name == null || name.trim().isEmpty()) return;
        try {
            JSONObject root = new JSONObject(p.getString("eq_saved_presets", "{}"));
            JSONObject item = new JSONObject();
            item.put("pre", preAmp);
            JSONArray arr = new JSONArray();
            if (bands != null) for (float b : bands) arr.put(b);
            item.put("bands", arr);
            root.put(name.trim(), item);
            p.edit().putString("eq_saved_presets", root.toString()).apply();
        } catch (Exception ignored) {}
    }
    public float[] loadEqCustomPresetBands(String name, int bandCount, float[] outPreAmp) {
        float[] bands = new float[Math.max(1, bandCount)];
        try {
            JSONObject root = new JSONObject(p.getString("eq_saved_presets", "{}"));
            JSONObject item = root.optJSONObject(name);
            if (item != null) {
                if (outPreAmp != null && outPreAmp.length > 0) outPreAmp[0] = (float) item.optDouble("pre", 12.0);
                JSONArray arr = item.optJSONArray("bands");
                if (arr != null) for (int i = 0; i < Math.min(bands.length, arr.length()); i++) bands[i] = (float) arr.optDouble(i, 0.0);
            }
        } catch (Exception ignored) {}
        return bands;
    }
    public void deleteEqCustomPreset(String name) {
        try {
            JSONObject root = new JSONObject(p.getString("eq_saved_presets", "{}"));
            root.remove(name);
            p.edit().putString("eq_saved_presets", root.toString()).apply();
        } catch (Exception ignored) {}
    }

    // --- Subtitle Appearance ---
    public int getSubColor() { return p.getInt("sub_color", 0xFFFFFF); }
    public void setSubColor(int rgb) { p.edit().putInt("sub_color", rgb).apply(); }
    public int getSubBgOpacity() { return p.getInt("sub_bg_opacity", 0); }
    public void setSubBgOpacity(int op) { p.edit().putInt("sub_bg_opacity", Math.max(0, Math.min(255, op))).apply(); }
    public int getSubOutlineThickness() { return p.getInt("sub_outline", 2); }
    public void setSubOutlineThickness(int t) { p.edit().putInt("sub_outline", Math.max(0, Math.min(4, t))).apply(); }
    public boolean isSubShadowEnabled() { return p.getBoolean("sub_shadow", true); }
    public void setSubShadowEnabled(boolean v) { p.edit().putBoolean("sub_shadow", v).apply(); }
    public boolean isSubBold() { return p.getBoolean("sub_bold", true); }
    public void setSubBold(boolean v) { p.edit().putBoolean("sub_bold", v).apply(); }
    public int getSubBottomMargin() { return p.getInt("sub_margin", 36); }
    public void setSubBottomMargin(int m) { p.edit().putInt("sub_margin", Math.max(0, Math.min(180, m))).apply(); }
    public int getSubHudLiftGap() { return p.getInt("sub_hud_lift_gap", 3); }
    public void setSubHudLiftGap(int g) { p.edit().putInt("sub_hud_lift_gap", Math.max(0, Math.min(30, g))).apply(); }
    public float getSubPosXNorm() { return p.getFloat("sub_pos_x_norm", 0.5f); }
    public float getSubPosYNorm() { return p.getFloat("sub_pos_y_norm", -1f); }
    public void setSubPosNorm(float xNorm, float yNorm) {
        p.edit().putFloat("sub_pos_x_norm", xNorm).putFloat("sub_pos_y_norm", yNorm).apply();
    }
    public void resetSubPosNorm() {
        p.edit().remove("sub_pos_x_norm").remove("sub_pos_y_norm").apply();
    }
    public void setSubSize(int sp) { p.edit().putInt("sub_size", Math.max(12, Math.min(56, sp))).apply(); }
    public boolean isSwAudioDecoder() { return p.getBoolean("sw_audio_decoder", false); }
    public void setSwAudioDecoder(boolean v) { p.edit().putBoolean("sw_audio_decoder", v).apply(); }
    public String getQuickToolsConfig() { return p.getString("quick_tools_cfg_v3", ""); }
    public void setQuickToolsConfig(String cfg) { p.edit().putString("quick_tools_cfg_v3", cfg == null ? "" : cfg).apply(); }

    // --- Per-Control HUD Scale & Offset Customization ---
    static final String[] HUD_CONTROL_IDS = {
            "top_title", "top_left", "top_right", "float_6",
            "seek_bar", "time_current", "time_total",
            "lock_btn", "aspect_btn", "resume_pill"
    };

    public float getPlayerUiScale() {
        return Math.max(0.75f, Math.min(1.35f, p.getFloat("player_ui_scale_v1", 1.0f)));
    }
    public void setPlayerUiScale(float scale) {
        p.edit().putFloat("player_ui_scale_v1", Math.max(0.75f, Math.min(1.35f, scale))).apply();
    }
    public float getControlScale(@Nullable String id) {
        if (id == null || id.isEmpty()) return 1.0f;
        String key = "hud_ctrl_scale_" + id;
        float fallback = p.contains("player_ui_scale_v1") ? getPlayerUiScale() : 1.0f;
        return Math.max(0.60f, Math.min(1.60f, p.getFloat(key, fallback)));
    }
    public int getControlOffsetX(@Nullable String id) {
        if (id == null || id.isEmpty()) return 0;
        return Math.max(-150, Math.min(150, p.getInt("hud_ctrl_x_" + id, 0)));
    }
    public int getControlOffsetY(@Nullable String id) {
        if (id == null || id.isEmpty()) return 0;
        return Math.max(-150, Math.min(150, p.getInt("hud_ctrl_y_" + id, 0)));
    }
    public void setControlTransform(@Nullable String id, float scale, int offXdp, int offYdp) {
        if (id == null || id.isEmpty()) return;
        p.edit()
                .putFloat("hud_ctrl_scale_" + id, Math.max(0.60f, Math.min(1.60f, scale)))
                .putInt("hud_ctrl_x_" + id, Math.max(-150, Math.min(150, offXdp)))
                .putInt("hud_ctrl_y_" + id, Math.max(-150, Math.min(150, offYdp)))
                .apply();
    }
    public void resetControlTransform(@Nullable String id) {
        if (id == null || id.isEmpty()) return;
        p.edit()
                .remove("hud_ctrl_scale_" + id)
                .remove("hud_ctrl_x_" + id)
                .remove("hud_ctrl_y_" + id)
                .apply();
    }
    public void resetAllControlTransforms() {
        SharedPreferences.Editor ed = p.edit().remove("player_ui_scale_v1");
        for (String id : HUD_CONTROL_IDS) {
            ed.remove("hud_ctrl_scale_" + id)
                    .remove("hud_ctrl_x_" + id)
                    .remove("hud_ctrl_y_" + id);
        }
        ed.apply();
    }

    // --- Video Adjustments & Deinterlace & Per-File Overrides ---
    public float getVideoBrightness() { return p.getFloat("vf_bright", 1.0f); }
    public float getVideoContrast() { return p.getFloat("vf_contrast", 1.0f); }
    public float getVideoSaturation() { return p.getFloat("vf_sat", 1.0f); }
    public float getVideoHue() { return p.getFloat("vf_hue", 0.0f); }
    public float getVideoGamma() { return p.getFloat("vf_gamma", 1.0f); }
    public int getDeinterlaceMode() { return p.getInt("vf_deinterlace", 0); } // 0 Off, 1 Auto, 2 On
    public void setVideoFilters(float bright, float contrast, float sat, float hue, float gamma, int deint) {
        p.edit().putFloat("vf_bright", bright)
                .putFloat("vf_contrast", contrast)
                .putFloat("vf_sat", sat)
                .putFloat("vf_hue", hue)
                .putFloat("vf_gamma", gamma)
                .putInt("vf_deinterlace", deint).apply();
    }
    public boolean isRememberBrightness() { return p.getBoolean("remember_brightness", true); }
    public void setRememberBrightness(boolean v) { p.edit().putBoolean("remember_brightness", v).apply(); }
    public float getSavedBrightness() { return p.getFloat("saved_player_brightness", -1f); }
    public void setSavedBrightness(float brightness) {
        if (brightness < 0f) {
            p.edit().remove("saved_player_brightness").apply();
        } else {
            float clamped = Math.max(0.01f, Math.min(1.0f, brightness));
            p.edit().putFloat("saved_player_brightness", clamped).apply();
        }
    }
    public boolean hasActiveVideoFilters() {
        return Math.abs(getVideoBrightness() - 1.0f) > 0.02f
                || Math.abs(getVideoContrast() - 1.0f) > 0.02f
                || Math.abs(getVideoSaturation() - 1.0f) > 0.02f
                || Math.abs(getVideoHue()) > 1.0f
                || Math.abs(getVideoGamma() - 1.0f) > 0.02f
                || getDeinterlaceMode() != 0;
    }
    public int getFileDecoderMode(String path) {
        if (path == null) return -1;
        Integer stored = repo.getFileDecoderMode(path);
        if (stored != null) return stored;
        return p.getInt("fdec_" + path.hashCode(), -1);
    }
    public void setFileDecoderMode(String path, int mode) {
        if (path == null) return;
        repo.setFileDecoderMode(path, mode);
    }

    // --- Privacy, Sleep, Library Filters ---
    public boolean isAppLockEnabled() { return p.getBoolean("app_lock_enabled", false); }
    public void setAppLockEnabled(boolean v) { p.edit().putBoolean("app_lock_enabled", v).apply(); }
    public boolean isVaultBiometricEnabled() { return p.getBoolean("vault_bio_enabled", false); }
    public void setVaultBiometricEnabled(boolean v) { p.edit().putBoolean("vault_bio_enabled", v).apply(); }
    public boolean isKidLockDefault() { return p.getBoolean("kid_lock_def", false); }
    public int getNightModeIntensity() { return Math.max(10, Math.min(85, p.getInt("night_mode_intensity", 40))); }
    public void setNightModeIntensity(int pct) {
        p.edit().putInt("night_mode_intensity", Math.max(10, Math.min(85, pct))).apply();
    }
    public int getSleepTimerAction() { return p.getInt("sleep_action", 0); } // 0 Pause, 1 Pause & Close
    public void setSleepTimerAction(int a) { p.edit().putInt("sleep_action", a).apply(); }
    public int getShortClipMaxSec() { return p.getInt("short_clip_sec", 60); }
    public int getLongClipMinMin() { return p.getInt("long_clip_min", 20); }

    public void savePosition(String path, long pos) {
        if (path == null) return;
        repo.savePosition(path, pos);
    }

    public long getPosition(String path) {
        if (path == null) return 0L;
        Long stored = repo.getPosition(path);
        if (stored != null) return stored;
        return p.getLong("pos_" + path.hashCode(), 0);
    }

    public String getSavedAudioTrackSpec(String path) {
        if (path == null) return null;
        String stored = repo.getSavedAudioTrackSpec(path);
        if (stored != null) return stored;
        return p.getString("aud_trk_" + path.hashCode(), null);
    }

    public void saveAudioTrackSpec(String path, String spec) {
        if (path == null) return;
        repo.saveAudioTrackSpec(path, spec);
    }

    public String getSavedSubTrackSpec(String path) {
        if (path == null) return null;
        String stored = repo.getSavedSubTrackSpec(path);
        if (stored != null) return stored;
        return p.getString("sub_trk_" + path.hashCode(), null);
    }

    public void saveSubTrackSpec(String path, String spec) {
        if (path == null) return;
        repo.saveSubTrackSpec(path, spec);
    }

    public boolean isInitialScanDone() {
        return p.getBoolean("initial_scan_done", false);
    }

    public void setInitialScanDone(boolean done) {
        p.edit().putBoolean("initial_scan_done", done).apply();
    }

    public void markWatched(String path) {
        if (path == null) return;
        repo.markWatched(path);
    }

    public Set<String> getWatchedSnapshot() {
        if (repo.isHydrated()) return repo.getWatchedSnapshot();
        Set<String> s = p.getStringSet("watched", null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }

    public boolean isWatched(String path) {
        if (path == null) return false;
        Boolean w = repo.isWatched(path);
        if (w != null) return w;
        Set<String> s = p.getStringSet("watched", null);
        return s != null && s.contains(path);
    }

    public void setCompleted(String path, boolean completed) {
        if (path == null) return;
        repo.setCompleted(path, completed);
    }

    public boolean isCompleted(String path) {
        if (path == null) return false;
        Boolean c = repo.isCompleted(path);
        if (c != null) return c;
        Set<String> s = p.getStringSet("completed_paths", null);
        return s != null && s.contains(path);
    }

    public Set<String> getCompletedSnapshot() {
        if (repo.isHydrated()) return repo.getCompletedSnapshot();
        Set<String> s = p.getStringSet("completed_paths", null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }

    public void saveLastPlayedEpoch(String path, long epochMs) {
        if (path == null) return;
        repo.saveLastPlayedEpoch(path, epochMs);
    }

    public long getLastPlayedEpoch(String path) {
        if (path == null) return 0L;
        Long lp = repo.getLastPlayedEpoch(path);
        if (lp != null) return lp;
        return p.getLong("lp_" + path.hashCode(), 0L);
    }

    // --- Bookmarks ---
    public boolean isRepoHydrated() {
        return repo.isHydrated();
    }

    public void addRepoHydrationListener(Runnable listener) {
        if (listener != null) repo.addHydrationListener(listener);
    }

    public void removeRepoHydrationListener(Runnable listener) {
        if (listener != null) repo.removeHydrationListener(listener);
    }

    public ArrayList<BookmarkItem> getBookmarks(String path) {
        if (path == null) return new ArrayList<>();
        ArrayList<BookmarkItem> fromRepo = repo.getBookmarks(path);
        if (!fromRepo.isEmpty() || repo.isHydrated()) return fromRepo;
        return parseBookmarksJson(p.getString("bm_" + path.hashCode(), "[]"));
    }

    public void addBookmark(String path, long posMs, String label) {
        if (path == null) return;
        repo.addBookmark(path, posMs, label);
    }

    public void updateBookmarkLabel(String path, int idx, String label) {
        if (path == null) return;
        repo.updateBookmarkLabel(path, idx, label);
    }

    public void removeBookmark(String path, int idx) {
        if (path == null) return;
        repo.removeBookmark(path, idx);
    }

    static ArrayList<BookmarkItem> parseBookmarksJson(String raw) {
        ArrayList<BookmarkItem> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        try {
            int i = 0;
            int n = raw.length();
            while (i < n) {
                int objStart = raw.indexOf('{', i);
                if (objStart < 0) break;
                int objEnd = findMatchingBrace(raw, objStart);
                if (objEnd < 0) break;
                String obj = raw.substring(objStart + 1, objEnd);
                long pos = extractJsonLong(obj, "pos", 0L);
                String lbl = extractJsonString(obj, "lbl", "Bookmark");
                long at = extractJsonLong(obj, "at", 0L);
                out.add(new BookmarkItem(pos, lbl, at));
                i = objEnd + 1;
            }
        } catch (Exception ignored) {}
        return out;
    }

    static String serializeBookmarksJson(java.util.List<BookmarkItem> list) {
        StringBuilder sb = new StringBuilder("[");
        if (list != null) {
            boolean first = true;
            for (BookmarkItem b : list) {
                if (!first) sb.append(',');
                first = false;
                sb.append("{\"pos\":").append(b.positionMs)
                        .append(",\"lbl\":\"").append(escapeJsonString(b.label))
                        .append("\",\"at\":").append(b.createdAt).append('}');
            }
        }
        sb.append(']');
        return sb.toString();
    }

    private static int findMatchingBrace(String s, int openIdx) {
        boolean inQuotes = false;
        boolean escaped = false;
        for (int i = openIdx + 1; i < s.length(); i++) {
            char c = s.charAt(i);
            if (escaped) { escaped = false; continue; }
            if (c == '\\' && inQuotes) { escaped = true; continue; }
            if (c == '"') { inQuotes = !inQuotes; continue; }
            if (c == '}' && !inQuotes) return i;
        }
        return -1;
    }

    private static long extractJsonLong(String obj, String key, long def) {
        String pat = "\"" + key + "\"";
        int idx = obj.indexOf(pat);
        if (idx < 0) return def;
        int colon = obj.indexOf(':', idx + pat.length());
        if (colon < 0) return def;
        int start = colon + 1;
        while (start < obj.length() && Character.isWhitespace(obj.charAt(start))) start++;
        int end = start;
        while (end < obj.length() && (Character.isDigit(obj.charAt(end)) || obj.charAt(end) == '-')) end++;
        if (end <= start) return def;
        try { return Long.parseLong(obj.substring(start, end)); }
        catch (Exception e) { return def; }
    }

    private static String extractJsonString(String obj, String key, String def) {
        String pat = "\"" + key + "\"";
        int idx = obj.indexOf(pat);
        if (idx < 0) return def;
        int colon = obj.indexOf(':', idx + pat.length());
        if (colon < 0) return def;
        int q1 = obj.indexOf('"', colon + 1);
        if (q1 < 0) return def;
        StringBuilder sb = new StringBuilder();
        boolean esc = false;
        for (int i = q1 + 1; i < obj.length(); i++) {
            char c = obj.charAt(i);
            if (esc) {
                if (c == 'n') sb.append('\n');
                else if (c == 'r') sb.append('\r');
                else if (c == 't') sb.append('\t');
                else sb.append(c);
                esc = false;
            } else if (c == '\\') {
                esc = true;
            } else if (c == '"') {
                return sb.toString();
            } else {
                sb.append(c);
            }
        }
        return def;
    }

    private static String escapeJsonString(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\') sb.append("\\\\");
            else if (c == '"') sb.append("\\\"");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else sb.append(c);
        }
        return sb.toString();
    }

    // --- SAF Custom Folders ---
    public ArrayList<CustomFolderEntry> getSafFolders() {
        ArrayList<CustomFolderEntry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(p.getString("saf_folders", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String u = o.optString("uri", "");
                String n = o.optString("name", "Folder");
                if (!u.isEmpty()) out.add(new CustomFolderEntry(u, n));
            }
        } catch (Exception ignored) {}
        return out;
    }

    public void addSafFolder(String treeUri, String displayName) {
        if (treeUri == null || treeUri.isEmpty()) return;
        ArrayList<CustomFolderEntry> list = getSafFolders();
        for (CustomFolderEntry e : list) if (treeUri.equals(e.treeUri)) return;
        list.add(new CustomFolderEntry(treeUri, displayName == null || displayName.isEmpty() ? "Custom Folder" : displayName));
        saveSafFolders(list);
    }

    public void removeSafFolder(String treeUri) {
        ArrayList<CustomFolderEntry> list = getSafFolders();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (treeUri.equals(list.get(i).treeUri)) list.remove(i);
        }
        saveSafFolders(list);
    }

    private void saveSafFolders(ArrayList<CustomFolderEntry> list) {
        JSONArray arr = new JSONArray();
        for (CustomFolderEntry e : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("uri", e.treeUri);
                o.put("name", e.displayName);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        p.edit().putString("saf_folders", arr.toString()).apply();
    }

    public Set<String> getFavorites() {
        Set<String> s = p.getStringSet("favs", null);
        return s == null ? new HashSet<>() : new HashSet<>(s);
    }

    public void toggleFavorite(String path) {
        Set<String> s = getFavorites();
        if (s.contains(path)) s.remove(path); else s.add(path);
        p.edit().putStringSet("favs", s).apply();
    }

    public boolean isFavorite(String path) {
        if (path == null) return false;
        Set<String> s = p.getStringSet("favs", null);
        return s != null && s.contains(path);
    }

    public Set<String> getExcludedFolders() {
        return new HashSet<>(p.getStringSet("excluded", new HashSet<>()));
    }

    public boolean isFolderExcluded(String name) {
        return name != null && getExcludedFolders().contains(name);
    }

    public void excludeFolder(String name) {
        Set<String> s = getExcludedFolders();
        s.add(name);
        p.edit().putStringSet("excluded", s).apply();
    }

    public void clearExcludedFolders() {
        p.edit().remove("excluded").apply();
    }

    public void addToPlaylist(String name, ArrayList<VideoItem> items) {
        try {
            JSONObject obj = new JSONObject(p.getString("playlists", "{}"));
            JSONArray arr = obj.optJSONArray(name);
            if (arr == null) arr = new JSONArray();
            HashSet<String> existing = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) existing.add(arr.getString(i));
            for (VideoItem v : items) {
                if (v.path != null && !existing.contains(v.path)) {
                    arr.put(v.path);
                    existing.add(v.path);
                }
            }
            obj.put(name, arr);
            p.edit().putString("playlists", obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    public void deletePlaylist(String name) {
        try {
            JSONObject obj = new JSONObject(p.getString("playlists", "{}"));
            obj.remove(name);
            p.edit().putString("playlists", obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    public void removeFromPlaylist(String name, String path) {
        try {
            JSONObject obj = new JSONObject(p.getString("playlists", "{}"));
            JSONArray arr = obj.optJSONArray(name);
            if (arr == null) return;
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                String val = arr.getString(i);
                if (!val.equals(path)) next.put(val);
            }
            obj.put(name, next);
            p.edit().putString("playlists", obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    public ArrayList<String> getPlaylistNames() {
        ArrayList<String> out = new ArrayList<>();
        try {
            JSONObject o = new JSONObject(p.getString("playlists", "{}"));
            Iterator<String> it = o.keys();
            while (it.hasNext()) out.add(it.next());
        } catch (Exception ignored) {}
        return out;
    }

    public ArrayList<String> getPlaylistPaths(String name) {
        ArrayList<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONObject(p.getString("playlists", "{}")).optJSONArray(name);
            if (a != null) for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (Exception ignored) {}
        return out;
    }

    public void addHistory(String path, String title) {
        if (path == null) return;
        p.edit().putString("last_title", title).apply();
        repo.addHistory(path, title != null ? title : "");
    }

    public String getLastTitle() { return p.getString("last_title", "Resume"); }

    public String[] getHistoryPaths() {
        String[] fromRepo = repo.getHistoryPaths();
        if (fromRepo.length > 0 || repo.isHydrated()) return fromRepo;
        String cur = p.getString("history", "");
        return cur.isEmpty() ? new String[0] : cur.split("\\|\\|");
    }

    public void setFolderLastVideo(String folderName, String path) {
        if (folderName == null || folderName.isEmpty() || path == null || path.isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(p.getString("folder_last_video", "{}"));
            obj.put(folderName, path);
            p.edit().putString("folder_last_video", obj.toString()).apply();
        } catch (Exception ignored) {}
    }

    public String getFolderLastVideo(String folderName) {
        if (folderName == null || folderName.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(p.getString("folder_last_video", "{}"));
            String val = obj.optString(folderName, "");
            return val.isEmpty() ? null : val;
        } catch (Exception ignored) {
            return null;
        }
    }

    public VideoItem resolveResumeTarget(FolderItem openFolder, java.util.List<VideoItem> allVideos) {
        String folderPath = openFolder != null ? getFolderLastVideo(openFolder.name) : null;
        return resolveResumeTarget(openFolder, folderPath, getHistoryPaths(), allVideos);
    }

    static VideoItem resolveResumeTarget(
            FolderItem openFolder,
            String folderLastPath,
            String[] historyPaths,
            java.util.List<VideoItem> allVideos) {
        if (openFolder != null) {
            if (folderLastPath != null) {
                for (VideoItem v : openFolder.videos) {
                    if (folderLastPath.equals(v.path)) return v;
                }
            }
            if (historyPaths != null) {
                for (String hp : historyPaths) {
                    for (VideoItem v : openFolder.videos) {
                        if (hp != null && hp.equals(v.path)) return v;
                    }
                }
            }
            return null;
        }
        if (allVideos == null || historyPaths == null) return null;
        for (String hp : historyPaths) {
            for (VideoItem v : allVideos) {
                if (hp != null && hp.equals(v.path)) return v;
            }
        }
        return null;
    }

    public static long computeResumeBackstepMs(long savedMs, long durationMs) {
        if (savedMs <= 3000L) return 0L;
        if (durationMs > 0L && savedMs >= durationMs - 2000L) return 0L;
        return savedMs > 5000L ? Math.max(0L, savedMs - 5000L) : savedMs;
    }

    public void migrateVideoMetadata(String oldPath, String newPath) {
        if (oldPath == null || newPath == null || oldPath.equals(newPath)) return;
        repo.migrateVideoPath(oldPath, newPath);
        try {
            // Migrate playlists JSON
            String rawPl = p.getString("playlists", "{}");
            JSONObject plObj = new JSONObject(rawPl);
            boolean plChanged = false;
            Iterator<String> keys = plObj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONArray arr = plObj.optJSONArray(k);
                if (arr == null) continue;
                boolean arrChanged = false;
                for (int i = 0; i < arr.length(); i++) {
                    if (oldPath.equals(arr.optString(i))) {
                        arr.put(i, newPath);
                        arrChanged = true;
                    }
                }
                if (arrChanged) plChanged = true;
            }
            SharedPreferences.Editor ed = p.edit();
            if (plChanged) ed.putString("playlists", plObj.toString());

            // Migrate folder_last_video JSON
            String rawFlv = p.getString("folder_last_video", "{}");
            JSONObject flvObj = new JSONObject(rawFlv);
            boolean flvChanged = false;
            Iterator<String> flvKeys = flvObj.keys();
            while (flvKeys.hasNext()) {
                String fk = flvKeys.next();
                if (oldPath.equals(flvObj.optString(fk))) {
                    flvObj.put(fk, newPath);
                    flvChanged = true;
                }
            }
            if (flvChanged) ed.putString("folder_last_video", flvObj.toString());

            Set<String> favs = p.getStringSet("favs", null);
            if (favs != null && favs.contains(oldPath)) {
                HashSet<String> nextFavs = new HashSet<>(favs);
                nextFavs.remove(oldPath);
                nextFavs.add(newPath);
                ed.putStringSet("favs", nextFavs);
            }
            Set<String> watched = p.getStringSet("watched", null);
            if (watched != null && watched.contains(oldPath)) {
                HashSet<String> nextW = new HashSet<>(watched);
                nextW.remove(oldPath);
                nextW.add(newPath);
                ed.putStringSet("watched", nextW);
            }
            Set<String> completed = p.getStringSet("completed_paths", null);
            if (completed != null && completed.contains(oldPath)) {
                HashSet<String> nextC = new HashSet<>(completed);
                nextC.remove(oldPath);
                nextC.add(newPath);
                ed.putStringSet("completed_paths", nextC);
            }
            ed.apply();
        } catch (Exception ignored) {}
    }

    public void clearVideoLegacyKeys(String path) {
        if (path == null) return;
        int hash = path.hashCode();
        p.edit()
                .remove("pos_" + hash)
                .remove("lp_" + hash)
                .remove("aud_trk_" + hash)
                .remove("sub_trk_" + hash)
                .remove("fdec_" + hash)
                .apply();
    }

    public int getHomeViewMode() {
        return p.getInt("home_view_mode", 0) == 1 ? 1 : 0; // 0 = All Folders, 1 = All Videos
    }

    public void setHomeViewMode(int mode) {
        p.edit().putInt("home_view_mode", mode == 1 ? 1 : 0).apply();
    }

    public String getLastCrash() { return p.getString("last_crash", "No crashes recorded"); }

    public void clearLastCrash() {
        p.edit().remove("last_crash").apply();
    }

    public void clearWatchHistory() {
        p.edit().remove("history").apply();
        try {
            repo.clearHistoryOnly();
        } catch (Exception ignored) {}
    }

    public synchronized void recordPlaybackError(String entry) {
        if (entry == null || entry.trim().isEmpty()) return;
        try {
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            String line = "[" + ts + "] " + entry.trim();
            String existing = p.getString("playback_error_log", "");
            ArrayList<String> lines = new ArrayList<>();
            lines.add(line);
            if (existing != null && !existing.isEmpty()) {
                String[] parts = existing.split("\n");
                for (int i = 0; i < parts.length && lines.size() < 12; i++) {
                    String s = parts[i].trim();
                    if (!s.isEmpty()) lines.add(s);
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                if (i > 0) sb.append('\n');
                sb.append(lines.get(i));
            }
            p.edit().putString("playback_error_log", sb.toString()).apply();
        } catch (Exception ignored) {}
    }

    public String getPlaybackErrorLog() {
        String log = p.getString("playback_error_log", "");
        return (log == null || log.trim().isEmpty()) ? "No playback errors recorded" : log;
    }

    public void clearPlaybackErrorLog() {
        p.edit().remove("playback_error_log").apply();
    }

    public void resetAll() {
        // Reset only Settings preferences back to defaults; preserve Favorites, Playlists,
        // Playback History, Bookmarks, SAF folders, Hidden folders, and Private Vault.
        SharedPreferences.Editor ed = p.edit();
        String[] settingsKeys = {
                "bg_audio", "auto_next", "seek_sec", "resume_behavior_v2", "resume_play",
                "def_speed", "pitch_preserve", "theme_dark_v3", "theme_mode", "accent_idx_v2",
                "orient_mode", "show_resume_fab", "show_video_badges", "show_rem_time",
                "show_player_clock", "sub_auto", "pref_sub_lang", "sub_font", "sub_size",
                "sub_color", "sub_bg_opacity", "sub_outline", "sub_shadow", "sub_bold",
                "sub_enc", "sub_margin", "sub_hud_lift_gap", "sub_pos_x_norm", "sub_pos_y_norm",
                "decoder_mode", "auto_hw_sw_fallback", "audio_output_mode", "audio_buffer_mode",
                "cache_profile_mode", "hdr_tone_mapping", "startup_fade_in_v2",
                "startup_fade_ms", "max_vol_limit_v3", "default_vol_boost_v2", "pref_audio_lang",
                "pause_on_noisy", "audio_focus", "mono_audio", "sleep_action", "swipe_span_sec",
                "autohide_ms", "vol_side", "bright_side", "v_sens", "pinch_sens",
                "long_press_speed", "g_tap", "g_dbl", "g_seek", "g_bright", "g_vol",
                "g_pinch", "g_long", "kid_lock_def", "short_clip_sec", "long_clip_min",
                "show_hidden", "show_ext",
                "sw_audio_decoder", "quick_tools_cfg_v3", "player_ui_scale_v1",
                "vf_bright", "vf_contrast", "vf_sat", "vf_hue", "vf_gamma", "vf_deinterlace",
                "eq_preset_idx", "eq_preamp", "eq_custom_bands", "eq_saved_presets",
                "grid_view", "grid_cols", "remember_brightness", "saved_player_brightness",
                "night_mode_intensity"
        };
        for (String key : settingsKeys) {
            ed.remove(key);
        }
        for (String id : HUD_CONTROL_IDS) {
            ed.remove("hud_ctrl_scale_" + id)
                    .remove("hud_ctrl_x_" + id)
                    .remove("hud_ctrl_y_" + id);
        }
        ed.apply();
    }
}
