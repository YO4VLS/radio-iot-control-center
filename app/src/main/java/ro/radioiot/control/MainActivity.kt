package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.usb.UsbManager
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val bg = Color.rgb(16,21,29)
    private val panel = Color.rgb(27,37,48)
    private val accent = Color.rgb(101,223,196)
    private val fg = Color.rgb(233,241,247)
    private val muted = Color.rgb(158,175,190)
    private val worker = Executors.newCachedThreadPool()
    private val prefs by lazy { getSharedPreferences("radio_iot", MODE_PRIVATE) }
    private lateinit var body: LinearLayout
    private var screen = "Acasă"
    private val modules = listOf("Acasă","Echipamente","Consolă TCP","Home Assistant","USB diagnostic","SDR","RF Analyzer","Rețea","APRS","MQTT","USB Serial","AI / IoT","Firmware","Plan dezvoltare")
    private var rfPanel:RfPanel?=null
    private var networkPanel:NetworkPanel?=null
    private var mqttPanel:MqttPanel?=null
    private var serialPanel:UsbSerialPanel?=null
    private var toolsPanel:LocalToolsPanel?=null
    private var aprsPanel:AprsPanel?=null
    private var firmwarePanel:FirmwarePanel?=null
    private var decodeAprs=false
    private var decodeAdsb=false
    private var decodeOok=false
    private var decoderLog:TextView?=null
    private var records = JSONArray()
    private var haSlot = 0
    private val tokens = arrayOf("","")
    private val haData = arrayOfNulls<JSONArray>(2)
    private val haStatus = arrayOf("Neconectat","Neconectat")
    @Volatile private var socket: Socket? = null
    private var generation = 0
    private var tcpStatus = "Neconectat"
    private val logs = StringBuilder()
    private var console: TextView? = null
    private var tcpCaption: TextView? = null
    private var consoleScroll: ScrollView? = null
    private var tcpHost = ""
    private var tcpPort = "5001"
    private var command = ""
    private var lineEnding = 0
    private var sdrGeneration = 0
    private var sdrSocket: Socket? = null
    private var sdrDemo = false
    private var sdrHost = ""
    private var sdrPort = "1234"
    private var sdrFrequency = "439.075"
    private var sdrRate = 1
    private var rxMode = RxMode.NFM
    @Volatile private var rxVolume = .45f
    @Volatile private var rxSquelch = -100f
    private var sdrGain = ""
    private var sdrPpm = "0"
    private var sdrDirectQ = false
    private val usbRequest = 7134
    private val usbPort = 12345
    private var usbPending = false
    private var sdrView: SdrSpectrumView? = null
    private var sdrStatus: TextView? = null
    private val rates = intArrayOf(250000,1024000,2048000,2400000)
    private val sdrHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun dp(n:Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        records = try { JSONArray(prefs.getString("devices","[]") ?: "[]") } catch (_:Exception) { JSONArray() }
        tcpHost = prefs.getString("tcpHost","") ?: ""
        tcpPort = prefs.getString("tcpPort","5001") ?: "5001"
        sdrHost = prefs.getString("sdrHost","") ?: ""
        sdrPort = prefs.getString("sdrPort","1234") ?: "1234"
        sdrFrequency = prefs.getString("sdrFrequency","439.075") ?: "439.075"
        sdrRate = prefs.getInt("sdrRate",1).coerceIn(0,3)
        rxMode = runCatching { RxMode.valueOf(prefs.getString("rxMode","NFM") ?: "NFM") }.getOrDefault(RxMode.NFM)
        sdrGain = prefs.getString("sdrGain","") ?: ""
        sdrPpm = prefs.getString("sdrPpm","0") ?: "0"
        draw()
    }
    override fun onConfigurationChanged(newConfig:Configuration) { super.onConfigurationChanged(newConfig); draw() }
    override fun onStop() { aprsPanel?.pause();rfPanel?.pause(); networkPanel?.close(); stopSdr(); super.onStop() }
    override fun onDestroy() { aprsPanel?.close();firmwarePanel?.close();mqttPanel?.close();serialPanel?.close();toolsPanel?.close();rfPanel?.close(); networkPanel?.close(); stopSdr(); generation++; runCatching { socket?.close() }; worker.shutdownNow(); super.onDestroy() }
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun shape(color:Int, radius:Int=12) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun text(value:String, size:Float=15f, color:Int=fg, bold:Boolean=false) = TextView(this).apply {
        this.text=value; textSize=size; setTextColor(color); if(bold) setTypeface(null,Typeface.BOLD)
    }
    private fun put(parent:LinearLayout, view:View, gap:Int=10) {
        parent.addView(view, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(gap) })
    }
    private fun button(value:String, onTap:()->Unit) = Button(this).apply { text=value; isAllCaps=false; setTextColor(accent); setOnClickListener { onTap() } }
    private fun edit(hintValue:String, value:String="", secret:Boolean=false) = EditText(this).apply {
        hint=hintValue; setText(value); setTextColor(fg); setHintTextColor(muted); textSize=15f; setSingleLine(true)
        inputType=if(secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    private fun card(parent:LinearLayout, title:String, detail:String?=null):LinearLayout {
        val c=col().apply { background=shape(panel); setPadding(dp(16),dp(15),dp(16),dp(12)) }
        put(c,text(title,18f,fg,true),6)
        if(detail!=null) put(c,text(detail,14f,muted),8)
        put(parent,c,12); return c
    }
    private fun title(name:String, desc:String) { put(body,text(name,28f,fg,true),5); put(body,text(desc,14f,muted),18) }
    private fun navigate(name:String) { if(screen!=name){screen=name;draw()} }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray){super.onRequestPermissionsResult(requestCode,permissions,grantResults);rfPanel?.permissionResult(requestCode);aprsPanel?.permissionResult(requestCode,grantResults)}
    private fun draw() {
        aprsPanel?.close();aprsPanel=null;firmwarePanel?.close();firmwarePanel=null;rfPanel?.close();rfPanel=null;networkPanel?.close();networkPanel=null;mqttPanel?.close();mqttPanel=null;serialPanel?.close();serialPanel=null;toolsPanel?.close();toolsPanel=null;decoderLog=null
        stopSdr(); sdrView=null; sdrStatus=null;
        console=null; tcpCaption=null; consoleScroll=null
        val root=col().apply { setBackgroundColor(bg); setPadding(dp(12),dp(10),dp(12),dp(6)) }
        if (android.os.Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener { v,i -> val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()); v.setPadding(b.left+dp(12),b.top+dp(10),b.right+dp(12),b.bottom+dp(6)); i }
        val header=row().apply { gravity=android.view.Gravity.CENTER_VERTICAL }
        val brand=col()
        put(brand,text("RADIO & IoT",22f,accent,true),0); put(brand,text("CONTROL CENTER   /   v0.6",11f,muted,true),0)
        header.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        header.addView(text("LOCAL",12f,accent,true)); put(root,header,14)
        val wide=resources.configuration.screenWidthDp>=760
        val frame=if(wide) row() else col()
        val nav=if(wide) col() else row()
        modules.forEach { label ->
            val t=text(label,14f,if(label==screen) accent else muted,label==screen).apply {
                setPadding(dp(12),dp(12),dp(12),dp(12)); if(label==screen) background=shape(panel,8); setOnClickListener{navigate(label)}
                isFocusable=true
            }
            nav.addView(t,LinearLayout.LayoutParams(if(wide) -1 else -2,-2))
        }
        if(wide) frame.addView(nav,LinearLayout.LayoutParams(dp(190),-1).apply{rightMargin=dp(12)})
        else frame.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled=false; addView(nav) },LinearLayout.LayoutParams(-1,-2))
        body=col().apply{setPadding(dp(4),dp(12),dp(4),dp(20))}
        val scroll=ScrollView(this).apply { isFillViewport=true; addView(body) }
        frame.addView(scroll,if(wide) LinearLayout.LayoutParams(0,-1,1f) else LinearLayout.LayoutParams(-1,0,1f))
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f))
        setContentView(root)
        when(screen) {
            "Acasă" -> home()
            "Echipamente" -> devices()
            "Consolă TCP" -> tcp()
            "Home Assistant" -> ha()
            "USB diagnostic" -> usb()
            "SDR" -> sdr()
            "RF Analyzer" -> {rfPanel=RfPanel(this,body);rfPanel?.render()}
            "Rețea" -> {networkPanel=NetworkPanel(this,body);networkPanel?.render()}
            "APRS" -> {aprsPanel=AprsPanel(this,body);aprsPanel?.render()}
            "Firmware" -> {firmwarePanel=FirmwarePanel(this,body);firmwarePanel?.render()}
            "MQTT" -> {mqttPanel=MqttPanel(this,body);mqttPanel?.render()}
            "USB Serial" -> {serialPanel=UsbSerialPanel(this,body);serialPanel?.render()}
            "AI / IoT" -> {toolsPanel=LocalToolsPanel(this,body);toolsPanel?.render()}
            else -> roadmap()
        }
    }
    private fun home(){
        title("Panou de control","Echipamente, rețea și diagnostic într-un singur loc.")
        listOf(
            Triple("Echipamente","${records.length()} înregistrate • inventar local","Echipamente"),
            Triple("MeshCore / Consolă TCP",tcpStatus+" • terminal text pentru servere TCP compatibile","Consolă TCP"),
            Triple("Home Assistant","Locația 1: ${haStatus[0]}  |  Locația 2: ${haStatus[1]}","Home Assistant"),
            Triple("USB diagnostic","Identificare dispozitive OTG după VID/PID","USB diagnostic"),
            Triple("SDR","Spectru, waterfall, audio și RTL-SDR USB","SDR"),
            Triple("RF Analyzer","Wi-Fi, BLE și celule mobile","RF Analyzer"),
            Triple("Rețea","IP-uri, camere, identificare și servicii LAN","Rețea"),
            Triple("APRS","Radtel BLE KISS, APRS-IS, mesaje și stații","APRS"),
            Triple("Firmware","Verificare fișiere și ESP32","Firmware"),
            Triple("MQTT","Broker, senzori rtl_433 și topicuri MeshCore","MQTT"),
            Triple("USB Serial","Consolă CDC ACM / CP210x","USB Serial"),
            Triple("AI / IoT","Server AI, ADS-B și ESPHome","AI / IoT")
        ).forEach{(n,d,dest)-> val c=card(body,n,d);put(c,button("Deschide"){navigate(dest)},0)}
        put(body,text("DATE LOCALE • Nu există cont obligatoriu sau telemetrie în această versiune.",12f,muted),4)
    }
    private fun saveDevices(){prefs.edit().putString("devices",records.toString()).apply()}
    private fun devices(){
        title("Echipamente","Inventar stocat pe telefon. Adaugă detalii, firmware și adrese.")
        put(body,button("+ Adaugă echipament"){deviceDialog(-1)},12)
        if(records.length()==0) put(body,text("Inventarul este gol. Adaugă primul echipament.",15f,muted))
        for(i in 0 until records.length()){
            val d=records.getJSONObject(i)
            val c=card(body,d.optString("name"),listOf(d.optString("type"),d.optString("address"),d.optString("notes")).filter{it.isNotBlank()}.joinToString(" • "))
            val r=row();r.addView(button("Editează"){deviceDialog(i)},LinearLayout.LayoutParams(0,-2,1f));r.addView(button("Șterge"){AlertDialog.Builder(this).setTitle("Ștergi echipamentul?").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->records.remove(i);saveDevices();draw()}.show()},LinearLayout.LayoutParams(0,-2,1f));put(c,r,0)
        }
    }
    private fun deviceDialog(index:Int){
        val existing=if(index>=0) records.getJSONObject(index) else JSONObject()
        val form=col().apply{setPadding(dp(20),dp(6),dp(20),dp(6))}
        val name=edit("Nume",existing.optString("name"));val type=edit("Tip / model",existing.optString("type"))
        val address=edit("Adresă / frecvență / port",existing.optString("address"));val notes=edit("Firmware / notițe",existing.optString("notes"))
        listOf(name,type,address,notes).forEach{put(form,it)}
        val dialog=AlertDialog.Builder(this).setTitle(if(index<0) "Echipament nou" else "Editează").setView(form).setNegativeButton("Renunță",null).setPositiveButton("Salvează",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(name.text.isBlank()){name.error="Introdu numele";return@setOnClickListener}
            val d=JSONObject().put("name",name.text.toString()).put("type",type.text.toString()).put("address",address.text.toString()).put("notes",notes.text.toString())
            if(index<0)records.put(d) else records.put(index,d);saveDevices();dialog.dismiss();draw()
        }};dialog.show()
    }
    private fun watch(e:EditText,f:(String)->Unit){e.addTextChangedListener(object:android.text.TextWatcher{
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){f(s.toString())}
        override fun afterTextChanged(s:android.text.Editable?){}
    })}
    private fun appendLog(value:String) {
        logs.append(value);if(logs.length>24000)logs.delete(0,logs.length-24000)
        console?.text=logs.toString()
        consoleScroll?.post{consoleScroll?.fullScroll(View.FOCUS_DOWN)}
    }
    private fun updateTcp(value:String){tcpStatus=value;tcpCaption?.text=value}
    private fun disconnect(){generation++;val old=socket;socket=null;runCatching{old?.close()};updateTcp("Neconectat");appendLog("\n[Deconectat]\n")}
    private fun tcp(){
        title("Consolă TCP","Pentru servicii TCP text; nu este client SSH, Telnet sau protocol binar.")
        val c=card(body,"Conexiune","Folosește IP local ori Tailscale. Portul 5001 este doar un exemplu.")
        val host=edit("IP sau hostname",tcpHost);val port=edit("Port",tcpPort).apply{inputType=InputType.TYPE_CLASS_NUMBER}
        watch(host){tcpHost=it};watch(port){tcpPort=it};put(c,host);put(c,port)
        tcpCaption=text(tcpStatus,14f,accent);put(c,tcpCaption!!)
        val r=row();r.addView(button("Conectează"){connect()},LinearLayout.LayoutParams(0,-2,1f));r.addView(button("Deconectează"){disconnect()},LinearLayout.LayoutParams(0,-2,1f));put(c,r,0)
        val terminal=card(body,"Jurnal")
        console=text(logs.toString(),13f,accent).apply{typeface=Typeface.MONOSPACE;setTextIsSelectable(true);setPadding(dp(9),dp(8),dp(9),dp(8))}
        consoleScroll=ScrollView(this).apply{setBackgroundColor(bg);addView(console)}
        terminal.addView(consoleScroll,LinearLayout.LayoutParams(-1,dp(210)))
        put(terminal,button("Golește jurnalul"){logs.setLength(0);console?.text=""})
        val cmd=edit("Comandă (ex. get wifi.status)",command);watch(cmd){command=it};put(terminal,cmd)
        val ending=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("LF","CRLF","Fără terminator"));setSelection(lineEnding);onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onItemSelected(p:AdapterView<*>?,v:View?,pos:Int,id:Long){lineEnding=pos}
            override fun onNothingSelected(p:AdapterView<*>?){}
        }};put(terminal,ending)
        put(terminal,button("Trimite comanda"){
            val s=socket;val value=command
            if(s==null||s.isClosed||!s.isConnected){appendLog("\n[Nu există conexiune]\n");return@button}
            if(value.isBlank())return@button
            val suffix=listOf("\n","\r\n","")[lineEnding]
            appendLog("> "+value+"\n")
            worker.execute{try{synchronized(s){s.getOutputStream().write((value+suffix).toByteArray(Charsets.UTF_8));s.getOutputStream().flush()}}catch(e:Exception){runOnUiThread{appendLog("[Eroare trimitere: ${e.message}]\n")}}}
        },0)
    }
    private fun connect(){
        val host=tcpHost.trim();val port=tcpPort.toIntOrNull()
        if(host.isBlank()||port==null||port !in 1..65535){appendLog("[Adresă sau port invalid]\n");return}
        disconnect();prefs.edit().putString("tcpHost",host).putString("tcpPort",port.toString()).apply()
        val current=++generation;val s=Socket();socket=s;updateTcp("Conectare…")
        worker.execute{
            try{
                s.connect(InetSocketAddress(host,port),5000)
                runOnUiThread{if(current==generation){updateTcp("Conectat la $host:$port");appendLog("[Conectat]\n")}}
                val reader=s.getInputStream().reader(Charsets.UTF_8);val buf=CharArray(1024)
                while(!s.isClosed){val n=reader.read(buf);if(n<0)break;val received=String(buf,0,n);runOnUiThread{if(current==generation)appendLog(received)}}
            }catch(e:Exception){runOnUiThread{if(current==generation)appendLog("\n[Eroare: ${e.message}]\n")}}
            finally{runCatching{s.close()};runOnUiThread{if(current==generation){socket=null;updateTcp("Neconectat")}}}
        }
    }
    private fun ha(){
        title("Home Assistant","Două locații, citire REST. Nicio comandă de control în v0.1.")
        val r=row();(0..1).forEach{i->r.addView(button(if(haSlot==i)"● Locația ${i+1}" else "Locația ${i+1}"){haSlot=i;draw()},LinearLayout.LayoutParams(0,-2,1f))};put(body,r)
        val slot=haSlot
        val c=card(body,"Locația ${slot+1}",haStatus[slot])
        val url=edit("https://adresa-serverului",prefs.getString("haUrl$slot","") ?: "")
        val token=edit("Token de acces (doar în memorie)",tokens[slot],true)
        watch(url){prefs.edit().putString("haUrl$slot",it).apply()};watch(token){tokens[slot]=it}
        put(c,url);put(c,token);put(c,text("HTTPS recomandat. HTTP doar într-o rețea de încredere / tunel Tailscale. Tokenul nu se salvează pe disc.",12f,muted))
        put(c,button("Citește entitățile"){val u=url.text.toString().trim();val t=token.text.toString().trim()
            if(t.isEmpty()){token.error="Token necesar";return@button}
            if(u.startsWith("http://")) AlertDialog.Builder(this).setTitle("Conexiune HTTP").setMessage("Tokenul nu este criptat la nivel HTTP. Continuă numai prin rețea privată de încredere (de exemplu Tailscale).").setNegativeButton("Renunță",null).setPositiveButton("Continuă"){_,_->fetchHa(slot,u,t)}.show() else fetchHa(slot,u,t)
        })
        val data=haData[slot] ?: return
        val search=edit("Filtrează entități");put(body,search)
        val list=col();put(body,list,0)
        fun filter(q:String){list.removeAllViews();var shown=0;var matches=0
            for(i in 0 until data.length()){val d=data.optJSONObject(i)?:continue;val id=d.optString("entity_id");val n=d.optJSONObject("attributes")?.optString("friendly_name",id)?:id;val state=d.optString("state");val unit=d.optJSONObject("attributes")?.optString("unit_of_measurement")?:""
                if(!(n+" "+id+" "+state).contains(q,ignoreCase=true))continue;matches++;if(shown>=120)continue;shown++
                val item=card(list,n,id);put(item,text("$state $unit",20f,accent,true),0)
            };put(list,text("$shown din $matches rezultate • filtrează pentru a vedea altele",12f,muted))}
        filter("");watch(search){filter(it)}
    }
    private fun fetchHa(slot:Int,base:String,token:String){
        val u=try{URL(base.trimEnd('/')+"/api/states")}catch(e:Exception){Toast.makeText(this,"Adresă invalidă",Toast.LENGTH_SHORT).show();return}
        if(u.protocol !in listOf("http","https") || u.host.isBlank() || u.userInfo!=null || u.query!=null || u.ref!=null){Toast.makeText(this,"Folosește o adresă HTTP/HTTPS fără credențiale",Toast.LENGTH_LONG).show();return}
        haStatus[slot]="Se citesc entitățile…";draw()
        worker.execute{var conn:HttpURLConnection?=null
            try{
                val c=u.openConnection() as HttpURLConnection;conn=c;c.instanceFollowRedirects=false;c.requestMethod="GET";c.connectTimeout=8000;c.readTimeout=12000;c.setRequestProperty("Authorization","Bearer $token");c.setRequestProperty("Accept","application/json")
                val status=c.responseCode;if(status!=200)throw IllegalStateException("HTTP $status")
                val data=JSONArray(c.inputStream.bufferedReader().use{it.readText()})
                runOnUiThread{haData[slot]=data;haStatus[slot]="${data.length()} entități citite";if(screen=="Home Assistant"&&haSlot==slot)draw()}
            }catch(e:Exception){runOnUiThread{haData[slot]=null;haStatus[slot]="Eroare: ${e.message}";if(screen=="Home Assistant"&&haSlot==slot)draw()}}finally{conn?.disconnect()}
        }
    }
    private fun usb(){
        title("USB diagnostic","Enumerare USB Host; fără citire, scriere sau actualizare firmware.")
        put(body,button("Actualizează lista"){draw()})
        val manager=getSystemService(USB_SERVICE) as UsbManager
        if(manager.deviceList.isEmpty())put(body,text("Niciun dispozitiv USB detectat. Conectează adaptorul OTG sau hub-ul.",15f,muted))
        manager.deviceList.values.forEach{d->
            val vid="%04X".format(d.vendorId);val pid="%04X".format(d.productId)
            val c=card(body,d.productName ?: "Dispozitiv USB","VID $vid • PID $pid")
            put(c,text("Interfețe: ${d.interfaceCount} • Clasă: ${d.deviceClass}",14f,muted),0)
        }
    }
    private fun stopSdr(){
        sdrGeneration++;sdrDemo=false;sdrHandler.removeCallbacksAndMessages(null)
        val old=sdrSocket;sdrSocket=null;runCatching{old?.close()}
        sdrStatus?.text="Oprit"
    }
    private fun sdr(){
        title("SDR Receiver","Spectru, waterfall și audio analogic • RTL-TCP / USB OTG.")
        val chart=card(body,"Spectru RF")
        val view=SdrSpectrumView(this);sdrView=view
        chart.addView(view,LinearLayout.LayoutParams(-1,dp(if(resources.configuration.screenWidthDp>=760) 420 else 310)))
        sdrStatus=text("Oprit",14f,accent);put(chart,sdrStatus!!,0)
        val c=card(body,"Receptor","RTL-SDR în rețea sau conectat prin USB OTG cu aplicația externă SDR Driver.")
        val mode=Spinner(this).apply{
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,RxMode.values().map{it.name});setSelection(rxMode.ordinal)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,v:View?,position:Int,id:Long){rxMode=RxMode.values()[position]}
            }
        };put(c,text("Mod recepție",13f,muted));put(c,mode)
        fun control(label:String,min:Int,max:Int,value:Int,show:(Int)->String,change:(Int)->Unit){
            val caption=text("$label: ${show(value)}",13f,muted);put(c,caption,0)
            val bar=SeekBar(this).apply{this.max=max-min;progress=value-min;setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(b:SeekBar?){}
                override fun onStopTrackingTouch(b:SeekBar?){}
                override fun onProgressChanged(b:SeekBar?,p:Int,byUser:Boolean){val v=p+min;caption.text="$label: ${show(v)}";change(v)}
            })};put(c,bar)
        }
        control("Volum",0,100,(rxVolume*100).toInt(),{"$it%"}){rxVolume=it/100f}
        control("Squelch",-100,-20,rxSquelch.toInt(),{if(it==-100)"oprit" else "$it dBFS"}){rxSquelch=it.toFloat()}
        val host=edit("IP sau hostname",sdrHost);watch(host){sdrHost=it}
        val port=edit("Port RTL-TCP",sdrPort).apply{inputType=InputType.TYPE_CLASS_NUMBER};watch(port){sdrPort=it}
        val freq=edit("Frecvență centrală în MHz",sdrFrequency).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL};watch(freq){sdrFrequency=it}
        put(c,host);put(c,port);put(c,freq)
        val presets=row()
        listOf("FM 100" to "100.0","VHF 145.5" to "145.5","UHF 439.075" to "439.075","HF 7.1" to "7.1").forEach{(n,f)->presets.addView(button(n){freq.setText(f);mode.setSelection(when(n){ "FM 100"->RxMode.WFM.ordinal;"HF 7.1"->RxMode.LSB.ordinal;else->RxMode.NFM.ordinal })},LinearLayout.LayoutParams(0,-2,1f))}
        put(c,presets)
        val gain=edit("Gain dB (gol = automat)",sdrGain).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED};watch(gain){sdrGain=it};put(c,gain)
        val ppm=edit("Corecție PPM",sdrPpm).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED};watch(ppm){sdrPpm=it};put(c,ppm)
        put(c,CheckBox(this).apply{text="Direct sampling Q (RTL-SDR V3 HF, nu V4)";isChecked=sdrDirectQ;setOnCheckedChangeListener{_,v->sdrDirectQ=v}})
        put(c,text("Rată de eșantionare (MS/s)",13f,muted))
        val rate=Spinner(this).apply{
            adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("0.250","1.024","2.048","2.400"));setSelection(sdrRate)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,v:View?,position:Int,id:Long){sdrRate=position}
            }
        };put(c,rate)
        put(c,CheckBox(this).apply{text="Decodare APRS AFSK 1200 (NFM)";isChecked=decodeAprs;setOnCheckedChangeListener{_,v->decodeAprs=v}})
        put(c,CheckBox(this).apply{text="Decodare ADS-B (1090 MHz, 2.4 MS/s)";isChecked=decodeAdsb;setOnCheckedChangeListener{_,v->decodeAdsb=v}})
        put(c,CheckBox(this).apply{text="OOK PWM experimental • 433 MHz, prag -20 dBFS";isChecked=decodeOok;setOnCheckedChangeListener{_,v->decodeOok=v}})
        put(c,button("Preset OOK 433.92"){freq.setText("433.92");rxMode=RxMode.SPECTRUM;sdrRate=0;decodeAprs=false;decodeAdsb=false;decodeOok=true;draw()})
        put(c,button("Preset APRS 144.800"){freq.setText("144.800");rxMode=RxMode.NFM;decodeAprs=true;decodeAdsb=false;decodeOok=false;draw()})
        put(c,button("Preset ADS-B 1090"){freq.setText("1090.0");rxMode=RxMode.SPECTRUM;sdrRate=3;decodeAdsb=true;decodeAprs=false;decodeOok=false;draw()})
        val r=row()
        r.addView(button("RTL-TCP"){startSdr(false)},LinearLayout.LayoutParams(0,-2,1.4f))
        r.addView(button("DEMO"){startSdr(true)},LinearLayout.LayoutParams(0,-2,1f))
        r.addView(button("Stop"){stopSdr()},LinearLayout.LayoutParams(0,-2,1f))
        put(c,r,0)
        put(c,button("USB OTG • conectează receptor"){launchSdrUsb()})
        put(c,button("Instalează SDR Driver"){try{startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://play.google.com/store/apps/details?id=marto.rtl_tcp_andro")))}catch(_:Exception){sdrStatus?.text="Nu se poate deschide magazinul"}})
        val journal=card(body,"Decodare digitală • experimental");decoderLog=text("",13f,accent).apply{setTextIsSelectable(true)};put(journal,decoderLog!!)
        put(body,text("Schimbarea frecvenței, modului sau ratei se aplică prin reconectare. dBFS relativ, nu dBm calibrat. WFM mono; fără RDS, DMR, C4FM sau DAB. Telefonul nu expune I/Q brut din modemul intern.",13f,muted))
    }
    private fun launchSdrUsb(){
        stopSdr()
        val args="iqsrc://-a 127.0.0.1 -p $usbPort -s ${rates[sdrRate]}"
        val intent=android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(args)).setPackage("marto.rtl_tcp_andro")
        try{usbPending=true;startActivityForResult(intent,usbRequest)}
        catch(e:Exception){usbPending=false;sdrStatus?.text="Instalează SDR Driver și conectează RTL-SDR prin OTG."}
    }
    @Deprecated("Driver uses activity result contract")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:android.content.Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==FirmwarePanel.FILE_REQUEST){firmwarePanel?.fileResult(resultCode,data);return}
        if(requestCode!=usbRequest)return
        val pending=usbPending;usbPending=false
        if(!pending||screen!="SDR")return
        if(resultCode==RESULT_OK) startSdr(false,true)
        else sdrStatus?.text=data?.getStringExtra("detailed_exception_message") ?: "Driver USB anulat sau indisponibil"
    }
    private fun startSdr(demo:Boolean,local:Boolean=false){
        val mhz=sdrFrequency.replace(',','.').toDoubleOrNull()
        if(mhz==null||!mhz.isFinite()||mhz<0.001||mhz>4294.967){sdrStatus?.text="Frecvență invalidă";return}
        val hz=(mhz*1e6).toLong();val sampleRate=rates[sdrRate];val port=if(local)usbPort else sdrPort.toIntOrNull();val host=if(local)"127.0.0.1" else sdrHost.trim()
        if(!demo&&(host.isBlank()||port==null||port !in 1..65535)){sdrStatus?.text="Introdu un IP și port valid";return}
        val gain=if(sdrGain.isBlank())null else sdrGain.replace(',','.').toDoubleOrNull()
        val ppm=sdrPpm.toIntOrNull()
        if(!demo&&((sdrGain.isNotBlank()&&(gain==null||!gain.isFinite()||gain !in -10.0..60.0))||ppm==null||ppm !in -200..200)){sdrStatus?.text="Gain sau PPM invalid";return}
        val ook=decodeOok;val aprs=decodeAprs&&rxMode==RxMode.NFM;val adsb=decodeAdsb&&sampleRate==2400000&&kotlin.math.abs(mhz-1090.0)<0.001;val mode=rxMode;val direct=if(sdrDirectQ)2 else null
        stopSdr();decoderLog?.text="";val current=sdrGeneration
        prefs.edit().putString("sdrHost",sdrHost).putString("sdrPort",sdrPort).putString("sdrFrequency",sdrFrequency).putInt("sdrRate",sdrRate).putString("rxMode",mode.name).putString("sdrGain",sdrGain).putString("sdrPpm",sdrPpm).apply()
        sdrView?.reset(hz,sampleRate,if(demo)"DEMO · SEMNAL SIMULAT" else if(local)"USB OTG · ${mode.name}" else "RTL-TCP · ${mode.name}")
        if(demo){
            sdrDemo=true;sdrStatus?.text="DEMO • date simulate, nu recepție radio"
            val fft=SdrFft();val random=java.util.Random(43)
            val iq=ByteArray(2048);var phase=0.0
            val task=object:Runnable{override fun run(){
                if(!sdrDemo||sdrGeneration!=current)return
                for(i in 0 until 1024){
                    val p=2*Math.PI*i/1024;val a=0.47+0.07*kotlin.math.sin(phase)
                    val x=a*kotlin.math.cos(p*112)+0.16*kotlin.math.cos(-p*183)+random.nextGaussian()*0.10
                    val y=a*kotlin.math.sin(p*112)+0.16*kotlin.math.sin(-p*183)+random.nextGaussian()*0.10
                    iq[i*2]=(127.5+x*127.5).toInt().coerceIn(0,255).toByte();iq[i*2+1]=(127.5+y*127.5).toInt().coerceIn(0,255).toByte()
                }
                phase+=0.1;sdrView?.frame(fft.spectrum(iq));sdrHandler.postDelayed(this,100)
            }};sdrHandler.post(task);return
        }
        val sock=Socket();sdrSocket=sock;sdrStatus?.text="Conectare la $host:$port…"
        worker.execute{
            var audio:SdrAudio?=null
            try{
                val input=RtlTcp.connect(sock,host,port!!,hz,sampleRate,gain?.let{(it*10).toInt()},ppm?:0,direct)
                val demod=if(mode==RxMode.SPECTRUM)null else SdrDemodulator(sampleRate,mode)
                if(demod!=null)audio=SdrAudio()
                runOnUiThread{if(sdrGeneration==current)sdrStatus?.text="RTL0 conectat • frecvență solicitată $mhz MHz"}
                val emit:(String)->Unit={message->runOnUiThread{if(sdrGeneration==current)decoderLog?.let{it.text=(it.text.toString()+"\n"+message).takeLast(16000)}}}
                val aprsDecoder=if(aprs)AfskAprs(emit)else null
                val adsbDecoder=if(adsb)AdsbDecoder(emit)else null
                val ookDecoder=if(ook)OokDecoder(sampleRate,.01,emit)else null
                val fft=SdrFft();val bytes=ByteArray(16384);var last=0L
                while(!sock.isClosed){
                    input.readFully(bytes)
                    if(demod!=null){val pcm=demod.process(bytes,if(aprsDecoder!=null)1f else rxVolume,rxSquelch);aprsDecoder?.feed(pcm);audio?.write(if(aprsDecoder!=null)ShortArray(pcm.size){(pcm[it]*rxVolume).toInt().toShort()}else pcm)}
                    adsbDecoder?.feed(bytes);ookDecoder?.feed(bytes)
                    val now=System.nanoTime()
                    if(now-last>=100_000_000L){
                        last=now;val powers=DoubleArray(1024)
                        for(offset in 0 until bytes.size step 2048){val spec=fft.spectrum(bytes,offset);for(i in spec.indices)powers[i]+=Math.pow(10.0,spec[i]/10.0)}
                        val frame=FloatArray(1024){(10*Math.log10((powers[it]/8).coerceAtLeast(1e-16))).toFloat()}
                        val db=demod?.powerDbfs
                        runOnUiThread{if(current==sdrGeneration){sdrView?.frame(frame);if(db!=null)sdrStatus?.text="${if(local)"USB" else "RTL-TCP"} · ${mode.name} · ${"%.1f".format(db)} dBFS · $mhz MHz (solicitat)"}}
                    }
                }
            }catch(e:Exception){runOnUiThread{if(current==sdrGeneration)sdrStatus?.text="Eroare RTL-TCP: ${e.message}"}}
            finally{audio?.close();runCatching{sock.close()};runOnUiThread{if(current==sdrGeneration)sdrSocket=null}}
        }
    }
    private fun roadmap(){
        title("Plan dezvoltare","Funcții rămase pentru versiunile viitoare.")
        listOf("USB Serial" to "FTDI și CH340; validare fizică CDC ACM / CP210x.","MeshCore" to "Protocol Companion BLE/USB, noduri, mesaje și repetor.","Radio Manager" to "Import/export canale CSV; drivere individuale pentru Yaesu, Radtel și Baofeng.","Firmware" to "Arhivă, verificare model și checksum; flash numai după validare.","APRS / SDR" to "APRS și ADS-B: validare fizică; DMR/C4FM, RDS, stereo WFM și driver USB integrat.","AI local" to "Motor de inferență inclus în APK; clientul HTTP există deja.").forEach{card(body,it.first,it.second)}
    }
}
