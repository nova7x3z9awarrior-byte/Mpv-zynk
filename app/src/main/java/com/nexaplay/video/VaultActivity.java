package com.nexaplay.video;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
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
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class VaultActivity extends AppCompatActivity {
    private static final String VAULT_SORT_SCOPE = "__VAULT__";

    private VaultManager vault;
    private PrefsManager prefs;
    private View vaultRoot, vaultTopBar, vaultHeaderDivider, vaultHeroBadge, pinArea, vaultContentArea, fabAdd;
    private View vaultSearchDrawerContainer, vaultSearchPill, vaultSubBarBlock, vaultSubBarDivider, btnVaultViewDropdown, btnVaultSort;
    private View vaultSelectionActionBar, vaultSelActionDivider, btnVaultBarSelectAll, btnVaultBarRestore, btnVaultBarDelete;
    private TextView tvVaultTitle, tvPinPrompt, tvPinStatus, tvVaultEmpty, btnForgotPin, btnClearVaultSearch;
    private TextView tvVaultViewDrop, tvVaultCountSummary, tvVaultSortLabel;
    private TextView tvVaultBarSelectAll, tvVaultBarRestore, tvVaultBarDelete;
    private ImageView btnVaultBack, btnVaultSelectAll, btnVaultSearch, btnVaultInfo, btnBiometricPin, ivVaultHero;
    private ImageView ivVaultSearchDrawerIcon, ivVaultViewChevron, ivVaultSortIcon;
    private ImageView ivVaultBarSelectAll, ivVaultBarRestore, ivVaultBarDelete;
    private EditText etHiddenPin, etVaultSearch;
    private final TextView[] boxes = new TextView[4];
    private RecyclerView recycler;
    private Button btnConfirmEncrypt;

    private String pinMode = "unlock", firstPin = "", entered = "";
    private int revealedIndex = -1;
    private boolean cursorVisible = true;
    private boolean updatingPinText = false;
    private boolean verifyingPin = false;
    private boolean setupRecoveryPromptShown = false;
    private boolean pickerFallbackScanTriggered = false;
    private boolean unlocked = false, inPickerFolders = false;
    private long unlockedSessionGen = -1L;
    private int activeRecyclerMode = -1; // 0 = vault files, 1 = picker folders, 2 = picker videos
    private FolderItem openPickerFolder = null;
    private String vaultSearchQuery = "";
    private int vaultSortMode = MediaLibraryScanner.SORT_NAME;
    private boolean vaultSortAsc = true;

    private final ExecutorService vaultBgExec = Executors.newSingleThreadExecutor();
    private androidx.appcompat.app.AlertDialog activeWaitDialog = null;
    private long vaultListLoadSeq = 0L;
    private final ArrayList<VideoItem> allVaultVideos = new ArrayList<>();
    private final ArrayList<VideoItem> visibleVaultVideos = new ArrayList<>();
    private final ArrayList<VideoItem> pickerFolderVideos = new ArrayList<>();
    private final HashSet<String> pickedPaths = new HashSet<>();
    private final HashSet<String> selectedVaultKeys = new HashSet<>();
    private final ArrayList<VaultManager.LockOutcome> pendingScopedRollback = new ArrayList<>();
    private int pendingImmediateSuccessCount = 0;
    private final ArrayDeque<VaultManager.LockOutcome> pendingQQueue = new ArrayDeque<>();
    private int pendingQConfirmedCount = 0;
    private int pendingQOriginalCount = 0;

    private final ActivityResultLauncher<IntentSenderRequest> vaultDeleteRequestLauncher =
            registerForActivityResult(new ActivityResultContracts.StartIntentSenderForResult(), result -> {
                if (!pendingQQueue.isEmpty()) {
                    VaultManager.LockOutcome cur = pendingQQueue.pollFirst();
                    if (result != null && result.getResultCode() == RESULT_OK) {
                        if (cur != null && cur.item != null && cur.item.path != null) {
                            ArrayList<String> one = new ArrayList<>(1);
                            one.add(cur.item.path);
                            MainActivity.removeVideosFromLibraryCache(VaultActivity.this, one);
                        }
                        if (cur != null && cur.vaultFileName != null) {
                            final String confirmedName = cur.vaultFileName;
                            vaultBgExec.execute(() -> {
                                vault.markMetaConfirmed(confirmedName);
                                runOnUiThread(() -> {
                                    if (!isFinishing() && !isDestroyed() && unlocked && !inPickerFolders) renderVaultView();
                                });
                            });
                        }
                        pendingQConfirmedCount++;
                        launchNextAndroid10Delete();
                    } else if (cur != null && cur.vaultFileName != null) {
                        final String rollbackName = cur.vaultFileName;
                        vaultBgExec.execute(() -> {
                            vault.deleteVaultByFileName(rollbackName);
                            runOnUiThread(() -> {
                                if (!isFinishing() && !isDestroyed()) launchNextAndroid10Delete();
                            });
                        });
                    } else {
                        launchNextAndroid10Delete();
                    }
                    return;
                }

                if (pendingScopedRollback.isEmpty()) return;
                ArrayList<VaultManager.LockOutcome> outcomes = new ArrayList<>(pendingScopedRollback);
                int immediateOk = pendingImmediateSuccessCount;
                pendingScopedRollback.clear();
                pendingImmediateSuccessCount = 0;

                if (result != null && result.getResultCode() == RESULT_OK) {
                    ArrayList<String> confirmedPaths = new ArrayList<>();
                    ArrayList<String> confirmedVaultNames = new ArrayList<>();
                    for (VaultManager.LockOutcome o : outcomes) {
                        if (o.item != null && o.item.path != null) confirmedPaths.add(o.item.path);
                        if (o.vaultFileName != null) confirmedVaultNames.add(o.vaultFileName);
                    }
                    MainActivity.removeVideosFromLibraryCache(VaultActivity.this, confirmedPaths);
                    int total = immediateOk + confirmedPaths.size();
                    vaultBgExec.execute(() -> {
                        vault.markMetaConfirmedBatch(confirmedVaultNames);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(VaultActivity.this, total + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
                            if (unlocked && !inPickerFolders) renderVaultView();
                        });
                    });
                } else {
                    ArrayList<String> rollbackNames = new ArrayList<>();
                    for (VaultManager.LockOutcome o : outcomes) {
                        if (o.vaultFileName != null) rollbackNames.add(o.vaultFileName);
                    }
                    vaultBgExec.execute(() -> {
                        vault.deleteVaultByFileNames(rollbackNames);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (unlocked && !inPickerFolders) renderVaultView();
                            String msg = immediateOk > 0
                                    ? (immediateOk + " moved, remaining cancelled")
                                    : "Cancelled — original files kept";
                            Toast.makeText(VaultActivity.this, msg, Toast.LENGTH_SHORT).show();
                        });
                    });
                }
            });

    private final Handler pinHandler = new Handler(Looper.getMainLooper());
    private final Runnable cursorBlinkRunnable = new Runnable() {
        @Override public void run() {
            if (!unlocked && !isFinishing() && !isDestroyed()) {
                cursorVisible = !cursorVisible;
                updateBoxes();
                pinHandler.postDelayed(this, 520L);
            }
        }
    };
    private final Runnable maskDigitRunnable = () -> {
        revealedIndex = -1;
        updateBoxes();
    };
    private final Runnable lockoutTickRunnable = new Runnable() {
        @Override public void run() {
            if (unlocked || isFinishing() || isDestroyed()) return;
            long remMs = vault != null ? vault.getLockoutRemainingMs() : 0L;
            if (remMs > 0L) {
                long secs = (remMs + 999L) / 1000L;
                if (etHiddenPin != null) etHiddenPin.setEnabled(false);
                if (tvPinStatus != null) {
                    tvPinStatus.setVisibility(View.VISIBLE);
                    tvPinStatus.setText("Too many wrong attempts. Try again in " + secs + "s");
                }
                pinHandler.postDelayed(this, 500L);
            } else {
                if (etHiddenPin != null) etHiddenPin.setEnabled(true);
                if (tvPinStatus != null) {
                    tvPinStatus.setText("");
                    tvPinStatus.setVisibility(View.GONE);
                }
                focusNativePinKeyboard();
            }
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_vault);

        vault = new VaultManager(this);
        prefs = new PrefsManager(this);
        vaultSortMode = prefs.raw().getInt("vault_sort_m", MediaLibraryScanner.SORT_NAME);
        vaultSortAsc = prefs.raw().getBoolean("vault_sort_a", true);

        vaultRoot = findViewById(R.id.vaultRoot);
        vaultTopBar = findViewById(R.id.vaultTopBar);
        vaultHeaderDivider = findViewById(R.id.vaultHeaderDivider);
        vaultHeroBadge = findViewById(R.id.vaultHeroBadge);
        ivVaultHero = findViewById(R.id.ivVaultHero);
        btnVaultBack = findViewById(R.id.btnVaultBack);
        btnVaultSelectAll = findViewById(R.id.btnVaultSelectAll);
        btnVaultSearch = findViewById(R.id.btnVaultSearch);
        vaultSearchDrawerContainer = findViewById(R.id.vaultSearchDrawerContainer);
        vaultSearchPill = findViewById(R.id.vaultSearchPill);
        ivVaultSearchDrawerIcon = findViewById(R.id.ivVaultSearchDrawerIcon);
        etVaultSearch = findViewById(R.id.etVaultSearch);
        btnClearVaultSearch = findViewById(R.id.btnClearVaultSearch);

        vaultSubBarBlock = findViewById(R.id.vaultSubBarBlock);
        vaultSubBarDivider = findViewById(R.id.vaultSubBarDivider);
        btnVaultViewDropdown = findViewById(R.id.btnVaultViewDropdown);
        tvVaultViewDrop = findViewById(R.id.tvVaultViewDrop);
        ivVaultViewChevron = findViewById(R.id.ivVaultViewChevron);
        tvVaultCountSummary = findViewById(R.id.tvVaultCountSummary);
        btnVaultSort = findViewById(R.id.btnVaultSort);
        ivVaultSortIcon = findViewById(R.id.ivVaultSortIcon);
        tvVaultSortLabel = findViewById(R.id.tvVaultSortLabel);

        ViewCompat.setOnApplyWindowInsetsListener(vaultRoot, (v, insets) -> {
            Insets sys = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
            return insets;
        });

        pinArea = findViewById(R.id.pinArea);
        vaultContentArea = findViewById(R.id.vaultContentArea);
        tvVaultTitle = findViewById(R.id.tvVaultTitle);
        btnVaultInfo = findViewById(R.id.btnVaultInfo);
        tvPinPrompt = findViewById(R.id.tvPinPrompt);
        tvPinStatus = findViewById(R.id.tvPinStatus);
        tvVaultEmpty = findViewById(R.id.tvVaultEmpty);
        btnForgotPin = findViewById(R.id.btnForgotPin);
        btnBiometricPin = findViewById(R.id.btnBiometricPin);
        etHiddenPin = findViewById(R.id.etHiddenPin);

        boxes[0] = findViewById(R.id.pinBox1);
        boxes[1] = findViewById(R.id.pinBox2);
        boxes[2] = findViewById(R.id.pinBox3);
        boxes[3] = findViewById(R.id.pinBox4);
        recycler = findViewById(R.id.vaultRecycler);
        recycler.setLayoutManager(new LinearLayoutManager(this));
        if (recycler.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) recycler.getItemAnimator()).setSupportsChangeAnimations(false);
        }
        btnConfirmEncrypt = findViewById(R.id.btnConfirmEncrypt);
        fabAdd = findViewById(R.id.fabVaultAdd);
        vaultSelectionActionBar = findViewById(R.id.vaultSelectionActionBar);
        vaultSelActionDivider = findViewById(R.id.vaultSelActionDivider);
        btnVaultBarSelectAll = findViewById(R.id.btnVaultBarSelectAll);
        btnVaultBarRestore = findViewById(R.id.btnVaultBarRestore);
        btnVaultBarDelete = findViewById(R.id.btnVaultBarDelete);
        ivVaultBarSelectAll = findViewById(R.id.ivVaultBarSelectAll);
        ivVaultBarRestore = findViewById(R.id.ivVaultBarRestore);
        ivVaultBarDelete = findViewById(R.id.ivVaultBarDelete);
        tvVaultBarSelectAll = findViewById(R.id.tvVaultBarSelectAll);
        tvVaultBarRestore = findViewById(R.id.tvVaultBarRestore);
        tvVaultBarDelete = findViewById(R.id.tvVaultBarDelete);

        applyVaultTheme();

        getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (!handleVaultBack()) {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                    setEnabled(true);
                }
            }
        });
        btnVaultBack.setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        if (btnVaultSelectAll != null) {
            btnVaultSelectAll.setOnClickListener(v -> {
                if (inPickerFolders && openPickerFolder != null) {
                    toggleSelectAllPickerVideos();
                } else if (!inPickerFolders) {
                    toggleSelectAllVaultVideos();
                }
            });
        }
        if (btnVaultBarSelectAll != null) {
            btnVaultBarSelectAll.setOnClickListener(v -> toggleSelectAllVaultVideos());
        }
        if (btnVaultBarRestore != null) {
            btnVaultBarRestore.setOnClickListener(v -> restoreSelectedVaultVideos());
        }
        if (btnVaultBarDelete != null) {
            btnVaultBarDelete.setOnClickListener(v -> confirmDeleteSelectedVaultVideos());
        }
        if (btnVaultSearch != null) {
            btnVaultSearch.setOnClickListener(v -> toggleVaultSearch());
        }
        if (btnClearVaultSearch != null) {
            btnClearVaultSearch.setOnClickListener(v -> {
                if (etVaultSearch != null) etVaultSearch.setText("");
            });
        }
        if (etVaultSearch != null) {
            etVaultSearch.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    vaultSearchQuery = s != null ? s.toString() : "";
                    if (btnClearVaultSearch != null) {
                        btnClearVaultSearch.setVisibility(vaultSearchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                    }
                    if (unlocked && !inPickerFolders) {
                        renderVaultContentList();
                    }
                }
            });
        }
        if (btnVaultViewDropdown != null) {
            btnVaultViewDropdown.setVisibility(View.GONE);
        }
        if (btnVaultSort != null) {
            btnVaultSort.setOnClickListener(v -> SortSheetHelper.show(this, prefs, vaultSortMode, vaultSortAsc, (mode, asc) -> {
                vaultSortMode = mode;
                vaultSortAsc = asc;
                prefs.raw().edit().putInt("vault_sort_m", mode).putBoolean("vault_sort_a", asc).apply();
                renderVaultContentList();
            }));
        }

        btnVaultInfo.setOnClickListener(v -> {
            boolean hasBio = false;
            try {
                hasBio = BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS;
            } catch (Exception ignored) {}
            AlertDialog.Builder dlg = UiHelper.dialogBuilder(this)
                    .setTitle("Private Vault")
                    .setMessage("Media files here are fully encrypted with AES-256 inside private storage and hidden from all gallery apps.");
            if (hasBio) {
                boolean enabled = prefs.isVaultBiometricEnabled();
                dlg.setNeutralButton(enabled ? "Disable Biometric" : "Enable Biometric", (d, w) -> {
                    if (!enabled) {
                        prefs.setVaultBiometricEnabled(true);
                        Toast.makeText(this, "Vault biometric unlock enabled", Toast.LENGTH_SHORT).show();
                    } else {
                        try {
                            new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
                                @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult r) {
                                    prefs.setVaultBiometricEnabled(false);
                                    Toast.makeText(VaultActivity.this, "Vault biometric unlock disabled", Toast.LENGTH_SHORT).show();
                                }
                            }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                                    .setTitle("Disable Biometric Unlock")
                                    .setNegativeButtonText("Cancel")
                                    .build());
                        } catch (Exception e) {
                            Toast.makeText(this, "Biometric verification failed", Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
            dlg.setNegativeButton(vault.hasRecoverySecret() ? "Change Recovery" : "Set Recovery",
                    (d, w) -> showRecoverySetupDialog(false, null));
            dlg.setPositiveButton("OK", null);
            UiHelper.showDialog(dlg);
        });
        btnForgotPin.setOnClickListener(v -> {
            if (vault.hasRecoverySecret()) {
                showRecoveryVerifyDialog();
            } else if (isBiometricHardwareAvailable() && prefs.isVaultBiometricEnabled()) {
                UiHelper.showDialog(UiHelper.dialogBuilder(this)
                        .setTitle("Reset PIN")
                        .setMessage("Verify with biometrics to set a new PIN.")
                        .setPositiveButton("Use Biometric", (d, w) -> tryBiometric(true))
                        .setNegativeButton("Cancel", null));
            } else {
                UiHelper.showDialog(UiHelper.dialogBuilder(this)
                        .setTitle("No Recovery Key Set")
                        .setMessage("This Vault was created without a Recovery Key or biometric unlock. For your privacy, the PIN cannot be bypassed.\n\nIf you remember your PIN, set a Recovery Key under the Vault info button once unlocked.")
                        .setPositiveButton("OK", null));
            }
        });

        btnBiometricPin.setOnClickListener(v -> tryBiometric(false));

        fabAdd.setOnClickListener(v -> {
            closeVaultSearch();
            selectedVaultKeys.clear();
            inPickerFolders = true;
            openPickerFolder = null;
            pickedPaths.clear();
            renderVaultView();
        });
        btnConfirmEncrypt.setOnClickListener(v -> encryptSelected());

        View.OnClickListener openKbListener = v -> focusNativePinKeyboard();
        findViewById(R.id.pinClickArea).setOnClickListener(openKbListener);
        findViewById(R.id.pinBoxes).setOnClickListener(openKbListener);

        etHiddenPin.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                if (updatingPinText || unlocked || verifyingPin) return;
                String digits = s.toString().replaceAll("[^0-9]", "");
                if (digits.length() > 4) digits = digits.substring(0, 4);
                if (!digits.equals(s.toString())) {
                    updatingPinText = true;
                    s.replace(0, s.length(), digits);
                    updatingPinText = false;
                }
                int prevLen = entered.length();
                entered = digits;
                if (entered.length() > prevLen) {
                    revealedIndex = entered.length() - 1;
                    pinHandler.removeCallbacks(maskDigitRunnable);
                    pinHandler.postDelayed(maskDigitRunnable, 300L);
                } else {
                    revealedIndex = -1;
                    pinHandler.removeCallbacks(maskDigitRunnable);
                }
                cursorVisible = true;
                updateBoxes();
                if (entered.length() == 4) {
                    pinHandler.postDelayed(VaultActivity.this::submitEnteredPin, 180L);
                }
            }
        });

        boolean hasBiometric = isBiometricHardwareAvailable();
        boolean bioAllowed = hasBiometric && prefs.isVaultBiometricEnabled();

        if (!vault.hasPin()) {
            pinMode = "create";
            tvPinPrompt.setText("Create 4-Digit PIN");
            btnBiometricPin.setVisibility(View.GONE);
            btnForgotPin.setVisibility(View.GONE);
        } else {
            pinMode = "unlock";
            tvPinPrompt.setText("Enter your PIN");
            btnBiometricPin.setVisibility(bioAllowed ? View.VISIBLE : View.GONE);
            btnForgotPin.setVisibility(View.VISIBLE);
            if (vault.getLockoutRemainingMs() > 0L) {
                startLockoutCountdown();
            } else {
                int fails = vault.getFailedPinAttempts();
                if (fails > 0 && tvPinStatus != null) {
                    int rem = vault.getRemainingPinAttempts();
                    tvPinStatus.setVisibility(View.VISIBLE);
                    tvPinStatus.setText(rem + (rem == 1 ? " attempt left" : " attempts left"));
                }
                if (bioAllowed) tryBiometric(false);
            }
        }
        updateBoxes();
        pinHandler.postDelayed(cursorBlinkRunnable, 520L);
        pinHandler.postDelayed(this::focusNativePinKeyboard, 180L);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (unlocked && unlockedSessionGen != NexaApp.getSessionGeneration()) {
            relockVaultSession();
        }
    }

    private void relockVaultSession() {
        unlocked = false;
        unlockedSessionGen = -1L;
        inPickerFolders = false;
        openPickerFolder = null;
        verifyingPin = false;
        allVaultVideos.clear();
        visibleVaultVideos.clear();
        pickerFolderVideos.clear();
        pickedPaths.clear();
        selectedVaultKeys.clear();
        closeVaultSearch();
        if (recycler != null) {
            recycler.setAdapter(null);
            activeRecyclerMode = -1;
        }
        if (vaultSelectionActionBar != null) vaultSelectionActionBar.setVisibility(View.GONE);
        if (btnConfirmEncrypt != null) btnConfirmEncrypt.setVisibility(View.GONE);
        if (fabAdd != null) fabAdd.setVisibility(View.GONE);
        if (btnVaultSelectAll != null) btnVaultSelectAll.setVisibility(View.GONE);
        if (btnVaultSearch != null) btnVaultSearch.setVisibility(View.GONE);
        if (btnVaultInfo != null) btnVaultInfo.setVisibility(View.GONE);
        if (tvVaultTitle != null) {
            tvVaultTitle.setText("Private Vault");
            tvVaultTitle.setVisibility(View.GONE);
        }
        if (vaultHeaderDivider != null) vaultHeaderDivider.setVisibility(View.GONE);
        if (vaultContentArea != null) vaultContentArea.setVisibility(View.GONE);
        if (pinArea != null) pinArea.setVisibility(View.VISIBLE);
        if (btnVaultBack != null) {
            btnVaultBack.setImageResource(R.drawable.ic_back);
            btnVaultBack.setContentDescription(getString(R.string.cd_back));
        }

        boolean bioAllowed = isBiometricHardwareAvailable() && prefs.isVaultBiometricEnabled();
        if (!vault.hasPin()) {
            pinMode = "create";
            tvPinPrompt.setText("Create 4-Digit PIN");
            btnBiometricPin.setVisibility(View.GONE);
            btnForgotPin.setVisibility(View.GONE);
        } else {
            pinMode = "unlock";
            tvPinPrompt.setText("Enter your PIN");
            btnBiometricPin.setVisibility(bioAllowed ? View.VISIBLE : View.GONE);
            btnForgotPin.setVisibility(View.VISIBLE);
        }
        setHiddenPinValue("");
        pinHandler.removeCallbacks(cursorBlinkRunnable);
        pinHandler.postDelayed(cursorBlinkRunnable, 520L);
        if (vault.hasPin()) {
            if (vault.getLockoutRemainingMs() > 0L) {
                startLockoutCountdown();
            } else {
                int fails = vault.getFailedPinAttempts();
                if (tvPinStatus != null) {
                    if (fails > 0) {
                        int rem = vault.getRemainingPinAttempts();
                        tvPinStatus.setVisibility(View.VISIBLE);
                        tvPinStatus.setText(rem + (rem == 1 ? " attempt left" : " attempts left"));
                    } else {
                        tvPinStatus.setText("");
                        tvPinStatus.setVisibility(View.GONE);
                    }
                }
                if (bioAllowed) tryBiometric(false);
            }
        }
        pinHandler.postDelayed(this::focusNativePinKeyboard, 180L);
    }

    private boolean isBiometricHardwareAvailable() {
        try {
            return BiometricManager.from(this).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Exception ignored) {
            return false;
        }
    }

    private void startLockoutCountdown() {
        pinHandler.removeCallbacks(lockoutTickRunnable);
        pinHandler.post(lockoutTickRunnable);
    }

    private void applyVaultTheme() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int bg = NexaTheme.bgPlain(dark);
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        int lineSubtle = NexaTheme.lineSubtle(dark);

        NexaTheme.applySystemBars(this, dark, bg, bg);
        vaultRoot.setBackgroundColor(bg);
        vaultTopBar.setBackgroundColor(bg);
        vaultHeaderDivider.setBackgroundColor(lineSubtle);
        vaultContentArea.setBackgroundColor(bg);
        if (vaultSubBarDivider != null) vaultSubBarDivider.setBackgroundColor(lineSubtle);

        btnVaultBack.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (btnVaultSearch != null) btnVaultSearch.setImageTintList(ColorStateList.valueOf(inkPrimary));
        btnVaultInfo.setImageTintList(ColorStateList.valueOf(inkPrimary));
        updateVaultSelectAllUi();
        tvVaultTitle.setTextColor(inkPrimary);
        tvVaultTitle.setTypeface(NexaTheme.inter(this, 700));

        if (vaultSearchDrawerContainer != null) vaultSearchDrawerContainer.setBackgroundColor(bg);
        if (vaultSearchPill != null) {
            vaultSearchPill.setBackground(NexaTheme.roundedStrokeShape(
                    NexaTheme.pillBg(dark),
                    NexaTheme.borderPopover(dark),
                    UiHelper.dp(this, 1),
                    UiHelper.dp(this, 12)));
        }
        if (ivVaultSearchDrawerIcon != null) ivVaultSearchDrawerIcon.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (etVaultSearch != null) {
            etVaultSearch.setTextColor(inkPrimary);
            etVaultSearch.setHintTextColor(inkSecondary);
            etVaultSearch.setTypeface(NexaTheme.inter(this, 400));
        }
        if (btnClearVaultSearch != null) btnClearVaultSearch.setTextColor(inkSecondary);

        if (tvVaultViewDrop != null) {
            tvVaultViewDrop.setTextColor(inkPrimary);
            tvVaultViewDrop.setTypeface(NexaTheme.inter(this, 600));
        }
        if (ivVaultViewChevron != null) ivVaultViewChevron.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (tvVaultCountSummary != null) {
            tvVaultCountSummary.setTextColor(inkSecondary);
            tvVaultCountSummary.setTypeface(NexaTheme.inter(this, 500));
        }
        if (ivVaultSortIcon != null) ivVaultSortIcon.setImageTintList(ColorStateList.valueOf(inkSecondary));
        if (tvVaultSortLabel != null) {
            tvVaultSortLabel.setTextColor(inkSecondary);
            tvVaultSortLabel.setTypeface(NexaTheme.inter(this, 600));
        }

        vaultHeroBadge.setBackground(NexaTheme.roundedShape(prefs.getAccentSoftColor(), UiHelper.dp(this, 18)));
        ivVaultHero.setImageTintList(ColorStateList.valueOf(accent));
        tvPinPrompt.setTextColor(inkPrimary);
        tvPinPrompt.setTypeface(NexaTheme.inter(this, 700));

        tvVaultEmpty.setTextColor(inkSecondary);
        tvVaultEmpty.setTypeface(NexaTheme.inter(this, 500));

        btnBiometricPin.setImageTintList(ColorStateList.valueOf(accent));
        btnForgotPin.setTextColor(accent);
        btnForgotPin.setTypeface(NexaTheme.inter(this, 600));

        fabAdd.setBackground(NexaTheme.roundedShape(accent, UiHelper.dp(this, 16)));
        ViewCompat.setBackgroundTintList(btnConfirmEncrypt, null);
        btnConfirmEncrypt.setBackground(NexaTheme.roundedShape(accent, UiHelper.dp(this, 16)));
        btnConfirmEncrypt.setTypeface(NexaTheme.inter(this, 700));
        if (vaultSelectionActionBar != null) vaultSelectionActionBar.setBackgroundColor(NexaTheme.surfaceElevated(dark));
        if (vaultSelActionDivider != null) vaultSelActionDivider.setBackgroundColor(lineSubtle);
        if (ivVaultBarRestore != null) ivVaultBarRestore.setImageTintList(ColorStateList.valueOf(inkPrimary));
        if (tvVaultBarRestore != null) {
            tvVaultBarRestore.setTextColor(inkSecondary);
            tvVaultBarRestore.setTypeface(NexaTheme.inter(this, 500));
        }
        if (ivVaultBarDelete != null) ivVaultBarDelete.setImageTintList(ColorStateList.valueOf(0xFFEF4444));
        if (tvVaultBarDelete != null) {
            tvVaultBarDelete.setTextColor(0xFFEF4444);
            tvVaultBarDelete.setTypeface(NexaTheme.inter(this, 500));
        }
        if (tvVaultBarSelectAll != null) tvVaultBarSelectAll.setTypeface(NexaTheme.inter(this, 500));
    }

    private void toggleVaultSearch() {
        if (vaultSearchDrawerContainer == null) return;
        if (vaultSearchDrawerContainer.getVisibility() == View.VISIBLE) {
            closeVaultSearch();
        } else {
            vaultSearchDrawerContainer.setVisibility(View.VISIBLE);
            if (etVaultSearch != null) {
                etVaultSearch.requestFocus();
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(etVaultSearch, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    }

    private void closeVaultSearch() {
        if (vaultSearchDrawerContainer != null) {
            vaultSearchDrawerContainer.setVisibility(View.GONE);
        }
        if (etVaultSearch != null) {
            etVaultSearch.setText("");
            etVaultSearch.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(etVaultSearch.getWindowToken(), 0);
        }
        vaultSearchQuery = "";
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        dismissActiveWaitDialog();
        pinHandler.removeCallbacksAndMessages(null);
        vaultBgExec.shutdown();
    }

    private void focusNativePinKeyboard() {
        if (unlocked || etHiddenPin == null || !etHiddenPin.isEnabled()) return;
        etHiddenPin.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(etHiddenPin, InputMethodManager.SHOW_IMPLICIT);
    }

    private void hideNativeKeyboard() {
        if (etHiddenPin == null) return;
        etHiddenPin.clearFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(etHiddenPin.getWindowToken(), 0);
    }

    private void setHiddenPinValue(String val) {
        updatingPinText = true;
        entered = val;
        etHiddenPin.setText(val);
        etHiddenPin.setSelection(val.length());
        updatingPinText = false;
        revealedIndex = -1;
        pinHandler.removeCallbacks(maskDigitRunnable);
        updateBoxes();
    }

    private void submitEnteredPin() {
        if (unlocked || verifyingPin || entered.length() < 4) return;
        String curPin = entered;
        if ("create".equals(pinMode)) {
            firstPin = curPin;
            pinMode = "confirm";
            tvPinPrompt.setText("Confirm your PIN");
            if (tvPinStatus != null) tvPinStatus.setVisibility(View.GONE);
            setHiddenPinValue("");
        } else if ("confirm".equals(pinMode)) {
            if (firstPin.equals(curPin)) {
                showRecoverySetupDialog(true, firstPin);
            } else {
                Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show();
                pinMode = "create";
                tvPinPrompt.setText("Create 4-Digit PIN");
                setHiddenPinValue("");
            }
        } else if ("reset_create".equals(pinMode)) {
            firstPin = curPin;
            pinMode = "reset_confirm";
            tvPinPrompt.setText("Confirm your new PIN");
            if (tvPinStatus != null) tvPinStatus.setVisibility(View.GONE);
            setHiddenPinValue("");
        } else if ("reset_confirm".equals(pinMode)) {
            if (firstPin.equals(curPin)) {
                verifyingPin = true;
                vaultBgExec.execute(() -> {
                    vault.setPin(firstPin);
                    runOnUiThread(() -> {
                        verifyingPin = false;
                        if (isFinishing() || isDestroyed()) return;
                        Toast.makeText(this, "Vault PIN updated", Toast.LENGTH_SHORT).show();
                        unlockSuccess();
                    });
                });
            } else {
                Toast.makeText(this, "PINs do not match", Toast.LENGTH_SHORT).show();
                pinMode = "reset_create";
                tvPinPrompt.setText("Create New 4-Digit PIN");
                setHiddenPinValue("");
            }
        } else {
            if (vault.getLockoutRemainingMs() > 0L) {
                setHiddenPinValue("");
                startLockoutCountdown();
                return;
            }
            verifyingPin = true;
            vaultBgExec.execute(() -> {
                VaultManager.PinCheckResult res = vault.checkPinWithLockout(curPin);
                runOnUiThread(() -> {
                    verifyingPin = false;
                    if (isFinishing() || isDestroyed()) return;
                    if (res.success) {
                        if (tvPinStatus != null) {
                            tvPinStatus.setText("");
                            tvPinStatus.setVisibility(View.GONE);
                        }
                        unlockSuccess();
                    } else if (res.lockedOut) {
                        setHiddenPinValue("");
                        startLockoutCountdown();
                    } else {
                        if (tvPinStatus != null) {
                            tvPinStatus.setVisibility(View.VISIBLE);
                            tvPinStatus.setText("Wrong PIN • " + res.remainingAttempts
                                    + (res.remainingAttempts == 1 ? " attempt left" : " attempts left"));
                        }
                        setHiddenPinValue("");
                    }
                });
            });
        }
    }

    private EditText addRecoveryInputRow(LinearLayout parent, String hint, boolean dark, int accent, int topMarginDp) {
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(NexaTheme.roundedStrokeShape(
                NexaTheme.pillBg(dark),
                NexaTheme.borderPopover(dark),
                UiHelper.dp(this, 1),
                UiHelper.dp(this, 14)));
        row.setPadding(UiHelper.dp(this, 14), UiHelper.dp(this, 2), UiHelper.dp(this, 4), UiHelper.dp(this, 2));

        EditText et = new EditText(this);
        et.setHint(hint);
        et.setBackground(null);
        et.setSingleLine(true);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setTransformationMethod(PasswordTransformationMethod.getInstance());
        et.setTextColor(inkPrimary);
        et.setHintTextColor(inkSecondary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        et.setTypeface(NexaTheme.inter(this, 500));
        et.setPadding(0, UiHelper.dp(this, 11), UiHelper.dp(this, 6), UiHelper.dp(this, 11));
        row.addView(et, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        ImageView eye = new ImageView(this);
        eye.setImageResource(R.drawable.ic_eye_outline);
        eye.setImageTintList(ColorStateList.valueOf(inkSecondary));
        eye.setContentDescription("Show recovery key");
        int iconPad = UiHelper.dp(this, 13);
        eye.setPadding(iconPad, iconPad, iconPad, iconPad);
        TypedValue tvAttr = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tvAttr, true)) {
            eye.setBackgroundResource(tvAttr.resourceId);
        }
        final boolean[] visible = {false};
        eye.setOnClickListener(v -> {
            visible[0] = !visible[0];
            int sel = et.getSelectionEnd();
            et.setTransformationMethod(visible[0] ? null : PasswordTransformationMethod.getInstance());
            eye.setImageTintList(ColorStateList.valueOf(visible[0] ? accent : inkSecondary));
            eye.setContentDescription(visible[0] ? "Hide recovery key" : "Show recovery key");
            int len = et.getText() != null ? et.getText().length() : 0;
            et.setSelection(sel >= 0 ? Math.min(sel, len) : len);
        });
        row.addView(eye, new LinearLayout.LayoutParams(UiHelper.dp(this, 48), UiHelper.dp(this, 48)));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = UiHelper.dp(this, topMarginDp);
        parent.addView(row, lp);
        return et;
    }

    private void showRecoverySetupDialog(boolean initialSetup, final String pendingPin) {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 24), UiHelper.dp(this, 24), UiHelper.dp(this, 22));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(initialSetup ? "Set Recovery Key" : (vault.hasRecoverySecret() ? "Change Recovery Key" : "Set Recovery Key"));
        tvTitle.setTextColor(inkPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tvTitle.setTypeface(NexaTheme.inter(this, 700));
        root.addView(tvTitle);

        TextView hintMsg = new TextView(this);
        hintMsg.setText("Create a Recovery Key (at least 4 characters). You will need it if you ever forget your Vault PIN.");
        hintMsg.setTextColor(inkSecondary);
        hintMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        hintMsg.setTypeface(NexaTheme.inter(this, 400));
        hintMsg.setLineSpacing(UiHelper.dp(this, 2f), 1.2f);
        LinearLayout.LayoutParams msgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        msgLp.topMargin = UiHelper.dp(this, 8);
        root.addView(hintMsg, msgLp);

        EditText etRec1 = addRecoveryInputRow(root, "Recovery Key / PIN", dark, accent, 16);
        EditText etRec2 = addRecoveryInputRow(root, "Confirm Recovery Key / PIN", dark, accent, 10);

        TextView tvError = new TextView(this);
        tvError.setTextColor(0xFFF43F5E);
        tvError.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvError.setTypeface(NexaTheme.inter(this, 500));
        tvError.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        errLp.topMargin = UiHelper.dp(this, 8);
        root.addView(tvError, errLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = UiHelper.dp(this, 20);

        AlertDialog dlg = UiHelper.dialogBuilder(this)
                .setView(root)
                .setCancelable(!initialSetup)
                .create();

        float pillRadius = UiHelper.dp(this, 22);
        TextView btnCancel = new TextView(this);
        btnCancel.setId(android.R.id.button2);
        btnCancel.setText("Cancel");
        btnCancel.setTextColor(inkSecondary);
        btnCancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnCancel.setTypeface(NexaTheme.inter(this, 600));
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setSingleLine(true);
        btnCancel.setIncludeFontPadding(false);
        btnCancel.setMinWidth(UiHelper.dp(this, 100));
        btnCancel.setPadding(UiHelper.dp(this, 20), 0, UiHelper.dp(this, 20), 0);
        btnCancel.setBackground(NexaTheme.roundedStrokeShape(
                Color.TRANSPARENT, NexaTheme.borderPopover(dark), UiHelper.dp(this, 1), pillRadius));
        btnCancel.setOnClickListener(v -> {
            dlg.dismiss();
            if (initialSetup) {
                firstPin = "";
                pinMode = "create";
                tvPinPrompt.setText("Create 4-Digit PIN");
                setHiddenPinValue("");
                Toast.makeText(this, "Recovery key is required to finish setup", Toast.LENGTH_SHORT).show();
                focusNativePinKeyboard();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiHelper.dp(this, 48));
        clp.setMarginEnd(UiHelper.dp(this, 10));
        btnRow.addView(btnCancel, clp);

        TextView btnSave = new TextView(this);
        btnSave.setId(android.R.id.button1);
        btnSave.setText("Save");
        btnSave.setTextColor(0xFFFFFFFF);
        btnSave.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnSave.setTypeface(NexaTheme.inter(this, 700));
        btnSave.setGravity(Gravity.CENTER);
        btnSave.setSingleLine(true);
        btnSave.setIncludeFontPadding(false);
        btnSave.setMinWidth(UiHelper.dp(this, 100));
        btnSave.setPadding(UiHelper.dp(this, 22), 0, UiHelper.dp(this, 22), 0);
        btnSave.setBackground(NexaTheme.roundedShape(accent, pillRadius));
        btnRow.addView(btnSave, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiHelper.dp(this, 48)));

        root.addView(btnRow, rlp);
        UiHelper.showDialog(dlg);

        TextWatcher clearErrWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (tvError.getVisibility() == View.VISIBLE) tvError.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable s) {}
        };
        etRec1.addTextChangedListener(clearErrWatcher);
        etRec2.addTextChangedListener(clearErrWatcher);

        btnSave.setOnClickListener(v -> {
            String s1 = etRec1.getText() != null ? etRec1.getText().toString().trim() : "";
            String s2 = etRec2.getText() != null ? etRec2.getText().toString().trim() : "";
            if (s1.length() < 4) {
                tvError.setText("Enter at least 4 characters.");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            if (!s1.equals(s2)) {
                tvError.setText("Recovery keys do not match.");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            dlg.dismiss();
            verifyingPin = true;
            vaultBgExec.execute(() -> {
                if (initialSetup && pendingPin != null) {
                    vault.setPin(pendingPin);
                }
                vault.setRecoverySecret(s1);
                runOnUiThread(() -> {
                    verifyingPin = false;
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, initialSetup ? "Vault PIN & Recovery Key saved" : "Recovery Key updated", Toast.LENGTH_SHORT).show();
                    if (initialSetup && !unlocked) {
                        unlockSuccess();
                    }
                });
            });
        });
    }

    private void showRecoveryVerifyDialog() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(UiHelper.dp(this, 24), UiHelper.dp(this, 24), UiHelper.dp(this, 24), UiHelper.dp(this, 22));

        TextView tvTitle = new TextView(this);
        tvTitle.setText("Recover Vault PIN");
        tvTitle.setTextColor(inkPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tvTitle.setTypeface(NexaTheme.inter(this, 700));
        root.addView(tvTitle);

        TextView msg = new TextView(this);
        msg.setText("Enter your Recovery Key to reset your Vault PIN.");
        msg.setTextColor(inkSecondary);
        msg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        msg.setTypeface(NexaTheme.inter(this, 400));
        msg.setLineSpacing(UiHelper.dp(this, 2f), 1.2f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = UiHelper.dp(this, 8);
        root.addView(msg, mlp);

        EditText etRec = addRecoveryInputRow(root, "Recovery Key / PIN", dark, accent, 16);

        TextView tvError = new TextView(this);
        tvError.setTextColor(0xFFF43F5E);
        tvError.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tvError.setTypeface(NexaTheme.inter(this, 500));
        tvError.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        errLp.topMargin = UiHelper.dp(this, 8);
        root.addView(tvError, errLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = UiHelper.dp(this, 20);

        AlertDialog dlg = UiHelper.dialogBuilder(this)
                .setView(root)
                .setCancelable(true)
                .create();

        float pillRadius = UiHelper.dp(this, 22);
        TextView btnCancel = new TextView(this);
        btnCancel.setId(android.R.id.button2);
        btnCancel.setText("Cancel");
        btnCancel.setTextColor(inkSecondary);
        btnCancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnCancel.setTypeface(NexaTheme.inter(this, 600));
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setSingleLine(true);
        btnCancel.setIncludeFontPadding(false);
        btnCancel.setMinWidth(UiHelper.dp(this, 100));
        btnCancel.setPadding(UiHelper.dp(this, 20), 0, UiHelper.dp(this, 20), 0);
        btnCancel.setBackground(NexaTheme.roundedStrokeShape(
                Color.TRANSPARENT, NexaTheme.borderPopover(dark), UiHelper.dp(this, 1), pillRadius));
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiHelper.dp(this, 48));
        clp.setMarginEnd(UiHelper.dp(this, 10));
        btnRow.addView(btnCancel, clp);

        TextView btnVerify = new TextView(this);
        btnVerify.setId(android.R.id.button1);
        btnVerify.setText("Verify");
        btnVerify.setTextColor(0xFFFFFFFF);
        btnVerify.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnVerify.setTypeface(NexaTheme.inter(this, 700));
        btnVerify.setGravity(Gravity.CENTER);
        btnVerify.setSingleLine(true);
        btnVerify.setIncludeFontPadding(false);
        btnVerify.setMinWidth(UiHelper.dp(this, 100));
        btnVerify.setPadding(UiHelper.dp(this, 22), 0, UiHelper.dp(this, 22), 0);
        btnVerify.setBackground(NexaTheme.roundedShape(accent, pillRadius));
        btnRow.addView(btnVerify, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiHelper.dp(this, 48)));

        root.addView(btnRow, rlp);
        UiHelper.showDialog(dlg);

        final Runnable recLockoutTick = new Runnable() {
            @Override public void run() {
                if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                long rem = vault.getRecoveryLockoutRemainingMs();
                if (rem > 0L) {
                    long secs = (rem + 999L) / 1000L;
                    etRec.setEnabled(false);
                    btnVerify.setEnabled(false);
                    btnVerify.setAlpha(0.5f);
                    tvError.setText("Too many wrong attempts. Try again in " + secs + "s");
                    tvError.setVisibility(View.VISIBLE);
                    pinHandler.postDelayed(this, 500L);
                } else {
                    etRec.setEnabled(true);
                    btnVerify.setEnabled(true);
                    btnVerify.setAlpha(1f);
                    if (tvError.getText() != null && tvError.getText().toString().startsWith("Too many")) {
                        tvError.setVisibility(View.GONE);
                    }
                }
            }
        };
        dlg.setOnDismissListener(d -> pinHandler.removeCallbacks(recLockoutTick));
        if (vault.getRecoveryLockoutRemainingMs() > 0L) {
            pinHandler.post(recLockoutTick);
        }

        etRec.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (tvError.getVisibility() == View.VISIBLE && etRec.isEnabled()) tvError.setVisibility(View.GONE);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        btnVerify.setOnClickListener(v -> {
            long remMs = vault.getRecoveryLockoutRemainingMs();
            if (remMs > 0L) {
                pinHandler.post(recLockoutTick);
                return;
            }
            String rec = etRec.getText() != null ? etRec.getText().toString().trim() : "";
            if (rec.isEmpty()) {
                tvError.setText("Enter your recovery key.");
                tvError.setVisibility(View.VISIBLE);
                return;
            }
            btnVerify.setEnabled(false);
            vaultBgExec.execute(() -> {
                VaultManager.PinCheckResult res = vault.checkRecoveryWithLockout(rec);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !dlg.isShowing()) return;
                    if (res.success) {
                        pinHandler.removeCallbacks(recLockoutTick);
                        dlg.dismiss();
                        vault.resetPinLockout();
                        pinHandler.removeCallbacks(lockoutTickRunnable);
                        if (etHiddenPin != null) etHiddenPin.setEnabled(true);
                        if (tvPinStatus != null) {
                            tvPinStatus.setText("");
                            tvPinStatus.setVisibility(View.GONE);
                        }
                        pinMode = "reset_create";
                        firstPin = "";
                        setHiddenPinValue("");
                        tvPinPrompt.setText("Create New 4-Digit PIN");
                        focusNativePinKeyboard();
                    } else if (res.lockedOut) {
                        pinHandler.post(recLockoutTick);
                    } else {
                        btnVerify.setEnabled(true);
                        tvError.setText("Incorrect recovery key. " + res.remainingAttempts + " attempt(s) left.");
                        tvError.setVisibility(View.VISIBLE);
                    }
                });
            });
        });
    }

    private void tryBiometric(boolean resetOnAuth) {
        try {
            if (!isBiometricHardwareAvailable()) return;
            if (!prefs.isVaultBiometricEnabled()) return;
            new BiometricPrompt(this, ContextCompat.getMainExecutor(this), new BiometricPrompt.AuthenticationCallback() {
                @Override public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult r) {
                    vault.resetPinLockout();
                    pinHandler.removeCallbacks(lockoutTickRunnable);
                    if (etHiddenPin != null) etHiddenPin.setEnabled(true);
                    if (tvPinStatus != null) {
                        tvPinStatus.setText("");
                        tvPinStatus.setVisibility(View.GONE);
                    }
                    if (resetOnAuth) {
                        pinMode = "reset_create";
                        firstPin = "";
                        setHiddenPinValue("");
                        tvPinPrompt.setText("Create New 4-Digit PIN");
                        focusNativePinKeyboard();
                    } else {
                        unlockSuccess();
                    }
                }
            }).authenticate(new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Private Vault")
                    .setNegativeButtonText("Use PIN")
                    .build());
        } catch (Exception ignored) {}
    }

    private void updateBoxes() {
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int ink = NexaTheme.inkPrimary(dark);
        int fill = NexaTheme.pillBg(dark);
        int idleBorder = NexaTheme.borderPopover(dark);
        float radius = UiHelper.dp(this, 14);
        int activeStroke = UiHelper.dp(this, 2);
        int idleStroke = UiHelper.dp(this, 1);

        for (int i = 0; i < 4; i++) {
            boolean hasDigit = i < entered.length();
            boolean isActive = !unlocked && i == entered.length();
            boxes[i].setTextColor(isActive && !hasDigit ? accent : ink);
            boxes[i].setTypeface(NexaTheme.inter(this, 700));
            boxes[i].setBackground(NexaTheme.roundedStrokeShape(
                    fill,
                    isActive ? accent : idleBorder,
                    isActive ? activeStroke : idleStroke,
                    radius));
            if (hasDigit) {
                if (i == revealedIndex) {
                    boxes[i].setText(String.valueOf(entered.charAt(i)));
                } else {
                    boxes[i].setText("●");
                }
            } else if (isActive && cursorVisible) {
                boxes[i].setText("|");
            } else {
                boxes[i].setText("");
            }
        }
    }

    private void unlockSuccess() {
        unlocked = true;
        unlockedSessionGen = NexaApp.getSessionGeneration();
        pinHandler.removeCallbacks(cursorBlinkRunnable);
        pinHandler.removeCallbacks(maskDigitRunnable);
        pinHandler.removeCallbacks(lockoutTickRunnable);
        hideNativeKeyboard();
        applyVaultTheme();
        tvVaultTitle.setVisibility(View.VISIBLE);
        btnVaultInfo.setVisibility(View.VISIBLE);
        if (btnVaultSearch != null) btnVaultSearch.setVisibility(View.VISIBLE);
        vaultHeaderDivider.setVisibility(View.VISIBLE);
        pinArea.setVisibility(View.GONE);
        vaultContentArea.setVisibility(View.VISIBLE);
        renderVaultView();
        if (!vault.hasRecoverySecret() && !setupRecoveryPromptShown) {
            setupRecoveryPromptShown = true;
            UiHelper.showDialog(UiHelper.dialogBuilder(this)
                    .setTitle("Add Recovery Password")
                    .setMessage("Protect access to your Vault in case you forget your 4-digit PIN.")
                    .setPositiveButton("Set Now", (d, w) -> showRecoverySetupDialog(false, null))
                    .setNegativeButton("Later", null));
        }
    }

    private void updateMoveToVaultFooterButton() {
        int count = pickedPaths.size();
        boolean show = inPickerFolders && openPickerFolder != null && count > 0;
        btnConfirmEncrypt.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            btnConfirmEncrypt.setText("Move to Vault (" + count + ")");
        }
        int bottomPad = show ? UiHelper.dp(this, 88) : (inPickerFolders ? UiHelper.dp(this, 16) : UiHelper.dp(this, 96));
        recycler.setPadding(recycler.getPaddingLeft(), recycler.getPaddingTop(), recycler.getPaddingRight(), bottomPad);
    }

    private boolean isAllPickerVideosSelected() {
        if (pickerFolderVideos.isEmpty()) return false;
        for (VideoItem vi : pickerFolderVideos) {
            if (vi != null && vi.path != null && !pickedPaths.contains(vi.path)) {
                return false;
            }
        }
        return true;
    }

    private boolean isAllVaultVideosSelected() {
        if (visibleVaultVideos.isEmpty()) return false;
        for (VideoItem vi : visibleVaultVideos) {
            String key = VideoAdapter.selectionKey(vi);
            if (!key.isEmpty() && !selectedVaultKeys.contains(key)) {
                return false;
            }
        }
        return true;
    }

    private void updateVaultSelectAllUi() {
        if (btnVaultSelectAll == null) return;
        boolean show = unlocked && inPickerFolders && openPickerFolder != null && !pickerFolderVideos.isEmpty();
        btnVaultSelectAll.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            boolean dark = prefs.isDarkMode();
            boolean allSel = isAllPickerVideosSelected();
            int tint = allSel ? prefs.getAccentColor() : NexaTheme.inkPrimary(dark);
            btnVaultSelectAll.setImageTintList(ColorStateList.valueOf(tint));
        }
    }

    private void updateVaultSelectionUi() {
        if (!unlocked) return;
        if (inPickerFolders) {
            if (vaultSelectionActionBar != null) vaultSelectionActionBar.setVisibility(View.GONE);
            btnVaultBack.setImageResource(R.drawable.ic_back);
            btnVaultBack.setContentDescription(getString(R.string.cd_back));
            updateVaultSelectAllUi();
            return;
        }

        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        boolean selActive = !selectedVaultKeys.isEmpty();

        btnVaultBack.setImageResource(selActive ? R.drawable.ic_close_x : R.drawable.ic_back);
        btnVaultBack.setContentDescription(selActive ? "Clear selection" : getString(R.string.cd_back));
        tvVaultTitle.setText(selActive ? (selectedVaultKeys.size() + " selected") : "Private Vault");
        if (btnVaultSearch != null) btnVaultSearch.setVisibility(selActive ? View.GONE : View.VISIBLE);
        if (btnVaultInfo != null) btnVaultInfo.setVisibility(selActive ? View.GONE : View.VISIBLE);
        fabAdd.setVisibility(selActive ? View.GONE : View.VISIBLE);
        if (vaultSelectionActionBar != null) {
            vaultSelectionActionBar.setVisibility(selActive ? View.VISIBLE : View.GONE);
        }

        boolean allSel = isAllVaultVideosSelected();
        if (ivVaultBarSelectAll != null) {
            ivVaultBarSelectAll.setImageTintList(ColorStateList.valueOf(allSel ? accent : inkPrimary));
        }
        if (tvVaultBarSelectAll != null) {
            tvVaultBarSelectAll.setTextColor(allSel ? accent : inkSecondary);
        }

        int bottomPad = selActive ? UiHelper.dp(this, 84) : UiHelper.dp(this, 96);
        recycler.setPadding(recycler.getPaddingLeft(), recycler.getPaddingTop(), recycler.getPaddingRight(), bottomPad);
        updateVaultSelectAllUi();
    }

    private void clearVaultSelection() {
        if (selectedVaultKeys.isEmpty()) return;
        selectedVaultKeys.clear();
        updateVaultSelectionUi();
        if (recycler.getAdapter() instanceof VideoAdapter) {
            ((VideoAdapter) recycler.getAdapter()).submitList(visibleVaultVideos);
        }
    }

    private void toggleSelectAllVaultVideos() {
        if (inPickerFolders || visibleVaultVideos.isEmpty()) return;
        if (isAllVaultVideosSelected()) {
            selectedVaultKeys.clear();
        } else {
            for (VideoItem vi : visibleVaultVideos) {
                String key = VideoAdapter.selectionKey(vi);
                if (!key.isEmpty()) selectedVaultKeys.add(key);
            }
        }
        updateVaultSelectionUi();
        if (recycler.getAdapter() instanceof VideoAdapter) {
            ((VideoAdapter) recycler.getAdapter()).submitList(visibleVaultVideos);
        }
    }

    private ArrayList<VideoItem> getSelectedVaultVideos() {
        ArrayList<VideoItem> out = new ArrayList<>();
        for (VideoItem vi : allVaultVideos) {
            String key = VideoAdapter.selectionKey(vi);
            if (!key.isEmpty() && selectedVaultKeys.contains(key)) {
                out.add(vi);
            }
        }
        return out;
    }

    private void restoreSelectedVaultVideos() {
        ArrayList<VideoItem> targets = getSelectedVaultVideos();
        if (targets.isEmpty()) return;
        AlertDialog waitDlg = showWaitDialog("Unlocking",
                "Restoring " + targets.size() + (targets.size() == 1 ? " video to " : " videos to ") + VaultManager.RESTORE_FOLDER_NAME + "...");
        vaultBgExec.execute(() -> {
            int okCount = 0;
            for (VideoItem item : targets) {
                if (vault.restoreFromVaultDetailed(item).success) okCount++;
            }
            final int restored = okCount;
            final int total = targets.size();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                dismissActiveWaitDialog();
                selectedVaultKeys.clear();
                MainActivity.markLibraryDirty();
                if (restored == total) {
                    Toast.makeText(VaultActivity.this,
                            restored + (restored == 1 ? " file" : " files") + " restored to " + VaultManager.RESTORE_FOLDER_NAME,
                            Toast.LENGTH_SHORT).show();
                } else if (restored > 0) {
                    Toast.makeText(VaultActivity.this,
                            restored + " of " + total + " restored to " + VaultManager.RESTORE_FOLDER_NAME,
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(VaultActivity.this, "Unable to restore selected files", Toast.LENGTH_SHORT).show();
                }
                renderVaultView();
            });
        });
    }

    private void confirmDeleteSelectedVaultVideos() {
        ArrayList<VideoItem> targets = getSelectedVaultVideos();
        if (targets.isEmpty()) return;
        String msg = targets.size() == 1
                ? "1 file will be permanently deleted from Private Vault."
                : targets.size() + " files will be permanently deleted from Private Vault.";
        UiHelper.showConfirmPillDialog(
                this, prefs,
                "Delete",
                msg,
                "Delete", true, () -> {
                    AlertDialog waitDlg = showWaitDialog("Deleting", "Removing selected private videos...");
                    vaultBgExec.execute(() -> {
                        ArrayList<String> fileNames = new ArrayList<>();
                        for (VideoItem vi : targets) {
                            if (vi.vaultFileName != null && !vi.vaultFileName.isEmpty()) {
                                fileNames.add(vi.vaultFileName);
                            }
                        }
                        vault.deleteVaultByFileNames(fileNames);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            dismissActiveWaitDialog();
                            selectedVaultKeys.clear();
                            Toast.makeText(VaultActivity.this, "Deleted " + targets.size() + (targets.size() == 1 ? " file" : " files"), Toast.LENGTH_SHORT).show();
                            renderVaultView();
                        });
                    });
                });
    }

    private void toggleSelectAllPickerVideos() {
        if (!inPickerFolders || openPickerFolder == null || pickerFolderVideos.isEmpty()) return;
        if (isAllPickerVideosSelected()) {
            pickedPaths.clear();
        } else {
            for (VideoItem vi : pickerFolderVideos) {
                if (vi != null && vi.path != null) pickedPaths.add(vi.path);
            }
        }
        updateMoveToVaultFooterButton();
        updateVaultSelectAllUi();
        if (recycler.getAdapter() instanceof VideoAdapter) {
            ((VideoAdapter) recycler.getAdapter()).submitList(pickerFolderVideos);
        }
    }

    private void attachPickerFolderAdapter(ArrayList<FolderItem> folders) {
        RecyclerView.Adapter<?> cur = recycler.getAdapter();
        if (activeRecyclerMode == 1 && cur instanceof FolderAdapter) {
            ((FolderAdapter) cur).submitList(folders);
            return;
        }
        activeRecyclerMode = 1;
        recycler.setAdapter(new FolderAdapter(folders, prefs, false, false, new FolderAdapter.OnFolderClick() {
            @Override public void onClick(FolderItem f) {
                openPickerFolder = f;
                pickedPaths.clear();
                renderVaultView();
            }
            @Override public void onMore(FolderItem f, View anchor) {}
        }));
    }

    private void renderVaultView() {
        if (inPickerFolders) {
            fabAdd.setVisibility(View.GONE);
            if (btnVaultSearch != null) btnVaultSearch.setVisibility(View.GONE);
            if (vaultSubBarBlock != null) vaultSubBarBlock.setVisibility(View.GONE);
            if (openPickerFolder == null) {
                tvVaultTitle.setText("Select Folder");
                updateMoveToVaultFooterButton();
                updateVaultSelectionUi();
                ArrayList<FolderItem> rawFolders = MainActivity.getCachedFolders(this);
                ArrayList<FolderItem> folders = new ArrayList<>();
                for (FolderItem f : rawFolders) {
                    if (f != null && f.videos != null && !f.videos.isEmpty()) folders.add(f);
                }
                if (folders.isEmpty() && !pickerFallbackScanTriggered) {
                    pickerFallbackScanTriggered = true;
                    tvVaultEmpty.setText("Scanning folders...");
                    tvVaultEmpty.setVisibility(View.VISIBLE);
                    vaultBgExec.execute(() -> {
                        MediaLibraryScanner.ScanResult sr = MediaLibraryScanner.scanDevice(VaultActivity.this, prefs);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (sr != null && sr.folders != null) {
                                ArrayList<FolderItem> scanned = new ArrayList<>();
                                for (FolderItem f : sr.folders) {
                                    if (f != null && f.videos != null && !f.videos.isEmpty()) scanned.add(f);
                                }
                                tvVaultEmpty.setText("No folders found");
                                tvVaultEmpty.setVisibility(scanned.isEmpty() ? View.VISIBLE : View.GONE);
                                if (inPickerFolders && openPickerFolder == null) {
                                    attachPickerFolderAdapter(scanned);
                                }
                            } else {
                                tvVaultEmpty.setText("No folders found");
                            }
                        });
                    });
                } else {
                    tvVaultEmpty.setText("No folders found");
                    tvVaultEmpty.setVisibility(folders.isEmpty() ? View.VISIBLE : View.GONE);
                }
                attachPickerFolderAdapter(folders);
            } else {
                tvVaultTitle.setText(openPickerFolder.name);
                pickerFolderVideos.clear();
                if (openPickerFolder.videos != null) {
                    pickerFolderVideos.addAll(openPickerFolder.videos);
                    String folderKey = PrefsManager.sortScopeKey(openPickerFolder, 0);
                    MediaLibraryScanner.sortVideos(
                            pickerFolderVideos,
                            prefs.getSortMode(folderKey),
                            prefs.isSortAsc(folderKey),
                            prefs);
                }
                tvVaultEmpty.setText("No videos in this folder");
                tvVaultEmpty.setVisibility(pickerFolderVideos.isEmpty() ? View.VISIBLE : View.GONE);
                updateMoveToVaultFooterButton();
                updateVaultSelectionUi();
                RecyclerView.Adapter<?> cur = recycler.getAdapter();
                if (activeRecyclerMode == 2 && cur instanceof VideoAdapter && ((VideoAdapter) cur).isPickerMode()) {
                    ((VideoAdapter) cur).submitList(pickerFolderVideos);
                } else {
                    activeRecyclerMode = 2;
                    recycler.setAdapter(new VideoAdapter(pickerFolderVideos, pickedPaths, prefs, true, false, new VideoAdapter.OnVideoAction() {
                        @Override public void onPlay(int pos) {}
                        @Override public void onMore(VideoItem item, View anchor) {}
                        @Override public void onToggleSelect(VideoItem item) {
                            if (item == null || item.path == null) return;
                            if (pickedPaths.contains(item.path)) pickedPaths.remove(item.path);
                            else pickedPaths.add(item.path);
                            updateMoveToVaultFooterButton();
                            updateVaultSelectAllUi();
                            if (recycler.getAdapter() instanceof VideoAdapter) {
                                ((VideoAdapter) recycler.getAdapter()).submitList(pickerFolderVideos);
                            }
                        }
                    }));
                }
            }
            return;
        }

        if (vaultSubBarBlock != null) vaultSubBarBlock.setVisibility(View.VISIBLE);
        btnConfirmEncrypt.setVisibility(View.GONE);
        final long loadSeq = ++vaultListLoadSeq;
        vaultBgExec.execute(() -> {
            final ArrayList<VideoItem> loaded = vault.getVaultVideos();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !unlocked || inPickerFolders || loadSeq != vaultListLoadSeq) return;
                allVaultVideos.clear();
                allVaultVideos.addAll(loaded);
                renderVaultContentList();
            });
        });
    }

    private void renderVaultContentList() {
        if (btnVaultViewDropdown != null) btnVaultViewDropdown.setVisibility(View.GONE);
        if (tvVaultSortLabel != null) {
            tvVaultSortLabel.setText(SortSheetHelper.shortSortLabel(vaultSortMode));
        }

        boolean searching = vaultSearchQuery != null && !vaultSearchQuery.trim().isEmpty();
        ArrayList<VideoItem> src = new ArrayList<>(allVaultVideos);
        MediaLibraryScanner.sortVideos(src, vaultSortMode, vaultSortAsc, prefs);
        visibleVaultVideos.clear();
        visibleVaultVideos.addAll(MediaLibraryScanner.filterVideos(src, vaultSearchQuery, null));

        if (!selectedVaultKeys.isEmpty()) {
            HashSet<String> validKeys = new HashSet<>();
            for (VideoItem vi : visibleVaultVideos) {
                String k = VideoAdapter.selectionKey(vi);
                if (!k.isEmpty()) validKeys.add(k);
            }
            selectedVaultKeys.retainAll(validKeys);
        }

        if (tvVaultCountSummary != null) {
            tvVaultCountSummary.setVisibility(View.VISIBLE);
            tvVaultCountSummary.setText(visibleVaultVideos.size() + (visibleVaultVideos.size() == 1 ? " video" : " videos"));
        }
        tvVaultEmpty.setText(searching ? "No matching private videos" : "No private videos yet");
        tvVaultEmpty.setVisibility(visibleVaultVideos.isEmpty() ? View.VISIBLE : View.GONE);
        updateVaultSelectionUi();
        attachVaultVideoAdapter();
    }

    private void attachVaultVideoAdapter() {
        RecyclerView.Adapter<?> cur = recycler.getAdapter();
        if (activeRecyclerMode == 0 && cur instanceof VideoAdapter && !((VideoAdapter) cur).isPickerMode()) {
            ((VideoAdapter) cur).submitList(visibleVaultVideos);
            return;
        }
        activeRecyclerMode = 0;
        recycler.setAdapter(new VideoAdapter(visibleVaultVideos, selectedVaultKeys, prefs, false, false, new VideoAdapter.OnVideoAction() {
            @Override public void onPlay(int pos) {
                PlaylistHolder.currentList = new ArrayList<>(visibleVaultVideos);
                PlaylistHolder.currentIndex = pos;
                PlaylistHolder.startInBg = false;
                NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
                startActivity(new Intent(VaultActivity.this, PlayerActivity.class));
                overridePendingTransition(R.anim.player_fade_in, 0);
            }
            @Override public void onMore(VideoItem item, View anchor) {
                showVaultVideoSheet(item);
            }
            @Override public void onToggleSelect(VideoItem item) {
                String key = VideoAdapter.selectionKey(item);
                if (key.isEmpty()) return;
                if (selectedVaultKeys.contains(key)) selectedVaultKeys.remove(key);
                else selectedVaultKeys.add(key);
                updateVaultSelectionUi();
                if (recycler.getAdapter() instanceof VideoAdapter) {
                    ((VideoAdapter) recycler.getAdapter()).submitList(visibleVaultVideos);
                }
            }
        }));
    }

    private void showVaultVideoSheet(VideoItem item) {
        if (item == null) return;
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
        titleTv.setText(item.title != null ? item.title : "Private Video");
        titleTv.setTextColor(NexaTheme.inkPrimary(dark));
        titleTv.setTypeface(NexaTheme.inter(this, 700));

        LinearLayout c = v.findViewById(R.id.sheetContainer);
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_play, "Play", null, false, () -> {
            int pos = Math.max(0, visibleVaultVideos.indexOf(item));
            PlaylistHolder.currentList = new ArrayList<>(visibleVaultVideos);
            PlaylistHolder.currentIndex = pos;
            PlaylistHolder.startInBg = false;
            NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
            startActivity(new Intent(VaultActivity.this, PlayerActivity.class));
            overridePendingTransition(R.anim.player_fade_in, 0);
        });
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_headphone, "Play in background", null, false, () -> {
            int pos = Math.max(0, visibleVaultVideos.indexOf(item));
            PlaylistHolder.currentList = new ArrayList<>(visibleVaultVideos);
            PlaylistHolder.currentIndex = pos;
            PlaylistHolder.startInBg = true;
            NexaPlaybackEngineHolder.get().activeVaultSessionGen = NexaApp.getSessionGeneration();
            startActivity(new Intent(VaultActivity.this, PlayerActivity.class));
            overridePendingTransition(R.anim.player_fade_in, 0);
        });
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_vault, "Unlock & Restore", null, false, () -> {
            AlertDialog waitDlg = showWaitDialog("Unlocking", "Restoring to " + VaultManager.RESTORE_FOLDER_NAME + "...");
            vaultBgExec.execute(() -> {
                VaultManager.RestoreResult res = vault.restoreFromVaultDetailed(item);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    dismissActiveWaitDialog();
                    MainActivity.markLibraryDirty();
                    if (res.success) {
                        Toast.makeText(VaultActivity.this, "Restored to " + VaultManager.RESTORE_FOLDER_NAME, Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(VaultActivity.this, "Unable to restore file", Toast.LENGTH_SHORT).show();
                    }
                    renderVaultView();
                });
            });
        });
        UiHelper.addSheetRow(this, c, bs, R.drawable.ic_delete, "Delete Permanently", null, true, () -> {
            UiHelper.showConfirmPillDialog(
                    this, prefs,
                    "Delete",
                    "1 file will be permanently deleted from Private Vault.",
                    "Delete", true, () -> {
                        AlertDialog waitDlg = showWaitDialog("Deleting", "Removing private video...");
                        vaultBgExec.execute(() -> {
                            vault.deleteVaultItem(item);
                            runOnUiThread(() -> {
                                if (isFinishing() || isDestroyed()) return;
                                dismissActiveWaitDialog();
                                renderVaultView();
                            });
                        });
                    });
        });
        bs.show();
    }

    private void encryptSelected() {
        if (pickedPaths.isEmpty() || openPickerFolder == null) {
            Toast.makeText(this, "Select videos first", Toast.LENGTH_SHORT).show();
            return;
        }
        ArrayList<VideoItem> targets = new ArrayList<>();
        for (VideoItem v : pickerFolderVideos) {
            if (v != null && v.path != null && pickedPaths.contains(v.path)) targets.add(v);
        }
        if (targets.isEmpty()) return;

        AlertDialog waitDlg = showWaitDialog("Moving to Vault", "Encrypting " + targets.size() + (targets.size() == 1 ? " video..." : " videos..."));
        vaultBgExec.execute(() -> {
            ArrayList<String> removedPaths = new ArrayList<>();
            ArrayList<VaultManager.LockOutcome> pendingScoped = new ArrayList<>();
            int failed = 0;

            for (VideoItem item : targets) {
                VaultManager.LockOutcome out = vault.lockVideoIntoVault(item);
                if (out.status == VaultManager.LockOutcome.Status.LOCKED_AND_REMOVED) {
                    if (item.path != null) removedPaths.add(item.path);
                } else if (out.status == VaultManager.LockOutcome.Status.LOCKED_PENDING_DELETE) {
                    pendingScoped.add(out);
                } else {
                    failed++;
                }
            }

            final int failedCount = failed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                dismissActiveWaitDialog();

                if (!removedPaths.isEmpty()) {
                    MainActivity.removeVideosFromLibraryCache(VaultActivity.this, removedPaths);
                }

                pickedPaths.clear();
                inPickerFolders = false;
                openPickerFolder = null;

                if (!pendingScoped.isEmpty()) {
                    ArrayList<Uri> uris = new ArrayList<>();
                    for (VaultManager.LockOutcome o : pendingScoped) {
                        if (o.mediaStoreUri != null) uris.add(o.mediaStoreUri);
                    }
                    boolean launched = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !uris.isEmpty()) {
                        try {
                            pendingScopedRollback.clear();
                            pendingScopedRollback.addAll(pendingScoped);
                            pendingImmediateSuccessCount = removedPaths.size();
                            IntentSenderRequest req = new IntentSenderRequest.Builder(
                                    MediaStore.createDeleteRequest(getContentResolver(), uris).getIntentSender()
                            ).build();
                            NexaApp.suppressNextBackgroundLock();
                            vaultDeleteRequestLauncher.launch(req);
                            launched = true;
                        } catch (Exception ignored) {
                            NexaApp.clearBackgroundLockSuppression();
                            pendingScopedRollback.clear();
                            pendingImmediateSuccessCount = 0;
                        }
                    } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                        pendingQQueue.clear();
                        pendingQQueue.addAll(pendingScoped);
                        pendingQConfirmedCount = removedPaths.size();
                        pendingQOriginalCount = removedPaths.size() + pendingScoped.size();
                        launched = launchNextAndroid10Delete();
                    }
                    if (!launched) {
                        ArrayList<String> rollbackNames = new ArrayList<>();
                        for (VaultManager.LockOutcome o : pendingScoped) {
                            if (o.vaultFileName != null) rollbackNames.add(o.vaultFileName);
                        }
                        vaultBgExec.execute(() -> vault.deleteVaultByFileNames(rollbackNames));
                        Toast.makeText(this, "Unable to remove original file(s)", Toast.LENGTH_SHORT).show();
                    }
                } else {
                    if (!removedPaths.isEmpty()) {
                        Toast.makeText(this, removedPaths.size() + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
                    } else if (failedCount > 0) {
                        Toast.makeText(this, "Unable to move selected file(s)", Toast.LENGTH_SHORT).show();
                    }
                }
                renderVaultView();
            });
        });
    }

    private boolean launchNextAndroid10Delete() {
        while (!pendingQQueue.isEmpty()) {
            VaultManager.LockOutcome next = pendingQQueue.peekFirst();
            if (next != null && next.pendingDeleteIntent != null) {
                try {
                    NexaApp.suppressNextBackgroundLock();
                    vaultDeleteRequestLauncher.launch(new IntentSenderRequest.Builder(
                            next.pendingDeleteIntent.getIntentSender()).build());
                    return true;
                } catch (Exception ignored) {
                    NexaApp.clearBackgroundLockSuppression();
                }
            }
            VaultManager.LockOutcome bad = pendingQQueue.pollFirst();
            if (bad != null && bad.vaultFileName != null) {
                vault.deleteVaultByFileName(bad.vaultFileName);
            }
        }
        if (pendingQConfirmedCount > 0) {
            Toast.makeText(this, pendingQConfirmedCount + " file(s) moved to Vault", Toast.LENGTH_SHORT).show();
        } else if (pendingQOriginalCount > 0) {
            Toast.makeText(this, "Cancelled — original files kept", Toast.LENGTH_SHORT).show();
        }
        pendingQConfirmedCount = 0;
        pendingQOriginalCount = 0;
        if (unlocked && !inPickerFolders) renderVaultView();
        return false;
    }

    private void dismissActiveWaitDialog() {
        if (activeWaitDialog != null) {
            try {
                if (activeWaitDialog.isShowing()) activeWaitDialog.dismiss();
            } catch (Exception ignored) {}
            activeWaitDialog = null;
        }
    }

    private AlertDialog showWaitDialog(String title, String message) {
        dismissActiveWaitDialog();
        activeWaitDialog = UiHelper.showProgressDialog(this, prefs, title, message);
        return activeWaitDialog;
    }

    private boolean handleVaultBack() {
        if (unlocked && inPickerFolders) {
            if (openPickerFolder != null) { openPickerFolder = null; pickedPaths.clear(); renderVaultView(); }
            else { inPickerFolders = false; renderVaultView(); }
            return true;
        } else if (unlocked && !selectedVaultKeys.isEmpty()) {
            clearVaultSelection();
            return true;
        } else if (unlocked && vaultSearchDrawerContainer != null && vaultSearchDrawerContainer.getVisibility() == View.VISIBLE) {
            closeVaultSearch();
            return true;
        }
        return false;
    }
}
