package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Maidenhead locators and textbook RF formulas used by the amateur radio tools. */
object HamMath {
    private val locatorRx = Regex("[A-R]{2}[0-9]{2}([A-X]{2}([0-9]{2})?)?")
    fun validLocator(s: String) = locatorRx.matches(s.trim().uppercase(Locale.ROOT))

    /** [pairs]: 2 = KN44, 3 = KN44HD, 4 = KN44HD12. */
    fun locator(lat: Double, lon: Double, pairs: Int = 3): String {
        require(lat in -90.0..90.0 && lon in -180.0..180.0 && pairs in 1..4) { "Coordonate invalide" }
        var x = min(lon + 180, 360 - 1e-9); var y = min(lat + 90, 180 - 1e-9)
        val out = StringBuilder(); var stepX = 20.0; var stepY = 10.0
        for (i in 0 until pairs) {
            // The epsilon absorbs rounding at square edges; the limit keeps the pole and the date line in the last square.
            val last = if (i == 0) 17 else if (i % 2 == 0) 23 else 9
            val a = min((x / stepX + 1e-9).toInt(), last); val b = min((y / stepY + 1e-9).toInt(), last)
            val base = if (i % 2 == 0) 'A' else '0'
            out.append(base + a).append(base + b)
            x = max(0.0, x - a * stepX); y = max(0.0, y - b * stepY)
            val n = if (i % 2 == 0) 10 else 24
            stepX /= n; stepY /= n
        }
        return out.toString()
    }

    /** Centre of the square as latitude, longitude. */
    fun center(locator: String): Pair<Double, Double> {
        val s = locator.trim().uppercase(Locale.ROOT)
        require(validLocator(s)) { "Locator invalid (exemplu: KN44 sau KN44HD)" }
        var lon = -180.0; var lat = -90.0; var stepX = 20.0; var stepY = 10.0
        for (i in 0 until s.length / 2) {
            val base = if (i % 2 == 0) 'A' else '0'
            lon += (s[i * 2] - base) * stepX; lat += (s[i * 2 + 1] - base) * stepY
            if (i < s.length / 2 - 1) { val n = if (i % 2 == 0) 10 else 24; stepX /= n; stepY /= n }
        }
        return lat + stepY / 2 to lon + stepX / 2
    }

    fun wattsToDbm(w: Double): Double { require(w > 0 && w.isFinite()) { "Puterea trebuie să fie pozitivă" }; return 10 * log10(w * 1000) }
    fun dbmToWatts(dbm: Double): Double { require(dbm in -200.0..100.0) { "Nivel dBm în afara intervalului" }; return 10.0.pow(dbm / 10) / 1000 }
    fun wavelength(mhz: Double): Double { require(mhz in .1..300000.0) { "Frecvență invalidă" }; return 299.792458 / mhz }

    data class Swr(val reflection: Double, val returnLoss: Double, val reflectedPercent: Double, val mismatchLoss: Double)
    fun swr(value: Double): Swr {
        require(value in 1.0..1000.0) { "SWR trebuie să fie cel puțin 1" }
        val g = (value - 1) / (value + 1)
        return Swr(g, if (g == 0.0) Double.POSITIVE_INFINITY else -20 * log10(g), g * g * 100, -10 * log10(1 - g * g))
    }

    /** Free-space path loss in dB. */
    fun pathLoss(km: Double, mhz: Double): Double { require(km > 0 && mhz > 0) { "Distanță sau frecvență invalidă" }; return 20 * log10(km) + 20 * log10(mhz) + 32.4478 }
    /** Radius of the first Fresnel zone at mid-path, metres. */
    fun fresnel(km: Double, mhz: Double): Double { require(km > 0 && mhz > 0) { "Distanță sau frecvență invalidă" }; return sqrt(wavelength(mhz) * km * 1000) / 2 }
    /** Radio horizon with 4/3 Earth radius, km; heights in metres. */
    fun horizon(a: Double, b: Double): Double { require(a >= 0 && b >= 0) { "Înălțime invalidă" }; return 4.1218 * (sqrt(a) + sqrt(b)) }
}
