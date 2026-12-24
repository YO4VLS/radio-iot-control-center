package ro.radioiot.control

/** v0.37: all packets below are synthetic. */
object ScanV37Test {
    private fun near(a: Double?, b: Double, e: Double = 1e-6) = a != null && kotlin.math.abs(a - b) < e
    private fun put32(b: ByteArray, o: Int, v: Int) { for (k in 0..3) b[o + k] = (v ushr (8 * k)).toByte() }
    private fun put16(b: ByteArray, o: Int, v: Int) { b[o] = v.toByte(); b[o + 1] = (v ushr 8).toByte() }
    private fun basic(id: String, idType: Int = 1) = ByteArray(25).also { it[0] = 0x02; it[1] = (idType shl 4 or 2).toByte(); id.toByteArray().copyInto(it, 2) }
    private fun location(lat: Double, lon: Double, flags: Int = 0x22, dir: Int = 10, speed: Int = 40) = ByteArray(25).also { it[0] = 0x12; it[1] = flags.toByte(); it[2] = dir.toByte(); it[3] = speed.toByte(); it[4] = (-4).toByte()
        put32(it, 5, (lat * 1e7).toInt()); put32(it, 9, (lon * 1e7).toInt()); put16(it, 15, 2300); put16(it, 17, 2160) }
    private fun system(lat: Double, lon: Double) = ByteArray(25).also { it[0] = 0x42; it[1] = 1; put32(it, 2, (lat * 1e7).toInt()); put32(it, 6, (lon * 1e7).toInt()) }
    private fun operator(id: String) = ByteArray(25).also { it[0] = 0x52; id.toByteArray().copyInto(it, 2) }
    private fun ble(m: ByteArray) = byteArrayOf(0x0d, 7) + m
    private fun pack(vararg m: ByteArray) = byteArrayOf(0xf2.toByte(), 25, m.size.toByte()) + m.reduce { a, b -> a + b }

