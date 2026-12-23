package com.nexaplay.video;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Set;

public final class MediaLibraryScanner {

    public static final int SORT_NAME = 0;       // Name A-Z / Z-A via sortAsc
    public static final int SORT_DATE_ADDED = 1; // Date Added
    public static final int SORT_DURATION = 2;   // Duration
    public static final int SORT_SIZE = 3;       // Size
    public static final int SORT_DATE_MOD = 4;   // Date Modified
    public static final int SORT_LAST_PLAYED = 5;// Last Played

    public static final int FILTER_TYPE_ALL = 0;
    public static final int FILTER_TYPE_VIDEO = 1;

    public static final int FILTER_DUR_ALL = 0;
    public static final int FILTER_DUR_SHORT = 1;   // < 1 min
    public static final int FILTER_DUR_MEDIUM = 2;  // 1 - 20 min
    public static final int FILTER_DUR_LONG = 3;    // > 20 min

    public static final int FILTER_RES_ALL = 0;
    public static final int FILTER_RES_4K = 1;
    public static final int FILTER_RES_1080 = 2;
    public static final int FILTER_RES_720_DOWN = 3;

    public static final class FilterSpec {
        public int mediaType = FILTER_TYPE_ALL;
        public int durationBucket = FILTER_DUR_ALL;
        public int resolutionBucket = FILTER_RES_ALL;
        public long minSizeBytes = 0L;

        public boolean isActive() {
            return mediaType != FILTER_TYPE_ALL
                    || durationBucket != FILTER_DUR_ALL
                    || resolutionBucket != FILTER_RES_ALL
                    || minSizeBytes > 0L;
        }

        public void reset() {
            mediaType = FILTER_TYPE_ALL;
            durationBucket = FILTER_DUR_ALL;
            resolutionBucket = FILTER_RES_ALL;
            minSizeBytes = 0L;
        }
    }

    public static final class ScanResult {
        public final ArrayList<VideoItem> allMedia;
        public final ArrayList<FolderItem> folders;
        public final boolean needsRefresh;

        public ScanResult(ArrayList<VideoItem> allMedia, ArrayList<FolderItem> folders, boolean needsRefresh) {
            this.allMedia = allMedia;
            this.folders = folders;
            this.needsRefresh = needsRefresh;
        }
    }

    private MediaLibraryScanner() {}

