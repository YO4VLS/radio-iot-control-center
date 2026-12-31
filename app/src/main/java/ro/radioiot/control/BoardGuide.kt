package ro.radioiot.control

/** How a board without a card can show that its processor is alive. */
enum class BoardWay { USB, POWER_BUTTON, PREPARED, JUMPER, FEL, MASKROM, BOOTSEL, ESP, OTHER, CARD }

data class BoardModel(val name: String, val chip: String, val way: BoardWay, val ids: Set<Int> = emptySet(), val port: String = "")

/** What a USB code says about a board. [alive] only means that the processor started and its USB port answers. */
data class BoardSeen(val title: String, val chip: String, val detail: String, val alive: Boolean = true, val kind: BoardFamily, val esp: Boolean = false)

enum class BoardFamily(val text: String) { RASPBERRY("Raspberry Pi"), ORANGE("Orange Pi"), ESP("ESP32 / ESP8266"), PICO("Pico"), OTHER("Altă placă") }

/** Models and codes from Raspberry Pi usbboot, Raspberry Pi usb-pid, sunxi-tools, rkdeveloptool, U-Boot, pyamlboot and the Armbian board list. */
object BoardGuide {
    private const val PI = 0x0a5c; private const val AW = 0x1f3a; private const val RK = 0x2207
    private const val DATA = "portul „USB”, nu „PWR IN”"
    private const val A_TO_A = "singurul port USB mare; cere un cablu USB-A la USB-A"
    val allwinner = mapOf(0x1623 to "Allwinner A10", 0x1625 to "Allwinner A13", 0x1651 to "Allwinner A20", 0x1650 to "Allwinner A23", 0x1633 to "Allwinner A31", 0x1667 to "Allwinner A33", 0x1689 to "Allwinner A64", 0x1639 to "Allwinner A80", 0x1663 to "Allwinner F1C100s", 0x1673 to "Allwinner A83T",
        0x1680 to "Allwinner H3 sau H2+", 0x1681 to "Allwinner V3s", 0x1699 to "Allwinner B288", 0x1708 to "Allwinner T7", 0x1718 to "Allwinner H5", 0x1701 to "Allwinner R40", 0x1719 to "Allwinner A63", 0x1728 to "Allwinner H6", 0x1816 to "Allwinner V536", 0x1817 to "Allwinner V831",
        0x1823 to "Allwinner H616 sau H618", 0x1851 to "Allwinner R329", 0x1886 to "Allwinner V853", 0x1859 to "Allwinner D1, R528 sau T113", 0x1721 to "Allwinner V5", 0x1890 to "Allwinner A523 sau T527", 0x1855 to "Allwinner A133")
    private val rockchip = mapOf(0x301a to "Rockchip RK3036", 0x310c to "Rockchip RK3128", 0x320b to "Rockchip RK3229", 0x320a to "Rockchip RK3288", 0x320c to "Rockchip RK3328", 0x330a to "Rockchip RK3368", 0x330c to "Rockchip RK3399", 0x350a to "Rockchip RK3566 sau RK3568", 0x350b to "Rockchip RK3588", 0x350e to "Rockchip RK3576")
    private val broadcom = mapOf(0x2763 to ("BCM2835" to "Pi Zero, Zero W, Pi 1 sau CM1"), 0x2764 to ("BCM2710" to "Pi Zero 2 W, Pi 3A+ sau CM3"), 0x2711 to ("BCM2711" to "Pi 4, Pi 400 sau CM4"), 0x2712 to ("BCM2712" to "Pi 5, Pi 500 sau CM5"))
    private fun pi(name: String, chip: String, way: BoardWay, id: Int = 0, port: String = "") = BoardModel(name, chip, way, if (id == 0) emptySet() else setOf(id), port)
    private fun aw(name: String, chip: String, vararg soc: Int) = BoardModel(name, "Allwinner $chip", BoardWay.FEL, soc.toSet())
    private fun rk(name: String, chip: String, pid: Int) = BoardModel(name, "Rockchip $chip", BoardWay.MASKROM, setOf(pid))
    private val raspberry = listOf(
        pi("Pi Zero / Zero W", "BCM2835", BoardWay.USB, 0x2763, DATA), pi("Pi Zero 2 W", "BCM2710", BoardWay.USB, 0x2764, DATA),
        pi("Pi 5", "BCM2712", BoardWay.POWER_BUTTON, 0x2712, "portul USB-C"), pi("Pi 500 / 500+", "BCM2712", BoardWay.PREPARED, 0x2712, "portul USB-C"),
        pi("Pi 4 B", "BCM2711", BoardWay.PREPARED, 0x2711, "portul USB-C"), pi("Pi 400", "BCM2711", BoardWay.PREPARED, 0x2711, "portul USB-C"),
        pi("Pi 3 A+", "BCM2710", BoardWay.USB, 0x2764, A_TO_A), pi("Pi 3 B / 3 B+", "BCM2710", BoardWay.CARD), pi("Pi 2 B", "BCM2709 sau BCM2710", BoardWay.CARD), pi("Pi 1 B / B+", "BCM2835", BoardWay.CARD), pi("Pi 1 A+", "BCM2835", BoardWay.USB, 0x2763, A_TO_A),
        pi("Compute Module 1", "BCM2835", BoardWay.JUMPER, 0x2763), pi("Compute Module 3 / 3+", "BCM2710", BoardWay.JUMPER, 0x2764), pi("Compute Module 4 / 4S", "BCM2711", BoardWay.JUMPER, 0x2711), pi("Compute Module 5", "BCM2712", BoardWay.JUMPER, 0x2712))
    private val orange = listOf(
        aw("Zero / Zero LTS", "H2+", 0x1680), aw("Zero 2", "H616", 0x1823), aw("Zero 2W", "H618", 0x1823), aw("Zero 3", "H618", 0x1823), aw("Zero 3W", "A733"), aw("Zero 4", "A733"), aw("Zero Plus", "H5", 0x1718), aw("Zero Plus 2", "H3 sau H5", 0x1680, 0x1718),
        aw("One", "H3", 0x1680), aw("One Plus", "H6", 0x1728), aw("Lite", "H3", 0x1680), aw("Lite 2", "H6", 0x1728), aw("PC / PC Plus", "H3", 0x1680), aw("PC 2", "H5", 0x1718), aw("Plus / Plus 2E", "H3", 0x1680), aw("Prime", "H5", 0x1718), aw("Win / Win Plus", "A64", 0x1689),
        aw("Orange Pi / Mini", "A20", 0x1651), aw("Orange Pi 2", "H3", 0x1680), aw("Orange Pi 3 / 3 LTS", "H6", 0x1728), rk("3B", "RK3566", 0x350a), rk("4 / 4B / 4 LTS", "RK3399", 0x330c), rk("RK3399", "RK3399", 0x330c), aw("4A", "T527", 0x1890), aw("4 Pro", "A733"),
        rk("5 / 5B / 5 Pro", "RK3588S", 0x350b), rk("5 Plus / 5 Max / 5 Ultra", "RK3588", 0x350b), rk("CM4", "RK3566", 0x350a), rk("CM5", "RK3588S", 0x350b), aw("R1", "H2+ sau H3", 0x1680), rk("R1 Plus / LTS", "RK3328", 0x320c),
        BoardModel("RV2 / R2S", "Ky X1 (RISC-V)", BoardWay.CARD), BoardModel("Alt model", "vezi textul de pe procesor", BoardWay.FEL))
    private val esp = listOf(BoardModel("Cu mufă USB pe placă (și Heltec V3)", "se citește din placă", BoardWay.ESP), BoardModel("Fără USB (ESP-01, ESP32-CAM)", "se citește din placă", BoardWay.ESP, port = "adaptor"))
    private val pico = listOf(BoardModel("Pico / Pico W", "RP2040", BoardWay.BOOTSEL, setOf(0x0003)), BoardModel("Pico 2 / Pico 2 W", "RP2350", BoardWay.BOOTSEL, setOf(0x000f)), BoardModel("Altă placă cu RP2040 sau RP2350", "RP2040 sau RP2350", BoardWay.BOOTSEL, setOf(0x0003, 0x000f)))
    private val other = listOf(BoardModel("Banana Pi, NanoPi, Radxa, Odroid", "se citește din placă", BoardWay.FEL), BoardModel("Arduino, STM32, nRF52", "după codul USB", BoardWay.OTHER), BoardModel("Heltec T114, RAK4631 (nRF52840)", "nRF52840", BoardWay.OTHER))
    fun models(f: BoardFamily) = when (f) { BoardFamily.RASPBERRY -> raspberry; BoardFamily.ORANGE -> orange; BoardFamily.ESP -> esp; BoardFamily.PICO -> pico; BoardFamily.OTHER -> other }

