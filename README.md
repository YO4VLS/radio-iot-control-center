# Radio & IoT Control Center

Open-source Android toolkit for amateur radio, SDR and connected devices, designed for phones and large-screen Samsung DeX. **Experimental release 0.12.0**, Kotlin, Android 8+ (API 26). Interface language: Romanian.

## New in 0.12 — radio tools and Home Assistant (experimental)

- Home Assistant per-location browser OAuth with random state and PKCE S256, in-memory access/refresh tokens, refresh before expiry or on HTTP 401 and manual token fallback. Local mDNS discovery is opt-in; use a manually entered Tailscale address when remote. HTTP requires confirmation, normal HTTPS verification and no HTTP redirects at authenticated endpoints. The public [client metadata](oauth-client.html) declares the production and preview callbacks. Your HA server needs to be able to fetch the public metadata. Local logout clears memory but does not revoke the server token. Older HA versions may not support PKCE; physical authorization requires testing.
- Native USB HackRF One **RX only** (I/Q conversion, selectable LNA/VGA gain and rates, spectrum and analog DSP), no amp/bias/TX. Rates above 2.4 MS/s are spectrum-only. Experimental; only VID/PID 1d50:6089 and normal HackRF USB firmware. PortaPack must be in HackRF mode. RTL-SDR V3/V4 still requires the separate SDR Driver app; native RTL-SDR driver is not embedded.
- Firmware catalogue: upstream release checks, tag comparison (different tag is not necessarily newer), user-approved asset download via Android DownloadManager, and browser search for other projects. No arbitrary firmware auto-flash. Existing ESP32-S3 experimental supported application image writer remains the only integrated flash backend. The X6100 alternative firmware may require burning a raw SD image using a separate supported writer.
- Remote radio: profiles for FT-857 and X6100 via a user-operated Hamlib rigctld LAN/Tailscale server (frequency/mode read and set; signal read), optional independent HTTP(S) RX audio stream. No PTT, no automatic TX, no native CAT serial protocol in this module. Keep rigctld private.
- Online SDR: KiwiSDR, WebSDR, Receiverbook catalogs, user URL and favorite through restricted WebView; operator page determines whether web audio works. Official RoLink status page integrated. Standard TLS verification applies.
- RF instruments: USB CDC NanoVNA-H/H4 and tinySA current traces, S11/S21 log magnitude, computed SWR, tinySA level, plot and CSV clipboard. Read-only shell commands, no output-mode switching or calibration from the app. Measure/calibrate on the instrument, then read the current trace. No physical device testing yet.
- 0.12 Preview uses its own `ro.radioiot.control.preview12` package. Retains the 0.11 tracker/map, device inventory, drag order, and all prior modules. **Not yet implemented:** native RTL-SDR tuner, HackRF TX, direct radio model flashes, raw SD writing, additional digital decoders (DMR/C4FM/TETRA/P25, SSTV, ACARS, AIS, etc.), true wide-band sweep/calibrated spectrum analyzer and instrument firmware updates. These are not labeled operational.

