package ro.radioiot.control

object PageKeepV73Test {
    @JvmStatic fun main(args: Array<String>) {
        fun s(page: String = "MQTT", overview: Boolean = false, style: Boolean = false, shape: Boolean = false, size: Boolean = true, work: Boolean = false) = PageKeep.step(page, overview, style, shape, size, work)
        // A keyboard or a mouse changes nothing on the page, not even on those arranged by hand.
        check(s(size = false) == PageKeep.Step.NOTHING && s("SDR", size = false) == PageKeep.Step.NOTHING)
        check(s() == PageKeep.Step.NOTHING && s(shape = true) == PageKeep.Step.FRAME && s(style = true, shape = true) == PageKeep.Step.ALL)
        check(s("SDR") == PageKeep.Step.ALL && s("Acasă", shape = true) == PageKeep.Step.ALL && s("Radio", overview = true) == PageKeep.Step.ALL)
        // Nothing makes the page again while something is being written.
        for (style in listOf(false, true)) for (shape in listOf(false, true)) check(s("Firmware", style = style, shape = shape, work = true) != PageKeep.Step.ALL)
        val old = listOf("a" to "1", "b" to "scris"); check(PageKeep.fill(old, listOf("a" to "1", "b" to "")) == listOf(null, "scris")); check(PageKeep.fill(old, listOf("a" to "1")) == null && PageKeep.fill(old, listOf("b" to "", "a" to "")) == null)
        println("PASS: page keep")
    }
}
