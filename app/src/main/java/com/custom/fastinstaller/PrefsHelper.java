package com.custom.fastinstaller;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.service.XposedService;
import io.github.libxposed.service.XposedServiceHelper;

public final class PrefsHelper {
    public static final String PREFS_NAME = "fast_installer_prefs";
    public static final String KEY_INTERCEPT_ENABLED = "intercept_enabled";
    public static final String KEY_SPOOF_PLAY_STORE = "spoof_play_store";
    public static final String KEY_ALLOW_DOWNGRADE = "allow_downgrade";
    public static final String KEY_GRANT_PERMISSIONS = "grant_permissions";
    public static final String KEY_DELETE_AFTER = "delete_after_install";
    public static final String KEY_INSTANT_COMMIT = "instant_commit";
    public static final String KEY_BACKUP_BEFORE_UPDATE = "backup_before_update";
    public static final String KEY_BATCH_ARCHIVE = "batch_archive_install";
    public static final String KEY_DEXOPT_ENABLED = "dexopt_enabled";
    public static final String KEY_DEXOPT_MODE = "dexopt_mode";
    public static final String KEY_TEST_ONLY = "test_only";
    public static final String KEY_DONT_KILL = "dont_kill";
    public static final String KEY_UPDATE_OWNERSHIP = "update_ownership";
    public static final String KEY_HYPEROS_FALLBACK = "hyperos_installer_fallback";
    public static final String KEY_INSTALL_USER = "install_user";
    public static final String KEY_INSTALL_BACKEND = "install_backend";

    // Unified PlaySourceSpoof + Detach keys (synced via libxposed RemotePreferences)
    public static final String DEFAULT_SPOOF_PACKAGE = "com.android.vending";
    public static final String KEY_SPOOF_ENABLED = "spoof_enabled";
    public static final String KEY_SPOOF_PACKAGE = "spoof_package";
    public static final String KEY_EXCLUDED_PACKAGES = "excluded_packages";
    public static final String KEY_EXCLUDED_CSV = "excluded_csv";

    // Local UI appearance keys (not synced to RemotePreferences)
    public static final String KEY_THEME_MODE = "ui_theme_mode";
    public static final String KEY_ACCENT_STYLE = "ui_accent_style";
    public static final String KEY_RECENT_EXPANDED = "ui_recent_expanded";

    private static final String TAG = "FastInstallerPrefs";
    private static volatile XposedService xposedService;
    private static volatile boolean listenerRegistered = false;
    private static volatile Context appCtx;
    private static final java.util.concurrent.CopyOnWriteArrayList<Runnable> bindCallbacks =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    private PrefsHelper() {}

    public static void initXposedService(Context context, Runnable onBindCallback) {
        if (context != null) {
            appCtx = context.getApplicationContext();
        }
        if (onBindCallback != null) {
            bindCallbacks.addIfAbsent(onBindCallback);
        }
        if (listenerRegistered) {
            if (xposedService != null) {
                if (appCtx != null) syncAllToRemote(appCtx);
                if (onBindCallback != null) onBindCallback.run();
            }
            return;
        }
        try {
            XposedServiceHelper.registerListener(new XposedServiceHelper.OnServiceListener() {
                @Override
                public void onServiceBind(XposedService service) {
                    xposedService = service;
                    if (appCtx != null) {
                        syncAllToRemote(appCtx);
                    }
                    for (Runnable cb : bindCallbacks) {
                        try { cb.run(); } catch (Throwable ignored) {}
                    }
                }

                @Override
                public void onServiceDied(XposedService service) {
                    if (xposedService == service) {
                        xposedService = null;
                    }
                    for (Runnable cb : bindCallbacks) {
                        try { cb.run(); } catch (Throwable ignored) {}
                    }
                }
            });
            listenerRegistered = true;
        } catch (Throwable t) {
            listenerRegistered = false;
            Log.w(TAG, "XposedServiceHelper init failed", t);
        }
    }

    public static boolean isLspConnected() {
        return xposedService != null;
    }

    public static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isInterceptEnabled(Context context) {
        return prefs(context).getBoolean(KEY_INTERCEPT_ENABLED, true);
    }

    public static boolean isSpoofPlayStore(Context context) {
        return prefs(context).getBoolean(KEY_SPOOF_PLAY_STORE, true);
    }

    public static boolean isAllowDowngrade(Context context) {
        return prefs(context).getBoolean(KEY_ALLOW_DOWNGRADE, true);
    }

    public static boolean isGrantPermissions(Context context) {
        return prefs(context).getBoolean(KEY_GRANT_PERMISSIONS, false);
    }

    public static boolean isDeleteAfter(Context context) {
        return prefs(context).getBoolean(KEY_DELETE_AFTER, false);
    }

    public static boolean isSpoofEnabled(Context context) {
        return prefs(context).getBoolean(KEY_SPOOF_ENABLED, true);
    }

