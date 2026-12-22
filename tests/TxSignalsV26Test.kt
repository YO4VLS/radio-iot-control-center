package ro.radioiot.control

import kotlin.math.*

/** v0.26 transmit chain: every generator is decoded again, including after modulation to I/Q and the app's own demodulator. */
object TxSignalsV26Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    private fun pcm(a: FloatArray) = ShortArray(a.size) { (a[it] * 26000).toInt().toShort() }
    /** HackRF bytes (signed) through the receiver used by the SDR screen. */
    private fun air(audio: FloatArray, m: TxModulation, rx: RxMode, tone: Double? = null, voice: Boolean = false): ShortArray {
        val tx = TxModulator(m, tone = tone, voice = voice); val demod = SdrDemodulator(TxModulator.RATE, rx, 0.0, null, null); val out = ArrayList<Short>()
        val padded = audio + FloatArray(4800)
        for (i in padded.indices step 960) { val iq = tx.process(padded.copyOfRange(i, min(i + 960, padded.size))); for (k in iq.indices) iq[k] = (iq[k] + 128).toByte(); demod.process(iq, 1f, -200f).forEach { out.add(it) } }
        return out.toShortArray()
    }
    private fun power(p: ShortArray, hz: Double): Double { var a = 0.0; var b = 0.0; for (i in p.indices) { a += p[i] * cos(2 * PI * hz * i / 48000); b += p[i] * sin(2 * PI * hz * i / 48000) }; return hypot(a, b) / p.size }

    @JvmStatic fun main(args: Array<String>) {
        val text = "CQ DE YO4XYZ/P 73"
        val key = TxSignals.cw(text, 20); check("CW decodes at 20 WPM", TextRadioDecoders.cw(ShortArray(key.size) { (key[it] * 20000 * sin(2 * PI * 700 * it / 48000)).toInt().toShort() }, 700.0, 20.0) == text)
        val rtty = TxSignals.rtty("CQ de YO4XYZ 599 KN44 ăâ"); check("RTTY decodes with letters, figures and diacritics", TextRadioDecoders.rtty(pcm(rtty), TxSignals.RTTY_MARK, TxSignals.RTTY_SPACE, 45.45, false).contains("CQ DE YO4XYZ 599 KN44 AA"))
        check("PSK31 decodes", Psk31.decode(pcm(TxSignals.psk31("CQ CQ de YO4XYZ test 123", 1000.0)), 1000.0).text.contains("CQ CQ de YO4XYZ test 123"))
        val packet = AprsPacket("YO4XYZ-7", "APRS", listOf("WIDE1-1"), ">Test ~~~ 123"); var heard = ""
        AfskAprs { heard += it }.feed(pcm(TxSignals.afsk1200(AprsProtocol.encode(packet)) + FloatArray(4800))); check("APRS AFSK decodes with bit stuffing: $heard", heard.contains("YO4XYZ-7") && heard.contains(">Test ~~~ 123"))
        var keys = ""; DtmfDecoder { keys += it }.feed(pcm(TxSignals.dtmf("159#") + FloatArray(9600))); check("DTMF decodes: $keys", "159#".all { it in keys })
        for (m in TxSignals.sstvModes) {
            val src = IntArray(m.width * m.height) { val x = it % m.width; val y = it / m.width; val c = when (x * 4 / m.width) { 0 -> 0xd02020; 1 -> 0x20c030; 2 -> 0x3040d0; else -> 0xd0d0d0 }; if (y < m.height / 2) c else c shr 1 and 0x7f7f7f }
            val img = SstvRx.decode(pcm(TxSignals.sstv(m, src)), 48000, null); var error = 0.0; var n = 0
            for (y in 10 until m.height - 10 step 7) for (q in 0..3) { val x = m.width * (2 * q + 1) / 8; for (s in listOf(0, 8, 16)) { error += abs((img.pixels[y * m.width + x] shr s and 255) - (src[y * m.width + x] shr s and 255)); n++ } }
            check("SSTV ${m.label}: VIS, ${img.rows} rows, mean colour error %.1f".format(error / n), img.mode == m && abs(img.offset - (if (m.type == 4) 910 + m.sync else 910.0)) < 3 && img.rows >= m.height - 2 && error / n < 12)
        }
        // Reference symbols published with the WSPR source for this message.
        val known = "330020001020131222100323133220200032012322002232110233210221321222033030301210212032132003323032203020201023021112330231212221332000010320132222202332323320031222"
        check("WSPR reference vector", TxSignals.wsprSymbols("K1ABC", "FN42", 37).joinToString("") == known)
        // Tones printed by the reference encoder (native/ft8_lib/demo/gen_ft8.c) for the same messages.
        for ((message, ft4, tones) in listOf(
            Triple("CQ YO4XYZ KN44", false, "3140652000000001172536050111255020513140652240735226077743166357602463123140652"),
            Triple("DL1ABC YO4XYZ -10", false, "3140652231056031672536050117463325603140652477650356550563220526310353423140652"),
            Triple("DL1ABC YO4XYZ R+05", false, "3140652231056031672536050127464031073140652166426664110341413757060441363140652"),
            Triple("DL1ABC YO4XYZ RR73", false, "3140652231056031672536050117455433753140652405661376360356771041160107463140652"),
            Triple("CQ YO4XYZ/P KN44", false, "3140652000000001172536050161255050113140652317522052612342652356066061773140652"),
            Triple("TEST 73 TU", false, "3140652204253320303336337315240002663140652126516262153523471566034456773140652"),
            Triple("CQ YO4XYZ KN44", true, "001321033112330313102003003032231210230121133030313323230032101301223100113102131212030312211102101132010"),
            Triple("DL1ABC YO4XYZ -10", true, "001320303211220323002003003032231210230330110130012302212121200131123100330311120120313031303101122132010"),
            Triple("DL1ABC YO4XYZ R+05", true, "001320303211220323002003003032231210233330100031333120311003122103223102231002313230130320302111313232010"),
            Triple("DL1ABC YO4XYZ RR73", true, "001320303211220323002003003032231210230330133231211002020120230001323100231013311122321023303330023232010"),
            Triple("CQ YO4XYZ/P KN44", true, "001321033112330313102003003032231310230121133022302322012103333122123102222002001332030020330202320132010"),
            Triple("TEST 73 TU", true, "001320331131301333220311003000310110230211023032222020111100131112223103320331112123333021122100320132010"))) check("${if (ft4) "FT4" else "FT8"} tones equal the reference: $message", Ft8Encoder.tones(message, ft4).joinToString("") == tones)
        System.getenv("FT8_WAV_DIR")?.let { dir -> for (ft4 in listOf(false, true)) { val a = Ft8Encoder.audio("DL1ABC YO4XYZ -10", ft4, 1200.0); val slot = ShortArray(180000); for (i in 0 until a.size / 4) slot[6000 + i] = (a[i * 4] * 20000).toInt().toShort()
            java.io.File(dir, "$ft4.wav").outputStream().use { o -> val h = java.nio.ByteBuffer.allocate(44 + 360000).order(java.nio.ByteOrder.LITTLE_ENDIAN); h.put("RIFF".toByteArray()).putInt(36 + 360000).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(12000).putInt(24000).putShort(2).putShort(16).put("data".toByteArray()).putInt(360000); slot.forEach { h.putShort(it) }; o.write(h.array()) } } }
        check("FT8 bounds", listOf("CQ YO4XYZ KN44", "DL1ABC YO4XYZ -10", "DL1ABC YO4XYZ RR73", "TEST 73 TU").all { Ft8Encoder.tones(it, false).let { t -> t.size == 79 && t.all { v -> v in 0..7 } } && Ft8Encoder.tones(it, true).size == 105 })
        check("FT8 refuses unsupported text", runCatching { Ft8Encoder.pack("MESAJ MULT PREA LUNG PENTRU FT8") }.isFailure)

        // Modulator → I/Q → demodulator of the SDR screen.
        val tone = TxSignals.tone(1000.0, 1.0)
        for ((m, rx) in listOf(TxModulation.FM to RxMode.NFM, TxModulation.USB to RxMode.USB, TxModulation.LSB to RxMode.LSB, TxModulation.AM to RxMode.AM)) {
            val p = air(tone, m, rx).drop(12000).take(24000).toShortArray(); val want = power(p, 1000.0); val rest = listOf(500.0, 1500.0, 2000.0, 3000.0).maxOf { power(p, it) }
            check("$m carries 1 kHz (%.0f vs %.0f)".format(want, rest), want > 200 && want > rest * 20) }
        val good = power(air(tone, TxModulation.USB, RxMode.USB).drop(12000).take(24000).toShortArray(), 1000.0); val bad = power(air(tone, TxModulation.USB, RxMode.LSB).drop(12000).take(24000).toShortArray(), 1000.0)
        check("Opposite sideband suppressed (%.0f dB)".format(20 * log10(good / max(bad, .01))), good > bad * 30)
        heard = ""; AfskAprs { heard += it }.feed(air(TxSignals.afsk1200(AprsProtocol.encode(packet)), TxModulation.FM, RxMode.NFM)); check("APRS decodes after FM I/Q", heard.contains(">Test ~~~ 123"))
        check("PSK31 decodes after USB I/Q", Psk31.decode(air(TxSignals.psk31("CQ CQ de YO4XYZ test", 1000.0), TxModulation.USB, RxMode.USB), 1000.0).text.contains("de YO4XYZ test"))
        val silent = TxModulator(TxModulation.USB).process(FloatArray(2000)); check("SSB is silent without audio", silent.all { it.toInt() == 0 })
        val iq = TxModulator(TxModulation.FM, voice = true, tone = 88.5).process(FloatArray(4800) { if (it % 2 == 0) 1f else -1f }); check("FM envelope is constant at overload", (iq.indices step 2).all { hypot(iq[it].toDouble(), iq[it + 1].toDouble()) in 107.0..112.0 })
        val level = VoiceLevel(); val quiet = ShortArray(96000) { (300 * sin(2 * PI * 600 * it / 48000)).toInt().toShort() }; val lifted = level.process(quiet, quiet.size); check("Microphone level raised without clipping", lifted.takeLast(4800).maxOf { it } in 0.08f..0.9f)

        val sent = java.io.ByteArrayOutputStream(); val sizes = HashSet<Int>(); val blocks = TxBlocks(65536) { sizes.add(it.size); sent.write(it) }; val ramp = ByteArray(96000 * 5) { (it % 251).toByte() }
        for (i in ramp.indices step 96000) blocks.write(ramp.copyOfRange(i, i + 96000)); blocks.finish(98304); val all = sent.toByteArray()
        check("USB blocks are always full and keep the signal", sizes == setOf(65536) && all.copyOf(ramp.size).contentEquals(ramp) && all.drop(ramp.size).let { z -> z.size >= 98304 && z.all { it.toInt() == 0 } })
        val repeater = RadioChannel(1, "R1", 439_000_000, "FM", "-", 7_600_000, "", mapOf("Tone" to "Tone", "rToneFreq" to "88.5")); check("Repeater shift and tone", channelDraft(repeater).let { it.hz == 431_400_000L && it.tone == 88.5 && it.modulation == TxModulation.FM })
        // Band guard.
        fun refused(mhz: Double, m: TxModulation) = Math.round(mhz * 1e6).let { hz -> TxModulator.occupied(m).let { HamBands.refusal(hz + it.first, hz + it.last) } } != null
        check("Guard accepts amateur use", !refused(7.110, TxModulation.LSB) && !refused(145.5, TxModulation.FM) && !refused(14.0956, TxModulation.USB) && !refused(2400.100, TxModulation.USB) && !refused(5.357, TxModulation.USB))
        check("Guard refuses other services and band edges", listOf(100.0, 118.0, 161.975, 162.55, 433.0 - 100, 446.00625, 868.3, 1090.0, 1575.42, 2437.0 + 100, 27.185).all { refused(it, TxModulation.FM) } && refused(145.999, TxModulation.FM) && refused(14.349, TxModulation.USB) && refused(7.0, TxModulation.LSB))
        check("Guard protects beacons", refused(14.0995, TxModulation.USB) && refused(2400.250, TxModulation.CARRIER) && refused(14.100, TxModulation.CARRIER))
        check("Every transmit preset passes the guard", HamBands.spots.filter { it.tx != null }.all { s -> val m = s.tx!!.fixed ?: if (s.rx == RxMode.NFM) TxModulation.FM else if (s.rx == RxMode.LSB) TxModulation.LSB else TxModulation.USB; !refused(s.hz / 1e6, m) })
        println("PASS: v0.26 transmit signals")
    }
}
