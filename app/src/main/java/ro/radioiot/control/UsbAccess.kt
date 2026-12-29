package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** One way of asking for a USB device. Android opens its question itself, without a display chosen by the application,
 * so in DeX it can be on the phone. There the page says so, offers to ask again and to remember the device. */
object UsbAccess {
    private const val PATIENCE = 1200L
    private val main = Handler(Looper.getMainLooper())
    private var note: AlertDialog? = null
    private var answer: Pair<UsbPrompt<Activity>, BroadcastReceiver>? = null
    private var later: Runnable? = null

    /** The answer comes as a broadcast with [action], as from Android; the caller keeps its own receiver for it. */
    fun request(a: Activity, m: UsbManager, d: UsbDevice, code: Int, action: String) {
        end()
        val back = PendingIntent.getBroadcast(a, code, Intent(action).setPackage(a.packageName), PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
        if (!AppTheme.desktop) {
            m.requestPermission(d, back)
            return
        }
        val prompt = UsbPrompt(a, action, d.deviceName)
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                if (answer?.first !== prompt || i == null) return
                @Suppress("DEPRECATION")
                val device = if (Build.VERSION.SDK_INT >= 33)
                    i.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
                else i.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                if (prompt.matches(a, i.action, device?.deviceName)) end(a)
            }
        }
        if (Build.VERSION.SDK_INT >= 33) a.registerReceiver(r, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(r, IntentFilter(action))
        answer = prompt to r
        later = Runnable {
            if (answer?.first === prompt && !a.isFinishing && !a.isDestroyed && !m.hasPermission(d))
                tell(a, m, d, code, action)
        }.also { main.postDelayed(it, PATIENCE) }
        // Android may return an immediate result for a previously authorised device.
        try { m.requestPermission(d, back) }
        catch (e: Exception) { end(a); throw e }
    }
    private fun tell(a: Activity, m: UsbManager, d: UsbDevice, code: Int, action: String) {
        val name = d.productName?.trim().orEmpty().ifEmpty { SdrCatalog.id(d.vendorId, d.productId).uppercase() }
        val known = remembers(a)
        val b = TrDialog(a).setTitle("Răspunde pe telefon").setMessage("Android întreabă pe ecranul telefonului dacă aplicația poate folosi „$name”. Aplicația nu poate muta întrebarea în DeX." +
                if (known) "\n\nBifează acolo căsuța pentru deschidere automată, apoi apasă OK. Data viitoare nu mai întreabă." else "\n\nCu „Ține minte” răspunzi o singură dată pentru fiecare aparat.")
            .setNegativeButton("Renunță", null)
            .setPositiveButton("Întreabă din nou") { _, _ -> again(a, m, d, code, action) }
        if (!known) b.setNeutralButton("Ține minte") { _, _ -> remember(a, true); again(a, m, d, code, action) }
        note = b.show()
    }
    private fun again(a: Activity, m: UsbManager, d: UsbDevice, code: Int, action: String) {
        // Unplugged while the message was open, or answered in the meantime.
        if (m.deviceList.values.none { it.deviceName == d.deviceName }) { Notice.makeText(a, "Aparatul nu mai este conectat", Notice.LENGTH_LONG).show(); return }
        runCatching { request(a, m, d, code, action) }.onFailure { Notice.makeText(a, "Permisiunea USB nu a putut fi cerută", Notice.LENGTH_LONG).show() }
    }
    /** The question was answered or the page was left. */
    fun end(owner: Activity) {
        if (answer?.first?.owner === owner) end()
    }

    private fun end() {
        later?.let(main::removeCallbacks); later = null
        runCatching { note?.dismiss() }; note = null
        answer?.let { (prompt, r) -> runCatching { prompt.owner.unregisterReceiver(r) } }; answer = null
    }

    private fun part(c: Context) = ComponentName(c, UsbRememberActivity::class.java)
    /** Whether Android may offer to always give the devices in res/xml/usb_remember.xml to this application. */
    fun remembers(c: Context) = c.packageManager.getComponentEnabledSetting(part(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    fun remember(c: Context, on: Boolean) {
        c.packageManager.setComponentEnabledSetting(part(c), if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP)
        AppLog.event(c, "USB", if (on) "ține minte aparatele: pornit" else "ține minte aparatele: oprit")
    }
}

/** Off until the owner asks for it. Android starts it when a remembered device is plugged in, after giving the permission; it shows and does nothing. */
class UsbRememberActivity : Activity() {
    override fun onCreate(b: Bundle?) { super.onCreate(b); finish() }
}
