package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*
import java.util.Locale

internal class OverlapLayer(val sites:List<Project>) {
    val result = Overlap(sites.map {
        val s=it.scenario
        require(!it.imported && s.map && s.measurements.unit=="dB")
        require(s.params["direction"]==sites.first().scenario.params["direction"])
        val g = Grid(GeoPoint(s.link.getValue("txLat").toDouble(),s.link.getValue("txLon").toDouble()),
            s.params.getValue("radius").toInt(),s.params.getValue("step").toInt())
        MarginGrid(g,s.measurements.values,s.measurements.flags)
    })
    val image:Bitmap
    init {
        val colors = IntArray(result.count.size) { i ->
            when(result.count[i]) {
                -2 -> 0
                -1 -> 0xff687483
                0 -> 0xffdc4973
                1 -> 0xff61aaff
                2 -> 0xff27cfad
                else -> 0xffe6be41
            }.toInt()
        }
        val n=result.grid.side
        val size=n*(900/n)
        image = Bitmap.createScaledBitmap(Bitmap.createBitmap(colors,n,n,Bitmap.Config.ARGB_8888),size,size,false)
    }
    fun inspect(x:Float,y:Float):String {
        val g = result.grid
        fun index(v:Float) = (v*g.side).toInt().coerceIn(0,g.side-1)
        val i = index(y)*g.side+index(x)
        val point = g.point(i)
        if (result.count[i]==-2) return "În afara domeniului grilei de referință"
        return buildString {
            append(String.format(Locale.ROOT,"%.6f°, %.6f°",point.latitudeDeg,point.longitudeDeg))
            for ((k,site) in sites.withIndex()) {
                val j = result.indices[k][i]
                append("\n${site.name} • ")
                if (j<0) append("fără date") else {
                    val layer = result.layers[k]
                    val offset = ro.radioiot.propagation.core.Radio.distance(point,layer.grid.point(j))
                    append(String.format(Locale.ROOT,"%+.2f dB • decalaj %.0f m • 0x%x",layer.values[j],offset,layer.flags[j]))
                }
            }
        }
    }
}

internal fun Activity.showOverlap(layer:OverlapLayer) {
    val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun label(value:String) = TextView(this).apply { text=value; form.addView(this) }
    val counts = layer.result.count
    val direction = when(layer.sites.first().scenario.params["direction"]) {
        "up" -> "intrare"
        "both" -> "ambele sensuri"
        else -> "ieșire"
    }
    label("ITM • $direction • nord sus • referință ${layer.sites.first().name}\nCelule cu marjă ≥0 dB la cel puțin două stații • ${counts.count { it>=2 }}\nFără marjă suficientă la toate stațiile • ${counts.count { it==0 }}")
    val detail = label("Atinge pentru marje, distanțe la centrul celulelor și avertismente.")
    form.addView(ResultMapPanel(this,layer.result.grid,layer.image,sites=layer.result.layers.map { it.grid.origin }) { x,y -> detail.text=layer.inspect(x,y) },
        LinearLayout.LayoutParams(-1,-2))
    label("Roz • 0 stații   Albastru • 1   Turcoaz • 2   Galben • 3–4\nGri • date incomplete (${counts.count { it == -1 }})\nSunt comparate celule, fără interpolare. Nu estimează interferențele sau traficul simultan.")
    for (p in layer.sites) {
        val s=p.scenario
        val down = if (direction=="intrare") "" else "↓ ${s.link["frequencyHz"]} Hz"
        val up = if (direction=="ieșire") "" else "↑ ${s.params["upfrequencyHz"]} Hz"
        label("${p.name} • $down $up • pas ${s.params["step"]} m")
    }
    if (layer.sites.any { it.scenario.terrain!=layer.sites.first().scenario.terrain })
        label("Atenție • colecțiile de relief diferă.")
    AlertDialog.Builder(this).setTitle("Suprapunere ITM").setView(ScrollView(this).apply { addView(form) })
        .setPositiveButton("Închide",null).show()
}
