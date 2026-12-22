package ro.radioiot.control

/** v0.23: every theme and accent combination stays readable, and settings fall back safely. */
object AppThemeV23Test {
    private fun luminance(c: Int): Double {
        fun part(shift: Int) = ((c ushr shift) and 255) / 255.0
        fun linear(v: Double) = if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
        return .2126 * linear(part(16)) + .7152 * linear(part(8)) + .0722 * linear(part(0))
    }
    private fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
    }

    @JvmStatic fun main(args: Array<String>) {
        for (mode in ThemeMode.entries) for (accent in ThemeAccent.entries) for (night in listOf(true, false)) {
            val p = AppTheme.resolve(mode, accent, dexAuto = true, desktop = false, night = night)
            fun readable(name: String, text: Int, back: Int, min: Double = 4.5) =
                check(contrast(text, back) >= min) { "$mode/$accent/night=$night $name: ${contrast(text, back)}" }
            for (back in listOf(p.bg, p.surface, p.surface2)) {
                readable("fg", p.fg, back, 7.0); readable("muted", p.muted, back); readable("accent", p.accent, back)
                readable("good", p.good, back); readable("warn", p.warn, back)
            }
            readable("primary button", p.onAccent, p.accent); readable("danger button", p.danger, p.dangerSoft)
            readable("selected", p.accent, p.accentSoft); readable("selected title", p.fg, p.accentSoft); readable("selected detail", p.muted, p.accentSoft)
            check(p.warn != p.accent)
        }

        // Defaults and damaged settings.
        check(AppTheme.mode(null) == ThemeMode.DARK && AppTheme.accent(null) == ThemeAccent.MINT)
        check(AppTheme.mode("x") == ThemeMode.DARK && AppTheme.accent("x") == ThemeAccent.MINT && AppTheme.scale(0) == 100 && AppTheme.scale(115) == 115)
        check(ThemeMode.entries.all { AppTheme.mode(it.id) == it } && ThemeAccent.entries.all { AppTheme.accent(it.id) == it })
        check(AppTheme.scaleKey(true) != AppTheme.scaleKey(false))

        // DeX theme replaces the phone choice only on a monitor and only when automatic.
        val dex = AppTheme.resolve(ThemeMode.DEX, ThemeAccent.BLUE, false, false, true)
        check(AppTheme.resolve(ThemeMode.LIGHT, ThemeAccent.BLUE, true, true, true) == dex)
        check(AppTheme.resolve(ThemeMode.LIGHT, ThemeAccent.BLUE, false, true, true).light)
        check(AppTheme.resolve(ThemeMode.AUTO, ThemeAccent.MINT, true, false, false).light)
        check(!AppTheme.resolve(ThemeMode.AUTO, ThemeAccent.MINT, true, false, true).light)

        // Button emphasis: actions that transmit or write are never highlighted as the primary one.
        check(ButtonKind.of("▶ Player") == ButtonKind.PRIMARY && ButtonKind.of("Pornește GPS") == ButtonKind.PRIMARY)
        check(ButtonKind.of("■ Stop RX") == ButtonKind.DANGER && ButtonKind.of("Șterge istoricul meteo") == ButtonKind.DANGER)
        listOf("Trimite beacon acum", "Pornește beacon periodic", "Test TX 0,5 s • confirmare", "Scrie canalul editat în UV-K5", "Instalează firmware RAW (test)", "Conectează")
            .forEach { check(ButtonKind.of(it) == ButtonKind.NORMAL) { it } }

        check(!DesktopLayout.wide(759) && DesktopLayout.wide(760))
        check(listOf(600, 900, 1100, 1600).map { DesktopLayout.columns(it) } == listOf(1, 2, 2, 3))
        check(DesktopLayout.tiles(300, false) == 1 && DesktopLayout.tiles(332, false) == 2)
        for (w in 400..4000 step 40) check(12 % DesktopLayout.tiles(w, true) == 0)
        println("PASS v0.23: theme contrast (AA), settings fallback, DeX selection, button emphasis, responsive columns")
    }
}
