package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.*
import kotlin.math.*

data class TwoWay(val down: LinkResult, val up: LinkResult) {
    val bothDb: Double? get() {
        if (down.status != CellStatus.VALID || up.status != CellStatus.VALID) return null
        return min(down.marginDb ?: return null, up.marginDb ?: return null)
    }
}

fun repeater(down: RadioLinkSpec, up: RadioLinkSpec, cancel: CancelToken): TwoWay {
    require(down.tx.point == up.rx.point && down.rx.point == up.tx.point)
    return TwoWay(Radio.calculate(down,ModelOptions.FreeSpace,cancel),
        Radio.calculate(up,ModelOptions.FreeSpace,cancel))
}

fun noiseThresholdDbm(bandwidthHz: Double, noiseFigureDb: Double, requiredSnrDb: Double): Double {
    require(bandwidthHz > 0 && bandwidthHz.isFinite() && noiseFigureDb >= 0 && noiseFigureDb.isFinite() && requiredSnrDb.isFinite())
    return (-174 + 10*log10(bandwidthHz) + noiseFigureDb + requiredSnrDb).also { require(it.isFinite()) }
}

// Full azimuth cuts only. CSV header declares relative dB, never absolute dBFS.
class Pattern private constructor(private val samples: java.util.TreeMap<Double,Double>) {
    companion object {
        fun csv(text: String): Pattern {
            require(text.length <= 65536)
            val lines = text.trim().lines()
            require(lines.first()=="azimuthDeg,relativeDb")
            val samples = java.util.TreeMap<Double,Double>()
            for (line in lines.drop(1)) {
                val parts = line.split(',')
                require(parts.size==2)
                val a = parts[0].toDouble()
                val v = parts[1].toDouble()
                require(a in 0.0..360.0 && v.isFinite() && v <= 0)
                val old = samples.put(if (a==360.0 || a==0.0) 0.0 else a,v)
                require(old==null || old==v)
            }
            require(samples.size>=2 && samples.values.max()==0.0)
            val angles = samples.keys.toList()
            require((angles + (angles.first()+360)).zipWithNext().all { (a,b) -> b-a<=180 })
            return Pattern(samples)
        }
    }
    fun gain(peakDbi: Double, bearing: Double, orientation: Double): Double {
        require(peakDbi.isFinite() && bearing in 0.0..360.0 && orientation in 0.0..360.0)
        val a = (bearing-orientation+360)%360
        samples[a]?.let { return peakDbi+it }
        val l = samples.floorKey(a) ?: (samples.lastKey()-360)
        val r = samples.ceilingKey(a) ?: (samples.firstKey()+360)
        require(r-l <= 180)
        val left = samples.floorEntry(a) ?: samples.lastEntry()
        val right = samples.ceilingEntry(a) ?: samples.firstEntry()
        return peakDbi+left.value+(right.value-left.value)*(a-l)/(r-l)
    }
}

fun bearingDeg(from: GeoPoint, to: GeoPoint): Double {
    val distance = Radio.distance(from,to)
    require(distance>0 && distance<PI*Radio.radius-0.001 && abs(from.latitudeDeg)<90)
    val a = Math.toRadians(from.latitudeDeg)
    val b = Math.toRadians(to.latitudeDeg)
    val delta = Math.toRadians(Math.IEEEremainder(to.longitudeDeg-from.longitudeDeg,360.0))
    val angle = atan2(sin(delta)*cos(b),cos(a)*sin(b)-sin(a)*cos(b)*cos(delta))
    return (Math.toDegrees(angle)+360)%360
}

class OrientedCut(private val pattern: Pattern, val degrees: Double) {
    init { require(degrees in 0.0..360.0) }
    fun relative(from: GeoPoint,to: GeoPoint) = pattern.gain(0.0,bearingDeg(from,to),degrees)
}

class Cuts(val tx: OrientedCut?,val rx: OrientedCut?) {
    fun correction(from: GeoPoint,to: GeoPoint) =
        (tx?.relative(from,to) ?: 0.0)+(rx?.relative(to,from) ?: 0.0)

    fun describe() = if (tx==null && rx==null) "Câștiguri constante" else
        "Azimut 2D • TX ${tx?.let { "${it.degrees}°" } ?: "constant"} • RX ${rx?.let { "${it.degrees}°" } ?: "constant"}"
}
