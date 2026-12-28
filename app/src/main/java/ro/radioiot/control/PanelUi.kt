package ro.radioiot.control

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

class PanelUi(private val a: Activity) {
    private val p get() = AppTheme.palette
    val bg get() = p.bg
    val surface get() = p.surface
    val surface2 get() = p.surface2
    val stroke get() = p.stroke
    val muted get() = p.muted
    val accent get() = p.accent
    val accentSoft get() = p.accentSoft
    val fg get() = p.fg
    fun dp(n: Int) = (n * a.resources.displayMetrics.density * AppTheme.scale / 100f + .5f).toInt()
    fun shape(color: Int, radius: Int = 16, outline: Int? = null) =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat()
            // Dark theme separates surfaces by tone; the neutral outline appears only where the palette asks for it.
            if (outline != null && (p.outlines || outline != p.stroke)) setStroke(dp(1), outline)
        }
    fun swatch(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setStroke(dp(1), p.muted) }
    fun ripple(color: Int, radius: Int = 16, outline: Int? = null) =
        RippleDrawable(ColorStateList.valueOf((p.accent and 0xffffff) or 0x33000000), shape(color, radius, outline), shape(Color.WHITE, radius))
    /** [raw] is for names and messages written by other people. */
    fun text(s: String, size: Float = 15f, bold: Boolean = false, raw: Boolean = false): TextView = StatusText(a, raw).apply {
        text = s; textSize = size * AppTheme.scale / 100f; setTextColor(if (bold) fg else muted)
        if (bold || AppTheme.bold) typeface = Typeface.create("sans-serif-medium", if (AppTheme.bold) Typeface.BOLD else Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    fun col(): LinearLayout = ResponsiveColumn(a)
    fun put(p: LinearLayout, v: View, gap: Int = 10) {
        if (v is EditText) v.textSize = 16f * AppTheme.scale / 100f
        else if (v is CompoundButton) v.textSize = 14f * AppTheme.scale / 100f
        Tr.dress(v); p.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gap) })
    }
    fun action(area: String, action: () -> Unit) {
        try { action() } catch (e: Exception) {
            CrashJournal.record(a, area, e)
            Notice.makeText(a, "Operația nu a reușit. Vezi Diagnostice.", Notice.LENGTH_LONG).show()
        }
    }
    fun button(s: String, action: () -> Unit): Button = button(s, ButtonKind.of(s), action)
    fun button(s: String, kind: ButtonKind, action: () -> Unit) = TrButton(a).apply {
        text = s; isAllCaps = false; textSize = 14f * AppTheme.scale / 100f
        setTextColor(when (kind) { ButtonKind.PRIMARY -> p.onAccent; ButtonKind.DANGER -> p.danger; else -> p.fg })
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(52); minimumHeight = dp(52); minWidth = 0; minimumWidth = 0
        gravity = Gravity.CENTER
        val face = ripple(when (kind) { ButtonKind.PRIMARY -> p.accent; ButtonKind.DANGER -> p.dangerSoft; else -> p.surface2 }, 14)
        if (kind == ButtonKind.PRIMARY) face.setColor(ColorStateList.valueOf((p.onAccent and 0xffffff) or 0x33000000))
        // The inset keeps neighbouring buttons apart in the many weighted rows that define no margins.
        background = InsetDrawable(face, dp(3), dp(2), dp(3), dp(2))
        setPadding(dp(13), dp(12), dp(13), dp(12)); stateListAnimator = null
        setOnClickListener { LogTrail.tap(text.toString()); this@PanelUi.action("Acțiune modul", action) }
    }
    /** Compact choice button; [mark] shows whether it is selected. */
    fun chip(s: String, selected: Boolean = false, action: () -> Unit) = button(s, ButtonKind.NORMAL, action).apply {
        minHeight = dp(44); minimumHeight = dp(44); setPadding(dp(8), dp(8), dp(8), dp(8)); mark(this, selected)
    }
    fun mark(b: Button, selected: Boolean) {
        val l = b.paddingLeft; val t = b.paddingTop
        b.isSelected = selected; b.setTextColor(if (selected) p.accent else p.fg)
        b.background = InsetDrawable(ripple(if (selected) p.accentSoft else p.surface2, 14, if (selected) p.accent else null), dp(3), dp(2), dp(3), dp(2))
        b.setPadding(l, t, l, t)
    }
    /** Equal-width buttons, [columns] per row. */
    fun rows(p: LinearLayout, views: List<View>, columns: Int, gap: Int = 6) = views.chunked(columns).forEach { part ->
        val r = LinearLayout(a)
        part.forEach { r.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
        // Same height rule as the buttons: a filler with its own height would shrink the whole row to it.
        repeat(columns - part.size) { r.addView(Space(a), LinearLayout.LayoutParams(0, -1, 1f)) }
        put(p, r, gap)
    }
    /** Field with a permanent caption: hints disappear once a value is present. */
    fun labeled(p: LinearLayout, caption: String, v: View, help: String? = null) { if (help == null) put(p, text(caption, 12f), 0) else explained(p, caption, help); put(p, v, 8) }
    /** Caption with an ⓘ that opens a plain explanation right under it. */
    fun explained(p: LinearLayout, caption: String, help: String, size: Float = 12f) {
        val note = text(help, 13f).apply { visibility = View.GONE; background = shape(accentSoft, 10); setPadding(dp(10), dp(8), dp(10), dp(8)) }
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(36); isClickable = true; isFocusable = true; background = ripple(Color.TRANSPARENT, 10); contentDescription = "$caption, explicație"; tag = "help:$caption"
            setOnClickListener { note.visibility = if (note.visibility == View.VISIBLE) View.GONE else View.VISIBLE } }
        r.addView(text(caption, size, size > 13f), LinearLayout.LayoutParams(0, -2, 1f)); r.addView(text("ⓘ", 17f).apply { setTextColor(accent); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        put(p, r, 0); put(p, note, 4)
    }
    /** Card whose content is folded until requested; the state is remembered per [key]. */
    fun foldCard(parent: LinearLayout, title: String, key: String, detail: String? = null, open: Boolean = false): LinearLayout {
        val prefs = a.getSharedPreferences(AppTheme.PREFS, android.content.Context.MODE_PRIVATE)
        val box = CardLayout(a).apply { background = shape(surface, 20, stroke); setPadding(dp(16), dp(6), dp(16), dp(6)) }
        val content = col()
        val arrow = text("", 18f, true)
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(52); isClickable = true; isFocusable = true; tag = "fold:$key"; background = ripple(Color.TRANSPARENT, 12) }
        head.addView(text(title, 17f, true), LinearLayout.LayoutParams(0, -2, 1f)); head.addView(arrow)
        fun show(v: Boolean) {
            content.visibility = if (v) View.VISIBLE else View.GONE; arrow.text = if (v) "−" else "+"
            head.contentDescription = title + if (v) ", deschis" else ", restrâns"
        }
        head.setOnClickListener { val v = content.visibility != View.VISIBLE; prefs.edit().putBoolean("fold:$key", v).apply(); show(v) }
        put(box, head, 2); put(box, content, 0); if (detail != null) put(content, text(detail, 13f), 8)
        box.state = { content.visibility != View.VISIBLE }; box.control = { v -> if (v == (content.visibility == View.VISIBLE)) head.performClick() }
        show(runCatching { prefs.getBoolean("fold:$key", open) }.getOrDefault(open)); put(parent, box, 14); return content
    }
    fun card(p: LinearLayout, title: String): LinearLayout {
        val c = CardLayout(a).apply {
            background = shape(surface, 20, stroke); setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        put(c, text(title, 18f, true).apply { if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true }.also(c::foldBy), 6); put(p, c, 14); return c
    }
}
