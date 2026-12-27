package ro.radioiot.control

import android.content.Context
import java.io.File
import java.util.Locale
import kotlin.math.*

/** One reception reported to PSK Reporter: [rx] heard [tx]. */
data class HeardReport(val tx: String, val txAt: String, val txLand: String, val rx: String, val rxAt: String, val rxLand: String, val hz: Long, val at: Long, val mode: String, val snr: Int?)

/** One link between the place of the user and a distant station. [heardHere]: the distant station was heard near the user. */
data class RadioLink(val call: String, val land: String, val locator: String, val near: Set<String>, val heardHere: Boolean, val band: String, val hz: Long, val mode: String, val snr: Int?, val at: Long, val lat: Double, val lon: Double, val km: Double, val azimuth: Double, val reports: Int) {
    val key get() = "$call:$band:$heardHere"
    /** One single report can be a wrong decode; several agree with each other. */
    val sure get() = reports >= 2
}
data class BandLinks(val band: String, val links: Int, val best: RadioLink?)

/** Reading and sorting of reception reports. Nothing here touches the network. */
object PropReports {
    private val ranges = listOf("160 m" to 1_800_000L..2_000_000L, "80 m" to 3_500_000L..4_000_000L, "60 m" to 5_250_000L..5_450_000L, "40 m" to 7_000_000L..7_300_000L, "30 m" to 10_100_000L..10_150_000L, "20 m" to 14_000_000L..14_350_000L, "17 m" to 18_068_000L..18_168_000L,
        "15 m" to 21_000_000L..21_450_000L, "12 m" to 24_890_000L..24_990_000L, "10 m" to 28_000_000L..29_700_000L, "8 m" to 40_000_000L..41_000_000L, "6 m" to 50_000_000L..54_000_000L, "4 m" to 69_900_000L..70_500_000L, "2 m" to 144_000_000L..148_000_000L, "70 cm" to 420_000_000L..450_000_000L, "23 cm" to 1_240_000_000L..1_300_000_000L)
    val bands = ranges.map { it.first }
    /** Reports come from every region, so these limits are wider than the Romanian allocation. */
    fun band(hz: Long) = ranges.firstOrNull { hz in it.second }?.first
    private val record = Regex("<receptionReport\\s([^<>]*)>"); private val field = Regex("(\\w+)=\"([^\"]*)\""); private val entity = Regex("&(#x?[0-9A-Fa-f]{1,6}|amp|lt|gt|quot|apos);"); private val sign = Regex("[A-Z0-9/]{3,14}(-[A-Z0-9#]{1,3})?")
    private fun plain(s: String) = if ('&' !in s) s else entity.replace(s) { m -> when (val e = m.groupValues[1]) { "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"
        else -> runCatching { String(Character.toChars(if (e[1] == 'x') e.substring(2).toInt(16) else e.substring(1).toInt())) }.getOrDefault("") } }
    private fun text(s: String?) = plain(s.orEmpty()).filter { !it.isISOControl() }.trim().take(60)
    private fun place(s: String?): String { val v = s.orEmpty().trim().uppercase(Locale.ROOT); return listOf(8, 6, 4).firstNotNullOfOrNull { n -> v.take(n).takeIf { it.length == n && HamMath.validLocator(it) } }.orEmpty() }
    /** Records without a usable time or callsign are skipped; an answer that is not a report list is refused. */
    fun parse(xml: String): List<HeardReport> { require("<receptionReports" in xml) { "Răspuns neașteptat" }
        return record.findAll(xml).mapNotNull { m -> val f = field.findAll(m.groupValues[1]).associate { it.groupValues[1] to it.groupValues[2] }
            val tx = f["senderCallsign"].orEmpty().uppercase(Locale.ROOT); val rx = f["receiverCallsign"].orEmpty().uppercase(Locale.ROOT); val at = f["flowStartSeconds"]?.toLongOrNull()
            if (at == null || !sign.matches(tx) || !sign.matches(rx)) null else HeardReport(tx, place(f["senderLocator"]), text(f["senderDXCC"]), rx, place(f["receiverLocator"]), text(f["receiverDXCC"]), f["frequency"]?.toLongOrNull() ?: 0, at * 1000, text(f["mode"]).uppercase(Locale.ROOT).take(12), f["sNR"]?.toIntOrNull()?.takeIf { it in -60..99 }) }.toList() }

