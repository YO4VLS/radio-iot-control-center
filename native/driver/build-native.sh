#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME}"
B="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin"
out="${1:-out}";mkdir -p "$out"
usb="$PWD/libusb";rtl="$PWD/rtl"
for pair in 'arm64-v8a:aarch64-linux-android26-clang' 'armeabi-v7a:armv7a-linux-androideabi26-clang' 'x86_64:x86_64-linux-android26-clang'; do
  abi="${pair%:*}";cc="$B/${pair#*:}";mkdir -p "$out/$abi"
  "$cc" -shared -fPIC -O3 -fvisibility=hidden -pthread -Wl,-z,max-page-size=16384 -Wl,-soname,libusb1.0.so \
      -I"$usb/android" -I"$usb/libusb" -I"$usb/libusb/os" \
      "$usb"/libusb/{core,descriptor,hotplug,io,sync,strerror}.c "$usb"/libusb/os/{linux_usbfs,events_posix,threads_posix,linux_netlink}.c \
      -llog -o "$out/$abi/libusb1.0.so"
  "$cc" -shared -fPIC -O3 -pthread -DDETACH_KERNEL_DRIVER -Drtlsdr_EXPORTS \
      -Wl,-z,max-page-size=16384 -Wl,-soname,libradio_rtl.so -I"$usb/libusb" -I"$rtl/include" \
      "$rtl"/src/{librtlsdr,tuner_e4k,tuner_fc0012,tuner_fc0013,tuner_fc2580,tuner_r82xx}.c rtl_android.c \
      -L"$out/$abi" -l:libusb1.0.so -lm -llog -o "$out/$abi/libradio_rtl.so"
  "$B/llvm-strip" --strip-unneeded "$out/$abi/"*.so
done
