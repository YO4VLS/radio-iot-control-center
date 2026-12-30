package ro.radioiot.control

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** The key of simulated stations: it must always come up again, and every doubt must be told. */
object RigKeyV75Test {
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private fun show(b: ByteArray) = b.joinToString(" ") { "%02X".format(it) }
    /** A rigctld with one station behind it; [on] is whether that station transmits. */
    private class Rig { @Volatile var on = false; @Volatile var deaf = false; @Volatile var cut = false; @Volatile var silent = false; @Volatile var stays = false; val sent = java.util.Collections.synchronizedList(ArrayList<String>()); @Volatile var opened = 0
        fun open(): RigWatch.Wire { check(!cut) { "cablu scos" }; opened++; return object : RigWatch.Wire { @Volatile var out = byteArrayOf(); @Volatile var shut = false
            override fun write(data: ByteArray) { check(!cut && !shut) { "cablu scos" }; val q = String(data).trim(); if (q[0] in "TFM") sent += q
                out += (when { q == "f" -> "145500000"; q == "m" -> "FM\n15000"; q == "t" -> if (silent) "RPRT -11" else if (on) "1" else "0"; q == "l STRENGTH" -> "0"; q == "l SWR" -> "1.2"; q == "T 1" -> { if (!deaf) on = true; "RPRT 0" }; q == "T 0" -> { if (!stays) on = false; "RPRT 0" }; q[0] == 'F' -> "RPRT 0"; else -> error(q) } + "\n").toByteArray() }
            override fun read(timeout: Int): ByteArray { check(!cut && !shut) { "cablu scos" }; val b = out; out = byteArrayOf(); if (b.isEmpty()) Thread.sleep(1); return b }
            override fun close() { shut = true } } } }

