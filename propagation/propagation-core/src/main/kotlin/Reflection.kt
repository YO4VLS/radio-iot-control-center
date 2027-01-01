package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Local, single-bounce, flat vertical facade geometry. Not an ITM correction. */
object Reflection {
    const val MAX_PATH_M = 2000.0
    private const val MAX_VERTICES = 5000
    private const val MAX_CANDIDATES = 100
    private const val C = 299792458.0
    private const val EPS0 = 8.8541878128e-12
    enum class Polarization { TE, TM }
    enum class Obstruction { VOLUME, UNKNOWN_HEIGHT, NONE_REPORTED }
    data class XY(val x:Double,val y:Double) {
        operator fun plus(b:XY)=XY(x+b.x,y+b.y)
        operator fun minus(b:XY)=XY(x-b.x,y-b.y)
        operator fun times(t:Double)=XY(x*t,y*t)
        fun dot(b:XY)=x*b.x+y*b.y
        val length get()=hypot(x,y)
    }
    data class Wall(val a:XY,val b:XY,val baseM:Double,val topM:Double)
    data class Geometry(val bounce:XY,val bounceZ:Double,val firstM:Double,val secondM:Double,
                        val cosIncidence:Double,val edgeClearanceM:Double) {
        val pathM get()=firstM+secondM
        val incidenceDeg get()=Math.toDegrees(acos(cosIncidence.coerceIn(0.0,1.0)))
        fun fresnelRadius(hz:Long)=Radio.fresnel(hz,firstM,secondM)
        // Conservative footprint screen; not an exact solution for a finite plate.
        fun footprintFits(hz:Long)=edgeClearanceM>=fresnelRadius(hz)/cosIncidence
        fun farFieldScreen(hz:Long):Boolean {
            require(hz in 20000000L..2000000000L)
            // Conservative minimum leg length; true antenna far field also depends on aperture.
            return minOf(firstM,secondM)>=10*C/hz
        }
    }
    data class Candidate(val a:GeoPoint,val b:GeoPoint,val bounce:GeoPoint,val geometry:Geometry,
                         val obstruction:Obstruction)
    data class Scene(val candidates:List<Candidate>,val unknownBuildings:Int,val candidateCount:Int,
                     val directM:Double)

    /** Mirror TX in the infinite plane and intersect its image-to-RX line with the
     * finite wall. Both terminals must be on the same side. Distances are 3-D. */
    fun geometry(tx:XY,rx:XY,txZ:Double,rxZ:Double,wall:Wall):Geometry? {
        require(listOf(tx.x,tx.y,rx.x,rx.y,wall.a.x,wall.a.y,wall.b.x,wall.b.y).all { it.isFinite() && abs(it)<=100000.0 })
        require(txZ in -500.0..20000.0 && rxZ in -500.0..20000.0)
        require(wall.baseM in -500.0..20000.0 && wall.topM in -500.0..20000.0 && wall.topM>wall.baseM)
        val d=wall.b-wall.a
        val length=d.length
        if(length<.1) return null
        val unit=d*(1/length)
        val normal=XY(-unit.y,unit.x)
        val s=(tx-wall.a).dot(normal)
        val r=(rx-wall.a).dot(normal)
        if(abs(s)<.01 || abs(r)<.01 || (s>0)!=(r>0)) return null
        val image=tx-normal*(2*s)
        val fraction=abs(s)/(abs(s)+abs(r))
        val bounce=image+(rx-image)*fraction
        val along=(bounce-wall.a).dot(unit)
        val z=txZ+(rxZ-txZ)*fraction
        if(along<=0 || along>=length || z<=wall.baseM || z>=wall.topM) return null
        val g1=(tx-bounce).length; val g2=(rx-bounce).length
        // Both horizontal legs must be inside the DirectRay domain, with small
        // allowance for the local geographic projection.
        if(g1<10.1 || g2<10.1) return null
        val d1=hypot(g1,z-txZ); val d2=hypot(g2,rxZ-z)
        val cos=abs(s)/d1
        if(cos<.05 || d1+d2>MAX_PATH_M) return null
        return Geometry(bounce,z,d1,d2,cos.coerceAtMost(1.0),minOf(along,length-along,z-wall.baseM,wall.topM-z))
    }

