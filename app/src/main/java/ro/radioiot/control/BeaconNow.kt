package ro.radioiot.control

/** What still has to be done before a position can be sent. Asked again at every press, never remembered. */
enum class BeaconNeed(val text: String) {
    CALL("Lipsește indicativul tău."),
    RADIO("Nu ești conectat la stație."),
    RECEIVE_ONLY("Stația conectată primește pachete, dar nu acceptă emisie prin KISS."),
    INTERNET("Nu ești conectat la internet (APRS-IS)."),
    CHECKING("Serverul încă verifică indicativul. Încearcă din nou peste câteva secunde."),
    PASSCODE("Ești conectat doar pentru recepție. Pentru trimitere serverul cere passcode-ul tău APRS."),
    POSITION("Nu există o poziție recentă."),
    ALLOW("Emisia radio nu este permisă încă în această sesiune.");
    companion object {
        /** [ALLOW] is last: it is settled by the confirmation that shows exactly what will be sent. */
        fun of(call: Boolean, rf: Boolean, linked: Boolean, canSend: Boolean, receiveOnly: Boolean, position: Boolean, allowed: Boolean): BeaconNeed? = when {
            !call -> CALL
            rf && !linked -> RADIO
            rf && !canSend -> RECEIVE_ONLY
            !rf && !linked -> INTERNET
            !rf && !canSend -> if (receiveOnly) PASSCODE else CHECKING
            !position -> POSITION
            rf && !allowed -> ALLOW
            else -> null
        }
    }
}

/** Radio paths offered by name. The custom one is checked by [AprsPath.refusal]. */
data class PathChoice(val path: String, val name: String, val help: String) {
    companion object {
        val all = listOf(
            PathChoice("WIDE1-1,WIDE2-1", "Mobil, obișnuit", "Până la două repetări. Potrivit în mașină și cu stația de mână."),
            PathChoice("WIDE1-1", "Stație fixă", "O singură repetare. Potrivit acasă; nu încarcă frecvența."),
            PathChoice("WIDE2-1", "Un repetor de înălțime", "O repetare, numai prin digipeatere principale."),
            PathChoice("WIDE2-2", "Două repetoare de înălțime", "Pentru stație fixă, dacă nu ești auzit cu o singură repetare."),
            PathChoice("WIDE1-1,WIDE2-2", "Zonă izolată", "Până la trei repetări. Numai unde sunt puține repetoare; aglomerează frecvența."),
            PathChoice("", "Direct, fără repetare", "Te aud numai stațiile care te recepționează direct. Bun pentru probe."),
            PathChoice("ARISS", "Stația Spațială (ISS)", "Numai pentru repetorul de pe ISS, pe frecvența lui."))
        fun of(path: String): PathChoice? { val p = AprsPath.parse(path).joinToString(","); return all.firstOrNull { it.path == p } }
        fun title(path: String): String { val p = AprsPath.parse(path).joinToString(","); val c = of(p); return if (c == null) p else if (c.path.isEmpty()) c.name else "${c.name} • ${c.path}" }
    }
}

/** Plain explanations for the radio link. */
object KissText {
    private val names = listOf("walkie", "radtel", "rt-950", "rt950", "rt-9", "ferrite")
    /** Only an indication used for the order of the list; the owner chooses. */
    fun likely(name: String?, services: List<String>): Boolean = services.any { it.lowercase().let { s -> s.startsWith("0000ffe0-") || s.startsWith("6e400001-") } } || name?.lowercase()?.let { n -> names.any { it in n } } == true
    fun gatt(code: Int) = when (code) {
        // Reasons of the Bluetooth standard: 8 supervision timeout, 19 ended by the other side, 22 ended by this side, 34 no answer, 62 not established.
        8 -> "Legătura radio Bluetooth s-a pierdut: stația a ieșit din raza telefonului sau s-a oprit (cod 8)."
        19 -> "Stația a închis legătura Bluetooth (cod 19)."
        22 -> "Telefonul a închis legătura Bluetooth (cod 22)."
        34 -> "Stația nu a mai răspuns prin Bluetooth (cod 34)."
        62 -> "Stația a fost auzită, dar legătura nu s-a stabilit (cod 62). Apropie telefonul și încearcă din nou."
        // BluetoothGatt.GATT_CONNECTION_TIMEOUT, reported by Android 15 and newer.
        147 -> "Telefonul nu a găsit stația în timpul permis (cod 147). Verifică dacă stația este pornită, are Bluetooth activ și nu este legată de alt telefon."
        else -> "Stația nu răspunde prin Bluetooth" + (if (code == 0) "." else " (cod $code).") + " Verifică: Bluetooth pornit în stație, telefonul aproape și nicio altă aplicație legată de ea."
    }
    fun tcp(host: String, port: Int, error: String?): String { val local = host.startsWith("127.") || host.equals("localhost", true); val e = error.orEmpty()
        return when {
            "ECONNREFUSED" in e || "refused" in e -> if (local) "Pe telefon nu rulează nicio punte KISS la portul $port. Pentru stația Radtel folosește „Conectează stația Radtel”; legătura prin rețea este numai pentru o aplicație punte sau un TNC pe PC." else "Calculatorul răspunde, dar portul $port este închis. Pornește TNC-ul; Direwolf folosește de obicei 8001."
            "timed out" in e || "after 5000ms" in e -> "Niciun răspuns de la adresa scrisă. Verifică IP-ul și dacă telefonul este în aceeași rețea."
            else -> "TNC prin rețea: ${e.ifBlank { "conexiune eșuată" }}" } }
}
