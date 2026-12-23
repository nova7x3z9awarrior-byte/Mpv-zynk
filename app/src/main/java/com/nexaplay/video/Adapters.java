package com.nexaplay.video;

import android.content.ContentUris;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.media.MediaDataSource;
import android.media.MediaMetadataRetriever;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

class FolderAdapter extends RecyclerView.Adapter<FolderAdapter.VH> {
    interface OnFolderClick {
        void onClick(FolderItem f);
        void onMore(FolderItem f, View anchor);
        default void onToggleSelect(FolderItem f) {}
    }

    private static final class FolderSnapshot {
        final String key;
        final int videoCount;
        final int newCount;
        final long latestTs;
        final long totalBytes;
        final boolean isSaf;
        final boolean excluded;
        final boolean selected;
        final boolean selectionMode;
        final boolean darkMode;
        final int accentColor;

        FolderSnapshot(FolderItem f, int newCount, boolean excluded, boolean selected, boolean selectionMode, boolean darkMode, int accentColor) {
            this.key = f.uniqueKey();
            this.videoCount = f.videos != null ? f.videos.size() : 0;
            this.newCount = newCount;
            long maxTs = 0L;
            long sumBytes = 0L;
            if (f.videos != null) {
                for (VideoItem v : f.videos) {
                    long ts = v.dateModified > 0 ? v.dateModified : v.dateAdded;
                    if (ts > maxTs) maxTs = ts;
                    sumBytes += Math.max(0L, v.size);
                }
            }
            this.latestTs = maxTs;
            this.totalBytes = sumBytes;
            this.isSaf = f.isSafFolder;
            this.excluded = excluded;
            this.selected = selected;
            this.selectionMode = selectionMode;
            this.darkMode = darkMode;
            this.accentColor = accentColor;
        }

        boolean sameItem(FolderSnapshot o) {
            return Objects.equals(key, o.key) && isSaf == o.isSaf;
        }

        boolean sameContents(FolderSnapshot o) {
            return videoCount == o.videoCount
                    && newCount == o.newCount
                    && latestTs == o.latestTs
                    && totalBytes == o.totalBytes
                    && excluded == o.excluded
                    && selected == o.selected
                    && selectionMode == o.selectionMode
                    && darkMode == o.darkMode
                    && accentColor == o.accentColor;
        }
    }

    private final ArrayList<FolderItem> items;
    private ArrayList<FolderSnapshot> snapshots = new ArrayList<>();
    private final HashSet<String> selectedFolderNames;
    private final PrefsManager prefs;
    private final boolean isGrid;
    private final boolean showMore;
    private final OnFolderClick listener;
    private Set<String> watchedSet, completedSet;
    private int accentColor;
    private boolean darkMode, showBadges;

    FolderAdapter(ArrayList<FolderItem> items, PrefsManager prefs, boolean isGrid, OnFolderClick l) {
        this(items, null, prefs, isGrid, true, l);
    }

    FolderAdapter(ArrayList<FolderItem> items, PrefsManager prefs, boolean isGrid, boolean showMore, OnFolderClick l) {
        this(items, null, prefs, isGrid, showMore, l);
    }

    FolderAdapter(ArrayList<FolderItem> items, HashSet<String> selectedFolderNames, PrefsManager prefs, boolean isGrid, OnFolderClick l) {
        this(items, selectedFolderNames, prefs, isGrid, true, l);
    }

    FolderAdapter(ArrayList<FolderItem> items, HashSet<String> selectedFolderNames, PrefsManager prefs, boolean isGrid, boolean showMore, OnFolderClick l) {
        this.items = new ArrayList<>(items);
        this.selectedFolderNames = selectedFolderNames;
        this.prefs = prefs;
        this.isGrid = isGrid;
        this.showMore = showMore;
        this.listener = l;
        refreshPrefs();
        this.snapshots = captureSnapshots(this.items);
    }

    void refreshPrefs() {
        this.watchedSet = prefs.getWatchedSnapshot();
        this.completedSet = prefs.getCompletedSnapshot();
        this.showBadges = prefs.isShowVideoBadges();
        this.accentColor = prefs.getAccentColor();
        this.darkMode = prefs.isDarkMode();
    }

