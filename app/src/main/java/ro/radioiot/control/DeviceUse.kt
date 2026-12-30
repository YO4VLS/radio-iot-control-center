package ro.radioiot.control

import android.bluetooth.BluetoothDevice
import android.hardware.usb.UsbDevice
import android.os.Looper
import java.io.Closeable

/** Another part of the application works with the device. */
class DeviceBusy(val owner: String) : IllegalStateException("Dispozitivul este folosit acum de: $owner. Închide-l acolo, apoi încearcă din nou.")

/**
 * One list of the USB and Bluetooth devices opened by this application. Android lets a second part of the same application take an interface
 * from under the first one, so whoever opens a device holds it here until it is closed. Network servers take several clients and are not held.
 */
object DeviceUse {
    class Hold internal constructor(val key: String, val owner: String, val since: Long) : Closeable { override fun close() = free(this) }
    private val lock = Object(); private val held = LinkedHashMap<String, Hold>()
    fun key(d: UsbDevice) = "usb:${d.deviceName}"
    fun key(d: BluetoothDevice) = "bt:${d.address.uppercase()}"

    /** The previous user may still be closing, so a working thread waits for it a little; the screen never waits. */
    fun take(d: UsbDevice, owner: String) = take(key(d), owner, if (Looper.myLooper() == Looper.getMainLooper()) 0 else PATIENCE)
    /** Radio links close on the main thread; a new link of the same module replaces its own old one. */
    fun take(d: BluetoothDevice, owner: String) = take(key(d), owner, 0, true)
    fun take(key: String, owner: String, waitMs: Long, replace: Boolean = false): Hold = synchronized(lock) {
        val end = System.nanoTime() + waitMs * 1_000_000
        while (true) { val old = held[key] ?: break; if (replace && old.owner == owner) break
            val left = (end - System.nanoTime()) / 1_000_000; if (left <= 0) throw DeviceBusy(old.owner); lock.wait(left) }
        Hold(key, owner, System.currentTimeMillis()).also { held[key] = it } }
    /** An old hold that was replaced or dropped frees nothing. */
    private fun free(h: Hold) = synchronized(lock) { if (held[h.key] === h) { held.remove(h.key); lock.notifyAll() } }
    /** The cable was pulled out: the same name may come back as another device. */
    fun gone(d: UsbDevice) = synchronized(lock) { if (held.remove(key(d)) != null) lock.notifyAll() }
    fun user(key: String) = synchronized(lock) { held[key]?.owner }
    fun all(): List<Hold> = synchronized(lock) { held.values.toList() }
    private const val PATIENCE = 1500L
}
