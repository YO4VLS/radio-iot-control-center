package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.min

/** The sky seen from here: horizon at the edge, straight up in the middle. Shows the path of one pass and the satellite. */
class SatSkyView(c: Context, private val ui: PanelUi) : View(c) {
    private var path = emptyList<Look>(); private var now: Look? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Path()
    init { tag = "sat:sky"; describe() }
    fun show(l: List<Look>) { path = l; describe(); invalidate() }
    fun live(l: Look?) { if (l == null && now == null) return; now = l; invalidate() }
    private fun describe() { contentDescription = "Harta cerului" + if (path.isEmpty()) "" else ": apare dinspre ${SatGuide.direction(path.first().azimuth)}, urcă la ${path.maxOf { it.elevation }.toInt()} grade spre ${SatGuide.direction(path.maxBy { it.elevation }.azimuth)}, dispare spre ${SatGuide.direction(path.last().azimuth)}" }
    override fun onMeasure(w: Int, h: Int) { val s = min(MeasureSpec.getSize(w), ui.dp(260)); setMeasuredDimension(MeasureSpec.getSize(w), s) }
    override fun onDraw(c: Canvas) {
        val d = ui.dp(100) / 100f; val x = width / 2f; val y = height / 2f; val r = min(x, y) - 20 * d
        p.style = Paint.Style.FILL; p.color = ui.surface2; c.drawCircle(x, y, r, p); p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = ui.stroke
        for (e in listOf(0, 30, 60)) c.drawCircle(x, y, r * (90 - e) / 90, p); c.drawLine(x - r, y, x + r, y, p); c.drawLine(x, y - r, x, y + r, p)
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.textSize = 13 * d; p.color = ui.muted; p.typeface = Typeface.DEFAULT_BOLD
        c.drawSaid("N", x, y - r - 6 * d, p); c.drawSaid("S", x, y + r + 15 * d, p); c.drawSaid("E", x + r + 11 * d, y + 5 * d, p); c.drawSaid(Tr.west, x - r - 11 * d, y + 5 * d, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 10 * d; c.drawSaid("30°", x + 11 * d, y - r * 2 / 3 + 11 * d, p); c.drawSaid("60°", x + 11 * d, y - r / 3 + 11 * d, p)
        fun at(l: Look) = SatGuide.sky(l).let { (a, b) -> PointF(x + (a * r).toFloat(), y + (b * r).toFloat()) }
        if (path.size > 1) { val q = path.map(::at); line.rewind(); q.forEachIndexed { i, v -> if (i == 0) line.moveTo(v.x, v.y) else line.lineTo(v.x, v.y) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 3.5f * d; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND; p.color = ui.accent; c.drawPath(line, p)
            // The arrow shows the direction of flight.
            val m = q.size * 2 / 3; val a = Math.toDegrees(kotlin.math.atan2((q[m].y - q[m - 1].y).toDouble(), (q[m].x - q[m - 1].x).toDouble())).toFloat(); c.save(); c.translate(q[m].x, q[m].y); c.rotate(a); c.drawLine(0f, 0f, -9 * d, -7 * d, p); c.drawLine(0f, 0f, -9 * d, 7 * d, p); c.restore()
            p.style = Paint.Style.FILL; p.color = ui.surface; c.drawCircle(q[0].x, q[0].y, 5 * d, p); p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d; p.color = ui.accent; c.drawCircle(q[0].x, q[0].y, 5 * d, p); p.style = Paint.Style.FILL }
        now?.takeIf { it.elevation > 0 }?.let { val v = at(it); p.style = Paint.Style.FILL; p.color = AppTheme.palette.warn; c.drawCircle(v.x, v.y, 8 * d, p); p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = ui.fg; c.drawCircle(v.x, v.y, 8 * d, p); p.style = Paint.Style.FILL }
        p.textAlign = Paint.Align.LEFT
    }
}

/** The world with the satellite, the area that hears it and its next turn. Uses the map stored in the application. */
class SatWorldView(c: Context, private val ui: PanelUi) : View(c) {
    private var under: SatGuide.Under? = null; private var ring = emptyList<Pair<Double, Double>>(); private var turn = emptyList<Pair<Double, Double>>(); private var home: Pair<Double, Double>? = null
    private var base: Bitmap? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Path()
    init { tag = "sat:world"; contentDescription = "Harta lumii cu satelitul"; BaseMap.load(c) { post { base = null; invalidate() } } }
    fun show(u: SatGuide.Under?, next: List<Pair<Double, Double>>?, me: Pair<Double, Double>?) { under = u; ring = u?.let { SatGuide.footprint(it) }.orEmpty(); if (next != null) turn = next; home = me; contentDescription = "Harta lumii" + if (u == null) "" else ": satelitul este deasupra punctului ${SatGuide.place(u)}"; invalidate() }
    /** Borders and names would hide the satellite at this size. */
    private fun plain(d: MapData) = MapData(d.shapes.filter { it.kind == MapFile.LAND || it.kind == MapFile.COAST }, emptyList())
    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s * 56 / 100) }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) { base = null }
    override fun onDraw(c: Canvas) {
        if (width == 0) return; val d = ui.dp(100) / 100f; val data = BaseMap.data
        val b = base ?: Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).also { x -> val k = Canvas(x); if (data != null) { BaseMap.draw(k, plain(data), .5, .5, width.toDouble(), 0, width, height, resources.displayMetrics.density, Paint()); base = x } else k.drawColor(ui.surface2) }
        c.drawBitmap(b, 0f, 0f, null)
        fun x(lon: Double) = (AprsMercator.x(lon) * width).toFloat()
        fun y(lat: Double) = ((AprsMercator.y(lat) - .5) * width + height / 2.0).toFloat()
        fun draw(l: List<Pair<Double, Double>>) { line.rewind(); var last = Float.NaN; for ((la, lo) in l) { val v = x(lo); if (last.isNaN() || kotlin.math.abs(v - last) > width / 2f) line.moveTo(v, y(la)) else line.lineTo(v, y(la)); last = v }; c.drawPath(line, p) }
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = ui.accent; p.pathEffect = DashPathEffect(floatArrayOf(5 * d, 5 * d), 0f); draw(turn); p.pathEffect = null; p.strokeWidth = 2.5f * d; p.color = AppTheme.palette.warn; draw(ring); p.style = Paint.Style.FILL
        home?.let { (la, lo) -> p.color = 0xff3b82f6.toInt(); c.drawCircle(x(lo), y(la), 5 * d, p); p.color = Color.WHITE; c.drawCircle(x(lo), y(la), 2 * d, p) }
        under?.let { p.color = AppTheme.palette.warn; c.drawCircle(x(it.lon), y(it.lat), 7 * d, p); p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = ui.fg; c.drawCircle(x(it.lon), y(it.lat), 7 * d, p); p.style = Paint.Style.FILL }
    }
}
