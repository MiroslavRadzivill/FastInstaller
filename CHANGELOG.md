# Changelog

## v2.3
- Fixed `NoClassDefFoundError: io.github.libxposed.service.IXposedService$Stub` by bundling `interface-102.0.0.jar` alongside `service-102.0.0.jar`.
- Fixed `PrefsHelper` listener registration flag (`listenerRegistered` set only after `registerListener` succeeds).
- Clean single-DEX packaging and release signing (`CN=Neuromaniac AI`).
- Full Root / Shizuku session installer supporting `APK`, `APKS`, `APKM`, `XAPK`, `ZIP`, `RAR`, `7z`, and `OBB`.
- LSPosed API 102 install interception, global install-source spoofing with exclusions, `dex2oat` modes, Wi-Fi Receiver, and Quick Settings tiles.
