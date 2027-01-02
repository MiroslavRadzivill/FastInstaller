#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

# Read single source of truth for version & SDK levels
source "$ROOT/version.properties"

WORK="${WORK_DIR:-${PREFIX:-$ROOT/build}/tmp_fi_build}"
DEPS="${DEPS_DIR:-$ROOT/.deps}"
OUT_DIR="${OUT_DIR:-$ROOT/out}"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$DEPS" "$OUT_DIR"

# Locate Android SDK tools
ANDROID_SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$ANDROID_SDK" ]; then
  echo "Error: ANDROID_HOME or ANDROID_SDK_ROOT must be set." >&2
  exit 1
fi
ANDROID_JAR="${ANDROID_JAR:-$ANDROID_SDK/platforms/android-${compileSdk}/android.jar}"
if [ ! -f "$ANDROID_JAR" ]; then
  echo "Error: android.jar not found at $ANDROID_JAR" >&2
  exit 1
fi

BT_DIR="$(ls -d "$ANDROID_SDK/build-tools/"* 2>/dev/null | sort -V | tail -n1 || true)"
AAPT2="${AAPT2:-$(command -v aapt2 || echo "$BT_DIR/aapt2")}"
D8="${D8:-$(command -v d8 || echo "$BT_DIR/d8")}"
APKSIGNER_JAR="${APKSIGNER_JAR:-}"
APKSIGNER_BIN="${APKSIGNER:-$(command -v apksigner || echo "$BT_DIR/apksigner")}"

fetch_aar_jar() {
  local group_path="$1" artifact="$2" ver="$3"
  local jar_out="$DEPS/${artifact}-${ver}.jar"
  if [ -f "$jar_out" ]; then
    echo "$jar_out"
    return 0
  fi
  local aar_tmp="$WORK/${artifact}-${ver}.aar"
  local url="https://repo.maven.apache.org/maven2/${group_path}/${artifact}/${ver}/${artifact}-${ver}.aar"
  echo "Downloading $url ..." >&2
  curl -fsSL "$url" -o "$aar_tmp"
  python3 -c '
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z, open(sys.argv[2], "wb") as f:
    f.write(z.read("classes.jar"))
' "$aar_tmp" "$jar_out"
  echo "$jar_out"
}

LX_API="$(fetch_aar_jar io/github/libxposed api 102.0.0)"
LX_IF="$(fetch_aar_jar io/github/libxposed interface 102.0.0)"
LX_SVC="$(fetch_aar_jar io/github/libxposed service 102.0.0)"
SHZ_API="$(fetch_aar_jar dev/rikka/shizuku api 13.1.5)"
SHZ_AIDL="$(fetch_aar_jar dev/rikka/shizuku aidl 13.1.5)"
SHZ_PROV="$(fetch_aar_jar dev/rikka/shizuku provider 13.1.5)"
SHZ_SHARED="$(fetch_aar_jar dev/rikka/shizuku shared 13.1.5)"

echo "1) aapt2 compile"
"$AAPT2" compile --dir app/src/main/res -o "$WORK/res.zip"

echo "2) aapt2 link (v${versionName} / code ${versionCode})"
"$AAPT2" link \
  -I "$ANDROID_JAR" \
  --manifest app/src/main/AndroidManifest.xml \
  --rename-manifest-package io.github.neuromaniacai.fastinstaller \
  --java "$WORK/gen" \
  --min-sdk-version "$minSdk" \
  --target-sdk-version "$targetSdk" \
  --version-code "$versionCode" \
  --version-name "$versionName" \
  --auto-add-overlay \
  -o "$WORK/base.apk" \
  "$WORK/res.zip"

echo "3) javac"
find app/src/main/java "$WORK/gen" -name "*.java" > "$WORK/sources.txt"
CP="$ANDROID_JAR:$LX_API:$LX_IF:$LX_SVC:$SHZ_AIDL:$SHZ_API:$SHZ_PROV:$SHZ_SHARED"
javac -source 11 -target 11 -encoding UTF-8 -Xlint:none \
  -cp "$CP" -d "$WORK/classes" @"$WORK/sources.txt"

echo "4) jar"
jar cf "$WORK/app.jar" -C "$WORK/classes" .

