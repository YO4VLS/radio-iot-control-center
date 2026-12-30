package ro.radioiot.control

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView

/** A page, the module beside it and the share of the width given to that module. */
data class Workspace(val id: String, val name: String, val main: String, val side: String, /** Thousandths of the width. */ val share: Int = SideLayout.SHARE) {
    fun store() = "$main|$side|$share"
}

/** Which module may stand beside the open page, and how wide. Widths are in dp, already divided by the text scale. */
object SideLayout {
    const val STATE = "Stare"
    /** Narrowest page and narrowest side module; GRIP is the bar between them. */
    const val MAIN = 560; const val SIDE = 320; const val GRIP = 16; const val SHARE = 380
    /** Only modules whose connection lives apart from the page, and which cannot transmit by radio, write a firmware or use the SDR. */
    val modules = listOf(STATE, "Home Assistant", "MQTT", "USB Serial", "Consolă TCP", "Caută indicativ")
    val workspaces = listOf(
        Workspace("radio", "Radio", "SDR", STATE), Workspace("prog", "Programare", "Radio Manager", "USB Serial"), Workspace("rf", "Laborator RF", "Instrumente RF", STATE),
        Workspace("home", "Casă inteligentă", "Home Assistant", "MQTT"), Workspace("diag", "Diagnostic", "Rețea", STATE))
    /** Below this width a graph or a map stands above its controls, not beside them. */
    const val SPLIT = 760
    /** Width left for the page while a module stands beside it; null without one. */
    @Volatile var room: Int? = null
    fun split(usual: Boolean) = usual && (room ?: SPLIT) >= SPLIT
    fun fits(area: Int) = area >= MAIN + GRIP + SIDE
    /** Null when nothing is chosen, when there is no room or when that module is already the open page. */
    fun shown(chosen: String?, page: String, wide: Boolean, area: Int) = chosen?.takeIf { wide && fits(area) && it in modules && it != page }
    fun limit(area: Int, width: Int) = width.coerceIn(SIDE, maxOf(SIDE, area - GRIP - MAIN))
    fun width(area: Int, share: Int) = limit(area, Math.round(area * share / 1000f))
    fun share(area: Int, width: Int) = Math.round(limit(area, width) * 1000f / area.coerceAtLeast(1))
    /** The owner's own arrangement, or the initial one when the stored text no longer fits this version. */
    fun read(w: Workspace, stored: String?, known: (String) -> Boolean): Workspace { val p = stored?.split('|') ?: return w; val n = p.getOrNull(2)?.toIntOrNull()
        return if (p.size == 3 && n != null && n in 100..900 && known(p[0]) && p[1] in modules && p[0] != p[1]) w.copy(main = p[0], side = p[1], share = n) else w }
}

/** Content of the side module; cards remember there under its own name whether they are folded. */
class PaneBody(c: Context, val page: String) : ResponsiveColumn(c)

/** One module beside the open page. It stays as it is while the page changes. */
class SidePane(private val a: Activity, val name: String, val face: String, private val open: (String) -> Unit, choose: () -> Unit, shut: () -> Unit) {
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); private var stop: () -> Unit = {}
    private val body = PaneBody(a, name).apply { setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(18)) }
    val view = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "side:pane" }

    init {
        fun tool(icon: String, label: String, key: String, tap: () -> Unit) = LinearLayout(a).apply { gravity = Gravity.CENTER; background = ui.ripple(android.graphics.Color.TRANSPARENT, 14); isClickable = true; isFocusable = true; contentDescription = label; tooltipText = label; tag = key
            addView(ModuleIcon(a, icon, ui.muted), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20))); setOnClickListener { ui.action("Panou alăturat", tap) } }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = ui.shape(ui.surface, 14, ui.stroke); setPadding(ui.dp(12), 0, ui.dp(4), 0) }
        head.addView(ui.text(name, 15f, true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; tag = "side:name" }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(tool("split", "Alege modulul alăturat", "side:choose", choose), LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        if (name != SideLayout.STATE) head.addView(tool("full", "Deschide ca pagină", "side:open") { open(name) }, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        head.addView(tool("close", "Închide panoul alăturat", "side:close", shut), LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        Tr.dress(head); view.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(6) })
        view.addView(ScrollView(a).apply { isFillViewport = true; addView(body); isScrollbarFadingEnabled = true; scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY }, LinearLayout.LayoutParams(-1, 0, 1f)); draw() }

    private fun draw() { runCatching { stop() }; stop = {}; body.removeAllViews()
        try { when (name) {
            SideLayout.STATE -> state()
            "Home Assistant" -> HaPanel(a, body) { draw() }.also { stop = it::close; it.render() }
            "MQTT" -> MqttPanel(a, body).also { stop = it::close; it.render() }
            "USB Serial" -> UsbSerialPanel(a, body).also { stop = it::close; it.render() }
            "Consolă TCP" -> TcpPanel(a, body).also { stop = it::close; it.render() }
            "Caută indicativ" -> CallPage(a, body) { call -> CallLookup(a, { open("APRS") }, { open("APRS") }).open(call, true) }.render()
        }; Tr.dress(body) } catch (e: Exception) { CrashJournal.record(a, "Panou alăturat: $name", e); runCatching { stop() }; stop = {}; body.removeAllViews(); ui.put(body, ui.text("Modulul nu a putut fi afișat aici. Detaliile sunt în jurnalul local.")) } }

    /** Receiver, tracker, connections and the last APRS stations heard. It only reads and stops; it never starts a transmission. */
    private fun state() {
        AprsStore.open(a); val links = LinkList.Rows(a, ui.col().also { ui.put(ui.card(body, "Conexiuni"), it, 0) }, "", open); val heard = ui.card(body, "Stații APRS auzite recent")
        val lines = List(8) { ui.text("", 14f, raw = true).also { v -> v.fontFeatureSettings = "tnum"; ui.put(heard, v, 4) } }; val none = ui.text("Nicio stație în ultima oră."); ui.put(heard, none, 4)
        val tick = object : Runnable { override fun run() {
            if (body.windowVisibility == View.VISIBLE || !body.isAttachedToWindow) { links.draw(); val now = System.currentTimeMillis(); val l = AprsStore.book.stations.values.filter { now - it.time in 0..3_600_000L }.sortedByDescending { it.time }.take(lines.size)
                lines.forEachIndexed { i, v -> val s = l.getOrNull(i); v.visibility = if (s == null) View.GONE else View.VISIBLE; if (s != null) { val t = "${s.packet.source}  •  ${Tr.of(AprsGeo.age(s.time, now))}"; if (v.text.toString() != t) v.text = t } }
                none.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE }
            main.postDelayed(this, 1000) } }
        stop = { main.removeCallbacks(tick) }; tick.run() }

    /** Takes the pane out of the old window frame without letting its views release what they hold. */
    fun detach() { val was = PageKeep.moving; try { PageKeep.moving = true; (view.parent as? ViewGroup)?.removeView(view) } finally { PageKeep.moving = was } }
    fun close() { runCatching { stop() }.onFailure { CrashJournal.record(a, "Panou alăturat: $name", it as? Exception ?: Exception(it)) }; stop = {}; (view.parent as? ViewGroup)?.removeView(view) }
}

