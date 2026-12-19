package com.nexaplay.video;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.bottomsheet.BottomSheetDialog;

public final class SortSheetHelper {
    public interface OnSortSelected {
        void onSelected(int sortMode, boolean sortAsc);
    }

    private SortSheetHelper() {}

    public static void show(Activity activity, PrefsManager prefs, int currentSortMode, boolean currentSortAsc, OnSortSelected listener) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        boolean dark = prefs.isDarkMode();
        int accent = prefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        int lineSubtle = NexaTheme.lineSubtle(dark);
        int borderPop = NexaTheme.borderPopover(dark);

        BottomSheetDialog bs = new BottomSheetDialog(activity);
        View v = activity.getLayoutInflater().inflate(R.layout.dialog_sort, null);
        bs.setContentView(v);
        UiHelper.setupBottomSheet(bs);
        UiHelper.applyPlainSheetSurface(v, false);

        View handle = v.findViewById(R.id.sortDragHandle);
        if (handle != null) handle.setBackgroundColor(borderPop);
        TextView tvTitle = v.findViewById(R.id.tvSortSheetTitle);
        if (tvTitle != null) {
            tvTitle.setTextColor(inkPrimary);
            tvTitle.setTypeface(NexaTheme.inter(activity, 700));
        }
        TextView btnDone = v.findViewById(R.id.btnSortDone);
        if (btnDone != null) {
            btnDone.setTextColor(inkSecondary);
            btnDone.setTypeface(NexaTheme.inter(activity, 600));
            btnDone.setOnClickListener(btn -> bs.dismiss());
        }

        LinearLayout list = v.findViewById(R.id.sortOptionsContainer);
        if (list != null) {
            list.removeAllViews();
            final int normMode = FileManagerHelper.normalizeSortCriteria(currentSortMode);
            final String[] labels = {
                    "Name (A to Z)",
                    "Name (Z to A)",
                    "Date (Newest first)",
                    "Date (Oldest first)",
                    "Size (Largest first)",
                    "Size (Smallest first)"
            };
            final int[] modes = {
                    MediaLibraryScanner.SORT_NAME,
                    MediaLibraryScanner.SORT_NAME,
                    MediaLibraryScanner.SORT_DATE_MOD,
                    MediaLibraryScanner.SORT_DATE_MOD,
                    MediaLibraryScanner.SORT_SIZE,
                    MediaLibraryScanner.SORT_SIZE
            };
            final boolean[] ascs = {true, false, false, true, false, true};

            for (int i = 0; i < labels.length; i++) {
                final int optMode = modes[i];
                final boolean optAsc = ascs[i];
                final boolean selected = (normMode == optMode && currentSortAsc == optAsc)
                        || (normMode != MediaLibraryScanner.SORT_NAME && normMode != MediaLibraryScanner.SORT_DATE_MOD
                        && normMode != MediaLibraryScanner.SORT_SIZE && i == 0);

                if (i > 0) {
                    View div = new View(activity);
                    div.setBackgroundColor(lineSubtle);
                    list.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiHelper.dp(activity, 1)));
                }

                LinearLayout row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(UiHelper.dp(activity, 50));
                row.setPadding(0, UiHelper.dp(activity, 12), 0, UiHelper.dp(activity, 12));
                TypedValue tvAttr = new TypedValue();
                if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tvAttr, true)) {
                    row.setBackgroundResource(tvAttr.resourceId);
                }

                TextView lbl = new TextView(activity);
                lbl.setText(labels[i]);
                lbl.setTextColor(selected ? inkPrimary : inkSecondary);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                lbl.setTypeface(NexaTheme.inter(activity, selected ? 700 : 500));
                row.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                int circleSz = UiHelper.dp(activity, 20);
                FrameLayout checkCircle = new FrameLayout(activity);
                checkCircle.setBackground(selected
                        ? NexaTheme.ovalShape(accent)
                        : NexaTheme.ovalStrokeShape(Color.TRANSPARENT, borderPop, UiHelper.dp(activity, 1)));
                if (selected) {
                    ImageView checkIv = new ImageView(activity);
                    checkIv.setImageResource(R.drawable.ic_check_circle);
                    checkIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                    int cp = UiHelper.dp(activity, 4);
                    checkIv.setPadding(cp, cp, cp, cp);
                    checkCircle.addView(checkIv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                row.addView(checkCircle, new LinearLayout.LayoutParams(circleSz, circleSz));

                row.setOnClickListener(clicked -> {
                    bs.dismiss();
                    if (listener != null) listener.onSelected(optMode, optAsc);
                });
                list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
        bs.show();
    }

    public static String shortSortLabel(int sortMode) {
        int norm = FileManagerHelper.normalizeSortCriteria(sortMode);
        switch (norm) {
            case MediaLibraryScanner.SORT_DATE_MOD: return "Sort: Date";
            case MediaLibraryScanner.SORT_SIZE: return "Sort: Size";
            default: return "Sort: Name";
        }
    }
}
