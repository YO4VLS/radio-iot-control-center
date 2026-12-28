package ro.radioiot.control

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Dial with N, E, S, V; the arrow shows where the wind goes, coming from [from]. */
class WindDial(a: Activity, private val from: Int?) : View(a) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val pal = AppTheme.palette; val r = minOf(width, height) / 2f; val x = width / 2f; val y = height / 2f
        p.style = Paint.Style.STROKE; p.strokeWidth = r * .05f; p.color = pal.stroke; c.drawCircle(x, y, r * .95f, p)
        p.style = Paint.Style.FILL; p.textSize = r * .32f; p.textAlign = Paint.Align.CENTER; p.color = pal.muted; val m = r * .72f; val h = p.textSize * .35f
        c.drawSaid("N", x, y - m + h, p); c.drawSaid("S", x, y + m + h, p); c.drawSaid("E", x + m, y + h, p); c.drawSaid(Tr.west, x - m, y + h, p)
        if (from == null) { p.color = pal.muted; c.drawCircle(x, y, r * .1f, p); return }
        c.save(); c.rotate(from + 180f, x, y); p.color = pal.accent
        val q = Path(); q.moveTo(x, y - r * .5f); q.lineTo(x - r * .24f, y + r * .42f); q.lineTo(x, y + r * .22f); q.lineTo(x + r * .24f, y + r * .42f); q.close(); c.drawPath(q, p); c.restore()
    }
}

