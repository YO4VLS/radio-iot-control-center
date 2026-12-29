package ro.radioiot.control

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.widget.LinearLayout

/** Read only on demand; the file chooser receives the same snapshot displayed to the user. */
internal class ResourcePanel(private val a: Activity, private val ui: PanelUi) {
    var pending: String? = null

    @Suppress("DEPRECATION")
    private fun sample(c: Context): ResourceSnapshot {
        val memory = runCatching {
            ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        }.getOrNull()
        val runtime = Runtime.getRuntime()
        val status = if (Build.VERSION.SDK_INT >= 29) runCatching {
            c.getSystemService(PowerManager::class.java).currentThermalStatus
        }.getOrNull() else null
        val temperature = runCatching {
            c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.takeIf { it.hasExtra(BatteryManager.EXTRA_TEMPERATURE) }
                ?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        }.getOrNull()
        val usb = runCatching { c.getSystemService(UsbManager::class.java).deviceList.size }.getOrNull()
        val rx = SdrPlayback.snapshot.takeIf { it.active }
        val version = c.packageManager.getPackageInfo(c.packageName, 0)
        return ResourceSnapshot(
            if (Build.VERSION.SDK_INT >= 28) version.longVersionCode else version.versionCode.toLong(),
            Build.VERSION.SDK_INT, SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime(),
            Process.getElapsedCpuTime(), memory?.availMem, memory?.totalMem,
            runtime.totalMemory() - runtime.freeMemory(), runtime.maxMemory(), status, temperature, usb,
            rx?.flow?.takeIf { it.isFinite() && it > 0 }?.toLong(), rx?.lost
        )
    }

    fun render(parent: LinearLayout) {
        val card = ui.card(parent, "Resursele aplicației")
        // Unsupported sensors are expected. Do not send this table through StatusText's error classifier.
        val readout = android.widget.TextView(a).apply {
            tag = "resources:values"
            textSize = 14f * AppTheme.scale / 100f
            setTextColor(ui.fg)
            setTextIsSelectable(true)
        }
        ui.put(card, readout, 4)
        ui.put(card, ui.text("Media CPU include timpul în repaus. Stare termică de la 0 (normal) la 6 (oprire). Exportul conține numai valorile de mai sus, fără jurnal.", 13f), 4)
        var snapshot: ResourceSnapshot? = null
        val txt = ui.button("Salvează TXT") { snapshot?.let { save(it.text(), "resurse-radio-iot.txt", "text/plain") } }
        val json = ui.button("Salvează JSON") { snapshot?.let { save(it.json(), "resurse-radio-iot.json", "application/json") } }
        var loading = false
        fun refresh() {
            if (loading) return
            loading = true
            txt.isEnabled = false
            json.isEnabled = false
            readout.text = "Măsor…"
            Thread({
                val result = runCatching { sample(a.applicationContext) }.getOrNull()
                a.runOnUiThread {
                    if (a.isDestroyed) return@runOnUiThread
                    loading = false
                    snapshot = result
                    readout.text = result?.text() ?: "Măsurători indisponibile"
                    txt.isEnabled = result != null
                    json.isEnabled = result != null
                }
            }, "RadioIoT-resources").start()
        }
        ui.rows(card, listOf(ui.button("Actualizează") { refresh() }, txt, json), 2)
        refresh()
    }

    fun save(content: String, name: String, type: String) {
        if (pending != null) return
        pending = content
        runCatching {
            a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(type).putExtra(Intent.EXTRA_TITLE, name), OUT)
        }.onFailure { pending = null; notice("Selectorul de fișiere nu este disponibil.") }
    }

    fun complete(uri: Uri?) {
        val content = pending
        pending = null
        if (uri == null) return
        if (content == null) { notice("Raportul nu mai este disponibil. Repetă măsurarea."); return }
        val app = a.applicationContext
        Thread {
            val saved = runCatching {
                checkNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { it.write(content.toByteArray()) }
            }.isSuccess
            a.runOnUiThread { if (!a.isDestroyed) notice(if (saved) "Raport salvat" else "Raport nesalvat") }
        }.start()
    }

    private fun notice(message: String) = Notice.makeText(a, message, Notice.LENGTH_LONG).show()
    companion object { const val OUT = 7964 }
}
