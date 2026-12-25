package ro.radioiot.control

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** One cell as the modem reports it; a value the modem does not give is null, never zero. */
data class CellReading(val tech: String, val active: Boolean, val operator: String, val dbm: Int?, val rsrq: Int?, val sinr: Int?,
    val band: Int?, val channel: Int?, val pci: Int?, val id: Long?, val tac: Int?, val ta: Int?, val at: Long = 0,
    /** Country and network code sent by the cell, for example 226-10; [extra] holds rarer values, already named. */
    val plmn: String = "", val extra: Map<String, String> = emptyMap())

/** Turns modem numbers into words. The limits are common guidance, not a standard: they differ between makers and operators. */
object CellExplain {
    private val ro = Locale.forLanguageTag("ro-RO")
    private fun wide(tech: String) = tech.startsWith("4G") || tech.startsWith("5G")
    /** Lower limits of "slab", "acceptabil", "bun" and "excelent". 4G/5G report one reference signal, 2G/3G a wider power. */
    fun limits(tech: String) = if (wide(tech)) intArrayOf(-110, -100, -90, -80) else intArrayOf(-105, -95, -85, -70)
    fun range(tech: String) = if (wide(tech)) -125 to -65 else -115 to -50
    fun level(tech: String, dbm: Int) = limits(tech).count { dbm >= it }
    fun word(level: Int) = listOf("Foarte slab", "Slab", "Acceptabil", "Bun", "Excelent")[level.coerceIn(0, 4)]
    fun meaning(level: Int) = listOf(
        "Legătura se poate pierde. Încearcă lângă o fereastră sau afară; bateria se consumă mai repede.",
        "Internet mai lent și apeluri care se pot întrerupe. Lângă o fereastră poate fi mai bine.",
        "Apelurile merg de obicei; internetul poate încetini în clădiri.",
        "Suficient pentru apeluri, video și internet.",
        "Telefonul aude foarte bine antena.")[level.coerceIn(0, 4)]
    /** Signal cleanliness: SINR when the modem gives it, otherwise RSRQ. Null when neither is known. */
    fun quality(c: CellReading): String? = when {
        !wide(c.tech) -> null
        c.sinr != null -> when { c.sinr >= 20 -> "foarte curat"; c.sinr >= 13 -> "curat"; c.sinr >= 0 -> "zgomot moderat"; else -> "acoperit de zgomot sau de alte antene" }
        c.rsrq != null -> when { c.rsrq >= -10 -> "foarte bună"; c.rsrq >= -15 -> "bună"; c.rsrq >= -20 -> "scăzută: rețea aglomerată sau interferențe"; else -> "foarte scăzută: rețea aglomerată sau interferențe" }
        else -> null
    }
    // 3GPP TS 36.101 table 5.7.3-1: band, lowest downlink MHz, channel offset, last channel, usual name.
    private class Lte(val band: Int, val low: Double, val offset: Int, val last: Int, val name: Int)
    private val lte = listOf(Lte(1, 2110.0, 0, 599, 2100), Lte(3, 1805.0, 1200, 1949, 1800), Lte(7, 2620.0, 2750, 3449, 2600), Lte(8, 925.0, 3450, 3799, 900),
        Lte(20, 791.0, 6150, 6449, 800), Lte(28, 758.0, 9210, 9659, 700), Lte(38, 2570.0, 37750, 38249, 2600), Lte(40, 2300.0, 38650, 39649, 2300))
    private val nr = mapOf(1 to 2100, 3 to 1800, 7 to 2600, 8 to 900, 20 to 800, 28 to 700, 38 to 2600, 40 to 2300, 77 to 3700, 78 to 3500, 258 to 26000)
    fun lteBand(channel: Int) = lte.firstOrNull { channel in it.offset..it.last }?.band
    /** Downlink frequency in MHz from the channel number; null for a band outside the table. */
    fun frequency(tech: String, channel: Int?): Double? { val n = channel ?: return null; return when {
        tech.startsWith("4G") -> lte.firstOrNull { n in it.offset..it.last }?.let { it.low + 0.1 * (n - it.offset) }
        // TS 38.104 global raster.
        tech.startsWith("5G") -> when (n) { in 1..599_999 -> n * 0.005; in 600_000..2_016_666 -> 3000 + (n - 600_000) * 0.015; in 2_016_667..3_279_165 -> 24250.08 + (n - 2_016_667) * 0.06; else -> null }
        tech.startsWith("3G") -> if (n in 10562..10838 || n in 2937..3088) (if (n > 10000) n / 5.0 else 340 + n / 5.0) else null
        tech.startsWith("2G") -> when (n) { in 1..124 -> 935 + 0.2 * n; in 975..1023 -> 935 + 0.2 * (n - 1024); in 512..885 -> 1805.2 + 0.2 * (n - 512); else -> null }
        else -> null } }
    private fun nominal(c: CellReading): Int? { val b = c.band ?: if (c.tech.startsWith("4G")) c.channel?.let(::lteBand) else null
        return b?.let { if (c.tech.startsWith("5G")) nr[it] else lte.firstOrNull { l -> l.band == it }?.name } ?: frequency(c.tech, c.channel)?.roundToInt() }
    fun band(c: CellReading): String { val b = c.band ?: if (c.tech.startsWith("4G")) c.channel?.let(::lteBand) else null
        return listOfNotNull(b?.let { (if (c.tech.startsWith("5G")) "n" else "B") + it }, nominal(c)?.let { "$it MHz" }).joinToString(" • ") }
    fun bandMeaning(c: CellReading): String? = nominal(c)?.let { when { it < 1000 -> "ajunge departe și pătrunde bine în clădiri, cu viteză mai mică"; it <= 2200 -> "echilibru între acoperire și viteză"; else -> "viteză mare, dar pătrunde mai greu în clădiri" } }
    /** The modem gives distance in steps of about 78 m, only while it is transmitting; reflections make it longer. */
    fun distance(c: CellReading): String? { val m = (if (c.tech.startsWith("4G")) c.ta else null)?.let(DiagnosticMath::lteDistance) ?: return null
        return if (m < 100) "sub 100 m" else if (m < 1000) "aprox. ${(m / 50).roundToInt() * 50} m" else String.format(ro, "aprox. %.1f km", m / 1000) }
    /** LTE cell identity holds the base station number and, in the last 8 bits, the sector. */
    fun site(c: CellReading): String? = c.id?.takeIf { c.tech.startsWith("4G") && it > 0 }?.let { "stația ${it shr 8}, sectorul ${it and 255}" }
    // Mobile codes of the Romanian networks; others are shown as numbers.
    private val romanian = mapOf("226-01" to "Vodafone", "226-03" to "Telekom", "226-05" to "Digi", "226-06" to "Telekom", "226-10" to "Orange")
    fun plmn(code: String) = if (code.length in 5..6 && code.all(Char::isDigit)) code.take(3) + "-" + code.drop(3) else ""
    fun network(plmn: String) = romanian[plmn]?.let { "$it ($plmn)" } ?: plmn
    /** A stable name for one cell; neighbours without identity are known only by channel and physical number. */
    fun identity(c: CellReading) = listOfNotNull(c.plmn.ifBlank { null }, c.id?.let { "celula $it" }, c.channel?.let { "canal $it" }, c.pci?.let { "PCI $it" }).joinToString(" ")
    fun key(c: CellReading) = if (c.id != null) "cell:${c.tech.take(2)}:${c.plmn}:${c.id}" else "cell:${c.tech.take(2)}:${c.channel ?: 0}:${c.pci ?: 0}"
    fun counts(l: List<CellReading>) = listOf("5G", "4G", "3G", "2G").joinToString(" • ") { g -> "$g: ${l.count { it.tech.startsWith(g) }}" }
    /** Why the name on the cell can differ from the name on the SIM. */
    fun mismatch(sim: String, cell: String, roaming: Boolean, modems: Int, shared: String = "", registered: String = ""): String? {
        val a = sim.trim().lowercase(); val b = cell.trim().lowercase(); if (a.isBlank() || b.isBlank() || a in b || b in a) return null
        return "SIM-ul este $sim, dar celula se anunță $cell. Numele vine din rețea, nu îl alege aplicația. " + (if (shared.isNotBlank() && shared.split(",").any { val n = it.substringBefore(" (").trim().lowercase(); n.length > 2 && n in a }) "Aceeași antenă anunță și rețeaua SIM-ului tău, deci este folosită în comun de operatori." else if (roaming) "Android raportează roaming." else if (alike(sim, registered)) "Telefonul este înregistrat în $registered, fără roaming, deci abonamentul tău funcționează normal. Cel mai probabil antena este folosită în comun de operatori și se prezintă cu numele celuilalt; Android nu confirmă acest lucru." else "Cauze posibile: " + (if (modems > 1) "al doilea SIM, " else "") + "antenă folosită în comun de mai mulți operatori sau roaming național.") }
    /** Names such as "Vodafone RO" and "Vodafone" are the same network. */
    fun alike(x: String, y: String): Boolean { val a = short(x).lowercase(); val b = short(y).lowercase(); return a.isNotBlank() && b.isNotBlank() && (a in b || b in a) }
    private fun short(s: String) = s.trim().removePrefix("RO ").removeSuffix(" RO").trim()
    /** The title names the network that serves the phone; the name sent by the cell is shown separately when it differs. */
    fun connected(tech: String, registered: String, cell: String) = when {
        registered.isBlank() -> listOf("Conectat", tech, cell).filter { it.isNotBlank() }.joinToString(" • ")
        cell.isBlank() || alike(registered, cell) -> "Conectat la ${short(registered)} • $tech"
        else -> "Conectat la ${short(registered)} • $tech\nprin antenă anunțată ca ${short(cell)}"
    }
    fun primary(l: List<CellReading>) = l.filter { it.active && it.dbm != null }.let { a -> a.firstOrNull { it.tech.startsWith("5G") } ?: a.firstOrNull() }
    /** Only cells of the same technology and channel are comparable. */
    fun neighbours(p: CellReading, l: List<CellReading>): String { val n = l.filter { !it.active && it.dbm != null }; if (n.isEmpty()) return "Modemul nu raportează alte celule în jur."
        val best = n.filter { it.tech == p.tech && it.channel == p.channel }.maxByOrNull { it.dbm!! }; val d = if (best == null || p.dbm == null) null else best.dbm!! - p.dbm
        return (if (n.size == 1) "Se mai aude o celulă." else "Se mai aud ${n.size} celule.") + when { d == null -> ""; d > 3 -> " Una este mai puternică cu $d dB; telefonul poate trece pe ea."; abs(d) <= 3 -> " Una se aude aproape la fel de tare, deci telefonul poate comuta între ele."; else -> " Cea activă este cea mai puternică pe canalul ei, cu ${-d} dB." } }
}
