package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.DoubleReflection
import ro.radioiot.propagation.core.CoherentRays
import ro.radioiot.propagation.core.Reflection
import ro.radioiot.propagation.core.PolarizedReflection
import ro.radioiot.propagation.terrain.UrbanDtm
import ro.radioiot.propagation.terrain.UrbanDtmMosaic
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal data class DoubleTerrain(val datum:String,val legs:List<UrbanDtm.Screen>) {
    val clear get()=legs.size==3 && legs.all { it.missing==0 && (it.minimumM?:Double.NEGATIVE_INFINITY)>0 }
}
internal fun screenDouble(dtm:UrbanDtmMosaic,tx:GeoPoint,rx:GeoPoint,txZ:Double,rxZ:Double,c:DoubleReflection.Candidate):DoubleTerrain {
    val points=listOf(tx,c.bounce1,c.bounce2,rx)
    val z=listOf(txZ,c.geometry.first.z,c.geometry.second.z,rxZ)
    return DoubleTerrain(dtm.datum,(0..2).map{dtm.screen(points[it],points[it+1],z[it],z[it+1])})
}
internal data class DoubleRadio(val hz:Long,val mode:Int,val loss1:Double?,val loss2:Double?,
                                val material1:DoubleReflection.Material?,val material2:DoubleReflection.Material?,
                                val eirp:Double?,val rx:Double?,val txAxis:PolarizedReflection.Axis?=null,val rxAxis:PolarizedReflection.Axis?=null) {
    init {
        require(hz in 20000000L..2000000000L && mode in 0..4 && (eirp==null)==(rx==null))
        require(eirp==null || eirp in -150.0..150.0)
        require(rx==null || rx in -100.0..100.0)
        if(mode==1)require(loss1!=null && loss1 in 0.0..300.0 && loss2!=null && loss2 in 0.0..300.0)
        if(mode>=2)require(material1!=null && material2!=null)
        if(mode==4)require(txAxis!=null && rxAxis!=null)
    }
    fun vector(c:DoubleReflection.Candidate):PolarizedReflection.Result?=if(mode==4)
        c.geometry.vectorTransfer(hz,requireNotNull(material1),requireNotNull(material2),requireNotNull(txAxis),requireNotNull(rxAxis))else null
    fun loss(c:DoubleReflection.Candidate):Double?=when(mode) {
        0 -> null
        1 -> requireNotNull(loss1)+requireNotNull(loss2)
        4 -> vector(c)?.lossDb
        else -> c.geometry.materialLossDb(hz,requireNotNull(material1),requireNotNull(material2),
            if(mode==2)Reflection.Polarization.TE else Reflection.Polarization.TM)
    }
    fun level(c:DoubleReflection.Candidate,dtm:DoubleTerrain?):Double? {
        val l=loss(c)?:return null
        if(l>600 || eirp==null || rx==null || dtm?.clear!=true ||
            c.obstruction!=Reflection.Obstruction.NONE_REPORTED || !c.geometry.footprintFits(hz) ||
            !c.geometry.farFieldScreen(hz))return null
        return DoubleReflection.levelDbm(hz,c.geometry,eirp,rx,l)
    }
}
private fun f(v:Double)="%.2f".format(Locale.ROOT,v)
internal fun doubleState(c:DoubleReflection.Candidate,radio:DoubleRadio,dtm:DoubleTerrain?):String=when {
    c.obstruction==Reflection.Obstruction.VOLUME -> "Intersecție cu volum GIS"
    c.obstruction==Reflection.Obstruction.UNKNOWN_HEIGHT -> "Obstacole fără cote"
    !c.geometry.farFieldScreen(radio.hz) -> "Segment sub 10 lungimi de undă"
    !c.geometry.footprintFits(radio.hz) -> "Fațadă prea mică (test F1)"
    dtm==null -> "DTM neverificat"
    dtm.legs.any{it.missing>0} -> "DTM incomplet"
    !dtm.clear -> "Teren DTM neeliberat"
    radio.mode in 2..3 && !c.geometry.sharedPolarizationPlane -> "Polarizare mixtă: pierderea scalară indisponibilă"
    radio.mode==4 && radio.vector(c)==null -> "Axă de polarizare degenerată sau geometrie incompatibilă"
    radio.mode==4 && radio.vector(c)?.lossDb==null -> "Transfer vectorial aproape nul; fără nivel numeric"
    else -> "Centru rază liber în datele GIS/DTM eșantionate"
}
internal fun doubleReport(c:DoubleReflection.Candidate,scene:DoubleReflection.Scene,radio:DoubleRadio,dtm:DoubleTerrain?):String=buildString {
    val g=c.geometry
    append(doubleState(c,radio,dtm))
    append("\nTraseu TX → R1 → R2 → RX: "+g.legsM.joinToString(" + "){f(it)}+" = "+f(g.pathM)+" m")
    append("\nExces geometric: ${f((g.pathM-scene.directM).coerceAtLeast(0.0))} m")
    append(" • ${f((g.pathM-scene.directM).coerceAtLeast(0.0)/299792458*1e9)} ns")
    for((i,hit) in listOf(g.first,g.second).withIndex()){
        val p=if(i==0)c.bounce1 else c.bounce2
        append("\nR${i+1}: %.6f°, %.6f°".format(Locale.ROOT,p.latitudeDeg,p.longitudeDeg))
        append(" • cotă ${f(hit.z)} m • incidență ${f(hit.incidenceDeg)}° • margine ${f(hit.clearanceM)} m")
    }
    append("\nTest F1 în traseul desfășurat: "+if(g.footprintFits(radio.hz))"trece" else "nu trece")
    append("\nTest lungime minimă segmente: "+if(g.farFieldScreen(radio.hz))"trece" else "nu trece")
    for(i in 0..2)append("\nSegment ${i+1}: "+when(c.legs[i]){
        Reflection.Obstruction.VOLUME -> "volum GIS"
        Reflection.Obstruction.UNKNOWN_HEIGHT -> "cotă necunoscută"
        else -> "fără intersecții GIS raportate"
    })
    if(dtm!=null) {
        append("\nDTM datum: ${dtm.datum}")
        for((i,s) in dtm.legs.withIndex())append("\nSegment ${i+1}: ${s.samples} probe; ${s.missing} lipsă; minim ${s.minimumM?.let{f(it)+" m"}?:"necunoscut"}")
        append("\nSHA zone: "+dtm.legs.flatMap{it.sources}.distinct().joinToString(", "))
    } else append("\nDTM nescreenat: puterea nu se calculează.")
    val loss=radio.loss(c)
    append("\nPierdere la două reflexii: "+(loss?.let{f(it)+" dB"}?:"necalculată"))
    if(radio.mode in 2..3 && !g.sharedPolarizationPlane) append(" — nu se pot înmulți coeficienții TE/TM fără transformarea vectorială a polarizării.")
    if(radio.mode==4) {
        append("\nPolarizare vectorială • axe TX/RX declarate")
        val v=radio.vector(c)
        if(v==null)append("\nAxă degenerată sau geometrie incompatibilă.")
        else {
            append("\nCoeficient complex RX: %.6f %+.6fj".format(Locale.ROOT,v.transfer.re,v.transfer.im))
            append("\nPutere reflectată înaintea proiecției RX: %.6f".format(Locale.ROOT,v.outgoingPower))
            append("\nEficiență proiecție RX: "+(v.polarizationEfficiency?.let{f(100*it)+"%"}?:"nedefinită"))
            append("\nFază material/polarizare: "+(v.transfer.phaseDeg?.takeIf{v.lossDb!=null}?.let{f(it)+"°"}?:"nedefinită numeric")+" (fără faza de propagare)")
        }
    }
    append("\nRX pe această singură rază: "+(radio.level(c,dtm)?.let{f(it)+" dBm (condițional)"}?:"necalculat"))
    append("\n\nModel specular local, exact două reflexii, fără interferență, difracție pe margini, transmisie, împrăștiere, rugozitate sau verificarea Fresnel pe teren. Cotele, materialul și câștigurile sunt declarate. Nu modifică ITM și nu reprezintă o hartă de acoperire.")
}
internal fun modeledRays(scene:DoubleReflection.Scene,radio:DoubleRadio,checks:Map<DoubleReflection.Candidate,DoubleTerrain>):List<CoherentRays.Ray> {
    if(radio.mode!=4)return emptyList()
    return scene.candidates.mapNotNull{c->
        if(checks[c]?.clear!=true || c.obstruction!=Reflection.Obstruction.NONE_REPORTED ||
            !c.geometry.footprintFits(radio.hz) || !c.geometry.farFieldScreen(radio.hz))null
        else radio.vector(c)?.let{CoherentRays.Ray(c.geometry.pathM,it.transfer)}
    }
}
private fun doubleMultipathDialog(host:Activity,scene:DoubleReflection.Scene,radio:DoubleRadio,checks:Map<DoubleReflection.Candidate,DoubleTerrain>) {
    val rays=modeledRays(scene,radio,checks)
    val context="Raze duble eligibile: ${rays.size}/${scene.candidates.size} verificate; ${scene.candidateCount-scene.candidates.size} neverificate. Numai subsetul modelat, fără rază directă, reflexii simple, difracție sau alte căi."
    val r=if(rays.size>=2)CoherentRays.calculate(radio.hz,rays)else null
    if(r==null){
        AlertDialog.Builder(host).setTitle("Interferență • experimental").setMessage(context+"\nSunt necesare minimum două raze eligibile și cel puțin un transfer nenul.").setPositiveButton("Închide",null).show()
        return
    }
    fun gain(db:Double?)=db?.let{f(it)+" dB"}?:"nul (fără limită inferioară finită)"
    val form=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16)}
    fun label(value:String)=form.addView(TextView(host).apply{text=value;setPadding(0,8,0,4)})
    label(context)
    label("Câștig de cale, fără câștigurile antenelor:\nSumă puteri (faze independente): ${gain(r.incoherentGainDb)}\nInterval posibil la faze arbitrare: ${gain(r.minimumGainDb)} … ${gain(r.maximumGainDb)}")
    if(radio.eirp!=null && radio.rx!=null) {
        val offset=radio.eirp+radio.rx
        label("RX condițional pentru subset: ${f(offset+r.incoherentGainDb)} dBm (sumă puteri); plafon ${f(offset+r.maximumGainDb)} dBm.")
    }
    label("Interval întârzieri geometrice: ${f(r.delaySpanNs)} ns; dispersie RMS ponderată cu puterea: ${f(r.rmsDelayNs)} ns. Fără întârzierea materialelor sau a echipamentului.")
    label("Pentru faza coerentă nominală declară o limită de eroare relativă a drumurilor ≤ ${"%.5f".format(Locale.ROOT,r.wavelengthM/16)} m. GIS și DTM nu certifică această precizie.")
    val error=EditText(host).apply{hint="Eroare relativă maximă (m)";inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;setSingleLine();form.addView(this)}
    val confirm=CheckBox(host).apply{text="Confirm ipoteza semnal îngust, sursă comună, câștiguri și faze antene identice pentru direcții, eroare declarată.";form.addView(this)}
    val nominal=TextView(host).apply{text="Fază nominală neafișată.";form.addView(this)}
    form.addView(Button(host).apply{text="Verifică ipoteza de fază";setOnClickListener{
        val bound=error.text.toString().trim().replace(',','.').toDoubleOrNull()
        val accepted=confirm.isChecked && bound!=null && bound.isFinite() && bound in 0.0..r.wavelengthM/16
        nominal.text=if(!accepted)"Fază nominală neafișată: condițiile nu sunt îndeplinite."
        else "Sumă coerentă nominală (ipoteză nevalidată): "+gain(r.nominalIfPrecise(bound))
    }})
    label("Componente (întârziere față de drumul minim; câștig individual):\n"+r.components.mapIndexed{i,c->"${i+1}: ${f(c.delayNs)} ns • ${gain(c.powerGainDb)}"}.joinToString("\n"))
    label("Intervalul nu este o predicție de acoperire sau o măsurare. Nicio sumă cu ITM; materialele sunt aceleași ipoteze pe ordinea reflexiilor.")
    AlertDialog.Builder(host).setTitle("Interferență • raze duble").setView(ScrollView(host).apply{addView(form)})
        .setPositiveButton("Închide",null).show()
}
internal fun doubleReflectionDialog(host:Activity,tx:GeoPoint,rx:GeoPoint,layer:LocalMap,initial:Map<String,String>,
                                    showOnMap:((DoubleReflection.Candidate)->Unit)?,urbanDtm:UrbanDtmMosaic?) {
    val form=LinearLayout(host).apply{orientation=LinearLayout.VERTICAL;setPadding(24,16,24,16)}
    fun label(value:String)=form.addView(TextView(host).apply{text=value;setPadding(0,8,0,4)})
    val fields=linkedMapOf<String,EditText>()
    fun field(key:String,title:String,value:String=initial[key].orEmpty()) {
        label(title);fields[key]=EditText(host).apply {
            hint=title;inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine();setText(value);form.addView(this)
        }
    }
    label("Fațade verticale GIS • două reflexii • 20–2000 MHz. Cotele base_m/top_m trebuie să fie absolute și explicite.")
    label("Strat: ${layer.description}")
    field("f","Frecvență MHz");field("tx","Cotă absolută TX (m)");field("rx","Cotă absolută RX (m)")
    field("range","Lungime maximă totală (50–2000 m)","500")
    val confirm=CheckBox(host).apply{text="Confirm același datum vertical TX/RX și GIS.";form.addView(this)}
    val useDtm=CheckBox(host).apply{text="Verifică toate cele trei segmente în DTM; confirm același datum.";isEnabled=urbanDtm!=null;form.addView(this)}
    label(urbanDtm?.let{it.description+" • "+it.datum}?:"DTM indisponibil: doar geometrie și pierdere, fără dBm.")
    val mode=Spinner(host).apply {
        adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,listOf("Doar geometrie","Pierderi manuale R1 și R2","Materiale declarate • TE","Materiale declarate • TM","Materiale • polarizare vectorială"))
        form.addView(this)
    }
    label("Pierderile și materialele sunt ipoteze explicite pentru prima și a doua reflexie a fiecărei raze, nu proprietăți descoperite din GIS.")
    field("l1","R1 pierdere dB","");field("l2","R2 pierdere dB","")
    field("e1","R1 permitivitate relativă","");field("s1","R1 conductivitate S/m","")
    field("e2","R2 permitivitate relativă","");field("s2","R2 conductivitate S/m","")
    label("Mod vectorial: axe liniare ENU, azimut 0° nord/90° est, elevație 0° orizontal/90° vertical. Proiecția transversală este normalizată; câștigurile direcționale sunt separate.")
    field("taz","Azimut axă TX (°)","0");field("tel","Elevație axă TX (°)","90")
    field("raz","Azimut axă RX (°)","0");field("rel","Elevație axă RX (°)","90")
    label("Pentru dBm: confirmă DTM și câștigurile în direcțiile razei (aceeași ipoteză pentru toți candidații).")
    field("eirp","EIRP către R1 (dBm), opțional","");field("gain","Câștig RX spre R2 minus cablu (dB), opțional","")
    val status=TextView(host).apply{form.addView(this)}
    val dialog=AlertDialog.Builder(host).setTitle("Reflexii duble • experimental").setView(ScrollView(host).apply{addView(form)})
        .setNegativeButton("Închide",null).setPositiveButton("Calculează",null).show()
    val button=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
    val worker=Executors.newSingleThreadExecutor();var job:Future<*>?=null
    dialog.setOnDismissListener{job?.cancel(true);worker.shutdownNow()}
    button.setOnClickListener {
        try {
            require(confirm.isChecked)
            fun value(k:String)=fields.getValue(k).text.toString().trim().replace(',','.')
            fun n(k:String)=value(k).toDouble().also{require(it.isFinite())}
            fun optional(k:String)=value(k).takeIf{it.isNotEmpty()}?.let{n(k)}
            val hz=value("f").toBigDecimal().movePointRight(6).longValueExact()
            val m=mode.selectedItemPosition;val txZ=n("tx");val rxZ=n("rx");val range=n("range")
            require(range in 50.0..2000.0)
            val radio=DoubleRadio(hz,m,if(m==1)n("l1")else null,if(m==1)n("l2")else null,
                if(m>=2)DoubleReflection.Material(n("e1"),n("s1"))else null,
                if(m>=2)DoubleReflection.Material(n("e2"),n("s2"))else null,
                if(m==0)null else optional("eirp"),if(m==0)null else optional("gain"),
                if(m==4)PolarizedReflection.Axis(n("taz"),n("tel"))else null,
                if(m==4)PolarizedReflection.Axis(n("raz"),n("rel"))else null)
            val terrain=urbanDtm?.takeIf{useDtm.isChecked}
            button.isEnabled=false;status.text="Se verifică perechile de fațade și segmentele…"
            job=worker.submit {
                val result=runCatching {
                    val scene=DoubleReflection.scan(tx,rx,txZ,rxZ,layer.clutter,range)
                    scene to if(terrain==null)emptyMap() else scene.candidates.associateWith{
                        if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
                        screenDouble(terrain,tx,rx,txZ,rxZ,it)
                    }
                }
                host.runOnUiThread {
                    if(!dialog.isShowing || host.isDestroyed || host.isFinishing)return@runOnUiThread
                    button.isEnabled=true
                    result.onSuccess{(scene,checks)->
                        status.text="${scene.candidates.size}/${scene.candidateCount} raze verificate • ${scene.wallCount} fațade candidate • ${scene.unknownBuildings} clădiri fără cote."
                        if(scene.candidates.isEmpty())status.append("\nNu s-au găsit raze în domeniul selectat; nu dovedește absența lor în realitate.")
                        else {
                            val entries=scene.candidates.mapIndexed{i,c->
                                "${i+1}. ${f(c.geometry.pathM)} m • ${doubleState(c,radio,checks[c])}\n"+(radio.level(c,checks[c])?.let{f(it)+" dBm condițional"}?:"RX necalculat")
                            }.toTypedArray()
                            val summary=AlertDialog.Builder(host).setTitle("Reflexii duble • după lungime").setItems(entries){_,i->
                                val c=scene.candidates[i]
                                val details=AlertDialog.Builder(host).setTitle("Traseu ${i+1}").setMessage(doubleReport(c,scene,radio,checks[c])).setNegativeButton("Închide",null)
                                if(showOnMap!=null)details.setPositiveButton("Arată pe hartă"){_,_->dialog.dismiss();showOnMap(c)}
                                details.show()
                            }.setNegativeButton("Închide",null)
                            if(radio.mode==4)summary.setNeutralButton("Interferență"){_,_->doubleMultipathDialog(host,scene,radio,checks)}
                            summary.show()
                        }
                    }.onFailure{
                        status.text=when(it.message){
                            "SCENE_LIMIT","WALL_LIMIT" -> "Scenă prea densă. Redu lungimea maximă sau importă o zonă locală mai mică."
                            else -> "Calcul nereușit. Verifică pozițiile, cotele și lungimea selectată."
                        }
                    }
                }
            }
        } catch(_:Exception){status.text="Verifică toate câmpurile, datum-ul, frecvența și modul de pierdere."}
    }
}
