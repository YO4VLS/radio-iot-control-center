package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*

/** Ships and aircraft received by the own radio, on a map and in words. Nothing is transmitted. */
class TrafficPanel(private val a: Activity, private val root: LinearLayout, private val receive: (Boolean, Boolean) -> String?) {
    companion object { /** What the page shows: ships, or aircraft. */ var ships = false; private var chosen: String? = null; private const val ROWS = 40; private const val EVERY = 1500L }
    private class Row(val view: View, val title: TextView, val detail: TextView)
    private val ui = PanelUi(a); private val parts = AprsPage(a, ui); private val main = Handler(Looper.getMainLooper()); private var closed = false; private var seen = -1L; private var fitted = false; private var rows = ROWS; private var fails = ""
    private var shown = emptyList<Craft>(); private val lines = LinkedHashMap<String, Row>(); private var cardText = ""; private var waiting: LocateButton? = null
    private lateinit var state: TextView; private lateinit var start: Button; private lateinit var bPlanes: Button; private lateinit var bShips: Button; private lateinit var map: AprsMapView; private lateinit var card: LinearLayout; private lateinit var list: LinearLayout; private lateinit var total: TextView
    private val finder = StationLocator(a, { l, _ -> if (!closed) { LabPanel.fixed = l.latitude to l.longitude; Traffic.book.here = LabPanel.fixed; waiting?.busy = false; draw(true); map.centerOwn() } }) { s -> if (!closed) { waiting?.busy = false; fails = s; draw(true) } }
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Nave și avioane") { draw(false) }; main.postDelayed(this, EVERY) } }

    fun close() { closed = true; main.removeCallbacksAndMessages(null); finder.stop(); if (::map.isInitialized) map.close() }
    private fun own() = LabPanel.fixed ?: Station.locator(a).takeIf { HamMath.validLocator(it) }?.let(HamMath::center)
    private fun running() = SdrPlayback.snapshot.let { it.active && it.config?.let { c -> if (ships) c.ais else c.adsb } == true }
    private fun side(v: Boolean) { if (ships == v) return; ships = v; chosen = null; fitted = false; rows = ROWS; fails = ""; draw(true) }
    private fun set(b: Button, s: String) { if (b.text.toString() != s) b.text = s }

