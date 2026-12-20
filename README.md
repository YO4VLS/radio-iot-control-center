# Radio & IoT Control Center

Open-source Android toolkit for amateur radio, SDR and connected devices, designed for phones and large-screen Samsung DeX. **Experimental release 0.4.0**, Kotlin, Android 8+ (API 26). Interface language: Romanian.

## Features in 0.4

- SDR spectrum (1024-point FFT), waterfall and synthetic demonstration.
- Analog reception: NFM, WFM (mono, 50 μs de-emphasis), AM, upper and lower sideband (USB/LSB); 48 kHz mono PCM, volume and relative squelch. Selectable 0.250, 1.024 and 2.048 MS/s IQ rates.
- RTL-TCP over LAN or Tailscale; manual/automatic gain, PPM and optional V3 direct-Q sampling.
- USB OTG through the separately installed **SDR Driver** app (`marto.rtl_tcp_andro`); the app invokes its documented `iqsrc://` activity and connects to loopback TCP. No PC or internet required after both apps are installed. This is not an embedded USB tuner driver.
- Device inventory, TCP text terminal, read-only Home Assistant REST client (two profiles), USB Host device enumeration.
- Adaptive navigation for phone and desktop-size windows.

## New in 0.4
- Wi-Fi AP scan with 2.4/5/6 GHz channel visualization, RSSI, BSSID, advertised security and result age. The graph is an estimate, not raw RF spectrum.
- BLE advertisements: RSSI, device address, raw hexadecimal payload, manufacturer and service data, iBeacon and basic Eddystone UID/TLM (including advertised battery voltage and temperature).
- Cellular diagnostics: LTE/NR cell identifiers, reported bands, RSRP/RSRQ/SINR where available; GSM/WCDMA IDs and signal. Android may return cached/partial information.
- LAN discovery: local IPv4/IPv6 interface addresses, active gateway and DNS, manual authorized IPv4 private/link-local subnet scan (/24–/30), reachability and optional common TCP port checks (22, 80, 443, 445, 554, 1234, 1883, 8000, 8080, 8123). No authentication or service payloads. Reachability is not proof of identity.
- Phone-hosted hotspot: select its exposed interface if available, or enter its actual subnet from a connected client's gateway. Android may hide tethering interfaces; AP isolation, VPN and firewalls may prevent discovery. No guaranteed DHCP client enumeration.
- Wi-Fi/cellular location and BLE runtime permissions are requested when scanning. No location tracking, persistent advertisement storage or network scan telemetry.

## Quick start

### USB OTG: RTL-SDR V3 / V4
1. Install [SDR Driver](https://play.google.com/store/apps/details?id=marto.rtl_tcp_andro) separately and update it for V4 support.
2. Connect RTL-SDR and an appropriate antenna through a USB OTG adapter or powered hub.
3. In Radio & IoT, open SDR, choose frequency, mode, sample rate, and tap **USB OTG • conectează receptor**. Approve USB permission in SDR Driver.
4. For V3 HF only, direct-Q sampling may be required. For V4, use the updated driver and leave direct-Q disabled. Stop/restart the driver when changing direct sampling.
5. The app reconnects when applying frequency/mode/rate. Use Stop before unplugging.

### Network receiver
Run rtl_tcp on a machine that has a supported RTL-SDR connected (V4 requires an updated driver). Stop other services using that same dongle:
```bash
rtl_tcp -a PRIVATE_SERVER_IP -p 1234 -f 439075000 -s 1024000
```
Replace PRIVATE_SERVER_IP with a LAN or Tailscale interface address. In the app, enter that address and port, frequency and mode, then tap RTL-TCP. The protocol is unauthenticated and unencrypted; never expose its port publicly. At 1.024 MS/s, the raw I/Q payload is ~16.4 Mbit/s before overhead.

### DEMO
Tap DEMO to display **synthetic** I/Q (not live RF). Demo visualizes the spectrum/waterfall; it does not play audio.

## Limitations
- Kotlin/JVM tests verify FFT peaks/amplitude, RTL0 header/commands/IQ transport against a loopback mock, and synthetic demodulation of all five modes at three input sample rates (plus opposite-sideband rejection and zero-volume output).
- LAN JVM tests verify address parsing, private CIDR boundaries, target generation and loopback TCP discovery.
- APK compiled and its signature verified. **No physical Android, receiver, DeX or real RF tests have yet been performed.** DSP is experimental and CPU use, audio latency, tuner behaviour and USB-driver compatibility need device testing.
- dBFS is relative, not calibrated dBm. Frequency is requested, not acknowledged by conventional RTL-TCP. No transmission, stereo WFM/RDS, DMR, C4FM, APRS, DAB, ADS-B decoder or built-in USB driver yet. The internal phone modem does not expose a documented public generic I/Q receiver API; no promise of internal RF reception.
- Home Assistant sends only GET requests to `/api/states`; use HTTPS or a trusted private encrypted tunnel. Tokens are held only in memory. Device inventory and profile addresses are kept locally.

## Build
Standard Android Gradle project, AGP 8.7.3, Kotlin 2.0.21, SDK 35. Open in Android Studio or use Gradle 8.9 with JDK 17+:
```bash
gradle :app:assembleDebug
```
GitHub Actions builds a development APK on push. The optional local script `build-apk-local.sh` uses the Kotlin compiler from Gradle 8.9 directly with Android build-tools 35.0.0; it requires a local developer signing key at `dev-signing/debug.jks` which is **not part of this repository**. Do not commit any signing keys, credentials or private configuration. An APK signed with a different key cannot update an existing installation without uninstalling it.

## References
- [RTL-TCP protocol upstream](https://github.com/osmocom/rtl-sdr/blob/master/src/rtl_tcp.c)
- [SDR Driver integration documentation](https://github.com/signalwareltd/rtl_tcp_andro-)
- [RTL-SDR Blog V4 documentation](https://www.rtl-sdr.com/v4/)
- [Home Assistant REST API](https://developers.home-assistant.io/docs/api/rest/)
- [Android Wi-Fi scanning](https://developer.android.com/develop/connectivity/wifi/wifi-scan)
- [Android Bluetooth permissions](https://developer.android.com/develop/connectivity/bluetooth/bt-permissions)
- [Android cell information](https://developer.android.com/reference/android/telephony/TelephonyManager#getAllCellInfo())
- [Android USB host](https://developer.android.com/develop/connectivity/usb/host)

SDR Driver is a separate GPL-licensed application. This project implements its network protocol and does not bundle its source or binaries.

## Roadmap
USB serial terminal, MeshCore protocol, MQTT, channel import/export, advanced SDR decoders, local AI. Contributions and reproducible device testing welcome.

License: Apache 2.0.
