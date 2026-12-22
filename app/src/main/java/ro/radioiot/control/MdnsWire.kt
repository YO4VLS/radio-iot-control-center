package ro.radioiot.control

import java.io.ByteArrayOutputStream
import java.net.*
import java.util.Locale

/** Own DNS-SD exchange. Android resolves only the service types it is told about; this asks the network which types exist. */
object MdnsWire {
    const val ANY = "_services._dns-sd._udp.local"
    data class Record(val name: String, val type: Int, val target: String = "", val port: Int = 0, val txt: Map<String, String> = emptyMap(), val address: String = "")
    val common = listOf("_device-info._tcp", "_companion-link._tcp", "_airplay._tcp", "_raop._tcp", "_googlecast._tcp", "_androidtvremote2._tcp", "_spotify-connect._tcp", "_sonos._tcp", "_hue._tcp", "_amzn-wplay._tcp", "_ipp._tcp", "_printer._tcp", "_pdl-datastream._tcp", "_scanner._tcp", "_uscan._tcp", "_workstation._tcp", "_smb._tcp", "_afpovertcp._tcp", "_nfs._tcp", "_sftp-ssh._tcp", "_ssh._tcp", "_http._tcp", "_https._tcp",
        "_hap._tcp", "_matter._tcp", "_matterc._udp", "_meshcop._udp", "_trel._udp", "_shelly._tcp", "_esphomelib._tcp", "_home-assistant._tcp", "_mqtt._tcp", "_wled._tcp", "_ewelink._tcp", "_miio._udp", "_axis-video._tcp", "_rtsp._tcp", "_nvstream._tcp", "_plexmediasvr._tcp", "_octoprint._tcp", "_daap._tcp", "_kiwisdr._tcp", "_adb-tls-connect._tcp", "_apple-mobdev2._tcp", "_rdlink._tcp", "_teamviewer._tcp", "_bmw-ncm._tcp", "_dosvc._tcp", "_elg._tcp", "_soundtouch._tcp", "_heos-audio._tcp", "_yandexio._tcp", "_viziocast._tcp")
    fun query(names: List<Pair<String, Int>>): ByteArray {
        val o = ByteArrayOutputStream(); fun w(v: Int) { o.write(v shr 8 and 255); o.write(v and 255) }
        w(0); w(0); w(names.size); w(0); w(0); w(0)
        // The top class bit asks for a unicast answer (RFC 6762, 5.4).
        for ((n, t) in names) { labels(n).forEach { l -> val b = l.toByteArray(Charsets.UTF_8); require(b.size in 1..63); o.write(b.size); o.write(b) }; o.write(0); w(t); w(0x8001) }
        return o.toByteArray()
    }
    /** Instance names may contain dots; the parser escapes them as "\.". */
    private fun labels(n: String): List<String> { val out = ArrayList<String>(); val b = StringBuilder(); var i = 0
        while (i < n.length) { val c = n[i]; if (c == '\\' && i + 1 < n.length) { b.append(n[i + 1]); i += 2; continue }; if (c == '.') { out += b.toString(); b.clear() } else b.append(c); i++ }
        if (b.isNotEmpty()) out += b.toString(); return out }
    fun plain(n: String) = n.replace("\\.", ".").replace("\\\\", "\\")
    private fun name(b: ByteArray, start: Int): Pair<String, Int> {
        var p = start; var end = -1; var hops = 0; var total = 0; val out = ArrayList<String>()
        while (true) { require(p in b.indices); val n = b[p].toInt() and 255
            if (n == 0) { if (end < 0) end = p + 1; return out.joinToString(".") to end }
            if (n and 0xc0 == 0xc0) { require(p + 1 < b.size && ++hops < 64); if (end < 0) end = p + 2; p = ((n and 63) shl 8) or (b[p + 1].toInt() and 255); continue }
            require(n < 64 && p + 1 + n <= b.size); total += n + 1; require(total <= 255); out += String(b, p + 1, n, Charsets.UTF_8).filter { !it.isISOControl() }.replace("\\", "\\\\").replace(".", "\\."); p += n + 1 }
    }
    fun parse(b: ByteArray): List<Record> = runCatching {
        fun w(i: Int): Int { require(i + 2 <= b.size); return ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255) }
        require(b.size >= 12 && w(2) and 0x8000 != 0); var p = 12; repeat(w(4).also { require(it <= 64) }) { p = name(b, p).second + 4 }
        val out = ArrayList<Record>(); val count = w(6) + w(8) + w(10); require(count <= 400)
        for (k in 0 until count) { val (n, q) = name(b, p); val type = w(q); val len = w(q + 8); val d = q + 10; require(d + len <= b.size)
            when (type) {
                1 -> if (len == 4) out += Record(n, 1, address = (0..3).joinToString(".") { (b[d + it].toInt() and 255).toString() })
                12 -> out += Record(n, 12, name(b, d).first)
                16 -> { val m = linkedMapOf<String, String>(); var i = d; while (i < d + len) { val l = b[i].toInt() and 255; if (l == 0 || i + 1 + l > d + len) break; val s = String(b, i + 1, l, Charsets.UTF_8).filter { !it.isISOControl() }; if (m.size < 24) m.putIfAbsent(s.substringBefore('=').lowercase(Locale.ROOT).take(40), s.substringAfter('=', "").take(160)); i += l + 1 }; out += Record(n, 16, txt = m) }
                28 -> if (len == 16) out += Record(n, 28, address = (0..7).joinToString(":") { "%04x".format(w(d + 2 * it)) })
                33 -> if (len > 6) out += Record(n, 33, name(b, d + 6).first, w(d + 4))
            }
            p = d + len }
        out
    }.getOrDefault(emptyList())
    /** Many devices still derive the link-local IPv6 address from the hardware address (EUI-64). */
    fun macOf(ipv6: String): String { val g = ipv6.split(':'); if (g.size != 8 || !g[0].startsWith("fe8") || !g[5].endsWith("ff") || !g[6].startsWith("fe")) return ""
        val h = (g[4] + g[5].take(2) + g[6].takeLast(2) + g[7]); val first = h.take(2).toInt(16) xor 2; return NetworkIdentity.mac("%02x".format(first) + h.drop(2)).orEmpty() }
    private val service = Regex("""^(?:(.*)\.)?(_[a-z0-9-]+\._(?:tcp|udp))\.local$""", RegexOption.IGNORE_CASE)
    /** Joins the records into one observation per service instance. [source] is used only when no address record was sent. */
    fun evidence(records: Collection<Pair<String, Record>>, allowed: Set<String>): List<ServiceEvidence> {
        val a = records.filter { it.second.type == 1 }.groupBy({ it.second.name.lowercase(Locale.ROOT) }, { it.second.address })
        val macs = records.filter { it.second.type == 28 }.mapNotNull { (_, r) -> macOf(r.address).takeIf { it.isNotBlank() }?.let { r.name.lowercase(Locale.ROOT) to it } }.toMap()
        val srv = records.filter { it.second.type == 33 }.associate { it.second.name.lowercase(Locale.ROOT) to it.second }; val txt = records.filter { it.second.type == 16 }.groupBy { it.second.name.lowercase(Locale.ROOT) }.mapValues { e -> e.value.last().second.txt }
        val out = ArrayList<ServiceEvidence>()
        for ((source, name) in records.flatMap { (s, r) -> when (r.type) { 33, 16 -> listOf(s to r.name); 12 -> listOf(s to r.target); else -> emptyList() } }.distinct()) {
            val m = service.matchEntire(name) ?: continue; val instance = m.groupValues[1]; if (instance.isBlank() || instance.startsWith("_") || name.contains("_dns-sd")) continue
            val k = name.lowercase(Locale.ROOT); val s = srv[k]; val t = txt[k].orEmpty(); val host = s?.target.orEmpty(); val hk = host.lowercase(Locale.ROOT)
            val ip = a[hk]?.firstOrNull { it in allowed } ?: source.takeIf { it in allowed && a[hk].isNullOrEmpty() } ?: continue
            fun v(vararg keys: String) = keys.firstNotNullOfOrNull { t[it]?.trim()?.takeIf { x -> x.isNotBlank() } }.orEmpty()
            val type = m.groupValues[2].lowercase(Locale.ROOT); val model = v("rpmd", "model", "modelname", "am", "md", "usb_mdl", "ty", "product").trim('(', ')')
            val friendly = v("fn").ifBlank { plain(instance).let { if (type == "_raop._tcp") it.substringAfter('@') else it } }
            out += ServiceEvidence(ip, "mDNS", friendly, (listOf(type + ".") + t.entries.take(14).map { it.key + "=" + it.value }).joinToString(" • "), s?.port ?: 0, manufacturer = v("manufacturer", "vendor", "usb_mfg", "mf"), model = model,
                deviceType = (listOf("$type.") + listOf("ci", "dt", "type").mapNotNull { c -> t[c]?.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,32}")) }?.let { "$c=$it" } }).joinToString(" "), hostName = plain(host).removeSuffix(".local"), mac = NetworkIdentity.mac(v("mac", "macaddress", "deviceid", "bt")) ?: macs[hk].orEmpty())
        }
        // Reverse answers give a name to hosts that announce no service at all.
        records.filter { it.second.type == 12 && it.second.name.endsWith(".in-addr.arpa", true) }.forEach { (_, r) -> val ip = r.name.removeSuffix(".in-addr.arpa").split('.').reversed().joinToString("."); val n = plain(r.target).removeSuffix(".local"); if (ip in allowed && n.isNotBlank() && !n.startsWith("_")) out += ServiceEvidence(ip, "mDNS", n, "Nume mDNS", hostName = n, mac = macs[r.target.lowercase(Locale.ROOT)].orEmpty()) }
        return out.distinct()
    }
    /** [reverse] is read again before each round, so hosts found meanwhile are asked for their name too. */
    fun discover(allowed: Set<String>, local: String?, reverse: () -> Collection<String>, emit: (ServiceEvidence) -> Unit, millis: Long = 14000) {
        val seen = LinkedHashSet<Pair<String, Record>>(); val asked = HashSet<String>(); val sent = HashSet<ServiceEvidence>(); val group = InetAddress.getByName("224.0.0.251")
        DatagramSocket(null).use { s ->
            s.bind(InetSocketAddress(local ?: "0.0.0.0", 0)); s.soTimeout = 200; s.receiveBufferSize = 262144
            fun ask(q: List<Pair<String, Int>>) = q.chunked(12).forEach { part -> runCatching { val b = query(part); s.send(DatagramPacket(b, b.size, group, 5353)) } }
            val start = System.nanoTime(); var round = 0; val buffer = ByteArray(9000)
            while (!Thread.currentThread().isInterrupted) {
                val ms = (System.nanoTime() - start) / 1_000_000; if (ms > millis) break
                if (round < 4 && ms >= listOf(0L, 1200L, 4000L, 8500L)[round]) { round++; ask(listOf(ANY to 12) + common.map { "$it.local" to 12 }); ask(reverse().filter { it in allowed }.take(254).map { it.split('.').reversed().joinToString(".") + ".in-addr.arpa" to 12 }) }
                val p = DatagramPacket(buffer, buffer.size); try { s.receive(p) } catch (_: SocketTimeoutException) { continue }
                val from = p.address.hostAddress ?: continue; if (from !in allowed || seen.size > 6000) continue
                val fresh = parse(p.data.copyOf(p.length)).map { from to it }.filter { seen.add(it) }; if (fresh.isEmpty()) continue
                val next = ArrayList<Pair<String, Int>>()
                for ((_, r) in fresh) if (r.type == 12) { if (r.name.equals(ANY, true)) { if (asked.add(r.target.lowercase(Locale.ROOT)) && r.target.removeSuffix(".local") !in common) next += r.target to 12 } else if (service.matches(r.target) && asked.add("i:" + r.target.lowercase(Locale.ROOT))) { next += r.target to 33; next += r.target to 16 } }
                if (next.isNotEmpty() && asked.size < 1500) ask(next)
                evidence(seen, allowed).forEach { if (sent.add(it)) emit(it) }
            }
        }
    }
}
