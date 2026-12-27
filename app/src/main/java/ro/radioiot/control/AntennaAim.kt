package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Where the phone, and an antenna fixed to it, points. Pure mathematics; the sensors are read by [AimSensor]. */
object AntennaAim {
    /** Which side of the phone looks along the antenna. */
    enum class Side(val title: String) { TOP("Marginea de sus"), BOTTOM("Marginea de jos"), LEFT("Marginea stângă"), RIGHT("Marginea dreaptă"), BACK("Spatele (camera)") }
    /** Azimuth 0 = north, elevation above the horizon; [tilt] 0 = horizontal polarisation, 90 = vertical. */
    data class Aim(val azimuth: Double, val elevation: Double, val tilt: Double)
    fun turn(v: Double) = ((v % 360) + 360) % 360
    /** Shortest way from [from] to [to]: positive to the right. */
    fun off(from: Double, to: Double) = turn(to - from + 180) - 180
    /** [m] is the 3x3 matrix of Android: device axes to east, magnetic north, up. */
    fun aim(m: FloatArray, side: Side, declination: Double = 0.0, azimuthOffset: Double = 0.0, elevationOffset: Double = 0.0): Aim {
        fun axis(i: Int, k: Int) = DoubleArray(3) { m[it * 3 + i].toDouble() * k }
        // Elements of a flat antenna lie across the boom, in the plane of the screen, or along the short side when the back points forward.
        val (f, w) = when (side) { Side.TOP -> axis(1, 1) to axis(0, 1); Side.BOTTOM -> axis(1, -1) to axis(0, 1); Side.LEFT -> axis(0, -1) to axis(1, 1); Side.RIGHT -> axis(0, 1) to axis(1, 1); Side.BACK -> axis(2, -1) to axis(0, 1) }
        val el = Math.toDegrees(asin(f[2].coerceIn(-1.0, 1.0))); val level = hypot(f[0], f[1])
        val tilt = if (level < .02) 0.0 else Math.toDegrees(asin((abs(w[2]) / level).coerceIn(0.0, 1.0)))
        return Aim(turn(Math.toDegrees(atan2(f[0], f[1])) + declination + azimuthOffset), (el + elevationOffset).coerceIn(-90.0, 90.0), tilt)
    }
    fun polarisation(tilt: Double) = when { tilt < 20 -> "orizontală"; tilt > 70 -> "verticală"; else -> "înclinată la ${tilt.roundToInt()}°" }

    /** Smooths directions without the jump between 359 and 0 degrees. */
    class Smooth(private val part: Double = .18) { private var x = 0.0; private var y = 0.0; private var e = 0.0; private var t = 0.0; private var on = false
        fun add(a: Aim): Aim { val r = Math.toRadians(a.azimuth); if (!on) { x = cos(r); y = sin(r); e = a.elevation; t = a.tilt; on = true } else { x += (cos(r) - x) * part; y += (sin(r) - y) * part; e += (a.elevation - e) * part; t += (a.tilt - t) * part }
            return Aim(turn(Math.toDegrees(atan2(y, x))), e, t) }
        fun clear() { on = false } }

    /** What to do now, in words; null when the direction is inside the tolerance. */
    fun advice(turn: Double, up: Double?, tolerance: Double = 3.0): String? { val l = ArrayList<String>()
        if (abs(turn) > tolerance) l += (if (abs(turn) > 150) "Întoarce-te" else if (turn > 0) "Rotește la dreapta" else "Rotește la stânga") + " ${abs(turn).roundToInt()}°"
        if (up != null && abs(up) > tolerance) l += (if (up > 0) "ridică" else "coboară") + " ${abs(up).roundToInt()}°"
        return l.takeIf { it.isNotEmpty() }?.joinToString(", ")?.replaceFirstChar(Char::uppercase) }
    /** Pause between two vibrations: shorter when closer; null is a steady signal. */
    fun beat(error: Double) = if (error <= 3) null else (120 + min(error, 90.0) * 12).toLong()
    /** A nearby iron mast, car or magnet changes the strength of the field; both values in microtesla. */
    fun disturbed(measured: Double, expected: Double) = expected > 1 && abs(measured - expected) / expected > .25

