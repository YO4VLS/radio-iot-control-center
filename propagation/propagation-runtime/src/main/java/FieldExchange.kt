package ro.radioiot.propagationlab

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*
import ro.radioiot.propagation.ui.Scenario
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale

internal enum class GridFile(val ext:String,val mime:String) {
    CSV("csv","text/csv"), GEOJSON("geojson","application/geo+json"),
    KML("kml","application/vnd.google-earth.kml+xml"), PNG("png","image/png"),
    CONTOURS("geojson","application/geo+json")
}
internal class FieldExchange(private val s:Scenario) {
    private val grid = Grid(GeoPoint(s.link.getValue("txLat").toDouble(),s.link.getValue("txLon").toDouble()),
        s.params.getValue("radius").toInt(),s.params.getValue("step").toInt())
    private val m = s.measurements
    private val direction = s.params.getValue("direction")
    private val unit = m.unit
    init {
        require(s.map && unit in setOf("dBm","dB") && direction in setOf("up","down","both"))
        require(m.values.size==grid.side*grid.side && m.flags.size==m.values.size)
        require(m.values.all { it==null || it.isFinite() })
    }

    private fun levels():List<Double?> = if(unit=="dBm") m.values else {
        val threshold=s.link.getValue("rxSensitivityDbm").toDouble()+s.link.getValue("fadeMarginDb").toDouble()
        m.values.map { it?.plus(threshold) }
    }
    private val hz get()=s.link.getValue("frequencyHz").toLong()

    fun calibrate(training:InputStream,validation:InputStream):CalibrationPreview {
        require(direction=="down")
        val values=levels()
        val train=FieldSurvey.compare(grid,hz,values,m.flags,FieldSurvey.csv(training))
        val test=FieldSurvey.compare(grid,hz,values,m.flags,FieldSurvey.csv(validation))
        val result=FieldCalibration.fit(grid,train,test)
        val corrected=if(result.accepted) FieldCalibration.corrected(result,values,m.flags) else null
        return CalibrationPreview(grid,hz,result,values,corrected)
    }

    fun validate(input:InputStream):String {
        require(direction=="down")
        val samples = FieldSurvey.csv(input)
        val levels = levels()
        val result = FieldSurvey.compare(grid,hz,levels,m.flags,samples)
        fun fmt(x:Double) = "%.2f".format(Locale.ROOT,x)
        return buildString {
            append("ITM • ${hz} Hz • pas ${grid.stepM} m\n${result.pairs.size}/${samples.size} comparabile")
            val reasons = mapOf("calibration" to "Lipsă calibrare sau RSSI","range" to "În afara grilei",
                "frequency" to "Frecvență diferită","source" to "Fără recepție RF directă","data" to "Celulă fără estimare")
            result.excluded.forEach { (k,n)-> append("\n${reasons[k]} • $n") }
            if (result.pairs.isEmpty()) return@buildString
            append("\nMăsurat − estimat • medie ${fmt(result.bias)} dB")
            append("\nEroare absolută • medie ${fmt(result.mae)} dB • P90 ${fmt(result.p90!!)} dB")
            append("\nCu avertismente ITM • ${result.pairs.count { it.flags!=0L }}")
            append("\nPrimele 20 • măsurat / estimat (dBm), diferență, distanță la centrul celulei")
            for (p in result.pairs.take(20)) {
                append("\n${p.sample.service} • ${fmt(p.sample.observation.rssiDbm!!)} / ${fmt(p.estimate)} • ${fmt(p.delta)} dB • ${fmt(p.offsetM)} m")
                p.sample.observation.snrDb?.let { append(" • SNR ${fmt(it)} dB") }
            }
        }
    }

    fun export(type:GridFile,out:OutputStream) {
        if (type==GridFile.CONTOURS) {
            val threshold=if(unit=="dB") 0.0 else -100.0
            val edges=CoverageContours.edges(grid,m.values,threshold)
            val writer=out.bufferedWriter()
            writer.write("""{"type":"FeatureCollection","features":[""")
            var first=true
            for(kind in BoundaryKind.values()) {
                val segments=edges.filter { it.kind==kind }.flatMap(CoverageContours::split)
                if(segments.isEmpty()) continue
                if(!first) writer.write(",")
                first=false
                writer.write("""{"type":"Feature","properties":{"model":"ITM","direction":"$direction","threshold":$threshold,"unit":"$unit","step_m":${grid.stepM},"boundary":"${kind.name}","method":"sampled_cell_edges"},"geometry":{"type":"MultiLineString","coordinates":[""")
                segments.forEachIndexed { index,(a,b) ->
                    if(index>0) writer.write(",")
                    writer.write("[[${a.longitudeDeg},${a.latitudeDeg}],[${b.longitudeDeg},${b.latitudeDeg}]]")
                }
                writer.write("]}}")
            }
            writer.write("]}")
            writer.flush()
            return
        }
        if (type==GridFile.PNG) {
            val image = Bitmap.createBitmap(1024,1136,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            canvas.drawColor(0xff102134.toInt())
            val colors = IntArray(m.values.size) { i -> m.values[i]?.let { coverageColor(it,unit=="dB") } ?: 0xff536071.toInt() }
            val raster = Bitmap.createBitmap(colors,grid.side,grid.side,Bitmap.Config.ARGB_8888)
            canvas.drawBitmap(raster,null,Rect(0,0,1024,1024),Paint().apply { isFilterBitmap=false })
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=23f; color=-1 }
            val k = if (unit=="dB") 0 else -100
            canvas.drawText("ITM • $direction • estimare $unit • nord sus • pas ${grid.stepM} m • gri fără estimare",16f,1057f,pen)
            canvas.drawText("Verde ≥${k+10}   Albastru ≥$k   Galben ≥${k-10}   Roz <${k-10}",16f,1090f,pen)
            canvas.drawText("Centru ${grid.origin.latitudeDeg}, ${grid.origin.longitudeDeg} • rază ${grid.radiusM} m",16f,1123f,pen)
            check(image.compress(Bitmap.CompressFormat.PNG,100,out))
            return
        }
        val w = out.bufferedWriter()
        when(type) {
            GridFile.CSV -> w.write("latitude,longitude,model,direction,estimated,unit,flags\n")
            GridFile.GEOJSON -> w.write("""{"type":"FeatureCollection","features":[""")
            GridFile.KML -> w.write("""<kml xmlns="http://www.opengis.net/kml/2.2"><Document>""")
            else -> error("format")
        }
        var first = true
        for ((i,value) in m.values.withIndex()) {
            if (value==null) continue
            val point = grid.point(i)
            val x = point.longitudeDeg
            val y = point.latitudeDeg
            val f = m.flags[i]
            when(type) {
                GridFile.CSV -> w.write("$y,$x,ITM,$direction,$value,$unit,$f\n")
                GridFile.GEOJSON -> {
                    if (!first) w.write(",")
                    w.write("""{"type":"Feature","properties":{"model":"ITM","direction":"$direction","estimated":$value,"unit":"$unit","flags":$f},"geometry":{"type":"Point","coordinates":[$x,$y]}}""")
                }
                GridFile.KML -> w.write("<Placemark><name>ITM estimate $direction $value $unit</name><description>flags $f</description><Point><coordinates>$x,$y</coordinates></Point></Placemark>")
                else -> error("format")
            }
            first = false
        }
        if (type==GridFile.GEOJSON) w.write("]}")
        if (type==GridFile.KML) w.write("</Document></kml>")
        w.flush()
    }
}
