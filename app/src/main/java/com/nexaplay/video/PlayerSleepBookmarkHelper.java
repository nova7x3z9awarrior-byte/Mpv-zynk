package com.nexaplay.video;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.os.Handler;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import java.util.ArrayList;

final class PlayerSleepBookmarkHelper {

    interface Host {
        int beginModal();
        void endModal(int token);
        void registerActiveDialog(Dialog dialog);
        PrefsManager getPrefs();
        Handler getMainHandler();
        boolean isFinishingOrDestroyed();
        boolean hasActivePlayer();
        long getCurrentPositionMs();
        long getTotalLengthMs();
        @Nullable VideoItem getCurrentItem();
        String formatTime(long ms);
        void showHud(String msg);
        void seekImmediateSilent(long posMs);
        void seekImmediate(long posMs);
        long getAbStartMs();
        long getAbEndMs();
        void setAbRange(long startMs, long endMs);
        void updateAbBadgeUi();
    }

    private PlayerSleepBookmarkHelper() {}

    static void showAbRepeatSheet(PlayerActivity act, Host host) {
        if (!host.hasActivePlayer()) return;
        final int token = host.beginModal();
        BottomSheetDialog bs = new BottomSheetDialog(act);
        host.registerActiveDialog(bs);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet_dark);
        root.setPadding(UiHelper.dp(act, 24), UiHelper.dp(act, 18), UiHelper.dp(act, 24), UiHelper.dp(act, 22));

        TextView tvTitle = new TextView(act);
        tvTitle.setText("A-B Repeat");
        tvTitle.setTextColor(0x99FFFFFF);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        root.addView(tvTitle);

        TextView tvStatus = new TextView(act);
        tvStatus.setTextColor(0xFFFFFFFF);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tvStatus.setPadding(0, UiHelper.dp(act, 10), 0, UiHelper.dp(act, 16));
        root.addView(tvStatus);

        Runnable syncLabel = () -> {
            long startMs = host.getAbStartMs();
            long endMs = host.getAbEndMs();
            String aTxt = startMs >= 0L ? host.formatTime(startMs) : "Not set";
            String bTxt = endMs >= 0L ? host.formatTime(endMs) : "Not set";
            boolean active = startMs >= 0L && endMs > startMs + 500L;
            tvStatus.setText("Point A: " + aTxt + "    \u2022    Point B: " + bTxt + (active ? "\nLoop active" : ""));
            host.updateAbBadgeUi();
        };
        syncLabel.run();

        final int accent = host.getPrefs().getAccentColor();
        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView btnSetA = UiHelper.makeSheetActionBtn(act, "Set A", true, accent, v -> {
            long newStart = host.getCurrentPositionMs();
            long curEnd = host.getAbEndMs();
            if (curEnd >= 0L && curEnd <= newStart + 500L) curEnd = -1L;
            host.setAbRange(newStart, curEnd);
            syncLabel.run();
            host.showHud("Point A set: " + host.formatTime(newStart));
        });
        TextView btnSetB = UiHelper.makeSheetActionBtn(act, "Set B", true, accent, v -> {
            long cur = host.getCurrentPositionMs();
            long startMs = host.getAbStartMs();
            if (startMs < 0L) startMs = 0L;
            if (cur <= startMs + 500L) {
                host.showHud("Point B must be after Point A");
                return;
            }
            host.setAbRange(startMs, cur);
            syncLabel.run();
            host.seekImmediateSilent(startMs);
            host.showHud("A-B Loop Active");
        });
        TextView btnClear = UiHelper.makeSheetActionBtn(act, "Reset", false, NexaTheme.pillBg(true), v -> {
            host.setAbRange(-1L, -1L);
            syncLabel.run();
            host.showHud("A-B Repeat Off");
            bs.dismiss();
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, UiHelper.dp(act, 48), 1f);
        bLp.setMarginEnd(UiHelper.dp(act, 8));
        btnRow.addView(btnSetA, bLp);
        btnRow.addView(btnSetB, new LinearLayout.LayoutParams(0, UiHelper.dp(act, 48), 1f));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, UiHelper.dp(act, 48), 1f);
        cLp.setMarginStart(UiHelper.dp(act, 8));
        btnRow.addView(btnClear, cLp);
        root.addView(btnRow);

        LinearLayout nudgeRow = new LinearLayout(act);
        nudgeRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams nrLp = new LinearLayout.LayoutParams(-1, -2);
        nrLp.topMargin = UiHelper.dp(act, 10);

