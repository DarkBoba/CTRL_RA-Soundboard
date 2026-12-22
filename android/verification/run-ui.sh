#!/usr/bin/env bash
# Optional offline UI tests. See verification/README.txt for dependencies.
set -eu
cd "$(dirname "$0")/.."
: "${ROBO_JARS:?Set ROBO_JARS to an absolute directory of Robolectric dependencies}"
: "${ANDROID_ALL_35:?Set ANDROID_ALL_35 to the Android 15 framework JAR}"
test -f CTRL_RA-custom.apk
test -d verification/classes
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/com/android/tools"
cat > "$tmp/com/android/tools/test_config.properties" <<CONFIG
android_merged_manifest=$PWD/app/src/main/AndroidManifest.xml
android_merged_resources=$PWD/app/src/main/res
android_merged_assets=$PWD/app/src/main/assets
android_resource_apk=$PWD/CTRL_RA-custom.apk
android_custom_package=com.ctrlra.soundboard.live
CONFIG
cp="$tmp:verification/classes:$ANDROID_ALL_35:$(find "$ROBO_JARS" -name '*.jar' ! -name 'android-all-*' | paste -sd:)"
java -m jdk.compiler/com.sun.tools.javac.Main -cp "$cp" -d "$tmp" verification/UiTest.java
args=()
if [[ -n "${CAPTURE_DIR:-}" ]];then
    mkdir -p "$CAPTURE_DIR"
    args+=("-DcaptureDir=$CAPTURE_DIR")
fi
java --add-opens java.base/java.io=ALL-UNNAMED -Xmx2000m "${args[@]}" \
    -Drobolectric.dependency.dir="$ROBO_JARS" -Drobolectric.offline=true \
    -cp "$cp" org.junit.runner.JUnitCore com.ctrlra.soundboard.live.UiTest