    fun steps(m: BoardModel): List<String> {
        val cable = "Folosește un cablu de date. Multe cabluri de încărcare nu au firele de date."
        return when (m.way) {
            BoardWay.USB -> listOf("Scoate cardul SD și tot ce este conectat la placă.", "Leagă la telefon ${m.port}.", cable) + if ("USB-A" in m.port) listOf("Cablul alimentează placa; nu lega în același timp și alimentatorul. Dacă nu ai un astfel de cablu, folosește proba cu card.") else listOf("Placa se alimentează din telefon. Ledul poate rămâne stins; este normal fără card.")
            BoardWay.POWER_BUTTON -> listOf("Scoate cardul SD, SSD-ul și alimentatorul.", "Ține apăsat butonul de pornire al plăcii.", "Cu butonul apăsat, leagă portul USB-C la telefon, apoi dă-i drumul.", "Dacă telefonul nu poate alimenta placa, folosește un hub USB alimentat.")
            BoardWay.PREPARED -> listOf("La acest model, modul USB trebuie activat dinainte, cu placa funcțională. O placă neactivată nu apare, chiar dacă este bună.", "Fără activare, treci la proba cu card.", "Dacă este activat: scoate cardul, pune placa în modul rpiboot și leagă portul USB-C la telefon.")
            BoardWay.JUMPER -> listOf("Pune modulul pe placa de bază cu USB.", "Pune jumperul marcat nRPIBOOT, EMMC_DISABLE sau „USB boot”, după placa de bază.", "Leagă portul USB pentru programare la telefon și alimentează placa.")
            BoardWay.FEL -> listOf("Scoate cardul SD. Dacă placa are un sistem în memoria internă, ține apăsat butonul FEL sau U-Boot, dacă există.", "Leagă portul USB OTG la telefon: micro-USB sau USB-C. La unele plăci OTG este unul dintre porturile USB mari.", "Dacă nu pornește din telefon, alimentează placa din mufa ei.", cable)
            BoardWay.MASKROM -> listOf("Scoate cardul SD și SSD-ul.", "Ține apăsat butonul MaskROM, dacă placa îl are.", "Leagă portul USB-C sau OTG la telefon și alimentează placa, apoi dă drumul butonului.", "La plăcile cu două porturi USB-C, unul poate fi numai pentru curent.")
            BoardWay.BOOTSEL -> listOf("Ține apăsat butonul BOOTSEL.", "Leagă placa la telefon cu un cablu de date.", "Dă drumul butonului. Telefonul poate anunța un disc nou; este normal.")
            BoardWay.ESP -> if (m.port.isEmpty()) listOf("Leagă placa la telefon cu un cablu de date.", "Apasă „Citește placa ESP” când apare mai jos.", "Dacă nu răspunde: ține apăsat BOOT, apasă scurt RESET, dă drumul la BOOT și repetă.") else listOf("Leagă un adaptor USB-serial de 3,3 V: TX la RX, RX la TX și masa. Semnalele de 5 V pot strica placa.", "Alimentează placa la tensiunea cerută de ea, dintr-o sursă care poate da cel puțin 500 mA.", "Pune GPIO0 la masă și repornește placa, apoi apasă „Citește placa ESP”.")
            BoardWay.OTHER -> listOf("Leagă placa la telefon cu un cablu de date.", "La nRF52 și multe plăci Arduino, apasă RESET de două ori repede pentru modul de programare.", "La STM32, pune BOOT0 pe 1 și repornește placa.")
            BoardWay.CARD -> listOf("Acest model nu se poate verifica prin USB fără card.", "Măsoară tensiunile, apoi pornește placa cu un card pregătit din nou.")
        }
    }
    fun nothing(m: BoardModel) = when (m.way) { BoardWay.CARD -> ""; BoardWay.PREPARED -> "Dacă nu apare, nu trage nicio concluzie: modul USB poate fi neactivat."; else -> "Dacă nu apare nimic, placa nu este sigur defectă. Încearcă alt cablu, alt adaptor OTG și un calculator, apoi proba cu multimetrul." }

