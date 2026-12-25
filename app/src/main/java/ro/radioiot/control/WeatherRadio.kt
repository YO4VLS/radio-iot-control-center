package ro.radioiot.control

import kotlin.math.*

/** Decoded message of a weather sensor. [checked] says how the data was verified: checksum, or only repeats and fixed bits. */
data class SensorFrame(val model: String, val id: Int, val channel: Int?, val batteryOk: Boolean?, val checked: Boolean, val temperature: Double? = null, val humidity: Double? = null, val pressure: Double? = null,
    val wind: Double? = null, val gust: Double? = null, val direction: Double? = null, val rain: Double? = null) {
    val name get() = "$model / ${id.toUInt()}" + (channel?.let { " / canal $it" } ?: "")
    fun line(): String { fun f(v: Double, d: Int = 1) = String.format(java.util.Locale.US, "%.${d}f", v).replace('.', ',')
        return "$model • ID ${id.toUInt()}" + listOfNotNull(channel?.let { "canal $it" }, temperature?.let { f(it) + " °C" }, humidity?.let { f(it, 0) + " %" }, pressure?.let { f(it) + " hPa" }, wind?.let { "vânt ${f(it)} m/s" }, gust?.let { "rafală ${f(it)} m/s" },
            direction?.let { "din ${f(it, 0)}°" }, rain?.let { "ploaie ${f(it)} mm" }, if (batteryOk == false) "baterie descărcată" else null, if (checked) "sumă de control corectă" else "fără sumă de control").joinToString("") { " • $it" } }
    fun readings(source: String, now: Long): List<WeatherReading> = listOfNotNull(temperature?.let { Triple(name, "temperature", it) to "°C" }, humidity?.let { Triple(name, "humidity", it) to "%" }, pressure?.let { Triple(name, "pressure", it) to "hPa" },
        wind?.let { Triple(name, "wind_avg", it) to "m/s" }, gust?.let { Triple("$name / rafală", "wind_gust", it) to "m/s" }, rain?.let { Triple(name, "rain", it) to "mm" }).mapNotNull { (t, u) -> WeatherData.normalize(source, t.first, t.second, t.third, u, now) }
}

/** Bit rows, most significant bit first. */
class BitRow(val bits: BooleanArray) {
    val size get() = bits.size
    fun value(from: Int, count: Int): Int { var v = 0; for (i in from until from + count) v = v shl 1 or (if (bits[i]) 1 else 0); return v }
    fun bytes(from: Int, count: Int) = IntArray(count) { value(from + it * 8, 8) }
    fun same(o: BitRow) = bits.contentEquals(o.bits)
}

/** Message layouts of common 433 and 868 MHz weather sensors. Written for this application from the protocol descriptions of the rtl_433 project. */
object SensorProtocols {
    /** CRC-8, polynomial x8+x5+x4+1. */
    fun crc8(b: IntArray, count: Int, start: Int = 0): Int { var c = start; for (i in 0 until count) { c = c xor b[i]; repeat(8) { c = if (c and 128 != 0) (c shl 1 xor 0x31) and 255 else c shl 1 and 255 } }; return c }
    private fun signed12(v: Int) = if (v and 0x800 != 0) v - 4096 else v
    private fun fahrenheit(raw: Int) = ((raw - 900) * .1 - 32) * 5 / 9
    private fun plausible(t: Double) = t in -45.0..60.0

    /** Bits carried by the pause after each pulse. */
    fun pauses(p: List<Pair<Int, Int>>, short: Int, long: Int, limit: Int): List<BitRow> { val rows = ArrayList<BitRow>(); val row = ArrayList<Boolean>(); fun end() { if (row.size >= 24) rows += BitRow(row.toBooleanArray()); row.clear() }
        for ((h, l) in p) { if (h !in 150..1000 || l > limit || l < short / 2) end() else row += l > (short + long) / 2 }; end(); return rows }
    /** Bits carried by the width of each pulse; a long pulse is 1. */
    fun widths(p: List<Pair<Int, Int>>, short: Int, long: Int, sync: Int, limit: Int): List<BitRow> { val rows = ArrayList<BitRow>(); val row = ArrayList<Boolean>(); fun end() { if (row.size >= 24) rows += BitRow(row.toBooleanArray()); row.clear() }
        for ((h, l) in p) { if (h < short / 2 || h > sync) { end(); continue }; row += h > (short + long) / 2; if (l > limit) end() }; end(); return rows }
    private fun repeated(rows: List<BitRow>, times: Int, sizes: IntRange) = rows.firstOrNull { r -> r.size in sizes && rows.count { it.same(r) } >= times }

