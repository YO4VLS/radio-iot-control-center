package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.*
import kotlin.math.*

enum class PlanTool { SELECT, DRAW, SHIFT, POINTS }

/** Draws one plan and turns touches into edits. Nothing runs between touches: it is redrawn only when something changes. */
class SitePlanView(context: Context, private val editor: PlanEditor, private val changed: (saved: Boolean) -> Unit, private val refused: (String) -> Unit) : View(context) {
    var tool = PlanTool.SELECT; set(v) { field = v; marks.clear(); invalidate() }
    var bitmap: Bitmap? = null; set(v) { field = v; invalidate() }
    var opacity = 100; set(v) { field = v; invalidate() }
    var square = true
    val marks = ArrayList<PlanPoint>()
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG); private val photo = Paint(Paint.FILTER_BITMAP_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * dp * AppTheme.scale / 100f; textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    /** Screen pixels for one metre and the place in the middle of the view. */
    private var zoom = 0.0; private var cx = 0.0; private var cy = 0.0
    private var held = -1; private var heldMark = -1; private var shift = PlanPoint(0.0, 0.0); private var moved = false; private var many = false
    private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init { isClickable = true; isFocusable = true; contentDescription = "Plan desenat. Trage pentru deplasare, două degete pentru mărire." }
    fun middle() = PlanPoint(cx, cy)
    private fun sx(p: PlanPoint) = ((p.x - cx) * zoom + width / 2.0).toFloat()
    private fun sy(p: PlanPoint) = ((p.y - cy) * zoom + height / 2.0).toFloat()
    private fun world(x: Float, y: Float) = PlanPoint((x - width / 2.0) / zoom + cx, (y - height / 2.0) / zoom + cy)
    fun screen(p: PlanPoint) = floatArrayOf(sx(p), sy(p))

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (zoom == 0.0) fit() }
    fun fit() {
        if (width == 0 || height == 0) return; val l = editor.current; val i = l.image
        val all = l.shapes.flatMap { it.points } + editor.draft + if (i == null) emptyList() else listOf(i.world(0.0, 0.0), i.world(i.width.toDouble(), 0.0), i.world(0.0, i.height.toDouble()), i.world(i.width.toDouble(), i.height.toDouble()))
        if (all.isEmpty()) { cx = 0.0; cy = 0.0; zoom = min(width, height) / 20.0; invalidate(); return }
        PlanMath.center(all).let { cx = it.x; cy = it.y }; val w = max(all.maxOf { it.x } - all.minOf { it.x }, .5); val h = max(all.maxOf { it.y } - all.minOf { it.y }, .5)
        zoom = min(width * .86 / w, height * .86 / h); invalidate()
    }
    fun zoomBy(k: Double, x: Float = width / 2f, y: Float = height / 2f) { if (zoom <= 0) return; val p = world(x, y); zoom = (zoom * k).coerceIn(.02, 20_000.0); cx = p.x - (x - width / 2.0) / zoom; cy = p.y - (y - height / 2.0) / zoom; invalidate() }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var fx = 0f; private var fy = 0f
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { fx = d.focusX; fy = d.focusY; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean { cx -= (d.focusX - fx) / zoom; cy -= (d.focusY - fy) / zoom; fx = d.focusX; fy = d.focusY; zoomBy(d.scaleFactor.toDouble(), d.focusX, d.focusY); return true }
    }).apply { isQuickScaleEnabled = false }

    private fun near(p: PlanPoint, x: Float, y: Float, reach: Int) = hypot(sx(p) - x, sy(p) - y) <= reach * dp
    private fun snap(p: PlanPoint, skip: Int? = null): PlanPoint? { val x = sx(p); val y = sy(p); return editor.current.shapes.filter { it.id != skip }.flatMap { it.points }.filter { near(it, x, y, 12) }.minByOrNull { it.distance(p) } }
    /** The corner under the finger keeps its distance from the finger, so touching it does not move it. */
    private fun dragged() = world(lastX, lastY) + shift

    override fun performClick(): Boolean { super.performClick(); return true }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (zoom <= 0) return false; pinch.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; moved = false; many = false; held = -1; heldMark = -1
                val at = world(e.x, e.y); val s = editor.shape
                if (tool == PlanTool.SELECT && s != null) { held = s.points.indices.filter { near(s.points[it], e.x, e.y, 26) }.minByOrNull { s.points[it].distance(at) } ?: -1; if (held >= 0) shift = s.points[held] - at }
                if (tool == PlanTool.POINTS) { heldMark = marks.indices.filter { near(marks[it], e.x, e.y, 26) }.minByOrNull { marks[it].distance(at) } ?: -1; if (heldMark >= 0) shift = marks[heldMark] - at } }
            MotionEvent.ACTION_POINTER_DOWN -> { many = true; held = -1; heldMark = -1; invalidate() }
            MotionEvent.ACTION_MOVE -> if (!many) { if (!moved && hypot(e.x - downX, e.y - downY) > slop) moved = true
                if (moved) { val dx = e.x - lastX; val dy = e.y - lastY; lastX = e.x; lastY = e.y; if (heldMark >= 0) marks[heldMark] = dragged() else if (held < 0 && !(tool == PlanTool.SHIFT && editor.shape != null)) { cx -= dx / zoom; cy -= dy / zoom }; invalidate() } }
            MotionEvent.ACTION_UP -> { parent?.requestDisallowInterceptTouchEvent(false); if (!many) { lastX = e.x; lastY = e.y; if (moved) drop() else tap(e.x, e.y); performClick() }; held = -1; heldMark = -1; moved = false; invalidate() }
            MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); held = -1; heldMark = -1; moved = false; invalidate() }
        }
        return true
    }
    private fun drop() { val s = editor.shape
        if (heldMark >= 0) changed(false)
        else if (held >= 0 && s != null) { val p = dragged(); editor.moveCorner(held, snap(p, s.id) ?: p); editor.corner = held; changed(true) }
        else if (tool == PlanTool.SHIFT && s != null) { editor.move(world(lastX, lastY) - world(downX, downY)); changed(true) } }
    private fun tap(x: Float, y: Float) { val p = world(x, y)
        try { when (tool) {
            PlanTool.DRAW -> { val first = editor.draft.firstOrNull(); if (first != null && editor.draft.size >= 3 && near(first, x, y, 20)) { editor.finish(true); changed(true) } else { val s = snap(p); editor.add(s ?: p, square && s == null); changed(false) } }
            PlanTool.POINTS -> if (heldMark < 0 && marks.size < 2) { marks += p; changed(false) }
            PlanTool.SHIFT -> Unit
            PlanTool.SELECT -> if (held >= 0) { editor.corner = held; changed(false) } else { val reach = 22 * dp / zoom; val l = editor.current.shapes
                // A line under the finger wins over an area around it, and a small area over a large one.
                val line = l.map { it to (PlanMath.nearestEdge(it, p)?.second ?: Double.MAX_VALUE) }.filter { it.second <= reach }.minByOrNull { it.second }?.first
                editor.selected = (line ?: l.filter { it.closed && PlanMath.inside(it.points, p) }.minByOrNull { PlanMath.area(it.points) })?.id; editor.corner = null; changed(false) }
        } } catch (e: IllegalArgumentException) { refused(e.message ?: "Operație imposibilă") } }

    private fun grid(c: Canvas) { var step = .1; val steps = doubleArrayOf(.1, .5, 1.0, 5.0, 10.0, 50.0, 100.0, 500.0, 1000.0, 5000.0); for (s in steps) { step = s; if (s * zoom >= 22 * dp) break }
        val a = world(0f, 0f); val b = world(width.toFloat(), height.toFloat()); paint.style = Paint.Style.STROKE; paint.strokeWidth = 1f; paint.color = AppTheme.palette.muted and 0xffffff or 0x33000000
        var x = ceil(a.x / step) * step; var n = 0; while (x <= b.x && n++ < 400) { val q = sx(PlanPoint(x, 0.0)); c.drawLine(q, 0f, q, height.toFloat(), paint); x += step }
        var y = ceil(a.y / step) * step; n = 0; while (y <= b.y && n++ < 400) { val q = sy(PlanPoint(0.0, y)); c.drawLine(0f, q, width.toFloat(), q, paint); y += step }
        if (editor.current.image?.scaled != false) { val w = (step * zoom).toFloat(); val top = height - 14 * dp; paint.color = AppTheme.palette.fg; paint.strokeWidth = 2 * dp; c.drawLine(12 * dp, top, 12 * dp + w, top, paint); words(c, if (step < 1) "${(step * 100).roundToInt()} cm" else "${step.roundToInt()} m", max(12 * dp + w / 2, 30 * dp), top - 6 * dp) } }
    private fun words(c: Canvas, s: String, x: Float, y: Float, color: Int = 0xff111827.toInt()) { label.style = Paint.Style.STROKE; label.strokeWidth = 3.5f * dp; label.color = 0xf0ffffff.toInt(); c.drawText(s, x, y, label); label.style = Paint.Style.FILL; label.color = color; c.drawText(s, x, y, label) }
    private fun line(c: Canvas, p: List<PlanPoint>, closed: Boolean, color: Int, wide: Float, fill: Boolean, dash: Boolean) { if (p.isEmpty()) return; val path = Path(); p.forEachIndexed { i, q -> if (i == 0) path.moveTo(sx(q), sy(q)) else path.lineTo(sx(q), sy(q)) }; if (closed) path.close()
        if (fill && closed) { paint.style = Paint.Style.FILL; paint.color = color and 0xffffff or 0x24000000; c.drawPath(path, paint) }
        paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND; paint.color = 0xd0ffffff.toInt(); paint.strokeWidth = (wide + 2.5f) * dp; c.drawPath(path, paint)
        paint.color = color; paint.strokeWidth = wide * dp; if (dash) paint.pathEffect = DashPathEffect(floatArrayOf(9 * dp, 5 * dp), 0f); c.drawPath(path, paint); paint.pathEffect = null }
    private fun dot(c: Canvas, p: PlanPoint, r: Float, color: Int) { paint.style = Paint.Style.FILL; paint.color = Color.WHITE; c.drawCircle(sx(p), sy(p), (r + 2) * dp, paint); paint.color = color; c.drawCircle(sx(p), sy(p), r * dp, paint) }
    private fun sides(c: Canvas, s: PlanShape) { for (i in 0 until s.edges) { val a = s.points[i]; val b = s.points[s.end(i)]; if (s.edge(i) * zoom >= 46 * dp) words(c, PlanMath.metres(s.edge(i)), (sx(a) + sx(b)) / 2, (sy(a) + sy(b)) / 2 + 4 * dp) } }

    override fun onDraw(c: Canvas) {
        super.onDraw(c); if (zoom <= 0) return; val l = editor.current; val i = l.image; val b = bitmap
        if (i != null && b != null && opacity > 0) { val k = (i.mpp * zoom * i.width / b.width).toFloat(); val o = PlanPoint(i.x, i.y); photo.alpha = opacity * 255 / 100
            c.drawBitmap(b, Matrix().apply { postScale(k, k); postRotate(Math.toDegrees(i.angle).toFloat()); postTranslate(sx(o), sy(o)) }, photo) }
        grid(c)
        for (raw in l.shapes.sortedByDescending { if (it.closed) PlanMath.area(it.points) else 0.0 }) { val on = raw.id == editor.selected; var s = raw
            if (on && moved && !many) { if (held in s.points.indices) s = s.copy(points = s.points.mapIndexed { n, q -> if (n == held) dragged() else q }) else if (tool == PlanTool.SHIFT) { val d = world(lastX, lastY) - world(downX, downY); s = s.copy(points = s.points.map { it + d }) } }
            line(c, s.points, s.closed, s.kind.color, if (on) 4f else 2.5f, s.kind.area, s.kind == PlanKind.FENCE)
            if (l.metric(s) && (on || editor.selected == null)) sides(c, s)
            if (s.closed) { val m = PlanMath.center(s.points); words(c, s.title, sx(m), sy(m), s.kind.color) }
            if (on) s.points.forEachIndexed { n, p -> dot(c, p, if (n == editor.corner) 8f else 6f, s.kind.color) } }
        val d = editor.draft; if (d.isNotEmpty()) { line(c, d, false, editor.kind.color, 3f, false, false); d.forEach { dot(c, it, 5f, editor.kind.color) }
            if (i?.scaled != false) for (n in 1 until d.size) if (d[n].distance(d[n - 1]) * zoom >= 46 * dp) words(c, PlanMath.metres(d[n].distance(d[n - 1])), (sx(d[n]) + sx(d[n - 1])) / 2, (sy(d[n]) + sy(d[n - 1])) / 2 + 4 * dp) }
        if (marks.size == 2) line(c, marks, false, 0xffc2255c.toInt(), 2.5f, false, true)
        marks.forEachIndexed { n, p -> val x = sx(p); val y = sy(p); paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * dp; paint.color = 0xffc2255c.toInt(); c.drawCircle(x, y, 11 * dp, paint); c.drawLine(x - 16 * dp, y, x + 16 * dp, y, paint); c.drawLine(x, y - 16 * dp, x, y + 16 * dp, paint); words(c, if (n == 0) "A" else "B", x + 20 * dp, y - 14 * dp, 0xffc2255c.toInt()) }
    }
}
