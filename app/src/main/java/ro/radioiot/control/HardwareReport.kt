package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.*
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.usb.UsbManager
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.view.InputDevice
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/** How an ordinary application sees one internal serial port. Nothing is opened to find out. */
enum class PortAccess(val text: String) { ABSENT("nu există"), HIDDEN("ascuns de Android"), BLOCKED("există, dar accesul este blocat"), READ("se poate citi"), OPEN("se poate citi și scrie") }

/**
 * Read-only description of the phone's interfaces, meant to be shared by the owner.
 * It never opens a serial port, never writes to a system file and never starts another application.
 */
object HardwareReport {
    const val OUT = 7871
    /** Radio application of the Blackview XPLORE 1, as documented by the XPLORE-Open-Radio project. */
    const val XPLORE = "com.chamsion.quickchat"
    val ports = listOf("ttyS0", "ttyS1", "ttyS2", "ttyS3", "ttyMT0", "ttyMT1", "ttyMT2", "ttyHS0", "ttyHS1", "ttyHSL0", "ttyMSM0", "ttyUSB0", "ttyACM0")
    private val hints = Regex("quickchat|intercom|walkie|chamsion|(^|[^a-z])(ptt|dmr|wonder|interphone|twoway)([^a-z]|$)", RegexOption.IGNORE_CASE)
    private val secret = Regex("serial(?!port)|imei|meid|iccid|imsi|msisdn|phone.?number|android_id|\\bmac\\b|bdaddr", RegexOption.IGNORE_CASE)
    @Volatile private var last = ""

    fun isRadioHint(s: String) = hints.containsMatchIn(s)
    /** Lines naming a personal identifier are dropped as a whole; addresses, positions and e-mails are shortened. */
    fun clean(lines: List<String>) = lines.filterNot { secret.containsMatchIn(it) }.map { AppLog.anonymous(it).take(400) }
    fun access(exists: Boolean?, read: Boolean, write: Boolean) = when { exists == false -> PortAccess.ABSENT; read && write -> PortAccess.OPEN; read -> PortAccess.READ; exists == null -> PortAccess.HIDDEN; else -> PortAccess.BLOCKED }

    /** What the findings mean for using the built-in radio, without promising more than was seen. */
    fun verdict(app: Boolean, seen: Collection<PortAccess>): String = when {
        app && PortAccess.OPEN in seen -> "Aplicația stației este instalată și cel puțin un port intern pare accesibil. Rămâne de aflat dacă este portul stației; nu a fost deschis."
        app -> "Aplicația stației este instalată, dar porturile interne nu sunt accesibile altor aplicații. Comanda directă nu pare posibilă fără root; rămân calea audio și ce oferă aplicația producătorului."
        PortAccess.OPEN in seen || PortAccess.READ in seen -> "Nu am găsit aplicația unei stații cunoscute, dar un port intern pare accesibil. Poate aparține altei componente."
        else -> "Nu am găsit semne ale unei stații încorporate. Android poate ascunde aplicații necunoscute."
    }

    private fun port(name: String): PortAccess {
        val path = "/dev/$name"
        val exists = try { Os.stat(path); true } catch (e: ErrnoException) { if (e.errno == OsConstants.ENOENT) false else null }
        fun can(mode: Int) = runCatching { Os.access(path, mode) }.getOrDefault(false)
        return access(exists, can(OsConstants.R_OK), can(OsConstants.W_OK))
    }
    private fun yes(b: Boolean) = if (b) "da" else "nu"

