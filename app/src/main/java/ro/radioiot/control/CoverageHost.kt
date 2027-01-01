package ro.radioiot.control

import android.content.Context
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.api.RepeaterSpec
import ro.radioiot.propagation.api.RfObservation
import ro.radioiot.propagation.runtime.PropagationRuntime
import ro.radioiot.propagation.ui.PlannerWorkspace

/** What the simulator may know about a station. Power, antenna height and sensitivity are in no list, so they stay unknown. */
object CoverageSites {
    private const val ROUNDED = 1000.0
    /** The list rounds positions to about 1 km; a position corrected by the owner is no longer that one. */
    private fun rounded(r: Repeater) = r.mine.isBlank() || r.mine.endsWith(":${r.lat}:${r.lon}")
    fun of(r: Repeater) = RepeaterSpec(r.title, GeoPoint(r.lat, r.lon, ROUNDED.takeIf { rounded(r) }), r.tx, r.rx.takeIf { !r.beacon }, null, null, null,
        "lista ANCOM din ${Repeater.DATED}" + (if (r.mine.isBlank()) "" else ", cu corecțiile tale") + if (r.swapped) ". Intrarea și ieșirea par inversate în listă: verifică." else "", null)
    fun of(p: RadioPlace) = RepeaterSpec(listOf(p.title, p.name).filter { it.isNotBlank() }.distinct().joinToString(" • "), GeoPoint(p.lat, p.lon, ROUNDED.takeIf { "rotunjită" in p.note }),
        p.listen, p.input, null, null, null, p.source, null)
    /** Those the owner noted as stopped, and entries without an output frequency, are left out. */
    fun all(l: List<Repeater>) = l.filter { it.tx != null && it.works != false }.map(::of)
}

/** The application as seen by the simulator: colours, the own locator and the repeater list. It gives nothing else away. */
class CoverageHost(private val c: Context) : PropagationRuntime.Host {
    override val title get() = "Simulare acoperire"
    override val subtitle get() = "Estimare, nu măsurătoare"
    override val userAgent = "RadioIoTControlCenter/${runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull() ?: "?"} (+https://github.com/YO4VLS/radio-iot-control-center)"
    override val light get() = AppTheme.palette.light
    override fun palette() = AppTheme.palette.let { p -> PlannerWorkspace.Palette(canvas = p.bg, panel = p.surface, border = p.stroke, accent = p.accent, text = p.fg, muted = p.muted,
        input = p.surface2, active = p.accentSoft, badge = p.accentSoft, onAccent = p.onAccent) }
    override fun selectedPoint(): GeoPoint? = runCatching { HamMath.center(Station.locator(c)).let { GeoPoint(it.first, it.second) } }.getOrNull()
    override fun sites(): List<RepeaterSpec> = runCatching { CoverageSites.all(Repeater.load(c)) }.getOrDefault(emptyList())
    override fun observations(): List<RfObservation> = emptyList()
}
