package com.custom.fastinstaller;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.transition.TransitionManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.os.Build;
import android.view.WindowManager;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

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

public class InstallActivity extends Activity {

    private boolean isDark;
    private int cardColor;
    private int secondaryBg;
    private int separatorColor;
    private int textPrimary;
    private int textSecondary;
    private int accentColor;
    private int accentTextColor;

    private LinearLayout dialogCard;
    private ScrollView scrollView;
    private LinearLayout loadingBox;
    private LinearLayout contentBox;
    private TextView errorBox;
    private Button uninstallReinstallBtn;

    private ImageView iconView;
    private TextView appNameView;
    private TextView pkgNameView;
    private TextView verdictBanner;
    private HorizontalScrollView passportScroll;
    private LinearLayout passportStrip;
    private TextView passportCaption;
    private TextView summaryLineView;
    private LinearLayout diffBox;
    private TextView sdkDiffView;
    private TextView signWarnView;
    private TextView permDiffToggleView;
    private TextView permDiffListView;
    private TextView compatWarnView;
    private TextView pkgDetailsView;

    private LinearLayout optionsToggleRow;
    private TextView optionsSummaryView;
    private TextView optionsArrowView;
    private LinearLayout optsCard;
    private boolean optionsExpanded = false;
    private boolean permsDiffExpanded = false;

    private Switch spoofSwitch;
    private Switch downgradeSwitch;
    private Switch grantPermsSwitch;
    private Switch testOnlySwitch;
    private Switch dontKillSwitch;
    private Switch deleteSwitch;
    private LinearLayout deleteRow;
    private Switch backupSwitch;
    private LinearLayout backupRow;
    private Switch dexoptSwitch;

    private LinearLayout progressBox;
    private LinearLayout stepperRow;
    private final TextView[] stepDots = new TextView[3];
    private final TextView[] stepLabels = new TextView[3];
    private final View[] stepLines = new View[2];
    private TextView elapsedTimerView;
    private ProgressBar horizontalProgress;
    private TextView progressText;
    private TextView doneSourceChip;
    private LinearLayout postActionsRow;
    private Button deleteApkBtn;
    private Button rollbackBtn;

    private Button cancelBtn;
    private Button actionBtn;

