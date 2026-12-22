package ro.radioiot.control

import android.app.Activity
import android.view.View
import android.widget.*
import java.util.Locale

/** Result of the guided setup. It contains no passcode and no permission to transmit. */
data class AprsSetup(val call: String, val profile: Int, val symbol: String, val comment: String, val position: Pair<Double, Double>?) {
    val path get() = path(profile)
    val interval get() = if (profile == 1) 15 else 5
    val internet get() = profile == 2
    /** Region asked from the internet server, rounded to about ten kilometres; null keeps the current one. */
    val filter get() = position?.let { String.format(Locale.ROOT, "r/%.1f/%.1f/100", it.first, it.second) }

    companion object {
        val profiles = listOf("România • mobil, prin radio", "România • stație fixă, prin radio", "Internet, fără radio", "ISS • 145,825 MHz", "ISS • 437,825 MHz")
        /** Conventions, not rules; only the common ones are offered. */
        val ssids = listOf(0 to "fără SSID • stația principală, acasă", 9 to "mașină", 7 to "stație portabilă", 5 to "telefon sau altă rețea", 6 to "satelit, activități speciale", 8 to "barcă, al doilea mobil", 10 to "internet, iGate", 13 to "stație meteo")
        private val placeholders = setOf("N0CALL", "NOCALL", "MYCALL", "CALLSIGN")
        fun path(profile: Int) = when (profile) { 0 -> "WIDE1-1,WIDE2-1"; 1 -> "WIDE1-1"; 2 -> ""; else -> "ARISS" }
        fun ssid(profile: Int) = when (profile) { 0 -> 9; 1 -> 0; 2 -> 5; else -> 6 }
        fun symbol(profile: Int) = when (profile) { 0 -> "/>"; 1 -> "/-"; 2 -> "/["; else -> "/-" }
        fun join(base: String, ssid: Int) = base.trim().uppercase(Locale.ROOT) + if (ssid == 0) "" else "-$ssid"
        fun callProblem(base: String): String? { val b = base.trim().uppercase(Locale.ROOT); return when { b.isEmpty() -> "Scrie indicativul tău."; '-' in b -> "Scrie indicativul fără SSID; îl alegi mai jos."
            b in placeholders -> "Acesta este un exemplu, nu un indicativ alocat."; !AprsProtocol.validCall(b) || b.length < 3 || b.none(Char::isDigit) || b.none(Char::isLetter) -> "Indicativ invalid: 3–6 litere și cifre."; else -> null } }
        fun commentProblem(s: String): String? = when { s.length > 43 -> "Cel mult 43 de caractere (ai ${s.length})."; s.any { it.code !in 32..126 || it == '|' || it == '~' } -> "Numai litere fără diacritice, cifre și semne simple."; else -> null }
        /** Locator with at least six characters, or decimal latitude and longitude. */
        fun position(text: String): Pair<Double, Double>? {
            val t = text.trim(); if (HamMath.validLocator(t)) return if (t.length >= 6) HamMath.center(t) else null
            val v = Regex("^(-?\\d{1,2}[.]\\d+)\\s*[,; ]\\s*(-?\\d{1,3}[.]\\d+)$").matchEntire(t)?.groupValues ?: return null
            val lat = v[1].toDouble(); val lon = v[2].toDouble(); return if (lat in -90.0..90.0 && lon in -180.0..180.0) lat to lon else null
        }
    }
}

