package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.graphics.*
import android.view.View
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Obstacle
import ro.radioiot.propagation.terrain.UrbanDtmMosaic
import ro.radioiot.propagation.terrain.UrbanProfile
import java.util.Locale

internal fun urbanProfileDialog(host:Activity,a:GeoPoint,b:GeoPoint,initial:Map<String,String>,
                                dtm:UrbanDtmMosaic,items:List<Obstacle>?) {
    val form=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16) }
    fun label(value:String)=form.addView(TextView(host).apply { text=value;setPadding(0,8,0,8) })
    label("Profil vertical eșantionat • 10–2000 m • 20–2000 MHz. Teren, acoperișuri cunoscute și 60% F1 pe axa TX–RX. Nu este verificarea întregului volum Fresnel.")
    label("Datum DTM: "+dtm.datum)
    label("TX / RX: "+initial["tx"]+" / "+initial["rx"]+" m • "+initial["f"]+" MHz")
    val confirm=CheckBox(host).apply {
        text="Confirm datum vertical comun pentru DTM, cotele antenelor și cotele GIS (dacă există)."
        form.addView(this)
    }
    val result=TextView(host).apply { setTextIsSelectable(true);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;form.addView(this) }
    val chart=UrbanProfileChart(host).apply { visibility=View.GONE }
    form.addView(chart,LinearLayout.LayoutParams(-1,(240*host.resources.displayMetrics.density).toInt()))
    val dialog=AlertDialog.Builder(host).setTitle("DTM + clădiri • Fresnel")
        .setView(ScrollView(host).apply { addView(form) }).setPositiveButton("Calculează",null).setNegativeButton("Închide",null).show()
    var worker:Thread?=null
    dialog.setOnDismissListener { worker?.interrupt() }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if(!confirm.isChecked) { result.text="Confirmă mai întâi referința verticală.";return@setOnClickListener }
        val hz:Long;val za:Double;val zb:Double
        try {
            hz=initial.getValue("f").replace(',','.').toBigDecimal().movePointRight(6).longValueExact()
            za=initial.getValue("tx").replace(',','.').toDouble()
            zb=initial.getValue("rx").replace(',','.').toDouble()
        } catch (_:Exception) { result.text="Completează mai întâi frecvența și cotele TX/RX în profilul local.";return@setOnClickListener }
        confirm.isEnabled=false;dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
        result.text="Se calculează profilul…";chart.visibility=View.GONE
        worker=Thread {
            val calculated=runCatching { UrbanProfile.calculate(a,b,za,zb,hz,dtm,items) }
            host.runOnUiThread {
                if(dialog.isShowing && !host.isDestroyed) {
                    confirm.isEnabled=true;dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                    calculated.onSuccess { model ->
                        fun num(v:Double?)=v?.let { "%.2f".format(Locale.ROOT,it) } ?: "necunoscut"
                        result.text=buildString {
                            append("Distanță "+num(model.distanceM)+" m • "+model.samples.size+" probe\n")
                            append("Intersecții amprente clădiri: "+model.buildingSpans+"\n")
                            append("Probe necunoscute: "+model.unknownSamples+"\n")
                            append("Degajare minimă: "+num(model.minimumClearanceM)+" m\n")
                            append("Degajare relativă minimă: "+num(model.minimumFresnelFraction?.times(100))+"% F1\n")
                            model.dominant?.let { append("Punct critic: "+num(it.distanceM)+" m de TX\n") }
                            append("Muchie dominantă echivalentă: "+num(model.knifeEdgeDb)+" dB (condițional)\n")
                            val multi=model.multiEdge
                            append("Muchii echivalente: "+multi.candidateCount+" • selectate "+multi.hits.size+"\n")
                            append("Difracție recursivă experimentală: "+num(multi.lossDb)+" dB\n")
                            if(multi.lossDb==null) append("Stare: "+when(multi.status) {
                                ro.radioiot.propagation.core.MultiEdge.Status.UNKNOWN_PROFILE->"date lipsă"
                                ro.radioiot.propagation.core.MultiEdge.Status.ENDPOINT_BLOCKED->"antenă sub suprafață"
                                ro.radioiot.propagation.core.MultiEdge.Status.GEOMETRY->"geometrie în afara aproximației unghiurilor mici"
                                ro.radioiot.propagation.core.MultiEdge.Status.LIMIT->"limită muchii"
                                ro.radioiot.propagation.core.MultiEdge.Status.AMBIGUOUS->"muchii dominante ambigue"
                                else->"indisponibil"
                            }+"\n")
                            if(!model.gisProvided) append("Strat GIS absent: numai teren.\n")
                            append("GIS posibil incomplet; vegetația intersectată și cotele lipsă blochează estimarea. Muchiile sunt echivalente, nu geometrie 3D. Fără reflexii multiple, volum Fresnel lateral sau nivel RX. Cele două pierderi sunt ALTERNATIVE; nu le însuma și nu le adăuga peste ITM.\n")
                            append("Surse DTM:\n"+model.sources.joinToString("\n").ifEmpty { "nicio probă validă" })
                        }
                        chart.model=model;chart.visibility=View.VISIBLE;chart.invalidate()
                    }.onFailure { result.text="Profil indisponibil. Verifică domeniul, cotele, distanța sau limita GIS (250.000 vârfuri / 2.000 intersecții)." }
                }
            }
        }.also { it.start() }
    }
}

