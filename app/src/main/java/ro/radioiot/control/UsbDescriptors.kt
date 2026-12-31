package ro.radioiot.control

import java.util.Locale

/** Plain reading of USB descriptors (USB 2.0 chapter 9, USB 3.2 chapter 9). Nothing here talks to a device. */
class UsbDescriptors private constructor(val bcdUsb: Int, val bcdDevice: Int, val vid: Int, val pid: Int, val deviceClass: Int, val configs: List<Config>) {
    data class Endpoint(val address: Int, val type: Int, val packet: Int, val burst: Int, val interval: Int) { val input get() = address and 0x80 != 0 }
    data class Iface(val number: Int, val alternate: Int, val cls: Int, val sub: Int, val proto: Int, val endpoints: List<Endpoint>, val audio: List<Audio>)
    data class Audio(val channels: Int, val bits: Int, val rates: List<Int>, val range: Boolean)
    data class Config(val value: Int, val selfPowered: Boolean, val wakeup: Boolean, val rawPower: Int, val ifaces: List<Iface>)
    enum class Speed(val text: String, val mbps: Double) { UNKNOWN("necunoscută", 0.0), LOW("Low Speed, 1,5 Mbit/s", 1.5), FULL("Full Speed, 12 Mbit/s", 12.0), HIGH("High Speed, 480 Mbit/s", 480.0), SUPER("SuperSpeed, cel puțin 5 Gbit/s", 5000.0) }

    private val all get() = configs.flatMap { it.ifaces }
    /** Bulk packet sizes are fixed for each speed, so they tell at what speed the device runs now. */
    val speed: Speed by lazy { val e = all.flatMap { it.endpoints }; val bulk = e.filter { it.type == 2 }.map { it.packet }
        when { bcdUsb >= 0x0300 || bulk.any { it == 1024 } -> Speed.SUPER; bulk.any { it == 512 } -> Speed.HIGH; bulk.any { it in 8..64 } -> Speed.FULL
            e.any { (it.type == 1 || it.type == 3) && (it.packet and 0x7ff) > (if (it.type == 1) 1023 else 64) || it.packet shr 11 and 3 > 0 } -> Speed.HIGH; else -> Speed.UNKNOWN } }
    val milliamps get() = configs.firstOrNull()?.let { it.rawPower * if (speed == Speed.SUPER) 8 else 2 }
    val usbVersion get() = version(bcdUsb)

