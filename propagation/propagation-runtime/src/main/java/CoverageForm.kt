package ro.radioiot.propagationlab

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import ro.radioiot.propagation.terrain.CoverageLevels
import ro.radioiot.propagation.ui.PlannerWorkspace
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** Typical installations to start from, approved by the owner as an exception. Never the data of a real repeater:
 * the fields they fill are named next to the result until they are written again. Gains: 1 dBd = 2.15 dBi. */
internal class Example(val name:String,val note:String,val values:Map<String,String>,val radiusKm:Int?=null)
internal val txExamples=listOf(
    Example("Repetor de deal","50 W • 6 dBd • 30 m",mapOf("txPowerW" to "50","txGainDbi" to "8.15","txAglM" to "30"),50),
    Example("Repetor urban","25 W • 3 dBd • 15 m",mapOf("txPowerW" to "25","txGainDbi" to "5.15","txAglM" to "15"),30),
    Example("Repetor de munte","100 W • 9 dBd • 100 m",mapOf("txPowerW" to "100","txGainDbi" to "11.15","txAglM" to "100"),80),
    Example("Stație portabilă","5 W • 0 dBd • 1,5 m",mapOf("txPowerW" to "5","txGainDbi" to "2.15","txAglM" to "1.5"),10))
internal val rxExamples=listOf(
    Example("Portabil","1,5 m • 0 dBi",mapOf("rxAglM" to "1.5","rxGainDbi" to "0","rxSensitivityDbm" to "-120")),
    Example("Mobil","1,5 m • 0 dBd",mapOf("rxAglM" to "1.5","rxGainDbi" to "2.15","rxSensitivityDbm" to "-120")),
    Example("Fix","10 m • 3 dBd",mapOf("rxAglM" to "10","rxGainDbi" to "5.15","rxSensitivityDbm" to "-120")))
internal val exampleNames=linkedMapOf("txPowerW" to "puterea","txAglM" to "înălțimea antenei","txGainDbi" to "câștigul",
    "rxAglM" to "înălțimea receptorului","rxGainDbi" to "câștigul receptorului","rxSensitivityDbm" to "sensibilitatea receptorului")
internal const val EXAMPLE="Exemplu, nu datele repetorului: "
internal fun exampleNote(keys:Set<String>):String? = exampleNames.filterKeys { it in keys }.values.toList().takeIf { it.isNotEmpty() }
    ?.let { EXAMPLE+it.joinToString(", ")+"." }

internal val bandChips=listOf("2 m" to "145","APRS" to "144.8","70 cm" to "438","23 cm" to "1297")
internal val powerStops=listOf(.1,.5,1.0,2.0,5.0,10.0,15.0,20.0,25.0,30.0,40.0,50.0,75.0,100.0)
internal val heightStops=listOf(1.5,2.0,3.0,5.0,8.0,10.0,12.0,15.0,20.0,25.0,30.0,40.0,50.0,60.0,80.0,100.0,150.0)
internal val radiusStops=listOf(2.0,3.0,5.0,10.0,15.0,20.0,25.0,30.0,40.0,50.0,60.0,80.0)

/** At most 100 cells from the transmitter to the edge, in steps of 50 m. */
internal fun stepFor(radiusM:Int)=maxOf(100,(ceil(radiusM/100.0/50)*50).toInt())
internal fun plain(v:Double)=v.toBigDecimal().stripTrailingZeros().toPlainString()

internal fun nearestStop(stops:List<Double>,v:Double)=stops.indices.minByOrNull { abs(stops[it]-v) } ?: 0

/** A slider over usual values; the field next to it keeps accepting any value. */
internal fun stopSlider(w:PlannerWorkspace,name:String,stops:List<Double>,current:Double?,choose:(Double)->Unit)=SeekBar(w.context).apply {
    contentDescription=name
    max=stops.lastIndex
    progress=current?.let { nearestStop(stops,it) } ?: 0
    progressTintList=ColorStateList.valueOf(w.palette.accent);thumbTintList=progressTintList
    minimumHeight=w.px(44)
    setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar:SeekBar,value:Int,fromUser:Boolean) { if(fromUser) choose(stops[value]) }
        override fun onStartTrackingTouch(bar:SeekBar) {}
        override fun onStopTrackingTouch(bar:SeekBar) {}
    })
}

/** The steps as levels when one direction was calculated, else as margins. [threshold] is sensitivity plus reserve, in dBm. */
internal fun legendRows(unit:String,threshold:Double?):List<String> {
    val base=if(unit=="dB") threshold ?: 0.0 else CoverageLevels.REFERENCE_DBM
    val shown=if(unit=="dB" && threshold==null) "dB peste prag" else "dBm"
    fun n(v:Double)=plain(Math.round(v*10)/10.0).replace('-','−').replace('.',',')
    return CoverageLevels.names.mapIndexed { i,name ->
        val low=n(base+CoverageLevels.steps[i])
        if(i==0) "$name   peste $low $shown" else "$name   $low … ${n(base+CoverageLevels.steps[i-1])} $shown"
    }
}
internal fun legendView(w:PlannerWorkspace,rows:List<String>,below:String):View=w.column().apply {
    fun row(color:Int?,label:String) {
        val line=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
        line.addView(View(context).apply { background=GradientDrawable().apply {
            cornerRadius=w.px(4).toFloat();if(color!=null) setColor(color) else setStroke(w.px(1),w.palette.muted)
        } },LinearLayout.LayoutParams(w.px(30),w.px(14)).apply { marginEnd=w.px(10) })
        line.addView(w.text(label,14f),LinearLayout.LayoutParams(0,-2,1f))
        addView(line)
    }
    addView(w.sectionLabel("Legendă semnal"))
    rows.forEachIndexed { i,s -> row(coverageColors[i],s) }
    row(null,below);row(0xff788391.toInt(),"Fără relief în acest loc")
}

internal fun EditText.decimal()=text.toString().trim().replace(',','.').toDoubleOrNull()
