package ro.radioiot.control

import java.util.Locale
import kotlin.math.abs

/** Simulated stations: they check that every command is well formed, that nothing is transmitted on the receive frequency and that the key is always released. */
object SatRigV63Test {
    /** A wire whose other end answers each written block. */
    private class Wire(val station: (ByteArray) -> ByteArray) : RadioWire { private val q = ArrayDeque<Byte>(); var dead = false
        override fun write(data: ByteArray) { if (dead) return; station(data).forEach { q.addLast(it) } }
        override fun read(timeout: Int): ByteArray { if (q.isEmpty()) Thread.sleep(minOf(timeout, 5).toLong()); val b = q.toByteArray(); q.clear(); return b } }
    private class State { var a = 0L; var b = 0L; var modeA = ""; var modeB = ""; var split = false; var tx = false; val sent = ArrayList<Long>(); var toneA = ""; var toneB = "" }
    private fun fails(part: String, f: () -> Unit) { val e = runCatching(f).exceptionOrNull() ?: error("No error, expected: $part"); check(part in e.message.orEmpty()) { "${e.message} lacks $part" } }
    private fun eq(a: Any?, b: Any?) = check(a == b) { "$a != $b" }
    private const val DOWN = 437_800_000L; private const val UP = 145_990_000L
    private val down = RigSide(DOWN, RigMode.FM); private val up = RigSide(UP, RigMode.FM, 67.0)

    private fun ft991() { val s = State().apply { a = 14_200_000; b = 7_100_000; modeA = "2" }; var id = "ID0670;"
        val w = Wire { d -> d.toString(Charsets.US_ASCII).split(';').filter { it.isNotEmpty() }.joinToString("") { c -> when {
            c == "ID" -> id; c == "FA" -> String.format(Locale.ROOT, "FA%09d;", s.a); c == "FB" -> String.format(Locale.ROOT, "FB%09d;", s.b); c == "MD0" -> "MD0${s.modeA};"; c == "FT" -> if (s.split) "FT1;" else "FT0;"; c == "TX" -> if (s.tx) "TX1;" else "TX0;"
            c.matches(Regex("FA[0-9]{9}")) -> { s.a = c.drop(2).toLong(); "" }; c.matches(Regex("FB[0-9]{9}")) -> { s.b = c.drop(2).toLong(); "" }; c.matches(Regex("MD0[1-4]")) -> { s.modeA = c.drop(3); "" }; c == "AB" -> { s.b = s.a; s.modeB = s.modeA; s.toneB = s.toneA; "" }
            c == "FT2" || c == "FT3" -> { s.split = c == "FT3"; "" }; c == "TX1" -> { s.tx = true; s.sent += if (s.split) s.b else s.a; "" }; c == "TX0" -> { s.tx = false; "" }; c.startsWith("CN00") -> { s.toneA = c.drop(4); "" }; c == "CT00" -> { s.toneA = ""; "" }; c == "CT02" || c == "AI0" -> ""; else -> "?;" } }.toByteArray() }
        val r = Ft991Rig(w); eq(r.identify(), "Yaesu FT-991A"); r.setup(down, up); eq(listOf(s.a, s.b, s.modeA, s.modeB, s.split, s.toneA, s.toneB), listOf(DOWN, UP, "4", "4", true, "", "000"))
        r.receive(DOWN - 5000); r.transmit(UP + 1600); r.key(true); check(s.tx); r.key(false); check(!s.tx); eq(s.sent, arrayListOf(UP + 1600)); r.restore(); eq(listOf(s.a, s.b, s.modeA, s.split), listOf(14_200_000L, 7_100_000L, "2", false))
        r.setup(RigSide(435_640_000, RigMode.USB), RigSide(145_965_000, RigMode.LSB)); eq(s.modeA + s.modeB, "21")
        id = "ID0761;"; fails("nu este FT-991") { Ft991Rig(w).identify() }; w.dead = true; fails("nu răspunde") { Ft991Rig(w).identify() } }

