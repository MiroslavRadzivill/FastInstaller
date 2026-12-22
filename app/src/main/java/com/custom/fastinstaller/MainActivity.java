package com.custom.fastinstaller;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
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
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.BaseAdapter;
import android.widget.Button;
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

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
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

    private boolean isDark;
    private int textPrimary;
    private int textSecondary;
    private int accentColor;

    private TextView lspBadge;
    private TextView shizukuStatusView;
    private final TextView[] tabButtons = new TextView[3];
    private final View[] tabContainers = new View[3];

    private final List<AppEntry> allApps = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private AppSwitchAdapter excludeAdapter;
    private ProgressBar excludeLoading;
    private String excludeQuery = "";
    private int excludeFilterMode = 0; // 0=Все, 1=Пользовательские, 2=Системные, 3=Исключённые
    private WifiReceiverServer wifiServer;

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
        isDark = GlassUi.isDark(this);
        textPrimary = GlassUi.textPrimary(isDark);
        textSecondary = GlassUi.textSecondary(isDark);
        accentColor = GlassUi.accent(this);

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
    protected void onResume() {
        super.onResume();
        refreshLspBadge();
        refreshShizukuStatus();
        if (excludeAdapter != null) excludeAdapter.notifyDataSetChanged();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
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
        title.setText("Быстрый установщик");
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        lspBadge = new TextView(this);
        lspBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        lspBadge.setTypeface(Typeface.DEFAULT_BOLD);
        lspBadge.setPadding(dp(10), dp(5), dp(10), dp(5));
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

        String[] tabNames = {"Установка", "Параметры", "Источник"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView tb = new TextView(this);
            tb.setText(tabNames[i]);
            tb.setGravity(Gravity.CENTER);
            tb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            tb.setTypeface(Typeface.DEFAULT_BOLD);
            tb.setPadding(dp(6), dp(11), dp(6), dp(11));
            GlassUi.attachSquish(tb);
            tb.setOnClickListener(v -> selectTab(idx));
            tabButtons[i] = tb;
            tabBar.addView(tb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        floatingNavWrap.addView(tabBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootFrame.addView(floatingNavWrap, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        selectTab(0);
        setContentView(rootFrame);
        GlassUi.applySystemBarsAppearance(this, isDark);
    }

    private void selectTab(int index) {
        for (int i = 0; i < 3; i++) {
            boolean sel = (i == index);
            tabContainers[i].setVisibility(sel ? View.VISIBLE : View.GONE);
            tabButtons[i].setTextColor(sel ? Color.WHITE : textSecondary);
            tabButtons[i].setBackground(sel ? GlassUi.makeTintedGlassPill(this, 22) : null);
        }
    }

    private void refreshLspBadge() {
        if (lspBadge == null) return;
        boolean connected = PrefsHelper.isLspConnected();
        lspBadge.setText(connected ? "LSPosed активен" : "Не активен");
        lspBadge.setTextColor(connected ? GlassUi.success(isDark) : GlassUi.danger(isDark));
        int bg = connected ? (isDark ? 0x2634D399 : 0x20059669) : (isDark ? 0x26F87171 : 0x20DC2626);
        int stroke = connected ? (isDark ? 0x5534D399 : 0x44059669) : (isDark ? 0x55F87171 : 0x44DC2626);
        lspBadge.setBackground(GlassUi.makeBadgePill(this, bg, stroke, 14));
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
        pickBtn.setText("Выбрать файл для установки");
        pickBtn.setAllCaps(false);
        pickBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        pickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        pickBtn.setTextColor(Color.WHITE);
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

        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qLp.topMargin = dp(12);

        quickRow.addView(makeQuickToolBtn("Wi-Fi", v -> showWifiReceiverDialog()), makeRowWeightLp(0, 4));
        quickRow.addView(makeQuickToolBtn("Бэкапы", v -> showBackupsDialog()), makeRowWeightLp(4, 4));
        quickRow.addView(makeQuickToolBtn("Кэш", v -> clearInstallerCache()), makeRowWeightLp(4, 0));

        pickCard.addView(quickRow, qLp);
        col.addView(pickCard);

        // System & Interception Card
        LinearLayout interceptCard = makeGlassSection();
        addSectionTitle(interceptCard, "Система и перехват");
        Switch interceptSw = makeSwitch(PrefsHelper.isInterceptEnabled(this));
        interceptSw.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setInterceptEnabled(this, checked);
            Toast.makeText(this, checked ? "Перехват включён" : "Перехват выключен", Toast.LENGTH_SHORT).show();
        });
        interceptCard.addView(makeSwitchRow(
                "Перехватывать установку",
                "Открывать файлы и магазины через Быстрый установщик",
                interceptSw));
        interceptCard.addView(makeSeparator());

        Switch instantCommitSw = makeSwitch(PrefsHelper.isInstantCommit(this));
        instantCommitSw.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setInstantCommit(this, checked);
            Toast.makeText(this, checked ? "Мгновенный коммит включён" : "Стандартная проверка включена", Toast.LENGTH_SHORT).show();
        });
        interceptCard.addView(makeSwitchRow(
                "Мгновенный коммит (LSPosed)",
                "Ускоряет завершение установки без ожидания Play Protect",
                instantCommitSw));
        interceptCard.addView(makeSeparator());

        LinearLayout backendRow = new LinearLayout(this);
        backendRow.setOrientation(LinearLayout.VERTICAL);
        backendRow.setPadding(0, dp(8), 0, dp(6));
        TextView backendTitle = new TextView(this);
        backendTitle.setText("Режим установки");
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

        // Card 1: Core Install Flags
        LinearLayout flagsCard = makeGlassSection();
        addSectionTitle(flagsCard, "Флаги установки");

        Switch spoofSw = makeSwitch(PrefsHelper.isSpoofPlayStore(this));
        spoofSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_SPOOF_PLAY_STORE, c).apply());
        flagsCard.addView(makeSwitchRow("Источник: Google Play", "Маскировать источник установки под магазин", spoofSw));
        flagsCard.addView(makeSeparator());

        Switch downgradeSw = makeSwitch(PrefsHelper.isAllowDowngrade(this));
        downgradeSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_ALLOW_DOWNGRADE, c).apply());
        flagsCard.addView(makeSwitchRow("Разрешить откат версии", "Понижать версию и ставить старые APK", downgradeSw));
        flagsCard.addView(makeSeparator());

        Switch grantSw = makeSwitch(PrefsHelper.isGrantPermissions(this));
        grantSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_GRANT_PERMISSIONS, c).apply());
        flagsCard.addView(makeSwitchRow("Выдать все разрешения", "Автоматически выдавать права при установке", grantSw));
        flagsCard.addView(makeSeparator());

        Switch delSw = makeSwitch(PrefsHelper.isDeleteAfter(this));
        delSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_DELETE_AFTER, c).apply());
        flagsCard.addView(makeSwitchRow("Удалять файл после установки", null, delSw));
        flagsCard.addView(makeSeparator());

        Switch testOnlySw = makeSwitch(PrefsHelper.isTestOnly(this));
        testOnlySw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_TEST_ONLY, c).apply());
        flagsCard.addView(makeSwitchRow("Test-only APK (-t)", "Разрешать тестовые и debug-сборки", testOnlySw));
        flagsCard.addView(makeSeparator());

        Switch dontKillSw = makeSwitch(PrefsHelper.isDontKill(this));
        dontKillSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_DONT_KILL, c).apply());
        flagsCard.addView(makeSwitchRow("Не убивать процесс (--dont-kill)", "Полезно при обновлении отдельных split-модулей", dontKillSw));
        flagsCard.addView(makeSeparator());

        Switch ownerSw = makeSwitch(PrefsHelper.isUpdateOwnership(this));
        ownerSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_UPDATE_OWNERSHIP, c).apply());
        flagsCard.addView(makeSwitchRow("Владение обновлениями", "Запрос --request-update-ownership (Android 14+)", ownerSw));
        col.addView(flagsCard);

        // Card 2: Advanced Features
        LinearLayout advCard = makeGlassSection();
        addSectionTitle(advCard, "Продвинутые функции");

        Switch backupSw = makeSwitch(PrefsHelper.isBackupBeforeUpdate(this));
        backupSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_BACKUP_BEFORE_UPDATE, c).apply());
        advCard.addView(makeSwitchRow(
                "Бэкап перед обновлением",
                "Сохранять текущую версию в Download/FastInstaller_Backups",
                backupSw));
        advCard.addView(makeSeparator());

        Switch batchSw = makeSwitch(PrefsHelper.isBatchArchive(this));
        batchSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_BATCH_ARCHIVE, c).apply());
        advCard.addView(makeSwitchRow(
                "Очередь APK в архиве",
                "Устанавливать все разные APK из одного архива по очереди",
                batchSw));
        advCard.addView(makeSeparator());

        Switch hyperosSw = makeSwitch(PrefsHelper.isHyperosFallback(this));
        hyperosSw.setOnCheckedChangeListener((b, c) -> prefs.edit().putBoolean(PrefsHelper.KEY_HYPEROS_FALLBACK, c).apply());
        advCard.addView(makeSwitchRow(
                "HyperOS / MIUI авто-обход (-i)",
                "При «Valid installer required» автоматически менять -i на системный",
                hyperosSw));
        advCard.addView(makeSeparator());

        LinearLayout dexRow = new LinearLayout(this);
        dexRow.setOrientation(LinearLayout.VERTICAL);
        dexRow.setPadding(0, dp(8), 0, dp(6));
        TextView dexTitle = new TextView(this);
        dexTitle.setText("Оптимизация dex2oat");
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
        advCard.addView(dexRow);
        advCard.addView(makeSeparator());

        LinearLayout userRow = new LinearLayout(this);
        userRow.setOrientation(LinearLayout.VERTICAL);
        userRow.setPadding(0, dp(8), 0, dp(6));
        TextView userTitle = new TextView(this);
        userTitle.setText("Профиль установки (--user)");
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
        advCard.addView(userRow);

        col.addView(advCard);

        LinearLayout aboutCard = makeGlassSection();
        addSectionTitle(aboutCard, "О приложении");
        TextView aboutTitle = new TextView(this);
        aboutTitle.setText("Быстрый установщик v2.3");
        aboutTitle.setTextColor(textPrimary);
        aboutTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        aboutTitle.setTypeface(Typeface.DEFAULT_BOLD);
        aboutCard.addView(aboutTitle);

        TextView aboutSub = new TextView(this);
        aboutSub.setText("Создатель: Neuromaniac • " + getPackageName());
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
        spoofSub.setText("Активный: " + currentSpoofPkg);
        spoofSub.setTextColor(textSecondary);
        spoofSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        spoofSub.setPadding(0, dp(2), 0, 0);

        Switch spoofGlobal = makeSwitch(PrefsHelper.isSpoofEnabled(this));
        spoofGlobal.setOnCheckedChangeListener((b, checked) -> {
            PrefsHelper.setSpoofEnabled(this, checked);
            Toast.makeText(this, checked ? "Подмена источника включена" : "Подмена источника выключена", Toast.LENGTH_SHORT).show();
        });

        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout headerText = new LinearLayout(this);
        headerText.setOrientation(LinearLayout.VERTICAL);
        TextView headerTitle = new TextView(this);
        headerTitle.setText("Глобальная подмена источника");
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
        customLabel.setText("Свой пакет (по умолчанию Google Play):");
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
        applyBtn.setText("ОК");
        applyBtn.setAllCaps(false);
        applyBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        applyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        applyBtn.setTextColor(Color.WHITE);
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
            spoofSub.setText("Активный: " + saved);
            Toast.makeText(this, "Источник: " + saved, Toast.LENGTH_SHORT).show();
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
                spoofSub.setText("Активный: " + p[1]);
                Toast.makeText(this, "Источник: " + p[0], Toast.LENGTH_SHORT).show();
            });
            presetRow.addView(chip, chipLp);
        }
        presetScroll.addView(presetRow);
        toggleCard.addView(presetScroll);

        TextView blHint = new TextView(this);
        blHint.setText("Исключения: для отмеченных приложений источник не подменяется.");
        blHint.setTextColor(textSecondary);
        blHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        blHint.setPadding(0, dp(8), 0, 0);
        toggleCard.addView(blHint);
        col.addView(toggleCard);

        EditText search = makeSearchBox("Поиск в исключениях...");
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
        String[] filterLabels = {"Все", "Пользовательские", "Системные", "Исключённые"};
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
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(textPrimary);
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
        Toast.makeText(this, "Кэш очищен (" + count + ")", Toast.LENGTH_SHORT).show();
    }

    private static String formatUserLabel(String userId) {
        if ("all".equals(userId)) return "Все профили (all)";
        if ("999".equals(userId)) return "Клон / Dual Apps (999)";
        if ("0".equals(userId) || userId == null || userId.isEmpty()) return "Основной профиль (0)";
        return "Профиль (" + userId + ")";
    }

    private static String formatBackendLabel(String backend) {
        if ("root".equals(backend)) return "Только Root (Single su)";
        if ("shizuku".equals(backend)) return "Только Shizuku";
        if ("system".equals(backend)) return "Без прав (системный PackageInstaller)";
        return "Авто (Root → Shizuku → Система)";
    }

    private void refreshShizukuStatus() {
        if (shizukuStatusView == null) return;
        try {
            if (!Shizuku.pingBinder()) {
                shizukuStatusView.setText("Не запущен");
                shizukuStatusView.setTextColor(textSecondary);
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                shizukuStatusView.setText("Подключён ✓");
                shizukuStatusView.setTextColor(GlassUi.success(isDark));
            } else {
                shizukuStatusView.setText("Запросить доступ →");
                shizukuStatusView.setTextColor(accentColor);
            }
        } catch (Throwable ignored) {
            shizukuStatusView.setText("Недоступен");
            shizukuStatusView.setTextColor(textSecondary);
        }
    }

    private void onShizukuRowClicked() {
        try {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "Запустите службу Shizuku в приложении Shizuku", Toast.LENGTH_SHORT).show();
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku подключён и готов к работе", Toast.LENGTH_SHORT).show();
            } else {
                Shizuku.requestPermission(REQ_SHIZUKU);
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Shizuku недоступен: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void showBackendDialog(TextView backendSub) {
        String[] labels = {
                "Авто (Root → Shizuku → Система)",
                "Только Root (Single su)",
                "Только Shizuku",
                "Без прав (системный PackageInstaller)"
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
        holder[0] = createGlassDialog("Режим установки", list, "Отмена", null);
        holder[0].show();
    }

    private Dialog createGlassDialog(String title, View bodyView, String cancelLabel, Runnable onCancel) {
        Dialog dlg = new Dialog(this);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            dlg.getWindow().setDimAmount(0.45f);
            if (Build.VERSION.SDK_INT >= 31) {
                dlg.getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
                WindowManager.LayoutParams lp = dlg.getWindow().getAttributes();
                lp.setBlurBehindRadius(48);
                dlg.getWindow().setAttributes(lp);
            }
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(GlassUi.makeLiquidGlass(this, 26, true, false));
        card.setPadding(dp(20), dp(20), dp(20), dp(18));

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
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        btnLp.topMargin = dp(14);
        card.addView(closeBtn, btnLp);

        dlg.setContentView(card);
        if (dlg.getWindow() != null) {
            dlg.getWindow().setLayout(
                    (int) (getResources().getDisplayMetrics().widthPixels * 0.90f),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        return dlg;
    }

    private void showUserProfileDialog(TextView userSub) {
        String[] labels = {"Основной профиль (0)", "Клон / Dual Apps (999)", "Все профили (all)"};
        String[] values = {"0", "999", "all"};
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

        holder[0] = createGlassDialog("Профиль установки", list, "Отмена", null);
        holder[0].show();
    }

    private static String formatDexoptLabel(String mode) {
        if ("verify".equals(mode)) return "verify — быстрая верификация";
        if ("speed-profile".equals(mode)) return "speed-profile — оптимальный баланс";
        if ("speed".equals(mode)) return "speed — быстрая компиляция AOT";
        if ("everything".equals(mode)) return "everything — полная компиляция AOT";
        return "Выключено (быстрая установка)";
    }

    private void showDexoptModeDialog(TextView dexSub) {
        String[] labels = {
                "Выключено (по умолчанию)",
                "verify — быстрая верификация",
                "speed-profile — оптимальный баланс",
                "speed — быстрая AOT-компиляция",
                "everything — полная AOT-компиляция"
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

        holder[0] = createGlassDialog("Оптимизация dex2oat", list, "Отмена", null);
        holder[0].show();
    }

    private void showWifiReceiverDialog() {
        if (wifiServer != null) {
            wifiServer.stop();
            wifiServer = null;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(GlassUi.makeSubSurface(this, 16));
        box.setPadding(dp(16), dp(14), dp(16), dp(14));

        TextView urlView = new TextView(this);
        urlView.setText("Запуск сервера...");
        urlView.setTextColor(accentColor);
        urlView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        urlView.setTypeface(Typeface.DEFAULT_BOLD);
        urlView.setGravity(Gravity.CENTER);
        urlView.setPadding(0, dp(4), 0, dp(8));
        box.addView(urlView);

        TextView statusView = new TextView(this);
        statusView.setText("Откройте адрес в браузере на ПК и перетащите файл");
        statusView.setTextColor(textSecondary);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusView.setGravity(Gravity.CENTER);
        box.addView(statusView);

        Dialog dlg = createGlassDialog("Приём по Wi-Fi", box, "Остановить", () -> {
            if (wifiServer != null) {
                wifiServer.stop();
                wifiServer = null;
            }
        });
        dlg.setOnDismissListener(d -> {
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
                mainHandler.post(() -> {
                    urlView.setText("http://" + ip + ":" + port);
                    statusView.setText("Ожидание файла от ПК…");
                });
            } catch (Throwable t) {
                mainHandler.post(() -> statusView.setText("Ошибка: " + t.getMessage()));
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
                    Toast.makeText(this, "Бэкапов пока нет (Download/FastInstaller_Backups)", Toast.LENGTH_SHORT).show();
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
                        szTv.setText(String.format(Locale.US, "%.1f МБ", sz / (1024.0 * 1024.0)));
                        szTv.setTextColor(textSecondary);
                        szTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                        info.addView(szTv);
                    }
                    row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    Button instBtn = new Button(this);
                    instBtn.setText("Откат");
                    instBtn.setAllCaps(false);
                    instBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                    instBtn.setTextColor(Color.WHITE);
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
                        Toast.makeText(this, "Удалено", Toast.LENGTH_SHORT).show();
                    });
                    row.addView(delBtn);
                    list.addView(row);
                }

                sv.addView(list);
                int maxH = (int) (getResources().getDisplayMetrics().heightPixels * 0.48f);
                sv.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        backups.size() > 5 ? maxH : ViewGroup.LayoutParams.WRAP_CONTENT));

                holder[0] = createGlassDialog("Бэкапы (" + backups.size() + ")", sv, "Закрыть", null);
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
