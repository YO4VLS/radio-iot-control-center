package ro.radioiot.propagationlab

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Reflection
import ro.radioiot.propagation.terrain.UrbanDtm
import ro.radioiot.propagation.terrain.UrbanDtmMosaic
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal data class DtmRayCheck(val datum:String,val first:UrbanDtm.Screen,val second:UrbanDtm.Screen) {
    val missing get()=first.missing+second.missing
    val clear get()=first.minimumM!=null && second.minimumM!=null &&
        requireNotNull(first.minimumM)>0 && requireNotNull(second.minimumM)>0
}
internal fun screenReflection(dtm:UrbanDtmMosaic,tx:GeoPoint,rx:GeoPoint,txZ:Double,rxZ:Double,c:Reflection.Candidate):DtmRayCheck =
    DtmRayCheck(dtm.datum,dtm.screen(tx,c.bounce,txZ,c.geometry.bounceZ),
        dtm.screen(c.bounce,rx,c.geometry.bounceZ,rxZ))

internal data class ReflectionRadio(val hz:Long,val eirp:Double?,val rxGain:Double?,val mode:Int,
                                    val manualLoss:Double?,val epsilon:Double?,val sigma:Double?) {
    init {
        require(hz in 20000000L..2000000000L && mode in 0..3)
        require((eirp==null)==(rxGain==null))
        require(eirp==null || eirp in -150.0..150.0)
        require(rxGain==null || rxGain in -100.0..100.0)
        if(mode==1) require(manualLoss!=null && manualLoss in 0.0..300.0)
        if(mode>=2) require(epsilon!=null && sigma!=null && epsilon in 1.0..100.0 && sigma in 0.0..100.0)
    }
    fun loss(c:Reflection.Candidate):Double?=when(mode) {
        0 -> null
        1 -> manualLoss
        else -> Reflection.lossDb(Reflection.powerFraction(hz,c.geometry.cosIncidence,requireNotNull(epsilon),
            requireNotNull(sigma),if(mode==2) Reflection.Polarization.TE else Reflection.Polarization.TM))
    }
    fun level(c:Reflection.Candidate,dtm:DtmRayCheck?=null):Double? {
        val l=loss(c) ?: return null
        if(l>300 || eirp==null || rxGain==null || c.obstruction!=Reflection.Obstruction.NONE_REPORTED ||
            !c.geometry.footprintFits(hz) || !c.geometry.farFieldScreen(hz) || (dtm!=null && !dtm.clear)) return null
        return Reflection.levelDbm(hz,c.geometry,eirp,rxGain,l)
    }
}
private fun f(v:Double)=String.format(Locale.ROOT,"%.2f",v)
internal fun reflectionState(c:Reflection.Candidate,hz:Long,dtm:DtmRayCheck?=null):String=when(c.obstruction) {
    Reflection.Obstruction.VOLUME -> "Intersecție cu volum GIS"
    Reflection.Obstruction.UNKNOWN_HEIGHT -> "Obstacole fără cote"
    Reflection.Obstruction.NONE_REPORTED -> when {
        !c.geometry.farFieldScreen(hz) -> "Traseu prea scurt pentru aproximația de câmp îndepărtat"
        !c.geometry.footprintFits(hz) -> "Fațadă prea mică pentru aproximația F1"
        dtm!=null && dtm.missing>0 -> "DTM incomplet pe traseu"
        dtm!=null && !dtm.clear -> "Intersecție cu terenul DTM"
        dtm!=null -> "Centrul razei deasupra DTM eșantionat; GIS fără intersecții"
        else -> "Fără intersecții GIS raportate"
    }
}
internal fun reflectionReport(c:Reflection.Candidate,scene:Reflection.Scene,radio:ReflectionRadio,dtm:DtmRayCheck?=null):String=buildString {
    val g=c.geometry
    append(reflectionState(c,radio.hz,dtm))
    append("\nPunct reflexie: %1.6f°, %2.6f°".format(Locale.ROOT,c.bounce.latitudeDeg,c.bounce.longitudeDeg))
    append("\nCotă reflexie: ${f(g.bounceZ)} m")
    append("\nTraseu TX → fațadă → RX: ${f(g.firstM)} + ${f(g.secondM)} = ${f(g.pathM)} m")
    append("\nIncidență față de normala fațadei: ${f(g.incidenceDeg)}°")
    val extra=(g.pathM-scene.directM).coerceAtLeast(0.0)
    append("\nExces față de traseul geometric direct: ${f(extra)} m / ${f(extra/299792458.0*1e9)} ns")
    append("\nRază F1: ${f(g.fresnelRadius(radio.hz))} m")
    append("\nDegajare până la marginea fațadei: ${f(g.edgeClearanceM)} m")
    append("\nTest minim 10 lungimi de undă pe fiecare segment: ${if(g.farFieldScreen(radio.hz)) "trece" else "nu trece"}; câmpul îndepărtat real depinde de antenă.")
    append("\nTest conservator F1/cos(incidență): ${if(g.footprintFits(radio.hz)) "trece" else "nu trece"}")
    val loss=radio.loss(c)
    if(radio.mode!=0) append("\nPierdere la reflexie: "+(loss?.let { "${f(it)} dB" } ?: "coeficient nul în model"))
    if(dtm==null) append("\nDTM: neverificat") else {
        append("\nDTM: "+dtm.datum+" • ${dtm.first.samples+dtm.second.samples} probe; ${dtm.missing} lipsă")
        append("\nZone DTM utilizate (SHA pachet): "+(dtm.first.sources+dtm.second.sources).joinToString(", ") { it.removePrefix("DTM:") })
        fun clearance(value:Double?)=value?.let { "${f(it)} m" } ?: "necunoscut"
        append("\nDegajare minimă a centrului razei față de teren: segment 1 "+clearance(dtm.first.minimumM)+", segment 2 "+clearance(dtm.second.minimumM))
    }
    val value=radio.level(c,dtm)
    append("\nRX pe această singură rază: "+(value?.let { "${f(it)} dBm (condițional)" } ?: "necalculat"))
    append("\n\nModel plan local, 1 reflexie speculară. Screening DTM doar dacă a fost ales și complet; nu verifică Fresnel pe teren, difracție pe margini, transmisie prin pereți, rugozitate, reflexii multiple sau sumare de fază. Cotele și materialul sunt declarate de utilizator. Nu garantează acoperirea și nu modifică ITM.")
}

