package com.nexaplay.video;

import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import androidx.annotation.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.channels.FileChannel;
import java.security.Key;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

public class VaultManager {
    private static final String PREF = "nexa_vault_prefs", KEY_ALIAS = "NexaPlayVaultAESGCMv2";
    private static final byte[] MAGIC_V4 = new byte[]{'N', 'X', 'V', '4'};
    private static final byte[] MAGIC_V3 = new byte[]{'N', 'X', 'V', '3'};
    private static final byte[] MAGIC_H2 = new byte[]{'N', 'X', 'H', '2'};
    private static final byte[] MAGIC_C2 = new byte[]{'N', 'X', 'C', '2'};
    public static final String RESTORE_FOLDER_NAME = "Zynk Vault";
    public static final int MAX_PIN_ATTEMPTS = 10;
    public static final long LOCKOUT_DURATION_MS = 60_000L;
    public static final int MAX_RECOVERY_ATTEMPTS = 5;
    public static final long RECOVERY_LOCKOUT_DURATION_MS = 60_000L;
    private static final int STREAM_BUF_BYTES = 1024 * 1024; // 1 MB zero-alloc AES-CTR streaming buffer
    private static final String TAG = "VaultManager";
    private static final Object PFD_THREAD_LOCK = new Object();
    private static HandlerThread sharedPfdThread;
    private static Handler sharedPfdHandler;
    private final Context context;
    private final SharedPreferences prefs;
    @Nullable private final SecretKey testKeyOverride;
    @Nullable private volatile String lastStreamError;

    private static Handler getSharedPfdHandler() {
        synchronized (PFD_THREAD_LOCK) {
            if (sharedPfdThread == null || !sharedPfdThread.isAlive()) {
                sharedPfdThread = new HandlerThread("zynk-vault-pfd");
                sharedPfdThread.setDaemon(true);
                sharedPfdThread.start();
                sharedPfdHandler = new Handler(sharedPfdThread.getLooper());
            }
            return sharedPfdHandler;
        }
    }

    public static final class LockOutcome {
        public enum Status {
            LOCKED_AND_REMOVED,
            LOCKED_PENDING_DELETE,
            FAILED
        }

        public final Status status;
        public final VideoItem item;
        @Nullable public final String vaultFileName;
        @Nullable public final Uri mediaStoreUri;
        @Nullable public final PendingIntent pendingDeleteIntent;

        public LockOutcome(
                Status status,
                VideoItem item,
                @Nullable String vaultFileName,
                @Nullable Uri mediaStoreUri,
                @Nullable PendingIntent pendingDeleteIntent) {
            this.status = status;
            this.item = item;
            this.vaultFileName = vaultFileName;
            this.mediaStoreUri = mediaStoreUri;
            this.pendingDeleteIntent = pendingDeleteIntent;
        }
    }

    public static final class PinCheckResult {
        public final boolean success;
        public final boolean lockedOut;
        public final long lockoutRemainingMs;
        public final int attemptsUsed;
        public final int remainingAttempts;

        public PinCheckResult(boolean success, boolean lockedOut, long lockoutRemainingMs, int attemptsUsed, int remainingAttempts) {
            this.success = success;
            this.lockedOut = lockedOut;
            this.lockoutRemainingMs = lockoutRemainingMs;
            this.attemptsUsed = attemptsUsed;
            this.remainingAttempts = remainingAttempts;
        }
    }

    public static final class RestoreResult {
        public final boolean success;
        public final boolean relocated;
        @Nullable public final String displayPath;

        public RestoreResult(boolean success, boolean relocated, @Nullable String displayPath) {
            this.success = success;
            this.relocated = relocated;
            this.displayPath = displayPath;
        }
    }

    public VaultManager(Context ctx) {
        this(ctx, null);
    }

    private VaultManager(Context ctx, @Nullable SecretKey testKeyOverride) {
        context = ctx.getApplicationContext();
        prefs = context.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        this.testKeyOverride = testKeyOverride;
    }

    static VaultManager createForTests(Context ctx, SecretKey testKey) {
        return new VaultManager(ctx, testKey);
    }

    public boolean hasPin() { return prefs.contains("pin_hash"); }

