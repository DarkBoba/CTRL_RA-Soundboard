set -e
: "${ANDROID_HOME:?Set ANDROID_HOME}"
: "${CTRL_RA_KEYSTORE:?Use the same TEST key as for the app}"
cd "$(dirname "$0")/.."
tools="$ANDROID_HOME/build-tools/35.0.0"
lib="$ANDROID_HOME/platforms/android-35/android.jar"
mkdir -p verification/{classes,dex}
java -m jdk.compiler/com.sun.tools.javac.Main -source 8 -target 8 -Xlint:-options -encoding UTF-8 -bootclasspath "$lib:$tools/core-lambda-stubs.jar" -d verification/classes $(find app/src/main/java -name '*.java') verification/Probe.java verification/StereoCheck.java verification/LibraryCheck.java
java -cp "verification/classes:$lib" com.ctrlra.soundboard.live.StereoCheck
java -cp "verification/classes:$lib" com.ctrlra.soundboard.live.LibraryCheck
java -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$lib" --output verification/dex $(find verification/classes -name 'Probe*.class')
"$tools/aapt2" link -I "$lib" --manifest verification/AndroidManifest.xml -o verification/test.apk
(cd verification/dex; zip -q ../test.apk classes.dex)
java -jar "$tools/lib/apksigner.jar" sign --ks "$CTRL_RA_KEYSTORE" --ks-key-alias "${CTRL_RA_ALIAS:-ctrlra}" --v4-signing-enabled false verification/test.apk
echo "Install verification/test.apk on a clean emulator with your test build and run:"
echo "adb shell am instrument -w com.ctrlra.test/com.ctrlra.soundboard.live.Probe"
