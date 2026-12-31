package ro.radioiot.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View

/** One hour with direct reception from one place: how many stations, and the farthest of them. */
data class AprsHour(val hour: Long, val lat: Double, val lon: Double, val stations: Int, val call: String, val km: Double)
/** What is normal around a place; [km] is null until enough hours are known. */
data class AprsUsual(val hours: Int, val days: Int, val km: Double?)
/** A link much longer than what was normal there, [usual] km at that moment. */
data class AprsRare(val at: Long, val tx: Boolean, val call: String, val km: Double, val usual: Double)
data class AprsDay(val label: String, val km: Double?)

/** Distances in kilometres, one bar each; an empty place means that nothing was received. A touch shows one value. */
internal class AprsBars(c: Context, private val title: String) : View(c) {
    private var list = emptyList<AprsDay>(); private var none = ""; private var touch = -1f; private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun show(l: List<AprsDay>, missing: String) { if (l == list && missing == none && contentDescription != null) return; list = l; none = missing
        contentDescription = "${Tr.of(title)}: " + (l.filter { it.km != null }.maxByOrNull { it.km!! }?.let { "${it.label}, ${value(it.km!!)}" } ?: Tr.of(missing)); invalidate() }
    private fun value(v: Double) = "${Math.round(v)} km"
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (140 * resources.displayMetrics.density * maxOf(1f, AppTheme.scale / 100f)).toInt())
    @android.annotation.SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent): Boolean { if (list.none { it.km != null }) return false; when (e.actionMasked) { MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> touch = e.x; MotionEvent.ACTION_CANCEL -> touch = -1f }; invalidate(); return true }
    override fun onDraw(c: Canvas) { val d = resources.displayMetrics.density; val k = d * AppTheme.scale / 100f; val pal = AppTheme.palette
        fun txt(t: String, x: Float, y: Float, color: Int, size: Float, place: Float = 0f) { p.style = Paint.Style.FILL; p.color = color; p.textSize = size * k; c.drawText(t, x - p.measureText(t) * place, y, p) }
        txt(Tr.of(title), 0f, 14 * k, pal.muted, 12f); val high = list.mapNotNull { it.km }.maxOrNull(); if (high == null) { txt(Tr.of(none), 0f, 58 * k, pal.muted, 13f); return }
        val hi = top(high); val top = 42 * k; val bottom = height - 18 * k; val right = width - 40 * k; val slot = right / list.size; val w = minOf(slot - 2 * d, 24 * d).coerceAtLeast(1f)
        p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = pal.stroke; for (f in listOf(0f, .5f, 1f)) { val y = bottom - (bottom - top) * f; c.drawLine(0f, y, right, y, p) }
        txt("${Math.round(hi)}", width.toFloat(), top + 4 * k, pal.muted, 11f, 1f); txt("0", width.toFloat(), bottom + 4 * k, pal.muted, 11f, 1f)
        val at = if (touch < 0) -1 else (touch / slot).toInt().coerceIn(0, list.size - 1)
        list.forEachIndexed { i, x -> val v = x.km ?: return@forEachIndexed; val l = i * slot + (slot - w) / 2; val y = (bottom - (bottom - top) * (v / hi)).toFloat(); val r = minOf(4 * d, w / 2, bottom - y)
            p.style = Paint.Style.FILL; p.color = if (at < 0 || at == i) pal.accent else pal.stroke; c.drawRoundRect(l, y, l + w, bottom, r, r, p); c.drawRect(l, bottom - r, l + w, bottom, p) }
        val s = if (at >= 0) at else list.indices.maxByOrNull { list[it].km ?: -1.0 }!!; txt("${list[s].label}: " + (list[s].km?.let(::value) ?: Tr.of("nicio recepție")), 0f, 32 * k, pal.fg, 13f)
        for ((i, place) in listOf(0 to 0f, list.size / 2 to .5f, list.size - 1 to 1f)) txt(list[i].label, if (place == 0f) 0f else if (place == 1f) right else (i + .5f) * slot, height - 3 * k, pal.muted, 11f, place)
    }
    companion object { /** Round end of the scale: 1, 2 or 5 times a power of ten. */ fun top(v: Double): Double { var s = 10.0; while (true) { for (m in listOf(1, 2, 5)) if (s * m >= v) return s * m; s *= 10 } } }
}
