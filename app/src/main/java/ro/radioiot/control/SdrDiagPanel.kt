package ro.radioiot.control

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.*

/** What a receiver is, whether it works, what it can do and what is worth improving. Receive only. */
class SdrDiagPanel(private val a: Activity, private val root: LinearLayout, private val busy: () -> String?, private val go: (String) -> Unit) {
    private val ui = PanelUi(a); private val look = ScanViews(a, ui); private val usb = a.getSystemService(UsbManager::class.java)
    private val devices = ui.col(); private val output = ui.col(); private var waiting: BroadcastReceiver? = null; private var shown: SdrMeasure? = null; private var live: TextView? = null; private var bar: ProgressBar? = null
    fun render() { ui.put(root, ui.text("Diagnostic SDR", 26f, true), 4); ui.put(root, ui.text("Conectează un receptor sau un tuner vechi: afli ce este, dacă merge, ce poți face cu el și ce merită îmbunătățit.", 14f), 10)
        ui.put(root, devices, 0); ui.put(root, output, 0); manual(); SdrDiag.changed = { refresh() }; list(); refresh() }
    fun close() { SdrDiag.changed = null; waiting?.let { runCatching { a.unregisterReceiver(it) } }; waiting = null }
    private fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()

    /** Also called when a USB device is plugged in or removed. */
    fun list() { devices.removeAllViews(); val c = ui.card(devices, "Conectat pe USB"); val all = usb.deviceList.values.toList(); val known = all.mapNotNull { d -> SdrCatalog.find(d.vendorId, d.productId, d.productName.orEmpty())?.let { d to it } }
        known.forEach { (d, m) -> look.fact(c, m.name, SdrCatalog.id(d.vendorId, d.productId).uppercase()); look.note(c, m.about); if (m.spans.isNotEmpty()) look.note(c, "Acoperire declarată: " + m.spans.joinToString(" și "))
            ui.put(c, ui.button(if (m.test == SdrTest.NONE) "Ce pot face cu el" else "Testează", ButtonKind.PRIMARY) { test(d, m) }.apply { tag = "sdrdiag:run" }, 10)
            if (m.test == SdrTest.RTL || HackRfRx.matches(d)) {
                ui.put(c, ui.button("Testează progresiv debitul USB") { test(d, m, true) }.apply { tag = "sdrdiag:rates" }, 4)
                look.note(c, "Doar recepție, circa 5 secunde pe treaptă. Se oprește la prima limită observată.")
            }
        }
        val rest = all - known.map { it.first }.toSet(); val gadget = rest.any { it.vendorId == 0x1d50 && it.productId == 0x6018 }
        if (gadget) look.note(c, "Aparatul 1D50:6018 poate fi un PortaPack. Alege „HackRF” în meniul lui, ca să poată fi testat.")
        if (known.isEmpty()) look.note(c, if (all.isEmpty()) "Nu este conectat nimic. Leagă aparatul printr-un adaptor OTG; pentru HackRF folosește un hub alimentat, dacă telefonul nu îl pornește." else "Niciun receptor recunoscut printre cele ${all.size} aparate USB.")
        rest.filter { !(it.vendorId == 0x1d50 && it.productId == 0x6018) }.take(6).forEach { look.fact(c, it.productName ?: "Aparat USB", SdrCatalog.id(it.vendorId, it.productId).uppercase()) }
        ui.put(c, ui.button("Caută din nou") { list() }, 0) }

