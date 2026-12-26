package ro.radioiot.control

import kotlin.math.*

/** Plain words, listening frequencies and the NOAA bulletin for the short wave page. */
object HfGuide {
    /** [hz] is the dial frequency; for Morse it is the carrier. */
    data class Use(val id: String, val icon: String, val name: String, val detail: String, val hz: Long, val rx: RxMode, val live: LiveMode? = null, val tx: TxKind? = null)
    // IARU Region 1 centres of activity. Voice on 160 m and 60 m has none: there the start of the voice segment is used.
    private val voice = mapOf("160 m" to 1_843_000L, "80 m" to 3_690_000L, "60 m" to 5_354_000L, "40 m" to 7_090_000L, "20 m" to 14_285_000L, "17 m" to 18_130_000L, "15 m" to 21_285_000L, "12 m" to 24_950_000L, "10 m" to 28_360_000L, "6 m" to 50_150_000L)
    private val morse = mapOf("160 m" to 1_836_000L, "80 m" to 3_560_000L, "60 m" to 5_352_500L, "40 m" to 7_030_000L, "30 m" to 10_116_000L, "20 m" to 14_060_000L, "17 m" to 18_086_000L, "15 m" to 21_060_000L, "12 m" to 24_906_000L, "10 m" to 28_060_000L, "6 m" to 50_090_000L)
    val bands: List<HamBand> = HfLive.bands.values.map { n -> HamBands.all.first { it.name == n } }
    fun band(name: String) = bands.firstOrNull { it.name == name }
    /** Below 10 MHz amateurs speak on the lower sideband, except on 60 m. */
    fun side(b: HamBand) = if (b.low < 10_000_000 && b.name != "60 m") RxMode.LSB else RxMode.USB
    fun uses(name: String): List<Use> {
        val b = band(name) ?: return emptyList(); val spots = HamBands.spots.filter { it.hz in b.low..b.high }
        fun spot(n: String) = spots.firstOrNull { it.name == n }
        return buildList {
            voice[name]?.let { add(Use("voice", "mic", "Voce", "Oameni care vorbesc. Plimbă acordul în jurul frecvenței.", it, side(b), tx = TxKind.VOICE)) }
            morse[name]?.let { add(Use("cw", "sound", "Telegrafie (Morse)", "Aplicația scrie literele pe ecran.", it, RxMode.USB, LiveMode.CW, TxKind.CW)) }
            spot("FT8")?.let { add(Use("ft8", "chat", "FT8", "Mesaje scurte, chiar și cu semnal slab. Cel mai folosit.", it.hz, it.rx, LiveMode.FT8, TxKind.FT8)) }
            spot("FT4")?.let { add(Use("ft4", "chat", "FT4", "Ca FT8, dar de două ori mai rapid.", it.hz, it.rx, LiveMode.FT4, TxKind.FT4)) }
            spot("WSPR")?.let { add(Use("wspr", "signal", "WSPR", "Balize foarte slabe, câte două minute fiecare.", it.hz, it.rx, LiveMode.WSPR, TxKind.WSPR)) }
            spot("SSTV")?.let { add(Use("sstv", "camera", "Imagini (SSTV)", "Se ascultă aici; imaginea o vezi din Receptoare / Decodoare.", it.hz, it.rx, tx = TxKind.SSTV)) }
            HfBeacons.bands.firstOrNull { it in b.low..b.high }?.let { add(Use("ibp", "radio", "Balizele internaționale", "18 stații din toată lumea, pe rând, în Morse.", it, RxMode.USB, LiveMode.CW)) }
            spot("Centru de urgență IARU")?.let { add(Use("emcomm", "alert", "Frecvența de urgență", "Se folosește la dezastre. Doar ascultă dacă nu este o urgență.", it.hz, it.rx, tx = TxKind.VOICE)) }
        }
    }
    /** What a band is usually good for at this height of the Sun: a general rule, never shown as a measurement. */
    fun usual(sun: Double): List<String> = when { sun > 6 -> listOf("20 m", "17 m", "15 m"); sun > -6 -> listOf("40 m", "30 m", "20 m"); else -> listOf("80 m", "40 m", "160 m") }
    fun light(sun: Double) = when { sun > 6 -> "zi"; sun > -6 -> "linia gri"; else -> "noapte" }
    fun count(n: Int, one: String, many: String) = when { n == 1 -> one; n % 100 in 1..19 || n == 0 -> "$n $many"; else -> "$n de $many" }
    fun reach(b: BandReport) = count(b.links, "o legătură", "legături") + if (b.best <= 0) " · numai semnale slabe" else " · ${b.best} km" + if (b.toward.isBlank()) "" else " spre ${b.toward.replace('W', 'V')}"

    /** Values of the WWV bulletin; a missing one stays null. */
    data class Bulletin(val flux: Int?, val a: Int?, val k: Double?, val issued: String?)
    fun bulletin(s: String): Bulletin {
        fun one(r: String) = Regex(r, setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).find(s)?.groupValues?.get(1)
        return Bulletin(one("Solar flux\\s+(\\d{2,3})\\b")?.toIntOrNull(), one("A-index\\s+(\\d{1,3})\\b")?.toIntOrNull(), one("K-index\\s+at\\b.{0,60}?\\bwas\\s+(\\d(?:\\.\\d+)?)")?.toDoubleOrNull()?.takeIf { it <= 9 }, one(":Issued:\\s*([^\\r\\n]+)")?.trim())
    }
    fun quiet(k: Double) = when { k < 3 -> "Câmp magnetic liniștit: bine pentru distanțe mari."; k < 4 -> "Câmp magnetic ușor agitat."; k < 5 -> "Câmp magnetic agitat: distanțele mari pot avea de suferit, mai ales spre nord."; else -> "Furtună magnetică: benzile de unde scurte pot fi foarte slabe." }
    fun flux(f: Int) = when { f < 90 -> "Soare puțin activ: benzile de 10–15 m se deschid rar."; f < 130 -> "Soare cu activitate medie: 15 m și 17 m au șanse ziua."; else -> "Soare activ: 10–15 m au șanse bune ziua." }

    /** Height of the Sun for a whole map, with the position of the Sun calculated once. */
    class Sun(ms: Long) {
        private val at = SunMath.declinationAndLongitude(ms); private val s = sin(Math.toRadians(at.first)); private val c = cos(Math.toRadians(at.first))
        fun elevation(lat: Double, lon: Double): Double { val y = Math.toRadians(lat); return Math.toDegrees(asin((sin(y) * s + cos(y) * c * cos(Math.toRadians(lon - at.second))).coerceIn(-1.0, 1.0))) }
    }
}
