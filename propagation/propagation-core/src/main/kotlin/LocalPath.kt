package ro.radioiot.propagation.core

import kotlin.math.*

/** Independent direct path scenario. Elevations share a vertical datum. */
object LocalPath {
    data class Edge(val rangeM: Double, val topM: Double)
    data class Result(val rangeM: Double, val angleDeg: Double, val clearanceM: Double?,
                      val fresnelM: Double, val diffractionDb: Double, val levelDbm: Double)

    fun estimate(hz: Long, groundM: Double, txM: Double, rxM: Double, eirpDbm: Double,
                 netRxDbi: Double, edge: Edge?, foliageDb: Double, facadeDb: Double): Result {
        require(hz in 20000000L..2000000000L && groundM in 10.0..75000.0)
        require(txM in -500.0..20000.0 && rxM in -500.0..20000.0)
        require(eirpDbm.isFinite() && netRxDbi.isFinite())
        require(foliageDb in 0.0..300.0 && facadeDb in 0.0..300.0)
        val earth = Radio.radius * 4 / 3
        val theta = groundM / earth
        val lateral = (earth+rxM)*sin(theta)
        val vertical = rxM-txM-2*(earth+rxM)*sin(theta/2).pow(2)
        val length = hypot(lateral,vertical)
        val angle = atan2(vertical,lateral)
        val fraction = (edge?.rangeM ?: groundM/2)/groundM
        require(fraction>0 && fraction<1)
        val left = length*fraction
        val right = length-left
        val f1 = Radio.fresnel(hz,left,right)
        val clearance = edge?.let {
            require(it.topM in -500.0..20000.0 && abs(angle)<0.2)
            val h = txM+(rxM-txM)*fraction-Radio.bulge(it.rangeM,groundM-it.rangeM)-it.topM
            require(atan(abs(h)/left)+atan(abs(h)/right)<0.2)
            h*cos(angle)
        }
        val v = -(clearance ?: 0.0)*sqrt(2.0)/f1
        val loss = if (clearance==null || v<=-0.78) 0.0 else
            max(0.0,6.9+20*asinh(v-0.1)/ln(10.0))
        val level = eirpDbm + netRxDbi - Radio.fspl(hz,length) - loss - foliageDb - facadeDb
        require(level.isFinite())
        return Result(length,Math.toDegrees(angle),clearance,f1,loss,level)
    }
}
