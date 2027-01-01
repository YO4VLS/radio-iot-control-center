package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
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
import kotlin.math.floor

/** Every radio place the application knows, on one map. */
class RadioMapPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val open: (String) -> Unit) {
    companion object { /** The entry to open next and whether to correct it at once; set by the repeater list. */ var start: Pair<String, Boolean>? = null; const val LOCATION = 8171; const val IN = 8172; const val OUT = 8173; private const val MARKS = 600; private var pending: ByteArray? = null }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val parts = AprsPage(a, ui); private val store = PlaceStore(a.applicationContext); private val prefs = a.getSharedPreferences("radio_map", Context.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false
    private var all = emptyList<RadioPlace>(); private var shown = emptyList<RadioPlace>(); private var groups = emptyMap<String, List<RadioPlace>>(); private var chosen: RadioPlace? = null; private var rows = 10; private var turn = 0; private var refit = true; private var loading = false; private var wide = false
    private var kinds: Set<RadioPlace.Kind> = prefs.getStringSet("kinds", null)?.mapNotNull { n -> RadioPlace.Kind.entries.firstOrNull { it.name == n } }?.toSet()?.takeIf { it.isNotEmpty() } ?: RadioPlace.Kind.entries.toSet()
    private var band: String? = prefs.getString("band", null); private var mode: String? = prefs.getString("mode", null); private var km = prefs.getInt("km", 100); private var off = prefs.getBoolean("off", true); private var rings = prefs.getBoolean("rings", true)
    private lateinit var search: EditText; private lateinit var state: TextView; private lateinit var total: TextView; private lateinit var list: LinearLayout; private lateinit var card: LinearLayout; private lateinit var map: AprsMapView; private lateinit var worldBox: LinearLayout
    private lateinit var bKinds: Button; private lateinit var bKm: Button; private lateinit var bBand: Button; private lateinit var bMode: Button
    private lateinit var bSea: Button; private var sea = false; private lateinit var offer: LinearLayout
    private var waiting: LocateButton? = null
    private val finder = StationLocator(a, { l, _ -> if (!closed) { LabPanel.fixed = l.latitude to l.longitude; waiting?.busy = false; say(""); refit = true; fill() } }) { s -> if (!closed) { waiting?.busy = false; say(s) } }
    private val typed = Runnable { rows = 10; refit = true; fill() }

    fun close() { closed = true; finder.stop(); if (::map.isInitialized) map.close(); main.removeCallbacksAndMessages(null); io.shutdownNow() }
    private fun say(s: String) { state.text = s; state.visibility = if (s.isBlank()) View.GONE else View.VISIBLE }
    private fun later(f: () -> Unit) { main.post { if (!closed) ui.action("Hartă radio", f) } }
    private fun work(f: () -> Unit) { if (!io.isShutdown) io.execute(f) }
    private fun own(): Pair<Double, Double>? = LabPanel.fixed ?: Station.locator(a).takeIf { HamMath.validLocator(it) }?.let(HamMath::center)
    private fun locate(b: LocateButton) { waiting = b; if (StationLocator.allowed(a)) { b.busy = true; finder.stop(); finder.start() } else a.requestPermissions(StationLocator.permissions, LOCATION) }
    fun permissionResult(code: Int) { if (code == LOCATION && !closed) if (StationLocator.allowed(a)) waiting?.let(::locate) else say("Locația nu este permisă. Scrie locatorul în Setări.") }

    /** All sources; those that are missing are simply not there. */
    private fun load(then: () -> Unit = {}) {
        val heard = run { AprsStore.open(a); AprsStore.book.stations.entries.mapNotNull { (k, s) -> s.position?.let { p -> RadioPlace("aprs:$k", RadioPlace.Kind.APRS, k.substringAfterLast('/'), AprsSymbols.name(p.table, p.symbol), p.lat, p.lon, note = "Auzită ${AprsTalk.heard(s.time, System.currentTimeMillis())}.", source = if (s.source == "RF") "auzită prin radio" else "primită prin internet, APRS-IS") } } }
        val mesh = MeshHub.slots.flatMap { it.node.contacts.values.toList() }.filter { it.latitude != 0.0 || it.longitude != 0.0 }.distinctBy { it.key }.map { RadioPlace("mesh:${it.key}", RadioPlace.Kind.MESH, "", it.name.ifBlank { "Nod MeshCore" }, it.latitude, it.longitude, mode = "MeshCore", source = "contact din stația MeshCore") }
        work { val today = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date()); val r = runCatching {
                val official = RadioPlaces.official(Repeater.load(a, false), today)
                val sdr = File(a.filesDir, "sdr-directory.json").takeIf { it.exists() }?.let { SdrDirectory.read(it.readText()) }.orEmpty().map { RadioPlace("sdr:${it.url}", RadioPlace.Kind.SDR, "", it.name, it.lat, it.lon, mode = it.type, source = "receiverbook.de", url = it.url) }
                val m = store.all(); m.places + (RadioPlaces.merge(official, RadioPlaces.join(runCatching { store.world() }.getOrDefault(emptyList()), runCatching { store.turkey() }.getOrDefault(emptyList()))) + sdr).filter { it.id !in m.replaced } + heard + mesh }
            later { r.onSuccess { all = it; chosen = chosen?.let { c -> all.firstOrNull { p -> p.id == c.id } }; start?.let { (id, fix) -> start = null; all.firstOrNull { it.id == id }?.let { p -> choose(p, true); if (fix) edit(p, p.lat, p.lon) } }; fill(); world(); then() }.onFailure { say("Locurile nu pot fi citite: ${it.message}") } } }
    }
    private fun fill() {
        val f = RadioPlaces.Filter(search.text.toString(), kinds, band, mode, km.takeIf { it > 0 && !sea }?.toDouble(), off, sea); val o = own(); val l = all; val n = ++turn
        work { val (r, w) = RadioPlaces.search(l, f, o); val near = r.take(MARKS); val g = near.groupBy { "${floor(it.lat * 100)}:${floor(it.lon * 100)}" }; later { if (n == turn) { shown = r; wide = w; groups = g; draw() } } }
        fun name(b: Button, s: String, on: Boolean) { b.text = s; ui.mark(b, on) }
        name(bKinds, if (kinds.size == RadioPlace.Kind.entries.size) "Arată: tot" else if (kinds.size == 1) kinds.first().title else "Arată: ${kinds.size} feluri", kinds.size < RadioPlace.Kind.entries.size); name(bSea, "Marea Neagră", sea); name(bKm, if (sea) "Zona mării" else if (km == 0) "Orice distanță" else "Până la $km km", km > 0 && !sea); name(bBand, band ?: "Toate benzile", band != null); name(bMode, mode ?: "Toate modurile", mode != null)
    }
    private fun colour(k: RadioPlace.Kind) = when (k) { RadioPlace.Kind.FM -> 0xffffbd5b; RadioPlace.Kind.DIGITAL -> 0xffc39bff; RadioPlace.Kind.BEACON -> 0xffff8a80; RadioPlace.Kind.APRS -> 0xff25b987; RadioPlace.Kind.MESH -> 0xff4dd0e1; RadioPlace.Kind.SDR -> 0xff9ccc65; RadioPlace.Kind.OTHER -> 0xffb0bec5 }.toInt()
    private fun draw() {
        val o = own(); val now = System.currentTimeMillis()
        val marks = groups.map { (k, l) -> val p = l[0]; AprsMapPoint(k, p.title + if (l.size > 1) " +${l.size - 1}" else "", AprsPosition(p.lat, p.lon, p.kind.table, p.kind.symbol, ""), "LIST", now, tint = colour(p.kind)) } + listOfNotNull(o?.let { AprsMapPoint("own", "Eu", AprsPosition(it.first, it.second, '/', '-', ""), "GPS", now, own = true) })
        map.setPoints(marks); if (refit && all.isNotEmpty()) { refit = false; map.fit() }; overlay()
        total.text = when { all.isEmpty() -> "Se încarcă locurile…"; shown.isEmpty() -> if (km > 0 && o != null && search.text.isBlank()) "Niciun loc până la $km km de tine. Alege o distanță mai mare sau alte filtre." else "Niciun loc nu trece de filtre."; else -> (if (shown.size == 1) "Un loc" else "${shown.size} locuri") + (if (o == null) ", după nume. Atinge ținta de pe hartă ca să afle unde ești." else if (wide) ", mai departe de $km km de tine" else ", de la cel mai apropiat") + if (shown.size > MARKS) ". Pe hartă sunt primele $MARKS." else "" }
        list.removeAllViews(); shown.take(rows).forEach { p -> ui.put(list, parts.option(if (p.mine) "pin" else when (p.kind) { RadioPlace.Kind.SDR -> "globe"; RadioPlace.Kind.APRS -> "person"; else -> "radio" }, p.title, listOfNotNull(p.name.takeIf { it.isNotBlank() && it != p.title }, p.line(o)).joinToString("\n"), "rmap:row:${p.title}") { choose(p, true) }.also { parts.mark(it, p.id == chosen?.id) }, 6) }
        if (shown.size > rows) ui.put(list, parts.link("Arată mai multe", "rmap:more") { rows += 25; draw() }, 0); details()
    }
    private fun overlay() { val o = own(); val c = chosen; if (o == null) { map.overlay = null; return }
        val r = if (!rings) emptyList() else if (km == 0) listOf(50.0, 100.0, 200.0) else if (km >= 100) listOf(km / 4.0, km / 2.0, km.toDouble()) else listOf(km / 2.0, km.toDouble()); val beam = a.getSharedPreferences("antenna_lab", Context.MODE_PRIVATE).getFloat("beam", 40f).toDouble()
        map.overlay = AprsMapView.Overlay(o, r, c?.let { Triple(AprsGeo.bearing(o.first, o.second, it.lat, it.lon), beam, it.km(o) * 1.1) }, c?.let { it.lat to it.lon }) }
    private fun touched(p: AprsMapPoint) { val l = groups[p.key] ?: return; if (l.size == 1) choose(l[0], false) else TrDialog(a).setTitle("${l.size} locuri aici").setItems(l.map { it.title + "\n" + it.line(null) }.toTypedArray()) { _, i -> ui.action("Hartă radio") { choose(l[i], false) } }.setNegativeButton("Închide", null).show() }
    private fun choose(p: RadioPlace, move: Boolean) { chosen = p; if (move) groups.entries.firstOrNull { p in it.value }?.let { map.show(it.key); own()?.let { o -> map.fitTo(listOf(o, p.lat to p.lon)) } }; draw(); main.post { if (!closed) card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, card.height), false) } }

    private fun details() {
        card.removeAllViews(); val p = chosen; card.visibility = if (p == null) View.GONE else View.VISIBLE; if (p == null) return; val head = parts.line()
        head.addView(ui.text(p.title, 20f, true).apply { tag = "rmap:name" }, LinearLayout.LayoutParams(0, -2, 1f)); head.addView(parts.icon("close", "Închide fișa", "rmap:close", ui.muted) { chosen = null; draw() }); ui.put(card, head, 2); ui.put(card, ui.text(p.details(own()), 14.5f).apply { tag = "rmap:details"; setTextIsSelectable(true) }, 8)
        val hz = p.listen?.takeIf { it in 1_000_000..6_000_000_000 }; val digital = p.kind == RadioPlace.Kind.DIGITAL
        ui.rows(card, listOfNotNull(
            hz?.let { ui.button("Ascultă", ButtonKind.PRIMARY) { if (digital) form.toast("Este digital: în SDR se vede semnalul, dar vocea nu se decodează."); listen(it, rx(p)) }.apply { tag = "rmap:listen" } },
            if (p.url.isNotBlank()) ui.button("Deschide receptorul", ButtonKind.PRIMARY) { OnlineRadioPanel.start = WebReceiver(p.name, p.url, p.mode, p.lat, p.lon); open("SDR Online") }.apply { tag = "rmap:web" } else null,
            ui.button("Îndreaptă antena", ButtonKind.NORMAL) { aim(PlaceStore.target(p), 0) }.apply { tag = "rmap:aim" }, ui.button("Ce este pe drum", ButtonKind.NORMAL) { aim(PlaceStore.target(p), 1) }.apply { tag = "rmap:path" },
            hz?.takeIf { it in 20_000_000..2_000_000_000 && p.kind != RadioPlace.Kind.SDR }?.let { ui.button("Simulează acoperirea", ButtonKind.NORMAL) { CoveragePanel.open(a, CoverageSites.of(p)) }.apply { tag = "rmap:cover" } },
            hz?.let { ui.button("Salvează în SDR", ButtonKind.NORMAL) { remember(p, it) }.apply { tag = "rmap:memory" } },
            ui.button(if (p.mine) "Modifică" else "Corectează", ButtonKind.NORMAL) { edit(p, p.lat, p.lon) }.apply { tag = "rmap:edit" },
            if (p.mine) ui.button("Șterge", ButtonKind.NORMAL) { TrDialog(a).setTitle("Ștergi „${p.title}”?").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> chosen = null; save(setOf(p.id), emptyList(), "", "Loc șters") }.show() }.apply { tag = "rmap:delete" } else null), 2, 2)
    }
    private fun rx(p: RadioPlace) = if (p.listen?.let(HamBands::of)?.hf == true) RxMode.USB else if (p.kind == RadioPlace.Kind.BEACON) RxMode.USB else RxMode.NFM
    private fun aim(t: LabTarget, tab: Int) { LabPanel.request(t, tab); open("Antenna & Propagation Lab") }
    private fun remember(p: RadioPlace, hz: Long) { val s = a.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE); val n = p.title; s.edit().putString("sdrMemories", SdrMemory.format(SdrMemory.add(SdrMemory.parse(s.getString("sdrMemories", "").orEmpty()), SdrMemory(n, hz, rx(p))))).apply(); form.toast("Salvat în memoriile SDR: $n") }
    private fun save(drop: Set<String>, add: List<RadioPlace>, replaces: String, done: String) = work { val r = runCatching { store.change(drop, add, replaces) }; later { r.onSuccess { form.toast(done); load { add.singleOrNull()?.let { choose(all.firstOrNull { p -> p.id == it.id } ?: it, true) } } }.onFailure { say("Nu se poate salva: ${it.message}") } } }

    /** New place, own place, or a correction of a list entry, which is kept as an own copy. */
    private fun edit(p: RadioPlace?, lat: Double?, lon: Double?) {
        val box = parts.column().apply { setPadding(ui.dp(20), ui.dp(6), ui.dp(20), 0) }; val at = form.field(if (lat == null || lon == null) "" else String.format(Locale.US, "%.5f, %.5f", lat, lon)).apply { tag = "rmap:e:at"; hint = "45.65, 25.60 sau KN25" }
        val call = form.field(p?.call.orEmpty(), caps = true).apply { tag = "rmap:e:call" }; val name = form.field(p?.name.orEmpty()).apply { tag = "rmap:e:name" }; val rx = form.field(p?.listen?.let(HamBands::mhz).orEmpty(), true).apply { tag = "rmap:e:rx" }; val tx = form.field(p?.input?.let(HamBands::mhz).orEmpty(), true).apply { tag = "rmap:e:tx" }
        val tone = form.field(p?.tone.orEmpty()).apply { tag = "rmap:e:tone" }; val note = form.field(p?.takeIf { it.mine }?.note.orEmpty()); val types = listOf("FM", "DMR", "D-STAR", "C4FM", "TETRA", "AM", "SSB", "CW"); val old = p?.mode.orEmpty(); val names = listOf("Nu știu") + types + listOfNotNull(old.takeIf { it.isNotBlank() && it !in types }); val m = form.spinner(names, names.indexOf(old).coerceAtLeast(0))
        ui.labeled(box, "Indicativ", call); ui.labeled(box, "Nume sau loc", name); form.pair(box, "Asculți pe (MHz)", rx, "Emiți pe (MHz)", tx); form.pair(box, "Ton sau cod", tone, "Mod", m); ui.labeled(box, "Coordonate sau locator", at); val now = form.spinner(listOf("Nu știu", "Funcționează", "Este oprită"), when (p?.takeIf { it.mine }?.live) { true -> 1; false -> 2; null -> 0 }).apply { tag = "rmap:e:works" }; ui.labeled(box, "Cum este acum", now); ui.labeled(box, "Observații", note)
        val d = TrDialog(a).setTitle(if (p == null) "Loc nou" else if (p.mine) "Modifică locul" else "Corectează; se salvează ca loc al tău").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Salvează", null).create()
        d.setOnShowListener { d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { runCatching {
            fun hz(f: EditText, n: String) = f.text.toString().takeIf { it.isNotBlank() }?.let { PanelForm.mhz(it) ?: error("$n nu este bună") }
            val t = at.text.toString().trim(); val u = t.uppercase(Locale.ROOT); val (y, x) = LabTargets.coordinates(t) ?: u.takeIf { it.length >= 4 && HamMath.validLocator(it) }?.let(HamMath::center) ?: error("Scrie coordonatele sau locatorul")
            val c = RadioPlaces.clean(call.text.toString(), 20).uppercase(Locale.ROOT); val n = RadioPlaces.clean(name.text.toString(), 80); require(c.isNotBlank() || n.isNotBlank()) { "Scrie indicativul sau numele" }; val f = hz(rx, "Frecvența de ascultare"); val md = names[m.selectedItemPosition].takeIf { m.selectedItemPosition > 0 }.orEmpty()
            val kind = if (p != null && md == old) p.kind else if (md in setOf("DMR", "D-STAR", "C4FM", "TETRA")) RadioPlace.Kind.DIGITAL else if (md == "FM") RadioPlace.Kind.FM else RadioPlace.Kind.OTHER
            RadioPlace(RadioPlaces.key(c, n, y, x, f), kind, c, n, y, x, f, hz(tx, "Frecvența de emisie"), RadioPlaces.clean(tone.text.toString(), 12), md, RadioPlaces.clean(note.text.toString(), 300), RadioPlaces.MINE, SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(Date()), listOf(null, true, false)[now.selectedItemPosition.coerceIn(0, 2)], p?.url.orEmpty())
        }.onSuccess { n -> d.dismiss(); if (n.kind !in kinds) kinds = kinds + n.kind; save(setOfNotNull(p?.takeIf { it.mine }?.id), listOf(n), p?.takeIf { !it.mine && it.kind != RadioPlace.Kind.APRS && it.kind != RadioPlace.Kind.MESH }?.id.orEmpty(), "Loc salvat") }.onFailure { form.toast(it.message ?: "Valori greșite") } } }; d.show()
    }
    private fun held(y: Double, x: Double) { val s = String.format(Locale.US, "%.4f, %.4f", y, x); TrDialog(a).setTitle(s).setItems(arrayOf("Adaugă aici un loc", "Îndreaptă antena aici", "Ce este pe drum până aici")) { _, i -> ui.action("Hartă radio") { if (i == 0) edit(null, y, x) else aim(LabTarget(LabTarget.Kind.POINT, s, "Punct ales pe hartă", y, x), i - 1) } }.setNegativeButton("Închide", null).show() }

    private fun one(title: String, names: List<String>, now: Int, set: (Int) -> Unit) = TrDialog(a).setTitle(title).setSingleChoiceItems(names.toTypedArray(), now) { d, i -> d.dismiss(); ui.action("Hartă radio") { set(i); rows = 10; refit = true; fill() } }.setNegativeButton("Închide", null).show()
    private fun layers() { val k = RadioPlace.Kind.entries; val on = BooleanArray(k.size) { k[it] in kinds }; TrDialog(a).setTitle("Ce arată harta").setMultiChoiceItems(k.map { "${it.title} (${all.count { p -> p.kind == it }})" }.toTypedArray(), on) { _, i, v -> on[i] = v }.setNegativeButton("Renunță", null)
        .setPositiveButton("Arată") { _, _ -> kinds = k.filterIndexed { i, _ -> on[i] }.toSet().ifEmpty { k.toSet() }; prefs.edit().putStringSet("kinds", kinds.map { it.name }.toSet()).apply(); rows = 10; refit = true; fill() }.show() }

    // The public list
    private fun world() { worldBox.removeAllViews(); val d = store.worldDate; val tr = store.turkeyDate
        offer.removeAllViews(); if (d == null) { ui.put(offer, ui.text("Acum sunt pe hartă numai repetoarele din România. Se pot descărca lista mondială hearham.com și lista repetoarelor din Turcia, analogice și digitale.", 14f), 4); ui.put(offer, ui.button(if (loading) "Se descarcă…" else "Descarcă repetoarele din toată lumea", ButtonKind.PRIMARY) { fetch() }.apply { tag = "rmap:offer"; isEnabled = !loading }, 8) }
        else if (tr == null) { ui.put(offer, ui.text("Pentru Turcia, lista mondială are aproape numai DMR. Există și o listă turcească, cu câteva sute de repetoare, cele mai multe analogice, cu ton.", 14f), 4); ui.put(offer, ui.button(if (loading) "Se descarcă…" else "Descarcă și repetoarele din Turcia", ButtonKind.PRIMARY) { fetch(true) }.apply { tag = "rmap:offer:tr"; isEnabled = !loading }, 8) }
        if (sea) ui.put(offer, ui.text("Peste mare, la sute de km, legătura pe 2 m sau 70 cm apare numai când propagarea troposferică este bună. Alege un repetor, apoi „Ce este pe drum”, și ascultă-l înainte să emiți.", 13.5f).apply { tag = "rmap:sea:note" }, 8)
        ui.put(worldBox, ui.text(if (d == null) "Lista ANCOM din aplicație conține numai România și nu are tonuri. Lista publică hearham.com are circa 25.000 de repetoare din toată lumea, unele cu ton și rețea." else "Lista hearham.com a fost descărcată la $d." + (tr?.let { " Lista Turciei, la $it." } ?: ""), 14f), 4)
        ui.put(worldBox, ui.text("Este completată de voluntari și poate avea greșeli. Site-ul nu afișează o licență pentru date, de aceea lista nu este inclusă în aplicație. Descărcarea are circa 10 MB; serverul vede adresa IP.", 13f), 4)
        ui.rows(worldBox, listOfNotNull(ui.button(if (loading) "Se descarcă…" else if (d == null) "Descarcă lista" else "Descarcă din nou", ButtonKind.NORMAL) { fetch() }.apply { tag = "rmap:world"; isEnabled = !loading }, if (d != null && !loading) ui.button("Șterge lista", ButtonKind.NORMAL) { store.forget(); load() } else null), 2, 4)
        ui.put(worldBox, ui.text("Modul (FM analogic, DMR, D-STAR, C4FM…) se alege cu butonul „Toate modurile”, pentru orice țară. Cât de completă este o țară depinde de voluntarii listei. Repetoarele Turciei vin din proiectul public turk-role-exporter (GitHub), care le ia de pe site-urile radioamatorilor turci. Condițiile RepeaterBook nu permit preluarea listei în aplicație; un repetor găsit acolo se adaugă cu „Adaugă un loc”.", 13f), 4)
        fun page(n: String, u: String) = ui.button(n, ButtonKind.NORMAL) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }.onFailure { say("Telefonul nu are browser.") } }
        ui.rows(worldBox, listOf(page("RepeaterBook: Turcia", "https://www.repeaterbook.com/row_repeaters/index.php?state_id=TR").apply { tag = "rmap:web:rb" }, page("Sursa listei din Turcia", PlaceStore.TURKEY_PAGE), page("Ghidul TA2KS: Turcia", "https://qsl.net/t/ta2ks/role.html")), 2, 4) }
    private fun fetch(onlyTurkey: Boolean = false) { if (loading) return; loading = true; world(); say("Se descarcă lista…"); work { val w = if (onlyTurkey) null else runCatching { store.download({ n -> later { say("Se descarcă lista… $n repetoare") } }) { closed } }; val t = runCatching { store.downloadTurkey() }
        later { loading = false; world(); val bad = listOfNotNull(w?.exceptionOrNull()?.let { "Lista mondială nu poate fi descărcată: ${it.message ?: "fără răspuns"}." }, t.exceptionOrNull()?.let { "Lista Turciei nu poate fi descărcată: ${it.message ?: "fără răspuns"}." }); say(bad.joinToString(" ")); val n = (w?.getOrNull() ?: 0) + (t.getOrNull() ?: 0); if (n > 0) { form.toast("$n repetoare descărcate"); load() } } } }

    // Files
    private fun export() { val own = all.filter { it.mine }; TrDialog(a).setTitle("Ce exporți?").setItems(arrayOf("Locurile mele (${own.size})", "Ce arată acum lista (${shown.size})")) { _, i -> val l = if (i == 0) own else shown; if (l.isEmpty()) form.toast("Nu este nimic de exportat") else TrDialog(a).setTitle("În ce format?").setItems(arrayOf("CSV, pentru tabele", "JSON", "KML, pentru Google Earth", "GPX, pentru GPS")) { _, f -> write(l, f) }.setNegativeButton("Renunță", null).show() }.setNegativeButton("Renunță", null).show() }
    private fun write(l: List<RadioPlace>, f: Int) = work { val s = when (f) { 0 -> RadioPlaces.writeCsv(l); 1 -> RadioPlaces.writeJson(l); 2 -> RadioPlaces.writeKml(l); else -> RadioPlaces.writeGpx(l) }; val (e, t) = listOf("csv" to "text/csv", "json" to "application/json", "kml" to "application/vnd.google-earth.kml+xml", "gpx" to "application/gpx+xml")[f]
        later { pending = s.toByteArray(); runCatching { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(t).putExtra(Intent.EXTRA_TITLE, "locuri-radio.$e"), OUT) }.onFailure { say("Telefonul nu are aplicația de fișiere.") } } }
    fun fileResult(request: Int, result: Int, data: Intent?) { val u: Uri? = data?.data; if (result != Activity.RESULT_OK || u == null) { pending = null; return }
        if (request == OUT) { val b = pending ?: return; pending = null; work { val r = runCatching { a.contentResolver.openOutputStream(u, "wt")?.use { it.write(b) } ?: error("Fișier indisponibil") }; later { form.toast(r.fold({ "Locuri exportate" }, { "Export nereușit: ${it.message}" })) } } }
        else work { val r = runCatching { val b = (a.contentResolver.openInputStream(u) ?: error("Fișier indisponibil")).use { i -> val o = java.io.ByteArrayOutputStream(); val x = ByteArray(65536); while (true) { val n = i.read(x); if (n < 0) break; o.write(x, 0, n); require(o.size() <= 8_000_000) { "Fișierul are peste 8 MB" } }; o.toByteArray() }; RadioPlaces.read(String(b, Charsets.UTF_8)) }; later { r.onSuccess(::preview).onFailure { say("Fișierul nu poate fi importat: ${it.message}") } } } }
    private fun preview(r: RadioPlaces.Read) { val have = all.filter { it.mine }.map { it.id }.toSet(); val fresh = r.places.filter { it.id !in have }
        TrDialog(a).setTitle("Imporți ${fresh.size} locuri?").setMessage(fresh.take(8).joinToString("\n") { "• ${it.title}: ${it.line(null)}" } + (if (fresh.size > 8) "\n…" else "") + (if (r.places.size > fresh.size) "\n\n${r.places.size - fresh.size} sunt deja în lista ta." else "") + if (r.skipped > 0) "\n\n${r.skipped} rânduri fără coordonate bune sunt sărite." else "")
            .setNegativeButton("Renunță", null).apply { if (fresh.isNotEmpty()) setPositiveButton("Importă") { _, _ -> save(emptySet(), fresh, "", "${fresh.size} locuri importate") } }.show() }

    fun render() {
        ui.put(root, ui.text("Hartă radio", 24f, true), 8); state = ui.text("", 14f, true).apply { tag = "rmap:state" }; ui.put(root, state, 4); say("")
        search = form.field("") { if (!closed) { main.removeCallbacks(typed); main.postDelayed(typed, 300) } }.apply { tag = "rmap:search"; hint = "Indicativ, loc sau frecvență" }; ui.put(root, search, 8)
        bKinds = ui.chip("") { layers() }.apply { tag = "rmap:kinds" }; val steps = listOf(25, 50, 100, 200, 500, 1000, 2000, 0); bKm = ui.chip("") { one("Cât de departe", steps.map { if (it == 0) "Orice distanță" else "Până la $it km" }, steps.indexOf(km)) { km = steps[it]; sea = false; prefs.edit().putInt("km", km).apply() } }.apply { tag = "rmap:km" }
        val bands = listOf(null, "10 m", "6 m", "2 m", "70 cm", "23 cm"); bBand = ui.chip("") { one("Banda", bands.map { it ?: "Toate benzile" }, bands.indexOf(band)) { band = bands[it]; prefs.edit().putString("band", band).apply() } }.apply { tag = "rmap:band" }
        val modes = listOf(null) + RadioPlaces.modes; bMode = ui.chip("") { one("Modul", modes.map { it ?: "Toate modurile" }, modes.indexOf(mode)) { mode = modes[it]; prefs.edit().putString("mode", mode).apply() } }.apply { tag = "rmap:mode" }; ui.rows(root, listOf(bKinds, bKm, bBand, bMode), if (a.resources.configuration.screenWidthDp >= 800) 4 else 2, 2); bSea = ui.chip("") { sea = !sea; rows = 10; refit = true; fill(); world() }.apply { tag = "rmap:sea" }; ui.put(root, bSea, 6); offer = parts.column(); ui.put(root, offer, 0)
        val saved = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE); map = AprsMapView(a, ::touched, saved.getBoolean("mapOnline", false), MARKS); map.hold = { y, x -> ui.action("Hartă radio") { held(y, x) } }
        val f = MapFrame(a, ui, map, "Ține apăsat pe hartă ca să adaugi un loc", "Hartă radio", false, { saved.edit().putBoolean("mapOnline", true).apply() }, ::locate); ui.put(root, f.view, 8); f.view.layoutParams = f.view.layoutParams.apply { height = ui.dp(400) }
        card = CardLayout(a).apply { tag = "rmap:card"; background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(10)) }; ui.put(root, card, 10); total = ui.text("Se încarcă locurile…", 14f).apply { tag = "rmap:total" }; ui.put(root, total, 6); list = parts.column(); ui.put(root, list, 4)
        val c = ui.foldCard(root, "Locurile mele", "rmap-mine", "Adaugă, importă, exportă"); ui.rows(c, listOf(ui.button("Adaugă un loc", ButtonKind.NORMAL) { edit(null, null, null) }.apply { tag = "rmap:add" }, ui.button("Importă", ButtonKind.NORMAL) { runCatching { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IN) }.onFailure { say("Telefonul nu are aplicația de fișiere.") } }.apply { tag = "rmap:import" }, ui.button("Exportă", ButtonKind.NORMAL) { export() }.apply { tag = "rmap:export" }), 3, 4)
        ui.put(c, ui.text("Se citesc fișiere CSV, JSON, KML și GPX. Înainte de import vezi ce conțin. Un fișier exportat poate conține locul stațiilor tale: ai grijă cui îl dai.", 13f), 0)
        val g = ui.foldCard(root, "Lista mondială de repetoare", "rmap-world"); worldBox = parts.column(); ui.put(g, worldBox, 0); world()
        val s = ui.foldCard(root, "Ce arată harta", "rmap-view"); ui.put(s, TrCheck(a).apply { text = "Cercuri de distanță"; tag = "rmap:rings"; minHeight = ui.dp(48); isChecked = rings; setOnCheckedChangeListener { _, v -> rings = v; prefs.edit().putBoolean("rings", v).apply(); overlay() } }, 0)
        ui.put(s, TrCheck(a).apply { text = "Și stațiile trecute ca oprite"; tag = "rmap:off"; minHeight = ui.dp(48); isChecked = off; setOnCheckedChangeListener { _, v -> off = v; prefs.edit().putBoolean("off", v).apply(); fill() } }, 0)
        ui.put(s, ui.text("Zona verde este lobul antenei îndreptate spre locul ales, cu lățimea din Antenna & Propagation Lab. Nu este o hartă de acoperire.\nReceptoarele SDR apar după ce deschizi o dată pagina SDR Online. Contactele MeshCore apar cât timp stația a fost conectată.\nLista ANCOM: poziții rotunjite la circa 1 km.", 13f), 0)
        BaseMap.load(a) {}; fill(); load(); if (LabPanel.fixed == null && StationLocator.allowed(a)) finder.start()
    }
}
