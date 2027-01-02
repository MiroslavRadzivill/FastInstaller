# Changelog

## v4.0.2
- **Fixed browser download hijacking (`No content provider: https://...`):** `InstallerHook` now only intercepts `file://` and `content://` intents (never `http://` / `https://` links ending in `.apk` / `.zip` / etc.), and checks extensions strictly on `uri.getPath()`. `InstallActivity` also forwards any web URL back to the browser/downloader as a safety net.
- **Fixed unreachable file-manager `FileProvider` URIs (e.g. Root Explorer `No content provider: content://com.speedsoftware.rootexplorer.fileprovider/root/storage/...`):** when `ContentResolver.openInputStream` fails, `PackageInspector` now falls back to a canonicalized readable path strictly under `/storage/`.

## v4.0.1
- **Collapsible Recent Files card:** tap the `Recent Files` header (shows item count pill and animated chevron, or amber `!` badge when all-files access is missing) to expand/collapse the list with smooth transition. Defaults to collapsed so `System & Interception` sits visibly above the floating bottom bar, and remembers your choice (`PrefsHelper.KEY_RECENT_EXPANDED`). Batch select button appears only when expanded.

## v3.0.1
- **Fixed stepper label clipping:** switched `InstallActivity` progress stepper to a 2-row layout (aligned dots/lines row + equal-weight full-width labels row) so labels never clip (`Подготовка` / `Установка` / `dex2oat`).
- **Cleaner completion state:** localized live timer (`%1$s с` / `%1$s s`), removed duplicate timer next to `Installed in X.XX s`, tinted progress bar green on completion, and localized `16 КБ ELF` / `4 КБ ELF` chips.
- **Unclipped notification actions:** shortened action labels (`Info` / `Delete`, `Инфо` / `Удалить`) so all 3 buttons fit cleanly without ellipsis in HyperOS notification shade.

## v3.0.0
- **Obsidian / OLED / Porcelain Light themes & selectable accents:** crisp minimal glass palette in `GlassUi.java` with **Ice**, **Indigo**, **Emerald**, and **Dynamic (Monet)** accent options, AA/AAA contrast-safe button text (`accentContrast`), tabular numerals (`tnum`), and a single subtle top glow (no multi-orb blur soup).
- **Smart-Verdict & interactive APK Passport (`InstallActivity`):** green/amber/red verdict banner directly under the header plus horizontally scrollable Passport chips (`V2/V3/V3.1`, `Play Frosting`, `Source Stamp`, `v3 Rotation`, `16 KB ELF`, `Split Diet −%`, `Risks`) with tap-to-explain captions.
- **3-step install stepper, live timer & rollback:** `Prepare → Install → dex2oat` stepper with live `0.0 s` counter, haptic feedback on completion, active source pill, and one-tap **Rollback** button whenever a matching backup exists in `Download/FastInstaller_Backups`.
- **True Bottom Sheets & Diagnostics:** converted modal dialogs into rounded-top bottom sheets with drag handles and slide-up transitions; added a clickable header status capsule opening **Diagnostics** (LSPosed API 102, backend, all-files access shortcut, Instant Commit, spoof package, version).
- **History filter pills & live Wi-Fi countdown:** added **All / OK / Errors** filter pills with counts in Install History and a live `10:00 → 00:00` countdown timer in the Wi-Fi Receiver sheet.
- **Build & docs:** pure Java 11 Android Views (no Compose rewrite, ~1.9 MB APK), synced `README.md` architecture tree (`SigningBlockParser`, `CapabilityAndElfInspector`, `SecurityGuards`).

## v2.6.3
- **APK Passport:** inspects APK Signing Block v2/v3/v3.1, Play Frosting metadata, 16 KB ELF page alignment, anti-scam permission combinations, and Split Diet details directly in the install dialog.
- **Wi-Fi receiver security hardening:** PIN retry/upload/archive quotas with `SecurityGuardsTest` and signing certificate check.
- **Reproducible CI builds:** added `scripts/build.sh`, `version.properties`, dynamic `about_title`, and tag-based signed GitHub Releases.

## v2.6.2
- **Fixed offline ~1 min install hang (`com.google.android.verifier` / `verifier_timeout=17000`):** temporarily caps `verifier_timeout=100` (and `upload_apk_enable=0`, `verifier_verify_adb_installs=0`, `package_verifier_enable=0`) around `pm install-commit` when Instant Commit is enabled, restoring exact original values in `finally`. Verified offline on HyperOS: `0.96s` real time!
- Added `pm install-commit` timing log (`Log.i("FastInstaller", ...)`) for diagnostics.
- Bumped `about_title` to `v2.6.2` across all 7 languages.

