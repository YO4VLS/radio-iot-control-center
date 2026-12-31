package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout

/** The round "my position" button known from map applications. */
class LocateButton(a: Activity, private val ui: PanelUi) : View(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    var busy = false; set(v) { field = v; contentDescription = if (v) "Caut poziția" else "Centrează harta pe mine"; invalidate() }
    init { isClickable = true; isFocusable = true; background = ui.ripple(ui.surface, 28, ui.muted); busy = false; tooltipText = "Centrează pe mine"; elevation = ui.dp(3).toFloat() }
    override fun onDraw(c: Canvas) {
        val x = width / 2f; val y = height / 2f; val r = minOf(width, height) * .19f; p.color = if (busy) AppTheme.palette.warn else ui.accent
        p.style = Paint.Style.STROKE; p.strokeWidth = r * .24f; c.drawCircle(x, y, r, p)
        for (k in 0..3) { c.save(); c.rotate(90f * k, x, y); c.drawLine(x, y - r, x, y - r * 1.6f, p); c.restore() }
        p.style = Paint.Style.FILL; c.drawCircle(x, y, r * .45f, p)
    }
}

/** Map with overlaid controls, shared by APRS and MeshCore. Tiles are requested only after the user has asked for the online map. */
class MapFrame(private val a: Activity, private val ui: PanelUi, val map: AprsMapView, legend: String, area: String, full: Boolean, accept: () -> Unit, locate: (LocateButton) -> Unit) {
    val view = FrameLayout(a).apply { clipToOutline = true; background = ui.shape(ui.surface2, if (full) 0 else 16) }
    init {
        view.addView(map, FrameLayout.LayoutParams(-1, -1))
        val tools = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun tool(label: String, name: String, op: () -> Unit): Button { val made = TrButton(a).apply {
            text = label; isAllCaps = false; textSize = (if (label.length > 1) 13f else 20f) * AppTheme.scale / 100f; setTextColor(ui.fg); contentDescription = name; tooltipText = name
            background = ui.ripple(ui.surface, 14, ui.muted); stateListAnimator = null; minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0; setPadding(0, 0, 0, 0)
            setOnClickListener { ui.action(area, op) }
        }; tools.addView(made, LinearLayout.LayoutParams(ui.dp(52), ui.dp(48)).apply { bottomMargin = ui.dp(6) }); return made }
        tool("+", "Mărește") { map.zoomBy(1) }; tool("−", "Micșorează") { map.zoomBy(-1) }; tool("Toate", "Arată toate punctele") { map.fit() }
        if (!full) { var normal = 0; var big = false; lateinit var size: Button
            size = tool("⤢", "Hartă mai mare") { val lp = view.layoutParams; if (lp != null) { if (!big && lp.height > 0) normal = lp.height
                if (normal > 0) { big = !big; lp.height = if (big) maxOf(normal * 5 / 4, (a.resources.displayMetrics.heightPixels * .72f).toInt()) else normal; view.layoutParams = lp
                    size.text = if (big) "⤡" else "⤢"; size.contentDescription = if (big) "Hartă mai mică" else "Hartă mai mare"; size.tooltipText = size.contentDescription
                    AppLog.note("HARTĂ", "$area: ${if (big) "mărită" else "micșorată"} la ${lp.height} px din ${a.resources.displayMetrics.heightPixels}")
                    view.post { view.requestRectangleOnScreen(android.graphics.Rect(0, 0, view.width, view.height), true) } } } }.apply { tag = "map:size" } }
        view.addView(tools, FrameLayout.LayoutParams(-2, -2, (if (AppTheme.leftHand) Gravity.START else Gravity.END) or Gravity.TOP).apply { setMargins(ui.dp(8), ui.dp(8), ui.dp(8), 0) })
        view.addView(ui.text(legend, 11f).apply { setTextColor(ui.fg); background = ui.shape(ui.surface, 10); setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4)) },
            FrameLayout.LayoutParams(-2, -2, (if (AppTheme.leftHand) Gravity.END else Gravity.START) or Gravity.TOP).apply { setMargins(ui.dp(if (AppTheme.leftHand) 68 else 8), ui.dp(8), ui.dp(if (AppTheme.leftHand) 8 else 68), 0) })
        val me = LocateButton(a, ui); me.tag = "map:locate"; me.setOnClickListener { ui.action(area) { locate(me) } }
        view.addView(me, FrameLayout.LayoutParams(ui.dp(56), ui.dp(56), (if (AppTheme.leftHand) Gravity.START else Gravity.END) or Gravity.BOTTOM).apply { setMargins(ui.dp(10), 0, ui.dp(10), ui.dp(28)) })
        if (!map.online) {
            lateinit var load: Button
            load = ui.button("Străzi și detalii", ButtonKind.PRIMARY) {
                askOnline(a) { accept(); map.online = true; load.visibility = View.GONE }
            }
            view.addView(load, FrameLayout.LayoutParams(-2, -2, (if (AppTheme.leftHand) Gravity.END else Gravity.START) or Gravity.BOTTOM).apply { setMargins(ui.dp(if (AppTheme.leftHand) 74 else 8), 0, ui.dp(if (AppTheme.leftHand) 8 else 74), ui.dp(50)) })
        }
    }
    companion object {
        /** Tiles are requested from OpenStreetMap only after this consent. */
        fun askOnline(a: Activity, yes: () -> Unit) { TrDialog(a).setTitle("Încarci detaliile de pe OpenStreetMap?").setMessage("Harta de bază este deja în aplicație. Pentru străzi și localități mici, aplicația va descărca de la OpenStreetMap imaginile zonei afișate, deci serverul vede zona și adresa IP. Poziția ta nu este publicată. Alegerea se păstrează.")
            .setNegativeButton("Renunță", null).setPositiveButton("Încarcă") { _, _ -> yes() }.show() }
    }
}
