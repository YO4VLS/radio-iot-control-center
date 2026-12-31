package ro.radioiot.control

import java.text.Normalizer
import java.util.Locale

/**
 * Checks and rearranges a plan of memories. Nothing here reaches a station.
 * Value lists and the limits of the models follow the public drivers of CHIRP (chirp_common, generic_csv, ft817, ft857, uvk5), not the manuals of the makers.
 */
object MemoryPlan {
    val tones = listOf(67.0, 69.3, 71.9, 74.4, 77.0, 79.7, 82.5, 85.4, 88.5, 91.5, 94.8, 97.4, 100.0, 103.5, 107.2, 110.9, 114.8, 118.8, 123.0, 127.3, 131.8, 136.5, 141.3, 146.2, 151.4, 156.7, 159.8, 162.2, 165.5, 167.9, 171.3, 173.8, 177.3, 179.9, 183.5, 186.2, 189.9, 192.8, 196.6, 199.5, 203.5, 206.5, 210.7, 218.1, 225.7, 229.1, 233.6, 241.8, 250.3, 254.1).map { "%.1f".format(Locale.US, it) }
    val codes = ("23 25 26 31 32 36 43 47 51 53 54 65 71 72 73 74 114 115 116 122 125 131 132 134 143 145 152 155 156 162 165 172 174 205 212 223 225 226 243 244 245 246 251 252 255 261 263 265 266 271 274 306 311 315 325 331 332 343 346 351 356 364 365 371 411 412 413 423 431 432 445 446 452 454 455 462 464 465 466 503 506 516 523 526 532 546 565 606 612 624 627 631 632 654 662 664 703 712 723 731 732 734 743 754").split(' ').map { it.padStart(3, '0') }
    val modes = listOf("FM", "NFM", "WFM", "AM", "NAM", "USB", "LSB", "CW", "CWR", "NCW", "NCWR", "RTTY", "RTTYR", "FSK", "FSKR", "DIG", "PKT", "DV", "DMR", "DN", "P25", "NXDN", "Auto")
    val toneModes = listOf("", "Tone", "TSQL", "DTCS", "Cross", "TSQL-R", "DTCS-R")
    val crossModes = listOf("Tone->Tone", "Tone->DTCS", "DTCS->Tone", "DTCS->DTCS", "Tone->", "DTCS->", "->Tone", "->DTCS")
    val polarities = listOf("NN", "NR", "RN", "RR")
    val duplexes = listOf("", "-", "+", "split", "off")
    val steps = listOf("1.00", "2.50", "5.00", "6.25", "9.00", "10.00", "12.50", "15.00", "20.00", "25.00", "30.00", "50.00", "100.00", "125.00", "200.00")

    /** What a model can keep. [banned] are signs its display does not take. */
    class Target(val label: String, val numbers: IntRange, val nameMax: Int, val modes: Set<String>, val toneModes: Set<String>, val crossModes: Set<String>, val duplexes: Set<String>, val bands: List<LongRange>, val banned: String = "")
    private fun yaesuBands(top: Long) = listOf(100_000L..56_000_000L, 76_000_000L..top, 420_000_000L..470_000_000L)
    private val yaesuModes = setOf("LSB", "USB", "CW", "CWR", "AM", "FM", "DIG", "PKT", "NCW", "NCWR", "NFM"); private val plain = setOf("", "Tone", "TSQL", "DTCS")
    val targets = listOf(
        Target("Yaesu FT-857 / FT-897", 1..200, 8, yaesuModes, plain + "Cross", crossModes.toSet(), setOf("", "-", "+", "split"), yaesuBands(164_000_000L), "\\{|}"),
        Target("Yaesu FT-817 / FT-818", 1..200, 8, yaesuModes, plain, emptySet(), setOf("", "-", "+", "split"), yaesuBands(154_000_000L), "\\"),
        Target("Quansheng UV-K5 original", 1..200, 10, setOf("FM", "NFM", "AM", "NAM"), plain + "Cross", crossModes.toSet() - "Tone->", setOf("", "-", "+", "off"), listOf(50_000_000L..76_000_000L, 108_000_000L..600_000_000L)))

