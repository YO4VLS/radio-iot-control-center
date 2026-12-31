package ro.radioiot.control

import android.app.Activity
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.widget.CheckBox
import android.widget.LinearLayout
import org.json.JSONArray

/** How much the application asks from the phone. Each value below is used by a page or a service. */
enum class PowerMode(val id: String, val label: String, val detail: String, val screenMs: Long, val homeMs: Long, val bleScan: Int, val gpsMs: Long) {
    SAVE("save", "Economie", "Graficele SDR și cardurile de pe Acasă se schimbă mai rar, căutarea de drone este mai rară, iar trackerul APRS citește GPS-ul la 30 de secunde", 200, 10_000, ScanSettings.SCAN_MODE_BALANCED, 30_000),
    NORMAL("normal", "Echilibrat", "Potrivit pentru cele mai multe telefoane", 80, 3_000, ScanSettings.SCAN_MODE_LOW_LATENCY, 15_000),
    FAST("fast", "Performanță", "Grafice mai fluide și carduri mai proaspete; consumă mai mult", 45, 1_500, ScanSettings.SCAN_MODE_LOW_LATENCY, 10_000);
    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: NORMAL
        fun now(c: Context) = of(runCatching { c.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE).getString("powerMode", null) }.getOrNull())
    }
}

/** Order of the side menu: modules inside their group, and the groups themselves. */
object MenuOrder {
    fun read(c: Context, key: String): List<String> = runCatching { JSONArray(c.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE).getString(key, "[]")).let { a -> (0 until a.length()).map(a::getString) } }.getOrDefault(emptyList())
    fun write(c: Context, key: String, l: List<String>) = c.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE).edit().putString(key, JSONArray(l).toString()).apply()
    /** Moves [name] one place up or down, or to the start or the end. */
    fun step(order: List<String>, name: String, by: Int): List<String> { val i = order.indexOf(name); if (i < 0) return order
        return order.toMutableList().apply { removeAt(i); add((i.toLong() + by).coerceIn(0, size.toLong()).toInt(), name) } }
}

/** Contrast between two colours as WCAG defines it, 1 to 21. */
object Contrast {
    private fun part(v: Int): Double { val c = v / 255.0; return if (c <= .04045) c / 12.92 else Math.pow((c + .055) / 1.055, 2.4) }
    private fun light(c: Int) = .2126 * part(c shr 16 and 255) + .7152 * part(c shr 8 and 255) + .0722 * part(c and 255)
    fun ratio(a: Int, b: Int): Double { val x = light(a); val y = light(b); return (maxOf(x, y) + .05) / (minOf(x, y) + .05) }
    /** Secondary words as bright as the main ones, and every edge visible. */
    fun strong(p: Palette): Palette { val ink = if (p.light) 0xff000000.toInt() else 0xffffffff.toInt(); return p.copy(outlines = true, bg = if (p.light) 0xffffffff.toInt() else 0xff000000.toInt(), fg = ink, muted = ink, stroke = if (p.light) 0xff4b545e.toInt() else 0xffb9c0c8.toInt()) }
}

/** Accessibility, side of the menu and power use. [changed] redraws the page. */
class ComfortPanel(private val a: Activity, private val root: LinearLayout, private val changed: () -> Unit) {
    private val ui = PanelUi(a); private val prefs = a.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE)
    private fun flag(p: LinearLayout, key: String, title: String, detail: String, start: Boolean = false) { ui.put(p, TrCheck(a).apply { text = title; tag = "comfort:$key"; minHeight = ui.dp(48); setTextColor(ui.fg); isChecked = prefs.getBoolean(key, start)
        setOnCheckedChangeListener { _, v -> prefs.edit().putBoolean(key, v).apply(); changed() } }, 0); ui.put(p, ui.text(detail, 13f), 8) }
    fun access() {
        val c = ui.card(root, "Văz")
        flag(c, "strongContrast", "Contrast mare", "Text alb pe negru sau negru pe alb și margini vizibile la toate cardurile.")
        flag(c, "boldText", "Text îngroșat", "Toate textele, nu numai titlurile.")
        ui.put(c, ui.text("Textul mai mare se alege la Aspect, până la 175%. Aplicația respectă și mărimea textului din Android. Stările importante sunt scrise și în cuvinte, nu numai prin culoare.", 13f), 4)
        val h = ui.card(root, "Mâini și meniu")
        flag(h, "leftHand", "Pentru stângaci", "Meniul de jos și butoanele de sus se așază invers, iar uneltele hărților trec în stânga.")
        flag(h, "menuRight", "Meniul lateral în dreapta", "Pe monitor, DeX și tabletă.")
        ui.put(h, ui.text("Click dreapta pe un modul din meniul lateral îl mută sau schimbă partea meniului. Pe ecran tactil, ține apăsat. Click dreapta în pagină deschide comenzile generale.\n\nCu tastatura: Tab trece prin butoane, Enter apasă, iar Ctrl+F caută orice modul.", 13f), 4)
        ui.put(h, ui.button("Ordinea inițială a meniului", ButtonKind.NORMAL) { MenuOrder.write(a, "menuOrder", emptyList()); MenuOrder.write(a, "menuGroups", emptyList()); changed() }.apply { tag = "comfort:reset" }, 4)
        val k = ui.card(root, "Tastatură")
        flag(k, TypeRule.PREF, "Ascunde tastatura de pe ecran când este conectată una fizică", "Dacă nu mai poți scrie, debifează: unele huburi și mouse-uri se prezintă greșit ca tastaturi. Pe ecranul telefonului, cu DeX pornit, tastatura de pe ecran rămâne.", true)
        val t = ui.card(root, "Ecran citit cu voce, comandă prin voce sau comutator"); ui.put(t, ui.text("TalkBack, Voice Access și Switch Access se pornesc din Android. Hărțile, spectrul și cascada sunt desene: valorile importante apar și ca text lângă ele.", 13f), 4)
        ui.put(t, ui.button("Deschide accesibilitatea din Android", ButtonKind.NORMAL) { a.startActivity(android.content.Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.apply { tag = "comfort:android" }, 4)
    }
    fun power() {
        val c = ui.card(root, "Baterie sau performanță"); val now = PowerMode.now(a)
        PowerMode.entries.forEach { m -> ui.put(c, ui.chip(m.label, m == now) { prefs.edit().putString("powerMode", m.id).apply(); AppLog.note("CONSUM", m.label); changed() }.apply { tag = "power:${m.id}"; contentDescription = m.label + ". " + m.detail + if (m == now) ". Selectat" else "" }, 2); ui.put(c, ui.text(m.detail + ".", 13f), 8) }
        ui.put(c, ui.text("Decodarea și sunetul SDR au aceeași calitate în toate. Se aplică la următoarea pornire a căutării sau a trackerului.", 13f), 4)
    }
}