    /** Joins the reports into links. [square] is the area of the user, or [call] his own callsign. Stations closer than [least] km are neighbours, not propagation. */
    fun links(l: List<HeardReport>, square: String, own: Pair<Double, Double>, call: String? = null, least: Double = 100.0): List<RadioLink> {
        class One(val r: HeardReport, val here: Boolean) { val far = if (here) r.tx else r.rx; val at = if (here) r.txAt else r.rxAt; val land = if (here) r.txLand else r.rxLand; val near = if (here) r.rx else r.tx }
        val all = l.mapNotNull { r -> when { call != null -> if (r.tx == call) One(r, false) else null; r.rxAt.startsWith(square) && !r.txAt.startsWith(square) -> One(r, true); r.txAt.startsWith(square) && !r.rxAt.startsWith(square) -> One(r, false); else -> null } }.filter { it.at.isNotEmpty() && band(it.r.hz) != null }
        return all.groupBy { Triple(it.far, band(it.r.hz)!!, it.here) }.mapNotNull { (k, g) -> val last = g.maxBy { it.r.at }; val best = g.maxBy { it.at.length }.at; val (y, x) = HamMath.center(best); val km = AprsProtocol.distance(own.first, own.second, y, x)
            if (km < least) null else RadioLink(k.first, last.land, best, g.map { it.near }.toSortedSet(), k.third, k.second, last.r.hz, last.r.mode, g.mapNotNull { it.r.snr }.maxOrNull(), last.r.at, y, x, km, AprsGeo.bearing(own.first, own.second, y, x), g.size) }.sortedWith(compareByDescending<RadioLink> { it.sure }.thenByDescending { it.km }) }
    /** Bands with the most links first. The farthest station counts only when more than one report agrees. */
    fun summary(l: List<RadioLink>) = l.groupBy { it.band }.map { (b, g) -> BandLinks(b, g.size, g.filter { it.sure }.maxByOrNull { it.km }) }.sortedByDescending { it.links }
    fun side(azimuth: Double) = AprsGeo.compass(azimuth)
    fun km(v: Double) = "${v.roundToInt()} km"
    /** The minutes really covered: for a busy area the server sends less than what was asked. */
    fun minutes(l: List<HeardReport>) = if (l.isEmpty()) 0 else ((l.maxOf { it.at } - l.minOf { it.at }) / 60_000.0).roundToInt().coerceAtLeast(1)
    fun headline(l: List<RadioLink>): String { val s = summary(l); val top = s.firstOrNull() ?: return "Niciun raport acum"; return "Cel mai activ: ${top.band}" }
    fun answer(l: List<RadioLink>): String { val s = summary(l); val far = s.mapNotNull { it.best }.maxByOrNull { it.km }
        if (s.isEmpty()) return "Nicio stație din zona ta nu a raportat legături la peste 100 km."
        return s.take(3).joinToString(", ") { "${it.band}: ${HfGuide.count(it.links, "o stație", "stații")}" } + "." + if (far == null) "" else "\nCel mai departe: ${far.call}, ${km(far.km)} spre ${side(far.azimuth)}, pe ${far.band}." }

