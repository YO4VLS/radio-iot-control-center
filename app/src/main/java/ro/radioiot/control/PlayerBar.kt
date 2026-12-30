package ro.radioiot.control

import android.app.Activity
import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import java.util.Locale

/** What the player bar says about the running receiver. */
object PlayerText {
    fun title(hz: Long, mode: RxMode, name: String) = "%.4f MHz".format(Locale.ROOT, hz / 1e6) + (if (mode == RxMode.SPECTRUM) "" else " • ${mode.name}") + if (name.isBlank()) "" else " • $name"
    /** One fact, the most useful one: a problem before the ordinary state. */
    fun state(mode: RxMode, playing: Boolean, level: Float?, squelch: Float, overload: Boolean): String = when {
        overload -> "Semnal prea puternic pentru receptor"
        mode == RxMode.SPECTRUM -> "Numai spectru, fără sunet"
        !playing -> "Recepție activă, sunet oprit"
        squelch > -100f && (level ?: 0f) < squelch -> "Liniște: semnal sub squelch"
        else -> "Se aude" + (level?.let { " • ${Math.round(it)} dBFS" } ?: "") }
}

/** What is heard, at hand on every page except the one of the receiver: sound, stop and the way back. It only shows the state kept by the service or the session. */
class PlayerBar(private val a: Activity, private val ui: PanelUi, open: (String) -> Unit) {
    private inner class Strip(key: String, stopName: String, sound: () -> Unit, open: () -> Unit, stop: () -> Unit) {
        private val title = ui.text("", 15f, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); fontFeatureSettings = "tnum" }
        private val state = ui.text("", 12f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; tag = "$key:state" }
        private val icon = ModuleIcon(a, "sound", ui.accent)
        private fun button(i: ModuleIcon, name: String, key: String, tap: () -> Unit) = LinearLayout(a).apply { gravity = Gravity.CENTER; background = ui.ripple(ui.accentSoft, 14); isClickable = true; isFocusable = true; contentDescription = Tr.of(name); tooltipText = Tr.of(name); tag = key
            addView(i, LinearLayout.LayoutParams(ui.dp(23), ui.dp(23))); setOnClickListener { ui.action("Player") { tap(); refresh() } } }
        private val sound = button(icon, "Sunet", "$key:sound", sound)
        val view = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = ui.shape(ui.surface, 16, ui.stroke); setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4)); visibility = View.GONE; tag = "$key:bar"
            addView(this@Strip.sound, LinearLayout.LayoutParams(ui.dp(52), ui.dp(48)))
            addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); setPadding(ui.dp(10), 0, ui.dp(6), 0); minimumHeight = ui.dp(48); isClickable = true; isFocusable = true; tag = "$key:open"; tooltipText = Tr.of("Deschide pagina")
                addView(title); addView(state); setOnClickListener { open() } }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(button(ModuleIcon(a, "close", ui.fg), stopName, "$key:stop", stop), LinearLayout.LayoutParams(ui.dp(52), ui.dp(48))) }
        private fun put(v: android.widget.TextView, x: CharSequence?) { if (v.text.toString() != x.toString()) v.text = x }
        fun hide() { if (view.visibility != View.GONE) view.visibility = View.GONE }
        /** [name] is shown as it is: it may be the name of a station or of a file. */
        fun show(name: String, line: String, warn: Boolean, playing: Boolean, can: Boolean) { if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
            put(title, name); put(state, Tr.of(line)); state.setTextColor(if (warn) AppTheme.palette.warn else ui.muted); sound.isEnabled = can; sound.alpha = if (can) 1f else .35f; val k = if (playing) "sound" else "mute"; if (icon.kind != k) icon.kind = k
            val say = Tr.of(if (playing) "Oprește sunetul" else "Pornește sunetul"); if (sound.contentDescription != say) sound.contentDescription = say }
    }
    private val radio = Strip("player", "Oprește recepția", { SdrPlayback.toggle() }, { open("SDR") }) { SdrPlayback.stop(a) }
    private val other = Strip("audio", "Oprește redarea", { SoundSession.toggle() }, { SoundSession.now?.let { open(it.page) } }) { SoundSession.stop() }
    val view = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; addView(radio.view, LinearLayout.LayoutParams(-1, -2)); addView(other.view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ui.dp(4) }) }

    fun refresh() {
        val s = SdrPlayback.snapshot; val mode = s.config?.mode ?: RxMode.SPECTRUM
        if (!s.active) radio.hide() else radio.show(PlayerText.title(SdrPlayback.tuned, mode, s.rds.lineSequence().firstOrNull().orEmpty().trim().take(40).ifEmpty { s.config?.title.orEmpty() }), PlayerText.state(mode, s.playing, s.level, SdrPlayback.squelch, s.overload), s.overload, s.playing, mode != RxMode.SPECTRUM)
        val n = SoundSession.now; val on = SoundSession.stage
        if (n == null || !SoundSession.active) other.hide() else other.show(n.title, on.text, false, on == SoundSession.Stage.PLAY, on != SoundSession.Stage.WAIT)
    }
}
