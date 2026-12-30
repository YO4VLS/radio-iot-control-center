package ro.radioiot.control

object LinkBookV73Test {
    private class Fake(val id: String, again: Boolean = true) { var on = true; var opened = 0; val link = Link(id, id, "P", { if (on) "da" else "nu" }, { on }, { on = false }, if (again) ({ on = true; opened++ }) else null) }
    private fun ids(l: List<Link>) = LinkBook.rows(l).joinToString(",") { it.link.id + if (it.on) "+" else "-" }
    @JvmStatic fun main(args: Array<String>) {
        LinkBook.clear(); val sdr = Fake("sdr"); val track = Fake("tracker", false); fun standing() = listOf(sdr, track).filter { it.on }.map { it.link }
        check(ids(standing()) == "sdr+,tracker+")
        // A stopped standing connection stays in the list only when it can be opened again without its page.
        LinkBook.stop(standing(), sdr.link); LinkBook.stop(standing(), track.link); check(ids(standing()) == "sdr-") { ids(standing()) }
        LinkBook.again(standing(), sdr.link); check(ids(standing()) == "sdr+" && sdr.opened == 1); LinkBook.again(standing(), sdr.link); check(sdr.opened == 1)
        LinkBook.again(standing(), track.link); check(!track.on)
        // Opened from its own page after a stop from the list: one row, not two.
        LinkBook.stop(standing(), sdr.link); sdr.on = true; check(ids(standing()) == "sdr+"); sdr.on = false; check(ids(standing()) == "")
        // Another connection with the same place in the list is live: the old one does not open over it.
        sdr.on = true; LinkBook.stop(standing(), sdr.link); val other = Fake("sdr"); LinkBook.again(listOf(other.link), sdr.link); check(sdr.opened == 1 && ids(listOf(other.link)) == "sdr+")
        // Connections of a page: a failed one can be opened again until the page closes; one without that right is hidden once it ends.
        val page = Any(); val next = Any(); val mqtt = Fake("mqtt"); val vara = Fake("vara", false); LinkBook.put(page, mqtt.link); LinkBook.put(page, vara.link); check(ids(emptyList()) == "mqtt+,vara+")
        mqtt.on = false; check(ids(emptyList()) == "vara+,mqtt-"); LinkBook.stop(emptyList(), vara.link); check(ids(emptyList()) == "mqtt-"); LinkBook.again(emptyList(), mqtt.link); check(ids(emptyList()) == "mqtt+")
        // An old page that closes late does not take out the connection of the new one.
        val fresh = Fake("mqtt"); LinkBook.put(next, fresh.link); LinkBook.drop(page); check(ids(emptyList()) == "mqtt+" && LinkBook.rows(emptyList())[0].link === fresh.link); LinkBook.drop(next); check(ids(emptyList()) == "")
        // A failed reconnection keeps the row, so that it can be tried again.
        var bad = true; var on = true; val l = Link("x", "x", "P", { "" }, { on }, { on = false }, { check(!bad); on = true }); LinkBook.stop(listOf(l), l); check(runCatching { LinkBook.again(emptyList(), l) }.isFailure && ids(emptyList()) == "x-"); bad = false; LinkBook.again(emptyList(), l); check(on && ids(listOf(l)) == "x+")
        LinkBook.clear(); println("PASS: link book")
    }
}
