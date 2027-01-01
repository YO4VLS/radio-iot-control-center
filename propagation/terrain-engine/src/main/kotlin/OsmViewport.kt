package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** APRS-compatible Web Mercator camera. The metric RF Grid is deliberately independent. */
data class OsmViewport(val cx:Double,val cy:Double,val world:Double,val width:Int,val height:Int) {
    init { require(cx.isFinite() && cy in 0.0..1.0 && world.isFinite() && world>0 && width>0 && height>0) }
    fun screen(p:GeoPoint):Pair<Double,Double> {
        val (x,y)=WebTileGrid.xy(0,GeoPoint(p.latitudeDeg.coerceIn(-WebTileGrid.LIMIT,WebTileGrid.LIMIT),p.longitudeDeg))
        return width/2.0+Math.IEEEremainder(x-cx,1.0)*world to height/2.0+(y-cy)*world
    }
    fun point(x:Double,y:Double):GeoPoint=WebTileGrid.point(0,cx+(x-width/2.0)/world,
        (cy+(y-height/2.0)/world).coerceIn(0.0,1.0))
    fun scaled(nextWorld:Double,x:Double,y:Double):OsmViewport {
        val targetX=cx+(x-width/2.0)/world
        val targetY=cy+(y-height/2.0)/world
        return copy(cx=wrap(targetX-(x-width/2.0)/nextWorld),
            cy=(targetY-(y-height/2.0)/nextWorld).coerceIn(0.0,1.0),world=nextWorld)
    }
    fun translated(dx:Double,dy:Double)=copy(cx=wrap(cx+dx/world),cy=(cy+dy/world).coerceIn(0.0,1.0))
    fun centered(p:GeoPoint):OsmViewport {
        val (x,y)=WebTileGrid.xy(0,GeoPoint(p.latitudeDeg.coerceIn(-WebTileGrid.LIMIT,WebTileGrid.LIMIT),p.longitudeDeg))
        return copy(cx=wrap(x),cy=y.coerceIn(0.0,1.0))
    }
    fun visible(z:Int):List<WebTile> {
        require(z in 0..19)
        val n=1 shl z; val px=world/n
        val left=cx*world-width/2.0; val top=cy*world-height/2.0
        val x0=floor(left/px).toInt(); val x1=floor((left+width-1)/px).toInt()
        val y0=floor(top/px).toInt().coerceAtLeast(0); val y1=floor((top+height-1)/px).toInt().coerceAtMost(n-1)
        if((x1-x0+1).toLong()*(y1-y0+1).coerceAtLeast(0)>64) return emptyList()
        return (y0..y1).flatMap { y -> (x0..x1).map { x -> WebTile(z,x,y) } }
    }
    fun tileBounds(t:WebTile):DoubleArray {
        val px=world/t.count
        val x=t.x*px-cx*world+width/2.0
        val y=t.y*px-cy*world+height/2.0
        return doubleArrayOf(x,y,x+px,y+px)
    }
    companion object {
        private fun wrap(v:Double)=v-floor(v)
        fun fit(grid:Grid,width:Int,height:Int,density:Double):OsmViewport {
            require(density>0 && width>0 && height>0)
            val center=OsmViewport(.5,.5,256*density,width,height).centered(grid.origin)
            val corners=listOf(0.0 to 0.0,1.0 to 0.0,0.0 to 1.0,1.0 to 1.0)
                .map { (x,y)->center.screen(grid.unproject(x,y)) }
            val rx=corners.maxOf { abs(it.first-width/2.0) }.coerceAtLeast(.000001)
            val ry=corners.maxOf { abs(it.second-height/2.0) }.coerceAtLeast(.000001)
            val limit=256*density
            val scale=min(width*.46/rx,height*.46/ry)
            return center.copy(world=(center.world*scale).coerceIn(limit*4,limit*(1 shl 19)))
        }
    }
}
