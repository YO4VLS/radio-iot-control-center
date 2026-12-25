package ro.radioiot.control

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.roundToInt

object AprsIss {
    const val ID = 25544; const val UHF = 437_825_000L; const val STATUS = "https://www.ariss.org/current-status-of-iss-stations.html"
    private val stations = setOf("RS0ISS", "NA1SS", "DP0ISS", "OR4ISS", "ARISS")
    /** True only when the path shows that the station on the ISS really repeated the packet. */
    fun repeated(p: AprsPacket) = p.path.any { it.endsWith("*") && it.dropLast(1).substringBefore('-') in stations }
    fun line(p: SatPass, now: Long, zone: TimeZone): String {
        fun f(s: String, t: Long) = SimpleDateFormat(s, Locale.ROOT).apply { timeZone = zone }.format(Date(t))
        return (if (p.start <= now) "acum" else f("dd.MM HH:mm", p.start)) + "–${f("HH:mm", p.end)} • maxim ${p.maxElevation.roundToInt()}° • ${AprsGeo.compass(p.from)} → ${AprsGeo.compass(p.to)}"
    }
    fun live(s: Sgp4, now: Long, lat: Double, lon: Double): String { val l = SatMath.look(s, now, lat, lon); val d = SatMath.doppler(s, now, lat, lon, UHF)
        return "ISS deasupra acum: azimut ${l.azimuth.roundToInt()}° (${AprsGeo.compass(l.azimuth)}), elevație ${l.elevation.roundToInt()}°, ${l.km.roundToInt()} km" + String.format(Locale.ROOT, "\nPe 437,825 MHz ascultă la %.3f MHz (Doppler %+.1f kHz)", (UHF + d) / 1e6, d / 1000).replace('.', ',') }
}

