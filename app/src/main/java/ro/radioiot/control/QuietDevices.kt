package ro.radioiot.control

import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Questions asked directly to one address. Many routers do not pass multicast between Wi-Fi clients, so group questions stay unanswered. */
object QuietDevices {
    // Public hello of the Xiaomi miIO protocol (python-miio): 32 bytes, no command and no token.
    private val hello = ByteArray(32) { 0xff.toByte() }.also { it[0] = 0x21; it[1] = 0x31; it[2] = 0; it[3] = 0x20 }
    fun miio(ip: String, b: ByteArray): ServiceEvidence? {
        if (b.size != 32 || b[0].toInt() != 0x21 || b[1].toInt() != 0x31 || b[2].toInt() != 0 || b[3].toInt() != 0x20) return null
        return ServiceEvidence(ip, "Xiaomi miIO", "Xiaomi / Mijia", "Răspuns la salutul public miIO", 54321, manufacturer = "Xiaomi", deviceType = "Dispozitiv Xiaomi / Mijia")
    }
    /** WiZ lamps and plugs describe their module in the read-only configuration answer. */
    fun wiz(ip: String, raw: String): ServiceEvidence? = runCatching {
        val r = JSONObject(raw).getJSONObject("result"); val module = r.optString("moduleName", "").take(60); require(module.isNotBlank() || r.optString("mac").length == 12)
        val kind = if ("SOCKET" in module) "Priză inteligentă" else if ("FANDIM" in module) "Ventilator inteligent" else "Iluminat inteligent"
        ServiceEvidence(ip, "WiZ", "WiZ", module, 38899, manufacturer = "WiZ (Philips)", model = module, deviceType = kind, mac = NetworkIdentity.mac(r.optString("mac")).orEmpty())
    }.getOrNull()
    fun ask(ip: String, millis: Int = 900): List<ServiceEvidence> {
        val out = LinkedHashSet<ServiceEvidence>(); val records = LinkedHashSet<Pair<String, MdnsWire.Record>>(); val asked = HashSet<String>(); val only = setOf(ip)
        runCatching { DatagramSocket().use { s ->
            s.soTimeout = 120; val to = InetAddress.getByName(ip)
            fun send(b: ByteArray, port: Int) { runCatching { s.send(DatagramPacket(b, b.size, to, port)) } }
            fun questions() { send(MdnsWire.query(listOf(MdnsWire.ANY to 12, ip.split('.').reversed().joinToString(".") + ".in-addr.arpa" to 12)), 5353); send(MdnsWire.query(MdnsWire.common.take(12).map { "$it.local" to 12 }), 5353) }
            questions(); send("M-SEARCH * HTTP/1.1\r\nHOST: $ip:1900\r\nMAN: \"ssdp:discover\"\r\nST: ssdp:all\r\n\r\n".toByteArray(), 1900)
            send(hello, 54321); send("{\"method\":\"getSystemConfig\",\"params\":{}}".toByteArray(), 38899)
            val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis.toLong()); var again = false
            while (System.nanoTime() < end && !Thread.currentThread().isInterrupted) {
                if (!again && end - System.nanoTime() < TimeUnit.MILLISECONDS.toNanos(millis / 2L)) { again = true; if (records.isEmpty()) questions() }
                val p = DatagramPacket(ByteArray(9000), 9000); try { s.receive(p) } catch (_: SocketTimeoutException) { continue } catch (_: java.io.IOException) { continue }
                if (p.address.hostAddress != ip) continue; val b = p.data.copyOf(p.length)
                when (p.port) {
                    5353 -> { val fresh = MdnsWire.parse(b).map { ip to it }.filter { records.size < 400 && records.add(it) }
                        val next = fresh.filter { it.second.type == 12 && !it.second.name.endsWith(".in-addr.arpa", true) && asked.add(it.second.target) }.flatMap { (_, r) -> if (r.name.equals(MdnsWire.ANY, true)) listOf(r.target to 12) else listOf(r.target to 33, r.target to 16) }
                        next.take(60).chunked(12).forEach { send(MdnsWire.query(it), 5353) } }
                    54321 -> miio(ip, b)?.let { out += it }
                    38899 -> wiz(ip, String(b, Charsets.UTF_8))?.let { out += it }
                    else -> { val t = String(b, Charsets.UTF_8); if (t.startsWith("HTTP/")) DeviceDiscovery.ssdp(ip, t)?.let { if (out.size < 40) out += it } }
                }
            }
        } }
        out += MdnsWire.evidence(records, only); return out.toList()
    }

    // The announcement key is the same for every Tuya device and is published by tinytuya; it opens only the periodic presence broadcast.
    private val tuyaKey by lazy { SecretKeySpec(MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".toByteArray()), "AES") }
    private fun word(b: ByteArray, i: Int) = (0..3).fold(0) { a, k -> (a shl 8) or (b[i + k].toInt() and 255) }
    fun tuya(from: String, b: ByteArray): ServiceEvidence? = runCatching {
        fun ecb(d: ByteArray) = Cipher.getInstance("AES/ECB/PKCS5Padding").run { init(Cipher.DECRYPT_MODE, tuyaKey); doFinal(d) }
        val plain: ByteArray = when {
            b.size in 29..2048 && word(b, 0) == 0x55aa -> { val end = 16 + word(b, 12); require(end in 28..b.size); val d = b.copyOfRange(20, end - 8); if (d.isNotEmpty() && d[0] == '{'.code.toByte()) d else ecb(d) }
            b.size in 51..2048 && word(b, 0) == 0x6699 -> { val end = 18 + word(b, 14); require(end in 46..b.size)
                Cipher.getInstance("AES/GCM/NoPadding").run { init(Cipher.DECRYPT_MODE, tuyaKey, GCMParameterSpec(128, b, 18, 12)); updateAAD(b, 4, 14); doFinal(b, 30, end - 30) } }
            else -> return null
        }
        val s = String(plain, Charsets.UTF_8); val j = JSONObject(s.substring(s.indexOf('{'), s.lastIndexOf('}') + 1)); require(j.optString("gwId").isNotBlank() && j.optString("from") != "app")
        // The device id is deliberately not kept: it is needed for control, not for recognition.
        ServiceEvidence(j.optString("ip", from).takeIf { it == from } ?: from, "Tuya", "Tuya / Smart Life", "Anunț periodic Tuya • protocol ${j.optString("version", "?").take(6)}", 6668, manufacturer = "Tuya", deviceType = "Dispozitiv IoT Tuya / Smart Life")
    }.getOrNull()
    /** Tuya devices announce themselves every few seconds; this only listens. */
    fun listenTuya(allowed: Set<String>, millis: Long, emit: (ServiceEvidence) -> Unit) {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis); val seen = HashSet<String>()
        val sockets = listOf(6666, 6667).mapNotNull { port -> runCatching { DatagramSocket(null).apply { reuseAddress = true; soTimeout = 200; bind(InetSocketAddress(port)) } }.getOrNull() }
        try { while (sockets.isNotEmpty() && System.nanoTime() < end && !Thread.currentThread().isInterrupted) for (s in sockets) {
            val p = DatagramPacket(ByteArray(2048), 2048); try { s.receive(p) } catch (_: java.io.IOException) { continue }
            val ip = p.address.hostAddress ?: continue; if (ip in allowed && ip !in seen) tuya(ip, p.data.copyOf(p.length))?.let { seen += ip; emit(it) }
        } } finally { sockets.forEach { it.close() } }
    }

    data class Ping(val ttl: Int, val millis: Double)
    fun parsePing(text: String): Ping? { val ttl = Regex("ttl=(\\d{1,3})").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        return Ping(ttl, Regex("time[=<]([0-9.]{1,8})").findAll(text).mapNotNull { it.groupValues[1].toDoubleOrNull() }.minOrNull() ?: return null) }
    fun ping(ip: String): ServiceEvidence? = runCatching {
        require(LanDiscovery.ipValue(ip) != null)
        val p = ProcessBuilder("/system/bin/ping", "-c", "2", "-i", "0.2", "-W", "1", ip).redirectErrorStream(true).start()
        try { if (!p.waitFor(2500, TimeUnit.MILLISECONDS)) return null; parsePing(p.inputStream.bufferedReader().readText().take(2000)) } finally { p.destroy() }
    }.getOrNull()?.let { ServiceEvidence(ip, "Ping", "TTL ${it.ttl}", String.format(java.util.Locale.US, "%.1f ms", it.millis)) }
}

