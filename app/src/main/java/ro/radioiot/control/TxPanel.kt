package ro.radioiot.control

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.media.*
import android.net.Uri
import android.os.*
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** HackRF transmitter for licensed amateurs. Armed for ten minutes at a time, amateur bands only, stops when the screen is left. */
class TxPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val usb: ((UsbDevice) -> Unit) -> Unit, private val stopLocal: () -> Unit) {
    companion object {
        const val MIC = 7971; const val IMAGE = 7972; const val WAV = 7973; const val ARM_MS = 600_000L
        @Volatile var draft: TxDraft? = null
    }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui)
    private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor()
    private val token = AtomicInteger(); @Volatile private var on = false; @Volatile private var closed = false
    private var kind = TxKind.VOICE; private var modulation = TxModulation.FM; private var vga = 0; private var tone: Double? = null
    private var pixels: IntArray? = null; private var bitmap: Bitmap? = null; private var source: Uri? = null; private var wav: FloatArray? = null; private var wavName = ""
    private var armedUntil = 0L; private var reception: SdrConfig? = null
    private lateinit var call: EditText; private lateinit var freq: EditText; private lateinit var band: TextView; private lateinit var options: LinearLayout; private lateinit var status: TextView; private lateinit var arm: CheckBox
    private lateinit var kinds: LinearLayout; private lateinit var plain: TextView; private lateinit var usual: LinearLayout; private var allKinds = false; private var shownKind: TxKind? = null
    private lateinit var amp: CheckBox; private lateinit var resume: CheckBox; private lateinit var limit: EditText; private lateinit var go: Button
    private var text: EditText? = null; private var number: EditText? = null; private var extra: EditText? = null; private var grid: EditText? = null; private var latch: CheckBox? = null; private var preview: ImageView? = null
    private var sstv = TxSignals.sstvModes.first(); private var aprsType = 0; private var ready: AprsPacket? = null; private var sat: SatTrack? = null; private var doppler: CheckBox? = null; private var drift: TextView? = null; private var linked: CheckBox? = null
    private val follow = object : Runnable { override fun run() { if (closed) return; pull(); showDrift(); main.postDelayed(this, 1000) } }

    fun close() { stop("Emisie oprită la închiderea ecranului"); closed = true; main.removeCallbacksAndMessages(null); io.shutdown() }
    val transmitting get() = on
    fun pause() = stop("Emisie oprită la părăsirea aplicației")
    fun notice(s: String) { if (!closed) status.text = s }

    fun render() {
        ui.put(root, ui.text("Emisie HackRF", 24f, true), 8)
        val d = draft; draft = null
        kind = d?.kind ?: runCatching { TxKind.valueOf(prefs.getString("txKind", "VOICE")!!) }.getOrDefault(TxKind.VOICE)
        modulation = d?.modulation ?: kind.fixed ?: runCatching { TxModulation.valueOf(prefs.getString("txMod", "FM")!!) }.getOrDefault(TxModulation.FM); tone = d?.tone
        ready = d?.packet; if (ready != null) aprsType = 3 else if (aprsType == 3) aprsType = 0
        vga = prefs.getInt("txVga", 0).coerceIn(0, 47); sat = d?.sat; main.removeCallbacks(follow); doppler = null; drift = null; linked = null
        val s = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10)) }; ui.put(root, s, 14); s.foldBy(ui.text("Ce trimiți", 18f, true).also { ui.put(s, it, 8) })
        kinds = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(s, kinds, 2); plain = ui.text("", 14f).apply { tag = "tx:plain" }; ui.put(s, plain, 8)
        options = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(s, options, 0)

        val c = ui.card(root, "Pe ce frecvență")
        call = form.field(prefs.getString("hamCall", a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE).getString("call", "").orEmpty().substringBefore('-')).orEmpty(), caps = true) { Station.setCall(a, it) }.apply { tag = "tx:call" }
        band = ui.text("", 13f)
        freq = form.field(d?.let { SdrTuning.mhz(it.hz) } ?: prefs.getString("txFreq", "145.500").orEmpty(), true) { prefs.edit().putString("txFreq", it).apply(); showBand() }.apply { tag = "tx:freq" }
        freq.textSize = 24f * AppTheme.scale / 100f; freq.typeface = Typeface.DEFAULT_BOLD; ui.labeled(c, "Frecvența de emisie (MHz)", freq); band.tag = "tx:band"; ui.put(c, band, 6)
        sat?.let { s -> doppler = TrCheck(a).apply { text = "Corecție Doppler continuă pentru ${s.name}"; isChecked = true; tag = "tx:doppler"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, _ -> showDrift() } }; ui.put(c, doppler!!, 2); s.link?.let { linked = TrCheck(a).apply { text = "Uplink legat de frecvența din receptorul SDR"; isChecked = true; tag = "tx:linked"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, _ -> pull(); showBand(); showDrift() } }; ui.put(c, linked!!, 2) }; drift = ui.text("", 14f).apply { fontFeatureSettings = "tnum"; tag = "tx:drift" }; ui.put(c, drift!!, 6); main.post(follow) }
        usual = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(c, usual, 2)
        ui.rows(c, listOf(ui.button("Ia din receptor", ButtonKind.NORMAL) { if (SdrPlayback.tuned > 0) freq.setText(SdrTuning.mhz(SdrPlayback.tuned)) else form.toast("Receptorul SDR nu a fost pornit") }.apply { tag = "tx:fromrx" }, ui.button("Canal / repetor", ButtonKind.NORMAL) { chooseChannel() }), 2)
        ui.put(c, ui.button("Toate frecvențele uzuale", ButtonKind.NORMAL) { choosePreset() }.apply { tag = "tx:spots" }, 6); ui.labeled(c, "Indicativul meu", call)

        val p = ui.card(root, "Câtă putere")
        val level = ui.text("", 16f, true).apply { tag = "tx:gain" }; fun show() { level.text = TxGuide.gain(vga) }; show(); ui.put(p, level, 2)
        ui.put(p, SeekBar(a).apply { max = 47; progress = vga; tag = "tx:vga"; minimumHeight = ui.dp(48); setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(b: SeekBar?) {}; override fun onStopTrackingTouch(b: SeekBar?) { prefs.edit().putInt("txVga", vga).apply() }; override fun onProgressChanged(b: SeekBar?, v: Int, u: Boolean) { vga = v; show() } }) }, 6)
        ui.put(p, ui.text("Începe de la minim și crește numai cât este nevoie. Puterea reală nu este măsurată; diferă mult cu frecvența.", 13f), 6)
        ui.put(p, ui.text("HackRF nu are filtre de armonici: pe antenă folosește un filtru trece-jos sau trece-bandă pentru banda aleasă, mai ales în HF și cu amplificator extern.", 13f).apply { setTextColor(AppTheme.palette.warn) }, 2)
        val more = ui.foldCard(root, "Durată, amplificator și calibrare", "tx-more")
        amp = TrCheck(a).apply { text = "Amplificator RF intern (aproximativ +11 dB)"; minHeight = ui.dp(48) }; ui.put(more, amp, 6)
        limit = form.field(prefs.getInt("txLimit", 180).toString(), true); ui.labeled(more, "Oprire automată după (secunde, maximum ${HackRfTx.MAX_SECONDS})", limit)
        resume = TrCheck(a).apply { text = "Reia recepția HackRF după emisie"; isChecked = true; minHeight = ui.dp(48) }; ui.put(more, resume, 6)
        val ppm = FreqCorrection.parse(prefs.getString("hackPpm", "0").orEmpty()); ui.put(more, ui.text(if (ppm == null) "Corecția PPM din SDR este invalidă; emisia este blocată până o corectezi." else if (ppm == 0.0) "HackRF necalibrat: la 14 MHz, 20 PPM înseamnă 280 Hz. Pentru WSPR, FT8 și QO-100 calibrează-l din SDR → Recepție." else "Corecție HackRF: ${String.format(Locale.US, "%+.2f", ppm)} PPM, din SDR → Recepție.", 13f).apply { tag = "tx:ppm" }, 6)

        arm = TrCheck(a).apply { text = "Sunt autorizat pentru banda și puterea aceasta, iar antena și filtrul (sau sarcina artificială) sunt potrivite. Valabil 10 minute."; tag = "tx:arm"; minHeight = ui.dp(56)
            setOnCheckedChangeListener { _, v -> main.removeCallbacks(disarm); armedUntil = if (v) SystemClock.elapsedRealtime() + ARM_MS else 0; if (v) main.postDelayed(disarm, ARM_MS) else if (on) stop("Emisie oprită") } }
        footer.removeAllViews(); status = ui.text("Pregătit. Nu se emite.", 14f, true).apply { tag = "tx:status"; maxLines = 3 }; ui.put(footer, arm, 2); ui.put(footer, status, 4)
        val row = LinearLayout(a); go = ui.button("", ButtonKind.PRIMARY) { if (kind != TxKind.VOICE || latch?.isChecked == true) { if (on && kind == TxKind.VOICE) stop("Emisie oprită") else start() } }.apply { tag = "tx:start"; textSize = 16f }
        go.setOnTouchListener { v, e -> if (kind != TxKind.VOICE || latch?.isChecked == true) return@setOnTouchListener false
            when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { v.isPressed = true; v.parent.requestDisallowInterceptTouchEvent(true); start() }; MotionEvent.ACTION_UP -> { v.isPressed = false; v.performClick(); stop("Emisie oprită") }; MotionEvent.ACTION_CANCEL -> { v.isPressed = false; stop("Emisie oprită") } }; true }
        row.addView(go, LinearLayout.LayoutParams(0, ui.dp(64), 2f)); row.addView(ui.button("STOP", ButtonKind.DANGER) { stop("Emisie oprită") }.apply { tag = "tx:stop" }, LinearLayout.LayoutParams(0, ui.dp(64), 1f)); ui.put(footer, row, 0); footer.visibility = View.VISIBLE
        showBand(); showOptions(d?.text)
    }
    private val disarm = Runnable { if (!closed) arm.isChecked = false }
    private fun link() = sat?.link?.takeIf { linked?.isChecked == true }
    /** Through an inverting transponder a USB signal comes down reversed, so digital modes go up as LSB. */
    private fun sent() = if (link()?.inverting == true && kind.fixed == TxModulation.USB) TxModulation.LSB else modulation
    private fun occupied() = TxModulator.occupied(sent(), 2500.0)
    /** While not transmitting, the uplink follows the receiver. A CW carrier lands 700 Hz above the dial, where it can be heard in USB. */
    private fun pull() {
        val b = link() ?: return; if (on || !SdrPlayback.snapshot.active || SdrPlayback.tuned !in b.dial) return
        val hz = b.up(SdrPlayback.tuned + if (kind == TxKind.CW) LinearBand.CW_PITCH else 0); if (PanelForm.mhz(freq.text.toString()) != hz) freq.setText(SdrTuning.mhz(hz))
    }
    private fun linkRefusal(hz: Long): String? { val b = link() ?: return null; return if (sent() == TxModulation.FM || sent() == TxModulation.AM) "Pe transponder liniar se emite numai SSB, CW sau digital îngust, nu FM ori AM." else if (!b.holds(hz, occupied())) "Uplinkul iese din banda transponderului." else null }
    private fun showBand() { val hz = PanelForm.mhz(freq.text.toString()); band.text = if (hz == null) "Frecvență invalidă" else linkRefusal(hz) ?: occupied().let { HamBands.refusal(hz + it.first, hz + it.last) } ?: "Banda de ${HamBands.of(hz)!!.name}: ${HamBands.of(hz)!!.range().replace('.', ',')}"; if (::go.isInitialized) showGo() }

    private fun showDrift() {
        val s = sat ?: return; val t = drift ?: return; val hz = PanelForm.mhz(freq.text.toString()); val now = System.currentTimeMillis(); val up = s.elevation(now)
        t.text = if (hz == null) "Frecvență invalidă" else if (doppler?.isChecked != true) "Fără corecție: emisie pe ${SdrTuning.mhz(hz)} MHz" else s.transmit(now, hz).let { "Acum: ${String.format(Locale.US, "%+.0f", it)} Hz • emisie pe ${SdrTuning.mhz(hz + Math.round(it))} MHz" } + String.format(Locale.US, "\nElevație %.0f°%s", up, if (up <= 0) " • sub orizont" else "")
    }

    private fun choose(k: TxKind) { if (k == kind || on) return; kind = k; kind.fixed?.let { modulation = it }; prefs.edit().putString("txKind", kind.name).apply(); showOptions(null) }
    private fun showKinds() {
        kinds.removeAllViews(); val at = TxGuide.of(kind); if (TxGuide.all.indexOf(at) >= TxGuide.FEW) allKinds = true
        val l = (if (allKinds) TxGuide.all else TxGuide.all.take(TxGuide.FEW)).map { k -> ui.chip(k.name, k === at) { choose(k.kind) }.apply { tag = "tx:kind:${k.kind.name}" } }
        ui.rows(kinds, if (allKinds) l else l + ui.chip("Altele…") { allKinds = true; showKinds() }.apply { tag = "tx:kinds" }, 3, 2); plain.text = at.plain
        usual.removeAllViews(); val f = TxGuide.spots(kind); if (sat == null && f.isNotEmpty()) { ui.put(usual, ui.text("Frecvențe uzuale pentru ${at.name}", 13f), 2)
            ui.rows(usual, f.map { x -> ui.chip(TxGuide.label(x), PanelForm.mhz(freq.text.toString()) == x.hz) { if (!on) { modulation = TxGuide.modulation(x); freq.setText(SdrTuning.mhz(x.hz)); showOptions(null) } }.apply { tag = "tx:spot:${x.hz}" } }, 3, 2) }
    }
    private fun showOptions(preset: String?) {
        showKinds()
        val o = options; val keep = preset ?: text?.text?.toString()?.takeIf { shownKind == kind }; shownKind = kind; o.removeAllViews(); text = null; number = null; extra = null; grid = null; latch = null; preview = null
        val my = call.text.toString().trim().uppercase(Locale.ROOT).ifBlank { "INDICATIV" }; val loc = prefs.getString("hamLocator", "").orEmpty()
        if (kind.fixed == null) { val m = listOf(TxModulation.FM, TxModulation.USB, TxModulation.LSB, TxModulation.AM); if (modulation !in m) modulation = TxModulation.FM
            val chips = ArrayList<Button>(); m.forEach { x -> chips.add(ui.chip(x.label, x == modulation) { modulation = x; prefs.edit().putString("txMod", x.name).apply(); chips.forEachIndexed { i, b -> ui.mark(b, m[i] == x) }; showBand() }) }; ui.rows(o, chips, 4) }
        fun message(label: String, default: String, lines: Int = 2) { text = form.field(preset ?: keep?.takeIf { it.isNotBlank() } ?: default, lines = lines).apply { tag = "tx:text" }; ui.labeled(o, label, text!!) }
        when (kind) {
            TxKind.VOICE -> { val tones = listOf("Fără ton") + TxSignals.ctcss.map { "%.1f Hz".format(Locale.US, it) }; ui.labeled(o, "CTCSS (numai FM)", form.spinner(tones, tone?.let { TxSignals.ctcss.indexOf(it) + 1 } ?: 0) { tone = if (it == 0) null else TxSignals.ctcss[it - 1] })
                latch = TrCheck(a).apply { text = "PTT prin apăsare scurtă, fără menținere"; minHeight = ui.dp(48); setOnCheckedChangeListener { _, _ -> showGo() } }; ui.put(o, latch!!); ui.put(o, ui.text("Nu se aude recepția cât timp emiți. Anunță-ți indicativul.", 12f), 0) }
            TxKind.CW -> { message("Text", "CQ CQ CQ DE $my $my K"); number = form.field("18", true); ui.labeled(o, "Viteză (cuvinte pe minut)", number!!) }
            TxKind.RTTY, TxKind.PSK31 -> { message("Text", "CQ CQ CQ de $my $my $my pse k", 3); if (kind == TxKind.PSK31) { number = form.field("1000", true); ui.labeled(o, "Ton audio (Hz)", number!!) } else ui.put(o, ui.text("Frecvența afișată este cea USB; mark se află la +2295 Hz, space la +2125 Hz.", 12f)) }
            TxKind.FT8, TxKind.FT4 -> { message("Mesaj", "CQ $my ${loc.take(4)}".trim(), 1); number = form.field("1500", true); ui.labeled(o, "Ton audio (Hz)", number!!); ui.put(o, ui.text("Emisia așteaptă începutul intervalului de ${if (kind == TxKind.FT8) "15" else "7,5"} s. Ora telefonului trebuie să fie exactă la sub o secundă. Un singur mesaj la fiecare apăsare.", 12f)) }
            TxKind.WSPR -> { grid = form.field(loc.take(4), caps = true); extra = form.field("10", true); form.pair(o, "Locator (4 caractere)", grid!!, "Putere declarată (dBm)", extra!!); number = form.field("1500", true); ui.labeled(o, "Ton audio (Hz)", number!!); ui.put(o, ui.text("Durează 111 s și pornește la minut par. Eroarea de frecvență a HackRF fără TCXO poate depăși fereastra WSPR de 200 Hz.", 12f)) }
            TxKind.APRS -> if (aprsType == 3 && ready != null) { val p = ready!!; val m = AprsProtocol.readMessage(p.info)
                ui.put(o, ui.text((if (m != null) "Mesaj către ${m.to}: „${m.text}”" else "Poziția ta și comentariul") + "\nDe la: ${p.source} • cale: ${p.path.joinToString(",").ifBlank { "direct" }}\n\nPachetul vine din pagina APRS. După emisie, Înapoi te duce la APRS.", 14f).apply { tag = "tx:packet" }, 4)
                ui.put(o, ui.button("Scriu alt pachet") { ready = null; aprsType = 0; showOptions(null) }, 4) }
            else { val types = listOf("Poziție din locator", "Stare", "Mesaj"); ui.labeled(o, "Tip pachet", form.spinner(types, aprsType) { if (it != aprsType) { aprsType = it; showOptions(null) } }); message(if (aprsType == 0) "Comentariu" else "Text", "", 1); if (aprsType == 2) { grid = form.field("", caps = true); ui.labeled(o, "Destinatar", grid!!) }
                extra = form.field("WIDE1-1", caps = true); ui.labeled(o, "Cale (gol = direct; ARISS pentru satelit)", extra!!) }
            TxKind.SSTV -> { ui.labeled(o, "Mod SSTV", form.spinner(TxSignals.sstvModes.map { "${it.label} • ${Math.round(it.lineMs * it.height / (if (it.pair) 2 else 1) / 1000)} s" }, TxSignals.sstvModes.indexOf(sstv)) { val m = TxSignals.sstvModes[it]; if (m != sstv) { sstv = m; loadImage() } })
                ui.put(o, ui.button("Alege imaginea") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), IMAGE) }); preview = ImageView(a).apply { adjustViewBounds = true; maxHeight = ui.dp(260); setImageBitmap(bitmap); contentDescription = "Imaginea SSTV pregătită" }; ui.put(o, preview!!); ui.put(o, ui.text("Indicativul este scris automat pe imagine.", 12f)) }
            TxKind.WAV -> { ui.put(o, ui.button("Alege fișier WAV") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), WAV) }); ui.put(o, ui.text(if (wav == null) "Niciun fișier ales (PCM16, 8–96 kHz)." else "$wavName • ${wav!!.size / 48000} s", 13f)); ui.put(o, ui.text("Pentru mesaje proprii, CQ înregistrat sau moduri digitale create în alt program. Nu transmite muzică sau emisiuni.", 12f)) }
            TxKind.DTMF -> message("Taste", "", 1)
            TxKind.TONE, TxKind.CARRIER -> { number = form.field("5", true); ui.labeled(o, "Durată (secunde, maximum 30)", number!!) }
        }
        showBand(); showGo()
    }
    private fun showGo() { go.text = if (on) "SE EMITE" else TxGuide.button(kind, PanelForm.mhz(freq.text.toString()), latch?.isChecked == true) }

    private fun choosePreset() { val l = HamBands.spots.filter { it.tx != null }
        TrDialog(a).setTitle("Frecvențe uzuale").setItems(l.map { "${HamBands.mhz(it.hz)} • ${it.name}" }.toTypedArray()) { _, i -> val s = l[i]; kind = s.tx!!; modulation = TxGuide.modulation(s); draft = TxDraft(s.hz, kind, modulation); redraw() }.setNegativeButton("Închide", null).show() }
    private fun chooseChannel() {
        val l = runCatching { ChannelCsv.read(a.getSharedPreferences("radio_channels", Activity.MODE_PRIVATE).getString("csv", "").orEmpty()).channels }.getOrDefault(emptyList()).filter { it.duplex != "off" && it.mode in listOf("FM", "NFM", "AM", "USB", "LSB") }
        if (l.isEmpty()) { form.toast("Importă întâi canale sau repetoare (CSV CHIRP) în Radio Manager"); return }
        TrDialog(a).setTitle("Canale din Radio Manager").setItems(l.map { "${it.name.ifBlank { "Canal ${it.number}" }} • ${HamBands.mhz(it.hz)} ${it.duplex}${if (it.duplex.isEmpty()) "" else HamBands.mhz(it.offset)}" }.toTypedArray()) { _, i -> draft = channelDraft(l[i]); redraw() }.setNegativeButton("Închide", null).show()
    }
    private fun redraw() { stop(null); root.removeAllViews(); render() }

    private fun stop(message: String?) { val was = on; token.incrementAndGet(); on = false; if (closed) return; if (was) a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); if (::go.isInitialized) showGo(); if (was && message != null) { status.text = message; AppLog.event(a, "TX", message) } }
    private fun refuse(s: String) { status.text = s; AppLog.event(a, "TX", s) }

    private fun start() {
        if (on) return
        if (!arm.isChecked || SystemClock.elapsedRealtime() > armedUntil) { refuse("Bifează întâi confirmarea de mai sus."); return }
        val own = call.text.toString().trim().uppercase(Locale.ROOT); if (!VaraClient.validCall(own.substringBefore('/'))) { refuse("Completează indicativul tău."); return }
        pull(); val hz = PanelForm.mhz(freq.text.toString()) ?: run { refuse("Frecvență invalidă."); return }; linkRefusal(hz)?.let { refuse(it); return }
        val seconds = limit.text.toString().toIntOrNull() ?: 0; val ppm = FreqCorrection.parse(prefs.getString("hackPpm", "0").orEmpty()) ?: run { refuse("Corecția HackRF din SDR trebuie să fie între -100 și 100 PPM."); return }
        val plan = HackRfTx.Plan(hz, sent(), vga, amp.isChecked, seconds, if (kind == TxKind.VOICE && modulation == TxModulation.FM) tone else null, kind == TxKind.VOICE, ppm = ppm, sat = sat.takeIf { doppler?.isChecked == true })
        plan.refusal()?.let { refuse(it); return }
        prefs.edit().putInt("txLimit", seconds).apply()
        if (kind == TxKind.VOICE && a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { refuse("Permite accesul la microfon, apoi apasă din nou."); a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC); return }
        val make: () -> FloatArray? = try { signal(own) } catch (e: Exception) { refuse(e.message ?: "Date invalide"); return }
        val manager = a.getSystemService(UsbManager::class.java)
        if (manager.deviceList.values.none { HackRfRx.matches(it) }) { refuse("HackRF nedetectat. Pe PortaPack alege întâi HackRF în meniul lui."); return }
        val before = token.get(); val asked = manager.deviceList.values.first { HackRfRx.matches(it) }.let { manager.hasPermission(it) }
        usb { device -> if (closed) return@usb; if (!asked) { refuse("Acces USB acordat. Apasă din nou pentru emisie."); return@usb }; if (token.get() == before) transmit(manager, device, plan, make) }
    }
    /** Validates the form on the main thread and returns the slower generator. Null audio means live microphone. */
    private fun signal(own: String): () -> FloatArray? {
        val s = text?.text?.toString().orEmpty().trim(); val n = number?.text?.toString()?.replace(',', '.')?.toDoubleOrNull() ?: 0.0; val e = extra?.text?.toString().orEmpty().trim().uppercase(Locale.ROOT); val g = grid?.text?.toString().orEmpty().trim().uppercase(Locale.ROOT)
        return when (kind) {
            TxKind.VOICE -> ({ null }); TxKind.CW -> ({ TxSignals.cw(s, n.toInt()) })
            TxKind.RTTY -> { require(s.isNotEmpty()) { "Mesaj gol" }; { TxSignals.rtty(s) } }; TxKind.PSK31 -> { require(s.isNotEmpty()) { "Mesaj gol" }; { TxSignals.psk31(s, n) } }
            TxKind.FT8, TxKind.FT4 -> { Ft8Encoder.pack(s); require(own.substringBefore('/') in s.uppercase(Locale.ROOT)) { "Mesajul trebuie să conțină indicativul tău" }; val ft4 = kind == TxKind.FT4; { Ft8Encoder.audio(s, ft4, n) } }
            TxKind.WSPR -> { val dbm = e.toIntOrNull() ?: error("Putere WSPR invalidă"); TxSignals.wsprSymbols(own, g, dbm); { TxSignals.wspr(own, g, dbm, n) } }
            TxKind.APRS -> if (aprsType == 3 && ready != null) { val p = ready!!; require(p.source.substringBefore('-') == own.substringBefore('/')) { "Pachetul este semnat ${p.source}, dar indicativul de aici este $own" }; val frame = AprsProtocol.encode(p); { TxSignals.afsk1200(frame) } }
            else { val aprs = a.getSharedPreferences("aprs_settings", Activity.MODE_PRIVATE).getString("call", "").orEmpty().uppercase(Locale.ROOT); val from = if (aprs.substringBefore('-') == own) aprs else own; require(AprsProtocol.validCall(from)) { "Indicativ APRS invalid" }
                val info = when (aprsType) { 0 -> { val l = prefs.getString("hamLocator", "").orEmpty(); require(HamMath.validLocator(l)) { "Completează locatorul în Unelte radioamator" }; val (y, x) = HamMath.center(l); AprsProtocol.beacon(y, x, '/', '-', TxSignals.ascii(s).take(43)) }; 1 -> { require(s.isNotEmpty()) { "Mesaj gol" }; ">" + TxSignals.ascii(s).take(62) }; else -> AprsProtocol.message(g, TxSignals.ascii(s), (System.currentTimeMillis() / 1000 % 1000).toString()) }
                val frame = AprsProtocol.encode(AprsPacket(from, "APRS", e.split(',', ' ').filter { it.isNotBlank() }, info)); { TxSignals.afsk1200(frame) } }
            TxKind.SSTV -> { val p = pixels ?: error("Alege întâi imaginea"); val m = sstv; { TxSignals.sstv(m, p) } }
            TxKind.WAV -> { val w = wav ?: error("Alege întâi fișierul WAV"); { w } }; TxKind.DTMF -> ({ TxSignals.dtmf(s) })
            TxKind.TONE, TxKind.CARRIER -> { require(n in 1.0..30.0) { "Durată între 1 și 30 de secunde" }; if (kind == TxKind.TONE) ({ TxSignals.tone(1000.0, n) }) else ({ FloatArray((n * 48000).toInt()) { 1f } }) }
        }
    }
    private fun transmit(manager: UsbManager, device: UsbDevice, plan: HackRfTx.Plan, make: () -> FloatArray?) {
        val id = token.incrementAndGet(); on = true; showGo(); a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON); status.text = "Pregătesc semnalul…"
        val what = kind; val packet = ready.takeIf { kind == TxKind.APRS && aprsType == 3 }; val active = { on && token.get() == id && !closed }; val again = SdrPlayback.snapshot.takeIf { it.active && it.config?.source == "hack" }?.config
        if (again != null) reception = again.copy(hz = if (SdrPlayback.tuned > 0) SdrPlayback.tuned else again.hz)
        stopLocal(); if (again != null) SdrPlayback.stop(a)
        fun say(s: String) = main.post { if (!closed && token.get() == id) status.text = s }
        io.execute {
            var mic: AudioRecord? = null
            val result = runCatching {
                val end = System.nanoTime() + 4_000_000_000L; if (again != null) { while (SdrPlayback.snapshot.active && System.nanoTime() < end) Thread.sleep(20); Thread.sleep(250) }
                val audio = make()
                if (audio != null) { require(audio.size / 48000 <= plan.maxSeconds) { "Semnalul durează ${audio.size / 48000} s, peste limita de ${plan.maxSeconds} s" }
                    val slot = when (what) { TxKind.FT8 -> 15000L; TxKind.FT4 -> 7500L; TxKind.WSPR -> 120000L; else -> 0L }
                    if (slot > 0) { val now = System.currentTimeMillis(); val at = (now / slot + 1) * slot + (if (what == TxKind.WSPR) 1000 else 500) - 150; while (active() && System.currentTimeMillis() < at) { say("Aștept intervalul: ${(at - System.currentTimeMillis()) / 1000 + 1} s"); Thread.sleep(minOf(200L, maxOf(1L, at - System.currentTimeMillis()))) } } }
                var next: () -> FloatArray?
                if (audio == null) {
                    val min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT); require(min > 0) { "Microfon indisponibil la 48 kHz" }
                    @Suppress("MissingPermission") val r = AudioRecord(MediaRecorder.AudioSource.MIC, 48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 19200)); mic = r; require(r.state == AudioRecord.STATE_INITIALIZED) { "Microfon indisponibil" }; r.startRecording()
                    val pcm = ShortArray(960); val voice = VoiceLevel(); next = { val n = r.read(pcm, 0, pcm.size); check(n > 0) { "Microfon întrerupt" }; voice.process(pcm, n) }
                } else { var at = 0; next = { if (at >= audio.size) null else audio.copyOfRange(at, minOf(at + 960, audio.size)).also { at += 960 } } }
                if (!active()) 0.0 else { AppLog.event(a, "TX", "Pornire ${what.label}, ${SdrTuning.mhz(plan.hz)} MHz, ${plan.modulation.label}, gain ${plan.vga} dB, amplificator ${if (plan.amp) "pornit" else "oprit"}, corecție ${plan.ppm} PPM${plan.sat?.let { ", Doppler ${it.name}" }.orEmpty()}"); var shown = -1
                    HackRfTx.run(manager, device, plan, active, next) { t -> if (t.toInt() != shown) { shown = t.toInt(); say("SE EMITE • ${SdrTuning.mhz(plan.hz)} MHz • $shown s" + if (audio != null) " din ${audio.size / 48000}" else "") } } }
            }
            mic?.let { m -> runCatching { m.stop() }; m.release() }
            val message = result.fold({ "Emisie încheiată: ${String.format(Locale.US, "%.1f", it)} s trimise prin USB. Nivelul RF nu este măsurat." }, { "Emisie eșuată: ${it.message}" }); AppLog.event(a, "TX", message)
            main.post {
                if (packet != null && result.getOrDefault(0.0) > 0.0 && active()) SdrAprs.sent(a, packet)
                if (closed) return@post
                if (token.get() == id) { on = false; a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
                if (!on) { status.text = message; showGo(); val back = reception; reception = null; if (back != null && resume.isChecked) runCatching { SdrPlayback.start(a, back) }.onFailure { status.text = "$message Recepția nu a fost reluată: ${it.message}" } }
            }
        }
    }

    fun permissionResult(request: Int) { if (request == MIC && !closed) status.text = if (a.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) "Microfon permis. Apasă din nou pentru emisie." else "Fără microfon nu se poate emite voce." }
    fun fileResult(request: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return
        if (request == IMAGE) { source = uri; loadImage(); return }
        io.execute { val r = runCatching { a.contentResolver.openInputStream(uri)?.use { AudioWav.read(it.buffered()) }?.let { (p, rate) -> TxSignals.fromPcm(if (rate == 48000) p else AudioWav.resample(p, rate)) } ?: error("Fișier indisponibil") }
            main.post { if (!closed) r.onSuccess { wav = it; wavName = uri.lastPathSegment.orEmpty().substringAfterLast('/').take(60); showOptions(null) }.onFailure { status.text = "WAV: ${it.message}" } } }
    }
    private fun loadImage() {
        val uri = source ?: return; val m = sstv; val id = call.text.toString().trim().uppercase(Locale.ROOT)
        io.execute { val r = runCatching {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }; a.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, b) }; require(b.outWidth > 0) { "Imagine nerecunoscută" }
            val o = BitmapFactory.Options().apply { inSampleSize = 1; while (b.outWidth / (inSampleSize * 2) >= m.width && b.outHeight / (inSampleSize * 2) >= m.height) inSampleSize *= 2 }
            val src = a.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) } ?: error("Imagine nerecunoscută")
            val out = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.ARGB_8888); val c = Canvas(out); c.drawColor(Color.BLACK); val k = maxOf(m.width.toFloat() / src.width, m.height.toFloat() / src.height)
            c.drawBitmap(src, Matrix().apply { setScale(k, k); postTranslate((m.width - src.width * k) / 2, (m.height - src.height * k) / 2) }, Paint(Paint.FILTER_BITMAP_FLAG)); src.recycle()
            val size = m.height / 11f; val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = Typeface.DEFAULT_BOLD; style = Paint.Style.STROKE; strokeWidth = size / 6; color = Color.BLACK }; c.drawText(id, size / 2, size * 1.2f, p); p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawText(id, size / 2, size * 1.2f, p)
            val px = IntArray(m.width * m.height); out.getPixels(px, 0, m.width, 0, 0, m.width, m.height); out to px }
            main.post { if (!closed && m == sstv) r.onSuccess { (b, p) -> bitmap = b; pixels = p; preview?.setImageBitmap(b); status.text = "Imagine pregătită pentru ${m.label}" }.onFailure { status.text = "Imagine: ${it.message}" } } }
    }
}
/** Transmit side of a CHIRP channel: repeater shift and CTCSS. */
fun channelDraft(c: RadioChannel): TxDraft {
    val hz = when (c.duplex) { "+" -> c.hz + c.offset; "-" -> c.hz - c.offset; "split" -> c.offset; else -> c.hz }
    val row = ChannelCsv.row(c); val kind = row["Tone"]; val sent = if (kind == "TSQL") "cToneFreq" else if (kind == "Tone" || kind == "Cross" && row["CrossMode"].orEmpty().startsWith("Tone->")) "rToneFreq" else null
    val tone = sent?.let { row[it] }?.toDoubleOrNull()?.takeIf { it in TxSignals.ctcss }
    return TxDraft(hz, TxKind.VOICE, when (c.mode) { "USB" -> TxModulation.USB; "LSB" -> TxModulation.LSB; "AM" -> TxModulation.AM; else -> TxModulation.FM }, tone = tone)
}
