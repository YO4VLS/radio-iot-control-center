package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.bluetooth.BluetoothManager
import android.content.*
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.*
import android.view.*
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors
import kotlin.math.*

/** One satellite chosen in the satellites page, with everything a pass needs. */
class PassPlan(val id: Int, val name: String, val orbit: Sgp4, val place: Pair<Double, Double>, val down: Long, val up: Long?, val tone: Double?, val band: LinearBand?) {
    val linear get() = band != null
    fun track() = SatTrack(name, down, orbit, place.first, place.second, band)
    fun sides(): Triple<SatTrack, RigSide, RigSide?> { val b = band; return if (b != null) Triple(track(), RigSide(down, RigMode.USB), RigSide(b.up(down), if (b.uplink == TxModulation.LSB) RigMode.LSB else RigMode.USB)) else Triple(track(), RigSide(down, RigMode.FM), up?.let { RigSide(it, RigMode.FM, tone) }) }
}

/** A pass from beginning to end on one page: receiver and station with Doppler, where to turn the antenna, the strength and the talk button. */
class PassPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val receiver: (Boolean, Long, RxMode) -> String?, private val open: (String) -> Unit) {
    companion object { var plan: PassPlan? = null; const val BLE = 8171; const val MIC = 8172; private var ptt: ((Boolean) -> Unit)? = null
        /** Buttons of a headset arrive through the media session of the receiver. Returns true when the talk button took them. */
        fun headset(): Boolean { val f = ptt ?: return false; f(true); return true } }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val parts = AprsPage(a, ui); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false
    private val prefs = a.getSharedPreferences("radio_iot", Context.MODE_PRIVATE); private val lab = a.getSharedPreferences("antenna_lab", Context.MODE_PRIVATE)
    private val sensor = AimSensor(a) { aimed() }; private val smooth = AntennaAim.Smooth(); private var aim: AntennaAim.Aim? = null; private var drawn = 0L; private var declination = 0.0; private var expected = 0.0
    private var pass: SatPass? = null; private var searched = 0L; private val score = PassScore(); private var last = 0L; private var wasUp = false
    private var rig: RigSession? = null; private var allow = false; private var pressed = false; private var usbPending: UsbDevice? = null; private var listening = false
    private lateinit var head: TextView; private lateinit var time: TextView; private lateinit var advice: TextView; private lateinit var compass: LabCompass; private lateinit var numbers: TextView; private lateinit var level: ProgressBar; private lateinit var levelText: TextView; private lateinit var warn: TextView
    private lateinit var report: TextView; private lateinit var reportCard: LinearLayout; private lateinit var state: TextView; private lateinit var go: Button; private lateinit var talk: Button; private lateinit var stationText: TextView; private lateinit var connect: Button; private lateinit var fields: LinearLayout; private lateinit var allowBox: CheckBox; private lateinit var calText: TextView
    private val clock = SimpleDateFormat("HH:mm", Locale.ROOT)
    private val tick = object : Runnable { override fun run() { if (closed) return; ui.action("Trecere") { live() }; main.postDelayed(this, 500) } }
    private val action = a.packageName + ".PASS_USB"
    private val usbReceiver = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action != action || closed) return; val d = usbPending ?: return; usbPending = null; if (a.getSystemService(UsbManager::class.java).hasPermission(d)) begin(RigSession.Place.Usb(d)) else say("Accesul la USB nu a fost permis.") } }

    fun close() { if (closed) return; LinkBook.drop(this); hold(false); hush(); closed = true; a.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; ptt = null; rig?.close(); rig = null; sensor.stop(); main.removeCallbacksAndMessages(null); io.shutdownNow(); runCatching { a.unregisterReceiver(usbReceiver) }; a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    /** With the page out of sight nobody holds the button. */
    fun pause() { hold(false); sensor.stop() }
    fun resume() { if (!closed && plan != null) sensor.start() }
    private fun say(s: String) { if (::stationText.isInitialized) stationText.text = s }
    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
    private fun put(t: TextView, s: String) { if (t.text.toString() != s) t.text = s }
    private fun hz(v: Long) = SdrTuning.mhz(v).replace('.', ',') + " MHz"
    private fun set(k: String) = lab.getFloat(k, 0f).toDouble()

    fun render() {
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(usbReceiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(usbReceiver, IntentFilter(action))
        ui.put(root, ui.text("Ascultă trecerea", 24f, true), 8); val p = plan
        if (p == null) { val c = ui.card(root, "Niciun satelit ales"); ui.put(c, ui.text("Alege satelitul în pagina Sateliți, apoi apasă „Ascultă trecerea”.", 15f)); ui.put(c, ui.button("Deschide Sateliți", ButtonKind.PRIMARY) { open("Sateliți și QO-100") }.apply { tag = "pass:choose" }); return }
        a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Turning the antenna must not rebuild the page and drop the station.
        a.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED; val g = GeomagneticField(p.place.first.toFloat(), p.place.second.toFloat(), 0f, System.currentTimeMillis()); declination = g.declination.toDouble(); expected = g.fieldStrength / 1000.0
        val c = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14)) }; ui.put(root, c, 14)
        head = ui.text("${p.name} · ${SatGuide.mhz(p.down)} MHz", 15f, true).apply { tag = "pass:head" }; ui.put(c, head, 2); time = ui.text("Se calculează…", 22f, true).apply { tag = "pass:time"; fontFeatureSettings = "tnum" }; ui.put(c, time, 6)
        advice = ui.text("", 28f, true).apply { tag = "pass:advice"; gravity = Gravity.CENTER; minLines = 2; setTextColor(ui.accent) }; ui.put(c, advice, 4); compass = LabCompass(a, ui).apply { tag = "pass:compass"; contentDescription = "Direcția antenei și a satelitului" }; ui.put(c, compass, 6)
        numbers = ui.text("", 14f).apply { tag = "pass:numbers"; fontFeatureSettings = "tnum" }; ui.put(c, numbers, 8); levelText = ui.text("", 14f, true).apply { tag = "pass:level"; fontFeatureSettings = "tnum" }; ui.put(c, levelText, 2); level = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 80; minimumHeight = ui.dp(14) }; ui.put(c, level, 4)
        warn = ui.text("", 13.5f).apply { tag = "pass:warn"; setTextColor(AppTheme.palette.warn) }; ui.put(c, warn, 0)
        reportCard = ui.card(root, "Cum a fost trecerea"); report = ui.text("", 15f).apply { tag = "pass:report" }; ui.put(reportCard, report); show(reportCard, false)
        val k = ui.card(root, "Păstrează trecerea"); fun box(t: String, key: String, on: Boolean, go: (Boolean) -> Unit) = TrCheck(a).apply { text = t; tag = key; isChecked = on; minHeight = ui.dp(48); setTextColor(ui.fg); setOnCheckedChangeListener { _, v -> go(v) } }
        ui.put(k, box("Înregistrează trecerea întreagă", "pass:record", recording()) { prefs.edit().putBoolean("passRecord", it).apply(); if (!it && RxRecorder.active) RxRecorder.stop() }, 0)
        if (!p.linear) ui.put(k, box("Prinde și salvează singur imaginile SSTV", "pass:sstv", prefs.getBoolean("passSstv", true)) { prefs.edit().putBoolean("passSstv", it).apply(); if (listening || !it) SstvAuto.set(a, it) }, 0)
        keepText = ui.text("", 13.5f).apply { tag = "pass:keep" }; ui.put(k, keepText, 4); ui.put(k, ui.button("Deschide înregistrările", ButtonKind.NORMAL) { open("Înregistrări și spațiu") }.apply { tag = "pass:library" }, 0)
        station(p); calibration()
        footer.removeAllViews(); state = ui.text("", 13.5f).apply { tag = "pass:state"; maxLines = 2; fontFeatureSettings = "tnum" }; ui.put(footer, state, 4)
        talk = ui.button("Ține apăsat și vorbește", ButtonKind.DANGER) {}.apply { tag = "pass:ptt"; minHeight = ui.dp(64); textSize = 17f * AppTheme.scale / 100f; visibility = View.GONE
            @SuppressLint("ClickableViewAccessibility") val touch = View.OnTouchListener { v, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { v.isPressed = true; hold(true) }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; hold(false) } }; true }; setOnTouchListener(touch) }; ui.put(footer, talk, 6)
        go = ui.button("", ButtonKind.PRIMARY) { listen() }.apply { tag = "pass:listen"; minHeight = ui.dp(56); textSize = 16f * AppTheme.scale / 100f }; ui.put(footer, go, 0); show(footer, true)
        search(); sensor.start(); main.post(tick)
    }
    private fun search() { val p = plan ?: return; searched = System.currentTimeMillis(); io.execute { val r = runCatching { SatMath.passes(p.orbit, System.currentTimeMillis() - 20 * 60_000L, 48, p.place.first, p.place.second, 3.0).firstOrNull { it.end > System.currentTimeMillis() } }; main.post { if (!closed) { pass = r.getOrNull(); if (pass == null) put(time, "Nicio trecere în 48 de ore") } } } }

    private lateinit var keepText: TextView; private var recorded = 0L
    private fun recording() = prefs.getBoolean("passRecord", true)
    /** Starts by itself once per pass, when there is something to hear; it ends at the set of the satellite even with the page closed. */
    private fun record(now: Long, up: Boolean) { val p = plan ?: return; val q = pass; if (!listening) recorded = 0
        if (up && q != null && listening && recording() && !RxRecorder.active && recorded != q.start) { recorded = q.start; try { RxRecorder.start(a, "Trecere ${p.name}", q.end + 5000) } catch (e: Exception) { form.toast(e.message ?: "Înregistrarea nu a pornit") } }
        put(keepText, listOfNotNull(if (RxRecorder.active) "● Se înregistrează: ${SatGuide.span((RxRecorder.seconds * 1000).toLong())}" else if (RxRecorder.last.isNotEmpty()) RxRecorder.last else if (recording()) "Înregistrarea pornește singură când satelitul răsare și receptorul merge." else null, SstvAuto.status.takeIf { SstvAuto.on && it.isNotEmpty() }?.let { "SSTV: $it" }).joinToString("\n")) }
    /** Receiver with the correction inside it. */
    private fun listen() { val p = plan ?: return
        if (SdrPlayback.snapshot.active && listening) { listening = false; receiver(false, 0, RxMode.NFM); return }
        SdrPlayback.track = p.track(); val why = receiver(true, p.down, if (p.linear) RxMode.USB else RxMode.NFM); if (why != null) form.toast(why) else { listening = true; if (!p.linear && prefs.getBoolean("passSstv", true)) SstvAuto.set(a, true) }
    }
    private fun look(now: Long): Look? = plan?.let { p -> runCatching { SatMath.look(p.orbit, now, p.place.first, p.place.second) }.getOrNull() }
    /** The satellite while it is up, otherwise the place where it will appear. */
    private fun goal(now: Long): Look? = look(now)?.let { l -> if (l.elevation > 0) l else pass?.let(PassScore::wait) }
    private val help = CompassHelp(a, ui, form, sensor, ::side, { plan?.place }) { smooth.clear() }
    private fun aimed() { aim = smooth.add(sensor.aim(side(), declination, set("offAz"), set("offEl")) ?: return); val n = SystemClock.elapsedRealtime(); if (n - drawn >= 80) { drawn = n; point() } }
    private fun side() = AntennaAim.Side.entries[lab.getInt("side", 0).coerceIn(0, AntennaAim.Side.entries.size - 1)]
    private fun point() { val x = aim ?: return; val now = System.currentTimeMillis(); val t = goal(now); compass.show(x.azimuth, x.elevation, t?.azimuth, t?.elevation, lab.getFloat("beam", 40f).toDouble()); if (t == null) return
        val s = PassScore.advice(x, t); put(advice, s ?: if (t.km == 0.0) "Aici apare. Așteaptă" else "Bine! Ține-l așa"); advice.setTextColor(if (s == null) AppTheme.palette.good else ui.accent) }
    private fun live() {
        val p = plan ?: return; val now = System.currentTimeMillis(); val l = look(now); val up = l != null && l.elevation > 0; val q = pass
        if (q != null) put(time, if (up) "Pe cer · încă ${SatGuide.span(q.end - now)}" else if (now < q.start) "Vine peste ${SatGuide.span(q.start - now)}" else "S-a încheiat")
        if (q != null && now > q.end && now - searched > 5000) search() else if (q == null && now - searched > 600_000) search()
        if (aim == null) put(advice, if (!sensor.available) "Telefonul nu are busolă" else "Aștept busola…"); val s = SdrPlayback.snapshot; if (!s.active) listening = false; val db = s.level?.toDouble()?.takeIf { s.active && it.isFinite() }
        if (up) { if (!wasUp) { score.clear(); show(reportCard, false) }; if (now - last >= 1000) { last = now; score.add(now, aim, l!!, db) } } else if (wasUp) score.report()?.let { put(report, it); show(reportCard, true); AppLog.note("TRECERE", it.replace('\n', ' ')) }; wasUp = up
        val x = aim; put(numbers, listOfNotNull(if (up) "Satelit: ${AntennaAim.words(l!!.azimuth)}, la ${l.elevation.roundToInt()}° sus, ${l.km.roundToInt()} km" else q?.let { "Apare dinspre ${AntennaAim.words(it.from)} la ${clock.format(Date(it.start))}, urcă la ${it.maxElevation.roundToInt()}°" }, x?.let { "Antena: ${AntennaAim.words(it.azimuth)}, la ${it.elevation.roundToInt()}° sus" }).joinToString("\n"))
        put(levelText, if (db == null) "Receptor oprit" else "Semnal ${AntennaPattern.one(db)} dBFS"); level.progress = if (db == null) 0 else (db + 90).roundToInt().coerceIn(0, 80)
        val f = sensor.strength; val cal = lab.getFloat("calField", 0f).toDouble(); val held = help.state(now); val bad = if (held.isNotEmpty()) held else if (f == null) "" else if (AntennaAim.disturbed(f, expected)) "Câmp magnetic deranjat: ${f.roundToInt()} µT, normal ${expected.roundToInt()}. Depărtează telefonul de metal sau apasă „Compensează busola”, la Telefonul pe suport." else if (MountCalibration.moved(cal, f)) "Câmpul magnetic s-a schimbat de la calibrare. Calibrează din nou." else ""; put(warn, bad); show(warn, bad.isNotEmpty())
        val d = if (up) Math.round(p.track().doppler(now, p.down)) else 0L; val r = rig; put(state, listOfNotNull(if (up) "Doppler ${if (d >= 0) "+" else "−"}${abs(d)} Hz · recepție ${hz(p.down + d)}" else "Doppler pornește singur când satelitul răsare", r?.takeIf { it.working && it.rx > 0 }?.let { "Stație ↓ ${hz(it.rx)}" + if (it.tx > 0) " ↑ ${hz(it.tx)}" else "" }).joinToString("\n"))
        put(go, if (listening) "■  Oprește receptorul" else "▶  Pornește receptorul SDR"); rigState(); sun(); record(now, up)
    }

    // Station
    private fun model() = RigModel.entries[prefs.getInt("satRig", 0).coerceIn(0, RigModel.entries.size - 1)]
    private fun station(p: PassPlan) {
        val c = ui.foldCard(root, "Stație: Doppler și emisie", "pass-rig"); val l = RigModel.entries
        ui.labeled(c, "Model", form.spinner(l.map { it.title }, model().ordinal) { if (it != model().ordinal) { prefs.edit().putInt("satRig", it).apply(); rig?.close(); rig = null; fieldsFor(); rigState() } })
        fields = parts.column(); ui.put(c, fields, 0); connect = ui.button("Conectează stația", ButtonKind.NORMAL) { if (rig != null) leave() else join() }.apply { tag = "pass:rig" }; ui.put(c, connect, 4)
        stationText = ui.text("Neconectată. Corecția merge cât timp acest ecran este deschis.", 14f).apply { tag = "pass:rig:state" }; ui.put(c, stationText, 6)
        allowBox = TrCheck(a).apply { text = "Permite emisia din aplicație"; tag = "pass:allow"; minHeight = ui.dp(48); isEnabled = false; setOnCheckedChangeListener { v, on -> if (!on) { allow = false; hold(false); rigState() } else if (!allow) { v.isChecked = false; permit(p) } } }; ui.put(c, allowBox, 0)
        voiceText = ui.text("", 14f, true).apply { tag = "pass:voice"; setTextColor(AppTheme.palette.warn) }; ui.put(c, voiceText, 2)
        ui.put(c, ui.text("Emisia merge numai cât ții apăsat, cel mult ${RigFollower.MAX_MS / 60_000} minute, și numai cu satelitul deasupra orizontului. Pune și în stație limita ei de timp la emisie (TOT): dacă se rupe cablul în timpul emisiei, numai ea o mai poate opri.\n\nCa buton merg și tasta de volum +, o telecomandă Bluetooth de poze (ții apăsat) sau butonul căștii (o apăsare pornește, următoarea oprește). Butonul căștii merge cu receptorul SDR pornit.", 12.5f), 4)
        ui.put(c, ui.text("Funcție nouă, verificată numai cu stații simulate. Prima probă: pe sarcină artificială, la putere mică.", 12.5f, true), 0); fieldsFor()
    }
    private lateinit var voiceText: TextView; private lateinit var pin: EditText; private lateinit var host: EditText; private lateinit var port: EditText
    private fun fieldsFor() { val m = model(); fields.removeAllViews(); ui.put(fields, ui.text(m.note, 13f), 4)
        if (!m.split) ui.put(fields, ui.text("Folosește numai PTT-ul din aplicație: la această stație butonul microfonului ar emite pe frecvența de recepție.", 13f, true).apply { setTextColor(AppTheme.palette.warn) }, 4)
        if (m.sound) ui.labeled(fields, "Vocea vine din", form.spinner(RigVoice.Source.entries.map { it.title }, mic().ordinal) { if (it != mic().ordinal) { hold(false); prefs.edit().putInt("satMic", it).apply() } }.apply { tag = "pass:mic" }, "Pentru cască sau telefon, sunetul ajunge la stație prin același cablu USB. Alege în meniul stației modularea din USB: la Yaesu, FM MIC SELECT și SSB MIC SELECT pe REAR, cu PORT SELECT pe USB; la Icom, DATA OFF MOD pe USB. Numele diferă după model, verifică în manual. La cască, emisia începe cam la o secundă după apăsare, cât se deschide microfonul ei. Funcția nu a fost probată cu o stație reală.")
        if (m.way == RigModel.Way.BLUETOOTH) { pin = form.field("", true); ui.labeled(fields, "PIN-ul stației, dacă are unul", pin) }
        if (m.way == RigModel.Way.NETWORK) { host = form.field(prefs.getString("satRigHost", "").orEmpty()); port = form.field(prefs.getString("satRigPort", "4532").orEmpty(), true); form.pair(fields, "Adresa calculatorului", host, "Port", port) } }
    private fun permit(p: PassPlan) = TrDialog(a).setTitle("Permiți emisia din aplicație?").setMessage("Stația va emite pe ${p.sides().third?.let { SatGuide.mhz(it.hz) } ?: "—"} MHz, corectat Doppler, cât ții apăsat butonul. Răspunzi de frecvență, putere, antenă și autorizație.\n\nVerifică: antena este legată, puterea este mică, stația are pornită limita de timp la emisie.").setNegativeButton("Renunță", null).setPositiveButton("Permit") { _, _ -> if (!closed && rig?.working == true) { allow = true; allowBox.isChecked = true; rigState() } }.show()
    private fun rigState() { if (!::talk.isInitialized) return; val r = rig; if (r != null) { put(stationText, r.status); if (r.failed && !r.keyed) { allow = false; pressed = false; if (allowBox.isChecked) allowBox.isChecked = false } }
        put(connect, if (r == null) "Conectează stația" else if (r.failed) "Închide și încearcă din nou" else "Deconectează stația"); val can = r?.working == true && plan?.sides()?.third != null; allowBox.isEnabled = can; if (!can && allowBox.isChecked) allowBox.isChecked = false; val on = can && allow; show(talk, on); ptt = if (on) { _ -> hold(!pressed) } else null
        if (r?.keyed == false && pressed && r.status.let { !it.startsWith("Conectat") }) pressed = false; if (!pressed) hush(); put(talk, if (r?.keyed == true) "● EMISIE" + (voice?.let { " · voce: ${RigVoice.level(it.peak)}" } ?: "") else if (pressed && voice != null) "Pregătesc microfonul…" else "Ține apăsat și vorbește"); if (::voiceText.isInitialized) put(voiceText, voiceNote) }
    private var voice: RigVoice? = null; private var voiceNote = ""
    private fun mic() = RigVoice.Source.entries[prefs.getInt("satMic", 0).coerceIn(0, RigVoice.Source.entries.size - 1)].takeIf { model().sound } ?: RigVoice.Source.STATION
    /** With the voice from the phone, the station is keyed only after the sound reaches it, and released before the sound stops. */
    private fun hold(on: Boolean) { val r = rig; if (on && (r == null || !allow || closed)) return; if (on == pressed) return
        if (on && mic() != RigVoice.Source.STATION && !RigVoice.allowed(a)) { a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MIC); return }
        pressed = on; if (!on) { r?.key(false); hush(); return }; if (mic() == RigVoice.Source.STATION) { r?.key(true); return }
        voiceNote = "Pregătesc microfonul…"; lateinit var v: RigVoice
        v = RigVoice(a.applicationContext, mic(), { main.post { if (voice === v && pressed && !closed) { voiceNote = ""; r?.key(true); rigState() } } }, { why -> main.post { if (voice === v) { AppLog.problem("VOCE", why); hold(false); voiceNote = why; rigState() } } }); voice = v; rigState() }
    private fun hush() { val v = voice ?: return; voice = null; voiceNote = ""; val r = rig; var n = 0
        // Not before the station confirms the release, but never longer than a second and a half.
        val end = object : Runnable { override fun run() { if (r?.keyed == true && n++ < 15) late.postDelayed(this, 100) else v.close() } }; late.post(end) }
    private val late = Handler(Looper.getMainLooper())
    /** Volume keys, remote shutters and wired headsets. Returns true when the key was used. */
    fun key(e: KeyEvent): Boolean { if (rig?.working != true || !allow || e.keyCode !in setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_CAMERA, KeyEvent.KEYCODE_HEADSETHOOK)) return false
        if (e.keyCode == KeyEvent.KEYCODE_HEADSETHOOK) { if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) hold(!pressed) } else if (e.repeatCount == 0) hold(e.action == KeyEvent.ACTION_DOWN); return true }
    private fun begin(p: RigSession.Place) { rig?.close(); val s = RigSession(a.applicationContext, model(), { plan?.sides() }) { if (!closed) rigState() }; rig = s; s.start(p); rigState()
        LinkBook.put(this, Link("rig", "Stație • ${s.model.title}", "Ascultă trecerea", { rig?.status.orEmpty() }, { rig?.failed == false }, { allowBox.isChecked = false; leave() }, { begin(p) })) }
    private fun leave() { hold(false); rig?.close(); rig = null; say("Deconectat. Stația a fost readusă la frecvența dinainte."); rigState() }
    private fun join() {
        when (model().way) {
            RigModel.Way.USB -> { val m = a.getSystemService(UsbManager::class.java); val l = m.deviceList.values.filter { UsbBinaryPort.supported(it) }
                if (l.isEmpty()) { say("Telefonul nu vede nicio stație pe USB. Folosește un adaptor OTG și pornește stația."); return }
                fun take(d: UsbDevice) { if (m.hasPermission(d)) begin(RigSession.Place.Usb(d)) else { usbPending = d; UsbAccess.request(a, m, d, BLE, action) } }
                if (l.size == 1) take(l[0]) else TrDialog(a).setTitle("Care este stația?").setItems(l.map { "${it.productName ?: "USB"} (%04X:%04X)".format(it.vendorId, it.productId) }.toTypedArray()) { _, i -> if (!closed) take(l[i]) }.show() }
            RigModel.Way.BLUETOOTH -> { val need = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION); if (need.any { a.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) a.requestPermissions(need, BLE) else scan() }
            RigModel.Way.NETWORK -> { val h = host.text.toString().trim(); val n = port.text.toString().toIntOrNull(); if (h.isBlank() || n == null || n !in 1..65535) { say("Scrie adresa calculatorului și portul; de obicei 4532."); return }; prefs.edit().putString("satRigHost", h).putString("satRigPort", "$n").apply(); begin(RigSession.Place.Net(h, n)) }
        }
    }
    fun permissionResult(code: Int) { if (code == BLE && !closed && model().way == RigModel.Way.BLUETOOTH) if (Build.VERSION.SDK_INT < 31 || a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) scan() else say("Bluetooth nu este permis.") }
    /** The station announces the service FFE0; everything named is offered, the station first. */
    @SuppressLint("MissingPermission") private fun scan() {
        val b = a.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: run { say("Pornește Bluetooth în telefon."); return }; val found = LinkedHashMap<String, Pair<android.bluetooth.BluetoothDevice, String>>(); say("Caut stația 8 secunde…")
        val cb = object : android.bluetooth.le.ScanCallback() { override fun onScanResult(t: Int, r: android.bluetooth.le.ScanResult) { val n = r.scanRecord?.deviceName ?: return; main.post { found[r.device.address] = r.device to n } }; override fun onScanFailed(code: Int) { main.post { say("Căutarea Bluetooth a eșuat (cod $code)") } } }
        runCatching { b.startScan(cb) }.onFailure { say("Bluetooth nu răspunde: ${it.message}"); return }
        main.postDelayed({ runCatching { b.stopScan(cb) }; if (!closed) { val l = found.values.sortedByDescending { it.second.contains("walkie", true) || it.second.contains("RT-950", true) }; if (l.isEmpty()) say("Nu am găsit stația. Pornește Bluetooth în ea și ține-o aproape.") else { say("Alege stația."); TrDialog(a).setTitle("Alege stația").setItems(l.map { it.second }.toTypedArray()) { _, i -> if (!closed) begin(RigSession.Place.Ble(l[i].first, pin.text.toString().trim())) }.show() } } }, 8000)
    }

    // Mount
    private fun calibration() {
        val c = ui.foldCard(root, "Telefonul pe suport", "pass-mount"); val sides = AntennaAim.Side.entries
        ui.put(c, ui.text("Prinde telefonul drept, de-a lungul antenei, cât mai departe de metal și de boxă magnetică. Spune care parte a lui privește în direcția antenei, apoi calibrează o dată.", 13.5f), 6)
        ui.labeled(c, "Partea telefonului care arată înainte", form.spinner(sides.map { it.title }, side().ordinal) { if (it != side().ordinal) { lab.edit().putInt("side", it).apply(); smooth.clear() } })
        calText = ui.text("", 13.5f).apply { tag = "pass:sun" }; ui.put(c, calText, 4)
        ui.put(c, ui.button("Antena este acum exact spre Soare", ButtonKind.NORMAL) { calibrate() }.apply { tag = "pass:cal" }, 4)
        ui.put(c, ui.text("Nu te uita la Soare. Rotește antena până când umbra ei pe un carton ținut în spate este cea mai mică.", 12.5f), 4)
        ui.put(c, ui.button("Compensează busola", ButtonKind.NORMAL) { help.open(goal(System.currentTimeMillis())?.takeIf { it.elevation > 0 && it.elevation < 60 }?.let { "satelit" to it.azimuth }) }.apply { tag = "pass:compensate" }, 4)
        ui.rows(c, listOf(ui.button("Un loc cunoscut", ButtonKind.NORMAL) { open("Antenna & Propagation Lab") }.apply { tag = "pass:lab" }, ui.button("Șterge calibrarea", ButtonKind.NORMAL) { lab.edit().remove("offAz").remove("offEl").remove("calField").apply(); smooth.clear(); form.toast("Busola arată din nou fără corecție") }), 2)
    }
    private fun sun() { val p = plan ?: return; val (az, up) = Sun.look(System.currentTimeMillis(), p.place.first, p.place.second); put(calText, if (up < 3) "Soarele nu este pe cer. Calibrează pe un loc cunoscut: un turn, un repetor vizibil." else "Soarele este acum la ${AntennaAim.words(az)}, ${up.roundToInt()}° sus." + if (up > 60) " Este prea sus pentru o calibrare bună." else "") }
    private fun calibrate() { val p = plan ?: return; val x = aim; val (az, up) = Sun.look(System.currentTimeMillis(), p.place.first, p.place.second); if (x == null) { form.toast("Aștept busola"); return }; if (up !in 3.0..60.0) { form.toast(if (up < 3) "Soarele nu este pe cer" else "Soarele este prea sus"); return }
        if (sensor.held != null) { sensor.hold(side(), az, System.currentTimeMillis()); smooth.clear(); form.toast("Compensarea a fost refăcută după Soare"); return }
        val v = MountCalibration.azimuth(x.azimuth, az, set("offAz")); val e = (set("offEl") + up - x.elevation); if (abs(e) > 45) { form.toast("Diferența de înălțime este prea mare. Verifică partea telefonului aleasă mai sus."); return }
        lab.edit().putFloat("offAz", v.toFloat()).putFloat("offEl", e.toFloat()).putFloat("calField", (sensor.strength ?: 0.0).toFloat()).apply(); smooth.clear(); AppLog.note("TRECERE", "busolă calibrată: azimut ${v.roundToInt()}°, elevație ${e.roundToInt()}°"); form.toast("Calibrat: corecție ${v.roundToInt()}° pe orizontală și ${e.roundToInt()}° pe verticală") }
}
