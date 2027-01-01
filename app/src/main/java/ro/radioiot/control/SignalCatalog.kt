package ro.radioiot.control

import java.util.Locale
import kotlin.math.abs

/** What the measured signal could be. [sure] is 3 when shape, rhythm and band agree, 2 when two of them do, 1 for a possibility. */
data class SignalGuess(val name: String, val why: String, val sure: Int, val mode: RxMode? = null, val live: LiveMode? = null, val extra: String = "")

object SignalCatalog {
    private fun near(v: Int, w: Int) = v > 0 && abs(v - w) <= maxOf(2.0, w * .004)
    private fun SignalReport.mhz(a: Double, b: Double) = center / 1e6 in a..b

    fun guesses(r: SignalReport): List<SignalGuess> { val l = ArrayList<SignalGuess>(); val k = r.kind; val w = r.width / 1000.0
        fun g(name: String, why: String, sure: Int, mode: RxMode? = null, live: LiveMode? = null, extra: String = "") { l += SignalGuess(name, why, sure, mode, live, extra) }
        val four = k == SignalKind.FSK4; val two = k == SignalKind.FSK2; val slots = r.duty in .3f.. .7f && abs(r.period - 60) < 3 && abs(r.burst - 28) < 4
        if (four && near(r.symbols, 4800)) {
            g("DMR", if (slots) "4FSK la 4800 simboluri/s, în salve la 60 ms" else "4FSK la 4800 simboluri/s; repetoarele emit continuu", if (slots) 3 else 2, live = LiveMode.DMR)
            if (!slots) { g("C4FM (System Fusion)", "4FSK la 4800 simboluri/s", 2, live = LiveMode.C4FM); g("P25 faza 1", "4FSK la 4800 simboluri/s; rar în Europa", 1, live = LiveMode.P25); g("NXDN larg sau M17", "4FSK la 4800 simboluri/s", 1) } }
        if (four && near(r.symbols, 2400)) g("dPMR sau NXDN îngust", "4FSK la 2400 simboluri/s, canal de 6,25 kHz", 2)
        if (four && (near(r.symbols, 1600) || near(r.symbols, 3200))) g("FLEX (pager)", "4FSK la ${r.symbols} simboluri/s", 2)
        if (two) { val d = r.deviation
            if (near(r.symbols, 9600) && (r.mhz(161.96, 161.99) || r.mhz(162.01, 162.04))) g("AIS (nave)", "GMSK la 9600 pe canalul AIS", 3, RxMode.NFM, extra = "ais")
            if ((near(r.symbols, 512) || near(r.symbols, 1200) || near(r.symbols, 2400)) && d in 3500..5500) g("POCSAG (pager)", "FSK la ${r.symbols} biți/s cu ±4,5 kHz", 3)
            if (near(r.symbols, 4800) && r.mhz(400.0, 406.1)) g("Radiosondă RS41", "GFSK la 4800 în banda radiosondelor", 3, live = LiveMode.RS41)
            if (r.mhz(400.0, 406.1) && (near(r.symbols, 2500) || near(r.symbols, 5000) || near(r.symbols, 9600) || near(r.symbols, 19200))) g("Radiosondă DFM, M10 sau M20", "FSK în banda radiosondelor", 2, live = LiveMode.RS41)
            if (near(r.symbols, 4800) && w < 9 && !r.mhz(400.0, 406.1)) g("D-STAR", "GMSK la 4800 biți/s, canal îngust", 2)
            if (near(r.symbols, 270_833) || w in 180.0..300.0 && r.mhz(925.0, 960.0)) g("GSM", "GMSK la 270 833 biți/s", 3)
            if (near(r.symbols, 1600)) g("FLEX (pager)", "FSK la 1600 biți/s", 2)
            if (near(r.symbols, 9600) && l.isEmpty()) g("Pachete de date la 9600 (G3RUH, sateliți, telemetrie)", "FSK la 9600 biți/s", 1)
            if (r.center < 30_000_000 && near(r.symbols, 100) && d in 60..110) g("NAVTEX sau SITOR-B", "FSK la 100 biți/s, 170 Hz între tonuri", if (r.mhz(.48, .53) || r.mhz(4.2, 4.22)) 3 else 2, live = LiveMode.NAVTEX)
            if (r.center < 30_000_000 && (r.symbols in 44..51 || near(r.symbols, 75))) g("RTTY", "FSK la ${r.symbols} biți/s", 2) }
        if (k == SignalKind.PSK4 && near(r.symbols, 18_000)) g("TETRA", "18 000 simboluri/s în canal de 25 kHz; rețele de regulă criptate, conținutul nu se ascultă", 3)
        if (k == SignalKind.PSK8 && near(r.symbols, 10_500)) g("VDL Mode 2 (aviație)", "8PSK la 10 500 simboluri/s", if (r.mhz(136.6, 137.0)) 3 else 1)
        if (k == SignalKind.PSK4 && near(r.symbols, 72_000)) g("Meteor LRPT", "QPSK la 72 000 simboluri/s", if (r.mhz(137.0, 138.0)) 3 else 1)
        if (k == SignalKind.AFSK) g(if (r.mhz(144.0, 146.0)) "APRS" else "Pachete AFSK 1200", "tonurile 1200 și 2200 Hz", if (r.mhz(144.79, 144.81)) 3 else 2, RxMode.NFM, extra = "aprs")
        if (k == SignalKind.CHIRP) { val bw = intArrayOf(62, 125, 250, 500).minByOrNull { abs(it - w) }!!; if (abs(bw - w) < bw * .2) g("LoRa (Meshtastic, MeshCore, senzori)", "chirp de circa $bw kHz", if (r.mhz(433.0, 435.0) || r.mhz(863.0, 870.0)) 3 else 2) }
        if (k == SignalKind.FM) { if (w > 60) g("Post de radio FM", if (r.pilot) "are pilotul stereo de 19 kHz" else "FM larg", if (r.pilot || r.mhz(87.5, 108.0)) 3 else 2, RxMode.WFM)
            else g("Voce NFM (stație sau repetor)", if (r.tone > 0) "FM îngust cu ton CTCSS de circa ${"%.1f".format(Locale.ROOT, r.tone).replace('.', ',')} Hz" else "FM îngust, fără ritm de date", 2, RxMode.NFM) }
        if (k == SignalKind.AM) g(if (r.mhz(118.0, 137.0)) "Voce AM din aviație" else if (r.center < 30_000_000) "Post de radio AM" else "Emisie AM", "purtătoare cu benzi laterale egale", if (r.mhz(118.0, 137.0) || r.center < 30_000_000) 3 else 2, RxMode.AM)
        if (k == SignalKind.KEYED) when { r.mhz(1089.5, 1090.5) -> g("Transpondere de avioane (Mode S, ADS-B)", "impulsuri scurte pe 1090 MHz", 3, RxMode.SPECTRUM, extra = "adsb")
            r.mhz(433.0, 435.0) || r.mhz(868.0, 870.0) || r.mhz(314.5, 315.5) -> g("Senzor, telecomandă sau alarmă", "purtătoare pornită și oprită în banda aparatelor mici", 2, RxMode.SPECTRUM, extra = "ook")
            w < 1 -> g("Telegrafie (CW)", "purtătoare îngustă, manipulată", if (r.burst in 20f..400f) 2 else 1, live = LiveMode.CW) }
        if (k == SignalKind.CARRIER) g("Purtătoare, baliză sau semnal parazit", "o singură linie, fără modulație. Deconectează antena: dacă rămâne, vine din receptor", 1, RxMode.USB)
        if (k == SignalKind.WIDE || w > 1000) { if (w in 1300.0..1700.0 && r.mhz(174.0, 240.2)) g("DAB sau DAB+", "bloc de 1,5 MHz în banda III", 3, extra = "dab") else if (r.mhz(470.0, 694.0)) g("Televiziune DVB-T2", "este mai lată decât banda recepționată", 2) else if (w > 1000) g("Rețea mobilă sau altă legătură de date", "emisie lată cu multe purtătoare", 1) }
        if (k == SignalKind.OTHER) { if (r.center < 30_000_000 && w in 1.2..3.6) g("Voce SSB sau mod digital HF", "ocupă o singură bandă laterală", 1, SdrBands.at(r.center)?.mode?.takeIf { it == RxMode.LSB } ?: RxMode.USB); if (r.mhz(161.9, 162.1)) g("AIS (nave), salvă slabă", "canal AIS", 1, RxMode.NFM, extra = "ais") }
        // On a weak signal data can pass for speech, so only what has a sign of its own is still called probable.
        if (r.snr < WEAK) { val proof = r.symbols > 0 || r.pilot || r.tone > 0 || k == SignalKind.CHIRP; for (i in l.indices) l[i] = l[i].copy(sure = minOf(l[i].sure, if (proof) 2 else 1)) }
        return l.sortedByDescending { it.sure } }
    /** Below this many dB the simulated signals were sometimes taken for something else. */
    const val WEAK = 18f

