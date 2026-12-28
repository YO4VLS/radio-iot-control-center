package ro.radioiot.control

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Asks an Allwinner processor in FEL mode only for its version. Nothing is written or started on it. */
object FelProbe {
    fun request(read: Boolean, length: Int): ByteArray = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN).put("AWUC".toByteArray()).putInt(0).putInt(length).putInt(0x0c000000).putShort(if (read) 0x11 else 0x12).putInt(length).array()
    /** Returns the 16-bit chip code. [read] must return exactly the requested number of bytes. */
    fun soc(write: (ByteArray) -> Unit, read: (Int) -> ByteArray): Int {
        fun part(n: Int) = read(n).also { check(it.size == n) { "Răspuns incomplet" } }
        fun done() { check(String(part(13), 0, 4, Charsets.US_ASCII) == "AWUS") { "Răspuns neașteptat" } }
        fun take(n: Int): ByteArray { write(request(true, n)); return part(n).also { done() } }
        val ask = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array(); write(request(false, ask.size)); write(ask); done()
        val v = take(32); take(8); check(String(v, 0, 8, Charsets.US_ASCII) == "AWUSBFEX") { "Răspuns neașteptat" }
        return (ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN).getInt(8) ushr 8) and 0xffff
    }
}

data class EspInfo(val chip: String, val secureBoot: Boolean, val locked: Boolean, val encrypted: Boolean, val flashId: Int?, val boot: Int?, val table: Int?) {
    val flashBytes: Long? get() = flashId?.let { (it ushr 16) and 0xff }?.let { if (it in 0x12..0x1c) 1L shl it else if (it in 0x32..0x3a) 1L shl (it - 0x20) else null }
    fun findings(): List<Finding> = buildList {
        add(Finding(Level.GOOD, "Procesorul răspunde: $chip", "Programul fix din cip a pornit și înțelege comenzile."))
        if (locked) add(Finding(Level.INFO, "Placa este protejată", "Modul de descărcare securizat nu lasă citirea memoriei. Nu este un defect."))
        else if (flashId == null) add(Finding(Level.CHECK, "Memoria nu a putut fi întrebată", "Repetă testul cu alt cablu."))
        else if (flashId == 0 || flashId == 0xffffff) add(Finding(Level.BAD, "Memoria flash nu răspunde", "Fără ea placa nu poate porni programe. Poate fi o lipitură ruptă, un cip defect sau, la unele module, memoria chiar lipsește."))
        else { add(Finding(Level.GOOD, "Memoria flash răspunde" + (flashBytes?.let { ": ${it shr 20} MB" }?.takeIf { flashBytes!! >= 1L shl 20 } ?: ""), "Producător și model: 0x%06X. Mărimea este cea declarată de cip.".format(java.lang.Integer.reverseBytes(flashId) ushr 8)))
            if (encrypted) add(Finding(Level.INFO, "Memoria este criptată", "Conținutul nu poate fi verificat de aici."))
            else if (boot == -1) add(Finding(Level.INFO, "Nu este niciun program la început", "Memoria este goală în locul de pornire. Placa poate fi bună; scrie-i un program."))
            else if (boot != null && boot and 0xff == 0xe9) add(Finding(Level.GOOD, "Există un program de pornire", if (table != null && table and 0xffff == 0x50aa) "Am găsit și tabela de partiții." else ""))
            else if (boot != null) add(Finding(Level.CHECK, "Începutul programului nu este recunoscut", "Placa poate fi bună, dar programul trebuie scris din nou.")) }
        if (secureBoot) add(Finding(Level.INFO, "Secure Boot este pornit", "Acceptă numai programe semnate de proprietarul cheii."))
    }
}

