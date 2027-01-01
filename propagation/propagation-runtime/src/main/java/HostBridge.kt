package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.api.RepeaterSpec
import ro.radioiot.propagation.core.Radio
import ro.radioiot.propagation.runtime.PropagationRuntime
import ro.radioiot.propagation.ui.LabView
import ro.radioiot.propagation.ui.PlannerWorkspace
import java.util.Locale

internal fun labTheme()=if(PropagationRuntime.host?.light==true) android.R.style.Theme_Material_Light_NoActionBar
    else android.R.style.Theme_Material_NoActionBar

internal fun hostWorkspace(c:Context)=PropagationRuntime.host?.let { PlannerWorkspace(c,it.palette(),it.title,it.subtitle) } ?: PlannerWorkspace(c)

internal fun hostLabView(c:Context)=PropagationRuntime.host?.palette()?.let { LabView(c,it.canvas,it.accent) } ?: LabView(c)

/** Exact decimal MHz, as the form reads it back to whole Hz. */
internal fun megahertz(hz:Long):String=hz.toBigDecimal().movePointLeft(6).stripTrailingZeros().toPlainString()

internal fun pointState(p:GeoPoint)=Bundle().apply { putDouble("lat",p.latitudeDeg);putDouble("lon",p.longitudeDeg) }.repeaterRadius()

/** Large enough for a repeater; the planner alone starts with a small map. */
private fun Bundle.repeaterRadius()=apply { putInt("radius",30000);putInt("step",stepFor(30000)) }

/** Only what the site states goes in the form. An unknown value is absent, so its field stays empty and the calculation asks for it. */
internal fun siteState(s:RepeaterSpec):Bundle=pointState(s.site).apply {
    val out=s.downlinkHz;val back=s.uplinkHz
    // Coverage of the output first; the input needs the data of the user station too, so it is asked for explicitly.
    putBoolean("both",false)
    putBundle("draft",Bundle().apply {
        out?.let { putString("mhz",megahertz(it)) }
        back?.let { putString("returnMHz",megahertz(it)) }
        s.txPowerW?.let { putString("txPowerW",it.toString()) }
        s.antennaAglM?.let { putString("txAglM",it.toString()) }
        s.rxSensitivityDbm?.let { putString("uprxSensitivityDbm",it.toString()) }
    })
}

internal fun siteNote(s:RepeaterSpec):String {
    val near=s.site.horizontalAccuracyM?.takeIf { it>0 }?.let {
        "Poziția din listă este aproximativă (circa ${if(it>=1000) "%.0f km".format(Locale.ROOT,it/1000) else "%.0f m".format(Locale.ROOT,it)}). Mută TX pe amplasamentul real: relieful de sub antenă schimbă rezultatul."
    }
    val missing=listOfNotNull("puterea".takeIf { s.txPowerW==null },"înălțimea antenei".takeIf { s.antennaAglM==null },
        "sensibilitatea".takeIf { s.rxSensitivityDbm==null })
    return listOfNotNull(s.id,s.source?.let { "Sursă: $it" },near,
        if(missing.isEmpty()) null else "Lista nu dă "+missing.joinToString(", ")+". Le completezi tu.").joinToString("\n")
}

internal fun calculationFailure(e:Throwable)=when(e) {
    is OutOfMemoryError -> "Memorie insuficientă. Micșorează raza sau mărește pasul."
    is LinkageError -> "Motorul ITM nu este disponibil pe acest telefon."
    else -> "Calcul indisponibil. Verifică poziția și parametrii."
}

internal fun nearest(from:GeoPoint,sites:List<RepeaterSpec>,words:String):List<Pair<RepeaterSpec,Double>> {
    fun flat(s:String)=java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).replace(',','.')
    val asked=flat(words).split(' ').filter { it.isNotBlank() }
    return sites.filter { s -> val text=flat(s.id+" "+s.downlinkHz?.let(::megahertz).orEmpty());asked.all { it in text } }
        .map { it to Radio.distance(from,it.site) }.sortedBy { it.second }
}

internal fun Activity.chooseSite(from:GeoPoint,sites:List<RepeaterSpec>,choose:(RepeaterSpec)->Unit) {
    if(sites.isEmpty()) { AlertDialog.Builder(this).setTitle("Repetoare").setMessage("Lista este goală.").setPositiveButton("Închide",null).show();return }
    val pad=(14*resources.displayMetrics.density).toInt()
    val field=EditText(this).apply { hint="Indicativ, loc sau frecvență";setSingleLine(true) }
    val list=ListView(this);val count=TextView(this)
    var shown=emptyList<Pair<RepeaterSpec,Double>>()
    fun fill() {
        shown=nearest(from,sites,field.text.toString())
        count.text="${shown.size} stații • cele mai apropiate de TX întâi"
        list.adapter=ArrayAdapter(this,android.R.layout.simple_list_item_1,shown.map { (s,m) ->
            s.id+"\n"+listOfNotNull(s.downlinkHz?.let { megahertz(it)+" MHz" },"%.0f km".format(Locale.ROOT,m/1000)).joinToString(" • ") })
    }
    field.addTextChangedListener(object:TextWatcher {
        override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
        override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int) {}
        override fun afterTextChanged(s:Editable?) { fill() }
    })
    fill()
    val form=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;setPadding(pad,pad/2,pad,0)
        addView(field);addView(count);addView(list,LinearLayout.LayoutParams(-1,0,1f)) }
    val box=AlertDialog.Builder(this).setTitle("Alege repetorul").setView(form).setNegativeButton("Renunță",null).show()
    list.setOnItemClickListener { _,_,i,_ -> box.dismiss();choose(shown[i].first) }
}