    /** Transmit frequency, or null when the channel only receives. */
    fun transmit(c: RadioChannel): Long? = when (c.duplex) { "+" -> c.hz + c.offset; "-" -> c.hz - c.offset; "split" -> c.offset; "off" -> null; else -> c.hz }
    /** What is sent and what opens the squelch, as CHIRP reads the columns. */
    fun tone(c: RadioChannel): Pair<String, String> { val f = ChannelCsv.row(c); fun pol(i: Int) = if (f.getValue("DtcsPolarity").getOrNull(i) == 'R') "I" else "N"
        fun side(kind: String, tone: String, code: String, i: Int) = when (kind) { "Tone" -> "CTCSS ${f[tone]}"; "DTCS" -> "DCS ${f[code]}${pol(i)}"; else -> "" }
        return when (f["Tone"]) { "Tone" -> side("Tone", "rToneFreq", "", 0) to ""; "TSQL" -> side("Tone", "cToneFreq", "", 0).let { it to it }; "DTCS" -> side("DTCS", "", "DtcsCode", 0) to side("DTCS", "", "DtcsCode", 1)
            "Cross" -> f.getValue("CrossMode").split("->").let { side(it[0], "rToneFreq", "DtcsCode", 0) to side(it.getOrElse(1) { "" }, "cToneFreq", "RxDtcsCode", 1) }; else -> f.getValue("Tone").let { it to it } } }
    fun line(c: RadioChannel): String { val (tx, rx) = tone(c); val shift = when (c.duplex) { "" -> ""; "off" -> " fără TX"; "split" -> " TX ${HamBands.mhz(c.offset)}"; else -> " ${if (c.duplex == "-") "−" else "+"}${HamBands.mhz(c.offset)}" }
        val t = when { tx.isEmpty() && rx.isEmpty() -> ""; tx == rx -> " • $tx"; rx.isEmpty() -> " • $tx TX"; tx.isEmpty() -> " • $rx RX"; else -> " • $tx TX, $rx RX" }
        return "${c.number} • ${c.name.ifBlank { "—" }}\n${HamBands.mhz(c.hz)}$shift • ${c.mode}$t" }

    /** [stop] means that the file or the station would not take the channel; the others are only worth a look. */
    data class Issue(val stop: Boolean, val text: String)
    fun issues(c: RadioChannel, t: Target? = null): List<Issue> { val o = ArrayList<Issue>(); fun bad(s: String) { o += Issue(true, s) }; fun look(s: String) { o += Issue(false, s) }; val f = ChannelCsv.row(c)
        val kind = f.getValue("Tone"); val cross = f.getValue("CrossMode"); val sides = if (kind == "Cross") cross.split("->") else emptyList()
        if (kind !in toneModes) bad("Tip de ton necunoscut: $kind")
        if (kind == "Cross" && cross !in crossModes) bad("Combinație de tonuri necunoscută: $cross")
        val used = buildList { if (kind == "Tone" || sides.getOrNull(0) == "Tone") add("rToneFreq"); if (kind.startsWith("TSQL") || sides.getOrNull(1) == "Tone") add("cToneFreq") }
        used.forEach { k -> val v = f.getValue(k).toDoubleOrNull(); if (v == null) bad("Ton CTCSS invalid: ${f[k]}") else if ("%.1f".format(Locale.US, v) !in tones) look("Ton CTCSS neobișnuit: ${f[k]} Hz") }
        val dcs = buildList { if (kind.startsWith("DTCS") || sides.getOrNull(0) == "DTCS") add("DtcsCode"); if (sides.getOrNull(1) == "DTCS") add("RxDtcsCode") }
        dcs.forEach { k -> if (f.getValue(k).padStart(3, '0') !in codes) bad("Cod DCS necunoscut: ${f[k]}") }; if (dcs.isNotEmpty() && f["DtcsPolarity"] !in polarities) bad("Polaritate DCS invalidă: ${f["DtcsPolarity"]}")
        if (f.getValue("TStep").toDoubleOrNull() == null) bad("Pas invalid: ${f["TStep"]}"); if (f.getValue("Skip") !in listOf("", "S", "P")) bad("Marcaj de scanare invalid: ${f["Skip"]}")
        if (!Regex("\\s*[0-9]+(\\.[0-9]+)?\\s*[Ww]?\\s*").matches(f.getValue("Power"))) bad("Putere invalidă: ${f["Power"]}")
        val tx = transmit(c); if (tx != null) { if (tx <= 0) bad("Frecvența de emisie nu este posibilă") else if (HamBands.of(tx) == null) look("Emisia pe ${HamBands.mhz(tx)} MHz iese din benzile de radioamatori") }
        if (c.duplex in listOf("+", "-") && c.offset == 0L) look("Are sens de decalaj, dar decalajul este zero")
        if (t != null) {
            if (c.number !in t.numbers) bad("Numărul trebuie să fie ${t.numbers.first}–${t.numbers.last}")
            if (c.name.length > t.nameMax) bad("Numele are ${c.name.length} semne; încap ${t.nameMax}"); c.name.filter { it.code !in 32..126 || it in t.banned }.let { if (it.isNotEmpty()) bad("Semne nepermise în nume: $it") }
            if (c.mode !in t.modes) bad("Modul ${c.mode} nu există"); if (c.duplex !in t.duplexes) bad(if (c.duplex == "off") "Nu se poate opri emisia pe canal" else "Decalajul ${c.duplex} nu există")
            if (kind in toneModes && kind !in t.toneModes) bad("Tonul $kind nu există") else if (kind == "Cross" && cross in crossModes && cross !in t.crossModes) bad("Combinația de tonuri $cross nu există")
            if (t.bands.none { c.hz in it }) bad("Recepția pe ${HamBands.mhz(c.hz)} MHz nu este acoperită"); if (tx != null && tx > 0 && tx != c.hz && t.bands.none { tx in it }) bad("Emisia pe ${HamBands.mhz(tx)} MHz nu este acoperită") }
        return o }

