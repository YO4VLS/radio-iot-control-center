package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.widget.*
import ro.radioiot.propagation.core.ScaledF2Series
import ro.radioiot.propagation.core.ScaledF2
import java.time.ZoneOffset
import java.util.Locale

internal fun Activity.showHfScaled(series:ScaledF2Series) {
    val form=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16)}
    fun label(value:String)=form.addView(TextView(this).apply{text=value;setTextIsSelectable(true);setPadding(0,8,0,4)})
    label("Parametri ionosondă scalați • observații istorice, nu prognoză.")
    label("Sursă: ${series.source}\nStație: ${series.station.latitudeDeg}°, ${series.station.longitudeDeg}°\nZi UTC: ${series.day}\nDrepturi declarate: ${series.licence}")
    label("foF2: frecvență critică verticală F2 (O-mode). MUF(3000)F2 = foF2 × M(3000)F2; numai referința standard de 3000 km, nu o cale TX–RX calculată.")
    val rights=CheckBox(this).apply{text="Confirm dreptul de utilizare și că valorile sunt observații scalate, nu predicții.";form.addView(this)}
    val report=TextView(this).apply{setTextIsSelectable(true);setPadding(0,8,0,8);form.addView(this)}
    fun f(x:Double?)=x?.let{"%.2f".format(Locale.ROOT,it)}?:"—"
    rights.setOnCheckedChangeListener{_,checked->
        report.text=if(!checked)"" else buildString {
            append("UTC • foF2 MHz • M(3000)F2 • MUF(3000) MHz • calitate declarată\n")
            for(row in series.rows) {
                val quality=when(row.quality){ScaledF2.Quality.MANUAL->"manual";ScaledF2.Quality.AUTO->"automat";ScaledF2.Quality.UNKNOWN->"necunoscut"}
                append("${row.utc.atOffset(ZoneOffset.UTC).toLocalTime()} • ${f(row.foF2MHz)} • ${f(row.m3000F2)} • ${f(row.muf3000MHz)} • $quality\n")
            }
            append("\n— = lipsă. Fără interpolare sau completare de valori. Nu garantează recepția, nu calculează NVIS sau MUF pentru o distanță arbitrară, LUF, SNR ori fiabilitate.\nSHA-256: ${series.sha256}")
        }
    }
    AlertDialog.Builder(this).setTitle("HF • parametri scalați F2").setView(ScrollView(this).apply{addView(form)}).setPositiveButton("Închide",null).show()
}
