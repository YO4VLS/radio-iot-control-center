# Optional combined native RTL-SDR build

This is a separate build of Radio & IoT Control Center 0.22.0 with native RTL-SDR and audio decoder libraries. The combined distribution is licensed under the GNU General Public License version 3 (see LICENSE-COMBINED-GPL-3.0.txt). The original Android application code remains under its original Apache License 2.0 (see LICENSE); combined distributed build is GPL-3.0, including the newly adapted GPL Varicode mapping in Psk31.kt. The old separate Apache-only build does not distribute these GPL/native additions. 

- RTL-SDR Blog upstream: https://github.com/rtlsdrblog/rtl-sdr-blog — GNU GPL version 2 or later; original AUTHORS and COPYING included in native/driver/rtl. Upstream source archive SHA-256: 4d621e845337d1321375d6c550913520c2c1f66df4ff65cf2a056a364e9a9ade. Modified native/driver/rtl/src/librtlsdr.c to support an already-authorized Android USB FD, avoid enumeration, and expose PLL lock and device state; native/driver/rtl_android.c is the JNI adapter. Driver modifications originally made for the 0.15 build (unchanged in 0.16 and 0.17) on 2026-12-20.
- libusb 1.0.27: https://github.com/libusb/libusb/tree/v1.0.27 — LGPL 2.1 or later; dynamically linked, original source, AUTHORS and COPYING in native/driver/libusb. Source archive SHA-256: e8f18a7a36ecbb11fb820bd71540350d8f61bcd9db0d2e8c18a6fb80b214a3de.
- All source, build scripts and the corresponding native libraries are included. No warranty. You may modify and rebuild, and redistribute under the applicable license terms. The private preview signing key is not included; use your own key. Android installation of a differently signed APK may require uninstalling the previous build. 
- Since 0.45.0 the adapter opens every tuner known to librtlsdr and has a read-only diagnostics part (class RtlDiag); it never writes the EEPROM and keeps the bias tee off.
- For 0.72 (2026-12-29) native/driver/rtl_android.c receives through rtlsdr_read_async and native/driver/iq_ring.h, and librtlsdr.c always marks the end of rtlsdr_read_async as inactive. Only libradio_rtl.so was rebuilt, with NDK r27c; the previous source gives byte-identical previous libraries. Host tests: native/driver/test/run.sh.
- Native driver and JNI adapter are receive-only; TX bench test is separate HackRF code. Physical hardware tests remain pending.

## Build the native libraries (Linux x86_64 host)
Use Android NDK r27c. From this source directory:

```sh
export ANDROID_NDK_HOME=/path/to/android-ndk-r27c
(cd native/driver && bash build-native.sh ../../app/src/main/jniLibs)
```

The build links libusb dynamically. Replace libusb source or libraries and rebuild as desired. 
Build the APK using Gradle and the Android SDK 35 (JDK17+), e.g. `gradle :app:assemblePreview`, or the included `build-apk-local.sh` (see its required environment variables; Gradle 8.9 compiler and Android SDK build tools 35.0.0). Sign with your own key. To build without GPL/native components, use the separate Apache source archive (or exclude app/src/main/jniLibs and native license assets; native driver choice will be unavailable).


## Added native and data components (0.19)
- kgoba/ft8_lib MIT, KISS FFT BSD-3-Clause: source in native/ft8_lib; blob SHAs in UPSTREAM.tsv, license texts in source and APK. RadioIoT JNI bridge in radioiot_ftx.c; FT4 candidate time search extended to 36 symbols (from 20); native host test demo/gen_ft8.c. 
- Thierry Leconte acarsdec: MSK source/header included under original GNU Library GPL v2 with GPL-3.0 election for this distribution under section 3; strict CRC/parity decoder and JNI wrapper written by RadioIoT; NOTICE and both license texts included. No raw front-end/network forwarder bundled.
- PSK31 Varicode ASCII table adapted from fldigi GPL-3.0-or-later, original source, license and blob SHA in native/psk31.
- Nordic Semiconductor BLE company/UUID records under BSD-3-Clause. Original JSON, source SHAs and license in native/ble-database; TSV assets are normalized.
- MET Norway Locationforecast data CC BY 4.0, generated data not bundled; attribution, translated symbols and transformed forecast in app. 
- Build new native libs with `ANDROID_NDK_HOME=/path/to/ndk native/build-ftx.sh` and `ANDROID_NDK_HOME=/path/to/ndk native/build-acars.sh`. Three ABIs. Kotlin/Android packaging via included script and user's own signing key.
- For JVM JSON tests only, use JSON-java 20240303 as a local test runtime (not distributed in APK). Android uses its own org.json. 
