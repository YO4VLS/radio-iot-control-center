package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Manual backup to a file chosen by the user. Restoring merges the QSO log and replaces the listed settings. */
class BackupPanel(private val a: Activity, private val root: LinearLayout, private val restored: () -> Unit) {
    companion object { const val OUT = 7974; const val IN = 7975; private val files = mapOf("qso/log.adi" to "Jurnal QSO", "emcomm/log.json" to "EmComm", "satellites/gp.csv" to "Sateliți") }
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper())
    fun render() { val c = ui.card(root, "Copie de siguranță"); ui.put(c, ui.text("Salvează setările, memoriile, canalele, jurnalul QSO, evidența EmComm și sateliții. Nu include parole, tokenuri, adrese de rețea sau inventarul de dispozitive. Fișierul conține indicativul și locatorul tău.", 13f))
        ui.rows(c, listOf(ui.button("Salvează copia") { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, "radio-iot-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())}.json"), OUT) }.apply { tag = "backup:out" }, ui.button("Restaurează copia") { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), IN) }.apply { tag = "backup:in" }), 2) }
    private fun work(run: () -> Unit) { Thread { runCatching(run).onFailure { e -> main.post { if (!a.isDestroyed) form.toast(e.message ?: "Operație eșuată") } } }.apply { isDaemon = true; start() } }
    fun fileResult(request: Int, result: Int, data: Intent?) { val uri = data?.data ?: return; if (result != Activity.RESULT_OK) return
        if (request == OUT) work { val text = AppBackup.write(appVersion(a), System.currentTimeMillis(), AppBackup.stores.associateWith { a.getSharedPreferences(it, Activity.MODE_PRIVATE).all }, files.keys.map { it to File(a.filesDir, it) }.filter { it.second.exists() }.associate { it.first to it.second.readText() }); a.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } ?: error("Fișier indisponibil"); main.post { form.toast("Copie salvată") } }
        else work { val c = AppBackup.read(a.contentResolver.openInputStream(uri)?.use { String(it.readNBytesCompat(40_000_000), Charsets.UTF_8) } ?: error("Fișier indisponibil"), files.keys)
            main.post { if (a.isDestroyed) return@post; AlertDialog.Builder(a).setTitle("Restaurezi copia?").setMessage("Creată cu versiunea ${c.app}, ${SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.ROOT).format(Date(c.created))}.\n\n${c.prefs.values.sumOf { it.size }} setări înlocuiesc valorile actuale.\nFișiere: ${c.files.keys.joinToString { files.getValue(it) }.ifBlank { "niciunul" }}.\n\nJurnalul QSO se completează, fără ștergeri. Evidența EmComm și sateliții se înlocuiesc.").setNegativeButton("Renunță", null).setPositiveButton("Restaurează") { _, _ -> work { restore(c); main.post { if (!a.isDestroyed) { form.toast("Copie restaurată"); restored() } } } }.show() } } }
    private fun restore(c: AppBackup.Content) {
        // Validate every file before anything is changed.
        val qso = c.files["qso/log.adi"]?.let { Adif.parse(it).contacts }; val tmp = File(a.cacheDir, "restore.json"); c.files["emcomm/log.json"]?.let { tmp.writeText(it); try { EmStore(tmp).load() } finally { tmp.delete() } }; c.files["satellites/gp.csv"]?.let { OrbitData.parse(it) }
        qso?.let { val s = QsoStore(File(a.filesDir, "qso/log.adi")); s.save(QsoStore.merge(s.load(), it), appVersion(a)) }
        listOf("emcomm/log.json", "satellites/gp.csv").forEach { n -> c.files[n]?.let { val f = File(a.filesDir, n); f.parentFile?.mkdirs(); f.writeText(it) } }
        c.prefs.forEach { (store, values) -> val e = a.getSharedPreferences(store, Activity.MODE_PRIVATE).edit(); values.forEach { (k, v) -> when (v) { is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v); is String -> e.putString(k, v) } }; check(e.commit()) { "Setările nu au fost salvate" } }
    }
}
