package ro.radioiot.propagation.terrain

import kotlin.math.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Radio

/** The point of the relief that blocks the direct line most, with the 4/3 earth of [Radio.bulge]. */
data class Obstruction(val distanceM: Double, val aboveLineM: Double)

/** Chosen by the knife-edge parameter, which grows with h / sqrt(d1 d2); null when the direct line is free. */
fun obstruction(raw: DoubleArray, distanceM: Double, txM: Double, rxM: Double): Obstruction? {
    require(raw.size>=2 && distanceM>0 && raw.all { it.isFinite() })
    val a = raw.first()+txM
    val b = raw.last()+rxM
    var best = 0.0
    var found: Obstruction? = null
    for (i in 1 until raw.lastIndex) {
        val x = distanceM*i/raw.lastIndex
        val above = raw[i]+Radio.bulge(x,distanceM-x)-(a+(b-a)*x/distanceM)
        if (above<=0) continue
        val v = above/sqrt(x*(distanceM-x))
        if (v>best) { best = v; found = Obstruction(x,above) }
    }
    return found
}

/** [level] as in [CoverageLevels]; null is below the threshold. Unknown cells have [known] false. */
data class Stretch(val fromM: Double, val toM: Double, val level: Int?, val known: Boolean = true)

/** What the calculated cells say along one direction, from the transmitter to the edge. Stretches under [minM] join the previous one. */
fun Grid.along(values: List<Double?>, unit: String, bearingDeg: Double, minM: Double = 1.5*stepM): List<Stretch> {
    require(values.size==side*side)
    val a = Math.toRadians(bearingDeg)
    val raw = mutableListOf<Stretch>()
    val dx = stepM/2.0
    var d = 1000.0
    while (d<=radiusM) {
        val col = half+(d*sin(a)/stepM).roundToInt()
        val row = half-(d*cos(a)/stepM).roundToInt()
        val i = row*side+col
        if (range(i)>1000 && range(i)<=radiusM) {
            val v = values[i]
            val level = v?.let { CoverageLevels.of(it,unit) }
            val last = raw.lastOrNull()
            if (last!=null && last.level==level && last.known==(v!=null)) raw[raw.lastIndex] = last.copy(toM=d)
            else raw.add(Stretch(last?.toM ?: d,d,level,v!=null))
        }
        d += dx
    }
    val merged = mutableListOf<Stretch>()
    for (s in raw) {
        val last = merged.lastOrNull()
        if (last!=null && merged.size==1 && last.toM-last.fromM<minM) merged[0] = s.copy(fromM=last.fromM)
        else if (last!=null && (s.toM-s.fromM<minM || last.level==s.level && last.known==s.known)) merged[merged.lastIndex] = last.copy(toM=s.toM)
        else merged.add(s)
    }
    return merged
}

fun Grid.at(bearingDeg: Double, distanceM: Double): GeoPoint {
    val a = Math.toRadians(bearingDeg)
    return unproject((.5+distanceM*sin(a)/(side*stepM)).coerceIn(0.0,1.0),(.5-distanceM*cos(a)/(side*stepM)).coerceIn(0.0,1.0))
}

/** Covered and known cells by distance, in rings of two cells; one sector of eight, or all of them. */
private fun Grid.rings(values: List<Double?>, unit: String, only: Int?): Pair<IntArray,IntArray> {
    val covered = IntArray(half/2+1)
    val known = IntArray(half/2+1)
    for (i in values.indices) {
        val v = values[i] ?: continue
        if (only!=null && sector(Math.toDegrees(atan2((i%side-half).toDouble(),(half-i/side).toDouble())))!=only) continue
        val k = min(known.lastIndex,(range(i)/stepM/2).toInt())
        known[k]++
        if (CoverageLevels.of(v,unit)!=null) covered[k]++
    }
    return covered to known
}
/** The largest distance within which at least [share] of the calculated area is covered; 0 when there is none. */
fun Grid.usualReach(values: List<Double?>, unit: String, only: Int? = null, share: Double = .7): Double {
    val (covered,known) = rings(values,unit,only)
    var c = 0; var n = 0; var best = 0
    for (k in known.indices) { c += covered[k]; n += known[k]; if (known[k]>0 && c>=share*n) best = k+1 }
    return min(radiusM.toDouble(),best*2.0*stepM)
}
/** Where the coherent zone ends in its longest sector: the last ring with at least 40% covered. A mountain site may
 * reach far on one side only. Farther on there are only isolated places. */
fun Grid.mainZone(values: List<Double?>, unit: String): Double = (0..7).maxOf { k ->
    val (covered,known) = rings(values,unit,k)
    val last = known.indices.lastOrNull { known[it]>0 && covered[it]*5>=known[it]*2 }
    if (last==null) 0.0 else min(radiusM.toDouble(),(last+1)*2.0*stepM)
}
fun sector(bearingDeg: Double) = Math.floorMod((bearingDeg/45).roundToInt(),8)
fun bearing(a: GeoPoint, b: GeoPoint): Double {
    val p = Math.toRadians(a.latitudeDeg); val q = Math.toRadians(b.latitudeDeg); val l = Math.toRadians(b.longitudeDeg-a.longitudeDeg)
    return (Math.toDegrees(atan2(sin(l)*cos(q),cos(p)*sin(q)-sin(p)*cos(q)*cos(l)))+360)%360
}
