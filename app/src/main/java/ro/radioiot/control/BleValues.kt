package ro.radioiot.control

import java.util.Locale

/** Measurements that sensors broadcast without encryption. Layouts as documented by the makers and by the Theengs and pvvx projects. */
object BleValues {
    private fun u(b: ByteArray, i: Int) = b[i].toInt() and 255
    private fun be(b: ByteArray, i: Int) = (u(b, i) shl 8) or u(b, i + 1)
    private fun le(b: ByteArray, i: Int) = (u(b, i + 1) shl 8) or u(b, i)
    private fun Int.signed() = toShort().toInt()
    private fun f(v: Double, unit: String, digits: Int = 1) = String.format(Locale.US, "%.${digits}f", v) + " " + unit
    private fun climate(t: Double, h: Double?, battery: String? = null, extra: Map<String, String> = emptyMap()): Map<String, String> {
        if (t !in -60.0..100.0 || (h != null && h !in 0.0..100.5)) return emptyMap()
        val m = linkedMapOf("Temperatură" to f(t, "°C")); if (h != null) m["Umiditate"] = f(h, "%", 0); m += extra; if (battery != null) m["Baterie"] = battery; return m
    }
    fun ruuvi(d: ByteArray): Map<String, String> { if (d.size < 24 || u(d, 0) != 5 || be(d, 1) == 0x8000) return emptyMap()
        val x = linkedMapOf<String, String>(); if (be(d, 5) != 0xffff) x["Presiune"] = f((be(d, 5) + 50000) / 100.0, "hPa")
        return climate(be(d, 1).signed() / 200.0, be(d, 3).takeIf { it != 0xffff }?.let { it / 400.0 }, (be(d, 13) shr 5).takeIf { it != 2047 }?.let { f((it + 1600) / 1000.0, "V", 2) }, x) }
    fun govee(d: ByteArray): Map<String, String> { if (d.size < 5) return emptyMap(); val raw = (u(d, 1) shl 16) or be(d, 2); val v = raw and 0x7fffff
        val t = v / 1000 / 10.0 * if (raw and 0x800000 != 0) -1 else 1; return climate(t, v % 1000 / 10.0, "${u(d, 4)}%".takeIf { u(d, 4) in 0..100 }) }
    fun aranet(d: ByteArray): Map<String, String> { if (d.size < 22) return emptyMap(); val co2 = le(d, 8); if (co2 !in 200..20000) return emptyMap()
        return linkedMapOf("CO₂" to "$co2 ppm") + climate(le(d, 10).signed() / 20.0, u(d, 14).toDouble(), "${u(d, 15) and 127}%", mapOf("Presiune" to f(le(d, 12) / 10.0, "hPa"))) }
    fun switchBot(d: ByteArray): Map<String, String> { if (d.size < 6 || (u(d, 0) and 127) !in setOf(0x54, 0x69)) return emptyMap()
        val t = (u(d, 4) and 127) + (u(d, 3) and 15) / 10.0; return climate(if (u(d, 4) and 128 != 0) t else -t, (u(d, 5) and 127).toDouble(), "${u(d, 2) and 127}%") }
    /** Xiaomi thermometers with the open ATC or pvvx firmware, service 0x181A. */
    fun atc(d: ByteArray): Map<String, String> = when (d.size) {
        13 -> climate(be(d, 6).signed() / 10.0, u(d, 8).toDouble(), "${u(d, 9)}%")
        15 -> climate(le(d, 6).signed() / 100.0, le(d, 8) / 100.0, "${u(d, 12)}%")
        else -> emptyMap()
    }
    fun read(s: BleSeen): Map<String, String> {
        s.company[0x0499]?.let(::ruuvi)?.takeIf { it.isNotEmpty() }?.let { return it }
        if (Regex("^gvh507[25]", RegexOption.IGNORE_CASE).containsMatchIn(s.name)) s.company[0xec88]?.let(::govee)?.takeIf { it.isNotEmpty() }?.let { return it }
        s.company[0x0702]?.let(::aranet)?.takeIf { it.isNotEmpty() }?.let { return it }
        s.data[0xfd3d]?.let(::switchBot)?.takeIf { it.isNotEmpty() }?.let { return it }
        s.data[0x181a]?.let(::atc)?.takeIf { it.isNotEmpty() }?.let { return it }
        return emptyMap()
    }
    private class Rule(pattern: String, val kind: String) { val rx = Regex(pattern) }
    /** Only names that belong clearly to one product family. */
    private val names = listOf(
        Rule("^(?:uv-pro|vr-n7[56]|ga-5wb|th-d7[45]|ft[1-5]d|ftm-|id-5[012]|mobilinkd|tnc[-_ ]?[0-9]?).*", "Stație radio / TNC"), Rule("^(?:meshcore|mc-|t-echo|t-deck|rak4631|heltec).*", "Nod radio LoRa"), Rule("^flipper .*", "Unealtă radio Flipper Zero"),
        Rule("^(?:mi|xiaomi|redmi|huawei|honor|oppo|galaxy)[-_ ](?:smart[-_ ])?(?:band|fit|watch).*|^amazfit.*|^(?:garmin|forerunner|fenix|venu|vivoactive|instinct|epix).*|^(?:charge|versa|inspire|sense) ?[0-9]?$|^whoop.*|^oura.*|^withings.*", "Ceas / brățară smart"),
        Rule("^(?:polar|tickr|hrm|coospo|h[0-9]{1,2}m? ).*", "Senzor ritm cardiac"), Rule("^(?:kickr|wahoo|tacx|elemnt|edge [0-9]).*", "Echipament de ciclism"),
        Rule("^(?:oral-b|sonicare|philips sonicare).*", "Periuță electrică"), Rule("^(?:renpho|qn-scale|mi_?scale|mibfs|yunmai|eufy t91).*", "Cântar inteligent"), Rule("^(?:nuki|yale|tedee|danalock|august|igloohome).*", "Încuietoare inteligentă"),
        Rule("^s[0-9a-f]{16}c$", "Mașină Tesla"), Rule("^(?:ninebot|segway|miscooter|mi electric scooter|nb-).*", "Trotinetă electrică"), Rule("^(?:tpms|br_tpms).*", "Senzor presiune anvelope"),
        Rule("^(?:gopro|insta360|dji|osmo|eos|ilce|nikon|canon eos).*", "Cameră foto / video"), Rule("^(?:xbox wireless|dualsense|dualshock|8bitdo|pro controller|stadia).*", "Gamepad"), Rule("^(?:logi|mx (?:keys|master|anywhere)|keychron).*", "Tastatură / mouse"),
        Rule("^(?:smartsolar|smartbmv|smartshunt|bluesolar|orion|phoenix|victron|blue smart).*", "Echipament de energie Victron"), Rule("^(?:ef-|ecoflow|bluetti|ac[0-9]{3}[a-z0-9]*|jackery|anker 7|anker f).*", "Stație de energie portabilă"),
        Rule("^(?:lywsd|atc_|mho-c|cgg|cgd|ibs-th|sps$|tps$|thermobeacon|th05|tp35[0-9]|wosensorth|inode).*", "Senzor temperatură și umiditate"), Rule("^(?:flower care|flower mate|hhcc).*", "Senzor pentru plante"), Rule("^(?:aranet).*", "Senzor CO₂"),
        Rule("^(?:hmsoft|hm-[0-9]+|mlt-bt|jdy-|bt05|cc41).*", "Modul serial BLE pentru montaje"), Rule("^(?:chipolo|nut|tile|smarttag|itag)(?:[-_ ].*)?$", "Etichetă de localizare"), Rule("^(?:hue |philips hue|ikea|tradfri|yeelight|ledble|triones|elk-ble|melk).*", "Iluminat inteligent"),
        Rule("^(?:ledger|nano [xs]|trezor).*", "Portofel criptografic"), Rule("^(?:phonak|oticon|resound|signia|widex|starkey).*", "Aparat auditiv"), Rule("^(?:accu-chek|contour|dexcom|dxc|libre).*", "Glucometru"), Rule("^(?:omron|blesmart|bm[0-9]{2}).*", "Tensiometru"))
    fun byName(name: String): String? { val n = name.trim().lowercase(Locale.ROOT); return if (n.length < 2) null else names.firstOrNull { it.rx.matches(n) }?.kind ?: HostNames.match(n)?.takeIf { it.score >= 80 }?.kind }
}
