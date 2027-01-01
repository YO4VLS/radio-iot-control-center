package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.InputType
import android.view.View
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.HfSeries
import ro.radioiot.propagation.core.IonoSeries
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.ceil

internal class HfSeriesChart(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var result:HfSeries.Result?=null
    private var hop=1
    fun show(model:HfSeries.Result?,hops:Int) {
        require(hops in 1..6)
        result=model;hop=hops;invalidate()
        contentDescription="Observații UTC, $hops salturi; valorile sunt prezentate și numeric sub grafic."
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val d=resources.displayMetrics.density
        val left=55*d;val right=width-16*d;val top=24*d;val bottom=height-34*d
        if(right<=left || bottom<=top)return
        val values=result?.epochs?.mapNotNull{ epoch ->
            epoch.modes[hop-1].maximum?.let { epoch.utc.atOffset(ZoneOffset.UTC).toLocalTime().toSecondOfDay() to it.obliqueMHz }
        }.orEmpty()
        val maximum=maxOf(5.0,ceil((values.maxOfOrNull{it.second}?:0.0)/5.0)*5.0)
        canvas.drawColor(Color.rgb(17,29,43))
        paint.textSize=12*d;paint.strokeWidth=d;paint.color=Color.LTGRAY
        canvas.drawText("MHz",8*d,16*d,paint)
        for(i in 0..4) {
            val y=bottom-(bottom-top)*i/4
            paint.color=Color.rgb(63,80,96)
            canvas.drawLine(left,y,right,y,paint)
            paint.color=Color.LTGRAY
            canvas.drawText("%.1f".format(Locale.ROOT,maximum*i/4),4*d,y+4*d,paint)
            val x=left+(right-left)*i/4
            canvas.drawLine(x,top,x,bottom,paint)
            canvas.drawText("%02d".format(Locale.ROOT,6*i),x-8*d,bottom+17*d,paint)
        }
        paint.color=Color.LTGRAY;canvas.drawText("UTC",left,bottom+31*d,paint)
        paint.color=Color.rgb(72,215,181)
        for((sec,mhz) in values) {
            val x=left+(right-left)*sec/86400f
            val y=bottom-(bottom-top)*(mhz/maximum).toFloat()
            canvas.drawCircle(x,y,4*d,paint)
        }
    }
}

