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
import kotlin.math.roundToInt
import java.util.*
import java.util.concurrent.Executors

/** One satellite at a time: when it comes, where to point the antenna and one button to listen. QO-100 has its own view. Orbits are calculated on the phone. The locator comes from GPS and the list from CelesTrak, both can be switched off. */
class SatPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val transmit: (TxDraft) -> Unit, private val open: (String) -> Unit) {
    companion object { const val IMPORT = 7976; const val LOCATION = 7977; const val NOTIFY = 7978 }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val file = File(a.filesDir, "satellites/gp.csv"); private val io = Executors.newSingleThreadExecutor(); private val main = Handler(Looper.getMainLooper()); @Volatile private var closed = false
    private var orbits = emptyList<Orbit>(); private var chosen: Orbit? = null; private var sgp: Sgp4? = null; private var place: Pair<Double, Double>? = null
    private lateinit var info: TextView; private lateinit var live: TextView; private val parts = AprsPage(a, ui); private lateinit var head: LinearLayout; private lateinit var list: LinearLayout; private lateinit var whenText: TextView; private lateinit var detail: TextView; private lateinit var sky: SatSkyView; private lateinit var world: SatWorldView; private lateinit var worldText: TextView; private lateinit var missing: LinearLayout
    private lateinit var go: Button; private lateinit var state: TextView; private lateinit var uses: LinearLayout; private lateinit var tip: TextView; private lateinit var byHand: Button; private lateinit var positionCard: CardLayout; private lateinit var qoListen: () -> Unit; private lateinit var qoOnline: () -> Unit; private lateinit var online: LinearLayout; private var tone: Double? = null; private var geoView = false; private val passing = ArrayList<android.view.View>(); private val fixed = ArrayList<android.view.View>()
    private var known = emptyList<SatPass>(); private var shown: SatPass? = null; private var calculated = 0L; private var turnAt = 0L; private var allPasses = false
    private lateinit var passes: LinearLayout; private lateinit var down: EditText; private lateinit var up: EditText; private lateinit var follow: CheckBox; private lateinit var geo: TextView; private lateinit var geoNote: TextView; private lateinit var geoAim: Button
    private lateinit var locator: EditText; private lateinit var gps: TextView; private lateinit var auto: CheckBox; private var own = false
    private val finder = StationLocator(a, ::located) { s -> if (!closed && ::gps.isInitialized) gps.text = if (gpsFrom.isBlank()) s else "$gpsFrom\n$s" }; private var gpsFrom = ""
    private var band: LinearBand? = null; private var dial = 0L; private lateinit var alerts: LinearLayout; private lateinit var linear: LinearLayout; private var dialText: TextView? = null; private var liveText: TextView? = null; private var slider: SeekBar? = null
    private val local = SimpleDateFormat("dd.MM HH:mm:ss", Locale.ROOT); private val clock = SimpleDateFormat("HH:mm", Locale.ROOT); private val day = SimpleDateFormat("EEE d MMM", Tr.locale)
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Satelit") { showLive(); showDial() }; main.postDelayed(this, 1000) } }
    fun close() { closed = true; finder.stop(); main.removeCallbacksAndMessages(null); io.shutdownNow() }

