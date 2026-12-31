package ro.radioiot.control

import android.app.Activity
import android.content.*
import android.os.*
import android.widget.*
import java.util.Locale
import kotlin.math.abs

/** FT8, FT4, WSPR and Morse: prepares the receiver and shows who was heard, how far and in which direction. */
class DigiPanel(private val a: Activity, private val root: LinearLayout, private val prepare: (Long, LiveMode) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private var closed = false
    private val modes = listOf(LiveMode.FT8 to "FT8", LiveMode.FT4 to "FT4", LiveMode.WSPR to "WSPR", LiveMode.CW to "CW"); private var mode = prefs.getInt("digiMode", 0).coerceIn(0, 3); private var sort = prefs.getInt("digiSort", 0); private var cq = false; private var seen = -1; private var minute = 0L
    private lateinit var status: TextView; private lateinit var bands: LinearLayout; private lateinit var list: LinearLayout; private lateinit var note: TextView
    private fun own() = prefs.getString("hamLocator", "").orEmpty().trim().uppercase(Locale.ROOT)
    companion object {
        /** CW centres of activity in the IARU Region 1 band plan. */
        val cw = listOf(3_560_000L, 7_030_000L, 14_060_000L, 18_086_000L, 21_060_000L, 24_906_000L, 28_060_000L)
        private const val ROWS = 60
    }
    fun close() { closed = true; AudioScope.on = false; main.removeCallbacksAndMessages(null) }
    fun render() {
        ui.put(root, ui.text("FT8, WSPR și telegrafie", 26f, true), 10); val c = ui.card(root, "Ce asculți")
        val chips = ArrayList<Button>(); modes.forEachIndexed { i, (_, n) -> chips += ui.chip(n, i == mode) { mode = i; prefs.edit().putInt("digiMode", i).apply(); chips.forEachIndexed { k, b -> ui.mark(b, k == i) }; choose(); draw() }.apply { tag = "digi:$n" } }
        ui.rows(c, chips, 4, 4); note = ui.text("", 13f); ui.put(c, note, 6); bands = ui.col(); ui.put(c, bands, 4); status = ui.text("", 14f).apply { tag = "digi:status" }; ui.put(c, status, 4)
        if (!HamMath.validLocator(own())) { val f = form.field("", caps = true); ui.labeled(c, "Locatorul meu, pentru distanță și direcție (de exemplu KN34)", f); ui.put(c, ui.button("Salvează locatorul") { val v = f.text.toString().trim().uppercase(Locale.ROOT); if (HamMath.validLocator(v)) { Station.setLocator(a, v); form.toast("Locator salvat."); draw() } else form.toast("Locator invalid. Exemplu: KN34 sau KN34BJ.") }, 4) }
        // The band stays visible while the decoder works: the whole received part, or only the channel that is decoded.
        val v = ui.card(root, "Banda"); view = SdrSpectrumView(a).apply { tag = "digi:band:view"; hint = "Pornește recepția ca să vezi banda"; fall = .55f; onTune = { hz -> if (!this@DigiPanel.channel && modes[this@DigiPanel.mode].first == LiveMode.CW && SdrPlayback.snapshot.active) prepare(hz, LiveMode.CW) } }
        v.addView(view, LinearLayout.LayoutParams(-1, ui.dp(230)).apply { bottomMargin = ui.dp(6) })
        val wide = ui.chip("Toată banda") {}; val narrow = ui.chip("Canalul, 0–3 kHz") {}
        fun pick(c: Boolean) { channel = c; AudioScope.on = c; ui.mark(wide, !c); ui.mark(narrow, c); drawn = null; bandAt = 0L; prefs.edit().putBoolean("digiChannel", c).apply() }
        wide.tag = "digi:view:band"; narrow.tag = "digi:view:channel"; wide.setOnClickListener { pick(false) }; narrow.setOnClickListener { pick(true) }; ui.rows(v, listOf(wide, narrow), 2, 4)
        ui.put(v, ui.text("Mărește cu două degete. La CW, atinge un semnal din toată banda ca să îl decodezi.", 12f), 0); pick(prefs.getBoolean("digiChannel", false))
        list = ui.col(); ui.put(root, list, 0); choose(); tick.run(); picture.run()
    }
    private lateinit var view: SdrSpectrumView; private var channel = false; private var drawn: FloatArray? = null; private var bandAt = 0L
    private val picture = object : Runnable { override fun run() { if (closed) return; val s = SdrPlayback.snapshot; val c = s.config
        if (s.active && c != null) { view.hint = ""
            if (channel) AudioScope.frame()?.let { f -> val mid = s.tuned + AudioScope.WIDTH / 2; if (bandAt != mid) { bandAt = mid; view.reset(mid, AudioScope.WIDTH, "") ; view.channel = 0..0; view.tune(s.tuned) }; view.frame(f) }
            else s.frame?.let { f -> if (f !== drawn) { drawn = f; if (bandAt == 0L || view.centerHz != s.frameCenter && abs(view.centerHz - s.frameCenter) > c.rate) { view.reset(s.frameCenter, c.rate, "") }; bandAt = s.frameCenter; view.frame(f, s.frameCenter); view.tune(s.tuned); view.channel = SdrBands.channel(c.mode) } } }
        else view.hint = "Pornește recepția ca să vezi banda"
        main.postDelayed(this, 80) } }
    private val tick = object : Runnable { override fun run() { if (closed) return; val s = SdrPlayback.snapshot; val live = s.config?.live
        status.text = if (!s.active) "Receptorul este oprit. Leagă-l prin USB și atinge o bandă: pornește singur." else if (live == null || modes.none { it.first == live }) "Receptorul merge, dar fără acest decodor. Atinge o bandă ca să îl pornesc." else "Ascult ${mhz(s.tuned)} MHz\n" + s.status.lines().filter { l -> " live • " in l || live == LiveMode.CW && l.startsWith("…") }.joinToString("\n")
        val now = System.currentTimeMillis() / 20_000; if (DigiStore.changes != seen || now != minute) { minute = now; draw() }; main.postDelayed(this, 1000) } }
    private fun mhz(hz: Long) = String.format(Locale.US, "%.3f", hz / 1e6).replace('.', ',')
    private fun choose() {
        bands.removeAllViews(); val m = modes[mode].first; val l = if (m == LiveMode.CW) cw else HamBands.spots.filter { it.name == modes[mode].second }.map { it.hz }
        note.text = when (m) { LiveMode.FT8 -> "Transmisii de 15 secunde. Ora telefonului trebuie să fie exactă, cu cel mult o secundă diferență."; LiveMode.FT4 -> "Transmisii de 7,5 secunde, folosite mai ales la concursuri."; LiveMode.WSPR -> "Balize de putere mică, câte două minute. Primul rezultat apare după 2–4 minute."
            else -> "Acordă pe purtătoarea stației: aplicația o aude ca ton de 700 Hz și măsoară singură viteza. Decodează o singură stație, cea mai puternică." }
        ui.rows(bands, l.map { hz -> val b = HamBands.all.firstOrNull { hz in it.low..it.high }?.name.orEmpty(); ui.chip("$b\n${mhz(hz)}") { prepare(hz, m) }.apply { tag = "digi:band:$hz"; contentDescription = "$b, ${mhz(hz)} MHz" } }, 4, 4)
    }
    private fun draw() {
        seen = DigiStore.changes; list.removeAllViews()
        if (modes[mode].first == LiveMode.CW) { val c = ui.card(list, "Text primit"); val t = DigiStore.cwText(); ui.put(c, ui.text(t.takeLast(3000).ifBlank { "Încă nimic. „?” înseamnă un semn pe care nu l-am putut citi." }, 17f).apply { tag = "digi:cw"; setTextIsSelectable(true); typeface = android.graphics.Typeface.MONOSPACE })
            if (t.isNotBlank()) ui.rows(c, listOf(ui.button("Copiază") { copy(t) }, ui.button("Șterge textul") { DigiStore.clearCw(); draw() }), 2, 4); return }
        val name = modes[mode].second; val all = DigiStore.all().filter { it.mode == name }; val me = own(); val l = DigiStore.stations(all, me, sort, cq); val c = ui.card(list, "Stații auzite • $name")
        if (all.isEmpty()) { ui.put(c, ui.text("Încă niciuna.", 14f).apply { tag = "digi:empty" }); return }
        ui.rows(c, listOf("Cele mai noi", "Cele mai departe", "Cele mai tari").mapIndexed { i, n -> ui.chip(n, sort == i) { sort = i; prefs.edit().putInt("digiSort", i).apply(); draw() } } + if (name == "WSPR") emptyList() else listOf(ui.chip("Numai CQ", cq) { cq = !cq; draw() }), 2, 4)
        val best = l.mapNotNull { DigiStore.path(me, it.first.grid) }.maxOfOrNull { it.first }; ui.put(c, ui.text("${l.size} ${if (l.size == 1) "stație" else "stații"} • ${all.size} mesaje" + (best?.let { " • cea mai departe la ${it.toInt()} km" } ?: if (HamMath.validLocator(me)) "" else " • completează locatorul pentru distanțe"), 13f), 4)
        val now = System.currentTimeMillis()
        for ((s, count) in l.take(ROWS)) { val row = ui.col().apply { background = ui.shape(ui.surface2, 12); setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8)) }
            val top = LinearLayout(a); top.addView(ui.text(s.from.ifEmpty { s.text } + if (s.cq) "  CQ" else "", 16f, true).apply { if (s.cq) setTextColor(AppTheme.palette.good) }, LinearLayout.LayoutParams(0, -2, 1f)); top.addView(ui.text("${if (s.snr > 0) "+" else ""}${s.snr} dB", 14f, true)); ui.put(row, top, 2)
            val min = (now - s.at) / 60_000; ui.put(row, ui.text(listOf(CallCountry.of(s.from), DigiStore.where(me, s.grid), s.grid, s.dbm?.let { "$it dBm" }.orEmpty(), if (min < 1) "acum" else if (min < 120) "acum $min min" else "acum ${min / 60} h", if (s.dial > 0) "${mhz(s.dial)} MHz" else "", if (count > 1) "de $count ori" else "").filter { it.isNotBlank() }.joinToString(" • "), 13f), 0)
            if (s.from.isNotEmpty() && name != "WSPR") ui.put(row, ui.text(s.text, 12f).apply { setTextIsSelectable(true) }, 0); ui.put(c, row, 6) }
        if (l.size > ROWS) ui.put(c, ui.text("Sunt afișate primele $ROWS. „Copiază lista” le cuprinde pe toate.", 12f), 4)
        ui.rows(c, listOf(ui.button("Copiază lista") { copy(l.joinToString("\n") { DigiStore.line(it.first, me) }) }, ui.button("Șterge lista") { DigiStore.clear(); draw() }), 2, 4)
        ui.put(c, ui.text("Distanța vine din locatorul transmis de stație, deci este aproximativă. Semnalul (dB) este estimat față de zgomotul din 2500 Hz.", 12f), 0)
    }
    private fun copy(s: String) { a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Recepție", s)); form.toast("Copiat.") }
}
