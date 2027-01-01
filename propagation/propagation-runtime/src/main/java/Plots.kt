package ro.radioiot.propagationlab

import android.graphics.*
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import ro.radioiot.propagation.itm.*
import ro.radioiot.propagation.terrain.*
import ro.radioiot.propagation.ui.Plot
import kotlin.math.*
import java.util.Locale

internal fun drawSection(s: Section): Bitmap {
    val bitmap = Bitmap.createBitmap(960,420,Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(0xff081828.toInt())
    val low = min(s.ground.min(),s.lower.min())
    val high = max(s.ground.max(),s.upper.max())
    fun x(i: Int) = 80f+855f*i/s.ground.lastIndex
    fun y(h: Double) = 370f-330f*((h-low)/(high-low).coerceAtLeast(0.01)).toFloat()
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize=23f }
    for (i in 0..4) {
        val h = low+(high-low)*i/4
        paint.color = 0xff345068.toInt()
        canvas.drawLine(80f,y(h),935f,y(h),paint)
        paint.color = Color.LTGRAY
        canvas.drawText(h.roundToInt().toString(),5f,y(h)+6f,paint)
    }
    canvas.drawText("m",5f,22f,paint)
    canvas.drawText("TX",80f,405f,paint)
    canvas.drawText("RX",902f,405f,paint)
    fun curve(data: DoubleArray, color: Int) {
        val path = Path()
        path.moveTo(x(0),y(data.first()))
        for (i in 1..data.lastIndex) path.lineTo(x(i),y(data[i]))
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 4f
        paint.color = color
        canvas.drawPath(path,paint)
    }
    curve(s.lower,0xff51dfd6.toInt())
    curve(s.upper,0xff51dfd6.toInt())
    curve(s.ray,Color.WHITE)
    curve(s.ground,0xffffb255.toInt())
    return bitmap
}

private class Direction(pair: Pair<RadioLinkSpec,TlsOptions>, params: Map<String,String>, prefix: String) {
    val antenna = cuts(params,prefix,pair.first.frequencyHz)
    val spec = pair.first
    private val options = pair.second
    private val base = Radio.eirp(spec)+spec.rx.peakGainDbi-spec.rx.feederLossDb-spec.additionalLossDb
    fun evaluate(step: Double, raw: DoubleArray, from: GeoPoint, to: GeoPoint): Reading {
        val result = Itm.predict(options,step,raw)
        val power = base+antenna.correction(from,to)-(result.basicLossDb ?: throw ModelFailure(result.code))
        val value = spec.rxSensitivityDbm?.let { power-it-spec.fadeMarginDb } ?: power
        require(value.isFinite())
        return Reading(value,result.flags)
    }
}

private data class Reading(val value: Double, val flags: Long)