/** Draws in relative elevation coordinates without bridging unknown samples. */
internal class UrbanProfileChart(host:android.content.Context):View(host) {
    var model:UrbanProfile.Result?=null
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val r=model?:return
        val s=r.samples
        val scale=resources.displayMetrics.density
        val l=58*scale;val top=18*scale;val right=width-12*scale;val bottom=height-58*scale
        if(right<=l || bottom<=top)return
        val low=s.minOf { minOf(it.rayM-.6*it.fresnelM,it.terrainM?:it.rayM,it.surfaceM?:it.rayM) }
        val high=s.maxOf { maxOf(it.rayM,it.terrainM?:it.rayM,it.surfaceM?:it.rayM) }
        val margin=((high-low)*.08).coerceAtLeast(.5)
        fun x(d:Double)=l+(right-l)*(d/r.distanceM).toFloat()
        fun y(z:Double)=bottom-(bottom-top)*((z-low+margin)/(high-low+2*margin)).toFloat()
        canvas.drawColor(Color.rgb(17,25,34))
        paint.style=Paint.Style.FILL
        paint.color=Color.rgb(53,45,63)
        for(i in 0 until s.lastIndex) if(s[i].surfaceM==null || s[i+1].surfaceM==null)
            canvas.drawRect(x(s[i].distanceM),top,x(s[i+1].distanceM),bottom,paint)
        paint.color=Color.LTGRAY;paint.textSize=11*scale;paint.strokeWidth=scale
        for(i in 0..4) {
            val z=low-margin+(high-low+2*margin)*i/4
            canvas.drawLine(l,y(z),right,y(z),paint)
            canvas.drawText("%.1f".format(Locale.ROOT,z),2*scale,y(z)-2*scale,paint)
        }
        fun line(color:Int,value:(UrbanProfile.Sample)->Double?) {
            paint.color=color;paint.strokeWidth=2*scale;paint.style=Paint.Style.STROKE
            val path=Path();var started=false
            for(p in s) {
                val z=value(p)
                if(z==null){started=false;continue}
                if(started)path.lineTo(x(p.distanceM),y(z)) else { path.moveTo(x(p.distanceM),y(z));started=true }
            }
            canvas.drawPath(path,paint);paint.style=Paint.Style.FILL
        }
        val terrain=Color.rgb(91,211,149);val roof=Color.rgb(255,174,84);val ray=Color.WHITE;val fresnel=Color.rgb(87,190,255)
        line(terrain){it.terrainM}
        line(roof){it.surfaceM?.takeIf { _ -> it.hasBuilding }}
        line(ray){it.rayM}
        line(fresnel){it.rayM-.6*it.fresnelM}
        // Single-point and very narrow footprints remain visible.
        paint.color=roof;paint.strokeWidth=2*scale
        for(p in s) if(p.hasBuilding && p.surfaceM!=null) canvas.drawPoint(x(p.distanceM),y(p.surfaceM!!),paint)
        paint.color=Color.rgb(255,218,87)
        for(hit in r.multiEdge.hits) canvas.drawCircle(x(hit.distanceM),y(hit.elevationM),3.5f*scale,paint)
        paint.color=Color.LTGRAY;paint.textSize=11*scale
        canvas.drawText("TX 0 m",l,bottom+15*scale,paint)
        val end="RX %.0f m".format(Locale.ROOT,r.distanceM)
        canvas.drawText(end,right-paint.measureText(end),bottom+15*scale,paint)
        fun legend(c:Int,text:String,x:Float,y:Float) {paint.color=c;canvas.drawText(text,x,y,paint)}
        legend(terrain,"DTM",l,bottom+31*scale);legend(roof,"Acoperiș",l+72*scale,bottom+31*scale)
        legend(ray,"Rază TX–RX",l,bottom+46*scale);legend(fresnel,"60% F1",l+100*scale,bottom+46*scale)
        if(right-l>190*scale) legend(Color.rgb(255,218,87),"● Muchie",l+190*scale,bottom+46*scale)
        contentDescription="Profil vertical DTM și clădiri. Fundal violet: date necunoscute. Legendă teren, acoperiș, rază, 60% F1; puncte galbene: muchii selectate."
    }
}