    private fun yaesu() { val s = State().apply { a = 145_500_000; modeA = "8" }; var tone = false
        val w = Wire { d -> check(d.size == 5); when (d[4].toInt() and 255) { 1 -> { s.a = YaesuCat.parse(byteArrayOf(d[0], d[1], d[2], d[3], 8)).hz; check(!s.tx); byteArrayOf(0) }; 3 -> YaesuCat.tune(s.a).copyOf(4) + s.modeA.toByte(); 7 -> { s.modeA = d[0].toInt().toString(); byteArrayOf(0) }
            8 -> { s.tx = true; s.sent += s.a; check(tone); byteArrayOf(0) }; 0x88 -> { s.tx = false; byteArrayOf(0) }; 0x0b -> { eq(d.take(4), listOf<Byte>(6, 0x70, 6, 0x70)); byteArrayOf(0) }; 0x0a -> { tone = d[0].toInt() == 0x4a; byteArrayOf(0) }; else -> error("Unknown ${d[4]}") } }
        val r = YaesuRig(w); r.identify(); r.setup(down, up); eq(s.a, DOWN); r.transmit(UP + 1604); r.key(true); r.key(false); eq(s.sent, arrayListOf(UP + 1600)); eq(s.a, DOWN); check(!tone && !s.tx); r.restore(); eq(s.a, 145_500_000L) }

    private fun ft847() { val s = State(); var sat = false
        val w = Wire { d -> val op = d[4].toInt() and 255; fun hz(): Long { return YaesuCat.parse(byteArrayOf(d[0], d[1], d[2], d[3], 8)).hz }; when (op) { 0x4e -> sat = true; 0x8e -> sat = false; 0x11 -> s.a = hz(); 0x21 -> s.b = hz(); 0x08 -> { s.tx = true; s.sent += s.b }; 0x88 -> s.tx = false }
            when (op) { 0x03, 0x13 -> YaesuCat.tune(maxOf(s.a, 145_000_000)).copyOf(4) + 8; 0x23 -> YaesuCat.tune(s.b).copyOf(4) + 8; else -> byteArrayOf() } }
        val r = Ft847Rig(w); eq(r.identify(), "Yaesu FT-847"); r.setup(down, up); check(sat); r.key(true); r.transmit(UP + 500); eq(s.b, UP + 500); check(s.tx); r.key(false); eq(s.sent, arrayListOf(UP)); r.restore(); check(!sat && !s.tx) }

    private fun icom() { val s = State().apply { a = 14_200_000; modeA = "1" }; var tone = false
        val w = Wire { d -> check(d[0] == 0xfe.toByte() && d[1] == 0xfe.toByte() && d[2] == 0xa4.toByte() && d[3] == 0xe0.toByte() && d.last() == 0xfd.toByte()); val c = d.copyOfRange(4, d.size - 1).map { it.toInt() and 255 }
            fun bcd(l: List<Int>): Long { return l.reversed().joinToString("") { String.format("%02x", it) }.toLong() }; fun back(v: Long): List<Int> { return v.toString().padStart(10, '0').chunked(2).reversed().map { it.toInt(16) } }
            val a: List<Int> = when (c[0]) { 3 -> listOf(3) + back(s.a); 4 -> listOf(4, s.modeA.toInt(), 1); 5 -> { check(!s.tx); s.a = bcd(c.drop(1)); listOf(0xfb) }; 6 -> { s.modeA = c[1].toString(); listOf(0xfb) }; 0x1b -> { eq(c, listOf(0x1b, 0, 0, 6, 0x70)); listOf(0xfb) }; 0x16 -> { tone = c[2] == 1; listOf(0xfb) }; 0x1c -> { s.tx = c[2] == 1; if (s.tx) { check(tone); s.sent += s.a }; listOf(0xfb) }; else -> listOf(0xfa) }
            // The bus repeats the command and a dial movement passes in between.
            d + byteArrayOf(-2, -2, 0, 0xa4.toByte(), 0, 0, 0, 0, 0, 0, -3) + byteArrayOf(-2, -2, 0xe0.toByte(), 0xa4.toByte()) + a.map { it.toByte() }.toByteArray() + (-3).toByte() }
        val r = IcomRig(w, 0xa4); eq(r.identify(), "Icom IC-705"); r.setup(down, up); eq(s.a to s.modeA, DOWN to "5"); r.key(true); r.key(false); eq(s.sent, arrayListOf(UP)); eq(s.a, DOWN); check(!tone); r.restore(); eq(s.a to s.modeA, 14_200_000L to "1") }

