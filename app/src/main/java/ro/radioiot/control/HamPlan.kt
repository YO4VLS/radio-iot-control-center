package ro.radioiot.control

/** Recommended use inside the amateur bands. Transcribed from the IARU Region 1 HF band plan (effective 16 October 2020)
 * and the IARU Region 1 VHF Handbook 11.01 (chapters 7.2, 7.4 and 7.5). It is a recommendation between amateurs, not the law:
 * the national table and the operator's authorisation decide. Channels marked there for other countries are left out.
 */
object HamPlan {
    /** kHz; [width] is the largest recommended bandwidth in Hz, 0 when the plan gives no limit. */
    data class Part(val low: Double, val high: Double, val width: Int, val use: String)
    data class Point(val khz: Double, val use: String)
    const val SOURCE = "IARU Regiunea 1: plan HF din 16.10.2020 și VHF Handbook 11.01"
    private const val CW = "Telegrafie (CW)"; private const val DIGI = "Moduri digitale înguste (FT8, PSK, RTTY)"; private const val AUTO = "Digitale, inclusiv stații automate"
    private const val ALL = "Voce și toate modurile"; private const val IBP = "Numai balize: nu se emite"
    private val parts = listOf(
        Part(1810.0, 1838.0, 200, CW), Part(1838.0, 1840.0, 500, DIGI), Part(1840.0, 1843.0, 2700, "Toate modurile, digitale"), Part(1843.0, 2000.0, 2700, ALL),
        Part(3500.0, 3510.0, 200, "$CW, prioritate între continente"), Part(3510.0, 3570.0, 200, CW), Part(3570.0, 3580.0, 200, DIGI), Part(3580.0, 3590.0, 500, DIGI), Part(3590.0, 3600.0, 500, AUTO),
        Part(3600.0, 3620.0, 2700, "Voce și toate modurile, inclusiv digitale automate"), Part(3620.0, 3775.0, 2700, ALL), Part(3775.0, 3800.0, 2700, "Voce, prioritate între continente"),
        Part(5351.5, 5354.0, 200, "CW și moduri digitale înguste"), Part(5354.0, 5366.0, 2700, "Toate modurile; pentru voce se folosește USB"), Part(5366.0, 5366.5, 20, "Semnale foarte slabe, foarte înguste"),
        Part(7000.0, 7040.0, 200, CW), Part(7040.0, 7047.0, 500, DIGI), Part(7047.0, 7050.0, 500, AUTO), Part(7050.0, 7053.0, 2700, AUTO), Part(7053.0, 7060.0, 2700, "Toate modurile, digitale"),
        Part(7060.0, 7175.0, 2700, ALL), Part(7175.0, 7200.0, 2700, "Voce, prioritate între continente"),
        Part(10100.0, 10130.0, 200, CW), Part(10130.0, 10150.0, 500, DIGI),
        Part(14000.0, 14070.0, 200, CW), Part(14070.0, 14089.0, 500, DIGI), Part(14089.0, 14099.0, 500, AUTO), Part(14099.0, 14101.0, 0, IBP), Part(14101.0, 14112.0, 2700, AUTO), Part(14112.0, 14350.0, 2700, ALL),
        Part(18068.0, 18095.0, 200, CW), Part(18095.0, 18105.0, 500, DIGI), Part(18105.0, 18109.0, 500, AUTO), Part(18109.0, 18111.0, 0, IBP), Part(18111.0, 18120.0, 2700, AUTO), Part(18120.0, 18168.0, 2700, ALL),
        Part(21000.0, 21070.0, 200, CW), Part(21070.0, 21090.0, 500, DIGI), Part(21090.0, 21110.0, 500, AUTO), Part(21110.0, 21120.0, 2700, "$AUTO, fără voce"), Part(21120.0, 21149.0, 500, "Moduri înguste"),
        Part(21149.0, 21151.0, 0, IBP), Part(21151.0, 21450.0, 2700, ALL),
        Part(24890.0, 24915.0, 200, CW), Part(24915.0, 24925.0, 500, DIGI), Part(24925.0, 24929.0, 500, AUTO), Part(24929.0, 24931.0, 0, IBP), Part(24931.0, 24940.0, 2700, AUTO), Part(24940.0, 24990.0, 2700, ALL),
        Part(28000.0, 28070.0, 200, CW), Part(28070.0, 28120.0, 500, DIGI), Part(28120.0, 28150.0, 500, AUTO), Part(28150.0, 28190.0, 500, "Moduri înguste"), Part(28190.0, 28225.0, 0, IBP), Part(28225.0, 28300.0, 2700, "Balize și toate modurile"),
        Part(28300.0, 28320.0, 2700, AUTO), Part(28320.0, 29000.0, 2700, ALL), Part(29000.0, 29100.0, 0, "Toate modurile"), Part(29100.0, 29200.0, 0, "FM direct, canale la 10 kHz"), Part(29200.0, 29300.0, 0, AUTO), Part(29300.0, 29510.0, 0, "Sateliți"),
        Part(29510.0, 29520.0, 0, "Spațiu de gardă: nu se emite"), Part(29520.0, 29600.0, 6000, "FM: intrări de repetoare"), Part(29600.0, 29620.0, 6000, "FM: apel și direct"), Part(29620.0, 29700.0, 6000, "FM: ieșiri de repetoare"),
        Part(50000.0, 50100.0, 500, "$CW; până la 50,030 balize sincronizate"), Part(50100.0, 50200.0, 2700, "SSB și CW, trafic internațional"), Part(50200.0, 50300.0, 2700, "SSB și CW, uz general"), Part(50300.0, 50400.0, 2700, "Moduri digitale înguste și CW"),
        Part(50400.0, 50500.0, 1000, IBP), Part(50500.0, 50700.0, 0, "Toate modurile, comunicații digitale"), Part(50700.0, 50900.0, 12000, "FM și voce digitală: ieșiri de repetoare"), Part(50900.0, 51200.0, 0, "Toate modurile"),
        Part(51200.0, 51400.0, 12000, "FM și voce digitală: intrări de repetoare"), Part(51400.0, 52000.0, 0, "Toate modurile, FM direct"),
        Part(144000.0, 144025.0, 2700, "Sateliți, numai recepție"), Part(144025.0, 144100.0, 500, CW), Part(144100.0, 144150.0, 500, "CW și digitale pentru semnale slabe"), Part(144150.0, 144400.0, 2700, "SSB, CW și digitale înguste"),
        Part(144400.0, 144491.0, 500, IBP), Part(144491.0, 144500.0, 500, "Balize experimentale foarte slabe"), Part(144500.0, 144794.0, 0, "Toate modurile, fără stații automate"), Part(144794.0, 144975.0, 12000, "Comunicații digitale, APRS"),
        Part(144975.0, 145194.0, 12000, "Numai intrări de repetoare"), Part(145194.0, 145206.0, 12000, "Legături cu spațiul (ISS)"), Part(145206.0, 145575.0, 12000, "FM și voce digitală, direct"), Part(145575.0, 145794.0, 12000, "Numai ieșiri de repetoare"),
        Part(145794.0, 145806.0, 12000, "Legături cu spațiul (ISS)"), Part(145806.0, 146000.0, 12000, "Numai sateliți"),
        Part(430000.0, 431050.0, 0, "Plan național; legături și repetoare digitale"), Part(431050.0, 432000.0, 0, "Intrări de repetoare, ecart 7,6 MHz"), Part(432000.0, 432400.0, 2700, "CW, SSB și digitale înguste"), Part(432400.0, 432491.0, 500, IBP),
        Part(432491.0, 432500.0, 500, "Digitale experimentale"), Part(432500.0, 433000.0, 0, "Toate modurile"), Part(433000.0, 433400.0, 0, "Intrări de repetoare, ecart 1,6 MHz"), Part(433400.0, 433600.0, 0, "FM și voce digitală, direct"),
        Part(433600.0, 434600.0, 0, "Toate modurile, comunicații digitale"), Part(434600.0, 435000.0, 0, "Ieșiri de repetoare, ecart 1,6 sau 2 MHz"), Part(435000.0, 436000.0, 0, "Sateliți"), Part(436000.0, 438000.0, 0, "Sateliți și televiziune digitală"),
        Part(438000.0, 438650.0, 0, "Repetoare și canale digitale"), Part(438650.0, 439600.0, 0, "Ieșiri de repetoare, ecart 7,6 MHz"), Part(439600.0, 440000.0, 0, "Toate modurile; de la 439,800 legături digitale"))
    private val points = listOf(
        Point(1836.0, "CW cu putere mică"), Point(3555.0, "CW lent"), Point(3560.0, "CW cu putere mică"), Point(3630.0, "voce digitală"), Point(3690.0, "SSB cu putere mică"), Point(3735.0, "imagini"), Point(3760.0, "urgențe"),
        Point(7030.0, "CW cu putere mică"), Point(7070.0, "voce digitală"), Point(7090.0, "SSB cu putere mică"), Point(7110.0, "urgențe"), Point(7165.0, "imagini"), Point(10116.0, "CW cu putere mică"),
        Point(14055.0, "CW lent"), Point(14060.0, "CW cu putere mică"), Point(14130.0, "voce digitală"), Point(14195.0, "expediții, ±5 kHz"), Point(14230.0, "imagini"), Point(14285.0, "SSB cu putere mică"), Point(14300.0, "urgențe"),
        Point(18086.0, "CW cu putere mică"), Point(18130.0, "SSB cu putere mică"), Point(18150.0, "voce digitală"), Point(18160.0, "urgențe"), Point(21055.0, "CW lent"), Point(21060.0, "CW cu putere mică"), Point(21180.0, "voce digitală"),
        Point(21285.0, "SSB cu putere mică"), Point(21340.0, "imagini"), Point(21360.0, "urgențe"), Point(24906.0, "CW cu putere mică"), Point(24950.0, "SSB cu putere mică"), Point(24960.0, "voce digitală"),
        Point(28055.0, "CW lent"), Point(28060.0, "CW cu putere mică"), Point(28330.0, "voce digitală"), Point(28360.0, "SSB cu putere mică"), Point(28680.0, "imagini"), Point(29600.0, "apel FM"),
        Point(50090.0, "CW între continente"), Point(50110.0, "legături între continente"), Point(50150.0, "SSB internațional"), Point(50305.0, "PSK"), Point(50630.0, "apel voce digitală"), Point(51510.0, "apel FM"),
        Point(144050.0, "CW"), Point(144300.0, "apel SSB"), Point(144500.0, "imagini"), Point(144800.0, "APRS"), Point(145375.0, "apel voce digitală"), Point(145500.0, "apel FM"),
        Point(432050.0, "CW"), Point(432200.0, "apel SSB"), Point(432500.0, "APRS, propus de IARU"), Point(433400.0, "imagini"), Point(433450.0, "apel voce digitală"), Point(433500.0, "apel FM"), Point(434500.0, "baloane de mare altitudine"))
    val bands get() = HamBands.all.filter { b -> parts.any { it.low * 1000 >= b.low && it.high * 1000 <= b.high } }
    fun parts(b: HamBand) = parts.filter { it.low * 1000 >= b.low && it.high * 1000 <= b.high }
    fun points(b: HamBand) = points.filter { it.khz * 1000 in b.low.toDouble()..b.high.toDouble() }
    fun at(hz: Long) = parts.firstOrNull { hz >= it.low * 1000 && hz < it.high * 1000 }
    fun width(p: Part) = when { p.width == 0 -> ""; p.width >= 1000 -> "cel mult " + (p.width / 1000.0).toString().removeSuffix(".0").replace('.', ',') + " kHz"; else -> "cel mult ${p.width} Hz" }
    /** One sentence about a frequency, for the search field. */
    fun explain(hz: Long): String {
        val b = HamBands.of(hz) ?: return "${HamBands.mhz(hz)} MHz nu este într-o bandă de radioamatori din aplicație."
        val p = at(hz) ?: return "Banda de ${b.name}. Planul detaliat nu este inclus pentru ea."
        val near = points(b).minByOrNull { kotlin.math.abs(it.khz * 1000 - hz) }?.takeIf { kotlin.math.abs(it.khz * 1000 - hz) <= if (b.hf) 1_000 else 6_000 }
        return listOf("Banda de ${b.name}: ${p.use}", width(p), near?.let { "aici este frecvența pentru ${it.use}" }.orEmpty()).filter { it.isNotBlank() }.joinToString(" • ")
    }
}
