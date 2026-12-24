package ro.radioiot.control

import java.util.Locale

/** Everything one BLE device announced during a scan; packets are merged because the name often arrives separately. */
class BleSeen(val address: String) {
    var name = ""; var rssi = -127; var best = -127; var packets = 0; var connectable = false; var raw = ByteArray(0); var at = 0L; var publicAddress = false
    val services = linkedSetOf<Int>(); val uuids = linkedSetOf<String>()
    val company = linkedMapOf<Int, ByteArray>(); val data = linkedMapOf<Int, ByteArray>()
    /** Bluetooth Classic: found by inquiry, with the class of device it announces. */
    var classic = false; var le = false; var deviceClass: Int? = null
    /** Read on request from the standard Device Information service. */
    var details: Map<String, String> = emptyMap()
}

/** Published advertising formats. The result says what the packet proves, not more. */
object BleAds {
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private val pods = mapOf(0x0220 to "AirPods (1)", 0x0f20 to "AirPods (2)", 0x1320 to "AirPods (3)", 0x0e20 to "AirPods Pro", 0x1420 to "AirPods Pro (2)", 0x2420 to "AirPods Pro (2, USB-C)",
        0x0520 to "BeatsX", 0x1020 to "Beats Flex", 0x0620 to "Beats Solo3", 0x0320 to "Powerbeats3")
    private val activity = mapOf(1 to "raportarea activității oprită", 3 to "ecran blocat / inactiv", 5 to "redă audio cu ecranul blocat", 7 to "ecran pornit", 9 to "redă video", 10 to "ceas purtat, deblocat", 11 to "folosit recent", 13 to "în mașină", 14 to "în apel")
    /** Apple Continuity messages: type, length, payload, repeated. */
    fun apple(d: ByteArray): TypeHint? {
        var i = 0; val found = ArrayList<Pair<Int, TypeHint>>()
        while (i + 1 < d.size) {
            val type = u(d, i); val n = u(d, i + 1); val p = i + 2
            if (p + n > d.size) break
            when (type) {
                0x02 -> if (n == 21) return TypeHint("Beacon / baliză BLE", "Cadru iBeacon", "Ridicată")
                0x06 -> if (n >= 9) { val c = u(d, p + 7) or (u(d, p + 8) shl 8); found += 95 to TypeHint(IdentityHints.homeKit(c) ?: "Accesoriu HomeKit", "Anunț HomeKit, categoria $c", "Ridicată") }
                0x07 -> if (n >= 3) { val m = (u(d, p + 1) shl 8) or u(d, p + 2); found += 98 to TypeHint("Căști Bluetooth", "Mesaj Apple de asociere audio, model 0x%04X".format(m), "Ridicată", pods[m] ?: "Apple / Beats") }
                0x09 -> if (n >= 6) found += 80 to TypeHint("Receptor AirPlay (Apple TV, boxă sau Mac)", "Mesaj AirPlay" + (p + 2).let { o -> " • IP " + (0..3).joinToString(".") { k -> u(d, o + k).toString() } }, "Ridicată")
                0x0c -> found += 50 to TypeHint("iPhone, iPad sau Mac", "Mesaj Handoff", "Medie")
                0x0f -> if (n >= 2) when (u(d, p + 1)) {
                    1, 6 -> found += 90 to TypeHint("Apple TV", "Mesaj de configurare Apple TV", "Ridicată")
                    5 -> found += 90 to TypeHint("Apple Watch", "Mesaj de configurare a ceasului", "Ridicată")
                    11 -> found += 90 to TypeHint("Boxă Apple HomePod", "Mesaj de configurare a boxei", "Ridicată")
                    else -> found += 45 to TypeHint("Dispozitiv Apple", "Mesaj Nearby Action", "Medie")
                }
                0x10 -> if (n >= 1) { val a = u(d, p) and 15; found += (if (a == 10) 85 else 60) to TypeHint(if (a == 10) "Apple Watch" else "iPhone, iPad, Mac sau Apple Watch", "Mesaj Nearby Info" + (activity[a]?.let { " • $it" } ?: ""), if (a == 10) "Ridicată" else "Medie") }
                0x12 -> if (n >= 1) found += 70 to when ((u(d, p) shr 4) and 3) {
                    1 -> TypeHint("Etichetă AirTag", "Anunț Apple Find My, tip AirTag", "Ridicată"); 2 -> TypeHint("Etichetă compatibilă Find My", "Anunț Apple Find My, accesoriu terț", "Ridicată")
                    3 -> TypeHint("Căști AirPods", "Anunț Apple Find My, tip AirPods", "Ridicată"); else -> TypeHint("Dispozitiv Apple deconectat", "Anunț Apple Find My", "Medie") }
            }
            i = p + n
        }
        return found.maxByOrNull { it.first }?.second
    }
    private val microsoft = mapOf(1 to "Consolă Xbox", 6 to "iPhone cu aplicație Microsoft", 7 to "iPad cu aplicație Microsoft", 8 to "Telefon Android cu aplicație Microsoft", 9 to "Calculator Windows", 11 to "Telefon Windows", 12 to "Calculator Linux", 13 to "Dispozitiv Windows IoT", 14 to "Surface Hub", 15 to "Laptop Windows", 16 to "Tabletă Windows")
    private val switchBot = mapOf('d' to ("Senzor de contact ușă / fereastră" to "Contact Sensor"), 'h' to ("Robot de apăsat butoane" to "Bot"), 's' to ("Senzor de mișcare" to "Motion Sensor"), 'r' to ("Iluminat inteligent" to "Light Strip"), '{' to ("Motor de perdea" to "Curtain 3"), 'c' to ("Motor de perdea" to "Curtain"),
        'w' to ("Senzor temperatură și umiditate" to "Indoor/Outdoor Meter"), 'i' to ("Senzor temperatură și umiditate" to "Meter Plus"), 't' to ("Senzor temperatură și umiditate" to "Meter"), '4' to ("Senzor temperatură și umiditate" to "Meter Pro"), '5' to ("Senzor CO₂" to "Meter Pro CO2"), 'v' to ("Hub smart home" to "Hub 2"), 'g' to ("Priză inteligentă" to "Plug Mini"), 'j' to ("Priză inteligentă" to "Plug Mini"),
        'u' to ("Iluminat inteligent" to "Color Bulb"), 'e' to ("Umidificator" to "Humidifier"), 'o' to ("Încuietoare inteligentă" to "Lock"), '$' to ("Încuietoare inteligentă" to "Lock Pro"), 'x' to ("Motor de jaluzele" to "Blind Tilt"), '&' to ("Senzor de scurgeri de apă" to "Leak Detector"), 'y' to ("Tastatură de acces" to "Keypad"), 'b' to ("Telecomandă" to "Remote"))
    private val mi = mapOf("Temperature/Humidity Sensor" to "Senzor temperatură și umiditate", "Temperature/Humidity Sensor with Button" to "Senzor temperatură și umiditate", "Door/Window Sensor" to "Senzor de contact ușă / fereastră", "Motion Sensor" to "Senzor de mișcare", "Motion/Light Sensor" to "Senzor de mișcare și lumină", "Plant Sensor" to "Senzor pentru plante", "Smoke Detector" to "Detector de fum",
        "Water Leak Sensor" to "Senzor de scurgeri de apă", "Water Leak Sensor 2" to "Senzor de scurgeri de apă", "Flood Detector" to "Senzor de scurgeri de apă", "Flood and Rain Sensor" to "Senzor de apă / ploaie", "Door Lock" to "Încuietoare inteligentă", "Smart Toothbrush" to "Periuță electrică", "Body Composition Scale" to "Cântar inteligent", "Body Composition Scale 4 Pro" to "Cântar inteligent", "Smart Scale S200" to "Cântar inteligent",
        "Alarm Clock" to "Ceas cu alarmă", "3-in-1 Alarm Clock" to "Ceas cu alarmă", "Smart Kettle" to "Fierbător inteligent", "Remote Control" to "Telecomandă", "Nightlight" to "Lampă de veghe", "Human Presence Sensor" to "Senzor de prezență", "Occupancy Sensor" to "Senzor de prezență", "Button" to "Buton inteligent", "Wireless Switch" to "Buton inteligent", "CO2 Monitor Lite" to "Senzor CO₂", "Formaldehyde Sensor" to "Senzor calitate aer", "Smart Flower Pot" to "Ghiveci inteligent", "Body Thermometer" to "Termometru", "Baby Thermometer" to "Termometru", "Thermometer" to "Termometru")
    /** Company identifiers whose products belong to one family; the kind is only probable. */
    private val families = mapOf(0x0702 to "Senzor de aer Aranet", 0x0059 to "Dispozitiv IoT cu cip Nordic", 0x000d to "Dispozitiv IoT cu cip Texas Instruments", 0x0131 to "Senzor cu cip Cypress / Infineon", 0x00cd to "Dispozitiv Microchip", 0x009e to "Echipament audio Bose", 0x05a7 to "Boxă Sonos", 0x0057 to "Echipament audio Harman / JBL", 0x0087 to "Ceas / dispozitiv Garmin", 0x02e1 to "Echipament de energie Victron", 0x0499 to "Senzor de mediu Ruuvi", 0x0397 to "Hub LEGO", 0x02e5 to "Placă / dispozitiv IoT cu cip Espressif", 0x0157 to "Ceas / brățară Amazfit sau Mi Band", 0x0171 to "Dispozitiv Amazon", 0x00c4 to "Echipament LG (televizor sau audio)", 0x012d to "Echipament Sony", 0x0065 to "Imprimantă / echipament HP", 0x0075 to "Dispozitiv Samsung (telefon, televizor, ceas sau căști)")
    fun identify(s: BleSeen, names: ModelNames? = ModelNames.table): TypeHint {
        val n = s.name.lowercase(Locale.ROOT)
        s.company[0x004c]?.let(::apple)?.takeIf { it.confidence == "Ridicată" }?.let { return it }
        s.data[0xfe95]?.let { d -> if (d.size >= 5) names?.mi(u(d, 2) or (u(d, 3) shl 8))?.let { (name, model) ->
            return TypeHint(mi[name] ?: if (name.startsWith("Switch")) "Buton inteligent" else if (name.startsWith("Smart Band")) "Ceas / brățară smart" else "Dispozitiv Xiaomi: $name", "Identificator MiBeacon 0x%04X".format(u(d, 2) or (u(d, 3) shl 8)), "Ridicată", model) } }
        s.data[0xfd3d]?.let { d -> if (d.isNotEmpty()) { val c = (u(d, 0) and 127).toChar(); (switchBot[c] ?: switchBot[c.lowercaseChar()])?.let { (k, m) -> return TypeHint(k, "Tip anunțat SwitchBot", "Ridicată", "SwitchBot $m") } } }
        s.data[0xfeaa]?.let { d -> if (d.isNotEmpty() && u(d, 0) in 0x40..0x41) return TypeHint("Etichetă / dispozitiv Google Find Hub", "Cadru Find Hub", "Ridicată") }
        if (s.uuids.any { it.startsWith("6ba1b218-15a8-461f-9fa8-5dcae273eafd", true) }) return TypeHint("Nod radio Meshtastic", "Serviciu BLE Meshtastic", "Ridicată")
        val known = BleIdentity.classify(s.name, s.raw, s.services, s.company.keys, s.data[0xfcd2])
        if (known.confidence != "Ridicată") BtClassic.hint(s.deviceClass)?.let { return names?.phone(s.name)?.let { m -> it.copy(model = m) } ?: it }
        if (known.confidence != "Necunoscută") { val m = names?.phone(s.name); return if (m != null) TypeHint("Telefon / tabletă Android", "Model anunțat ${s.name}", "Medie", m) else known }
        names?.phone(s.name)?.let { return TypeHint("Telefon / tabletă Android", "Model anunțat ${s.name}", "Medie", it) }
        if (Regex("^\\[?(tv|av)\\]? ?samsung|^\\[tv\\]|bravia|^lg .*tv|\\btv\\b").containsMatchIn(n)) return TypeHint("Televizor", "Nume anunțat prin BLE")
        if (Regex("iphone").containsMatchIn(n)) return TypeHint("Telefon Apple iPhone", "Nume anunțat prin BLE")
        if (Regex("ipad").containsMatchIn(n)) return TypeHint("Tabletă Apple iPad", "Nume anunțat prin BLE")
        if (Regex("macbook|imac").containsMatchIn(n)) return TypeHint("Calculator Apple Mac", "Nume anunțat prin BLE")
        if (Regex("^(desktop|laptop)-").containsMatchIn(n)) return TypeHint("Calculator Windows", "Nume tipic Windows")
        if (Regex("jbl|soundcore|bose|wh-1000|wf-1000|tws|buds|speaker|soundbar").containsMatchIn(n)) return TypeHint("Echipament audio (căști sau boxă)", "Nume anunțat prin BLE")
        if (Regex("^gvh|^govee|^ihoment").containsMatchIn(n)) return TypeHint("Dispozitiv Govee", "Nume anunțat prin BLE")
        if (Regex("obd|elm327|vgate").containsMatchIn(n)) return TypeHint("Adaptor auto OBD", "Nume anunțat prin BLE")
        if (Regex("jk[_-]?b|bms|daly|antbms").containsMatchIn(n)) return TypeHint("Controler de baterie (BMS)", "Nume anunțat prin BLE")
        if (Regex("printer|deskjet|laserjet|epson|canon|brother").containsMatchIn(n)) return TypeHint("Imprimantă", "Nume anunțat prin BLE")
        if (s.uuids.any { it.startsWith("00000001-ba2a-46c9-ae49-01b0961f68bb", true) }) return TypeHint("Stație radio / TNC", "Serviciu KISS prin BLE, folosit de TNC-urile APRS", "Ridicată")
        BleValues.byName(s.name)?.let { return TypeHint(it, "Nume anunțat prin BLE: ${s.name}") }
        s.company[0x0006]?.let { d -> if (d.size >= 2 && u(d, 0) == 1) microsoft[u(d, 1) and 31]?.let { return TypeHint(it, "Anunț Microsoft Connected Devices", "Ridicată") }; if (d.isNotEmpty() && u(d, 0) == 3) return TypeHint("Accesoriu cu Microsoft Swift Pair", "Anunț de asociere rapidă", "Medie") }
        val byService = linkedMapOf(0xfd5a to "Etichetă Samsung SmartTag", 0xfeed to "Etichetă Tile", 0xfeec to "Etichetă Tile", 0xfd84 to "Etichetă Tile", 0xfcb2 to "Etichetă de localizare separată de proprietar", 0xfd6f to "Telefon cu notificări de expunere", 0xfffa to "Dronă (Remote ID)", 0xfe2c to "Accesoriu Google Fast Pair (căști sau boxă)", 0xfe95 to "Dispozitiv Xiaomi / Mijia", 0xfd3d to "Dispozitiv SwitchBot", 0xfef3 to "Dispozitiv Android / Google", 0xfcf1 to "Dispozitiv Android / Google", 0xfe9f to "Dispozitiv Android / Google", 0xfffd to "Cheie de securitate FIDO", 0xffe0 to "Modul serial BLE (HM-10 sau compatibil)")
        byService.entries.firstOrNull { it.key in s.services }?.let { return TypeHint(it.value, "Serviciu Bluetooth 0x%04X".format(it.key), if (it.key in setOf(0xfd5a, 0xfcb2, 0xfffa, 0xfd84, 0xfeed)) "Ridicată" else "Medie") }
        s.company[0x004c]?.let { return apple(it) ?: TypeHint("Dispozitiv Apple", "Identificator de companie Apple", "Medie") }
        if (s.uuids.any { it.startsWith("6e400001-b5a3-f393-e0a9-e50e24dcca9e", true) }) return TypeHint("Dispozitiv cu consolă serială BLE (Nordic UART)", "Serviciu Nordic UART; folosit și de nodurile MeshCore", "Medie")
        s.company.keys.firstNotNullOfOrNull { k -> families[k]?.let { TypeHint(it, "Familia producătorului din anunț", "Scăzută") } }?.let { return it }
        return known
    }
    /** Battery levels from the audio pairing message, when present. */
    fun podsBattery(d: ByteArray): String? {
        var i = 0
        while (i + 1 < d.size) { val n = u(d, i + 1); if (i + 2 + n > d.size) return null
            if (u(d, i) == 7 && n >= 6) { val b = u(d, i + 6); val c = u(d, i + 7) and 15; val out = listOf("căști" to (b and 15), "căști" to (b shr 4), "carcasă" to c).filter { it.second <= 10 }.map { "${it.first} ${it.second * 10}%" }; return out.joinToString(" • ").ifBlank { null } }
            i += 2 + n }
        return null
    }
    fun near(rssi: Int) = when { rssi >= -55 -> "foarte aproape"; rssi >= -70 -> "aproape"; rssi >= -85 -> "la distanță medie"; else -> "departe" }
}

