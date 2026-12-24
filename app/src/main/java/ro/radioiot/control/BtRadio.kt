package ro.radioiot.control

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.content.*
import android.content.pm.PackageManager
import android.os.*

/** Bluetooth Classic: inquiry, devices paired with this phone, and a check on request that they are near. It never pairs or opens a data connection. */
@SuppressLint("MissingPermission")
class BtRadio(private val a: Activity, private val found: (BluetoothDevice, Int, String) -> Unit, private val changed: () -> Unit) {
    private val manager = a.getSystemService(BluetoothManager::class.java); private val adapter get() = manager?.adapter
    private val main = Handler(Looper.getMainLooper()); private var receiver: BroadcastReceiver? = null; private var closed = false
    private val proxies = hashMapOf<Int, BluetoothProfile>(); private var asked = false
    private val probed = hashSetOf<String>(); private val answered = hashSetOf<String>()
    private var queue = ArrayDeque<BluetoothDevice>(); private var current: BluetoothDevice? = null
    val checking get() = current != null
    private val next = Runnable { advance() }
    fun allowed() = Build.VERSION.SDK_INT < 31 || a.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    fun paired(): List<BluetoothDevice> = if (!allowed()) emptyList() else runCatching { adapter?.takeIf { it.isEnabled }?.bondedDevices?.toList() }.getOrNull().orEmpty()
    fun name(d: BluetoothDevice) = runCatching { (if (Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name }.getOrNull().orEmpty().filter { !it.isISOControl() }.take(60)
    fun deviceClass(d: BluetoothDevice): Int? = runCatching { d.bluetoothClass?.deviceClass }.getOrNull()?.takeIf { it != 0 }
    fun classic(d: BluetoothDevice) = runCatching { d.type }.getOrDefault(0) != BluetoothDevice.DEVICE_TYPE_LE
    fun le(d: BluetoothDevice) = runCatching { d.type }.getOrDefault(0).let { it == BluetoothDevice.DEVICE_TYPE_LE || it == BluetoothDevice.DEVICE_TYPE_DUAL }

    /** Audio and hands-free connections, plus low-energy ones. Android does not list keyboards or serial links to ordinary applications. */
    fun connected(): Set<String> { if (!allowed()) return emptySet()
        return (proxies.values.flatMap { runCatching { it.connectedDevices }.getOrDefault(emptyList()) } + runCatching { manager?.getConnectedDevices(BluetoothProfile.GATT) }.getOrNull().orEmpty()).map { it.address }.toSet() }
    fun presence(d: BluetoothDevice, on: Set<String>, heard: Boolean) = BtClassic.presence(d.address in on, heard, d.address in probed, d.address in answered)

    fun open() { if (closed || !allowed() || adapter?.isEnabled != true) return
        if (!asked) { asked = true; for (p in intArrayOf(BluetoothProfile.HEADSET, BluetoothProfile.A2DP) + if (Build.VERSION.SDK_INT >= 29) intArrayOf(BluetoothProfile.HEARING_AID) else intArrayOf()) runCatching {
            adapter?.getProfileProxy(a.applicationContext, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) { if (closed) runCatching { adapter?.closeProfileProxy(profile, proxy) } else { proxies[profile] = proxy; changed() } }
                override fun onServiceDisconnected(profile: Int) { proxies.remove(profile) }
            }, p) } }
        if (receiver == null) { val r = object : BroadcastReceiver() { override fun onReceive(c: Context?, i: Intent?) { if (receiver === this && i != null) runCatching { event(i) }.onFailure { AppLog.problem("BLUETOOTH", "Eveniment necitit: ${it.javaClass.simpleName}") } } }
            val f = IntentFilter().apply { addAction(BluetoothDevice.ACTION_FOUND); addAction(BluetoothDevice.ACTION_ACL_CONNECTED); addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED) }
            receiver = r; if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else a.registerReceiver(r, f) } }
    /** Inquiry lasts about 12 seconds; only devices in pairing mode or left visible answer it. */
    fun discover(): Boolean { open(); if (!allowed()) return false; stopCheck(); runCatching { adapter?.cancelDiscovery() }; return (runCatching { adapter?.startDiscovery() }.getOrNull() == true).also { if (!it) AppLog.problem("BLUETOOTH", "Căutarea Classic nu a pornit") } }

    @Suppress("DEPRECATION") private fun event(i: Intent) {
        val d = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
        when (i.action) {
            BluetoothDevice.ACTION_FOUND -> found(d, i.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt(), i.getStringExtra(BluetoothDevice.EXTRA_NAME).orEmpty())
            // The radio link opened by our question is the proof; the service list itself may come from the phone's memory.
            BluetoothDevice.ACTION_ACL_CONNECTED -> { if (d.address == current?.address) { answered += d.address; main.removeCallbacks(next); main.postDelayed(next, 700) }; changed() }
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> changed()
        }
    }
    /** Asks each paired device, one at a time, which services it has. */
    fun check(): Int { open(); if (!allowed()) return 0; val on = connected(); val l = paired().filter { it.address !in on && classic(it) }
        probed.clear(); answered.clear(); runCatching { adapter?.cancelDiscovery() }; queue = ArrayDeque(l); current = null; AppLog.note("BLUETOOTH", "Verific ${l.size} dispozitive asociate"); advance(); return l.size }
    private fun advance() { main.removeCallbacks(next); current?.let { probed += it.address }; val had = current != null; current = queue.removeFirstOrNull(); val d = current
        if (d == null) { if (had) AppLog.note("BLUETOOTH", "Au răspuns ${answered.size} din ${probed.size}") }
        else { val ok = runCatching { d.fetchUuidsWithSdp() }.getOrDefault(false); main.postDelayed(next, if (ok) 8000 else 100) }
        changed() }
    val left get() = queue.size + if (current != null) 1 else 0
    fun stopCheck() { main.removeCallbacks(next); queue.clear(); current = null }
    fun stop() { stopCheck(); if (allowed()) runCatching { adapter?.cancelDiscovery() }; receiver?.let { r -> receiver = null; runCatching { a.unregisterReceiver(r) } } }
    fun close() { if (closed) return; stop(); closed = true; 
        // Closing reports the disconnection at once, which changes the map.
        val l = proxies.toList(); proxies.clear(); l.forEach { (p, x) -> runCatching { adapter?.closeProfileProxy(p, x) } } }
}
