package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.*
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Satellite passes, Doppler and QO-100. Orbits are calculated on the phone; downloads happen only on request. */
class SatPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val transmit: (TxDraft) -> Unit) {
    companion object { const val IMPORT = 7976 }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val file = File(a.filesDir, "satellites/gp.csv"); private val io = Executors.newSingleThreadExecutor(); private val main = Handler(Looper.getMainLooper()); @Volatile private var closed = false
    private var orbits = emptyList<Orbit>(); private var chosen: Orbit? = null; private var sgp: Sgp4? = null; private var place: Pair<Double, Double>? = null
    private lateinit var info: TextView; private lateinit var name: TextView; private lateinit var live: TextView; private lateinit var passes: LinearLayout; private lateinit var down: EditText; private lateinit var up: EditText; private lateinit var follow: CheckBox; private lateinit var geo: TextView
    private val local = SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT)
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Satelit") { showLive() }; main.postDelayed(this, 1000) } }
    fun close() { closed = true; main.removeCallbacksAndMessages(null); io.shutdownNow() }

    fun render() {
        ui.put(root, ui.text("Sateliți și QO-100", 26f, true), 4)
        ui.put(root, ui.text("Orele sunt cele ale telefonului. Calculele se fac local.", 14f), 12)
        val p = ui.card(root, "Poziția mea")
        ui.labeled(p, "Locator (exemplu KN44 sau KN44HD)", form.field(prefs.getString("hamLocator", "").orEmpty(), caps = true) { prefs.edit().putString("hamLocator", it.trim().uppercase(Locale.ROOT)).apply(); locate(); showGeo(); calculate(); track() }.apply { tag = "sat:locator" })
        val s = ui.card(root, "Satelit"); name = ui.text("", 20f, true); live = ui.text("", 15f).apply { fontFeatureSettings = "tnum" }; ui.put(s, name, 4); ui.put(s, live, 8)
        ui.rows(s, listOf(ui.button("Alege satelitul") { choose() }.apply { tag = "sat:choose" }, ui.button("Frecvențe SatNOGS") { satnogs() }), 2)
        down = form.field(prefs.getString("satDown", "145.800").orEmpty(), true) { prefs.edit().putString("satDown", it).apply(); track() }; up = form.field(prefs.getString("satUp", "").orEmpty(), true) { prefs.edit().putString("satUp", it).apply() }; form.pair(s, "Downlink (MHz)", down, "Uplink (MHz)", up)
        follow = CheckBox(a).apply { text = "Corectează continuu Doppler la recepție, și cu ecranul acesta închis"; isChecked = SdrPlayback.track != null; tag = "sat:follow"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, _ -> track() } }; ui.put(s, follow)
        ui.rows(s, listOf(ui.button("Ascultă downlink") { val hz = PanelForm.mhz(down.text.toString()) ?: error("Downlink invalid"); track(); listen(if (follow.isChecked) hz else hz + shift(hz), if (hz in 10_000_000_000..11_000_000_000) RxMode.USB else RxMode.NFM) }, ui.button("Pregătește uplink") { val hz = PanelForm.mhz(up.text.toString()); if (hz == null) form.toast("Completează uplinkul") else transmit(TxDraft(hz, sat = target())) }), 2)
        ui.put(s, ui.text("Frecvențele sunt cele de pe satelit. La emisie, corecția Doppler se recalculează continuu cât timp transmiți.", 12f), 0)
        passes = ui.card(root, "Treceri în următoarele 48 de ore")
        val d = ui.card(root, "Elemente orbitale"); info = ui.text("Se citesc…", 14f); ui.put(d, info); ui.rows(d, listOf(ui.button("Actualizează din CelesTrak") { update() }, ui.button("Importă fișier TLE / CSV") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT) }), 2)
        ui.put(d, ui.text("Actualizează cel mult de câteva ori pe săptămână. Elementele mai vechi de 14 zile dau ore imprecise.", 12f), 0)
        qo100(); locate(); showGeo(); showLive(); main.post(tick)
        io.execute { val r = runCatching { if (file.exists()) OrbitData.parse(file.readText()) else emptyList() }; main.post { if (!closed) { r.onFailure { info.text = "Elementele salvate nu pot fi citite: ${it.message}" }.onSuccess { use(it) } } } }
    }
    private fun locate() { place = runCatching { HamMath.center(prefs.getString("hamLocator", "").orEmpty()) }.getOrNull() }
    private fun target(): SatTrack? { val o = chosen ?: return null; val s = sgp ?: return null; val (y, x) = place ?: return null; return SatTrack(o.name, PanelForm.mhz(down.text.toString()), s, y, x) }
    private fun track() { if (::follow.isInitialized) SdrPlayback.track = if (follow.isChecked) target() ?: SdrPlayback.track.takeIf { orbits.isEmpty() } else null }
    private fun shift(hz: Long): Long { val s = sgp ?: return 0; val (y, x) = place ?: return 0; return runCatching { Math.round(SatMath.doppler(s, System.currentTimeMillis(), y, x, hz)) }.getOrDefault(0) }
    private fun use(l: List<Orbit>) {
        orbits = l; if (l.isEmpty()) { info.text = "Nu există elemente salvate. Actualizează sau importă un fișier."; name.text = "Niciun satelit"; calculate(); return }
        val newest = l.maxOf { it.epochMs }; val days = (System.currentTimeMillis() - newest) / 86400000; info.text = "${l.size} sateliți • cele mai noi elemente au $days zile" + if (days > 14) "\nActualizează: sunt vechi." else ""
        val id = prefs.getInt("satId", 25544); select(l.firstOrNull { it.id == id } ?: l.first())
    }
    private fun select(o: Orbit) { chosen = o; prefs.edit().putInt("satId", o.id).apply(); name.text = o.name; val r = runCatching { Sgp4(o) }; sgp = r.getOrNull(); r.onFailure { live.text = it.message }; if (r.isSuccess) showLive(); calculate(); track() }
    private fun showLive() {
        val s = sgp ?: run { if (chosen == null) live.text = "Alege un satelit după actualizarea elementelor."; return }; val (y, x) = place ?: run { live.text = "Completează locatorul."; return }; val now = System.currentTimeMillis()
        val l = runCatching { SatMath.look(s, now, y, x) }.getOrElse { live.text = it.message; return }; val hz = PanelForm.mhz(down.text.toString()); val d = hz?.let { shift(it) }
        live.text = String.format(Locale.US, "Azimut %.0f° %s • elevație %.0f° • %.0f km%s", l.azimuth, AprsGeo.compass(l.azimuth), l.elevation, l.km, if (l.elevation > 0) "\nVIZIBIL ACUM" else "") + if (d != null) "\nRecepție la ${SdrTuning.mhz(hz + d)} MHz (Doppler ${if (d > 0) "+" else ""}$d Hz)" else ""
    }
    private fun calculate() {
        passes.removeViews(1, passes.childCount - 1); val s = sgp; val at = place; val o = chosen
        if (s == null || at == null || o == null) { ui.put(passes, ui.text(if (at == null) "Completează locatorul." else "Nu există date pentru calcul.", 14f)); return }
        val note = ui.text("Se calculează…", 14f); ui.put(passes, note)
        io.execute { val r = runCatching { SatMath.passes(s, System.currentTimeMillis(), 48, at.first, at.second, 5.0) }; main.post { if (closed || chosen !== o || place != at) return@post; passes.removeViews(1, passes.childCount - 1)
            r.onFailure { ui.put(passes, ui.text("Calcul imposibil: ${it.message}", 14f)) }.onSuccess { l -> if (l.isEmpty()) ui.put(passes, ui.text("Nicio trecere peste 5°.", 14f)); l.take(12).forEach { p -> ui.put(passes, ui.text("${local.format(Date(p.start))} • maxim ${Math.round(p.maxElevation)}° • ${SatMath.duration(p)}", 15f, p.maxElevation >= 40), 0); ui.put(passes, ui.text("${AprsGeo.compass(p.from)} ${Math.round(p.from)}° → ${AprsGeo.compass(p.to)} ${Math.round(p.to)}°", 13f), 8) } } } }
    }
    private fun choose() {
        if (orbits.isEmpty()) { form.toast("Actualizează întâi elementele orbitale"); return }
        var shown = orbits; val list = ListView(a); fun fill() { list.adapter = ArrayAdapter(a, android.R.layout.simple_list_item_1, shown.map { it.name }) }
        val search = form.field { q -> shown = orbits.filter { it.name.contains(q.trim(), true) || it.id.toString() == q.trim() }; fill() }.apply { hint = "Caută nume sau număr NORAD" }; fill()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0); addView(search); addView(list, LinearLayout.LayoutParams(-1, ui.dp(360))) }
        val d = AlertDialog.Builder(a).setTitle("Alege satelitul").setView(box).setNegativeButton("Închide", null).create(); list.setOnItemClickListener { _, _, i, _ -> d.dismiss(); select(shown[i]) }; d.show()
    }
    private fun save(text: String): List<Orbit> { val l = OrbitData.parse(text); file.parentFile?.mkdirs(); val n = File(file.path + ".new"); n.writeText(OrbitData.format(l)); check(n.renameTo(file)) { "Fișier nesalvat" }; return l }
    private fun update() {
        val wait = 6 * 3600000L - (System.currentTimeMillis() - prefs.getLong("satFetched", 0)); if (wait in 1..6 * 3600000L && orbits.isNotEmpty()) { form.toast("Actualizate recent. Următoarea descărcare este posibilă peste ${wait / 3600000 + 1} h."); return }
        info.text = "Se descarcă de la celestrak.org…"
        io.execute { val r = runCatching { save(PanelForm.download(OrbitData.URL, 4_000_000)) }; main.post { if (!closed) r.onSuccess { prefs.edit().putLong("satFetched", System.currentTimeMillis()).apply(); use(it) }.onFailure { info.text = "Descărcare eșuată: ${it.message}. Datele vechi au rămas." } } }
    }
    fun fileResult(result: Int, data: Intent?) { val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return
        io.execute { val r = runCatching { save(a.contentResolver.openInputStream(uri)?.use { i -> val b = i.readNBytesCompat(8_000_000); String(b, Charsets.UTF_8) } ?: error("Fișier indisponibil")) }; main.post { if (!closed) r.onSuccess { use(it) }.onFailure { info.text = "Import eșuat: ${it.message}" } } } }
    private fun satnogs() {
        val o = chosen ?: run { form.toast("Alege întâi satelitul"); return }; form.toast("Se interoghează db.satnogs.org…")
        io.execute { val r = runCatching { val j = JSONArray(PanelForm.download("https://db.satnogs.org/api/transmitters/?format=json&satellite__norad_cat_id=${o.id}", 2_000_000)); (0 until j.length()).map { j.getJSONObject(it) }.filter { it.optBoolean("alive") } }
            main.post { if (closed || a.isFinishing) return@post; r.onFailure { form.toast("SatNOGS: ${it.message}") }.onSuccess { l -> if (l.isEmpty()) { form.toast("Nicio frecvență activă listată"); return@onSuccess }
                fun f(x: org.json.JSONObject, k: String) = if (x.isNull(k)) "" else HamBands.mhz(x.optLong(k)).takeIf { x.optLong(k) > 0 }.orEmpty()
                AlertDialog.Builder(a).setTitle(o.name).setItems(l.map { "${it.optString("description")}\n↓ ${f(it, "downlink_low").ifBlank { "—" }}  ↑ ${f(it, "uplink_low").ifBlank { "—" }}" }.toTypedArray()) { _, i -> down.setText(f(l[i], "downlink_low")); up.setText(f(l[i], "uplink_low")) }.setNegativeButton("Închide", null).show() } } }
    }
    private fun showGeo() { geo.text = place?.let { (y, x) -> val l = SatMath.geo(y, x, SatMath.QO100_LON); if (l.elevation > 0) String.format(Locale.US, "Antenă: azimut %.1f° • elevație %.1f° • %.0f km", l.azimuth, l.elevation, l.km) else "QO-100 este sub orizont din această poziție" } ?: "Completează locatorul pentru orientarea antenei" }
    private fun qo100() {
        val c = ui.card(root, "QO-100 • Es’hail-2 (25,9° E)"); geo = ui.text("", 15f, true).apply { tag = "sat:qo100" }; ui.put(c, geo)
        val d = form.field(prefs.getString("qoDown", "10489.700").orEmpty(), true) { prefs.edit().putString("qoDown", it).apply() }; val lo = form.field(prefs.getString("qoLo", "9750").orEmpty(), true) { prefs.edit().putString("qoLo", it).apply() }; form.pair(c, "Downlink bandă îngustă (MHz)", d, "Oscilator LNB (MHz)", lo); val out = ui.text("", 15f)
        fun values(): Pair<Long, Long> { val x = PanelForm.mhz(d.text.toString()) ?: error("Downlink invalid"); val l = PanelForm.mhz(lo.text.toString()) ?: error("Oscilator invalid"); require(x in 10_489_500_000..10_490_000_000) { "Downlinkul îngust este 10489,500–10490,000 MHz" }; require(x - l in 1_000_000..6_000_000_000) { "Frecvență intermediară invalidă" }; return x to x - l }
        ui.rows(c, listOf(ui.button("Calculează") { out.text = runCatching { val (x, i) = values(); val u = SatMath.qo100Up(x); "Uplink ${HamBands.mhz(u)} MHz • receptor ${HamBands.mhz(i)} MHz" + (SatMath.qo100Refusal(u)?.let { "\n$it" } ?: "") }.getOrElse { it.message } }.apply { tag = "sat:qo:calc" }, ui.button("Ascultă prin LNB") { runCatching { listen(values().second, RxMode.USB) }.onFailure { form.toast(it.message ?: "Date invalide") } }, ui.button("Pregătește uplink") { runCatching { val u = SatMath.qo100Up(values().first); SatMath.qo100Refusal(u)?.let { error(it) }; transmit(TxDraft(u, TxKind.VOICE, TxModulation.USB)) }.onFailure { form.toast(it.message ?: "Date invalide") } }), 3); ui.put(c, out)
        ui.put(c, ui.text("Bandă îngustă: uplink 2400,000–2400,500, downlink 10489,500–10490,000 MHz, fără inversarea benzii laterale. Balize: 10489,500 (CW), 10489,750 și 10490,000 MHz. Frecvență de urgență: 10489,860 MHz.\n\nSemnalul tău nu trebuie să depășească balizele. FM nu se folosește. HackRF singur are putere prea mică: sunt necesare amplificator de 2,4 GHz, filtru și antenă parabolică. Verifică planul curent la amsat-dl.org.", 13f), 0)
    }
}
fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray { val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = read(b); if (n < 0) return out.toByteArray(); out.write(b, 0, n); require(out.size() <= limit) { "Fișier prea mare" } } }
