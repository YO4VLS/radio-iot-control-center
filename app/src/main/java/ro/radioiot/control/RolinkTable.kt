package ro.radioiot.control

import java.util.Locale

/** The public frequency table of rolink.network. The names of the people responsible are not taken over. */
data class RolinkNode(val place: String, val hz: Long, val shift: Long, val tone: String, val type: String) {
    val input get() = hz + shift
    private val way get() = if (shift == 0L) "aceeași frecvență" else "ecart ${if (shift > 0) "+" else "−"}${String.format(Locale.US, "%.4f", Math.abs(shift) / 1e6).trimEnd('0').trimEnd('.').replace('.', ',')} MHz"
    fun line() = "${Repeater.mhz(hz)} MHz • $place\n" + listOfNotNull(way, tone.takeIf { it.isNotBlank() }?.let { "ton ${it.replace('.', ',')}" }, "RoLink", type.takeIf { it.isNotBlank() }).joinToString(" • ")
    fun details(dated: String) = listOfNotNull("Asculți pe ${Repeater.mhz(hz)} MHz.", "Emiți pe ${Repeater.mhz(input)} MHz ($way).", tone.takeIf { it.isNotBlank() }?.let { "Ton la intrare: ${it.replace('.', ',')} Hz." }, type.takeIf { it.isNotBlank() }?.let { "Tip: $it." }, "Sursa: tabelul rolink.network, descărcat $dated. Nu arată dacă nodul este pornit acum și nu are coordonate.").joinToString("\n")
}

object RolinkTable {
    const val URL = "https://rolink.network/?m=ref"
    private val row = Regex("(?is)<tr\\b.*?</tr>"); private val cell = Regex("(?is)<td\\b[^>]*>(.*?)</td>"); private val tag = Regex("(?s)<[^>]*>")
    private fun text(s: String) = RadioPlaces.clean(tag.replace(s, " ").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&"), 60).replace('ş', 'ș').replace('ţ', 'ț').replace('Ş', 'Ș').replace('Ţ', 'Ț')
    private fun make(c: List<String>): RolinkNode? { if (c.size < 5) return null; val hz = c[1].replace(',', '.').toDoubleOrNull()?.let { Math.round(it * 1e6) }?.takeIf { it in 28_000_000..1_300_000_000 } ?: return null
        val shift = if (c[2].isBlank()) 0L else c[2].replace(',', '.').replace('−', '-').toDoubleOrNull()?.takeIf { Math.abs(it) < 100 }?.let { Math.round(it * 1e6) } ?: return null
        return RolinkNode(c[0].ifBlank { return null }, hz, shift, c[3].replace(',', '.').takeIf { t -> t.toDoubleOrNull()?.let { it in 60.0..260.0 } == true }.orEmpty(), c[4].take(20)) }
    /** Rows that do not look like a node are left out; a page without any is an error, so that a good list is not lost. */
    fun parse(html: String): List<RolinkNode> = row.findAll(html).mapNotNull { r -> make(cell.findAll(r.value).map { text(it.groupValues[1]) }.toList()) }.distinct().take(2000).toList().also { require(it.isNotEmpty()) { "Pagina RoLink nu mai are tabelul cunoscut" } }
    fun write(l: List<RolinkNode>) = l.joinToString("") { listOf(it.place, it.hz, it.shift, it.tone, it.type).joinToString("\t") + "\n" }
    fun read(s: String): List<RolinkNode> = s.lines().mapNotNull { r -> val c = r.split('\t'); if (c.size != 5) null else RolinkNode(c[0], c[1].toLongOrNull() ?: return@mapNotNull null, c[2].toLongOrNull() ?: return@mapNotNull null, c[3], c[4]) }
    fun pick(l: List<RolinkNode>, q: String, band: String?): List<RolinkNode> { val f = q.trim().replace(',', '.'); val w = MetPlace.plain(q).split(' ').filter { it.isNotBlank() }
        return l.filter { n -> (band == null || HamBands.of(n.hz)?.name == band) && (f.isEmpty() || HamBands.mhz(n.hz).startsWith(f) || MetPlace.plain("${n.place} rolink ${n.type}").let { t -> w.all { it in t } }) }.sortedBy { MetPlace.plain(it.place) } }
}
