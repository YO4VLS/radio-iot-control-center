package ro.radioiot.control

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private fun levelColor(level: Int) = AppTheme.palette.let { if (level >= 3) it.good else if (level == 2) it.warn else it.danger }

/** Half-circle signal meter: arc and needle show dBm, the word says what it means, so colour is never the only cue. */
class CellGauge(c: Context, private val ui: PanelUi) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var tech = "4G LTE"; private var dbm: Int? = null
    init { tag = "cell:gauge" }
    fun show(tech: String, dbm: Int?) { this.tech = tech; this.dbm = dbm
        contentDescription = dbm?.let { "Putere semnal $it dBm, ${CellExplain.word(CellExplain.level(tech, it)).lowercase()}" } ?: "Putere semnal necunoscută"; invalidate() }
    override fun onMeasure(w: Int, h: Int) { val width = MeasureSpec.getSize(w); setMeasuredDimension(width, (ui.dp(28) + radius(width)).toInt()) }
    private fun radius(width: Int) = min(width / 2f - ui.dp(34), ui.dp(160).toFloat())
    override fun onDraw(c: Canvas) {
        val pal = AppTheme.palette; val thick = ui.dp(16).toFloat(); val r = radius(width); val x = width / 2f; val y = ui.dp(22) + r
        val box = RectF(x - r, y - r, x + r, y + r); val (lo, hi) = CellExplain.range(tech)
        fun part(v: Int) = ((v - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f)
        p.style = Paint.Style.STROKE; p.strokeWidth = thick; p.strokeCap = Paint.Cap.BUTT; p.color = pal.stroke; c.drawArc(box, 180f, 180f, false, p)
        val v = dbm; if (v != null) { p.color = levelColor(CellExplain.level(tech, v)); c.drawArc(box, 180f, 180f * part(v), false, p) }
        // Gaps and numbers mark where one word becomes the next.
        p.style = Paint.Style.FILL; p.textSize = ui.dp(11).toFloat(); p.textAlign = Paint.Align.CENTER
        for (l in CellExplain.limits(tech)) { val a = Math.PI * (1 + part(l)); val s = sin(a).toFloat(); val k = cos(a).toFloat()
            p.color = pal.surface; p.strokeWidth = ui.dp(2).toFloat(); c.drawLine(x + k * (r - thick / 2), y + s * (r - thick / 2), x + k * (r + thick / 2), y + s * (r + thick / 2), p)
            p.color = pal.muted; c.drawText("$l", x + k * (r + thick / 2 + ui.dp(12)), y + s * (r + thick / 2 + ui.dp(8)) + ui.dp(3), p) }
        if (v != null) { val a = Math.PI * (1 + part(v)); p.color = pal.fg; p.strokeWidth = ui.dp(3).toFloat(); p.strokeCap = Paint.Cap.ROUND
            c.drawLine(x + cos(a).toFloat() * (r - thick * 1.5f), y + sin(a).toFloat() * (r - thick * 1.5f), x + cos(a).toFloat() * (r + thick / 2), y + sin(a).toFloat() * (r + thick / 2), p) }
        p.color = pal.fg; p.isFakeBoldText = true; p.textSize = ui.dp(30).toFloat(); c.drawText(v?.let { "$it dBm" } ?: "—", x, y - ui.dp(26), p)
        p.textSize = ui.dp(17).toFloat(); c.drawText(v?.let { CellExplain.word(CellExplain.level(tech, it)) } ?: "Fără măsurare", x, y, p); p.isFakeBoldText = false
    }
}

/** Signal over the last minutes: one line, one scale, a gap where the modem gave nothing for a while. */
class CellHistory(c: Context, private val ui: PanelUi) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var tech = "4G LTE"; private var rows: List<Pair<Long, Int>> = emptyList(); private var now = 0L
    init { tag = "cell:history" }
    fun show(tech: String, rows: List<Pair<Long, Int>>, now: Long) { this.tech = tech; this.rows = rows; this.now = now
        contentDescription = "Semnalul în ultimele 3 minute" + if (rows.isEmpty()) "" else ", între ${rows.minOf { it.second }} și ${rows.maxOf { it.second }} dBm"; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(120))
    override fun onDraw(c: Canvas) {
        val pal = AppTheme.palette; val left = ui.dp(38).toFloat(); val right = width - ui.dp(8).toFloat(); val top = ui.dp(8).toFloat(); val bottom = height - ui.dp(22).toFloat()
        val (lo, hi) = CellExplain.range(tech); fun y(v: Int) = bottom - ((v - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f) * (bottom - top)
        fun x(t: Long) = right - (now - t).toFloat() / SPAN * (right - left)
        p.style = Paint.Style.FILL; p.textSize = ui.dp(11).toFloat(); p.strokeWidth = 1f
        for (l in CellExplain.limits(tech).filterIndexed { i, _ -> i % 2 == 1 } + lo) { p.color = pal.stroke; c.drawLine(left, y(l), right, y(l), p); p.color = pal.muted; p.textAlign = Paint.Align.RIGHT; c.drawText("$l", left - ui.dp(5), y(l) + ui.dp(4), p) }
        p.textAlign = Paint.Align.LEFT; c.drawText("acum 3 min", left, height - ui.dp(5).toFloat(), p); p.textAlign = Paint.Align.RIGHT; c.drawText("acum", right, height - ui.dp(5).toFloat(), p)
        val shown = rows.filter { now - it.first in 0..SPAN }; if (shown.isEmpty()) return
        val path = Path(); var before = Long.MIN_VALUE; for ((t, v) in shown) { if (before == Long.MIN_VALUE || t - before > 30_000) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)); before = t }
        p.color = pal.accent; p.style = Paint.Style.STROKE; p.strokeWidth = ui.dp(2).toFloat(); p.strokeJoin = Paint.Join.ROUND; c.drawPath(path, p)
        p.style = Paint.Style.FILL; shown.last().let { (t, v) -> c.drawCircle(x(t), y(v), ui.dp(4).toFloat(), p) }
    }
    companion object { const val SPAN = 180_000L }
}

/** Thin bar for a neighbour cell; the number and the word stand beside it as text. */
class CellBar(c: Context, private val ui: PanelUi, private val tech: String, private val dbm: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ui.dp(8))
    override fun onDraw(c: Canvas) { val (lo, hi) = CellExplain.range(tech); val r = height / 2f
        p.color = AppTheme.palette.stroke; c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.color = levelColor(CellExplain.level(tech, dbm)); c.drawRoundRect(0f, 0f, maxOf(height.toFloat(), width * ((dbm - lo).toFloat() / (hi - lo)).coerceIn(0f, 1f)), height.toFloat(), r, r, p) }
}