/** What one APRS station says, in plain words; the raw packet stays available under technical details. */
class AprsStationSheet(private val a: Activity, private val ui: PanelUi) {
    private val views = ScanViews(a, ui)
    fun view(s: AprsStation, me: AprsPosition?, track: Int, now: Long = System.currentTimeMillis()): View {
        val pos = s.position; val p = s.packet; val key = AprsMapPoint.key(p); val name = key.substringAfterLast('/'); val thing = key != p.source
        val port = if (pos != null) Airports.match(name, pos.lat, pos.lon) else null
        val kind = pos?.let { AprsSymbols.name(it.table, it.symbol) }.orEmpty()
        val box = ui.col().apply { setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(4)); tag = "aprs:sheet" }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        if (pos != null) head.addView(AprsGlyphView(a, pos.table, pos.symbol, if (s.source == "RF") 0xffffbd5b.toInt() else 0xff25b987.toInt()), LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)).apply { marginEnd = ui.dp(12) })
        val titles = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(ui.text(port?.title ?: name, 20f, true).apply { tag = "aprs:sheet:title" })
        val codes = port?.let { it.icao + (if (it.iata.isBlank()) "" else " / " + it.iata) }
        titles.addView(ui.text(listOfNotNull(codes, kind.ifBlank { null }, if (thing) null else AprsFacts.ssid(p.source)).joinToString(" • "), 13f))
        titles.addView(ui.text(AprsGeo.age(s.time, now).let { if (it == "acum") "Primit acum" else "Primit acum $it" }, 13f).apply { if (now - s.time > 3_600_000L) setTextColor(AppTheme.palette.warn) })
        head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f)); ui.put(box, head, 14)

        val wx = AprsWx.parse(p); if (wx != null) weather(box, wx)
        val comment = if (pos == null) if (p.info.startsWith(">")) p.info.drop(1) else "" else pos.comment
        if (pos != null && pos.speedKnots != null && wx == null) views.tiles(box, listOf("${(pos.speedKnots * 1.852).roundToInt()} km/h" to "viteză") + (pos.course?.takeIf { it > 0 }?.let { listOf(AprsFacts.direction(it) to "direcție, $it°") } ?: emptyList()))
        if (pos != null && me != null) views.fact(box, "Față de mine", AprsGeo.relation(me, pos))
        AprsFacts.altitude(comment)?.let { views.fact(box, "Altitudine", "$it m") }
        AprsFacts.frequency(comment)?.let { views.fact(box, "Frecvență anunțată", it) }
        if (track > 1) views.fact(box, "Traseu observat", "$track poziții")
        views.fact(box, "Am aflat prin", if (s.source == "RF") "radio" else "internet")
        if (thing) views.fact(box, "Publicat de", p.source)
        val words = if (wx != null) wx.note else AprsFacts.words(comment)
        if (words.isNotBlank()) { ui.put(box, ui.text("Mesajul stației", 12f), 2)
            ui.put(box, ui.text(words.take(240), 15f, true).apply { setTextIsSelectable(true); background = ui.shape(ui.surface2, 12); setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10)); tag = "aprs:sheet:words" }, 10) }

        val tech = ui.col().apply { visibility = View.GONE }
        lateinit var more: android.widget.Button
        more = ui.button("Detalii tehnice", ButtonKind.NORMAL) { val v = tech.visibility != View.VISIBLE; tech.visibility = if (v) View.VISIBLE else View.GONE; more.text = if (v) "Ascunde detaliile" else "Detalii tehnice" }.apply { tag = "aprs:sheet:more" }
        ui.put(box, more, 6); ui.put(box, tech, 0)
        if (pos != null) views.fact(tech, "Poziție", String.format(Locale.US, "%.5f, %.5f", pos.lat, pos.lon) + " • " + AprsGeo.age(s.positionAt, now))
        views.fact(tech, "Ora pachetului", java.text.SimpleDateFormat("dd.MM HH:mm:ss", Locale.getDefault()).format(Date(s.time)))
        views.fact(tech, "Drumul pachetului", p.path.joinToString(" → ").ifBlank { "direct" })
        ui.put(tech, ui.text(AprsText.show(p.info).take(256), 12f).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }, 8)
        return ScrollView(a).apply { addView(box) }
    }
    private fun weather(box: LinearLayout, d: AprsWx.Data) {
        val c = ui.col().apply { background = ui.shape(ui.accentSoft, 18); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12)); tag = "aprs:sheet:weather" }
        val top = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        d.temperatureC?.let { t -> val l = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            l.addView(ui.text(AprsFacts.number(t) + "°", 38f, true).apply { contentDescription = AprsFacts.number(t) + " grade Celsius" }); l.addView(ui.text("temperatură, °C", 12f)); top.addView(l, LinearLayout.LayoutParams(0, -2, 1f)) }
        if (d.windMps != null || d.windDirection != null) { val k = (d.windMps ?: 0.0) * 3.6
            val l = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            l.addView(ui.text(if (d.windMps == null) "Vânt" else "${k.roundToInt()} km/h", 20f, true))
            l.addView(ui.text((if (d.windMps == null) "" else "vânt " + AprsFacts.wind(k) + "\n") + (d.windDirection?.let { "din ${AprsFacts.direction(it)} ($it°)" } ?: "direcție variabilă sau netransmisă"), 12f))
            d.gustMps?.takeIf { it > 0 }?.let { l.addView(ui.text("rafale ${(it * 3.6).roundToInt()} km/h", 12f)) }
            top.addView(WindDial(a, d.windDirection), LinearLayout.LayoutParams(ui.dp(66), ui.dp(66)).apply { marginEnd = ui.dp(10) }); top.addView(l, LinearLayout.LayoutParams(0, -2, 1.1f)) }
        if (top.childCount > 0) ui.put(c, top, 8)
        val tiles = listOfNotNull(d.pressureHpa?.let { AprsFacts.number(it) + " hPa" to "presiune " + AprsFacts.pressure(it) }, d.humidity?.let { "${it.roundToInt()} %" to "umiditate" },
            d.rainHourMm?.let { AprsFacts.number(it) + " mm" to "ploaie, ultima oră" }, d.rain24Mm?.let { AprsFacts.number(it) + " mm" to "ploaie, 24 h" },
            d.rainMidnightMm?.takeIf { d.rain24Mm == null }?.let { AprsFacts.number(it) + " mm" to "ploaie, azi" }, d.sunWm2?.let { "$it W/m²" to "lumina soarelui" })
        tiles.chunked(2).forEach { views.tiles(c, it) }; ui.put(box, c, 12)
    }
}
