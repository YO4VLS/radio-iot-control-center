package ro.radioiot.control

import java.time.*
import java.util.Locale
import kotlin.math.*

/** Mean elements of one satellite; angles in degrees, mean motion in revolutions per day. */
data class Orbit(val name: String, val id: Int, val epochMs: Long, val motion: Double, val ecc: Double, val incl: Double, val raan: Double, val perigee: Double, val anomaly: Double, val bstar: Double) {
    val deep get() = 1440 / motion >= 225
    /** Stored as the OMM columns that are used. */
    fun csv() = listOf(name.replace(',', ' '), id, Instant.ofEpochMilli(epochMs), motion, ecc, incl, raan, perigee, anomaly, bstar).joinToString(",")
}

/** Accepts CelesTrak GP data as CSV (all catalog numbers) or classic TLE. Damaged entries are skipped. */
object OrbitData {
    const val URL = "https://celestrak.org/NORAD/elements/gp.php?GROUP=amateur&FORMAT=csv"
    private const val HEADER = "OBJECT_NAME,NORAD_CAT_ID,EPOCH,MEAN_MOTION,ECCENTRICITY,INCLINATION,RA_OF_ASC_NODE,ARG_OF_PERICENTER,MEAN_ANOMALY,BSTAR"
    fun format(items: List<Orbit>) = HEADER + "\n" + items.joinToString("\n") { it.csv() }
    private fun valid(o: Orbit) = o.motion in .1..17.5 && o.ecc in 0.0..<0.99 && o.incl in 0.0..180.0 && listOf(o.raan, o.perigee, o.anomaly).all { it in -360.0..720.0 } && o.id > 0 && o.name.isNotBlank()
    fun parse(text: String): List<Orbit> {
        require(text.length < 8_000_000) { "Fișier prea mare" }
        val lines = text.trim('\uFEFF', ' ', '\n', '\r').lines().map { it.trimEnd() }
        val found = if (lines.firstOrNull()?.contains("NORAD_CAT_ID") == true) csv(lines) else tle(lines)
        require(found.isNotEmpty()) { "Nu conține elemente orbitale CSV (GP) sau TLE valide" }
        return found.distinctBy { it.id }.sortedBy { it.name }
    }
    private fun csv(lines: List<String>): List<Orbit> {
        val h = lines[0].split(',').map { it.trim() }
        fun col(n: String) = h.indexOf(n).also { require(it >= 0) { "Coloana $n lipsește" } }
        val c = HEADER.split(',').map { col(it) }
        return lines.drop(1).mapNotNull { l -> runCatching {
            val f = l.split(',').map { it.trim().trim('"') }; val t = f[c[2]]
            val at = if (t.endsWith("Z")) Instant.parse(t) else LocalDateTime.parse(t).toInstant(ZoneOffset.UTC)
            fun v(i: Int) = f[c[i]].toDouble()
            Orbit(f[c[0]], f[c[1]].toInt(), at.toEpochMilli(), v(3), v(4), v(5), v(6), v(7), v(8), v(9)).takeIf { valid(it) }
        }.getOrNull() }
    }
    private fun checksum(l: String) = l.take(68).sumOf { if (it.isDigit()) it - '0' else if (it == '-') 1 else 0 } % 10 == l.getOrNull(68)?.digitToIntOrNull()
    private fun implied(s: String): Double { val t = s.trim(); val m = Regex("([+-]?)(\\d+)([+-]\\d)").matchEntire(t) ?: return 0.0; return (if (m.groupValues[1] == "-") -1 else 1) * "0.${m.groupValues[2]}".toDouble() * 10.0.pow(m.groupValues[3].toInt()) }
    private fun tle(lines: List<String>): List<Orbit> = lines.indices.mapNotNull { i -> runCatching {
        val a = lines[i]; val b = lines[i + 1]; if (!a.startsWith("1 ") || !b.startsWith("2 ") || !checksum(a) || !checksum(b)) return@runCatching null
        val id = a.substring(2, 7).trim().toInt(); if (b.substring(2, 7).trim().toInt() != id) return@runCatching null
        val yy = a.substring(18, 20).trim().toInt(); val day = a.substring(20, 32).trim().toDouble()
        val start = LocalDate.of(if (yy < 57) 2000 + yy else 1900 + yy, 1, 1).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val name = lines.getOrNull(i - 1)?.takeIf { !it.startsWith("1 ") && !it.startsWith("2 ") }?.removePrefix("0 ")?.trim().orEmpty().ifBlank { "NORAD $id" }
        fun v(x: Int, y: Int) = b.substring(x, y).trim().toDouble()
        Orbit(name, id, start + Math.round((day - 1) * 86400000), v(52, 63), ("0." + b.substring(26, 33).trim()).toDouble(), v(8, 16), v(17, 25), v(34, 42), v(43, 51), implied(a.substring(53, 61))).takeIf { valid(it) }
    }.getOrNull() }
}

