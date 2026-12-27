package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Antenna designs, cable loss and radiated power. The Yagi, J-pole and helix values were computed with the NEC2 simulator in free space
 * (the helix over a large reflector); they are starting points, not measurements. */
object HamDesign {
    /** Positions and element lengths in wavelengths. One row of lengths for each diameter in [thick]; elements insulated from the boom. */
    class Yagi(val elements: Int, val at: DoubleArray, val dbi: Double, val back: Int, val swr: Double, val beam: Int, val lengths: List<DoubleArray>)
    private val thick = doubleArrayOf(.0005, .001, .002, .004, .008, .014)
    /** Fed directly with 50 ohm through a balun; the SWR holds for 0.7% on each side of the frequency. */
    val yagis = listOf(
        Yagi(3, doubleArrayOf(0.0, 0.218, 0.4), 8.1, 19, 1.47, 64, listOf(
            doubleArrayOf(0.4937, 0.4792, 0.4488),
            doubleArrayOf(0.4924, 0.4761, 0.4429),
            doubleArrayOf(0.4905, 0.4719, 0.435),
            doubleArrayOf(0.4874, 0.4661, 0.4241),
            doubleArrayOf(0.4826, 0.4577, 0.4088),
            doubleArrayOf(0.4773, 0.4486, 0.3919))),
        Yagi(4, doubleArrayOf(0.0, 0.195, 0.398, 0.62), 9.8, 17, 1.46, 56, listOf(
            doubleArrayOf(0.5048, 0.4793, 0.466, 0.4585),
            doubleArrayOf(0.5046, 0.4766, 0.4614, 0.4535),
            doubleArrayOf(0.5042, 0.4729, 0.4553, 0.4469),
            doubleArrayOf(0.5033, 0.4677, 0.4467, 0.4378),
            doubleArrayOf(0.5018, 0.4603, 0.4345, 0.4248),
            doubleArrayOf(0.5007, 0.4525, 0.4207, 0.4104))),
        Yagi(5, doubleArrayOf(0.0, 0.203, 0.356, 0.64, 0.9), 11.1, 16, 1.35, 50, listOf(
            doubleArrayOf(0.4971, 0.4842, 0.4657, 0.4629, 0.4539),
            doubleArrayOf(0.4965, 0.4821, 0.4614, 0.4583, 0.4483),
            doubleArrayOf(0.4954, 0.4791, 0.4556, 0.452, 0.4409),
            doubleArrayOf(0.4936, 0.4748, 0.4474, 0.4433, 0.4308),
            doubleArrayOf(0.4908, 0.4685, 0.4357, 0.4309, 0.4166),
            doubleArrayOf(0.488, 0.462, 0.4225, 0.4169, 0.4008))),
        Yagi(6, doubleArrayOf(0.0, 0.171, 0.298, 0.57, 0.929, 1.238), 12.3, 17, 1.35, 44, listOf(
            doubleArrayOf(0.493, 0.4854, 0.4678, 0.461, 0.4537, 0.4527),
            doubleArrayOf(0.4913, 0.483, 0.4637, 0.456, 0.4484, 0.4477),
            doubleArrayOf(0.4888, 0.4795, 0.4582, 0.4494, 0.4415, 0.4411),
            doubleArrayOf(0.4852, 0.4749, 0.4505, 0.4402, 0.4319, 0.4319),
            doubleArrayOf(0.4792, 0.4681, 0.4394, 0.4272, 0.4182, 0.4192),
            doubleArrayOf(0.4732, 0.4628, 0.4272, 0.4135, 0.4023, 0.4039))),
        Yagi(8, doubleArrayOf(0.0, 0.159, 0.237, 0.464, 0.818, 1.194, 1.588, 1.9), 13.9, 19, 1.35, 38, listOf(
            doubleArrayOf(0.4962, 0.4924, 0.4742, 0.4649, 0.4566, 0.4519, 0.4514, 0.456),
            doubleArrayOf(0.4953, 0.4918, 0.4707, 0.4607, 0.4513, 0.4456, 0.4466, 0.45),
            doubleArrayOf(0.4933, 0.489, 0.4656, 0.4545, 0.4442, 0.4388, 0.4383, 0.4437),
            doubleArrayOf(0.4899, 0.483, 0.4578, 0.4455, 0.4345, 0.4286, 0.4282, 0.4335),
            doubleArrayOf(0.4858, 0.477, 0.4472, 0.4334, 0.421, 0.4144, 0.4138, 0.4197),
            doubleArrayOf(0.482, 0.4731, 0.4361, 0.4198, 0.4061, 0.399, 0.398, 0.4044))))
    class Part(val name: String, val position: Double, val length: Double)
    /** Element lengths and positions in metres; [mm] is the diameter of the elements. */
    fun yagi(y: Yagi, mhz: Double, mm: Double): List<Part> {
        val w = HamMath.wavelength(mhz); val d = mm / 1000 / w; require(d in thick.first()..thick.last()) { val a = thick.first() * w * 1000; val b = thick.last() * w * 1000; "Pentru această frecvență, grosimea elementelor trebuie să fie între ${num(a, 1)} și ${num(b, 1)} mm" }
        val i = thick.indexOfLast { it <= d }.coerceAtMost(thick.size - 2); val t = ln(d / thick[i]) / ln(thick[i + 1] / thick[i])
        return y.at.indices.map { k -> Part(if (k == 0) "Reflector" else if (k == 1) "Element activ (dipol)" else "Director ${k - 1}", y.at[k] * w, (y.lengths[i][k] * (1 - t) + y.lengths[i + 1][k] * t) * w) }
    }
    fun num(v: Double, d: Int) = String.format(Locale.US, "%.${d}f", v).replace('.', ',')
    /** Millimetres for short parts, metres for long ones. */
    fun size(m: Double) = if (m < 3) "${(m * 1000).roundToInt()} mm" else "${num(m, 2)} m"

