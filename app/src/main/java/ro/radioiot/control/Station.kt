package ro.radioiot.control

import android.content.Context
import java.util.Locale

/** The owner's station, entered once. The older per-module settings stay the storage, so nothing saved before is lost. */
object Station {
    private fun main(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    private fun aprs(c: Context) = c.getSharedPreferences("aprs_settings", Context.MODE_PRIVATE)
    fun base(call: String) = call.trim().uppercase(Locale.ROOT).substringBefore('-')
    /** Same station identifier, another callsign. */
    fun withBase(aprsCall: String, base: String): String { val b = base(base); val ssid = aprsCall.trim().substringAfter('-', ""); return if (b.isEmpty()) "" else if (ssid.isEmpty()) b else "$b-$ssid" }

    fun call(c: Context): String = main(c).getString("hamCall", "").orEmpty().ifBlank { base(aprs(c).getString("call", "").orEmpty()) }.trim().uppercase(Locale.ROOT)
    fun ssid(c: Context): Int = aprs(c).getString("call", "").orEmpty().substringAfter('-', "0").toIntOrNull() ?: 0
    fun locator(c: Context): String = main(c).getString("hamLocator", "").orEmpty().trim().uppercase(Locale.ROOT)
    fun setCall(c: Context, value: String) {
        main(c).edit().putString("hamCall", value.trim().uppercase(Locale.ROOT)).apply()
        val b = base(value); if (b.isNotEmpty()) aprs(c).edit().putString("call", withBase(aprs(c).getString("call", "").orEmpty(), b)).apply()
    }
    fun setSsid(c: Context, n: Int) { val b = base(aprs(c).getString("call", "").orEmpty()).ifEmpty { base(call(c)) }; if (b.isNotEmpty()) aprs(c).edit().putString("call", AprsSetup.join(b, n)).apply() }
    fun setLocator(c: Context, value: String) = main(c).edit().putString("hamLocator", value.trim().uppercase(Locale.ROOT)).apply()
    /** The APRS screen changed its callsign. */
    fun fromAprs(c: Context, aprsCall: String) { val b = base(aprsCall); if (b.isNotEmpty() && b != base(call(c))) main(c).edit().putString("hamCall", b).apply() }
    /** Settings written by older versions: a value known by one module is given to the other; different values are left alone. */
    fun migrate(c: Context) {
        val ham = main(c).getString("hamCall", "").orEmpty(); val own = aprs(c).getString("call", "").orEmpty()
        if (ham.isBlank() && own.isNotBlank()) main(c).edit().putString("hamCall", base(own)).apply() else if (own.isBlank() && ham.isNotBlank()) aprs(c).edit().putString("call", base(ham)).apply()
    }
}
