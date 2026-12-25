package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** One checked RS41 frame. Values missing from the frame stay null. */
data class SondeFrame(val serial: String, val number: Int, val timeMs: Long? = null, val lat: Double? = null, val lon: Double? = null, val alt: Double? = null, val climb: Double? = null, val speed: Double? = null, val course: Double? = null,
    val satellites: Int? = null, val battery: Double? = null, val temperature: Double? = null, val mhz: Double? = null, val type: String? = null, val encrypted: Boolean = false, val corrected: Int = 0) {
    fun line(): String { fun f(v: Double, d: Int = 0) = String.format(Locale.US, "%.${d}f", v).replace('.', ',')
        return listOfNotNull("Radiosondă $serial", "cadru $number", lat?.let { "${String.format(Locale.US, "%.5f, %.5f", it, lon)}" }, alt?.let { "${f(it)} m" }, climb?.let { "${if (it >= 0) "urcă" else "coboară"} ${f(abs(it), 1)} m/s" },
            speed?.let { "${f(it * 3.6)} km/h spre ${f(course ?: 0.0)}°" }, temperature?.let { "${f(it, 1)} °C" }, battery?.let { "baterie ${f(it, 1)} V" }, if (encrypted) "poziție criptată" else null).joinToString(" • ") }
}

/** Reed-Solomon (255, 231) over GF(256), polynomial 0x11D, first root alpha^0: corrects 12 bytes. */
object Rs255 {
    private val exp = IntArray(512); private val log = IntArray(256)
    init { var x = 1; for (i in 0 until 255) { exp[i] = x; exp[i + 255] = x; log[x] = i; x = x shl 1; if (x and 256 != 0) x = x xor 0x11d } }
    const val PARITY = 24
    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else exp[log[a] + log[b]]
    private fun inv(a: Int) = exp[255 - log[a]]
    /** Fills the parity of [c] (coefficients, lowest power first; parity in the first 24). */
    fun encode(c: IntArray) {
        var g = intArrayOf(1); for (i in 0 until PARITY) { val n = IntArray(g.size + 1); for (k in g.indices) { n[k + 1] = n[k + 1] xor g[k]; n[k] = n[k] xor mul(g[k], exp[i]) }; g = n }
        val r = IntArray(255); for (i in PARITY until 255) r[i] = c[i]
        for (i in 254 downTo PARITY) { val f = r[i]; if (f != 0) for (k in 0..PARITY) r[i - PARITY + k] = r[i - PARITY + k] xor mul(f, g[k]) }
        for (i in 0 until PARITY) c[i] = r[i]
    }
    /** Corrects in place; returns the number of repaired bytes, or -1 when there are too many errors. */
    fun decode(c: IntArray): Int {
        fun syndromes() = IntArray(PARITY) { j -> var s = 0; for (i in 254 downTo 0) s = mul(s, exp[j]) xor c[i]; s }
        val s = syndromes(); if (s.all { it == 0 }) return 0
        var l = 0; var m = 1; var b = 1; var sigma = IntArray(PARITY + 1).also { it[0] = 1 }; var prev = sigma.copyOf()
        for (n in 0 until PARITY) { var d = s[n]; for (i in 1..l) d = d xor mul(sigma[i], s[n - i])
            if (d == 0) { m++; continue }
            val t = sigma.copyOf(); val f = mul(d, inv(b)); for (i in 0..PARITY - m) sigma[i + m] = sigma[i + m] xor mul(f, prev[i])
            if (2 * l <= n) { l = n + 1 - l; prev = t; b = d; m = 1 } else m++ }
        if (l > PARITY / 2) return -1
        val omega = IntArray(PARITY); for (i in 0 until PARITY) for (k in 0..min(i, l)) omega[i] = omega[i] xor mul(sigma[k], s[i - k])
        var found = 0
        for (i in 0 until 255) { val x = exp[(255 - i) % 255]; var v = 0; for (k in l downTo 0) v = mul(v, x) xor sigma[k]; if (v != 0) continue
            var o = 0; for (k in PARITY - 1 downTo 0) o = mul(o, x) xor omega[k]
            var q = 0; for (k in 1..l step 2) { var p = sigma[k]; repeat(k - 1) { p = mul(p, x) }; q = q xor p }
            // With the first root at alpha^0 the magnitude keeps one extra factor X.
            if (q == 0) return -1; c[i] = c[i] xor mul(exp[i], mul(o, inv(q))); found++ }
        return if (found == l && syndromes().all { it == 0 }) found else -1
    }
}

