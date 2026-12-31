package ro.radioiot.control

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inspector.WindowInspector
import java.lang.ref.WeakReference

/** Where a picture of the first window lies inside the second one, and back again. */
data class MirrorFit(val width: Int, val height: Int, val sourceWidth: Int, val sourceHeight: Int) {
    val scale = if (sourceWidth <= 0 || sourceHeight <= 0) 1f else minOf(width / sourceWidth.toFloat(), height / sourceHeight.toFloat())
    val left = (width - sourceWidth * scale) / 2; val top = (height - sourceHeight * scale) / 2
    fun x(v: Float) = (v - left) / scale
    fun y(v: Float) = (v - top) / scale
    fun inside(vx: Float, vy: Float) = x(vx) >= 0 && y(vy) >= 0 && x(vx) < sourceWidth && y(vy) < sourceHeight
}

/** Which copy of a window is due: while it changes, and a little longer, because ripples and slides end without a new drawing. */
class MirrorPace(private val tail: Long = 600) { private var changed = Long.MIN_VALUE / 2; fun touch(now: Long) { changed = now }; fun due(now: Long) = now - changed <= tail }

/**
 * The application on two screens at once. There is one set of pages and one set of connections, so nothing is received or transmitted twice:
 * the second screen shows the windows of the first one as they are and sends touches and keys back to them.
 */
object Mirror {
    /** Pictures of dialogs and menus need the window copy that came with Android 14. */
    val supported get() = Build.VERSION.SDK_INT >= 34
    private var ref = WeakReference<Activity>(null)
    var main: Activity? get() = ref.get()?.takeIf { !it.isDestroyed && !it.isFinishing }; set(v) { ref = WeakReference(v) }
    /** The open second window, if any. */
    internal var second = WeakReference<MirrorActivity>(null)
    val open get() = second.get()?.let { !it.isDestroyed && !it.isFinishing } == true
    @Suppress("DEPRECATION") fun display(a: Activity): Int = (if (Build.VERSION.SDK_INT >= 30) a.display else a.windowManager.defaultDisplay)?.displayId ?: Display.DEFAULT_DISPLAY
    private fun monitor(c: Context): Int? = c.getSystemService(DisplayManager::class.java).displays.firstOrNull { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }?.displayId
    fun ready(c: Context) = supported && monitor(c) != null

    private fun start(a: Activity, what: Class<*>, display: Int) = a.startActivity(Intent(a, what).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle())
    /** The application on the phone, its picture on the monitor. Returns what is missing, or null. */
    fun start(a: Activity): String? {
        if (!supported) return "Este nevoie de Android 14 sau mai nou."
        val to = monitor(a) ?: return "Nu văd un monitor. Conectează telefonul și pornește DeX, apoi încearcă din nou."
        return runCatching { val here = display(a); start(a, MirrorActivity::class.java, to); if (here != Display.DEFAULT_DISPLAY) start(a, MainActivity::class.java, Display.DEFAULT_DISPLAY); AppLog.note("DOUĂ ECRANE", "pornit pe ecranul $to"); null as String? }
            .getOrElse { AppLog.problem("DOUĂ ECRANE", "refuzat: ${it.javaClass.simpleName}"); "Telefonul nu a permis deschiderea pe monitor. Bifează iconița separată și deschide-o de pe desktopul DeX." }
    }
    /** The phone copy asked for from the monitor. */
    fun phone(a: Activity) = runCatching { start(a, MainActivity::class.java, Display.DEFAULT_DISPLAY) }.isSuccess
    fun stop() { second.get()?.finish() }

