package com.custom.fastinstaller;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java helper translating Android PackageManager error codes into clear EN/RU hints
 * and parsing {@code pm list users} output for Work / Clone / secondary profiles.
 */
public final class InstallErrorHelper {

    private static final Pattern USER_LINE = Pattern.compile("UserInfo\\{(\\d+):([^:}]+):");

    private InstallErrorHelper() {}

    public static String explain(String raw, boolean ru) {
        if (raw == null || raw.trim().isEmpty()) {
            return ru ? "Неизвестная ошибка установки" : "Unknown install error";
        }
        String hint = hintFor(raw, ru);
        if (hint == null) return raw;
        return hint + "\n\n" + raw;
    }

    public static String hintFor(String raw, boolean ru) {
        if (raw == null || raw.isEmpty()) return null;
        String u = raw.toUpperCase(Locale.ROOT);
        if (u.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || u.contains("INSTALL_FAILED_SIGNATURE_MISMATCH")
                || u.contains("INSTALL_PARSE_FAILED_INCONSISTENT_CERTIFICATES")) {
            return ru ? "Подпись APK отличается от установленной версии. Попробуй кнопку переустановки (или сначала удали старое приложение)."
                      : "APK signature differs from the installed version. Use reinstall (or uninstall the existing copy first).";
        }
        if (u.contains("INSTALL_FAILED_VERSION_DOWNGRADE")) {
            return ru ? "Версия APK ниже установленной. Включи опцию «Понижение версии (-d)»."
                      : "APK version is older than installed. Enable Allow Downgrade (-d).";
        }
        if (u.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION")) {
            return ru ? "Слишком старый targetSdk для этой версии Android. Включи обход targetSdk (--bypass-low-target-sdk-block)."
                      : "targetSdk is too old for this Android version. Enable --bypass-low-target-sdk-block.";
        }
        if (u.contains("INSTALL_FAILED_TEST_ONLY")) {
            return ru ? "Это тестовый APK (testOnly). Включи флаг «Тестовый (-t)» в разделе «Для опытных»."
                      : "This APK is marked testOnly. Enable the Test-Only (-t) flag in Advanced options.";
        }
        if (u.contains("INSTALL_FAILED_NO_MATCHING_ABIS")) {
            return ru ? "Архитектура APK не подходит для этого процессора (нужен arm64-v8a / universal)."
                      : "APK CPU ABI is incompatible with this device (needs arm64-v8a / universal).";
        }
        if (u.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE")) {
            return ru ? "Недостаточно свободного места на накопителе."
                      : "Insufficient storage space on device.";
        }
        if (u.contains("INSTALL_FAILED_USER_RESTRICTED")) {
            return ru ? "Установка запрещена политикой системы / MIUI / HyperOS («Установка через USB»)."
                      : "Install blocked by system/HyperOS policy (check Install via USB setting).";
        }
        if (u.contains("INSTALL_FAILED_VERIFICATION_FAILURE") || u.contains("INSTALL_FAILED_VERIFICATION_TIMEOUT")) {
            return ru ? "Блокировка проверщиком пакетов (Play Protect / система). Проверь режим Root / Shizuku."
                      : "Blocked by package verifier (Play Protect / system). Check Root/Shizuku mode.";
        }
        if (u.contains("INSTALL_FAILED_MISSING_SPLIT") || u.contains("INSTALL_FAILED_INVALID_APK")) {
            return ru ? "Не хватает сплит-файлов или APK повреждён. Ставь полный APKS/XAPK/APKM архив."
                      : "Missing split APK parts or corrupted file. Install the full APKS/XAPK/APKM bundle.";
        }
        if (u.contains("INSTALL_FAILED_CONFLICTING_PROVIDER") || u.contains("INSTALL_FAILED_DUPLICATE_PERMISSION")) {
            return ru ? "Конфликт ContentProvider / permission с другим установленным приложением или клоном."
                      : "ContentProvider or permission conflict with another installed app or clone.";
        }
        if (u.contains("INSTALL_FAILED_SHARED_USER_INCOMPATIBLE")) {
            return ru ? "Несовместимый sharedUserId (разные подписи системного/общего пакета)."
                      : "Incompatible sharedUserId signature with an existing package.";
        }
        if (u.contains("INSTALL_FAILED_MISSING_SHARED_LIBRARY")) {
            return ru ? "Отсутствует системная библиотека, требуемая этим APK."
                      : "A shared system library required by this APK is missing.";
        }
        if (u.contains("INSTALL_PARSE_FAILED_NO_CERTIFICATES")) {
            return ru ? "APK не подписан. Сначала подпиши файл (например, в MP-Manager-MT)."
                      : "APK is unsigned. Sign it first before installing.";
        }
        return null;
    }

    /** Parses {@code pm list users} output into ordered id -> label entries. */
    public static List<String[]> parseUsers(String output) {
        Map<String, String> found = new LinkedHashMap<>();
        if (output != null && !output.isEmpty()) {
            Matcher m = USER_LINE.matcher(output);
            while (m.find()) {
                String id = m.group(1);
                String name = m.group(2).trim();
                if (!id.isEmpty()) {
                    found.put(id, name);
                }
            }
        }
        List<String[]> out = new ArrayList<>();
        for (Map.Entry<String, String> e : found.entrySet()) {
            out.add(new String[]{e.getKey(), e.getValue()});
        }
        return out;
    }
}
