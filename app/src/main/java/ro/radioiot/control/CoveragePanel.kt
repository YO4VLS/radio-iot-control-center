package ro.radioiot.control

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.widget.LinearLayout
import ro.radioiot.propagation.api.RepeaterSpec
import ro.radioiot.propagation.runtime.PropagationRuntime

/** Entry to the coverage simulator (Radio Propagation Lab), which runs on its own screen. */
class CoveragePanel(private val a: Activity, private val root: LinearLayout) {
    companion object { fun open(a: Activity, site: RepeaterSpec? = null) = a.startActivity(PropagationRuntime.intent(a, site)) }
    private val ui = PanelUi(a); private val main = Handler(Looper.getMainLooper()); @Volatile private var closed = false
    fun close() { closed = true }
    fun render() {
        ui.put(root, ui.text("Simulare acoperire", 24f, true), 8)
        val c = ui.card(root, "Până unde ajunge un emițător"); val own = runCatching { HamMath.center(Station.locator(a)) }.getOrNull()
        ui.put(c, ui.text("Alegi locul, frecvența și antena, iar aplicația calculează nivelul pe relief, cu modelul ITM (Longley-Rice), 20–2000 MHz. Totul se calculează pe telefon, fără internet. Nu se emite nimic."), 8)
        ui.put(c, ui.button("Deschide harta", ButtonKind.PRIMARY) { open(a) }.apply { tag = "cover:open" }, 4)
        ui.put(c, ui.text(if (own == null) "Locatorul tău nu este completat, deci harta se deschide în Dobrogea. Îl pui în Setări." else "Harta se deschide la locatorul tău, ${Station.locator(a)}.", 13f).apply { tag = "cover:from" }, 0)
        val l = ui.card(root, "Repetoare apropiate"); val note = ui.text(if (own == null) "Completează locatorul ca să vezi repetoarele apropiate. Pe hartă le cauți oricum cu butonul „Repetoare”." else "Se încarcă locurile…", 13f).apply { tag = "cover:near" }; ui.put(l, note, 6)
        if (own != null) Thread { val near = runCatching { Repeater.near(Repeater.load(a.applicationContext), own, 6).filter { it.tx != null } }.getOrDefault(emptyList())
            main.post { if (!closed) { note.text = if (near.isEmpty()) Repeater.NONE else "Atinge unul ca să îi calculezi acoperirea. Frecvențele se completează singure."
                near.forEach { r -> ui.put(l, ui.button("${r.title}\n${Repeater.mhz(r.listen)} MHz • ${Math.round(r.km(own))} km", ButtonKind.NORMAL) { open(a, CoverageSites.of(r)) }.apply { tag = "cover:site:${r.call}" }, 4) } } } }.start()
        val k = ui.card(root, "Ce trebuie să știi")
        ui.put(k, ui.text("Rezultatul este o estimare. Nu dovedește că o legătură merge.\nPuterea, înălțimea antenei și sensibilitatea nu sunt în lista ANCOM: le completezi tu, altfel calculul nu pornește.\nPozițiile din listă sunt rotunjite la circa 1 km. Mută emițătorul pe locul real.\nRelieful inclus acoperă România, la circa 90 m, și cuprinde parțial clădirile și pădurea. Sub 1 km de emițător nu se calculează.", 14f), 6)
        if (Tr.english) ui.put(k, ui.text("Ecranul simulatorului este deocamdată numai în română.", 13f).apply { tag = "cover:language" }, 0)
        ui.put(k, ui.text("Surse: NTIA ITM; relief Copernicus GLO-90; © OpenStreetMap contributors (ODbL); Natural Earth.", 12f), 0)
    }
}
