package ro.radioiot.control

import java.util.Locale
import kotlin.math.*

/** Tuning range in MHz. */
data class Span(val from: Double, val to: Double) {
    override fun toString(): String {
        fun n(v: Double) = if (v >= 1 && v == floor(v)) "%.0f".format(Locale.US, v) else "%.4f".format(Locale.US, v).trimEnd('0').trimEnd('.').replace('.', ',')
        return "${n(from)}–${n(to)} MHz" }
}
enum class SdrTest { RTL, HACKRF, VERSION, NONE }
/** A receiver recognised from its USB identity. [spans] is what the maker or the driver documents, not a measurement. */
data class SdrModel(val name: String, val about: String, val spans: List<Span>, val test: SdrTest, val page: String, val transmits: Boolean = false, val iq: Boolean = true, val expected: String = "")
/** A tuner chip of the RTL2832U sticks. */
data class TunerInfo(val name: String, val spans: List<Span>, val reportsLock: Boolean, val about: String)
enum class Level { GOOD, INFO, CHECK, BAD }
data class Finding(val level: Level, val title: String, val detail: String)
data class SdrUse(val name: String, val span: Span, val page: String, val note: String)

/** USB identities come from librtlsdr, the Linux kernel, the usb.ids list and the makers' own libraries. */
object SdrCatalog {
    private const val RTL_PAGE = "https://github.com/rtlsdrblog/rtl-sdr-blog"
    /** RTL2832U sticks known to librtlsdr and to the kernel driver rtl28xxu. */
    private val rtl = """
        0bda:2832 RTL2832U|0bda:2838 RTL2832U|0413:6680 DigitalNow Quad DVB-T #FC0012|0413:6f0f Leadtek WinFast DTV Dongle mini D #FC0012|0413:6a03 Leadtek WinFast DTV2000DS Plus|0458:707f Genius TVGo DVB-T03
        0ccd:00a9 TerraTec Cinergy T Stick Black #FC0012|0ccd:00b3 TerraTec NOXON DAB (rev. 1) #FC0013|0ccd:00b4 TerraTec DAB Stick #FC0013|0ccd:00b5 TerraTec NOXON Radio Energy #FC0013|0ccd:00b7 TerraTec Media Broadcast DAB #FC0013
        0ccd:00b8 TerraTec BR DAB #FC0013|0ccd:00b9 TerraTec WDR DAB #FC0013|0ccd:00c0 TerraTec MuellerVerlag DAB #FC0013|0ccd:00c6 TerraTec Fraunhofer DAB #FC0013|0ccd:00d3 TerraTec Cinergy T Stick RC (rev. 3) #E4000|0ccd:00d7 TerraTec T Stick PLUS #E4000|0ccd:00e0 TerraTec NOXON DAB (rev. 2) #E4000
        1554:5020 PixelView PV-DT235U #FC0012|15f4:0131 Astrometa DVB-T2 #R828D|15f4:0133 HanfTek DAB+FM+DVB-T|185b:0620 Compro Videomate U620F #E4000|185b:0650 Compro Videomate U650F #E4000|185b:0680 Compro Videomate U680F #E4000
        1b80:d393 GIGABYTE GT-U7300 #FC0012|1b80:d394 DIKOM USB-DVBT HD|1b80:d395 Peak 102569AGPK #FC0012|1b80:d397 KWorld UB450-T #TUA9001|1b80:d398 Zaapa ZT-MINDVBZP #FC0012|1b80:d39d SVEON STV20 #FC0012|1b80:d3a4 Twintech UT-40 #FC0013|1b80:d3a8 ASUS U3100MINI Plus V2 #FC0013|1b80:d3af SVEON STV27 #FC0013|1b80:d3b0 SVEON STV21
        1d19:1101 Dexatek DK DVB-T (Logilink VG0002A) #FC2580|1d19:1102 MSI DigiVox mini II V3.0|1d19:1103 Dexatek DK 5217 #FC2580|1d19:1104 MSI DigiVox Micro HD #FC2580|1f4d:a803 Sweex DVB-T #FC0012|1f4d:b803 GTek T803 #FC0012|1f4d:c803 Lifeview LV5TDeluxe #FC0012|1f4d:d286 MyGica TD312 #FC0012|1f4d:d803 PROlectrix DV107669 #FC0012|5654:ca42 GoTView MasterHD 3
    """.lines().flatMap { it.split('|') }.map { it.trim() }.filter { it.isNotEmpty() }.associate { it.substringBefore(' ') to it.substringAfter(' ') }
    private fun m(name: String, about: String, test: SdrTest, page: String, vararg s: Span, tx: Boolean = false) = SdrModel(name, about, s.toList(), test, page, tx)
    private const val HACK = "https://github.com/greatscottgadgets/hackrf/releases"
    /** Ranges of the MSi001 tuner in the Linux driver; other drivers go lower. */
    private const val MIRI = "https://github.com/f4exb/libmirisdr-4"
    private const val PLAY = "https://www.sdrplay.com/api/"
    private const val NEEDS = "Este recunoscut după codul USB. Recepția cere programul sau driverul producătorului; în aplicație nu este inclus."
    /** The tuner noted by the original driver for this model. Later revisions can carry another one. */
    fun expected(vid: Int, pid: Int) = rtl[id(vid, pid)]?.substringAfter(" #", "").orEmpty()
    private fun plain(s: String) = s.substringBefore(" #")
    /** Models for somebody who has no cable at hand: name, description, tuner. Sticks sold under the generic code appear only here. */
    val models: List<Triple<String, SdrModel, String>> by lazy { val base = find(0x0bda, 0x2838)!!
        val sticks = rtl.filter { !it.key.startsWith("0bda") }.map { (k, v) -> Triple(plain(v), find(k.take(4).toInt(16), k.takeLast(4).toInt(16))!!, v.substringAfter(" #", "")) }
        val generic = listOf("Newsky TV28T" to "E4000 sau R820T", "ezcap EzTV668" to "E4000", "RTL-SDR Blog V3" to "R820T", "RTL-SDR Blog V4" to "R828D").map { Triple(it.first, base, it.second) }
        (sticks + generic + others.values.map { Triple(it.name, it, "") }).distinctBy { it.first }.sortedBy { it.first.lowercase() } }
    private const val MIRICS = "Nu are RTL2832U, ci perechea Mirics MSi2500 + MSi001, din aceeași familie cu primul SDRplay RSP1. Poate da semnal brut, deci este SDR adevărat. $NEEDS"
    private val others = mapOf(
        "1d50:6089" to m("HackRF One / Pro", "Emițător-receptor pe 8 biți, până la 20 MS/s. One și Pro au același cod USB; modelul exact se citește la test.", SdrTest.HACKRF, HACK, Span(1.0, 6000.0), tx = true),
        "1d50:604b" to m("HackRF Jawbreaker", "Versiunea de probă dinaintea lui HackRF One.", SdrTest.VERSION, HACK, tx = true),
        "1d50:cc15" to m("rad1o", "Placă înrudită cu HackRF, de la tabăra CCC 2015.", SdrTest.VERSION, HACK, tx = true),
        "1d50:60a1" to m("Airspy R2 / Mini", "Receptor pe 12 biți cu tuner R820T2. $NEEDS", SdrTest.VERSION, "https://airspy.com/download/", Span(24.0, 1700.0)),
        "03eb:800c" to m("Airspy HF+", "Receptor foarte sensibil pentru unde scurte și VHF. $NEEDS", SdrTest.VERSION, "https://airspy.com/download/", Span(.0005, 31.0), Span(60.0, 260.0)),
        "38af:0001" to m("HydraSDR RFOne", "Receptor din familia Airspy. $NEEDS", SdrTest.NONE, "https://github.com/hydrasdr/rfone_host", Span(24.0, 1800.0)),
        "1df7:2500" to m("SDRplay RSP1 sau stick Mirics MSi2500", "Primul RSP și sticurile TV cu cip Mirics au același cod USB. $NEEDS", SdrTest.NONE, PLAY),
        "2040:d300" to m("Hauppauge WinTV 133559 LF", MIRICS, SdrTest.NONE, MIRI, Span(49.0, 263.0), Span(390.0, 960.0)),
        "07ca:8591" to m("AVerMedia A859 Pure DVBT", MIRICS, SdrTest.NONE, MIRI, Span(49.0, 263.0), Span(390.0, 960.0)), "04bb:0537" to m("IO-DATA GV-TV100", MIRICS, SdrTest.NONE, MIRI, Span(49.0, 263.0), Span(390.0, 960.0)), "0511:0037" to m("Logitec LDT-1S310U/J", MIRICS, SdrTest.NONE, MIRI, Span(49.0, 263.0), Span(390.0, 960.0)),
        "1df7:3000" to m("SDRplay RSP1A", NEEDS, SdrTest.NONE, PLAY, Span(.001, 2000.0)), "1df7:3010" to m("SDRplay RSP2 / RSP2pro", NEEDS, SdrTest.NONE, PLAY, Span(.001, 2000.0)),
        "1df7:3020" to m("SDRplay RSPduo", "Are două tunere. $NEEDS", SdrTest.NONE, PLAY, Span(.001, 2000.0)), "1df7:3030" to m("SDRplay RSPdx", NEEDS, SdrTest.NONE, PLAY, Span(.001, 2000.0)),
        "1df7:3050" to m("SDRplay RSP1B", NEEDS, SdrTest.NONE, PLAY, Span(.001, 2000.0)), "1df7:3060" to m("SDRplay RSPdx-R2", NEEDS, SdrTest.NONE, PLAY, Span(.001, 2000.0)),
        "1d50:6108" to m("LimeSDR USB", "Emițător-receptor cu două canale. $NEEDS", SdrTest.NONE, "https://github.com/myriadrf/LimeSuite", Span(.1, 3800.0), tx = true),
        "0403:601f" to m("Posibil LimeSDR Mini (cip USB FT601)", "Codul aparține cipului USB, folosit și de alte aparate. $NEEDS", SdrTest.NONE, "https://github.com/myriadrf/LimeSuite", tx = true),
        "1d50:6066" to m("Nuand bladeRF", NEEDS, SdrTest.NONE, "https://github.com/Nuand/bladeRF", Span(300.0, 3800.0), tx = true), "2cf0:5246" to m("Nuand bladeRF", NEEDS, SdrTest.NONE, "https://github.com/Nuand/bladeRF", Span(300.0, 3800.0), tx = true),
        "2cf0:5250" to m("Nuand bladeRF 2.0 micro", NEEDS, SdrTest.NONE, "https://github.com/Nuand/bladeRF", Span(47.0, 6000.0), tx = true),
        "0456:b673" to m("ADALM-PLUTO", "Se poate folosi și prin rețea. $NEEDS", SdrTest.NONE, "https://github.com/analogdevicesinc/plutosdr-fw/releases", Span(325.0, 3800.0), tx = true),
        "2500:0020" to m("Ettus USRP B200 / B210", NEEDS, SdrTest.NONE, "https://github.com/EttusResearch/uhd", Span(70.0, 6000.0), tx = true),
        "04d8:fb56" to m("FUNcube Dongle Pro", "Unul dintre primele sticuri SDR pentru radioamatori. Trimite semnalul ca o placă de sunet, cu bandă îngustă.", SdrTest.NONE, "http://www.funcubedongle.com/", Span(64.0, 1700.0)),
        "04d8:fb31" to m("FUNcube Dongle Pro+", "Trimite semnalul ca o placă de sunet, cu bandă de 192 kHz.", SdrTest.NONE, "http://www.funcubedongle.com/", Span(.15, 240.0), Span(420.0, 1900.0)))
    private val televisions = mapOf("15a4" to "Afatech", "2040" to "Hauppauge", "2013" to "PCTV", "2304" to "Pinnacle", "187f" to "Siano", "07ca" to "AVerMedia", "10b8" to "DiBcom", "0b48" to "TechnoTrend", "eb1a" to "eMPIA", "1c73" to "Anysee", "0ccd" to "TerraTec", "1b80" to "KWorld / Afatech", "0fd9" to "Elgato")

