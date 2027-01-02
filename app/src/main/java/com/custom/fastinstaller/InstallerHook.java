package com.custom.fastinstaller;

import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam;
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam;
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class InstallerHook extends XposedModule {

    private static final String TAG = "FastInstallerHook";
    private static final String SELF_PKG = "io.github.neuromaniacai.fastinstaller";
    private static final String INSTALL_ACTIVITY = "com.custom.fastinstaller.InstallActivity";
    private static final String PLAY_STORE_PKG = "com.android.vending";
    private static final int PER_USER_RANGE = 100000;

    private static final Set<String> SYSTEM_EXCLUDED = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.shell",
            "com.android.vending",
            "com.google.android.gms",
            "com.google.android.gsf",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.xiaomi.market"
    )));

    // Cached preferences updated via RemotePreferences listener (zero disk/IPC I/O on hot path)
    private static volatile boolean interceptEnabled = true;
    private static volatile boolean instantCommitEnabled = true;
    private static volatile boolean spoofEnabled = true;
    private static volatile String spoofPackage = PLAY_STORE_PKG;
    private static volatile Set<String> excludedSet = Collections.emptySet();
    @SuppressWarnings("FieldCanBeLocal")
    private static SharedPreferences.OnSharedPreferenceChangeListener prefListener;

    // ActivityStarter reflection fields
    private static volatile Field intentField;
    private static volatile Field callingPkgField;
    private static volatile Field activityInfoField;
    private static volatile Field resolveInfoField;
    private static volatile Field userIdField;
    private static volatile Field componentSpecifiedField;

    // ComputerEngine reflection caches
    private static volatile Method getAppInfoMethod;
    private static volatile Method getPkgInfoMethod;
    private static volatile SigningInfo cachedTargetSigningInfo;
    private static volatile String cachedSigningPkg;
    private static volatile Constructor<?> cachedSourceInfoCtor;
    private static volatile int cachedSourceInfoCtorArgs = 0;

    private static volatile InstallerHook instance;
    private static final AtomicBoolean hooksInstalled = new AtomicBoolean(false);
    private static volatile boolean prefsReady = false;
    private static final ThreadLocal<Boolean> insideHook = ThreadLocal.withInitial(() -> false);
    private static final Set<String> loggedSpoofs = ConcurrentHashMap.newKeySet();

    private static void logLsp(int priority, String msg) {
        InstallerHook mod = instance;
        if (mod != null) {
            try {
                mod.log(priority, TAG, msg);
                return;
            } catch (Throwable ignored) {}
        }
        Log.println(priority, TAG, msg);
    }

    private static void logLsp(int priority, String msg, Throwable t) {
        InstallerHook mod = instance;
        if (mod != null) {
            try {
                mod.log(priority, TAG, msg, t);
                return;
            } catch (Throwable ignored) {}
        }
        Log.println(priority, TAG, msg + '\n' + Log.getStackTraceString(t));
    }

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        instance = this;
        String proc = param != null ? param.getProcessName() : "unknown";
        logLsp(Log.INFO, "onModuleLoaded process=" + proc + " api=" + getApiVersion()
                + " fw=" + getFrameworkName() + " " + getFrameworkVersion());
    }

    @Override
    public void onSystemServerStarting(SystemServerStartingParam param) {
        instance = this;
        ClassLoader cl = param != null ? param.getClassLoader() : null;
        logLsp(Log.INFO, "onSystemServerStarting cl=" + cl);
        installSystemHooks(cl);
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        instance = this;
        String pkg = param.getPackageName();
        if (!"android".equals(pkg) && !"system".equals(pkg)) {
            return;
        }
        logLsp(Log.INFO, "onPackageReady pkg=" + pkg + " cl=" + param.getClassLoader());
        installSystemHooks(param.getClassLoader());
    }

    private void installSystemHooks(ClassLoader cl) {
        if (cl == null || !hooksInstalled.compareAndSet(false, true)) {
            return;
        }
        ensurePrefsLoaded();
        hookActivityStarter(cl);
        hookComputerEngine(cl);
        hookInstantVerification(cl);
    }

    private void ensurePrefsLoaded() {
        if (prefsReady) return;
        try {
            SharedPreferences prefs = getRemotePreferences(PrefsHelper.PREFS_NAME);
            if (prefs == null) {
                logLsp(Log.WARN, "getRemotePreferences returned null");
                return;
            }
            refreshCachedPrefs(prefs);
            if (prefListener == null) {
                prefListener = (sp, key) -> refreshCachedPrefs(sp);
                prefs.registerOnSharedPreferenceChangeListener(prefListener);
            }
            prefsReady = true;
            logLsp(Log.INFO, "Prefs loaded: spoofEnabled=" + spoofEnabled
                    + " spoof=" + spoofPackage + " intercept=" + interceptEnabled
                    + " excluded=" + excludedSet.size());
        } catch (Throwable t) {
            logLsp(Log.WARN, "RemotePreferences init retry pending", t);
        }
    }

    private static void refreshCachedPrefs(SharedPreferences prefs) {
        try {
            interceptEnabled = prefs.getBoolean(PrefsHelper.KEY_INTERCEPT_ENABLED, true);
            instantCommitEnabled = prefs.getBoolean(PrefsHelper.KEY_INSTANT_COMMIT, true);
            spoofEnabled = prefs.getBoolean(PrefsHelper.KEY_SPOOF_ENABLED, true);
            String sp = prefs.getString(PrefsHelper.KEY_SPOOF_PACKAGE, PLAY_STORE_PKG);
            spoofPackage = (sp == null || sp.trim().isEmpty()) ? PLAY_STORE_PKG : sp.trim();
            excludedSet = parseSet(prefs, PrefsHelper.KEY_EXCLUDED_CSV, PrefsHelper.KEY_EXCLUDED_PACKAGES);
        } catch (Throwable ignored) {}
    }

    private static Set<String> parseSet(SharedPreferences prefs, String csvKey, String setKey) {
        String csv = prefs.getString(csvKey, null);
        if (csv != null) {
            if (csv.trim().isEmpty()) return Collections.emptySet();
            Set<String> out = new HashSet<>();
            for (String item : csv.split(",")) {
                String t = item.trim();
                if (!t.isEmpty()) out.add(t);
            }
            return out.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(out);
        }
        Set<String> set = prefs.getStringSet(setKey, null);
        return set == null || set.isEmpty() ? Collections.emptySet() : Collections.unmodifiableSet(new HashSet<>(set));
    }

    // ==================== 1. Installer Intent Interception ====================

    private void hookActivityStarter(ClassLoader cl) {
        try {
            Class<?> starterClass = Class.forName("com.android.server.wm.ActivityStarter", false, cl);
            for (Method m : starterClass.getDeclaredMethods()) {
                if (!"executeRequest".equals(m.getName()) || m.getParameterCount() != 1) {
                    continue;
                }
                Class<?> reqClass = m.getParameterTypes()[0];
                initRequestFields(reqClass);
                hookRequestResolveActivity(reqClass);
                hook(m)
                        .setId("fastinstaller.ActivityStarter.executeRequest")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try {
                                if (!prefsReady) ensurePrefsLoaded();
                                if (interceptEnabled) {
                                    Object req = chain.getArg(0);
                                    if (req != null) {
                                        maybeRedirectInstallIntent(req, true);
                                    }
                                }
                            } catch (Throwable t) {
                                logLsp(Log.WARN, "Intercept error", t);
                            }
                            return chain.proceed();
                        });
                logLsp(Log.INFO, "Hooked " + m.toGenericString());
                break;
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "Failed to hook ActivityStarter", t);
        }
    }

    private void hookRequestResolveActivity(Class<?> reqClass) {
        try {
            for (Method m : reqClass.getDeclaredMethods()) {
                if (!"resolveActivity".equals(m.getName())) continue;
                hook(m)
                        .setId("fastinstaller.ActivityStarter.Request.resolveActivity")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(chain -> {
                            try {
                                if (!prefsReady) ensurePrefsLoaded();
                                if (interceptEnabled) {
                                    Object req = chain.getThisObject();
                                    if (req != null) {
                                        maybeRedirectInstallIntent(req, false);
                                    }
                                }
                            } catch (Throwable t) {
                                logLsp(Log.WARN, "resolveActivity intercept error", t);
                            }
                            return chain.proceed();
                        });
                logLsp(Log.INFO, "Hooked " + m.toGenericString());
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "Failed to hook Request.resolveActivity", t);
        }
    }

    private static Field findFieldQuiet(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void initRequestFields(Class<?> reqClass) {
        if (intentField == null) intentField = findFieldQuiet(reqClass, "intent");
        if (callingPkgField == null) callingPkgField = findFieldQuiet(reqClass, "callingPackage");
        if (activityInfoField == null) activityInfoField = findFieldQuiet(reqClass, "activityInfo");
        if (resolveInfoField == null) resolveInfoField = findFieldQuiet(reqClass, "resolveInfo");
        if (userIdField == null) userIdField = findFieldQuiet(reqClass, "userId");
        if (componentSpecifiedField == null) componentSpecifiedField = findFieldQuiet(reqClass, "componentSpecified");
    }

    private static boolean syncActivityInfoToSelf(Object req) {
        if (activityInfoField == null) return false;
        try {
            ActivityInfo curInfo = (ActivityInfo) activityInfoField.get(req);
            if (curInfo != null && SELF_PKG.equals(curInfo.packageName)) {
                return true;
            }
            int userId = 0;
            if (userIdField != null) {
                Object uidObj = userIdField.get(req);
                if (uidObj instanceof Integer) {
                    userId = (Integer) uidObj;
                }
            }
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object pm = atClass.getMethod("getPackageManager").invoke(null);
            if (pm == null) return false;
            ComponentName cn = new ComponentName(SELF_PKG, INSTALL_ACTIVITY);
            ActivityInfo selfInfo = null;
            for (Method m : pm.getClass().getMethods()) {
                if (!"getActivityInfo".equals(m.getName())) continue;
                Class<?>[] pt = m.getParameterTypes();
                if (pt.length == 3 && pt[0] == ComponentName.class
                        && (pt[1] == int.class || pt[1] == long.class)
                        && pt[2] == int.class) {
                    Object arg1 = pt[1] == long.class ? 0L : 0;
                    selfInfo = (ActivityInfo) m.invoke(pm, cn, arg1, userId);
                    break;
                }
            }
            if (selfInfo == null) return false;
            activityInfoField.set(req, selfInfo);
            if (resolveInfoField != null) {
                resolveInfoField.set(req, null);
            }
            return true;
        } catch (Throwable t) {
            logLsp(Log.WARN, "Failed to sync ActivityInfo to FastInstaller", t);
            return false;
        }
    }

    private static void maybeRedirectInstallIntent(Object req, boolean checkResolvedInfo)
            throws IllegalAccessException {
        if (intentField == null) return;
        Intent intent = (Intent) intentField.get(req);
        if (intent == null) return;

        if (intent.hasExtra("skip_fast_installer")) return;
        if (SELF_PKG.equals(intent.getPackage())) return;
        if (intent.getComponent() != null && SELF_PKG.equals(intent.getComponent().getPackageName())) return;

        if (callingPkgField != null) {
            Object caller = callingPkgField.get(req);
            if (SELF_PKG.equals(caller)) return;
        }

        String action = intent.getAction();
        if (Intent.ACTION_DELETE.equals(action) || Intent.ACTION_UNINSTALL_PACKAGE.equals(action)) {
            return;
        }

        boolean shouldRedirect = false;
        if ("android.content.pm.action.CONFIRM_INSTALL".equals(action)) {
            if (callingPkgField != null) {
                Object caller = callingPkgField.get(req);
                if (PLAY_STORE_PKG.equals(caller) || "com.xiaomi.market".equals(caller)) {
                    return;
                }
            }
            shouldRedirect = true;
        } else if (Intent.ACTION_INSTALL_PACKAGE.equals(action)) {
            shouldRedirect = true;
        } else if (Intent.ACTION_VIEW.equals(action)) {
            String type = intent.getType();
            Uri data = intent.getData();
            String path = data != null ? data.toString().toLowerCase() : "";
            shouldRedirect = "application/vnd.android.package-archive".equalsIgnoreCase(type)
                    || path.endsWith(".apk")
                    || path.endsWith(".apks")
                    || path.endsWith(".apkm")
                    || path.endsWith(".xapk")
                    || path.endsWith(".zip")
                    || path.endsWith(".rar")
                    || path.endsWith(".7z");
        }

        if (!shouldRedirect) return;
        if (checkResolvedInfo && !syncActivityInfoToSelf(req)) {
            // Avoid rewriting intent without matching ActivityInfo (causes ClassNotFoundException in target process)
            return;
        }
        intent.setComponent(null);
        intent.setPackage(null);
        intent.setClassName(SELF_PKG, INSTALL_ACTIVITY);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (componentSpecifiedField != null) {
            try {
                componentSpecifiedField.setBoolean(req, true);
            } catch (Throwable ignored) {}
        }
    }

    // ==================== 2. Global Install Source Spoofing ====================

    private void hookComputerEngine(ClassLoader cl) {
        try {
            Class<?> computerClass = Class.forName("com.android.server.pm.ComputerEngine", false, cl);
            initComputerHelpers(computerClass);

            int idxInstaller = 0;
            int idxSource = 0;

            Class<?> c = computerClass;
            while (c != null && c != Object.class) {
                for (Method m : c.getDeclaredMethods()) {
                    String name = m.getName();
                    Class<?>[] params = m.getParameterTypes();

                    if ("getInstallerPackageName".equals(name) && params.length >= 1 && params[0] == String.class) {
                        final int userIdArgIndex = findLastIntArgIndex(params);
                        try {
                            deoptimize(m);
                        } catch (Throwable ignored) {}
                        hook(m).setId("fastinstaller.ce.installer." + (idxInstaller++))
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    if (!prefsReady) ensurePrefsLoaded();
                                    Object orig = chain.proceed();
                                    if (!spoofEnabled || Boolean.TRUE.equals(insideHook.get())) return orig;
                                    if (spoofPackage.equals(orig)) return orig;
                                    String pkg = (String) chain.getArg(0);
                                    int userId = resolveUserId(chain, userIdArgIndex);
                                    if (shouldSpoof(chain.getThisObject(), pkg, userId)) {
                                        logSpoofOnce("getInstallerPackageName", pkg, String.valueOf(orig), spoofPackage);
                                        return spoofPackage;
                                    }
                                    return orig;
                                });
                        logLsp(Log.INFO, "Hooked " + m.toGenericString());
                    } else if ("getInstallSourceInfo".equals(name) && params.length >= 1 && params[0] == String.class) {
                        final int userIdArgIndex = findLastIntArgIndex(params);
                        try {
                            deoptimize(m);
                        } catch (Throwable ignored) {}
                        hook(m).setId("fastinstaller.ce.source." + (idxSource++))
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    if (!prefsReady) ensurePrefsLoaded();
                                    Object orig = chain.proceed();
                                    if (!spoofEnabled || Boolean.TRUE.equals(insideHook.get())) return orig;
                                    InstallSourceInfo origInfo = orig instanceof InstallSourceInfo ? (InstallSourceInfo) orig : null;
                                    if (isAlreadySpoofedSource(origInfo)) return orig;
                                    String pkg = (String) chain.getArg(0);
                                    int userId = resolveUserId(chain, userIdArgIndex);
                                    if (shouldSpoof(chain.getThisObject(), pkg, userId)) {
                                        InstallSourceInfo spoofed = createSpoofedSourceInfo(chain.getThisObject(), origInfo, userId);
                                        if (spoofed != null) {
                                            String origDesc = describeOrigSource(origInfo);
                                            logSpoofOnce("getInstallSourceInfo", pkg, origDesc, spoofPackage);
                                            return spoofed;
                                        }
                                    }
                                    return orig;
                                });
                        logLsp(Log.INFO, "Hooked " + m.toGenericString());
                    }
                }
                c = c.getSuperclass();
            }

            logLsp(Log.INFO, "Hooked ComputerEngine: installer=" + idxInstaller + " source=" + idxSource
                    + " getAppInfo=" + (getAppInfoMethod != null) + " getPkgInfo=" + (getPkgInfoMethod != null));
        } catch (Throwable t) {
            logLsp(Log.WARN, "Failed to hook ComputerEngine", t);
        }
    }

    private static boolean isAlreadySpoofedSource(InstallSourceInfo info) {
        if (info == null) return false;
        if (!spoofPackage.equals(info.getInstallingPackageName())) return false;
        if (Build.VERSION.SDK_INT >= 30) {
            if (!spoofPackage.equals(info.getInitiatingPackageName())) return false;
            if (info.getOriginatingPackageName() != null) return false;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (info.getPackageSource() != PackageInstallerCompat.PACKAGE_SOURCE_STORE) return false;
        }
        return true;
    }

    private static String describeOrigSource(InstallSourceInfo info) {
        if (info == null) return "null";
        String inst = String.valueOf(info.getInstallingPackageName());
        if (!spoofPackage.equals(inst)) return inst;
        String init = Build.VERSION.SDK_INT >= 30 ? String.valueOf(info.getInitiatingPackageName()) : "?";
        int src = Build.VERSION.SDK_INT >= 33 ? info.getPackageSource() : -1;
        return inst + "(init=" + init + ",src=" + src + ")";
    }

    private static int findLastIntArgIndex(Class<?>[] params) {
        for (int i = params.length - 1; i >= 1; i--) {
            if (params[i] == int.class) return i;
        }
        return -1;
    }

    private static int resolveUserId(XposedInterface.Chain chain, int userIdArgIndex) {
        if (userIdArgIndex >= 1) {
            try {
                Object val = chain.getArg(userIdArgIndex);
                if (val instanceof Integer) {
                    int u = (Integer) val;
                    if (u >= 0) return u;
                }
            } catch (Throwable ignored) {}
        }
        return Binder.getCallingUid() / PER_USER_RANGE;
    }

    private static void logSpoofOnce(String method, String pkg, String orig, String spoofed) {
        if (loggedSpoofs.size() > 128) {
            loggedSpoofs.clear();
        }
        String key = method + "|" + pkg + "|" + orig + "->" + spoofed;
        if (loggedSpoofs.add(key)) {
            logLsp(Log.INFO, method + "(" + pkg + ") orig=" + orig + " -> spoofed=" + spoofed);
        }
    }

    private static void initComputerHelpers(Class<?> computerClass) {
        try {
            Class<?> c = computerClass;
            while (c != null && c != Object.class) {
                for (Method m : c.getDeclaredMethods()) {
                    String n = m.getName();
                    Class<?>[] p = m.getParameterTypes();
                    if (getAppInfoMethod == null && "getApplicationInfo".equals(n)
                            && p.length == 3 && p[0] == String.class && p[1] == long.class && p[2] == int.class) {
                        m.setAccessible(true);
                        getAppInfoMethod = m;
                    } else if (getPkgInfoMethod == null && "getPackageInfo".equals(n)
                            && p.length == 3 && p[0] == String.class && p[1] == long.class && p[2] == int.class) {
                        m.setAccessible(true);
                        getPkgInfoMethod = m;
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "initComputerHelpers failed", t);
        }
    }

    private static boolean shouldSpoof(Object computer, String pkg, int userId) {
        if (pkg == null || pkg.isEmpty()) return false;
        if (SYSTEM_EXCLUDED.contains(pkg) || excludedSet.contains(pkg)) return false;
        if (computer == null || getAppInfoMethod == null) return true;
        insideHook.set(true);
        try {
            ApplicationInfo ai = (ApplicationInfo) getAppInfoMethod.invoke(computer, pkg, 0L, userId);
            if (ai != null) {
                int sysFlags = ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP;
                if ((ai.flags & sysFlags) != 0) {
                    return false;
                }
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "shouldSpoof getApplicationInfo failed for " + pkg, t);
        } finally {
            insideHook.set(false);
        }
        return true;
    }

    private static InstallSourceInfo createSpoofedSourceInfo(Object computer, InstallSourceInfo orig, int userId) {
        String targetPkg = spoofPackage;
        SigningInfo signingInfo = getTargetSigningInfo(computer, targetPkg, userId);
        if (signingInfo == null && orig != null && Build.VERSION.SDK_INT >= 30) {
            signingInfo = orig.getInitiatingPackageSigningInfo();
        }
        String updateOwner = Build.VERSION.SDK_INT >= 34 && orig != null ? orig.getUpdateOwnerPackageName() : null;
        int packageSource = Build.VERSION.SDK_INT >= 33 ? PackageInstallerCompat.PACKAGE_SOURCE_STORE : 2;

        try {
            if (cachedSourceInfoCtor == null) {
                for (Constructor<?> c : InstallSourceInfo.class.getDeclaredConstructors()) {
                    c.setAccessible(true);
                    int n = c.getParameterCount();
                    if (n >= 4 && n <= 6 && n > cachedSourceInfoCtorArgs) {
                        cachedSourceInfoCtor = c;
                        cachedSourceInfoCtorArgs = n;
                    }
                }
                if (cachedSourceInfoCtor != null) {
                    logLsp(Log.INFO, "Using InstallSourceInfo ctor(" + cachedSourceInfoCtorArgs + "): "
                            + cachedSourceInfoCtor.toGenericString());
                } else {
                    logLsp(Log.WARN, "No compatible InstallSourceInfo constructor found");
                }
            }
            if (cachedSourceInfoCtor != null) {
                switch (cachedSourceInfoCtorArgs) {
                    case 6:
                        return (InstallSourceInfo) cachedSourceInfoCtor.newInstance(
                                targetPkg, signingInfo, null, targetPkg, updateOwner, packageSource);
                    case 5:
                        return (InstallSourceInfo) cachedSourceInfoCtor.newInstance(
                                targetPkg, signingInfo, null, targetPkg, packageSource);
                    case 4:
                        return (InstallSourceInfo) cachedSourceInfoCtor.newInstance(
                                targetPkg, signingInfo, null, targetPkg);
                }
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "InstallSourceInfo ctor failed", t);
        }
        return null;
    }

    private static SigningInfo getTargetSigningInfo(Object computer, String targetPkg, int userId) {
        if (targetPkg.equals(cachedSigningPkg) && cachedTargetSigningInfo != null) {
            return cachedTargetSigningInfo;
        }
        if (computer == null || getPkgInfoMethod == null) return null;
        insideHook.set(true);
        try {
            long flags = PackageManager.GET_SIGNING_CERTIFICATES;
            PackageInfo pi = (PackageInfo) getPkgInfoMethod.invoke(computer, targetPkg, flags, userId);
            if (pi != null && pi.signingInfo != null) {
                cachedTargetSigningInfo = pi.signingInfo;
                cachedSigningPkg = targetPkg;
                return pi.signingInfo;
            }
        } catch (Throwable t) {
            logLsp(Log.WARN, "getTargetSigningInfo failed for " + targetPkg, t);
        } finally {
            insideHook.set(false);
        }
        return null;
    }

    // ==================== 3. Instant Commit (Verification Skip) ====================

    private void hookInstantVerification(ClassLoader cl) {
        String[] candidates = {
                "com.android.server.pm.VerifyingSession",
                "com.android.server.pm.VerificationUtils"
        };
        int hooked = 0;
        for (String clsName : candidates) {
            try {
                Class<?> cls = Class.forName(clsName, false, cl);
                for (Method m : cls.getDeclaredMethods()) {
                    String name = m.getName();
                    if (m.getReturnType() == boolean.class
                            && ("isVerificationEnabled".equals(name) || "isAdbVerificationEnabled".equals(name))) {
                        final boolean isAdbMethod = "isAdbVerificationEnabled".equals(name);
                        hook(m).setId("fastinstaller.verify." + (hooked++))
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    if (!prefsReady) ensurePrefsLoaded();
                                    if (instantCommitEnabled) {
                                        int uid = Binder.getCallingUid();
                                        if (isAdbMethod || uid == 0 || uid == 2000 || isFastInstallerSession(chain.getThisObject())) {
                                            return false;
                                        }
                                    }
                                    return chain.proceed();
                                });
                    } else if (m.getReturnType() == long.class && "getVerificationTimeout".equals(name)) {
                        hook(m).setId("fastinstaller.verify_to." + (hooked++))
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(chain -> {
                                    if (!prefsReady) ensurePrefsLoaded();
                                    if (instantCommitEnabled) {
                                        int uid = Binder.getCallingUid();
                                        if (uid == 0 || uid == 2000 || isFastInstallerSession(chain.getThisObject())) {
                                            return 1000L;
                                        }
                                    }
                                    return chain.proceed();
                                });
                    }
                }
            } catch (Throwable ignored) {}
        }
        logLsp(Log.INFO, "Hooked InstantVerification methods=" + hooked);
    }

    private static boolean isFastInstallerSession(Object session) {
        if (session == null) return false;
        try {
            Class<?> c = session.getClass();
            while (c != null && c != Object.class) {
                for (Field f : c.getDeclaredFields()) {
                    String fn = f.getName();
                    if ("mOriginatingUid".equals(fn) || "mInstallerUid".equals(fn)
                            || "mInstallerPackageName".equals(fn)) {
                        f.setAccessible(true);
                        Object val = f.get(session);
                        if (val instanceof Integer && ((Integer) val == 0 || (Integer) val == 2000)) {
                            return true;
                        }
                        if (SELF_PKG.equals(val)) {
                            return true;
                        }
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static final class PackageInstallerCompat {
        static final int PACKAGE_SOURCE_STORE = 2;
    }
}
