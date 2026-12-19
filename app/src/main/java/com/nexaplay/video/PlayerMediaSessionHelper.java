package com.nexaplay.video;

import android.app.PendingIntent;
import android.app.PictureInPictureParams;
import android.app.RemoteAction;
import android.content.Context;
import android.content.Intent;
import android.graphics.Rect;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.util.Rational;
import android.view.View;
import androidx.annotation.Nullable;
import java.util.ArrayList;

final class PlayerMediaSessionHelper {

    interface SessionActions {
        void onPlay();
        void onPause();
        void onSkipToNext();
        void onSkipToPrevious();
        void onFastForward();
        void onRewind();
        void onSeekTo(long pos);
    }

    private PlayerMediaSessionHelper() {}

    @Nullable
    static MediaSession createMediaSession(Context ctx, SessionActions actions) {
        try {
            MediaSession session = new MediaSession(ctx, "ZynkPlayerSession");
            session.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { actions.onPlay(); }
                @Override public void onPause() { actions.onPause(); }
                @Override public void onSkipToNext() { actions.onSkipToNext(); }
                @Override public void onSkipToPrevious() { actions.onSkipToPrevious(); }
                @Override public void onFastForward() { actions.onFastForward(); }
                @Override public void onRewind() { actions.onRewind(); }
                @Override public void onSeekTo(long pos) { actions.onSeekTo(pos); }
            });
            session.setActive(true);
            return session;
        } catch (Exception ignored) {
            return null;
        }
    }

    static void updateMediaSessionState(@Nullable MediaSession session, int state, long posMs, float speed) {
        if (session == null) return;
        try {
            PlaybackState ps = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                            | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND | PlaybackState.ACTION_SEEK_TO)
                    .setState(state, Math.max(0L, posMs), speed)
                    .build();
            session.setPlaybackState(ps);
        } catch (Exception ignored) {}
    }

    static MediaMetadata buildMediaMetadata(@Nullable VideoItem item, long totalLenMs) {
        String title = (item != null && item.isVaultItem) ? "Private Video"
                : (item != null && item.title != null ? item.title : "Media");
        String artist = (item != null && item.isVaultItem) ? "Private Vault"
                : (item != null && item.folderName != null ? item.folderName : "Zynk Player");
        long dur = Math.max(totalLenMs, item != null ? item.duration : 0L);
        return new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur)
                .build();
    }

    static void updateMediaSessionMetadata(@Nullable MediaSession session, @Nullable VideoItem item, long totalLenMs) {
        if (session == null || item == null) return;
        try {
            session.setMetadata(buildMediaMetadata(item, totalLenMs));
        } catch (Exception ignored) {}
    }

    @Nullable
    static PictureInPictureParams buildPipParams(
            Context ctx,
            @Nullable VideoItem cur,
            int exoVideoWidth,
            int exoVideoHeight,
            int videoRotationDeg,
            @Nullable View videoStageContainer,
            boolean playing,
            boolean autoEnterEnabled,
            String actionPipControl,
            String extraPipCmd,
            int cmdPrev,
            int cmdPlayPause,
            int cmdNext) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null;
        PictureInPictureParams.Builder builder = new PictureInPictureParams.Builder();
        int w = 16, h = 9;
        if (exoVideoWidth > 0 && exoVideoHeight > 0) {
            w = exoVideoWidth;
            h = exoVideoHeight;
        } else if (cur != null && cur.width > 0 && cur.height > 0) {
            w = cur.width;
            h = cur.height;
        }
        if (videoRotationDeg == 90 || videoRotationDeg == 270) {
            int tmp = w;
            w = h;
            h = tmp;
        }
        float ratio = w / (float) Math.max(1, h);
        if (ratio < 0.4184f) builder.setAspectRatio(new Rational(4184, 10000));
        else if (ratio > 2.39f) builder.setAspectRatio(new Rational(239, 100));
        else builder.setAspectRatio(new Rational(w, h));

        if (videoStageContainer != null && videoStageContainer.isLaidOut()) {
            Rect sourceRect = new Rect();
            videoStageContainer.getGlobalVisibleRect(sourceRect);
            if (!sourceRect.isEmpty()) builder.setSourceRectHint(sourceRect);
        }

        ArrayList<RemoteAction> actions = new ArrayList<>();
        actions.add(makePipAction(ctx, R.drawable.ic_prev, "Previous", actionPipControl, extraPipCmd, cmdPrev));
        actions.add(makePipAction(ctx, playing ? R.drawable.ic_pause : R.drawable.ic_play,
                playing ? "Pause" : "Play", actionPipControl, extraPipCmd, cmdPlayPause));
        actions.add(makePipAction(ctx, R.drawable.ic_next, "Next", actionPipControl, extraPipCmd, cmdNext));
        builder.setActions(actions);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setSeamlessResizeEnabled(true);
            builder.setAutoEnterEnabled(autoEnterEnabled);
        }
        return builder.build();
    }

    private static RemoteAction makePipAction(
            Context ctx, int iconRes, String title, String action, String extraCmd, int cmd) {
        Intent i = new Intent(action).setPackage(ctx.getPackageName());
        i.putExtra(extraCmd, cmd);
        PendingIntent pi = PendingIntent.getBroadcast(
                ctx, cmd, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new RemoteAction(Icon.createWithResource(ctx, iconRes), title, title, pi);
    }
}
