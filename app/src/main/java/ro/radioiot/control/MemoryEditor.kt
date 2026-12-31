package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.*

/** The local plan of channels: list, form, checks, import and undo. It never talks to a station. */
class MemoryEditor(private val a: Activity, private val export: (ByteArray, String) -> Unit, private val pick: () -> Unit, private val say: (String) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_channels", 0)
    var channels: List<RadioChannel> = stored("csv"); private set
    private var number: Int? = null
    /** The channel touched last; the station cards below use it. */
    val chosen get() = channels.firstOrNull { it.number == number }
    private var query = ""; private var shown = PAGE; private var target: MemoryPlan.Target? = MemoryPlan.targets.firstOrNull { it.label == prefs.getString("target", "") }
    private lateinit var summary: TextView; private lateinit var picked: TextView; private lateinit var list: LinearLayout; private lateinit var undo: Button
    private fun stored(key: String) = runCatching { ChannelCsv.read(prefs.getString(key, "").orEmpty()).channels }.getOrDefault(emptyList())

    /** The plan before the change is kept, also after the page is closed. The choice for the station is forgotten unless [keep], so that another channel is never sent under the same number. */
    fun replace(l: List<RadioChannel>, what: String, keep: Boolean = false) { val next = ChannelCsv.export(l); prefs.edit().putString("csvUndo", ChannelCsv.export(channels)).putString("csv", next).apply(); channels = l; if (!keep) number = null; say(what); draw() }

    fun render(root: LinearLayout) {
        val card = ui.card(root, "Memorii • CSV CHIRP"); summary = ui.text("", 15f, true).apply { tag = "mem:summary" }; ui.put(card, summary)
        ui.put(card, ui.text("Planul stă în telefon. Nimic de aici nu ajunge singur în stație.", 12f))
        ui.put(card, form.field(query) { query = it; shown = PAGE; draw() }.apply { hint = "Caută nume, frecvență, ton sau comentariu"; tag = "mem:search" })
        ui.labeled(card, "Verifică pentru", form.spinner(listOf("Orice stație") + MemoryPlan.targets.map { it.label }, MemoryPlan.targets.indexOf(target) + 1) { i -> val t = MemoryPlan.targets.getOrNull(i - 1); if (t != target) { target = t; prefs.edit().putString("target", t?.label.orEmpty()).apply(); draw() } }.apply { tag = "mem:target" })
        val top = LinearLayout(a); listOf(ui.button("Canal nou") { edit(null) }.apply { tag = "mem:new" }, ui.button("Verifică") { check() }.apply { tag = "mem:check" }, ui.button("Unelte") { tools() }.apply { tag = "mem:tools" }).forEach { top.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(4) }) }; ui.put(card, top)
        ui.put(card, ui.button("Adaugă repetoare") { RepeaterPlan.ask(a, channels, target) { l, n -> replace(l, "$n repetoare adăugate în plan", true) } }.apply { tag = "mem:repeaters" })
        val files = LinearLayout(a); listOf(ui.button("Import CSV") { pick() }.apply { tag = "mem:import" }, ui.button("Export CSV") { if (channels.isEmpty()) say("Planul este gol") else export(ChannelCsv.export(channels).toByteArray(), "radio_channels.csv") }.apply { tag = "mem:export" }).forEach { files.addView(it, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = ui.dp(4) }) }; ui.put(card, files)
        undo = ui.button("Anulează ultima schimbare") { replace(stored("csvUndo"), "Planul dinainte este la loc") }.apply { tag = "mem:undo" }; ui.put(card, undo)
        picked = ui.text("", 14f, raw = true).apply { tag = "mem:picked" }; ui.put(card, picked)
        list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(card, list, 0); draw()
    }
    private fun draw() { if (!::list.isInitialized) return; val found = MemoryPlan.find(channels, query); val issues = channels.associateWith { MemoryPlan.issues(it, target) }; val stops = issues.count { (_, i) -> i.any { it.stop } }
        summary.text = "${channels.size} canale" + (if (found.size != channels.size) " • ${found.size} găsite" else "") + if (channels.isEmpty()) "" else if (stops == 0) " • fără erori" else " • $stops cu erori"
        undo.visibility = if (prefs.contains("csvUndo")) View.VISIBLE else View.GONE; picked.text = chosen?.let { Tr.of("Canal ales pentru stație") + ": ${it.number} • ${it.name}" } ?: Tr.of("Atinge un canal ca să îl editezi sau să îl alegi pentru stație.")
        list.removeAllViews(); found.take(shown).forEach { c -> val i = issues.getValue(c); val mark = if (i.any { it.stop }) "⛔ " else if (i.isNotEmpty()) "⚠ " else ""
            ui.put(list, ui.text(mark + MemoryPlan.line(c), 14f, true, raw = true).apply { tag = "mem:row:${c.number}"; background = ui.ripple(if (c.number == number) ui.accentSoft else ui.surface2, 12); setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10)); minHeight = ui.dp(52); gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; setOnClickListener { actions(c) } }, 6) }
        if (found.size > shown) ui.put(list, ui.button("Arată mai multe") { shown += 100; draw() }) }

    private fun actions(c: RadioChannel) { number = c.number; draw(); TrDialog(a).setTitle("${c.number} • ${c.name}").setItems(arrayOf("Editează", "Dublează", "Mută la alt număr", "Șterge canalul")) { _, i -> when (i) { 0 -> edit(c); 1 -> edit(c.copy(number = MemoryPlan.free(channels.map { it.number }.toSet(), c.number)), true); 2 -> move(c); else -> replace(channels - c, "Canal șters: ${c.number}") } }.setNegativeButton("Închide", null).show() }
    private fun ask(title: String, value: String, label: String, done: (Int) -> Unit) { val e = form.field(value, true).apply { tag = "mem:number" }; val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; ui.labeled(box, label, e)
        TrDialog(a).setTitle(title).setView(box).setNegativeButton("Renunță", null).setPositiveButton("Aplică") { _, _ -> try { done(e.text.toString().trim().toIntOrNull() ?: error("Scrie un număr întreg")) } catch (x: RuntimeException) { form.toast(x.message ?: "Valoare invalidă") } }.show() }
    private fun move(c: RadioChannel) = ask("Mută la alt număr", c.number.toString(), "Dacă numărul este ocupat, canalele schimbă locurile") { n -> val l = MemoryPlan.move(channels, c.number, n); number = n; replace(l, "Canalul ${c.number} este acum $n", true) }

    /** Null makes a new channel; [fresh] a copy that is not in the plan yet. */
    private fun edit(old: RadioChannel?, fresh: Boolean = old == null) {
        val c = old ?: RadioChannel(MemoryPlan.free(channels.map { it.number }.toSet()), "", 145_500_000, "FM"); val f = ChannelCsv.row(c)
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; val note = ui.text("", 13f, true).apply { tag = "mem:issues" }; val extra = ArrayList<() -> Unit>(); fun again() { extra.forEach { it() } }
        fun text(v: String, t: String, num: Boolean = false) = form.field(v, num) { again() }.apply { tag = "mem:$t" }
        /** A value from a file that is not in the list stays available. */
        class Pick(val values: List<String>, start: String, labels: List<String>, t: String) { val view = form.spinner(labels, values.indexOf(start)) { again() }.apply { tag = "mem:$t" }; val value get() = values[view.selectedItemPosition.coerceIn(values.indices)] }
        fun choose(l: List<String>, start: String, t: String, label: (String) -> String = { it }): Pick { val v = if (start in l) l else l + start; return Pick(v, start, v.map(label), t) }
        val no = text(c.number.toString(), "no", true); val name = text(c.name, "name"); val freq = text(HamBands.mhz(c.hz), "freq", true); val mode = choose(MemoryPlan.modes, c.mode, "mode")
        val duplex = choose(MemoryPlan.duplexes, c.duplex, "duplex") { when (it) { "" -> "Simplex"; "-" -> "− sub recepție"; "+" -> "+ peste recepție"; "split" -> "Altă frecvență de emisie"; "off" -> "Numai recepție"; else -> it } }
        val offset = text(HamBands.mhz(c.offset), "offset", true); val offsetBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.labeled(offsetBox, "Decalaj sau frecvență de emisie, MHz", offset)
        val tone = choose(MemoryPlan.toneModes, f.getValue("Tone"), "tone") { when (it) { "" -> "Fără ton"; "Tone" -> "CTCSS la emisie"; "TSQL" -> "CTCSS la emisie și recepție"; "DTCS" -> "DCS la emisie și recepție"; "Cross" -> "Diferit la emisie și recepție"; "TSQL-R" -> "CTCSS inversat"; "DTCS-R" -> "DCS inversat"; else -> it } }
        val cross = choose(MemoryPlan.crossModes, f.getValue("CrossMode"), "cross"); val rt = choose(MemoryPlan.tones, f.getValue("rToneFreq"), "rtone"); val ct = choose(MemoryPlan.tones, f.getValue("cToneFreq"), "ctone")
        val dt = choose(MemoryPlan.codes, f.getValue("DtcsCode"), "dtcs"); val dr = choose(MemoryPlan.codes, f.getValue("RxDtcsCode"), "rxdtcs"); val pol = choose(MemoryPlan.polarities, f.getValue("DtcsPolarity"), "polarity")
        val step = choose(MemoryPlan.steps, f.getValue("TStep"), "step") { "$it kHz" }; val skip = choose(listOf("", "S", "P"), f.getValue("Skip"), "skip") { when (it) { "" -> "Se scanează"; "S" -> "Se sare la scanare"; "P" -> "Canal prioritar"; else -> it } }; val power = text(f.getValue("Power"), "power"); val comment = text(c.comment, "comment")
        form.pair(box, "Număr canal", no, "Nume canal", name); form.pair(box, "Recepție, MHz", freq, "Mod", mode.view); ui.labeled(box, "Emisie", duplex.view); ui.put(box, offsetBox, 0); ui.labeled(box, "Ton", tone.view)
        fun part(caption: String, v: View) = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; ui.labeled(this, caption, v); ui.put(box, this, 0) }
        val pCross = part("Emisie -> recepție", cross.view); val pR = part("CTCSS la emisie, Hz", rt.view); val pC = part("CTCSS la recepție, Hz", ct.view); val pD = part("Cod DCS", dt.view); val pX = part("Cod DCS la recepție", dr.view); val pP = part("Polaritate DCS, emisie și recepție", pol.view)
        form.pair(box, "Pas", step.view, "Scanare", skip.view); form.pair(box, "Putere, de exemplu 5W", power, "Comentariu", comment); ui.put(box, note)
        fun made(): RadioChannel { val n = no.text.toString().trim().toIntOrNull() ?: throw IllegalArgumentException("Număr de canal 0–${ChannelCsv.LAST}"); val h = PanelForm.mhz(freq.text.toString()) ?: throw IllegalArgumentException("Scrie frecvența în MHz")
            val o = if (duplex.value in listOf("", "off")) c.offset else { val s = offset.text.toString().trim().replace(',', '.'); if (s.toDoubleOrNull() == 0.0) 0 else PanelForm.mhz(s) ?: throw IllegalArgumentException("Scrie decalajul în MHz") }
            require((!fresh && n == c.number) || channels.none { it.number == n }) { "Numărul $n este ocupat" }
            return RadioChannel(n, name.text.toString().trim(), h, mode.value, duplex.value, o, comment.text.toString().trim(), c.fields + mapOf("Tone" to tone.value, "CrossMode" to cross.value, "rToneFreq" to rt.value, "cToneFreq" to ct.value, "DtcsCode" to dt.value, "RxDtcsCode" to dr.value, "DtcsPolarity" to pol.value, "TStep" to step.value, "Skip" to skip.value, "Power" to power.text.toString().trim())).also { it.check() } }
        extra += { val k = tone.value; val s = if (k == "Cross") cross.value.split("->") else emptyList(); fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
            show(offsetBox, duplex.value !in listOf("", "off")); show(pCross, k == "Cross"); show(pR, k == "Tone" || s.getOrNull(0) == "Tone"); show(pC, k.startsWith("TSQL") || s.getOrNull(1) == "Tone"); val sent = k.startsWith("DTCS") || s.getOrNull(0) == "DTCS"; show(pD, sent); show(pX, s.getOrNull(1) == "DTCS"); show(pP, sent || s.getOrNull(1) == "DTCS")
            note.text = try { MemoryPlan.issues(made(), target).joinToString("\n") { (if (it.stop) "⛔ " else "⚠ ") + it.text } } catch (e: IllegalArgumentException) { "⛔ ${e.message}" } }; again()
        val d = TrDialog(a).setTitle(if (fresh) "Canal nou" else "Canalul ${c.number}").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Salvează", null).show()
        // The form stays open while something is wrong.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { try { val x = made(); number = x.number; replace((if (fresh) channels else channels.filter { it.number != c.number }) + x, "Canal salvat în telefon: ${x.number}", true); d.dismiss() } catch (e: IllegalArgumentException) { form.toast(e.message ?: "Valoare invalidă") } } }

    private fun check() { val t = target; val l = channels.sortedBy { it.number }.mapNotNull { c -> MemoryPlan.issues(c, t).takeIf { it.isNotEmpty() }?.let { i -> "${c.number} • ${c.name}\n" + i.joinToString("\n") { (if (it.stop) "⛔ " else "⚠ ") + Tr.of(it.text) } } }; val twins = MemoryPlan.twins(channels)
        val text = ((if (t == null) emptyList() else listOf(Tr.of("Limitele modelului sunt cele din driverul CHIRP, nu din manual."))) + l.take(60) + (if (l.size > 60) listOf("… +${l.size - 60}") else emptyList()) + twins.take(20).map { g -> Tr.of("Aceleași setări") + ": " + g.joinToString { "${it.number} ${it.name}" } }).joinToString("\n\n").ifEmpty { Tr.of("Nicio problemă găsită") }
        val b = TrDialog(a).setTitle(if (t == null) "Verificarea planului" else "Verificare: ${t.label}").setView(ScrollView(a).apply { addView(ui.text(text, 14f, raw = true).apply { tag = "mem:report"; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)) }) }).setPositiveButton("Închide", null)
        if (t != null && channels.any { MemoryPlan.shortName(it.name, t) != it.name }) b.setNeutralButton("Scurtează numele") { _, _ -> replace(channels.map { it.copy(name = MemoryPlan.shortName(it.name, t)) }, "Numele au cel mult ${t.nameMax} semne, fără diacritice") }; b.show() }
    private fun tools() { val found = MemoryPlan.find(channels, query); if (channels.isEmpty()) { say("Planul este gol"); return }; val part = found.size < channels.size
        fun number(l: List<RadioChannel>) = ask("Renumerotează planul", (channels.minOf { it.number }).toString(), "Primul număr") { n -> replace(MemoryPlan.renumber(l, n), "Plan renumerotat de la $n") }
        TrDialog(a).setTitle("Unelte").setItems(arrayOf("Ordonează după frecvență și renumerotează", "Ordonează după nume și renumerotează", "Renumerotează fără goluri", if (part) "Șterge cele ${found.size} canale găsite" else "Golește planul")) { _, i -> when (i) { 0 -> number(channels.sortedWith(compareBy({ it.hz }, { it.number }))); 1 -> number(channels.sortedWith(compareBy({ it.name.lowercase() }, { it.number }))); 2 -> number(channels.sortedBy { it.number })
            else -> TrDialog(a).setTitle("Ștergi ${found.size} canale?").setMessage("Le poți aduce înapoi cu „Anulează ultima schimbare”.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> replace(channels - found.toSet(), "${found.size} canale șterse") }.show() } }.setNegativeButton("Închide", null).show() }

    /** Shows what a file would change before anything is changed. */
    /** [from] is the station the channels came from; null for a file. */
    fun offer(r: ChannelCsv.Read, from: String? = null) { if (r.channels.isEmpty()) { TrDialog(a).setTitle("Niciun canal valid").setMessage(r.problems.take(10).joinToString("\n").ifEmpty { if (from == null) "Fișierul nu conține canale." else "Stația nu are memorii folosite." }).setPositiveButton("Închide", null).show(); return }
        val d = MemoryPlan.diff(channels, r.channels); val o = ArrayList<String>(); o += if (from == null) "${r.channels.size} canale în fișier" else "${r.channels.size} canale în stație"
        if (channels.isNotEmpty()) o += "Față de planul de acum: ${d.added.size} noi, ${d.changed.size} schimbate, ${d.gone.size} lipsesc, ${d.same} la fel"
        if (r.problems.isNotEmpty()) o += (if (from == null) "${r.problems.size} linii nu au putut fi citite:" else "${r.problems.size} canale nu au putut fi citite:") + "\n" + r.problems.take(8).joinToString("\n"); if (r.comments > 0) o += "Liniile de comentariu din fișier nu se păstrează."
        d.changed.take(8).let { l -> if (l.isNotEmpty()) o += "Schimbate:\n" + l.joinToString("\n") { (x, y) -> "${x.number}: ${x.name} ${HamBands.mhz(x.hz)} → ${y.name} ${HamBands.mhz(y.hz)}" } }
        val b = TrDialog(a).setTitle(from?.let { "Memorii din $it" } ?: "Import CSV").setMessage(o.joinToString("\n\n")).setNegativeButton("Renunță", null).setPositiveButton(if (channels.isEmpty()) "Importă" else "Înlocuiește planul") { _, _ -> replace(r.channels, "Import: ${r.channels.size} canale") }
        if (channels.isNotEmpty()) b.setNeutralButton("Adaugă la plan") { _, _ -> try { val (l, n, m) = MemoryPlan.add(channels, r.channels); if (n == 0) say("Toate canalele sunt deja în plan") else replace(l, "$n canale adăugate, $m cu alt număr") } catch (e: IllegalStateException) { form.toast(e.message ?: "Plan plin") } }; b.show() }
    private companion object { const val PAGE = 30 }
}