    enum class Type(val title: String, val second: String?, val start: String) { YAGI("Yagi", "Grosimea elementelor (mm)", "6"), JPOLE("J-pole", null, ""), SLIM("Slim Jim", null, ""), END("End fed λ/2", null, ""), HELIX("Elicoidală", "Număr de spire", "10"), DISH("Parabolică", "Diametrul (cm)", "80") }
    private val helix = listOf(3 to 8.4, 4 to 9.2, 5 to 9.6, 6 to 10.0, 8 to 10.8, 10 to 11.5, 12 to 12.0, 15 to 12.8, 20 to 13.8); private val helixBeam = listOf(84, 74, 68, 64, 54, 48, 44, 38, 34)
    private fun between(x: Double, l: List<Pair<Int, Double>>): Double { val i = l.indexOfLast { it.first <= x }.coerceIn(0, l.size - 2); val (a, p) = l[i]; val (b, q) = l[i + 1]; return p + (q - p) * (x - a) / (b - a) }
    /** End effect of the J antennas for tubes and thick wire, from the simulation. */
    private const val J = .97
    fun answer(type: Type, mhz: Double, second: Double, elements: Int = 5): String { val w = HamMath.wavelength(mhz)
        return when (type) {
            Type.YAGI -> { val y = yagis.first { it.elements == elements }; val l = yagi(y, mhz, second)
                l.joinToString("\n") { "${it.name}: ${size(it.length)}" + if (it.position > 0) ", la ${size(it.position)} de reflector" else "" } + "\n\nLungimea brațului: ${size(l.last().position)}\nCâștig: ${num(y.dbi, 1)} dBi (${num(y.dbi - 2.15, 1)} dBd)\nFață/spate: peste ${y.back} dB\nLățimea lobului: ${y.beam}°\nSWR: sub ${num(y.swr, 1)} între ${num(mhz * .993, 2)} și ${num(mhz * 1.007, 2)} MHz\nAlimentare: direct 50 Ω, dipol tăiat la mijloc, cu balun 1:1.\nElementele sunt izolate de brațul metalic sau brațul nu este metalic." }
            Type.JPOLE -> "Brațul lung: ${size(.75 * w * J)}\nBrațul scurt: ${size(.25 * w * J)}\nDistanța dintre brațe: ${size(max(.018, w / 48))}\nLegătura la cablu: la circa ${size(.02 * w)} de jos; mut-o până la SWR minim\nCâștig: circa 2 dBi, ca un dipol\nPune un șoc pe cablu, imediat sub antenă."
            Type.SLIM -> "Lungimea totală: ${size(.75 * w * J)}\nFanta, de la capătul de jos: la ${size(.25 * w * J)}\nMărimea fantei: ${size(max(.018, w / 48))}\nDistanța dintre brațe: ${size(max(.018, w / 48))}\nLegătura la cablu: la circa ${size(.033 * w)} de jos; mut-o până la SWR minim\nCâștig: circa 2 dBi, ca un dipol. Cei 6 dB din reclame nu apar în simulare.\nDin cablu panglică iese mai scurtă, după factorul lui de scurtare."
            Type.END -> "Firul: ${size(w / 2 * HamAntenna.BARE)}, cupru neizolat\nContragreutate: ${size(w * .05)}\nImpedanță la capăt: 2000–4000 Ω, deci transformator 49:1 sau 64:1\nMerge și pe armonici: ${listOf(2, 3, 4).joinToString(", ") { num(mhz * it, 3) }} MHz\nPune un șoc pe cablu. La capătul firului tensiunea este mare: nu îl atinge în emisie."
            Type.HELIX -> { require(second in 3.0..20.0) { "Între 3 și 20 de spire" }; val g = between(second, helix); val b = between(second, helix.indices.map { helix[it].first to helixBeam[it].toDouble() })
                "Diametrul spirelor: ${size(w / PI)}\nPasul între spire: ${size(.22 * w)}\nLungimea antenei: ${size(.22 * w * second)}\nConductor: ${size(second * w * sqrt(1 + .22 * .22))}\nReflector: diametru de cel puțin ${size(.8 * w)}\nCâștig: circa ${num(g, 1)} dBi; formula clasică dă cu câțiva dB prea mult\nLățimea lobului: circa ${b.roundToInt()}°\nImpedanță: 140–170 Ω, cere adaptare la 50 Ω\nPolarizarea este circulară, în sensul înfășurării. Cu o antenă liniară se pierd 3 dB." }
            Type.DISH -> { val d = second / 100; require(d in .05..100.0) { "Diametru între 5 cm și 100 m" }; val x = PI * d / w; val g = 10 * log10(.55 * x * x)
                (if (d < 4 * w) "Antena este prea mică pentru această frecvență: are sub 4 lungimi de undă, iar formula nu mai este bună.\n" else "") + "Câștig: ${num(g, 1)} dBi, la eficiență de 55%\nLățimea lobului: ${num(70 * w / d, 1)}°\nPrecizia suprafeței: abateri sub ${num(w * 1000 / 16, 1)} mm\nFocarul: D² / (16 × adâncimea), la oglinda simetrică" }
        } }