echo "5) d8"
"$D8" --min-api "$minSdk" --release \
  --lib "$ANDROID_JAR" \
  --classpath "$LX_API" \
  --output "$WORK/dex" \
  "$WORK/app.jar" \
  "$LX_IF" "$LX_SVC" \
  "$SHZ_AIDL" "$SHZ_API" "$SHZ_PROV" "$SHZ_SHARED"

echo "6) repack & 4-byte align"
python3 - "$WORK" <<'PY'
import os, sys, zipfile
work = sys.argv[1]
base_apk = os.path.join(work, "base.apk")
raw_apk = os.path.join(work, "unsigned_raw.apk")
aligned_apk = os.path.join(work, "unsigned_aligned.apk")

with zipfile.ZipFile(base_apk, "r") as zin, zipfile.ZipFile(raw_apk, "w") as zout:
    for info in zin.infolist():
        zout.writestr(info, zin.read(info.filename))
    for dex in sorted(os.listdir(os.path.join(work, "dex"))):
        if dex.endswith(".dex"):
            zout.write(os.path.join(work, "dex", dex), dex, compress_type=zipfile.ZIP_DEFLATED)
    xposed_dir = "app/src/main/resources/META-INF/xposed"
    for fn in sorted(os.listdir(xposed_dir)):
        zout.write(os.path.join(xposed_dir, fn), f"META-INF/xposed/{fn}", compress_type=zipfile.ZIP_DEFLATED)
    jni_dir = "app/src/main/jniLibs/arm64-v8a"
    for fn in sorted(os.listdir(jni_dir)):
        zout.write(os.path.join(jni_dir, fn), f"lib/arm64-v8a/{fn}", compress_type=zipfile.ZIP_DEFLATED)

with zipfile.ZipFile(raw_apk, "r") as zin, zipfile.ZipFile(aligned_apk, "w") as zout:
    for info in zin.infolist():
        data = zin.read(info.filename)
        ni = zipfile.ZipInfo(info.filename, date_time=info.date_time)
        ni.compress_type = info.compress_type
        ni.external_attr = info.external_attr
        ni.extra = b""
        if ni.compress_type == zipfile.ZIP_STORED:
            cur = zout.fp.tell()
            hdr_len = 30 + len(ni.filename.encode("utf-8"))
            rem = (cur + hdr_len) % 4
            if rem != 0:
                ni.extra = b"\x00" * (4 - rem)
        zout.writestr(ni, data)
PY

if [ -n "${KEYSTORE_PATH:-}" ] && [ -f "${KEYSTORE_PATH:-}" ]; then
  OUT_APK="$OUT_DIR/FastInstaller.apk"
  echo "7) sign V1+V2+V3 -> $OUT_APK"
  SIGN_ARGS=(sign --ks "$KEYSTORE_PATH" --ks-key-alias "$KEY_ALIAS" --ks-pass "pass:$KEYSTORE_PASS" --key-pass "pass:${KEY_PASS:-$KEYSTORE_PASS}" --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true --out "$OUT_APK" "$WORK/unsigned_aligned.apk")
  if [ -n "$APKSIGNER_JAR" ]; then
    java -jar "$APKSIGNER_JAR" "${SIGN_ARGS[@]}"
  else
    "$APKSIGNER_BIN" "${SIGN_ARGS[@]}"
  fi
else
  OUT_APK="$OUT_DIR/FastInstaller-unsigned.apk"
  cp -f "$WORK/unsigned_aligned.apk" "$OUT_APK"
  echo "7) unsigned artifact -> $OUT_APK (set KEYSTORE_PATH/KEYSTORE_PASS/KEY_ALIAS/KEY_PASS to sign)"
fi

echo "8) verify dex symbols"
python3 - "$OUT_APK" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names = set(z.namelist())
    for req in ["classes.dex", "resources.arsc", "AndroidManifest.xml",
                "META-INF/xposed/java_init.list", "META-INF/xposed/module.prop", "META-INF/xposed/scope.list",
                "lib/arm64-v8a/lib7zz.so", "lib/arm64-v8a/libc++_shared.so"]:
        assert req in names, f"Missing {req}"
    dex = z.read("classes.dex")
    for sym in [b"Lcom/custom/fastinstaller/QrCode;", b"IXposedService$Stub", b"Lrikka/shizuku/Shizuku;"]:
        assert sym in dex, f"Missing symbol {sym}"
    print(f"OK: {sys.argv[1]} (entries={len(names)}, dex={len(dex)} B)")
PY
