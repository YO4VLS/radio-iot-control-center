package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import java.util.Locale
import kotlin.math.abs

/** Anything with a radio at a known position, from any list. [listen] is where it transmits, [input] where it receives. */
data class RadioPlace(val id: String, val kind: Kind, val call: String, val name: String, val lat: Double, val lon: Double, val listen: Long? = null, val input: Long? = null, val tone: String = "", val mode: String = "", val note: String = "", val source: String = "", val dated: String = "", val live: Boolean? = null, val url: String = "", val expired: String = "") {
    enum class Kind(val title: String, val table: Char, val symbol: Char) { FM("Repetoare FM", '/', 'r'), DIGITAL("Digitale", '/', '#'), BEACON("Balize", '/', '`'), OTHER("Alte stații", '/', 'm'), APRS("Auzite pe APRS", '/', '>'), MESH("MeshCore", '\\', '&'), SDR("SDR online", '/', 'y') }
    val title get() = call.ifBlank { name }.ifBlank { listen?.let(Repeater::mhz) ?: kind.title }
    val mine get() = source == RadioPlaces.MINE
    fun km(o: Pair<Double, Double>) = AprsProtocol.distance(o.first, o.second, lat, lon)
    fun shift(): String? { val t = listen ?: return null; val r = input ?: return null; return if (t == r) "aceeași frecvență" else if (abs(r - t) > 20_000_000) "intrare pe ${Repeater.mhz(r)} MHz" else (if (r > t) "+" else "−") + String.format(Locale.US, "%.4f", abs(r - t) / 1e6).trimEnd('0').trimEnd('.').replace('.', ',') + " MHz" }
    fun line(o: Pair<Double, Double>?) = listOfNotNull(listen?.let { Repeater.mhz(it) + " MHz" }, mode.ifBlank { if (kind == Kind.FM) "FM" else kind.title }, o?.let { "${Terrain.km(km(it))} ${AprsGeo.compass(AprsGeo.bearing(it.first, it.second, lat, lon))}" }, tone.takeIf { it.isNotBlank() && kind == Kind.FM }?.let { "ton ${it.replace('.', ',')}" }, if (live == false) "oprită" else if (expired.isNotBlank()) "autorizație expirată în listă" else null).joinToString(" · ")
    fun details(o: Pair<Double, Double>?) = listOfNotNull(name.takeIf { it.isNotBlank() && it != title }, listen?.let { "Asculți pe ${Repeater.mhz(it)} MHz" }, input?.takeIf { it != listen }?.let { "Emiți pe ${Repeater.mhz(it)} MHz (${shift()})" }, tone.takeIf { it.isNotBlank() }?.let { "Ton sau cod: ${it.replace('.', ',')}" }, mode.takeIf { it.isNotBlank() }?.let { "Mod: $it" },
        o?.let { "Distanță ${Terrain.km(km(it))}, azimut ${AntennaAim.words(AprsGeo.bearing(it.first, it.second, lat, lon))}" }, "Locator ${HamMath.locator(lat, lon)}, coordonate ${String.format(Locale.US, "%.4f, %.4f", lat, lon)}", note.takeIf { it.isNotBlank() },
        expired.takeIf { it.isNotBlank() }?.let { "Autorizația apare expirată la $it. Stația poate funcționa totuși." }, when (live) { false -> if (mine) "Ai notat că este oprită." else "În listă este trecută ca oprită."; true -> if (mine) "Ai notat că funcționează." else "Trecută în listă ca activă. Asta nu dovedește că emite acum."; else -> null }, "Sursa: $source" + dated.takeIf { it.isNotBlank() }?.let { ", $it" }.orEmpty()).joinToString("\n")
}

