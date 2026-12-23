package com.nexaplay.video;

import android.content.ContentResolver;
import android.content.ContentValues;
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
import java.io.IOException;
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

    private static final String[] KNOWN_MEDIA_OR_SUB_EXTS = {
            ".mp4", ".mkv", ".webm", ".avi", ".mov", ".flv", ".ts", ".m4v", ".3gp", ".wmv",
            ".mpg", ".mpeg", ".mts", ".m2ts", ".vob", ".ogv", ".rmvb", ".divx",
            ".mp3", ".m4a", ".aac", ".flac", ".ogg", ".opus", ".wav", ".wma", ".alac",
            ".srt", ".ass", ".ssa", ".vtt", ".sub", ".idx", ".sup"
    };

    private static boolean hasKnownMediaOrSubExtension(String fileName) {
        if (fileName == null) return false;
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot >= fileName.length() - 1) return false;
        String extLower = fileName.substring(dot).toLowerCase(Locale.US);
        for (String known : KNOWN_MEDIA_OR_SUB_EXTS) {
            if (known.equals(extLower)) return true;
        }
        return false;
    }

    static String ensureExtensionIfMissing(String originalTitle, String proposedName) {
        String clean = sanitizeFileName(proposedName);
        if (clean.isEmpty()) return "";
        if (originalTitle != null) {
            int origDot = originalTitle.lastIndexOf('.');
            if (origDot > 0 && origDot < originalTitle.length() - 1) {
                String origExt = originalTitle.substring(origDot);
                if (!clean.toLowerCase(Locale.US).endsWith(origExt.toLowerCase(Locale.US))
                        && !hasKnownMediaOrSubExtension(clean)) {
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

    // --- MediaStore / Scoped Storage Helpers ---

    private static final String[] MEDIA_STORE_ROOT_DIRS = {
            "Movies", "DCIM", "Download", "Pictures"
    };

    @Nullable
    static String resolveMediaStoreRelativePath(@Nullable File destDir, @Nullable File rootDir) {
        if (destDir == null) return null;
        File effectiveRoot = rootDir != null ? rootDir : getPickerRootDir();
        String rootPath = normalizePath(effectiveRoot);
        String destPath = normalizePath(destDir);
        if (destPath.equals(rootPath) || !destPath.startsWith(rootPath + File.separator)) {
            return null;
        }
        String rel = destPath.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
        if (rel.isEmpty()) return null;
        String[] segments = rel.split("/");
        if (segments.length == 0 || segments[0].isEmpty()) return null;
        String matchedRoot = null;
        for (String allowed : MEDIA_STORE_ROOT_DIRS) {
            if (allowed.equalsIgnoreCase(segments[0])) {
                matchedRoot = allowed;
                break;
            }
        }
        if (matchedRoot == null) return null;
        StringBuilder sb = new StringBuilder(matchedRoot).append('/');
        for (int i = 1; i < segments.length; i++) {
            String seg = segments[i];
            if (seg.isEmpty() || ".".equals(seg) || "..".equals(seg)) return null;
            sb.append(seg).append('/');
        }
        return sb.toString();
    }

    static boolean isMediaStoreDirectory(@Nullable File dir, @Nullable File rootDir) {
        return resolveMediaStoreRelativePath(dir, rootDir) != null;
    }

    static String guessVideoMimeType(@Nullable String fileName) {
        if (fileName == null || fileName.isEmpty()) return "video/mp4";
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".mp4") || lower.endsWith(".m4v")) return "video/mp4";
        if (lower.endsWith(".mkv")) return "video/x-matroska";
        if (lower.endsWith(".webm")) return "video/webm";
        if (lower.endsWith(".mov")) return "video/quicktime";
        if (lower.endsWith(".avi")) return "video/x-msvideo";
        if (lower.endsWith(".3gp")) return "video/3gpp";
        if (lower.endsWith(".ts") || lower.endsWith(".m2ts")) return "video/mp2t";
        if (lower.endsWith(".flv")) return "video/x-flv";
        if (lower.endsWith(".wmv")) return "video/x-ms-wmv";
        return "video/mp4";
    }

    static boolean isPermissionError(@Nullable Throwable t) {
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            if (cur instanceof SecurityException) return true;
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("eacces")
                        || lower.contains("eperm")
                        || lower.contains("permission denied")
                        || lower.contains("operation not permitted")
                        || lower.contains("access denied")) {
                    return true;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return false;
    }

    static boolean isNoSpaceError(@Nullable Throwable t) {
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 6) {
            String msg = cur.getMessage();
            if (msg != null) {
                String lower = msg.toLowerCase(Locale.ROOT);
                if (lower.contains("enospc") || lower.contains("no space left")) {
                    return true;
                }
            }
            cur = cur.getCause();
            depth++;
        }
        return false;
    }

    private static void recordError(@Nullable BatchOpResult result, @Nullable String message, boolean accessError) {
        if (result == null) return;
        if (accessError) result.needsAllFilesAccess = true;
        if ((result.lastError == null || result.lastError.isEmpty()) && message != null && !message.trim().isEmpty()) {
            result.lastError = message.trim();
        }
    }

    private static String describeException(@Nullable Throwable t, String fallback) {
        if (isNoSpaceError(t)) return "Not enough storage space";
        if (isPermissionError(t)) return "Permission denied for this folder";
        if (t != null && t.getMessage() != null && !t.getMessage().trim().isEmpty()) {
            return t.getMessage().trim();
        }
        return fallback;
    }

    static final class BatchOpResult {
        int succeeded;
        int failed;
        final ArrayList<String> scanPaths = new ArrayList<>();
        final ArrayList<Uri> pendingDeleteUris = new ArrayList<>();
        final ArrayList<String> pendingDeletePaths = new ArrayList<>();
        final ArrayList<File> pendingDeleteDirs = new ArrayList<>();
        final ArrayList<String[]> pendingMigrations = new ArrayList<>();
        boolean needsAllFilesAccess;
        @Nullable String lastError;
    }

    static BatchOpResult copyOrMoveSelection(
            Context ctx,
            @Nullable List<FolderItem> selectedFolders,
            @Nullable List<VideoItem> selectedVideos,
            File destDir,
            boolean move,
            PrefsManager prefs) {
        BatchOpResult result = new BatchOpResult();
        if (destDir == null) {
            result.failed = 1;
            recordError(result, "Invalid destination folder", false);
            return result;
        }
        boolean destExistsOrCreated = destDir.exists() || destDir.mkdirs();
        boolean canUseMediaStoreDest = ctx != null
                && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && isMediaStoreDirectory(destDir, null);
        if (!destExistsOrCreated && !canUseMediaStoreDest) {
            result.failed = 1;
            recordError(result, "All Files Access is required to write to \"" + destDir.getName() + "\"", true);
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
                        recordError(result, "Cannot move folder inside itself", false);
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
                        int beforePending = result.pendingDeleteUris.size();
                        boolean ok = moveDirectoryRecursive(ctx, srcDir, targetDir, prefs, result);
                        if (ok) {
                            if (result.pendingDeleteUris.size() > beforePending) {
                                result.pendingDeleteDirs.add(srcDir);
                            } else {
                                result.succeeded++;
                            }
                        } else {
                            result.failed++;
                        }
                    } else {
                        if (copyDirectoryRecursive(ctx, srcDir, targetDir, result)) {
                            result.succeeded++;
                        } else {
                            result.failed++;
                        }
                    }
                } else if (folder != null && folder.videos != null && !folder.videos.isEmpty()) {
                    String folderName = sanitizeFileName(folder.name != null ? folder.name : "Folder");
                    if (folderName.isEmpty()) folderName = "Folder";
                    File targetDir = uniqueChildFile(destDir, folderName, true);
                    boolean targetReady = targetDir.mkdirs() || targetDir.isDirectory()
                            || (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && isMediaStoreDirectory(targetDir, null));
                    if (targetReady) {
                        boolean anyOk = false;
                        for (VideoItem vi : folder.videos) {
                            if (copyOrMoveVideoItem(ctx, vi, targetDir, move, prefs, result)) {
                                anyOk = true;
                            }
                        }
                        if (anyOk) result.succeeded++;
                        else result.failed++;
                    } else {
                        result.failed++;
                        recordError(result, "All Files Access is required to create \"" + folderName + "\"", true);
                    }
                }
            }
        } else if (selectedVideos != null && !selectedVideos.isEmpty()) {
            for (VideoItem vi : selectedVideos) {
                int beforePending = result.pendingDeleteUris.size();
                if (copyOrMoveVideoItem(ctx, vi, destDir, move, prefs, result)) {
                    if (result.pendingDeleteUris.size() == beforePending) {
                        result.succeeded++;
                    }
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
        String oldPrefixWithSep = oldPrefix.endsWith(File.separator) ? oldPrefix : (oldPrefix + File.separator);
        String newPrefix = destDir.getAbsolutePath();
        for (VideoItem vi : folder.videos) {
            if (vi.path != null && (vi.path.equals(oldPrefix) || vi.path.startsWith(oldPrefixWithSep))) {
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
                Uri newUri = DocumentsContract.renameDocument(ctx.getContentResolver(), Uri.parse(item.path), finalName);
                if (newUri != null) {
                    if (prefs != null) migrateVideoPrefsPath(prefs, item.path, newUri.toString());
                    return true;
                }
                return false;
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
        ArrayList<String> pathLookups = new ArrayList<>();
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
                pathLookups.add(item.path);
            }
        }
        for (int start = 0; start < pathLookups.size(); start += 50) {
            int end = Math.min(pathLookups.size(), start + 50);
            List<String> chunk = pathLookups.subList(start, end);
            StringBuilder sel = new StringBuilder(MediaStore.Video.Media.DATA + " IN (");
            for (int i = 0; i < chunk.size(); i++) {
                if (i > 0) sel.append(',');
                sel.append('?');
            }
            sel.append(')');
            try (Cursor c = ctx.getContentResolver().query(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    new String[]{MediaStore.Video.Media._ID},
                    sel.toString(),
                    chunk.toArray(new String[0]),
                    null)) {
                if (c != null) {
                    while (c.moveToNext()) {
                        long msId = c.getLong(0);
                        uris.add(Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, String.valueOf(msId)));
                    }
                }
            } catch (Exception ignored) {}
        }
        return uris;
    }

    @Nullable
    static Uri resolveMediaStoreUri(@Nullable Context ctx, @Nullable VideoItem item) {
        if (ctx == null || item == null) return null;
        ArrayList<Uri> one = new ArrayList<>(1);
        List<VideoItem> list = Collections.singletonList(item);
        one.addAll(resolveMediaStoreUris(ctx, list));
        return one.isEmpty() ? null : one.get(0);
    }

    @Nullable
    static Uri resolveMediaStoreUriForFile(@Nullable Context ctx, @Nullable File file) {
        if (ctx == null || file == null) return null;
        VideoItem dummy = new VideoItem();
        dummy.path = file.getAbsolutePath();
        return resolveMediaStoreUri(ctx, dummy);
    }

    private static boolean copyViaMediaStore(
            @Nullable Context ctx,
            @Nullable Uri srcUri,
            @Nullable File srcFile,
            String displayName,
            @Nullable String relativePath,
            @Nullable String[] outWrittenPath,
            @Nullable BatchOpResult result) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false;
        if (relativePath == null || relativePath.isEmpty()) return false;
        if (srcUri == null && (srcFile == null || !srcFile.isFile())) return false;

        String safeName = sanitizeFileName(displayName);
        if (safeName.isEmpty()) safeName = "video.mp4";
        String mime = guessVideoMimeType(safeName);
        ContentResolver cr = ctx.getContentResolver();
        boolean isDownload = relativePath.toLowerCase(Locale.ROOT).startsWith("download/");
        Uri collection = isDownload
                ? MediaStore.Downloads.EXTERNAL_CONTENT_URI
                : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri inserted = null;
        try {
            inserted = cr.insert(collection, values);
            if (inserted == null && isDownload) {
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                inserted = cr.insert(collection, values);
            }
        } catch (Exception e) {
            if (isDownload) {
                try {
                    collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                    inserted = cr.insert(collection, values);
                } catch (Exception fallbackEx) {
                    recordError(result, describeException(fallbackEx, "MediaStore insert failed"), isPermissionError(fallbackEx));
                    return false;
                }
            } else {
                recordError(result, describeException(e, "MediaStore insert failed"), isPermissionError(e));
                return false;
            }
        }
        if (inserted == null) {
            recordError(result, "Could not create destination file in " + relativePath, false);
            return false;
        }

        try (InputStream in = srcUri != null ? cr.openInputStream(srcUri) : new FileInputStream(srcFile);
             OutputStream out = cr.openOutputStream(inserted)) {
            if (in == null || out == null) {
                throw new IOException("Could not open file stream");
            }
            pumpStream(in, out);
        } catch (Exception e) {
            try { cr.delete(inserted, null, null); } catch (Exception ignored) {}
            recordError(result, describeException(e, "Copy failed"), isPermissionError(e));
            return false;
        }

        try {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(inserted, done, null, null);
        } catch (Exception ignored) {}

        if (outWrittenPath != null && outWrittenPath.length > 0) {
            try (Cursor c = cr.query(inserted, new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    outWrittenPath[0] = c.getString(0);
                }
            } catch (Exception ignored) {}
        }
        return true;
    }

    private static boolean copyOrMoveVideoItem(
            @Nullable Context ctx,
            VideoItem vi,
            File destDir,
            boolean move,
            @Nullable PrefsManager prefs,
            BatchOpResult result) {
        if (vi == null || vi.path == null) {
            recordError(result, "Missing source file path", false);
            return false;
        }
        List<String> scanPaths = result.scanPaths;
        String relPath = (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? resolveMediaStoreRelativePath(destDir, null)
                : null;

        if (vi.path.startsWith("content://")) {
            String baseName = sanitizeFileName(vi.title != null ? vi.title : "video.mp4");
            if (baseName.isEmpty()) baseName = "video.mp4";
            Uri srcUri = Uri.parse(vi.path);
            File target = uniqueChildFile(destDir, baseName, false);
            boolean rawOk = false;
            Exception rawErr = null;
            if (ctx != null && (destDir.isDirectory() || destDir.mkdirs())) {
                try (InputStream in = ctx.getContentResolver().openInputStream(srcUri);
                     OutputStream out = new FileOutputStream(target)) {
                    if (in == null) throw new IOException("Could not open source video");
                    pumpStream(in, out);
                    rawOk = true;
                } catch (Exception e) {
                    rawErr = e;
                    if (target.exists()) target.delete();
                }
            }
            if (rawOk) {
                scanPaths.add(target.getAbsolutePath());
                if (move) {
                    try { DocumentsContract.deleteDocument(ctx.getContentResolver(), srcUri); }
                    catch (Exception ignored) {}
                }
                return true;
            }
            if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null) {
                String[] writtenPath = new String[1];
                if (copyViaMediaStore(ctx, srcUri, null, baseName, relPath, writtenPath, result)) {
                    if (writtenPath[0] != null) scanPaths.add(writtenPath[0]);
                    if (move) {
                        boolean deleted = false;
                        try {
                            deleted = DocumentsContract.deleteDocument(ctx.getContentResolver(), srcUri);
                        } catch (Exception ignored) {}
                        if (!deleted) {
                            if ("media".equals(srcUri.getAuthority())) {
                                result.pendingDeleteUris.add(srcUri);
                                result.pendingDeletePaths.add(vi.path);
                            } else {
                                Uri resolved = resolveMediaStoreUri(ctx, vi);
                                if (resolved != null && "media".equals(resolved.getAuthority())) {
                                    result.pendingDeleteUris.add(resolved);
                                    result.pendingDeletePaths.add(vi.path);
                                } else {
                                    recordError(result, "Copied to destination, but could not remove original file", false);
                                }
                            }
                        }
                    }
                    return true;
                }
                return false;
            }
            boolean accessErr = relPath == null || isPermissionError(rawErr);
            recordError(result,
                    relPath == null
                            ? "All Files Access is required to write to \"" + destDir.getName() + "\""
                            : describeException(rawErr, "Copy failed"),
                    accessErr);
            return false;
        }

        File src = new File(vi.path);
        if (!src.exists()) {
            recordError(result, "Source file no longer exists", false);
            return false;
        }
        File srcParent = src.getParentFile();
        if (move && srcParent != null && normalizePath(srcParent).equals(normalizePath(destDir))) {
            return true;
        }
        File dst = uniqueChildFile(destDir, src.getName(), false);
        if (move) {
            boolean moved = false;
            if (destDir.isDirectory() || destDir.mkdirs()) {
                moved = src.renameTo(dst);
                if (!moved) {
                    if (copySingleFile(src, dst, result)) {
                        if (src.delete()) {
                            moved = true;
                        } else {
                            // Destination copy succeeded! Queue source delete via MediaStore if available.
                            Uri srcMsUri = resolveMediaStoreUri(ctx, vi);
                            if (srcMsUri != null) {
                                result.pendingDeleteUris.add(srcMsUri);
                                result.pendingDeletePaths.add(src.getAbsolutePath());
                                moveCompanionSubtitles(src, dst, scanPaths);
                                result.pendingMigrations.add(new String[]{src.getAbsolutePath(), dst.getAbsolutePath()});
                                scanPaths.add(dst.getAbsolutePath());
                                return true;
                            }
                            recordError(result, "Copied to destination, but could not remove original file", true);
                            scanPaths.add(dst.getAbsolutePath());
                            return false;
                        }
                    }
                }
            }
            if (moved) {
                moveCompanionSubtitles(src, dst, scanPaths);
                if (prefs != null) migrateVideoPrefsPath(prefs, src.getAbsolutePath(), dst.getAbsolutePath());
                scanPaths.add(src.getAbsolutePath());
                scanPaths.add(dst.getAbsolutePath());
                return true;
            }
            // Scoped Storage fallback: copy via MediaStore, then delete or request delete of source
            if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null) {
                String[] writtenPath = new String[1];
                if (copyViaMediaStore(ctx, null, src, src.getName(), relPath, writtenPath, result)) {
                    if (writtenPath[0] != null) {
                        scanPaths.add(writtenPath[0]);
                    }
                    if (src.delete()) {
                        if (writtenPath[0] != null && prefs != null) {
                            migrateVideoPrefsPath(prefs, src.getAbsolutePath(), writtenPath[0]);
                        }
                        scanPaths.add(src.getAbsolutePath());
                        return true;
                    }
                    Uri srcMsUri = resolveMediaStoreUri(ctx, vi);
                    if (srcMsUri != null) {
                        result.pendingDeleteUris.add(srcMsUri);
                        result.pendingDeletePaths.add(src.getAbsolutePath());
                        if (writtenPath[0] != null) {
                            result.pendingMigrations.add(new String[]{src.getAbsolutePath(), writtenPath[0]});
                        }
                        return true;
                    }
                    recordError(result, "Copied to destination, but could not remove original file", true);
                    return false;
                }
                return false;
            }
            if (relPath == null && result.lastError == null) {
                recordError(result, "All Files Access is required to move to \"" + destDir.getName() + "\"", true);
            }
            return false;
        } else {
            if ((destDir.isDirectory() || destDir.mkdirs()) && copySingleFile(src, dst, result)) {
                copyCompanionSubtitles(src, dst, scanPaths);
                scanPaths.add(dst.getAbsolutePath());
                return true;
            }
            if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null) {
                String[] writtenPath = new String[1];
                if (copyViaMediaStore(ctx, null, src, src.getName(), relPath, writtenPath, result)) {
                    if (writtenPath[0] != null) scanPaths.add(writtenPath[0]);
                    return true;
                }
                return false;
            }
            if (relPath == null && result.lastError == null) {
                recordError(result, "All Files Access is required to copy to \"" + destDir.getName() + "\"", true);
            }
            return false;
        }
    }

    private static final int MAX_RECURSION_DEPTH = 16;

    private static String canonicalOrAbs(File f) {
        try {
            return f.getCanonicalPath();
        } catch (Exception ignored) {
            return f.getAbsolutePath();
        }
    }

    private static boolean copyDirectoryRecursive(
            @Nullable Context ctx,
            File srcDir,
            File dstDir,
            BatchOpResult result) {
        return copyDirectoryRecursive(ctx, srcDir, dstDir, result, 0, new HashSet<>());
    }

    private static boolean copyDirectoryRecursive(
            @Nullable Context ctx,
            File srcDir,
            File dstDir,
            BatchOpResult result,
            int depth,
            HashSet<String> visitedCanon) {
        if (depth > MAX_RECURSION_DEPTH || !visitedCanon.add(canonicalOrAbs(srcDir))) {
            return false;
        }
        String relPath = (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? resolveMediaStoreRelativePath(dstDir, null)
                : null;
        boolean dirReady = dstDir.exists() || dstDir.mkdirs();
        if (!dirReady && !(ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null)) {
            recordError(result, "All Files Access is required to create \"" + dstDir.getName() + "\"", true);
            return false;
        }
        File[] children = srcDir.listFiles();
        if (children == null) return true;
        boolean ok = true;
        for (File child : children) {
            if (child == null) continue;
            File target = new File(dstDir, child.getName());
            if (child.isDirectory()) {
                ok &= copyDirectoryRecursive(ctx, child, target, result, depth + 1, visitedCanon);
            } else {
                if (dirReady && copySingleFile(child, target, result)) {
                    result.scanPaths.add(target.getAbsolutePath());
                } else if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null) {
                    String[] writtenPath = new String[1];
                    if (copyViaMediaStore(ctx, null, child, child.getName(), relPath, writtenPath, result)) {
                        if (writtenPath[0] != null) result.scanPaths.add(writtenPath[0]);
                    } else {
                        ok = false;
                    }
                } else {
                    ok = false;
                }
            }
        }
        return ok;
    }

    private static boolean moveDirectoryRecursive(
            @Nullable Context ctx,
            File srcDir,
            File dstDir,
            @Nullable PrefsManager prefs,
            BatchOpResult result) {
        return moveDirectoryRecursive(ctx, srcDir, dstDir, prefs, result, 0, new HashSet<>());
    }

    private static boolean moveDirectoryRecursive(
            @Nullable Context ctx,
            File srcDir,
            File dstDir,
            @Nullable PrefsManager prefs,
            BatchOpResult result,
            int depth,
            HashSet<String> visitedCanon) {
        if (depth > MAX_RECURSION_DEPTH || !visitedCanon.add(canonicalOrAbs(srcDir))) {
            return false;
        }
        List<String> scanPaths = result.scanPaths;
        ArrayList<String> oldPaths = new ArrayList<>();
        collectFilePathsRecursive(srcDir, oldPaths);
        if (srcDir.renameTo(dstDir)) {
            scanPaths.addAll(oldPaths);
            String oldPrefix = srcDir.getAbsolutePath();
            String oldPrefixWithSep = oldPrefix.endsWith(File.separator) ? oldPrefix : (oldPrefix + File.separator);
            String newPrefix = dstDir.getAbsolutePath();
            for (String op : oldPaths) {
                if (op.equals(oldPrefix) || op.startsWith(oldPrefixWithSep)) {
                    String np = newPrefix + op.substring(oldPrefix.length());
                    scanPaths.add(np);
                    if (prefs != null) migrateVideoPrefsPath(prefs, op, np);
                }
            }
            return true;
        }
        String relPath = (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ? resolveMediaStoreRelativePath(dstDir, null)
                : null;
        boolean dirReady = dstDir.exists() || dstDir.mkdirs();
        if (!dirReady && !(ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null)) {
            recordError(result, "All Files Access is required to create \"" + dstDir.getName() + "\"", true);
            return false;
        }
        File[] children = srcDir.listFiles();
        boolean allOk = true;
        boolean hasPendingDelete = false;
        if (children != null) {
            for (File child : children) {
                if (child == null) continue;
                File target = new File(dstDir, child.getName());
                if (child.isDirectory()) {
                    int before = result.pendingDeleteUris.size();
                    boolean childOk = moveDirectoryRecursive(ctx, child, target, prefs, result, depth + 1, visitedCanon);
                    allOk &= childOk;
                    if (result.pendingDeleteUris.size() > before) {
                        hasPendingDelete = true;
                        result.pendingDeleteDirs.add(child);
                    }
                } else {
                    boolean movedDirect = dirReady && child.renameTo(target);
                    if (!movedDirect && dirReady && copySingleFile(child, target, result)) {
                        if (child.delete()) {
                            movedDirect = true;
                        } else {
                            Uri msUri = resolveMediaStoreUriForFile(ctx, child);
                            if (msUri != null) {
                                result.pendingDeleteUris.add(msUri);
                                result.pendingDeletePaths.add(child.getAbsolutePath());
                                scanPaths.add(target.getAbsolutePath());
                                result.pendingMigrations.add(new String[]{child.getAbsolutePath(), target.getAbsolutePath()});
                                hasPendingDelete = true;
                                continue;
                            } else {
                                recordError(result, "Copied to destination, but could not remove original file", true);
                                allOk = false;
                                continue;
                            }
                        }
                    }
                    if (movedDirect) {
                        scanPaths.add(child.getAbsolutePath());
                        scanPaths.add(target.getAbsolutePath());
                        if (prefs != null) migrateVideoPrefsPath(prefs, child.getAbsolutePath(), target.getAbsolutePath());
                    } else if (ctx != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && relPath != null) {
                        String[] writtenPath = new String[1];
                        if (copyViaMediaStore(ctx, null, child, child.getName(), relPath, writtenPath, result)) {
                            if (writtenPath[0] != null) {
                                scanPaths.add(writtenPath[0]);
                            }
                            if (child.delete()) {
                                if (writtenPath[0] != null && prefs != null) {
                                    migrateVideoPrefsPath(prefs, child.getAbsolutePath(), writtenPath[0]);
                                }
                                scanPaths.add(child.getAbsolutePath());
                            } else {
                                Uri msUri = resolveMediaStoreUriForFile(ctx, child);
                                if (msUri != null) {
                                    result.pendingDeleteUris.add(msUri);
                                    result.pendingDeletePaths.add(child.getAbsolutePath());
                                    if (writtenPath[0] != null) {
                                        result.pendingMigrations.add(new String[]{child.getAbsolutePath(), writtenPath[0]});
                                    }
                                    hasPendingDelete = true;
                                } else {
                                    recordError(result, "Copied to destination, but could not remove original file", true);
                                    allOk = false;
                                }
                            }
                        } else {
                            allOk = false;
                        }
                    } else {
                        allOk = false;
                    }
                }
            }
        }
        if (allOk && !hasPendingDelete) srcDir.delete();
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
        return copySingleFile(src, dst, null);
    }

    private static boolean copySingleFile(File src, File dst, @Nullable BatchOpResult result) {
        try (InputStream in = new FileInputStream(src);
             OutputStream out = new FileOutputStream(dst)) {
            pumpStream(in, out);
            return true;
        } catch (Exception e) {
            if (dst.exists()) dst.delete();
            recordError(result, describeException(e, "Copy failed"), isPermissionError(e));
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

    private static ArrayList<File> findCompanionSubtitleFiles(File dir, String videoStem) {
        ArrayList<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory() || videoStem == null || videoStem.isEmpty()) return out;
        String stemLow = videoStem.toLowerCase(Locale.US);
        String dotPrefix = stemLow + ".";
        String underPrefix = stemLow + "_";
        String dashPrefix = stemLow + "-";
        File[] children = dir.listFiles();
        if (children == null) return out;
        for (File f : children) {
            if (f == null || !f.isFile()) continue;
            String name = f.getName();
            String low = name.toLowerCase(Locale.US);
            for (String ext : SUB_EXTS) {
                if (!low.endsWith(ext) || low.length() <= ext.length()) continue;
                String subStem = low.substring(0, low.length() - ext.length());
                if (subStem.equals(stemLow)
                        || subStem.startsWith(dotPrefix)
                        || subStem.startsWith(underPrefix)
                        || subStem.startsWith(dashPrefix)) {
                    out.add(f);
                    break;
                }
            }
        }
        return out;
    }

    private static void renameCompanionSubtitles(File oldVideo, File newVideo) {
        File dir = oldVideo.getParentFile();
        if (dir == null) return;
        String oldStem = fileStem(oldVideo.getName());
        String newStem = fileStem(newVideo.getName());
        for (File oldSub : findCompanionSubtitleFiles(dir, oldStem)) {
            String suffix = oldSub.getName().substring(oldStem.length());
            oldSub.renameTo(new File(dir, newStem + suffix));
        }
    }

    private static void copyCompanionSubtitles(File srcVideo, File dstVideo, List<String> scanPaths) {
        File srcDir = srcVideo.getParentFile();
        File dstDir = dstVideo.getParentFile();
        if (srcDir == null || dstDir == null) return;
        String srcStem = fileStem(srcVideo.getName());
        String dstStem = fileStem(dstVideo.getName());
        for (File srcSub : findCompanionSubtitleFiles(srcDir, srcStem)) {
            String suffix = srcSub.getName().substring(srcStem.length());
            File dstSub = new File(dstDir, dstStem + suffix);
            if (copySingleFile(srcSub, dstSub)) scanPaths.add(dstSub.getAbsolutePath());
        }
    }

    private static void moveCompanionSubtitles(File srcVideo, File dstVideo, List<String> scanPaths) {
        File srcDir = srcVideo.getParentFile();
        File dstDir = dstVideo.getParentFile();
        if (srcDir == null || dstDir == null) return;
        String srcStem = fileStem(srcVideo.getName());
        String dstStem = fileStem(dstVideo.getName());
        for (File srcSub : findCompanionSubtitleFiles(srcDir, srcStem)) {
            String suffix = srcSub.getName().substring(srcStem.length());
            File dstSub = new File(dstDir, dstStem + suffix);
            if (srcSub.renameTo(dstSub) || (copySingleFile(srcSub, dstSub) && srcSub.delete())) {
                scanPaths.add(srcSub.getAbsolutePath());
                scanPaths.add(dstSub.getAbsolutePath());
            }
        }
    }

    private static void deleteCompanionSubtitles(File videoFile, @Nullable List<String> scanPaths) {
        if (videoFile == null) return;
        File dir = videoFile.getParentFile();
        if (dir == null || !dir.isDirectory()) return;
        String stem = fileStem(videoFile.getName());
        if (stem.isEmpty()) return;
        for (File sub : findCompanionSubtitleFiles(dir, stem)) {
            if (sub.delete() && scanPaths != null) {
                scanPaths.add(sub.getAbsolutePath());
            }
        }
    }

    static void migrateVideoPrefsPath(PrefsManager prefs, String oldPath, String newPath) {
        if (prefs == null || oldPath == null || newPath == null || oldPath.equals(newPath)) return;
        // Snapshot pre-migration values BEFORE migrateVideoMetadata removes oldPath from Room/repo.
        long oldPos = prefs.getPosition(oldPath);
        long oldLp = prefs.getLastPlayedEpoch(oldPath);
        boolean wasFav = prefs.isFavorite(oldPath);
        boolean wasCompleted = prefs.isCompleted(oldPath);
        String oldAudSpec = prefs.getSavedAudioTrackSpec(oldPath);
        String oldSubSpec = prefs.getSavedSubTrackSpec(oldPath);

        prefs.migrateVideoMetadata(oldPath, newPath);

        if (oldPos > 0L && prefs.getPosition(newPath) <= 0L) {
            prefs.savePosition(newPath, oldPos);
        }
        if (oldLp > 0L && prefs.getLastPlayedEpoch(newPath) <= 0L) {
            prefs.saveLastPlayedEpoch(newPath, oldLp);
        }
        if (wasFav && !prefs.isFavorite(newPath)) {
            prefs.toggleFavorite(newPath);
        }
        if (wasCompleted && !prefs.isCompleted(newPath)) {
            prefs.setCompleted(newPath, true);
        }
        if (oldAudSpec != null && prefs.getSavedAudioTrackSpec(newPath) == null) {
            prefs.saveAudioTrackSpec(newPath, oldAudSpec);
        }
        if (oldSubSpec != null && prefs.getSavedSubTrackSpec(newPath) == null) {
            prefs.saveSubTrackSpec(newPath, oldSubSpec);
        }
        prefs.clearVideoLegacyKeys(oldPath);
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
