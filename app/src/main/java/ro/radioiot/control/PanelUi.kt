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
    fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(a).apply {
        text = s; textSize = size * AppTheme.scale / 100f; setTextColor(if (bold) fg else muted)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    fun col(): LinearLayout = ResponsiveColumn(a)
    fun put(p: LinearLayout, v: View, gap: Int = 10) {
        if (v is EditText) v.textSize = 16f * AppTheme.scale / 100f
        else if (v is CompoundButton) v.textSize = 14f * AppTheme.scale / 100f
        p.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gap) })
    }
    fun action(area: String, action: () -> Unit) {
        try { action() } catch (e: Exception) {
            CrashJournal.record(a, area, e)
            Toast.makeText(a, "Operația nu a reușit. Vezi Diagnostice.", Toast.LENGTH_LONG).show()
        }
    }
    fun button(s: String, action: () -> Unit): Button = button(s, ButtonKind.of(s), action)
    fun button(s: String, kind: ButtonKind, action: () -> Unit) = Button(a).apply {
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
        setOnClickListener { this@PanelUi.action("Acțiune modul", action) }
    }
    fun card(p: LinearLayout, title: String): LinearLayout {
        val c = CardLayout(a).apply {
            background = shape(surface, 20, stroke); setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        put(c, text(title, 18f, true), 10); put(p, c, 14); return c
    }
}
