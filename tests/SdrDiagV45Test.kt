package ro.radioiot.control

import kotlin.math.*

/** Receiver diagnostics: identities, EEPROM, tuner ranges, verdicts for healthy and faulty devices, signal levels. Synthetic data only. */
object SdrDiagV45Test {
    private fun eeprom(vid: Int, pid: Int, flags: Int, vararg texts: String): ByteArray { val b = ByteArray(256); b[0] = 0x28; b[1] = 0x32; b[2] = vid.toByte(); b[3] = (vid shr 8).toByte(); b[4] = pid.toByte(); b[5] = (pid shr 8).toByte(); b[6] = 0xa5.toByte(); b[7] = flags.toByte(); b[8] = 2
        var p = 9; for (t in texts) { b[p] = (2 + 2 * t.length).toByte(); b[p + 1] = 3; t.forEachIndexed { i, c -> b[p + 2 + 2 * i] = c.code.toByte() }; p += 2 + 2 * t.length }; return b }
    private fun iq(n: Int, noise: Double, tone: Double, f: Double, dc: Double = 0.0, seed: Long = 3): ByteArray { val r = java.util.Random(seed); val b = ByteArray(2 * n)
        for (k in 0 until n) { val a = 2 * PI * f * k; b[2 * k] = (127.5 + dc + tone * cos(a) + noise * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte(); b[2 * k + 1] = (127.5 + dc + tone * sin(a) + noise * r.nextGaussian()).roundToInt().coerceIn(0, 255).toByte() }; return b }
    private fun sweep(top: Int, from: Int = 25, bad: (Int) -> Boolean = { false }) = (from..top step 25).map { it.toDouble() to if (bad(it)) 0 else 1 }
    private val rtl = SdrCatalog.find(0x0bda, 0x2838)!!
    private fun has(l: List<Finding>, level: Level, part: String) = check(l.any { it.level == level && part in it.title }) { "$level $part missing in $l" }

    @JvmStatic fun main(args: Array<String>) {
        // Identities: old sticks, other receivers, look-alikes.
        check(SdrCatalog.rtlCount == 44) { "RTL sticks: ${SdrCatalog.rtlCount}" }
        for ((v, p) in listOf(0x0bda to 0x2832, 0x0ccd to 0x00a9, 0x1f4d to 0xb803, 0x15f4 to 0x0131)) check(SdrCatalog.isRtl(v, p) && SdrCatalog.find(v, p)!!.test == SdrTest.RTL)
        check(!SdrCatalog.isRtl(0x0bda, 0x2831) && !SdrCatalog.isRtl(0x0bda, 0x8153)); check(SdrCatalog.find(0x0bda, 0x8153, "USB 10/100/1000 LAN") == null) { "A network adapter is not a receiver" }
        check(!SdrCatalog.find(0x0bda, 0x2831)!!.iq); check(!SdrCatalog.find(0x15a4, 0x9016)!!.iq); check(SdrCatalog.find(0x2040, 0xd300)!!.iq); check(SdrCatalog.find(0x1d50, 0x6089)!!.transmits)
        check(SdrCatalog.find(0x1234, 0x5678, "My SDR kit")!!.test == SdrTest.NONE); check(HostInventory.usbHint("", "0ccd:00a9", "").startsWith("RTL-SDR")); check("HF+" in HostInventory.usbHint("", "03eb:800c", ""))

        // The models discussed with the owner, against the notes of the original driver.
        val known = mapOf("0ccd:00d7" to "E4000", "0ccd:00d3" to "E4000", "1b80:d3a8" to "FC0013", "1b80:d393" to "FC0012", "1d19:1101" to "FC2580", "1b80:d3a4" to "FC0013", "1f4d:d286" to "FC0012", "1f4d:c803" to "FC0012", "1f4d:a803" to "FC0012", "1554:5020" to "FC0012", "1b80:d39d" to "FC0012", "1b80:d3af" to "FC0013", "1b80:d398" to "FC0012")
        for ((k, t) in known) { val m = SdrCatalog.find(k.take(4).toInt(16), k.takeLast(4).toInt(16))!!; check(m.expected == t && '#' !in m.name && t in m.about && Tuners.of(Tuners.named(t)).name.endsWith(t)) { "$k $m" } }
        val names = SdrCatalog.models; check(names.first { it.first == "Newsky TV28T" }.third == "E4000 sau R820T" && Tuners.named("E4000 sau R820T") == 0); check(names.none { '#' in it.first } && names.all { it.third.isEmpty() || " sau " in it.third || Tuners.named(it.third) > 0 }) { names.toString() }
        SdrCatalog.find(0x2040, 0xd300)!!.let { check("Hauppauge WinTV 133559 LF" == it.name && it.iq && SdrAdvice.uses(it.spans).any { u -> u.first.name == "APRS" } && SdrAdvice.uses(it.spans).none { u -> "ADS-B" in u.first.name }) }; check(SdrCatalog.find(0x07ca, 0x8591)!!.iq && !SdrCatalog.find(0x07ca, 0x0001)!!.iq)
        SdrMeasure(SdrCatalog.find(0x0ccd, 0x00d7)!!, "0ccd:00d7", tuner = 5, eepromRead = true).let { has(SdrAdvice.findings(it), Level.INFO, "Altă revizie"); check(SdrAdvice.findings(it.copy(tuner = 1)).none { f -> "revizie" in f.title }) }
        SdrMeasure(SdrCatalog.find(0x1b80, 0xd397)!!, "1b80:d397", tuner = 7).let { check(it.model.expected == "TUA9001" && SdrAdvice.verdict(SdrAdvice.findings(it)) == Level.BAD && SdrAdvice.name(it) == "Stick TV cu TUA9001" && SdrAdvice.spans(it).isEmpty() && SdrAdvice.improve(it).size == 1) }

        // EEPROM as written by the stick makers, and damaged ones.
        val good = Eeprom(eeprom(0x0bda, 0x2838, 0x16, "RTLSDRBlog", "Blog V4", "00000001")); check(good.valid && good.id == "0bda:2838" && good.hasSerial && !good.biasForced && good.texts == listOf("RTLSDRBlog", "Blog V4", "00000001"))
        check(Eeprom(eeprom(0x0bda, 0x2838, 0x14, "a", "b", "c")).biasForced); check(Eeprom(ByteArray(256) { -1 }).let { it.blank && !it.valid && it.texts.isEmpty() }); check(good.sha256.length == 64)
        check(Eeprom(eeprom(0x0bda, 0x2838, 0x16).also { it[9] = 200.toByte(); it[10] = 3 }).texts.single().length == 99); val r = java.util.Random(5); repeat(3000) { Eeprom(ByteArray(256).also { b -> r.nextBytes(b); b[0] = 0x28; b[1] = 0x32 }).texts }

        // Ranges, uses and their limits.
        check(Span(24.0, 1766.0).toString() == "24–1766 MHz" && Span(.0005, 31.0).toString() == "0,0005–31 MHz"); check(SdrAdvice.locked(sweep(200) { it == 100 }) == listOf(Span(25.0, 75.0), Span(125.0, 200.0)))
        fun can(t: Int, s: String) = SdrAdvice.uses(Tuners.of(t).spans).firstOrNull { s in it.first.name }?.second
        check(can(1, "ADS-B") == true && can(1, "23 cm") == false && can(1, "banda L") == true); check(can(2, "ADS-B") == null && can(2, "FM") == true); check(can(3, "ADS-B") == true); check(can(4, "FM") == null && can(4, "70 cm") == false && can(4, "868") == true && can(4, "APRS") == null); check(can(5, "banda L") == true && can(5, "2,4 GHz") == null)

        // A healthy V4, a copy with its name, a V4 without a name, and old sticks.
        val fine = SdrMeasure(rtl, "0bda:2838", "RTLSDRBlog", "Blog V4", "00000001", 6, good, true, true, sweep(1750), sweep(1750).filter { it.first >= 1200 }, SdrMeasure.Stream(24_000_000, 0, 5000, 2_400_000), SdrMeasure.Stream(9_600_000, 0, 2000, 2_400_000), listOf(RadioPoint("Radio FM 97", 97.0, 1, IqLevel(-20.0, 0.0, 32.0, false, 400_000.0))), 14.0)
        SdrAdvice.findings(fine).let { check(SdrAdvice.verdict(it) == Level.GOOD) { "$it" }; has(it, Level.GOOD, "Recepția funcționează"); check(it.any { x -> "97,4 MHz" in x.detail }) }; check(SdrAdvice.name(fine) == "RTL-SDR Blog V4" && SdrAdvice.spans(fine).single().from == .5)
        has(SdrAdvice.findings(fine.copy(tuner = 5)), Level.CHECK, "Numele nu se potrivește"); check(SdrAdvice.name(fine.copy(tuner = 5)) != "RTL-SDR Blog V4"); has(SdrAdvice.findings(fine.copy(product = "RTL2838UHIDIR", maker = "Realtek")), Level.INFO, "fără numele")
        val generic = fine.copy(maker = "Realtek", product = "RTL2838UHIDIR", tuner = 5); check(SdrAdvice.name(generic) == "Stick RTL-SDR cu R820T"); has(SdrAdvice.findings(generic), Level.INFO, "Modelul exact"); check(SdrAdvice.spans(generic).single().from == 24.0)
        val old = generic.copy(tuner = 1, sweep = sweep(2200, 50) { it in 1101..1249 }, warm = emptyList()); check("E4000" in SdrAdvice.name(old)); SdrAdvice.findings(old).let { check(SdrAdvice.verdict(it) == Level.GOOD) { "The known E4000 gap is not a fault: $it" } }
        has(SdrAdvice.findings(generic.copy(tuner = 3, sweep = listOf(100.0 to 2))), Level.INFO, "PLL nemăsurabil")

        // Faults are named and none of them passes as good.
        fun bad(m: SdrMeasure, l: Level, s: String) { val f = SdrAdvice.findings(m); has(f, l, s); check(SdrAdvice.verdict(f) == l) { "$s: $f" } }
        bad(fine.copy(sweep = sweep(1750) { it in 400..600 }), Level.BAD, "PLL neblocat"); bad(fine.copy(sweep = sweep(1750) { true }), Level.BAD, "PLL nu se blochează"); bad(fine.copy(sweep = sweep(1750) { it >= 1600 }), Level.CHECK, "PLL neblocat")
        bad(fine.copy(warm = listOf(1700.0 to 0)), Level.CHECK, "PLL pierdut"); bad(fine.copy(eepromSame = false), Level.CHECK, "EEPROM citit diferit"); bad(fine.copy(stream = fine.stream!!.copy(gaps = 40)), Level.BAD, "Pierderi pe USB"); bad(fine.copy(stream = SdrMeasure.Stream(0, 0, 0, 2_400_000)), Level.BAD, "Nu vin date")
        bad(fine.copy(stream = fine.stream.copy(bytes = 15_000_000)), Level.CHECK, "Flux prea lent"); bad(fine.copy(gainRise = .4), Level.CHECK, "Câștigul"); bad(fine.copy(points = listOf(RadioPoint("Radio FM 97", 97.0, 1, IqLevel(-60.0, 0.0, 4.0, false, 0.0)))), Level.CHECK, "Niciun semnal"); bad(fine.copy(points = listOf(RadioPoint("x", 97.0, 1, IqLevel(-90.0, 0.0, 0.0, true, 0.0)))), Level.BAD, "Semnal mort")
        bad(fine.copy(error = "Stickul nu mai trimite date."), Level.BAD, "Test întrerupt"); has(SdrAdvice.findings(fine.copy(single = SdrMeasure.Stream(9_000_000, 25, 2000, 2_400_000))), Level.INFO, "Întreruperi la citirea simplă")

        // HackRF firmware: only official numbers are compared.
        check(SdrAdvice.compare("2024.02.1", "2026.01.3")!! < 0 && SdrAdvice.compare("2026.01.3", "v2026.01.3") == 0 && SdrAdvice.compare("2026.10.1", "2026.9.3")!! > 0); for (x in listOf("git-1234567", "n_260101", "", "2024.02")) check(SdrAdvice.compare(x, "2026.01.3") == null) { x }
        val hack = SdrMeasure(SdrCatalog.find(0x1d50, 0x6089)!!, "1d50:6089", board = "HackRF One", firmware = "2024.02.1", stream = SdrMeasure.Stream(64_000_000, 0, 4000, 8_000_000), shortfalls = 0); bad(hack, Level.CHECK, "Firmware mai vechi"); has(SdrAdvice.findings(hack.copy(firmware = "git-1234567")), Level.INFO, "Firmware"); bad(hack.copy(firmware = "2026.01.3", selfTest = false to "Si5351: FAIL"), Level.BAD, "Autotestul"); bad(hack.copy(firmware = "2026.01.3", shortfalls = 3), Level.CHECK, "HackRF a pierdut")
        check(SdrAdvice.spans(hack.copy(board = "HackRF Pro")).single().from == .1)

        // Signal levels from samples.
        val rate = 2_400_000; IqLevel.of(iq(65536, 4.0, 40.0, .1), rate).let { check(it.peak > 25 && abs(it.peakAt - 240_000) < 5000 && !it.still && it.clipped == 0.0 && abs(it.dbfs - 10 * log10((1600 + 32.0) / 127.5.pow(2))) < .3) { "$it" } }
        IqLevel.of(iq(65536, 4.0, 40.0, -.2), rate).let { check(abs(it.peakAt + 480_000) < 5000) }; for (s in 1L..20L) IqLevel.of(iq(65536, 6.0, 0.0, 0.0, 12.0, s), rate).let { check(it.peak < 6) { "Noise with an offset looks like a signal: $it" } }
        check(IqLevel.of(ByteArray(65536) { 127 }, rate).still); check(IqLevel.of(iq(65536, 90.0, 0.0, 0.0), rate).clipped > .1)

        // The report hides most of the serial number and states its limits.
        SdrAdvice.report(fine.copy(serial = "AB12345678"), "2026.01.3", "26.12.2026").let { check("AB1234" !in it && "…5678" in it && "fără scriere în EEPROM" in it && good.sha256 in it && "dBFS" in it) }
        for (t in 0..6) check(SdrAdvice.improve(generic.copy(tuner = t)).size >= 5); check(SdrAdvice.improve(SdrMeasure(SdrCatalog.find(0x15a4, 0x9016)!!, "15a4:9016")).size == 1)
        println("PASS: receiver diagnostics v0.45")
    }
}
