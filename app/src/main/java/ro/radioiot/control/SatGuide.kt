package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** One way of using a satellite. [tone] is the CTCSS its receiver expects. */
class SatUse(val name: String, val down: Long, val up: Long? = null, val tone: Double? = null)
/** A satellite worth trying, in plain words. Transponder limits are in [LinearBand]. */
class SatInfo(val id: Int, val name: String, val plain: String, val uses: List<SatUse>, val tip: String)

/** Frequencies from the AMSAT FM (17 December 2026) and linear (31 October 2026) lists, compared with SatNOGS on 26 December 2026. */
object SatGuide {
    val all = listOf(
        SatInfo(25544, "ISS", "Stația spațială: voce, imagini și APRS. Cea mai ușor de auzit", listOf(SatUse("Voce și imagini", 145_800_000), SatUse("Repetor FM", 437_800_000, 145_990_000, 67.0), SatUse("APRS", 145_825_000, 145_825_000)), "Vocea și imaginile se aud numai la evenimente anunțate. Repetorul și APRS sunt pornite pe rând."),
        SatInfo(27607, "SO-50", "Repetor FM: se poate lucra cu o stație portabilă", listOf(SatUse("Repetor FM", 436_795_000, 145_850_000, 67.0)), "Dacă tace, repetorul se armează cu 2 secunde de purtătoare și ton 74,4 Hz, apoi se folosește tonul 67 Hz."),
        SatInfo(61781, "AO-123", "Repetor FM: se poate lucra cu o stație portabilă", listOf(SatUse("Repetor FM", 435_400_000, 145_850_000, 67.0)), "Nu este pornit tot timpul."),
        SatInfo(43017, "AO-91", "Repetor FM cu bateria slăbită", listOf(SatUse("Repetor FM", 145_960_000, 435_250_000)), "Nu emite spre el când este în umbra Pământului: AMSAT cere asta, ca să nu se descarce bateria."),
        SatInfo(44909, "RS-44", "Voce SSB și Morse, treceri lungi", emptyList(), "Cere receptor SSB. Baliza Morse este pe 435,605 MHz."),
        SatInfo(7530, "AO-7", "Voce SSB și Morse. Lansat în 1974", emptyList(), "Merge numai în lumina soarelui și alternează între două moduri; aici este modul B."),
        SatInfo(39444, "AO-73", "Voce SSB și Morse", emptyList(), "Transponderul este pornit mai ales în umbra Pământului."),
        SatInfo(24278, "FO-29", "Voce SSB și Morse, orbită înaltă", emptyList(), "Este pornit după program și se oprește când scade tensiunea."),
        SatInfo(43803, "JO-97", "Voce SSB și Morse", emptyList(), "Semnal slab; ajută o antenă direcțională."))
    fun of(id: Int) = all.firstOrNull { it.id == id }

    /** At least three decimals, as frequencies are spoken: 145,800. */
    fun mhz(hz: Long) = HamBands.mhz(hz).let { t -> val d = t.substringAfter('.', ""); t.substringBefore('.') + "," + d.padEnd(3, '0') }
    fun quality(elevation: Double) = when { elevation >= 60 -> "foarte bună"; elevation >= 30 -> "bună"; elevation >= 15 -> "joasă, cere orizont liber"; else -> "foarte joasă" }
    fun span(ms: Long): String { val s = max(0, ms / 1000); return when { s >= 86_400 -> "${s / 86_400} z ${s % 86_400 / 3600} h"; s >= 3600 -> "${s / 3600} h ${s % 3600 / 60} min"; s >= 60 -> "${s / 60} min ${s % 60} s"; else -> "$s s" } }
    /** Short form for lists: "peste 23 min". */
    fun soon(p: SatPass, now: Long) = if (p.start <= now) "acum pe cer" else "peste " + ((p.start - now + 30_000) / 60_000).let { m -> if (m < 60) "$m min" else "${m / 60} h ${m % 60} min" }
    private val points = listOf("nord", "nord-est", "est", "sud-est", "sud", "sud-vest", "vest", "nord-vest")
    fun direction(azimuth: Double) = points[((azimuth + 22.5) / 45).toInt().mod(8)]

    /** Place on a sky chart of radius 1 with the zenith in the middle; x to the east, y down, north up. */
    fun sky(l: Look): Pair<Double, Double> { val r = (90 - l.elevation.coerceIn(0.0, 90.0)) / 90; val a = Math.toRadians(l.azimuth); return r * sin(a) to -r * cos(a) }
    fun track(s: Sgp4, p: SatPass, lat: Double, lon: Double, n: Int = 40) = (0..n).map { SatMath.look(s, p.start + (p.end - p.start) * it / n, lat, lon) }

    /** The point under the satellite and its height, on the WGS-84 ellipsoid. */
    class Under(val lat: Double, val lon: Double, val km: Double)
    fun under(s: Sgp4, ms: Long): Under {
        val e = SatMath.ecef(s.position(ms), ms); val a = 6378.137; val f = 1 / 298.257223563; val e2 = f * (2 - f); val r = hypot(e[0], e[1]); var lat = atan2(e[2], r * (1 - e2)); var h = 0.0
        repeat(6) { val n = a / sqrt(1 - e2 * sin(lat).pow(2)); h = if (abs(lat) < 1.4) r / cos(lat) - n else abs(e[2]) / abs(sin(lat)) - n * (1 - e2); lat = atan2(e[2], r * (1 - e2 * n / (n + h))) }
        return Under(Math.toDegrees(lat), Math.toDegrees(atan2(e[1], e[0])), h)
    }
    /** Edge of the area that sees the satellite, as latitude and longitude. */
    fun footprint(u: Under, n: Int = 72): List<Pair<Double, Double>> { val d = acos(6371.0 / (6371.0 + max(1.0, u.km))); val p = Math.toRadians(u.lat)
        return (0..n).map { i -> val b = 2 * PI * i / n; val y = asin((sin(p) * cos(d) + cos(p) * sin(d) * cos(b)).coerceIn(-1.0, 1.0)); val x = Math.toRadians(u.lon) + atan2(sin(b) * sin(d) * cos(p), cos(d) - sin(p) * sin(y)); Math.toDegrees(y) to (Math.toDegrees(x) + 540).mod(360.0) - 180 } }
    fun place(u: Under) = String.format(Locale.forLanguageTag("ro-RO"), "%.0f° %s, %.0f° %s · %.0f km înălțime", abs(u.lat), if (u.lat >= 0) "N" else "S", abs(u.lon), if (u.lon >= 0) "E" else "V", u.km)
}
