package ro.radioiot.control

object SideLayoutV74Test {
    @JvmStatic fun main(args: Array<String>) {
        // Never on a phone, on a narrow window, twice for the same module or for one that is not offered.
        fun shown(front: String?, page: String = "SDR", wide: Boolean = true, area: Int = 986, tabs: List<String> = emptyList()) = SideLayout.shown(front, tabs, page, wide, area)
        check(shown("MQTT") == "MQTT"); check(shown("MQTT", wide = false) == null && shown("MQTT", area = 895) == null && shown("MQTT", "MQTT") == null)
        check(shown(null) == null && shown(null, tabs = listOf("MQTT")) == null && shown("Emisie HackRF") == null)
        // The module that is now the page gives its place to the next open one.
        check(shown("MQTT", "MQTT", tabs = listOf("MQTT", "USB Serial")) == "USB Serial" && shown("MQTT", "SDR", tabs = listOf("Stare", "MQTT")) == "MQTT")
        check(SideLayout.tabs("MQTT|x|Stare|MQTT") == listOf("MQTT", "Stare") && SideLayout.tabs(null).isEmpty() && SideLayout.tabs(SideLayout.store(SideLayout.modules)).size == SideLayout.TABS)
        val four = SideLayout.modules.take(4); check(SideLayout.open(four, SideLayout.modules[5]) == four.drop(1) + SideLayout.modules[5] && SideLayout.open(four, four[1]) == four && SideLayout.open(emptyList(), "MQTT") == listOf("MQTT"))
        check(SideLayout.after(four, four[1]) == four[2] && SideLayout.after(four, four[3]) == four[2] && SideLayout.after(listOf("MQTT"), "MQTT") == null)
        // The page and the module keep their narrowest width whatever the share.
        for (area in listOf(896, 986, 1500, 2400)) for (p in 0..1000 step 7) { val w = SideLayout.width(area, p); check(w >= SideLayout.SIDE && area - SideLayout.GRIP - w >= SideLayout.MAIN) { "$area $p $w" } }
        for (area in listOf(986, 1500, 2400)) for (w in 330..area - 600 step 10) check(kotlin.math.abs(SideLayout.width(area, SideLayout.share(area, w)) - w) <= area / 2000 + 1) { "$area $w" }
        val known = setOf("SDR", "APRS", "MQTT"); val r = SideLayout.workspaces.first()
        val own = r.copy(main = "APRS", sides = listOf("MQTT", "Stare"), share = 455); check(SideLayout.read(r, own.store(), known::contains) == own)
        // One module, as stored by the first version of the panel; the page itself is left out of the modules.
        check(SideLayout.read(r, "APRS|MQTT|400", known::contains).sides == listOf("MQTT") && SideLayout.read(r, "MQTT|MQTT,Stare|400", known::contains).sides == listOf("Stare"))
        for (bad in listOf(null, "", "APRS|MQTT", "APRS|MQTT|x", "APRS|MQTT|950", "Altceva|MQTT|400", "APRS|SDR|400", "MQTT|MQTT|400", "APRS||400")) check(SideLayout.read(r, bad, known::contains) == r) { "$bad" }
        check(SideLayout.workspaces.map { it.id }.toSet().size == 5 && SideLayout.workspaces.all { it.main !in it.sides && it.sides.size in 1..SideLayout.TABS && SideLayout.modules.containsAll(it.sides) })
        // A graph stays beside its controls without a side module, and on a phone nothing changes.
        SideLayout.room = null; check(SideLayout.split(true) && !SideLayout.split(false)); SideLayout.room = 595; check(!SideLayout.split(true)); SideLayout.room = 1000; check(SideLayout.split(true) && !SideLayout.split(false)); SideLayout.room = null
        println("PASS: side module and workspaces")
    }
}
