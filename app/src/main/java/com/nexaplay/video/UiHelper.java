package com.nexaplay.video;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListAdapter;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.util.function.IntConsumer;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;

final class UiHelper {
    private UiHelper() {}

    static int dp(Context ctx, float dp) {
        return Math.round(dp * ctx.getResources().getDisplayMetrics().density);
    }

    private static boolean isDark(Context ctx) {
        return new PrefsManager(ctx).isDarkMode();
    }

    private static int accent(Context ctx) {
        return new PrefsManager(ctx).getAccentColor();
    }

    static AlertDialog.Builder dialogBuilder(Context ctx) {
        return new AlertDialog.Builder(ctx, R.style.NexaDialogTheme);
    }

    static AlertDialog showDialog(AlertDialog.Builder b) {
        return showDialog(b.create());
    }

    static AlertDialog showDialog(AlertDialog dlg) {
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            Context ctx = dlg.getContext();
            boolean dark = isDark(ctx);
            int accent = accent(ctx);
            w.setBackgroundDrawable(NexaTheme.roundedShape(
                    NexaTheme.surfaceElevated(dark),
                    dp(ctx, 26)));
            w.setGravity(Gravity.CENTER);
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
            int maxW = Math.min((int) (screenW * 0.88f), dp(ctx, 400));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            View decor = w.getDecorView();
            final int maxWinH = Math.round(screenH * 0.72f);
            decor.post(() -> {
                if (dlg.isShowing() && decor.getHeight() > maxWinH) {
                    w.setLayout(maxW, maxWinH);
                }
            });
            View scrollView = dlg.findViewById(androidx.appcompat.R.id.scrollView);
            if (scrollView != null) {
                capScrollHeight(scrollView, 0.52f);
            }
            TextView titleTv = dlg.findViewById(androidx.appcompat.R.id.alertTitle);
            if (titleTv != null) {
                titleTv.setTextColor(NexaTheme.inkPrimary(dark));
                titleTv.setTypeface(NexaTheme.inter(ctx, 700));
            }
            TextView msgTv = dlg.findViewById(android.R.id.message);
            if (msgTv != null) {
                msgTv.setTextColor(NexaTheme.inkSecondary(dark));
                msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                msgTv.setTypeface(NexaTheme.inter(ctx, 400));
                msgTv.setLineSpacing(dp(ctx, 2f), 1.15f);
            }
            TextView pos = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
            if (pos != null) {
                pos.setTextColor(accent);
                pos.setTypeface(NexaTheme.inter(ctx, 600));
            }
            TextView neu = dlg.getButton(AlertDialog.BUTTON_NEUTRAL);
            if (neu != null) {
                neu.setTextColor(accent);
                neu.setTypeface(NexaTheme.inter(ctx, 600));
            }
            TextView neg = dlg.getButton(AlertDialog.BUTTON_NEGATIVE);
            if (neg != null) {
                neg.setTextColor(NexaTheme.inkSecondary(dark));
                neg.setTypeface(NexaTheme.inter(ctx, 500));
            }
            ListView lv = dlg.getListView();
            if (lv != null) {
                lv.setDivider(new ColorDrawable(NexaTheme.lineSubtle(dark)));
                lv.setDividerHeight(dp(ctx, 1));
                lv.setCacheColorHint(Color.TRANSPARENT);
                ListAdapter orig = lv.getAdapter();
                if (orig != null) {
                    final int itemInk = NexaTheme.inkPrimary(dark);
                    lv.setAdapter(new BaseAdapter() {
                        @Override public int getCount() { return orig.getCount(); }
                        @Override public Object getItem(int position) { return orig.getItem(position); }
                        @Override public long getItemId(int position) { return orig.getItemId(position); }
                        @Override public int getViewTypeCount() { return orig.getViewTypeCount(); }
                        @Override public int getItemViewType(int position) { return orig.getItemViewType(position); }
                        @Override public boolean hasStableIds() { return orig.hasStableIds(); }
                        @Override public boolean areAllItemsEnabled() { return orig.areAllItemsEnabled(); }
                        @Override public boolean isEnabled(int position) { return orig.isEnabled(position); }

                        @Override
                        public View getView(int position, View convertView, ViewGroup parent) {
                            View row = orig.getView(position, convertView, parent);
                            applyTextColorRecursive(row, itemInk, ctx);
                            return row;
                        }
                    });
                }
            }
        }
        return dlg;
    }

    private static void applyTextColorRecursive(@Nullable View v, int color, Context ctx) {
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            tv.setTextColor(color);
            tv.setTypeface(NexaTheme.inter(ctx, 500));
        } else if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                applyTextColorRecursive(vg.getChildAt(i), color, ctx);
            }
        }
    }

    static void showChoiceSheet(Activity act, PrefsManager prefs, String title, String[] options,
                                int selectedIdx, IntConsumer onSelected) {
        if (act == null || act.isFinishing() || act.isDestroyed() || options == null || options.length == 0) return;
        boolean dark = prefs != null ? prefs.isDarkMode() : isDark(act);
        int accent = prefs != null ? prefs.getAccentColor() : accent(act);
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        int lineSubtle = NexaTheme.lineSubtle(dark);
        int borderPop = NexaTheme.borderPopover(dark);
        int safeSelected = Math.max(0, Math.min(selectedIdx, options.length - 1));

        BottomSheetDialog bs = new BottomSheetDialog(act);
        View v = act.getLayoutInflater().inflate(R.layout.dialog_sort, null);
        bs.setContentView(v);
        setupBottomSheet(bs);
        applyPlainSheetSurface(v, false);

        View handle = v.findViewById(R.id.sortDragHandle);
        if (handle != null) handle.setBackgroundColor(borderPop);
        TextView tvTitle = v.findViewById(R.id.tvSortSheetTitle);
        if (tvTitle != null) {
            tvTitle.setText(title);
            tvTitle.setTextColor(inkPrimary);
            tvTitle.setTypeface(NexaTheme.inter(act, 700));
        }
        TextView btnDone = v.findViewById(R.id.btnSortDone);
        if (btnDone != null) {
            btnDone.setText("Done");
            btnDone.setTextColor(inkSecondary);
            btnDone.setTypeface(NexaTheme.inter(act, 600));
            btnDone.setOnClickListener(btn -> bs.dismiss());
        }

        LinearLayout list = v.findViewById(R.id.sortOptionsContainer);
        if (list != null) {
            ViewGroup parent = (ViewGroup) list.getParent();
            if (parent != null) {
                int idxInParent = parent.indexOfChild(list);
                ViewGroup.LayoutParams origLp = list.getLayoutParams();
                parent.removeView(list);
                MaxHeightScrollView sv = new MaxHeightScrollView(act);
                sv.setMaxHeightFraction(0.56f);
                sv.setVerticalScrollBarEnabled(false);
                sv.addView(list, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                parent.addView(sv, idxInParent, origLp);
            }
            list.removeAllViews();

            for (int i = 0; i < options.length; i++) {
                final int idx = i;
                final boolean selected = (i == safeSelected);
                if (i > 0) {
                    View div = new View(act);
                    div.setBackgroundColor(lineSubtle);
                    list.addView(div, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 1)));
                }

                LinearLayout row = new LinearLayout(act);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinimumHeight(dp(act, 50));
                row.setPadding(0, dp(act, 12), 0, dp(act, 12));
                TypedValue tvAttr = new TypedValue();
                if (act.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tvAttr, true)) {
                    row.setBackgroundResource(tvAttr.resourceId);
                }

                TextView lbl = new TextView(act);
                lbl.setText(options[i]);
                lbl.setTextColor(selected ? inkPrimary : inkSecondary);
                lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
                lbl.setTypeface(NexaTheme.inter(act, selected ? 700 : 500));
                row.addView(lbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                int circleSz = dp(act, 20);
                FrameLayout checkCircle = new FrameLayout(act);
                checkCircle.setBackground(selected
                        ? NexaTheme.ovalShape(accent)
                        : NexaTheme.ovalStrokeShape(Color.TRANSPARENT, borderPop, dp(act, 1)));
                if (selected) {
                    ImageView checkIv = new ImageView(act);
                    checkIv.setImageResource(R.drawable.ic_check_circle);
                    checkIv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
                    int cp = dp(act, 4);
                    checkIv.setPadding(cp, cp, cp, cp);
                    checkCircle.addView(checkIv, new FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                }
                row.addView(checkCircle, new LinearLayout.LayoutParams(circleSz, circleSz));

                row.setOnClickListener(clicked -> {
                    bs.dismiss();
                    if (onSelected != null) onSelected.accept(idx);
                });
                list.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        }
        bs.show();
    }

    static FrameLayout wrapDialogInput(Context ctx, EditText et) {
        FrameLayout wrapper = new FrameLayout(ctx);
        int hPad = dp(ctx, 20);
        int vPad = dp(ctx, 8);
        wrapper.setPadding(hPad, vPad, hPad, vPad);
        wrapper.addView(et, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrapper;
    }

    static EditText styledInput(Context ctx, String hint, @Nullable String initialText) {
        boolean dark = isDark(ctx);
        EditText et = new EditText(ctx);
        et.setHint(hint);
        if (initialText != null) {
            et.setText(initialText);
            et.setSelection(initialText.length());
        }
        et.setTextColor(NexaTheme.inkPrimary(dark));
        et.setHintTextColor(NexaTheme.inkSecondary(dark));
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        et.setTypeface(NexaTheme.inter(ctx, 400));
        et.setBackground(NexaTheme.roundedStrokeShape(
                NexaTheme.pillBg(dark),
                NexaTheme.borderPopover(dark),
                dp(ctx, 1),
                dp(ctx, 14)));
        int pH = dp(ctx, 14);
        int pV = dp(ctx, 12);
        et.setPadding(pH, pV, pH, pV);
        et.setSingleLine(true);
        return et;
    }

    static EditText styledMultilineInput(Context ctx, String hint, @Nullable String initialText) {
        EditText et = styledInput(ctx, hint, null);
        et.setSingleLine(false);
        et.setHorizontallyScrolling(false);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        et.setMinLines(1);
        et.setMaxLines(10);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setLineSpacing(dp(ctx, 2f), 1.15f);
        et.setFilters(new android.text.InputFilter[] {
                (source, start, end, dest, dstart, dend) -> {
                    if (source == null || source.length() == 0) return null;
                    boolean hasNewline = false;
                    for (int i = start; i < end; i++) {
                        char c = source.charAt(i);
                        if (c == '\n' || c == '\r') {
                            hasNewline = true;
                            break;
                        }
                    }
                    if (!hasNewline) return null;
                    StringBuilder sb = new StringBuilder(end - start);
                    for (int i = start; i < end; i++) {
                        char c = source.charAt(i);
                        if (c != '\n' && c != '\r') sb.append(c);
                    }
                    return sb.toString();
                }
        });
        if (initialText != null) {
            et.setText(initialText);
            et.setSelection(et.getText().length());
        }
        return et;
    }

    static void bindSelectionCheckbox(@Nullable ImageView iv, boolean visible, boolean isSelected, int accentColor) {
        if (iv == null) return;
        if (!visible) {
            iv.setVisibility(View.GONE);
            return;
        }
        Context ctx = iv.getContext();
        iv.setVisibility(View.VISIBLE);
        int radiusPx = dp(ctx, 6);
        if (isSelected) {
            iv.setBackground(NexaTheme.roundedShape(accentColor, radiusPx));
            int pad = dp(ctx, 4);
            iv.setPadding(pad, pad, pad, pad);
            iv.setImageResource(R.drawable.ic_check_tick);
            iv.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        } else {
            int strokePx = Math.max(1, dp(ctx, 1.8f));
            iv.setBackground(NexaTheme.roundedStrokeShape(Color.TRANSPARENT, 0xFF5A5A60, strokePx, radiusPx));
            iv.setPadding(0, 0, 0, 0);
            iv.setImageDrawable(null);
            iv.setImageTintList(null);
        }
    }

    static void setupBottomSheet(BottomSheetDialog bs) {
        configureSheet(bs, false, -1f);
    }

    static void setupCompactPlayerSheet(BottomSheetDialog bs) {
        configureSheet(bs, true, 0.48f);
    }

    static void setupCompactPlayerSheet(BottomSheetDialog bs, float dimAmount) {
        configureSheet(bs, true, dimAmount);
    }

    static void setupNonDraggableSheet(BottomSheetDialog bs, boolean compactPlayer, boolean cancelOnOutsideTouch) {
        configureSheet(bs, compactPlayer, compactPlayer ? 0.48f : -1f);
        bs.setCancelable(cancelOnOutsideTouch);
        bs.setCanceledOnTouchOutside(cancelOnOutsideTouch);
        bs.setOnShowListener(dialog -> {
            configureSheetWindow(bs, compactPlayer, compactPlayer ? 0.48f : -1f);
            View sheet = bs.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                applySheetPresentation(sheet, compactPlayer);
                try {
                    BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
                    behavior.setDraggable(false);
                    behavior.setHideable(false);
                } catch (Exception ignored) {}
            }
        });
        try {
            BottomSheetBehavior<?> behavior = bs.getBehavior();
            behavior.setDraggable(false);
            behavior.setHideable(false);
        } catch (Exception ignored) {}
    }

    private static void configureSheet(BottomSheetDialog bs, boolean compactPlayer, float dimAmount) {
        bs.setCancelable(true);
        bs.setCanceledOnTouchOutside(true);
        configureSheetWindow(bs, compactPlayer, dimAmount);
        bs.setOnShowListener(dialog -> {
            configureSheetWindow(bs, compactPlayer, dimAmount);
            View sheet = bs.findViewById(com.google.android.material.R.id.design_bottom_sheet);
            if (sheet != null) {
                applySheetPresentation(sheet, compactPlayer);
            }
        });
        View sheet = bs.findViewById(com.google.android.material.R.id.design_bottom_sheet);
        if (sheet != null) {
            applySheetPresentation(sheet, compactPlayer);
        }
        try {
            BottomSheetBehavior<?> behavior = bs.getBehavior();
            behavior.setDraggable(true);
            behavior.setHideable(true);
            behavior.setFitToContents(true);
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
        } catch (Exception ignored) {}
    }

    private static void configureSheetWindow(BottomSheetDialog bs, boolean compactPlayer, float dimAmount) {
        Window w = bs.getWindow();
        if (w == null) return;
        if (dimAmount >= 0f) {
            w.setDimAmount(dimAmount);
        }
        if (!compactPlayer) {
            Context ctx = bs.getContext();
            boolean dark = isDark(ctx);
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
            boolean landscape = screenW > screenH;
            int sheetColor = NexaTheme.surfaceElevated(dark);

            WindowCompat.setDecorFitsSystemWindows(w, false);
            w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
            w.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            if (Build.VERSION.SDK_INT < 35) {
                w.setNavigationBarColor(landscape ? Color.TRANSPARENT : sheetColor);
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                w.setNavigationBarContrastEnforced(false);
            }
            WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(w, w.getDecorView());
            if (controller != null) {
                controller.setAppearanceLightNavigationBars(!dark);
            }
            w.getDecorView().setFitsSystemWindows(false);

            View container = bs.findViewById(com.google.android.material.R.id.container);
            if (container instanceof FrameLayout) {
                FrameLayout containerFl = (FrameLayout) container;
                containerFl.setFitsSystemWindows(false);
                containerFl.setBackgroundColor(Color.TRANSPARENT);
                containerFl.setPadding(0, 0, 0, 0);
                ViewCompat.setOnApplyWindowInsetsListener(containerFl, (v, insets) -> {
                    v.setPadding(0, 0, 0, 0);
                    int navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                    updateSheetNavFill(containerFl, navBottom, sheetColor, !landscape);
                    return insets;
                });
                WindowInsetsCompat rootInsets = ViewCompat.getRootWindowInsets(containerFl);
                if (rootInsets != null) {
                    int navBottom = rootInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
                    updateSheetNavFill(containerFl, navBottom, sheetColor, !landscape);
                }
                ViewCompat.requestApplyInsets(containerFl);
            }
            View coordinator = bs.findViewById(com.google.android.material.R.id.coordinator);
            if (coordinator != null) {
                coordinator.setFitsSystemWindows(false);
                coordinator.setBackgroundColor(Color.TRANSPARENT);
                coordinator.setPadding(0, 0, 0, 0);
                ViewCompat.setOnApplyWindowInsetsListener(coordinator, (v, insets) -> {
                    v.setPadding(0, 0, 0, 0);
                    return insets;
                });
            }
        }
    }

    private static final String TAG_NAV_FILL = "zynk_sheet_nav_fill";

    private static void updateSheetNavFill(FrameLayout container, int navBottom, int sheetColor, boolean show) {
        View fill = container.findViewWithTag(TAG_NAV_FILL);
        if (!show || navBottom <= 0) {
            if (fill != null) fill.setVisibility(View.GONE);
            return;
        }
        if (fill == null) {
            fill = new View(container.getContext());
            fill.setTag(TAG_NAV_FILL);
            fill.setClickable(false);
            fill.setFocusable(false);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, navBottom, Gravity.BOTTOM);
            container.addView(fill, 0, lp);
        } else {
            ViewGroup.LayoutParams raw = fill.getLayoutParams();
            if (raw != null && raw.height != navBottom) {
                raw.height = navBottom;
                fill.setLayoutParams(raw);
            }
        }
        fill.setBackgroundColor(sheetColor);
        fill.setVisibility(View.VISIBLE);
    }

    private static void applySheetPresentation(View sheet, boolean compactPlayer) {
        Context ctx = sheet.getContext();
        boolean dark = compactPlayer || isDark(ctx);
        if (compactPlayer) {
            sheet.setBackgroundColor(Color.TRANSPARENT);
            sheet.setClipToOutline(false);
        } else {
            int sheetColor = NexaTheme.surfaceElevated(dark);
            sheet.setBackground(NexaTheme.topSheetShape(sheetColor, dp(ctx, 26)));
            sheet.setClipToOutline(true);
        }
        NexaTheme.applyFontRecursive(sheet, ctx, 400);

        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int screenH = ctx.getResources().getDisplayMetrics().heightPixels;
        boolean landscape = screenW > screenH;

        int targetW;
        if (compactPlayer) {
            targetW = landscape
                    ? Math.min(Math.round(screenW * 0.85f), dp(ctx, 410))
                    : ViewGroup.LayoutParams.MATCH_PARENT;
        } else {
            targetW = landscape
                    ? Math.min(Math.round(screenW * 0.72f), dp(ctx, 480))
                    : ViewGroup.LayoutParams.MATCH_PARENT;
        }

        ViewGroup.LayoutParams rawLp = sheet.getLayoutParams();
        if (rawLp != null) {
            rawLp.width = targetW;
            rawLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (rawLp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
                ((androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) rawLp).gravity =
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            } else if (rawLp instanceof FrameLayout.LayoutParams) {
                ((FrameLayout.LayoutParams) rawLp).gravity =
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            }
            sheet.setLayoutParams(rawLp);
        }

        ViewCompat.setOnApplyWindowInsetsListener(sheet, (v, insets) -> {
            int navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), navBottom);
            if (!compactPlayer && v.getParent() instanceof View && ((View) v.getParent()).getParent() instanceof FrameLayout) {
                FrameLayout cont = (FrameLayout) ((View) v.getParent()).getParent();
                updateSheetNavFill(cont, navBottom, NexaTheme.surfaceElevated(dark), !landscape);
            }
            return insets;
        });
        WindowInsetsCompat immediateInsets = ViewCompat.getRootWindowInsets(sheet);
        if (immediateInsets != null) {
            int navBottom = immediateInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            sheet.setPadding(sheet.getPaddingLeft(), sheet.getPaddingTop(), sheet.getPaddingRight(), navBottom);
        }
        ViewCompat.requestApplyInsets(sheet);

        try {
            BottomSheetBehavior<View> behavior = BottomSheetBehavior.from(sheet);
            behavior.setDraggable(true);
            behavior.setHideable(true);
            behavior.setFitToContents(true);
            behavior.setSkipCollapsed(true);
            behavior.setState(BottomSheetBehavior.STATE_EXPANDED);

            if (!compactPlayer && !Boolean.TRUE.equals(sheet.getTag(R.id.sheetHandle))) {
                sheet.setTag(R.id.sheetHandle, Boolean.TRUE);
                behavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
                    @Override
                    public void onStateChanged(@androidx.annotation.NonNull View bottomSheet, int newState) {
                        if (newState == BottomSheetBehavior.STATE_HIDDEN) {
                            View fill = findNavFillForSheet(bottomSheet);
                            if (fill != null) fill.setVisibility(View.GONE);
                        }
                    }

                    @Override
                    public void onSlide(@androidx.annotation.NonNull View bottomSheet, float slideOffset) {
                        View fill = findNavFillForSheet(bottomSheet);
                        if (fill != null) {
                            float clamped = Math.max(0f, Math.min(1f, 1f + slideOffset));
                            fill.setAlpha(clamped);
                        }
                    }
                });
            }
        } catch (Exception ignored) {}
        sheet.requestLayout();
    }

    @Nullable
    private static View findNavFillForSheet(View sheet) {
        if (sheet != null && sheet.getParent() instanceof View && ((View) sheet.getParent()).getParent() instanceof FrameLayout) {
            FrameLayout cont = (FrameLayout) ((View) sheet.getParent()).getParent();
            return cont.findViewWithTag(TAG_NAV_FILL);
        }
        return null;
    }

    static void applyPlainSheetSurface(View root, boolean forceDark) {
        if (root == null) return;
        Context ctx = root.getContext();
        boolean dark = forceDark || isDark(ctx);
        root.setBackground(NexaTheme.topSheetShape(NexaTheme.surfaceElevated(dark), dp(ctx, 26)));
        NexaTheme.applyFontRecursive(root, ctx, 400);
    }

    static void capScrollHeight(View scrollView, float maxScreenFraction) {
        if (scrollView == null) return;
        if (scrollView instanceof MaxHeightScrollView) {
            ((MaxHeightScrollView) scrollView).setMaxHeightFraction(maxScreenFraction);
            return;
        }
        int screenH = scrollView.getResources().getDisplayMetrics().heightPixels;
        int maxH = Math.round(screenH * maxScreenFraction);
        scrollView.post(() -> {
            if (scrollView.getHeight() > maxH) {
                ViewGroup.LayoutParams lp = scrollView.getLayoutParams();
                lp.height = maxH;
                scrollView.setLayoutParams(lp);
            }
        });
    }

    static PopupMenu popupMenu(Context ctx, View anchor) {
        Context themed = new ContextThemeWrapper(ctx, R.style.NexaPopupOverlay);
        return new PopupMenu(themed, anchor);
    }

    static void addSheetRow(Context ctx, LinearLayout parent, BottomSheetDialog bs, int iconRes,
                            String label, @Nullable String valueBadge, boolean danger, Runnable action) {
        addSheetRowInternal(ctx, parent, bs, iconRes, label, valueBadge, danger, false, false, action);
    }

    static void addCompactSheetRow(Context ctx, LinearLayout parent, BottomSheetDialog bs, int iconRes,
                                   String label, @Nullable String valueBadge, boolean danger, Runnable action) {
        addSheetRowInternal(ctx, parent, bs, iconRes, label, valueBadge, danger, true, true, action);
    }

    private static void addSheetRowInternal(Context ctx, LinearLayout parent, BottomSheetDialog bs, int iconRes,
                                            String label, @Nullable String valueBadge, boolean danger,
                                            boolean compact, boolean forceDark, Runnable action) {
        boolean dark = forceDark || isDark(ctx);
        int accent = accent(ctx);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(ctx, compact ? 44 : 50));
        int pH = dp(ctx, compact ? 8 : 8);
        int pV = dp(ctx, compact ? 8 : 10);
        row.setPadding(pH, pV, pH, pV);

        TypedValue tvAttr = new TypedValue();
        ctx.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tvAttr, true);
        row.setBackgroundResource(tvAttr.resourceId);

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(iconRes);
        int iconTint = danger ? 0xFFF43F5E : NexaTheme.inkPrimary(dark);
        iv.setImageTintList(ColorStateList.valueOf(iconTint));
        int iconSize = dp(ctx, compact ? 18 : 19);
        row.addView(iv, new LinearLayout.LayoutParams(iconSize, iconSize));

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(danger ? 0xFFF43F5E : NexaTheme.inkPrimary(dark));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 13f : 14.5f);
        tv.setTypeface(NexaTheme.inter(ctx, 500));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(dp(ctx, compact ? 11 : 12), 0, dp(ctx, 8), 0);
        row.addView(tv, tlp);

        if (valueBadge != null && !valueBadge.isEmpty()) {
            TextView tvVal = new TextView(ctx);
            tvVal.setText(valueBadge);
            tvVal.setTextColor(accent);
            tvVal.setTextSize(TypedValue.COMPLEX_UNIT_SP, compact ? 11.5f : 12.5f);
            tvVal.setTypeface(NexaTheme.inter(ctx, 600));
            row.addView(tvVal);
        }

        row.setOnClickListener(v -> {
            bs.dismiss();
            action.run();
        });
        parent.addView(row);
    }

    static TextView makeSheetActionBtn(Context ctx, String label, boolean bold, int bgColor,
                                       @Nullable View.OnClickListener listener) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(0xFFFFFFFF);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(NexaTheme.inter(ctx, bold ? 700 : 500));
        btn.setGravity(Gravity.CENTER);
        btn.setBackground(NexaTheme.roundedShape(bgColor, dp(ctx, 14)));
        if (listener != null) btn.setOnClickListener(listener);
        return btn;
    }

    static AlertDialog showConfirmPillDialog(
            Activity act,
            @Nullable PrefsManager prefs,
            String title,
            String message,
            String confirmLabel,
            boolean destructiveRed,
            @Nullable Runnable onConfirm) {
        boolean dark = prefs != null ? prefs.isDarkMode() : isDark(act);
        int accent = prefs != null ? prefs.getAccentColor() : accent(act);
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);
        int confirmBg = destructiveRed ? 0xFFF43F5E : accent;
        float pillRadius = dp(act, 21);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 20), dp(act, 20), dp(act, 20), dp(act, 18));

        TextView tvTitle = new TextView(act);
        tvTitle.setText(title);
        tvTitle.setTextColor(inkPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvTitle.setTypeface(NexaTheme.inter(act, 700));
        root.addView(tvTitle);

        TextView tvMsg = new TextView(act);
        tvMsg.setText(message);
        tvMsg.setTextColor(inkSecondary);
        tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvMsg.setTypeface(NexaTheme.inter(act, 400));
        tvMsg.setLineSpacing(dp(act, 2f), 1.22f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(act, 10);
        root.addView(tvMsg, mlp);

        LinearLayout btnRow = new LinearLayout(act);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = dp(act, 20);

        AlertDialog dlg = dialogBuilder(act)
                .setView(root)
                .setCancelable(true)
                .create();

        TextView btnCancel = new TextView(act);
        btnCancel.setId(android.R.id.button2);
        btnCancel.setText("Cancel");
        btnCancel.setTextColor(inkSecondary);
        btnCancel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnCancel.setTypeface(NexaTheme.inter(act, 600));
        btnCancel.setGravity(Gravity.CENTER);
        btnCancel.setSingleLine(true);
        btnCancel.setIncludeFontPadding(false);
        btnCancel.setMinWidth(dp(act, 98));
        btnCancel.setPadding(dp(act, 18), 0, dp(act, 18), 0);
        btnCancel.setBackground(NexaTheme.roundedStrokeShape(
                Color.TRANSPARENT, NexaTheme.borderPopover(dark), dp(act, 1), pillRadius));
        btnCancel.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 42));
        clp.setMarginEnd(dp(act, 10));
        btnRow.addView(btnCancel, clp);

        TextView btnConfirm = new TextView(act);
        btnConfirm.setId(android.R.id.button1);
        btnConfirm.setText(confirmLabel);
        btnConfirm.setTextColor(0xFFFFFFFF);
        btnConfirm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnConfirm.setTypeface(NexaTheme.inter(act, 700));
        btnConfirm.setGravity(Gravity.CENTER);
        btnConfirm.setSingleLine(true);
        btnConfirm.setIncludeFontPadding(false);
        btnConfirm.setMinWidth(dp(act, 98));
        btnConfirm.setPadding(dp(act, 20), 0, dp(act, 20), 0);
        btnConfirm.setBackground(NexaTheme.roundedShape(confirmBg, pillRadius));
        btnConfirm.setOnClickListener(v -> {
            dlg.dismiss();
            if (onConfirm != null) onConfirm.run();
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 42));
        btnRow.addView(btnConfirm, olp);

        root.addView(btnRow, rlp);

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(NexaTheme.roundedShape(NexaTheme.surfaceElevated(dark), dp(act, 24)));
            w.setGravity(Gravity.CENTER);
            w.setDimAmount(0.56f);
            int screenW = act.getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.min(Math.round(screenW * 0.84f), dp(act, 380));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    static AlertDialog showProgressDialog(
            Context ctx,
            @Nullable PrefsManager prefs,
            String title,
            String message) {
        PrefsManager safePrefs = prefs != null ? prefs : new PrefsManager(ctx);
        boolean dark = safePrefs.isDarkMode();
        int accentIdx = safePrefs.getAccentIndex();
        int accentColor = safePrefs.getAccentColor();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(ctx, 20), dp(ctx, 18), dp(ctx, 20), dp(ctx, 18));

        FrameLayout spinnerWrap = new FrameLayout(ctx);
        spinnerWrap.setBackground(NexaTheme.ovalShape(NexaTheme.accentSoft(accentIdx)));
        ProgressBar pb = new ProgressBar(ctx);
        pb.setIndeterminate(true);
        pb.setIndeterminateTintList(ColorStateList.valueOf(accentColor));
        FrameLayout.LayoutParams pblp = new FrameLayout.LayoutParams(dp(ctx, 24), dp(ctx, 24), Gravity.CENTER);
        spinnerWrap.addView(pb, pblp);
        root.addView(spinnerWrap, new LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42)));

        LinearLayout textCol = new LinearLayout(ctx);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tclp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tclp.setMarginStart(dp(ctx, 15));

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(NexaTheme.inkPrimary(dark));
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tvTitle.setTypeface(NexaTheme.inter(ctx, 700));
        tvTitle.setMaxLines(1);
        textCol.addView(tvTitle);

        TextView tvMsg = new TextView(ctx);
        tvMsg.setText(message);
        tvMsg.setTextColor(NexaTheme.inkSecondary(dark));
        tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvMsg.setTypeface(NexaTheme.inter(ctx, 400));
        tvMsg.setLineSpacing(dp(ctx, 2f), 1.18f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(ctx, 3);
        textCol.addView(tvMsg, mlp);

        root.addView(textCol, tclp);

        AlertDialog dlg = dialogBuilder(ctx)
                .setView(root)
                .setCancelable(false)
                .create();
        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            // Borderless card surface matching app theme without any outer stroke
            w.setBackgroundDrawable(NexaTheme.roundedShape(NexaTheme.surfaceElevated(dark), dp(ctx, 24)));
            w.setGravity(Gravity.CENTER);
            w.setDimAmount(0.56f);
            int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.min(Math.round(screenW * 0.84f), dp(ctx, 340));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    static AlertDialog showAllFilesAccessDialog(
            Activity act,
            @Nullable PrefsManager prefs,
            @Nullable Runnable onOpenSettings,
            @Nullable Runnable onNotNow) {
        PrefsManager safePrefs = prefs != null ? prefs : new PrefsManager(act);
        boolean dark = safePrefs.isDarkMode();
        int accentColor = safePrefs.getAccentColor();
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(act, 24), dp(act, 28), dp(act, 24), dp(act, 20));

        ImageView ivFolder = new ImageView(act);
        ivFolder.setImageDrawable(new NexaTheme.FolderPermissionIconDrawable(dark, accentColor));
        ivFolder.setContentDescription("Zynk Player folder access");
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(act, 114), dp(act, 96));
        ilp.bottomMargin = dp(act, 14);
        root.addView(ivFolder, ilp);

        TextView tvMsg = new TextView(act);
        tvMsg.setText("To play video, audio & subtitle, we need access to all files on your device.");
        tvMsg.setTextColor(inkSecondary);
        tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        tvMsg.setTypeface(NexaTheme.inter(act, 500));
        tvMsg.setGravity(Gravity.CENTER);
        tvMsg.setLineSpacing(dp(act, 3f), 1.18f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.bottomMargin = dp(act, 22);
        root.addView(tvMsg, mlp);

        AlertDialog dlg = dialogBuilder(act)
                .setView(root)
                .setCancelable(true)
                .create();
        dlg.setCanceledOnTouchOutside(false);

        final boolean[] handled = {false};

        TextView btnOpen = new TextView(act);
        btnOpen.setId(android.R.id.button1);
        btnOpen.setText("OPEN SETTINGS");
        btnOpen.setTextColor(0xFFFFFFFF);
        btnOpen.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btnOpen.setTypeface(NexaTheme.inter(act, 700));
        btnOpen.setGravity(Gravity.CENTER);
        btnOpen.setSingleLine(true);
        btnOpen.setLetterSpacing(0.03f);
        btnOpen.setMinimumHeight(dp(act, 48));
        btnOpen.setBackground(NexaTheme.roundedShape(accentColor, dp(act, 10)));
        btnOpen.setOnClickListener(v -> {
            handled[0] = true;
            dlg.dismiss();
            if (onOpenSettings != null) onOpenSettings.run();
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
        root.addView(btnOpen, blp);

        TextView btnNotNow = new TextView(act);
        btnNotNow.setId(android.R.id.button2);
        btnNotNow.setText("NOT NOW");
        btnNotNow.setTextColor(accentColor);
        btnNotNow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnNotNow.setTypeface(NexaTheme.inter(act, 700));
        btnNotNow.setGravity(Gravity.CENTER);
        btnNotNow.setSingleLine(true);
        btnNotNow.setLetterSpacing(0.03f);
        btnNotNow.setMinimumHeight(dp(act, 48));
        btnNotNow.setOnClickListener(v -> {
            handled[0] = true;
            dlg.dismiss();
            if (onNotNow != null) onNotNow.run();
        });
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
        nlp.topMargin = dp(act, 8);
        root.addView(btnNotNow, nlp);

        dlg.setOnCancelListener(d -> {
            if (!handled[0]) {
                handled[0] = true;
                if (onNotNow != null) onNotNow.run();
            }
        });

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            // Borderless card surface matching app theme without any outer stroke
            w.setBackgroundDrawable(NexaTheme.roundedShape(NexaTheme.surfaceElevated(dark), dp(act, 24)));
            w.setGravity(Gravity.CENTER);
            w.setDimAmount(0.62f);
            int screenW = act.getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.min(Math.round(screenW * 0.84f), dp(act, 360));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    static AlertDialog showWhyAllFilesDialog(Activity act, @Nullable PrefsManager prefs) {
        PrefsManager safePrefs = prefs != null ? prefs : new PrefsManager(act);
        boolean dark = safePrefs.isDarkMode();
        int accentColor = safePrefs.getAccentColor();
        int inkPrimary = NexaTheme.inkPrimary(dark);
        int inkSecondary = NexaTheme.inkSecondary(dark);

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(act, 22), dp(act, 22), dp(act, 22), dp(act, 18));

        TextView tvTitle = new TextView(act);
        tvTitle.setText("Why Zynk Player needs access");
        tvTitle.setTextColor(inkPrimary);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        tvTitle.setTypeface(NexaTheme.inter(act, 700));
        root.addView(tvTitle);

        TextView tvMsg = new TextView(act);
        tvMsg.setText("Starting with Android 11, system restrictions hide local folders and non-media files from standard video apps.\n\n"
                + "All file access lets Zynk Player:\n"
                + "• Discover all your videos and folders offline\n"
                + "• Automatically load companion subtitle files (.srt, .vtt, .ass, .ssa)\n"
                + "• Rename, move, delete, and lock videos in Private Vault\n\n"
                + "Zynk Player works 100% offline and never uploads your files.");
        tvMsg.setTextColor(inkSecondary);
        tvMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvMsg.setTypeface(NexaTheme.inter(act, 400));
        tvMsg.setLineSpacing(dp(act, 2.5f), 1.2f);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp(act, 12);
        root.addView(tvMsg, mlp);

        AlertDialog dlg = dialogBuilder(act)
                .setView(root)
                .setCancelable(true)
                .create();

        TextView btnOk = new TextView(act);
        btnOk.setId(android.R.id.button1);
        btnOk.setText("GOT IT");
        btnOk.setTextColor(0xFFFFFFFF);
        btnOk.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnOk.setTypeface(NexaTheme.inter(act, 700));
        btnOk.setGravity(Gravity.CENTER);
        btnOk.setMinimumHeight(dp(act, 48));
        btnOk.setBackground(NexaTheme.roundedShape(accentColor, dp(act, 10)));
        btnOk.setOnClickListener(v -> dlg.dismiss());
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48));
        blp.topMargin = dp(act, 18);
        root.addView(btnOk, blp);

        dlg.show();
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(NexaTheme.roundedShape(NexaTheme.surfaceElevated(dark), dp(act, 24)));
            w.setGravity(Gravity.CENTER);
            w.setDimAmount(0.58f);
            int screenW = act.getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.min(Math.round(screenW * 0.84f), dp(act, 360));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    static ColorDrawable transparentDrawable() {
        return new ColorDrawable(Color.TRANSPARENT);
    }
}