    fun id(vid: Int, pid: Int) = "%04x:%04x".format(Locale.US, vid, pid)
    fun isRtl(vid: Int, pid: Int) = id(vid, pid) in rtl
    /** Null when the identity says nothing about radio reception. */
    fun find(vid: Int, pid: Int, product: String = ""): SdrModel? { val key = id(vid, pid)
        rtl[key]?.let { return SdrModel(if (vid == 0x0bda) "Stick RTL-SDR (RTL2832U)" else "${plain(it)} (RTL2832U)", "Receptor pe 8 biți. " + expected(vid, pid).let { t -> if (t.isEmpty()) "Acoperirea depinde de cipul tuner, care se află la test." else "Tuner cunoscut pentru acest model: $t. Unele revizii au alt cip; testul îl arată pe cel real." }, emptyList(), SdrTest.RTL, RTL_PAGE, expected = expected(vid, pid)) }
        others[key]?.let { return it }
        if (key == "0bda:2831" || key == "14aa:0160" || key == "14aa:0161") return SdrModel("Stick TV cu RTL2831U", "Este generația dinaintea lui RTL2832U. Driverele RTL-SDR nu îl acceptă: rămâne receptor TV, pe un calculator.", emptyList(), SdrTest.NONE, RTL_PAGE, iq = false)
        televisions["%04x".format(Locale.US, vid)]?.let { return SdrModel("Posibil tuner TV $it", "Producătorul face receptoare TV, dar codul nu este al unui stick RTL2832U sau Mirics. De regulă, un asemenea aparat dă numai programe TV decodate, nu semnal brut, deci nu poate fi folosit ca SDR.", emptyList(), SdrTest.NONE, "https://www.linuxtv.org/wiki/index.php/DVB-T_USB_Devices", iq = false) }
        if (Regex("(?i)\\bSDR\\b|rtl283|airspy|hackrf").containsMatchIn(product)) return SdrModel(product.take(60), "Numele spune că este un receptor SDR, dar codul USB nu este în lista aplicației.", emptyList(), SdrTest.NONE, "https://github.com/pothosware/SoapySDR/wiki")
        return null }
    val rtlCount get() = rtl.size
}

