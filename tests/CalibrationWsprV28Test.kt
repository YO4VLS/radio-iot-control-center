package ro.radioiot.control

import kotlin.math.*

/** v0.28: oscillator calibration, continuous Doppler, WSPR reception and contact editing. */
object CalibrationWsprV28Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    private val random = java.util.Random(28)

    /** Unsigned I/Q of a carrier received with an oscillator off by [error] while [applied] PPM is already corrected. */
    private fun receive(carrier: Double, center: Long, rate: Int, error: Double, applied: Double, seconds: Double, level: Double = .2): Sequence<ByteArray> {
        val lo = FreqCorrection.command(center, applied) * (1 + error / 1e6); val w = 2 * PI * (carrier - lo) / (rate * (1 + error / 1e6)); var n = 0L
        return generateSequence { if (n > seconds * rate) null else ByteArray(16384).also { b -> for (i in 0 until 8192) { val p = w * n++; b[2 * i] = (127.5 + 127 * level * cos(p) + random.nextGaussian() * 12).roundToInt().coerceIn(0, 255).toByte(); b[2 * i + 1] = (127.5 + 127 * level * sin(p) + random.nextGaussian() * 12).roundToInt().coerceIn(0, 255).toByte() } } }
    }
    private fun calibrate(hz: Long, error: Double, applied: Double): Double {
        val rate = 2_048_000; val center = hz - rate / 8; val m = FrequencyMeter(rate, center, hz)
        for (b in receive(hz.toDouble(), center, rate, error, applied, 12.0)) { m.feed(b); if (m.done) break }
        require(m.done && m.steady()) { "FAIL: meter did not settle, ${m.results}" }
        return FreqCorrection.solve(hz.toDouble(), center.toDouble(), m.measured(), applied)
    }

    /** Mean frequency of the transmitted I/Q in the block starting at [from], Hz from the tuned frequency. */
    private fun offset(iq: ByteArray, from: Int, n: Int): Double { var re = 0.0; var im = 0.0; for (k in from until from + n - 1) { val a = iq[2 * k].toDouble(); val b = iq[2 * k + 1].toDouble(); val c = iq[2 * k + 2].toDouble(); val d = iq[2 * k + 3].toDouble(); re += c * a + d * b; im += d * a - c * b }; return atan2(im, re) * TxModulator.RATE / 2 / PI }

    @JvmStatic fun main(args: Array<String>) {
        check("PPM command round trip", abs(FreqCorrection.command(432_000_000, 20.0) * (1 + 20e-6) - 432e6) < 1 && FreqCorrection.command(14_097_100, 0.0) == 14_097_100L)
        check("PPM text accepts comma, empty and refuses nonsense", FreqCorrection.parse("-3,25") == -3.25 && FreqCorrection.parse("") == 0.0 && FreqCorrection.parse("x") == null && FreqCorrection.parse("400") == null)
        for ((hz, error, applied) in listOf(Triple(15_000_000L, 12.3, 0.0), Triple(432_000_000L, -18.7, 0.0), Triple(432_000_000L, 7.4, 5.0))) { val got = calibrate(hz, error, applied); check("Calibration at ${hz / 1000000} MHz: %.3f PPM for %.1f".format(got, error), abs(got - error) < if (hz < 100_000_000) .05 else .02) }
        val quiet = FrequencyMeter(2_048_000, 99_744_000, 100_000_000); for (b in receive(100e6, 99_744_000, 2_048_000, 0.0, 0.0, 4.0, 0.0)) quiet.feed(b); check("Noise alone gives no calibration", quiet.results.isEmpty() && quiet.weak > 0)
        check("Reference outside the band or on the receiver's own centre signal is refused", FrequencyMeter.refusal(2_048_000, 100_000_000, 102_000_000) != null && FrequencyMeter.refusal(2_048_000, 100_000_000, 100_000_100) != null && FrequencyMeter.refusal(2_048_000, 99_744_000, 100_000_000) == null)

        // Published SGP4 verification orbit; a pass is searched for, so no real station position is involved.
        val orbit = OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").first()
        val sgp = Sgp4(orbit); val pass = SatMath.passes(sgp, orbit.epochMs, 48, 45.0, 25.0, 30.0).first(); val hz = 145_990_000L; val sat = SatTrack("ISS", 145_800_000, sgp, 45.0, 25.0)
        check("Uplink offset is opposite to the downlink one", sat.receive(pass.start + 60000, 145_800_000) > 1000 && sat.transmit(pass.start + 60000, hz) < -1000 && sat.transmit(pass.end - 60000, hz) > 1000)
        check("Receive correction is off below the horizon and on other frequencies", sat.receive(pass.start - 600000, 145_800_000) == 0.0 && sat.receive(pass.top, 144_800_000) == 0.0)
        for (m in listOf(TxModulation.FM, TxModulation.CARRIER, TxModulation.AM)) {
            val tx = TxModulator(m, drift = { t -> sat.transmit(pass.top + (t * 1000).toLong(), hz) }); val audio = FloatArray(9600) { if (m == TxModulation.CARRIER) 1f else 0f }; var worst = 0.0
            for (s in 0 until 20) { val iq = tx.process(audio); val want = sat.transmit(pass.top + s * 200L + 100, hz); if (s > 0) worst = max(worst, abs(offset(iq, 0, iq.size / 2) - want)) }
            check("$m follows Doppler through the closest approach within %.1f Hz".format(worst), worst < 5) }
        val still = TxModulator(TxModulation.USB).process(TxSignals.tone(1000.0, .2)); val zero = TxModulator(TxModulation.USB, drift = { 0.0 }).process(TxSignals.tone(1000.0, .2)); check("Zero Doppler changes nothing audible", still.indices.all { abs(still[it] - zero[it]) <= 2 })
        val plan = HackRfTx.Plan(hz, TxModulation.FM, 0, false, 180, sat = sat); check("Doppler plan inside the band is accepted, the range covers the pass", plan.refusal(pass.top) == null && plan.drift(pass.top).let { it.start < it.endInclusive - 1000 })
        check("Doppler that leaves the band is refused", HackRfTx.Plan(145_993_000, TxModulation.FM, 0, false, 60, sat = sat).refusal(pass.end - 60000) != null && HackRfTx.Plan(145_993_000, TxModulation.FM, 0, false, 60).refusal() == null)
        check("Invalid PPM blocks transmission", HackRfTx.Plan(hz, TxModulation.FM, 0, false, 60, ppm = 500.0).refusal() != null)
        run { val rate = 2_048_000; val d = SdrDemodulator(rate, RxMode.USB, 256000.0); var n = 0L; fun block(f: Double) = ByteArray(rate / 5) { i -> val p = 2 * PI * f * (n + i / 2) / rate; (127.5 + 60 * if (i % 2 == 0) cos(p) else sin(p)).roundToInt().toByte() }.also { n += rate / 10 }
            fun pitch(p: ShortArray): Double { var c = 0; for (i in 1 until p.size) if (p[i - 1] < 0 && p[i] >= 0) c++; return c * 48000.0 / p.size }
            repeat(3) { d.process(block(257000.0)) }; val a = pitch(d.process(block(257000.0))); d.shift(500.0); d.process(block(257000.0)); val b = pitch(d.process(block(257000.0))); check("Receiver shift moves a 1000 Hz note to 500 Hz (%.0f, %.0f)".format(a, b), abs(a - 1000) < 15 && abs(b - 500) < 15) }

        wspr(); contacts()
    }

    private fun wspr() {
        fun noise(n: Int, level: Double) = ShortArray(n) { (random.nextGaussian() * level).roundToInt().coerceIn(-32000, 32000).toShort() }
        fun add(p: ShortArray, a: FloatArray, at: Int, gain: Double) { for (i in a.indices) p[at + i] = (p[at + i] + a[i] * gain).roundToInt().coerceIn(-32767, 32767).toShort() }
        val audio = noise(48000 * 120, 3000.0)
        // Noise of 3000 rms over 24 kHz; the weaker station is about -24 dB in 2500 Hz.
        add(audio, TxSignals.wspr("YO4XYZ", "KN44", 23, 1450.0), 48000, 900.0); add(audio, TxSignals.wspr("K1ABC", "FN42", 37, 1453.0), 62000, 110.0); add(audio, TxSignals.wspr("DL1ABC", "JO62", 30, 1540.0), 40000, 130.0)
        val found = WsprRx.decodeAudio(audio); found.forEach { println(WsprRx.line(it, 14_095_600, "KN44")) }
        check("WSPR: three stations, one of them under a strong neighbour", found.map { it.message }.toSet() == setOf("YO4XYZ KN44 23", "K1ABC FN42 37", "DL1ABC JO62 30"))
        check("WSPR: tone and start time", found.first { it.call == "YO4XYZ" }.let { abs(it.audioHz - 1450) < .3 && abs(it.dt) < .1 })
        check("WSPR: distance and radio frequency in the log line", WsprRx.line(found.first { it.call == "YO4XYZ" }, 14_095_600, "KN44").let { "14.09705" in it && "0 km" in it })
        check("WSPR: noise produces no station", WsprRx.decodeAudio(noise(48000 * 120, 3000.0)).isEmpty())

        // The live path: arbitrary blocks, clock alignment, one result per interval.
        val slots = ArrayList<Pair<Long, List<WsprSpot>>>(); val w = WsprWindows { r, i, t -> slots.add(t to WsprRx.decode(r, i)) }; val from = 1_200_000_000_000L - 7000; var at = 0; val stream = ShortArray(48000 * 7) + audio
        while (at < stream.size) { val n = min(3000 + random.nextInt(2000), stream.size - at); w.feed(stream.copyOfRange(at, at + n), from + (at + n) * 1000L / 48000); at += n }
        check("WSPR live: interval aligned to the clock and decoded", slots.size == 1 && slots[0].first == 1_200_000_000_000L && slots[0].second.size == 3)

        fun bits(call: String, grid: String, dbm: Int) = TxSignals.wsprSymbols(call, grid, dbm).size == 162
        check("WSPR encoder still valid", bits("K1ABC", "FN42", 37))
        val base = 0L.let { var n = 36L; n = n * 36 + 20; n = n * 10 + 1; for (c in "ABC") n = n * 27 + (c - 'A'); n } // " K1ABC"
        fun word(m: Long) = (base shl 22) or m
        check("WSPR compound callsigns", WsprRx.message(word((60000L + 25 - 32768) * 128 + 37 + 2 + 64))?.first == "K1ABC/P" && WsprRx.message(word((25L * 37 * 37 + 19 * 37 + 4 - 32768) * 128 + 37 + 2 + 64))?.first == "PJ4/K1ABC")
        check("WSPR code above the largest legal power is refused", WsprRx.message(word(100L * 128 + 64 + 63)) == null && WsprRx.message(word(100L * 128 + 64 + 60)) != null)
        val llr = DoubleArray(162) { random.nextGaussian() }; check("Fano decoder gives up on noise", WsprRx.fano(llr, 20000) == null)
    }

    private fun contacts() {
        val old = Qso(linkedMapOf("CALL" to "YO4XYX", "QSO_DATE" to "20261220", "TIME_ON" to "101530", "TIME_OFF" to "101700", "BAND" to "20m", "FREQ" to "14.074000", "MODE" to "FT8", "DXCC" to "275", "APP_OTHER" to "keep", "TX_PWR" to "50"))
        val other = Qso(linkedMapOf("CALL" to "DL1ABC", "QSO_DATE" to "20261221", "TIME_ON" to "0900", "BAND" to "40m", "MODE" to "JT65")); val log = listOf(other, old)
        fun edit(q: Qso, call: String = q.call, date: String = QsoEdit.date(q), time: String = QsoEdit.time(q), mhz: String = q["FREQ"], mode: String? = QsoEdit.modeLabel(q), grid: String = "") = QsoEdit.apply(q, call, date, time, mhz, mode, "-10", "-12", grid, "Ștefan", "")
        val same = edit(old); check("Unknown fields and seconds survive an edit", same["APP_OTHER"] == "keep" && same["TX_PWR"] == "50" && same["TIME_ON"] == "101530" && same["DXCC"] == "275" && same["TIME_OFF"] == "101700" && same["NAME"] == "Ștefan")
        val fixed = edit(old, call = "yo4xyz", mhz = "7,074", time = "9:05", mode = "FT4"); check("Corrected callsign, band, mode and time", fixed.call == "YO4XYZ" && fixed["BAND"] == "40m" && fixed.modeName == "FT4" && fixed["TIME_ON"] == "0905" && fixed["DXCC"].isEmpty() && fixed["TIME_OFF"].isEmpty())
        val jt = edit(other); check("A mode or band unknown to the form is preserved", jt["MODE"] == "JT65" && jt["BAND"] == "40m" && jt["FREQ"].isEmpty())
        check("Invalid edits are refused", listOf({ edit(old, date = "31.02.2026") }, { edit(old, time = "25:00") }, { edit(old, call = "??") }, { edit(old, grid = "ZZ99") }, { edit(old, mhz = "13") }).all { runCatching(it).isFailure })
        val next = QsoEdit.replace(log, old, edit(old, date = "22.12.2026")); check("Edited contact is replaced and sorted", next.size == 2 && next.first()["QSO_DATE"] == "20261222")
        check("Edit cannot create a duplicate", runCatching { QsoEdit.replace(log, old, Qso(other.fields)) }.isFailure)
        check("Edited log survives a round trip", Adif.parse(Adif.write(next, "0.28.0", false)).contacts.map { it.fields } == next.map { it.fields })
    }
}
