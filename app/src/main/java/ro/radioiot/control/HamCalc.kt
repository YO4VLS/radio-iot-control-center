package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Conductor choices for antenna lengths. The metal barely changes the length; insulation does. */
data class AntennaWire(val name: String, val factor: Double, val note: String)
object HamAntenna {
    /** Usual starting value for thin bare wire, end effect included: 143 / MHz for a half wave. */
    const val BARE = .95
    val wires = listOf(
        AntennaWire("Cupru neizolat", BARE, "Pierderi mici. Se întinde în timp, dacă este recopt."),
        AntennaWire("Cupru cu izolație subțire (PVC)", .93, "Izolația scurtează antena cu circa 2%. Depinde de grosimea ei."),
        AntennaWire("Cupru cu izolație groasă", .91, "Izolația groasă scurtează antena cu circa 4%."),
        AntennaWire("Oțel sau inox neizolat", BARE, "Lungimea este practic aceeași ca la cupru, dar pierderile sunt mai mari, mai ales pe unde scurte."),
        AntennaWire("Oțel cuprat neizolat", BARE, "Rezistent la întindere. În radiofrecvență se poartă aproape ca și cuprul."),
        AntennaWire("Aluminiu: sârmă, tijă sau țeavă", BARE, "Pierderi mici. Cu cât țeava este mai groasă, cu atât antena iese mai scurtă: lasă rezervă pentru ajustare."))
    enum class Type(val title: String) { DIPOLE("Dipol λ/2"), VEE("Dipol în V inversat"), VERTICAL("Verticală λ/4 (ground plane)"), FIVE("Verticală 5/8 λ"), DELTA("Delta loop"), QUAD("Buclă pătrată (quad)") }
    /** Velocity factor of solid polyethylene coaxial cable, for the matching section. */
    const val COAX = .66
    private fun m(v: Double) = String.format(Locale.US, if (v < 1) "%.3f" else "%.2f", v).replace('.', ',') + " m"
    /** Closed loops: 306 / MHz for bare wire, corrected only for insulation. */
    fun loop(mhz: Double, factor: Double) = 306 / mhz * factor / BARE
    fun answer(type: Type, mhz: Double, factor: Double): String {
        require(factor in .3..1.0) { "Factor de scurtare între 0,3 și 1" }; val l = HamMath.wavelength(mhz); val h = l / 2 * factor; val q = l / 4 * factor
        return "Lungime de undă: ${m(l)}\n" + when (type) {
            Type.DIPOLE -> "Lungime totală: ${m(h)}\nFiecare braț: ${m(h / 2)}\nImpedanță: aproximativ 50–75 Ω, după înălțime. Pune un balun 1:1."
            Type.VEE -> "Lungime totală, de pornire: ${m(h)}\nFiecare braț: ${m(h / 2)}\nUnghi între brațe: cel puțin 90°. De obicei trebuie scurtat puțin față de dipolul drept."
            Type.VERTICAL -> "Element vertical: ${m(q)}\nRadiale: 4 bucăți de ${m(q)}\nCu radialele înclinate la 45°, impedanța se apropie de 50 Ω."
            Type.FIVE -> "Element vertical: ${m(l * 5 / 8 * factor)}\nRadiale: ${m(q)}\nNu are 50 Ω: cere o bobină sau alt circuit de adaptare la bază."
            Type.DELTA -> { val t = loop(mhz, factor); "Perimetru: ${m(t)}\nFiecare latură, la triunghi echilateral: ${m(t / 3)}\nÎnălțimea triunghiului: ${m(t / 3 * sqrt(3.0) / 2)}\nImpedanță: aproximativ 100–120 Ω în spațiu liber; lângă sol variază mult.\n" +
                "Adaptare la 50 Ω: ${m(l / 4 * COAX)} de cablu coaxial de 75 Ω cu factor 0,66, sau balun 2:1.\nAlimentare la mijlocul bazei: polarizare orizontală. Aproape de un colț de jos: mai mult verticală, bună pentru distanțe mari." }
            Type.QUAD -> { val t = loop(mhz, factor); "Perimetru: ${m(t)}\nFiecare latură: ${m(t / 4)}\nImpedanță: aproximativ 100–120 Ω.\nAdaptare la 50 Ω: ${m(l / 4 * COAX)} de cablu coaxial de 75 Ω cu factor 0,66, sau balun 2:1." } }
    }
}