    companion object {
        fun version(b: Int) = "${b shr 8}.${b shr 4 and 15}" + if (b and 15 != 0) "${b and 15}" else ""
        private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 255
        private fun u16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
        private fun u24(b: ByteArray, i: Int) = u16(b, i) or (u8(b, i + 2) shl 16)
        /** Returns null when the bytes do not begin with a device descriptor. A damaged tail is ignored, not guessed. */
        fun parse(b: ByteArray?): UsbDescriptors? {
            if (b == null || b.size < 18 || u8(b, 0) != 18 || u8(b, 1) != 1) return null
            class I(val n: Int, val alt: Int, val c: Int, val s: Int, val p: Int) { val e = ArrayList<Endpoint>(); val a = ArrayList<Audio>(); var channels = 0; var bits = 0 }
            class C(val v: Int, val attr: Int, val power: Int) { val i = ArrayList<I>() }
            val configs = ArrayList<C>(); var at = 18
            while (at + 2 <= b.size) { val n = u8(b, at); if (n < 2 || at + n > b.size) break; val c = configs.lastOrNull(); val f = c?.i?.lastOrNull()
                when (u8(b, at + 1)) {
                    2 -> if (n >= 9) configs += C(u8(b, at + 5), u8(b, at + 7), u8(b, at + 8))
                    4 -> if (n >= 9) c?.i?.add(I(u8(b, at + 2), u8(b, at + 3), u8(b, at + 5), u8(b, at + 6), u8(b, at + 7)))
                    5 -> if (n >= 7) f?.e?.add(Endpoint(u8(b, at + 2), u8(b, at + 3) and 3, u16(b, at + 4), 1, u8(b, at + 6)))
                    0x30 -> if (n >= 6) f?.e?.let { l -> l.lastOrNull()?.let { l[l.size - 1] = it.copy(burst = u8(b, at + 2) + 1) } }
                    // Class-specific streaming interface, audio class 1: format type I.
                    0x24 -> if (f != null && f.c == 1 && f.s == 2 && f.p == 0 && n >= 8 && u8(b, at + 2) == 2 && u8(b, at + 3) == 1) { val k = u8(b, at + 7)
                        val rates = (0 until if (k == 0) 2 else k).mapNotNull { r -> (at + 8 + 3 * r).takeIf { it + 3 <= at + n }?.let { u24(b, it) } }
                        f.a += Audio(u8(b, at + 4), u8(b, at + 6), rates, k == 0) } }
                at += n }
            return UsbDescriptors(u16(b, 2), u16(b, 12), u16(b, 8), u16(b, 10), u8(b, 4), configs.map { c -> Config(c.v, c.attr and 0x40 != 0, c.attr and 0x20 != 0, c.power, c.i.map { Iface(it.n, it.alt, it.c, it.s, it.p, it.e, it.a) }) }) }

        /** Highest speed announced in the BOS descriptor, or null when it says nothing. */
        fun bosBest(b: ByteArray?): Double? { if (b == null || b.size < 5 || u8(b, 1) != 15) return null; var at = u8(b, 0); var best = 0.0
            while (at + 3 <= b.size) { val n = u8(b, at); if (n < 3 || at + n > b.size) break
                if (u8(b, at + 1) == 16) when (u8(b, at + 2)) {
                    3 -> if (n >= 10 && u16(b, at + 4) and 8 != 0) best = maxOf(best, 5000.0)
                    10 -> if (n >= 16) { val count = (u8(b, at + 4) and 31) + 1; for (i in 0 until count) { val p = at + 12 + 4 * i; if (p + 4 > at + n) break; val a = u16(b, p); val unit = when (a shr 4 and 3) { 3 -> 1000.0; 2 -> 1.0; else -> 0.0 }; best = maxOf(best, u16(b, p + 2) * unit) } } }
                at += n }
            return best.takeIf { it > 0 } }

        fun className(c: Int, s: Int = -1, p: Int = -1) = when (c) {
            0 -> "definită pe interfețe"; 1 -> when (s) { 1 -> "Audio: comenzi"; 2 -> "Audio: sunet"; 3 -> "Audio: MIDI"; else -> "Audio" }; 2 -> if (s == 2) "Port serial (CDC ACM): comenzi" else "Comunicații (CDC)"
            3 -> when { s == 1 && p == 1 -> "Tastatură"; s == 1 && p == 2 -> "Mouse"; else -> "HID: butoane sau comenzi" }; 5 -> "Fizică"; 6 -> "Aparat foto (PTP)"; 7 -> "Imprimantă"
            8 -> when (p) { 0x50 -> "Stocare (Bulk-Only)"; 0x62 -> "Stocare rapidă (UAS)"; else -> "Stocare" }; 9 -> "Hub"; 0x0a -> "Port serial: date"; 0x0b -> "Cititor smart card"; 0x0e -> "Video"; 0x11 -> "Billboard (USB-C)"
            0xdc -> "Diagnostic"; 0xe0 -> if (s == 1 && p == 1) "Bluetooth" else "Fără fir"; 0xef -> "Diverse"; 0xfe -> if (s == 1) "Programare firmware (DFU)" else "Specifică aplicației"; 0xff -> "Proprie producătorului"; else -> "Clasa %02X".format(Locale.ROOT, c) }
        fun transfer(t: Int) = when (t) { 0 -> "comenzi"; 1 -> "flux continuu"; 2 -> "date în bloc"; else -> "întreruperi" }
    }
}

/** How sure the name is. A shared bridge chip never identifies the product around it. */
enum class Sure(val text: String) { CONFIRMED("Confirmat de codul USB al produsului"), LIKELY("Probabil, după numele declarat"), GUESS("Presupus, doar după cip sau clasă") }
data class UsbIdentity(val name: String, val role: String, val chip: String, val sure: Sure, val page: String = "", val note: String = "")

