package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Exactly two specular reflections on finite, vertical, planar facades.
 * Geometry is in a single local tangent approximation; no ITM adjustment. */
object DoubleReflection {
    private const val C=299792458.0
    private const val MAX_VERTICES=5000
    private const val MAX_WALLS=256
    private const val MAX_CHECKED=100
    data class Hit(val point:Reflection.XY,val z:Double,val cosIncidence:Double,val clearanceM:Double) {
        val incidenceDeg get()=Math.toDegrees(acos(cosIncidence))
    }
    data class Geometry(val first:Hit,val second:Hit,val legsM:List<Double>,val sharedPolarizationPlane:Boolean,
                        val directions:List<PolarizedReflection.Vec3> = emptyList()) {
        val pathM get()=legsM.sum()
        fun footprintFits(hz:Long):Boolean {
            require(hz in 20000000L..2000000000L)
            val a=Radio.fresnel(hz,legsM[0],legsM[1]+legsM[2])
            val b=Radio.fresnel(hz,legsM[0]+legsM[1],legsM[2])
            return first.clearanceM>=a/first.cosIncidence && second.clearanceM>=b/second.cosIncidence
        }
        fun farFieldScreen(hz:Long):Boolean {
            require(hz in 20000000L..2000000000L)
            return legsM.all { it>=10*C/hz }
        }
        fun vectorTransfer(hz:Long,first:Material,second:Material,txAxis:PolarizedReflection.Axis,rxAxis:PolarizedReflection.Axis):PolarizedReflection.Result? {
            if(directions.size!=3)return null
            return PolarizedReflection.transfer(hz,directions,listOf(PolarizedReflection.Material(first.epsilonR,first.sigma),
                PolarizedReflection.Material(second.epsilonR,second.sigma)),txAxis,rxAxis)
        }
        fun materialLossDb(hz:Long,first:Material,second:Material,pol:Reflection.Polarization):Double? {
            if(!sharedPolarizationPlane)return null
            val l1=Reflection.lossDb(Reflection.powerFraction(hz,this.first.cosIncidence,first.epsilonR,first.sigma,pol))?:return null
            val l2=Reflection.lossDb(Reflection.powerFraction(hz,this.second.cosIncidence,second.epsilonR,second.sigma,pol))?:return null
            return l1+l2
        }
    }
    data class Material(val epsilonR:Double,val sigma:Double) {
        init { require(epsilonR in 1.0..100.0 && sigma in 0.0..100.0) }
    }
    data class Facade(val a:GeoPoint,val b:GeoPoint)
    data class Candidate(val facade1:Facade,val facade2:Facade,val bounce1:GeoPoint,val bounce2:GeoPoint,
                         val geometry:Geometry,val legs:List<Reflection.Obstruction>) {
        val obstruction get()=when {
            Reflection.Obstruction.VOLUME in legs -> Reflection.Obstruction.VOLUME
            Reflection.Obstruction.UNKNOWN_HEIGHT in legs -> Reflection.Obstruction.UNKNOWN_HEIGHT
            else -> Reflection.Obstruction.NONE_REPORTED
        }
    }
    data class Scene(val candidates:List<Candidate>,val candidateCount:Int,val wallCount:Int,val unknownBuildings:Int,val directM:Double)
    private data class Plane(val wall:Reflection.Wall,val u:Reflection.XY,val n:Reflection.XY,val len:Double) {
        fun signed(p:Reflection.XY)=(p-wall.a).dot(n)
        fun image(p:Reflection.XY)=p-n*(2*signed(p))
        fun sameSide(a:Reflection.XY,b:Reflection.XY):Boolean {
            val x=signed(a);val y=signed(b)
            return abs(x)>=.01 && abs(y)>=.01 && (x>0)==(y>0)
        }
        fun intersection(a:Reflection.XY,b:Reflection.XY):Double? {
            val x=signed(a);val y=signed(b)
            if(abs(x-y)<1e-9)return null
            return (x/(x-y)).takeIf { it>0 && it<1 }
        }
        fun hit(p:Reflection.XY,z:Double,cos:Double):Hit? {
            val along=(p-wall.a).dot(u)
            if(along<=0 || along>=len || z<=wall.baseM || z>=wall.topM || cos<.05 || cos>1.0+1e-9)return null
            return Hit(p,z,cos.coerceAtMost(1.0),minOf(along,len-along,z-wall.baseM,wall.topM-z))
        }
    }
    private fun plane(w:Reflection.Wall):Plane? {
        require(listOf(w.a.x,w.a.y,w.b.x,w.b.y).all { it.isFinite() && abs(it)<=100000.0 })
        require(w.baseM in -500.0..20000.0 && w.topM in -500.0..20000.0 && w.topM>w.baseM)
        val d=w.b-w.a
        if(d.length<.1)return null
        val u=d*(1/d.length)
        return Plane(w,u,Reflection.XY(-u.y,u.x),d.length)
    }
    fun geometry(tx:Reflection.XY,rx:Reflection.XY,txZ:Double,rxZ:Double,first:Reflection.Wall,second:Reflection.Wall,maxPathM:Double=2000.0):Geometry? {
        require(listOf(tx.x,tx.y,rx.x,rx.y).all { it.isFinite() && abs(it)<=100000.0 })
        require(txZ in -500.0..20000.0 && rxZ in -500.0..20000.0 && maxPathM in 50.0..2000.0)
        return geometry(tx,rx,txZ,rxZ,plane(first)?:return null,plane(second)?:return null,maxPathM)
    }
    private fun geometry(tx:Reflection.XY,rx:Reflection.XY,txZ:Double,rxZ:Double,a:Plane,b:Plane,maxPathM:Double):Geometry? {
        val i1=a.image(tx);val i2=b.image(i1)
        val t2=b.intersection(i2,rx)?:return null
        val p2=i2+(rx-i2)*t2
        val z2=txZ+(rxZ-txZ)*t2
        val t1=a.intersection(i1,p2)?:return null
        val p1=i1+(p2-i1)*t1
        val z1=txZ+(z2-txZ)*t1
        if(!a.sameSide(tx,p2) || !b.sameSide(p1,rx))return null
        val g1=(tx-p1).length;val g2=(p1-p2).length;val g3=(p2-rx).length
        if(minOf(g1,g2,g3)<10.1)return null
        val d1=hypot(g1,z1-txZ);val d2=hypot(g2,z2-z1);val d3=hypot(g3,rxZ-z2)
        val length=d1+d2+d3
        val unfolded=hypot((rx-i2).length,rxZ-txZ)
        if(length>maxPathM || abs(length-unfolded)>1e-7*length)return null
        val c1=abs(a.signed(tx))/d1;val c2=abs(b.signed(p1))/d2
        val h1=a.hit(p1,z1,c1)?:return null
        val h2=b.hit(p2,z2,c2)?:return null
        // Both reflection laws independently checked in the physical geometry.
        if(abs(c1-abs(a.signed(p2))/d2)>1e-8 || abs(c2-abs(b.signed(rx))/d3)>1e-8)return null
        val shared=abs(txZ-rxZ)<1e-8 || abs(abs(a.n.dot(b.n))-1.0)<1e-10
        val directions=listOf(PolarizedReflection.Vec3(p1.x-tx.x,p1.y-tx.y,z1-txZ).unit(),
            PolarizedReflection.Vec3(p2.x-p1.x,p2.y-p1.y,z2-z1).unit(),
            PolarizedReflection.Vec3(rx.x-p2.x,rx.y-p2.y,rxZ-z2).unit())
        return Geometry(h1,h2,listOf(d1,d2,d3),shared,directions)
    }
    fun levelDbm(hz:Long,g:Geometry,eirpDbm:Double,netRxDbi:Double,lossDb:Double):Double {
        require(hz in 20000000L..2000000000L && g.footprintFits(hz) && g.farFieldScreen(hz))
        require(eirpDbm in -150.0..150.0 && netRxDbi in -100.0..100.0 && lossDb in 0.0..600.0)
        return eirpDbm+netRxDbi-Radio.fspl(hz,g.pathM)-lossDb
    }
    private fun active(){if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()}
    fun scan(tx:GeoPoint,rx:GeoPoint,txZ:Double,rxZ:Double,items:List<Obstacle>,maxPathM:Double=2000.0):Scene {
        require(maxPathM in 50.0..2000.0 && Radio.distance(tx,rx) in 20.0..maxPathM && abs(tx.latitudeDeg)<75 && abs(rx.latitudeDeg)<75)
        require(txZ in -500.0..20000.0 && rxZ in -500.0..20000.0)
        val scale=PI*Radio.radius/180
        val lonScale=scale*cos(Math.toRadians(tx.latitudeDeg))
        fun xy(p:GeoPoint)=Reflection.XY(Math.IEEEremainder(p.longitudeDeg-tx.longitudeDeg,360.0)*lonScale,(p.latitudeDeg-tx.latitudeDeg)*scale)
        fun geo(p:Reflection.XY)=GeoPoint(tx.latitudeDeg+p.y/scale,Math.IEEEremainder(tx.longitudeDeg+p.x/lonScale,360.0))
        val t=Reflection.XY(0.0,0.0);val r=xy(rx)
        data class CandidateWall(val facade:Facade,val plane:Plane)
        val walls=ArrayList<CandidateWall>();val nearby=ArrayList<Obstacle>()
        var unknown=0;var vertices=0
        fun valid(i:Obstacle)=i.base!=null && i.top!=null && i.base in -500.0..20000.0 &&
            i.top in -500.0..20000.0 && i.top>i.base
        fun distance(p:Reflection.XY,a:Reflection.XY,b:Reflection.XY):Double {
            val d=b-a
            val u=(p-a).dot(d)/(d.dot(d))
            return (p-(a+d*u.coerceIn(0.0,1.0))).length
        }
        for(item in items) {
            active()
            if(!item.classified)continue
            val ring=item.rings.firstOrNull()?:continue
            val projected=ring.map(::xy)
            if(projected.isEmpty() || projected.minOf{it.x}>maxPathM || projected.maxOf{it.x} < -maxPathM ||
                projected.minOf{it.y}>maxPathM || projected.maxOf{it.y} < -maxPathM)continue
            vertices+=item.rings.sumOf { it.size }
            require(vertices<=MAX_VERTICES){"SCENE_LIMIT"}
            val known=valid(item)
            nearby.add(if(known)item else item.copy(base=null,top=null))
            if(item.forest)continue
            if(!known){unknown++;continue}
            for(i in 1 until ring.size) {
                val a=projected[i-1];val b=projected[i]
                if(listOf(a.x,a.y,b.x,b.y).any{abs(it)>100000} || (b-a).length<.1)continue
                if(distance(t,a,b)+distance(r,a,b)>maxPathM)continue
                val p=plane(Reflection.Wall(a,b,requireNotNull(item.base),requireNotNull(item.top)))?:continue
                walls.add(CandidateWall(Facade(ring[i-1],ring[i]),p))
                require(walls.size<=MAX_WALLS){"WALL_LIMIT"}
            }
        }
        data class Option(val a:CandidateWall,val b:CandidateWall,val g:Geometry)
        val options=ArrayList<Option>()
        for(a in walls) {
            active()
            for(b in walls) {
                if(a===b)continue
                val g=geometry(t,r,txZ,rxZ,a.plane,b.plane,maxPathM)?:continue
                options.add(Option(a,b,g))
            }
        }
        val ordered=options.distinctBy{it.g}.sortedBy{it.g.pathM}
        val checked=ordered.take(MAX_CHECKED).map { (a,b,g)->
            active()
            val p1=geo(g.first.point);val p2=geo(g.second.point)
            val points=listOf(tx,p1,p2,rx)
            val zs=listOf(txZ,g.first.z,g.second.z,rxZ)
            val legs=(0..2).map { i ->
                val trace=DirectRay.trace(points[i],points[i+1],zs[i],zs[i+1],nearby)
                when {
                    trace.intersectM>.1 -> Reflection.Obstruction.VOLUME
                    trace.unknownM>.1 -> Reflection.Obstruction.UNKNOWN_HEIGHT
                    else -> Reflection.Obstruction.NONE_REPORTED
                }
            }
            Candidate(a.facade,b.facade,p1,p2,g,legs)
        }
        return Scene(checked,ordered.size,walls.size,unknown,hypot(r.length,rxZ-txZ))
    }
}
