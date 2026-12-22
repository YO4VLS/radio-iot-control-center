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

/** Satellite passes, Doppler and QO-100. Orbits are calculated on the phone. The locator comes from GPS and the list from CelesTrak, both can be switched off. */
class SatPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val transmit: (TxDraft) -> Unit) {
    companion object { const val IMPORT = 7976; const val LOCATION = 7977; const val NOTIFY = 7978 }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val file = File(a.filesDir, "satellites/gp.csv"); private val io = Executors.newSingleThreadExecutor(); private val main = Handler(Looper.getMainLooper()); @Volatile private var closed = false
    private var orbits = emptyList<Orbit>(); private var chosen: Orbit? = null; private var sgp: Sgp4? = null; private var place: Pair<Double, Double>? = null
    private lateinit var info: TextView; private lateinit var name: TextView; private lateinit var live: TextView; private lateinit var passes: LinearLayout; private lateinit var down: EditText; private lateinit var up: EditText; private lateinit var follow: CheckBox; private lateinit var geo: TextView
    private lateinit var locator: EditText; private lateinit var gps: TextView; private lateinit var auto: CheckBox; private var own = false
    private val finder = StationLocator(a, ::located) { s -> if (!closed && ::gps.isInitialized) gps.text = if (gpsFrom.isBlank()) s else "$gpsFrom\n$s" }; private var gpsFrom = ""
    private var band: LinearBand? = null; private var dial = 0L; private lateinit var alerts: LinearLayout; private lateinit var linear: LinearLayout; private var dialText: TextView? = null; private var liveText: TextView? = null; private var slider: SeekBar? = null
    private val local = SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT)
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Satelit") { showLive(); showDial() }; main.postDelayed(this, 1000) } }
    fun close() { closed = true; finder.stop(); main.removeCallbacksAndMessages(null); io.shutdownNow() }

    fun render() {
        ui.put(root, ui.text("Sateliți și QO-100", 26f, true), 4)
        ui.put(root, ui.text("Orele sunt cele ale telefonului. Calculele se fac local.", 14f), 12)
        val p = ui.card(root, "Poziția mea")
        locator = form.field(prefs.getString("hamLocator", "").orEmpty(), caps = true) { if (!own && auto.isChecked) { auto.isChecked = false; gps.text = "Locator completat manual." }; prefs.edit().putString("hamLocator", it.trim().uppercase(Locale.ROOT)).apply(); locate(); soon(); showGeo(); calculate(); track() }.apply { tag = "sat:locator" }
        ui.labeled(p, "Locator (exemplu KN44 sau KN44HD)", locator); gps = ui.text("", 13f).apply { tag = "sat:gps" }; ui.put(p, gps, 4)
        auto = CheckBox(a).apply { text = "Locator automat din GPS"; tag = "sat:auto"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("satGps", true); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satGps", v).apply(); if (v) position(true) else finder.stop() } }; ui.put(p, auto, 0)
        val s = ui.card(root, "Satelit"); name = ui.text("", 20f, true); live = ui.text("", 15f).apply { fontFeatureSettings = "tnum" }; ui.put(s, name, 4); ui.put(s, live, 8)
        ui.rows(s, listOf(ui.button("Alege satelitul") { choose() }.apply { tag = "sat:choose" }, ui.button("Frecvențe SatNOGS") { satnogs() }), 2)
        down = form.field(prefs.getString("satDown", "145.800").orEmpty(), true) { note("satDown", it); track() }; up = form.field(prefs.getString("satUp", "").orEmpty(), true) { note("satUp", it) }; form.pair(s, "Downlink (MHz)", down, "Uplink (MHz)", up)
        follow = CheckBox(a).apply { text = "Corectează continuu Doppler la recepție, și cu ecranul acesta închis"; isChecked = SdrPlayback.track != null; tag = "sat:follow"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, _ -> track() } }; ui.put(s, follow)
        ui.rows(s, listOf(ui.button("Ascultă downlink") { val hz = PanelForm.mhz(down.text.toString()) ?: error("Downlink invalid"); track(); listen(if (follow.isChecked) hz else hz + shift(hz), if (hz in 10_000_000_000..11_000_000_000) RxMode.USB else RxMode.NFM) }, ui.button("Pregătește uplink") { val hz = PanelForm.mhz(up.text.toString()); if (hz == null) form.toast("Completează uplinkul") else transmit(TxDraft(hz, sat = target())) }), 2)
        ui.put(s, ui.text("Frecvențele sunt cele de pe satelit. La emisie, corecția Doppler se recalculează continuu cât timp transmiți.", 12f), 0)
        linear = ui.card(root, "Transponder liniar (SSB / CW)")
        passes = ui.card(root, "Treceri în următoarele 48 de ore")
        alerts = ui.card(root, "Alerte de treceri"); showAlerts()
        val d = ui.card(root, "Elemente orbitale"); info = ui.text("Se citesc…", 14f); ui.put(d, info); ui.rows(d, listOf(ui.button("Actualizează din CelesTrak") { update() }, ui.button("Importă fișier TLE / CSV") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT) }), 2)
        ui.put(d, CheckBox(a).apply { text = "Actualizează lista automat"; tag = "sat:refresh"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("satAuto", true); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satAuto", v).apply(); if (v) refresh() } }, 0)
        ui.put(d, ui.text("Lista se descarcă la deschiderea ecranului, cel mult o dată pe zi. Elementele mai vechi de 14 zile dau ore imprecise.", 12f), 0)
        qo100(); locate(); showGeo(); showLive(); main.post(tick)
        io.execute { val r = runCatching { if (file.exists()) OrbitData.parse(file.readText()) else emptyList() }; main.post { if (!closed) { r.onFailure { info.text = "Elementele salvate nu pot fi citite: ${it.message}" }.onSuccess { use(it) }; refresh() } } }
        if (auto.isChecked) position(false)
    }
    /** The permission is asked for by itself only once; afterwards only when the user switches the option on. */
    private fun position(asked: Boolean) {
        if (StationLocator.allowed(a)) { gps.text = "Caut poziția…"; finder.start() }
        else if (asked || !prefs.getBoolean("satGpsAsked", false)) { prefs.edit().putBoolean("satGpsAsked", true).apply(); a.requestPermissions(StationLocator.permissions, LOCATION) }
        else gps.text = "Locația nu este permisă. Completează manual sau bifează din nou opțiunea."
    }
    fun permissionResult(code: Int) { if (code == NOTIFY && !closed && ::alerts.isInitialized) { showAlerts(); return }; if (code != LOCATION || closed || !::gps.isInitialized) return; if (StationLocator.allowed(a)) { if (auto.isChecked) position(false) } else gps.text = "Locația nu este permisă. Completează locatorul manual." }
    private fun located(l: android.location.Location, fresh: Boolean) {
        if (closed || !auto.isChecked) return; val s = runCatching { HamMath.locator(l.latitude, l.longitude) }.getOrNull() ?: return
        gpsFrom = "Poziția telefonului, ${AprsGeo.age(l.time, System.currentTimeMillis())}${if (fresh) "" else " (ultima cunoscută)"}"; gps.text = gpsFrom
        if (locator.text.toString().trim().uppercase(Locale.ROOT) != s) { own = true; try { locator.setText(s) } finally { own = false } }
    }
    private fun refresh() { val now = System.currentTimeMillis(); if (!closed && prefs.getBoolean("satAuto", true) && OrbitRefresh.due(now, orbits.isEmpty(), prefs.getLong("satFetched", 0), prefs.getLong("satTried", 0))) fetch(true) }
    private fun locate() { place = runCatching { HamMath.center(prefs.getString("hamLocator", "").orEmpty()) }.getOrNull() }
    private fun target(): SatTrack? { val o = chosen ?: return null; val s = sgp ?: return null; val (y, x) = place ?: return null; return SatTrack(o.name, PanelForm.mhz(down.text.toString()), s, y, x, band) }
    private fun track() { if (::follow.isInitialized) SdrPlayback.track = if (follow.isChecked) target() ?: SdrPlayback.track.takeIf { orbits.isEmpty() } else null }
    private fun shift(hz: Long): Long { val s = sgp ?: return 0; val (y, x) = place ?: return 0; return runCatching { Math.round(SatMath.doppler(s, System.currentTimeMillis(), y, x, hz)) }.getOrDefault(0) }
    private fun use(l: List<Orbit>) {
        orbits = l; if (l.isEmpty()) { info.text = "Nu există elemente salvate. Actualizează sau importă un fișier."; name.text = "Niciun satelit"; chosen = null; sgp = null; band = null; showLinear(); calculate(); return }
        val newest = l.maxOf { it.epochMs }; val days = (System.currentTimeMillis() - newest) / 86400000; info.text = "${l.size} sateliți • cele mai noi elemente au $days zile" + if (days > 14) "\nActualizează: sunt vechi." else ""
        val id = prefs.getInt("satId", 25544); select(l.firstOrNull { it.id == id } ?: l.first())
    }
    /** Frequencies belong to one satellite, so that another choice does not keep showing the previous ones. */
    private fun note(key: String, v: String) { prefs.edit().putString(key, v).apply { chosen?.let { putString("$key:${it.id}", v) } }.apply() }
    private fun select(o: Orbit) { val other = prefs.getInt("satId", 25544) != o.id; chosen = o; if (other) { down.setText(prefs.getString("satDown:${o.id}", if (o.id == 25544) "145.800" else "")); up.setText(prefs.getString("satUp:${o.id}", "")) }; band = LinearBand.parse(prefs.getString("satLin:${o.id}", null)) ?: LinearBand.known(o.id); showLinear(); prefs.edit().putInt("satId", o.id).apply(); name.text = o.name; showAlerts(); val r = runCatching { Sgp4(o) }; sgp = r.getOrNull(); r.onFailure { live.text = it.message }; if (r.isSuccess) showLive(); calculate(); track() }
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
    private var loading = false
    private fun save(text: String): List<Orbit> { val l = OrbitRefresh.merge(runCatching { if (file.exists()) OrbitData.parse(file.readText()) else emptyList() }.getOrDefault(emptyList()), OrbitData.parse(text), System.currentTimeMillis()); file.parentFile?.mkdirs(); val n = File(file.path + ".new"); n.writeText(OrbitData.format(l)); check(n.renameTo(file)) { "Fișier nesalvat" }; return l }
    private fun update() {
        val wait = 6 * 3600000L - (System.currentTimeMillis() - prefs.getLong("satFetched", 0)); if (wait in 1..6 * 3600000L && orbits.isNotEmpty()) { form.toast("Actualizate recent. Următoarea descărcare este posibilă peste ${wait / 3600000 + 1} h."); return }
        fetch(false)
    }
    /** The previous list stays in use until the new one has been read and saved. */
    private fun fetch(silent: Boolean) {
        if (loading) return; loading = true; prefs.edit().putLong("satTried", System.currentTimeMillis()).apply(); val before = info.text
        info.text = (if (silent && orbits.isNotEmpty()) "$before\n" else "") + "Se descarcă de la celestrak.org…"
        io.execute { val r = runCatching { save(PanelForm.download(OrbitData.URL, 4_000_000)).also { prefs.edit().putLong("satFetched", System.currentTimeMillis()).apply() } }
            main.post { loading = false; if (!closed) r.onSuccess { use(it) }.onFailure { info.text = if (orbits.isEmpty()) "Lista nu a putut fi descărcată: ${it.message}. Se reîncearcă la deschiderea ecranului, după 2 ore; o poți cere și acum." else "$before\nDescărcare eșuată: ${it.message}. Lista veche a rămas." } } }
    }
    fun fileResult(result: Int, data: Intent?) { val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return
        io.execute { val r = runCatching { save(a.contentResolver.openInputStream(uri)?.use { i -> val b = i.readNBytesCompat(8_000_000); String(b, Charsets.UTF_8) } ?: error("Fișier indisponibil")) }; main.post { if (!closed) r.onSuccess { use(it) }.onFailure { info.text = "Import eșuat: ${it.message}" } } } }
    private fun satnogs() {
        val o = chosen ?: run { form.toast("Alege întâi satelitul"); return }; form.toast("Se interoghează db.satnogs.org…")
        io.execute { val r = runCatching { val j = JSONArray(PanelForm.download("https://db.satnogs.org/api/transmitters/?format=json&satellite__norad_cat_id=${o.id}", 2_000_000)); (0 until j.length()).map { j.getJSONObject(it) }.filter { it.optBoolean("alive") } }
            main.post { if (closed || a.isFinishing) return@post; r.onFailure { form.toast("SatNOGS: ${it.message}") }.onSuccess { l -> if (l.isEmpty()) { form.toast("Nicio frecvență activă listată"); return@onSuccess }
                fun f(x: org.json.JSONObject, k: String) = if (x.isNull(k)) "" else HamBands.mhz(x.optLong(k)).takeIf { x.optLong(k) > 0 }.orEmpty()
                AlertDialog.Builder(a).setTitle(o.name).setItems(l.map { "${it.optString("description")}\n↓ ${f(it, "downlink_low").ifBlank { "—" }}  ↑ ${f(it, "uplink_low").ifBlank { "—" }}${if (linearOf(o.id, it) != null) "\nTransponder liniar" else ""}" }.toTypedArray()) { _, i -> down.setText(f(l[i], "downlink_low")); up.setText(f(l[i], "uplink_low")); linearOf(o.id, l[i])?.let { b -> store(o.id, b) } }.setNegativeButton("Închide", null).show() } } }
    }
    private fun linearOf(id: Int, x: org.json.JSONObject): LinearBand? {
        fun v(k: String): Long { return if (x.isNull(k)) 0L else x.optLong(k) }
        return LinearBand.listed(id, v("downlink_low"), v("downlink_high"), v("uplink_low"), v("uplink_high"), x.optBoolean("invert"))
    }
    private fun store(id: Int, b: LinearBand) { prefs.edit().putString("satLin:$id", b.store()).apply(); if (chosen?.id == id) { band = b; showLinear(); track() } }

    private val again = Runnable { if (!closed) SatAlerts.refresh(a) { x -> main.post { if (!closed) nextAlert(x) } } }
    private var upcoming: TextView? = null
    private fun soon() { main.removeCallbacks(again); main.postDelayed(again, 1500) }
    private fun nextAlert(x: SatAlert?) { val r = SatAlerts.rules(a); upcoming?.text = when { r.ids.isEmpty() -> "Nicio alertă activă."; !SatAlerts.allowed(a) -> "Notificările aplicației sunt oprite, deci alertele nu apar."; place == null -> "Completează locatorul."; x == null -> "Nicio trecere potrivită în următoarele ${SatAlerts.HOURS} de ore."; else -> "Urmează ${SatAlerts.short(x.name)}: ${local.format(Date(x.pass.start)).dropLast(3)}, maxim ${Math.round(x.pass.maxElevation)}°. Alertă la ${local.format(Date(x.at)).substring(6, 11)}." } }
    private fun showAlerts() {
        val c = alerts; c.removeViews(1, c.childCount - 1); val r = SatAlerts.rules(a); val o = chosen
        fun change(ids: Set<Int>) { prefs.edit().putString("satAlerts", ids.joinToString(",")).apply(); showAlerts() }
        if (o != null) ui.put(c, CheckBox(a).apply { text = "Anunță trecerile: ${SatAlerts.short(o.name)}"; tag = "sat:alert"; minHeight = ui.dp(48); isChecked = o.id in r.ids; setOnCheckedChangeListener { _, on ->
            if (on && o.deep) { form.toast("Orbită înaltă: trecerile nu se pot calcula"); showAlerts() } else if (on && r.ids.size >= SatAlerts.MAX) { form.toast("Cel mult ${SatAlerts.MAX} sateliți"); showAlerts() }
            else { change(if (on) r.ids + o.id else r.ids - o.id); if (on && android.os.Build.VERSION.SDK_INT >= 33 && !SatAlerts.allowed(a)) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), NOTIFY) } } }, 0)
        val rest = r.ids.filter { it != o?.id }; if (rest.isNotEmpty()) { ui.put(c, ui.text("Și pentru: " + rest.joinToString { n -> SatAlerts.short(orbits.firstOrNull { it.id == n }?.name ?: "NORAD $n") }, 13f), 2); ui.put(c, ui.button("Oprește toate alertele") { change(emptySet()) }) }
        upcoming = ui.text("Se calculează…", 14f, true).apply { tag = "sat:alert:next" }; ui.put(c, upcoming!!, 6)
        val lows = listOf(5, 10, 20, 30, 45); val leads = listOf(5, 10, 15, 30, 60)
        form.pair(c, "Elevație minimă", form.spinner(lows.map { "$it°" }, lows.indexOf(r.minimum)) { i -> if (lows[i] != SatAlerts.rules(a).minimum) { prefs.edit().putInt("satAlertMin", lows[i]).apply(); soon() } }, "Anunț înainte cu", form.spinner(leads.map { "$it min" }, leads.indexOf(r.lead)) { i -> if (leads[i] != SatAlerts.rules(a).lead) { prefs.edit().putInt("satAlertLead", leads[i]).apply(); soon() } })
        ui.put(c, CheckBox(a).apply { text = "Fără alerte între 23:00 și 07:00"; minHeight = ui.dp(48); isChecked = r.quiet; setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satAlertQuiet", v).apply(); soon() } }, 0)
        if (r.ids.isNotEmpty()) if (SatAlerts.exact(a)) ui.put(c, ui.text("Ora alertei: exactă", 13f).apply { tag = "sat:alert:exact" }, 2) else {
            ui.put(c, ui.text("Ora alertei: aproximativă. Android o poate întârzia până permiți „Alarme și mementouri” pentru aplicație.", 13f).apply { tag = "sat:alert:exact" }, 2)
            ui.put(c, ui.button("Permite alerte la oră exactă") { runCatching { a.startActivity(Intent("android.settings.REQUEST_SCHEDULE_EXACT_ALARM", android.net.Uri.parse("package:" + a.packageName))) }.onFailure { form.toast("Deschide Setări Android → Aplicații → Acces special → Alarme și mementouri") } })
        }
        if (r.ids.isNotEmpty() && !SatAlerts.allowed(a)) ui.put(c, ui.button("Deschide setările de notificări") { runCatching { a.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, a.packageName)) } })
        ui.put(c, ui.text("Alertele funcționează și cu aplicația închisă, din lista și locatorul salvate. După repornirea telefonului se reiau după prima deblocare. Lista se actualizează la deschiderea acestui ecran.", 12f), 0); soon()
    }

    /** Back from the Android settings: permissions may have changed. */
    fun resume() { if (!closed && ::alerts.isInitialized) showAlerts() }

    /** One control for both directions: the dial is the frequency on the satellite, the uplink is derived from it. */
    private fun showLinear() {
        val c = linear; c.removeViews(1, c.childCount - 1); dialText = null; liveText = null; slider = null; val b = band; val o = chosen
        if (b == null || o == null) { ui.put(c, ui.text(if (o == null) "Alege întâi satelitul." else "Niciun transponder liniar cunoscut pentru ${o.name}. Caută-l în „Frecvențe SatNOGS” sau introdu limitele benzii.", 14f)); if (o != null) ui.put(c, ui.button("Introdu manual") { edit() }.apply { tag = "sat:lin:edit" }); return }
        val saved = prefs.getLong("satDial:${o.id}", 0); dial = (if (saved in b.dial) saved else (b.dial.first + b.dial.last) / 2 / 100 * 100).coerceIn(b.dial)
        dialText = ui.text("", 20f, true).apply { fontFeatureSettings = "tnum"; tag = "sat:lin:dial" }; ui.put(c, dialText!!, 2); liveText = ui.text("", 14f).apply { fontFeatureSettings = "tnum" }; ui.put(c, liveText!!, 4)
        slider = SeekBar(a).apply { max = ((b.dial.last - b.dial.first) / 100).toInt(); minimumHeight = ui.dp(48); tag = "sat:lin:slider"; contentDescription = "Acord în banda transponderului"; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {}; override fun onProgressChanged(s: SeekBar?, v: Int, user: Boolean) { if (user) turn(b.dial.first + v * 100L) } }) }; ui.put(c, slider!!, 4)
        ui.rows(c, listOf(-1000, -100, 100, 1000).map { n -> ui.button((if (n > 0) "+" else "−") + (if (kotlin.math.abs(n) == 1000) "1 kHz" else "100 Hz")) { turn(dial + n) }.apply { tag = "sat:lin:$n" } }, 4)
        ui.rows(c, listOf(ui.button("Ascultă") { follow.isChecked = true; track(); listen(dial, RxMode.USB) }.apply { tag = "sat:lin:listen" }, ui.button("Pregătește emisia") { val t = target(); if (t == null) form.toast("Completează întâi locatorul") else transmit(TxDraft(b.up(dial), TxKind.VOICE, b.uplink, sat = t)) }.apply { tag = "sat:lin:tx" }), 2)
        ui.labeled(c, "Corecție uplink (Hz), după ce te auzi pe satelit", form.field(b.trim.toString(), true) { t -> t.trim().toIntOrNull()?.takeIf { kotlin.math.abs(it) <= LinearBand.MAX_TRIM }?.let { n -> band = band?.copy(trim = n)?.also { x -> prefs.edit().putString("satLin:${o.id}", x.store()).apply() }; track(); showDial() } }.apply { tag = "sat:lin:trim" })
        ui.put(c, ui.text(b.describe() + "\n\nAcordul din SDR mută și uplinkul. Emisia pornește numai din ecranul Emisie HackRF, la comanda ta. Pentru a te auzi în timp ce emiți ai nevoie de un al doilea receptor.", 13f), 6)
        ui.button("Modifică limitele benzii") { edit() }.let { it.tag = "sat:lin:edit"; ui.put(c, it, 0) }; showDial()
    }
    private fun turn(hz: Long) { val b = band ?: return; val o = chosen ?: return; dial = hz.coerceIn(b.dial); prefs.edit().putLong("satDial:${o.id}", dial).apply(); if (SdrPlayback.snapshot.active && b.contains(SdrPlayback.tuned)) SdrPlayback.tune(dial); showDial() }
    private fun showDial() {
        val b = band ?: return; val t = dialText ?: return
        // The receiver may have been tuned from its own screen.
        if (SdrPlayback.snapshot.active && SdrPlayback.tuned in b.dial && SdrPlayback.tuned != dial) dial = SdrPlayback.tuned
        slider?.progress = ((dial - b.dial.first) / 100).toInt(); val up = b.up(dial)
        t.text = "↓ ${SdrTuning.mhz(dial)} USB\n↑ ${SdrTuning.mhz(up)} ${b.uplink.label}"
        liveText?.text = if (sgp == null || place == null) "Fără locator, corecția Doppler nu se poate calcula." else { val d = shift(dial); val u = -shift(up); "Acum, cu Doppler: ↓ ${SdrTuning.mhz(dial + d)} • ↑ ${SdrTuning.mhz(up + u)}" }
    }
    private fun edit() {
        val o = chosen ?: return; val b = band; fun x(v: Long?) = v?.let { SdrTuning.mhz(it) }.orEmpty()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0) }; val f = listOf(b?.downLow, b?.downHigh, b?.upLow, b?.upHigh).map { form.field(x(it), true) }
        form.pair(box, "Downlink de la (MHz)", f[0], "până la", f[1]); form.pair(box, "Uplink de la (MHz)", f[2], "până la", f[3]); val inv = CheckBox(a).apply { text = "Inversor (uplink LSB, downlink USB)"; isChecked = b?.inverting ?: true; minHeight = ui.dp(48) }; box.addView(inv)
        val d = AlertDialog.Builder(a).setTitle("Transponder ${o.name}").setView(ScrollView(a).apply { addView(box) }).setPositiveButton("Salvează", null).setNegativeButton("Renunță", null).setNeutralButton("Valori implicite") { _, _ -> prefs.edit().remove("satLin:${o.id}").apply(); band = LinearBand.known(o.id); showLinear(); track() }.create()
        d.setOnShowListener { d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { val v = f.map { PanelForm.mhz(it.text.toString()) ?: 0L }; val n = LinearBand(v[0], v[1], v[2], v[3], inv.isChecked, band?.trim ?: 0); val why = n.refusal(); if (why != null) form.toast(why) else { store(o.id, n); d.dismiss() } } }; d.show()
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