object UsbIdentify {
    private class K(val vid: Int, val pid: Int, val name: String, val role: String, val page: String, val sure: Sure = Sure.GUESS, val note: String = "")
    private const val CABLE = "Cablul sau cipul poate fi în multe produse. Nu spune ce stație este la celălalt capăt."
    private val known = listOf(
        K(0x10c4, 0xea60, "Silicon Labs CP2102/CP2104", "Adaptor serial", "USB Serial", note = CABLE), K(0x10c4, 0xea70, "Silicon Labs CP2105 (două porturi)", "Adaptor serial dublu", "Radio Manager", note = "Se găsește și în stațiile Yaesu cu USB: un port pentru comenzi, altul pentru PTT."),
        K(0x10c4, 0xea71, "Silicon Labs CP2108 (patru porturi)", "Adaptor serial", "USB Serial", note = CABLE), K(0x0403, 0x6001, "FTDI FT232R", "Adaptor serial", "USB Serial", note = CABLE), K(0x0403, 0x6010, "FTDI FT2232", "Adaptor serial dublu", "USB Serial", note = CABLE),
        K(0x0403, 0x6011, "FTDI FT4232", "Adaptor serial cu patru porturi", "USB Serial", note = CABLE), K(0x0403, 0x6014, "FTDI FT232H", "Adaptor serial rapid", "USB Serial", note = CABLE), K(0x0403, 0x6015, "FTDI FT-X (FT230X, FT231X)", "Adaptor serial", "USB Serial", note = CABLE),
        K(0x1a86, 0x7523, "WCH CH340", "Adaptor serial", "USB Serial", note = CABLE), K(0x1a86, 0x5523, "WCH CH341", "Adaptor serial", "USB Serial", note = CABLE), K(0x1a86, 0x55d4, "WCH CH9102", "Adaptor serial", "USB Serial", note = CABLE),
        K(0x067b, 0x2303, "Prolific PL2303", "Adaptor serial", "", note = "$CABLE Aplicația nu are driver pentru el."),
        K(0x303a, 0x1001, "Espressif ESP32 cu USB integrat", "Placă de dezvoltare", "Firmware"), K(0x2e8a, 0x0003, "Raspberry Pi RP2040, mod programare", "Placă de dezvoltare", "Firmware", Sure.CONFIRMED),
        K(0x2e8a, 0x000f, "Raspberry Pi RP2350, mod programare", "Placă de dezvoltare", "", Sure.CONFIRMED), K(0x1f3a, 0xefe8, "Placă cu procesor Allwinner, mod FEL", "Placă care așteaptă pornirea prin USB", "", Sure.CONFIRMED),
        K(0x0a5c, 0x2763, "Raspberry Pi Zero, Zero W, 1 sau CM1, fără card", "Placă care așteaptă pornirea prin USB", "", Sure.CONFIRMED), K(0x0a5c, 0x2764, "Raspberry Pi Zero 2 W, 3A+ sau CM3, fără card", "Placă care așteaptă pornirea prin USB", "", Sure.CONFIRMED),
        K(0x0a5c, 0x2711, "Raspberry Pi 4, 400 sau CM4, mod USB", "Placă care așteaptă pornirea prin USB", "", Sure.CONFIRMED), K(0x0a5c, 0x2712, "Raspberry Pi 5, 500 sau CM5, mod USB", "Placă care așteaptă pornirea prin USB", "", Sure.CONFIRMED),
        K(0x05e3, 0x0764, "Cititor de carduri Genesys", "Cititor de carduri SD / microSD", "stocare", Sure.LIKELY, "Multe hub-uri USB-C au un astfel de cititor. Apare ca „USB Storage” și fără card în el."),
        K(0x239a, 0x4405, "Heltec T114", "Nod mesh", "Mesh", Sure.LIKELY), K(0x2886, 0x1667, "Heltec T114", "Nod mesh", "Mesh", Sure.LIKELY),
        K(0x0483, 0xdf11, "STM32, mod programare (DFU)", "Placă în mod programare", "Firmware", Sure.CONFIRMED), K(0x0483, 0x5740, "STM32, port serial virtual", "Aparat cu port serial", "Instrumente RF", note = "NanoVNA, tinySA și multe alte aparate folosesc același cod."))
    private val makers = mapOf(0x0bda to "Realtek", 0x152d to "JMicron", 0x174c to "ASMedia", 0x0781 to "SanDisk", 0x0951 to "Kingston", 0x04e8 to "Samsung", 0x058f to "Alcor", 0x05e3 to "Genesys Logic", 0x090c to "Silicon Motion", 0x13fe to "Phison", 0x0930 to "Toshiba", 0x1058 to "Western Digital", 0x0bc2 to "Seagate", 0x04c5 to "Fujitsu", 0x0d8c to "C-Media", 0x1f3a to "Allwinner", 0x2207 to "Rockchip", 0x1b8e to "Amlogic", 0x0a5c to "Broadcom", 0x2341 to "Arduino", 0x239a to "Adafruit", 0x2e8a to "Raspberry Pi", 0x303a to "Espressif", 0x0483 to "STMicroelectronics", 0x1546 to "u-blox", 0x10c4 to "Silicon Labs", 0x0403 to "FTDI", 0x1a86 to "WCH", 0x067b to "Prolific", 0x04d8 to "Microchip", 0x2109 to "VIA Labs")
    fun maker(vid: Int) = makers[vid].orEmpty()
    /** [classes] are the interface classes as class, subclass, protocol. */
    fun of(vid: Int, pid: Int, maker: String, product: String, classes: List<Triple<Int, Int, Int>>): UsbIdentity {
        val own = listOf(maker.trim(), product.trim()).filter { it.isNotEmpty() }.let { if (it.size == 2 && it[1].startsWith(it[0], true)) it[1] else it.joinToString(" ") }; val chip = maker(vid)
        SdrCatalog.find(vid, pid, product)?.let { return UsbIdentity(it.name, "Receptor SDR", chip, Sure.CONFIRMED, "Diagnostic SDR", it.about) }
        if (vid == 0x1d50 && pid == 0x6018) return UsbIdentity("PortaPack sau aparat înrudit", "SDR în modul propriu", chip, Sure.GUESS, "Diagnostic SDR", "Alege „HackRF” în meniul lui ca să poată fi folosit de aplicație.")
        val s = own.lowercase(Locale.ROOT)
        when { "nanovna" in s || "tinysa" in s -> return UsbIdentity(own, "Instrument RF", chip, Sure.LIKELY, "Instrumente RF")
            "digirig" in s -> return UsbIdentity(own, "Interfață pentru stație", chip, Sure.LIKELY, "Radio Manager")
            listOf("meshtastic", "meshcore", "heltec", "ht-n5262", "rak4631", "t-echo", "t-beam", "lilygo").any { it in s } -> return UsbIdentity(own, "Nod mesh", chip, Sure.LIKELY, "Mesh")
            listOf("yaesu", "icom", "kenwood", "xiegu", "elecraft").any { it in s } -> return UsbIdentity(own, "Stație radio sau interfața ei", chip, Sure.LIKELY, "Radio Manager") }
        known.firstOrNull { it.vid == vid && it.pid == pid }?.let { return UsbIdentity(if (own.isNotEmpty()) own else it.name, it.role, it.name, it.sure, it.page, it.note) }
        fun has(c: Int): Boolean { return classes.any { it.first == c } }; val named = if (own.isNotEmpty()) own else ""
        val (role, page) = when { has(8) -> "Stocare: stick, card sau disc" to "stocare"; has(1) && has(3) -> "Placă de sunet cu butoane" to "Receptoare / Decodoare"; has(1) -> "Placă de sunet" to "Receptoare / Decodoare"
            has(0x0a) || has(2) -> "Aparat cu port serial" to "USB Serial"; has(0x0e) -> "Cameră video" to ""; has(6) -> "Telefon sau aparat foto" to ""; has(7) -> "Imprimantă" to ""; has(0xe0) -> "Adaptor fără fir" to ""; has(0xfe) -> "Aparat în mod programare" to "Firmware"; has(3) -> "Dispozitiv cu butoane" to ""; else -> "Rol necunoscut" to "" }
        return UsbIdentity(named.ifEmpty { role }, role, chip, if (named.isNotEmpty()) Sure.LIKELY else Sure.GUESS, page) }
}