object Tuners {
    /** Same order as enum rtlsdr_tuner. Ranges: https://projects.osmocom.org/projects/rtl-sdr/wiki */
    val all = listOf(
        TunerInfo("Tuner necunoscut", emptyList(), false, "Stickul nu a răspuns ca niciunul dintre tunerele cunoscute. Poate fi un cip rar sau un tuner defect."),
        TunerInfo("Elonics E4000", listOf(Span(52.0, 1100.0), Span(1250.0, 2200.0)), true, "Tunerul primelor sticuri RTL-SDR, scos din fabricație. Ajunge cel mai sus dintre toate. Are un gol în jur de 1100–1250 MHz și un vârf fals în mijlocul spectrului."),
        TunerInfo("Fitipower FC0012", listOf(Span(22.0, 948.0)), false, "Tuner vechi și simplu. Bun pentru semnale puternice din VHF și UHF; nu ajunge la ADS-B. Puțin rezistent la posturi FM apropiate."),
        TunerInfo("Fitipower FC0013", listOf(Span(22.0, 1100.0)), false, "Ca FC0012, dar ajunge până la circa 1100 MHz, deci prinde și ADS-B."),
        TunerInfo("FCI FC2580", listOf(Span(146.0, 308.0), Span(438.0, 924.0)), false, "Făcut pentru televiziune, cu gol între benzi. Lipsesc FM, aviația, APRS și o parte din 70 cm."),
        TunerInfo("Rafael Micro R820T / R820T2 / R860", listOf(Span(24.0, 1766.0)), true, "Tunerul obișnuit al sticurilor RTL-SDR, inclusiv Blog V3. Cele trei variante răspund la fel și nu pot fi deosebite prin USB."),
        TunerInfo("Rafael Micro R828D", listOf(Span(24.0, 1766.0)), true, "Tunerul lui RTL-SDR Blog V4 și al unor sticuri DVB-T2.")) +
        // Recognised as in the Linux driver rtl28xxu, but the RTL-SDR driver cannot tune them.
        listOf("Infineon TUA9001", "Microtune MT2266", "Microtune MT2063", "Maxim MAX3543", "MaxLinear MxL5007T", "NXP TDA18272").map { TunerInfo(it, emptyList(), false, "Cipul este recunoscut, dar driverul RTL-SDR nu îl poate acorda. Stickul rămâne receptor TV pe un calculator cu Linux.") }
    /** Index of the chip named in the model list, zero when it is not certain. */
    fun named(s: String) = if (s.isEmpty() || " sau " in s) 0 else all.indexOfFirst { s in it.name }.coerceAtLeast(0)
    fun usable(type: Int) = type in 1..6
    fun of(type: Int) = all.getOrElse(type) { all[0] }
}

