package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.net.Uri
import java.time.Instant
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

/** Where a descending sonde will probably come down: its own fall speed, and the wind it measured itself on the way up. */
data class SondeLanding(val lat: Double, val lon: Double, val seconds: Int, val drift: Double, val ownWind: Boolean) {
    companion object {
        /** Terrain height is not known to the application. */
        const val GROUND = 200.0; private const val SCALE = 7400.0; private const val DEGREE = 111_195.0
        fun estimate(t: SondeTrack): SondeLanding? {
            val trail = t.trail; val end = trail.lastOrNull() ?: return null; val fall = -(t.climb() ?: return null); val top = trail.maxByOrNull { it.second.third }!!
            if (fall < 1.5 || end.second.third <= GROUND + 50 || top.second.third - end.second.third < 150) return null
            // Wind per 500 m layer: horizontal movement between two points about half a minute apart.
            val wind = HashMap<Int, DoubleArray>(); var a = 0
            for (b in trail.indices) { while (trail[b].first - trail[a].first > 30_000 && a < b - 1) a++; val s = (trail[b].first - trail[a].first) / 1000.0; if (s < 15 || s > 60) continue
                val p = trail[a].second; val q = trail[b].second; val w = wind.getOrPut(((p.third + q.third) / 1000).toInt()) { DoubleArray(3) }
                w[0] += (q.first - p.first) * DEGREE / s; w[1] += (q.second - p.second) * DEGREE * cos(Math.toRadians(q.first)) / s; w[2] += 1.0 }
            var h = end.second.third; var lat = end.second.first; var lon = end.second.second; var time = 0.0; var known = 0; var all = 0
            val lowest = wind.keys.minOrNull() ?: return null
            while (h > GROUND && time < 4 * 3600) {
                // With a constant drag the speed falls with the square root of the air density.
                val v = max(1.5, fall * exp((h - end.second.third) / (2 * SCALE))); val dt = min(10.0, (h - GROUND) / v); val key = (h / 500).toInt(); all++
                val w = wind[key] ?: wind[wind.keys.minByOrNull { abs(it - key) }!!]!!; if (key >= lowest) known++
                lat += w[0] / w[2] * dt / DEGREE; lon += w[1] / w[2] * dt / (DEGREE * cos(Math.toRadians(lat))); h -= v * dt; time += dt }
            return SondeLanding(lat, lon, time.roundToInt(), AprsProtocol.distance(end.second.first, end.second.second, lat, lon), known >= all * .8)
        }
    }
}

/** GPX 1.1 with altitude, for map and hiking applications. */
object SondeExport {
    const val GPX = 7984; private var chosen = ""
    fun intent(serial: String): Intent { chosen = serial; return Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/gpx+xml").putExtra(Intent.EXTRA_TITLE, "radiosonda-${serial.filter { it.isLetterOrDigit() || it == '-' }}.gpx") }
    fun gpx(t: SondeTrack, version: String): String {
        fun xml(s: String) = s.filter { it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        fun at(lat: Double, lon: Double) = String.format(Locale.ROOT, "lat=\"%.6f\" lon=\"%.6f\"", lat, lon)
        val out = StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Radio and IoT Control Center ${xml(version)}\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        t.trail.lastOrNull()?.let { (time, p) -> out.append("<wpt ${at(p.first, p.second)}><ele>${p.third.roundToInt()}</ele><time>${Instant.ofEpochSecond(time / 1000)}</time><name>${xml(t.serial)} ultima pozitie</name></wpt>\n") }
        SondeLanding.estimate(t)?.let { out.append("<wpt ${at(it.lat, it.lon)}><name>${xml(t.serial)} aterizare estimata</name></wpt>\n") }
        out.append("<trk><name>${xml(t.serial)}</name>\n<trkseg>\n"); var last = 0L
        for ((time, p) in t.trail) { if (last > 0 && time - last > 300_000) out.append("</trkseg>\n<trkseg>\n"); last = time
            out.append("<trkpt ${at(p.first, p.second)}><ele>${p.third.roundToInt()}</ele><time>${Instant.ofEpochSecond(time / 1000)}</time></trkpt>\n") }
        return out.append("</trkseg>\n</trk>\n</gpx>\n").toString()
    }
    fun save(a: Activity, to: Uri, serial: String = chosen) {
        SondeStore.load(a); val t = SondeStore.list().firstOrNull { it.serial == serial }; if (t == null) { Notice.makeText(a, "Sonda nu mai este în listă.", Notice.LENGTH_LONG).show(); return }
        val text = gpx(t, appVersion(a)); val app = a.applicationContext; val io = Executors.newSingleThreadExecutor()
        io.execute { val r = runCatching { app.contentResolver.openOutputStream(to, "wt")?.use { it.write(text.toByteArray()) } ?: error("Fișier indisponibil") }
            a.runOnUiThread { Notice.makeText(app, r.fold({ "Traseu exportat" }, { "Export nereușit: ${it.message}" }), Notice.LENGTH_LONG).show() } }; io.shutdown()
    }
}
