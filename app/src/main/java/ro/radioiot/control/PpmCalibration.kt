package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.widget.EditText
import android.widget.LinearLayout
import java.util.Locale

/** Guided oscillator calibration against a carrier whose frequency the operator knows. Receive only. */
class PpmCalibration(private val a: Activity, private val saved: (Double, Boolean) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val main = Handler(Looper.getMainLooper())
    fun ask() {
        val c = SdrPlayback.snapshot.takeIf { it.active }?.config
        if (c == null) { form.toast("Pornește întâi recepția, în modul AM sau USB, pe o purtătoare cu frecvență cunoscută"); return }
        val field: EditText = form.field(SdrTuning.mhz(SdrPlayback.tuned), true).apply { tag = "sdr:ppm:ref" }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(ui.dp(22), ui.dp(8), ui.dp(22), 0) }
        ui.labeled(box, "Frecvența exactă a referinței (MHz)", field)
        ui.put(box, ui.text("Potrivite: WWV sau BPM pe 5, 10 și 15 MHz, un generator cu GPS, o baliză cu frecvență controlată. Purtătoarea trebuie să fie cea mai puternică din apropiere.\n\nNepotrivite: posturile FM, repetoarele și semnalele Wi-Fi sau GSM. Cu cât frecvența este mai mare, cu atât rezultatul este mai precis. Lasă receptorul să se încălzească 15–20 de minute.", 13f))
        AlertDialog.Builder(a).setTitle("Calibrare ${c.title}").setView(android.widget.ScrollView(a).apply { addView(box) }).setNegativeButton("Renunță", null).setPositiveButton("Măsoară") { _, _ -> measure(field.text.toString()) }.show()
    }
    private fun measure(text: String) {
        val c = SdrPlayback.snapshot.takeIf { it.active }?.config ?: run { form.toast("Recepția s-a oprit"); return }; val hz = PanelForm.mhz(text) ?: run { form.toast("Frecvență invalidă"); return }
        val meter = runCatching { FrequencyMeter(c.rate, c.center, hz) }.getOrElse { form.toast(it.message ?: "Referință invalidă"); return }
        val hack = c.source == "hack"; val current = if (hack) c.hackPpm else c.ppm.toDouble(); SdrPlayback.meter = meter; val end = System.nanoTime() + 45_000_000_000L
        val d = AlertDialog.Builder(a).setTitle("Se măsoară…").setMessage("Aștept semnalul").setNegativeButton("Închide", null).setPositiveButton("Salvează", null).create()
        d.setOnDismissListener { if (SdrPlayback.meter === meter) SdrPlayback.meter = null; main.removeCallbacksAndMessages(null) }; d.show(); d.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
        main.post(object : Runnable { override fun run() {
            if (a.isDestroyed || !d.isShowing) return
            if (!meter.done) {
                val stopped = SdrPlayback.snapshot.let { !it.active || it.config?.center != c.center || it.config?.rate != c.rate }
                if (stopped || System.nanoTime() > end) { SdrPlayback.meter = null; d.setTitle("Măsurare nereușită"); d.setMessage(if (stopped) "Recepția s-a oprit sau a fost schimbată." else "Nicio purtătoare clară la ±${Math.round(FrequencyMeter.span(hz))} Hz de referință. Verifică antena, câștigul și frecvența."); return }
                d.setMessage("Runda ${meter.results.size + 1} din ${FrequencyMeter.ROUNDS}" + if (meter.weak > 0) "\nSemnal prea slab în ${meter.weak} runde" else ""); main.postDelayed(this, 300); return
            }
            SdrPlayback.meter = null; val m = meter.measured(); val ppm = FreqCorrection.solve(hz.toDouble(), c.center.toDouble(), m, current); val valid = Math.abs(ppm) <= FreqCorrection.LIMIT
            fun f(p: String, vararg v: Any) = String.format(Locale.US, p, *v)
            d.setTitle(f("Corecție: %+.2f PPM", ppm)); d.setMessage(f("Recepționat la %.6f MHz, cu %+.1f Hz față de referință.\nVariație între runde: %.1f Hz. Semnal: %.0f dB peste zgomot.", m / 1e6, m - hz, meter.spread(), meter.snr) +
                (if (meter.steady()) "" else "\n\nMăsurările diferă prea mult: semnalul are modulație sau fading. Încearcă altă referință.") + (if (hack) "\n\nSe aplică la recepția și emisia HackRF, de la următoarea pornire." else "\n\nRTL-SDR folosește valori întregi: se salvează ${Math.round(ppm)} PPM. Se aplică de la următoarea pornire."))
            AppLog.event(a, "SDR", f("calibrare %s: %+.2f PPM, variație %.1f Hz, semnal %.0f dB", c.title, ppm, meter.spread(), meter.snr))
            d.getButton(AlertDialog.BUTTON_POSITIVE).apply { isEnabled = meter.steady() && valid; setOnClickListener { saved(ppm, hack); d.dismiss() } }
        } })
    }
}
