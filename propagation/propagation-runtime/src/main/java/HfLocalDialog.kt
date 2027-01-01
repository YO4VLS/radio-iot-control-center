package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.core.HfLocal
import ro.radioiot.propagation.core.IonoTrace
import ro.radioiot.propagation.core.IonoTraceReader
import java.util.Locale

/** Explicitly separate from the imported VOACAP statistical reports. */
internal fun Activity.showHfLocal(imported:IonoTrace?=null) {
    val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16) }
    fun label(value:String)=form.addView(TextView(this).apply { text=value;setPadding(0,8,0,4) })
    fun field(title:String,value:String="",numeric:Boolean=false,multi:Boolean=false):EditText {
        label(title)
        return EditText(this).apply {
            hint=title;setText(value)
            inputType=if(numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                else InputType.TYPE_CLASS_TEXT or (if(multi) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            if(multi) minLines=4 else setSingleLine()
            form.addView(this)
        }
    }
    label("Calcul offline • legea secantei pe sferă, dintr-o urmă ionosondă O-mode. Nu este VOACAP și nu estimează absorbția, SNR, LUF sau fiabilitatea.")
    val distance=field("Distanță TX–RX pe sol (km)",numeric=true)
    val elevation=field("Elevație minimă asumată (°)","0",numeric=true)
    val source=field("Stația ionosondă / sursa observației",imported?.source.orEmpty())
    val utc=field("Ora observației UTC (AAAA-LL-ZZT00:00:00Z)",imported?.observedUtc?.toString().orEmpty())
    val samples=field("Perechi MHz,km • frecvență verticală, înălțime virtuală",imported?.samples?.joinToString("\n"){
        "${java.math.BigDecimal.valueOf(it.frequencyMHz).stripTrailingZeros().toPlainString()},${java.math.BigDecimal.valueOf(it.virtualHeightKm).stripTrailingZeros().toPlainString()}"
    }.orEmpty(),multi=true)
    label("Folosește puncte reale de pe aceeași urmă ionogramă, în ordine crescătoare; nu substitui hmF2 (înălțime reală) și nu amesteca ore/stații. Presupunem aceeași ionosferă la fiecare salt.")
    val result=TextView(this).apply {
        typeface=android.graphics.Typeface.MONOSPACE;setTextIsSelectable(true)
        accessibilityLiveRegion=android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        form.addView(this)
    }
    val dialog=AlertDialog.Builder(this).setTitle("HF local • NVIS / skywave")
        .setView(ScrollView(this).apply { addView(form) }).setNegativeButton("Închide",null)
        .setPositiveButton("Calculează",null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        try {
            val raw="RPLIONO1\nSOURCE\t"+source.text.toString().trim()+"\nUTC\t"+utc.text.toString().trim()+
                "\nfrequency_mhz,virtual_height_km\n"+samples.text.toString().trim()+"\n"
            val trace=IonoTraceReader.read(raw.byteInputStream())
            val modes=HfLocal.modes(distance.text.toString().replace(',','.').toDouble(),trace.samples,6,
                elevation.text.toString().replace(',','.').toDouble())
            fun f(v:Double)="%.2f".format(Locale.ROOT,v)
            result.text=buildString {
                append("Anvelopă oblică eșantionată • ${trace.samples.size} puncte\n")
                append("Sursă: ${trace.source}\nUTC: ${trace.observedUtc}\n\n")
                for(mode in modes) {
                    append("${mode.hops} ${if(mode.hops==1) "salt" else "salturi"}: ")
                    val ray=mode.maximum
                    if(ray==null) append("nicio geometrie peste elevația aleasă\n")
                    else {
                        append("${f(ray.obliqueMHz)} MHz • ${mode.eligibleSamples} probe\n")
                        append("  elevație ${f(ray.elevationDeg)}°\n  traseu virtual ${f(ray.virtualPathKm)} km\n")
                        append("  din ${f(ray.sample.frequencyMHz)} MHz / ${f(ray.sample.virtualHeightKm)} km\n")
                    }
                }
                append("\nMaximumul eșantionat nu garantează nici recepția sub el, nici absența altor moduri. O urmă rară poate rata maximumul real. Peste 30 MHz nu se declară disponibilitate HF. Fără refracție detaliată, câmp magnetic, pierderi, variație pe traseu sau predicție în timp.")
                append("\nSHA-256 al intrării locale\n${trace.sha256}")
            }
        } catch (_:Exception) {
            result.text="Date invalide. Verifică data UTC, distanța 1–20015 km, elevația 0–89,9°, frecvențele 0,1–30 MHz strict crescătoare și înălțimile virtuale 70–1000 km. Folosește punct zecimal și virgulă separator în perechi."
        }
    }
}
