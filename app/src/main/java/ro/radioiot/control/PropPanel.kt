package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Who hears whom now: reports around the user, reports of the own signal and the announcements of a DX Cluster. */
class PropPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val decode: (Long, LiveMode) -> Unit, private val open: (String) -> Unit, private val lookup: (String) -> Unit) {
    companion object { const val LOCATION = 8181; private const val AREA = 0; private const val OWN = 1; private const val DX = 2; private const val MARKS = 1000; private var tab = AREA; private var spots = emptyList<DxSpot>() }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val parts = AprsPage(a, ui); private val prefs = a.getSharedPreferences("prop-live", Context.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false
    private val clock = SimpleDateFormat("HH:mm", Locale.ROOT); private val tabs = ArrayList<Button>()
    private lateinit var top: LinearLayout; private lateinit var place: FrameLayout; private lateinit var filters: LinearLayout; private lateinit var card: LinearLayout; private lateinit var list: LinearLayout; private lateinit var map: AprsMapView; private lateinit var mapView: View; private lateinit var alerts: LinearLayout
    private var links = emptyList<RadioLink>(); private var result: PropStore.Result? = null; private var band: String? = null; private var way = 0; private var chosen: RadioLink? = null; private var rows = 10; private var busy = false; private var error: String? = null; private var note = ""; private var refit = true; private var turn = 0
    private var link: DxLink? = null; private var online = false; private var dxState = ""; private var drawing = false
    private val finder = StationLocator(a, { l, _ -> if (!closed) runCatching { OwnPlace.square(a, l.latitude, l.longitude) }.onSuccess { a.getSharedPreferences("radio_iot", Context.MODE_PRIVATE).edit().putString("hamLocator", it).apply(); note = ""; refit = true; load() } }) { s -> if (!closed) { note = s; draw() } }
    private val again = Runnable { if (!closed) load() }

    fun close() { LinkBook.drop(this); closed = true; finder.stop(); link?.close(); link = null; if (::map.isInitialized) map.close(); main.removeCallbacksAndMessages(null); io.shutdownNow() }
    private fun later(f: () -> Unit) { main.post { if (!closed) ui.action("Propagare live", f) } }
    private fun square() = HfLive.locator(a)
    private fun own(): Pair<Double, Double>? = Station.locator(a).takeIf { HamMath.validLocator(it) }?.let(HamMath::center)
    private fun call() = Station.call(a).substringBefore('/').trim()
    private fun locate() { if (StationLocator.allowed(a)) { note = "Caut poziția…"; draw(); finder.start() } else a.requestPermissions(StationLocator.permissions, LOCATION) }
    fun permissionResult(code: Int) { if (code == LOCATION && !closed) if (StationLocator.allowed(a)) locate() else { note = "Locația nu este permisă. Scrie locatorul în Setări."; draw() } }

    /** The area refreshes by itself while the page is open; the own signal only at the button. */
    private fun load(ask: Boolean = false) {
        main.removeCallbacks(again); if (tab == DX) { draw(); return }; val mine = tab == OWN; val who = if (mine) call() else square(); val o = own(); val n = ++turn
        if (who.isNullOrBlank() || o == null) { result = null; links = emptyList(); busy = false; draw(); return }
        val net = if (mine) ask else PropStore.accepted(a) && (ask || a.hasWindowFocus()); busy = net && PropStore.wait(a, mine) == 0L; draw()
        io.execute { val r = runCatching { if (net) PropStore.refresh(a.applicationContext, who, mine) ?: PropStore.cached(a, who, mine) else PropStore.cached(a, who, mine) }; val old = if (r.isFailure) PropStore.cached(a, who, mine) else null; val got = r.getOrNull() ?: old
            val l = got?.let { PropReports.links(it.reports, if (mine) "" else who, o, if (mine) who else null) }.orEmpty()
            later { if (n == turn) { busy = false; error = r.exceptionOrNull()?.let { it.message ?: "fără răspuns" }; result = got; links = l; if (band != null && l.none { it.band == band }) band = null; chosen = chosen?.let { c -> l.firstOrNull { it.key == c.key } }; draw(); if (!mine && PropStore.accepted(a)) main.postDelayed(again, maxOf(30_000L, PropStore.wait(a, false) + 1000)) } } }
    }
    private fun colour(b: String) = when (b) { "160 m", "80 m" -> 0xffb39ddb; "60 m", "40 m" -> 0xff64b5f6; "30 m", "20 m" -> 0xff4db6ac; "17 m", "15 m" -> 0xffffd54f; "12 m", "10 m" -> 0xffff8a65; else -> 0xfff06292 }.toInt()
    private fun say(s: String, size: Float = 14.5f, key: String? = null, gap: Int = 6) { ui.put(top, ui.text(s, size).apply { if (key != null) tag = key }, gap) }
    private fun draw() {
        if (closed || !::top.isInitialized) return; tabs.forEachIndexed { i, b -> ui.mark(b, i == tab) }; top.removeAllViews(); filters.removeAllViews(); list.removeAllViews(); mapView.visibility = if (tab == DX || links.isEmpty()) View.GONE else View.VISIBLE
        if (tab == DX) { card.visibility = View.GONE; cluster(); return }
        val mine = tab == OWN; val who = if (mine) call() else square(); val r = result; val o = own()
        ui.put(top, ui.text(when { r != null -> if (mine) (if (links.isEmpty()) "Niciun raport despre $who" else "Te aud ${HfGuide.count(links.size, "o stație", "stații")}") else PropReports.headline(links); mine -> "Cine mă aude?"; else -> "Cine pe cine aude acum?" }, 24f, true).apply { tag = "prop:best" }, 4)
        if (r != null) { say(if (mine && links.isEmpty()) "În ultimele 6 ore, nicio stație la peste 100 km nu a raportat că te aude. Raportează numai cine lucrează digital sau cu decodor de telegrafie; vocea nu apare." else PropReports.answer(links), key = "prop:say")
            PropReports.openings(links).forEach { ui.put(top, parts.column().apply { background = ui.shape(ui.accentSoft, 14); setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9)); addView(ui.text(it, 14.5f, true)) }, 6) }
            if (!mine && o != null) PropReports.compare(links, SunMath.elevation(System.currentTimeMillis(), o.first, o.second))?.let { say(it, 13f) } }
        if (who.isNullOrBlank() || o == null) { say(if (mine && who.isNullOrBlank()) "Scrie întâi indicativul tău, în Setări." else "Îmi trebuie locul tău, ca să știu ce zonă caut.", key = "prop:need"); if (o == null) ui.put(top, ui.button("Folosește poziția telefonului", ButtonKind.PRIMARY) { locate() }.apply { tag = "prop:where" }, 6); ui.put(top, ui.button("Deschide Setări", ButtonKind.NORMAL) { open("Setări") }.apply { tag = "prop:settings" }, 4) }
        else if (mine) { val w = PropStore.wait(a, true); if (r == null) say("PSK Reporter arată cine ți-a recepționat semnalul în ultimele 6 ore. Indicativul $who și adresa IP se trimit la pskreporter.info, numai când apeși butonul.", key = "prop:consent")
            ui.put(top, ui.button(if (busy) "Caut…" else if (w > 0) "Poți căuta din nou în ${(w + 59_999) / 60_000} min" else "Caută cine mă aude", ButtonKind.PRIMARY) { load(true) }.apply { tag = "prop:own"; isEnabled = !busy && w == 0L }, 4) }
        else if (!PropStore.accepted(a)) { say("Mii de stații raportează automat, în rețeaua PSK Reporter, pe cine aud. Pot arăta legăturile zonei tale. Se trimit la pskreporter.info numai pătratul aproximativ $who și adresa IP; indicativul nu se trimite. Cât timp pagina este deschisă, datele se reîmprospătează la 5 minute, circa 40 KB de fiecare dată.", key = "prop:consent")
            ui.put(top, ui.button("Arată-mi", ButtonKind.PRIMARY) { PropStore.accept(a, true); watch(); refit = true; load(true) }.apply { tag = "prop:on" }, 4) }
        else if (r == null) say(if (busy) "Caut rapoarte din $who…" else "Rapoartele nu pot fi citite acum: ${error ?: "aștept"}. Reîncerc singur.", key = "prop:say")
        if (r != null) say((if (mine) "Ultimele 6 ore, cel mult 100 de rapoarte" else "Pătratul $who, ultimele ${HfGuide.count(PropReports.minutes(r.reports), "minut", "minute")} de rapoarte") + " · citit la ${clock.format(Date(r.at))}" + (error?.let { "\nUltima încercare: $it" } ?: ""), 12f)
        if (note.isNotBlank()) say(note, 13f)
        val shown = links.filter { (band == null || it.band == band) && (way == 0 || it.heardHere == (way == 1)) }; marks(shown, o); if (links.isEmpty()) { card.visibility = View.GONE; return }
        ui.rows(filters, (listOf(null to links.size) + PropReports.summary(links).map { it.band to it.links }).map { (b, n) -> ui.chip("${b ?: "Toate"} ($n)", b == band) { band = b; rows = 10; refit = true; draw() }.apply { tag = "prop:band:${b ?: "all"}" } }, 4, 2)
        if (!mine) ui.rows(filters, listOf("Ambele sensuri", "Se aud aici", "Aud zona mea").mapIndexed { i, s -> ui.chip(s, i == way) { way = i; rows = 10; refit = true; draw() }.apply { tag = "prop:way:$i" } }, 3, 6)
        details(); ui.put(list, ui.text(if (shown.isEmpty()) "Nicio legătură cu aceste filtre." else "${HfGuide.count(shown.size, "O stație", "stații")}, cele mai îndepărtate întâi; la urmă, cele cu un singur raport", 14f).apply { tag = "prop:total" }, 4)
        shown.take(rows).forEach { l -> ui.put(list, parts.option(if (l.heardHere) "headset" else "signal", "${l.call} · ${l.band}", "${l.land.ifBlank { CallCountry.of(l.call) }.ifBlank { l.locator }}, ${PropReports.km(l.km)} spre ${PropReports.side(l.azimuth)} · ${l.mode}" + if (l.sure) "" else " · un singur raport", "prop:row:${l.call}") { choose(l) }.also { parts.mark(it, l.key == chosen?.key) }, 6) }
        if (shown.size > rows) ui.put(list, parts.link("Arată mai multe", "prop:more") { rows += 25; draw() }, 0)
    }
    private fun choose(l: RadioLink) { chosen = l; draw(); own()?.let { map.fitTo(listOf(it, l.lat to l.lon)) }; main.post { if (!closed) card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, card.height), false) } }
    private fun marks(l: List<RadioLink>, o: Pair<Double, Double>?) { val now = System.currentTimeMillis(); if (o == null) return
        map.setPoints(l.sortedBy { it.km }.takeLast(MARKS).map { AprsMapPoint(it.key, it.call, AprsPosition(it.lat, it.lon, '/', '-', ""), "LIST", now, tint = colour(it.band)) } + AprsMapPoint("own", "Eu", AprsPosition(o.first, o.second, '/', '-', ""), "GPS", now, own = true))
        val c = chosen; map.overlay = AprsMapView.Overlay(o, emptyList(), lines = (if (c != null) listOf(c) else l.take(300)).map { Triple(it.lat, it.lon, colour(it.band)) }); if (refit && l.isNotEmpty()) { refit = false; frame(listOf(o) + l.filter { it.sure }.ifEmpty { l }.map { it.lat to it.lon }) } }
    /** The first time the map has no size yet, so the view waits for it. */
    private fun frame(at: List<Pair<Double, Double>>) { if (map.width > 0) map.fitTo(at) else map.addOnLayoutChangeListener(object : View.OnLayoutChangeListener { override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, a1: Int, b1: Int, c1: Int, d1: Int) { if (r > l) { map.removeOnLayoutChangeListener(this); map.post { if (!closed) map.fitTo(at) } } } }) }
    private fun details() { card.removeAllViews(); val l = chosen; card.visibility = if (l == null) View.GONE else View.VISIBLE; if (l == null) return; val head = parts.line()
        head.addView(ui.text(l.call, 20f, true).apply { tag = "prop:name" }, LinearLayout.LayoutParams(0, -2, 1f)); head.addView(parts.icon("close", "Închide fișa", "prop:close", ui.muted) { chosen = null; draw() }); ui.put(card, head, 2); val near = l.near.take(4).joinToString(", ") + if (l.near.size > 4) " și încă ${l.near.size - 4}" else ""
        ui.put(card, ui.text(listOfNotNull((if (l.heardHere) "Auzită aici de: " else if (tab == OWN) "Te aude pe tine" else "Aude din zona ta: ") + if (tab == OWN) "" else near, listOf(l.land, l.locator).filter { it.isNotBlank() }.joinToString(", "), "${PropReports.km(l.km)}, azimut ${Math.round(l.azimuth) % 360}° (${PropReports.side(l.azimuth)})", "${l.band}, ${HamBands.mhz(l.hz).replace('.', ',')} MHz, ${l.mode}", l.snr?.let { "Cel mai bun raport semnal/zgomot: $it dB" }, "Ultima dată la ${clock.format(Date(l.at))} · ${HfGuide.count(l.reports, "un raport", "rapoarte")}", if (l.sure) null else "Un singur raport poate fi o decodare greșită.").joinToString("\n"), 14.5f).apply { tag = "prop:details"; setTextIsSelectable(true) }, 8)
        buttons(card, l.hz, l.mode, l.call, LabTarget(LabTarget.Kind.POINT, l.call, "${l.locator}, din PSK Reporter", l.lat, l.lon, l.hz)) }
    private fun buttons(p: LinearLayout, hz: Long, mode: String, call: String, t: LabTarget?) = ui.rows(p, listOfNotNull(
        if (hz in 1_000_000..6_000_000_000) ui.button("Ascultă", ButtonKind.PRIMARY) { val u = PropReports.tune(hz, mode); if (u.live != null) decode(u.hz, u.live) else listen(u.hz, u.rx) }.apply { tag = "prop:listen" } else null,
        t?.let { ui.button("Îndreaptă antena", ButtonKind.NORMAL) { LabPanel.request(it, 0); open("Antenna & Propagation Lab") }.apply { tag = "prop:aim" } }, ui.button("Caută indicativul", ButtonKind.NORMAL) { lookup(call) }.apply { tag = "prop:lookup" }), 2, 2)

    // DX Cluster
    private fun cluster() {
        val saved = prefs.getString("node", null) ?: DxCluster.nodes[0].toString(); ui.put(top, ui.text(if (online) "DX Cluster" else "Ce anunță alți radioamatori", 24f, true).apply { tag = "prop:best" }, 4); val c = call()
        if (link == null) { say("Un nod DX Cluster trimite pe loc anunțurile radioamatorilor: cine se aude și pe ce frecvență. Te conectezi cu indicativul tău${if (c.isBlank()) "" else ", $c"}. Indicativul și adresa IP ajung la nod, necriptate, iar alți utilizatori pot vedea că ești conectat. Aplicația numai citește; nu poate trimite anunțuri.", key = "prop:dx:about")
            val f = form.field(saved).apply { tag = "prop:dx:node" }; ui.labeled(top, "Nod (adresă:port)", f); ui.put(top, parts.link("Alege din listă", "prop:dx:list") { TrDialog(a).setTitle("Noduri publice").setItems(DxCluster.nodes.map { "$it" }.toTypedArray()) { _, i -> f.setText(DxCluster.nodes[i].toString()) }.setNegativeButton("Închide", null).show() }, 0)
            val auto = TrCheck(a).apply { text = "Și anunțurile automate (Reverse Beacon Network), dacă nodul le are"; tag = "prop:dx:auto"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("robots", false) }; ui.put(top, auto, 4)
            if (c.isBlank()) { say("Scrie întâi indicativul tău, în Setări.", key = "prop:need"); ui.put(top, ui.button("Deschide Setări", ButtonKind.NORMAL) { open("Setări") }, 4) }
            else ui.put(top, ui.button("Conectează-mă", ButtonKind.PRIMARY) { val n = DxCluster.node(f.text.toString()); if (n == null) { f.error = "Exemplu: dxcluster.pl:7300"; f.requestFocus() } else if (!DxCluster.validCall(c)) form.toast("Indicativul $c nu este bun pentru un nod") else connect(n, c, auto.isChecked) }.apply { tag = "prop:dx:on" }, 4) }
        else ui.put(top, ui.button("Deconectează", ButtonKind.NORMAL) { stop("Deconectat.") }.apply { tag = "prop:dx:off" }, 6)
        if (dxState.isNotBlank()) say(dxState, 13f, "prop:dx:state"); feed()
    }
    private fun connect(n: DxCluster.Node, c: String, robots: Boolean) { val was = prefs.getString("robotsAt", "") == n.toString(); prefs.edit().putString("node", n.toString()).putBoolean("robots", robots).putString("robotsAt", if (robots) n.toString() else if (was) "" else prefs.getString("robotsAt", "")).apply(); spots = emptyList(); online = false; dxState = "Mă conectez la $n…"
        lateinit var me: DxLink; me = DxLink({ s -> later { if (link === me) { spots = DxCluster.add(spots, s); PropWatch.spot(a, s); if (!drawing) { drawing = true; main.postDelayed({ drawing = false; if (!closed && tab == DX) { feed() } }, 700) } } } }) { s, ok -> later { if (link === me) { dxState = s; online = ok; if (!ok) link = null; draw() } } }
        LinkBook.put(this, Link("dx", "DX Cluster • $n", "Propagare live", { dxState }, { link != null }, { stop("Deconectat.") }, { connect(n, c, robots) }))
        link = me; draw(); me.open(n, c, if (robots) true else if (was) false else null) }
    private fun stop(s: String) { link?.close(); link = null; online = false; dxState = s; draw() }
    private fun feed() { if (tab != DX) return; filters.removeAllViews(); list.removeAllViews(); if (spots.isEmpty()) { if (online) ui.put(list, ui.text("Aștept anunțuri…", 14f).apply { tag = "prop:total" }, 4); return }
        val have = PropReports.bands.filter { b -> spots.any { it.band == b } }; if (band != null && band !in have) band = null; ui.rows(filters, (listOf(null) + have).map { b -> ui.chip("${b ?: "Toate"} (${spots.count { b == null || it.band == b }})", b == band) { band = b; rows = 10; feed() }.apply { tag = "prop:band:${b ?: "all"}" } }, 4, 6)
        val l = spots.filter { band == null || it.band == band }; ui.put(list, ui.text("${HfGuide.count(l.size, "Un anunț", "anunțuri")}, cel mai nou întâi · ore UTC", 14f).apply { tag = "prop:total" }, 4)
        l.take(rows).forEach { s -> ui.put(list, parts.option(if (s.auto) "signal" else "person", "${s.call} · ${HamBands.mhz(s.hz).replace('.', ',')} MHz", listOf(CallCountry.of(s.call), s.time, s.mode, "anunțat de ${s.by}", s.note).filter { it.isNotBlank() }.joinToString(" · "), "prop:dx:${s.call}") { announced(s) }, 6) }
        if (l.size > rows) ui.put(list, parts.link("Arată mai multe", "prop:more") { rows += 25; feed() }, 0) }
    private fun announced(s: DxSpot) { val names = arrayOf("Ascultă", "Caută indicativul"); TrDialog(a).setTitle("${s.call} · ${HamBands.mhz(s.hz).replace('.', ',')} MHz").setItems(names) { _, i -> ui.action("DX Cluster") { if (i == 1) lookup(s.call) else { val u = PropReports.tune(s.hz, s.mode); if (u.live != null) decode(u.hz, u.live) else listen(u.hz, u.rx) } } }.setNegativeButton("Închide", null).show() }

    /** Alerts: what to look for, how they sound, and one button that starts or stops them. */
    private fun watch() {
        if (closed || !::alerts.isInitialized) return; alerts.removeAllViews(); val on = PropWatch.enabled(a); val ready = PropStore.accepted(a) && square() != null; val at = PropWatch.last(a)
        ui.put(alerts, ui.text(if (!on) "Oprite. Pornite, te anunț când un indicativ urmărit este raportat în zona ta sau când apar distanțe mari pe benzile înalte, chiar dacă aplicația este închisă." else "Pornite · " + if (at == 0L) PropWatch.note(a).ifBlank { "aștept prima verificare" } else "verificat la ${SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(Date(at))}, ${PropWatch.note(a)}", 14.5f).apply { tag = "prop:al:state" }, 8)
        PropWatch.told(a)?.let { (t, w) -> ui.put(alerts, ui.text("Ultima alertă: $t, ${SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(Date(w))}", 14f).apply { tag = "prop:al:last" }, 8) }
        if (!AlertCenter.allowed(a)) { ui.put(alerts, ui.text("Android nu permite acum notificări pentru această aplicație.", 13f).apply { setTextColor(AppTheme.palette.warn) }, 2); ui.put(alerts, ui.button("Permite notificările", ButtonKind.NORMAL) { AlertCenter.ask(a) }.apply { tag = "prop:al:allow" }, 6) }
        val f = form.field(PropWatch.list(a).joinToString(", "), caps = true).apply { tag = "prop:al:calls"; hint = "K1ABC, 3Y0*" }; ui.labeled(alerts, "Indicative urmărite (cel mult ${PropWatch.MAX}; * înseamnă orice continuare)", f)
        fun keep(): Boolean { val (ok, bad) = PropWatch.calls(f.text.toString()); if (bad.isNotEmpty()) { f.error = "Nu înțeleg: ${bad.take(3).joinToString(", ")}"; f.requestFocus(); return false }; PropWatch.setCalls(a, ok); return true }
        ui.put(alerts, ui.button("Salvează indicativele", ButtonKind.NORMAL) { if (keep()) { form.toast("Salvat"); watch() } }.apply { tag = "prop:al:save" }, 8)
        ui.put(alerts, ui.text("Anunță distanțele mari pe", 13f), 2); val bands = PropWatch.chosen(a); ui.rows(alerts, PropWatch.bands.map { b -> ui.chip(b, b in bands) { if (keep()) { PropWatch.setBands(a, if (b in bands) bands - b else bands + b); watch() } }.apply { tag = "prop:al:band:$b" } }, 5, 8)
        for ((k, name) in listOf(AlertKind.PROP_DX to "Pentru indicative", AlertKind.PROP_OPEN to "Pentru distanțe mari")) { val now = AlertCenter.mode(a, k); ui.put(alerts, ui.text(name, 13f), 2); val row = ArrayList<Button>(); AlertCenter.modes.forEachIndexed { i, n -> row += ui.chip(n, i == now) { AlertCenter.set(a, k, i); row.forEachIndexed { j, b -> ui.mark(b, j == i) } }.apply { tag = "prop:al:${k.id}:$i" } }; ui.rows(alerts, row, 3, 8) }
        ui.put(alerts, ui.text((if (AlertCenter.nightSilent(a)) "Între 23:00 și 07:00 sunt fără sunet; se schimbă din Setări. " else "") + "Un indicativ este anunțat numai după două rapoarte care se potrivesc și cel mult o dată la 6 ore pe aceeași bandă. În DX Cluster, indicativele sunt urmărite cât timp ești conectat și pagina este deschisă.", 13f), 6)
        ui.put(alerts, ui.text("Verificarea se face cam la 15 minute; Android o poate întârzia când telefonul doarme, deci o deschidere scurtă poate fi pierdută. La pskreporter.info ajung pătratul tău și adresa IP, circa 4 MB pe zi dacă urmărești indicative, altfel mult sub 1 MB. Indicativele urmărite nu se trimit; sunt comparate pe telefon.", 13f), 8)
        if (!ready && !on) ui.put(alerts, ui.text("Pornește întâi „Zona mea”, cu butonul „Arată-mi”.", 14f, true).apply { tag = "prop:al:need" }, 6)
        else ui.rows(alerts, listOfNotNull(ui.button(if (on) "Oprește alertele" else "Pornește alertele", if (on) ButtonKind.NORMAL else ButtonKind.PRIMARY) { if (on) { PropWatch.enable(a, false); watch() } else if (keep()) { if (PropWatch.list(a).isEmpty() && PropWatch.chosen(a).isEmpty()) form.toast("Scrie un indicativ sau alege o bandă") else { PropWatch.enable(a, true); if (!AlertCenter.allowed(a)) AlertCenter.ask(a); now() } } }.apply { tag = "prop:al:on" },
            if (on) ui.button("Verifică acum", ButtonKind.NORMAL) { if (keep()) now() }.apply { tag = "prop:al:now" } else null), 2, 6)
    }
    private fun now() { watch(); PropWatch.check(a) { later { watch() } } }

    fun render() {
        ui.put(root, ui.text("Propagare live", 24f, true), 8); ui.rows(root, listOf("Zona mea", "Semnalul meu", "DX Cluster").mapIndexed { i, s -> ui.chip(s, i == tab) { if (tab != i) { tab = i; band = null; way = 0; chosen = null; rows = 10; result = null; links = emptyList(); error = null; refit = true; load() } }.apply { tag = "prop:tab:$i" }.also { tabs += it } }, 3, 8)
        top = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10)) }; ui.put(root, top, 10)
        val saved = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE); map = AprsMapView(a, { p -> links.firstOrNull { it.key == p.key }?.let { l -> ui.action("Propagare live") { choose(l) } } }, saved.getBoolean("mapOnline", false), MARKS)
        val f = MapFrame(a, ui, map, "Culoarea arată banda. Atinge un punct.", "Propagare live", false, { saved.edit().putBoolean("mapOnline", true).apply() }) { locate() }; mapView = f.view; ui.put(root, mapView, 8); mapView.layoutParams = mapView.layoutParams.apply { height = ui.dp(360) }
        card = CardLayout(a).apply { tag = "prop:card"; background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(10)) }; ui.put(root, card, 10); filters = parts.column(); ui.put(root, filters, 4); list = parts.column(); ui.put(root, list, 4)
        alerts = ui.foldCard(root, "Alerte", "prop-alerts"); watch()
        val h = ui.foldCard(root, "De unde vin datele", "prop-help"); ui.put(h, ui.text("Zona mea și Semnalul meu: PSK Reporter (pskreporter.info), unde stațiile raportează automat ce au decodat, mai ales în FT8. Multe legături pe o bandă înseamnă că este deschisă și folosită; o bandă fără rapoarte poate fi deschisă, dar goală.\n\nVocea nu apare: nimeni nu o raportează automat.\n\nDirecția și distanța sunt calculate din locatoare. „Posibil sporadic E” sau „posibil troposferic” este o presupunere după bandă și distanță, nu o măsurătoare.\n\nServerele Reverse Beacon Network sunt făcute să alimenteze nodurile DX Cluster, nu direct utilizatorii. De aceea anunțurile ei se văd prin DX Cluster, dacă nodul ales le are.\n\nAplicația nu trimite nicăieri ce auzi tu.", 14f), 4)
        ui.put(h, parts.link("Oprește PSK Reporter și șterge datele", "prop:off") { PropStore.accept(a, false); watch(); result = null; links = emptyList(); chosen = null; load() }, 0); BaseMap.load(a) {}; load()
    }
}
