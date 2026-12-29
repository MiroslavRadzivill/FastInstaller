package com.custom.fastinstaller;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class QuickRecentActivity extends Activity {

    private static final int REQ_PICK_FILE = 411;

    private boolean isDark;
    private int textPrimary;
    private int textSecondary;
    private int accentColor;
    private int separatorColor;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        if (Build.VERSION.SDK_INT >= 31) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.setBlurBehindRadius(48);
            getWindow().setAttributes(lp);
        }

        isDark = GlassUi.isDark(this);
        textPrimary = GlassUi.textPrimary(isDark);
        textSecondary = GlassUi.textSecondary(isDark);
        accentColor = GlassUi.accent(this);
        separatorColor = isDark ? 0x26FFFFFF : 0x1F0F172A;

        buildSheet();
    }

    private void buildSheet() {
        LinearLayout backdrop = new LinearLayout(this);
        backdrop.setOrientation(LinearLayout.VERTICAL);
        backdrop.setGravity(Gravity.BOTTOM);
        backdrop.setFitsSystemWindows(true);
        backdrop.setBackgroundColor(Color.parseColor("#38000000"));
        backdrop.setPadding(dp(12), dp(24), dp(12), dp(12));
        backdrop.setOnClickListener(v -> finish());

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(GlassUi.makeSheetSurface(this, 28));
        sheet.setElevation(dp(24));
        sheet.setPadding(dp(20), dp(12), dp(20), dp(18));
        sheet.setClickable(true);

        // Drag handle pill
        View handle = new View(this);
        handle.setBackground(GlassUi.makeBadgePill(this, isDark ? 0x44FFFFFF : 0x330F172A, Color.TRANSPARENT, 3));
        LinearLayout.LayoutParams handleLp = new LinearLayout.LayoutParams(dp(40), dp(4));
        handleLp.gravity = Gravity.CENTER_HORIZONTAL;
        handleLp.bottomMargin = dp(12);
        sheet.addView(handle, handleLp);

        TextView title = new TextView(this);
        title.setText(R.string.quick_title);
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(title);

        TextView sub = new TextView(this);
        sub.setText(R.string.quick_sub);
        sub.setTextColor(textSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sub.setPadding(0, dp(2), 0, dp(12));
        sheet.addView(sub);

        List<File> recent = findRecentInstallables();
        if (recent.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.quick_empty);
            empty.setTextColor(textSecondary);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            empty.setPadding(dp(14), dp(14), dp(14), dp(14));
            empty.setBackground(GlassUi.makeSubSurface(this, 16));
            sheet.addView(empty);
        } else {
            ScrollView scroll = new ScrollView(this);
            scroll.setVerticalScrollBarEnabled(false);

            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setBackground(GlassUi.makeSubSurface(this, 18));
            list.setPadding(dp(14), dp(6), dp(14), dp(6));

            for (int i = 0; i < recent.size(); i++) {
                final File f = recent.get(i);
                if (i > 0) {
                    View sep = new View(this);
                    sep.setBackgroundColor(separatorColor);
                    list.addView(sep, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
                }
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(0, dp(10), 0, dp(10));

                LinearLayout info = new LinearLayout(this);
                info.setOrientation(LinearLayout.VERTICAL);

                TextView name = new TextView(this);
                name.setText(f.getName());
                name.setTextColor(textPrimary);
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                name.setTypeface(Typeface.DEFAULT_BOLD);
                name.setMaxLines(1);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                info.addView(name);

                TextView meta = new TextView(this);
                String folder = f.getParentFile() != null ? f.getParentFile().getName() : "";
                meta.setText(formatSize(f.length()) + "  •  " + folder);
                meta.setTextColor(textSecondary);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                meta.setPadding(0, dp(2), 0, 0);
                info.addView(meta);

                row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView go = new TextView(this);
                go.setText(R.string.quick_install_go);
                go.setTextColor(accentColor);
                go.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                go.setTypeface(Typeface.DEFAULT_BOLD);
                go.setPadding(dp(8), 0, 0, 0);
                row.addView(go);

                row.setOnClickListener(v -> openInInstaller(Uri.fromFile(f)));
                list.addView(row);
            }
            scroll.addView(list);
            int maxListH = (int) (getResources().getDisplayMetrics().heightPixels * 0.38f);
            sheet.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            scroll.post(() -> {
                if (scroll.getHeight() > maxListH) {
                    ViewGroup.LayoutParams lp = scroll.getLayoutParams();
                    lp.height = maxListH;
                    scroll.setLayoutParams(lp);
                }
            });
        }

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp(14);

        Button closeBtn = new Button(this);
        closeBtn.setText(R.string.btn_close);
        closeBtn.setAllCaps(false);
        closeBtn.setTextColor(textPrimary);
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setBackground(GlassUi.makeClearGlassPill(this, 22));
        closeBtn.setStateListAnimator(null);
        GlassUi.attachSquish(closeBtn);
        closeBtn.setOnClickListener(v -> finish());
        btnRow.addView(closeBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        View gap = new View(this);
        btnRow.addView(gap, new LinearLayout.LayoutParams(dp(10), 1));

        Button pickBtn = new Button(this);
        pickBtn.setText(R.string.quick_pick_file);
        pickBtn.setAllCaps(false);
        pickBtn.setTextColor(GlassUi.accentContrast(this));
        pickBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        pickBtn.setTypeface(Typeface.DEFAULT_BOLD);
        pickBtn.setBackground(GlassUi.makeTintedGlassPill(this, 22));
        pickBtn.setStateListAnimator(null);
        GlassUi.attachSquish(pickBtn);
        pickBtn.setOnClickListener(v -> pickFile());
        btnRow.addView(pickBtn, new LinearLayout.LayoutParams(0, dp(44), 1.3f));

        sheet.addView(btnRow, btnLp);
        backdrop.addView(sheet, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(backdrop);

        sheet.setTranslationY(dp(180));
        sheet.setAlpha(0f);
        sheet.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator(1.5f))
                .start();
    }

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_PICK_FILE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            openInInstaller(data.getData());
        }
    }

    private void openInInstaller(Uri uri) {
        Intent install = new Intent(this, InstallActivity.class);
        install.setAction(Intent.ACTION_VIEW);
        install.setDataAndType(uri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(install);
        finish();
    }

    private List<File> findRecentInstallables() {
        return findRecentInstallables(this, 6);
    }

    public static List<File> findRecentInstallables(int limit) {
        return findRecentInstallables(null, limit);
    }

    public static List<File> findRecentInstallables(Context context, int limit) {
        java.util.LinkedHashMap<String, File> unique = new java.util.LinkedHashMap<>();
        java.util.Map<String, Long> mtimeMap = new java.util.HashMap<>();
        File ext = Environment.getExternalStorageDirectory();
        if (ext != null) {
            File[] roots = new File[]{
                    new File(ext, "Download"),
                    new File(ext, "Download/Telegram"),
                    new File(ext, "Telegram/Telegram Documents"),
                    new File(ext, "Android/media/org.telegram.messenger/Telegram/Telegram Documents"),
                    new File(ext, "Documents")
            };
            List<File> direct = new ArrayList<>();
            for (File dir : roots) {
                collectFiles(dir, 0, direct);
            }
            for (File f : direct) {
                String p = f.getAbsolutePath();
                unique.put(p, f);
                mtimeMap.put(p, f.lastModified());
            }
        }

        // MediaStore fallback (works on Android 10-16 even when direct File.listFiles is restricted)
        if (context != null) {
            collectFromMediaStore(context, unique, mtimeMap);
        }

        // Root fallback if still empty or all-files permission missing
        boolean missingAllFiles = Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager();
        if (unique.isEmpty() || missingAllFiles) {
            collectViaShell(unique, mtimeMap);
        }

        List<File> found = new ArrayList<>(unique.values());
        Collections.sort(found, (a, b) -> {
            long ma = mtimeMap.containsKey(a.getAbsolutePath()) ? mtimeMap.get(a.getAbsolutePath()) : a.lastModified();
            long mb = mtimeMap.containsKey(b.getAbsolutePath()) ? mtimeMap.get(b.getAbsolutePath()) : b.lastModified();
            return Long.compare(mb, ma);
        });
        if (limit > 0 && found.size() > limit) {
            return new ArrayList<>(found.subList(0, limit));
        }
        return found;
    }

    private static void collectFiles(File dir, int depth, List<File> out) {
        if (dir == null || depth > 3 || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (f.isDirectory()) {
                if (!"FastInstaller_Backups".equals(f.getName())) {
                    collectFiles(f, depth + 1, out);
                }
            } else if (f.isFile() && f.length() > 0 && isInstallableName(f.getName())) {
                out.add(f);
            }
        }
    }

    private static void collectFromMediaStore(Context context, java.util.Map<String, File> out, java.util.Map<String, Long> mtimeMap) {
        try {
            Uri uri = android.provider.MediaStore.Files.getContentUri("external");
            String[] proj = new String[]{
                    android.provider.MediaStore.MediaColumns.DATA,
                    android.provider.MediaStore.MediaColumns.SIZE,
                    android.provider.MediaStore.MediaColumns.DATE_MODIFIED
            };
            String sel = "(" + android.provider.MediaStore.MediaColumns.DATA + " LIKE '%/Download/%' OR "
                    + android.provider.MediaStore.MediaColumns.DATA + " LIKE '%/Documents/%' OR "
                    + android.provider.MediaStore.MediaColumns.DATA + " LIKE '%Telegram%')";
            try (android.database.Cursor c = context.getContentResolver().query(
                    uri, proj, sel, null,
                    android.provider.MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
                if (c == null) return;
                int checked = 0;
                while (c.moveToNext() && checked < 250) {
                    checked++;
                    String path = c.getString(0);
                    if (path == null || path.contains("FastInstaller_Backups")) continue;
                    File f = new File(path);
                    if (!isInstallableName(f.getName())) continue;
                    String abs = f.getAbsolutePath();
                    long sz = c.getLong(1);
                    long modMs = c.getLong(2) * 1000L;
                    if (!out.containsKey(abs) && sz > 0 && f.exists()) {
                        out.put(abs, f);
                        mtimeMap.put(abs, modMs > 0 ? modMs : f.lastModified());
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    private static void collectViaShell(java.util.Map<String, File> out, java.util.Map<String, Long> mtimeMap) {
        try {
            String cmd = "find /storage/emulated/0/Download /storage/emulated/0/Documents "
                    + "-maxdepth 3 -type f \\( -iname '*.apk' -o -iname '*.apks' -o -iname '*.apkm' "
                    + "-o -iname '*.xapk' -o -iname '*.zip' -o -iname '*.rar' -o -iname '*.7z' \\) "
                    + "-not -path '*/FastInstaller_Backups/*' -exec stat -c '%Y %n' {} + 2>/dev/null "
                    + "| sort -rn | head -n 30";
            Process p = new ProcessBuilder("su", "-c", cmd).start();
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    int sp = line.indexOf(' ');
                    if (sp <= 0 || sp + 1 >= line.length()) continue;
                    long modMs = 0L;
                    try { modMs = Long.parseLong(line.substring(0, sp)) * 1000L; } catch (NumberFormatException ignored) {}
                    String path = line.substring(sp + 1).trim();
                    File f = new File(path);
                    if (isInstallableName(f.getName()) && !out.containsKey(f.getAbsolutePath())) {
                        out.put(f.getAbsolutePath(), f);
                        mtimeMap.put(f.getAbsolutePath(), modMs);
                    }
                }
            }
            p.waitFor();
        } catch (Throwable ignored) {}
    }

    private static boolean isInstallableName(String name) {
        String low = name.toLowerCase(Locale.US);
        return low.endsWith(".apk")
                || low.endsWith(".apks")
                || low.endsWith(".apkm")
                || low.endsWith(".xapk")
                || low.endsWith(".zip")
                || low.endsWith(".rar")
                || low.endsWith(".7z");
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
}