    private fun show(v: android.view.View, on: Boolean) { v.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE }
    private fun add(box: android.view.View, geo: Boolean = false) { (if (geo) fixed else passing) += box }
    private fun fold(title: String, key: String, detail: String? = null) = ui.foldCard(root, title, key, detail).also { add(it.parent as android.view.View) }
    fun render() {
        ui.put(root, ui.text("Sateliți", 24f, true), 8)
        val tabs = listOf(ui.chip("Trec pe cer") { view(false) }.apply { tag = "sat:view:pass" }, ui.chip("QO-100, fix pe cer") { view(true) }.apply { tag = "sat:view:qo" }); ui.rows(root, tabs, 2, 10); tabs.forEach { chips += it }

        val h = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10)) }; ui.put(root, h, 14); add(h)
        list = parts.column().apply { tag = "sat:list"; visibility = android.view.View.GONE }
        head = parts.line().apply {
            tag = "sat:choose"; isClickable = true; isFocusable = true; minimumHeight = ui.dp(60); background = ui.ripple(ui.surface2, 16); setPadding(ui.dp(14), ui.dp(8), ui.dp(12), ui.dp(8))
            addView(ModuleIcon(a, "satellite", ui.accent), LinearLayout.LayoutParams(ui.dp(26), ui.dp(26)).apply { marginEnd = ui.dp(14) }); addView(parts.column().apply { addView(ui.text("", 18f, true).apply { tag = "sat:name" }); addView(ui.text("", 13f).apply { tag = "sat:plain"; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.text("Schimbă ▾", 13.5f, true).apply { setTextColor(ui.accent); setPadding(ui.dp(8), 0, 0, 0) }); setOnClickListener { ui.action("Sateliți") { if (list.visibility == android.view.View.VISIBLE) show(list, false) else openList() } }
        }; ui.put(h, head, 8); ui.put(h, list, 4)
        whenText = ui.text("", 24f, true).apply { tag = "sat:when"; fontFeatureSettings = "tnum" }; ui.put(h, whenText, 2); detail = ui.text("", 14.5f).apply { tag = "sat:detail" }; ui.put(h, detail, 8)
        missing = parts.column(); ui.put(missing, ui.button("Folosește poziția telefonului", ButtonKind.PRIMARY) { if (auto.isChecked) position(true) else auto.isChecked = true }.apply { tag = "sat:where" }, 4); ui.put(missing, ui.button("Scriu locatorul", ButtonKind.NORMAL) { positionCard.control?.invoke(true); locator.requestFocus() }, 4); ui.put(h, missing, 0)
        sky = SatSkyView(a, ui); ui.put(h, sky, 4); live = ui.text("", 15f).apply { tag = "sat:live"; fontFeatureSettings = "tnum"; setTextColor(ui.fg) }; ui.put(h, live, 6)

        val f = ui.card(root, "Ce asculți"); add(f); uses = ui.col(); ui.put(f, uses, 0); tip = ui.text("", 13f).apply { tag = "sat:tip" }; ui.put(f, tip, 8)
        down = form.field(prefs.getString("satDown", "145.800").orEmpty(), true) { note("satDown", it); track(); button() }.apply { tag = "sat:down" }; up = form.field(prefs.getString("satUp", "").orEmpty(), true) { note("satUp", it); if (!setting) tone = null }.apply { tag = "sat:up" }; manual = parts.column(); form.pair(manual, "Recepție (MHz)", down, "Emisie (MHz)", up); ui.put(f, manual, 0)
        follow = TrCheck(a).apply { text = "Corectează singur Doppler, și cu ecranul acesta închis"; isChecked = prefs.getBoolean("satFollow", true); tag = "sat:follow"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satFollow", v).apply(); track() } }; ui.put(f, follow, 2)
        sendUp = ui.button("Pregătește emisia", ButtonKind.NORMAL) { val hz = PanelForm.mhz(up.text.toString()); if (hz == null) form.toast("Satelitul ales nu are frecvență de emisie. Scrie una sau caută în SatNOGS.") else transmit(TxDraft(hz, sat = target(), tone = tone, kind = tone?.let { TxKind.VOICE }, modulation = tone?.let { TxModulation.FM })) }.apply { tag = "sat:tx" }
        ui.rows(f, listOf(ui.button("Alte frecvențe (SatNOGS)", ButtonKind.NORMAL) { satnogs() }.apply { tag = "sat:satnogs" }, sendUp), 2)
        byHand = ui.button("Introdu manual un transponder liniar", ButtonKind.NORMAL) { edit() }.apply { tag = "sat:lin:edit" }; ui.put(f, byHand, 2)
        ui.put(f, ui.text("Frecvențele sunt cele de pe satelit. La emisie, corecția Doppler se recalculează continuu cât timp transmiți.", 12f), 0)
        linear = ui.card(root, "Acord pentru SSB și Morse"); add(linear)
        val w = ui.card(root, "Unde este acum"); add(w); world = SatWorldView(a, ui); ui.put(w, world, 6); worldText = ui.text("", 13.5f).apply { tag = "sat:under" }; ui.put(w, worldText, 2); ui.put(w, ui.text("Portocaliu: satelitul și zona care îl aude. Linie întreruptă: drumul din următoarele 100 de minute. Albastru: tu.", 12f), 0)
        val n = ui.card(root, "Următoarele treceri"); add(n); passes = parts.column(); ui.put(n, passes, 0)
        alerts = fold("Alerte de treceri", "sat-alerts"); showAlerts()

        val p = fold("Poziția mea", "sat-place"); positionCard = p.parent as CardLayout
        locator = form.field(prefs.getString("hamLocator", "").orEmpty(), caps = true) { if (!own && auto.isChecked) { auto.isChecked = false; gps.text = "Locator completat manual." }; prefs.edit().putString("hamLocator", it.trim().uppercase(Locale.ROOT)).apply(); locate(); soon(); showGeo(); showPlace(); calculate(); track() }.apply { tag = "sat:locator" }
        ui.labeled(p, "Locator (exemplu KN44 sau KN44HD)", locator); gps = ui.text("", 13f).apply { tag = "sat:gps" }; ui.put(p, gps, 4)
        auto = TrCheck(a).apply { text = "Locator automat din GPS"; tag = "sat:auto"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("satGps", true); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satGps", v).apply(); if (v) position(true) else finder.stop() } }; ui.put(p, auto, 0)
        val d = fold("Lista de sateliți", "sat-elements"); info = ui.text("Se citesc…", 14f).apply { tag = "sat:info" }; ui.put(d, info); ui.rows(d, listOf(ui.button("Actualizează din CelesTrak") { update() }, ui.button("Importă fișier TLE / CSV") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IMPORT) }), 2)
        ui.put(d, TrCheck(a).apply { text = "Actualizează lista automat"; tag = "sat:refresh"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("satAuto", true); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satAuto", v).apply(); if (v) refresh() } }, 0)
        ui.put(d, ui.text("Lista se descarcă la deschiderea ecranului, cel mult o dată pe zi. Elementele mai vechi de 14 zile dau ore imprecise. Orele sunt cele ale telefonului; calculele se fac local.", 12f), 0)
        qo100()

        footer.removeAllViews(); state = ui.text("", 13.5f).apply { tag = "sat:state"; maxLines = 2; setPadding(ui.dp(4), 0, ui.dp(4), 0); fontFeatureSettings = "tnum" }; ui.put(footer, state, 4)
        go = ui.button("", ButtonKind.PRIMARY) { if (geoView) qoListen() else hear() }.apply { tag = "sat:listen"; minHeight = ui.dp(56); minimumHeight = ui.dp(56); textSize = 16f * AppTheme.scale / 100f }; ui.put(footer, go, 4); passGo = ui.button("Ascultă trecerea: antenă, Doppler, stație", ButtonKind.NORMAL) { openPass() }.apply { tag = "sat:pass"; minHeight = ui.dp(48) }; ui.put(footer, passGo, 0)
        online = parts.column(); ui.rows(online, listOf(ui.button("Ascultă online, fără antenă", ButtonKind.NORMAL) { qoOnline() }.apply { tag = "sat:online" }, ui.button("Alte receptoare", ButtonKind.NORMAL) { OnlineRadioPanel.startBand = SdrDirectory.QO100_BAND; open("SDR Online") }.apply { tag = "sat:online:more" }), 2, 0); ui.put(footer, online, 0); show(footer, true)
        locate(); showGeo(); showPlace(); view(prefs.getBoolean("satGeo", false)); main.post(tick)
        io.execute { val r = runCatching { if (file.exists()) OrbitData.parse(file.readText()) else emptyList() }; main.post { if (!closed) { r.onFailure { info.text = "Elementele salvate nu pot fi citite: ${it.message}" }.onSuccess { use(it) }; refresh() } } }
        if (auto.isChecked) position(false)
    }
    private val chips = ArrayList<Button>()
    private fun view(geo: Boolean) { geoView = geo; prefs.edit().putBoolean("satGeo", geo).apply(); chips.forEachIndexed { i, b -> ui.mark(b, (i == 1) == geo) }; passing.forEach { show(it, !geo) }; fixed.forEach { show(it, geo) }; if (!geo) showLinear(); button() }
    private fun showPlace() { show(missing, place == null); show(sky, place != null); if (place == null) { shown = null; known = emptyList() } }
    private fun button() {
        if (!::go.isInitialized) return; if (::passGo.isInitialized) show(passGo, !geoView); if (::online.isInitialized) show(online, geoView); val b = band; val hz = PanelForm.mhz(down.text.toString()); val n = chosen?.let { SatAlerts.short(it.name) }.orEmpty()
        val s = if (geoView) "▶  Ascultă QO-100 prin LNB" else if (b != null && !single) "▶  Ascultă ${SatGuide.of(chosen?.id ?: 0)?.name ?: n} · ${SatGuide.mhz(dial)} USB" else if (hz == null) "Alege frecvența" else "▶  Ascultă ${SatGuide.of(chosen?.id ?: 0)?.name ?: n} · ${SatGuide.mhz(hz)}"
        if (go.text.toString() != s) go.text = s
    }
    private lateinit var passGo: Button
    /** The page for one pass gets everything it needs from here. */
    private fun openPass() { val o = chosen; val s = sgp; val p = place; val b = band.takeIf { !single }; val hz = if (b != null) dial else PanelForm.mhz(down.text.toString())
        if (o == null || s == null) { form.toast("Alege un satelit cu orbită joasă."); return }; if (p == null) { positionCard.control?.invoke(true); form.toast("Completează întâi poziția ta."); return }; if (hz == null) { satnogs(); return }
        follow.isChecked = true; PassPanel.plan = PassPlan(o.id, SatGuide.of(o.id)?.name ?: SatAlerts.short(o.name), s, p, hz, if (b != null) b.up(hz) else PanelForm.mhz(up.text.toString()), tone, b); open("Ascultă trecerea") }
    /** Listening starts the correction too, when it is wanted. */
    private fun hear() {
        if (band != null && !single) { started = true; follow.isChecked = true; track(); listen(dial, RxMode.USB); return }
        val hz = PanelForm.mhz(down.text.toString()) ?: run { satnogs(); return }; started = true; track(); listen(if (SdrPlayback.track != null) hz else hz + shift(hz), if (hz in 10_000_000_000..11_000_000_000) RxMode.USB else if (band != null) RxMode.USB else RxMode.NFM)
    }
    /** A satellite with a transponder can also be heard on one frequency, for example its beacon. */
    private var single = false; private lateinit var manual: LinearLayout; private lateinit var sendUp: Button; private var started = false; private var setting = false; private var asked = 0
    /** Known satellites with their next pass, soonest first; the others are behind the search. */
    private fun openList() {
        if (orbits.isEmpty()) { form.toast("Lista de sateliți nu este încă descărcată"); return }
        list.removeAllViews(); val now = System.currentTimeMillis(); val at = place; val mine = SatAlerts.rules(a).ids; val here = orbits.filter { SatGuide.of(it.id) != null || it.id in mine || it.id == chosen?.id }.distinctBy { it.id }.sortedBy { o -> SatGuide.all.indexOfFirst { it.id == o.id }.let { if (it < 0) 99 else it } }
        fun fill(next: Map<Int, SatPass?>) { list.removeAllViews()
            here.sortedBy { next[it.id]?.start ?: Long.MAX_VALUE }.forEach { o -> val g = SatGuide.of(o.id); val p = next[o.id]; val t = if (at == null) "" else if (o.id !in next) "Se calculează…" else if (p == null) "nicio trecere peste 5° în 24 h" else "${SatGuide.soon(p, now)}, maxim ${Math.round(p.maxElevation)}°"
                ui.put(list, parts.option("satellite", (g?.name ?: SatAlerts.short(o.name)) + (if (t.isBlank()) "" else " · $t"), g?.plain ?: "Frecvențele se caută în SatNOGS", "sat:pick:${o.id}") { show(list, false); select(o) }.also { parts.mark(it, o.id == chosen?.id) }, 6) }
            ui.put(list, ui.button("Caută în toți cei ${orbits.size} de sateliți", ButtonKind.NORMAL) { choose() }.apply { tag = "sat:all" }, 6) }
        fill(emptyMap()); show(list, true); if (at == null) return; val turn = ++asked
        io.execute { val r = here.associate { o -> o.id to runCatching { SatMath.passes(Sgp4(o), now, 24, at.first, at.second, 5.0).firstOrNull() }.getOrNull() }; main.post { if (!closed && turn == asked && list.visibility == android.view.View.VISIBLE) fill(r) } }
    }
    /** The permission is asked for by itself only once; afterwards only when the user switches the option on. */
    private fun position(asked: Boolean) {
        if (StationLocator.allowed(a)) { gps.text = "Caut poziția…"; finder.start() }
        else if (asked || !prefs.getBoolean("satGpsAsked", false)) { prefs.edit().putBoolean("satGpsAsked", true).apply(); a.requestPermissions(StationLocator.permissions, LOCATION) }
        else gps.text = "Locația nu este permisă. Completează manual sau bifează din nou opțiunea."
    }
    fun permissionResult(code: Int) { if (code == NOTIFY && !closed && ::alerts.isInitialized) { showAlerts(); return }; if (code != LOCATION || closed || !::gps.isInitialized) return; if (StationLocator.allowed(a)) { if (auto.isChecked) position(false) } else gps.text = "Locația nu este permisă. Completează locatorul manual." }
    private fun located(l: android.location.Location, fresh: Boolean) {
        if (closed || !auto.isChecked) return; val s = runCatching { OwnPlace.square(a, l.latitude, l.longitude) }.getOrNull() ?: return
        gpsFrom = "Poziția telefonului, ${AprsGeo.age(l.time, System.currentTimeMillis())}${if (fresh) "" else " (ultima cunoscută)"}"; gps.text = gpsFrom
        if (locator.text.toString().trim().uppercase(Locale.ROOT) != s) { own = true; try { locator.setText(s) } finally { own = false } }
    }
    private fun refresh() { val now = System.currentTimeMillis(); if (!closed && prefs.getBoolean("satAuto", true) && OrbitRefresh.due(now, orbits.isEmpty(), prefs.getLong("satFetched", 0), prefs.getLong("satTried", 0))) fetch(true) }
    private fun locate() { place = runCatching { HamMath.center(prefs.getString("hamLocator", "").orEmpty()) }.getOrNull() }
    private fun target(): SatTrack? { val o = chosen ?: return null; val s = sgp ?: return null; val (y, x) = place ?: return null; return SatTrack(o.name, PanelForm.mhz(down.text.toString()), s, y, x, band) }
    /** Opening the page must not change a receiver tuned to something else, so the correction starts with listening. */
    private fun track() { if (::follow.isInitialized) SdrPlayback.track = if (!follow.isChecked) null else if (started || SdrPlayback.track != null) target() ?: SdrPlayback.track.takeIf { orbits.isEmpty() } else null }
    private fun shift(hz: Long): Long { val s = sgp ?: return 0; val (y, x) = place ?: return 0; return runCatching { Math.round(SatMath.doppler(s, System.currentTimeMillis(), y, x, hz)) }.getOrDefault(0) }
    private fun use(l: List<Orbit>) {
        orbits = l; if (l.isEmpty()) { info.text = "Nu există elemente salvate. Actualizează sau importă un fișier."; title("Niciun satelit", "Lista se descarcă de la CelesTrak; ai nevoie de internet o singură dată."); chosen = null; sgp = null; band = null; showUses(); showLinear(); calculate(); return }
        val newest = l.maxOf { it.epochMs }; val days = (System.currentTimeMillis() - newest) / 86400000; info.text = "${l.size} sateliți • cele mai noi elemente au $days zile" + if (days > 14) "\nActualizează: sunt vechi." else ""
        val id = prefs.getInt("satId", 25544); select(l.firstOrNull { it.id == id } ?: l.first())
    }
    /** Frequencies belong to one satellite, so that another choice does not keep showing the previous ones. */
    private fun note(key: String, v: String) { prefs.edit().putString(key, v).apply { chosen?.let { putString("$key:${it.id}", v) } }.apply() }
    private fun title(n: String, plain: String) { head.findViewWithTag<TextView>("sat:name").text = n; head.findViewWithTag<TextView>("sat:plain").text = plain; head.contentDescription = "$n. $plain. Schimbă satelitul" }
    private fun select(o: Orbit) {
        val g = SatGuide.of(o.id); val first = g?.uses?.firstOrNull(); chosen = o; single = false; setting = true
        // Always the ones of this satellite: a pass notification changes the satellite before the page opens.
        try { down.setText(prefs.getString("satDown:${o.id}", first?.let { HamBands.mhz(it.down) }.orEmpty())); up.setText(prefs.getString("satUp:${o.id}", first?.up?.let { HamBands.mhz(it) }.orEmpty())) } finally { setting = false }
        tone = use()?.tone; band = LinearBand.parse(prefs.getString("satLin:${o.id}", null)) ?: LinearBand.known(o.id); prefs.edit().putInt("satId", o.id).apply(); title(g?.name ?: SatAlerts.short(o.name), g?.plain ?: o.name); showLinear(); showUses(); showAlerts()
        val r = runCatching { Sgp4(o) }; sgp = r.getOrNull(); turnAt = 0; world.show(null, emptyList(), place); worldText.text = r.exceptionOrNull()?.message.orEmpty(); known = emptyList(); shown = null; sky.show(emptyList()); sky.live(null); calculate(); if (r.isSuccess) showLive(); track(); button()
    }
    private fun use() = SatGuide.of(chosen?.id ?: 0)?.uses?.firstOrNull { it.down == PanelForm.mhz(down.text.toString()) && it.up == PanelForm.mhz(up.text.toString()) }
    private fun showUses() {
        val g = SatGuide.of(chosen?.id ?: 0); uses.removeAllViews(); val b = band; val now = if (b == null) use() else null; fun range(x: LongRange) = "${SatGuide.mhz(x.first)}–${SatGuide.mhz(x.last)}"
        show(manual, b == null || single); show(sendUp, b == null || single)
        if (b != null) ui.rows(uses, listOf(ui.chip("Voce și Morse\n${range(b.downLow..b.downHigh)}", !single) { single = false; view(false); showUses(); track() }.apply { tag = "sat:use:linear" }, ui.chip("O singură frecvență\nbaliză sau telemetrie", single) { single = true; view(false); showUses() }.apply { tag = "sat:use:single" }), 2, 6)
        else if (g != null && g.uses.isNotEmpty()) ui.rows(uses, g.uses.mapIndexed { i, u -> ui.chip("${u.name}\n${SatGuide.mhz(u.down)}", u === now) { setting = true; try { down.setText(HamBands.mhz(u.down)); up.setText(u.up?.let { HamBands.mhz(it) }.orEmpty()) } finally { setting = false }; tone = u.tone; showUses(); track(); button() }.apply { tag = "sat:use:$i" } }, 3, 6)
        tip.text = listOfNotNull(now?.up?.let { "Emisie ${SatGuide.mhz(it)} MHz FM" + (now.tone?.let { t -> ", ton ${t.toString().replace('.', ',')} Hz" } ?: ", fără ton") + "." }, g?.tip).joinToString(" "); show(tip, tip.text.isNotBlank())
    }
    private fun put(t: TextView, s: String) { if (t.text.toString() != s) { t.text = s; if (t === live) show(t, s.isNotEmpty()) } }
    private fun showLive() {
        if (geoView) { put(state, "Receptorul trebuie legat la un LNB de 10 GHz."); return }
        val s = sgp ?: run { put(whenText, if (chosen == null) "Fără date" else "Nu se poate calcula"); put(detail, if (chosen == null) "Deschide „Lista de sateliți” și actualizează." else "Elementele orbitale nu pot fi folosite. Actualizează lista de sateliți."); put(live, ""); put(state, ""); return }
        val now = System.currentTimeMillis()
        runCatching { val u = SatGuide.under(s, now); val fresh = now - turnAt > 120_000; world.show(u, if (!fresh) null else (0..100).map { SatGuide.under(s, now + it * 60_000L).let { x -> x.lat to x.lon } }, place); if (fresh) turnAt = now; put(worldText, "Deasupra punctului ${SatGuide.place(u)}") }
        val (y, x) = place ?: run { put(whenText, "Unde ești?"); put(detail, "Am nevoie de poziția ta ca să calculez când trece satelitul și încotro îndrepți antena."); put(live, ""); put(state, ""); return }
        val l = runCatching { SatMath.look(s, now, y, x) }.getOrElse { put(live, it.message.orEmpty()); return }; val hz = if (band != null && !single) dial else PanelForm.mhz(down.text.toString()); val d = hz?.let { shift(it) }
        if (known.isNotEmpty() && known.first().end < now) { if (shown === known.first()) shown = null; known = known.drop(1); if (shown == null) draw(known.firstOrNull()); showPasses() }
        if (calculated > 0 && now - calculated > 6 * 3_600_000L) calculate()
        val p = known.firstOrNull(); val up = l.elevation > 0; sky.live(if (shown == null || shown === p) l else null)
        put(whenText, if (up) "Pe cer acum" + (p?.let { " · încă ${SatGuide.span(it.end - now)}" }.orEmpty()) else if (p == null) (if (calculated == 0L) "Se calculează…" else "Nicio trecere bună") else "Vine peste ${SatGuide.span(p.start - now)}")
        val q = shown ?: p; put(detail, if (q == null) (if (calculated == 0L) "" else "În următoarele 48 de ore nu urcă peste 5° deasupra orizontului.") else (if (q !== p) "Trecerea aleasă din listă: ${day.format(Date(q.start))}, " else "") + "${clock.format(Date(q.start))}–${clock.format(Date(q.end))} · urcă la ${Math.round(q.maxElevation)}° · ${SatGuide.quality(q.maxElevation)}")
        put(live, if (up) String.format(Locale.US, "Îndreaptă antena spre %s (%.0f°), la %.0f° sus. Distanță %.0f km.", SatGuide.direction(l.azimuth), l.azimuth, l.elevation, l.km) else if (q != null) "Apare dinspre ${SatGuide.direction(q.from)} (${Math.round(q.from)}°) și dispare spre ${SatGuide.direction(q.to)} (${Math.round(q.to)}°)." else "")
        put(state, if (up && hz != null && d != null) "Recepție acum la ${SdrTuning.mhz(hz + d)} MHz (Doppler ${if (d > 0) "+" else ""}$d Hz)" else if (up) "" else "Satelitul este sub orizont; acum nu se aude.")
    }
    private fun draw(p: SatPass?) { val s = sgp; val at = place; sky.show(if (p == null || s == null || at == null) emptyList() else runCatching { SatGuide.track(s, p, at.first, at.second) }.getOrDefault(emptyList())) }
    private fun showPasses() {
        passes.removeAllViews(); val l = known; if (place == null) { ui.put(passes, ui.text("Completează poziția.", 14f)); return }; if (sgp == null) { ui.put(passes, ui.text("Nu există date pentru calcul.", 14f)); return }
        if (l.isEmpty()) { ui.put(passes, ui.text(if (calculated == 0L) "Se calculează…" else "Nicio trecere peste 5° în următoarele 48 de ore.", 14f)); return }
        var last = ""; l.take(if (allPasses) 40 else 5).forEachIndexed { i, p ->
            val when0 = day.format(Date(p.start)); if (when0 != last) { last = when0; ui.put(passes, ui.text(when0.replaceFirstChar { it.uppercase() }, 13f, true).apply { setTextColor(ui.muted) }, 4) }
            val on = p === (shown ?: l.first()); val row = parts.line().apply { tag = "sat:pass:$i"; isClickable = true; isFocusable = true; minimumHeight = ui.dp(54); setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6)); background = ui.ripple(if (on) ui.accentSoft else ui.surface2, 14, if (on) ui.accent else null)
                addView(parts.column().apply { addView(ui.text("${clock.format(Date(p.start))}–${clock.format(Date(p.end))}", 16f, true).apply { fontFeatureSettings = "tnum" }); addView(ui.text("${SatGuide.direction(p.from)} → ${SatGuide.direction(p.to)} · ${SatMath.duration(p)} min", 13f)) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(parts.column().apply { gravity = android.view.Gravity.END; addView(ui.text("${Math.round(p.maxElevation)}°", 18f, true).apply { if (p.maxElevation >= 30) setTextColor(ui.accent) }); addView(ui.text(SatGuide.quality(p.maxElevation).substringBefore(','), 12f)) }, LinearLayout.LayoutParams(-2, -2))
                setOnClickListener { ui.action("Treceri") { shown = p.takeIf { it !== known.firstOrNull() }; draw(p); showPasses(); showLive(); (root.parent as? ScrollView)?.smoothScrollTo(0, 0) } } }; ui.put(passes, row, 6) }
        if (l.size > 5 && !allPasses) ui.put(passes, parts.link("Arată toate cele ${l.size} treceri", "sat:pass:all") { allPasses = true; showPasses() }, 0)
    }
    private fun calculate() {
        val s = sgp; val at = place; val o = chosen; if (s == null || at == null || o == null) { showPasses(); return }
        val now = System.currentTimeMillis(); if (known.isEmpty()) { calculated = 0; showPasses() } else calculated = now
        // Going back a little finds the start of a pass already in progress.
        io.execute { val r = runCatching { SatMath.passes(s, now - 1_800_000, 49, at.first, at.second, 5.0).filter { it.end > now } }; main.post { if (closed || chosen !== o || place != at) return@post; calculated = now
            r.onFailure { showPasses(); put(live, "Calcul imposibil: ${it.message}") }.onSuccess { l -> known = l; shown = null; draw(l.firstOrNull()); showPasses(); showLive() } } }
    }
    private fun choose() {
        if (orbits.isEmpty()) { form.toast("Actualizează întâi elementele orbitale"); return }
        var shown = orbits; val found = ListView(a); fun fill() { found.adapter = ArrayAdapter(a, android.R.layout.simple_list_item_1, shown.map { it.name }) }
        val search = form.field { q -> shown = orbits.filter { it.name.contains(q.trim(), true) || it.id.toString() == q.trim() }; fill() }.apply { hint = "Caută nume sau număr NORAD" }; fill()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0); addView(search); addView(found, LinearLayout.LayoutParams(-1, ui.dp(360))) }
        val d = TrDialog(a).setTitle("Alege satelitul").setView(box).setNegativeButton("Închide", null).create(); found.setOnItemClickListener { _, _, i, _ -> d.dismiss(); show(this.list, false); select(shown[i]) }; d.show()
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
                TrDialog(a).setTitle(o.name).setItems(l.map { "${it.optString("description")}\n↓ ${f(it, "downlink_low").ifBlank { "—" }}  ↑ ${f(it, "uplink_low").ifBlank { "—" }}${if (linearOf(o.id, it) != null) "\nTransponder liniar" else ""}" }.toTypedArray()) { _, i -> down.setText(f(l[i], "downlink_low")); up.setText(f(l[i], "uplink_low")); val b = linearOf(o.id, l[i]); single = b == null; if (b != null) store(o.id, b) else showLinear(); showUses(); button() }.setNegativeButton("Închide", null).show() } } }
    }
    private fun linearOf(id: Int, x: org.json.JSONObject): LinearBand? {
        fun v(k: String): Long { return if (x.isNull(k)) 0L else x.optLong(k) }
        return LinearBand.listed(id, v("downlink_low"), v("downlink_high"), v("uplink_low"), v("uplink_high"), x.optBoolean("invert"))
    }
    private fun store(id: Int, b: LinearBand) { prefs.edit().putString("satLin:$id", b.store()).apply(); if (chosen?.id == id) { band = b; single = false; showLinear(); showUses(); track(); button() } }

    private val again = Runnable { if (!closed) SatAlerts.refresh(a) { x -> main.post { if (!closed) nextAlert(x) } } }
    private var upcoming: TextView? = null
    private fun soon() { main.removeCallbacks(again); main.postDelayed(again, 1500) }
    private fun nextAlert(x: SatAlert?) { val r = SatAlerts.rules(a); upcoming?.text = when { r.ids.isEmpty() -> "Nicio alertă activă."; !SatAlerts.allowed(a) -> "Notificările aplicației sunt oprite, deci alertele nu apar."; place == null -> "Completează locatorul."; x == null -> "Nicio trecere potrivită în următoarele ${SatAlerts.HOURS} de ore."; else -> "Urmează ${SatAlerts.short(x.name)}: ${local.format(Date(x.pass.start)).dropLast(3)}, maxim ${Math.round(x.pass.maxElevation)}°. Alertă la ${local.format(Date(x.at)).substring(6, 11)}." } }
    private fun showAlerts() {
        val c = alerts; c.removeAllViews(); val r = SatAlerts.rules(a); val o = chosen
        fun change(ids: Set<Int>) { prefs.edit().putString("satAlerts", ids.joinToString(",")).apply(); showAlerts() }
        if (o != null) ui.put(c, TrCheck(a).apply { text = "Anunță trecerile: ${SatAlerts.short(o.name)}"; tag = "sat:alert"; minHeight = ui.dp(48); isChecked = o.id in r.ids; setOnCheckedChangeListener { _, on ->
            if (on && r.ids.size >= SatAlerts.MAX) { form.toast("Cel mult ${SatAlerts.MAX} sateliți"); showAlerts() }
            else { change(if (on) r.ids + o.id else r.ids - o.id); if (on && android.os.Build.VERSION.SDK_INT >= 33 && !SatAlerts.allowed(a)) a.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), NOTIFY) } } }, 0)
        val rest = r.ids.filter { it != o?.id }; if (rest.isNotEmpty()) { ui.put(c, ui.text("Și pentru: " + rest.joinToString { n -> SatAlerts.short(orbits.firstOrNull { it.id == n }?.name ?: "NORAD $n") }, 13f), 2); ui.put(c, ui.button("Oprește toate alertele") { change(emptySet()) }) }
        upcoming = ui.text("Se calculează…", 14f, true).apply { tag = "sat:alert:next" }; ui.put(c, upcoming!!, 6)
        val lows = listOf(5, 10, 20, 30, 45); val leads = listOf(5, 10, 15, 30, 60)
        form.pair(c, "Elevație minimă", form.spinner(lows.map { "$it°" }, lows.indexOf(r.minimum)) { i -> if (lows[i] != SatAlerts.rules(a).minimum) { prefs.edit().putInt("satAlertMin", lows[i]).apply(); soon() } }, "Anunț înainte cu", form.spinner(leads.map { "$it min" }, leads.indexOf(r.lead)) { i -> if (leads[i] != SatAlerts.rules(a).lead) { prefs.edit().putInt("satAlertLead", leads[i]).apply(); soon() } })
        ui.put(c, TrCheck(a).apply { text = "Fără alerte între 23:00 și 07:00"; minHeight = ui.dp(48); isChecked = r.quiet; setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("satAlertQuiet", v).apply(); soon() } }, 0)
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
        show(c, b != null && !geoView && !single); show(byHand, b == null && o != null); if (b == null || o == null) return
        val saved = prefs.getLong("satDial:${o.id}", 0); dial = (if (saved in b.dial) saved else (b.dial.first + b.dial.last) / 2 / 100 * 100).coerceIn(b.dial)
        dialText = ui.text("", 20f, true).apply { fontFeatureSettings = "tnum"; tag = "sat:lin:dial" }; ui.put(c, dialText!!, 2); liveText = ui.text("", 14f).apply { fontFeatureSettings = "tnum" }; ui.put(c, liveText!!, 4)
        slider = SeekBar(a).apply { max = ((b.dial.last - b.dial.first) / 100).toInt(); minimumHeight = ui.dp(48); tag = "sat:lin:slider"; contentDescription = "Acord în banda transponderului"; setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {}; override fun onStopTrackingTouch(s: SeekBar?) {}; override fun onProgressChanged(s: SeekBar?, v: Int, user: Boolean) { if (user) turn(b.dial.first + v * 100L) } }) }; ui.put(c, slider!!, 4)
        ui.rows(c, listOf(-1000, -100, 100, 1000).map { n -> ui.button((if (n > 0) "+" else "−") + (if (kotlin.math.abs(n) == 1000) "1 kHz" else "100 Hz")) { turn(dial + n) }.apply { tag = "sat:lin:$n" } }, 4)
        ui.rows(c, listOf(ui.button("Pregătește emisia") { val t = target(); if (t == null) form.toast("Completează întâi locatorul") else transmit(TxDraft(b.up(dial), TxKind.VOICE, b.uplink, sat = t)) }.apply { tag = "sat:lin:tx" }), 1)
        ui.labeled(c, "Corecție uplink (Hz), după ce te auzi pe satelit", form.field(b.trim.toString(), true) { t -> t.trim().toIntOrNull()?.takeIf { kotlin.math.abs(it) <= LinearBand.MAX_TRIM }?.let { n -> band = band?.copy(trim = n)?.also { x -> prefs.edit().putString("satLin:${o.id}", x.store()).apply() }; track(); showDial() } }.apply { tag = "sat:lin:trim" })
        ui.put(c, ui.text(b.describe() + "\n\nAcordul din SDR mută și uplinkul. Emisia pornește numai din ecranul Emisie HackRF, la comanda ta. Pentru a te auzi în timp ce emiți ai nevoie de un al doilea receptor.", 13f), 6)
        ui.put(c, ui.button("Modifică limitele benzii") { edit() }, 0); showDial()
    }
    private fun turn(hz: Long) { val b = band ?: return; val o = chosen ?: return; dial = hz.coerceIn(b.dial); prefs.edit().putLong("satDial:${o.id}", dial).apply(); if (SdrPlayback.snapshot.active && b.contains(SdrPlayback.tuned)) SdrPlayback.tune(dial); showDial(); button() }
    private fun showDial() {
        val b = band ?: return; val t = dialText ?: return
        // The receiver may have been tuned from its own screen.
        if (SdrPlayback.snapshot.active && SdrPlayback.tuned in b.dial && SdrPlayback.tuned != dial) { dial = SdrPlayback.tuned; button() }
        slider?.progress = ((dial - b.dial.first) / 100).toInt(); val up = b.up(dial)
        t.text = "↓ ${SdrTuning.mhz(dial)} USB\n↑ ${SdrTuning.mhz(up)} ${b.uplink.label}"
        liveText?.text = if (sgp == null || place == null) "Fără locator, corecția Doppler nu se poate calcula." else { val d = shift(dial); val u = -shift(up); "Acum, cu Doppler: ↓ ${SdrTuning.mhz(dial + d)} • ↑ ${SdrTuning.mhz(up + u)}" }
    }
    private fun edit() {
        val o = chosen ?: return; val b = band; fun x(v: Long?) = v?.let { SdrTuning.mhz(it) }.orEmpty()
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0) }; val f = listOf(b?.downLow, b?.downHigh, b?.upLow, b?.upHigh).map { form.field(x(it), true) }
        form.pair(box, "Downlink de la (MHz)", f[0], "până la", f[1]); form.pair(box, "Uplink de la (MHz)", f[2], "până la", f[3]); val inv = TrCheck(a).apply { text = "Inversor (uplink LSB, downlink USB)"; isChecked = b?.inverting ?: true; minHeight = ui.dp(48) }; box.addView(inv)
        val d = TrDialog(a).setTitle("Transponder ${o.name}").setView(ScrollView(a).apply { addView(box) }).setPositiveButton("Salvează", null).setNegativeButton("Renunță", null).setNeutralButton("Valori implicite") { _, _ -> prefs.edit().remove("satLin:${o.id}").apply(); band = LinearBand.known(o.id); showLinear(); track() }.create()
        d.setOnShowListener { d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { val v = f.map { PanelForm.mhz(it.text.toString()) ?: 0L }; val n = LinearBand(v[0], v[1], v[2], v[3], inv.isChecked, band?.trim ?: 0); val why = n.refusal(); if (why != null) form.toast(why) else { store(o.id, n); d.dismiss() } } }; d.show()
    }
    private fun showGeo() { geo.text = place?.let { (y, x) -> val l = SatMath.geo(y, x, SatMath.QO100_LON); if (l.elevation > 0) String.format(Locale.US, "Spre %s: azimut %.1f° • elevație %.1f°", SatGuide.direction(l.azimuth), l.azimuth, l.elevation) else "QO-100 este sub orizont din această poziție" } ?: "Am nevoie de locul tău"
        geoNote.text = place?.let { (y, x) -> val m = android.hardware.GeomagneticField(y.toFloat(), x.toFloat(), 0f, System.currentTimeMillis()).declination; "Azimutul este față de nordul geografic. Pe o busolă obișnuită cauți ${AntennaAim.turn(SatMath.geo(y, x, SatMath.QO100_LON).azimuth - m).roundToInt().mod(360)}°. Pe direcția aceasta nu trebuie să fie clădiri sau copaci." } ?: "Folosește poziția telefonului sau scrie locatorul în Setări."
        geoAim.text = if (place == null) "Folosește poziția telefonului" else "Îndreaptă antena" }
    private fun qo100() {
        val c = ui.card(root, "QO-100"); add(c, true); ui.put(c, ui.text("Stă mereu în același loc pe cer, deci îl poți asculta oricând. Voce SSB, Morse și moduri digitale, din Brazilia până în Thailanda.", 14f), 8)
        ui.put(c, ui.text("Încotro îndrepți antena", 13f, true).apply { setTextColor(ui.muted) }, 0); geo = ui.text("", 19f, true).apply { tag = "sat:qo100"; fontFeatureSettings = "tnum" }; ui.put(c, geo, 4); geoNote = ui.text("", 12.5f).apply { tag = "sat:qo:note" }; ui.put(c, geoNote, 8)
        geoAim = ui.button("", ButtonKind.PRIMARY) { if (place != null) { LabPanel.request(LabTargets.qo100, 0); open("Antenna & Propagation Lab") } else { form.toast("Caut poziția…"); if (auto.isChecked) position(true) else auto.isChecked = true } }.apply { tag = "sat:qo:aim" }; ui.put(c, geoAim, 4)
        val f = ui.card(root, "Frecvențe"); add(f, true); val out = ui.text("", 15f).apply { tag = "sat:qo:out"; setTextColor(ui.fg) }; lateinit var d: EditText; lateinit var lo: EditText
        fun values(): Pair<Long, Long> { val x = PanelForm.mhz(d.text.toString()) ?: error("Scrie frecvența de recepție"); val l = PanelForm.mhz(lo.text.toString()) ?: error("Scrie oscilatorul LNB"); require(x in 10_489_500_000..10_490_000_000) { "Banda îngustă este 10489,500–10490,000 MHz" }; require(x - l in 1_000_000..6_000_000_000) { "Frecvență intermediară invalidă" }; return x to x - l }
        fun result() { out.text = runCatching { val (x, i) = values(); val u = SatMath.qo100Up(x); "Receptorul se acordă pe ${SatGuide.mhz(i)} MHz\nEmiți pe ${SatGuide.mhz(u)} MHz" + (SatMath.qo100Refusal(u)?.let { "\n$it" } ?: "") }.getOrElse { it.message } }
        d = form.field(prefs.getString("qoDown", "10489.700").orEmpty(), true) { prefs.edit().putString("qoDown", it).apply(); result() }.apply { tag = "sat:qo:down" }; lo = form.field(prefs.getString("qoLo", "9750").orEmpty(), true) { prefs.edit().putString("qoLo", it).apply(); result() }; form.pair(f, "Recepție (MHz)", d, "Oscilator LNB (MHz)", lo)
        ui.rows(f, listOf("Baliza CW" to "10489.500", "Baliza din mijloc" to "10489.750", "Apel de urgență" to "10489.860").map { (n, v) -> ui.chip(n) { d.setText(v) } }, 3, 6); ui.put(f, out, 8); result()
        // The page of the receiver has its own LNB, so only the frequency from the satellite matters.
        qoOnline = { val hz = PanelForm.mhz(d.text.toString())?.takeIf { it in 10_489_500_000L..10_490_000_000L }; if (hz == null) form.toast("Scrie o frecvență între 10489,500 și 10490,000 MHz") else { val r = SdrDirectory.qo100[0]; OnlineRadioPanel.start = r.copy(url = SdrDirectory.tuned(r, hz, "USB")); OnlineRadioPanel.startTuned = true; open("SDR Online") } }
        qoListen = { runCatching { listen(values().second, RxMode.USB) }.onFailure { form.toast(it.message ?: "Date invalide") } }
        ui.put(f, ui.button("Pregătește emisia", ButtonKind.NORMAL) { runCatching { val u = SatMath.qo100Up(values().first); SatMath.qo100Refusal(u)?.let { error(it) }; transmit(TxDraft(u, TxKind.VOICE, TxModulation.USB)) }.onFailure { form.toast(it.message ?: "Date invalide") } }.apply { tag = "sat:qo:tx" }, 0)
        val k = ui.foldCard(root, "Reguli și echipament", "sat-qo-info"); add(k.parent as android.view.View, true)
        ui.put(k, ui.text("Bandă îngustă: uplink 2400,000–2400,500, downlink 10489,500–10490,000 MHz, fără inversarea benzii laterale. Balize: 10489,500 (CW), 10489,750 și 10490,000 MHz. Frecvență de urgență: 10489,860 MHz.\n\nSemnalul tău nu trebuie să depășească balizele. FM nu se folosește. HackRF singur are putere prea mică: sunt necesare amplificator de 2,4 GHz, filtru și antenă parabolică. Verifică planul curent la amsat-dl.org.", 13f), 0)
    }
}
fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray { val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65536); while (true) { val n = read(b); if (n < 0) return out.toByteArray(); out.write(b, 0, n); require(out.size() <= limit) { "Fișier prea mare" } } }
