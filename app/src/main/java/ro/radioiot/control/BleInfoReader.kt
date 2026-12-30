package ro.radioiot.control

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

/** Connects once, reads the standard name, manufacturer and model characteristics, then disconnects. Nothing is written or paired. */
@SuppressLint("MissingPermission")
class BleInfoReader(private val context: Context, private val device: BluetoothDevice, private val done: (Map<String, String>, String?) -> Unit) {
    private val main = Handler(Looper.getMainLooper()); private var gatt: BluetoothGatt? = null; private var finished = false; private var held: DeviceUse.Hold? = null
    private val out = linkedMapOf<String, String>(); private val queue = ArrayDeque<BluetoothGattCharacteristic>()
    private val timeout = Runnable { end("Fără răspuns în 15 s") }
    fun start() { main.postDelayed(timeout, 15000); try { held = DeviceUse.take(device, "citirea modelului Bluetooth"); gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) } catch (e: Exception) { end(e.message ?: "BLE indisponibil") } }
    fun close() { if (!finished) { finished = true; main.removeCallbacksAndMessages(null); release() } }
    private fun release() { runCatching { gatt?.disconnect(); gatt?.close() }; gatt = null; held?.close(); held = null }
    private fun end(error: String?) { if (finished) return; finished = true; main.removeCallbacks(timeout); release(); done(out, if (out.isEmpty()) error ?: "Dispozitivul nu publică informații standard" else null) }
    private fun next() { while (true) { val c = queue.removeFirstOrNull() ?: return end(null); @Suppress("DEPRECATION") if (gatt?.readCharacteristic(c) == true) return } }
    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, code: Int, state: Int) { main.post {
            if (finished) return@post
            if (code == BluetoothGatt.GATT_SUCCESS && state == BluetoothProfile.STATE_CONNECTED) { if (!g.discoverServices()) end("Serviciile nu pot fi citite") } else end("Conexiune refuzată sau întreruptă ($code)") } }
        override fun onServicesDiscovered(g: BluetoothGatt, code: Int) { main.post {
            if (finished) return@post
            for ((s, c) in FIELDS.keys) g.getService(uuid(s))?.getCharacteristic(uuid(c))?.takeIf { it.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0 }?.let { queue += it }
            next() } }
        @Deprecated("Android 12 and older") @Suppress("DEPRECATION")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, code: Int) { store(c, c.value ?: ByteArray(0), code) }
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, code: Int) { store(c, value, code) }
    }
    private fun store(c: BluetoothGattCharacteristic, v: ByteArray, code: Int) { val copy = v.copyOf(); main.post {
        if (finished) return@post
        if (code == BluetoothGatt.GATT_SUCCESS) BleIdentity.shortUuid(c.uuid.toString())?.let { id -> FIELDS.entries.firstOrNull { it.key.second == id }?.let { decode(id, copy)?.let { t -> out[it.value] = t } } }
        next() } }
    companion object {
        val FIELDS = linkedMapOf((0x180a to 0x2a29) to "Producător", (0x180a to 0x2a24) to "Model", (0x180a to 0x2a26) to "Firmware", (0x180a to 0x2a27) to "Hardware", (0x1800 to 0x2a00) to "Nume", (0x180f to 0x2a19) to "Baterie")
        private fun uuid(v: Int) = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(v))
        fun decode(id: Int, v: ByteArray): String? = if (id == 0x2a19) v.firstOrNull()?.toInt()?.takeIf { it in 0..100 }?.let { "$it%" } else String(v, Charsets.UTF_8).filter { !it.isISOControl() }.trim().take(80).ifBlank { null }
    }
}
