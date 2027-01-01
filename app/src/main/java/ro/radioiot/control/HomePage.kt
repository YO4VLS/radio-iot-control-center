package ro.radioiot.control

import android.app.Activity
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the home and category pages show, without any view. */
object HomePlan {
    /** Has its own place above the cards. */
    const val WEATHER = "Meteo"
    private val ro get() = Tr.locale
    private val sections = mapOf(
        "Radio" to listOf(
            "Ascultă" to listOf("SDR", "Receptoare / Decodoare", "SDR Online", "RoLink Live", "FT8, WSPR și CW", "NAVTEX și hărți meteo", "Spectru panoramic", "Radiosonde", "Nave și avioane"),
            "Poziții și mesaje" to listOf("APRS", "Mesh", "MeshCore Companion", "Meshtastic", "EmComm și VARA"),
            "Emite și comandă stația" to listOf("Emisie HackRF", "Stații la distanță", "Radio Manager"),
            "Pregătește legătura" to listOf("Hartă radio", "Simulare acoperire", "Antenna & Propagation Lab", "Sateliți și QO-100", "HF și propagare", "Propagare live", "Caută indicativ", "Unelte radioamator"),
            "Ce semnale sunt în jur" to listOf("RF Analyzer")),
        "Instrumente" to listOf(
            "Echipamentele mele" to listOf("Echipamente", "Coduri QR", "Diagnostic SDR", "Instrumente RF"),
            "USB, terminal și firmware" to listOf("USB Analyzer", "USB Serial", "Consolă TCP", "Firmware"),
            "Telefon și aplicație" to listOf("Diagnostic telefon", "Diagnostice", "Baze de date", "Plan dezvoltare")))
    /** Every module appears exactly once; one without a section is listed at the end. */
    fun sections(group: String, modules: List<String>): List<Pair<String, List<String>>> {
        val known = sections[group].orEmpty().map { (t, l) -> t to l.filter { it in modules } }.filter { it.second.isNotEmpty() }
        val rest = modules - known.flatMap { it.second }.toSet()
        return if (rest.isEmpty()) known else known + ((if (known.isEmpty()) "" else "Altele") to rest)
    }
    fun columns(contentDp: Int, wide: Boolean) = if (wide) DesktopLayout.tiles(contentDp, true) else if (contentDp >= 560) 3 else if (contentDp >= 280) 2 else 1
    /** Large cards on the home page; always full rows. */
    fun large(columns: Int) = if (columns == 3) 9 else maxOf(8, columns * 2)
    fun rows(contentDp: Int) = (contentDp / 300).coerceIn(1, 3)
    /** Large value, description and sensor line, from the line written for the weather card. */
    fun weather(text: String): Triple<String, String, String> {
        val lines = text.split('\n'); val parts = lines[0].split(" • "); val extra = lines.drop(1).joinToString(" ")
        return if (parts[0].endsWith("°C") && !parts[0].startsWith("Senzor")) Triple(parts[0], parts.drop(1).joinToString(" · "), extra) else Triple(WEATHER, lines[0], extra)
    }
    fun date(now: Long, zone: TimeZone = TimeZone.getDefault()): String = SimpleDateFormat("EEEE, d MMMM", ro).apply { timeZone = zone }.format(Date(now)).replaceFirstChar { it.titlecase(ro) }
    fun clock(now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        fun at(z: TimeZone) = SimpleDateFormat("HH:mm", Locale.ROOT).apply { timeZone = z }.format(Date(now))
        return "${at(zone)} · UTC ${at(TimeZone.getTimeZone("UTC"))}"
    }
}

/** Something that runs now; [stop] is offered only where stopping is one safe step. */
class NowItem(val module: String, val text: String, val stop: (() -> Unit)? = null)

/** Building blocks of the home and category pages. */
class HomePage(private val a: Activity, private val ui: PanelUi, private val open: (String) -> Unit) {
    private fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private fun line() = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun badge(icon: String, size: Int) = LinearLayout(a).apply {
        gravity = Gravity.CENTER; addView(ModuleIcon(a, icon, ui.accent).apply { background = ui.shape(ui.accentSoft, size / 3); val p = ui.dp(size / 5); setPadding(p, p, p, p) }, LinearLayout.LayoutParams(ui.dp(size), ui.dp(size))) }
    private fun tap(v: View, name: String, detail: String) = v.apply { isClickable = true; isFocusable = true; contentDescription = "$name. $detail"; tag = "module:$name"; setOnClickListener { open(name) } }

