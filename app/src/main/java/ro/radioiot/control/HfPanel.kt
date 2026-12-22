package ro.radioiot.control

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

/** HF helpers: beacon clock, sun, band list and the official WWV propagation bulletin. */
class HfPanel(private val a: Activity, private val root: LinearLayout, private val listen: (Long, RxMode) -> Unit, private val transmit: (TxDraft) -> Unit) {
    private val ui = PanelUi(a); private val form = PanelForm(a, ui); private val prefs = a.getSharedPreferences("radio_iot", Activity.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper()); private val io = Executors.newSingleThreadExecutor(); @Volatile private var closed = false; private val rows = ArrayList<TextView>(); private lateinit var clock: TextView
    private val utc = SimpleDateFormat("HH:mm:ss", Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }; private val local = SimpleDateFormat("HH:mm", Locale.ROOT)
    private val tick = object : Runnable { override fun run() { if (closed) return; val now = System.currentTimeMillis(); clock.text = "UTC ${utc.format(Date(now))} • schimbare în ${10 - now / 1000 % 10} s"
        rows.forEachIndexed { i, t -> val (c, p) = HfBeacons.station(now, i); t.text = "${HamBands.mhz(HfBeacons.bands[i])} MHz   $c • $p" }; main.postDelayed(this, 1000 - now % 1000) } }
    fun close() { closed = true; main.removeCallbacksAndMessages(null); io.shutdownNow() }
    fun render() {
        ui.put(root, ui.text("HF și propagare", 26f, true), 12)
        val b = ui.card(root, "Balize internaționale • ce emite acum"); clock = ui.text("", 14f).apply { tag = "hf:clock" }; ui.put(b, clock)
        HfBeacons.bands.forEachIndexed { i, hz -> val t = ui.text("", 15f, true).apply { fontFeatureSettings = "tnum"; minHeight = ui.dp(48); gravity = android.view.Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; background = ui.ripple(ui.surface2, 14); setPadding(ui.dp(12), 0, ui.dp(12), 0); setOnClickListener { ui.action("Baliză HF") { listen(hz - 700, RxMode.USB) } } }; rows.add(t); ui.put(b, t, 6); if (i == 4) Unit }
        ui.put(b, ui.text("Atinge un rând ca să asculți baliza în CW. Programul este cel nominal; unele balize pot fi oprite. Ora telefonului trebuie să fie exactă.", 12f), 0)

        val s = ui.card(root, "Soare și linia gri"); val out = ui.text("", 14f); val far = form.field("", caps = true)
        fun show() { out.text = listOf("Locatorul meu" to prefs.getString("hamLocator", "").orEmpty(), "Corespondent" to far.text.toString()).filter { it.second.isNotBlank() }.joinToString("\n\n") { (n, l) -> runCatching { val (y, x) = HamMath.center(l); val now = System.currentTimeMillis(); val e = SunMath.elevation(now, y, x)
            "$n $l: ${if (e > 6) "zi" else if (e > -6) "LINIA GRI" else "noapte"} (Soare la ${Math.round(e)}°)\n" + SunMath.crossings(now, y, x).joinToString(" • ") { (t, r) -> (if (r) "răsărit " else "apus ") + local.format(Date(t)) }.ifBlank { "Fără răsărit sau apus în 24 h" } }.getOrElse { "$n: locator invalid" } }.ifBlank { "Completează locatorul în Unelte radioamator sau al corespondentului mai jos." } }
        ui.put(s, out); ui.labeled(s, "Locator corespondent", far); ui.put(s, ui.button("Calculează") { show() }, 4); ui.put(s, ui.text("Orele sunt cele ale telefonului.", 12f), 0); show()

        val w = ui.card(root, "Buletin de propagare NOAA"); val bulletin = ui.text("Se descarcă numai la cerere.", 14f); ui.put(w, bulletin)
        ui.put(w, ui.button("Citește buletinul WWV") { bulletin.text = "Se descarcă…"; io.execute { val r = runCatching { PanelForm.download("https://services.swpc.noaa.gov/text/wwv.txt", 20000).lines().filterNot { it.startsWith("#") || it.startsWith(":") }.joinToString("\n").trim() }; main.post { if (!closed) bulletin.text = r.getOrElse { "Buletin indisponibil: ${it.message}" } } } }, 4)
        ui.put(w, ui.text("Orientativ: flux solar mare ajută 10–20 m; indice K de 4 sau mai mult înseamnă perturbații.", 12f), 0)

        val f = ui.card(root, "Frecvențe HF uzuale"); val names = HamBands.all.filter { it.hf }; val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun fill(i: Int) { list.removeAllViews(); val band = names[i]; ui.put(list, ui.text("${band.name}: ${band.range()}", 15f, true)); HamBands.spots.filter { it.hz in band.low..band.high }.forEach { p -> val row = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }; row.addView(ui.text("${HamBands.mhz(p.hz)}\n${p.name} • ${p.rx.name}", 14f), LinearLayout.LayoutParams(0, -2, 1f)); row.addView(ui.button("Ascultă") { listen(p.hz, p.rx) })
            if (p.tx != null) row.addView(ui.button("Emisie…") { transmit(TxDraft(p.hz, p.tx, p.tx.fixed ?: if (p.rx == RxMode.LSB) TxModulation.LSB else TxModulation.USB)) }); ui.put(list, row, 4) } }
        ui.labeled(f, "Bandă", form.spinner(names.map { it.name }, prefs.getInt("hfBand", 3)) { prefs.edit().putInt("hfBand", it).apply(); fill(it) }); ui.put(f, list)
        ui.put(f, ui.text("HackRF recepționează de la 1 MHz, dar este puțin sensibil în HF; folosește antenă potrivită și filtru. Marginile benzilor sunt orientative: autorizația și reglementarea ANCOM au prioritate.", 12f), 0)
        tick.run()
    }
}
