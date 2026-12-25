package ro.radioiot.control

import kotlin.math.*

/** Finds a fixed chip pattern in 48 kHz discriminator audio and reads the Manchester bits that follow it. */
class ChipReader(private val baud: Double, private val header: String, private val chips: Int, private val spread: Double, private val step: Double, private val read: (Bits) -> Int) {
    private companion object { const val KEEP = 65536; const val LIMIT = .74 }
    /** Bits after the header; soft values are positive for the chip pair 0-1. */
    inner class Bits(private val start: Double, private val sign: Int, val inverted: Boolean) {
        private var from = start + header.length * nominal; private var spc = nominal
        fun soft(i: Int): Double { val a = from + 2 * i * spc; return sign * (sumAt(a + 2 * spc) - 2 * sumAt(a + spc) + sumAt(a)) }
        fun bit(i: Int) = if (soft(i) >= 0) 1 else 0
        /** The sonde and the receiver have separate clocks: the rate with the widest eye over [bits] is kept. */
        fun lock(bits: Int) { var best = -1.0; var bestFrom = from; var bestRate = spc; val steps = (spread / step).roundToInt()
            for (k in -steps..steps) for (o in -2..2) { spc = nominal * (1 + k * step); from = start + o * nominal / 8 + header.length * spc; var e = 0.0; for (i in 0 until bits) e += abs(soft(i)); if (e > best) { best = e; bestFrom = from; bestRate = spc } }
            from = bestFrom; spc = bestRate }
        internal fun end(count: Int) = from + count * spc
    }
    private val nominal = 48000.0 / baud; private val signs = IntArray(header.length) { if (header[it] == '1') 1 else -1 }
    private val buf = DoubleArray(KEEP + 1); private val sum = DoubleArray(KEEP + 2); private var n = 0; private var at = 0
    private val edge = IntArray(header.length + 1) { (it * nominal).roundToInt() }; private val need = ((header.length + chips) * nominal * (1 + spread)).toInt() + 8
    private fun sumAt(x: Double): Double { val i = x.toInt().coerceIn(0, n); return sum[i] + (x - i).coerceIn(0.0, 1.0) * (if (i < n) buf[i] else 0.0) }
    fun feed(pcm: ShortArray) { var i = 0
        while (i < pcm.size) { val k = min(pcm.size - i, KEEP - n); for (j in 0 until k) { buf[n] = pcm[i + j].toDouble(); sum[n + 1] = sum[n] + buf[n]; n++ }; i += k; scan()
            if (n == KEEP || at > KEEP / 2) { val from = max(0, at - 8); buf.copyInto(buf, 0, from, n); n -= from; at -= from; sum[0] = 0.0; for (j in 0 until n) sum[j + 1] = sum[j] + buf[j] } } }
    /** Pushes the last frame through with silence. */
    fun finish() = feed(ShortArray(need + 16))
    private fun match(t: Int): Double { val m = (sum[t + edge.last()] - sum[t]) / edge.last(); var c = 0.0; var e = 0.0
        for (k in signs.indices) { val v = sum[t + edge[k + 1]] - sum[t + edge[k]] - m * (edge[k + 1] - edge[k]); c += signs[k] * v; e += abs(v) }; return if (e < 1) 0.0 else c / e }
    /** A header one chip off looks almost like an inverted header, so the best place within two chips counts. */
    private fun scan() { val wide = ceil(nominal * 2.2).toInt()
        while (at + need + wide < n) {
            if (abs(match(at)) < LIMIT) { at++; continue }
            var best = at; for (t in at..at + wide) if (abs(match(t)) > abs(match(best))) best = t
            val sign = if (match(best) < 0) -1 else 1; val bits = Bits(best.toDouble(), sign, sign < 0); val used = read(bits)
            // A new header may start right after the frame, a few samples early when the clocks differ.
            at = if (used > 0) max(best + 1, (bits.end(used) - 2 * nominal).toInt()) else best + ceil(nominal * .6).toInt() }
    }
}

