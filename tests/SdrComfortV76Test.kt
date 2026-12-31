package ro.radioiot.control

object SdrComfortV76Test {
    @JvmStatic fun main(args: Array<String>) {
        // The step follows the band; a chosen one belongs only to the band where it was chosen.
        val none = { _: String -> 0 }
        fun auto(mhz: Double, mode: RxMode) = SdrTuning.step(Math.round(mhz * 1e6), mode, none)
        check(auto(145.5, RxMode.NFM) == 12_500 && auto(446.00625, RxMode.NFM) == 6_250 && auto(100.0, RxMode.WFM) == 100_000 && auto(121.5, RxMode.AM) == 5_000 && auto(7.1, RxMode.LSB) == 100 && auto(156.8, RxMode.NFM) == 25_000 && auto(.855, RxMode.AM) == 9_000)
        // Another mode than the usual one of the band: the step of the mode.
        check(auto(145.5, RxMode.USB) == 100)
        val saved = mapOf("2 m" to 25_000); fun mine(mhz: Double, mode: RxMode) = SdrTuning.step(Math.round(mhz * 1e6), mode) { saved[it] ?: 0 }
        check(mine(145.5, RxMode.NFM) == 25_000 && mine(433.5, RxMode.NFM) == 12_500 && mine(145.5, RxMode.USB) == 100)
        check(SdrTuning.step(145_500_000, RxMode.NFM) { 777 } == 12_500) { "A damaged setting is ignored" }
        check(SdrTuning.stepKey(145_500_000, RxMode.NFM) == "2 m" && SdrTuning.stepKey(145_500_000, RxMode.USB) != "2 m" && SdrTuning.stepKey(200_000_000, RxMode.NFM) == SdrTuning.stepKey(300_000_000, RxMode.NFM))
        check(SdrTuning.stepLabel(9_000) == "9 kHz")

        // Sound: a notification or a call takes the sound for a moment, another player keeps it.
        fun act(change: Int, playing: Boolean, waiting: Boolean) = SoundFocus.of(change, playing, waiting)
        val gain = 1; val loss = -1; val moment = -2; val duck = -3
        check(act(moment, true, false) == SoundFocus.WAIT && act(gain, false, true) == SoundFocus.RESUME)
        check(act(duck, true, false) == SoundFocus.NOTHING) { "Android lowers the volume by itself" }
        check(act(loss, true, false) == SoundFocus.STOP && act(loss, false, true) == SoundFocus.STOP)
        // Stopped by the user before or during the call: it stays stopped.
        check(act(moment, false, false) == SoundFocus.NOTHING && act(gain, false, false) == SoundFocus.NOTHING && act(gain, true, false) == SoundFocus.NOTHING)
        check(act(moment, false, true) == SoundFocus.NOTHING)

        // The keyboard on the screen stays away only when a real one can be used in that window.
        check(TypeRule.hide(true, true, true, true) && TypeRule.hide(true, true, false, false))
        check(!TypeRule.hide(true, true, false, true)) { "Phone screen while the keyboard belongs to the monitor" }
        check(!TypeRule.hide(true, false, true, true) && !TypeRule.hide(false, true, true, true))
        println("PASS: SDR step, sound focus and keyboard rules")
    }
}
