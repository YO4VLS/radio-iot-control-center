package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import android.widget.ScrollView

/** Bluetooth LE radios and TNCs nearby, by name, the likely ones first. The caller has already obtained the permission. */
@Suppress("MissingPermission", "DEPRECATION")
class RadioFinder(private val a: Activity, private val ui: PanelUi) {
    private class Seen(val device: BluetoothDevice, var name: String?, var rssi: Int, var likely: Boolean)
    private val main = Handler(Looper.getMainLooper()); private val seen = LinkedHashMap<String, Seen>()
    private var scanner: BluetoothLeScanner? = null; private var callback: ScanCallback? = null; private var dialog: AlertDialog? = null; private var drawing = false
    fun close() { stop(); dialog?.dismiss(); dialog = null }
    private fun stop() { main.removeCallbacksAndMessages(null); drawing = false; callback?.let { c -> runCatching { scanner?.stopScan(c) } }; callback = null; scanner = null }
    /** Returns the reason when a search is impossible. */
    fun open(chosen: (BluetoothDevice, String) -> Unit): String? {
        close(); val adapter = a.getSystemService(BluetoothManager::class.java)?.adapter ?: return "Telefonul nu are Bluetooth."
        if (!adapter.isEnabled) return "Bluetooth este oprit în telefon. Pornește-l și încearcă din nou."
        val page = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(20), ui.dp(8), ui.dp(20), ui.dp(8)) }
        val state = ui.text("Caut…", 14f, true).apply { tag = "aprs:find:state" }; ui.put(page, state, 6)
        ui.put(page, ui.text("În stație: Bluetooth pornit și modul KISS activ. RT-950 Pro apare de obicei ca „walkie-talkie”.", 13f), 8)
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; ui.put(page, list, 0)
        fun draw() {
            drawing = false; list.removeAllViews()
            seen.values.sortedWith(compareByDescending<Seen> { it.likely }.thenByDescending { it.name != null }.thenByDescending { it.rssi }).take(25).forEach { s ->
                val name = s.name ?: "Fără nume"
                ui.put(list, ui.button("$name\n" + (if (s.likely) "Pare stație sau TNC • " else "") + "${s.rssi} dBm • …${s.device.address.takeLast(5)}", if (s.likely) ButtonKind.PRIMARY else ButtonKind.NORMAL) { stop(); dialog?.dismiss(); dialog = null; chosen(s.device, s.name ?: "TNC Bluetooth") }, 4)
            }
        }
        fun begin() {
            stop(); seen.clear(); draw(); val s = adapter.bluetoothLeScanner; if (s == null) { state.text = "Căutarea Bluetooth nu este disponibilă."; return }
            val cb = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) { main.post { if (callback !== this) return@post
                    val name = (r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull())?.takeIf { it.isNotBlank() }; val likely = KissText.likely(name, r.scanRecord?.serviceUuids.orEmpty().map { it.uuid.toString() })
                    val x = seen.getOrPut(r.device.address) { Seen(r.device, name, r.rssi, likely) }; x.name = name ?: x.name; x.rssi = r.rssi; x.likely = x.likely || likely
                    if (!drawing) { drawing = true; main.postDelayed({ draw() }, 700) } } }
                override fun onScanFailed(code: Int) { main.post { if (callback === this) { stop(); state.text = "Căutarea a eșuat (cod $code). Oprește și pornește Bluetooth." } } }
            }
            scanner = s; callback = cb; runCatching { s.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb) }.onFailure { stop(); state.text = "Căutarea nu a putut porni: ${it.message}"; return }
            state.text = "Caut 15 secunde…"
            main.postDelayed({ val likely = seen.values.count { it.likely }; stop(); draw(); AppLog.note("KISS", "Căutare stație: ${seen.size} dispozitive, $likely probabile")
                state.text = if (seen.isEmpty()) "Nu am găsit nimic. Verifică Bluetooth-ul stației." else if (likely == 0) "Niciun nume cunoscut. Alege stația după nume sau semnal." else "Alege stația." }, 15_000)
        }
        dialog = AlertDialog.Builder(a).setTitle("Caută stația").setView(ScrollView(a).apply { addView(page) }).setNegativeButton("Închide", null).setNeutralButton("Caută din nou", null).create().apply {
            setOnDismissListener { stop() }; show(); getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { begin() } }
        begin(); return null
    }
}
