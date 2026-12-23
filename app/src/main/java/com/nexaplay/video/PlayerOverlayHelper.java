package com.nexaplay.video;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class PlayerOverlayHelper {

    private static WeakReference<BottomSheetDialog> activeSheetRef = new WeakReference<>(null);

    private static int accent(Host host) {
        return (host != null && host.getPrefs() != null)
                ? host.getPrefs().getAccentColor()
                : NexaTheme.accent(PrefsManager.ACCENT_ORANGE);
    }

    private static int accentSoft(Host host) {
        return (host != null && host.getPrefs() != null)
                ? host.getPrefs().getAccentSoftColor()
                : NexaTheme.accentSoft(PrefsManager.ACCENT_ORANGE);
    }

    interface Host extends PlayerDialogsHelper.Host {
        void onOverlayDrawerOpened();
        void onOverlayDrawerClosed();
        void onSpeedClicked();
        void onBgPlayClicked();
        void onMuteClicked();
        void onRotateClicked();
        void onScreenshotClicked();
        void onNightModeClicked();
        void onMirrorClicked();
        void onQueueClicked();
        void onShareClicked();
        void onAddToPlaylistClicked();
        void onToggleFavouriteClicked();
        void onRefreshQuickTools();

        void onPlaybackSpeedSelected(float speed);
        int getRepeatMode();
        void onToggleRepeatMode();
        void onShuffleQueueClicked();
        void onQueueItemSelected(int index);
        void onQueueMoved(int from, int to);
        void onQueueItemRemoved(int index, boolean wasActive);
        void onClearQueueClicked();
        void onSaveQueueAsPlaylistClicked();
        void onOpenAbRepeat();
        void onOpenBookmarks();
        void onOpenSubtitleAppearance();

        boolean isBgPlayActive();
        boolean isMutedActive();
        boolean isNightModeActive();
        boolean isMirroredActive();
        boolean isVideoDisplayEnabled();
        void setVideoDisplayEnabled(boolean enabled);
        boolean areShortcutsEnabled();
        void setShortcutsEnabled(boolean enabled);

        float getCurrentSpeed();
        int getVolumeBoost();
        void setVolumeBoost(int boost);
        void onToggleSwAudioDecoder(boolean enabled);
        void onToggleStereoMono();
        void openExternalAudioPicker();

        int getActiveDecoderMode();
        void onDecoderSelected(int mode, boolean fileOnly);

        @Nullable String getExternalSubtitleName();
        boolean isUsingExternalSubtitle();
        void selectExternalSubtitle();
        int getSubSpeedPercent();
        void setSubSpeedPercent(int pct);
        void resetSubtitlePosition();
    }

    private PlayerOverlayHelper() {}

    static boolean isAnyOverlayOpen(PlayerActivity act) {
        BottomSheetDialog bs = activeSheetRef.get();
        return bs != null && bs.isShowing();
    }

    static void dismissAllOverlays(PlayerActivity act, Host host) {
        BottomSheetDialog bs = activeSheetRef.get();
        if (bs != null && bs.isShowing()) {
            try {
                bs.dismiss();
            } catch (Exception ignored) {}
        }
        activeSheetRef = new WeakReference<>(null);
    }

    private static BottomSheetDialog createDarkSheet(PlayerActivity act, Host host) {
        dismissAllOverlays(act, host);
        final int token = host.beginModal();
        host.onOverlayDrawerOpened();

        BottomSheetDialog bs = new BottomSheetDialog(act);
        activeSheetRef = new WeakReference<>(bs);
        host.registerActiveDialog(bs);
        bs.setOnDismissListener(d -> {
            if (activeSheetRef.get() == bs) activeSheetRef = new WeakReference<>(null);
            host.onOverlayDrawerClosed();
            host.endModal(token);
        });
        return bs;
    }

    private static LinearLayout createSheetCardRoot(PlayerActivity act) {
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet_dark);
        root.setPadding(UiHelper.dp(act, 24), UiHelper.dp(act, 14), UiHelper.dp(act, 24), UiHelper.dp(act, 22));

        View handle = new View(act);
        GradientDrawable handleBg = new GradientDrawable();
        handleBg.setColor(NexaTheme.borderPopover(true));
        handleBg.setCornerRadius(UiHelper.dp(act, 4));
        handle.setBackground(handleBg);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(UiHelper.dp(act, 36), UiHelper.dp(act, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(handle, hlp);
        return root;
    }

    private static TextView createSheetTitle(PlayerActivity act, String title) {
        TextView tv = new TextView(act);
        tv.setText(title);
        tv.setTextColor(NexaTheme.textSecondary(true));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tv.setTypeface(NexaTheme.inter(act, 600));
        return tv;
    }

    // --- 1. AUDIO SHEET ---

    static void showAudioSheet(PlayerActivity act, Host host) {
        if (!host.hasActivePlayer()) return;
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);

        TextView tvTitle = createSheetTitle(act, "Audio");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(tvTitle, tlp);

        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        scroll.setMaxHeightFraction(0.38f);
        LinearLayout listCol = new LinearLayout(act);
        listCol.setOrientation(LinearLayout.VERTICAL);

        final int accent = accent(host);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            listCol.removeAllViews();
            List<PlayerDialogsHelper.TrackEntry> current = host.getTrackEntries(true);
            boolean selFound = false;
            if (current != null) {
                for (PlayerDialogsHelper.TrackEntry td : current) {
                    if (td.selected) selFound = true;
                }
            }
            listCol.addView(makeRadioRow(act, "Disable", !selFound, accent, v -> {
                host.selectTrackEntry(true, null);
                bs.dismiss();
                host.showHud("Audio Disabled");
            }));
            if (current != null) {
                for (PlayerDialogsHelper.TrackEntry td : current) {
                    String nm = (td.label == null || td.label.trim().isEmpty())
                            ? ("Audio Track " + td.id) : td.label.trim();
                    listCol.addView(makeRadioRow(act, nm, td.selected, accent, v -> {
                        host.selectTrackEntry(true, td);
                        bs.dismiss();
                        host.showHud("Audio: " + nm);
                    }));
                }
            }
        };
        rebuild[0].run();

        scroll.addView(listCol);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = UiHelper.dp(act, 16);
        root.addView(scroll, slp);

        TextView syncVal = makeStepperValueView(act, formatDelaySec(host.getAudioDelayMs()));
        root.addView(makeWhiteCircleStepperRow(
                act,
                "Synchronization",
                syncVal,
                v -> {
                    host.setAudioDelayMs(host.getAudioDelayMs() - 100L);
                    syncVal.setText(formatDelaySec(host.getAudioDelayMs()));
                },
                v -> {
                    host.setAudioDelayMs(host.getAudioDelayMs() + 100L);
                    syncVal.setText(formatDelaySec(host.getAudioDelayMs()));
                },
                v -> {
                    host.setAudioDelayMs(0L);
                    syncVal.setText("0.00s");
                    host.showHud("Audio Sync Reset");
                }
        ));

        View divider = makeSubtleDivider(act);
        root.addView(divider);

        LinearLayout linksRow = new LinearLayout(act);
        linksRow.setOrientation(LinearLayout.HORIZONTAL);
        linksRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView btnOpen = makeFooterActionLink(act, "Open audio file", accent, v -> {
            bs.dismiss();
            host.openExternalAudioPicker();
        });
        linksRow.addView(btnOpen, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView btnEq = makeFooterActionLink(act, "Equalizer & Boost", accent, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showEqualizerSheet(act, host);
        });
        btnEq.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        linksRow.addView(btnEq, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(linksRow);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    // --- 2. SUBTITLE SHEET ---

    static void showSubtitleSheet(PlayerActivity act, Host host) {
        if (!host.hasActivePlayer()) return;
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);

        TextView tvTitle = createSheetTitle(act, "Subtitle");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(tvTitle, tlp);

        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        scroll.setMaxHeightFraction(0.38f);
        LinearLayout listCol = new LinearLayout(act);
        listCol.setOrientation(LinearLayout.VERTICAL);

        String extName = host.getExternalSubtitleName();
        boolean usingExt = host.isUsingExternalSubtitle();
        List<PlayerDialogsHelper.TrackEntry> tracks = host.getTrackEntries(false);
        boolean extAlreadyInTracks = false;
        if (extName != null && !extName.isEmpty() && tracks != null) {
            for (PlayerDialogsHelper.TrackEntry td : tracks) {
                if (td.label != null && extName.equals(td.label.trim())) {
                    extAlreadyInTracks = true;
                    break;
                }
            }
        }
        boolean anyEmbedded = false;
        if (tracks != null) {
            for (PlayerDialogsHelper.TrackEntry td : tracks) {
                if ((!usingExt || extAlreadyInTracks) && td.selected) anyEmbedded = true;
            }
        }
        boolean disabled = !usingExt && !anyEmbedded;

        final int accent = accent(host);
        listCol.addView(makeRadioRow(act, "Disable", disabled, accent, v -> {
            host.selectTrackEntry(false, null);
            bs.dismiss();
            host.showHud("Subtitles Disabled");
        }));

        if (extName != null && !extName.isEmpty() && !extAlreadyInTracks) {
            listCol.addView(makeRadioRow(act, extName, usingExt, accent, v -> {
                host.selectExternalSubtitle();
                bs.dismiss();
                host.showHud("Subtitle: " + extName);
            }));
        }

        if (tracks != null) {
            for (PlayerDialogsHelper.TrackEntry td : tracks) {
                String nm = (td.label == null || td.label.trim().isEmpty())
                        ? ("Subtitle Track " + td.id) : td.label.trim();
                boolean selected = !usingExt && td.selected;
                listCol.addView(makeRadioRow(act, nm, selected, accent, v -> {
                    host.selectTrackEntry(false, td);
                    bs.dismiss();
                    host.showHud("Subtitle: " + nm);
                }));
            }
        }

        scroll.addView(listCol);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
        slp.bottomMargin = UiHelper.dp(act, 16);
        root.addView(scroll, slp);

        TextView syncVal = makeStepperValueView(act, formatDelaySec(host.getSubDelayMs()));
        root.addView(makeWhiteCircleStepperRow(
                act,
                "Synchronization",
                syncVal,
                v -> {
                    host.setSubDelayMs(host.getSubDelayMs() - 100L);
                    syncVal.setText(formatDelaySec(host.getSubDelayMs()));
                },
                v -> {
                    host.setSubDelayMs(host.getSubDelayMs() + 100L);
                    syncVal.setText(formatDelaySec(host.getSubDelayMs()));
                },
                v -> {
                    host.setSubDelayMs(0L);
                    syncVal.setText("0.00s");
                    host.showHud("Subtitle Sync Reset");
                }
        ));

        TextView speedVal = makeStepperValueView(act, host.getSubSpeedPercent() + "%");
        View speedRow = makeWhiteCircleStepperRow(
                act,
                "Subtitle Speed",
                speedVal,
                v -> {
                    int next = Math.max(50, host.getSubSpeedPercent() - 1);
                    host.setSubSpeedPercent(next);
                    speedVal.setText(host.getSubSpeedPercent() + "%");
                },
                v -> {
                    int next = Math.min(200, host.getSubSpeedPercent() + 1);
                    host.setSubSpeedPercent(next);
                    speedVal.setText(host.getSubSpeedPercent() + "%");
                },
                v -> {
                    host.setSubSpeedPercent(100);
                    speedVal.setText("100%");
                    host.showHud("Subtitle Speed Reset");
                }
        );
        speedRow.setPadding(0, UiHelper.dp(act, 6), 0, 0);
        root.addView(speedRow);

        root.addView(makeSubtleDivider(act));

        LinearLayout linksRow = new LinearLayout(act);
        linksRow.setOrientation(LinearLayout.HORIZONTAL);
        linksRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView btnOpen = makeFooterActionLink(act, "Open subtitle", accent, v -> {
            bs.dismiss();
            host.openExternalSubtitlePicker();
        });
        linksRow.addView(btnOpen, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView btnStyle = makeFooterActionLink(act, "Style & Reset", accent, v -> {
            bs.dismiss();
            host.onOpenSubtitleAppearance();
        });
        btnStyle.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        linksRow.addView(btnStyle, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(linksRow);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    // --- 3. PLAYBACK SPEED SHEET ---

    static void showSpeedSheet(PlayerActivity act, Host host) {
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);

        TextView tvTitle = createSheetTitle(act, "Playback Speed");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(tvTitle, tlp);

        GridLayout grid = new GridLayout(act);
        grid.setColumnCount(2);
        LinearLayout.LayoutParams glpWrap = new LinearLayout.LayoutParams(-1, -2);
        glpWrap.bottomMargin = UiHelper.dp(act, 18);

        final int accent = accent(host);
        final float[] presets = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f};
        final TextView customVal = makeStepperValueView(act, formatSpeedValue(host.getCurrentSpeed()));

        final Runnable[] rebuildGrid = new Runnable[1];
        rebuildGrid[0] = () -> {
            grid.removeAllViews();
            float cur = host.getCurrentSpeed();
            customVal.setText(formatSpeedValue(cur));
            for (float pv : presets) {
                boolean selected = Math.abs(cur - pv) < 0.01f;
                String lbl = Math.abs(pv - 1.0f) < 0.01f
                        ? "1.0x (Normal)"
                        : (String.format(Locale.US, "%.2gx", pv));
                View row = makeRadioRow(act, lbl, selected, accent, v -> {
                    host.onPlaybackSpeedSelected(pv);
                    rebuildGrid[0].run();
                });
                GridLayout.LayoutParams cellLp = new GridLayout.LayoutParams();
                cellLp.width = 0;
                cellLp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
                row.setLayoutParams(cellLp);
                grid.addView(row);
            }
        };
        rebuildGrid[0].run();
        root.addView(grid, glpWrap);

        root.addView(makeWhiteCircleStepperRow(
                act,
                "Custom Speed",
                customVal,
                v -> {
                    float next = Math.max(0.25f, Math.round((host.getCurrentSpeed() - 0.05f) * 20f) / 20f);
                    host.onPlaybackSpeedSelected(next);
                    rebuildGrid[0].run();
                },
                v -> {
                    float next = Math.min(4.0f, Math.round((host.getCurrentSpeed() + 0.05f) * 20f) / 20f);
                    host.onPlaybackSpeedSelected(next);
                    rebuildGrid[0].run();
                },
                v -> {
                    host.onPlaybackSpeedSelected(1.0f);
                    rebuildGrid[0].run();
                }
        ));

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    // --- 4. PLAYING QUEUE SHEET ---

    private static final class QueueEntry {
        final int playlistIndex;
        final VideoItem item;
        QueueEntry(int playlistIndex, VideoItem item) {
            this.playlistIndex = playlistIndex;
            this.item = item;
        }
    }

    static void showPlayingQueueSheet(PlayerActivity act, Host host) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;
        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) {
            host.showHud("Queue is empty");
            return;
        }
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);

        LinearLayout headerRow = new LinearLayout(act);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.bottomMargin = UiHelper.dp(act, 14);

        TextView tvTitle = createSheetTitle(act, "Playing queue");
        headerRow.addView(tvTitle, new LinearLayout.LayoutParams(0, -2, 1f));

        ImageView btnRepeat = new ImageView(act);
        btnRepeat.setImageResource(R.drawable.ic_repeat);
        btnRepeat.setContentDescription("Repeat");
        int btnSz = UiHelper.dp(act, 48);
        int btnPad = UiHelper.dp(act, 13);
        btnRepeat.setPadding(btnPad, btnPad, btnPad, btnPad);
        btnRepeat.setBackgroundResource(R.drawable.bg_player_btn_press);
        headerRow.addView(btnRepeat, new LinearLayout.LayoutParams(btnSz, btnSz));

        ImageView btnShuffle = new ImageView(act);
        btnShuffle.setImageResource(R.drawable.ic_shuffle);
        btnShuffle.setContentDescription("Shuffle");
        btnShuffle.setPadding(btnPad, btnPad, btnPad, btnPad);
        btnShuffle.setBackgroundResource(R.drawable.bg_player_btn_press);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(btnSz, btnSz);
        shLp.setMarginStart(UiHelper.dp(act, 2));
        headerRow.addView(btnShuffle, shLp);

        boolean hasSaveable = false;
        if (PlaylistHolder.currentList != null) {
            for (VideoItem it : PlaylistHolder.currentList) {
                if (it != null && !it.isVaultItem && it.path != null) {
                    hasSaveable = true;
                    break;
                }
            }
        }
        ImageView btnSaveQueue = new ImageView(act);
        btnSaveQueue.setImageResource(R.drawable.ic_playlist);
        btnSaveQueue.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        btnSaveQueue.setContentDescription("Save queue as playlist");
        btnSaveQueue.setPadding(btnPad, btnPad, btnPad, btnPad);
        btnSaveQueue.setBackgroundResource(R.drawable.bg_player_btn_press);
        btnSaveQueue.setVisibility(hasSaveable ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(btnSz, btnSz);
        svLp.setMarginStart(UiHelper.dp(act, 2));
        headerRow.addView(btnSaveQueue, svLp);

        ImageView btnClearQueue = new ImageView(act);
        btnClearQueue.setImageResource(R.drawable.ic_delete);
        btnClearQueue.setImageTintList(ColorStateList.valueOf(0xFFF04444));
        btnClearQueue.setContentDescription("Clear queue");
        btnClearQueue.setPadding(btnPad, btnPad, btnPad, btnPad);
        btnClearQueue.setBackgroundResource(R.drawable.bg_player_btn_press);
        LinearLayout.LayoutParams clLp = new LinearLayout.LayoutParams(btnSz, btnSz);
        clLp.setMarginStart(UiHelper.dp(act, 2));
        headerRow.addView(btnClearQueue, clLp);

        root.addView(headerRow, hlp);

        final int maxQueueHeightPx = Math.max(1, Math.round(act.getResources().getDisplayMetrics().heightPixels * 0.42f));
        final int minRowHeightPx = UiHelper.dp(act, 68);
        final int[] entryCountRef = new int[]{0};
        final boolean[] heightLockedRef = new boolean[]{false};
        RecyclerView rv = new RecyclerView(act) {
            @Override
            protected void onMeasure(int widthSpec, int heightSpec) {
                int mode = MeasureSpec.getMode(heightSpec);
                int size = MeasureSpec.getSize(heightSpec);
                int capped = (mode == MeasureSpec.UNSPECIFIED) ? maxQueueHeightPx : Math.min(size, maxQueueHeightPx);
                boolean overflowByCount = entryCountRef[0] > 0 && (long) entryCountRef[0] * minRowHeightPx >= capped;
                if (overflowByCount || heightLockedRef[0]) {
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.EXACTLY));
                } else {
                    super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
                    if (getMeasuredHeight() >= capped) {
                        heightLockedRef[0] = true;
                        super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.EXACTLY));
                    }
                }
            }

            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                int action = ev.getActionMasked();
                ViewParent p = getParent();
                if (p != null) {
                    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                        boolean scrollable = heightLockedRef[0] || canScrollVertically(1) || canScrollVertically(-1);
                        if (scrollable) {
                            p.requestDisallowInterceptTouchEvent(true);
                        }
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        p.requestDisallowInterceptTouchEvent(false);
                    }
                }
                return super.dispatchTouchEvent(ev);
            }
        };
        LinearLayoutManager lm = new LinearLayoutManager(act);
        rv.setLayoutManager(lm);
        rv.setNestedScrollingEnabled(false);
        rv.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        rv.setItemAnimator(null);

        final float thumbRadius = UiHelper.dp(act, 10);
        final int thumbW = UiHelper.dp(act, 84);
        final int thumbH = UiHelper.dp(act, 48);
        final int accent = accent(host);

        final ArrayList<QueueEntry> entries = new ArrayList<>();
        Runnable populateEntries = () -> {
            entries.clear();
            List<VideoItem> curList = PlaylistHolder.currentList;
            if (curList != null) {
                for (int i = 0; i < curList.size(); i++) {
                    VideoItem it = curList.get(i);
                    if (it != null) entries.add(new QueueEntry(i, it));
                }
            }
            entryCountRef[0] = entries.size();
            heightLockedRef[0] = false;
        };
        populateEntries.run();
        if (entries.isEmpty()) {
            bs.dismiss();
            host.showHud("Queue is empty");
            return;
        }

        class QueueVH extends RecyclerView.ViewHolder {
            final FrameLayout thumbBox;
            final ImageView ivThumb;
            final TextView tvName;
            final TextView tvDur;
            final GradientDrawable border;
            final ImageView btnUp;
            final ImageView btnDown;
            final ImageView btnRemove;

            QueueVH(LinearLayout row, FrameLayout thumbBox, ImageView ivThumb,
                    TextView tvName, TextView tvDur, GradientDrawable border,
                    ImageView btnUp, ImageView btnDown, ImageView btnRemove) {
                super(row);
                this.thumbBox = thumbBox;
                this.ivThumb = ivThumb;
                this.tvName = tvName;
                this.tvDur = tvDur;
                this.border = border;
                this.btnUp = btnUp;
                this.btnDown = btnDown;
                this.btnRemove = btnRemove;
            }
        }

        final RecyclerView.Adapter<QueueVH> adapter = new RecyclerView.Adapter<QueueVH>() {
            @NonNull
            @Override
            public QueueVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, UiHelper.dp(act, 5), 0, UiHelper.dp(act, 5));
                row.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));

                FrameLayout thumbBox = new FrameLayout(act);
                GradientDrawable border = new GradientDrawable();
                border.setColor(NexaTheme.pillBg(true));
                border.setCornerRadius(thumbRadius);
                thumbBox.setBackground(border);
                thumbBox.setOutlineProvider(new ViewOutlineProvider() {
                    @Override public void getOutline(View view, Outline outline) {
                        outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), thumbRadius);
                    }
                });
                thumbBox.setClipToOutline(true);

                ImageView iv = new ImageView(act);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setContentDescription(null);
                thumbBox.addView(iv, new FrameLayout.LayoutParams(-1, -1));

                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(thumbW, thumbH);
                tlp.setMarginEnd(UiHelper.dp(act, 10));
                row.addView(thumbBox, tlp);

                LinearLayout textCol = new LinearLayout(act);
                textCol.setOrientation(LinearLayout.VERTICAL);

                TextView tvName = new TextView(act);
                tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tvName.setMaxLines(2);
                tvName.setEllipsize(TextUtils.TruncateAt.END);
                tvName.setLineSpacing(UiHelper.dp(act, 1.5f), 1.0f);
                textCol.addView(tvName);

                TextView tvDur = new TextView(act);
                tvDur.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                tvDur.setTypeface(NexaTheme.inter(act, 400));
                tvDur.setFontFeatureSettings("tnum");
                tvDur.setPadding(0, UiHelper.dp(act, 3), 0, 0);
                textCol.addView(tvDur);

                row.addView(textCol, new LinearLayout.LayoutParams(0, -2, 1f));

                int qBtnSz = UiHelper.dp(act, 48);
                int qBtnPad = UiHelper.dp(act, 15);

                ImageView btnUp = new ImageView(act);
                btnUp.setImageResource(R.drawable.ic_chevron_down_html);
                btnUp.setRotation(180f);
                btnUp.setImageTintList(ColorStateList.valueOf(0xCCFFFFFF));
                btnUp.setPadding(qBtnPad, qBtnPad, qBtnPad, qBtnPad);
                btnUp.setBackgroundResource(R.drawable.bg_player_btn_press);
                btnUp.setContentDescription("Move up");
                row.addView(btnUp, new LinearLayout.LayoutParams(qBtnSz, qBtnSz));

                ImageView btnDown = new ImageView(act);
                btnDown.setImageResource(R.drawable.ic_chevron_down_html);
                btnDown.setImageTintList(ColorStateList.valueOf(0xCCFFFFFF));
                btnDown.setPadding(qBtnPad, qBtnPad, qBtnPad, qBtnPad);
                btnDown.setBackgroundResource(R.drawable.bg_player_btn_press);
                btnDown.setContentDescription("Move down");
                row.addView(btnDown, new LinearLayout.LayoutParams(qBtnSz, qBtnSz));

                ImageView btnRemove = new ImageView(act);
                btnRemove.setImageResource(R.drawable.ic_close_x);
                btnRemove.setImageTintList(ColorStateList.valueOf(0xFFF04444));
                btnRemove.setPadding(qBtnPad, qBtnPad, qBtnPad, qBtnPad);
                btnRemove.setBackgroundResource(R.drawable.bg_player_btn_press);
                btnRemove.setContentDescription("Remove from queue");
                row.addView(btnRemove, new LinearLayout.LayoutParams(qBtnSz, qBtnSz));

                return new QueueVH(row, thumbBox, iv, tvName, tvDur, border, btnUp, btnDown, btnRemove);
            }

            @Override
            public void onBindViewHolder(@NonNull QueueVH h, int position) {
                if (position < 0 || position >= entries.size()) return;
                QueueEntry entry = entries.get(position);
                VideoItem item = entry.item;
                boolean isActive = entry.playlistIndex == PlaylistHolder.currentIndex;

                h.border.setStroke(UiHelper.dp(act, 1), isActive ? accent : NexaTheme.lineSubtle(true));
                h.tvName.setText(item.title != null ? item.title : "Video");
                h.tvName.setTextColor(isActive ? accent : NexaTheme.textPrimary(true));
                h.tvName.setTypeface(NexaTheme.inter(act, isActive ? 600 : 500));
                h.tvDur.setText(item.duration > 0 ? host.formatTime(item.duration) : "00:00");
                h.tvDur.setTextColor(isActive ? accent : NexaTheme.textSecondary(true));
                VideoAdapter.loadThumbnail(act, item, h.ivThumb);

                boolean canMoveUp = entry.playlistIndex > 0;
                boolean canMoveDown = PlaylistHolder.currentList != null && entry.playlistIndex + 1 < PlaylistHolder.currentList.size();
                h.btnUp.setAlpha(canMoveUp ? 0.9f : 0.25f);
                h.btnUp.setEnabled(canMoveUp);
                h.btnUp.setOnClickListener(v -> {
                    int from = entry.playlistIndex;
                    if (from > 0 && PlaylistHolder.moveItem(from, from - 1)) {
                        host.onQueueMoved(from, from - 1);
                        populateEntries.run();
                        notifyDataSetChanged();
                    }
                });

                h.btnDown.setAlpha(canMoveDown ? 0.9f : 0.25f);
                h.btnDown.setEnabled(canMoveDown);
                h.btnDown.setOnClickListener(v -> {
                    int from = entry.playlistIndex;
                    if (PlaylistHolder.currentList != null && from + 1 < PlaylistHolder.currentList.size()
                            && PlaylistHolder.moveItem(from, from + 1)) {
                        host.onQueueMoved(from, from + 1);
                        populateEntries.run();
                        notifyDataSetChanged();
                    }
                });

                h.btnRemove.setOnClickListener(v -> {
                    int removeIdx = entry.playlistIndex;
                    boolean wasActive = (removeIdx == PlaylistHolder.currentIndex);
                    if (PlaylistHolder.removeItem(removeIdx)) {
                        if (PlaylistHolder.currentList == null || PlaylistHolder.currentList.isEmpty()) {
                            bs.dismiss();
                        } else {
                            populateEntries.run();
                            notifyDataSetChanged();
                        }
                        host.onQueueItemRemoved(removeIdx, wasActive);
                    }
                });

                h.itemView.setOnClickListener(v -> {
                    bs.dismiss();
                    if (entry.playlistIndex != PlaylistHolder.currentIndex) {
                        host.onQueueItemSelected(entry.playlistIndex);
                    }
                });
            }

            @Override
            public int getItemCount() {
                return entries.size();
            }
        };
        rv.setAdapter(adapter);

        Runnable syncRepeatIcon = () -> {
            int rm = host.getRepeatMode();
            btnRepeat.setImageTintList(ColorStateList.valueOf(rm > 0 ? accent : Color.WHITE));
            btnRepeat.setAlpha(rm > 0 ? 1f : 0.85f);
        };
        syncRepeatIcon.run();
        btnShuffle.setImageTintList(ColorStateList.valueOf(Color.WHITE));

        Runnable scrollToActive = () -> {
            int activePos = -1;
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).playlistIndex == PlaylistHolder.currentIndex) {
                    activePos = i;
                    break;
                }
            }
            if (activePos >= 0) {
                lm.scrollToPositionWithOffset(activePos, UiHelper.dp(act, 40));
            }
        };

        btnRepeat.setOnClickListener(v -> {
            host.onToggleRepeatMode();
            syncRepeatIcon.run();
        });
        btnShuffle.setOnClickListener(v -> {
            host.onShuffleQueueClicked();
            btnShuffle.setImageTintList(ColorStateList.valueOf(accent));
            populateEntries.run();
            adapter.notifyDataSetChanged();
            scrollToActive.run();
        });
        btnSaveQueue.setOnClickListener(v -> {
            bs.dismiss();
            host.onSaveQueueAsPlaylistClicked();
        });
        btnClearQueue.setOnClickListener(v -> {
            bs.dismiss();
            host.onClearQueueClicked();
        });

        root.addView(rv, new LinearLayout.LayoutParams(-1, -2));
        bs.setContentView(root);
        UiHelper.setupNonDraggableSheet(bs, true, true);
        bs.show();
        rv.post(scrollToActive);
    }

    // --- 5. RESUME MODE SHEET ---

    static void showResumeModeSheet(PlayerActivity act, Host host) {
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);
        PrefsManager prefs = host.getPrefs();

        TextView tvTitle = createSheetTitle(act, "Resume");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(tvTitle, tlp);

        LinearLayout listCol = new LinearLayout(act);
        listCol.setOrientation(LinearLayout.VERTICAL);

        final int[] modes = {PrefsManager.RESUME_ASK, PrefsManager.RESUME_ALWAYS, PrefsManager.RESUME_START_OVER};
        final String[] labels = {"Ask every time", "Always resume playback", "Always start over"};

        final int accent = accent(host);
        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            listCol.removeAllViews();
            int cur = prefs.getResumeBehavior();
            for (int i = 0; i < modes.length; i++) {
                final int m = modes[i];
                final String lbl = labels[i];
                listCol.addView(makeRadioRow(act, lbl, cur == m, accent, v -> {
                    prefs.setResumeBehavior(m);
                    rebuild[0].run();
                    host.showHud("Resume: " + lbl);
                }));
            }
        };
        rebuild[0].run();
        root.addView(listCol);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    // --- 6. PLAYBACK TOOLS SHEET (ALL EXTRA TOOLS + CUSTOM ICONS) ---

    static void showPlaybackToolsSheet(PlayerActivity act, Host host) {
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);

        TextView tvTitle = createSheetTitle(act, "Playback tools");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 12);
        root.addView(tvTitle, tlp);

        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        scroll.setMaxHeightFraction(0.56f);

        GridLayout grid = new GridLayout(act);
        grid.setColumnCount(4);
        grid.setAlignmentMode(GridLayout.ALIGN_MARGINS);

        final int accent = accent(host);
        final int accentSoft = accentSoft(host);
        PrefsManager prefs = host.getPrefs();
        VideoItem cur = host.getCurrentItem();
        boolean isVault = cur != null && cur.isVaultItem;
        boolean isFav = !isVault && cur != null && cur.path != null && prefs.isFavorite(cur.path);
        String[] decNames = {"Auto", "HW", "HW+", "SW"};
        int dMode = Math.max(0, Math.min(3, host.getActiveDecoderMode()));

        addToolCell(act, grid, R.drawable.ic_decoder, "Decoder\n(" + decNames[dMode] + ")", dMode == MediaProbeHelper.DECODER_SW, accent, accentSoft, v -> {
            bs.dismiss();
            showDecoderSheet(act, host);
        });
        addToolCell(act, grid, R.drawable.ic_eq_bars, "Equalizer\n& Boost", host.getVolumeBoost() > 100 || prefs.getEqPresetIndex() != 0, accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showEqualizerSheet(act, host);
        });
        addToolCell(act, grid, R.drawable.ic_aspect_fit, "Aspect &\nZoom", host.getRatioMode() != 0 || Math.abs(host.getZoomScale() - 1f) > 0.03f, accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showAspectRatioPicker(act, host);
        });
        addToolCell(act, grid, R.drawable.ic_tune, "Picture\n& Rotate", prefs.hasActiveVideoFilters() || host.getVideoRotationDeg() != 0, accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showVideoAdjustSheet(act, host);
        });

        addToolCell(act, grid, R.drawable.ic_cc_box, "Subtitle\nStyle", false, accent, accentSoft, v -> {
            bs.dismiss();
            host.onOpenSubtitleAppearance();
        });
        addToolCell(act, grid, R.drawable.ic_sleep, "Sleep\nTimer", host.getSleepTimerRemainingMs() > 0L || host.isSleepAtEnd() || host.isSleepAtQueueEnd(), accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showSleepTimerSheet(act, host);
        });
        addToolCell(act, grid, R.drawable.ic_moon, "Night\nMode", host.isNightModeActive(), accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showNightModeSheet(act, host);
        });

        addToolCell(act, grid, R.drawable.ic_flip, "Mirror\nFlip", host.isMirroredActive(), accent, accentSoft, v -> {
            bs.dismiss();
            host.onMirrorClicked();
        });
        addToolCell(act, grid, R.drawable.ic_ab_loop, "A-B\nRepeat", false, accent, accentSoft, v -> {
            bs.dismiss();
            host.onOpenAbRepeat();
        });
        if (!isVault) {
            addToolCell(act, grid, R.drawable.ic_bookmark, "Bookmarks", false, accent, accentSoft, v -> {
                bs.dismiss();
                host.onOpenBookmarks();
            });
        }
        addToolCell(act, grid, R.drawable.ic_eye_outline, host.isVideoDisplayEnabled() ? "Audio Only" : "Show Video", !host.isVideoDisplayEnabled(), accent, accentSoft, v -> {
            bs.dismiss();
            host.setVideoDisplayEnabled(!host.isVideoDisplayEnabled());
        });

        if (!isVault) {
            addToolCell(act, grid, R.drawable.ic_fav, "Favourite", isFav, accent, accentSoft, v -> {
                bs.dismiss();
                host.onToggleFavouriteClicked();
            });
            addToolCell(act, grid, R.drawable.ic_playlist, "Add To\nPlaylist", false, accent, accentSoft, v -> {
                bs.dismiss();
                host.onAddToPlaylistClicked();
            });
            addToolCell(act, grid, R.drawable.ic_share, "Share\nVideo", false, accent, accentSoft, v -> {
                bs.dismiss();
                host.onShareClicked();
            });
        }
        addToolCell(act, grid, R.drawable.ic_customize, "HUD\nLayout", false, accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showHudLayoutCustomizerSheet(act, host);
        });
        addToolCell(act, grid, R.drawable.ic_info, "Media\nInfo", false, accent, accentSoft, v -> {
            bs.dismiss();
            PlayerDialogsHelper.showDiagnosticsDialog(act, host);
        });

        addToolCell(act, grid, R.drawable.ic_settings, "Settings", false, accent, accentSoft, v -> {
            bs.dismiss();
            act.startActivity(new Intent(act, SettingsActivity.class));
        });

        scroll.addView(grid);
        root.addView(scroll);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    static void showDecoderSheet(PlayerActivity act, Host host) {
        BottomSheetDialog bs = createDarkSheet(act, host);
        LinearLayout root = createSheetCardRoot(act);
        PrefsManager prefs = host.getPrefs();

        TextView tvTitle = createSheetTitle(act, "Decoder");
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, -2);
        tlp.bottomMargin = UiHelper.dp(act, 10);
        root.addView(tvTitle, tlp);

        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        scroll.setMaxHeightFraction(0.62f);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);

        final int accent = accent(host);
        final int accentSoft = accentSoft(host);
        int curMode = host.getActiveDecoderMode();
        final boolean[] fileOnly = {false};

        String[] names = {
                "Auto (Best)",
                "HW (MediaCodec)",
                "HW+ (Surface)",
                "SW (Software)"
        };
        int gap = UiHelper.dp(act, 8);
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(act);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            if (rowIdx > 0) rlp.topMargin = gap;
            for (int colIdx = 0; colIdx < 2; colIdx++) {
                final int m = rowIdx * 2 + colIdx;
                boolean selected = curMode == m;
                TextView chip = new TextView(act);
                chip.setText(names[m]);
                chip.setTextColor(selected ? accent : NexaTheme.textPrimary(true));
                chip.setTypeface(NexaTheme.inter(act, selected ? 700 : 500));
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                chip.setGravity(Gravity.CENTER);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setPadding(UiHelper.dp(act, 10), 0, UiHelper.dp(act, 10), 0);
                GradientDrawable bg = new GradientDrawable();
                bg.setCornerRadius(UiHelper.dp(act, 14));
                bg.setColor(selected ? accentSoft : NexaTheme.pillBg(true));
                bg.setStroke(UiHelper.dp(act, 1), selected ? accent : NexaTheme.lineSubtle(true));
                chip.setBackground(bg);
                chip.setOnClickListener(v -> {
                    bs.dismiss();
                    host.onDecoderSelected(m, fileOnly[0]);
                });
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, UiHelper.dp(act, 48), 1f);
                if (colIdx == 0) clp.setMarginEnd(gap);
                row.addView(chip, clp);
            }
            body.addView(row, rlp);
        }

        View div = new View(act);
        div.setBackgroundColor(NexaTheme.lineSubtle(true));
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, UiHelper.dp(act, 1));
        dlp.setMargins(0, UiHelper.dp(act, 10), 0, UiHelper.dp(act, 4));
        body.addView(div, dlp);

        CheckBox cbFileOnly = new CheckBox(act);
        cbFileOnly.setChecked(false);
        cbFileOnly.setButtonTintList(ColorStateList.valueOf(accent));
        cbFileOnly.setText("Apply to this file only");
        cbFileOnly.setTextColor(NexaTheme.textPrimary(true));
        cbFileOnly.setTypeface(NexaTheme.inter(act, 400));
        cbFileOnly.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cbFileOnly.setMinimumHeight(UiHelper.dp(act, 48));
        cbFileOnly.setOnCheckedChangeListener((b, chk) -> fileOnly[0] = chk);
        body.addView(cbFileOnly);

        CheckBox cbSwAudio = new CheckBox(act);
        cbSwAudio.setChecked(prefs.isSwAudioDecoder());
        cbSwAudio.setButtonTintList(ColorStateList.valueOf(accent));
        cbSwAudio.setText("Use SW audio decoder");
        cbSwAudio.setTextColor(NexaTheme.textPrimary(true));
        cbSwAudio.setTypeface(NexaTheme.inter(act, 400));
        cbSwAudio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        cbSwAudio.setMinimumHeight(UiHelper.dp(act, 48));
        cbSwAudio.setOnCheckedChangeListener((b, chk) -> {
            bs.dismiss();
            host.onToggleSwAudioDecoder(chk);
        });
        body.addView(cbSwAudio);

        scroll.addView(body);
        root.addView(scroll);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.show();
    }

    // --- UI HELPERS ---

    private static View makeRadioRow(PlayerActivity act, String label, boolean selected, int accent, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiHelper.dp(act, 48));
        row.setPadding(0, UiHelper.dp(act, 6), 0, UiHelper.dp(act, 6));

        FrameLayout ring = new FrameLayout(act);
        int sz = UiHelper.dp(act, 20);
        GradientDrawable outer = new GradientDrawable();
        outer.setShape(GradientDrawable.OVAL);
        outer.setStroke(UiHelper.dp(act, 2), selected ? accent : NexaTheme.textSecondary(true));
        ring.setBackground(outer);

        if (selected) {
            View dot = new View(act);
            GradientDrawable inner = new GradientDrawable();
            inner.setShape(GradientDrawable.OVAL);
            inner.setColor(accent);
            dot.setBackground(inner);
            int dSz = UiHelper.dp(act, 10);
            ring.addView(dot, new FrameLayout.LayoutParams(dSz, dSz, Gravity.CENTER));
        }

        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(sz, sz);
        rlp.setMarginEnd(UiHelper.dp(act, 14));
        row.addView(ring, rlp);

        TextView tv = new TextView(act);
        tv.setText(label);
        tv.setTextColor(NexaTheme.textPrimary(true));
        tv.setTypeface(NexaTheme.inter(act, selected ? 600 : 400));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setMaxLines(2);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1f));

        row.setOnClickListener(click);
        return row;
    }

    private static View makeWhiteCircleStepperRow(
            PlayerActivity act,
            String label,
            TextView valueTv,
            View.OnClickListener minusClick,
            View.OnClickListener plusClick,
            View.OnClickListener resetClick) {
        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(UiHelper.dp(act, 48));

        TextView tvLbl = new TextView(act);
        tvLbl.setText(label);
        tvLbl.setTextColor(NexaTheme.textPrimary(true));
        tvLbl.setTypeface(NexaTheme.inter(act, 500));
        tvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        row.addView(tvLbl, new LinearLayout.LayoutParams(0, -2, 1f));

        View btnMinus = makeWhiteCircleBtn(act, "\u2212", "Decrease " + label, minusClick);
        row.addView(btnMinus);

        valueTv.setOnClickListener(resetClick);
        row.addView(valueTv);

        View btnPlus = makeWhiteCircleBtn(act, "+", "Increase " + label, plusClick);
        row.addView(btnPlus);
        return row;
    }

    private static View makeWhiteCircleBtn(PlayerActivity act, String sym, String contentDesc, View.OnClickListener click) {
        int touchSz = UiHelper.dp(act, 48);
        FrameLayout hitBox = new FrameLayout(act);
        hitBox.setLayoutParams(new LinearLayout.LayoutParams(touchSz, touchSz));
        hitBox.setContentDescription(contentDesc);
        hitBox.setOnClickListener(click);

        TextView tv = new TextView(act);
        tv.setText(sym);
        tv.setTextColor(NexaTheme.surfaceElevated(true));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        tv.setTypeface(NexaTheme.inter(act, 700));
        tv.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.WHITE);
        tv.setBackground(bg);
        int sz = UiHelper.dp(act, 24);
        hitBox.addView(tv, new FrameLayout.LayoutParams(sz, sz, Gravity.CENTER));
        return hitBox;
    }

    private static TextView makeStepperValueView(PlayerActivity act, String initText) {
        TextView tv = new TextView(act);
        tv.setText(initText);
        tv.setTextColor(NexaTheme.textPrimary(true));
        tv.setTypeface(NexaTheme.inter(act, 600));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setFontFeatureSettings("tnum");
        tv.setGravity(Gravity.CENTER);
        tv.setMinWidth(UiHelper.dp(act, 68));
        tv.setMinHeight(UiHelper.dp(act, 48));
        tv.setPadding(UiHelper.dp(act, 6), UiHelper.dp(act, 6), UiHelper.dp(act, 6), UiHelper.dp(act, 6));
        return tv;
    }

    private static View makeSubtleDivider(PlayerActivity act) {
        View v = new View(act);
        v.setBackgroundColor(NexaTheme.lineSubtle(true));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, UiHelper.dp(act, 1));
        lp.setMargins(0, UiHelper.dp(act, 14), 0, UiHelper.dp(act, 10));
        v.setLayoutParams(lp);
        return v;
    }

    private static TextView makeFooterActionLink(PlayerActivity act, String text, int accent, View.OnClickListener click) {
        TextView tv = new TextView(act);
        tv.setText(text);
        tv.setTextColor(accent);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(NexaTheme.inter(act, 600));
        tv.setGravity(Gravity.CENTER_VERTICAL);
        tv.setMinHeight(UiHelper.dp(act, 48));
        tv.setPadding(0, UiHelper.dp(act, 6), 0, UiHelper.dp(act, 6));
        tv.setOnClickListener(click);
        return tv;
    }

    private static void addToolCell(
            PlayerActivity act,
            GridLayout grid,
            int iconRes,
            String label,
            boolean active,
            int accent,
            int accentSoft,
            View.OnClickListener click) {
        LinearLayout cell = new LinearLayout(act);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(UiHelper.dp(act, 4), UiHelper.dp(act, 8), UiHelper.dp(act, 4), UiHelper.dp(act, 8));

        FrameLayout circle = new FrameLayout(act);
        int sz = UiHelper.dp(act, 48);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(active ? accentSoft : NexaTheme.pillBg(true));
        bg.setStroke(UiHelper.dp(act, 1), active ? accent : NexaTheme.lineSubtle(true));
        circle.setBackground(bg);

        ImageView iv = new ImageView(act);
        iv.setImageResource(iconRes);
        iv.setImageTintList(ColorStateList.valueOf(active ? accent : Color.WHITE));
        int pad = UiHelper.dp(act, 13);
        iv.setPadding(pad, pad, pad, pad);
        iv.setContentDescription(label.replace('\n', ' '));
        circle.addView(iv, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(sz, sz);
        clp.gravity = Gravity.CENTER_HORIZONTAL;
        cell.addView(circle, clp);

        TextView tv = new TextView(act);
        tv.setText(label);
        tv.setTextColor(active ? accent : NexaTheme.textPrimary(true));
        tv.setTypeface(NexaTheme.inter(act, active ? 600 : 500));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        tv.setGravity(Gravity.CENTER);
        tv.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        tv.setMaxLines(2);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, -2);
        tlp.topMargin = UiHelper.dp(act, 6);
        cell.addView(tv, tlp);

        GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
        glp.width = 0;
        glp.columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f);
        cell.setLayoutParams(glp);
        cell.setOnClickListener(click);
        grid.addView(cell);
    }

    private static String formatDelaySec(long delayMs) {
        float sec = delayMs / 1000f;
        return String.format(Locale.US, "%.2fs", sec);
    }

    private static String formatSpeedValue(float speed) {
        return String.format(Locale.US, "%.2fx", speed);
    }
}