    private int countNewVideos(FolderItem f) {
        if (!showBadges || f == null || f.videos == null) return 0;
        int c = 0;
        for (VideoItem v : f.videos) {
            if (v == null || v.isVaultItem || v.path == null) continue;
            if (v.isNew()
                    && (watchedSet == null || !watchedSet.contains(v.path))
                    && (completedSet == null || !completedSet.contains(v.path))) {
                c++;
            }
        }
        return c;
    }

    private ArrayList<FolderSnapshot> captureSnapshots(List<FolderItem> list) {
        ArrayList<FolderSnapshot> out = new ArrayList<>(list.size());
        boolean selMode = selectedFolderNames != null && !selectedFolderNames.isEmpty();
        for (FolderItem f : list) {
            boolean excluded = f.name != null && prefs.isFolderExcluded(f.name);
            String uKey = f.uniqueKey();
            boolean selected = selectedFolderNames != null && (selectedFolderNames.contains(uKey) || (f.name != null && selectedFolderNames.contains(f.name)));
            out.add(new FolderSnapshot(f, countNewVideos(f), excluded, selected, selMode, darkMode, accentColor));
        }
        return out;
    }

    void submitList(List<FolderItem> nextItems) {
        refreshPrefs();
        final ArrayList<FolderSnapshot> oldSnaps = this.snapshots;
        final ArrayList<FolderItem> copy = new ArrayList<>(nextItems);
        final ArrayList<FolderSnapshot> newSnaps = captureSnapshots(copy);
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldSnaps.size(); }
            @Override public int getNewListSize() { return newSnaps.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldSnaps.get(oldPos).sameItem(newSnaps.get(newPos));
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                return oldSnaps.get(oldPos).sameContents(newSnaps.get(newPos));
            }
        });
        this.items.clear();
        this.items.addAll(copy);
        this.snapshots = newSnaps;
        diff.dispatchUpdatesTo(this);
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup p, int vt) {
        int layout = isGrid ? R.layout.item_folder_grid : R.layout.item_folder;
        return new VH(LayoutInflater.from(p.getContext()).inflate(layout, p, false));
    }

    @Override public void onBindViewHolder(@NonNull VH h, int pos) {
        Context ctx = h.itemView.getContext();
        FolderItem f = items.get(pos);
        h.tvName.setText(f.name);
        h.tvName.setTypeface(NexaTheme.inter(ctx, 600));
        h.tvCount.setTypeface(NexaTheme.inter(ctx, 400));

        long latestTs = 0L;
        long totalBytes = 0L;
        for (VideoItem v : f.videos) {
            long ts = v.dateModified > 0 ? v.dateModified : v.dateAdded;
            if (ts > latestTs) latestTs = ts;
            totalBytes += Math.max(0L, v.size);
        }

        StringBuilder meta = new StringBuilder();
        if (f.isSafFolder) meta.append("SAF • ");
        meta.append(f.videos.size()).append(f.videos.size() == 1 ? " video" : " videos");
        if (totalBytes > 0L) {
            meta.append(" • ").append(VideoAdapter.formatBytesCompact(totalBytes));
        }
        String dateStr = formatDisplayDate(latestTs);
        if (!dateStr.isEmpty()) {
            meta.append(" • ").append(dateStr);
        }
        h.tvCount.setText(meta.toString());
        h.tvCount.setTextColor(NexaTheme.inkSecondary(darkMode));

        boolean isExcluded = f.name != null && prefs.isFolderExcluded(f.name);
        if (h.tvFolderDate != null) {
            if (isExcluded) {
                h.tvFolderDate.setText("HIDDEN");
                h.tvFolderDate.setTextColor(NexaTheme.inkSecondary(darkMode));
                h.tvFolderDate.setBackground(NexaTheme.roundedShape(NexaTheme.pillBg(darkMode), UiHelper.dp(ctx, 6)));
                h.tvFolderDate.setVisibility(View.VISIBLE);
            } else {
                h.tvFolderDate.setVisibility(View.GONE);
            }
        }

        int hCode = f.name != null ? Math.abs(f.name.hashCode()) : pos;
        boolean highlighted = f.isSafFolder || (hCode % 5 == 0 || hCode % 5 == 2);
        if (h.ivFolderIcon != null) {
            h.ivFolderIcon.setImageTintList(null);
            h.ivFolderIcon.setImageDrawable(new NexaTheme.FolderIconDrawable(darkMode, highlighted, accentColor));
        }

        if (h.tvNewCount != null) {
            int newCount = countNewVideos(f);
            if (newCount > 0) {
                h.tvNewCount.setVisibility(View.VISIBLE);
                h.tvNewCount.setText(newCount > 99 ? "99+" : String.valueOf(newCount));
                h.tvNewCount.setTextColor(Color.WHITE);
                h.tvNewCount.setTypeface(NexaTheme.inter(ctx, 700));
                h.tvNewCount.setBackground(NexaTheme.roundedStrokeShape(
                        accentColor,
                        NexaTheme.bgPlain(darkMode),
                        UiHelper.dp(ctx, 1.5f),
                        UiHelper.dp(ctx, 9)));
            } else {
                h.tvNewCount.setVisibility(View.GONE);
            }
        }
        h.tvName.setTextColor(NexaTheme.inkPrimary(darkMode));
        h.btnMore.setImageTintList(ColorStateList.valueOf(NexaTheme.inkSecondary(darkMode)));

        boolean selectionMode = selectedFolderNames != null && !selectedFolderNames.isEmpty();
        String uKey = f.uniqueKey();
        boolean isSelected = selectedFolderNames != null && (selectedFolderNames.contains(uKey) || (f.name != null && selectedFolderNames.contains(f.name)));

        UiHelper.bindSelectionCheckbox(h.ivSelectCheck, selectionMode, isSelected, accentColor);
        h.btnMore.setVisibility((selectionMode || !showMore) ? View.GONE : View.VISIBLE);

        if (h.root != null) {
            if (isSelected) {
                h.root.setBackgroundColor(NexaTheme.surfaceHover(darkMode));
            } else {
                h.root.setBackgroundResource(R.drawable.bg_row_ripple_gray);
            }
        }
        if (h.divider != null) {
            h.divider.setBackgroundColor(NexaTheme.lineSubtle(darkMode));
            h.divider.setVisibility(pos == items.size() - 1 ? View.INVISIBLE : View.VISIBLE);
        }

        h.itemView.setOnClickListener(v -> {
            if (selectionMode) listener.onToggleSelect(f);
            else listener.onClick(f);
        });
        h.btnMore.setOnClickListener(v -> listener.onMore(f, v));
        h.itemView.setOnLongClickListener(v -> {
            if (selectedFolderNames != null) listener.onToggleSelect(f);
            else if (showMore) listener.onMore(f, h.btnMore);
            return true;
        });
    }

    private static final ThreadLocal<SimpleDateFormat> DISPLAY_DATE_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("MMM d, yyyy", Locale.US);
        }
    };
    private static final ThreadLocal<SimpleDateFormat> SHORT_DATE_FMT = new ThreadLocal<SimpleDateFormat>() {
        @Override protected SimpleDateFormat initialValue() {
            return new SimpleDateFormat("M/d/yy", Locale.US);
        }
    };

    static String formatDisplayDate(long rawTs) {
        if (rawTs <= 0L) return "";
        long ms = rawTs > 1_000_000_000_000L ? rawTs : rawTs * 1000L;
        return DISPLAY_DATE_FMT.get().format(new Date(ms));
    }

    static String formatShortDate(long rawTs) {
        if (rawTs <= 0L) return "";
        long ms = rawTs > 1_000_000_000_000L ? rawTs : rawTs * 1000L;
        return SHORT_DATE_FMT.get().format(new Date(ms));
    }

    @Override public int getItemCount() { return items.size(); }

    static class VH extends RecyclerView.ViewHolder {
        View root, divider;
        TextView tvName, tvCount, tvNewCount, tvFolderDate;
        ImageView btnMore, ivFolderIcon, ivSelectCheck;
        VH(View v) {
            super(v);
            root = v.findViewById(R.id.folderRowRoot);
            divider = v.findViewById(R.id.folderDivider);
            tvName = v.findViewById(R.id.tvFolderName);
            tvCount = v.findViewById(R.id.tvVideoCount);
            tvFolderDate = v.findViewById(R.id.tvFolderDate);
            btnMore = v.findViewById(R.id.btnMoreFolder);
            ivFolderIcon = v.findViewById(R.id.ivFolderIcon);
            tvNewCount = v.findViewById(R.id.tvFolderNewCount);
            ivSelectCheck = v.findViewById(R.id.ivSelectCheck);
        }
    }
}

