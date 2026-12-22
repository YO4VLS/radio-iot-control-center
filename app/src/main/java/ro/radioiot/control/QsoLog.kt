package ro.radioiot.control

import java.io.File
import java.text.Normalizer
import java.util.Locale

/** One contact. ADIF fields that the app does not edit are preserved. Names are upper case. */
data class Qso(val fields: Map<String, String>) {
    operator fun get(name: String) = fields[name].orEmpty()
    val call get() = this["CALL"].uppercase(Locale.ROOT)
    val modeName get() = this["SUBMODE"].ifBlank { this["MODE"] }
    val key get() = listOf(call, this["QSO_DATE"], this["TIME_ON"].take(4), this["BAND"].lowercase(Locale.ROOT), modeName.uppercase(Locale.ROOT)).joinToString("|")
    val sortKey get() = this["QSO_DATE"] + this["TIME_ON"].padEnd(6, '0')
}

object Adif {
    /** Lower edge, upper edge (MHz) and name from the ADIF band enumeration. */
    private val bands = listOf(
        Triple(.1357, .1378, "2190m"), Triple(.472, .479, "630m"), Triple(1.8, 2.0, "160m"), Triple(3.5, 4.0, "80m"), Triple(5.06, 5.45, "60m"),
        Triple(7.0, 7.3, "40m"), Triple(10.1, 10.15, "30m"), Triple(14.0, 14.35, "20m"), Triple(18.068, 18.168, "17m"), Triple(21.0, 21.45, "15m"),
        Triple(24.89, 24.99, "12m"), Triple(28.0, 29.7, "10m"), Triple(50.0, 54.0, "6m"), Triple(70.0, 71.0, "4m"), Triple(144.0, 148.0, "2m"),
        Triple(420.0, 450.0, "70cm"), Triple(1240.0, 1300.0, "23cm"), Triple(2300.0, 2450.0, "13cm"), Triple(5650.0, 5925.0, "6cm"), Triple(10000.0, 10500.0, "3cm"))
    fun band(mhz: Double) = bands.firstOrNull { mhz >= it.first && mhz <= it.second }?.third

    /** Label shown to the user -> ADIF MODE and SUBMODE. */
    val modes = linkedMapOf("FM" to ("FM" to ""), "SSB" to ("SSB" to ""), "CW" to ("CW" to ""), "AM" to ("AM" to ""), "FT8" to ("FT8" to ""), "FT4" to ("MFSK" to "FT4"),
        "RTTY" to ("RTTY" to ""), "PSK31" to ("PSK" to "PSK31"), "SSTV" to ("SSTV" to ""), "DMR" to ("DIGITALVOICE" to "DMR"), "C4FM" to ("DIGITALVOICE" to "C4FM"), "D-STAR" to ("DIGITALVOICE" to "DSTAR"))

    private val tag = Regex("<([A-Za-z0-9_]+)(?::([0-9]{1,7})(?::[^>]*)?)?>")
    data class Parsed(val contacts: List<Qso>, val skipped: Int)

    /** Tolerates a missing header and unknown fields; records without call, date or time are counted as skipped. */
    fun parse(text: String): Parsed {
        val out = mutableListOf<Qso>(); var skipped = 0; var fields = linkedMapOf<String, String>(); var pos = 0
        while (true) {
            val m = tag.find(text, pos) ?: break
            pos = m.range.last + 1
            val name = m.groupValues[1].uppercase(Locale.ROOT); val length = m.groupValues[2].toIntOrNull()
            when {
                name == "EOH" -> fields = linkedMapOf()
                name == "EOR" -> {
                    val q = Qso(fields); fields = linkedMapOf()
                    if (q.call.isNotBlank() && q["QSO_DATE"].matches(Regex("[0-9]{8}")) && q["TIME_ON"].matches(Regex("[0-9]{4}([0-9]{2})?"))) out += q else if (q.fields.isNotEmpty()) skipped++
                }
                length != null -> { val end = min(text.length, pos + length); if (length > 0) fields[name] = text.substring(pos, end); pos = end }
            }
        }
        if (fields["CALL"] != null) skipped++ // truncated last record
        return Parsed(out, skipped)
    }
    private fun min(a: Int, b: Int) = if (a < b) a else b

