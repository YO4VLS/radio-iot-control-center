package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import kotlin.math.*

interface Relief : TerrainProvider {
    val name: String
    val side: Int
}

class Hgt private constructor(val south: Int, val west: Int, override val side: Int,
                              private val data: ByteBuffer, override val name: String) : Relief {
    companion object {
        internal fun bounds(name: String): Pair<Int,Int> {
            val match = requireNotNull(Regex("([NS])([0-9]{2})([EW])([0-9]{3})[.]HGT").matchEntire(name.uppercase()))
            val (ns,lat,ew,lon) = match.destructured
            val south = lat.toInt() * if (ns=="N") 1 else -1
            val west = lon.toInt() * if (ew=="E") 1 else -1
            require(south in -90..89 && west in -180..179)
            require(!(south==0 && ns=="S") && !(west==0 && ew=="W"))
            return south to west
        }
        internal fun mapped(name: String, file: java.io.File): Hgt {
            val (south,west) = bounds(name)
            return file.inputStream().channel.use { channel ->
                val side = listOf(1201,3601).single { channel.size()==it*it*2L }
                Hgt(south,west,side,channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY,0,channel.size()),name)
            }
        }
        fun read(name: String, input: InputStream): Hgt {
            val (south,west) = bounds(name)
            val stream = DataInputStream(input)
            val small = ByteArray(1201*1201*2)
            stream.readFully(small)
            val next = stream.read()
            if (next == -1) return Hgt(south,west,1201,ByteBuffer.wrap(small),name)
            val large = small.copyOf(3601*3601*2)
            large[small.size] = next.toByte()
            stream.readFully(large,small.size+1,large.size-small.size-1)
            require(stream.read() == -1)
            return Hgt(south,west,3601,ByteBuffer.wrap(large),name)
        }
    }

    override fun elevation(point: GeoPoint) = elevation(point,false,false,false)

    /** The last column and row belong to the next tile. Where that one is open sea, their void samples are at sea level. */
    internal fun elevation(point: GeoPoint, eastSea: Boolean, southSea: Boolean, cornerSea: Boolean): ElevationSample {
        val x = Math.IEEEremainder(point.longitudeDeg-west,360.0)*(side-1)
        val y = (south+1-point.latitudeDeg)*(side-1)
        fun sample(m: Double?) = ElevationSample(m,"unknown",name)
        if (x !in 0.0..side-1.0 || y !in 0.0..side-1.0) return sample(null)
        val i = min(side-2,x.toInt())
        val j = min(side-2,y.toInt())
        var sum = 0.0
        for (row in j..j+1) for (col in i..i+1) {
            val weight = (1-abs(x-col))*(1-abs(y-row))
            if (weight <= 0) continue
            val h = data.getShort(2*(row*side+col)).toInt()
            if (h == -32768) {
                val east = col==side-1
                val south = row==side-1
                if (east && eastSea || south && southSea || east && south && cornerSea) continue
                return sample(null)
            }
            sum += weight*h
        }
        return sample(sum)
    }
}

fun profile(provider: TerrainProvider, a: GeoPoint, b: GeoPoint, intervals: Int,
            cancel: CancelToken): List<ElevationSample> {
    require(intervals in 1..10000)
    val result = ArrayList<ElevationSample>(intervals+1)
    visitProfile(provider,a,b,intervals,cancel) { _,sample -> result.add(sample) }
    return result
}

// ITM raster path. A void invalidates the entire line, so stop on the first missing sample.
fun profileHeights(provider: TerrainProvider, a: GeoPoint, b: GeoPoint, intervals: Int,
                   cancel: CancelToken): DoubleArray? {
    require(intervals in 1..10000)
    val heights = DoubleArray(intervals+1)
    visitProfile(provider,a,b,intervals,cancel) { i,sample ->
        heights[i] = sample.elevationM ?: return null
    }
    return heights
}

private inline fun visitProfile(provider: TerrainProvider, a: GeoPoint, b: GeoPoint, intervals: Int,
                                cancel: CancelToken, visit: (Int,ElevationSample)->Unit) {
    val angle = Radio.distance(a,b)/Radio.radius
    require(angle > 0 && angle < PI-1e-8)
    val start = xyz(a)
    val end = xyz(b)
    for (i in 0..intervals) {
        if (cancel.cancelled()) throw java.util.concurrent.CancellationException()
        val p = when (i) {
            0 -> a
            intervals -> b
            else -> {
                val t = angle*i/intervals
                val u = sin(angle-t)
                val v = sin(t)
                val x = start[0]*u+end[0]*v
                val y = start[1]*u+end[1]*v
                val z = start[2]*u+end[2]*v
                GeoPoint(Math.toDegrees(atan2(z,hypot(x,y))),Math.toDegrees(atan2(y,x)))
            }
        }
        visit(i,provider.elevation(p))
    }
}

private fun xyz(p: GeoPoint): DoubleArray {
    val lat = Math.toRadians(p.latitudeDeg)
    val lon = Math.toRadians(p.longitudeDeg)
    return doubleArrayOf(cos(lat)*cos(lon),cos(lat)*sin(lon),sin(lat))
}
