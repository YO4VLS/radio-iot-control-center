package ro.radioiot.control

import android.app.Activity
import android.content.*
import android.graphics.Bitmap
import android.os.*
import android.widget.*
import java.io.File
import java.util.Date
import java.util.concurrent.Executors
import kotlin.math.min

/** Weather charts received now; they are saved by themselves, also with the page closed. */
object FaxStore {
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "RadioIoT-fax-save").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    @Volatile var watch: FaxWatch? = null; @Volatile var order = 0; @Volatile var last: FaxImage? = null; private set
    @Volatile var note = ""; private set
    @Volatile private var app: Context? = null; private var file: File? = null
    fun open(c: Context) { app = c.applicationContext }
    fun bitmap(f: FaxImage, part: Int): Bitmap? { val rows = f.rows / part; val w = f.width / part; if (rows < 1) return null; val src = f.pixels; val p = IntArray(w * rows)
        for (y in 0 until rows) for (x in 0 until w) { var s = 0; for (b in 0 until part) for (a in 0 until part) s += src[(y * part + b) * f.width + x * part + a].toInt() and 255; val g = s / (part * part); p[y * w + x] = 0xff000000.toInt() or (g * 0x10101) }
        return Bitmap.createBitmap(p, w, rows, Bitmap.Config.ARGB_8888) }
    fun done(f: FaxImage, hz: Long) { last = f; val c = app ?: return; io.execute { try { val b = bitmap(f, 1)!!; file = Library.picture(c, "WEFAX ${hz / 1000} kHz", b); b.recycle(); note = "Hartă salvată: ${f.rows} linii" + if (f.whole) "" else ", incompletă"; AppLog.note("WEFAX", "$note, ${f.lpm} linii pe minut, IOC ${f.ioc}") } catch (e: Exception) { note = "Harta nu a putut fi salvată: ${e.message}"; AppLog.problem("WEFAX", note) } } }
    /** Moves the edge of the last chart and writes the same file again. */
    fun roll(part: Double) { val f = last ?: return; val n = f.roll((f.width * part).toInt()); last = n; io.execute { runCatching { val b = bitmap(n, 1)!!; file?.takeIf { it.exists() }?.outputStream()?.use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; b.recycle() }.onFailure { note = "Harta nu a putut fi salvată: ${it.message}" } } }
}

