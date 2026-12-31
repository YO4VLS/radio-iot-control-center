package ro.radioiot.control

/**
 * Reads the whole memory that an FT-857/897, FT-817 or FT-818 sends in CLONE mode and shows its channels. There is no way to send one back from here:
 * the only byte that leaves the phone is the acknowledgement of a block that arrived whole.
 * Block sizes and the places of the fields follow the public CHIRP drivers ft817, ft818 and ft857; the manuals of Yaesu do not describe them.
 */
object YaesuClone {
    /** [head] and [tail] are the blocks around the forty equal ones that hold most memories. */
    class Model(val label: String, val family: Family, private val head: List<Int>, private val tail: List<Int>, val visible: Int, val filled: Int, val memory: Int) {
        val blocks = head + List(40) { family.record * 5 } + tail; val size = blocks.sum() }
    /** [send] is the key that starts sending from the station; the other one waits for data and must not be used here. */
    enum class Family(val label: String, val record: Int, val send: String, val receive: String) { FT857("Yaesu FT-857 / FT-897", 28, "C", "A"), FT817("Yaesu FT-817 / FT-818", 26, "A", "C") }
    private val h857 = listOf(2, 82, 252, 196, 252, 196, 212, 55); private val h817 = listOf(2, 40, 208, 182, 208, 182, 198, 53); private val h818 = listOf(2, 40, 208, 208, 208, 208, 198, 53)
    val models = listOf(
        Model("FT-857 / FT-897", Family.FT857, h857, listOf(140, 140, 38, 176), 0x4a9, 0x4c4, 0x4df), Model("FT-857 / FT-897 (US)", Family.FT857, h857, listOf(140, 140, 38, 176, 140), 0x4a9, 0x4c4, 0x4df),
        Model("FT-817", Family.FT817, h817, listOf(118, 118), 0x3fd, 0x417, 0x431), Model("FT-817ND", Family.FT817, h817, listOf(118, 130), 0x3fd, 0x417, 0x431), Model("FT-817ND (US)", Family.FT817, h817, listOf(118, 130, 130), 0x3fd, 0x417, 0x431),
        Model("FT-818", Family.FT817, h818, listOf(118, 130), 0x431, 0x44b, 0x465), Model("FT-818ND (US)", Family.FT817, h818, listOf(118, 130, 130), 0x431, 0x44b, 0x465))
    class Image(val model: Model, val bytes: ByteArray)

    private const val ACK = 6
    /** One block: its number, the data and the sum of the data. Null when nothing came and [mayEnd]. */
    private fun block(w: RadioWire, n: Int, sizes: List<Int>, first: Int, mayEnd: Boolean, echo: BooleanArray, active: () -> Boolean): ByteArray? {
        val b = java.io.ByteArrayOutputStream(); var last = System.nanoTime(); val most = sizes.max() + 2; var skip = echo[0]; fun quiet() = (System.nanoTime() - last) / 1_000_000
        while (true) { check(active()) { "Oprit" }; val x = w.read(100)
            if (x.isNotEmpty()) { last = System.nanoTime(); var from = 0
                // A cable that joins both directions returns the acknowledgement before the next block.
                if (b.size() == 0 && n > 0) { if (n == 1 && x[0].toInt() == ACK) { echo[0] = true; skip = true }; if (skip) { check(x[0].toInt() == ACK) { "Blocul $n nu începe cum trebuie" }; from = 1; skip = false } }
                b.write(x, from, x.size - from); check(b.size() <= most) { "Blocul $n este prea lung; alege modelul potrivit" }; if (sizes.size == 1 && b.size() == most) break }
            else if (b.size() == 0) { if (mayEnd && quiet() > 2500) return null; check(quiet() < first) { if (n == 0) "Stația nu a trimis nimic. Verifică modul CLONE, cablul și tasta." else "Stația s-a oprit la blocul $n" } }
            else if (sizes.size > 1 && quiet() > 300 && b.size() - 2 in sizes) break
            else check(quiet() < 1500) { "Blocul $n a venit incomplet: ${b.size()} octeți" } }
        val a = b.toByteArray(); val data = a.copyOfRange(1, a.size - 1); check(a[0].toInt() and 255 == n) { "A venit blocul ${a[0].toInt() and 255} în loc de $n" }
        check(data.sumOf { it.toInt() and 255 } and 255 == a.last().toInt() and 255) { "Suma de control nu se potrivește la blocul $n" }; return data }
    /** [wait] is how long the owner has, in milliseconds, to press the key on the station. */
    fun read(w: RadioWire, family: Family, wait: Int = 90_000, active: () -> Boolean = { true }, progress: (Int, Int) -> Unit = { _, _ -> }): Image {
        // Leftovers of an earlier attempt.
        var spare = 0; while (spare++ < 20 && w.read(30).isNotEmpty()) Unit
        var left = models.filter { it.family == family }; val all = left.maxOf { it.blocks.size }; val out = java.io.ByteArrayOutputStream(); val echo = BooleanArray(1); var n = 0
        while (true) { val sizes = left.mapNotNull { it.blocks.getOrNull(n) }.distinct(); val done = left.filter { it.blocks.size == n }
            if (sizes.isEmpty()) { check(!waitsMore(w)) { "Stația trimite mai mult decât modelul ales" }; return Image(done.single(), out.toByteArray()) }
            val b = block(w, n, sizes, if (n == 0) wait else 5000, done.isNotEmpty(), echo, active) ?: return Image(done.single(), out.toByteArray())
            left = left.filter { it.blocks.getOrNull(n) == b.size }; out.write(b); w.write(byteArrayOf(ACK.toByte())); progress(++n, all) } }
    /** The echo of the last acknowledgement does not count. */
    private fun waitsMore(w: RadioWire): Boolean { var n = 0; repeat(8) { n += w.read(100).size }; return n > 1 }

