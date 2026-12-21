#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/acarsdec"
BIN="${ANDROID_NDK_HOME:?Configure ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
for pair in arm64-v8a:aarch64-linux-android26 armeabi-v7a:armv7a-linux-androideabi26 x86_64:x86_64-linux-android26; do
  abi=${pair%:*}; target=${pair#*:}
  "$BIN/$target-clang" -shared -fPIC -O3 msk.c radioiot_acars.c -lm -Wl,-z,max-page-size=16384 -o "../../app/src/main/jniLibs/$abi/libradio_acars.so"
done