    /** Power reflection fraction for a planar non-magnetic homogeneous half-space
     * in air: ITU-R P.2040-4, equations 37a/37b. No material presets or phase sum.
     * sigma in S/m and relative real permittivity supplied by the caller. */
    fun powerFraction(hz:Long,cosIncidence:Double,epsilonR:Double,sigma:Double,pol:Polarization):Double {
        require(hz in 20000000L..2000000000L && cosIncidence in .05..1.0)
        require(epsilonR in 1.0..100.0 && sigma in 0.0..100.0)
        val c=cosIncidence
        val imag=-sigma/(2*PI*hz*EPS0)
        val real=epsilonR-(1-c*c)
        val sr=sqrt((hypot(real,imag)+real)/2)
        val si=imag/(2*sr)
        val ar=if(pol==Polarization.TE) c else epsilonR*c
        val ai=if(pol==Polarization.TE) 0.0 else imag*c
        val numerator=(ar-sr).pow(2)+(ai-si).pow(2)
        val denominator=(ar+sr).pow(2)+(ai+si).pow(2)
        return (numerator/denominator).also { require(it.isFinite() && it>=0 && it<=1.0+1e-12) }.coerceAtMost(1.0)
    }
    fun lossDb(powerFraction:Double):Double? {
        require(powerFraction in 0.0..1.0)
        return if(powerFraction==0.0) null else -10*log10(powerFraction)
    }
    fun levelDbm(hz:Long,path:Geometry,eirpDbm:Double,netRxDbi:Double,lossDb:Double):Double {
        require(hz in 20000000L..2000000000L && path.footprintFits(hz) && path.farFieldScreen(hz))
        require(eirpDbm in -150.0..150.0 && netRxDbi in -100.0..100.0 && lossDb in 0.0..300.0)
        return eirpDbm+netRxDbi-Radio.fspl(hz,path.pathM)-lossDb
    }

    /** Candidates from explicit absolute building elevations in one common datum.
     * The caller confirms the datum. The outer ring walls are candidates; holes
     * participate in obstruction screening, but are not reflecting facades.
     * No inference of building base from a DSM; no wall if any height is missing. */
    fun scan(tx:GeoPoint,rx:GeoPoint,txZ:Double,rxZ:Double,items:List<Obstacle>):Scene {
        val distance=Radio.distance(tx,rx)
        require(distance in 20.0..MAX_PATH_M && abs(tx.latitudeDeg)<75 && abs(rx.latitudeDeg)<75)
        require(txZ in -500.0..20000.0 && rxZ in -500.0..20000.0)
        val scale=PI*Radio.radius/180
        val lonScale=scale*cos(Math.toRadians(tx.latitudeDeg))
        fun xy(p:GeoPoint)=XY(Math.IEEEremainder(p.longitudeDeg-tx.longitudeDeg,360.0)*lonScale,
            (p.latitudeDeg-tx.latitudeDeg)*scale)
        fun geo(p:XY)=GeoPoint(tx.latitudeDeg+p.y/scale,Math.IEEEremainder(tx.longitudeDeg+p.x/lonScale,360.0))
        data class Projected(val item:Obstacle,val rings:List<List<XY>>)
        val nearby=ArrayList<Projected>()
        var count=0
        for(item in items) {
            if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            if(!item.classified) continue
            val rings=item.rings.map { ring->ring.map(::xy) }
            val outer=rings.firstOrNull() ?: continue
            if(outer.isEmpty() || outer.minOf { it.x }>MAX_PATH_M || outer.maxOf { it.x } < -MAX_PATH_M ||
                outer.minOf { it.y }>MAX_PATH_M || outer.maxOf { it.y } < -MAX_PATH_M) continue
            count+=rings.sumOf { it.size }
            require(count<=MAX_VERTICES) { "SCENE_LIMIT" }
            nearby.add(Projected(item,rings))
        }
        var unknown=0
        val options=ArrayList<Triple<GeoPoint,GeoPoint,Geometry>>()
        val origin=XY(0.0,0.0)
        for(entry in nearby) {
            if(entry.item.forest) continue
            val base=entry.item.base; val top=entry.item.top
            if(base==null || top==null || top<=base || base !in -500.0..20000.0 || top !in -500.0..20000.0) { unknown++;continue }
            val ring=entry.rings.first()
            val points=entry.item.rings.first()
            for(i in 1 until ring.size) {
                val a=ring[i-1]; val b=ring[i]
                // Remote or globe-wrapped edges are outside the local wall model.
                if(listOf(a.x,a.y,b.x,b.y).any { abs(it)>100000 }) continue
                val g=geometry(origin,xy(rx),txZ,rxZ,Wall(a,b,base,top)) ?: continue
                options.add(Triple(points[i-1],points[i],g))
            }
        }
        val candidates=options.distinctBy { it.third }.sortedBy { it.third.pathM }
        val selected=nearby.map { it.item }
        val checked=candidates.take(MAX_CANDIDATES).map { (a,b,g)->
            if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            val p=geo(g.bounce)
            val h1=DirectRay.trace(tx,p,txZ,g.bounceZ,selected)
            val h2=DirectRay.trace(p,rx,g.bounceZ,rxZ,selected)
            val obstruction=when {
                // A tiny overlap at the reflecting boundary is possible because the
                // screen uses a different local projection. Never count that as a volume.
                h1.intersectM>.1 || h2.intersectM>.1 -> Obstruction.VOLUME
                h1.unknownM>.1 || h2.unknownM>.1 -> Obstruction.UNKNOWN_HEIGHT
                else -> Obstruction.NONE_REPORTED
            }
            Candidate(a,b,p,g,obstruction)
        }
        return Scene(checked,unknown,candidates.size,hypot(xy(rx).length,rxZ-txZ))
    }
}
