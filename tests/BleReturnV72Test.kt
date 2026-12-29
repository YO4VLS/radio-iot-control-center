package ro.radioiot.control

object BleReturnV72Test {
    private fun yes(ok: Boolean, what: String) = check(ok) { what }
    @JvmStatic fun main(args: Array<String>) {
        val r = BleReturn(); fun s(w: Boolean, limit: Int, pause: Int) = BleReturn.Step(w, limit * 1000L, pause * 1000L)
        yes(r.next(0) == s(false, 15, 0), "the first attempt starts at once")
        val waits = listOf(60, 120, 240, 300, 300)
        for (w in waits) { yes(r.next(15_000) == s(true, w, 1), "wait $w"); yes(r.next(w * 1000L) == s(false, 15, 1), "direct after $w") }
        // Bluetooth that refuses at once must not be asked in a loop.
        repeat(20) { yes(r.next(10).pauseMs == 15_000L, "cooldown") }
        r.reset(); yes(r.next(0) == s(false, 15, 0) && r.next(15_000) == s(true, 60, 1), "reset")

        val b = BleSignal(); yes(b.text() == null && !b.add(127) && !b.add(-128) && b.last == null, "unknown values")
        yes(b.add(-60) && b.add(-92) && b.add(-70) && b.last == -70 && b.weakest == -92 && b.text() == "-70 dBm, bun", "signal")
        yes(listOf(-65, -66, -80, -81, -90, -91).map(BleSignal::word) == listOf("puternic", "bun", "bun", "slab", "slab", "foarte slab"), "words")
        yes("Apropie" in BleSignal.hint(8, -90)!! && "bateria" in BleSignal.hint(8, -60)!! && BleSignal.hint(8, null) == null && BleSignal.hint(19, -90) == null, "hint")

        yes("Telefonul a închis" in KissText.gatt(22) && "Stația a închis" in KissText.gatt(19), "who closed")
        for (c in listOf(8, 19, 22, 34, 62, 133, 147)) yes("cod $c" in KissText.gatt(c), "code $c")
        yes("nu a găsit" in KissText.gatt(147) && KissText.gatt(147) != KissText.gatt(133).replace("133", "147"), "147")
        println("PASS: BLE return, signal and disconnect reasons")
    }
}
