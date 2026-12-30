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

/** A page, the modules beside it (the first one in front) and the share of the width given to that module. */
data class Workspace(val id: String, val name: String, val main: String, val sides: List<String>, /** Thousandths of the width. */ val share: Int = SideLayout.SHARE) {
    val side get() = sides.first()
    fun store() = "$main|${sides.joinToString(",")}|$share"
}

/** Which module may stand beside the open page, and how wide. Widths are in dp, already divided by the text scale. */
object SideLayout {
    const val STATE = "Stare"
    /** Narrowest page and narrowest side module; GRIP is the bar between them. */
    const val MAIN = 560; const val SIDE = 320; const val GRIP = 16; const val SHARE = 380
    /** Only modules whose connection lives apart from the page and which do not write a firmware. APRS is a view without transmission; MeshCore sends only what the owner sends. */
    val modules = listOf(STATE, "APRS", "Hartă radio", "Mesh", "MeshCore Companion", "Home Assistant", "MQTT", "USB Serial", "Consolă TCP", "Caută indicativ")
    val workspaces = listOf(
        Workspace("radio", "Radio", "SDR", listOf("APRS", STATE, "Caută indicativ")), Workspace("prog", "Programare", "Radio Manager", listOf("USB Serial", STATE)), Workspace("rf", "Laborator RF", "Instrumente RF", listOf(STATE)),
        Workspace("home", "Casă inteligentă", "Home Assistant", listOf("MQTT", STATE)), Workspace("diag", "Diagnostic", "Rețea", listOf(STATE, "Consolă TCP")))
    /** Below this width a graph or a map stands above its controls, not beside them. */
    const val SPLIT = 760
    /** Width left for the page while a module stands beside it; null without one. */
    @Volatile var room: Int? = null
    fun split(usual: Boolean) = usual && (room ?: SPLIT) >= SPLIT
    fun fits(area: Int) = area >= MAIN + GRIP + SIDE
    /** Open modules in their order; the stored text may come from another version. */
    const val TABS = 4
    fun tabs(stored: String?) = stored.orEmpty().split('|').filter { it in modules }.distinct().take(TABS)
    fun store(tabs: List<String>) = tabs.joinToString("|")
    /** Opens [name]; when all places are taken, it replaces the oldest one. */
    fun open(tabs: List<String>, name: String) = if (name in tabs) tabs else tabs.takeLast(TABS - 1) + name
    /** The module in front after [name] closes: its right neighbour, else the left one. */
    fun after(tabs: List<String>, name: String): String? { val i = tabs.indexOf(name); return if (i < 0) tabs.firstOrNull() else tabs.getOrNull(i + 1) ?: tabs.getOrNull(i - 1) }
    /** The module in front. A module that is the open page gives its place to another; null when nothing is left, the panel is closed or there is no room. */
    fun shown(front: String?, tabs: List<String>, page: String, wide: Boolean, area: Int) = if (front == null || !wide || !fits(area)) null else (listOf(front) + tabs).firstOrNull { it in modules && it != page }
    fun limit(area: Int, width: Int) = width.coerceIn(SIDE, maxOf(SIDE, area - GRIP - MAIN))
    fun width(area: Int, share: Int) = limit(area, Math.round(area * share / 1000f))
    fun share(area: Int, width: Int) = Math.round(limit(area, width) * 1000f / area.coerceAtLeast(1))
    /** The owner's own arrangement, or the initial one when the stored text no longer fits this version. */
    fun read(w: Workspace, stored: String?, known: (String) -> Boolean): Workspace { val p = stored?.split('|') ?: return w; val n = p.getOrNull(2)?.toIntOrNull(); val sides = tabs(p.getOrNull(1)?.replace(',', '|')).filter { it != p[0] }
        return if (p.size == 3 && n != null && n in 100..900 && known(p[0]) && sides.isNotEmpty()) w.copy(main = p[0], sides = sides, share = n) else w }
}

/** Content of the side module; cards remember there under its own name whether they are folded. */
class PaneBody(c: Context, val page: String) : ResponsiveColumn(c)

/** What a side module may ask from the main window. */
class PaneHost(val open: (String) -> Unit, val lookup: (String) -> Unit, val station: (String) -> Unit, val write: (String) -> Unit, val listen: (Long, RxMode) -> Unit, val inventory: OwnInventory)

