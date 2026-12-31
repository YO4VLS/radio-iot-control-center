package ro.radioiot.control

import kotlin.math.*
import java.util.Random

/** Simulated bands: noise, DAB blocks, television channels and narrow signals put together from small pictures. */
object PanoScanV76Test {
    private val r = Random(7)
    /** Averaged picture of 2048 levels; [power] gives the power density over the noise at one frequency. */
    private fun picture(center: Long, rate: Int, power: (Double) -> Double) = FloatArray(2048) { i -> val hz = center - rate / 2.0 + (i + .5) * rate / 2048; val x = abs(hz - center) / rate
        val pass = if (x > .42) 10.0.pow(-(x - .42) * 20) else 1.0; val noise = 1 + r.nextGaussian() * .3
        (10 * log10(1e-7 * pass * (1 + power(hz)) * max(.1, noise)) + if (abs(i - 1024) < 2) 30 else 0).toFloat() }
    private fun scan(low: Long, high: Long, rate: Int, centers: List<Long>, n: Int = 2, power: (Double) -> Double) = PanoScan(low, high).also { s -> centers.forEach { c -> s.add(List(n) { picture(c, rate, power) }, c, rate) } }
    private fun block(ch: WideChannel, db: Double, hz: Double) = if (abs(hz - ch.center) < ch.width / 2) 10.0.pow(db / 10) else 0.0

    @JvmStatic fun main(args: Array<String>) {
        val dab = PanoScan.dab; check(dab.size == 38 && dab.first().name == "5A" && dab[28].name == "12A" && dab[28].center == 223_936_000L && dab.last().name == "13F" && dab.last().center == 239_200_000L && dab[31].name == "12D")
        check(PanoScan.tv.size == 28 && PanoScan.tv.last().let { it.name == "48" && it.center == 690_000_000L })
        for (rate in listOf(2_400_000, 20_000_000)) for ((a, b) in listOf(470_000_000L to 694_000_000L, 100_000_000L to 108_000_000L)) { val p = PanoScan.plan(a, b, rate); check(p.first() - rate * PanoScan.EDGE < a && p.last() + rate * PanoScan.EDGE > b && p.zipWithNext().all { (x, y) -> y - x <= rate * .7 + 1 }) { "Gap in the plan" } }
        check(PanoScan.plan(470_000_000, 694_000_000, 2_400_000).size == 134 && PanoScan.plan(470_000_000, 694_000_000, 20_000_000).size == 16)

        val band = PanoSearch.DAB; val on = mapOf("5A" to 12.0, "8B" to 6.0, "12A" to 25.0, "12B" to 9.0, "13F" to 12.0)
        val air: (Double) -> Double = { hz -> dab.sumOf { c -> on[c.name]?.let { block(c, it, hz) } ?: 0.0 } + (if (abs(hz - 199_360_000) < 8_000) 1e5 else 0.0) }
        val s = scan(band.low, band.high, 2_400_000, dab.map { it.center }, 4, air); val got = s.channels(dab).map { it.channel.name }
        check(got == on.keys.toList()) { "DAB blocks: $got" }; val strong = s.channels(dab).first { it.channel.name == "12A" }; check(strong.db in 20f..27f) { "Level ${strong.db}" }
        check(scan(band.low, band.high, 2_400_000, dab.map { it.center }) { 0.0 }.channels(dab).isEmpty()) { "Noise taken for DAB" }
        // The same band with a wide receiver.
        check(scan(band.low, band.high, 10_000_000, PanoScan.plan(band.low, band.high, 10_000_000), 4, air).channels(dab).map { it.channel.name } == on.keys.toList())

        val tv = PanoSearch.TV; val up = mapOf("21" to 20.0, "30" to 10.0, "31" to 14.0, "48" to 8.0)
        for (rate in listOf(2_400_000, 20_000_000)) { val t = scan(tv.low, tv.high, rate, PanoScan.plan(tv.low, tv.high, rate)) { hz -> PanoScan.tv.sumOf { c -> up[c.name]?.let { block(c, it, hz) } ?: 0.0 } }
            check(t.channels(PanoScan.tv).map { it.channel.name } == up.keys.toList()) { "TV at $rate: ${t.channels(PanoScan.tv).map { it.channel.name to it.db }}" }
            val f = t.frame(); check(f.size == 2048 && f.none { it.isNaN() }); fun at(hz: Long) = f[((hz - tv.low) * 2048 / (tv.high - tv.low)).toInt()]
            check(at(474_000_000) - at(600_000_000) > 14) { "Picture" } }

        // A signal that disappears stays in the maximum; weak signals are averaged over passes.
        val h = PanoScan(100_000_000, 108_000_000); val plan = PanoScan.plan(h.low, h.high, 2_400_000); fun pass(p: (Double) -> Double) { plan.forEach { h.add(listOf(picture(it, 2_400_000, p)), it, 2_400_000) } }
        pass { if (it in 103.0e6..104.0e6) 100.0 else 0.0 }; check(h.wide().single().let { abs(it.low - 103_000_000) <= 100_000 && abs(it.high - 104_000_000) <= 100_000 }) { "Wide ${h.wide()}" }
        h.pass(false); pass { 0.0 }; check(h.level(103_500_000)!! < -60 && h.frame(hold = true)[896] > -55 && h.wide().isEmpty()) { "Hold ${h.level(103_500_000)} ${h.frame(hold = true)[896]}" }

        val w = DabWatch(); val a = listOf(WideFound(dab[28], 10f)); val t0 = 1_000_000_000_000L
        check(w.pass(a, t0).isEmpty() && w.pass(a, t0 + 1000) == a && w.pass(a, t0 + 2000).isEmpty() && w.entries().single().passes == 2)
        val back = DabWatch(w.format() + "\nrubbish|1"); check(back.entries() == w.entries() && back.pass(a, t0 + 9 * 3_600_000).isEmpty() && back.pass(a, t0 + 9 * 3_600_000 + 1000) == a)
        println("PASS panoramic scan, DAB and TV channels, maximum and DAB history")
    }
}