/** Wi-Fi access point facts available without connecting. */
object WifiIdentity {
    /** Wi-Fi Protected Setup element (vendor 00:50:F2, type 4): big-endian type, length, value. */
    fun wps(element: ByteArray): Map<String, String> {
        if (element.size < 4 || element[0].toInt() != 0 || element[1].toInt() != 0x50 || (element[2].toInt() and 255) != 0xf2 || element[3].toInt() != 4) return emptyMap()
        val keys = mapOf(0x1011 to "nume", 0x1021 to "producător", 0x1023 to "model", 0x1024 to "număr"); val out = linkedMapOf<String, String>(); var i = 4
        fun w(o: Int) = ((element[o].toInt() and 255) shl 8) or (element[o + 1].toInt() and 255)
        while (i + 4 <= element.size) { val t = w(i); val n = w(i + 2); if (i + 4 + n > element.size) break
            keys[t]?.let { k -> String(element, i + 4, n, Charsets.UTF_8).filter { !it.isISOControl() }.trim().take(60).takeIf { it.isNotBlank() }?.let { out[k] = it } }; i += 4 + n }
        return out
    }
    fun product(w: Map<String, String>): String { val maker = w["producător"].orEmpty(); val model = listOf(w["model"].orEmpty(), w["număr"].orEmpty()).filter { it.isNotBlank() }.distinct().joinToString(" ")
        return if (model.startsWith(maker, true)) model else "$maker $model".trim() }
    fun security(c: String) = when { "SAE" in c && "PSK" in c -> "WPA2 / WPA3"; "SAE" in c -> "WPA3"; "EAP" in c -> "WPA Enterprise"; "RSN" in c || "WPA2" in c -> "WPA2"; "WPA" in c -> "WPA (veche)"; "WEP" in c -> "WEP (nesigură)"; "OWE" in c -> "deschisă, criptată (OWE)"; else -> "deschisă, fără parolă" }
    fun kind(ssid: String, bssid: String): String { val s = ssid.lowercase(Locale.ROOT); return when {
        Regex("iphone|androidap|galaxy|redmi|pixel|hotspot").containsMatchIn(s) -> "Hotspot de telefon (probabil)"; s.startsWith("direct-") -> "Wi-Fi Direct" + if (Regex("hp|epson|canon|brother").containsMatchIn(s)) " • imprimantă" else if ("tv" in s) " • televizor" else ""
        Regex("^shelly").containsMatchIn(s) -> "Dispozitiv Shelly neconfigurat"; Regex("^(tasmota|esp[_-]|wled|esphome)").containsMatchIn(s) -> "Dispozitiv ESP neconfigurat"; NetworkIdentity.localMac(bssid) -> "Punct de acces cu adresă locală"; else -> "Punct de acces" } }
}