/** One module beside the open page. It stays as it is while the page changes. */
class SidePane(private val a: Activity, val name: String, val face: String, private val host: PaneHost) {
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); private var stop: () -> Unit = {}; private var pause: () -> Unit = {}; private var resume: () -> Unit = {}
    private var allowed: (Int) -> Unit = {}; private var file: (Int, Int, android.content.Intent?) -> Unit = { _, _, _ -> }
    /** Buttons that a module keeps under its scrolling part. */
    private val footer = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private val body = PaneBody(a, name).apply { setPadding(ui.dp(4), ui.dp(6), ui.dp(4), ui.dp(18)) }
    val view = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "side:pane" }

    init { view.addView(ScrollView(a).apply { isFillViewport = true; addView(body); isScrollbarFadingEnabled = true; scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY }, LinearLayout.LayoutParams(-1, 0, 1f)); view.addView(footer, LinearLayout.LayoutParams(-1, -2)); draw() }

    private fun draw() { runCatching { stop() }; stop = {}; pause = {}; resume = {}; allowed = {}; file = { _, _, _ -> }; footer.removeAllViews(); footer.visibility = View.GONE; body.removeAllViews()
        try { when (name) {
            SideLayout.STATE -> state()
            "APRS" -> AprsWatch(a, body, host).also { stop = it::close; allowed = it::permissionResult; it.render() }
            "Hartă radio" -> RadioMapPanel(a, body, host.listen, host.open).also { stop = it::close; allowed = it::permissionResult; file = it::fileResult; it.render() }
            "Mesh" -> MeshPage(a, body, false, host.open).also { stop = it::close; pause = it::pause; resume = it::resume; allowed = it::permissionResult; it.render() }
            "MeshCore Companion" -> MeshCorePanel(a, body, footer, host.inventory).also { stop = it::close; pause = it::pause; resume = it::resume; allowed = it::permissionResult; it.render() }
            "Home Assistant" -> HaPanel(a, body) { draw() }.also { stop = it::close; it.render() }
            "MQTT" -> MqttPanel(a, body).also { stop = it::close; it.render() }
            "USB Serial" -> UsbSerialPanel(a, body).also { stop = it::close; it.render() }
            "Consolă TCP" -> TcpPanel(a, body).also { stop = it::close; it.render() }
            "Caută indicativ" -> CallPage(a, body, host.lookup).render()
        }; Tr.dress(body) } catch (e: Exception) { CrashJournal.record(a, "Panou alăturat: $name", e); runCatching { stop() }; stop = {}; body.removeAllViews(); ui.put(body, ui.text("Modulul nu a putut fi afișat aici. Detaliile sunt în jurnalul local.")) } }

    /** Receiver, tracker, connections and the last APRS stations heard. It only reads and stops; it never starts a transmission. */
    private fun state() {
        AprsStore.open(a); val links = LinkList.Rows(a, ui.col().also { ui.put(ui.card(body, "Conexiuni"), it, 0) }, "", host.open); val heard = ui.card(body, "Stații APRS auzite recent")
        val lines = List(8) { ui.text("", 14f, raw = true).also { v -> v.fontFeatureSettings = "tnum"; ui.put(heard, v, 4) } }; val none = ui.text("Nicio stație în ultima oră."); ui.put(heard, none, 4)
        var first = true
        val tick = object : Runnable { override fun run() {
            // A module behind another one is out of the window and waits.
            if (first || body.isAttachedToWindow && body.windowVisibility == View.VISIBLE) { first = false; links.draw(); val now = System.currentTimeMillis(); val l = AprsStore.book.stations.values.filter { now - it.time in 0..3_600_000L }.sortedByDescending { it.time }.take(lines.size)
                lines.forEachIndexed { i, v -> val s = l.getOrNull(i); v.visibility = if (s == null) View.GONE else View.VISIBLE; if (s != null) { val t = "${s.packet.source}  •  ${Tr.of(AprsGeo.age(s.time, now))}"; if (v.text.toString() != t) v.text = t } }
                none.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE }
            main.postDelayed(this, 1000) } }
        stop = { main.removeCallbacks(tick) }; tick.run() }

    private var awake = true
    /** False behind another module and while the application is not in front: searches and automatic work stop, connections stay. */
    fun awake(on: Boolean) { if (on == awake) return; awake = on; ui.action("Panou alăturat") { if (on) resume() else pause() } }
    fun permissionResult(code: Int) = ui.action("Panou alăturat") { allowed(code) }
    fun fileResult(code: Int, result: Int, data: android.content.Intent?) = ui.action("Panou alăturat") { file(code, result, data) }
    /** Takes the pane out of the old window frame without letting its views release what they hold. */
    fun detach() { val was = PageKeep.moving; try { PageKeep.moving = true; (view.parent as? ViewGroup)?.removeView(view) } finally { PageKeep.moving = was } }
    fun close() { runCatching { stop() }.onFailure { CrashJournal.record(a, "Panou alăturat: $name", it as? Exception ?: Exception(it)) }; stop = {}; (view.parent as? ViewGroup)?.removeView(view) }
}