        TextView btnAMinus = UiHelper.makeSheetActionBtn(act, "A -1s", false, NexaTheme.pillBg(true), v -> {
            long startMs = host.getAbStartMs();
            if (startMs < 0L) { host.showHud("Set Point A first"); return; }
            long nextA = Math.max(0L, startMs - 1000L);
            long endMs = host.getAbEndMs();
            if (endMs >= 0L && endMs <= nextA + 500L) endMs = -1L;
            host.setAbRange(nextA, endMs);
            syncLabel.run();
            host.seekImmediateSilent(nextA);
            host.showHud("Point A: " + host.formatTime(nextA));
        });
        TextView btnAPlus = UiHelper.makeSheetActionBtn(act, "A +1s", false, NexaTheme.pillBg(true), v -> {
            long startMs = host.getAbStartMs();
            if (startMs < 0L) { host.showHud("Set Point A first"); return; }
            long maxLen = host.getTotalLengthMs();
            long endMs = host.getAbEndMs();
            long upper = endMs >= 0L ? (endMs - 600L) : (maxLen > 0L ? maxLen : Long.MAX_VALUE);
            long nextA = Math.min(upper, startMs + 1000L);
            if (nextA < 0L || (endMs >= 0L && endMs <= nextA + 500L)) {
                host.showHud("Point A cannot pass Point B");
                return;
            }
            host.setAbRange(nextA, endMs);
            syncLabel.run();
            host.seekImmediateSilent(nextA);
            host.showHud("Point A: " + host.formatTime(nextA));
        });
        TextView btnBMinus = UiHelper.makeSheetActionBtn(act, "B -1s", false, NexaTheme.pillBg(true), v -> {
            long endMs = host.getAbEndMs();
            if (endMs < 0L) { host.showHud("Set Point B first"); return; }
            long startMs = Math.max(0L, host.getAbStartMs());
            long nextB = Math.max(startMs + 600L, endMs - 1000L);
            if (nextB <= startMs + 500L) {
                host.showHud("Point B must be after Point A");
                return;
            }
            host.setAbRange(startMs, nextB);
            syncLabel.run();
            host.showHud("Point B: " + host.formatTime(nextB));
        });
        TextView btnBPlus = UiHelper.makeSheetActionBtn(act, "B +1s", false, NexaTheme.pillBg(true), v -> {
            long endMs = host.getAbEndMs();
            if (endMs < 0L) { host.showHud("Set Point B first"); return; }
            long maxLen = host.getTotalLengthMs();
            long nextB = maxLen > 0L ? Math.min(maxLen, endMs + 1000L) : (endMs + 1000L);
            long startMs = Math.max(0L, host.getAbStartMs());
            host.setAbRange(startMs, nextB);
            syncLabel.run();
            host.showHud("Point B: " + host.formatTime(nextB));
        });
        TextView[] nudges = {btnAMinus, btnAPlus, btnBMinus, btnBPlus};
        for (int i = 0; i < nudges.length; i++) {
            nudges[i].setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, UiHelper.dp(act, 48), 1f);
            if (i < nudges.length - 1) nlp.setMarginEnd(UiHelper.dp(act, 6));
            nudgeRow.addView(nudges[i], nlp);
        }
        root.addView(nudgeRow, nrLp);

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        bs.setOnDismissListener(d -> host.endModal(token));
        bs.show();
    }

    static void showBookmarksSheet(PlayerActivity act, Host host) {
        VideoItem cur = host.getCurrentItem();
        if (cur == null || cur.path == null || cur.isVaultItem) {
            host.showHud("Bookmarks unavailable");
            return;
        }
        final PrefsManager prefs = host.getPrefs();
        final Handler mainHandler = host.getMainHandler();
        final int token = host.beginModal();
        final int accent = prefs.getAccentColor();
        BottomSheetDialog bs = new BottomSheetDialog(act);
        host.registerActiveDialog(bs);
        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_sheet_dark);
        root.setPadding(UiHelper.dp(act, 24), UiHelper.dp(act, 18), UiHelper.dp(act, 24), UiHelper.dp(act, 22));

        TextView tvTitle = new TextView(act);
        tvTitle.setText("Bookmarks");
        tvTitle.setTextColor(NexaTheme.textSecondary(true));
        tvTitle.setTypeface(NexaTheme.inter(act, 600));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        root.addView(tvTitle);

        long nowPos = host.getCurrentPositionMs();
        TextView btnAdd = UiHelper.makeSheetActionBtn(act, "+ Add Bookmark at " + host.formatTime(nowPos), true, accent, null);
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(-1, UiHelper.dp(act, 48));
        addLp.topMargin = UiHelper.dp(act, 12);
        addLp.bottomMargin = UiHelper.dp(act, 14);
        root.addView(btnAdd, addLp);

        MaxHeightScrollView scroll = new MaxHeightScrollView(act);
        scroll.setMaxHeightFraction(0.38f);
        LinearLayout listCol = new LinearLayout(act);
        listCol.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listCol);
        root.addView(scroll);

        final Runnable[] rebuild = new Runnable[1];
        rebuild[0] = () -> {
            listCol.removeAllViews();
            ArrayList<BookmarkItem> items = prefs.getBookmarks(cur.path);
            if (items.isEmpty()) {
                TextView empty = new TextView(act);
                empty.setText("No bookmarks yet for this video.");
                empty.setTextColor(NexaTheme.textSecondary(true));
                empty.setTypeface(NexaTheme.inter(act, 400));
                empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                empty.setPadding(0, UiHelper.dp(act, 8), 0, UiHelper.dp(act, 8));
                listCol.addView(empty);
                return;
            }
            for (int i = 0; i < items.size(); i++) {
                final int idx = i;
                BookmarkItem b = items.get(i);
                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(UiHelper.dp(act, 48));
                row.setPadding(0, UiHelper.dp(act, 4), 0, UiHelper.dp(act, 4));

                TextView tvTime = new TextView(act);
                tvTime.setText(host.formatTime(b.positionMs));
                tvTime.setTextColor(accent);
                tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                tvTime.setTypeface(NexaTheme.inter(act, 700));
                tvTime.setFontFeatureSettings("tnum");
                tvTime.setMinWidth(UiHelper.dp(act, 60));
                row.addView(tvTime);

                TextView tvLbl = new TextView(act);
                tvLbl.setText(b.label != null ? b.label : "Bookmark");
                tvLbl.setTextColor(0xE6FFFFFF);
                tvLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                tvLbl.setMaxLines(1);
                tvLbl.setEllipsize(android.text.TextUtils.TruncateAt.END);
                row.addView(tvLbl, new LinearLayout.LayoutParams(0, -2, 1f));

                ImageView btnRename = new ImageView(act);
                btnRename.setImageResource(R.drawable.ic_rename);
                btnRename.setImageTintList(ColorStateList.valueOf(0xCCFFFFFF));
                btnRename.setContentDescription("Rename bookmark");
                int actPad = UiHelper.dp(act, 14);
                btnRename.setPadding(actPad, actPad, actPad, actPad);
                btnRename.setBackgroundResource(R.drawable.bg_player_btn_press);
                btnRename.setOnClickListener(v -> {
                    EditText et = UiHelper.styledInput(act, "Bookmark name", b.label);
                    AlertDialog renDlg = UiHelper.showDialog(UiHelper.dialogBuilder(act)
                            .setTitle("Rename Bookmark")
                            .setView(UiHelper.wrapDialogInput(act, et))
                            .setPositiveButton("Save", (d, w) -> {
                                String newLbl = et.getText().toString().trim();
                                if (!newLbl.isEmpty()) {
                                    prefs.updateBookmarkLabel(cur.path, idx, newLbl);
                                    rebuild[0].run();
                                    host.showHud("Bookmark renamed");
                                }
                            })
                            .setNegativeButton("Cancel", null));
                    host.registerActiveDialog(renDlg);
                });
                row.addView(btnRename, new LinearLayout.LayoutParams(UiHelper.dp(act, 48), UiHelper.dp(act, 48)));

                TextView btnDel = new TextView(act);
                btnDel.setText("\u2715");
                btnDel.setContentDescription("Delete bookmark");
                btnDel.setTextColor(0xFFF04444);
                btnDel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                btnDel.setGravity(Gravity.CENTER);
                btnDel.setMinWidth(UiHelper.dp(act, 48));
                btnDel.setMinHeight(UiHelper.dp(act, 48));
                btnDel.setOnClickListener(v -> {
                    prefs.removeBookmark(cur.path, idx);
                    rebuild[0].run();
                });
                row.addView(btnDel);

                row.setOnClickListener(v -> {
                    bs.dismiss();
                    host.seekImmediate(b.positionMs);
                });
                listCol.addView(row);
            }
        };
        rebuild[0].run();

        btnAdd.setOnClickListener(v -> {
            long captureMs = host.getCurrentPositionMs();
            prefs.addBookmark(cur.path, captureMs, "Bookmark @ " + host.formatTime(captureMs));
            rebuild[0].run();
            host.showHud("Bookmark saved (" + host.formatTime(captureMs) + ")");
        });

        bs.setContentView(root);
        UiHelper.setupCompactPlayerSheet(bs);
        final Runnable hydrationListener = () -> mainHandler.post(() -> {
            if (!host.isFinishingOrDestroyed() && bs.isShowing()) {
                rebuild[0].run();
            }
        });
        if (!prefs.isRepoHydrated()) {
            prefs.addRepoHydrationListener(hydrationListener);
        }
        bs.setOnDismissListener(d -> {
            prefs.removeRepoHydrationListener(hydrationListener);
            host.endModal(token);
        });
        bs.show();
    }
}