    /** Bands where distance itself is news. Words stay careful: distance alone does not prove the way it travelled. */
    fun openings(l: List<RadioLink>) = opening(l).map { (b, t) -> "$b: $t" }
    fun opening(l: List<RadioLink>): List<Pair<String, String>> = buildList {
        fun on(b: String) = l.filter { it.band == b && it.sure }
        fun say(g: List<RadioLink>) = g.maxBy { it.km }.let { "${HfGuide.count(g.size, "o stație", "stații")}, până la ${km(it.km)} spre ${side(it.azimuth)}" }
        for (b in listOf("6 m", "4 m")) { val g = on(b).filter { it.km >= 500 }; if (g.isNotEmpty()) add(b to "${say(g)}. " + if (g.any { it.km <= 2400 }) "Posibil sporadic E." else "Distanță foarte mare; poate fi mai multe salturi.") }
        for ((b, least) in listOf("2 m" to 400.0, "70 cm" to 300.0, "23 cm" to 300.0)) { val g = on(b).filter { it.km >= least }; val normal = g.filter { q -> listOf("MSK", "FSK4", "JT6", "Q65").none { q.mode.startsWith(it) } }
            if (normal.isNotEmpty()) add(b to "${say(normal)}. Posibil troposferic" + if (b == "2 m" && normal.any { it.km > 1000 }) " sau sporadic E." else ".") else if (g.isNotEmpty()) add(b to "${say(g)}, în ${g[0].mode}. Poate fi reflexie pe meteoriți sau pe Lună, nu o deschidere obișnuită.") } }
    /** Links of stations within [around] km of the user, in any square. Distance and direction are those of the reported path itself. */
    fun nearby(l: List<HeardReport>, own: Pair<Double, Double>, around: Double): List<RadioLink> {
        class End(val call: String, val at: String, val land: String) { val pos = HamMath.center(at); val near = AprsProtocol.distance(own.first, own.second, pos.first, pos.second) }
        return l.filter { it.txAt.isNotEmpty() && it.rxAt.isNotEmpty() && band(it.hz) != null }.mapNotNull { r -> val t = End(r.tx, r.txAt, r.txLand); val x = End(r.rx, r.rxAt, r.rxLand); val here = x.near <= t.near; val (n, f) = if (here) x to t else t to x
            if (n.near > around) null else RadioLink(f.call, f.land, f.at, setOf(n.call), here, band(r.hz)!!, r.hz, r.mode, r.snr, r.at, f.pos.first, f.pos.second, AprsProtocol.distance(n.pos.first, n.pos.second, f.pos.first, f.pos.second), AprsGeo.bearing(n.pos.first, n.pos.second, f.pos.first, f.pos.second), 1) }
            .groupBy { it.key }.values.map { g -> g.maxBy { it.km }.copy(near = g.flatMap { it.near }.toSortedSet(), reports = g.size) }.sortedByDescending { it.km } }
    /** The general day and night rule next to what was reported. */
    fun compare(l: List<RadioLink>, sun: Double): String? { val s = summary(l).filter { b -> HfLive.bands.containsValue(b.band) }; if (s.isEmpty()) return null; val usual = HfGuide.usual(sun); val top = s[0].band
        return "Regula generală pentru ${HfGuide.light(sun)}: ${usual.joinToString(", ")}. " + if (top in usual) "Rapoartele o confirmă." else "Rapoartele arată altceva: $top." }

    /** Where to tune for a reported signal: dial frequency, receiver mode and decoder. */
    data class Tune(val hz: Long, val rx: RxMode, val live: LiveMode? = null)
    fun tune(hz: Long, mode: String): Tune { val m = mode.uppercase(Locale.ROOT)
        fun dial(name: String) = HamBands.spots.filter { it.name == name && hz - it.hz in -100..4000 }.minByOrNull { abs(hz - it.hz) }?.hz ?: hz
        val b = band(hz)?.let { n -> HamBands.all.firstOrNull { it.name == n } }
        return when { m.startsWith("FT8") -> Tune(dial("FT8"), RxMode.USB, LiveMode.FT8); m.startsWith("FT4") -> Tune(dial("FT4"), RxMode.USB, LiveMode.FT4); m.startsWith("WSPR") -> Tune(dial("WSPR"), RxMode.USB, LiveMode.WSPR); m == "CW" -> Tune(hz, RxMode.USB, LiveMode.CW); m == "FM" -> Tune(hz, RxMode.NFM); m == "AM" -> Tune(hz, RxMode.AM)
            m == "SSB" || m.isEmpty() -> Tune(hz, if (b != null) HfGuide.side(b) else RxMode.USB); else -> Tune(hz, RxMode.USB) } }
}