internal fun coverage(tile: Relief,downlink: Pair<RadioLinkSpec,TlsOptions>?,
                      uplink: Pair<RadioLinkSpec,TlsOptions>?,params: Map<String,String>,
                      localMap: LocalMap?, progress: (Int,Int)->Unit): Plot {
    val down = downlink?.let { Direction(it,params,"down") }
    val up = uplink?.let { Direction(it,params,"return") }
    val both = down!=null && up!=null
    val primary = requireNotNull(down ?: up).spec
    val g = Grid(primary.tx.point,params.getValue("radius").toInt(),params.getValue("step").toInt())
    val sensitivity = primary.rxSensitivityDbm
    val forward = arrayOfNulls<Reading>(g.side*g.side)
    val reverse = arrayOfNulls<Reading>(g.side*g.side)
    val colors = IntArray(g.side*g.side)
    val values = arrayOfNulls<Double>(colors.size)
    val flags = LongArray(colors.size)
    val cancel = CancelToken { Thread.currentThread().isInterrupted }
    val workers = (Runtime.getRuntime().availableProcessors()-1).coerceIn(1,6)
    g.visit(cancel,progress,workers) { i,rx ->
        val distance = g.range(i)
        val count = ceil(distance/if (tile.side==3601) 30 else 90).toInt()
        val raw = profileHeights(tile,g.origin,rx,count,cancel)
        if (raw==null) {
            colors[i] = NO_RELIEF
        } else {
            val a = down?.evaluate(distance/count,raw,g.origin,rx)
            if (up!=null) raw.reverse()
            val b = up?.evaluate(distance/count,raw,rx,g.origin)
            forward[i] = a
            reverse[i] = b
            val v = when {
                a==null -> requireNotNull(b).value
                b==null -> a.value
                else -> min(a.value,b.value)
            }
            values[i] = v
            flags[i] = (a?.flags ?: 0L) or (b?.flags ?: 0L)
            colors[i] = coverageColor(v,sensitivity!=null)
        }
    }
    val missing = colors.count { it==NO_RELIEF }
    val valid = values.count { it!=null }
    val warned = flags.count { it!=0L }
    val center = colors.size/2
    colors[center] = Color.WHITE
    val side = g.side*(800/g.side)
    val bitmap = Bitmap.createScaledBitmap(Bitmap.createBitmap(colors,g.side,g.side,Bitmap.Config.ARGB_8888),side,side,false)
    val unit = if (sensitivity==null) "dBm" else "dB"
    val title = if (sensitivity==null) "RX" else "Marjă"
    val layer = when {
        both -> "Bidirecțional • minimul celor două marje"
        up!=null -> "Utilizator → repetor"
        else -> "TX → RX"
    }
    val legend = """
        $layer
        ITM 360° • $title ($unit) • nord sus
        ${tile.name} • ${tile.sourceLabel()} • centru alb
        Rază ${g.radiusM} m • pas ${g.stepM} m
        ${coverageKey(unit)}
        Gri fără date ($missing) • gol ≤1 km sau exterior
        ${if (tile is ro.radioiot.propagation.terrain.Region && g.unproject(1.0,.5).longitudeDeg>29 && g.unproject(.5,1.0).latitudeDeg<45) "Largul mării, fără dale Copernicus: cota 0" else "Cote numai din dale"}
        $valid estimări • $warned cu avertismente
        ${listOfNotNull(down?.let { "Ieșire • "+it.antenna.describe() },up?.let { "Intrare • "+it.antenna.describe() }).joinToString("\n")}
        Zoom cu două degete sau + și −. Cu harta focalizată, folosește săgețile, Enter pentru centru și 0 pentru resetare.
        Atinge o celulă pentru detalii și poziționare TX/RX în centrul ei.
    """.trimIndent()
    fun index(x: Float, y: Float) = (y*g.side).toInt().coerceIn(0,g.side-1)*g.side+(x*g.side).toInt().coerceIn(0,g.side-1)
    return Plot(legend + (localMap?.let { "\n"+it.credit } ?: ""),bitmap,localMap?.render(g,side),
        ro.radioiot.propagation.ui.Measurements(unit,values.toList(),flags.toList()),
        cellPoint = { x,y ->
            if (x !in 0f..1f || y !in 0f..1f) null
            else {
                val cell = index(x,y)
                if (g.range(cell) <= g.radiusM) g.point(cell) else null
            }
        }) { x,y ->
        val i = index(x,y)
        val point = g.point(i)
        val reading = when {
            i==center -> if (up==null) "TX" else "Repetor"
            both && values[i]!=null -> {
                val a = requireNotNull(forward[i])
                val b = requireNotNull(reverse[i])
                String.format(Locale.ROOT,"Minim %.2f dB\nIeșire %.2f dB • 0x%x\nIntrare %.2f dB • 0x%x",
                    values[i],a.value,a.flags,b.value,b.flags)
            }
            values[i]!=null -> {
                val v = requireNotNull(values[i])
                val name = CoverageLevels.of(v,unit)?.let { CoverageLevels.names[it] } ?: "Sub prag"
                if (sensitivity==null) String.format(Locale.ROOT,"%s • %.1f dBm • avertismente 0x%x",name,v,flags[i])
                else String.format(Locale.ROOT,"%s • %.1f dBm • marjă %.2f dB • avertismente 0x%x",name,v+sensitivity+primary.fadeMarginDb,v,flags[i])
            }
            colors[i]!=0 -> "Relief lipsă"
            else -> "În afara domeniului"
        }
        String.format(Locale.ROOT,"%.5f°, %.5f° • %.0f m\n%s",point.latitudeDeg,point.longitudeDeg,g.range(i),reading)
    }
}

internal class ModelFailure(val code: Int): RuntimeException()

private const val NO_RELIEF = 0xff788391.toInt()
internal val coverageColors = intArrayOf(0xff12a150.toInt(),0xff9bd83a.toInt(),0xffffd43b.toInt(),0xffff8a2b.toInt(),0xffd6336c.toInt())

/** Transparent below the threshold: the map stays visible where no coverage is estimated. */
internal fun coverageColor(v:Double,margin:Boolean):Int = CoverageLevels.of(v,if(margin) "dB" else "dBm")?.let { coverageColors[it] } ?: 0

internal fun coverageKey(unit:String):String = listOf("Verde","Verde deschis","Galben","Portocaliu","Roz").mapIndexed { i,name ->
    "$name ≥${(CoverageLevels.floor(unit)+CoverageLevels.steps[i]).toInt()}"
}.joinToString(" • ")+" $unit • necolorat sub prag"