/** Vaisala RS41 receiver for FM discriminator audio at 48 kHz: 4800 bit/s GFSK. Frame layout as published by the bazjo/RS41_Decoding
 * and rs1729/RS projects; this is an independent implementation. Only frames whose own checksums match are reported. */
class Rs41Decoder(private val emit: (SondeFrame) -> Unit) {
    companion object {
        const val SPB = 10; const val STANDARD = 320; const val EXTENDED = 518; private const val KEEP = 65536
        private val sync = intArrayOf(0x10, 0xb6, 0xca, 0x11, 0x22, 0x96, 0x12, 0xf8)
        private val white = "96833E51B14908983205590EF944C6262160C2EA795D6DA15469470CDCE85CF1F776827F0799A22C937C3063F5102E61D0BCB4B606AAF423786E3BAEBF7B4CC1".chunked(2).map { it.toInt(16) }.toIntArray()
        private val signs = IntArray(64) { if (sync[it / 8] shr (it % 8) and 1 == 1) 1 else -1 }
        fun crc(d: IntArray, from: Int, n: Int): Int { var c = 0xffff; for (i in from until from + n) { c = c xor (d[i] shl 8); repeat(8) { c = if (c and 0x8000 != 0) (c shl 1) xor 0x1021 else c shl 1 }; c = c and 0xffff }; return c }
        /** Bytes as transmitted: whitening is its own inverse. */
        fun whiten(b: IntArray) = IntArray(b.size) { b[it] xor white[it % 64] }
        fun protect(b: IntArray): IntArray { val out = b.copyOf(); for (k in 0..1) { val c = IntArray(255); for (i in 0 until 231) c[24 + i] = out.getOrElse(56 + 2 * i + k) { 0 }; Rs255.encode(c); for (i in 0 until 24) out[8 + 24 * k + i] = c[i] }; return out }
        fun geodetic(x: Double, y: Double, z: Double): Triple<Double, Double, Double> {
            val a = 6378137.0; val e2 = 6.69437999014e-3; val p = hypot(x, y); val lon = atan2(y, x); var lat = atan2(z, p * (1 - e2)); var h = 0.0
            repeat(6) { val n = a / sqrt(1 - e2 * sin(lat).pow(2)); h = if (abs(lat) < 1.4) p / cos(lat) - n else z / sin(lat) - n * (1 - e2); lat = atan2(z, p * (1 - e2 * n / (n + h))) }
            return Triple(Math.toDegrees(lat), Math.toDegrees(lon), h)
        }
    }
    private val buf = DoubleArray(KEEP); private val sum = DoubleArray(KEEP + 1); private var n = 0; private var at = 0
    private val calibration = HashMap<String, Array<IntArray?>>()
    var frames = 0L; private set
    var failed = 0L; private set

    fun feed(pcm: ShortArray) { var i = 0
        while (i < pcm.size) { val k = min(pcm.size - i, KEEP - n); for (j in 0 until k) { buf[n] = pcm[i + j].toDouble(); sum[n + 1] = sum[n] + buf[n]; n++ }; i += k; scan(false)
            if (n == KEEP || at > KEEP / 2) { buf.copyInto(buf, 0, at, n); n -= at; at = 0; sum[0] = 0.0; for (j in 0 until n) sum[j + 1] = sum[j] + buf[j] } } }
    fun finish() = scan(true)

