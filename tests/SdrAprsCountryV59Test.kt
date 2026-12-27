package ro.radioiot.control

import kotlin.math.*

/** APRS through the receiver, country of a callsign, scan lines and the log rule of version 0.59. */
object SdrAprsCountryV59Test {
    private fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError(name); println("PASS: $name") }
    private fun pcm(a: FloatArray) = ShortArray(a.size) { (a[it] * 12000).toInt().coerceIn(-32768, 32767).toShort() }
    /** First-order low-pass, as the de-emphasis of an FM receiver; it weakens the higher tone. */
    private fun soften(a: FloatArray, seconds: Double): FloatArray { val k = 1 - exp(-1 / (48000 * seconds)); var y = 0.0; return FloatArray(a.size) { y += (a[it] - y) * k; (y * 2).toFloat() } }
    @JvmStatic fun main(args: Array<String>) {
        val p = AprsPacket("N0CALL-7", "APZRIO", listOf("WIDE1-1"), ">test 0.59"); val clean = TxSignals.afsk1200(AprsProtocol.encode(p)) + FloatArray(4800)
        for ((n, a) in listOf("flat" to clean, "de-emphasised" to soften(clean, 750e-6))) {
            val lines = ArrayList<String>(); val frames = ArrayList<ByteArray>(); AfskAprs({ frames += it }) { lines += it }.feed(pcm(a))
            check("$n packet is decoded once: ${lines.size}", lines.size == 1 && frames.size == 1); check("$n frame has no checksum", AprsProtocol.decode(frames[0]) == p)
        }
        val before = SdrAprs.count; SdrAprs.add(AprsProtocol.encode(p), 1000); SdrAprs.add(ByteArray(30), 1001)
        check("only readable frames are kept", SdrAprs.count == before + 1 && SdrAprs.after(before).single().let { it.packet == p && it.time == 1000L }); check("a read packet is not given again", SdrAprs.after(before + 1).isEmpty())
        repeat(400) { SdrAprs.add(AprsProtocol.encode(p), 2000L + it) }; check("the queue is limited", SdrAprs.after(0).size == 300)

        val calls = mapOf("YO1ABC" to "RO", "DL1ABC" to "DE", "K1ABC" to "SUA", "AA1AA" to "SUA", "KL7AA" to "Alaska", "KG4AB" to "Guantánamo", "KG4ABC" to "SUA", "G1ABC" to "Anglia", "2M0ABC" to "Scoția", "MW0ABC" to "Țara Galilor", "EA8AA" to "Insulele Canare", "EA1AA" to "ES",
            "UA2FAA" to "Kaliningrad", "RA3AAA" to "RU", "R9ABC" to "RU", "HB0AA" to "LI", "HB9AA" to "CH", "ZS1AA" to "ZA", "3DA0AA" to "SZ", "3D2AA" to "FJ", "7Z1AA" to "SA", "HZ1AA" to "SA", "8J1AA" to "JP", "SV9AA" to "Creta", "SV1AA/9" to "Creta", "F/YO1ABC" to "FR", "YO1ABC/P" to "RO", "YO1ABC/7" to "RO",
            "YO1ABC/MM" to "pe mare", "<PJ4/K1ABC>" to "Bonaire", "9A1AA" to "HR", "ER1AA" to "MD", "TA1AA" to "TR", "PY0FAA" to "Fernando de Noronha", "PY1AA" to "BR", "Z32AA" to "MK", "DQ1AA" to "DE", "BM2AA" to "TW", "BY1AA" to "CN", "U1AA" to "RU", "U5AA" to "UA", "RC2FA" to "Kaliningrad", "R2DAA" to "RU", "LU1AA" to "AR", "4X1AA" to "IL", "4U1UN" to "Națiunile Unite", "YO1ABC-9" to "RO")
        calls.forEach { (c, e) -> check("$c is $e, found ${CallCountry.entry(c)}", CallCountry.entry(c) == e) }
        for (c in listOf("", "WIDE", "TCPIP", "Q1ABC", "123", "...")) check("no country for '$c'", CallCountry.of(c).isEmpty())
        check("names are Romanian: ${CallCountry.of("DL1ABC")}, ${CallCountry.of("YO1ABC")}", CallCountry.of("DL1ABC") == "Germania" && CallCountry.of("YO1ABC") == "România")

        val sweep = RfSweep(430_000_000, 440_000_000, 8_000_000); check("nothing measured is one flat level", sweep.frame().all { it == -160f })
        sweep.add(431_000_000, FloatArray(1024) { -70f + (it % 7) }); val f = sweep.frame(); check("a partial pass does not stretch the scale", f.minOrNull()!! >= -70f && f.maxOrNull()!! <= -64f)
        check("a ship without position is not a fault", !AppLog.soundsLikeFailure("AIS A • MMSI 000000000 • poziție indisponibilă")); check("a real fault stays a fault", AppLog.soundsLikeFailure("Meteo indisponibil acum"))
        println("SdrAprsCountryV59Test PASS")
    }
}