internal fun reflectionDialog(host:Activity,tx:GeoPoint,rx:GeoPoint,layer:LocalMap,initial:Map<String,String>,
                              showOnMap:((Reflection.Candidate)->Unit)?,urbanDtm:UrbanDtmMosaic?=null) {
    val form=LinearLayout(host).apply { orientation=LinearLayout.VERTICAL; setPadding(16,12,16,12) }
    fun label(value:String)=form.addView(TextView(host).apply { text=value })
    label("Fațade verticale din GIS • 20–2000 MHz, 20–2000 m. O singură reflexie. Fiecare fațadă trebuie să aibă base_m și top_m absolute; height_m singur nu este suficient.")
    label("Strat: ${layer.description}")
    val fields=linkedMapOf<String,EditText>()
    fun field(key:String,title:String,value:String=initial[key].orEmpty()) {
        label(title)
        fields[key]=EditText(host).apply {
            hint=title
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(value);form.addView(this)
        }
    }
    field("f","Frecvență MHz")
    field("tx","Cotă absolută antenă TX (m)")
    field("rx","Cotă absolută antenă RX (m)")
    val confirm=CheckBox(host).apply { text="Confirm cotele TX/RX și cotele GIS în același datum vertical, nu înălțimi față de DSM.";form.addView(this) }
    val useDtm=CheckBox(host).apply {
        text="Verifică DTM local • confirm și compatibilitatea datumului DTM cu TX/RX și GIS"
        isEnabled=urbanDtm!=null
        if(urbanDtm!=null) form.addView(this)
    }
    if(urbanDtm!=null) label(urbanDtm.description+" • datum: "+urbanDtm.datum)
    else label("DTM indisponibil sau datum neales. Deschide biblioteca DTM din planificator; fără DTM nu verificăm terenul.")
    label("Mod pierdere la reflexie")
    val mode=Spinner(host).apply {
        adapter=ArrayAdapter(host,android.R.layout.simple_spinner_dropdown_item,listOf("Doar geometrie","Pierdere măsurată/declarată","Material omogen • TE","Material omogen • TM"))
        form.addView(this)
    }
    label("TE: E perpendicular pe planul incidenței. TM: E în plan. Nu există valori implicite pentru beton, sticlă etc.")
    field("loss","Pierdere la reflexie (dB) • mod manual","")
    field("eps","Permitivitate relativă reală εr • mod material","")
    field("sigma","Conductivitate (S/m) • mod material","")
    label("Opțional: puterea și câștigul NET către fațadă, nu către RX direct. Aceleași valori pentru toate razele (ipoteză de antene omnidirecționale în direcțiile evaluate). Lasă ambele goale pentru geometrie / pierdere fără dBm.")
    field("eirp","EIRP de-a lungul primei raze (dBm)","")
    field("gain","Câștig RX spre fațadă minus cablu (dB)","")
    val update=TextView(host).apply { form.addView(this) }
    val dialog=AlertDialog.Builder(host).setTitle("Reflexii pe fațade • experimental")
        .setView(ScrollView(host).apply { addView(form) }).setNegativeButton("Închide",null)
        .setPositiveButton("Caută reflexii",null).show()
    val worker=Executors.newSingleThreadExecutor()
    var job:Future<*>?=null
    dialog.setOnDismissListener { job?.cancel(true);worker.shutdownNow() }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        try {
            require(confirm.isChecked)
            fun value(k:String)=fields.getValue(k).text.toString().trim().replace(',','.')
            fun n(k:String)=value(k).toDouble().also { require(it.isFinite()) }
            fun optional(k:String)=value(k).takeIf { it.isNotEmpty() }?.let { n(k) }
            val hz=value("f").toBigDecimal().movePointRight(6).longValueExact()
            val txZ=n("tx");val rxZ=n("rx");val m=mode.selectedItemPosition
            val radio=ReflectionRadio(hz,if(m==0) null else optional("eirp"),if(m==0) null else optional("gain"),
                m,if(m==1) n("loss") else null,if(m>=2) n("eps") else null,if(m>=2) n("sigma") else null)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=false
            update.text="Se caută fațade și se verifică intersecțiile din stratul local…"
            val terrain=urbanDtm?.takeIf { useDtm.isChecked }
            job=worker.submit {
                val result=runCatching {
                    val scene=Reflection.scan(tx,rx,txZ,rxZ,layer.clutter)
                    scene to if(terrain==null) emptyMap() else scene.candidates.associateWith { c -> screenReflection(terrain,tx,rx,txZ,rxZ,c) }
                }
                host.runOnUiThread {
                    if(!dialog.isShowing || host.isDestroyed) return@runOnUiThread
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=true
                    result.onSuccess { (scene,checks) ->
                        update.text="${scene.candidates.size}/${scene.candidateCount} candidați verificați geometric • ${scene.unknownBuildings} clădiri locale fără cote valide."
                        if(scene.candidates.isEmpty()) {
                            Toast.makeText(host,"Nicio fațadă eligibilă în datele disponibile. Nu înseamnă lipsa reflexiilor reale.",Toast.LENGTH_LONG).show()
                        } else {
                            val entries=scene.candidates.mapIndexed { i,c ->
                                "${i+1}. ${f(c.geometry.pathM)} m • ${reflectionState(c,radio.hz,checks[c])}\n"+(radio.level(c,checks[c])?.let { "${f(it)} dBm condițional" } ?: "RX necalculat")
                            }.toTypedArray()
                            AlertDialog.Builder(host).setTitle("Raze candidate • ordine după lungime")
                                .setItems(entries) { _,i ->
                                    val c=scene.candidates[i]
                                    val details=AlertDialog.Builder(host).setTitle("Reflexie ${i+1}").setMessage(reflectionReport(c,scene,radio,checks[c]))
                                        .setNegativeButton("Înapoi",null)
                                    if(showOnMap!=null) details.setPositiveButton("Arată pe hartă") { _,_-> dialog.dismiss();showOnMap(c) }
                                    else details.setPositiveButton("Închide",null)
                                    details.show()
                                }.setNegativeButton("Închide",null).show()
                        }
                    }.onFailure { error ->
                        update.text=if(error.message=="SCENE_LIMIT") "Strat prea dens în zona de 2 km (peste 5000 de vârfuri). Importă o zonă locală mai mică."
                        else "Date indisponibile sau traseu în afara domeniului. Verifică pozițiile și cotele."
                    }
                }
            }
        } catch (_:Exception) {
            Toast.makeText(host,"Verifică frecvența, cotele, datum-ul, polarizarea și câmpurile modului ales.",Toast.LENGTH_LONG).show()
        }
    }
}
