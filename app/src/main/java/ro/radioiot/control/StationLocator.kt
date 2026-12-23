package ro.radioiot.control

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*

/** One position for the locator: last known first, then a new fix. Stops by itself; nothing leaves the phone. */
class StationLocator(private val c: Context, private val found: (Location, Boolean) -> Unit, private val ended: (String) -> Unit) {
    private val m = c.getSystemService(LocationManager::class.java); private val main = Handler(Looper.getMainLooper()); private var listener: LocationListener? = null
    private val timeout = Runnable { stop(); ended("Nu a sosit o poziție nouă în ${WAIT / 1000} s. Încearcă afară sau completează manual.") }
    fun start(fresh: Boolean = false) {
        stop(); if (!allowed(c)) { ended("Locația nu este permisă."); return }
        val now = System.currentTimeMillis()
        val providers = runCatching { m.getProviders(true) }.getOrDefault(emptyList()).filter { it != LocationManager.PASSIVE_PROVIDER }
        val last = AprsTrackerState.freshFix() ?: runCatching { m.getProviders(true).mapNotNull { m.getLastKnownLocation(it) } }.getOrDefault(emptyList()).filter { usable(it.time, it.accuracy, now) }.maxByOrNull { it.time }
        if (last != null) found(last, false)
        if (!fresh && last != null && now - last.time in 0..RECENT) return
        if (providers.isEmpty()) { ended("Locația telefonului este oprită."); return }
        val l = object : LocationListener {
            override fun onLocationChanged(loc: Location) { if (listener !== this || !loc.hasAccuracy() || loc.accuracy > 3000) return; stop(); found(loc, true) }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        listener = l; val ok = providers.count { p -> runCatching { m.requestLocationUpdates(p, 1000L, 0f, l, Looper.getMainLooper()) }.isSuccess }
        if (ok == 0) { stop(); ended("Locația telefonului este indisponibilă.") } else main.postDelayed(timeout, WAIT)
    }
    fun stop() { main.removeCallbacks(timeout); listener?.let { l -> runCatching { m.removeUpdates(l) } }; listener = null }
    companion object {
        const val WAIT = 60_000L; const val RECENT = 600_000L; const val OLDEST = 12 * 3_600_000L
        val permissions = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        fun allowed(c: Context) = permissions.any { c.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        /** A six-character locator is about 8 by 5 km; older or coarser positions could name another square. */
        fun usable(at: Long, accuracy: Float, now: Long) = accuracy in 0f..3000f && now - at in 0..OLDEST
    }
}