    fun hz(v: Int): String = if (v < 1000) "$v Hz" else { val x = v / 1000.0; String.format(Locale.ROOT, if (x < 100) "%.1f" else "%.0f", x).removeSuffix(".0").replace('.', ',') + " kHz" }
    private fun ms(v: Float) = String.format(Locale.ROOT, if (v < 10) "%.1f" else "%.0f", v).replace('.', ',')
    fun sure(n: Int) = when (n) { 3 -> "foarte probabil"; 2 -> "probabil"; else -> "posibil" }
    /** The measurements in words, one per line. */
    fun lines(r: SignalReport): List<String> = if (r.kind == SignalKind.NONE) listOf("Niciun semnal peste zgomot aici. Dacă emite rar, încearcă din nou când apare pe spectru.") else listOfNotNull(
        r.kind.label, "Centru ${PanoScan.mhz(r.center, 4)} MHz • lățime ${hz(r.width)} • ${r.snr.toInt()} dB peste zgomot",
        if (r.symbols > 0) "Ritm ${r.symbols} simboluri/s" else null, if (r.deviation > 0) "Deviație ±${hz(r.deviation)}" else null,
        if (r.duty < .97f) "Emite ${(r.duty * 100).toInt()}% din timp" + (if (r.burst > 0) " • salve de ${ms(r.burst)} ms" else "") + (if (r.period > 0) " la ${ms(r.period)} ms" else "") else null,
        if (r.snr < WEAK) "Semnal slab: rezultatul este orientativ. Îmbunătățește recepția și repetă." else null)
}
