package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import ro.radioiot.propagation.terrain.FieldCalibration
import ro.radioiot.propagation.terrain.Grid
import java.util.Locale

internal data class CalibrationPreview(val grid:Grid,val hz:Long,val result:FieldCalibration.Result,
                                       val original:List<Double?>,val corrected:List<Double?>?) {
    private fun fmt(v:Double)=String.format(Locale.ROOT,"%.2f",v)
    val summary get()=buildString {
        append("ITM + offset local • $hz Hz • pas ${grid.stepM} m\n")
        append("Calibrare: ${result.trainingSamples} măsurători în ${result.trainingCells} celule; ${result.trainingRejected} excluse\n")
        append("Verificare: ${result.validationSamples} măsurători în ${result.validationCells} celule; ${result.validationRejected} excluse\n")
        append("Offset median propus: ${String.format(Locale.ROOT,"%+.2f",result.offsetDb)} dB\n")
        append("Set de verificare • mediană pe celulă\n")
        append("Bias: ${fmt(result.before.bias)} → ${fmt(result.after.bias)} dB\n")
        append("Eroare absolută medie: ${fmt(result.before.mae)} → ${fmt(result.after.mae)} dB\n")
        append("P90 eroare absolută: ${fmt(result.before.p90)} → ${fmt(result.after.p90)} dB\n")
        append(if(result.accepted) "Prag experimental trecut; previzualizare disponibilă." else "Corecția nu trece verificarea; nu se aplică.")
        append("\nCelulele sunt distincte; independența campaniilor și configurația RF sunt responsabilitatea operatorului. Nu este o garanție de precizie. Proiectul original rămâne nemodificat.")
    }
    fun show(activity:Activity) {
        val fixed=corrected
        val content=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16) }
        content.addView(TextView(activity).apply { text=summary; textSize=14f })
        if(fixed!=null) {
            val image=Bitmap.createBitmap(IntArray(fixed.size){ i ->
                if(fixed[i]!=null) coverageColor(fixed[i]!!,false) else if(grid.range(i)<=1000 || grid.range(i)>grid.radiusM) 0 else 0xff536071.toInt()
            },grid.side,grid.side,Bitmap.Config.ARGB_8888)
            val detail=TextView(activity).apply { text="Atinge o celulă pentru ITM și estimarea corectată." }
            content.addView(ResultMapPanel(activity,grid,image,allowOnline=false) { x,y ->
                val col=(x*grid.side).toInt().coerceIn(0,grid.side-1)
                val row=(y*grid.side).toInt().coerceIn(0,grid.side-1)
                val i=row*grid.side+col
                detail.text="ITM: ${original[i]?.let { fmt(it)+ " dBm" } ?: "—"} • ITM+offset: ${fixed[i]?.let { fmt(it)+" dBm" } ?: "—"}"
            })
            content.addView(TextView(activity).apply { text="ITM + offset (dBm): verde ≥−90; albastru ≥−100; galben ≥−110; roz sub −110; gri fără date sau avertisment ITM." })
            content.addView(detail)
        }
        AlertDialog.Builder(activity).setTitle("Calibrare RF experimentală")
            .setView(ScrollView(activity).apply { addView(content) }).setPositiveButton("Închide",null).show()
    }
}
