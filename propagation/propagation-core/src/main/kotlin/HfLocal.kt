package ro.radioiot.propagation.core

import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import kotlin.math.*

/** Observed ordinary-wave vertical-incidence trace. Heights are VIRTUAL,
 * not hmF2 (true peak height). No ionospheric climatology is implied. */
data class IonoSample(val frequencyMHz:Double,val virtualHeightKm:Double)
data class IonoTrace(val source:String,val observedUtc:Instant,val samples:List<IonoSample>,val sha256:String)

object IonoTraceReader {
    private const val LIMIT=65536
    fun read(input:InputStream):IonoTrace {
        val buf=ByteArray(LIMIT+1);var size=0
        while(size<buf.size) {
            val n=input.read(buf,size,buf.size-size)
            if(n<0) break
            require(n>0);size+=n
        }
        require(size in 1..LIMIT)
        val lines=buf.decodeToString(0,size,throwOnInvalidSequence=true).replace("\r\n","\n")
            .removeSuffix("\n").split('\n')
        require(lines.size in 5..516 && lines[0]=="RPLIONO1" && lines[3]=="frequency_mhz,virtual_height_km")
        fun field(i:Int,prefix:String):String {
            require(lines[i].startsWith(prefix+"\t"))
            return lines[i].substring(prefix.length+1).also { require(it.isNotBlank() && it.length<=160 && it.none { c -> c.isISOControl() }) }
        }
        val source=field(1,"SOURCE")
        val timestamp=field(2,"UTC")
        require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z").matches(timestamp))
        val utc=Instant.parse(timestamp)
        require(utc.toString()==timestamp)
        val decimal=Regex("[0-9]+(?:\\.[0-9]+)?")
        val observations=lines.drop(4).map { line ->
            val columns=line.split(',')
            require(columns.size==2 && columns.all { decimal.matches(it) })
            IonoSample(columns[0].toDouble(),columns[1].toDouble())
        }
        HfLocal.validate(observations)
        val digest=MessageDigest.getInstance("SHA-256").apply { update(buf,0,size) }.digest()
            .joinToString("") { "%02x".format(it) }
        return IonoTrace(source,utc,observations,digest)
    }
}

/**
 * Local ray geometry, spherical Earth / concentric virtual reflection shell.
 * Secant-law transformation f_oblique = f_vertical / cos(i) per observed point.
 * Maximum of sampled points is an envelope, NOT a VOACAP/P.533 prediction.
 * The same vertical trace applies to each equal-length hop only by assumption.
 */
object HfLocal {
    private const val R=6371.0088 // km, mean Earth radius
    data class Ray(val hops:Int,val distanceKm:Double,val sample:IonoSample,val obliqueMHz:Double,
                   val elevationDeg:Double,val incidenceDeg:Double,val virtualPathKm:Double)
    data class Mode(val hops:Int,val eligibleSamples:Int,val maximum:Ray?)
    fun validate(samples:List<IonoSample>) {
        require(samples.size in 1..512 && samples.all {
            it.frequencyMHz in .1..30.0 && it.virtualHeightKm in 70.0..1000.0
        } && samples.zipWithNext().all { (a,b)->a.frequencyMHz<b.frequencyMHz })
    }
    fun ray(distanceKm:Double,hops:Int,sample:IonoSample,minimumElevationDeg:Double=0.0):Ray? {
        require(distanceKm in 1.0..PI*R && hops in 1..6)
        require(minimumElevationDeg in 0.0..89.9)
        validate(listOf(sample))
        val halfAngle=distanceKm/(2*R*hops)
        val shell=R+sample.virtualHeightKm
        val x=shell*sin(halfAngle)
        val y=shell*cos(halfAngle)-R
        if(y<0) return null // path intersects Earth before the virtual reflection
        val leg=hypot(x,y)
        val elevation=Math.toDegrees(atan2(y,x))
        if(elevation<minimumElevationDeg) return null
        // At the reflection point, the component of the ray along the local shell normal.
        val cosI=((shell-R*cos(halfAngle))/leg).coerceIn(0.0,1.0)
        require(cosI>0.0)
        return Ray(hops,distanceKm,sample,sample.frequencyMHz/cosI,elevation,
            Math.toDegrees(acos(cosI)),2*hops*leg)
    }
    fun modes(distanceKm:Double,samples:List<IonoSample>,maxHops:Int=6,minimumElevationDeg:Double=0.0):List<Mode> {
        require(maxHops in 1..6);validate(samples)
        require(distanceKm in 1.0..PI*R && minimumElevationDeg in 0.0..89.9)
        return (1..maxHops).map { hops ->
            val candidates=samples.mapNotNull { ray(distanceKm,hops,it,minimumElevationDeg) }
            Mode(hops,candidates.size,candidates.maxByOrNull { it.obliqueMHz })
        }
    }
}