/** The 256 bytes from which the stick takes its USB name. Layout: rtl_eeprom.c of librtlsdr. */
class Eeprom(val bytes: ByteArray) {
    private fun u(i: Int) = bytes[i].toInt() and 255
    val blank = bytes.size == 256 && (bytes.all { it.toInt() == -1 } || bytes.all { it.toInt() == 0 })
    val valid = bytes.size == 256 && u(0) == 0x28 && u(1) == 0x32
    val id = if (valid) SdrCatalog.id(u(2) or (u(3) shl 8), u(4) or (u(5) shl 8)) else ""
    val hasSerial = valid && u(6) == 0xa5
    /** RTL-SDR Blog software reads this bit as "antenna power always on". */
    val biasForced = valid && u(7) and 2 == 0
    val texts: List<String>
    init { val l = ArrayList<String>(); var p = 9
        if (valid) while (l.size < 3 && p + 1 < 256) { val n = u(p); if (n < 2 || n % 2 != 0 || u(p + 1) != 3 || p + n > 256) break
            l += (p + 2 until p + n step 2).map { (u(it) or (u(it + 1) shl 8)).toChar() }.joinToString("") { if (it.code in 32..126) "$it" else "?" }; p += n }
        texts = l }
    val sha256: String get() = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}

/** Level figures of a block of unsigned 8-bit I/Q samples. */
data class IqLevel(val dbfs: Double, val clipped: Double, val peak: Double, val still: Boolean, val peakAt: Double) {
    companion object {
        private const val N = 1024
        fun of(b: ByteArray, rate: Int): IqLevel { val n = b.size / 2; require(n >= N); var si = 0.0; var sq = 0.0; var clip = 0
            for (k in 0 until n) { val i = b[2 * k].toInt() and 255; val q = b[2 * k + 1].toInt() and 255; si += i; sq += q; if (i == 0 || i == 255 || q == 0 || q == 255) clip++ }
            val mi = si / n; val mq = sq / n; var p = 0.0
            val fft = ComplexFft(N); val sum = DoubleArray(N); val re = DoubleArray(N); val im = DoubleArray(N)
            for (f in 0 until n / N) { for (k in 0 until N) { val x = (b[2 * (f * N + k)].toInt() and 255) - mi; val y = (b[2 * (f * N + k) + 1].toInt() and 255) - mq; p += x * x + y * y; val w = .5 - .5 * cos(2 * PI * k / N); re[k] = x * w; im[k] = y * w }
                fft.run(re, im); for (k in 0 until N) sum[k] += re[k] * re[k] + im[k] * im[k] }
            p /= (n / N * N).toDouble()
            // The middle belongs to the receiver itself (zero-IF tuners) and the edges to its filter.
            val used = (0 until N).filter { val o = if (it < N / 2) it else it - N; abs(o) in 12..(N * 2 / 5) }
            // Three neighbouring bins together, so that one noisy bin is not taken for a signal.
            fun smooth(k: Int) = (sum[(k + N - 1) % N] + sum[k] + sum[(k + 1) % N]) / 3
            val top = used.maxBy { smooth(it) }; val floor = used.map { sum[it] }.sorted()[used.size / 4]; val o = if (top < N / 2) top else top - N
            return IqLevel(10 * log10(p / (127.5 * 127.5) + 1e-12), clip.toDouble() / n, 10 * log10((smooth(top) + 1e-9) / (floor + 1e-9)), p < .02, o * rate.toDouble() / N) }
    }
}
data class RadioPoint(val name: String, val mhz: Double, val lock: Int, val level: IqLevel?)

/** Everything measured on one device. Fields stay empty when a test did not run. */
data class SdrMeasure(
    val model: SdrModel, val id: String, val maker: String = "", val product: String = "", val serial: String = "",
    val tuner: Int = -1, val eeprom: Eeprom? = null, val eepromSame: Boolean = true, val eepromRead: Boolean = false,
    /** Frequency in MHz to the state: 1 locked, 0 not, 2 tuned without report. */
    val sweep: List<Pair<Double, Int>> = emptyList(), val warm: List<Pair<Double, Int>> = emptyList(),
    val stream: Stream? = null, val single: Stream? = null, val points: List<RadioPoint> = emptyList(), val gainRise: Double? = null,
    val board: String = "", val firmware: String = "", val usbApi: Int = 0, val selfTest: Pair<Boolean, String>? = null, val shortfalls: Long? = null, val error: String = "",
    val probes: List<SdrRateProbe> = emptyList()) {
    data class Stream(val bytes: Long, val gaps: Long, val ms: Long, val wanted: Int) { val rate get() = if (ms > 0) bytes / 2.0 / ms * 1000 else 0.0 }
}

object SdrAdvice {
    private val uses = listOf(
        SdrUse("NAVTEX: avize pentru navigație", Span(0.48, 0.53), "NAVTEX și hărți meteo", "Cere o antenă pentru unde medii."),
        SdrUse("Unde scurte: FT8, CW, radiodifuziune", Span(3.0, 30.0), "FT8, WSPR și CW", "Antena contează cel mai mult."),
        SdrUse("Radio FM și RDS", Span(88.0, 108.0), "SDR", "Cea mai simplă probă că stickul merge."),
        SdrUse("Aviație (AM) și ACARS", Span(118.0, 137.0), "SDR", ""), SdrUse("APRS", Span(144.8, 144.8), "APRS", ""),
        SdrUse("Radioamatori 2 m, ISS și sateliți", Span(144.0, 146.0), "Sateliți și QO-100", ""), SdrUse("Nave (AIS)", Span(161.975, 162.025), "SDR", "Numai lângă mare sau Dunăre."),
        SdrUse("Radiosonde meteo", Span(400.0, 406.0), "Radiosonde", ""), SdrUse("Radioamatori 70 cm", Span(430.0, 440.0), "SDR", ""),
        SdrUse("Senzori și telecomenzi 433 MHz", Span(433.05, 434.79), "Receptoare / Decodoare", ""), SdrUse("PMR446", Span(446.0, 446.2), "SDR", ""),
        SdrUse("Senzori și contoare 868 MHz", Span(863.0, 870.0), "Receptoare / Decodoare", ""), SdrUse("Avioane (ADS-B)", Span(1090.0, 1090.0), "IoT utilitare", "O antenă scurtă, pusă afară, ajută mult."),
        SdrUse("Radioamatori 23 cm", Span(1240.0, 1300.0), "SDR", ""), SdrUse("Sateliți geostaționari, banda L", Span(1525.0, 1559.0), "SDR", "Cere antenă pentru banda L și amplificator."),
        SdrUse("QO-100, cu LNB și alimentare separată", Span(739.4, 740.1), "Sateliți și QO-100", "LNB-ul coboară 10 GHz în această bandă."), SdrUse("Spectrul Wi-Fi și Bluetooth 2,4 GHz", Span(2400.0, 2483.5), "RF Analyzer", ""))
    private fun covers(s: List<Span>, u: Span) = s.any { it.from <= u.from && it.to >= u.to }
    private fun touches(s: List<Span>, u: Span) = s.any { it.from < u.to && it.to > u.from }
    /** What fits the given ranges; the second value is false when only a part of the band is covered. */
    fun uses(s: List<Span>): List<Pair<SdrUse, Boolean>> = uses.mapNotNull { if (covers(s, it.span)) it to true else if (touches(s, it.span)) it to false else null }
    fun missing(s: List<Span>) = uses.filter { !covers(s, it.span) && !touches(s, it.span) }.map { it.name }

