package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Geographical screening only. A single station's vertical trace is assumed
 * applicable to equal-hop control points only within an explicitly declared
 * user radius. This is not a validated ionospheric correlation distance. */
object HfPathAssessment {
    data class Hop(val midpoint:GeoPoint,val separationKm:Double)
    data class Mode(val hops:Int,val controls:List<Hop>,val withinRadius:Boolean)
    data class Result(val distanceKm:Double,val station:GeoPoint,val radiusKm:Double,val modes:List<Mode>)
    private data class V(val x:Double,val y:Double,val z:Double) {
        operator fun plus(b:V)=V(x+b.x,y+b.y,z+b.z)
        operator fun times(t:Double)=V(x*t,y*t,z*t)
        fun dot(b:V)=x*b.x+y*b.y+z*b.z
        fun cross(b:V)=V(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
        val magnitude get()=sqrt(dot(this))
    }
    private fun unit(p:GeoPoint):V {
        require(p.latitudeDeg in -90.0..90.0 && p.longitudeDeg in -180.0..180.0)
        val y=Math.toRadians(p.latitudeDeg);val x=Math.toRadians(p.longitudeDeg)
        return V(cos(y)*cos(x),cos(y)*sin(x),sin(y))
    }
    fun assess(tx:GeoPoint,rx:GeoPoint,station:GeoPoint,radiusKm:Double):Result {
        require(radiusKm in 1.0..3000.0)
        val a=unit(tx);val b=unit(rx);unit(station)
        val omega=atan2(a.cross(b).magnitude,a.dot(b).coerceIn(-1.0,1.0))
        val distanceKm=Radio.radius/1000*omega
        // At antipodal terminals the great-circle path is undefined.
        require(distanceKm>=1.0 && PI-omega>1e-8)
        fun point(f:Double):GeoPoint {
            val p=a*(sin((1-f)*omega)/sin(omega))+b*(sin(f*omega)/sin(omega))
            return GeoPoint(Math.toDegrees(atan2(p.z,hypot(p.x,p.y))),Math.toDegrees(atan2(p.y,p.x)))
        }
        val modes=(1..6).map{hops->
            val controls=(0 until hops).map{i->
                val p=point((i+.5)/hops)
                Hop(p,Radio.distance(station,p)/1000)
            }
            Mode(hops,controls,controls.all{it.separationKm<=radiusKm})
        }
        return Result(distanceKm,station,radiusKm,modes)
    }
}