    private fun match(t: Int): Double { var c = 0.0; var e = 0.0; val m = (sum[t + 64 * SPB] - sum[t]) / 64
        for (k in 0 until 64) { val v = sum[t + (k + 1) * SPB] - sum[t + k * SPB] - m; c += signs[k] * v; e += abs(v) }; return if (e < 1) 0.0 else c / e }
    private fun scan(last: Boolean) {
        val need = (if (last) STANDARD else EXTENDED) * 8 * SPB + SPB * 3
        while (at + need <= n) {
            if (abs(match(at)) < .74) { at++; continue }
            var best = at; for (t in at..at + SPB) if (abs(match(t)) > abs(match(best))) best = t
            val used = frame(best); at = if (used > 0) best + used * 8 * SPB - SPB * 4 else best + SPB * 8
        }
    }
    private fun frame(start: Int): Int {
        val flip = match(start) < 0; val length = min(EXTENDED, (n - start) / (8 * SPB) - 1); val raw = IntArray(EXTENDED); val bits = length * 8
        // Sound cards and receivers do not share the sonde's clock: the bit length with the widest eye over the frame is used.
        fun between(a: Double, b: Double): Double { fun at(x: Double): Double { val i = x.toInt(); val f = x - i; return sum[i] + (if (f > 0) f * buf[min(i, n - 1)] else 0.0) }; return at(b) - at(a) }
        fun values(from: Double, spb: Double, count: Int) = DoubleArray(count) { val a = from + it * spb; between(max(0.0, a + 1), min(n.toDouble(), a + spb - 1)) }
        val probe = min(bits, STANDARD * 8); var best = -1.0; var spb = SPB.toDouble(); var from = start.toDouble()
        for (k in -8..8) for (o in -1..1) { val v = values(start + o * 1.5, SPB * (1 + k * .00025), probe); val e = v.sumOf { abs(it) }; if (e > best) { best = e; spb = SPB * (1 + k * .00025); from = start + o * 1.5 } }
        val v = values(from, spb, bits); val run = DoubleArray(bits + 1); for (i in 0 until bits) run[i + 1] = run[i] + v[i]
        // Whitening keeps ones and zeros balanced, so the local mean is the slicing level even when the audio path drifts.
        for (i in 0 until bits) { val x = max(0, i - 48); val y = min(bits, i + 49); if ((v[i] > (run[y] - run[x]) / (y - x)) != flip) raw[i / 8] = raw[i / 8] or (1 shl (i % 8)) }
        val plain = whiten(raw); val long = Integer.bitCount(plain[56] xor 0xf0) < Integer.bitCount(plain[56] xor 0x0f); val size = if (long) EXTENDED else STANDARD
        if (size > length + 1) return 0
        for (i in size until EXTENDED) plain[i] = 0
        var fixed = 0
        for (k in 0..1) { val c = IntArray(255); for (i in 0 until 24) c[i] = plain[8 + 24 * k + i]; for (i in 0 until 231) c[24 + i] = plain[56 + 2 * i + k]; val r = Rs255.decode(c); if (r >= 0) { fixed += r; for (i in 0 until 231) plain[56 + 2 * i + k] = c[24 + i] } }
        val f = parse(plain, size, fixed); if (f == null) { failed++; return 0 }
        frames++; emit(f); return size
    }
    private fun u16(d: IntArray, p: Int) = d[p] or (d[p + 1] shl 8)
    private fun s16(d: IntArray, p: Int) = u16(d, p).toShort().toInt()
    private fun u24(d: IntArray, p: Int) = u16(d, p) or (d[p + 2] shl 16)
    private fun i32(d: IntArray, p: Int) = u16(d, p) or (u16(d, p + 2) shl 16)

