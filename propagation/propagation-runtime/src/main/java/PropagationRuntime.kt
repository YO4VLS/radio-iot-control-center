package ro.radioiot.propagation.runtime

import android.content.Context
import android.content.Intent
import android.os.Bundle
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.api.HostAdapter
import ro.radioiot.propagation.api.RepeaterSpec
import ro.radioiot.propagation.ui.PlannerWorkspace
import ro.radioiot.propagationlab.LabActivity

/**
 * The only entry point for an application that embeds the simulator. The host registers itself from its Application class,
 * so that a screen restored after the process was stopped finds the same data and colours. Nothing is registered in the demo.
 */
object PropagationRuntime {
    const val VERSION = "0.1.62-dev"
    /** Lets the screen close back into the host instead of staying on the advanced form. */
    internal const val EMBEDDED = "ro.radioiot.propagation.EMBEDDED"
    internal const val SITE = "ro.radioiot.propagation.SITE"

    /** Read on the main thread each time a screen opens. Only colours and neutral data cross this border. */
    interface Host : HostAdapter {
        val title: String get() = "Propagation Lab"
        val subtitle: String get() = "Simulator RF independent"
        /** Sent only to the OpenStreetMap tile server, and only after the user turned the online map on. */
        val userAgent: String? get() = null
        val light: Boolean get() = false
        fun palette(): PlannerWorkspace.Palette = PlannerWorkspace.Palette()
    }
    @Volatile var host: Host? = null

    /** Opens the map. Fields the host does not know stay null and are asked from the user; nothing is filled in for them. */
    fun intent(context: Context, site: RepeaterSpec? = null): Intent = Intent(context,LabActivity::class.java).apply {
        putExtra(EMBEDDED,true)
        if(site!=null) putExtra(SITE,pack(site))
    }

    internal fun pack(s: RepeaterSpec) = Bundle().apply {
        putString("id",s.id); putString("source",s.source)
        putDouble("lat",s.site.latitudeDeg); putDouble("lon",s.site.longitudeDeg)
        s.site.horizontalAccuracyM?.let { putDouble("accuracyM",it) }
        s.downlinkHz?.let { putLong("downlinkHz",it) }; s.uplinkHz?.let { putLong("uplinkHz",it) }
        s.txPowerW?.let { putDouble("txPowerW",it) }; s.antennaAglM?.let { putDouble("antennaAglM",it) }
        s.rxSensitivityDbm?.let { putDouble("rxSensitivityDbm",it) }; s.observedAtEpochMs?.let { putLong("observed",it) }
    }
    internal fun unpack(b: Bundle): RepeaterSpec? {
        fun double(k: String) = if(b.containsKey(k)) b.getDouble(k).takeIf { it.isFinite() } else null
        fun long(k: String) = if(b.containsKey(k)) b.getLong(k) else null
        val lat=double("lat")?.takeIf { it in -90.0..90.0 } ?: return null
        val lon=double("lon")?.takeIf { it in -180.0..180.0 } ?: return null
        return RepeaterSpec(b.getString("id").orEmpty(),GeoPoint(lat,lon,double("accuracyM")),long("downlinkHz"),long("uplinkHz"),
            double("txPowerW"),double("antennaAglM"),double("rxSensitivityDbm"),b.getString("source"),long("observed"))
    }
}
