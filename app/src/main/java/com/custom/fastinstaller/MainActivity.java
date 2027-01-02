package com.custom.fastinstaller;

import android.app.Activity;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {

    private static final int REQ_PICK_APK = 1001;
    private static final int REQ_SHIZUKU = 1002;
    private static final String PLAY_STORE_PKG = "com.android.vending";

    private static final String STATE_TAB = "active_tab_index";

    private boolean isDark;
    private int textPrimary;
    private int textSecondary;
    private int accentColor;
    private int accentTextColor;
    private int activeTabIndex = 0;

    private TextView lspBadge;
    private TextView shizukuStatusView;
    private final LinearLayout[] tabWraps = new LinearLayout[3];
    private final ImageView[] tabIcons = new ImageView[3];
    private final TextView[] tabButtons = new TextView[3];
    private final View[] tabContainers = new View[3];

    private LinearLayout recentCard;
    private LinearLayout recentToggleArea;
    private TextView recentCountBadge;
    private ImageView recentChevron;
    private LinearLayout recentListBox;
    private Button recentInstallBatchBtn;
    private Button recentQueueToggleBtn;
    private boolean recentFilesExpanded = false;
    private boolean recentSelectMode = false;
    private final Set<String> selectedRecentPaths = new HashSet<>();
    private final List<File> cachedRecentFiles = new ArrayList<>();
    private boolean expertOptionsExpanded = false;

    private final List<AppEntry> allApps = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private AppSwitchAdapter excludeAdapter;
    private ProgressBar excludeLoading;
    private String excludeQuery = "";
    private int excludeFilterMode = 0; // 0=All, 1=User, 2=System, 3=Excluded
    private WifiReceiverServer wifiServer;
    private Runnable wifiCountdownRunnable;

    private final Shizuku.OnBinderReceivedListener shizukuBinderListener = () -> mainHandler.post(this::refreshShizukuStatus);
    private final Shizuku.OnBinderDeadListener shizukuDeadListener = () -> mainHandler.post(this::refreshShizukuStatus);
    private final Shizuku.OnRequestPermissionResultListener shizukuPermListener = (reqCode, grantResult) ->
            mainHandler.post(this::refreshShizukuStatus);

    private static final class AppEntry {
        final String label;
        final String packageName;
        final Drawable icon;
        final boolean isSystem;

        AppEntry(String label, String packageName, Drawable icon, boolean isSystem) {
            this.label = label;
            this.packageName = packageName;
            this.icon = icon;
            this.isSystem = isSystem;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (savedInstanceState != null) {
            activeTabIndex = Math.max(0, Math.min(2, savedInstanceState.getInt(STATE_TAB, 0)));
        }
        isDark = GlassUi.isDark(this);
        textPrimary = GlassUi.textPrimary(isDark);
        textSecondary = GlassUi.textSecondary(isDark);
        accentColor = GlassUi.accent(this);
        accentTextColor = GlassUi.accentContrast(this);

        GlassUi.applyEdgeToEdge(this);

        buildUi();
        PrefsHelper.initXposedService(this, () -> mainHandler.post(this::refreshLspBadge));
        try {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener);
            Shizuku.addBinderDeadListener(shizukuDeadListener);
            Shizuku.addRequestPermissionResultListener(shizukuPermListener);
        } catch (Throwable ignored) {}
        refreshShizukuStatus();
        loadInstalledApps();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1003);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_TAB, activeTabIndex);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLspBadge();
        refreshShizukuStatus();
        loadRecentFiles();
        if (excludeAdapter != null) excludeAdapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (wifiCountdownRunnable != null) {
            mainHandler.removeCallbacks(wifiCountdownRunnable);
            wifiCountdownRunnable = null;
        }
        try {
            Shizuku.removeBinderReceivedListener(shizukuBinderListener);
            Shizuku.removeBinderDeadListener(shizukuDeadListener);
            Shizuku.removeRequestPermissionResultListener(shizukuPermListener);
        } catch (Throwable ignored) {}
        if (wifiServer != null) {
            wifiServer.stop();
            wifiServer = null;
        }
        executor.shutdownNow();
    }

    private int dp(int v) {
        return GlassUi.dp(this, v);
    }

    private void buildUi() {
        FrameLayout rootFrame = new FrameLayout(this);

        // Layer 1: Blurred ambient light backdrop (extends edge-to-edge behind status & nav bars)
        View backdrop = GlassUi.createAmbientBackdrop(this);
        rootFrame.addView(backdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 2: Main content column
        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setPadding(dp(16), dp(12), dp(16), 0);

        // Compact Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), dp(4), dp(4), dp(12));

        TextView title = new TextView(this);
        title.setText(R.string.app_name);
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        lspBadge = new TextView(this);
        lspBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lspBadge.setTypeface(Typeface.DEFAULT_BOLD);
        lspBadge.setPadding(dp(11), dp(6), dp(11), dp(6));
        lspBadge.setOnClickListener(v -> showDiagnosticsSheet());
        GlassUi.attachSquish(lspBadge);
        header.addView(lspBadge);
        mainCol.addView(header);
        refreshLspBadge();

        // Tab content frame
        FrameLayout contentFrame = new FrameLayout(this);
        tabContainers[0] = buildInstallerTab();
        tabContainers[1] = buildOptionsTab();
        tabContainers[2] = buildSourceTab();

        for (View v : tabContainers) {
            contentFrame.addView(v, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mainCol.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        rootFrame.addView(mainCol, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 3: Floating Liquid Glass Bottom Tab Bar
        LinearLayout floatingNavWrap = new LinearLayout(this);
        floatingNavWrap.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        floatingNavWrap.setPadding(dp(18), 0, dp(18), dp(14));

        rootFrame.setOnApplyWindowInsetsListener((v, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            mainCol.setPadding(dp(16), top + dp(10), dp(16), 0);
            floatingNavWrap.setPadding(dp(18), 0, dp(18), bottom + dp(12));
            return insets;
        });

        LinearLayout tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackground(GlassUi.makeLiquidGlass(this, 28, false, true));
        tabBar.setElevation(dp(16));
        tabBar.setPadding(dp(5), dp(5), dp(5), dp(5));

        String[] tabNames = {getString(R.string.tab_install), getString(R.string.tab_settings), getString(R.string.tab_source)};
        int[] tabIconRes = {R.drawable.ic_tab_install, R.drawable.ic_tab_settings, R.drawable.ic_tab_source};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout wrap = new LinearLayout(this);
            wrap.setOrientation(LinearLayout.VERTICAL);
            wrap.setGravity(Gravity.CENTER);
            wrap.setPadding(dp(6), dp(8), dp(6), dp(8));
            wrap.setContentDescription(tabNames[i]);
            wrap.setFocusable(true);

            ImageView icon = new ImageView(this);
            icon.setImageResource(tabIconRes[i]);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            wrap.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

            TextView tb = new TextView(this);
            tb.setText(tabNames[i]);
            tb.setGravity(Gravity.CENTER);
            tb.setSingleLine(true);
            tb.setEllipsize(TextUtils.TruncateAt.END);
            tb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            tb.setTypeface(Typeface.DEFAULT_BOLD);
            tb.setPadding(0, dp(2), 0, 0);
            tb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            wrap.addView(tb, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            GlassUi.attachSquish(wrap);
            wrap.setOnClickListener(v -> selectTab(idx));
            tabWraps[i] = wrap;
            tabIcons[i] = icon;
            tabButtons[i] = tb;
            tabBar.addView(wrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        floatingNavWrap.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootFrame.addView(floatingNavWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        selectTab(activeTabIndex);
        setContentView(rootFrame);
        GlassUi.applySystemBarsAppearance(this, isDark);
    }

    private void selectTab(int index) {
        activeTabIndex = index;
        for (int i = 0; i < 3; i++) {
            boolean sel = (i == index);
            tabContainers[i].setVisibility(sel ? View.VISIBLE : View.GONE);
            int color = sel ? accentTextColor : textSecondary;
            tabButtons[i].setTextColor(color);
            if (tabIcons[i] != null) tabIcons[i].setColorFilter(color);
            if (tabWraps[i] != null) {
                tabWraps[i].setSelected(sel);
                tabWraps[i].setBackground(sel ? GlassUi.makeTintedGlassPill(this, 22) : null);
            }
        }
    }

    private void refreshLspBadge() {
        if (lspBadge == null) return;
        boolean lsp = PrefsHelper.isLspConnected();
        boolean shizukuOk = false;
        if (!lsp) {
            try {
                shizukuOk = Shizuku.pingBinder()
                        && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable ignored) {}
        }
        String label;
        int col;
        if (lsp) {
            label = getString(R.string.status_lsp_root);
            col = GlassUi.success(isDark);
        } else if (shizukuOk) {
            label = getString(R.string.status_shizuku);
            col = accentColor;
        } else {
            label = getString(R.string.status_offline);
            col = textSecondary;
        }
        lspBadge.setText("● " + label);
        lspBadge.setContentDescription(label + ". " + getString(R.string.diag_title));
        lspBadge.setTextColor(col);
        int bg = GlassUi.withAlpha(col, isDark ? 0x22 : 0x16);
        int stroke = GlassUi.withAlpha(col, isDark ? 0x4E : 0x34);
        lspBadge.setBackground(GlassUi.makeBadgePill(this, bg, stroke, 16));
    }

    // ==================== TAB 1: INSTALLER ====================

    private View buildInstallerTab() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(96));

        // File Picker + Quick Tools Card
        LinearLayout pickCard = makeGlassSection();
        Button pickBtn = new Button(this);
        pickBtn.setText(R.string.main_pick_file);
        pickBtn.setContentDescription(getString(R.string.main_pick_file));
        pickBtn.setAllCaps(false);
        pickBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        pickBtn.setTextColor(accentTextColor);
        pickBtn.setBackground(GlassUi.makeTintedGlassPill(this, 22));
        pickBtn.setStateListAnimator(null);
        GlassUi.attachSquish(pickBtn);
        pickBtn.setOnClickListener(v -> pickPackageFile());
        pickCard.addView(pickBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));

        TextView pickHint = new TextView(this);
        pickHint.setText("APK · APKS · APKM · XAPK · ZIP · RAR · 7z · OBB");
        pickHint.setTextColor(textSecondary);
        pickHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pickHint.setGravity(Gravity.CENTER);
        pickHint.setPadding(0, dp(10), 0, 0);
        pickCard.addView(pickHint);

        LinearLayout quickRow1 = new LinearLayout(this);
        quickRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp1 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp1.topMargin = dp(12);
        quickRow1.addView(makeQuickToolBtn("Wi-Fi", v -> showWifiReceiverDialog()), makeRowWeightLp(0, 4));
        quickRow1.addView(makeQuickToolBtn(getString(R.string.main_tool_backups), v -> showBackupsDialog()), makeRowWeightLp(4, 0));
        pickCard.addView(quickRow1, qLp1);

        LinearLayout quickRow2 = new LinearLayout(this);
        quickRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp2 = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp2.topMargin = dp(8);
        quickRow2.addView(makeQuickToolBtn(getString(R.string.main_tool_history), v -> showHistoryDialog()), makeRowWeightLp(0, 4));
        quickRow2.addView(makeQuickToolBtn(getString(R.string.main_tool_cache), v -> clearInstallerCache()), makeRowWeightLp(4, 0));
        pickCard.addView(quickRow2, qLp2);

        col.addView(pickCard);

        // Recent APKs Card (collapsible + 1-tap install + Queue batch mode)
        recentFilesExpanded = PrefsHelper.isRecentFilesExpanded(this);
        recentCard = makeGlassSection();
        LinearLayout recentHeader = new LinearLayout(this);
        recentHeader.setOrientation(LinearLayout.HORIZONTAL);
        recentHeader.setGravity(Gravity.CENTER_VERTICAL);

        recentToggleArea = new LinearLayout(this);
        recentToggleArea.setOrientation(LinearLayout.HORIZONTAL);
        recentToggleArea.setGravity(Gravity.CENTER_VERTICAL);
        recentToggleArea.setMinimumHeight(dp(32));
        recentToggleArea.setPadding(0, dp(2), dp(8), dp(2));
        recentToggleArea.setClickable(true);
        recentToggleArea.setFocusable(true);
        GlassUi.attachSquish(recentToggleArea);

        TextView recentTitle = new TextView(this);
        recentTitle.setText(getString(R.string.sec_recent_files).toUpperCase(Locale.ROOT));
        recentTitle.setTextColor(accentColor);
        recentTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        recentTitle.setTypeface(Typeface.DEFAULT_BOLD);
        recentTitle.setLetterSpacing(0.06f);
        recentToggleArea.addView(recentTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        recentCountBadge = new TextView(this);
        recentCountBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        recentCountBadge.setTypeface(Typeface.DEFAULT_BOLD);
        recentCountBadge.setGravity(Gravity.CENTER);
        recentCountBadge.setMinWidth(dp(20));
        recentCountBadge.setPadding(dp(6), dp(1), dp(6), dp(1));
        recentCountBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbLp.setMarginStart(dp(8));
        recentToggleArea.addView(recentCountBadge, cbLp);

        recentChevron = new ImageView(this);
        recentChevron.setImageResource(R.drawable.ic_chevron_down);
        recentChevron.setColorFilter(accentColor);
        recentChevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        recentChevron.setRotation(recentFilesExpanded ? 180f : 0f);
        LinearLayout.LayoutParams chLp = new LinearLayout.LayoutParams(dp(18), dp(18));
        chLp.setMarginStart(dp(4));
        recentToggleArea.addView(recentChevron, chLp);

        recentToggleArea.setOnClickListener(v -> {
            recentFilesExpanded = !recentFilesExpanded;
            PrefsHelper.setRecentFilesExpanded(this, recentFilesExpanded);
            if (!recentFilesExpanded) {
                recentSelectMode = false;
                selectedRecentPaths.clear();
            }
            try {
                if (recentCard != null && recentCard.getParent() instanceof ViewGroup) {
                    android.transition.AutoTransition tr = new android.transition.AutoTransition();
                    tr.setDuration(180);
                    android.transition.TransitionManager.beginDelayedTransition(
                            (ViewGroup) recentCard.getParent(), tr);
                }
            } catch (Throwable ignored) {}
            renderRecentFiles(true);
        });
        recentHeader.addView(recentToggleArea, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        recentQueueToggleBtn = new Button(this);
        recentQueueToggleBtn.setText(R.string.btn_select_batch);
        recentQueueToggleBtn.setContentDescription(getString(R.string.btn_select_batch));
        recentQueueToggleBtn.setAllCaps(false);
        recentQueueToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        recentQueueToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        recentQueueToggleBtn.setTextColor(accentColor);
        recentQueueToggleBtn.setBackground(GlassUi.makeClearGlassPill(this, 14));
        recentQueueToggleBtn.setStateListAnimator(null);
        recentQueueToggleBtn.setPadding(dp(10), 0, dp(10), 0);
        recentQueueToggleBtn.setVisibility(View.GONE);
        recentQueueToggleBtn.setOnClickListener(v -> {
            recentSelectMode = !recentSelectMode;
            if (!recentSelectMode) selectedRecentPaths.clear();
            renderRecentFiles();
        });
        recentHeader.addView(recentQueueToggleBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)));
        recentCard.addView(recentHeader);

        recentListBox = new LinearLayout(this);
        recentListBox.setOrientation(LinearLayout.VERTICAL);
        recentListBox.setVisibility(recentFilesExpanded ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams rlLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlLp.topMargin = dp(6);
        recentCard.addView(recentListBox, rlLp);

        recentInstallBatchBtn = new Button(this);
        recentInstallBatchBtn.setAllCaps(false);
        recentInstallBatchBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        recentInstallBatchBtn.setTypeface(Typeface.DEFAULT_BOLD);
        recentInstallBatchBtn.setTextColor(accentTextColor);
        recentInstallBatchBtn.setBackground(GlassUi.makeTintedGlassPill(this, 18));
        recentInstallBatchBtn.setStateListAnimator(null);
        recentInstallBatchBtn.setVisibility(View.GONE);
        GlassUi.attachSquish(recentInstallBatchBtn);
        recentInstallBatchBtn.setOnClickListener(v -> launchSelectedRecentBatch());
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
        rbLp.topMargin = dp(10);
        recentCard.addView(recentInstallBatchBtn, rbLp);
        col.addView(recentCard);
        updateRecentHeaderState(false);
        loadRecentFiles();

        // System & Interception Card
        LinearLayout interceptCard = makeGlassSection();
        addSectionTitle(interceptCard, getString(R.string.sec_intercept));
        Switch interceptSw = makeSwitch(PrefsHelper.isInterceptEnabled(this));
        interceptSw.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setInterceptEnabled(this, checked);
            Toast.makeText(this, checked ? R.string.toast_intercept_on : R.string.toast_intercept_off, Toast.LENGTH_SHORT).show();
        });
        interceptCard.addView(makeSwitchRow(
                getString(R.string.pref_intercept_title),
                getString(R.string.pref_intercept_sub),
                interceptSw));
        interceptCard.addView(makeSeparator());

        Switch instantCommitSw = makeSwitch(PrefsHelper.isInstantCommit(this));
        instantCommitSw.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setInstantCommit(this, checked);
            Toast.makeText(this, checked ? R.string.toast_instant_on : R.string.toast_instant_off, Toast.LENGTH_SHORT).show();
        });
        interceptCard.addView(makeSwitchRow(
                getString(R.string.pref_instant_title),
                getString(R.string.pref_instant_sub),
                instantCommitSw));
        interceptCard.addView(makeSeparator());

        LinearLayout backendRow = new LinearLayout(this);
        backendRow.setOrientation(LinearLayout.VERTICAL);
        backendRow.setPadding(0, dp(8), 0, dp(6));
        TextView backendTitle = new TextView(this);
        backendTitle.setText(R.string.pref_backend_title);
        backendTitle.setTextColor(textPrimary);
        backendTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        backendTitle.setTypeface(Typeface.DEFAULT_BOLD);
        backendRow.addView(backendTitle);
        TextView backendSub = new TextView(this);
        backendSub.setText(formatBackendLabel(PrefsHelper.getInstallBackend(this)));
        backendSub.setTextColor(accentColor);
        backendSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        backendSub.setPadding(0, dp(2), 0, 0);
        backendRow.addView(backendSub);
        backendRow.setOnClickListener(v -> showBackendDialog(backendSub));
        interceptCard.addView(backendRow);
        interceptCard.addView(makeSeparator());

        LinearLayout shizukuRow = new LinearLayout(this);
        shizukuRow.setOrientation(LinearLayout.HORIZONTAL);
        shizukuRow.setGravity(Gravity.CENTER_VERTICAL);
        shizukuRow.setPadding(0, dp(8), 0, dp(4));
        TextView shizukuLabel = new TextView(this);
        shizukuLabel.setText("Shizuku");
        shizukuLabel.setTextColor(textPrimary);
        shizukuLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        shizukuLabel.setTypeface(Typeface.DEFAULT_BOLD);
        shizukuRow.addView(shizukuLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        shizukuStatusView = new TextView(this);
        shizukuStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        shizukuStatusView.setTypeface(Typeface.DEFAULT_BOLD);
        shizukuRow.addView(shizukuStatusView);
        shizukuRow.setOnClickListener(v -> onShizukuRowClicked());
        interceptCard.addView(shizukuRow);
        refreshShizukuStatus();

        col.addView(interceptCard);
        scroll.addView(col);
        return scroll;
    }

    private Button makeQuickToolBtn(String label, View.OnClickListener listener) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setContentDescription(label);
        btn.setAllCaps(false);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        btn.setTypeface(Typeface.DEFAULT_BOLD);
        btn.setTextColor(textPrimary);
        btn.setBackground(GlassUi.makeClearGlassPill(this, 18));
        btn.setStateListAnimator(null);
        GlassUi.attachSquish(btn);
        btn.setOnClickListener(listener);
        return btn;
    }

    private LinearLayout.LayoutParams makeRowWeightLp(int leftDp, int rightDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1f);
        lp.leftMargin = dp(leftDp);
        lp.rightMargin = dp(rightDp);
        return lp;
    }

    // ==================== TAB 2: OPTIONS ====================

    private View buildOptionsTab() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(96));

        SharedPreferences prefs = PrefsHelper.prefs(this);
        int warnColor = GlassUi.warning(isDark);

        // Card 0: Appearance (Theme + Accent)
        LinearLayout appearCard = makeGlassSection();
        addSectionTitle(appearCard, getString(R.string.pref_appearance_title));

        LinearLayout themeSeg = new LinearLayout(this);
        themeSeg.setOrientation(LinearLayout.HORIZONTAL);
        themeSeg.setBackground(GlassUi.makeSubSurface(this, 16));
        themeSeg.setPadding(dp(3), dp(3), dp(3), dp(3));
        String curTheme = PrefsHelper.getThemeMode(this);
        String[] themeKeys = {"obsidian", "oled", "light"};
        int[] themeLabels = {R.string.theme_obsidian, R.string.theme_oled, R.string.theme_light};
        for (int i = 0; i < 3; i++) {
            final String tk = themeKeys[i];
            boolean sel = tk.equals(curTheme);
            TextView seg = new TextView(this);
            seg.setText(themeLabels[i]);
            seg.setGravity(Gravity.CENTER);
            seg.setSingleLine(true);
            seg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            seg.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            seg.setTextColor(sel ? accentTextColor : textSecondary);
            seg.setPadding(dp(6), dp(8), dp(6), dp(8));
            if (sel) {
                seg.setBackground(GlassUi.makeTintedGlassPill(this, 13));
            }
            seg.setContentDescription(getString(themeLabels[i]));
            GlassUi.attachSquish(seg);
            seg.setOnClickListener(v -> {
                if (!tk.equals(PrefsHelper.getThemeMode(this))) {
                    PrefsHelper.setThemeMode(this, tk);
                    recreate();
                }
            });
            themeSeg.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        appearCard.addView(themeSeg);

        LinearLayout accentRow = new LinearLayout(this);
        accentRow.setOrientation(LinearLayout.HORIZONTAL);
        accentRow.setGravity(Gravity.CENTER_VERTICAL);
        accentRow.setPadding(0, dp(12), 0, dp(2));

        TextView accLbl = new TextView(this);
        accLbl.setText(R.string.accent_label);
        accLbl.setTextColor(textSecondary);
        accLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        accentRow.addView(accLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String curAccent = PrefsHelper.getAccentStyle(this);
        String[] accKeys = {"ice", "indigo", "emerald", "dynamic"};
        int[] accLabels = {R.string.accent_ice, R.string.accent_indigo, R.string.accent_emerald, R.string.accent_dynamic};
        int dynPreview = isDark ? 0xFFF59E0B : 0xFFD97706;
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                dynPreview = getColor(isDark ? android.R.color.system_accent1_400 : android.R.color.system_accent1_600);
            } catch (Throwable ignored) {}
        }
        int[] accColors = {
                isDark ? 0xFF5EC8FF : 0xFF0284C7,
                isDark ? 0xFF818CF8 : 0xFF4F46E5,
                isDark ? 0xFF34D399 : 0xFF059669,
                dynPreview
        };
        for (int i = 0; i < accKeys.length; i++) {
            final String ak = accKeys[i];
            boolean sel = ak.equals(curAccent);
            FrameLayout ring = new FrameLayout(this);
            ring.setContentDescription(getString(accLabels[i]));
            ring.setPadding(dp(3), dp(3), dp(3), dp(3));
            if (sel) {
                ring.setBackground(GlassUi.makeBadgePill(this, Color.TRANSPARENT, accColors[i], 18));
            }
            View dot = new View(this);
            dot.setBackground(GlassUi.makeBadgePill(this, accColors[i],
                    isDark ? 0x33FFFFFF : 0x220F172A, 14));
            ring.addView(dot, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            GlassUi.attachSquish(ring);
            ring.setOnClickListener(v -> {
                if (!ak.equals(PrefsHelper.getAccentStyle(this))) {
                    PrefsHelper.setAccentStyle(this, ak);
                    recreate();
                }
            });
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(dp(30), dp(30));
            rLp.leftMargin = dp(8);
            accentRow.addView(ring, rLp);
        }
        appearCard.addView(accentRow);
        col.addView(appearCard);

        // Card 1: Common Options (Google Play spoof lives solely on the Source tab)
        LinearLayout basicCard = makeGlassSection();
        addSectionTitle(basicCard, getString(R.string.sec_options_basic));

        Switch grantSw = makeSwitch(PrefsHelper.isGrantPermissions(this));
        grantSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_GRANT_PERMISSIONS, c).apply());
        basicCard.addView(makeSwitchRow(getString(R.string.pref_grant_title), getString(R.string.pref_grant_sub), grantSw));
        basicCard.addView(makeSeparator());

        Switch delSw = makeSwitch(PrefsHelper.isDeleteAfter(this));
        delSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_DELETE_AFTER, c).apply());
        basicCard.addView(makeSwitchRow(getString(R.string.pref_delete_title), null, delSw));
        basicCard.addView(makeSeparator());

        Switch backupSw = makeSwitch(PrefsHelper.isBackupBeforeUpdate(this));
        backupSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_BACKUP_BEFORE_UPDATE, c).apply());
        basicCard.addView(makeSwitchRow(
                getString(R.string.pref_backup_title),
                getString(R.string.pref_backup_sub),
                backupSw));
        basicCard.addView(makeSeparator());

        Switch batchSw = makeSwitch(PrefsHelper.isBatchArchive(this));
        batchSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_BATCH_ARCHIVE, c).apply());
        basicCard.addView(makeSwitchRow(
                getString(R.string.pref_queue_title),
                getString(R.string.pref_queue_sub),
                batchSw));
        basicCard.addView(makeSeparator());

        Switch hyperosSw = makeSwitch(PrefsHelper.isHyperosFallback(this));
        hyperosSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_HYPEROS_FALLBACK, c).apply());
        basicCard.addView(makeSwitchRow(
                getString(R.string.pref_hyperos_title),
                getString(R.string.pref_hyperos_sub),
                hyperosSw));
        col.addView(basicCard);

        // Card 2: Collapsible Advanced / Expert Options
        LinearLayout expertCard = makeGlassSection();
        TextView expertHeader = new TextView(this);
        expertHeader.setText(getString(expertOptionsExpanded
                ? R.string.sec_options_expert_open
                : R.string.sec_options_expert_closed).toUpperCase(Locale.ROOT));
        expertHeader.setContentDescription(expertHeader.getText());
        expertHeader.setTextColor(warnColor);
        expertHeader.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        expertHeader.setTypeface(Typeface.DEFAULT_BOLD);
        expertHeader.setLetterSpacing(0.06f);
        expertHeader.setPadding(0, dp(2), 0, dp(2));
        expertCard.addView(expertHeader);

        LinearLayout expertBody = new LinearLayout(this);
        expertBody.setOrientation(LinearLayout.VERTICAL);
        expertBody.setVisibility(expertOptionsExpanded ? View.VISIBLE : View.GONE);
        expertBody.setPadding(0, dp(8), 0, 0);

        expertHeader.setOnClickListener(v -> {
            expertOptionsExpanded = !expertOptionsExpanded;
            expertBody.setVisibility(expertOptionsExpanded ? View.VISIBLE : View.GONE);
            String label = getString(expertOptionsExpanded
                    ? R.string.sec_options_expert_open
                    : R.string.sec_options_expert_closed).toUpperCase(Locale.ROOT);
            expertHeader.setText(label);
            expertHeader.setContentDescription(label);
        });

        TextView warnNote = new TextView(this);
        warnNote.setText(R.string.warn_expert_note);
        warnNote.setTextColor(warnColor);
        warnNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        warnNote.setPadding(dp(10), dp(8), dp(10), dp(8));
        warnNote.setBackground(GlassUi.makeBadgePill(
                this, isDark ? 0x22F59E0B : 0x18D97706, isDark ? 0x55F59E0B : 0x44D97706, 12));
        LinearLayout.LayoutParams wnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wnLp.bottomMargin = dp(8);
        expertBody.addView(warnNote, wnLp);

        Switch downgradeSw = makeSwitch(PrefsHelper.isAllowDowngrade(this));
        downgradeSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_ALLOW_DOWNGRADE, c).apply());
        expertBody.addView(makeSwitchRow(getString(R.string.pref_downgrade_title), getString(R.string.pref_downgrade_sub), downgradeSw, warnColor));
        expertBody.addView(makeSeparator());

        Switch testOnlySw = makeSwitch(PrefsHelper.isTestOnly(this));
        testOnlySw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_TEST_ONLY, c).apply());
        expertBody.addView(makeSwitchRow(getString(R.string.pref_test_only_title), getString(R.string.pref_test_only_sub), testOnlySw, warnColor));
        expertBody.addView(makeSeparator());

        Switch dontKillSw = makeSwitch(PrefsHelper.isDontKill(this));
        dontKillSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_DONT_KILL, c).apply());
        expertBody.addView(makeSwitchRow(getString(R.string.pref_dont_kill_title), getString(R.string.pref_dont_kill_sub), dontKillSw));
        expertBody.addView(makeSeparator());

        Switch ownerSw = makeSwitch(PrefsHelper.isUpdateOwnership(this));
        ownerSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_UPDATE_OWNERSHIP, c).apply());
        expertBody.addView(makeSwitchRow(getString(R.string.pref_owner_title), getString(R.string.pref_owner_sub), ownerSw));
        expertBody.addView(makeSeparator());

        LinearLayout dexRow = new LinearLayout(this);
        dexRow.setOrientation(LinearLayout.VERTICAL);
        dexRow.setPadding(0, dp(8), 0, dp(6));
        dexRow.setContentDescription(getString(R.string.pref_dex_title));
        TextView dexTitle = new TextView(this);
        dexTitle.setText(R.string.pref_dex_title);
        dexTitle.setTextColor(textPrimary);
        dexTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dexTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dexRow.addView(dexTitle);
        TextView dexSub = new TextView(this);
        dexSub.setText(formatDexoptLabel(PrefsHelper.getDexoptMode(this)));
        dexSub.setTextColor(accentColor);
        dexSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dexSub.setPadding(0, dp(2), 0, 0);
        dexRow.addView(dexSub);
        dexRow.setOnClickListener(v -> showDexoptModeDialog(dexSub));
        expertBody.addView(dexRow);
        expertBody.addView(makeSeparator());

        LinearLayout userRow = new LinearLayout(this);
        userRow.setOrientation(LinearLayout.VERTICAL);
        userRow.setPadding(0, dp(8), 0, dp(6));
        userRow.setContentDescription(getString(R.string.pref_user_title));
        TextView userTitle = new TextView(this);
        userTitle.setText(R.string.pref_user_title);
        userTitle.setTextColor(textPrimary);
        userTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        userTitle.setTypeface(Typeface.DEFAULT_BOLD);
        userRow.addView(userTitle);
        TextView userSub = new TextView(this);
        userSub.setText(formatUserLabel(PrefsHelper.getInstallUser(this)));
        userSub.setTextColor(accentColor);
        userSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        userSub.setPadding(0, dp(2), 0, 0);
        userRow.addView(userSub);
        userRow.setOnClickListener(v -> showUserProfileDialog(userSub));
        expertBody.addView(userRow);

        expertCard.addView(expertBody);
        col.addView(expertCard);

        LinearLayout aboutCard = makeGlassSection();
        addSectionTitle(aboutCard, getString(R.string.sec_about));
        TextView aboutTitle = new TextView(this);
        String verName = "dev";
        try {
            verName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {}
        aboutTitle.setText(getString(R.string.about_title, verName));
        aboutTitle.setTextColor(textPrimary);
        aboutTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        aboutTitle.setTypeface(Typeface.DEFAULT_BOLD);
        aboutCard.addView(aboutTitle);

        TextView aboutSub = new TextView(this);
        aboutSub.setText(getString(R.string.about_sub, getPackageName()));
        aboutSub.setTextColor(textSecondary);
        aboutSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        aboutSub.setPadding(0, dp(3), 0, 0);
        aboutCard.addView(aboutSub);
        col.addView(aboutCard);

        scroll.addView(col);
        return scroll;
    }

    // ==================== TAB 2: SOURCE SPOOF + BLACKLIST ====================

    private View buildSourceTab() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(0, 0, 0, dp(84));

        LinearLayout toggleCard = makeGlassSection();
        String currentSpoofPkg = PrefsHelper.getSpoofPackage(this);

        TextView spoofSub = new TextView(this);
        spoofSub.setText(getString(R.string.spoof_active_fmt, currentSpoofPkg));
        spoofSub.setTextColor(textSecondary);
        spoofSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        spoofSub.setPadding(0, dp(2), 0, 0);

        Switch spoofGlobal = makeSwitch(PrefsHelper.isSpoofEnabled(this));
        spoofGlobal.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setSpoofEnabled(this, checked);
            Toast.makeText(this, checked ? R.string.toast_spoof_on : R.string.toast_spoof_off, Toast.LENGTH_SHORT).show();
        });

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView headerTitle = new TextView(this);
        headerTitle.setText(R.string.spoof_header);
        headerTitle.setTextColor(textPrimary);
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        headerText.addView(headerTitle);
        headerText.addView(spoofSub);
        headerRow.addView(headerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        headerRow.addView(spoofGlobal);
        headerRow.setOnClickListener(v -> spoofGlobal.setChecked(!spoofGlobal.isChecked()));
        toggleCard.addView(headerRow);

        toggleCard.addView(makeSeparator());

        TextView customLabel = new TextView(this);
        customLabel.setText(R.string.spoof_custom_label);
        customLabel.setTextColor(textSecondary);
        customLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        customLabel.setPadding(0, dp(4), 0, dp(6));
        toggleCard.addView(customLabel);

        EditText pkgInput = new EditText(this);
        pkgInput.setHint(PrefsHelper.DEFAULT_SPOOF_PACKAGE);
        pkgInput.setText(currentSpoofPkg);
        pkgInput.setHintTextColor(textSecondary);
        pkgInput.setTextColor(textPrimary);
        pkgInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pkgInput.setSingleLine(true);
        pkgInput.setBackground(GlassUi.makeSubSurface(this, 12));
        pkgInput.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout inputRow = new LinearLayout(this);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.addView(pkgInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button applyBtn = new Button(this);
        applyBtn.setText(R.string.btn_ok);
        applyBtn.setAllCaps(false);
        applyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        applyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        applyBtn.setTextColor(accentTextColor);
        applyBtn.setBackground(GlassUi.makeTintedGlassPill(this, 12));
        applyBtn.setStateListAnimator(null);
        applyBtn.setPadding(dp(14), 0, dp(14), 0);
        GlassUi.attachSquish(applyBtn);
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        applyLp.leftMargin = dp(8);
        applyBtn.setOnClickListener(v -> {
            String saved = PrefsHelper.sanitizePackageName(pkgInput.getText().toString());
            PrefsHelper.setSpoofPackage(this, saved);
            pkgInput.setText(saved);
            pkgInput.setSelection(saved.length());
            spoofSub.setText(getString(R.string.spoof_active_fmt, saved));
            Toast.makeText(this, getString(R.string.toast_source_fmt, saved), Toast.LENGTH_SHORT).show();
        });
        inputRow.addView(applyBtn, applyLp);
        toggleCard.addView(inputRow);

        HorizontalScrollView presetScroll = new HorizontalScrollView(this);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setPadding(0, dp(8), 0, dp(2));

        String[][] presets = {
                {"Google Play", "com.android.vending"},
                {"RuStore", "ru.vk.store"},
                {"GetApps", "com.xiaomi.market"},
                {"AppGallery", "com.huawei.appmarket"},
                {"Galaxy Store", "com.sec.android.app.samsungapps"},
                {"Aurora", "com.aurora.store"}
        };
        for (String[] p : presets) {
            TextView chip = new TextView(this);
            chip.setText(p[0]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            chip.setTypeface(Typeface.DEFAULT_BOLD);
            chip.setTextColor(textPrimary);
            chip.setBackground(GlassUi.makeClearGlassPill(this, 12));
            chip.setPadding(dp(8), dp(4), dp(8), dp(4));
            GlassUi.attachSquish(chip);
            LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            chipLp.rightMargin = dp(5);
            chip.setOnClickListener(v -> {
                PrefsHelper.setSpoofPackage(this, p[1]);
                pkgInput.setText(p[1]);
                pkgInput.setSelection(p[1].length());
                spoofSub.setText(getString(R.string.spoof_active_fmt, p[1]));
                Toast.makeText(this, getString(R.string.toast_source_fmt, p[0]), Toast.LENGTH_SHORT).show();
            });
            presetRow.addView(chip, chipLp);
        }
        presetScroll.addView(presetRow);
        toggleCard.addView(presetScroll);

        TextView blHint = new TextView(this);
        blHint.setText(R.string.spoof_exclusions_hint);
        blHint.setTextColor(textSecondary);
        blHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        blHint.setPadding(0, dp(8), 0, 0);
        toggleCard.addView(blHint);
        col.addView(toggleCard);

        EditText search = makeSearchBox(getString(R.string.spoof_search_hint));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                excludeQuery = s.toString().trim().toLowerCase(Locale.ROOT);
                if (excludeAdapter != null) excludeAdapter.applyFilter(excludeQuery);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        col.addView(search);

        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, 0, 0, dp(8));
        String[] filterLabels = {getString(R.string.filter_all), getString(R.string.filter_user), getString(R.string.filter_system), getString(R.string.filter_excluded)};
        TextView[] filterChips = new TextView[filterLabels.length];
        for (int i = 0; i < filterLabels.length; i++) {
            final int mode = i;
            TextView fc = new TextView(this);
            fc.setText(filterLabels[i]);
            fc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            fc.setTypeface(Typeface.DEFAULT_BOLD);
            fc.setPadding(dp(10), dp(5), dp(10), dp(5));
            boolean active = (mode == excludeFilterMode);
            fc.setTextColor(active ? Color.WHITE : textSecondary);
            fc.setBackground(active ? GlassUi.makeTintedGlassPill(this, 14) : GlassUi.makeClearGlassPill(this, 14));
            GlassUi.attachSquish(fc);
            LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fLp.rightMargin = dp(6);
            fc.setOnClickListener(v -> {
                excludeFilterMode = mode;
                for (int j = 0; j < filterChips.length; j++) {
                    boolean sel = (j == mode);
                    filterChips[j].setTextColor(sel ? Color.WHITE : textSecondary);
                    filterChips[j].setBackground(sel ? GlassUi.makeTintedGlassPill(this, 14) : GlassUi.makeClearGlassPill(this, 14));
                }
                if (excludeAdapter != null) excludeAdapter.applyFilter(excludeQuery);
            });
            filterChips[i] = fc;
            filterRow.addView(fc, fLp);
        }
        filterScroll.addView(filterRow);
        col.addView(filterScroll);

        LinearLayout listCard = makeContentListCard();
        excludeLoading = new ProgressBar(this);
        listCard.addView(excludeLoading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        excludeAdapter = new AppSwitchAdapter();
        ListView lv = makeAppListView(excludeAdapter);
        listCard.addView(lv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        col.addView(listCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        return col;
    }

    // ==================== UI BUILDERS ====================

    private LinearLayout makeGlassSection() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassUi.makeLiquidGlass(this, 22, false, false));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        card.setLayoutParams(lp);
        return card;
    }

    private LinearLayout makeContentListCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER);
        card.setBackground(GlassUi.makeSubSurface(this, 22));
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        return card;
    }

    private EditText makeSearchBox(String hint) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setHintTextColor(textSecondary);
        et.setTextColor(textPrimary);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        et.setSingleLine(true);
        et.setBackground(GlassUi.makeSubSurface(this, 16));
        et.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        et.setLayoutParams(lp);
        return et;
    }

    private ListView makeAppListView(AppSwitchAdapter adapter) {
        ListView lv = new ListView(this);
        lv.setAdapter(adapter);
        lv.setDivider(null);
        lv.setDividerHeight(0);
        lv.setCacheColorHint(Color.TRANSPARENT);
        lv.setSelector(android.R.color.transparent);
        return lv;
    }

    private void addSectionTitle(LinearLayout parent, String title) {
        TextView tv = new TextView(this);
        tv.setText(title.toUpperCase(Locale.ROOT));
        tv.setTextColor(accentColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setLetterSpacing(0.06f);
        tv.setPadding(0, 0, 0, dp(8));
        parent.addView(tv);
    }

    private Switch makeSwitch(boolean checked) {
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        GlassUi.styleGlassSwitch(this, sw, isDark);
        return sw;
    }

    private View makeSwitchRow(String title, String subtitle, Switch sw) {
        return makeSwitchRow(title, subtitle, sw, textPrimary);
    }

    private View makeSwitchRow(String title, String subtitle, Switch sw, int titleColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        row.setContentDescription(subtitle != null && !subtitle.isEmpty() ? title + ". " + subtitle : title);

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(titleColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        textCol.addView(tv);

        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = new TextView(this);
            sub.setText(subtitle);
            sub.setTextColor(textSecondary);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            sub.setPadding(0, dp(2), 0, 0);
            textCol.addView(sub);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sw.setContentDescription(title);
        LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        swLp.leftMargin = dp(10);
        row.addView(sw, swLp);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        return row;
    }

    private View makeSeparator() {
        View v = new View(this);
        v.setBackgroundColor(isDark ? 0x1FFFFFFF : 0x1A0F172A);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        v.setLayoutParams(lp);
        return v;
    }

    // ==================== ACTIONS & APP LOADING ====================

    private void pickPackageFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/vnd.android.package-archive",
                "application/zip",
                "application/octet-stream"
        });
        startActivityForResult(intent, REQ_PICK_APK);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_APK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            Intent install = new Intent(this, InstallActivity.class);
            install.setAction(Intent.ACTION_VIEW);
            install.setData(uri);
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
        }
    }

    private void clearInstallerCache() {
        File cacheDir = getCacheDir();
        int count = 0;
        if (cacheDir != null && cacheDir.exists()) {
            File[] files = cacheDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    PackageInspector.deleteRecursive(f);
                    count++;
                }
            }
        }
        Toast.makeText(this, getString(R.string.toast_cache_cleared, count), Toast.LENGTH_SHORT).show();
    }

    private String formatUserLabel(String userId) {
        if ("all".equals(userId)) return getString(R.string.profile_all);
        if ("999".equals(userId)) return getString(R.string.profile_clone);
        if ("0".equals(userId) || userId == null || userId.isEmpty()) return getString(R.string.profile_primary);
        return getString(R.string.profile_custom, userId);
    }

    private String formatBackendLabel(String backend) {
        if ("root".equals(backend)) return getString(R.string.backend_root);
        if ("shizuku".equals(backend)) return getString(R.string.backend_shizuku);
        if ("system".equals(backend)) return getString(R.string.backend_system);
        return getString(R.string.backend_auto);
    }

    private void refreshShizukuStatus() {
        if (shizukuStatusView == null) return;
        try {
            if (!Shizuku.pingBinder()) {
                shizukuStatusView.setText(R.string.shizuku_not_running);
                shizukuStatusView.setTextColor(textSecondary);
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                shizukuStatusView.setText(R.string.shizuku_connected);
                shizukuStatusView.setTextColor(GlassUi.success(isDark));
            } else {
                shizukuStatusView.setText(R.string.shizuku_request);
                shizukuStatusView.setTextColor(accentColor);
            }
        } catch (Throwable ignored) {
            shizukuStatusView.setText(R.string.shizuku_unavailable);
            shizukuStatusView.setTextColor(textSecondary);
        }
    }

    private void onShizukuRowClicked() {
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, R.string.toast_shizuku_start, Toast.LENGTH_SHORT).show();
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, R.string.toast_shizuku_ready, Toast.LENGTH_SHORT).show();
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU);
            }
        } catch (Throwable t) {
            Toast.makeText(this, getString(R.string.toast_shizuku_err, t.getMessage()), Toast.LENGTH_SHORT).show();
        }
    }

    private void showBackendDialog(TextView backendSub) {
        String[] labels = {
                getString(R.string.backend_auto),
                getString(R.string.backend_root),
                getString(R.string.backend_shizuku),
                getString(R.string.backend_system)
        };
        String[] values = {"auto", "root", "shizuku", "system"};
        String current = PrefsHelper.getInstallBackend(this);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(GlassUi.makeSubSurface(this, 16));
        list.setPadding(dp(14), dp(6), dp(14), dp(6));

        Dialog[] holder = new Dialog[1];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            if (i > 0) list.addView(makeSeparator());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), 0, dp(11));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            boolean active = values[i].equals(current);
            tv.setTextColor(active ? accentColor : textPrimary);
            tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (active) {
                TextView check = new TextView(this);
                check.setText("✓");
                check.setTextColor(accentColor);
                check.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(check);
            }
            row.setOnClickListener(v -> {
                PrefsHelper.setInstallBackend(this, values[idx]);
                backendSub.setText(formatBackendLabel(values[idx]));
                if (holder[0] != null) holder[0].dismiss();
            });
            list.addView(row);
        }
        holder[0] = createGlassDialog(getString(R.string.pref_backend_title), list, getString(R.string.btn_cancel), null);
        holder[0].show();
    }

    private Dialog createGlassDialog(String title, View bodyView, String cancelLabel, Runnable onCancel) {
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window win = dlg.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            win.setDimAmount(isDark ? 0.56f : 0.36f);
            win.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            if (Build.VERSION.SDK_INT >= 31) {
                win.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.setBlurBehindRadius(36);
                win.setAttributes(lp);
            }
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassUi.makeSheetSurface(this, 28));
        card.setPadding(dp(20), dp(12), dp(20), dp(24));

        // Bottom-sheet drag handle pill
        View handle = new View(this);
        handle.setBackground(GlassUi.makeBadgePill(
                this, isDark ? 0x38FFFFFF : 0x260F172A, Color.TRANSPARENT, 3));
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(dp(40), dp(4));
        hLp.gravity = Gravity.CENTER_HORIZONTAL;
        hLp.bottomMargin = dp(12);
        card.addView(handle, hLp);

        TextView titleView = new TextView(this);
        titleView.setText(title);
        titleView.setTextColor(textPrimary);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setPadding(0, 0, 0, dp(12));
        card.addView(titleView);

        card.addView(bodyView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        Button closeBtn = new Button(this);
        closeBtn.setText(cancelLabel);
        closeBtn.setAllCaps(false);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setTextColor(textPrimary);
        closeBtn.setBackground(GlassUi.makeClearGlassPill(this, 20));
        closeBtn.setStateListAnimator(null);
        GlassUi.attachSquish(closeBtn);
        closeBtn.setOnClickListener(v -> {
            if (onCancel != null) onCancel.run();
            dlg.dismiss();
        });
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        btnLp.topMargin = dp(14);
        card.addView(closeBtn, btnLp);

        dlg.setContentView(card);
        if (win != null) {
            android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
            boolean landscape = dm.widthPixels > dm.heightPixels;
            int w = landscape ? Math.min(dm.widthPixels - dp(32), dp(540)) : ViewGroup.LayoutParams.MATCH_PARENT;
            win.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
            card.setTranslationY(dp(90));
            card.setAlpha(0f);
            dlg.setOnShowListener(d -> card.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(210)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f))
                    .start());
        }
        return dlg;
    }

    private void showDiagnosticsSheet() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(GlassUi.makeSubSurface(this, 16));
        box.setPadding(dp(14), dp(8), dp(14), dp(8));

        boolean lspOk = PrefsHelper.isLspConnected();
        addDiagRow(box, getString(R.string.diag_lsposed),
                getString(lspOk ? R.string.diag_connected : R.string.diag_not_connected),
                lspOk ? GlassUi.success(isDark) : GlassUi.warning(isDark));
        box.addView(makeSeparator());

        String backend = PrefsHelper.getInstallBackend(this);
        addDiagRow(box, getString(R.string.diag_backend), formatBackendLabel(backend), textPrimary);
        box.addView(makeSeparator());

        boolean storageOk = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager();
        addDiagRow(box, getString(R.string.diag_storage),
                getString(storageOk ? R.string.diag_granted : R.string.diag_denied),
                storageOk ? GlassUi.success(isDark) : GlassUi.warning(isDark));
        box.addView(makeSeparator());

        boolean instantOk = PrefsHelper.isInstantCommit(this);
        addDiagRow(box, getString(R.string.diag_instant),
                getString(instantOk ? R.string.diag_enabled : R.string.diag_disabled),
                instantOk ? accentColor : textSecondary);
        box.addView(makeSeparator());

        String spoofPkg = PrefsHelper.getSpoofPackage(this);
        addDiagRow(box, getString(R.string.diag_spoof),
                PrefsHelper.isSpoofEnabled(this) ? spoofPkg : getString(R.string.diag_disabled),
                textPrimary);
        box.addView(makeSeparator());

        String verLabel = "—";
        try {
            android.content.pm.PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            long code = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
            verLabel = "v" + pi.versionName + " (" + code + ")";
        } catch (Throwable ignored) {}
        addDiagRow(box, getString(R.string.diag_version), verLabel, textSecondary);

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.addView(box);

        Dialog[] holder = new Dialog[1];
        if (Build.VERSION.SDK_INT >= 30 && !storageOk) {
            Button grantBtn = new Button(this);
            grantBtn.setText(R.string.btn_grant_storage);
            grantBtn.setAllCaps(false);
            grantBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            grantBtn.setTypeface(Typeface.DEFAULT_BOLD);
            grantBtn.setTextColor(accentTextColor);
            grantBtn.setBackground(GlassUi.makeTintedGlassPill(this, 18));
            grantBtn.setStateListAnimator(null);
            GlassUi.attachSquish(grantBtn);
            grantBtn.setOnClickListener(v -> {
                if (holder[0] != null) holder[0].dismiss();
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (Throwable ignored) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    } catch (Throwable ignored2) {}
                }
            });
            LinearLayout.LayoutParams gLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
            gLp.topMargin = dp(10);
            outer.addView(grantBtn, gLp);
        }

        holder[0] = createGlassDialog(getString(R.string.diag_title), outer, getString(R.string.btn_close), null);
        holder[0].show();
    }

    private void addDiagRow(LinearLayout parent, String label, String value, int valueColor) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        TextView k = new TextView(this);
        k.setText(label);
        k.setTextColor(textSecondary);
        k.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        row.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(valueColor);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        v.setPadding(dp(10), 0, 0, 0);
        GlassUi.applyTnum(v);
        row.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        parent.addView(row);
    }

    private void showUserProfileDialog(TextView userSub) {
        executor.execute(() -> {
            java.util.List<String> labelList = new java.util.ArrayList<>();
            java.util.List<String> valueList = new java.util.ArrayList<>();
            labelList.add(getString(R.string.profile_primary));
            valueList.add("0");
            labelList.add(getString(R.string.profile_clone));
            valueList.add("999");

            try {
                Process p = Runtime.getRuntime().exec(new String[]{"su", "-c", "pm list users 2>/dev/null"});
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String ln;
                while ((ln = br.readLine()) != null) sb.append(ln).append('\n');
                p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
                for (String[] u : InstallErrorHelper.parseUsers(sb.toString())) {
                    if (!valueList.contains(u[0])) {
                        labelList.add(u[1] + " (user " + u[0] + ")");
                        valueList.add(u[0]);
                    }
                }
            } catch (Throwable ignored) {}

            labelList.add(getString(R.string.profile_all));
            valueList.add("all");

            String[] labels = labelList.toArray(new String[0]);
            String[] values = valueList.toArray(new String[0]);

            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                String current = PrefsHelper.getInstallUser(this);

                LinearLayout list = new LinearLayout(this);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setBackground(GlassUi.makeSubSurface(this, 16));
                list.setPadding(dp(14), dp(6), dp(14), dp(6));

                Dialog[] holder = new Dialog[1];
                for (int i = 0; i < labels.length; i++) {
                    final int idx = i;
                    if (i > 0) list.addView(makeSeparator());
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(11), 0, dp(11));

                    TextView tv = new TextView(this);
                    tv.setText(labels[i]);
                    boolean active = values[i].equals(current);
                    tv.setTextColor(active ? accentColor : textPrimary);
                    tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                    row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    if (active) {
                        TextView check = new TextView(this);
                        check.setText("✓");
                        check.setTextColor(accentColor);
                        check.setTypeface(Typeface.DEFAULT_BOLD);
                        row.addView(check);
                    }
                    row.setOnClickListener(v -> {
                        PrefsHelper.setInstallUser(this, values[idx]);
                        userSub.setText(formatUserLabel(values[idx]));
                        if (holder[0] != null) holder[0].dismiss();
                    });
                    list.addView(row);
                }

                holder[0] = createGlassDialog(getString(R.string.dlg_profile_title), list, getString(R.string.btn_cancel), null);
                holder[0].show();
            });
        });
    }

    private String formatDexoptLabel(String mode) {
        if ("verify".equals(mode)) return getString(R.string.dex_verify);
        if ("speed-profile".equals(mode)) return getString(R.string.dex_speed_profile);
        if ("speed".equals(mode)) return getString(R.string.dex_speed);
        if ("everything".equals(mode)) return getString(R.string.dex_everything);
        return getString(R.string.dex_off);
    }

    private void showDexoptModeDialog(TextView dexSub) {
        String[] labels = {
                getString(R.string.dex_off_default),
                getString(R.string.dex_verify),
                getString(R.string.dex_speed_profile),
                getString(R.string.dex_speed),
                getString(R.string.dex_everything)
        };
        String[] values = {"off", "verify", "speed-profile", "speed", "everything"};
        String current = PrefsHelper.getDexoptMode(this);

        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(GlassUi.makeSubSurface(this, 16));
        list.setPadding(dp(14), dp(6), dp(14), dp(6));

        Dialog[] holder = new Dialog[1];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            if (i > 0) list.addView(makeSeparator());
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(11), 0, dp(11));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            boolean active = values[i].equals(current);
            tv.setTextColor(active ? accentColor : textPrimary);
            tv.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (active) {
                TextView check = new TextView(this);
                check.setText("✓");
                check.setTextColor(accentColor);
                check.setTypeface(Typeface.DEFAULT_BOLD);
                row.addView(check);
            }
            row.setOnClickListener(v -> {
                PrefsHelper.setDexoptMode(this, values[idx]);
                dexSub.setText(formatDexoptLabel(values[idx]));
                if (holder[0] != null) holder[0].dismiss();
            });
            list.addView(row);
        }

        holder[0] = createGlassDialog(getString(R.string.pref_dex_title), list, getString(R.string.btn_cancel), null);
        holder[0].show();
    }

    private void loadRecentFiles() {
        if (recentListBox == null) return;
        executor.execute(() -> {
            List<File> found = QuickRecentActivity.findRecentInstallables(MainActivity.this, 6);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                cachedRecentFiles.clear();
                cachedRecentFiles.addAll(found);
                Set<String> existing = new HashSet<>();
                for (File f : found) existing.add(f.getAbsolutePath());
                selectedRecentPaths.retainAll(existing);
                renderRecentFiles();
            });
        });
    }

    private void updateRecentHeaderState(boolean animate) {
        int count = cachedRecentFiles.size();
        boolean needsStoragePerm = Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager();
        if (recentCountBadge != null) {
            if (count > 0) {
                recentCountBadge.setText(String.valueOf(count));
                recentCountBadge.setTextColor(accentColor);
                recentCountBadge.setBackground(GlassUi.makeBadgePill(
                        this,
                        (accentColor & 0x00FFFFFF) | (isDark ? 0x22000000 : 0x18000000),
                        (accentColor & 0x00FFFFFF) | (isDark ? 0x55000000 : 0x44000000),
                        10));
                recentCountBadge.setVisibility(View.VISIBLE);
            } else if (needsStoragePerm) {
                recentCountBadge.setText("!");
                recentCountBadge.setTextColor(isDark ? Color.parseColor("#FBBF24") : Color.parseColor("#B45309"));
                recentCountBadge.setBackground(GlassUi.makeBadgePill(
                        this, isDark ? 0x22F59E0B : 0x18D97706, isDark ? 0x55F59E0B : 0x44D97706, 10));
                recentCountBadge.setVisibility(View.VISIBLE);
            } else {
                recentCountBadge.setVisibility(View.GONE);
            }
        }
        if (recentChevron != null) {
            float target = recentFilesExpanded ? 180f : 0f;
            if (animate) {
                recentChevron.animate().rotation(target).setDuration(180).start();
            } else {
                recentChevron.animate().cancel();
                recentChevron.setRotation(target);
            }
        }
        if (recentToggleArea != null) {
            String desc = getString(R.string.sec_recent_files) + (count > 0 ? " (" + count + ")" : "");
            recentToggleArea.setContentDescription(desc);
        }
    }

    private void renderRecentFiles() {
        renderRecentFiles(false);
    }

    private void renderRecentFiles(boolean animateHeader) {
        if (recentListBox == null) return;
        updateRecentHeaderState(animateHeader);

        if (!recentFilesExpanded) {
            recentListBox.setVisibility(View.GONE);
            if (recentQueueToggleBtn != null) recentQueueToggleBtn.setVisibility(View.GONE);
            if (recentInstallBatchBtn != null) recentInstallBatchBtn.setVisibility(View.GONE);
            return;
        }

        recentListBox.setVisibility(View.VISIBLE);
        recentListBox.removeAllViews();

        if (recentQueueToggleBtn != null) {
            recentQueueToggleBtn.setTextColor(recentSelectMode ? Color.WHITE : accentColor);
            recentQueueToggleBtn.setBackground(recentSelectMode
                    ? GlassUi.makeTintedGlassPill(this, 14)
                    : GlassUi.makeClearGlassPill(this, 14));
            recentQueueToggleBtn.setVisibility(cachedRecentFiles.isEmpty() ? View.GONE : View.VISIBLE);
        }

        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            LinearLayout permBox = new LinearLayout(this);
            permBox.setOrientation(LinearLayout.VERTICAL);
            permBox.setBackground(GlassUi.makeBadgePill(
                    this, isDark ? 0x22F59E0B : 0x18D97706, isDark ? 0x55F59E0B : 0x44D97706, 12));
            permBox.setPadding(dp(10), dp(8), dp(10), dp(8));

            TextView hint = new TextView(this);
            hint.setText(R.string.recent_storage_hint);
            hint.setTextColor(isDark ? Color.parseColor("#FBBF24") : Color.parseColor("#B45309"));
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            permBox.addView(hint);

            Button grantBtn = new Button(this);
            grantBtn.setText(R.string.btn_grant_storage);
            grantBtn.setContentDescription(getString(R.string.btn_grant_storage));
            grantBtn.setAllCaps(false);
            grantBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            grantBtn.setTypeface(Typeface.DEFAULT_BOLD);
            grantBtn.setTextColor(accentTextColor);
            grantBtn.setBackground(GlassUi.makeTintedGlassPill(this, 14));
            grantBtn.setStateListAnimator(null);
            grantBtn.setOnClickListener(v -> {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                } catch (Throwable ignored) {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    } catch (Throwable ignored2) {}
                }
            });
            LinearLayout.LayoutParams gbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
            gbLp.topMargin = dp(6);
            grantBtn.setPadding(dp(12), 0, dp(12), 0);
            permBox.addView(grantBtn, gbLp);

            LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbLp.bottomMargin = dp(6);
            recentListBox.addView(permBox, pbLp);
        }

        if (cachedRecentFiles.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.recent_empty);
            empty.setTextColor(textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            empty.setPadding(0, dp(4), 0, dp(2));
            recentListBox.addView(empty);
            if (recentInstallBatchBtn != null) recentInstallBatchBtn.setVisibility(View.GONE);
            return;
        }

        for (int i = 0; i < cachedRecentFiles.size(); i++) {
            final File f = cachedRecentFiles.get(i);
            final String path = f.getAbsolutePath();
            if (i > 0) recentListBox.addView(makeSeparator());

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(7), 0, dp(7));
            String folder = f.getParentFile() != null ? f.getParentFile().getName() : "";
            String meta = formatFileSize(f.length()) + (folder.isEmpty() ? "" : "  •  " + folder);
            row.setContentDescription(f.getName() + ", " + meta);

            if (recentSelectMode) {
                CheckBox cb = new CheckBox(this);
                cb.setChecked(selectedRecentPaths.contains(path));
                cb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                cb.setOnCheckedChangeListener((b, checked) -> {
                    if (checked) selectedRecentPaths.add(path);
                    else selectedRecentPaths.remove(path);
                    updateRecentBatchButton();
                });
                row.addView(cb, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }

            LinearLayout info = new LinearLayout(this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView name = new TextView(this);
            name.setText(f.getName());
            name.setTextColor(textPrimary);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            info.addView(name);

            TextView sub = new TextView(this);
            sub.setText(meta);
            sub.setTextColor(textSecondary);
            sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            sub.setPadding(0, dp(1), 0, 0);
            info.addView(sub);

            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            if (!recentSelectMode) {
                TextView arrow = new TextView(this);
                arrow.setText("›");
                arrow.setTextColor(accentColor);
                arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
                arrow.setPadding(dp(8), 0, dp(2), 0);
                arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(arrow);
            }

            row.setOnClickListener(v -> {
                if (recentSelectMode) {
                    if (selectedRecentPaths.contains(path)) selectedRecentPaths.remove(path);
                    else selectedRecentPaths.add(path);
                    renderRecentFiles();
                } else {
                    Intent install = new Intent(MainActivity.this, InstallActivity.class);
                    install.setAction(Intent.ACTION_VIEW);
                    install.setData(Uri.fromFile(f));
                    startActivity(install);
                }
            });
            recentListBox.addView(row);
        }
        updateRecentBatchButton();
    }

    private void updateRecentBatchButton() {
        if (recentInstallBatchBtn == null) return;
        int count = selectedRecentPaths.size();
        if (recentSelectMode && count > 0) {
            recentInstallBatchBtn.setVisibility(View.VISIBLE);
            recentInstallBatchBtn.setText(getString(R.string.btn_install_selected, count));
            recentInstallBatchBtn.setContentDescription(recentInstallBatchBtn.getText());
        } else {
            recentInstallBatchBtn.setVisibility(View.GONE);
        }
    }

    private void launchSelectedRecentBatch() {
        ArrayList<Uri> uris = new ArrayList<>();
        for (File f : cachedRecentFiles) {
            if (selectedRecentPaths.contains(f.getAbsolutePath()) && f.exists()) {
                uris.add(Uri.fromFile(f));
            }
        }
        if (uris.isEmpty()) return;
        Intent install = new Intent(this, InstallActivity.class);
        if (uris.size() == 1) {
            install.setAction(Intent.ACTION_VIEW);
            install.setData(uris.get(0));
        } else {
            install.setAction(Intent.ACTION_SEND_MULTIPLE);
            install.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        }
        recentSelectMode = false;
        selectedRecentPaths.clear();
        renderRecentFiles();
        startActivity(install);
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024 * 1024) {
            return getString(R.string.unit_kb, bytes / 1024.0);
        }
        return getString(R.string.unit_mb, bytes / (1024.0 * 1024.0));
    }

    private void showHistoryDialog() {
        JSONArray hist = PrefsHelper.getInstallHistory(this);
        if (hist.length() == 0) {
            Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show();
            return;
        }

        int okCount = 0;
        int errCount = 0;
        for (int i = 0; i < hist.length(); i++) {
            JSONObject obj = hist.optJSONObject(i);
            if (obj == null) continue;
            if (obj.optBoolean("ok", false)) okCount++; else errCount++;
        }

        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frLp.bottomMargin = dp(10);

        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setBackground(GlassUi.makeSubSurface(this, 16));
        list.setPadding(dp(12), dp(6), dp(12), dp(6));

        SimpleDateFormat sdf = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault());
        PackageManager pm = getPackageManager();
        Dialog[] holder = new Dialog[1];
        TextView[] filterPills = new TextView[3];
        String[] filterLabels = {
                getString(R.string.hist_filter_all, okCount + errCount),
                getString(R.string.hist_filter_ok, okCount),
                getString(R.string.hist_filter_err, errCount)
        };
        final int[] activeFilter = {0};

        Runnable render = () -> {
            for (int f = 0; f < 3; f++) {
                boolean sel = (f == activeFilter[0]);
                filterPills[f].setTextColor(sel ? accentTextColor : textSecondary);
                filterPills[f].setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                filterPills[f].setBackground(sel
                        ? GlassUi.makeTintedGlassPill(this, 14)
                        : GlassUi.makeClearGlassPill(this, 14));
            }
            list.removeAllViews();
            int shown = 0;
            for (int i = 0; i < hist.length(); i++) {
                JSONObject obj = hist.optJSONObject(i);
                if (obj == null) continue;
                boolean ok = obj.optBoolean("ok", false);
                if (activeFilter[0] == 1 && !ok) continue;
                if (activeFilter[0] == 2 && ok) continue;
                if (shown > 0) list.addView(makeSeparator());
                shown++;

                String pkg = obj.optString("pkg", "");
                String label = obj.optString("label", "");
                String ver = obj.optString("ver", "");
                String backend = obj.optString("backend", "");
                long ts = obj.optLong("ts", 0L);

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(8), 0, dp(8));

                TextView badge = new TextView(this);
                badge.setText(ok ? "✓" : "✕");
                badge.setTextColor(ok ? GlassUi.success(isDark) : GlassUi.danger(isDark));
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(0, 0, dp(8), 0);
                badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                row.addView(badge);

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);
                TextView titleTv = new TextView(this);
                titleTv.setText(label.isEmpty() ? pkg : label);
                titleTv.setTextColor(textPrimary);
                titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                titleTv.setTypeface(Typeface.DEFAULT_BOLD);
                titleTv.setSingleLine(true);
                titleTv.setEllipsize(TextUtils.TruncateAt.END);
                info.addView(titleTv);

                StringBuilder meta = new StringBuilder();
                if (!ver.isEmpty()) meta.append("v").append(ver);
                if (!backend.isEmpty()) {
                    if (meta.length() > 0) meta.append(" • ");
                    meta.append(backend);
                }
                if (ts > 0) {
                    if (meta.length() > 0) meta.append(" • ");
                    meta.append(sdf.format(new Date(ts)));
                }
                TextView metaTv = new TextView(this);
                metaTv.setText(meta.toString());
                metaTv.setTextColor(textSecondary);
                metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                GlassUi.applyTnum(metaTv);
                info.addView(metaTv);

                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Intent launch = (!pkg.isEmpty() && ok) ? pm.getLaunchIntentForPackage(pkg) : null;
                if (launch != null) {
                    Button openBtn = new Button(this);
                    openBtn.setText(R.string.btn_open);
                    openBtn.setContentDescription(getString(R.string.btn_open) + " " + titleTv.getText());
                    openBtn.setAllCaps(false);
                    openBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    openBtn.setTypeface(Typeface.DEFAULT_BOLD);
                    openBtn.setTextColor(accentTextColor);
                    openBtn.setBackground(GlassUi.makeTintedGlassPill(this, 14));
                    openBtn.setStateListAnimator(null);
                    openBtn.setPadding(dp(10), 0, dp(10), 0);
                    openBtn.setOnClickListener(v -> {
                        if (holder[0] != null) holder[0].dismiss();
                        startActivity(launch);
                    });
                    row.addView(openBtn, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, dp(30)));
                }
                list.addView(row);
            }
            if (shown == 0) {
                TextView emptyTv = new TextView(this);
                emptyTv.setText(R.string.history_empty);
                emptyTv.setTextColor(textSecondary);
                emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                emptyTv.setGravity(Gravity.CENTER);
                emptyTv.setPadding(dp(12), dp(22), dp(12), dp(22));
                list.addView(emptyTv);
            }
        };

        for (int f = 0; f < 3; f++) {
            final int mode = f;
            TextView pill = new TextView(this);
            pill.setText(filterLabels[f]);
            pill.setContentDescription(filterLabels[f]);
            pill.setGravity(Gravity.CENTER);
            pill.setSingleLine(true);
            pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            pill.setPadding(dp(10), dp(7), dp(10), dp(7));
            GlassUi.applyTnum(pill);
            GlassUi.attachSquish(pill);
            pill.setOnClickListener(v -> {
                activeFilter[0] = mode;
                render.run();
            });
            filterPills[f] = pill;
            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (f > 0) pLp.leftMargin = dp(6);
            filterRow.addView(pill, pLp);
        }
        outer.addView(filterRow, frLp);
        render.run();

        sv.addView(list);
        int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);
        outer.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, maxH));

        Button clearBtn = new Button(this);
        clearBtn.setText(R.string.btn_clear);
        clearBtn.setContentDescription(getString(R.string.btn_clear));
        clearBtn.setAllCaps(false);
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearBtn.setTypeface(Typeface.DEFAULT_BOLD);
        clearBtn.setTextColor(GlassUi.danger(isDark));
        clearBtn.setBackground(GlassUi.makeClearGlassPill(this, 16));
        clearBtn.setStateListAnimator(null);
        clearBtn.setOnClickListener(v -> {
            PrefsHelper.clearInstallHistory(this);
            if (holder[0] != null) holder[0].dismiss();
            Toast.makeText(this, R.string.history_empty, Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(38));
        clrLp.topMargin = dp(8);
        outer.addView(clearBtn, clrLp);

        holder[0] = createGlassDialog(getString(R.string.history_title), outer, getString(R.string.btn_close), null);
        holder[0].show();
    }

    private void showWifiReceiverDialog() {
        if (wifiServer != null) {
            wifiServer.stop();
            wifiServer = null;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(GlassUi.makeSubSurface(this, 16));
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        FrameLayout qrWrap = new FrameLayout(this);
        qrWrap.setBackground(GlassUi.makeBadgePill(this, Color.WHITE, 0x22000000, 14));
        qrWrap.setPadding(dp(10), dp(10), dp(10), dp(10));
        qrWrap.setVisibility(View.GONE);
        ImageView qrView = new ImageView(this);
        qrView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        qrView.setContentDescription(getString(R.string.wifi_dialog_title));
        qrWrap.addView(qrView, new FrameLayout.LayoutParams(dp(196), dp(196)));
        LinearLayout.LayoutParams qrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrLp.bottomMargin = dp(10);
        box.addView(qrWrap, qrLp);

        TextView urlView = new TextView(this);
        urlView.setText(R.string.wifi_starting);
        urlView.setTextColor(accentColor);
        urlView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        urlView.setTypeface(Typeface.DEFAULT_BOLD);
        urlView.setGravity(Gravity.CENTER);
        urlView.setPadding(0, dp(2), 0, dp(4));
        box.addView(urlView);

        TextView pinView = new TextView(this);
        pinView.setTextColor(textPrimary);
        pinView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        pinView.setTypeface(Typeface.DEFAULT_BOLD);
        pinView.setGravity(Gravity.CENTER);
        pinView.setVisibility(View.GONE);
        pinView.setPadding(0, 0, 0, dp(6));
        GlassUi.applyTnum(pinView);
        box.addView(pinView);

        TextView statusView = new TextView(this);
        statusView.setText(R.string.wifi_hint);
        statusView.setTextColor(textSecondary);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setGravity(Gravity.CENTER);
        box.addView(statusView);

        final String[] fullUrlHolder = new String[1];
        Button copyBtn = new Button(this);
        copyBtn.setText(R.string.wifi_copy_url);
        copyBtn.setContentDescription(getString(R.string.wifi_copy_url));
        copyBtn.setAllCaps(false);
        copyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        copyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        copyBtn.setTextColor(accentColor);
        copyBtn.setBackground(GlassUi.makeClearGlassPill(this, 16));
        copyBtn.setStateListAnimator(null);
        copyBtn.setVisibility(View.GONE);
        copyBtn.setPadding(dp(14), 0, dp(14), 0);
        copyBtn.setOnClickListener(v -> {
            if (fullUrlHolder[0] == null) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("FastInstaller Wi-Fi URL", fullUrlHolder[0]));
                Toast.makeText(this, R.string.toast_url_copied, Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams cpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        cpLp.topMargin = dp(10);
        box.addView(copyBtn, cpLp);

        if (wifiCountdownRunnable != null) {
            mainHandler.removeCallbacks(wifiCountdownRunnable);
            wifiCountdownRunnable = null;
        }
        Runnable stopTimer = () -> {
            if (wifiCountdownRunnable != null) {
                mainHandler.removeCallbacks(wifiCountdownRunnable);
                wifiCountdownRunnable = null;
            }
        };

        Dialog dlg = createGlassDialog(getString(R.string.wifi_dialog_title), box, getString(R.string.btn_stop), () -> {
            stopTimer.run();
            if (wifiServer != null) {
                wifiServer.stop();
                wifiServer = null;
            }
        });
        dlg.setOnDismissListener(d -> {
            stopTimer.run();
            if (wifiServer != null) {
                wifiServer.stop();
                wifiServer = null;
            }
        });
        dlg.show();

        wifiServer = new WifiReceiverServer(this, new WifiReceiverServer.Listener() {
            @Override
            public void onStatus(String status) {
                mainHandler.post(() -> statusView.setText(status));
            }

            @Override
            public void onFileReceived(File file) {
                mainHandler.post(() -> {
                    stopTimer.run();
                    if (dlg.isShowing()) dlg.dismiss();
                    Intent install = new Intent(MainActivity.this, InstallActivity.class);
                    install.setAction(Intent.ACTION_VIEW);
                    install.setData(Uri.fromFile(file));
                    startActivity(install);
                });
            }
        });
        executor.execute(() -> {
            try {
                int port = wifiServer.start();
                String ip = WifiReceiverServer.getLocalWifiIp();
                String token = wifiServer.getToken();
                String baseUrl = "http://" + ip + ":" + port;
                String fullUrl = baseUrl + "/?t=" + token;
                Bitmap qr = QrCode.renderBitmap(fullUrl, dp(196));
                long endMs = android.os.SystemClock.elapsedRealtime() + 600_000L;
                mainHandler.post(() -> {
                    if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                    fullUrlHolder[0] = fullUrl;
                    urlView.setText(baseUrl);
                    pinView.setVisibility(View.VISIBLE);
                    copyBtn.setVisibility(View.VISIBLE);
                    if (qr != null) {
                        qrView.setImageBitmap(qr);
                        qrWrap.setVisibility(View.VISIBLE);
                    }
                    stopTimer.run();
                    wifiCountdownRunnable = new Runnable() {
                        @Override
                        public void run() {
                            if (!dlg.isShowing() || isFinishing() || isDestroyed()) return;
                            long remSec = Math.max(0L, (endMs - android.os.SystemClock.elapsedRealtime()) / 1000L);
                            String mmss = String.format(Locale.US, "%02d:%02d", remSec / 60L, remSec % 60L);
                            pinView.setText(getString(R.string.wifi_pin_timer_fmt,
                                    token, getString(R.string.wifi_countdown_fmt, mmss)));
                            if (remSec > 0L) {
                                mainHandler.postDelayed(this, 1000L);
                            }
                        }
                    };
                    wifiCountdownRunnable.run();
                    statusView.setText(R.string.wifi_waiting);
                });
            } catch (Throwable t) {
                mainHandler.post(() -> statusView.setText(getString(R.string.err_prefix, t.getMessage())));
            }
        });
    }

    private void showBackupsDialog() {
        File backupDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FastInstaller_Backups");
        executor.execute(() -> {
            List<File> backups = new ArrayList<>();
            File[] direct = backupDir.listFiles((dir, name) -> {
                String l = name.toLowerCase(Locale.ROOT);
                return l.endsWith(".apk") || l.endsWith(".apks");
            });
            if (direct != null) {
                Collections.addAll(backups, direct);
            } else {
                try {
                    Process p = new ProcessBuilder("su", "-c", "ls -1 \"" + backupDir.getAbsolutePath() + "\" 2>/dev/null").start();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            String l = line.trim().toLowerCase(Locale.ROOT);
                            if (l.endsWith(".apk") || l.endsWith(".apks")) {
                                backups.add(new File(backupDir, line.trim()));
                            }
                        }
                    }
                    p.waitFor();
                } catch (Throwable ignored) {}
            }
            Collections.sort(backups, (a, b) -> b.getName().compareToIgnoreCase(a.getName()));

            mainHandler.post(() -> {
                if (backups.isEmpty()) {
                    Toast.makeText(this, R.string.toast_no_backups, Toast.LENGTH_SHORT).show();
                    return;
                }
                ScrollView sv = new ScrollView(this);
                LinearLayout list = new LinearLayout(this);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setBackground(GlassUi.makeSubSurface(this, 16));
                list.setPadding(dp(12), dp(6), dp(12), dp(6));

                Dialog[] holder = new Dialog[1];
                for (int i = 0; i < backups.size(); i++) {
                    final File chosen = backups.get(i);
                    if (i > 0) list.addView(makeSeparator());

                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(0, dp(8), 0, dp(8));

                    LinearLayout info = new LinearLayout(this);
                    info.setOrientation(LinearLayout.VERTICAL);
                    TextView nm = new TextView(this);
                    nm.setText(chosen.getName());
                    nm.setTextColor(textPrimary);
                    nm.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                    nm.setTypeface(Typeface.DEFAULT_BOLD);
                    info.addView(nm);

                    long sz = chosen.length();
                    if (sz > 0) {
                        TextView szTv = new TextView(this);
                        szTv.setText(getString(R.string.unit_mb, sz / (1024.0 * 1024.0)));
                        szTv.setTextColor(textSecondary);
                        szTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        info.addView(szTv);
                    }
                    row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    Button instBtn = new Button(this);
                    instBtn.setText(R.string.btn_rollback);
                    instBtn.setAllCaps(false);
                    instBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    instBtn.setTextColor(accentTextColor);
                    instBtn.setBackground(GlassUi.makeTintedGlassPill(this, 14));
                    instBtn.setStateListAnimator(null);
                    instBtn.setPadding(dp(12), 0, dp(12), 0);
                    instBtn.setOnClickListener(v -> {
                        if (holder[0] != null) holder[0].dismiss();
                        Intent install = new Intent(this, InstallActivity.class);
                        install.setAction(Intent.ACTION_VIEW);
                        install.setData(Uri.fromFile(chosen));
                        startActivity(install);
                    });
                    row.addView(instBtn, new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

                    TextView delBtn = new TextView(this);
                    delBtn.setText("✕");
                    delBtn.setTextColor(GlassUi.danger(isDark));
                    delBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                    delBtn.setPadding(dp(12), dp(6), dp(4), dp(6));
                    delBtn.setOnClickListener(v -> {
                        if (!chosen.delete()) {
                            try {
                                new ProcessBuilder("su", "-c", "rm -f \"" + chosen.getAbsolutePath() + "\"").start().waitFor();
                            } catch (Throwable ignored) {}
                        }
                        row.setVisibility(View.GONE);
                        Toast.makeText(this, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                    });
                    row.addView(delBtn);
                    list.addView(row);
                }

                sv.addView(list);
                int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.48f);
                sv.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        backups.size() > 5 ? maxH : ViewGroup.LayoutParams.WRAP_CONTENT));

                holder[0] = createGlassDialog(getString(R.string.dlg_backups_title, backups.size()), sv, getString(R.string.btn_close), null);
                holder[0].show();
            });
        });
    }

    private void loadInstalledApps() {
        executor.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            List<AppEntry> result = new ArrayList<>();
            for (ApplicationInfo ai : installed) {
                if ((ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) {
                    continue;
                }
                if (PLAY_STORE_PKG.equals(ai.packageName) || getPackageName().equals(ai.packageName)) {
                    continue;
                }
                String label = ai.loadLabel(pm).toString();
                Drawable icon = ai.loadIcon(pm);
                boolean isSys = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                result.add(new AppEntry(label, ai.packageName, icon, isSys));
            }
            Collections.sort(result, (a, b) -> a.label.compareToIgnoreCase(b.label));

            mainHandler.post(() -> {
                allApps.clear();
                allApps.addAll(result);
                if (excludeLoading != null) excludeLoading.setVisibility(View.GONE);
                if (excludeAdapter != null) excludeAdapter.applyFilter(excludeQuery);
            });
        });
    }

    // ==================== ADAPTER FOR BLACKLIST ====================

    private final class AppSwitchAdapter extends BaseAdapter {
        private final List<AppEntry> filtered = new ArrayList<>();

        void applyFilter(String query) {
            filtered.clear();
            Set<String> active = PrefsHelper.getExcludedPackages(MainActivity.this);

            List<AppEntry> checked = new ArrayList<>();
            List<AppEntry> unchecked = new ArrayList<>();
            for (AppEntry e : allApps) {
                boolean isExcluded = active.contains(e.packageName);
                if (excludeFilterMode == 1 && e.isSystem) continue;
                if (excludeFilterMode == 2 && !e.isSystem) continue;
                if (excludeFilterMode == 3 && !isExcluded) continue;

                if (query != null && !query.isEmpty()) {
                    if (!e.label.toLowerCase(Locale.ROOT).contains(query)
                            && !e.packageName.toLowerCase(Locale.ROOT).contains(query)) {
                        continue;
                    }
                }
                if (isExcluded) {
                    checked.add(e);
                } else {
                    unchecked.add(e);
                }
            }
            filtered.addAll(checked);
            filtered.addAll(unchecked);
            notifyDataSetChanged();
        }

        @Override public int getCount() { return filtered.size(); }
        @Override public AppEntry getItem(int position) { return filtered.get(position); }
        @Override public long getItemId(int position) { return position; }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ViewHolder vh;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(12), dp(10), dp(12), dp(10));

                ImageView icon = new ImageView(MainActivity.this);
                LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(36), dp(36));
                iconLp.rightMargin = dp(12);
                row.addView(icon, iconLp);

                LinearLayout textCol = new LinearLayout(MainActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                TextView name = new TextView(MainActivity.this);
                name.setTextColor(textPrimary);
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setMaxLines(1);
                textCol.addView(name);

                TextView pkg = new TextView(MainActivity.this);
                pkg.setTextColor(textSecondary);
                pkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                pkg.setMaxLines(1);
                textCol.addView(pkg);
                row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Switch sw = makeSwitch(false);
                sw.setFocusable(false);
                sw.setClickable(false);
                LinearLayout.LayoutParams swLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                swLp.leftMargin = dp(8);
                row.addView(sw, swLp);

                vh = new ViewHolder(icon, name, pkg, sw);
                row.setTag(vh);
                convertView = row;
            } else {
                vh = (ViewHolder) convertView.getTag();
            }

            AppEntry item = getItem(position);
            vh.icon.setImageDrawable(item.icon);
            vh.name.setText(item.label);
            vh.pkg.setText(item.packageName);

            Set<String> active = PrefsHelper.getExcludedPackages(MainActivity.this);
            boolean isChecked = active.contains(item.packageName);
            vh.sw.setChecked(isChecked);

            convertView.setOnClickListener(v -> {
                Set<String> set = PrefsHelper.getExcludedPackages(MainActivity.this);
                boolean next = !set.contains(item.packageName);
                if (next) set.add(item.packageName);
                else set.remove(item.packageName);
                PrefsHelper.setExcludedPackages(MainActivity.this, set);
                vh.sw.setChecked(next);
            });

            return convertView;
        }
    }

    private static final class ViewHolder {
        final ImageView icon;
        final TextView name;
        final TextView pkg;
        final Switch sw;

        ViewHolder(ImageView icon, TextView name, TextView pkg, Switch sw) {
            this.icon = icon;
            this.name = name;
            this.pkg = pkg;
            this.sw = sw;
        }
    }
}
