package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.telephony.TelephonyManager
import android.text.*
import android.widget.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

/** One measurement of the cell in use; [dbm] is null when the phone had no service. */
data class SignalSample(val at: Long, val place: String, val tech: String, val operator: String, val band: String, val dbm: Int?, val rsrq: Int?, val sinr: Int?, val cell: String, val lat: Double?, val lon: Double?)
data class PlaceSignal(val place: String, val operator: String, val tech: String, val band: String, val count: Int, val median: Int, val worst: Int, val best: Int, val sinr: Int?, val lost: Int) {
    /** Strength plus cleanliness, limited so that neither hides a bad value of the other. */
    val score get() = median.coerceIn(-125, -65) + (sinr ?: 5).coerceIn(-10, 25)
}

object SignalSurvey {
    const val PDF = 7992; const val CSV = 7993; const val LIMIT = 6000; const val PASSING = "În mers"
    private val ro = Locale.forLanguageTag("ro-RO")
    private fun clean(s: String) = s.replace(Regex("[;\"\\p{Cntrl}]"), " ").trim().take(80)
    fun line(s: SignalSample) = listOf(s.at, clean(s.place), s.tech, clean(s.operator), clean(s.band), s.dbm ?: "", s.rsrq ?: "", s.sinr ?: "", s.cell, s.lat?.let { "%.5f".format(Locale.ROOT, it) } ?: "", s.lon?.let { "%.5f".format(Locale.ROOT, it) } ?: "").joinToString(";")
    fun parse(l: String): SignalSample? { val f = l.split(';'); if (f.size != 11) return null; val at = f[0].toLongOrNull() ?: return null
        return SignalSample(at, f[1], f[2], f[3], f[4], f[5].toIntOrNull(), f[6].toIntOrNull(), f[7].toIntOrNull(), f[8], f[9].toDoubleOrNull(), f[10].toDoubleOrNull()) }
    fun median(l: List<Int>) = l.sorted().let { if (it.size % 2 == 1) it[it.size / 2] else Math.floorDiv(it[it.size / 2 - 1] + it[it.size / 2], 2) }
    /** Groups by place, network and band; a band change inside one place therefore stays visible. */
    fun places(l: List<SignalSample>): List<PlaceSignal> { val lost = l.filter { it.dbm == null }.groupingBy { it.place }.eachCount()
        return l.filter { it.dbm != null }.groupBy { listOf(it.place, it.operator, it.tech, it.band) }.map { (k, v) -> val d = v.map { it.dbm!! }
            PlaceSignal(k[0], k[1], k[2], k[3], v.size, median(d), d.min(), d.max(), v.mapNotNull { it.sinr }.takeIf { it.isNotEmpty() }?.let(::median), lost[k[0]] ?: 0) }.sortedByDescending { it.score } }
    private fun wide(p: PlaceSignal) = p.tech.startsWith("4G") || p.tech.startsWith("5G")
    /** Values of 2G/3G are not comparable with those of 4G/5G and are of no use for an LTE router. */
    fun advice(l: List<PlaceSignal>): String { val w = l.filter { it.count >= 2 && wide(it) }; val b = w.firstOrNull() ?: return "Măsoară în cel puțin două locuri ca să le pot compara."
        val names = w.map { it.place }.distinct(); if (names.size < 2) return "Până acum: ${b.place}, ${b.median} dBm pe ${b.operator}. Măsoară și în alt loc, ca să compar."
        val second = w.first { it.place != b.place }; val networks = w.groupBy { it.operator }.mapValues { e -> e.value.maxOf { it.score } }.entries.sortedByDescending { it.value }
        return "Cel mai bun loc: ${b.place} • ${b.operator}, ${b.tech}" + (if (b.band.isBlank()) "" else ", ${b.band}") + ". Aici pui routerul LTE." + (if (b.score - second.score < 4) " Diferența față de ${second.place} este mică." else "") +
            if (networks.size > 1) " Rețeaua cu semnal mai bun: ${networks[0].key}." else "" }
    fun bestPoint(l: List<SignalSample>) = l.filter { it.dbm != null && it.lat != null && it.lon != null && (it.tech.startsWith("4G") || it.tech.startsWith("5G")) }.maxByOrNull { it.dbm!! + (it.sinr ?: 5).coerceIn(-10, 25) }
    data class Header(val phone: String, val sim: String, val network: String, val address: String, val problem: String, val positions: Boolean)
    fun csv(l: List<SignalSample>, positions: Boolean): String { val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
        return "data;loc;tehnologie;operator;banda;dBm;RSRQ_dB;SINR_dB;celula" + (if (positions) ";latitudine;longitudine" else "") + "\n" + l.joinToString("\n") { s -> val p = line(s).split(';').toMutableList(); p[0] = f.format(Date(s.at)); (if (positions) p else p.dropLast(2)).joinToString(";") } + "\n" }
    fun report(l: List<SignalSample>, h: Header, now: Long): String { require(l.isNotEmpty()) { "Nicio măsurare" }; val f = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT); val p = places(l); val no = l.count { it.dbm == null }; val weak = l.filter { it.dbm != null && CellExplain.level(it.tech, it.dbm) <= 1 }
        fun pct(n: Int) = "$n din ${l.size} (${Math.round(100.0 * n / l.size)}%)"
        return buildString {
            append("RAPORT DE MĂSURARE A SEMNALULUI MOBIL\n\nÎntocmit: ${f.format(Date(now))}\nPerioada măsurată: ${f.format(Date(l.minOf { it.at }))} – ${f.format(Date(l.maxOf { it.at }))}\nTelefon: ${h.phone}\nOperatorul SIM: ${h.sim.ifBlank { "necunoscut" }}\nRețeaua în care era înregistrat telefonul la întocmire: ${h.network.ifBlank { "necunoscută" }}\n")
            if (h.address.isNotBlank()) append("Adresa: ${h.address}\n"); if (h.problem.isNotBlank()) append("\nPROBLEMA DESCRISĂ DE CLIENT\n${h.problem}\n")
            append("\nREZUMAT\nMăsurări: ${l.size}\nFără semnal raportat: ${pct(no)}\nSemnal slab sau foarte slab: ${pct(weak.size)}\n")
            append("\nREZULTATE PE LOCURI\n"); for (x in p) append("• ${x.place} • ${x.operator} • ${x.tech}${if (x.band.isBlank()) "" else " • ${x.band}"}\n   valoare mediană ${x.median} dBm (${CellExplain.word(CellExplain.level(x.tech, x.median)).lowercase()}), între ${x.worst} și ${x.best} dBm${x.sinr?.let { ", SINR median $it dB" } ?: ""}, ${x.count} măsurări${if (x.lost > 0) "; fără semnal de ${x.lost} ori în acest loc" else ""}\n")
            l.filter { it.dbm == null }.groupBy { it.place }.filter { e -> p.none { it.place == e.key } }.forEach { append("• ${it.key}: fără semnal la toate cele ${it.value.size} măsurări\n") }
            append("\nCELULE FOLOSITE\n"); l.filter { it.cell.isNotBlank() }.groupBy { Triple(it.operator, it.tech, it.cell) }.entries.sortedByDescending { it.value.size }.take(30).forEach { (k, v) -> append("• ${k.first} • ${k.second} • ${k.third} • ${v.size} măsurări\n") }
            if (h.positions) bestPoint(l)?.let { append("\nPunctul cu semnalul cel mai bun: %.5f, %.5f (%d dBm)\n".format(Locale.ROOT, it.lat, it.lon, it.dbm)) }
            append("\nCUM S-A MĂSURAT\nValorile sunt cele raportate de modemul telefonului prin Android, la aproximativ 5 secunde: RSRP pentru 4G și 5G, puterea recepționată pentru 2G și 3G. Telefonul nu este un aparat etalonat; carcasa, mâna și poziția influențează rezultatul. Pragurile folosite la 4G/5G: sub -110 dBm foarte slab, -110…-101 slab, -100…-91 acceptabil, -90…-81 bun, de la -80 excelent. Pragurile sunt orientative, nu limite legale sau contractuale.\n")
            append("\nTabelul complet este în fișierul CSV exportat din aplicație.\n")
        } }
    fun pdf(text: String): ByteArray { val doc = PdfDocument(); try { val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10.5f; color = 0xff000000.toInt() }; val w = 595; val h = 842; val m = 48
        val all = StaticLayout.Builder.obtain(text, 0, text.length, paint, w - 2 * m).setLineSpacing(2f, 1f).build(); var line = 0; var page = 1
        while (line < all.lineCount) { val top = all.getLineTop(line); var end = line; while (end < all.lineCount && all.getLineBottom(end) - top <= h - 2 * m - 16) end++; if (end == line) end++
            val pg = doc.startPage(PdfDocument.PageInfo.Builder(w, h, page).create()); val c = pg.canvas; c.save(); c.translate(m.toFloat(), m.toFloat()); c.clipRect(0, 0, w - 2 * m, all.getLineBottom(end - 1) - top); c.translate(0f, -top.toFloat()); all.draw(c); c.restore()
            c.drawText("Pagina $page", m.toFloat(), h - m + 14f, paint); doc.finishPage(pg); line = end; page++ }
        return java.io.ByteArrayOutputStream().also { doc.writeTo(it) }.toByteArray() } finally { doc.close() } }
    fun file(c: Context) = File(c.filesDir, "signal/samples.csv")
}

