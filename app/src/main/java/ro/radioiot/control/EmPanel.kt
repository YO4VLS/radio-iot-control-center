package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/** Emergency net tools: written messages, net log and a client for a VARA modem on the local network. */
class EmPanel(private val a: Activity, private val root: LinearLayout, private val transmit: (TxDraft) -> Unit) {
    companion object { const val NET_OUT = 7977 }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE); private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor()
    private val store = EmStore(File(a.filesDir, "emcomm/log.json")); private var messages = emptyList<EmMessage>(); private var net = emptyList<NetEntry>(); private var ready = false; @Volatile private var closed = false
    private var vara: VaraClient? = null; private var journal = ""; private lateinit var log: TextView; private lateinit var state: TextView; private lateinit var sent: LinearLayout; private lateinit var stations: LinearLayout
    fun close() { LinkBook.drop(this); closed = true; vara?.close(); vara = null; main.removeCallbacksAndMessages(null); io.shutdown() }
    private fun leaveModem() { vara?.close(); vara = null; state.text = "Neconectat" }
    private fun own() = prefs.getString("hamCall", "").orEmpty().trim().uppercase(Locale.ROOT)
    fun render() {
        ui.put(root, ui.text("EmComm și VARA", 26f, true), 4); ui.put(root, ui.text("Mesaje scrise și evidența rețelei, salvate numai pe telefon.", 14f), 12)
        message(); sent = ui.card(root, "Mesaje întocmite"); netLog(); modem()
        io.execute { val r = runCatching { store.load() }; main.post { if (!closed) r.onSuccess { messages = it.first; net = it.second; ready = true; show() }.onFailure { form.toast("Evidența EmComm nu poate fi citită: ${it.message}. Nu se salvează peste ea.") } } }
    }
    private fun save() { if (!ready) { form.toast("Evidența nu este disponibilă"); return }; val m = messages; val n = net; show(); io.execute { runCatching { store.save(m, n) }.onFailure { e -> main.post { if (!closed) form.toast("Nesalvat: ${e.message}") } } } }

    private fun message() {
        val c = ui.card(root, "Mesaj nou"); val names = EmComm.templates.keys.toList(); val from = form.field(own(), caps = true); val to = form.field(caps = true).apply { tag = "em:to" }; val subject = form.field(); val body = form.field(lines = 5).apply { tag = "em:body" }; var p = 0
        ui.labeled(c, "Model", form.spinner(names) { i -> if (i > 0) { val (s, b) = EmComm.templates.getValue(names[i]); fun fill() { subject.setText(s); body.setText(b) }; if (body.text.isBlank()) fill() else TrDialog(a).setTitle("Înlocuiești textul scris?").setNegativeButton("Renunță", null).setPositiveButton("Înlocuiește") { _, _ -> fill() }.show() } })
        form.pair(c, "De la", from, "Către", to); ui.labeled(c, "Prioritate", form.spinner(EmComm.priorities) { p = it }); ui.labeled(c, "Subiect", subject); ui.labeled(c, "Mesaj", body)
        val exercise = TrCheck(a).apply { text = "Exercițiu (marcat vizibil în mesaj)"; isChecked = true; minHeight = ui.dp(48) }; ui.put(c, exercise)
        ui.put(c, ui.button("Salvează mesajul", ButtonKind.PRIMARY) { val m = try { EmComm.create((messages.maxOfOrNull { it.number } ?: 0) + 1, System.currentTimeMillis(), EmComm.priorities[p], from.text.toString(), to.text.toString(), subject.text.toString(), body.text.toString(), exercise.isChecked) } catch (e: IllegalArgumentException) { form.toast(e.message ?: "Date incomplete"); return@button }
            messages = messages + m; save(); if (ready) { subject.setText(""); body.setText(""); open(m) } }.apply { tag = "em:save" }, 0)
    }
    private fun open(m: EmMessage) { val options = arrayOf("Copiază", "Trimite către altă aplicație", "Emite RTTY prin HackRF…", "Emite PSK31 prin HackRF…", "Trimite prin legătura VARA", "Părți pentru APRS (copiază)", "Șterge")
        TrDialog(a).setTitle("Mesajul ${m.number} • ${m.to}").setItems(options) { _, i -> ui.action("Mesaj EmComm") { when (i) { 0 -> copy(m.text()); 1 -> a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.text()), "Trimite mesajul")); 2, 3 -> transmit(TxDraft(PanelForm.mhz(prefs.getString("txFreq", "").orEmpty()) ?: 14_080_000, if (i == 2) TxKind.RTTY else TxKind.PSK31, TxModulation.USB, m.text()))
            4 -> { val v = vara; if (v?.linked == true) { v.text(m.text() + "\n"); add("→ mesajul ${m.number}") } else form.toast("Nu există legătură VARA activă") }; 5 -> copy(EmComm.aprsParts(m.text()).joinToString("\n")); else -> TrDialog(a).setTitle("Ștergi mesajul ${m.number}?").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> messages = messages - m; save() }.show() } } }.setNegativeButton("Închide", null).show() }
    private fun copy(s: String) { a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mesaj", s)); form.toast("Copiat") }
    private fun show() {
        sent.removeViews(1, sent.childCount - 1); if (messages.isEmpty()) ui.put(sent, ui.text("Niciun mesaj.", 14f)); messages.takeLast(30).reversed().forEach { m -> ui.put(sent, ui.button("${m.number} • ${m.priority} • ${m.to}${if (m.subject.isBlank()) "" else " • ${m.subject}"}", ButtonKind.NORMAL) { open(m) }, 4) }
        stations.removeAllViews(); val last = net.groupBy { it.call }.map { it.value.last() }; ui.put(stations, ui.text("${last.count { it.status != "Ieșit" }} stații active • ${net.size} înregistrări", 14f, true)); last.sortedByDescending { it.time }.take(60).forEach { e -> ui.put(stations, ui.text("${EmComm.utc(e.time).takeLast(5)}  ${e.call} • ${e.status}${if (e.place.isBlank()) "" else " • ${e.place}"}${if (e.note.isBlank()) "" else "\n${e.note}"}", 14f), 6) }
    }
    private fun netLog() {
        val c = ui.card(root, "Evidența rețelei"); val call = form.field(caps = true).apply { tag = "em:net:call" }; val place = form.field(); val note = form.field(); val states = listOf("Prezent", "Mobil", "Portabil", "Are trafic", "Indisponibil", "Ieșit"); var s = 0; form.pair(c, "Indicativ", call, "Stare", form.spinner(states) { s = it }); form.pair(c, "Loc", place, "Notă", note)
        ui.put(c, ui.button("Adaugă stația", ButtonKind.PRIMARY) { val x = call.text.toString().trim().uppercase(Locale.ROOT); if (!VaraClient.validCall(x.substringBefore('/'))) { form.toast("Indicativ invalid"); return@button }; net = net + NetEntry(System.currentTimeMillis(), x, states[s], place.text.toString().trim(), note.text.toString().trim()); save(); listOf(call, place, note).forEach { it.setText("") } }.apply { tag = "em:net:add" })
        stations = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(c, stations)
        ui.rows(c, listOf(ui.button("Exportă CSV") { if (net.isEmpty()) form.toast("Evidența este goală") else a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/csv").putExtra(Intent.EXTRA_TITLE, "retea-${EmComm.utc(System.currentTimeMillis()).replace(' ', '-')}.csv"), NET_OUT) }, ui.button("Șterge evidența", ButtonKind.DANGER) { TrDialog(a).setTitle("Ștergi evidența rețelei?").setMessage("Se șterg ${net.size} înregistrări. Mesajele rămân.").setNegativeButton("Renunță", null).setPositiveButton("Șterge") { _, _ -> net = emptyList(); save() }.show() }), 2)
    }
    fun fileResult(result: Int, data: Intent?) { val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return; val s = EmComm.netCsv(net); io.execute { val r = runCatching { a.contentResolver.openOutputStream(uri, "wt")?.use { it.write(("\uFEFF" + s).toByteArray()) } ?: error("Fișier indisponibil") }; main.post { if (!closed) form.toast(r.fold({ "Exportat" }, { "Export eșuat: ${it.message}" })) } } }

    private fun add(s: String) { journal = (journal + "\n" + s).takeLast(12000).trimStart('\n'); if (!closed) log.text = journal }
    private fun modem() {
        val c = ui.card(root, "Modem VARA din rețea"); ui.put(c, ui.text("VARA este un program Windows separat. Aici introduci adresa calculatorului pe care rulează; stația radio și PTT sunt controlate de acel calculator. Conexiunea nu este criptată: folosește doar rețeaua proprie.", 13f))
        val host = form.field(prefs.getString("varaHost", "").orEmpty()) { prefs.edit().putString("varaHost", it).apply() }.apply { hint = "Adresa calculatorului" }; val port = form.field(prefs.getString("varaPort", "8300").orEmpty(), true) { prefs.edit().putString("varaPort", it).apply() }; form.pair(c, "Calculator", host, "Port comenzi", port)
        val kinds = VaraClient.Kind.entries; var k = 0; var bw = 500; val widths = listOf(500, 2300, 2750); form.pair(c, "Modem", form.spinner(kinds.map { it.label }) { k = it }, "Lățime HF", form.spinner(widths.map { "$it Hz" }) { bw = widths[it] }); val call = form.field(own(), caps = true); val to = form.field(caps = true); form.pair(c, "Indicativul meu", call, "Corespondent", to); val via = form.field(caps = true); ui.labeled(c, "Digipeatere VARA FM (opțional)", via)
        val listen = TrCheck(a).apply { text = "Accept apeluri: alte stații pot declanșa emisia stației mele"; minHeight = ui.dp(48) }; ui.put(c, listen); state = ui.text("Neconectat", 15f, true).apply { tag = "em:vara" }; ui.put(c, state); LinkBook.put(this, Link("vara", "Modem VARA", "EmComm și VARA", { state.text.toString() }, { vara?.alive == true }, { leaveModem() }, null))
        ui.rows(c, listOf(ui.button("Conectează modemul") { runCatching { val setup = VaraClient.setup(kinds[k], call.text.toString(), bw, listen.isChecked); vara?.close(); lateinit var v: VaraClient; v = VaraClient({ s -> main.post { if (!closed && vara === v) { state.text = s; add("• $s") } } }, { s -> main.post { if (!closed && vara === v) add("← $s") } }); vara = v; state.text = "Mă conectez…"; v.open(host.text.toString(), port.text.toString().toIntOrNull() ?: 0, setup) }.onFailure { state.text = it.message } },
            ui.button("Deconectează modemul") { leaveModem() }), 2)
        ui.rows(c, listOf(ui.button("Apelează stația…") { val v = vara; if (v?.ready != true) { form.toast("Conectează întâi modemul VARA"); return@button }; runCatching { VaraClient.connect(kinds[k], call.text.toString(), to.text.toString(), via.text.toString().split(' ', ',').filter { it.isNotBlank() }) }.onFailure { form.toast(it.message ?: "Date invalide") }.onSuccess { cmd -> TrDialog(a).setTitle("Apel prin radio").setMessage("Stația conectată la VARA va emite. Verifică frecvența, antena și canalul liber.\n\n$cmd").setNegativeButton("Renunță", null).setPositiveButton("Apelează") { _, _ -> v.send(cmd) }.show() } }, ui.button("Închide legătura") { vara?.send("DISCONNECT") }, ui.button("Oprește imediat", ButtonKind.DANGER) { vara?.send("ABORT") }), 3)
        val text = form.field(lines = 2); ui.labeled(c, "Text", text); ui.put(c, ui.button("Trimite textul") { val s = text.text.toString(); val v = vara; if (v?.linked != true) form.toast("Nu există legătură radio") else if (s.isNotBlank()) { v.text(s + "\n"); add("→ $s"); text.setText("") } }); log = ui.text("", 14f).apply { setTextIsSelectable(true) }; ui.put(c, log)
        ui.put(c, ui.text("Winlink cere protocolul B2F, care nu este inclus: pentru e-mail folosește Winlink Express sau Pat pe calculator.", 12f), 0)
    }
}