/** SGP4 near-Earth propagator (Spacetrack Report No. 3 equations, WGS-72). Periods of 225 minutes or more go to [DeepOrbit]. */
class Sgp4(private val o: Orbit) {
    val deep get() = o.deep
    private val far = if (o.deep) DeepOrbit(o) else null
    private val ke = 0.07436691613317; private val re = 6378.135; private val k2 = .5 * 1.082616e-3; private val k4 = -.375 * -1.65597e-6; private val a3 = 2.53881e-6 / k2
    private val i0 = Math.toRadians(o.incl); private val node0 = Math.toRadians(o.raan); private val w0 = Math.toRadians(o.perigee); private val m0 = Math.toRadians(o.anomaly)
    private val e0 = max(o.ecc, 1e-6); private val c = cos(i0); private val s = sin(i0); private val th2 = c * c
    private val x3 = 3 * th2 - 1; private val x1 = 1 - th2; private val x7 = 7 * th2 - 1; private val b2 = 1 - e0 * e0; private val b = sqrt(b2)
    private val n: Double; private val a: Double; private val eta: Double; private val simple: Boolean
    private val c1: Double; private val c4: Double; private val c5: Double; private val md: Double; private val wd: Double; private val nd: Double; private val nc: Double; private val wc: Double; private val mc: Double
    private val t2: Double; private var t3 = 0.0; private var t4 = 0.0; private var t5 = 0.0; private var d2 = 0.0; private var d3 = 0.0; private var d4 = 0.0
    private val lc = .125 * a3 * s * (3 + 5 * c) / (if (abs(1 + c) > 1.5e-12) 1 + c else 1.5e-12); private val ac = .25 * a3 * s
    init {
        val no = o.motion * 2 * PI / 1440; val a1 = (ke / no).pow(2.0 / 3); val del = 1.5 * k2 * x3 / (a1 * a1 * b * b2)
        val ao = a1 * (1 - del * (1.0 / 3 + del * (1 + 134.0 / 81 * del))); n = no / (1 + 1.5 * k2 * x3 / (ao * ao * b * b2)); a = (ke / n).pow(2.0 / 3)
        val height = (a * (1 - e0) - 1) * re; var s4 = 78.0; var q = 120.0 - 78
        if (height < 156) { s4 = if (height < 98) 20.0 else height - 78; q = 120 - s4 }
        val q4 = (q / re).pow(4); s4 = s4 / re + 1; simple = height < 220
        val pin = 1 / (a * a * b2 * b2); val tsi = 1 / (a - s4); eta = a * e0 * tsi; val et2 = eta * eta; val ee = e0 * eta; val psi = abs(1 - et2)
        val coef = q4 * tsi.pow(4); val coef1 = coef / psi.pow(3.5)
        val c2 = coef1 * n * (a * (1 + 1.5 * et2 + ee * (4 + et2)) + .75 * k2 * tsi / psi * x3 * (8 + 3 * et2 * (8 + et2))); c1 = o.bstar * c2
        val c3 = if (e0 > 1e-4) coef * tsi * a3 * n * s / e0 else 0.0
        c4 = 2 * n * coef1 * a * b2 * (eta * (2 + .5 * et2) + e0 * (.5 + 2 * et2) - 2 * k2 * tsi / (a * psi) * (-3 * x3 * (1 - 2 * ee + et2 * (1.5 - .5 * ee)) + .75 * x1 * (2 * et2 - ee * (1 + et2)) * cos(2 * w0)))
        c5 = 2 * coef1 * a * b2 * (1 + 2.75 * (et2 + ee) + ee * et2)
        val th4 = th2 * th2; val p1 = 3 * k2 * pin * n; val p2 = p1 * k2 * pin; val p3 = 1.25 * k4 * pin * pin * n
        md = n + .5 * p1 * b * x3 + .0625 * p2 * b * (13 - 78 * th2 + 137 * th4)
        wd = -.5 * p1 * (1 - 5 * th2) + .0625 * p2 * (7 - 114 * th2 + 395 * th4) + p3 * (3 - 36 * th2 + 49 * th4)
        val h1 = -p1 * c; nd = h1 + (.5 * p2 * (4 - 19 * th2) + 2 * p3 * (3 - 7 * th2)) * c
        wc = o.bstar * c3 * cos(w0); mc = if (e0 > 1e-4) -2.0 / 3 * coef * o.bstar / ee else 0.0; nc = 3.5 * b2 * h1 * c1; t2 = 1.5 * c1
        if (!simple) { val q1 = c1 * c1; d2 = 4 * a * tsi * q1; val t = d2 * tsi * c1 / 3; d3 = (17 * a + s4) * t; d4 = .5 * t * a * tsi * (221 * a + 31 * s4) * c1
            t3 = d2 + 2 * q1; t4 = .25 * (3 * d3 + c1 * (12 * d2 + 10 * q1)); t5 = .2 * (3 * d4 + 12 * c1 * d3 + 6 * d2 * d2 + 15 * q1 * (2 * d2 + q1)) }
    }
    /** Position in km, true equator / mean equinox frame. */
    fun position(atMs: Long): DoubleArray {
        far?.let { return it.position(atMs) }
        val t = (atMs - o.epochMs) / 60000.0; val mdf = m0 + md * t; val wdf = w0 + wd * t; val node = node0 + nd * t + nc * t * t
        var w = wdf; var mp = mdf; var ta = 1 - c1 * t; var te = o.bstar * c4 * t; var tl = t2 * t * t
        if (!simple) { val x = wc * t + mc * ((1 + eta * cos(mdf)).pow(3) - (1 + eta * cos(m0)).pow(3)); mp = mdf + x; w = wdf - x
            ta -= t * t * (d2 + t * (d3 + t * d4)); te += o.bstar * c5 * (sin(mp) - sin(m0)); tl += t.pow(3) * (t3 + t * (t4 + t * t5)) }
        val aa = a * ta * ta; val e = max(e0 - te, 1e-6); require(aa > .95 && e < 1) { "Elemente orbitale prea vechi" }
        val l = mp + w + node + n * tl; val ax = e * cos(w); val q = 1 / (aa * (1 - e * e)); val ay = e * sin(w) + q * ac; val u0 = (l + q * lc * ax - node) % (2 * PI)
        var ew = u0; for (k in 0..11) { val step = (u0 - ay * cos(ew) + ax * sin(ew) - ew) / (1 - ax * cos(ew) - ay * sin(ew)); ew += step.coerceIn(-.95, .95); if (abs(step) < 1e-12) break }
        val se = sin(ew); val ce = cos(ew); val ec = ax * ce + ay * se; val es = ax * se - ay * ce; val el = 1 - ax * ax - ay * ay; val pl = aa * el; val r = aa * (1 - ec); val bl = sqrt(el); val g = es / (1 + bl)
        val su = aa / r * (se - ay - ax * g); val cu = aa / r * (ce - ax + ay * g); val s2 = 2 * su * cu; val c2u = 1 - 2 * su * su; val p1 = k2 / pl; val p2 = p1 / pl
        val rk = r * (1 - 1.5 * p2 * bl * x3) + .5 * p1 * x1 * c2u; val uk = atan2(su, cu) - .25 * p2 * x7 * s2; val nk = node + 1.5 * p2 * c * s2; val ik = i0 + 1.5 * p2 * c * s * c2u
        require(rk > 1) { "Satelitul a reintrat în atmosferă conform elementelor" }
        val x = -sin(nk) * cos(ik); val y = cos(nk) * cos(ik)
        return doubleArrayOf((x * sin(uk) + cos(nk) * cos(uk)) * rk * re, (y * sin(uk) + sin(nk) * cos(uk)) * rk * re, sin(ik) * sin(uk) * rk * re)
    }
}

