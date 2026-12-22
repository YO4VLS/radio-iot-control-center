package ro.radioiot.control

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object ScanV34Test {
    private fun hx(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    private fun i4(v: Int) = byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())
    /** Android compiles patterns with ICU, which rejects a closing brace that ends nothing; the JVM accepts it. */
    fun strayBrace(p: String): Boolean { var i = 0; var cls = false
        while (i < p.length) { when (val c = p[i]) {
            '\\' -> { if (i + 2 < p.length && p[i + 1] in "pPxN" && p[i + 2] == '{') i = p.indexOf('}', i).also { if (it < 0) return true } else i++ }
            '[' -> cls = true; ']' -> cls = false
            '{' -> if (!cls) { val m = Regex("\\{[0-9]+(?:,[0-9]*)?\\}").matchAt(p, i) ?: return true; i += m.value.length - 1 }
            '}' -> if (!cls) return true
            else -> if (c == '\u0000') return true }; i++ }
        return false }
    @JvmStatic fun main(args: Array<String>) {
        // The crash reported by the owner: every received APRS message compiled an invalid pattern on Android.
        check(strayBrace("(?:}.*)?$") && !strayBrace("(?:\\}.*)?$") && !strayBrace("\\p{M}a{1,5}[}]")); var patterns = 0
        val plain = Regex("Regex\\(\"((?:[^\"\\\\]|\\\\.)*)\""); val raw = Regex("Regex\\(\"\"\"(.*?)\"\"\"")
        File("app/src/main/java").walkTopDown().filter { it.extension == "kt" }.forEach { f -> val s = f.readText()
            val found = plain.findAll(s.replace("\"\"\"", "\u0001")).map { it.groupValues[1].replace("\\\\", "\\").replace("\\\"", "\"") } + raw.findAll(s).map { it.groupValues[1] }
            found.filter { '$' !in it.dropLast(1) }.forEach { p -> patterns++; check(!strayBrace(p)) { "${f.name}: pattern not accepted by Android: $p" } } }
        check(patterns > 150) { patterns }
        // Sweep: open, refused, and a stop request.
        ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).use { srv -> val closed = ServerSocket(0).use { it.localPort }; val seen = ArrayList<String>(); var last = 0
            val r = LanSweep.run(listOf("127.0.0.1", "127.0.0.2"), intArrayOf(srv.localPort, closed), 3400, progress = { last = it }) { ip, a -> seen += "$ip $a" }
            check(r.alive["127.0.0.1"] == LanSweep.Answer.OPEN && r.alive["127.0.0.2"] == LanSweep.Answer.REFUSED && seen.size == 2 && last == 2) { "$seen $last" }
            Thread { while (!srv.isClosed) runCatching { srv.accept().close() } }.apply { isDaemon = true }.start() // or its queue fills up
            // Both ports answer within microseconds, in any order: the open one must always win. The time limit is the one the app uses; a lost packet is sent again after 1 s.
            repeat(40) { n -> val ports = if (n % 2 == 0) intArrayOf(srv.localPort, closed) else intArrayOf(closed, srv.localPort)
                check(LanSweep.run(listOf("127.0.0.1"), ports, 3400).alive["127.0.0.1"] == LanSweep.Answer.OPEN) { "open port hidden, round $n" } }
            check(LanSweep.run(listOf("127.0.0.1"), intArrayOf(closed), 500, stop = { true }).alive.isEmpty()) }
        fun res(a: Int, b: Int, c: Int) = LanSweep.Result((1..a).associate { "a$it" to LanSweep.Answer.OPEN }, (1..b).map { "b$it" }.toSet(), (1..c).map { "c$it" }.toSet())
        check(res(5, 240, 9).silenceMeansPresent && !res(5, 0, 249).silenceMeansPresent && !res(2, 20, 232).silenceMeansPresent)
        // Quiet devices: public hello, WiZ, Tuya announcements built with the published key.
        val ip = "192.0.2.9"; check(QuietDevices.miio(ip, hx("21310020 00000000 01020304 00000010" + "00".repeat(16)))!!.manufacturer == "Xiaomi" && QuietDevices.miio(ip, ByteArray(32)) == null)
        check(QuietDevices.wiz(ip, """{"method":"getSystemConfig","result":{"mac":"001122334455","moduleName":"ESP25_SOCKET_01"}}""")!!.deviceType.contains("Priză") && QuietDevices.wiz(ip, "{}") == null)
        val key = SecretKeySpec(MessageDigest.getInstance("MD5").digest("yGAdlopoPVldABfn".toByteArray()), "AES"); val json = """{"ip":"$ip","gwId":"example0","version":"3.3"}""".toByteArray()
        val ecb = Cipher.getInstance("AES/ECB/PKCS5Padding").run { init(1, key); doFinal(json) }
        val head = i4(0x55aa) + i4(0) + i4(0x13) + i4(4 + ecb.size + 8) + i4(0) + ecb; val old = head + i4(CRC32().apply { update(head) }.value.toInt()) + i4(0xaa55)
        val t = QuietDevices.tuya(ip, old)!!; check(t.deviceType.contains("Tuya") && "3.3" in t.detail && "example0" !in t.toString()); check(QuietDevices.tuya(ip, old.copyOf(40)) == null)
        val hd = i4(0x6699) + byteArrayOf(0, 0) + i4(1) + i4(0x13) + i4(12 + json.size + 16); val iv = ByteArray(12) { it.toByte() }
        val gcm = Cipher.getInstance("AES/GCM/NoPadding").run { init(1, key, GCMParameterSpec(128, iv)); updateAAD(hd, 4, 14); doFinal(json) }; check(QuietDevices.tuya(ip, hd + iv + gcm + i4(0x9966)) != null)
        check(QuietDevices.parsePing("64 bytes from x: icmp_seq=1 ttl=128 time=3.21 ms\n64 bytes: ttl=128 time=2.10 ms")!!.let { it.ttl == 128 && it.millis == 2.1 } && QuietDevices.parsePing("100% packet loss") == null)
        // Names given by devices or by the router.
        for ((n, k) in listOf("LGwebOSTV" to "Televizor LG", "Redmi-Note-12" to "Telefon", "NPI1A2B3C.local" to "HP", "roborock-vacuum-s5" to "Aspirator", "ESP_1A2B3C.lan" to "Espressif", "PS5-123" to "PlayStation", "Chromecast-Ultra" to "Cast", "BRW001122334455" to "Brother", "deco-x20" to "punct de acces", "nas" to "NAS"))
            check(HostNames.match(n)?.kind?.contains(k) == true) { "$n: ${HostNames.match(n)?.kind}" }
        for (n in listOf("ion-pc", "server1", "", "home", "camila", "mircea", "voicebox")) check(HostNames.match(n) == null) { n }
        fun profile(reach: String, ports: List<Int>, vararg e: ServiceEvidence) = DeviceDiscovery.profile(FoundHost(ip, reach, ports), e.toList())
        check(profile("TCP refuzat", emptyList(), ServiceEvidence(ip, "DNS PTR", "Redmi-Note-12")).let { "Telefon" in it.kind && it.manufacturer == "Xiaomi" && it.confidence == "Medie" })
        check(profile("TCP refuzat", emptyList(), ServiceEvidence(ip, "Ping", "TTL 128")).confidence == "Scăzută" && profile("TCP refuzat", emptyList(), ServiceEvidence(ip, "Ping", "TTL 64")).confidence == "Necunoscută" && "Tuya" in profile(LanDiscovery.PRESENT, emptyList(), t).kind)
        check("nu răspunde" in DeviceExplain.unknown(FoundHost(ip, LanDiscovery.PRESENT, emptyList()), emptyList()) && "SSH" in DeviceExplain.unknown(FoundHost(ip, "TCP activ", listOf(22)), emptyList()))
        // BLE: published measurement layouts; the Ruuvi vector is the maker's documented example.
        val ru = BleValues.ruuvi(hx("0512FC5394C37C0004FFFC040CAC364200CDCBB8334C884F")); check(ru["Temperatură"] == "24.3 °C" && ru["Umiditate"] == "53 %" && ru["Presiune"] == "1000.4 hPa" && ru["Baterie"] == "2.98 V") { ru }
        check(BleValues.govee(hx("00 03 4B 2E 64 00")).let { it["Temperatură"] == "21.5 °C" && it["Umiditate"] == "85 %" }); check(BleValues.govee(hx("00 80 27 74 64 00"))["Temperatură"] == "-1.0 °C")
        check(BleValues.switchBot(hx("54 00 E4 05 96 32"))["Temperatură"] == "22.5 °C" && BleValues.switchBot(hx("54 00 E4 05 16 32"))["Temperatură"] == "-22.5 °C")
        check(BleValues.atc(hx("A4C138112233 00EB 2F 5A 0B54 01"))["Temperatură"] == "23.5 °C" && BleValues.atc(hx("332211 38C1A4 2E09 5C12 540B 5A 01 05"))["Umiditate"] == "47 %" && BleValues.atc(ByteArray(3)).isEmpty())
        fun ble(n: String, f: BleSeen.() -> Unit = {}) = BleAds.identify(BleSeen("C0:00:00:00:00:01").apply { name = n; f() }, null)
        for ((n, k) in listOf("UV-PRO" to "TNC", "S1a2b3c4d5e6f7a8bC" to "Tesla", "SmartSolar HQ1" to "Victron", "ATC_112233" to "temperatură", "HMSoft" to "serial", "Oral-B Toothbrush" to "Periuță")) check(k in ble(n).kind) { "$n: ${ble(n).kind}" }
        check(ble("") { uuids += "00000001-ba2a-46c9-ae49-01b0961f68bb" }.kind.contains("TNC") && ble("Bucătărie").confidence == "Necunoscută")
        // Wi-Fi conclusions.
        fun ap(s: String, f: Int, w: Int, d: Int, c: String = "[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]", b: String = s + f) = WifiAdvice.Ap(s, b, f, f, w, d, c)
        val own = ap("casa", 2437, 20, -45); val busy = listOf(own, ap("a", 2437, 20, -50), ap("b", 2437, 20, -52), ap("c", 2462, 20, -70))
        check(WifiAdvice.rank(2, busy, "casa").first().label == "1" && "canalul 1" in WifiAdvice.channelAdvice(2, busy, own) && "potrivit" in WifiAdvice.channelAdvice(2, listOf(own), own))
        check(WifiAdvice.rank(5, listOf(ap("x", 5210, 80, -40)), "").first().let { it.label == "52–64" && it.radar } && WifiAdvice.rank(5, emptyList()).first().label == "36–48" && WifiAdvice.rank(6, emptyList()).size == 6)
        check("deschisă" in WifiAdvice.risk(ap("p", 2412, 20, -50, "[ESS]"))!! && WifiAdvice.serious(ap("p", 2412, 20, -50, "[WEP][ESS]")) && WifiAdvice.risk(own) == null && !WifiAdvice.serious(ap("p", 2412, 20, -50, "[WPA2-PSK-CCMP][ESS][WPS]")))
        check(WifiAdvice.mixed(listOf(ap("caf", 2412, 20, -50, "[ESS]"), ap("caf", 5180, 80, -60))) == setOf("caf") && WifiAdvice.mixed(busy).isEmpty() && WifiAdvice.group(busy + ap("casa", 5180, 80, -40)).first().size == 2)
        check(WifiAdvice.load(hx("0700 80 0000")) == WifiAdvice.Load(7, 50) && WifiAdvice.load(hx("07")) == null && WifiAdvice.word(-50) == "Excelent" && WifiAdvice.word(-90) == "Foarte slab")
        println("Scan v0.34: PASS")
    }
}