/** ISS passes on the APRS screen, from the stored satellite list. Never tunes or keys a radio. */
class AprsIssCard(private val a: Activity, private val ui: PanelUi, parent: LinearLayout, private val book: AprsBook, private val here: () -> Pair<Double, Double>?, private val me: () -> String, private val profile: (Int) -> Unit, private val satellites: () -> Unit) {
    private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); private var closed = false; private var busy = false
    private val now = ui.text("Se calculează…", 15f, true).apply { tag = "aprs:iss:next" }; private val more = ui.text("", 13f); private val heard = ui.text("", 13f).apply { tag = "aprs:iss:heard" }
    private val status = ui.text("Se citesc rapoartele AMSAT…", 13f).apply { tag = "aprs:iss:status" }
    private val open = ui.button("Deschide Sateliți") { satellites() }; private var orbit: Orbit? = null; private var model: Sgp4? = null; private var passes: List<SatPass> = emptyList(); private var place: Pair<Double, Double>? = null; private var at = 0L; private var reason = ""
    init {
        val c = ui.card(parent, "Treceri ISS"); ui.put(c, now, 4); ui.put(c, more, 6); ui.put(c, open, 4)
        ui.put(c, CheckBox(a).apply { text = "Anunță trecerile ISS"; tag = "aprs:iss:alert"; minHeight = ui.dp(48); isChecked = AprsIss.ID in SatAlerts.rules(a).ids; setOnCheckedChangeListener { b, on -> alert(b, on) } }, 0)
        ui.put(c, ui.text("Auzite prin ISS", 14f, true), 2); ui.put(c, heard, 6)
        ui.rows(c, listOf(ui.button("Profil 145,825") { profile(3) }.apply { tag = "aprs:iss:vhf" }, ui.button("Profil 437,825") { profile(4) }.apply { tag = "aprs:iss:uhf" }), 2, 4)
        ui.put(c, ui.text("Ce s-a auzit de pe ISS", 14f, true), 2); ui.put(c, status, 2)
        ui.put(c, ui.text("Rapoarte trimise de radioamatori la AMSAT, din toată lumea. Starea oficială este pe pagina ARISS.", 12f), 4)
        ui.put(c, ui.button("Actualizează rapoartele") { reports(true) }.apply { tag = "aprs:iss:reports" }, 4)
        ui.put(c, ui.button("Starea oficială • ariss.org") { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AprsIss.STATUS))) }.onFailure { Notice.makeText(a, "Browser absent", Notice.LENGTH_SHORT).show() } }, 4)
        ui.put(c, ui.text("O trecere nu înseamnă că APRS este pornit pe ISS. Frecvența activă s-a schimbat în 2026; verifică pagina ARISS și setează manual radioul. Profilul schimbă numai calea și intervalul.", 12f), 0); tick(); reports(false)
    }
    /** Reads the reports at most once in 30 minutes unless the user asks. */
    private fun reports(asked: Boolean) {
        val t = System.currentTimeMillis(); kept?.let { if (!asked && t - it.first < 1_800_000) { show(it); return } }; if (asked) status.text = "Se citesc rapoartele AMSAT…"
        io.execute { val r = runCatching { IssReports.radios.map { it to IssReports.parse(PanelForm.download(IssReports.url(it.key), 512 * 1024)) } }
            main.post { if (!closed) r.onSuccess { val k = System.currentTimeMillis() to it; kept = k; show(k) }.onFailure { val k = kept; if (k != null) show(k, "Actualizarea nu a reușit.\n") else status.text = "Rapoartele nu pot fi citite acum. Verifică internetul și apasă Actualizează." } } }
    }
    private fun show(k: Pair<Long, List<Pair<IssReports.Radio, List<IssReports.Report>>>>, before: String = "") { val t = System.currentTimeMillis(); status.text = before + k.second.joinToString("\n") { IssReports.line(it.first, it.second, t) } + "\nCitite " + AprsGeo.age(k.first, t).let { if (it.startsWith("acum")) it else "acum $it" } }
    private fun alert(box: CompoundButton, on: Boolean) {
        val r = SatAlerts.rules(a); if (on && r.ids.size >= SatAlerts.MAX && AprsIss.ID !in r.ids) { Notice.makeText(a, "Cel mult ${SatAlerts.MAX} sateliți cu alerte", Notice.LENGTH_LONG).show(); box.isChecked = false; return }
        a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE).edit().putString("satAlerts", (if (on) r.ids + AprsIss.ID else r.ids - AprsIss.ID).joinToString(",")).apply(); SatAlerts.refresh(a)
        if (on && android.os.Build.VERSION.SDK_INT >= 33 && !SatAlerts.allowed(a)) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), SatPanel.NOTIFY)
        if (on) Notice.makeText(a, "Alertă de la ${r.minimum}° în sus, cu ${r.lead} min înainte. Se reglează în Sateliți.", Notice.LENGTH_LONG).show()
    }
    /** Called about every second and a half while the screen is open. */
    fun tick() {
        if (closed) return; val t = System.currentTimeMillis(); val p = here(); val moved = p != null && (place == null || AprsProtocol.distance(p.first, p.second, place!!.first, place!!.second) > 20)
        if (!busy && (at == 0L || t - at > 600_000 || moved || p == null && place != null || passes.firstOrNull()?.let { it.end < t } == true)) calculate(p, t)
        val s = model; val here = place; val next = passes.firstOrNull { it.end >= t }; val zone = TimeZone.getDefault()
        val line = when { at == 0L -> "Se calculează…"; reason.isNotEmpty() -> reason; next == null -> "Nicio trecere peste 5° în următoarele 48 de ore."; next.start <= t && s != null && here != null -> runCatching { AprsIss.live(s, t, here.first, here.second) }.getOrDefault("ISS deasupra acum"); else -> "Urmează: " + AprsIss.line(next, t, zone) }
        if (now.text.toString() != line) now.text = line
        val rest = if (reason.isNotEmpty()) "" else passes.filter { it.end >= t }.drop(1).take(3).joinToString("\n") { AprsIss.line(it, t, zone) } + (orbit?.let { val d = (t - it.epochMs) / 86_400_000L; if (d > 7) "\nElemente orbitale vechi de $d zile; actualizează-le din Sateliți." else "" } ?: "")
        if (more.text.toString() != rest) more.text = rest; more.visibility = if (rest.isBlank()) View.GONE else View.VISIBLE; open.visibility = if (reason.isEmpty()) View.GONE else View.VISIBLE
        val mine = me(); val l = book.stations.values.filter { AprsIss.repeated(it.packet) }.sortedByDescending { it.time }.take(6).joinToString("\n") { (if (it.packet.source == mine) "Tu, " else "") + it.packet.source + " • " + (if (it.source == "RF") "radio" else "internet") + " • " + AprsGeo.age(it.time, t) }.ifEmpty { "Niciun pachet repetat de ISS în istoric." }
        if (heard.text.toString() != l) heard.text = l
    }
    private fun calculate(p: Pair<Double, Double>?, t: Long) {
        busy = true
        io.execute {
            val f = File(a.filesDir, "satellites/gp.csv"); val o = runCatching { if (f.exists()) OrbitData.parse(f.readText()).firstOrNull { it.id == AprsIss.ID } else null }.getOrNull(); val s = o?.let { runCatching { Sgp4(it) }.getOrNull() }
            val why = when { p == null -> "Lipsește poziția. Ia locatorul din GPS în Sateliți sau reia configurarea APRS."; s == null -> "Lipsește lista de sateliți. Deschide Sateliți ca să se descarce."; else -> "" }
            val l = if (why.isEmpty()) runCatching { SatMath.passes(s!!, t, 48, p!!.first, p.second, 5.0) }.getOrDefault(emptyList()) else emptyList()
            main.post { busy = false; if (!closed) { orbit = o; model = s; place = p; passes = l; reason = why; at = t; tick() } }
        }
    }
    fun close() { closed = true; io.shutdownNow() }
    private companion object { @Volatile var kept: Pair<Long, List<Pair<IssReports.Radio, List<IssReports.Report>>>>? = null }
}
