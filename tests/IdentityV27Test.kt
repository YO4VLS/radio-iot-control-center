package ro.radioiot.control

import java.io.File
import java.net.InetAddress
import java.net.ServerSocket

private fun hx(s: String) = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun seen(name: String = "", f: BleSeen.() -> Unit = {}) = BleSeen("02:00:00:00:00:01").apply { this.name = name; f() }

fun main() {
    // Documentation addresses and synthetic packets only.
    val names = ModelNames.read(File("app/src/main/assets/device_models.tsv.gz").inputStream()); check(names.size > 12000)
    check(names.phone("SM-S918B") == "Samsung Galaxy S23 Ultra"); check(names.phone("sm-s918b/ds") == "Samsung Galaxy S23 Ultra"); check(names.apple("iPhone14,5") == "iPhone 13"); check(names.friendly("AppleTV11,1") == "Apple TV 4K (2)"); check(names.friendly("inexistent") == null)
    // Apple Continuity.
    val pods = hx("07 19 01 0E 20 55 98 8F 01 00 00" + "00".repeat(16)); val a = BleAds.apple(pods)!!; check(a.model == "AirPods Pro" && a.kind.contains("Căști")); check(BleAds.podsBattery(pods) == "căști 80% • căști 90%")
    check(BleAds.apple(hx("12 19 10" + "00".repeat(24)))!!.kind.contains("AirTag")); check(BleAds.apple(hx("12 02 00 01"))!!.confidence == "Medie")
    check(BleAds.apple(hx("10 05 07 1C 00 00 00"))!!.reason.contains("ecran pornit")); check(BleAds.apple(hx("10 05 0A 1C 00 00 00"))!!.kind == "Apple Watch")
    check(BleAds.apple(hx("09 06 03 07 C0 00 02 05"))!!.reason.contains("192.0.2.5")); check(BleAds.apple(hx("07 19 01")) == null); check(BleAds.apple(ByteArray(0)) == null)
    // A strong message wins over a weaker one in the same packet.
    check(BleAds.apple(hx("10 05 03 1C 00 00 00 09 06 03 07 C0 00 02 05"))!!.kind.contains("AirPlay"))
    fun id(s: BleSeen) = BleAds.identify(s, names)
    check(id(seen { data[0xfe95] = hx("50 20 5B 05 01"); services += 0xfe95 }).let { it.model == "LYWSD03MMC" && it.kind.contains("temperatură") })
    check(id(seen { data[0xfd3d] = hx("54 00 64") }).model == "SwitchBot Meter"); check(id(seen { company[6] = hx("01 09 20 02") }).kind == "Calculator Windows")
    check(id(seen { services += 0xfd5a }).kind.contains("SmartTag")); check(id(seen { uuids += "6ba1b218-15a8-461f-9fa8-5dcae273eafd" }).kind.contains("Meshtastic"))
    check(id(seen("SM-S918B")).model == "Samsung Galaxy S23 Ultra"); check(id(seen()).confidence == "Necunoscută"); check(id(seen { company[0x05a7] = ByteArray(2) }).confidence == "Scăzută")
    check(id(seen("DESKTOP-ABC")).kind == "Calculator Windows")
    check(BleInfoReader.decode(0x2a19, byteArrayOf(87)) == "87%" && BleInfoReader.decode(0x2a29, "Acme\u0000".toByteArray()) == "Acme" && BleInfoReader.decode(0x2a24, ByteArray(0)) == null)
    // Wi-Fi Protected Setup: manufacturer and model.
    fun t(k: Int, v: String) = byteArrayOf((k shr 8).toByte(), k.toByte(), 0, v.length.toByte()) + v.toByteArray()
    val wps = WifiIdentity.wps(hx("00 50 F2 04") + t(0x1021, "ASUSTeK") + t(0x1023, "RT-AX58U")); check(WifiIdentity.product(wps) == "ASUSTeK RT-AX58U"); check(WifiIdentity.wps(hx("00 50 F2 01 10 21")).isEmpty()); check(WifiIdentity.wps(hx("00 50 F2 04 10 21 00 FF 41")).isEmpty())
    check(WifiIdentity.security("[WPA2-PSK-CCMP][RSN-SAE-CCMP]") == "WPA2 / WPA3" && WifiIdentity.security("[ESS]").contains("fără parolă") && WifiIdentity.security("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]") == "WPA2")
    // DNS-SD: encode a query, then parse a hand-made answer with compression and an escaped dot.
    val q = MdnsWire.query(listOf("Printer v1\\.2._ipp._tcp.local" to 33)); check(q[12].toInt() == 12 && MdnsWire.parse(q).isEmpty())
    val ip = "192.0.2.7"; val inst = "Living TV"
    val w = java.io.ByteArrayOutputStream(); fun s(v: Int) { w.write(v shr 8); w.write(v and 255) }; fun lab(vararg l: String) { l.forEach { w.write(it.length); w.write(it.toByteArray()) } }
    s(0); s(0x8400); s(0); s(4); s(0); s(0)
    lab("_googlecast", "_tcp", "local"); w.write(0); s(12); s(1); s(0); s(120); s(2 + inst.length + 1); lab(inst); s(0xc00c)
    val at = 12 + 24 + 10 // start of the instance name inside the first record
    s(0xc000 or at); s(16); s(1); s(0); s(120); val txt = listOf("fn=Sufragerie", "md=Chromecast"); s(txt.sumOf { it.length + 1 }); txt.forEach { lab(it) }
    s(0xc000 or at); s(33); s(1); s(0); s(120); s(6 + 13); s(0); s(0); s(8009); lab("tv-host", "loc"); w.write(0)
    lab("tv-host", "loc"); w.write(0); s(1); s(1); s(0); s(120); s(4); w.write(hx("C0 00 02 07"))
    val rec = MdnsWire.parse(w.toByteArray()); check(rec.size == 4) { rec }
    val ev = MdnsWire.evidence(rec.map { "192.0.2.200" to it }, setOf(ip)); check(ev.size == 1 && ev[0].ip == ip && ev[0].name == "Sufragerie" && ev[0].model == "Chromecast" && ev[0].port == 8009) { ev }
    check(MdnsWire.parse(w.toByteArray().copyOf(60)).isEmpty()); check(MdnsWire.evidence(rec.map { "192.0.2.200" to it }, setOf("192.0.2.9")).isEmpty())
    val loop = hx("0000 8400 0000 0001 0000 0000 C00C 000C 0001 00000078 0002 C00C"); check(MdnsWire.parse(loop).isEmpty())
    check(MdnsWire.macOf("fe80:0000:0000:0000:0211:22ff:fe33:4455") == "00:11:22:33:44:55"); check(MdnsWire.macOf("2001:0db8:0000:0000:0211:22ff:fe33:4455") == "")
    // Public identity documents.
    check(WebIdentity.samsungTv(ip, """{"device":{"type":"Samsung SmartTV","name":"TV","modelName":"QE55Q80"}}""")!!.model == "QE55Q80"); check(WebIdentity.samsungTv(ip, "{}") == null)
    check(WebIdentity.wled(ip, """{"brand":"WLED","name":"Lampă","ver":"0.15"}""")!!.name == "Lampă"); check(WebIdentity.hue(ip, """{"modelid":"BSB002","bridgeid":"X","name":"Hue"}""") != null && WebIdentity.hue(ip, "<html>") == null)
    check(WebIdentity.roku(ip, "<device-info><model-name>Express</model-name></device-info>")!!.model == "Express"); check(WebIdentity.cast(ip, """{"name":"X","device_info":{"model_name":"Nest Mini"}}""")!!.model == "Nest Mini")
    check(WebIdentity.signature("FRITZ!Box 7590")!!.kind.contains("Router")); check(WebIdentity.signature("Canonical notes") == null); check(WebIdentity.signature("Lampa", "", "<a>Tasmota 14.2.0 by Theo</a>")!!.product == "Tasmota")
    check(WebIdentity.certificate(ip, 443, "CN=synology.example,O=\"Synology, Inc.\"")!!.detail.contains("Synology, Inc."))
    // The profile turns these into a readable device.
    ModelNames.table = names
    val phone = DeviceDiscovery.profile(FoundHost(ip, "TCP activ", listOf(62078)), listOf(ServiceEvidence(ip, "mDNS", "Telefon", "_device-info._tcp.", model = "iPhone14,5"))); check(phone.model == "iPhone 13 (iPhone14,5)" && phone.kind.contains("iPhone") && phone.manufacturer == "Apple") { phone }
    val tv = DeviceDiscovery.profile(FoundHost(ip, "TCP activ", listOf(8001)), listOf(WebIdentity.samsungTv(ip, """{"device":{"type":"Samsung SmartTV","name":"TV","modelName":"QE55Q80"}}""")!!)); check(tv.kind == "Televizor Samsung" && tv.confidence == "Ridicată")
    val router = DeviceDiscovery.profile(FoundHost(ip, "TCP activ", listOf(80)), listOf(ServiceEvidence(ip, "HTTP", "FRITZ!Box", "HTTP 200"))); check(router.kind.contains("Router") && router.model.contains("FRITZ"))
    check(DeviceDiscovery.profile(FoundHost(ip, "reachability", emptyList()), emptyList()).confidence == "Necunoscută"); ModelNames.table = null
    // Parallel probe: open, refused and closed ports on this computer.
    ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")).use { srv -> val closed = ServerSocket(0).use { it.localPort }; val r = LanDiscovery.probe("127.0.0.1", intArrayOf(closed, srv.localPort), 400)!!; check(r.ports == listOf(srv.localPort)) }
    println("Identity v0.27: PASS")
}
