# Changelog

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