    private PackageInspector.ParsedPackage parsedPkg;
    private final List<Uri> batchUris = new ArrayList<>();
    private boolean isInstalling = false;
    private boolean isInstalled = false;
    private boolean handedOffToService = false;
    private InstallService.Listener serviceListener;
    private long installStartMs = 0L;
    private final Runnable elapsedTicker = new Runnable() {
        @Override
        public void run() {
            if (!isInstalling || elapsedTimerView == null || isFinishing() || isDestroyed()) return;
            long ms = Math.max(0L, SystemClock.elapsedRealtime() - installStartMs);
            String sec = String.format(Locale.getDefault(), "%.1f", ms / 1000.0);
            elapsedTimerView.setText(getString(R.string.inst_timer_sec, sec));
            mainHandler.postDelayed(this, 100L);
        }
    };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (Build.VERSION.SDK_INT >= 31) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.setBlurBehindRadius(56);
            getWindow().setAttributes(lp);
        }
        PrefsHelper.initXposedService(this, null);

        initColors();
        buildUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void initColors() {
        isDark = GlassUi.isDark(this);
        cardColor = GlassUi.surfaceColor(this);
        secondaryBg = isDark ? 0xFF1B202C : 0xFFF1F4F9;
        separatorColor = isDark ? 0x1AFFFFFF : 0x140F172A;
        textPrimary = GlassUi.textPrimary(isDark);
        textSecondary = GlassUi.textSecondary(isDark);
        accentColor = GlassUi.accent(this);
        accentTextColor = GlassUi.accentContrast(this);
    }

    private GradientDrawable pillBg(int color, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private Switch createNativeSwitch(boolean checked) {
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        GlassUi.styleGlassSwitch(this, sw, isDark);
        return sw;
    }

    private View makeSeparator(int topMarginDp, int bottomMarginDp) {
        View v = new View(this);
        v.setBackgroundColor(separatorColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.topMargin = dp(topMarginDp);
        lp.bottomMargin = dp(bottomMarginDp);
        v.setLayoutParams(lp);
        return v;
    }

    private void buildUi() {
        LinearLayout backdrop = new LinearLayout(this);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        backdrop.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        backdrop.setFitsSystemWindows(true);
        backdrop.setBackgroundColor(Color.parseColor("#36000000"));
        backdrop.setPadding(dp(12), dp(12), dp(12), dp(12));
        backdrop.setOnClickListener(v -> {
            if (!isInstalling) finish();
        });

        dialogCard = new LinearLayout(this);
        dialogCard.setOrientation(LinearLayout.VERTICAL);
        dialogCard.setBackground(GlassUi.makeLiquidGlass(this, 28, true, false));
        dialogCard.setElevation(dp(28));
        dialogCard.setPadding(dp(20), dp(12), dp(20), dp(16));
        dialogCard.setClickable(true);

        // Drag handle pill for Bottom Sheet feel
        View handle = new View(this);
        handle.setBackground(GlassUi.makeBadgePill(this, isDark ? 0x44FFFFFF : 0x330F172A, Color.TRANSPARENT, 3));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(40), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(10);
        dialogCard.addView(handle, handleLp);

        // Loading box
        loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.HORIZONTAL);
        loadingBox.setGravity(Gravity.CENTER);
        loadingBox.setPadding(0, dp(22), 0, dp(22));
        ProgressBar spinner = new ProgressBar(this);
        loadingBox.addView(spinner);
        TextView loadingTv = new TextView(this);
        loadingTv.setText(R.string.inst_loading);
        loadingTv.setTextColor(textPrimary);
        loadingTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        loadingTv.setPadding(dp(14), 0, 0, 0);
        loadingBox.addView(loadingTv);
        dialogCard.addView(loadingBox);

        // Error box
        errorBox = new TextView(this);
        errorBox.setTextColor(Color.parseColor(isDark ? "#FF6961" : "#D70015"));
        errorBox.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        errorBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        errorBox.setBackground(pillBg(Color.parseColor(isDark ? "#2C1618" : "#FFEBEA"), 12));
        errorBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams errLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        errLp.bottomMargin = dp(10);
        dialogCard.addView(errorBox, errLp);

        // 1-tap `pm uninstall -k` + reinstall button shown on signature conflict
        uninstallReinstallBtn = new Button(this);
        uninstallReinstallBtn.setText(R.string.inst_uninstall_reinstall);
        uninstallReinstallBtn.setAllCaps(false);
        uninstallReinstallBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        uninstallReinstallBtn.setTypeface(Typeface.DEFAULT_BOLD);
        int warnBg = Color.parseColor(isDark ? "#D97706" : "#EA580C");
        uninstallReinstallBtn.setTextColor(GlassUi.contrastOn(warnBg));
        uninstallReinstallBtn.setBackground(GlassUi.makeBadgePill(
                this, warnBg, Color.TRANSPARENT, 18));
        uninstallReinstallBtn.setStateListAnimator(null);
        uninstallReinstallBtn.setVisibility(View.GONE);
        GlassUi.attachSquish(uninstallReinstallBtn);
        uninstallReinstallBtn.setOnClickListener(v -> startInstall(true));
        LinearLayout.LayoutParams uninstLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        uninstLp.bottomMargin = dp(10);
        dialogCard.addView(uninstallReinstallBtn, uninstLp);

        scrollView = new ScrollView(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                boolean landscape = dm.widthPixels > dm.heightPixels;
                int screenCap = (int) (dm.heightPixels * (landscape ? 0.50f : 0.56f));
                int chromeReserve = dp(136);
                if (errorBox.getVisibility() == View.VISIBLE) chromeReserve += dp(56);
                if (uninstallReinstallBtn.getVisibility() == View.VISIBLE) chromeReserve += dp(52);
                int avail = Math.max(dp(96), dm.heightPixels - chromeReserve);
                if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.AT_MOST) {
                    avail = Math.min(avail, Math.max(dp(96), MeasureSpec.getSize(heightMeasureSpec) - dp(96)));
                }
                int maxH = Math.min(screenCap, avail);
                int capSpec = MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, capSpec);
            }
        };
        scrollView.setVerticalScrollBarEnabled(true);
        scrollView.setScrollbarFadingEnabled(true);

        contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        contentBox.setVisibility(View.GONE);

        // App Header
        LinearLayout headerRow = new LinearLayout(this);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);

        iconView = new ImageView(this);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(52), dp(52));
        iconLp.rightMargin = dp(14);
        headerRow.addView(iconView, iconLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        appNameView = new TextView(this);
        appNameView.setTextColor(textPrimary);
        appNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        appNameView.setTypeface(Typeface.DEFAULT_BOLD);
        appNameView.setMaxLines(2);
        appNameView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(appNameView);

        pkgNameView = new TextView(this);
        pkgNameView.setTextColor(textSecondary);
        pkgNameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pkgNameView.setMaxLines(1);
        pkgNameView.setEllipsize(TextUtils.TruncateAt.END);
        pkgNameView.setPadding(0, dp(2), 0, 0);
        titleCol.addView(pkgNameView);

        headerRow.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        contentBox.addView(headerRow);

        // Smart-Verdict banner (safe / caution / risk)
        verdictBanner = new TextView(this);
        verdictBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        verdictBanner.setTypeface(Typeface.DEFAULT_BOLD);
        verdictBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        verdictBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams vbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vbLp.topMargin = dp(12);
        contentBox.addView(verdictBanner, vbLp);

        // Clean single summary line
        summaryLineView = new TextView(this);
        summaryLineView.setTextColor(textSecondary);
        summaryLineView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        summaryLineView.setPadding(0, dp(10), 0, 0);
        GlassUi.applyTnum(summaryLineView);
        contentBox.addView(summaryLineView);

        // Interactive APK Passport chip strip
        passportScroll = new HorizontalScrollView(this);
        passportScroll.setHorizontalScrollBarEnabled(false);
        passportScroll.setVisibility(View.GONE);
        passportStrip = new LinearLayout(this);
        passportStrip.setOrientation(LinearLayout.HORIZONTAL);
        passportStrip.setGravity(Gravity.CENTER_VERTICAL);
        passportScroll.addView(passportStrip, new HorizontalScrollView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams psLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        psLp.topMargin = dp(10);
        contentBox.addView(passportScroll, psLp);

        passportCaption = new TextView(this);
        passportCaption.setTextColor(textSecondary);
        passportCaption.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        passportCaption.setPadding(dp(10), dp(6), dp(10), dp(6));
        passportCaption.setBackground(GlassUi.makeSubSurface(this, 10));
        passportCaption.setVisibility(View.GONE);
        LinearLayout.LayoutParams pcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pcLp.topMargin = dp(6);
        contentBox.addView(passportCaption, pcLp);

        // Compact Pre-Install Diff Card (SDK, Permissions diff, Signature check)
        diffBox = new LinearLayout(this);
        diffBox.setOrientation(LinearLayout.VERTICAL);
        diffBox.setBackground(GlassUi.makeSubSurface(this, 14));
        diffBox.setPadding(dp(12), dp(9), dp(12), dp(9));
        diffBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams diffLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        diffLp.topMargin = dp(10);

        sdkDiffView = new TextView(this);
        sdkDiffView.setTextColor(textSecondary);
        sdkDiffView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        GlassUi.applyTnum(sdkDiffView);
        diffBox.addView(sdkDiffView);

        signWarnView = new TextView(this);
        signWarnView.setTextColor(Color.parseColor(isDark ? "#FFD60A" : "#B25000"));
        signWarnView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        signWarnView.setPadding(0, dp(3), 0, 0);
        signWarnView.setVisibility(View.GONE);
        diffBox.addView(signWarnView);

        permDiffToggleView = new TextView(this);
        permDiffToggleView.setTextColor(accentColor);
        permDiffToggleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        permDiffToggleView.setTypeface(Typeface.DEFAULT_BOLD);
        permDiffToggleView.setPadding(0, dp(4), 0, 0);
        permDiffToggleView.setVisibility(View.GONE);
        permDiffToggleView.setOnClickListener(v -> togglePermsDiffPanel());
        diffBox.addView(permDiffToggleView);

        permDiffListView = new TextView(this);
        permDiffListView.setTextColor(textSecondary);
        permDiffListView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        permDiffListView.setLineSpacing(dp(2), 1f);
        permDiffListView.setPadding(0, dp(4), 0, 0);
        permDiffListView.setVisibility(View.GONE);
        diffBox.addView(permDiffListView);

        contentBox.addView(diffBox, diffLp);

        compatWarnView = new TextView(this);
        compatWarnView.setTextColor(Color.parseColor(isDark ? "#FF6B6B" : "#C62828"));
        compatWarnView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        compatWarnView.setPadding(0, dp(6), 0, 0);
        compatWarnView.setVisibility(View.GONE);
        contentBox.addView(compatWarnView);

        contentBox.addView(makeSeparator(12, 8));

        // Expandable Options Row
        optionsToggleRow = new LinearLayout(this);
        optionsToggleRow.setOrientation(LinearLayout.HORIZONTAL);
        optionsToggleRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        optionsToggleRow.setPadding(0, dp(2), 0, dp(4));

        optionsArrowView = new TextView(this);
        optionsArrowView.setText(R.string.inst_options_show);
        optionsArrowView.setTextColor(accentColor);
        optionsArrowView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        optionsArrowView.setTypeface(Typeface.DEFAULT_BOLD);
        optionsToggleRow.addView(optionsArrowView);

        optionsToggleRow.setOnClickListener(v -> toggleOptionsPanel());
        contentBox.addView(optionsToggleRow);

        // Hidden expandable Options card
        optsCard = new LinearLayout(this);
        optsCard.setOrientation(LinearLayout.VERTICAL);
        optsCard.setBackground(GlassUi.makeSubSurface(this, 16));
        optsCard.setPadding(dp(14), dp(8), dp(14), dp(8));
        optsCard.setVisibility(View.GONE);

        spoofSwitch = createNativeSwitch(PrefsHelper.isSpoofPlayStore(this));
        String activeSpoofPkg = PrefsHelper.getSpoofPackage(this);
        String spoofLabel = PrefsHelper.DEFAULT_SPOOF_PACKAGE.equals(activeSpoofPkg)
                ? getString(R.string.inst_source_play)
                : getString(R.string.toast_source_fmt, activeSpoofPkg);
        optsCard.addView(makeSwitchRow(spoofLabel, spoofSwitch));

        downgradeSwitch = createNativeSwitch(PrefsHelper.isAllowDowngrade(this));
        optsCard.addView(makeSwitchRow(getString(R.string.pref_downgrade_title), downgradeSwitch));

        grantPermsSwitch = createNativeSwitch(PrefsHelper.isGrantPermissions(this));
        optsCard.addView(makeSwitchRow(getString(R.string.pref_grant_title), grantPermsSwitch));

        testOnlySwitch = createNativeSwitch(PrefsHelper.isTestOnly(this));
        optsCard.addView(makeSwitchRow("Test-only APK (-t)", testOnlySwitch));

        dontKillSwitch = createNativeSwitch(PrefsHelper.isDontKill(this));
        optsCard.addView(makeSwitchRow(getString(R.string.pref_dont_kill_title), dontKillSwitch));

        deleteSwitch = createNativeSwitch(PrefsHelper.isDeleteAfter(this));
        deleteRow = makeSwitchRow(getString(R.string.pref_delete_title), deleteSwitch);
        optsCard.addView(deleteRow);

        backupSwitch = createNativeSwitch(PrefsHelper.isBackupBeforeUpdate(this));
        backupRow = makeSwitchRow(getString(R.string.pref_backup_title), backupSwitch);
        optsCard.addView(backupRow);

        dexoptSwitch = createNativeSwitch(PrefsHelper.isDexoptEnabled(this));
        String dexMode = PrefsHelper.getDexoptMode(this);
        optsCard.addView(makeSwitchRow(
                "off".equals(dexMode) ? getString(R.string.inst_opt_dex_default) : getString(R.string.inst_opt_dex_mode, dexMode),
                dexoptSwitch));

        optsCard.addView(makeSeparator(6, 6));
        pkgDetailsView = new TextView(this);
        pkgDetailsView.setTextColor(textSecondary);
        pkgDetailsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pkgDetailsView.setLineSpacing(dp(2), 1f);
        pkgDetailsView.setPadding(0, dp(2), 0, dp(4));
        optsCard.addView(pkgDetailsView);

        contentBox.addView(optsCard);

        // Progress box (3-step stepper + live timer + bar + post-install pills)
        progressBox = new LinearLayout(this);
        progressBox.setOrientation(LinearLayout.VERTICAL);
        progressBox.setVisibility(View.GONE);
        progressBox.setBackground(GlassUi.makeSubSurface(this, 16));
        progressBox.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams pbBoxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbBoxLp.topMargin = dp(10);

        stepperRow = new LinearLayout(this);
        stepperRow.setOrientation(LinearLayout.VERTICAL);

        LinearLayout dotsRow = new LinearLayout(this);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int i = 0; i < 3; i++) {
            TextView dot = new TextView(this);
            dot.setText(String.valueOf(i + 1));
            dot.setGravity(Gravity.CENTER);
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
            dot.setTypeface(Typeface.DEFAULT_BOLD);
            stepDots[i] = dot;
            dotsRow.addView(dot, new LinearLayout.LayoutParams(dp(20), dp(20)));
            if (i < 2) {
                View line = new View(this);
                line.setBackgroundColor(separatorColor);
                stepLines[i] = line;
                LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(0, dp(2), 1f);
                lineLp.leftMargin = dp(8);
                lineLp.rightMargin = dp(8);
                dotsRow.addView(line, lineLp);
            }
        }
        stepperRow.addView(dotsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout labelsRow = new LinearLayout(this);
        labelsRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] stepTitles = {R.string.step_prepare, R.string.step_install, R.string.step_dexopt};
        int[] stepGravities = {Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END};
        for (int i = 0; i < 3; i++) {
            TextView lbl = new TextView(this);
            lbl.setText(stepTitles[i]);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            lbl.setGravity(stepGravities[i]);
            lbl.setPadding(0, dp(4), 0, 0);
            stepLabels[i] = lbl;
            labelsRow.addView(lbl, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        stepperRow.addView(labelsRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srLp.bottomMargin = dp(10);
        progressBox.addView(stepperRow, srLp);

        horizontalProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        horizontalProgress.setMax(100);
        horizontalProgress.setProgressTintList(ColorStateList.valueOf(accentColor));
        progressBox.addView(horizontalProgress);

        LinearLayout progressMetaRow = new LinearLayout(this);
        progressMetaRow.setOrientation(LinearLayout.HORIZONTAL);
        progressMetaRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams pmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pmLp.topMargin = dp(6);

        progressText = new TextView(this);
        progressText.setTextColor(textSecondary);
        progressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        GlassUi.applyTnum(progressText);
        progressMetaRow.addView(progressText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        elapsedTimerView = new TextView(this);
        elapsedTimerView.setTextColor(textSecondary);
        elapsedTimerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        elapsedTimerView.setTypeface(Typeface.DEFAULT_BOLD);
        elapsedTimerView.setPadding(dp(8), 0, 0, 0);
        GlassUi.applyTnum(elapsedTimerView);
        progressMetaRow.addView(elapsedTimerView);
        progressBox.addView(progressMetaRow, pmLp);

        doneSourceChip = new TextView(this);
        doneSourceChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        doneSourceChip.setTypeface(Typeface.DEFAULT_BOLD);
        doneSourceChip.setTextColor(accentColor);
        doneSourceChip.setPadding(dp(10), dp(4), dp(10), dp(4));
        doneSourceChip.setBackground(GlassUi.makeBadgePill(
                this, GlassUi.withAlpha(accentColor, isDark ? 0x24 : 0x18),
                GlassUi.withAlpha(accentColor, isDark ? 0x55 : 0x38), 12));
        doneSourceChip.setVisibility(View.GONE);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsLp.topMargin = dp(8);
        progressBox.addView(doneSourceChip, dsLp);

        postActionsRow = new LinearLayout(this);
        postActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        postActionsRow.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        postActionsRow.setVisibility(View.GONE);
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        paLp.topMargin = dp(10);

        deleteApkBtn = new Button(this);
        deleteApkBtn.setText(R.string.btn_delete_apk);
        deleteApkBtn.setContentDescription(getString(R.string.btn_delete_apk));
        deleteApkBtn.setAllCaps(false);
        deleteApkBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        deleteApkBtn.setTypeface(Typeface.DEFAULT_BOLD);
        deleteApkBtn.setTextColor(GlassUi.danger(isDark));
        deleteApkBtn.setBackground(GlassUi.makeClearGlassPill(this, 16));
        deleteApkBtn.setStateListAnimator(null);
        deleteApkBtn.setPadding(dp(14), 0, dp(14), 0);
        deleteApkBtn.setVisibility(View.GONE);
        GlassUi.attachSquish(deleteApkBtn);
        LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        delLp.rightMargin = dp(8);
        postActionsRow.addView(deleteApkBtn, delLp);

        rollbackBtn = new Button(this);
        rollbackBtn.setText(R.string.btn_rollback);
        rollbackBtn.setContentDescription(getString(R.string.btn_rollback));
        rollbackBtn.setAllCaps(false);
        rollbackBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        rollbackBtn.setTypeface(Typeface.DEFAULT_BOLD);
        rollbackBtn.setTextColor(GlassUi.warning(isDark));
        rollbackBtn.setBackground(GlassUi.makeClearGlassPill(this, 16));
        rollbackBtn.setStateListAnimator(null);
        rollbackBtn.setPadding(dp(14), 0, dp(14), 0);
        rollbackBtn.setVisibility(View.GONE);
        GlassUi.attachSquish(rollbackBtn);
        postActionsRow.addView(rollbackBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)));

        progressBox.addView(postActionsRow, paLp);
        updateStepper(0, false);

        contentBox.addView(progressBox, pbBoxLp);

        scrollView.addView(contentBox);
        dialogCard.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Pill Buttons row
        LinearLayout buttonRow = new LinearLayout(this);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnRowLp.topMargin = dp(14);

        cancelBtn = new Button(this);
        cancelBtn.setText(R.string.btn_cancel);
        cancelBtn.setAllCaps(false);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
        cancelBtn.setTextColor(textPrimary);
        cancelBtn.setBackground(GlassUi.makeClearGlassPill(this, 24));
        cancelBtn.setStateListAnimator(null);
        GlassUi.attachSquish(cancelBtn);
        cancelBtn.setOnClickListener(v -> finish());
        buttonRow.addView(cancelBtn, new LinearLayout.LayoutParams(0, dp(46), 1f));

        View spacer = new View(this);
        buttonRow.addView(spacer, new LinearLayout.LayoutParams(dp(10), 1));

        actionBtn = new Button(this);
        actionBtn.setText(R.string.btn_install);
        actionBtn.setAllCaps(false);
        actionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        actionBtn.setTextColor(accentTextColor);
        actionBtn.setTypeface(Typeface.DEFAULT_BOLD);
        actionBtn.setBackground(GlassUi.makeTintedGlassPill(this, 24));
        actionBtn.setStateListAnimator(null);
        actionBtn.setEnabled(false);
        GlassUi.attachSquish(actionBtn);
        actionBtn.setOnClickListener(v -> onActionClicked());
        buttonRow.addView(actionBtn, new LinearLayout.LayoutParams(0, dp(46), 1f));

        dialogCard.addView(buttonRow, btnRowLp);
        backdrop.addView(dialogCard, makeCardLayoutParams());

        setContentView(backdrop);

        dialogCard.setTranslationY(dp(200));
        dialogCard.setAlpha(0f);
        dialogCard.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();
    }

    private LinearLayout.LayoutParams makeCardLayoutParams() {
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        boolean landscape = dm.widthPixels > dm.heightPixels;
        int width = landscape
                ? Math.min(dm.widthPixels - dp(32), dp(540))
                : ViewGroup.LayoutParams.MATCH_PARENT;
        return new LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private void beginSmoothSheetTransition() {
        android.transition.AutoTransition tr = new android.transition.AutoTransition();
        tr.setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER);
        tr.setDuration(180);
        tr.setInterpolator(new DecelerateInterpolator());
        TransitionManager.beginDelayedTransition(dialogCard, tr);
    }

    private void togglePermsDiffPanel() {
        beginSmoothSheetTransition();
        permsDiffExpanded = !permsDiffExpanded;
        permDiffListView.setVisibility(permsDiffExpanded ? View.VISIBLE : View.GONE);
        String cur = permDiffToggleView.getText().toString();
        if (permsDiffExpanded && cur.endsWith("▾")) {
            permDiffToggleView.setText(cur.substring(0, cur.length() - 1) + "▴");
        } else if (!permsDiffExpanded && cur.endsWith("▴")) {
            permDiffToggleView.setText(cur.substring(0, cur.length() - 1) + "▾");
        }
    }

    private void toggleOptionsPanel() {
        beginSmoothSheetTransition();
        optionsExpanded = !optionsExpanded;
        optsCard.setVisibility(optionsExpanded ? View.VISIBLE : View.GONE);
        optionsArrowView.setText(optionsExpanded ? R.string.inst_options_hide : R.string.inst_options_show);
        if (!optionsExpanded && scrollView != null) {
            scrollView.scrollTo(0, 0);
        }
    }

    private LinearLayout makeSwitchRow(String title, Switch sw) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(7), 0, dp(7));

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(textPrimary);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(sw);
        row.setOnClickListener(v -> sw.setChecked(!sw.isChecked()));
        return row;
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            showError(getString(R.string.inst_no_file));
            return;
        }
        if (parsedPkg != null) {
            cleanupParsedPackage(parsedPkg);
            parsedPkg = null;
        }
        batchUris.clear();
        int sessionId = intent.getIntExtra("android.content.pm.extra.SESSION_ID", -1);
        Uri uri = intent.getData();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list;
            if (Build.VERSION.SDK_INT >= 33) {
                list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class);
            } else {
                @SuppressWarnings("deprecation")
                ArrayList<Uri> legacy = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                list = legacy;
            }
            if (list != null) {
                batchUris.addAll(list);
                if (!batchUris.isEmpty()) uri = batchUris.get(0);
            }
        } else if (uri == null && Intent.ACTION_SEND.equals(intent.getAction())) {
            if (Build.VERSION.SDK_INT >= 33) {
                uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            } else {
                @SuppressWarnings("deprecation")
                Uri legacyUri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                uri = legacyUri;
            }
        }
        if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) {
            uri = intent.getClipData().getItemAt(0).getUri();
        }
        if (sessionId == -1 && uri == null) {
            showError(getString(R.string.inst_no_file));
            return;
        }
        if (sessionId == -1 && uri != null && SecurityGuards.isWebScheme(uri.getScheme())) {
            try {
                Intent view = new Intent(Intent.ACTION_VIEW);
                if (intent.getType() != null && !intent.getType().isEmpty()) {
                    view.setDataAndType(uri, intent.getType());
                } else {
                    view.setData(uri);
                }
                view.putExtra("skip_fast_installer", true);
                view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(view);
                finish();
                return;
            } catch (Throwable ignored) {}
        }
        final Uri targetUri = uri;

        loadingBox.setVisibility(View.VISIBLE);
        contentBox.setVisibility(View.GONE);
        errorBox.setVisibility(View.GONE);
        uninstallReinstallBtn.setVisibility(View.GONE);
        progressBox.setVisibility(View.GONE);
        verdictBanner.setVisibility(View.GONE);
        passportScroll.setVisibility(View.GONE);
        passportCaption.setVisibility(View.GONE);
        doneSourceChip.setVisibility(View.GONE);
        postActionsRow.setVisibility(View.GONE);
        deleteApkBtn.setVisibility(View.GONE);
        rollbackBtn.setVisibility(View.GONE);
        mainHandler.removeCallbacks(elapsedTicker);
        actionBtn.setVisibility(View.VISIBLE);
        actionBtn.setEnabled(false);
        cancelBtn.setEnabled(true);
        cancelBtn.setText(R.string.btn_cancel);
        setSwitchesEnabled(true);
        permsDiffExpanded = false;
        isInstalling = false;
        isInstalled = false;
        handedOffToService = false;

        executor.execute(() -> {
            try {
                PackageInspector.ParsedPackage pkg = (sessionId != -1)
                        ? PackageInspector.inspectSession(this, sessionId)
                        : PackageInspector.inspect(this, targetUri);
                mainHandler.post(() -> bindPackage(pkg));
            } catch (Throwable t) {
                mainHandler.post(() -> showError(getString(R.string.inst_read_error, t.getMessage())));
            }
        });
    }

    private void setSwitchesEnabled(boolean enabled) {
        spoofSwitch.setEnabled(enabled);
        downgradeSwitch.setEnabled(enabled);
        grantPermsSwitch.setEnabled(enabled);
        testOnlySwitch.setEnabled(enabled);
        dontKillSwitch.setEnabled(enabled);
        deleteSwitch.setEnabled(enabled);
        backupSwitch.setEnabled(enabled);
        dexoptSwitch.setEnabled(enabled);
    }

    private void bindPackage(PackageInspector.ParsedPackage pkg) {
        parsedPkg = pkg;
        loadingBox.setVisibility(View.GONE);
        contentBox.setVisibility(View.VISIBLE);
        actionBtn.setEnabled(true);
        actionBtn.setText(R.string.btn_install);

        if (pkg.icon != null) {
            iconView.setImageDrawable(pkg.icon);
        } else {
            iconView.setImageResource(android.R.drawable.sym_def_app_icon);
        }
        appNameView.setText(pkg.appName);
        pkgNameView.setText(pkg.packageName);

        String newVer = pkg.versionName + " (" + pkg.versionCode + ")";
        String oldVer = pkg.installedVersionName + " (" + pkg.installedVersionCode + ")";
        String stateLabel;

        boolean isExisting = pkg.installState != PackageInspector.InstallState.NEW;
        int stateColor = 0;
        switch (pkg.installState) {
            case UPDATE:
                stateLabel = getString(R.string.inst_state_update);
                stateColor = Color.parseColor("#22C55E");
                actionBtn.setText(R.string.btn_update);
                break;
            case DOWNGRADE:
                stateLabel = getString(R.string.inst_state_downgrade);
                stateColor = Color.parseColor("#EF4444");
                actionBtn.setText(R.string.btn_install);
                break;
            case REINSTALL: {
                int vCmp = compareVersionNames(pkg.versionName, pkg.installedVersionName);
                if (vCmp > 0) {
                    stateLabel = getString(R.string.inst_state_update);
                    stateColor = Color.parseColor("#22C55E");
                    actionBtn.setText(R.string.btn_update);
                } else if (vCmp < 0) {
                    stateLabel = getString(R.string.inst_state_downgrade);
                    stateColor = Color.parseColor("#EF4444");
                    actionBtn.setText(R.string.btn_install);
                } else {
                    stateLabel = getString(R.string.inst_state_same);
                    actionBtn.setText(R.string.btn_install);
                }
                break;
            }
            default:
                stateLabel = getString(R.string.inst_state_new);
                actionBtn.setText(R.string.btn_install);
                break;
        }

        int queueCount = getQueueCount(pkg);
        int obbCount = pkg.obbEntries.size() + pkg.extractedObbFiles.size();
        String obbStr = obbCount > 0 ? "  •  OBB (" + obbCount + ")" : "";
        int splitCount = pkg.isSessionArchive ? pkg.sessionSplitFiles.size() : pkg.splitEntries.size();
        String fmtStr = pkg.format + (pkg.isSplitArchive && splitCount > 0 ? " (" + splitCount + ")" : "");
        String queueStr = queueCount > 1 ? getString(R.string.inst_queue_tag, queueCount) : "";
        String metaLine = fmtStr + "  •  " + formatSize(pkg.totalSizeBytes) + obbStr + queueStr;
        String fullSummary = isExisting
                ? (stateLabel + "  •  " + metaLine + "\n" + getString(R.string.inst_ver_change, oldVer, newVer))
                : (stateLabel + "  •  " + newVer + "\n" + metaLine);
        SpannableStringBuilder summary = new SpannableStringBuilder(fullSummary);
        if (stateColor != 0) {
            summary.setSpan(new ForegroundColorSpan(stateColor), 0, stateLabel.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        summaryLineView.setText(summary);
        if (queueCount > 1) {
            actionBtn.setText(getString(R.string.inst_install_all, queueCount));
        }

        // Pre-Install Diff Block
        boolean showDiff = false;
        StringBuilder sdkLine = new StringBuilder();
        if (isExisting && pkg.installedTargetSdk > 0 && pkg.targetSdk > 0) {
            sdkLine.append("SDK: min ").append(pkg.minSdk)
                    .append(" • target ").append(pkg.installedTargetSdk).append(" → ").append(pkg.targetSdk);
            if (!pkg.apkAbis.isEmpty()) {
                sdkLine.append(" • ").append(String.join(", ", pkg.apkAbis));
            }
        } else {
            sdkLine.append("SDK: ").append(pkg.minSdk).append("–").append(pkg.targetSdk);
            if (!pkg.apkAbis.isEmpty()) {
                sdkLine.append(" • ").append(String.join(", ", pkg.apkAbis));
            }
            if (pkg.incomingPermsCount > 0) {
                sdkLine.append(getString(R.string.inst_perms_count, pkg.incomingPermsCount));
            }
        }
        sdkDiffView.setText(sdkLine.toString());
        showDiff = true;

        if (pkg.unsigned) {
            signWarnView.setVisibility(View.VISIBLE);
            signWarnView.setTextColor(Color.parseColor(isDark ? "#FFD60A" : "#B25000"));
            signWarnView.setText(isExisting
                    ? getString(R.string.inst_sig_missing_diff)
                    : getString(R.string.inst_sig_missing));
        } else if (isExisting && pkg.signatureKnown && !pkg.signatureMatches) {
            signWarnView.setVisibility(View.VISIBLE);
            signWarnView.setTextColor(Color.parseColor(isDark ? "#FF6961" : "#D70015"));
            String oldSha = pkg.installedCertSha256 != null ? pkg.installedCertSha256 : "?";
            String newSha = pkg.certSha256 != null ? pkg.certSha256 : "?";
            signWarnView.setText(getString(R.string.inst_sig_diff, oldSha, newSha));
        } else if (isExisting && pkg.signatureKnown && pkg.signatureMatches) {
            signWarnView.setVisibility(View.VISIBLE);
            signWarnView.setTextColor(GlassUi.success(isDark));
            signWarnView.setText(getString(R.string.inst_sig_match) + (pkg.certSha256 != null ? (" • " + pkg.certSha256) : ""));
        } else {
            signWarnView.setVisibility(View.GONE);
        }

        permsDiffExpanded = false;
        permDiffListView.setVisibility(View.GONE);
        if (isExisting && (!pkg.addedPermissions.isEmpty() || pkg.removedPermissionsCount > 0)) {
            permDiffToggleView.setVisibility(View.VISIBLE);
            StringBuilder pt = new StringBuilder();
            if (!pkg.addedPermissions.isEmpty()) {
                pt.append(getString(R.string.inst_perms_added, pkg.addedPermissions.size()));
            }
            if (pkg.removedPermissionsCount > 0) {
                if (pt.length() > 0) pt.append(" • ");
                pt.append(getString(R.string.inst_perms_removed, pkg.removedPermissionsCount));
            }
            if (!pkg.addedPermissions.isEmpty()) {
                pt.append(" ▾");
                StringBuilder plist = new StringBuilder();
                int limit = Math.min(18, pkg.addedPermissions.size());
                for (int i = 0; i < limit; i++) {
                    if (i > 0) plist.append('\n');
                    plist.append("+ ").append(pkg.addedPermissions.get(i));
                }
                if (pkg.addedPermissions.size() > limit) {
                    plist.append(getString(R.string.inst_and_more, pkg.addedPermissions.size() - limit));
                }
                permDiffListView.setText(plist.toString());
                permDiffToggleView.setClickable(true);
            } else {
                permDiffListView.setText("");
                permDiffToggleView.setClickable(false);
            }
            permDiffToggleView.setText(pt.toString());
        } else if (!isExisting && !pkg.dangerousPerms.isEmpty()) {
            permDiffToggleView.setVisibility(View.VISIBLE);
            permDiffToggleView.setClickable(false);
            permDiffToggleView.setText(getString(R.string.inst_important_perms, String.join(", ", pkg.dangerousPerms)));
        } else {
            permDiffToggleView.setVisibility(View.GONE);
        }

        diffBox.setVisibility(showDiff ? View.VISIBLE : View.GONE);

        if (pkg.compatWarning != null) {
            compatWarnView.setVisibility(View.VISIBLE);
            compatWarnView.setText(pkg.compatWarning);
        } else {
            compatWarnView.setVisibility(View.GONE);
        }

        StringBuilder det = new StringBuilder();
        String abiStr = pkg.apkAbis.isEmpty() ? "universal" : String.join(", ", pkg.apkAbis);
        det.append("ABI: ").append(abiStr).append("  •  SDK: ").append(pkg.minSdk).append("–").append(pkg.targetSdk);
        if (pkg.unsigned) {
            det.append(getString(R.string.inst_det_sig_missing));
        } else if (isExisting && pkg.signatureKnown) {
            det.append(getString(R.string.inst_det_sig_line, getString(pkg.signatureMatches ? R.string.inst_det_sig_match : R.string.inst_det_sig_diff)));
            if (pkg.certSha256 != null) {
                det.append("  •  ").append(pkg.certSha256);
            }
        } else if (pkg.certSha256 != null) {
            det.append(getString(R.string.inst_det_sig_line, pkg.certSha256));
        }
        if (!pkg.dangerousPerms.isEmpty()) {
            det.append(getString(R.string.inst_det_perms_line, String.join(", ", pkg.dangerousPerms)));
        }
        pkgDetailsView.setText(det.toString());
        populateVerdictAndPassport(pkg, isExisting);

        // Highlight permission diff header when newly added permissions exist
        if (isExisting && !pkg.addedPermissions.isEmpty()) {
            boolean hasDanger = false;
            for (String p : pkg.addedPermissions) {
                if (p.contains("SMS") || p.contains("CONTACT") || p.contains("CAMERA")
                        || p.contains("AUDIO") || p.contains("LOCATION") || p.contains("CALL_LOG")
                        || p.contains("INSTALL_PACKAGES") || p.contains("ACCESSIBILITY") || p.contains("ALERT_WINDOW")) {
                    hasDanger = true;
                    break;
                }
            }
            if (hasDanger) {
                permDiffToggleView.setTextColor(Color.parseColor(isDark ? "#FBBF24" : "#B45309"));
            }
        }

        // Optional SHA-256 check against clipboard (if user copied a 64-hex digest from GitHub/website)
        final File hashFile = pkg.realFilePath != null ? new File(pkg.realFilePath) : pkg.sourceFile;
        if (hashFile != null && hashFile.isFile()) {
            String clipSha = readClipboardSha256();
            if (clipSha != null) {
                final String expected = clipSha;
                executor.execute(() -> {
                    String actual = computeFileSha256(hashFile);
                    if (actual == null) return;
                    final boolean match = actual.equalsIgnoreCase(expected);
                    mainHandler.post(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        signWarnView.setVisibility(View.VISIBLE);
                        signWarnView.setTextColor(match ? GlassUi.success(isDark) : Color.parseColor(isDark ? "#FF6961" : "#D70015"));
                        String base = signWarnView.getText() != null ? signWarnView.getText().toString() : "";
                        String line = getString(match ? R.string.sha_clip_match : R.string.sha_clip_mismatch);
                        signWarnView.setText(base.isEmpty() ? line : (base + "\n" + line));
                    });
                });
            }
        }

        deleteRow.setVisibility(pkg.realFilePath != null ? View.VISIBLE : View.GONE);
        backupRow.setVisibility(isExisting ? View.VISIBLE : View.GONE);
    }

    private String readClipboardSha256() {
        try {
            android.content.ClipboardManager cm = getSystemService(android.content.ClipboardManager.class);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null || cm.getPrimaryClip().getItemCount() == 0) {
                return null;
            }
            CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
            if (cs == null) return null;
            String s = cs.toString().trim().replaceAll("[^0-9a-fA-F]", "");
            return s.length() == 64 && cs.toString().trim().matches("^[0-9a-fA-F:\\s]{64,95}$") ? s : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String computeFileSha256(File file) {
        try (java.io.InputStream is = new java.io.FileInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = is.read(buf)) > 0) md.update(buf, 0, n);
            byte[] dig = md.digest();
            StringBuilder sb = new StringBuilder(64);
            for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b & 0xFF));
            return sb.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private int getQueueCount(PackageInspector.ParsedPackage pkg) {
        if (batchUris.size() > 1) return batchUris.size();
        if (pkg != null && pkg.batchApkFiles.size() > 1) return pkg.batchApkFiles.size();
        if (pkg != null && pkg.batchZipEntries.size() > 1) return pkg.batchZipEntries.size();
        return 1;
    }

    private void onActionClicked() {
        if (isInstalled && parsedPkg != null) {
            Intent launch = getPackageManager().getLaunchIntentForPackage(parsedPkg.packageName);
            if (launch != null) {
                startActivity(launch);
            }
            finish();
            return;
        }
        startInstall(false);
    }

    private void startInstall(boolean uninstallKeepingData) {
        if (parsedPkg == null || isInstalling) return;

        isInstalling = true;
        handedOffToService = true;
        installStartMs = SystemClock.elapsedRealtime();
        errorBox.setVisibility(View.GONE);
        uninstallReinstallBtn.setVisibility(View.GONE);
        doneSourceChip.setVisibility(View.GONE);
        postActionsRow.setVisibility(View.GONE);
        if (deleteApkBtn != null) deleteApkBtn.setVisibility(View.GONE);
        if (rollbackBtn != null) rollbackBtn.setVisibility(View.GONE);
        progressBox.setVisibility(View.VISIBLE);
        horizontalProgress.setProgress(0);
        horizontalProgress.setProgressTintList(ColorStateList.valueOf(accentColor));
        updateStepper(0, false);
        progressText.setTextColor(textSecondary);
        progressText.setText(uninstallKeepingData ? R.string.inst_removing_old : R.string.notif_preparing);
        elapsedTimerView.setVisibility(View.VISIBLE);
        elapsedTimerView.setText(getString(R.string.inst_timer_sec,
                String.format(Locale.getDefault(), "%.1f", 0.0)));
        mainHandler.removeCallbacks(elapsedTicker);
        mainHandler.postDelayed(elapsedTicker, 100L);
        cancelBtn.setEnabled(true);
        cancelBtn.setText(R.string.btn_minimize);
        actionBtn.setEnabled(false);
        actionBtn.setText(R.string.inst_installing_btn);
        setSwitchesEnabled(false);

        RootInstaller.Options opts = new RootInstaller.Options();
        opts.spoofPlayStore = spoofSwitch.isChecked();
        opts.spoofPackage = PrefsHelper.getSpoofPackage(this);
        opts.allowDowngrade = downgradeSwitch.isChecked();
        opts.bypassLowTargetSdk = downgradeSwitch.isChecked();
        opts.grantPermissions = grantPermsSwitch.isChecked();
        opts.testOnly = testOnlySwitch.isChecked();
        opts.dontKill = dontKillSwitch.isChecked();
        opts.requestUpdateOwnership = PrefsHelper.isUpdateOwnership(this);
        opts.hyperosFallback = PrefsHelper.isHyperosFallback(this);
        opts.runDexopt = dexoptSwitch.isChecked();
        String savedDex = PrefsHelper.getDexoptMode(this);
        opts.dexoptMode = "off".equals(savedDex) ? "speed-profile" : savedDex;
        opts.targetUser = PrefsHelper.getInstallUser(this);
        opts.skipVerification = PrefsHelper.isInstantCommit(this);

        boolean deleteAfter = parsedPkg.realFilePath != null && deleteSwitch.isChecked();
        boolean doBackup = backupSwitch.isChecked();
        int queueCount = getQueueCount(parsedPkg);
        final String histPkg = parsedPkg.packageName;
        final String histLabel = parsedPkg.appName;
        final String histVer = parsedPkg.versionName;
        final String histBackend = PrefsHelper.getInstallBackend(this);
        final String apkRealPath = parsedPkg.realFilePath;
        final String activeSourceLabel = !opts.spoofPlayStore
                ? "Direct"
                : (PrefsHelper.DEFAULT_SPOOF_PACKAGE.equals(opts.spoofPackage) ? "Play Store" : opts.spoofPackage);

        serviceListener = new InstallService.Listener() {
            @Override
            public void onProgress(int pct, String stage) {
                if (isFinishing() || isDestroyed()) return;
                horizontalProgress.setProgress(pct);
                progressText.setText(stage);
                int step = pct >= 94 ? 2 : (pct >= 12 ? 1 : 0);
                updateStepper(step, false);
            }

            @Override
            public void onSuccess(String message, String packageName) {
                PrefsHelper.addInstallHistory(
                        getApplicationContext(),
                        packageName != null ? packageName : histPkg,
                        histLabel, histVer, histBackend, true, message);
                if (isFinishing() || isDestroyed()) return;
                isInstalling = false;
                isInstalled = true;
                mainHandler.removeCallbacks(elapsedTicker);
                long elapsedMs = Math.max(0L, SystemClock.elapsedRealtime() - installStartMs);
                String secStr = String.format(Locale.getDefault(), "%.2f", elapsedMs / 1000.0);
                horizontalProgress.setProgress(100);
                horizontalProgress.setProgressTintList(ColorStateList.valueOf(GlassUi.success(isDark)));
                updateStepper(3, true);
                progressBox.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                elapsedTimerView.setVisibility(View.GONE);
                cancelBtn.setEnabled(true);
                cancelBtn.setText(R.string.btn_done);
                progressText.setTextColor(GlassUi.success(isDark));
                progressText.setText(getString(R.string.inst_done_in_sec, secStr));

                if (doneSourceChip != null) {
                    doneSourceChip.setText(getString(R.string.inst_source_chip, activeSourceLabel));
                    doneSourceChip.setVisibility(View.VISIBLE);
                }

                boolean showPostRow = false;
                if (deleteApkBtn != null && !deleteAfter && apkRealPath != null) {
                    File apkFile = new File(apkRealPath);
                    if (apkFile.exists()) {
                        deleteApkBtn.setVisibility(View.VISIBLE);
                        showPostRow = true;
                        deleteApkBtn.setOnClickListener(v -> {
                            boolean deleted = apkFile.delete();
                            if (deleted || !apkFile.exists()) {
                                android.widget.Toast.makeText(
                                        InstallActivity.this,
                                        R.string.toast_apk_deleted,
                                        android.widget.Toast.LENGTH_SHORT).show();
                                deleteApkBtn.setVisibility(View.GONE);
                                if (rollbackBtn == null || rollbackBtn.getVisibility() != View.VISIBLE) {
                                    postActionsRow.setVisibility(View.GONE);
                                }
                            }
                        });
                    }
                }
                if (showPostRow) {
                    postActionsRow.setVisibility(View.VISIBLE);
                }

                final String rollbackPkg = packageName != null ? packageName : histPkg;
                if (rollbackBtn != null && rollbackPkg != null && !rollbackPkg.isEmpty()) {
                    executor.execute(() -> {
                        File latestBackup = findLatestBackup(rollbackPkg);
                        if (latestBackup == null) return;
                        mainHandler.post(() -> {
                            if (isFinishing() || isDestroyed() || !isInstalled) return;
                            rollbackBtn.setVisibility(View.VISIBLE);
                            postActionsRow.setVisibility(View.VISIBLE);
                            rollbackBtn.setOnClickListener(v -> {
                                Intent rb = new Intent(InstallActivity.this, InstallActivity.class);
                                rb.setAction(Intent.ACTION_VIEW);
                                rb.setData(Uri.fromFile(latestBackup));
                                startActivity(rb);
                                finish();
                            });
                        });
                    });
                }

                Intent launch = packageName != null
                        ? getPackageManager().getLaunchIntentForPackage(packageName)
                        : null;
                if (launch != null) {
                    actionBtn.setVisibility(View.VISIBLE);
                    actionBtn.setEnabled(true);
                    actionBtn.setText(R.string.btn_open);
                } else {
                    actionBtn.setVisibility(View.GONE);
                }
            }

            @Override
            public void onError(String message) {
                PrefsHelper.addInstallHistory(
                        getApplicationContext(),
                        histPkg, histLabel, histVer, histBackend, false, message);
                if (isFinishing() || isDestroyed()) return;
                isInstalling = false;
                handedOffToService = false;
                mainHandler.removeCallbacks(elapsedTicker);
                cancelBtn.setEnabled(true);
                cancelBtn.setText(R.string.btn_close);
                actionBtn.setEnabled(true);
                actionBtn.setText(R.string.btn_retry);
                setSwitchesEnabled(true);
                progressBox.setVisibility(View.GONE);
                showError(message);
            }
        };
        InstallService.setListener(serviceListener);
        InstallService.submit(this, new InstallService.InstallJob(
                parsedPkg, batchUris, opts, deleteAfter, doBackup, queueCount, uninstallKeepingData
        ));
    }

    private void showError(String msg) {
        loadingBox.setVisibility(View.GONE);
        errorBox.setVisibility(View.VISIBLE);
        boolean ru = "ru".equalsIgnoreCase(java.util.Locale.getDefault().getLanguage());
        errorBox.setText(InstallErrorHelper.explain(msg, ru));
        boolean canUninstallRetry = parsedPkg != null
                && parsedPkg.packageName != null
                && !parsedPkg.packageName.isEmpty()
                && RootInstaller.isSignatureConflictError(msg)
                && !"system".equals(PrefsHelper.getInstallBackend(this));
        uninstallReinstallBtn.setVisibility(canUninstallRetry ? View.VISIBLE : View.GONE);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024 * 1024) {
            return getString(R.string.unit_kb, bytes / 1024.0);
        }
        return getString(R.string.unit_mb, bytes / (1024.0 * 1024.0));
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private static int compareVersionNames(String a, String b) {
        if (a == null) a = "";
        if (b == null) b = "";
        if (a.equals(b)) return 0;
        String[] pa = a.split("[^A-Za-z0-9]+");
        String[] pb = b.split("[^A-Za-z0-9]+");
        int n = Math.max(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            String sa = i < pa.length ? pa[i] : "0";
            String sb = i < pb.length ? pb[i] : "0";
            if (sa.isEmpty()) sa = "0";
            if (sb.isEmpty()) sb = "0";
            try {
                long na = Long.parseLong(sa);
                long nb = Long.parseLong(sb);
                if (na != nb) return Long.compare(na, nb);
            } catch (NumberFormatException ignored) {
                int cmp = sa.compareToIgnoreCase(sb);
                if (cmp != 0) return cmp;
            }
        }
        return 0;
    }

    static void cleanupParsedPackage(PackageInspector.ParsedPackage pkg) {
        if (pkg == null) return;
        if (pkg.isTempCopy && pkg.sourceFile != null) {
            pkg.sourceFile.delete();
        }
        if (pkg.sessionTempDir != null) {
            PackageInspector.deleteRecursive(pkg.sessionTempDir);
        }
        if (pkg.extraTempDir != null) {
            PackageInspector.deleteRecursive(pkg.extraTempDir);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (dialogCard != null) {
            dialogCard.setLayoutParams(makeCardLayoutParams());
            dialogCard.requestLayout();
        }
        if (scrollView != null) {
            scrollView.requestLayout();
        }
    }

    private void populateVerdictAndPassport(PackageInspector.ParsedPackage pkg, boolean isExisting) {
        if (verdictBanner == null || passportStrip == null || passportScroll == null || passportCaption == null) return;

        // 1. Smart-Verdict banner
        boolean hasDangerAddedPerm = false;
        if (isExisting) {
            for (String p : pkg.addedPermissions) {
                if (p.contains("SMS") || p.contains("CONTACT") || p.contains("CAMERA")
                        || p.contains("AUDIO") || p.contains("LOCATION") || p.contains("CALL_LOG")
                        || p.contains("INSTALL_PACKAGES") || p.contains("ACCESSIBILITY") || p.contains("ALERT_WINDOW")) {
                    hasDangerAddedPerm = true;
                    break;
                }
            }
        }
        boolean isDowngrade = pkg.installState == PackageInspector.InstallState.DOWNGRADE;
        if (!pkg.riskyCombos.isEmpty()) {
            int col = GlassUi.danger(isDark);
            verdictBanner.setText("● " + getString(R.string.verdict_risk, String.join(", ", pkg.riskyCombos)));
            verdictBanner.setTextColor(col);
            verdictBanner.setBackground(GlassUi.makeBadgePill(
                    this, GlassUi.withAlpha(col, isDark ? 0x24 : 0x16),
                    GlassUi.withAlpha(col, isDark ? 0x55 : 0x3A), 12));
            verdictBanner.setVisibility(View.VISIBLE);
        } else {
            List<String> reasons = new ArrayList<>();
            if (pkg.unsigned) reasons.add(getString(R.string.verdict_reason_unsigned));
            if (isExisting && pkg.signatureKnown && !pkg.signatureMatches) {
                reasons.add(getString(R.string.verdict_reason_sig));
            }
            if (isDowngrade) reasons.add(getString(R.string.verdict_reason_downgrade));
            if (!pkg.elf16kUnaligned.isEmpty()) reasons.add(getString(R.string.verdict_reason_elf));
            if (hasDangerAddedPerm) reasons.add(getString(R.string.verdict_reason_perms));

            if (!reasons.isEmpty()) {
                int col = GlassUi.warning(isDark);
                verdictBanner.setText("● " + getString(R.string.verdict_caution, String.join(" • ", reasons)));
                verdictBanner.setTextColor(col);
                verdictBanner.setBackground(GlassUi.makeBadgePill(
                        this, GlassUi.withAlpha(col, isDark ? 0x24 : 0x16),
                        GlassUi.withAlpha(col, isDark ? 0x55 : 0x3A), 12));
                verdictBanner.setVisibility(View.VISIBLE);
            } else if (isExisting && pkg.signatureKnown && pkg.signatureMatches) {
                int col = GlassUi.success(isDark);
                verdictBanner.setText("● " + getString(R.string.verdict_safe));
                verdictBanner.setTextColor(col);
                verdictBanner.setBackground(GlassUi.makeBadgePill(
                        this, GlassUi.withAlpha(col, isDark ? 0x22 : 0x14),
                        GlassUi.withAlpha(col, isDark ? 0x4E : 0x32), 12));
                verdictBanner.setVisibility(View.VISIBLE);
            } else {
                verdictBanner.setVisibility(View.GONE);
            }
        }

        // 2. Interactive APK Passport chip strip
        passportStrip.removeAllViews();
        passportCaption.setVisibility(View.GONE);
        passportCaption.setTag(null);

        if (pkg.unsigned) {
            addPassportChip("Unsigned", GlassUi.danger(isDark), getString(R.string.chip_unsigned_desc));
        } else if (pkg.signingSchemes != null && !pkg.signingSchemes.isEmpty()) {
            boolean legacyV1Only = pkg.signingSchemes.equalsIgnoreCase("v1") || pkg.signingSchemes.equalsIgnoreCase("JAR");
            int sigCol = legacyV1Only ? GlassUi.warning(isDark) : GlassUi.success(isDark);
            addPassportChip(pkg.signingSchemes + (legacyV1Only ? " ⚠" : " ✓"), sigCol,
                    getString(R.string.chip_sig_desc, pkg.signingSchemes));
        }
        if (pkg.playFrosting) {
            addPassportChip("Play Frosting", accentColor, getString(R.string.chip_frosting_desc));
        }
        if (pkg.sourceStampV2) {
            addPassportChip("Source Stamp", GlassUi.success(isDark), getString(R.string.chip_stamp_desc));
        }
        if (pkg.hasRotationLineage) {
            addPassportChip("v3 Rotation", accentColor, getString(R.string.chip_rotation_desc));
        }
        if (pkg.elf16kChecked > 0) {
            if (pkg.elf16kUnaligned.isEmpty()) {
                addPassportChip(getString(R.string.chip_elf_ok_short), GlassUi.success(isDark),
                        getString(R.string.chip_elf_ok_desc, pkg.elf16kChecked));
            } else {
                addPassportChip(getString(R.string.chip_elf_warn_short), GlassUi.warning(isDark),
                        getString(R.string.chip_elf_warn_desc, pkg.elf16kUnaligned.size(), pkg.elf16kChecked));
            }
        }
        if (!pkg.splitEntries.isEmpty() && pkg.sourceFile != null && pkg.sourceFile.isFile()) {
            long selectedBytes = 0L;
            for (PackageInspector.SplitEntryInfo se : pkg.splitEntries) {
                if (se.size > 0) selectedBytes += se.size;
            }
            long rawBytes = pkg.sourceFile.length();
            if (selectedBytes > 0 && selectedBytes < rawBytes) {
                CapabilityAndElfInspector.SplitDiet diet =
                        CapabilityAndElfInspector.computeSplitDiet(rawBytes, selectedBytes);
                if (diet.savedPercent >= 5) {
                    String savedStr = formatSize(Math.max(0L, rawBytes - selectedBytes));
                    addPassportChip("Split −" + diet.savedPercent + "%", accentColor,
                            getString(R.string.chip_diet_desc, diet.savedPercent, savedStr));
                }
            }
        }
        if (pkg.riskyCombos.isEmpty()) {
            addPassportChip(getString(R.string.chip_risk_none_short), GlassUi.success(isDark),
                    getString(R.string.chip_risk_none));
        } else {
            addPassportChip(getString(R.string.chip_risk_short, pkg.riskyCombos.size()),
                    GlassUi.danger(isDark),
                    getString(R.string.chip_risk_desc, String.join(", ", pkg.riskyCombos)));
        }

        passportScroll.setVisibility(passportStrip.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addPassportChip(String label, int color, String description) {
        TextView chip = new TextView(this);
        chip.setText(label);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setTextColor(color);
        chip.setSingleLine(true);
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        chip.setBackground(GlassUi.makeBadgePill(
                this, GlassUi.withAlpha(color, isDark ? 0x20 : 0x14),
                GlassUi.withAlpha(color, isDark ? 0x4A : 0x30), 14));
        chip.setContentDescription(label + ". " + description);
        GlassUi.applyTnum(chip);
        GlassUi.attachSquish(chip);
        chip.setOnClickListener(v -> {
            beginSmoothSheetTransition();
            Object prev = passportCaption.getTag();
            if (passportCaption.getVisibility() == View.VISIBLE && label.equals(prev)) {
                passportCaption.setVisibility(View.GONE);
                passportCaption.setTag(null);
            } else {
                passportCaption.setText(description);
                passportCaption.setTag(label);
                passportCaption.setVisibility(View.VISIBLE);
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        passportStrip.addView(chip, lp);
    }

    private void updateStepper(int activeStep, boolean allDone) {
        int doneColor = GlassUi.success(isDark);
        for (int i = 0; i < 3; i++) {
            if (stepDots[i] == null || stepLabels[i] == null) continue;
            boolean done = allDone || i < activeStep;
            boolean active = !allDone && i == activeStep;
            if (done) {
                stepDots[i].setText("✓");
                stepDots[i].setTextColor(GlassUi.contrastOn(doneColor));
                stepDots[i].setBackground(GlassUi.makeBadgePill(this, doneColor, Color.TRANSPARENT, 12));
                stepLabels[i].setTextColor(doneColor);
                stepLabels[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else if (active) {
                stepDots[i].setText(String.valueOf(i + 1));
                stepDots[i].setTextColor(accentTextColor);
                stepDots[i].setBackground(GlassUi.makeBadgePill(this, accentColor, Color.TRANSPARENT, 12));
                stepLabels[i].setTextColor(textPrimary);
                stepLabels[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                stepDots[i].setText(String.valueOf(i + 1));
                stepDots[i].setTextColor(textSecondary);
                stepDots[i].setBackground(GlassUi.makeBadgePill(
                        this, Color.TRANSPARENT, separatorColor, 12));
                stepLabels[i].setTextColor(textSecondary);
                stepLabels[i].setTypeface(Typeface.DEFAULT);
            }
        }
        for (int i = 0; i < 2; i++) {
            if (stepLines[i] == null) continue;
            boolean lineDone = allDone || i < activeStep;
            stepLines[i].setBackgroundColor(lineDone ? doneColor : separatorColor);
        }
    }

    private File findLatestBackup(String pkgName) {
        File backupDir = new File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "FastInstaller_Backups");
        String prefix = pkgName + "_v";
        List<File> matches = new ArrayList<>();
        File[] direct = backupDir.listFiles((dir, name) -> {
            String low = name.toLowerCase(Locale.ROOT);
            return name.startsWith(prefix) && (low.endsWith(".apk") || low.endsWith(".apks"));
        });
        if (direct != null) {
            Collections.addAll(matches, direct);
        } else {
            try {
                Process p = new ProcessBuilder("su", "-c", "ls -1 \"" + backupDir.getAbsolutePath() + "\" 2>/dev/null").start();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String nm = line.trim();
                        String low = nm.toLowerCase(Locale.ROOT);
                        if (nm.startsWith(prefix) && (low.endsWith(".apk") || low.endsWith(".apks"))) {
                            matches.add(new File(backupDir, nm));
                        }
                    }
                }
                p.waitFor();
            } catch (Throwable ignored) {}
        }
        if (matches.isEmpty()) return null;
        Collections.sort(matches, (a, b) -> b.getName().compareToIgnoreCase(a.getName()));
        return matches.get(0);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(elapsedTicker);
        InstallService.clearListener(serviceListener);
        if (!handedOffToService) {
            cleanupParsedPackage(parsedPkg);
        }
        parsedPkg = null;
        executor.shutdownNow();
    }
}