    private fun drones() {
        val b = DroneBook()
        check(b.bluetooth("A", ble(basic("TEST0000000000000001")), -70, 1000) && b.bluetooth("A", ble(location(45.5, 25.25)), -68, 2000))
        val d = b.list().single()
        check(d.id == "TEST0000000000000001" && d.idKind == "număr de serie" && d.type == "Elicopter sau multicopter" && d.status == "în zbor") { "${d.id} ${d.type} ${d.status}" }
        check(near(d.lat, 45.5) && near(d.lon, 25.25) && near(d.altitude, 150.0) && near(d.height, 80.0) && d.heightAbove == "față de decolare" && near(d.speed, 10.0) && near(d.climb, -2.0) && d.course == 190)
        check(b.bluetooth("A", ble(location(0.0, 0.0, 0x21, 181, 255)), -60, 3000)); check(d.lat == null && d.speed == null && d.trail.size == 1) { "Unknown values must stay unknown" }
        check(b.bluetooth("A", ble(location(45.5, 25.26, 0x23, 181, 100)), -60, 3500)); check(d.course == null && near(d.speed, 138.75))
        // The same serial through Wi-Fi is the same drone; a pack carries several messages.
        val e = byteArrayOf(0xfa.toByte(), 0x0b, 0xbc.toByte(), 0x0d, 3) + pack(basic("TEST0000000000000001"), location(45.51, 25.27), system(45.49, 25.2), operator("ROUexample"))
        check(b.wifi("B", e, -80, 4000)); check(b.size == 1); val w = b.list().single()
        check(w.via == setOf("Wi-Fi", "Bluetooth") && near(w.pilotLat, 45.49) && w.pilotKind == "Pilot" && w.operatorId == "ROUexample") { "${w.via} ${w.pilotKind}" }
        check(!b.bluetooth("C", byteArrayOf(0x0d, 1, 2), -60, 1) && !b.bluetooth("C", ByteArray(27), -60, 1) && !b.wifi("C", e.copyOf(60), -60, 1) && !b.wifi("C", byteArrayOf(0, 0x50, 0xf2.toByte(), 4, 1, 2), -60, 1)) { "Damaged data accepted" }
        check(!b.bluetooth("C", ble(pack(pack(basic("X")).copyOf(25))), -60, 1)) { "Nested packs are not valid" }
        val r = java.util.Random(4); repeat(3000) { val x = ByteArray(r.nextInt(260)); r.nextBytes(x); if (x.isNotEmpty()) x[0] = 0x0d; b.bluetooth("R${it % 20}", x, -50, 5); if (x.size > 4) { e.copyInto(x, 0, 0, 4); b.wifi("R", x, -50, 5) } }
        println("Remote ID messages, packs, unknown values, damaged data: OK")
    }
    private fun rec(tnf: Int, type: String, d: ByteArray, first: Boolean = true, last: Boolean = true) = byteArrayOf(((if (first) 0x80 else 0) or (if (last) 0x40 else 0) or 0x10 or tnf).toByte(), type.length.toByte(), d.size.toByte()) + type.toByteArray() + d
    private fun nfc() {
        val text = byteArrayOf(2) + "roBună ziua".toByteArray(); val uri = byteArrayOf(4) + "example.org/a".toByteArray()
        val m = NfcRead.parse(rec(1, "T", text, last = false) + rec(1, "U", uri, first = false))
        check(m[0] == NfcRead.Item("Text", "Bună ziua") && m[1].link == "https://example.org/a") { "$m" }
        check(NfcRead.parse(rec(1, "Sp", rec(1, "U", uri))).single().link == "https://example.org/a")
        check(NfcRead.parse(rec(1, "U", byteArrayOf(5) + "+40000".toByteArray())).single().let { it.kind == "Număr de telefon" && it.link == null })
        check(NfcRead.parse(rec(2, "application/vnd.wfa.wsc", "secret".toByteArray())).single().let { it.kind == "Rețea Wi-Fi" && "secret" !in it.text }) { "Wi-Fi password must not be shown" }
        check(NfcRead.parse(rec(1, "U", byteArrayOf(0) + "javascript:alert(1)".toByteArray())).single().link == null) { "Only web links may be opened" }
        val long = ByteArray(300) { 65 }; val big = byteArrayOf(0xc1.toByte(), 1, 0, 0, 1, 45) + "T".toByteArray() + byteArrayOf(0) + long; check(NfcRead.parse(big).single().text.length == 300)
        check(NfcRead.parse(ByteArray(0)).isEmpty() && NfcRead.parse(byteArrayOf(0xc1.toByte(), 1, 0x7f, -1, -1, -1, 84)).isEmpty())
        val r = java.util.Random(5); repeat(3000) { val x = ByteArray(r.nextInt(80)); r.nextBytes(x); NfcRead.parse(x) }
        check(NfcRead.family(setOf("NfcA", "MifareClassic")).startsWith("MIFARE Classic") && NfcRead.family(setOf("NfcA", "IsoDep"), 0x20).startsWith("Card cu procesor") && NfcRead.family(setOf("NfcA", "Ndef"), 0).startsWith("Etichetă NTAG") && NfcRead.family(setOf("NfcV")).startsWith("Etichetă ISO 15693"))
        println("NFC text, links, smart posters, hidden Wi-Fi password, card families: OK")
    }
    private fun bluetooth() {
        check(BtClassic.kind(0x240404) == "Căști cu microfon" && BtClassic.kind(0x5a020c) == "Telefon smart" && BtClassic.kind(0x2c010c) == "Laptop" && BtClassic.kind(0x002540) == "Tastatură" && BtClassic.kind(0x040680) == "Imprimantă" && BtClassic.kind(0x240420) == "Sistem audio auto" && BtClassic.kind(0x1f00) == null && BtClassic.kind(0) == null)
        val s = BleSeen("02:00:00:00:00:01"); s.classic = true; s.deviceClass = 0x240414; check(BleAds.identify(s).kind == "Boxă")
        fun p(c: Boolean, h: Boolean, a: Boolean, r: Boolean) = BtClassic.presence(c, h, a, r).word
        check(p(true, false, true, false) == "conectat" && p(false, true, false, false) == "în apropiere" && p(false, false, true, true) == "în apropiere" && p(false, false, true, false) == "nu răspunde" && p(false, false, false, false) == "neverificat")
        check(BtClassic.radio(true, true) == "Classic + BLE" && BtClassic.radio(false, true) == "BLE")
        println("Bluetooth class, presence of paired devices: OK")
    }
    /** Noise plus optional signals; [on] gives, per spectrum, the MHz (inside the 14 MHz window) that carry a signal. */
    private fun spectra(r: java.util.Random, n: Int = 64, on: (Int) -> IntRange?) = List(n) { t -> val k = on(t)
        FloatArray(1024) { i -> val mhz = Math.floor((i - 512) / 51.2).toInt() + 7; val dc = if (i in 510..514) 40f else 0f; -75f + (r.nextGaussian() * 4).toFloat() + dc + if (k != null && mhz in k) 30f else 0f } }
    private fun band() {
        val r = java.util.Random(9); val quiet = Band24(); check(!quiet.ready); repeat(3) { for (w in 0..5) quiet.add(w, spectra(r) { null }) }
        check(quiet.ready && quiet.bluetoothBand() < .01f && quiet.freeBluetoothChannels() == 79 && "Banda este liberă:" in quiet.verdict()) { quiet.verdict() }
        // Wi-Fi like traffic half of the time in the first two windows (2400-2427), a hopping narrow signal elsewhere.
        val b = Band24(); repeat(12) { for (w in 0..5) b.add(w, spectra(r) { t -> if (w < 2) (if (t % 2 == 0) 0..13 else null) else if (t % 8 == 0) (t / 8 + w).let { it..it } else null }) }
        check(b.wifi(1) in .42f..0.58f && b.wifi(11) < .06f) { "ch1 ${b.wifi(1)} ch11 ${b.wifi(11)}" }
        check(b.wideShare() in .12f..0.2f && b.narrowShare() in .06f..0.11f) { "wide ${b.wideShare()} narrow ${b.narrowShare()}" }
        check(b.freeBluetoothChannels() in 50..53 && b.advertising(37) > .4f) { "${b.freeBluetoothChannels()}" }
        // A window that is never quiet must not hide itself: the other windows give the noise.
        val full = Band24(); repeat(4) { for (w in 0..5) full.add(w, spectra(r) { if (w == 3) 0..13 else null }) }; check(full.duty[45] > .9f) { "${full.duty[45]}" }
        val dead = Band24(); dead.add(0, listOf(FloatArray(1024) { -160f })); check(!dead.ready && dead.duty.all { it == 0f })
        val loud = Band24(); repeat(20) { loud.add(0, spectra(r, 4) { null }, .05) }; check(loud.overload)
        check(Band24.centers.first() == 2_407_000_000L && Band24.centers.last() == 2_477_000_000L && Band24.wifiCenter(6) == 2437)
        println("2.4 GHz airtime, wide and narrow signals, noise level, overload: OK")
    }
    private fun guard() {
        fun sky(v: Double, n: Int = 14) = List(n) { v - it * .5 }
        val g = GnssGuard(); var t = 1000L; fun run(s: Int, c: List<Double>, agc: Double?) { repeat(s) { t += 1000; g.add(t, c, agc) } }
        run(10, sky(42.0), 40.0); check(g.state == GnssGuard.State.LEARNING); run(20, sky(42.0), 40.0); check(g.state == GnssGuard.State.NORMAL)
        run(3, sky(25.0), 40.0); check(g.state == GnssGuard.State.NORMAL) { "Short fades are normal" }; run(5, sky(25.0), 40.0); check(g.state == GnssGuard.State.DROP)
        run(5, sky(42.0), 40.0); check(g.state == GnssGuard.State.NORMAL); run(8, sky(22.0, 6), 32.0); check(g.state == GnssGuard.State.SUSPECT && "nu o dovadă" in g.text())
        run(3, sky(42.0), 40.0); run(8, emptyList(), null); check(g.state == GnssGuard.State.DROP) { "No satellites at all" }
        run(320, emptyList(), null); check(g.state == GnssGuard.State.LEARNING) { "Staying indoors is not a permanent alarm" }
        val weak = GnssGuard(); repeat(60) { weak.add(it * 1000L + 1, sky(20.0), null) }; check(weak.state == GnssGuard.State.LEARNING)
        run(30, sky(42.0), 40.0); t += 60_000; run(1, sky(10.0), 20.0); check(g.state == GnssGuard.State.LEARNING) { "A pause starts again" }
        println("Satellite signal loss: roof versus possible interference: OK")
    }
    @JvmStatic fun main(args: Array<String>) { drones(); nfc(); bluetooth(); band(); guard() }
}
