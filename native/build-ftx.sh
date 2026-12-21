#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/ft8_lib"
NDK="${ANDROID_NDK_HOME:?Configure ANDROID_NDK_HOME}"
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
for pair in arm64-v8a:aarch64-linux-android26 armeabi-v7a:armv7a-linux-androideabi26 x86_64:x86_64-linux-android26; do
  abi=${pair%:*}; target=${pair#*:}
  mkdir -p "../../app/src/main/jniLibs/$abi"
  "$BIN/$target-clang" -shared -fPIC -O3 -DHAVE_STPCPY -I. ft8/*.c common/monitor.c fft/*.c radioiot_ftx.c -lm -Wl,-z,max-page-size=16384 -o "../../app/src/main/jniLibs/$abi/libradio_ftx.so"
done
