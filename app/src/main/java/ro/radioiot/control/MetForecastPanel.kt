package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.*

class MetForecastPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val prefs=a.getSharedPreferences("met-forecast",Context.MODE_PRIVATE)
    private var at=MetPlace.read(prefs);private var note="";private var allowed=StationLocator.allowed(a)
    private val follower=MetPlace.Follower(a,{note=it;if(root.isAttachedToWindow&&at==null)reset()}){at=MetPlace.read(prefs);note="";if(root.isAttachedToWindow){showCache();if(!loading)load()}}
    private val zone=ZoneId.systemDefault()
    private val ro get() = Tr.locale
    private val fmt=DateTimeFormatter.ofPattern("dd MMM HH:mm",ro)
    private fun time(ms:Long)=fmt.format(Instant.ofEpochMilli(ms).atZone(zone))
    private fun format(n:Double?,unit:String,decimals:Int=0)=n?.let{String.format(ro,"%.${decimals}f %s",it,unit)}?:"—"
    private lateinit var output:LinearLayout;private lateinit var status:TextView;private lateinit var location:TextView;private lateinit var refresh:Button
    private var loading=false
    private var displayedUntil = 0L
    private fun external(url:String){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}}
    fun render(){
        val header=ui.card(root,"Prognoză meteo")
        location=ui.text("",21f,true).apply{tag="met:place"};ui.put(header,location,3)
        ui.put(header,ui.text("Institutul Meteorologic al Norvegiei · MET Norway",12f))
        status=ui.text("",13f).apply{tag="met:status"};ui.put(header,status,6)
        val controls=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL}
        refresh=ui.button("Actualizează",ButtonKind.PRIMARY){consentAndFetch()}.apply{tag="met:go"}
        controls.addView(refresh,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=ui.dp(5)})
        controls.addView(ui.button("Alege locul"){settings()}.apply{tag="met:choose"},LinearLayout.LayoutParams(0,-2,1f))
        ui.put(header,controls,2)
        background=ui.text("",12f).apply{tag="met:bg:state"};switch=ui.chip("",false){val on=!WeatherUpdates.on(a);WeatherUpdates.enable(a,on);showBackground()}.apply{tag="met:bg"}
        ui.put(header,background,4);ui.put(header,switch,0);showBackground()
        output=ui.col();ui.put(root,output,4)
        BaseMap.load(a){};showCache()
        // Checked every minute; a download happens only after the time announced by MET.
        var next=0L
        val auto=object:Runnable{override fun run(){
            if(!root.isAttachedToWindow){follower.close();return}
            val ok=StationLocator.allowed(a);val fresh=ok&&!allowed;allowed=ok
            if(root.windowVisibility==View.VISIBLE){follower.tick(fresh);if(fresh&&at==null){note="";reset()}
                val now=System.currentTimeMillis();if(now>=next){next=now+60000;showBackground();at?.let{if(!loading&&MetPlace.accepted(prefs)&&now >= displayedUntil)load()}}} else follower.pause()
            root.postDelayed(this,2000)
        }}
        root.post(auto)
    }
    private lateinit var background:TextView;private lateinit var switch:Button
    private fun showBackground(){
        val ok=MetPlace.accepted(prefs);val on=WeatherUpdates.on(a)
        listOf(background,switch).forEach{it.visibility=if(ok)View.VISIBLE else View.GONE}
        background.text=WeatherUpdates.state(on,prefs.getLong("bgAt",0),prefs.getString("bgSaid","").orEmpty(),System.currentTimeMillis(),MetPlace.auto(prefs)&&OwnPlace.always(a));switch.text=if(on)"Oprește actualizarea din fundal" else "Actualizează și din fundal, la 30 de minute"
    }
    private fun reset(){
        output.removeAllViews();val ok=MetPlace.accepted(prefs);val p=at.takeIf{ok}
        location.text=p?.name?:"Prognoza din locul tău"
        status.text=when{p!=null->"Prognoză neîncărcată";!ok->"Apasă „Folosește poziția mea” sau alege un oraș din orice țară.";!MetPlace.auto(prefs)->"Alege un loc.";!StationLocator.allowed(a)->"Locația nu este permisă. Permite-o sau alege un oraș.";else->note.ifBlank{"Caut poziția telefonului…"}}
        refresh.text=if(p!=null)"Actualizează" else "Folosește poziția mea"
        showBackground()
    }
    private fun showCache(){displayedUntil=0L;val p=at;val saved=if(p!=null&&MetPlace.accepted(prefs))MetClient.cached(a,p.lat,p.lon)else null;reset();if(saved!=null)draw(saved)}
    private fun settings(){
        val content=ui.col();content.setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(8))
        val towns=BaseMap.data?.let(MetPlace::towns).orEmpty();val manual=!MetPlace.auto(prefs)
        fun edit(v:String?,number:Boolean=true)=EditText(a).apply{setText(v.orEmpty());setSingleLine();if(number)inputType=8194 or 4096}
        val own=TrCheck(a).apply{text="După poziția telefonului, automat";tag="met:auto";minHeight=ui.dp(48);isChecked=!manual};ui.put(content,own,4)
        val place=ui.col();ui.put(content,place,4)
        val field=AutoCompleteTextView(a).apply{setText(if(manual)prefs.getString("name","") else "");setSingleLine();threshold=2;tag="met:town"}
        val latitude=edit(if(manual)prefs.getString("lat","") else "").apply{tag="met:lat"};val longitude=edit(if(manual)prefs.getString("lon","") else "").apply{tag="met:lon"}
        fun take(t:MetPlace.Town){latitude.setText(String.format(Locale.US,"%.2f",t.lat));longitude.setText(String.format(Locale.US,"%.2f",t.lon));latitude.error=null;longitude.error=null}
        field.setAdapter(object:ArrayAdapter<String>(a,android.R.layout.simple_list_item_1,ArrayList()){
            override fun getFilter()=object:Filter(){
                override fun performFiltering(q:CharSequence?)=FilterResults().apply{val l=MetPlace.find(towns,q?.toString().orEmpty());values=l;count=l.size}
                override fun publishResults(q:CharSequence?,r:FilterResults?){found=(r?.values as? List<*>)?.filterIsInstance<MetPlace.Town>().orEmpty();clear();addAll(found.map{it.name});notifyDataSetChanged()}
            }
        });field.setOnItemClickListener{_,_,i,_->found.getOrNull(i)?.let(::take)}
        ui.labeled(place,"Oraș",field,"Scrie primele litere și alege din listă. Sunt orașe din toată lumea, din harta aplicației. Pentru alt loc, scrie orice nume și coordonatele.")
        ui.labeled(place,"Latitudine",latitude,"Nordul este pozitiv, sudul negativ.");ui.labeled(place,"Longitudine",longitude,"Estul este pozitiv, vestul negativ.")
        fun showPlace(){place.visibility=if(own.isChecked)View.GONE else View.VISIBLE};own.setOnCheckedChangeListener{_,_->showPlace()};showPlace()
        ui.put(content,ui.text("Coordonatele sunt rotunjite la aproximativ 1 km și sunt trimise numai către MET, împreună cu IP-ul conexiunii. Cu aplicația închisă, actualizarea din fundal și avertizările folosesc poziția telefonului numai dacă ai ales „Permite tot timpul”; altfel, ultimul loc cunoscut."))
        ui.put(content,ui.button("Condiții de utilizare MET"){external("https://docs.api.met.no/doc/TermsOfService.html")})
        ui.put(content,ui.button("Retrage acordul și șterge datele"){prefs.edit().remove("accepted").remove("gpsOk").remove("gpslat").remove("gpslon").remove("gpsname").remove("gpsAt").remove("background").remove("bgAt").remove("bgSaid").apply();WeatherUpdates.keep(a);AppLog.event(a,"METEO","Acordul pentru prognoză a fost retras");a.cacheDir.listFiles()?.filter{it.name.startsWith("met-v2-")}?.forEach{it.delete()};at=MetPlace.read(prefs);reset();Notice.makeText(a,"Acordul și datele meteo sunt șterse",Notice.LENGTH_SHORT).show()})
        val d=TrDialog(a).setTitle("Locul prognozei").setView(ScrollView(a).apply{addView(content)}).setNegativeButton("Renunță",null).setPositiveButton("Salvează",null).show()
        // The dialog stays open until the values can be used, and the mistake is shown at its field.
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(own.isChecked)prefs.edit().putBoolean("auto",true).apply() else{
                if(latitude.text.isBlank()&&longitude.text.isBlank())towns.firstOrNull{MetPlace.plain(it.name)==MetPlace.plain(field.text.toString())}?.let{take(it);field.setText(it.name,false)}
                val y=MetPlace.problem(latitude.text.toString(),90);val x=MetPlace.problem(longitude.text.toString(),180);latitude.error=y;longitude.error=x
                if(y!=null||x!=null){(if(y!=null)latitude else longitude).requestFocus();return@setOnClickListener}
                val c=MetMath.coords(latitude.text.toString().trim().replace(',','.').toDouble(),longitude.text.toString().trim().replace(',','.').toDouble())
                prefs.edit().putBoolean("auto",false).putString("name",field.text.toString().trim().take(80).ifBlank{"Locul ales"}).putString("lat",c.first).putString("lon",c.second).apply()
            }
            d.dismiss();at=MetPlace.read(prefs);showCache();consentAndFetch()
        }
    }
    private var found=emptyList<MetPlace.Town>()
    private fun consentAndFetch(){
        // The button names the phone's position while no place is known.
        if(!MetPlace.auto(prefs)&&at==null)prefs.edit().putBoolean("auto",true).apply()
        if(MetPlace.accepted(prefs)){start();return}
        val gps=MetPlace.auto(prefs)
        TrDialog(a).setTitle("Prognoză MET Norway")
            .setMessage((if(gps)"Prognoza urmează poziția telefonului. " else "")+"Serviciul primește IP-ul și coordonatele rotunjite la aproximativ 1 km. Datele sunt prognozate, nu măsurate. Aplicația le reîmprospătează singură cât este deschisă pe Acasă sau Meteo, iar din fundal cam la 30 de minute, după poziția telefonului dacă ai permis-o tot timpul, altfel pentru ultimul loc cunoscut. Actualizarea din fundal se poate opri din pagina Meteo.")
            .setNeutralButton("Citește condițiile"){_,_->external("https://docs.api.met.no/doc/TermsOfService.html")}
            .setNegativeButton("Renunță",null)
            .setPositiveButton("Accept"){_,_->prefs.edit().putBoolean("accepted",true).apply{if(gps)putBoolean("gpsOk",true)}.apply();AppLog.event(a,"METEO","Acord dat pentru prognoză, "+(if(gps)"după poziția telefonului" else "pentru un loc ales"));WeatherUpdates.enable(a,true);start()}.show()
    }
    private fun start(){
        at=MetPlace.read(prefs);if(MetPlace.auto(prefs)){
            if(!StationLocator.allowed(a)){reset();a.requestPermissions(StationLocator.permissions,7402);return}
            follower.tick(true)
        }
        showCache();if(at!=null)load()
    }
    private fun load(){
        val p=at?:return;if(loading||!MetPlace.accepted(prefs))return;loading=true;refresh.isEnabled=false;status.text="Descarc prognoza pentru ${p.name}…"
        val x=p.lat;val y=p.lon
        Thread{
            val r=runCatching{MetClient.fetch(a.applicationContext,x,y)}
            a.runOnUiThread{
                loading=false;refresh.isEnabled=true
                if(!a.isFinishing&&root.isAttachedToWindow&&MetPlace.accepted(prefs))if(at?.lat!=x||at?.lon!=y)load() else r.onSuccess(::draw).onFailure{status.text="Prognoza nu s-a putut descărca: "+(it.message?:"conexiune indisponibilă")}
            }
        }.start()
    }
    private fun metric(label:String,value:String)=ui.col().apply{
        background=ui.shape(ui.surface2,12);setPadding(ui.dp(12),ui.dp(10),ui.dp(12),ui.dp(10))
        ui.put(this,ui.text(label,12f),3);ui.put(this,ui.text(value,18f,true),0)
    }
    private fun metricRow(parent:LinearLayout,a:String,b:String,c:String,d:String){
        val row=LinearLayout(this.a).apply{orientation=LinearLayout.HORIZONTAL}
        row.addView(metric(a,b),LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=ui.dp(6)})
        row.addView(metric(c,d),LinearLayout.LayoutParams(0,-2,1f));ui.put(parent,row,7)
    }
    private fun draw(cache:MetClient.Cache){
        output.removeAllViews();location.text=at?.name.orEmpty();refresh.text="Actualizează"
        displayedUntil=cache.expires
        val now=System.currentTimeMillis();val stale=now>=cache.expires
        status.text=cache.label+(if(stale)" • expirat" else " • valabil până la "+time(cache.expires))+" · model "+time(cache.data.updated)+" · citit "+time(cache.retrieved)+(if(cache.deprecated)" · API învechit (203)" else "")
        val points=cache.data.points;val p=MetMath.nearest(points,now)
        val current=ui.card(output,if(p!=null&&abs(p.time-now)<=3*3600000L)"Condiții estimate acum" else "Ultima prognoză disponibilă")
        current.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(ui.accentSoft,ui.surface,ui.surface)).apply{cornerRadius=ui.dp(20).toFloat();if(AppTheme.palette.outlines)setStroke(ui.dp(1),ui.stroke)}
        if(p==null){ui.put(current,ui.text("Date indisponibile"));return}
        val hero=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
        val temps=ui.col();temps.addView(ui.text(format(p.temp,"°C"),48f,true));ui.put(temps,ui.text(MetMath.label(p.symbol),17f,true),3);ui.put(temps,ui.text("Valabil la "+time(p.time),12f),0)
        hero.addView(temps,LinearLayout.LayoutParams(0,-2,1f));hero.addView(MetWeatherGlyph(a,p.symbol),LinearLayout.LayoutParams(ui.dp(100),ui.dp(94)));ui.put(current,hero,12)
        metricRow(current,"Umiditate",format(p.humidity,"%"),"Vânt din "+MetMath.direction(p.direction),format(p.wind?.times(3.6),"km/h",1))
        metricRow(current,"Presiune (nivelul mării)",format(p.pressure,"hPa",1),"Nebulozitate",format(p.cloud,"%"))
        metricRow(current,"Precipitații "+(if(p.precipHours>0)"${p.precipHours}h" else ""),format(p.precipitation,"mm",1),"Rafale (dacă oferite)",format(p.gust?.times(3.6),"km/h",1))
        if(p.probability!=null)ui.put(current,ui.text("Probabilitate precipitații: "+format(p.probability,"%")+" · următoarele ${p.precipHours}h"))
        ui.put(current,ui.text("Estimare de model, nu temperatură măsurată. Presiunea redusă la nivelul mării nu se folosește ca presiune locală în calculator.",12f),0)
        val hours=MetMath.upcoming(points,now,24)
        if(hours.size>=2){
            val c=ui.card(output,"Următoarele 24 de ore")
            ui.put(c,ui.text("Temperatură °C  •  Precipitații mm / interval",12f))
            c.addView(MetTemperatureGraph(a,hours,zone),LinearLayout.LayoutParams(-1,ui.dp(178)).apply{bottomMargin=ui.dp(9)})
            val scroll=HorizontalScrollView(a).apply{isHorizontalScrollBarEnabled=false;setFillViewport(false)}
            val row=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL}
            for(t in hours.take(24)){
                val card=ui.col().apply{gravity=Gravity.CENTER_HORIZONTAL;background=ui.shape(ui.surface2,12);setPadding(ui.dp(8),ui.dp(9),ui.dp(8),ui.dp(9))}
                val hour=DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(t.time).atZone(zone))
                card.addView(ui.text(hour,12f,true))
                card.addView(MetWeatherGlyph(a,t.symbol),LinearLayout.LayoutParams(ui.dp(38),ui.dp(36)))
                card.addView(ui.text(format(t.temp,"°"),19f,true))
                card.addView(ui.text(format(t.precipitation,"mm",1),11f))
                row.addView(card,LinearLayout.LayoutParams(ui.dp(80),-2).apply{marginEnd=ui.dp(6)})
            }
            scroll.addView(row);ui.put(c,scroll,0)
        }
        val days=MetMath.days(points,now,zone)
        if(days.isNotEmpty()){
            val c=ui.card(output,"Prognoză pe 7 zile")
            val range=days.flatMap{listOfNotNull(it.low,it.high)}
            val low=range.minOrNull()?:0.0;val high=max(low+1,range.maxOrNull()?:low+1)
            for(d in days){
                val row=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,ui.dp(7),0,ui.dp(7))}
                val dayName=if(d.date==Instant.ofEpochMilli(now).atZone(zone).toLocalDate())"Astăzi" else DateTimeFormatter.ofPattern("EEE d",ro).format(d.date).replaceFirstChar{it.uppercase(ro)}
                val names=ui.col();ui.put(names,ui.text(dayName,14f,true),3);ui.put(names,ui.text(MetMath.label(d.symbol),11f),0)
                row.addView(names,LinearLayout.LayoutParams(0,-2,1.3f))
                row.addView(MetWeatherGlyph(a,d.symbol),LinearLayout.LayoutParams(ui.dp(38),ui.dp(36)))
                val detail=ui.col();ui.put(detail,ui.text(format(d.low,"°")+" / "+format(d.high,"°"),14f,true),5)
                detail.addView(MetRange(a,low,high,d.low,d.high),LinearLayout.LayoutParams(-1,ui.dp(8)))
                ui.put(detail,ui.text(if(d.precipitation!=null)format(d.precipitation,"mm",1)+" / "+d.coveredHours.roundToInt()+"h" else "— ploaie",11f),0)
                row.addView(detail,LinearLayout.LayoutParams(0,-2,1.1f))
                ui.put(c,row,0);val sep=View(a).apply{setBackgroundColor(ui.stroke)};c.addView(sep,LinearLayout.LayoutParams(-1,ui.dp(1)))
            }
            ui.put(c,ui.text("Min/max din punctele prognozate disponibile; mm însumați numai pe intervale de prognoză ne-suprapuse, orele acoperite sunt afișate.",11f),0)
        }
        val credit=ui.card(output,"Sursa prognozei")
        ui.put(credit,ui.text("Date: Norwegian Meteorological Institute (MET Norway), Locationforecast 2.0. Interfața, traducerea, conversia vântului și agregările sunt realizate de Radio & IoT. Licență CC BY 4.0.",12f))
        ui.put(credit,ui.button("MET Norway • documentație"){external("https://api.met.no/weatherapi/locationforecast/2.0/documentation")})
        ui.put(credit,ui.button("Licență CC BY 4.0"){external("https://creativecommons.org/licenses/by/4.0/")})
    }
}