    private val mark = byteArrayOf(0, -1) + "chirp".toByteArray() + byteArrayOf(0xee.toByte()) + "img".toByteArray() + byteArrayOf(0, 1)
    /** A file from here or from CHIRP, without the note that CHIRP adds at the end. */
    fun strip(b: ByteArray): ByteArray { val i = (0..b.size - mark.size).firstOrNull { p -> mark.indices.all { b[p + it] == mark[it] } }; return if (i == null) b else b.copyOf(i) }
    fun open(b: ByteArray): Image? = models.firstOrNull { it.size == b.size }?.let { Image(it, b) }

    private val modes = listOf("LSB", "USB", "CW", "CWR", "AM", "FM", "DIG", "PKT"); private val fm = listOf("5.00", "6.25", "10.00", "12.50", "15.00", "20.00", "25.00", "50.00"); private val am = listOf("2.50", "5.00", "9.00", "10.00", "12.50", "25.00"); private val ssb = listOf("1.00", "2.50", "5.00")
    private val crosses = mapOf(1 to "->Tone", 2 to "->DTCS", 4 to "Tone->", 5 to "Tone->Tone", 6 to "Tone->DTCS", 8 to "DTCS->", 9 to "DTCS->Tone", 10 to "DTCS->DTCS")
    fun channels(im: Image): ChannelCsv.Read { val b = im.bytes; val m = im.model; val wide = m.family == Family.FT857; val out = ArrayList<RadioChannel>(); val bad = ArrayList<String>(); 
        fun bit(at: Int, n: Int) = b[at + n / 8].toInt() shr (n % 8) and 1 == 1
        for (n in 0 until 200) { if (!bit(m.visible, n)) continue; val p = m.memory + n * m.family.record
            fun u(i: Int) = b[p + i].toInt() and 255
            fun long(i: Int) = (0..3).fold(0L) { a, k -> a shl 8 or u(i + k).toLong() }
            try { require(bit(m.filled, n)) { "marcat ca folosit, dar gol" }; val at = if (wide) 12 else 10; val raw = modes[u(0) and 7]; val mode = if (raw == "FM" && u(1) and 8 != 0 || raw.startsWith("CW") && u(1) and 16 != 0) "N$raw" else raw
                val duplex = if (!wide && u(1) and 32 == 0) "" else listOf("", "-", "+", "split")[u(1) shr 6]; val f = LinkedHashMap<String, String>()
                f["TStep"] = (when (raw) { "FM" -> fm.getOrNull(u(3) and 7); "AM" -> am.getOrNull(u(3) shr 3 and 7); else -> ssb.getOrNull(u(3) shr 6) }).orEmpty(); f["Skip"] = if (u(2) and 128 != 0) "S" else ""
                val t = if (wide) u(4) and 15 else u(4) and 3; var cross = ""
                val kind = if (wide && u(4) and 16 != 0) { cross = crosses[t] ?: error("ton necunoscut ($t)"); "Cross" } else if (!wide) listOf("", "Tone", "TSQL", "DTCS")[t] else when (t) { 0 -> ""; 4 -> "Tone"; 5 -> "TSQL"; 8 -> { cross = "DTCS->"; "Cross" }; 10 -> "DTCS"; else -> error("ton necunoscut ($t)") }
                // Bytes of a tone that is not in use may hold anything.
                fun tone(i: Int) = MemoryPlan.tones.getOrNull(u(i) and 63)
                fun code(i: Int) = MemoryPlan.codes.getOrNull(u(i) and 127)
                f["Tone"] = kind; if (cross.isNotEmpty()) f["CrossMode"] = cross; val sides = cross.split("->")
                fun must(s: String?) = s ?: error("ton invalid")
                if (kind == "Tone" || sides[0] == "Tone") f["rToneFreq"] = must(tone(6)); if (kind == "TSQL") f["cToneFreq"] = must(tone(6)); if (sides.getOrNull(1) == "Tone") f["cToneFreq"] = must(tone(7))
                if (kind == "DTCS" || sides[0] == "DTCS") f["DtcsCode"] = must(code(if (wide) 8 else 7)); if (sides.getOrNull(1) == "DTCS") f["RxDtcsCode"] = must(code(9))
                val name = if (u(0) and 128 == 0) "" else (0 until 8).map { u(at + 8 + it) }.takeWhile { it != 255 }.map { if (it in 32..126) it.toChar() else '*' }.joinToString("").trimEnd()
                out += RadioChannel(n + 1, name, long(at) * 10, mode, duplex, long(at + 4) * 10, listOfNotNull("IPO".takeIf { u(2) and 32 != 0 }, "ATT".takeIf { u(2) and 16 != 0 }).joinToString(" "), f).also { it.check() }
            } catch (e: RuntimeException) { bad += "Canalul ${n + 1}: ${e.message}" } }
        return ChannelCsv.Read(out, bad, 0) }
}
