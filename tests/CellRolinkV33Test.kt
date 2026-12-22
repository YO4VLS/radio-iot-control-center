package ro.radioiot.control

import java.net.InetAddress
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

/** v0.33: who is on air on RoLink, the phone's own address beside a VPN, and mobile signal in plain words. */
object CellRolinkV33Test {
    @JvmStatic fun main(args: Array<String>) {
        fun row(css: String, n: String, s: String, t: String) = "<tr class=\"$css\"><td></td><td><b>$n</b></td><td><b>$s</b></td><td>$t</td></tr>"
        val now = ZonedDateTime.of(2026, 1, 15, 19, 20, 0, 0, ZoneId.of("Europe/Bucharest")).toInstant().toEpochMilli()
        val rest = row("bggreen", "Nod B", "STOP", "19:06:06") + row("bggrey", "Nod C", "OFFLINE", "17:21:58") + row("bggreen", "Nod D", "ONLINE", "16:53:21")
        // The owner's report: an ONLINE node was shown as transmitting.
        val idle = RoLinkLive.parse("data: <table>" + row("bggreen", "Nod A", "STOP", "19:15:22") + rest)
        check(idle.size == 4 && RoLinkLive.current(idle).isEmpty()) { idle }
        check(RoLinkLive.line(idle, now) == "Nimeni în emisie\nUltimul: Nod A\n19:15 • acum 4 min") { RoLinkLive.line(idle, now) }
        val talk = RoLinkLive.parse("data: <table>" + row("bgred", "Nod A", "* TALK *", "19:15:22") + rest)
        check(RoLinkLive.current(talk).map { it.node } == listOf("Nod A") && RoLinkLive.line(talk, now) == "● În emisie: Nod A")
        // The word alone or the red row alone is enough; a lost stream never claims a transmission.
        check(RoLinkLive.parse(row("x", "N", "* TALK *", "19:00:00")).single().live && RoLinkLive.parse(row("bgred", "N", "?", "19:00:00")).single().live)
        check(RoLinkLive.line(talk, now, false).let { "În emisie" !in it && "Nod A" in it && it.startsWith("Reconectare") })
        // A node that only joined is not the last one that talked.
        val joined = RoLinkLive.parse(row("bggreen", "Nou", "ONLINE", "19:18:00") + row("bggreen", "Nod A", "STOP", "19:15:22")); check("Ultimul: Nod A" in RoLinkLive.line(joined, now))
        check(RoLinkLive.line(joined.take(1), now) == "Nimeni în emisie")

        fun net(ip: String, wifi: Boolean = false, mobile: Boolean = false, vpn: Boolean = false, active: Boolean = false) = PhoneNetwork(wifi, false, mobile, vpn, active, listOf(InetAddress.getByName("fe80::1"), InetAddress.getByName(ip)))
        val vpn = net("100.64.0.9", wifi = true, vpn = true, active = true)
        check(InterfaceIdentity.phone(listOf(vpn, net("192.168.50.7", wifi = true))) == PhoneAddress("192.168.50.7", "Wi-Fi", "100.64.0.9"))
        check(InterfaceIdentity.phone(listOf(vpn, net("10.20.30.40", mobile = true))) == PhoneAddress("10.20.30.40", "date mobile", "100.64.0.9"))
        check(InterfaceIdentity.phone(emptyList()) == PhoneAddress(null, "", null)); check(InterfaceIdentity.phone(listOf(vpn)).ip == null)

        fun cell(dbm: Int?, active: Boolean = false, ch: Int? = 1400, tech: String = "4G LTE", rsrq: Int? = null, sinr: Int? = null, id: Long? = null, ta: Int? = null, pci: Int = 1) = CellReading(tech, active, "", dbm, rsrq, sinr, null, ch, pci, id, null, ta)
        check(listOf(-79, -80, -81, -90, -91, -100, -101, -110, -111).map { CellExplain.level("4G LTE", it) } == listOf(4, 4, 3, 3, 2, 2, 1, 1, 0))
        check(CellExplain.level("2G GSM", -80) == 3 && CellExplain.word(0) == "Foarte slab" && (0..4).map(CellExplain::meaning).toSet().size == 5)
        fun near(a: Double?, b: Double) = a != null && abs(a - b) < 0.01
        check(near(CellExplain.frequency("4G LTE", 1400), 1825.0) && CellExplain.lteBand(1400) == 3 && near(CellExplain.frequency("4G LTE", 6300), 806.0) && CellExplain.frequency("4G LTE", 60000) == null)
        check(near(CellExplain.frequency("5G NR", 640000), 3600.0) && near(CellExplain.frequency("5G NR", 156000), 780.0) && near(CellExplain.frequency("2G GSM", 62), 947.4) && near(CellExplain.frequency("3G UMTS", 10700), 2140.0) && near(CellExplain.frequency("3G UMTS", 3012), 942.4))
        check(CellExplain.band(cell(-100)) == "B3 • 1800 MHz") { CellExplain.band(cell(-100)) }; check(CellExplain.band(cell(-90, tech = "5G NR", ch = 640000).copy(band = 78)) == "n78 • 3500 MHz"); check(CellExplain.band(cell(-90, ch = null)) == "" && CellExplain.bandMeaning(cell(-90, ch = null)) == null)
        check("echilibru" in CellExplain.bandMeaning(cell(-100))!! && "departe" in CellExplain.bandMeaning(cell(-100, ch = 6300))!!)
        // SINR is preferred; an unknown value gives no verdict.
        check(CellExplain.quality(cell(-80, rsrq = -12)) == "bună" && CellExplain.quality(cell(-80, rsrq = -5, sinr = -3))!!.startsWith("acoperit") && CellExplain.quality(cell(-80)) == null)
        check(CellExplain.distance(cell(-80, ta = 10)) == "aprox. 800 m" && CellExplain.distance(cell(-80, ta = 30)) == "aprox. 2,3 km" && CellExplain.distance(cell(-80, ta = 0)) == "sub 100 m" && CellExplain.distance(cell(-80)) == null)
        check(CellExplain.site(cell(-80, id = 256L * 100 + 7)) == "stația 100, sectorul 7" && CellExplain.site(cell(-80)) == null)
        val lte = cell(-100, true); val nr = cell(-95, true, 640000, "5G NR"); check(CellExplain.primary(listOf(lte, nr)) == nr && CellExplain.primary(listOf(cell(-70))) == null && CellExplain.primary(listOf(cell(null, true))) == null)
        check("aproape la fel" in CellExplain.neighbours(lte, listOf(lte, cell(-101)))); check("mai puternică cu 8 dB" in CellExplain.neighbours(lte, listOf(lte, cell(-92), cell(-120)))); check("cu 20 dB" in CellExplain.neighbours(lte, listOf(lte, cell(-120))))
        check(CellExplain.neighbours(lte, listOf(lte, cell(-60, ch = 6300))) == "Se mai aude o celulă."); check("nu raportează" in CellExplain.neighbours(lte, listOf(lte)))
        println("Cells, phone address and RoLink v0.33: PASS")
    }
}
