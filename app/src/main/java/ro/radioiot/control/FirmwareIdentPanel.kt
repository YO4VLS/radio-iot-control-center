package ro.radioiot.control

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import java.security.MessageDigest
import java.util.concurrent.Executors

/** First card of the firmware page: which devices answer, what a file is and whether the two fit. It has no way to write to a device. */
class FirmwareIdentPanel(private val a: Activity, private val root: LinearLayout, private val go: (String) -> Unit) {
    companion object { const val PICK = 7613; private const val USB = 7614 }
    private val ui = PanelUi(a); private val look = ScanViews(a, ui); private val usb = a.getSystemService(UsbManager::class.java); private val pool = Executors.newSingleThreadExecutor(); private val action = a.packageName + ".FIRMWARE_IDENT"
    @Volatile private var active = true; private var busy = false; private var says = ""; private var file: Triple<String, String, FirmwareInfo>? = null; private var after: (() -> Unit)? = null
    private lateinit var devices: LinearLayout; private lateinit var result: LinearLayout
    private val answer = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (i?.action == action) { val f = after; after = null; f?.invoke() } } }

    fun render() {
        val c = ui.card(root, "Ce firmware am și ce fișier este?"); c.tag = "fw:ident"
        ui.put(c, ui.text("Numai citește. De aici nu se scrie nimic în aparate.", 13f), 8); devices = ui.col(); ui.put(c, devices, 4)
        ui.put(c, ui.button("Alege un fișier de firmware", ButtonKind.PRIMARY) { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "*/*"; addCategory(Intent.CATEGORY_OPENABLE) }, PICK) }.apply { tag = "fw:pick" }, 4); result = ui.col(); ui.put(c, result, 0)
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(answer, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED) else a.registerReceiver(answer, IntentFilter(action)); draw()
    }
    fun close() { if (!active) return; active = false; after = null; runCatching { a.unregisterReceiver(answer) }; pool.shutdownNow() }

    private fun draw() { if (!active) return; devices.removeAllViews(); result.removeAllViews(); val l = FirmwareKnown.now()
        if (l.isEmpty()) look.note(devices, "Niciun aparat nu și-a spus încă versiunea. Nodurile mesh apar singure când sunt conectate.")
        l.forEachIndexed { i, d -> val p = ui.col().apply { tag = "fw:device:$i" }; ui.put(devices, p, 6); ui.put(p, ui.text(d.name, 15f, true), 0); look.note(p, listOf(d.version.ifBlank { "versiune necunoscută" }, d.chip.takeIf { it != d.name }.orEmpty(), d.how).filter { it.isNotBlank() }.joinToString(" • ")) }
        val b = ArrayList<View>(); for (d in usb.deviceList.values.sortedBy { it.deviceName }) { val n = d.productName ?: "%04X:%04X".format(d.vendorId, d.productId)
            if (d.vendorId == 0x1d50 && d.productId in setOf(0x6089, 0x604b, 0xcc15)) b += ui.button("Citește versiunea: HackRF") { allow(d) { hackrf(d) } }.apply { tag = "fw:ask:hackrf" }
            else if (UsbBinaryPort.supported(d)) b += ui.button("Întreabă stația UV-K5: $n") { k5(d) }.apply { tag = "fw:ask:k5" } }
        b += ui.button("Placă ESP32: citește cipul") { go("USB Analyzer") }.apply { tag = "fw:ask:esp" }; b.forEach { it.isEnabled = !busy }; ui.rows(devices, b, if (a.resources.configuration.screenWidthDp >= 700) 3 else 1, 4)
        if (says.isNotEmpty()) ui.put(devices, ui.text(says, 14f, true).apply { tag = "fw:says" }, 4)
        file?.let { (name, sha, f) -> show(name, sha, f, l) } }

    private fun show(name: String, sha: String, f: FirmwareInfo, l: List<FirmwareSeen>) { val pal = AppTheme.palette
        ui.put(result, ui.text(f.title, 16f, true).apply { tag = "fw:title" }, 2); look.fact(result, "Fișier", name); look.fact(result, "Pentru", f.chips.joinToString(" sau ")); look.fact(result, "Proiect", f.name); look.fact(result, "Versiune", f.version); look.fact(result, "Construit", f.built); f.facts.forEach { (k, v) -> look.fact(result, k, v) }
        look.fact(result, "Integritate", when (f.whole) { true -> "suma din fișier este corectă"; false -> "deteriorat sau incomplet"; null -> "fișierul nu o poate dovedi; compară SHA-256" }); ui.put(result, ui.text("SHA-256 $sha", 12f).apply { setTextIsSelectable(true); tag = "fw:sha" }, 4); f.notes.forEach { look.note(result, it) }
        if (l.isEmpty()) look.note(result, "Conectează sau întreabă aparatul ca să le pot compara.") else { ui.put(result, ui.text("Se potrivește?", 15f, true), 2)
            l.forEachIndexed { i, d -> val v = FirmwareFile.compare(f, d); val (mark, color) = when (v.fit) { FirmwareFile.Fit.NO -> "✕" to pal.danger; FirmwareFile.Fit.UNKNOWN -> "?" to pal.fg; else -> "✓" to pal.good }
                ui.put(result, ui.text("$mark ${d.name}", 14f, true).apply { setTextColor(color) }, 0); ui.put(result, ui.text(v.text, 14f).apply { tag = "fw:fit:$i" }, 6) } }
        look.note(result, "Recunoașterea nu înseamnă că fișierul este sigur. Ia-l numai de pe site-ul proiectului.") }

    private fun allow(d: UsbDevice, f: () -> Unit) { if (busy) return; if (usb.hasPermission(d)) f() else { after = { if (usb.hasPermission(d)) f() else { says = "Acces USB refuzat"; draw() } }; UsbAccess.request(a, usb, d, USB, action) } }
    private fun work(first: String, f: () -> String) { if (busy || !active) return; busy = true; says = first; draw()
        pool.execute { val r = runCatching(f); a.runOnUiThread { busy = false; says = r.getOrElse { it.message ?: "Citirea nu a reușit" }; AppLog.note("FIRMWARE", if (r.isSuccess) says else "identificare oprită: ${kind(r)}"); draw() } } }
    private fun kind(r: Result<String>) = r.exceptionOrNull()?.javaClass?.simpleName.orEmpty()
    private fun hackrf(d: UsbDevice) = work("Citesc HackRF…") { val held = DeviceUse.take(d, "pagina de firmware"); try { val c = usb.openDevice(d) ?: error("Aparatul nu poate fi deschis"); try {
        fun ask(q: Int, n: Int): ByteArray { val b = ByteArray(n); val k = c.controlTransfer(0xc0, q, 0, 0, b, n, 1000); check(k > 0) { "HackRF nu a răspuns" }; return b.copyOf(k) }
        val board = SdrDiag.hackRf(ask(14, 1)[0].toInt() and 255); val version = String(ask(15, 127), Charsets.ISO_8859_1).takeWhile { it.code != 0 }.filter { it.code in 32..126 }.trim(); FirmwareKnown.keep("hackrf", FirmwareSeen(board.ifEmpty { "HackRF" }, board, version, "citit prin USB")); "HackRF a răspuns" } finally { c.close() } } finally { held.close() } }
    private fun k5(d: UsbDevice) { if (busy) return; TrDialog(a).setTitle("Este o stație UV-K5 pe acest cablu?").setMessage("Aplicația trimite numai întrebarea de versiune. Un alt aparat ar putea înțelege greșit octeții, de aceea continuă numai dacă știi ce este pe cablu. Stația trebuie să fie pornită normal.").setNegativeButton("Renunță", null).setPositiveButton("Este UV-K5") { _, _ -> allow(d) { work("Întreb stația…") {
        UsbBinaryPort.open(usb, d, 38400, user = "pagina de firmware").use { p -> val v = K5Protocol.hello(SerialFrames(object : RadioWire { override fun write(data: ByteArray) = p.write(data); override fun read(timeout: Int) = p.read(timeout) })); FirmwareKnown.keep("k5", FirmwareSeen("Stație UV-K5", FirmwareFile.K5, v, "citit prin cablu")); "Stația a răspuns" } } } }.show() }

    fun fileResult(code: Int, data: Intent?) { val u = data?.data ?: return; if (code != Activity.RESULT_OK) return; file = null
        work("Citesc fișierul…") { val name = FileDrop.name(a, u); var size = 0L; val sha = MessageDigest.getInstance("SHA-256"); val head = java.io.ByteArrayOutputStream()
            (a.contentResolver.openInputStream(u) ?: error("Fișier indisponibil")).use { s -> val b = ByteArray(65536); while (active) { val n = s.read(b); if (n < 0) break; sha.update(b, 0, n); size += n; val k = minOf(n, FirmwareFile.MOST - head.size()); if (k > 0) head.write(b, 0, k) } }
            check(active) { "Oprit" }; val f = FirmwareFile.read(head.toByteArray(), size); val h = sha.digest().joinToString("") { "%02x".format(it.toInt() and 255) }; a.runOnUiThread { file = Triple("$name • $size octeți", h, f); draw() }; "Fișier citit" } }
}