/** Product families recognised from the name a device gives itself or gives to the router. */
object HostNames {
    data class Match(val kind: String, val maker: String, val score: Int)
    private class Rule(pattern: String, val kind: String, val maker: String = "", val score: Int = 84) { val rx = Regex(pattern) }
    private val rules = listOf(
        Rule("^(?:redmi|poco|mi[-_ ]?(?:[0-9]{1,2}|note|max|mix)|xiaomi[-_ ]?[0-9]{2}).*", "Telefon Android (probabil)", "Xiaomi"),
        Rule("^huawei[-_ ](?:p|mate|nova|y)[-_ ]?[0-9a-z].*|^honor[-_ ].*", "Telefon Android (probabil)", "Huawei / Honor"),
        Rule("^(?:oppo|realme|vivo|oneplus|nothing[-_ ]phone|motorola|moto[-_ ]|nokia|fairphone|sony[-_ ]xperia|xperia).*", "Telefon Android (probabil)"),
        Rule("^(?:galaxy[-_ ]tab|lenovo[-_ ]tab|mediapad|matepad|kindle|amazon-.*fire).*", "Tabletă (probabil)"),
        Rule("^(?:galaxy[-_ ]watch|apple[-_ ]?watch|.*[-_ ]watch)$", "Ceas inteligent (probabil)"),
        Rule("^(?:chromecast|google[-_ ]?tv).*", "Dispozitiv Google Cast", "Google", 88), Rule("^(?:google[-_ ])?(?:nest|home)[-_ ](?:mini|hub|audio|max).*|^google-home.*", "Boxă / ecran inteligent Google", "Google", 88),
        Rule("^(?:lgwebostv|lg[-_ ]?webos|\\[lg\\]).*", "Televizor LG", "LG", 92), Rule("^(?:bravia|sony[-_ ]?tv).*", "Televizor Sony", "Sony", 90), Rule("^(?:samsung[-_ ]?tv|\\[tv\\]|tizen).*", "Televizor Samsung", "Samsung", 90),
        Rule("^(?:philips[-_ ]?tv|hisense|tcl[-_ ]|vidaa|panasonic[-_ ]?tv|smart[-_ ]?tv|android[-_ ]?tv).*", "Televizor (probabil)"), Rule("^(?:apple[-_ ]?tv).*", "Apple TV", "Apple", 90), Rule("^roku.*", "Player / televizor Roku", "Roku", 88),
        Rule("^(?:playstation|ps[345])(?:[-_ ].*)?$", "Consolă PlayStation", "Sony", 90), Rule("^xbox.*", "Consolă Xbox", "Microsoft", 90), Rule("^nintendo.*", "Consolă Nintendo", "Nintendo", 88), Rule("^steamdeck.*", "Consolă Steam Deck", "Valve", 88),
        Rule("^(?:npi|hp)[0-9a-f]{6}$|^hp[-_ ]?(?:laserjet|officejet|deskjet|envy).*", "Imprimantă HP", "HP", 90), Rule("^br[wn][0-9a-f]{12}$", "Imprimantă Brother", "Brother", 92), Rule("^epson[0-9a-f]{6}.*", "Imprimantă Epson", "Epson", 92),
        Rule("^(?:canon|kmbt|ricoh|kyocera|xerox|lexmark).*", "Imprimantă (probabil)"),
        Rule("^roborock.*", "Aspirator robot", "Roborock", 92), Rule("^(?:irobot|roomba|braava).*", "Aspirator robot", "iRobot", 92), Rule("^(?:dreame|ecovacs|deebot|neato|viomi[-_]vacuum|rockrobo).*", "Aspirator robot", "", 90),
        Rule("^tasmota.*", "Dispozitiv IoT Tasmota", "", 90), Rule("^esphome.*", "Dispozitiv ESPHome", "", 88), Rule("^sonoff.*", "Releu / priză Sonoff", "Sonoff", 88), Rule("^wled.*", "Iluminat inteligent (WLED)", "", 90),
        Rule("^(?:esp[-_](?:[0-9a-f]{6}|[0-9a-f]{12})|esp32.*|esp8266.*|espressif)$", "Placă / dispozitiv IoT cu cip Espressif", "Espressif", 82), Rule("^wlan0$", "Dispozitiv IoT (nume implicit de modul Wi-Fi)", "", 60),
        Rule("^tuya.*|^smart[-_ ]?life.*", "Dispozitiv IoT Tuya / Smart Life", "Tuya", 88), Rule("^yeelink.*|^yeelight.*", "Iluminat inteligent Yeelight", "Yeelight", 90), Rule("^wiz[-_].*", "Iluminat inteligent WiZ", "WiZ", 90), Rule("^(?:lumi|zhimi|chuangmi|xiaomi|mijia|viomi|midea-xiaomi)[-._].*", "Dispozitiv Xiaomi / Mijia", "Xiaomi", 86),
        Rule("^(?:midea|net_ac|gree|daikin.*|mitsubishi.*|ac[-_ ]?wifi).*", "Aer condiționat (probabil)"), Rule("^(?:dyson|philips[-_ ]?air|levoit).*", "Purificator / ventilator (probabil)"), Rule("^(?:netatmo|tado|nest-therm|ecobee|bosch[-_ ]?rrc).*", "Termostat / stație meteo (probabil)"),
        Rule("^(?:bosch|siemens|miele|electrolux|whirlpool|haier|candy|beko)[-_ ].*", "Electrocasnic conectat (probabil)"), Rule("^lg[-_].*(?:wash|dry|fridge|refrig|oven).*", "Electrocasnic LG", "LG", 86),
        Rule("^(?:hikvision|dahua|reolink|ezviz|imou|foscam|amcrest|ipcam|ipc[-_ ]?|cam[-_ 0-9]|camera).*", "Cameră IP / NVR (probabil)"), Rule("^ring[-_].*", "Sonerie / cameră Ring", "Ring", 86), Rule("^(?:eufy|homebase).*", "Cameră / hub Eufy", "Eufy", 86),
        Rule("^(?:sonos|sonoszp).*", "Boxă Sonos", "Sonos", 92), Rule("^(?:echo|amazon)[-_].*", "Boxă Amazon Echo (probabil)", "Amazon", 82), Rule("^(?:denon|marantz|yamaha|onkyo|bose|soundbar|soundtouch|harman|jbl).*", "Echipament audio (probabil)"),
        Rule("^(?:diskstation|synology|ds[0-9]{3}).*", "NAS / stocare Synology", "Synology", 88), Rule("^(?:qnap|ts-[0-9]{3}|nas[0-9a-f]{6}).*", "NAS / stocare QNAP", "QNAP", 86), Rule("^(?:truenas|freenas|unraid|openmediavault|nas)(?:[-_.].*)?$", "NAS / stocare"),
        Rule("^homeassistant.*", "Home Assistant", "", 90), Rule("^(?:retropie|libreelec|osmc|kodi|volumio|moode|octopi|mainsail|fluidd).*", "Mini-computer cu aplicație dedicată"), Rule("^(?:proxmox|pve[0-9]*|esxi)(?:[-_.].*)?$", "Server de virtualizare", "", 86),
        Rule("^(?:deco|archer|tl-|mercusys|mr[0-9]{2}|re[0-9]{3}|fritz|openwrt|mikrotik|unifi|uap|eero|orbi|velop|linksys|dlink|dir-|tenda|zyxel|huawei-(?:ax|ws)|rt-a).*", "Router / punct de acces / repetor (probabil)", "", 82),
        Rule("^(?:solaredge|fronius|growatt|deye|huawei[-_ ]?sun|goodwe|victron|venus).*", "Invertor / echipament de energie (probabil)"), Rule("^(?:airsense|awair|aranet|purpleair|ecowitt|gw[12][0-9]{3}|wh2[0-9]{3}).*", "Stație meteo / senzor de aer (probabil)"),
        Rule("^(?:tesla[-_ ]?(?:wall|powerwall)|wallbox|go-?echarger|openevse|easee).*", "Stație de încărcare auto (probabil)"), Rule("^(?:hue|philips-hue).*", "Hub de iluminat Philips Hue", "Philips Hue", 90), Rule("^tapo[-_].*|^(?:p1[01]0|c[12][0-9]{2}|h[12]00)[-_].*", "Dispozitiv TP-Link Tapo", "TP-Link (Tapo)", 82))
    fun match(name: String): Match? { val n = name.trim().lowercase(java.util.Locale.ROOT).trimEnd('.').replace(Regex("\\.(?:local|lan|home|localdomain|fritz\\.box|home\\.arpa)$"), ""); if (n.length !in 2..80) return null
        return rules.firstOrNull { it.rx.matches(n) }?.let { Match(it.kind, it.maker, it.score) } }
}

/** Plain-language account of a device that does not say what it is. */
object DeviceExplain {
    fun unknown(host: FoundHost, ev: List<ServiceEvidence>): String {
        val seen = when { host.reachability == LanDiscovery.PRESENT -> "Este conectat, dar nu răspunde la nicio întrebare."; host.ports.isEmpty() -> "Răspunde în rețea, dar nu oferă niciun serviciu cunoscut."; else -> "Răspunde și oferă: " + host.ports.take(6).joinToString { DeviceDiscovery.portNames[it] ?: "port $it" } + "." }
        val usual = if (host.ports.isEmpty()) " Așa se comportă de obicei telefoanele cu ecranul stins, tabletele și senzorii pe baterie." else ""
        val name = if (ev.none { it.source in setOf("mDNS", "NetBIOS", "DNS PTR") }) " Nu își anunță numele, iar Android nu lasă aplicațiile să vadă adresa MAC a altor dispozitive." else ""
        return "$seen$usual$name Compară adresa cu lista de clienți din router, apoi dă-i un nume."
    }
}