data class Look(val azimuth: Double, val elevation: Double, val km: Double)
data class SatPass(val start: Long, val top: Long, val end: Long, val maxElevation: Double, val from: Double, val to: Double)

object SatMath {
    const val QO100_LON = 25.9
    const val QO100_SHIFT = 8_089_500_000L
    private fun site(lat: Double, lon: Double, m: Double): DoubleArray { val f = 1 / 298.257223563; val e2 = f * (2 - f); val a = 6378.137; val p = Math.toRadians(lat); val l = Math.toRadians(lon); val n = a / sqrt(1 - e2 * sin(p).pow(2)); val h = m / 1000
        return doubleArrayOf((n + h) * cos(p) * cos(l), (n + h) * cos(p) * sin(l), (n * (1 - e2) + h) * sin(p)) }
    fun look(ecef: DoubleArray, lat: Double, lon: Double, m: Double = 0.0): Look {
        val o = site(lat, lon, m); val x = ecef[0] - o[0]; val y = ecef[1] - o[1]; val z = ecef[2] - o[2]; val p = Math.toRadians(lat); val l = Math.toRadians(lon)
        val s = sin(p) * cos(l) * x + sin(p) * sin(l) * y - cos(p) * z; val e = -sin(l) * x + cos(l) * y; val u = cos(p) * cos(l) * x + cos(p) * sin(l) * y + sin(p) * z; val r = sqrt(x * x + y * y + z * z)
        return Look((Math.toDegrees(atan2(e, -s)) + 360) % 360, Math.toDegrees(asin((u / r).coerceIn(-1.0, 1.0))), r)
    }
    fun gmst(ms: Long): Double { val d = ms / 86400000.0 + 2440587.5 - 2451545.0; val t = d / 36525; val g = 280.46061837 + 360.98564736629 * d + .000387933 * t * t; return Math.toRadians(((g % 360) + 360) % 360) }
    fun ecef(p: DoubleArray, ms: Long): DoubleArray { val g = gmst(ms); return doubleArrayOf(cos(g) * p[0] + sin(g) * p[1], -sin(g) * p[0] + cos(g) * p[1], p[2]) }
    fun look(s: Sgp4, ms: Long, lat: Double, lon: Double, m: Double = 0.0) = look(ecef(s.position(ms), ms), lat, lon, m)
    fun geo(lat: Double, lon: Double, slot: Double): Look { val l = Math.toRadians(slot); return look(doubleArrayOf(42164.17 * cos(l), 42164.17 * sin(l), 0.0), lat, lon) }
    /** Received frequency minus transmitted frequency for a downlink of [hz]; positive while approaching. */
    fun doppler(s: Sgp4, ms: Long, lat: Double, lon: Double, hz: Long): Double = -(look(s, ms + 500, lat, lon).km - look(s, ms - 500, lat, lon).km) / 299792.458 * hz
    fun passes(s: Sgp4, from: Long, hours: Int, lat: Double, lon: Double, minimum: Double = 0.0): List<SatPass> {
        fun el(t: Long) = look(s, t, lat, lon).elevation
        fun edge(a: Long, b: Long): Long { var x = a; var y = b; val up = el(b) > 0; while (y - x > 500) { val m = (x + y) / 2; if (el(m) > 0 == up) y = m else x = m }; return (x + y) / 2 }
        val out = ArrayList<SatPass>(); val end = from + hours * 3600000L; val step = 30000L; var t = from; var rise: Long? = if (el(t) > 0) t else null
        while (t < end && !Thread.currentThread().isInterrupted) { val n = t + step; val now = el(n) > 0
            if (now && rise == null) rise = edge(t, n)
            else if (!now && rise != null) { val begin: Long = rise; val set = edge(t, n); var a = begin; var b = set; while (b - a > 1000) { val x = a + (b - a) / 3; val y = b - (b - a) / 3; if (el(x) < el(y)) a = x else b = y }
                val top = (a + b) / 2; val e = el(top); if (e >= minimum) out.add(SatPass(begin, top, set, e, look(s, begin, lat, lon).azimuth, look(s, set, lat, lon).azimuth)); rise = null }
            t = n }
        // A high satellite may stay up longer than the time searched.
        if (s.deep) rise?.let { b -> val top = (b..end step 600_000L).maxBy { el(it) }; if (el(top) >= minimum) out.add(SatPass(b, top, end, el(top), look(s, b, lat, lon).azimuth, look(s, end, lat, lon).azimuth)) }
        return out
    }
    fun qo100Down(up: Long) = up + QO100_SHIFT
    fun qo100Up(down: Long) = down - QO100_SHIFT
    /** Narrow-band transponder edges leave room for the lower and upper beacons. */
    fun qo100Refusal(up: Long): String? = when { up !in 2_400_005_000L..2_400_495_000L -> "Uplink în afara transponderului de bandă îngustă (2400,005–2400,495 MHz)"; up in 2_400_245_000L..2_400_255_000L -> "Zona balizei centrale (10489,750 MHz)"; else -> null }
    fun duration(p: SatPass) = String.format(Locale.US, "%d:%02d", (p.end - p.start) / 60000, (p.end - p.start) / 1000 % 60)
}

