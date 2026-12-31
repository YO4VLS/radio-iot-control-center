package ro.radioiot.control

import kotlin.math.*

/** Requests written by the owner in the log of 31 December: wheel on digits, quick memories, sound picture, false problems. */
object SdrHandyV76Test {
    @JvmStatic fun main(args: Array<String>) {
        val s = SdrTuning.display(439_075_000); check(s == "439.075 000")
        check(SdrTuning.place(s, 0) == 100_000_000L && SdrTuning.place(s, 2) == 1_000_000L && SdrTuning.place(s, 3) == null && SdrTuning.place(s, 4) == 100_000L && SdrTuning.place(s, 7) == null && SdrTuning.place(s, 10) == 1L && SdrTuning.place(s, 11) == null)
        check(SdrTuning.turn(439_975_000, 100_000, true) == 440_075_000L && SdrTuning.turn(1_000, 1_000, false) == 1_000L && SdrTuning.turn(439_075_000, 1_000_000, false) == 438_075_000L)
        check(SdrMemory.quickName(439_075_000) == "70 cm FM 439,075" && SdrMemory.quickName(222_064_000) == "222,064" && SdrMemory.quickName(300_000_000) == "300") { SdrMemory.quickName(300_000_000) }
        val diag = "RTL-SDR R828D · AM · 0,855000 MHz\nPCM -14 dBFS • 0 ms trimise • pierderi 0 • underrun 0 • AudioTrack limită 660 ms • rest estimat indisponibil • coadă 0/12"
        check(!AppLog.soundsLikeFailure(diag) && !AppLog.soundsLikeFailure("underrun indisponibil • AudioTrack limită indisponibilă") && AppLog.soundsLikeFailure("$diag\nServer indisponibil")) { "False problem" }
        check(AprsTalk.age(180) == "ultimele 3 ore")
        AudioScope.on = true; check(AudioScope.frame() == null); var n = 0
        repeat(10) { AudioScope.feed(ShortArray(960) { (8000 * sin(2 * PI * 1500 * n++ / 48000)).toInt().toShort() }) }
        val f = checkNotNull(AudioScope.frame()); check(f.size == 256 && f.indices.maxByOrNull { f[it] } == 128 && AudioScope.frame() == null) { "Sound picture ${f.size} ${f.indices.maxByOrNull { f[it] }}" }
        AudioScope.on = false; AudioScope.feed(ShortArray(9600)); check(AudioScope.frame() == null)
        println("PASS SDR wheel, memories, sound picture and quiet log")
    }
}
