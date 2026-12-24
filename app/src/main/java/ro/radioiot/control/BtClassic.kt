package ro.radioiot.control

/** Bluetooth Classic facts that need no connection. */
object BtClassic {
    /** Meaning of the 24-bit Class of Device announced by the device itself (Bluetooth Assigned Numbers). */
    fun kind(cod: Int): String? {
        val minor = cod and 0xfc
        return when (cod and 0x1f00) {
            0x0100 -> when (minor) { 0x04 -> "Calculator de birou"; 0x08 -> "Server"; 0x0c -> "Laptop"; 0x10, 0x14 -> "PDA / calculator de buzunar"; 0x18 -> "Calculator purtabil"; 0x1c -> "Tabletă"; else -> "Calculator" }
            0x0200 -> when (minor) { 0x08 -> "Telefon fără fir"; 0x0c -> "Telefon smart"; 0x10 -> "Modem / gateway telefonic"; else -> "Telefon" }
            0x0300 -> "Punct de acces Bluetooth la rețea"
            0x0400 -> when (minor) { 0x04 -> "Căști cu microfon"; 0x08 -> "Sistem hands-free / auto"; 0x10 -> "Microfon"; 0x14 -> "Boxă"; 0x18 -> "Căști"; 0x1c -> "Echipament audio portabil"; 0x20 -> "Sistem audio auto"; 0x24 -> "Set-top box"; 0x28 -> "Sistem audio Hi-Fi"
                0x2c -> "Video recorder"; 0x30 -> "Cameră video"; 0x34 -> "Cameră video portabilă"; 0x38 -> "Monitor video"; 0x3c -> "Televizor / ecran cu sunet"; 0x40 -> "Sistem de videoconferință"; 0x48 -> "Jucărie / consolă"; else -> "Echipament audio-video" }
            0x0500 -> when (cod and 0xc0) { 0x40 -> "Tastatură"; 0x80 -> "Mouse"; 0xc0 -> "Tastatură cu mouse"; else -> when (cod and 0x3c) { 0x04 -> "Joystick"; 0x08 -> "Controler de jocuri"; 0x0c -> "Telecomandă"; 0x10 -> "Senzor"; 0x14 -> "Tabletă grafică"; 0x18 -> "Cititor de carduri"; 0x1c -> "Creion digital"; 0x20 -> "Cititor de coduri de bare"; else -> "Accesoriu de calculator" } }
            0x0600 -> when { cod and 0x80 != 0 -> "Imprimantă"; cod and 0x40 != 0 -> "Scaner de documente"; cod and 0x20 != 0 -> "Cameră foto"; cod and 0x10 != 0 -> "Ecran"; else -> "Echipament de imagine" }
            0x0700 -> when (minor) { 0x04 -> "Ceas smart"; 0x08 -> "Pager"; 0x0c -> "Haină inteligentă"; 0x10 -> "Cască cu Bluetooth"; 0x14 -> "Ochelari inteligenți"; else -> "Dispozitiv purtabil" }
            0x0800 -> "Jucărie"
            0x0900 -> when (minor) { 0x04 -> "Tensiometru"; 0x08 -> "Termometru medical"; 0x0c -> "Cântar"; 0x10 -> "Glucometru"; 0x14 -> "Pulsoximetru"; 0x18 -> "Senzor de ritm cardiac"; else -> "Dispozitiv medical" }
            else -> null
        }
    }
    fun hint(cod: Int?): TypeHint? = cod?.let { c -> kind(c)?.let { TypeHint(it, "Clasă Bluetooth 0x%06X anunțată de dispozitiv".format(c), "Ridicată") } }
    fun radio(classic: Boolean, le: Boolean) = if (classic && le) "Classic + BLE" else if (classic) "Classic" else "BLE"

    /** What is known now about a device paired with this phone. */
    enum class Presence(val word: String) { CONNECTED("conectat"), NEAR("în apropiere"), SILENT("nu răspunde"), UNKNOWN("neverificat") }
    /** [heard]: received in this scan; [asked]/[answered]: result of the check requested by the user. */
    fun presence(connected: Boolean, heard: Boolean, asked: Boolean, answered: Boolean) = when { connected -> Presence.CONNECTED; heard || answered -> Presence.NEAR; asked -> Presence.SILENT; else -> Presence.UNKNOWN }
}