internal class MetWeatherGlyph(c:Context,private val symbol:String):View(c){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    init{contentDescription=MetMath.label(symbol)}
    override fun onDraw(canvas:Canvas){
        val k=min(width,height)/100f;if(k<=0)return;canvas.save();canvas.translate((width-100*k)/2,(height-100*k)/2);canvas.scale(k,k)
        val sun=if(AppTheme.palette.light)Color.rgb(224,142,0) else Color.rgb(255,199,88);val cloud=if(AppTheme.palette.light)Color.rgb(116,140,158) else Color.rgb(199,224,237);val rain=AppTheme.series(Color.rgb(92,197,245))
        fun circle(x:Float,y:Float,r:Float,color:Int){p.style=Paint.Style.FILL;p.color=color;canvas.drawCircle(x,y,r,p)}
        fun line(x:Float,y:Float,xx:Float,yy:Float,color:Int,thick:Float){p.style=Paint.Style.STROKE;p.strokeWidth=thick;p.strokeCap=Paint.Cap.ROUND;p.color=color;canvas.drawLine(x,y,xx,yy,p)}
        val clear=symbol.startsWith("clearsky")||symbol.startsWith("fair")||symbol.startsWith("partlycloudy")
        if(symbol.isBlank()){line(26f,50f,74f,50f,cloud,5f);canvas.restore();return}
        if(clear){
            if(symbol.contains("night")){
                val moon=Path().apply{addCircle(41f,36f,22f,Path.Direction.CW);op(Path().apply{addCircle(54f,26f,20f,Path.Direction.CW)},Path.Op.DIFFERENCE)};p.style=Paint.Style.FILL;p.color=if(AppTheme.palette.light)Color.rgb(122,110,40) else Color.rgb(237,230,184);canvas.drawPath(moon,p)
            }else{
                circle(38f,33f,17f,sun)
                for(i in 0..7){val angle=i*PI/4;line(38+23*cos(angle).toFloat(),33+23*sin(angle).toFloat(),38+30*cos(angle).toFloat(),33+30*sin(angle).toFloat(),sun,3f)}
            }
        }
        if(!symbol.startsWith("clearsky")){
            val y=if(clear)57f else 44f;circle(30f,y,15f,cloud);circle(48f,y-9,24f,cloud);circle(72f,y,17f,cloud)
            p.color=cloud;p.style=Paint.Style.FILL;canvas.drawRoundRect(16f,y,88f,y+14,11f,11f,p)
            if(symbol.contains("rain")||symbol.contains("sleet"))for(i in 0..2)line(34f+i*17,y+24,29f+i*17,y+33,rain,4f)
            if(symbol.contains("snow"))for(i in 0..2){val x=31f+i*18;line(x-4,y+29,x+4,y+29,cloud,2.4f);line(x,y+24,x,y+34,cloud,2.4f);line(x-3,y+25,x+3,y+33,cloud,2.4f);line(x+3,y+25,x-3,y+33,cloud,2.4f)}
            if(symbol.contains("thunder")){p.style=Paint.Style.FILL;p.color=sun;val path=Path().apply{moveTo(48f,y+12);lineTo(39f,y+30);lineTo(52f,y+28);lineTo(45f,y+46);lineTo(67f,y+23);lineTo(54f,y+24);lineTo(61f,y+12);close()};canvas.drawPath(path,p)}
            if(symbol.startsWith("fog"))for(i in 0..1)line(21f,y+23+i*10,81f,y+23+i*10,cloud,3f)
        };canvas.restore()
    }
}
private class MetRange(c:Context,private val min:Double,private val max:Double,private val lo:Double?,private val hi:Double?):View(c){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        val y=height/2f;p.strokeWidth=maxOf(2f,height*.6f);p.strokeCap=Paint.Cap.ROUND;p.color=AppTheme.palette.stroke;c.drawLine(4f,y,width-4f,y,p)
        if(lo==null||hi==null)return
        val x1=(4+(width-8)*(lo-min)/(max-min)).toFloat().coerceIn(4f,maxOf(4f,width-4f));val x2=(4+(width-8)*(hi-min)/(max-min)).toFloat().coerceIn(4f,maxOf(4f,width-4f))
        p.shader=LinearGradient(4f,0f,maxOf(5f,width-4f),0f,intArrayOf(Color.rgb(85,170,255),Color.rgb(94,233,211),Color.rgb(255,185,93)),null,Shader.TileMode.CLAMP)
        c.drawLine(x1,y,x2,y,p);p.shader=null
    }
}
private class MetTemperatureGraph(c:Context,private val points:List<MetPoint>,private val zone:ZoneId):View(c){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    private val density=c.resources.displayMetrics.density
    init{contentDescription="Grafic temperatură și precipitații pe următoarele 24 de ore"}
    override fun onDraw(c:Canvas){
        val valid=points.filter{it.temp!=null};if(valid.size<2)return
        val l=36*density;val r=width-12*density;val top=16*density;val bottom=height-39*density
        if(r<=l||bottom<=top)return
        val min=floor(valid.minOf{it.temp!!})-1;val max=maxOf(min+2,ceil(valid.maxOf{it.temp!!})+1)
        val start=points.first().time;val end=points.last().time;if(end<=start)return
        fun x(t:Long)=l+(r-l)*(t-start).toFloat()/(end-start)
        fun y(t:Double)=bottom-(bottom-top)*((t-min)/(max-min)).toFloat()
        p.textSize=10*density;p.strokeWidth=1f;p.style=Paint.Style.FILL
        for(i in 0..3){val v=min+(max-min)*i/3;val yy=y(v);p.color=AppTheme.palette.stroke;c.drawLine(l,yy,r,yy,p);p.color=AppTheme.palette.muted;c.drawSaid("${v.roundToInt()}°",2*density,yy+3*density,p)}
        val rainMax=points.mapNotNull{it.precipitation}.maxOrNull()?:0.0
        for(t in points){val amount=t.precipitation?:continue;if(amount<=0)continue;val xx=x(t.time);val bar=(bottom-top)*.34f*(amount/rainMax.coerceAtLeast(.1)).toFloat()
            p.color=Color.argb(105,65,161,255);c.drawRoundRect(xx-3*density,bottom-bar,xx+3*density,bottom,2f,2f,p)}
        val path=Path();var started=false
        for(t in points){if(t.temp==null){started=false;continue};if(!started){path.moveTo(x(t.time),y(t.temp));started=true}else path.lineTo(x(t.time),y(t.temp))}
        p.style=Paint.Style.STROKE;p.color=AppTheme.palette.accent;p.strokeWidth=2.5f*density;p.strokeJoin=Paint.Join.ROUND;c.drawPath(path,p);p.style=Paint.Style.FILL
        for(i in 0..4){val stamp=start+(end-start)*i/4;val xx=x(stamp);val time=DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(stamp).atZone(zone));p.color=AppTheme.palette.muted;val w=p.measureText(time);c.drawSaid(time,(xx-w/2).coerceIn(0f,maxOf(0f,width-w)),height-17*density,p)}
        p.textSize=10*density;p.color=AppTheme.palette.accent;c.drawSaid("— °C",l,height-3*density,p);p.color=AppTheme.series(Color.rgb(92,197,245));c.drawSaid("▮ precipitații (max %.1f mm)".format(rainMax),l+42*density,height-3*density,p)
    }
}
