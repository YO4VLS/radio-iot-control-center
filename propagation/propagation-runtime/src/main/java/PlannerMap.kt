package ro.radioiot.propagationlab

import android.content.res.AssetManager
import android.graphics.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Radio
import ro.radioiot.propagation.terrain.*
import ro.radioiot.propagation.terrain.Region
import ro.radioiot.propagation.ui.Plot
import java.util.concurrent.CancellationException
import kotlin.math.*

internal data class MapFrame(val grid: Grid, val reliefImage: Bitmap, val info: String, val credit: String,
                             val plot: Plot?, val height: Double?, val layer: LocalMap?,
                             val profiles: ((GeoPoint)->List<Plot>)?, val layers:List<LocalMap> = emptyList(),
                             val contours:List<CoverageEdge> = emptyList(),
                             val obstacle:(GeoPoint)->Obstruction? = { null })

/** [farthestM] is the last covered cell of the quick pass, mostly isolated hilltops; null when nothing is covered. */
internal data class Reach(val radiusM:Int,val farthestM:Double?)

/** A quick pass over the whole allowed radius, in 3 km cells, to find where the signal ends. Only the coherent zone
 * sets the radius: drawing every far hilltop would make the cells too coarse to show the nearby hills. */
internal fun findReach(assets:AssetManager,origin:GeoPoint,imported:Region?,link:Map<String,String>,
                       settings:Map<String,String>,progress:(Int,Int)->Unit):Reach {
    val full=Grid.MAX_RADIUS_M;val step=full/50
    val relief=imported ?: BundledRelief.load(AtlasIndex.cells(origin.latitudeDeg,origin.longitudeDeg,full,Radio.radius)
        .map { it.substringBefore('.')+".HGT" }) { assets.open("dem/$it") }
    if(relief==null) return Reach(10000,null)
    val m=simulate(relief,link,settings+mapOf("radius" to "$full","step" to "$step"),true,null,progress).measurements ?: return Reach(10000,null)
    val g=Grid(origin,full,step)
    val far=m.values.indices.filter { i -> m.values[i]?.let { CoverageLevels.of(it,m.unit) }!=null }.maxOfOrNull { g.range(it) } ?: return Reach(5000,null)
    return Reach(stopFor(g.mainZone(m.values,m.unit)),far)
}
internal fun stopFor(m:Double)=autoStops.firstOrNull { it>=m } ?: Grid.MAX_RADIUS_M
internal val autoStops=listOf(5000,10000,15000,20000,25000,30000,40000,50000,60000,80000,100000,120000,150000)

internal fun plannerMap(assets: AssetManager, origin: GeoPoint, radius: Int, step: Int,
                        imported: Region?, custom: LocalMap?, link: Map<String,String>?,
                        settings: Map<String,String>, progress: (Int,Int)->Unit): MapFrame {
    val g = Grid(origin,radius,step)
    val cells = AtlasIndex.cells(origin.latitudeDeg,origin.longitudeDeg,radius,Radio.radius)
    val terrain = imported ?: BundledRelief.load(cells.map { it.substringBefore('.')+".HGT" }) { assets.open("dem/$it") }
    val height = terrain?.elevation(origin)?.elevationM
    val atlas = LocalMap.atlas(assets,origin.latitudeDeg,origin.longitudeDeg,radius).first
    val blocks = if ("N44E028.geojson" in cells && custom==null)
        assets.open("constanta-buildings.geojson").use { LocalMap.read(it) } else null
    val result = if (link!=null && height!=null) simulate(terrain,link,settings,true,null,progress).copy(terrain=terrain?.hashes.orEmpty()) else null
    val side = 1000
    val bitmap = Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (terrain!=null) {
        val n = 240
        val colors = IntArray(n*n)
        val heights=DoubleArray(n*n) { Double.NaN }
        for (row in 0 until n) {
            if (Thread.currentThread().isInterrupted) throw CancellationException()
            for (col in 0 until n) {
                val p = g.unproject((col+.5)/n,(row+.5)/n)
                val h = terrain.elevation(p).elevationM ?: continue
                heights[row*n+col]=h
            }
        }
        // Dark hypsometric rendering with shading from actual DSM slopes. No inference of
        // water/buildings from colour; missing samples stay the distinct no-data background.
        fun mix(a:Int,b:Int,t:Double)=(a+(b-a)*t).toInt().coerceIn(0,255)
        val sampleM=g.side.toDouble()*g.stepM/n
        for(row in 0 until n) for(col in 0 until n) {
            val i=row*n+col; val h=heights[i]
            if(!h.isFinite()) continue
            fun sample(r:Int,c:Int)=heights[r.coerceIn(0,n-1)*n+c.coerceIn(0,n-1)].takeIf { it.isFinite() } ?: h
            val dx=(sample(row,col+1)-sample(row,col-1))/(2*sampleM)
            val dy=(sample(row+1,col)-sample(row-1,col))/(2*sampleM)
            val shade=(.98+(dx-dy)*.8).coerceIn(.73,1.25)
            val t=(ln(1+h.coerceAtLeast(0.0))/8).coerceIn(0.0,1.0)
            colors[i]=Color.rgb((mix(22,112,t)*shade).toInt().coerceIn(0,255),
                (mix(46,111,t)*shade).toInt().coerceIn(0,255),
                (mix(68,76,t)*shade).toInt().coerceIn(0,255))
        }
        val tile=Bitmap.createBitmap(colors,n,n,Bitmap.Config.ARGB_8888)
        canvas.drawBitmap(tile,null,Rect(0,0,side,side),Paint(Paint.FILTER_BITMAP_FLAG))
        tile.recycle()
    }
    val layers = listOfNotNull(blocks,atlas,custom)
    val info = when {
        height==null -> "Fără cotă în centru. Alege alt punct sau importă relief."
        result!=null -> result.text
        else -> "Nord sus • rază $radius m • relief model DSM/DTM conform sursei • calcul separat de harta OSM"
    }
    val profiles: ((GeoPoint)->List<Plot>)? = if (terrain==null || link==null || result?.image==null) null else { point ->
        fun endpoints(a:GeoPoint,b:GeoPoint) = mapOf("txLat" to a.latitudeDeg.toString(),"txLon" to a.longitudeDeg.toString(),
            "rxLat" to b.latitudeDeg.toString(),"rxLon" to b.longitudeDeg.toString())
        val down = simulate(terrain,link+endpoints(origin,point),settings,false){ _,_-> }
        if (settings["direction"]!="both") listOf(down) else {
            val reverse = settings.filterKeys { it.startsWith("up") }.mapKeys { it.key.removePrefix("up") }
            val opts = settings.filterKeys { !it.startsWith("down") && !it.startsWith("return") }+("pol" to reverse.getValue("pol"))
            listOf(down,simulate(terrain,reverse+endpoints(point,origin),opts,false){ _,_-> })
        }
    }
    val contours=result?.measurements?.let { CoverageContours.edges(g,it.values,CoverageLevels.floor(it.unit),40) }.orEmpty()
    return MapFrame(g,bitmap,info,layers.map { it.credit }.distinct().joinToString("\n"),result,height,custom ?: blocks,profiles,layers,contours) { point ->
        val d=Radio.distance(origin,point)
        if(terrain==null || link==null || d<100) null else profileHeights(terrain,origin,point,maxOf(2,ceil(d/90).toInt())) { false }
            ?.let { obstruction(it,d,link.getValue("txAglM").toDouble(),link.getValue("rxAglM").toDouble()) }
    }
}
