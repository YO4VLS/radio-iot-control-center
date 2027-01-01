package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.abs

/** Local point-in-footprint with even/odd holes; boundary is included.
 * Coordinates are local relative to the selected point (antimeridian safe). */
object SiteHeight {
    fun contains(point:GeoPoint, obstacle:Obstacle):Boolean {
        var inside=false
        for(ring in obstacle.rings) {
            for(i in 1 until ring.size) {
                val a=ring[i-1]; val b=ring[i]
                val x1=Math.IEEEremainder(a.longitudeDeg-point.longitudeDeg,360.0)
                val x2=Math.IEEEremainder(b.longitudeDeg-point.longitudeDeg,360.0)
                val y1=a.latitudeDeg-point.latitudeDeg; val y2=b.latitudeDeg-point.latitudeDeg
                val dx=x2-x1; val dy=y2-y1
                if((dx!=0.0 || dy!=0.0) && abs(x1*dy-y1*dx)<=1e-10* kotlin.math.hypot(dx,dy) &&
                    0.0 in minOf(x1,x2)-1e-10..maxOf(x1,x2)+1e-10 &&
                    0.0 in minOf(y1,y2)-1e-10..maxOf(y1,y2)+1e-10) return true
                if((y1>0)!=(y2>0) && x1+(x2-x1)*(-y1)/(y2-y1)>0) inside=!inside
            }
        }
        return inside
    }
    fun buildings(point:GeoPoint, items:List<Obstacle>) =
        items.filter { it.classified && !it.forest && contains(point,it) }

    /** Ground in a known vertical datum, physical building height, mast above roof.
     * surfaceM is the elevation actually used by the propagation raster (DSM or DTM).
     * Caller MUST confirm compatible vertical datums before invoking. */
    data class Roof(val groundM:Double,val buildingM:Double,val mastM:Double,val surfaceM:Double) {
        init {
            require(listOf(groundM,buildingM,mastM,surfaceM).all { it.isFinite() })
            require(buildingM>0 && mastM>=0)
        }
        val amslM get()=groundM+buildingM+mastM
        val groundAglM get()=buildingM+mastM
        val modelAglM get()=amslM-surfaceM
        val usableByItm get()=modelAglM.isFinite() && modelAglM in .5..3000.0
    }
}
