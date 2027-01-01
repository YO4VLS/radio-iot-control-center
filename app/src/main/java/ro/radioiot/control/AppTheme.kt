package ro.radioiot.control

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.Display
import android.view.WindowInsetsController

/** Colors for one resolved theme. Status colors are always accompanied by words in the UI. */
data class Palette(
    val light: Boolean, val outlines: Boolean,
    val bg: Int, val surface: Int, val surface2: Int, val stroke: Int, val fg: Int, val muted: Int,
    val accent: Int, val accentSoft: Int, val onAccent: Int,
    val good: Int, val warn: Int, val danger: Int, val dangerSoft: Int
)

enum class ThemeMode(val id: String, val label: String, val detail: String) {
    DARK("dark", "Întunecat", "Grafit, pentru interior și seara"),
    LIGHT("light", "Luminos", "Contrast mare, pentru afară la soare"),
    OLED("oled", "Negru OLED", "Fundal negru, consum mic pe ecran OLED"),
    AUTO("auto", "Automat", "Urmează tema telefonului"),
    DEX("dex", "DeX / monitor", "Tonuri mai deschise și contururi clare pentru monitoare LCD")
}

enum class ThemeAccent(val id: String, val label: String, val detail: String, val dark: Int, val soft: Int, val on: Int, val lightColor: Int, val lightSoft: Int) {
    MINT("mint", "Verde-mentă", "Implicit", 0xff5ee9d3.toInt(), 0xff17332f.toInt(), 0xff06211d.toInt(), 0xff006b5f.toInt(), 0xffcdeee8.toInt()),
    AMBER("amber", "Chihlimbar", "Aspect de stație radio clasică", 0xffffb547.toInt(), 0xff3a2b14.toInt(), 0xff261700.toInt(), 0xff855000.toInt(), 0xffffe6bf.toInt()),
    BLUE("blue", "Albastru electric", "Cel mai distinct de culorile de stare", 0xff6ba6ff.toInt(), 0xff1b2c47.toInt(), 0xff04152f.toInt(), 0xff1457b8.toInt(), 0xffd7e6ff.toInt())
}

enum class ButtonKind { PRIMARY, NORMAL, DANGER;
    companion object {
        private val primary = listOf("▶", "Pornește", "Salvează")
        private val transmits = listOf("Pornește beacon")
        private val danger = listOf("■", "Stop", "Oprește", "Șterge", "Golește")
        /** Only start/save and stop/delete stand out. Writing, flashing and transmitting stay neutral on purpose. */
        fun of(label: String): ButtonKind = when {
            transmits.any { label.startsWith(it) } -> NORMAL
            danger.any { label.startsWith(it) } -> DANGER
            primary.any { label.startsWith(it) } -> PRIMARY
            else -> NORMAL
        }
    }
}

/** Width rules in dp, after the interface scale is applied. */
/** How the pages are arranged: after the window, or as the owner chose. */
enum class LayoutChoice(val id: String, val label: String, val detail: String) {
    AUTO("auto", "Automat", "După lățimea ferestrei: telefon, tabletă sau desktop"),
    PHONE("phone", "Telefon", "Meniu jos, o singură coloană"),
    TABLET("tablet", "Tabletă sau Fold", "Meniu jos, două coloane unde încap"),
    DESKTOP("desktop", "Desktop", "Meniu lateral, de la 600 dp lățime")
}

