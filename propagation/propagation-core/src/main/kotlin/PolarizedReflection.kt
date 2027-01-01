package ro.radioiot.propagation.core

import kotlin.math.*

/** Complex electric-field transfer at specular homogeneous dielectric half-spaces.
 * Coordinate axes east, north, up. Time convention exp(+j omega t).
 * No spreading, propagation phase, antenna directional pattern or roughness here. */
object PolarizedReflection {
    private const val EPS0=8.8541878128e-12
    data class Complex(val re:Double,val im:Double) {
        init { require(re.isFinite() && im.isFinite()) }
        operator fun plus(b:Complex)=Complex(re+b.re,im+b.im)
        operator fun minus(b:Complex)=Complex(re-b.re,im-b.im)
        operator fun times(b:Complex)=Complex(re*b.re-im*b.im,re*b.im+im*b.re)
        operator fun times(b:Double)=Complex(re*b,im*b)
        operator fun div(b:Complex):Complex {
            val den=b.power;require(den>0 && den.isFinite())
            return Complex((re*b.re+im*b.im)/den,(im*b.re-re*b.im)/den)
        }
        val power get()=re*re+im*im
        val magnitude get()=hypot(re,im)
        val phaseDeg get()=if(power>0) Math.toDegrees(atan2(im,re)) else null
        companion object { val ZERO=Complex(0.0,0.0) }
    }
    data class Vec3(val x:Double,val y:Double,val z:Double) {
        init{require(x.isFinite() && y.isFinite() && z.isFinite())}
        operator fun plus(b:Vec3)=Vec3(x+b.x,y+b.y,z+b.z)
        operator fun minus(b:Vec3)=Vec3(x-b.x,y-b.y,z-b.z)
        operator fun times(t:Double)=Vec3(x*t,y*t,z*t)
        fun dot(b:Vec3)=x*b.x+y*b.y+z*b.z
        fun cross(b:Vec3)=Vec3(y*b.z-z*b.y,z*b.x-x*b.z,x*b.y-y*b.x)
        val norm get()=sqrt(dot(this))
        fun unit():Vec3 {val length=norm;require(length.isFinite() && length>1e-12);return this*(1/length)}
    }
    data class Axis(val azimuthDeg:Double,val elevationDeg:Double) {
        init { require(azimuthDeg in 0.0..360.0 && elevationDeg in -90.0..90.0) }
        fun vector():Vec3 {
            val az=Math.toRadians(azimuthDeg);val el=Math.toRadians(elevationDeg)
            return Vec3(sin(az)*cos(el),cos(az)*cos(el),sin(el))
        }
    }
    data class Material(val epsilonR:Double,val sigma:Double) {
        init{require(epsilonR in 1.0..100.0 && sigma in 0.0..100.0)}
    }
    data class Coefficients(val te:Complex,val tm:Complex)
    data class Field(val x:Complex,val y:Complex,val z:Complex) {
        operator fun plus(b:Field)=Field(x+b.x,y+b.y,z+b.z)
        fun dot(b:Vec3)=x*b.x+y*b.y+z*b.z
        val power get()=x.power+y.power+z.power
        companion object {fun along(v:Vec3,a:Complex)=Field(a*v.x,a*v.y,a*v.z)}
    }
    data class Result(val transfer:Complex,val outgoingPower:Double,val incidenceDeg:List<Double>) {
        val receivedFraction get()=transfer.power
        val lossDb get()=if(receivedFraction>1e-24) -10*log10(receivedFraction.coerceAtMost(1.0)) else null
        val polarizationEfficiency get()=if(outgoingPower>1e-24)(receivedFraction/outgoingPower).coerceIn(0.0,1.0)else null
    }
    /** P.2040-4 equations 37a/37b. p vectors use s cross k in each leg. */
    fun coefficients(hz:Long,cosIncidence:Double,material:Material):Coefficients {
        require(hz in 20000000L..2000000000L && cosIncidence in .05..1.0)
        val eps=Complex(material.epsilonR,-material.sigma/(2*PI*hz*EPS0))
        val rootReal=eps.re-(1-cosIncidence*cosIncidence)
        val rootImag=eps.im
        val a=sqrt((hypot(rootReal,rootImag)+rootReal)/2)
        val root=Complex(a,rootImag/(2*a))
        val ct=Complex(cosIncidence,0.0);val pt=eps*cosIncidence
        val te=(ct-root)/(ct+root);val tm=(pt-root)/(pt+root)
        require(te.power<=1.0+1e-10 && tm.power<=1.0+1e-10)
        return Coefficients(te,tm)
    }
    /** Direction-dependent projection is normalized: supplied directional gains
     * account for antenna patterns separately. An axis parallel to a ray is
     * degenerate and returns null rather than inventing polarization/gain. */
    private fun transverse(axis:Vec3,k:Vec3):Vec3? {
        val p=axis-k*axis.dot(k)
        return if(p.norm<1e-8)null else p.unit()
    }
    /** N reflection interactions, N+1 propagation directions. Normals are
     * derived from specular direction changes; the caller owns wall geometry.
     * With no reflection, a single direction may describe a direct ray. */
    fun transfer(hz:Long,directions:List<Vec3>,materials:List<Material>,txAxis:Axis,rxAxis:Axis):Result? {
        require(hz in 20000000L..2000000000L && materials.size in 0..6 && directions.size==materials.size+1)
        val k=directions.map{it.unit()}
        val tx=transverse(txAxis.vector(),k.first())?:return null
        val rx=transverse(rxAxis.vector(),k.last())?:return null
        var field=Field.along(tx,Complex(1.0,0.0))
        val angles=ArrayList<Double>()
        for(i in materials.indices) {
            val ki=k[i];val kr=k[i+1]
            val difference=kr-ki
            if(difference.norm<.1-1e-10)return null
            val n=difference.unit()
            val cosine=(-ki.dot(n)).coerceAtMost(1.0)
            if(cosine<.05-1e-10 || (ki+n*(2*cosine)-kr).norm>1e-8)return null
            val c=cosine.coerceIn(.05,1.0)
            angles.add(Math.toDegrees(acos(c)))
            val normalCross=ki.cross(n)
            // At normal incidence the s basis is arbitrary, choose an axis away
            // from the ray. rTM=-rTE and p_out=-p_in, so the physical result is invariant.
            val s=if(normalCross.norm>1e-9)normalCross.unit()
                else requireNotNull(transverse(if(abs(ki.z)<.9)Vec3(0.0,0.0,1.0)else Vec3(1.0,0.0,0.0),ki))
            val pi=s.cross(ki).unit();val pr=s.cross(kr).unit()
            val f=coefficients(hz,c,materials[i])
            val before=field.power
            field=Field.along(s,field.dot(s)*f.te)+Field.along(pr,field.dot(pi)*f.tm)
            require(field.power<=before+1e-10 && field.dot(kr).magnitude<1e-8)
        }
        val a=field.dot(rx)
        require(a.power<=field.power+1e-10 && field.power<=1.0+1e-10)
        return Result(a,field.power,angles)
    }
}