class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VH> {
    interface OnVideoAction { void onPlay(int pos); void onMore(VideoItem item, View anchor); void onToggleSelect(VideoItem item); }

    private static final String PAYLOAD_META_OR_SELECTION = "meta_sel";

    private static final class VideoSnapshot {
        final String key;
        final String path;
        final String title;
        final long duration;
        final long size;
        final long dateModified;
        final String folderName;
        final long savedPos;
        final boolean watched;
        final boolean completed;
        final boolean fav;
        final boolean selected;
        final boolean selectionMode;
        final boolean activeResume;
        final boolean darkMode;
        final int accentColor;
        final boolean showExt;
        final boolean showBadges;
        final boolean hasSrt;
        final boolean is4k;
        final boolean isLastItem;

        VideoSnapshot(
                VideoItem item,
                long savedPos,
                boolean watched,
                boolean completed,
                boolean fav,
                boolean selected,
                boolean selectionMode,
                boolean activeResume,
                boolean darkMode,
                int accentColor,
                boolean showExt,
                boolean showBadges,
                boolean isLastItem) {
            this.key = selectionKey(item);
            this.path = item.path != null ? item.path : "";
            this.title = item.title != null ? item.title : "";
            this.duration = item.duration;
            this.size = item.size;
            this.dateModified = item.dateModified;
            this.folderName = item.folderName != null ? item.folderName : "";
            this.savedPos = savedPos;
            this.watched = watched;
            this.completed = completed;
            this.fav = fav;
            this.selected = selected;
            this.selectionMode = selectionMode;
            this.activeResume = activeResume;
            this.darkMode = darkMode;
            this.accentColor = accentColor;
            this.showExt = showExt;
            this.showBadges = showBadges;
            this.hasSrt = item.hasSrt;
            this.is4k = item.is4K();
            this.isLastItem = isLastItem;
        }

