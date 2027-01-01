package ro.radioiot.propagation.core

import kotlin.math.*

/** Experimental recursive equivalent knife edges (Deygout-style).
 * Heights are absolute, metres in a single datum; effective Earth curvature is applied once.
 * Only for discrete obstacles in a vertical section; NOT 3-D ray tracing or total path loss.
 */
object MultiEdge {
    data class Edge(val distanceM:Double,val elevationM:Double)
    data class Hit(val distanceM:Double,val elevationM:Double,val v:Double,val lossDb:Double,val depth:Int)
    enum class Status { OK, UNKNOWN_PROFILE, ENDPOINT_BLOCKED, GEOMETRY, LIMIT, AMBIGUOUS }
    data class Result(val status:Status,val candidateCount:Int,val hits:List<Hit> = emptyList(),
                      val lossDb:Double?=null)
    private data class Point(val x:Double,val z:Double,val height:Double)
    private class Refusal(val status:Status):Exception()

    fun calculate(distanceM:Double,txM:Double,rxM:Double,hz:Long,edges:List<Edge>):Result {
        require(distanceM in 10.0..2000.0 && txM in -500.0..20000.0 && rxM in -500.0..20000.0 &&
            hz in 20000000L..2000000000L)
        require(edges.all { it.distanceM>0 && it.distanceM<distanceM && it.elevationM in -500.0..20000.0 } &&
            edges.zipWithNext().all { (a,b)->a.distanceM<b.distanceM })
        if(edges.size>512)return Result(Status.LIMIT,edges.size)
        val points=listOf(Point(0.0,txM,txM))+edges.map {
            Point(it.distanceM,it.elevationM+Radio.bulge(it.distanceM,distanceM-it.distanceM),it.elevationM)
        }+Point(distanceM,rxM,rxM)
        val lambda=299792458.0/hz
        fun solve(reverse:Boolean):List<Hit> {
            val hits=mutableListOf<Hit>()
            fun recurse(lo:Int,hi:Int,depth:Int) {
                if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
                if(hi-lo<=1)return
                val a=points[lo];val b=points[hi]
                val length=b.x-a.x
                val slope=(b.z-a.z)/length
                // Select maximum v relative to THIS subpath, not the original direct ray.
                var best=Double.NEGATIVE_INFINITY;var at=-1;var obstruction=0.0
                val order=if(reverse) (hi-1 downTo lo+1) else (lo+1 until hi)
                for(i in order) {
                    val p=points[i];val dl=p.x-a.x;val dr=b.x-p.x
                    val h=p.z-(a.z+slope*dl)
                    val v=h*sqrt(2/lambda*(1/dl+1/dr))
                    if(v>best) { best=v;at=i;obstruction=h }
                }
                if(best<=-.78)return
                if(hits.size>=32 || depth>=32)throw Refusal(Status.LIMIT)
                val p=points[at]
                // Small-angle domain; no extrapolation onto vertical/near-touching edges.
                if(abs(atan(slope))>=.2 ||
                    atan(abs(obstruction)/(p.x-a.x))+atan(abs(obstruction)/(b.x-p.x))>=.2)
                    throw Refusal(Status.GEOMETRY)
                val j=max(0.0,6.9+20*asinh(best-.1)/ln(10.0))
                hits.add(Hit(p.x,p.height,best,j,depth))
                recurse(lo,at,depth+1)
                recurse(at,hi,depth+1)
            }
            if(abs(atan2(rxM-txM,distanceM))>=.2)throw Refusal(Status.GEOMETRY)
            recurse(0,points.lastIndex,0)
            return hits
        }
        // Opposite tie-breaking guards ambiguous exactly equal primary edges. Never average.
        return try {
            val forward=solve(false);val opposite=solve(true)
            val loss=forward.sumOf { it.lossDb }
            if(abs(loss-opposite.sumOf { it.lossDb })>1e-8)Result(Status.AMBIGUOUS,edges.size)
            else Result(Status.OK,edges.size,forward,loss)
        } catch(e:Refusal) { Result(e.status,edges.size) }
    }
}
