#!/usr/bin/env bash
# 不依赖 Gradle 的最小 Android 构建脚本（aapt2 + javac + d8 + zipalign + apksigner）
# 用法： bash build.sh
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK="${SDK_DIR:-$ROOT/../sdkbuild}"
BT="$SDK/android-14"            # build-tools 34
AJAR="$SDK/android-12/android.jar"   # platform 32 (Android 12L)

OUT="$ROOT/build"
APP="$ROOT/app"
MIN_SDK=26
TARGET_SDK=32

# 版本号只在这里改一处：产物名带版本，装过哪个版本一眼能看出来
VER_CODE=64
VER_NAME="1.64"
# 产物用中文名 + 版本号（仓库名 / 包名仍是 paozidocker / com.c11.dock）
APP_CN="狍子多屏应用坞"
APK="$ROOT/$APP_CN-$VER_NAME.apk"

for f in "$BT/aapt2.exe" "$AJAR"; do
  [ -f "$f" ] || { echo "缺少: $f"; exit 1; }
done

# javac / d8 不认 MSYS 的 /c/... 路径，因此统一在 ROOT 下用相对路径
cd "$ROOT"

rm -rf "$OUT"
mkdir -p "$OUT/gen" "$OUT/classes" "$OUT/dex"

echo "[1/6] 编译资源"
"$BT/aapt2.exe" compile --dir "$APP/res" -o "$OUT/res.zip"

echo "[2/6] 链接资源 + 生成 AndroidManifest"
"$BT/aapt2.exe" link \
  -o "$OUT/base.apk" \
  -I "$AJAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  "$OUT/res.zip" \
  --java "$OUT/gen" \
  --min-sdk-version $MIN_SDK \
  --target-sdk-version $TARGET_SDK \
  --version-code $VER_CODE \
  --version-name "$VER_NAME"

echo "[3/6] javac"
find app/src build/gen -name '*.java' > build/sources.txt
javac -source 8 -target 8 -nowarn -encoding UTF-8 \
  -bootclasspath "$AJAR" -d build/classes @build/sources.txt
[ -f build/classes/com/c11/dock/MainActivity.class ] || { echo "javac 失败"; exit 1; }

echo "[4/6] d8"
find build/classes -name '*.class' > build/classes.txt
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --lib "$AJAR" --min-api $MIN_SDK --release \
  --output build/dex @build/classes.txt

echo "[5/6] 打包 + 对齐"
python - "$OUT" <<'PY'
import sys, zipfile, os
out = sys.argv[1]
src = os.path.join(out, "base.apk")
dst = os.path.join(out, "unapk.apk")
dex = os.path.join(out, "dex", "classes.dex")
zi = zipfile.ZipFile(src)
zo = zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED)
for it in zi.infolist():
    zo.writestr(it, zi.read(it.filename))
zi.close()
zo.write(dex, "classes.dex", zipfile.ZIP_DEFLATED)
zo.close()
print("  packed: %d bytes" % os.path.getsize(dst))
PY
"$BT/zipalign.exe" -f -p 4 "$OUT/unapk.apk" "$OUT/aligned.apk"

echo "[6/6] 签名"
# 密钥不入库（.gitignore 已排除）。首次构建自动生成一把；想用自己的就设
#   C11_KEYSTORE=/path/to/my.keystore  C11_KEYSTORE_PASS=xxx
KS="${C11_KEYSTORE:-$ROOT/dock.keystore}"
KS_PASS="${C11_KEYSTORE_PASS:-dock123456}"
JDK="${JAVA_HOME:-/c/Program Files/Java/jdk-11}"
KT="$JDK/bin/keytool"
if [ ! -x "$KT" ]; then KT="$(command -v keytool || true)"; fi
if [ -z "$KT" ] || [ ! -x "$KT" ]; then echo "找不到 keytool，请设置 JAVA_HOME"; exit 1; fi
if [ ! -f "$KS" ]; then
  echo "  首次构建，生成签名密钥: $KS"
  "$KT" -genkeypair -keystore "$KS" -alias dock -keyalg RSA -keysize 2048 \
    -validity 10950 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=C11 Dock, OU=c11, O=c11, L=CN, ST=CN, C=CN"
fi
java -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --ks-key-alias dock --min-sdk-version $MIN_SDK \
  --out "$APK" "$OUT/aligned.apk"

java -jar "$BT/lib/apksigner.jar" verify --print-certs "$APK" | head -4
echo
echo "完成: $APK  ($(du -h "$APK" | cut -f1))"