    public static ScanResult scanDevice(Context ctx, PrefsManager prefs) {
        ArrayList<VideoItem> scanned = new ArrayList<>();
        LinkedHashMap<String, FolderItem> folderMap = new LinkedHashMap<>();
        HashSet<String> seenKeys = new HashSet<>();
        HashSet<String> mediaStoreNsKeys = new HashSet<>();
        HashMap<String, Boolean> nomediaCache = new HashMap<>();
        HashMap<String, HashSet<String>> dirFilesCache = new HashMap<>();

        Set<String> excluded = prefs.getExcludedFolders();
        boolean showHidden = prefs.isShowHidden();

        // 1. Scan MediaStore Videos
        boolean hasOrient = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        String[] videoProj = hasOrient
                ? new String[]{
                        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                        MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION,
                        MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED,
                        MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                        MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT,
                        MediaStore.Video.Media.MIME_TYPE, MediaStore.Video.Media.ORIENTATION}
                : new String[]{
                        MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                        MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION,
                        MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED,
                        MediaStore.Video.Media.DATE_MODIFIED, MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
                        MediaStore.Video.Media.WIDTH, MediaStore.Video.Media.HEIGHT,
                        MediaStore.Video.Media.MIME_TYPE};

        String videoSel = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? (MediaStore.Video.Media.IS_PENDING + "=0")
                : null;
        try (Cursor c = ctx.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                videoProj, videoSel, null, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (c != null) {
                while (c.moveToNext()) {
                    String path = c.getString(2);
                    if (path == null || path.isEmpty()) continue;
                    File f = new File(path);
                    String folderName = c.getString(7) != null ? c.getString(7) : "Storage";
                    if (shouldSkipFile(f, folderName, excluded, showHidden, nomediaCache, dirFilesCache)) continue;
                    long size = Math.max(0L, c.getLong(4));
                    if (!seenKeys.add(dedupKey(path, f.getName(), size))) continue;
                    String nsKey = nsDedupKey(f.getName(), size);
                    if (nsKey != null) mediaStoreNsKeys.add(nsKey);
                    String title = c.getString(1);
                    if (title != null && !title.equalsIgnoreCase(f.getName())) {
                        String titleNsKey = nsDedupKey(title, size);
                        if (titleNsKey != null) mediaStoreNsKeys.add(titleNsKey);
                    }

                    VideoItem v = new VideoItem();
                    v.id = c.getString(0);
                    v.title = title != null ? title : f.getName();
                    v.path = path;
                    v.duration = Math.max(0L, c.getLong(3));
                    v.size = size;
                    v.dateAdded = Math.max(0L, c.getLong(5));
                    v.dateModified = Math.max(0L, c.getLong(6));
                    v.folderName = folderName;
                    int vw = c.getInt(8);
                    int vh = c.getInt(9);
                    v.mimeType = c.getString(10);
                    int orient = hasOrient ? c.getInt(11) : 0;
                    if (orient == 90 || orient == 270) {
                        int tmp = vw;
                        vw = vh;
                        vh = tmp;
                    }
                    v.width = vw;
                    v.height = vh;
                    v.isAudioOnly = false;
                    v.hasSrt = hasLocalSubtitle(path, dirFilesCache);

                    addToFolderMap(scanned, folderMap, v, null, false);
                }
            }
        } catch (Exception ignored) {}

        // 2. Scan Persisted SAF Custom Folders (video files only)
        ArrayList<CustomFolderEntry> safEntries = prefs.getSafFolders();
        for (CustomFolderEntry entry : safEntries) {
            try {
                Uri treeUri = Uri.parse(entry.treeUri);
                String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
                HashSet<String> visitedDocIds = new HashSet<>();
                scanSafDirectoryRecursive(ctx, treeUri, rootDocId, entry.displayName,
                        excluded, showHidden, seenKeys, mediaStoreNsKeys, scanned, folderMap, 0, visitedDocIds);
            } catch (Exception ignored) {}
        }

        ArrayList<FolderItem> folders = new ArrayList<>(folderMap.values());
        saveCacheToDisk(ctx, scanned);
        return new ScanResult(scanned, folders, false);
    }

    private static final class SafCandidate {
        final String docId;
        final String name;
        final String mime;
        final long size;
        final long modMs;

        SafCandidate(String docId, String name, String mime, long size, long modMs) {
            this.docId = docId;
            this.name = name;
            this.mime = mime;
            this.size = size;
            this.modMs = modMs;
        }
    }

    private static void scanSafDirectoryRecursive(
            Context ctx,
            Uri treeUri,
            String parentDocId,
            String folderDisplayName,
            Set<String> excluded,
            boolean showHidden,
            HashSet<String> seenKeys,
            HashSet<String> mediaStoreNsKeys,
            ArrayList<VideoItem> scanned,
            LinkedHashMap<String, FolderItem> folderMap,
            int depth,
            HashSet<String> visitedDocIds) {
        if (depth > 8 || parentDocId == null || !visitedDocIds.add(parentDocId)) return;
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        String[] proj = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        ArrayList<String[]> subDirs = new ArrayList<>();
        HashSet<String> safSubStemsLower = new HashSet<>();
        ArrayList<SafCandidate> videoCandidates = new ArrayList<>();
        try (Cursor c = ctx.getContentResolver().query(childrenUri, proj, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String docId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = Math.max(0L, c.getLong(3));
                long modMs = Math.max(0L, c.getLong(4));
                if (docId == null || name == null) continue;
                if (!showHidden && (name.startsWith(".") || ".nomedia".equalsIgnoreCase(name))) continue;

                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (excluded == null || !excluded.contains(name)) {
                        subDirs.add(new String[]{docId, name});
                    }
                    continue;
                }

                String subStem = extractSubtitleStemLower(name);
                if (subStem != null) {
                    safSubStemsLower.add(subStem);
                    continue;
                }

                if (isVideoFileNameOrMime(name, mime)) {
                    videoCandidates.add(new SafCandidate(docId, name, mime, size, modMs));
                }
            }
        } catch (Exception ignored) {}

        for (String[] dir : subDirs) {
            scanSafDirectoryRecursive(ctx, treeUri, dir[0], dir[1],
                    excluded, showHidden, seenKeys, mediaStoreNsKeys, scanned, folderMap, depth + 1, visitedDocIds);
        }