/** A satellite followed by the receiver and the transmitter. Frequencies are the ones used on board. */
class SatTrack(val name: String, val down: Long?, private val orbit: Sgp4, private val lat: Double, private val lon: Double, val link: LinearBand? = null) {
    fun doppler(ms: Long, hz: Long): Double = runCatching { SatMath.doppler(orbit, ms, lat, lon, hz) }.getOrDefault(0.0)
    fun elevation(ms: Long): Double = runCatching { SatMath.look(orbit, ms, lat, lon).elevation }.getOrDefault(-90.0)
    /** Receive offset; zero below the horizon and when the receiver was moved to something else. */
    fun receive(ms: Long, tuned: Long): Double = if (!(link?.contains(tuned) == true || down != null && kotlin.math.abs(tuned - down) <= 50_000) || elevation(ms) <= 0) 0.0 else doppler(ms, tuned)
    /** Transmit offset, so that the satellite hears exactly [hz]. */
    fun transmit(ms: Long, hz: Long): Double = -doppler(ms, hz)
}

/** Sun position (NOAA low-precision equations, about 0.01 degrees) for grey line and day/night. */
object SunMath {
    fun declinationAndLongitude(ms: Long): Pair<Double, Double> {
        val d = ms / 86400000.0 + 2440587.5 - 2451545.0; val g = Math.toRadians(357.529 + .98560028 * d); val q = 280.459 + .98564736 * d; val l = Math.toRadians(q + 1.915 * sin(g) + .020 * sin(2 * g)); val e = Math.toRadians(23.439 - .00000036 * d)
        val ra = atan2(cos(e) * sin(l), cos(l)); val dec = asin(sin(e) * sin(l)); val lon = Math.toDegrees(ra - SatMath.gmst(ms)); return Math.toDegrees(dec) to ((lon + 540) % 360 + 360) % 360 - 180
    }
    fun elevation(ms: Long, lat: Double, lon: Double): Double { val (d, l) = declinationAndLongitude(ms); val a = Math.toRadians(lat); val b = Math.toRadians(d); return Math.toDegrees(asin(sin(a) * sin(b) + cos(a) * cos(b) * cos(Math.toRadians(lon - l)))) }
    /** Next crossings of the visible horizon within a day: time and true for sunrise. */
    fun crossings(from: Long, lat: Double, lon: Double): List<Pair<Long, Boolean>> {
        val out = ArrayList<Pair<Long, Boolean>>()
        fun up(t: Long): Boolean = elevation(t, lat, lon) > -0.833
        for (t in from until from + 86400000L step 300000L) {
            val n = t + 300000; if (up(t) == up(n)) continue
            var a = t; var b = n; val rise = up(n); while (b - a > 1000) { val m = (a + b) / 2; if (up(m) == rise) b = m else a = m }
            out.add(b to rise)
        }
        return out
    }
}

/** NCDXF/IARU international beacon network: 18 stations, 10 s slots, three-minute cycle, five bands. */
object HfBeacons {
    val bands = listOf(14_100_000L, 18_110_000L, 21_150_000L, 24_930_000L, 28_200_000L)
    val stations = listOf("4U1UN" to "New York", "VE8AT" to "Canada", "W6WX" to "California", "KH6RS" to "Hawaii", "ZL6B" to "Noua Zeelandă", "VK6RBP" to "Australia", "JA2IGY" to "Japonia", "RR9O" to "Siberia", "VR2B" to "Hong Kong",
        "4S7B" to "Sri Lanka", "ZS6DN" to "Africa de Sud", "5Z4B" to "Kenya", "4X6TU" to "Israel", "OH2B" to "Finlanda", "CS3B" to "Madeira", "LU4AA" to "Argentina", "OA4B" to "Peru", "YV5B" to "Venezuela")
    fun station(ms: Long, band: Int) = stations[(((ms / 10000) % 18).toInt() - band + 18) % 18]
}