    fun weather(live: HomeLive): View {
        val box = line().apply { background = ui.ripple(ui.surface, 20, ui.stroke); minimumHeight = ui.dp(92); setPadding(ui.dp(16), ui.dp(12), ui.dp(12), ui.dp(12)) }
        val glyph = badge("sun", 48); box.addView(glyph, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(14) })
        val big = ui.text(HomePlan.WEATHER, 26f, true); val sub = ui.text("Prognoză, stații și senzori", 14f).apply { tag = "live:Meteo"; setTextColor(ui.fg) }; val extra = ui.text("", 13f).apply { visibility = View.GONE }
        box.addView(column().apply { addView(big); addView(sub); addView(extra) }, LinearLayout.LayoutParams(0, -2, 1f)); box.addView(ModuleIcon(a, "next", ui.muted), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)))
        live.attachWeather(glyph) { text -> val (v, d, s) = HomePlan.weather(text)
            if (big.text.toString() != v) big.text = v; if (sub.text.toString() != d) sub.text = d; if (extra.text.toString() != s) extra.text = s
            sub.visibility = if (d.isBlank()) View.GONE else View.VISIBLE; extra.visibility = if (s.isBlank()) View.GONE else View.VISIBLE; box.contentDescription = listOf(HomePlan.WEATHER, v, d, s).filter { it.isNotBlank() }.distinct().joinToString(". ") }
        return tap(box, HomePlan.WEATHER, "")
    }
    /** Large card: name and what happens now; the description stands in until something is known. */
    fun tile(name: String, detail: String, icon: String, live: HomeLive): LinearLayout {
        val c = column().apply { background = ui.ripple(ui.surface, 18, ui.stroke); minimumHeight = ui.dp(94); setPadding(ui.dp(12), ui.dp(12), ui.dp(10), ui.dp(12)) }
        c.addView(line().apply { addView(badge(icon, 32), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(10) }); addView(ui.text(name, 15f, true).apply { maxLines = 2; setLineSpacing(0f, 1f) }, LinearLayout.LayoutParams(0, -2, 1f)) }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = ui.dp(8) })
        val t = ui.text(detail, 13f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }; c.addView(t); live.attach(name, t, detail)
        tap(c, name, detail); return c
    }
    fun row(name: String, detail: String, icon: String, live: HomeLive): LinearLayout {
        val r = line().apply { background = ui.ripple(Color.TRANSPARENT, 14); minimumHeight = ui.dp(58); setPadding(ui.dp(10), ui.dp(7), ui.dp(8), ui.dp(7)) }
        r.addView(badge(icon, 36), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = ui.dp(12) })
        val t = ui.text(detail, 13f).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }; live.attach(name, t, detail)
        r.addView(column().apply { addView(ui.text(name, 15.5f, true)); addView(t) }, LinearLayout.LayoutParams(0, -2, 1f)); r.addView(ModuleIcon(a, "next", ui.muted), LinearLayout.LayoutParams(ui.dp(18), ui.dp(18)))
        tap(r, name, detail); return r
    }
    fun rows(parent: LinearLayout, views: List<View>, columns: Int) = views.chunked(columns).forEach { part ->
        val r = LinearLayout(a); part.forEach { r.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }; repeat(columns - part.size) { r.addView(android.widget.Space(a), LinearLayout.LayoutParams(0, -1, 1f)) }; ui.put(parent, r, 0) }
    fun section(parent: LinearLayout, title: String, views: List<View>, columns: Int) {
        if (title.isNotBlank()) ui.put(parent, ui.text(title, 14f, true).apply { setTextColor(ui.muted); setPadding(ui.dp(6), 0, 0, 0); isAccessibilityHeading(this) }, 6)
        val box = column().apply { background = ui.shape(ui.surface, 18, ui.stroke); setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4)) }; rows(box, views, columns); ui.put(parent, box, 14)
    }
    private fun isAccessibilityHeading(v: View) { if (android.os.Build.VERSION.SDK_INT >= 28) v.isAccessibilityHeading = true }

    /** Lines for what runs now; the place is empty when nothing runs. */
    private var shown: List<String> = emptyList()
    private val words = HashMap<String, TextView>()
    val now: LinearLayout = column().apply { visibility = View.GONE; tag = "home:now" }
    fun now(items: List<NowItem>) {
        if (items.map { it.module } != shown) { shown = items.map { it.module }; now.removeAllViews(); words.clear()
            for (i in items) { val r = line().apply { background = ui.ripple(ui.accentSoft, 16, ui.accent); minimumHeight = ui.dp(54); setPadding(ui.dp(14), ui.dp(6), ui.dp(6), ui.dp(6)); isClickable = true; isFocusable = true; tag = "now:${i.module}"; setOnClickListener { open(i.module) } }
                r.addView(View(a).apply { background = ui.shape(AppTheme.palette.good, 5) }, LinearLayout.LayoutParams(ui.dp(9), ui.dp(9)).apply { marginEnd = ui.dp(12) })
                val t = ui.text("", 13f).apply { maxLines = 2; fontFeatureSettings = "tnum" }; words[i.module] = t; r.addView(column().apply { addView(ui.text(i.module, 15f, true)); addView(t) }, LinearLayout.LayoutParams(0, -2, 1f))
                i.stop?.let { stop -> r.addView(ui.button("Oprește", ButtonKind.NORMAL) { stop() }.apply { tag = "now:stop:${i.module}"; minHeight = ui.dp(44); minimumHeight = ui.dp(44) }) }
                ui.put(now, r, 8) } }
        for (i in items) words[i.module]?.let { if (it.text.toString() != i.text) it.text = i.text }
        now.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }
}
