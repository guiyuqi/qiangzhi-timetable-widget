#!/usr/bin/env bash
# 手工构建 APK（绕开损坏的 Gradle）：
#   javac -> d8 -> aapt2 -> zip 注入 dex -> zipalign -> apksigner
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
APP="$ROOT/app"
BT="${ANDROID_BUILD_TOOLS:-/opt/android-sdk/build-tools/36.1.0}"
AJ="${ANDROID_JAR:-/opt/android-sdk/platforms/android-35/android.jar}"
OUT="$ROOT/build"
KS="$HOME/.android/debug.keystore"

for t in "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner" "$AJ"; do
  [ -e "$t" ] || { echo "缺少工具: $t"; exit 1; }
done

echo "==> 清理 $OUT"
rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

# 把数据注入 assets（真实数据不进仓库，只在本地构建时拷入）
# 注意：git 不跟踪空目录，全新克隆里可能没有 app/assets/，必须先建
mkdir -p "$APP/assets"
if [ -f "$ROOT/schedule.json" ]; then
  cp "$ROOT/schedule.json" "$APP/assets/schedule.json"
  echo "    使用本地 schedule.json"
elif [ -f "$ROOT/schedule.sample.json" ]; then
  cp "$ROOT/schedule.sample.json" "$APP/assets/schedule.json"
  echo "    [warn] 没找到 schedule.json，改用示例数据"
fi

echo "==> 1/7 aapt2 compile 资源"
"$BT/aapt2" compile --dir "$APP/res" -o "$OUT/res.zip"

echo "==> 2/7 aapt2 link（含 assets，生成 R.java）"
"$BT/aapt2" link \
  -o "$OUT/app-unsigned.apk" \
  -I "$AJ" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  --java "$OUT/gen" \
  --min-sdk-version 26 \
  --target-sdk-version 31 \
  "$OUT/res.zip"

echo "==> 3/7 javac"
mapfile -t SRC < <(find "$APP/src" "$OUT/gen" -name '*.java')
javac -encoding UTF-8 -nowarn --release 17 -cp "$AJ" -d "$OUT/classes" "${SRC[@]}"

echo "==> 4/7 d8 转 dex"
mapfile -t CLS < <(find "$OUT/classes" -name '*.class')
"$BT/d8" --min-api 26 --lib "$AJ" --output "$OUT/dex" "${CLS[@]}"

echo "==> 5/7 注入 classes.dex"
cd "$OUT"
cp dex/classes.dex ./classes.dex
zip -q -j app-unsigned.apk classes.dex

echo "==> 6/7 zipalign"
"$BT/zipalign" -f -p 4 app-unsigned.apk app-aligned.apk

echo "==> 7/7 签名"
if [ ! -f "$KS" ]; then
  mkdir -p "$(dirname "$KS")"
  keytool -genkeypair -keystore "$KS" -alias androiddebugkey \
    -storepass android -keypass android -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
  --ks-key-alias androiddebugkey --out app-signed.apk app-aligned.apk
"$BT/apksigner" verify --print-certs app-signed.apk | head -4

echo
echo "✓ 产物: $OUT/app-signed.apk"
ls -lh "$OUT/app-signed.apk" | awk '{print "  大小: "$5}'