## v2.6.1
- **Fixed offline ~60s install delay:** temporarily disables `verifier_verify_adb_installs` and `package_verifier_enable` around `pm install-commit` when Instant Commit is enabled (restoring exact original values in `finally`), and strengthened `InstallerHook.hookInstantVerification` (`mInstallerUid` + `getVerificationTimeout` cap).
- **Fixed missing recent APKs in `Download`:** added `MediaStore.Files` query and root `find`/`stat` fallback (sorted by mtime), added Telegram `Android/media/` path, expanded scan depth to 3, and added a one-tap **Grant all-files access** banner on Android 11+ when `MANAGE_EXTERNAL_STORAGE` is not granted.
- **Delete APK from `content://` URIs:** added `resolveRealPathFromContentUri()` in `PackageInspector` so the **Delete APK** action appears both in the install notification and on the success screen even when opened from Downloads/Files/Telegram.
- **Localization:** added 2 new strings across all 7 languages (261 strings each) and bumped `about_title` to `v2.6.1`.

## v2.6
- **Single source of truth for install source:** removed the duplicate Google Play spoof toggle from the **Options** tab (lives solely in **Source**).
- **Split Options tab:** separated into **Common options** and a collapsible **Advanced options** section with a warning note and amber labels for risky flags (downgrade / test-only).
- **Recent APKs on Home tab:** displays up to 6 recent installables from `Download` with one-tap install and a **Queue** batch multi-select mode.
- **Install History:** records the last 30 installs (`✓`/`✕`, version, backend, timestamp) with a **History** quick-tool dialog, one-tap **Open**, and **Clear**.
- **Safer Wi-Fi Receiver:** added a pure-Java QR code (`QrCode.java`), one-time 6-digit PIN (`?t=`), HTTP `403` protection on invalid token, **Copy URL**, and 10-minute auto-stop timeout.
- **Install dialog safety & cleanup:** auto-compares APK SHA-256 against a 64-hex hash in the clipboard, highlights newly added dangerous permissions, and adds a one-tap **Delete APK** button after success.
- **Navigation & Accessibility:** added vector icons to bottom tabs (`11sp` labels) and `contentDescription` labels across tabs, badges, buttons, switches, and rows.
- **Localization:** synced 20 new strings across all **7 languages** (EN, RU, AR, ZH, ES, HI, FA — **259 strings** each), fixed `%1` format specifiers, and bumped `about_title` to `v2.6`.

## v2.5
- Added 3 new full localizations (239 string resources each): **Spanish (`values-es/`)**, **Hindi (`values-hi/`)**, and **Persian / Farsi (`values-fa/`)**.
- Now supports **7 languages total**: EN, RU, AR (RTL), ZH, ES, HI, FA (RTL).
- Updated `about_title` to `v2.5` across all 7 locales.

## v2.4
- Full localization across **4 languages**: English (`values/`), Russian (`values-ru/`), Arabic (`values-ar/`), and Simplified Chinese (`values-zh/`) — 239 string resources each.
- Enabled full RTL support (`android:supportsRtl="true"`) in `AndroidManifest.xml` and dynamic `lang`/`dir` attributes in the Wi-Fi Receiver web page.
- Localized Quick Settings tile labels (`@string/tile_quick_install`, `@string/tile_spoof_toggle`), dialogs, notifications, permission hints, error messages, and Wi-Fi uploader UI.
- Removed all hardcoded Cyrillic strings from Java sources and manifest.
- Replaced fragile localized string matching in `RootInstaller` with a typed `NoRootException`.

## v2.3
- Fixed `NoClassDefFoundError: io.github.libxposed.service.IXposedService$Stub` by bundling `interface-102.0.0.jar` alongside `service-102.0.0.jar`.
- Fixed `PrefsHelper` listener registration flag (`listenerRegistered` set only after `registerListener` succeeds).
- Clean single-DEX packaging and release signing (`CN=Neuromaniac AI`).
- Full Root / Shizuku session installer supporting `APK`, `APKS`, `APKM`, `XAPK`, `ZIP`, `RAR`, `7z`, and `OBB`.
- LSPosed API 102 install interception, global install-source spoofing with exclusions, `dex2oat` modes, Wi-Fi Receiver, and Quick Settings tiles.