/** NAVTEX bulletins and weather charts for ships. */
class MarinePanel(private val a: Activity, private val root: LinearLayout, private val prepare: (Long, LiveMode) -> Unit, private val open: (String) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private var closed = false
    private var fax = prefs.getBoolean("marineFax", false); private lateinit var page: LinearLayout; private var status: TextView? = null; private var now: TextView? = null; private var list: LinearLayout? = null; private var picture: ImageView? = null; private var edge: LinearLayout? = null; private var go: Button? = null
    private var seen = -1; private var drawn = -1; private var from: FaxImage? = null; private var times = ArrayList<Pair<TextView, NavGuide.Station>>()
    private val clock = android.text.format.DateFormat.getTimeFormat(a); private val day = android.text.format.DateFormat.getDateFormat(a)
    companion object { val charts = listOf(3_855_000L, 7_880_000L, 13_882_500L); private const val ROWS = 40; private const val PART = 4 }
    fun close() { closed = true; main.removeCallbacksAndMessages(null) }
    fun render() { NavStore.load(File(a.filesDir, "navtex.tsv"))
        ui.put(root, ui.text("NAVTEX și hărți meteo", 26f, true), 10); val l = ArrayList<Button>(); listOf("Buletine NAVTEX", "Hărți meteo (WEFAX)").forEachIndexed { i, n -> l += ui.chip(n, fax == (i == 1)) { fax = i == 1; prefs.edit().putBoolean("marineFax", fax).apply(); l.forEachIndexed { k, b -> ui.mark(b, k == i) }; draw() }.apply { tag = "marine:mode:$i" } }
        ui.rows(root, l, 2, 8); page = ui.col(); ui.put(root, page, 0); draw(); tick.run() }
    private fun khz(hz: Long) = (hz / 1000.0).toString().removeSuffix(".0").replace('.', ',')
    private fun draw() { page.removeAllViews(); status = null; now = null; list = null; picture = null; edge = null; go = null; seen = -1; drawn = -1; from = null; times.clear(); if (fax) charts() else bulletins(); refresh() }
    private fun bulletins() { val c = ui.card(page, "Ce asculți")
        ui.rows(c, NavGuide.dials.map { (hz, n) -> ui.chip("${khz(hz)} kHz\n$n") { prepare(hz, LiveMode.NAVTEX) }.apply { tag = "nav:tune:$hz" } }, 3, 4); status = ui.text("", 14f).apply { tag = "marine:status" }; ui.put(c, status!!, 4)
        ui.put(c, ui.text("Pe 518 și 490 kHz ai nevoie de o antenă pentru unde medii: fir lung sau buclă. Pe o antenă scurtă, cel mai probabil nu se aude nimic. Ziua bătaia este mai mică decât noaptea.", 13f), 0)
        now = ui.text("", 14f, raw = true).apply { tag = "nav:now"; typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }; ui.put(ui.card(page, "Se primește acum"), now!!, 0)
        val s = ui.card(page, "Stații de la Marea Neagră"); for (x in NavGuide.near) { ui.put(s, ui.text("${x.name} • ${x.letter} • ${khz(x.hz)} kHz", 15f, true), 0); val t = ui.text("", 13f); times += t to x; ui.put(s, t, if (x.note.isEmpty()) 8 else 0); if (x.note.isNotEmpty()) ui.put(s, ui.text("Atenție: ${x.note}.", 13f), 8) }
        ui.put(s, ui.text("Orele sunt calculate din litera stației: zece minute, la fiecare patru ore. Listele publice nu se potrivesc toate, deci ia-le ca orientative.", 12f), 0)
        list = ui.col(); ui.put(page, list!!, 0) }
    private fun messages(l: LinearLayout) { l.removeAllViews(); val all = NavStore.all(); val c = ui.card(l, "Mesaje primite"); if (all.isEmpty()) { ui.put(c, ui.text("Încă niciunul.", 14f).apply { tag = "nav:empty" }, 0); return }
        ui.put(c, ui.text("Nu folosi aceste mesaje pentru navigație: pot avea greșeli de recepție.", 13f), 6)
        all.take(ROWS).forEachIndexed { i, m -> val b = ui.col().apply { background = ui.shape(ui.surface2, 12); setPadding(ui.dp(12), ui.dp(8), ui.dp(12), ui.dp(8)); tag = "nav:msg:$i" }
            ui.put(b, ui.text(NavGuide.kind(m.kind), 16f, true), 0); ui.put(b, ui.text(listOf(NavGuide.station(m.station, m.hz) ?: if (m.station.isEmpty()) "Stație necunoscută" else "Stația ${m.station}", m.code, "${khz(m.hz)} kHz", "${day.format(Date(m.at))} ${clock.format(Date(m.at))}").filter { it.isNotEmpty() }.joinToString(" • "), 12f), 2)
            val flaws = listOfNotNull(if (m.whole) null else "mesaj incomplet", if (m.damage > 0) "${m.damage}% caractere necitite, scrise „_”" else null); if (flaws.isNotEmpty()) ui.put(b, ui.text(flaws.joinToString(" • "), 12f), 2)
            ui.put(b, ui.text(m.text, 13f, raw = true).apply { typeface = android.graphics.Typeface.MONOSPACE; setTextIsSelectable(true) }, 0); ui.put(c, b, 8) }
        if (all.size > ROWS) ui.put(c, ui.text("Sunt afișate primele $ROWS. „Copiază mesajele” le cuprinde pe toate.", 12f), 4)
        ui.rows(c, listOf(ui.button("Copiază mesajele") { a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("NAVTEX", all.joinToString("\n\n") { "${it.code} ${khz(it.hz)} kHz ${java.time.Instant.ofEpochMilli(it.at)}\n${it.text}" })); form.toast("Copiat.") }, ui.button("Șterge mesajele") { NavStore.clear(); refresh() }.apply { tag = "nav:clear" }), 2, 0) }
    private fun charts() { val c = ui.card(page, "Ce asculți")
        ui.rows(c, charts.map { hz -> ui.chip("${khz(hz)} kHz\nDWD, Germania") { prepare(hz, LiveMode.WEFAX) }.apply { tag = "fax:tune:$hz" } }, 3, 4); status = ui.text("", 14f).apply { tag = "marine:status" }; ui.put(c, status!!, 4)
        ui.put(c, ui.text("Ziua încearcă 7880 sau 13882,5 kHz, noaptea 3855 sau 7880 kHz. Stația face pauze între hărți; programul exact este pe dwd.de. O hartă durează de regulă circa zece minute și se salvează singură.", 13f), 6)
        go = ui.button("", ButtonKind.NORMAL) { FaxStore.order = if (FaxStore.watch?.state == FaxWatch.State.PICTURE) 2 else 1 }.apply { tag = "fax:go" }; ui.put(c, go!!, 0)
        val v = ui.card(page, "Harta"); picture = ImageView(a).apply { adjustViewBounds = true; tag = "fax:picture"; contentDescription = "Harta primită" }; ui.put(v, picture!!, 6); edge = ui.col().apply { visibility = android.view.View.GONE }; ui.put(v, edge!!, 0)
        ui.put(edge!!, ui.text("Dacă marginea hărții este în mijloc, mut-o. Fișierul salvat se schimbă și el.", 13f), 4); ui.rows(edge!!, listOf(ui.button("◀ Mută") { shift(.05) }.apply { tag = "fax:left" }, ui.button("Mută ▶") { shift(-.05) }), 2, 4)
        ui.put(v, ui.button("Deschide înregistrările", ButtonKind.NORMAL) { open("Înregistrări și spațiu") }, 0) }
    private fun shift(by: Double) { FaxStore.roll(by); drawn = -1; refresh() }
    private fun refresh() { val s = SdrPlayback.snapshot; val want = if (fax) LiveMode.WEFAX else LiveMode.NAVTEX; val on = s.active && s.config?.live == want; val w = FaxStore.watch
        status?.text = if (!s.active) "Receptorul este oprit. Leagă-l prin USB și atinge o frecvență: pornește singur." else if (!on) "Receptorul merge, dar fără acest decodor. Atinge o frecvență."
            else if (!fax) "${khz(s.tuned)} kHz • " + (if (NavStore.heard) "primesc un buletin" else "aștept un semnal") else "${khz(s.tuned)} kHz • " + (w?.state ?: FaxWatch.State.WAIT).label + (w?.image?.let { " • ${it.rows} linii" }.orEmpty()) + (FaxStore.note.takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty())
        if (!fax) { val t = System.currentTimeMillis(); for ((v, x) in times) v.text = if (NavGuide.running(x.letter, t)) "Ar trebui să emită acum." else "Următoarea emisie: ${clock.format(Date(NavGuide.next(x.letter, t)))}"
            now?.text = if (on) NavStore.text.takeLast(600).ifEmpty { "…" } else "…"; if (seen != NavStore.changes) { seen = NavStore.changes; list?.let(::messages) }; return }
        go?.apply { isEnabled = on; text = if (w?.state == FaxWatch.State.PICTURE) "Oprește și salvează harta" else "Am pierdut începutul: desenează de acum" }
        val f = (if (on) w?.image else null) ?: FaxStore.last; val done = f != null && f === FaxStore.last; edge?.visibility = if (done) android.view.View.VISIBLE else android.view.View.GONE
        if (f != null && (f !== from || f.rows / PART != drawn)) { from = f; drawn = f.rows / PART; FaxStore.bitmap(f, PART)?.let { picture?.setImageBitmap(it) } } }
    private val tick = object : Runnable { override fun run() { if (closed) return; refresh(); main.postDelayed(this, 1000) } }
}