/** The open modules and the buttons of the panel. */
class SideHead(a: Activity, tabs: List<String>, front: String, pick: (String) -> Unit, shutOne: (String) -> Unit, open: (String) -> Unit, choose: () -> Unit, shut: () -> Unit) {
    private val ui = PanelUi(a)
    val view = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = ui.shape(ui.surface, 14, ui.stroke); setPadding(ui.dp(4), 0, ui.dp(4), 0); tag = "side:head" }
    init {
        fun tool(icon: String, label: String, key: String, size: Int = 46, tap: () -> Unit) = LinearLayout(a).apply { gravity = Gravity.CENTER; background = ui.ripple(android.graphics.Color.TRANSPARENT, 14); isClickable = true; isFocusable = true; contentDescription = label; tooltipText = label; tag = key
            addView(ModuleIcon(a, icon, ui.muted), LinearLayout.LayoutParams(ui.dp(if (size < 46) 14 else 20), ui.dp(if (size < 46) 14 else 20))); layoutParams = LinearLayout.LayoutParams(ui.dp(size), ui.dp(46)); setOnClickListener { ui.action("Panou alăturat", tap) } }
        val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }; var chosen: View? = null
        for (t in tabs) { val on = t == front
            val name = ui.text(t, if (tabs.size == 1) 15f else 13.5f, on).apply { maxLines = 1; gravity = Gravity.CENTER_VERTICAL; setPadding(ui.dp(10), 0, ui.dp(if (on && tabs.size > 1) 2 else 10), 0); tag = if (on) "side:name" else "side:tab:$t"; isSelected = on
                if (!on) { background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); isClickable = true; isFocusable = true; setOnClickListener { ui.action("Panou alăturat") { pick(t) } } } }
            val cell = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; if (on && tabs.size > 1) background = ui.shape(ui.accentSoft, 12); addView(name, LinearLayout.LayoutParams(-2, ui.dp(40))); if (on && tabs.size > 1) addView(tool("close", "Închide fila", "side:shut", 34) { shutOne(t) }, LinearLayout.LayoutParams(ui.dp(34), ui.dp(40))) }
            if (on) chosen = cell; row.addView(cell) }
        val scroll = android.widget.HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; isHorizontalFadingEdgeEnabled = true; setFadingEdgeLength(ui.dp(18)); addView(row) }
        scroll.addOnLayoutChangeListener { v, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) chosen?.let { c -> v.post { scroll.requestChildRectangleOnScreen(row, android.graphics.Rect(c.left, 0, c.right, 1), true) } } }
        view.addView(scroll, LinearLayout.LayoutParams(0, -2, 1f))
        view.addView(tool("split", "Alege modulul alăturat", "side:choose", tap = choose)); if (front != SideLayout.STATE) view.addView(tool("back", "Deschide ca pagină", "side:open") { open(front) })
        view.addView(tool("close", "Închide panoul alăturat", "side:close", tap = shut)); Tr.dress(view)
    }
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
    fun show(a: Activity, page: String, side: String?, current: Workspace?, own: Boolean, use: (Workspace) -> Unit, pick: (String?) -> Unit, keep: () -> Unit, reset: () -> Unit) {
        val ui = PanelUi(a); val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)); tag = "side:menu" }
        val d = TrDialog(a).setTitle("Spații de lucru").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).create()
        ui.put(box, ui.text("Un spațiu de lucru deschide o pagină și un modul alături. Conexiunile rămân cum sunt; nimic nu pornește singur."), 8)
        ui.rows(box, SideLayout.workspaces.map { w -> ui.chip(w.name, w.id == current?.id) { d.dismiss(); use(w) }.apply { tag = "side:space:${w.id}" } }, 2)
        ui.put(box, ui.text("Modulul alăturat • până la 4 file", 15f, true), 4)
        ui.rows(box, SideLayout.modules.filter { it != page }.map { m -> ui.chip(m, m == side) { d.dismiss(); pick(m) }.apply { tag = "side:pick:$m" } } + ui.chip("Fără panou", side == null) { d.dismiss(); pick(null) }.apply { tag = "side:pick:" }, 2)
        if (current != null) { if (side != null) ui.put(box, ui.button("Păstrează aranjarea de acum în „${current.name}”") { d.dismiss(); keep() }.apply { tag = "side:keep" }, 4)
            if (own) ui.put(box, ui.button("Revino la aranjarea inițială") { d.dismiss(); reset() }.apply { tag = "side:reset" }, 4) }
        d.show()
    }
}
