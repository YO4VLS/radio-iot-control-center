package ro.radioiot.control

import org.json.JSONObject
import java.net.*
import java.security.cert.X509Certificate
import javax.net.ssl.*

/** Public identity pages that manufacturers serve without login. GET only; no control endpoint is called. */
object WebIdentity {
    /** Product names in page titles or server headers. */
    private val signatures = listOf(
        Triple("fritz!box", "Router / gateway", "AVM FRITZ!Box"), Triple("openwrt", "Router / gateway", "OpenWrt"), Triple("dd-wrt", "Router / gateway", "DD-WRT"), Triple("routeros", "Router / gateway", "MikroTik RouterOS"), Triple("pfsense", "Router / firewall", "pfSense"), Triple("opnsense", "Router / firewall", "OPNsense"), Triple("asus wireless router", "Router / gateway", "ASUS"), Triple("netgear", "Router / echipament de rețea", "NETGEAR"),
        Triple("tl-wr", "Router / gateway", "TP-Link"), Triple("tl-sg", "Switch de rețea", "TP-Link"), Triple("archer", "Router / gateway", "TP-Link Archer"), Triple("mercusys", "Router / gateway", "MERCUSYS"), Triple("tenda", "Router / gateway", "Tenda"), Triple("huawei", "Router / echipament Huawei", "Huawei"), Triple("zte", "Router / echipament ZTE", "ZTE"), Triple("zyxel", "Router / echipament de rețea", "Zyxel"), Triple("edgerouter", "Router / gateway", "Ubiquiti EdgeRouter"), Triple("airos", "Echipament radio Wi-Fi", "Ubiquiti airOS"),
        Triple("truenas", "NAS / stocare", "TrueNAS"), Triple("openmediavault", "NAS / stocare", "openmediavault"), Triple("unraid", "NAS / stocare", "Unraid"), Triple("nextcloud", "Server de fișiere", "Nextcloud"), Triple("portainer", "Server cu containere", "Portainer"), Triple("proxmox", "Server de virtualizare", "Proxmox VE"), Triple("cockpit", "Server Linux", "Cockpit"), Triple("esxi", "Server de virtualizare", "VMware ESXi"),
        Triple("zigbee2mqtt", "Gateway Zigbee", "Zigbee2MQTT"), Triple("esphome", "Dispozitiv ESPHome", "ESPHome"), Triple("tasmota", "Dispozitiv IoT Tasmota", "Tasmota"), Triple("esp easy", "Dispozitiv IoT ESP Easy", "ESP Easy"), Triple("domoticz", "Server smart home", "Domoticz"), Triple("homebridge", "Server smart home", "Homebridge"), Triple("openhab", "Server smart home", "openHAB"),
        Triple("plex", "Server multimedia", "Plex"), Triple("emby", "Server multimedia", "Emby"), Triple("kodi", "Player multimedia", "Kodi"), Triple("volumio", "Player audio", "Volumio"), Triple("moode", "Player audio", "moOde"), Triple("blue iris", "Server NVR", "Blue Iris"), Triple("reolink", "Cameră / NVR", "Reolink"), Triple("hikvision", "Cameră / NVR", "Hikvision"), Triple("dahua", "Cameră / NVR", "Dahua"), Triple("ip camera", "Cameră IP", ""), Triple("network camera", "Cameră IP", ""),
        Triple("laserjet", "Imprimantă", "HP LaserJet"), Triple("officejet", "Imprimantă", "HP OfficeJet"), Triple("deskjet", "Imprimantă", "HP DeskJet"), Triple("brother", "Imprimantă", "Brother"), Triple("epson", "Imprimantă", "Epson"), Triple("canon", "Imprimantă", "Canon"), Triple("kyocera", "Imprimantă", "Kyocera"), Triple("klipper", "Imprimantă 3D", "Klipper"), Triple("mainsail", "Imprimantă 3D", "Mainsail"), Triple("fluidd", "Imprimantă 3D", "Fluidd"),
        Triple("solaredge", "Invertor fotovoltaic", "SolarEdge"), Triple("fronius", "Invertor fotovoltaic", "Fronius"), Triple("solax", "Invertor fotovoltaic", "SolaX"), Triple("victron", "Echipament de energie", "Victron"), Triple("wsjt", "Calculator cu aplicații radio", "WSJT-X"), Triple("openwebrx", "Receptor SDR", "OpenWebRX"), Triple("kiwisdr", "Receptor SDR", "KiwiSDR"))
    data class Match(val kind: String, val product: String)
    fun signature(title: String, server: String = "", html: String = ""): Match? {
        val t = title.lowercase(java.util.Locale.ROOT); val s = server.lowercase(java.util.Locale.ROOT)
        fun has(text: String, k: String) = Regex("(?<![a-z0-9])" + Regex.escape(k) + (if (k.endsWith("wr") || k.endsWith("sg")) "" else "(?![a-z])")).containsMatchIn(text)
        signatures.firstOrNull { has(t, it.first) || has(s, it.first) }?.let { return Match(it.second, it.third) }
        // Tasmota's title is the device name; its footer names the firmware.
        if (Regex("Tasmota [0-9.]+[^<]{0,40}(?:by|</a>)", RegexOption.IGNORE_CASE).containsMatchIn(html)) return Match("Dispozitiv IoT Tasmota", "Tasmota")
        if ("/doc/page/login.asp" in html) return Match("Cameră / NVR", "Hikvision")
        return null
    }
    private fun get(ip: String, port: Int, path: String): String? = runCatching {
        val c = URL("http://$ip:$port$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try { c.connectTimeout = 900; c.readTimeout = 1200; c.instanceFollowRedirects = false; if (c.responseCode != 200) return null
            c.inputStream.use { i -> val o = java.io.ByteArrayOutputStream(); val b = ByteArray(4096); while (o.size() < 32768) { val n = i.read(b); if (n < 0) break; o.write(b, 0, n) }; o.toString("UTF-8") } } finally { c.disconnect() }
    }.getOrNull()
    private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k, "").trim().take(120)
    fun samsungTv(ip: String, raw: String): ServiceEvidence? = runCatching { val d = JSONObject(raw).getJSONObject("device"); val model = d.s("modelName"); require(model.isNotBlank() && d.s("type").contains("Samsung", true))
        ServiceEvidence(ip, "Identitate web", d.s("name"), "Televizor", 8001, "", "Samsung", model, "Televizor Samsung", mac = NetworkIdentity.mac(d.s("wifiMac")).orEmpty()) }.getOrNull()
    fun cast(ip: String, raw: String): ServiceEvidence? = runCatching { val j = JSONObject(raw); val d = j.optJSONObject("device_info"); val model = d?.s("model_name").orEmpty(); val name = j.s("name").ifBlank { d?.s("name").orEmpty() }; require(name.isNotBlank() && (j.has("cast_build_revision") || model.isNotBlank()))
        ServiceEvidence(ip, "Identitate web", name, "Google Cast", 8008, "", d?.s("manufacturer").orEmpty(), model, "Dispozitiv Google Cast", mac = NetworkIdentity.mac(j.s("mac_address")).orEmpty()) }.getOrNull()
    fun hue(ip: String, raw: String): ServiceEvidence? = runCatching { val j = JSONObject(raw); require(j.s("modelid").startsWith("BSB") && j.s("bridgeid").isNotBlank())
        ServiceEvidence(ip, "Identitate web", j.s("name"), "Philips Hue", 80, "", "Philips Hue", j.s("modelid"), "Hub de iluminat Philips Hue", mac = NetworkIdentity.mac(j.s("mac")).orEmpty()) }.getOrNull()
    fun wled(ip: String, raw: String): ServiceEvidence? = runCatching { val j = JSONObject(raw); require(j.s("brand") == "WLED")
        ServiceEvidence(ip, "Identitate web", j.s("name"), "WLED " + j.s("ver"), 80, "", "WLED", "WLED " + j.s("ver"), "Iluminat inteligent", mac = NetworkIdentity.mac(j.s("mac")).orEmpty()) }.getOrNull()
    fun roku(ip: String, raw: String): ServiceEvidence? {
        fun t(k: String): String = Regex("<" + k + ">([^<]{1,100})</" + k + ">").find(raw)?.groupValues?.get(1)?.trim().orEmpty()
        return if ("<device-info>" !in raw || t("model-name").isBlank()) null else ServiceEvidence(ip, "Identitate web", t("friendly-device-name"), "Roku", 8060, "", t("vendor-name"), t("model-name"), "Player / televizor Roku")
    }
    fun read(ip: String, ports: Collection<Int>): List<ServiceEvidence> { val out = ArrayList<ServiceEvidence>()
        if (8001 in ports) get(ip, 8001, "/api/v2/")?.let { samsungTv(ip, it) }?.let { out += it }
        if (8008 in ports) get(ip, 8008, "/setup/eureka_info")?.let { cast(ip, it) }?.let { out += it }
        if (8060 in ports) get(ip, 8060, "/query/device-info")?.let { roku(ip, it) }?.let { out += it }
        if (1400 in ports) DeviceDiscovery.description(ServiceEvidence(ip, "SSDP", "Sonos", url = "http://$ip:1400/xml/device_description.xml"))?.let { out += it }
        if (80 in ports && out.isEmpty()) { (get(ip, 80, "/json/info")?.let { wled(ip, it) } ?: get(ip, 80, "/api/config")?.let { hue(ip, it) })?.let { out += it } }
        return out }
    fun certificate(ip: String, port: Int, subject: String): ServiceEvidence? {
        fun f(k: String) = Regex("(?:^|,)\\s*$k=(\"[^\"]*\"|[^,]*)", RegexOption.IGNORE_CASE).find(subject)?.groupValues?.get(1)?.trim('"', ' ')?.take(100).orEmpty()
        val cn = f("CN"); val o = f("O"); if (cn.isBlank() && o.isBlank()) return null
        val m = signature("$cn $o"); return ServiceEvidence(ip, "Certificat TLS", cn.ifBlank { o }, listOf(o, f("OU")).filter { it.isNotBlank() }.joinToString(" • "), port, deviceType = m?.kind.orEmpty(), model = m?.product.orEmpty())
    }
    /** Reads only the certificate offered in the handshake; no request or data follows, so an untrusted issuer is harmless here. */
    @Suppress("CustomX509TrustManager", "TrustAllX509TrustManager")
    fun tls(ip: String, port: Int): ServiceEvidence? {
        var subject = ""
        val trust = object : X509TrustManager { override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = throw java.security.cert.CertificateException(); override fun checkServerTrusted(c: Array<X509Certificate>, a: String) { subject = c.firstOrNull()?.subjectX500Principal?.name.orEmpty(); throw java.security.cert.CertificateException("read only") }; override fun getAcceptedIssuers() = arrayOf<X509Certificate>() }
        runCatching { val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trust), null) }
            Socket().use { raw -> raw.connect(InetSocketAddress(ip, port), 900); raw.soTimeout = 1500; (ctx.socketFactory.createSocket(raw, ip, port, true) as SSLSocket).use { it.startHandshake() } } }
        return if (subject.isBlank()) null else certificate(ip, port, subject)
    }
}