/** Meteomodem M10 and M20: about 9600 chips per second, one frame per second. Layout as published by the rs1729/RS project; independent implementation. */
class MeteomodemDecoder(private val emit: (SondeFrame) -> Unit) {
    companion object {
        const val HEADER = "10011001100110010100110010011001"; private const val LONGEST = 0x78
        /** 16-bit running check used by both sondes; linear over the message bits. */
        fun check(d: IntArray, n: Int): Int { var c = 0
            for (i in 0 until n) { val turned = (d[i] shr 1) or ((d[i] and 1) shl 7); val b = turned xor (turned shr 2); val low = c and 0x3f
                val a = low or (((low xor (low shr 2) xor (low shr 4)) and 1) shl 6) or ((((low shr 1) xor (low shr 3) xor (low shr 5)) and 1) shl 7); val high = (c shr 7) and 0xff
                c = ((c and 0xff) shl 8) or ((b xor a xor high xor (high shr 2)) and 0xff) }
            return c }
        /** The transmitted week may have lost multiples of 1024. */
        fun week(w: Int): Int { var v = w; while (v < 2300) v += 1024; return v }
    }
    private val chips = ChipReader(9608.0, HEADER, LONGEST * 16, .0036, .0002, ::read)
    var frames = 0L; private set
    var failed = 0L; private set
    fun feed(pcm: ShortArray) = chips.feed(pcm)
    fun finish() = chips.finish()
    private fun bytes(b: ChipReader.Bits, count: Int): IntArray { val d = IntArray(count); var old = 0
        // Differential: an unchanged bit is a one. The first bit of the length is always zero.
        for (i in 0 until count * 8) { val v = b.bit(i); if (i > 0 && v == old) d[i / 8] = d[i / 8] or (0x80 shr (i % 8)); old = v }; return d }
    private fun read(b: ChipReader.Bits): Int {
        val first = bytes(b, 2); if (first[0] !in 0x40..LONGEST - 1 || first[1] !in setOf(0x9f, 0xaf, 0x8f, 0x20, 0x49)) return 0
        val size = first[0] + 1; b.lock(size * 8); val d = bytes(b, size); if (d[0] != first[0]) return 0
        if (check(d, size - 2) != (d[size - 2] shl 8 or d[size - 1])) { failed++; return 0 }
        parse(d)?.let { frames++; emit(it) }; return size * 16
    }
    private fun be(d: IntArray, p: Int, n: Int): Int { var v = 0; for (i in 0 until n) v = (v shl 8) or d[p + i]; return v }
    private fun s16(d: IntArray, p: Int) = be(d, p, 2).toShort().toInt()
    private fun le16(d: IntArray, p: Int) = d[p] or (d[p + 1] shl 8)
    private fun place(f: SondeFrame, lat: Double, lon: Double, alt: Double, east: Double, north: Double, up: Double): SondeFrame {
        if (abs(lat) > 90 || abs(lon) > 180 || lat == 0.0 && lon == 0.0 || alt !in -600.0..60_000.0) return f
        return f.copy(lat = lat, lon = lon, alt = alt, climb = up, speed = hypot(east, north), course = (Math.toDegrees(atan2(east, north)) + 360) % 360) }
    private fun gps(week: Int, ms: Long, leap: Int): Long? = if (week !in 1..4000 || ms !in 0 until 604_800_000L) null else 315_964_800_000L + week(week) * 604_800_000L + ms - leap * 1000L
    /** Thermistor behind one of three switched divider ranges, 12-bit converter. */
    private fun temperature(range: Int, adc: Int): Double? {
        if (range !in 0..2 || adc !in 1..4094) return null; val series = doubleArrayOf(12.1e3, 36.5e3, 475e3)[range]; val across = doubleArrayOf(1e20, 330e3, 2000e3)[range]
        val ohm = series / ((4095.0 - adc) / adc - series / across); if (ohm <= 0) return null; val l = ln(ohm)
        return (1 / (1.07303516e-3 + 2.41296733e-4 * l + 2.26744154e-6 * l * l + 6.52855181e-8 * l * l * l) - 273.15).takeIf { it in -120.0..60.0 } }
    internal fun parse(d: IntArray): SondeFrame? = when {
        d[1] == 0x20 && d.size >= 0x44 -> {
            val sn = d[0x12] or (d[0x13] shl 8) or (d[0x14] shl 16); val ym = sn and 0x7f
            val name = if (sn == 0) "M20 fără serie" else "%d%02d-%d-%d%04d".format(ym / 12, ym % 12 + 1, (sn shr 7 and 7) + 1, sn shr 23 and 1, sn shr 10 and 0x1fff); val adc = le16(d, 4)
            place(SondeFrame(name, d[0x15], type = "M20", timeMs = gps(be(d, 0x1a, 2), be(d, 0x0f, 3) * 1000L, 18), temperature = temperature(adc shr 12, adc and 0xfff)),
                be(d, 0x1c, 4) / 1e6, be(d, 0x20, 4) / 1e6, be(d, 0x08, 3) / 100.0, s16(d, 0x0b) / 100.0, s16(d, 0x0d) / 100.0, s16(d, 0x18) / 100.0) }
        // The double frame carries only satellite levels.
        d[1] == 0x49 || d.size < 0x65 -> null
        else -> { val tail = d[0x60] or (d[0x61] shl 8)
            val name = "%X%02d-%X-%d%04d".format(d[0x5f] shr 4, d[0x5f] and 15, d[0x5d] and 15, tail shr 13, tail and 0x1fff)
            val f = SondeFrame(name, d[0x62], type = if (d[1] == 0xaf) "M10+" else "M10", temperature = temperature(d[0x3e], le16(d, 0x3f) - 0xa000))
            if (d[1] == 0xaf) { val alt = be(d, 0x0c, 3).let { if (it and 0x800000 != 0) it - 0x1000000 else it } / 100.0; val t = be(d, 0x15, 3); val day = be(d, 0x18, 3)
                val time = runCatching { java.time.LocalDateTime.of(2000 + day % 100, day / 100 % 100, day / 10000, t / 10000, t / 100 % 100, t % 100).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrNull()
                place(f.copy(timeMs = time), be(d, 0x04, 4) / 1e6, be(d, 0x08, 4) / 1e6, alt, s16(d, 0x0f) / 100.0, s16(d, 0x11) / 100.0, s16(d, 0x13) / 100.0) }
            // Until the receiver has a fix the record has another number, and the flag marks an old position.
            else if (d[2] != 0x20 || d[0x1d] and 1 != 0) f
            else { val turn = 360.0 / 4294967296.0; val leap = d[0x1f].takeIf { it in 10..40 } ?: 18
                place(f.copy(timeMs = gps(be(d, 0x20, 2), be(d, 0x0a, 4).toLong() and 0xffffffffL, leap), satellites = d[0x1e].takeIf { it <= 32 }), be(d, 0x0e, 4) * turn, be(d, 0x12, 4) * turn, be(d, 0x16, 4) / 1000.0, s16(d, 4) / 200.0, s16(d, 6) / 200.0, s16(d, 8) / 200.0) } }
    }
}

/** Graw DFM-06, DFM-09 and DFM-17: 2500 chips per second, nine short packets per second protected only by Hamming (8,4).
 * That code cannot prove a packet right, so a position is reported only after two complete, consistent seconds. */
class DfmDecoder(private val emit: (SondeFrame) -> Unit) {
    companion object {
        const val HEADER = "10011010100110010101101001010101"; private val parity = intArrayOf(0x7, 0xb, 0xd, 0xe, 0x8, 0x4, 0x2, 0x1)
        /** Four data bits followed by their parity. */
        fun protect(v: Int): Int { var p = 0; for (i in 0..3) if (v shr (3 - i) and 1 == 1) p = p xor parity[i]; return v shl 4 or p }
        /** Data nibble plus 16 when one bit was repaired; -1 when two bits are wrong. */
        fun repair(c: Int): Int { var s = 0; for (i in 0..7) if (c shr (7 - i) and 1 == 1) s = s xor parity[i]; if (s == 0) return c shr 4; val i = parity.indexOf(s); return if (i < 0) -1 else (c xor (0x80 shr i) shr 4) or 16 }
    }
    private val reader = ChipReader(2500.0, HEADER, 264 * 2, .004, .0005, ::read)
    private val packets = arrayOfNulls<IntArray>(9); private val channels = HashMap<Int, IntArray>(); private var repaired = 0
    private var serial: String? = null; private var kind = 0; private var half = arrayOfNulls<Int>(2); private var candidate = ""; private var empty = -1; private var halfFrom = -1; private val order = ArrayDeque<Int>()
    private var before: SondeFrame? = null; private var beforeAt = 0L; private var waiting = 0; private var inverted = false
    var frames = 0L; private set
    var failed = 0L; private set
    fun feed(pcm: ShortArray) = reader.feed(pcm)
    fun finish() = reader.finish()
    private fun read(b: ChipReader.Bits): Int {
        b.lock(264); inverted = b.inverted
        fun block(from: Int, count: Int): IntArray? { val out = IntArray(count); var fixed = 0; for (i in 0 until count) { var c = 0; for (j in 0..7) c = c shl 1 or b.bit(from + count * j + i); val v = repair(c); if (v < 0) return null; if (v > 15) fixed++; out[i] = v and 15 }
            if (fixed > count / 3) return null; repaired += fixed; return out }
        val config = block(0, 7); val one = block(56, 13); val two = block(160, 13); 
        // Inverted code words are valid too: one good block alone may come from a wrong place.
        if (listOfNotNull(config, one, two).size < 2) return 0
        config?.let(::settings); one?.let(::packet); two?.let(::packet); return 528
    }
    private fun value(d: IntArray, from: Int, count: Int): Int { var v = 0; for (i in 0 until count) v = v shl 4 or d[from + i]; return v }
    private fun settings(d: IntArray) {
        val id = d[0]; channels[id] = d; val all = value(d, 1, 6)
        // The highest channel carries the serial number, in one part (DFM-06) or in two halves; the status channels before it look alike.
        order.addLast(id); if (order.size > 48) order.removeFirst(); val top = order.max()
        if (id > 4 && value(d, 2, 5) == 0) { empty = id shl 4 or d[1]; return }
        if (id < 6) return
        if (empty and 0x58 == 0x58 && id == (empty shr 4) + 1) { val s = "%06X".format(all); if (s.all { it.isDigit() } && all != 0) named(s, 6) }
        else if ((d[1] == 0xc || d[1] == 0) && d[6] < 2 && id >= 7 && id == top && order.count { it == id } > 1) { if (id != halfFrom) { half = arrayOfNulls(2); halfFrom = id }; half[d[6]] = value(d, 2, 4)
            val a = half[0]; val z = half[1]; if (a != null && z != null) { half = arrayOfNulls(2); val n = (a.toLong() shl 16) or z.toLong(); if (n in 100_000..99_999_999) named(n.toString(), id) } }
    }
    private fun named(s: String, id: Int) { val same = "$id/$s"; if (same == candidate) { serial = s; kind = id }; candidate = same }
    private fun type() = when (kind) { 6 -> "DFM-06"; 7, 8 -> "DFM (PS-15)"; 0xa -> if (inverted && (serial?.toLongOrNull() ?: 0) >= 23_000_000) "DFM-17" else "DFM-09"; 0xb -> "DFM-17"; 0xc -> if (pressure()) "DFM-09P" else "DFM-17"; 0xd -> "DFM-17P"; else -> "DFM" }
    private fun measure(i: Int): Double? { val v = value(channels[i] ?: return null, 1, 6); return (v and 0xfffff) / (1 shl (v shr 20)).toDouble() }
    private fun pressure() = kind == 0xd || kind == 0xc && (measure(6) ?: 0.0) < 220e3
    private fun temperature(): Double? { if (kind !in setOf(6, 0xa, 0xb, 0xc, 0xd)) return null; val p = pressure(); val rf = if (type().startsWith("DFM-17")) 332e3 else 220e3
        val f = measure(if (p) 1 else 0) ?: return null; val low = measure(if (p) 5 else 3) ?: return null; val high = measure(if (p) 6 else 4) ?: return null; if (f <= low || high <= 0 || low <= 0) return null
        val l = ln((f - low) / high * rf); return (1 / (1.09698417e-3 + 2.39564629e-4 * l + 2.48821437e-6 * l * l + 5.84354921e-8 * l * l * l) - 273.15).takeIf { it in -110.0..60.0 } }
    private fun battery(): Double? = if (kind !in 0xa..0xd) null else channels[if (pressure()) 7 else 5]?.let { value(it, 2, 4) / 1000.0 }?.takeIf { it in 1.0..12.0 }
    private fun packet(d: IntArray) { val id = d[12]; if (id > 8) return; packets[id] = d; if (id == 8) { second(); packets.fill(null); repaired = 0 } }
    private fun second() {
        val p0 = packets[0] ?: return; val p1 = packets[1] ?: return; val p2 = packets[2] ?: return; val p3 = packets[3] ?: return; val p8 = packets[8] ?: return
        fun s16(d: IntArray) = value(d, 8, 4).toShort().toInt() / 100.0
        fun u16(d: IntArray) = value(d, 8, 4) / 100.0
        val later = value(p0, 4, 2) in 3..4; val p4 = if (later) p3 else packets[4] ?: return; val place = if (later) listOf(p1, p2, p3) else listOf(p2, p3, p4)
        val lat = value(place[0], 0, 8) / 1e7; val lon = value(place[1], 0, 8) / 1e7; val alt = value(place[2], 0, 8) / 100.0
        val speed = if (later) s16(p0) else s16(p2); val course = if (later) u16(p1) else u16(p3); val climb = if (later) s16(p2) else s16(p4); val ms = if (later) value(p0, 0, 4) else value(p1, 8, 4)
        val stamp = value(p8, 0, 8); val time = runCatching { java.time.LocalDateTime.of(stamp ushr 20, stamp shr 16 and 15, stamp shr 11 and 31, stamp shr 6 and 31, stamp and 63).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() + ms }.getOrNull()
        val number = value(p0, 6, 2)
        if (time == null || ms >= 61_000 || abs(lat) > 90 || abs(lon) > 180 || lat == 0.0 && lon == 0.0 || alt !in -600.0..60_000.0 || speed !in 0.0..150.0 || course !in 0.0..360.0 || abs(climb) > 120) { failed++; before = null; return }
        val f = SondeFrame("", number, timeMs = time, lat = lat, lon = lon, alt = alt, climb = climb, speed = speed, course = course, corrected = repaired); val old = before; val passed = (time - beforeAt) / 1000.0; before = f; beforeAt = time
        // Frame counter, clock and distance must all agree with the previous second.
        val steady = old != null && passed in .4..60.0 && abs(((number - old.number + 256) % 256) - passed) < 1.6 && abs(alt - old.alt!!) < 130 * passed + 30 && AprsProtocol.distance(old.lat!!, old.lon!!, lat, lon) * 1000 < 160 * passed + 60
        if (!steady) { if (old != null) failed++; waiting = 0; return }
        if (serial == null && ++waiting < 30) return
        frames++; emit(f.copy(serial = serial ?: "DFM fără serie", type = type(), temperature = temperature(), battery = battery()))
    }
}

/** All supported radiosondes at once: the type is recognised from the signal. */
class SondeDecoder(emit: (SondeFrame) -> Unit) {
    private val rs41 = Rs41Decoder(emit); private val meteomodem = MeteomodemDecoder(emit); private val dfm = DfmDecoder(emit)
    val frames get() = rs41.frames + meteomodem.frames + dfm.frames
    val failed get() = rs41.failed + meteomodem.failed + dfm.failed
    fun feed(pcm: ShortArray) { rs41.feed(pcm); meteomodem.feed(pcm); dfm.feed(pcm) }
    fun finish() { rs41.finish(); meteomodem.finish(); dfm.finish() }
}