    public void setPin(String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs.edit().putString("pin_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("pin_hash", hashPin(pin, salt))
                .putInt("pin_fail_count", 0)
                .putLong("pin_lock_until_ms", 0L)
                .putLong("pin_lock_until_elapsed_ms", 0L)
                .commit();
        getOrCreateGcmKey();
    }

    public boolean verifyPin(String pin) {
        String s = prefs.getString("pin_salt", null);
        if (s != null) {
            try {
                return MessageDigest.isEqual(
                        prefs.getString("pin_hash", "").getBytes("UTF-8"),
                        hashPin(pin, Base64.decode(s, Base64.NO_WRAP)).getBytes("UTF-8"));
            } catch (Exception ignored) { return false; }
        }
        boolean leg = prefs.getString("pin_hash", "").equals(sha256(pin));
        if (leg) setPin(pin);
        return leg;
    }

    public int getFailedPinAttempts() {
        return Math.max(0, prefs.getInt("pin_fail_count", 0));
    }

    public int getRemainingPinAttempts() {
        return Math.max(0, MAX_PIN_ATTEMPTS - getFailedPinAttempts());
    }

    public long getLockoutRemainingMs() {
        long untilElapsed = prefs.getLong("pin_lock_until_elapsed_ms", 0L);
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        if (untilElapsed > 0L) {
            // Handle reboot (elapsedRealtime restarted from 0 below saved wall-clock sanity window)
            long rem = untilElapsed - nowElapsed;
            if (rem > 0L && rem <= LOCKOUT_DURATION_MS + 5_000L) {
                return rem;
            }
            if (rem <= 0L) {
                prefs.edit()
                        .putLong("pin_lock_until_elapsed_ms", 0L)
                        .putLong("pin_lock_until_ms", 0L)
                        .commit();
                return 0L;
            }
            // Reboot detected: fall through to wall-clock fallback capped at LOCKOUT_DURATION_MS
        }
        long untilWall = prefs.getLong("pin_lock_until_ms", 0L);
        if (untilWall <= 0L) return 0L;
        long remWall = untilWall - System.currentTimeMillis();
        if (remWall <= 0L) {
            prefs.edit()
                    .putLong("pin_lock_until_elapsed_ms", 0L)
                    .putLong("pin_lock_until_ms", 0L)
                    .commit();
            return 0L;
        }
        long clamped = Math.min(remWall, LOCKOUT_DURATION_MS);
        prefs.edit().putLong("pin_lock_until_elapsed_ms", nowElapsed + clamped).commit();
        return clamped;
    }

    public void resetPinLockout() {
        prefs.edit()
                .putInt("pin_fail_count", 0)
                .putLong("pin_lock_until_ms", 0L)
                .putLong("pin_lock_until_elapsed_ms", 0L)
                .commit();
    }

    public PinCheckResult checkPinWithLockout(String pin) {
        long lockedMs = getLockoutRemainingMs();
        if (lockedMs > 0L) {
            int fails = getFailedPinAttempts();
            return new PinCheckResult(false, true, lockedMs, fails, 0);
        }
        if (verifyPin(pin)) {
            resetPinLockout();
            return new PinCheckResult(true, false, 0L, 0, MAX_PIN_ATTEMPTS);
        }
        int nextFails = getFailedPinAttempts() + 1;
        if (nextFails >= MAX_PIN_ATTEMPTS) {
            long untilWall = System.currentTimeMillis() + LOCKOUT_DURATION_MS;
            long untilElapsed = android.os.SystemClock.elapsedRealtime() + LOCKOUT_DURATION_MS;
            prefs.edit()
                    .putInt("pin_fail_count", nextFails)
                    .putLong("pin_lock_until_ms", untilWall)
                    .putLong("pin_lock_until_elapsed_ms", untilElapsed)
                    .commit();
            return new PinCheckResult(false, true, LOCKOUT_DURATION_MS, nextFails, 0);
        }
        prefs.edit().putInt("pin_fail_count", nextFails).commit();
        return new PinCheckResult(false, false, 0L, nextFails, MAX_PIN_ATTEMPTS - nextFails);
    }

    public boolean hasRecoverySecret() {
        String h = prefs.getString("recovery_hash", null);
        String s = prefs.getString("recovery_salt", null);
        return h != null && !h.isEmpty() && s != null && !s.isEmpty();
    }

    public void setRecoverySecret(String secret) {
        if (secret == null) return;
        String clean = secret.trim();
        if (clean.length() < 4) return;
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        prefs.edit()
                .putString("recovery_salt", Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString("recovery_hash", hashPin(clean, salt))
                .putInt("recovery_fail_count", 0)
                .putLong("recovery_lock_until_ms", 0L)
                .putLong("recovery_lock_until_elapsed_ms", 0L)
                .commit();
    }

    public int getFailedRecoveryAttempts() {
        return Math.max(0, prefs.getInt("recovery_fail_count", 0));
    }

    public int getRemainingRecoveryAttempts() {
        return Math.max(0, MAX_RECOVERY_ATTEMPTS - getFailedRecoveryAttempts());
    }

    public long getRecoveryLockoutRemainingMs() {
        long untilElapsed = prefs.getLong("recovery_lock_until_elapsed_ms", 0L);
        long nowElapsed = android.os.SystemClock.elapsedRealtime();
        if (untilElapsed > 0L) {
            long rem = untilElapsed - nowElapsed;
            if (rem > 0L && rem <= RECOVERY_LOCKOUT_DURATION_MS + 5_000L) {
                return rem;
            }
            if (rem <= 0L) {
                prefs.edit()
                        .putLong("recovery_lock_until_elapsed_ms", 0L)
                        .putLong("recovery_lock_until_ms", 0L)
                        .commit();
                return 0L;
            }
        }
        long untilWall = prefs.getLong("recovery_lock_until_ms", 0L);
        if (untilWall <= 0L) return 0L;
        long remWall = untilWall - System.currentTimeMillis();
        if (remWall <= 0L) {
            prefs.edit()
                    .putLong("recovery_lock_until_elapsed_ms", 0L)
                    .putLong("recovery_lock_until_ms", 0L)
                    .commit();
            return 0L;
        }
        long clamped = Math.min(remWall, RECOVERY_LOCKOUT_DURATION_MS);
        prefs.edit().putLong("recovery_lock_until_elapsed_ms", nowElapsed + clamped).commit();
        return clamped;
    }

    public void resetRecoveryLockout() {
        prefs.edit()
                .putInt("recovery_fail_count", 0)
                .putLong("recovery_lock_until_ms", 0L)
                .putLong("recovery_lock_until_elapsed_ms", 0L)
                .commit();
    }

    public PinCheckResult checkRecoveryWithLockout(String secret) {
        long lockedMs = getRecoveryLockoutRemainingMs();
        if (lockedMs > 0L) {
            return new PinCheckResult(false, true, lockedMs, getFailedRecoveryAttempts(), 0);
        }
        if (verifyRecoverySecret(secret)) {
            resetRecoveryLockout();
            return new PinCheckResult(true, false, 0L, 0, MAX_RECOVERY_ATTEMPTS);
        }
        int nextFails = getFailedRecoveryAttempts() + 1;
        if (nextFails >= MAX_RECOVERY_ATTEMPTS) {
            long untilWall = System.currentTimeMillis() + RECOVERY_LOCKOUT_DURATION_MS;
            long untilElapsed = android.os.SystemClock.elapsedRealtime() + RECOVERY_LOCKOUT_DURATION_MS;
            prefs.edit()
                    .putInt("recovery_fail_count", nextFails)
                    .putLong("recovery_lock_until_ms", untilWall)
                    .putLong("recovery_lock_until_elapsed_ms", untilElapsed)
                    .commit();
            return new PinCheckResult(false, true, RECOVERY_LOCKOUT_DURATION_MS, nextFails, 0);
        }
        prefs.edit().putInt("recovery_fail_count", nextFails).commit();
        return new PinCheckResult(false, false, 0L, nextFails, MAX_RECOVERY_ATTEMPTS - nextFails);
    }

    public boolean verifyRecoverySecret(String secret) {
        if (secret == null) return false;
        String clean = secret.trim();
        if (clean.isEmpty()) return false;
        String s = prefs.getString("recovery_salt", null);
        String h = prefs.getString("recovery_hash", null);
        if (s == null || h == null) return false;
        try {
            return MessageDigest.isEqual(
                    h.getBytes("UTF-8"),
                    hashPin(clean, Base64.decode(s, Base64.NO_WRAP)).getBytes("UTF-8"));
        } catch (Exception ignored) {
            return false;
        }
    }

    private String hashPin(String pin, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, 65536, 256);
            byte[] out = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            spec.clearPassword();
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 unavailable for PIN hashing", e);
        }
    }

    private String sha256(String in) {
        try {
            byte[] b = MessageDigest.getInstance("SHA-256").digest(in.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte x : b) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) { return ""; }
    }

