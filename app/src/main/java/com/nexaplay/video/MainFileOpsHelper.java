package com.nexaplay.video;

import android.app.Activity;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.provider.MediaStore;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

final class MainFileOpsHelper {

    private MainFileOpsHelper() {}

    static AlertDialog showWaitDialog(Context ctx, PrefsManager prefs, String title, String message) {
        return UiHelper.showProgressDialog(ctx, prefs, title, message);
    }

    @Nullable
    static Uri resolveShareUri(Context ctx, @Nullable VideoItem item) {
        if (ctx == null || item == null || item.path == null) return null;
        if (item.path.startsWith("content://")) return Uri.parse(item.path);
        if (item.id != null) {
            try {
                return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(item.id));
            } catch (Exception ignored) {}
        }
        try {
            return FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", new File(item.path));
        } catch (Exception ignored) {}
        return null;
    }

    static void shareSingleItem(Activity act, VideoItem item) {
        Uri uri = resolveShareUri(act, item);
        if (uri == null) {
            Toast.makeText(act, "Unable to share this file", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent sh = new Intent(Intent.ACTION_SEND);
        sh.setType("video/*");
        sh.putExtra(Intent.EXTRA_STREAM, uri);
        sh.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            NexaApp.suppressNextBackgroundLock();
            act.startActivity(Intent.createChooser(sh, "Share Video"));
        } catch (Exception e) {
            NexaApp.clearBackgroundLockSuppression();
        }
    }

    static void shareMultiple(Activity act, List<VideoItem> list) {
        if (list == null || list.isEmpty()) return;
        ArrayList<Uri> uris = new ArrayList<>();
        for (VideoItem vi : list) {
            Uri u = resolveShareUri(act, vi);
            if (u != null) uris.add(u);
        }
        if (!uris.isEmpty()) {
            Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
            i.setType("video/*");
            i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            try {
                NexaApp.suppressNextBackgroundLock();
                act.startActivity(Intent.createChooser(i, "Share Media"));
            } catch (Exception e) {
                NexaApp.clearBackgroundLockSuppression();
            }
        }
    }

    static void promptAddToPlaylist(Context ctx, PrefsManager prefs, ArrayList<VideoItem> items) {
        ArrayList<String> existing = prefs.getPlaylistNames();
        if (!existing.isEmpty()) {
            String[] opts = new String[existing.size() + 1];
            for (int i = 0; i < existing.size(); i++) opts[i] = existing.get(i);
            opts[existing.size()] = "+ Create new playlist";
            UiHelper.showDialog(UiHelper.dialogBuilder(ctx)
                    .setTitle("Add to Playlist")
                    .setItems(opts, (d, w) -> {
                        if (w < existing.size()) {
                            prefs.addToPlaylist(existing.get(w), items);
                            Toast.makeText(ctx, "Added to " + existing.get(w), Toast.LENGTH_SHORT).show();
                        } else {
                            promptNewPlaylistForItems(ctx, prefs, items);
                        }
                    }));
        } else {
            promptNewPlaylistForItems(ctx, prefs, items);
        }
    }

    static void promptNewPlaylistForItems(Context ctx, PrefsManager prefs, ArrayList<VideoItem> items) {
        EditText et = UiHelper.styledInput(ctx, "Playlist name", null);
        UiHelper.showDialog(UiHelper.dialogBuilder(ctx)
                .setTitle("New Playlist")
                .setView(UiHelper.wrapDialogInput(ctx, et))
                .setPositiveButton("Add", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (!n.isEmpty()) {
                        prefs.addToPlaylist(n, items);
                        Toast.makeText(ctx, "Added to " + n, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null));
    }

    static void showSelectedFoldersProperties(Context ctx, List<FolderItem> folders) {
        if (folders == null || folders.isEmpty()) return;
        int totalVideos = 0;
        long totalBytes = 0L;
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < folders.size(); i++) {
            FolderItem f = folders.get(i);
            totalVideos += f.videos.size();
            totalBytes += folderSumSize(f);
            if (i < 3) {
                if (i > 0) names.append(", ");
                names.append(f.name);
            }
        }
        if (folders.size() > 3) names.append(" +").append(folders.size() - 3).append(" more");
        UiHelper.showDialog(UiHelper.dialogBuilder(ctx)
                .setTitle(folders.size() == 1 ? folders.get(0).name : "Folder Properties")
                .setMessage("Folders: " + folders.size() + " (" + names + ")\n"
                        + "Total Videos: " + totalVideos + "\n"
                        + "Total Size: " + formatBytesHuman(totalBytes))
                .setPositiveButton("OK", null));
    }

    static void showSelectedVideosProperties(
            Activity act,
            PrefsManager prefs,
            Executor bgExec,
            Handler mainHandler,
            List<VideoItem> targets) {
        if (targets == null || targets.isEmpty()) return;
        if (targets.size() == 1) {
            VideoItem item = targets.get(0);
            AlertDialog waitDlg = showWaitDialog(act, prefs, "Properties", "Reading media info...");
            bgExec.execute(() -> {
                MediaProbeHelper.ProbeInfo probe = MediaProbeHelper.probeMedia(act, item.path);
                String text = MediaProbeHelper.buildDiagnosticsText(
                        item, probe, null,
                        MediaProbeHelper.resolveAutoDecoderDecision(prefs.getDecoderMode(), probe, item.duration, prefs.hasActiveVideoFilters()),
                        prefs.getDecoderMode(), prefs.getAudioOutputMode(), prefs.getDefaultSpeed(),
                        prefs.isHdrToneMappingEnabled());
                mainHandler.post(() -> {
                    if (act.isFinishing() || act.isDestroyed()) return;
                    if (waitDlg.isShowing()) waitDlg.dismiss();
                    UiHelper.showDialog(UiHelper.dialogBuilder(act)
                            .setTitle("Properties")
                            .setMessage(text)
                            .setPositiveButton("OK", null));
                });
            });
            return;
        }
        long totalBytes = 0L;
        long totalMs = 0L;
        for (VideoItem vi : targets) {
            totalBytes += vi.size;
            totalMs += Math.max(0L, vi.duration);
        }
        UiHelper.showDialog(UiHelper.dialogBuilder(act)
                .setTitle("Properties")
                .setMessage("Selected Videos: " + targets.size() + "\n"
                        + "Total Duration: " + formatDurationHuman(totalMs) + "\n"
                        + "Total Size: " + formatBytesHuman(totalBytes))
                .setPositiveButton("OK", null));
    }

    static void deleteEmptyDirs(@Nullable List<File> dirs) {
        if (dirs == null || dirs.isEmpty()) return;
        ArrayList<File> sorted = new ArrayList<>(dirs);
        sorted.sort((a, b) -> {
            int la = a != null ? a.getAbsolutePath().length() : 0;
            int lb = b != null ? b.getAbsolutePath().length() : 0;
            return Integer.compare(lb, la);
        });
        for (File dir : sorted) {
            if (dir == null || !dir.isDirectory()) continue;
            File[] rem = dir.listFiles();
            if (rem != null && rem.length == 0) {
                //noinspection ResultOfMethodCallIgnored
                dir.delete();
            }
        }
    }

    static long folderSumSize(@Nullable FolderItem f) {
        if (f == null || f.videos == null) return 0L;
        long s = 0L;
        for (VideoItem v : f.videos) s += v.size;
        return s;
    }

    static String formatBytesHuman(long bytes) {
        if (bytes <= 0) return "0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) return String.format(Locale.US, "%.2f GB", mb / 1024.0);
        return String.format(Locale.US, "%.1f MB", mb);
    }

    static String formatDurationHuman(long ms) {
        long s = ms / 1000L;
        long hr = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sc = s % 60L;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, m, sc)
                : String.format(Locale.US, "%02d:%02d", m, sc);
    }
}
