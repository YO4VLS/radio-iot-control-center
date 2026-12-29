package ro.radioiot.control

/** A place where the signal is usually heard; [hz] is the dial frequency for [mode]. */
class HeardAt(val name: String, val hz: Long, val mode: RxMode)
/** [index] is the decoder number, also used by [CaptureTime]. */
class SignalInfo(val index: Int, val icon: String, val name: String, val plain: String, val where: String, val places: List<HeardAt>, val tip: String, val settings: Boolean = true)

/** The decoders of recorded sound, explained for somebody who hears an unknown signal. */
object SignalGuide {
    private const val LEVEL = "Volumul stației trebuie să fie mediu, fără distorsiuni."
    private const val USB_TIP = "Receptorul trebuie să fie pe USB, cu frecvența exactă la zeci de herți."
    val groups: List<Pair<String, List<SignalInfo>>> = listOf(
        "Imagini" to listOf(
            SignalInfo(0, "map", "SSTV", "Imagini color trimise de radioamatori și de pe ISS", "Sună ca un ton care se plimbă repede, cu un tic la fiecare linie.", listOf(HeardAt("ISS 145,800", 145_800_000, RxMode.NFM), HeardAt("20 m 14,230", 14_230_000, RxMode.USB)), "Pornește înainte de începutul imaginii. Dacă ai pierdut începutul, alege modul imaginii la „Reglaje”."),
            SignalInfo(10, "layers", "WEFAX", "Hărți meteo pentru navigație, pe unde scurte", "Sună ca un scârțâit ritmat, cam de două ori pe secundă.", listOf(HeardAt("DWD 7,8781", 7_878_100, RxMode.USB)), "Folosește USB, cu 1,9 kHz sub frecvența stației. Aliniază imaginea din „Reglaje”.")),
        "Text și Morse" to listOf(
            SignalInfo(5, "wave", "Morse (CW)", "Semnale scurte și lungi; tonul și viteza se găsesc singure", "Un singur ton, întrerupt ritmat.", listOf(HeardAt("20 m 14,030", 14_030_000, RxMode.USB)), "Lasă în audio o singură stație. Dacă se aud mai multe, scrie tonul dorit la „Reglaje”."),
            SignalInfo(6, "bars", "RTTY", "Text prin două tonuri: concursuri și buletine", "Două tonuri care alternează repede.", listOf(HeardAt("20 m 14,085", 14_085_000, RxMode.USB)), "Verifică tonurile și încearcă „Inversează Mark / Space” la „Reglaje”."),
            SignalInfo(9, "chat", "PSK31", "Convorbiri scrise, cu semnal foarte îngust", "Un fluierat continuu, ușor tremurat.", listOf(HeardAt("20 m 14,070", 14_070_000, RxMode.USB)), "Scrie la „Reglaje” tonul pe care îl vezi în graficul receptorului.")),
        "Semnale slabe, pe unde scurte" to listOf(
            SignalInfo(3, "globe", "FT8", "Legături scurte la mii de kilometri", "Fluierături suprapuse, în reprize de 15 secunde.", listOf(HeardAt("20 m 14,074", 14_074_000, RxMode.USB), HeardAt("40 m 7,074", 7_074_000, RxMode.USB)), "$USB_TIP Pornește la secunda 0, 15, 30 sau 45."),
            SignalInfo(4, "globe", "FT4", "Ca FT8, dar de două ori mai rapid", "Fluierături în reprize de 7,5 secunde.", listOf(HeardAt("20 m 14,080", 14_080_000, RxMode.USB)), "$USB_TIP Pornește la începutul unei reprize de 7,5 secunde."),
            SignalInfo(11, "signal", "WSPR", "Balize foarte slabe care arată cum merge propagarea", "Un ton aproape nemișcat, timp de aproape două minute.", listOf(HeardAt("20 m 14,0956", 14_095_600, RxMode.USB), HeardAt("40 m 7,0386", 7_038_600, RxMode.USB)), "Pornește chiar înainte de un minut par și lasă toate cele 111 secunde.", false)),
        "Pachete și stații" to listOf(
            SignalInfo(1, "pin", "APRS", "Poziții, meteo și mesaje scurte", "Hârâituri de o secundă, ca un modem vechi.", listOf(HeardAt("Europa 144,800", 144_800_000, RxMode.NFM)), LEVEL + " Un pachet lovit de zgomot este respins întreg.", false),
            SignalInfo(8, "send", "ACARS", "Mesaje între avioane și companii", "Hârâituri foarte scurte.", listOf(HeardAt("Europa 131,725", 131_725_000, RxMode.AM)), "Receptorul trebuie să fie pe AM. $LEVEL", false),
            SignalInfo(2, "phone", "DTMF", "Tonurile tastelor de telefon", "Tonuri duble, ca la formarea unui număr.", emptyList(), "$LEVEL Fiecare ton trebuie să dureze cel puțin câteva zeci de milisecunde.", false),
            SignalInfo(7, "chip", "DMR", "Cine vorbește într-o rețea digitală; fără voce", "Un bâzâit aspru, continuu.", emptyList(), "Cere sunet nefiltrat, de discriminator. Difuzorul unei stații obișnuite nu este de ajuns; folosește receptorul SDR din aplicație."),
            SignalInfo(12, "chip", "C4FM", "Indicativele din rețeaua Yaesu System Fusion; fără voce", "Un bâzâit aspru, continuu, asemănător cu DMR.", emptyList(), "Cere sunet nefiltrat, de discriminator. Folosește receptorul SDR din aplicație, pe „NFM date”.", false),
            SignalInfo(13, "chip", "P25", "Codul rețelei și tipul cadrelor; fără voce și fără identități", "Un bâzâit aspru, continuu, asemănător cu DMR.", emptyList(), "Cere sunet nefiltrat, de discriminator. Folosește receptorul SDR din aplicație, pe „NFM date”.", false)))
    val all = groups.flatMap { it.second }
    fun of(index: Int) = all.firstOrNull { it.index == index } ?: all.first()

    /** Nothing was decoded: what the sound itself shows, then what usually helps. */
    fun advice(s: SignalInfo, peak: Int, seconds: Double, needed: Int): String {
        val seen = when { peak < 300 -> "Sunetul a fost aproape mut: mărește volumul stației sau alege altă sursă."; peak < 3000 -> "Sunetul a fost încet: mărește volumul."; peak >= 32000 -> "Sunetul a fost prea tare și s-a distorsionat: micșorează volumul."; else -> null }
        val short = if (seconds < needed * .5) "Înregistrarea are ${seconds.toInt()} s; pentru ${s.name} se propun $needed s." else null
        return listOfNotNull(seen, short, s.tip).joinToString("\n") { "• $it" }
    }
}