/** Findings drawn only from what the device declares and what was measured. */
object UsbAdvice {
    fun findings(d: UsbDescriptors?, bos: Double?, storageUas: Boolean = false): List<Finding> { if (d == null) return listOf(Finding(Level.CHECK, "Descriptorii nu au putut fi citiți", "Lista de mai sus vine doar de la Android."))
        val f = ArrayList<Finding>(); val ma = d.milliamps ?: 0; val self = d.configs.firstOrNull()?.selfPowered == true
        if (bos != null && bos >= 5000 && d.speed != UsbDescriptors.Speed.SUPER) f += Finding(Level.CHECK, "Merge mai încet decât poate", "Aparatul știe USB 3, dar acum este legat la ${d.speed.text}. Cauze obișnuite: cablu sau adaptor doar de USB 2, hub USB 2 ori un port USB 2 la telefon.")
        else if (d.speed != UsbDescriptors.Speed.UNKNOWN) f += Finding(Level.GOOD, "Viteza legăturii: ${d.speed.text}", if (bos == null && d.speed != UsbDescriptors.Speed.SUPER) "Aparatul nu anunță o viteză mai mare." else "Este viteza potrivită pentru acest aparat, după ce declară.")
        if (ma > 0) f += when { self -> Finding(Level.INFO, "Are alimentare proprie", "Cere de la telefon cel mult $ma mA."); ma >= 500 -> Finding(Level.CHECK, "Cere până la $ma mA", "Unele telefoane nu dau atât. Dacă aparatul se deconectează sau nu pornește, folosește un hub cu alimentare."); else -> Finding(Level.GOOD, "Cere până la $ma mA", "Este valoarea declarată, nu una măsurată. De regulă telefonul o poate da.") }
        if (storageUas) f += Finding(Level.INFO, "Știe și modul rapid UAS", "Aplicația folosește modul Bulk-Only, mai lent. Viteza măsurată aici poate fi sub cea reală.")
        return f }
}

