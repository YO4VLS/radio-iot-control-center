package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.ScrollView

/** The window with all connections. It opens over any module, so the module and its connections keep working. */
object LinkList {
    private val main = Handler(Looper.getMainLooper()); private var window: AlertDialog? = null

    /** Connections that belong to the process, not to a page. */
    fun standing(c: Context): List<Link> { val app = c.applicationContext; val l = ArrayList<Link>(); val s = SdrPlayback.snapshot; val f = s.config
        if (s.active && f != null) l += Link("sdr", "Receptor SDR", "SDR", { val n = SdrPlayback.snapshot; "%.4f MHz • ${n.config?.title.orEmpty()}".format(java.util.Locale.ROOT, n.tuned / 1e6) }, { SdrPlayback.snapshot.active }, { SdrPlayback.stop(app) }, { SdrPlayback.start(app, f.copy(hz = s.tuned)) })
        val t = AprsTrackerState; if (t.active) l += Link("tracker", "Urmărire APRS", "APRS", { t.status }, { t.active }, { t.stop(app) }, null)
        MeshHub.slots.filter { it.busy }.forEach { x -> l += Link("core${x.index}", "MeshCore ${x.index + 1}", "Mesh", { x.status }, { x.busy }, { x.leave() }, x.same()) }
        MeshtasticHub.slots.filter { it.busy }.forEach { x -> l += Link("tastic${x.index}", "Meshtastic ${x.index + 1}", "Mesh", { x.status }, { x.busy }, { x.leave() }, x.same()) }
        return l }
    fun count(c: Context) = LinkBook.rows(standing(c)).count { it.on }
    fun caption(n: Int) = if (n == 1) "o conexiune" else "$n conexiuni"

    /** The connections with their buttons, for the window and for the panel beside a page. */
    class Rows(private val a: Activity, private val box: android.widget.LinearLayout, private val page: String, private val open: (String) -> Unit) {
        private val ui = PanelUi(a); private var drawn = ""
        fun draw() { val rows = LinkBook.rows(standing(a)); val used = DeviceUse.all(); val texts = rows.map { it.link.state() }
            // Built again only when something differs, so that a button is not replaced under the finger.
            val key = rows.mapIndexed { i, r -> "${r.link.id}${r.link.name}${r.on}${texts[i]}" }.toString() + used.map { it.key + it.owner }; if (key == drawn) return; drawn = key
            box.removeAllViews(); if (rows.none { it.on }) ui.put(box, ui.text("Nicio conexiune deschisă.", 15f), 8)
            rows.forEachIndexed { i, r -> val l = r.link; ui.put(box, ui.text(l.name, 16f, true).apply { if (!r.on) setTextColor(ui.muted) }, 0); ui.put(box, ui.text(if (r.on) texts[i] else if (texts[i].isBlank()) "Oprit" else "Oprit • ${texts[i]}", 13.5f), 4)
                fun act(what: String, f: () -> Unit) { AppLog.event(a, "CONEXIUNI", "$what: ${l.id}"); runCatching(f).onFailure { Notice.makeText(a, it.message ?: "Conexiunea nu a putut fi schimbată", Notice.LENGTH_LONG).show() }; draw() }
                val buttons = ArrayList<android.view.View>()
                if (r.on) buttons += ui.button("Oprește") { act("oprire") { LinkBook.stop(standing(a), l) } }.apply { tag = "links:stop:${l.id}" }
                else buttons += ui.button("Reconectează", ButtonKind.PRIMARY) { act("reconectare") { LinkBook.again(standing(a), l) } }.apply { tag = "links:again:${l.id}" }
                if (l.page != page) buttons += ui.button("Deschide pagina") { open(l.page) }
                ui.rows(box, buttons, 2) }
            if (used.isNotEmpty()) { ui.put(box, ui.text("Aparate deschise", 14f, true), 2); used.forEach { ui.put(box, ui.text((if (it.key.startsWith("usb:")) "USB" else "Bluetooth") + " • " + it.owner, 13.5f), 2) } } }
    }

    fun show(a: Activity, page: String, navigate: (String) -> Unit) { if (window?.isShowing == true) return
        val ui = PanelUi(a); val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)); tag = "links:list" }
        val d = TrDialog(a).setTitle("Conexiuni").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).create(); window = d
        val list = ui.col(); ui.put(box, list, 0)
        ui.put(box, ui.text("Reconectarea nu pornește nicio emisie. Urmărirea APRS, stațiile APRS și modemul VARA se repornesc numai din pagina lor. Conexiunile făcute într-o pagină se închid când pleci din ea; excepții: SDR, urmărirea APRS, nodurile mesh, MQTT, DX Cluster, redarea audio, terminalul serial și consola TCP.", 12f), 4)
        val rows = Rows(a, list, page) { d.dismiss(); navigate(it) }
        val tick = object : Runnable { override fun run() { rows.draw(); main.postDelayed(this, 1000) } }
        d.setOnDismissListener { main.removeCallbacks(tick); if (window === d) window = null }; tick.run(); d.show() }
    fun close() { window?.dismiss(); window = null }
}
