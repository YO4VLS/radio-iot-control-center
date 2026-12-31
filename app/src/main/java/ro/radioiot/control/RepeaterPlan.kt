package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.view.View
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Turns FM repeaters of the ANCOM list into channels of the plan. Nothing here reaches a station. */
object RepeaterPlan {
    enum class Mode(val label: String) { PAPER("După autorizație"), FM("FM"), NFM("NFM") }
    enum class Tag(val label: String) { CALL("Indicativ"), PLACE("Localitate") }
    /** Digital ones need a radio with that mode; without the output frequency there is nothing to listen to. */
    fun fits(r: Repeater) = r.kind == Repeater.Kind.FM && r.tx != null
    /** Occupied width in the authorisation, in Hz: 8K50F3E is 8500. */
    fun width(emission: String): Int? = Regex("^(\\d+)([HKM])(\\d*)").find(emission)?.let { m -> val (a, u, b) = m.destructured; ("$a.${b.ifEmpty { "0" }}".toDouble() * when (u) { "H" -> 1; "K" -> 1000; else -> 1_000_000 }).toInt() }
    fun channel(r: Repeater, number: Int, today: String, mode: Mode = Mode.PAPER, tag: Tag = Tag.CALL, target: MemoryPlan.Target? = null): RadioChannel { val hz = requireNotNull(r.tx); val rx = r.rx
        val place = r.near?.place ?: r.name; val name = (if (tag == Tag.CALL) r.call.ifBlank { place } else place.ifBlank { r.call }).let { n -> if (target != null && tag == Tag.CALL && n.length > target.nameMax) n.replace("-", "") else n }.let { if (target == null) it else MemoryPlan.shortName(it, target) }
        val (duplex, offset) = when { rx == null -> "off" to 0L; rx == hz -> "" to 0L; HamBands.of(rx) != HamBands.of(hz) -> "split" to rx; rx < hz -> "-" to hz - rx; else -> "+" to rx - hz }
        val narrow = when (mode) { Mode.FM -> false; Mode.NFM -> true; Mode.PAPER -> (width(r.emission) ?: 16_000) <= 12_500 }
        // The list leaves out most tones. An uncommon value is kept as it is, so that the check of the plan shows it.
        val hum = r.tone.replace(',', '.').toDoubleOrNull()?.let { "%.1f".format(Locale.US, it) }
        val note = listOfNotNull(r.title.takeIf { it != name }, r.net.ifBlank { null }, if (hum == null) "ton necunoscut" else null, if (rx == null) "intrarea lipsește din listă" else null, if (r.swapped) "intrarea și ieșirea par inversate" else null, if (r.works == false) "oprit, notat de tine" else if (r.works == null && !r.valid(today)) "autorizație expirată în listă" else null).joinToString("; ")
        return RadioChannel(number, name, hz, if (narrow) "NFM" else "FM", duplex, offset, note, mapOf("Tone" to if (hum == null) "" else "Tone", "TStep" to if (hz % 12_500 == 0L) "12.50" else "5.00") + (hum?.let { mapOf("rToneFreq" to it) } ?: emptyMap())) }
    /** The same pair of frequencies counts as present, whatever its name or tone is now. */
    fun present(plan: List<RadioChannel>, r: Repeater) = plan.any { it.hz == r.tx && (r.rx == null || MemoryPlan.transmit(it) == r.rx) }
    fun doubtful(r: Repeater) = r.swapped || r.rx == null || r.works == false
    fun put(plan: List<RadioChannel>, chosen: List<Repeater>, first: Int, today: String, mode: Mode, tag: Tag, target: MemoryPlan.Target?): List<RadioChannel> { val taken = plan.map { it.number }.toHashSet(); var at = first
        return plan + chosen.map { r -> at = MemoryPlan.free(taken, at); taken += at; channel(r, at, today, mode, tag, target) } }
    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** Choice of repeaters around the owner; [done] gets the new plan and how many channels are new. */
    fun ask(a: Activity, plan: List<RadioChannel>, target: MemoryPlan.Target?, done: (List<RadioChannel>, Int) -> Unit) {
        val ui = PanelUi(a); val form = PanelForm(a, ui); val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; val from = OwnPlace.position(a); val today = today()
        var all = emptyList<Repeater>(); var shown = emptyList<Repeater>(); val flipped = HashSet<String>(); var ready = false
        // Without a position the whole country is shown, so nothing is chosen in advance.
        fun safe(r: Repeater) = !doubtful(r) && !present(plan, r)
        fun on(r: Repeater) = (from != null && safe(r)) != (r.id in flipped)
        val bands = listOf<String?>(null, "2 m", "70 cm"); val far = listOf(50.0, 100.0, 200.0, null); var band: String? = null; var km: Double? = if (from == null) null else 100.0; var mode = Mode.PAPER; var tag = Tag.CALL; var text = ""; var old = true
        val count = ui.text("Se citește lista…", 14f, true).apply { this.tag = "rep:count" }; val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; var ok: Button? = null
        fun tell() { val n = shown.count { on(it) }; if (ready) count.text = "$n alese din ${shown.size}"; ok?.isEnabled = n > 0 }
        fun fill() { shown = Repeater.pick(all.filter(::fits), text, band, null, old, today, from).filter { r -> km == null || from == null || r.km(from) <= km!! }; out.removeAllViews()
            shown.forEach { r -> val has = present(plan, r); out.addView(CheckBox(a).apply { this.text = r.nearLine(from, today) + (if (has) " • deja în plan" else "") + if (r.swapped) " • intrarea și ieșirea par inversate" else ""; textSize = 14f; setTextColor(ui.fg); minHeight = ui.dp(48); isChecked = on(r); this.tag = "rep:${r.call}:${r.tx}"; setOnCheckedChangeListener { _, _ -> if (!flipped.add(r.id)) flipped.remove(r.id); tell() } }) }; tell() }
        ui.put(box, ui.text("Numai repetoare FM din lista ANCOM din ${Repeater.DATED}. Majoritatea tonurilor lipsesc din listă; fără ton, un repetor care îl cere nu se deschide.", 13f))
        ui.put(box, form.field("") { text = it; fill() }.apply { hint = "Caută indicativ, localitate sau frecvență"; this.tag = "rep:search" })
        form.pair(box, "Bandă", form.spinner(listOf("Toate", "2 m", "70 cm"), 0) { if (band != bands[it]) { band = bands[it]; fill() } }, "Distanță", form.spinner(listOf("50 km", "100 km", "200 km", "Toată țara"), far.indexOf(km)) { if (km != far[it]) { km = far[it]; fill() } }.apply { this.tag = "rep:far"; isEnabled = from != null })
        form.pair(box, "Mod", form.spinner(Mode.entries.map { it.label }, 0) { mode = Mode.entries[it] }, "Nume canal", form.spinner(Tag.entries.map { it.label }, 0) { tag = Tag.entries[it] }.apply { this.tag = "rep:name" })
        val first = form.field(((plan.maxOfOrNull { it.number } ?: 0) + 1).coerceAtMost(ChannelCsv.LAST).toString(), true).apply { this.tag = "rep:first" }; ui.labeled(box, "Primul număr", first)
        ui.put(box, CheckBox(a).apply { this.text = "Și cele cu autorizația expirată în listă"; setTextColor(ui.fg); isChecked = true; setOnCheckedChangeListener { _, v -> old = v; fill() } })
        if (from == null) ui.put(box, ui.text("Nu știu unde ești, deci apar toate. Completează „Locatorul meu” ca să le vezi pe cele apropiate.", 13f))
        fun all(v: Boolean) { shown.filter { on(it) != v && (!v || safe(it)) }.forEach { if (!flipped.add(it.id)) flipped.remove(it.id) }; fill() }
        ui.put(box, count); ui.rows(box, listOf(ui.button("Alege toate") { all(true) }.apply { this.tag = "rep:all" }, ui.button("Niciunul") { all(false) }), 2); ui.put(box, out, 0)
        val d = TrDialog(a).setTitle("Adaugă repetoare").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Adaugă la plan", null).show(); ok = d.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = false }
        ok!!.setOnClickListener { try { val l = shown.filter { on(it) }; val n = first.text.toString().trim().toIntOrNull()?.takeIf { it in 0..ChannelCsv.LAST } ?: error("Număr de canal 0–${ChannelCsv.LAST}"); done(put(plan, l, n, today, mode, tag, target), l.size); d.dismiss() } catch (e: IllegalStateException) { form.toast(e.message ?: "Plan plin") } }
        Thread { val r = runCatching { Repeater.load(a) }; a.runOnUiThread { if (d.isShowing) r.onSuccess { all = it; ready = true; fill() }.onFailure { count.text = "Lista nu poate fi citită: ${it.message}" } } }.start() }
}
