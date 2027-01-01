package ro.radioiot.propagation.terrain

import kotlin.math.*
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

// Local azimuthal equidistant grid. Row zero faces geographic north.
class Grid(val origin: GeoPoint, val radiusM: Int, val stepM: Int) {
    companion object { const val MAX_RADIUS_M = 150000 }
    init {
        Radio.distance(origin,origin)
        require(abs(origin.latitudeDeg)<90 && radiusM in 1500..MAX_RADIUS_M &&
            stepM in 100..radiusM && radiusM/stepM <= 100)
    }
    val half = radiusM/stepM
    val side = 2*half+1
    fun range(i: Int) = hypot((i%side-half).toDouble(),(half-i/side).toDouble())*stepM
    fun point(i: Int): GeoPoint {
        require(i in 0 until side*side)
        return offset((i%side-half).toDouble(),(half-i/side).toDouble())
    }
    fun unproject(x: Double,y: Double): GeoPoint {
        require(x in 0.0..1.0 && y in 0.0..1.0)
        return offset((x-.5)*side,(.5-y)*side)
    }
    private fun offset(east: Double,north: Double): GeoPoint {
        val theta = atan2(east,north)
        val d = hypot(east,north)*stepM/Radio.radius
        val a = Math.toRadians(origin.latitudeDeg)
        val b = asin((sin(a)*cos(d)+cos(a)*sin(d)*cos(theta)).coerceIn(-1.0,1.0))
        val delta = atan2(sin(theta)*sin(d)*cos(a),cos(d)-sin(a)*sin(b))
        return GeoPoint(Math.toDegrees(b),Math.IEEEremainder(origin.longitudeDeg+Math.toDegrees(delta),360.0))
    }
    /** With several workers [evaluate] runs concurrently, once per cell; progress and failures stay on the calling thread. */
    fun visit(cancel: CancelToken, progress: (Int,Int)->Unit, workers: Int = 1, evaluate: (Int,GeoPoint)->Unit) {
        require(workers in 1..16)
        val total = (0 until side*side).count { range(it)>1000 && range(it)<=radiusM }
        if (workers>1) { visitParallel(cancel,progress,workers,total,evaluate); return }
        var done = 0
        progress(0,total)
        for (i in 0 until side*side) {
            if (cancel.cancelled()) throw CancellationException()
            if (range(i)<=1000 || range(i)>radiusM) continue
            evaluate(i,point(i))
            done++
            if (done%64==0 || done==total) progress(done,total)
        }
    }
    private fun visitParallel(cancel: CancelToken, progress: (Int,Int)->Unit, workers: Int, total: Int, evaluate: (Int,GeoPoint)->Unit) {
        val pool = Executors.newFixedThreadPool(workers)
        val rows = AtomicInteger()
        val done = AtomicInteger()
        try {
            progress(0,total)
            val jobs = (1..workers).map { pool.submit {
                while (true) {
                    val row = rows.getAndIncrement()
                    if (row>=side) break
                    for (i in row*side until (row+1)*side) {
                        if (Thread.currentThread().isInterrupted) throw CancellationException()
                        if (range(i)<=1000 || range(i)>radiusM) continue
                        evaluate(i,point(i))
                        done.incrementAndGet()
                    }
                }
            } }
            for (job in jobs) while (true) {
                if (cancel.cancelled()) throw CancellationException()
                try { job.get(100,TimeUnit.MILLISECONDS); break }
                catch (_: TimeoutException) { progress(done.get(),total) }
                catch (e: ExecutionException) { throw e.cause ?: e }
                catch (_: InterruptedException) { Thread.currentThread().interrupt(); throw CancellationException() }
            }
            progress(done.get(),total)
        } finally { pool.shutdownNow() }
    }
}

data class Section(val ground: DoubleArray, val ray: DoubleArray, val lower: DoubleArray, val upper: DoubleArray) {
    val clearanceM = ground.indices.minOf { lower[it]-ground[it] }
}

fun section(raw: DoubleArray, d: Double, hz: Long, tx: Double, rx: Double): Section {
    require(raw.size>=3 && raw.all { it.isFinite() } && d>0 && hz>0 && tx>=0 && rx>=0)
    val ground = raw.copyOf()
    val ray = DoubleArray(raw.size) { i ->
        val fraction = i.toDouble()/raw.lastIndex
        (raw.first()+tx)*(1-fraction)+(raw.last()+rx)*fraction
    }
    val lower = ray.copyOf()
    val upper = ray.copyOf()
    for (i in 1 until raw.lastIndex) {
        val x = d*i/raw.lastIndex
        ground[i] += Radio.bulge(x,d-x)
        val r = 0.6*Radio.fresnel(hz,x,d-x)
        lower[i] -= r
        upper[i] += r
    }
    return Section(ground,ray,lower,upper)
}

// Normalized bitmap coordinates, including half a pixel of padding around the outer cells.
fun Grid.project(point: GeoPoint): Pair<Double,Double> {
    val distance = Radio.distance(origin,point)
    val a = Math.toRadians(origin.latitudeDeg)
    val b = Math.toRadians(point.latitudeDeg)
    val delta = Math.toRadians(Math.IEEEremainder(point.longitudeDeg-origin.longitudeDeg,360.0))
    val bearing = atan2(sin(delta)*cos(b),cos(a)*sin(b)-sin(a)*cos(b)*cos(delta))
    val scale = distance/(side*stepM)
    return (0.5+scale*sin(bearing)) to (0.5-scale*cos(bearing))
}

data class PathClearance(val losM:Double,val fresnelPercent:Double,val bottleneckM:Double,
                         val raiseRxM:Double)

/** Interior samples only. Fixed TX and k. Raising RX shifts the ray by fraction * rise. */
fun Section.assess(distanceM:Double):PathClearance {
    require(distanceM.isFinite() && distanceM>0 && ground.size>=3)
    var los = Double.POSITIVE_INFINITY
    var percent = Double.POSITIVE_INFINITY
    var critical = 0.0
    var rise = 0.0
    for (i in 1 until ground.lastIndex) {
        val fraction = i.toDouble()/ground.lastIndex
        val gap = ray[i]-ground[i]
        val f1 = (ray[i]-lower[i])/.6
        require(f1>0)
        val ratio = 100*gap/f1
        if (ratio<percent) {
            percent = ratio
            critical = distanceM*fraction
        }
        los = min(los,gap)
        rise = max(rise,(ground[i]-lower[i])/fraction)
    }
    return PathClearance(los,percent,critical,rise)
}
