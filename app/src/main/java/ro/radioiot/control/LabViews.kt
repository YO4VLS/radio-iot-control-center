package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/** Compass that turns with the phone: the top is where the antenna looks, the arrow is where it should look. */
class LabCompass(c: Context, private val ui: PanelUi) : View(c) {
    private var heading: Double? = null; private var target: Double? = null; private var beam = 0.0; private var elevation = 0.0; private var wanted: Double? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val path = Path(); private val box = RectF()
    init { tag = "lab:compass"; contentDescription = "Busola antenei" }
    fun show(h: Double?, el: Double, t: Double?, up: Double?, width: Double) { heading = h; elevation = el; target = t; wanted = up; beam = width; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), min(MeasureSpec.getSize(w), ui.dp(300)))
    override fun onDraw(c: Canvas) {
        val d = ui.dp(100) / 100f; val gauge = 34 * d; val x = (width - gauge) / 2f; val y = height / 2f; val r = min(x, y) - 14 * d; val h = heading ?: 0.0
        p.style = Paint.Style.FILL; p.color = ui.surface2; c.drawCircle(x, y, r, p)
        fun at(deg: Double, k: Float): PointF { val a = Math.toRadians(deg - h - 90); return PointF(x + (cos(a) * r * k).toFloat(), y + (sin(a) * r * k).toFloat()) }
        val good = target?.let { heading != null && abs(AntennaAim.off(h, it)) <= 3 } == true; val tone = if (good) AppTheme.palette.good else ui.accent
        if (beam > 0) { p.color = tone; p.alpha = 45; box.set(x - r, y - r, x + r, y + r); c.drawArc(box, (-90 - beam / 2).toFloat(), beam.toFloat(), true, p); p.alpha = 255 }
        p.style = Paint.Style.STROKE; p.color = ui.muted
        for (g in 0 until 360 step 10) { p.strokeWidth = (if (g % 30 == 0) 2.2f else 1.1f) * d; val a = at(g.toDouble(), 1f); val b = at(g.toDouble(), if (g % 30 == 0) .91f else .95f); c.drawLine(a.x, a.y, b.x, b.y, p) }
        p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD
        listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, Tr.west to 270.0).forEach { (s, g) -> p.color = if (g == 0.0) 0xffe05252.toInt() else ui.fg; p.textSize = 17 * d; val q = at(g, .79f); c.drawSaid(s, q.x, q.y + 6 * d, p) }
        target?.let { t -> val a = at(t, .97f); val b = at(t, .3f); val g = Math.toDegrees(atan2((a.y - b.y).toDouble(), (a.x - b.x).toDouble())).toFloat(); p.color = tone; p.strokeWidth = 5 * d; p.strokeCap = Paint.Cap.ROUND; c.drawLine(b.x, b.y, a.x, a.y, p)
            c.save(); c.translate(a.x, a.y); c.rotate(g); path.rewind(); path.moveTo(4 * d, 0f); path.lineTo(-18 * d, -10 * d); path.lineTo(-18 * d, 10 * d); path.close(); c.drawPath(path, p); c.restore() }
        // Fixed mark: the direction of the antenna.
        p.color = ui.fg; path.rewind(); path.moveTo(x, y - r + 4 * d); path.lineTo(x - 9 * d, y - r - 12 * d); path.lineTo(x + 9 * d, y - r - 12 * d); path.close(); c.drawPath(path, p)
        p.textSize = 34 * d; c.drawSaid(if (heading == null) "—" else "${h.roundToInt().mod(360)}°", x, y + 12 * d, p)
        val gx = width - 14 * d; val top = y - r; val len = 2 * r; fun v(e: Double) = (top + len * (90 - e.coerceIn(-90.0, 90.0)) / 180).toFloat()
        p.strokeWidth = 4 * d; p.color = ui.stroke; c.drawLine(gx, top, gx, top + len, p); p.color = ui.muted; p.strokeWidth = 2 * d; c.drawLine(gx - 7 * d, v(0.0), gx + 7 * d, v(0.0), p)
        wanted?.let { p.color = tone; c.drawCircle(gx, v(it), 7 * d, p) }; if (heading != null) { p.color = ui.fg; p.strokeWidth = 4 * d; c.drawLine(gx - 11 * d, v(elevation), gx + 11 * d, v(elevation), p) }
        p.textAlign = Paint.Align.LEFT; p.typeface = Typeface.DEFAULT
    }
}

