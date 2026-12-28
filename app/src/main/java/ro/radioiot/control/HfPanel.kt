package ro.radioiot.control

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** Short waves: which band works now, what can be heard on it and one button that tunes the receiver. */
class HfPanel(private val a: Activity, private val root: LinearLayout, private val footer: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val decode: (Long, LiveMode) -> Unit, private val transmit: (TxDraft) -> Unit, private val open: (String) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val parts = AprsPage(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false; private val rows = ArrayList<TextView>(); private lateinit var clock: TextView
    private val utc = SimpleDateFormat("HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }; private val local = SimpleDateFormat("HH:mm", Locale.ROOT)
    private lateinit var live: LinearLayout; private lateinit var signals: LinearLayout; private lateinit var heading: TextView; private lateinit var go: Button; private lateinit var sun: () -> Unit; private var minute = 0L
    private var liveError: String? = null; private var liveBusy = false; private var band = "40 m"; private var use = "voice"; private var picked = false; private var more = false; private var typing = false; private var wide = false; private var status = ""
    private val finder = StationLocator(a, ::located) { s -> if (!closed) { status = s; showLive() } }
    private val tick = object : Runnable { override fun run() { if (closed) return; val now = System.currentTimeMillis(); clock.text = "UTC ${utc.format(Date(now))} • schimbare în ${10 - now / 1000 % 10} s"
        rows.forEachIndexed { i, t -> val (c, p) = HfBeacons.station(now, i); t.text = "${HamBands.mhz(HfBeacons.bands[i])} MHz   $c • $p" }; if (now / 60_000 != minute) { minute = now / 60_000; sun() }; main.postDelayed(this, 1000 - now % 1000) } }
    fun close() { closed = true; finder.stop(); main.removeCallbacksAndMessages(null); io.shutdownNow() }
    private fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }

    // Position
    private fun position() { if (StationLocator.allowed(a)) { status = "Caut poziția…"; showLive(); finder.start() } else a.requestPermissions(StationLocator.permissions, LOCATION) }
    fun permissionResult(code: Int) { if (code != LOCATION || closed) return; if (StationLocator.allowed(a)) position() else { status = "Locația nu este permisă. Scrie locatorul."; typing = true; showLive() } }
    private fun located(l: android.location.Location, fresh: Boolean) { if (closed) return; if (!fresh && HfLive.locator(a) != null) return; runCatching { OwnPlace.square(a, l.latitude, l.longitude) }.onSuccess { place(it) } }
    private fun place(s: String) { prefs.edit().putString("hamLocator", s).apply(); status = ""; typing = false; showLive(); sun(); refreshLive() }
    private fun height(): Double? = HfLive.locator(a)?.let { l -> val (y, x) = HamMath.center(l); SunMath.elevation(System.currentTimeMillis(), y, x) }

    // Bands
    private val again = Runnable { if (!closed) refreshLive() }
    private fun refreshLive() { main.removeCallbacks(again); if (!HfLive.accepted(a) || HfLive.locator(a) == null || liveBusy) return; liveBusy = true; showLive()
        io.execute { val r = runCatching { HfLive.refresh(a.applicationContext) }; main.post { if (!closed) { liveBusy = false; liveError = r.exceptionOrNull()?.let { it.message ?: "fără răspuns" }; showLive(); main.postDelayed(again, 610_000) } } } }
    private fun measured(): HfLive.Result? = if (HfLive.accepted(a)) HfLive.cached(a)?.takeIf { System.currentTimeMillis() - it.at <= 3_600_000L } else null
    private fun color(n: Int) = if (n >= 4) AppTheme.palette.good else if (n == 3) ui.accent else if (n == 2) AppTheme.palette.warn else ui.muted
    private fun showLive() {
        live.removeAllViews(); val l = HfLive.locator(a); val r = measured(); val open = r?.let { HfLive.rank(it.rows).filter { b -> HfLive.level(b) >= 2 } }.orEmpty(); val sun = height()
        if (!picked) band = open.firstOrNull()?.name ?: sun?.let { HfGuide.usual(it).first() } ?: "40 m"
        ui.put(live, ui.text("Ce bandă merge acum", 14f), 0)
        val title = when { open.isNotEmpty() -> "Banda de ${open[0].name}"; r != null -> "Nicio bandă clar deschisă"; sun != null -> "De obicei, " + HfGuide.usual(sun).take(2).joinToString(" și "); else -> "Alege o bandă" }
        ui.put(live, ui.text(title, 26f, true).apply { tag = "hf:best" }, 2)
        val say = when { r != null -> if (open.isEmpty()) "Sunt prea puține recepții în zona ta. Balizele de mai jos te ajută să verifici singur." else HfLive.answer(r.rows).substringAfter(". ", "").ifBlank { HfLive.answer(r.rows) }
            l != null && HfLive.accepted(a) -> if (liveBusy) "Caut recepții în jurul lui $l…" else "Datele nu pot fi citite acum: ${liveError ?: "aștept"}. Reîncerc automat."
            sun != null -> "La tine este ${HfGuide.light(sun)}. Aceasta este regula generală, nu o măsurătoare."
            else -> "Îmi trebuie locul tău, ca să știu dacă este zi sau noapte și ce se aude în zonă." }
        ui.put(live, ui.text(say, 15f).apply { tag = "hf:live" }, 10)
        if (l == null) { ui.put(live, ui.button("Folosește poziția telefonului", ButtonKind.PRIMARY) { position() }.apply { tag = "hf:where" }, 4)
            if (!typing) ui.put(live, ui.button("Scriu locatorul", ButtonKind.NORMAL) { typing = true; showLive() }.apply { tag = "hf:type" }, 6)
            else { val f = form.field("", caps = true).apply { tag = "hf:locator" }; ui.labeled(live, "Locatorul meu (de exemplu KN34)", f); ui.put(live, ui.button("Salvează locatorul", ButtonKind.NORMAL) { val v = f.text.toString().trim().uppercase(Locale.ROOT); if (HamMath.validLocator(v)) { Station.setLocator(a, v); place(v) } else { f.error = "Exemplu: KN34 sau KN34AB"; f.requestFocus() } }.apply { tag = "hf:save" }, 6) }
            if (status.isNotBlank()) ui.put(live, ui.text(status, 13f), 6) }
        val seen = if (wide) open else open.filterIndexed { i, b -> i < FEW || b.name == band }
        for (b in seen) ui.put(live, row(b), 6)
        if (seen.size < open.size) ui.put(live, parts.link(if (open.size - seen.size == 1) "Încă o bandă cu semnal" else "Încă ${open.size - seen.size} benzi cu semnal", "hf:wide") { wide = true; showLive() }, 2)
        val rest = HfGuide.bands.map { it.name } - open.map { it.name }.toSet()
        ui.put(live, ui.text(if (open.isEmpty()) "Alege banda" else "Celelalte benzi", 13f), 2)
        ui.rows(live, rest.map { n -> ui.chip(n, n == band) { pick(n) }.apply { tag = "hf:band:$n" } }, 4, 2)
        if (l != null && !HfLive.accepted(a)) { val box = parts.column().apply { background = ui.shape(ui.accentSoft, 14); setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(8)) }
            box.addView(ui.text("Vrei să vezi ce se aude cu adevărat?", 15.5f, true)); box.addView(ui.text("Arăt recepțiile din ultimele ${HfLive.MINUTES} de minute ale stațiilor din zona ta, din rețeaua mondială WSPR. Se trimit către wspr.live numai pătratul aproximativ $l și adresa IP a conexiunii. Indicativul nu se trimite.", 13.5f))
            box.addView(Space(a), LinearLayout.LayoutParams(1, ui.dp(8))); ui.put(box, ui.button("Arată-mi", ButtonKind.PRIMARY) { HfLive.accept(a, true); refreshLive() }.apply { tag = "hf:live:on" }, 0); ui.put(live, Space(a).apply { minimumHeight = ui.dp(8) }, 0); ui.put(live, box, 6) }
        if (r != null) ui.put(live, ui.text("Zona ${r.square}, raza ${HfLive.RADIUS} km · verificat la ${local.format(Date(r.at))} · se reîmprospătează singur" + (liveError?.let { "\nUltima încercare: $it" } ?: ""), 12f), 2)
        if (HfLive.accepted(a) && l != null) { ui.explained(live, "Cum citesc rezultatul", "WSPR folosește semnale foarte slabe, de obicei sub 5 W. „Deschisă” înseamnă multe legături sau multe distanțe mari; FT8 are șanse bune, iar vocea cere semnal mai puternic.\n\nDistanța arătată vine numai din recepții repetate sau clare, pentru că una singură, foarte slabă, poate fi o decodare greșită.\n\nO bandă fără recepții poate fi închisă sau pur și simplu puțin folosită acum. Direcțiile sunt din centrul pătratului tău.")
            ui.put(live, parts.link("Oprește căutarea și șterge datele", "hf:live:off") { HfLive.accept(a, false); main.removeCallbacks(again); showLive() }, 0) }
        ui.put(live, parts.link("Vezi cine pe cine aude, pe hartă", "hf:links") { open("Propagare live") }, 2)
        showSignals()
    }
    private fun row(b: BandReport) = parts.line().apply {
        val n = HfLive.level(b); val on = b.name == band; val word = HfLive.word(b).replaceFirstChar(Char::uppercase); tag = "hf:band:${b.name}"; isClickable = true; isFocusable = true; isSelected = on; minimumHeight = ui.dp(58); setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7))
        background = ui.ripple(if (on) ui.accentSoft else ui.surface2, 16, if (on) ui.accent else null); contentDescription = "${b.name}, $word, ${HfGuide.reach(b)}"
        addView(ui.text(b.name, 18f, true), LinearLayout.LayoutParams(ui.dp(66), -2)); addView(parts.column().apply { addView(ui.text(word, 15f, true).apply { setTextColor(color(n)) }); addView(ui.text(HfGuide.reach(b), 12.5f)) }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(HfBars(a, ui, n, color(n)), LinearLayout.LayoutParams(ui.dp(30), ui.dp(24)).apply { marginStart = ui.dp(8) }); setOnClickListener { ui.action("HF") { pick(b.name) } }
    }
    private fun pick(n: String) { picked = true; band = n; showLive() }

    // Signals of the chosen band
    private fun chosen() = HfGuide.uses(band).let { l -> l.firstOrNull { it.id == use } ?: l.first() }
    private fun showSignals() {
        if (!::go.isInitialized) return; val b = HfGuide.band(band) ?: return; val l = HfGuide.uses(band); val at = chosen(); if (l.indexOf(at) >= FEW) more = true
        heading.text = "Ce asculți pe $band"; signals.removeAllViews()
        (if (more) l else l.take(FEW)).forEach { u -> ui.put(signals, parts.option(u.icon, "${u.name} · ${SatGuide.mhz(u.hz)}", u.detail, "hf:use:${u.id}") { use = u.id; showSignals() }.also { parts.mark(it, u == at) }, 6) }
        if (l.size > FEW && !more) ui.put(signals, parts.link("Încă ${l.size - FEW} semnale", "hf:more") { more = true; showSignals() }, 2)
        if (at.tx != null) ui.put(signals, ui.button("Pregătește emisia…", ButtonKind.NORMAL) { transmit(TxDraft(at.hz, at.tx, at.tx.fixed ?: if (at.rx == RxMode.LSB) TxModulation.LSB else TxModulation.USB)) }.apply { tag = "hf:tx" }, 4)
        ui.put(signals, ui.text("Banda: ${b.range().replace('.', ',')}. Marginile sunt orientative; autorizația ta și reglementarea ANCOM au prioritate.", 12f), 0)
        go.text = "▶  Ascultă $band · ${if (at.id == "ibp") "Balize" else at.name.substringBefore(" (")} · ${SatGuide.mhz(at.hz)}"
    }
    private fun hear() { val u = chosen(); if (u.live != null) decode(u.hz, u.live) else listen(u.hz, u.rx) }

    fun render() {
        ui.put(root, ui.text("HF și propagare", 24f, true), 8)
        live = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.accent); setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(10)) }; ui.put(root, live, 14)
        val f = CardLayout(a).apply { background = ui.shape(ui.surface, 20, ui.stroke); setPadding(ui.dp(16), ui.dp(16), ui.dp(16), ui.dp(12)) }; heading = ui.text("", 18f, true); f.foldBy(heading); ui.put(f, heading, 8); signals = parts.column(); ui.put(f, signals, 0); ui.put(root, f, 14)
        footer.removeAllViews(); go = ui.button("", ButtonKind.PRIMARY) { hear() }.apply { tag = "hf:listen"; minHeight = ui.dp(56); minimumHeight = ui.dp(56); textSize = 16f * AppTheme.scale / 100f }; ui.put(footer, go, 0); show(footer, true)
        light(); beacons(); bulletin()
        val h = ui.foldCard(root, "Ce receptor îmi trebuie", "hf-help"); ui.put(h, ui.text("Pentru unde scurte contează cel mai mult antena: un fir lung, afară, aude mult mai bine decât antena mică a stickului.\n\nHackRF primește de la 1 MHz, dar este puțin sensibil aici; folosește o antenă potrivită și un filtru.\n\nRTL-SDR Blog V3 și V4 primesc unde scurte. Alte stickuri au nevoie de un convertor.\n\nFără receptor poți asculta din pagina SDR Online.", 14f), 6)
        showLive(); refreshLive(); tick.run()
    }
    /** Day and night on the map; the other station is optional. */
    private fun light() {
        val s = ui.card(root, "Zi și noapte"); val map = HfSunMap(a, ui); ui.put(s, map, 6); val out = ui.text("", 14f).apply { tag = "hf:sun" }; ui.put(s, out, 4)
        val far = form.field("", caps = true) { sun() }.apply { tag = "hf:far" }
        sun = { val now = System.currentTimeMillis(); val me = HfLive.locator(a); val it = far.text.toString().trim(); val there = it.takeIf { HamMath.validLocator(it) }; map.show(now, me?.let(HamMath::center), there?.let(HamMath::center))
            fun line(n: String, l: String): String { val (y, x) = HamMath.center(l); val e = SunMath.elevation(now, y, x); return "$n: ${HfGuide.light(e)}, Soarele la ${Math.round(e)}°. " + SunMath.crossings(now, y, x).joinToString(", ") { (t, r) -> (if (r) "răsărit " else "apus ") + local.format(Date(t)) }.replaceFirstChar(Char::uppercase).ifBlank { "Fără răsărit sau apus în 24 h" } + "." }
            val both = me != null && there != null && listOf(me, there).all { q -> val (y, x) = HamMath.center(q); HfGuide.light(SunMath.elevation(now, y, x)) == "linia gri" }
            out.text = listOfNotNull(me?.let { m -> line("La tine", m) }, there?.let { t -> line("La $t", t) }, if (it.length >= 4 && there == null) "Locator necunoscut. Exemplu: FN31 sau FN31PR." else null, if (both) "Amândoi sunteți pe linia gri: moment bun pentru 40 m și 80 m." else null).joinToString("\n").ifBlank { "Pune locul tău mai sus, ca să vezi orele." } }
        ui.labeled(s, "Locatorul celuilalt (opțional, de exemplu FN31)", far); ui.put(s, ui.text("Portocaliu: linia gri, unde Soarele răsare sau apune; acolo undele scurte merg des mai departe. Albastru: tu. Roșu: celălalt. Orele sunt ale telefonului.", 12f), 0)
    }
    private fun beacons() {
        val b = ui.foldCard(root, "Balize: verifică singur o bandă", "hf-beacons", "Aceleași 18 stații din lume emit pe rând, câte 10 secunde. Dacă auzi una, banda este deschisă spre ea."); clock = ui.text("", 14f).apply { tag = "hf:clock" }; ui.put(b, clock)
        HfBeacons.bands.forEachIndexed { i, hz -> val t = ui.text("", 15f, true).apply { tag = "hf:ibp:$i"; fontFeatureSettings = "tnum"; minHeight = ui.dp(48); gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; background = ui.ripple(ui.surface2, 14); setPadding(ui.dp(12), 0, ui.dp(12), 0); setOnClickListener { ui.action("Baliză HF") { decode(hz, LiveMode.CW) } } }; rows.add(t); ui.put(b, t, 6) }
        ui.put(b, ui.text("Atinge un rând ca să asculți. Programul este cel nominal; unele balize pot fi oprite. Ora telefonului trebuie să fie exactă.", 12f), 6)
    }
    private fun bulletin() {
        val w = ui.foldCard(root, "Soarele și câmpul magnetic", "hf-noaa", "Buletinul oficial NOAA. Se descarcă numai la cerere."); val box = parts.column().apply { tag = "hf:noaa" }; ui.put(w, box, 0)
        fun fill(s: String) { box.removeAllViews(); val v = HfGuide.bulletin(s); val tiles = LinearLayout(a)
            listOfNotNull(v.flux?.let { "$it" to "flux solar" }, v.k?.let { String.format(Locale.forLanguageTag("ro-RO"), "%.1f", it) to "indice K" }, v.a?.let { "$it" to "indice A" }).forEachIndexed { i, (n, l) -> tiles.addView(parts.column().apply { background = ui.shape(ui.surface2, 12); setPadding(ui.dp(12), ui.dp(9), ui.dp(8), ui.dp(9)); contentDescription = "$l $n"; addView(ui.text(n, 20f, true)); addView(ui.text(l, 12f)) }, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = ui.dp(8) }) }
            if (tiles.childCount > 0) ui.put(box, tiles, 8); ui.put(box, ui.text(listOfNotNull(v.k?.let(HfGuide::quiet), v.flux?.let(HfGuide::flux)).joinToString("\n").ifBlank { "Valorile nu au fost găsite; mai jos este textul primit." }, 14.5f), 6)
            ui.put(box, ui.text((v.issued?.let { "Emis: $it\n\n" } ?: "") + s.lines().filterNot { it.startsWith("#") || it.startsWith(":") }.joinToString("\n").trim(), 12f).apply { setTextIsSelectable(true) }, 8) }
        lateinit var read: Button; read = ui.button("Citește buletinul", ButtonKind.NORMAL) { read.isEnabled = false; box.removeAllViews(); ui.put(box, ui.text("Se descarcă…", 14f), 6)
            io.execute { val r = runCatching { PanelForm.download("https://services.swpc.noaa.gov/text/wwv.txt", 20000) }; main.post { if (!closed) { read.isEnabled = true; r.onSuccess(::fill).onFailure { box.removeAllViews(); ui.put(box, ui.text("Buletinul nu poate fi citit acum: ${it.message ?: "fără răspuns"}.", 14f), 6) } } } } }.apply { tag = "hf:noaa:read" }; ui.put(w, read, 6)
    }
    companion object { private const val FEW = 3; const val LOCATION = 8152 }
}
