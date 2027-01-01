package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Coordinates in metres relative to the left jamb, opening plane and floor. */
data class Mount(val left:Double,val depth:Double,val height:Double)
data class Trial(val mount:Mount,val hit:Balcony.Hit,val margin:Double?)

class BalconyScan(private val b:Balcony,rx:GeoPoint,tx:GeoPoint,txZ:Double) {
    val current = Mount(b.left,b.depth,b.antenna)
    val width = b.left+b.right
    val ceiling = b.ceiling
    private val forward:Double
    private val lateral:Double
    private val height:Double
    init {
        val sight = b.sight(rx,tx,txZ)
        val a = Math.toRadians(sight.bearing-b.facing)
        val radius = Radio.radius*4/3
        val theta = Radio.distance(rx,tx)/radius
        val run = (radius+txZ)*sin(theta)
        forward = run*cos(a)-b.depth
        lateral = b.left+run*sin(a)
        height = txZ-b.floorZ-2*(radius+txZ)*sin(theta/2).pow(2)
    }

    fun evaluate(p:Mount):Trial {
        require(p.left>0 && p.left<width && p.depth in .01..50.0 && p.height>0 && p.height<ceiling)
        if (forward<=0) return Trial(p,if (forward+p.depth<=1e-9) Balcony.Hit.BACK else Balcony.Hit.BEFORE,null)
        val t = p.depth/(forward+p.depth)
        val x = p.left+t*(lateral-p.left)
        val z = p.height+t*(height-p.height)
        val hit = when {
            x<=1e-9 -> Balcony.Hit.LEFT
            x>=width-1e-9 -> Balcony.Hit.RIGHT
            z<=b.sill -> Balcony.Hit.SILL
            z>=ceiling -> Balcony.Hit.CEILING
            else -> Balcony.Hit.CLEAR
        }
        return Trial(p,hit,minOf(x,width-x,z-b.sill,ceiling-z))
    }

    // Cell centres, highest row first. No point lies on a wall or the ceiling.
    fun grid(depth:Double) = List(49) { i ->
        evaluate(Mount(width*((i%7)+.5)/7,depth,ceiling*(6.5-i/7)/7))
    }

    fun best(depth:Double):Trial? {
        val trials = listOf(evaluate(current))+grid(depth)
        return trials.filter { it.hit==Balcony.Hit.CLEAR }.maxByOrNull { it.margin!! }
    }
}
