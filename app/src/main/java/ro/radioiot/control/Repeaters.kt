package ro.radioiot.control

import java.util.Locale

/** One authorised repeater or beacon from the public ANCOM list. A listing proves the authorisation, not that the station is on the air. */
data class Repeater(val call: String, val name: String, val tx: Long?, val rx: Long?, val lat: Double, val lon: Double, val emission: String, val until: String, val beacon: Boolean,
    val near: Near? = null, val net: String = "", val tone: String = "", val toneBy: String = "", val works: Boolean? = null, val mine: String = "") {
    /** The place nearest to the rounded position; the official list itself names no place. */
    data class Near(val place: String, val km: Int, val county: String, val around: String) { val text get() = if (km <= 3) place else "la $km km de $place" }
    enum class Kind(val title: String) { FM("FM"), DIGITAL("Digital"), APRS("APRS"), BEACON("Radiobalize"), OTHER("Altele") }
    /** What the receiver should be tuned to. */
    val listen get() = tx ?: rx!!
    /** The same in the radio map, so that a correction made there is found here. */
    val id get() = "ancom:$call:$tx:$rx:$lat:$lon"
    /** Many names of the list only repeat the call sign; then the place says more. */
    val label: String get() { fun flat(s: String) = MetPlace.plain(s).filter { it.isLetterOrDigit() }
        val c = flat(call.substringBefore('-')); val rest = flat(name).replace(flat(call), "").replace(c.ifEmpty { "-" }, "").replace(Regex("repetor|radiobaliza|baliza|\\d"), "")
        val useful = name.takeIf { rest.length > 2 || near == null }.orEmpty(); val p = near?.text.orEmpty(); return if (useful.isNotBlank() && near != null && MetPlace.plain(near.place) in MetPlace.plain(useful)) useful else listOf(useful, p).filter { it.isNotBlank() }.joinToString(", ") }
    private val words get() = MetPlace.plain(listOf(call, name, net, near?.place, near?.county, near?.around).joinToString(" ") { it.orEmpty() })
    /** Every typed word has to be found: "rolink constanta", "agigea". */
    fun has(text: String): Boolean { val f = text.trim().replace(',', '.'); val w = words; return HamBands.mhz(listen).startsWith(f) || MetPlace.plain(text).split(' ').filter { it.isNotBlank() }.all { it in w } }
    val title get() = listOf(call, label).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Fără indicativ în listă" }
    /** From the emission designator; the network (DMR, C4FM, D-STAR, TETRA) is not in the list, so it is never guessed. */
    val kind: Kind get() { val c = Regex("[\\dHKM]+([A-Z]\\d[A-Z])").find(emission)?.groupValues?.get(1).orEmpty()
        return when { beacon -> Kind.BEACON; listen == 144_800_000L -> Kind.APRS; c == "F3E" -> Kind.FM; c.length == 3 && c[1] in "1279X" -> Kind.DIGITAL; Regex("F(X|7|1|2|9)").containsMatchIn(emission) -> Kind.DIGITAL; else -> Kind.OTHER } }
    fun valid(today: String) = until >= today
    fun shift(): String { val t = tx; val r = rx; return when { t == null || r == null -> "numai o frecvență în listă"; t == r -> "aceeași frecvență la intrare și ieșire"
        HamBands.of(t) != HamBands.of(r) -> "intrare pe ${mhz(r)} MHz"
        else -> { val d = (r - t) / 1e6; "ecart " + (if (d > 0) "+" else "−") + String.format(Locale.US, "%.4f", kotlin.math.abs(d)).trimEnd('0').trimEnd('.').replace('.', ',') + " MHz" } } }
    /** Region 1 repeaters listen below the frequency they transmit on; some rows of the list have the two swapped. */
    val swapped get() = tx != null && rx != null && rx - tx in setOf(600_000L, 7_600_000L)
    fun km(from: Pair<Double, Double>) = AprsProtocol.distance(from.first, from.second, lat, lon)
    fun line(from: Pair<Double, Double>?, today: String) = "${mhz(listen)} MHz • $title\n" + listOfNotNull(if (beacon) "radiobaliză" else shift(), if (kind == Kind.BEACON) null else kind.title.takeIf { kind != Kind.OTHER },
        from?.let { val k = km(it); if (k < 3) "sub 3 km" else "${Math.round(k)} km spre ${AprsGeo.compass(AprsGeo.bearing(it.first, it.second, lat, lon))}" }, tone.takeIf { it.isNotBlank() }?.let { "ton ${it.replace('.', ',')}" }, net.takeIf { it.isNotBlank() }, when (works) { true -> "funcționează, notat de tine"; false -> "oprit, notat de tine"; null -> if (valid(today)) null else "autorizație expirată în listă" }).joinToString(" • ")
    fun nearLine(from: Pair<Double, Double>?, today: String) = line(from, today) + if (kind == Kind.FM && tone.isBlank()) " • tonul nu este în listă" else ""
    fun details(from: Pair<Double, Double>?, today: String): String { val d = until.split('-').reversed().joinToString("."); return listOfNotNull(
        tx?.let { "Emite pe ${mhz(it)} MHz: aici asculți." }, rx?.let { "Ascultă pe ${mhz(it)} MHz: aici emiți tu." }, if (beacon) null else "Diferență: ${shift()}.",
        if (swapped) "Atenție: în listă, intrarea și ieșirea par inversate față de planul IARU. Verifică ascultând pe ambele." else null,
        near?.let { "Loc: ${it.text}, județul ${it.county}" + (if (it.around.isBlank()) "." else ". În jur: ${it.around}.") }, net.takeIf { it.isNotBlank() }?.let { "Rețea: $it." },
        "Emisiune în autorizație: ${emission.ifBlank { "nespecificată" }}.", if (kind == Kind.DIGITAL) "Este digital. Lista nu spune rețeaua (DMR, C4FM, D-STAR sau altele)." else null, if (tone.isNotBlank()) "Ton: ${tone.replace('.', ',')} Hz, " + (if (mine.isNotBlank()) "din corecția ta." else "indicat de $toneBy.") else if (kind == Kind.FM) "Tonul CTCSS nu apare în lista ANCOM. Se află de la administratorul repetorului sau ascultându-l în SDR." else null,
        if (valid(today)) "Autorizație valabilă până la $d." else "În lista ANCOM, autorizația apare expirată la $d. Repetorul poate funcționa totuși.",
        from?.let { "Distanță aproximativă ${Math.round(km(it))} km, azimut ${Math.round(AprsGeo.bearing(it.first, it.second, lat, lon))}°." }, when (works) { true -> "Ai notat că funcționează."; false -> "Ai notat că este oprit."; null -> "Prezența în listă nu arată că stația emite acum." }).joinToString("\n") }
    /** Everything authorised at one place, for one marker on the map. */
    class Site(val lat: Double, val lon: Double, val all: List<Repeater>) { val key get() = "$lat,$lon"
        val label get() = all.first().let { it.call.ifBlank { mhz(it.listen) } } + if (all.size > 1) " +${all.size - 1}" else "" }
    companion object {
        /** Neighbours within about 1.5 km share a marker, because the positions in the list are rounded to about 1 km. */
        fun sites(l: List<Repeater>): List<Site> { val out = ArrayList<Pair<Repeater, ArrayList<Repeater>>>()
            for (r in l) { val s = out.firstOrNull { kotlin.math.abs(it.first.lat - r.lat) < .03 && AprsProtocol.distance(it.first.lat, it.first.lon, r.lat, r.lon) < 1.5 }; if (s == null) out += r to arrayListOf(r) else s.second += r }
            return out.map { (f, m) -> Site(f.lat, f.lon, m.sortedBy { it.listen }) } }
        const val ASSET = "repeaters_ro.tsv"; const val DATED = "21.12.2026"
        const val ANCOM = "https://www.ancom.ro/autorizare-ro/radioamatori/"; const val RADIOAMATOR = "https://www.radioamator.ro/"
        fun mhz(hz: Long) = HamBands.mhz(hz).let { val d = it.substringAfter('.', "").length; if (d == 0) "$it.000" else it + "0".repeat(maxOf(0, 3 - d)) }.replace('.', ',')
        fun parse(lines: Sequence<String>): List<Repeater> = lines.filter { !it.startsWith("#") }.mapNotNull { l -> val p = l.split('\t'); if (p.size != 9) return@mapNotNull null
            val tx = p[2].toLongOrNull(); val rx = p[3].toLongOrNull(); if (tx == null && rx == null) return@mapNotNull null
            Repeater(p[0], p[1], tx, rx, p[4].toDoubleOrNull() ?: return@mapNotNull null, p[5].toDoubleOrNull() ?: return@mapNotNull null, p[6], p[7], p[8] == "B") }.toList()
        const val PLACES = "repeater_places.tsv"; const val NOTES = "repeater_notes.tsv"
        /** The list with places, networks and tones. A renewed authorisation stands next to the old one: only the newest remains, with the name from either. */
        fun book(l: List<Repeater>, places: Sequence<String>, notes: Sequence<String>): List<Repeater> {
            val at = places.filter { !it.startsWith("#") }.map { it.split('\t') }.filter { it.size == 6 }.associate { (it[0].toDouble() to it[1].toDouble()) to Near(it[2], it[3].toInt(), it[4], it[5]) }
            val extra = notes.filter { !it.startsWith("#") }.map { it.split('\t') }.filter { it.size == 6 }.associateBy { Triple(it[0], it[1].toLong(), it[2].toDouble()) }
            return l.groupBy { listOf(it.call, it.tx, it.rx, it.lat, it.lon) }.values.map { g -> val r = g.maxByOrNull { it.until }!!; val n = extra[Triple(r.call, r.tx, r.lat)]; r.copy(name = r.name.ifBlank { g.firstOrNull { it.name.isNotBlank() }?.name.orEmpty() }, near = at[r.lat to r.lon], net = n?.get(3).orEmpty(), tone = n?.get(4).orEmpty(), toneBy = n?.get(5).orEmpty()) } }
        /** What the owner has corrected on the radio map wins over the list. */
        fun corrected(l: List<Repeater>, fixes: Map<String, RadioPlace>) = l.map { r -> val f = fixes[r.id] ?: return@map r; r.copy(call = f.call, name = f.name, tx = f.listen, rx = f.input, lat = f.lat, lon = f.lon, tone = f.tone, works = f.live, mine = f.id) }.filter { it.tx != null || it.rx != null }
        /** Reads files; call on a worker thread. */
        fun load(c: android.content.Context, own: Boolean = true): List<Repeater> { fun <T> lines(n: String, f: (Sequence<String>) -> T) = c.assets.open(n).bufferedReader().useLines(f)
            val raw = lines(ASSET) { parse(it) }; val l = lines(PLACES) { p -> lines(NOTES) { n -> book(raw, p, n) } }
            return if (own) corrected(l, runCatching { PlaceStore(c).all().fixes }.getOrDefault(emptyMap())) else l }
        const val NONE = "Niciun repetor din listă la mai puțin de 200 km. Lista cuprinde numai România."
        /** Voice and digital repeaters around a place; those the owner noted as stopped are left out. */
        fun near(all: List<Repeater>, from: Pair<Double, Double>, count: Int, limit: Double = 200.0) = all.filter { !it.beacon && it.kind != Kind.APRS && it.kind != Kind.BEACON && it.works != false }.map { it to it.km(from) }.filter { it.second <= limit }.sortedWith(compareBy({ it.second }, { it.first.listen })).take(count).map { it.first }
        /** Search by call sign, name or frequency; nearest first when a position is known. */
        fun pick(all: List<Repeater>, text: String, band: String?, kind: Kind?, expired: Boolean, today: String, from: Pair<Double, Double>?): List<Repeater> { val q = MetPlace.plain(text.trim()); val l = select(all, text, band, kind, expired, today, from)
            // Those at the typed town come before those that only have it in the neighbourhood.
            return if (q.isEmpty()) l else l.sortedByDescending { r -> r.near?.place?.let { MetPlace.plain(it) in q } == true } }
        private fun select(all: List<Repeater>, text: String, band: String?, kind: Kind?, expired: Boolean, today: String, from: Pair<Double, Double>?): List<Repeater> {
            return all.filter { (expired || it.valid(today)) && (band == null || HamBands.of(it.listen)?.name == band) && (kind == null || it.kind == kind) &&
                (text.isBlank() || it.has(text)) }
                .sortedWith(if (from == null) compareBy({ it.listen }, { it.call }) else compareBy({ it.km(from) }, { it.listen }))
        }
    }
}