object DesktopLayout {
    const val WIDE = 760
    /** From here a window has room for cards side by side: an opened Fold, a small tablet, half of a monitor. */
    const val MEDIUM = 600
    /** Narrower windows start with the side menu reduced to icons, so that the page keeps two columns. */
    const val ROOMY = 1000
    /** From here the tools of the header show their names; below it the title would be cut. */
    const val NAMED = 1240
    fun choice(id: String?) = LayoutChoice.entries.firstOrNull { it.id == id } ?: LayoutChoice.AUTO
    /** With the menu at the side. */
    fun wide(widthDp: Int, choice: LayoutChoice = AppTheme.layout) = when (choice) { LayoutChoice.AUTO -> widthDp >= WIDE; LayoutChoice.DESKTOP -> widthDp >= MEDIUM; else -> false }
    /** With cards and buttons side by side. */
    fun multi(widthDp: Int, choice: LayoutChoice = AppTheme.layout) = choice != LayoutChoice.PHONE && widthDp >= MEDIUM
    /** Columns of module cards for a content area; a column is never narrower than on a small phone. */
    fun columns(contentDp: Int, choice: LayoutChoice = AppTheme.layout) = when { choice == LayoutChoice.PHONE || contentDp < 640 -> 1; contentDp < 1500 -> 2; else -> 3 }
    /** The owner's choice is kept separately for narrow and for roomy windows. */
    fun menuKey(widthDp: Int) = if (widthDp < ROOMY) "sidebarCollapsedNarrow" else "sidebarCollapsed"
    /** Tiles per row on the dashboard; five is skipped so that twelve tiles always fill their rows. */
    fun tiles(contentDp: Int, wide: Boolean) = when {
        !wide -> if (contentDp >= 320) 2 else 1
        contentDp < 600 -> 2
        contentDp < 960 -> 3
        contentDp < 1400 -> 4
        else -> 6
    }
}

object AppTheme {
    const val PREFS = "radio_iot"
    val scales = listOf(90, 100, 115, 130, 150, 175)

    @Volatile var palette: Palette = resolve(ThemeMode.DARK, ThemeAccent.MINT, dexAuto = true, desktop = false, night = true)
        private set
    /** Percent; phone and monitor keep separate values. */
    @Volatile var scale = 100
        private set
    @Volatile var bold = false
        private set
    @Volatile var leftHand = false
        private set
    @Volatile var desktop = false
        private set
    @Volatile var layout = LayoutChoice.AUTO
        private set

    fun mode(id: String?) = ThemeMode.entries.firstOrNull { it.id == id } ?: ThemeMode.DARK
    fun accent(id: String?) = ThemeAccent.entries.firstOrNull { it.id == id } ?: ThemeAccent.MINT
    fun scale(value: Int) = if (value in scales) value else 100
    fun layoutKey(desktop: Boolean) = if (desktop) "layoutChoiceDesktop" else "layoutChoice"
    fun scaleKey(desktop: Boolean) = if (desktop) "uiScaleDesktop" else "uiScale"

    fun resolve(mode: ThemeMode, accent: ThemeAccent, dexAuto: Boolean, desktop: Boolean, night: Boolean): Palette {
        val effective = when {
            desktop && dexAuto -> ThemeMode.DEX
            mode == ThemeMode.AUTO -> if (night) ThemeMode.DARK else ThemeMode.LIGHT
            else -> mode
        }
        // Amber is close to the usual warning yellow, so warnings turn coral with that accent.
        val warn = if (accent == ThemeAccent.AMBER) 0xffff9a80.toInt() else 0xfff5bd6a.toInt()
        fun dark(outlines: Boolean, bg: Long, surface: Long, surface2: Long, stroke: Long, muted: Long) = Palette(false, outlines,
            bg.toInt(), surface.toInt(), surface2.toInt(), stroke.toInt(), 0xfff3f4f5.toInt(), muted.toInt(),
            accent.dark, accent.soft, accent.on, 0xff67daa3.toInt(), warn, 0xffffb0a8.toInt(), 0xff43201d.toInt())
        return when (effective) {
            ThemeMode.LIGHT -> Palette(true, true, 0xfff1f3f5.toInt(), 0xffffffff.toInt(), 0xffe5e8ec.toInt(), 0xffc9cfd6.toInt(),
                0xff14171a.toInt(), 0xff4b545e.toInt(), accent.lightColor, accent.lightSoft, 0xffffffff.toInt(),
                0xff0b6b42.toInt(), if (accent == ThemeAccent.AMBER) 0xffa8321a.toInt() else 0xff855000.toInt(), 0xff9c2015.toInt(), 0xffffdad5.toInt())
            ThemeMode.OLED -> dark(true, 0xff000000, 0xff0c0d0f, 0xff1d2024, 0xff2c3035, 0xffa9afb6)
            ThemeMode.DEX -> dark(true, 0xff17191d, 0xff22262b, 0xff31363d, 0xff434a53, 0xffb9c0c8)
            else -> dark(false, 0xff0f1012, 0xff1a1c1f, 0xff272a2e, 0xff353a40, 0xffa9afb6)
        }
    }

