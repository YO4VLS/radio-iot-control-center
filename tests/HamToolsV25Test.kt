package ro.radioiot.control

import java.io.File
import java.nio.file.Files
import kotlin.math.*

/** v0.25: locators, RF formulas, ADIF log, receiver memories, complete log export and TX test signal. */
object HamToolsV25Test {
    private fun near(a: Double, b: Double, e: Double) = check(abs(a - b) <= e) { "$a != $b" }
    private fun fails(f: () -> Unit) = check(runCatching(f).exceptionOrNull() is IllegalArgumentException)

    private fun math() {
        // Published example: W1AW, 41.714775 N 72.727260 W = FN31pr.
        check(HamMath.locator(41.714775, -72.727260) == "FN31PR")
        check(HamMath.locator(0.0, 0.0, 2) == "JJ00" && HamMath.locator(-90.0, -180.0) == "AA00AA" && HamMath.locator(90.0, 180.0) == "RR99XX")
        for (l in listOf("KN44", "FN31PR", "JJ00AA", "RR99XX", "KN44HD12")) { val (a, b) = HamMath.center(l); check(HamMath.locator(a, b, l.length / 2) == l) { l } }
        listOf("", "KN4", "ZZ00", "KN44ZZ", "KN44H").forEach { check(!HamMath.validLocator(it)) { it } }; fails { HamMath.center("X") }
        near(HamMath.wattsToDbm(1.0), 30.0, 1e-9); near(HamMath.dbmToWatts(37.0), 5.01, .01); near(HamMath.wavelength(145.5), 2.0604, .001)
        val s = HamMath.swr(2.0); near(s.returnLoss, 9.54, .01); near(s.reflectedPercent, 11.11, .01); near(s.mismatchLoss, .512, .001)
        check(HamMath.swr(1.0).returnLoss.isInfinite()); fails { HamMath.swr(.5) }; fails { HamMath.wattsToDbm(0.0) }
        near(HamMath.pathLoss(1.0, 100.0), 72.45, .01); near(HamMath.fresnel(10.0, 299.792458), 50.0, .01); near(HamMath.horizon(100.0, 0.0), 41.2, .1)
    }

    private fun qso(call: String, time: String = "120000", name: String = "") = Adif.create(call, "145,5", "FM", "59", "59", "20261222", time, "KN44hd", name, "a <EOR> b", "N0CALL", "KN44")
    private fun adif() {
        check(Adif.band(145.5) == "2m" && Adif.band(439.075) == "70cm" && Adif.band(7.1) == "40m" && Adif.band(100.0) == null)
        val a = qso("n1call/p", name = "Ștefan")
        check(a.call == "N1CALL/P" && a["GRIDSQUARE"] == "KN44HD" && a["FREQ"] == "145.500000")
        val back = Adif.parse(Adif.write(listOf(a), "0.25.0", false))
        check(back.contacts == listOf(a) && back.skipped == 0) { back }
        val ex = Adif.write(listOf(a), "0.25.0", true)
        check("<NAME:6>Stefan" in ex && ex.all { it.code < 127 })
        val dmr = Adif.create("N1CALL", "438.8", "DMR", "", "", "20261222", "1200", "", "", "", "", "")
        check(dmr["MODE"] == "DIGITALVOICE" && dmr["SUBMODE"] == "DMR" && dmr.modeName == "DMR" && "RST_SENT" !in dmr.fields)
        val foreign = Adif.parse("header <EOH><call:6:S>N2CALL<qso_date:8>20260101<time_on:4>0102<x_app:3>abc<eor><call:5>N3BAD<eor><call:6>N4")
        check(foreign.contacts.single()["X_APP"] == "abc" && foreign.skipped == 2) { foreign }
        listOf("", "12", "ABC", "N1 CALL").forEach { c -> fails { qso(c) } }
        fails { Adif.create("N1CALL", "100", "FM", "", "", "20261222", "1200", "", "", "", "", "") }

        val dir = Files.createTempDirectory("qso").toFile()
        try {
            val f = File(dir, "x/log.adi"); val store = QsoStore(f); check(store.load().isEmpty())
            val merged = QsoStore.merge(listOf(a), listOf(a, qso("N5CALL", "130000")))
            check(merged.map { it.call } == listOf("N5CALL", "N1CALL/P"))
            store.save(listOf(a), "1"); store.save(merged, "1"); check(store.load() == merged)
            check(f.delete() && store.load() == listOf(a)) { "Previous copy not recovered" }
        } finally { dir.deleteRecursively() }
    }

    private fun receiver() {
        val a = SdrMemory("Repetor | local", 439075000, RxMode.NFM); val b = SdrMemory("FM", 102700000, RxMode.WFM)
        check(SdrMemory.parse(SdrMemory.format(listOf(b, a))) == listOf(b, a))
        check(SdrMemory.parse("x|NFM|a\n1|NFM|a\n145500000|BAD|a\n\n145500000|NFM|").single().name == "145.500 000")
        check(SdrMemory.add(listOf(a), a.copy(name = "Nou")).single().name == "Nou" && SdrMemory.add(listOf(a), b) == listOf(b, a))
        check(AppLog.forClipboard("abc") == "abc")
        val cut = AppLog.forClipboard((1..1000).joinToString("\n") { "line $it" }, 100)
        check(cut.startsWith("[") && cut.lines()[1] == "line 1" && cut.lines().drop(1).all { it.startsWith("line ") }) { cut }
    }

    /** The bench signal must be continuous between blocks, stay weak and be heard as 1 kHz in NFM. */
    private fun tone() {
        val iq = HackRfTxTest.iqBlock(); check(iq.size == 64000 && iq.all { abs(it.toInt()) <= 12 })
        check((0 until 48000).all { iq[it] == iq[it + 16000] })
        val rx = SdrDemodulator(HackRfTxTest.RATE, RxMode.NFM, 10000.0)
        val unsigned = ByteArray(iq.size) { (iq[it].toInt() xor 0x80).toByte() }
        var pcm = shortArrayOf(); repeat(30) { pcm += rx.process(unsigned, 1f) }
        val x = pcm.drop(pcm.size / 2)
        fun power(hz: Double): Double { var c = 0.0; var s = 0.0; x.forEachIndexed { i, v -> c += v * cos(2 * PI * hz * i / 48000); s += v * sin(2 * PI * hz * i / 48000) }; return c * c + s * s }
        check(power(1000.0) > 100 * maxOf(power(400.0), power(1700.0), power(2500.0))) { "1 kHz tone not dominant" }
    }

    @JvmStatic fun main(args: Array<String>) {
        math(); adif(); receiver(); tone()
        println("PASS v0.25: locators, RF formulas, ADIF log, SDR memories, complete log export and TX test tone")
    }
}