    fun rubicson(b: IntArray) = crc8(intArrayOf(b[0], b[1], b[2], b[3] and 0xf0, b[3] and 15 shl 4 or (b[4] shr 4)), 5, 0x6c) == 0
    private fun nexus(rows: List<BitRow>): SensorFrame? { val r = repeated(rows, 3, 36..38) ?: return null; val b = IntArray(5) { if (it < 4) r.value(it * 8, 8) else r.value(32, 4) shl 4 }
        if (b[3] and 0xf0 != 0xf0 || b[1] and 0x30 == 0x30 || b[0] == 0 && b[2] == 0) return null
        val t = signed12(b[1] and 15 shl 8 or b[2]) * .1; val channel = (b[1] shr 4 and 3) + 1; if (!plausible(t)) return null
        if (rubicson(b)) return SensorFrame("Rubicson", b[0], channel, b[1] and 128 != 0, true, t)
        if (r.size > 37) return null; val h = b[3] and 15 shl 4 or (b[4] shr 4); if (h > 100) return null
        return SensorFrame(if (h == 0) "Nexus-T" else "Nexus-TH", b[0], channel, b[1] and 128 != 0, false, t, h.takeIf { it > 0 }?.toDouble()) }
    private fun prologue(rows: List<BitRow>): SensorFrame? { val r = repeated(rows, 4, 36..37) ?: return null; val type = r.value(0, 4); if (type != 9 && type != 5) return null
        val t = signed12(r.value(16, 12)) * .1; val h = r.value(28, 8); if (!plausible(t) || h != 0xcc && h > 100) return null
        return SensorFrame("Prologue", r.value(4, 8), r.value(14, 2) + 1, r.bits[12], false, t, h.takeIf { it != 0xcc }?.toDouble()) }
    private fun infactory(rows: List<BitRow>): SensorFrame? { for (r in rows) { if (r.size !in 40..42) continue; val b = r.bytes(0, 5); val channel = b[4] and 3; if (channel == 0) continue
            val m = intArrayOf(b[0], b[1] and 15 or (b[4] and 15 shl 4), b[2], b[3]); var c = 0; for (x in m) { c = c xor x; repeat(8) { c = if (c and 128 != 0) (c shl 1 xor 0x30) and 255 else c shl 1 and 255 } }
            if (c shr 4 xor (b[4] shr 4) != b[1] shr 4) continue; val low = b[4] shr 4; val h = (b[3] and 15) * 10 + low; val t = fahrenheit(b[2] shl 4 or (b[3] shr 4))
            if (low > 9 || h !in 10..100 || !plausible(t) || rows.count { it.size == r.size && it.same(r) } < 2) continue; return SensorFrame("inFactory", b[0], channel, b[1] and 4 == 0, false, t, h.toDouble()) }; return null }
    private fun bresser3(rows: List<BitRow>): SensorFrame? { val r = repeated(rows, 3, 40..42) ?: return null; val b = r.bytes(0, 5); if (b[0] + b[1] + b[2] + b[3] and 255 != b[4] || b.all { it == 0 }) return null
        val channel = b[1] shr 4 and 3; val t = fahrenheit(b[1] and 15 shl 8 or b[2]); if (channel == 0 || b[3] > 100 || !plausible(t)) return null
        return SensorFrame("Bresser 3CH", b[0], channel, b[1] and 128 == 0, true, t, b[3].toDouble()) }
    /** Reflected digest used by LaCrosse TX141TH: generator 0x31, key 0xf4. */
    fun digest(b: IntArray, count: Int): Int { var key = 0xf4; var sum = 0; for (k in count - 1 downTo 0) for (i in 0..7) { if (b[k] shr i and 1 == 1) sum = sum xor key; key = if (key and 128 != 0) key shl 1 and 255 xor 0x31 else key shl 1 and 255 }; return sum }
    private fun lacrosse(rows: List<BitRow>): SensorFrame? { val r = rows.firstOrNull { x -> x.size in 40..41 && rows.count { it.same(x) } >= 2 } ?: return null; val b = r.bytes(0, 5); if (digest(b, 4) != b[4] || b[0] == 0) return null
        val t = ((b[1] and 15 shl 8 or b[2]) - 500) * .1; if (b[3] !in 1..100 || !plausible(t)) return null
        return SensorFrame("LaCrosse TX141TH", b[0], b[1] shr 4 and 3, b[1] and 128 == 0, true, t, b[3].toDouble()) }
    private fun lacrosseW(rows: List<BitRow>): SensorFrame? { val r = rows.firstOrNull { x -> x.size in 64..65 && rows.count { it.same(x) } >= 2 } ?: return null; val b = r.bytes(0, 8); if (b[0] shr 3 != 1 || crc8(b, 8) != 0) return null
        val id = b[0] and 7 shl 16 or (b[1] shl 8) or b[2]; val x = b[4] shl 4 or (b[5] shr 4); val y = b[5] and 15 shl 8 or b[6]; val channel = b[3] shr 4 and 3; val ok = b[3] and 128 == 0
        return when (b[3] and 15) { 1 -> if (y > 100 || !plausible((x - 500) * .1)) null else SensorFrame("LaCrosse TX141W", id, channel, ok, true, (x - 500) * .1, y.toDouble()); 2 -> SensorFrame("LaCrosse TX141W", id, channel, ok, true, wind = x * .1 / 3.6, direction = y.toDouble().takeIf { it <= 360 }); else -> null } }
    private fun wh1080(rows: List<BitRow>): SensorFrame? { for (x in rows) { val start = when (x.size) { 88 -> 8; 87 -> 7; else -> continue }; val r = BitRow(BooleanArray(x.size) { !x.bits[it] }); if ((0 until start).any { !r.bits[it] }) continue; val b = r.bytes(start, 10); if (crc8(b, 10) != 0 || b[0] shr 4 != 10) continue
            val t = ((b[1] and 3 shl 8 or b[2]) - 400) * .1; if (b[3] > 100 || !plausible(t)) continue
            return SensorFrame("Stație WH1080", b[0] and 15 shl 4 or (b[1] shr 4), null, b[8] shr 4 != 1, true, t, b[3].toDouble(), null, b[4] * .34, b[5] * .34, (b[8] and 15) * 22.5, (b[6] and 15 shl 8 or b[7]) * .3) }; return null }
    private val oregonModels = mapOf(0x1d20 to "Oregon THGR122N", 0x1d30 to "Oregon THGR968", 0xf824 to "Oregon THGR810", 0xf8b4 to "Oregon THGR810", 0xec40 to "Oregon THN132N", 0xc844 to "Oregon THN802")
    /** Oregon Scientific 2.1 and 3: Manchester at 1024 Hz; version 2.1 sends every bit twice, the second time inverted. */
    fun oregon(p: List<Pair<Int, Int>>): SensorFrame? {
        val chips = ArrayList<Boolean>(); fun scan(): SensorFrame? { if (chips.size < 120) return null
            for (a in 0..1) { val one = halve(chips.toBooleanArray(), a); oregonBits(one)?.let { return it }; for (b in 0..1) oregonBits(halve(one, b))?.let { return it } }; return null }
        for ((h, l) in p) { if (h !in 180..1250) { scan()?.let { return it }; chips.clear(); continue }; repeat(if (h > 700) 2 else 1) { chips += true }; if (l > 1500) { repeat(2) { chips += false }; scan()?.let { return it }; chips.clear() } else repeat(if (l > 760) 2 else 1) { chips += false } }
        return scan() }
    private fun halve(b: BooleanArray, from: Int) = BooleanArray((b.size - from) / 2) { b[from + it * 2] }
    private fun oregonBits(bits: BooleanArray): SensorFrame? { for (flip in listOf(false, true)) for (s in 0..bits.size - 56) { fun n(i: Int): Int { var v = 0; for (k in 0..3) { val at = s + i * 4 + k; if (at < bits.size && bits[at] != flip) v = v or (1 shl k) }; return v }
            val name = oregonModels[n(0) shl 12 or (n(1) shl 8) or (n(2) shl 4) or n(3)] ?: continue; val both = !name.contains("THN"); val end = if (both) 15 else 12; if (s + (end + 2) * 4 > bits.size + 1) continue
            if ((0 until end).sumOf { n(it) } and 255 != (n(end) or (n(end + 1) shl 4)) || (8..10).any { n(it) > 9 } || both && (n(12) > 9 || n(13) > 9)) continue
            val t = (n(10) * 100 + n(9) * 10 + n(8)) * .1 * (if (n(11) and 8 != 0) -1 else 1); if (!plausible(t)) continue; return SensorFrame(name, n(5) or (n(6) shl 4), n(4), n(7) and 4 == 0, true, t, if (both) n(13) * 10.0 + n(12) else null) }; return null }
    /** Fine Offset sends 1 as a short pulse, so the rows are inverted here. */
    private fun fineOffset(rows: List<BitRow>): SensorFrame? { for (x in rows) { val r = BitRow(BooleanArray(x.size) { !x.bits[it] }); val start = when (r.size) { 48 -> 8; 47, 55 -> 7; 49 -> 9; else -> continue }
            if ((0 until minOf(start, 7)).any { !r.bits[it] }) continue; val b = r.bytes(start, if (r.size == 55) 6 else 5); if (crc8(b, 4) != b[4] || b[0] shr 4 != 4) continue
            if (r.size == 55 && b.take(5).sum() and 255 != b[5]) continue; val raw = b[1] and 15 shl 8 or b[2]; val signed = (if (raw and 0x800 != 0) -(raw and 0x7ff) else raw) * .1; val offset = (raw - 400) * .1
            val shifted = r.size == 47; val t = if (shifted && offset in -40.0..60.0) offset else if (r.size == 55 && b[3] == 255) ((raw and 0x7ff) - 400) * .1 else signed; if (!plausible(t) || b[3] != 255 && b[3] > 100) continue
            return SensorFrame(when (r.size) { 48 -> "Fine Offset WH2"; 55 -> "Fine Offset WH2A"; 47 -> if (offset in -40.0..60.0) "Fine Offset WH5" else "Rosenborg 66796"; else -> "Fine Offset (Telldus)" }, b[0] and 15 shl 4 or (b[1] shr 4), null, null, true, t, b[3].takeIf { it != 255 }?.toDouble()) }; return null }

