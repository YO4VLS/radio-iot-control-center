package ro.radioiot.control

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Board check: identification, FEL and ESP questions against simulated chips, LED codes and the remote report. */
object BoardCheckV67Test {
    private var n = 0
    private fun ok(b: Boolean, m: String) { check(b) { m }; n++ }
    private fun le(vararg x: Int) = ByteBuffer.allocate(x.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { x.forEach { putInt(it) } }.array()

    /** A FEL device that accepts only the version question. */
    private class Fel(val soc: Int) { var out = ByteArray(0); var pending = 0; var dir = 0; val asked = ArrayList<Int>()
        fun write(b: ByteArray) { if (b.size == 32) { check(String(b, 0, 4) == "AWUC"); val x = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); pending = x.getInt(8); dir = x.getShort(16).toInt(); check(x.getInt(18) == pending); if (dir == 0x11) out += (if (pending == 32) "AWUSBFEX".toByteArray() + ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putInt((soc shl 8) or 0x5a000000).array() else ByteArray(pending)) + status() }
            else { check(b.size == pending && dir == 0x12); asked += ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt(0); out += status() } }
        private fun status() = "AWUS".toByteArray() + ByteArray(9)
        fun read(k: Int): ByteArray { val r = out.copyOf(minOf(k, out.size)); out = out.copyOfRange(r.size, out.size); return r } }

    /** ROM loader with registers and a flash chip behind the SPI unit. */
    private class Rom(val id: Int, val base: Long, val usr: Int, val w0: Int, val msb: Boolean, val magic: Int, val sec: ByteArray?, val flashId: Int, val flash: (Int) -> Int, val tail: Int = 4) {
        val regs = HashMap<Long, Int>(); val ops = ArrayList<Int>(); val out = ByteArrayOutputStream(); var noise = true
        private val dec = KissDecoder { c, b -> check(c == 0); serve(byteArrayOf(0) + b) }
        fun write(b: ByteArray) = dec.feed(b)
        fun read(t: Int): ByteArray { if (noise) { noise = false; return "rst:0x1 (POWERON),boot:0x3\r\nwaiting for download\r\n".toByteArray() }; val r = out.toByteArray(); out.reset(); return r }
        private fun reply(op: Int, value: Int, d: ByteArray, bad: Boolean = false) { val body = d + ByteArray(tail).also { if (bad) it[0] = 1 }; out.write(KissDecoder.encode(byteArrayOf(op.toByte(), body.size.toByte(), (body.size shr 8).toByte()) + le2(value) + body, 1)) }
        private fun le2(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
        private fun serve(f: ByteArray) { val op = f[1].toInt(); ops += op; val b = ByteBuffer.wrap(f, 8, f.size - 8).slice().order(ByteOrder.LITTLE_ENDIAN); fun addr() = b.getInt(0).toLong() and 0xffffffffL
            when (op) { 8 -> repeat(8) { reply(8, 0, ByteArray(0)) }
                0x14 -> if (sec == null) reply(op, 0, ByteArray(0), true) else reply(op, 0, sec)
                0x0d -> reply(op, 0, ByteArray(0)); 2 -> { check(b.getInt(0) == 0 && b.getInt(4) == 0) { "erase" }; reply(op, 0, ByteArray(0)) }
                0x0a -> reply(op, if (addr() == 0x40001000L) magic else regs[addr()] ?: 0, ByteArray(0))
                9 -> { regs[addr()] = b.getInt(4); if (addr() == base && b.getInt(4) == 1 shl 18) { val cmd = regs[base + usr + 8]!! and 0xffff; val a = regs[base + 4] ?: 0; regs[base + w0] = when (cmd) { 0x9f -> flashId or 0x55000000; 3 -> flash(if (msb) a ushr 8 else a); else -> error("flash command $cmd") }; regs[base] = 0 }; reply(op, 0, ByteArray(0)) }
                else -> error("ROM command $op") } } }
    private fun esp(r: Rom) = EspCheck(r::read, r::write).let { check(it.sync()); it.info() }

