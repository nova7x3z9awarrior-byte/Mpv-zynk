package com.nexaplay.video;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

public class NexaPlaybackService extends Service {

    private static final String CHANNEL_ID = "nexa_playback_channel";
    private static final int NOTIFICATION_ID = 4102;

    public static final String ACTION_UPDATE = "com.nexaplay.video.BG_UPDATE";
    public static final String ACTION_PLAY_PAUSE = "com.nexaplay.video.BG_PLAY_PAUSE";
    public static final String ACTION_PREV = "com.nexaplay.video.BG_PREV";
    public static final String ACTION_NEXT = "com.nexaplay.video.BG_NEXT";
    public static final String ACTION_CLOSE = "com.nexaplay.video.BG_CLOSE";

    public static void startOrUpdate(Context context) {
        if (context == null) return;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        Intent intent = new Intent(context.getApplicationContext(), NexaPlaybackService.class);
        intent.setAction(ACTION_UPDATE);
        try {
            ContextCompat.startForegroundService(context.getApplicationContext(), intent);
            holder.bgServiceActive = true;
        } catch (Exception ignored) {
            holder.bgServiceActive = false;
        }
    }

    public static void updateIfRunning(Context context) {
        if (context == null || !NexaPlaybackEngineHolder.get().bgServiceActive) return;
        startOrUpdate(context);
    }

    public static void stopService(Context context) {
        if (context == null) return;
        NexaPlaybackEngineHolder.get().bgServiceActive = false;
        try {
            context.getApplicationContext().stopService(new Intent(context.getApplicationContext(), NexaPlaybackService.class));
        } catch (Exception ignored) {}
    }

    private boolean noisyReceiverRegistered = false;
    private final BroadcastReceiver noisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || !AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) return;
            NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
            if (holder.attachedCallbacks != null && holder.activityInForeground) return;
            if (new PrefsManager(context.getApplicationContext()).isPauseOnNoisy()) {
                holder.pauseForNoisyAudio(context.getApplicationContext());
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        ensureNotificationChannel();
        if (!noisyReceiverRegistered) {
            try {
                ContextCompat.registerReceiver(
                        this,
                        noisyReceiver,
                        new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                        ContextCompat.RECEIVER_NOT_EXPORTED);
                noisyReceiverRegistered = true;
            } catch (Exception ignored) {}
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_UPDATE;
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();

        if (ACTION_CLOSE.equals(action)) {
            holder.bgServiceActive = false;
            promoteAndStopForeground(holder);
            holder.handleCloseFromService(this);
            return START_NOT_STICKY;
        }
        if (!holder.hasActiveSession) {
            holder.bgServiceActive = false;
            promoteAndStopForeground(holder);
            return START_NOT_STICKY;
        }
        holder.setHeadlessMode(this, holder.attachedCallbacks == null || !holder.activityInForeground);

        Boolean overridePlaying = null;
        if (ACTION_PLAY_PAUSE.equals(action)) {
            boolean currentlyPlaying = holder.hasActiveSession && holder.mpvInitialized && !holder.isPausedByUser && !holder.isEnded;
            overridePlaying = !currentlyPlaying;
            holder.handlePlayPauseFromService(this);
        } else if (ACTION_PREV.equals(action)) {
            holder.handlePrevFromService(this);
        } else if (ACTION_NEXT.equals(action)) {
            holder.handleNextFromService(this);
        }

        Notification notif = buildNotification(holder, overridePlaying);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
            holder.bgServiceActive = true;
        } catch (Exception ignored) {
            holder.bgServiceActive = false;
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private void promoteAndStopForeground(NexaPlaybackEngineHolder holder) {
        try {
            Notification notif = buildNotification(holder, Boolean.FALSE);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notif);
            }
        } catch (Exception ignored) {}
        stopForegroundCompat();
        stopSelf();
    }

    private void stopForegroundCompat() {
        stopForeground(STOP_FOREGROUND_REMOVE);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (noisyReceiverRegistered) {
            try { unregisterReceiver(noisyReceiver); } catch (Exception ignored) {}
            noisyReceiverRegistered = false;
        }
        NexaPlaybackEngineHolder.get().bgServiceActive = false;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        NexaPlaybackEngineHolder holder = NexaPlaybackEngineHolder.get();
        if (!holder.isPlaybackRunning()) {
            stopForegroundCompat();
            stopSelf();
            holder.stopAndReleaseAll(this);
        }
        super.onTaskRemoved(rootIntent);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "Background Playback", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Controls for background video and audio playback");
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(NexaPlaybackEngineHolder holder, @Nullable Boolean overridePlaying) {
        Intent openPlayer = new Intent(this, PlayerActivity.class);
        openPlayer.putExtra("reattach_bg_session", true);
        openPlayer.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 10, openPlayer, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        boolean playing = overridePlaying != null
                ? overridePlaying
                : (holder.hasActiveSession && holder.mpvInitialized && !holder.isPausedByUser && !holder.isEnded);
        String rawTitle = holder.activeTitle != null && !holder.activeTitle.isEmpty()
                ? holder.activeTitle : getString(R.string.app_name);
        String title = holder.activeIsVaultItem ? "Private Video" : rawTitle;
        String subtitle = playing ? "Playing in background" : "Paused";
        if (holder.activeIsVaultItem) {
            subtitle = subtitle + " \u2022 Private Vault";
        } else if (holder.activeFolderName != null && !holder.activeFolderName.isEmpty()) {
            subtitle = subtitle + " \u2022 " + holder.activeFolderName;
        }

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);

        builder.setSmallIcon(R.drawable.ic_play)
                .setContentTitle(title)
                .setContentText(subtitle)
                .setContentIntent(contentIntent)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(holder.activeIsVaultItem ? Notification.VISIBILITY_SECRET : Notification.VISIBILITY_PUBLIC)
                .addAction(makeNotificationAction(R.drawable.ic_prev, "Previous", ACTION_PREV, 1))
                .addAction(makeNotificationAction(playing ? R.drawable.ic_pause : R.drawable.ic_play,
                        playing ? "Pause" : "Play", ACTION_PLAY_PAUSE, 2))
                .addAction(makeNotificationAction(R.drawable.ic_next, "Next", ACTION_NEXT, 3))
                .addAction(makeNotificationAction(R.drawable.ic_close_x, "Close", ACTION_CLOSE, 4));

        Notification.MediaStyle mediaStyle = new Notification.MediaStyle()
                .setShowActionsInCompactView(0, 1, 2);
        if (holder.mediaSession != null) {
            mediaStyle.setMediaSession(holder.mediaSession.getSessionToken());
        }
        builder.setStyle(mediaStyle);
        return builder.build();
    }

    private Notification.Action makeNotificationAction(int iconRes, String title, String action, int reqCode) {
        return new Notification.Action.Builder(
                Icon.createWithResource(this, iconRes),
                title,
                makeServiceAction(action, reqCode)
        ).build();
    }

    private PendingIntent makeServiceAction(String action, int reqCode) {
        Intent i = new Intent(this, NexaPlaybackService.class);
        i.setAction(action);
        return PendingIntent.getService(
                this, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
