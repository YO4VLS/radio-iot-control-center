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
    fun title(locator: String, mode: PlaceMode, home: String, atHome: Boolean) = locator + when { atHome -> " • Acasă"; mode == PlaceMode.TYPED -> " • scris de tine"; home.isNotBlank() -> " • Pe drum"; else -> "" }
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
    private val modes = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; private var chips: List<Pair<PlaceMode, Button>> = emptyList(); private var built: String? = null
    private var seen = ""; private var busy = false; private var born = 0
    private val tick = object : Runnable { override fun run() { if (!box.isAttachedToWindow && born++ > 5) return; if (box.isAttachedToWindow) ui.action("Unde sunt") { show() }; main.postDelayed(this, 2000) } }
    init { ui.put(box, title, 2); ui.put(box, about, 6); ui.put(box, near, 6); ui.put(box, modes, 0); show(); main.postDelayed(tick, 500) }

    private fun controls(known: Boolean) {
        val home = OwnPlace.home(a); val key = "$known|${home.isNotBlank()}|${StationLocator.allowed(a)}"; if (key != built) { built = key; modes.removeAllViews(); chips = emptyList()
            if (home.isNotBlank()) { chips = PlaceMode.choices.map { m -> m to ui.chip(m.title) { OwnPlace.setMode(a, m); if (m != PlaceMode.HOME && !StationLocator.allowed(a)) ask(); seen = ""; show() }.apply { tag = "where:${m.name}" } }; ui.rows(modes, chips.map { it.second }, 3, 0) }
            else if (!StationLocator.allowed(a)) ui.put(modes, ui.button("Permite poziția", if (known) ButtonKind.NORMAL else ButtonKind.PRIMARY) { ask() }.apply { tag = "where:ask" }, 0)
            else ui.put(modes, ui.button("Aici este acasă", ButtonKind.NORMAL) { OwnPlace.askHome(a) { seen = ""; show() } }.apply { tag = "where:home" }, 0) }
        val now = OwnPlace.mode(a); chips.forEach { (m, b) -> ui.mark(b, m == now) }
    }
    private fun show() {
        val spot = OwnPlace.position(a); controls(spot != null); near.visibility = if (spot == null) View.GONE else near.visibility
        if (spot == null) { title.text = "Locul tău nu este cunoscut"; about.text = if (StationLocator.allowed(a) && OwnPlace.following(a)) "Caut poziția telefonului…" else "Permite poziția sau scrie locatorul în Setări."; near.visibility = View.GONE; return }
        val mode = OwnPlace.mode(a); val home = OwnPlace.home(a); val loc = Station.locator(a); title.text = WhereText.title(loc, mode, home, home.isNotBlank() && loc == home)
        val key = "$spot|$mode|$loc|${System.currentTimeMillis() / 60_000}"; if (key == seen || busy) return; seen = key; busy = true; val h = OwnPlace.here?.takeIf { OwnPlace.following(a) }
        BaseMap.load(a) { Thread { val now = System.currentTimeMillis()
            val town = runCatching { MetPlace.name(BaseMap.data?.let(MetPlace::towns).orEmpty(), spot.first, spot.second) }.getOrNull()
            val sun = runCatching { WhereText.sun(now, spot.first, spot.second, TimeZone.getDefault()) }.getOrNull(); val r = runCatching { Repeater.near(Repeater.load(a), spot, 1).firstOrNull() }.getOrNull()
            main.post { busy = false; if (a.isDestroyed) return@post; about.text = listOfNotNull(town, WhereText.height(h?.height, h?.sea == true), sun).joinToString("\n")
                near.text = r?.let { "Cel mai apropiat repetor\n" + it.nearLine(spot, SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date(now))) } ?: Repeater.NONE; near.visibility = View.VISIBLE } }.start() }
    }
}

/** The home place and the choice between home and the road, in Settings. */
class HomePlaceCard(private val a: Activity, private val ui: PanelUi, root: LinearLayout, private val ask: () -> Unit, private val changed: () -> Unit) {
    private val c = ui.card(root, "Acasă și pe drum"); private val state = ui.text("", 13f).apply { tag = "set:mode:state" }; private var own = false
    private val field = PanelForm(a, ui).field(OwnPlace.home(a), caps = true) { t -> if (!own) { val v = t.trim().uppercase(Locale.ROOT); if (v.isEmpty() || OwnPlace.validHome(v)) { OwnPlace.setHome(a, v); changed() }; show(v) } }.apply { tag = "set:home" }
    private val chips = PlaceMode.choices.map { m -> m to ui.chip(m.title) { if (OwnPlace.home(a).isBlank() && m != PlaceMode.ROAD) { state.text = "Completează întâi locatorul de acasă."; return@chip }; OwnPlace.setMode(a, m); if (m != PlaceMode.HOME && !StationLocator.allowed(a)) ask(); changed(); show() }.apply { tag = "set:mode:${m.name}" } }
    init {
        ui.labeled(c, "Locatorul de acasă", field, "Cu 6 sau 8 caractere, de exemplu KN34AB sau KN34AB12. Cu 8 caractere locul este știut la câteva sute de metri.")
        ui.put(c, ui.button("Aici este acasă", ButtonKind.NORMAL) { if (!StationLocator.allowed(a)) ask() else OwnPlace.askHome(a) { own = true; try { field.setText(OwnPlace.home(a)) } finally { own = false }; changed(); show() } }.apply { tag = "set:here" }, 6)
        ui.rows(c, chips.map { it.second }, 3, 4); ui.put(c, state, 0); show()
    }
    fun show(typed: String = field.text.toString().trim().uppercase(Locale.ROOT)) { val m = OwnPlace.mode(a); chips.forEach { (k, b) -> ui.mark(b, k == m) }
        state.text = if (typed.isNotEmpty() && !OwnPlace.validHome(typed)) "Locator de acasă incomplet. Exemplu: KN34AB sau KN34AB12." else m.detail }
}