/** Result of many small reads over the control channel. Times in microseconds. */
class LinkStats { private val times = ArrayList<Int>(); var failed = 0; private set; var drops = 0
    fun add(us: Int?) { if (us == null) failed++ else if (times.size < 200_000) times += us }
    val ok get() = times.size; val total get() = ok + failed
    private fun at(p: Double) = times.sorted().let { if (it.isEmpty()) 0 else it[((it.size - 1) * p).toInt()] }
    val median get() = at(.5); val slow get() = at(.99); val worst get() = times.maxOrNull() ?: 0
    val level get() = when { total == 0 -> Level.INFO; drops > 0 || failed > total / 100 -> Level.BAD; failed > 0 -> Level.CHECK; else -> Level.GOOD }
    fun title() = when (level) { Level.INFO -> "Netestat"; Level.BAD -> "Legătură instabilă"; Level.CHECK -> "Erori rare"; else -> "Legătură stabilă" }
    fun text() = "$ok citiri bune, $failed eșuate, $drops deconectări • răspuns obișnuit ${ms(median)} ms, 99% sub ${ms(slow)} ms, cel mai lent ${ms(worst)} ms"
    private fun ms(us: Int) = String.format(Locale.ROOT, "%.2f", us / 1000.0).replace('.', ',')
}

/** Guesses the speed of a serial line from what arrives at each candidate speed. */
object SerialGuess { data class Heard(val baud: Int, val bytes: Int, val readable: Int, val sample: String) { val share get() = if (bytes == 0) 0.0 else readable.toDouble() / bytes }
    fun heard(baud: Int, b: ByteArray) = Heard(baud, b.size, b.count { it in 32..126 || it.toInt() == 9 || it.toInt() == 10 || it.toInt() == 13 }, String(b.take(160).map { if (it in 32..126) it.toInt().toChar() else '·' }.toCharArray()))
    fun best(l: List<Heard>) = l.filter { it.bytes >= 16 && it.share >= .9 }.maxByOrNull { it.share * 1000 + minOf(it.bytes, 900) / 1000.0 }
}
