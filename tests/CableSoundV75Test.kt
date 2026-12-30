package ro.radioiot.control

object CableSoundV75Test {
    @JvmStatic fun main(args: Array<String>) {
        // 2 loudspeaker, 1 earpiece, 3 headset, 4 headphones, 8 Bluetooth, 11/12/22 USB: the station itself is never a way out.
        check(CableSound.way(listOf(1, 2, 11)) == 1); check(CableSound.way(listOf(11, 2, 8, 4)) == 3); check(CableSound.way(listOf(22, 2, 8)) == 2); check(CableSound.way(listOf(2, 3, 26)) == 1)
        check(CableSound.way(listOf(11, 12, 22, 1)) == null); check(CableSound.way(emptyList()) == null); println("CableSoundV75Test OK")
    }
}
