package ro.radioiot.propagationlab

import android.graphics.*
import ro.radioiot.propagation.core.Obstacle
import org.json.JSONArray
import org.json.JSONObject
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.terrain.project
import ro.radioiot.propagation.terrain.OsmViewport
import ro.radioiot.propagation.core.SiteHeight
import java.io.InputStream

internal class LocalMap private constructor(
    private val places: List<Pair<GeoPoint,String>>,
    private val roads: List<List<GeoPoint>>,
    val credit: String,
    private val polygons: List<Obstacle> = emptyList()

) {
    private fun fold(value: String) = java.text.Normalizer.normalize(value.trim().lowercase(),
        java.text.Normalizer.Form.NFD).filterNot { it.category == CharCategory.NON_SPACING_MARK }
    private val names by lazy { places.filter { it.second.isNotBlank() }.map { fold(it.second) to it } }

    fun search(query: String): List<Pair<GeoPoint,String>> {
        val key = fold(query)
        return names.filter { key in it.first }.sortedBy { !it.first.startsWith(key) }.map { it.second }
    }

    val clutter get() = polygons
    val polygonCount get() = polygons.size
    val description get() = "${places.size} repere • ${roads.size} linii • $polygonCount poligoane • $credit"
    companion object {
        const val MAX_FILES = 4

        fun readBatch(count: Int, open: (Int) -> InputStream): LocalMap {
            require(count in 1..MAX_FILES)
            return merge(count,open)
        }

        fun atlas(assets: android.content.res.AssetManager, lat: Double, lon: Double, radius: Int): Pair<LocalMap?,String> {
            val requested = AtlasIndex.cells(lat,lon,minOf(radius,80000),ro.radioiot.propagation.core.Radio.radius)
            val available = assets.list("atlas").orEmpty().toSet()
            val files = requested.filter { it in available }
            if (files.isEmpty()) return null to "Atlas România • fără repere disponibile în zonă"
            require(files.size<=12) // 3 rows by 4 columns at 80 km, the limit for roads and places
            val layer = merge(files.size) { assets.open("atlas/"+files[it]) }
            val names = files.joinToString(", ") { it.removeSuffix(".geojson") }
            val note = if (files.size==requested.size) "" else " • lipsesc zone"
            return layer to "Atlas România • $names$note"
        }

        private fun merge(count: Int, open: (Int) -> InputStream): LocalMap {
            if (count == 1) return open(0).use { read(it) }
            val points = linkedSetOf<Pair<GeoPoint,String>>()
            val paths = linkedSetOf<List<GeoPoint>>()
            val areas = linkedSetOf<Obstacle>()
            val credits = linkedSetOf<String>()
            repeat(count) { index ->
                val layer = open(index).use { read(it) }
                points.addAll(layer.places)
                paths.addAll(layer.roads)
                areas.addAll(layer.polygons)
                credits.add(layer.credit)
            }
            return LocalMap(points.toList(),paths.toList(),credits.joinToString(" • "),areas.toList())
        }

        fun read(stream: InputStream): LocalMap {
            val bytes = ByteArray(1048577)
            var size = 0
            while (size<bytes.size) {
                val n = stream.read(bytes,size,bytes.size-size)
                if (n<0) break
                require(n>0)
                size+=n
            }
            require(size<bytes.size)
            val text = bytes.decodeToString(0,size,throwOnInvalidSequence=true)
            // Bound recursive descent even for malformed inputs.
            var depth=0
            var quoted=false
            var escaped=false
            for (c in text) {
                if (escaped) { escaped=false; continue }
                if (quoted && c=='\\') { escaped=true; continue }
                if (c=='"') quoted=!quoted
                if (quoted) continue
                when(c) {
                    '[','{' -> require(++depth<=16)
                    ']','}' -> require(--depth>=0)
                    '/', '#', '\'' -> error("Strict JSON required")
                }
            }
            require(depth==0 && !quoted)
            val root = JSONObject(text)
            require(root.getString("type")=="FeatureCollection" && !root.has("crs"))
            val credit = root.optString("attribution","Fișier local • sursă nespecificată")
            require(credit.length in 1..240 && credit.none { it.isISOControl() })
            val places = mutableListOf<Pair<GeoPoint,String>>()
            val roads = mutableListOf<List<GeoPoint>>()
            val areas = mutableListOf<Obstacle>()
            var vertices=0
            fun point(v: JSONArray): GeoPoint {
                require(++vertices<=25000 && v.length() in 2..3)
                val lon=(v.get(0) as Number).toDouble()
                val lat=(v.get(1) as Number).toDouble()
                require(lat in -90.0..90.0 && lon in -180.0..180.0)
                return GeoPoint(lat,lon)
            }
            fun line(v: JSONArray) {
                require(v.length() in 2..25000 && roads.size<3000)
                roads.add(List(v.length()) { point(v.getJSONArray(it)) })
            }
            fun polygon(rings: JSONArray, props: JSONObject?) {
                require(areas.size<3000 && rings.length() in 1..128)
                val shape = List(rings.length()) { j ->
                    val ring = rings.getJSONArray(j)
                    require(ring.length() in 4..25000)
                    List(ring.length()) { point(ring.getJSONArray(it)) }.also {
                        require(it.first()==it.last() && it.distinct().size>=3)
                    }
                }
                val wooded = props?.optString("natural")=="wood" || props?.optString("landuse")=="forest" ||
                    props?.optString("clutter")=="vegetation"
                fun elevation(key:String) = (props?.opt(key) as? Number)?.toDouble()?.takeIf { it in -500.0..20000.0 }
                val height = (props?.opt("height_m") ?: props?.opt("height"))?.toString()
                    ?.trim()?.removeSuffix("m")?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it in .1..1000.0 }
                areas.add(Obstacle(shape,wooded,elevation("base_m"),elevation("top_m"),
                    wooded || props?.optString("building").orEmpty() !in listOf("","no","null") || props?.optString("clutter")=="building",height))
            }
            val features=root.getJSONArray("features")
            require(features.length() in 1..3000)
            for (i in 0 until features.length()) {
                val feature=features.getJSONObject(i)
                require(feature.getString("type")=="Feature")
                val geometry=feature.getJSONObject("geometry")
                val coords=geometry.getJSONArray("coordinates")
                when(geometry.getString("type")) {
                    "Point" -> {
                        val name=feature.optJSONObject("properties")?.optString("name").orEmpty()
                        places.add(point(coords) to name.filterNot { it.isISOControl() }.take(40))
                    }
                    "Polygon" -> polygon(coords,feature.optJSONObject("properties"))
                    "MultiPolygon" -> {
                        require(coords.length() in 1..3000)
                        for (j in 0 until coords.length()) polygon(coords.getJSONArray(j),feature.optJSONObject("properties"))
                    }
                    "LineString" -> line(coords)
                    "MultiLineString" -> for (j in 0 until coords.length()) line(coords.getJSONArray(j))
                    else -> error("Unsupported geometry")
                }
            }
            require(vertices>0)
            return LocalMap(places,roads,credit,areas)
        }
    }


    /** Render geographic geometry at screen resolution, not scaled raster pixels. */
    fun drawDetail(canvas:Canvas,view:OsmViewport,site:GeoPoint,drawRoads:Boolean,drawBuildings:Boolean=true,drawPlaces:Boolean=false) {
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        fun path(rings:List<List<GeoPoint>>,closed:Boolean):Path {
            val p=Path().apply { fillType=Path.FillType.EVEN_ODD }
            for(ring in rings) {
                val projected=ring.map(view::screen)
                // A regional feature wrapped to the opposite side of the globe must not
                // draw a chord through the currently visible map.
                if(projected.zipWithNext().any { (a,b) -> kotlin.math.abs(a.first-b.first)>view.world*.5 }) continue
                for((i,xy) in projected.withIndex()) {
                    if(i==0) p.moveTo(xy.first.toFloat(),xy.second.toFloat()) else p.lineTo(xy.first.toFloat(),xy.second.toFloat())
                }
                if(closed) p.close()
            }
            return p
        }
        val bounds=RectF()
        fun visible(p:Path):Boolean {
            p.computeBounds(bounds,true)
            return bounds.right>=0 && bounds.bottom>=0 && bounds.left<=view.width && bounds.top<=view.height
        }
        if(drawRoads) for(road in roads) {
            val p=path(listOf(road),false)
            if(!visible(p)) continue
            paint.style=Paint.Style.STROKE; paint.strokeWidth=3f
            paint.color=0xff617d8b.toInt(); canvas.drawPath(p,paint)
        }
        if(drawBuildings) for(area in polygons) {
            val p=path(area.rings,true)
            if(!visible(p)) continue
            val selected=area.classified && !area.forest && SiteHeight.contains(site,area)
            paint.style=Paint.Style.FILL
            paint.color=if(selected) 0x7042d9ff else if(area.forest) 0x30385942 else 0x304c6172
            canvas.drawPath(p,paint)
            paint.style=Paint.Style.STROKE; paint.strokeWidth=if(selected) 3f else 1.5f
            paint.color=if(selected) 0xff00d6ff.toInt() else 0xffa4bac8.toInt()
            canvas.drawPath(p,paint)
        }
        if(drawPlaces) {
            paint.textSize=13f*canvas.density.coerceAtLeast(160)/160f
            val occupied=ArrayList<RectF>()
            for((point,name) in places) {
                val (dx,dy)=view.screen(point)
                if(dx !in 0.0..view.width.toDouble() || dy !in 0.0..view.height.toDouble()) continue
                val x=dx.toFloat(); val y=dy.toFloat()
                paint.style=Paint.Style.FILL; paint.color=Color.WHITE
                canvas.drawCircle(x,y,2.5f,paint)
                if(name.isBlank() || occupied.size>=60) continue
                val w=paint.measureText(name)
                val rect=RectF(x+5,y-paint.textSize-3,x+w+9,y+3)
                if(rect.right>view.width || rect.top<0 || occupied.any { RectF.intersects(it,rect) }) continue
                occupied.add(rect)
                paint.color=0xe7101f2c.toInt()
                canvas.drawRoundRect(rect,3f,3f,paint)
                paint.color=Color.WHITE
                canvas.drawText(name,x+7,y-2,paint)
            }
        }
    }

    fun render(grid: Grid,side: Int,workbench:Boolean=false): Bitmap {
        val bitmap=Bitmap.createBitmap(side,side,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin=Paint.Join.ROUND }
        val path=Path()
        val dark=0xff112034.toInt()
        for (area in polygons) {
            path.reset()
            path.fillType = Path.FillType.EVEN_ODD
            for (ring in area.rings) {
                for ((i,p) in ring.withIndex()) {
                    val (x,y) = grid.project(p)
                    if (i==0) path.moveTo((x*side).toFloat(),(y*side).toFloat())
                    else path.lineTo((x*side).toFloat(),(y*side).toFloat())
                }
                path.close()
            }
            pen.style=Paint.Style.FILL
            pen.color=if(workbench) { if(area.forest) 0x9952765d.toInt() else 0xcc8597a8.toInt() }
                else if (area.forest) 0x993cba59.toInt() else 0x9cc4b39b.toInt()
            canvas.drawPath(path,pen)
            pen.style=Paint.Style.STROKE
            pen.strokeWidth=1f
            pen.color=dark
            canvas.drawPath(path,pen)
        }
        path.reset()
        for (road in roads) {
            var connected=false
            for (p in road) {
                val (x,y)=grid.project(p)
                // Regional data only. Do not draw chords across the antipodal discontinuity.
                if (kotlin.math.abs(x-0.5)>100 || kotlin.math.abs(y-0.5)>100) {
                    connected=false
                    continue
                }
                if (connected) path.lineTo((x*side).toFloat(),(y*side).toFloat())
                else path.moveTo((x*side).toFloat(),(y*side).toFloat())
                connected=true
            }
        }
        pen.style=Paint.Style.STROKE
        pen.color=dark
        pen.strokeWidth=6f
        canvas.drawPath(path,pen)
        pen.color=if(workbench) 0xff9db9ca.toInt() else Color.WHITE
        pen.strokeWidth=if(workbench) 3.2f else 2.5f
        canvas.drawPath(path,pen)
        pen.textSize=24f
        val occupied=mutableListOf<RectF>()
        for ((p,name) in places) {
            val (fx,fy)=grid.project(p)
            if (fx !in 0.0..1.0 || fy !in 0.0..1.0) continue
            val x=(fx*side).toFloat()
            val y=(fy*side).toFloat()
            pen.style=Paint.Style.FILL
            pen.color=dark
            canvas.drawCircle(x,y,9f,pen)
            pen.color=Color.WHITE
            canvas.drawCircle(x,y,5f,pen)
            if (name.isBlank() || occupied.size>=60) continue
            val w=pen.measureText(name)
            val left=(x+12f).coerceIn(4f,(side-w-4f).coerceAtLeast(4f))
            val baseline=(y-9f).coerceIn(27f,side-8f)
            val rect=RectF(left-3,baseline-25,left+w+3,baseline+7)
            if (occupied.any { RectF.intersects(it,rect) }) continue
            occupied.add(rect)
            pen.color=dark
            pen.style=Paint.Style.STROKE
            pen.strokeWidth=5f
            canvas.drawText(name,left,baseline,pen)
            pen.color=Color.WHITE
            pen.style=Paint.Style.FILL
            canvas.drawText(name,left,baseline,pen)
        }
        return bitmap
    }
}