object RadioPlaces {
    const val MINE = "adăugată de tine"; const val WORLD = "hearham.com"; const val TURKEY = "lista publică a repetoarelor din Turcia"
    fun ancom(r: Repeater, today: String) = RadioPlace(r.id, when (r.kind) { Repeater.Kind.FM -> RadioPlace.Kind.FM; Repeater.Kind.DIGITAL -> RadioPlace.Kind.DIGITAL; Repeater.Kind.BEACON -> RadioPlace.Kind.BEACON; else -> RadioPlace.Kind.OTHER }, r.call, r.label, r.lat, r.lon, r.tx, r.rx, r.tone, mode = r.kind.takeIf { it != Repeater.Kind.OTHER && it != Repeater.Kind.BEACON }?.title.orEmpty(),
        note = listOfNotNull(r.near?.let { "Județul ${it.county}" + (if (it.around.isBlank()) "." else ". În jur: ${it.around}.") }, r.net.takeIf { it.isNotBlank() }?.let { "Rețea: $it." }, r.toneBy.takeIf { it.isNotBlank() }?.let { "Tonul este indicat de $it." }, "Poziție rotunjită la circa 1 km.").joinToString(" "), source = "lista ANCOM", dated = Repeater.DATED, live = if (r.valid(today)) true else null, expired = if (r.valid(today)) "" else r.until.split('-').reversed().joinToString("."))
    /** A renewed authorisation stands in the list next to the old one: the newest is shown, with the name from either. */
    fun official(l: List<Repeater>, today: String) = l.groupBy { listOf(it.call, it.tx, it.rx, it.lat, it.lon) }.values.map { g -> val r = g.maxByOrNull { it.until }!!; ancom(if (r.name.isBlank() && r.near == null) r.copy(name = g.firstOrNull { it.name.isNotBlank() }?.name.orEmpty()) else r, today) }
    /** One row of the public hearham list; the offset is the way from what you hear to what you transmit on. */
    fun world(id: String, call: String, city: String, lat: Double, lon: Double, hz: Long, offset: Long, encode: String, mode: String, on: Boolean): RadioPlace? {
        if (!(abs(lat) <= 90 && abs(lon) <= 180) || lat == 0.0 && lon == 0.0 || hz !in 1_000_000..11_000_000_000) return null; val m = mode.trim().take(20)
        return RadioPlace("world:$id", kindOf(m), clean(call, 20), clean(city, 60), lat, lon, hz, (hz + offset).takeIf { offset != 0L && it > 0 }, clean(encode, 12).takeIf { it != "0" && it != "0.0" }.orEmpty(), m, source = WORLD, live = on)
    }
    /** Analogue voice is what most lists call FM, but some write NFM, WFM, "Analog" or "FM/DMR". */
    private fun analogue(mode: String) = mode.uppercase(Locale.ROOT).replace("C4FM", "").let { m -> Regex("(^|[^A-Z])(N|W)?FM([^A-Z]|$)|ANALOG").containsMatchIn(m) }
    private val digital = Regex("DMR|D-?\\s?STAR|C4FM|YSF|FUSION|TETRA|NXDN|IDAS|NEXEDGE|P-?25|M17|MOTOTRBO|DIGITAL|DPMR")
    fun kindOf(mode: String) = mode.uppercase(Locale.ROOT).let { m -> if (digital.containsMatchIn(m)) RadioPlace.Kind.DIGITAL else if (analogue(m)) RadioPlace.Kind.FM else RadioPlace.Kind.OTHER }
    /** Voice repeaters of Turkey from the open project turk-role-exporter; the shift is the usual one there, because the list does not write it. */
    fun turkey(id: String, name: String, city: String, lat: Double, lon: Double, mhz: String, tone: String, band: String, digit: Int, on: Boolean): RadioPlace? {
        val f = mhz.split(" - ").mapNotNull { it.trim().replace(',', '.').toDoubleOrNull() }.map { Math.round(it * 1e6) }; val hz = f.firstOrNull()?.takeIf { it in 28_000_000..1_300_000_000 } ?: return null; if (!(lat in 34.0..43.5 && lon in 25.0..46.0)) return null
        val n = MetPlace.plain(name).uppercase(Locale.ROOT); val named = Regex("DMR|NXDN|C4FM|YSF|FUSION|D-?STAR").find(n)?.value; val mixed = digit == 2 || "ANALOG" in n || "ANOLOG" in n || "MIX" in n; val dig = digit == 1 || digit == 2 || named != null || Regex("DIGI|DIJI").containsMatchIn(n)
        val mode = when (band) { "APRS" -> "APRS"; "ECHO" -> "EchoLink"; else -> if (!dig) "FM" else (if (mixed) "FM + " else "") + (named ?: "digital") }; val voice = band == "VHF" || band == "UHF"; val shift = if (!voice) 0L else if (hz < 300_000_000) -600_000L else -7_600_000L
        val note = listOfNotNull(if (f.size > 1) "Trecere între benzi: a doua frecvență este ${Repeater.mhz(f[1])} MHz." else null, if (shift != 0L) "Frecvența de emisie este calculată cu decalajul obișnuit în Turcia; lista nu o scrie." else null).joinToString(" ")
        return RadioPlace("tr:$id", if (!voice && band != "Cross") RadioPlace.Kind.OTHER else if (dig) RadioPlace.Kind.DIGITAL else RadioPlace.Kind.FM, "", listOf(clean(name, 50), clean(city, 30).replaceFirstChar { it.uppercase() }).filter { it.isNotBlank() }.joinToString(", "), lat, lon, hz, (hz + shift).takeIf { shift != 0L }, clean(tone, 20).replace(',', '.').takeIf { it.toDoubleOrNull() != 0.0 }.orEmpty(), mode, note, TURKEY, live = on)
    }
    fun turkeyList(json: String): List<RadioPlace> { val a = JSONArray(json); return (0 until minOf(a.length(), 5_000)).mapNotNull { i -> runCatching { val o = a.getJSONObject(i); fun s(k: String) = if (o.isNull(k)) "" else o.get(k).toString()
        turkey(clean(s("id"), 12), s("konum"), s("sehir"), o.getDouble("lat"), o.getDouble("lon"), s("frekans"), s("ton"), s("bant"), o.optInt("digital", 0), o.optBoolean("durum", true)) }.getOrNull() } }
    /** The same repeater in both lists appears once, with the call sign from one and the tone from the other. */
    fun join(world: List<RadioPlace>, more: List<RadioPlace>): List<RadioPlace> { if (more.isEmpty()) return world; val by = more.filter { it.input != null }.groupBy { it.listen }; val used = HashSet<String>()
        return world.map { w -> if (w.lat !in 34.0..43.5 || w.lon !in 25.0..46.0) w else by[w.listen]?.firstOrNull { it.id !in used && AprsProtocol.distance(it.lat, it.lon, w.lat, w.lon) < 3 && families(it).any(families(w)::contains) }?.let { t -> used += t.id; w.copy(name = w.name.ifBlank { t.name }, tone = w.tone.ifBlank { t.tone }, input = w.input ?: t.input) } ?: w } + more.filter { it.id !in used } }
    fun clean(s: String, max: Int) = s.map { if (it.isISOControl()) ' ' else it }.joinToString("").replace(Regex("\\s+"), " ").trim().take(max)
    private fun root(c: String) = c.uppercase(Locale.ROOT).substringBefore('-').substringBefore(' ').trim()
    /** The official entry is kept; what the public list adds, a tone or a network, is taken over and named. */
    fun merge(official: List<RadioPlace>, world: List<RadioPlace>): List<RadioPlace> {
        val by = official.filter { it.call.isNotBlank() && it.listen != null }.groupBy { root(it.call) }; val add = HashMap<String, RadioPlace>()
        val rest = world.filter { w -> val m = by[root(w.call)]?.firstOrNull { abs(it.listen!! - (w.listen ?: 0)) <= 10_000 && AprsProtocol.distance(it.lat, it.lon, w.lat, w.lon) < 30 }; if (m != null) add[m.id] = w; m == null }
        return official.map { o -> add[o.id]?.let { w -> o.copy(tone = o.tone.ifBlank { w.tone }, mode = if (w.kind == RadioPlace.Kind.DIGITAL) w.mode else o.mode, note = o.note + if (w.tone.isNotBlank() || w.kind == RadioPlace.Kind.DIGITAL) " Tonul și rețeaua sunt din lista $WORLD." else "") } ?: o } + rest
    }

