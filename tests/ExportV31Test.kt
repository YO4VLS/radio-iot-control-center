package ro.radioiot.control

import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory

/** v0.31: own track as GPX and messages as CSV. */
object ExportV31Test {
    private fun check(name: String, ok: Boolean) { require(ok) { "FAIL: $name" }; println("PASS: $name") }
    @JvmStatic fun main(args: Array<String>) {
        val t0 = 1_800_000_000_000L; val h = 3_600_000L; val b = AprsBook()
        b.move(45.0, 25.0, 5f, t0); b.move(45.01, 25.0, 5f, t0 + 60_000); b.move(45.02, 25.0, 5f, t0 + 120_000)
        for (i in 1..6) b.move(45.02, 25.0, 5f, t0 + 120_000 + i * h); b.move(45.03, 25.0, 5f, t0 + 120_000 + 6 * h + 60_000)
        check("Parked with GPS on stays one segment", b.ownTrack.size == 4 && b.ownTrack.count { it.start } == 1)
        b.move(46.0, 26.0, 5f, t0 + 12 * h); b.move(46.01, 26.0, 5f, t0 + 12 * h + 60_000)
        check("A long pause opens a new segment, the map shows the last one", b.ownTrack.count { it.start } == 2 && b.own.size == 2)
        val c = AprsBook(); c.read(b.write()); check("Timed track survives storage", c.ownTrack == b.ownTrack)
        val old = org.json.JSONObject(b.write()).apply { remove("ownTrack") }.toString(); val v30 = AprsBook(); v30.read(old); v30.prune(t0 + 13 * h); check("History written by v0.30 still opens", v30.own.size == 2 && v30.ownTrack.isEmpty())
        c.prune(t0 + 7 * 24 * h + 6 * h); check("Track points expire one by one", c.ownTrack.size == 3)

        val gpx = AprsExport.gpx(b.ownTrack, "APRS N0CALL <&\">", "0.31.0"); val d = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(gpx.byteInputStream())
        val ns = "http://www.topografix.com/GPX/1/1"; val pts = d.getElementsByTagNameNS(ns, "trkpt"); val first = pts.item(0)
        check("GPX is valid XML with segments and UTC times", d.documentElement.getAttribute("version") == "1.1" && pts.length == 6 && d.getElementsByTagNameNS(ns, "trkseg").length == 2 && first.attributes.getNamedItem("lat").nodeValue == "45.00000" && first.textContent == "2027-01-15T08:00:00Z" && d.getElementsByTagNameNS(ns, "name").item(0).textContent == "APRS N0CALL <&\">")
        check("Decimal point does not depend on the phone language", java.util.Locale.getDefault().let { l -> java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ro-RO")); try { AprsExport.gpx(b.ownTrack, "x", "1").contains("lat=\"45.01000\"") } finally { java.util.Locale.setDefault(l) } })

        val me = "N0CALL-9"; b.add(AprsPacket("N1CALL", "APRS", emptyList(), AprsProtocol.message(me, "=1+1, \"ok\"", "5")), true, t0 + 2000, me)
        b.outgoing["77"] = AprsOutgoing(AprsPacket(me, "APZRIO", emptyList(), AprsProtocol.message("N1CALL", "Salut", "77")), "N1CALL", "77", true, "ACK primit de la N1CALL", 1, t0 + 1000)
        val rows = AprsExport.csv(b, me, ZoneId.of("Europe/Bucharest")).split("\r\n")
        check("CSV in time order, quoted", rows[1] == "\"2027-01-15 10:00:01\",\"trimis\",\"N0CALL-9\",\"N1CALL\",\"Salut\",\"77\",\"RF\",\"ACK primit de la N1CALL\"" && rows[2].contains(",\"primit\",\"N1CALL\",\"N0CALL-9\",") && rows.size == 4)
        check("Received text cannot become a spreadsheet formula", rows[2].contains("\"'=1+1, \"\"ok\"\"\"") && AprsExport.cell("@x") == "\"'@x\"" && AprsExport.cell("a=b") == "\"a=b\"")
    }
}
