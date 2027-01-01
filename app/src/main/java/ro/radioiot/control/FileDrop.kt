package ro.radioiot.control

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.DragEvent
import android.widget.LinearLayout

/** A file dragged here from another window opens in a page exactly as if it had been chosen there, after a question. Nothing is written to a device by a drop. */
object FileDrop {
    /** [code] is the request with which the page itself asks for such a file. */
    class Goal(val module: String, val code: Int, val label: String, val kinds: Set<String>)
    private val sound = setOf("wav", "mp3", "ogg", "m4a", "flac", "aac", "opus")
    val goals = listOf(
        Goal("Receptoare / Decodoare", AudioDecoderPanel.WAV, "Sunet pentru decodoare", sound),
        Goal("Hartă radio", RadioMapPanel.IN, "Locuri pentru harta radio", setOf("csv", "json", "kml", "gpx")),
        Goal("Unelte radioamator", HamToolsPanel.ADIF_IN, "Legături în jurnalul QSO (ADIF)", setOf("adi", "adif")),
        Goal("Sateliți și QO-100", SatPanel.IMPORT, "Lista de sateliți; o înlocuiește pe cea de acum", setOf("tle", "txt", "csv")),
        Goal("Radio Manager", RadioManagerPanel.CSV_IN, "Canale CHIRP; se compară cu planul de acum", setOf("csv")),
        Goal("Radio Manager", RadioManagerPanel.BACKUP_IN, "Backup de canale pentru UV-K5", setOf("bin")),
        Goal("Radio Manager", RadioManagerPanel.FLASH_IN, "Firmware RAW pentru UV-K5, numai verificare", setOf("bin", "raw")),
        Goal("Firmware", FirmwareIdentPanel.PICK, "Ce firmware este; numai citire", setOf("bin", "uf2", "dfu", "hex", "zip", "btf", "img")),
        Goal("Firmware", FirmwarePanel.FILE_REQUEST, "Firmware ESP, numai verificare", setOf("bin", "btf")),
        Goal("Firmware", SdImagePanel.REQUEST, "Imagine pentru card, numai verificare", setOf("img")),
        Goal("Setări", BackupPanel.IN, "Copie de siguranță a aplicației", setOf("json")))
    /** Places for [file]; those in the open page and beside it come first. */
    fun fits(file: String, open: List<String>): List<Goal> { val kind = file.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT); return goals.filter { kind in it.kinds }.sortedBy { g -> open.indexOf(g.module).let { if (it < 0) open.size else it } } }
    fun name(a: Activity, u: Uri) = runCatching { a.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: u.lastPathSegment.orEmpty().substringAfterLast('/')
    fun ask(a: Activity, file: String, open: List<String>, take: (Goal) -> Unit) { val l = fits(file, open); val short = file.take(80)
        if (l.isEmpty()) { TrDialog(a).setTitle("Fișier nerecunoscut").setMessage("Nicio pagină nu deschide „$short”. Se primesc: ${goals.flatMap { it.kinds }.distinct().joinToString(", ")}.").setPositiveButton("Închide", null).show(); return }
        TrDialog(a).setTitle("Deschizi „$short”?").setItems(l.map { "${Tr.of(it.label)}\n${Tr.of(it.module)}" }.toTypedArray()) { _, i -> take(l[i]) }.setNegativeButton("Renunță", null).show() }
}

/** Root of the window. A dragged file is taken here before a text field can paste its content; cards moved inside the application pass through. */
@SuppressLint("ViewConstructor")
class DropRoot(private val a: Activity, private val color: Int, private val got: (Uri) -> Unit) : LinearLayout(a) {
    /** The dragged thing comes from another application. */
    private var outside = false
    private fun frame(on: Boolean) { foreground = if (on) GradientDrawable().apply { setColor(0); val d = resources.displayMetrics.density; setStroke((3 * d).toInt(), color); cornerRadius = 18 * d } else null }
    override fun dispatchDragEvent(e: DragEvent): Boolean {
        if (e.action == DragEvent.ACTION_DRAG_STARTED) outside = e.localState == null
        if (!outside) return super.dispatchDragEvent(e)
        return when (e.action) {
            DragEvent.ACTION_DRAG_STARTED -> { super.dispatchDragEvent(e); frame(true); true }
            DragEvent.ACTION_DROP -> { frame(false); val u = e.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                if (u == null || u.scheme != "content") super.dispatchDragEvent(e) else { /* Reading stays allowed until the window closes. */ a.requestDragAndDropPermissions(e); if (e.clipData.itemCount > 1) Notice.makeText(a, "Se deschide numai primul fișier.", Notice.LENGTH_LONG).show(); got(u); true } }
            DragEvent.ACTION_DRAG_ENDED -> { frame(false); super.dispatchDragEvent(e); true }
            else -> { super.dispatchDragEvent(e); true } }
    }
}
