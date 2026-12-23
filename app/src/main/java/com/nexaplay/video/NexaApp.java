package com.nexaplay.video;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.PowerManager;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.io.PrintWriter;
import java.io.StringWriter;

public class NexaApp extends Application {
    private static int startedCount = 0;
    private static volatile long sessionGeneration = 0L;
    private static volatile boolean suppressNextBgLock = false;

    public static long getSessionGeneration() {
        return sessionGeneration;
    }

    public static void suppressNextBackgroundLock() {
        suppressNextBgLock = true;
    }

    public static void clearBackgroundLockSuppression() {
        suppressNextBgLock = false;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(new PrefsManager(this).getAppCompatNightMode());
        com.nexaplay.video.data.ZynkMediaRepository.getInstance(this).warmupAsync();
        NexaPlaybackEngineHolder.prewarmAssetsAsync(this);
        MainActivity.preloadLibraryCacheAsync(this);

        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {}

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
                startedCount++;
                // Clear any stale one-shot suppression once an activity resumes foreground
                if (startedCount == 1) {
                    suppressNextBgLock = false;
                }
            }

            @Override public void onActivityResumed(@NonNull Activity activity) {}
            @Override public void onActivityPaused(@NonNull Activity activity) {}

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
                if (activity.isChangingConfigurations()) {
                    startedCount = Math.max(0, startedCount - 1);
                    return;
                }
                startedCount = Math.max(0, startedCount - 1);
                boolean screenOff = false;
                try {
                    PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                    if (pm != null && !pm.isInteractive()) {
                        screenOff = true;
                    }
                } catch (Exception ignored) {}

                if (screenOff || startedCount == 0) {
                    if (!screenOff && suppressNextBgLock) {
                        suppressNextBgLock = false;
                    } else {
                        suppressNextBgLock = false;
                        sessionGeneration++;
                        MainActivity.lockAppSession();
                    }
                }
            }

            @Override public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {}
            @Override public void onActivityDestroyed(@NonNull Activity activity) {}
        });

        Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                StringWriter sw = new StringWriter();
                e.printStackTrace(new PrintWriter(sw));
                getSharedPreferences("nexa_cfg", MODE_PRIVATE).edit().putString("last_crash", sw.toString()).commit();
            } catch (Exception ignored) {}
            if (prev != null) prev.uncaughtException(t, e);
        });
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_BACKGROUND) {
            VideoAdapter.clearThumbnailMemoryCache();
        } else if (level >= TRIM_MEMORY_RUNNING_LOW || level >= TRIM_MEMORY_MODERATE) {
            VideoAdapter.trimThumbnailMemoryCache();
        }
    }
}