    private fun hamlib() { val s = State().apply { a = 145_500_000; modeA = "FM" }
        val w = Wire { d -> val p = d.toString(Charsets.US_ASCII).trim().split(' '); when (p[0]) { "f" -> "${s.a}\n"; "m" -> "${s.modeA}\n15000\n"; "F" -> { s.a = p[1].toLong(); "RPRT 0\n" }; "I" -> { s.b = p[1].toLong(); "RPRT 0\n" }; "M" -> { s.modeA = p[1]; "RPRT 0\n" }; "X" -> { s.modeB = p[1]; "RPRT 0\n" }; "S" -> { s.split = p[1] == "1"; "RPRT 0\n" }; "C" -> { eq(p[1], "670"); "RPRT 0\n" }; "T" -> { s.tx = p[1] == "1"; if (s.tx) s.sent += if (s.split) s.b else s.a; "RPRT 0\n" }; else -> "RPRT -1\n" }.toByteArray() }
        val r = HamlibRig(w); r.identify(); r.setup(down, up); r.key(true); r.key(false); eq(s.sent, arrayListOf(UP)); eq(s.a, DOWN); r.restore(); eq(listOf(s.a, s.split), listOf(145_500_000L, false)) }

    /** RT-950 Pro with a PIN, a damaged frame, a busy answer and a refusal. */
    private class Ferrite { val hz = intArrayOf(14_550_000, 43_350_000); val tone = IntArray(2); var active = 1; var keyed = false; val sent = ArrayList<Pair<Long, Int>>(); var ok = false; var busy = 1; var refuse = false; private var rest = byteArrayOf()
        fun take(d: ByteArray): ByteArray { rest += d; var out = byteArrayOf(); while (true) { val i = rest.indexOf(0); if (i < 0) return out; val f = rest.copyOf(i); rest = rest.copyOfRange(i + 1, rest.size); if (f.isNotEmpty()) out += answer(FerriteLink.open(f)!!) } }
        private fun reply(t: Int, s: Int, p: ByteArray) = FerriteLink.frame(t or 0x80, s, p)
        private fun slot(i: Int): ByteArray { val b = java.nio.ByteBuffer.allocate(20).order(java.nio.ByteOrder.LITTLE_ENDIAN); b.put(0).put(i.toByte()).put(if (i == active) 1 else 0).putShort(-1).putInt(hz[i]).put(0).put(2).putShort(0).putShort(tone[i].toShort()).putInt(0).put(0); return b.array() }
        private fun answer(f: Triple<Int, Int, ByteArray>): ByteArray { val (t, s, p) = f; if (t != 1 && t != 4 && !ok) return reply(t, s, byteArrayOf(5))
            return when (t) { 1 -> { ok = false; eq(p[0].toInt(), 1); val v = "0.9.19".toByteArray(); reply(t, s, byteArrayOf(0, 1, 240.toByte(), 0, v.size.toByte()) + v + byteArrayOf(1, 0)) }; 4 -> { ok = p.toString(Charsets.US_ASCII) == "1234"; reply(t, s, byteArrayOf(if (ok) 0 else 4)) }
                0x16 -> { if (busy > 0) { busy--; return byteArrayOf(9, 9, 0) + reply(t, s, byteArrayOf(7)) }; val i = p[0].toInt(); if (p.size > 1) { check(!keyed); val b = java.nio.ByteBuffer.wrap(p).order(java.nio.ByteOrder.LITTLE_ENDIAN); val m = p[1].toInt() and 255; b.position(2); hz[i] = b.int; if (m != 1) { eq(m and 191, 1 or 2 or 8 or 16 or 32 or 128); eq(b.get().toInt(), 0); b.short; tone[i] = b.short.toInt(); eq(b.int, 0); b.get(); if (m and 64 != 0) active = i }; check(!b.hasRemaining()) }; reply(t, s, slot(i)) }
                0x30 -> { eq(p[0].toInt() and 255, 0x80); when (p[1].toInt()) { 1 -> { if (refuse) return reply(t, s, byteArrayOf(9) + "TX locked".toByteArray()); keyed = true; sent += hz[p[2].toInt()] * 10L to tone[p[2].toInt()] }; 0 -> keyed = false; 2 -> check(keyed) }; reply(t, s, byteArrayOf(0)) }; else -> reply(t, s, byteArrayOf(2)) } } }
    private fun ferrite() { val f = Ferrite(); val w = Wire(f::take); fails("cere PIN") { FerriteRig(w, "").identify() }; fails("PIN neacceptat") { FerriteRig(w, "9999").identify() }
        val r = FerriteRig(w, "1234"); eq(r.identify(), "RT-950 Pro, Ferrite 0.9.19"); r.setup(down, up); eq(f.hz.toList(), listOf(43_780_000, 14_599_000)); eq(f.active, 0); r.transmit(UP + 1600); r.key(true); r.alive(); r.key(false); eq(f.sent.toList(), listOf(UP + 1600 to 670)); check(!f.keyed)
        f.refuse = true; fails("TX locked") { r.key(true) }; r.restore(); eq(f.hz.toList(), listOf(14_550_000, 43_350_000)); eq(f.active, 1); fails("numai la sateliții FM") { r.setup(RigSide(DOWN, RigMode.USB), null) }
        // Frame format: zeros, long runs and damage.
        for (n in listOf(0, 1, 252, 253, 254, 255, 256, 600)) for (z in listOf(false, true)) { val b = ByteArray(n) { if (z && it % 3 == 0) 0 else (it % 255 + 1).toByte() }; val p = FerriteLink.pack(b); check(0 !in p.map { it.toInt() }); check(FerriteLink.unpack(p)!!.contentEquals(b)) { "$n $z" } }
        eq(FerriteLink.crc("123456789".toByteArray()), 0x29b1); val x = FerriteLink.frame(5, 6, byteArrayOf(1, 0, 2)); check(FerriteLink.open(x.copyOf(x.size - 1)) != null); x[3] = (x[3] + 1).toByte(); check(FerriteLink.open(x.copyOf(x.size - 1)) == null) }