    public static boolean isInstantCommit(Context context) {
        return prefs(context).getBoolean(KEY_INSTANT_COMMIT, true);
    }

    public static boolean isBackupBeforeUpdate(Context context) {
        return prefs(context).getBoolean(KEY_BACKUP_BEFORE_UPDATE, false);
    }

    public static boolean isBatchArchive(Context context) {
        return prefs(context).getBoolean(KEY_BATCH_ARCHIVE, true);
    }

    public static boolean isDexoptEnabled(Context context) {
        return !"off".equals(getDexoptMode(context));
    }

    public static String getDexoptMode(Context context) {
        SharedPreferences p = prefs(context);
        if (p.contains(KEY_DEXOPT_MODE)) {
            String m = p.getString(KEY_DEXOPT_MODE, "off");
            if ("verify".equals(m) || "speed-profile".equals(m) || "speed".equals(m) || "everything".equals(m)) {
                return m;
            }
            return "off";
        }
        return p.getBoolean(KEY_DEXOPT_ENABLED, false) ? "speed-profile" : "off";
    }

    public static void setDexoptMode(Context context, String mode) {
        String clean = ("verify".equals(mode) || "speed-profile".equals(mode)
                || "speed".equals(mode) || "everything".equals(mode)) ? mode : "off";
        prefs(context).edit()
                .putString(KEY_DEXOPT_MODE, clean)
                .putBoolean(KEY_DEXOPT_ENABLED, !"off".equals(clean))
                .apply();
    }

    public static boolean isTestOnly(Context context) {
        return prefs(context).getBoolean(KEY_TEST_ONLY, false);
    }

    public static boolean isDontKill(Context context) {
        return prefs(context).getBoolean(KEY_DONT_KILL, false);
    }

    public static boolean isUpdateOwnership(Context context) {
        return prefs(context).getBoolean(KEY_UPDATE_OWNERSHIP, false);
    }

    public static boolean isHyperosFallback(Context context) {
        return prefs(context).getBoolean(KEY_HYPEROS_FALLBACK, true);
    }

    public static String getInstallUser(Context context) {
        String u = prefs(context).getString(KEY_INSTALL_USER, "0");
        return (u == null || u.trim().isEmpty()) ? "0" : u.trim();
    }

    public static void setInstallUser(Context context, String userId) {
        String clean = (userId == null || userId.trim().isEmpty()) ? "0" : userId.trim();
        prefs(context).edit().putString(KEY_INSTALL_USER, clean).apply();
    }

    public static String getInstallBackend(Context context) {
        String b = prefs(context).getString(KEY_INSTALL_BACKEND, "auto");
        return (b == null || b.trim().isEmpty()) ? "auto" : b.trim();
    }

    public static void setInstallBackend(Context context, String backend) {
        String clean = (backend == null || backend.trim().isEmpty()) ? "auto" : backend.trim();
        prefs(context).edit().putString(KEY_INSTALL_BACKEND, clean).apply();
    }

