<div align="center">

# ⚡ FastInstaller

**Fast Root / Shizuku APK installer & LSPosed install-source manager for Android 8–16 (HyperOS / MIUI friendly)**

[![Release](https://img.shields.io/github/v/release/MiroslavRadzivill/FastInstaller?style=flat-square&color=00B894)](https://github.com/MiroslavRadzivill/FastInstaller/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/MiroslavRadzivill/FastInstaller/total?style=flat-square&color=0984E3)](https://github.com/MiroslavRadzivill/FastInstaller/releases/latest)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg?style=flat-square)](LICENSE)
![Platform](https://img.shields.io/badge/Android-8.0--16%20%28API%2026--36%29-3DDC84?style=flat-square&logo=android&logoColor=white)
![LSPosed](https://img.shields.io/badge/LSPosed-libxposed%20API%20102-6C5CE7?style=flat-square)
![Arch](https://img.shields.io/badge/ABI-arm64--v8a-0984E3?style=flat-square)

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/MiroslavRadzivill/FastInstaller"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="44" alt="Get it on Obtainium" /></a>

**English** · [Русский](#-русский)

</div>

---

## ✨ Features

- **All common package formats:** `APK`, `APKS`, `APKM`, `XAPK`, `ZIP`, `RAR`, `7z`, and `OBB` (bundled `lib7zz.so` extractor for complex archives).
- **Root & Shizuku backends:** automatic selection (`auto` / `root` / `shizuku`) via `pm install-create` / `install-write` / `install-commit` sessions or `PackageInstaller`.
- **One-tap system interception (LSPosed API 102):** intercepts package installs directly from file managers, browsers, and messengers — no extra dialogs when instant commit is enabled.
- **Global install-source spoofing & exclusions:** spoofs `getInstallSourceInfo` / `getInstallerPackageName` on the fly in `system_server` (defaults to `com.android.vending`, customizable package name + per-app exclusion list), synced via `RemotePreferences`.
- **Power-user install flags:**
  - Downgrade & low-target-SDK bypass (`--bypass-low-target-sdk-block`)
  - Update ownership request (`--request-update-ownership`, Android 14+)
  - Test-only (`-t`), don't kill (`--dont-kill`), target user (`--user`)
  - HyperOS / MIUI automatic `-i` fallback
- **Backup before update:** saves the currently installed APK to `Download/FastInstaller_Backups` before overwriting.
- **Batch archive install:** installs multiple APKs from a single archive.
- **Post-install `dex2oat` optimization:** `off` / `verify` / `speed-profile` / `speed` / `everything`.
- **Obsidian / OLED / Porcelain Light UI (v3.0.0):** clean minimal glass design staying on pure Java 11 Android Views (~1.9 MB APK) with **Ice / Indigo / Emerald / Dynamic** accents, contrast-safe accent buttons, tabular numerals (`tnum`), true rounded-top bottom sheets, clickable status capsule & **Diagnostics** sheet.
- **Smart-Verdict & interactive APK Passport:** green/amber/red pre-install verdict banner, interactive Passport chips (APK Signing Block `v2/v3/v3.1`, Play Frosting, Source Stamp, key rotation, 16 KB ELF page alignment, Split Diet savings, anti-scam permission combinations), tap-to-explain captions, `Prepare → Install → dex2oat` 3-step stepper with live timer, haptic success feedback, and one-tap **Rollback** from matching backups.
- **Wi-Fi Receiver with QR, PIN & live countdown:** built-in HTTP drag-and-drop uploader (`http://<ip>:<port>/?t=<pin>`) with a pure-Java QR code, one-time 6-digit PIN (`403` on invalid token), **Copy URL**, live `10:00 → 00:00` countdown timer, and upload/retry quotas (`SecurityGuards`).
- **Recent APKs & Install History:** shows up to 6 recent installables from `Download` right on the Home tab (with one-tap install & **Queue** batch multi-select), plus a **History** bottom sheet (last 30 installs with **All / OK / Errors** filter pills, version, backend, timestamp, and one-tap **Open**).
- **Safer install dialog & Options:** Appearance card (theme + accent) on top, split **Options** into **Common** and collapsible **Advanced** (warning note & amber risky flags), single source of truth for Google Play spoof (in **Source**), auto-compares APK SHA-256 against clipboard, highlights newly added dangerous permissions, and offers one-tap **Delete APK** after install.
- **7 languages (EN / RU / AR / ZH / ES / HI / FA):** RTL support (`android:supportsRtl="true"` for Arabic & Persian), icon+label bottom tabs, TalkBack `contentDescription` labels, and dynamic `lang`/`dir` on the Wi-Fi uploader page (new v3.0.0 strings in EN & RU with English fallback for other locales).
- **Quick Settings tiles:** instant recent APK picker & Play Store spoof toggle.

## 📦 Download & Install

| Asset | Notes |
| --- | --- |
| [`FastInstaller.apk`](https://github.com/MiroslavRadzivill/FastInstaller/releases/latest/download/FastInstaller.apk) | Signed release APK (~1.9 MB) |
| `FastInstaller-*-SHA256SUMS` | Checksum file published with each tagged release |

> **Signing certificate SHA-256:** `B9:8B:CA:C7:0D:05:E9:82:2A:70:6C:52:35:C6:1B:3E:19:CF:38:98:CA:65:04:CD:55:6D:4B:F3:08:5E:A1:03` (`CN=Neuromaniac AI`)

1. Download **`FastInstaller.apk`** from [Releases](https://github.com/MiroslavRadzivill/FastInstaller/releases/latest).
2. Install the APK (if switching from a build signed with a different key, uninstall the previous copy once).
3. *(Optional, for interception & source spoofing)* Enable **FastInstaller** in **LSPosed** with scope **System Framework (`android` / `system`)**, then reboot.
4. Open the app — the header status capsule should show **LSPosed • Root** (tap it anytime to open **Diagnostics**).

See [CHANGELOG.md](CHANGELOG.md) for release notes.

## 🧱 Architecture

```text
app/src/main/
├── AndroidManifest.xml            # XposedProvider, ShizukuProvider, QS tiles, dialog activities
├── resources/META-INF/xposed/     # module.prop (API 102), java_init.list, scope.list
├── jniLibs/arm64-v8a/             # lib7zz.so, libc++_shared.so
└── java/com/custom/fastinstaller/
    ├── InstallerHook.java         # system_server LSPosed hooks (intercept, source spoof, instant verification)
    ├── PrefsHelper.java           # Local prefs, theme/accent, install history, RemotePreferences sync
    ├── RootInstaller.java         # Root / Shizuku session installer & dex2oat runner
    ├── PackageInspector.java      # APK/APKS/APKM/XAPK/7z inspector & archive extractor
    ├── SigningBlockParser.java    # APK Signing Block v2/v3/v3.1, Play Frosting & Source Stamp parser
    ├── CapabilityAndElfInspector.java # 16 KB ELF alignment, Split Diet & risky combo checks
    ├── SecurityGuards.java        # Wi-Fi receiver PIN retry, upload & archive quotas
    ├── InstallActivity.java       # Verdict banner, Passport chips, 3-step stepper, timer & rollback
    ├── InstallService.java        # Foreground install service & notifications
    ├── MainActivity.java          # 3-tab UI, Appearance card, Bottom Sheets, Diagnostics, History filters
    ├── WifiReceiverServer.java    # Local LAN drag-and-drop HTTP uploader with PIN & 10-min timeout
    ├── QrCode.java                # Pure-Java zero-dependency QR code generator (Byte, ECC-L, v1–v4)
    ├── QuickRecentActivity.java   # Quick Settings recent APK picker & shared scanner
    ├── QuickInstallTileService.java
    ├── SpoofToggleTileService.java
    ├── InstallActionReceiver.java
    └── GlassUi.java               # Obsidian / OLED / Porcelain Light theme & accent engine
```

## 🛠️ Build Notes

Requires JDK 21 (targeting Java 11 bytecode), Android SDK 36 (`android.jar`, `aapt2`), `d8`, `apksigner`, plus:
- `io.github.libxposed:api:102.0.0` (compile-only)
- `io.github.libxposed:service:102.0.0` + **`io.github.libxposed:interface:102.0.0`** (both must be included in `d8` so `IXposedService$Stub` is present in `classes.dex`)
- `dev.rikka.shizuku:{api,aidl,provider,shared}:13.1.5`

Build via `scripts/build.sh` (reads `version.properties`). Pure-Java unit tests live in `tests/` (`SecurityGuardsTest.java`, `PassportInspectorTest.java`).

> Note: No signing keys or passwords are stored in this repository. Sign releases with your own keystore via `apksigner`.

---

## 🇷🇺 Русский

**FastInstaller** — быстрый нативный Root / Shizuku-установщик с модулем **LSPosed (libxposed API 102)** для Android 8–16 (адаптирован под HyperOS / MIUI).

### Возможности
- **Темы Obsidian / OLED / Светлая и акценты (v3.0.0):** чистый минималистичный интерфейс на чистых Java 11 Views (~1.9 МБ APK), акценты **Ice / Indigo / Emerald / Dynamic (Monet)**, контрастный текст кнопок (`accentContrast`), табличные цифры (`tnum`), настоящие Bottom Sheet с полоской захвата и кликабельная капсула статуса (**Диагностика**).
- **Умный вердикт и интерактивный APK Passport:** баннер безопасности (зелёный / жёлтый / красный), горизонтальная лента чипов (`v2/v3/v3.1`, `Play Frosting`, `Source Stamp`, ротация ключей, `16 КБ ELF`, `Split Diet`, риски) с пояснением по тапу, 3-шаговый степпер `Подготовка → Установка → dex2oat`, таймер, тактильный отклик и кнопка **Откатить** при наличии бэкапа.
- Установка `APK`, `APKS`, `APKM`, `XAPK`, `ZIP`, `RAR`, `7z` и `OBB` (встроенный `lib7zz.so`).
- Режимы `auto` / `root` / `shizuku`, сессионная установка `pm install-create/write/commit` и `PackageInstaller`.
- Перехват установки из любых приложений, файловых менеджеров и мессенджеров + мгновенный коммит.
- Глобальная подмена источника установки на лету (`getInstallSourceInfo` / `getInstallerPackageName`, по умолчанию `com.android.vending`) со списком исключений и синхронизацией через `RemotePreferences`.
- Откат версий, `--bypass-low-target-sdk-block`, `--request-update-ownership` (Android 14+), выбор `--user`, авто-обход HyperOS/MIUI (`-i`), бэкап старой версии в `Download/FastInstaller_Backups`, пакетная установка из архивов.
- Пост-установочная оптимизация `dex2oat` (`verify` / `speed-profile` / `speed` / `everything`).
- Встроенный Wi-Fi-приёмник с **QR-кодом**, одноразовым 6-значным **PIN** (`403` при неверном токене), копированием URL, живым таймером `10:00 → 00:00` и защитой лимитов (`SecurityGuards`).
- Недавние APK прямо на главной (в один тап или очередью **Очередь**), **История установок** с фильтрами **Все / Успешно / Ошибки** (последние 30 записей с открытием и очисткой), разделённые параметры (**Внешний вид** / **Обычные** / сворачиваемые **Для опытных**).
- Автосверка SHA-256 с буфером обмена, подсветка новых опасных разрешений, кнопка **Удалить APK** после успешной установки, иконки во вкладках и `contentDescription` для TalkBack.
- **7 языков (EN / RU / AR / ZH / ES / HI / FA):** поддержка RTL (`android:supportsRtl="true"` для арабского и фарси) и автоматический `lang`/`dir` на странице загрузки по Wi-Fi (новые строки v3.0.0 в EN и RU с откатом на EN).

### Установка
1. Скачай **`FastInstaller.apk`** из [Releases](https://github.com/MiroslavRadzivill/FastInstaller/releases/latest).
2. Установи (при переходе со сборки с другим ключом — один раз удали старую версию).
3. Включи **FastInstaller** в **LSPosed** (область действия — *Система / `system`*) и перезагрузи устройство.
4. Открой приложение: в шапке должен гореть статус **«LSPosed активен»** (или **«LSPosed active»**).

### Автор
Made by **Neuromaniac**

---

<div align="center">
<sub>If FastInstaller helps you, consider supporting it with a star ⭐ · Если проект полезен — поддержите его звездой ⭐</sub>
</div>
