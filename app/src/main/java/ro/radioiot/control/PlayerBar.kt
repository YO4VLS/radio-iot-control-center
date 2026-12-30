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

/** The receiver at hand on every page except its own: sound, stop and the way back. It only shows the state kept by the service. */
class PlayerBar(private val a: Activity, private val ui: PanelUi, open: () -> Unit) {
    private val title = ui.text("", 15f, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD); fontFeatureSettings = "tnum" }
    private val state = ui.text("", 12f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; tag = "player:state" }
    private val icon = ModuleIcon(a, "sound", ui.accent)
    private fun button(i: ModuleIcon, name: String, key: String, tap: () -> Unit) = LinearLayout(a).apply { gravity = Gravity.CENTER; background = ui.ripple(ui.accentSoft, 14); isClickable = true; isFocusable = true; contentDescription = name; tooltipText = name; tag = key
        addView(i, LinearLayout.LayoutParams(ui.dp(23), ui.dp(23))); setOnClickListener { ui.action("Player") { tap(); refresh() } } }
    private val sound = button(icon, "Sunet", "player:sound") { SdrPlayback.toggle() }
    val view = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; background = ui.shape(ui.surface, 16, ui.stroke); setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4)); visibility = View.GONE; tag = "player:bar"
        addView(sound, LinearLayout.LayoutParams(ui.dp(52), ui.dp(48)))
        addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; background = ui.ripple(android.graphics.Color.TRANSPARENT, 12); setPadding(ui.dp(10), 0, ui.dp(6), 0); minimumHeight = ui.dp(48); isClickable = true; isFocusable = true; tag = "player:open"; tooltipText = "Deschide receptorul"
            addView(title); addView(state); setOnClickListener { open() } }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(button(ModuleIcon(a, "close", ui.fg), "Oprește recepția", "player:stop") { SdrPlayback.stop(a) }, LinearLayout.LayoutParams(ui.dp(52), ui.dp(48))) }

    fun refresh() { val s = SdrPlayback.snapshot; val on = s.active; if ((view.visibility == View.VISIBLE) != on) view.visibility = if (on) View.VISIBLE else View.GONE; if (!on) return
        val mode = s.config?.mode ?: RxMode.SPECTRUM; val name = s.rds.lineSequence().firstOrNull().orEmpty().trim().take(40).ifEmpty { s.config?.title.orEmpty() }
        fun put(v: android.widget.TextView, x: String) { val t = Tr.of(x); if (v.text.toString() != t.toString()) v.text = t }
        put(title, PlayerText.title(SdrPlayback.tuned, mode, name)); put(state, PlayerText.state(mode, s.playing, s.level, SdrPlayback.squelch, s.overload)); state.setTextColor(if (s.overload) AppTheme.palette.warn else ui.muted)
        val can = mode != RxMode.SPECTRUM; sound.isEnabled = can; sound.alpha = if (can) 1f else .35f; val k = if (s.playing) "sound" else "mute"; if (icon.kind != k) icon.kind = k
        val say = Tr.of(if (s.playing) "Oprește sunetul" else "Pornește sunetul"); if (sound.contentDescription != say) sound.contentDescription = say }
}
