package ro.radioiot.control

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/** Four bars, like the signal of a phone. */
class HfBars(c: Context, private val ui: PanelUi, private val level: Int, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onDraw(c: Canvas) { val g = width / 15f; val w = (width - 3 * g) / 4
        for (i in 0..3) { p.color = if (i < level) color else ui.stroke; val x = i * (w + g); c.drawRoundRect(x, height * (3 - i) / 4.6f, x + w, height.toFloat(), w / 3, w / 3, p) } }
}

/** Day, night and the grey line on the map stored in the application. */
class HfSunMap(c: Context, private val ui: PanelUi) : View(c) {
    private var home: Pair<Double, Double>? = null; private var other: Pair<Double, Double>? = null; private var at = 0L
    private var base: Bitmap? = null; private var shade: Bitmap? = null; private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); private val area = RectF()
    init { tag = "hf:map"; contentDescription = "Harta lumii cu ziua și noaptea"; BaseMap.load(c) { post { base = null; invalidate() } } }
    fun show(ms: Long, me: Pair<Double, Double>?, far: Pair<Double, Double>?) { if (shade == null || ms - at !in 0..60_000) { at = ms; shade = dusk(ms) }; home = me; other = far; invalidate() }
    override fun onMeasure(w: Int, h: Int) { val s = MeasureSpec.getSize(w); setMeasuredDimension(s, s * 56 / 100) }
    override fun onSizeChanged(w: Int, h: Int, a: Int, b: Int) { base = null }
    /** Same projection as the map: Mercator, the full width of the world. */
    private fun dusk(ms: Long): Bitmap { val w = 200; val h = 112; val s = HfGuide.Sun(ms); val px = IntArray(w * h)
        for (j in 0 until h) { val lat = Math.toDegrees(atan(sinh(2 * PI * -((j + .5) - h / 2.0) / w))); for (i in 0 until w) { val e = s.elevation(lat, (i + .5) / w * 360 - 180)
            px[j * w + i] = if (abs(e) < 2.5) Color.argb((150 * (1 - abs(e) / 2.5)).toInt() + if (e < 0) 40 else 0, 255, 150, 40) else if (e < 0) Color.argb((50 + min(-e, 18.0) * 6).toInt(), 4, 10, 35) else Color.argb(46, 255, 236, 170) } }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888) }
    override fun onDraw(c: Canvas) {
        if (width == 0) return; val d = ui.dp(100) / 100f; val data = BaseMap.data
        val b = base ?: Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565).also { x -> val k = Canvas(x); if (data != null) { BaseMap.draw(k, MapData(data.shapes.filter { it.kind == MapFile.LAND || it.kind == MapFile.COAST }, emptyList()), .5, .5, width.toDouble(), 0, width, height, resources.displayMetrics.density, Paint()); base = x } else k.drawColor(ui.surface2) }
        c.drawBitmap(b, 0f, 0f, null); area.set(0f, 0f, width.toFloat(), height.toFloat()); p.color = Color.BLACK; shade?.let { c.drawBitmap(it, null, area, p) }
        fun dot(q: Pair<Double, Double>, color: Int) { val x = (AprsMercator.x(q.second) * width).toFloat(); val y = ((AprsMercator.y(q.first) - .5) * width + height / 2.0).toFloat(); p.color = Color.WHITE; c.drawCircle(x, y, 7 * d, p); p.color = color; c.drawCircle(x, y, 5 * d, p) }
        other?.let { dot(it, 0xffe05252.toInt()) }; home?.let { dot(it, 0xff3b82f6.toInt()) }
    }
}
