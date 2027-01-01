package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

object Hata {
    enum class Area { CITY, SUBURBAN, OPEN }
    fun medianLoss(mhz:Double,km:Double,baseM:Double,mobileM:Double,area:Area):Double {
        require(mhz in 150.0..1500.0 && km in 1.0..20.0)
        require(baseM in 30.0..200.0 && mobileM in 1.0..10.0)
        val f = log10(mhz)
        val b = log10(baseM)
        val a = (1.1*f-.7)*mobileM-(1.56*f-.8)
        val city = 69.55+26.16*f-13.82*b-a+(44.9-6.55*b)*log10(km)
        return when(area) {
            Area.CITY -> city
            Area.SUBURBAN -> city-2*log10(mhz/28).pow(2)-5.4
            Area.OPEN -> city-4.78*f*f+18.33*f-40.94
        }
    }
}

data class Obstacle(val rings:List<List<GeoPoint>>, val forest:Boolean,
                    val base:Double?=null, val top:Double?=null, val classified:Boolean=true,
                    val heightM:Double?=null)

/** Local equirectangular projection. Distances along the horizontal track. */
object DirectRay {
    data class Stats(val footprintM:Double,val intersectM:Double,val unknownM:Double)
    private fun union(spans:List<Pair<Double,Double>>):Double {
        var end = 0.0
        var sum = 0.0
        for ((lo,hi) in spans.sortedBy { it.first }) {
            sum += max(0.0,hi-max(lo,end))
            end = max(end,hi)
        }
        return sum
    }

    data class Span(val from:Double,val to:Double,val obstacle:Obstacle)
    /** Same planar footprint intersections used by direct ray and profile. */
    fun footprints(tx:GeoPoint,rx:GeoPoint,items:List<Obstacle>):List<Span> {
        val d = Radio.distance(tx,rx)
        require(d in 10.0..20000.0 && abs(tx.latitudeDeg)<80)
        val scale = cos(Math.toRadians((tx.latitudeDeg+rx.latitudeDeg)/2))
        fun east(p:GeoPoint) = Math.IEEEremainder(p.longitudeDeg-tx.longitudeDeg,360.0)*scale
        val dx = east(rx)
        val dy = rx.latitudeDeg-tx.latitudeDeg
        val norm = dx*dx+dy*dy
        val result=mutableListOf<Span>()
        for (item in items) {
            val cuts = mutableListOf<Double>()
            for (ring in item.rings) {
                var u = 0.0
                var v = 0.0
                for ((i,p) in ring.withIndex()) {
                    val x = east(p)
                    val y = p.latitudeDeg-tx.latitudeDeg
                    val a = (x*dx+y*dy)/norm
                    val b = y*dx-x*dy
                    if (i>0 && (b>0)!=(v>0)) cuts.add(u+(a-u)*v/(v-b))
                    u=a
                    v=b
                }
            }
            cuts.sort()
            for (j in 1 until cuts.size step 2) {
                val lo = max(0.0,cuts[j-1])
                val hi = min(1.0,cuts[j])
                if (hi<=lo) continue
                result.add(Span(lo,hi,item))
            }
        }
        return result
    }

    fun trace(tx:GeoPoint,rx:GeoPoint,txZ:Double,rxZ:Double,items:List<Obstacle>):Stats {
        val d=Radio.distance(tx,rx)
        val plan = mutableListOf<Pair<Double,Double>>()
        val hits = mutableListOf<Pair<Double,Double>>()
        val missing = mutableListOf<Pair<Double,Double>>()
        val bend = d*d/(2*Radio.radius*4/3)
        val slope = rxZ-txZ-bend
        for (span in footprints(tx,rx,items)) {
                val lo=span.from;val hi=span.to;val item=span.obstacle
                plan.add(lo to hi)
                val floor = item.base
                val roof = item.top
                if (floor==null || roof==null || roof<=floor) {
                    missing.add(lo to hi)
                    continue
                }
                // Split at vertical entry/exit of the ray, including Earth curvature.
                val parts = mutableListOf(lo,hi)
                for (z in listOf(floor,roof)) {
                    val delta = slope*slope-4*bend*(txZ-z)
                    if (delta<0) continue
                    for (s in listOf(-1,1)) {
                        val t = (-slope+s*sqrt(delta))/(2*bend)
                        if (t>lo && t<hi) parts.add(t)
                    }
                }
                parts.sort()
                for (k in 1 until parts.size) {
                    val t = (parts[k-1]+parts[k])/2
                    if (txZ+slope*t+bend*t*t in floor..roof) hits.add(parts[k-1] to parts[k])
                }
        }
        return Stats(d*union(plan),d*union(hits),d*union(missing))
    }
}