    private fun icon(c: Context) = ComponentName(c, "ro.radioiot.control.MirrorIcon")
    fun hasIcon(c: Context) = c.packageManager.getComponentEnabledSetting(icon(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    fun setIcon(c: Context, on: Boolean) = c.packageManager.setComponentEnabledSetting(icon(c), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
}

/** Shows the windows of the first screen and passes on what is done here. */
internal class MirrorView(private val a: MirrorActivity) : View(a) {
    /** One window of the first screen: its two pictures are changed in turn, so that a half-made one is never shown. */
    private inner class Pane(val root: View) : ViewTreeObserver.OnDrawListener {
        val pace = MirrorPace(); var shown: Bitmap? = null; private var spare: Bitmap? = null; private var busy = false; val at = IntArray(2)
        init { pace.touch(SystemClock.uptimeMillis()); root.viewTreeObserver.addOnDrawListener(this) }
        override fun onDraw() { pace.touch(SystemClock.uptimeMillis()) }
        fun copy(now: Long) {
            val x = at[0]; val y = at[1]; root.getLocationOnScreen(at); if (at[0] != x || at[1] != y) invalidate()
            if (busy || !pace.due(now) || root.width <= 0 || root.height <= 0 || Build.VERSION.SDK_INT < 34) return
            val b = spare?.takeIf { it.width == root.width && it.height == root.height } ?: Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888); busy = true
            // A window that is just appearing has no surface yet; the next round finds it.
            runCatching { PixelCopy.request(PixelCopy.Request.Builder.ofWindow(root).setDestinationBitmap(b).build(), a.mainExecutor) { r -> busy = false; if (r.status == PixelCopy.SUCCESS) { spare = shown; shown = b; invalidate() } else { spare = b; pace.touch(SystemClock.uptimeMillis()) } } }.onFailure { busy = false; spare = b }
        }
        fun drop() { runCatching { root.viewTreeObserver.removeOnDrawListener(this) } }
    }
    private val panes = ArrayList<Pane>(); private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG); private val place = RectF(); private var target: View? = null; private var downAt = 0L
    /** Whether there is a live window to show. */
    val live get() = panes.isNotEmpty()
    init { isFocusable = true; isFocusableInTouchMode = true; contentDescription = "Aplicația de pe celălalt ecran" }

    private fun params(v: View) = v.layoutParams as? WindowManager.LayoutParams
    /** Bottom window first. Only windows on the first screen: this one is on another. */
    private fun roots(): List<View> { val m = Mirror.main ?: return emptyList(); if (Build.VERSION.SDK_INT < 29) return emptyList(); val id = Mirror.display(m)
        return if (id == Mirror.display(a)) emptyList() else WindowInspector.getGlobalWindowViews().filter { it !== rootView && it.isAttachedToWindow && it.windowVisibility == VISIBLE && it.visibility == VISIBLE && it.display?.displayId == id } }
    fun step(now: Long) { val now0 = roots(); val gone = panes.filter { p -> now0.none { it === p.root } }; gone.forEach { it.drop() }; panes.removeAll(gone.toSet()); for (r in now0) if (panes.none { it.root === r }) panes.add(Pane(r))
        val order = now0.withIndex().associate { it.value to it.index }; panes.sortBy { order[it.root] }; if (gone.isNotEmpty()) invalidate(); panes.toList().forEach { it.copy(now) } }
    fun clear() { cancel(); panes.forEach { it.drop() }; panes.clear() }

    private fun fit() = panes.firstOrNull()?.let { MirrorFit(width, height, it.root.width, it.root.height) }
    private fun origin() = panes.first().at
    override fun onDraw(c: Canvas) { c.drawColor(Color.BLACK); val f = fit() ?: return; val o = origin(); c.save(); c.clipRect(f.left, f.top, f.left + f.sourceWidth * f.scale, f.top + f.sourceHeight * f.scale)
        for (p in panes) { val b = p.shown ?: continue; val l = params(p.root); if (l != null && l.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) c.drawColor(Color.argb((l.dimAmount.coerceIn(0f, 1f) * 255).toInt(), 0, 0, 0))
            val x = f.left + (p.at[0] - o[0]) * f.scale; val y = f.top + (p.at[1] - o[1]) * f.scale; place.set(x, y, x + p.root.width * f.scale, y + p.root.height * f.scale); c.drawBitmap(b, null, place, paint) }
        c.restore() }

    /** The window that a touch belongs to: the highest one under it, or one that takes everything. */
    private fun under(x: Float, y: Float): View? = panes.asReversed().firstOrNull { p -> val l = params(p.root); val flags = l?.flags ?: 0; flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0 &&
        (flags and (WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0 || x >= p.at[0] && y >= p.at[1] && x < p.at[0] + p.root.width && y < p.at[1] + p.root.height) }?.root
    /** The same event in the measures of the first screen. */
    private fun moved(e: MotionEvent, f: MirrorFit): MotionEvent { val o = origin(); val n = e.pointerCount
        val ids = Array(n) { i -> MotionEvent.PointerProperties().also { e.getPointerProperties(i, it) } }
        val at = Array(n) { i -> MotionEvent.PointerCoords().also { e.getPointerCoords(i, it); it.x = o[0] + f.x(e.getX(i)); it.y = o[1] + f.y(e.getY(i)) } }
        return MotionEvent.obtain(e.downTime, e.eventTime, e.action, n, ids, at, e.metaState, e.buttonState, 1f, 1f, e.deviceId, e.edgeFlags, e.source, e.flags) }
    private fun send(root: View, m: MotionEvent, generic: Boolean): Boolean { val p = panes.firstOrNull { it.root === root } ?: return false; m.offsetLocation(-p.at[0].toFloat(), -p.at[1].toFloat())
        return try { if (generic) root.dispatchGenericMotionEvent(m) else root.dispatchTouchEvent(m).also { if (m.actionMasked != MotionEvent.ACTION_MOVE) sent = "fereastra ${panes.indexOf(p)}, acțiune ${m.actionMasked}, la ${m.x.toInt()},${m.y.toInt()}, primită $it" } } finally { m.recycle() } }
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean { val f = fit() ?: return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { requestFocus(); cancel(); if (!f.inside(e.x, e.y)) return false; val o = origin(); target = under(o[0] + f.x(e.x), o[1] + f.y(e.y)); downAt = e.downTime }
        val t = target ?: return false; send(t, moved(e, f), false); if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) target = null; return true }
    override fun onGenericMotionEvent(e: MotionEvent): Boolean { val f = fit() ?: return false; if (!f.inside(e.x, e.y)) return false; val o = origin(); val t = under(o[0] + f.x(e.x), o[1] + f.y(e.y)) ?: return false; return send(t, moved(e, f), true) }
    /** Ends a touch that this window can no longer follow: a held button on the other side is released. */
    fun cancel() { val t = target ?: return; target = null; val now = SystemClock.uptimeMillis(); val m = MotionEvent.obtain(downAt, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0); m.source = InputDevice.SOURCE_TOUCHSCREEN; try { t.dispatchTouchEvent(m) } finally { m.recycle() } }
    /** The windows found and where the last touch went, for the log and the tests. No page content. */
    fun describe() = "vedere ${width}x$height • ultima țintă: $sent • ferestre făcute: ${MirrorActivity.made}, aceasta ${if (Mirror.second.get() === a) "curentă" else "veche"}, distrusă ${a.isDestroyed}, ecran ${Mirror.display(a)}, telefon ${Mirror.main?.let(Mirror::display)}\n" +
        (if (Build.VERSION.SDK_INT >= 29) WindowInspector.getGlobalWindowViews().joinToString("\n", postfix = "\n") { "există ${it.javaClass.simpleName}: atașată ${it.isAttachedToWindow}, fereastră ${it.windowVisibility}, vedere ${it.visibility}, ecran ${it.display?.displayId}, ${it.width}x${it.height}" } else "") + panes.joinToString("\n") { p -> val l = params(p.root); "${p.root.javaClass.simpleName} tip ${l?.type} steaguri ${Integer.toHexString(l?.flags ?: 0)} la ${p.at[0]},${p.at[1]} ${p.root.width}x${p.root.height} imagine ${p.shown != null}" }
    private var sent = "niciuna"
    fun key(e: KeyEvent): Boolean = panes.asReversed().firstOrNull { (params(it.root)?.flags ?: 0) and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0 }?.root?.dispatchKeyEvent(e) == true
}

/** The second screen. Closing it leaves the application as it is. */
class MirrorActivity : Activity() {
    internal companion object { /** How many times Android made this window; for the log. */ var made = 0; private set; private const val EVERY = 66L; private const val SLOW = 500L }
    private val handler = Handler(Looper.getMainLooper()); private lateinit var picture: MirrorView; private lateinit var note: android.widget.LinearLayout; private lateinit var says: android.widget.TextView; private var on = false; private var held: Activity? = null
    private val tick = object : Runnable { override fun run() { if (!on) return; val now = SystemClock.uptimeMillis(); picture.step(now); state(); handler.postDelayed(this, if (picture.live) EVERY else SLOW) } }

