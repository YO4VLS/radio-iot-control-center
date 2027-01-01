package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.hardware.usb.*
import android.os.Build
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.*

/** Is this board still good? USB without a card, meter, LED codes, then a network test after it starts. Nothing is written to the board's memory or card. */
class BoardPanel(private val a: Activity, private val usb: UsbManager, private val allow: (UsbDevice, () -> Unit) -> Unit, private val busy: () -> Boolean) {
    private val ui = PanelUi(a); private val look = ScanViews(a, ui); private val form = PanelForm(a, ui); private val pal get() = AppTheme.palette
    private val prefs = a.getSharedPreferences("board_check", Context.MODE_PRIVATE); private var root: LinearLayout? = null; private var live: LinearLayout? = null; private var remote: LinearLayout? = null
    private var family = BoardFamily.entries.getOrElse(prefs.getInt("family", 0)) { BoardFamily.RASPBERRY }; private var model = prefs.getInt("model", 0)
    private var work: Thread? = null; private var step = ""; private var stepText: TextView? = null; private var fault = ""; private var faultUsb = ""; private var ssh: BoardSsh? = null; @Volatile private var closed = false
    private var absent: List<String> = emptyList(); private val soc = HashMap<String, Int>(); private var esp: List<Finding> = emptyList(); private var info: Map<String, List<String>>? = null; private var effort: List<Finding> = emptyList(); private var host = prefs.getString("host", "").orEmpty(); private var user = prefs.getString("user", "").orEmpty()
    private val chosen get() = BoardGuide.models(family).let { it.getOrElse(model) { _ -> it[0] } }
    private fun toast(s: String) = Notice.makeText(a, s, Notice.LENGTH_LONG).show()
    private fun findings(p: LinearLayout, l: List<Finding>) = l.forEach { ui.put(p, ui.text(it.title, 15f, true).apply { setTextColor(when (it.level) { Level.GOOD -> pal.good; Level.INFO -> ui.fg; Level.CHECK -> pal.warn; Level.BAD -> pal.danger }) }, 2); if (it.detail.isNotEmpty()) look.note(p, it.detail) }
    fun hide() { root = null; live = null; remote = null; stepText = null }
    fun close() { LinkBook.drop(this); closed = true; hide(); ssh?.stop(); work?.interrupt(); a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    fun changed() { val on = usb.deviceList.keys; soc.keys.retainAll(on); if (absent.isNotEmpty()) { absent = emptyList(); again() } else drawUsb() }
    val running get() = work?.isAlive == true

    fun render(p: LinearLayout) { root = p; val c = ui.card(p, "Ce placă ai?"); c.tag = "board:pick"; ui.put(c, ui.button("Identifică placa conectată", ButtonKind.PRIMARY) { identify() }.apply { tag = "board:identify" }, 4); absent.forEach { look.note(c, it, pal.warn) }
        val chips = ArrayList<Button>(); BoardFamily.entries.forEach { f -> chips += ui.chip(f.text, f == family) { if (f != family) { family = f; model = 0; save(); again() } }.apply { tag = "board:family:${f.name}" } }; ui.rows(c, chips, if (a.resources.configuration.screenWidthDp >= 700) 5 else 2, 8)
        val l = BoardGuide.models(family); ui.labeled(c, "Model", form.spinner(l.map { it.name }, model) { i -> if (i != model) { model = i; save(); again() } }.apply { tag = "board:model" }); look.fact(c, "Procesor", chosen.chip)
        val s = ui.card(p, "1. Prin USB, fără card"); s.tag = "board:usb"; BoardGuide.steps(chosen).forEachIndexed { i, t -> look.note(s, "${i + 1}. $t") }; live = ui.col().also { ui.put(s, it, 0) }; drawUsb()
        val m = ui.foldCard(p, "2. Cu multimetrul", "board:meter"); if (family == BoardFamily.RASPBERRY || family == BoardFamily.ORANGE) { BoardGuide.meter.forEachIndexed { i, t -> look.note(m, "${i + 1}. $t") }; look.note(m, BoardGuide.METER_CARE, pal.warn); look.note(m, "Numerotarea este pentru conectorul cu 40 de pini. La Orange Pi cu 26 de pini, primii șase sunt de obicei la fel; verifică în manualul plăcii.") }
            else { look.note(m, "Măsoară tensiune continuă, cu sonda neagră pe GND."); look.note(m, "Pinul 5V sau VIN: între 4,75 și 5,25 V când placa este legată la USB. Pinul 3V3: aproximativ 3,3 V."); look.note(m, "Dacă ai 5 V, dar lipsesc cei 3,3 V, stabilizatorul plăcii este defect sau există un scurtcircuit.") }
        if (family == BoardFamily.RASPBERRY || family == BoardFamily.ORANGE || family == BoardFamily.OTHER) { card(p); network(p) }
    }
    /** Chooses the family and model from what is on USB now. Nothing is sent to the board. */
    private fun identify() { val l = usb.deviceList.values.sortedBy { it.deviceName }; val hit = l.mapNotNull { d -> BoardGuide.pick(d.vendorId, d.productId, d.productName.orEmpty())?.let { d to it } }
        absent = if (hit.isEmpty()) BoardGuide.missing(l.map { UsbIdentify.of(it.vendorId, it.productId, it.manufacturerName.orEmpty(), it.productName.orEmpty(), UsbHistory.classes(it)).name }) else emptyList()
        hit.firstOrNull()?.let { (_, k) -> family = k.first; model = k.second; save() }
        AppLog.note("PLACĂ", "identificare: " + (if (l.isEmpty()) "nimic pe USB" else l.joinToString { SdrCatalog.id(it.vendorId, it.productId) }) + " • " + (hit.firstOrNull()?.let { (_, k) -> BoardGuide.models(k.first)[k.second].name } ?: "nicio placă")); again() }
    private fun save() = prefs.edit().putInt("family", family.ordinal).putInt("model", model).apply()
    private fun again() { val p = root ?: return; p.post { if (root === p && !closed) { p.removeAllViews(); render(p) } } }

    // USB ----------------------------------------------------------------------------------------------------
    private fun drawUsb() { val p = live ?: return; p.removeAllViews(); val l = usb.deviceList.values.sortedBy { it.deviceName }.mapNotNull { d -> BoardGuide.seen(d.vendorId, d.productId, d.productName.orEmpty())?.let { d to it } }
        if (l.isEmpty()) { ui.put(p, ui.text(if (chosen.way == BoardWay.CARD) "Continuă cu multimetrul și cardul." else "Aștept placa…", 15f, true).apply { tag = "board:wait" }, 4); BoardGuide.nothing(chosen).takeIf { it.isNotEmpty() }?.let { look.note(p, it) }
            usb.deviceList.values.firstOrNull()?.let { look.note(p, "Pe USB este altceva: ${UsbIdentify.of(it.vendorId, it.productId, it.manufacturerName.orEmpty(), it.productName.orEmpty(), UsbHistory.classes(it)).name}.") } }
        l.forEach { (d, s) -> show(p, d, s) }
        if (esp.isNotEmpty()) { val b = ui.col().apply { tag = "board:esp" }; ui.put(p, b, 4); findings(b, esp) }
        if (faultUsb.isNotEmpty()) look.note(p, faultUsb, pal.warn); if (running && ssh == null) stepText = ui.text(step, 14f, true).also { ui.put(p, it, 4) } }
    private fun show(p: LinearLayout, d: UsbDevice, s: BoardSeen) { val code = soc[d.deviceName]; val chip = if (d.vendorId == 0x1f3a) code?.let { BoardGuide.allwinner[it] ?: "Allwinner 0x%04X".format(it) } ?: s.chip else s.chip
        findings(p, listOf(Finding(if (s.alive) Level.GOOD else Level.INFO, s.title, s.detail))); look.fact(p, "Cip", chip)
        when (BoardGuide.matches(chosen, d.vendorId, d.productId, code)) { true -> look.note(p, "Se potrivește cu modelul ales."); false -> look.note(p, "Nu se potrivește cu modelul ales. Verifică textul de pe placă.", pal.warn); null -> Unit }
        if (s.alive) look.note(p, "Nu dovedește că memoria, cardul, HDMI sau Wi-Fi merg. Pentru ele continuă mai jos.".takeIf { !s.esp } ?: "Citește placa pentru a verifica și memoria.")
        val b = ArrayList<View>(); if (d.vendorId == 0x1f3a && code == null) b += ui.button("Citește modelul procesorului", ButtonKind.PRIMARY) { fel(d) }.apply { tag = "board:fel" }
        if (s.esp && UsbBinaryPort.supported(d)) { b += ui.button("Citește placa ESP", ButtonKind.PRIMARY) { ask(d, false) }.apply { tag = "board:esp:read" }; b += ui.button("Repornește și ascultă") { ask(d, true) }.apply { tag = "board:esp:boot" } }
        b.forEach { it.isEnabled = !running }; if (b.isNotEmpty()) ui.rows(p, b, 2) }

    private fun start(first: String, job: () -> Unit) { if (running || busy()) { toast("Așteaptă terminarea testului pornit"); return }; fault = ""; faultUsb = ""; step = first; a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        work = Thread { try { job() } finally { a.runOnUiThread { work = null; ssh = null; if (!closed) { a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); drawUsb(); drawRemote() } } } }.apply { start() }; drawUsb(); drawRemote() }
    private fun say(s: String) { step = s; a.runOnUiThread { stepText?.text = s } }
    private fun fel(d: UsbDevice) = allow(d) { start("Întreb procesorul…") { runCatching { val i = (0 until d.interfaceCount).map { d.getInterface(it) }.first { x -> x.endpointCount >= 2 }; val e = (0 until i.endpointCount).map { i.getEndpoint(it) }.filter { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK }; val inp = e.first { it.direction == UsbConstants.USB_DIR_IN }; val out = e.first { it.direction == UsbConstants.USB_DIR_OUT }
            val held = DeviceUse.take(d, "verificarea plăcii"); try { val c = usb.openDevice(d) ?: error("Placa nu poate fi deschisă"); try { check(c.claimInterface(i, true)) { "Placa este folosită de altă aplicație" }
                FelProbe.soc({ b -> check(c.bulkTransfer(out, b, b.size, 2000) == b.size) { "Placa nu a primit întrebarea" } }) { n -> val o = ByteArray(n); var k = 0; while (k < n) { val t = ByteArray(maxOf(n - k, inp.maxPacketSize)); val r = c.bulkTransfer(inp, t, t.size, 2000); if (r <= 0 || k + r > n) break; t.copyInto(o, k, 0, r); k += r }; o.copyOf(k) } } finally { c.close() } } finally { held.close() } }
            .onSuccess { soc[d.deviceName] = it; AppLog.note("PLACĂ", "FEL, cip 0x%04X".format(it)) }.onFailure { faultUsb = "Nu am putut citi modelul: ${it.message}. Scoate cablul, pune-l la loc și repetă."; AppLog.note("PLACĂ", "FEL: ${it.message}") } } }
    private fun ask(d: UsbDevice, boot: Boolean) { TrDialog(a).setTitle(if (boot) "Repornești placa?" else "Citești placa ESP?").setMessage("Continuă numai dacă la cablu este o placă ESP.\n\nAplicația mișcă liniile DTR și RTS, ca să ${if (boot) "repornească placa" else "intre în modul de citire"}. Dacă pe cablu este o stație radio, aceasta poate intra în emisie.\n\nPlaca repornește. Memoria ei nu este ștearsă sau scrisă.").setNegativeButton("Renunță", null).setPositiveButton("Este o placă ESP") { _, _ -> allow(d) { start("Repornesc placa…") { readEsp(d, boot) } } }.show() }
    private fun play(p: UsbBinaryPort, l: List<Triple<Boolean, Boolean, Long>>) = l.forEach { (dtr, rts, ms) -> p.lines(dtr, rts); if (ms > 0) Thread.sleep(ms) }
    private fun listen(p: UsbBinaryPort, ms: Long): String { val o = java.io.ByteArrayOutputStream(); val end = System.nanoTime() + ms * 1_000_000; while (System.nanoTime() < end && o.size() < 60_000) { check(!Thread.currentThread().isInterrupted) { "Oprit" }; o.write(p.read(100)) }; return String(o.toByteArray(), Charsets.ISO_8859_1) }
    private fun readEsp(d: UsbDevice, boot: Boolean) { runCatching { UsbBinaryPort.open(usb, d, 115200, user = "verificarea plăcii").use { p -> val l = ArrayList<Finding>()
            if (!boot) { val own = d.vendorId == 0x303a; val c = EspCheck({ p.read(it) }, p::write); var up = false; for (way in if (own) listOf(EspCheck.enterOwnUsb) else listOf(EspCheck.enter, EspCheck.enter)) { if (runCatching { play(p, way) }.isFailure) break; say("Caut procesorul…"); if (c.sync(3)) { up = true; break } }
                if (!up) up = c.sync(4)
                if (up) { say("Citesc cipul și memoria…"); val i = c.info(); l += i.findings(); FirmwareKnown.keep("esp", FirmwareSeen("Placă ESP", i.chip.takeIf { it.startsWith("ESP") }.orEmpty(), "", "cip citit prin USB")); AppLog.note("PLACĂ", "ESP: ${i.chip}, flash ${i.flashId?.let { "%06X".format(it) } ?: "necitit"}") } else { l += Finding(Level.CHECK, "Procesorul nu a răspuns", "Ține apăsat BOOT, apasă scurt RESET, dă drumul la BOOT și repetă. Încearcă și alt cablu. Dacă nici așa nu răspunde, măsoară cei 3,3 V."); AppLog.note("PLACĂ", "ESP fără răspuns") } }
            say("Ascult pornirea…"); val again = runCatching { play(p, EspCheck.restart); EspBoot.findings(listen(p, 4000)) }.getOrDefault(emptyList()); l += again
            if (boot && again.isEmpty()) l += Finding(Level.INFO, "Nu am înțeles niciun mesaj de pornire", "Unele programe nu scriu nimic, iar ESP8266 pornește la altă viteză. Folosește „Citește placa ESP”."); esp = l } }
        .onFailure { esp = emptyList(); faultUsb = "Citirea s-a oprit: ${it.message}"; AppLog.note("PLACĂ", "ESP: ${it.message}") } }