    /** Bright series colors are unreadable on white, so the light theme darkens them. */
    fun series(color: Int): Int {
        if (!palette.light) return color
        fun part(shift: Int) = (((color ushr shift) and 255) * 55 / 100) shl shift
        return (color and 0xff000000.toInt()) or part(16) or part(8) or part(0)
    }

    /** DeX (Samsung flag), Android desk mode, or a window on an external display. */
    fun isDesktop(a: Activity): Boolean {
        val c = a.resources.configuration
        if (c.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_DESK) return true
        val samsung = runCatching {
            val type = c.javaClass
            type.getField("SEM_DESKTOP_MODE_ENABLED").getInt(type) == type.getField("semDesktopModeEnabled").getInt(c)
        }.getOrDefault(false)
        if (samsung) return true
        val display = if (Build.VERSION.SDK_INT >= 30) runCatching { a.display }.getOrNull()
            else @Suppress("DEPRECATION") a.windowManager.defaultDisplay
        return display != null && display.displayId != Display.DEFAULT_DISPLAY
    }

    private fun colours(c: Context, desktop: Boolean): Palette {
        val prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun text(key: String) = runCatching { prefs.getString(key, null) }.getOrNull()
        val night = (c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK).let {
            if (it == Configuration.UI_MODE_NIGHT_UNDEFINED) c.getSystemService(UiModeManager::class.java)?.nightMode != UiModeManager.MODE_NIGHT_NO
            else it == Configuration.UI_MODE_NIGHT_YES
        }
        return resolve(mode(text("themeMode")), accent(text("themeAccent")), runCatching { prefs.getBoolean("themeDexAuto", true) }.getOrDefault(true), desktop, night)
            .let { if (runCatching { prefs.getBoolean("strongContrast", false) }.getOrDefault(false)) Contrast.strong(it) else it }
    }
    /** Colours for a screen that Android restores without the main one; the main screen then refines them with [apply]. */
    fun restore(c: Context) { palette = colours(c, c.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_DESK) }

    /** Re-reads settings and applies them to the activity; safe to call before every redraw. */
    fun apply(a: Activity) {
        Tr.apply(a)
        val prefs = a.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun text(key: String) = runCatching { prefs.getString(key, null) }.getOrNull()
        fun flag(key: String) = runCatching { prefs.getBoolean(key, false) }.getOrDefault(false)
        val accent = accent(text("themeAccent"))
        desktop = isDesktop(a)
        scale = scale(runCatching { prefs.getInt(scaleKey(desktop), 100) }.getOrDefault(100))
        layout = DesktopLayout.choice(text(layoutKey(desktop)))
        palette = colours(a, desktop); bold = flag("boldText"); leftHand = flag("leftHand")
        // Names instead of the R class: build-apk-local.sh compiles the sources without generated code.
        fun style(name: String) = a.resources.getIdentifier(name, "style", a.packageName)
        style(if (palette.light) "AppTheme.Light" else "AppTheme").takeIf { it != 0 }?.let { a.setTheme(it) }
        val suffix = accent.id.replaceFirstChar { it.uppercase() } + if (palette.light) "Light" else ""
        style("Accent.$suffix").takeIf { it != 0 }?.let { a.theme.applyStyle(it, true) }
    }

    @Suppress("DEPRECATION")
    fun window(a: Activity) {
        a.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.bg))
        a.window.statusBarColor = palette.bg
        a.window.navigationBarColor = palette.bg
        if (Build.VERSION.SDK_INT >= 30) {
            val bits = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            a.window.decorView.windowInsetsController?.setSystemBarsAppearance(if (palette.light) bits else 0, bits)
        } else {
            val bits = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or (if (Build.VERSION.SDK_INT >= 26) android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0)
            val v = a.window.decorView
            v.systemUiVisibility = if (palette.light) v.systemUiVisibility or bits else v.systemUiVisibility and bits.inv()
        }
    }
}