/** PSK Reporter client. It only reads; nothing heard by the application is ever sent there. */
object PropStore {
    /** The operator asks for at most one request in five minutes. */
    const val PAUSE = 300_000L; private const val PREFS = "prop-live"; private const val LIMIT = 4_000_000
    class Result(val at: Long, val who: String, val reports: List<HeardReport>)
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun file(c: Context, own: Boolean) = File(c.cacheDir, if (own) "prop-own.xml" else "prop-area.xml")
    fun accepted(c: Context) = prefs(c).getBoolean("accepted", false)
    /** Without the permission the background alerts stop too. */
    fun accept(c: Context, v: Boolean) { prefs(c).edit().putBoolean("accepted", v).apply(); if (!v) { PropWatch.enable(c, false); forget(c) } }
    fun forget(c: Context) { listOf(true, false).forEach { file(c, it).delete() }; prefs(c).edit().remove("who:true").remove("who:false").remove("at:true").remove("at:false").apply() }
    fun url(who: String, own: Boolean): String { require(if (own) who.matches(Regex("[A-Z0-9/]{3,14}")) else who.matches(Regex("[A-R]{2}[0-9]{2}"))) { "Indicativ sau locator greșit" }; val q = java.net.URLEncoder.encode(who, "UTF-8")
        return "https://retrieve.pskreporter.info/query?" + (if (own) "senderCallsign=$q&flowStartSeconds=-21600" else "callsign=$q&modify=grid&flowStartSeconds=-1800") + "&rronly=1&noactive=1" }
    fun cached(c: Context, who: String, own: Boolean): Result? { val p = prefs(c); if (p.getString("who:$own", "") != who) return null; return runCatching { Result(p.getLong("at:$own", 0), who, PropReports.parse(file(c, own).readText())) }.getOrNull() }
    /** Milliseconds until the next request is allowed; failed requests count too. */
    fun wait(c: Context, own: Boolean, now: Long = System.currentTimeMillis()): Long { val t = prefs(c).getLong("tried:$own", 0); return if (now - t in 0 until PAUSE) PAUSE - (now - t) else 0 }
    /** High bands of the whole field, 20 by 10 degrees: a small answer and a vaguer position. */
    fun highUrl(field: String): String { require(field.matches(Regex("[A-R]{2}"))) { "Locator greșit" }; return "https://retrieve.pskreporter.info/query?callsign=$field&modify=grid&flowStartSeconds=-1800&frange=50000000-1300000000&rronly=1&noactive=1" }
    @Synchronized fun high(c: Context, field: String): List<HeardReport> { val u = highUrl(field); val now = System.currentTimeMillis(); if (!accepted(c) || now - prefs(c).getLong("tried:high", 0) in 0 until PAUSE) return emptyList(); prefs(c).edit().putLong("tried:high", now).apply(); return PropReports.parse(PanelForm.download(u, LIMIT)) }
    /** Call on a worker thread. Without permission, or too early, only the stored answer is returned. */
    @Synchronized fun refresh(c: Context, who: String, own: Boolean): Result? { if (!own && !accepted(c)) return null; if (wait(c, own) > 0) return cached(c, who, own); val u = url(who, own); val now = System.currentTimeMillis(); prefs(c).edit().putLong("tried:$own", now).apply()
        val raw = PanelForm.download(u, LIMIT); val l = PropReports.parse(raw); if (!own && !accepted(c)) return null; file(c, own).writeText(raw); prefs(c).edit().putString("who:$own", who).putLong("at:$own", now).apply(); return Result(now, who, l) }
}