    /** Neighbouring locked steps joined into ranges. */
    fun locked(sweep: List<Pair<Double, Int>>): List<Span> { val out = ArrayList<Span>(); var a = -1.0; var b = 0.0; for ((f, s) in sweep) { if (s == 1) { if (a < 0) a = f; b = f } else if (a >= 0) { out += Span(a, b); a = -1.0 } }; if (a >= 0) out += Span(a, b); return out }

    fun v4(m: SdrMeasure) = m.maker == "RTLSDRBlog" && m.product == "Blog V4"
    /** Ranges the application can really use on this device. */
    fun spans(m: SdrMeasure): List<Span> { if (m.model.test != SdrTest.RTL) return if (m.board == "HackRF Pro") listOf(Span(.1, 6000.0)) else m.model.spans; val t = Tuners.of(m.tuner); return when { m.tuner == 6 && v4(m) || m.tuner == 5 && m.maker == "RTLSDRBlog" -> listOf(Span(.5, 1766.0)); else -> t.spans } }

    fun name(m: SdrMeasure): String { if (m.model.test != SdrTest.RTL) return m.board.ifEmpty { m.model.name }; val blog = m.maker == "RTLSDRBlog"
        return when { m.tuner < 0 -> m.model.name; m.tuner == 6 && v4(m) -> "RTL-SDR Blog V4"; m.tuner == 5 && blog && m.product == "Blog V4L" -> "RTL-SDR Blog V4 Lite"; m.tuner == 5 && blog -> "RTL-SDR Blog (${m.product})"
            m.tuner == 5 -> "Stick RTL-SDR cu R820T"; m.tuner == 6 -> "Stick RTL2832 cu R828D"; m.tuner == 0 -> "Stick RTL2832U cu tuner necunoscut"; m.tuner > 6 -> "Stick TV cu ${Tuners.of(m.tuner).name.substringAfterLast(' ')}"; else -> "Stick RTL-SDR vechi, cu ${Tuners.of(m.tuner).name.substringAfterLast(' ')}" } }

    fun firmware(v: String) = Regex("^v?(20\\d\\d)\\.(\\d{1,2})\\.(\\d{1,2})$").find(v.trim())?.destructured?.let { (a, b, c) -> a.toInt() * 10000 + b.toInt() * 100 + c.toInt() }
    /** Below zero when [mine] is older; null when they cannot be compared. */
    fun compare(mine: String, latest: String): Int? { return (firmware(mine) ?: return null).compareTo(firmware(latest) ?: return null) }

