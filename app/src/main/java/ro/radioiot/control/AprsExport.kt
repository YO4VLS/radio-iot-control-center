package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.net.Uri
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

/** Files with the own track and the messages, written only where the user chooses. */
object AprsExport {
    const val GPX = 7982; const val CSV = 7983; const val REACH = 7984
    private fun xml(s: String) = s.filter { it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    /** GPX 1.1, one track segment for every uninterrupted part, times in UTC. */
    fun gpx(points: List<OwnPoint>, name: String, version: String): String {
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Radio and IoT Control Center ${xml(version)}\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n<trk><name>${xml(name)}</name>\n")
        points.forEachIndexed { i, p ->
            if (i == 0 || p.start) out.append(if (i == 0) "<trkseg>\n" else "</trkseg>\n<trkseg>\n")
            out.append(String.format(Locale.ROOT, "<trkpt lat=\"%.5f\" lon=\"%.5f\"><time>%s</time></trkpt>\n", p.lat, p.lon, Instant.ofEpochSecond(p.at / 1000)))
        }
        return out.append(if (points.isEmpty()) "" else "</trkseg>\n").append("</trk>\n</gpx>\n").toString()
    }
    /** Received text comes from anyone on the air: a cell that a spreadsheet would run as a formula gets an apostrophe. */
    fun cell(s: String): String { val t = s.filter { it >= ' ' }.let { if (it.firstOrNull() in setOf('=', '+', '-', '@')) "'$it" else it }; return "\"" + t.replace("\"", "\"\"") + "\"" }
    fun csv(b: AprsBook, me: String, zone: ZoneId): String {
        val f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(zone)
        val rows = b.incoming.values.map { it.at to listOf("primit", it.from, me, it.text, it.id.orEmpty(), "", "") } +
            b.outgoing.values.map { it.at to listOf("trimis", it.packet.source, it.recipient, AprsProtocol.readMessage(it.packet.info)?.text.orEmpty(), it.id, if (it.rf) "RF" else "IS", it.state) }
        return "\uFEFFdata,sens,de la,catre,text,id,ruta,stare\r\n" + rows.sortedBy { it.first }.joinToString("") { (at, r) -> (listOf(f.format(Instant.ofEpochMilli(at))) + r).joinToString(",", postfix = "\r\n") { cell(it) } }
    }
    fun intent(kind: Int): Intent {
        val day = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm").withZone(ZoneId.systemDefault()).format(Instant.now())
        return Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (kind == GPX) "application/gpx+xml" else "text/csv").putExtra(Intent.EXTRA_TITLE, if (kind == GPX) "traseu-aprs-$day.gpx" else if (kind == REACH) "receptii-aprs-$day.csv" else "mesaje-aprs-$day.csv")
    }
    /** Works from the stored history, so it does not matter whether the APRS screen still exists after the file was chosen. */
    fun save(a: Activity, kind: Int, to: Uri) {
        AprsStore.open(a); val b = AprsStore.book; val me = AprsProtocol.normalize(a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE).getString("call", "").orEmpty())
        val text = if (kind == GPX) gpx(b.ownTrack, "APRS $me".trim(), appVersion(a)) else if (kind == REACH) AprsReach.log.csv(ZoneId.systemDefault()) else csv(b, me, ZoneId.systemDefault()); val app = a.applicationContext
        val io = Executors.newSingleThreadExecutor(); io.execute {
            val r = runCatching { app.contentResolver.openOutputStream(to, "wt")?.use { it.write(text.toByteArray()) } ?: error("Fișier indisponibil") }
            a.runOnUiThread { Notice.makeText(app, r.fold({ if (kind == GPX) "Traseu exportat" else if (kind == REACH) "Jurnal exportat" else "Mesaje exportate" }, { "Export nereușit: ${it.message}" }), Notice.LENGTH_LONG).show() }
        }; io.shutdown()
    }
}
