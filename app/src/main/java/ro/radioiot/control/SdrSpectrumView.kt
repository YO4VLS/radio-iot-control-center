package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.*
import java.util.Locale
import kotlin.math.*

/**
 * Spectrum and waterfall, edge to edge. The visible window is kept in hertz, independent of the received band:
 * when the receiver moves, the old lines slide with it instead of being erased.
 */
class SdrSpectrumView(context: Context) : View(context) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.3f * d; strokeJoin = Paint.Join.ROUND }
    private val area = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var count = 1024
    private val depth = 320
    private var pixels = IntArray(count * depth) { DARK }
    private var waterfall = Bitmap.createBitmap(count, depth, Bitmap.Config.ARGB_8888)
    /** Row of the newest line; older ones follow it and wrap around. */
    private var head = 0
    private var spectrum: FloatArray? = null
    private var maxTrace: FloatArray? = null
    var peakHold = false; set(v) { field = v; maxTrace = null; invalidate() }
    var average = false; set(v) { field = v; invalidate() }
    val scale = SdrScale()
    var autoScale = true; set(v) { field = v; if (v) scale.restart(); invalidate() }
    private var center = 439_075_000L
    private var rate = 1_024_000
    private var source = ""
    private var selected = 439_075_000L
    private var lo = center - rate / 2.0
    private var span = rate.toDouble()
    /** Shown in the middle while there is no data. */
    var hint = ""; set(v) { if (field != v) { field = v; invalidate() } }
    var mode = RxMode.SPECTRUM; set(v) { if (field != v) { field = v; invalidate() } }
    /** Edges of the channel filter, relative to the tuned frequency. */
    var channel: IntRange = 0..0; set(v) { if (field != v) { field = v; invalidate() } }
    /** An edge was dragged: which one, where to, and whether the finger was lifted. */
    var onEdge: ((Boolean, Int, Boolean) -> Unit)? = null
    private var edge = 0
    /** 1 upper, -1 lower, 0 none. Only when the filter is wide enough on the screen to tell its edges from its middle. */
    private fun edgeAt(px: Float): Int {
        if (onEdge == null || channel.first == channel.last) return 0
        val l = x(selected + channel.first.toDouble()); val r = x(selected + channel.last.toDouble()); if (r - l < 36 * d) return 0
        val inside = min(12 * d, (r - l) / 4)
        return if (px > r - inside && px < r + 14 * d) 1 else if (px < l + inside && px > l - 14 * d) -1 else 0
    }
    /** Share of the height given to the waterfall; the scale between the two pictures can be dragged. */
    var fall = .32f; set(v) { val n = v.coerceIn(0f, .7f); if (field != n) { field = n; invalidate() } }
    var onFall: ((Float) -> Unit)? = null
    private val split get() = if (fall < .06f) height - 19 * d else (height - 19 * d) * (1 - fall)
    private var resizing = false; private var edgeMoved = false
    private var downX = 0f; private var lastX = 0f; private var dragging = false; private var scaled = false
    var onTune: ((Long) -> Unit)? = null
    /** The window was dragged past the received band: new centre wanted and whether the finger was lifted. False when it cannot move. */
    var onShift: ((Long, Boolean) -> Boolean)? = null
    var onStep: ((Boolean) -> Unit)? = null
    val centerHz get() = center
    /** Saved frequencies, shown as named flags above the graph; a touch near one reports its place in the list. */
    var marks: List<Pair<Long, String>> = emptyList(); set(v) { if (field != v) { field = v; invalidate() } }
    var onMark: ((Int) -> Unit)? = null

    init { isFocusable = true; isFocusableInTouchMode = true; defaultFocusHighlightEnabled = false; contentDescription = "Spectru și cascadă. Atinge un semnal ca să îl asculți." }

    private fun x(hz: Double) = ((hz - lo) / span * width).toFloat()
    private fun hzAt(x: Float) = lo + span * x / width.coerceAtLeast(1)
    private val low get() = center - rate / 2.0
    private fun markAt(x: Float, y: Float): Int {
        if (onMark == null || y > 74 * d) return -1
        // The whole name can be touched, not only the line under it.
        labels.entries.firstOrNull { (_, r) -> x > r.first - 6 * d && x < r.second + 6 * d && y > 24 * d && y < 60 * d }?.let { return it.key.takeIf { k -> k in marks.indices } ?: -1 }
        return marks.indices.minByOrNull { abs(x(marks[it].first.toDouble()) - x) }?.takeIf { abs(x(marks[it].first.toDouble()) - x) < 18 * d } ?: -1
    }
    private val labels = HashMap<Int, Pair<Float, Float>>()
    fun clearPeak() { maxTrace = null; invalidate() }
    fun peakInView(): Pair<Long, Float>? {
        val v = spectrum ?: return null
        val a = ((lo - low) / rate * count).roundToInt().coerceIn(0, count - 1); val b = ((lo + span - low) / rate * count).roundToInt().coerceIn(a, count - 1)
        val best = (a..b).maxByOrNull { v[it] } ?: return null
        return (low + rate * best / count.toDouble()).roundToLong() to v[best]
    }
    fun tune(hz: Long) { if (selected != hz) { selected = hz; invalidate() } }
    /** Level at the tuned frequency, relative dBFS; null without data. */
    fun level(): Float? = spectrum?.getOrNull(((selected - low) * count / rate).roundToInt())
    fun label(text: String) { if (source != text) { source = text; invalidate() } }
    /** Moves the window; the data follow when the receiver gets there. */
    fun place(hz: Long) { lo = hz - span / 2; invalidate() }
    /** After the receiver moved: the whole band is shown, or the tuned frequency when the picture is enlarged. */
    fun follow(centerHz: Long, hz: Long) { if (span > rate * .98) place(centerHz) else if (hz < lo + span * .05 || hz > lo + span * .95) place(hz) }
    fun reset(frequency: Long, sampleRate: Int, label: String) {
        center = frequency; selected = frequency; rate = sampleRate; source = label; spectrum = null; maxTrace = null; scale.restart(); resetZoom()
        pixels.fill(DARK); waterfall.setPixels(pixels, 0, count, 0, 0, count, depth)
    }
    fun zoom(factor: Float, focus: Float = .5f) {
        val anchor = lo + span * focus; span = (span / factor).coerceIn(rate / 32.0, rate.toDouble()); lo = anchor - span * focus
        lo = lo.coerceIn(low, low + rate - span); invalidate()
    }
    fun resetZoom() { span = rate.toDouble(); lo = low; invalidate() }

    /** Slides the stored lines so that they stay at their own frequency after the receiver moved. */
    private fun move(to: Long) {
        val by = ((to - center).toDouble() / rate * count).roundToLong(); center = to; spectrum = null; maxTrace = null
        if (by == 0L) return
        if (abs(by) >= count) pixels.fill(DARK) else { val n = by.toInt()
            for (r in 0 until depth) { val at = r * count
                if (n > 0) { System.arraycopy(pixels, at + n, pixels, at, count - n); pixels.fill(DARK, at + count - n, at + count) }
                else { System.arraycopy(pixels, at, pixels, at - n, count + n); pixels.fill(DARK, at, at - n) } } }
        waterfall.setPixels(pixels, 0, count, 0, 0, count, depth)
    }
    /** With [row] false only the graph changes: used while a scan is still incomplete. */
    fun frame(values: FloatArray, at: Long = center, row: Boolean = true) {
        if (values.size < 64) return
        if (values.size != count) { count = values.size; pixels = IntArray(count * depth) { DARK }; waterfall = Bitmap.createBitmap(count, depth, Bitmap.Config.ARGB_8888); waterfall.setPixels(pixels, 0, count, 0, 0, count, depth); head = 0; spectrum = null; maxTrace = null }
        if (at != center) move(at)
        if (!row) { spectrum = values; if (autoScale) scale.feed(values); invalidate(); return }
        val old = spectrum
        spectrum = if (average && old != null) FloatArray(count) { (10 * log10(.8 * 10.0.pow(old[it] / 10.0) + .2 * 10.0.pow(values[it] / 10.0))).toFloat() } else values
        if (peakHold) { val m = maxTrace; maxTrace = if (m == null) values.copyOf() else FloatArray(count) { max(m[it], values[it]) } }
        if (autoScale) scale.feed(values)
        head = (head + depth - 1) % depth; val a = scale.low + 3; val range = (scale.high - a).coerceAtLeast(5f); val line = head * count
        for (i in 0 until count) pixels[line + i] = colors[(((values[i] - a) / range) * 255).toInt().coerceIn(0, 255)]
        waterfall.setPixels(pixels, line, count, 0, head, count, 1); invalidate()
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(g: ScaleGestureDetector): Boolean { scaled = true; return true }
        override fun onScale(g: ScaleGestureDetector): Boolean { zoom(g.scaleFactor, (g.focusX / width.coerceAtLeast(1)).coerceIn(0f, 1f)); return true }
    })
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) { KeyEvent.KEYCODE_DPAD_RIGHT -> { onStep?.invoke(true); return true }; KeyEvent.KEYCODE_DPAD_LEFT -> { onStep?.invoke(false); return true } }
        return super.onKeyDown(keyCode, event)
    }
    /** Mouse wheel zoom for DeX, at the pointer. */
    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_SCROLL) { val v = event.getAxisValue(MotionEvent.AXIS_VSCROLL); if (v != 0f) { zoom(if (v > 0) 1.25f else .8f, (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)); return true } }
        return super.onGenericMotionEvent(event)
    }
    private fun outside() = if (lo < low) lo - low else if (lo + span > low + rate) lo + span - low - rate else 0.0
    private fun clamp() { lo = lo.coerceIn(low, max(low, low + rate - span)); invalidate() }
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.y > split - 6 * d && event.y < split + 25 * d) { resizing = true; parent?.requestDisallowInterceptTouchEvent(true); return true }
        if (resizing) { when (event.actionMasked) { MotionEvent.ACTION_MOVE -> fall = 1 - event.y / (height - 19 * d); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { resizing = false; onFall?.invoke(fall); parent?.requestDisallowInterceptTouchEvent(false) } }; return true }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { edge = if (event.y < split) edgeAt(event.x) else 0; edgeMoved = false; if (edge != 0) { downX = event.x; parent?.requestDisallowInterceptTouchEvent(true); return true } }
        if (edge != 0 && event.pointerCount > 1) { edge = 0; val down = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_DOWN }; pinch.onTouchEvent(down); down.recycle(); scaled = true }
        if (edge != 0) {
            fun to() = (hzAt(event.x) - selected).roundToInt()
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> { if (abs(event.x - downX) > 4 * d) edgeMoved = true; if (edgeMoved) onEdge?.invoke(edge > 0, to(), false) }
                MotionEvent.ACTION_UP -> { if (edgeMoved) onEdge?.invoke(edge > 0, to(), true) else { onTune?.invoke(hzAt(event.x).roundToLong()); performClick() }; edge = 0; parent?.requestDisallowInterceptTouchEvent(false) }
                MotionEvent.ACTION_CANCEL -> { edge = 0; parent?.requestDisallowInterceptTouchEvent(false) }
            }
            return true
        }
        pinch.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; lastX = event.x; dragging = false; scaled = false; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> {
                if (!pinch.isInProgress && event.pointerCount == 1 && !scaled) {
                    if (abs(event.x - downX) > 8 * d) dragging = true
                    if (dragging) { lo -= (event.x - lastX) / width.coerceAtLeast(1) * span; invalidate(); if (abs(outside()) > span * .03) onShift?.invoke((lo + span / 2).roundToLong(), false) }
                }
                lastX = event.x
            }
            MotionEvent.ACTION_UP -> {
                if (dragging && outside() != 0.0 && (abs(outside()) < span * .03 || onShift?.invoke((lo + span / 2).roundToLong(), true) != true)) clamp()
                if (!dragging && !scaled) { val m = markAt(event.x, event.y); if (m >= 0) onMark?.invoke(m) else onTune?.invoke(hzAt(event.x).roundToLong()); requestFocus(); performClick() }
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            MotionEvent.ACTION_CANCEL -> { clamp(); parent?.requestDisallowInterceptTouchEvent(false) }
        }
        return true
    }
    override fun performClick(): Boolean { super.performClick(); return true }

    private fun write(c: Canvas, s: String, x: Float, y: Float, color: Int, size: Float = 11f) { paint.style = Paint.Style.FILL; paint.color = color; paint.textSize = size * d; c.drawText(s, x, y, paint) }
    private fun trace(v: FloatArray, bottom: Float, top: Float) {
        path.reset(); val per = rate.toDouble() / count; val px = width / (span / per)
        val a = floor((lo - low) / per).toInt().coerceIn(0, count - 1); val b = ceil((lo + span - low) / per).toInt().coerceIn(0, count - 1)
        val range = (scale.high - scale.low).coerceAtLeast(5f)
        fun y(db: Float) = bottom - (bottom - top) * ((db - scale.low) / range).coerceIn(0f, 1f)
        // Several bins share one pixel on a narrow screen: the strongest is drawn, so that no signal disappears.
        val group = max(1, (1 / px).toInt()); var i = a; var first = true
        while (i <= b) { var m = v[i]; for (k in i + 1..min(b, i + group - 1)) m = max(m, v[k]); val at = x(low + per * i); if (first) path.moveTo(at, y(m)) else path.lineTo(at, y(m)); first = false; i += group }
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas); canvas.drawColor(DARK); if (width < 20 || height < 60 * d) return
        val w = width.toFloat(); val bottom = split; val fallTop = bottom + 19 * d; val top = 4 * d
        val range = (scale.high - scale.low).coerceAtLeast(5f); val stepDb = if (range > 70) 20 else 10
        // Vertical and horizontal marks at round values.
        val tick = SdrBands.tick(span, max(2, (w / (78 * d)).toInt())); var f = ceil(lo / tick) * tick
        val digits = if (tick >= 1e6) 0 else ceil(-log10(tick / 1e6) - 1e-9).toInt().coerceIn(1, 6)
        while (f < lo + span) { val at = x(f); paint.color = GRID; canvas.drawRect(at, 0f, at + d * .7f, bottom, paint)
            val s = String.format(Locale.US, "%.${digits}f", f / 1e6); paint.textSize = 11 * d; val tw = paint.measureText(s); if (at - tw / 2 > 2 * d && at + tw / 2 < w - 2 * d) write(canvas, s, at - tw / 2, bottom + 14 * d, TEXT)
            f += tick }
        var db = floor(scale.high / stepDb).toInt() * stepDb
        val values = ArrayList<Pair<Float, String>>()
        while (db > scale.low) { val y = bottom - (bottom - top) * (db - scale.low) / range; if (y > 30 * d && y < bottom - 6 * d) { paint.color = GRID; canvas.drawRect(0f, y, w, y + d * .7f, paint); values += y to "$db" }; db -= stepDb }
        // The part that is heard.
        val ch = channel; val mid = x(selected.toDouble())
        if (ch.first != ch.last) { val l = x(selected + ch.first.toDouble()); val r = max(x(selected + ch.last.toDouble()), l + 3 * d); paint.color = CHANNEL; canvas.drawRect(l, 0f, r, bottom, paint)
            // Handles: these edges can be dragged.
            if (onEdge != null && r - l >= 36 * d) for (at in listOf(l, r)) { paint.color = WARN; canvas.drawRoundRect(at - 2 * d, bottom * .4f, at + 2 * d, bottom * .6f, 2 * d, 2 * d, paint) } }
        spectrum?.let { v ->
            trace(v, bottom, top); line.color = TRACE; canvas.drawPath(path, line)
            if (area.shader == null || areaFor != bottom) { areaFor = bottom; area.shader = LinearGradient(0f, top, 0f, bottom, 0x9938D6C9.toInt(), 0x1038D6C9, Shader.TileMode.CLAMP) }
            canvas.save(); canvas.clipRect(0f, top, w, bottom); path.lineTo(min(w, x(low + rate)), bottom); path.lineTo(max(0f, x(low)), bottom); path.close(); canvas.drawPath(path, area); canvas.restore()
            maxTrace?.let { trace(it, bottom, top); line.color = WARN; canvas.drawPath(path, line) }
        }
        for ((y, s) in values) write(canvas, s, 4 * d, y - 3 * d, TEXT, 10f)
        paint.color = FAINT; canvas.drawRoundRect(w / 2 - 14 * d, bottom + 1.5f * d, w / 2 + 14 * d, bottom + 4 * d, 2 * d, 2 * d, paint)
        // Waterfall: two pieces of the ring, newest on top.
        val rowH = 1.5f * d; val rows = min(depth, ceil((height - fallTop) / rowH).toInt()); val xl = x(low); val xr = x(low + rate); paint.isFilterBitmap = true; paint.color = Color.BLACK
        canvas.save(); canvas.clipRect(0f, fallTop, w, height.toFloat()); val one = min(rows, depth - head)
        canvas.drawBitmap(waterfall, Rect(0, head, count, head + one), RectF(xl, fallTop, xr, fallTop + one * rowH), paint)
        if (rows > one) canvas.drawBitmap(waterfall, Rect(0, 0, count, rows - one), RectF(xl, fallTop + one * rowH, xr, fallTop + rows * rowH), paint)
        canvas.restore()
        var free = 0f; labels.clear()
        marks.indices.sortedBy { marks[it].first }.forEach { i -> val at = x(marks[i].first.toDouble()); if (at in 0f..w) {
            paint.color = GOOD; canvas.drawRect(at, 34 * d, at + d, bottom, paint); val name = marks[i].second.take(16); paint.textSize = 12 * d; val tw = paint.measureText(name); val tx = (at + 4 * d).coerceAtMost(w - tw)
            // A name that would cover the previous one is left out; its line stays.
            if (tx >= free) { write(canvas, name, tx, 46 * d, GOOD, 12f); labels[i] = tx to tx + tw; free = tx + tw + 6 * d } } }
        if (mid in 0f..w) { paint.color = WARN; canvas.drawRect(mid - d * .6f, 0f, mid + d * .6f, bottom, paint); paint.color = 0x66FFC857; canvas.drawRect(mid - d * .4f, fallTop, mid + d * .4f, fallTop + 14 * d, paint) }
        if (spectrum == null && hint.isNotEmpty()) hint.lines().forEachIndexed { i, s -> val size = if (i == 0) 17f else 13f; paint.textSize = size * d; write(canvas, s, (w - paint.measureText(s)) / 2, bottom * .5f + i * 22 * d, if (i == 0) Color.WHITE else TEXT, size) }
        if (source.isNotEmpty()) { paint.textSize = 11 * d; write(canvas, source, w - paint.measureText(source) - 6 * d, height - 7 * d, FAINT) }
    }
    private var areaFor = -1f
    private companion object {
        // Always dark, as on an instrument: the colours of the waterfall keep their meaning in every theme.
        val DARK = Color.rgb(7, 11, 24); const val GRID = 0x26FFFFFF; const val CHANNEL = 0x3DFFC857
        val TEXT = Color.rgb(196, 208, 226); val FAINT = Color.rgb(132, 146, 170); val TRACE = Color.rgb(86, 226, 214); val WARN = Color.rgb(255, 200, 87); val GOOD = Color.rgb(125, 226, 143)
        val colors = IntArray(256).also { out ->
            val stops = arrayOf(0f to DARK, .18f to Color.rgb(16, 32, 92), .38f to Color.rgb(20, 96, 190), .55f to Color.rgb(26, 190, 190), .7f to Color.rgb(240, 214, 70), .87f to Color.rgb(246, 96, 48), 1f to Color.rgb(255, 240, 225))
            for (i in out.indices) { val v = i / 255f; val k = stops.indexOfLast { it.first <= v }.coerceIn(0, stops.size - 2); val (p, a) = stops[k]; val (q, b) = stops[k + 1]; val t = ((v - p) / (q - p)).coerceIn(0f, 1f)
                fun m(s: (Int) -> Int) = (s(a) + (s(b) - s(a)) * t).toInt()
                out[i] = Color.rgb(m(Color::red), m(Color::green), m(Color::blue)) }
        }
    }
}

/** Strength of the received channel, with the squelch threshold as a mark: sound passes only to the right of it. */
class SdrLevelBar(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private var level: Float? = null; private var squelch = -100f
    fun show(l: Float?, s: Float) { if (l == level && s == squelch) return; level = l; squelch = s; contentDescription = if (l == null) "Fără semnal măsurat" else "Semnal ${l.roundToInt()} dBFS"; invalidate() }
    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val r = h / 2; val p = AppTheme.palette; fun at(db: Float) = ((db + 100) / 100).coerceIn(0f, 1f) * width
        paint.color = p.surface2; c.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        level?.let { paint.color = if (squelch <= -100f || it >= squelch) p.good else p.muted; c.drawRoundRect(0f, 0f, at(it).coerceAtLeast(h), h, r, r, paint) }
        if (squelch > -100f) { paint.color = p.warn; val x = at(squelch); c.drawRect(x - h * .3f, 0f, x + h * .3f, h, paint) }
    }
}
