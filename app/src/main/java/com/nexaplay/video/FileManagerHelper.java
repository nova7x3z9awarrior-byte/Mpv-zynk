package com.nexaplay.video;

import android.content.Context;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class FileManagerHelper {

    private static final String[] SUB_EXTS = {".srt", ".ass", ".ssa", ".vtt", ".sub"};

    private FileManagerHelper() {}

    // --- Universal Sort Helpers ---

    static int normalizeSortCriteria(int sortMode) {
        if (sortMode == MediaLibraryScanner.SORT_DATE_ADDED
                || sortMode == MediaLibraryScanner.SORT_DATE_MOD
                || sortMode == MediaLibraryScanner.SORT_LAST_PLAYED) {
            return MediaLibraryScanner.SORT_DATE_MOD;
        }
        if (sortMode == MediaLibraryScanner.SORT_DURATION) return MediaLibraryScanner.SORT_DURATION;
        if (sortMode == MediaLibraryScanner.SORT_SIZE) return MediaLibraryScanner.SORT_SIZE;
        return MediaLibraryScanner.SORT_NAME;
    }

    static String[] orderLabelsFor(int sortMode) {
        switch (normalizeSortCriteria(sortMode)) {
            case MediaLibraryScanner.SORT_DATE_MOD:
                return new String[]{"New to old", "Old to new"};
            case MediaLibraryScanner.SORT_DURATION:
                return new String[]{"Long to short", "Short to long"};
            case MediaLibraryScanner.SORT_SIZE:
                return new String[]{"Large to small", "Small to large"};
            case MediaLibraryScanner.SORT_NAME:
            default:
                return new String[]{"A to Z", "Z to A"};
        }
    }

    static boolean isFirstOrderSelected(int sortMode, boolean asc) {
        int norm = normalizeSortCriteria(sortMode);
        return norm == MediaLibraryScanner.SORT_NAME ? asc : !asc;
    }

    static boolean ascFromOrderChoice(int sortMode, boolean firstSelected) {
        int norm = normalizeSortCriteria(sortMode);
        return norm == MediaLibraryScanner.SORT_NAME ? firstSelected : !firstSelected;
    }

    // --- Storage / Path Helpers ---

    static File getPickerRootDir() {
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null && ext.isDirectory()) return ext;
        return new File("/storage/emulated/0");
    }

    @Nullable
    static File resolveFolderDirectory(@Nullable FolderItem folder) {
        if (folder == null || folder.videos == null) return null;
        for (VideoItem v : folder.videos) {
            if (v != null && v.path != null && !v.path.startsWith("content://")) {
                File f = new File(v.path);
                File parent = f.getParentFile();
                if (parent != null && parent.isDirectory()) return parent;
            }
        }
        if (folder.pathOrUri != null && !folder.pathOrUri.startsWith("content://")) {
            File f = new File(folder.pathOrUri);
            if (f.isDirectory()) return f;
        }
        return null;
    }

    static String sanitizeFileName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.trim().replace("/", "").replace("\\", "").replace("\0", "");
        if (".".equals(cleaned) || "..".equals(cleaned)) return "";
        return cleaned;
    }

    static String ensureExtensionIfMissing(String originalTitle, String proposedName) {
        String clean = sanitizeFileName(proposedName);
        if (clean.isEmpty()) return "";
        if (originalTitle != null) {
            int origDot = originalTitle.lastIndexOf('.');
            if (origDot > 0 && origDot < originalTitle.length() - 1) {
                String origExt = originalTitle.substring(origDot);
                if (!clean.contains(".")) {
                    return clean + origExt;
                }
            }
        }
        return clean;
    }

    static File uniqueChildFile(File destDir, String desiredName, boolean isDirectory) {
        File candidate = new File(destDir, desiredName);
        if (!candidate.exists()) return candidate;
        String base = desiredName;
        String ext = "";
        if (!isDirectory) {
            int dot = desiredName.lastIndexOf('.');
            if (dot > 0) {
                base = desiredName.substring(0, dot);
                ext = desiredName.substring(dot);
            }
        }
        int idx = 1;
        while (candidate.exists() && idx < 999) {
            candidate = new File(destDir, base + " (" + idx + ")" + ext);
            idx++;
        }
        return candidate;
    }

    static boolean isSelfOrDescendantDir(File candidateDir, @Nullable Set<String> movingFolderPaths) {
        if (candidateDir == null || movingFolderPaths == null || movingFolderPaths.isEmpty()) return false;
        String cand = normalizePath(candidateDir);
        for (String src : movingFolderPaths) {
            if (src == null || src.isEmpty()) continue;
            if (cand.equals(src) || cand.startsWith(src + File.separator)) {
                return true;
            }
        }
        return false;
    }

    private static String normalizePath(File f) {
        try {
            return f.getCanonicalPath();
        } catch (Exception e) {
            return f.getAbsolutePath();
        }
    }

    // --- Picker Directory Listing ---

    static final class PickerDirEntry {
        final File dir;
        final String name;
        final int childDirCount;
        final int videoCount;
        final boolean disabled;

        PickerDirEntry(File dir, String name, int childDirCount, int videoCount, boolean disabled) {
            this.dir = dir;
            this.name = name;
            this.childDirCount = childDirCount;
            this.videoCount = videoCount;
            this.disabled = disabled;
        }

        String subtitleLabel() {
            if (childDirCount > 0 && videoCount > 0) {
                return childDirCount + " folder" + (childDirCount == 1 ? "" : "s")
                        + ", " + videoCount + " video" + (videoCount == 1 ? "" : "s");
            }
            if (videoCount > 0) {
                return videoCount + " video" + (videoCount == 1 ? "" : "s");
            }
            if (childDirCount > 0) {
                return childDirCount + " subfolder" + (childDirCount == 1 ? "" : "s");
            }
            return "Empty folder";
        }
    }

    static ArrayList<PickerDirEntry> listSubdirectories(
            File currentDir,
            boolean showHidden,
            @Nullable List<FolderItem> knownFolders,
            @Nullable Set<String> blockedMovingPaths) {
        ArrayList<File> rawDirs = new ArrayList<>();
        HashSet<String> seenPaths = new HashSet<>();

        if (currentDir != null && currentDir.isDirectory()) {
            File[] children = currentDir.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (child == null || !child.isDirectory()) continue;
                    String name = child.getName();
                    if (!showHidden && (name.startsWith(".") || "Android".equals(name))) continue;
                    String canon = normalizePath(child);
                    if (seenPaths.add(canon)) rawDirs.add(child);
                }
            }
        }

        File rootDir = getPickerRootDir();
        if (currentDir != null && normalizePath(currentDir).equals(normalizePath(rootDir)) && knownFolders != null) {
            for (FolderItem fi : knownFolders) {
                File fd = resolveFolderDirectory(fi);
                if (fd == null || !fd.isDirectory()) continue;
                File parent = fd.getParentFile();
                if (parent != null && normalizePath(parent).equals(normalizePath(rootDir))) {
                    String canon = normalizePath(fd);
                    if (seenPaths.add(canon)) rawDirs.add(fd);
                }
            }
        }

        Collections.sort(rawDirs, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));

        ArrayList<PickerDirEntry> out = new ArrayList<>();
        for (File d : rawDirs) {
            int subDirs = 0;
            int vids = 0;
            File[] grand = d.listFiles();
            if (grand != null) {
                for (File g : grand) {
                    if (g == null) continue;
                    if (g.isDirectory()) {
                        if (showHidden || !g.getName().startsWith(".")) subDirs++;
                    } else if (MediaLibraryScanner.isVideoFileNameOrMime(g.getName(), null)) {
                        vids++;
                    }
                }
            }
            boolean disabled = isSelfOrDescendantDir(d, blockedMovingPaths);
            out.add(new PickerDirEntry(d, d.getName(), subDirs, vids, disabled));
        }
        return out;
    }

    static final class PickerAdapter extends RecyclerView.Adapter<PickerAdapter.VH> {
        interface OnPickDir {
            void onOpenDir(PickerDirEntry entry);
        }

        private final ArrayList<PickerDirEntry> items;
        private final OnPickDir listener;

        PickerAdapter(ArrayList<PickerDirEntry> items, OnPickDir listener) {
            this.items = items;
            this.listener = listener;
        }

        @NonNull @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext()).inflate(R.layout.item_picker_folder, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            PickerDirEntry entry = items.get(position);
            h.tvName.setText(entry.name);
            h.tvSub.setText(entry.subtitleLabel());
            h.root.setAlpha(entry.disabled ? 0.38f : 1.0f);
            h.root.setOnClickListener(v -> listener.onOpenDir(entry));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        static class VH extends RecyclerView.ViewHolder {
            final View root;
            final TextView tvName, tvSub;
            final ImageView ivIcon;

            VH(View v) {
                super(v);
                root = v.findViewById(R.id.pickerRowRoot);
                tvName = v.findViewById(R.id.tvPickerFolderName);
                tvSub = v.findViewById(R.id.tvPickerFolderSub);
                ivIcon = v.findViewById(R.id.ivPickerFolderIcon);
            }
        }
    }

    // --- Real File Operations (Copy / Move / Rename / Delete) ---

    static final class BatchOpResult {
        int succeeded;
        int failed;
        final ArrayList<String> scanPaths = new ArrayList<>();
    }

    static BatchOpResult copyOrMoveSelection(
            Context ctx,
            @Nullable List<FolderItem> selectedFolders,
            @Nullable List<VideoItem> selectedVideos,
            File destDir,
            boolean move,
            PrefsManager prefs) {
        BatchOpResult result = new BatchOpResult();
        if (destDir == null || (!destDir.exists() && !destDir.mkdirs())) {
            result.failed = 1;
            return result;
        }
        String destCanon = normalizePath(destDir);

        if (selectedFolders != null && !selectedFolders.isEmpty()) {
            for (FolderItem folder : selectedFolders) {
                File srcDir = resolveFolderDirectory(folder);
                if (srcDir != null && srcDir.isDirectory()) {
                    String srcCanon = normalizePath(srcDir);
                    if (move && (destCanon.equals(srcCanon) || destCanon.startsWith(srcCanon + File.separator))) {
                        result.failed++;
                        continue;
                    }
                    File srcParent = srcDir.getParentFile();
                    if (move && srcParent != null && normalizePath(srcParent).equals(destCanon)) {
                        // Moving folder into its existing parent is a no-op
                        result.succeeded++;
                        continue;
                    }
                    File targetDir = uniqueChildFile(destDir, srcDir.getName(), true);
                    if (move) {
                        if (moveDirectoryRecursive(srcDir, targetDir, prefs, result.scanPaths)) {
                            result.succeeded++;
                        } else {
                            result.failed++;
                        }
                    } else {
                        if (copyDirectoryRecursive(srcDir, targetDir, result.scanPaths)) {
                            result.succeeded++;
                        } else {
                            result.failed++;
                        }
                    }
                } else if (folder != null && folder.videos != null && !folder.videos.isEmpty()) {
                    String folderName = sanitizeFileName(folder.name != null ? folder.name : "Folder");
                    if (folderName.isEmpty()) folderName = "Folder";
                    File targetDir = uniqueChildFile(destDir, folderName, true);
                    if (targetDir.mkdirs() || targetDir.isDirectory()) {
                        boolean anyOk = false;
                        for (VideoItem vi : folder.videos) {
                            if (copyOrMoveVideoItem(ctx, vi, targetDir, move, prefs, result.scanPaths)) {
                                anyOk = true;
                            }
                        }
                        if (anyOk) result.succeeded++;
                        else result.failed++;
                    } else {
                        result.failed++;
                    }
                }
            }
        } else if (selectedVideos != null && !selectedVideos.isEmpty()) {
            for (VideoItem vi : selectedVideos) {
                if (copyOrMoveVideoItem(ctx, vi, destDir, move, prefs, result.scanPaths)) {
                    result.succeeded++;
                } else {
                    result.failed++;
                }
            }
        }

        if (!result.scanPaths.isEmpty()) {
            scanPathsAsync(ctx, result.scanPaths);
        }
        return result;
    }

    static boolean renameFolderOnDisk(Context ctx, FolderItem folder, String rawNewName, PrefsManager prefs) {
        String cleanName = sanitizeFileName(rawNewName);
        if (cleanName.isEmpty() || folder == null) return false;
        File srcDir = resolveFolderDirectory(folder);
        if (srcDir == null || !srcDir.isDirectory() || srcDir.getParentFile() == null) return false;
        if (cleanName.equals(srcDir.getName())) return true;
        File destDir = new File(srcDir.getParentFile(), cleanName);
        if (destDir.exists()) return false;
        ArrayList<String> scanPaths = new ArrayList<>();
        collectFilePathsRecursive(srcDir, scanPaths);
        if (!srcDir.renameTo(destDir)) {
            return false;
        }
        String oldPrefix = srcDir.getAbsolutePath();
        String newPrefix = destDir.getAbsolutePath();
        for (VideoItem vi : folder.videos) {
            if (vi.path != null && vi.path.startsWith(oldPrefix)) {
                String newPath = newPrefix + vi.path.substring(oldPrefix.length());
                if (prefs != null) migrateVideoPrefsPath(prefs, vi.path, newPath);
                scanPaths.add(newPath);
            }
        }
        collectFilePathsRecursive(destDir, scanPaths);
        scanPathsAsync(ctx, scanPaths);
        return true;
    }

    static boolean renameVideoOnDisk(Context ctx, VideoItem item, String rawNewName, PrefsManager prefs) {
        if (item == null || item.path == null) return false;
        String finalName = ensureExtensionIfMissing(item.title, rawNewName);
        if (finalName.isEmpty()) return false;
        if (item.path.startsWith("content://")) {
            try {
                return DocumentsContract.renameDocument(ctx.getContentResolver(), Uri.parse(item.path), finalName) != null;
            } catch (Exception e) {
                return false;
            }
        }
        File src = new File(item.path);
        File parent = src.getParentFile();
        if (parent == null || !src.exists()) return false;
        if (finalName.equals(src.getName())) return true;
        File dst = new File(parent, finalName);
        if (dst.exists()) return false;
        if (!src.renameTo(dst)) return false;

        renameCompanionSubtitles(src, dst);
        if (prefs != null) migrateVideoPrefsPath(prefs, src.getAbsolutePath(), dst.getAbsolutePath());
        ArrayList<String> scans = new ArrayList<>();
        scans.add(src.getAbsolutePath());
        scans.add(dst.getAbsolutePath());
        scanPathsAsync(ctx, scans);
        return true;
    }

    static boolean deleteVideoFromDevice(Context ctx, VideoItem item) {
        if (item == null || item.path == null) return false;
        if (item.path.startsWith("content://")) {
            try {
                return DocumentsContract.deleteDocument(ctx.getContentResolver(), Uri.parse(item.path));
            } catch (Exception e) {
                return false;
            }
        }
        File f = new File(item.path);
        boolean deleted = f.delete();
        if (!deleted && item.id != null) {
            try {
                Uri msUri = Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, item.id);
                deleted = ctx.getContentResolver().delete(msUri, null, null) > 0;
            } catch (Exception ignored) {}
        }
        if (deleted) {
            ArrayList<String> scans = new ArrayList<>();
            scans.add(item.path);
            deleteCompanionSubtitles(f, scans);
            scanPathsAsync(ctx, scans);
        }
        return deleted;
    }

    static void deleteCompanionSubtitlesForItems(Context ctx, @Nullable List<VideoItem> items) {
        if (items == null || items.isEmpty()) return;
        ArrayList<String> scans = new ArrayList<>();
        for (VideoItem item : items) {
            if (item == null || item.path == null || item.path.startsWith("content://")) continue;
            File videoFile = new File(item.path);
            if (!videoFile.exists()) {
                deleteCompanionSubtitles(videoFile, scans);
            }
        }
        if (ctx != null && !scans.isEmpty()) {
            scanPathsAsync(ctx, scans);
        }
    }

    static ArrayList<Uri> resolveMediaStoreUris(Context ctx, @Nullable List<VideoItem> items) {
        ArrayList<Uri> uris = new ArrayList<>();
        if (ctx == null || items == null || items.isEmpty()) return uris;
        for (VideoItem item : items) {
            if (item == null) continue;
            if (item.id != null && !item.id.trim().isEmpty()) {
                try {
                    long parsedId = Long.parseLong(item.id.trim());
                    uris.add(Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, String.valueOf(parsedId)));
                    continue;
                } catch (Exception ignored) {}
            }
            if (item.path != null && !item.path.startsWith("content://")) {
                try (Cursor c = ctx.getContentResolver().query(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.Video.Media._ID},
                        MediaStore.Video.Media.DATA + "=?",
                        new String[]{item.path},
                        null)) {
                    if (c != null && c.moveToFirst()) {
                        long msId = c.getLong(0);
                        uris.add(Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, String.valueOf(msId)));
                    }
                } catch (Exception ignored) {}
            }
        }
        return uris;
    }

    private static boolean copyOrMoveVideoItem(
            Context ctx,
            VideoItem vi,
            File destDir,
            boolean move,
            @Nullable PrefsManager prefs,
            List<String> scanPaths) {
        if (vi == null || vi.path == null) return false;
        if (vi.path.startsWith("content://")) {
            String baseName = sanitizeFileName(vi.title != null ? vi.title : "video.mp4");
            if (baseName.isEmpty()) baseName = "video.mp4";
            File target = uniqueChildFile(destDir, baseName, false);
            try (InputStream in = ctx.getContentResolver().openInputStream(Uri.parse(vi.path));
                 OutputStream out = new FileOutputStream(target)) {
                if (in == null) return false;
                pumpStream(in, out);
            } catch (Exception e) {
                if (target.exists()) target.delete();
                return false;
            }
            scanPaths.add(target.getAbsolutePath());
            if (move) {
                try { DocumentsContract.deleteDocument(ctx.getContentResolver(), Uri.parse(vi.path)); }
                catch (Exception ignored) {}
            }
            return true;
        }

        File src = new File(vi.path);
        if (!src.exists()) return false;
        File srcParent = src.getParentFile();
        if (move && srcParent != null && normalizePath(srcParent).equals(normalizePath(destDir))) {
            return true;
        }
        File dst = uniqueChildFile(destDir, src.getName(), false);
        if (move) {
            boolean moved = src.renameTo(dst);
            if (!moved) {
                if (copySingleFile(src, dst)) {
                    moved = src.delete();
                    if (!moved) {
                        dst.delete();
                        return false;
                    }
                } else {
                    return false;
                }
            }
            moveCompanionSubtitles(src, dst, scanPaths);
            if (prefs != null) migrateVideoPrefsPath(prefs, src.getAbsolutePath(), dst.getAbsolutePath());
            scanPaths.add(src.getAbsolutePath());
            scanPaths.add(dst.getAbsolutePath());
            return true;
        } else {
            if (!copySingleFile(src, dst)) return false;
            copyCompanionSubtitles(src, dst, scanPaths);
            scanPaths.add(dst.getAbsolutePath());
            return true;
        }
    }

    private static boolean copyDirectoryRecursive(File srcDir, File dstDir, List<String> scanPaths) {
        if (!dstDir.exists() && !dstDir.mkdirs()) return false;
        File[] children = srcDir.listFiles();
        if (children == null) return true;
        boolean ok = true;
        for (File child : children) {
            if (child == null) continue;
            File target = new File(dstDir, child.getName());
            if (child.isDirectory()) {
                ok &= copyDirectoryRecursive(child, target, scanPaths);
            } else {
                if (copySingleFile(child, target)) {
                    scanPaths.add(target.getAbsolutePath());
                } else {
                    ok = false;
                }
            }
        }
        return ok;
    }

    private static boolean moveDirectoryRecursive(
            File srcDir,
            File dstDir,
            @Nullable PrefsManager prefs,
            List<String> scanPaths) {
        ArrayList<String> oldPaths = new ArrayList<>();
        collectFilePathsRecursive(srcDir, oldPaths);
        if (srcDir.renameTo(dstDir)) {
            scanPaths.addAll(oldPaths);
            String oldPrefix = srcDir.getAbsolutePath();
            String newPrefix = dstDir.getAbsolutePath();
            for (String op : oldPaths) {
                if (op.startsWith(oldPrefix)) {
                    String np = newPrefix + op.substring(oldPrefix.length());
                    scanPaths.add(np);
                    if (prefs != null) migrateVideoPrefsPath(prefs, op, np);
                }
            }
            return true;
        }
        if (!dstDir.exists() && !dstDir.mkdirs()) return false;
        File[] children = srcDir.listFiles();
        boolean allOk = true;
        if (children != null) {
            for (File child : children) {
                if (child == null) continue;
                File target = new File(dstDir, child.getName());
                if (child.isDirectory()) {
                    allOk &= moveDirectoryRecursive(child, target, prefs, scanPaths);
                } else {
                    if (child.renameTo(target) || (copySingleFile(child, target) && child.delete())) {
                        scanPaths.add(child.getAbsolutePath());
                        scanPaths.add(target.getAbsolutePath());
                        if (prefs != null) migrateVideoPrefsPath(prefs, child.getAbsolutePath(), target.getAbsolutePath());
                    } else {
                        allOk = false;
                    }
                }
            }
        }
        if (allOk) srcDir.delete();
        return allOk;
    }

    private static void collectFilePathsRecursive(File dir, List<String> out) {
        if (dir == null) return;
        if (dir.isFile()) {
            out.add(dir.getAbsolutePath());
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File c : children) collectFilePathsRecursive(c, out);
    }

    private static boolean copySingleFile(File src, File dst) {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            pumpStream(in, out);
            return true;
        } catch (Exception e) {
            if (dst.exists()) dst.delete();
            return false;
        }
    }

    private static void pumpStream(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[64 * 1024];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
        out.flush();
    }

    private static String fileStem(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static void renameCompanionSubtitles(File oldVideo, File newVideo) {
        File dir = oldVideo.getParentFile();
        if (dir == null) return;
        String oldStem = fileStem(oldVideo.getName());
        String newStem = fileStem(newVideo.getName());
        for (String ext : SUB_EXTS) {
            File oldSub = new File(dir, oldStem + ext);
            if (oldSub.isFile()) {
                oldSub.renameTo(new File(dir, newStem + ext));
            }
        }
    }

    private static void copyCompanionSubtitles(File srcVideo, File dstVideo, List<String> scanPaths) {
        File srcDir = srcVideo.getParentFile();
        File dstDir = dstVideo.getParentFile();
        if (srcDir == null || dstDir == null) return;
        String srcStem = fileStem(srcVideo.getName());
        String dstStem = fileStem(dstVideo.getName());
        for (String ext : SUB_EXTS) {
            File srcSub = new File(srcDir, srcStem + ext);
            if (srcSub.isFile()) {
                File dstSub = new File(dstDir, dstStem + ext);
                if (copySingleFile(srcSub, dstSub)) scanPaths.add(dstSub.getAbsolutePath());
            }
        }
    }

    private static void moveCompanionSubtitles(File srcVideo, File dstVideo, List<String> scanPaths) {
        File srcDir = srcVideo.getParentFile();
        File dstDir = dstVideo.getParentFile();
        if (srcDir == null || dstDir == null) return;
        String srcStem = fileStem(srcVideo.getName());
        String dstStem = fileStem(dstVideo.getName());
        for (String ext : SUB_EXTS) {
            File srcSub = new File(srcDir, srcStem + ext);
            if (srcSub.isFile()) {
                File dstSub = new File(dstDir, dstStem + ext);
                if (srcSub.renameTo(dstSub) || (copySingleFile(srcSub, dstSub) && srcSub.delete())) {
                    scanPaths.add(srcSub.getAbsolutePath());
                    scanPaths.add(dstSub.getAbsolutePath());
                }
            }
        }
    }

    private static void deleteCompanionSubtitles(File videoFile, @Nullable List<String> scanPaths) {
        if (videoFile == null) return;
        File dir = videoFile.getParentFile();
        if (dir == null || !dir.isDirectory()) return;
        String stem = fileStem(videoFile.getName());
        if (stem.isEmpty()) return;
        for (String ext : SUB_EXTS) {
            File sub = new File(dir, stem + ext);
            if (sub.isFile() && sub.delete() && scanPaths != null) {
                scanPaths.add(sub.getAbsolutePath());
            }
        }
    }

    static void migrateVideoPrefsPath(PrefsManager prefs, String oldPath, String newPath) {
        if (prefs == null || oldPath == null || newPath == null || oldPath.equals(newPath)) return;
        prefs.migrateVideoMetadata(oldPath, newPath);
        long pos = prefs.getPosition(oldPath);
        if (pos > 0L) {
            prefs.savePosition(newPath, pos);
            prefs.savePosition(oldPath, 0L);
        }
        long lp = prefs.getLastPlayedEpoch(oldPath);
        if (lp > 0L) {
            prefs.saveLastPlayedEpoch(newPath, lp);
        }
        if (prefs.isFavorite(oldPath)) {
            prefs.toggleFavorite(oldPath);
            if (!prefs.isFavorite(newPath)) prefs.toggleFavorite(newPath);
        }
        if (prefs.isCompleted(oldPath)) {
            prefs.setCompleted(newPath, true);
            prefs.setCompleted(oldPath, false);
        }
        String audSpec = prefs.getSavedAudioTrackSpec(oldPath);
        if (audSpec != null) prefs.saveAudioTrackSpec(newPath, audSpec);
        String subSpec = prefs.getSavedSubTrackSpec(oldPath);
        if (subSpec != null) prefs.saveSubTrackSpec(newPath, subSpec);
    }

    static void scanPathsAsync(Context ctx, List<String> paths) {
        if (ctx == null || paths == null || paths.isEmpty()) return;
        try {
            MediaScannerConnection.scanFile(
                    ctx.getApplicationContext(),
                    paths.toArray(new String[0]),
                    null,
                    null);
        } catch (Exception ignored) {}
    }

    static String formatDisplayBreadcrumb(File currentDir) {
        File root = getPickerRootDir();
        String rootCanon = normalizePath(root);
        String curCanon = currentDir != null ? normalizePath(currentDir) : rootCanon;
        if (curCanon.equals(rootCanon)) return "Internal storage";
        if (curCanon.startsWith(rootCanon + File.separator)) {
            String rel = curCanon.substring(rootCanon.length() + 1).replace(File.separator, " \u203A ");
            return "Internal storage \u203A " + rel;
        }
        return currentDir != null ? currentDir.getName() : "Internal storage";
    }
}
