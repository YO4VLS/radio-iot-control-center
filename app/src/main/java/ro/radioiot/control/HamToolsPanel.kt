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
class HamToolsPanel(private val a: Activity, private val root: LinearLayout) {
    companion object { const val ADIF_IN = 7961; const val ADIF_OUT = 7962 }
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
    private val utc = object : Runnable { override fun run() { if (closed) return; clock?.text = "UTC " + format("dd.MM.yyyy HH:mm:ss"); main.postDelayed(this, 1000) } }
    private var clock: TextView? = null
    private fun format(p: String, at: Date = Date()) = SimpleDateFormat(p, Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(at)
    private fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()

    fun close() { closed = true; main.removeCallbacksAndMessages(null); io.shutdown() }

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
        qsoForm(); qsoList(); locators(); calculators()
        io.execute {
            val result = runCatching { store.load() }
            main.post { if (!closed) result.onSuccess { log = it; ready = true; refresh() }.onFailure { count.text = "Jurnalul QSO nu poate fi citit: ${it.message}. Nu se salvează nimic peste el." } }
        }
    }

    private fun qsoForm() {
        val c = ui.card(root, "QSO nou")
        val aprsCall = a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE).getString("call", "").orEmpty().substringBefore('-')
        val own = field(prefs.getString("hamCall", aprsCall).orEmpty()) { prefs.edit().putString("hamCall", it).apply() }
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
        val own = field(prefs.getString("hamLocator", "").orEmpty()) { prefs.edit().putString("hamLocator", it.trim().uppercase(Locale.ROOT)).apply() }.apply { tag = "ham:own" }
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

        val ant = ui.foldCard(root, "Lungimi de antenă", "ham:antenna")
        val f = field("145.500", true); val k = field("0.95", true); pair(ant, "Frecvență (MHz)", f, "Factor de scurtare", k)
        calc(ant, "Calculează antena") {
            val l = HamMath.wavelength(f.number()); val v = k.number(); require(v in .3..1.0) { "Factor de scurtare între 0,3 și 1" }
            String.format(Locale.US, "Lungime de undă %.3f m\nDipol λ/2: %.3f m (2 × %.3f m)\nVertical λ/4: %.3f m\nVertical 5/8 λ: %.3f m", l, l / 2 * v, l / 4 * v, l / 4 * v, l * 5 / 8 * v)
        }
        ui.put(ant, ui.text("Valori de pornire: taie mai lung și ajustează cu un analizor. Factorul depinde de conductor și de mediu.", 12f), 0)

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
}