/** The bar between the page and the side module: dragged with a finger or a mouse, or moved with the arrow keys. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class SideGrip(c: Context, private val unit: Float, private val area: Int, private val pane: View, share: Int, private val color: Int, private val done: (Int) -> Unit) : View(c) {
    private var x0 = 0f; private var from = 0; private var now = SideLayout.width(area, share); private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    init { tag = "side:grip"; isFocusable = true; isClickable = true; contentDescription = Tr.of("Lățimea panoului alăturat: trage sau folosește săgețile"); pointerIcon = PointerIcon.getSystemIcon(c, PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW) }
    private fun set(width: Int) { now = SideLayout.limit(area, width); pane.layoutParams = pane.layoutParams.apply { this.width = (now * unit + .5f).toInt() } }
    private fun end() = done(SideLayout.share(area, now))
    override fun onTouchEvent(e: MotionEvent): Boolean { when (e.actionMasked) {
        MotionEvent.ACTION_DOWN -> { x0 = e.rawX; from = now; parent?.requestDisallowInterceptTouchEvent(true); isPressed = true; invalidate() }
        MotionEvent.ACTION_MOVE -> set(from + ((x0 - e.rawX) / unit).toInt())
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { isPressed = false; invalidate(); if (now != from) end() } }; return true }
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean { val by = when (code) { KeyEvent.KEYCODE_DPAD_LEFT -> 40; KeyEvent.KEYCODE_DPAD_RIGHT -> -40; else -> 0 }
        if (by == 0 || e.isAltPressed) return super.onKeyDown(code, e); set(now + by); end(); return true }
    override fun onFocusChanged(on: Boolean, d: Int, r: android.graphics.Rect?) { super.onFocusChanged(on, d, r); invalidate() }
    override fun onDraw(c: android.graphics.Canvas) { pen.color = color; pen.alpha = if (isPressed || isFocused || isHovered) 255 else 110; val w = 4 * unit; val h = 56 * unit; c.drawRoundRect((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2, w, w, pen) }
    override fun onHoverChanged(hovered: Boolean) { super.onHoverChanged(hovered); invalidate() }
}

/** Choice of a workspace or of a single module beside the page. */
object SideMenu {
    fun show(a: Activity, side: String?, current: Workspace?, own: Boolean, use: (Workspace) -> Unit, pick: (String?) -> Unit, keep: () -> Unit, reset: () -> Unit) {
        val ui = PanelUi(a); val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)); tag = "side:menu" }
        val d = TrDialog(a).setTitle("Spații de lucru").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).create()
        ui.put(box, ui.text("Un spațiu de lucru deschide o pagină și un modul alături. Conexiunile rămân cum sunt; nimic nu pornește singur."), 8)
        ui.rows(box, SideLayout.workspaces.map { w -> ui.chip(w.name, w.id == current?.id) { d.dismiss(); use(w) }.apply { tag = "side:space:${w.id}" } }, 2)
        ui.put(box, ui.text("Modulul alăturat", 15f, true), 4)
        ui.rows(box, SideLayout.modules.map { m -> ui.chip(m, m == side) { d.dismiss(); pick(m) }.apply { tag = "side:pick:$m" } } + ui.chip("Fără panou", side == null) { d.dismiss(); pick(null) }.apply { tag = "side:pick:" }, 2)
        if (current != null) { if (side != null) ui.put(box, ui.button("Păstrează aranjarea de acum în „${current.name}”") { d.dismiss(); keep() }.apply { tag = "side:keep" }, 4)
            if (own) ui.put(box, ui.button("Revino la aranjarea inițială") { d.dismiss(); reset() }.apply { tag = "side:reset" }, 4) }
        d.show()
    }
}
