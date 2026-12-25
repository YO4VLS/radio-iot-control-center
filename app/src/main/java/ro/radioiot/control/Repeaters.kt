package ro.radioiot.control

import java.util.Locale

/** One authorised repeater or beacon from the public ANCOM list. A listing proves the authorisation, not that the station is on the air. */
data class Repeater(val call: String, val name: String, val tx: Long?, val rx: Long?, val lat: Double, val lon: Double, val emission: String, val until: String, val beacon: Boolean) {
    enum class Kind(val title: String) { FM("FM"), DIGITAL("Digital"), APRS("APRS"), BEACON("Radiobalize"), OTHER("Altele") }
    /** What the receiver should be tuned to. */
    val listen get() = tx ?: rx!!
    val title get() = listOf(call, name).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "Fără indicativ în listă" }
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
        from?.let { val k = km(it); if (k < 3) "sub 3 km" else "${Math.round(k)} km spre ${AprsGeo.compass(AprsGeo.bearing(it.first, it.second, lat, lon))}" }, if (valid(today)) null else "autorizație expirată").joinToString(" • ")
    fun details(from: Pair<Double, Double>?, today: String): String { val d = until.split('-').reversed().joinToString("."); return listOfNotNull(
        tx?.let { "Emite pe ${mhz(it)} MHz: aici asculți." }, rx?.let { "Ascultă pe ${mhz(it)} MHz: aici emiți tu." }, if (beacon) null else "Diferență: ${shift()}.",
        if (swapped) "Atenție: în listă, intrarea și ieșirea par inversate față de planul IARU. Verifică ascultând pe ambele." else null,
        "Emisiune în autorizație: ${emission.ifBlank { "nespecificată" }}.", if (kind == Kind.DIGITAL) "Este digital. Lista nu spune rețeaua (DMR, C4FM, D-STAR sau altele)." else null, if (kind == Kind.FM) "Tonul CTCSS nu apare în lista ANCOM. Se află de la administratorul repetorului sau ascultându-l în SDR." else null,
        if (valid(today)) "Autorizație valabilă până la $d." else "Autorizația a expirat la $d. Poate fi oprit sau reautorizat între timp.",
        from?.let { "Distanță aproximativă ${Math.round(km(it))} km, azimut ${Math.round(AprsGeo.bearing(it.first, it.second, lat, lon))}°." }, "Prezența în listă nu arată că stația emite acum.").joinToString("\n") }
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
        /** Search by call sign, name or frequency; nearest first when a position is known. */
        fun pick(all: List<Repeater>, text: String, band: String?, kind: Kind?, expired: Boolean, today: String, from: Pair<Double, Double>?): List<Repeater> {
            val q = text.trim().uppercase(Locale.ROOT); val f = q.replace(',', '.')
            return all.filter { (expired || it.valid(today)) && (band == null || HamBands.of(it.listen)?.name == band) && (kind == null || it.kind == kind) &&
                (q.isEmpty() || q in it.call.uppercase(Locale.ROOT) || q in it.name.uppercase(Locale.ROOT) || HamBands.mhz(it.listen).startsWith(f)) }
                .sortedWith(if (from == null) compareBy({ it.listen }, { it.call }) else compareBy({ it.km(from) }, { it.listen }))
        }
    }
}