    private class Fake : SatRig { var rx = 0L; var tx = 0L; var on = false; var moves = 0; var alive = 0; var stuck = 0; var refuse = false; var back = false
        override fun identify() = "fake"; override fun setup(down: RigSide, up: RigSide?) { rx = down.hz; tx = up?.hz ?: 0 }; override fun receive(hz: Long) { check(!on); rx = hz; moves++ }; override fun transmit(hz: Long) { check(!on); tx = hz }
        override fun key(on: Boolean) { if (on && refuse) { this.on = true; error("no answer") }; if (!on && stuck > 0) { stuck--; error("lost") }; this.on = on }; override fun alive() { alive++ }; override fun restore() { back = true } }
    private fun follower(e: Orbit) { val o = Sgp4(e); val lat = 45.0; val lon = 25.0; val t0 = e.epochMs; val p = SatMath.passes(o, t0, 48, lat, lon, 20.0).first(); val track = SatTrack("ISS", DOWN, o, lat, lon); val f = Fake(); val r = RigFollower(f, RigModel.FT991, track, down, up)
        r.begin(p.start - 60_000); eq(f.rx to f.tx, DOWN to UP); fails("sub orizont") { r.press(p.start - 60_000) }; check(!f.on)
        var t = p.start + 2000; while (t < p.end - 2000) { r.tick(t); check(abs(f.rx - DOWN - track.doppler(t, DOWN)) <= 201) { "rx ${f.rx - DOWN} ${track.doppler(t, DOWN)} at ${t - p.start} of ${p.end - p.start}, ${track.elevation(t)}" }; check(abs(f.tx - UP + track.doppler(t, UP)) <= 201) { "tx" }; t += 1000 }
        check(f.moves in 40..200) { "${f.moves}" }; check(track.doppler(p.start + 1000, DOWN) > 5000 && track.doppler(p.end - 1000, DOWN) < -5000)
        r.press(p.top); check(f.on); eq(f.tx, UP + Math.round(track.transmit(p.top, UP))); r.tick(p.top + 20_000); eq(f.alive, 1); r.release(); check(!f.on)
        // The key never outlives the pass, the time limit or an error.
        r.press(p.end - 1000); fails("a apus") { r.tick(p.end + 5000) }; check(!f.on && !r.keyed); r.press(p.top); fails("minute") { r.tick(p.top + RigFollower.MAX_MS + 1) }; check(!f.on)
        f.refuse = true; fails("no answer") { r.press(p.top) }; check(!f.on); f.refuse = false; r.press(p.top); f.stuck = 3; r.release(); check(!f.on); r.press(p.top); f.stuck = 9; fails("NU pot confirma") { r.end() }; check(f.back)
        fails("nu are frecvență de emisie") { RigFollower(Fake(), RigModel.FT817, track, down, null).press(p.top) } }