    private fun draw(force: Boolean) {
        val now = System.currentTimeMillis(); val on = running(); shown = Traffic.book.list(ships, now); val placed = shown.filter { it.lat != null }
        val s = if (on) (if (ships) "Ascult navele pe AIS 1 și AIS 2." else "Ascult avioanele pe 1090 MHz.") + (if (shown.isEmpty()) " Încă nu s-a auzit nimic." else "") else fails.ifEmpty { if (SdrPlayback.snapshot.active) "Receptorul ascultă altceva acum. Pornirea de aici îl mută." else "Recepția este oprită." }
        if (state.text.toString() != s) state.text = s; set(start, if (on) "■ Oprește" else if (ships) "▶ Ascultă navele" else "▶ Ascultă avioanele"); ui.mark(bPlanes, !ships); ui.mark(bShips, ships)
        val revision = Traffic.book.revision; if (!force && revision == seen && shown.size == lines.size) { times(now); return }; seen = revision
        val o = own(); map.setPoints(placed.map { c -> AprsMapPoint(c.id, c.title, AprsPosition(c.lat!!, c.lon!!, '/', c.glyph, course = c.course?.toInt(), speedKnots = c.speed?.toInt(), at = c.placeAt), "RF", c.placeAt, trail = c.trail, tint = if (c.alarm != null) 0xffff6e6e.toInt() else if (c.ship) 0xff4dd0e1.toInt() else 0xffffbd5b.toInt()) } +
            listOfNotNull(o?.let { AprsMapPoint("me", "Eu", AprsPosition(it.first, it.second, '/', '-'), "eu", now, own = true) }))
        if (!fitted && placed.isNotEmpty()) { fitted = true; map.fit() }
        total.text = (if (ships) "Nave și marcaje: ${shown.size}" else "Avioane: ${shown.size}") + " • cu poziție: ${placed.size}"; total.visibility = if (shown.isEmpty()) View.GONE else View.VISIBLE
        val top = shown.take(rows); if (top.map { it.id } != lines.keys.toList()) { list.removeAllViews(); lines.clear(); for (c in top) { val r = row(c); lines[c.id] = r; ui.put(list, r.view, 6) }; if (shown.size > rows) ui.put(list, parts.link("Arată mai multe", "traffic:more") { rows += ROWS; draw(true) }, 0) }
        times(now); details(now)
    }
    private fun times(now: Long) { val o = own(); for (c in shown) lines[c.id]?.let { r -> val t = c.title; if (r.title.text.toString() != t) r.title.text = t; r.title.setTextColor(if (c.alarm != null) AppTheme.palette.warn else ui.fg)
        val km = if (o != null && c.lat != null) "${AprsProtocol.distance(o.first, o.second, c.lat, c.lon!!).let { if (it < 10) String.format(java.util.Locale.US, "%.1f", it).replace('.', ',') else it.toInt().toString() }} km ${AprsGeo.compass(AprsGeo.bearing(o.first, o.second, c.lat, c.lon))}" else null
        val d = listOfNotNull(c.alarm, Traffic.line(c).takeIf { it.isNotEmpty() }, km, AprsTalk.heard(c.last, now)).joinToString(" • "); if (r.detail.text.toString() != d) r.detail.text = d } }
    private fun row(c: Craft): Row { val t = ui.text(c.title, 16f, true, raw = true); val d = ui.text("", 13.5f)
        val v = parts.column().apply { background = ui.ripple(ui.surface, 14, ui.stroke); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); minimumHeight = ui.dp(56); isClickable = true; isFocusable = true; tag = "traffic:row:${c.id}"; addView(t); addView(d); setOnClickListener { ui.action("Nave și avioane") { choose(c.id, true) } } }; return Row(v, t, d) }
    private fun choose(id: String, move: Boolean) { chosen = id; if (move) map.show(id); cardText = ""; details(System.currentTimeMillis()); main.post { if (!closed) card.requestRectangleOnScreen(android.graphics.Rect(0, 0, card.width, card.height), false) } }

    private fun details(now: Long) { val c = shown.firstOrNull { it.id == chosen }; card.visibility = if (c == null) View.GONE else View.VISIBLE; if (c == null) { cardText = ""; return }
        val f = ArrayList<Pair<String, String>>(); if (c.kind.isNotBlank()) f += "Fel" to c.kind; if (c.ship) { f += "MMSI" to c.id; AisWords.country(c.id)?.let { f += "Țara înregistrării" to java.util.Locale("", it).getDisplayCountry(Tr.locale) } } else f += "Adresă ICAO" to c.id
        if (c.ground) f += "Unde este" to "la sol"; f += c.facts; if (c.lat != null) { f += "Poziție" to String.format(java.util.Locale.US, "%.5f, %.5f", c.lat, c.lon); f += "Poziție primită" to AprsTalk.heard(c.placeAt, now) }
        f += "Canal" to c.channels.joinToString("\n") { TrafficBook.channel(it) }; f += "Mesaje primite" to "${c.count}"; f += "Prima auzire" to AprsTalk.heard(c.first, now); val words = c.title + c.alarm + f; if (words == cardText) return; cardText = words
        card.removeAllViews(); val head = parts.line(); head.addView(ui.text(c.title, 20f, true, raw = true).apply { tag = "traffic:name" }, LinearLayout.LayoutParams(0, -2, 1f)); head.addView(parts.icon("close", "Închide fișa", "traffic:close", ui.muted) { chosen = null; details(System.currentTimeMillis()) }); ui.put(card, head, 2)
        c.alarm?.let { ui.put(card, ui.text(it, 16f, true).apply { setTextColor(AppTheme.palette.warn); tag = "traffic:alarm" }, 6) }
        for ((k, v) in f) { val l = parts.line(); l.addView(ui.text(k, 13.5f), LinearLayout.LayoutParams(0, -2, .42f)); l.addView(ui.text(v, 14.5f).apply { setTextColor(ui.fg); setTextIsSelectable(true) }, LinearLayout.LayoutParams(0, -2, .58f)); ui.put(card, l, 4) }
        ui.rows(card, listOf(ui.button("Pe hartă", ButtonKind.NORMAL) { if (!map.show(c.id)) Notice.makeText(a, "Nu a transmis încă poziția.", Notice.LENGTH_SHORT).show() }.apply { tag = "traffic:show" }, ui.button("Traseu", ButtonKind.NORMAL) { if (!map.fitTrail(c.id)) Notice.makeText(a, "Traseul apare după mai multe poziții.", Notice.LENGTH_SHORT).show() }.apply { tag = "traffic:trail" }), 2, 2) }

    fun render() {
        ui.put(root, ui.text("Nave și avioane", 24f, true), 8); bPlanes = ui.chip("Avioane") { side(false) }.apply { tag = "traffic:planes" }; bShips = ui.chip("Nave") { side(true) }.apply { tag = "traffic:ships" }; ui.rows(root, listOf(bPlanes, bShips), 2, 4)
        state = ui.text("", 14.5f).apply { tag = "traffic:state" }; ui.put(root, state, 6); start = ui.button("▶ Ascultă avioanele", ButtonKind.PRIMARY) { val on = running(); fails = receive(!on, ships).orEmpty(); draw(true) }.apply { tag = "traffic:start" }; ui.put(root, start, 8)
        val saved = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE); map = AprsMapView(a, { p -> if (p.key != "me") choose(p.key, false) }, saved.getBoolean("mapOnline", false), 500)
        val f = MapFrame(a, ui, map, "Portocaliu: avioane • Turcoaz: nave • Roșu: alarmă", "Nave și avioane", false, { saved.edit().putBoolean("mapOnline", true).apply() }) { b -> if (!map.centerOwn()) { if (StationLocator.allowed(a)) { waiting = b; b.busy = true; finder.start() } else Notice.makeText(a, "Locația nu este permisă. Scrie locatorul în Setări.", Notice.LENGTH_LONG).show() } }
        f.view.tag = "traffic:map"; ui.put(root, f.view, 8); f.view.layoutParams = f.view.layoutParams.apply { height = ui.dp(400) }
        card = CardLayout(a).apply { tag = "traffic:card"; background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(12), ui.dp(16), ui.dp(10)) }; ui.put(root, card, 10); total = ui.text("", 14f).apply { tag = "traffic:total" }; ui.put(root, total, 6); list = parts.column(); ui.put(root, list, 4)
        val c = ui.foldCard(root, "Ce se vede aici și ce nu", "traffic-help")
        ui.put(c, ui.text("Apar numai navele și avioanele pe care le aude receptorul tău acum. Lista nu este completă și nu se cere nimic de pe internet.", 13.5f), 6)
        ui.put(c, ui.text("Un avion apare pe hartă după două mesaje de poziție apropiate în timp. Unele avioane nu își transmit poziția. O navă își transmite numele și destinația la câteva minute, deci detaliile apar treptat.", 13.5f), 6)
        ui.put(c, ui.text("Numele, destinația și starea unei nave sunt scrise de echipaj și pot fi greșite. Datele nu sunt pentru navigație sau pentru evitarea coliziunilor.", 13.5f), 6)
        ui.put(c, ui.text("Un avion dispare din listă după 10 minute fără semnal, o navă după o oră. Pentru avioane ajută o antenă pentru 1090 MHz cu vedere spre cer, iar pentru nave una pentru 162 MHz, aproape de apă.", 13.5f), 0)
        ui.rows(root, listOf(parts.link("Golește lista", "traffic:clear") { Traffic.book.clear(ships); chosen = null; draw(true) }), 1, 4)
        BaseMap.load(a) { if (!closed) map.invalidate() }; draw(true); main.postDelayed(tick, EVERY)
    }
}
