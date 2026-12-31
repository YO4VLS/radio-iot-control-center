package ro.radioiot.control

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The page of the panoramic scan. Closing it does not stop the scan. */
class PanoPanel(private val a: Activity, private val root: LinearLayout, private val receiver: () -> String?, private val listen: (Long, RxMode) -> Unit) {
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); private var closed = false
    private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val bands = listOf(PanoSearch.TV, PanoSearch.DAB, PanoBand("FM, 87–108,5 MHz", 87_000_000, 108_500_000), PanoBand("Aviație, 118–137 MHz", 118_000_000, 137_000_000), PanoBand("2 m și servicii, 136–174 MHz", 136_000_000, 174_000_000), PanoBand("70 cm, 430–440 MHz", 430_000_000, 440_000_000))
    private var chosen = prefs.getInt("panoBand", 0).coerceIn(0, bands.size); private var careful = prefs.getBoolean("panoCareful", false); private var hold = false
    private var waitUntil = 0L; private var says = ""; private var drawnParts = -1L; private var drawnPass = -1; private var shown: PanoScan? = null; private var touched: Long? = null; private var listKey = ""
    private lateinit var view: SdrSpectrumView; private lateinit var status: TextView; private lateinit var start: Button; private lateinit var list: LinearLayout; private lateinit var log: LinearLayout; private lateinit var pick: TextView; private lateinit var go: Button; private lateinit var low: EditText; private lateinit var high: EditText; private lateinit var own: LinearLayout
    private lateinit var dab: LinearLayout; private lateinit var dabSays: TextView; private lateinit var dabAll: Button; private lateinit var dabOne: Button; private lateinit var dabList: LinearLayout; private var waits: (() -> Unit)? = null; private var dabKey = ""
    fun close() { closed = true; main.removeCallbacksAndMessages(null) }
    private fun say(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()

    fun render() {
        ui.put(root, ui.text("Spectru panoramic", 24f, true), 4); ui.put(root, ui.text("Receptorul trece pe rând prin bandă, iar aplicația lipește bucățile într-o singură imagine. Nivelurile sunt relative (dBFS), nu dBm.", 13f), 8)
        val g = ui.card(root, "Imaginea"); view = SdrSpectrumView(a).apply { tag = "pano:view"; fall = .4f; hint = "Alege banda și pornește scanarea"; onTune = { hz -> touch(hz) } }
        g.addView(view, LinearLayout.LayoutParams(-1, ui.dp(320)).apply { bottomMargin = ui.dp(6) })
        status = ui.text("", 14f).apply { tag = "pano:status" }; ui.put(g, status, 4); start = ui.button("▶ Scanează", ButtonKind.PRIMARY) { toggle() }.apply { tag = "pano:start" }; ui.put(g, start, 4)
        pick = ui.text("", 14f, true).apply { tag = "pano:pick"; visibility = android.view.View.GONE }; ui.put(g, pick, 2); go = ui.button("Ascultă aici", ButtonKind.NORMAL) { touched?.let(::hear) }.apply { tag = "pano:listen"; visibility = android.view.View.GONE }; ui.put(g, go, 4)
        val b = ui.card(root, "Ce bandă"); val chips = ArrayList<Button>(); fun mark() { chips.forEachIndexed { i, x -> ui.mark(x, i == chosen) }; own.visibility = if (chosen == bands.size) android.view.View.VISIBLE else android.view.View.GONE; dabCard() }
        own = ui.col(); (bands.map { it.name } + "Alt interval").forEachIndexed { i, n -> chips += ui.chip(n.replace(", ", "\n")) { chosen = i; prefs.edit().putInt("panoBand", i).apply(); mark(); if (PanoSearch.status != null) say("Se aplică la următoarea pornire.") }.apply { tag = "pano:band:$i" } }
        ui.rows(b, chips, 2, 4); fun field(k: String, d: String) = EditText(a).apply { setText(prefs.getString(k, d)); setSingleLine(true); setTextColor(ui.fg); inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL; tag = k }
        low = field("pano:low", "400"); high = field("pano:high", "500"); ui.labeled(own, "De la, MHz", low); ui.labeled(own, "Până la, MHz (cel mult 300 MHz lățime)", high)
        ui.rows(own, listOf(8, 20, 50, 100).map { w -> ui.chip("$w MHz") { val mid = (SdrPlayback.tuned.takeIf { it > 0 } ?: 435_000_000L) / 1e6; val l = maxOf(1.0, mid - w / 2.0); low.setText(String.format(Locale.ROOT, "%.3f", l)); high.setText(String.format(Locale.ROOT, "%.3f", l + w)) } }, 4, 2); ui.put(own, ui.text("Lățimile se așază în jurul frecvenței receptorului.", 12f), 2); ui.put(b, own, 0); mark()
        val weak = TrCheck(a).apply { text = "Semnale slabe: mai multe imagini pe pas și mediere între treceri"; tag = "pano:careful"; setTextColor(ui.fg); isChecked = careful; minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> careful = v; prefs.edit().putBoolean("panoCareful", v).apply(); if (PanoSearch.status != null) say("Se aplică la următoarea pornire.") } }; ui.put(b, weak, 2)
        ui.put(b, TrCheck(a).apply { text = "Arată nivelul maxim de la pornire"; tag = "pano:hold"; setTextColor(ui.fg); minHeight = ui.dp(48); setOnCheckedChangeListener { _, v -> hold = v; drawnParts = -1 } }, 0)
        dab = ui.col(); ui.put(root, dab, 0); buildDab(); dabCard(); list = ui.col(); ui.put(root, list, 0); log = ui.col(); ui.put(root, log, 0); tick.run()
    }
    /** Which multiplexes are received, by name. */
    private fun buildDab() { val c = ui.card(dab, "DAB: multiplexuri și posturi"); dabSays = ui.text("", 14f).apply { tag = "pano:dab:says" }; ui.put(c, dabSays, 4)
        dabAll = ui.button("Caută multiplexuri în toată banda", ButtonKind.PRIMARY) { dabGo { PanoScan.dab } }.apply { tag = "pano:dab:all" }; ui.put(c, dabAll, 4)
        dabOne = ui.button("", ButtonKind.NORMAL) { block()?.let { b -> dabGo { listOf(b) } } }.apply { tag = "pano:dab:one" }; ui.put(c, dabOne, 4); dabList = ui.col(); ui.put(c, dabList, 0) }
    private fun dabCard() { if (::dab.isInitialized) dab.visibility = if (bands.getOrNull(chosen) === PanoSearch.DAB) android.view.View.VISIBLE else android.view.View.GONE }
    private fun block() = touched?.let { hz -> PanoScan.dab.firstOrNull { kotlin.math.abs(it.center - hz) <= it.width / 2 } }
    private fun dabGo(blocks: () -> List<WideChannel>) {
        if (DabSearch.status != null) { DabSearch.stop(); return }; if (PanoSearch.status != null) PanoSearch.stop(); if (waitUntil > 0) { waitUntil = 0; return }
        ready { DabSearch.refusal()?.let { says = it } ?: DabSearch.start(a, blocks()) } }
    /** Runs [f] when the receiver gives pictures; starts it if needed. */
    private fun ready(f: () -> Unit) { says = ""; if (SdrPlayback.snapshot.active) { f(); return }; receiver()?.let { says = it; return }; waits = f; waitUntil = System.currentTimeMillis() + 25_000 }
    private fun drawDab() { val run = DabSearch.status; val one = block()
        val s = DabSearch.at?.let { DabBook.at(it.center) }?.takeIf { it.frames > 0 }
        val t = run?.let { it + (s?.let { x -> "\nSemnal DAB găsit • ${x.snr.toInt()} dB • date corecte ${x.quality}%" + (x.ensemble?.let { e -> "\n${e.name.ifEmpty { e.code }} • ${DabBook.count(e.services.size)}" } ?: "") } ?: "") }
            ?: if (waitUntil > 0) "Pornesc receptorul…" else says.ifEmpty { DabSearch.result.ifEmpty { "Citește numele multiplexului și lista posturilor. Sunetul DAB nu se aude încă." } }
        if (dabSays.text.toString() != t) dabSays.text = t; val b = if (run != null || waitUntil > 0) "■ Oprește" else "Caută multiplexuri în toată banda"; if (dabAll.text.toString() != b) dabAll.text = b
        dabOne.visibility = if (run == null && waitUntil == 0L && one != null) android.view.View.VISIBLE else android.view.View.GONE; if (one != null) "Citește posturile de pe ${one.name}".let { if (dabOne.text.toString() != it) dabOne.text = it }
        val key = prefs.getString("dabBook", "").orEmpty(); if (key == dabKey) return; dabKey = key; dabList.removeAllViews(); val l = DabBook.parse(key); if (l.isEmpty()) return; val f = SimpleDateFormat("dd.MM HH:mm", Locale.ROOT)
        l.forEach { e -> val ch = PanoScan.dab.first { it.name == e.block }; ui.put(dabList, ui.text("${e.ensemble.name.ifEmpty { e.ensemble.code }}", 16f, true).apply { minHeight = ui.dp(40); isClickable = true; setOnClickListener { touch(ch.center) } }, 0)
            ui.put(dabList, ui.text("${e.block} • ${PanoScan.mhz(ch.center)} MHz • cod ${e.ensemble.code} • auzit ${f.format(Date(e.last))}", 12f), 2)
            ui.put(dabList, ui.text(if (e.ensemble.services.isEmpty()) "Lista posturilor nu a putut fi citită." else e.ensemble.services.joinToString("\n") { x -> "${x.name.ifEmpty { "%X".format(Locale.ROOT, x.id) }} • ${x.kind}" + if (x.kbps > 0) " • ${x.kbps} kbit/s" else "" }, 14f), 8) }
        ui.put(dabList, ui.button("Șterge lista multiplexurilor", ButtonKind.NORMAL) { DabSearch.forget(a) }.apply { tag = "pano:dab:forget" }, 0) }
    private fun touch(hz: Long) { touched = hz; view.tune(hz); val l = PanoSearch.scan?.level(hz); val ch = PanoSearch.band?.channels?.firstOrNull { kotlin.math.abs(it.center - hz) <= it.width / 2 }
        pick.text = listOfNotNull("${PanoScan.mhz(hz)} MHz", ch?.let { "canalul ${it.name}" }, l?.let { "${it.toInt()} dBFS" }).joinToString(" • "); pick.visibility = android.view.View.VISIBLE; go.visibility = android.view.View.VISIBLE }
    private fun hear(hz: Long) { PanoSearch.stop(); DabSearch.stop(); listen(hz, if (PanoSearch.band?.channels?.isNotEmpty() == true) RxMode.SPECTRUM else SdrBands.at(hz)?.mode ?: RxMode.NFM) }
    private fun wanted(): PanoBand? { bands.getOrNull(chosen)?.let { return it }
        fun n(f: EditText) = f.text.toString().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 1.0..6000.0 }
        val l = n(low); val h = n(high)
        if (l == null || h == null || h - l < 1 || h - l > 300) return null; prefs.edit().putString("pano:low", low.text.toString()).putString("pano:high", high.text.toString()).apply(); return PanoBand("${PanoScan.mhz((l * 1e6).toLong(), 0)}–${PanoScan.mhz((h * 1e6).toLong(), 0)} MHz", (l * 1e6).toLong(), (h * 1e6).toLong()) }
    private fun toggle() {
        if (PanoSearch.status != null) { PanoSearch.stop(); return }; if (waitUntil > 0) { waitUntil = 0; return }; says = ""
        if (wanted() == null) { say("Scrie un interval între 1 și 6000 MHz, lat de 1–300 MHz."); return }
        if (DabSearch.status != null) DabSearch.stop()
        ready(::begin)
    }
    private fun begin() { val b = wanted() ?: return; PanoSearch.refusal()?.let { says = it; return }; if (b === PanoSearch.DAB && !AlertCenter.allowed(a)) AlertCenter.ask(a); PanoSearch.start(a, b, careful) }
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Spectru panoramic") { draw() }; main.postDelayed(this, 250) } }
    private fun draw() {
        if (waitUntil > 0) { if (SdrPlayback.snapshot.let { it.active && it.frame != null }) { waitUntil = 0; waits?.invoke(); waits = null } else if (System.currentTimeMillis() > waitUntil) { waitUntil = 0; says = "Receptorul nu a pornit. Verifică legătura USB." } }
        drawDab(); val p = PanoSearch; val s = p.scan; val run = p.status
        val t = run?.let { it + if (p.seconds > 0) ". O trecere durează ${p.seconds} s." else "" } ?: if (waitUntil > 0) "Pornesc receptorul…" else says.ifEmpty { p.result.ifEmpty { "Cu RTL-SDR, banda TV cere peste 130 de pași. HackRF la 20 MHz trece de câteva ori mai repede." } }
        if (status.text.toString() != t) status.text = t; val b = if (run != null || waitUntil > 0) "■ Oprește" else "▶ Scanează"; if (start.text.toString() != b) start.text = b
        if (s != null && p.parts != drawnParts && p.parts > 0) { if (shown !== s) { shown = s; drawnPass = -1; view.hint = ""; view.reset((s.low + s.high) / 2, (s.high - s.low).toInt(), "") }
            val row = p.passes > 0 && p.passes != drawnPass; drawnPass = p.passes; drawnParts = p.parts; view.frame(s.frame(hold = hold), row = row); view.marks = p.found.map { x -> x.channel.center to (x.channel.name + (if (p.band === PanoSearch.DAB) DabSearch.saved(a).firstOrNull { it.block == x.channel.name }?.ensemble?.name?.takeIf { it.isNotEmpty() }?.let { " $it" } else null).orEmpty()) } }
        val key = "${p.passes}|${p.band?.name}|${run != null}|${p.found.size}|${p.wide.size}|${p.history(a).entries().size}"; if (key != listKey) { listKey = key; results() }
    }
    private fun results() {
        list.removeAllViews(); log.removeAllViews(); val p = PanoSearch; val b = p.band
        if (b != null && p.passes > 0) { val c = ui.card(list, if (b.channels.isEmpty()) "Emisii late găsite" else "Canale ocupate")
            if (b.channels.isEmpty()) { if (p.wide.isEmpty()) ui.put(c, ui.text("Nicio emisie mai lată de 300 kHz peste zgomot.", 14f), 4)
                p.wide.forEach { w -> ui.put(c, ui.text("${PanoScan.mhz(w.low, 1)}–${PanoScan.mhz(w.high, 1)} MHz • ${PanoScan.mhz(w.high - w.low, 1)} MHz lățime • ${w.db.toInt()} dB peste zgomot", 14f).apply { minHeight = ui.dp(40); isClickable = true; setOnClickListener { touch((w.low + w.high) / 2) } }, 2) } }
            else { if (p.found.isEmpty()) ui.put(c, ui.text("Niciun canal cu formă de semnal digital.", 14f).apply { tag = "pano:none" }, 4)
                ui.rows(c, p.found.map { f -> ui.chip("${f.channel.name} • ${PanoScan.mhz(f.channel.center)} MHz\n+${f.db.toInt()} dB") { touch(f.channel.center) }.apply { tag = "pano:ch:${f.channel.name}" } }, 2, 4)
                ui.put(c, ui.text("Recunoscute după lățime și margini. Un semnal foarte puternic din apropiere poate crea canale false.", 12f), 2) } }
        val h = p.history(a).entries(); if (h.isEmpty()) return; val c = ui.card(log, "DAB, auzite până acum"); val f = SimpleDateFormat("dd.MM HH:mm", Locale.ROOT)
        h.forEach { e -> ui.put(c, ui.text("${e.name} • cel mai bun +${e.best.toInt()} dB • prima dată ${f.format(Date(e.first))} • ultima ${f.format(Date(e.last))}", 14f), 3) }
        ui.put(c, ui.text("Notificarea vine după două treceri la rând, cel mult o dată la 6 ore pentru același bloc.", 12f), 2); ui.put(c, ui.button("Șterge istoricul DAB", ButtonKind.NORMAL) { p.forget(a); listKey = "" }.apply { tag = "pano:forget" }, 0)
    }
}