        if (excluded != null && excluded.contains(folderDisplayName)) return;

        for (SafCandidate cand : videoCandidates) {
            String resolvedPath = resolveSafFilePathIfPrimary(cand.docId);
            if (resolvedPath != null && seenKeys.contains("p:" + resolvedPath)) {
                continue;
            }
            String nsKey = nsDedupKey(cand.name, cand.size);
            if (nsKey != null && mediaStoreNsKeys.contains(nsKey)) {
                continue;
            }
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, cand.docId);
            String uriStr = docUri.toString();
            if (!seenKeys.add(dedupKey(uriStr, cand.name, cand.size))) continue;

            VideoItem item = new VideoItem();
            item.id = null;
            item.title = cand.name;
            item.path = uriStr;
            item.safTreeUri = treeUri.toString();
            item.folderName = folderDisplayName;
            item.mimeType = cand.mime;
            item.size = cand.size;
            item.dateModified = cand.modMs / 1000L;
            item.dateAdded = item.dateModified;
            item.isAudioOnly = false;
            item.hasSrt = hasMatchingSafSubtitle(cand.name, safSubStemsLower)
                    || (resolvedPath != null && hasLocalSubtitle(resolvedPath, null));

            addToFolderMap(scanned, folderMap, item, treeUri.toString(), true);
        }
    }

    private static void addToFolderMap(
            ArrayList<VideoItem> scanned,
            LinkedHashMap<String, FolderItem> folderMap,
            VideoItem item,
            String pathOrUri,
            boolean isSaf) {
        scanned.add(item);
        String folderName = (item.folderName != null && !item.folderName.isEmpty()) ? item.folderName : "Storage";
        String resolvedPathOrUri = pathOrUri;
        if (!isSaf && (resolvedPathOrUri == null || resolvedPathOrUri.isEmpty())
                && item.path != null && !item.path.startsWith("content://")) {
            File parent = new File(item.path).getParentFile();
            if (parent != null) {
                resolvedPathOrUri = parent.getAbsolutePath();
            }
        }
        String mapKey;
        if (isSaf) {
            mapKey = "SAF:" + (resolvedPathOrUri != null ? resolvedPathOrUri : "") + "::" + folderName;
        } else if (resolvedPathOrUri != null && !resolvedPathOrUri.isEmpty()) {
            mapKey = "DIR:" + resolvedPathOrUri;
        } else {
            mapKey = "NAME:" + folderName;
        }
        FolderItem fi = folderMap.get(mapKey);
        if (fi == null) {
            fi = new FolderItem(folderName);
            fi.pathOrUri = resolvedPathOrUri;
            fi.isSafFolder = isSaf;
            folderMap.put(mapKey, fi);
        }
        fi.videos.add(item);
    }

    private static final HashSet<String> DIR_UNLISTABLE = new HashSet<>();

    static boolean shouldSkipFile(File f, String folderName, Set<String> excluded, boolean showHidden, HashMap<String, Boolean> nomediaCache) {
        return shouldSkipFile(f, folderName, excluded, showHidden, nomediaCache, null);
    }

    static boolean shouldSkipFile(File f, String folderName, Set<String> excluded, boolean showHidden,
                                  HashMap<String, Boolean> nomediaCache, HashMap<String, HashSet<String>> dirFilesCache) {
        if (excluded != null && excluded.contains(folderName)) return true;
        if (!showHidden) {
            if (folderName != null && folderName.startsWith(".")) return true;
            if (f.getName().startsWith(".")) return true;
            File parent = f.getParentFile();
            if (parent != null) {
                String pKey = parent.getAbsolutePath();
                Boolean hasNoMedia = nomediaCache.get(pKey);
                if (hasNoMedia == null) {
                    if (dirFilesCache != null) {
                        HashSet<String> files = getDirFilesLower(parent, dirFilesCache);
                        hasNoMedia = files != DIR_UNLISTABLE
                                ? files.contains(".nomedia")
                                : new File(parent, ".nomedia").exists();
                    } else {
                        hasNoMedia = new File(parent, ".nomedia").exists();
                    }
                    nomediaCache.put(pKey, hasNoMedia);
                }
                if (hasNoMedia) return true;
            }
        }
        return false;
    }

    private static HashSet<String> getDirFilesLower(File parent, HashMap<String, HashSet<String>> dirFilesCache) {
        String key = parent.getAbsolutePath();
        HashSet<String> cached = dirFilesCache.get(key);
        if (cached != null) return cached;
        String[] names = parent.list();
        if (names == null) {
            dirFilesCache.put(key, DIR_UNLISTABLE);
            return DIR_UNLISTABLE;
        }
        HashSet<String> set = new HashSet<>(Math.max(16, names.length * 2));
        for (String n : names) {
            if (n != null) set.add(n.toLowerCase(Locale.US));
        }
        dirFilesCache.put(key, set);
        return set;
    }

    static String nsDedupKey(String fileName, long sizeBytes) {
        String cleanName = fileName == null ? "" : fileName.trim().toLowerCase(Locale.US);
        if (!cleanName.isEmpty() && sizeBytes > 0L) {
            return "ns:" + cleanName + ":" + sizeBytes;
        }
        return null;
    }

    static String resolveSafFilePathIfPrimary(String docId) {
        if (docId == null || !docId.startsWith("primary:")) return null;
        String rel = docId.substring("primary:".length());
        while (rel.startsWith("/")) rel = rel.substring(1);
        File ext = null;
        try {
            ext = Environment.getExternalStorageDirectory();
        } catch (Exception ignored) {}
        String base = ext != null ? ext.getAbsolutePath() : "/storage/emulated/0";
        return rel.isEmpty() ? base : (base + "/" + rel);
    }

    static String extractSubtitleStemLower(String fileName) {
        if (fileName == null || fileName.isEmpty()) return null;
        String low = fileName.toLowerCase(Locale.US);
        for (String ext : new String[]{".srt", ".ass", ".ssa", ".vtt", ".sub"}) {
            if (low.endsWith(ext) && low.length() > ext.length()) {
                return low.substring(0, low.length() - ext.length());
            }
        }
        return null;
    }

    static boolean hasMatchingSafSubtitle(String videoFileName, Set<String> safSubStemsLower) {
        if (videoFileName == null || safSubStemsLower == null || safSubStemsLower.isEmpty()) return false;
        int dot = videoFileName.lastIndexOf('.');
        String stem = (dot > 0 ? videoFileName.substring(0, dot) : videoFileName).toLowerCase(Locale.US);
        if (stem.isEmpty()) return false;
        if (safSubStemsLower.contains(stem)) return true;
        String dotPrefix = stem + ".";
        String underPrefix = stem + "_";
        String dashPrefix = stem + "-";
        for (String subStem : safSubStemsLower) {
            if (subStem != null && (subStem.startsWith(dotPrefix)
                    || subStem.startsWith(underPrefix)
                    || subStem.startsWith(dashPrefix))) return true;
        }
        return false;
    }

    static String dedupKey(String pathOrUri, String fileName, long sizeBytes) {
        if (pathOrUri != null && !pathOrUri.isEmpty()) {
            return pathOrUri.startsWith("content://") ? "u:" + pathOrUri : "p:" + pathOrUri;
        }
        String ns = nsDedupKey(fileName, sizeBytes);
        return ns != null ? ns : "u:";
    }

    static boolean isVideoFileNameOrMime(String name, String mime) {
        if (mime != null && mime.startsWith("video/")) return true;
        if (name == null) return false;
        String low = name.toLowerCase(Locale.US);
        return low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm")
                || low.endsWith(".avi") || low.endsWith(".mov") || low.endsWith(".flv")
                || low.endsWith(".ts") || low.endsWith(".m4v") || low.endsWith(".3gp") || low.endsWith(".wmv")
                || low.endsWith(".mpg") || low.endsWith(".mpeg") || low.endsWith(".mts")
                || low.endsWith(".m2ts") || low.endsWith(".vob") || low.endsWith(".ogv")
                || low.endsWith(".rmvb") || low.endsWith(".divx");
    }

    static boolean hasLocalSubtitle(String path) {
        return hasLocalSubtitle(path, null);
    }

    static boolean hasLocalSubtitle(String path, HashMap<String, HashSet<String>> dirFilesCache) {
        if (path == null || path.startsWith("content://")) return false;
        File f = new File(path);
        if (dirFilesCache != null) {
            File parent = f.getParentFile();
            if (parent != null) {
                HashSet<String> files = getDirFilesLower(parent, dirFilesCache);
                if (files != DIR_UNLISTABLE) {
                    String name = f.getName();
                    int nameDot = name.lastIndexOf('.');
                    String baseLower = (nameDot > 0 ? name.substring(0, nameDot) : name).toLowerCase(Locale.US);
                    if (baseLower.isEmpty()) return false;
                    String dotPrefix = baseLower + ".";
                    String underPrefix = baseLower + "_";
                    String dashPrefix = baseLower + "-";
                    String[] exts = {".srt", ".ass", ".ssa", ".vtt", ".sub"};
                    for (String ext : exts) {
                        if (files.contains(baseLower + ext)) return true;
                    }
                    for (String fn : files) {
                        if (fn == null) continue;
                        if (fn.startsWith(dotPrefix) || fn.startsWith(underPrefix) || fn.startsWith(dashPrefix)) {
                            for (String ext : exts) {
                                if (fn.endsWith(ext) && fn.length() > baseLower.length() + 1 + ext.length()) {
                                    return true;
                                }
                            }
                        }
                    }
                    return false;
                }
            }
        }
        int dot = path.lastIndexOf('.');
        String base = dot > 0 ? path.substring(0, dot) : path;
        for (String ext : new String[]{".srt", ".ass", ".ssa", ".vtt", ".sub"}) {
            if (new File(base + ext).exists()) return true;
        }
        return false;
    }

    public static void sortVideos(ArrayList<VideoItem> list, int sortMode, boolean asc, PrefsManager prefs) {
        if (sortMode == SORT_LAST_PLAYED && prefs != null) {
            final HashMap<String, Long> epochCache = new HashMap<>(Math.max(16, list.size() * 2));
            for (VideoItem v : list) {
                if (v != null && v.path != null && !epochCache.containsKey(v.path)) {
                    epochCache.put(v.path, prefs.getLastPlayedEpoch(v.path));
                }
            }
            Collections.sort(list, (a, b) -> {
                long la = (a != null && a.path != null) ? epochCache.getOrDefault(a.path, 0L) : 0L;
                long lb = (b != null && b.path != null) ? epochCache.getOrDefault(b.path, 0L) : 0L;
                int c = Long.compare(la, lb);
                return asc ? c : -c;
            });
            return;
        }
        Collections.sort(list, (a, b) -> {
            int c;
            switch (sortMode) {
                case SORT_DATE_ADDED:
                    c = Long.compare(a.dateAdded, b.dateAdded);
                    break;
                case SORT_DURATION:
                    c = Long.compare(a.duration, b.duration);
                    break;
                case SORT_SIZE:
                    c = Long.compare(a.size, b.size);
                    break;
                case SORT_DATE_MOD:
                    c = Long.compare(Math.max(a.dateModified, a.dateAdded), Math.max(b.dateModified, b.dateAdded));
                    break;
                case SORT_LAST_PLAYED:
                    c = 0;
                    break;
                case SORT_NAME:
                default:
                    String ta = a.title != null ? a.title : "";
                    String tb = b.title != null ? b.title : "";
                    c = ta.compareToIgnoreCase(tb);
                    break;
            }
            return asc ? c : -c;
        });
    }

    public static ArrayList<VideoItem> filterVideos(ArrayList<VideoItem> src, String query, FilterSpec spec) {
        return filterVideos(src, query, spec, null);
    }

    public static ArrayList<VideoItem> filterVideos(ArrayList<VideoItem> src, String query, FilterSpec spec, PrefsManager prefs) {
        String low = query == null ? "" : query.trim().toLowerCase(Locale.US);
        long shortMaxMs = prefs != null ? Math.max(10L, prefs.getShortClipMaxSec()) * 1000L : 60_000L;
        long longMinMs = prefs != null ? Math.max(2L, prefs.getLongClipMinMin()) * 60_000L : 1_200_000L;
        if (longMinMs <= shortMaxMs) longMinMs = shortMaxMs + 60_000L;
        ArrayList<VideoItem> out = new ArrayList<>();
        for (VideoItem v : src) {
            if (v.isAudioOnly) continue;
            if (!low.isEmpty()) {
                String t = v.title != null ? v.title.toLowerCase(Locale.US) : "";
                String fn = v.folderName != null ? v.folderName.toLowerCase(Locale.US) : "";
                if (!t.contains(low) && !fn.contains(low)) continue;
            }
            if (spec != null) {
                if (spec.durationBucket == FILTER_DUR_SHORT && v.duration >= shortMaxMs) continue;
                if (spec.durationBucket == FILTER_DUR_MEDIUM && (v.duration < shortMaxMs || v.duration > longMinMs)) continue;
                if (spec.durationBucket == FILTER_DUR_LONG && v.duration <= longMinMs) continue;

                int maxDim = Math.max(v.width, v.height);
                if (spec.resolutionBucket == FILTER_RES_4K && !v.is4K()) continue;
                if (spec.resolutionBucket == FILTER_RES_1080 && maxDim < 1900) continue;
                if (spec.resolutionBucket == FILTER_RES_720_DOWN && maxDim >= 1900) continue;

                if (spec.minSizeBytes > 0L && v.size < spec.minSizeBytes) continue;
            }
            out.add(v);
        }
        return out;
    }

    public static void saveCacheToDisk(Context ctx, ArrayList<VideoItem> list) {
        if (ctx == null || list == null) return;
        try {
            ArrayList<com.nexaplay.video.data.CachedVideoEntity> entities = new ArrayList<>(list.size());
            long now = System.currentTimeMillis();
            for (VideoItem v : list) {
                if (v == null || v.path == null || v.path.isEmpty() || v.isAudioOnly) continue;
                entities.add(new com.nexaplay.video.data.CachedVideoEntity(
                        v.path,
                        v.id,
                        v.title != null ? v.title : "",
                        v.folderName != null ? v.folderName : "Storage",
                        v.duration,
                        v.size,
                        v.dateAdded,
                        v.dateModified,
                        v.width,
                        v.height,
                        v.mimeType,
                        false,
                        v.hasSrt,
                        v.safTreeUri,
                        now
                ));
            }
            com.nexaplay.video.data.ZynkMediaRepository.getInstance(ctx).replaceCachedVideos(entities);
        } catch (Exception ignored) {}
    }

    public static ScanResult loadCacheFromMemory(Context ctx) {
        if (ctx == null) return null;
        try {
            java.util.List<com.nexaplay.video.data.CachedVideoEntity> cached =
                    com.nexaplay.video.data.ZynkMediaRepository.getInstance(ctx).getCachedVideosSnapshot();
            return buildScanResultFromEntities(cached);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static ScanResult loadCacheFromDisk(Context ctx) {
        if (ctx == null) return null;
        try {
            com.nexaplay.video.data.ZynkMediaRepository repo = com.nexaplay.video.data.ZynkMediaRepository.getInstance(ctx);
            java.util.List<com.nexaplay.video.data.CachedVideoEntity> cached = repo.getCachedVideosSnapshot();
            if (cached == null) {
                cached = repo.getCachedVideosBlocking();
            }
            return buildScanResultFromEntities(cached);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static ScanResult buildScanResultFromEntities(java.util.List<com.nexaplay.video.data.CachedVideoEntity> cached) {
        if (cached == null || cached.isEmpty()) return null;
        LinkedHashMap<String, FolderItem> map = new LinkedHashMap<>();
        ArrayList<VideoItem> list = new ArrayList<>(cached.size());
        boolean needsRefresh = false;
        for (com.nexaplay.video.data.CachedVideoEntity e : cached) {
            if (e.isAudioOnly() || e.getPath().isEmpty()) {
                needsRefresh = true;
                continue;
            }
            VideoItem v = new VideoItem();
            v.id = e.getMediaId();
            v.title = e.getTitle();
            v.path = e.getPath();
            v.folderName = e.getFolderName();
            v.duration = e.getDuration();
            v.size = e.getSize();
            v.dateAdded = e.getDateAdded();
            v.dateModified = e.getDateModified() > 0L ? e.getDateModified() : e.getDateAdded();
            v.width = e.getWidth();
            v.height = e.getHeight();
            v.mimeType = e.getMimeType();
            v.isAudioOnly = false;
            v.hasSrt = e.getHasSrt();
            v.safTreeUri = e.getSafTreeUri();
            addToFolderMap(list, map, v, v.safTreeUri, v.safTreeUri != null);
        }
        if (list.isEmpty()) return null;
        return new ScanResult(list, new ArrayList<>(map.values()), needsRefresh);
    }
}
