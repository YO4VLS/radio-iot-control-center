package ro.radioiot.control

object SideLayoutV74Test {
    @JvmStatic fun main(args: Array<String>) {
        // Never on a phone, on a narrow window, twice for the same module or for one that is not offered.
        check(SideLayout.shown("MQTT", "SDR", true, 986) == "MQTT"); check(SideLayout.shown("MQTT", "SDR", false, 986) == null && SideLayout.shown("MQTT", "SDR", true, 895) == null && SideLayout.shown("MQTT", "MQTT", true, 986) == null)
        check(SideLayout.shown(null, "SDR", true, 986) == null && SideLayout.shown("Emisie HackRF", "SDR", true, 2000) == null)
        // The page and the module keep their narrowest width whatever the share.
        for (area in listOf(896, 986, 1500, 2400)) for (p in 0..1000 step 7) { val w = SideLayout.width(area, p); check(w >= SideLayout.SIDE && area - SideLayout.GRIP - w >= SideLayout.MAIN) { "$area $p $w" } }
        for (area in listOf(986, 1500, 2400)) for (w in 330..area - 600 step 10) check(kotlin.math.abs(SideLayout.width(area, SideLayout.share(area, w)) - w) <= area / 2000 + 1) { "$area $w" }
        val known = setOf("SDR", "APRS", "MQTT"); val r = SideLayout.workspaces.first()
        val own = r.copy(main = "APRS", side = "MQTT", share = 455); check(SideLayout.read(r, own.store(), known::contains) == own)
        for (bad in listOf(null, "", "APRS|MQTT", "APRS|MQTT|x", "APRS|MQTT|950", "Altceva|MQTT|400", "APRS|SDR|400", "MQTT|MQTT|400")) check(SideLayout.read(r, bad, known::contains) == r) { "$bad" }
        check(SideLayout.workspaces.map { it.id }.toSet().size == 5 && SideLayout.workspaces.all { it.side in SideLayout.modules && it.main != it.side })
        // A graph stays beside its controls without a side module, and on a phone nothing changes.
        SideLayout.room = null; check(SideLayout.split(true) && !SideLayout.split(false)); SideLayout.room = 595; check(!SideLayout.split(true)); SideLayout.room = 1000; check(SideLayout.split(true) && !SideLayout.split(false)); SideLayout.room = null
        println("PASS: side module and workspaces")
    }
}
