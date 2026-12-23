package com.nexaplay.video;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ThumbnailCache {
    public static final int MAX_THUMB_DIM_PX = 320;
    private static final long MAX_DISK_CACHE_BYTES = 64L * 1024L * 1024L;
    private static final String DIR_NAME = "thumbs";

    private static final int TRIM_WRITE_INTERVAL = 20;
    private static final long TRIM_BYTES_INTERVAL = 2L * 1024L * 1024L;
    private static int pendingTrimWrites = 0;
    private static long pendingTrimBytes = 0L;

    private static final ExecutorService DISK_WRITE_EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "zynk-thumb-disk");
        t.setDaemon(true);
        return t;
    });

    private ThumbnailCache() {}

    public static File getCacheDir(Context ctx) {
        File dir = new File(ctx.getApplicationContext().getCacheDir(), DIR_NAME);
        if (!dir.exists()) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        }
        return dir;
    }

    public static String buildCacheKey(String path, long size, long dateModified) {
        String raw = (path == null ? "" : path) + "|" + size + "|" + dateModified;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(Character.forDigit((b >> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception ignored) {
            return Integer.toHexString(raw.hashCode()) + "_" + Math.abs(size);
        }
    }

    public static Bitmap scaleProportionally(Bitmap src, int maxDimPx) {
        if (src == null) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= 0 || h <= 0) return src;
        int maxSide = Math.max(w, h);
        if (maxSide <= maxDimPx) return src;
        float ratio = maxDimPx / (float) maxSide;
        int targetW = Math.max(1, Math.round(w * ratio));
        int targetH = Math.max(1, Math.round(h * ratio));
        return Bitmap.createScaledBitmap(src, targetW, targetH, true);
    }

    public static Bitmap getFromDisk(Context ctx, String cacheKey) {
        if (ctx == null || cacheKey == null || cacheKey.isEmpty()) return null;
        File file = new File(getCacheDir(ctx), cacheKey + ".jpg");
        if (!file.isFile() || file.length() <= 0L) return null;
        try {
            Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (bmp != null) {
                // Touch timestamp for LRU ordering at most once per hour to avoid flash write churn
                long now = System.currentTimeMillis();
                if (now - file.lastModified() > 3_600_000L) {
                    //noinspection ResultOfMethodCallIgnored
                    file.setLastModified(now);
                }
                return bmp;
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static void putToDiskAsync(Context ctx, String cacheKey, Bitmap bmp) {
        if (ctx == null || cacheKey == null || cacheKey.isEmpty() || bmp == null || bmp.isRecycled()) return;
        final Context appCtx = ctx.getApplicationContext();
        DISK_WRITE_EXEC.execute(() -> putToDiskSync(appCtx, cacheKey, bmp));
    }

    public static void putToDiskSync(Context ctx, String cacheKey, Bitmap bmp) {
        if (ctx == null || cacheKey == null || cacheKey.isEmpty() || bmp == null || bmp.isRecycled()) return;
        File dir = getCacheDir(ctx);
        File tmp = new File(dir, cacheKey + ".tmp");
        File dest = new File(dir, cacheKey + ".jpg");
        try {
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                bmp.compress(Bitmap.CompressFormat.JPEG, 85, fos);
                fos.flush();
            }
            if (dest.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(dest);
            maybeTrimDiskCache(dir, dest.length());
        } catch (Exception ignored) {
            if (tmp.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static synchronized void maybeTrimDiskCache(File dir, long writtenBytes) {
        pendingTrimWrites++;
        pendingTrimBytes += Math.max(0L, writtenBytes);
        if (pendingTrimWrites >= TRIM_WRITE_INTERVAL || pendingTrimBytes >= TRIM_BYTES_INTERVAL) {
            pendingTrimWrites = 0;
            pendingTrimBytes = 0L;
            trimDiskCacheIfNeeded(dir, MAX_DISK_CACHE_BYTES);
        }
    }

    public static void trimDiskCacheIfNeeded(File dir, long maxBytes) {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) return;
        long total = 0L;
        for (File f : files) {
            if (f.isFile()) total += f.length();
        }
        if (total <= maxBytes) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= maxBytes) break;
            if (f.isFile()) {
                long len = f.length();
                if (f.delete()) {
                    total -= len;
                }
            }
        }
    }

    public static long getDiskCacheSizeBytes(Context ctx) {
        if (ctx == null) return 0L;
        File[] files = getCacheDir(ctx).listFiles();
        if (files == null) return 0L;
        long total = 0L;
        for (File f : files) {
            if (f.isFile()) total += f.length();
        }
        return total;
    }

    public static void clearDiskCache(Context ctx) {
        if (ctx == null) return;
        synchronized (ThumbnailCache.class) {
            pendingTrimWrites = 0;
            pendingTrimBytes = 0L;
        }
        File[] files = getCacheDir(ctx).listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isFile()) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    public static void removeFromDisk(Context ctx, String cacheKey) {
        if (ctx == null || cacheKey == null || cacheKey.isEmpty()) return;
        File file = new File(getCacheDir(ctx), cacheKey + ".jpg");
        if (file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }
}
