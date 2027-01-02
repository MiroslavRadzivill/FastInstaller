package com.custom.fastinstaller;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.database.Cursor;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.OpenableColumns;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class PackageInspector {

    private static volatile Context sCtx;

    private static String tr(int resId) {
        return sCtx != null ? sCtx.getString(resId) : "";
    }

    private static String tr(int resId, Object... args) {
        return sCtx != null ? sCtx.getString(resId, args) : "";
    }

    public enum InstallState {
        NEW, UPDATE, DOWNGRADE, REINSTALL
    }

    public static final class SplitEntryInfo {
        public final String entryName;
        public final long size;

        public SplitEntryInfo(String entryName, long size) {
            this.entryName = entryName;
            this.size = size;
        }
    }

    public static final class ParsedPackage {
        public String format = "APK";
        public File sourceFile;
        public boolean isTempCopy;
        public boolean isSplitArchive;
        public boolean isSessionArchive;
        public boolean is7zStreamArchive;
        public String nativeLibDir;
        public int sessionId = -1;
        public File sessionTempDir;
        public File extraTempDir;
        public final List<File> sessionSplitFiles = new ArrayList<>();
        public final List<File> extractedObbFiles = new ArrayList<>();
        public final List<SplitEntryInfo> splitEntries = new ArrayList<>();
        public final List<SplitEntryInfo> obbEntries = new ArrayList<>();
        public final List<File> batchApkFiles = new ArrayList<>();
        public final List<SplitEntryInfo> batchZipEntries = new ArrayList<>();
        public long totalSizeBytes;

        public String packageName;
        public String appName;
        public Drawable icon;
        public String versionName;
        public long versionCode;
        public int minSdk;
        public int targetSdk;

        public String installedVersionName;
        public long installedVersionCode;
        public int installedMinSdk;
        public int installedTargetSdk;
        public String installedCertSha256;
        public InstallState installState = InstallState.NEW;
        public boolean signatureKnown;
        public boolean signatureMatches = true;
        public boolean unsigned;
        public String certSha256;
        public final List<String> apkAbis = new ArrayList<>();
        public final List<String> dangerousPerms = new ArrayList<>();
        public final List<String> addedPermissions = new ArrayList<>();
        public int removedPermissionsCount;
        public int incomingPermsCount;
        public String compatWarning;

        // APK Passport (Signing Block + ELF 16KB + Anti-Scam combos)
        public String signingSchemes;
        public boolean playFrosting;
        public boolean sourceStampV2;
        public boolean hasRotationLineage;
        public int elf16kChecked;
        public final List<String> elf16kUnaligned = new ArrayList<>();
        public final List<String> riskyCombos = new ArrayList<>();

        public String displayFileName;
        public String realFilePath;
    }

    private PackageInspector() {}

    public static ParsedPackage inspect(Context context, Uri uri) throws Exception {
        if (context != null) sCtx = context.getApplicationContext();
        ParsedPackage result = new ParsedPackage();
        String fileName = resolveFileName(context, uri);
        result.displayFileName = fileName;

        File workingFile;
        if ("file".equalsIgnoreCase(uri.getScheme()) && uri.getPath() != null) {
            workingFile = new File(uri.getPath());
            result.isTempCopy = false;
            result.realFilePath = workingFile.getAbsolutePath();
        } else {
            File tmpDir = new File(context.getCacheDir(), "tmp_install");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            cleanupOldTemp(tmpDir);
            workingFile = new File(tmpDir, "pkg_" + System.currentTimeMillis() + "_" + sanitizeName(fileName));
            boolean copied = false;
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(workingFile)) {
                if (in == null) throw new IllegalStateException(tr(R.string.err_open_file));
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                copied = true;
            } catch (Exception openEx) {
                workingFile.delete();
                String fallbackPath = resolveRealPathFromContentUri(context, uri);
                File fallbackFile = (fallbackPath != null) ? new File(fallbackPath) : null;
                if (fallbackFile != null && isAllowedStorageFallback(fallbackFile)) {
                    workingFile = fallbackFile;
                    result.isTempCopy = false;
                    result.realFilePath = fallbackFile.getAbsolutePath();
                } else {
                    throw openEx;
                }
            }
            if (copied) {
                result.isTempCopy = true;
                result.realFilePath = resolveRealPathFromContentUri(context, uri);
            }
        }

        result.sourceFile = workingFile;
        result.totalSizeBytes = workingFile.length();
        result.format = detectFormat(fileName, workingFile);

        File apkToParse = workingFile;
        File tempPreviewBase = null;

        if ("RAR".equals(result.format) || "7Z".equals(result.format) || "ARCHIVE".equals(result.format)) {
            File tmpDir = new File(context.getCacheDir(), "tmp_install");
            if (!tmpDir.exists()) tmpDir.mkdirs();
            File archiveToExtract = prepareMultiVolumeIfNeeded(fileName, workingFile, tmpDir, result);

            List<SplitEntryInfo> listedApks = new ArrayList<>();
            List<SplitEntryInfo> listedObbs = new ArrayList<>();
            boolean hasNestedBundle = listWith7zz(context, archiveToExtract, listedApks, listedObbs);
            if (!listedApks.isEmpty() && !hasNestedBundle && allSizesKnown(listedApks) && allSizesKnown(listedObbs)) {
                List<SplitEntryInfo> selected = filterSplitEntriesForDevice(listedApks);
                if (selected.size() > 1 && !hasAnySplitEntry(selected)) {
                    if (PrefsHelper.isBatchArchive(context)) {
                        result.batchZipEntries.addAll(selected);
                    }
                    selected = Collections.singletonList(findBaseSplitEntry(selected));
                }
                SplitEntryInfo baseEntry = findBaseSplitEntry(selected);
                long sum = 0L;
                for (SplitEntryInfo s : selected) sum += s.size;
                for (SplitEntryInfo o : listedObbs) sum += o.size;
                if (sum > 0) result.totalSizeBytes = sum;

                result.is7zStreamArchive = true;
                result.nativeLibDir = context.getApplicationInfo().nativeLibraryDir;
                result.sourceFile = archiveToExtract;
                result.isSplitArchive = selected.size() > 1;
                result.splitEntries.addAll(selected);
                result.obbEntries.addAll(listedObbs);

                File previewDir = new File(tmpDir, "prev_" + System.currentTimeMillis());
                previewDir.mkdirs();
                File previewBase = extractSingleWith7zz(context, archiveToExtract, baseEntry.entryName, previewDir);
                try {
                    parseApkMetadata(context, previewBase, result);
                } finally {
                    deleteRecursive(previewDir);
                }
                return result;
            }

            File extractDir = new File(tmpDir, "arc_" + System.currentTimeMillis());
            extractDir.mkdirs();
            extractWith7zz(context, archiveToExtract, extractDir);

            List<File> extractedApks = new ArrayList<>();
            List<File> extractedObbs = new ArrayList<>();
            List<File> nestedBundles = new ArrayList<>();
            collectExtractedFiles(extractDir, extractedApks, extractedObbs, nestedBundles);

            if (!extractedApks.isEmpty()) {
                List<File> selected = filterFilesForDevice(extractedApks);
                if (selected.size() > 1 && !hasAnySplitApk(selected)) {
                    if (PrefsHelper.isBatchArchive(context)) {
                        result.batchApkFiles.addAll(selected);
                        result.sessionTempDir = extractDir;
                    }
                    File chosen = findBaseFile(selected);
                    selected = Collections.singletonList(chosen);
                }
                File baseApk = findBaseFile(selected);
                long sum = 0L;
                for (File f : selected) sum += f.length();
                for (File f : extractedObbs) sum += f.length();
                if (sum > 0) result.totalSizeBytes = sum;

                result.isSplitArchive = selected.size() > 1;
                if (selected.size() == 1 && extractedObbs.isEmpty()) {
                    result.sourceFile = baseApk;
                    result.isTempCopy = true;
                } else {
                    result.isSessionArchive = true;
                    result.sessionTempDir = extractDir;
                    result.sessionSplitFiles.addAll(selected);
                    result.extractedObbFiles.addAll(extractedObbs);
                }
                parseApkMetadata(context, baseApk, result);
                return result;
            } else if (!nestedBundles.isEmpty()) {
                workingFile = nestedBundles.get(0);
                result.sourceFile = workingFile;
                result.isTempCopy = true;
                result.format = detectFormat(workingFile.getName(), workingFile);
                if ("APK".equals(result.format)) {
                    parseApkMetadata(context, workingFile, result);
                    return result;
                }
            } else {
                throw new IllegalStateException(tr(R.string.err_no_apk_in_archive));
            }
        }

        if (!"APK".equals(result.format)) {
            result.isSplitArchive = true;
            File tmpDir = new File(context.getCacheDir(), "tmp_install");
            if (!tmpDir.exists()) tmpDir.mkdirs();

            List<ZipEntry> allApks = new ArrayList<>();
            List<ZipEntry> allObbs = new ArrayList<>();
            ZipEntry nestedBundle = null;
            try (ZipFile zip = new ZipFile(workingFile)) {
                SecurityGuards.ArchiveQuota quota = new SecurityGuards.ArchiveQuota();
                Enumeration<? extends ZipEntry> entries = zip.entries();
                while (entries.hasMoreElements()) {
                    ZipEntry e = entries.nextElement();
                    if (e.isDirectory()) continue;
                    String entryName = e.getName();
                    quota.recordEntry(entryName);
                    if (e.getSize() > 0) quota.addBytes(e.getSize());
                    String baseName = new File(entryName).getName();
                    if (entryName.startsWith("__MACOSX/") || baseName.startsWith("._")) continue;
                    String lowerName = entryName.toLowerCase(Locale.ROOT);
                    if (lowerName.endsWith(".apk")) {
                        allApks.add(e);
                    } else if (lowerName.endsWith(".obb")) {
                        allObbs.add(e);
                    } else if (nestedBundle == null && (lowerName.endsWith(".apks")
                            || lowerName.endsWith(".apkm")
                            || lowerName.endsWith(".xapk"))) {
                        nestedBundle = e;
                    }
                }
                if (allApks.isEmpty() && nestedBundle != null) {
                    File nestedFile = new File(tmpDir, "nested_" + System.currentTimeMillis() + "_" + SecurityGuards.sanitizeUploadName(nestedBundle.getName()));
                    SecurityGuards.ArchiveQuota extractQuota = new SecurityGuards.ArchiveQuota();
                    try (InputStream in = zip.getInputStream(nestedBundle);
                         FileOutputStream out = new FileOutputStream(nestedFile)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            extractQuota.addBytes(n);
                            out.write(buf, 0, n);
                        }
                    } catch (Exception ex) {
                        //noinspection ResultOfMethodCallIgnored
                        nestedFile.delete();
                        throw ex;
                    }
                    workingFile = nestedFile;
                    result.sourceFile = workingFile;
                    result.isTempCopy = true;
                    result.format = detectFormat(nestedFile.getName(), nestedFile);
                }
            }

            try (ZipFile zip = new ZipFile(workingFile)) {
                if (allApks.isEmpty()) {
                    SecurityGuards.ArchiveQuota nestedQuota = new SecurityGuards.ArchiveQuota();
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    while (entries.hasMoreElements()) {
                        ZipEntry e = entries.nextElement();
                        if (e.isDirectory()) continue;
                        String entryName = e.getName();
                        nestedQuota.recordEntry(entryName);
                        if (e.getSize() > 0) nestedQuota.addBytes(e.getSize());
                        String baseName = new File(entryName).getName();
                        if (entryName.startsWith("__MACOSX/") || baseName.startsWith("._")) continue;
                        String lowerName = entryName.toLowerCase(Locale.ROOT);
                        if (lowerName.endsWith(".apk")) {
                            allApks.add(e);
                        } else if (lowerName.endsWith(".obb")) {
                            allObbs.add(e);
                        }
                    }
                }
                if (allApks.isEmpty()) {
                    throw new IllegalStateException(tr(R.string.err_no_apk_in_archive));
                }
                List<ZipEntry> selected = filterSplitsForDevice(allApks);
                boolean isRealSplit = selected.size() == 1 || hasAnySplitZipEntry(selected);
                ZipEntry baseEntry = findBaseEntry(selected);
                if (!isRealSplit && selected.size() > 1) {
                    if (PrefsHelper.isBatchArchive(context)) {
                        for (ZipEntry e : selected) {
                            long sz = e.getSize();
                            if (sz <= 0) sz = measureEntrySize(zip, e);
                            result.batchZipEntries.add(new SplitEntryInfo(e.getName(), sz));
                        }
                    }
                    selected = Collections.singletonList(baseEntry);
                    result.isSplitArchive = false;
                }
                long sum = 0;
                for (ZipEntry e : selected) {
                    long sz = e.getSize();
                    if (sz <= 0) {
                        sz = measureEntrySize(zip, e);
                    }
                    result.splitEntries.add(new SplitEntryInfo(e.getName(), sz));
                    sum += sz;
                }
                for (ZipEntry e : allObbs) {
                    long sz = e.getSize();
                    if (sz <= 0) {
                        sz = measureEntrySize(zip, e);
                    }
                    result.obbEntries.add(new SplitEntryInfo(e.getName(), sz));
                    sum += sz;
                }
                if (sum > 0) result.totalSizeBytes = sum;

                tempPreviewBase = new File(tmpDir, "preview_base.apk");
                try (InputStream in = zip.getInputStream(baseEntry);
                     FileOutputStream out = new FileOutputStream(tempPreviewBase)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
                apkToParse = tempPreviewBase;
            }
        }

        parseApkMetadata(context, apkToParse, result);

        if (tempPreviewBase != null) {
            tempPreviewBase.delete();
        }
        return result;
    }

    public static ParsedPackage inspectSession(Context context, int sessionId) throws Exception {
        if (context != null) sCtx = context.getApplicationContext();
        ParsedPackage result = new ParsedPackage();
        result.isSessionArchive = true;
        result.sessionId = sessionId;

        File tmpDir = new File(context.getCacheDir(), "tmp_install/session_" + sessionId);
        if (!tmpDir.exists()) tmpDir.mkdirs();
        result.sessionTempDir = tmpDir;

        String srcDir = "/data/app/vmdl" + sessionId + ".tmp";
        String dstDir = tmpDir.getAbsolutePath();
        String cmd = "cp \"" + srcDir + "\"/*.apk \"" + dstDir + "/\" 2>/dev/null; chmod 644 \"" + dstDir + "\"/*.apk 2>/dev/null";
        Process proc = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
        int exit = proc.waitFor();

        File[] files = tmpDir.listFiles((dir, name) -> name.toLowerCase(Locale.ROOT).endsWith(".apk"));
        if (files == null || files.length == 0) {
            throw new IllegalStateException(tr(R.string.err_read_session, exit));
        }

        File baseApk = files[0];
        long sum = 0;
        for (File f : files) {
            result.sessionSplitFiles.add(f);
            sum += f.length();
            if ("base.apk".equalsIgnoreCase(f.getName())) {
                baseApk = f;
            }
        }
        result.totalSizeBytes = sum;
        result.format = files.length > 1 ? "APKS (" + files.length + ")" : "APK";
        result.isSplitArchive = files.length > 1;

        parseApkMetadata(context, baseApk, result);
        return result;
    }

    private static void parseApkMetadata(Context context, File apkToParse, ParsedPackage result) {
        PackageManager pm = context.getPackageManager();
        String apkPath = apkToParse.getAbsolutePath();
        PackageInfo archiveInfo = pm.getPackageArchiveInfo(
                apkPath, PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_PERMISSIONS);
        if (archiveInfo == null) {
            result.unsigned = true;
            archiveInfo = pm.getPackageArchiveInfo(apkPath, PackageManager.GET_PERMISSIONS);
        }
        if (archiveInfo == null) {
            archiveInfo = pm.getPackageArchiveInfo(apkPath, 0);
        }

        if (archiveInfo != null) {
            if (!result.unsigned && (archiveInfo.signingInfo == null
                    || archiveInfo.signingInfo.getApkContentsSigners() == null
                    || archiveInfo.signingInfo.getApkContentsSigners().length == 0)) {
                result.unsigned = true;
            }
            ApplicationInfo ai = archiveInfo.applicationInfo;
            if (ai != null) {
                ai.sourceDir = apkPath;
                ai.publicSourceDir = apkPath;
                CharSequence label = ai.loadLabel(pm);
                result.appName = label != null ? label.toString() : archiveInfo.packageName;
                result.icon = ai.loadIcon(pm);
                result.minSdk = ai.minSdkVersion;
                result.targetSdk = ai.targetSdkVersion;
            } else {
                result.appName = archiveInfo.packageName;
            }

            result.packageName = archiveInfo.packageName;
            result.versionName = archiveInfo.versionName != null ? archiveInfo.versionName : "—";
            result.versionCode = archiveInfo.getLongVersionCode();
        } else {
            result.unsigned = true;
            if (!parseUnsignedManifestFallback(apkToParse, result)) {
                throw new IllegalStateException(tr(R.string.err_read_manifest, result.format, result.displayFileName));
            }
        }

        scanCompatibility(apkToParse, archiveInfo, result);

        if (archiveInfo != null && archiveInfo.requestedPermissions != null) {
            result.incomingPermsCount = archiveInfo.requestedPermissions.length;
        }

        if (result.packageName == null || result.packageName.isEmpty()) {
            result.installState = InstallState.NEW;
            return;
        }

        try {
            PackageInfo installed = pm.getPackageInfo(
                    result.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_PERMISSIONS);
            result.installedVersionName = installed.versionName != null ? installed.versionName : "—";
            result.installedVersionCode = installed.getLongVersionCode();
            if (installed.applicationInfo != null) {
                result.installedMinSdk = installed.applicationInfo.minSdkVersion;
                result.installedTargetSdk = installed.applicationInfo.targetSdkVersion;
            }
            result.installedCertSha256 = extractShortCertSha256(installed.signingInfo);
            if (result.versionCode > result.installedVersionCode) {
                result.installState = InstallState.UPDATE;
            } else if (result.versionCode < result.installedVersionCode) {
                result.installState = InstallState.DOWNGRADE;
            } else {
                result.installState = InstallState.REINSTALL;
            }
            computePermissionDiff(archiveInfo, installed, result);
            if (result.unsigned) {
                result.signatureKnown = true;
                result.signatureMatches = false;
            } else if (archiveInfo != null) {
                checkSignatures(archiveInfo, installed, result);
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            result.installState = InstallState.NEW;
        }
    }

    private static String extractShortCertSha256(SigningInfo signingInfo) {
        try {
            if (signingInfo == null) return null;
            Signature[] sigs = signingInfo.getApkContentsSigners();
            if (sigs == null || sigs.length == 0) return null;
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < Math.min(8, digest.length); i++) {
                if (i > 0) hex.append(':');
                hex.append(String.format(Locale.US, "%02X", digest[i] & 0xFF));
            }
            return hex.toString() + "…";
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void computePermissionDiff(PackageInfo archive, PackageInfo installed, ParsedPackage out) {
        if (archive == null) return;
        HashSet<String> oldSet = new HashSet<>();
        if (installed.requestedPermissions != null) {
            for (String p : installed.requestedPermissions) {
                if (p != null && !p.isEmpty()) oldSet.add(p);
            }
        }
        LinkedHashSet<String> newSet = new LinkedHashSet<>();
        if (archive.requestedPermissions != null) {
            for (String p : archive.requestedPermissions) {
                if (p != null && !p.isEmpty()) newSet.add(p);
            }
        }
        out.incomingPermsCount = newSet.size();
        for (String p : newSet) {
            if (!oldSet.contains(p)) {
                out.addedPermissions.add(formatPermissionShort(p));
            }
        }
        int removed = 0;
        for (String p : oldSet) {
            if (!newSet.contains(p)) removed++;
        }
        out.removedPermissionsCount = removed;
    }

    private static String formatPermissionShort(String perm) {
        String friendly = friendlyPermissionLabel(perm);
        int dot = perm.lastIndexOf('.');
        String shortName = (dot >= 0 && dot + 1 < perm.length()) ? perm.substring(dot + 1) : perm;
        return friendly != null ? (friendly + " (" + shortName + ")") : shortName;
    }

    private static String friendlyPermissionLabel(String p) {
        if ("android.permission.SYSTEM_ALERT_WINDOW".equals(p)) return tr(R.string.perm_overlay);
        if ("android.permission.REQUEST_INSTALL_PACKAGES".equals(p)) return tr(R.string.perm_install_apk);
        if ("android.permission.MANAGE_EXTERNAL_STORAGE".equals(p)) return tr(R.string.perm_all_files);
        if ("android.permission.BIND_ACCESSIBILITY_SERVICE".equals(p)) return tr(R.string.perm_a11y);
        if ("android.permission.READ_SMS".equals(p) || "android.permission.RECEIVE_SMS".equals(p)) return tr(R.string.perm_sms);
        if ("android.permission.ACCESS_BACKGROUND_LOCATION".equals(p)) return tr(R.string.perm_bg_loc);
        if ("android.permission.ACCESS_FINE_LOCATION".equals(p) || "android.permission.ACCESS_COARSE_LOCATION".equals(p)) return tr(R.string.perm_loc);
        if ("android.permission.RECORD_AUDIO".equals(p)) return tr(R.string.perm_mic);
        if ("android.permission.CAMERA".equals(p)) return tr(R.string.perm_camera);
        if ("android.permission.READ_CONTACTS".equals(p) || "android.permission.WRITE_CONTACTS".equals(p)) return tr(R.string.perm_contacts);
        if ("android.permission.READ_CALL_LOG".equals(p) || "android.permission.READ_PHONE_STATE".equals(p)) return tr(R.string.perm_phone);
        if ("android.permission.POST_NOTIFICATIONS".equals(p)) return tr(R.string.perm_notifications);
        if ("android.permission.FOREGROUND_SERVICE".equals(p)) return tr(R.string.perm_fgs);
        if ("android.permission.USE_BIOMETRIC".equals(p) || "android.permission.USE_FINGERPRINT".equals(p)) return tr(R.string.perm_biometric);
        return null;
    }

    private static void checkSignatures(PackageInfo archive, PackageInfo installed, ParsedPackage out) {
        SigningInfo aSign = archive.signingInfo;
        SigningInfo iSign = installed.signingInfo;
        if (aSign == null || iSign == null) return;
        Signature[] aSigs = aSign.getApkContentsSigners();
        Signature[] iSigs = iSign.getApkContentsSigners();
        if (aSigs == null || iSigs == null || aSigs.length == 0 || iSigs.length == 0) return;
        out.signatureKnown = true;
        out.signatureMatches = Arrays.equals(aSigs[0].toByteArray(), iSigs[0].toByteArray());
    }

    private static boolean parseUnsignedManifestFallback(File apkFile, ParsedPackage result) {
        byte[] manifestBytes = null;
        try (ZipFile zf = new ZipFile(apkFile)) {
            ZipEntry entry = zf.getEntry("AndroidManifest.xml");
            if (entry == null) {
                return false;
            }
            try (InputStream is = zf.getInputStream(entry);
                 ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int r;
                while ((r = is.read(buf)) != -1) {
                    bos.write(buf, 0, r);
                }
                manifestBytes = bos.toByteArray();
            }
        } catch (Throwable t) {
            return false;
        }

        String fallbackName = result.displayFileName != null ? result.displayFileName : apkFile.getName();
        if (fallbackName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
            fallbackName = fallbackName.substring(0, fallbackName.length() - 4);
        }
        result.appName = fallbackName;
        result.packageName = "";
        result.versionName = "—";
        result.versionCode = 0L;

        if (manifestBytes == null || manifestBytes.length < 16) {
            return true;
        }

        try {
            ByteBuffer bb = ByteBuffer.wrap(manifestBytes).order(ByteOrder.LITTLE_ENDIAN);
            int rootType = bb.getShort(0) & 0xFFFF;
            if (rootType != 0x0003) {
                return true;
            }
            int headerSize = bb.getShort(2) & 0xFFFF;
            int pos = headerSize;
            String[] strings = null;

            while (pos + 8 <= manifestBytes.length) {
                int chunkType = bb.getShort(pos) & 0xFFFF;
                int chunkSize = bb.getInt(pos + 4);
                if (chunkSize < 8 || pos + chunkSize > manifestBytes.length) {
                    break;
                }
                if (chunkType == 0x0001 && strings == null) {
                    strings = parseAxmlStringPool(bb, pos);
                } else if (chunkType == 0x0102 && strings != null && pos + 30 <= manifestBytes.length) {
                    int nameIdx = bb.getInt(pos + 20);
                    String elemName = (nameIdx >= 0 && nameIdx < strings.length) ? strings[nameIdx] : "";
                    int attrStart = bb.getShort(pos + 24) & 0xFFFF;
                    int attrSize = bb.getShort(pos + 26) & 0xFFFF;
                    int attrCount = bb.getShort(pos + 28) & 0xFFFF;
                    if (("manifest".equals(elemName) || "uses-sdk".equals(elemName)) && attrSize >= 20) {
                        for (int i = 0; i < attrCount; i++) {
                            int aOff = pos + 16 + attrStart + i * attrSize;
                            if (aOff + 20 > pos + chunkSize) break;
                            int aNameIdx = bb.getInt(aOff + 4);
                            String aName = (aNameIdx >= 0 && aNameIdx < strings.length) ? strings[aNameIdx] : "";
                            int rawStrIdx = bb.getInt(aOff + 8);
                            int dataType = bb.get(aOff + 15) & 0xFF;
                            int data = bb.getInt(aOff + 16);

                            String strVal = null;
                            if (dataType == 0x03 && data >= 0 && data < strings.length) {
                                strVal = strings[data];
                            } else if (rawStrIdx >= 0 && rawStrIdx < strings.length) {
                                strVal = strings[rawStrIdx];
                            }

                            if ("manifest".equals(elemName)) {
                                if ("package".equals(aName) && strVal != null && !strVal.isEmpty()) {
                                    result.packageName = strVal;
                                    result.appName = strVal;
                                } else if ("versionName".equals(aName) && strVal != null && !strVal.isEmpty()) {
                                    result.versionName = strVal;
                                } else if ("versionCode".equals(aName) && (dataType == 0x10 || dataType == 0x11)) {
                                    result.versionCode = data & 0xFFFFFFFFL;
                                }
                            } else if ("uses-sdk".equals(elemName)) {
                                if ("minSdkVersion".equals(aName) && (dataType == 0x10 || dataType == 0x11)) {
                                    result.minSdk = data;
                                } else if ("targetSdkVersion".equals(aName) && (dataType == 0x10 || dataType == 0x11)) {
                                    result.targetSdk = data;
                                }
                            }
                        }
                    }
                }
                pos += chunkSize;
            }
        } catch (Throwable ignored) {}
        return true;
    }

    private static String[] parseAxmlStringPool(ByteBuffer bb, int pos) {
        int headerSize = bb.getShort(pos + 2) & 0xFFFF;
        int stringCount = bb.getInt(pos + 8);
        int flags = bb.getInt(pos + 16);
        int stringsStart = bb.getInt(pos + 20);
        boolean isUtf8 = (flags & 0x100) != 0;
        if (stringCount <= 0 || stringCount > 65535) return new String[0];

        String[] out = new String[stringCount];
        byte[] arr = bb.array();
        int offsetsBase = pos + headerSize;
        int dataBase = pos + stringsStart;

        for (int i = 0; i < stringCount; i++) {
            int offPos = offsetsBase + i * 4;
            if (offPos + 4 > arr.length) break;
            int strOff = dataBase + bb.getInt(offPos);
            if (strOff < 0 || strOff >= arr.length) continue;
            if (isUtf8) {
                int p = strOff;
                if ((arr[p++] & 0x80) != 0 && p < arr.length) p++;
                if (p >= arr.length) continue;
                int byteLen = arr[p++] & 0xFF;
                if ((byteLen & 0x80) != 0 && p < arr.length) {
                    byteLen = ((byteLen & 0x7F) << 8) | (arr[p++] & 0xFF);
                }
                if (p + byteLen <= arr.length && byteLen >= 0) {
                    out[i] = new String(arr, p, byteLen, StandardCharsets.UTF_8);
                }
            } else {
                if (strOff + 2 > arr.length) continue;
                int charLen = bb.getShort(strOff) & 0xFFFF;
                int p = strOff + 2;
                if ((charLen & 0x8000) != 0 && p + 2 <= arr.length) {
                    charLen = ((charLen & 0x7FFF) << 16) | (bb.getShort(p) & 0xFFFF);
                    p += 2;
                }
                int byteLen = charLen * 2;
                if (p + byteLen <= arr.length && byteLen >= 0) {
                    out[i] = new String(arr, p, byteLen, StandardCharsets.UTF_16LE);
                }
            }
        }
        return out;
    }

    private static List<ZipEntry> filterSplitsForDevice(List<ZipEntry> allApks) {
        List<ZipEntry> filtered = new ArrayList<>();
        for (ZipEntry e : allApks) {
            if (matchesDeviceAbi(e.getName())) {
                filtered.add(e);
            }
        }
        return filtered.isEmpty() ? allApks : filtered;
    }

    private static boolean hasAnySplitZipEntry(List<ZipEntry> entries) {
        for (ZipEntry e : entries) {
            String lower = new File(e.getName()).getName().toLowerCase(Locale.ROOT);
            if (lower.startsWith("split_") || lower.contains("config.")) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesDeviceAbi(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        String primaryAbi = Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "arm64-v8a";
        String normalizedPrimary = primaryAbi.replace('-', '_');

        String detectedAbi = null;
        if (lower.contains("arm64") || lower.contains("aarch64") || lower.contains("v8a")) {
            detectedAbi = "arm64_v8a";
        } else if (lower.contains("armeabi_v7a") || lower.contains("armeabi-v7a")
                || lower.contains("arm32") || lower.contains("armv7") || lower.contains("v7a")) {
            detectedAbi = "armeabi_v7a";
        } else if (lower.contains("armeabi")) {
            detectedAbi = "armeabi";
        } else if (lower.contains("x86_64") || lower.contains("x86-64")) {
            detectedAbi = "x86_64";
        } else if (lower.contains("x86")) {
            detectedAbi = "x86";
        }
        return detectedAbi == null || detectedAbi.equals(normalizedPrimary);
    }

    private static ZipEntry findBaseEntry(List<ZipEntry> entries) {
        for (ZipEntry e : entries) {
            String name = new File(e.getName()).getName().toLowerCase(Locale.ROOT);
            if ("base.apk".equals(name)) return e;
        }
        for (ZipEntry e : entries) {
            String name = new File(e.getName()).getName().toLowerCase(Locale.ROOT);
            if (!name.startsWith("split_") && !name.contains("config.")) return e;
        }
        return entries.get(0);
    }

    private static long measureEntrySize(ZipFile zip, ZipEntry entry) {
        long count = 0;
        try (InputStream in = zip.getInputStream(entry)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) count += n;
        } catch (Throwable ignored) {}
        return count;
    }

    private static String detectFormat(String fileName, File file) {
        String lower = fileName.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apkm")) return "APKM";
        if (lower.endsWith(".apks")) return "APKS";
        if (lower.endsWith(".xapk")) return "XAPK";
        if (lower.endsWith(".zip")) return "ZIP";
        if (lower.endsWith(".rar")) return "RAR";
        if (lower.endsWith(".7z")) return "7Z";
        if (lower.endsWith(".tar") || lower.endsWith(".gz") || lower.endsWith(".tgz")
                || lower.endsWith(".xz") || lower.endsWith(".bz2")) {
            return "ARCHIVE";
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] hdr = new byte[6];
            int n = fis.read(hdr);
            if (n >= 4 && hdr[0] == 'R' && hdr[1] == 'a' && hdr[2] == 'r' && hdr[3] == '!') {
                return "RAR";
            }
            if (n >= 6 && hdr[0] == '7' && hdr[1] == 'z' && (hdr[2] & 0xFF) == 0xBC && (hdr[3] & 0xFF) == 0xAF) {
                return "7Z";
            }
            if (n >= 2 && (hdr[0] & 0xFF) == 0x1F && (hdr[1] & 0xFF) == 0x8B) {
                return "ARCHIVE";
            }
        } catch (Throwable ignored) {}
        // Check if file is a ZIP-based archive (APK or split/nested bundle) regardless of filename
        try (ZipFile zip = new ZipFile(file)) {
            if (zip.getEntry("AndroidManifest.xml") != null) {
                return "APK";
            }
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                String entryLower = entries.nextElement().getName().toLowerCase(Locale.ROOT);
                if (entryLower.endsWith(".apk") || entryLower.endsWith(".apks")
                        || entryLower.endsWith(".apkm") || entryLower.endsWith(".xapk")) {
                    return "ZIP";
                }
            }
        } catch (Throwable ignored) {}
        return "APK";
    }

    private static File prepareMultiVolumeIfNeeded(String fileName, File workingFile, File tmpDir, ParsedPackage result) {
        if (fileName == null) return workingFile;
        String prefix = null;
        boolean isRar = false;
        String globPattern = null;
        Matcher mPart = Pattern.compile("(?i)^(.+?)\\.part\\d+\\.rar$").matcher(fileName);
        Matcher m7z = Pattern.compile("(?i)^(.+?)\\.7z\\.\\d{3}$").matcher(fileName);
        if (mPart.matches()) {
            prefix = mPart.group(1);
            isRar = true;
            globPattern = prefix + ".part*.rar";
        } else if (m7z.matches()) {
            prefix = m7z.group(1);
            globPattern = prefix + ".7z.*";
        }
        if (globPattern == null) {
            return workingFile;
        }

        // If workingFile is already in a real folder (not tmp_install) and readable, jump to first volume
        File parent = workingFile.getParentFile();
        if (parent != null && !parent.equals(tmpDir) && workingFile.canRead()) {
            File first = findFirstVolume(parent, prefix, isRar);
            return first != null ? first : workingFile;
        }

        // Locate the real archive on external storage via su so we can access all sibling volumes
        try {
            String safeFileName = fileName.replace("\"", "\\\"");
            String findCmd = "find /storage/emulated/0/Download /storage/emulated/0/Documents /storage/emulated/0/4PDA /storage/emulated/0/Telegram "
                    + "-maxdepth 4 -type f -name \"" + safeFileName + "\" 2>/dev/null | head -n 1";
            String foundPath = runSuLine(findCmd);
            if (foundPath == null || foundPath.isEmpty()) {
                foundPath = runSuLine("find /storage/emulated/0 -maxdepth 4 -type f -name \"" + safeFileName + "\" 2>/dev/null | head -n 1");
            }
            if (foundPath != null && !foundPath.isEmpty()) {
                File realFile = new File(foundPath);
                File realDir = realFile.getParentFile();
                if (realFile.exists() && realFile.canRead() && realDir != null) {
                    File first = findFirstVolume(realDir, prefix, isRar);
                    return first != null ? first : realFile;
                }
                if (realDir != null) {
                    File volDir = new File(tmpDir, "vols_" + System.currentTimeMillis());
                    volDir.mkdirs();
                    result.extraTempDir = volDir;
                    String safeGlob = globPattern.replace("\"", "\\\"");
                    String cpCmd = "find \"" + realDir.getAbsolutePath() + "\" -maxdepth 1 -type f -name \"" + safeGlob
                            + "\" -exec cp {} \"" + volDir.getAbsolutePath() + "/\" \\; 2>/dev/null; "
                            + "chmod 644 \"" + volDir.getAbsolutePath() + "\"/* 2>/dev/null";
                    Process p = new ProcessBuilder("su", "-c", cpCmd).redirectErrorStream(true).start();
                    p.waitFor();
                    File first = findFirstVolume(volDir, prefix, isRar);
                    if (first != null && first.exists()) {
                        return first;
                    }
                    File staged = new File(volDir, realFile.getName());
                    if (staged.exists()) {
                        return staged;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return workingFile;
    }

    private static File findFirstVolume(File dir, String prefix, boolean isRar) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        Pattern p = Pattern.compile(isRar
                ? ("(?i)^" + Pattern.quote(prefix) + "\\.part(\\d+)\\.rar$")
                : ("(?i)^" + Pattern.quote(prefix) + "\\.7z\\.(\\d{3})$"));
        File best = null;
        int bestNum = Integer.MAX_VALUE;
        for (File f : files) {
            Matcher m = p.matcher(f.getName());
            if (m.matches()) {
                try {
                    int num = Integer.parseInt(m.group(1));
                    if (num < bestNum) {
                        bestNum = num;
                        best = f;
                    }
                } catch (NumberFormatException ignored) {}
            }
        }
        return best;
    }

    private static String runSuLine(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor();
                return line != null ? line.trim() : null;
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean listWith7zz(Context context, File archiveFile, List<SplitEntryInfo> apks, List<SplitEntryInfo> obbs) {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        File bin = new File(nativeDir, "lib7zz.so");
        if (!bin.exists()) return false;
        boolean hasNestedBundle = false;
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    bin.getAbsolutePath(),
                    "l", "-slt", "-ba", "-bsp0", "-p",
                    archiveFile.getAbsolutePath()
            );
            pb.environment().put("LD_LIBRARY_PATH", nativeDir);
            pb.redirectErrorStream(true);
            Process proc = pb.start();
            String curPath = null;
            boolean isFolder = false;
            long curSize = -1L;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.isEmpty()) {
                        hasNestedBundle |= recordListedEntry(curPath, isFolder, curSize, apks, obbs);
                        curPath = null;
                        isFolder = false;
                        curSize = -1L;
                    } else if (line.startsWith("Path = ")) {
                        curPath = line.substring(7);
                    } else if (line.startsWith("Folder = ")) {
                        isFolder = "+".equals(line.substring(9).trim());
                    } else if (line.startsWith("Size = ")) {
                        try {
                            curSize = Long.parseLong(line.substring(7).trim());
                        } catch (NumberFormatException ignored) {}
                    }
                }
                hasNestedBundle |= recordListedEntry(curPath, isFolder, curSize, apks, obbs);
            }
            int exit = proc.waitFor();
            if (exit != 0) {
                apks.clear();
                obbs.clear();
                return false;
            }
        } catch (Throwable ignored) {
            apks.clear();
            obbs.clear();
            return false;
        }
        return hasNestedBundle;
    }

    private static boolean recordListedEntry(String path, boolean isFolder, long size, List<SplitEntryInfo> apks, List<SplitEntryInfo> obbs) {
        if (path == null || isFolder) return false;
        String baseName = new File(path).getName();
        if (path.startsWith("__MACOSX/") || baseName.startsWith("._")) return false;
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".apk")) {
            apks.add(new SplitEntryInfo(path, size));
        } else if (lower.endsWith(".obb")) {
            obbs.add(new SplitEntryInfo(path, size));
        } else if (lower.endsWith(".apks") || lower.endsWith(".apkm")
                || lower.endsWith(".xapk") || lower.endsWith(".zip")) {
            return true;
        }
        return false;
    }

    private static File extractSingleWith7zz(Context context, File archiveFile, String entryPath, File outDir) throws Exception {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        File bin = new File(nativeDir, "lib7zz.so");
        ProcessBuilder pb = new ProcessBuilder(
                bin.getAbsolutePath(),
                "e", "-y", "-bso0", "-bsp0", "-p",
                "-o" + outDir.getAbsolutePath(),
                archiveFile.getAbsolutePath(),
                entryPath
        );
        pb.environment().put("LD_LIBRARY_PATH", nativeDir);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        StringBuilder err = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (err.length() > 0) err.append('\n');
                err.append(line);
            }
        }
        int exit = proc.waitFor();
        File extracted = new File(outDir, new File(entryPath).getName());
        if (exit != 0 || !extracted.exists()) {
            String msg = err.toString();
            if (msg.contains("Wrong password") || msg.contains("Encrypted")) {
                throw new IllegalStateException(tr(R.string.err_archive_password));
            }
            throw new IllegalStateException(tr(R.string.err_archive_extract_apk, exit));
        }
        return extracted;
    }

    private static boolean allSizesKnown(List<SplitEntryInfo> entries) {
        for (SplitEntryInfo e : entries) {
            if (e.size <= 0) return false;
        }
        return true;
    }

    private static List<SplitEntryInfo> filterSplitEntriesForDevice(List<SplitEntryInfo> allApks) {
        List<SplitEntryInfo> filtered = new ArrayList<>();
        for (SplitEntryInfo e : allApks) {
            if (matchesDeviceAbi(e.entryName)) {
                filtered.add(e);
            }
        }
        return filtered.isEmpty() ? allApks : filtered;
    }

    private static boolean hasAnySplitEntry(List<SplitEntryInfo> entries) {
        for (SplitEntryInfo e : entries) {
            String lower = new File(e.entryName).getName().toLowerCase(Locale.ROOT);
            if (lower.startsWith("split_") || lower.contains("config.")) {
                return true;
            }
        }
        return false;
    }

    private static SplitEntryInfo findBaseSplitEntry(List<SplitEntryInfo> entries) {
        for (SplitEntryInfo e : entries) {
            if ("base.apk".equalsIgnoreCase(new File(e.entryName).getName())) return e;
        }
        for (SplitEntryInfo e : entries) {
            String lower = new File(e.entryName).getName().toLowerCase(Locale.ROOT);
            if (!lower.startsWith("split_") && !lower.contains("config.")) return e;
        }
        return entries.get(0);
    }

    private static void scanCompatibility(File apkFile, PackageInfo archiveInfo, ParsedPackage result) {
        // 1. Certificate SHA-256 fingerprint
        try {
            if (archiveInfo != null && archiveInfo.signingInfo != null) {
                Signature[] sigs = archiveInfo.signingInfo.getApkContentsSigners();
                if (sigs != null && sigs.length > 0) {
                    byte[] digest = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
                    StringBuilder hex = new StringBuilder();
                    for (int i = 0; i < Math.min(8, digest.length); i++) {
                        if (i > 0) hex.append(':');
                        hex.append(String.format(Locale.US, "%02X", digest[i] & 0xFF));
                    }
                    result.certSha256 = hex.toString() + "…";
                }
            }
        } catch (Throwable ignored) {}

        // 1b. APK Signing Block (v2/v3/v3.1, Source Stamp, Play Frosting, rotation lineage)
        try {
            SigningBlockParser.Info sigInfo = SigningBlockParser.inspect(apkFile);
            if (sigInfo.hasBlock) {
                result.signingSchemes = sigInfo.schemesLabel();
                result.playFrosting = sigInfo.playFrosting;
                result.sourceStampV2 = sigInfo.sourceStampV2;
                result.hasRotationLineage = sigInfo.hasRotationLineage;
            }
        } catch (Throwable ignored) {}

        // 2. Native ABIs & ELF 16 KB page alignment inside APK
        LinkedHashSet<String> abis = new LinkedHashSet<>();
        try (ZipFile zf = new ZipFile(apkFile)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String name = en.nextElement().getName();
                if (name.startsWith("lib/") && name.endsWith(".so")) {
                    int slash = name.indexOf('/', 4);
                    if (slash > 4) {
                        abis.add(name.substring(4, slash));
                    }
                }
            }
            CapabilityAndElfInspector.Elf16kReport elfReport = CapabilityAndElfInspector.inspectApkElf16k(zf);
            result.elf16kChecked = elfReport.arm64LibsChecked;
            result.elf16kUnaligned.addAll(elfReport.unalignedLibs);
        } catch (Throwable ignored) {}
        result.apkAbis.addAll(abis);

        // 3. Sensitive permissions & anti-scam permission combinations
        if (archiveInfo != null && archiveInfo.requestedPermissions != null) {
            LinkedHashSet<String> perms = new LinkedHashSet<>();
            for (String p : archiveInfo.requestedPermissions) {
                if ("android.permission.SYSTEM_ALERT_WINDOW".equals(p)) perms.add(tr(R.string.perm_overlay));
                else if ("android.permission.REQUEST_INSTALL_PACKAGES".equals(p)) perms.add(tr(R.string.perm_install_apk));
                else if ("android.permission.MANAGE_EXTERNAL_STORAGE".equals(p)) perms.add(tr(R.string.perm_all_files));
                else if ("android.permission.BIND_ACCESSIBILITY_SERVICE".equals(p)) perms.add(tr(R.string.perm_a11y));
                else if ("android.permission.READ_SMS".equals(p) || "android.permission.RECEIVE_SMS".equals(p)) perms.add(tr(R.string.perm_sms));
                else if ("android.permission.ACCESS_BACKGROUND_LOCATION".equals(p)) perms.add(tr(R.string.perm_bg_loc));
                else if ("android.permission.RECORD_AUDIO".equals(p)) perms.add(tr(R.string.perm_mic));
                else if ("android.permission.CAMERA".equals(p)) perms.add(tr(R.string.perm_camera));
            }
            result.dangerousPerms.addAll(perms);
            result.riskyCombos.addAll(CapabilityAndElfInspector.detectRiskyCombos(Arrays.asList(archiveInfo.requestedPermissions)));
        }

        // 4. Check ABI compatibility and free storage
        StringBuilder warn = new StringBuilder();
        if (!abis.isEmpty()) {
            boolean anySupported = false;
            for (String sup : Build.SUPPORTED_ABIS) {
                if (abis.contains(sup)) {
                    anySupported = true;
                    break;
                }
            }
            if (!anySupported) {
                warn.append(tr(R.string.warn_bad_abi, String.join(", ", abis)));
            }
        }
        try {
            StatFs stat = new StatFs(Environment.getDataDirectory().getAbsolutePath());
            long avail = stat.getAvailableBytes();
            if (result.totalSizeBytes > 0 && avail < result.totalSizeBytes * 2L) {
                if (warn.length() > 0) warn.append(" • ");
                warn.append(tr(R.string.warn_low_storage, avail / (1024.0 * 1024.0)));
            }
        } catch (Throwable ignored) {}
        if (warn.length() > 0) {
            result.compatWarning = warn.toString();
        }
    }

    private static void extractWith7zz(Context context, File archiveFile, File outDir) throws Exception {
        String nativeDir = context.getApplicationInfo().nativeLibraryDir;
        File bin = new File(nativeDir, "lib7zz.so");
        if (!bin.exists()) {
            throw new IllegalStateException(tr(R.string.err_no_7zz));
        }
        ProcessBuilder pb = new ProcessBuilder(
                bin.getAbsolutePath(),
                "x", "-y", "-p",
                "-o" + outDir.getAbsolutePath(),
                archiveFile.getAbsolutePath()
        );
        pb.environment().put("LD_LIBRARY_PATH", nativeDir);
        pb.redirectErrorStream(true);
        Process proc = pb.start();
        StringBuilder out = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (out.length() > 0) out.append('\n');
                out.append(line);
            }
        }
        int exit = proc.waitFor();
        if (exit != 0) {
            String msg = out.toString();
            if (msg.contains("Wrong password") || msg.contains("Encrypted")) {
                throw new IllegalStateException(tr(R.string.err_archive_password));
            }
            if (msg.contains("Cannot open") || msg.contains("Unexpected end of archive")) {
                throw new IllegalStateException(tr(R.string.err_archive_corrupt));
            }
            throw new IllegalStateException(tr(R.string.err_archive_extract, exit));
        }
    }

    private static void collectExtractedFiles(File dir, List<File> apks, List<File> obbs, List<File> bundles) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File f : children) {
            String name = f.getName();
            if ("__MACOSX".equals(name) || name.startsWith("._")) continue;
            if (f.isDirectory()) {
                collectExtractedFiles(f, apks, obbs, bundles);
            } else {
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.endsWith(".apk")) {
                    apks.add(f);
                } else if (lower.endsWith(".obb")) {
                    obbs.add(f);
                } else if (lower.endsWith(".apks") || lower.endsWith(".apkm")
                        || lower.endsWith(".xapk") || lower.endsWith(".zip")) {
                    bundles.add(f);
                }
            }
        }
    }

    private static List<File> filterFilesForDevice(List<File> allApks) {
        List<File> filtered = new ArrayList<>();
        for (File f : allApks) {
            if (matchesDeviceAbi(f.getName())) {
                filtered.add(f);
            }
        }
        return filtered.isEmpty() ? allApks : filtered;
    }

    private static boolean hasAnySplitApk(List<File> files) {
        for (File f : files) {
            String lower = f.getName().toLowerCase(Locale.ROOT);
            if (lower.startsWith("split_") || lower.contains("config.")) {
                return true;
            }
        }
        return false;
    }

    private static File findBaseFile(List<File> files) {
        for (File f : files) {
            if ("base.apk".equalsIgnoreCase(f.getName())) return f;
        }
        for (File f : files) {
            String lower = f.getName().toLowerCase(Locale.ROOT);
            if (!lower.startsWith("split_") && !lower.contains("config.")) return f;
        }
        return files.get(0);
    }

    private static String resolveFileName(Context context, Uri uri) {
        if ("content".equalsIgnoreCase(uri.getScheme())) {
            ContentResolver cr = context.getContentResolver();
            try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    String name = c.getString(0);
                    if (name != null && !name.trim().isEmpty()) return name.trim();
                }
            } catch (Throwable ignored) {}
        }
        String last = uri.getLastPathSegment();
        return last != null ? new File(last).getName() : "package.apk";
    }

    private static String sanitizeName(String name) {
        return name.replaceAll("[^a-zA-Z0-9._-]", "_");
    }

    private static void cleanupOldTemp(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - 600_000L;
        for (File f : files) {
            if (f.lastModified() < cutoff) {
                deleteRecursive(f);
            }
        }
    }

    public static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        f.delete();
    }

    private static String resolveRealPathFromContentUri(Context context, Uri uri) {
        if (context == null || uri == null) return null;
        try {
            String authority = uri.getAuthority();
            if ("com.android.externalstorage.documents".equals(authority)) {
                String docId = android.provider.DocumentsContract.getDocumentId(uri);
                if (docId != null && docId.startsWith("primary:")) {
                    File f = new File(android.os.Environment.getExternalStorageDirectory(),
                            docId.substring("primary:".length()));
                    if (f.exists() && f.isFile()) return f.getAbsolutePath();
                }
            } else if ("com.android.providers.downloads.documents".equals(authority)) {
                String docId = android.provider.DocumentsContract.getDocumentId(uri);
                if (docId != null && docId.startsWith("raw:")) {
                    File f = new File(docId.substring("raw:".length()));
                    if (f.exists() && f.isFile()) return f.getAbsolutePath();
                } else if (docId != null && docId.startsWith("msf:")) {
                    long id = Long.parseLong(docId.substring("msf:".length()));
                    Uri dl = android.content.ContentUris.withAppendedId(
                            android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, id);
                    String p = queryDataColumn(context, dl);
                    if (p != null) return p;
                }
            }
            String p = queryDataColumn(context, uri);
            if (p != null) return p;
            String embedded = SecurityGuards.extractStoragePathFromProviderPath(uri.getPath());
            if (embedded != null) {
                File f = new File(embedded);
                if (isAllowedStorageFallback(f)) return f.getAbsolutePath();
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static boolean isAllowedStorageFallback(File f) {
        try {
            if (f == null || !f.exists() || !f.isFile() || !f.canRead()) return false;
            String canon = f.getCanonicalPath();
            if (canon.startsWith("/storage/")) return true;
            String ext = android.os.Environment.getExternalStorageDirectory().getCanonicalPath();
            if (!ext.endsWith(File.separator)) ext += File.separator;
            return canon.startsWith(ext);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String queryDataColumn(Context context, Uri uri) {
        try (android.database.Cursor c = context.getContentResolver().query(
                uri, new String[]{"_data"}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String p = c.getString(0);
                if (p != null && !p.isEmpty()) {
                    File f = new File(p);
                    if (f.exists() && f.isFile()) return f.getAbsolutePath();
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
}
