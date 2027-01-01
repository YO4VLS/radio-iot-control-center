package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Scrolls when its content needs more than [part] percent of the space offered by the parent. */
class LimitedScroll(c: Context, private val part: Int) : ScrollView(c) {
    init { isVerticalScrollBarEnabled = false }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, if (MeasureSpec.getMode(h) == MeasureSpec.EXACTLY || MeasureSpec.getSize(h) == 0) h else MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(h) * part / 100, MeasureSpec.AT_MOST))
}

/** Small building blocks of the APRS page. */
class AprsPage(private val a: Activity, private val ui: PanelUi) {
    fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun line() = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    fun icon(kind: String, name: String, key: String, color: Int = ui.fg, size: Int = 46, tap: () -> Unit) = FrameLayout(a).apply {
        isClickable = true; isFocusable = true; contentDescription = name; tooltipText = name; tag = key; background = ui.ripple(Color.TRANSPARENT, 12); minimumHeight = ui.dp(size); minimumWidth = ui.dp(size)
        addView(ModuleIcon(a, kind, color), FrameLayout.LayoutParams(ui.dp(23), ui.dp(23), Gravity.CENTER)); setOnClickListener { ui.action("APRS", tap) }
    }
    /** The map with one filter button and three tools; streets are requested only after the consent. */
    fun stage(map: AprsMapView, chip: Button, zoom: Boolean, online: (Boolean) -> Unit, locate: (LocateButton) -> Unit, full: () -> Unit) = FrameLayout(a).apply {
        addView(map, FrameLayout.LayoutParams(-1, -1)); contentDescription = "Harta stațiilor APRS"
        addView(chip.apply { background = ui.ripple(ui.surface, 20, ui.stroke); setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8)); maxLines = 1; elevation = ui.dp(2).toFloat() }, FrameLayout.LayoutParams(-2, -2, (if (AppTheme.leftHand) Gravity.END else Gravity.START) or Gravity.TOP).apply { setMargins(ui.dp(if (AppTheme.leftHand) 70 else 12), ui.dp(10), ui.dp(if (AppTheme.leftHand) 12 else 70), 0) })
        lateinit var streets: Button
        fun details(on: Boolean) { map.online = on; online(on); streets.visibility = if (on) View.GONE else View.VISIBLE }
        streets = ui.button("Străzi și detalii", ButtonKind.NORMAL) { MapFrame.askOnline(a) { details(true) } }.apply { background = ui.ripple(ui.surface, 20, ui.stroke); minHeight = ui.dp(44); minimumHeight = ui.dp(44); setPadding(ui.dp(14), 0, ui.dp(14), 0); elevation = ui.dp(2).toFloat(); visibility = if (map.online) View.GONE else View.VISIBLE }
        addView(streets, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.BOTTOM).apply { setMargins(ui.dp(12), 0, ui.dp(12), ui.dp(24)) })
        val tools = column().apply { background = ui.shape(ui.surface, 14, ui.stroke); elevation = ui.dp(2).toFloat() }
        val me = LocateButton(a, ui).apply { tag = "map:locate"; background = ui.ripple(Color.TRANSPARENT, 12); elevation = 0f }; me.setOnClickListener { ui.action("Hartă APRS") { locate(me) } }
        tools.addView(me, LinearLayout.LayoutParams(ui.dp(46), ui.dp(46)))
        tools.addView(icon("layers", "Ce arată harta", "aprs:layers") {
            TrDialog(a).setTitle("Harta").setItems(arrayOf(if (map.online) "Oprește străzile și detaliile" else "Străzi și detalii", "Arată toate stațiile", "Ce înseamnă culorile")) { _, i -> when (i) {
                0 -> if (map.online) details(false) else MapFrame.askOnline(a) { details(true) }
                1 -> map.fit()
                else -> TrDialog(a).setTitle("Culorile de pe hartă").setMessage("Verde: stație aflată prin internet.\nPortocaliu: stație auzită prin radio.\nAlbastru: eu.\n\nLinia arată drumul observat al stației; atinge-o ca să vezi al cui este. O stație ștearsă nu a mai fost auzită de peste o oră.\n\nDepărtezi și apropii cu două degete sau cu două atingeri.").setPositiveButton("Am înțeles", null).show()
            } }.setNegativeButton("Închide", null).show()
        })
        if (zoom) { tools.addView(sign("+", "Mărește") { map.zoomBy(1) }); tools.addView(sign("−", "Micșorează") { map.zoomBy(-1) }) }
        tools.addView(icon("full", "Hartă APRS pe tot ecranul", "aprs:map", tap = full))
        addView(tools, FrameLayout.LayoutParams(ui.dp(46), -2, (if (AppTheme.leftHand) Gravity.START else Gravity.END) or Gravity.TOP).apply { setMargins(0, ui.dp(10), ui.dp(12), 0) })
    }
    private fun sign(s: String, name: String, tap: () -> Unit) = ui.text(s, 22f, true).apply { gravity = Gravity.CENTER; contentDescription = name; tooltipText = name; isClickable = true; isFocusable = true; background = ui.ripple(Color.TRANSPARENT, 12); minimumHeight = ui.dp(46); minHeight = ui.dp(46); setOnClickListener { ui.action("Hartă APRS", tap) } }

    /** Card of a touched station: who it is and what can be done, in plain words. */
    fun station(s: AprsStation, me: AprsPosition?, kept: Boolean, followed: Boolean, track: List<AprsPosition>, older: Boolean, act: (String) -> Unit): View {
        val p = s.position; val key = AprsMapPoint.key(s.packet); val name = key.substringAfterLast('/'); val port = p?.let { Airports.match(name, it.lat, it.lon) }; val now = System.currentTimeMillis()
        val box = column().apply { tag = "aprs:sheet:card"; background = ui.shape(ui.surface, 20, ui.stroke); setPadding(ui.dp(16), ui.dp(10), ui.dp(16), ui.dp(12)) }
        val head = line(); if (p != null) head.addView(AprsGlyphView(a, p.table, p.symbol, if (s.source == "RF") 0xffffbd5b.toInt() else 0xff25b987.toInt()), LinearLayout.LayoutParams(ui.dp(42), ui.dp(42)).apply { marginEnd = ui.dp(12) })
        val names = column(); names.addView(ui.text(port?.title ?: name, 19f, true).apply { tag = "aprs:sheet:name" })
        names.addView(ui.text(listOfNotNull(if (port == null && CallLookup.looksLike(name)) CallCountry.of(name).ifEmpty { null } else null, p?.let { AprsSymbols.name(it.table, it.symbol) }, "auzită " + AprsTalk.heard(s.time, now)).joinToString(" · "), 13f)); head.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(icon(if (kept) "starred" else "star", if (kept) "Scoate din agendă" else "Adaugă în agendă", "aprs:sheet:star", ui.accent) { act("star") }); head.addView(icon("close", "Închide fișa", "aprs:sheet:close", ui.muted) { act("close") }); ui.put(box, head, 8)
        val tiles = LinearLayout(a); AprsTalk.facts(s, me).forEachIndexed { i, (v, l) -> val t = column().apply { background = ui.shape(ui.surface2, 12); setPadding(ui.dp(10), ui.dp(8), ui.dp(8), ui.dp(8)); contentDescription = "$v, $l" }
            t.addView(ui.text(v, 16f, true)); t.addView(ui.text(l, 11.5f)); tiles.addView(t, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = ui.dp(8) }) }; ui.put(box, tiles, 8)
        val words = AprsWx.parse(s.packet)?.note ?: AprsFacts.words(p?.comment ?: if (s.packet.info.startsWith(">")) s.packet.info.drop(1) else "")
        if (words.isNotBlank()) ui.put(box, ui.text("„${words.take(160)}”", 14f).apply { setTextColor(ui.fg); maxLines = 3 }, 8)
        ui.rows(box, listOf(ui.button("Scrie-i", ButtonKind.PRIMARY) { act("write") }.apply { tag = "aprs:sheet:write" }, ui.button(if (followed) "Nu mai urmări" else "Urmărește", ButtonKind.NORMAL) { act("follow") }.apply { tag = "aprs:sheet:follow" },
            ui.button("Traseu", ButtonKind.NORMAL) { act("trail") }.apply { tag = "aprs:sheet:trail"; alpha = if (track.size > 1) 1f else .55f }).onEach { it.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), ui.dp(8)) }, 3, 2)
        if (track.size > 1) ui.put(box, ui.text("Traseu: " + AprsTrack.words(track, now) + ". Atinge linia pentru oră și viteză.", 13f).apply { tag = "aprs:sheet:track" }, 2)
        if (older) ui.put(box, link("Traseu arătat: ${AprsTrack.window(AprsTrack.hours(a))} ▾", "aprs:sheet:window") { act("window") }, 0)
        ui.rows(box, listOf(link("Toate detaliile", "aprs:sheet:all") { act("all") }, link("Cine este?", "aprs:sheet:call") { act("call") }), 2, 0); return box
    }
    fun link(s: String, key: String, tap: () -> Unit) = ui.text(s, 14f, true).apply { setTextColor(ui.accent); gravity = Gravity.CENTER; minHeight = ui.dp(40); isClickable = true; isFocusable = true; tag = key; background = ui.ripple(Color.TRANSPARENT, 12); setPadding(ui.dp(10), 0, ui.dp(10), 0); setOnClickListener { ui.action("APRS", tap) } }

    /** One message; the state of a sent one is under the text. */
    fun bubble(l: AprsLine, time: String, now: Long, width: Int, again: (AprsOutgoing) -> Unit): View {
        val own = l.out != null; val r = ui.dp(16).toFloat(); val low = ui.dp(4).toFloat()
        val b = column().apply { background = GradientDrawable().apply { setColor(if (own) ui.accentSoft else ui.surface2); cornerRadii = floatArrayOf(r, r, r, r, if (own) low else r, if (own) low else r, if (own) r else low, if (own) r else low) }; setPadding(ui.dp(14), ui.dp(9), ui.dp(14), ui.dp(9)) }
        b.addView(ui.text(l.text, 15f, raw = true).apply { setTextColor(ui.fg); maxWidth = width; if (!own) setTextIsSelectable(true) })
        val state = l.out?.let { AprsTalk.state(it, now) }
        b.addView(ui.text(time + if (state == null) "" else " · $state", 12f).apply { maxWidth = width; if (l.out != null && !l.out.state.startsWith("ACK") && !l.out.answered) setTextColor(AppTheme.palette.warn) })
        if (l.out != null && l.out.open) { b.isClickable = true; b.isFocusable = true; b.contentDescription = "${l.text}, $state"; b.setOnClickListener { ui.action("Mesaj APRS") { again(l.out) } } }
        return LinearLayout(a).apply { gravity = if (own) Gravity.END else Gravity.START; addView(b, LinearLayout.LayoutParams(-2, -2)) }
    }
    /** One of the three ways of using APRS. */
    fun option(kind: String, title: String, detail: String, key: String, tap: () -> Unit) = line().apply {
        tag = key; isClickable = true; isFocusable = true; minimumHeight = ui.dp(62); setPadding(ui.dp(14), ui.dp(9), ui.dp(12), ui.dp(9)); contentDescription = "$title. $detail"
        addView(ModuleIcon(a, kind, ui.fg), LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)).apply { marginEnd = ui.dp(14) }); addView(column().apply { addView(ui.text(title, 16f, true)); addView(ui.text(detail, 13f)) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(View(a), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)).apply { marginStart = ui.dp(10) }); setOnClickListener { LogTrail.tap(title); ui.action("APRS", tap) }
    }
    fun mark(o: LinearLayout, on: Boolean) { o.isSelected = on; o.background = ui.ripple(if (on) ui.accentSoft else ui.surface, 16, if (on) ui.accent else ui.stroke); (o.getChildAt(0) as ModuleIcon).tint(if (on) ui.accent else ui.fg)
        o.getChildAt(2).background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (on) ui.surface else Color.TRANSPARENT); setStroke(ui.dp(if (on) 6 else 2), if (on) ui.accent else ui.muted) } }
    /** A settings row with its current value; it opens a page. */
    fun row(title: String, value: TextView, key: String, tap: () -> Unit) = line().apply {
        tag = key; isClickable = true; isFocusable = true; minimumHeight = ui.dp(58); setPadding(ui.dp(14), ui.dp(8), ui.dp(10), ui.dp(8)); background = ui.ripple(ui.surface, 14, ui.stroke)
        addView(column().apply { addView(ui.text(title, 15.5f, true)); addView(value.apply { maxLines = 2 }) }, LinearLayout.LayoutParams(0, -2, 1f)); addView(ModuleIcon(a, "next", ui.muted), LinearLayout.LayoutParams(ui.dp(20), ui.dp(20))); setOnClickListener { ui.action("APRS", tap) }
    }
    /** Icon with a caption, and a red counter over the icon. */
    class Tab(val view: LinearLayout, val icon: ModuleIcon, val name: TextView, val badge: TextView)
    fun tab(kind: String, title: String, tap: () -> Unit): Tab {
        val i = ModuleIcon(a, kind, ui.muted); val n = ui.text(title, 10.5f).apply { maxLines = 1; gravity = Gravity.CENTER }
        val badge = ui.text("", 9.5f, true).apply { gravity = Gravity.CENTER; setTextColor(Color.WHITE); background = ui.shape(0xffd93a3a.toInt(), 9); minWidth = ui.dp(17); minHeight = ui.dp(17); setPadding(ui.dp(4), 0, ui.dp(4), 0); setLineSpacing(0f, 1f); visibility = View.GONE; tag = "aprs:badge:$title" }
        val top = FrameLayout(a).apply { addView(i, FrameLayout.LayoutParams(ui.dp(21), ui.dp(21), Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM)); addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL or Gravity.TOP).apply { leftMargin = ui.dp(14) }) }
        val v = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true; isFocusable = true; minimumHeight = ui.dp(50); tag = "aprs:tab:$title"; contentDescription = title; addView(top, LinearLayout.LayoutParams(-1, ui.dp(25))); addView(n); setOnClickListener { ui.action("APRS", tap) } }
        return Tab(v, i, n, badge)
    }
}