Sources: [HA OAuth API](https://contributors.home-assistant.io/core/internals/auth-api/), [HackRF libhackrf](https://github.com/greatscottgadgets/hackrf/tree/main/host/libhackrf), [NanoVNA-H shell](https://github.com/hugen79/NanoVNA-H/blob/master/main.c), [tinySA USB interface](https://tinysa.org/wiki/pmwiki.php?n=Main.USBInterface_), [OpenX6100](https://github.com/OpenX6100/x6100_gui).

## New in 0.11 — APRS-IS tracker and map
- Internet-first APRS panel. Use a valid callsign/SSID, e.g. YO4VLS-5 if authorized, a regional APRS-IS server, port 14580 and a geographic filter. -1 is RX-only. A verified passcode is necessary for transmitting over APRS-IS. TCP APRS-IS credentials are not transport-encrypted.
- Explicit foreground location service with ongoing notification and Stop action; starts only while the user is in the app, no boot restart or implicit startup, credentials stay in memory. Periodic GPS beacon is opt-in, interval 2–60 min, fresh accurate fixes only. Reconnect backoff 15–120 s. GPS accuracy, connectivity, Android battery restrictions and OS scheduling affect interval reliability; real off-screen tracking needs device testing.
- Receive APRS packets while navigating elsewhere; keep bounded station/packet/message history in the process. Manual messages may use the running Internet session; no automatic RF, iGate or background ACK/retry. Pending outgoing message ACK state still belongs to the APRS panel. Local TNC sessions stop on leaving.
- Integrated native interactive APRS map uses Web Mercator and OpenStreetMap HTTPS tiles for the viewed viewport only; bounded local cache with conditional requests, identifiable User-Agent and visible attribution. Pan/zoom, fit stations, center own position, tap for source, coordinates, timestamp, symbol and distance. RF, APRS-IS, and own positions are color-coded; if tiles cannot load, points remain on a schematic background. No offline tile downloads. Map requests disclose the viewed geographic region to the tile provider. The APRS map reflects only packets received by this client and the filter, not a complete APRS.fi database.
- Version 0.11 Test uses a separate preview package, so prior APK data is not automatically migrated.

## New in 0.10 — session dashboard
- Tap any status tile to open the corresponding module. BLE opens the BLE tab; HA L1/L2 open the individual profile. MeshCore offers the TCP text terminal and MQTT module.
- Wi-Fi SSID/RSSI, local IP, USB count and TCP socket state refresh while on the dashboard every three seconds, using OS-reported information. SSID and signal availability depend on Android permissions and settings.
- LAN and BLE counts are results observed in the current app session, not a live inventory; LAN includes any detected phone/gateway IPs and shows the subnet. They may reflect an interrupted scan. HA reports the outcome and time of its last read-only REST request, not a permanent connection.
- APRS, SDR and MQTT retain the existing stop-on-leaving-module lifecycle; the dashboard never implies that they remain connected. MeshCore shows the last observed MQTT message on a meshcore/ topic if any, which does not establish a live MeshCore radio link. No new background scanning, RF transmission, or automatic remote commands.
- The previous persistent draggable module order, BLE/IoT classification and synchronized Wi-Fi graph colors are unchanged. The 0.10 Test preview uses a separate package so it can coexist with the 0.9 Test.

## Features carried forward

- SDR spectrum (1024-point FFT), waterfall and synthetic demonstration.
- Analog reception: NFM, WFM (mono, 50 μs de-emphasis), AM, upper and lower sideband (USB/LSB); 48 kHz mono PCM, volume and relative squelch. Selectable 0.250, 1.024, 2.048 and 2.400 MS/s IQ rates.
- RTL-TCP over LAN or Tailscale; manual/automatic gain, PPM and optional V3 direct-Q sampling.
- USB OTG through the separately installed **SDR Driver** app (`marto.rtl_tcp_andro`); the app invokes its documented `iqsrc://` activity and connects to loopback TCP. No PC or internet required after both apps are installed. This is not an embedded USB tuner driver.
- Device inventory, TCP text terminal, read-only Home Assistant REST client (two profiles), USB Host device enumeration.
- Adaptive navigation for phone and desktop-size windows.

## RF and network features (0.4)
- Wi-Fi AP scan with 2.4/5/6 GHz channel visualization, RSSI, BSSID, advertised security and result age. The graph is an estimate, not raw RF spectrum.
- BLE advertisements: RSSI, device address, raw hexadecimal payload, manufacturer and service data, iBeacon and basic Eddystone UID/TLM (including advertised battery voltage and temperature).
- Cellular diagnostics: LTE/NR cell identifiers, reported bands, RSRP/RSRQ/SINR where available; GSM/WCDMA IDs and signal. Android may return cached/partial information.
- LAN discovery: local IPv4/IPv6 interface addresses, active gateway and DNS, manual authorized IPv4 private/link-local subnet scan (/24–/30), reachability and optional common TCP port checks (22, 80, 443, 445, 554, 1234, 1883, 8000, 8080, 8123). No authentication or service payloads. Reachability is not proof of identity.
- Phone-hosted hotspot: select its exposed interface if available, or enter its actual subnet from a connected client's gateway. Android may hide tethering interfaces; AP isolation, VPN and firewalls may prevent discovery. No guaranteed DHCP client enumeration.
- Wi-Fi/cellular location and BLE runtime permissions are requested when scanning. No location tracking, persistent advertisement storage or network scan telemetry.

## New in 0.5 (experimental)
- LAN inventory combines TCP reachability and common port probes with mDNS/DNS-SD, SSDP/UPnP, HTTP headers/title, WS-Discovery/ONVIF, RTSP OPTIONS and explicit DESCRIBE. UPnP descriptions report advertised friendly name, manufacturer, model and service types. Port labels are hypotheses, not identities.
- ONVIF read-only DeviceInformation, Media capabilities, profiles and stream URI retrieval with optional user-supplied WS-Security UsernameToken digest. Device/Media v1 only; HTTPS uses normal certificate validation. No guessing passwords, bypassing auth, or automated control. Same-IP advertised HTTP URLs only; manual video playback in external Android player, credentials entered there if required. RTSP SDP video line confirms description, not successful video playback. Some cameras (including battery-operated models) do not expose ONVIF or RTSP.
- Latency/reachability, explicit web interface launching, report copying. Hotspot discovery depends on exposed interfaces, multicast routing, client isolation and Android permissions.
- MQTT 3.1.1 TCP/TLS (normal certificate validation), QoS 0 subscriptions and explicit non-retained QoS 0 publishes, credentials held in memory. Useful for existing rtl_433, Home Assistant and MeshCore brokers; no direct rtl_433 RF decoder.
- USB serial CDC ACM and CP210x 8N1 with Android USB consent (experimental, no FTDI/CH340, no flashing). ESPHome dashboard link for an existing deployment. No radio/ESP firmware programming yet.
- Experimental native AFSK 1200 APRS/AX.25 UI frame decoder (CRC validation, NFM at 144.800 MHz preset; volume-independent) and ADS-B 1090 MHz PPM decoder (2.4 MS/s, DF17/18 CRC, address/callsign and barometric altitude when supported; no CPR coordinates, error correction or air-traffic safety use). External readsb/dump1090 aircraft JSON reader also included.
- OpenAI-compatible local inference HTTP client: user supplies running server and model. No model included, no automatic command execution; localhost default. Can copy device report into the prompt; no automatic sending of network scan data.
- New protocol tests: SSDP same-IP filtering, ONVIF XML/XXE guard, RTSP SDP loopback mock, MQTT framing, Mode-S CRC and synthetic IQ, synthetic AFSK APRS.
- All newly added hardware/protocol features require real device testing; not verified on Samsung, cameras, broker, USB or live radio. Raw internal phone RF remains unavailable. A failed discovery is not proof of device absence.

## New in 0.6 — APRS / KISS and device programming
- APRS client with AX.25 UI frame encoding and KISS stream framing/escaping, including fragmented input. Native Android BLE GATT FFE0/FFE1 (RT-950 Pro profile) and Nordic UART profile, Bluetooth Classic SPP, USB Host CDC/CP210x/FT232R and KISS TCP including local nicsure bridge.
- Radtel stock firmware may be RX-only; RF transmit is disabled by default and requires explicit user confirmation. Sending a frame to a TNC is not confirmation of on-air transmission. Ferrite guide documents KISS RX/TX: MENU 058 port Bluetooth, MENU 053 mode KISS, MENU 0921 Bluetooth ON, MENU 054 frequency. Close the other connected programming apps. Alternative bridge at [nicsure](https://github.com/nicsure/RT950Pro-BTLE-TCP-Bridge/releases), TCP localhost 14580 if configured accordingly.
- Manual beacon and periodic 2–60 minute beacon while the module is open, fixed coordinates or fresh Android GPS. APRS-IS bidirectional TCP with user-supplied passcode (or -1 RX-only), configurable filter and login verification; no generation of passcodes. Messages addressed to callsign-SSID, message ID, received ACK/REJ, manual retries, optional automatic ACK and up to 3 attempts. KISS and IS separate selectable transmit routes. Station list, schematic offline coordinate plot, map-app link, distance, uncompressed/compressed and basic Mic-E positions, raw packet journal. APRS weather/telemetry packets shown as raw text; not full interpretation of all APRS extensions.
- Explicit opt-in receive-only iGate RF→IS (qAO), filters TCPIP/TCPXX/NOGATE/RFONLY and generic queries, conservatively skips third-party packets; duplicate suppression. No automatic Internet→RF, digipeater, background service or APRS RF AFSK transmitter. App closes links/beacons on leaving module or activity stop.
- Experimental ESP32-S3 single app image writer using ROM serial over OTG, manual bootloader mode, CRC/checksum and optional appended SHA-256 validation, GET_SECURITY_INFO chip and protection checks, caller-verified existing application partition offset and size, flash region programming, MD5 verification. No merged image, bootloader region, protected device, revision-constrained image, or radio firmware write; no automatic recovery/backup. Mock test only: **do not use on an irreplaceable board until physically validated**. User must keep backup and verify revision, flash geometry and partition layout.
- Firmware file SHA-256 inspection and official Ferrite Console links (web BLE for channels/settings, desktop cable backup/firmware). Radtel/DM-32 firmware not writable by this app.
- Experimental native generic 24-bit OOK PWM pulse analyzer (433.92 MHz preset; repeat confirmation, no CRC), not full rtl_433; MQTT rtl_433 data remains supported.
- Local AI client now includes upstream Android llama.cpp setup link and a localhost server command. No embedded model or runtime.
- New synthetic tests: AX.25/KISS escaping and fragmentation, position formatting, messaging, gate filtering, OOK PWM, image validation and simulated ESP ROM/MD5 command sequence. No live RF, Bluetooth, USB, GPS, real flash or APRS-IS service testing.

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
- The 0.7.1 workflow compiles and verifies the APK signature and includes hardware-independent Android 15 and Android 17 emulator smoke tests for every module, both compact and wide. **Physical Android 17, DeX and real radio/USB tests are still required.** DSP is experimental and CPU use, audio latency, tuner behaviour and USB-driver compatibility need device testing.
- dBFS is relative, not calibrated dBm. Frequency is requested, not acknowledged by conventional RTL-TCP. No transmission, stereo WFM/RDS, DMR, C4FM, DAB or built-in USB tuner driver yet. The internal phone modem does not expose a documented public generic I/Q receiver API; no promise of internal RF reception.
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
- [Ferrite user guide, APRS KISS](https://ferritefw.dev/manual/)
- [Radtel BLE FFE0/FFE1 community implementation](https://github.com/SP3ARK/radtel-950-pro-tnc)
- [APRS protocol](https://www.aprs.org/doc/APRS101.PDF)
- [APRS-IS login](https://www.aprs-is.net/connecting.aspx)
- [APRS-IS iGate rules](https://aprs-is.net/IGateDetails.aspx)
- [ESP32-S3 ROM protocol](https://docs.espressif.com/projects/esptool/en/latest/esp32s3/advanced-topics/serial-protocol.html)
- [llama.cpp Android](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md)
- [Android NSD](https://developer.android.com/reference/android/net/nsd/NsdManager)
- [ONVIF specifications](https://www.onvif.org/profiles/specifications/)
- [MQTT 3.1.1 standard](https://docs.oasis-open.org/mqtt/mqtt/v3.1.1/os/mqtt-v3.1.1-os.html)
- [Android USB host](https://developer.android.com/develop/connectivity/usb/host)

SDR Driver is a separate GPL-licensed application. This project implements its network protocol and does not bundle its source or binaries.

## Roadmap
FTDI/CH340, model-specific firmware flashing after hardware validation, MeshCore protocol, channel import/export, direct rtl_433 decoding, advanced SDR decoders and embedded AI model engine. Contributions and reproducible device testing welcome.

License: Apache 2.0.

### Version 0.7: adaptive UI and reliability

- Home dashboard with module tiles, session state, and grouped Radio / Network / IoT / Tools navigation.
- Phone bottom navigation and scrolling desktop sidebar; insets account for system bars, cutouts and the keyboard.
- Starts offline. Modules are initialized only when opened; rendering and common button-action exceptions are isolated and recorded instead of crashing other modules. An unexpected fatal exception still terminates the process normally, after a best-effort local diagnostic record.
- **Diagnostice** contains a locally stored bounded journal with stack locations, error types and SDK level (no exception messages, user inputs or network payloads), with copy and clear actions. No automatic uploads.
- Android CI explicitly requests platform-tools rather than the obsolete `tools` package. Debug APKs signed with different keys cannot update one another. A dedicated `preview` APK uses application ID `ro.radioiot.control.preview071` and label “Radio & IoT 0.7.1 Test”, so testers can install it next to the previous version without deleting it. Settings and permissions are separate. Keep the existing app and its local data until the signing/update path is clear.
- Navigation intentionally stops radio/APRS/scan modules on leaving the screen; no new background transmitting or recording.

### Version 0.7.1: Android TXT-record crash fix

- Android SDK 37 crash report identified `NsdServiceInfo.attributes.entries.take(12)` as the failure point: the Android unmodifiable ArrayMap entry set does not support `toArray()`. TXT attributes now use direct iteration, with bounded output and support for valueless keys.
- A per-resolution exception boundary logs errors locally, retains service identification when TXT parsing fails, and continues the queue.
- The instrumentation tests exercise unmodifiable Android ArrayMap and real NsdServiceInfo attributes on the emulator, in addition to offline module navigation. Actual DNS-SD discovery and radio behavior still require device testing.
- The 0.7.1 preview uses a distinct package ID to avoid conflicts with debug signing certificates from earlier CI runs. The previous installation remains intact; its settings are separate.