    /** Angle above the horizon towards a point at [km], both heights above the sea in metres, with standard refraction. */
    fun rise(km: Double, own: Double, other: Double): Double { if (km < .001) return 0.0; val d = km * 1000; return Math.toDegrees(atan((other - own) / d - d / (2 * Terrain.K * Terrain.EARTH * 1000))) }
    fun words(a: Double) = "${a.roundToInt().mod(360)}° ${SatGuide.direction(a)}"
}

/** Relative reception pattern built from levels read while the antenna turns. */
object AntennaPattern {
    data class Sample(val at: Long, val azimuth: Double, val elevation: Double, val level: Double)
    /** [db] per 5 degree sector, relative to the strongest; null where nothing was measured. */
    class Result(val db: List<Double?>, val peak: Double, val covered: Int, val width: Double?, val frontBack: Double?, val side: Pair<Double, Double>?, val range: Double)
    const val STEP = 5; private const val N = 360 / STEP
    /** Median per sector: a short fade or a passing signal does not become a lobe. */
    fun analyse(l: List<Sample>): Result? {
        val box = Array(N) { ArrayList<Double>() }; for (s in l) if (s.level.isFinite()) box[(AntennaAim.turn(s.azimuth + STEP / 2.0) / STEP).toInt().mod(N)] += s.level
        val raw = box.map { b -> if (b.isEmpty()) null else b.sorted().let { it[it.size / 2] } }; val have = raw.count { it != null }; if (have < 3) return null
        val top = raw.filterNotNull().max(); val db = raw.map { it?.minus(top) }; val p = db.indexOfFirst { it == 0.0 }
        // Walks from the peak to the first crossing of -3 dB; a gap in the measurement ends the search.
        fun edge(way: Int): Double? { var last = 0.0; for (i in 1 until N / 2) { val v = db[(p + way * i).mod(N)] ?: return null; if (v <= -3) return (i - 1 + (last + 3) / (last - v)) * STEP; last = v }; return null }
        val a = edge(1); val b = edge(-1); val back = (-2..2).mapNotNull { db[(p + N / 2 + it).mod(N)] }.maxOrNull()
        // The main lobe ends at the first minimum on each side; the strongest sector outside it is the side lobe.
        fun foot(way: Int): Int { var i = 1; while (i < N / 2) { val v = db[(p + way * i).mod(N)] ?: break; val n = db[(p + way * (i + 1)).mod(N)] ?: break; if (v < -3 && n > v + .5) break; i++ }; return i }
        val r = foot(1); val q = foot(-1); val side = (0 until N).filter { val k = (it - p).mod(N); k > r && k < N - q && db[it] != null }.maxByOrNull { db[it]!! }?.let { it * STEP.toDouble() to db[it]!! }
        return Result(db, p * STEP.toDouble(), have * 100 / N, if (a != null && b != null) a + b else null, if (have * 100 / N >= 60) back?.let { -it } else null, side, -db.filterNotNull().min())
    }
    fun words(r: Result): String = listOfNotNull("Cel mai puternic: ${AntennaAim.words(r.peak)}", r.width?.let { "Lățimea la −3 dB: ${it.roundToInt()}°" } ?: "Lățimea la −3 dB: nu ajung datele", r.frontBack?.let { "Față/spate: ${one(it)} dB" },
        r.side?.takeIf { it.second > -20 }?.let { "Al doilea maxim: ${AntennaAim.words(it.first)}, cu ${one(-it.second)} dB mai slab" }, "Măsurat: ${r.covered}% din cerc").joinToString("\n")
    fun csv(l: List<Sample>, hz: Long) = "utc_ms,azimuth_deg,elevation_deg,level_dbfs,frequency_hz\n" + l.joinToString("\n") { String.format(Locale.US, "%d,%.1f,%.1f,%.2f,%d", it.at, it.azimuth, it.elevation, it.level, hz) }
    fun read(csv: String) = csv.lineSequence().drop(1).mapNotNull { l -> val p = l.split(','); if (p.size < 4) null else runCatching { Sample(p[0].toLong(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble()) }.getOrNull() }.toList()
    fun one(v: Double) = String.format(Locale.US, "%.1f", v).replace('.', ',')
}