    fun seen(vid: Int, pid: Int, product: String = ""): BoardSeen? = when {
        vid == PI && pid in broadcom -> broadcom.getValue(pid).let { (chip, what) -> BoardSeen("Procesorul răspunde", "Broadcom $chip", "Așteaptă programul de pornire prin USB. Poate fi $what.", kind = BoardFamily.RASPBERRY) }
        vid == AW && pid == 0xefe8 -> BoardSeen("Procesorul răspunde", "Allwinner", "Este în modul FEL, pentru pornire prin USB.", kind = BoardFamily.ORANGE)
        vid == RK && pid in rockchip -> BoardSeen("Procesorul răspunde", rockchip.getValue(pid), "Este în modul de încărcare prin USB.", kind = BoardFamily.ORANGE)
        vid == 0x1b8e && pid == 0xc003 -> BoardSeen("Procesorul răspunde", "Amlogic", "Este în modul de pornire prin USB.", kind = BoardFamily.OTHER)
        vid == 0x2e8a && (pid == 0x0003 || pid == 0x000f) -> BoardSeen("Procesorul răspunde", if (pid == 3) "RP2040" else "RP2350", "Este în modul BOOTSEL și poate primi un program.", kind = BoardFamily.PICO)
        vid == 0x2e8a && pid in setOf(0x0005, 0x0009, 0x000a, 0x000b) -> BoardSeen("Placa rulează un program", "RP2040 sau RP2350", "Programul de pe ea pornește și deschide un port serial.", kind = BoardFamily.PICO)
        vid == 0x303a -> BoardSeen("Cipul răspunde prin USB", "Espressif", "USB-ul este chiar în cipul ESP.", kind = BoardFamily.ESP, esp = true)
        vid == 0x0483 && pid == 0xdf11 -> BoardSeen("Procesorul răspunde", "STM32", "Este în modul de programare DFU.", kind = BoardFamily.OTHER)
        vid == 0x2341 || vid == 0x2a03 -> BoardSeen("Placa răspunde prin USB", "Arduino", "La modelele cu cip USB separat, acesta poate răspunde chiar dacă procesorul principal este defect.", kind = BoardFamily.OTHER)
        vid == 0x1d6b && pid == 0x0104 || vid == 0x0525 && pid in setOf(0xa4a2, 0xa4a7) -> BoardSeen("Placa a pornit Linux", "", "Se prezintă ca dispozitiv USB din sistemul pornit de pe card sau din memorie.", kind = BoardFamily.OTHER)
        nrf(vid, pid) -> if (pid == 0x0029 || pid == 0x002a) BoardSeen("Placa este în modul de programare", heltec(vid, pid, product), "Programul de pornire răspunde și poate primi un firmware.", kind = BoardFamily.OTHER) else BoardSeen("Placa rulează un program", heltec(vid, pid, product), "Programul de pe ea pornește și răspunde prin USB.", kind = BoardFamily.OTHER)
        vid in setOf(0x10c4, 0x1a86, 0x0403) -> BoardSeen("Adaptorul USB-serial răspunde", UsbIdentify.maker(vid), "Este doar cipul de legătură. Citește placa pentru a vedea dacă și procesorul răspunde.", false, BoardFamily.ESP, true)
        else -> null
    }
    /** Codes from the MeshCore and Meshtastic board files. Adafruit's own nRF52840 boards share most of them, so only the product text or a code of its own names the T114. */
    private fun nrf(vid: Int, pid: Int) = vid == 0x239a && pid in setOf(0x0029, 0x002a, 0x8029, 0x802a, 0x4405) || vid == 0x2886 && pid == 0x1667
    private fun heltec(vid: Int, pid: Int, product: String) = if (pid == 0x4405 || vid == 0x2886 || "n5262" in product.lowercase()) "nRF52840, Heltec T114" else "nRF52840"
    /** The family and model to open for a device that answered; null when the code says nothing about a board. */
    fun pick(vid: Int, pid: Int, product: String): Pair<BoardFamily, Int>? { val s = seen(vid, pid, product) ?: return null; val l = models(s.kind)
        return s.kind to if (nrf(vid, pid)) l.indexOfFirst { it.chip == "nRF52840" } else if (vid == 0x2341 || vid == 0x2a03 || vid == 0x0483) l.indexOfFirst { "Arduino" in it.name }.coerceAtLeast(0) else l.indexOfFirst { pid in it.ids }.coerceAtLeast(0) }
    /** What to try when the phone sees no board; [others] are the names of the devices it does see. */
    fun missing(others: List<String>): List<String> = listOf(if (others.isEmpty()) "Telefonul nu vede nimic pe USB." else "Telefonul vede numai: ${others.joinToString()}. Nu este o placă.",
        "Aplicația poate recunoaște numai ce anunță Android. Încearcă un cablu sigur de date, apoi leagă placa direct la telefon, fără hub.",
        "La Heltec T114 și alte plăci nRF52840, apasă RESET de două ori repede: placa intră în modul de programare și ar trebui să apară.")
    /** Compares the chip that answered with the chosen model; null when nothing can be said. */
    fun matches(m: BoardModel, vid: Int, pid: Int, soc: Int?): Boolean? { val got = if (vid == AW) soc else if (vid == PI || vid == RK || vid == 0x2e8a) pid else null; return if (got == null || m.ids.isEmpty()) null else got in m.ids }