/** Conversions used by radio amateurs; every unit is computed through one base unit. */
object HamUnits {
    class Unit(val name: String, val toBase: (Double) -> Double, val fromBase: (Double) -> Double) { constructor(name: String, factor: Double) : this(name, { it * factor }, { it / factor }) }
    class Group(val name: String, val units: List<Unit>, val start: Double, val from: Int, val note: String, val valid: (Double) -> Boolean = { true }, val extra: (Double) -> String = { "" })
    private fun volts(w: Double) = sqrt(w * 50)
    /** S9 is -73 dBm below 30 MHz and -93 dBm above it; one S unit is 6 dB. */
    fun sMeter(dbm: Double, s9: Double): String { val d = dbm - s9; return if (d >= .5) "S9+${d.roundToInt()} dB" else { val s = 9 + d / 6; if (s < 1) "sub S1" else "S${floor(s + 1e-9).toInt()}" } }
    private fun dbm(w: Double) = 10 * log10(w * 1000)
    val groups = listOf(
        Group("Putere și nivel", listOf(Unit("dBm", { 10.0.pow(it / 10) / 1000 }, ::dbm), Unit("W", 1.0), Unit("mW", 1e-3), Unit("µW", 1e-6), Unit("kW", 1e3), Unit("dBW", { 10.0.pow(it / 10) }, { 10 * log10(it) }),
            Unit("V pe 50 Ω", { it * it / 50 }, ::volts), Unit("µV pe 50 Ω", { (it * 1e-6).pow(2) / 50 }, { volts(it) * 1e6 }), Unit("dBµV pe 50 Ω", { (10.0.pow(it / 20) * 1e-6).pow(2) / 50 }, { 20 * log10(volts(it) * 1e6) })), 37.0, 0,
            "Tensiunile sunt valori efective, pe 50 Ω. Treptele S după convenția IARU: S9 = −73 dBm pe unde scurte și −93 dBm pe VHF/UHF.", { it > 0 }, { w -> "S-metru pe unde scurte: ${sMeter(dbm(w), -73.0)}\nS-metru pe VHF/UHF: ${sMeter(dbm(w), -93.0)}" }),
        Group("Frecvență și lungime de undă", listOf(Unit("MHz", 1e6), Unit("kHz", 1e3), Unit("Hz", 1.0), Unit("GHz", 1e9), Unit("m (lungime de undă)", { 299792458 / it }, { 299792458 / it }), Unit("cm (lungime de undă)", { 29979245800 / it }, { 29979245800 / it })), 145.5, 0, "Lungimea de undă este în aer liber, fără factor de scurtare.", { it > 0 }),
        Group("Decibeli și raport", listOf(Unit("dB", { it }, { it }), Unit("ori, ca putere", { 10 * log10(it) }, { 10.0.pow(it / 10) }), Unit("ori, ca tensiune", { 20 * log10(it) }, { 10.0.pow(it / 20) })), 3.0, 0, "3 dB înseamnă dublul puterii, 10 dB de zece ori, iar 6 dB o treaptă S."),
        Group("Câștig de antenă", listOf(Unit("dBd", { it + 2.15 }, { it - 2.15 }), Unit("dBi", { it }, { it })), 0.0, 0, "dBi compară cu o antenă ideală, dBd cu un dipol. Diferența este 2,15 dB."),
        Group("SWR", listOf(Unit("SWR", { require(it >= 1) { "SWR trebuie să fie cel puțin 1" }; (it - 1) / (it + 1) }, { (1 + it) / (1 - it) }), Unit("dB return loss", { 10.0.pow(-it / 20) }, { -20 * log10(it) }), Unit("% putere reflectată", { sqrt(it / 100) }, { it * it * 100 })), 1.5, 0, "Return loss mai mare înseamnă adaptare mai bună.", { it > 0 && it < 1 }),
        Group("Lungime și distanță", listOf(Unit("m", 1.0), Unit("cm", .01), Unit("mm", .001), Unit("km", 1000.0), Unit("picioare (ft)", .3048), Unit("inci (in)", .0254), Unit("mile terestre", 1609.344), Unit("mile marine", 1852.0)), 1.0, 0, "Utile pentru schemele de antene date în picioare și inci."),
        Group("Conductor: AWG și mm", listOf(Unit("AWG", { .127 * 92.0.pow((36 - it) / 39) }, { 36 - 39 * ln(it / .127) / ln(92.0) }), Unit("mm diametru", 1.0), Unit("mm² secțiune", { 2 * sqrt(it / PI) }, { PI * it * it / 4 })), 14.0, 0, "Diametrul este al cuprului plin, fără izolație.", { it > 0 }),
        Group("Viteză", listOf(Unit("km/h", 1.0), Unit("m/s", 3.6), Unit("noduri", 1.852), Unit("mile/h", 1.609344)), 100.0, 0, "APRS trimite viteza în noduri."),
        Group("Temperatură", listOf(Unit("°C", { it }, { it }), Unit("°F", { (it - 32) / 1.8 }, { it * 1.8 + 32 }), Unit("K", { it - 273.15 }, { it + 273.15 })), 20.0, 0, "Stațiile meteo APRS trimit temperatura în °F.", { it >= -273.15 }),
        Group("Presiune", listOf(Unit("hPa (mbar)", 1.0), Unit("mmHg", 1.33322387), Unit("inHg", 33.8638866)), 1013.25, 0, "Presiunea normală la nivelul mării este 1013,25 hPa.", { it > 0 }))
    fun number(v: Double): String { if (!v.isFinite()) return "—"; val a = abs(v); if (a != 0.0 && (a >= 1e9 || a < 1e-3)) return String.format(Locale.US, "%.4g", v).replace('.', ',')
        val d = if (a == 0.0) 0 else (4 - floor(log10(a)).toInt()).coerceIn(0, 6); return String.format(Locale.US, "%.${d}f", v).let { if ('.' in it) it.trimEnd('0').trimEnd('.') else it }.let { if (it == "-0") "0" else it }.replace('.', ',') }
    fun convert(g: Group, from: Int, value: Double): List<Pair<String, String>> { val b = g.units[from].toBase(value); require(b.isFinite() && g.valid(b)) { "Valoarea nu este posibilă pentru ${g.units[from].name}" }
        return g.units.filterIndexed { i, _ -> i != from }.map { it.name to number(it.fromBase(b)) } + g.extra(b).lines().filter { it.isNotBlank() }.map { it.substringBefore(": ") to it.substringAfter(": ") } }
}
