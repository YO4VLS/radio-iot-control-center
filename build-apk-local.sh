#!/usr/bin/env bash
# Build the native Kotlin APK without the Android Gradle plugin.
# Requirements: JDK 17+; Gradle 8.9 distribution (for its Kotlin compiler);
# Android SDK platform 35 and build-tools 35.0.0; Python 3 (version metadata).
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
: "${GRADLE_HOME:?Set GRADLE_HOME to your Gradle 8.9 directory}"
: "${JAVA_HOME:?Set JAVA_HOME to your JDK}"
: "${RADIO_IOT_KEYSTORE:?Set RADIO_IOT_KEYSTORE to your own signing keystore}"
: "${RADIO_IOT_KS_PASS:?Set RADIO_IOT_KS_PASS}"
: "${RADIO_IOT_KEY_PASS:?Set RADIO_IOT_KEY_PASS}"
read -r VERSION CODE ARCHIVE_VERSION PREVIEW_PACKAGE < <(
  python3 tools/project_guard.py --metadata | python3 -c 'import json,sys; m=json.load(sys.stdin); print(m["version"],m["version_code"],m["archive_version"],m["preview_package"])'
)
if [ "$PREVIEW_PACKAGE" != "ro.radioiot.control.preview12" ]; then echo "Preview package changed; review manual manifest substitutions." >&2; exit 1; fi
APK="$PWD/Radio-IoT-Control-Center-$ARCHIVE_VERSION-native-test.apk"
if [ -e "$APK" ]; then echo "Refusing to overwrite $APK; move the old build first." >&2; exit 1; fi
export PATH="$JAVA_HOME/bin:$PATH"
L="$GRADLE_HOME/lib"; S="$ANDROID_HOME/platforms/android-35/android.jar"; T="$ANDROID_HOME/build-tools/35.0.0"
B="$(mktemp -d)"; trap 'rm -rf "$B"' EXIT
mkdir -p "$B/classes" "$B/dex"
java -cp "$L/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$S:$L/kotlin-stdlib-1.9.23.jar" -d "$B/classes" app/src/main/java/ro/radioiot/control/*.kt
jar cf "$B/app.jar" -C "$B/classes" .
"$T/d8" --min-api 26 --lib "$S" --output "$B/dex" "$B/app.jar" "$L/kotlin-stdlib-1.9.23.jar"
sed -e 's/<manifest /<manifest package="ro.radioiot.control.preview12" /' -e 's/[$]{applicationId}/ro.radioiot.control.preview12/g' -e 's/android:name="\./android:name="ro.radioiot.control./g' app/src/main/AndroidManifest.xml > "$B/AndroidManifest.xml"
"$T/aapt2" compile --dir app/src/main/res -o "$B/res.zip"
"$T/aapt2" link -I "$S" --manifest "$B/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --version-code "$CODE" --version-name "$VERSION" -o "$B/unsigned.apk" "$B/res.zip"
(cd "$B/dex"; zip -q "$B/unsigned.apk" classes*.dex)
if [ -d app/src/main/assets ]; then
  cp -R app/src/main/assets "$B/assets"
  (cd "$B"; zip -q -r "$B/unsigned.apk" assets)
fi
if [ -d app/src/main/jniLibs ]; then
  cp -R app/src/main/jniLibs "$B/lib"
  (cd "$B"; zip -q -0 -r "$B/unsigned.apk" lib)
  "$T/zipalign" -f -P 16 4 "$B/unsigned.apk" "$B/aligned.apk"
else
  "$T/zipalign" -f -p 4 "$B/unsigned.apk" "$B/aligned.apk"
fi
"$T/apksigner" sign --ks "$RADIO_IOT_KEYSTORE" --ks-pass env:RADIO_IOT_KS_PASS --key-pass env:RADIO_IOT_KEY_PASS --out "$APK" "$B/aligned.apk"
"$T/apksigner" verify --verbose --print-certs "$APK"