    /** Long and short flashes from the Raspberry Pi documentation. */
    private val leds = mapOf((0 to 3) to ("Pornirea a eșuat, cauză generală" to false), (0 to 4) to ("Lipsește fișierul start*.elf: scrie din nou cardul" to false), (0 to 7) to ("Lipsește nucleul sistemului (kernel): scrie din nou cardul" to false), (0 to 8) to ("Memoria RAM nu funcționează" to true), (0 to 9) to ("Memoria RAM este prea mică pentru acest sistem" to false), (0 to 10) to ("Sistemul este oprit (HALT)" to false),
        (1 to 2) to ("Curent prea mare la cardul SD: scoate cardul și verifică mufa" to true), (2 to 1) to ("Partiția de pornire nu este FAT: scrie din nou cardul" to false), (2 to 2) to ("Nu poate citi partiția: încearcă alt card" to false), (2 to 3) to ("Partiția extinsă nu este FAT" to false), (2 to 4) to ("Semnătura fișierului nu se potrivește (Pi 4 și 5)" to false),
        (3 to 1) to ("Eroare la memoria SPI EEPROM (Pi 4 și 5)" to true), (3 to 2) to ("Memoria SPI EEPROM este protejată la scriere (Pi 4 și 5)" to false), (3 to 3) to ("Eroare I2C (Pi 4 și 5)" to true), (3 to 4) to ("Configurație secure boot greșită" to false),
        (4 to 3) to ("Cipul RP1 nu este găsit" to true), (4 to 4) to ("Placa nu este suportată de acest sistem: folosește o versiune mai nouă" to false), (4 to 5) to ("Eroare gravă de firmware" to false), (4 to 6) to ("Defect de alimentare, tip A" to true), (4 to 7) to ("Defect de alimentare, tip B" to true))
    fun led(long: Int, short: Int): Finding? = leds[long to short]?.let { (t, hard) -> Finding(if (hard) Level.BAD else Level.CHECK, t, if (hard) "Indică o problemă a plăcii sau a alimentării. Repetă cu alt alimentator și fără nimic conectat." else "De obicei ține de card sau de sistem, nu de placă.") }
    val ledCodes get() = leds.keys.sortedWith(compareBy({ it.first }, { it.second }))
    val meter = listOf("Scoate placa din alimentare și caută urme de ars, componente lipsă sau mufe rupte." , "Alimentează placa. Un cip care se încinge în câteva secunde arată un scurtcircuit: oprește imediat.", "Tensiune continuă, sonda neagră pe pinul 6 (masă). Pinul 2: între 4,75 și 5,25 V.", "Pinul 1: aproximativ 3,3 V. Dacă ai 5 V, dar lipsesc cei 3,3 V, sursa internă a plăcii este defectă sau există un scurtcircuit.")
    const val METER_CARE = "Pinii 1 (3,3 V) și 2 (5 V) sunt alăturați. Dacă îi atingi între ei, placa se poate strica definitiv."
}
