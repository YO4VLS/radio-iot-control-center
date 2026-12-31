package ro.radioiot.control

import java.io.File

/** Clone data from a simulated station, with the faults of a real cable, and the tones of a UV-K5. */
object YaesuCloneV76Test {
    private fun <T> eq(a: T, b: T) = check(a == b) { "$a != $b" }
    private fun hold(v: Long) = (3 downTo 0).map { (v shr (8 * it)).toByte() }.toByteArray()
    /** An invented image with four channels. */
    private fun image(m: YaesuClone.Model): ByteArray { val b = ByteArray(m.size); val wide = m.family == YaesuClone.Family.FT857; val f = if (wide) 12 else 10
        fun put(n: Int, hz: Long, offset: Long, name: String?, vararg head: Int) { val p = m.memory + (n - 1) * m.family.record; head.forEachIndexed { i, v -> b[p + i] = v.toByte() }; hold(hz / 10).copyInto(b, p + f); hold(offset / 10).copyInto(b, p + f + 4); (name ?: "Ascuns").padEnd(8).toByteArray().copyInto(b, p + f + 8); if (name != null) b[p] = (b[p].toInt() or 128).toByte()
            for (at in listOf(m.visible, m.filled)) b[at + (n - 1) / 8] = (b[at + (n - 1) / 8].toInt() or (1 shl (n - 1) % 8)).toByte() }
        put(1, 439_075_000, 7_600_000, "Repetor", 5, 0x60, 0, 0, if (wide) 4 else 1, 0, 8, if (wide) 0 else 0); put(9, 7_100_000, 0, null, 0, 0, 0xa0, 0x40)
        put(200, 145_650_000, 433_500_000, "Split", 5, 0xe8, 0, 3, if (wide) 0x16 else 3, 0, 4, if (wide) 0 else 2, 0, if (wide) 1 else 0); put(20, 0, 0, "Gol", 5); return b }
    /** Sends the next block only after the acknowledgement of the previous one. */
    private class Station(val image: ByteArray, val blocks: List<Int>, val echo: Boolean = false, val spoil: Int = -1, val stop: Int = 99) : RadioWire { val sent = ArrayList<Byte>(); private val out = java.util.ArrayDeque<Byte>(); private var n = 0; private var at = 0; var reads = 0
        private fun next() { if (n >= blocks.size || n >= stop) return; val d = image.copyOfRange(at, at + blocks[n]); at += d.size; val sum = d.sumOf { it.toInt() and 255 } + if (n == spoil) 1 else 0; (listOf(n.toByte()) + d.toList() + sum.toByte()).forEach(out::add); n++ }
        override fun write(data: ByteArray) { data.forEach { sent += it; if (echo) out.add(it); eq(it.toInt(), 6); next() } }
        override fun read(timeout: Int): ByteArray { if (++reads == 5) next(); val b = ArrayList<Byte>(); while (b.size < 61 && out.isNotEmpty()) b += out.removeFirst(); if (b.isEmpty()) Thread.sleep(minOf(timeout, 25).toLong()); return b.toByteArray() } }
    private fun sound(m: YaesuClone.Model, im: YaesuClone.Image) { val r = YaesuClone.channels(im); eq(r.problems.size, 1); check(r.problems[0].startsWith("Canalul 20")); eq(r.channels.map { it.number }, listOf(1, 9, 200)); val (a, b, c) = r.channels
        eq(listOf(a.name, a.hz, a.offset, a.duplex, a.mode), listOf<Any>("Repetor", 439_075_000L, 7_600_000L, "-", "FM")); eq(MemoryPlan.tone(a), "CTCSS 88.5" to ""); eq(listOf(b.name, b.mode, b.comment, b.fields["Skip"], b.fields["TStep"]), listOf("", "LSB", "IPO", "S", "2.50"))
        eq(listOf(c.duplex, c.offset, c.mode, c.fields["TStep"]), listOf<Any?>("split", 433_500_000L, "NFM", "12.50")); eq(MemoryPlan.tone(c), if (m.family == YaesuClone.Family.FT857) "CTCSS 77.0" to "DCS 025N" else "DCS 026N" to "DCS 026N"); val s = ChannelCsv.export(r.channels); eq(ChannelCsv.export(ChannelCsv.import(s)), s) }
    private fun clone() {
        eq(YaesuClone.models.map { it.size }, listOf(7341, 7481, 6509, 6521, 6651, 6573, 6703)); YaesuClone.models.forEach { eq(it.memory + 200 * it.family.record <= it.size, true) }
        YaesuClone.models.map { m -> Thread { runCatching { for (echo in listOf(false, true)) { val b = image(m); val s = Station(b, m.blocks, echo); val r = YaesuClone.read(s, m.family); eq(r.model.label, m.label); check(r.bytes.contentEquals(b)); eq(s.sent.size, m.blocks.size); sound(m, r) } }.onFailure { failed = it } }.also { it.start() } }.forEach { it.join() }; failed?.let { throw it }
        val m = YaesuClone.models[0]; val b = image(m); fun fault(s: Station, f: YaesuClone.Family = m.family, wait: Int = 3000, go: () -> Boolean = { true }) = runCatching { YaesuClone.read(s, f, wait, go) }.exceptionOrNull()!!.message!!
        // A spoiled block is not acknowledged; nothing at all is sent before the station speaks.
        val spoiled = Station(b, m.blocks, spoil = 3); check("Suma" in fault(spoiled)); eq(spoiled.sent.size, 3); val mute = Station(b, m.blocks, stop = 0); check("CLONE" in fault(mute, wait = 600)); eq(mute.sent.size, 0)
        check("la blocul 5" in fault(Station(b, m.blocks, stop = 5))); val other = Station(b, m.blocks); check("alege modelul" in fault(other, YaesuClone.Family.FT817)); eq(other.sent.size, 1); eq(fault(Station(b, m.blocks), go = { false }), "Oprit")
        eq(YaesuClone.open(YaesuClone.strip(b + byteArrayOf(0, -1) + "chirp".toByteArray() + byteArrayOf(0xee.toByte()) + "img".toByteArray() + byteArrayOf(0, 1) + "e30=".toByteArray()))!!.model.label, m.label); eq(YaesuClone.open(ByteArray(100)), null) }
    @Volatile private var failed: Throwable? = null
    private fun k5() { val b = ByteArray(8192) { -1 }; fun put(n: Int, vararg v: Int) { val p = (n - 1) * 16; val x = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN); x.putInt(p, 43_907_500); x.putInt(p + 4, 760_000); v.forEachIndexed { i, y -> b[p + 8 + i] = y.toByte() } }
        // Receive code, transmit code, types, shift, power and width, DTMF, step.
        put(1, 0, 8, 0x10, 2, 8, 0, 4); put(2, 8, 8, 0x11, 2, 0, 0, 0); put(3, 0, 1, 0x23, 1, 6, 0, 5); put(4, 1, 1, 0x22, 2, 5, 0, 6); put(5, 99, 0, 0x01, 2, 255, 0, 255); val l = K5Protocol.channels(b); eq(l.size, 5)
        eq(l.map { MemoryPlan.tone(it) }, listOf("CTCSS 88.5" to "", "CTCSS 88.5" to "CTCSS 88.5", "DCS 025N" to "DCS 023I", "DCS 025N" to "DCS 025N", "" to "")); eq(l.map { ChannelCsv.row(it)["Power"] }, listOf("5.0W", "1.5W", "3.0W", "3.0W", "5.0W")); eq(l.map { ChannelCsv.row(it)["TStep"] }, listOf("12.50", "2.50", "25.00", "5.00", "5.00")); eq(l.map { it.comment.isEmpty() }, listOf(true, true, true, false, true)) }
    @JvmStatic fun main(args: Array<String>) { clone(); k5()
        // Local check with real images, never kept in the repository.
        File(System.getenv("CLONE_IMAGES") ?: "/nonexistent").listFiles()?.sorted()?.forEach { f -> val b = YaesuClone.strip(f.readBytes()); val r = if (b.size == 8192) ChannelCsv.Read(K5Protocol.channels(b), emptyList(), 0) else YaesuClone.channels(YaesuClone.open(b)!!); File(f.path + ".txt").writeText(r.problems.joinToString("\n") + "\n" + ChannelCsv.export(r.channels)) }
        println("YaesuCloneV76Test OK") }
}
