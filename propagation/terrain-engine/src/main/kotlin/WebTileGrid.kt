package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

/** Web Mercator XYZ: used exclusively for the cartographic backdrop, never the RF model.
 * Unwrapped X preserves alignment close to the antimeridian. */
data class WebTile(val z:Int,val x:Int,val y:Int) {
    val count get()=1 shl z
    val wrappedX get()=Math.floorMod(x,count)
    fun point(u:Double,v:Double)=WebTileGrid.point(z,x+u,y+v)
}
object WebTileGrid {
    const val LIMIT = 85.0511287798066
    fun xy(z:Int,p:GeoPoint):Pair<Double,Double> {
        require(z in 0..22 && abs(p.latitudeDeg)<=LIMIT)
        val n=(1 shl z).toDouble()
        val a=Math.toRadians(p.latitudeDeg)
        return (n*(p.longitudeDeg+180)/360) to (n*(1-ln(tan(a)+1/cos(a))/PI)/2)
    }
    fun point(z:Int,x:Double,y:Double):GeoPoint {
        require(z in 0..22)
        val n=(1 shl z).toDouble()
        val lon=Math.IEEEremainder(x/n*360-180,360.0)
        val lat=Math.toDegrees(atan(sinh(PI*(1-2*y/n))))
        return GeoPoint(lat,lon)
    }
    /** Only tiles intersecting current normalized viewport; cap the request count.
     * Sampling a 3×3 set of geographic points also accounts for curved grid edges. */
    fun visible(grid:Grid,left:Double,top:Double,right:Double,bottom:Double,
                pixels:Int,maxZoom:Int):List<WebTile> {
        require(left in 0.0..1.0 && top in 0.0..1.0 && right in left..1.0 && bottom in top..1.0)
        require(pixels>0 && maxZoom in 0..22)
        val points=(0..2).flatMap { row -> (0..2).map { col ->
            grid.unproject(left+(right-left)*col/2,top+(bottom-top)*row/2)
        } }
        if(points.any { abs(it.latitudeDeg)>LIMIT }) return emptyList()
        val center=points[4]
        val ground=grid.side.toDouble()*grid.stepM*(right-left)
        if(ground<=0) return emptyList()
        var z=round(log2(40075016.68557849*cos(Math.toRadians(center.latitudeDeg))*pixels/(ground*256))).toInt().coerceIn(0,maxZoom)
        while(z>=0) {
            val n=1 shl z
            val cx=xy(z,center).first
            val coords=points.map {
                val (x,y)=xy(z,it)
                (cx+Math.IEEEremainder(x-cx,n.toDouble())) to y
            }
            val minX=floor(coords.minOf { it.first }).toInt()
            val maxX=floor(coords.maxOf { it.first }).toInt()
            val minY=floor(coords.minOf { it.second }).toInt().coerceIn(0,n-1)
            val maxY=floor(coords.maxOf { it.second }).toInt().coerceIn(0,n-1)
            val count=(maxX-minX+1).toLong()*(maxY-minY+1)
            if(count<=25) return (minY..maxY).flatMap { y -> (minX..maxX).map { x -> WebTile(z,x,y) } }
            z--
        }
        return emptyList()
    }
}