    @JvmStatic fun main(args: Array<String>) {
        // Models and codes.
        for (f in BoardFamily.entries) for (m in BoardGuide.models(f)) { ok(BoardGuide.steps(m).isNotEmpty() && BoardGuide.steps(m).all { it.endsWith(".") }, "steps ${m.name}") }
        ok(BoardGuide.models(BoardFamily.ORANGE).map { it.name }.let { it.size == it.toSet().size && it.size > 30 }, "orange")
        val zero = BoardGuide.models(BoardFamily.RASPBERRY).first { it.name.startsWith("Pi Zero /") }; val zero2 = BoardGuide.models(BoardFamily.RASPBERRY).first { "Zero 2" in it.name }
        ok("PWR IN" in BoardGuide.steps(zero).joinToString(), "port"); ok(BoardGuide.matches(zero, 0x0a5c, 0x2763, null) == true && BoardGuide.matches(zero, 0x0a5c, 0x2764, null) == false && BoardGuide.matches(zero2, 0x0a5c, 0x2764, null) == true, "chip match"); ok(BoardGuide.matches(zero, 0x1a86, 0x7523, null) == null, "bridge says nothing")
        val z3 = BoardGuide.models(BoardFamily.ORANGE).first { it.name == "Zero 3" }; ok(BoardGuide.matches(z3, 0x1f3a, 0xefe8, 0x1823) == true && BoardGuide.matches(z3, 0x1f3a, 0xefe8, 0x1680) == false && BoardGuide.matches(z3, 0x1f3a, 0xefe8, null) == null, "allwinner match")
        ok(BoardGuide.seen(0x0a5c, 0x2763)!!.alive && BoardGuide.seen(0x0a5c, 0x21e8) == null, "a Broadcom Bluetooth stick is not a board"); ok(BoardGuide.seen(0x2207, 0x0006) == null, "Android on Rockchip"); ok(!BoardGuide.seen(0x10c4, 0xea60)!!.alive, "bridge is not the processor"); ok(BoardGuide.seen(0x0bda, 0x2838) == null, "receiver")
        ok(UsbIdentify.of(0x1f3a, 0xefe8, "", "", emptyList()).name.contains("Allwinner"), "USB page name")
        ok(BoardGuide.led(0, 8)!!.level == Level.BAD && BoardGuide.led(0, 7)!!.level == Level.CHECK && BoardGuide.led(0, 1) == null && BoardGuide.ledCodes.size == 20, "led")
        // FEL.
        val f = Fel(0x1680); ok(FelProbe.soc(f::write, f::read) == 0x1680 && f.asked == listOf(1), "FEL version only"); ok(BoardGuide.allwinner[0x1680]!!.contains("H3"), "H3"); ok(runCatching { FelProbe.soc({}, { ByteArray(0) }) }.isFailure, "silent FEL")
        // ESP chips.
        val good = { a: Int -> when (a) { 0x1000, 0, 0x2000 -> 0x020003e9; 0x8000 -> 0x010250aa.toInt(); else -> -1 } }
        val s3 = Rom(9, 0x60002000, 0x18, 0x58, false, 9, le(0, 0, 0, 9, 0), 0x1840c8, good); val i3 = esp(s3); ok(i3.chip == "ESP32-S3" && i3.flashBytes == 16L shl 20 && i3.boot!! and 255 == 0xe9 && i3.table!! and 0xffff == 0x50aa, "S3 $i3"); ok(i3.findings().any { "16 MB" in it.title && "0xC84018" in it.detail } && i3.findings().none { it.level == Level.BAD }, "S3 text ${i3.findings()}")
        ok(s3.ops.toSet() - setOf(8, 0x14, 0x0d, 0x0a, 9) == emptySet<Int>(), "no write or erase command ${s3.ops.toSet()}")
        val e = esp(Rom(0, 0x3FF42000, 0x1c, 0x80, true, 0x00F01D83, null, 0x164020, good)); ok(e.chip == "ESP32" && e.flashBytes == 4L shl 20 && e.boot!! and 255 == 0xe9, "ESP32 $e")
        val old = esp(Rom(8266, 0x60000200, 0x1c, 0x40, true, 0xFFF0C101.toInt(), null, 0x1640ef, { -1 }, 2)); ok(old.chip == "ESP8266" && old.boot == -1 && old.table == null && old.findings().any { "niciun program" in it.title }, "ESP8266 $old")
        val s2 = esp(Rom(2, 0x3F402000, 0x18, 0x58, false, 0x7c6, le(0, 0, 0), 0x1640ef, good)); ok(s2.chip == "ESP32-S2" && s2.boot!! and 255 == 0xe9, "S2 $s2")
        val c6 = esp(Rom(13, 0x60003000, 0x18, 0x58, false, 0, le(0, 0, 0, 13, 0), 0xffffff, good)); ok(c6.chip == "ESP32-C6" && c6.findings().any { it.level == Level.BAD }, "no flash")
        val lock = Rom(5, 0x60002000, 0x18, 0x58, false, 0, le(5, 1, 0, 5, 0), 0x1640ef, good); val l = esp(lock); ok(l.locked && l.secureBoot && l.encrypted && l.flashId == null && 0x0a !in lock.ops, "locked $l"); ok(l.findings().none { it.level == Level.BAD || it.level == Level.CHECK }, "protection is no fault")
        ok(!EspCheck({ Thread.sleep(5); ByteArray(0) }, {}).sync(1), "silent chip")
        ok(EspBoot.findings("rst:0x1 (POWERON_RESET)\nBrownout detector was triggered").any { it.level == Level.BAD } && EspBoot.findings("invalid header: 0xffffffff\n").single().level == Level.INFO && EspBoot.findings("rst:0x1 boot:0x13\nhello").single().level == Level.GOOD && EspBoot.findings("").isEmpty(), "boot log")
        ok(EspBoot.findings("rst:0x3 rst:0x3 rst:0x3 Guru Meditation Error").size == 2, "loop")
        // Remote report.
        val text = "@@model\nRaspberry Pi Zero 2 W Rev 1.0\n@@revision\n902120\n@@system\nDebian GNU/Linux 13\n6.12.1\n@@cores\n4\n@@memory\n434000 kB\n210000 kB\n@@uptime\n5400.2\n@@throttled\nthrottled=0x50005\n@@temps\n48300\n@@root\n30000000 900000\nrw,noatime\n@@kernel\n900\n@@diskerr\n2\n@@net\nwifi up\n@@wifi\n-61.\n@@bluetooth\n1\n@@video\ndisconnected\n@@end\n"
        val m = BoardRemote.parse(text); val fd = BoardRemote.findings(m); ok(BoardRemote.facts(m).toMap()["Temperatură"] == "48,3 °C" && BoardRemote.facts(m).toMap()["Pornită de"] == "90 minute", "facts ${BoardRemote.facts(m)}")
        ok(fd.count { it.level == Level.BAD } == 2 && fd.any { "aproape plin" in it.title } && fd.any { "-61 dBm" in it.detail } && fd.any { "încetinit acum" in it.title }, "findings $fd")
        ok(BoardRemote.findings(BoardRemote.parse("@@kernel\n1\n@@root\n100 50\nro,relatime")).let { x -> x.any { "nu poate fi citit" in it.title } && x.any { "numai pentru citire" in it.title } && x.none { "Nicio eroare" in it.title } }, "unread log is not a pass")
        val hot = BoardRemote.effortFindings(BoardRemote.parse("@@heat\n45000 600000 throttled=0x0\n@@memtest\n65536 0\n@@heat\n" + (1..8).joinToString("\n") { "${50000 + it * 4000} 1000000 throttled=0x80008" } + "\n@@end")); ok(hot.any { "45,0 → 82,0" in it.title && it.level == Level.CHECK } && hot.any { "64 MB" in it.title } && hot.any { "A rezistat" in it.title }, "effort $hot")
        ok(BoardRemote.effortFindings(BoardRemote.parse("@@heat\n45000\n@@memtest\n65536 1\n@@heat\n50000")).let { x -> x.any { it.level == Level.BAD } && x.any { "nu s-a terminat" in it.title } }, "failed memory")
        ok(BoardRemote.effortFindings(BoardRemote.parse("@@heat\n-\n@@memtest\n65536 0\n@@heat\n-\n@@end")).let { x -> x.size == 2 && x.all { it.level == Level.GOOD } }, "no thermometer")
        ok(BoardSsh.target("raspberrypi.local") == ("raspberrypi.local" to 22) && BoardSsh.target(" 192.0.2.7:2222 ") == ("192.0.2.7" to 2222) && BoardSsh.target("a b") == null && BoardSsh.target("-oProxy") == null && BoardSsh.target("x:99999") == null, "address"); ok(BoardSsh.quote("a'b") == "'a'\\''b'", "quote")
        for (bad in listOf("sudo", "Serial", "address", "hostname", " dd ")) ok(bad !in BoardRemote.look && bad !in BoardRemote.effort, "script asks $bad")
        // Boards from the owner's test.
        ok(BoardGuide.seen(0x239a, 0x8029, "HT-n5262")!!.let { it.alive && "T114" in it.chip } && BoardGuide.seen(0x239a, 0x8029, "Feather nRF52840")!!.chip == "nRF52840" && "programare" in BoardGuide.seen(0x239a, 0x0029)!!.title && BoardGuide.seen(0x239a, 0x1234) == null, "nRF52840")
        fun named(v: Int, p: Int, t: String = "") = BoardGuide.pick(v, p, t)?.let { (f, i) -> BoardGuide.models(f)[i].name }.orEmpty()
        ok("T114" in named(0x239a, 0x4405) && "Heltec V3" in named(0x10c4, 0xea60) && named(0x2e8a, 0x000f) == "Pico 2 / Pico 2 W" && "Arduino" in named(0x2341, 0x43) && named(0x05e3, 0x0764) == "", "identified")
        ok("nimic" in BoardGuide.missing(emptyList())[0] && "Cititor" in BoardGuide.missing(listOf("Cititor"))[0], "nothing found")
        val hub = UsbIdentify.of(0x05e3, 0x0764, "Generic", "USB Storage", listOf(Triple(8, 6, 0x50))); ok("Cititor de carduri" in hub.role && hub.page == "stocare" && "fără card" in hub.note, "reader in a hub $hub")
        println("BoardCheckV67Test: $n checks PASSED")
    }
}
