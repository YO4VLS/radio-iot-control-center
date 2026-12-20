#!/usr/bin/env bash
# Build the native Kotlin APK without the Android Gradle plugin.
# Requirements: JDK 17+; Gradle 8.9 distribution (for its Kotlin compiler);
# Android SDK platform 35 and build-tools 35.0.0.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK}"
: "${GRADLE_HOME:?Set GRADLE_HOME to your Gradle 8.9 directory}"
: "${JAVA_HOME:?Set JAVA_HOME to your JDK}"
export PATH="$JAVA_HOME/bin:$PATH"
L="$GRADLE_HOME/lib"; S="$ANDROID_HOME/platforms/android-35/android.jar"; T="$ANDROID_HOME/build-tools/35.0.0"
B="$(mktemp -d)"; trap 'rm -rf "$B"' EXIT
mkdir -p "$B/classes" "$B/dex"
java -cp "$L/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$S:$L/kotlin-stdlib-1.9.23.jar" -d "$B/classes" app/src/main/java/ro/radioiot/control/*.kt
jar cf "$B/app.jar" -C "$B/classes" .
"$T/d8" --min-api 26 --lib "$S" --output "$B/dex" "$B/app.jar" "$L/kotlin-stdlib-1.9.23.jar"
sed -e 's/<manifest /<manifest package="ro.radioiot.control" /' -e 's/[$]{applicationId}/ro.radioiot.control/g' app/src/main/AndroidManifest.xml > "$B/AndroidManifest.xml"
"$T/aapt2" compile --dir app/src/main/res -o "$B/res.zip"
"$T/aapt2" link -I "$S" --manifest "$B/AndroidManifest.xml" --min-sdk-version 26 --target-sdk-version 35 --version-code 13 --version-name 0.12.0 -o "$B/unsigned.apk" "$B/res.zip"
(cd "$B/dex"; zip -q "$B/unsigned.apk" classes*.dex)
"$T/zipalign" -f -p 4 "$B/unsigned.apk" "$B/aligned.apk"
"$T/apksigner" sign --ks dev-signing/debug.jks --ks-pass pass:android --key-pass pass:android --out "$PWD/Radio-IoT-Control-Center-v0.12.apk" "$B/aligned.apk"
"$T/apksigner" verify --verbose Radio-IoT-Control-Center-v0.12.apk