    fun collect(c: Context): String {
        val pm = c.packageManager; val out = StringBuilder("Radio & IoT ${appVersion(c)} • Raport hardware • ${AppLog.time(System.currentTimeMillis())}\nNumai citire: nu s-a deschis niciun port, nu s-a scris nimic și nu s-a emis.\n")
        fun section(title: String, f: MutableList<String>.() -> Unit) {
            val l = ArrayList<String>(); runCatching { l.f() }.onFailure { l += "Necitit: ${it.javaClass.simpleName}" }
            out.append("\n--- ").append(title).append(" ---\n"); clean(l).ifEmpty { listOf("Nimic raportat") }.forEach { out.append(it).append('\n') }
        }
        section("telefon") {
            add("${Build.MANUFACTURER} ${Build.MODEL} • produs ${Build.PRODUCT} • placă ${Build.BOARD} • hardware ${Build.HARDWARE}")
            if (Build.VERSION.SDK_INT >= 31) add("Procesor: ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
            add("Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) • patch ${Build.VERSION.SECURITY_PATCH} • ${Build.DISPLAY}"); add("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        }
        val found = linkedSetOf<String>(); val seen = LinkedHashMap<String, PortAccess>()
        section("aplicația stației") {
            if (runCatching { pm.getPackageInfo(XPLORE, 0) }.isSuccess) found += XPLORE
            @Suppress("DEPRECATION") pm.getInstalledPackages(0).map { it.packageName }.filter { it != c.packageName && isRadioHint(it) }.forEach { found += it }
            found.forEach { addAll(app(pm, it)) }
        }
        section("porturi seriale interne") { ports.forEach { n -> port(n).let { seen[n] = it; if (it != PortAccess.ABSENT) add("/dev/$n: ${it.text}") } }
            add("Absente: " + seen.filterValues { it == PortAccess.ABSENT }.keys.joinToString().ifBlank { "niciunul" })
            add("Driverul intercom: " + try { Os.stat("/sys/devices/platform/intercom"); "prezent" } catch (e: ErrnoException) { if (e.errno == OsConstants.ENOENT) "nu există" else "ascuns de Android" }) }
        section("proprietăți de sistem despre stație") {
            val p = ProcessBuilder("getprop").redirectErrorStream(true).start()
            try { p.inputStream.bufferedReader().useLines { s -> addAll(s.filter(::isRadioHint).take(60)) } } finally { if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy() }
        }
        section("concluzie provizorie") { add(verdict(found.isNotEmpty(), seen.values)) }
        section("butoane și intrări") { InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter { !it.isVirtual && !(Build.VERSION.SDK_INT >= 29 && it.isExternal) }.forEach { add(it.name) } }
        section("audio") {
            val m = c.getSystemService(AudioManager::class.java)
            for ((n, f) in listOf("Intrare" to AudioManager.GET_DEVICES_INPUTS, "Ieșire" to AudioManager.GET_DEVICES_OUTPUTS)) m.getDevices(f).forEach { d ->
                add("$n: cod ${d.type}${if (d.type in BLUETOOTH) " (Bluetooth)" else ""} • canale ${d.channelCounts.joinToString("/").ifBlank { "nedeclarate" }} • rate ${d.sampleRates.joinToString("/").ifBlank { "nedeclarate" }}") }
            add("Sunet neprelucrat: ${m.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) ?: "nedeclarat"}")
        }
        section("Wi-Fi") { val w = c.applicationContext.getSystemService(WifiManager::class.java)
            add("5 GHz ${yes(w.is5GHzBandSupported)} • P2P ${yes(w.isP2pSupported)}" + if (Build.VERSION.SDK_INT >= 30) " • 6 GHz ${yes(w.is6GHzBandSupported)} • Wi-Fi 6 ${yes(w.isWifiStandardSupported(6))}" else "")
            add("Aware ${yes(pm.hasSystemFeature("android.hardware.wifi.aware"))} • măsurarea distanței RTT ${yes(pm.hasSystemFeature("android.hardware.wifi.rtt"))}") }
        section("Bluetooth") { val b = c.getSystemService(BluetoothManager::class.java)?.adapter; if (b == null) add("Absent") else {
            add("Pornit ${yes(b.isEnabled)}"); add("LE 2M ${yes(b.isLe2MPhySupported)} • distanță mare ${yes(b.isLeCodedPhySupported)} • anunțuri extinse ${yes(b.isLeExtendedAdvertisingSupported)}") } }
        section("NFC") { val n = NfcAdapter.getDefaultAdapter(c); add(if (n == null) "Absent" else "Prezent • pornit ${yes(n.isEnabled)}") }
        section("GPS") { val l = c.getSystemService(LocationManager::class.java); if (Build.VERSION.SDK_INT >= 28) add("Receptor ${l.gnssHardwareModelName ?: "nedeclarat"} • an ${l.gnssYearOfHardware}"); add("Surse: ${l.allProviders.joinToString()}") }
        section("senzori") { c.getSystemService(SensorManager::class.java).getSensorList(Sensor.TYPE_ALL).distinctBy { it.name }.forEach { add("${it.name} • ${it.vendor} • ${it.stringType.substringAfterLast('.')}") } }
        section("camere") { val m = c.getSystemService(CameraManager::class.java); m.cameraIdList.forEach { id -> val x = m.getCameraCharacteristics(id)
            add("$id: " + when (x.get(CameraCharacteristics.LENS_FACING)) { CameraCharacteristics.LENS_FACING_FRONT -> "față"; CameraCharacteristics.LENS_FACING_BACK -> "spate"; else -> "externă" } + " • ${x.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)}") } }
        section("USB conectat acum") { c.getSystemService(UsbManager::class.java).deviceList.values.forEach { add("vid=${Integer.toHexString(it.vendorId)} pid=${Integer.toHexString(it.productId)} clasă=${it.deviceClass} interfețe=${it.interfaceCount}") } }
        section("funcții declarate de Android") { addAll(pm.systemAvailableFeatures.mapNotNull { it.name }.sorted()) }
        return out.toString()
    }

    /** Components other applications may use are the only documented way in; private ones are counted, not listed. */
    private fun app(pm: PackageManager, name: String): List<String> {
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS or PackageManager.GET_PERMISSIONS
        @Suppress("DEPRECATION") val p = pm.getPackageInfo(name, flags); val i = p.applicationInfo; val l = ArrayList<String>()
        l += "$name • versiunea ${p.versionName}" + (if (i != null) " • de sistem ${yes(i.flags and ApplicationInfo.FLAG_SYSTEM != 0)} • activă ${yes(i.enabled)} • SDK ${i.targetSdkVersion}" else "")
        fun part(title: String, all: Array<out ComponentInfo>?, permission: (ComponentInfo) -> String?) { val open = all.orEmpty().filter { it.exported }
            l += "$title: ${all?.size ?: 0}, deschise altor aplicații ${open.size}"; open.take(40).forEach { l += "  ${it.name}" + (permission(it)?.let { q -> " • cere $q" } ?: "") } }
        part("Ecrane", p.activities) { (it as? android.content.pm.ActivityInfo)?.permission }; part("Servicii", p.services) { (it as? android.content.pm.ServiceInfo)?.permission }
        part("Receptoare de mesaje", p.receivers) { (it as? android.content.pm.ActivityInfo)?.permission }; part("Furnizori de date", p.providers) { (it as? android.content.pm.ProviderInfo)?.readPermission }
        l += "Permisiuni: " + p.requestedPermissions.orEmpty().joinToString { it.substringAfterLast('.') }.ifBlank { "niciuna" }
        i?.nativeLibraryDir?.let { d -> File(d).list()?.takeIf { it.isNotEmpty() }?.let { l += "Biblioteci: ${it.sorted().joinToString()}" } }
        return l
    }
    private val BLUETOOTH = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 26, 27, 30)

    fun open(a: Activity) {
        val text = TextView(a).apply { typeface = android.graphics.Typeface.MONOSPACE; textSize = 12f; setTextIsSelectable(true); tag = "hw:text"; text = "Citesc interfețele…"; val p = (16 * resources.displayMetrics.density).toInt(); setPadding(p, p, p, p) }
        val d = AlertDialog.Builder(a).setTitle("Raport hardware").setView(ScrollView(a).apply { addView(text) }).setNegativeButton("Închide", null)
            .setNeutralButton("Copiază") { _, _ -> a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Raport hardware", last)); Notice.makeText(a, "Raport copiat", Notice.LENGTH_SHORT).show() }
            .setPositiveButton("Salvează ca fișier") { _, _ -> runCatching { a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("text/plain").putExtra(Intent.EXTRA_TITLE, "raport-hardware-${Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "-").lowercase(Locale.ROOT)}.txt"), OUT) }
                .onFailure { Notice.makeText(a, "Telefonul nu poate salva fișierul. Folosește „Copiază”.", Notice.LENGTH_LONG).show() } }.show()
        val buttons = listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEUTRAL).mapNotNull { d.getButton(it) }; buttons.forEach { it.isEnabled = false }
        val app = a.applicationContext
        Thread({ val r = runCatching { collect(app) }; AppLog.event(app, "HARDWARE", r.fold({ "Raport creat • ${it.lines().size} linii" }, { "Raport necreat: ${it.javaClass.simpleName}" }))
            a.runOnUiThread { r.onSuccess { last = it; buttons.forEach { b -> b.isEnabled = true } }; text.text = r.getOrElse { "Raportul nu a putut fi creat: ${it.message}" } } }, "RadioIoT-hardware").start()
    }
    fun save(a: Activity, to: Uri) { val app = a.applicationContext; val content = last
        Thread { val r = runCatching { require(content.isNotEmpty()) { "Creează din nou raportul" }; app.contentResolver.openOutputStream(to, "wt")?.use { it.write(content.toByteArray()) } ?: error("Fișier indisponibil") }
            a.runOnUiThread { Notice.makeText(app, r.fold({ "Raport salvat" }, { "Raport nesalvat: ${it.message}" }), Notice.LENGTH_LONG).show() } }.start() }
}
