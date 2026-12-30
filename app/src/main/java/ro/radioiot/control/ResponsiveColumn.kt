package ro.radioiot.control

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.LinearLayout
import android.widget.TextView
import java.util.WeakHashMap

/**
 * Vertical list that uses a wide window: neighbouring cards share columns and neighbouring buttons share rows.
 * On phones, in weighted layouts and when its width is not fixed it behaves exactly like LinearLayout.
 */
open class ResponsiveColumn(context: Context) : LinearLayout(context) {
    var maxColumns = 3
    /** Width of the first column relative to the others. */
    var lead = 1f
    private class Slot(val count: Int, val column: Int)
    private val slots = WeakHashMap<View, Slot>()
    private val places = HashMap<View, IntArray>()
    private var arranged = false
    private fun dp(n: Int) = (n * resources.displayMetrics.density * AppTheme.scale / 100f + .5f).toInt()

    init { orientation = VERTICAL }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        // Baseline alignment clips buttons whose label needs a second line.
        if (child is LinearLayout && child.orientation == HORIZONTAL) child.isBaselineAligned = false
    }

    private fun margins(v: View) = v.layoutParams as LayoutParams
    private fun measure(v: View, width: Int, wrap: Boolean = false) {
        val lp = margins(v)
        val w = if (wrap) MeasureSpec.makeMeasureSpec(width, MeasureSpec.AT_MOST)
            else ViewGroup.getChildMeasureSpec(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), 0, lp.width)
        v.measure(w, ViewGroup.getChildMeasureSpec(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), 0, lp.height))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val total = MeasureSpec.getSize(widthMeasureSpec)
        val inner = total - paddingLeft - paddingRight
        val views = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != GONE }
        arranged = orientation == VERTICAL && MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY && inner >= dp(520) &&
            DesktopLayout.multi(resources.configuration.screenWidthDp * 100 / AppTheme.scale) && views.none { margins(it).weight > 0f }
        if (!arranged) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        places.clear()
        val gap = dp(14)
        val columns = DesktopLayout.columns(inner * 100 / dp(100)).coerceAtMost(maxColumns)
        fun isButton(v: View) = v is Button && v !is CompoundButton
        var y = paddingTop
        var i = 0
        while (i < views.size) {
            val v = views[i]
            var end = i + 1
            if (v is CardLayout && columns > 1) {
                while (end < views.size && views[end] is CardLayout) end++
                y = cards(views.subList(i, end), columns, inner, gap, y)
            } else if (isButton(v)) {
                while (end < views.size && isButton(views[end])) end++
                y = buttons(views.subList(i, end), inner, y)
            } else {
                val lp = margins(v)
                // Long lines and very wide fields are hard to use on a monitor.
                val width = (inner - lp.leftMargin - lp.rightMargin).let { if (v is TextView) minOf(it, dp(900)) else it }
                measure(v, width)
                y += lp.topMargin
                places[v] = intArrayOf(paddingLeft + lp.leftMargin, y)
                y += v.measuredHeight + lp.bottomMargin
            }
            i = end
        }
        setMeasuredDimension(total, resolveSize(maxOf(y + paddingBottom, suggestedMinimumHeight), heightMeasureSpec))
    }

    private fun cards(group: List<View>, columns: Int, inner: Int, gap: Int, top: Int): Int {
        val n = minOf(columns, group.size)
        val weight = if (n > 1) lead else 1f
        val unit = (inner - gap * (n - 1)) / (weight + n - 1)
        val widths = IntArray(n) { if (it == 0) (unit * weight).toInt() else unit.toInt() }
        val bottoms = IntArray(n) { top }
        for (v in group) {
            // The column is chosen once; live text may change heights without making cards jump.
            val column = slots[v]?.takeIf { it.count == n }?.column
                ?: bottoms.indices.minByOrNull { bottoms[it] }!!.also { slots[v] = Slot(n, it) }
            val lp = margins(v)
            measure(v, widths[column])
            places[v] = intArrayOf(paddingLeft + widths.take(column).sum() + gap * column, bottoms[column] + lp.topMargin)
            bottoms[column] += lp.topMargin + v.measuredHeight + lp.bottomMargin
        }
        return bottoms.maxOrNull()!!
    }

    private fun buttons(group: List<View>, inner: Int, top: Int): Int {
        val gap = dp(3)
        var x = 0; var y = top; var row = 0
        for (v in group) {
            measure(v, inner, wrap = true)
            if (x > 0 && x + v.measuredWidth > inner) { y += row + gap; x = 0; row = 0 }
            places[v] = intArrayOf(paddingLeft + x, y)
            x += v.measuredWidth + gap
            row = maxOf(row, v.measuredHeight)
        }
        return y + row + (group.maxOfOrNull { margins(it).bottomMargin } ?: 0)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        if (!arranged) { super.onLayout(changed, l, t, r, b); return }
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val at = places[v] ?: continue
            v.layout(at[0], at[1], at[0] + v.measuredWidth, at[1] + v.measuredHeight)
        }
    }
}