    /** On/off keyed message: pulse and following pause, in microseconds. */
    fun pulses(p: List<Pair<Int, Int>>): SensorFrame? { if (p.size < 24) return null
        return pauses(p, 1000, 2000, 3000).let { if (it.isEmpty()) null else nexus(it) } ?: pauses(p, 2000, 4000, 7000).let { if (it.isEmpty()) null else prologue(it) } ?: pauses(p, 2000, 4000, 5000).let { if (it.isEmpty()) null else infactory(it) }
            ?: widths(p, 250, 500, 640, 620).let { if (it.isEmpty()) null else bresser3(it) ?: lacrosse(it) ?: lacrosseW(it) } ?: widths(p, 208, 417, 625, 625).let { if (it.isEmpty()) null else lacrosse(it) } ?: widths(p, 500, 1500, 2100, 1200).let { if (it.isEmpty()) null else fineOffset(it) ?: wh1080(it) } ?: oregon(p) }

    private val sync = BooleanArray(24) { 0xaa2dd4 shr (23 - it) and 1 == 1 }
    fun starts(r: BitRow): List<Int> = (0..r.size - 24).filter { s -> sync.indices.all { r.bits[s + it] == sync[it] } }.map { it + 24 }
    /** Fine Offset / Ecowitt / Misol weather stations, 58 µs per bit. */
    fun ecowitt(r: BitRow): SensorFrame? { for (s in starts(r)) {
            if (r.size - s >= 136) { val b = r.bytes(s, 17); if (b[0] == 0x24 && crc8(b, 16) == 0 && b.take(16).sum() and 255 == b[16]) { val big = r.size - s - 136 >= 8 || s >= 61; val step = if (big) .51 else 1.12
                val t = (b[3] and 7 shl 8 or b[4]); val w = b[6] or (b[3] and 16 shl 4); val d = b[2] or (b[3] and 128 shl 1)
                var hpa: Double? = null; if (r.size - s >= 200) { val x = r.bytes(s, 25); val p = x[17] shl 16 or (x[18] shl 8) or x[19]; if (crc8(x, 24) == 0 && x.take(24).sum() and 255 == x[24] && p < 0x1ffff) hpa = p * .01 }
                return SensorFrame(if (big) "Ecowitt WH65/WS69" else "Ecowitt WH24", b[1], null, b[3] and 8 == 0, true, if (t == 0x7ff) null else (t - 400) * .1, b[5].takeIf { it <= 100 }?.toDouble(), hpa,
                    if (w == 0x1ff) null else w / 8.0 * step, if (b[7] == 255) null else b[7] * step, if (d == 0x1ff) null else d.toDouble(), (b[8] shl 8 or b[9]) * (if (big) .254 else .3)) } }
            if (r.size - s >= 56) { val b = r.bytes(s, 7); if ((b[0] == 0x30 || b[0] == 0x37) && crc8(b, 6) == 0 && b.take(6).sum() and 255 == b[6]) { val t = ((b[2] and 3 shl 8 or b[3]) - 400) * .1
                if (b[4] <= 100 && plausible(t)) return SensorFrame("Ecowitt WH31", b[1], (b[2] shr 4 and 7) + 1, b[2] and 4 == 0, true, t, b[4].toDouble()) } }
            if (r.size - s >= 64) { val b = r.bytes(s, 8); val type = b[0] shr 4; if ((type == 13 || type == 14) && b.take(6).sum() and 255 == b[6]) { val x = b.take(6).fold(0) { a, v -> a xor v }; val swapped = x and 15 shl 4 or (x shr 4); val strong = swapped == b[7]
                val twice = starts(r).count { it + 56 <= r.size && r.bytes(it, 7).contentEquals(b.copyOf(7)) } > 1; val t = ((b[1] and 3 shl 8 or b[2]) - 400) * .1; if (!strong && !twice && r.size !in 160..190 || b[3] > 100 || !plausible(t)) continue
                val p = b[4] shl 8 or b[5]; return SensorFrame(if (type == 13) "Ecowitt WH32" else "Ecowitt WH25/WH32B", b[0] and 15 shl 4 or (b[1] shr 4), null, b[1] and 8 == 0, true, t, b[3].toDouble(), if (type == 13 || p == 0xffff) null else p * .1) } } }; return null }
    /** Bresser 5-in-1, 124 µs per bit; the first half is the inverse of the second. */
    fun bresser5(r: BitRow): SensorFrame? { for (s in starts(r)) { if (r.size - s < 204) continue; val full = BitRow(BooleanArray(208) { s + it < r.size && r.bits[s + it] }); val b = full.bytes(0, 26); if ((0..12).any { b[it] xor b[it + 13] != 255 }) continue
            fun bcd(v: Int) = (v shr 4) * 10 + (v and 15)
            val ok = b[20] and 15 <= 9; val t = (bcd(b[20]) + (b[21] and 15) * 100) * .1 * (if (b[25] and 15 != 0) -1 else 1); val rain = (bcd(b[23]) + (b[24] and 15) * 100 + (b[24] shr 4) * 1000) * .1; val gauge = b[15] and 127 in 0x39..0x3b
            val battery = b[25] and 128 == 0; if (gauge) return SensorFrame("Bresser pluviometru", b[14], null, battery, true, t.takeIf { ok }, rain = rain * 2.5)
            return SensorFrame("Bresser 5-in-1", b[14], null, battery, true, t.takeIf { ok }, bcd(b[22]).toDouble().takeIf { b[22] and 15 <= 9 && it <= 100 }, null, (bcd(b[18]) + (b[19] and 15) * 100) * .1, ((b[17] and 15 shl 8) + b[16]) * .1, (b[17] shr 4) * 22.5, rain) }; return null }
    private fun digest16(b: IntArray, from: Int, count: Int): Int { var key = 0x5412; var sum = 0; for (k in from until from + count) for (i in 7 downTo 0) { if (b[k] shr i and 1 == 1) sum = sum xor key; key = if (key and 1 == 1) key shr 1 xor 0x8810 else key shr 1 }; return sum }
    /** Bresser 6-in-1, 7-channel thermometers, pool and soil probes. */
    fun bresser6(r: BitRow): SensorFrame? { for (s in starts(r)) { if (r.size - s < 144) continue; val b = r.bytes(s, 18); if (b[0] shl 8 or b[1] != digest16(b, 2, 15) || (2..17).sumOf { b[it] } and 255 != 255) continue
            fun bcd(v: Int) = (v shr 4) * 10 + (v and 15)
            fun fine(v: Int) = v and 15 <= 9 && v shr 4 <= 9
            val kind = b[6] shr 4; val wet = b[16] and 1 == 1; val ok = !wet && fine(b[12]) && b[13] shr 4 <= 9; var t: Double? = null; if (ok) { val raw = bcd(b[12]) * 10 + (b[13] shr 4); t = (if (b[13] and 8 != 0) raw - 1000 else raw) * .1; if (t < -50) t = -raw * .1; if (!plausible(t)) t = null }
            val w = IntArray(3) { b[7 + it] xor 255 }; val wind = kind != 2 && kind != 4 && w.all(::fine); val x = IntArray(3) { b[12 + it] xor 255 }
            return SensorFrame(when (kind) { 2 -> "Bresser termo-higro"; 3 -> "Bresser piscină"; 4 -> "Bresser sol"; else -> "Bresser 6-in-1" }, b[2] shl 24 or (b[3] shl 16) or (b[4] shl 8) or b[5], b[6] and 7, if (wet) null else b[13] and 2 != 0, true, t, if (ok && kind != 3 && kind != 4 && fine(b[14])) bcd(b[14]).toDouble() else null, null,
                if (wind) (bcd(w[2]) * 10 + (w[1] and 15)) * .1 else null, if (wind) (bcd(w[0]) * 10 + (w[1] shr 4)) * .1 else null, if (wind && fine(b[10])) (bcd(b[10]) * 10 + (b[11] shr 4)).toDouble().takeIf { it <= 360 } else null, if (wet && x.all(::fine)) (bcd(x[0]) * 10_000 + bcd(x[1]) * 100 + bcd(x[2])) * .1 else null) }; return null }
}