    // Card and network ---------------------------------------------------------------------------------------
    private fun card(p: LinearLayout) { val c = ui.foldCard(p, "3. Cu un card bun", "board:card"); look.note(c, "1. Scrie din nou un sistem oficial pe un card bun. Un card defect arată la fel ca o placă defectă."); look.note(c, "2. Leagă numai ecranul și alimentatorul recomandat, apoi pornește placa. La Pi Zero folosește acum mufa „PWR IN”.")
        if (family != BoardFamily.RASPBERRY) { look.note(c, "3. Așteaptă două minute. Prima pornire poate dura."); return }
        look.note(c, "3. Dacă nu pornește, numără clipirile ledului verde: întâi cele lungi, apoi cele scurte."); val codes = BoardGuide.ledCodes; val out = ui.col()
        val pick = form.spinner(listOf("Alege ce vezi") + codes.map { (l, s) -> (if (l == 0) "" else if (l == 1) "1 lungă, " else "$l lungi, ") + if (s == 1) "1 scurtă" else "$s scurte" }) { i -> out.removeAllViews(); if (i > 0) codes[i - 1].let { (l, s) -> BoardGuide.led(l, s) }?.let { findings(out, listOf(it)) } }.apply { tag = "board:led" }; ui.labeled(c, "Clipiri", pick); ui.put(c, out, 0) }
    private fun network(p: LinearLayout) { val c = ui.card(p, "4. După ce pornește, prin rețea"); c.tag = "board:net"; look.note(c, "Verifică alimentarea, temperatura, cardul, Wi-Fi și Bluetooth. Placa și telefonul trebuie să fie în aceeași rețea, iar SSH pornit pe placă.")
        val h = form.field(host) { host = it }.apply { hint = "raspberrypi.local sau adresa IP"; tag = "board:host"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }; ui.labeled(c, "Adresa plăcii", h)
        val u = form.field(user) { user = it }.apply { tag = "board:user"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }; val w = form.field().apply { tag = "board:password"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD; isSaveEnabled = false; if (Build.VERSION.SDK_INT >= 26) importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO }
        form.pair(c, "Utilizator", u, "Parolă", w); look.note(c, "Parola nu se păstrează. Se citesc numai date despre starea plăcii.")
        ui.rows(c, listOf(ui.button("Verifică placa", ButtonKind.PRIMARY) { connect(w.text.toString(), false) }.apply { tag = "board:check" }, ui.button("Probă de efort, 1 minut") { TrDialog(a).setTitle("Pornești proba de efort?").setMessage("Procesorul merge la maximum ${BoardRemote.SECONDS} de secunde și se încearcă o parte din memoria liberă. Placa se încălzește și poate răspunde greu.\n\nNu porni proba dacă placa face ceva important. Nu se scrie pe card.").setNegativeButton("Renunță", null).setPositiveButton("Pornește") { _, _ -> connect(w.text.toString(), true) }.show() }.apply { tag = "board:effort" }), 2)
        remote = ui.col().also { ui.put(c, it, 0) }; drawRemote() }
    private fun drawRemote() { val p = remote ?: return; p.removeAllViews(); if (ssh != null && running) { stepText = ui.text(step, 14f, true).also { ui.put(p, it, 4) }; ui.put(p, ui.button("Oprește") { ssh?.stop() }, 4); return }
        if (fault.isNotEmpty()) look.note(p, fault, pal.danger); val m = info; if (m != null) { val b = ui.col().apply { tag = "board:result" }; ui.put(p, b, 4); BoardRemote.facts(m).forEach { (k, v) -> look.fact(b, k, v) }; findings(b, BoardRemote.findings(m)) }; if (effort.isNotEmpty()) findings(p, effort)
        if (m != null || effort.isNotEmpty()) ui.put(p, ui.button("Copiază raportul") { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Placă", report())); toast("Raport copiat") }.apply { tag = "board:report" }, 4) }
    private fun report() = buildString { append("Verificare placă • Radio & IoT ${appVersion(a)}\n"); info?.let { m -> BoardRemote.facts(m).forEach { (k, v) -> append("$k: $v\n") }; BoardRemote.findings(m).forEach { append("- ${it.title}. ${it.detail}\n") } }; effort.forEach { append("- ${it.title}. ${it.detail}\n") } }
    /** Shows a stored result; used by the interface tests. */
    fun preview(text: String) { info = BoardRemote.parse(text); drawRemote() }
    private fun connect(password: String, hard: Boolean) { val t = BoardSsh.target(host); val name = user.trim(); if (t == null) { toast("Scrie adresa plăcii, de exemplu raspberrypi.local"); return }; if (name.isEmpty() || password.isEmpty()) { toast("Scrie utilizatorul și parola plăcii"); return }
        prefs.edit().putString("host", host.trim()).putString("user", name).apply(); val slot = "key:${t.first.lowercase()}:${t.second}"; val known = prefs.getString(slot, null); val secret = password.toByteArray(); val link = BoardSsh(t.first, t.second, name, secret, known)
        if (running || busy()) { toast("Așteaptă terminarea testului pornit"); return }; ssh = link; LinkBook.put(this, Link("ssh", "SSH • ${t.first}", "USB Analyzer", { step }, { ssh === link && running }, { link.stop() }, null)); if (hard) effort = emptyList() else info = null
        start("Mă conectez…") { var got = ""; try { if (hard) { link.run(BoardRemote.effort, 100) { got = it; val k = BoardRemote.parse(it)["heat"].orEmpty().size - 1; say(if (k < 0) "Pornesc proba…" else if (k == 0) "Verific memoria…" else "Procesor la maximum: ${k * 5} din ${BoardRemote.SECONDS} s") }; effort = BoardRemote.effortFindings(BoardRemote.parse(got)) } else { info = BoardRemote.parse(link.run(BoardRemote.look, 30) { say("Citesc starea plăcii…") }) }; AppLog.note("PLACĂ", if (hard) "Probă de efort: ${effort.joinToString("; ") { it.title }}" else "Verificată prin rețea") }
            catch (e: BoardKeyException) { a.runOnUiThread { if (!closed) trust(e, slot, password, hard) } }
            catch (e: Throwable) { if (hard && "@@heat" in got) effort = BoardRemote.effortFindings(BoardRemote.parse(got)) else fault = BoardSsh.explain(e); AppLog.note("PLACĂ", "Rețea: ${e.javaClass.simpleName}") } finally { secret.fill(0) } } }
    private fun trust(e: BoardKeyException, slot: String, password: String, hard: Boolean) { TrDialog(a).setTitle(if (e.changed) "Cheia plăcii s-a schimbat" else "Prima conectare la această placă")
        .setMessage((if (e.changed) "Este normal dacă ai scris din nou cardul. Dacă nu ai schimbat nimic, nu continua: la această adresă poate răspunde alt aparat.\n\n" else "Parola nu a fost trimisă încă. Continuă numai dacă ești în rețeaua ta și adresa este a plăcii.\n\n") + "Amprenta cheii:\n${e.fingerprint}")
        .setNegativeButton("Renunță", null).setPositiveButton("Este placa mea") { _, _ -> prefs.edit().putString(slot, e.fingerprint).apply(); root?.postDelayed({ if (!closed) connect(password, hard) }, 200) }.show() }
}
