# Отчёт по Задаче 001 + Read-Only Causal Bus v1

Исполнитель: Antigravity.

## Коммиты (в `main`)
- `db3d2d3` — **Авиапаспорт APK** (`SigningBlockParser.java`, `CapabilityAndElfInspector.java`, `PackageInspector.java`, `InstallActivity.java`, `tests/PassportInspectorTest.java`). CI `51793636873` = `success`.
- `1dc620c` — **Read-Only Causal Bus v1** (`CausalBusProvider.java`, `AndroidManifest.xml`). CI [`51818364234`](https://github.com/MiroslavRadzivill/FastInstaller/actions/runs/51818364234) = **`completed / success`**.

## Что сделано по Задаче 001
1. `SigningBlockParser.java`: разбор EOCD → APK Signing Block (`v2`/`v3`/`v3.1`, `Source Stamp V2`, `Play Frosting 0x2146444e`, `v3 Rotation 0x3ba06f8c`) с fallback.
2. `CapabilityAndElfInspector.java`: проверка ELF64 `PT_LOAD p_align >= 16384` в `lib/arm64-v8a/*.so`, объясняющие связки (`Accessibility + SMS`, `Accessibility + Notifications`, `Overlay + Sideload`), классификация `SplitDiet`.
3. Подключено в `PackageInspector.java` (повторное использование одного `ZipFile`) и `InstallActivity.java` (строка паспорта + Split Diet экономия).
4. `tests/PassportInspectorTest.java`: 17 проверок — зелёные локально и в CI.

## Дополнительно: Read-Only Causal Bus v1
- `com.custom.fastinstaller.causal` (`CausalBusProvider.java`): `protectionLevel="signature"` (`com.neuromaniac.permission.READ_CAUSAL_BUS`), только `call("causal.v1.query", pkg, null)`.
- Отдаёт безопасные улики: до 3 последних записей `install_history_json` (`INSTALLER_INSTALL_FAILED` / `INSTALLER_RECENT_INSTALL`), обновление <24ч (`INSTALLER_RECENT_UPDATE`), не-Play источник (`INSTALLER_NON_PLAY_SOURCE`), статус спуфа (`INSTALLER_SPOOF_ACTIVE`).

## Границы и остаток
- Матрица подмены источника установки не расширялась, секретов в репо нет.
- Из `TASK.md` отдельно стоит проверить/доделать при следующем заходе: явную текстовую пометку про Developer Verification в диалоге установки и аудит лимитов `WifiReceiverServer.java` (в коммите `db3d2d3` не менялись).

## Обновление: удаление Causal Bus
- Удалён `Read-Only Causal Bus v1` (`CausalBusProvider.java` и `READ_CAUSAL_BUS` из манифеста).

## Финальный статус (`ff75409`, CI `51839871105` = `success`)
- CI зелёный; свежий подписанный APK `CN=Neuromaniac AI` передан пользователю.
- Остаток на следующий шаг (по ревью Muse): явная пометка про Developer Verification в диалоге установки, аудит лимитов `WifiReceiverServer.java` и пересмотр дефолтных флагов.