internal fun Activity.showHfSeries(series:IonoSeries) {
    val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16) }
    fun label(value:String)=form.addView(TextView(this).apply { text=value;setPadding(0,8,0,4) })
    fun field(title:String,value:String):EditText {
        label(title)
        return EditText(this).apply {
            hint=title;inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine();setText(value);form.addView(this)
        }
    }
    label("Observații importate, nu prognoză. Anvelopă oblică eșantionată din urme O-mode, fără interpolare în timp.")
    label("Stație: ${series.source}\nZi UTC: ${series.day} • ${series.epochs.size} observații\nDrepturi declarate: ${series.licence}")
    val distance=if(series.station==null)field("Distanță TX–RX (km)","") else null
    val station=series.station
    if(station==null)label("Format fără coordonate stație: reprezentativitatea geografică nu este verificată.")
    else label("Poziție ionosondă declarată: ${station.latitudeDeg}°, ${station.longitudeDeg}°. Introdu capetele traseului și raza asumată pentru aplicabilitatea observației. Raza nu este o distanță de corelație validată.")
    val txLat=if(series.station!=null)field("Latitudine TX (°)","") else null
    val txLon=if(series.station!=null)field("Longitudine TX (°)","") else null
    val rxLat=if(series.station!=null)field("Latitudine RX (°)","") else null
    val rxLon=if(series.station!=null)field("Longitudine RX (°)","") else null
    val radius=if(series.station!=null)field("Rază asumată față de ionosondă (km, 1–3000)","") else null
    val elevation=field("Elevație minimă asumată (°)","0")
    val rights=CheckBox(this).apply {text="Confirm că am dreptul să utilizez aceste observații.";form.addView(this)}
    val hops=Spinner(this).apply {
        adapter=ArrayAdapter(this@showHfSeries,android.R.layout.simple_spinner_dropdown_item,(1..6).map{"$it salt(uri)"})
        form.addView(this)
    }
    val chart=HfSeriesChart(this).apply {form.addView(this,LinearLayout.LayoutParams(-1,(240*resources.displayMetrics.density).toInt()))}
    val report=TextView(this).apply {setTextIsSelectable(true);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;form.addView(this)}
    var model:HfSeries.Result?=null
    var worker:Thread?=null
    fun render() {
        val hop=hops.selectedItemPosition+1
        if(hop !in 1..6)return
        chart.show(model,hop)
        val m=model?:return
        report.text=buildString {
            append("$hop salt(uri) • ${m.epochs.size} observații • %.1f km\n".format(Locale.ROOT,m.distanceKm))
            val assessment=m.assessment
            if(assessment!=null) {
                val mode=assessment.modes[hop-1]
                append("Rază asumată: %.1f km\n".format(Locale.ROOT,assessment.radiusKm))
                for((i,control) in mode.controls.withIndex())append("Control ${i+1}: %.3f°, %.3f° • %.1f km de ionosondă\n".format(Locale.ROOT,control.midpoint.latitudeDeg,control.midpoint.longitudeDeg,control.separationKm))
                if(!mode.withinRadius) {
                    append("Mod exclus: cel puțin un punct de control este în afara razei asumate. Nu se afișează frecvențe.\nSHA-256: ${m.sha256}")
                    return@buildString
                }
                append("Testul geografic trece, fără a garanta ionosferă identică.\n")
            } else append("Fără verificarea poziției ionosondei.\n")
            for(epoch in m.epochs) {
                val mode=epoch.modes[hop-1]
                append(epoch.utc.atOffset(ZoneOffset.UTC).toLocalTime().toString()+" UTC • ")
                val ray=mode.maximum
                if(ray==null)append("geometrie neeligibilă")
                else append("%.2f MHz • %.1f° • %d/%d puncte".format(Locale.ROOT,ray.obliqueMHz,ray.elevationDeg,mode.eligibleSamples,epoch.samples))
                append("\n")
            }
            append("\nPunctele nu sunt conectate: orele fără date rămân necunoscute. Maximumul eșantionat nu garantează recepția. Fără LUF, absorbție, SNR, fiabilitate sau prognoză; aceeași urmă este asumată la toate salturile.\nSHA-256: ${m.sha256}")
        }
    }
    hops.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long)=render()
        override fun onNothingSelected(parent:AdapterView<*>?) {}
    }
    val dialog=AlertDialog.Builder(this).setTitle("HF • evoluție observată UTC")
        .setView(ScrollView(this).apply{addView(form)}).setNegativeButton("Închide",null)
        .setPositiveButton("Calculează",null).show()
    val button=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    button.isEnabled=rights.isChecked
    rights.setOnCheckedChangeListener{_,checked->button.isEnabled=checked && worker==null}
    dialog.setOnDismissListener{worker?.interrupt()}
    button.setOnClickListener {
        fun number(field:EditText?)=field?.text?.toString()?.replace(',','.')?.toDoubleOrNull()
        val km=number(distance);val deg=number(elevation)
        val a=number(txLat);val b=number(txLon);val c=number(rxLat);val d=number(rxLon);val limit=number(radius)
        val geoOk=a!=null && a in -90.0..90.0 && b!=null && b in -180.0..180.0 &&
            c!=null && c in -90.0..90.0 && d!=null && d in -180.0..180.0 && limit!=null && limit in 1.0..3000.0
        val pathOk=if(station==null)km!=null && km in 1.0..(Math.PI*6371.0088) else geoOk
        if(deg==null || deg !in 0.0..89.9 || !pathOk || !rights.isChecked) {
            report.text="Verifică distanța sau coordonatele și raza, elevația (0–89,9°) și drepturile de utilizare."
        } else {
            button.isEnabled=false;model=null;render();report.text="Se calculează…"
            worker=Thread {
                val result=runCatching{
                    if(station==null)HfSeries.calculate(series,requireNotNull(km),deg)
                    else HfSeries.calculateForPath(series,GeoPoint(requireNotNull(a),requireNotNull(b)),
                        GeoPoint(requireNotNull(c),requireNotNull(d)),requireNotNull(limit),deg)
                }
                runOnUiThread {
                    worker=null
                    if(dialog.isShowing && !isDestroyed && !isFinishing) {
                        button.isEnabled=rights.isChecked
                        model=result.getOrNull()
                        if(model==null) report.text="Calcul nereușit. Verifică traseul (min. 1 km; antipodal exclus), raza și datele." else render()
                    }
                }
            }.also{it.start()}
        }
    }
}
