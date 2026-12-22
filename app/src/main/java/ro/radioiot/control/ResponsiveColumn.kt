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
            DesktopLayout.wide(resources.configuration.screenWidthDp * 100 / AppTheme.scale) && views.none { margins(it).weight > 0f }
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
class CardLayout(context: Context) : ResponsiveColumn(context)
