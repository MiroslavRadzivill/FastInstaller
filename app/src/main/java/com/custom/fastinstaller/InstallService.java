package com.custom.fastinstaller;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class InstallService extends Service {

    private static final String CHANNEL_PROGRESS = "fast_install_progress_live";
    private static final String CHANNEL_PROGRESS_OLD = "fast_install_progress";
    private static final String CHANNEL_RESULT = "fast_install_result";
    private static final int NOTIF_PROGRESS_ID = 7001;
    private static final int NOTIF_RESULT_BASE = 7100;

    private static final int COLOR_ACTIVE = 0xFF2563EB;
    private static final int COLOR_SUCCESS = 0xFF16A34A;
    private static final int COLOR_ERROR = 0xFFDC2626;

    public interface Listener {
        void onProgress(int pct, String stage);
        void onSuccess(String message, String packageName);
        void onError(String message);
    }

    public static final class InstallJob {
        public final PackageInspector.ParsedPackage parsedPkg;
        public final List<Uri> batchUris;
        public final RootInstaller.Options opts;
        public final boolean deleteAfter;
        public final boolean doBackup;
        public final boolean uninstallBeforeInstall;
        public final int queueCount;
        public final String appName;
        public final String packageName;
        public final PackageInspector.InstallState installState;
        public final Bitmap iconBitmap;
        public final String realFilePath;
        public final String versionSummary;
        public final long totalSizeBytes;

        public InstallJob(
                PackageInspector.ParsedPackage parsedPkg,
                List<Uri> batchUris,
                RootInstaller.Options opts,
                boolean deleteAfter,
                boolean doBackup,
                int queueCount
        ) {
            this(parsedPkg, batchUris, opts, deleteAfter, doBackup, queueCount, false);
        }

        public InstallJob(
                PackageInspector.ParsedPackage parsedPkg,
                List<Uri> batchUris,
                RootInstaller.Options opts,
                boolean deleteAfter,
                boolean doBackup,
                int queueCount,
                boolean uninstallBeforeInstall
        ) {
            this.parsedPkg = parsedPkg;
            this.batchUris = new ArrayList<>(batchUris);
            this.opts = opts;
            this.deleteAfter = deleteAfter;
            this.doBackup = doBackup;
            this.uninstallBeforeInstall = uninstallBeforeInstall;
            this.queueCount = queueCount;
            this.appName = (parsedPkg.appName != null && !parsedPkg.appName.isEmpty())
                    ? parsedPkg.appName : parsedPkg.packageName;
            this.packageName = parsedPkg.packageName;
            this.installState = parsedPkg.installState;
            this.iconBitmap = drawableToBitmap(parsedPkg.icon);
            this.realFilePath = parsedPkg.realFilePath;
            this.totalSizeBytes = parsedPkg.totalSizeBytes;
            if (parsedPkg.installState != PackageInspector.InstallState.NEW
                    && parsedPkg.installedVersionName != null) {
                this.versionSummary = parsedPkg.installedVersionName + " → " + parsedPkg.versionName;
            } else {
                this.versionSummary = parsedPkg.versionName;
            }
        }
    }

    private static final ConcurrentLinkedQueue<InstallJob> QUEUE = new ConcurrentLinkedQueue<>();
    private static final AtomicInteger NOTIF_SEQ = new AtomicInteger(0);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Listener activeListener;
    private static volatile InstallJob currentJob;

    private ExecutorService executor;
    private boolean isRunning = false;

    public static void setListener(Listener listener) {
        activeListener = listener;
    }

    public static void clearListener(Listener listener) {
        if (activeListener == listener) {
            activeListener = null;
        }
    }

    public static void submit(Context context, InstallJob job) {
        QUEUE.add(job);
        Intent intent = new Intent(context, InstallService.class);
        if (Build.VERSION.SDK_INT >= 26) {
            context.startForegroundService(intent);
        } else {
            context.startService(intent);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        executor = Executors.newSingleThreadExecutor();
        ensureChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        InstallJob peek = currentJob != null ? currentJob : QUEUE.peek();
        String title = peek != null ? getString(R.string.notif_installing_title, peek.appName) : getString(R.string.app_name);
        Notification n = buildProgressNotification(peek, title, getString(R.string.notif_preparing), 0);
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_PROGRESS_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(NOTIF_PROGRESS_ID, n);
        }
        drainQueue();
        return START_NOT_STICKY;
    }

    private synchronized void drainQueue() {
        if (isRunning) return;
        isRunning = true;
        executor.execute(() -> {
            try {
                InstallJob job;
                while ((job = QUEUE.poll()) != null) {
                    currentJob = job;
                    runJob(job);
                    currentJob = null;
                }
            } finally {
                synchronized (InstallService.this) {
                    isRunning = false;
                }
                MAIN.post(() -> {
                    if (QUEUE.isEmpty()) {
                        if (Build.VERSION.SDK_INT >= 24) {
                            stopForeground(STOP_FOREGROUND_REMOVE);
                        } else {
                            @SuppressWarnings("deprecation")
                            boolean dummy = true;
                            stopForeground(dummy);
                        }
                        stopSelf();
                    } else {
                        drainQueue();
                    }
                });
            }
        });
    }

    private void runJob(InstallJob job) {
        PackageInspector.ParsedPackage parsedPkg = job.parsedPkg;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        long startMs = System.currentTimeMillis();
        long[] lastNotifUpdate = {0L};
        int[] lastPct = {-1};

        RootInstaller.Callback cb = (pct, stage) -> {
            long now = System.currentTimeMillis();
            boolean milestone = (pct == 0 || pct >= 92 || Math.abs(pct - lastPct[0]) >= 5);
            if (nm != null && (now - lastNotifUpdate[0] >= 180 || milestone)) {
                lastNotifUpdate[0] = now;
                lastPct[0] = pct;
                nm.notify(NOTIF_PROGRESS_ID, buildProgressNotification(job, getString(R.string.notif_installing_title, job.appName), stage, pct));
            }
            Listener l = activeListener;
            if (l != null) {
                MAIN.post(() -> l.onProgress(pct, stage));
            }
        };

        boolean preserveTempForRetry = false;
        try {
            if (job.uninstallBeforeInstall && parsedPkg.packageName != null && !parsedPkg.packageName.isEmpty()) {
                RootInstaller.uninstallKeepingData(this, parsedPkg.packageName, job.opts.targetUser, cb);
            }

            if (job.batchUris.size() > 1) {
                int total = job.batchUris.size();
                for (int i = 0; i < total; i++) {
                    int idx = i + 1;
                    PackageInspector.ParsedPackage item = PackageInspector.inspect(this, job.batchUris.get(i));
                    try {
                        if (job.doBackup && item.installState != PackageInspector.InstallState.NEW) {
                            RootInstaller.backupInstalledApp(this, item.packageName, item.installedVersionCode, cb);
                        }
                        RootInstaller.install(this, item, job.opts,
                                (pct, st) -> cb.onProgress(pct, "[" + idx + "/" + total + "] " + item.appName + ": " + st));
                        if (!item.obbEntries.isEmpty() || !item.extractedObbFiles.isEmpty()) {
                            RootInstaller.installObbFiles(item, cb);
                        }
                    } finally {
                        InstallActivity.cleanupParsedPackage(item);
                    }
                }
            } else if (parsedPkg.batchApkFiles.size() > 1) {
                int total = parsedPkg.batchApkFiles.size();
                for (int i = 0; i < total; i++) {
                    int idx = i + 1;
                    PackageInspector.ParsedPackage item = PackageInspector.inspect(this, Uri.fromFile(parsedPkg.batchApkFiles.get(i)));
                    try {
                        if (job.doBackup && item.installState != PackageInspector.InstallState.NEW) {
                            RootInstaller.backupInstalledApp(this, item.packageName, item.installedVersionCode, cb);
                        }
                        RootInstaller.install(this, item, job.opts,
                                (pct, st) -> cb.onProgress(pct, "[" + idx + "/" + total + "] " + item.appName + ": " + st));
                    } finally {
                        InstallActivity.cleanupParsedPackage(item);
                    }
                }
            } else if (parsedPkg.batchZipEntries.size() > 1) {
                int total = parsedPkg.batchZipEntries.size();
                for (int i = 0; i < total; i++) {
                    int idx = i + 1;
                    PackageInspector.SplitEntryInfo entry = parsedPkg.batchZipEntries.get(i);
                    PackageInspector.ParsedPackage item = new PackageInspector.ParsedPackage();
                    item.sourceFile = parsedPkg.sourceFile;
                    item.nativeLibDir = parsedPkg.nativeLibDir;
                    item.is7zStreamArchive = parsedPkg.is7zStreamArchive;
                    item.isSplitArchive = !parsedPkg.is7zStreamArchive;
                    item.splitEntries.add(entry);
                    String shortName = new File(entry.entryName).getName();
                    if (i == 0 && job.doBackup && parsedPkg.installState != PackageInspector.InstallState.NEW) {
                        RootInstaller.backupInstalledApp(this, parsedPkg.packageName, parsedPkg.installedVersionCode, cb);
                    }
                    RootInstaller.install(this, item, job.opts,
                            (pct, st) -> cb.onProgress(pct, "[" + idx + "/" + total + "] " + shortName + ": " + st));
                }
                if (!parsedPkg.obbEntries.isEmpty() || !parsedPkg.extractedObbFiles.isEmpty()) {
                    RootInstaller.installObbFiles(parsedPkg, cb);
                }
            } else {
                if (job.doBackup && parsedPkg.installState != PackageInspector.InstallState.NEW) {
                    RootInstaller.backupInstalledApp(this, parsedPkg.packageName, parsedPkg.installedVersionCode, cb);
                }
                RootInstaller.install(this, parsedPkg, job.opts, cb);
                if (!parsedPkg.obbEntries.isEmpty() || !parsedPkg.extractedObbFiles.isEmpty()) {
                    RootInstaller.installObbFiles(parsedPkg, cb);
                }
            }

            boolean fileDeleted = false;
            if (job.deleteAfter && parsedPkg.realFilePath != null) {
                fileDeleted = new File(parsedPkg.realFilePath).delete();
            }

            long elapsedMs = System.currentTimeMillis() - startMs;
            String elapsedStr = formatElapsed(elapsedMs);
            String sizeStr = formatSize(job.totalSizeBytes);

            String doneMsg = job.queueCount > 1
                    ? getString(R.string.notif_queue_done, job.queueCount, elapsedStr)
                    : (job.installState == PackageInspector.InstallState.UPDATE
                            ? getString(R.string.notif_updated_in, elapsedStr)
                            : getString(R.string.notif_installed_in, elapsedStr));

            String notifTitle = job.queueCount > 1
                    ? getString(R.string.notif_apps_installed, job.queueCount)
                    : getString(job.installState == PackageInspector.InstallState.UPDATE ? R.string.notif_updated_app : R.string.notif_installed_app, job.appName);

            StringBuilder shortText = new StringBuilder();
            if (job.versionSummary != null && !job.versionSummary.isEmpty()) {
                shortText.append(job.versionSummary).append(" • ");
            }
            shortText.append(sizeStr).append(" • ").append(elapsedStr);

            StringBuilder bigText = new StringBuilder(shortText);
            if (job.packageName != null && !job.packageName.isEmpty()) {
                bigText.append('\n').append(job.packageName);
            }
            if (fileDeleted) {
                bigText.append("\n").append(getString(R.string.notif_source_deleted));
            }

            postResultNotification(job, notifTitle, shortText.toString(), bigText.toString(), job.packageName, true, fileDeleted);

            Listener l = activeListener;
            if (l != null) {
                MAIN.post(() -> l.onSuccess(doneMsg, job.packageName));
            }
        } catch (Throwable t) {
            String err = t.getMessage() != null ? t.getMessage() : getString(R.string.notif_unknown_error);
            Listener l = activeListener;
            if (l != null && RootInstaller.isSignatureConflictError(err)) {
                preserveTempForRetry = true;
            }
            String elapsedStr = formatElapsed(System.currentTimeMillis() - startMs);
            postResultNotification(
                    job,
                    getString(R.string.notif_error_title, job.appName),
                    err,
                    err + "\n" + getString(R.string.notif_error_pkg_line, job.packageName != null ? job.packageName : "—", elapsedStr),
                    null,
                    false,
                    false
            );
            if (l != null) {
                MAIN.post(() -> l.onError(err));
            }
        } finally {
            if (!preserveTempForRetry) {
                InstallActivity.cleanupParsedPackage(parsedPkg);
            }
        }
    }

    private void ensureChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;

        try {
            nm.deleteNotificationChannel(CHANNEL_PROGRESS_OLD);
        } catch (Throwable ignored) {}

        NotificationChannel progress = new NotificationChannel(
                CHANNEL_PROGRESS,
                getString(R.string.notif_channel_progress),
                NotificationManager.IMPORTANCE_DEFAULT
        );
        progress.setSound(null, null);
        progress.enableVibration(false);
        progress.enableLights(false);
        progress.setShowBadge(false);
        nm.createNotificationChannel(progress);

        NotificationChannel result = new NotificationChannel(
                CHANNEL_RESULT,
                getString(R.string.notif_channel_result),
                NotificationManager.IMPORTANCE_HIGH
        );
        nm.createNotificationChannel(result);
    }

    private Notification buildProgressNotification(InstallJob job, String title, String text, int pct) {
        int clampedPct = Math.max(0, Math.min(100, pct));
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_PROGRESS)
                : new Notification.Builder(this);

        Intent openSheet = new Intent(this, InstallActivity.class);
        openSheet.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent contentPi = PendingIntent.getActivity(this, NOTIF_PROGRESS_ID, openSheet, piFlags);

        b.setSmallIcon(R.drawable.ic_stat_install)
                .setColor(COLOR_ACTIVE)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(contentPi)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setOnlyAlertOnce(true);

        if (job != null && job.iconBitmap != null) {
            b.setLargeIcon(job.iconBitmap);
        }
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }

        if (Build.VERSION.SDK_INT >= 36) {
            Bundle extras = new Bundle();
            extras.putBoolean("android.requestPromotedOngoing", true);
            b.addExtras(extras);
            b.setShortCriticalText(clampedPct > 0 ? (clampedPct + "%") : "APK");

            Notification.ProgressStyle ps = new Notification.ProgressStyle()
                    .setStyledByProgress(true)
                    .setProgress(clampedPct)
                    .setProgressIndeterminate(clampedPct <= 0)
                    .addProgressSegment(new Notification.ProgressStyle.Segment(100).setColor(COLOR_ACTIVE));
            b.setStyle(ps);
        } else {
            b.setProgress(100, clampedPct, clampedPct <= 0);
        }

        return b.build();
    }

    private void postResultNotification(
            InstallJob job,
            String title,
            String shortText,
            String bigText,
            String launchPkg,
            boolean success,
            boolean alreadyDeleted
    ) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;

        int notifId = NOTIF_RESULT_BASE + NOTIF_SEQ.incrementAndGet();
        int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

        Intent tapIntent = null;
        if (success && launchPkg != null) {
            tapIntent = getPackageManager().getLaunchIntentForPackage(launchPkg);
        }
        if (tapIntent == null && launchPkg != null) {
            tapIntent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + launchPkg));
        }
        if (tapIntent == null) {
            tapIntent = new Intent(this, MainActivity.class);
        }
        tapIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent tapPi = PendingIntent.getActivity(this, NOTIF_SEQ.incrementAndGet(), tapIntent, piFlags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_RESULT)
                : new Notification.Builder(this);

        b.setSmallIcon(success ? R.drawable.ic_stat_done : R.drawable.ic_stat_install)
                .setColor(success ? COLOR_SUCCESS : COLOR_ERROR)
                .setContentTitle(title)
                .setContentText(shortText)
                .setStyle(new Notification.BigTextStyle().bigText(bigText))
                .setAutoCancel(true)
                .setContentIntent(tapPi);

        if (job != null && job.iconBitmap != null) {
            b.setLargeIcon(job.iconBitmap);
        }
        if (Build.VERSION.SDK_INT < 26) {
            b.setPriority(Notification.PRIORITY_HIGH);
        }

        if (success && launchPkg != null) {
            Intent launchIntent = getPackageManager().getLaunchIntentForPackage(launchPkg);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                PendingIntent openPi = PendingIntent.getActivity(this, NOTIF_SEQ.incrementAndGet(), launchIntent, piFlags);
                b.addAction(new Notification.Action.Builder(null, getString(R.string.notif_action_open), openPi).build());
            }

            Intent detailsIntent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + launchPkg)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent detailsPi = PendingIntent.getActivity(this, NOTIF_SEQ.incrementAndGet(), detailsIntent, piFlags);
            b.addAction(new Notification.Action.Builder(null, getString(R.string.notif_action_app_info), detailsPi).build());
        }

        if (success && !alreadyDeleted && job != null && job.realFilePath != null) {
            File apkFile = new File(job.realFilePath);
            if (apkFile.exists()) {
                Intent delIntent = new Intent(this, InstallActionReceiver.class);
                delIntent.setAction(InstallActionReceiver.ACTION_DELETE_APK);
                delIntent.putExtra(InstallActionReceiver.EXTRA_FILE_PATH, job.realFilePath);
                delIntent.putExtra(InstallActionReceiver.EXTRA_NOTIF_ID, notifId);
                PendingIntent delPi = PendingIntent.getBroadcast(
                        this,
                        NOTIF_SEQ.incrementAndGet(),
                        delIntent,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
                );
                b.addAction(new Notification.Action.Builder(null, getString(R.string.notif_action_delete_apk), delPi).build());
            }
        }

        nm.notify(notifId, b.build());
    }

    private static Bitmap drawableToBitmap(Drawable drawable) {
        if (drawable == null) return null;
        try {
            if (drawable instanceof BitmapDrawable) {
                Bitmap src = ((BitmapDrawable) drawable).getBitmap();
                if (src != null && !src.isRecycled()) {
                    if (src.getWidth() > 160 || src.getHeight() > 160) {
                        return Bitmap.createScaledBitmap(src, 144, 144, true);
                    }
                    Bitmap copy = src.copy(Bitmap.Config.ARGB_8888, false);
                    return copy != null ? copy : src;
                }
            }
            int w = drawable.getIntrinsicWidth() > 0 ? Math.min(drawable.getIntrinsicWidth(), 144) : 128;
            int h = drawable.getIntrinsicHeight() > 0 ? Math.min(drawable.getIntrinsicHeight(), 144) : 128;
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            drawable.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
            drawable.draw(canvas);
            return bmp;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private String formatElapsed(long ms) {
        if (ms < 1000) return getString(R.string.unit_ms, ms);
        return getString(R.string.unit_sec, ms / 1000.0);
    }

    private String formatSize(long bytes) {
        if (bytes < 1024 * 1024) {
            return getString(R.string.unit_kb, bytes / 1024.0);
        }
        return getString(R.string.unit_mb, bytes / (1024.0 * 1024.0));
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