    /** Loss at 20 °C in dB per 100 m: a * sqrt(MHz) + b * MHz, fitted to the values of the data sheets. */
    class Cable(val name: String, private val a: Double, private val b: Double) { fun loss(mhz: Double) = a * sqrt(mhz) + b * mhz }
    val cables = listOf(Cable("RG-174", 2.5205, .02642), Cable("RG-58", 1.6028, .00434), Cable("H155", .9235, .00026), Cable("Aircell 7", .5870, .00192), Cable("RG-213", .6447, .00236), Cable("Ecoflex 10", .3533, .0023), Cable("LMR-400", .4012, .00085), Cable("Ecoflex 15", .2674, .00134))
    /** [total] includes the extra loss from standing waves; [radio] is the SWR seen at the transmitter. */
    class Line(val matched: Double, val total: Double, val radio: Double)
    fun line(matched: Double, swr: Double): Line { require(matched >= 0) { "Pierdere negativă" }; val g = HamMath.swr(swr).reflection; val k = 10.0.pow(matched / 10); val r = g / k; return Line(matched, 10 * log10((k * k - g * g) / (k * (1 - g * g))), (1 + r) / (1 - r)) }
    fun watts(w: Double) = if (w >= 100) "${w.roundToInt()} W" else if (w >= 1) "${num(w, 1)} W" else "${num(w * 1000, if (w < .01) 2 else 0)} mW"
    fun radiated(watts: Double, gain: Double, cable: Cable?, meters: Double, mhz: Double, swr: Double, other: Double): String {
        require(watts > 0 && meters in 0.0..5000.0 && other in 0.0..60.0 && gain in -40.0..80.0) { "Valori în afara intervalului" }; val l = line((cable?.loss(mhz) ?: 0.0) * meters / 100, swr); val at = watts * 10.0.pow(-(l.total + other) / 10); val e = at * 10.0.pow(gain / 10)
        return "EIRP: ${watts(e)} (${num(HamMath.wattsToDbm(e), 1)} dBm)\nERP: ${watts(e / 10.0.pow(.215))}\nLa antenă ajung: ${watts(at)}\nPierdere în cablu: ${num(l.matched, 2)} dB" + (if (l.total - l.matched >= .05) ", plus ${num(l.total - l.matched, 2)} dB din cauza SWR" else "") + (if (swr > 1.05 && l.matched > .05) "\nLa stație se vede SWR ${num(l.radio, 2)}, mai mic decât cel real" else "")
    }
    /** Directivity from the two beam widths of one clean lobe. */
    fun directivity(h: Double, v: Double): Double { require(h in .1..180.0 && v in .1..180.0) { "Unghiuri între 0,1° și 180°" }; return 10 * log10(32400 / (h * v)) }
}
