package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/** What the panel shows, apart from its views. */
object AprsGlance {
    class Row(val key: String, val name: String, val facts: String, val at: Long)
    const val HOUR = 3_600_000L
    /** Stations of the last hour, the newest first. */
    fun stations(book: AprsBook, me: AprsPosition?, now: Long, most: Int = 12) = book.stations.entries.filter { now - it.value.time in 0..HOUR }.sortedByDescending { it.value.time }.take(most)
        .map { (k, s) -> Row(k, AprsMapPoint.label(s.packet), listOfNotNull(s.source, s.position?.let { p -> me?.let { AprsGeo.relation(it, p) } }).joinToString(" • "), s.time) }
    /** Messages for the owner, the newest first. Acknowledgements are not kept among them. */
    fun messages(book: AprsBook, most: Int = 5) = book.incoming.values.sortedByDescending { it.at }.take(most)
}

/** APRS beside another page: map, stations and messages from the common history. It opens no connection and transmits nothing; tracking and the SDR receiver bring the packets. */
class AprsWatch(private val a: Activity, private val root: LinearLayout, private val host: PaneHost) {
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); private val prefs = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)
    private var closed = false; private var here: Location? = null; private var waiting: LocateButton? = null; private var drawn = ""; private var marked = ""; private var fitted = false
    private lateinit var map: AprsMapView; private lateinit var state: android.widget.TextView; private lateinit var mail: LinearLayout; private lateinit var heard: LinearLayout; private lateinit var mailCard: LinearLayout
    private val finder = StationLocator(a, { l, new -> if (!closed) { here = l; if (new) waiting?.busy = false; marked = ""; draw(); map.centerOwn() } }) { why -> if (!closed) { waiting?.busy = false; Notice.makeText(a, why, Notice.LENGTH_LONG).show() } }
    private val tick = object : Runnable { override fun run() { if (closed) return; if (root.isAttachedToWindow && root.windowVisibility == View.VISIBLE) draw(); main.postDelayed(this, 2000) } }
    companion object { const val LOCATION = 8191 }

    fun render() {
        AprsStore.open(a); state = ui.text("", 13.5f).apply { tag = "watch:state" }; ui.put(root, state, 8)
        map = AprsMapView(a, { p -> if (!p.own) host.station(p.key) }, prefs.getBoolean("mapOnline", false))
        val f = MapFrame(a, ui, map, "Verde: internet • Portocaliu: RF • Albastru: eu", "Hartă APRS", false, { prefs.edit().putBoolean("mapOnline", true).apply() }) { b -> waiting = b; if (StationLocator.allowed(a)) { b.busy = true; finder.start() } else a.requestPermissions(StationLocator.permissions, LOCATION) }
        root.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp(330)).apply { bottomMargin = ui.dp(10) })
        mailCard = ui.card(root, "Mesaje primite"); mail = ui.col(); ui.put(mailCard, mail, 0); val c = ui.card(root, "Stații auzite în ultima oră"); heard = ui.col(); ui.put(c, heard, 0)
        ui.put(root, ui.text("Aici doar privești. Conectarea, mesajele noi și emisia se fac din pagina APRS.\n© OpenStreetMap contributors", 12f), 4); draw(); main.postDelayed(tick, 2000)
    }
    fun permissionResult(code: Int) { if (code != LOCATION || closed) return; val b = waiting ?: return; if (StationLocator.allowed(a)) { b.busy = true; finder.start() } else Notice.makeText(a, "Locația nu este permisă.", Notice.LENGTH_LONG).show() }
    fun close() { closed = true; finder.stop(); main.removeCallbacksAndMessages(null); if (::map.isInitialized) map.close() }

    private fun me(): AprsMapPoint? { val now = System.currentTimeMillis()
        (AprsTrackerState.freshFix() ?: here)?.let { return AprsMapPoint("own", "Eu • GPS", AprsPosition(it.latitude, it.longitude, '/', '>'), "GPS", it.time, true, AprsStore.book.own) }
        val l = Station.locator(a).takeIf { HamMath.validLocator(it) }?.let(HamMath::center) ?: return null; return AprsMapPoint("own", "Eu", AprsPosition(l.first, l.second, '/', '-'), "Locator", now, true) }
    private fun row(p: LinearLayout, title: String, facts: String, right: String, key: String, tap: () -> Unit) { val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(48); background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); isClickable = true; isFocusable = true; tag = key; setOnClickListener { ui.action("APRS", tap) } }
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; t.addView(ui.text(title, 14.5f, true, raw = true)); if (facts.isNotBlank()) t.addView(ui.text(facts, 13f, raw = true)); r.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); r.addView(ui.text(right, 12f).apply { setPadding(ui.dp(8), 0, 0, 0) }); ui.put(p, r, 2) }
    private fun draw() { val b = AprsStore.book; val now = System.currentTimeMillis(); val t = AprsTrackerState; val own = me()
        val s = if (t.active || t.starting) "Urmărire: ${t.status}" else if (SdrAprs.listening) "Pachetele sosesc prin receptorul SDR." else "Nu ascultă nimic acum. Pornește urmărirea din pagina APRS sau decodarea APRS din SDR."
        if (state.text.toString() != Tr.of(s)) state.text = s
        val mails = AprsGlance.messages(b); val rows = AprsGlance.stations(b, own?.pos, now)
        // Built again only when something differs, so that a row is not replaced under the finger.
        val key = mails.joinToString { "${it.from}${it.at}${AprsGeo.age(it.at, now)}" } + "|" + rows.joinToString { "${it.key}${it.facts}${AprsGeo.age(it.at, now)}" }
        if (key != drawn) { drawn = key; mail.removeAllViews(); mailCard.visibility = if (mails.isEmpty()) View.GONE else View.VISIBLE; mails.forEach { m -> row(mail, m.from, m.text, AprsGeo.age(m.at, now), "watch:mail:${m.from}") { host.write(m.from) } }
            heard.removeAllViews(); rows.forEach { r -> row(heard, r.name, r.facts, AprsGeo.age(r.at, now), "watch:heard:${r.key}") { host.station(r.key) } }; if (rows.isEmpty()) ui.put(heard, ui.text("Nicio stație în ultima oră."), 0) }
        val places = b.stations.entries.toList().asReversed().filter { now - it.value.time in 0..24 * AprsGlance.HOUR }; val hours = AprsTrack.hours(a); val sign = "$hours|${places.size}|${places.firstOrNull()?.value?.time}|${own?.pos}|${now / 60_000}"
        if (sign != marked) { marked = sign; map.setPoints(places.mapNotNull { (k, x) -> x.position?.let { AprsMapPoint(k, AprsMapPoint.label(x.packet), it, x.source, x.positionAt, trail = AprsTrack.since(b.trails[k].orEmpty(), hours, now)) } } + listOfNotNull(own)); if (!fitted && places.any { it.value.position != null }) { fitted = true; map.post { if (!closed) map.fit() } } }
    }
}
