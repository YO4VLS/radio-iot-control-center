package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

/** Values used by several modules, entered once, and the phone permissions they depend on. */
class SettingsPanel(private val a: Activity, private val root: LinearLayout, private val ask: () -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    private var finder: StationLocator? = null; private var note: TextView? = null; private var locator: android.widget.EditText? = null; private var closed = false
    private val anchors = ArrayList<Pair<String, View>>()
    fun close() { closed = true; finder?.stop() }

    /** Section buttons; the sections themselves follow on the same page. */
    fun header() {
        val c = ui.card(root, "Secțiuni")
        ui.rows(c, listOf("Limba", "Stația mea", "Radio", "Aspect", "Accesibilitate", "Consum", "Alerte", "Permisiuni", "Spațiu", "Copii").map { n -> ui.chip(n) { jump(n) }.apply { tag = "set:go:$n" } }, 3, 4)
    }
    /** A heading followed by the cards added in [build]. */
    fun section(name: String, build: () -> Unit) { val t = ui.text(name, 20f, true).apply { setPadding(0, ui.dp(8), 0, ui.dp(4)); tag = "set:$name" }; ui.put(root, t, 4); anchors += name to t; build() }
    private fun jump(n: String) { val v = anchors.firstOrNull { it.first == n }?.second ?: return; var y = 0; var p: View = v
        while (p !is ScrollView) { y += p.top; p = p.parent as? View ?: return }; p.smoothScrollTo(0, y) }

    /** Each language is written in itself, so it can be found from the other one. */
    fun language() {
        val c = ui.card(root, "Limba • Language"); val now = Tr.english
        ui.rows(c, listOf("Română" to false, "English" to true).map { (n, on) -> ui.chip((if (on == now) "✓ " else "") + n) { if (on != Tr.english) { prefs.edit().putString(Tr.PREF, if (on) "en" else "ro").commit(); Tr.apply(a); if (on && !Tr.english) form.toast("Limba nu a putut fi încărcată") else a.recreate() } }.apply { tag = "set:lang:" + if (on) "en" else "ro" } }, 2, 2)
        ui.put(c, ui.text("Se schimbă pe loc. Traducerea în engleză este în lucru: textele încă netraduse rămân în română. Jurnalul este numai în română.", 13f), 0)
    }

    fun station() {
        val c = ui.card(root, "Datele stației"); ui.put(c, ui.text("Le scrii o singură dată. Le folosesc APRS, emisia, jurnalul de legături, sateliții, propagarea și EmComm.", 13f), 8)
        val call = form.field(Station.call(a), caps = true) { Station.setCall(a, it) }.apply { tag = "set:call" }
        ui.labeled(c, "Indicativul meu", call, "Indicativul de bază, fără numărul APRS. Dacă lucrezi portabil, poți scrie și forma cu /P; APRS folosește numai forma acceptată de protocol.")
        val list = AprsSetup.ssids.let { s -> val now = Station.ssid(a); if (s.any { it.first == now }) s else s + (now to "ales anterior") }
        ui.labeled(c, "Numărul APRS (SSID)", form.spinner(list.map { (n, t) -> if (n == 0) t else "-$n • $t" }, list.indexOfFirst { it.first == Station.ssid(a) }) { Station.setSsid(a, list[it].first) }.apply { tag = "set:ssid" }, "Deosebește stațiile tale în APRS. Semnificațiile sunt convenții.")
        locator = form.field(Station.locator(a), caps = true) { if (own) Station.setLocator(a, it) else { OwnPlace.typed(a, it); showFollow() }; place(it) }.apply { tag = "set:locator" }
        ui.labeled(c, "Locatorul meu", locator!!, "Poziția aproximativă, de exemplu KN34AB. Folosit la distanțe, sateliți și propagare.")
        note = ui.text("", 13f); ui.put(c, note!!, 4); place(Station.locator(a))
        ui.rows(c, listOf(ui.button("Ia locatorul din GPS", ButtonKind.NORMAL) { gps() }.apply { tag = "set:gps" }, ui.button("Folosește-l și la Meteo", ButtonKind.NORMAL) { weather() }.apply { tag = "set:weather" }), 2, 2)
        follow = TrCheck(a).apply { text = "Locatorul urmează telefonul"; tag = "set:follow"; minHeight = ui.dp(48); setTextColor(ui.fg); isChecked = OwnPlace.following(a); setOnCheckedChangeListener { _, v -> if (!own) { OwnPlace.follow(a, v); if (v && StationLocator.allowed(a)) gps(); showFollow() } } }; ui.put(c, follow!!, 0)
        followText = ui.text("", 13f).apply { tag = "set:place" }; ui.put(c, followText!!, 4); allow = ui.button("", ButtonKind.NORMAL) { if (StationLocator.allowed(a) && OwnPlace.asked(a)) OwnPlace.askAlways(a) else ask() }.apply { tag = "set:allow" }; ui.put(c, allow!!, 0)
        homeCard = HomePlaceCard(a, ui, root, ask) { own = true; try { locator?.setText(Station.locator(a)) } finally { own = false }; showFollow() }; showFollow()
    }
    private var homeCard: HomePlaceCard? = null
    private var own = false; private var follow: android.widget.CheckBox? = null; private var followText: TextView? = null; private var allow: android.widget.Button? = null
    /** Also called when the user returns from Android's permission screen. */
    fun showFollow() { val ok = StationLocator.allowed(a); val always = OwnPlace.always(a); val on = OwnPlace.following(a); own = true; follow?.isChecked = on; own = false
        followText?.text = OwnPlace.state(ok, always, on, OwnPlace.needed(a)); allow?.text = if (ok) "Permite și cu aplicația închisă" else "Permite poziția"; allow?.visibility = if (always) View.GONE else View.VISIBLE; homeCard?.show() }
    private fun place(s: String) { note?.text = when { s.isBlank() -> "Locator necompletat."; HamMath.validLocator(s.trim()) -> HamMath.center(s.trim()).let { String.format(Locale.ROOT, "Centrul zonei: %.3f, %.3f", it.first, it.second) }; else -> "Locator incomplet. Exemplu: KN34 sau KN34AB." } }
    private fun gps() {
        if (!StationLocator.allowed(a)) { a.requestPermissions(StationLocator.permissions, LOCATION); return }
        note?.text = "Caut poziția…"; finder?.stop()
        finder = StationLocator(a, { l, _ -> if (!closed) { own = true; try { locator?.setText(HamMath.locator(l.latitude, l.longitude)) } finally { own = false } } }, { if (!closed) note?.text = it }).also { it.start() }
    }
    fun permissionResult(code: Int) { if (code == LOCATION && !closed) { if (StationLocator.allowed(a)) gps() else note?.text = "Locația nu este permisă. Scrie locatorul manual." } }
    private fun weather() {
        val l = Station.locator(a); if (!HamMath.validLocator(l)) { note?.text = "Completează întâi locatorul."; return }; val (y, x) = HamMath.center(l)
        TrDialog(a).setTitle("Schimbi locul prognozei?").setMessage("Prognoza va fi cerută pentru centrul locatorului $l.").setNegativeButton("Renunță", null).setPositiveButton("Schimbă") { _, _ ->
            a.getSharedPreferences("met-forecast", Context.MODE_PRIVATE).edit().putBoolean("auto", false).putString("lat", String.format(Locale.ROOT, "%.2f", y)).putString("lon", String.format(Locale.ROOT, "%.2f", x)).putString("name", "Zona $l").apply(); note?.text = "Meteo folosește acum zona $l și nu mai urmează telefonul. Schimbi din Meteo, la „Alege locul”." }.show()
    }
    fun radio() {
        val c = ui.card(root, "Receptoare și emisie"); val aprs = a.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)
        fun saved(key: String, default: String) = form.field(prefs.getString(key, default).orEmpty()) { prefs.edit().putString(key, it.trim()).apply() }.apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
        ui.labeled(c, "Corecția HackRF (PPM)", saved("hackPpm", "0").apply { tag = "set:hackppm" }, "Abaterea oscilatorului. Se aplică la recepție și la emisie. O poți măsura din SDR, cu „Calibrează cu un semnal cunoscut”.")
        ui.labeled(c, "Corecția RTL-SDR (PPM, număr întreg)", saved("sdrPpm", "0"))
        val names = PathChoice.all.map { if (it.path.isEmpty()) it.name else "${it.name} • ${it.path}" }; val now = aprs.getString("path", "WIDE1-1,WIDE2-1").orEmpty(); val i = PathChoice.all.indexOf(PathChoice.of(now))
        val shown = if (i < 0) names + "A mea • $now" else names
        ui.labeled(c, "Calea APRS prin radio", form.spinner(shown, if (i < 0) names.size else i) { k -> PathChoice.all.getOrNull(k)?.let { aprs.edit().putString("path", it.path).apply() } }.apply { tag = "set:path" }, "Câte repetoare pot retransmite pachetul. Mobil: WIDE1-1,WIDE2-1. Acasă: WIDE1-1.")
        ui.put(c, ui.text("Frecvența și modul se aleg în fiecare ecran, pentru că depind de ce faci.", 12f), 0)
    }
    fun permissions() {
        val c = ui.card(root, "Permisiuni și fundal"); ui.put(c, ui.text("Aplicația funcționează și fără ele, dar unele funcții lipsesc sau se opresc cu ecranul stins.", 13f), 6)
val state = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(c, state, 6); val app = a.applicationContext
        Thread { val l = runCatching { SelfCheck.run(app) }.getOrDefault(emptyList()).filter { i -> listOf("Baterie", "Notificări", "Alarme", "Locație", "Bluetooth", "Microfon").any { i.line.contains(it) } }
            a.runOnUiThread { if (!closed) l.forEach { i -> ui.put(state, ui.text(i.line, 14f), 4) } } }.start()
        val pkg = Uri.parse("package:${a.packageName}")
        fun open(vararg l: Intent) { if (l.none { i -> runCatching { a.startActivity(i) }.isSuccess }) Notice.makeText(a, "Android nu are acest ecran pe telefonul tău", Notice.LENGTH_LONG).show() }
        ui.put(c, ui.button("Permisiunile aplicației", ButtonKind.NORMAL) { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }, 4)
        ui.put(c, ui.button("Optimizarea bateriei", ButtonKind.NORMAL) { open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }, 4)
        if (android.os.Build.VERSION.SDK_INT >= 31) ui.put(c, ui.button("Alarme exacte pentru sateliți", ButtonKind.NORMAL) { open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg), Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)) }, 0)
    }
    companion object { const val LOCATION = 7841 }
}