    class Filter(val text: String = "", val kinds: Set<RadioPlace.Kind> = RadioPlace.Kind.entries.toSet(), val band: String? = null, val mode: String? = null, val km: Double? = null, val off: Boolean = false, val sea: Boolean = false) { fun anywhere() = Filter(text, kinds, band, mode, null, off, sea) }
    /** The Black Sea and its shores, about 150 km inland; used to look for contacts over the water. */
    fun blackSea(y: Double, x: Double) = y in 40.4..47.3 && x in 26.8..42.2
    /** Families of modes that the lists write in different ways. */
    const val ANALOGUE = "FM analogic"; const val ANY_DIGITAL = "Orice digital"
    val modes = listOf(ANALOGUE, ANY_DIGITAL, "DMR", "D-STAR", "C4FM", "TETRA", "NXDN", "P25")
    fun families(p: RadioPlace): Set<String> { val s = (p.mode + " " + p.name).uppercase(Locale.ROOT).replace(" ", "").replace("DSTAR", "D-STAR"); val f = LinkedHashSet<String>(); if (p.kind == RadioPlace.Kind.FM || p.kind == RadioPlace.Kind.DIGITAL && analogue(p.mode)) f += ANALOGUE; if (p.kind == RadioPlace.Kind.DIGITAL) f += ANY_DIGITAL
        modes.drop(2).forEach { m -> if (m in s || m == "C4FM" && ("YSF" in s || "FUSION" in s)) f += m }; return f }
    private fun has(p: RadioPlace, m: String) = m in families(p)
    fun pick(all: List<RadioPlace>, f: Filter, own: Pair<Double, Double>?): List<RadioPlace> {
        val q = MetPlace.plain(f.text.trim()); val n = f.text.trim().replace(',', '.')
        val l = all.filter { p -> (f.off || p.live != false) && p.kind in f.kinds && (f.band == null || p.listen?.let(HamBands::of)?.name == f.band) && (f.mode == null || has(p, f.mode)) && (f.km == null || own == null || p.km(own) <= f.km) && (!f.sea || blackSea(p.lat, p.lon)) &&
            (q.isEmpty() || MetPlace.plain(p.call + " " + p.name + " " + p.note).let { t -> q.split(' ').all { it in t } } || n.first().isDigit() && p.listen?.let(HamBands::mhz)?.startsWith(n) == true) }
        return if (own == null) l.sortedBy { it.title } else l.map { it to it.km(own) }.sortedBy { it.second }.map { it.first }
    }