    /** RTL2832U sticks run from a 28.8 MHz crystal, whose multiples are heard inside the stick; cheap crystals are up to 100 ppm off. */
    fun ownSignal(m: SdrMeasure, mhz: Double): Boolean { if (m.model.test != SdrTest.RTL) return false; val k = Math.round(mhz / 28.8); return k > 0 && kotlin.math.abs(mhz - k * 28.8) < mhz * 1e-4 + .005 }
    fun findings(m: SdrMeasure, latest: String = HACKRF_KNOWN): List<Finding> { val out = ArrayList<Finding>(); fun add(l: Level, t: String, d: String) { out += Finding(l, t, d) }
        if (m.probes.isNotEmpty()) {
            add(Level.INFO, SdrRateProbe.summary(m.probes),
                "Doar transfer USB. O limită la rată mare nu dovedește o defecțiune. Alimentarea nu a fost măsurată.")
            for (row in m.probes) add(if (row.stable) Level.GOOD else Level.CHECK,
                "Cerut ${SdrRateProbe.format(row.wanted)} MS/s", row.detail())
        }
        if (m.error.isNotEmpty() && (m.probes.isNotEmpty() || m.error.startsWith("Oprit de tine")))
            add(Level.CHECK, "Test incomplet", m.error)
        else if (m.error.isNotEmpty()) add(Level.BAD, "Test întrerupt", m.error + " Încearcă alt cablu OTG sau un hub alimentat, apoi repetă testul.")
        if (m.model.test == SdrTest.RTL && m.tuner >= 0) {
            val t = Tuners.of(m.tuner)
            if (m.tuner == 0) add(Level.CHECK, "Tuner necunoscut", t.about) else if (m.tuner > 6) add(Level.BAD, "Tuner nefolosibil ca SDR: ${t.name}", t.about) else add(Level.GOOD, "Tuner: ${t.name}", t.about)
            if (m.model.expected.isNotEmpty() && m.tuner > 0 && m.model.expected !in t.name) add(Level.INFO, "Altă revizie hardware", "Pentru acest model era cunoscut ${m.model.expected}, dar stickul tău are ${t.name}. Contează cipul măsurat.")
            when { v4(m) && m.tuner != 6 || m.product == "Blog V4L" && m.tuner != 5 -> add(Level.CHECK, "Numele nu se potrivește cu tunerul", "Stickul se prezintă „${m.product}”, dar tunerul măsurat este altul. Poate fi o copie sau un EEPROM modificat.")
                m.tuner == 6 && !v4(m) -> add(Level.INFO, "R828D fără numele „Blog V4”", "Este fie un stick DVB-T2, fie un Blog V4 cu numele șters din EEPROM. Un V4 fără nume este acordat greșit, pentru că driverul îl tratează ca pe un stick cu alt cuarț.")
                m.tuner == 5 && m.maker != "RTLSDRBlog" -> add(Level.INFO, "Modelul exact nu poate fi confirmat", "Blog V3, V2 și multe copii folosesc același tuner și același text. Uită-te la carcasă sau la placă.") }
            val e = m.eeprom
            when { !m.eepromRead -> add(Level.INFO, "EEPROM", "Memoria nu a răspuns. Unele sticuri nu o au; recepția nu are nevoie de ea.")
                e == null -> {}
                !m.eepromSame -> add(Level.CHECK, "EEPROM citit diferit de două ori", "Citirile nu coincid, deci copia nu este sigură. Verifică mufa și cablul, apoi repetă.")
                e.blank -> add(Level.INFO, "EEPROM gol", "Stickul folosește numele implicit din cip. Recepția nu este afectată.")
                !e.valid -> add(Level.CHECK, "EEPROM cu conținut necunoscut", "Începutul nu are formatul RTL2832U. Păstrează copia înainte de orice modificare.")
                else -> add(Level.GOOD, "EEPROM citit", "Format corect, două citiri identice. Codul din memorie: ${e.id}." + if (e.id != m.id) " Este diferit de codul USB de acum (${m.id})." else "") }
            if (e != null && e.valid && e.biasForced) add(Level.CHECK, "Alimentarea antenei este cerută din EEPROM", "Programele RTL-SDR Blog vor porni singure tensiunea pe mufa antenei. Această aplicație o ține oprită. Nu lega la mufă aparate care nu suportă tensiune.")
            if (m.sweep.isNotEmpty()) { if (t.reportsLock) {
                    val must = t.spans.map { Span(it.from + 15, minOf(it.to - 60, 1700.0)) }; val bad = m.sweep.filter { (f, s) -> s != 1 && must.any { f in it.from..it.to } }.map { it.first }; val got = locked(m.sweep)
                    if (got.isEmpty()) add(Level.BAD, "PLL nu se blochează", "Tunerul nu a prins nicio frecvență. Probabil este defect sau alimentat prost.")
                    else if (bad.isEmpty()) add(Level.GOOD, "PLL blocat", "Măsurat: ${got.joinToString(" și ")}, în pași de ${step(m)} MHz.")
                    else add(if (bad.size <= 2 || bad.all { it > 1450 }) Level.CHECK else Level.BAD, "PLL neblocat pe ${bad.size} frecvențe", "Nu merge la: ${bad.take(12).joinToString { "%.0f".format(Locale.US, it) }} MHz. Măsurat bun: ${got.joinToString(" și ")}.")
                    val lost = m.warm.filter { it.second != 1 }.map { it.first }.filter { f -> m.sweep.any { it.first == f && it.second == 1 } }
                    if (lost.isNotEmpty()) add(Level.CHECK, "PLL pierdut după încălzire", "La ${lost.joinToString { "%.0f".format(Locale.US, it) }} MHz a mers la început, dar nu și la final. Un radiator sau o ventilație mai bună pot ajuta.")
                } else add(Level.INFO, "PLL nemăsurabil", "Acest tuner nu spune dacă s-a blocat. Proba de recepție arată dacă funcționează.") }
            m.gainRise?.let { if (it < 3) add(Level.CHECK, "Câștigul aproape nu are efect", "Nivelul a crescut cu numai ${n(it)} dB între minim și maxim. Poate fi un semnal foarte puternic în apropiere sau un etaj de intrare defect. Repetă fără antenă.") else add(Level.GOOD, "Reglajul câștigului funcționează", "Nivelul a crescut cu ${n(it)} dB între minim și maxim.") }
        }
        if (m.firmware.isNotEmpty()) when { m.model.test != SdrTest.HACKRF && !m.model.page.contains("hackrf") -> add(Level.INFO, "Firmware: ${m.firmware}", "Compară cu versiunea de pe pagina producătorului.")
            else -> when (compare(m.firmware, latest)?.coerceIn(-1, 1)) { -1 -> add(Level.CHECK, "Firmware mai vechi: ${m.firmware}", "Versiunea oficială cunoscută este $latest. Vezi pașii de la „Ce se poate îmbunătăți”."); null -> add(Level.INFO, "Firmware: ${m.firmware}", "Nu are numărul unei versiuni oficiale. Așa arată PortaPack Mayhem și variantele compilate separat; nu înseamnă că este vechi."); else -> add(Level.GOOD, "Firmware la zi: ${m.firmware}", "Versiunea oficială cunoscută: $latest.") } }
        m.selfTest?.let { (ok, s) -> add(if (ok) Level.GOOD else Level.BAD, if (ok) "Autotestul plăcii a trecut" else "Autotestul plăcii a găsit o problemă", s.trim().take(600).ifEmpty { "Placa nu a trimis detalii." }) }
        m.stream?.let { s -> val rate = "%.2f".format(Locale.US, s.rate / 1e6).replace('.', ',')
            if (s.bytes == 0L) add(Level.BAD, "Nu vin date prin USB", "Aparatul răspunde la comenzi, dar nu trimite semnal. De obicei este cablul OTG, un hub fără alimentare sau alt program care îl folosește.")
            else if (s.gaps > 0) add(if (s.gaps > 5) Level.BAD else Level.CHECK, "Pierderi pe USB: ${s.gaps}", "Au venit $rate MS/s. Încearcă alt cablu, fără hub, sau o rată mai mică.")
            else if (s.rate < s.wanted * .97) add(Level.CHECK, "Flux prea lent", "Au venit $rate MS/s din ${"%.2f".format(Locale.US, s.wanted / 1e6).replace('.', ',')}.")
            else if (m.model.test == SdrTest.HACKRF && m.shortfalls != 0L)
                add(Level.INFO, "Debit măsurat pe USB", "$rate MS/s timp de ${s.ms / 1000} s." +
                    if (m.shortfalls == null) " Contorul de întreruperi este indisponibil." else "")
            else add(Level.GOOD, "Flux USB fără pierderi observate", "$rate MS/s timp de ${s.ms / 1000} s.")
            m.single?.let { x -> if (x.gaps > 0 && s.gaps == 0L && x.bytes > 0) add(Level.INFO, "Întreruperi la citirea simplă: ${x.gaps}", "În această probă apar întreruperi la citirea simplă, dar nu la transferurile puse în coadă. Repetă testul înainte de a atribui cauza.") } }
        val seen = m.points.mapNotNull { p -> p.level?.let { p to it } }
        if (seen.isNotEmpty()) { val outside = seen.filterNot { ownSignal(m, it.first.mhz + it.second.peakAt / 1e6) }; val own = seen.filter { it !in outside && it.second.peak >= 15 }
            val best = outside.maxByOrNull { it.second.peak }; val fm = outside.filter { it.first.mhz in 87.0..109.0 }.maxByOrNull { it.second.peak }
            if (own.isNotEmpty()) add(Level.INFO, "Semnal propriu al stickului", "La ${own.joinToString { n(it.first.mhz + it.second.peakAt / 1e6) }} MHz este un multiplu al oscilatorului de 28,8 MHz din stick. De obicei stickul se aude pe el însuși, deci nu îl socotesc recepție.")
            if (seen.all { it.second.still }) add(Level.BAD, "Semnal mort", "Valorile nu se schimbă deloc, nici zgomotul. Convertorul sau tunerul nu lucrează.")
            else if (fm != null && fm.second.peak >= 15) add(Level.GOOD, "Recepția funcționează", "Cel mai puternic semnal FM: lângă ${n(fm.first.mhz + fm.second.peakAt / 1e6)} MHz, cu ${n(fm.second.peak)} dB peste zgomot.")
            else if (best != null && best.second.peak >= 15) { add(Level.GOOD, "Se aude un semnal", "${best.first.name}, la ${n(best.first.mhz + best.second.peakAt / 1e6)} MHz, cu ${n(best.second.peak)} dB peste zgomot.")
                if (fm != null) add(Level.CHECK, "Niciun post FM: verifică antena", "Posturile FM locale ar trebui să se audă aproape oriunde. Verifică mufa antenei. Dacă antena este făcută pentru altă bandă, este normal.") }
            else add(Level.CHECK, "Niciun semnal clar: verifică antena", "Nu înseamnă neapărat defect: fără antenă sau în interior este normal. Verifică mufa antenei, leagă chiar și un fir de 70 cm, lângă fereastră, și repetă.")
            val hot = seen.filter { it.second.clipped > .01 }.map { it.first.name }.distinct(); if (hot.isNotEmpty()) add(Level.CHECK, "Semnal prea puternic", "Convertorul este depășit la: ${hot.take(6).joinToString()}. Scade câștigul sau pune un filtru.") }
        m.shortfalls?.let { if (it > 0) add(Level.CHECK, "HackRF a pierdut date de $it ori", "Placa a semnalat că telefonul nu a citit destul de repede. Încearcă o rată mai mică sau alt cablu.") }
        return out }
    private fun step(m: SdrMeasure) = if (m.sweep.size < 2) "0" else "%.0f".format(Locale.US, m.sweep[1].first - m.sweep[0].first)
    private fun n(v: Double) = "%.1f".format(Locale.US, v).replace('.', ',')
    fun verdict(l: List<Finding>) = when { l.any { it.level == Level.BAD } -> Level.BAD; l.any { it.level == Level.CHECK } -> Level.CHECK; else -> Level.GOOD }