    private fun frames() {
        fun one(link: RigLink, answer: (ByteArray) -> ByteArray?, prepare: (RigReader) -> Unit = {}): List<String> { val asked = ArrayList<ByteArray>(); var out = byteArrayOf()
            val r = link.reader(object : RadioWire { override fun write(data: ByteArray) { asked += data; answer(data)?.let { out += it } }; override fun read(timeout: Int): ByteArray { val b = out; out = byteArrayOf(); return b } }); prepare(r); asked.clear(); r.key(true); r.key(false); return asked.map(::show) }
        eq(one(RigLink.FT857, { byteArrayOf(0) }), listOf("00 00 00 00 08", "00 00 00 00 88")); eq(one(RigLink.YAESU, { null }), listOf("TX1;", "TX0;").map { show(it.toByteArray()) }); eq(one(RigLink.NET, { "RPRT 0\n".toByteArray() }), listOf("T 1\n", "T 0\n").map { show(it.toByteArray()) })
        eq(one(RigLink.X6100, { b -> byteArrayOf(0xfe.toByte(), 0xfe.toByte(), 0xe0.toByte(), b[2], 0xfb.toByte(), 0xfd.toByte()) }), listOf("FE FE A4 E0 1C 00 01 FD", "FE FE A4 E0 1C 00 00 FD"))
        check(runCatching { AskOnly(object : RadioWire { override fun write(data: ByteArray) = error("Sent"); override fun read(timeout: Int) = byteArrayOf() }, emptyList()).key(true) }.exceptionOrNull()!!.message!!.contains("numai citește"))
    }
    private fun session() {
        val ui = Executors.newSingleThreadExecutor { Thread(it, "ui").apply { isDaemon = true } }; Sessions.post = { f -> ui.execute(f) }; Sessions.note = { _, _ -> }; RigWatch.second = 20; LinkBook.clear()
        fun <T> on(f: () -> T): T = ui.submit(Callable { f() }).get()
        val a = RigWatch.slots[0]; fun until(what: String, ok: () -> Boolean) { repeat(1000) { if (on(ok)) return; Thread.sleep(10) }; error("$what: ${on { a.state + " | " + a.airText + " | " + a.alarm }}") }
        var finger = false; thread(isDaemon = true) { while (true) { if (finger) on { a.hold() }; Thread.sleep(100) } }
        fun fresh(r: Rig, agree: Boolean = true) { on { a.start(RigLink.NET) { r.open() } }; until("State") { a.now != null }; if (agree) on { a.allowAir(true) } }
        fun down() { finger = true; on { a.press() } }; fun up() { finger = false; on { a.release() } }
        // Nothing without the agreement; the agreement for the frequency does not count.
        val r = Rig(); fresh(r, false); on { a.allow(true) }; down(); Thread.sleep(300); check(r.sent.isEmpty() && on { a.airText } == "Permite întâi emisia"); up()
        on { a.allowAir(true) }; down(); until("On the air") { a.onAir }; Thread.sleep(1300); check(r.on && on { a.onAir }) { "Released while held" }; on { a.set(7_000_000, null) }; Thread.sleep(200); up(); until("Released") { !a.onAir }; check(!r.on); eq(r.sent.toList(), listOf("T 1", "T 0"))
        // A page that no longer answers, the time limit and the end of the link all release the key.
        r.sent.clear(); down(); until("Again") { a.onAir }; finger = false; until("Dead man") { "nu a mai răspuns" in a.airText }; check(!r.on)
        RigWatch.limit = 400; down(); until("Limit") { a.airText.startsWith("Emisia s-a oprit după") }; check(!r.on); Thread.sleep(500); check(!r.on) { "Keyed again without a new press" }; up(); RigWatch.limit = 180_000
        down(); until("Before stop") { a.onAir }; on { a.stop() }; finger = false; repeat(300) { if (r.on) Thread.sleep(10) }; check(!r.on && on { a.alarm.isEmpty() && !a.airAllowed }) { "Left on the air by stop" }
        // A tap shorter than one turn of the loop never leaves the station keyed.
        fresh(r); repeat(20) { down(); Thread.sleep(it * 7L); up() }; Thread.sleep(700); check(!r.on); on { a.stop() }
        // Stations that do not say whether they transmit, that ignore the key or that are already transmitting.
        val s = Rig().apply { silent = true }; fresh(s); down(); until("Silent") { "nu raportează" in a.airText }; up(); check(s.sent.isEmpty()); on { a.stop() }
        val d = Rig().apply { deaf = true }; fresh(d); down(); until("Deaf") { a.airText == "Stația nu a trecut pe emisie" }; up(); eq(d.sent.last(), "T 0"); d.on = true; down(); until("Taken") { "emite deja" in a.airText }; up(); on { a.stop() }
        // A cable pulled out on the air: the alarm comes at once, and the release is sent as soon as the link is back.
        val c = Rig(); fresh(c); down(); until("Air") { a.onAir }; c.cut = true; until("Alarm") { a.alarm.startsWith("NU pot confirma") }; check(c.on); up(); Thread.sleep(100); c.cut = false; until("Confirmed") { a.alarm.isEmpty() && "după reconectare" in a.airText }; check(!c.on); eq(c.sent.count { it == "T 1" }, 1); on { a.stop() }
        // A station that stays on the air is told, also after the link was stopped, and is not keyed again before the owner looks.
        val k = Rig(); fresh(k); down(); until("Air") { a.onAir }; k.stays = true; up(); until("Stuck") { a.alarm.isNotEmpty() }; on { a.stop() }; Thread.sleep(300); check(on { a.alarm.isNotEmpty() }); k.on = false; k.stays = false; fresh(k); val n = k.sent.size; on { a.press() }; Thread.sleep(300); eq(k.sent.size, n); on { a.dismiss(); Sessions.closeAll(); LinkBook.clear() }
    }
    @JvmStatic fun main(args: Array<String>) { frames(); session(); println("RigKeyV75Test OK") }
}