    private SecretKey getOrCreateGcmKey() {
        if (testKeyOverride != null) return testKeyOverride;
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            Key k = ks.getKey(KEY_ALIAS, null);
            if (k instanceof SecretKey) return (SecretKey) k;
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            return kg.generateKey();
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private void storeWrappedFastMasterKey(byte[] rawKey) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, getOrCreateGcmKey());
            byte[] iv = c.getIV();
            byte[] enc = c.doFinal(rawKey);
            prefs.edit()
                    .putString("fast_ctr_key_enc", Base64.encodeToString(enc, Base64.NO_WRAP))
                    .putString("fast_ctr_key_iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                    .remove("fast_ctr_key")
                    .commit();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to wrap vault master key", e);
        }
    }

    private SecretKey getFastMasterKey() {
        String encB64 = prefs.getString("fast_ctr_key_enc", null);
        String ivB64 = prefs.getString("fast_ctr_key_iv", null);
        if (encB64 != null && ivB64 != null) {
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(),
                        new GCMParameterSpec(128, Base64.decode(ivB64, Base64.NO_WRAP)));
                byte[] raw = c.doFinal(Base64.decode(encB64, Base64.NO_WRAP));
                return new SecretKeySpec(raw, "AES");
            } catch (Exception e) {
                throw new IllegalStateException("Failed to unwrap vault master key", e);
            }
        }
        String legacyB64 = prefs.getString("fast_ctr_key", null);
        if (legacyB64 != null) {
            byte[] raw = Base64.decode(legacyB64, Base64.NO_WRAP);
            storeWrappedFastMasterKey(raw);
            return new SecretKeySpec(raw, "AES");
        }
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        storeWrappedFastMasterKey(k);
        return new SecretKeySpec(k, "AES");
    }

    SecretKey getFastMasterKeyForTests() {
        return getFastMasterKey();
    }

    private File getVaultDir() {
        File d = new File(context.getFilesDir(), "vault");
        if (!d.exists()) { d.mkdirs(); try { new File(d, ".nomedia").createNewFile(); } catch (Exception ignored) {} }
        return d;
    }

    private File getPublicVaultDir() {
        // Legacy read/restore lookup only (new files are stored exclusively in app-private filesDir/vault)
        return new File(Environment.getExternalStorageDirectory(), ".NexaVault");
    }

    public boolean encryptIntoVault(VideoItem item) {
        LockOutcome out = lockVideoIntoVault(item);
        if (out.status == LockOutcome.Status.LOCKED_AND_REMOVED) {
            return true;
        }
        if (out.status == LockOutcome.Status.LOCKED_PENDING_DELETE && out.vaultFileName != null) {
            deleteVaultByFileName(out.vaultFileName);
        }
        return false;
    }

    public boolean encryptImportedFile(VideoItem item, File srcCopy) {
        if (item == null || srcCopy == null || !srcCopy.isFile()) return false;
        String encName = "v_" + UUID.randomUUID().toString().replace("-", "") + ".nexa";
        File dst = new File(getVaultDir(), encName);
        if (!encryptFileSinglePass(srcCopy, dst)) {
            dst.delete();
            return false;
        }
        saveMeta(item, encName);
        return true;
    }

    public LockOutcome lockVideoIntoVault(VideoItem item) {
        if (item == null || item.path == null || item.path.isEmpty()) {
            return new LockOutcome(LockOutcome.Status.FAILED, item, null, null, null);
        }
        boolean isSaf = item.path.startsWith("content://");
        Uri resolvedUri = resolveMediaStoreUri(item);

        String encName = "v_" + UUID.randomUUID().toString().replace("-", "") + ".nexa";
        File dst = new File(getVaultDir(), encName);

        boolean written = false;
        if (!isSaf) {
            File src = new File(item.path);
            if (src.isFile() && src.canRead()) {
                written = encryptFileSinglePass(src, dst);
            }
        }
        if (!written && resolvedUri != null) {
            written = encryptUriSinglePass(resolvedUri, dst);
        }
        if (!written) {
            dst.delete();
            return new LockOutcome(LockOutcome.Status.FAILED, item, null, null, null);
        }

        saveMeta(item, encName, true);

        if (isSaf) {
            boolean safDeleted = false;
            try {
                safDeleted = DocumentsContract.deleteDocument(context.getContentResolver(), Uri.parse(item.path));
            } catch (Exception ignored) {}
            if (safDeleted) {
                markMetaConfirmed(encName);
                return new LockOutcome(LockOutcome.Status.LOCKED_AND_REMOVED, item, encName, resolvedUri, null);
            }
            deleteVaultByFileName(encName);
            return new LockOutcome(LockOutcome.Status.FAILED, item, null, null, null);
        }

        File src = new File(item.path);
        boolean srcGone = src.delete() || !src.exists();
        if (!srcGone && tryDeleteViaPersistedSafTree(src)) {
            srcGone = !src.exists();
        }
        if (srcGone) {
            markMetaConfirmed(encName);
            if (resolvedUri != null) {
                try { context.getContentResolver().delete(resolvedUri, null, null); } catch (Exception ignored) {}
            }
            MediaScannerConnection.scanFile(context, new String[]{item.path}, null, null);
            return new LockOutcome(LockOutcome.Status.LOCKED_AND_REMOVED, item, encName, resolvedUri, null);
        }

        if (resolvedUri != null) {
            try {
                int rows = context.getContentResolver().delete(resolvedUri, null, null);
                if (rows > 0 && !src.exists()) {
                    markMetaConfirmed(encName);
                    MediaScannerConnection.scanFile(context, new String[]{item.path}, null, null);
                    return new LockOutcome(LockOutcome.Status.LOCKED_AND_REMOVED, item, encName, resolvedUri, null);
                }
            } catch (SecurityException se) {
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && se instanceof RecoverableSecurityException) {
                    PendingIntent pi = ((RecoverableSecurityException) se).getUserAction().getActionIntent();
                    if (pi != null) {
                        return new LockOutcome(LockOutcome.Status.LOCKED_PENDING_DELETE, item, encName, resolvedUri, pi);
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    return new LockOutcome(LockOutcome.Status.LOCKED_PENDING_DELETE, item, encName, resolvedUri, null);
                }
            } catch (Exception e) {
                android.util.Log.w(TAG, "MediaStore delete failed during vault lock", e);
            }
        }

        deleteVaultByFileName(encName);
        return new LockOutcome(LockOutcome.Status.FAILED, item, null, null, null);
    }

    private boolean tryDeleteViaPersistedSafTree(File src) {
        if (src == null) return false;
        String absPath;
        try {
            absPath = src.getCanonicalPath();
        } catch (Exception e) {
            absPath = src.getAbsolutePath();
        }
        String volumeId = null;
        String relPath = null;
        try {
            File extRoot = Environment.getExternalStorageDirectory();
            if (extRoot != null) {
                String rootPath = extRoot.getCanonicalPath();
                if (absPath.startsWith(rootPath + File.separator)) {
                    volumeId = "primary";
                    relPath = absPath.substring(rootPath.length() + 1).replace(File.separatorChar, '/');
                }
            }
        } catch (Exception ignored) {}
        if (volumeId == null && absPath.startsWith("/storage/")) {
            String rest = absPath.substring("/storage/".length());
            int slash = rest.indexOf('/');
            if (slash > 0) {
                String vol = rest.substring(0, slash);
                if (!"emulated".equals(vol) && !"self".equals(vol)) {
                    volumeId = vol;
                    relPath = rest.substring(slash + 1).replace(File.separatorChar, '/');
                }
            }
        }
        if (volumeId == null || relPath == null || relPath.isEmpty()) return false;

        List<UriPermission> perms;
        try {
            perms = context.getContentResolver().getPersistedUriPermissions();
        } catch (Exception ignored) {
            return false;
        }
        if (perms == null || perms.isEmpty()) return false;

        for (UriPermission perm : perms) {
            if (perm == null || !perm.isWritePermission() || perm.getUri() == null) continue;
            Uri treeUri = perm.getUri();
            try {
                String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
                if (treeDocId == null) continue;
                int colon = treeDocId.indexOf(':');
                if (colon <= 0) continue;
                String treeVol = treeDocId.substring(0, colon);
                String treeRel = treeDocId.substring(colon + 1);
                while (treeRel.startsWith("/")) treeRel = treeRel.substring(1);
                while (treeRel.endsWith("/")) treeRel = treeRel.substring(0, treeRel.length() - 1);
                if (!volumeId.equalsIgnoreCase(treeVol)) continue;

                String subRel;
                if (treeRel.isEmpty()) {
                    subRel = relPath;
                } else if (relPath.equals(treeRel)) {
                    continue;
                } else if (relPath.startsWith(treeRel + "/")) {
                    subRel = relPath.substring(treeRel.length() + 1);
                } else {
                    continue;
                }

                String[] segments = subRel.split("/");
                String curDocId = treeDocId;
                for (int i = 0; i < segments.length; i++) {
                    String seg = segments[i];
                    if (seg.isEmpty()) continue;
                    boolean wantDir = i < segments.length - 1;
                    curDocId = findSafChildDocId(treeUri, curDocId, seg, wantDir);
                    if (curDocId == null) break;
                }
                if (curDocId != null && !curDocId.equals(treeDocId)) {
                    Uri targetDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, curDocId);
                    if (DocumentsContract.deleteDocument(context.getContentResolver(), targetDocUri) || !src.exists()) {
                        return true;
                    }
                }
            } catch (Exception ignored) {}
        }
        return false;
    }

    @Nullable
    private String findSafChildDocId(Uri treeUri, String parentDocId, String name, boolean wantDir) {
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        String[] proj = new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
        };
        String caseInsensitiveMatch = null;
        try (Cursor c = context.getContentResolver().query(childrenUri, proj, null, null, null)) {
            if (c == null) return null;
            while (c.moveToNext()) {
                String docId = c.getString(0);
                String disp = c.getString(1);
                String mime = c.getString(2);
                if (docId == null || disp == null) continue;
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                if (isDir != wantDir) continue;
                if (name.equals(disp)) return docId;
                if (caseInsensitiveMatch == null && name.equalsIgnoreCase(disp)) {
                    caseInsensitiveMatch = docId;
                }
            }
        } catch (Exception ignored) {}
        return caseInsensitiveMatch;
    }

    @Nullable
    private Uri resolveMediaStoreUri(VideoItem item) {
        if (item == null || item.path == null || item.path.isEmpty()) return null;
        if (item.path.startsWith("content://")) return Uri.parse(item.path);
        if (item.id != null && !item.id.trim().isEmpty()) {
            try {
                long msId = Long.parseLong(item.id.trim());
                return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, msId);
            } catch (Exception ignored) {}
        }
        try (Cursor c = context.getContentResolver().query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                new String[]{MediaStore.Video.Media._ID},
                MediaStore.Video.Media.DATA + "=?",
                new String[]{item.path},
                null)) {
            if (c != null && c.moveToFirst()) {
                return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
            }
        } catch (Exception ignored) {}
        return null;
    }

    private boolean encryptFileSinglePass(File src, File dst) {
        if (src == null || !src.isFile()) return false;
        try (FileInputStream fis = new FileInputStream(src)) {
            return encryptOpenStreamSinglePass(fis, dst);
        } catch (Exception e) {
            dst.delete();
            return false;
        }
    }

    private boolean encryptUriSinglePass(Uri uri, File dst) {
        if (uri == null) return false;
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd != null) {
                try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor())) {
                    return encryptOpenStreamSinglePass(fis, dst);
                }
            }
        } catch (Exception ignored) {}

        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return false;
            return encryptOpenStreamSinglePass(in, dst);
        } catch (Exception e) {
            dst.delete();
            return false;
        }
    }

    private boolean encryptOpenStreamSinglePass(InputStream in, File dst) {
        byte[] dekAndIv = null;
        try (FileOutputStream fos = new FileOutputStream(dst)) {
            SecureRandom rng = new SecureRandom();
            dekAndIv = new byte[48]; // 32-byte AES-256 DEK + 16-byte CTR IV
            rng.nextBytes(dekAndIv);

            SecretKeySpec dek = new SecretKeySpec(dekAndIv, 0, 32, "AES");
            byte[] ctrIv = Arrays.copyOfRange(dekAndIv, 32, 48);

            // Wrap per-file DEK + IV once with AndroidKeyStore AES-GCM master key
            Cipher wrapCipher = Cipher.getInstance("AES/GCM/NoPadding");
            wrapCipher.init(Cipher.ENCRYPT_MODE, getOrCreateGcmKey());
            byte[] gcmIv = wrapCipher.getIV();
            byte[] wrapped = wrapCipher.doFinal(dekAndIv);

            DataOutputStream dos = new DataOutputStream(fos);
            dos.write(MAGIC_C2);
            dos.writeByte(gcmIv.length);
            dos.write(gcmIv);
            dos.writeInt(wrapped.length);
            dos.write(wrapped);
            dos.flush();

            // Hardware-accelerated full-file AES-256-CTR streaming encryption
            Cipher ctr = Cipher.getInstance("AES/CTR/NoPadding");
            ctr.init(Cipher.ENCRYPT_MODE, dek, new IvParameterSpec(ctrIv));
            byte[] inBuf = new byte[STREAM_BUF_BYTES];
            byte[] outBuf = new byte[STREAM_BUF_BYTES + 32];
            int n;
            while ((n = in.read(inBuf)) != -1) {
                if (n > 0) {
                    int outLen = ctr.update(inBuf, 0, n, outBuf, 0);
                    if (outLen > 0) fos.write(outBuf, 0, outLen);
                }
            }
            byte[] tail = ctr.doFinal();
            if (tail != null && tail.length > 0) {
                fos.write(tail);
            }
            fos.flush();
            return true;
        } catch (Exception e) {
            dst.delete();
            return false;
        } finally {
            if (dekAndIv != null) Arrays.fill(dekAndIv, (byte) 0);
        }
    }

    private static void transferAllWithFallback(
            FileChannel src,
            long pos,
            long count,
            FileChannel dst,
            InputStream fallbackIn,
            OutputStream fallbackOut) throws Exception {
        long transferred = 0L;
        while (transferred < count) {
            long chunk = Math.min(8L * 1024L * 1024L, count - transferred);
            long n = src.transferTo(pos + transferred, chunk, dst);
            if (n <= 0L) {
                src.position(pos + transferred);
                byte[] buf = new byte[STREAM_BUF_BYTES];
                long left = count - transferred;
                while (left > 0L) {
                    int r = fallbackIn.read(buf, 0, (int) Math.min(buf.length, left));
                    if (r < 0) break;
                    fallbackOut.write(buf, 0, r);
                    left -= r;
                    transferred += r;
                }
                break;
            }
            transferred += n;
        }
    }

    private static void transferAll(FileChannel src, long pos, long count, FileChannel dst) throws Exception {
        long transferred = 0L;
        while (transferred < count) {
            long n = src.transferTo(pos + transferred, Math.min(8L * 1024L * 1024L, count - transferred), dst);
            if (n <= 0L) break;
            transferred += n;
        }
    }

    public VaultCipherDataSource.StreamReader openStreamReader(String vaultFileName) {
        if (vaultFileName == null || vaultFileName.isEmpty()) return null;
        try {
            File pub = new File(getPublicVaultDir(), vaultFileName);
            File hdr = new File(getVaultDir(), vaultFileName + ".hdr");
            if (pub.isFile() && hdr.isFile()) {
                try (DataInputStream dis = new DataInputStream(new FileInputStream(hdr))) {
                    byte[] m = new byte[4];
                    dis.readFully(m);
                    if (Arrays.equals(m, MAGIC_V4)) {
                        int hdrLen = dis.readInt(), ivLen = dis.readUnsignedByte();
                        byte[] iv = new byte[ivLen];
                        dis.readFully(iv);
                        int encLen = dis.readInt();
                        byte[] enc = new byte[encLen];
                        dis.readFully(enc);
                        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                        c.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, iv));
                        byte[] plain = c.doFinal(enc);
                        byte[] exactHdr = plain.length == hdrLen ? plain : Arrays.copyOf(plain, Math.min(plain.length, hdrLen));
                        long tailLen = Math.max(0L, pub.length() - exactHdr.length);
                        return new VaultCipherDataSource.HeaderSplitReader(exactHdr, pub, exactHdr.length, tailLen);
                    }
                }
            }

            File src = new File(getVaultDir(), vaultFileName);
            if (!src.isFile()) return null;
            try (FileInputStream fis = new FileInputStream(src)) {
                byte[] magic = new byte[4];
                if (fis.read(magic) != 4) return null;
                if (Arrays.equals(magic, MAGIC_C2)) {
                    DataInputStream dis = new DataInputStream(fis);
                    int gcmIvLen = dis.readUnsignedByte();
                    byte[] gcmIv = new byte[gcmIvLen];
                    dis.readFully(gcmIv);
                    int wrappedLen = dis.readInt();
                    if (wrappedLen <= 0 || wrappedLen > 4096) return null;
                    byte[] wrapped = new byte[wrappedLen];
                    dis.readFully(wrapped);
                    long dataOffset = 4L + 1L + gcmIvLen + 4L + wrappedLen;

                    Cipher unwrap = Cipher.getInstance("AES/GCM/NoPadding");
                    unwrap.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, gcmIv));
                    byte[] dekAndIv = unwrap.doFinal(wrapped);
                    if (dekAndIv.length != 48) return null;
                    SecretKeySpec dek = new SecretKeySpec(dekAndIv, 0, 32, "AES");
                    byte[] ctrIv = Arrays.copyOfRange(dekAndIv, 32, 48);
                    Arrays.fill(dekAndIv, (byte) 0);
                    return new VaultCipherDataSource.CtrStreamReader(src, dek, ctrIv, dataOffset);
                } else if (Arrays.equals(magic, MAGIC_H2)) {
                    DataInputStream dis = new DataInputStream(fis);
                    int plainHdrLen = dis.readInt();
                    int ivLen = dis.readUnsignedByte();
                    byte[] iv = new byte[ivLen];
                    dis.readFully(iv);
                    int encLen = dis.readInt();
                    byte[] enc = new byte[encLen];
                    dis.readFully(enc);
                    long dataOffset = 4L + 4L + 1L + ivLen + 4L + encLen;
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    c.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, iv));
                    byte[] plainHdr = c.doFinal(enc);
                    byte[] exactHdr = plainHdr.length == plainHdrLen
                            ? plainHdr : Arrays.copyOf(plainHdr, Math.min(plainHdr.length, plainHdrLen));
                    long tailLen = Math.max(0L, src.length() - dataOffset);
                    return new VaultCipherDataSource.HeaderSplitReader(exactHdr, src, dataOffset, tailLen);
                } else if (Arrays.equals(magic, new byte[]{'N', 'X', 'C', '1'})) {
                    byte[] iv = new byte[16];
                    if (fis.read(iv) != 16) return null;
                    return new VaultCipherDataSource.CtrStreamReader(src, getFastMasterKey(), iv);
                } else if (Arrays.equals(magic, MAGIC_V3)) {
                    return new VaultCipherDataSource.ChunkedGcmReader(src, getOrCreateGcmKey());
                }
            }
        } catch (Exception e) {
            lastStreamError = e.getClass().getSimpleName() + ": " + (e.getMessage() != null ? e.getMessage() : "unknown");
            android.util.Log.w(TAG, "openStreamReader failed for " + vaultFileName, e);
        }
        return null;
    }

    @Nullable
    public String getLastStreamError() {
        return lastStreamError;
    }

    public android.media.MediaDataSource openMediaDataSource(VideoItem item) {
        if (item == null || item.vaultFileName == null) return null;
        final VaultCipherDataSource.StreamReader reader = openStreamReader(item.vaultFileName);
        if (reader == null) return null;
        return new android.media.MediaDataSource() {
            @Override
            public int readAt(long position, byte[] buffer, int offset, int size) throws java.io.IOException {
                int n = reader.readAt(position, buffer, offset, size);
                return n < 0 ? -1 : n;
            }

            @Override
            public long getSize() {
                return reader.length();
            }

            @Override
            public void close() throws java.io.IOException {
                reader.close();
            }
        };
    }

    @Nullable
    public ParcelFileDescriptor openSeekableVaultFd(VideoItem item) {
        if (item == null || item.vaultFileName == null) return null;
        final VaultCipherDataSource.StreamReader reader = openStreamReader(item.vaultFileName);
        if (reader == null) return null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            StorageManager sm = (StorageManager) context.getSystemService(Context.STORAGE_SERVICE);
            if (sm != null) {
                try {
                    return sm.openProxyFileDescriptor(
                            ParcelFileDescriptor.MODE_READ_ONLY,
                            new ProxyFileDescriptorCallback() {
                                @Override
                                public long onGetSize() {
                                    return reader.length();
                                }

                                @Override
                                public int onRead(long offset, int size, byte[] data) throws android.system.ErrnoException {
                                    if (size <= 0) return 0;
                                    long totalLen = reader.length();
                                    if (offset < 0L || offset >= totalLen) return 0;
                                    int remaining = (int) Math.min(size, totalLen - offset);
                                    int totalRead = 0;
                                    try {
                                        while (totalRead < remaining) {
                                            int n = reader.readAt(offset + totalRead, data, totalRead, remaining - totalRead);
                                            if (n <= 0) break;
                                            totalRead += n;
                                        }
                                        return totalRead;
                                    } catch (Exception e) {
                                        throw new android.system.ErrnoException("onRead", android.system.OsConstants.EIO, e);
                                    }
                                }

                                @Override
                                public void onRelease() {
                                    try { reader.close(); } catch (Exception ignored) {}
                                }
                            },
                            getSharedPfdHandler());
                } catch (Exception e) {
                    android.util.Log.w(TAG, "openProxyFileDescriptor failed, falling back to pipe", e);
                }
            }
        }
        return openStreamingPipeWithReader(reader);
    }

    public android.os.ParcelFileDescriptor openStreamingPipe(VideoItem item) {
        if (item == null || item.vaultFileName == null) return null;
        final VaultCipherDataSource.StreamReader reader = openStreamReader(item.vaultFileName);
        if (reader == null) return null;
        return openStreamingPipeWithReader(reader);
    }

    private android.os.ParcelFileDescriptor openStreamingPipeWithReader(final VaultCipherDataSource.StreamReader reader) {
        try {
            android.os.ParcelFileDescriptor[] pipe = android.os.ParcelFileDescriptor.createPipe();
            final android.os.ParcelFileDescriptor readSide = pipe[0];
            final android.os.ParcelFileDescriptor writeSide = pipe[1];
            Thread feeder = new Thread(() -> {
                try (java.io.FileOutputStream out = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(writeSide)) {
                    byte[] buf = new byte[65536];
                    long pos = 0L;
                    long total = reader.length();
                    while (pos < total) {
                        int n = reader.readAt(pos, buf, 0, buf.length);
                        if (n <= 0) break;
                        out.write(buf, 0, n);
                        pos += n;
                    }
                    out.flush();
                } catch (Exception ignored) {
                } finally {
                    try { reader.close(); } catch (Exception ignored) {}
                }
            }, "zynk-vault-pipe");
            feeder.setDaemon(true);
            feeder.start();
            return readSide;
        } catch (Exception ignored) {
            try { reader.close(); } catch (Exception ignored2) {}
            return null;
        }
    }

    public void reLockIfNeeded(VideoItem item) {
        // Streaming playback keeps underlying vault container untouched & encrypted at rest.
    }

    @Nullable
    private byte[] decryptHeaderBytes(File hdr) {
        try (DataInputStream dis = new DataInputStream(new FileInputStream(hdr))) {
            byte[] m = new byte[4];
            dis.readFully(m);
            if (!Arrays.equals(m, MAGIC_V4)) return null;
            int hdrLen = dis.readInt(), ivLen = dis.readUnsignedByte();
            byte[] iv = new byte[ivLen];
            dis.readFully(iv);
            int encLen = dis.readInt();
            byte[] enc = new byte[encLen];
            dis.readFully(enc);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, iv));
            byte[] plain = c.doFinal(enc);
            return plain.length <= hdrLen ? plain : Arrays.copyOf(plain, hdrLen);
        } catch (Exception e) {
            return null;
        }
    }

    private final Object metaLock = new Object();

    private boolean decryptContainerToFile(File src, File dst) {
        try (FileOutputStream fos = new FileOutputStream(dst)) {
            return decryptContainerToStream(src, fos);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean decryptContainerToStream(File src, OutputStream dstOut) {
        try (FileInputStream fis = new FileInputStream(src)) {
            byte[] hdr = new byte[4];
            if (fis.read(hdr) != 4) return false;
            if (Arrays.equals(hdr, MAGIC_C2)) {
                DataInputStream dis = new DataInputStream(fis);
                int gcmIvLen = dis.readUnsignedByte();
                byte[] gcmIv = new byte[gcmIvLen];
                dis.readFully(gcmIv);
                int wrappedLen = dis.readInt();
                if (wrappedLen <= 0 || wrappedLen > 4096) return false;
                byte[] wrapped = new byte[wrappedLen];
                dis.readFully(wrapped);

                Cipher unwrap = Cipher.getInstance("AES/GCM/NoPadding");
                unwrap.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, gcmIv));
                byte[] dekAndIv = unwrap.doFinal(wrapped);
                if (dekAndIv.length != 48) return false;
                SecretKeySpec dek = new SecretKeySpec(dekAndIv, 0, 32, "AES");
                byte[] ctrIv = Arrays.copyOfRange(dekAndIv, 32, 48);
                Arrays.fill(dekAndIv, (byte) 0);

                Cipher ctr = Cipher.getInstance("AES/CTR/NoPadding");
                ctr.init(Cipher.DECRYPT_MODE, dek, new IvParameterSpec(ctrIv));
                byte[] inBuf = new byte[STREAM_BUF_BYTES];
                byte[] outBuf = new byte[STREAM_BUF_BYTES + 32];
                int n;
                while ((n = fis.read(inBuf)) != -1) {
                    if (n > 0) {
                        int outLen = ctr.update(inBuf, 0, n, outBuf, 0);
                        if (outLen > 0) dstOut.write(outBuf, 0, outLen);
                    }
                }
                byte[] tail = ctr.doFinal();
                if (tail != null && tail.length > 0) {
                    dstOut.write(tail);
                }
                dstOut.flush();
                return true;
            } else if (Arrays.equals(hdr, MAGIC_H2)) {
                DataInputStream dis = new DataInputStream(fis);
                int plainHdrLen = dis.readInt();
                int ivLen = dis.readUnsignedByte();
                byte[] iv = new byte[ivLen];
                dis.readFully(iv);
                int encLen = dis.readInt();
                byte[] enc = new byte[encLen];
                dis.readFully(enc);
                long dataOffset = 4L + 4L + 1L + ivLen + 4L + encLen;
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, getOrCreateGcmKey(), new GCMParameterSpec(128, iv));
                byte[] plainHdr = c.doFinal(enc);
                dstOut.write(plainHdr, 0, Math.min(plainHdr.length, plainHdrLen));

                long remaining = src.length() - dataOffset;
                if (remaining > 0L) {
                    if (dstOut instanceof FileOutputStream) {
                        FileChannel inCh = fis.getChannel();
                        FileChannel outCh = ((FileOutputStream) dstOut).getChannel();
                        transferAllWithFallback(inCh, dataOffset, remaining, outCh, fis, dstOut);
                    } else {
                        byte[] buf = new byte[STREAM_BUF_BYTES];
                        int n;
                        while ((n = fis.read(buf)) != -1) {
                            if (n > 0) dstOut.write(buf, 0, n);
                        }
                    }
                }
                dstOut.flush();
                return true;
            } else if (Arrays.equals(hdr, new byte[]{'N', 'X', 'C', '1'})) {
                byte[] iv = new byte[16];
                if (fis.read(iv) != 16) return false;
                Cipher c = Cipher.getInstance("AES/CTR/NoPadding");
                c.init(Cipher.DECRYPT_MODE, getFastMasterKey(), new IvParameterSpec(iv));
                try (CipherInputStream cis = new CipherInputStream(fis, c)) {
                    byte[] buf = new byte[STREAM_BUF_BYTES];
                    int n;
                    while ((n = cis.read(buf)) != -1) dstOut.write(buf, 0, n);
                }
                dstOut.flush();
                return true;
            } else if (Arrays.equals(hdr, MAGIC_V3)) {
                DataInputStream dis = new DataInputStream(fis);
                SecretKey key = getOrCreateGcmKey();
                while (true) {
                    int ivLen = dis.read();
                    if (ivLen < 0) break;
                    if (ivLen == 0 || ivLen > 32) return false;
                    byte[] iv = new byte[ivLen];
                    dis.readFully(iv);
                    int encLen = dis.readInt();
                    if (encLen <= 0 || encLen > 32 * 1024 * 1024) return false;
                    byte[] enc = new byte[encLen];
                    dis.readFully(enc);
                    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                    c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
                    dstOut.write(c.doFinal(enc));
                }
                dstOut.flush();
                return true;
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private String sanitizedRestoreFileName(@Nullable VideoItem item) {
        String raw = (item != null && item.title != null) ? item.title : "";
        String cleaned = FileManagerHelper.sanitizeFileName(raw);
        while (cleaned.startsWith(".")) {
            cleaned = cleaned.substring(1).trim();
        }
        if (cleaned.isEmpty()) {
            cleaned = "restored_" + System.currentTimeMillis() + ".mp4";
        }
        return cleaned;
    }

    private File resolveRestoreDestination(VideoItem item) {
        File moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES);
        File zynkVaultDir = new File(moviesDir, RESTORE_FOLDER_NAME);
        if (!zynkVaultDir.exists()) zynkVaultDir.mkdirs();
        return makeUniqueDestination(new File(zynkVaultDir, sanitizedRestoreFileName(item)));
    }

    static File makeUniqueDestination(File target) {
        if (!target.exists()) return target;
        File parent = target.getParentFile();
        String name = target.getName();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File cand = new File(parent, stem + " (" + i + ")" + ext);
            if (!cand.exists()) return cand;
        }
        return new File(parent, stem + "_" + System.currentTimeMillis() + ext);
    }

    public boolean restoreFromVault(VideoItem item) {
        return restoreFromVaultDetailed(item).success;
    }

    public RestoreResult restoreFromVaultDetailed(VideoItem item) {
        if (item == null || item.vaultFileName == null) return new RestoreResult(false, false, null);
        File pub = new File(getPublicVaultDir(), item.vaultFileName);
        File hdr = new File(getVaultDir(), item.vaultFileName + ".hdr");
        if (pub.isFile() && hdr.isFile()) {
            byte[] plainHdr = decryptHeaderBytes(hdr);
            if (plainHdr == null) return new RestoreResult(false, false, null);
            File dst = resolveRestoreDestination(item);
            if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
            if (pub.renameTo(dst)) {
                try (RandomAccessFile raf = new RandomAccessFile(dst, "rw")) {
                    raf.seek(0);
                    raf.write(plainHdr, 0, plainHdr.length);
                    hdr.delete();
                    removeMeta(item.vaultFileName);
                    scanFileSync(dst.getAbsolutePath());
                    return new RestoreResult(true, false, RESTORE_FOLDER_NAME);
                } catch (Exception e) {
                    if (!dst.renameTo(pub)) {
                        dst.delete();
                    }
                    return new RestoreResult(false, false, null);
                }
            }
            File tmpDst = new File(dst.getParentFile(), dst.getName() + ".restoring.tmp");
            try (FileInputStream fis = new FileInputStream(pub);
                 FileChannel inCh = fis.getChannel();
                 FileOutputStream fos = new FileOutputStream(tmpDst);
                 FileChannel outCh = fos.getChannel()) {
                fos.write(plainHdr, 0, plainHdr.length);
                long remaining = Math.max(0L, pub.length() - plainHdr.length);
                if (remaining > 0L) {
                    transferAllWithFallback(inCh, plainHdr.length, remaining, outCh, fis, fos);
                }
                fos.flush();
            } catch (Exception e) {
                tmpDst.delete();
                return new RestoreResult(false, false, null);
            }
            if (!tmpDst.renameTo(dst)) {
                tmpDst.delete();
                return new RestoreResult(false, false, null);
            }
            if (!pub.delete()) android.util.Log.w(TAG, "Failed to delete legacy public vault file: " + pub.getName());
            if (!hdr.delete()) android.util.Log.w(TAG, "Failed to delete legacy vault header: " + hdr.getName());
            removeMeta(item.vaultFileName);
            scanFileSync(dst.getAbsolutePath());
            return new RestoreResult(true, false, RESTORE_FOLDER_NAME);
        }
        File src = new File(getVaultDir(), item.vaultFileName);
        if (!src.isFile()) return new RestoreResult(false, false, null);
        File dst = resolveRestoreDestination(item);
        if (dst.getParentFile() != null) dst.getParentFile().mkdirs();
        if (decryptContainerToFile(src, dst)) {
            if (!src.delete()) android.util.Log.w(TAG, "Failed to delete restored vault container: " + src.getName());
            removeMeta(item.vaultFileName);
            scanFileSync(dst.getAbsolutePath());
            return new RestoreResult(true, false, RESTORE_FOLDER_NAME);
        }
        dst.delete();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            RestoreResult msRes = restoreViaMediaStore(src, item);
            if (msRes.success) {
                if (!src.delete()) android.util.Log.w(TAG, "Failed to delete restored vault container after MediaStore restore: " + src.getName());
                removeMeta(item.vaultFileName);
                return msRes;
            }
        }
        return new RestoreResult(false, false, null);
    }

    private void scanFileSync(String path) {
        if (path == null || path.isEmpty()) return;
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        try {
            MediaScannerConnection.scanFile(context, new String[]{path}, null, (p, uri) -> latch.countDown());
            latch.await(1500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {}
    }

    private RestoreResult restoreViaMediaStore(File src, VideoItem item) {
        String displayName = sanitizedRestoreFileName(item);
        Uri collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
        String relPath = Environment.DIRECTORY_MOVIES + "/" + RESTORE_FOLDER_NAME;

        ContentValues cv = new ContentValues();
        cv.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        cv.put(MediaStore.MediaColumns.MIME_TYPE, item.mimeType != null && !item.mimeType.isEmpty() ? item.mimeType : "video/mp4");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
            cv.put(MediaStore.MediaColumns.IS_PENDING, 1);
        }
        Uri inserted = null;
        try {
            inserted = context.getContentResolver().insert(collectionUri, cv);
            if (inserted == null) return new RestoreResult(false, false, null);
            boolean ok;
            try (OutputStream out = context.getContentResolver().openOutputStream(inserted)) {
                if (out == null) return new RestoreResult(false, false, null);
                ok = decryptContainerToStream(src, out);
            }
            if (!ok) {
                try { context.getContentResolver().delete(inserted, null, null); } catch (Exception ignored) {}
                return new RestoreResult(false, false, null);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                context.getContentResolver().update(inserted, done, null, null);
            }
            return new RestoreResult(true, false, RESTORE_FOLDER_NAME);
        } catch (Exception e) {
            if (inserted != null) {
                try { context.getContentResolver().delete(inserted, null, null); } catch (Exception ignored) {}
            }
            return new RestoreResult(false, false, null);
        }
    }

    public void deleteVaultItem(VideoItem item) {
        if (item == null || item.vaultFileName == null) return;
        evictCachedThumb(item);
        deleteVaultByFileName(item.vaultFileName);
    }

    private void evictCachedThumb(@Nullable VideoItem item) {
        if (item == null || item.vaultFileName == null || item.vaultFileName.isEmpty()) return;
        String key = VideoAdapter.vaultThumbnailCacheKey(item.vaultFileName, item.size, item.dateModified);
        VideoAdapter.invalidateThumbnail(key);
        ThumbnailCache.removeFromDisk(context, key);
    }

    public void deleteVaultByFileName(@Nullable String vaultFileName) {
        if (vaultFileName == null || vaultFileName.isEmpty()) return;
        new File(getVaultDir(), vaultFileName).delete();
        new File(getVaultDir(), vaultFileName + ".hdr").delete();
        new File(getPublicVaultDir(), vaultFileName).delete();
        removeMeta(vaultFileName);
    }

    public void deleteVaultByFileNames(@Nullable Collection<String> vaultFileNames) {
        if (vaultFileNames == null || vaultFileNames.isEmpty()) return;
        HashSet<String> targets = new HashSet<>();
        for (String name : vaultFileNames) {
            if (name == null || name.isEmpty()) continue;
            targets.add(name);
            new File(getVaultDir(), name).delete();
            new File(getVaultDir(), name + ".hdr").delete();
            new File(getPublicVaultDir(), name).delete();
        }
        removeMetaBatch(targets);
    }

    static String resolveVaultFolderName(String explicitFolder, String origPath) {
        if (explicitFolder != null && !explicitFolder.trim().isEmpty()) {
            return explicitFolder.trim();
        }
        if (origPath != null && !origPath.startsWith("content://") && !origPath.trim().isEmpty()) {
            File parent = new File(origPath).getParentFile();
            if (parent != null && parent.getName() != null && !parent.getName().trim().isEmpty()) {
                return parent.getName().trim();
            }
        }
        return "Vault";
    }

    private void saveMeta(VideoItem item, String encName) {
        saveMeta(item, encName, false);
    }

    private void saveMeta(VideoItem item, String encName, boolean pendingDelete) {
        synchronized (metaLock) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("vault_meta", "[]"));
                JSONObject o = new JSONObject();
                o.put("title", item.title);
                o.put("origPath", item.path);
                o.put("folder", resolveVaultFolderName(item.folderName, item.path));
                o.put("duration", item.duration);
                o.put("size", item.size);
                o.put("date", System.currentTimeMillis() / 1000L);
                o.put("width", item.width);
                o.put("height", item.height);
                o.put("audioOnly", item.isAudioOnly);
                o.put("mimeType", item.mimeType);
                o.put("vaultFile", encName);
                if (pendingDelete) o.put("pendingDelete", true);
                arr.put(o);
                prefs.edit().putString("vault_meta", arr.toString()).commit();
            } catch (Exception e) {
                android.util.Log.w(TAG, "saveMeta failed", e);
            }
        }
    }

    public void markMetaConfirmed(@Nullable String encName) {
        if (encName == null || encName.isEmpty()) return;
        HashSet<String> set = new HashSet<>(1);
        set.add(encName);
        markMetaConfirmedBatch(set);
    }

    public void markMetaConfirmedBatch(@Nullable Collection<String> encNames) {
        if (encNames == null || encNames.isEmpty()) return;
        HashSet<String> targets = new HashSet<>(encNames);
        synchronized (metaLock) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("vault_meta", "[]"));
                boolean changed = false;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    if (targets.contains(obj.optString("vaultFile")) && obj.optBoolean("pendingDelete", false)) {
                        obj.remove("pendingDelete");
                        changed = true;
                    }
                }
                if (changed) {
                    prefs.edit().putString("vault_meta", arr.toString()).commit();
                }
            } catch (Exception e) {
                android.util.Log.w(TAG, "markMetaConfirmedBatch failed", e);
            }
        }
    }

    private void removeMeta(String encName) {
        if (encName == null || encName.isEmpty()) return;
        HashSet<String> set = new HashSet<>(1);
        set.add(encName);
        removeMetaBatch(set);
    }

    private void removeMetaBatch(HashSet<String> encNames) {
        if (encNames == null || encNames.isEmpty()) return;
        synchronized (metaLock) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("vault_meta", "[]"));
                JSONArray next = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject obj = arr.getJSONObject(i);
                    String vf = obj.optString("vaultFile");
                    if (encNames.contains(vf)) {
                        String key = VideoAdapter.vaultThumbnailCacheKey(vf, obj.optLong("size"), obj.optLong("date"));
                        VideoAdapter.invalidateThumbnail(key);
                        ThumbnailCache.removeFromDisk(context, key);
                    } else {
                        next.put(obj);
                    }
                }
                prefs.edit().putString("vault_meta", next.toString()).commit();
            } catch (Exception e) {
                android.util.Log.w(TAG, "removeMetaBatch failed", e);
            }
        }
    }

    public ArrayList<VideoItem> getVaultVideos() {
        ArrayList<VideoItem> list = new ArrayList<>();
        synchronized (metaLock) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("vault_meta", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    if (o.optBoolean("pendingDelete", false)) continue;
                    VideoItem v = new VideoItem();
                    v.title = o.optString("title");
                    v.path = o.optString("origPath");
                    v.folderName = resolveVaultFolderName(o.optString("folder", ""), v.path);
                    v.duration = o.optLong("duration");
                    v.size = o.optLong("size");
                    v.dateAdded = o.optLong("date");
                    v.dateModified = v.dateAdded;
                    v.width = o.optInt("width");
                    v.height = o.optInt("height");
                    v.isAudioOnly = o.optBoolean("audioOnly", false);
                    v.mimeType = o.optString("mimeType", null);
                    v.vaultFileName = o.optString("vaultFile");
                    v.isVaultItem = true;
                    if (new File(getVaultDir(), v.vaultFileName).isFile() || new File(getPublicVaultDir(), v.vaultFileName).isFile()) list.add(v);
                }
            } catch (Exception e) {
                android.util.Log.w(TAG, "getVaultVideos failed", e);
            }
        }
        return list;
    }
}