    private fun guide() {
        val (a, e) = Sun.look(946_728_000_000L, 0.0, 0.0); check(abs(e - 66.95) < .15 && abs(a - 178.0) < 3) { "$a $e" }
        // Bucharest, solstice, true noon: 90 - 44.43 + 23.44.
        val noon = (0 until 1440).map { Sun.look(1_782_000_000_000L + it * 60_000L, 44.43, 26.1) }.maxBy { it.second }; check(abs(noon.second - 69.0) < .1 && abs(noon.first - 180) < 1.5) { "$noon" }
        eq(MountCalibration.azimuth(350.0, 10.0, 5.0), 25.0); eq(MountCalibration.azimuth(10.0, 350.0, 0.0), -20.0); check(MountCalibration.moved(48.0, 60.0) && !MountCalibration.moved(48.0, 50.0) && !MountCalibration.moved(0.0, 50.0))
        fun aim(z: Double, el: Double): AntennaAim.Aim { return AntennaAim.Aim(z, el, 0.0) }; check(abs(PassScore.error(aim(0.0, 0.0), Look(90.0, 0.0, 1.0)) - 90) < 1e-6 && PassScore.error(aim(0.0, 89.0), Look(180.0, 89.0, 1.0)) < 2.01)
        eq(PassScore.advice(aim(100.0, 30.0), Look(102.0, 31.0, 1.0)), null); eq(PassScore.advice(aim(350.0, 10.0), Look(20.0, 30.0, 1.0)), "Rotește la dreapta 30°, ridică 20°"); eq(PassScore.advice(aim(0.0, 60.0), Look(170.0, 85.0, 1.0)), "Ridică 25°")
        val s = PassScore(); eq(s.report(), null); repeat(100) { s.add(it * 1000L, aim(100.0 + if (it < 50) 0 else 15, 20.0), Look(100.0, 20.0, 900.0), -60.0 + it / 10.0) }; s.add(0, null, Look(0.0, -5.0, 1.0), null); eq(s.size, 100)
        val r = s.report()!!; check("10° de satelit 50%" in r && "20° 100%" in r && "−50,1".replace('−', '-') in r) { r } }

    private fun mesh() { val l = ArrayList<String>(); eq(LogTrail.mesh("Conectează Nodul lui Ion"), "Conectează"); eq(LogTrail.mesh("Ion Popescu"), null)
        var t = 1_000_000_000L; val n = MeshNode({ t }, {}, {}); n.trace = { l += it }; val key = ByteArray(6) { 7 }
        n.frame(byteArrayOf(0x83.toByte())); val text = "secret de la Ion".toByteArray(); n.frame(byteArrayOf(7) + key + byteArrayOf(2, 0) + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt((t / 1000 - 3).toInt()).array() + text)
        check(l.any { it.startsWith("mesaj primit direct") && "octeți" in it && "3 s" in it }) { "$l" }; check(l.none { "secret" in it || "Ion" in it }) }

    @JvmStatic fun main(args: Array<String>) {
        ft991(); yaesu(); ft847(); icom(); hamlib(); ferrite(); follower(iss()); guide(); mesh()
        println("Satellite stations: six protocols, Doppler, key safety, pass guide, mesh log: OK")
    }
    private fun iss() = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").single()
}
