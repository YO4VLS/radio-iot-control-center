package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.text.InputType
import android.view.View
import android.view.DragEvent
import android.view.Gravity
import android.content.ClipData
import android.content.ClipboardManager
import android.view.WindowInsets
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.util.concurrent.Executors

/** Stable module IDs and defensive handling of removed/added modules. */
object HomeOrder {
    fun normalize(defaults:List<String>,saved:List<String>):List<String> =
        (saved.filter{it in defaults}.distinct()+defaults).distinct()
    fun move(order:List<String>,from:String,to:String):List<String>{
        val at=order.indexOf(to)
        if(from==to||at<0||from !in order)return order
        return order.toMutableList().apply{remove(from);add(at,from)}
    }
}
class MainActivity : Activity() {
    private val ui by lazy { PanelUi(this) }
    private val bg get() = ui.bg
    private val panel get() = ui.surface
    private val accent get() = ui.accent
    private val fg get() = ui.fg
    private val muted get() = ui.muted
    private val worker = Executors.newCachedThreadPool()
    private val prefs by lazy { getSharedPreferences("radio_iot", MODE_PRIVATE) }
    private lateinit var body: LinearLayout
    private var screen = "Acasă"
    private data class Module(val name:String, val description:String, val icon:String)
    private data class Group(val name:String, val icon:String, val modules:List<Module>)
    private val groups = listOf(
        Group("Radio", "radio", listOf(
            Module("APRS","KISS Bluetooth / USB / TCP și APRS-IS","pin"),
            Module("SDR","Spectru, waterfall și audio","wave"),
            Module("RF Analyzer","Wi-Fi, Bluetooth LE și celule mobile","radio"),
            Module("Consolă TCP","Terminal pentru MeshCore și alte servere","terminal")
        )),
        Group("Rețea", "network", listOf(
            Module("Rețea","Descoperă IP-uri, servicii și camere LAN","network")
        )),
        Group("IoT", "iot", listOf(
            Module("Home Assistant","Două locații · entități și stări","home"),
            Module("MQTT","Broker, rtl_433 și topicuri MeshCore","iot"),
            Module("AI / IoT","Server AI, ADS-B și ESPHome","iot")
        )),
        Group("Instrumente", "more", listOf(
            Module("Echipamente","Inventar local și notițe","inventory"),
            Module("USB diagnostic","Detectează dispozitivele OTG","usb"),
            Module("USB Serial","Consolă CDC ACM / CP210x","terminal"),
            Module("Firmware","Verifică fișiere și ESP32-S3","iot"),
            Module("Diagnostice","Jurnal local de erori și versiune","diagnostic"),
            Module("Plan dezvoltare","Limitele actuale și funcțiile viitoare","more")
        ))
    )
    private val wide get() = resources.configuration.screenWidthDp >= 760
    private fun groupPage(group:Group) = "group:" + group.name
    private fun currentGroup() = groups.firstOrNull { screen == groupPage(it) || it.modules.any { m -> m.name == screen } }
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
    private val haStatus = arrayOf("Neverificat","Neverificat")
    private val haCheckedAt = LongArray(2)
    private val haRequest = IntArray(2)
    private data class ScanSummary(val count:Int,val scope:String,val at:Long)
    private var lanSummary:ScanSummary?=null
    private var bleSummary:ScanSummary?=null
    private var meshcoreMessageAt=0L
    private var rfInitialTab=0
    private data class MetricViews(val container:LinearLayout,val label:String,val value:TextView,val detail:TextView)
    private val dashboardMetrics=mutableMapOf<String,MetricViews>()
    private val dashboardHandler=Handler(Looper.getMainLooper())
    private var dashboardResumed=false
    private val dashboardTicker=object:Runnable{
        override fun run(){
            if(!dashboardResumed||screen!="Acasă")return
            refreshDashboard()
            dashboardHandler.postDelayed(this,3000)
        }
    }
    private val goodStatus=Color.rgb(103,218,163)
    private val attentionStatus=Color.rgb(245,189,106)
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
    private fun prefString(key:String, fallback:String):String =
        runCatching { prefs.getString(key,fallback) ?: fallback }.getOrDefault(fallback)
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            records = runCatching { JSONArray(prefString("devices","[]")) }.getOrDefault(JSONArray())
            tcpHost = prefString("tcpHost","")
            tcpPort = prefString("tcpPort","5001")
            sdrHost = prefString("sdrHost","")
            sdrPort = prefString("sdrPort","1234")
            sdrFrequency = prefString("sdrFrequency","439.075")
            sdrRate = runCatching { prefs.getInt("sdrRate",1) }.getOrDefault(1).coerceIn(0,3)
            rxMode = runCatching { RxMode.valueOf(prefString("rxMode","NFM")) }.getOrDefault(RxMode.NFM)
            sdrGain = prefString("sdrGain","")
            sdrPpm = prefString("sdrPpm","0")
            // Start on the dashboard unless the user opened the APRS tracker notification.
            if(intent?.getBooleanExtra("open_aprs",false)==true)screen="APRS"
            draw()
        } catch(e:Exception) {
            CrashJournal.record(this,"Pornire",e)
            showRecovery()
        }
    }
    override fun onNewIntent(intent:android.content.Intent){
        super.onNewIntent(intent);setIntent(intent)
        if(intent.getBooleanExtra("open_aprs",false))navigate("APRS")
    }
    override fun onConfigurationChanged(newConfig:Configuration) {
        super.onConfigurationChanged(newConfig)
        draw()
    }
    private fun safeClose(area:String, close:()->Unit) {
        try { close() } catch(e:Exception) { CrashJournal.record(this,area,e) }
    }
    private fun closePanels() {
        dashboardHandler.removeCallbacks(dashboardTicker);dashboardMetrics.clear()
        safeClose("APRS — închidere"){aprsPanel?.close()};aprsPanel=null
        safeClose("Firmware — închidere"){firmwarePanel?.close()};firmwarePanel=null
        safeClose("RF — închidere"){rfPanel?.close()};rfPanel=null
        safeClose("Rețea — închidere"){networkPanel?.close()};networkPanel=null
        safeClose("MQTT — închidere"){mqttPanel?.close()};mqttPanel=null
        safeClose("USB Serial — închidere"){serialPanel?.close()};serialPanel=null
        safeClose("IoT — închidere"){toolsPanel?.close()};toolsPanel=null
        safeClose("SDR — închidere"){stopSdr()};sdrView=null;sdrStatus=null;decoderLog=null
        console=null;tcpCaption=null;consoleScroll=null
    }
    override fun onResume() {
        super.onResume()
        dashboardResumed=true
        startDashboardTicker();aprsPanel?.resume()
    }
    override fun onStop() {
        dashboardResumed=false
        dashboardHandler.removeCallbacks(dashboardTicker)
        safeClose("APRS — pauză"){aprsPanel?.pause()}
        safeClose("RF — pauză"){rfPanel?.pause()}
        safeClose("Rețea — pauză"){networkPanel?.close()}
        safeClose("SDR — pauză"){stopSdr()}
        super.onStop()
    }
    override fun onDestroy() {
        closePanels(); generation++; runCatching { socket?.close() }; worker.shutdownNow()
        super.onDestroy()
    }
    @Deprecated("Back navigation")
    override fun onBackPressed() {
        if(screen=="Acasă") super.onBackPressed()
        else if(screen.startsWith("group:")) navigate("Acasă")
        else navigate(currentGroup()?.let{groupPage(it)} ?: "Acasă")
    }
    private fun col() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun shape(color:Int, radius:Int=16) = ui.shape(color,radius)
    private fun text(value:String, size:Float=15f, color:Int=fg, bold:Boolean=false) = TextView(this).apply {
        this.text=value; textSize=size; setTextColor(color); if(bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL); setLineSpacing(dp(2).toFloat(),1f)
    }
    private fun put(parent:LinearLayout, view:View, gap:Int=10) {
        parent.addView(view, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=dp(gap) })
    }
    private fun button(value:String, onTap:()->Unit) = ui.button(value,onTap)
    private fun edit(hintValue:String, value:String="", secret:Boolean=false) = EditText(this).apply {
        hint=hintValue; setText(value); setTextColor(fg); setHintTextColor(muted); textSize=15f; setSingleLine(true)
        inputType=if(secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    private fun card(parent:LinearLayout, title:String, detail:String?=null):LinearLayout {
        val c=col().apply { background=ui.shape(panel,18,ui.stroke); setPadding(dp(16),dp(16),dp(16),dp(12)) }
        put(c,text(title,18f,fg,true),6)
        if(detail!=null) put(c,text(detail,14f,muted),8)
        put(parent,c,12); return c
    }
    private fun title(name:String, desc:String) { put(body,text(name,28f,fg,true),5); put(body,text(desc,14f,muted),18) }
    private fun navigate(name:String) { if(screen!=name){screen=name;draw()} }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        ui.action("Permisiuni RF"){rfPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni APRS"){aprsPanel?.permissionResult(requestCode,grantResults)}
    }
    private fun navItem(label:String, icon:String, active:Boolean, horizontal:Boolean, destination:String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = if(horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if(horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
            background = ui.ripple(if(active) Color.rgb(32,64,70) else Color.TRANSPARENT,14)
            setPadding(dp(if(horizontal)12 else 3),dp(9),dp(if(horizontal)12 else 3),dp(9))
            minimumHeight=dp(54);isClickable=true;isFocusable=true
            contentDescription=label;tag="nav:$destination";isSelected=active
            setOnClickListener{navigate(destination)}
        }
        val iconView=ModuleIcon(this,icon,if(active)accent else muted)
        c.addView(iconView,LinearLayout.LayoutParams(dp(23),dp(23)).apply {
            if(horizontal)rightMargin=dp(11) else bottomMargin=dp(3)
        })
        c.addView(text(label,if(horizontal)14f else 11f,if(active)accent else muted,active).apply {
            gravity=if(horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
            maxLines=2
        },LinearLayout.LayoutParams(if(horizontal)0 else -1,-2,if(horizontal)1f else 0f))
        return c
    }
    private fun draw() {
        closePanels()
        try {
            drawShell()
        } catch(e:Exception) {
            CrashJournal.record(this,"Interfață",e)
            showRecovery()
        }
    }
    private fun drawShell() {
        val root=col().apply { setBackgroundColor(bg);setPadding(dp(14),dp(12),dp(14),dp(10)) }
        if(android.os.Build.VERSION.SDK_INT>=30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v,i ->
                val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left+dp(14),b.top+dp(10),b.right+dp(14),b.bottom+dp(8));i
            }
        }
        val header=row().apply{gravity=Gravity.CENTER_VERTICAL}
        val logo=ModuleIcon(this,"radio",accent).apply {
            background=shape(Color.rgb(26,60,65),13);setPadding(dp(9),dp(9),dp(9),dp(9))
        }
        header.addView(logo,LinearLayout.LayoutParams(dp(46),dp(46)).apply{rightMargin=dp(12)})
        val brand=col()
        put(brand,text("Radio & IoT",22f,fg,true),0)
        put(brand,text("CONTROL CENTER",10f,muted,true).apply{letterSpacing=.12f},0)
        header.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        val diag=navItem("Jurnal","diagnostic",screen=="Diagnostice",false,"Diagnostice")
        header.addView(diag,LinearLayout.LayoutParams(dp(60),-2))
        put(root,header,12)
        val frame=if(wide)row() else col()
        if(wide) {
            val nav=col().apply{background=ui.shape(panel,18,ui.stroke);setPadding(dp(8),dp(10),dp(8),dp(10))}
            put(nav,navItem("Acasă","home",screen=="Acasă",true,"Acasă"),4)
            groups.forEach { group ->
                put(nav,text(group.name.uppercase(),11f,muted,true).apply{setPadding(dp(12),dp(12),dp(4),dp(4));letterSpacing=.08f},2)
                group.modules.forEach { m -> put(nav,navItem(m.name,m.icon,screen==m.name,true,m.name),2) }
            }
            val sidebar=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false;addView(nav)}
            frame.addView(sidebar,LinearLayout.LayoutParams(dp(218),-1).apply{rightMargin=dp(18)})
        }
        body=col().apply {setPadding(dp(if(wide)4 else 0),dp(6),dp(if(wide)12 else 0),dp(18))}
        val scroll=ScrollView(this).apply{isFillViewport=true;addView(body);isVerticalScrollBarEnabled=false}
        frame.addView(scroll,if(wide)LinearLayout.LayoutParams(0,-1,1f)else LinearLayout.LayoutParams(-1,0,1f))
        if(!wide) {
            val nav=row().apply {background=ui.shape(panel,18,ui.stroke);setPadding(dp(5),dp(4),dp(5),dp(4))}
            nav.addView(navItem("Acasă","home",screen=="Acasă",false,"Acasă"),LinearLayout.LayoutParams(0,-2,1f))
            groups.forEach{g->nav.addView(navItem(g.name,g.icon,currentGroup()==g,false,groupPage(g)),LinearLayout.LayoutParams(0,-2,1f))}
            frame.addView(nav,LinearLayout.LayoutParams(-1,-2))
        }
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f));setContentView(root);root.requestApplyInsets()
        try {
            when(screen) {
                "Acasă" -> home()
                "Echipamente" -> devices()
                "Consolă TCP" -> tcp()
                "Home Assistant" -> ha()
                "USB diagnostic" -> usb()
                "SDR" -> sdr()
                "RF Analyzer" -> {
                    rfPanel=RfPanel(this,body){count->bleSummary=ScanSummary(count,"BLE",System.currentTimeMillis())}
                    rfPanel?.render(rfInitialTab);rfInitialTab=0
                }
                "Rețea" -> {
                    networkPanel=NetworkPanel(this,body){count,scope->lanSummary=ScanSummary(count,scope,System.currentTimeMillis())}
                    networkPanel?.render()
                }
                "APRS" -> {aprsPanel=AprsPanel(this,body);aprsPanel?.render()}
                "Firmware" -> {firmwarePanel=FirmwarePanel(this,body);firmwarePanel?.render()}
                "MQTT" -> {mqttPanel=MqttPanel(this,body){meshcoreMessageAt=System.currentTimeMillis()};mqttPanel?.render()}
                "USB Serial" -> {serialPanel=UsbSerialPanel(this,body);serialPanel?.render()}
                "AI / IoT" -> {toolsPanel=LocalToolsPanel(this,body);toolsPanel?.render()}
                "Diagnostice" -> diagnostics()
                "Plan dezvoltare" -> roadmap()
                else -> currentGroup()?.let{groupOverview(it)} ?: home()
            }
        } catch(e:Exception) {
            CrashJournal.record(this,"Modul: $screen",e)
            closePanels();body.removeAllViews()
            title("Modul indisponibil","Celelalte module pot fi folosite. Detaliile sunt în jurnalul local.")
            put(body,button("Încearcă din nou"){draw()})
            put(body,button("Deschide diagnostice"){navigate("Diagnostice")})
            put(body,button("Înapoi la Acasă"){navigate("Acasă")})
        }
    }
    private fun showRecovery() {
        closePanels()
        val r=col().apply{setBackgroundColor(bg);setPadding(dp(24),dp(60),dp(24),dp(24))}
        put(r,text("Radio & IoT • recuperare",24f,fg,true))
        put(r,text("Interfața nu a putut fi inițializată. Jurnalul se păstrează local.",15f,muted))
        put(r,button("Copiază jurnal"){copyDiagnostics()})
        put(r,button("Reîncearcă"){screen="Acasă";draw()})
        setContentView(r)
    }
    private fun copyDiagnostics() {
        val value = CrashJournal.read(this).ifBlank{"Nicio eroare înregistrată."}
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(
            ClipData.newPlainText("Radio & IoT — diagnostice", "Versiune 0.11.0 / Android SDK ${android.os.Build.VERSION.SDK_INT}\n$value"))
        Toast.makeText(this,"Jurnal copiat",Toast.LENGTH_SHORT).show()
    }
    private fun diagnostics() {
        title("Diagnostice","Versiune 0.11.0 · Android SDK ${android.os.Build.VERSION.SDK_INT}. Jurnal local, fără trimitere automată.")
        val c=card(body,"Jurnal de erori")
        val value=CrashJournal.read(this)
        put(c,text(value.ifBlank{"Nu există erori înregistrate în această versiune."},13f,muted).apply {
            typeface=Typeface.MONOSPACE;setTextIsSelectable(true)
        })
        put(c,button("Copiază jurnal"){copyDiagnostics()})
        put(c,button("Golește jurnalul"){AlertDialog.Builder(this).setTitle("Ștergi jurnalul local?").setNegativeButton("Renunță",null)
            .setPositiveButton("Șterge"){_,_->CrashJournal.clear(this);draw()}.show()})
    }
    private fun moduleTile(m:Module,dest:String=m.name):LinearLayout {
        val c=col().apply {
            background=ui.ripple(panel,18,ui.stroke);setPadding(dp(14),dp(14),dp(14),dp(14))
            minimumHeight=dp(136);isClickable=true;isFocusable=true;contentDescription=m.name;tag="module:${m.name}"
            setOnClickListener{navigate(dest)}
        }
        val badge=ModuleIcon(this,m.icon,accent).apply{background=shape(Color.rgb(29,60,66),11)}
        c.addView(badge,LinearLayout.LayoutParams(dp(38),dp(38)).apply{bottomMargin=dp(10)})
        put(c,text(m.name,17f,fg,true),4)
        put(c,text(m.description,13f,muted),0)
        return c
    }
    private fun tiles(modules:List<Module>) {
        val columns=if(wide && resources.configuration.screenWidthDp>=1040)3 else if(resources.configuration.screenWidthDp>=350)2 else 1
        modules.chunked(columns).forEach { entries ->
            val r=row().apply{gravity=Gravity.TOP}
            entries.forEachIndexed{i,m->
                r.addView(moduleTile(m),LinearLayout.LayoutParams(0,-2,1f).apply{if(i!=columns-1)rightMargin=dp(10)})
            }
            repeat(columns-entries.size){r.addView(View(this),LinearLayout.LayoutParams(0,1,1f))}
            put(body,r,10)
        }
    }
    private fun groupOverview(g:Group) {
        title(g.name,when(g.name){"Radio"->"Receptoare, TNC și diagnostic RF";"Rețea"->"Descoperire și identificare în rețeaua locală";"IoT"->"Senzori, automatizări și servicii";else->"Administrare și configurație"})
        tiles(g.modules)
    }
    private fun homeIds():List<String> {
        val defaults=groups.flatMap{it.modules}.map{it.name}
        val saved=runCatching{val j=JSONArray(prefString("homeOrder","[]"));(0 until j.length()).map{j.optString(it)}}.getOrDefault(emptyList())
        return HomeOrder.normalize(defaults,saved)
    }
    private fun saveHomeIds(ids:List<String>){prefs.edit().putString("homeOrder",JSONArray(ids).toString()).apply()}
    private fun homeTiles(grid:LinearLayout){
        grid.removeAllViews()
        val byId=groups.flatMap{it.modules}.associateBy{it.name}
        val ids=homeIds()
        val columns=if(wide&&resources.configuration.screenWidthDp>=1040)3 else if(resources.configuration.screenWidthDp>=350)2 else 1
        val scroll=body.parent as? ScrollView
        var direction=0
        val autoScroll=object:Runnable{
            override fun run(){if(direction==0||screen!="Acasă"||!grid.isAttachedToWindow)return
                scroll?.scrollBy(0,dp(9)*direction);grid.postDelayed(this,35)
            }
        }
        fun stopScroll(){direction=0;grid.removeCallbacks(autoScroll)}
        fun scrollAt(v:View,y:Float){
            val sc=scroll?:return
            val vPos=IntArray(2);val scPos=IntArray(2);v.getLocationOnScreen(vPos);sc.getLocationOnScreen(scPos)
            val offset=vPos[1]+y-scPos[1];val margin=minOf(dp(80),sc.height/4)
            val next=when{offset<margin->-1;offset>sc.height-margin->1;else->0}
            if(next!=direction){stopScroll();direction=next;if(next!=0)grid.post(autoScroll)}
        }
        fun move(from:String,target:String){
            val order=homeIds()
            val updated=HomeOrder.move(order,from,target)
            if(order!=updated){saveHomeIds(updated);grid.post{if(screen=="Acasă"&&grid.isAttachedToWindow)homeTiles(grid)}}
        }
        fun moveDialog(from:String){
            val order=homeIds()
            val options=order.mapIndexed{i,id->(i+1).toString()+". "+id}.toTypedArray()
            AlertDialog.Builder(this).setTitle("Mută "+from+" la poziția…").setItems(options){_,index->move(from,order[index])}.setNegativeButton("Renunță",null).show()
        }
        grid.setOnDragListener{v,event->
            when(event.action){
                DragEvent.ACTION_DRAG_STARTED->(event.localState as? String)?.let{it in ids}==true
                DragEvent.ACTION_DRAG_LOCATION->{scrollAt(v,event.y);true}
                DragEvent.ACTION_DRAG_EXITED,DragEvent.ACTION_DRAG_ENDED->{stopScroll();true}
                else->true
            }
        }
        ids.mapNotNull{byId[it]}.chunked(columns).forEach{entries->
            val row=row().apply{gravity=Gravity.TOP}
            entries.forEachIndexed{i,m->
                val tile=moduleTile(m)
                tile.contentDescription=m.name+"; ține apăsat pentru mutare"
                tile.setOnLongClickListener{v->
                    val started=runCatching{v.startDragAndDrop(ClipData.newPlainText("Card",m.name),View.DragShadowBuilder(v),m.name,0)}.getOrDefault(false)
                    if(!started)moveDialog(m.name)
                    true
                }
                tile.setOnDragListener{v,event->
                    when(event.action){
                        DragEvent.ACTION_DRAG_STARTED->(event.localState as? String)?.let{it in ids}==true
                        DragEvent.ACTION_DRAG_ENTERED->{if(event.localState!=m.name)v.alpha=.60f;true}
                        DragEvent.ACTION_DRAG_LOCATION->{scrollAt(v,event.y);true}
                        DragEvent.ACTION_DRAG_EXITED->{v.alpha=1f;true}
                        DragEvent.ACTION_DROP->{v.alpha=1f;stopScroll();(event.localState as? String)?.let{move(it,m.name)};true}
                        DragEvent.ACTION_DRAG_ENDED->{v.alpha=1f;stopScroll();true}
                        else->true
                    }
                }
                row.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{if(i!=columns-1)rightMargin=dp(10)})
            }
            repeat(columns-entries.size){row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))}
            put(grid,row,10)
        }
    }
    private fun dashboardMetric(label:String,id:String,tap:()->Unit):LinearLayout {
        val c=col().apply{
            background=ui.ripple(panel,12,ui.stroke)
            setPadding(dp(11),dp(10),dp(11),dp(10))
            minimumHeight=dp(90);isClickable=true;isFocusable=true;tag="status:$id"
            setOnClickListener{tap()}
        }
        put(c,text(label,12f,muted,true),4)
        val value=text("—",16f,fg,true);val detail=text("",12f,muted)
        put(c,value,3);put(c,detail,0)
        dashboardMetrics[id]=MetricViews(c,label,value,detail)
        return c
    }
    private fun metric(id:String,value:String,detail:String="",color:Int=fg){
        dashboardMetrics[id]?.let{v->
            if(v.value.text.toString()!=value)v.value.text=value
            if(v.value.currentTextColor!=color)v.value.setTextColor(color)
            if(v.detail.text.toString()!=detail)v.detail.text=detail
            v.container.contentDescription=listOf(v.label,value,detail).filter{it.isNotBlank()}.joinToString(", ")
            v.detail.visibility=if(detail.isBlank())View.GONE else View.VISIBLE
        }
    }
    private fun checkedTime(at:Long)=SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(Date(at))
    private fun startDashboardTicker(){
        dashboardHandler.removeCallbacks(dashboardTicker)
        if(screen=="Acasă"&&dashboardResumed)dashboardHandler.post(dashboardTicker)
    }
    @Suppress("DEPRECATION")
    private fun refreshDashboard(){
        if(screen!="Acasă"||dashboardMetrics.isEmpty())return
        // Read OS-reported network and USB state only; no automatic LAN or BLE scans.
        runCatching {
            val cm=getSystemService(ConnectivityManager::class.java)
            val wm=applicationContext.getSystemService(WifiManager::class.java)
            val active=cm?.activeNetwork
            val wifiNetwork=cm?.allNetworks?.firstOrNull{n->
                cm?.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
            }
            val connected=wifiNetwork!=null || active?.let{cm?.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)}==true
            val info=if(connected)runCatching{wm?.connectionInfo}.getOrNull() else null
            val ssid=info?.ssid?.trim('"')?.takeUnless{it.isBlank()||it.equals("<unknown ssid>",true)}
            val rssi=info?.rssi?.takeIf{it in -126..-1}
            val wifiDetail=if(connected){
                listOfNotNull(rssi?.let{"$it dBm"},if(ssid==null)"Nume indisponibil (permisiuni)" else null).joinToString(" · ").ifBlank{"Semnal indisponibil"}
            }else if(wm?.isWifiEnabled==true)"Nicio rețea asociată" else "Wi-Fi oprit / indisponibil"
            metric("wifi",if(connected)ssid?:"Conectat" else "Neconectat",wifiDetail,if(connected)goodStatus else fg)
            val preferred=wifiNetwork?:active
            val props=preferred?.let{cm?.getLinkProperties(it)}
            val addresses=props?.linkAddresses.orEmpty().map{it.address}
            val ip=addresses.firstOrNull{it is Inet4Address}?:addresses.firstOrNull{!it.isLinkLocalAddress}
            metric("ip",ip?.hostAddress?:"Indisponibil",if(wifiNetwork!=null)"Interfață Wi-Fi" else "Interfață activă")
        }.onFailure{
            metric("wifi","Indisponibil","Verifică permisiunile")
            metric("ip","Indisponibil","Verifică rețeaua")
        }
        fun scan(id:String,data:ScanSummary?){
            if(data==null)metric(id,"Nescanat","Apasă pentru scanare")
            else metric(id,"${data.count} găsite","Ultima scanare · ${checkedTime(data.at)}\n${data.scope}")
        }
        scan("lan",lanSummary);scan("ble",bleSummary)
        metric("inventory","${records.length()} disp.","Inventar salvat")
        for(i in 0..1){
            val result=haStatus[i]
            val id="ha${i+1}"
            when{
                result.startsWith("Se citesc")->metric(id,"Se verifică…","Citire REST",attentionStatus)
                haCheckedAt[i]>0L->metric(id,if(haData[i]!=null)"${haData[i]!!.length()} entități" else "Citire eșuată","Ultima verificare · ${checkedTime(haCheckedAt[i])}",if(haData[i]==null)attentionStatus else fg)
                prefString("haUrl$i","").isBlank()->metric(id,"Neconfigurat","Apasă pentru configurare")
                else->metric(id,"Neverificat","Apasă pentru citire REST")
            }
        }
        // Existing lifecycle stops these sessions on leaving their module. Never show a
        // simulated or historical connection as active, especially for RF transmission.
        val tracker=AprsTrackerState
        if(tracker.active||tracker.starting){
            metric("aprs",if(tracker.verified)"APRS-IS verificat" else if(tracker.status=="APRS-IS RX-only")"APRS-IS RX" else "Tracker activ",
                tracker.gpsStatus+" · "+(if(tracker.publish&&tracker.verified)"Beacon permis" else if(tracker.publish)"Beacon: aștept verificare" else "Fără beacon"),if(tracker.verified||tracker.status=="APRS-IS RX-only")goodStatus else attentionStatus)
        }else metric("aprs","Oprit","Tracker / TNC")
        metric("sdr","Oprit","Recepție în modulul SDR")
        val tcpConnected=socket?.let{it.isConnected&&!it.isClosed}==true
        metric("tcp",if(tcpConnected)"Conectat" else if(tcpStatus.startsWith("Conectare"))"Conectare…" else "Neconectat",
            if(tcpConnected)tcpStatus.removePrefix("Conectat la ") else "Terminal text",if(tcpConnected)goodStatus else fg)
        if(meshcoreMessageAt>0)metric("meshcore","Mesaj MQTT primit","Ultimul topic meshcore/ · ${checkedTime(meshcoreMessageAt)}")
        else metric("meshcore","Neverificat","Acces prin MQTT / terminal")
        val usbCount=runCatching{getSystemService(UsbManager::class.java)?.deviceList?.size?:0}.getOrNull()
        metric("usb",usbCount?.let{"$it disp."}?:"Indisponibil","USB OTG")
    }
    private fun openRf(tab:Int){rfInitialTab=tab;navigate("RF Analyzer")}
    private fun openHa(slot:Int){haSlot=slot;navigate("Home Assistant")}
    private fun home(){
        put(body,text("Panou de control",30f,fg,true),10)
        val state=card(body,"Starea sesiunii")
        val metrics=listOf(
            dashboardMetric("Wi-Fi","wifi"){openRf(0)},
            dashboardMetric("IP telefon","ip"){navigate("Rețea")},
            dashboardMetric("Dispozitive IP","lan"){navigate("Rețea")},
            dashboardMetric("Bluetooth LE","ble"){openRf(1)},
            dashboardMetric("Home Assistant L1","ha1"){openHa(0)},
            dashboardMetric("Home Assistant L2","ha2"){openHa(1)},
            dashboardMetric("APRS / TNC","aprs"){navigate("APRS")},
            dashboardMetric("SDR","sdr"){navigate("SDR")},
            dashboardMetric("Consolă TCP","tcp"){navigate("Consolă TCP")},
            dashboardMetric("MeshCore","meshcore"){
                AlertDialog.Builder(this).setTitle("MeshCore").setItems(arrayOf("Consolă TCP — terminal text","MQTT — topicuri MeshCore")){_,i->
                    navigate(if(i==0)"Consolă TCP" else "MQTT")
                }.setNegativeButton("Renunță",null).show()
            },
            dashboardMetric("USB OTG","usb"){navigate("USB diagnostic")},
            dashboardMetric("Inventar","inventory"){navigate("Echipamente")}
        )
        val columns=if(wide&&resources.configuration.screenWidthDp>=1040)3 else if(resources.configuration.screenWidthDp>=350)2 else 1
        metrics.chunked(columns).forEach{items->
            val row=row().apply{gravity=Gravity.TOP}
            items.forEachIndexed{i,v->row.addView(v,LinearLayout.LayoutParams(0,-2,1f).apply{if(i!=columns-1)rightMargin=dp(7)})}
            repeat(columns-items.size){row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))}
            put(state,row,7)
        }
        refreshDashboard();startDashboardTicker()
        if(CrashJournal.read(this).isNotBlank())put(body,button("Există erori în jurnal • vezi diagnostice"){navigate("Diagnostice")},14)
        put(body,text("Ține apăsat pe un card și trage-l în poziția dorită.",13f,muted),6)
        val grid=col()
        put(body,button("Aranjează cardurile"){
            val ids=homeIds()
            AlertDialog.Builder(this).setTitle("Alege cardul de mutat").setItems(ids.toTypedArray()){_,which->
                val from=ids[which]
                AlertDialog.Builder(this).setTitle("Poziția nouă pentru "+from).setItems(ids.mapIndexed{i,id->(i+1).toString()+". "+id}.toTypedArray()){_,target->
                    saveHomeIds(HomeOrder.move(ids,from,ids[target]));homeTiles(grid)
                }.setNegativeButton("Renunță",null).show()
            }.setNegativeButton("Renunță",null).setNeutralButton("Ordine inițială"){_,_->prefs.edit().remove("homeOrder").apply();homeTiles(grid)}.show()
        },10)
        put(body,grid,10);homeTiles(grid)
        put(body,text("v0.11.0 · Date locale · Accesul la echipamente este la cerere",12f,muted),0)
    }
    private fun saveDevices(){prefs.edit().putString("devices",records.toString()).apply()}
    private fun devices(){
        title("Echipamente","Inventar stocat pe telefon. Adaugă detalii, firmware și adrese.")
        put(body,button("+ Adaugă echipament"){deviceDialog(-1)},12)
        if(records.length()==0) put(body,text("Inventarul este gol. Adaugă primul echipament.",15f,muted))
        for(i in 0 until records.length()){
            val d=records.optJSONObject(i)?:continue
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
    private fun updateTcp(value:String){tcpStatus=value;tcpCaption?.text=value;refreshDashboard()}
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
        title("Home Assistant","Două locații, citire REST la cerere. Fără comenzi de control.")
        val r=row();(0..1).forEach{i->r.addView(button(if(haSlot==i)"● Locația ${i+1}" else "Locația ${i+1}"){haSlot=i;draw()},LinearLayout.LayoutParams(0,-2,1f))};put(body,r)
        val slot=haSlot
        val c=card(body,"Locația ${slot+1}",haStatus[slot])
        val url=edit("https://adresa-serverului",prefString("haUrl$slot",""))
        val token=edit("Token de acces (doar în memorie)",tokens[slot],true)
        fun invalidateHa(){haRequest[slot]++;haStatus[slot]="Neverificat";haCheckedAt[slot]=0;haData[slot]=null}
        watch(url){prefs.edit().putString("haUrl$slot",it).apply();invalidateHa()}
        watch(token){tokens[slot]=it;invalidateHa()}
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
        val request=++haRequest[slot];haStatus[slot]="Se citesc entitățile…";haData[slot]=null;draw()
        worker.execute{var conn:HttpURLConnection?=null
            try{
                val c=u.openConnection() as HttpURLConnection;conn=c;c.instanceFollowRedirects=false;c.requestMethod="GET";c.connectTimeout=8000;c.readTimeout=12000;c.setRequestProperty("Authorization","Bearer $token");c.setRequestProperty("Accept","application/json")
                val status=c.responseCode;if(status!=200)throw IllegalStateException("HTTP $status")
                val data=JSONArray(c.inputStream.bufferedReader().use{it.readText()})
                runOnUiThread{if(request==haRequest[slot]){haData[slot]=data;haCheckedAt[slot]=System.currentTimeMillis();haStatus[slot]="${data.length()} entități citite";if(screen=="Home Assistant"&&haSlot==slot)draw()else refreshDashboard()}}
            }catch(e:Exception){runOnUiThread{if(request==haRequest[slot]){haData[slot]=null;haCheckedAt[slot]=System.currentTimeMillis();haStatus[slot]="Eroare: ${e.message}";if(screen=="Home Assistant"&&haSlot==slot)draw()else refreshDashboard()}}}finally{conn?.disconnect()}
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
        if(requestCode==FirmwarePanel.FILE_REQUEST){ui.action("Selectare firmware"){firmwarePanel?.fileResult(resultCode,data)};return}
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