/** Terrain between two antennas, with the curve of the Earth, the direct line and the zone that must stay free. */
class LabProfile(c: Context, private val ui: PanelUi) : View(c) {
    private var path: Terrain.Path? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Path()
    init { tag = "lab:profile"; contentDescription = "Profilul terenului" }
    fun show(x: Terrain.Path?) { path = x; if (x != null) contentDescription = "Profilul terenului, ${Terrain.km(x.km)}. ${Terrain.verdict(x)}"; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), min(MeasureSpec.getSize(w) * 6 / 10, ui.dp(260)))
    override fun onDraw(c: Canvas) {
        val t = path ?: return; val d = ui.dp(100) / 100f; val left = 40 * d; val right = width - 10 * d; val top = 12 * d; val low = height - 22 * d; val n = t.points
        fun ground(q: Terrain.Point) = q.ground + Terrain.bulge(q.km, t.km - q.km)
        fun ray(k: Double) = t.from + (t.to - t.from) * k / t.km
        fun zone(k: Double) = if (k <= 0 || k >= t.km) 0.0 else Terrain.fresnel(k, t.km - k, t.mhz)
        val high = max(n.maxOf(::ground), n.maxOf { ray(it.km) + .6 * zone(it.km) }); val deep = min(n.minOf(::ground), n.minOf { ray(it.km) - .6 * zone(it.km) }).coerceAtLeast(n.minOf(::ground) - (high - n.minOf(::ground)) * .15); val span = max(20.0, high - deep) * 1.06
        fun x(k: Double) = (left + (right - left) * k / t.km).toFloat()
        fun y(m: Double) = (low - (low - top) * (m - deep) / span).toFloat()
        p.textSize = 10.5f * d; p.style = Paint.Style.FILL; for (i in 0..3) { val m = deep + span * i / 3; p.color = ui.stroke; p.strokeWidth = d; c.drawLine(left, y(m), right, y(m), p); p.color = ui.muted; p.textAlign = Paint.Align.RIGHT; c.drawSaid("${m.roundToInt()}", left - 5 * d, y(m) + 4 * d, p) }
        line.rewind(); n.forEachIndexed { i, q -> if (i == 0) line.moveTo(x(q.km), y(ray(q.km))) else line.lineTo(x(q.km), y(ray(q.km) + .6 * zone(q.km))) }; n.asReversed().forEach { q -> line.lineTo(x(q.km), y(ray(q.km) - .6 * zone(q.km))) }; line.close(); p.color = ui.accent; p.alpha = 50; c.drawPath(line, p); p.alpha = 255
        line.rewind(); line.moveTo(x(0.0), low); n.forEach { line.lineTo(x(it.km), y(ground(it))) }; line.lineTo(x(t.km), low); line.close(); p.color = 0xff8a7355.toInt(); c.drawPath(line, p)
        val tone = if (t.open) AppTheme.palette.good else if (t.visible) AppTheme.palette.warn else 0xffe05252.toInt(); p.strokeWidth = 2.5f * d; p.color = tone; c.drawLine(x(0.0), y(t.from), x(t.km), y(t.to), p)
        p.strokeWidth = 3 * d; p.color = ui.fg; c.drawLine(x(0.0), y(ground(n.first())), x(0.0), y(t.from), p); c.drawLine(x(t.km), y(ground(n.last())), x(t.km), y(t.to), p)
        if (!t.open) t.worst?.let { p.color = tone; c.drawCircle(x(it.km), y(ground(it)), 5 * d, p) }
        p.color = ui.muted; p.textAlign = Paint.Align.LEFT; c.drawSaid("Tu", left, height - 6 * d, p); p.textAlign = Paint.Align.CENTER; c.drawSaid(Terrain.km(t.km / 2), x(t.km / 2), height - 6 * d, p); p.textAlign = Paint.Align.RIGHT; c.drawSaid(Terrain.km(t.km), right, height - 6 * d, p); p.textAlign = Paint.Align.LEFT
    }
}