/** Reads an ESP chip through its fixed ROM loader: chip, protection, flash identity and two words of flash. Never erases or writes flash. */
class EspCheck(private val read: (Int) -> ByteArray, private val write: (ByteArray) -> Unit) {
    private class Regs(val base: Long, val old: Boolean, val w0: Int, val boot: Int, val msb: Boolean = false, val esp8266: Boolean = false)
    private class Reply(val value: Int, val data: ByteArray)
    private val frames = java.util.ArrayDeque<ByteArray>(); private val parser = KissDecoder { c, b -> frames.add(byteArrayOf(c.toByte()) + b) }
    private fun words(vararg x: Int) = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { x.forEach { putInt(it) } }.array()
    private fun ask(op: Int, data: ByteArray, wait: Int): Reply? {
        frames.clear(); val h = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put(0).put(op.toByte()).putShort(data.size.toShort()).putInt(0).array(); write(KissDecoder.encode(h.copyOfRange(1, 8) + data, 0)); val end = System.nanoTime() + wait * 1_000_000L
        while (System.nanoTime() < end) { if (Thread.currentThread().isInterrupted) error("Oprit"); val r = frames.pollFirst(); if (r == null) { parser.feed(read(50)); continue }
            if (r.size < 10 || r[0].toInt() != 1 || r[1].toInt() and 255 != op) continue
            val n = (r[2].toInt() and 255) or ((r[3].toInt() and 255) shl 8); if (r.size != 8 + n) continue; return Reply(EspImage.u32(r, 4), r.copyOfRange(8, r.size)) }
        return null
    }
    private fun get(a: Long): Int { val r = ask(0x0a, words(a.toInt()), 1500) ?: error("Placa nu mai răspunde"); check(r.data[0].toInt() == 0) { "Citire refuzată" }; return r.value }
    private fun set(a: Long, v: Int) { val r = ask(0x09, words(a.toInt(), v, -1, 0), 1500) ?: error("Placa nu mai răspunde"); check(r.data[0].toInt() == 0) { "Comandă refuzată" } }
    fun sync(tries: Int = 6): Boolean { repeat(tries) { if (ask(8, byteArrayOf(7, 7, 0x12, 0x20) + ByteArray(32) { 0x55 }, 400) != null) { val end = System.nanoTime() + 150_000_000L; while (System.nanoTime() < end) parser.feed(read(30)); frames.clear(); return true } }; return false }

    fun info(): EspInfo {
        var id = -1; var flags = 0; var crypt = 0
        ask(0x14, ByteArray(0), 800)?.data?.let { d -> val body = if (d.size in 20..24) 20 else if (d.size in 12..16) 12 else 0; if (body > 0 && d.size > body && d[body].toInt() == 0) { flags = EspImage.u32(d, 0); crypt = d[4].toInt() and 255; if (body == 20) id = EspImage.u32(d, 12) } }
        val locked = flags and 4 != 0; if (id < 0) { sync(2); val magic = runCatching { get(0x40001000) }.getOrNull(); id = when (magic) { 0x00F01D83 -> 0; 0x000007C6 -> 2; 0xFFF0C101.toInt() -> 8266; else -> -1 } }
        val name = names[id] ?: return EspInfo("cip Espressif necunoscut", flags and 1 != 0, locked, crypt.countOneBits() % 2 == 1, null, null, null)
        val r = regs(id); var flash: Int? = null; var boot: Int? = null; var table: Int? = null
        if (!locked) runCatching {
            // Same preparation as the official tool; a zero length erases nothing.
            val ready = if (r.esp8266) ask(2, words(0, 0, 1024, 0), 3000) else ask(0x0d, words(0, 0), 3000); check(ready != null && ready.data[0].toInt() == 0)
            flash = spi(r, 0x9f, null, 24); if (flash != 0 && flash != 0xffffff) { boot = spi(r, 3, r.boot, 32); if (!r.esp8266) table = spi(r, 3, 0x8000, 32) }
        }
        return EspInfo(name, flags and 1 != 0, locked, crypt.countOneBits() % 2 == 1, flash, boot, table)
    }
    /** One read command sent to the flash chip through the SPI registers. Only 0x9F (identity) and 0x03 (read) are used. */
    private fun spi(r: Regs, cmd: Int, addr: Int?, bits: Int): Int {
        require(cmd == 0x9f || cmd == 3); val o = if (r.old) 4 else 0; val usr = r.base + 0x18 + o; val usr1 = usr + 4; val usr2 = usr + 8; val was = get(usr); val was2 = get(usr2)
        val len = if (addr == null) 0 else 23 shl 26
        if (r.esp8266) set(usr1, ((bits - 1) shl 8) or len) else { set(r.base + 0x28 + o, bits - 1); if (len != 0) set(usr1, len) }
        set(usr, (1 shl 31) or (1 shl 28) or if (addr != null) 1 shl 30 else 0); set(usr2, (7 shl 28) or cmd); if (addr != null) set(r.base + 4, if (r.msb) addr shl 8 else addr)
        set(r.base + r.w0, 0); set(r.base, 1 shl 18); var k = 0; while (get(r.base) and (1 shl 18) != 0) check(++k < 10) { "Memoria nu a terminat" }
        val v = get(r.base + r.w0); set(usr, was); set(usr2, was2); return if (bits < 32) v and ((1 shl bits) - 1) else v
    }
    companion object {
        private val names = mapOf(0 to "ESP32", 2 to "ESP32-S2", 5 to "ESP32-C3", 9 to "ESP32-S3", 12 to "ESP32-C2", 13 to "ESP32-C6", 16 to "ESP32-H2", 18 to "ESP32-P4", 20 to "ESP32-C61", 23 to "ESP32-C5", 8266 to "ESP8266")
        private fun regs(id: Int) = when (id) { 0 -> Regs(0x3FF42000, true, 0x80, 0x1000, true); 8266 -> Regs(0x60000200, true, 0x40, 0, true, true); 2 -> Regs(0x3F402000, false, 0x58, 0x1000); 5, 9, 12 -> Regs(0x60002000, false, 0x58, 0); 18 -> Regs(0x5008D000, false, 0x58, 0x2000); 23 -> Regs(0x60003000, false, 0x58, 0x2000); else -> Regs(0x60003000, false, 0x58, 0) }
        /** Line changes as DTR, RTS and pause in milliseconds. On these boards DTR selects the loader and RTS resets the chip. */
        val enter = listOf(Triple(false, true, 100L), Triple(true, true, 0L), Triple(true, false, 50L), Triple(false, false, 0L))
        val enterOwnUsb = listOf(Triple(false, false, 100L), Triple(true, false, 100L), Triple(true, true, 0L), Triple(false, true, 100L), Triple(false, false, 0L))
        val restart = listOf(Triple(false, true, 100L), Triple(false, false, 0L))
    }
}