    /** Starts from the message shown when the device was plugged in. */
    fun begin(vid: Int, pid: Int) { val d = usb.deviceList.values.firstOrNull { it.vendorId == vid && it.productId == pid } ?: return; SdrCatalog.find(vid, pid, d.productName.orEmpty())?.let { test(d, it) } }
    private fun test(d: UsbDevice, m: SdrModel, rates: Boolean = false) { if (SdrDiag.running) { toast("Un test este deja pornit"); return }
        if (m.test == SdrTest.NONE) { SdrDiag.result = SdrDiag.plain(d, m); refresh(); return }
        busy()?.let { toast(it); return }; if (usb.hasPermission(d)) { SdrDiag.start(a, d, m, rates); refresh(); return }
        val action = a.packageName + ".SDR_DIAG"; waiting?.let { runCatching { a.unregisterReceiver(it) } }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action != action || waiting !== this) return; runCatching { a.unregisterReceiver(this) }; waiting = null
            if (usb.hasPermission(d)) { busy()?.let { toast(it); return }; SdrDiag.start(a, d, m, rates); refresh() } else toast("Fără permisiunea USB nu pot citi aparatul") } }
        waiting = r; if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(r, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(r, IntentFilter(action))
        runCatching { UsbAccess.request(a, usb, d, 7136, action) }.onFailure { toast("Permisiunea USB nu a putut fi cerută") } }

    fun refresh() { if (SdrDiag.running) { shown = null; if (live?.isAttachedToWindow != true) { output.removeAllViews(); val c = ui.card(output, "Test în curs"); live = ui.text("", 15f, true); ui.put(c, live!!, 6); bar = look.progress().apply { visibility = View.VISIBLE }; ui.put(c, bar!!, 8)
                look.note(c, "Durează cam un minut. Nu scoate cablul. Aparatul numai recepționează."); ui.put(c, ui.button("Oprește") { SdrDiag.cancel() }, 0) }
            live?.text = SdrDiag.step; bar?.progress = SdrDiag.part; return }
        live = null; val m = SdrDiag.result; if (m == null) { output.removeAllViews(); shown = null; return }; if (m === shown) return; shown = m; output.removeAllViews(); show(m) }

    private fun tint(l: Level) = when (l) { Level.GOOD -> AppTheme.palette.good; Level.INFO -> ui.muted; Level.CHECK -> AppTheme.palette.warn; Level.BAD -> AppTheme.palette.danger }
    private fun show(m: SdrMeasure) { val latest = SdrDiag.latest(a); val f = SdrAdvice.findings(m, latest); val measured = m.tuner >= 0 || m.firmware.isNotEmpty() || m.stream != null || m.probes.isNotEmpty() || m.error.isNotEmpty()
        val c = ui.card(output, SdrAdvice.name(m)); c.tag = "sdrdiag:result"
        if (measured) { val v = SdrAdvice.verdict(f); ui.put(c, ui.text(when (v) { Level.BAD -> "Problemă"; Level.CHECK -> "De verificat"; else -> "Bun" }, 20f, true).apply { setTextColor(tint(v)) }, 6) } else look.note(c, m.model.about)
        look.fact(c, "Cod USB", m.id.uppercase()); if (m.maker.isNotEmpty() || m.product.isNotEmpty()) look.fact(c, "Se prezintă ca", "${m.maker} ${m.product}".trim()); if (m.tuner >= 0) look.fact(c, "Tuner", Tuners.of(m.tuner).name); if (m.firmware.isNotEmpty()) look.fact(c, "Firmware", m.firmware)
        val s = SdrAdvice.spans(m); if (s.isNotEmpty()) look.fact(c, "Acoperire", s.joinToString(" și ")); if (SdrDiag.previous.isNotEmpty() && measured) look.fact(c, "Testul anterior", SdrDiag.previous)
        f.forEach { x -> ui.put(c, ui.text(x.title, 15f, true).apply { setTextColor(tint(x.level)); if (x.level == Level.INFO) setTextColor(ui.fg) }, 2); look.note(c, x.detail) }
        if (m.points.isNotEmpty()) { val p = ui.card(output, "Recepția pe benzi"); ui.explained(p, "Cum se citesc valorile", "Vârful arată cât iese cel mai puternic semnal din zgomot. Sub 10 dB nu este, de regulă, nimic de ascultat.\n\nNivelul este relativ (dBFS), nu putere în dBm: aparatele nu sunt etalonate. Rezultatul depinde de antenă, de loc și de oră.")
            m.points.forEach { x -> look.fact(p, "${x.name} • ${trim(x.mhz)} MHz", x.level?.let { "%.0f dB peste zgomot".format(it.peak) + if (it.clipped > .01) " • prea puternic" else "" } ?: "nu se acordează") } }
        advice(m, latest)
        val e = ui.card(output, "Păstrează rezultatul"); val r = SdrAdvice.report(m, latest, SdrDiag.Style.date(if (measured) SdrDiag.time else System.currentTimeMillis()))
        ui.rows(e, listOf(ui.button("Salvează raportul") { save(REPORT, "diagnostic-sdr.txt", "text/plain", r.toByteArray()) }.apply { tag = "sdrdiag:report" }, ui.button("Trimite raportul") { runCatching { a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, r), "Raport SDR")) } }), 2)
        m.eeprom?.let { x -> ui.put(e, ui.button("Salvează copia EEPROM", ButtonKind.NORMAL) { save(EEPROM, "eeprom-${m.id.replace(':', '-')}.bin", "application/octet-stream", x.bytes) }, 6); look.note(e, "256 de octeți • SHA-256 ${x.sha256.take(16)}…" + if (m.eepromSame) "" else " • citire nesigură"); look.note(e, "Copia conține seria stickului. Scrierea înapoi nu este în aplicație: o greșeală poate face stickul de nerecunoscut.") } }
    private fun advice(m: SdrMeasure, latest: String) { val s = SdrAdvice.spans(m)
        if (m.model.iq && s.isNotEmpty()) { val here = m.model.test == SdrTest.RTL || m.model.test == SdrTest.HACKRF; val u = ui.card(output, "Ce poți face cu el"); if (!here) look.note(u, "Benzile pe care le acoperă. Recepția se face cu programul producătorului.") else if (m.model.transmits) look.note(u, "Poate și emite, din „Emisie HackRF”, cu confirmare la fiecare pornire.")
            val l = SdrAdvice.uses(s); l.forEach { (x, all) -> look.fact(u, x.name, (if (x.span.from == x.span.to) "${trim(x.span.from)} MHz" else "${x.span}") + if (all) "" else " • parțial"); if (x.note.isNotEmpty()) look.note(u, x.note) }
            val no = SdrAdvice.missing(s); if (no.isNotEmpty()) look.note(u, "Nu ajunge la: " + no.joinToString())
            if (here) { ui.put(u, ui.text("Deschide în aplicație", 13f), 4); ui.rows(u, l.map { it.first.page }.distinct().map { x -> ui.chip(x) { go(x) } }, 2) } }
        val i = ui.card(output, "Ce se poate îmbunătăți"); SdrAdvice.improve(m, latest).forEach { (t, d) -> ui.put(i, ui.text(t, 15f, true), 0); look.note(i, d) }
        if (m.model.test == SdrTest.HACKRF) { val st = ui.text("", 13f); ui.put(i, ui.button("Caută versiunea nouă de firmware") { st.text = "Întreb GitHub…"; SdrDiag.checkHackRf(a) { s -> st.text = s; if (SdrDiag.latest(a) != latest && !SdrDiag.running) { shown = null; refresh(); toast(s) } } }, 6); ui.put(i, st, 6) }
        ui.put(i, ui.button("Pagina oficială") { runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(m.model.page))) } }, 0) }

    /** For somebody who only knows the chip or the model written on the case. */
    private fun manual() { val c = ui.card(root, "Nu îl ai conectat?"); look.note(c, "Alege modelul sau cipul tuner scris pe placă.")
        val names = Tuners.all.subList(1, 7); val box = ui.col().apply { tag = "sdrdiag:manual" }; val chips = ArrayList<Button>(); val list = SdrCatalog.models
        fun explain(m: SdrMeasure, spans: List<Span>) { if (spans.isNotEmpty()) { look.fact(box, "Acoperire", spans.joinToString(" și ")); look.note(box, "Bun pentru: " + SdrAdvice.uses(spans).filter { it.second }.joinToString("; ") { it.first.name }); look.note(box, "Nu ajunge la: " + SdrAdvice.missing(spans).joinToString("; ")) }
            SdrAdvice.improve(m).forEach { (n, d) -> ui.put(box, ui.text(n, 14f, true), 0); look.note(box, d) } }
        val pick = Spinner(a).apply { tag = "sdrdiag:model"; adapter = TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Alege modelul…") + list.map { it.first + if (it.third.isEmpty()) "" else " • " + it.third })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener { override fun onNothingSelected(p: AdapterView<*>?) {}
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) { if (i == 0) return; chips.forEach { ui.mark(it, false) }; box.removeAllViews(); val (_, m, t) = list[i - 1]; val k = Tuners.named(t)
                    look.note(box, if (" sau " in t) "Vândut cu tunere diferite: $t. Codul USB este cel general, deci numai testul arată care este al tău." else m.about); if (k > 0) look.note(box, Tuners.of(k).about)
                    explain(SdrMeasure(m, "", tuner = if (k > 0) k else -1), if (k > 0) Tuners.of(k).spans else m.spans) } } }
        ui.put(c, pick, 8)
        names.forEachIndexed { i, t -> chips += ui.chip(t.name.substringAfter(' ').removePrefix("Micro ").substringBefore(" /")) { chips.forEachIndexed { k, b -> ui.mark(b, k == i) }; box.removeAllViews(); val m = SdrMeasure(SdrCatalog.find(0x0bda, 0x2838)!!, "0bda:2838", tuner = i + 1)
            pick.setSelection(0); look.note(box, t.about); explain(m, t.spans) }.apply { tag = "sdrdiag:chip:$i" } }
        ui.rows(c, chips, 3); ui.put(c, box, 0)
        ui.explained(c, "Ce aparate sunt recunoscute", "${SdrCatalog.rtlCount} de sticuri cu RTL2832U, HackRF, Airspy, SDRplay, LimeSDR, bladeRF, PlutoSDR, USRP, FUNcube și HydraSDR. Testul complet merge la RTL-SDR și HackRF. La celelalte afli modelul, acoperirea și unde găsești programul.\n\nTestul nu emite, nu scrie în EEPROM sau firmware și nu pornește tensiunea pe antenă.") }
    private fun trim(v: Double) = "%.3f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.').replace('.', ',')
    private fun save(code: Int, name: String, type: String, data: ByteArray) { pending = data; runCatching { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(type).putExtra(Intent.EXTRA_TITLE, name), code) }.onFailure { toast("Telefonul nu poate salva fișierul") } }
    companion object { const val REPORT = 7995; const val EEPROM = 7996; private var pending = ByteArray(0)
        fun fileResult(a: Activity, to: Uri) { val data = pending; val app = a.applicationContext
            Thread { val r = runCatching { require(data.isNotEmpty()) { "repetă testul" }; app.contentResolver.openOutputStream(to, "wt")?.use { it.write(data) } ?: error("fișier indisponibil") }; a.runOnUiThread { Notice.makeText(app, r.fold({ "Salvat" }, { "Nesalvat: ${it.message}" }), Notice.LENGTH_LONG).show() } }.start() } }
}
