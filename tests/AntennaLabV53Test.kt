package ro.radioiot.control

import kotlin.math.*

/** Direction of the phone, reception pattern, terrain profile and diffraction, and the words of the transmit page. */
object AntennaLabV53Test {
    private fun near(n: String, want: Double, got: Double?, tol: Double) = check(got != null && abs(want - got) <= tol) { "$n: expected $want, got $got" }
    /** Device to world for a phone whose top looks at [az], raised by [el], then turned around its long axis by [roll]. */
    private fun phone(az: Double, el: Double, roll: Double): FloatArray { val a = Math.toRadians(az); val e = Math.toRadians(el); val r = Math.toRadians(roll)
        val y = doubleArrayOf(sin(a) * cos(e), cos(a) * cos(e), sin(e)); val x0 = doubleArrayOf(cos(a), -sin(a), 0.0); val z0 = doubleArrayOf(-sin(a) * sin(e), -cos(a) * sin(e), cos(e))
        val x = DoubleArray(3) { x0[it] * cos(r) - z0[it] * sin(r) }; val z = DoubleArray(3) { x0[it] * sin(r) + z0[it] * cos(r) }; return FloatArray(9) { i -> listOf(x, y, z)[i % 3][i / 3].toFloat() } }
    @JvmStatic fun main(args: Array<String>) {
        for (az in listOf(0.0, 47.0, 181.0, 359.0)) for (el in listOf(-20.0, 0.0, 65.0)) for (roll in listOf(0.0, 90.0)) { val g = AntennaAim.aim(phone(az, el, roll), AntennaAim.Side.TOP); near("azimuth", 0.0, AntennaAim.off(az, g.azimuth), .01); near("elevation", el, g.elevation, .01); near("tilt", roll, g.tilt, .3) }
        val flat = phone(90.0, 0.0, 0.0); near("bottom", 270.0, AntennaAim.aim(flat, AntennaAim.Side.BOTTOM).azimuth, .01); near("right", 180.0, AntennaAim.aim(flat, AntennaAim.Side.RIGHT).azimuth, .01); near("left", 0.0, AntennaAim.off(0.0, AntennaAim.aim(flat, AntennaAim.Side.LEFT).azimuth), .01)
        near("back looks down", -90.0, AntennaAim.aim(flat, AntennaAim.Side.BACK).elevation, .01); near("upright phone, back forward", 40.0, AntennaAim.aim(phone(220.0, 90.0, 0.0), AntennaAim.Side.BACK).azimuth.let { AntennaAim.turn(it) }.let { if (abs(AntennaAim.off(it, 40.0)) < 90) it else it - 180 }, .1)
        // Compensated compass: the gyroscope has another zero, but the same turns.
        val drift = 73.0; for (side in AntennaAim.Side.entries.take(4)) { val h = CompassHold.of(phone(200.0 + drift, 0.0, 0.0), side, 40.0, 0L); near("held $side", 0.0, AntennaAim.off(40.0, AntennaAim.aim(phone(200.0 + drift, 0.0, 0.0), side, 0.0, h.offset).azimuth), .01); near("held and turned $side", 0.0, AntennaAim.off(75.0, AntennaAim.aim(phone(235.0 + drift, 0.0, 0.0), side, 0.0, h.offset).azimuth), .01) }
        CompassHold(1.0, 0).let { check(!it.old(9 * 60_000L) && it.old(10 * 60_000L) && it.minutes(-5) == 0L) }
        near("declination and mount", 10.0, AntennaAim.aim(phone(355.0, 5.0, 0.0), AntennaAim.Side.TOP, 6.0, 9.0, -2.0).azimuth, .01)
        near("right", 20.0, AntennaAim.off(350.0, 10.0), 1e-9); near("left", -20.0, AntennaAim.off(10.0, 350.0), 1e-9)
        val s = AntennaAim.Smooth(.5); s.add(AntennaAim.Aim(358.0, 0.0, 0.0)); near("no jump at north", 0.0, AntennaAim.off(0.0, s.add(AntennaAim.Aim(2.0, 0.0, 0.0)).azimuth), .01)
        check(AntennaAim.advice(23.0, null) == "Rotește la dreapta 23°" && AntennaAim.advice(-5.0, 12.0) == "Rotește la stânga 5°, ridică 12°" && AntennaAim.advice(1.0, -9.0) == "Coboară 9°" && AntennaAim.advice(2.0, 1.0) == null)
        check(AntennaAim.beat(1.0) == null && AntennaAim.beat(5.0)!! < AntennaAim.beat(60.0)!!); check(AntennaAim.disturbed(80.0, 49.0) && !AntennaAim.disturbed(52.0, 49.0))
        near("geometric rise", Math.toDegrees(atan(.1)), AntennaAim.rise(1.0, 0.0, 100.0), .01); check(AntennaAim.rise(100.0, 100.0, 100.0) < -.3)

        // A known pattern: 60 degrees wide at -3 dB, 15 dB front to back, one side lobe.
        val shape = (0 until 720).map { i -> val a = i / 2.0; val o = abs(AntennaAim.off(200.0, a)); val main = -3 * (o / 30).pow(2); val lobe = -10 - 3 * (AntennaAim.off(320.0, a) / 12).pow(2); AntennaPattern.Sample(i.toLong(), a, 0.0, -50 + max(max(main, lobe), -15.0)) }
        val r = AntennaPattern.analyse(shape)!!; near("peak", 200.0, r.peak, 5.0); near("width", 60.0, r.width, 6.0); near("front to back", 15.0, r.frontBack, 1.0); near("side lobe", 320.0, r.side!!.first, 5.0); near("side level", -10.0, r.side!!.second, 1.0); check(r.covered == 100)
        check("Lățimea la −3 dB" in AntennaPattern.words(r)); val part = AntennaPattern.analyse(shape.filter { it.azimuth in 190.0..215.0 })!!; check(part.width == null && part.frontBack == null && part.covered < 10) { "a small sector must not give a width" }
        check(AntennaPattern.analyse(shape.take(3)) == null); check(AntennaPattern.csv(shape.take(2), 145_500_000).lines().size == 3)

        // Terrain: flat ground, then one hill.
        val a = 45.0 to 25.0; val b = 45.0 to 25.5; val far = AprsProtocol.distance(a.first, a.second, b.first, b.second); val m = Terrain.between(a, b, .5); near("middle", far / 2, AprsProtocol.distance(a.first, a.second, m.first, m.second), .05)
        fun ground(h: (Double) -> Double) = (0..200).map { val k = it * 40.0 / 200; Terrain.Point(k, 0.0, 0.0, h(k)) }
        near("Earth bulge 40 km", 23.5, Terrain.bulge(20.0, 20.0), .1); near("Fresnel 145 MHz, 40 km", 143.8, Terrain.fresnel(20.0, 20.0, 145.0), .5)
        val high = Terrain.path(ground { if (it == 0.0 || it == 40.0) 600.0 else 100.0 }, 10.0, 10.0, 145.0); check(high.open && high.diffraction < 1.0) { "open path: ${high.clear} ${high.diffraction}" }; near("free space", 107.7, high.free, .2)
        val hill = Terrain.path(ground { if (it == 20.0) 500.0 else 100.0 }, 10.0, 10.0, 145.0); check(!hill.visible && hill.worst!!.km == 20.0) { "hill ${hill.clear}" }
        // One sharp edge: v = h * sqrt(2 d / (w d1 d2)); the Bullington correction is added to the knife edge.
        val v = (500 + 23.55 - 110) * sqrt(.002 * 40 / (HamMath.wavelength(145.0) * 400)); val j = Terrain.edge(v); near("knife edge", j + (1 - exp(-j / 6)) * 10.8, hill.diffraction, .2); near("edge at grazing", 6.0, Terrain.edge(0.0), .1); check(Terrain.edge(-1.0) == 0.0)
        check(hill.loss > high.loss + 15 && "acoperită" in Terrain.verdict(hill) && Terrain.raise(ground { if (it == 20.0) 500.0 else 100.0 }, 10.0, 10.0, 145.0) == null); val up = Terrain.raise(ground { 100.0 }, 10.0, 10.0, 145.0)!!; check(up in 80..120) { "raise $up" }
        near("received", 37 + 3 + 6 - 2 - high.loss, Terrain.received(5.0, 3.0, 6.0, 2.0, high), .05)
        val c = Terrain.cell(45.5, 25.0, 10); check(c.x == 583 && c.y == 366) { "$c" }; near("sea", 0.0, Terrain.height((0xff shl 24) or (128 shl 16)), 1e-9); near("height", 1234.5, Terrain.height((132 shl 16) or (210 shl 8) or 128), 1e-9)

        check(TxGuide.all.map { it.kind }.toSet() == TxKind.entries.toSet() && TxGuide.all.size == TxKind.entries.size); for (k in TxKind.entries) for (x in TxGuide.spots(k)) check(HamBands.of(x.hz) != null && "\n" in TxGuide.label(x))
        check(TxGuide.button(TxKind.CW, 14_060_000, false) == "Emite Morse · 14,060" && TxGuide.button(TxKind.VOICE, 145_500_000, false) == "Ține apăsat și vorbește" && TxGuide.gain(0).startsWith("Minim"))
        println("AntennaLabV53: all checks passed")
    }
}
