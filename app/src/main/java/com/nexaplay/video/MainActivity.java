package com.nexaplay.video;

import android.Manifest;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Parcelable;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.IntentSenderRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {
    private RecyclerView recyclerView;
    private AppBarLayout appBarLayout;
    private TextView tvTopTitle, tvEmpty, tvSelectedCount, tvAllFoldersDrop, tvNavVideo, tvNavSettings, tvCountSummary, tvPullRefresh;
    private TextView tvChipContinue, tvChipRecentlyAdded, tvChipRecent, tvChipPrivate, tvChipPlaylist, tvChipFavorites, tvResumeTitle;
    private TextView tvSortLabel, tvActiveFilterName, btnClearQuickFilter, btnClearSearch, btnBatchCancel;
    private TextView tvMeSettingsTitle, tvMeSettingsSub, tvMeVaultTitle, tvMeVaultSub;
    private ImageView btnBackMain, btnSearch, btnTopMore, ivNavVideo, ivNavSettings, ivSortIcon, ivSearchPillIcon, ivViewDropdownChevron;
    private ImageView ivChipContinue, ivChipRecentlyAdded, ivChipRecent, ivChipPrivate, ivChipPlaylist, ivChipFavorites;
    private ImageView ivEmptyIcon, ivTabSettingsIcon, ivTabVaultIcon, ivMeChevron1, ivMeChevron2;
    private ImageView btnBatchPlayAll, btnBatchInfo, btnBatchMore;
    private View btnActionSelectAll, btnActionCopy, btnActionMove, btnActionRename, btnActionVault, btnActionDelete;
    private ImageView ivActionSelectAll, ivActionCopy, ivActionMove, ivActionRename, ivActionVault, ivActionDelete;
    private TextView tvActionSelectAll, tvActionCopy, tvActionMove, tvActionRename, tvActionVault, tvActionDelete;
    private EditText etSearchQuery;
    private ProgressBar scanProgressBar, pullRefreshSpinner;
    private LinearLayout fabResumePill, emptyContainer, pullRefreshHeader, searchDrawerContainer, searchPillBox, activeFilterBar;
    private LinearLayout permissionEmptyContainer, btnPermissionWhy;
    private ImageView ivPermissionFolder, ivPermissionWhyIcon;
    private TextView tvPermissionDesc, btnPermissionAllowAccess, tvPermissionWhy, btnPermissionLimitedAccess;
    private boolean allFilesDialogShowing = false;
    private boolean allFilesPromptDismissed = false;
    private AlertDialog allFilesDialog = null;
    private LinearLayout chipContinue, chipRecentlyAdded, chipRecent, chipPrivate, chipPlaylist, chipFavorites;
    private FrameLayout emptyIconBadge, meIconSettingsBg, meIconVaultBg;
    private View topBar, selectionHeaderBar, selectionActionBar, chipBar, subFilterBar, mainRoot, settingsTabPanel, homeCoordinator;
    private View headerContainer, collapsibleHeader, subBarDivider, meHeaderDivider, bottomBar, bottomDivider, footerContainer, footerNavSpacer;
    private View exitToastPill, exitToastLogoBadge;
    private TextView tvExitToastLabel;
    private SimpleFastScroller fastScroller;
    private long lastBackPressMs = 0L;
    private static final long EXIT_BACK_WINDOW_MS = 2000L;
    private final Runnable hideExitPillRunnable = this::hideExitToastPill;
    private View activeFilterDot, selActionDivider, meDiv1, btnSortView, btnViewDropdown;
    private View destinationPickerOverlay, pickerHeader, pickerSafeSpacer, pickerTopDivider, pickerBottomDivider, pickerBottomBar, btnPickerBack, btnPickerClose;
    private ImageView ivPickerCreateIcon;
    private TextView tvPickerTitle, tvPickerBreadcrumb, tvPickerEmpty, btnPickerConfirm, tvPickerCreateLabel;
    private RecyclerView rvPickerFolders;
    private boolean pickerMoveMode = true;
    private File currentPickerDir;
    private Insets lastSysInsets = Insets.NONE;
    private PrefsManager prefs;
    private VaultManager vaultManager;
    private final ExecutorService scanExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean scanRunning = false, rescanQueued = false;
    private long lastLibrarySignature = 0L;
    private ContentObserver mediaObserver;
    private final Runnable debouncedMediaRefresh = () -> {
        if (isFinishing() || isDestroyed() || !hasPerm()) return;
        loadVideos(true);
    };
    private final Runnable repoHydrationListener = this::onRepoHydrated;

    private void onRepoHydrated() {
        mainHandler.post(() -> {
            if (isFinishing() || isDestroyed() || prefs == null) return;
            if (navMode == 0 && hasPerm()) {
                updateResumeFabVisibility();
                if (category == 2 || category == 7 || category == 8) {
                    renderLocal();
                } else if (recyclerView != null && recyclerView.getAdapter() instanceof VideoAdapter) {
                    VideoAdapter va = (VideoAdapter) recyclerView.getAdapter();
                    VideoItem resumeTarget = prefs.resolveResumeTarget(openFolder, allVideos);
                    va.setActiveResumePath(resumeTarget != null ? resumeTarget.path : null);
                    va.submitList(filteredVideos);
                }
            }
        });
    }
    private boolean searchHasText = false, sortAsc = true, suppressSearchEvent = false;
    private boolean pullingDown = false, pullTriggered = false;
    private float pullStartX = 0f, pullStartY = 0f;
    private String lastRenderKey = null, pendingRestoreFolderName = null, currentSearchQuery = "";
    private boolean currentHeaderExpanded = true;
    private boolean lastAppliedDark = true;
    private int lastAppliedAccent = -1;
    private final HashMap<String, Parcelable> scrollStates = new HashMap<>();
    private final HashMap<String, Boolean> headerExpandedStates = new HashMap<>();
    private final MediaLibraryScanner.FilterSpec filterSpec = new MediaLibraryScanner.FilterSpec();

    private static volatile boolean libraryLoaded = false, appSessionUnlocked = false;
    private boolean appLockPromptShowing = false;

    public static void lockAppSession() {
        appSessionUnlocked = false;
    }

    public static void markAppSessionUnlocked() {
        appSessionUnlocked = true;
    }

    public static boolean isAppSessionUnlocked() {
        return appSessionUnlocked;
    }
    private static volatile boolean startupPreloadStarted = false;
    private static final ExecutorService preloadExec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "nexa-cache-preload");
        t.setDaemon(true);
        return t;
    });
    private boolean pendingInitialCacheLoad = false;
    private static volatile long cacheRevision = 0L;
    private long localCacheRevision = 0L;
    private static final ArrayList<FolderItem> cachedFolders = new ArrayList<>();
    private static final ArrayList<VideoItem> cachedVideos = new ArrayList<>();
    private final ArrayList<FolderItem> allFolders = new ArrayList<>(), filteredFolders = new ArrayList<>();
    private final ArrayList<VideoItem> allVideos = new ArrayList<>(), currentVideos = new ArrayList<>(), filteredVideos = new ArrayList<>();
    private final HashSet<String> selectedPaths = new HashSet<>();
    private final HashSet<String> selectedFolderNames = new HashSet<>();
    private final ArrayList<VaultManager.LockOutcome> pendingMainVaultRollback = new ArrayList<>();
    private int pendingMainVaultImmediateCount = 0;
    private final ArrayDeque<VaultManager.LockOutcome> pendingMainVaultQQueue = new ArrayDeque<>();
    private int pendingMainVaultQConfirmedCount = 0;
    private int pendingMainVaultQOriginalCount = 0;
    private final ArrayDeque<PendingIntent> pendingDeleteQQueue = new ArrayDeque<>();
    private final ArrayList<File> pendingDeleteFolderDirs = new ArrayList<>();
    private final ArrayList<VideoItem> pendingDeleteMediaItems = new ArrayList<>();
    private int pendingDeleteQConfirmed = 0;
    private final ArrayDeque<PendingIntent> pendingTransferDeleteQQueue = new ArrayDeque<>();
    private final ArrayList<String> pendingTransferDeletePaths = new ArrayList<>();
    private final ArrayList<File> pendingTransferDeleteDirs = new ArrayList<>();
    private final ArrayList<String[]> pendingTransferMigrations = new ArrayList<>();
    private int pendingTransferImmediateCount = 0;
    private int pendingTransferPendingCount = 0;
    private int pendingTransferFailedCount = 0;
    private int pendingTransferQConfirmed = 0;
    private FolderItem openFolder = null;
    private boolean resumeFabHiddenByScroll = false;
    private int category = 0, navMode = 0, sortMode = 0;
    private String activePlaylist = null;

    private final ActivityResultLauncher<IntentSenderRequest> deleteMediaLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (!pendingDeleteQQueue.isEmpty()) {
                    pendingDeleteQQueue.pollFirst();
                    if (result != null && result.getResultCode() == RESULT_OK) {
                        pendingDeleteQConfirmed++;
                    }
                    launchNextAndroid10MediaDelete();
                    return;
                }
                if (result != null && result.getResultCode() == RESULT_OK) {
                    finalizePostScopedDeleteCleanupAsync();
                    clearSelections();
                    markLibraryDirty();
                    loadVideos(false);
                    Toast.makeText(this, "Removed selected media", Toast.LENGTH_SHORT).show();
                } else {
                    pendingDeleteFolderDirs.clear();
                    pendingDeleteMediaItems.clear();
                    Toast.makeText(this, "Delete cancelled", Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<IntentSenderRequest> vaultMoveDeleteLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (!pendingMainVaultQQueue.isEmpty()) {
                    VaultManager.LockOutcome cur = pendingMainVaultQQueue.pollFirst();
                    if (result != null && result.getResultCode() == RESULT_OK) {
                        if (cur != null && cur.item != null && cur.item.path != null) {
                            ArrayList<String> one = new ArrayList<>(1);
                            one.add(cur.item.path);
                            removeVideosFromLibraryCache(MainActivity.this, one);
                        }
                        pendingMainVaultQConfirmedCount++;
                    } else if (cur != null && cur.vaultFileName != null) {
                        vaultManager.deleteVaultByFileName(cur.vaultFileName);
                    }
                    launchNextAndroid10VaultDelete();
                    return;
                }

                if (pendingMainVaultRollback.isEmpty()) return;
                ArrayList<VaultManager.LockOutcome> outcomes = new ArrayList<>(pendingMainVaultRollback);
                int immediateOk = pendingMainVaultImmediateCount;
                pendingMainVaultRollback.clear();
                pendingMainVaultImmediateCount = 0;

                if (result != null && result.getResultCode() == RESULT_OK) {
                    ArrayList<String> confirmedPaths = new ArrayList<>();
                    for (VaultManager.LockOutcome o : outcomes) {
                        if (o.item != null && o.item.path != null) confirmedPaths.add(o.item.path);
                    }
                    removeVideosFromLibraryCache(MainActivity.this, confirmedPaths);
                    syncLocalLibraryFromCache();
                    Toast.makeText(MainActivity.this, (immediateOk + confirmedPaths.size()) + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
                } else {
                    ArrayList<String> rollbackNames = new ArrayList<>();
                    for (VaultManager.LockOutcome o : outcomes) {
                        if (o.vaultFileName != null) rollbackNames.add(o.vaultFileName);
                    }
                    vaultManager.deleteVaultByFileNames(rollbackNames);
                    Toast.makeText(MainActivity.this,
                            immediateOk > 0 ? (immediateOk + " moved, remaining cancelled") : "Cancelled — original files kept",
                            Toast.LENGTH_SHORT).show();
                }
            });

    private final ActivityResultLauncher<IntentSenderRequest> transferMoveDeleteLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (!pendingTransferDeleteQQueue.isEmpty()) {
                    pendingTransferDeleteQQueue.pollFirst();
                    if (result != null && result.getResultCode() == RESULT_OK) {
                        pendingTransferQConfirmed++;
                    }
                    launchNextAndroid10TransferDelete();
                    return;
                }
                int immediateOk = pendingTransferImmediateCount;
                int pendingCount = pendingTransferPendingCount;
                int failedCount = pendingTransferFailedCount;
                boolean approved = result != null && result.getResultCode() == RESULT_OK;
                pendingTransferImmediateCount = 0;
                pendingTransferPendingCount = 0;
                pendingTransferFailedCount = 0;
                if (approved) {
                    finalizePostTransferCleanupAsync();
                    closeDestinationPicker();
                    clearSelections();
                    int totalMoved = immediateOk + pendingCount;
                    String msg = "Moved " + totalMoved + (totalMoved == 1 ? " item" : " items");
                    if (failedCount > 0) msg += " (" + failedCount + " failed)";
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
                    markLibraryDirty();
                    loadVideos(false);
                } else {
                    pendingTransferDeletePaths.clear();
                    pendingTransferDeleteDirs.clear();
                    pendingTransferMigrations.clear();
                    closeDestinationPicker();
                    clearSelections();
                    int totalCopied = immediateOk + pendingCount;
                    Toast.makeText(this,
                            "Copied " + totalCopied + (totalCopied == 1 ? " item" : " items") + " — original files kept",
                            Toast.LENGTH_LONG).show();
                    markLibraryDirty();
                    loadVideos(false);
                }
            });

    public static ArrayList<FolderItem> getCachedFolders(Context ctx) {
        synchronized (cachedFolders) {
            if (cachedFolders.isEmpty()) {
                MediaLibraryScanner.ScanResult res = MediaLibraryScanner.loadCacheFromDisk(ctx);
                if (res != null) {
                    cachedVideos.clear();
                    cachedVideos.addAll(res.allMedia);
                    cachedFolders.clear();
                    cachedFolders.addAll(res.folders);
                    libraryLoaded = !res.allMedia.isEmpty();
                    cacheRevision++;
                }
            }
            return new ArrayList<>(cachedFolders);
        }
    }

    public static void removeVideosFromLibraryCache(Context ctx, java.util.Collection<String> removedPaths) {
        if (removedPaths == null || removedPaths.isEmpty()) return;
        HashSet<String> removeSet = new HashSet<>();
        for (String p : removedPaths) {
            if (p != null && !p.isEmpty()) removeSet.add(p);
        }
        if (removeSet.isEmpty()) return;

        synchronized (cachedFolders) {
            for (int i = cachedVideos.size() - 1; i >= 0; i--) {
                VideoItem v = cachedVideos.get(i);
                if (v != null && v.path != null && removeSet.contains(v.path)) {
                    cachedVideos.remove(i);
                }
            }
            ArrayList<FolderItem> rebuilt = new ArrayList<>(cachedFolders.size());
            for (FolderItem f : cachedFolders) {
                if (f == null || f.videos == null) continue;
                FolderItem copy = new FolderItem(f.name);
                copy.pathOrUri = f.pathOrUri;
                copy.isSafFolder = f.isSafFolder;
                for (VideoItem v : f.videos) {
                    if (v != null && (v.path == null || !removeSet.contains(v.path))) {
                        copy.videos.add(v);
                    }
                }
                if (!copy.videos.isEmpty()) rebuilt.add(copy);
            }
            cachedFolders.clear();
            cachedFolders.addAll(rebuilt);
            cacheRevision++;
        }
        if (ctx != null) {
            try {
                com.nexaplay.video.data.ZynkMediaRepository.getInstance(ctx).removeCachedVideosByPaths(removeSet);
            } catch (Exception ignored) {}
        }
    }

    public static void markLibraryDirty() { libraryLoaded = false; }

    public static void preloadLibraryCacheAsync(Context ctx) {
        if (ctx == null || libraryLoaded || startupPreloadStarted) return;
        startupPreloadStarted = true;
        final Context appCtx = ctx.getApplicationContext();
        preloadExec.execute(() -> {
                MediaLibraryScanner.ScanResult cached = MediaLibraryScanner.loadCacheFromDisk(appCtx);
                if (cached != null && !cached.allMedia.isEmpty()) {
                    synchronized (cachedFolders) {
                        if (!libraryLoaded) {
                            cachedVideos.clear();
                            cachedVideos.addAll(cached.allMedia);
                            cachedFolders.clear();
                            cachedFolders.addAll(cached.folders);
                            libraryLoaded = true;
                            cacheRevision++;
                        }
                    }
                }
        });
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.AppTheme);
        prefs = new PrefsManager(this);
        prefs.addHydrationListener(repoHydrationListener);
        loadSortForCurrentScope();
        lastAppliedDark = prefs.isDarkMode();
        lastAppliedAccent = prefs.getAccentIndex();
        AppCompatDelegate.setDefaultNightMode(prefs.getAppCompatNightMode());
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_main);
        vaultManager = new VaultManager(this);

        mainRoot = findViewById(R.id.mainRoot);
        headerContainer = findViewById(R.id.headerContainer);
        collapsibleHeader = findViewById(R.id.collapsibleHeader);
        homeCoordinator = findViewById(R.id.homeCoordinator);
        appBarLayout = findViewById(R.id.appBarLayout);
        recyclerView = findViewById(R.id.recyclerView);
        fastScroller = findViewById(R.id.fastScroller);
        if (fastScroller != null && recyclerView != null) {
            fastScroller.attachToRecyclerView(recyclerView);
        }
        pullRefreshHeader = findViewById(R.id.pullRefreshHeader);
        pullRefreshSpinner = findViewById(R.id.pullRefreshSpinner);
        tvPullRefresh = findViewById(R.id.tvPullRefresh);
        tvTopTitle = findViewById(R.id.tvTopTitle);
        tvEmpty = findViewById(R.id.tvEmpty);
        emptyContainer = findViewById(R.id.emptyContainer);
        emptyIconBadge = findViewById(R.id.emptyIconBadge);
        ivEmptyIcon = findViewById(R.id.ivEmptyIcon);
        permissionEmptyContainer = findViewById(R.id.permissionEmptyContainer);
        ivPermissionFolder = findViewById(R.id.ivPermissionFolder);
        tvPermissionDesc = findViewById(R.id.tvPermissionDesc);
        btnPermissionAllowAccess = findViewById(R.id.btnPermissionAllowAccess);
        btnPermissionWhy = findViewById(R.id.btnPermissionWhy);
        ivPermissionWhyIcon = findViewById(R.id.ivPermissionWhyIcon);
        tvPermissionWhy = findViewById(R.id.tvPermissionWhy);
        btnPermissionLimitedAccess = findViewById(R.id.btnPermissionLimitedAccess);
        if (btnPermissionAllowAccess != null) {
            btnPermissionAllowAccess.setOnClickListener(v -> launchAllFilesAccessSettings());
        }
        if (btnPermissionLimitedAccess != null) {
            btnPermissionLimitedAccess.setOnClickListener(v -> requestLimitedMediaPermission());
        }
        if (btnPermissionWhy != null) {
            btnPermissionWhy.setOnClickListener(v -> UiHelper.showWhyAllFilesDialog(this, prefs));
        }
        tvSelectedCount = findViewById(R.id.tvSelectedCount);
        tvCountSummary = findViewById(R.id.tvCountSummary);
        btnBackMain = findViewById(R.id.btnBackMain);
        btnSearch = findViewById(R.id.btnSearch);
        btnTopMore = findViewById(R.id.btnTopMore);
        searchDrawerContainer = findViewById(R.id.searchDrawerContainer);
        searchPillBox = findViewById(R.id.searchPillBox);
        ivSearchPillIcon = findViewById(R.id.ivSearchPillIcon);
        etSearchQuery = findViewById(R.id.etSearchQuery);
        btnClearSearch = findViewById(R.id.btnClearSearch);
        meHeaderDivider = findViewById(R.id.meHeaderDivider);
        scanProgressBar = findViewById(R.id.scanProgressBar);
        topBar = findViewById(R.id.topBar);
        selectionHeaderBar = findViewById(R.id.selectionHeaderBar);
        btnBatchCancel = findViewById(R.id.btnBatchCancel);
        btnBatchPlayAll = findViewById(R.id.btnBatchPlayAll);
        btnBatchInfo = findViewById(R.id.btnBatchInfo);
        btnBatchMore = findViewById(R.id.btnBatchMore);
        selectionActionBar = findViewById(R.id.selectionActionBar);
        selActionDivider = findViewById(R.id.selActionDivider);
        footerContainer = findViewById(R.id.footerContainer);
        footerNavSpacer = findViewById(R.id.footerNavSpacer);
        exitToastPill = findViewById(R.id.exitToastPill);
        exitToastLogoBadge = findViewById(R.id.exitToastLogoBadge);
        tvExitToastLabel = findViewById(R.id.tvExitToastLabel);
        btnActionSelectAll = findViewById(R.id.btnActionSelectAll);
        btnActionCopy = findViewById(R.id.btnActionCopy);
        btnActionMove = findViewById(R.id.btnActionMove);
        btnActionRename = findViewById(R.id.btnActionRename);
        btnActionVault = findViewById(R.id.btnActionVault);
        btnActionDelete = findViewById(R.id.btnActionDelete);
        ivActionSelectAll = findViewById(R.id.ivActionSelectAll);
        ivActionCopy = findViewById(R.id.ivActionCopy);
        ivActionMove = findViewById(R.id.ivActionMove);
        ivActionRename = findViewById(R.id.ivActionRename);
        ivActionVault = findViewById(R.id.ivActionVault);
        ivActionDelete = findViewById(R.id.ivActionDelete);
        tvActionSelectAll = findViewById(R.id.tvActionSelectAll);
        tvActionCopy = findViewById(R.id.tvActionCopy);
        tvActionMove = findViewById(R.id.tvActionMove);
        tvActionRename = findViewById(R.id.tvActionRename);
        tvActionVault = findViewById(R.id.tvActionVault);
        tvActionDelete = findViewById(R.id.tvActionDelete);

        destinationPickerOverlay = findViewById(R.id.destinationPickerOverlay);
        pickerHeader = findViewById(R.id.pickerHeader);
        pickerSafeSpacer = findViewById(R.id.pickerSafeSpacer);
        pickerTopDivider = findViewById(R.id.pickerTopDivider);
        pickerBottomDivider = findViewById(R.id.pickerBottomDivider);
        pickerBottomBar = findViewById(R.id.pickerBottomBar);
        btnPickerBack = findViewById(R.id.btnPickerBack);
        btnPickerClose = findViewById(R.id.btnPickerClose);
        ivPickerCreateIcon = findViewById(R.id.ivPickerCreateIcon);
        tvPickerCreateLabel = findViewById(R.id.tvPickerCreateLabel);
        tvPickerTitle = findViewById(R.id.tvPickerTitle);
        tvPickerBreadcrumb = findViewById(R.id.tvPickerBreadcrumb);
        tvPickerEmpty = findViewById(R.id.tvPickerEmpty);
        btnPickerConfirm = findViewById(R.id.btnPickerConfirm);
        rvPickerFolders = findViewById(R.id.rvPickerFolders);

        settingsTabPanel = findViewById(R.id.settingsTabPanel);
        meIconSettingsBg = findViewById(R.id.meIconSettingsBg);
        meIconVaultBg = findViewById(R.id.meIconVaultBg);
        ivTabSettingsIcon = findViewById(R.id.ivTabSettingsIcon);
        ivTabVaultIcon = findViewById(R.id.ivTabVaultIcon);
        ivMeChevron1 = findViewById(R.id.ivMeChevron1);
        ivMeChevron2 = findViewById(R.id.ivMeChevron2);
        tvMeSettingsTitle = findViewById(R.id.tvMeSettingsTitle);
        tvMeSettingsSub = findViewById(R.id.tvMeSettingsSub);
        tvMeVaultTitle = findViewById(R.id.tvMeVaultTitle);
        tvMeVaultSub = findViewById(R.id.tvMeVaultSub);
        meDiv1 = findViewById(R.id.meDiv1);

        chipBar = findViewById(R.id.chipBar);
        subFilterBar = findViewById(R.id.subFilterBar);
        subBarDivider = findViewById(R.id.subBarDivider);
        activeFilterBar = findViewById(R.id.activeFilterBar);
        activeFilterDot = findViewById(R.id.activeFilterDot);
        tvActiveFilterName = findViewById(R.id.tvActiveFilterName);
        btnClearQuickFilter = findViewById(R.id.btnClearQuickFilter);
        bottomBar = findViewById(R.id.bottomBar);
        bottomDivider = findViewById(R.id.bottomDivider);

        chipRecent = findViewById(R.id.chipRecent);
        ivChipRecent = findViewById(R.id.ivChipRecent);
        tvChipRecent = findViewById(R.id.tvChipRecent);
        chipPrivate = findViewById(R.id.chipPrivate);
        ivChipPrivate = findViewById(R.id.ivChipPrivate);
        tvChipPrivate = findViewById(R.id.tvChipPrivate);
        chipRecentlyAdded = findViewById(R.id.chipRecentlyAdded);
        ivChipRecentlyAdded = findViewById(R.id.ivChipRecentlyAdded);
        tvChipRecentlyAdded = findViewById(R.id.tvChipRecentlyAdded);
        chipPlaylist = findViewById(R.id.chipPlaylist);
        ivChipPlaylist = findViewById(R.id.ivChipPlaylist);
        tvChipPlaylist = findViewById(R.id.tvChipPlaylist);
        chipFavorites = findViewById(R.id.chipFavorites);
        ivChipFavorites = findViewById(R.id.ivChipFavorites);
        tvChipFavorites = findViewById(R.id.tvChipFavorites);
        chipContinue = findViewById(R.id.chipContinue);
        ivChipContinue = findViewById(R.id.ivChipContinue);
        tvChipContinue = findViewById(R.id.tvChipContinue);

        btnViewDropdown = findViewById(R.id.btnViewDropdown);
        tvAllFoldersDrop = findViewById(R.id.tvAllFoldersDrop);
        ivViewDropdownChevron = findViewById(R.id.ivViewDropdownChevron);
        btnSortView = findViewById(R.id.btnSort);
        ivSortIcon = findViewById(R.id.ivSortIcon);
        tvSortLabel = findViewById(R.id.tvSortLabel);
        fabResumePill = findViewById(R.id.fabResumePill);
        tvResumeTitle = findViewById(R.id.tvResumeTitle);
        ivNavVideo = findViewById(R.id.ivNavVideo);
        ivNavSettings = findViewById(R.id.ivNavSettings);
        tvNavVideo = findViewById(R.id.tvNavVideo);
        tvNavSettings = findViewById(R.id.tvNavSettings);

        if (rvPickerFolders != null) {
            rvPickerFolders.setLayoutManager(new LinearLayoutManager(this));
        }
        setupDestinationPicker();

        ViewCompat.setOnApplyWindowInsetsListener(mainRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            lastSysInsets = sys;
            v.setPadding(sys.left, 0, sys.right, 0);
            if (headerContainer != null) headerContainer.setPadding(0, sys.top, 0, 0);
            if (pickerHeader != null) {
                pickerHeader.setPadding(UiHelper.dp(this, 10), sys.top + UiHelper.dp(this, 6), UiHelper.dp(this, 10), UiHelper.dp(this, 6));
            }
            if (pickerSafeSpacer != null && pickerSafeSpacer.getLayoutParams() != null) {
                ViewGroup.LayoutParams psp = pickerSafeSpacer.getLayoutParams();
                int targetH = Math.max(UiHelper.dp(this, 16), sys.bottom);
                if (psp.height != targetH) {
                    psp.height = targetH;
                    pickerSafeSpacer.setLayoutParams(psp);
                }
            }
            if (bottomBar != null) {
                bottomBar.setPadding(UiHelper.dp(this, 32), UiHelper.dp(this, 10), UiHelper.dp(this, 32), sys.bottom + UiHelper.dp(this, 12));
            }
            applyChromeInsetsAndPalette();
            return insets;
        });

        recyclerView.setHasFixedSize(true);
        recyclerView.setItemViewCacheSize(24);
        if (recyclerView.getItemAnimator() instanceof androidx.recyclerview.widget.SimpleItemAnimator) {
            ((androidx.recyclerview.widget.SimpleItemAnimator) recyclerView.getItemAnimator()).setSupportsChangeAnimations(false);
        }
        recyclerView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
                if (!rv.canScrollVertically(-1) || dy < -6) {
                    setResumeFabScrollHidden(false);
                } else if (dy > 6) {
                    setResumeFabScrollHidden(true);
                }
            }
        });
        if (appBarLayout != null) {
            appBarLayout.addOnOffsetChangedListener((ab, offset) -> currentHeaderExpanded = (offset == 0));
        }
        setupSmoothChipBarAndPullRefresh();
        setupSearchDrawer();

        btnBackMain.setOnClickListener(v -> {
            if (openFolder != null) {
                String folderKey = "F:" + openFolder.uniqueKey();
                scrollStates.remove(folderKey);
                headerExpandedStates.remove(folderKey);
            } else {
                saveCurrentScrollState();
            }
            selectedFolderNames.clear();
            selectedPaths.clear();
            if ((searchDrawerContainer != null && searchDrawerContainer.getVisibility() == View.VISIBLE) || searchHasText) closeSearch();
            openFolder = null;
            category = prefs.getHomeViewMode();
            renderLocal();
        });
        if (btnSortView != null) btnSortView.setOnClickListener(v -> showSortSheet());
        if (btnSearch != null) btnSearch.setOnClickListener(v -> toggleSearch());
        if (btnTopMore != null) btnTopMore.setOnClickListener(this::showTopMoreMenu);
        if (btnClearQuickFilter != null) {
            btnClearQuickFilter.setOnClickListener(v -> {
                selectedFolderNames.clear();
                selectedPaths.clear();
                category = prefs.getHomeViewMode();
                activePlaylist = null;
                renderLocal();
            });
        }
        View dropTarget = btnViewDropdown != null ? btnViewDropdown : tvAllFoldersDrop;
        if (dropTarget != null) dropTarget.setOnClickListener(this::showViewDropdownPopover);

        chipRecent.setOnClickListener(v -> toggleChipCategory(2));
        chipPrivate.setOnClickListener(v -> startActivity(new Intent(this, VaultActivity.class)));
        chipRecentlyAdded.setOnClickListener(v -> toggleChipCategory(5));
        chipPlaylist.setOnClickListener(v -> openPlaylistPicker());
        if (chipFavorites != null) chipFavorites.setOnClickListener(v -> toggleChipCategory(3));
        chipContinue.setOnClickListener(v -> toggleChipCategory(7));
        findViewById(R.id.btnTabVault).setOnClickListener(v -> startActivity(new Intent(this, VaultActivity.class)));
        findViewById(R.id.btnTabSettings).setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));

        setupMultiSelect();
        fabResumePill.setOnClickListener(v -> resumeLast());
        final int fabTouchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        fabResumePill.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY, lastRawY;
            boolean draggingList;
            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        lastRawY = downRawY;
                        draggingList = false;
                        v.setPressed(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float curY = e.getRawY();
                        if (!draggingList && Math.abs(curY - downRawY) > fabTouchSlop) {
                            draggingList = true;
                            v.setPressed(false);
                        }
                        if (draggingList && recyclerView != null) {
                            int dy = Math.round(lastRawY - curY);
                            if (dy != 0) recyclerView.scrollBy(0, dy);
                        }
                        lastRawY = curY;
                        return true;
                    case MotionEvent.ACTION_UP:
                        v.setPressed(false);
                        if (!draggingList) {
                            float dx = Math.abs(e.getRawX() - downRawX);
                            float dy = Math.abs(e.getRawY() - downRawY);
                            if (dx <= fabTouchSlop && dy <= fabTouchSlop) {
                                v.performClick();
                            }
                        }
                        draggingList = false;
                        return true;
                    case MotionEvent.ACTION_CANCEL:
                        v.setPressed(false);
                        draggingList = false;
                        return true;
                }
                return false;
            }
        });
        findViewById(R.id.navVideoTab).setOnClickListener(v -> {
            if (navMode != 0) {
                navMode = 0;
                renderLocal();
            } else if (category != prefs.getHomeViewMode() || openFolder != null || (searchDrawerContainer != null && searchDrawerContainer.getVisibility() == View.VISIBLE) || searchHasText) {
                selectedFolderNames.clear();
                selectedPaths.clear();
                closeSearch();
                openFolder = null;
                category = prefs.getHomeViewMode();
                renderLocal();
            }
        });
        findViewById(R.id.navSettingsTab).setOnClickListener(v -> {
            if (navMode != 1) {
                selectedFolderNames.clear();
                selectedPaths.clear();
                closeSearch();
                showSettingsTab();
            }
        });

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleMainBack();
            }
        });

        if (savedInstanceState != null) {
            category = savedInstanceState.getInt("saved_category", prefs.getHomeViewMode());
            navMode = savedInstanceState.getInt("saved_nav_mode", 0);
            activePlaylist = savedInstanceState.getString("saved_active_playlist", null);
            pendingRestoreFolderName = savedInstanceState.getString("saved_open_folder", null);
            Bundle scrollBundle = savedInstanceState.getBundle("saved_scroll_states");
            if (scrollBundle != null) {
                for (String k : scrollBundle.keySet()) {
                    Parcelable st = scrollBundle.getParcelable(k);
                    if (st != null) scrollStates.put(k, st);
                }
            }
            Bundle hdrBundle = savedInstanceState.getBundle("saved_header_states");
            if (hdrBundle != null) {
                for (String k : hdrBundle.keySet()) {
                    headerExpandedStates.put(k, hdrBundle.getBoolean(k, true));
                }
            }
        } else {
            category = prefs.getHomeViewMode();
        }
        if (tvAllFoldersDrop != null) {
            tvAllFoldersDrop.setText(dropdownLabelForCategory());
        }

        if (prefs.isAppLockEnabled() && !appSessionUnlocked) {
            mainRoot.setVisibility(View.INVISIBLE);
            promptAppLockGate();
        }

        updateLayoutManager();
        if (!libraryLoaded) {
            preloadLibraryCacheAsync(this);
            MediaLibraryScanner.ScanResult memCached = MediaLibraryScanner.loadCacheFromMemory(this);
            if (memCached != null && !memCached.allMedia.isEmpty()) {
                synchronized (cachedFolders) {
                    cachedVideos.clear();
                    cachedVideos.addAll(memCached.allMedia);
                    cachedFolders.clear();
                    cachedFolders.addAll(memCached.folders);
                    libraryLoaded = true;
                }
            }
        }
        if (libraryLoaded && hasPerm()) {
            synchronized (cachedFolders) {
                allFolders.addAll(cachedFolders);
                allVideos.addAll(cachedVideos);
                localCacheRevision = cacheRevision;
            }
            lastLibrarySignature = computeLibrarySignature(allVideos);
            restorePendingFolderIfReady();
            if (navMode == 1) showSettingsTab();
            else renderLocal();
            loadVideos(true);
        } else if (hasPerm()) {
            pendingInitialCacheLoad = true;
            loadCachedLibraryThenScan();
        } else {
            checkPerms();
        }

        mediaObserver = new ContentObserver(mainHandler) {
            @Override public void onChange(boolean selfChange) { scheduleMediaObserverRefresh(); }
            @Override public void onChange(boolean selfChange, Uri uri) { scheduleMediaObserverRefresh(); }
        };
        try {
            getContentResolver().registerContentObserver(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
        } catch (Exception ignored) {}
    }

    private void scheduleMediaObserverRefresh() {
        if (isFinishing() || isDestroyed() || !hasPerm()) return;
        mainHandler.removeCallbacks(debouncedMediaRefresh);
        mainHandler.postDelayed(debouncedMediaRefresh, 450L);
    }

    private void toggleChipCategory(int targetCat) {
        selectedFolderNames.clear();
        selectedPaths.clear();
        closeSearch();
        openFolder = null;
        category = (category == targetCat) ? prefs.getHomeViewMode() : targetCat;
        renderLocal();
    }

    private void promptAppLockGate() {
        if (appSessionUnlocked || appLockPromptShowing || isFinishing() || isDestroyed()) return;
        try {
            if (BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) != BiometricManager.BIOMETRIC_SUCCESS) {
                appSessionUnlocked = true;
                mainRoot.setVisibility(View.VISIBLE);
                return;
            }
            appLockPromptShowing = true;
            mainRoot.setVisibility(View.INVISIBLE);
            new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                    appLockPromptShowing = false;
                    appSessionUnlocked = true;
                    mainRoot.setVisibility(View.VISIBLE);
                    mainRoot.setAlpha(0f);
                    mainRoot.animate().alpha(1f).setDuration(180).start();
                }
                @Override public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                    appLockPromptShowing = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON || errorCode == BiometricPrompt.ERROR_USER_CANCELED) {
                        finish();
                    } else {
                        mainRoot.setVisibility(View.INVISIBLE);
                        UiHelper.showDialog(UiHelper.dialogBuilder(MainActivity.this)
                                .setTitle("Zynk Player Locked")
                                .setMessage("Verify biometrics to unlock your media library.")
                                .setCancelable(false)
                                .setPositiveButton("Unlock", (d, w) -> promptAppLockGate())
                                .setNegativeButton("Exit", (d, w) -> finish()));
                    }
                }
            }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock Zynk Player")
                    .setSubtitle("Verify to access your media library")
                    .setNegativeButtonText("Exit")
                    .build());
        } catch (Exception ignored) {
            appLockPromptShowing = false;
            mainRoot.setVisibility(View.INVISIBLE);
            finish();
        }
    }

    private void setupSmoothChipBarAndPullRefresh() {
        if (chipBar != null) {
            final boolean useNativeStretch = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
            chipBar.setOverScrollMode(useNativeStretch ? View.OVER_SCROLL_ALWAYS : View.OVER_SCROLL_NEVER);
            final HorizontalScrollView hsv = chipBar instanceof HorizontalScrollView ? (HorizontalScrollView) chipBar : null;
            final View chipContent = (hsv != null && hsv.getChildCount() > 0) ? hsv.getChildAt(0) : null;
            chipBar.setOnTouchListener(new View.OnTouchListener() {
                float downX, downY, lastX, stretchPx;
                boolean hasGestureStart, stretching;
                @Override public boolean onTouch(View v, MotionEvent e) {
                    int a = e.getActionMasked();
                    if (a == MotionEvent.ACTION_DOWN) {
                        downX = e.getX();
                        downY = e.getY();
                        lastX = downX;
                        hasGestureStart = true;
                        stretchPx = 0f;
                        stretching = false;
                        if (chipContent != null && !useNativeStretch) {
                            chipContent.animate().cancel();
                        }
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    } else if (a == MotionEvent.ACTION_MOVE) {
                        if (!hasGestureStart) {
                            downX = e.getX();
                            downY = e.getY();
                            lastX = downX;
                            hasGestureStart = true;
                            stretchPx = 0f;
                            stretching = false;
                            if (chipContent != null && !useNativeStretch) {
                                chipContent.animate().cancel();
                            }
                        }
                        float dx = Math.abs(e.getX() - downX);
                        float dy = Math.abs(e.getY() - downY);
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(dx >= dy || dy < 18f);

                        if (!useNativeStretch && hsv != null && chipContent != null) {
                            float deltaX = e.getX() - lastX;
                            lastX = e.getX();
                            int scrollX = hsv.getScrollX();
                            int maxScroll = Math.max(0, chipContent.getWidth() - hsv.getWidth() + hsv.getPaddingLeft() + hsv.getPaddingRight());
                            boolean atLeftPullRight = scrollX <= 0 && deltaX > 0;
                            boolean atRightPullLeft = scrollX >= maxScroll && deltaX < 0;
                            if (atLeftPullRight || atRightPullLeft || stretching) {
                                stretching = true;
                                stretchPx = Math.max(-UiHelper.dp(MainActivity.this, 110),
                                        Math.min(UiHelper.dp(MainActivity.this, 110), stretchPx + deltaX * 0.55f));
                                if ((stretchPx > 0 && scrollX > 0) || (stretchPx < 0 && scrollX < maxScroll)) {
                                    stretchPx = 0f;
                                    stretching = false;
                                }
                                float norm = Math.min(1f, Math.abs(stretchPx) / Math.max(1f, hsv.getWidth() * 0.65f));
                                chipContent.setPivotY(chipContent.getHeight() * 0.5f);
                                chipContent.setPivotX(stretchPx < 0 ? chipContent.getWidth() : 0f);
                                chipContent.setScaleX(1f + norm * 0.08f);
                                chipContent.setTranslationX(stretchPx * 0.16f);
                                if (stretching) return true;
                            }
                        }
                    } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                        hasGestureStart = false;
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
                        if (!useNativeStretch && chipContent != null && (stretching || chipContent.getScaleX() != 1f || chipContent.getTranslationX() != 0f)) {
                            stretching = false;
                            stretchPx = 0f;
                            chipContent.animate()
                                    .scaleX(1f)
                                    .translationX(0f)
                                    .setDuration(260L)
                                    .setInterpolator(new DecelerateInterpolator(2.2f))
                                    .start();
                        }
                    }
                    return false;
                }
            });
        }
        final int touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();
        final float maxPullPx = UiHelper.dp(this, 108);
        final float triggerPx = UiHelper.dp(this, 62);
        recyclerView.addOnItemTouchListener(new RecyclerView.SimpleOnItemTouchListener() {
            boolean hasDown = false;
            @Override public boolean onInterceptTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                if (scanRunning || navMode != 0) {
                    hasDown = false;
                    pullingDown = false;
                    pullTriggered = false;
                    return false;
                }
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    pullStartX = e.getX();
                    pullStartY = e.getY();
                    hasDown = true;
                    pullingDown = false;
                    pullTriggered = false;
                    return false;
                }
                if (action == MotionEvent.ACTION_MOVE && hasDown && !pullingDown) {
                    float dy = e.getY() - pullStartY;
                    float dx = Math.abs(e.getX() - pullStartX);
                    if (currentHeaderExpanded && !rv.canScrollVertically(-1)
                            && dy > touchSlop * 1.5f && dy > dx * 1.35f) {
                        pullingDown = true;
                        pullStartY = e.getY();
                        if (pullRefreshHeader != null) {
                            pullRefreshHeader.setVisibility(View.VISIBLE);
                            pullRefreshSpinner.setVisibility(View.GONE);
                        }
                        return true;
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    hasDown = false;
                }
                return false;
            }

            @Override public void onTouchEvent(@NonNull RecyclerView rv, @NonNull MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_MOVE && pullingDown) {
                    float pulled = Math.max(0f, Math.min(maxPullPx, (e.getY() - pullStartY) * 0.45f));
                    rv.setTranslationY(pulled);
                    pullTriggered = pulled >= triggerPx;
                    if (pullRefreshHeader != null) {
                        pullRefreshHeader.setAlpha(Math.min(1f, pulled / Math.max(1f, triggerPx)));
                        tvPullRefresh.setText(pullTriggered ? "Release to refresh" : "Pull to refresh");
                    }
                } else if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && pullingDown) {
                    hasDown = false;
                    pullingDown = false;
                    if (action == MotionEvent.ACTION_UP && pullTriggered) {
                        pullTriggered = false;
                        if (pullRefreshHeader != null) {
                            pullRefreshHeader.setVisibility(View.VISIBLE);
                            pullRefreshHeader.setAlpha(1f);
                            pullRefreshSpinner.setVisibility(View.VISIBLE);
                            tvPullRefresh.setText("Refreshing library...");
                        }
                        rv.animate().translationY(UiHelper.dp(MainActivity.this, 52)).setDuration(140).start();
                        loadVideos(false);
                    } else {
                        pullTriggered = false;
                        resetPullRefreshVisuals();
                    }
                }
            }

            @Override public void onRequestDisallowInterceptTouchEvent(boolean disallowIntercept) {
                if (disallowIntercept) {
                    hasDown = false;
                    if (pullingDown) {
                        pullingDown = false;
                        pullTriggered = false;
                        resetPullRefreshVisuals();
                    }
                }
            }
        });
    }

    private void resetPullRefreshVisuals() {
        if (recyclerView != null && recyclerView.getTranslationY() != 0f) {
            recyclerView.animate().translationY(0f).setDuration(170).start();
        }
        if (pullRefreshSpinner != null) pullRefreshSpinner.setVisibility(View.GONE);
        if (pullRefreshHeader != null) pullRefreshHeader.setVisibility(View.GONE);
    }

    private void loadSortForCurrentScope() {
        String key = PrefsManager.sortScopeKey(openFolder, category);
        sortMode = prefs.getSortMode(key);
        sortAsc = prefs.isSortAsc(key);
    }

    private void setupSearchDrawer() {
        if (etSearchQuery == null) return;
        etSearchQuery.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressSearchEvent) return;
                String q = s == null ? "" : s.toString();
                searchHasText = !q.isEmpty();
                if (btnClearSearch != null) {
                    btnClearSearch.setVisibility(searchHasText ? View.VISIBLE : View.GONE);
                }
                filterList(q);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        if (btnClearSearch != null) {
            btnClearSearch.setOnClickListener(v -> {
                if (etSearchQuery != null) {
                    etSearchQuery.setText("");
                    etSearchQuery.requestFocus();
                }
            });
        }
    }

    private void toggleSearch() {
        if (searchDrawerContainer == null) return;
        if (searchDrawerContainer.getVisibility() == View.VISIBLE) {
            closeSearch();
        } else {
            if (appBarLayout != null) appBarLayout.setExpanded(true, true);
            searchHasText = !currentSearchQuery.isEmpty();
            searchDrawerContainer.setVisibility(View.VISIBLE);
            if (etSearchQuery != null) {
                etSearchQuery.requestFocus();
                etSearchQuery.postDelayed(() -> {
                    InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null && etSearchQuery != null) {
                        imm.showSoftInput(etSearchQuery, InputMethodManager.SHOW_IMPLICIT);
                    }
                }, 80L);
            }
        }
    }

    private void applyCustomAccent() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int bgPlain = NexaTheme.bgPlain(dark);
        int elevated = NexaTheme.surfaceElevated(dark);
        int pillBg = NexaTheme.pillBg(dark);
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        int lineSubtle = NexaTheme.lineSubtle(dark);
        int borderPop = NexaTheme.borderPopover(dark);

        NexaTheme.applySystemBars(this, dark, bgPlain, bgPlain);
        if (getWindow() != null) getWindow().setBackgroundDrawable(new ColorDrawable(bgPlain));

        if (mainRoot != null) mainRoot.setBackgroundColor(bgPlain);
        if (headerContainer != null) headerContainer.setBackgroundColor(bgPlain);
        if (topBar != null) topBar.setBackgroundColor(bgPlain);
        if (selectionHeaderBar != null) selectionHeaderBar.setBackgroundColor(bgPlain);
        if (collapsibleHeader != null) collapsibleHeader.setBackgroundColor(bgPlain);
        if (chipBar != null) chipBar.setBackgroundColor(bgPlain);
        if (subFilterBar != null) subFilterBar.setBackgroundColor(bgPlain);
        if (subBarDivider != null) subBarDivider.setBackgroundColor(lineSubtle);
        if (meHeaderDivider != null) meHeaderDivider.setBackgroundColor(lineSubtle);
        if (settingsTabPanel != null) settingsTabPanel.setBackgroundColor(bgPlain);
        if (bottomBar != null) bottomBar.setBackgroundColor(bgPlain);
        if (bottomDivider != null) bottomDivider.setBackgroundColor(lineSubtle);
        if (footerNavSpacer != null) footerNavSpacer.setBackgroundColor(bgPlain);
        if (exitToastPill != null) {
            if (dark) {
                exitToastPill.setBackground(NexaTheme.roundedStrokeShape(0xFF2B2B2E, 0xFF3E3E44, UiHelper.dp(this, 1), UiHelper.dp(this, 10)));
            } else {
                exitToastPill.setBackground(NexaTheme.roundedShape(0xFF1F1F22, UiHelper.dp(this, 10)));
            }
        }
        if (exitToastLogoBadge != null) {
            exitToastLogoBadge.setBackground(NexaTheme.roundedShape(0xFF222222, UiHelper.dp(this, 4)));
            exitToastLogoBadge.setClipToOutline(true);
        }
        if (tvExitToastLabel != null) {
            tvExitToastLabel.setTextColor(0xFFF5F5F7);
            tvExitToastLabel.setTypeface(NexaTheme.inter(this, 500));
        }
        if (fastScroller != null) {
            fastScroller.applyTheme(dark, accent);
        }
        if (selectionActionBar != null) selectionActionBar.setBackgroundColor(elevated);
        if (selActionDivider != null) selActionDivider.setBackgroundColor(lineSubtle);
        if (destinationPickerOverlay != null) destinationPickerOverlay.setBackgroundColor(bgPlain);
        if (pickerHeader != null) pickerHeader.setBackgroundColor(bgPlain);
        if (pickerTopDivider != null) pickerTopDivider.setBackgroundColor(lineSubtle);
        if (pickerBottomDivider != null) pickerBottomDivider.setBackgroundColor(lineSubtle);
        if (pickerBottomBar != null) pickerBottomBar.setBackgroundColor(elevated);
        if (pickerSafeSpacer != null) pickerSafeSpacer.setBackgroundColor(elevated);

        if (btnBackMain != null) btnBackMain.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnSearch != null) btnSearch.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnTopMore != null) btnTopMore.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnBatchCancel != null) btnBatchCancel.setTextColor(inkPrimary);
        if (tvSelectedCount != null) tvSelectedCount.setTextColor(inkPrimary);
        if (btnBatchPlayAll != null) btnBatchPlayAll.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnBatchInfo != null) btnBatchInfo.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnBatchMore != null) btnBatchMore.setImageTintList(ColorStateList.valueOf(inkPrimary));

        ColorStateList actionTint = ColorStateList.valueOf(inkPrimary);
        if (ivActionCopy != null) ivActionCopy.setImageTintList(actionTint);
        if (ivActionMove != null) ivActionMove.setImageTintList(actionTint);
        if (ivActionRename != null) ivActionRename.setImageTintList(actionTint);
        if (ivActionVault != null) ivActionVault.setImageTintList(actionTint);
        if (ivActionDelete != null) ivActionDelete.setImageTintList(actionTint);
        if (ivActionSelectAll != null) ivActionSelectAll.setImageTintList(ColorStateList.valueOf(isAllVisibleSelected() ? accent : inkPrimary));
        TextView[] actionLabels = {tvActionSelectAll, tvActionCopy, tvActionMove, tvActionRename, tvActionVault, tvActionDelete};
        android.graphics.Typeface actionLabelTf = NexaTheme.inter(this, 500);
        for (TextView tv : actionLabels) {
            if (tv != null) {
                tv.setTextColor(inkSecondary);
                tv.setTypeface(actionLabelTf);
            }
        }

        if (searchPillBox != null) searchPillBox.setBackground(NexaTheme.roundedShape(pillBg, UiHelper.dp(this, 16)));
        if (ivSearchPillIcon != null) ivSearchPillIcon.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (etSearchQuery != null) {
            etSearchQuery.setTextColor(inkPrimary);
            etSearchQuery.setHintTextColor(inkSecondary);
            etSearchQuery.setTypeface(NexaTheme.inter(this, 400));
        }
        if (btnClearSearch != null) {
            btnClearSearch.setBackground(NexaTheme.ovalShape(elevated));
            btnClearSearch.setTextColor(inkPrimary);
        }

        if (ivPermissionFolder != null) {
            ivPermissionFolder.setImageDrawable(new NexaTheme.FolderPermissionIconDrawable(dark, accent));
        }
        if (tvPermissionDesc != null) {
            tvPermissionDesc.setTextColor(inkPrimary);
            tvPermissionDesc.setTypeface(NexaTheme.inter(this, 400));
        }
        if (btnPermissionAllowAccess != null) {
            btnPermissionAllowAccess.setBackground(NexaTheme.roundedShape(accent, UiHelper.dp(this, 10)));
            btnPermissionAllowAccess.setTextColor(Color.WHITE);
            btnPermissionAllowAccess.setTypeface(NexaTheme.inter(this, 700));
        }
        if (ivPermissionWhyIcon != null) {
            ivPermissionWhyIcon.setImageTintList(ColorStateList.valueOf(accent));
        }
        if (tvPermissionWhy != null) {
            tvPermissionWhy.setTextColor(accent);
            tvPermissionWhy.setTypeface(NexaTheme.inter(this, 700));
        }
        if (btnPermissionLimitedAccess != null) {
            btnPermissionLimitedAccess.setTextColor(inkSecondary);
            btnPermissionLimitedAccess.setTypeface(NexaTheme.inter(this, 500));
        }

        if (tvAllFoldersDrop != null) {
            tvAllFoldersDrop.setTextColor(inkPrimary);
            tvAllFoldersDrop.setTypeface(NexaTheme.inter(this, 600));
        }
        if (ivViewDropdownChevron != null) ivViewDropdownChevron.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (ivSortIcon != null) ivSortIcon.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (tvSortLabel != null) {
            tvSortLabel.setTextColor(inkSecondary);
            tvSortLabel.setTypeface(NexaTheme.inter(this, 500));
        }
        if (activeFilterDot != null) activeFilterDot.setBackground(NexaTheme.ovalShape(accent));
        if (tvActiveFilterName != null) {
            tvActiveFilterName.setTextColor(inkSecondary);
            tvActiveFilterName.setTypeface(NexaTheme.inter(this, 600));
        }
        if (btnClearQuickFilter != null) {
            btnClearQuickFilter.setTextColor(accent);
            btnClearQuickFilter.setTypeface(NexaTheme.inter(this, 600));
        }

        if (emptyIconBadge != null) emptyIconBadge.setBackground(NexaTheme.roundedShape(pillBg, UiHelper.dp(this, 16)));
        if (ivEmptyIcon != null) ivEmptyIcon.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (tvEmpty != null) {
            tvEmpty.setTextColor(inkPrimary);
            tvEmpty.setTypeface(NexaTheme.inter(this, 600));
        }
        if (pullRefreshHeader != null) {
            pullRefreshHeader.setBackground(NexaTheme.roundedStrokeShape(elevated, borderPop, UiHelper.dp(this, 1), UiHelper.dp(this, 18)));
        }
        if (pullRefreshSpinner != null) pullRefreshSpinner.setIndeterminateTintList(ColorStateList.valueOf(accent));
        if (tvPullRefresh != null) tvPullRefresh.setTextColor(inkPrimary);

        if (meIconSettingsBg != null) meIconSettingsBg.setBackground(NexaTheme.roundedShape(pillBg, UiHelper.dp(this, 12)));
        if (meIconVaultBg != null) meIconVaultBg.setBackground(NexaTheme.roundedShape(pillBg, UiHelper.dp(this, 12)));
        if (ivTabSettingsIcon != null) ivTabSettingsIcon.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (ivTabVaultIcon != null) ivTabVaultIcon.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (ivMeChevron1 != null) ivMeChevron1.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (ivMeChevron2 != null) ivMeChevron2.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (tvMeSettingsTitle != null) { tvMeSettingsTitle.setTextColor(inkPrimary); tvMeSettingsTitle.setTypeface(NexaTheme.inter(this, 600)); }
        if (tvMeVaultTitle != null) { tvMeVaultTitle.setTextColor(inkPrimary); tvMeVaultTitle.setTypeface(NexaTheme.inter(this, 600)); }
        if (tvMeSettingsSub != null) tvMeSettingsSub.setTextColor(inkSecondary);
        if (tvMeVaultSub != null) tvMeVaultSub.setTextColor(inkSecondary);
        if (meDiv1 != null) meDiv1.setBackgroundColor(lineSubtle);

        if (fabResumePill != null) {
            fabResumePill.setBackground(NexaTheme.roundedShape(accent, UiHelper.dp(this, 16)));
        }
        if (scanProgressBar != null) scanProgressBar.setIndeterminateTintList(ColorStateList.valueOf(accent));

        if (tvPickerTitle != null) tvPickerTitle.setTextColor(inkPrimary);
        if (tvPickerBreadcrumb != null) tvPickerBreadcrumb.setTextColor(inkSecondary);
        if (tvPickerEmpty != null) tvPickerEmpty.setTextColor(inkSecondary);
        if (ivPickerCreateIcon != null) ivPickerCreateIcon.setImageTintList(ColorStateList.valueOf(accent));
        if (tvPickerCreateLabel != null) tvPickerCreateLabel.setTextColor(accent);
        if (btnPickerConfirm != null) btnPickerConfirm.setBackground(NexaTheme.roundedShape(accent, UiHelper.dp(this, 14)));

        if (navMode == 0) {
            ivNavVideo.setBackground(null);
            ivNavVideo.setImageResource(R.drawable.ic_nav_home_curve);
            ivNavVideo.setImageTintList(ColorStateList.valueOf(accent));
            tvNavVideo.setTextColor(accent);
            tvNavVideo.setTypeface(NexaTheme.inter(this, 600));
            ivNavSettings.setBackground(null);
            ivNavSettings.setImageResource(R.drawable.ic_nav_person);
            ivNavSettings.setImageTintList(ColorStateList.valueOf(inkSecondary));
            tvNavSettings.setTextColor(inkSecondary);
            tvNavSettings.setTypeface(NexaTheme.inter(this, 500));
        } else {
            ivNavVideo.setBackground(null);
            ivNavVideo.setImageResource(R.drawable.ic_nav_home_curve);
            ivNavVideo.setImageTintList(ColorStateList.valueOf(inkSecondary));
            tvNavVideo.setTextColor(inkSecondary);
            tvNavVideo.setTypeface(NexaTheme.inter(this, 500));
            ivNavSettings.setBackground(null);
            ivNavSettings.setImageResource(R.drawable.ic_nav_person);
            ivNavSettings.setImageTintList(ColorStateList.valueOf(accent));
            tvNavSettings.setTextColor(accent);
            tvNavSettings.setTypeface(NexaTheme.inter(this, 600));
        }
        updateChipStates();
    }

    private void applyChromeInsetsAndPalette() {
        boolean inFolderMode = (navMode == 0 && openFolder != null);
        boolean selActive = (navMode == 0 && isSelectionActive());

        if (bottomBar != null) bottomBar.setVisibility(inFolderMode ? View.GONE : View.VISIBLE);
        if (bottomDivider != null) bottomDivider.setVisibility(inFolderMode ? View.GONE : View.VISIBLE);
        if (selectionActionBar != null) selectionActionBar.setVisibility(selActive ? View.VISIBLE : View.GONE);
        if (footerNavSpacer != null) {
            boolean needFolderSpacer = inFolderMode && selActive;
            footerNavSpacer.setVisibility(needFolderSpacer ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams sp = footerNavSpacer.getLayoutParams();
            if (sp != null) {
                int targetH = needFolderSpacer ? Math.max(UiHelper.dp(this, 8), lastSysInsets.bottom) : 0;
                if (sp.height != targetH) {
                    sp.height = targetH;
                    footerNavSpacer.setLayoutParams(sp);
                }
            }
        }

        if (recyclerView != null) {
            int bottomPad = inFolderMode
                    ? lastSysInsets.bottom + UiHelper.dp(this, selActive ? 116 : 88)
                    : UiHelper.dp(this, selActive ? 116 : 96);
            recyclerView.setPadding(0, UiHelper.dp(this, 4), 0, bottomPad);
            if (fastScroller != null) {
                fastScroller.setPadding(0, UiHelper.dp(this, 6), 0, bottomPad);
            }
        }
        if (fabResumePill != null && fabResumePill.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) fabResumePill.getLayoutParams();
            int targetBottom = lastSysInsets.bottom + UiHelper.dp(this, 86);
            int targetEnd = UiHelper.dp(this, 20);
            if (mlp.bottomMargin != targetBottom || mlp.getMarginEnd() != targetEnd) {
                mlp.bottomMargin = targetBottom;
                mlp.setMarginEnd(targetEnd);
                fabResumePill.setLayoutParams(mlp);
            }
        }
        if (exitToastPill != null && exitToastPill.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams elp = (ViewGroup.MarginLayoutParams) exitToastPill.getLayoutParams();
            int targetBottom = lastSysInsets.bottom + UiHelper.dp(this, 78);
            if (elp.bottomMargin != targetBottom) {
                elp.bottomMargin = targetBottom;
                exitToastPill.setLayoutParams(elp);
            }
        }
    }

    private void showViewDropdownPopover(View anchor) {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int cardW = UiHelper.dp(this, 176);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(NexaTheme.roundedStrokeShape(
                NexaTheme.surfaceElevated(dark),
                NexaTheme.borderPopover(dark),
                UiHelper.dp(this, 1),
                UiHelper.dp(this, 16)));
        card.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 6), UiHelper.dp(this, 4), UiHelper.dp(this, 6));
        card.setElevation(UiHelper.dp(this, 8));

        PopupWindow popup = new PopupWindow(card, cardW, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(UiHelper.dp(this, 8));

        addViewOptionRow(card, popup, "Folders", category != 1, inkPrimary, accent, () -> {
            selectedFolderNames.clear();
            selectedPaths.clear();
            category = 0;
            prefs.setHomeViewMode(0);
            openFolder = null;
            renderLocal();
        });
        addViewOptionRow(card, popup, "All Videos", category == 1, inkPrimary, accent, () -> {
            selectedFolderNames.clear();
            selectedPaths.clear();
            category = 1;
            prefs.setHomeViewMode(1);
            openFolder = null;
            renderLocal();
        });

        if (ivViewDropdownChevron != null) ivViewDropdownChevron.animate().rotation(180f).setDuration(180L).start();
        popup.setOnDismissListener(() -> {
            if (ivViewDropdownChevron != null) ivViewDropdownChevron.animate().rotation(0f).setDuration(180L).start();
        });
        popup.showAsDropDown(anchor, 0, UiHelper.dp(this, 4));
    }

    private void addViewOptionRow(LinearLayout parent, PopupWindow popup, String label, boolean selected, int textColor, int accent, Runnable action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiHelper.dp(this, 42));
        row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 8), UiHelper.dp(this, 14), UiHelper.dp(this, 8));
        TypedValue outValue = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            row.setBackgroundResource(outValue.resourceId);
        }

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(NexaTheme.inter(this, selected ? 600 : 500));
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView check = new ImageView(this);
        check.setImageResource(R.drawable.ic_check_circle);
        check.setImageTintList(ColorStateList.valueOf(accent));
        check.setVisibility(selected ? View.VISIBLE : View.INVISIBLE);
        row.addView(check, new LinearLayout.LayoutParams(UiHelper.dp(this, 16), UiHelper.dp(this, 16)));

        row.setOnClickListener(clicked -> {
            popup.dismiss();
            if (action != null) action.run();
        });
        parent.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showTopMoreMenu(View v) {
        boolean dark = prefs.isDarkMode();
        int cardW = UiHelper.dp(this, 196);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(NexaTheme.roundedStrokeShape(
                NexaTheme.surfaceElevated(dark),
                NexaTheme.borderPopover(dark),
                UiHelper.dp(this, 1),
                UiHelper.dp(this, 16)));
        card.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 6), UiHelper.dp(this, 4), UiHelper.dp(this, 6));
        card.setElevation(UiHelper.dp(this, 8));

        PopupWindow popup = new PopupWindow(card, cardW, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(UiHelper.dp(this, 8));

        if (navMode == 0) {
            addCompactPopupMenuRow(card, popup, R.drawable.ic_refresh, "Scan Folders", () -> {
                markLibraryDirty();
                loadVideos(false);
                Toast.makeText(this, "Scanning folders...", Toast.LENGTH_SHORT).show();
            });
            boolean showHidden = prefs.isShowHidden();
            addCompactPopupMenuRow(card, popup, R.drawable.ic_eye_outline, showHidden ? "Hide Hidden" : "Show Hidden", () -> {
                boolean next = !prefs.isShowHidden();
                prefs.setShowHidden(next);
                markLibraryDirty();
                loadVideos(false);
                Toast.makeText(this, next ? "Showing hidden folders" : "Hidden folders concealed", Toast.LENGTH_SHORT).show();
            });
        }
        addCompactPopupMenuRow(card, popup, R.drawable.ic_settings, "Settings", () -> startActivity(new Intent(this, SettingsActivity.class)));

        int xOff = v.getWidth() - cardW;
        popup.showAsDropDown(v, xOff, UiHelper.dp(this, 4));
    }

    private void addCompactPopupMenuRow(LinearLayout parent, PopupWindow popup, int iconRes, String title, Runnable action) {
        boolean dark = prefs.isDarkMode();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiHelper.dp(this, 42));
        row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 8), UiHelper.dp(this, 14), UiHelper.dp(this, 8));
        TypedValue outValue = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
            row.setBackgroundResource(outValue.resourceId);
        }

        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(inkPrimary));
        iv.setContentDescription(null);
        row.addView(iv, new LinearLayout.LayoutParams(UiHelper.dp(this, 17), UiHelper.dp(this, 17)));

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(inkPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(NexaTheme.inter(this, 500));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.setMarginStart(UiHelper.dp(this, 10));
        row.addView(tv, tp);

        row.setOnClickListener(clicked -> {
            popup.dismiss();
            if (action != null) action.run();
        });
        parent.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void openPlaylistPicker() {
        ArrayList<String> names = prefs.getPlaylistNames();
        AlertDialog.Builder b = UiHelper.dialogBuilder(this);
        b.setTitle("Playlists");
        if (names.isEmpty()) {
            b.setMessage("No playlists yet. Create one or add items from any file's menu.");
        } else {
            b.setItems(names.toArray(new String[0]), (d, w) -> {
                activePlaylist = names.get(w);
                category = 4;
                openFolder = null;
                renderLocal();
            });
            b.setNeutralButton("Manage", (d, w) -> managePlaylistsDialog(names));
        }
        b.setPositiveButton("New Playlist", (d, w) -> {
            EditText et = UiHelper.styledInput(this, "Playlist name", null);
            UiHelper.showDialog(UiHelper.dialogBuilder(this)
                    .setTitle("Create Playlist")
                    .setView(UiHelper.wrapDialogInput(this, et))
                    .setPositiveButton("Create", (d2, w2) -> {
                        String n = et.getText().toString().trim();
                        if (!n.isEmpty()) {
                            prefs.addToPlaylist(n, new ArrayList<>());
                            activePlaylist = n;
                            category = 4;
                            openFolder = null;
                            renderLocal();
                        }
                    })
                    .setNegativeButton("Cancel", null));
        });
        b.setNegativeButton("Close", null);
        UiHelper.showDialog(b);
    }

    private void managePlaylistsDialog(ArrayList<String> names) {
        UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Delete Playlist")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    String victim = names.get(w);
                    prefs.deletePlaylist(victim);
                    if (victim.equals(activePlaylist)) { activePlaylist = null; category = 0; }
                    renderLocal();
                    Toast.makeText(this, "Deleted " + victim, Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null));
    }

    private void closeSearch() {
        boolean wasActive = searchHasText || (searchDrawerContainer != null && searchDrawerContainer.getVisibility() == View.VISIBLE);
        searchHasText = false;
        currentSearchQuery = "";
        if (etSearchQuery != null) {
            suppressSearchEvent = true;
            etSearchQuery.setText("");
            suppressSearchEvent = false;
            etSearchQuery.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etSearchQuery.getWindowToken(), 0);
        }
        if (btnClearSearch != null) btnClearSearch.setVisibility(View.GONE);
        if (searchDrawerContainer != null) searchDrawerContainer.setVisibility(View.GONE);
        if (wasActive) filterList("");
    }

    @Override protected void onPause() {
        super.onPause();
        hideExitToastPillImmediate();
        saveCurrentScrollState();
    }

    @Override protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        saveCurrentScrollState();
        outState.putInt("saved_category", category);
        outState.putInt("saved_nav_mode", navMode);
        outState.putString("saved_active_playlist", activePlaylist);
        outState.putString("saved_open_folder", openFolder != null ? openFolder.uniqueKey() : pendingRestoreFolderName);
        Bundle scrollBundle = new Bundle();
        for (MapEntryHelperEntry entryKey : wrapScrollEntries()) {
            scrollBundle.putParcelable(entryKey.key, entryKey.state);
        }
        outState.putBundle("saved_scroll_states", scrollBundle);
        Bundle hdrBundle = new Bundle();
        for (String k : headerExpandedStates.keySet()) {
            Boolean v = headerExpandedStates.get(k);
            if (v != null) hdrBundle.putBoolean(k, v);
        }
        outState.putBundle("saved_header_states", hdrBundle);
    }

    private static final class MapEntryHelperEntry {
        final String key;
        final Parcelable state;
        MapEntryHelperEntry(String key, Parcelable state) { this.key = key; this.state = state; }
    }

    private ArrayList<MapEntryHelperEntry> wrapScrollEntries() {
        ArrayList<MapEntryHelperEntry> list = new ArrayList<>();
        for (String k : scrollStates.keySet()) {
            Parcelable st = scrollStates.get(k);
            if (st != null) list.add(new MapEntryHelperEntry(k, st));
        }
        return list;
    }

    private void restorePendingFolderIfReady() {
        if (pendingRestoreFolderName == null) return;
        for (FolderItem f : allFolders) {
            if (pendingRestoreFolderName.equals(f.uniqueKey()) || pendingRestoreFolderName.equals(f.name)) {
                openFolder = f;
                pendingRestoreFolderName = null;
                break;
            }
        }
    }

    private String currentDestKey() {
        return openFolder != null ? "F:" + openFolder.uniqueKey() : "C:" + category + ":" + activePlaylist;
    }

    private void saveCurrentScrollState() {
        if (navMode != 0 || lastRenderKey == null || recyclerView == null) return;
        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (lm != null) {
            Parcelable state = lm.onSaveInstanceState();
            if (state != null) scrollStates.put(lastRenderKey, state);
            headerExpandedStates.put(lastRenderKey, currentHeaderExpanded);
        }
    }

    private void restoreScrollStateForKey(String destKey, Parcelable fallbackState) {
        final Parcelable target = scrollStates.containsKey(destKey) ? scrollStates.get(destKey) : fallbackState;
        final Boolean wantExpanded = headerExpandedStates.get(destKey);
        if (appBarLayout != null) {
            appBarLayout.setExpanded(wantExpanded == null || wantExpanded, false);
        }
        if (recyclerView == null) return;
        RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
        if (target == null) {
            if (lm instanceof LinearLayoutManager) {
                ((LinearLayoutManager) lm).scrollToPositionWithOffset(0, 0);
            } else {
                recyclerView.scrollToPosition(0);
            }
            recyclerView.post(() -> {
                if (isFinishing() || isDestroyed() || !destKey.equals(lastRenderKey)) return;
                RecyclerView.LayoutManager postLm = recyclerView.getLayoutManager();
                if (postLm instanceof LinearLayoutManager) {
                    ((LinearLayoutManager) postLm).scrollToPositionWithOffset(0, 0);
                } else {
                    recyclerView.scrollToPosition(0);
                }
                if (appBarLayout != null) {
                    appBarLayout.setExpanded(wantExpanded == null || wantExpanded, false);
                }
            });
            return;
        }
        if (lm != null) {
            lm.onRestoreInstanceState(target);
            recyclerView.post(() -> {
                if (isFinishing() || isDestroyed() || !destKey.equals(lastRenderKey)) return;
                RecyclerView.LayoutManager postLm = recyclerView.getLayoutManager();
                if (postLm != null) postLm.onRestoreInstanceState(target);
                if (appBarLayout != null && wantExpanded != null) {
                    appBarLayout.setExpanded(wantExpanded, false);
                }
            });
        }
    }

    @Override protected void onStart() {
        super.onStart();
        if (prefs != null && prefs.isAppLockEnabled() && !appSessionUnlocked && !appLockPromptShowing) {
            mainRoot.setVisibility(View.INVISIBLE);
            promptAppLockGate();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (prefs != null && prefs.isAppLockEnabled() && !appSessionUnlocked) {
            mainRoot.setVisibility(View.INVISIBLE);
            if (!appLockPromptShowing) promptAppLockGate();
            return;
        }
        if (mainRoot != null && mainRoot.getVisibility() != View.VISIBLE) {
            mainRoot.setVisibility(View.VISIBLE);
        }
        boolean themeOrAccentChanged = (lastAppliedDark != prefs.isDarkMode() || lastAppliedAccent != prefs.getAccentIndex());
        lastAppliedDark = prefs.isDarkMode();
        lastAppliedAccent = prefs.getAccentIndex();
        AppCompatDelegate.setDefaultNightMode(prefs.getAppCompatNightMode());
        applyCustomAccent();
        if (navMode == 0) {
            updateResumeFabVisibility();
        }
        boolean cacheRevChanged = (localCacheRevision != cacheRevision);
        if (cacheRevChanged) {
            syncLocalLibraryFromCache();
        }
        if (hasPerm()) {
            allFilesPromptDismissed = false;
            dismissAllFilesDialog();
            updatePermissionUiState();
            if (!libraryLoaded && !pendingInitialCacheLoad) {
                if (navMode == 0) renderLocal();
                loadVideos(prefs.isInitialScanDone());
                return;
            }
        } else if (navMode == 0) {
            checkPerms();
            return;
        }
        if (!pendingInitialCacheLoad) {
            if (hasPerm() && !cacheRevChanged) {
                mainHandler.post(() -> {
                    if (!isFinishing() && !isDestroyed() && hasPerm()) loadVideos(true);
                });
            }
            if (navMode == 0 && !cacheRevChanged) {
                if (category > 1 || openFolder != null) {
                    renderLocal();
                    ensureLastPlayedVisible();
                } else {
                    String destKey = currentDestKey();
                    boolean layoutChanged = updateLayoutManager();
                    RecyclerView.Adapter<?> curAdapter = recyclerView.getAdapter();
                    boolean wantFolders = isShowingFolderList();
                    if (!layoutChanged && !themeOrAccentChanged && wantFolders && curAdapter instanceof FolderAdapter) {
                        Parcelable rvState = recyclerView.getLayoutManager() != null
                                ? recyclerView.getLayoutManager().onSaveInstanceState() : null;
                        ((FolderAdapter) curAdapter).submitList(filteredFolders);
                        restoreScrollStateForKey(destKey, rvState);
                    } else if (!layoutChanged && !themeOrAccentChanged && !wantFolders && curAdapter instanceof VideoAdapter) {
                        Parcelable rvState = recyclerView.getLayoutManager() != null
                                ? recyclerView.getLayoutManager().onSaveInstanceState() : null;
                        VideoAdapter va = (VideoAdapter) curAdapter;
                        VideoItem resumeTarget = prefs.resolveResumeTarget(openFolder, allVideos);
                        va.setActiveResumePath(resumeTarget != null ? resumeTarget.path : null);
                        va.submitList(filteredVideos);
                        restoreScrollStateForKey(destKey, rvState);
                        ensureLastPlayedVisible();
                    } else {
                        Parcelable rvState = recyclerView.getLayoutManager() != null
                                ? recyclerView.getLayoutManager().onSaveInstanceState() : null;
                        if (wantFolders) attachFolderAdapter();
                        else attachVideoAdapter();
                        restoreScrollStateForKey(destKey, rvState);
                        if (!wantFolders) ensureLastPlayedVisible();
                    }
                }
            }
        }
    }

    private void ensureLastPlayedVisible() {
        String lp = PlaylistHolder.lastPlayedPath;
        PlaylistHolder.lastPlayedPath = null;
        if (lp == null || filteredVideos.isEmpty()) return;
        int idx = -1;
        for (int i = 0; i < filteredVideos.size(); i++) {
            if (lp.equals(filteredVideos.get(i).path)) { idx = i; break; }
        }
        if (idx < 0) return;
        final int targetIdx = idx;
        recyclerView.post(() -> {
            if (isFinishing() || isDestroyed() || (openFolder == null && category == 0)) return;
            RecyclerView.LayoutManager lm = recyclerView.getLayoutManager();
            if (lm instanceof LinearLayoutManager) {
                LinearLayoutManager llm = (LinearLayoutManager) lm;
                int first = llm.findFirstVisibleItemPosition();
                int last = llm.findLastVisibleItemPosition();
                if (first != RecyclerView.NO_POSITION && (targetIdx < first || targetIdx > last)) {
                    recyclerView.scrollToPosition(targetIdx);
                }
            }
        });
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        hideExitToastPillImmediate();
        dismissAllFilesDialog();
        mainHandler.removeCallbacks(debouncedMediaRefresh);
        if (prefs != null) {
            prefs.removeHydrationListener(repoHydrationListener);
        }
        if (mediaObserver != null) {
            try { getContentResolver().unregisterContentObserver(mediaObserver); } catch (Exception ignored) {}
            mediaObserver = null;
        }
        scanExec.shutdownNow();
    }

    private boolean updateLayoutManager() {
        boolean changed = !(recyclerView.getLayoutManager() instanceof LinearLayoutManager);
        if (changed) {
            Parcelable saved = recyclerView.getLayoutManager() != null
                    ? recyclerView.getLayoutManager().onSaveInstanceState() : null;
            recyclerView.setLayoutManager(new LinearLayoutManager(this));
            if (saved != null && recyclerView.getLayoutManager() != null) {
                recyclerView.getLayoutManager().onRestoreInstanceState(saved);
            }
        }
        return changed;
    }

    private boolean hasMediaVideoPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
        }
        return ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean hasPerm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                if (Environment.isExternalStorageManager()) return true;
            } catch (Exception ignored) {}
            return hasMediaVideoPermission();
        }
        return hasMediaVideoPermission();
    }

    private void requestLimitedMediaPermission() {
        if (isFinishing() || isDestroyed()) return;
        NexaApp.suppressNextBackgroundLock();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_MEDIA_VIDEO}, 102);
            } else {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 102);
            }
        } catch (Exception e) {
            NexaApp.clearBackgroundLockSuppression();
            Toast.makeText(this, "Cannot request media permission", Toast.LENGTH_SHORT).show();
        }
    }

    private void dismissAllFilesDialog() {
        allFilesDialogShowing = false;
        if (allFilesDialog != null) {
            try {
                if (allFilesDialog.isShowing()) allFilesDialog.dismiss();
            } catch (Exception ignored) {}
            allFilesDialog = null;
        }
    }

    private void launchAllFilesAccessSettings() {
        if (isFinishing() || isDestroyed()) return;
        NexaApp.suppressNextBackgroundLock();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent appIntent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                appIntent.setData(Uri.parse("package:" + getPackageName()));
                startActivity(appIntent);
                return;
            } catch (Exception ignored) {}
            try {
                Intent allIntent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                startActivity(allIntent);
                return;
            } catch (Exception e) {
                NexaApp.clearBackgroundLockSuppression();
                Toast.makeText(this, "Cannot open All Files Access settings", Toast.LENGTH_SHORT).show();
            }
        } else {
            try {
                ActivityCompat.requestPermissions(
                        this,
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE},
                        101);
            } catch (Exception e) {
                NexaApp.clearBackgroundLockSuppression();
                Toast.makeText(this, "Cannot request storage permission", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void updatePermissionUiState() {
        if (permissionEmptyContainer == null) return;
        if (hasPerm()) {
            permissionEmptyContainer.setVisibility(View.GONE);
            return;
        }
        if (navMode != 0) {
            permissionEmptyContainer.setVisibility(View.GONE);
            return;
        }
        if (chipBar != null) chipBar.setVisibility(View.GONE);
        if (subFilterBar != null) subFilterBar.setVisibility(View.GONE);
        if (recyclerView != null) recyclerView.setVisibility(View.GONE);
        if (emptyContainer != null) emptyContainer.setVisibility(View.GONE);
        if (fabResumePill != null) fabResumePill.setVisibility(View.GONE);
        if (scanProgressBar != null) scanProgressBar.setVisibility(View.GONE);
        permissionEmptyContainer.setVisibility(allFilesPromptDismissed ? View.VISIBLE : View.GONE);
    }

    private void checkPerms() {
        if (!hasPerm()) {
            updatePermissionUiState();
            if (!allFilesPromptDismissed && !allFilesDialogShowing && !isFinishing() && !isDestroyed()) {
                allFilesDialogShowing = true;
                allFilesDialog = UiHelper.showAllFilesAccessDialog(
                        this,
                        prefs,
                        () -> {
                            allFilesDialogShowing = false;
                            allFilesDialog = null;
                            launchAllFilesAccessSettings();
                        },
                        () -> {
                            allFilesDialogShowing = false;
                            allFilesDialog = null;
                            allFilesPromptDismissed = true;
                            updatePermissionUiState();
                        });
            }
        } else {
            allFilesPromptDismissed = false;
            dismissAllFilesDialog();
            updatePermissionUiState();
            loadVideos(prefs.isInitialScanDone());
        }
    }

    @Override public void onRequestPermissionsResult(int rc, @NonNull String[] p, @NonNull int[] r) {
        super.onRequestPermissionsResult(rc, p, r);
        if (hasPerm()) {
            allFilesPromptDismissed = false;
            dismissAllFilesDialog();
            updatePermissionUiState();
            if (navMode == 0) renderLocal();
            loadVideos(prefs.isInitialScanDone());
        } else {
            allFilesPromptDismissed = true;
            updatePermissionUiState();
        }
    }

    private static long computeLibrarySignature(ArrayList<VideoItem> list) {
        if (list == null) return 0L;
        long h = 1125899906842597L;
        h = h * 31L + list.size();
        for (VideoItem v : list) {
            h = h * 31L + (v.path != null ? v.path.hashCode() : 0);
            h = h * 31L + v.size;
            h = h * 31L + v.dateModified;
            h = h * 31L + (v.hasSrt ? 1L : 0L);
        }
        return h;
    }

    private void syncOpenFolderAndPlaylistAfterScan() {
        if (openFolder != null) {
            String curKey = openFolder.uniqueKey();
            FolderItem updated = null;
            for (FolderItem f : allFolders) {
                if (curKey.equals(f.uniqueKey())) {
                    updated = f;
                    break;
                }
            }
            if (updated == null && openFolder.name != null) {
                for (FolderItem f : allFolders) {
                    if (openFolder.name.equals(f.name)) {
                        updated = f;
                        break;
                    }
                }
            }
            if (updated != null) {
                openFolder = updated;
                if (PlaylistHolder.currentList != null && !PlaylistHolder.currentList.isEmpty()) {
                    int curIdx = PlaylistHolder.currentIndex;
                    String curPath = (curIdx >= 0 && curIdx < PlaylistHolder.currentList.size())
                            ? PlaylistHolder.currentList.get(curIdx).path : null;
                    String curFolder = (curIdx >= 0 && curIdx < PlaylistHolder.currentList.size())
                            ? PlaylistHolder.currentList.get(curIdx).folderName : null;
                    if (openFolder.name != null && openFolder.name.equals(curFolder)) {
                        ArrayList<VideoItem> sorted = new ArrayList<>(openFolder.videos);
                        String folderKey = PrefsManager.sortScopeKey(openFolder, 0);
                        MediaLibraryScanner.sortVideos(sorted, prefs.getSortMode(folderKey), prefs.isSortAsc(folderKey), prefs);
                        PlaylistHolder.currentList = sorted;
                        if (curPath != null) {
                            int newIdx = findVideoIndexByPath(sorted, curPath);
                            if (newIdx >= 0) PlaylistHolder.currentIndex = newIdx;
                        }
                    }
                }
            } else {
                openFolder = null;
            }
        }
    }

    private void loadCachedLibraryThenScan() {
        scanExec.execute(() -> {
            MediaLibraryScanner.ScanResult cached = MediaLibraryScanner.loadCacheFromDisk(this);
            mainHandler.post(() -> {
                pendingInitialCacheLoad = false;
                if (isFinishing() || isDestroyed()) return;
                if (cached != null && !cached.allMedia.isEmpty() && !libraryLoaded) {
                    synchronized (cachedFolders) {
                        cachedVideos.clear();
                        cachedVideos.addAll(cached.allMedia);
                        cachedFolders.clear();
                        cachedFolders.addAll(cached.folders);
                        libraryLoaded = true;
                        cacheRevision++;
                        localCacheRevision = cacheRevision;
                    }
                    allFolders.clear();
                    allFolders.addAll(cached.folders);
                    allVideos.clear();
                    allVideos.addAll(cached.allMedia);
                    lastLibrarySignature = computeLibrarySignature(allVideos);
                    restorePendingFolderIfReady();
                    if (navMode == 1) showSettingsTab();
                    else renderLocal();
                }
                if (hasPerm()) loadVideos(prefs.isInitialScanDone() || libraryLoaded);
            });
        });
    }

    private void loadVideos(boolean silent) {
        if (isFinishing()) return;
        if (scanRunning) {
            rescanQueued = true;
            return;
        }
        scanRunning = true;
        boolean showFirstScanBar = !silent && !prefs.isInitialScanDone();
        if (showFirstScanBar) {
            scanProgressBar.setVisibility(View.VISIBLE);
            if (allFolders.isEmpty() && allVideos.isEmpty()) {
                tvEmpty.setText("Scanning offline videos...");
                emptyContainer.setVisibility(View.VISIBLE);
            } else {
                emptyContainer.setVisibility(View.GONE);
            }
        } else {
            scanProgressBar.setVisibility(View.GONE);
        }
        scanExec.execute(() -> {
            MediaLibraryScanner.ScanResult res = MediaLibraryScanner.scanDevice(this, prefs);
            long newSig = computeLibrarySignature(res.allMedia);
            boolean changed = (newSig != lastLibrarySignature)
                    || res.allMedia.size() != allVideos.size()
                    || res.folders.size() != allFolders.size();
            mainHandler.post(() -> {
                scanRunning = false;
                boolean runQueued = rescanQueued;
                rescanQueued = false;
                if (isFinishing() || isDestroyed()) return;
                prefs.setInitialScanDone(true);
                scanProgressBar.setVisibility(View.GONE);
                resetPullRefreshVisuals();
                if (!silent || changed || !libraryLoaded) {
                    allVideos.clear(); allVideos.addAll(res.allMedia);
                    allFolders.clear(); allFolders.addAll(res.folders);
                    synchronized (cachedFolders) {
                        cachedVideos.clear(); cachedVideos.addAll(res.allMedia);
                        cachedFolders.clear(); cachedFolders.addAll(res.folders);
                        cacheRevision++;
                        localCacheRevision = cacheRevision;
                    }
                    lastLibrarySignature = newSig;
                    libraryLoaded = true;
                    restorePendingFolderIfReady();
                    syncOpenFolderAndPlaylistAfterScan();
                    if (navMode == 0) renderLocal();
                } else if (navMode == 0) {
                    emptyContainer.setVisibility(View.GONE);
                }
                if (runQueued && hasPerm()) {
                    mainHandler.post(() -> loadVideos(true));
                }
            });
        });
    }

    private void updateChipStates() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int pillBg = NexaTheme.pillBg(dark);
        int pillActiveBg = NexaTheme.pillActiveBg(dark);
        int pillActiveInk = NexaTheme.pillActiveInk(dark);
        int inkPrimary = NexaTheme.inkPrimary(dark);

        styleChip(chipRecent, ivChipRecent, tvChipRecent, category == 2, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
        styleChip(chipPrivate, ivChipPrivate, tvChipPrivate, false, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
        styleChip(chipRecentlyAdded, ivChipRecentlyAdded, tvChipRecentlyAdded, category == 5, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
        styleChip(chipPlaylist, ivChipPlaylist, tvChipPlaylist, category == 4, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
        styleChip(chipFavorites, ivChipFavorites, tvChipFavorites, category == 3, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
        styleChip(chipContinue, ivChipContinue, tvChipContinue, category == 7, pillBg, pillActiveBg, pillActiveInk, inkPrimary, accent);
    }

    private void styleChip(LinearLayout chip, ImageView iv, TextView tv, boolean active,
                           int pillBg, int pillActiveBg, int pillActiveInk, int inkPrimary, int accent) {
        if (chip == null || tv == null) return;
        chip.setBackground(NexaTheme.roundedShape(active ? pillActiveBg : pillBg, UiHelper.dp(this, 16)));
        tv.setTextColor(active ? pillActiveInk : inkPrimary);
        tv.setTypeface(NexaTheme.inter(this, 600));
        if (iv != null) {
            iv.setImageTintList(ColorStateList.valueOf(active ? accent : inkPrimary));
        }
    }

    private boolean isShowingFolderList() {
        return navMode == 0 && openFolder == null && category == 0
                && !filterSpec.isActive() && currentSearchQuery.trim().isEmpty();
    }

    private void styleTopTitle(boolean isSectionHeader) {
        int inkPrimary = NexaTheme.inkPrimary(prefs.isDarkMode());
        if (isSectionHeader) {
            tvTopTitle.setTypeface(NexaTheme.inter(this, 700));
            tvTopTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
            tvTopTitle.setLetterSpacing(-0.03f);
            tvTopTitle.setTextColor(inkPrimary);
        } else {
            tvTopTitle.setTypeface(NexaTheme.inter(this, 700));
            tvTopTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
            tvTopTitle.setLetterSpacing(-0.02f);
            tvTopTitle.setTextColor(inkPrimary);
        }
        if (tvTopTitle.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) tvTopTitle.getLayoutParams();
            int targetStart = (btnBackMain != null && btnBackMain.getVisibility() == View.VISIBLE)
                    ? UiHelper.dp(this, 4)
                    : 0;
            if (mlp.getMarginStart() != targetStart) {
                mlp.setMarginStart(targetStart);
                tvTopTitle.setLayoutParams(mlp);
            }
        }
    }

    private String headerTitleForCategory() {
        switch (category) {
            case 1: return "All Videos";
            case 2: return "Recently Played";
            case 3: return "Favorites";
            case 4: return (activePlaylist != null && !activePlaylist.isEmpty()) ? activePlaylist : "Playlist";
            case 5: return "Recently Added";
            case 7: return "Continue to Play";
            case 8: return "Unplayed";
            case 9: return "Short Clips";
            case 10: return "Long Clips";
            default: return "All Folders";
        }
    }

    private String dropdownLabelForCategory() {
        return category == 1 ? "All Videos" : "Folders";
    }

    private String currentSortShortLabel() {
        int norm = FileManagerHelper.normalizeSortCriteria(sortMode);
        if (norm == MediaLibraryScanner.SORT_DATE_MOD) return "Date";
        if (norm == MediaLibraryScanner.SORT_SIZE) return "Size";
        return "Name";
    }

    private void renderLocal() {
        navMode = 0;
        loadSortForCurrentScope();
        settingsTabPanel.setVisibility(View.GONE);
        homeCoordinator.setVisibility(View.VISIBLE);
        applyCustomAccent();
        applyChromeInsetsAndPalette();
        if (!hasPerm()) {
            updatePermissionUiState();
            return;
        }
        if (permissionEmptyContainer != null) permissionEmptyContainer.setVisibility(View.GONE);
        recyclerView.setVisibility(View.VISIBLE);

        String destKey = currentDestKey();
        boolean sameDestination = destKey.equals(lastRenderKey);
        boolean leavingFolderToHome = !sameDestination && lastRenderKey != null && lastRenderKey.startsWith("F:") && openFolder == null;
        if (leavingFolderToHome) {
            scrollStates.remove(lastRenderKey);
            headerExpandedStates.remove(lastRenderKey);
        } else if (!sameDestination && lastRenderKey != null && recyclerView.getLayoutManager() != null) {
            Parcelable leavingState = recyclerView.getLayoutManager().onSaveInstanceState();
            if (leavingState != null) scrollStates.put(lastRenderKey, leavingState);
            headerExpandedStates.put(lastRenderKey, currentHeaderExpanded);
        }
        Parcelable preservedScroll = scrollStates.get(destKey);
        if (preservedScroll == null && sameDestination && recyclerView.getLayoutManager() != null) {
            preservedScroll = recyclerView.getLayoutManager().onSaveInstanceState();
        }
        lastRenderKey = destKey;

        if (!sameDestination && appBarLayout != null) {
            Boolean wantExpanded = headerExpandedStates.get(destKey);
            appBarLayout.setExpanded(wantExpanded == null || wantExpanded, false);
        }

        boolean inFolder = openFolder != null;
        chipBar.setVisibility(inFolder ? View.GONE : View.VISIBLE);
        subFilterBar.setVisibility(View.VISIBLE);
        if (btnViewDropdown != null) btnViewDropdown.setVisibility(inFolder ? View.GONE : View.VISIBLE);
        tvAllFoldersDrop.setVisibility(inFolder ? View.GONE : View.VISIBLE);
        tvAllFoldersDrop.setText(dropdownLabelForCategory());
        if (tvSortLabel != null) {
            tvSortLabel.setText("Sort: " + currentSortShortLabel());
        }
        if (activeFilterBar != null) {
            boolean showQuickIndicator = !inFolder && category > 1;
            activeFilterBar.setVisibility(showQuickIndicator ? View.VISIBLE : View.GONE);
            if (showQuickIndicator && tvActiveFilterName != null) {
                tvActiveFilterName.setText(headerTitleForCategory());
            }
        }
        updateResumeFabVisibility();
        if (btnSearch != null) btnSearch.setVisibility(View.VISIBLE);
        if (btnTopMore != null) btnTopMore.setVisibility(View.VISIBLE);

        updateChipStates();
        updateLayoutManager();

        if (openFolder != null) {
            String curKey = openFolder.uniqueKey();
            boolean matched = false;
            for (FolderItem f : allFolders) {
                if (curKey.equals(f.uniqueKey())) { openFolder = f; matched = true; break; }
            }
            if (!matched && openFolder.name != null) {
                for (FolderItem f : allFolders) {
                    if (openFolder.name.equals(f.name)) { openFolder = f; break; }
                }
            }
            loadSortForCurrentScope();
            if (tvSortLabel != null) tvSortLabel.setText("Sort: " + currentSortShortLabel());
            btnBackMain.setVisibility(View.VISIBLE);
            tvTopTitle.setVisibility(View.VISIBLE);
            styleTopTitle(false);
            tvTopTitle.setText(openFolder.name);
            currentVideos.clear(); currentVideos.addAll(openFolder.videos);
            showVideoList();
            updateBatchBar();
            restoreScrollStateForKey(destKey, preservedScroll);
            return;
        }
        btnBackMain.setVisibility(View.GONE);
        tvTopTitle.setVisibility(View.VISIBLE);
        styleTopTitle(true);
        tvTopTitle.setText(headerTitleForCategory());

        if (category == 0 && !filterSpec.isActive()) {
            if (currentSearchQuery.trim().isEmpty()) {
                sortFolders(allFolders);
                filteredFolders.clear();
                filteredFolders.addAll(allFolders);
                attachFolderAdapter();
            } else {
                currentVideos.clear();
                currentVideos.addAll(allVideos);
                showVideoList();
            }
        } else if (category == 0) {
            currentVideos.clear();
            currentVideos.addAll(allVideos);
            showVideoList();
        } else if (category == 1) {
            currentVideos.clear();
            currentVideos.addAll(allVideos);
            showVideoList();
        } else if (category == 2) {
            currentVideos.clear();
            for (String hp : prefs.getHistoryPaths()) for (VideoItem v : allVideos) if (v.path.equals(hp)) { currentVideos.add(v); break; }
            showVideoList();
        } else if (category == 3) {
            currentVideos.clear();
            Set<String> favs = prefs.getFavorites();
            for (VideoItem v : allVideos) if (favs.contains(v.path)) currentVideos.add(v);
            showVideoList();
        } else if (category == 4 && activePlaylist != null) {
            currentVideos.clear();
            for (String pp : prefs.getPlaylistPaths(activePlaylist)) for (VideoItem v : allVideos) if (v.path.equals(pp)) { currentVideos.add(v); break; }
            showVideoList();
        } else if (category == 5) {
            currentVideos.clear();
            for (VideoItem v : allVideos) if (v.isNew()) currentVideos.add(v);
            if (currentVideos.isEmpty()) {
                ArrayList<VideoItem> sortedRecent = new ArrayList<>(allVideos);
                Collections.sort(sortedRecent, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));
                for (int i = 0; i < Math.min(25, sortedRecent.size()); i++) currentVideos.add(sortedRecent.get(i));
            } else {
                Collections.sort(currentVideos, (a, b) -> Long.compare(b.dateAdded, a.dateAdded));
            }
            applyCurrentFilterAndAttach();
        } else if (category == 7) {
            currentVideos.clear();
            for (VideoItem v : allVideos) {
                long pos = prefs.getPosition(v.path);
                if (pos > 1500L && v.duration > 0 && pos < v.duration - 1500L) currentVideos.add(v);
            }
            Collections.sort(currentVideos, (a, b) -> Long.compare(prefs.getLastPlayedEpoch(b.path), prefs.getLastPlayedEpoch(a.path)));
            applyCurrentFilterAndAttach();
        } else if (category == 8) {
            currentVideos.clear();
            Set<String> watched = prefs.getWatchedSnapshot();
            Set<String> completed = prefs.getCompletedSnapshot();
            for (VideoItem v : allVideos) {
                if (!watched.contains(v.path) && !completed.contains(v.path)) currentVideos.add(v);
            }
            showVideoList();
        } else if (category == 9) {
            long maxMs = prefs.getShortClipMaxSec() * 1000L;
            currentVideos.clear();
            for (VideoItem v : allVideos) if (v.duration > 0 && v.duration <= maxMs) currentVideos.add(v);
            showVideoList();
        } else if (category == 10) {
            long minMs = prefs.getLongClipMinMin() * 60_000L;
            currentVideos.clear();
            for (VideoItem v : allVideos) if (v.duration >= minMs) currentVideos.add(v);
            showVideoList();
        } else {
            sortFolders(allFolders);
            filteredFolders.clear();
            filteredFolders.addAll(allFolders);
            attachFolderAdapter();
        }
        pruneSelectionsToVisible();
        updateBatchBar();
        restoreScrollStateForKey(destKey, preservedScroll);
    }

    private void applyCurrentFilterAndAttach() {
        filteredVideos.clear();
        filteredVideos.addAll(MediaLibraryScanner.filterVideos(currentVideos, currentSearchQuery, filterSpec, prefs));
        attachVideoAdapter();
        pruneSelectionsToVisible();
    }

    private void showSettingsTab() {
        saveCurrentScrollState();
        navMode = 1;
        settingsTabPanel.setVisibility(View.VISIBLE);
        homeCoordinator.setVisibility(View.GONE);
        scanProgressBar.setVisibility(View.GONE);
        if (searchDrawerContainer != null) searchDrawerContainer.setVisibility(View.GONE);
        if (selectionHeaderBar != null) selectionHeaderBar.setVisibility(View.GONE);
        if (selectionActionBar != null) selectionActionBar.setVisibility(View.GONE);
        if (destinationPickerOverlay != null) destinationPickerOverlay.setVisibility(View.GONE);
        if (topBar != null) topBar.setVisibility(View.VISIBLE);
        emptyContainer.setVisibility(View.GONE);
        if (permissionEmptyContainer != null) permissionEmptyContainer.setVisibility(View.GONE);
        fabResumePill.setVisibility(View.GONE);
        btnBackMain.setVisibility(View.GONE);
        tvTopTitle.setVisibility(View.VISIBLE);
        if (btnSearch != null) btnSearch.setVisibility(View.GONE);
        if (btnTopMore != null) btnTopMore.setVisibility(View.GONE);
        styleTopTitle(true);
        tvTopTitle.setText("Me");
        applyCustomAccent();
        applyChromeInsetsAndPalette();
    }

    private void attachFolderAdapter() {
        if (tvCountSummary != null) {
            tvCountSummary.setText(filteredFolders.size() + (filteredFolders.size() == 1 ? " folder" : " folders"));
        }
        tvEmpty.setText("No matching items");
        emptyContainer.setVisibility(filteredFolders.isEmpty() && !scanRunning ? View.VISIBLE : View.GONE);
        RecyclerView.Adapter<?> existing = recyclerView.getAdapter();
        if (existing instanceof FolderAdapter) {
            ((FolderAdapter) existing).submitList(filteredFolders);
            return;
        }
        recyclerView.setAdapter(new FolderAdapter(filteredFolders, selectedFolderNames, prefs, false, new FolderAdapter.OnFolderClick() {
            @Override public void onClick(FolderItem f) {
                saveCurrentScrollState();
                selectedFolderNames.clear();
                selectedPaths.clear();
                if ((searchDrawerContainer != null && searchDrawerContainer.getVisibility() == View.VISIBLE) || searchHasText) closeSearch();
                if (f != null) {
                    String folderKey = "F:" + f.uniqueKey();
                    scrollStates.remove(folderKey);
                    headerExpandedStates.remove(folderKey);
                }
                openFolder = f;
                renderLocal();
            }
            @Override public void onMore(FolderItem f, View anchor) { showFolderSheet(f); }
            @Override public void onToggleSelect(FolderItem f) {
                if (f == null) return;
                String uKey = f.uniqueKey();
                if (selectedFolderNames.contains(uKey)) selectedFolderNames.remove(uKey);
                else selectedFolderNames.add(uKey);
                updateBatchBar();
            }
        }));
    }

    private void showVideoList() {
        MediaLibraryScanner.sortVideos(currentVideos, sortMode, sortAsc, prefs);
        applyCurrentFilterAndAttach();
    }

    private void attachVideoAdapter() {
        if (tvCountSummary != null) {
            if (openFolder != null) {
                tvCountSummary.setText("");
            } else {
                String filterBadge = filterSpec.isActive() ? " • Filtered" : "";
                tvCountSummary.setText(filteredVideos.size() + (filteredVideos.size() == 1 ? " video" : " videos") + filterBadge);
            }
        }
        tvEmpty.setText("No matching items");
        emptyContainer.setVisibility(filteredVideos.isEmpty() && !scanRunning ? View.VISIBLE : View.GONE);
        VideoItem resumeTarget = prefs.resolveResumeTarget(openFolder, allVideos);
        String resumePath = resumeTarget != null ? resumeTarget.path : null;
        RecyclerView.Adapter<?> existing = recyclerView.getAdapter();
        if (existing instanceof VideoAdapter) {
            VideoAdapter va = (VideoAdapter) existing;
            va.setActiveResumePath(resumePath);
            va.submitList(filteredVideos);
            return;
        }
        VideoAdapter adapter = new VideoAdapter(filteredVideos, selectedPaths, prefs, false, false, new VideoAdapter.OnVideoAction() {
            @Override public void onPlay(int pos) { playList(filteredVideos, pos, false); }
            @Override public void onMore(VideoItem item, View anchor) { showVideoSheet(item); }
            @Override public void onToggleSelect(VideoItem item) {
                if (selectedPaths.contains(item.path)) selectedPaths.remove(item.path);
                else selectedPaths.add(item.path);
                updateBatchBar();
            }
        });
        adapter.setActiveResumePath(resumePath);
        recyclerView.setAdapter(adapter);
    }

    private void showFolderSheet(FolderItem f) {
        boolean dark = prefs.isDarkMode();
        BottomSheetDialog bs = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bs.setContentView(v);
        UiHelper.setupBottomSheet(bs);
        UiHelper.applyPlainSheetSurface(v, false);
        UiHelper.capScrollHeight(v.findViewById(R.id.actionsScrollView), 0.55f);
        View handle = v.findViewById(R.id.sheetHandle);
        if (handle != null) handle.setBackgroundColor(NexaTheme.borderPopover(dark));
        View div = v.findViewById(R.id.sheetHeaderDivider);
        if (div != null) div.setBackgroundColor(NexaTheme.lineSubtle(dark));
        TextView titleTv = v.findViewById(R.id.tvSheetTitle);
        titleTv.setText(f.name);
        titleTv.setTextColor(NexaTheme.inkPrimary(dark));
        titleTv.setTypeface(NexaTheme.inter(this, 700));
        TextView metaTv = v.findViewById(R.id.tvSheetMeta);
        if (metaTv != null) {
            metaTv.setVisibility(View.VISIBLE);
            metaTv.setText(f.videos.size() + (f.videos.size() == 1 ? " video" : " videos") + " • " + formatBytesHuman(folderSumSize(f)));
            metaTv.setTextColor(NexaTheme.inkSecondary(dark));
        }
        ImageView infoBtn = v.findViewById(R.id.btnSheetInfo);
        if (infoBtn != null) infoBtn.setImageTintList(ColorStateList.valueOf(NexaTheme.inkSecondary(dark)));
        v.findViewById(R.id.btnSheetInfo).setOnClickListener(i -> {
            long sz = folderSumSize(f);
            UiHelper.showDialog(UiHelper.dialogBuilder(this)
                    .setTitle("Folder Info")
                    .setMessage("Folder: " + f.name + "\nItems: " + f.videos.size()
                            + "\nSource: " + (f.isSafFolder ? "Custom SAF Storage" : "Device MediaStore")
                            + "\nTotal Size: " + formatBytesHuman(sz))
                    .setPositiveButton("OK", null));
        });
        LinearLayout c = v.findViewById(R.id.sheetContainer);
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_play, "Play folder", null, false, () -> playList(f.videos, 0, false));
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_playlist, "Add all to playlist", null, false, () -> promptAddToPlaylist(f.videos));
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_hide, "Hide folder", null, false, () -> {
            prefs.excludeFolder(f.name);
            markLibraryDirty();
            loadVideos(false);
            Toast.makeText(this, "Hidden (restore in Settings)", Toast.LENGTH_SHORT).show();
        });
        if (f.isSafFolder && f.pathOrUri != null) {
            UiHelper.addSheetRow(this, c, bs, R.drawable.ic_delete, "Remove SAF folder from library", null, true, () -> {
                prefs.removeSafFolder(f.pathOrUri);
                markLibraryDirty();
                loadVideos(false);
            });
        }
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_share, "Share", null, false, () -> shareMultiple(f.videos));
        int folderFileCount = f.videos != null ? f.videos.size() : 0;
        String folderDeleteMsg = folderFileCount == 1
                ? "1 file will be permanently deleted from your device."
                : folderFileCount + " files will be permanently deleted from your device.";
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_delete, "Delete folder", null, true, () -> UiHelper.showConfirmPillDialog(
                this, prefs,
                "Delete",
                folderDeleteMsg,
                "Delete", true, () -> {
                    ArrayList<VideoItem> targets = new ArrayList<>(f.videos);
                    File folderDir = FileManagerHelper.resolveFolderDirectory(f);
                    AlertDialog waitDlg = showWaitDialog("Deleting...", "Removing " + f.name + "...");
                    scanExec.execute(() -> {
                        int okCount = 0;
                        final ArrayList<VideoItem> failedTargets = new ArrayList<>();
                        for (VideoItem vi : targets) {
                            if (FileManagerHelper.deleteVideoFromDevice(this, vi)) okCount++;
                            else failedTargets.add(vi);
                        }
                        if (failedTargets.isEmpty() && folderDir != null && folderDir.isDirectory()) {
                            File[] rem = folderDir.listFiles();
                            if (rem == null || rem.length == 0) {
                                //noinspection ResultOfMethodCallIgnored
                                folderDir.delete();
                            }
                        }
                        final int finalOk = okCount;
                        mainHandler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (waitDlg.isShowing()) waitDlg.dismiss();
                            if (finalOk > 0) {
                                Toast.makeText(this, "Deleted " + finalOk + (finalOk == 1 ? " file" : " files"), Toast.LENGTH_SHORT).show();
                                markLibraryDirty();
                                loadVideos(false);
                            }
                            if (!failedTargets.isEmpty()) {
                                ArrayList<File> dirs = new ArrayList<>();
                                if (folderDir != null) dirs.add(folderDir);
                                requestScopedMediaDelete(failedTargets, dirs);
                            }
                        });
                    });
                }));
        bs.show();
    }

    private void confirmMoveToVault(int videoCount, Runnable onConfirm) {
        String msg = videoCount <= 1
                ? "1 video will be moved to Private Vault, which is only accessible to you."
                : videoCount + " videos will be moved to Private Vault, which is only accessible to you.";
        UiHelper.showConfirmPillDialog(
                this, prefs,
                "Move to Private Vault",
                msg,
                "Move",
                false,
                onConfirm);
    }

    private void syncLocalLibraryFromCache() {
        synchronized (cachedFolders) {
            allVideos.clear();
            allVideos.addAll(cachedVideos);
            allFolders.clear();
            allFolders.addAll(cachedFolders);
            localCacheRevision = cacheRevision;
        }
        lastLibrarySignature = computeLibrarySignature(allVideos);
        syncOpenFolderAndPlaylistAfterScan();
        if (navMode == 0) renderLocal();
    }

    private void moveVideosToVault(ArrayList<VideoItem> targets) {
        if (targets == null || targets.isEmpty()) return;
        AlertDialog waitDlg = showWaitDialog("Moving to Vault", "Locking " + targets.size() + (targets.size() == 1 ? " video..." : " videos..."));
        scanExec.execute(() -> {
            ArrayList<String> removedPaths = new ArrayList<>();
            ArrayList<VaultManager.LockOutcome> pendingScoped = new ArrayList<>();
            int failed = 0;

            for (VideoItem item : targets) {
                VaultManager.LockOutcome out = vaultManager.lockVideoIntoVault(item);
                if (out.status == VaultManager.LockOutcome.Status.LOCKED_AND_REMOVED) {
                    if (item.path != null) removedPaths.add(item.path);
                } else if (out.status == VaultManager.LockOutcome.Status.LOCKED_PENDING_DELETE) {
                    pendingScoped.add(out);
                } else {
                    failed++;
                }
            }

            final int failedCount = failed;
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (waitDlg.isShowing()) waitDlg.dismiss();

                if (!removedPaths.isEmpty()) {
                    removeVideosFromLibraryCache(MainActivity.this, removedPaths);
                    syncLocalLibraryFromCache();
                }

                if (!pendingScoped.isEmpty()) {
                    ArrayList<Uri> uris = new ArrayList<>();
                    for (VaultManager.LockOutcome o : pendingScoped) {
                        if (o.mediaStoreUri != null) uris.add(o.mediaStoreUri);
                    }
                    boolean launched = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !uris.isEmpty()) {
                        try {
                            pendingMainVaultRollback.clear();
                            pendingMainVaultRollback.addAll(pendingScoped);
                            pendingMainVaultImmediateCount = removedPaths.size();
                            NexaApp.suppressNextBackgroundLock();
                            vaultMoveDeleteLauncher.launch(new IntentSenderRequest.Builder(
                                    MediaStore.createDeleteRequest(getContentResolver(), uris).getIntentSender()
                            ).build());
                            launched = true;
                        } catch (Exception ignored) {
                            NexaApp.clearBackgroundLockSuppression();
                            pendingMainVaultRollback.clear();
                            pendingMainVaultImmediateCount = 0;
                        }
                    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                        pendingMainVaultQQueue.clear();
                        pendingMainVaultQQueue.addAll(pendingScoped);
                        pendingMainVaultQConfirmedCount = removedPaths.size();
                        pendingMainVaultQOriginalCount = removedPaths.size() + pendingScoped.size();
                        launched = launchNextAndroid10VaultDelete();
                    }
                    if (!launched) {
                        ArrayList<String> rollbackNames = new ArrayList<>();
                        for (VaultManager.LockOutcome o : pendingScoped) {
                            if (o.vaultFileName != null) rollbackNames.add(o.vaultFileName);
                        }
                        vaultManager.deleteVaultByFileNames(rollbackNames);
                        Toast.makeText(this, "Unable to remove original file(s)", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    if (!removedPaths.isEmpty()) {
                        Toast.makeText(this, removedPaths.size() + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
                    } else if (failedCount > 0) {
                        Toast.makeText(this, "Unable to move selected file(s)", Toast.LENGTH_SHORT).show();
                    }
                }
            });
        });
    }

    private AlertDialog showWaitDialog(String title, String message) {
        return MainFileOpsHelper.showWaitDialog(this, prefs, title, message);
    }

    private void showVideoSheet(VideoItem item) {
        boolean dark = prefs.isDarkMode();
        BottomSheetDialog bs = new BottomSheetDialog(this);
        View v = getLayoutInflater().inflate(R.layout.sheet_actions, null);
        bs.setContentView(v);
        UiHelper.setupBottomSheet(bs);
        UiHelper.applyPlainSheetSurface(v, false);
        UiHelper.capScrollHeight(v.findViewById(R.id.actionsScrollView), 0.65f);
        View handle = v.findViewById(R.id.sheetHandle);
        if (handle != null) handle.setBackgroundColor(NexaTheme.borderPopover(dark));
        View div = v.findViewById(R.id.sheetHeaderDivider);
        if (div != null) div.setBackgroundColor(NexaTheme.lineSubtle(dark));
        TextView titleTv = v.findViewById(R.id.tvSheetTitle);
        titleTv.setText(item.title);
        titleTv.setTextColor(NexaTheme.inkPrimary(dark));
        titleTv.setTypeface(NexaTheme.inter(this, 700));
        TextView metaTv = v.findViewById(R.id.tvSheetMeta);
        if (metaTv != null) {
            metaTv.setVisibility(View.VISIBLE);
            metaTv.setText(formatDurationHuman(item.duration) + " • " + formatBytesHuman(item.size));
            metaTv.setTextColor(NexaTheme.inkSecondary(dark));
        }
        ImageView infoBtn = v.findViewById(R.id.btnSheetInfo);
        if (infoBtn != null) infoBtn.setImageTintList(ColorStateList.valueOf(NexaTheme.inkSecondary(dark)));
        v.findViewById(R.id.btnSheetInfo).setOnClickListener(i -> {
            AlertDialog waitDlg = showWaitDialog("Media Info", "Reading track metadata...");
            scanExec.execute(() -> {
                MediaProbeHelper.ProbeInfo probe = MediaProbeHelper.probeMedia(this, item.path);
                String text = MediaProbeHelper.buildDiagnosticsText(
                        item, probe, null,
                        MediaProbeHelper.resolveAutoDecoderDecision(prefs.getDecoderMode(), probe, item.duration, prefs.hasActiveVideoFilters()),
                        prefs.getDecoderMode(), prefs.getAudioOutputMode(), prefs.getDefaultSpeed());
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (waitDlg.isShowing()) waitDlg.dismiss();
                    UiHelper.showDialog(UiHelper.dialogBuilder(this)
                            .setTitle("Media Info")
                            .setMessage(text)
                            .setPositiveButton("OK", null));
                });
            });
        });

        LinearLayout c = v.findViewById(R.id.sheetContainer);
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_play, "Play", null, false, () -> playList(filteredVideos, Math.max(0, filteredVideos.indexOf(item)), false));
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_headphone, "Play in background", null, false, () -> playList(filteredVideos, Math.max(0, filteredVideos.indexOf(item)), true));

        boolean isDone = prefs.isCompleted(item.path);
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_check_circle, isDone ? "Mark as Unplayed" : "Mark as Completed", null, false, () -> {
            prefs.setCompleted(item.path, !isDone);
            if (!isDone) prefs.savePosition(item.path, 0L);
            renderLocal();
        });
        if (prefs.getPosition(item.path) > 1000L) {
            UiHelper.addSheetRow(this, c, bs, R.drawable.ic_refresh, "Restart from Beginning", null, false, () -> {
                prefs.savePosition(item.path, 0L);
                int idx = Math.max(0, filteredVideos.indexOf(item));
                playList(filteredVideos, idx, false);
            });
        }

        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_fav, prefs.isFavorite(item.path) ? "Remove Favorite" : "Add to Favorites", null, false, () -> {
            prefs.toggleFavorite(item.path);
            notifyCurrentListDiff();
            Toast.makeText(this, "Favorites updated", Toast.LENGTH_SHORT).show();
        });
        ArrayList<VideoItem> single = new ArrayList<>(); single.add(item);
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_playlist, "Add to playlist", null, false, () -> promptAddToPlaylist(single));
        if (category == 4 && activePlaylist != null) {
            UiHelper.addSheetRow(this, c, bs, R.drawable.ic_delete, "Remove from playlist", null, true, () -> {
                prefs.removeFromPlaylist(activePlaylist, item.path);
                renderLocal();
            });
        }
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_vault, "Move to Vault", null, false, () -> {
            if (!vaultManager.hasPin()) { startActivity(new Intent(this, VaultActivity.class)); return; }
            confirmMoveToVault(1, () -> {
                ArrayList<VideoItem> list = new ArrayList<>(1);
                list.add(item);
                moveVideosToVault(list);
            });
        });
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_share, "Share", null, false, () -> shareSingleItem(item));
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_rename, "Rename", null, false, () -> {
            EditText et = UiHelper.styledMultilineInput(this, "File name", item.title);
            UiHelper.showDialog(UiHelper.dialogBuilder(this).setTitle("Rename").setView(UiHelper.wrapDialogInput(this, et))
                    .setPositiveButton("Save", (d, w) -> {
                        String nextName = et.getText().toString().trim();
                        if (nextName.isEmpty()) return;
                        if (renameMediaItem(item, nextName)) {
                            markLibraryDirty();
                            loadVideos(false);
                        } else {
                            Toast.makeText(this, "Unable to rename file", Toast.LENGTH_SHORT).show();
                        }
                    }).setNegativeButton("Cancel", null));
        });
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_delete, "Delete", null, true, () -> UiHelper.showConfirmPillDialog(
                this, prefs,
                "Delete",
                "1 file will be permanently deleted from your device.",
                "Delete", true, () -> {
                    if (deleteMediaItem(item)) { markLibraryDirty(); loadVideos(false); }
                    else {
                        ArrayList<VideoItem> singleList = new ArrayList<>();
                        singleList.add(item);
                        requestScopedMediaDelete(singleList, null);
                    }
                }));
        bs.show();
    }

    private void shareSingleItem(VideoItem item) {
        MainFileOpsHelper.shareSingleItem(this, item);
    }

    private boolean renameMediaItem(VideoItem item, String newName) {
        return FileManagerHelper.renameVideoOnDisk(this, item, newName, prefs);
    }

    private boolean deleteMediaItem(VideoItem item) {
        return FileManagerHelper.deleteVideoFromDevice(this, item);
    }

    private void promptAddToPlaylist(ArrayList<VideoItem> items) {
        MainFileOpsHelper.promptAddToPlaylist(this, prefs, items);
    }

    private void shareMultiple(ArrayList<VideoItem> list) {
        MainFileOpsHelper.shareMultiple(this, list);
    }

    private boolean isSelectionActive() {
        return !selectedFolderNames.isEmpty() || !selectedPaths.isEmpty();
    }

    private void clearSelections() {
        selectedFolderNames.clear();
        selectedPaths.clear();
        updateBatchBar();
    }

    private ArrayList<FolderItem> getSelectedFolders() {
        ArrayList<FolderItem> out = new ArrayList<>();
        for (FolderItem f : filteredFolders) {
            String uKey = f.uniqueKey();
            if (selectedFolderNames.contains(uKey) || (f.name != null && selectedFolderNames.contains(f.name))) out.add(f);
        }
        return out;
    }

    private ArrayList<VideoItem> getSelectedTargetVideos() {
        ArrayList<VideoItem> out = new ArrayList<>();
        if (!selectedFolderNames.isEmpty()) {
            HashSet<String> seen = new HashSet<>();
            for (FolderItem f : getSelectedFolders()) {
                for (VideoItem vi : f.videos) {
                    if (vi.path == null || seen.add(vi.path)) out.add(vi);
                }
            }
        } else {
            for (VideoItem vi : filteredVideos) {
                if (selectedPaths.contains(vi.path)) out.add(vi);
            }
        }
        return out;
    }

    private boolean isAllVisibleSelected() {
        if (!selectedFolderNames.isEmpty() || isShowingFolderList()) {
            return !filteredFolders.isEmpty() && selectedFolderNames.size() >= filteredFolders.size();
        }
        return !filteredVideos.isEmpty() && selectedPaths.size() >= filteredVideos.size();
    }

    private void updateBatchBar() {
        int count = selectedFolderNames.size() + selectedPaths.size();
        boolean active = count > 0;
        if (selectionHeaderBar != null) selectionHeaderBar.setVisibility(active && navMode == 0 ? View.VISIBLE : View.GONE);
        if (topBar != null) topBar.setVisibility(active && navMode == 0 ? View.GONE : View.VISIBLE);
        if (tvSelectedCount != null) tvSelectedCount.setText(count + " selected");
        if (ivActionSelectAll != null) {
            boolean dark = prefs.isDarkMode();
            int accent = prefs.getAccentColor();
            ivActionSelectAll.setImageTintList(ColorStateList.valueOf(isAllVisibleSelected() ? accent : NexaTheme.inkPrimary(dark)));
        }
        if (btnActionVault != null) {
            btnActionVault.setVisibility(View.VISIBLE);
            btnActionVault.setAlpha(1.0f);
        }
        applyChromeInsetsAndPalette();
        if (active && fabResumePill != null) {
            fabResumePill.setVisibility(View.GONE);
        } else if (navMode == 0) {
            updateResumeFabVisibility();
        }
        notifyCurrentListDiff();
    }

    private void notifyCurrentListDiff() {
        if (recyclerView == null) return;
        RecyclerView.Adapter<?> a = recyclerView.getAdapter();
        if (a instanceof FolderAdapter) ((FolderAdapter) a).submitList(filteredFolders);
        else if (a instanceof VideoAdapter) ((VideoAdapter) a).submitList(filteredVideos);
        else if (a != null) a.notifyDataSetChanged();
    }

    private void toggleSelectAllVisible() {
        boolean folderScope = !selectedFolderNames.isEmpty() || isShowingFolderList();
        if (folderScope) {
            if (filteredFolders.isEmpty()) return;
            if (selectedFolderNames.size() >= filteredFolders.size()) {
                clearSelections();
                Toast.makeText(this, "Deselected all", Toast.LENGTH_SHORT).show();
            } else {
                selectedPaths.clear();
                for (FolderItem f : filteredFolders) {
                    if (f != null) selectedFolderNames.add(f.uniqueKey());
                }
                updateBatchBar();
                Toast.makeText(this, "All " + selectedFolderNames.size() + " folders selected", Toast.LENGTH_SHORT).show();
            }
        } else {
            if (filteredVideos.isEmpty()) return;
            if (selectedPaths.size() >= filteredVideos.size()) {
                clearSelections();
                Toast.makeText(this, "Deselected all", Toast.LENGTH_SHORT).show();
            } else {
                selectedFolderNames.clear();
                for (VideoItem vi : filteredVideos) {
                    if (vi != null && vi.path != null) selectedPaths.add(vi.path);
                }
                updateBatchBar();
                Toast.makeText(this, "All " + selectedPaths.size() + " videos selected", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void promptRenameSingleSelection() {
        int totalCount = selectedFolderNames.size() + selectedPaths.size();
        if (totalCount != 1) {
            Toast.makeText(this, "Select a single item to rename", Toast.LENGTH_SHORT).show();
            return;
        }
        if (selectedFolderNames.size() == 1) {
            ArrayList<FolderItem> folders = getSelectedFolders();
            if (folders.isEmpty()) return;
            FolderItem folder = folders.get(0);
            if (folder.isSafFolder) {
                Toast.makeText(this, "Cannot rename external SAF root folder", Toast.LENGTH_SHORT).show();
                return;
            }
            EditText et = UiHelper.styledMultilineInput(this, "Folder name", folder.name);
            UiHelper.showDialog(UiHelper.dialogBuilder(this)
                    .setTitle("Rename Folder")
                    .setView(UiHelper.wrapDialogInput(this, et))
                    .setPositiveButton("Rename", (d, w) -> {
                        String nextName = et.getText().toString().trim();
                        if (nextName.isEmpty()) return;
                        if (FileManagerHelper.renameFolderOnDisk(this, folder, nextName, prefs)) {
                            clearSelections();
                            Toast.makeText(this, "Renamed to " + nextName, Toast.LENGTH_SHORT).show();
                            markLibraryDirty();
                            loadVideos(false);
                        } else {
                            Toast.makeText(this, "Unable to rename folder (name may exist or folder is protected)", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .setNegativeButton("Cancel", null));
            return;
        }

        ArrayList<VideoItem> targets = getSelectedTargetVideos();
        if (targets.isEmpty()) return;
        VideoItem item = targets.get(0);
        EditText et = UiHelper.styledMultilineInput(this, "File name", item.title);
        UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Rename")
                .setView(UiHelper.wrapDialogInput(this, et))
                .setPositiveButton("Save", (d, w) -> {
                    String nextName = et.getText().toString().trim();
                    if (nextName.isEmpty()) return;
                    if (FileManagerHelper.renameVideoOnDisk(this, item, nextName, prefs)) {
                        clearSelections();
                        Toast.makeText(this, "Renamed", Toast.LENGTH_SHORT).show();
                        markLibraryDirty();
                        loadVideos(false);
                    } else {
                        Toast.makeText(this, "Unable to rename file (name may exist or file is protected)", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null));
    }

    private void setupMultiSelect() {
        findViewById(R.id.btnBatchCancel).setOnClickListener(v -> clearSelections());
        findViewById(R.id.btnBatchPlayAll).setOnClickListener(v -> {
            ArrayList<VideoItem> targets = getSelectedTargetVideos();
            clearSelections();
            if (!targets.isEmpty()) playList(targets, 0, false);
        });
        findViewById(R.id.btnBatchInfo).setOnClickListener(v -> {
            if (!selectedFolderNames.isEmpty()) showSelectedFoldersProperties();
            else showSelectedVideosProperties();
        });
        findViewById(R.id.btnBatchMore).setOnClickListener(this::showBatchMoreMenu);

        findViewById(R.id.btnActionSelectAll).setOnClickListener(v -> toggleSelectAllVisible());
        findViewById(R.id.btnActionCopy).setOnClickListener(v -> openDestinationPicker(false));
        findViewById(R.id.btnActionMove).setOnClickListener(v -> openDestinationPicker(true));
        findViewById(R.id.btnActionRename).setOnClickListener(v -> promptRenameSingleSelection());
        findViewById(R.id.btnActionVault).setOnClickListener(v -> {
            if (!vaultManager.hasPin()) { startActivity(new Intent(this, VaultActivity.class)); return; }
            ArrayList<VideoItem> targets = getSelectedTargetVideos();
            if (targets.isEmpty()) return;
            confirmMoveToVault(targets.size(), () -> {
                clearSelections();
                moveVideosToVault(targets);
            });
        });

        findViewById(R.id.btnActionDelete).setOnClickListener(v -> {
            ArrayList<FolderItem> selectedFolders = getSelectedFolders();
            ArrayList<File> folderDirs = new ArrayList<>();
            for (FolderItem sf : selectedFolders) {
                File dir = FileManagerHelper.resolveFolderDirectory(sf);
                if (dir != null) folderDirs.add(dir);
            }
            ArrayList<VideoItem> targets = getSelectedTargetVideos();
            if (targets.isEmpty()) return;
            String msg = targets.size() == 1
                    ? "1 file will be permanently deleted from your device."
                    : targets.size() + " files will be permanently deleted from your device.";
            UiHelper.showConfirmPillDialog(
                    this, prefs,
                    "Delete",
                    msg,
                    "Delete", true, () -> {
                        AlertDialog waitDlg = showWaitDialog("Deleting...", "Removing selected files...");
                        scanExec.execute(() -> {
                            int okCount = 0;
                            final ArrayList<VideoItem> failedTargets = new ArrayList<>();
                            for (VideoItem vi : targets) {
                                if (FileManagerHelper.deleteVideoFromDevice(this, vi)) okCount++;
                                else failedTargets.add(vi);
                            }
                            if (failedTargets.isEmpty() && !folderDirs.isEmpty()) {
                                deleteEmptyDirs(folderDirs);
                            }
                            final int finalOk = okCount;
                            mainHandler.post(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                if (waitDlg.isShowing()) waitDlg.dismiss();
                                if (finalOk > 0) {
                                    clearSelections();
                                    Toast.makeText(this, "Deleted " + finalOk + (finalOk == 1 ? " file" : " files"), Toast.LENGTH_SHORT).show();
                                    markLibraryDirty();
                                    loadVideos(false);
                                }
                                if (!failedTargets.isEmpty()) {
                                    requestScopedMediaDelete(failedTargets, folderDirs);
                                }
                            });
                        });
                    });
        });
    }

    private void setupDestinationPicker() {
        View back = findViewById(R.id.btnPickerBack);
        View close = findViewById(R.id.btnPickerClose);
        View create = findViewById(R.id.btnPickerCreate);
        if (back != null) back.setOnClickListener(v -> handlePickerBack());
        if (close != null) close.setOnClickListener(v -> closeDestinationPicker());
        if (create != null) create.setOnClickListener(v -> promptCreatePickerFolder());
        if (btnPickerConfirm != null) btnPickerConfirm.setOnClickListener(v -> executePickerTransfer());
    }

    private void openDestinationPicker(boolean moveMode) {
        if (selectedFolderNames.isEmpty() && selectedPaths.isEmpty()) return;
        pickerMoveMode = moveMode;
        currentPickerDir = FileManagerHelper.getPickerRootDir();
        if (tvPickerTitle != null) tvPickerTitle.setText(moveMode ? "Move to..." : "Copy to...");
        if (btnPickerConfirm != null) btnPickerConfirm.setText(moveMode ? "MOVE HERE" : "COPY HERE");
        if (destinationPickerOverlay != null) destinationPickerOverlay.setVisibility(View.VISIBLE);
        renderPickerDirectory();
    }

    private void closeDestinationPicker() {
        if (destinationPickerOverlay != null) destinationPickerOverlay.setVisibility(View.GONE);
    }

    private void handlePickerBack() {
        File root = FileManagerHelper.getPickerRootDir();
        if (currentPickerDir != null) {
            try {
                String curPath = currentPickerDir.getCanonicalPath();
                String rootPath = root.getCanonicalPath();
                File parent = currentPickerDir.getParentFile();
                if (!curPath.equals(rootPath) && parent != null && curPath.startsWith(rootPath + File.separator)) {
                    currentPickerDir = parent;
                    renderPickerDirectory();
                    return;
                }
            } catch (Exception ignored) {
                File parent = currentPickerDir.getParentFile();
                if (parent != null && !currentPickerDir.getAbsolutePath().equals(root.getAbsolutePath())) {
                    currentPickerDir = parent;
                    renderPickerDirectory();
                    return;
                }
            }
        }
        closeDestinationPicker();
    }

    private HashSet<String> buildBlockedMovingFolderPaths() {
        HashSet<String> blocked = new HashSet<>();
        if (!pickerMoveMode || selectedFolderNames.isEmpty()) return blocked;
        for (FolderItem f : getSelectedFolders()) {
            File dir = FileManagerHelper.resolveFolderDirectory(f);
            if (dir != null) {
                try { blocked.add(dir.getCanonicalPath()); }
                catch (Exception e) { blocked.add(dir.getAbsolutePath()); }
            }
        }
        return blocked;
    }

    private void renderPickerDirectory() {
        if (currentPickerDir == null) currentPickerDir = FileManagerHelper.getPickerRootDir();
        if (tvPickerBreadcrumb != null) {
            tvPickerBreadcrumb.setText(FileManagerHelper.formatDisplayBreadcrumb(currentPickerDir));
        }
        HashSet<String> blocked = buildBlockedMovingFolderPaths();
        ArrayList<FileManagerHelper.PickerDirEntry> entries = FileManagerHelper.listSubdirectories(
                currentPickerDir, prefs.isShowHidden(), allFolders, blocked);
        boolean selfBlocked = pickerMoveMode && FileManagerHelper.isSelfOrDescendantDir(currentPickerDir, blocked);
        if (btnPickerConfirm != null) {
            btnPickerConfirm.setEnabled(!selfBlocked);
            btnPickerConfirm.setAlpha(selfBlocked ? 0.42f : 1.0f);
        }
        if (tvPickerEmpty != null) {
            tvPickerEmpty.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
            tvPickerEmpty.setText("No subfolders here\nTap CREATE or " + (pickerMoveMode ? "MOVE HERE" : "COPY HERE"));
        }
        if (rvPickerFolders != null) {
            rvPickerFolders.setAdapter(new FileManagerHelper.PickerAdapter(entries, entry -> {
                if (entry.disabled) {
                    Toast.makeText(this, "Cannot move folder inside itself", Toast.LENGTH_SHORT).show();
                    return;
                }
                currentPickerDir = entry.dir;
                renderPickerDirectory();
            }));
        }
    }

    private void promptCreatePickerFolder() {
        if (currentPickerDir == null) currentPickerDir = FileManagerHelper.getPickerRootDir();
        EditText et = UiHelper.styledInput(this, "New folder name", null);
        UiHelper.showDialog(UiHelper.dialogBuilder(this)
                .setTitle("Create Folder")
                .setView(UiHelper.wrapDialogInput(this, et))
                .setPositiveButton("Create", (d, w) -> {
                    String clean = FileManagerHelper.sanitizeFileName(et.getText().toString());
                    if (clean.isEmpty()) {
                        Toast.makeText(this, "Enter a valid folder name", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    File target = new File(currentPickerDir, clean);
                    if (target.isDirectory()) {
                        currentPickerDir = target;
                        renderPickerDirectory();
                        Toast.makeText(this, "Opened " + clean, Toast.LENGTH_SHORT).show();
                    } else if (target.mkdirs()) {
                        currentPickerDir = target;
                        renderPickerDirectory();
                        Toast.makeText(this, "Created " + clean, Toast.LENGTH_SHORT).show();
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                            && FileManagerHelper.isMediaStoreDirectory(target, null)) {
                        currentPickerDir = target;
                        renderPickerDirectory();
                        Toast.makeText(this, "Folder \"" + clean + "\" will be created when transferring", Toast.LENGTH_SHORT).show();
                    } else {
                        showTransferAllFilesAccessDialog(
                                "All Files Access is required to create folders inside \""
                                        + currentPickerDir.getName() + "\".");
                    }
                })
                .setNegativeButton("Cancel", null));
    }

    private void executePickerTransfer() {
        if (currentPickerDir == null) return;
        ArrayList<FolderItem> selFolders = getSelectedFolders();
        ArrayList<VideoItem> selVideos = selFolders.isEmpty() ? getSelectedTargetVideos() : new ArrayList<>();
        if (selFolders.isEmpty() && selVideos.isEmpty()) return;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            NexaApp.suppressNextBackgroundLock();
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    103);
            Toast.makeText(this, "Allow storage permission, then try again", Toast.LENGTH_SHORT).show();
            return;
        }

        final File destDir = currentPickerDir;
        final boolean move = pickerMoveMode;
        AlertDialog waitDlg = showWaitDialog(
                move ? "Moving..." : "Copying...",
                (move ? "Moving to " : "Copying to ") + destDir.getName() + "...");
        scanExec.execute(() -> {
            FileManagerHelper.BatchOpResult res = FileManagerHelper.copyOrMoveSelection(
                    this, selFolders, selVideos, destDir, move, prefs);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (waitDlg.isShowing()) waitDlg.dismiss();
                if (!res.pendingDeleteUris.isEmpty()) {
                    requestTransferMoveSourceDelete(res);
                } else if (res.succeeded > 0) {
                    closeDestinationPicker();
                    clearSelections();
                    String msg = (move ? "Moved " : "Copied ") + res.succeeded + (res.succeeded == 1 ? " item" : " items");
                    if (res.failed > 0) {
                        msg += " (" + res.failed + " failed)";
                        if (res.lastError != null && !res.lastError.isEmpty()) {
                            msg += ": " + res.lastError;
                        }
                    }
                    Toast.makeText(this, msg, res.failed > 0 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
                    markLibraryDirty();
                    loadVideos(false);
                } else if (res.needsAllFilesAccess) {
                    String reason = res.lastError != null && !res.lastError.isEmpty()
                            ? res.lastError
                            : ("All Files Access is required to " + (move ? "move" : "copy") + " to \"" + destDir.getName() + "\".");
                    showTransferAllFilesAccessDialog(reason);
                } else {
                    String err = res.lastError != null && !res.lastError.isEmpty()
                            ? res.lastError
                            : ((move ? "Move" : "Copy") + " failed");
                    Toast.makeText(this, err, Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void showTransferAllFilesAccessDialog(String message) {
        if (isFinishing() || isDestroyed()) return;
        boolean canGrantAllFiles = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && !Environment.isExternalStorageManager();
        AlertDialog.Builder b = UiHelper.dialogBuilder(this)
                .setTitle("Folder Access Needed")
                .setMessage(message);
        if (canGrantAllFiles) {
            b.setPositiveButton("Open Settings", (d, w) -> launchAllFilesAccessSettings())
                    .setNegativeButton("Cancel", null);
        } else {
            b.setPositiveButton("OK", null);
        }
        UiHelper.showDialog(b);
    }

    private void requestTransferMoveSourceDelete(FileManagerHelper.BatchOpResult res) {
        ArrayList<Uri> mediaUris = new ArrayList<>();
        for (Uri u : res.pendingDeleteUris) {
            if (u != null && "media".equals(u.getAuthority())) {
                mediaUris.add(u);
            }
        }
        pendingTransferDeletePaths.clear();
        pendingTransferDeletePaths.addAll(res.pendingDeletePaths);
        pendingTransferDeleteDirs.clear();
        pendingTransferDeleteDirs.addAll(res.pendingDeleteDirs);
        pendingTransferMigrations.clear();
        pendingTransferMigrations.addAll(res.pendingMigrations);
        pendingTransferImmediateCount = res.succeeded;
        pendingTransferPendingCount = mediaUris.size();
        pendingTransferFailedCount = res.failed;
        pendingTransferQConfirmed = 0;

        if (mediaUris.isEmpty()) {
            closeDestinationPicker();
            clearSelections();
            Toast.makeText(this, "Copied to destination — original files kept", Toast.LENGTH_LONG).show();
            markLibraryDirty();
            loadVideos(false);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), mediaUris);
                NexaApp.suppressNextBackgroundLock();
                transferMoveDeleteLauncher.launch(new IntentSenderRequest.Builder(pi.getIntentSender()).build());
                return;
            } catch (Exception ignored) {
                NexaApp.clearBackgroundLockSuppression();
            }
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            scanExec.execute(() -> {
                ArrayList<PendingIntent> intents = new ArrayList<>();
                int directOk = 0;
                for (Uri uri : mediaUris) {
                    try {
                        if (getContentResolver().delete(uri, null, null) > 0) directOk++;
                    } catch (SecurityException se) {
                        if (se instanceof RecoverableSecurityException) {
                            PendingIntent pi = ((RecoverableSecurityException) se).getUserAction().getActionIntent();
                            if (pi != null) intents.add(pi);
                        }
                    } catch (Exception ignored) {}
                }
                final int okNow = directOk;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!intents.isEmpty()) {
                        pendingTransferDeleteQQueue.clear();
                        pendingTransferDeleteQQueue.addAll(intents);
                        pendingTransferQConfirmed = okNow;
                        launchNextAndroid10TransferDelete();
                    } else {
                        pendingTransferQConfirmed = okNow;
                        finishAndroid10TransferDelete();
                    }
                });
            });
            return;
        }

        closeDestinationPicker();
        clearSelections();
        Toast.makeText(this, "Copied to destination — grant All Files Access to remove originals", Toast.LENGTH_LONG).show();
        markLibraryDirty();
        loadVideos(false);
    }

    private void launchNextAndroid10TransferDelete() {
        while (!pendingTransferDeleteQQueue.isEmpty()) {
            PendingIntent next = pendingTransferDeleteQQueue.peekFirst();
            if (next != null) {
                try {
                    NexaApp.suppressNextBackgroundLock();
                    transferMoveDeleteLauncher.launch(new IntentSenderRequest.Builder(next.getIntentSender()).build());
                    return;
                } catch (Exception ignored) {
                    NexaApp.clearBackgroundLockSuppression();
                    pendingTransferDeleteQQueue.pollFirst();
                }
            } else {
                pendingTransferDeleteQQueue.pollFirst();
            }
        }
        finishAndroid10TransferDelete();
    }

    private void finishAndroid10TransferDelete() {
        int totalMoved = pendingTransferImmediateCount + pendingTransferQConfirmed;
        int totalCopied = pendingTransferImmediateCount + pendingTransferPendingCount;
        int failedCount = pendingTransferFailedCount;
        pendingTransferImmediateCount = 0;
        pendingTransferPendingCount = 0;
        pendingTransferFailedCount = 0;
        pendingTransferQConfirmed = 0;
        if (totalMoved > 0) {
            finalizePostTransferCleanupAsync();
            String msg = "Moved " + totalMoved + (totalMoved == 1 ? " item" : " items");
            if (failedCount > 0) msg += " (" + failedCount + " failed)";
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
        } else {
            pendingTransferDeletePaths.clear();
            pendingTransferDeleteDirs.clear();
            pendingTransferMigrations.clear();
            Toast.makeText(this,
                    "Copied " + totalCopied + (totalCopied == 1 ? " item" : " items") + " — original files kept",
                    Toast.LENGTH_LONG).show();
        }
        closeDestinationPicker();
        clearSelections();
        markLibraryDirty();
        loadVideos(false);
    }

    private void finalizePostTransferCleanupAsync() {
        final ArrayList<String> pathsCopy = new ArrayList<>(pendingTransferDeletePaths);
        final ArrayList<File> dirsCopy = new ArrayList<>(pendingTransferDeleteDirs);
        final ArrayList<String[]> migrationsCopy = new ArrayList<>(pendingTransferMigrations);
        pendingTransferDeletePaths.clear();
        pendingTransferDeleteDirs.clear();
        pendingTransferMigrations.clear();
        if (pathsCopy.isEmpty() && dirsCopy.isEmpty() && migrationsCopy.isEmpty()) return;
        scanExec.execute(() -> {
            if (!migrationsCopy.isEmpty() && prefs != null) {
                for (String[] pair : migrationsCopy) {
                    if (pair != null && pair.length == 2 && pair[0] != null && pair[1] != null) {
                        FileManagerHelper.migrateVideoPrefsPath(prefs, pair[0], pair[1]);
                    }
                }
            }
            if (!dirsCopy.isEmpty()) {
                deleteEmptyDirs(dirsCopy);
            }
            if (!pathsCopy.isEmpty()) {
                FileManagerHelper.scanPathsAsync(this, pathsCopy);
            }
        });
    }

    private boolean launchNextAndroid10VaultDelete() {
        while (!pendingMainVaultQQueue.isEmpty()) {
            VaultManager.LockOutcome next = pendingMainVaultQQueue.peekFirst();
            if (next != null && next.pendingDeleteIntent != null) {
                try {
                    NexaApp.suppressNextBackgroundLock();
                    vaultMoveDeleteLauncher.launch(new IntentSenderRequest.Builder(
                            next.pendingDeleteIntent.getIntentSender()).build());
                    return true;
                } catch (Exception ignored) {
                    NexaApp.clearBackgroundLockSuppression();
                }
            }
            VaultManager.LockOutcome bad = pendingMainVaultQQueue.pollFirst();
            if (bad != null && bad.vaultFileName != null) {
                vaultManager.deleteVaultByFileName(bad.vaultFileName);
            }
        }
        syncLocalLibraryFromCache();
        if (pendingMainVaultQConfirmedCount > 0) {
            Toast.makeText(this, pendingMainVaultQConfirmedCount + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
        } else if (pendingMainVaultQOriginalCount > 0) {
            Toast.makeText(this, "Cancelled — original files kept", Toast.LENGTH_SHORT).show();
        }
        pendingMainVaultQConfirmedCount = 0;
        pendingMainVaultQOriginalCount = 0;
        return false;
    }

    private void launchNextAndroid10MediaDelete() {
        while (!pendingDeleteQQueue.isEmpty()) {
            PendingIntent next = pendingDeleteQQueue.peekFirst();
            if (next != null) {
                try {
                    NexaApp.suppressNextBackgroundLock();
                    deleteMediaLauncher.launch(new IntentSenderRequest.Builder(next.getIntentSender()).build());
                    return;
                } catch (Exception ignored) {
                    NexaApp.clearBackgroundLockSuppression();
                    pendingDeleteQQueue.pollFirst();
                }
            } else {
                pendingDeleteQQueue.pollFirst();
            }
        }
        if (pendingDeleteQConfirmed > 0) {
            finalizePostScopedDeleteCleanupAsync();
            clearSelections();
            markLibraryDirty();
            loadVideos(false);
            Toast.makeText(this, "Removed " + pendingDeleteQConfirmed + " file(s)", Toast.LENGTH_SHORT).show();
        } else {
            pendingDeleteFolderDirs.clear();
            pendingDeleteMediaItems.clear();
            Toast.makeText(this, "Delete cancelled", Toast.LENGTH_SHORT).show();
        }
        pendingDeleteQConfirmed = 0;
    }

    private void finalizePostScopedDeleteCleanupAsync() {
        final ArrayList<File> dirsCopy = new ArrayList<>(pendingDeleteFolderDirs);
        final ArrayList<VideoItem> itemsCopy = new ArrayList<>(pendingDeleteMediaItems);
        pendingDeleteFolderDirs.clear();
        pendingDeleteMediaItems.clear();
        if (dirsCopy.isEmpty() && itemsCopy.isEmpty()) return;
        scanExec.execute(() -> {
            FileManagerHelper.deleteCompanionSubtitlesForItems(this, itemsCopy);
            deleteEmptyDirs(dirsCopy);
        });
    }

    private static void deleteEmptyDirs(ArrayList<File> dirs) {
        MainFileOpsHelper.deleteEmptyDirs(dirs);
    }

    private void requestScopedMediaDelete(ArrayList<VideoItem> failedItems, ArrayList<File> emptyFolderCandidates) {
        if (failedItems == null || failedItems.isEmpty()) return;
        pendingDeleteFolderDirs.clear();
        if (emptyFolderCandidates != null) pendingDeleteFolderDirs.addAll(emptyFolderCandidates);
        pendingDeleteMediaItems.clear();
        pendingDeleteMediaItems.addAll(failedItems);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ArrayList<Uri> uris = FileManagerHelper.resolveMediaStoreUris(this, failedItems);
            if (!uris.isEmpty()) {
                try {
                    PendingIntent pi = MediaStore.createDeleteRequest(getContentResolver(), uris);
                    NexaApp.suppressNextBackgroundLock();
                    deleteMediaLauncher.launch(new IntentSenderRequest.Builder(pi.getIntentSender()).build());
                    return;
                } catch (Exception ignored) {
                    NexaApp.clearBackgroundLockSuppression();
                }
            }
        } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
            scanExec.execute(() -> {
                ArrayList<Uri> uris = FileManagerHelper.resolveMediaStoreUris(this, failedItems);
                ArrayList<PendingIntent> intents = new ArrayList<>();
                int directOk = 0;
                for (Uri uri : uris) {
                    try {
                        if (getContentResolver().delete(uri, null, null) > 0) directOk++;
                    } catch (SecurityException se) {
                        if (se instanceof RecoverableSecurityException) {
                            PendingIntent pi = ((RecoverableSecurityException) se).getUserAction().getActionIntent();
                            if (pi != null) intents.add(pi);
                        }
                    } catch (Exception ignored) {}
                }
                final int okNow = directOk;
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!intents.isEmpty()) {
                        pendingDeleteQQueue.clear();
                        pendingDeleteQQueue.addAll(intents);
                        pendingDeleteQConfirmed = okNow;
                        launchNextAndroid10MediaDelete();
                    } else if (okNow > 0) {
                        finalizePostScopedDeleteCleanupAsync();
                        clearSelections();
                        markLibraryDirty();
                        loadVideos(false);
                        Toast.makeText(this, "Removed " + okNow + " file(s)", Toast.LENGTH_SHORT).show();
                    } else {
                        pendingDeleteFolderDirs.clear();
                        pendingDeleteMediaItems.clear();
                        Toast.makeText(this, "Cannot delete protected file", Toast.LENGTH_SHORT).show();
                    }
                });
            });
            return;
        }
        pendingDeleteFolderDirs.clear();
        pendingDeleteMediaItems.clear();
        Toast.makeText(this, "Cannot delete protected file", Toast.LENGTH_SHORT).show();
    }

    private void showBatchMoreMenu(View anchor) {
        boolean folderMode = !selectedFolderNames.isEmpty();
        boolean dark = prefs.isDarkMode();
        int cardW = UiHelper.dp(this, 200);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(NexaTheme.roundedStrokeShape(
                NexaTheme.surfaceElevated(dark),
                NexaTheme.borderPopover(dark),
                UiHelper.dp(this, 1),
                UiHelper.dp(this, 16)));
        card.setPadding(UiHelper.dp(this, 4), UiHelper.dp(this, 6), UiHelper.dp(this, 4), UiHelper.dp(this, 6));
        card.setElevation(UiHelper.dp(this, 8));

        PopupWindow popup = new PopupWindow(card, cardW, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setElevation(UiHelper.dp(this, 8));

        if (folderMode) {
            addCompactPopupMenuRow(card, popup, R.drawable.ic_headphone, "Play in background", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) playList(targets, 0, true);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_playlist, "Add to playlist", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) promptAddToPlaylist(targets);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_hide, "Hide", () -> {
                ArrayList<FolderItem> folders = getSelectedFolders();
                for (FolderItem f : folders) {
                    if (f.name != null) prefs.excludeFolder(f.name);
                }
                clearSelections();
                markLibraryDirty();
                loadVideos(false);
                Toast.makeText(this, "Hidden (restore in Settings)", Toast.LENGTH_SHORT).show();
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_share, "Share", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) shareMultiple(targets);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_info, "Properties", this::showSelectedFoldersProperties);
        } else {
            boolean allSelected = !filteredVideos.isEmpty() && selectedPaths.size() >= filteredVideos.size();
            addCompactPopupMenuRow(card, popup, R.drawable.ic_check_circle, allSelected ? "Deselect all" : "Select all", () -> {
                if (allSelected) {
                    selectedPaths.clear();
                } else {
                    for (VideoItem vi : filteredVideos) {
                        if (vi.path != null) selectedPaths.add(vi.path);
                    }
                }
                updateBatchBar();
            });
            ArrayList<VideoItem> selPreview = getSelectedTargetVideos();
            boolean allFav = !selPreview.isEmpty();
            for (VideoItem vi : selPreview) {
                if (vi.path == null || !prefs.isFavorite(vi.path)) {
                    allFav = false;
                    break;
                }
            }
            final boolean removeFav = allFav;
            addCompactPopupMenuRow(card, popup, R.drawable.ic_fav, removeFav ? "Remove from Favorites" : "Add to Favorites", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                int changed = 0;
                for (VideoItem vi : targets) {
                    if (vi.path == null) continue;
                    boolean isFav = prefs.isFavorite(vi.path);
                    if (removeFav && isFav) {
                        prefs.toggleFavorite(vi.path);
                        changed++;
                    } else if (!removeFav && !isFav) {
                        prefs.toggleFavorite(vi.path);
                        changed++;
                    }
                }
                clearSelections();
                if (category == 3) renderLocal();
                else notifyCurrentListDiff();
                Toast.makeText(this,
                        removeFav ? ("Removed " + changed + " from Favorites") : ("Added " + changed + " to Favorites"),
                        Toast.LENGTH_SHORT).show();
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_headphone, "Play in background", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) playList(targets, 0, true);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_playlist, "Add to playlist", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) promptAddToPlaylist(targets);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_share, "Share", () -> {
                ArrayList<VideoItem> targets = getSelectedTargetVideos();
                clearSelections();
                if (!targets.isEmpty()) shareMultiple(targets);
            });
            addCompactPopupMenuRow(card, popup, R.drawable.ic_info, "Properties", this::showSelectedVideosProperties);
        }

        int xOff = anchor.getWidth() - cardW;
        popup.showAsDropDown(anchor, xOff, UiHelper.dp(this, 4));
    }

    private void showSelectedFoldersProperties() {
        MainFileOpsHelper.showSelectedFoldersProperties(this, getSelectedFolders());
    }

    private void showSelectedVideosProperties() {
        MainFileOpsHelper.showSelectedVideosProperties(this, prefs, scanExec, mainHandler, getSelectedTargetVideos());
    }

    private static String formatBytesHuman(long bytes) {
        return MainFileOpsHelper.formatBytesHuman(bytes);
    }

    private static String formatDurationHuman(long ms) {
        return MainFileOpsHelper.formatDurationHuman(ms);
    }

    private void showSortSheet() {
        loadSortForCurrentScope();
        SortSheetHelper.show(this, prefs, sortMode, sortAsc, (optMode, optAsc) -> {
            sortMode = optMode;
            sortAsc = optAsc;
            prefs.setSort(PrefsManager.sortScopeKey(openFolder, category), sortMode, sortAsc);
            renderLocal();
        });
    }

    private void sortFolders(ArrayList<FolderItem> list) {
        final int normSort = FileManagerHelper.normalizeSortCriteria(sortMode);
        Collections.sort(list, (a, b) -> {
            int c;
            switch (normSort) {
                case MediaLibraryScanner.SORT_DATE_MOD:
                    c = Long.compare(folderMaxModDate(a), folderMaxModDate(b));
                    break;
                case MediaLibraryScanner.SORT_DURATION:
                    c = Long.compare(folderSumLen(a), folderSumLen(b));
                    if (c == 0) c = Integer.compare(a.videos.size(), b.videos.size());
                    break;
                case MediaLibraryScanner.SORT_SIZE:
                    c = Long.compare(folderSumSize(a), folderSumSize(b));
                    break;
                default:
                    c = a.name.compareToIgnoreCase(b.name);
                    break;
            }
            if (c == 0 && normSort != MediaLibraryScanner.SORT_NAME) {
                c = a.name.compareToIgnoreCase(b.name);
            }
            return sortAsc ? c : -c;
        });
    }

    private long folderMaxDate(FolderItem f) { long m = 0; for (VideoItem v : f.videos) if (v.dateAdded > m) m = v.dateAdded; return m; }
    private long folderMaxModDate(FolderItem f) { long m = 0; for (VideoItem v : f.videos) { long ts = Math.max(v.dateModified, v.dateAdded); if (ts > m) m = ts; } return m; }
    private long folderMaxLastPlayed(FolderItem f) { long m = 0; for (VideoItem v : f.videos) { long lp = prefs.getLastPlayedEpoch(v.path); if (lp > m) m = lp; } return m; }
    private long folderSumLen(FolderItem f) { long s = 0; for (VideoItem v : f.videos) s += v.duration; return s; }
    private long folderSumSize(FolderItem f) { long s = 0; for (VideoItem v : f.videos) s += v.size; return s; }

    private void pruneSelectionsToVisible() {
        if (navMode != 0) return;
        if (isShowingFolderList()) {
            selectedPaths.clear();
            if (!selectedFolderNames.isEmpty()) {
                HashSet<String> validFolders = new HashSet<>(filteredFolders.size());
                for (FolderItem f : filteredFolders) {
                    if (f == null) continue;
                    validFolders.add(f.uniqueKey());
                    if (f.name != null) validFolders.add(f.name);
                }
                selectedFolderNames.retainAll(validFolders);
            }
        } else {
            selectedFolderNames.clear();
            if (!selectedPaths.isEmpty()) {
                HashSet<String> validPaths = new HashSet<>(filteredVideos.size());
                for (VideoItem vi : filteredVideos) {
                    if (vi != null && vi.path != null) validPaths.add(vi.path);
                }
                selectedPaths.retainAll(validPaths);
            }
        }
    }

    private void filterList(String q) {
        currentSearchQuery = q == null ? "" : q;
        if (openFolder == null && category == 0 && !filterSpec.isActive() && navMode == 0) {
            if (currentSearchQuery.trim().isEmpty()) {
                sortFolders(allFolders);
                filteredFolders.clear();
                filteredFolders.addAll(allFolders);
                attachFolderAdapter();
            } else {
                currentVideos.clear();
                currentVideos.addAll(allVideos);
                showVideoList();
            }
        } else {
            applyCurrentFilterAndAttach();
        }
        pruneSelectionsToVisible();
        updateBatchBar();
    }

    private void playList(ArrayList<VideoItem> list, int pos, boolean bg) {
        playList(list, pos, bg, false);
    }

    private void playList(ArrayList<VideoItem> list, int pos, boolean bg, boolean fromResume) {
        PlaylistHolder.currentList = new ArrayList<>(list);
        PlaylistHolder.currentIndex = pos;
        PlaylistHolder.startInBg = bg;
        Intent i = new Intent(this, PlayerActivity.class);
        i.putExtra("from_resume", fromResume);
        if (pos >= 0 && pos < list.size()) {
            VideoItem chosen = list.get(pos);
            i.putExtra("fallback_path", chosen.path);
            i.putExtra("fallback_title", chosen.title);
            i.putExtra("known_width", chosen.width);
            i.putExtra("known_height", chosen.height);
        }
        startActivity(i);
        overridePendingTransition(R.anim.player_fade_in, 0);
    }

    private void setResumeFabScrollHidden(boolean hide) {
        if (fabResumePill == null || fabResumePill.getVisibility() != View.VISIBLE) return;
        if (resumeFabHiddenByScroll == hide) return;
        resumeFabHiddenByScroll = hide;
        fabResumePill.animate().cancel();
        if (hide) {
            fabResumePill.setClickable(false);
            fabResumePill.animate()
                    .alpha(0f)
                    .translationY(UiHelper.dp(this, 24))
                    .setDuration(180L)
                    .start();
        } else {
            fabResumePill.setClickable(true);
            fabResumePill.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(180L)
                    .start();
        }
    }

    private void updateResumeFabVisibility() {
        if (fabResumePill == null) return;
        if (navMode != 0 || !hasPerm() || !prefs.isShowResumeFab()) {
            fabResumePill.animate().cancel();
            fabResumePill.setVisibility(View.GONE);
            resumeFabHiddenByScroll = false;
            return;
        }
        VideoItem target = prefs.resolveResumeTarget(openFolder, allVideos);
        if (target != null && tvResumeTitle != null) {
            String title = target.title == null || target.title.trim().isEmpty() ? prefs.getLastTitle() : target.title;
            tvResumeTitle.setText(title == null ? "Resume" : title);
        }
        if (target != null) {
            fabResumePill.animate().cancel();
            fabResumePill.setVisibility(View.VISIBLE);
            fabResumePill.setAlpha(1f);
            fabResumePill.setTranslationY(0f);
            fabResumePill.setClickable(true);
            resumeFabHiddenByScroll = false;
        } else {
            fabResumePill.animate().cancel();
            fabResumePill.setVisibility(View.GONE);
            resumeFabHiddenByScroll = false;
        }
    }

    private static int findVideoIndexByPath(ArrayList<VideoItem> list, String path) {
        if (list == null || path == null) return -1;
        for (int i = 0; i < list.size(); i++) {
            if (path.equals(list.get(i).path)) return i;
        }
        return -1;
    }

    private long lastResumeClickElapsedMs = 0L;

    private void resumeLast() {
        long nowMs = android.os.SystemClock.elapsedRealtime();
        if (nowMs - lastResumeClickElapsedMs < 450L) return;
        lastResumeClickElapsedMs = nowMs;
        if (prefs != null && !prefs.isRepoHydrated()) {
            scanExec.execute(() -> {
                prefs.ensureRepoHydrated();
                runOnUiThread(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        lastResumeClickElapsedMs = 0L;
                        resumeLast();
                    }
                });
            });
            return;
        }
        VideoItem target = prefs.resolveResumeTarget(openFolder, allVideos);
        if (target == null) {
            Toast.makeText(this, openFolder != null ? "No recent video in this folder" : "No recent video", Toast.LENGTH_SHORT).show();
            return;
        }
        if (openFolder != null) {
            int filteredIdx = findVideoIndexByPath(filteredVideos, target.path);
            if (filteredIdx >= 0) {
                playList(filteredVideos, filteredIdx, false, true);
                return;
            }
            ArrayList<VideoItem> folderList = new ArrayList<>(openFolder.videos);
            String folderKey = PrefsManager.sortScopeKey(openFolder, 0);
            MediaLibraryScanner.sortVideos(folderList, prefs.getSortMode(folderKey), prefs.isSortAsc(folderKey), prefs);
            int idx = Math.max(0, findVideoIndexByPath(folderList, target.path));
            playList(folderList, idx, false, true);
            return;
        }
        for (FolderItem f : allFolders) {
            if (findVideoIndexByPath(f.videos, target.path) >= 0) {
                ArrayList<VideoItem> folderList = new ArrayList<>(f.videos);
                String folderKey = PrefsManager.sortScopeKey(f, 0);
                MediaLibraryScanner.sortVideos(folderList, prefs.getSortMode(folderKey), prefs.isSortAsc(folderKey), prefs);
                int idx = Math.max(0, findVideoIndexByPath(folderList, target.path));
                playList(folderList, idx, false, true);
                return;
            }
        }
        ArrayList<VideoItem> s = new ArrayList<>();
        s.add(target);
        playList(s, 0, false, true);
    }

    private void showExitToastPill() {
        if (exitToastPill == null) return;
        mainHandler.removeCallbacks(hideExitPillRunnable);
        exitToastPill.animate().cancel();
        if (exitToastPill.getVisibility() != View.VISIBLE) {
            exitToastPill.setAlpha(0f);
            exitToastPill.setTranslationY(UiHelper.dp(this, 10));
            exitToastPill.setVisibility(View.VISIBLE);
        }
        exitToastPill.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(180L)
                .start();
        mainHandler.postDelayed(hideExitPillRunnable, EXIT_BACK_WINDOW_MS);
    }

    private void hideExitToastPill() {
        if (exitToastPill == null || exitToastPill.getVisibility() != View.VISIBLE) return;
        mainHandler.removeCallbacks(hideExitPillRunnable);
        exitToastPill.animate().cancel();
        exitToastPill.animate()
                .alpha(0f)
                .translationY(UiHelper.dp(this, 8))
                .setDuration(180L)
                .withEndAction(() -> {
                    if (exitToastPill != null) {
                        exitToastPill.setVisibility(View.GONE);
                        exitToastPill.setTranslationY(0f);
                    }
                })
                .start();
    }

    private void hideExitToastPillImmediate() {
        mainHandler.removeCallbacks(hideExitPillRunnable);
        lastBackPressMs = 0L;
        if (exitToastPill != null) {
            exitToastPill.animate().cancel();
            exitToastPill.setAlpha(0f);
            exitToastPill.setTranslationY(0f);
            exitToastPill.setVisibility(View.GONE);
        }
    }

    private void handleMainBack() {
        int homeCat = prefs != null ? prefs.getHomeViewMode() : 0;
        if (destinationPickerOverlay != null && destinationPickerOverlay.getVisibility() == View.VISIBLE) {
            hideExitToastPillImmediate();
            handlePickerBack();
        } else if (searchDrawerContainer != null && searchDrawerContainer.getVisibility() == View.VISIBLE) {
            hideExitToastPillImmediate();
            closeSearch();
        } else if (isSelectionActive()) {
            hideExitToastPillImmediate();
            clearSelections();
        } else if (navMode == 1) {
            hideExitToastPillImmediate();
            navMode = 0;
            renderLocal();
        } else if (openFolder != null || category != homeCat || filterSpec.isActive()) {
            hideExitToastPillImmediate();
            if (openFolder != null) {
                String folderKey = "F:" + openFolder.uniqueKey();
                scrollStates.remove(folderKey);
                headerExpandedStates.remove(folderKey);
            } else {
                saveCurrentScrollState();
            }
            openFolder = null;
            category = homeCat;
            filterSpec.reset();
            renderLocal();
        } else {
            long now = android.os.SystemClock.elapsedRealtime();
            if (exitToastPill != null && exitToastPill.getVisibility() == View.VISIBLE
                    && (now - lastBackPressMs) < EXIT_BACK_WINDOW_MS) {
                hideExitToastPillImmediate();
                moveTaskToBack(true);
            } else {
                lastBackPressMs = now;
                showExitToastPill();
            }
        }
    }
}
