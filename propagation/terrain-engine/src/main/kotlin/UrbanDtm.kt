package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.*

/** A small, user-provided WGS84 DTM crop; never substitutes the ITM Region.
 * The file includes source/vertical datum/attribution and a SHA-256 integrity
 * trailer. Heights are metres, north-first pixel centres, big endian Float32. */
class UrbanDtm private constructor(val cols:Int,val rows:Int,val west:Double,val south:Double,
                                  val east:Double,val north:Double,val nativeCellM:Double,
                                  val datum:String,val source:String,val licence:String,
                                  val sourceSha:String,val converter:String,val sha:String,
                                  private val data:ByteBuffer):TerrainProvider {
    val dx get()=(east-west)/cols
    val dy get()=(north-south)/rows
    val spacingM get()=minOf(Radio.radius*Math.toRadians(dy),
        Radio.radius*Math.toRadians(dx)*cos(Math.toRadians(maxOf(abs(south),abs(north)))))
    val description get()="DTM local • $cols × $rows • pas min. %.1f m • sursă %.1f m".format(java.util.Locale.ROOT,spacingM,nativeCellM)
    /** The interpolable footprint is bounded by the outer pixel centres, not the raster edges. */
    fun containsSample(point:GeoPoint):Boolean {
        val x=(point.longitudeDeg-west)/dx-.5
        val y=(north-point.latitudeDeg)/dy-.5
        return x.isFinite() && y.isFinite() && x>=-1e-8 && y>=-1e-8 && x<=cols-1+1e-8 && y<=rows-1+1e-8
    }
    override fun elevation(point:GeoPoint):ElevationSample {
        fun sample(z:Double?)=ElevationSample(z,datum,"DTM:$sha")
        val x=(point.longitudeDeg-west)/dx-.5
        val y=(north-point.latitudeDeg)/dy-.5
        if(!containsSample(point)) return sample(null)
        val u=x.coerceIn(0.0,cols-1.0);val v=y.coerceIn(0.0,rows-1.0)
        val i=min(cols-2,u.toInt());val j=min(rows-2,v.toInt())
        var z=0.0
        for(r in j..j+1) for(c in i..i+1) {
            val w=(1-abs(u-c))*(1-abs(v-r))
            if(w<=1e-8) continue
            val h=data.getFloat(4*(r*cols+c)).toDouble()
            if(h==NO_DATA.toDouble()) return sample(null)
            z+=w*h
        }
        // Normalize tiny weights dropped at exact pixel-centre boundaries.
        val wsum=(j..j+1).sumOf { r -> (i..i+1).sumOf { c ->
            ((1-abs(u-c))*(1-abs(v-r))).takeIf { it>1e-8 } ?: 0.0 } }
        return sample(z/wsum)
    }

    /** Terrain-only centre-line screen. No-data never becomes clearance. */
    data class Screen(val minimumM:Double?,val samples:Int,val missing:Int,val sources:Set<String> = emptySet())
    fun screen(a:GeoPoint,b:GeoPoint,za:Double,zb:Double):Screen = screenUrbanTerrain(this,spacingM,a,b,za,zb)

    companion object {
        const val MAX_BYTES=2048*2048*4+16384
        const val NO_DATA=-999999f
        private val MAGIC="RPLDTM1\n".toByteArray(Charsets.US_ASCII)
        private fun digest(bytes:ByteArray,count:Int)=MessageDigest.getInstance("SHA-256").apply { update(bytes,0,count) }.digest()
        fun read(input:InputStream):UrbanDtm {
            val out=ByteArrayOutputStream()
            val chunk=ByteArray(65536)
            while(true) {
                if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                val n=input.read(chunk)
                if(n<0) break
                require(n>0 && out.size()+n<=MAX_BYTES)
                out.write(chunk,0,n)
            }
            return parse(out.toByteArray())
        }
        private fun parse(bytes:ByteArray):UrbanDtm {
            require(bytes.size in 128..MAX_BYTES)
            val limit=bytes.size-32
            val hash=digest(bytes,limit)
            require(MessageDigest.isEqual(hash,bytes.copyOfRange(limit,bytes.size))) { "DTM_SHA" }
            val stream=ByteArrayInputStream(bytes,0,limit)
            val input=DataInputStream(stream)
            require(ByteArray(MAGIC.size).also(input::readFully).contentEquals(MAGIC))
            val cols=input.readInt();val rows=input.readInt()
            require(cols in 2..2048 && rows in 2..2048)
            val west=input.readDouble();val south=input.readDouble();val east=input.readDouble();val north=input.readDouble()
            val native=input.readDouble()
            require(west in -180.0..180.0 && east in -180.0..180.0 && west<east &&
                south in -75.0..75.0 && north in -75.0..75.0 && south<north && native in .25..100.0)
            val ew=Radio.distance(GeoPoint((north+south)/2,west),GeoPoint((north+south)/2,east))
            val ns=Radio.distance(GeoPoint(south,west),GeoPoint(north,west))
            require(east-west<1 && north-south<1 && ew<=20000.0 && ns<=20000.0 && ew/cols>=native*.97 && ns/rows>=native*.97)
            fun string(max:Int):String {
                val n=input.readUnsignedShort()
                require(n in 1..max)
                return ByteArray(n).also(input::readFully).decodeToString(throwOnInvalidSequence=true).also {
                    require(it.isNotBlank() && it.none { c -> c.isISOControl() })
                }
            }
            val datum=string(128);val source=string(512);val licence=string(512)
            val sourceSha=string(64);require(Regex("[0-9a-f]{64}").matches(sourceSha))
            val converter=string(256)
            require(stream.available()==4*rows*cols)
            val data=ByteBuffer.wrap(bytes,limit-stream.available(),stream.available()).slice().asReadOnlyBuffer()
            var valid=0
            for(i in 0 until rows*cols) {
                val z=data.getFloat(4*i)
                require(z==NO_DATA || z in -500f..9000f)
                if(z!=NO_DATA) valid++
            }
            require(valid>0)
            return UrbanDtm(cols,rows,west,south,east,north,native,datum,source,licence,sourceSha,converter,
                hash.joinToString("") { "%02x".format(it) },data)
        }
    }
}

/** Terrain-only centre-line screen, shared by a crop and a datum-locked mosaic. */
internal fun screenUrbanTerrain(provider:TerrainProvider,spacingM:Double,a:GeoPoint,b:GeoPoint,za:Double,zb:Double):UrbanDtm.Screen {
    val d=Radio.distance(a,b)
    require(d in 10.0..2000.0 && za in -500.0..20000.0 && zb in -500.0..20000.0 && spacingM>0)
    val n=ceil(d/(spacingM*.5).coerceAtLeast(.25)).toInt().coerceIn(2,10000)
    val values=profile(provider,a,b,n,CancelToken { Thread.currentThread().isInterrupted })
    var min=Double.POSITIVE_INFINITY;var missing=0
    val sources=linkedSetOf<String>()
    for(i in 0..n) {
        val sample=values[i];val h=sample.elevationM
        if(h==null) { missing++;continue }
        sources+=sample.source
        val t=i.toDouble()/n
        val bend=if(i==0 || i==n) 0.0 else Radio.bulge(d*t,d*(1-t))
        min=minOf(min,za+(zb-za)*t-bend-h)
    }
    return UrbanDtm.Screen(if(missing>0) null else min,n+1,missing,sources)
}
