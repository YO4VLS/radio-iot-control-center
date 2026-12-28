package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import kotlin.math.roundToInt

/** "Compensate the compass": what can be done when metal or magnets disturb the field. Shared by the antenna page and the satellite pass. */
class CompassHelp(private val a: Activity, private val ui: PanelUi, private val form: PanelForm, private val sensor: AimSensor, private val side: () -> AntennaAim.Side, private val place: () -> Pair<Double, Double>?, private val changed: () -> Unit) {
    /** One line for the page while the compensation is on; empty otherwise. */
    fun state(now: Long): String { val h = sensor.held ?: return ""; return "Busolă compensată: câmpul magnetic nu mai contează" + (if (h.old(now)) ". Au trecut ${h.minutes(now)} minute: verifică direcția și compensează din nou." else ".") }
    private fun hold(azimuth: Double, what: String) { if (!sensor.hold(side(), azimuth, System.currentTimeMillis())) { form.toast("Senzorii nu au răspuns încă. Mai încearcă o dată."); return }
        AppLog.note("BUSOLĂ", "compensată după $what"); changed(); form.toast("Compensat. Direcția vine acum din giroscop.") }
    /** [target] is the direction of the chosen destination, when it can be seen or is known. */
    fun open(target: Pair<String, Double>?) { val area = "Busolă"
        val box = ui.col().apply { setPadding(ui.dp(20), ui.dp(8), ui.dp(20), 0) }; var d: AlertDialog? = null
        if (sensor.held != null) { ui.put(box, ui.text(state(System.currentTimeMillis()), 14f, true), 6); ui.put(box, ui.button("Revino la busola obișnuită", ButtonKind.NORMAL) { sensor.release(); changed(); d?.dismiss() }.apply { tag = "compass:release" }, 8) }
        ui.put(box, ui.text("1. Încearcă întâi", 15f, true), 2); ui.put(box, ui.text("Îndepărtează telefonul de metal, magneți, husă magnetică și mașină. Apoi mișcă-l de câteva ori în aer în forma cifrei 8: telefonul își reface singur calibrarea.", 14f), 10)
        ui.put(box, ui.text("2. Dacă rămâne deranjată", 15f, true), 2)
        if (!sensor.gyro) ui.put(box, ui.text("Telefonul nu are giroscop, așa că direcția nu poate fi ținută fără câmpul magnetic.", 14f), 8) else {
            ui.put(box, ui.text("Îndreaptă telefonul (partea „${side().title.lowercase()}”) spre ceva a cărui direcție o știi și apasă butonul potrivit. De atunci, direcția vine din giroscop, iar metalul din jur nu o mai strică.", 14f), 8)
            val l = ArrayList<android.view.View>(); if (target != null) l += ui.button("Arăt acum spre ${target.first}, la ${AntennaAim.words(target.second)}", ButtonKind.PRIMARY) { hold(target.second, "destinație"); d?.dismiss() }.apply { tag = "compass:target" }
            place()?.let { (y, x) -> val (az, up) = Sun.look(System.currentTimeMillis(), y, x); if (up in 3.0..60.0) l += ui.button("Arăt acum spre Soare, la ${AntennaAim.words(az)}", ButtonKind.NORMAL) { hold(Sun.look(System.currentTimeMillis(), y, x).first, "Soare"); d?.dismiss() }.apply { tag = "compass:sun" } }
            l.forEach { ui.put(box, it, 4) }; if (l.any { it.tag == "compass:sun" }) ui.put(box, ui.text("Nu te uita la Soare: aliniază telefonul cu umbra lui.", 13f), 6)
            val deg = form.field("", true).apply { tag = "compass:degrees"; hint = "de exemplu 135" }; ui.labeled(box, "Sau scrie azimutul adevărat spre care arăți (grade)", deg)
            ui.put(box, ui.button("Folosește azimutul scris", ButtonKind.NORMAL) { val v = deg.text.toString().trim().replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..360.0 }; if (v == null) form.toast("Scrie un număr între 0 și 360") else { hold(v, "azimut scris, ${v.roundToInt()}°"); d?.dismiss() } }.apply { tag = "compass:typed" }, 6)
            ui.put(box, ui.text("Ține minte: giroscopul se abate încet, deci repetă după circa 10 minute. Compensarea se termină când ieși din pagină sau din aplicație.", 13f), 4) }
        d = AlertDialog.Builder(a).setTitle("Compensează busola").setView(ScrollView(a).apply { addView(box) }).setNegativeButton("Închide", null).show() }
}