    /** What is searched by text and is not near is looked for everywhere; the second value says that this happened. */
    fun search(all: List<RadioPlace>, f: Filter, own: Pair<Double, Double>?): Pair<List<RadioPlace>, Boolean> { val l = pick(all, f, own); if (l.isNotEmpty() || f.text.isBlank() || f.km == null || own == null) return l to false; val w = pick(all, f.anywhere(), own); return w to w.isNotEmpty() }

    // Own places, stored as JSON; the same form is used for export.
    fun json(p: RadioPlace): JSONObject = JSONObject().put("name", p.name).put("call", p.call).put("kind", p.kind.name).put("lat", p.lat).put("lon", p.lon).apply { p.listen?.let { put("listen_hz", it) }; p.input?.let { put("input_hz", it) }; if (p.tone.isNotBlank()) put("tone", p.tone); if (p.mode.isNotBlank()) put("mode", p.mode); if (p.note.isNotBlank()) put("note", p.note); if (p.url.isNotBlank()) put("url", p.url); p.live?.takeIf { p.mine }?.let { put("works", it) }; put("source", p.source); if (p.dated.isNotBlank()) put("dated", p.dated) }
    fun writeJson(l: List<RadioPlace>) = JSONArray().apply { l.forEach { put(json(it)) } }.toString(1)
    private val columns = listOf("name", "call", "kind", "lat", "lon", "listen_mhz", "input_mhz", "tone", "mode", "note", "url", "source", "dated", "works")
    private fun cell(s: String) = if (s.any { it in ",\"\n\r;" }) "\"" + s.replace("\"", "\"\"") + "\"" else s
    fun writeCsv(l: List<RadioPlace>) = columns.joinToString(",") + "\r\n" + l.joinToString("") { p -> listOf(p.name, p.call, p.kind.name, p.lat.toString(), p.lon.toString(), p.listen?.let(HamBands::mhz).orEmpty(), p.input?.let(HamBands::mhz).orEmpty(), p.tone, p.mode, p.note, p.url, p.source, p.dated, p.live?.takeIf { p.mine }?.toString().orEmpty()).joinToString(",", transform = ::cell) + "\r\n" }
    private fun xml(s: String) = s.filter { it >= ' ' || it == '\n' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    /** The JSON of the entry travels in the comment, so that nothing is lost when the file comes back. */
    fun writeGpx(l: List<RadioPlace>) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Radio IoT Control Center\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n" + l.joinToString("") { "<wpt lat=\"${it.lat}\" lon=\"${it.lon}\"><name>${xml(it.title)}</name><cmt>${xml(json(it).toString())}</cmt><desc>${xml(it.details(null))}</desc></wpt>\n" } + "</gpx>\n"
    fun writeKml(l: List<RadioPlace>) = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document><name>Radio IoT Control Center</name>\n" + l.joinToString("") { "<Placemark><name>${xml(it.title)}</name><description>${xml(it.details(null))}</description><ExtendedData><Data name=\"radio\"><value>${xml(json(it).toString())}</value></Data></ExtendedData><Point><coordinates>${it.lon},${it.lat}</coordinates></Point></Placemark>\n" } + "</Document></kml>\n"

    class Read(val places: List<RadioPlace>, val skipped: Int)
    private const val MAX = 20_000
    fun read(text: String): Read { val t = text.removePrefix("\uFEFF").trimStart(); require(t.isNotBlank()) { "Fișierul este gol" }
        val raw: List<RadioPlace?> = when { t.startsWith("[") -> { val a = JSONArray(t); (0 until minOf(a.length(), MAX)).map { i -> a.optJSONObject(i)?.let(::of) } }; t.startsWith("{") -> { val a = JSONObject(t).optJSONArray("places") ?: error("JSON fără listă de locuri"); (0 until minOf(a.length(), MAX)).map { i -> a.optJSONObject(i)?.let(::of) } }; t.startsWith("<") -> marks(t); else -> table(t) }
        val good = raw.filterNotNull().distinctBy { it.id }; require(good.isNotEmpty()) { "Nu am găsit niciun loc cu coordonate" }; return Read(good, raw.count { it == null }) }
    private fun make(get: (String) -> String): RadioPlace? {
        fun s(vararg k: String) = k.firstNotNullOfOrNull { get(it).trim().takeIf(String::isNotEmpty) }.orEmpty()
        fun d(vararg k: String) = s(*k).replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        val y = d("lat", "latitude", "latitudine") ?: return null; val x = d("lon", "lng", "long", "longitude", "longitudine") ?: return null; if (abs(y) > 90 || abs(x) > 180) return null
        // A plain "frequency" is MHz in tables made by people and Hz in machine lists; 1000 separates the two below 1 GHz.
        fun hz(v: Double?) = v?.let { if (it > 100_000) it.toLong() else Math.round(it * 1e6) }?.takeIf { it in 1_000..300_000_000_000 }
        val listen = hz(d("listen_hz") ?: d("listen_mhz", "frequency", "freq", "frecventa", "output", "output freq", "rx")); val input = hz(d("input_hz") ?: d("input_mhz", "input", "input freq", "tx")) ?: d("offset")?.let { o -> listen?.plus(if (abs(o) > 1000) o.toLong() else Math.round(o * 1e6)) }?.takeIf { it > 0 && it != listen }
        val mode = clean(s("mode", "mod"), 20); val call = clean(s("call", "callsign", "indicativ"), 20); val name = clean(s("name", "nume", "city", "location", "nearest city"), 80)
        val kind = RadioPlace.Kind.entries.firstOrNull { it.name == s("kind") } ?: if (mode.isBlank()) (if (listen == null) RadioPlace.Kind.OTHER else RadioPlace.Kind.FM) else kindOf(mode)
        val url = s("url").take(300).takeIf(SdrDirectory::safe).orEmpty(); return RadioPlace(key(call, name, y, x, listen), kind, call, name, y, x, listen, input, clean(s("tone", "encode", "pl", "ctcss"), 12), mode, clean(s("note", "description", "desc"), 300), MINE, clean(s("dated"), 20), when (s("works").lowercase(Locale.ROOT)) { "true" -> true; "false" -> false; else -> null }, url)
    }
    fun key(call: String, name: String, y: Double, x: Double, hz: Long?) = "mine:" + String.format(Locale.US, "%s|%s|%.4f|%.4f|%d", call.uppercase(Locale.ROOT), name, y, x, hz ?: 0L)
    fun of(o: JSONObject): RadioPlace? = make { if (o.isNull(it)) "" else o.opt(it)?.toString().orEmpty() }
    private fun table(t: String): List<RadioPlace?> { val head = t.lineSequence().first(); val sep = listOf(',', ';', '\t').maxByOrNull { c -> head.count { it == c } }!!; val rows = rows(t, sep); val names = rows.first().map { it.trim().lowercase(Locale.ROOT) }
        require(names.any { it.startsWith("lat") }) { "Prima linie trebuie să conțină numele coloanelor, cu lat și lon" }; return rows.drop(1).take(MAX).filter { r -> r.any(String::isNotBlank) }.map { r -> make { k -> names.indexOf(k).takeIf { it >= 0 }?.let(r::getOrNull).orEmpty() } } }
    private fun rows(t: String, sep: Char): List<List<String>> { val out = ArrayList<List<String>>(); var row = ArrayList<String>(); val b = StringBuilder(); var q = false; var i = 0
        while (i < t.length) { val c = t[i]; if (q) { if (c == '"') { if (t.getOrNull(i + 1) == '"') { b.append('"'); i++ } else q = false } else b.append(c) } else when (c) { '"' -> q = true; sep -> { row.add(b.toString()); b.clear() }; '\r' -> {}; '\n' -> { row.add(b.toString()); b.clear(); out += row; row = ArrayList() }; else -> b.append(c) }; i++ }
        if (b.isNotEmpty() || row.isNotEmpty()) { row.add(b.toString()); out += row }; return out }
    private fun marks(t: String): List<RadioPlace?> {
        require("<!DOCTYPE" !in t && "<!ENTITY" !in t) { "Fișierul XML conține definiții care nu sunt permise" }
        val d = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(java.io.ByteArrayInputStream(t.toByteArray(Charsets.UTF_8))); fun all(e: Element, n: String) = e.getElementsByTagName(n).let { l -> (0 until l.length).map { l.item(it) as Element } }
        fun one(e: Element, n: String) = all(e, n).firstOrNull()?.textContent.orEmpty().trim()
        val top = d.documentElement; val gpx = all(top, "wpt"); val l = gpx.ifEmpty { all(top, "Placemark") }; require(l.isNotEmpty()) { "Fișierul nu are puncte GPX sau KML" }
        return l.take(MAX).map { e -> val c = one(e, "coordinates").split(','); val lat = if (gpx.isEmpty()) c.getOrNull(1).orEmpty() else e.getAttribute("lat"); val lon = if (gpx.isEmpty()) c[0] else e.getAttribute("lon")
            val own = (if (gpx.isEmpty()) all(e, "value").map { it.textContent.trim() } else listOf(one(e, "cmt"))).firstOrNull { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
            own?.let(::of) ?: make { k -> when (k) { "lat" -> lat; "lon" -> lon; "name" -> one(e, "name"); "note" -> one(e, "description").ifBlank { one(e, "desc") }.replace(Regex("<[^>]*>"), " "); else -> "" } } }
    }
}
