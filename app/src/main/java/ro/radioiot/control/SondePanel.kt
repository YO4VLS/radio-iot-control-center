package ro.radioiot.control

import android.app.Activity
import android.content.*
import android.net.Uri
import android.os.*
import android.view.View
import android.widget.*
import java.util.Locale
import kotlin.math.roundToInt

/** Weather balloons: search in the received band, live data, map and the way to the landing place. Receive only. */
class SondePanel(private val a: Activity, private val root: LinearLayout, private val prepare: (Long) -> Unit, private val receiver: () -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val look = ScanViews(a, ui); private val main = Handler(Looper.getMainLooper()); private val prefs = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)
    private lateinit var status: TextView; private lateinit var actions: LinearLayout; private lateinit var found: LinearLayout; private lateinit var list: LinearLayout; private var map: AprsMapView? = null; private var frame: View? = null
    private val open = hashSetOf<String>(); private var seen = -1; private var minute = 0L; private var layout = ""; private var closed = false; private var locator: StationLocator? = null
    private var here: Pair<Double, Double>? = null
    /** Search: collects spectra in every window, then stays a few seconds on each candidate. */
    private var searching = false; private var step = 0; private val spectra = ArrayList<FloatArray>(); private val signals = ArrayList<Pair<Long, Double>>(); private var until = 0L; private var lastFrame: FloatArray? = null; private var before = 0; private var wanted = 0L

    fun render() {
        SondeStore.load(a); ui.put(root, ui.text("Radiosonde meteo", 26f, true), 4)
        ui.put(root, ui.text("Baloanele meteo transmit poziția și temperatura în banda 400–406 MHz. Sunt lansate de obicei de două ori pe zi, în jurul orelor 00 și 12 UTC, și se aud de la sute de kilometri când sunt sus.", 14f), 10)
        val c = ui.card(root, "Recepție"); status = ui.text("", 14f).apply { tag = "sonde:status" }; ui.put(c, status); actions = ui.col(); ui.put(c, actions, 4); found = ui.col(); ui.put(c, found, 0)
        ui.explained(c, "Ce sonde recunoaște", "Tipul este recunoscut singur: Vaisala RS41, Meteomodem M10 și M20, Graw DFM-06, DFM-09 și DFM-17. Alte tipuri (iMet, RS92, LMS6) apar numai ca semnale în listă, fără date.\n\nLa RS41, M10 și M20 cifrele apar numai când suma de control a cadrului este corectă. DFM nu are o sumă de control completă, de aceea aplicația cere două secunde consecutive care se potrivesc.\n\nTemperatura este calculată din valorile brute ale senzorului și este orientativă. Umiditatea și presiunea nu sunt calculate.\n\nAi nevoie de o antenă pentru 400 MHz; pentru semnale slabe ajută un amplificator cu filtru la antenă.")
        val m = AprsMapView(a, { p -> if (p.key != "own") open += p.key.removePrefix("land:"); draw(true) }, prefs.getBoolean("mapOnline", false), 300); map = m
        val f = MapFrame(a, ui, m, "Balon: radiosondă • Casă: aterizare estimată", "Hartă radiosonde", false, { prefs.edit().putBoolean("mapOnline", true).apply() }) { b -> if (!m.centerOwn()) { b.busy = true; locate { b.busy = false; m.centerOwn() } } }
        f.view.visibility = View.GONE; frame = f.view; root.addView(f.view, LinearLayout.LayoutParams(-1, ui.dp(360)).apply { bottomMargin = ui.dp(12) }); list = ui.col(); ui.put(root, list)
        here = runCatching { HamMath.center(a.getSharedPreferences("radio_iot", Context.MODE_PRIVATE).getString("hamLocator", "").orEmpty()) }.getOrNull(); if (StationLocator.allowed(a)) locate {}
        tick.run()
    }
    /** What the receiver was doing before the search moved it. */
    private var earlier: Pair<SdrConfig, Boolean>? = null
    private fun giveBack() { val (c, sound) = earlier ?: return; earlier = null; if (SdrPlayback.snapshot.let { it.active && it.config?.live == LiveMode.RS41 }) SdrPlayback.start(a, c, quiet = !sound && c.mode != RxMode.SPECTRUM) }
    fun close() { if (searching) { searching = false; giveBack() }; closed = true; main.removeCallbacksAndMessages(null); locator?.stop(); map?.close(); map = null }
    private fun locate(done: () -> Unit) { locator?.stop(); locator = StationLocator(a, { l, _ -> here = l.latitude to l.longitude; if (!closed) { draw(true); done() } }, { if (!closed) done() }).also { it.start() } }

    private val tick = object : Runnable { override fun run() { if (closed) return; if (searching) runCatching { search() }.onFailure { stop("Căutarea s-a oprit: ${it.message ?: it.javaClass.simpleName}") }; buttons(); draw(false); main.postDelayed(this, 250) } }
    private fun ready() = SdrPlayback.snapshot.let { it.active && it.config != null && it.config.source != "rtl" }
    private fun buttons() {
        val s = SdrPlayback.snapshot; val on = s.active && s.config?.live == LiveMode.RS41
        if (!searching) status.text = when { !s.active -> "Receptorul este oprit. Pregătește-l, apoi apasă „Pornește” în ecranul SDR și revino aici."; !ready() -> "Driverul extern nu permite mutarea benzii. Folosește HackRF sau RTL-SDR pe USB."
            on -> "Ascult ${mhz(s.tuned)} MHz • " + (SondeStore.list().firstOrNull { System.currentTimeMillis() - it.at < 15_000 }?.let { "aud sonda ${it.serial}" } ?: "nicio sondă auzită acum"); else -> "Receptorul merge, dar pentru altceva. Căutarea îl mută în banda sondelor." }
        val key = "${s.active}${ready()}$searching"; if (key == layout) return; layout = key; actions.removeAllViews()
        if (searching) { ui.put(actions, ui.button("Oprește căutarea") { stop("Căutare oprită.") }, 4); return }
        if (!ready()) { ui.put(actions, ui.button("Pregătește receptorul", ButtonKind.PRIMARY) { prepare(402_700_000L) }.apply { tag = "sonde:prepare" }, 4); return }
        ui.put(actions, ui.button("Caută baloane", ButtonKind.PRIMARY) { begin() }.apply { tag = "sonde:search" }, 4)
        val f = form.field("402.700", true); ui.labeled(actions, "Sau scrie frecvența (MHz)", f)
        ui.rows(actions, listOf(ui.button("Ascultă") { val hz = PanelForm.mhz(f.text.toString()); if (hz == null || hz !in 400_000_000L..406_100_000L) form.toast("Frecvența trebuie să fie între 400 și 406 MHz.") else { tune(hz); layout = "" } }, ui.button("Deschide spectrul") { receiver() }), 2, 4)
    }
    private fun mhz(hz: Long) = String.format(Locale.US, "%.2f", hz / 1e6).replace('.', ',')
    private fun tune(hz: Long, center: Long? = null) { val c = SdrPlayback.snapshot.config ?: return; wanted = hz
        // Continue on the same capture when it already covers the frequency.
        if (center == null && c.live == LiveMode.RS41 && SdrTuning.inBand(hz, c.center, c.rate) && Math.abs(hz - c.center) > 20_000) { SdrPlayback.tune(hz); return }
        val rate = if (c.source == "hack" && c.rate < 2_000_000 || c.rate < 1_000_000) 2_400_000 else c.rate
        SdrPlayback.start(a, c.copy(hz = hz, center = center ?: SdrTuning.center(hz, rate, true), rate = rate, mode = RxMode.NFM_DATA, live = LiveMode.RS41, aprs = false, adsb = false, ook = false, dtmf = false, rds = false, ais = false), quiet = true) }

    private fun begin() { SdrPlayback.snapshot.let { s -> s.config?.takeIf { it.live != LiveMode.RS41 }?.let { earlier = it.copy(hz = if (s.tuned > 0) s.tuned else it.hz) to s.playing } }; searching = true; step = -1; signals.clear(); found.removeAllViews(); before = SondeStore.changes; AppLog.note("RADIOSONDE", "Căutare pornită"); next() }
    /** Without a sonde the receiver returns to the frequency and mode it had. */
    private fun stop(s: String, keep: Boolean = false) { searching = false; if (keep) earlier = null else giveBack(); layout = ""; status.text = s; AppLog.note("RADIOSONDE", "$s • semnale ${signals.size}"); show() }
    private fun next() { step++; spectra.clear(); lastFrame = SdrPlayback.snapshot.frame; val w = SondeFinder.windows
        if (step < w.size) { tune(w[step] + 300_000, w[step]); until = SystemClock.elapsedRealtime() + 12_000; status.text = "Măsor ${mhz(w[step] - 850_000)}–${mhz(w[step] + 850_000)} MHz (${step + 1} din ${w.size})…"; return }
        if (step == w.size) { val l = signals.sortedByDescending { it.second }; signals.clear(); for (x in l) if (signals.none { Math.abs(it.first - x.first) < 15_000 }) signals += x; while (signals.size > 8) signals.removeAt(signals.size - 1); show() }
        val at = signals.getOrNull(step - w.size); if (at == null) { stop(if (signals.isEmpty()) "Niciun semnal în 400–406 MHz. Încearcă în jurul orelor 00 sau 12 UTC, cu antena afară." else "Am găsit ${signals.size} semnale, dar niciunul nu este o sondă pe care o pot decoda acum."); return }
        before = SondeStore.changes; tune(at.first); until = SystemClock.elapsedRealtime() + 5000; status.text = "Verific ${mhz(at.first)} MHz (${step - w.size + 1} din ${signals.size})…" }
    private fun search() {
        val s = SdrPlayback.snapshot; val now = SystemClock.elapsedRealtime(); if (!s.active && now > until - 3000) { stop("Receptorul s-a oprit: ${s.status.lineSequence().first()}"); return }
        if (step < SondeFinder.windows.size) { val c = s.config ?: return
            if (s.active && s.frameCenter == c.center && c.center == SondeFinder.windows[step]) s.frame?.let { if (it !== lastFrame) { lastFrame = it; spectra += it } }
            if (spectra.size >= 14 || now > until) { if (spectra.size > 4) SondeFinder.average(spectra.drop(3))?.let { signals += SondeFinder.peaks(it, c.center, c.rate) }; next() }; return }
        // Some receivers are a few kilohertz off; the FM decoder accepts that, so one position per signal is enough.
        if (SondeStore.changes != before && SondeStore.list().firstOrNull()?.let { Math.abs(it.tuned - wanted) < 1000 && System.currentTimeMillis() - it.at < 6000 } == true) { stop("Am găsit o radiosondă pe ${mhz(wanted)} MHz.", true); return }
        if (now > until) next()
    }
    private fun show() { found.removeAllViews(); if (signals.isEmpty()) return; ui.put(found, ui.text("Semnale găsite • atinge ca să asculți", 13f), 4)
        ui.rows(found, signals.sortedBy { it.first }.map { (hz, db) -> ui.chip("${mhz(hz)} MHz • ${db.roundToInt()} dB") { if (ready()) tune(hz) } }, 2, 4) }

    private fun away(f: SondeFrame): Pair<Double, Int>? { val h = here ?: return null; val y = f.lat ?: return null; val x = f.lon ?: return null; return AprsProtocol.distance(h.first, h.second, y, x) to AprsGeo.bearing(h.first, h.second, y, x).roundToInt() % 360 }
    private fun ago(t: Long) = ((System.currentTimeMillis() - t) / 1000).coerceAtLeast(0).let { if (it < 60) "acum $it s" else if (it < 7200) "acum ${it / 60} min" else "acum ${it / 3600} h" }
    private fun n(v: Double, d: Int = 0) = String.format(Locale.US, "%.${d}f", v).replace('.', ',')
    private fun draw(force: Boolean) {
        val now = System.currentTimeMillis(); if (!force && SondeStore.changes == seen && now / 10_000 == minute) return; seen = SondeStore.changes; minute = now / 10_000; val l = SondeStore.list()
        val points = l.mapNotNull { t -> val f = t.last; val y = f.lat ?: return@mapNotNull null; val x = f.lon ?: return@mapNotNull null
            AprsMapPoint(t.serial, "${t.serial} • ${n(f.alt ?: 0.0)} m", AprsPosition(y, x, '/', 'O'), "RF", t.at, trail = t.trail.map { AprsPosition(it.second.first, it.second.second, '/', 'O') }) }.toMutableList()
        for (t in l) if (now - t.at < 6 * 3_600_000L) SondeLanding.estimate(t)?.let { points += AprsMapPoint("land:${t.serial}", "Aterizare estimată ${t.serial}", AprsPosition(it.lat, it.lon, '/', '-'), "", t.at) }
        frame?.visibility = if (points.isEmpty()) View.GONE else View.VISIBLE; here?.let { points += AprsMapPoint("own", "Eu", AprsPosition(it.first, it.second, '/', '['), "", now, true) }; map?.setPoints(points)
        list.removeAllViews()
        if (l.isEmpty()) { val c = ui.card(list, "Sonde auzite"); ui.put(c, ui.text("Încă niciuna.", 14f).apply { tag = "sonde:empty" }); return }
        for (t in l) { val f = t.last; val on = t.serial in open || l.size == 1; val live = now - t.at < 15_000; val c = ui.card(list, t.serial); c.removeAllViews(); c.tag = "sonde:${t.serial}"; val p = away(f)
            look.row(c, "pin", t.serial + (f.type?.let { " • $it" } ?: ""), if (f.encrypted) "sondă militară, poziție criptată" else f.alt?.let { "${n(it)} m • ${t.phase()}" } ?: "fără poziție",
                listOfNotNull(p?.let { "la ${n(it.first, if (it.first < 10) 1 else 0)} km spre ${DigiStore.side(it.second)}" }, if (live) null else "ultima dată ${ago(t.at)}").joinToString(" • "), ui.text(if (live) "LIVE" else "", 12f, true).apply { setTextColor(AppTheme.palette.good) }, on) { if (!open.remove(t.serial)) open += t.serial; draw(true) }
            if (!on) continue
            look.fact(c, "Viteză verticală", t.climb()?.let { "%+.1f m/s".format(it).replace('.', ',') }.orEmpty()); look.fact(c, "Viteză orizontală", f.speed?.let { "${n(it * 3.6)} km/h spre ${DigiStore.side((f.course ?: 0.0).roundToInt() % 360)}" }.orEmpty())
            look.fact(c, "Altitudine maximă", if (t.highest > 0) "${n(t.highest)} m" else ""); look.fact(c, "Temperatură", f.temperature?.let { "${n(it, 1)} °C" }.orEmpty())
            look.fact(c, "Distanță și direcție", p?.let { "${n(it.first, 1)} km • ${it.second}°" }.orEmpty()); look.fact(c, "Poziție", f.lat?.let { String.format(Locale.US, "%.5f, %.5f", it, f.lon) }.orEmpty())
            look.fact(c, "Ora sondei", f.timeMs?.let { java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(java.util.Date(it)) }.orEmpty()); look.fact(c, "Sateliți GPS", f.satellites?.toString().orEmpty()); look.fact(c, "Baterie", f.battery?.let { "${n(it, 1)} V" }.orEmpty())
            look.fact(c, "Frecvență", listOfNotNull(if (t.tuned > 0) "recepție ${mhz(t.tuned)} MHz" else null, f.mhz?.let { "anunțată ${n(it, 2)} MHz" }).joinToString(" • ")); look.fact(c, "Cadre primite", "${t.count} • ultimul ${ago(t.at)}")
            if (f.lat != null && f.lon != null) ui.rows(c, listOf(ui.button("Du-mă acolo") { val g = String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", f.lat, f.lon, f.lat, f.lon, Uri.encode(t.serial)); runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(g))) }.onFailure { form.toast("Nu există o aplicație de hărți instalată.") } },
                ui.button("Copiază poziția") { a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Radiosondă", f.line())); form.toast("Poziția a fost copiată.") }), 2, 4)
            val land = SondeLanding.estimate(t)
            if (land != null) { val from = here?.let { h -> " • la ${n(AprsProtocol.distance(h.first, h.second, land.lat, land.lon), 1)} km de mine" }.orEmpty()
                look.fact(c, "Aterizare estimată", String.format(Locale.US, "%.4f, %.4f", land.lat, land.lon)); look.fact(c, "Mai are de coborât", "circa ${(land.seconds / 60.0).roundToInt()} min • ${n(land.drift, 1)} km$from")
                look.note(c, "Estimare din viteza de coborâre și " + (if (land.ownWind) "vântul măsurat chiar de sondă pe traseu" else "puținul vânt măsurat până acum, deci cu precizie slabă") + ". Presupune teren la 200 m altitudine și poate greși cu câțiva kilometri sau mai mult.")
                ui.rows(c, listOf(ui.button("Spre locul estimat") { val g = String.format(Locale.US, "geo:%.6f,%.6f?q=%.6f,%.6f(%s)", land.lat, land.lon, land.lat, land.lon, Uri.encode("Aterizare ${t.serial}")); runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(g))) }.onFailure { form.toast("Nu există o aplicație de hărți instalată.") } }.apply { tag = "sonde:land:${t.serial}" }), 1, 4) }
            if (t.trail.size > 1) ui.put(c, ui.button("Exportă traseul (GPX)") { runCatching { a.startActivityForResult(SondeExport.intent(t.serial), SondeExport.GPX) }.onFailure { form.toast("Nu există aplicație pentru salvarea fișierelor.") } }, 4)
            if (t.phase().startsWith("coboară")) look.note(c, "Sonda coboară cu parașuta. Ultima poziție auzită nu este locul exact al aterizării: sub orizont semnalul se pierde de obicei la câteva sute de metri altitudine.") }
        ui.put(list, ui.button("Șterge lista") { SondeStore.clear(a); open.clear(); draw(true) }, 4)
    }
}
