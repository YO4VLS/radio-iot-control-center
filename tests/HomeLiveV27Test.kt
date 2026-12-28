package ro.radioiot.control

import java.time.ZonedDateTime
import java.time.ZoneId

fun main() {
    // Same markup as the official stream; the nodes are invented.
    fun row(css: String, n: String, s: String, t: String) = "<tr class=\"$css\"><td></td><td><small><b>$n</b></small></td><td><b>$s</b></td><td>$t</td></tr>"
    val head = "data: <div>R@</div><table><thead><tr><th>nod</th></tr></thead><tbody>"
    val now = ZonedDateTime.of(2026, 1, 15, 12, 0, 0, 0, ZoneId.of("Europe/Bucharest")).toInstant().toEpochMilli()
    val idle = RoLinkLive.parse(head + row("bggreen", "Nod A &amp; B", "STOP", "11:48:00") + row("bggreen", "Nod C", "STOP", "11:00:00") + "</tbody></table>")
    check(idle.size == 2 && idle[0].node == "Nod A & B" && RoLinkLive.current(idle).isEmpty()) { idle }
    check(RoLinkLive.line(idle, now) == "Nimeni în emisie\nUltimul: Nod A & B\n11:48 • acum 12 min") { RoLinkLive.line(idle, now) }
    val live = RoLinkLive.parse(head + row("bgred", "Nod C", "START", "11:59:58") + row("bggreen", "Nod A", "STOP", "11:48:00"))
    check(RoLinkLive.line(live, now) == "● În emisie: Nod C")
    check(RoLinkLive.parse(head + row("bggrey", "Nod D", "OFF", "11:59:58")).none { it.live })
    check(RoLinkLive.parse("data: [11:17:39+0]").isEmpty() && RoLinkLive.parse(row("x", "", "STOP", "11:00:00")).isEmpty()); check(RoLinkLive.line(emptyList(), now) == "Nimeni în emisie")
    check(RoLinkLive.line(listOf(RoLinkTalk("N", false, "23:00:00")), now).endsWith("acum 13 h 0 min"))
    // Directory page.
    val page = """x var receivers = [{"label":"Sat","location":{"coordinates":[25.0,45.0],"type":"Point"},"receivers":[{"label":"Test <br> HF 0-30 MHz","url":"http://kiwi.example:8073/","type":"KiwiSDR"},{"label":"2m / 70cm","url":"https://owrx.example/","type":"OpenWebRX"},{"label":"rău","url":"javascript:alert(1)","type":"WebSDR"},{"label":"rău2","url":"http://u:p@x.example/","type":"WebSDR"}]},
      {"label":"NY","location":{"coordinates":[-74.0,40.7],"type":"Point"},"receivers":[{"label":"Airband KJFK","url":"http://web.example:8901/","type":"WebSDR"}]}]; ${'$'}('.map')"""
    val l = SdrDirectory.parse(page); check(l.size == 3 && l[0].name == "Test HF 0-30 MHz") { l }; check(SdrDirectory.read(SdrDirectory.write(l)) == l); check(SdrDirectory.read("stricat").isEmpty())
    check(runCatching { SdrDirectory.parse("<html>") }.isFailure)
    check(SdrDirectory.filter(l, "", 1, "", 0, null).size == 2 && SdrDirectory.filter(l, "", 2, "", 0, null).single().first.type == "WebSDR"); check(SdrDirectory.filter(l, "", 0, "", 1, null).single().first.type == "KiwiSDR"); check(SdrDirectory.filter(l, "kjfk", 0, "", 3, null).size == 1)
    val near = SdrDirectory.filter(l, "", 0, "", 0, 44.4 to 26.1); check(near[0].second!! in 80..150 && near.last().second!! in 7000..8500)
    val (kiwi, owrx, web) = l; check(SdrDirectory.tuned(kiwi, 7_074_000, "USB") == "http://kiwi.example:8073/?f=7074usbz8"); check(SdrDirectory.tuned(owrx, 145_500_000, "NFM") == "https://owrx.example/#freq=145500000,mod=nfm"); check(SdrDirectory.tuned(web, 14_100_500, "CW") == "http://web.example:8901/?tune=14100.5cw"); check(SdrDirectory.tuned(kiwi, null, "AM") == kiwi.url)
    for ((y, x, r) in listOf(Triple(51.5, 0.0, "Europa"), Triple(64.1, -21.9, "Europa"), Triple(41.4, 2.2, "Europa"), Triple(38.7, -9.1, "Europa"), Triple(-33.9, 18.4, "Africa"), Triple(36.8, 10.2, "Africa"), Triple(35.7, 139.7, "Asia"), Triple(25.3, 51.5, "Asia"), Triple(-33.9, 151.2, "Oceania"), Triple(-41.3, 174.8, "Oceania"), Triple(21.3, -157.9, "Oceania"), Triple(-23.5, -46.6, "America de Sud"), Triple(20.7, 105.3, "Asia"))) check(SdrDirectory.region(y, x) == r) { "$y $x ${SdrDirectory.region(y, x)}" }
    // Card texts.
    val p = MetPoint(now, 3.6, null, null, 5.0, null, null, null, "rain_day", 1.2, 1, null); val w = HomeLive.weatherLine(p); check(w.startsWith("4 °C") && "18 km/h" in w && "1,2 mm" in w) { w }
    check(HomeLive.passLine("ISS (ZARYA)", SatPass(now - 1000, now, now + 1000, 50.0, 0.0, 0.0), now) == "ISS este deasupra acum")
    // QO-100 without an own antenna: the frequency goes in the address of the first receiver, and both appear under the satellite filter.
    val qo = SdrDirectory.qo100; check(SdrDirectory.tuned(qo[0], 10_489_750_000L, "USB") == "https://eshail.batc.org.uk/nb/?tune=10489750usb") { SdrDirectory.tuned(qo[0], 10_489_750_000L, "USB") }
    val all = SdrDirectory.merged(listOf(qo[1]), l + qo[0]); check(all.size == l.size + 2 && all[0] == qo[1]) { all }
    check(SdrDirectory.filter(all, "", 0, "", SdrDirectory.QO100_BAND, null).map { it.first }.containsAll(qo) && qo.all { SdrDirectory.region(it.lat, it.lon) == "Europa" })
    println("Home live v0.27: PASS")
}
