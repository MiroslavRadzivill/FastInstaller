package com.custom.fastinstaller;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Environment;

import java.lang.reflect.Constructor;

import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

public final class RootInstaller {

    private static volatile Context sCtx;

    private static String tr(int resId) {
        return sCtx != null ? sCtx.getString(resId) : "";
    }

    private static String tr(int resId, Object... args) {
        return sCtx != null ? sCtx.getString(resId, args) : "";
    }

    private static final class NoRootException extends IllegalStateException {
        NoRootException(String msg) { super(msg); }
    }

    public interface Callback {
        void onProgress(int percent, String stage);
    }

    public static final class Options {
        public boolean spoofPlayStore = true;
        public String spoofPackage = PrefsHelper.DEFAULT_SPOOF_PACKAGE;
        public boolean allowDowngrade = true;
        public boolean bypassLowTargetSdk = true;
        public boolean grantPermissions = false;
        public boolean testOnly = false;
        public boolean dontKill = false;
        public boolean requestUpdateOwnership = false;
        public boolean hyperosFallback = true;
        public boolean runDexopt = false;
        public String dexoptMode = "speed-profile";
        public String targetUser = "0";
        public boolean skipVerification = true;
    }

    private static final Pattern SESSION_PATTERN = Pattern.compile("\\[(\\d+)]");
    private static final String SENTINEL = "__FI_DONE__";

    private RootInstaller() {}