/** A titled card; [ResponsiveColumn] places neighbouring cards side by side on wide windows. */
class CardLayout(context: Context) : ResponsiveColumn(context) {
    /** The title; it is always the first child and folds the card when tapped. */
    private var title: TextView? = null
    var folded = false; private set
    /** Cards that already had their own fold control are driven through it. */
    var control: ((Boolean) -> Unit)? = null; var state: () -> Boolean = { folded }
    val foldable get() = control != null || title?.text?.isNotBlank() == true
    private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeCap = android.graphics.Paint.Cap.ROUND }
    private fun unit(n: Int) = n * resources.displayMetrics.density * AppTheme.scale / 100f
    private val store get() = context.getSharedPreferences("card_fold", Context.MODE_PRIVATE)
    private val key get() = (generateSequence(parent) { it.parent }.filterIsInstance<PaneBody>().firstOrNull()?.page ?: AppLog.screen) + "|" + title?.text
    fun foldBy(t: TextView) { title = t; t.minHeight = unit(36).toInt(); t.gravity = android.view.Gravity.CENTER_VERTICAL; t.setPadding(t.paddingLeft, t.paddingTop, unit(36).toInt(), t.paddingBottom); t.isClickable = true; t.isFocusable = true
        t.setOnClickListener { if (foldable) fold(!folded) } }
    /** Remembered for this page and title; an open card leaves nothing behind. */
    fun fold(v: Boolean) { val c = control; if (c != null) { c(v); return }; if (title == null || v == folded) return; show(v); val e = store.edit(); if (v) { if (store.all.size < 300) e.putBoolean(key, true) } else e.remove(key); e.apply() }
    private fun show(v: Boolean) { folded = v; if (v) findFocus()?.takeIf { it !== title }?.clearFocus(); title?.contentDescription = title?.text.toString() + if (v) ", restrâns" else ""; requestLayout(); invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); if (control == null && title?.text?.isNotBlank() == true && store.getBoolean(key, false) && !folded) show(true) }
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) { val t = title; if (!folded || t == null) { super.onMeasure(widthMeasureSpec, heightMeasureSpec); return }
        val w = MeasureSpec.getSize(widthMeasureSpec); t.measure(MeasureSpec.makeMeasureSpec((w - paddingLeft - paddingRight).coerceAtLeast(0), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); setMeasuredDimension(w, unit(20).toInt() + t.measuredHeight) }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) { val v = title; if (!folded || v == null) super.onLayout(changed, l, t, r, b) else v.layout(paddingLeft, unit(10).toInt(), paddingLeft + v.measuredWidth, unit(10).toInt() + v.measuredHeight) }
    // While folded, the content is neither drawn nor reachable by touch, keyboard or screen reader.
    override fun drawChild(canvas: android.graphics.Canvas, child: View, drawingTime: Long) = if (folded && child !== title) false else super.drawChild(canvas, child, drawingTime)
    override fun onInterceptTouchEvent(e: android.view.MotionEvent): Boolean { val t = title; return folded && t != null && (e.y < t.top || e.y > t.bottom) || super.onInterceptTouchEvent(e) }
    override fun addFocusables(views: java.util.ArrayList<View>, direction: Int, mode: Int) { val t = title; if (folded && t != null) t.addFocusables(views, direction, mode) else super.addFocusables(views, direction, mode) }
    override fun addChildrenForAccessibility(out: java.util.ArrayList<View>) { val t = title; if (folded && t != null) out.add(t) else super.addChildrenForAccessibility(out) }
    override fun dispatchDraw(canvas: android.graphics.Canvas) { super.dispatchDraw(canvas); val t = title ?: return; if (control != null || !foldable) return
        val x = t.right - unit(14); val y = (t.top + t.bottom) / 2f; val r = unit(5); pen.color = AppTheme.palette.muted; pen.strokeWidth = unit(2); val d = if (folded) r / 2 else -r / 2
        canvas.drawLine(x - r, y - d, x, y + d, pen); canvas.drawLine(x, y + d, x + r, y - d, pen) }
    companion object { fun all(v: View, out: MutableList<CardLayout> = ArrayList()): List<CardLayout> { if (v is CardLayout && v.foldable) out += v; if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out); return out } }
}