/** Four short steps inside the APRS screen. Nothing is saved before the last one and nothing is ever transmitted from here. */
class AprsSetupCard(private val a: Activity, private val ui: PanelUi, private val symbols: ((String) -> Unit) -> Unit, private val locate: ((Double, Double) -> Unit, (String) -> Unit) -> Unit, private val later: () -> Unit, private val done: (AprsSetup) -> Unit) {
    private val form = PanelForm(a, ui); val view = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private var step = 0; private var profile = 0; private var base = ""; private var ssid = 9; private var symbol = "/>"; private var comment = ""; private var place = ""; private var touched = false
    private var note: TextView? = null
    fun open(call: String, profile: Int, symbol: String, comment: String, position: Pair<Double, Double>?) {
        this.profile = profile.coerceIn(0, 4); base = call.substringBefore('-'); touched = call.isNotBlank(); ssid = if (touched) call.substringAfter('-', "0").toIntOrNull() ?: 0 else AprsSetup.ssid(this.profile)
        this.symbol = if (touched && symbol.length == 2) symbol else AprsSetup.symbol(this.profile); this.comment = comment; place = position?.let { String.format(Locale.ROOT, "%.5f, %.5f", it.first, it.second) }.orEmpty(); step = 0; view.visibility = View.VISIBLE; show()
    }
    fun message(s: String) { if (view.visibility == View.VISIBLE) note?.text = s }
    fun close() { view.visibility = View.GONE; view.removeAllViews() }
    private fun problem() = when (step) { 1 -> AprsSetup.callProblem(base); 2 -> AprsSetup.commentProblem(comment); 3 -> if (place.isNotBlank() && AprsSetup.position(place) == null) "Poziție neclară. Exemple: KN34AB sau 45.0000, 25.0000" else null; else -> null }
    private fun show() {
        view.removeAllViews(); val c = ui.card(view, "Configurare APRS • pasul ${step + 1} din 5")
        when (step) {
            0 -> { ui.put(c, ui.text("Cum folosești APRS?", 15f, true), 4)
                ui.put(c, form.spinner(AprsSetup.profiles, profile) { i -> if (i != profile) { profile = i; if (!touched) { ssid = AprsSetup.ssid(i); symbol = AprsSetup.symbol(i) }; show() } }.apply { tag = "aprs:setup:profile" })
                ui.put(c, ui.text(when (profile) { 0 -> "Frecvența europeană este 144,800 MHz. O setezi tu în radio. Cale: ${AprsSetup.path(0)}."; 1 -> "144,800 MHz, setată în radio. Un singur salt și un beacon la 15 minute, ca să nu încarci rețeaua."; 2 -> "Recepție prin internet, fără radio. Pentru publicare îți trebuie passcode-ul propriu, cerut la fiecare sesiune."; else -> "Cale: ARISS, fără WIDE. Stația de pe ISS schimbă frecvența și modul; verifică starea ARISS înainte de fiecare trecere." }, 13f), 4) }
            1 -> { ui.labeled(c, "Indicativul tău, fără SSID", form.field(base, caps = true) { base = it }.apply { tag = "aprs:setup:call" })
                val l = AprsSetup.ssids.let { s -> if (s.any { it.first == ssid }) s else s + (ssid to "ales anterior") }
                ui.labeled(c, "SSID", form.spinner(l.map { (n, t) -> if (n == 0) t else "-$n • $t" }, l.indexOfFirst { it.first == ssid }) { i -> ssid = l[i].first })
                ui.put(c, ui.text("SSID-ul deosebește stațiile aceluiași indicativ. Semnificațiile sunt convenții, nu reguli.", 12f), 2) }
            2 -> { val row = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
                row.addView(AprsGlyphView(a, symbol[0], symbol[1], 0xff64a9ff.toInt()), LinearLayout.LayoutParams(ui.dp(48), ui.dp(48)).apply { marginEnd = ui.dp(14) }); row.addView(ui.text(AprsSymbols.name(symbol[0], symbol[1]), 16f, true)); ui.put(c, row, 6)
                ui.put(c, ui.button("Alege alt simbol") { symbols { symbol = it; touched = true; show() } }); ui.labeled(c, "Comentariu (opțional, public)", form.field(comment) { comment = it }.apply { tag = "aprs:setup:comment" }) }
            3 -> { ui.put(c, ui.text(if (profile == 1) "Poziția stației fixe" else "Poziția de pornire (opțională)", 15f, true), 4)
                ui.labeled(c, "Locator sau latitudine, longitudine", form.field(place, caps = true) { place = it }.apply { tag = "aprs:setup:place" })
                ui.put(c, ui.button("Ia poziția din GPS") { note?.text = "Caut poziția…"; locate({ y, x -> if (step == 3 && view.visibility == View.VISIBLE) { place = String.format(Locale.ROOT, "%.5f, %.5f", y, x); show() } }, { note?.text = it }) })
                ui.put(c, ui.text((if (profile == 1) "Un beacon din poziția exactă arată public unde locuiești. Un locator de 6 caractere arată doar zona." else "Trackerul folosește oricum GPS-ul când îl pornești. Poziția de aici ajută la hartă, distanțe și trecerile ISS.") + " Rămâne pe telefon până când trimiți tu un beacon.", 12f), 2) }
            else -> { val s = result(); val f = s.filter
                ui.put(c, ui.text(listOfNotNull("Indicativ: ${s.call}", "Mod: ${AprsSetup.profiles[profile]}", "Cale: ${s.path.ifBlank { "nu se folosește" }}", "Interval beacon: ${s.interval} minute", "Simbol: ${AprsSymbols.name(symbol[0], symbol[1])}", "Comentariu: ${comment.ifBlank { "—" }}", "Poziție: ${place.ifBlank { "din GPS, la pornirea trackerului" }}",
                    if (f != null) "Zonă cerută serverului de internet: 100 km în jurul poziției rotunjite" else null).joinToString("\n"), 14f).apply { tag = "aprs:setup:summary" }, 4)
                ui.put(c, ui.text("Salvarea nu pornește nimic: nici emisia, nici trackerul, nici publicarea poziției.", 13f, true), 2) }
        }
        note = ui.text("", 13f, true).apply { tag = "aprs:setup:note"; setTextColor(AppTheme.palette.warn) }; ui.put(c, note!!, 2)
        val back = ui.button(if (step == 0) "Mai târziu" else "Înapoi") { if (step == 0) { close(); later() } else { step--; show() } }.apply { tag = "aprs:setup:back" }
        val next = ui.button(if (step == 4) "Salvează" else "Continuă", ButtonKind.PRIMARY) { val p = problem(); if (p != null) note?.text = p else if (step < 4) { step++; show() } else { val s = result(); close(); done(s) } }.apply { tag = "aprs:setup:next" }
        ui.rows(c, listOf(back, next), 2, 0)
    }
    private fun result() = AprsSetup(AprsSetup.join(base, ssid), profile, symbol, comment, AprsSetup.position(place))
}
