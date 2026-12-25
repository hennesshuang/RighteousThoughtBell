#!/usr/bin/env bash
# Manual Android build: javac -> d8 -> aapt2 -> zipalign -> apksigner.
# No Gradle, no AndroidX; framework APIs only.
# Usage: ./build.sh   (optional env: VERSION_CODE, VERSION_NAME, TOOLCHAIN)
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
TOOLCHAIN="${TOOLCHAIN:-$HOME/workspace/android-toolchain}"
export JAVA_HOME="$TOOLCHAIN/jdk"
export ANDROID_SDK_ROOT="$TOOLCHAIN/sdk"
export ANDROID_HOME="$ANDROID_SDK_ROOT"
export PATH="$JAVA_HOME/bin:$ANDROID_SDK_ROOT/platform-tools:$PATH"

BT="$ANDROID_SDK_ROOT/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_SDK_ROOT/platforms/android-34/android.jar"
VERSION_CODE="${VERSION_CODE:-1}"
VERSION_NAME="${VERSION_NAME:-1.0}"
OUT_APK="$PROJECT_DIR/mindfulness-bell.apk"
KEYSTORE="$PROJECT_DIR/debug.keystore"
BUILD_DIR="$PROJECT_DIR/build"

[ -x "$JAVA_HOME/bin/javac" ] || { echo "JDK not found at $JAVA_HOME" >&2; exit 1; }
[ -f "$ANDROID_JAR" ] || { echo "android.jar not found at $ANDROID_JAR" >&2; exit 1; }

# Debug keystore: generated once, MUST be reused for every future version
# so new APKs install as upgrades over the old one.
if [ ! -f "$KEYSTORE" ]; then
    "$JAVA_HOME/bin/keytool" -genkeypair -v \
        -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Henry,C=CA" >/dev/null
    echo "Generated debug keystore: $KEYSTORE (keep it!)"
fi

rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR/classes" "$BUILD_DIR/dex" "$BUILD_DIR/gen"

echo "[1/5] aapt2 compile+link (generates R.java)"
AAPT2_ARGS=(
    link
    -o "$BUILD_DIR/unsigned.apk"
    -I "$ANDROID_JAR"
    --manifest "$PROJECT_DIR/AndroidManifest.xml"
    --min-sdk-version 26
    --target-sdk-version 34
    --version-code "$VERSION_CODE"
    --version-name "$VERSION_NAME"
    --java "$BUILD_DIR/gen"
)
if [ -d "$PROJECT_DIR/res" ]; then
    "$BT/aapt2" compile --dir "$PROJECT_DIR/res" -o "$BUILD_DIR/res.zip"
    AAPT2_ARGS+=("$BUILD_DIR/res.zip")
fi
if [ -d "$PROJECT_DIR/assets" ]; then
    AAPT2_ARGS+=(-A "$PROJECT_DIR/assets")
fi
"$BT/aapt2" "${AAPT2_ARGS[@]}"

echo "[2/5] javac"
find "$PROJECT_DIR/src" "$BUILD_DIR/gen" -name '*.java' > "$BUILD_DIR/sources.txt"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 8 -target 8 \
    -bootclasspath "$ANDROID_JAR" \
    -d "$BUILD_DIR/classes" @"$BUILD_DIR/sources.txt"

echo "[3/5] d8"
find "$BUILD_DIR/classes" -name '*.class' > "$BUILD_DIR/classes.txt"
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 \
    --output "$BUILD_DIR/dex" @"$BUILD_DIR/classes.txt"

echo "[4/5] add classes.dex + zipalign"
(cd "$BUILD_DIR/dex" && zip -q "$BUILD_DIR/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$BUILD_DIR/unsigned.apk" "$BUILD_DIR/aligned.apk"

echo "[5/5] apksigner"
"$BT/apksigner" sign \
    --v4-signing-enabled false \
    --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out "$OUT_APK" "$BUILD_DIR/aligned.apk"
"$BT/apksigner" verify "$OUT_APK"

echo "OK: $OUT_APK ($(du -h "$OUT_APK" | cut -f1))"