    private val dressing = setOf("Location", "Name", "Comment")
    /** The same settings, whatever the number, the name and the comment are. */
    private fun works(c: RadioChannel) = ChannelCsv.row(c).filterKeys { it !in dressing }
    /** Pairs that would be the same memory twice. */
    fun twins(l: List<RadioChannel>): List<List<RadioChannel>> = l.groupBy { works(it) }.values.filter { it.size > 1 }

    /** ASCII letters without marks, as long as [t] can show. */
    fun shortName(s: String, t: Target): String = Normalizer.normalize(s, Normalizer.Form.NFD).filter { it.code in 32..126 && it !in t.banned }.trim().take(t.nameMax).trim()

    class Diff(val added: List<RadioChannel>, val changed: List<Pair<RadioChannel, RadioChannel>>, val gone: List<RadioChannel>, val same: Int)
    fun diff(old: List<RadioChannel>, new: List<RadioChannel>): Diff { val o = old.associateBy { it.number }; val n = new.associateBy { it.number }; val both = new.mapNotNull { c -> o[c.number]?.let { it to c } }
        return Diff(new.filter { it.number !in o }, both.filter { (a, b) -> ChannelCsv.row(a) != ChannelCsv.row(b) }, old.filter { it.number !in n }, both.count { (a, b) -> ChannelCsv.row(a) == ChannelCsv.row(b) }) }
    fun free(taken: Set<Int>, from: Int = 1): Int = (from..ChannelCsv.LAST).firstOrNull { it !in taken } ?: error("Nu mai este niciun număr liber")
    /** Channels already in the plan are left out; a taken number is never overwritten. Returns the plan, how many were added and how many of them got another number. */
    fun add(old: List<RadioChannel>, new: List<RadioChannel>): Triple<List<RadioChannel>, Int, Int> { val out = old.toMutableList(); val taken = old.map { it.number }.toHashSet(); val known = old.map { works(it) to it.name }.toHashSet(); var added = 0; var moved = 0
        // Those that keep their number go first, so that a moved one does not take it.
        val fresh = new.filter { known.add(works(it) to it.name) }; val (keep, move) = fresh.partition { taken.add(it.number) }
        keep.forEach { out += it; added++ }; move.forEach { val n = free(taken); taken += n; out += it.copy(number = n); added++; moved++ }; return Triple(out, added, moved) }
    fun renumber(l: List<RadioChannel>, from: Int): List<RadioChannel> { require(from >= 0 && from + l.size - 1 <= ChannelCsv.LAST) { "Numerele trec de ${ChannelCsv.LAST}" }; return l.mapIndexed { i, c -> c.copy(number = from + i) } }
    /** A taken number changes places. */
    fun move(l: List<RadioChannel>, from: Int, to: Int): List<RadioChannel> { require(to in 0..ChannelCsv.LAST) { "Număr de canal 0–${ChannelCsv.LAST}" }; return l.map { when (it.number) { from -> it.copy(number = to); to -> it.copy(number = from); else -> it } } }
    fun find(l: List<RadioChannel>, q: String): List<RadioChannel> { val w = q.trim().lowercase(Locale.ROOT).replace(',', '.').split(' ').filter { it.isNotEmpty() }; return l.filter { c -> val s = (line(c) + " " + c.comment).lowercase(Locale.ROOT); w.all { it in s } }.sortedBy { it.number } }
}
