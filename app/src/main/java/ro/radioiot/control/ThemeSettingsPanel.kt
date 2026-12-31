package ro.radioiot.control

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout

/** Appearance settings. [changed] redraws the activity without recreating it, so active sessions survive. */
class ThemeSettingsPanel(private val a: Activity, private val root: LinearLayout, private val changed: () -> Unit) {
    private val ui = PanelUi(a)
    private val prefs = a.getSharedPreferences(AppTheme.PREFS, Context.MODE_PRIVATE)
    private fun save(edit: SharedPreferences.Editor.() -> Unit) { prefs.edit().apply(edit).apply(); changed() }

    private fun option(parent: LinearLayout, tag: String, title: String, detail: String, selected: Boolean, colors: List<Int>, tap: () -> Unit) {
        val row = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = ui.dp(60)
            setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10))
            background = ui.ripple(if (selected) ui.accentSoft else ui.surface2, 16, if (selected) ui.accent else null)
            isClickable = true; isFocusable = true; isSelected = selected; this.tag = tag
            contentDescription = "$title. $detail" + if (selected) ". Selectat" else ""
            setOnClickListener { ui.action("Setări aspect", tap) }
        }
        colors.forEach { row.addView(View(a).apply { background = ui.swatch(it) }, LinearLayout.LayoutParams(ui.dp(22), ui.dp(22)).apply { rightMargin = ui.dp(6) }) }
        val texts = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(8), 0, 0, 0) }
        texts.addView(ui.text(title, 16f, true)); texts.addView(ui.text(detail, 13f))
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (selected) row.addView(ui.text("Selectat", 13f).apply { setTextColor(ui.accent); setPadding(ui.dp(10), 0, 0, 0) })
        ui.put(parent, row, 8)
    }

    fun render() {
        val mode = AppTheme.mode(prefs.getString("themeMode", null))
        val accent = AppTheme.accent(prefs.getString("themeAccent", null))
        val dexAuto = prefs.getBoolean("themeDexAuto", true)

        val accents = ui.card(root, "Culoare")
        ThemeAccent.entries.forEach { x ->
            option(accents, "accent:${x.id}", x.label, x.detail, x == accent, listOf(if (AppTheme.palette.light) x.lightColor else x.dark)) { save { putString("themeAccent", x.id) } }
        }
        val themes = ui.card(root, "Temă")
        if (AppTheme.desktop && dexAuto) ui.put(themes, ui.text("Acum este activă tema DeX / monitor. Alegerea de mai jos se aplică pe ecranul telefonului.", 13f))
        ThemeMode.entries.forEach { x ->
            val p = AppTheme.resolve(x, accent, dexAuto = false, desktop = false, night = true)
            option(themes, "theme:${x.id}", x.label, x.detail, x == mode, listOf(p.bg, p.surface2, p.accent)) { save { putString("themeMode", x.id) } }
        }
        val dex = ui.card(root, "Samsung DeX și monitoare")
        ui.put(dex, TrCheck(a).apply {
            text = "Folosește automat tema DeX pe monitor"; isChecked = dexAuto; tag = "theme:dexAuto"; minHeight = ui.dp(48)
            setOnCheckedChangeListener { _, v -> save { putBoolean("themeDexAuto", v) } }
        })
        ui.put(dex, ui.text((if (AppTheme.desktop) "Monitor sau DeX detectat." else "Rulează pe ecranul telefonului.") +
            " Fereastră ${a.resources.configuration.screenWidthDp} × ${a.resources.configuration.screenHeightDp} dp.", 13f))
        ui.put(dex, ui.text("Cardurile se așază pe 2–3 coloane când au loc, iar meniul lateral se poate restrânge.\n\nF1 arată tastele și le poți schimba. Un fișier tras din altă fereastră se deschide după ce confirmi.", 13f))

        val both = ui.card(root, "Telefon și monitor, împreună")
        ui.put(both, ui.text("Aplicația rămâne pe telefon și apare în același timp pe monitor. Ce faci pe un ecran se vede și pe celălalt, iar conexiunile rămân unice.", 14f), 6)
        val says = ui.text(if (!Mirror.supported) "Este nevoie de Android 14 sau mai nou." else if (Mirror.open) "Este pornit acum." else "", 13.5f).apply { tag = "mirror:says" }
        ui.put(both, ui.button(if (Mirror.open) "Închide pe monitor" else "Arată și pe monitor", ButtonKind.PRIMARY) { if (Mirror.open) { Mirror.stop(); says.text = "Închis pe monitor." } else says.text = Mirror.start(a) ?: "S-a cerut deschiderea pe monitor." }.apply { tag = "mirror:start"; isEnabled = Mirror.supported }, 4); ui.put(both, says, 4)
        ui.put(both, TrCheck(a).apply { text = "Iconiță separată, pentru desktopul DeX"; tag = "mirror:icon"; minHeight = ui.dp(48); isChecked = Mirror.hasIcon(a); setOnCheckedChangeListener { _, v -> Mirror.setIcon(a, v) } }, 0)
        ui.put(both, ui.text("Pe monitor apare aranjarea de telefon, într-o fereastră care se poate mări. Scrii cu tastatura fizică. Ecranul telefonului rămâne aprins cât timp fereastra de pe monitor este deschisă. Butonul PTT ținut apăsat se folosește numai de pe telefon.", 13f), 0)

        val shape = ui.card(root, "Aranjarea paginilor")
        ui.put(shape, ui.text(if (AppTheme.desktop) "Se aplică pe monitor. Telefonul are propria alegere." else "Se aplică pe telefon și pe tabletă. Monitorul are propria alegere, reglabilă din DeX.", 13f))
        LayoutChoice.entries.forEach { x -> option(shape, "layout:${x.id}", x.label, x.detail, x == AppTheme.layout, emptyList()) { save { putString(AppTheme.layoutKey(AppTheme.desktop), x.id) } } }

        val size = ui.card(root, "Mărimea interfeței")
        ui.put(size, ui.text(if (AppTheme.desktop) "Se aplică pe monitor. Telefonul își păstrează propria mărime." else "Se aplică pe telefon. Monitorul are propria mărime, reglabilă din DeX.", 13f))
        AppTheme.scales.forEach { n ->
            option(size, "scale:$n", "$n%", when (n) { 90 -> "Compact, mai multe informații"; 100 -> "Normal"; 115 -> "Mare"; 130 -> "Foarte mare, monitor privit de la distanță"; else -> "Pentru vedere slabă; unele rânduri devin mai lungi" }, n == AppTheme.scale, emptyList()) {
                save { putInt(AppTheme.scaleKey(AppTheme.desktop), n) }
            }
        }
    }
}
