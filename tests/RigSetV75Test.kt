package ro.radioiot.control

import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Frequency and mode of simulated stations: what is sent, what is refused and what is never sent. */
object RigSetV75Test {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun show(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }
    private class Station(val answer: (ByteArray) -> ByteArray?) : RigWatch.Wire { val asked = java.util.Collections.synchronizedList(ArrayList<ByteArray>()); @Volatile private var out = byteArrayOf()
        override fun write(data: ByteArray) { asked += data; answer(data)?.let { out += it } }
        override fun read(timeout: Int): ByteArray { val b = out; out = byteArrayOf(); if (b.isEmpty()) Thread.sleep(1); return b }
        override fun close() {} }
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private fun fails(part: String, f: () -> Unit) { val e = runCatching(f).exceptionOrNull() ?: error("No failure: $part"); check(part in e.message.orEmpty()) { "$e" } }

    private fun yaesu() { var state = hex("14 55 00 00 08"); val s = Station { b -> when (b[4].toInt() and 255) { 3 -> state; 0xe7 -> hex("05"); 0xf7 -> hex("FF"); 1 -> { state = b.copyOf(4) + state[4]; hex("00") }; 7 -> { state = state.copyOf(4) + b[0]; hex("F0") }; else -> error("Command ${show(b)}") } }
        val r = YaesuReader(s); r.tune(433_500_000); eq(show(s.asked.last()), "43 35 00 00 01"); for (m in r.modes) { r.mode(m); eq(r.read().mode, m) }; eq(r.read().hz, 433_500_000L); fails("necunoscut") { r.mode("DMR") }; fails("CAT") { r.tune(500_000_000) } }
    private fun text() { var hz = "007100000"; var mode = 'x'; val s = Station { b -> val q = String(b); when { q == "FA;" -> "FA$hz;"; q == "MD0;" -> "MD0$mode;"; q == "TX;" -> "TX0;"; q == "SM0;" -> "SM0000;"; q == "MD0E;" -> "?;"; q.startsWith("FA") -> { hz = q.substring(2, 11); null }; q.startsWith("MD0") -> { mode = q[3]; null }; else -> error(q) }?.toByteArray() }
        val r = YaesuTextReader(s); r.tune(14_074_000); r.mode("DATA-U"); eq(r.read().let { it.hz to it.mode }, 14_074_000L to "DATA-U"); fails("refuzat") { r.mode("C4FM") }; fails("afara") { r.tune(10) } }
    private fun xiegu() {
        fun rig(new: Boolean): Station { var f = "00 00 10 07 00"; var m = "00 00 03"; return Station { b -> val q = show(b.copyOfRange(4, b.size - 1)); val data = { s: String -> hex("FE FE E0 A4 $s FD") }; val ok = data("FB"); val no = data("FA")
            b + when { q == "03" -> data("03 $f"); q == "25 00" -> if (new) data("25 00 $f") else no; q == "26 00" -> if (new) data("26 00 $m") else no; q == "04" -> data("04 " + m.take(2) + " 03"); q.startsWith("25 00 ") && new -> { f = q.drop(6); ok }; q.startsWith("05 ") && !new -> { f = q.drop(3); ok }; q.startsWith("26 00 ") && new -> { m = q.drop(6); ok }; q.startsWith("06 ") && !new -> { m = q.drop(3) + " 00 03"; ok }; q == "1C 00" -> data("1C 00 00"); q == "15 02" -> data("15 02 00 00"); else -> error(q) } } }
        for (new in listOf(true, false)) { val s = rig(new); val r = RigLink.X6100.reader(s); r.identify(); r.tune(145_512_345); eq(r.read().hz, 145_512_345L); r.mode("CW-R"); eq(r.read().mode, "CW-R")
            if (new) { r.mode("USB-D"); eq(show(s.asked.last()), "FE FE A4 E0 26 00 01 01 03 FD"); eq(r.read().mode, "USB-D") } else fails("moduri") { r.mode("USB-D") } }
        // The key and the tuner stay out of reach, also through the way made for settings.
        val s = Station { null }; val w = AskOnly(s, emptyList(), setting = XieguReader::setting); for (q in listOf(listOf(0x1c, 0, 1), listOf(0x1c, 1, 2), listOf(0x14, 0x0a, 2, 0x55), listOf(0x05, 0, 0, 0, 0, 0, 0xfd, 0xfe, 0xfe, 0xa4, 0xe0, 0x1c, 0, 1))) fails("numai frecvența") { w.set(XieguReader.frame(0xa4, q)) }; eq(s.asked.size, 0)
    }
    private fun session() {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "ui").apply { isDaemon = true } }; Sessions.post = { f -> ui.execute(f) }; Sessions.note = { _, _ -> }; RigWatch.second = 20; LinkBook.clear()
        fun <T> on(f: () -> T): T = ui.submit(Callable { f() }).get()
        val a = RigWatch.slots[0]; fun until(what: String, ok: () -> Boolean) { repeat(1000) { if (on(ok)) return; Thread.sleep(10) }; error("$what: ${on { a.state + " | " + a.answer }}") }
        var hz = "7100000"; var mode = "LSB"; var tx = "0"; var stubborn = false; var dead = false
        val sent = java.util.Collections.synchronizedList(ArrayList<String>())
        fun station() = Station { b -> val q = String(b).trim(); if (q[0] in "FM") sent += q; if (dead && q[0] == 'F') error("cablu scos"); when { q == "f" -> hz; q == "m" -> "$mode\n2400"; q == "t" -> tx; q == "l STRENGTH" -> "0"; q == "l SWR" -> "1.0"; q == "M WFM 0" -> "RPRT -9"; q[0] == 'F' -> { if (!stubborn) hz = q.drop(2); "RPRT 0" }; q[0] == 'M' -> { mode = q.split(" ")[1]; "RPRT 0" }; else -> error(q) }.let { "$it\n".toByteArray() } }
        on { a.start(RigLink.NET) { station() } }; until("State") { a.now != null }
        on { a.set(14_074_000, null) }; check(on { a.answer.startsWith("Permite") } && sent.isEmpty())
        on { a.allow(true); a.set(14_074_000, "PKTUSB") }; until("Set") { a.answer == "Confirmat de stație: 14.074.000 PKTUSB" }; eq(sent.toList(), listOf("F 14074000", "M PKTUSB 0"))
        on { a.set(null, "WFM") }; until("Refused") { "RPRT -9" in a.answer && a.now?.mode == "PKTUSB" }; stubborn = true; on { a.set(7_000_000, null) }; until("Not taken") { a.answer.startsWith("Stația nu a preluat") }; stubborn = false
        sent.clear(); tx = "1"; on { a.set(7_000_000, null) }; until("Transmitting") { a.answer.startsWith("Stația emite") }; check(sent.isEmpty()); tx = "0"
        // A link lost during a setting comes back without repeating it, and the agreement holds for the same link only until it is stopped.
        dead = true; on { a.set(3_700_000, null) }; until("Lost") { a.answer.startsWith("Nu știu") }; dead = false; until("Back") { a.now != null }; Thread.sleep(900); eq(sent.toList(), listOf("F 3700000")); eq(on { a.now?.hz }, 14_074_000L)
        on { a.stop() }; check(on { !a.allowed && a.modes.isEmpty() }); on { a.start(RigLink.NET) { station() } }; until("Again") { a.now != null }; check(on { !a.allowed }); on { Sessions.closeAll(); LinkBook.clear() }
    }
    @JvmStatic fun main(args: Array<String>) { yaesu(); text(); xiegu(); session(); println("RigSetV75Test OK") }
}