        boolean sameItem(VideoSnapshot o) {
            return Objects.equals(key, o.key);
        }

        boolean sameThumbSource(VideoSnapshot o) {
            return Objects.equals(key, o.key) && size == o.size && dateModified == o.dateModified;
        }

        boolean sameContents(VideoSnapshot o) {
            return Objects.equals(title, o.title)
                    && duration == o.duration
                    && size == o.size
                    && dateModified == o.dateModified
                    && Objects.equals(folderName, o.folderName)
                    && savedPos == o.savedPos
                    && watched == o.watched
                    && completed == o.completed
                    && fav == o.fav
                    && selected == o.selected
                    && selectionMode == o.selectionMode
                    && activeResume == o.activeResume
                    && darkMode == o.darkMode
                    && accentColor == o.accentColor
                    && showExt == o.showExt
                    && showBadges == o.showBadges
                    && hasSrt == o.hasSrt
                    && is4k == o.is4k
                    && isLastItem == o.isLastItem;
        }
    }

    private final ArrayList<VideoItem> items;
    private ArrayList<VideoSnapshot> snapshots = new ArrayList<>();
    private final HashSet<String> selectedPaths;
    private final PrefsManager prefs;
    private final boolean pickerMode;
    private final boolean isGrid;
    private final OnVideoAction listener;
    private Set<String> watchedSet, favSet, completedSet;
    private int accentColor;
    private boolean darkMode, showBadges, showExt;
    private String activeResumePath = null;
    private static final ExecutorService EXEC = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(20 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount(); }
    };
    private static volatile VaultManager sharedVaultManager;

    private static VaultManager getSharedVaultManager(Context appCtx) {
        VaultManager vm = sharedVaultManager;
        if (vm == null) {
            synchronized (VideoAdapter.class) {
                vm = sharedVaultManager;
                if (vm == null) {
                    vm = new VaultManager(appCtx.getApplicationContext());
                    sharedVaultManager = vm;
                }
            }
        }
        return vm;
    }

    static void clearThumbnailMemoryCache() {
        cache.evictAll();
    }

    static void trimThumbnailMemoryCache() {
        cache.trimToSize(Math.max(0, cache.maxSize() / 2));
    }

    VideoAdapter(ArrayList<VideoItem> items, HashSet<String> selected, PrefsManager prefs, boolean pickerMode, boolean isGrid, OnVideoAction l) {
        this.items = new ArrayList<>(items);
        this.selectedPaths = selected;
        this.prefs = prefs;
        this.pickerMode = pickerMode;
        this.isGrid = isGrid;
        this.listener = l;
        refreshPrefs();
        this.snapshots = captureSnapshots(this.items);
    }

    boolean isPickerMode() {
        return pickerMode;
    }

    void setActiveResumePath(String path) {
        this.activeResumePath = path;
    }

    void refreshPrefs() {
        this.watchedSet = prefs.getWatchedSnapshot();
        this.favSet = prefs.getFavorites();
        this.completedSet = prefs.getCompletedSnapshot();
        this.accentColor = prefs.getAccentColor();
        this.darkMode = prefs.isDarkMode();
        this.showBadges = prefs.isShowVideoBadges();
        this.showExt = prefs.isShowExt();
    }

    private ArrayList<VideoSnapshot> captureSnapshots(List<VideoItem> list) {
        ArrayList<VideoSnapshot> out = new ArrayList<>(list.size());
        boolean selectionMode = pickerMode || !selectedPaths.isEmpty();
        int count = list.size();
        for (int i = 0; i < count; i++) {
            VideoItem item = list.get(i);
            long savedPos = (!item.isVaultItem && item.path != null) ? prefs.getPosition(item.path) : 0L;
            boolean isWatched = item.path != null && watchedSet != null && watchedSet.contains(item.path);
            boolean isCompleted = item.path != null && completedSet != null && completedSet.contains(item.path);
            boolean isFav = item.path != null && favSet != null && favSet.contains(item.path);
            boolean isSelected = selectedPaths.contains(selectionKey(item));
            boolean isActiveResume = activeResumePath != null && activeResumePath.equals(item.path);
            out.add(new VideoSnapshot(
                    item, savedPos, isWatched, isCompleted, isFav, isSelected,
                    selectionMode, isActiveResume, darkMode, accentColor,
                    showExt, showBadges, i == count - 1
            ));
        }
        return out;
    }

    void submitList(List<VideoItem> nextItems) {
        refreshPrefs();
        final ArrayList<VideoSnapshot> oldSnaps = this.snapshots;
        final ArrayList<VideoItem> copy = new ArrayList<>(nextItems);
        final ArrayList<VideoSnapshot> newSnaps = captureSnapshots(copy);
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldSnaps.size(); }
            @Override public int getNewListSize() { return newSnaps.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldSnaps.get(oldPos).sameItem(newSnaps.get(newPos));
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                return oldSnaps.get(oldPos).sameContents(newSnaps.get(newPos));
            }
            @Override public Object getChangePayload(int oldPos, int newPos) {
                if (oldSnaps.get(oldPos).sameThumbSource(newSnaps.get(newPos))) {
                    return PAYLOAD_META_OR_SELECTION;
                }
                return null;
            }
        });
        this.items.clear();
        this.items.addAll(copy);
        this.snapshots = newSnaps;
        diff.dispatchUpdatesTo(this);
    }

    static String vaultThumbnailCacheKey(@Nullable String vaultFileName, long size, long dateModified) {
        return ThumbnailCache.buildCacheKey("vault://" + (vaultFileName == null ? "" : vaultFileName), size, dateModified);
    }

    static void invalidateThumbnail(@Nullable String cacheKey) {
        if (cacheKey != null) {
            cache.remove(cacheKey);
        }
    }

    public static void loadThumbnail(Context ctx, VideoItem item, ImageView iv) {
        loadThumbnail(ctx, item, iv, null);
    }

    public static void loadThumbnail(Context ctx, VideoItem item, ImageView iv, View placeholder) {
        if (ctx == null || item == null || iv == null) return;
        final boolean isVault = item.isVaultItem;
        if (isVault) {
            if (item.vaultFileName == null || item.vaultFileName.isEmpty()) {
                iv.setTag(null);
                iv.setImageBitmap(null);
                if (placeholder != null) placeholder.setVisibility(View.VISIBLE);
                return;
            }
        } else if (item.path == null) {
            iv.setTag(null);
            iv.setImageBitmap(null);
            if (placeholder != null) placeholder.setVisibility(View.VISIBLE);
            return;
        }
        final String path = isVault ? null : item.path;
        final String key = isVault
                ? vaultThumbnailCacheKey(item.vaultFileName, item.size, item.dateModified)
                : ThumbnailCache.buildCacheKey(path, item.size, item.dateModified);
        iv.setTag(key);
        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            if (placeholder != null) placeholder.setVisibility(View.GONE);
            return;
        }
        iv.setImageBitmap(null);
        if (placeholder != null) placeholder.setVisibility(View.VISIBLE);
        final Context appCtx = ctx.getApplicationContext();
        EXEC.execute(() -> {
            Bitmap b = ThumbnailCache.getFromDisk(appCtx, key);
            boolean fromDisk = (b != null);
            if (b == null && isVault) {
                MediaDataSource mds = getSharedVaultManager(appCtx).openMediaDataSource(item);
                if (mds != null) {
                    MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                    try {
                        mmr.setDataSource(mds);
                        Bitmap frame = mmr.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (frame != null) {
                            b = ThumbnailCache.scaleProportionally(frame, ThumbnailCache.MAX_THUMB_DIM_PX);
                            if (b != frame) frame.recycle();
                        }
                    } catch (Exception ignored) {
                    } finally {
                        try { mmr.release(); } catch (Exception ignored) {}
                        try { mds.close(); } catch (Exception ignored) {}
                    }
                }
            } else if (b == null) {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && item.id != null) {
                        b = appCtx.getContentResolver().loadThumbnail(
                                ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, Long.parseLong(item.id)),
                                new Size(ThumbnailCache.MAX_THUMB_DIM_PX, ThumbnailCache.MAX_THUMB_DIM_PX), null);
                    }
                } catch (Exception ignored) {}
                if (b == null && path != null && !path.startsWith("content://")) {
                    try {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            b = ThumbnailUtils.createVideoThumbnail(new File(path),
                                    new Size(ThumbnailCache.MAX_THUMB_DIM_PX, ThumbnailCache.MAX_THUMB_DIM_PX), null);
                        } else {
                            b = ThumbnailUtils.createVideoThumbnail(path, MediaStore.Images.Thumbnails.MINI_KIND);
                        }
                    } catch (Exception ignored) {}
                }
                if (b == null && path != null) {
                    MediaMetadataRetriever mmr = new MediaMetadataRetriever();
                    try {
                        if (path.startsWith("content://")) mmr.setDataSource(appCtx, Uri.parse(path));
                        else mmr.setDataSource(path);
                        Bitmap frame = mmr.getFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
                        if (frame != null) {
                            b = ThumbnailCache.scaleProportionally(frame, ThumbnailCache.MAX_THUMB_DIM_PX);
                            if (b != frame) frame.recycle();
                        }
                    } catch (Exception ignored) {} finally {
                        try { mmr.release(); } catch (Exception ignored) {}
                    }
                } else if (b != null) {
                    Bitmap scaled = ThumbnailCache.scaleProportionally(b, ThumbnailCache.MAX_THUMB_DIM_PX);
                    if (scaled != b) {
                        b.recycle();
                        b = scaled;
                    }
                }
            }
            if (b != null) {
                cache.put(key, b);
                if (!fromDisk) {
                    ThumbnailCache.putToDiskAsync(appCtx, key, b);
                }
                final Bitmap fb = b;
                MAIN.post(() -> {
                    if (key.equals(iv.getTag())) {
                        iv.setImageBitmap(fb);
                        if (placeholder != null) placeholder.setVisibility(View.GONE);
                    }
                });
            }
        });
    }

    @NonNull @Override public VH onCreateViewHolder(@NonNull ViewGroup p, int vt) {
        int layout = isGrid ? R.layout.item_video_grid : R.layout.item_video;
        return new VH(LayoutInflater.from(p.getContext()).inflate(layout, p, false));
    }

    @Override public void onBindViewHolder(@NonNull VH h, int pos, @NonNull List<Object> payloads) {
        if (!payloads.isEmpty()) {
            bindMetaAndSelection(h, pos, false);
            return;
        }
        onBindViewHolder(h, pos);
    }

    @Override public void onBindViewHolder(@NonNull VH h, int pos) {
        bindMetaAndSelection(h, pos, true);
    }

    private void bindMetaAndSelection(@NonNull VH h, int pos, boolean reloadThumbnail) {
        Context ctx = h.itemView.getContext();
        VideoItem item = items.get(pos);
        String name = item.title != null ? item.title : "Video";
        int extDot = name.lastIndexOf('.');
        if (!showExt && extDot > 0) name = name.substring(0, extDot);
        h.tvTitle.setText(name);
        h.tvTitle.setTypeface(NexaTheme.inter(ctx, 600));
        h.tvMeta.setTypeface(NexaTheme.inter(ctx, 400));

        long saved = !item.isVaultItem && item.path != null ? prefs.getPosition(item.path) : 0;
        boolean hasProgress = saved > 1000 && item.duration > 0;
        boolean isActiveResume = activeResumePath != null && activeResumePath.equals(item.path);
        h.tvTitle.setTextColor(isActiveResume ? accentColor : NexaTheme.inkPrimary(darkMode));

        boolean isWatched = item.path != null && watchedSet.contains(item.path);
        boolean isCompleted = item.path != null && completedSet != null && completedSet.contains(item.path);
        boolean isFav = item.path != null && favSet.contains(item.path);

        if (h.thumbContainer != null) {
            h.thumbContainer.setBackgroundColor(NexaTheme.thumbBg(darkMode));
        }
        if (h.tvBadgeNew != null) {
            h.tvBadgeNew.setVisibility(showBadges && item.isNew() && !item.isVaultItem && !isWatched && !isCompleted ? View.VISIBLE : View.GONE);
        }
        if (h.tvBadgeSrt != null) {
            boolean showSrt = showBadges && item.hasSrt && !item.isVaultItem && !item.isAudioOnly;
            h.tvBadgeSrt.setVisibility(showSrt ? View.VISIBLE : View.GONE);
            if (showSrt) {
                h.tvBadgeSrt.setTextColor(accentColor);
                h.tvBadgeSrt.setBackground(NexaTheme.roundedShape(prefs.getAccentSoftColor(), UiHelper.dp(ctx, 4)));
            }
        }
        if (h.tvBadge4k != null) {
            boolean show4k = showBadges && item.is4K() && !item.isVaultItem && !item.isAudioOnly;
            h.tvBadge4k.setVisibility(show4k ? View.VISIBLE : View.GONE);
            if (show4k) {
                h.tvBadge4k.setTextColor(0xFFFFFFFF);
                h.tvBadge4k.setBackground(NexaTheme.roundedShape(accentColor, UiHelper.dp(ctx, 4)));
            }
        }
        if (h.ivCompletedBadge != null) {
            boolean showCompleted = showBadges && isCompleted && !item.isVaultItem;
            h.ivCompletedBadge.setVisibility(showCompleted ? View.VISIBLE : View.GONE);
            if (showCompleted) {
                h.ivCompletedBadge.setImageTintList(ColorStateList.valueOf(accentColor));
            }
        }
        if (h.tvThumbDuration != null) {
            if (isGrid && item.duration > 0L) {
                h.tvThumbDuration.setText(fmt(item.duration));
                h.tvThumbDuration.setVisibility(View.VISIBLE);
            } else {
                h.tvThumbDuration.setVisibility(View.GONE);
            }
        }
        if (h.ivFavStar != null) {
            h.ivFavStar.setVisibility(!item.isVaultItem && isFav ? View.VISIBLE : View.GONE);
        }

        if (hasProgress) {
            h.thumbProgressTrack.setVisibility(View.VISIBLE);
            h.thumbProgressFill.setBackgroundColor(accentColor);
            float ratio = Math.max(0.04f, Math.min(1f, saved / (float) item.duration));
            h.thumbProgressFill.setPivotX(0f);
            h.thumbProgressFill.setScaleX(ratio);
        } else if (isCompleted && item.duration > 0) {
            h.thumbProgressTrack.setVisibility(View.VISIBLE);
            h.thumbProgressFill.setBackgroundColor(accentColor);
            h.thumbProgressFill.setPivotX(0f);
            h.thumbProgressFill.setScaleX(1f);
        } else {
            h.thumbProgressTrack.setVisibility(View.GONE);
        }

        StringBuilder meta = new StringBuilder();
        meta.append(fmt(item.duration));
        if (item.isVaultItem) {
            meta.append(" • Encrypted");
        } else {
            if (item.size > 0L) meta.append(" • ").append(formatBytesCompact(item.size));
            if (item.folderName != null && !item.folderName.trim().isEmpty()) {
                meta.append(" • ").append(item.folderName.trim());
            }
        }
        h.tvMeta.setText(meta.toString());
        h.tvMeta.setTextColor(isActiveResume ? accentColor : NexaTheme.inkSecondary(darkMode));
        h.btnMore.setImageTintList(ColorStateList.valueOf(NexaTheme.inkSecondary(darkMode)));

        boolean selectionMode = pickerMode || !selectedPaths.isEmpty();
        boolean isSelected = selectedPaths.contains(selectionKey(item));
        UiHelper.bindSelectionCheckbox(h.ivSelectCheck, selectionMode, isSelected, accentColor);
        if (h.root != null) {
            if (isSelected) {
                h.root.setBackgroundColor(NexaTheme.surfaceHover(darkMode));
            } else {
                h.root.setBackgroundResource(R.drawable.bg_row_ripple_gray);
            }
        }
        if (h.divider != null) {
            h.divider.setBackgroundColor(NexaTheme.lineSubtle(darkMode));
            h.divider.setVisibility(pos == items.size() - 1 ? View.INVISIBLE : View.VISIBLE);
        }
        h.btnMore.setVisibility(selectionMode ? View.GONE : View.VISIBLE);
        if (reloadThumbnail) {
            loadThumbnail(ctx, item, h.ivThumb, h.ivAudioPlaceIcon);
        }

        h.itemView.setOnClickListener(v -> {
            if (selectionMode) listener.onToggleSelect(item);
            else {
                int p = h.getBindingAdapterPosition();
                if (p != RecyclerView.NO_POSITION) listener.onPlay(p);
            }
        });
        h.itemView.setOnLongClickListener(v -> { listener.onToggleSelect(item); return true; });
        h.btnMore.setOnClickListener(v -> listener.onMore(item, v));
    }

    @Override public int getItemCount() { return items.size(); }

    static String selectionKey(VideoItem item) {
        if (item == null) return "";
        if (item.isVaultItem && item.vaultFileName != null && !item.vaultFileName.isEmpty()) {
            return item.vaultFileName;
        }
        return item.path != null ? item.path : "";
    }

    static String formatBytesCompact(long bytes) {
        if (bytes <= 0L) return "0 MB";
        double mb = bytes / (1024.0 * 1024.0);
        if (mb >= 1024.0) return String.format(Locale.US, "%.2f GB", mb / 1024.0);
        return String.format(Locale.US, "%d MB", Math.max(1, Math.round(mb)));
    }

    private String fmt(long ms) {
        if (ms <= 0) return "00:00";
        long s = ms / 1000, hr = s / 3600, m = (s % 3600) / 60, sc = s % 60;
        return hr > 0 ? String.format(Locale.US, "%d:%02d:%02d", hr, m, sc) : String.format(Locale.US, "%02d:%02d", m, sc);
    }

    static class VH extends RecyclerView.ViewHolder {
        View root, thumbProgressTrack, thumbProgressFill, thumbContainer, divider;
        ImageView ivThumb, ivAudioPlaceIcon, btnMore, ivFavStar, ivCompletedBadge, ivSelectCheck;
        TextView tvTitle, tvBadgeNew, tvBadgeSrt, tvBadge4k, tvMeta, tvThumbDuration, tvVideoDate;
        VH(View v) {
            super(v);
            root = v.findViewById(R.id.videoRowRoot);
            divider = v.findViewById(R.id.videoDivider);
            thumbContainer = v.findViewById(R.id.thumbContainer);
            if (thumbContainer != null) {
                final float radius = 10f * v.getResources().getDisplayMetrics().density;
                thumbContainer.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                    }
                });
                thumbContainer.setClipToOutline(true);
            }
            ivThumb = v.findViewById(R.id.ivThumb);
            ivAudioPlaceIcon = v.findViewById(R.id.ivAudioPlaceIcon);
            btnMore = v.findViewById(R.id.btnMoreVideo);
            ivSelectCheck = v.findViewById(R.id.ivSelectCheck);
            tvTitle = v.findViewById(R.id.tvVideoTitle);
            tvBadgeNew = v.findViewById(R.id.tvBadgeNew);
            tvBadgeSrt = v.findViewById(R.id.tvBadgeSrt);
            tvBadge4k = v.findViewById(R.id.tvBadge4k);
            tvMeta = v.findViewById(R.id.tvVideoMeta);
            tvThumbDuration = v.findViewById(R.id.tvThumbDuration);
            tvVideoDate = v.findViewById(R.id.tvVideoDate);
            ivFavStar = v.findViewById(R.id.ivFavStar);
            ivCompletedBadge = v.findViewById(R.id.ivCompletedBadge);
            thumbProgressTrack = v.findViewById(R.id.thumbProgressTrack);
            thumbProgressFill = v.findViewById(R.id.thumbProgressFill);
            if (thumbProgressFill != null) {
                ViewGroup.LayoutParams lp = thumbProgressFill.getLayoutParams();
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                thumbProgressFill.setLayoutParams(lp);
                thumbProgressFill.setPivotX(0f);
            }
        }
    }
}
