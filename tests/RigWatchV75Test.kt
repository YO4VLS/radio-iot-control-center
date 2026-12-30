package ro.radioiot.control

import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

object RigWatchV75Test {
    private fun hex(s: String) = s.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    /** Answers like a station and keeps everything it was asked. */
    private class Station(val answer: (ByteArray) -> ByteArray?) : RadioWire { val asked = ArrayList<ByteArray>(); private var out = byteArrayOf()
        override fun write(data: ByteArray) { asked += data; answer(data)?.let { out += it } }
        override fun read(timeout: Int): ByteArray { val b = out; out = byteArrayOf(); return b } }
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private fun fails(part: String, f: () -> Unit) { val e = runCatching(f).exceptionOrNull() ?: error("No failure: $part"); check(part in e.message.orEmpty()) { "$e" } }

    private fun yaesu() {
        var mode = 0x01; var rx = 0x09; var tx = 0xff
        val s = Station { b -> when (b[4].toInt() and 255) { 3 -> hex("14 25 00 00") + mode.toByte(); 0xe7 -> byteArrayOf(rx.toByte()); 0xf7 -> byteArrayOf(tx.toByte()); else -> error("Command ${b[4]}") } }
        val r = YaesuReader(s); r.identify(); eq(r.read(), RigState(142_500_000, "USB", db = 0, sending = false)); eq(r.read().signal, "S9")
        rx = 0xe0 or 11; mode = 0x88; eq(r.read(), RigState(142_500_000, "FM-N", db = 20, sending = false)); rx = 0; eq(r.read().signal, "S0"); rx = 7; eq(r.read().signal, "S7"); mode = 0x55; eq(r.read().mode, "?")
        val n = s.asked.count { it[4] == 0xe7.toByte() }; tx = 0x05; eq(r.read().let { it.sending to it.db }, true to null); eq(s.asked.count { it[4] == 0xe7.toByte() }, n)
        check(s.asked.all { b -> b.take(4).all { it.toInt() == 0 } && (b[4].toInt() and 255) in listOf(3, 0xe7, 0xf7) })
        fails("viteza CAT") { YaesuReader(Station { hex("FF FF FF FF FF") }).identify() }
    }
    private fun text() {
        var tx = "0"; val s = Station { b -> when (String(b)) { "ID;" -> "ID0670;"; "FA;" -> "IF001;FA014074000;"; "MD0;" -> "MD0C;"; "TX;" -> "TX$tx;"; "SM0;" -> "SM0130;"; "RM6;" -> "RM6051;"; else -> "?;" }.toByteArray() }
        val r = YaesuTextReader(s); eq(r.identify(), "Yaesu FT-991A"); eq(r.read(), RigState(14_074_000, "DATA-U", db = 0, sending = false)); tx = "2"; eq(r.read(), RigState(14_074_000, "DATA-U", sending = true, swrNeedle = 20))
        // Another model has no table; a refused question is not repeated.
        val o = Station { b -> when (String(b)) { "ID;" -> "ID0761;"; "FA;" -> "FA007100000;"; "MD0;" -> "MD01;"; "TX;" -> "TX0;"; else -> "?;" }.toByteArray() }; val q = YaesuTextReader(o); eq(q.identify(), "Yaesu FTDX10"); repeat(3) { eq(q.read(), RigState(7_100_000, "LSB", sending = false)) }; eq(o.asked.count { String(it) == "SM0;" }, 1)
    }
    private fun xiegu() {
        var key = 0
        val s = Station { b -> val q = b.drop(4).dropLast(1).joinToString(" ") { "%02X".format(it) }; val a = "%02X".format(b[2]); val head = "FE FE E0 $a $q"
            // The question itself comes back first, then a dial movement for everybody.
            b + hex("FE FE 00 $a 00 00 00 10 07 00 FD") + when (q) { "03" -> hex("$head 60 23 00 21 00 FD"); "26 00" -> hex("$head 01 01 02 FD"); "15 02" -> hex("$head 01 20 FD"); "15 12" -> hex("$head 00 51 FD"); "1C 00" -> hex("$head 0$key FD"); else -> hex("FE FE E0 $a FA FD") } }
        val r = RigLink.X6100.reader(s); eq(r.identify(), "Xiegu X6100"); eq(r.read(), RigState(21_002_360, "USB-D", db = 0, sending = false)); key = 1; eq(r.read(), RigState(21_002_360, "USB-D", sending = true, swrNeedle = 20))
        key = 0; eq(RigLink.X6200.reader(s).run { identify(); read() }.needle, 47)
        // Only the older mode question is known, and the station has the second address.
        val g = Station { b -> val q = b.drop(4).dropLast(1).joinToString(" ") { "%02X".format(it) }; if (b[2] != 0x70.toByte()) null else when (q) { "03" -> hex("FE FE E0 70 03 00 00 10 07 00 FD"); "04" -> hex("FE FE E0 70 04 00 01 FD"); else -> hex("FE FE E0 70 FA FD") } }
        val x = RigLink.G90.reader(g); x.identify(); repeat(2) { eq(x.read(), RigState(7_100_000, "LSB")) }; eq(g.asked.count { it[4] == 0x26.toByte() }, 1)
        check((s.asked + g.asked).none { it.size > 7 || it[4].toInt() in listOf(5, 6) }) { "A setting was sent" }
    }
    private fun guard() { val s = Station { null }; val w = AskOnly(s, listOf(YaesuReader.STATE)); w.write(YaesuReader.STATE); for (op in listOf(0x08, 0x88, 0x01, 0x07)) fails("numai citește") { w.write(byteArrayOf(0, 0, 0, 0, op.toByte())) }; eq(s.asked.size, 1) }
    private fun hamlib() {
        val seen = ArrayList<String>(); var tx = 0
        val s = Station { b -> val q = String(b).trim(); seen += q; when (q) { "f" -> "7074000\n"; "m" -> "PKTUSB\n3000\n"; "t" -> "$tx\n"; "l STRENGTH" -> "RPRT -11\n"; "l SWR" -> "1.35\n"; else -> error(q) }.toByteArray() }
        val r = HamlibReader(s); r.identify(); repeat(3) { eq(r.read(), RigState(7_074_000, "PKTUSB", sending = false)) }; eq(seen.count { it == "l STRENGTH" }, 1); tx = 1; eq(r.read().swr, 1.35)
        fails("nu răspunde ca") { HamlibReader(Station { "SSH-2.0\n".toByteArray() }).identify() }; fails("a refuzat") { HamlibReader(Station { "RPRT -8\n".toByteArray() }).identify() }
    }
    private fun session() {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "ui").apply { isDaemon = true } }; Sessions.post = { f -> ui.execute(f) }; Sessions.note = { _, _ -> }; RigWatch.second = 20; LinkBook.clear()
        fun <T> on(f: () -> T): T = ui.submit(Callable { f() }).get()
        val (a, b) = RigWatch.slots; fun until(what: String, ok: () -> Boolean) { repeat(1000) { if (on(ok)) return; Thread.sleep(10) }; error("$what: ${on { a.state + " | " + b.state }}") }
        val seen = java.util.Collections.synchronizedSet(HashSet<String>())
        class Rig(@Volatile var hz: Long) { val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1")); @Volatile var peer: java.net.Socket? = null
            init { thread(isDaemon = true) { while (true) { val s = server.accept(); peer = s; thread(isDaemon = true) { runCatching { val r = s.getInputStream().bufferedReader(); while (true) { val l = r.readLine() ?: break; seen += l; s.getOutputStream().write(when (l) { "f" -> "$hz\n"; "m" -> "FM\n15000\n"; "t" -> "0\n"; "l STRENGTH" -> "-12\n"; else -> "RPRT -1\n" }.toByteArray()) } } } } } } }
        val one = Rig(145_500_000); val two = Rig(7_100_000)
        on { a.start(RigLink.NET, RigWatch.net("127.0.0.1", one.server.localPort)); b.start(RigLink.NET, RigWatch.net("127.0.0.1", two.server.localPort)) }
        until("Two stations") { a.now?.hz == 145_500_000L && b.now?.hz == 7_100_000L }; eq(on { a.now?.signal }, "S7"); one.hz = 145_525_000; until("Dial moved") { a.now?.hz == 145_525_000L }
        // A lost link shows no old value and comes back by itself; the other station is not disturbed.
        one.hz = 145_550_000; one.peer!!.close(); until("Back") { a.now?.hz == 145_550_000L && a.state.startsWith("Conectat") }; check(on { b.now != null })
        val l = on { LinkBook.rows(emptyList()).first { it.link.id == "rigwatch0" }.link }; on { LinkBook.stop(emptyList(), l) }; check(on { !a.live && a.now == null && a.state == "Deconectat" && b.live }); on { LinkBook.again(emptyList(), l) }; until("Again from the list") { a.now != null }
        on { Sessions.closeAll() }; check(on { !a.live && !b.live }); eq(seen.toSet(), setOf("f", "m", "t", "l STRENGTH"))
        // A first attempt that fails is not repeated.
        var opened = 0; on { a.start(RigLink.NET) { opened++; error("nimic") } }; until("Failure") { !a.live }; Thread.sleep(150); eq(opened, 1); eq(on { a.state }, "nimic"); on { LinkBook.clear() }
    }
    @JvmStatic fun main(args: Array<String>) { yaesu(); text(); xiegu(); guard(); hamlib(); session(); eq(RigState.mhz(145_500_000), "145.500.000"); eq(RigLink.of(1).map { it.name }, listOf("NET", "X6100", "X6200", "G90")); println("RigWatchV75Test OK") }
}