    internal fun parse(d: IntArray, size: Int, fixed: Int): SondeFrame? {
        var p = 57; var serial: String? = null; var r = SondeFrame("", 0, corrected = fixed); var meas = -1
        while (p + 4 <= size) { val type = d[p]; val len = d[p + 1]; val b = p + 2; if (b + len + 2 > size) break
            if (crc(d, b, len) != u16(d, b + len)) { if (serial == null) return null; p = b + len + 2; continue }
            when (type to len) {
                0x79 to 0x28 -> { val s = String(CharArray(8) { d[b + 2 + it].toChar() }); if (!s.all { it.isLetterOrDigit() && it.code < 128 }) return null; serial = s
                    val table = calibration.getOrPut(s) { if (calibration.size > 40) calibration.clear(); arrayOfNulls(64) }; val row = d[b + 23]; if (row < 64) table[row] = IntArray(16) { d[b + 24 + it] }
                    r = r.copy(serial = s, number = u16(d, b), battery = d[b + 10] / 10.0) }
                0x7a to 0x2a, 0x7f to 0x1b -> meas = b
                0x7c to 0x1e -> { val week = u16(d, b); if (week in 1000..5000) r = r.copy(timeMs = 315_964_800_000L + week * 604_800_000L + (i32(d, b + 2).toLong() and 0xffffffffL) - 18_000L) }
                0x7b to 0x15 -> r = position(d, b, r).copy(satellites = d[b + 18])
                0x82 to 0x26 -> { r = position(d, b, r); val y = u16(d, b + 18); if (y in 2015..2100 && d[b + 20] in 1..12 && d[b + 21] in 1..31 && d[b + 22] < 24 && d[b + 23] < 60 && d[b + 24] < 61)
                    r = r.copy(timeMs = java.util.GregorianCalendar(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(y, d[b + 20] - 1, d[b + 21], d[b + 22], d[b + 23], d[b + 24]) }.timeInMillis) }
                0x80 to 0xa7 -> r = r.copy(encrypted = true)
            }
            p = b + len + 2 }
        val s = serial ?: return null; val cal = calibration[s]!!
        fun byte(i: Int) = cal[i / 16]?.get(i % 16)
        fun float(i: Int): Double? { var v = 0; for (k in 0..3) v = v or ((byte(i + k) ?: return null) shl (8 * k)); return Float.fromBits(v).toDouble() }
        fun name(i: Int): String? { val t = StringBuilder(); for (k in 0 until 10) t.append((byte(i + k) ?: return null).toChar()); return t.toString().trim { it <= ' ' }.takeIf { x -> x.startsWith("RS41") } }
        if (meas >= 0) r = r.copy(temperature = temperature(d, meas, ::float))
        val low = byte(2); val high = byte(3)
        return r.copy(mhz = if (low != null && high != null) 400 + (high + low / 255.0) * .04 else null, type = name(0x218))
    }
    /** Platinum sensor between two reference resistors; needs the calibration rows, which arrive over about a minute. */
    private fun temperature(d: IntArray, b: Int, cal: (Int) -> Double?): Double? {
        val f = u24(d, b).toDouble(); val f1 = u24(d, b + 3).toDouble(); val f2 = u24(d, b + 6).toDouble(); if (f2 - f1 < 1000) return null
        val r1 = cal(0x3d) ?: return null; val r2 = cal(0x41) ?: return null; val c = (0..2).map { cal(0x4d + 4 * it) ?: return null }; val k = (0..2).map { cal(0x59 + 4 * it) ?: return null }
        val ohm = (r1 + (f - f1) * (r2 - r1) / (f2 - f1)) * k[0]; val t = (c[0] + c[1] * ohm + c[2] * ohm * ohm + k[1]) * (1 + k[2])
        return t.takeIf { it.isFinite() && it in -120.0..60.0 }
    }
    private fun position(d: IntArray, b: Int, r: SondeFrame): SondeFrame {
        val x = i32(d, b) / 100.0; val y = i32(d, b + 4) / 100.0; val z = i32(d, b + 8) / 100.0; if (abs(x) + abs(y) + abs(z) < 1) return r
        val (lat, lon, alt) = geodetic(x, y, z); if (alt < -600 || alt > 60_000) return r
        val vx = s16(d, b + 12) / 100.0; val vy = s16(d, b + 14) / 100.0; val vz = s16(d, b + 16) / 100.0; val f = Math.toRadians(lat); val l = Math.toRadians(lon)
        val north = -vx * sin(f) * cos(l) - vy * sin(f) * sin(l) + vz * cos(f); val east = -vx * sin(l) + vy * cos(l); val up = vx * cos(f) * cos(l) + vy * cos(f) * sin(l) + vz * sin(f)
        return r.copy(lat = lat, lon = lon, alt = alt, climb = up, speed = hypot(north, east), course = (Math.toDegrees(atan2(east, north)) + 360) % 360)
    }
}