    public static void setInterceptEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_INTERCEPT_ENABLED, enabled).apply();
        syncBoolean(KEY_INTERCEPT_ENABLED, enabled);
    }

    public static void setInstantCommit(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_INSTANT_COMMIT, enabled).apply();
        syncBoolean(KEY_INSTANT_COMMIT, enabled);
    }

    public static void setSpoofEnabled(Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_SPOOF_ENABLED, enabled).apply();
        if (xposedService == null && context != null) {
            initXposedService(context, null);
        } else {
            syncBoolean(KEY_SPOOF_ENABLED, enabled);
        }
    }

    public static String getSpoofPackage(Context context) {
        String pkg = prefs(context).getString(KEY_SPOOF_PACKAGE, DEFAULT_SPOOF_PACKAGE);
        if (pkg == null || pkg.trim().isEmpty()) return DEFAULT_SPOOF_PACKAGE;
        return pkg.trim();
    }

    public static void setSpoofPackage(Context context, String packageName) {
        String clean = sanitizePackageName(packageName);
        prefs(context).edit().putString(KEY_SPOOF_PACKAGE, clean).apply();
        syncString(KEY_SPOOF_PACKAGE, clean);
    }

    public static String sanitizePackageName(String raw) {
        if (raw == null) return DEFAULT_SPOOF_PACKAGE;
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || !trimmed.matches("[a-zA-Z0-9._]+")) {
            return DEFAULT_SPOOF_PACKAGE;
        }
        return trimmed;
    }

    public static Set<String> getExcludedPackages(Context context) {
        Set<String> set = prefs(context).getStringSet(KEY_EXCLUDED_PACKAGES, null);
        return set == null ? new HashSet<>() : new HashSet<>(set);
    }

    public static void setExcludedPackages(Context context, Set<String> packages) {
        Set<String> copy = new HashSet<>(packages);
        prefs(context).edit().putStringSet(KEY_EXCLUDED_PACKAGES, copy).apply();
        syncPackageSet(KEY_EXCLUDED_PACKAGES, KEY_EXCLUDED_CSV, copy);
    }

    public static void syncAllToRemote(Context context) {
        XposedService service = xposedService;
        if (service == null || context == null) return;
        try {
            SharedPreferences local = prefs(context);
            SharedPreferences.Editor ed = service.getRemotePreferences(PREFS_NAME).edit();
            ed.putBoolean(KEY_INTERCEPT_ENABLED, local.getBoolean(KEY_INTERCEPT_ENABLED, true));
            ed.putBoolean(KEY_INSTANT_COMMIT, local.getBoolean(KEY_INSTANT_COMMIT, true));
            ed.putBoolean(KEY_SPOOF_ENABLED, local.getBoolean(KEY_SPOOF_ENABLED, true));
            ed.putString(KEY_SPOOF_PACKAGE, getSpoofPackage(context));
            Set<String> excl = local.getStringSet(KEY_EXCLUDED_PACKAGES, null);
            Set<String> exclCopy = excl == null ? new HashSet<>() : new HashSet<>(excl);
            ed.putStringSet(KEY_EXCLUDED_PACKAGES, exclCopy);
            ed.putString(KEY_EXCLUDED_CSV, String.join(",", exclCopy));
            ed.apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to sync all remote prefs", t);
        }
    }

    private static void syncBoolean(String key, boolean value) {
        XposedService service = xposedService;
        if (service == null) return;
        try {
            service.getRemotePreferences(PREFS_NAME).edit().putBoolean(key, value).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to sync boolean: " + key, t);
        }
    }

    private static void syncString(String key, String value) {
        XposedService service = xposedService;
        if (service == null) return;
        try {
            service.getRemotePreferences(PREFS_NAME).edit().putString(key, value).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to sync string: " + key, t);
        }
    }

    private static void syncPackageSet(String setKey, String csvKey, Set<String> values) {
        XposedService service = xposedService;
        if (service == null) return;
        try {
            service.getRemotePreferences(PREFS_NAME).edit()
                    .putStringSet(setKey, new HashSet<>(values))
                    .putString(csvKey, String.join(",", values))
                    .apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to sync package set: " + setKey, t);
        }
    }

    public static void addInstallHistory(
            Context context, String pkg, String label, String version, String backend, boolean ok, String note) {
        if (context == null) return;
        try {
            SharedPreferences p = prefs(context);
            org.json.JSONArray old = new org.json.JSONArray(p.getString("install_history_json", "[]"));
            org.json.JSONObject entry = new org.json.JSONObject()
                    .put("pkg", pkg != null ? pkg : "")
                    .put("label", label != null ? label : "")
                    .put("ver", version != null ? version : "")
                    .put("backend", backend != null ? backend : "")
                    .put("ok", ok)
                    .put("note", note != null && note.length() > 120 ? note.substring(0, 120) : (note != null ? note : ""))
                    .put("ts", System.currentTimeMillis());
            org.json.JSONArray next = new org.json.JSONArray();
            next.put(entry);
            int keep = Math.min(old.length(), 29);
            for (int i = 0; i < keep; i++) {
                next.put(old.getJSONObject(i));
            }
            p.edit().putString("install_history_json", next.toString()).apply();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save install history", t);
        }
    }

    public static org.json.JSONArray getInstallHistory(Context context) {
        try {
            return new org.json.JSONArray(prefs(context).getString("install_history_json", "[]"));
        } catch (Throwable t) {
            return new org.json.JSONArray();
        }
    }

    public static void clearInstallHistory(Context context) {
        if (context == null) return;
        prefs(context).edit().remove("install_history_json").apply();
    }

    public static String getThemeMode(Context context) {
        String v = prefs(context).getString(KEY_THEME_MODE, "obsidian");
        if ("oled".equals(v) || "light".equals(v)) return v;
        return "obsidian";
    }

    public static void setThemeMode(Context context, String mode) {
        String clean = ("oled".equals(mode) || "light".equals(mode)) ? mode : "obsidian";
        prefs(context).edit().putString(KEY_THEME_MODE, clean).apply();
    }

    public static String getAccentStyle(Context context) {
        String v = prefs(context).getString(KEY_ACCENT_STYLE, "ice");
        if ("indigo".equals(v) || "emerald".equals(v) || "dynamic".equals(v)) return v;
        return "ice";
    }

    public static void setAccentStyle(Context context, String style) {
        String clean = ("indigo".equals(style) || "emerald".equals(style) || "dynamic".equals(style)) ? style : "ice";
        prefs(context).edit().putString(KEY_ACCENT_STYLE, clean).apply();
    }

    public static boolean isRecentFilesExpanded(Context context) {
        return prefs(context).getBoolean(KEY_RECENT_EXPANDED, false);
    }

    public static void setRecentFilesExpanded(Context context, boolean expanded) {
        prefs(context).edit().putBoolean(KEY_RECENT_EXPANDED, expanded).apply();
    }
}
