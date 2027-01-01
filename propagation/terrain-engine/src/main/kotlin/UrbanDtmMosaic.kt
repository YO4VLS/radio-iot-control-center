package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.*
import java.util.Locale
import kotlin.math.*

/** An explicit group of authorized DTM crops in one declared vertical datum.
 * No resampling between crops, vertical conversion, or DSM substitution. */
class UrbanDtmMosaic(tiles:List<UrbanDtm>,val datum:String):TerrainProvider {
    val tiles=tiles.filter { it.datum==datum }.distinctBy { it.sha }
        .sortedWith(compareBy<UrbanDtm>({ maxOf(it.nativeCellM,it.spacingM) },{ it.nativeCellM },{ it.sha }))
    init { require(this.tiles.isNotEmpty()) }
    val description get()="DTM local • ${tiles.size} zone • pas minim %.1f m".format(Locale.ROOT,tiles.minOf { it.spacingM })
    /** Prefer the finest eligible crop. An interior NODATA in the selected crop
     * remains unknown, even when a coarser tile overlaps it. Never extrapolate. */
    fun tileAt(p:GeoPoint):UrbanDtm?=tiles.firstOrNull { it.containsSample(p) }
    override fun elevation(point:GeoPoint):ElevationSample =
        tileAt(point)?.elevation(point) ?: ElevationSample(null,datum,"DTM:uncovered")
    fun screen(a:GeoPoint,b:GeoPoint,za:Double,zb:Double):UrbanDtm.Screen =
        screenUrbanTerrain(this,tiles.minOf { it.spacingM },a,b,za,zb)
}
