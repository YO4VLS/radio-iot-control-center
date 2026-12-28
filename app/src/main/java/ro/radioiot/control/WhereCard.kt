package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Words of the "Unde sunt" card, without any view. */
object WhereText {
    fun title(locator: String, mode: PlaceMode, places: List<Qth>): String = locator + (places.firstOrNull { it.locator == locator }?.let { " • ${it.name}" } ?: when { mode == PlaceMode.TYPED -> " • pus manual"; places.isNotEmpty() -> " • Pe drum"; else -> "" })
    /** The satellite height differs from the one on maps by tens of metres (about 40 m in Romania), so it is marked. */
    fun height(metres: Double?, sea: Boolean) = metres?.let { "Altitudine ${it.roundToInt()} m" + if (sea) "" else " (GPS, poate diferi de hartă cu zeci de metri)" }
    fun sun(now: Long, lat: Double, lon: Double, zone: TimeZone): String { val f = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = zone }; val l = SunMath.crossings(now, lat, lon)
        return if (l.isEmpty()) (if (SunMath.elevation(now, lat, lon) > 0) "Soarele nu apune în următoarele 24 de ore" else "Soarele nu răsare în următoarele 24 de ore") else l.take(2).joinToString(" • ") { (t, up) -> (if (up) "Răsărit " else "Apus ") + f.format(Date(t)) } }
}

/** Home page card: the place used by the application, height, sun and the nearest repeater. */
class WhereCard(private val a: Activity, private val ui: PanelUi, parent: LinearLayout, private val open: (String) -> Unit, private val ask: () -> Unit) {
    private val main = Handler(Looper.getMainLooper()); private val box = ui.foldCard(parent, "Unde sunt", "home-place", open = true)
    private val title = ui.text("", 20f, true).apply { tag = "where:title" }; private val about = ui.text("", 14f).apply { tag = "where:about" }
    private val near = ui.button("", ButtonKind.NORMAL) { HamToolsPanel.near = true; open("Unelte radioamator") }.apply { tag = "where:repeater"; gravity = Gravity.START or Gravity.CENTER_VERTICAL }
    private val portable = ui.button("Repetoare din portabil", ButtonKind.NORMAL) { HamToolsPanel.portable = true; open("Unelte radioamator") }.apply { tag = "where:portable" }
    private val modes = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; private var chips: PlaceChips? = null; private var built: String? = null
    private var seen = ""; private var busy = false; private var born = 0
    private val tick = object : Runnable { override fun run() { if (!box.isAttachedToWindow && born++ > 5) return; if (box.isAttachedToWindow) ui.action("Unde sunt") { show() }; main.postDelayed(this, 2000) } }
    init { ui.put(box, title, 2); ui.put(box, about, 6); ui.put(box, near, 6); ui.put(box, portable, 6); ui.put(box, modes, 0); show(); main.postDelayed(tick, 500) }

    private fun controls(known: Boolean) {
        val key = "$known|${OwnPlace.qths(a)}|${StationLocator.allowed(a)}|${OwnPlace.mode(a) == PlaceMode.TYPED}"; if (key != built) { built = key; modes.removeAllViews(); chips = null
            val again = { seen = ""; built = null; show() }; val typed = OwnPlace.mode(a) == PlaceMode.TYPED
            if (!StationLocator.allowed(a)) ui.put(modes, ui.button("Permite poziția", if (known) ButtonKind.NORMAL else ButtonKind.PRIMARY) { ask() }.apply { tag = "where:ask" }, 4)
            else if (typed) ui.put(modes, ui.button("Ia locatorul automat", ButtonKind.PRIMARY) { OwnPlace.setMode(a, PlaceMode.AUTO); again() }.apply { tag = "where:auto" }, 4)
            if (OwnPlace.qths(a).isNotEmpty()) chips = PlaceChips(a, ui, modes, "where", ask, again)
            ui.put(modes, ui.button("Adaugă QTH", ButtonKind.NORMAL) { QthDialog.open(a, ui, null, again) }.apply { tag = "where:add" }, 0) }
        chips?.mark()
    }
    private fun show() {
        val spot = OwnPlace.position(a); controls(spot != null); portable.visibility = if (spot == null) View.GONE else View.VISIBLE
        if (spot == null) { title.text = "Locul tău nu este cunoscut"; about.text = if (StationLocator.allowed(a) && OwnPlace.following(a)) "Caut poziția telefonului…" else "Permite poziția sau scrie locatorul în Setări."; near.visibility = View.GONE; return }
        val mode = OwnPlace.mode(a); val loc = Station.locator(a); title.text = WhereText.title(loc, mode, OwnPlace.qths(a))
        val key = "$spot|$mode|$loc|${System.currentTimeMillis() / 60_000}"; if (key == seen || busy) return; seen = key; busy = true; val h = OwnPlace.here?.takeIf { OwnPlace.following(a) }
        BaseMap.load(a) { Thread { val now = System.currentTimeMillis()
            val town = runCatching { MetPlace.name(BaseMap.data?.let(MetPlace::towns).orEmpty(), spot.first, spot.second) }.getOrNull()
            val sun = runCatching { WhereText.sun(now, spot.first, spot.second, TimeZone.getDefault()) }.getOrNull(); val r = runCatching { Repeater.near(Repeater.load(a), spot, 1).firstOrNull() }.getOrNull()
            main.post { busy = false; if (a.isDestroyed) return@post; about.text = listOfNotNull(town, WhereText.height(h?.height, h?.sea == true), sun).joinToString("\n")
                near.text = r?.let { "Cel mai apropiat repetor\n" + it.nearLine(spot, SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(now))) } ?: Repeater.NONE; near.visibility = View.VISIBLE } }.start() }
    }
}

