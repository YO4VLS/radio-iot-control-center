# Radio & IoT Control Center

Open-source Android toolkit for amateur radio, SDR and connected devices, designed for phones and large-screen Samsung DeX. **Experimental source version 0.77.0 (build 83)**; latest archived APK v0.22.0, Kotlin, Android 8+ (API 26). Interface language: Romanian, with a partial English translation.

**Development with Claude Code / ChatGPT:** [shared agent rules](AGENTS.md) · [development and signing guide](docs/DEVELOPMENT.md) · [changelog](CHANGELOG.md) · [CI APK builds](https://github.com/YO4VLS/radio-iot-control-center/actions/workflows/build.yml).

## Current source — v0.77.0 (build 83)
This experimental preview adds repeater coverage simulation over terrain (ITM / Longley-Rice), calculated on the phone with bundled relief of Romania, and better following of APRS stations: aprs.fi links, every station of a callsign, a chosen length of track and longer tracks. The coverage is an estimate, not compared with measurements yet. Tested with JVM suites, rendered images and emulators only; [hardware checks](docs/PROBE-077.md) remain open. See its [backlog](BACKLOG-v0.77.md).

### Previous version — v0.76.0 (build 82)
This experimental preview adds a memory plan editor with CHIRP CSV, reading of memories from FT-857/897, FT-817 and FT-818, proof that APRS packets reached the server and through which iGate, an APRS coverage map and propagation history, a page for ships and aircraft, a wide spectrum panorama, names of DAB multiplexes without sound, stereo FM, a signal analyser, NAVTEX and weather fax, a QRZ.com account and read-only firmware identification. Nothing new writes to a radio. Tested with JVM suites, simulated signals and emulators only; [hardware checks](docs/PROBE-076.md) remain open. See the [current backlog](BACKLOG-v0.76.md).

### Previous version — v0.75.0 (build 81)
This experimental preview adds control of Yaesu and Xiegu stations through rigctld or a USB cable: continuously updated state, frequency and mode with readback, received sound from the USB sound card, and a protected transmit button with its own agreement and a stop confirmed by the station. Two stations can be followed at once. If the link is lost while transmitting, the application cannot stop the station until it reconnects. Tested with JVM suites, simulated stations, rendered images and emulators only; [hardware checks](docs/PROBE-075.md) remain open. See its [backlog](BACKLOG-v0.75.md).

### Previous version — v0.74.0 (build 80)
This experimental preview adds a workspace for Samsung DeX and other wide windows: up to four modules in tabs beside the open page, five workspaces, full screen, files dragged in from another window and Ctrl shortcuts chosen by the owner. APRS, the radio map and mesh nodes can stand beside any page; APRS there only shows and never transmits. Tested with JVM suites, rendered images and emulators only; [hardware checks](docs/PROBE-074.md) remain open. See its [backlog](BACKLOG-v0.74.md).

### Previous version — v0.73.0 (build 79)
This experimental preview arranges pages for opened foldables, tablets and desktop windows, keeps the open page when the window turns or changes size, and lists every connection in one place. USB and Bluetooth devices are used by one module at a time; MQTT, DX Cluster, the serial terminal, audio playback and the SDR player stay at hand on every page. Tested with JVM suites, local servers and emulators only; [hardware checks](docs/PROBE-073.md) remain open. See the [current backlog](BACKLOG-v0.73.md).

### Previous version — v0.72.1 (build 78)
This experimental preview adds continuous USB streaming for RTL-SDR and HackRF, RF overload warnings, APRS Bluetooth reconnection, background USB disk operations, a Diagnostic Center with charts, history and mesh status, TCP latency, and call metadata for DMR, C4FM and P25 (no speech). These changes are tested on synthetic or simulated data only; hardware validation remains open. See the [current backlog](BACKLOG-v0.72.1.md).

### Previous version — v0.70.0 (build 75)
Online receivers stop and start with one button, and their controls are at the top. QO-100 can be heard through a public receiver, without an own antenna. In Samsung DeX, pages that need USB say that Android asks on the phone and can let it remember the device. Not tried yet on a real phone.

### Previous version — v0.69.0 (build 74)
Disturbed USB disk transfers are repeated instead of ending the formatting. New: Back and Forward buttons and keys on wide windows and DeX, compass compensation with the gyroscope, analogue and digital repeaters chosen by mode with an optional list for Turkey, APRS messages marked as answered, and Romanian or English in Settings (about half of the texts are translated). Not tried yet on a real phone or disk.

### Previous version — v0.68.0 (build 73)
USB Analyzer shows the capacity and free space of a USB disk, and can format and eject it without the Android settings. Disks with UAS only still need the settings. Not tried with a real disk.

### Previous version — v0.67.0 (build 72)
Meshtastic and MeshCore can be used completely from the application: messages, nodes, map, all settings, routes, administration of distant nodes. The new page "Mesh" puts both together. Two nodes of each kind can be connected at once, for example on 433 and 868 MHz; they are remembered and connected again. The voice of a Bluetooth headset can reach stations with USB sound. Checked only with simulated nodes.

### Previous — v0.64.0 (build 69)
A whole satellite pass can be recorded, SSTV pictures are caught and saved by themselves, and the new page "Înregistrări și spațiu" shows what the application keeps and lets the owner delete it. Satellites with high orbits are computed too. Not tried yet on a real pass.

### Previous — v0.60.0 to v0.63.0
Page "Ascultă trecerea" with Doppler correction for the SDR receiver and for several stations, pointing help for the antenna, home and road locators, and a more detailed log. The weather forecast is also refreshed in the background, about every 30 minutes, for the last known place. The Meteo card shows the time of the last update, and the log records where a forecast stopped, without coordinates. Android may delay background checks.

### Previous — v0.59.0 (build 64)
APRS can be received directly with an RTL-SDR or HackRF connected to the phone; with a HackRF or PortaPack a prepared packet can also be transmitted, only after the owner confirms it. The SDR page starts with the bands, the waterfall is smaller and adjustable, and FT8 lists show the country. Not tried yet with a real receiver or on the air.

### Previous — v0.58.0 (build 63)
Repeaters can be found by town, county or network, and those whose authorisation looks expired in the ANCOM list are shown too, marked as such. Known tones are listed with who gave them, and every entry can be corrected by the owner. RoLink Live opens four RoLink pages. Town names are derived from GeoNames (CC BY 4.0).

### Previous — v0.57.0 (build 62)
QO-100 is now a destination of the compass, with left/right and up/down guidance, and its page has a button that opens the compass directly. Not tried yet with a real dish.

### Previous — v0.56.0 (build 61)
Propagation alerts, off until the owner starts them: a notification when a watched callsign is reported around the user or announced by the connected DX Cluster, and when unusual distances appear on 6 m, 4 m, 2 m, 70 cm or 23 cm. Each kind can be off, silent or with sound. Android may delay the background check, so a short opening can be missed. Not tried yet on a real phone.

### Previous — v0.55.0 (build 60)

New "Live propagation" page: who hears whom around the user, from PSK Reporter, on a map with great-circle lines, by band and direction; who hears the owner's own signal, only at a button; and the announcements of a chosen DX Cluster node, read only. Nothing the application receives is sent to any of them. Public DX Cluster nodes were not reachable from the development environment, so the client was tested only against a local test node.

### Previous — v0.54.0 (build 59)

New "Radio map" page: repeaters, beacons, heard APRS stations, MeshCore contacts, web receivers and the owner's own places on one map, with filters, distance circles, antenna lobe and CSV, JSON, KML and GPX import and export. The world repeater list of hearham.com is downloaded only on request and is not bundled. New calculators: Yagi, J-pole, Slim Jim, end-fed, helical and parabolic antennas, cable loss, ERP and EIRP. The Yagi, J-pole, Slim Jim and helix values come from NEC2 simulation, not from measured antennas.

### Previous — v0.53.0 (build 58)

New Antenna & Propagation Lab, first part: a radio compass that says which way to turn the antenna, the terrain profile with an estimated loss, and a relative antenna pattern measured with the SDR receiver. The HackRF transmit page is rebuilt in the simple style. Checked with tests and simulated screens, not yet on an antenna.

In v0.52: The HF and propagation page starts with the answer: the band that works now, from real WSPR reports around the user. Then you choose what to hear and one button tunes the receiver and starts the decoder. Checked with tests and simulated screens, not yet with a receiver on short waves.

In v0.51: The satellite page is rebuilt around one satellite: a countdown to the next pass, a sky chart with the direction of the antenna, a world map and one button that tunes the receiver. QO-100 has its own view. Checked with tests and simulated screens, not yet during a real pass. The forecast follows the phone anywhere in the world, and the APRS code is filled in from the callsign after confirmation.

In v0.50: The Receptoare / Decodoare page is rebuilt: signals described in plain words, one button that listens and then decodes, the result at the top and advice when nothing is found. Checked with tests and simulated screens, not yet with real signals on a phone.

In v0.49: The home page shows the weather, eight large modules with live information and what runs now; the other modules open from one card. The Radio and tools menus are grouped by purpose. Checked with tests and simulated screens, not yet on a phone.

In v0.48: The APRS page is rebuilt around the map, with five tabs, one button that starts tracking, a card for the touched station, messages shown as conversations and settings that show only what is in use. Checked with tests and simulated screens, not yet on a phone.

In v0.47: HackRF gain is automatic and manual values are remembered. The SDR screen is rebuilt: the graph fills the page, one button starts the connected receiver, and frequency, band, mode and decoders change without interrupting reception. The usual mode of a band is chosen by itself. Checked with simulated receivers only.

Every map opens on a built-in base map that needs no internet. All cards can be folded. Adds delta loop and conductor choice to antenna lengths, unit conversions, and an APRS callsign book with search and follow alerts. Checked with tests and simulated screens, not yet on a phone.

In v0.45: Adds "Diagnostic SDR", a page that recognises receivers and old TV tuners, tests RTL-SDR and HackRF without transmitting or writing to them, and explains what each can receive. Older RTL-SDR tuners are now accepted for reception. Not yet tried on real receivers.

In v0.44: Adds reading and creating QR codes and reading bar codes: MeshCore contacts and channels, Wi-Fi networks, labels for the inventory. The camera starts only from the scan button, and pictures are neither stored nor sent. The reader has not been tried on a real phone.

In v0.43: Adds the Romanian repeaters on a map and Meteomodem M10/M20 and Graw DFM radiosondes, recognised automatically next to RS41, with a landing estimate and GPX export. M10 and M20 were checked with synthetic signals only; DFM-06 also with one short real recording.

In v0.42: Adds a Morse decoder with automatic tone and speed, Vaisala RS41 radiosondes with a map, and a list of the FT8, FT4 and WSPR stations heard with distance and direction. FT8/FT4 now decode in several passes: on 60 public recordings 82% of the reference messages were found, against 72% before. Receive only, not yet tried with a real receiver.

Receives common 433 and 868 MHz weather sensors (Ecowitt / Fine Offset, Bresser, Oregon, LaCrosse, inFactory, Prologue, Nexus, Rubicson) with HackRF or RTL-SDR, receive only, and lets the user choose which radio and Home Assistant sensors appear in the weather page. Measured on public recordings, not yet with a real receiver.

Adds Bluetooth Classic with the state of paired devices, drone Remote ID with a map, read-only NFC, 2.4 GHz occupancy with HackRF and a GPS jamming hint. None of these was tried on real hardware yet.

Adds a beta log that groups problems, explains why the application was closed, notes frozen screens and connection errors, checks the phone and prepares an anonymized report. Readable APRS station sheets with weather, wind direction and airport names, a map button that centres on you, Back along the visited screens, online SDR on the whole screen, and a rebuilt MeshCore companion with conversations, contacts, channels, map and the phone position for nodes without GPS.

Adds an APRS tracker that uses internet and radio together, an encrypted passcode kept only on request, ISS reception reports, Romanian repeaters from the ANCOM list, the IARU Region 1 band plan, a CTCSS table and filter, SDR memories on the graph, and MeshCore messages with the screen off. Not tried on real radios yet.

Adds a read-only hardware report of the phone, including a built-in two-way radio.

Rebuilds the APRS start card (radio search by name, beacon at any moment, path chooser), moves the SDR band left and right, adds one settings page with station data entered once, and a note button on every page.

Adds clearly named audio sources and any-format audio import for the decoders, background weather warnings with sound, silent or off per alert, marking of newly found devices, own names for network, Bluetooth and mobile devices, a mobile signal survey with a report, a plain choice between phone-only and radio APRS, and band conditions from real WSPR reports. Includes a much faster network scan that also shows silent devices, better recognition of network and Bluetooth devices, sensor values from Bluetooth, Wi-Fi channel and security advice, and fixes a crash on received APRS messages. Includes a mobile signal meter with a live graph and plain-language explanations, the phone's own address on the network card even with a VPN active, and a corrected RoLink on-air indicator. Includes guided APRS setup and ISS passes on the APRS screen. Includes satellite alerts at the exact minute, restored after a restart, and export of the APRS track (GPX) and messages (CSV). Includes APRS history kept between sessions, graphic APRS map symbols and satellite pass alerts. Includes linked uplink/downlink tuning for linear satellite transponders, an APRS tracker that runs in the background through a radio TNC, and automatic locator and satellite list updates. Includes oscillator calibration (PPM) for HackRF, continuous Doppler correction on receive and transmit, a WSPR receiver and contact editing. Home cards come first and show live information (weather, current or last RoLink node, SDR, APRS, network, satellites). Network, BLE, Wi-Fi and cell scans identify more devices by product name. SDR Online has a searchable worldwide receiver list. Includes a HackRF transmitter for the amateur bands (voice, CW, APRS, SSTV, FT8/FT4, WSPR, RTTY, PSK31), satellite passes with Doppler and QO-100, HF tools, EmComm messages with a VARA network client, and backup/restore. **The transmitter has not been tested on hardware; HackRF has no harmonic filters.** Includes amateur radio tools (QSO log with ADIF, locator, RF calculators), SDR memories and complete log export. Includes the rebuilt SDR and APRS screens. Includes selectable themes, an interface optimized for Samsung DeX and monitors, and module search. Includes v0.22.1, which fixes the v0.22 SDR receiver regression and adds a local, redacted event log. No APK is archived for it yet; use the CI artifact for testing. Lists: [BACKLOG-v0.39.md](BACKLOG-v0.39.md), [CHANGELOG.md](CHANGELOG.md). **Do not rely on the archived v0.22.0 APK for SDR reception.**

## Latest archived APK — v0.22.0 (21 December 2026)

- [Download signed native test APK](versions/v0.22/Radio-IoT-Control-Center-v0.22-native-test.apk) • [Source snapshot](versions/v0.22/Radio-IoT-Control-Center-native-source-v0.22.zip) • [Complete development backlog (Romanian)](BACKLOG-v0.22.md) • [Recorded test results](TEST-RESULTS-v0.22.txt).
- [All recovered historical builds, source archives and lists](versions/README.md) • [Checksums](versions/SHA256SUMS) • [Romanian overview](README.ro.md).
- **v0.22:** persistent editable network-device profiles (name/type/URL/location/favorite), migration from v0.21, MAC conflict checks, immediate refresh and improved RoLink/SVXLink recognition from explicit rendered web page and branded authentication. An explicit manual label remains authoritative when discovery fails.
- **v0.21:** network cards, manual favorites, internal fixed-origin administration browser, optional encrypted Basic credential saving, Shelly read-only status, HA cached data when explicit IP is available, and RoLink Spot/SVXLink evidence-based identification; physical RS1 validation pending.
- **v0.20:** experimental DMR standard LC data/TG/ID (not speech), bounded continuous PCM slots for FT8/FT4/ACARS/DMR, WEFAX, more SSTV modes, spectrum markers, APRS WX and SmartBeaconing (IS), persistent weather and LAN history, MQTT QoS 1/2.
- AI Local was removed by request from the current build. The backlog preserves prior history and separates partial/experimental work from hardware-tested capabilities.
- The archived test report records **26/26 host JVM suites**; the synchronization did not repeat those tests, and **no Android emulator or physical radio, Samsung/DeX or RS1 validation is claimed**. The prebuilt signed test APK is provided unchanged. A new permanent signing key is configured in encrypted GitHub environment secrets; the first permanent-key install requires backup and reinstall from the older archived certificate. The temporary CI debug key is not the permanent release key.
- The combined native distribution is GPL-3.0; original application code remains Apache-2.0 subject to component-specific licensing. See [native licensing and build](NATIVE-LICENSE-AND-BUILD.md). Original signing keys, real captured network identifiers and private configurations are not published.

## New in 0.19 — MET Norway and native decoder expansion

- **Meteo → Prognoză meteo:** MET Norway Locationforecast 2.0 complete, approximate editable coordinates (2 decimals) with Săcele and Constanța presets, Romanian current estimated conditions, local timezone, 24-hour chart (temperature and precipitation), horizontal hourly cards, 7-day sampled temperature ranges and non-overlapping precipitation totals with coverage hours. Humidity, sea-level pressure, cloud, wind/direction, gust and precipitation probability when supplied. Explicit acceptance of MET terms before first request, local cache with expiry, conditional If-Modified-Since and gzip/deflate, request throttle, no background polling. Refresh on opening the module after consent only if expired; manual refresh observes cache lifetime. HTTPS direct for this individual preview; production/multiuser use should deploy a caching proxy. UA identifies the app and public project. Forecast is NOT a measured temperature. Source attribution and CC BY 4.0 link in app. API availability not live tested.
- **Ecowitt local** HTTP read-only get_livedata_info, known common_list and WH25 fields with units, local vs sea-level pressure distinct. Router HTTPS OpenWrt ubus login/getDHCPLeases/destroy session, generic local JSON/CSV export reads, scope/conflict checks. No Deco proprietary login implementation.
- **Native FT8/FT4** full offline decode of captured PCM slots via MIT ft8_lib, FEC and CRC, decoded text and candidate timing/frequency/sync (sync is not SNR). No transmit. Slots need alignment, no live continuous decoder. **ACARS** MSK native strict CRC/parity frame decoder; no reassembly. **CW, RTTY ITA2, BPSK31** captured audio decoders. DMR sync candidates only, polarization ambiguous, no actual voice or frame payload decode. TETRA/C4FM/P25 and other digital speech remain pending.
- **MeshCore** USB serial and TCP framing and two independent additional slots; contacts, messages/channel with explicit confirmation, read queue, ACK and battery. No automatic 433/868 bridge or Telegram. Hardware tests still pending.
- **BLE** full bundled 4,076 company identifier entries and 129 service UUIDs from Nordic dataset; on-demand HTTPS company DB update. Hash is local integrity checksum, not a publisher signature.
- APK versionCode 20, same package/signature as v0.18. 21 JVM suites plus native host FT8/FT4 and ACARS tests. No emulator/phone, live SDR/USB/audio, router, HA, Ecowitt or live MET request verified. See TEST-RESULTS-v0.19.txt and BACKLOG-v0.19.md for actual evidence and remaining work. All prior modules carried forward, AI Local excluded.

MET references: https://docs.api.met.no/doc/locationforecast/datamodel ; https://docs.api.met.no/doc/ForecastJSON ; https://docs.api.met.no/doc/TermsOfService.html ; https://creativecommons.org/licenses/by/4.0/
Ecowitt: https://doctest.ecowitt.net/gw-http-api/live-data

## New in 0.18 — cumulative native test preview (partial implementation)

- One signed app with RTL-SDR V3/V4 native and HackRF USB RX from 0.17, foreground player, prior tools and digital decoders. This release adds audio PCM capture from the running SDR session independently of Player, but does not claim that the user's USB timeout or physical audio fault is fixed.
- New **Receptoare / Decodoare**: import WAV PCM16, record from Android audio input with preferred-device selection and reported route, or bounded PCM capture from a running SDR service; offline SSTV decode (Robot36, Martin M1/M2, PD50/90/120/160/180/240/290, VIS or manual selection, timing corrections, local PNG export), AFSK APRS and DTMF. Experimental. Processing after capture, not live line-by-line output; no direct IQ decoders DMR/TETRA or other digital voice. Bluetooth audio is only supported when Android actually supplies a recording input. No PCM from programming BLE/KISS alone.
- **MeshCore Companion**: two independent explicitly selected BLE Nordic UART sessions, protocol 3 query/start, bounded contact list, queued text message retrieval, contact/channel send with confirmation, ACK notices and battery read. No automated RF sends, no radio configuration writing, USB/TCP Companion, bridge, Telegram or repeater administration. Handshake is required; NUS alone is not identity. Physical firmware validation required. Protocol reference: https://github.com/meshcore-dev/MeshCore/wiki/Companion-Radio-Protocol .
- **APRS** operational card first: tracker, map, Start/Stop, profile choices and collapsible configuration. Romania mobile/fixed, European Internet and ISS VHF/UHF profile paths; radio must be manually tuned, ISS frequency/activity verified before use. No implicit TX. Existing APRS-IS foreground retained; RF KISS background not added. No automatic satellite passes or SmartBeaconing.
- **Meteo**: cached HA L1/L2 entities, MQTT rtl_433 JSON for common fields, unencrypted BTHome temperature/humidity/pressure, manual data, pasted CSV/JSON; local per-source calibration offset, session history graphs, min/max/mean and differences, dew point/absolute humidity/vapour pressure/mixing ratio, optional condensate surface estimate, CSV clipboard. Raw values and provenance/age shown. HA read needs existing configured auth, MQTT and BLE samples arrive while those modules are used; not a persistent background archive or external station API.
- Network: name/type hints for Galaxy, LG laundry and Tapo model labels; Android NetworkCapabilities versus name heuristic for interface classification; per-interface DNS/gateway/MTU and cautious default LAN selection. User-entered CIDR scan uses Android routing, not forced binding. No claimed automatic hotspot detection or cellular operator subnet scan. HA tracker IPs can be imported as cached router inventory, conflicting identities not merged.
- **Baze de date**: verified local import of gzip OUI TSV and Bluetooth Company ID TSV, explicit trusted SHA-256, bounded parsing, rollback of prior local database, reset to bundled data. Not an automatic signed online catalog update; Bluetooth baseline is a subset, complete database requires import. BLE advertising vendor is shown separately.
- Home Assistant on/off for supported light/switch/fan/input_boolean entities, explicit confirmation and user credentials, readback by fetching states. Two independent rigctld/audio cards FT-857 and X6100 with SWR query, no TX/PTT. IoT tools remain, AI module removed at user request.
- All 16 JVM suites (including new synthetic SSTV VIS/pixel, MeshCore frame, weather/BLE identity and PCM fan-out tests) passed on exact release classes. APK signed, versionCode 19 / package preview12, same certificate as v0.17, APK signature v2/v3 and native library alignment verified. No Android emulator or physical Samsung/DeX/HackRF/RTL/Heltec/Yaesu/HA or microphone/USB checks in this turn. Native drivers are the carried-forward binaries, not new hardware fixes.
- Remaining backlog explicitly unchanged for nonimplemented parts: native digital voice, ACARS/FT8 etc., full rtl_433, universal radio flash/programming, automatic database refresh, router direct APIs, complete MeshCore, weather alerts/long-term history, native online SDR protocols, advanced RF software and other requirements. See BACKLOG-v0.18.md for the unified list and audit. AI Local excluded.

SSTV timing references: https://www.classicsstv.com/downloads/daytonpaper.pdf and https://www.sstv-handbook.com/download/sstv-handbook.pdf . The receiver implementation is original code; no third-party SSTV decoder is bundled.

## New in 0.17 — Phone & network diagnostics

New **Instrumente → Diagnostic telefon** module, nine pages: mobile cells, connected Wi-Fi, GNSS, Android sensors, battery, hardware/resources, psychrometric calculator, relative audio level, and on-demand network diagnostics. The interface uses its own app style. Every measurement row opens an explanation in Romanian; graphs use timestamped measured samples, retain up to three minutes while the page is open, and skip unknown values. Copy/share/print reports from each page, including Android's Save as PDF. Reports may contain local network and GNSS details; nothing is uploaded automatically.

- LTE/NR service and neighbor cell IDs, RSRP/RSRQ/RSSNR or SS metrics and LTE timing advance estimate; GSM and WCDMA limited metrics. Android cell cache may be stale; timestamps are displayed. No tower geolocation or inferred coverage from cell IDs. Location permission required and modem determines availability.
- Wi-Fi connected network RSSI, frequency/channel, PHY rates, Wi-Fi standard, security type when supported; existing Wi-Fi scan graph and BLE scan reachable from the module. 2.4 GHz 20 MHz channel suggestion is a heuristic overlap score for 1, 6, 11, not a spectrum/airtime measurement.
- GPS fixes with WGS84/optional MSL altitude, accuracy, speed, heading of movement and GNSS satellite counts/C/N0. Location acquisition starts explicitly and stops off-page or in background.
- Live hardware sensor values (magnetic vector, accelerometer, gyro, light, proximity, pressure, temperature and humidity where hardware is present) and declared sensor inventory.
- Battery state, net current/voltage and derived net power, temperature, charge/energy counters, cycle count where reported. Android health status is not a wear percentage.
- System hardware/ABI, SoC, Android version/security patch, RAM, data storage and display information.
- Humidity: Magnus approximation over liquid water, RH 0–100%, temperature −45…60 °C, pressure 300–1100 hPa. Dew point, vapour pressure, absolute humidity (ideal water vapour gas law), mixing ratio. Manual entry when dedicated sensors unavailable. 1013.25 hPa is an editable reference, not a measured value.
- Audio RMS level in dBFS only, not a calibrated SPL/dBA meter. Optional microphone permission; PCM processed in memory, not recorded or transmitted; stops away from page.
- Link properties and Android network validation/captive portal flags; explicit ICMP ping (four packets), traceroute utility or bounded IPv4 TTL fallback if supported, DNS resolution and HTTPS HEAD response time. No claim of comprehensive MITM/phishing detection; no bandwidth claim from link rates/HTTPS timing.
- Android documentation: https://developer.android.com/reference/android/telephony/CellSignalStrengthLte ; https://developer.android.com/reference/android/telephony/CellSignalStrengthNr ; https://developer.android.com/reference/android/net/wifi/WifiInfo ; https://developer.android.com/reference/android/os/BatteryManager ; https://developer.android.com/develop/sensors-and-location/sensors/sensors_environment ; https://developer.android.com/reference/android/location/Location .
- DiagnosticMathTest tests humidity, timing advance, relative audio level and channel ranking. APK built and signed; physical Android, GNSS, cellular, microphone, printer/PDF, traceroute and SDR hardware validation still required. No Android emulator was available.

## New in 0.16 — multi-source network identification

- Local device discovery reads a bounded public HTTP response prefix without credentials or script execution, and requires at least two distinct Pi-Star dashboard markers (metadata, header/version, MMDVM dashboard path) before classifying a host. Existing generic HTTP/title detection is preserved.
- Exact mDNS instance names PI-STAR and pi-star.local provide a probable Pi-Star classification even when HTTP is unavailable; the service name alone does not confirm DMR or hardware.
- Extracts public Pi-Star software version, hostname, and, when explicitly present, DMR ID and color code. The DMR classification is evidence of displayed configuration, not proof of live RF activity. No inferred hardware manufacturer/board model.
- Source structure: https://github.com/AndyTaylorTweet/Pi-Star_DV_Dash/blob/master/index.php

- IPv4 discovery now combines quick liveness then service probing, NetBIOS node-status names/workgroups (Windows or Samba), local private DNS PTR, read-only SSH greeting, mDNS/DNS-SD and existing UPnP/SSDP/ONVIF, Tapo/Kasa and Shelly evidence. Android device names, explicitly announced models, Windows/SBC and radio application names are weighted hints; no exact model invented from a port or MAC vendor.
- Radio signatures: Pi-Star/WPSD/MMDVM, RoLinkX/SVXLink, WIRES-X, SDR servers, MeshCore/Meshtastic; explicit dashboard labels and service names. Hamlib/RTL-TCP ports are hints; the scanner does not issue radio commands or open a streaming receiver session merely to identify it.
- Offline IEEE MA-L, MA-M and MA-S dataset: 54,860 unique registered prefixes, longest-prefix lookup. On Android 10+ ordinary apps cannot read /proc/net/arp; MACs are looked up only when actually reported by NetBIOS, mDNS, local import or supported legacy ARP. MAC vendor is distinct from device manufacturer; randomized/locally administered addresses are not assigned a vendor. Refresh the build database using tools/update-ieee-oui.py (no device information uploaded).
- Search and filter results, sort numerically by IP, show names, models, MAC if available, vendor, operating-system hints, and local user labels scoped by location and scan subnet. Labels relying only on IP can become stale.
- Local read-only inventory imports: from Windows PowerShell (tools/radioiot-inventory.ps1), Linux (tools/radioiot-inventory.py), or a router CSV/TSV with header ip,mac,hostname. PC snapshots list attached USB peripheral descriptors (not serial numbers) and allowlisted running radio software, associated with PC IP instead of falsely presenting them as independent network hosts. A Digirig/Yaesu HRI-200 without its own network service is not identifiable from a LAN-only scan. Generic CP210x and USB audio do not confirm Digirig. Imported snapshots are explicitly not live and are skipped for discordant observed MACs; user labels persist, inventory snapshots are for the current scan. No agent listener, authentication attempts or remote control.
- Windows: `powershell -NoProfile -File .\radioiot-inventory.ps1 -IpAddress 192.168.1.20` (replace IP with the host's address; run in a directory you can write). Linux: `python3 radioiot-inventory.py --ip 192.168.1.20`. Copy the created radioiot-host.tsv to Android, scan the same subnet, then use Import inventar PC / router. No automatic remote USB interrogation.
- Tests use synthetic dashboard, hostname, NetBIOS and DNS wire responses, offline database, and imported snapshots; real Android LAN discovery and Windows helper need physical validation.

## New in 0.15 — native RTL option, radio management and AIS

- Native RTL-SDR option (separate combined GPL build only): USB permission through Android, FD passed to a native libusb adapter without root, RTL-SDR Blog upstream tuner support for V3 and V4, frequency, gain, PPM and streaming; native binaries for arm64-v8a, armeabi-v7a and x86_64. The Apache-only build retains the existing separate SDR Driver / rtl_tcp option. Neither native USB path has been tested on physical devices in this release.
- Foreground SDR playback and background spectrum/PCM session from 0.14 retained. Player toggles audio independently of reception.
- Radio Manager: Yaesu FT-857/FT-897 CAT VFO/mode read and verified setting via supported USB serial adapters; CHIRP-compatible CSV import/export and local channel planning; experimental Quansheng UV-K5 stock 2.01-series EEPROM backup, restricted channel edits and channel-region restore, explicit confirmation and write readback. Experimental restricted OEM UV-K5 firmware writer (raw compatible image only, hash and page acknowledgments; no whole-flash readback). Do not use valuable hardware before device validation. Other manufacturers' direct programming/flashing remains pending.
- USB serial: FTDI FT232R, CH340/CH341, CP210x and CDC ACM support subject to compatible adapters; configurable serial framing for CAT.
- AIS: experimental one-channel 9600-baud NRZI/HDLC decoder with CRC, positions and selected vessel metadata; presets 161.975 and 162.025 MHz. Synthetic frame tests only.
- HackRF experimental short bench carrier test with amplifier and bias disabled and minimum VGA; only into a suitable 50-ohm dummy load, never an antenna. No full TX mode. No hardware verification; IDLE command is best effort, disconnect hardware if not confirmed.
- The APK is a locally signed preview, not a Play release. Same package and certificate as 0.14 local preview. Full native digital voice, other decoders and broader radio programming/flashing are not yet implemented.

## New in 0.14 — background player, USB resilience and RDS

- Explicit SDR sessions are hosted by an Android foreground service, with media playback/connected-device permissions, partial wake lock, notification, media session and audio focus. Leaving the SDR card, Home, configuration change or screen off no longer intentionally terminates live RX. Player toggles PCM output but leaves spectrum/receiver active; Stop RX releases the receiver, wake lock and notification. Playback is paused on losing audio focus or disconnecting headphones. No boot restart or silent background start. Android force-stop, permission revocation, power management and physical USB removal can still stop a session.
- USB/TCP reader uses a dedicated bounded 48-block I/Q queue independently of DSP and UI. On backlog overflow it drops oldest samples, reports lost complex samples, resets DSP/decoders at discontinuities and stops the bounded capture to avoid a silently discontinuous file. On stream failure it attempts up to three reconnects while the USB device remains attached and permitted; no retry on physical detach. Reported bit rate is a recent measured I/Q rate, not a guarantee of all samples captured.
- WFM channel DSP and oscillator optimized; PCM output buffers the initial ~120 ms before playback. 100 kHz WFM graph snapping default (toggleable). Optional native RDS PI, eight-character PS and RadioText from CRC-valid groups; strong-signal experimental decoder, not a full RDS implementation. Synthetic RDS (including WFM I/Q at 1.024 and 8 MS/s) and analog mode tests pass; the Android lifecycle smoke test compiles but has not been run on an emulator. Physical background audio, USB rates, decoding and Android notification controls still require user testing.
- Native HackRF RX remains independent of the external RTL-SDR Driver. RTL-SDR V3/V4 runs via a separately installed driver, whose own service/power policy also affects continuity. Native RTL, TX and other model-specific firmware and digital modes remain pending.
- Preview package and local signing key retained for in-place upgrade of the preceding locally signed test APK.

## New in 0.13 — SDR audio and USB tools (experimental)

- HackRF native RX analog demodulation now supports 8/10/20 MS/s, with a streaming CIC channelizer and digitally tuned offset. 8 MS/s is the recommended starting rate. Actual sustained throughput and audio output depend on the USB hub, Android device and CPU. The in-app 1 kHz test uses the same AudioTrack writer; the receive screen displays measured I/Q rate, RF and PCM levels, dropped PCM frames and underruns. Software demodulation tests cover seven rates and five analog modes; no physical unit was available for validation.
- Tap-to-tune inside the usable capture band, zoom/pan, 8 MS/s overlapping HackRF frequency sweep from 1–6000 MHz (up to 1000 MHz per scan); results are relative dBFS, not calibrated dBm. Sweep is sequential, not simultaneous reception.
- Optional bounded WAV (48 kHz mono) or unsigned interleaved I/Q capture through Android's document picker, native experimental DTMF detection, and links to external decoder projects. Existing APRS, ADS-B and OOK decoders are retained. External links do not constitute built-in digital demodulation.
- Experimental raw disk-image writer for compatible removable single-LUN USB SCSI BOT card readers. Only aligned raw images with MBR signature; explicit destructive confirmation, SHA-256 source and full readback comparison. No forced claim, no mounted removable volume, no UASP or internal storage. Do not use on a valuable card before physical validation.
- RTL-SDR V3/V4 uses the separately installed upstream SDR Driver (installed-version indicator); leave direct Q disabled for V4. Native RTL tuner integration, HackRF transmit, arbitrary radio firmware flashing, and advanced native digital decoders remain future work. The native HackRF receive driver does not require the external driver.
- This test APK retains the previous preview package and signing key for the local v0.12 test build. Different signing certificates or production installs may not upgrade in place.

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


### v0.20 cumulative experimental

- New native-in-process metadata DMR decoder (Kotlin, no AMBE voice): explicit discriminator polarity, Golay slot type, BPTC, Reed-Solomon checked standard full link control source/group/destination. Use NFM_DATA or actual discriminator PCM.
- SDR live decoder selector supports FT8/FT4 (approximate UTC timing, synchronize phone clock), ACARS, DMR metadata. Separate bounded DSP runner, one pending window; loss and reset are reported. This does not imply simultaneous independent tuners.
- Robot72, Scottie S1/S2/DX and manual HF weather fax capture decoding. WEFAX 1500/2300 Hz audio and manual LPM, IOC, offset/clock; no auto phasing yet.
- Spectrum peak hold, exponential power averaging, visible maximum tuning, relative dBFS marker / FFT bin spacing.
- APRS-IS opt-in conservative speed/turn adaptive tracker; RX weather fields available in Meteo and raw conventional telemetry T#. Persistent local meteo history and pressure tendency.
- MQTT QoS 0/1/2; optional clean-session reconnect re-subscribes but does not replay control commands. Connection lifetime still limited to MQTT panel.
- Network Scanner: explicitly save up to eight snapshots per named site/CIDR; compare observed IP changes without assuming a device is offline or assigning an identity based on an IP.
- See BACKLOG-v0.20.md for remaining features and TEST-RESULTS-v0.20.txt for actual verification. No physical RF/audio/USB/BLE verification is claimed.

### v0.21 — IP device cards and administration (experimental)

- LAN results now use expandable, typed cards with device title, observed reachability, address, hostname, manufacturer, model, evidence confidence and available measured values. User labels/types are explicitly local corrections. The detailed inspector remains available, including ONVIF/RTSP and the existing import/HA correlation.
- RoLink Spot/SvxLink identification supports a bounded read of the public root and /rolink/ on HTTP(S), safe same-host redirects and dashboard evidence. Extracted callsign, frequency, mode, TG, SvxLink state, CPU temperature/load and other fields only appear if actually found. HTML versions and JS-only dashboards may not expose all values.
- Shelly: after verified identity, read-only unauthenticated Gen1 /status or Gen2+ /rpc/Shelly.GetStatus; unsupported or authenticated values are omitted. HA cache only contributes explicitly IP-linked entities, with source/site label, no automatic name-based device matching. Tapo proprietary telemetry still needs a compatible authorized integration.
- Per-host refresh and opt-in foreground 30-second monitoring: no repeating full subnet scan; stopped when leaving network module. A missing reply is not proof of offline status.
- New “Administrare dispozitive” and home favorites: save exact local HTTP(S) URL and site, rename, reorder and remove. Tailscale private address/MagicDNS works only when Android can route it. Internal WebView supports web form login and explicit HTTP authentication; optional Basic credentials encrypted via Android Keystore and scoped to origin/realm. WebView TLS failures are blocked, no JS bridge/file access, cross-origin navigation blocked; external browser fallback for redirects or incompatible pages. HTTP is unencrypted and requires user confirmation. Form login/password storage is handled by the web UI/session; no automatic password submission.
- No automatic radio transmission, configuration writes or login guessing. The new code has not been tested against the physical RoLink Spot RS1 node or installed on the user's Android/DeX device.

### v0.22 — correction: saved LAN profiles and RoLink

- Unified persistent device profile (name, type, management URL, optional site, favorite flag) connects the scan card, the editor, and favorites. A profile may be saved without adding it to Home. A location label is no longer mandatory for persistence. The exact scanned IP is bound to the scan scope; a known conflicting MAC suppresses the old profile. If Android hides the MAC and no location is selected, the scope/IP fallback is not proof of device identity.
- Existing v0.21 favorites (URL and site only) are read using the unchanged preference store and recovered on matching site/IP; editing one updates its original ID, instead of creating a duplicate when the path changes. Selecting a different URL in the editor updates both the scan card and the launch button. The editor offers "Nod RoLink / SvxLink" as a type and suggests that type when a generic Linux profile has a manually supplied RoLink name or /rolink/ path. This is a manual label, not evidence that the hardware is a radio node.
- Improved recognition of RoLink Spot / SvxLink dashboard variants, including a branded HTTP auth realm, text/plain/no MIME responses, and a fallback public /rolink/index.php on a missing/forbidden directory. No password guessing or automatic config/action requests.
- In the administration WebView, after opening the user's status page, “Identifică din pagina deschisă” reads visible text on explicit request, locally parses only recognized radio fields, previews them, and saves after user confirmation. No passwords, cookies, tokens, form values or raw page text are saved. The card marks stored observations with their timestamp, not live readings.
- Actual RoLink RS1 hardware and Android touch interactions remain to be verified on device.