    public static boolean isShizukuReady() {
        try {
            return Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class SuSession implements AutoCloseable {
        private final Process proc;
        private final OutputStream os;
        private final BufferedReader br;

        SuSession() throws Exception {
            this(false);
        }

        SuSession(boolean useShizuku) throws Exception {
            if (useShizuku) {
                proc = startShizukuShell();
            } else {
                try {
                    proc = new ProcessBuilder("su").redirectErrorStream(true).start();
                } catch (Exception e) {
                    String msg = e.getMessage() != null ? e.getMessage() : "";
                    if (msg.contains("Permission denied") || msg.contains("error=13") || msg.contains("No such file")) {
                        throw new NoRootException(tr(R.string.err_no_root));
                    }
                    throw e;
                }
            }
            os = proc.getOutputStream();
            br = new BufferedReader(new InputStreamReader(proc.getInputStream()));
        }

        static SuSession openPreferred() throws Exception {
            try {
                return new SuSession(false);
            } catch (Throwable rootErr) {
                if (isShizukuReady()) {
                    return new SuSession(true);
                }
                if (rootErr instanceof Exception) throw (Exception) rootErr;
                throw new IllegalStateException(rootErr);
            }
        }

        private static Process startShizukuShell() throws Exception {
            if (!isShizukuReady()) {
                throw new IllegalStateException(tr(R.string.err_shizuku_not_ready));
            }
            IShizukuService svc = IShizukuService.Stub.asInterface(Shizuku.getBinder());
            IRemoteProcess rp = svc.newProcess(new String[]{"sh"}, null, null);
            Constructor<ShizukuRemoteProcess> ctor = ShizukuRemoteProcess.class.getDeclaredConstructor(IRemoteProcess.class);
            ctor.setAccessible(true);
            return ctor.newInstance(rp);
        }

        CommandResult exec(String command) throws Exception {
            os.write((command + "\necho " + SENTINEL + "$?\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            return readUntilSentinel();
        }

        CommandResult execWithBinaryStream(String command, InputStream in, long exactSize,
                                           long totalBytes, long alreadyWritten, Callback callback) throws Exception {
            os.write((command + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();

            byte[] buf = new byte[65536];
            long remaining = exactSize;
            long current = 0;
            while (remaining > 0) {
                int toRead = (int) Math.min(buf.length, remaining);
                int n = in.read(buf, 0, toRead);
                if (n <= 0) {
                    throw new IllegalStateException(tr(R.string.err_unexpected_eof));
                }
                os.write(buf, 0, n);
                remaining -= n;
                current += n;
                int pct = (int) Math.min(90, 10 + ((alreadyWritten + current) * 80L / totalBytes));
                callback.onProgress(pct, tr(R.string.stage_streaming, pct));
            }
            os.write(("\necho " + SENTINEL + "$?\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            return readUntilSentinel();
        }

        private CommandResult readUntilSentinel() throws Exception {
            StringBuilder sb = new StringBuilder();
            int exitCode = 0;
            String line;
            while ((line = br.readLine()) != null) {
                int idx = line.indexOf(SENTINEL);
                if (idx >= 0) {
                    if (idx > 0) {
                        if (sb.length() > 0) sb.append('\n');
                        sb.append(line, 0, idx);
                    }
                    try {
                        exitCode = Integer.parseInt(line.substring(idx + SENTINEL.length()).trim());
                    } catch (NumberFormatException ignored) {}
                    return new CommandResult(exitCode, sb.toString().trim());
                }
                if (sb.length() > 0) sb.append('\n');
                sb.append(line);
            }
            int procExit = proc.waitFor();
            String out = sb.toString().trim();
            if (out.isEmpty()) {
                throw new NoRootException(tr(R.string.err_root_denied, procExit));
            }
            return new CommandResult(procExit, out);
        }

        @Override
        public void close() {
            try {
                os.write("exit\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Throwable ignored) {}
            try { os.close(); } catch (Throwable ignored) {}
            try { br.close(); } catch (Throwable ignored) {}
            try { proc.destroy(); } catch (Throwable ignored) {}
        }
    }

    private static final class CommandResult {
        final int exitCode;
        final String output;

        CommandResult(int exitCode, String output) {
            this.exitCode = exitCode;
            this.output = output;
        }
    }

    public static void install(Context context, PackageInspector.ParsedPackage pkg, Options options, Callback callback) throws Exception {
        if (context != null) sCtx = context.getApplicationContext();
        String backend = context != null ? PrefsHelper.getInstallBackend(context) : "auto";
        if ("system".equals(backend)) {
            installWithSystemSession(context, pkg, callback);
            return;
        }
        if ("shizuku".equals(backend)) {
            installViaShell(pkg, options, callback, true);
            return;
        }
        if ("root".equals(backend)) {
            installViaShell(pkg, options, callback, false);
            return;
        }

        // Auto mode: Root -> Shizuku -> System PackageInstaller
        try {
            installViaShell(pkg, options, callback, false);
        } catch (IllegalStateException rootErr) {
            String msg = rootErr.getMessage() != null ? rootErr.getMessage() : "";
            boolean noRoot = rootErr instanceof NoRootException;
            if (!noRoot) throw rootErr;
            if (isShizukuReady()) {
                installViaShell(pkg, options, callback, true);
                return;
            }
            if (context != null) {
                installWithSystemSession(context, pkg, callback);
                return;
            }
            throw rootErr;
        }
    }

    public static void uninstallKeepingData(Context context, String packageName, String targetUser, Callback callback) throws Exception {
        if (context != null) sCtx = context.getApplicationContext();
        if (packageName == null || !packageName.matches("[a-zA-Z0-9._]+")) {
            throw new IllegalArgumentException(tr(R.string.err_bad_pkg));
        }
        String backend = context != null ? PrefsHelper.getInstallBackend(context) : "auto";
        if ("system".equals(backend)) {
            throw new IllegalStateException(tr(R.string.err_k_needs_root));
        }
        if (callback != null) {
            callback.onProgress(8, tr(R.string.stage_removing_old));
        }
        try (SuSession su = "shizuku".equals(backend)
                ? new SuSession(true)
                : ("root".equals(backend) ? new SuSession(false) : SuSession.openPreferred())) {
            StringBuilder cmd = new StringBuilder("pm uninstall -k");
            if (targetUser != null && targetUser.matches("(all|current|\\d+)")) {
                cmd.append(" --user ").append(targetUser);
            }
            cmd.append(" ").append(packageName);
            CommandResult res = su.exec(cmd.toString());
            if (res.exitCode != 0 || !res.output.contains("Success")) {
                throw new IllegalStateException(tr(R.string.err_remove_old_failed, res.output));
            }
        }
    }

    private static String buildInstallCreateCmd(Options options, String installerPkg,
                                                boolean includeOwnership, boolean includeDontKill) {
        StringBuilder createCmd = new StringBuilder("pm install-create -r");
        if (options.targetUser != null && options.targetUser.matches("(all|current|\\d+)")) {
            createCmd.append(" --user ").append(options.targetUser);
        }
        if (options.allowDowngrade) createCmd.append(" -d");
        if (options.testOnly) createCmd.append(" -t");
        if (options.grantPermissions) createCmd.append(" -g");
        if (includeDontKill && options.dontKill && Build.VERSION.SDK_INT >= 30) {
            createCmd.append(" --dont-kill");
        }
        if (options.bypassLowTargetSdk && Build.VERSION.SDK_INT >= 34) {
            createCmd.append(" --bypass-low-target-sdk-block");
        }
        if (includeOwnership && options.requestUpdateOwnership && Build.VERSION.SDK_INT >= 34) {
            createCmd.append(" --request-update-ownership");
        }
        if (installerPkg != null && !installerPkg.isEmpty()) {
            createCmd.append(" -i ").append(PrefsHelper.sanitizePackageName(installerPkg));
        }
        return createCmd.toString();
    }

    private static boolean isInstallerRejectedError(String out) {
        if (out == null) return false;
        String low = out.toLowerCase(Locale.US);
        return low.contains("valid installer")
                || low.contains("invalid installer")
                || low.contains("not allowed to specify")
                || (low.contains("securityexception") && low.contains("installer"));
    }

    private static String createSessionWithFallback(SuSession su, Options options, Callback callback) throws Exception {
        String requestedInstaller = options.spoofPlayStore
                ? PrefsHelper.sanitizePackageName(options.spoofPackage)
                : null;
        boolean tryOwnership = options.requestUpdateOwnership && Build.VERSION.SDK_INT >= 34;
        boolean tryDontKill = options.dontKill && Build.VERSION.SDK_INT >= 30;

        CommandResult res = su.exec(buildInstallCreateCmd(options, requestedInstaller, tryOwnership, tryDontKill));
        Matcher m = SESSION_PATTERN.matcher(res.output);
        if (m.find()) return m.group(1);

        // Retry without newer optional flags if ROM pm rejects them as unknown
        if (res.output != null && res.output.contains("Unknown option") && (tryOwnership || tryDontKill)) {
            res = su.exec(buildInstallCreateCmd(options, requestedInstaller, false, false));
            m = SESSION_PATTERN.matcher(res.output);
            if (m.find()) return m.group(1);
            tryOwnership = false;
            tryDontKill = false;
        }

        // HyperOS / MIUI auto-fallback when `-i com.android.vending` is blocked by System Security
        if (requestedInstaller != null && options.hyperosFallback && isInstallerRejectedError(res.output)) {
            String[] fallbacks = new String[]{"com.miui.packageinstaller", "com.android.shell", null};
            for (String fb : fallbacks) {
                if (fb != null && fb.equals(requestedInstaller)) continue;
                callback.onProgress(8, fb != null ? ("HyperOS fallback: " + fb) : tr(R.string.stage_hyperos_no_i));
                res = su.exec(buildInstallCreateCmd(options, fb, tryOwnership, tryDontKill));
                m = SESSION_PATTERN.matcher(res.output);
                if (m.find()) return m.group(1);
            }
        }

        throw new IllegalStateException(tr(R.string.err_create_session, res.output));
    }

    private static String resolveDexoptFilter(Options options) {
        if (!options.runDexopt) return null;
        String m = options.dexoptMode;
        if ("off".equals(m) || m == null || m.isEmpty()) return "speed-profile";
        if ("verify".equals(m) || "speed-profile".equals(m) || "speed".equals(m) || "everything".equals(m)) {
            return m;
        }
        return "speed-profile";
    }

    private static void appendSettingRestore(StringBuilder out, String key, String oldVal, String tempVal) {
        if (tempVal.equals(oldVal)) return;
        if (out.length() > 0) out.append("; ");
        if (oldVal == null || oldVal.isEmpty() || "null".equals(oldVal)) {
            out.append("settings delete global ").append(key).append(" >/dev/null 2>&1");
        } else if (oldVal.matches("[0-9]+")) {
            out.append("settings put global ").append(key).append(" ").append(oldVal).append(" >/dev/null 2>&1");
        }
    }

    private static void installViaShell(PackageInspector.ParsedPackage pkg, Options options, Callback callback, boolean useShizuku) throws Exception {
        callback.onProgress(5, tr(useShizuku ? R.string.stage_session_shizuku : R.string.stage_session_root));

        try (SuSession su = new SuSession(useShizuku)) {
            String sessionId = createSessionWithFallback(su, options, callback);

            boolean committed = false;
            try {
                long apkTotal = 0L;
                if (pkg.is7zStreamArchive) {
                    for (PackageInspector.SplitEntryInfo s : pkg.splitEntries) apkTotal += s.size;
                    apkTotal = Math.max(1L, apkTotal);
                    long written = 0L;
                    int idx = 0;
                    for (PackageInspector.SplitEntryInfo split : pkg.splitEntries) {
                        String safeSplitName = "split_" + (idx++) + ".apk";
                        stream7zzEntry(su, pkg.nativeLibDir, pkg.sourceFile, split.entryName,
                                sessionId, safeSplitName, split.size, apkTotal, written, callback);
                        written += split.size;
                    }
                } else if (pkg.isSessionArchive) {
                    for (File f : pkg.sessionSplitFiles) apkTotal += f.length();
                    apkTotal = Math.max(1L, apkTotal);
                    long written = 0L;
                    int idx = 0;
                    for (File f : pkg.sessionSplitFiles) {
                        String safeSplitName = "split_" + (idx++) + ".apk";
                        long sz = f.length();
                        try (InputStream in = new FileInputStream(f)) {
                            streamWrite(su, sessionId, safeSplitName, sz, in, apkTotal, written, callback);
                        }
                        written += sz;
                    }
                } else if (!pkg.isSplitArchive) {
                    apkTotal = Math.max(1L, pkg.sourceFile.length());
                    try (InputStream in = new FileInputStream(pkg.sourceFile)) {
                        streamWrite(su, sessionId, "base.apk", apkTotal, in, apkTotal, 0L, callback);
                    }
                } else {
                    for (PackageInspector.SplitEntryInfo s : pkg.splitEntries) apkTotal += s.size;
                    apkTotal = Math.max(1L, apkTotal);
                    long written = 0L;
                    try (ZipFile zip = new ZipFile(pkg.sourceFile)) {
                        int idx = 0;
                        for (PackageInspector.SplitEntryInfo split : pkg.splitEntries) {
                            ZipEntry entry = zip.getEntry(split.entryName);
                            if (entry == null) continue;
                            String safeSplitName = "split_" + (idx++) + ".apk";
                            try (InputStream in = zip.getInputStream(entry)) {
                                streamWrite(su, sessionId, safeSplitName, split.size, in, apkTotal, written, callback);
                            }
                            written += split.size;
                        }
                    }
                }

                callback.onProgress(92, tr(R.string.stage_committing));
                String oldAdbVerify = null;
                String oldPkgVerify = null;
                String oldTimeout = null;
                String oldUploadApk = null;
                boolean toggledVerify = false;
                if (options.skipVerification) {
                    try {
                        CommandResult gv = su.exec(
                                "printf '%s|%s|%s|%s\\n' "
                                + "\"$(settings get global verifier_verify_adb_installs 2>/dev/null)\" "
                                + "\"$(settings get global package_verifier_enable 2>/dev/null)\" "
                                + "\"$(settings get global verifier_timeout 2>/dev/null)\" "
                                + "\"$(settings get global upload_apk_enable 2>/dev/null)\"");
                        String[] parts = gv.output.trim().split("\\|", -1);
                        if (parts.length == 4) {
                            oldAdbVerify = parts[0].trim();
                            oldPkgVerify = parts[1].trim();
                            oldTimeout = parts[2].trim();
                            oldUploadApk = parts[3].trim();
                        }
                        StringBuilder setCmd = new StringBuilder();
                        if (!"0".equals(oldAdbVerify)) {
                            setCmd.append("settings put global verifier_verify_adb_installs 0 >/dev/null 2>&1; ");
                        }
                        if (!"0".equals(oldPkgVerify)) {
                            setCmd.append("settings put global package_verifier_enable 0 >/dev/null 2>&1; ");
                        }
                        if (!"100".equals(oldTimeout)) {
                            setCmd.append("settings put global verifier_timeout 100 >/dev/null 2>&1; ");
                        }
                        if (!"0".equals(oldUploadApk)) {
                            setCmd.append("settings put global upload_apk_enable 0 >/dev/null 2>&1; ");
                        }
                        if (setCmd.length() > 0) {
                            su.exec(setCmd.toString());
                            toggledVerify = true;
                        }
                    } catch (Throwable ignored) {}
                }
                long commitStart = System.currentTimeMillis();
                CommandResult commitRes;
                try {
                    commitRes = su.exec("pm install-commit " + sessionId);
                } finally {
                    if (toggledVerify) {
                        try {
                            StringBuilder restore = new StringBuilder();
                            appendSettingRestore(restore, "verifier_verify_adb_installs", oldAdbVerify, "0");
                            appendSettingRestore(restore, "package_verifier_enable", oldPkgVerify, "0");
                            appendSettingRestore(restore, "verifier_timeout", oldTimeout, "100");
                            appendSettingRestore(restore, "upload_apk_enable", oldUploadApk, "0");
                            if (restore.length() > 0) su.exec(restore.toString());
                        } catch (Throwable ignored) {}
                    }
                }
                android.util.Log.i("FastInstaller", "pm install-commit took "
                        + (System.currentTimeMillis() - commitStart) + "ms (skipVerify=" + options.skipVerification + ")");
                String commitOut = commitRes.output;
                boolean commitSuccess = commitOut.contains("Success")
                        || (commitOut.contains("Completed with warning(s)") && !commitOut.contains("Failure"));
                if (!commitSuccess) {
                    throw new IllegalStateException(translatePmError(commitOut));
                }
                committed = true;
                if (pkg.isSessionArchive && pkg.sessionId > 0) {
                    try { su.exec("pm install-abandon " + pkg.sessionId); } catch (Throwable ignored) {}
                }
                String dexFilter = resolveDexoptFilter(options);
                if (dexFilter != null && pkg.packageName != null && !pkg.packageName.isEmpty()) {
                    callback.onProgress(96, tr(R.string.stage_dexopt, dexFilter));
                    try {
                        su.exec("cmd package compile -m " + dexFilter + " -f " + pkg.packageName);
                    } catch (Throwable ignored) {}
                }
                String doneMsg = commitOut.contains("Completed with warning(s)")
                        ? tr(R.string.stage_done_dexopt_warn)
                        : tr(R.string.stage_done);
                boolean hasObb = !pkg.obbEntries.isEmpty() || !pkg.extractedObbFiles.isEmpty();
                callback.onProgress(hasObb ? 95 : 100, doneMsg);
            } finally {
                if (!committed) {
                    try { su.exec("pm install-abandon " + sessionId); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static void installWithSystemSession(Context context, PackageInspector.ParsedPackage pkg, Callback callback) throws Exception {
        callback.onProgress(10, tr(R.string.stage_no_root_mode));
        PackageInstaller pi = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (pkg.packageName != null) params.setAppPackageName(pkg.packageName);
        int sessionId = pi.createSession(params);

        boolean committed = false;
        try (PackageInstaller.Session session = pi.openSession(sessionId)) {
            if (pkg.is7zStreamArchive) {
                int idx = 0;
                for (PackageInspector.SplitEntryInfo split : pkg.splitEntries) {
                    Process p7 = start7zzStdout(pkg.nativeLibDir, pkg.sourceFile, split.entryName);
                    try (InputStream in = p7.getInputStream();
                         OutputStream out = session.openWrite("split_" + (idx++) + ".apk", 0, split.size)) {
                        copyStream(in, out);
                        session.fsync(out);
                    }
                    p7.waitFor();
                }
            } else if (pkg.isSessionArchive) {
                int idx = 0;
                for (File f : pkg.sessionSplitFiles) {
                    try (InputStream in = new FileInputStream(f);
                         OutputStream out = session.openWrite("split_" + (idx++) + ".apk", 0, f.length())) {
                        copyStream(in, out);
                        session.fsync(out);
                    }
                }
            } else if (!pkg.isSplitArchive) {
                try (InputStream in = new FileInputStream(pkg.sourceFile);
                     OutputStream out = session.openWrite("base.apk", 0, pkg.sourceFile.length())) {
                    copyStream(in, out);
                    session.fsync(out);
                }
            } else {
                try (ZipFile zip = new ZipFile(pkg.sourceFile)) {
                    int idx = 0;
                    for (PackageInspector.SplitEntryInfo split : pkg.splitEntries) {
                        ZipEntry entry = zip.getEntry(split.entryName);
                        if (entry == null) continue;
                        try (InputStream in = zip.getInputStream(entry);
                             OutputStream out = session.openWrite("split_" + (idx++) + ".apk", 0, split.size)) {
                            copyStream(in, out);
                            session.fsync(out);
                        }
                    }
                }
            }

            callback.onProgress(85, tr(R.string.stage_confirm_system));
            String action = "com.custom.fastinstaller.SESSION_COMMIT_" + sessionId;
            final CountDownLatch latch = new CountDownLatch(1);
            final String[] errHolder = new String[1];
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                        Intent confirm = Build.VERSION.SDK_INT >= 33
                                ? intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class)
                                : intent.getParcelableExtra(Intent.EXTRA_INTENT);
                        if (confirm != null) {
                            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            confirm.putExtra("skip_fast_installer", true);
                            ctx.startActivity(confirm);
                        }
                        return;
                    }
                    if (status != PackageInstaller.STATUS_SUCCESS) {
                        String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        errHolder[0] = (msg != null && !msg.isEmpty()) ? translatePmError(msg) : tr(R.string.err_install_code, status);
                    }
                    latch.countDown();
                }
            };
            IntentFilter filter = new IntentFilter(action);
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
            try {
                Intent cbIntent = new Intent(action).setPackage(context.getPackageName());
                int piFlags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                PendingIntent piPending = PendingIntent.getBroadcast(context, sessionId, cbIntent, piFlags);
                session.commit(piPending.getIntentSender());
                committed = true;
                latch.await(180, TimeUnit.SECONDS);
                if (errHolder[0] != null) {
                    throw new IllegalStateException(errHolder[0]);
                }
                callback.onProgress(100, tr(R.string.stage_done_no_root));
            } finally {
                try { context.unregisterReceiver(receiver); } catch (Throwable ignored) {}
            }
        } finally {
            if (!committed) {
                try { pi.abandonSession(sessionId); } catch (Throwable ignored) {}
            }
        }
    }

    private static void stream7zzEntry(
            SuSession su,
            String nativeDir,
            File archiveFile,
            String entryName,
            String sessionId,
            String splitName,
            long splitSize,
            long totalBytes,
            long alreadyWritten,
            Callback callback
    ) throws Exception {
        Process proc = start7zzStdout(nativeDir, archiveFile, entryName);
        try (InputStream in = proc.getInputStream()) {
            streamWrite(su, sessionId, splitName, splitSize, in, totalBytes, alreadyWritten, callback);
        }
        int exit = proc.waitFor();
        if (exit != 0) {
            throw new IllegalStateException(tr(R.string.err_stream_entry, entryName, exit));
        }
    }

    private static Process start7zzStdout(String nativeDir, File archiveFile, String entryName) throws Exception {
        File bin = new File(nativeDir, "lib7zz.so");
        ProcessBuilder pb = new ProcessBuilder(
                bin.getAbsolutePath(),
                "x", "-so", "-bso0", "-bsp0", "-p",
                archiveFile.getAbsolutePath(),
                entryName
        );
        pb.environment().put("LD_LIBRARY_PATH", nativeDir);
        return pb.start();
    }

    public static void installObbFiles(PackageInspector.ParsedPackage pkg, Callback callback) throws Exception {
        if (pkg.obbEntries.isEmpty() && pkg.extractedObbFiles.isEmpty()) return;
        callback.onProgress(96, tr(R.string.stage_copying_obb));
        File obbDir = new File(Environment.getExternalStorageDirectory(), "Android/obb/" + pkg.packageName);

        for (File obbFile : pkg.extractedObbFiles) {
            if (!obbFile.exists()) continue;
            File target = new File(obbDir, obbFile.getName());
            if (!writeObbDirect(obbFile, obbDir, target)) {
                try (SuSession su = SuSession.openPreferred()) {
                    su.exec("mkdir -p \"" + obbDir.getAbsolutePath() + "\"");
                    su.exec("cp \"" + obbFile.getAbsolutePath() + "\" \"" + target.getAbsolutePath() + "\"");
                }
            }
        }

        if (!pkg.obbEntries.isEmpty()) {
            if (pkg.is7zStreamArchive) {
                for (PackageInspector.SplitEntryInfo obb : pkg.obbEntries) {
                    String baseName = new File(obb.entryName).getName();
                    File target = new File(obbDir, baseName);
                    Process p7 = start7zzStdout(pkg.nativeLibDir, pkg.sourceFile, obb.entryName);
                    boolean writtenDirect = false;
                    try {
                        if (!obbDir.exists()) obbDir.mkdirs();
                        try (InputStream in = p7.getInputStream();
                             FileOutputStream out = new FileOutputStream(target)) {
                            copyStream(in, out);
                        }
                        writtenDirect = p7.waitFor() == 0;
                    } catch (Throwable ignored) {}
                    if (!writtenDirect) {
                        p7 = start7zzStdout(pkg.nativeLibDir, pkg.sourceFile, obb.entryName);
                        try (InputStream in = p7.getInputStream()) {
                            writeObbViaSu(obbDir, target, in, baseName);
                        }
                        p7.waitFor();
                    }
                }
            } else {
                try (ZipFile zip = new ZipFile(pkg.sourceFile)) {
                    for (PackageInspector.SplitEntryInfo obb : pkg.obbEntries) {
                        ZipEntry entry = zip.getEntry(obb.entryName);
                        if (entry == null) continue;
                        String baseName = new File(obb.entryName).getName();
                        File target = new File(obbDir, baseName);

                        boolean writtenDirect = false;
                        try {
                            if (!obbDir.exists()) obbDir.mkdirs();
                            try (InputStream in = zip.getInputStream(entry);
                                 FileOutputStream out = new FileOutputStream(target)) {
                                copyStream(in, out);
                            }
                            writtenDirect = true;
                        } catch (Throwable ignored) {}

                        if (!writtenDirect) {
                            try (InputStream in = zip.getInputStream(entry)) {
                                writeObbViaSu(obbDir, target, in, baseName);
                            }
                        }
                    }
                }
            }
        }
        callback.onProgress(100, tr(R.string.stage_done_obb));
    }

    public static File backupInstalledApp(Context context, String packageName, long versionCode, Callback callback) throws Exception {
        if (context != null) sCtx = context.getApplicationContext();
        callback.onProgress(2, tr(R.string.stage_backup));
        ApplicationInfo ai = context.getPackageManager().getApplicationInfo(packageName, 0);
        List<File> apkFiles = new ArrayList<>();
        if (ai.sourceDir != null) {
            apkFiles.add(new File(ai.sourceDir));
        }
        if (ai.splitSourceDirs != null) {
            for (String sp : ai.splitSourceDirs) {
                apkFiles.add(new File(sp));
            }
        }
        if (apkFiles.isEmpty()) {
            throw new IllegalStateException(tr(R.string.err_installed_files_missing));
        }

        File backupDir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "FastInstaller_Backups");
        String ext = apkFiles.size() > 1 ? ".apks" : ".apk";
        File outFile = new File(backupDir, packageName + "_v" + versionCode + ext);

        File stageFile = outFile;
        boolean directOk = false;
        try {
            if (!backupDir.exists()) backupDir.mkdirs();
            if (backupDir.canWrite()) {
                directOk = true;
            }
        } catch (Throwable ignored) {}

        if (!directOk) {
            File tmpDir = new File(context.getCacheDir(), "tmp_install");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            stageFile = new File(tmpDir, outFile.getName());
        }

        if (apkFiles.size() == 1) {
            try (InputStream in = new FileInputStream(apkFiles.get(0));
                 FileOutputStream out = new FileOutputStream(stageFile)) {
                copyStream(in, out);
            }
        } else {
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(stageFile))) {
                zos.setLevel(1);
                for (int i = 0; i < apkFiles.size(); i++) {
                    File f = apkFiles.get(i);
                    String entryName = (i == 0) ? "base.apk" : ("split_" + i + ".apk");
                    zos.putNextEntry(new ZipEntry(entryName));
                    try (InputStream in = new FileInputStream(f)) {
                        copyStream(in, zos);
                    }
                    zos.closeEntry();
                }
            }
        }

        if (!directOk) {
            try (SuSession su = SuSession.openPreferred()) {
                su.exec("mkdir -p \"" + backupDir.getAbsolutePath() + "\"");
                CommandResult mv = su.exec("cp \"" + stageFile.getAbsolutePath() + "\" \"" + outFile.getAbsolutePath() + "\"");
                stageFile.delete();
                if (mv.exitCode != 0) {
                    throw new IllegalStateException(tr(R.string.err_backup_save, mv.output));
                }
            }
        }
        return outFile;
    }

    private static void writeObbViaSu(File obbDir, File target, InputStream in, String baseName) throws Exception {
        Process mkdirProc = new ProcessBuilder("su", "-c", "mkdir -p \"" + obbDir.getAbsolutePath() + "\"").start();
        mkdirProc.waitFor();
        Process proc = new ProcessBuilder("su", "-c", "cat > \"" + target.getAbsolutePath() + "\"").redirectErrorStream(true).start();
        try (OutputStream os = proc.getOutputStream()) {
            copyStream(in, os);
            os.flush();
        }
        if (proc.waitFor() != 0) {
            throw new IllegalStateException(tr(R.string.err_obb_copy, baseName));
        }
    }

    private static boolean writeObbDirect(File src, File obbDir, File target) {
        try {
            if (!obbDir.exists()) obbDir.mkdirs();
            try (InputStream in = new FileInputStream(src);
                 FileOutputStream out = new FileOutputStream(target)) {
                copyStream(in, out);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void copyStream(InputStream in, OutputStream out) throws Exception {
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
        }
    }

    private static void streamWrite(
            SuSession su,
            String sessionId,
            String splitName,
            long splitSize,
            InputStream input,
            long totalBytes,
            long alreadyWritten,
            Callback callback
    ) throws Exception {
        String cmd = "pm install-write -S " + splitSize + " " + sessionId + " " + splitName + " -";
        CommandResult res = su.execWithBinaryStream(cmd, input, splitSize, totalBytes, alreadyWritten, callback);
        if (res.exitCode != 0 || !res.output.contains("Success")) {
            throw new IllegalStateException(translatePmError(res.output));
        }
    }

    public static boolean isSignatureConflictError(String msg) {
        if (msg == null) return false;
        return msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE")
                || (sCtx != null && msg.contains(sCtx.getString(R.string.pm_err_signature)))
                || (msg.contains("INSTALL_FAILED_VERSION_DOWNGRADE") && msg.contains("signatures"))
                || msg.contains("signatures do not match");
    }

    public static String translatePmError(String raw) {
        if (raw == null || raw.isEmpty()) return tr(R.string.pm_err_unknown);
        if (raw.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || (raw.contains("INSTALL_FAILED_VERSION_DOWNGRADE") && msgContainsSignatures(raw))) {
            return tr(R.string.pm_err_signature);
        }
        if (raw.contains("INSTALL_FAILED_TEST_ONLY")) {
            return tr(R.string.pm_err_test_only);
        }
        if (raw.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) {
            return tr(R.string.pm_err_downgrade);
        }
        if (raw.contains("INSTALL_FAILED_NO_MATCHING_ABIS")) {
            return tr(R.string.pm_err_abi);
        }
        if (raw.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE")) {
            return tr(R.string.pm_err_storage);
        }
        if (raw.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION")) {
            return tr(R.string.pm_err_sdk);
        }
        return raw;
    }

    private static boolean msgContainsSignatures(String raw) {
        return raw.contains("signatures") || raw.contains("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES");
    }
}