/** "Automat", "Pe drum" and one choice for every saved place. */
class PlaceChips(private val a: Activity, private val ui: PanelUi, box: LinearLayout, prefix: String, ask: () -> Unit, changed: () -> Unit) {
    private val modes = PlaceMode.choices.map { m -> m to ui.chip(m.title) { OwnPlace.setMode(a, m); if (!StationLocator.allowed(a)) ask(); changed() }.apply { tag = "$prefix:${m.name}" } }
    private val fixed = OwnPlace.qths(a).mapIndexed { i, q -> q to ui.chip(q.name) { OwnPlace.fix(a, q); changed() }.apply { tag = "$prefix:qth:$i"; contentDescription = "${q.name}, locator fix ${q.locator}" } }
    init { ui.rows(box, modes.map { it.second } + fixed.map { it.second }, 3, 4); mark() }
    fun mark() { val m = OwnPlace.mode(a); val now = Station.locator(a); modes.forEach { (k, b) -> ui.mark(b, k == m) }; fixed.forEach { (q, b) -> ui.mark(b, m == PlaceMode.HOME && q.locator == now) } }
}

/** Adds or changes one of the places. */
object QthDialog {
    fun open(a: Activity, ui: PanelUi, at: Int?, done: () -> Unit) {
        val all = OwnPlace.qths(a); val old = at?.let { all.getOrNull(it) ?: return }; val form = PanelForm(a, ui)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        val name = form.field(old?.name ?: if (all.isEmpty()) "Acasă" else "") {}.apply { tag = "qth:name" }; val loc = form.field(old?.locator.orEmpty(), caps = true) {}.apply { tag = "qth:locator" }; val note = ui.text("", 13f).apply { tag = "qth:note" }
        ui.labeled(box, "Nume", name, "De exemplu Acasă, Cabană, Radioclub."); ui.labeled(box, "Locator", loc, "Cu 6 sau 8 caractere. Cu 8 caractere locul este știut la câteva sute de metri.")
        if (StationLocator.allowed(a)) ui.put(box, ui.button("Aici, din poziția telefonului", ButtonKind.NORMAL) { OwnPlace.precise(a) { loc.setText(it) } }.apply { tag = "qth:here" }, 4)
        ui.put(box, note, 0)
        val b = AlertDialog.Builder(a).setTitle(if (old == null) "Adaugă QTH" else "Schimbă QTH").setView(android.widget.ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Salvează", null)
        if (old != null) b.setNeutralButton("Șterge") { _, _ -> AlertDialog.Builder(a).setTitle("Ștergi ${old.name}?").setMessage("Se șterge numai locul salvat. Jurnalul de legături rămâne.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> OwnPlace.saveQths(a, all - old, old to null); done() }.show() }
        val d = b.create(); d.show()
        // The window stays open while something is wrong, so nothing typed is lost.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { val q = Qth(name.text.toString().trim(), loc.text.toString().trim().uppercase(Locale.ROOT)); val w = OwnPlace.wrong(all, q, at)
            if (w != null) note.text = w else { OwnPlace.saveQths(a, if (at == null) all + q else all.mapIndexed { i, x -> if (i == at) q else x }, old?.let { it to q }); d.dismiss(); done() } }
    }
}

/** The saved places and the choice between them and the road, in Settings. */
class HomePlaceCard(private val a: Activity, private val ui: PanelUi, root: LinearLayout, private val ask: () -> Unit, private val changed: () -> Unit) {
    private val c = ui.card(root, "QTH-urile mele"); private val state = ui.text("", 13f).apply { tag = "set:mode:state" }; private val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; private var chips: PlaceChips? = null
    init { ui.put(c, ui.text("Salvează locurile din care lucrezi. Pe „Automat”, aplicația îl recunoaște singură pe cel în care te afli.", 13f), 6); ui.put(c, list, 0); ui.put(c, state, 0); draw() }
    private fun draw() { list.removeAllViews(); val again = { draw(); changed() }
        OwnPlace.qths(a).forEachIndexed { i, q -> ui.put(list, ui.button("${q.name} • ${q.locator}", ButtonKind.NORMAL) { QthDialog.open(a, ui, i, again) }.apply { tag = "set:qth:$i"; gravity = Gravity.START or Gravity.CENTER_VERTICAL; contentDescription = "Schimbă ${q.name}, ${q.locator}" }, 4) }
        ui.put(list, ui.button("Adaugă QTH", ButtonKind.NORMAL) { QthDialog.open(a, ui, null, again) }.apply { tag = "set:qth:add" }, 8); ui.put(list, ui.text("Ce locator folosesc", 13f), 2); chips = PlaceChips(a, ui, list, "set:mode", ask, again); show() }
    fun show() { chips?.mark(); state.text = OwnPlace.mode(a).detail }
}