/** Finds sensor messages in unsigned 8-bit IQ. The wanted channel is moved to zero and narrowed to about 250 kHz first; nothing is transmitted. */
class WeatherRadio(private val rate: Int, offset: Double = 0.0, private val emit: (SensorFrame) -> Unit) {
    private val step = max(1, (rate / 250_000.0).roundToInt()); private val fs = rate.toDouble() / step; private val us = 1e6 / fs
    private val turn = -2 * PI * offset / rate; private val turnI = cos(turn); private val turnQ = sin(turn); private var steadyI = 0.0; private var steadyQ = 0.0; private var oscI = 1.0; private var oscQ = 0.0
    private var sumI = 0.0; private var sumQ = 0.0; private var count = 0; private var lastI = 0.0; private var lastQ = 0.0;
    private var power = 0.0; private var noise = -1.0; private var level = 0.0; private var high = false; private var run = 0; private var width = 0; private var warm = 0
    private val pulses = ArrayList<Pair<Int, Int>>(); private val phase = FloatArray((fs * .09).toInt()); private var used = 0
    private val quiet = (20_000 / us).toInt(); private val recent = LinkedHashMap<String, Long>(); private var samples = 0L
    fun feed(iq: ByteArray, size: Int = iq.size) {
        var i = 0
        while (i + 1 < size) {
            var a = (iq[i].toInt() and 255) - 127.5; var b = (iq[i + 1].toInt() and 255) - 127.5; i += 2
            // The receiver's own spike at its centre frequency would otherwise be mixed into the wanted channel.
            if (turn != 0.0) { steadyI += 2e-5 * (a - steadyI); steadyQ += 2e-5 * (b - steadyQ); a -= steadyI; b -= steadyQ }
            if (turn == 0.0) { sumI += a; sumQ += b } else { sumI += a * oscI - b * oscQ; sumQ += a * oscQ + b * oscI; val n = oscI * turnI - oscQ * turnQ; oscQ = oscI * turnQ + oscQ * turnI; oscI = n }
            if (++count == step) { val x = sumI / step; val y = sumQ / step; sumI = 0.0; sumQ = 0.0; count = 0; if (turn != 0.0) { val g = 1.5 - .5 * (oscI * oscI + oscQ * oscQ); oscI *= g; oscQ *= g }; sample(x, y) }
        }
    }
    /** Ends the message in progress, for files. */
    fun finish() { if (high) { change(false); high = false }; close() }
    private fun sample(x: Double, y: Double) {
        samples++; power += .22 * (x * x + y * y - power); val size = sqrt(power)
        if (noise < 0) noise = size
        if (warm < 250) { warm++; noise = min(noise, size) + .02 * (size - min(noise, size)); level = max(level, noise * 4) }
        val middle = max(noise * 2.2 + .6, (noise + level) / 2); val now = size > (if (high) middle * .7 else middle * 1.1)
        if (now) level += (if (size > level) .1 else .004) * (size - level) else { noise += (if (size < noise) .02 else .0015) * (size - noise); if (run > quiet) level += .0008 * (max(noise * 4, 2.0) - level) }
        if (now) { if (used < phase.size) phase[used++] = atan2(y * lastI - x * lastQ, x * lastI + y * lastQ).toFloat() }
        lastI = x; lastQ = y
        if (now == high) { run++; if (!high && run == quiet) close(); return }
        change(now); high = now; run = 1
    }
    private fun change(up: Boolean) {
        if (!up) { width = (run * us).roundToInt(); if (width > 5000) shift(); used = 0 }
        else { used = 0; if (width > 60) { if (pulses.size < 3000) pulses += width to (run * us).roundToInt() }; width = 0 }
    }
    private fun close() { if (width > 60) pulses += width to 30_000; width = 0; if (pulses.size >= 24) SensorProtocols.pulses(pulses)?.let(::found); pulses.clear() }
    /** A long steady carrier: the bits are in its frequency. */
    private fun shift() {
        val n = used; if (n < 500) return; val smooth = FloatArray(n); var acc = 0f; val k = 5; for (i in 0 until n) { acc += phase[i]; if (i >= k) acc -= phase[i - k]; smooth[i] = acc / min(i + 1, k) }
        val sorted = smooth.copyOfRange(k, n).also { it.sort() }; val low = sorted[sorted.size / 10]; val top = sorted[sorted.size * 9 / 10]; if ((top - low) * fs / (2 * PI) < 8_000) return; val middle = (low + top) / 2
        val runs = ArrayList<Int>(); val first = smooth[0] > middle; var up = first; var c = 0; for (v in smooth) { val h = v > middle; if (h == up) c++ else { runs += c; c = 1; up = h } }; runs += c
        for ((bit, decode) in listOf<Pair<Double, (BitRow) -> SensorFrame?>>(58.0 to SensorProtocols::ecowitt, 124.0 to { r: BitRow -> SensorProtocols.bresser5(r) ?: SensorProtocols.bresser6(r) })) { val bits = ArrayList<Boolean>(); var value = first
            // The sensor's own clock: long runs of equal bits need it.
            var span = 0.0; var units = 0; for (r in runs) { val m = (r * us / bit).roundToInt(); if (m in 1..4) { span += r * us; units += m } }; val own = if (units > 40) (span / units).coerceIn(bit * .96, bit * 1.04) else bit
            for (r in runs) { val m = (r * us / own).roundToInt(); if (m > 400) return; repeat(m) { bits += value }; value = !value }
            val row = BitRow(bits.toBooleanArray()); if (row.size < 88) continue; val f = decode(row) ?: decode(BitRow(BooleanArray(row.size) { !row.bits[it] })); if (f != null) { found(f); return } }
    }
    private fun found(f: SensorFrame) { val key = f.line(); val at = recent[key]; if (at != null && samples - at < fs * 3) return; recent[key] = samples; if (recent.size > 50) recent.remove(recent.keys.first()); emit(f) }
}