    /** Practical steps for this device, the cheapest and most useful first. */
    fun improve(m: SdrMeasure, latest: String = HACKRF_KNOWN): List<Pair<String, String>> { val l = ArrayList<Pair<String, String>>(); val s = spans(m)
        if (!m.model.iq) return listOf("Alegerea potrivită" to "Pentru recepție SDR, un stick cu RTL2832U este varianta cea mai ieftină. Acesta rămâne util ca receptor TV pe un calculator.")
        if (m.tuner > 6) return listOf("Alegerea potrivită" to "Pentru recepție SDR caută un stick cu R820T2 sau R828D. Acesta rămâne receptor TV.")
        if (m.model.test == SdrTest.HACKRF || m.model.page.contains("hackrf")) {
            l += "Actualizarea firmware-ului" to (if (compare(m.firmware, latest)?.let { it < 0 } == true) "Ai ${m.firmware}, iar versiunea oficială cunoscută este $latest. " else "") + "Se face de pe un calculator, cu hackrf_spiflash și fișierul pentru modelul tău. Nu opri alimentarea în timpul scrierii; dacă se întrerupe, placa se recuperează prin modul DFU. La PortaPack, folosește pachetul Mayhem și cardul SD. Aplicația nu scrie firmware pe HackRF."
            l += "Protejează intrarea" to "Semnalele puternice pot distruge amplificatorul de intrare. Ține-l oprit lângă emițătoare și folosește un atenuator."
            l += "Filtre pe bandă" to "HackRF nu are filtre de intrare bune. Un filtru trece-bandă ajută mai mult decât un amplificator."
            l += "Referință de 10 MHz" to "Pentru FT8, QO-100 sau 23 cm, o referință precisă la intrarea CLKIN reduce eroarea de frecvență." }
        if (m.model.test == SdrTest.RTL) {
            l += "Antena, înainte de orice" to "O antenă potrivită benzii, pusă afară sau la fereastră, aduce mai mult decât schimbarea stickului."
            l += "Corecția de frecvență" to if (m.maker == "RTLSDRBlog") "Modelele Blog au oscilator TCXO, de obicei sub 2 ppm. Verifică oricum corecția PPM pe un semnal cunoscut." else "Sticurile fără TCXO greșesc des cu zeci de ppm și se schimbă la încălzire. Lasă-l 10–20 de minute pornit, apoi pune corecția PPM în SDR."
            l += "Filtru FM" to "Dacă posturile FM apar și pe alte frecvențe, un filtru care oprește 88–108 MHz curăță recepția."
            if (m.tuner in 1..4 || m.tuner == 0) l += "Unde scurte" to "Acest tuner nu coboară până acolo. Se poate cu un convertor extern sau cu intrarea directă a cipului RTL2832U, care cere lipituri fine pe placă."
            else if (m.tuner == 5) l += "Unde scurte" to "Sub 24 MHz aplicația folosește intrarea directă. Merge pe Blog V3, care are mufa legată din fabrică; la alte sticuri cere o modificare. V4 sau un convertor extern merg mai bine."
            if (m.tuner == 1) l += "Folosește-i punctul forte" to "E4000 ajunge peste 1766 MHz, unde sticurile noi nu ajung. Păstrează-l pentru partea de sus și ferește-l de descărcări electrostatice: intrarea lui este sensibilă."
            if (m.tuner == 2 || m.tuner == 3) l += "Semnale puternice" to "Pornește cu câștig mic și crește treptat. Aceste tunere se saturează ușor."
            if (m.tuner == 4) l += "Unde are rost" to "Folosește-l ca receptor dedicat pe 868 MHz sau pe repetoarele peste 438 MHz. Pentru restul benzilor alege alt stick."
            if (m.stream?.gaps ?: 0 > 0) l += "Cablul și alimentarea" to "Folosește un cablu OTG scurt și un hub alimentat. Pierderile strică decodarea digitală înaintea sunetului."
            l += "Căldură și zgomot" to "Un cablu USB prelungitor ecranat îndepărtează stickul de telefon. O carcasă metalică ajută la căldură și la paraziți."
            l += "Actualizări" to "Un stick RTL-SDR nu are firmware de actualizat. Contează driverul, inclus în aplicație și adus la zi odată cu ea. EEPROM-ul ține numai numele: nu îl modifica fără o copie." }
        if (m.model.test == SdrTest.NONE || m.model.test == SdrTest.VERSION && !m.model.page.contains("hackrf")) l += "Driver și firmware" to "Ia-le numai de pe pagina producătorului. Dacă există pentru el un server compatibil RTL-TCP, îl poți porni pe un calculator și asculta prin rețea din pagina SDR."
        if (s.isNotEmpty() && s.none { it.from <= 3.0 } && m.model.test != SdrTest.RTL) l += "Unde scurte" to "Acest aparat nu coboară până acolo; este nevoie de un convertor extern."
        return l }
    /** Checked on 26 December 2026 in the official repository. */
    const val HACKRF_KNOWN = "2026.01.3"