    override fun onCreate(b: Bundle?) { runCatching { AppTheme.apply(this) }; super.onCreate(b); Mirror.second = WeakReference(this); made++; AppLog.note("DOUĂ ECRANE", "fereastra $made, ecran ${Mirror.display(this)}, ${resources.configuration}"); title = "Radio & IoT • al doilea ecran"
        val ui = PanelUi(this); picture = MirrorView(this).apply { tag = "mirror:picture" }; says = ui.text("", 17f, true).apply { gravity = android.view.Gravity.CENTER; tag = "mirror:state" }
        note = android.widget.LinearLayout(this).apply { orientation = android.widget.LinearLayout.VERTICAL; gravity = android.view.Gravity.CENTER; setBackgroundColor(ui.surface); setPadding(ui.dp(24), ui.dp(24), ui.dp(24), ui.dp(24)); addView(says)
            addView(ui.button("Deschide aplicația pe telefon", ButtonKind.PRIMARY) { if (!Mirror.phone(this@MirrorActivity)) says.text = "Deschide aplicația de pe ecranul telefonului." }.apply { tag = "mirror:phone" }, android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = ui.dp(18) }) }
        val frame = android.widget.FrameLayout(this); frame.addView(picture, android.widget.FrameLayout.LayoutParams(-1, -1)); frame.addView(note, android.widget.FrameLayout.LayoutParams(-1, -1)); Tr.dress(frame); setContentView(frame); picture.requestFocus() }
    private fun state() { val show = if (picture.live) View.GONE else View.VISIBLE; if (note.visibility != show) note.visibility = show; awake(if (picture.live) Mirror.main else null); if (picture.live) return
        val m = Mirror.main; val s = if (!Mirror.supported) "Este nevoie de Android 14 sau mai nou." else if (m == null) "Aplicația nu este deschisă pe telefon." else if (Mirror.display(m) == Mirror.display(this)) "Aplicația este pe același ecran. Deschide-o pe telefon ca să o vezi și aici." else "Ecranul telefonului este stins sau arată altă aplicație."
        if (says.text.toString() != s) says.text = s }
    /** The first screen stays lit while it is shown here: Android stops the pages of a dark one. */
    private fun awake(a: Activity?) { if (a === held) return; held?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); a?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); held = a }
    override fun onStart() { super.onStart(); on = true; handler.post(tick) }
    override fun onPause() { picture.cancel(); super.onPause() }
    override fun onStop() { on = false; handler.removeCallbacks(tick); picture.clear(); awake(null); super.onStop() }
    override fun onDestroy() { if (Mirror.second.get() === this) Mirror.second = WeakReference(null); super.onDestroy() }
    override fun onWindowFocusChanged(focus: Boolean) { super.onWindowFocusChanged(focus); if (!focus && ::picture.isInitialized) picture.cancel() }
    override fun dispatchKeyEvent(e: KeyEvent): Boolean = if (picture.live && !e.isSystem) picture.key(e) else super.dispatchKeyEvent(e)
    /** Back acts on the page, as on the phone; the window is closed with its own button. */
    @Deprecated("Back navigation")
    override fun onBackPressed() { if (!picture.live) { finish(); return }; val now = SystemClock.uptimeMillis(); picture.key(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK, 0)); picture.key(KeyEvent(now, now, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK, 0)) }
}
