package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.hardware.GeomagneticField
import android.hardware.SensorManager
import android.location.Geocoder
import android.net.Uri
import android.os.*
import android.speech.tts.TextToSpeech
import android.view.View
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.*

/** Antenna & Propagation Lab: turning an antenna, the terrain on the way and the measured pattern. It never transmits. */
class LabPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val open: (String) -> Unit) {
    companion object { const val LOCATION = 8161; const val CSV = 8162; private val samples = ArrayList<AntennaPattern.Sample>(); private var measuredHz = 0L; private var last: LabTarget? = null; internal var fixed: Pair<Double, Double>? = null; private var wanted = 0
        /** The next opening of the page starts with this destination. */
        fun request(t: LabTarget, tab: Int) { last = t; wanted = tab } }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val parts = AprsPage(a, ui); private val prefs = a.getSharedPreferences("antenna_lab", Context.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false
    private val sensor = AimSensor(a) { aimed() }; private val smooth = AntennaAim.Smooth(); private var aim: AntennaAim.Aim? = null; private var drawn = 0L
    private val finder = StationLocator(a, { l, _ -> if (!closed) { fixed = l.latitude to l.longitude; placed() } }) { s -> if (!closed) say(s) }
    private var target: LabTarget? = last; private var orbit: Sgp4? = null; private var orbits = emptyList<Orbit>(); private var repeaters = emptyList<Repeater>(); private var saved = LabTargets.read(prefs.getString("saved", "").orEmpty())
    private var own = emptyList<LabTarget>()
    private var tab = 0; private val chips = ArrayList<Button>(); private val pages = ArrayList<LinearLayout>()
    private lateinit var go: Button; private lateinit var state: TextView; private lateinit var search: EditText; private lateinit var found: LinearLayout; private lateinit var head: TextView; private lateinit var facts: TextView; private lateinit var advice: TextView; private lateinit var numbers: TextView; private lateinit var warn: TextView; private lateinit var compass: LabCompass; private lateinit var starRow: LinearLayout; private lateinit var place: TextView
    private lateinit var profile: LabProfile; private lateinit var verdict: TextView; private lateinit var result: TextView; private lateinit var way: TextView; private lateinit var fMhz: EditText; private lateinit var fOwn: EditText; private lateinit var fOther: EditText; private lateinit var fPower: EditText; private lateinit var fGain: EditText; private lateinit var fGain2: EditText; private lateinit var fCable: EditText; private var ground: List<Terrain.Point>? = null; private var groundKey = ""; private var busy = false
    private lateinit var polar: LabPolar; private lateinit var level: TextView; private lateinit var pattern: TextView; private lateinit var files: LinearLayout; private var measuring = false; private var compare: String? = null; private var compared: AntennaPattern.Result? = null
    private var voice: TextToSpeech? = null; private var speaks = false; private var shakes = false; private var spokenAt = 0L; private var spoken = ""; private var shakeAt = 0L; private var declination = 0.0; private var expected = 0.0
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Laborator") { live() }; main.postDelayed(this, if (measuring) 200 else 500) } }

    fun close() { closed = true; measuring = false; sensor.stop(); finder.stop(); voice?.shutdown(); voice = null; main.removeCallbacksAndMessages(null); io.shutdownNow() }
    fun pause() { sensor.stop(); voice?.stop() }
    fun resume() { if (!closed) sensor.start() }
    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun say(s: String) { if (::state.isInitialized) { state.text = s; show(state, s.isNotBlank()) } }
    private fun later(f: () -> Unit) { main.post { if (!closed) ui.action("Laborator", f) } }

    // Own place. The locator is only a square; a position from the phone is used when there is one.
    private fun own(): Pair<Double, Double>? = fixed ?: Station.locator(a).takeIf { HamMath.validLocator(it) }?.let(HamMath::center)
    private fun ownError() = if (fixed != null) .05 else when (Station.locator(a).length) { 4 -> 70.0; 6 -> 5.0; else -> .5 }
    private fun locate() { if (StationLocator.allowed(a)) { say("Caut poziția…"); finder.start() } else a.requestPermissions(StationLocator.permissions, LOCATION) }
    fun permissionResult(code: Int) { if (code == LOCATION && !closed) if (StationLocator.allowed(a)) locate() else say("Locația nu este permisă. Scrie locatorul în Setări.") }
    private fun placed() { say(""); own()?.let { (y, x) -> val g = GeomagneticField(y.toFloat(), x.toFloat(), 0f, System.currentTimeMillis()); declination = g.declination.toDouble(); expected = g.fieldStrength / 1000.0 }
        place.text = if (fixed != null) "Locul tău: ${own()!!.let { (y, x) -> HamMath.locator(y, x) }}, din poziția telefonului" else if (own() != null) "Locul tău: ${Station.locator(a)}, din locatorul salvat" else "Locul tău nu este cunoscut"; describe() }

    // Destination
    private fun direction(now: Long): Look? { val t = target ?: return null; val o = own() ?: return null
        if (t.sat == LabTargets.QO100) return SatMath.geo(o.first, o.second, SatMath.QO100_LON)
        if (t.kind == LabTarget.Kind.SATELLITE) return orbit?.let { SatMath.look(it, now, o.first, o.second) }
        val km = AprsProtocol.distance(o.first, o.second, t.lat, t.lon); val g = ground?.takeIf { groundKey == key() }; val up = if (g == null) 0.0 else AntennaAim.rise(km, g.first().ground + num(fOwn, 10.0), g.last().ground + num(fOther, 10.0)); return Look(AprsGeo.bearing(o.first, o.second, t.lat, t.lon), up, km) }
    private fun choose(t: LabTarget) {
        target = t; last = t; ground = null; orbit = null; found.removeAllViews(); search.text = null; search.clearFocus(); if (::verdict.isInitialized) clearPath()
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(root.windowToken, 0)
        if (t.kind == LabTarget.Kind.SATELLITE) { orbit = orbits.firstOrNull { it.id == t.sat }?.let { o -> runCatching { Sgp4(o) }.getOrNull() }; if (orbit == null && t.sat != LabTargets.QO100) say("Descarcă întâi lista în pagina Sateliți.") else say("") }
        t.hz?.let { if (::fMhz.isInitialized) fMhz.setText(SdrTuning.mhz(it)) }; describe(); point()
        if (tab == 0) main.post { if (!closed) advice.requestRectangleOnScreen(android.graphics.Rect(0, 0, compass.width, advice.height + compass.height), false) }
    }
    private fun describe() {
        if (!::head.isInitialized) return; val t = target; val l = direction(System.currentTimeMillis()); val o = own(); head.text = t?.name ?: "Alege unde îndrepți antena"
        facts.text = if (t == null) "Scrie mai sus un oraș, un repetor, un locator, coordonate sau un satelit." else if (o == null) "Pentru direcție am nevoie de locul tău." else if (l == null) "Direcția nu poate fi calculată încă." else listOfNotNull(if (t.kind == LabTarget.Kind.SATELLITE) "Azimut ${AntennaAim.words(l.azimuth)}, elevație ${l.elevation.roundToInt()}°" + (if (l.elevation < 0) " (sub orizont)" else "") else "${Terrain.km(l.km)}, azimut ${AntennaAim.words(l.azimuth)}", t.detail.takeIf { it.isNotBlank() },
            if (t.kind != LabTarget.Kind.SATELLITE && l.km > .1) atan2(ownError() + t.rough, l.km).let { Math.toDegrees(it) }.takeIf { it > 3 }?.let { "Pozițiile sunt aproximative: direcția poate greși cu ${it.roundToInt()}°." + if (fixed == null) " Folosește poziția telefonului." else "" } else null).joinToString("\n")
        starRow.removeAllViews(); if (t != null) { val on = saved.any { it.key == t.key }; ui.rows(starRow, listOfNotNull(ui.button(if (on) "Scoate din salvate" else "Salvează", ButtonKind.NORMAL) { saved = if (on) saved.filter { it.key != t.key } else (saved + t).takeLast(60); prefs.edit().putString("saved", LabTargets.write(saved)).apply(); describe() }.apply { tag = "lab:save" },
            t.hz?.takeIf { it in 1_000_000..6_000_000_000 }?.let { hz -> ui.button("Ascultă ${SatGuide.mhz(hz)}", ButtonKind.NORMAL) { listen(hz, if (HamBands.of(hz)?.hf == true) RxMode.USB else RxMode.NFM) }.apply { tag = "lab:listen" } }), 2, 4) }
        way.text = if (t == null) "Alege întâi destinația, în pagina Busolă." else if (t.kind == LabTarget.Kind.SATELLITE) "Pentru sateliți nu se calculează relief." else "De la tine la ${t.name}" + (l?.let { ": ${Terrain.km(it.km)}" } ?: ""); button()
    }
    private fun heard(): List<LabTarget> { AprsStore.open(a); return AprsStore.book.stations.entries.mapNotNull { (k, s) -> s.position?.let { LabTarget(LabTarget.Kind.APRS, k.substringAfterLast('/'), "Auzită " + AprsTalk.heard(s.time, System.currentTimeMillis()), it.lat, it.lon) } } + own }
    private fun options(l: List<LabTarget>, empty: String) {
        found.removeAllViews(); val o = own(); if (l.isEmpty()) ui.put(found, ui.text(empty, 14f), 6)
        l.forEach { t -> val km = if (o == null || t.kind == LabTarget.Kind.SATELLITE) null else AprsProtocol.distance(o.first, o.second, t.lat, t.lon); ui.put(found, parts.option(t.kind.icon, t.name + (km?.let { " · ${Terrain.km(it)}" } ?: ""), "${t.kind.title}: ${t.detail}", "lab:pick:${t.name}") { choose(t) }.also { parts.mark(it, t.key == target?.key) }, 6) }
    }
    private fun lookFor(s: String) { if (s.trim().length < 2) { found.removeAllViews(); return }; options(LabTargets.find(s, BaseMap.data?.let(MetPlace::towns).orEmpty(), repeaters, heard(), own()), "Nimic găsit în listele din telefon.")
        if (s.trim().length > 3 && LabTargets.coordinates(s) == null) ui.put(found, ui.button("Caută „${s.trim().take(30)}” ca adresă, pe internet", ButtonKind.NORMAL) { address(s.trim()) }.apply { tag = "lab:address" }, 2) }
    /** The address goes to the location service of the phone only after this button. */
    @Suppress("DEPRECATION") private fun address(s: String) { if (!Geocoder.isPresent()) { say("Telefonul nu are serviciu de adrese."); return }; say("Caut adresa…")
        io.execute { val r = runCatching { Geocoder(a, Locale.forLanguageTag("ro-RO")).getFromLocationName(s, 6).orEmpty() }; later { say(r.exceptionOrNull()?.let { "Adresa nu poate fi căutată: ${it.message}" }.orEmpty()); r.onSuccess { l -> options(l.map { LabTarget(LabTarget.Kind.PLACE, it.getAddressLine(0)?.take(80) ?: s, "Adresă", it.latitude, it.longitude) }, "Adresa nu a fost găsită.") } } } }

    // Direction of the phone
    private fun num(f: EditText, other: Double) = if (!::fOwn.isInitialized) other else f.text.toString().trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: other
    private fun set(k: String) = prefs.getFloat(k, 0f).toDouble()
    private fun side() = AntennaAim.Side.entries[prefs.getInt("side", 0).coerceIn(0, AntennaAim.Side.entries.size - 1)]
    private val help = CompassHelp(a, ui, form, sensor, ::side, ::own) { smooth.clear(); live() }
    private fun aimed() { aim = smooth.add(sensor.aim(side(), declination, set("offAz"), set("offEl")) ?: return); val now = SystemClock.elapsedRealtime(); if (now - drawn >= 60) { drawn = now; point() } }
    private fun point() {
        val x = aim ?: return; val l = direction(System.currentTimeMillis()); val sat = target?.kind == LabTarget.Kind.SATELLITE; val turn = l?.let { AntennaAim.off(x.azimuth, it.azimuth) }; val up = if (sat || ground != null) l?.let { it.elevation - x.elevation } else null
        if (tab == 0) { compass.show(x.azimuth, x.elevation, l?.azimuth, l?.elevation, prefs.getFloat("beam", 40f).toDouble())
            advice.text = if (turn == null) "Antena arată spre ${AntennaAim.words(x.azimuth)}" else if (sat && l.elevation < 0) "Satelitul este sub orizont" else AntennaAim.advice(turn, up) ?: "Bine! Ești pe direcție"; advice.setTextColor(if (turn != null && AntennaAim.advice(turn, up) == null && !(sat && l.elevation < 0)) AppTheme.palette.good else ui.fg)
            numbers.text = "Geografic ${x.azimuth.roundToInt().mod(360)}°, magnetic ${AntennaAim.turn(x.azimuth - declination).roundToInt().mod(360)}°\nElevație ${x.elevation.roundToInt()}°, polarizare ${AntennaAim.polarisation(x.tilt)}" + (sensor.error?.takeIf { sensor.held == null }?.let { "\nEroare anunțată de telefon: ±${it.roundToInt()}°" } ?: "") }
        if (tab == 2) polar.show(AntennaPattern.analyse(samples), compared, x.azimuth)
        if (turn == null || tab != 0 || (sat && l.elevation < 0)) return; val error = max(abs(turn), abs(up ?: 0.0)); val now = SystemClock.elapsedRealtime()
        if (shakes && now >= shakeAt) { val b = AntennaAim.beat(error); shakeAt = now + (b ?: 700); shake(if (b == null) 350 else 40) }
        val words = AntennaAim.advice(turn, up) ?: "Pe direcție"; if (speaks && now - spokenAt > (if (words == "Pe direcție" && spoken == words) 12_000 else 3_000)) { spokenAt = now; spoken = words; voice?.speak(words.replace("°", " de grade"), TextToSpeech.QUEUE_FLUSH, null, "lab") }
    }
    @Suppress("DEPRECATION") private fun shake(ms: Long) { a.getSystemService(Vibrator::class.java)?.takeIf { it.hasVibrator() }?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)) }
    private fun live() {
        val s = sensor.strength; val held = help.state(System.currentTimeMillis()); val bad = if (held.isNotEmpty()) held else if (!sensor.available) "Telefonul nu are senzorii necesari pentru busolă. Direcția calculată de mai sus rămâne bună." else if (s != null && AntennaAim.disturbed(s, expected)) "Câmp magnetic deranjat (${s.roundToInt()} µT, normal ${expected.roundToInt()}). Direcția poate fi greșită. Îndepărtează telefonul de metal, magneți sau mașină, ori apasă „Compensează busola”." else if (sensor.accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW && s != null) "Busola trebuie calibrată: mișcă telefonul în forma cifrei 8." else ""
        warn.text = bad; warn.setTextColor(if (held.isNotEmpty() && sensor.held?.old(System.currentTimeMillis()) != true) AppTheme.palette.good else AppTheme.palette.warn); show(warn, bad.isNotEmpty()); if (target?.kind == LabTarget.Kind.SATELLITE) describe()
        if (tab != 2) return; val q = SdrPlayback.snapshot; val db = q.level?.takeIf { q.active }; val auto = q.config?.let { it.hackAuto || (it.source != "hack" && it.gain == null) } == true; val moved = measuring && q.tuned != measuredHz
        level.text = if (db == null) "Receptorul nu merge. Pornește întâi un semnal constant în SDR: un repetor care emite, o baliză sau un post." else "${SatGuide.mhz(q.tuned)} MHz · ${AntennaPattern.one(db.toDouble())} dBFS" + if (auto) "\nCâștigul este automat și ascunde diferențele. Pune-l pe manual în SDR." else ""
        level.setTextColor(if (db == null || auto) AppTheme.palette.warn else ui.fg)
        if (measuring) { val x = aim; if (db == null || moved) { stop(if (moved) "Frecvența s-a schimbat; măsurarea s-a oprit." else "Receptorul s-a oprit; măsurarea s-a încheiat.") } else if (auto) stop("Câștigul a trecut pe automat; măsurarea s-a oprit.") else if (x != null) { if (samples.size < 20_000) samples += AntennaPattern.Sample(System.currentTimeMillis(), x.azimuth, x.elevation, db.toDouble()); words() } }
        button()
    }

    // Terrain
    private fun key() = "${own()}|${target?.key}|${target?.lat}|${target?.lon}"
    private fun clearPath() { profile.show(null); show(profile, false); verdict.text = ""; result.text = "" }
    private fun terrain() {
        val t = target; val o = own(); if (t == null) { view(0); say("Alege întâi destinația."); return }; if (t.kind == LabTarget.Kind.SATELLITE) { say("Pentru sateliți nu se calculează relief."); return }; if (o == null) { view(0); say("Am nevoie de locul tău."); return }; if (busy) return
        if (ground != null && groundKey == key()) { answer(); return }; busy = true; button(); val k = key(); val store = TerrainStore(a.applicationContext)
        io.execute { val r = runCatching { store.profile(o, t.lat to t.lon) { s -> later { say(s) } } }; later { busy = false; button(); r.onFailure { say(if (it is java.io.IOException) "Relieful nu poate fi descărcat acum: ${it.message ?: "fără răspuns"}" else it.message ?: "Eroare") }.onSuccess { if (k == key()) { ground = it; groundKey = k; say(""); answer() } } } }
    }
    private fun answer() {
        val g = ground ?: return; val mhz = num(fMhz, 145.5); val p = runCatching { Terrain.path(g, num(fOwn, 10.0).coerceIn(0.0, 3000.0), num(fOther, 10.0).coerceIn(0.0, 3000.0), mhz) }.getOrElse { say(it.message ?: "Valori greșite"); return }
        listOf("mhz" to fMhz, "own" to fOwn, "other" to fOther, "power" to fPower, "gain" to fGain, "gain2" to fGain2, "cable" to fCable).forEach { (k, f) -> prefs.edit().putString("path:$k", f.text.toString()).apply() }
        profile.show(p); show(profile, true); verdict.text = Terrain.verdict(p); verdict.setTextColor(if (p.open) AppTheme.palette.good else if (p.visible) AppTheme.palette.warn else 0xffe05252.toInt())
        val watts = num(fPower, 5.0); val dbm = if (watts > 0) Terrain.received(watts, num(fGain, 0.0), num(fGain2, 0.0), num(fCable, 0.0), p) else null; val up = if (p.open) null else Terrain.raise(g, num(fOwn, 10.0), num(fOther, 10.0), mhz)
        result.text = listOfNotNull(p.worst?.takeIf { !p.open }?.let { "Locul cel mai rău: la ${Terrain.km(it.km)} de tine, ${Terrain.meters(it.ground)} altitudine" + if (p.room < 0) ", ${Terrain.meters(-p.room)} peste linia directă" else "" }, if (p.open) null else if (up == null) "Nici cu 300 m în plus la ambele antene calea nu se eliberează." else "Calea se eliberează cu $up m în plus la ambele antene.",
            "Pierdere: ${p.loss.roundToInt()} dB, din care ${p.diffraction.roundToInt()} dB din cauza terenului", dbm?.let { "Semnal estimat: ${it.roundToInt()} dBm, ${HamUnits.sMeter(it, if (mhz < 30) -73.0 else -93.0)}" }, "Altitudini: tu ${Terrain.meters(g.first().ground)}, destinația ${Terrain.meters(g.last().ground)}",
            if (mhz < 30) "Sub 30 MHz legăturile lungi merg prin ionosferă; acest calcul este numai pentru unda directă." else null).joinToString("\n"); describe()
    }

    // Pattern
    private fun begin() { val q = SdrPlayback.snapshot; if (!q.active || q.level == null) { say("Pornește întâi receptorul SDR pe un semnal constant."); return }; if (q.config?.let { it.hackAuto || (it.source != "hack" && it.gain == null) } == true) { say("Pune câștigul pe manual în SDR, altfel diferențele se pierd."); return }; if (aim == null) { say("Busola nu răspunde."); return }
        samples.clear(); measuredHz = q.tuned; measuring = true; a.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); say("Rotește încet antena, un cerc întreg în cel puțin un minut."); button() }
    private fun stop(s: String) { measuring = false; a.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); say(s); words(); button() }
    private fun words() { val r = AntennaPattern.analyse(samples); pattern.text = r?.let(AntennaPattern::words) ?: "Aici apar direcția, lățimea lobului și raportul față/spate." }
    private fun dir() = File(a.filesDir, "lab").apply { mkdirs() }
    private fun keep() { if (samples.size < 20) { form.toast("Nu este nimic de salvat"); return }; val f = EditText(a).apply { setText(SimpleDateFormat("dd.MM HH.mm", Locale.ROOT).format(Date())); setSingleLine(true); tag = "lab:name" }; val csv = AntennaPattern.csv(samples, measuredHz)
        AlertDialog.Builder(a).setTitle("Cum se numește antena?").setView(LinearLayout(a).apply { setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0); addView(f, LinearLayout.LayoutParams(-1, -2)) }).setNegativeButton("Renunță", null).setPositiveButton("Salvează") { _, _ -> val n = f.text.toString().trim().replace(Regex("[^\\p{L}\\p{N} ._-]"), "").take(40).ifBlank { "Antenă" }; runCatching { File(dir(), "$n.csv").writeText(csv) }.onFailure { form.toast("Nu se poate salva: ${it.message}") }; list() }.show() }
    private fun list() { files.removeAllViews(); val l = dir().listFiles { f -> f.name.endsWith(".csv") }?.sortedByDescending { it.lastModified() }.orEmpty(); if (l.isEmpty()) { ui.put(files, ui.text("Nicio măsurătoare salvată.", 14f), 6); return }
        l.forEach { f -> val n = f.nameWithoutExtension; ui.put(files, parts.option("signal", n, if (compare == n) "Este arătată pe diagramă, portocaliu" else "Atinge ca să o compari", "lab:file:$n") { actions(f) }.also { parts.mark(it, compare == n) }, 6) } }
    private fun actions(f: File) { val n = f.nameWithoutExtension; AlertDialog.Builder(a).setTitle(n).setItems(arrayOf(if (compare == n) "Nu o mai compara" else "Compară pe diagramă", "Exportă CSV", "Șterge")) { _, i -> when (i) {
        0 -> { if (compare == n) { compare = null; compared = null } else { compare = n; compared = runCatching { AntennaPattern.analyse(AntennaPattern.read(f.readText())) }.getOrNull() }; list(); point() }
        1 -> { export = f; a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, "$n.csv"), CSV) }
        else -> AlertDialog.Builder(a).setTitle("Ștergi „$n”?").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> f.delete(); if (compare == n) { compare = null; compared = null }; list() }.show() } }.setNegativeButton("Închide", null).show() }
    private var export: File? = null
    fun fileResult(result: Int, data: Intent?) { val to: Uri = data?.data ?: return; val f = export ?: return; if (result != Activity.RESULT_OK) return; io.execute { val r = runCatching { a.contentResolver.openOutputStream(to, "wt")?.use { it.write(f.readBytes()) } ?: error("Fișier indisponibil") }; later { form.toast(r.fold({ "Măsurătoare exportată" }, { "Export nereușit: ${it.message}" })) } } }

    private fun view(n: Int) { if (tab != n && measuring) stop("Măsurarea s-a oprit."); tab = n; chips.forEachIndexed { i, b -> ui.mark(b, i == n) }; pages.forEachIndexed { i, p -> show(p, i == n) }; describe(); point(); live() }
    private fun button() { if (!::go.isInitialized) return; show(go, tab != 0); go.text = when { tab == 1 && busy -> "Se calculează…"; tab == 1 -> "Calculează traseul"; measuring -> "Oprește măsurarea"; samples.isNotEmpty() -> "Măsoară din nou"; else -> "Începe măsurarea" }; go.isEnabled = !(tab == 1 && busy) }
    private fun page() = ui.col().also { ui.put(root, it, 0); pages += it }

    fun render() {
        ui.put(root, ui.text("Antenna & Propagation Lab", 24f, true), 8); listOf("Busolă", "Traseu", "Diagramă").forEachIndexed { i, s -> chips += ui.chip(s) { view(i) }.apply { tag = "lab:tab:$i" } }; ui.rows(root, chips, 3, 10)
        footer.removeAllViews(); state = ui.text("", 14f, true).apply { tag = "lab:state"; maxLines = 3 }; ui.put(footer, state, 4); go = ui.button("", ButtonKind.PRIMARY) { if (tab == 1) terrain() else if (measuring) stop("Măsurare încheiată.") else begin() }.apply { tag = "lab:go"; minHeight = ui.dp(56); minimumHeight = ui.dp(56); textSize = 16f * AppTheme.scale / 100f }; ui.put(footer, go, 0); show(footer, true); show(state, false)

        val p0 = page(); val c = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10)) }; ui.put(p0, c, 14)
        search = form.field("") { if (!closed) lookFor(it) }.apply { tag = "lab:search"; hint = "Oraș, repetor, locator, satelit…" }; ui.labeled(c, "Unde îndrepți antena", search)
        ui.rows(c, listOf(ui.chip("Repetoare") { val o = own(); if (o == null) say("Am nevoie de locul tău.") else options(LabTargets.nearest(repeaters, o, SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())), "Lista repetoarelor se încarcă.") }.apply { tag = "lab:repeaters" }, ui.chip("Sateliți") { options(LabTargets.satellites(), "") }.apply { tag = "lab:satellites" }, ui.chip("Salvate") { options(saved, "Nicio destinație salvată.") }.apply { tag = "lab:saved" }), 3, 4)
        found = parts.column().apply { tag = "lab:found" }; ui.put(c, found, 4); head = ui.text("", 20f, true).apply { tag = "lab:target" }; ui.put(c, head, 2); facts = ui.text("", 14.5f).apply { tag = "lab:facts" }; ui.put(c, facts, 6); starRow = parts.column(); ui.put(c, starRow, 0)
        place = ui.text("", 13f).apply { tag = "lab:place" }; ui.put(c, place, 2); ui.put(c, parts.link("Folosește poziția telefonului", "lab:where") { locate() }, 0); ui.put(c, parts.link("Alege pe hartă", "lab:map") { open("Hartă radio") }, 0)

        val b = ui.card(p0, "Direcția antenei"); advice = ui.text("Aștept busola…", 22f, true).apply { tag = "lab:advice"; gravity = android.view.Gravity.CENTER }; ui.put(b, advice, 6); compass = LabCompass(a, ui); ui.put(b, compass, 6); numbers = ui.text("", 14f).apply { tag = "lab:numbers"; fontFeatureSettings = "tnum" }; ui.put(b, numbers, 6); warn = ui.text("", 14f).apply { tag = "lab:warn"; setTextColor(AppTheme.palette.warn) }; ui.put(b, warn, 6)
        ui.put(b, ui.button("Compensează busola", ButtonKind.NORMAL) { help.open(direction(System.currentTimeMillis())?.takeIf { it.elevation >= -5 }?.let { target!!.name to it.azimuth }) }.apply { tag = "lab:compensate" }, 6)
        ui.put(b, ui.text("Marginea de sus a telefonului, unde este difuzorul de convorbiri, arată în lungul antenei. Ține telefonul lipit de brațul antenei, nu lângă metalul catargului.", 13f), 4)
        ui.put(b, CheckBox(a).apply { text = "Spune-mi cu voce încotro să rotesc"; tag = "lab:voice"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> speaks = v; if (v && voice == null) voice = TextToSpeech(a) { s -> later { val ok = s == TextToSpeech.SUCCESS && (voice?.setLanguage(Locale.forLanguageTag("ro-RO")) ?: -2) >= 0; if (!ok) { speaks = false; isChecked = false; say("Telefonul nu are voce în limba română. Instaleaz-o din setările Android, la Text în vorbire.") } } } else if (!v) voice?.stop() } }, 0)
        ui.put(b, CheckBox(a).apply { text = "Vibrează mai des când mă apropii"; tag = "lab:shake"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> shakes = v } }, 0)

        val m = ui.foldCard(p0, "Montarea telefonului și calibrare", "lab-mount"); val sides = AntennaAim.Side.entries; ui.labeled(m, "Partea telefonului care arată înainte", form.spinner(sides.map { it.title }, prefs.getInt("side", 0)) { if (it != prefs.getInt("side", 0)) { prefs.edit().putInt("side", it).apply(); smooth.clear() } })
        fun offset(k: String, limit: Float) = form.field(prefs.getFloat(k, 0f).let { if (it == 0f) "0" else it.toString() }, true) { t -> t.replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() && abs(it) <= limit }?.let { prefs.edit().putFloat(k, it).apply() } }.apply { tag = "lab:$k" }
        val oAz = offset("offAz", 180f); form.pair(m, "Decalaj azimut (°)", oAz, "Decalaj elevație (°)", offset("offEl", 90f)); ui.put(m, ui.button("Antena este acum exact pe direcție", ButtonKind.NORMAL) { val x = aim; val l = direction(System.currentTimeMillis()); if (x == null || l == null) form.toast("Alege o destinație și așteaptă busola") else if (sensor.held != null) { sensor.hold(side(), l.azimuth, System.currentTimeMillis()); smooth.clear(); form.toast("Compensarea a fost refăcută pe această direcție") } else { val v = AntennaAim.off(0.0, set("offAz") + AntennaAim.off(x.azimuth, l.azimuth)); oAz.setText(String.format(Locale.US, "%.1f", v)); smooth.clear() } }.apply { tag = "lab:calibrate" }, 4)
        ui.put(m, ui.text("Pentru calibrare, vizează cu ochiul un loc cunoscut pe care l-ai ales ca destinație, apoi apasă butonul.", 13f), 6); ui.labeled(m, "Cât de larg bate antena (grade, pentru desen)", form.field(prefs.getFloat("beam", 40f).roundToInt().toString(), true) { t -> t.toFloatOrNull()?.takeIf { it in 1f..360f }?.let { prefs.edit().putFloat("beam", it).apply() } })

        val more = ui.foldCard(p0, "Continuă în alte pagini", "lab-more"); ui.rows(more, listOf("Sateliți și QO-100" to "Sateliți", "HF și propagare" to "Propagare", "Unelte radioamator" to "Calculatoare", "SDR" to "SDR").map { (m, s) -> ui.button(s, ButtonKind.NORMAL) { open(m) } }, 2, 4)

        val p1 = page(); val w = ui.card(p1, "Ce este pe drum"); way = ui.text("", 15f).apply { tag = "lab:way" }; ui.put(w, way, 6); verdict = ui.text("", 20f, true).apply { tag = "lab:verdict" }; ui.put(w, verdict, 4); profile = LabProfile(a, ui); ui.put(w, profile, 6); show(profile, false); result = ui.text("", 14.5f).apply { tag = "lab:result" }; ui.put(w, result, 6)
        ui.put(w, ui.text("Zona colorată din jurul liniei este zona Fresnel, care trebuie să rămână liberă. Toate valorile sunt estimări din calcul, nu măsurători. Nu sunt incluse clădirile și, în multe zone, nici pădurile.", 13f), 4)
        val q = ui.card(p1, "Antenele și stația")
        fun f(k: String, v: String) = form.field(prefs.getString("path:$k", v)!!, true).apply { tag = "lab:$k" }
        fMhz = f("mhz", "145.5"); target?.hz?.let { fMhz.setText(SdrTuning.mhz(it)) }; fOwn = f("own", "10"); fOther = f("other", "20"); fPower = f("power", "5"); fGain = f("gain", "3"); fGain2 = f("gain2", "6"); fCable = f("cable", "2")
        ui.labeled(q, "Frecvența (MHz)", fMhz); form.pair(q, "Antena mea, peste sol (m)", fOwn, "Cealaltă, peste sol (m)", fOther); form.pair(q, "Puterea (W)", fPower, "Pierderi în cabluri (dB)", fCable); form.pair(q, "Câștigul meu (dBi)", fGain, "Câștigul celuilalt (dBi)", fGain2)
        ui.put(q, ui.text("La calcul se descarcă relieful zonei din arhiva publică Terrain Tiles de pe AWS. Serverul vede zona cerută și adresa IP. Ce s-a descărcat rămâne în telefon și merge și fără internet.", 13f), 4); ui.put(q, ui.text(TerrainStore.SOURCE + ". Difracție: Recomandarea ITU-R P.526, construcția Bullington.", 12f), 0)

        val p2 = page(); val r = ui.card(p2, "Diagrama antenei"); level = ui.text("", 15f, true).apply { tag = "lab:level" }; ui.put(r, level, 6); polar = LabPolar(a, ui); ui.put(r, polar, 6); pattern = ui.text("", 15f).apply { tag = "lab:pattern" }; ui.put(r, pattern, 6); ui.rows(r, listOf(ui.button("Salvează", ButtonKind.NORMAL) { keep() }.apply { tag = "lab:keep" }, ui.button("Deschide SDR", ButtonKind.NORMAL) { open("SDR") }), 2, 4)
        ui.put(r, ui.text("Fixează telefonul pe antenă, alege un semnal constant și rotește încet. Valorile sunt relative: reflexiile, propagarea și variațiile emițătorului schimbă desenul. Repetă și compară.", 13f), 0)
        val s = ui.card(p2, "Măsurători salvate"); files = parts.column(); ui.put(s, files, 0); list(); words()

        placed(); clearPath(); sensor.start(); view(wanted); wanted = 0; main.post(tick)
        BaseMap.load(a) {}; val sats = File(a.filesDir, "satellites/gp.csv"); io.execute { val l = runCatching { Repeater.load(a) }.getOrDefault(emptyList()); val o = runCatching { if (sats.exists()) OrbitData.parse(sats.readText()) else emptyList() }.getOrDefault(emptyList())
            val mine = PlaceStore(a).mine().map(PlaceStore::target); later { own = mine; repeaters = l; orbits = o; target?.takeIf { it.kind == LabTarget.Kind.SATELLITE }?.let { t -> orbit = o.firstOrNull { it.id == t.sat }?.let { x -> runCatching { Sgp4(x) }.getOrNull() } }; describe() } }
        if (fixed == null && StationLocator.allowed(a)) finder.start()
    }
}