/** Plain meaning of the text an ESP prints while starting. */
object EspBoot {
    fun findings(text: String): List<Finding> { val t = text.lowercase(); return buildList {
        fun has(vararg s: String) = s.any { it in t }
        if (has("brownout detector was triggered", "brownout_rst", "rtcwdt_brown_out")) add(Finding(Level.BAD, "Tensiunea cade la pornire", "Folosește alt cablu, un hub alimentat sau altă sursă. Dacă se repetă, stabilizatorul de pe placă poate fi defect."))
        if (has("invalid header: 0xffffffff")) add(Finding(Level.INFO, "Memoria este goală", "Placa pornește, dar nu are program."))
        else if (has("flash read err", "invalid header", "csum err", "checksum failed", "ets_main.c")) add(Finding(Level.CHECK, "Programul nu poate fi citit", "Scrie din nou programul, cu setările potrivite memoriei. Dacă revine, memoria flash poate fi defectă."))
        if (has("guru meditation", "panic", "abort() was called", "stack canary")) add(Finding(Level.CHECK, "Programul se oprește cu eroare", "De obicei este o greșeală în program sau o piesă conectată greșit, nu un cip defect."))
        if (has("psram id read error", "psram chip not found", "quad_psram: psram")) add(Finding(Level.CHECK, "Memoria PSRAM nu răspunde", "Programul cere PSRAM, dar modulul nu o are sau nu merge."))
        val starts = Regex("rst:0x|rst cause:").findAll(t).count(); if (starts >= 3) add(Finding(Level.CHECK, "Repornește mereu", "A pornit de $starts ori în câteva secunde."))
        if (has("waiting for download", "download(")) add(Finding(Level.INFO, "A rămas în modul de programare", "Dă drumul butonului BOOT și apasă RESET."))
        if (isEmpty() && starts > 0) add(Finding(Level.GOOD, "Pornește fără erori vizibile", "Am urmărit numai primele secunde."))
    } }
}