/** Named places, a walk recorded on the way, comparison and the report. Lives under the signal meter. */
class SignalSurveyCard(private val a: Activity, private val ui: PanelUi, parent: LinearLayout) {
    private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper()); private val prefs = a.getSharedPreferences("signal-survey", Context.MODE_PRIVATE)
    private val samples = ArrayList<SignalSample>(); private var place = ""; private var until = 0L; private var walking = false; private var lastAt = -1L; private var fix: Location? = null; private var gps: LocationListener? = null; private var pendingOut: ByteArray? = null; private var closed = false
    private val card = ui.card(parent, "Unde este semnalul mai bun"); private val out = ui.col(); private val note = ui.text("", 14f, true).apply { tag = "survey:state" }
    private val name = form.field("", caps = false).apply { hint = "ex. Balcon, birou, pod"; tag = "survey:place" }
    private lateinit var walk: Button
    init {
        runCatching { SignalSurvey.file(a).takeIf { it.exists() }?.readLines()?.mapNotNull(SignalSurvey::parse)?.let(samples::addAll) }
        ui.explained(card, "Cum aflu locul potrivit pentru un router LTE", "1. Du-te într-un loc, scrie-i numele și apasă „Măsoară aici”. Ține telefonul nemișcat 25 de secunde.\n2. Repetă în celelalte locuri: la fiecare fereastră, în pod, pe balcon.\n3. Aplicația le ordonează și îți spune unde este cel mai bine.\n\nPentru a compara rețele, repetă cu SIM-ul celuilalt operator. Un telefon măsoară complet doar rețeaua SIM-ului folosit.", 14f)
        ui.labeled(card, "Numele locului", name); ui.put(card, note, 4)
        walk = ui.button("Înregistrează în mers") { if (walking) stopWalk() else startWalk() }.apply { tag = "survey:walk" }
        ui.rows(card, listOf(ui.button("Măsoară aici", ButtonKind.PRIMARY) { measure() }.apply { tag = "survey:here" }, walk), 2, 4)
        ui.put(card, CheckBox(a).apply { text = "Salvează și poziția GPS a măsurărilor"; setTextColor(ui.fg); isChecked = prefs.getBoolean("gps", false); setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean("gps", v).apply(); if (!v) stopGps() else if (walking || until > 0) startGps() } }, 4)
        ui.put(card, out, 0); show()
    }
    fun close() { closed = true; main.removeCallbacksAndMessages(null); if (walking || until > 0) save(); walking = false; until = 0; stopGps() }
    private fun measure() { if (walking) { form.toast("Oprește întâi înregistrarea în mers"); return }; place = name.text.toString().trim().replace(';', ',').take(60); if (place.isBlank()) { name.error = "Scrie numele locului"; return }
        samples.removeAll { it.place.equals(place, true) }; until = SystemClock.elapsedRealtime() + 25_000; lastAt = -1; if (prefs.getBoolean("gps", false)) startGps(); note.text = "Măsor „$place”… nu mișca telefonul"
        main.postDelayed({ if (closed) return@postDelayed; until = 0; stopGps(); save(); val n = samples.count { it.place == place }; note.text = if (n == 0) "Modemul nu a dat nicio valoare. Încearcă din nou." else "„$place”: $n măsurări salvate"; show() }, 25_500) }
    private fun startWalk() { if (until > 0) return; walking = true; lastAt = -1; walk.text = "Oprește înregistrarea"; note.text = "Înregistrez cât timp ecranul acesta rămâne deschis."; if (prefs.getBoolean("gps", false)) startGps() }
    private fun stopWalk() { walking = false; walk.text = "Înregistrează în mers"; stopGps(); save(); note.text = "Înregistrare oprită"; show() }
    /** Called with every modem report; [at] tells whether the value is new. */
    fun feed(rows: List<CellReading>) {
        if (!walking && until == 0L) return; val p = CellExplain.primary(rows); val now = System.currentTimeMillis()
        // No cell at all means no service; a cell without a measured value says nothing.
        if (p == null && rows.any { it.active }) return; if (p != null && p.at > 0 && p.at == lastAt) return; lastAt = p?.at ?: -1
        val l = fix?.takeIf { prefs.getBoolean("gps", false) && now - it.time in 0..20_000 && it.hasAccuracy() && it.accuracy <= 100 }
        samples += SignalSample(now, if (walking) SignalSurvey.PASSING else place, p?.tech.orEmpty(), p?.let { it.operator.ifBlank { it.plmn } }.orEmpty(), p?.let(CellExplain::band).orEmpty(), p?.dbm, p?.rsrq, p?.sinr, p?.let(CellExplain::identity).orEmpty(), l?.latitude, l?.longitude)
        while (samples.size > SignalSurvey.LIMIT) samples.removeAt(0); if (walking) note.text = "Înregistrez: ${samples.count { it.place == SignalSurvey.PASSING }} măsurări" + (p?.dbm?.let { " • acum $it dBm" } ?: " • fără semnal")
        if (walking && samples.size % 12 == 0) save()
    }
    private fun save() { val text = samples.joinToString("\n", postfix = "\n", transform = SignalSurvey::line); val f = SignalSurvey.file(a); Thread { synchronized(SignalSurvey) { runCatching { f.parentFile?.mkdirs(); val t = File(f.path + ".tmp"); t.writeText(text); if (!t.renameTo(f)) { f.delete(); t.renameTo(f) } } } }.start() }
    @Suppress("MissingPermission")
    private fun startGps() { if (gps != null || !StationLocator.allowed(a)) return; val m = a.getSystemService(LocationManager::class.java)
        val l = object : LocationListener { override fun onLocationChanged(x: Location) { fix = x }; override fun onProviderEnabled(p: String) {}; override fun onProviderDisabled(p: String) {}; @Deprecated("Deprecated in Java") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {} }
        gps = l; runCatching { m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 3000L, 0f, l, Looper.getMainLooper()) }.onFailure { note.text = "GPS indisponibil: permite locația exactă și pornește-o." } }
    private fun stopGps() { gps?.let { l -> runCatching { a.getSystemService(LocationManager::class.java).removeUpdates(l) } }; gps = null; fix = null }
    private fun show() {
        out.removeAllViews(); if (samples.isEmpty()) { ui.put(out, ui.text("Nicio măsurare salvată.", 13f), 4); return }
        val l = SignalSurvey.places(samples); ui.put(out, ui.text(SignalSurvey.advice(l), 15f, true).apply { tag = "survey:advice" }, 8)
        for (p in l.take(20)) { ui.put(out, ui.text("${p.place} • ${p.operator}", 15f, true), 0); ui.put(out, CellBar(a, ui, p.tech, p.median), 2)
            ui.put(out, ui.text(listOfNotNull("${p.median} dBm, ${CellExplain.word(CellExplain.level(p.tech, p.median)).lowercase()}", p.tech, p.band.ifBlank { null }, p.sinr?.let { "SINR $it dB" }, "${p.count} măsurări", if (p.lost > 0) "fără semnal de ${p.lost} ori" else null).joinToString(" • "), 12f), 8) }
        SignalSurvey.bestPoint(samples)?.let { b -> ui.put(out, ui.button("Vezi pe hartă punctul cel mai bun (${b.dbm} dBm)") { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${b.lat},${b.lon}?q=${b.lat},${b.lon}(Semnal ${b.dbm} dBm)"))) }.onFailure { form.toast("Nu există o aplicație de hărți") } }) }
        ui.rows(out, listOf(ui.button("Raport pentru plângere (PDF)") { askReport() }.apply { tag = "survey:report" }, ui.button("Tabel complet (CSV)") { export(SignalSurvey.CSV, SignalSurvey.csv(samples, prefs.getBoolean("gps", false)).toByteArray()) }), 2, 2)
        ui.put(out, ui.button("Șterge măsurările") { AlertDialog.Builder(a).setTitle("Ștergi toate măsurările?").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> samples.clear(); save(); show() }.show() }, 2)
    }
    private fun askReport() { val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; val address = form.field(""); val problem = form.field("", lines = 3); val gps = CheckBox(a).apply { text = "Include punctul GPS cel mai bun"; setTextColor(ui.fg) }
        ui.labeled(box, "Adresa unde ai probleme (opțional)", address); ui.labeled(box, "Ce se întâmplă (opțional)", problem); if (samples.any { it.lat != null }) ui.put(box, gps, 4)
        ui.put(box, ui.text("Raportul rămâne pe telefon până când îl trimiți tu. Îl poți atașa sesizării către operator. ANCOM publică acoperirea pe aisemnal.ro și are testul de viteză netograf.ro, utile ca dovezi în plus.", 12f), 4)
        AlertDialog.Builder(a).setTitle("Raport despre semnal").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Creează PDF") { _, _ -> val tm = a.getSystemService(TelephonyManager::class.java)
            val h = SignalSurvey.Header("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}", tm?.simOperatorName.orEmpty(), tm?.networkOperatorName.orEmpty(), address.text.toString().trim(), problem.text.toString().trim(), gps.isChecked)
            runCatching { SignalSurvey.pdf(SignalSurvey.report(samples, h, System.currentTimeMillis())) }.onSuccess { export(SignalSurvey.PDF, it) }.onFailure { form.toast("Raport nereușit: ${it.message}") } }.show() }
    private fun export(code: Int, data: ByteArray) { pendingOut = data; val pdf = code == SignalSurvey.PDF
        runCatching { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(if (pdf) "application/pdf" else "text/csv").putExtra(Intent.EXTRA_TITLE, "semnal-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())}." + if (pdf) "pdf" else "csv"), code) }.onFailure { form.toast("Nu există aplicație pentru salvarea fișierelor") } }
    fun fileResult(result: Int, data: Intent?) { val b = pendingOut ?: return; pendingOut = null; val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return
        Thread { val r = runCatching { a.contentResolver.openOutputStream(uri, "wt")?.use { it.write(b) } ?: error("fișier indisponibil") }; main.post { if (!a.isDestroyed) form.toast(if (r.isSuccess) "Fișier salvat" else "Nesalvat: ${r.exceptionOrNull()?.message}") } }.start() }
}
