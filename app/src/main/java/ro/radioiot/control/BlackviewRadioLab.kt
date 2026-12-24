package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.app.Presentation
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import android.hardware.display.DisplayManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * Passive diagnostics only. Never binds or starts QuickChat components, sends vendor broadcasts,
 * opens a serial port, changes audio routes, generates key events or transmits.
 */
class BlackviewRadioLab(private val a: Activity, private val parent: LinearLayout) {
    private val ui = PanelUi(a)
    private var monitoring = false
    private var presentation: Presentation? = null
    private val events = ArrayDeque<String>()
    private lateinit var keyLog: TextView
    private lateinit var monitorStatus: TextView

    fun render() {
        parent.removeAllViews()
        ui.put(parent, ui.text("Blackview Radio Lab", 22f, true))
        ui.put(parent, ui.text("${Build.MANUFACTURER} ${Build.MODEL} • diagnostic local, fără root și fără comenzi radio."))
        val radio = ui.card(parent, "QuickChat • DMR și PTT")
        ui.put(radio, ui.text(inspect()))
        ui.put(radio, ui.button("Actualizează diagnosticul") { pause(); render() })
        val export = ui.card(parent, "Export aplicație originală")
        ui.put(export, ui.text("Copiază numai APK-urile instalate ale QuickChat, nu datele, conturile sau memoria stației. Destinația este aleasă de tine; nimic nu se încarcă automat. APK-ul de bază poate fi incomplet dacă există split-uri."))
        val available = runCatching { apkFiles(a).isNotEmpty() }.getOrDefault(false)
        ui.put(export, ui.button("Salvează QuickChat.apk (base)") { chooseExport(APK_OUT) }.apply { isEnabled = available })
        ui.put(export, ui.button("Salvează toate APK-urile + SHA-256 (ZIP)") { chooseExport(ZIP_OUT) }.apply { isEnabled = available })
        val keys = ui.card(parent, "Monitor PTT • pasiv")
        ui.put(keys, ui.text("Intrări Android:\n" + inputInventory()))
        ui.put(keys, ui.text("Înregistrează doar evenimente de taste neimprimabile livrate acestei ferestre. Nu interceptează taste globale și nu dovedește emisia sau recepția. Nu apăsa PTT dacă stația poate emite; aplicația nu poate bloca emisia hardware."))
        monitorStatus = ui.text("Monitor oprit")
        keyLog = ui.text("Niciun eveniment").apply { setTextIsSelectable(true) }
        ui.put(keys, monitorStatus)
        ui.rows(keys, listOf(ui.button("Pornește monitor") {
            monitoring = true; monitorStatus.text = "Activ numai cât această fereastră are focus"
        }, ui.button("Oprește monitor") { stopMonitor() }, ui.button("Șterge lista") {
            events.clear(); keyLog.text = "Niciun eveniment"
        }), 2)
        ui.put(keys, keyLog)
        val audio = ui.card(parent, "Interfețe audio • RX")
        ui.put(audio, ui.text(audioInventory()))
        ui.put(audio, ui.text("Intrările raportate nu confirmă acces la audio DMR/FM intern. Nu se deschide microfonul, nu se captează și nu se schimbă ruta audio."))
        val display = ui.card(parent, "Ecran secundar")
        val dm = a.getSystemService(DisplayManager::class.java)
        val displays = dm.displays
        displays.forEach { d ->
            val m = d.mode
            ui.put(display, ui.text("ID ${d.displayId} • ${d.name} • ${m.physicalWidth}×${m.physicalHeight} • ${m.refreshRate} Hz • stare ${d.state}"))
        }
        val candidates = dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).filter { it.displayId != Display.DEFAULT_DISPLAY && it.isValid }
        ui.put(display, ui.text(if (candidates.isEmpty()) "Niciun ecran de prezentare public. Panoul din spatele telefonului poate fi controlat exclusiv de producător."
            else "Poți testa numai ecranele de prezentare expuse de Android. Nu presupunem că sunt ecranul din spatele telefonului."))
        candidates.forEach { d ->
            ui.put(display, ui.button("Testează afișajul ${d.displayId}") { showDisplay(d) })
        }
        ui.put(display, ui.button("Închide testul de afișaj") { closeDisplay() })
        val hardware = ui.card(parent, "Inventar hardware complet")
        ui.put(hardware, ui.text("Raportul existent include porturi, driver intercom, NFC, USB, GPS, senzori, camere, Bluetooth, Wi-Fi și funcțiile Android; nu deschide porturi."))
        ui.put(hardware, ui.button("Deschide raport hardware") { HardwareReport.open(a) })
    }

    @Suppress("DEPRECATION")
    private fun inspect(): String = try {
        val pm = a.packageManager
        val p = pm.getPackageInfo(HardwareReport.XPLORE, PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS)
        val app = requireNotNull(p.applicationInfo)
        val appEnabled = when (pm.getApplicationEnabledSetting(p.packageName)) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> app.enabled
            else -> false
        }
        fun component(info: ComponentInfo?, name: String, permission: String?): String {
            if (info == null) return "$name: componenta nu a fost găsită"
            val enabled = when (pm.getComponentEnabledSetting(ComponentName(p.packageName, info.name))) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> info.enabled
                else -> false
            }
            val granted = permission.isNullOrEmpty() || pm.checkPermission(permission, a.packageName) == PackageManager.PERMISSION_GRANTED
            return "$name\n${info.name}\nexportat=${info.exported} • activ=$enabled • permisiune=${permission ?: "nedeclarată"}\n" +
                BlackviewLabCore.access(appEnabled, enabled, info.exported, granted)
        }
        val service = p.services.orEmpty().firstOrNull { it.name == "${HardwareReport.XPLORE}.service.DmrService" }
        val receiver = p.receivers.orEmpty().firstOrNull { it.name == "${HardwareReport.XPLORE}.KeyCodeReceiver" }
        val permissions = p.requestedPermissions.orEmpty().mapIndexed { i, name ->
            val flags = p.requestedPermissionsFlags?.getOrNull(i)
            val target = if (flags == null) "necunoscut" else if (flags and PackageManager.REQUESTED_PERMISSION_GRANTED != 0) "acordat" else "neacordat"
            val ours = if (pm.checkPermission(name, a.packageName) == PackageManager.PERMISSION_GRANTED) "acordat" else "neacordat"
            val level = runCatching { pm.getPermissionInfo(name, 0).protectionLevel.toString() }.getOrDefault("necunoscut")
            "$name • QuickChat=$target • Radio & IoT=$ours • protectionLevel=$level"
        }
        "${p.packageName} • ${p.versionName} • target SDK ${app.targetSdkVersion}\n" +
            "Sistem=${app.flags and ApplicationInfo.FLAG_SYSTEM != 0} • activ=$appEnabled • split-uri=${app.splitSourceDirs?.size ?: 0}\n\n" +
            component(service, "DmrService", service?.permission) + "\n\n" +
            component(receiver, "KeyCodeReceiver", receiver?.permission) +
            "\n\nPermisiuni declarate (nu sunt solicitate permisiuni noi):\n" + permissions.joinToString("\n") +
            "\n\nNiciun bind, startService, broadcast, apel Binder sau test de emisie executat."
    } catch (e: PackageManager.NameNotFoundException) {
        "QuickChat nu este instalată sau nu este vizibilă pe acest dispozitiv."
    } catch (e: Exception) {
        "Diagnostic indisponibil: ${e.javaClass.simpleName}"
    }

    private fun inputInventory() = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
        .filter { !it.isVirtual }.joinToString("\n") { "${it.name} • surse 0x${it.sources.toString(16)}" }.ifBlank { "Nicio intrare raportată" }

    fun observe(event: KeyEvent) {
        if (!monitoring || !a.hasWindowFocus() || event.isPrintingKey || event.repeatCount != 0) return
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return
        val action = if (event.action == KeyEvent.ACTION_DOWN) "DOWN" else "UP"
        val device = event.device?.name ?: "necunoscut"
        events.addFirst("$action • ${KeyEvent.keyCodeToString(event.keyCode)} (${event.keyCode}) • scan=${event.scanCode} • $device")
        while (events.size > 40) events.removeLast()
        keyLog.text = events.joinToString("\n")
    }

    private fun stopMonitor() {
        monitoring = false
        if (::monitorStatus.isInitialized) monitorStatus.text = "Monitor oprit"
    }

    private fun audioInventory(): String = runCatching {
        val m = a.getSystemService(AudioManager::class.java)
        m.getDevices(AudioManager.GET_DEVICES_ALL).joinToString("\n") { d ->
            val type = when (d.type) {
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "microfon intern"
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "difuzor"
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "cască telefon"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "headset cu fir"
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
                AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                AudioDeviceInfo.TYPE_FM_TUNER -> "FM tuner"
                AudioDeviceInfo.TYPE_TELEPHONY -> "telefonie"
                else -> "tip Android ${d.type}"
            }
            "${if (d.isSource) "IN" else "OUT"} • $type • ID ${d.id} • rate ${d.sampleRates.joinToString().ifBlank { "nedeclarate" }} • canale ${d.channelCounts.joinToString().ifBlank { "nedeclarate" }}"
        }.ifBlank { "Nicio rută raportată" }
    }.getOrElse { "Audio indisponibil: ${it.javaClass.simpleName}" }

    private fun showDisplay(d: Display) {
        closeDisplay()
        try {
            presentation = Presentation(a, d).apply {
                setContentView(TextView(context).apply {
                    text = "Radio & IoT\nTest afișaj ${d.displayId}"
                    textSize = 22f; gravity = android.view.Gravity.CENTER
                })
                show()
            }
        } catch (_: Exception) {
            closeDisplay()
            Notice.makeText(a, "Android nu permite prezentarea pe acest ecran.", Notice.LENGTH_LONG).show()
        }
    }

    private fun closeDisplay() { presentation?.dismiss(); presentation = null }
    fun pause() { stopMonitor(); closeDisplay() }

    private fun chooseExport(code: Int) {
        stopMonitor()
        val zip = code == ZIP_OUT
        val mime = if (zip) "application/zip" else "application/vnd.android.package-archive"
        AlertDialog.Builder(a).setTitle("Export local QuickChat")
            .setMessage("Se copiază fișierul original instalat, fără date de utilizator. Alege o destinație privată.")
            .setNegativeButton("Renunță", null)
            .setPositiveButton("Alege fișierul") { _, _ ->
                a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType(mime).putExtra(Intent.EXTRA_TITLE, if (zip) "QuickChat-apks.zip" else "QuickChat.apk"), code)
            }.show()
    }

    companion object {
        const val APK_OUT = 7920
        const val ZIP_OUT = 7921
        @Suppress("DEPRECATION")
        private fun apkFiles(a: Activity): List<File> {
            val info = a.packageManager.getApplicationInfo(HardwareReport.XPLORE, 0)
            return listOf(File(info.sourceDir)) + info.splitSourceDirs.orEmpty().map(::File)
        }

        /** SAF URI from a user-initiated document picker only. Runs off UI thread. */
        fun save(a: Activity, code: Int, uri: Uri) {
            Thread({
                val result = runCatching {
                    val files = apkFiles(a)
                    require(files.all { it.isFile && it.canRead() }) { "APK inaccesibil" }
                    a.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        if (code == ZIP_OUT) BlackviewLabCore.writeBundle(files, out)
                        else BlackviewLabCore.copyApk(files.first(), out)
                    } ?: error("Destinație indisponibilă")
                }
                a.runOnUiThread {
                    Notice.makeText(a, if (result.isSuccess) "Export QuickChat salvat" else
                        "Export eșuat: ${result.exceptionOrNull()?.javaClass?.simpleName}. Șterge eventualul fișier incomplet.", Notice.LENGTH_LONG).show()
                }
            }, "quickchat-export").start()
        }
    }
}
