package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Path profile, clearance and estimated loss between two antennas. Every value here is calculated, never measured. */
object Terrain {
    const val EARTH = 6371.0
    /** Standard atmosphere bends radio waves as if the Earth were a third larger. */
    const val K = 4.0 / 3
    data class Point(val km: Double, val lat: Double, val lon: Double, val ground: Double)
    /** Point at the part [f] of the great circle between two places. */
    fun between(a: Pair<Double, Double>, b: Pair<Double, Double>, f: Double): Pair<Double, Double> {
        val y1 = Math.toRadians(a.first); val x1 = Math.toRadians(a.second); val y2 = Math.toRadians(b.first); val x2 = Math.toRadians(b.second)
        val d = 2 * asin(sqrt((sin((y2 - y1) / 2).pow(2) + cos(y1) * cos(y2) * sin((x2 - x1) / 2).pow(2)).coerceIn(0.0, 1.0))); if (d < 1e-12) return a
        val p = sin((1 - f) * d) / sin(d); val q = sin(f * d) / sin(d); val x = p * cos(y1) * cos(x1) + q * cos(y2) * cos(x2); val y = p * cos(y1) * sin(x1) + q * cos(y2) * sin(x2); val z = p * sin(y1) + q * sin(y2)
        return Math.toDegrees(atan2(z, hypot(x, y))) to Math.toDegrees(atan2(y, x))
    }
    /** The place at [km] from [a] in the direction [azimuth]. */
    fun away(a: Pair<Double, Double>, azimuth: Double, km: Double): Pair<Double, Double> { val d = km / EARTH; val t = Math.toRadians(azimuth); val y = Math.toRadians(a.first); val z = asin((sin(y) * cos(d) + cos(y) * sin(d) * cos(t)).coerceIn(-1.0, 1.0))
        val x = Math.toRadians(a.second) + atan2(sin(t) * sin(d) * cos(y), cos(d) - sin(y) * sin(z)); return Math.toDegrees(z) to (Math.toDegrees(x) + 540) % 360 - 180 }
    /** How much the Earth rises between the ends, metres. */
    fun bulge(d1: Double, d2: Double) = d1 * d2 * 1000 / (2 * K * EARTH)
    /** Radius of the first Fresnel zone at a point of the path, metres. */
    fun fresnel(d1: Double, d2: Double, mhz: Double) = sqrt(HamMath.wavelength(mhz) * d1 * d2 * 1000 / (d1 + d2))

    /** [clear] is the smallest part of the first Fresnel zone left free; negative when the direct line is cut at [worst]. */
    class Path(val km: Double, val mhz: Double, val from: Double, val to: Double, val points: List<Point>, val clear: Double, val worst: Point?, val room: Double, val free: Double, val diffraction: Double) { val loss get() = free + diffraction; val open get() = clear >= .6; val visible get() = clear > 0 }
    fun path(points: List<Point>, own: Double, other: Double, mhz: Double): Path {
        require(points.size >= 3) { "Prea puține puncte de relief" }; val d = points.last().km; require(d > .05) { "Locurile sunt prea apropiate" }; require(mhz in 1.0..300000.0) { "Frecvență invalidă" }
        val a = points.first().ground + own; val b = points.last().ground + other; var clear = 9.0; var worst: Point? = null; var room = 0.0
        for (p in points.subList(1, points.size - 1)) { val h = a + (b - a) * p.km / d - bulge(p.km, d - p.km) - p.ground; val c = h / fresnel(p.km, d - p.km, mhz); if (c < clear) { clear = c; worst = p; room = h } }
        return Path(d, mhz, a, b, points, clear, worst, room, HamMath.pathLoss(d, mhz), bullington(points, a, b, mhz))
    }
    /** Single knife edge, Recommendation ITU-R P.526. */
    fun edge(v: Double) = if (v <= -.78) 0.0 else 6.9 + 20 * log10(sqrt((v - .1).pow(2) + 1) + v - .1)
    /** Bullington construction of Recommendation ITU-R P.526: heights in metres, distances in kilometres. */
    fun bullington(points: List<Point>, a: Double, b: Double, mhz: Double): Double {
        val d = points.last().km; val c = 1 / (K * EARTH); val w = HamMath.wavelength(mhz); val mid = points.subList(1, points.size - 1)
        fun raised(p: Point) = p.ground + 500 * c * p.km * (d - p.km)
        val up = mid.maxOf { (raised(it) - a) / it.km }; val straight = (b - a) / d
        val one = if (up < straight) mid.maxOf { p -> (raised(p) - (a * (d - p.km) + b * p.km) / d) * sqrt(.002 * d / (w * p.km * (d - p.km))) }
        else { val down = mid.maxOf { (raised(it) - b) / (d - it.km) }; val x = ((b - a + down * d) / (up + down)).coerceIn(d * 1e-3, d * (1 - 1e-3)); (a + up * x - (a * (d - x) + b * x) / d) * sqrt(.002 * d / (w * x * (d - x))) }
        val l = edge(one); return l + (1 - exp(-l / 6)) * (10 + .02 * d)
    }
    /** Extra height for both antennas that frees 60% of the first Fresnel zone, metres; null when more than 300 m are needed. */
    fun raise(points: List<Point>, own: Double, other: Double, mhz: Double): Int? = (0..300 step 1).firstOrNull { path(points, own + it, other + it, mhz).open }

    /** Expected level at the receiver; gains in dBi, losses in dB. */
    fun received(watts: Double, gainOwn: Double, gainOther: Double, cable: Double, p: Path) = HamMath.wattsToDbm(watts) + gainOwn + gainOther - cable - p.loss
    fun verdict(p: Path) = when { p.open -> "Vedere directă, cu loc liber destul"; p.visible -> "Vedere directă, dar terenul trece aproape"; else -> "Calea directă este acoperită de teren" }
    fun meters(v: Double) = "${v.roundToInt()} m"; fun km(v: Double) = String.format(Locale.US, if (v < 10) "%.1f" else "%.0f", v).replace('.', ',') + " km"

    /** Elevation tiles in Terrarium form (Terrain Tiles, open data on AWS): zoom, column, row and the pixel inside. */
    data class Cell(val z: Int, val x: Int, val y: Int, val px: Int, val py: Int)
    fun zoom(km: Double) = if (km <= 60) 11 else if (km <= 200) 10 else 9
    fun cell(lat: Double, lon: Double, z: Int): Cell { val n = 1 shl z; val x = (AprsMercator.x(lon) * n).coerceIn(0.0, n - 1e-9); val y = (AprsMercator.y(lat) * n).coerceIn(0.0, n - 1e-9); return Cell(z, x.toInt(), y.toInt(), ((x - floor(x)) * 256).toInt(), ((y - floor(y)) * 256).toInt()) }
    fun height(argb: Int) = ((argb shr 16) and 255) * 256.0 + ((argb shr 8) and 255) + (argb and 255) / 256.0 - 32768
}
