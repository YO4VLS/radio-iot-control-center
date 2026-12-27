package ro.radioiot.control

/** Plain names and usual frequencies for the transmit page. It decides nothing about the permission to transmit. */
object TxGuide {
    class Kind(val kind: TxKind, val name: String, val icon: String, val plain: String)
    val all = listOf(
        Kind(TxKind.VOICE, "Voce", "mic", "Vorbești în microfonul telefonului cât ții butonul apăsat."),
        Kind(TxKind.CW, "Morse", "sound", "Scrii textul, aplicația îl trimite în telegrafie."),
        Kind(TxKind.APRS, "APRS", "pin", "Un pachet cu poziția, starea ta sau un mesaj."),
        Kind(TxKind.FT8, "FT8", "chat", "Un mesaj scurt, în intervalul următor de 15 secunde."),
        Kind(TxKind.SSTV, "Imagine", "camera", "Trimiți o imagine din telefon, cu indicativul scris pe ea."),
        Kind(TxKind.FT4, "FT4", "chat", "Ca FT8, în intervale de 7,5 secunde."),
        Kind(TxKind.WSPR, "WSPR", "signal", "Baliză foarte lentă, de aproape două minute, pentru propagare."),
        Kind(TxKind.RTTY, "RTTY", "terminal", "Text prin teleimprimator radio, 45 baud."),
        Kind(TxKind.PSK31, "PSK31", "terminal", "Text pe o bandă foarte îngustă."),
        Kind(TxKind.DTMF, "Taste DTMF", "phone", "Tonurile tastaturii telefonice, pentru comenzi la repetor."),
        Kind(TxKind.WAV, "Fișier audio", "note", "Un mesaj al tău înregistrat dinainte."),
        Kind(TxKind.TONE, "Ton de test", "wave", "Un ton de 1 kHz, pentru verificarea modulației."),
        Kind(TxKind.CARRIER, "Purtătoare", "wave", "Semnal fără modulație, pentru acordul antenei."))
    const val FEW = 5
    fun of(k: TxKind) = all.first { it.kind == k }
    /** Usual frequencies of this kind of signal, for the choice buttons. */
    fun spots(k: TxKind) = HamBands.spots.filter { it.tx == k && it.name != "Centru de urgență IARU" }
    fun label(s: HamBands.Spot) = "${HamBands.of(s.hz)?.name.orEmpty()}${if (s.tx == TxKind.VOICE) if (s.rx == RxMode.NFM) " FM" else " SSB" else if ("satelit" in s.name) " satelit" else ""}\n${SatGuide.mhz(s.hz)}"
    fun modulation(s: HamBands.Spot) = s.tx?.fixed ?: when (s.rx) { RxMode.NFM -> TxModulation.FM; RxMode.LSB -> TxModulation.LSB; else -> TxModulation.USB }
    /** The gain is a setting of the transmitter, not a measured power. */
    fun gain(v: Int) = (if (v == 0) "Minim" else if (v < 16) "Mic" else if (v < 32) "Mediu" else if (v < 47) "Mare" else "Maxim") + " · $v din 47 dB"
    fun button(k: TxKind, hz: Long?, latch: Boolean) = if (k == TxKind.VOICE && !latch) "Ține apăsat și vorbește" else "Emite ${of(k).name}" + if (hz == null) "" else " · ${SatGuide.mhz(hz)}"
}
