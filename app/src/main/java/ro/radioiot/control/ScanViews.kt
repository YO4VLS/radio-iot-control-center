package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** Four bars; the word next to them carries the same information. */
class SignalBars(c: Context, private val ui: PanelUi, private val level: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(ui.dp(26), ui.dp(20))
    override fun onDraw(c: Canvas) { val pal = AppTheme.palette; val gap = ui.dp(2).toFloat(); val w = (width - 3 * gap) / 4; val on = if (level >= 3) pal.good else if (level == 2) pal.warn else pal.danger
        for (i in 0..3) { val top = height * (1 - (i + 1) / 4f) ; p.color = if (i < level) on else pal.stroke; c.drawRoundRect(i * (w + gap), top, i * (w + gap) + w, height.toFloat(), w / 3, w / 3, p) } }
}

/** The common look of the network, Bluetooth and Wi-Fi scans: summary, compact rows, details on demand. */
class ScanViews(private val a: Activity, private val ui: PanelUi) {
    fun progress() = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; progressTintList = ColorStateList.valueOf(ui.accent); progressBackgroundTintList = ColorStateList.valueOf(ui.stroke); visibility = View.GONE }
    fun tiles(parent: LinearLayout, values: List<Pair<String, String>>) { if (values.size > 3 && a.resources.configuration.screenWidthDp < 480) values.chunked(2).forEach { tileRow(parent, it) } else tileRow(parent, values) }
    private fun tileRow(parent: LinearLayout, values: List<Pair<String, String>>) = LinearLayout(a).also { r ->
        values.forEachIndexed { i, (v, l) -> val t = ui.col().apply { background = ui.shape(ui.surface2, 14); setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8)); contentDescription = "$l: $v" }
            ui.put(t, ui.text(v, 22f, true), 0); ui.put(t, ui.text(l, 12f), 0); r.addView(t, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = ui.dp(8) }) }
        ui.put(parent, r, 10) }
    /** A tappable card: icon, what it is, one line of facts, and a value on the right. */
    fun row(card: LinearLayout, icon: String, title: String, kind: String, facts: String, right: View?, open: Boolean, tap: () -> Unit): View {
        card.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); (card.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = ui.dp(8)
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(52); isClickable = true; isFocusable = true; background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); setOnClickListener { ui.action("Listă scanare", tap) } }
        r.addView(ModuleIcon(a, icon, ui.accent).apply { background = ui.shape(ui.accentSoft, 12); setPadding(ui.dp(9), ui.dp(9), ui.dp(9), ui.dp(9)) }, LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { rightMargin = ui.dp(12) })
        val t = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun line(s: String, size: Float, bold: Boolean, lines: Int) { if (s.isNotBlank()) t.addView(ui.text(s, size, bold).apply { maxLines = if (open) 6 else lines; ellipsize = TextUtils.TruncateAt.END }) }
        line(title, 16f, true, 2); if (kind != title) line(kind, 13f, false, 2); line(facts, 12f, false, 1)
        r.addView(t, LinearLayout.LayoutParams(0, -2, 1f)); if (right != null) r.addView(right, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(8) })
        r.addView(ui.text(if (open) "−" else "+", 18f, true).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ui.dp(10) })
        r.contentDescription = listOf(title, kind.takeIf { it != title }.orEmpty(), facts, if (open) "deschis" else "restrâns").filter { it.isNotBlank() }.joinToString(", ")
        ui.put(card, r, if (open) 10 else 0); return r
    }
    fun signal(level: Int, word: String) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; addView(SignalBars(a, ui, level)); addView(ui.text(word, 11f)) }
    fun fact(parent: LinearLayout, label: String, value: String) { if (value.isBlank()) return
        val l = LinearLayout(a).apply { gravity = Gravity.TOP }
        l.addView(ui.text(label, 13f), LinearLayout.LayoutParams(0, -2, .4f)); l.addView(ui.text(value, 14f, true).apply { setTextIsSelectable(true); gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, .6f)); ui.put(parent, l, 5) }
    fun note(parent: LinearLayout, s: String, color: Int? = null): TextView = ui.text(s, 13f).also { if (color != null) it.setTextColor(color); ui.put(parent, it, 8) }
    fun values(parent: LinearLayout, m: Map<String, String>) = m.entries.chunked(3).forEach { tiles(parent, it.map { e -> e.value to e.key }) }
}
