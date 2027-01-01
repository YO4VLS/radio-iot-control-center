package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*
import kotlin.math.*

/** Sampled centre-line vertical profile. Not a full 3D Fresnel-volume test. */
object UrbanProfile {
    data class Sample(val distanceM:Double,val terrainM:Double?,val surfaceM:Double?,val rayM:Double,
                      val fresnelM:Double,val unknownObstacle:Boolean,val hasBuilding:Boolean) {
        val clearanceM get()=surfaceM?.let { rayM-it }
        val fraction get()=clearanceM?.let { if(fresnelM>0) it/fresnelM else null }
    }
    data class Result(val distanceM:Double,val samples:List<Sample>,val datum:String,val sources:Set<String>,
                      val buildingSpans:Int,val unknownSamples:Int,val minimumClearanceM:Double?,
                      val minimumFresnelFraction:Double?,val dominant:Sample?,val knifeEdgeDb:Double?,
                      val gisProvided:Boolean,val multiEdge:MultiEdge.Result)
    fun calculate(a:GeoPoint,b:GeoPoint,za:Double,zb:Double,hz:Long,dtm:UrbanDtmMosaic,
                  obstacles:List<Obstacle>?):Result {
        val d=Radio.distance(a,b)
        require(d in 10.0..2000.0 && abs(a.latitudeDeg)<=75 && abs(b.latitudeDeg)<=75 &&
            abs(b.longitudeDeg-a.longitudeDeg)<1 && za in -500.0..20000.0 && zb in -500.0..20000.0 &&
            hz in 20000000L..2000000000L)
        val items=obstacles.orEmpty().filter { it.classified }
        require(items.sumOf { it.rings.sumOf { ring -> ring.size.toLong() } }<=250000) { "GIS_LIMIT" }
        val spans=DirectRay.footprints(a,b,items)
        require(spans.size<=2000) { "SPAN_LIMIT" }
        val spacing=dtm.tiles.minOf { it.spacingM }
        val n=ceil(d/(spacing*.5).coerceAtLeast(.25)).toInt().coerceIn(2,10000)
        // Insert boundary and midpoint of every detected footprint to avoid skipping a narrow building.
        val fractions=java.util.TreeSet<Double>()
        for(i in 0..n) fractions.add(i.toDouble()/n)
        for(s in spans) { fractions.add(s.from);fractions.add((s.from+s.to)/2);fractions.add(s.to) }
        val sorted=spans.sortedBy { it.from }
        val active=mutableListOf<DirectRay.Span>()
        var next=0
        val sources=linkedSetOf<String>()
        val samples=fractions.map { t ->
            if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            // Match the footprint projection (local linear interpolation), no dateline.
            val p=GeoPoint(a.latitudeDeg+(b.latitudeDeg-a.latitudeDeg)*t,a.longitudeDeg+(b.longitudeDeg-a.longitudeDeg)*t)
            val h=dtm.elevation(p)
            h.elevationM?.let { sources+=h.source }
            active.removeAll { it.to<t }
            while(next<sorted.size && sorted[next].from<=t) {
                val span=sorted[next++];if(span.to>=t) active.add(span)
            }
            val ground=h.elevationM
            var roof=ground
            var unknown=false
            for(s in active) {
                val ob=s.obstacle;val base=ob.base;val top=ob.top
                // Vegetation cannot be treated as an opaque knife edge.
                if(ob.forest || base==null || top==null || base !in -500.0..9000.0 ||
                    top !in -500.0..20000.0 || top<=base || (ground!=null && top<ground)) unknown=true
                else if(roof!=null) roof=max(roof,top)
            }
            val at=t*d
            val bend=if(t==0.0 || t==1.0) 0.0 else Radio.bulge(at,d-at)
            val radius=if(t==0.0 || t==1.0) 0.0 else Radio.fresnel(hz,at,d-at)
            Sample(at,ground,if(unknown) null else roof,za+(zb-za)*t-bend,radius,unknown,active.any{!it.obstacle.forest})
        }
        val missing=samples.count { it.surfaceM==null }
        val usable=missing==0
        val clear=if(usable) samples.minOf { it.clearanceM!! } else null
        val dominant=if(usable) samples.filter { it.fresnelM>0 }.minByOrNull { it.fraction!! } else null
        // Single dominant equivalent edge only; no total path-loss or multiple-edge prediction.
        val loss=dominant?.let { s ->
            val clearance=s.clearanceM!!
            val ratio=s.fraction!!
            val endsClear=samples.first().clearanceM!!>0 && samples.last().clearanceM!!>0
            val angle=atan2(zb-za,d)
            if(!endsClear || abs(angle)>=.2) null
            else if(ratio>=.6) 0.0
            else if(atan(abs(clearance)/s.distanceM)+atan(abs(clearance)/(d-s.distanceM))>=.2) null
            else {
                val v=-sqrt(2.0)*ratio
                if(v<=-.78) 0.0 else max(0.0,6.9+20*asinh(v-.1)/ln(10.0))
            }
        }
        val multi=if(!usable) MultiEdge.Result(MultiEdge.Status.UNKNOWN_PROFILE,0)
            else if(samples.first().clearanceM!!<=0 || samples.last().clearanceM!!<=0)
                MultiEdge.Result(MultiEdge.Status.ENDPOINT_BLOCKED,0)
            else MultiEdge.calculate(d,za,zb,hz,equivalentEdges(samples))
        return Result(d,samples,dtm.datum,sources,spans.count { !it.obstacle.forest },missing,clear,
            dominant?.fraction,dominant,loss,obstacles!=null,multi)
    }

    /** One candidate per connected building-covered run (avoid one blade per raster
     * point on a flat roof), plus local terrain peaks in the corrected vertical section.
     * This is a sampled equivalent-edge approximation, not an actual edge mesh.
     */
    internal fun equivalentEdges(samples:List<Sample>):List<MultiEdge.Edge> {
        require(samples.size>=3 && samples.all { it.surfaceM!=null })
        val d=samples.last().distanceM
        val edges=sortedMapOf<Double,MultiEdge.Edge>()
        fun add(s:Sample) { if(s.distanceM>0 && s.distanceM<d)
            edges[s.distanceM]=MultiEdge.Edge(s.distanceM,s.surfaceM!!) }
        fun z(i:Int):Double {
            val p=samples[i]
            return p.surfaceM!! + if(i==0 || i==samples.lastIndex) 0.0 else Radio.bulge(p.distanceM,d-p.distanceM)
        }
        var i=1
        while(i<samples.lastIndex) {
            if(samples[i].hasBuilding) {
                val start=i
                while(i<samples.lastIndex && samples[i].hasBuilding)i++
                val best=(start until i).minByOrNull { samples[it].fraction!! }!!
                add(samples[best])
            } else {
                // Both neighbours must be bare terrain; building transitions are covered
                // by the equivalent building candidate, not an artificial terrain edge.
                if(!samples[i-1].hasBuilding && !samples[i+1].hasBuilding &&
                    z(i)>=z(i-1) && z(i)>z(i+1))add(samples[i])
                i++
            }
        }
        // Also preserve the most restrictive sample on a terrain slope when no local
        // peak represents it. Do not duplicate building runs.
        val dominant=samples.subList(1,samples.lastIndex).minByOrNull { it.fraction!! }!!
        if(!dominant.hasBuilding)add(dominant)
        return edges.values.toList()
    }
}
