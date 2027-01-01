package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Rectangular recessed opening. Left/right are seen from indoors looking out. */
data class Balcony(val facing:Double, val depth:Double, val left:Double, val right:Double,
                   val antenna:Double, val sill:Double, val ceiling:Double, val floorZ:Double) {
    val rxZ get() = floorZ+antenna
    init {
        require(facing in 0.0..360.0 && depth in .01..50.0)
        require(left in .01..100.0 && right in .01..100.0)
        require(ceiling in .1..100.0 && antenna>0 && antenna<ceiling && sill>=0 && sill<ceiling)
        require(floorZ in -500.0..20000.0 && rxZ<=20000.0)
    }
    private fun degrees(m:Double) = Math.toDegrees(atan2(m,depth))
    val start get() = (facing-degrees(left)+360)%360
    val sweep get() = degrees(left)+degrees(right)
    enum class Hit { BACK, LEFT, RIGHT, SILL, CEILING, CLEAR, BEFORE }
    data class Sight(val bearing:Double,val elevation:Double,val hit:Hit,
                     val height:Double?=null,val low:Double?=null,val high:Double?=null)

    fun sight(rx:GeoPoint,tx:GeoPoint,txZ:Double):Sight {
        val d = Radio.distance(rx,tx)
        require(d in 10.0..75000.0 && txZ in -500.0..20000.0)
        val bearing = bearingDeg(rx,tx)
        val a = Math.toRadians(Math.IEEEremainder(bearing-facing,360.0))
        val earth = Radio.radius*4/3
        val theta = d/earth
        val horizontal = (earth+txZ)*sin(theta)
        val vertical = txZ-rxZ-2*(earth+txZ)*sin(theta/2).pow(2)
        val elevation = Math.toDegrees(atan2(vertical,horizontal))
        fun result(hit:Hit) = Sight(bearing,elevation,hit)
        if (cos(a)<=1e-12) return result(Hit.BACK)
        val run = depth/cos(a)
        if (run>=horizontal) return result(Hit.BEFORE)
        val x = depth*tan(a)
        if (x<=-left+1e-9) return result(Hit.LEFT)
        if (x>=right-1e-9) return result(Hit.RIGHT)
        val z = antenna+run*vertical/horizontal
        val hit = when {
            z<=sill -> Hit.SILL
            z>=ceiling -> Hit.CEILING
            else -> Hit.CLEAR
        }
        return Sight(bearing,elevation,hit,z,Math.toDegrees(atan2(sill-antenna,run)),
            Math.toDegrees(atan2(ceiling-antenna,run)))
    }
}
