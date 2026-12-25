package com.custom.fastinstaller;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Strictly read-only, signature-protected ContentProvider exposing safe install
 * history and source-spoof clues for Read-Only Causal Bus v1.
 */
public class CausalBusProvider extends ContentProvider {
    private static final String METHOD_QUERY_V1 = "causal.v1.query";
    private static final String EXTRA_JSON = "json";
    private static final int SCHEMA_V1 = 1;
    private static final String SOURCE = "fast_installer";
    private static final long ONE_DAY_MS = 24L * 60L * 60L * 1000L;

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        if (!METHOD_QUERY_V1.equals(method)) return null;
        Context ctx = getContext();
        if (ctx == null) return null;
        long nowMs = System.currentTimeMillis();
        String targetPkg = arg == null ? "" : arg.trim();

        JSONArray clues = new JSONArray();
        try {
            if (!targetPkg.isEmpty()) {
                boolean foundInHistory = false;
                JSONArray history = PrefsHelper.getInstallHistory(ctx);
                int added = 0;
                for (int i = 0; i < history.length() && added < 3; i++) {
                    JSONObject item = history.optJSONObject(i);
                    if (item == null || !targetPkg.equals(item.optString("pkg", ""))) continue;
                    foundInHistory = true;
                    boolean ok = item.optBoolean("ok", true);
                    String ver = item.optString("ver", "");
                    String backend = item.optString("backend", "");
                    String note = item.optString("note", "");
                    long ts = Math.max(0L, item.optLong("ts", 0L));
                    if (!ok) {
                        String summary = "Сбой установки"
                                + (ver.isEmpty() ? "" : " (" + ver + ")")
                                + (note.isEmpty() ? "" : ": " + note);
                        addClue(clues, "INSTALLER_INSTALL_FAILED", "error", summary, ts);
                    } else {
                        boolean recent = ts > 0L && (nowMs - ts) <= ONE_DAY_MS;
                        String summary = "Установлено"
                                + (backend.isEmpty() ? "" : " через " + backend)
                                + (ver.isEmpty() ? "" : " (" + ver + ")");
                        addClue(clues, "INSTALLER_RECENT_INSTALL", recent ? "warn" : "info", summary, ts);
                    }
                    added++;
                }

                PackageManager pm = ctx.getPackageManager();
                try {
                    PackageInfo pi = pm.getPackageInfo(targetPkg, 0);
                    if (!foundInHistory && pi.lastUpdateTime > 0L && (nowMs - pi.lastUpdateTime) <= ONE_DAY_MS) {
                        addClue(clues, "INSTALLER_RECENT_UPDATE", "warn",
                                "Приложение обновлено менее 24ч назад", pi.lastUpdateTime);
                    }
                } catch (PackageManager.NameNotFoundException ignored) {
                }

                if (Build.VERSION.SDK_INT >= 30) {
                    try {
                        InstallSourceInfo info = pm.getInstallSourceInfo(targetPkg);
                        String installer = info != null ? info.getInstallingPackageName() : null;
                        if (installer != null && !installer.isEmpty()
                                && !"com.android.vending".equals(installer)) {
                            addClue(clues, "INSTALLER_NON_PLAY_SOURCE", "info",
                                    "Источник установки: " + installer, 0L);
                        }
                    } catch (Throwable ignored) {
                    }
                }

                if (PrefsHelper.isSpoofEnabled(ctx)
                        && !PrefsHelper.getExcludedPackages(ctx).contains(targetPkg)) {
                    addClue(clues, "INSTALLER_SPOOF_ACTIVE", "info",
                            "Подмена источника установки активна", 0L);
                }
            } else if (PrefsHelper.isSpoofEnabled(ctx)) {
                addClue(clues, "INSTALLER_SPOOF_ACTIVE", "info",
                        "Подмена источника установки активна", 0L);
            }
        } catch (Throwable ignored) {
            // Best-effort read-only diagnostics.
        }

        try {
            JSONObject root = new JSONObject();
            root.put("schema", SCHEMA_V1);
            root.put("source", SOURCE);
            root.put("package", targetPkg.length() > 128 ? targetPkg.substring(0, 128) : targetPkg);
            root.put("generatedAtMs", nowMs);
            root.put("clues", clues);
            Bundle out = new Bundle();
            out.putString(EXTRA_JSON, root.toString());
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void addClue(JSONArray arr, String code, String severity, String summary, long tsMs) {
        try {
            String trimmed = summary.length() > 200 ? summary.substring(0, 200) : summary;
            JSONObject obj = new JSONObject();
            obj.put("code", code);
            obj.put("severity", severity);
            obj.put("summary", trimmed);
            obj.put("tsMs", Math.max(0L, tsMs));
            arr.put(obj);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