    fun report(m: SdrMeasure, latest: String, date: String): String = buildString { val f = findings(m, latest)
        appendLine("DIAGNOSTIC SDR • $date"); appendLine("Aparat: ${name(m)}"); appendLine("Cod USB: ${m.id}"); if (m.maker.isNotEmpty() || m.product.isNotEmpty()) appendLine("Se prezintă ca: ${m.maker} ${m.product}".trim()); if (m.serial.isNotEmpty()) appendLine("Serie: …${m.serial.takeLast(4)}")
        appendLine("Rezultat: ${word(verdict(f))}"); if (m.tuner < 0 && m.firmware.isEmpty() && m.probes.isEmpty() && m.error.isEmpty()) appendLine("Numai recunoaștere după codul USB, fără măsurători."); appendLine(); appendLine("CONSTATĂRI"); f.forEach { appendLine("[${word(it.level)}] ${it.title}. ${it.detail}") }
        if (m.points.isNotEmpty()) { appendLine(); appendLine("RECEPȚIE (dBFS = nivel relativ, nu dBm)"); m.points.forEach { p -> appendLine("%-28s %9.3f MHz  ".format(Locale.US, p.name, p.mhz) + (p.level?.let { "nivel %.1f dBFS, vârf %.1f dB peste zgomot la %.3f MHz, depășiri %.2f%%".format(Locale.US, it.dbfs, it.peak, p.mhz + it.peakAt / 1e6, it.clipped * 100) } ?: "neacordat")) } }
        m.eeprom?.let { appendLine(); appendLine("EEPROM SHA-256: ${it.sha256}") }
        val u = uses(spans(m)); if (u.isNotEmpty() && m.model.iq) { appendLine(); appendLine("CE POȚI RECEPȚIONA"); u.forEach { (x, all) -> appendLine("- ${x.name}, ${x.span}" + if (all) "" else " (numai o parte din bandă)") } }
        appendLine(); appendLine("CE SE POATE ÎMBUNĂTĂȚI"); improve(m, latest).forEach { appendLine("- ${it.first}: ${it.second}") }; appendLine(); append("Test numai de citire: fără emisie, fără scriere în EEPROM, fără tensiune pe antenă.") }
    fun word(l: Level) = when (l) { Level.GOOD -> "BUN"; Level.INFO -> "INFO"; Level.CHECK -> "DE VERIFICAT"; Level.BAD -> "PROBLEMĂ" }
}
