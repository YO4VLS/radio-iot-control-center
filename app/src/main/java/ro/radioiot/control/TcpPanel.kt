package ro.radioiot.control

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

/** Page of [TcpSession]. */
class TcpPanel(private val a: Activity, private val root: LinearLayout) {
    companion object { private var command = ""; private var ending = 0 }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE); private var closed = false; private var measuring = false
    fun close() { closed = true; TcpSession.changed = null }
    fun render() {
        ui.put(root, ui.text("Consolă TCP", 26f, true), 4); ui.put(root, ui.text("Pentru servicii TCP text; nu este client SSH, Telnet sau protocol binar.", 14f), 12)
        val c = ui.card(root, "Conexiune"); ui.put(c, ui.text("Folosește IP local ori Tailscale. Portul 5001 este doar un exemplu.", 13f), 6)
        fun saved(key: String, other: String) = runCatching { prefs.getString(key, null) }.getOrNull() ?: other
        val host = form.field(saved("tcpHost", "")) { prefs.edit().putString("tcpHost", it.trim()).apply() }.apply { tag = "tcp:host" }; val port = form.field(saved("tcpPort", "5001"), number = true) { prefs.edit().putString("tcpPort", it.trim()).apply() }.apply { tag = "tcp:port" }
        ui.labeled(c, "IP sau hostname", host); ui.labeled(c, "Port", port)
        fun place(): Pair<String, Int>? { val h = host.text.toString().trim(); val p = port.text.toString().trim().toIntOrNull(); return if (h.isBlank() || p == null || p !in 1..65535) { form.toast("Adresă sau port invalid"); null } else h to p }
        val state = ui.text("", 14f).apply { setTextColor(ui.accent); tag = "tcp:state" }; ui.put(c, state)
        ui.rows(c, listOf(ui.button("Conectează") { place()?.let { (h, p) -> TcpSession.connect(h, p) } }.apply { tag = "tcp:on" }, ui.button("Deconectează") { TcpSession.disconnect() }), 2)
        val delay = ui.text("Deschide și închide 8 conexiuni, fără să trimită nimic. Nu folosi testul pe un server rtl_tcp: primește un singur client.", 12f)
        ui.put(c, ui.button("Măsoară latența") { val (h, p) = place() ?: return@button; if (measuring) return@button; measuring = true; delay.text = "Măsor…"
            Thread({ val r = runCatching { NetDelay.probe(h, p) { !closed }.text() }.getOrElse { "Adresa nu a fost găsită" }; a.runOnUiThread { measuring = false; if (!closed) delay.text = r } }, "RadioIoT-latency").apply { isDaemon = true }.start() }.apply { tag = "tcp:latency" }, 4); ui.put(c, delay, 0)
        val t = ui.card(root, "Jurnal"); val log = ui.text("", 13f, raw = true).apply { typeface = Typeface.MONOSPACE; setTextColor(ui.accent); setTextIsSelectable(true); setPadding(ui.dp(9), ui.dp(8), ui.dp(9), ui.dp(8)); tag = "tcp:log" }
        val scroll = ScrollView(a).apply { setBackgroundColor(ui.bg); addView(log) }; t.addView(scroll, LinearLayout.LayoutParams(-1, ui.dp(210)))
        ui.put(t, ui.button("Golește jurnalul") { TcpSession.clear() })
        ui.labeled(t, "Comandă (ex. get wifi.status)", form.field(command) { command = it }.apply { tag = "tcp:command" })
        ui.labeled(t, "Sfârșit de linie", form.spinner(listOf("LF", "CRLF", "Fără terminator"), ending) { ending = it })
        ui.put(t, ui.button("Trimite comanda") { if (command.isNotBlank()) TcpSession.send(command, listOf("\n", "\r\n", "")[ending]) }.apply { tag = "tcp:send" }, 0)
        var drawn = ""
        fun draw() { state.text = TcpSession.status; val s = TcpSession.log.toString(); if (s != drawn) { drawn = s; log.text = s; scroll.post { scroll.fullScroll(View.FOCUS_DOWN) } } }
        TcpSession.changed = { if (!closed) draw() }; draw()
    }
}
