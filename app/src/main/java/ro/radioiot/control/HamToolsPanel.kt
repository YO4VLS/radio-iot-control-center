package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/** Contact log with ADIF exchange, locators and RF calculators. Works offline; nothing is uploaded. */
class HamToolsPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit = { _, _ -> }, private val go: (String) -> Unit = {}) {
    companion object { const val ADIF_IN = 7961; const val ADIF_OUT = 7962; /** Set by the home card, to open the page at the nearest repeaters. */ var near = false; var portable = false }
    private val ui = PanelUi(a)
    private val prefs = a.getSharedPreferences(AppTheme.PREFS, Activity.MODE_PRIVATE)
    private val store = QsoStore(File(a.filesDir, "qso/log.adi"))
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private var log = emptyList<Qso>()
    private var ready = false
    private var query = ""
    private lateinit var list: LinearLayout
    private lateinit var count: TextView
    private lateinit var worked: TextView
    private val utc = object : Runnable { override fun run() { if (closed) return; clock?.text = "UTC " + format("dd.MM.yyyy HH:mm:ss"); heard(); follow?.invoke(); main.postDelayed(this, 1000) } }
    private var clock: TextView? = null
    private fun format(p: String, at: Date = Date()) = SimpleDateFormat(p, Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(at)
    private fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()

    private var repeaterMap: AprsMapView? = null; private var locator: StationLocator? = null
    fun close() { closed = true; locator?.stop(); repeaterMap?.close(); repeaterMap = null; main.removeCallbacksAndMessages(null); io.shutdown() }

    private fun field(value: String = "", number: Boolean = false, changed: ((String) -> Unit)? = null) = EditText(a).apply {
        setSingleLine(true); setText(value)
        if (number) inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
        if (changed != null) addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(s: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun afterTextChanged(s: Editable?) = changed(s?.toString().orEmpty())
        })
    }
    private fun EditText.number() = text.toString().trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() } ?: error("Completează toate valorile numerice")
    private fun pair(p: LinearLayout, a1: String, v1: View, a2: String, v2: View) {
        val row = LinearLayout(a)
        listOf(a1 to v1, a2 to v2).forEach { (n, v) ->
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            ui.labeled(box, n, v); row.addView(box, LinearLayout.LayoutParams(0, -2, 1f))
        }
        ui.put(p, row, 0)
    }

    fun render() {
        ui.put(root, ui.text("Unelte radioamator", 26f, true), 4)
        clock = ui.text("", 15f).also { ui.put(root, it, 12) }; utc.run()
        nearby(); portableList(); qsoForm(); qsoList(); locators(); repeaters(); plan(); tones(); calculators()
        io.execute {
            val result = runCatching { store.load() }
            main.post { if (!closed) result.onSuccess { log = it; ready = true; refresh() }.onFailure { count.text = "Jurnalul QSO nu poate fi citit: ${it.message}. Nu se salvează nimic peste el." } }
        }
    }

    private var follow: (() -> Unit)? = null
    private fun nearby() {
        if (near) { near = false; prefs.edit().putBoolean("fold:ham:near", true).apply() }
        val c = ui.foldCard(root, "Repetoare aproape de tine", "ham:near", open = true); val state = ui.text("Se citește lista…", 13f).apply { tag = "ham:near:state" }; val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "ham:near:list" }; ui.put(c, state, 4); ui.put(c, out, 0)
        var all: List<Repeater>? = null; var seen: Any? = this
        follow = { val at = OwnPlace.position(a); val l = all; if (l != null && at != seen) { seen = at; out.removeAllViews(); val today = format("yyyy-MM-dd")
            val near = at?.let { Repeater.near(l, it, 5) }.orEmpty()
            state.text = if (at == null) "Permite poziția sau completează „Locatorul meu” ca să le vezi pe cele apropiate." else if (near.isEmpty()) Repeater.NONE else if (OwnPlace.following(a)) "Lista se schimbă pe măsură ce te deplasezi. Atinge un repetor pentru ascultare și hartă." else "Față de locatorul ${Station.locator(a)}. Atinge un repetor pentru ascultare și hartă."
            near.forEach { r -> ui.put(out, ui.button(r.nearLine(at, today), ButtonKind.NORMAL) { showRepeater(r, at) }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL }, 4) } } }
        io.execute { val r = runCatching { Repeater.load(a) }; main.post { if (!closed) r.onSuccess { all = it; follow?.invoke() }.onFailure { state.text = "Lista nu poate fi citită: ${it.message}" } } }
    }
    /** Repeaters that the terrain lets through from here, also distant ones on mountains. */
    private fun portableList() {
        val start = portable; if (start) { portable = false; prefs.edit().putBoolean("fold:ham:portable", true).apply() }
        val c = ui.foldCard(root, "Repetoare din portabil", "ham:portable", open = false); val state = ui.text("", 13f).apply { tag = "ham:portable:state" }; val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "ham:portable:list" }
        var kit = Portable.Kit.entries[prefs.getInt("portableKit", 0).coerceIn(0, 2)]; var all: List<Repeater> = emptyList(); var ground: List<Portable.Ground>? = null; var at: Pair<Double, Double>? = null; var full = false; var working = false
        fun draw() { val g = ground ?: return; val from = at ?: return; out.removeAllViews(); val l = Portable.find(all, from, g, kit); val today = format("yyyy-MM-dd"); val good = l.count { it.good }
            state.text = (if (l.isEmpty()) "Niciun repetor cu șanse de aici. Încearcă dintr-un loc mai înalt." else "$good cu șanse bune, ${l.size - good} posibile. Primele sunt cele de pe înălțimi.") + " Calculat pentru ${kit.detail}. Este o estimare: clădirile, pădurea și starea repetorului nu sunt știute."
            (if (full) l else l.take(15)).forEach { f -> ui.put(out, ui.button(f.r.nearLine(from, today) + "\n" + f.words(), ButtonKind.NORMAL) { showRepeater(f.r, from) }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL }, 4) }
            if (!full && l.size > 15) ui.put(out, ui.button("Arată toate cele ${l.size}", ButtonKind.NORMAL) { full = true; draw() }.apply { tag = "ham:portable:all" }, 0) }
        fun search() { val from = OwnPlace.position(a); if (working) return; if (from == null) { state.text = "Permite poziția sau completează „Locatorul meu”."; return }; working = true; full = false; out.removeAllViews(); state.text = "Citesc lista…"
            Thread { val r = runCatching { all = Repeater.load(a); TerrainStore(a).around(from, Portable.sites(all, from), { closed }) { i, n -> main.post { if (!closed) state.text = "Verific relieful: locul $i din $n" } } }
                main.post { if (!closed) { working = false; r.onSuccess { ground = it; at = from; if (it.isEmpty()) state.text = Repeater.NONE else draw() }.onFailure { state.text = "Relieful nu a putut fi citit: ${it.message}. Verifică internetul și încearcă din nou." } } } }.start() }
        ui.put(c, ui.text("Caut până la 200 km, după relieful dintre tine și repetor. Prima căutare descarcă câțiva MB.", 13f), 6)
        val chips = Portable.Kit.entries.map { k -> k to ui.chip(k.title) {}.apply { tag = "ham:portable:${k.name}" } }; chips.forEach { (k, b) -> ui.mark(b, k == kit); b.setOnClickListener { kit = k; prefs.edit().putInt("portableKit", k.ordinal).apply(); chips.forEach { (x, y) -> ui.mark(y, x == k) }; draw() } }
        ui.rows(c, chips.map { it.second }, 3, 4); ui.put(c, ui.button("Caută repetoare de aici", ButtonKind.PRIMARY) { search() }.apply { tag = "ham:portable:find" }, 6); ui.put(c, state, 4); ui.put(c, out, 0)
        if (start) { search(); c.post { (c.parent as? android.view.View)?.let { p -> p.requestRectangleOnScreen(android.graphics.Rect(0, 0, p.width, p.height), true) } } }
    }
    private fun showRepeater(r: Repeater, from: Pair<Double, Double>?) { val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; lateinit var d: AlertDialog
        fun act(name: String, t: String, main: Boolean = false, f: () -> Unit) = ui.button(name, if (main) ButtonKind.PRIMARY else ButtonKind.NORMAL) { d.dismiss(); f() }.apply { tag = t }
        val m = if (r.kind == Repeater.Kind.BEACON) RxMode.USB else RxMode.NFM; val hear = r.listen in SdrTuning.MIN_HZ..SdrTuning.MAX_HZ; val id = r.mine.ifBlank { r.id }
        ui.put(box, ui.text(r.details(from, format("yyyy-MM-dd")), 14.5f).apply { tag = "ham:rep:details"; setTextIsSelectable(true) }, 10)
        ui.rows(box, listOfNotNull(if (hear) act("Ascultă în SDR", "ham:rep:listen", true) { listen(r.listen, m) } else null, if (hear) act("Salvează în SDR", "ham:rep:keep") { remember(r.title, r.listen, m) } else null,
            act("Corectează", "ham:rep:fix") { RadioMapPanel.start = id to true; go("Hartă radio") }, act("Pe hartă, cu direcția", "ham:rep:onmap") { RadioMapPanel.start = id to false; go("Hartă radio") }), 2, 4)
        d = AlertDialog.Builder(a).setTitle(r.title).setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).create(); d.show()
    }

    private fun qsoForm() {
        val c = ui.card(root, "QSO nou")
        val aprsCall = a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE).getString("call", "").orEmpty().substringBefore('-')
        val own = field(prefs.getString("hamCall", aprsCall).orEmpty()) { Station.setCall(a, it) }
        worked = ui.text("", 13f)
        val call = field { showWorked(it) }.apply { tag = "qso:call"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        val sdr = SdrPlayback.snapshot
        val freq = field(if (sdr.active) SdrTuning.mhz(SdrPlayback.tuned) else prefs.getString("hamFreq", "145.500").orEmpty(), true).apply { tag = "qso:freq" }
        val names = Adif.modes.keys.toList()
        val mode = Spinner(a).apply { adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, names); setSelection(names.indexOf(prefs.getString("hamMode", "FM")).coerceAtLeast(0)) }
        val sent = field("59"); val received = field("59"); val loc = field(); val name = field(); val comment = field()
        pair(c, "Indicativ corespondent", call, "Indicativul meu", own); ui.put(c, worked, 2)
        pair(c, "Frecvență (MHz)", freq, "Mod", mode)
        pair(c, "RST trimis", sent, "RST primit", received)
        pair(c, "Locator corespondent", loc, "Nume", name)
        ui.labeled(c, "Comentariu", comment)
        ui.put(c, ui.button("Salvează QSO (ora UTC curentă)", ButtonKind.PRIMARY) {
            if (!ready) { toast("Jurnalul QSO nu este încă disponibil"); return@button }
            val now = Date()
            val q = try {
                Adif.create(call.text.toString(), freq.text.toString(), names[mode.selectedItemPosition], sent.text.toString(), received.text.toString(), format("yyyyMMdd", now), format("HHmmss", now),
                    loc.text.toString(), name.text.toString(), comment.text.toString(), own.text.toString(), prefs.getString("hamLocator", "").orEmpty())
            } catch (e: IllegalArgumentException) { toast(e.message ?: "Date invalide"); return@button }
            prefs.edit().putString("hamFreq", freq.text.toString()).putString("hamMode", names[mode.selectedItemPosition]).apply()
            update(QsoStore.merge(log, listOf(q)), if (log.any { it.key == q.key }) "QSO identic deja salvat" else "QSO salvat: ${q.call}")
            listOf(call, loc, name, comment).forEach { it.setText("") }
        }.apply { tag = "qso:save" }, 4)
        ui.put(c, ui.text("Jurnalul rămâne numai pe telefon. Exportă periodic ADIF: dezinstalarea aplicației îl șterge.", 12f), 0)
    }

    private fun showWorked(text: String) {
        val c = text.trim().uppercase(Locale.ROOT)
        val before = if (c.length < 3) emptyList() else log.filter { it.call == c }
        worked.text = if (before.isEmpty()) "" else "Lucrat anterior: ${before.size} QSO • ultimul ${line(before.first())}"
    }
    private fun line(q: Qso) = "${date(q)} • ${q["BAND"]} • ${q.modeName}"
    private fun date(q: Qso): String { val d = q["QSO_DATE"]; val t = q["TIME_ON"]; return "${d.substring(6)}.${d.substring(4, 6)}.${d.take(4)} ${t.take(2)}:${t.substring(2, 4)}" }

    private fun qsoList() {
        val c = ui.card(root, "Jurnal QSO")
        count = ui.text("Se citește…", 13f); ui.put(c, count, 4)
        ui.labeled(c, "Caută indicativ, nume sau locator", field { query = it; refresh() })
        list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(c, list, 6)
        ui.rows(c, listOf(
            ui.button("Exportă ADIF") {
                if (log.isEmpty()) toast("Jurnalul este gol") else a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream")
                    .putExtra(Intent.EXTRA_TITLE, "qso-${format("yyyyMMdd-HHmm")}.adi"), ADIF_OUT)
            },
            ui.button("Importă ADIF") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), ADIF_IN) }), 2)
    }
    private fun refresh() {
        val q = query.trim()
        val shown = log.filter { e -> q.isEmpty() || listOf("CALL", "NAME", "GRIDSQUARE").any { e[it].contains(q, true) } }
        count.text = "${log.size} QSO • ${log.distinctBy { it.call }.size} indicative" + if (q.isEmpty()) "" else " • ${shown.size} găsite"
        list.removeAllViews()
        shown.take(50).forEach { e ->
            val row = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(12), ui.dp(9), ui.dp(12), ui.dp(9)); background = ui.ripple(ui.surface2, 14); isClickable = true; isFocusable = true; setOnClickListener { details(e) } }
            row.addView(ui.text(e.call + e["NAME"].let { if (it.isBlank()) "" else " • $it" }, 15f, true)); row.addView(ui.text(line(e), 13f)); ui.put(list, row, 6)
        }
        if (shown.size > 50) ui.put(list, ui.text("Sunt afișate cele mai recente 50. Folosește căutarea pentru restul.", 12f))
    }
    private fun details(q: Qso) {
        val own = prefs.getString("hamLocator", "").orEmpty()
        val text = q.fields.entries.joinToString("\n") { "${it.key}: ${it.value}" } + if (HamMath.validLocator(own) && HamMath.validLocator(q["GRIDSQUARE"])) "\n\n" + path(own, q["GRIDSQUARE"]) else ""
        AlertDialog.Builder(a).setTitle(q.call).setMessage(text).setNegativeButton("Închide", null).setPositiveButton("Editează") { _, _ -> edit(q) }.setNeutralButton("Șterge") { _, _ ->
            AlertDialog.Builder(a).setTitle("Ștergi QSO cu ${q.call}?").setMessage(line(q)).setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> update(log.filter { it !== q }, "QSO șters") }.show()
        }.show()
    }
    private fun edit(q: Qso) {
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }
        val known = QsoEdit.modeLabel(q); val names = (if (known == null) listOf("${q.modeName.ifBlank { "Fără mod" }} (neschimbat)") else emptyList()) + Adif.modes.keys
        val call = field(q.call).apply { tag = "qso:edit:call"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }; val freq = field(q["FREQ"], true)
        val mode = Spinner(a).apply { adapter = ArrayAdapter(a, android.R.layout.simple_spinner_dropdown_item, names); setSelection(if (known == null) 0 else names.indexOf(known)) }
        val date = field(QsoEdit.date(q)); val time = field(QsoEdit.time(q)); val sent = field(q["RST_SENT"]); val received = field(q["RST_RCVD"]); val loc = field(q["GRIDSQUARE"]); val name = field(q["NAME"]); val comment = field(q["COMMENT"])
        ui.labeled(box, "Indicativ corespondent", call); pair(box, "Data (zz.ll.aaaa)", date, "Ora UTC (oo:mm)", time); pair(box, "Frecvență (MHz)", freq, "Mod", mode)
        pair(box, "RST trimis", sent, "RST primit", received); pair(box, "Locator", loc, "Nume", name); ui.labeled(box, "Comentariu", comment)
        val d = AlertDialog.Builder(a).setTitle("Editează QSO").setView(android.widget.ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Salvează", null).create(); d.show()
        // Stays open after a validation error, so nothing typed is lost.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val pick = names[mode.selectedItemPosition].takeIf { it in Adif.modes }
            val next = try { QsoEdit.replace(log, q, QsoEdit.apply(q, call.text.toString(), date.text.toString(), time.text.toString(), freq.text.toString(), pick, sent.text.toString(), received.text.toString(), loc.text.toString(), name.text.toString(), comment.text.toString())) }
                catch (e: IllegalArgumentException) { toast(e.message ?: "Date invalide"); return@setOnClickListener }
            update(next, "QSO modificat"); d.dismiss()
        }
    }
    private fun update(next: List<Qso>, message: String) {
        val before = log; log = next; refresh(); val version = appVersion(a)
        io.execute {
            val r = runCatching { store.save(next, version) }
            main.post { if (!closed) { r.onSuccess { toast(message) }.onFailure { log = before; refresh(); toast("Nesalvat: ${it.message}") } } }
        }
    }

    fun fileResult(request: Int, result: Int, data: Intent?) {
        val uri: Uri = data?.data ?: return
        if (result != Activity.RESULT_OK) return
        if (request == ADIF_OUT) {
            val content = log; val version = appVersion(a)
            io.execute {
                val r = runCatching { a.contentResolver.openOutputStream(uri, "wt")?.use { it.write(Adif.write(content, version, true).toByteArray(Charsets.US_ASCII)) } ?: error("Fișier indisponibil") }
                main.post { if (!closed) toast(r.fold({ "Exportate ${content.size} QSO" }, { "Export eșuat: ${it.message}" })) }
            }
        } else io.execute {
            val r = runCatching {
                val bytes = a.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val b = ByteArray(65536)
                    while (true) { val n = input.read(b); if (n < 0) break; out.write(b, 0, n); require(out.size() <= 20_000_000) { "Fișier prea mare (maximum 20 MB)" } }
                    out.toByteArray()
                } ?: error("Fișier indisponibil")
                Adif.parse(String(bytes, Charsets.UTF_8))
            }
            main.post {
                if (closed) return@post
                r.onFailure { toast("Import eșuat: ${it.message}") }.onSuccess { parsed ->
                    val merged = QsoStore.merge(log, parsed.contacts); val added = merged.size - log.size
                    AlertDialog.Builder(a).setTitle("Import ADIF").setMessage("${parsed.contacts.size} QSO citite\n$added noi\n${parsed.contacts.size - added} deja existente\n${parsed.skipped} incomplete, ignorate")
                        .setNegativeButton("Renunță", null).apply { if (added > 0 && ready) setPositiveButton("Adaugă $added") { _, _ -> update(merged, "$added QSO importate") } }.show()
                }
            }
        }
    }

    private fun path(from: String, to: String): String {
        val (x, y) = HamMath.center(from); val (u, v) = HamMath.center(to); val km = AprsProtocol.distance(x, y, u, v)
        val deg = AprsGeo.bearing(x, y, u, v)
        return if (km < .05) "Același careu" else String.format(Locale.US, "%.0f km • azimut %.0f° %s • retur %.0f°", km, deg, AprsGeo.compass(deg), AprsGeo.bearing(u, v, x, y))
    }

    private fun locators() {
        val c = ui.card(root, "Locator, distanță și azimut")
        val own = field(prefs.getString("hamLocator", "").orEmpty()) { OwnPlace.typed(a, it); refill?.invoke() }.apply { tag = "ham:own" }
        val other = field(); val out = ui.text("", 15f, true)
        pair(c, "Locatorul meu", own, "Locator corespondent", other)
        ui.put(c, ui.button("Calculează distanța și azimutul") { out.text = runCatching { path(own.text.toString(), other.text.toString()) }.getOrElse { it.message ?: "Locator invalid" } })
        val lat = field(number = true); val lon = field(number = true); pair(c, "Latitudine", lat, "Longitudine", lon)
        ui.rows(c, listOf(
            ui.button("Coordonate → locator") { out.text = runCatching { HamMath.locator(lat.number(), lon.number(), 4) }.getOrElse { it.message ?: "Valori invalide" } },
            ui.button("Locatorul meu din GPS") {
                val fix = AprsTrackerState.freshFix() ?: runCatching {
                    val m = a.getSystemService(android.location.LocationManager::class.java)
                    m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) }.maxByOrNull { it.time }
                }.getOrNull()
                if (fix == null) toast("Nicio poziție disponibilă. Permite locația sau pornește GPS din APRS.") else {
                    own.setText(HamMath.locator(fix.latitude, fix.longitude)); out.text = "Ultima poziție cunoscută: " + AprsGeo.age(fix.time, System.currentTimeMillis())
                }
            }), 2)
        ui.put(c, out, 4)
        ui.put(c, ui.text("Distanța se calculează între centrele careurilor, pe calea scurtă.", 12f), 0)
    }

    private fun calculators() {
        val c = ui.foldCard(root, "Putere și SWR", "ham:power")
        fun calc(p: LinearLayout, label: String, run: () -> String) { val out = ui.text("", 14f, true); ui.put(p, ui.button(label) { out.text = runCatching(run).getOrElse { it.message ?: "Valori invalide" } }, 4); ui.put(p, out, 10) }
        val w = field("5", true); val dbm = field("37", true); pair(c, "Putere (W)", w, "Nivel (dBm)", dbm)
        calc(c, "W → dBm") { String.format(Locale.US, "%.2f dBm", HamMath.wattsToDbm(w.number())) }
        calc(c, "dBm → W") { val x = HamMath.dbmToWatts(dbm.number()); if (x < .001) String.format(Locale.US, "%.4g µW", x * 1e6) else if (x < 1) String.format(Locale.US, "%.2f mW", x * 1000) else String.format(Locale.US, "%.2f W", x) }
        val swr = field("1.5", true); ui.labeled(c, "SWR", swr)
        calc(c, "Calculează SWR") { val r = HamMath.swr(swr.number()); String.format(Locale.US, "Return loss %.1f dB • reflectat %.1f%% • pierdere prin dezadaptare %.2f dB", r.returnLoss, r.reflectedPercent, r.mismatchLoss) }

        antennas(); designs(); radiated(); conversions()

        val link = ui.foldCard(root, "Buget de legătură", "ham:link")
        val lf = field("145.500", true); val km = field("25", true); pair(link, "Frecvență (MHz)", lf, "Distanță (km)", km)
        val p = field("37", true); val g = field("4", true); pair(link, "Putere TX (dBm)", p, "Câștiguri minus pierderi (dB)", g)
        val h1 = field("10", true); val h2 = field("10", true); pair(link, "Înălțime antenă 1 (m)", h1, "Înălțime antenă 2 (m)", h2)
        calc(link, "Calculează legătura") {
            val loss = HamMath.pathLoss(km.number(), lf.number()); val hz = HamMath.horizon(h1.number(), h2.number())
            String.format(Locale.US, "Pierdere în spațiu liber %.1f dB\nNivel recepționat ideal %.1f dBm\nRaza zonei Fresnel 1 la mijloc %.1f m\nOrizont radio %.0f km", loss, p.number() + g.number() - loss, HamMath.fresnel(km.number(), lf.number()), hz) +
                if (km.number() > hz) "\nDistanța depășește orizontul radio: nivelul real va fi mult mai mic." else ""
        }
        ui.put(link, ui.text("Calcul ideal, fără relief, clădiri sau zgomot.", 12f), 0)
    }

    private fun watch(l: List<EditText>, f: () -> Unit) = l.forEach { it.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun afterTextChanged(s: Editable?) = f() }) }
    private fun designs() {
        val c = ui.foldCard(root, "Yagi, J-pole, parabolică și altele", "ham:design"); val form = PanelForm(a, ui); val out = ui.text("", 15f, true).apply { tag = "ham:des:out"; setTextIsSelectable(true) }; val types = HamDesign.Type.entries; var type = types.getOrElse(prefs.getInt("desType", 0)) { types[0] }; var n = prefs.getInt("desYagi", 2).coerceIn(0, HamDesign.yagis.size - 1)
        val f = field(prefs.getString("desFreq", "145.000").orEmpty(), true).apply { tag = "ham:des:freq" }; val v = field("", true).apply { tag = "ham:des:second" }; val label = ui.text("", 12f); val second = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; val yagi = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun show() { out.text = runCatching { val m = f.number(); require(m in .1..300_000.0) { "Frecvență greșită" }; HamDesign.answer(type, m, if (type.second == null) 0.0 else v.number(), HamDesign.yagis[n].elements) }.getOrElse { it.message ?: "Valori invalide" } }
        fun choose(t: HamDesign.Type) { type = t; second.visibility = if (t.second == null) View.GONE else View.VISIBLE; yagi.visibility = if (t == HamDesign.Type.YAGI) View.VISIBLE else View.GONE; label.text = t.second.orEmpty(); v.setText(prefs.getString("des:${t.name}", t.start)); show() }
        ui.labeled(c, "Tipul antenei", form.spinner(types.map { it.title }, type.ordinal) { prefs.edit().putInt("desType", it).apply(); choose(types[it]) }.apply { tag = "ham:des:type" }); ui.labeled(c, "Frecvență (MHz)", f)
        ui.labeled(yagi, "Câte elemente", form.spinner(HamDesign.yagis.map { "${it.elements} elemente, ${HamDesign.num(it.dbi, 1)} dBi" }, n) { n = it; prefs.edit().putInt("desYagi", it).apply(); show() }.apply { tag = "ham:des:elements" }); ui.put(c, yagi, 0); ui.put(second, label, 0); ui.put(second, v, 8); ui.put(c, second, 0); ui.put(c, out, 8)
        ui.put(c, ui.text("Dimensiunile Yagi, J-pole, Slim Jim și elicoidală vin din simulare NEC2, în spațiu liber. Sunt puncte de pornire: verifică întâi cu un analizor, la putere mică.", 12f), 0)
        watch(listOf(f, v)) { prefs.edit().putString("desFreq", f.text.toString()).putString("des:${type.name}", v.text.toString()).apply(); show() }; choose(type)
    }
    private fun radiated() {
        val c = ui.foldCard(root, "Pierderi în cablu, ERP și EIRP", "ham:eirp"); val form = PanelForm(a, ui); val out = ui.text("", 15f, true).apply { tag = "ham:eirp:out"; setTextIsSelectable(true) }; val cables = HamDesign.cables; var k = prefs.getInt("eirpCable", 4).coerceIn(0, cables.size)
        val names = listOf("w" to "5", "f" to "145", "g" to "6", "m" to "15", "s" to "1.2", "o" to "0.5"); val (w, f, g, m, s) = names.take(5).map { (n, d) -> field(prefs.getString("eirp:$n", d).orEmpty(), true).apply { tag = "ham:eirp:$n" } }; val o = field(prefs.getString("eirp:o", "0.5").orEmpty(), true)
        fun show() { out.text = runCatching { val mhz = f.number(); require(mhz in .1..6000.0) { "Frecvență între 0,1 și 6000 MHz" }; HamDesign.radiated(w.number(), g.number(), cables.getOrNull(k), m.number(), mhz, s.number(), o.number()) + cables.getOrNull(k)?.let { "\n${it.name}: ${HamDesign.num(it.loss(mhz), 1)} dB la 100 m" }.orEmpty() }.getOrElse { it.message ?: "Valori invalide" } }
        form.pair(c, "Puterea stației (W)", w, "Frecvență (MHz)", f); form.pair(c, "Câștig antenă (dBi)", g, "Lungime cablu (m)", m); ui.labeled(c, "Cablul", form.spinner(cables.map { it.name } + "Fără cablu", k) { k = it; prefs.edit().putInt("eirpCable", it).apply(); show() }.apply { tag = "ham:eirp:cable" }); form.pair(c, "SWR la antenă", s, "Mufe și filtre (dB)", o); ui.put(c, out, 8)
        ui.put(c, ui.text("Pierderile sunt calculate după fișele producătorilor, la 20 °C, cu o abatere de câteva procente; la frecvențe mici abaterea este mai mare. Cablul vechi sau umed pierde mai mult. ERP compară cu un dipol, EIRP cu o antenă ideală.", 12f), 4)
        val h = field("40", true).apply { tag = "ham:beam:h" }; val v = field("45", true); val gain = ui.text("", 15f, true).apply { tag = "ham:beam:out" }; fun beam() { gain.text = runCatching { "Câștig: cel mult ${HamDesign.num(HamDesign.directivity(h.number(), v.number()), 1)} dBi" }.getOrElse { it.message ?: "Valori invalide" } }
        ui.put(c, ui.text("Câștigul, din lățimea lobului", 16f, true), 4); form.pair(c, "Orizontal (°)", h, "Vertical (°)", v); ui.put(c, gain, 4); ui.put(c, ui.text("Este o limită estimată, fără pierderi și lobi secundari.", 12f), 0)
        watch(listOf(w, f, g, m, s, o)) { prefs.edit().apply { listOf(w, f, g, m, s, o).forEachIndexed { i, e -> putString("eirp:${names[i].first}", e.text.toString()) } }.apply(); show() }; watch(listOf(h, v)) { beam() }; show(); beam()
    }
    /** Everything is recomputed while typing or choosing. */
    private fun antennas() {
        val c = ui.foldCard(root, "Lungimi de antenă", "ham:antenna"); val form = PanelForm(a, ui); val out = ui.text("", 15f, true).apply { tag = "ham:ant:out"; setTextIsSelectable(true) }; val about = ui.text("", 13f); val own = field("0.95", true).apply { tag = "ham:ant:factor" }; val ownBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val types = HamAntenna.Type.entries; val wires = HamAntenna.wires; var type = types.getOrElse(prefs.getInt("antType", 0)) { types[0] }; var wire = prefs.getInt("antWire", 0).coerceIn(0, wires.size); lateinit var f: EditText
        fun show() { out.text = runCatching { HamAntenna.answer(type, f.number(), if (wire < wires.size) wires[wire].factor else own.number()) }.getOrElse { it.message ?: "Valori invalide" }; ownBox.visibility = if (wire < wires.size) View.GONE else View.VISIBLE
            about.text = if (wire < wires.size) "Factor de scurtare folosit: ${String.format(Locale.US, "%.2f", wires[wire].factor).replace('.', ',')}. ${wires[wire].note}" else "Factorul scris de tine, între 0,3 și 1." }
        f = field(prefs.getString("antFreq", "145.500").orEmpty(), true) { prefs.edit().putString("antFreq", it).apply(); show() }.apply { tag = "ham:ant:freq" }
        own.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun afterTextChanged(s: Editable?) = show() })
        ui.labeled(c, "Tipul antenei", form.spinner(types.map { it.title }, type.ordinal) { type = types[it]; prefs.edit().putInt("antType", it).apply(); show() }.apply { tag = "ham:ant:type" }); ui.labeled(c, "Frecvență (MHz)", f)
        ui.labeled(c, "Din ce este făcută", form.spinner(wires.map { it.name } + "Scriu eu factorul", wire) { wire = it; prefs.edit().putInt("antWire", it).apply(); show() }.apply { tag = "ham:ant:wire" }, "Metalul aproape că nu schimbă lungimea: cuprul, oțelul și aluminiul ies la fel. Izolația o scurtează cu câteva procente. Oțelul are însă pierderi mai mari.")
        ui.labeled(ownBox, "Factor de scurtare", own); ui.put(c, ownBox, 0); ui.put(c, out, 8); ui.put(c, about, 6)
        ui.put(c, ui.text("Sunt valori de pornire. Taie mai lung și ajustează cu un analizor: solul, clădirile și grosimea conductorului schimbă rezultatul.", 12f), 0); show()
    }
    private fun conversions() {
        val c = ui.foldCard(root, "Conversii", "ham:convert"); val form = PanelForm(a, ui); val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; tag = "ham:conv:out" }; val note = ui.text("", 12f); val look = ScanViews(a, ui); val units = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        var g = HamUnits.groups[0]; var from = g.from; lateinit var v: EditText
        fun show() { out.removeAllViews(); note.text = g.note; runCatching { HamUnits.convert(g, from, v.number()) }.onSuccess { l -> l.forEach { (n, x) -> look.fact(out, n, x) } }.onFailure { ui.put(out, ui.text(it.message ?: "Valoare invalidă", 14f), 0) } }
        v = field("37", true) { show() }.apply { tag = "ham:conv:value" }
        fun choose(i: Int) { g = HamUnits.groups[i]; from = g.from; units.removeAllViews(); ui.labeled(units, "Unitatea în care scriu", form.spinner(g.units.map { it.name }, from) { from = it; show() }.apply { tag = "ham:conv:unit" }); v.setText(HamUnits.number(g.start)) }
        ui.labeled(c, "Ce convertesc", form.spinner(HamUnits.groups.map { it.name }, 0) { choose(it) }.apply { tag = "ham:conv:group" }); ui.labeled(c, "Valoare", v); ui.put(c, units, 0); ui.put(c, out, 6); ui.put(c, note, 0); choose(0)
    }

    private fun open(url: String) { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { toast("Browser absent") } }
    private fun remember(name: String, hz: Long, mode: RxMode) { prefs.edit().putString("sdrMemories", SdrMemory.format(SdrMemory.add(SdrMemory.parse(prefs.getString("sdrMemories", "").orEmpty()), SdrMemory(name, hz, mode)))).apply(); toast("Salvat în memoriile SDR: $name") }

    private fun repeaters() {
        val c = ui.foldCard(root, "Repetoare și radiobalize din România", "ham:repeaters")
        ui.put(c, ui.text("Lista oficială ANCOM din ${Repeater.DATED}. Data autorizației poate fi veche, deci și cele expirate apar. Localitatea este calculată din poziția aproximativă.", 13f), 4)
        val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; val total = ui.text("Se citește lista…", 13f).apply { tag = "ham:rep:count" }
        var all = emptyList<Repeater>(); var band: String? = null; var kind: Repeater.Kind? = null; var shown = 15
        fun from() = prefs.getString("hamLocator", "").orEmpty().takeIf { HamMath.validLocator(it) }?.let { HamMath.center(it) }
        val find = EditText(a).apply { setSingleLine(true); hint = "Agigea, YO3KRL sau 439,025"; tag = "ham:rep:find" }
        val old = CheckBox(a).apply { text = "Arată și autorizațiile expirate"; tag = "ham:rep:old"; minHeight = ui.dp(48); isChecked = prefs.getBoolean("repOld", true) }
        fun show(r: Repeater) = showRepeater(r, from())
        // The map is built on first use: it holds threads and a tile cache.
        var sites = emptyList<Repeater.Site>(); var onMap = false; var gps: Pair<Double, Double>? = null; val mapBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; tag = "ham:rep:map" }
        fun mark(l: List<Repeater>, today: String) { val m = repeaterMap ?: return; sites = Repeater.sites(l); val now = System.currentTimeMillis()
            m.setPoints(sites.map { s -> val good = s.all.filter { it.valid(today) }; AprsMapPoint(s.key, s.label, AprsPosition(s.lat, s.lon, '/', 'r'), if ((good.ifEmpty { s.all }).any { it.kind == Repeater.Kind.FM }) "RF" else "", if (good.isEmpty()) 0L else now) } +
                listOfNotNull((gps ?: from())?.let { AprsMapPoint("own", "Eu", AprsPosition(it.first, it.second, '/', '['), "", now, true) })) }
        fun pick(p: AprsMapPoint) { val s = sites.firstOrNull { it.key == p.key } ?: return; if (s.all.size == 1) show(s.all[0]) else { val today = format("yyyy-MM-dd")
            AlertDialog.Builder(a).setTitle("${s.all.size} stații în acest loc").setItems(s.all.map { it.line(null, today) }.toTypedArray()) { _, i -> show(s.all[i]) }.setNegativeButton("Închide", null).show() } }
        fun build() { val saved = a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE); val m = AprsMapView(a, { pick(it) }, saved.getBoolean("mapOnline", false), 400); repeaterMap = m
            val f = MapFrame(a, ui, m, "Portocaliu: FM • Verde: altele • Șters: expirat", "Harta repetoarelor", false, { saved.edit().putBoolean("mapOnline", true).apply() }) { b -> if (!StationLocator.allowed(a)) { if (!m.centerOwn()) toast("Completează „Locatorul meu” sau permite locația din pagina APRS.") } else { b.busy = true; locator?.stop()
                locator = StationLocator(a, { p, _ -> if (!closed) { b.busy = false; gps = p.latitude to p.longitude; refill?.invoke(); m.centerOwn() } }, { if (!closed) { b.busy = false; if (!m.centerOwn()) toast(it) } }).also { it.start() } } }
            mapBox.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp(420)).apply { bottomMargin = ui.dp(6) }); ui.put(mapBox, ui.text("Atinge un semn ca să vezi stația. Harta urmează filtrele de mai sus. Pozițiile sunt rotunjite la circa 1 km.", 12f), 4) }
        // Nodes of the RoLink table have no coordinates, so they stand after the official list.
        val nodeBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; val nodeState = ui.text("", 13f).apply { tag = "ham:rep:nodestate" }; val nodeFile = java.io.File(a.filesDir, "rolink-nodes.tsv"); var nodes = emptyList<RolinkNode>(); var allNodes = false
        fun dated() = java.text.SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(java.util.Date(nodeFile.lastModified()))
        fun showNode(n: RolinkNode) { val b = AlertDialog.Builder(a).setTitle(n.place).setMessage(n.details(dated())).setNegativeButton("Închide", null)
            if (n.hz in SdrTuning.MIN_HZ..SdrTuning.MAX_HZ) b.setPositiveButton("Ascultă în SDR") { _, _ -> listen(n.hz, RxMode.NFM) }.setNeutralButton("Salvează în SDR") { _, _ -> remember("RoLink ${n.place}", n.hz, RxMode.NFM) }
            b.show() }
        fun fillNodes() { nodeBox.removeAllViews(); val q = find.text.toString(); val l = RolinkTable.pick(nodes, q, band); val few = if (allNodes || q.isNotBlank()) l else l.take(3)
            nodeState.text = if (nodes.isEmpty()) "Tabelul rolink.network are frecvența, ecartul și tonul nodurilor. Se descarcă numai când apeși și rămâne pe telefon." else "${l.size} din ${nodes.size} noduri, tabel din ${dated()}"
            few.forEach { n -> ui.put(nodeBox, ui.button(n.line(), ButtonKind.NORMAL) { showNode(n) }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL }, 4) }
            if (l.size > few.size) ui.put(nodeBox, ui.button("Arată toate nodurile (${l.size})") { allNodes = true; fillNodes() }.apply { tag = "ham:rep:nodeall" }, 4) }
        fun getNodes() { nodeState.text = "Se descarcă tabelul RoLink…"; io.execute { val r = runCatching { val l = RolinkTable.parse(PanelForm.download(RolinkTable.URL, 500_000)); val t = java.io.File(nodeFile.path + ".tmp"); t.writeText(RolinkTable.write(l)); check(t.renameTo(nodeFile)) { "Tabelul nu poate fi salvat" }; l }
            main.post { if (!closed) r.onSuccess { nodes = it; fillNodes() }.onFailure { nodeState.text = "Tabelul nu a putut fi descărcat: ${it.message}" + if (nodes.isEmpty()) "" else ". Rămâne cel din ${dated()}." } } } }
        fun fill() {
            fillNodes(); if (all.isEmpty()) return
            val today = format("yyyy-MM-dd"); val here = from(); var l = Repeater.pick(all, find.text.toString(), band, kind, old.isChecked, today, here); var wide = false; out.removeAllViews()
            // What was typed is more precise than the filters left from before.
            if (l.isEmpty() && find.text.isNotBlank()) { l = Repeater.pick(all, find.text.toString(), null, null, true, today, here); wide = l.isNotEmpty() }
            total.text = (if (wide) "Fără filtre: " else "") + (if (l.size == 1) "O stație" else "${l.size} stații") + (if (here == null) ", după frecvență. Completează „Locatorul meu” mai sus ca să le vezi pe cele apropiate." else ", de la cea mai apropiată")
            if (onMap) { mark(l, today); return }
            l.take(shown).forEach { r -> ui.put(out, ui.button(r.line(here, today), ButtonKind.NORMAL) { show(r) }.apply { gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL }, 4) }
            if (l.size > shown) ui.put(out, ui.button("Arată mai multe (${l.size - shown})") { shown += 25; fill() }, 4)
        }
        val form = PanelForm(a, ui); val bands = listOf<String?>(null, "2 m", "70 cm"); val kinds = listOf<Repeater.Kind?>(null) + Repeater.Kind.entries
        form.pair(c, "Banda", form.spinner(listOf("Toate benzile", "2 m", "70 cm")) { band = bands[it]; shown = 15; fill() }.apply { tag = "ham:rep:band" }, "Tip", form.spinner(kinds.map { it?.title ?: "Toate" }) { kind = kinds[it]; shown = 15; fill() }.apply { tag = "ham:rep:kind" })
        ui.labeled(c, "Caută", find); find.addTextChangedListener(object : TextWatcher { override fun beforeTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun onTextChanged(s: CharSequence?, b: Int, x: Int, d: Int) {}; override fun afterTextChanged(s: Editable?) { shown = 15; fill() } })
        old.setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("repOld", v).apply(); fill() }; ui.put(c, old, 0); ui.put(c, total, 4)
        lateinit var views: List<Button>
        fun choose(map: Boolean) { onMap = map; ui.mark(views[0], !map); ui.mark(views[1], map); mapBox.visibility = if (map) View.VISIBLE else View.GONE; if (map && repeaterMap == null) build(); fill() }
        views = listOf(ui.chip("Listă", true) { choose(false) }.apply { tag = "ham:rep:aslist" }, ui.chip("Hartă") { choose(true) }.apply { tag = "ham:rep:asmap" }); ui.rows(c, views, 2, 6)
        ui.put(c, mapBox, 0); ui.put(c, out, 4); refill = { fill() }
        ui.put(c, ui.text("Noduri RoLink", 16f, true), 4); ui.put(c, nodeState, 4); ui.put(c, nodeBox, 0); ui.put(c, ui.button("Descarcă tabelul RoLink") { getNodes() }.apply { tag = "ham:rep:nodeget" }, 8)
        io.execute { val l = runCatching { RolinkTable.read(nodeFile.readText()) }.getOrDefault(emptyList()); main.post { if (!closed) { nodes = l; fillNodes() } } }
        ui.put(c, ui.text("Pentru toate locurile pe o singură hartă, cu filtre și direcția antenei, deschide „Hartă radio” din meniul Radio.", 13f), 4)
        ui.rows(c, listOf(ui.button("Noduri fixe RoLink") { OnlineRadioPanel.page = 1; go("RoLink Live") }.apply { tag = "ham:rep:rolink" }, ui.button("Hartă radio") { go("Hartă radio") }), 2)
        ui.put(c, ui.text("Localități: GeoNames, CC BY 4.0.", 12f), 4)
        ui.rows(c, listOf(ui.button("Pagina ANCOM") { open(Repeater.ANCOM) }, ui.button("radioamator.ro") { open(Repeater.RADIOAMATOR) }), 2)
        io.execute { val r = runCatching { Repeater.load(a) }; main.post { if (!closed) r.onSuccess { all = it; fill() }.onFailure { total.text = "Lista nu poate fi citită: ${it.message}" } } }
    }

    private fun plan() {
        val c = ui.foldCard(root, "Plan de benzi", "ham:plan"); val form = PanelForm(a, ui); val out = ui.text("", 14f).apply { tag = "ham:plan:list" }; val answer = ui.text("", 14f, true).apply { tag = "ham:plan:answer" }
        ui.put(c, ui.text("Ce se folosește în fiecare parte a benzii. Este recomandarea ${HamPlan.SOURCE}, nu legea: contează tabelul național și autorizația ta.", 13f), 4)
        val f = field("145.500", true).apply { tag = "ham:plan:freq" }; ui.labeled(c, "Frecvență (MHz)", f)
        ui.put(c, ui.button("Ce este aici?") { answer.text = PanelForm.mhz(f.text.toString())?.let { HamPlan.explain(it) } ?: "Scrie frecvența în MHz, de exemplu 145,500." }.apply { tag = "ham:plan:ask" }, 4); ui.put(c, answer, 6)
        val bands = HamPlan.bands
        fun mhz(k: Double) = String.format(Locale.ROOT, "%.4f", k / 1000).trimEnd('0').let { if (it.substringAfter('.').length < 3) it.padEnd(it.indexOf('.') + 4, '0') else it }.replace('.', ',')
        ui.labeled(c, "Banda", form.spinner(bands.map { it.name }, bands.indexOfFirst { it.name == "2 m" }) { i -> val b = bands[i]
            out.text = HamPlan.parts(b).joinToString("\n") { "${mhz(it.low)}–${mhz(it.high)}  ${it.use}" + HamPlan.width(it).let { w -> if (w.isEmpty()) "" else " ($w)" } } + "\n\nFrecvențe de întâlnire\n" + HamPlan.points(b).joinToString("\n") { "${mhz(it.khz)}  ${it.use}" }.ifEmpty { "Niciuna în plan." } }.apply { tag = "ham:plan:band" })
        ui.put(c, out, 0)
    }

    private var toneNow: TextView? = null; private var refill: (() -> Unit)? = null
    private fun heard() { val t = toneNow ?: return; val s = SdrPlayback.snapshot; val x = s.tone; val line = if (!s.active) "Ton recepționat: pornește SDR în modul NFM ca să fie recunoscut." else if (x == null) "Ton recepționat: niciunul acum." else "Ton recepționat: " + String.format(Locale.US, "%.1f", x).replace('.', ',') + " Hz"; if (t.text.toString() != line) t.text = line }
    private fun tones() {
        val c = ui.foldCard(root, "Tonuri CTCSS", "ham:ctcss"); toneNow = ui.text("", 15f, true).apply { tag = "ham:ctcss:now" }; ui.put(c, toneNow!!, 6)
        ui.put(c, ui.text("Tonul este un sunet foarte jos, trimis odată cu vocea. Repetorul se deschide numai dacă îl primește pe cel stabilit. În stație se pune la emisie („T-CTCSS” sau „Tone”).", 13f), 6)
        ui.put(c, ui.text(TxSignals.ctcss.chunked(5).joinToString("\n") { r -> r.joinToString("   ") { String.format(Locale.US, "%.1f", it).replace('.', ',').padStart(5) } }, 14f).apply { typeface = android.graphics.Typeface.MONOSPACE }, 6)
        ui.put(c, ui.text("Valori în Hz. Tonul auzit la ieșirea unui repetor poate fi diferit de cel cerut la intrare.", 12f), 0); heard()
    }
}
