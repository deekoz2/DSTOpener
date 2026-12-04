#!/usr/bin/env bash
# ============================================================
#  构建饥荒开服器 APK（无需 Android Studio）
#  依赖: openjdk-17-jdk-headless aapt dalvik-exchange apksigner zip
#  需要 android.jar (API >= 30)
# ============================================================
set -euo pipefail

cd "$(dirname "$0")"
SDK_JAR="${SDK_JAR:-/tmp/android.jar}"
OUT="${OUT:-build}"
DEX="$(command -v dx || command -v dalvik-exchange || command -v d8)"

rm -rf "$OUT/classes" "$OUT/dex"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "[1/5] javac"
javac -source 8 -target 8 -Xlint:-options \
  -bootclasspath "$SDK_JAR" \
  -d "$OUT/classes" \
  src/com/deekoz2/dstserver/*.java

echo "[2/5] dex ($DEX)"
jar cf "$OUT/dex/classes.jar" -C "$OUT/classes" .
"$DEX" --dex --min-sdk-version=24 \
  --output="$OUT/dex/classes.dex" \
  "$OUT/dex/classes.jar"

echo "[3/5] aapt 打包（含 qemu / DepotDownloader / 兼容库资产）"
aapt package -f -M AndroidManifest.xml -I "$SDK_JAR" -A assets -S res \
  --min-sdk-version 24 --target-sdk-version 28 \
  --version-code 4 --version-name 1.0.3 \
  -F "$OUT/dst-launcher-unsigned.apk"
(cd "$OUT/dex" && zip -q -u ../dst-launcher-unsigned.apk classes.dex)

echo "[4/5] 生成调试签名"
KS="$OUT/debug.keystore"
if [ ! -f "$KS" ]; then
  keytool -genkeypair -keystore "$KS" -alias dst \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass dst123456 -keypass dst123456 \
    -dname "CN=deekoz2, O=DSTOpener" >/dev/null 2>&1
fi

echo "[5/5] apksigner 签名"
apksigner sign --ks "$KS" --ks-pass pass:dst123456 \
  --out "$OUT/dst-launcher.apk" "$OUT/dst-launcher-unsigned.apk"
apksigner verify --print-certs "$OUT/dst-launcher.apk" | head -n 3

echo "完成: $OUT/dst-launcher.apk"