    /** ADIF strings are ASCII; diacritics are reduced to the base letter for exchange with other programs. */
    fun ascii(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").map { if (it.code in 32..126) it else '?' }.joinToString("")
    fun write(contacts: List<Qso>, version: String, exchange: Boolean): String = buildString {
        append("Radio & IoT Control Center\n<ADIF_VER:5>3.1.4 <PROGRAMID:8>RadioIoT <PROGRAMVERSION:${version.length}>$version <EOH>\n")
        contacts.forEach { q ->
            q.fields.forEach { (k, raw) -> val v = if (exchange) ascii(raw.replace(Regex("[\r\n]+"), " ")) else raw; if (v.isNotEmpty()) append("<$k:${v.length}>$v ") }
            append("<EOR>\n")
        }
    }

    private val callRx = Regex("(?=[A-Z0-9/]*[0-9])(?=[A-Z0-9/]*[A-Z])[A-Z0-9/]{3,20}")
    fun create(call: String, mhz: String, mode: String, sent: String, received: String, date: String, time: String, locator: String, name: String, comment: String, ownCall: String, ownLocator: String): Qso {
        val c = call.trim().uppercase(Locale.ROOT); require(callRx.matches(c)) { "Indicativ invalid" }
        val f = mhz.trim().replace(',', '.').toDoubleOrNull(); require(f != null && f > 0 && f.isFinite()) { "Frecvență invalidă" }
        val b = requireNotNull(band(f)) { "Frecvența nu este într-o bandă de amator cunoscută" }
        val m = requireNotNull(modes[mode]) { "Mod necunoscut" }
        val loc = locator.trim().uppercase(Locale.ROOT); require(loc.isEmpty() || HamMath.validLocator(loc)) { "Locator invalid" }
        val out = linkedMapOf("CALL" to c, "QSO_DATE" to date, "TIME_ON" to time, "BAND" to b, "FREQ" to String.format(Locale.US, "%.6f", f), "MODE" to m.first, "SUBMODE" to m.second,
            "RST_SENT" to sent.trim(), "RST_RCVD" to received.trim(), "GRIDSQUARE" to loc, "NAME" to name.trim(), "COMMENT" to comment.trim(),
            "STATION_CALLSIGN" to ownCall.trim().uppercase(Locale.ROOT), "MY_GRIDSQUARE" to ownLocator.trim().uppercase(Locale.ROOT).takeIf(HamMath::validLocator).orEmpty())
        return Qso(out.filterValues { it.isNotEmpty() })
    }
}

/** Changes one contact and keeps every field the form does not show. */
object QsoEdit {
    /** Fields that other programs derive from the callsign; they would be wrong after it is corrected. */
    private val derived = listOf("DXCC", "COUNTRY", "CQZ", "ITUZ", "CONT", "PFX", "STATE", "CNTY", "LAT", "LON", "DISTANCE")
    fun date(q: Qso) = q["QSO_DATE"].let { "${it.substring(6)}.${it.substring(4, 6)}.${it.take(4)}" }
    fun time(q: Qso) = q["TIME_ON"].let { it.take(2) + ":" + it.substring(2, 4) + if (it.length >= 6) ":" + it.substring(4, 6) else "" }
    private fun number(d: String, t: String): Pair<String, String> {
        val a = Regex("(\\d{1,2})\\.(\\d{1,2})\\.(\\d{4})").matchEntire(d.trim()); val b = Regex("(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").matchEntire(t.trim())
        require(a != null) { "Data se scrie zz.ll.aaaa" }; require(b != null) { "Ora UTC se scrie oo:mm" }
        val (day, month, year) = a.destructured; val (h, m, s) = b.destructured
        val date = runCatching { java.time.LocalDate.of(year.toInt(), month.toInt(), day.toInt()) }.getOrNull(); require(date != null && year.toInt() >= 1930) { "Dată inexistentă" }; require(h.toInt() < 24 && m.toInt() < 60 && (s.isEmpty() || s.toInt() < 60)) { "Oră inexistentă" }
        return "%04d%02d%02d".format(Locale.ROOT, date.year, date.monthValue, date.dayOfMonth) to h.padStart(2, '0') + m + s
    }
    /** [mode] null keeps the recorded mode; an empty [mhz] keeps the recorded band. */
    fun apply(q: Qso, call: String, date: String, time: String, mhz: String, mode: String?, sent: String, received: String, locator: String, name: String, comment: String): Qso {
        val (d, t) = number(date, time); val out = LinkedHashMap(q.fields); val f = mhz.trim()
        // Reuses the checks of a new contact; the band of a contact without frequency is not touched.
        val checked = Adif.create(call, f.ifEmpty { "14.000" }, mode ?: "SSB", sent, received, d, t, locator, name, comment, "", "")
        for (k in listOf("CALL", "QSO_DATE", "TIME_ON", "RST_SENT", "RST_RCVD", "GRIDSQUARE", "NAME", "COMMENT") + (if (f.isEmpty()) emptyList() else listOf("FREQ", "BAND")) + (if (mode == null) emptyList() else listOf("MODE", "SUBMODE"))) { val v = checked[k]; if (v.isEmpty()) out.remove(k) else out[k] = v }
        if (f.isEmpty()) out.remove("FREQ")
        if (checked.call != q.call) derived.forEach(out::remove) else if (checked["GRIDSQUARE"] != q["GRIDSQUARE"].uppercase(Locale.ROOT)) listOf("DISTANCE", "LAT", "LON").forEach(out::remove)
        // An end time recorded for another start is misleading.
        if (d != q["QSO_DATE"] || t.take(4) != q["TIME_ON"].take(4)) { out.remove("TIME_OFF"); out.remove("QSO_DATE_OFF") }
        return Qso(out)
    }
    fun modeLabel(q: Qso) = Adif.modes.entries.firstOrNull { it.value.first.equals(q["MODE"], true) && it.value.second.equals(q["SUBMODE"], true) }?.key
    /** The log with [old] replaced, or an error when another contact is already identical. */
    fun replace(log: List<Qso>, old: Qso, new: Qso): List<Qso> { require(log.any { it === old }) { "QSO inexistent în jurnal" }; require(log.none { it !== old && it.key == new.key }) { "Există deja un QSO identic (indicativ, dată, oră, bandă și mod)" }; return log.map { if (it === old) new else it }.sortedByDescending { it.sortKey } }
}

/** Local contact log, stored as one ADIF file and replaced atomically. */
class QsoStore(private val file: File) {
    private val backup = File(file.path + ".bak")
    /** Throws on a read error, so that an unreadable log is never overwritten as if it were empty. */
    fun load(): List<Qso> {
        val source = if (file.exists()) file else if (backup.exists()) backup else return emptyList()
        return Adif.parse(source.readText()).contacts.sortedByDescending { it.sortKey }
    }
    fun save(contacts: List<Qso>, version: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp"); tmp.writeText(Adif.write(contacts, version, false))
        check(Adif.parse(tmp.readText()).contacts.size == contacts.size) { "Verificarea jurnalului QSO a eșuat; fișierul vechi este păstrat" }
        if (file.exists()) { backup.delete(); check(file.renameTo(backup)) { "Nu pot păstra copia anterioară" } }
        check(tmp.renameTo(file)) { "Nu pot salva jurnalul QSO" }
    }
    companion object {
        /** Adds only contacts that are not already present. */
        fun merge(current: List<Qso>, incoming: List<Qso>): List<Qso> {
            val seen = current.mapTo(HashSet()) { it.key }
            return (current + incoming.filter { seen.add(it.key) }).sortedByDescending { it.sortKey }
        }
    }
}