/** Relative reception pattern; an older measurement can be drawn under the new one. */
class LabPolar(c: Context, private val ui: PanelUi) : View(c) {
    private var now: AntennaPattern.Result? = null; private var old: AntennaPattern.Result? = null; private var heading: Double? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG); private val line = Path()
    init { tag = "lab:polar"; contentDescription = "Diagrama antenei" }
    fun show(r: AntennaPattern.Result?, other: AntennaPattern.Result?, h: Double?) { now = r; old = other; heading = h; contentDescription = "Diagrama antenei" + if (r == null) "" else ". " + AntennaPattern.words(r).replace('\n', ','); invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), min(MeasureSpec.getSize(w), ui.dp(320)))
    override fun onDraw(c: Canvas) {
        val d = ui.dp(100) / 100f; val x = width / 2f; val y = height / 2f; val r = min(x, y) - 20 * d
        fun at(deg: Double, k: Double): PointF { val a = Math.toRadians(deg - 90); return PointF(x + (cos(a) * r * k).toFloat(), y + (sin(a) * r * k).toFloat()) }
        p.style = Paint.Style.FILL; p.color = ui.surface2; c.drawCircle(x, y, r, p); p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = ui.stroke
        for (k in 1..3) c.drawCircle(x, y, r * k / 3, p); for (g in 0 until 360 step 30) { val b = at(g.toDouble(), 1.0); c.drawLine(x, y, b.x, b.y, p) }
        fun draw(v: AntennaPattern.Result, color: Int, fill: Boolean) { p.color = color
            fun part(i: Int) = v.db[i.mod(v.db.size)]?.let { at(i * AntennaPattern.STEP.toDouble(), ((it + LOW) / LOW).coerceIn(0.02, 1.0)) }
            if (fill && v.db.all { it != null }) { line.rewind(); v.db.indices.forEach { i -> val q = part(i)!!; if (i == 0) line.moveTo(q.x, q.y) else line.lineTo(q.x, q.y) }; line.close(); p.style = Paint.Style.FILL; p.alpha = 55; c.drawPath(line, p); p.alpha = 255 }
            p.style = Paint.Style.STROKE; p.strokeWidth = (if (fill) 3 else 2) * d; p.strokeCap = Paint.Cap.ROUND; for (i in v.db.indices) { val a = part(i) ?: continue; val b = part(i + 1); if (b != null) c.drawLine(a.x, a.y, b.x, b.y, p) else c.drawPoint(a.x, a.y, p) } }
        old?.let { draw(it, AppTheme.palette.warn, false) }; now?.let { draw(it, ui.accent, true) }
        p.style = Paint.Style.STROKE; heading?.let { p.color = ui.fg; p.strokeWidth = 2 * d; val b = at(it, 1.0); c.drawLine(x, y, b.x, b.y, p) }
        p.style = Paint.Style.FILL; p.color = ui.muted; p.textSize = 10.5f * d; for (k in 1..2) c.drawSaid("−${LOW.toInt() * (3 - k) / 3} dB", x + 4 * d, y - r * k / 3 - 3 * d, p); p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 13 * d
        listOf("N" to 0.0, "E" to 90.0, "S" to 180.0, Tr.west to 270.0).forEach { (s, g) -> val b = at(g, 1.09); c.drawSaid(s, b.x, b.y + 5 * d, p) }; p.textAlign = Paint.Align.LEFT; p.typeface = Typeface.DEFAULT
    }
    private companion object { const val LOW = 30.0 }
}
