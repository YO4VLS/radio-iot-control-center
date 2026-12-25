package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.*

data class WeatherReading(val source:String,val id:String,val kind:String,val value:Double,val unit:String,val time:Long)
object WeatherData {
    private val rows=linkedMapOf<String,WeatherReading>()
    private val history=ArrayDeque<WeatherReading>()
    private var storage:android.content.SharedPreferences?=null
    private val persistence=java.util.concurrent.Executors.newSingleThreadScheduledExecutor{r->Thread(r,"RadioIoT-meteo").apply{isDaemon=true}}
    private var pending=false
    @Synchronized fun initialize(context:Context){
        WeatherChoice.open(context)
        if(storage!=null)return
        val prefs=context.applicationContext.getSharedPreferences("weather-history-v1",Context.MODE_PRIVATE)
        val arr=runCatching{JSONArray(prefs.getString("records","[]"))}.getOrDefault(JSONArray())
        for(i in max(0,arr.length()-4000) until arr.length()){
            val j=arr.optJSONObject(i)?:continue
            val v=j.optDouble("v");if(!v.isFinite())continue
            val time=j.optLong("t")
            if(time>0&&time<System.currentTimeMillis()-30L*86400000L)continue
            add(WeatherReading(j.optString("s"),j.optString("i"),j.optString("k"),v,j.optString("u"),time))
        }
        storage=prefs
    }
    @Synchronized private fun schedule(){
        if(storage==null||pending)return
        pending=true;persistence.schedule({flush()},1,java.util.concurrent.TimeUnit.SECONDS)
    }
    @Synchronized fun flush(){
        val store=storage?:return;pending=false
        val arr=JSONArray()
        history.forEach{r->arr.put(JSONObject().put("s",r.source).put("i",r.id).put("k",r.kind).put("v",r.value).put("u",r.unit).put("t",r.time))}
        store.edit().putString("records",arr.toString()).apply()
    }
    fun tendency(r:WeatherReading,history:List<WeatherReading>):Double?{
        if(r.kind!="Presiune"||r.time<=0)return null
        val past=history.filter{it.source==r.source&&it.id==r.id&&it.kind==r.kind&&r.time-it.time in 9_000_000L..12_600_000L}
            .minByOrNull{abs(r.time-it.time-10_800_000L)}?:return null
        return (r.value-past.value)*10_800_000.0/(r.time-past.time)
    }
    @Synchronized fun add(r:WeatherReading){
        if(!r.value.isFinite()||r.id.isBlank()||r.source.isBlank()||r.id.length>512||r.source.length>256||r.kind.length>64||r.unit.length>16)return
        val key=r.source+"|"+r.id+"|"+r.kind
        val old=rows[key]
        if(old==r||old!=null&&old.time>0&&r.time>0&&r.time<old.time)return
        if(old!=null&&old.value==r.value&&old.time>0&&r.time-old.time in 0..59_999)return
        rows[key]=r;history.addLast(r)
        while(rows.size>500)rows.remove(rows.keys.first())
        while(history.size>4000)history.removeFirst();schedule()
    }
    @Synchronized fun latest()=rows.values.toList()
    /** Newest temperature reading of the last hour, from a station or sensor that the user connected. */
    fun outdoor(now:Long):String=latest().filter{it.time>now-3600000L&&it.unit.contains("°C")}.maxByOrNull{it.time}?.let{String.format(Locale.forLanguageTag("ro-RO"),"%.1f °C",it.value)+(if(it.id.isBlank())"" else " "+WeatherChoice.label(it).take(18))}.orEmpty()
    @Synchronized fun samples()=history.toList()
    @Synchronized fun clear(){rows.clear();history.clear();flush()}
    fun normalize(source:String,id:String,key:String,raw:Double,unit:String,time:Long):WeatherReading?{
        val k=key.lowercase(Locale.ROOT);val u=unit.trim().lowercase(Locale.ROOT)
        val kind=when{
            k.contains("temperature")||k in listOf("temp","temperature_c","temperature_f","temperatura")->"Temperatură"
            k.contains("humidity")||k=="umiditate"->"Umiditate"
            k.contains("pressure")||k=="presiune"->"Presiune"
            k.contains("wind")&&(k.contains("speed")||k.contains("avg")||k.contains("gust"))->"Vânt"
            k.contains("rain")||k.contains("precipitation")->"Precipitații"
            else->return null
        }
        val value=when(kind){
            "Temperatură"->when(u){"°c","c","celsius"->raw;"°f","f","fahrenheit"->(raw-32)*5/9;"k"->raw-273.15;else->return null}
            "Umiditate"->if(u=="%")raw else return null
            "Presiune"->when(u){"hpa","mbar"->raw;"pa"->raw/100;"kpa"->raw*10;"inhg"->raw*33.8638866667;else->return null}
            "Vânt"->when(u){"m/s"->raw;"km/h","kmh"->raw/3.6;"mph"->raw*.44704;else->return null}
            else->when(u){"mm"->raw;"in"->raw*25.4;else->return null}
        }
        if(!value.isFinite()||when(kind){"Temperatură"->value !in -100.0..100.0;"Umiditate"->value !in 0.0..100.0;"Presiune"->value !in 100.0..1200.0;else->value<0})return null
        return WeatherReading(source,id,kind,value,when(kind){"Temperatură"->"°C";"Umiditate"->"%";"Presiune"->"hPa";"Vânt"->"m/s";else->"mm"},time)
    }
    fun ha(slot:Int,data:JSONArray)=WeatherChoice.homeAssistant(slot,data)
    /** Removes readings from the current list; the history stays. */
    @Synchronized fun drop(which:(WeatherReading)->Boolean){rows.values.removeAll(which)}
    fun mqtt(topic:String,payload:String){
        val j=runCatching{JSONObject(payload)}.getOrNull()?:return
        val id=listOf(j.optString("model"),j.optString("id"),j.optString("channel")).filter{it.isNotBlank()}.joinToString(" / ").ifBlank{topic}
        val units=mapOf("temperature_C" to "°C","temperature_F" to "°F","humidity" to "%","pressure_hPa" to "hPa","wind_avg_km_h" to "km/h","wind_max_km_h" to "km/h","rain_mm" to "mm","wind_avg_m_s" to "m/s","wind_max_m_s" to "m/s","temperature" to "°C")
        for((k,u) in units){if(j.has(k))normalize("MQTT: "+topic.take(100),id,k,j.optDouble(k),u,System.currentTimeMillis())?.let(::add)}
    }
    fun bthome(id:String,data:ByteArray,at:Long=System.currentTimeMillis()){
        if(data.isEmpty()||((data[0].toInt() and 255) ushr 5)!=2||(data[0].toInt() and 1)!=0)return
        var p=1
        while(p<data.size){
            val tag=data[p++].toInt() and 255
            val n=when(tag){0,1,0x2e->1;2,3->2;4->3;else->return}
            if(p+n>data.size)return
            var v=0;for(i in 0 until n)v=v or ((data[p+i].toInt() and 255) shl (8*i));p+=n
            val now=at
            when(tag){
                2->normalize("BLE BTHome",id,"temperature",v.toShort()/100.0,"°C",now)
                3->normalize("BLE BTHome",id,"humidity",v/100.0,"%",now)
                0x2e->normalize("BLE BTHome",id,"humidity",v.toDouble(),"%",now)
                4->normalize("BLE BTHome",id,"pressure",v/100.0,"hPa",now)
                else->null
            }?.let(::add)
        }
    }
}
class WeatherPanel(private val a:Activity,private val root:LinearLayout,private val ha:()->Unit,private val radio:(Long)->Unit={}){
    private val ui=PanelUi(a);private val prefs=a.getSharedPreferences("weather-corrections",Context.MODE_PRIVATE)
    private fun edit(h:String,v:String="")=EditText(a).apply{hint=h;setText(v);setSingleLine()}
    private lateinit var list:LinearLayout
    private lateinit var heard:LinearLayout
    private var shown=""
    fun render(){
        ui.put(root,ui.text("Meteo și mediu",26f,true))
        MetForecastPanel(a,root).render()
        AlertsCard(a,root,AlertKind.entries.filter{it.id.startsWith("wx_")},true).render()
        val sources=ui.card(root,"Surse")
        ui.put(sources,ui.text("Date din HA L1/L2 (ultimele citiri), cadre MQTT rtl_433 și BLE BTHome și APRS WX. Istoric local (max. 4.000 citiri; 30 zile la redeschidere). Fără încărcare automată. Datele cu timp necunoscut sunt marcate."))
        ui.put(sources,ui.button("Citește din ambele locații HA"){ha()})
        ui.put(sources,ui.button("Alege senzorii din Home Assistant"){chooseHa()}.apply{tag="weather-ha-choose"})
        ui.put(sources,ui.button("Actualizează afișarea"){refresh()})
        val ecowitt=edit("IP gateway Ecowitt / Fine Offset",prefs.getString("ecowitt-ip","")?:"")
        ui.put(sources,ecowitt);val es=ui.text("Ecowitt: necitit");ui.put(sources,es)
        ui.put(sources,ui.button("Citește stația meteo Ecowitt"){val ip=ecowitt.text.toString().trim();es.text="Citesc HTTP local…";prefs.edit().putString("ecowitt-ip",ip).apply()
            Thread{val r=runCatching{EcowittRead.read(ip)};a.runOnUiThread{if(!a.isFinishing)r.onSuccess{rows->rows.forEach(WeatherData::add);es.text="${rows.size} măsurători • timestamp senzor necunoscut";refresh()}.onFailure{es.text="Ecowitt: "+it.message}}}.start()
        })
        ui.put(sources,ui.text("Măsurătorile locale și cele reduse la nivelul mării sunt etichetate separat. API Ecowitt: get_livedata_info, numai citire. IP privat explicit; fără cont cloud."))
        val air=ui.card(root,"Senzori radio 433 / 868 MHz").apply{tag="weather-radio"}
        ui.put(air,ui.text("Aplicația ascultă cu HackRF sau RTL-SDR senzorii fără fir obișnuiți: Ecowitt / Fine Offset / Misol, Bresser, Oregon, LaCrosse, inFactory, Prologue, Nexus, Rubicson. Numai recepție. Se aud și senzorii vecinilor, de aceea alegi tu care sunt ai tăi."))
        ui.rows(air,listOf(ui.button("Ascultă pe 433,92 MHz"){radio(433_920_000L)}.apply{tag="weather-433"},ui.button("Ascultă pe 868,3 MHz"){radio(868_300_000L)}.apply{tag="weather-868"}),2)
        ui.put(air,ui.button("ⓘ Cum folosesc",ButtonKind.NORMAL){AlertDialog.Builder(a).setTitle("Senzori radio").setMessage("1. Conectează HackRF sau RTL-SDR și o antenă pentru 433 sau 868 MHz.\n2. Alege banda, apoi pornește recepția în pagina SDR.\n3. Așteaptă 1–3 minute: majoritatea senzorilor emit o dată la 16–60 de secunde.\n4. Revino aici și apasă „Este al meu” la senzorul tău.\n\n„Sumă de control corectă” înseamnă că mesajul a fost verificat. „Fără sumă de control” înseamnă că senzorul trimite doar repetări, deci o citire greșită este posibilă. După schimbarea bateriilor, mulți senzori își schimbă ID-ul și trebuie aleși din nou.").setPositiveButton("Închide",null).show()})
        heard=ui.col();ui.put(air,heard)
        val manual=ui.card(root,"Import / măsurare manuală")
        val id=edit("Nume senzor","Manual");val t=edit("Temperatura °C");val rh=edit("Umiditatea %");val p=edit("Presiune LOCALĂ hPa");val surface=edit("Temperatura suprafeței °C (opțional)")
        listOf(id,t,rh,p,surface).forEach{ui.put(manual,it)}
        val calc=ui.text("");ui.put(manual,calc)
        ui.put(manual,ui.button("Calculează și adaugă valori"){
            val temp=t.text.toString().replace(',','.').toDoubleOrNull()
            val hum=rh.text.toString().replace(',','.').toDoubleOrNull()
            val pres=p.text.toString().replace(',','.').toDoubleOrNull()
            val label=id.text.toString().trim().ifBlank{"Manual"}
            val now=System.currentTimeMillis()
            listOf(Triple("temperature",temp,"°C"),Triple("humidity",hum,"%"),Triple("pressure",pres,"hPa")).forEach{(kind,v,u)->if(v!=null)WeatherData.normalize("Manual",label,kind,v,u,now)?.let(WeatherData::add)}
            if(temp!=null&&hum!=null&&temp in -45.0..60.0&&hum>0&&hum<=100){
                val gamma=ln(hum/100)+17.62*temp/(243.12+temp)
                val dp=243.12*gamma/(17.62-gamma);val e=6.112*exp(17.62*temp/(243.12+temp))*hum/100
                val ah=216.7*e/(temp+273.15);val mix=pres?.takeIf{it in 300.0..1100.0&&it>e}?.let{621.98*e/(it-e)}
                val s=surface.text.toString().replace(',','.').toDoubleOrNull()
                calc.text="Punct de rouă: %.2f °C\nUmiditate absolută: %.2f g/m³\nPresiune vapori: %.2f hPa\nRaport de amestec: %s\n%s".format(dp,ah,e,mix?.let{"%.2f g/kg".format(it)}?:"presiune locală necesară",s?.let{if(it<=dp)"Condens posibil la suprafață" else "Suprafață peste punctul de rouă"}?:"Temperatura suprafeței necunoscută")
            }else calc.text="Introdu temperatură între −45 și 60 °C și RH >0…100%. Valori individuale valide au fost adăugate."
            refresh()
        })
        ui.put(manual,ui.button("Import JSON rtl_433 / CSV"){val input=EditText(a).apply{hint="JSON rtl_433 sau: senzor,temperature,21.5,°C\n...";minLines=4;maxLines=8}
            AlertDialog.Builder(a).setTitle("Import local").setView(input).setNegativeButton("Renunță",null).setPositiveButton("Importă"){_,_->val s=input.text.toString().take(100000)
                if(s.trimStart().startsWith("{"))WeatherData.mqtt("import",s)else s.lineSequence().take(1000).forEach{l->val f=l.split(',');if(f.size==4)f[2].trim().toDoubleOrNull()?.let{v->WeatherData.normalize("CSV",f[0].trim(),f[1].trim(),v,f[3].trim(),0)?.let(WeatherData::add)}}
                refresh()}.show()
        })
        ui.put(manual,ui.button("ⓘ Parametri"){AlertDialog.Builder(a).setTitle("Măsurători").setMessage("Punct de rouă: temperatura la care poate apărea condensul. RH: umiditate relativă. Umiditatea absolută: masa vaporilor pe m³. Raportul de amestec necesită presiune locală, nu presiune redusă la nivelul mării. Vântul și precipitațiile sunt valori raportate de sursă, nu prognoză. Corecția senzorilor este un offset local, nu etalonare metrologică.").setPositiveButton("Închide",null).show()})
        list=ui.col();ui.put(root,list);refresh();showHeard()
        val tick=object:Runnable{override fun run(){if(!heard.isAttachedToWindow)return;showHeard();heard.postDelayed(this,3000)}};heard.postDelayed(tick,3000)
    }
    /** Rebuilt only when something changed, so a button is not replaced under the finger. */
    private fun showHeard(){
        val now=System.currentTimeMillis();val rows=WeatherChoice.heard();val quiet=WeatherChoice.mine().filter{m->rows.none{it.name==m}}.sorted()
        val state=rows.joinToString{it.name+it.line+it.at+WeatherChoice.isMine(it.name)}+quiet;if(state==shown&&heard.childCount>0)return
        val fresh=shown.isNotEmpty()&&rows.any{WeatherChoice.isMine(it.name)&&now-it.at<5000};shown=state;heard.removeAllViews()
        if(rows.isEmpty())ui.put(heard,ui.text("Niciun senzor auzit de la pornirea aplicației.",13f))
        for(s in rows.take(30)){val mine=WeatherChoice.isMine(s.name)
            ui.put(heard,ui.text((if(mine)"✓ " else "")+s.name,16f,true),2);ui.put(heard,ui.text(s.line.substringAfter(" • ")+" • auzit la "+java.text.SimpleDateFormat("HH:mm:ss",Locale.ROOT).format(java.util.Date(s.at))+" • ${s.times} ${if(s.times==1)"mesaj" else "mesaje"}",13f),4)
            ui.put(heard,ui.button(if(mine)"Scoate din Meteo" else "Este al meu",if(mine)ButtonKind.NORMAL else ButtonKind.PRIMARY){WeatherChoice.setMine(s.name,!mine);showHeard();refresh()})}
        for(m in quiet){ui.put(heard,ui.text("✓ $m",16f,true),2);ui.put(heard,ui.text("Încă neauzit de la pornirea aplicației.",13f),4);ui.put(heard,ui.button("Scoate din Meteo",ButtonKind.NORMAL){WeatherChoice.setMine(m,false);showHeard();refresh()})}
        if(fresh)refresh()
    }
    private fun chooseHa(){
        val slots=(0..1).filter{WeatherChoice.haSeen(it).isNotEmpty()}
        if(slots.isEmpty()){AlertDialog.Builder(a).setTitle("Senzori din Home Assistant").setMessage("Apasă întâi „Citește din ambele locații HA”, așteaptă câteva secunde, apoi revino aici.").setPositiveButton("Închide",null).show();return}
        if(slots.size==1)chooseHa(slots[0])else AlertDialog.Builder(a).setTitle("Ce locație?").setItems(slots.map{"Locația ${it+1}"}.toTypedArray()){_,i->chooseHa(slots[i])}.show()
    }
    private fun chooseHa(slot:Int){
        val old=WeatherChoice.haChosen(slot);val rows=WeatherChoice.haSeen(slot).groupBy{it.reading.id}.map{(id,v)->Triple(id,v[0].name,v.joinToString(", "){"%.1f %s".format(it.reading.value,it.reading.unit)})}.sortedWith(compareBy({old!=null&&it.first !in old},{it.second.lowercase()}))
        // A chosen sensor that is unavailable now stays chosen.
        val marks=BooleanArray(rows.size){old==null||rows[it].first in old};val absent=old.orEmpty().filter{id->rows.none{it.first==id}}
        AlertDialog.Builder(a).setTitle("Locația ${slot+1}: ce arăt în Meteo").setMultiChoiceItems(rows.map{it.second+" • "+it.third}.toTypedArray(),marks){_,i,on->marks[i]=on}
            .setNegativeButton("Renunță",null).setNeutralButton("Toți"){_,_->WeatherChoice.chooseHa(slot,null);refresh()}
            .setPositiveButton("Salvează"){_,_->WeatherChoice.chooseHa(slot,rows.indices.filter{marks[it]}.map{rows[it].first}.toSet()+absent);refresh()}.show()
    }
    private fun key(r:WeatherReading)=r.source+"|"+r.id+"|"+r.kind
    private fun offset(r:WeatherReading)=prefs.getString(key(r),"0")?.toDoubleOrNull()?:0.0
    private fun refresh(){
        list.removeAllViews();val rows=WeatherData.latest();val hist=WeatherData.samples()
        ui.put(list,ui.text("Senzori • "+rows.size,20f,true))
        if(rows.isEmpty())ui.put(list,ui.text("Nu există măsurători. Citește HA sau importă date."))
        for((kind,group) in rows.groupBy{it.kind}){
            val c=ui.card(list,kind)
            for(r in group){
                val k=key(r);val v=r.value+offset(r);val age=if(r.time>0)"acum "+((System.currentTimeMillis()-r.time)/1000).coerceAtLeast(0)+" s" else "timp necunoscut"
                ui.put(c,ui.text("%.2f %s • %s".format(v,r.unit,WeatherChoice.label(r)),18f,true))
                ui.put(c,ui.text(r.source+" • "+age+" • brut %.2f • offset %.2f".format(r.value,offset(r)),12f))
                if(r.kind=="Presiune"){val trend=WeatherData.tendency(r,hist);ui.put(c,ui.text(if(trend==null)"Tendință 3h: istoric insuficient" else "Tendință estimată 3h: %+.2f hPa".format(trend),13f))}
                ui.put(c,ui.button("Corecție"){val e=edit("Offset în "+r.unit,offset(r).toString());AlertDialog.Builder(a).setTitle("Corecție "+r.id).setView(e).setNegativeButton("Renunță",null).setPositiveButton("Salvează"){_,_->e.text.toString().replace(',','.').toDoubleOrNull()?.takeIf{it.isFinite()&&abs(it)<100}?.let{prefs.edit().putString(k,it.toString()).apply()};refresh()}.show()})
            }
            val points=hist.filter{it.kind==kind&&it.time>0}.takeLast(500)
            if(points.size>1)c.addView(WeatherGraph(a,points){offset(it)},LinearLayout.LayoutParams(-1,ui.dp(180)))
            if(group.size>=2){val values=group.map{it.value+offset(it)};ui.put(c,ui.text("Comparație ultimele valori: min %.2f • max %.2f • medie %.2f • Δ %.2f %s".format(values.minOrNull(),values.maxOrNull(),values.average(),values.maxOrNull()!!-values.minOrNull()!!,group.first().unit),13f))}
        }
        ui.put(list,ui.button("Copiază istoric CSV"){
            val csv="sursa,senzor,parametru,valoare,unitate,timp_epoch_ms\n"+hist.joinToString("\n"){r->listOf(r.source,r.id,r.kind,(r.value+offset(r)).toString(),r.unit,r.time.toString()).joinToString(","){ "\""+it.replace("\"","\"\"")+"\""}}
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Meteo",csv))
        })
        ui.put(list,ui.button("Șterge istoricul meteo"){AlertDialog.Builder(a).setTitle("Ștergi măsurătorile locale?").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->WeatherData.clear();refresh()}.show()})
    }
}
private class WeatherGraph(a:Activity,private val data:List<WeatherReading>,private val offset:(WeatherReading)->Double):View(a){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        val minT=data.minOf{it.time};val maxT=max(minT+1,data.maxOf{it.time});val low=data.minOf{it.value+offset(it)};val high=max(low+.01,data.maxOf{it.value+offset(it)})
        c.drawColor(AppTheme.palette.surface);p.color=AppTheme.palette.muted;p.textSize=26f;c.drawText("%.2f".format(high),5f,30f,p);c.drawText("%.2f".format(low),5f,height-5f,p)
        val colors=intArrayOf(0xff5ee9d3.toInt(),0xffffc65a.toInt(),0xff8daaff.toInt(),0xffed86b8.toInt())
        data.groupBy{it.source+"|"+it.id}.entries.take(8).forEachIndexed{i,e->
            p.color=AppTheme.series(colors[i%colors.size]);p.strokeWidth=3f
            val pts=e.value.sortedBy{it.time}.map{ (60+(width-70)*(it.time-minT).toDouble()/(maxT-minT)).toFloat() to (height-25-(height-55)*(it.value+offset(it)-low)/(high-low)).toFloat()}
            pts.zipWithNext().forEach{(x,y)->c.drawLine(x.first,x.second,y.first,y.second,p)};pts.forEach{c.drawCircle(it.first,it.second,3f,p)}
        }
    }
}
