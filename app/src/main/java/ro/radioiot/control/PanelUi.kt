package ro.radioiot.control

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

class PanelUi(private val a: Activity) {
    val bg = Color.rgb(13, 19, 30)
    val surface = Color.rgb(23, 33, 48)
    val stroke = Color.rgb(48, 62, 80)
    val muted = Color.rgb(168, 183, 201)
    val accent = Color.rgb(94, 233, 211)
    val fg = Color.rgb(239, 245, 251)
    fun dp(n: Int) = (n * a.resources.displayMetrics.density + .5f).toInt()
    fun shape(color: Int, radius: Int = 16, outline: Int? = null) =
        GradientDrawable().apply {
            setColor(color); cornerRadius = dp(radius).toFloat()
            if (outline != null) setStroke(dp(1), outline)
        }
    fun ripple(color: Int, radius: Int = 16, outline: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(0x335ee9d3), shape(color, radius, outline), shape(Color.WHITE, radius))
    fun text(s: String, size: Float = 15f, bold: Boolean = false) = TextView(a).apply {
        text = s; textSize = size; setTextColor(if (bold) fg else muted)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setLineSpacing(dp(2).toFloat(), 1f)
    }
    fun col() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun put(p: LinearLayout, v: View, gap: Int = 10) {
        p.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(gap) })
    }
    fun action(area: String, action: () -> Unit) {
        try { action() } catch (e: Exception) {
            CrashJournal.record(a, area, e)
            Toast.makeText(a, "Operația nu a reușit. Vezi Diagnostice.", Toast.LENGTH_LONG).show()
        }
    }
    fun button(s: String, action: () -> Unit) = Button(a).apply {
        text = s; isAllCaps = false; setTextColor(accent); textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        minHeight = dp(48); minimumHeight = dp(48); minWidth = 0; minimumWidth = 0
        setPadding(dp(12), dp(10), dp(12), dp(10)); gravity = Gravity.CENTER
        background = ripple(Color.rgb(30, 48, 62), 12, stroke)
        stateListAnimator = null
        setOnClickListener { this@PanelUi.action("Acțiune modul", action) }
    }
    fun card(p: LinearLayout, title: String): LinearLayout {
        val c = col().apply {
            background = shape(surface, 18, stroke); setPadding(dp(16), dp(16), dp(16), dp(12))
        }
        put(c, text(title, 18f, true), 10); put(p, c, 14); return c
    }
}
