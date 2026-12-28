package ro.radioiot.control

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import java.util.Locale

/** The steps that lead to a problem: what was pressed, what the screen answered and which USB devices the phone sees. */
object LogTrail {
    private val call = Regex("""\b(?:[A-Z]{1,2}[0-9]{1,2}|[0-9][A-Z][0-9])[A-Z]{1,4}(?:-[0-9]{1,2})?\b""")
    private val locator = Regex("""\b[A-Ra-r]{2}[0-9]{2}[A-Xa-x]{2}(?:[0-9]{2})?\b""")
    private var pressed = ""; private var pressedAt = 0L; private val said = HashMap<String, String>()

    /** Label of a button without callsigns and places; the log is meant to be shared. */
    fun label(s: String) = call.replace(locator.replace(s.replace('\n', ' ').trim(), "[locator]"), "[indicativ]").let { if (it.length > 60) it.take(60) + "…" else it }
    private val meshWords = setOf("Caută", "Conectează", "Deconectează", "Trimite", "Reîmprospătează", "Renunță", "Închide", "Salvează", "Citește", "Șterge", "Setări", "Intră", "Ieși", "Starea", "Vecinii", "Traseu", "Află", "Măsoară", "Repornește", "Bluetooth", "USB")
    /** MeshCore buttons may carry the names of other people: only a known first word is written. */
    fun mesh(label: String) = label.trim().substringBefore(' ').takeIf { it in meshWords }
    fun tap(label: String, now: Long = System.currentTimeMillis()) {
        if (AppLog.app == null || label.isBlank()) return
        val t = "${AppLog.screen}: ${if (AppLog.screen == "Mesh" || AppLog.screen == "MeshCore Companion" || AppLog.screen == "Meshtastic") mesh(label) ?: return else label(label)}"; synchronized(this) { if (t == pressed && now - pressedAt < 1000) return; pressed = t; pressedAt = now }
        AppLog.note("APĂSAT", t)
    }
    /** True when the message says something new; counters that only advance are not repeated. */
    @Synchronized fun fresh(area: String, message: String): Boolean { val k = message.replace(Regex("[0-9]+(?:[.,][0-9]+)?"), "#"); return said.put(area, k) != k }
    /** Failures shown on the page are counted as problems by [StatusText]; here they only keep their place among the other steps. */
    fun step(area: String, message: String) { if (message.isNotBlank() && fresh(area, message)) AppLog.note(area, message) }

    /** Everything the phone sees on USB, also devices the application does not know. No serial numbers. */
    fun usb(c: Context): String = runCatching {
        if (!c.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)) return "telefonul nu declară suport USB OTG"
        val m = c.getSystemService(UsbManager::class.java); val l = m.deviceList.values
        if (l.isEmpty()) "niciun dispozitiv văzut de telefon" else l.joinToString("; ") { d -> String.format(Locale.ROOT, "%04x:%04x", d.vendorId, d.productId) + " " + (SdrCatalog.find(d.vendorId, d.productId, d.productName.orEmpty())?.name ?: d.productName ?: "necunoscut") + if (m.hasPermission(d)) ", acces permis" else ", acces încă nepermis" }
    }.getOrElse { "lista USB nu s-a putut citi: ${it.javaClass.simpleName}" }

    /** What is wrong with a running reception, or null. [flow] and [rate] in samples per second, [lost] is the part dropped by the phone. */
    fun reception(flow: Double, rate: Int, lost: Double, playing: Boolean, volume: Int): String? = when {
        flow < rate * .02 -> "Receptorul este pornit, dar nu a răspuns cu date (flux zero)"
        flow < rate * .85 -> String.format(Locale.ROOT, "Eroare de flux: vin %.2f din %.2f MS/s; cablu, adaptor OTG, alimentare sau rată prea mare", flow / 1e6, rate / 1e6)
        lost > .05 -> String.format(Locale.ROOT, "Eroare de prelucrare: telefonul pierde %.0f%% din semnal; alege o rată mai mică", lost * 100)
        playing && volume == 0 -> "Sunetul nu se aude: volumul media este zero"
        else -> null
    }
}
