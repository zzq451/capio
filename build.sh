#!/usr/bin/env bash
# Capio 录屏 —— 不用 Gradle 的手工构建流程
set -e
export JAVA_HOME=/opt/jdk-17.0.2
export PATH=$JAVA_HOME/bin:$PATH

SDK=/opt/android-sdk
BT=$SDK/build-tools/30.0.3
PLATFORM=$SDK/platforms/android-30/android.jar
AAPT2=/usr/bin/aapt2
SRC="$(cd "$(dirname "$0")" && pwd)"
OUT=$SRC/build
KS=$SRC/capio.keystore
VER=${1:-1.0}
CODE=${2:-1}

rm -rf "$OUT"
mkdir -p "$OUT/flat" "$OUT/gen" "$OUT/cls" "$OUT/dex"

echo "==> 1/6 编译资源"
"$AAPT2" compile --dir "$SRC/res" -o "$OUT/flat"

echo "==> 2/6 链接资源 + 生成 R.java"
FLATS=$(find "$OUT/flat" -name '*.flat' | tr '\n' ' ')
"$AAPT2" link -o "$OUT/app-base.apk" \
    -I "$PLATFORM" \
    --manifest "$SRC/AndroidManifest.xml" \
    --java "$OUT/gen" \
    --min-sdk-version 29 --target-sdk-version 33 \
    --version-code "$CODE" --version-name "$VER" \
    $FLATS

echo "==> 3/6 javac"
SZ_LIBS=/root/shizuku/libs
SZ_CP="$SZ_LIBS/api.jar:$SZ_LIBS/provider.jar:$SZ_LIBS/aidl.jar:$SZ_LIBS/shared.jar"
SRCS=$(find "$SRC/src" "$OUT/gen" -name '*.java' | tr '\n' ' ')
javac --release 8 -nowarn -encoding UTF-8 -cp "$PLATFORM:$SZ_CP" -d "$OUT/cls" $SRCS

echo "==> 4/6 d8 -> classes.dex"
CLASSES=$(find "$OUT/cls" -name '*.class' | tr '\n' ' ')
"$BT/d8" --release --min-api 29 --lib "$PLATFORM" --lib "$SZ_LIBS/api.jar" \
    --lib "$SZ_LIBS/provider.jar" --lib "$SZ_LIBS/aidl.jar" --lib "$SZ_LIBS/shared.jar" --lib /root/shizuku/ann.jar \
    --output "$OUT/dex" $CLASSES \
    "$SZ_LIBS/api.jar" "$SZ_LIBS/provider.jar" "$SZ_LIBS/aidl.jar" "$SZ_LIBS/shared.jar"

echo "==> 5/6 打包"
python3 - "$OUT/app-base.apk" "$OUT/dex/classes.dex" "$OUT/app.apk" <<'PY'
import sys, zipfile, shutil
base, dex, dst = sys.argv[1], sys.argv[2], sys.argv[3]
shutil.copyfile(base, dst)
with zipfile.ZipFile(dst, 'a', zipfile.ZIP_DEFLATED) as z:
    z.write(dex, 'classes.dex')
print('   classes.dex 已塞进 APK')
PY

echo "==> 6/6 签名"
if [ ! -f "$KS" ]; then
    keytool -genkeypair -keystore "$KS" -alias capio -keyalg RSA -keysize 2048 \
        -validity 10950 -storepass android -keypass android \
        -dname "CN=Capio, OU=fish, O=fish, C=CN" >/dev/null 2>&1
    echo "   已生成签名密钥"
fi
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android \
    --min-sdk-version 29 --out "$OUT/Capio-$VER.apk" "$OUT/app.apk"

"$BT/apksigner" verify --print-certs "$OUT/Capio-$VER.apk" | head -6
ls -lh "$OUT/Capio-$VER.apk"
echo "完成: $OUT/Capio-$VER.apk"
