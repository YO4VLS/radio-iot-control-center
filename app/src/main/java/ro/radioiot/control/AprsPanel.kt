package ro.radioiot.control

import android.Manifest
import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.location.*
import android.net.Uri
import android.os.*
import android.view.View
import android.widget.*
import java.util.Locale
import java.util.concurrent.TimeUnit

class AprsPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val main=Handler(Looper.getMainLooper());private val prefs=a.getSharedPreferences("aprs_settings",Context.MODE_PRIVATE)
    private var link:KissLink?=null;private var isLink:AprsIsLink?=null;private var linkGen=0;private var isGen=0
    private var scan:ScanCallback?=null;private var scanner:BluetoothLeScanner?=null
    private var pending:(()->Unit)?=null
    private var usbReceiver:BroadcastReceiver?=null
    private var usbPending:(()->Unit)?=null;private var active=true
    private var locationListener:LocationListener?=null
    private var liveLocation:LocationListener?=null
    private var lastGps=0L
    private lateinit var trackGps:CheckBox
    private lateinit var retry:CheckBox
    private val devices=linkedMapOf<String,BluetoothDevice>();private lateinit var devicePicker:Spinner
    private lateinit var call:EditText;private lateinit var path:EditText;private lateinit var tx:CheckBox
    private lateinit var autoAck:CheckBox;private lateinit var igate:CheckBox;private lateinit var status:TextView;private lateinit var isStatus:TextView
    private lateinit var log:TextView;private lateinit var stationList:LinearLayout;private lateinit var msgList:TextView;private lateinit var incomingList:TextView;private lateinit var count:TextView
    private lateinit var lat:EditText;private lateinit var lon:EditText;private lateinit var symbol:EditText;private lateinit var comment:EditText;private lateinit var interval:EditText
    private lateinit var route:Spinner
    private lateinit var trackerStatus:TextView
    private var trackerCursor=0L
    private var trackerResumeAt=System.currentTimeMillis()
    private var mapDialog:Dialog?=null
    private var mapView:AprsMapView?=null
    private var mapCaption:TextView?=null
    private var lastTrackerStatus=""
    private val trackerPoll=object:Runnable{
        override fun run(){if(!active)return;pollTracker();main.postDelayed(this,1500)}
    }
    private val stations=linkedMapOf<String,Station>()
    private val messages=linkedMapOf<String,Outgoing>()
    private val incomingMessages=linkedMapOf<String,String>()
    private val receivedIds=linkedMapOf<String,Long>()
    private val gateSeen=linkedMapOf<String,Long>()
    private var serial=(System.currentTimeMillis()%90000).toInt();private var periodic=false
    private data class Station(val packet:AprsPacket,val position:AprsPosition?,val source:String,val time:Long,val positionAt:Long)
    private data class Outgoing(val packet:AprsPacket,val recipient:String,val id:String,val rf:Boolean,var state:String,var attempts:Int=1)
    private val ticker=object:Runnable{override fun run(){
        if(!active||!periodic)return
        runCatching{beacon(false)}.onFailure{append("Beacon periodic oprit: "+it.message);periodic=false}
        if(periodic)main.postDelayed(this,((interval.text.toString().toLongOrNull()?:5).coerceIn(2,60))*60000)
    }}
    fun close(){active=false;mapDialog?.dismiss();mapDialog=null;pause();main.removeCallbacksAndMessages(null);usbReceiver?.let{runCatching{a.unregisterReceiver(it)}};usbReceiver=null;usbPending=null}
    fun pause(){periodic=false;main.removeCallbacks(trackerPoll);main.removeCallbacks(ticker);stopScan();disconnectRf();disconnectIs();cancelGps();if(::tx.isInitialized)tx.isChecked=false;if(::retry.isInitialized)retry.isChecked=false;if(::igate.isInitialized)igate.isChecked=false}
    fun resume(){if(active){trackerResumeAt=System.currentTimeMillis();main.removeCallbacks(trackerPoll);main.post(trackerPoll)}}
    private fun cancelGps(){liveLocation?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};liveLocation=null;locationListener?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};locationListener=null}
    private fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
    private fun spinner(values:List<String>)=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,values)}
    private fun check(label:String)=CheckBox(a).apply{text=label;isChecked=false}
    private fun save(){prefs.edit().putString("call",call.text.toString()).putString("path",path.text.toString()).putString("symbol",symbol.text.toString()).putString("comment",comment.text.toString()).putString("interval",interval.text.toString()).apply()}
    private fun own():String=AprsProtocol.normalize(call.text.toString()).also{require(AprsProtocol.validCall(it)&&it.any(Char::isDigit)&&it.any(Char::isLetter)){"Introdu indicativul tău autorizat"}}
    private fun rfPath()=path.text.toString().split(',').map{AprsProtocol.normalize(it)}.filter{it.isNotBlank()}.also{require(it.size<=8&&it.all{p->AprsProtocol.validCall(p)}){"Path RF invalid"}}
    fun render(){
        ui.put(root,ui.text("APRS",26f,true))
        val operating=ui.card(root,"Tracker și hartă")
        val settings=ui.col()
        val cfgRoot=root
        ui.put(root,settings)
        val cfgToggle=ui.button("⚙ Setări și conexiuni"){settings.visibility=if(settings.visibility==View.VISIBLE)View.GONE else View.VISIBLE}
        ui.put(operating,cfgToggle)
        val profile=spinner(listOf("România • mobil RF","România • fix RF","Europa / Internet","ISS VHF • 145.825 MHz","ISS UHF • 437.825 MHz"))
        ui.put(operating,profile)
        ui.put(operating,ui.button("Aplică profil (fără TX automat)"){
            val idx=profile.selectedItemPosition
            path.setText(when(idx){0->"WIDE1-1,WIDE2-1";1->"WIDE1-1";2->"";else->"ARISS"})
            interval.setText(if(idx==1)"15" else "5");route.setSelection(if(idx==2)1 else 0);tx.isChecked=false;save()
            prefs.edit().putInt("profile",idx).apply()
            Toast.makeText(a,if(idx>=3)"ARISS: verifică frecvența activă și acordă manual stația; TX oprit." else "Profil selectat; acordul RF rămâne manual.",Toast.LENGTH_LONG).show()
        })
        profile.setSelection(prefs.getInt("profile",0).coerceIn(0,4))
        val actions=ui.col();ui.put(operating,actions)
        val cfg=ui.card(settings,"Stația proprie")
        call=field("Indicativ-SSID",prefs.getString("call","")?:"")
        path=field("Path RF (ex. WIDE1-1,WIDE2-1)",prefs.getString("path","WIDE1-1,WIDE2-1")?:"")
        ui.put(cfg,call);ui.put(cfg,path)
        val internet=ui.card(settings,"APRS-IS • telefon / internet")
        isStatus=ui.text("Internet deconectat");ui.put(internet,isStatus)
        val ih=field("Server",prefs.getString("isHost","euro.aprs2.net")?:"euro.aprs2.net");val ip=field("Port",prefs.getString("isPort","14580")?:"14580");val pass=field("Passcode propriu (-1 RX)","-1",true);val filter=field("Filtru server",prefs.getString("isFilter","r/44.45/28.55/100")?:"r/44.45/28.55/100")
        listOf(ih,ip,pass,filter).forEach{ui.put(internet,it)}
        fun saveInternet(){prefs.edit().putString("isHost",ih.text.toString()).putString("isPort",ip.text.toString()).putString("isFilter",filter.text.toString()).apply()}
        trackerStatus=ui.text("Tracker în fundal: oprit",14f,true);ui.put(actions,trackerStatus)
        val publish=check("Publică poziția GPS periodic (APRS-IS)")
        ui.put(actions,publish)
        val smart=check("SmartBeaconing • Internet, adaptiv la viteză și viraje");ui.put(actions,smart)
        ui.put(actions,ui.button("▶ Pornește trackerul APRS-IS"){
            runCatching{
                val c=TrackerConfig(own(),ih.text.toString().trim(),ip.text.toString().toInt(),pass.text.toString(),filter.text.toString(),
                    interval.text.toString().toInt(),symbol.text.toString(),comment.text.toString(),publish.isChecked,smart.isChecked)
                c.validate()
                AlertDialog.Builder(a).setTitle("Pornești trackerul APRS-IS?")
                    .setMessage(if(c.publish)"Poziția GPS va fi publicată periodic și poate apărea pe aprs.fi, inclusiv cu ecranul stins. Passcode-ul APRS-IS este transmis prin TCP necriptat. Oprești trackerul din notificare. Nu emite RF."
                        else "Recepție APRS-IS și GPS local, fără beacon automat. Poți continua să recepționezi pachete cu ecranul stins. Oprești trackerul din notificare. Nu emite RF.")
                    .setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->
                        authorizeTracker{
                            runCatching{
                                save();saveInternet();periodic=false;main.removeCallbacks(ticker)
                                disconnectIs();igate.isChecked=false;route.setSelection(1)
                                AprsTrackerState.start(a,c);pollTracker()
                            }.onFailure{trackerStatus.text=it.message?:"Tracker indisponibil"}
                        }
                    }.show()
            }.onFailure{trackerStatus.text=it.message?:"Configurare invalidă"}
        })
        ui.put(actions,ui.button("■ Oprește trackerul"){AprsTrackerState.stop(a);pollTracker()})
        ui.put(actions,ui.button("Hartă APRS • OpenStreetMap"){showMap()}.apply{tag="aprs:map"})
        ui.put(internet,ui.text("Interval, simbol și comentariu: setează-le mai jos. Beacon-ul automat nu este activat implicit. Pentru RX fără publicare folosește passcode -1.",12f))
        ui.put(internet,ui.button("Conectează APRS-IS (doar în modul)"){
            runCatching{val me=own();val h=ih.text.toString().trim();val po=ip.text.toString().toInt();val pw=pass.text.toString();val f=filter.text.toString()
                require(!AprsTrackerState.active&&!AprsTrackerState.starting){"Trackerul rulează deja. Folosește conexiunea trackerului."};require(po in 1..65535&&h.isNotBlank())
                save();saveInternet();route.setSelection(1);disconnectIs();val gen=isGen;val l=AprsIsLink({p->main.post{if(active&&gen==isGen)receive(p,false)}},{s->AppLog.event(a,"APRS-IS",s);main.post{if(active&&gen==isGen)isStatus.text=s}});isLink=l;l.connect(h,po,me,pw,f)
            }.onFailure{isStatus.text=it.message}
        })
        ui.put(internet,ui.button("Deconectează APRS-IS (modul)"){disconnectIs()})
        igate=check("iGate numai RX: retransmite RF → APRS-IS (qAO)").apply{setOnCheckedChangeListener{_,checked->if(checked)AlertDialog.Builder(a).setTitle("Activezi iGate public?").setMessage("Pachetele RF recepționate pot fi vizibile pe internet. Necesită cont APRS-IS verificat. Nu retransmite Internet → RF.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(internet,igate)
        val tracking=ui.card(settings,"Beacon și poziție")
        route=spinner(listOf("RF (TNC KISS)","Internet APRS-IS"));route.setSelection(1);ui.put(tracking,route)
        lat=field("Latitudine");lon=field("Longitudine");symbol=field("Tabel + simbol (ex. / > fără spațiu)",prefs.getString("symbol","/>")?:"/>")
        comment=field("Comentariu ASCII ≤43",prefs.getString("comment","RadioIoT")?:"RadioIoT")
        interval=field("Interval minute (2–60)",prefs.getString("interval","5")?:"5");listOf(lat,lon,symbol,comment,interval).forEach{ui.put(tracking,it)}
        ui.put(tracking,ui.button("Preia GPS telefon"){authorizeLocation{gps()}})
        trackGps=check("Actualizează GPS pentru beacon periodic (prezent în modul)")
        ui.put(tracking,trackGps)
        ui.put(tracking,ui.button("Pornește GPS live"){authorizeLocation{startGpsLive()}})
        ui.put(tracking,ui.button("Trimite beacon acum"){confirm("Publici poziția APRS?"){beacon(false)}})
        ui.put(tracking,ui.button("Pornește beacon periodic"){confirm("Activezi beacon periodic cât timp modulul este deschis?"){
            require(!AprsTrackerState.active||route.selectedItemPosition==0){"Trackerul internet rulează deja"};require((interval.text.toString().toLongOrNull()?:0) in 2L..60L){"Interval invalid"};beacon(false);periodic=true;main.removeCallbacks(ticker);main.postDelayed(ticker,interval.text.toString().toLong()*60000);append("Beacon periodic pornit")
        }})
        ui.put(tracking,ui.button("Oprește beacon periodic"){periodic=false;main.removeCallbacks(ticker);append("Beacon periodic oprit")})
        val radio=ui.card(settings,"TNC RF")
        ui.put(radio,ui.text("Radtel RT-950 Pro Ferrite: MENU 058: Bluetooth; MENU 053: KISS; MENU 0921: Bluetooth ON. MENU 054: frecvență APRS (ex. 144.800 MHz). Firmware original: păstrează RX-only.",13f))
        status=ui.text("RF deconectat");ui.put(radio,status)
        tx=check("Permite TX RF (numai TNC compatibil / Ferrite)").apply{setOnCheckedChangeListener{_,checked->if(checked)AlertDialog.Builder(a).setTitle("Autorizezi transmisia RF?").setMessage("Folosește propriul indicativ și frecvența autorizată. Original Radtel poate accepta cadre fără a emite. Confirmă că radio are firmware cu TX KISS.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da, permit TX",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(radio,tx)
        devicePicker=spinner(listOf("Scanează dispozitivele BLE"));ui.put(radio,devicePicker)
        ui.put(radio,ui.button("Caută BLE (12 s)"){authorizeBluetooth{scanBle()}})
        ui.put(radio,ui.button("Conectează BLE KISS (Radtel / NUS)"){authorizeBluetooth{
            val d=devices.values.toList().getOrNull(devicePicker.selectedItemPosition)
            if(d==null){status.text="Selectează radio din scanare";return@authorizeBluetooth}
            stopScan();disconnectRf();val gen=linkGen;val parser=parser(gen)
            link=BleKissLink(a,{b->synchronized(parser){parser.feed(b)}},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.connect(d)}
        }})
        ui.put(radio,ui.button("Bluetooth Classic SPP • asociate"){authorizeBluetooth{
            val bonded=a.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty()
            if(bonded.isEmpty()){status.text="Asociază TNC SPP în setările Android";return@authorizeBluetooth}
            AlertDialog.Builder(a).setTitle("Alege TNC SPP").setItems(bonded.map{"${it.name?:it.address} • ${it.address}"}.toTypedArray()){_,which->
                stopScan();disconnectRf();val gen=linkGen;val p=parser(gen);link=StreamKissLink({b->p.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.classic(bonded[which])}
            }.show()
        }})
        val host=field("Host KISS TCP","127.0.0.1");val port=field("Port","14580");ui.put(radio,host);ui.put(radio,port)
        ui.put(radio,ui.button("Conectează KISS TCP / bridge"){val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
            if(h.isBlank()||p==null||p !in 1..65535){status.text="Host/port invalid";return@button}
            stopScan();disconnectRf();val gen=linkGen;val parser=parser(gen);link=StreamKissLink({b->parser.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.tcp(h,p)}
        })
        val usb=a.getSystemService(android.hardware.usb.UsbManager::class.java)
        val usbAction="ro.radioiot.control.APRS_USB"
        usbReceiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==usbAction){val f=usbPending;usbPending=null;f?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(usbReceiver,IntentFilter(usbAction),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(usbReceiver,IntentFilter(usbAction))
        val baud=field("Baud USB KISS","115200");ui.put(radio,baud)
        ui.put(radio,ui.button("Conectează TNC USB OTG"){
            val devices=usb.deviceList.values.toList();val b=baud.text.toString().toIntOrNull()
            if(devices.isEmpty()||b==null||b !in 1200..2000000){status.text="USB/baud invalid";return@button}
            AlertDialog.Builder(a).setTitle("Alege port USB TNC").setItems(devices.map{it.productName?:it.deviceName}.toTypedArray()){_,i->
                val d=devices[i]
                fun connect(){if(!active)return;stopScan();disconnectRf();val gen=linkGen;val p=parser(gen);link=UsbKissLink({bytes->p.feed(bytes)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.open(usb,d,b)}}
                if(usb.hasPermission(d))connect()else{usbPending={if(usb.hasPermission(d))connect()else status.text="USB refuzat"};usb.requestPermission(d,PendingIntent.getBroadcast(a,7613,Intent(usbAction).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0)))}
            }.show()
        })
        ui.put(radio,ui.button("Bridge alternativ nicsure (dacă BLE direct nu merge)"){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/nicsure/RT950Pro-BTLE-TCP-Bridge/releases")))}})
        ui.put(radio,ui.button("Deconectează RF"){disconnectRf()})
        val chat=ui.card(root,"Mesaje APRS")
        val to=field("Destinatar (indicativ-SSID)");val text=field("Mesaj ASCII max. 67 caractere");ui.put(chat,to);ui.put(chat,text)
        retry=check("Retransmisie automată mesaj (max. 3 încercări, 60s)");ui.put(chat,retry)
        autoAck=check("ACK automat pentru mesajele adresate indicativului propriu");ui.put(chat,autoAck)
        ui.put(chat,ui.button("Trimite mesaj (ruta selectată la beacon)"){confirm("Trimiți mesaj APRS?"){
            val dest=AprsProtocol.normalize(to.text.toString());val id=(++serial%100000).toString();val rf=route.selectedItemPosition==0
            val p=packet(AprsProtocol.message(dest,text.text.toString(),id),rf);require(send(p,rf)){"Conexiune absentă sau TX nepermis"}
            messages[id]=Outgoing(p,dest,id,rf,"Predat conexiunii; ACK așteptat");updateMessages();if(retry.isChecked)scheduleRetry(id)
        }})
        ui.put(chat,ui.button("Retrimite ultimul mesaj neconfirmat"){confirm("Retrimiți ultimul mesaj?"){
            val m=messages.values.lastOrNull{!it.state.startsWith("ACK")&&!it.state.startsWith("REJ")}?:error("Niciun mesaj în așteptare")
            require(m.attempts<4){"Maximum 4 încercări"};require(send(m.packet,m.rf)){"Conexiune indisponibilă"};m.attempts++;updateMessages()
        }})
        ui.put(chat,ui.text("Mesaje trimise",15f,true),4)
        msgList=ui.text("Niciun mesaj trimis",13f).apply{setTextIsSelectable(true)};ui.put(chat,msgList)
        ui.put(chat,ui.text("Mesaje recepționate",15f,true),4)
        incomingList=ui.text("Niciun mesaj recepționat",13f).apply{setTextIsSelectable(true)};ui.put(chat,incomingList)
        val heard=ui.card(root,"Stații recepționate • poziții")
        count=ui.text("0 stații");ui.put(heard,count)
        stationList=ui.col();ui.put(heard,stationList)
        val journal=ui.card(root,"Jurnal pachete RF / IS")
        log=ui.text("",12f).apply{setTextIsSelectable(true)};val sc=ScrollView(a).apply{addView(log)};journal.addView(sc,LinearLayout.LayoutParams(-1,ui.dp(240)))
        ui.put(journal,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APRS",log.text))})
        ui.put(journal,ui.button("Șterge jurnal și stații"){log.text="";stations.clear();incomingMessages.clear();incomingList.text="Niciun mesaj recepționat";AprsTrackerState.clearHistory();refreshStations()})
        ui.put(root,ui.text("RX/TX KISS, ACK, beacon și iGate RX necesită verificare pe radio. Trackerul de fundal folosește exclusiv APRS-IS; RF, iGate și beacon-ul din modul se opresc la ieșire. Mesajele recepționate de tracker sunt păstrate în sesiune; ACK automat doar cât modulul e deschis. Harta de bază necesită internet.",13f))
        settings.visibility=if(call.text.isBlank())View.VISIBLE else View.GONE
        resume()
    }
    private fun confirm(title:String,fn:()->Unit){AlertDialog.Builder(a).setTitle(title).setMessage("APRS nu este privat: datele pot fi retransmise și publicate.").setNegativeButton("Renunță",null).setPositiveButton("Confirm"){_,_->runCatching(fn).onFailure{append("Eroare: "+it.message)}}.show()}
    private fun packet(info:String,rf:Boolean)=AprsPacket(own(),"APZRIO",if(rf)rfPath() else listOf("TCPIP*"),info)
    private fun send(p:AprsPacket,rf:Boolean):Boolean{
        save()
        val ok=if(rf){
            if(!tx.isChecked)return false
            val raw=AprsProtocol.encode(p)
            // Limits for small handheld TNCs; conservative maximum.
            require(raw.size<=180){"Cadru prea mare pentru profilul portabil"}
            link?.send(KissDecoder.encode(raw))==true
        }else if(AprsTrackerState.active)AprsTrackerState.send(p) else isLink?.send(p.line())==true
        if(ok)append("TX ${if(rf)"KISS (RF neconfirmat)" else "IS (predat socketului)"}: "+p.line())
        return ok
    }
    private fun scheduleRetry(id:String){
        main.postDelayed({
            if(!active||!retry.isChecked)return@postDelayed
            val m=messages[id]?:return@postDelayed
            if(m.state.startsWith("ACK")||m.state.startsWith("REJ")||m.attempts>=3)return@postDelayed
            if(runCatching{send(m.packet,m.rf)}.getOrDefault(false)){m.attempts++;updateMessages();scheduleRetry(id)}
        },60000)
    }
    private fun beacon(unused:Boolean){
        val trackerFix=if(route.selectedItemPosition==1&&AprsTrackerState.active)AprsTrackerState.freshFix()?:error("Trackerul așteaptă GPS recent") else null
        if(trackerFix==null&&trackGps.isChecked)require(liveLocation!=null&&System.currentTimeMillis()-lastGps<120000){"Pornește GPS live și așteaptă o poziție recentă"}
        val x=trackerFix?.latitude?:lat.text.toString().replace(',','.').toDoubleOrNull()?:error("Latitudine lipsă");val y=trackerFix?.longitude?:lon.text.toString().replace(',','.').toDoubleOrNull()?:error("Longitudine lipsă")
        val sym=symbol.text.toString();require(sym.length==2){"Alege două caractere simbol"}
        val rf=route.selectedItemPosition==0;require(send(packet(AprsProtocol.beacon(x,y,sym[0],sym[1],comment.text.toString()),rf),rf)){"Conexiune absentă sau TX nepermis"}
    }
    private fun parser(gen:Int)=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(active&&gen==linkGen)receive(p,true)}}}
    private fun receive(p:AprsPacket,rf:Boolean,at:Long=System.currentTimeMillis(),refresh:Boolean=true,autoActions:Boolean=true){
        append("RX ${if(rf)"RF" else "IS"} "+p.line())
        if(autoActions)AprsWx.readings(p,at).forEach(WeatherData::add);AprsWx.telemetry(p.info)?.let{append("Telemetrie: "+it)}
        val key=AprsMapPoint.key(p);if(AprsMapPoint.deleted(p)){stations.remove(key);if(refresh)refreshStations();return};val old=stations[key];val pos=AprsProtocol.position(p)
        stations.remove(key);stations[key]=Station(p,pos?:old?.position,if(rf)"RF" else "IS",at,if(pos!=null)at else old?.positionAt?:0L)
        while(stations.size>200)stations.remove(stations.keys.first())
        if(refresh)refreshStations()
        val m=AprsProtocol.readMessage(p.info)
        val me=runCatching{own()}.getOrNull()
        if(m!=null&&me!=null&&AprsProtocol.normalize(m.to)==me){
            if(m.ack!=null){messages[m.ack]?.takeIf{it.recipient==p.source}?.let{it.state=if(m.rejection)"REJ primit" else "ACK primit de la ${p.source}";updateMessages()}}
            else{append("MESAJ de la ${p.source}: ${m.text}")
                val messageKey=p.source+":"+(m.id?:"$at")
                val whenText=java.text.SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(java.util.Date(at))
                incomingMessages.remove(messageKey);incomingMessages[messageKey]="$whenText • ${p.source} • ${m.text}"
                while(incomingMessages.size>40)incomingMessages.remove(incomingMessages.keys.first())
                incomingList.text=incomingMessages.values.toList().asReversed().joinToString("\n")
                if(autoActions&&autoAck.isChecked&&m.id!=null){
                    val key=p.source+":"+m.id+":"+rf;val now=System.currentTimeMillis()
                    if(now-(receivedIds[key]?:0)>30_000){runCatching{if(send(packet(AprsProtocol.ack(p.source,m.id),rf),rf))receivedIds[key]=now};if(receivedIds.size>200)receivedIds.remove(receivedIds.keys.first())}
                }
            }
        }
        if(autoActions&&rf&&igate.isChecked&&me!=null&&isLink?.verified==true){
            val key=p.source+">"+p.destination+":"+p.info;val now=System.currentTimeMillis()
            if(now-(gateSeen[key]?:0)>30000){
                AprsProtocol.gate(p,me)?.let{line->if(isLink?.send(line)==true){gateSeen[key]=now;append("iGate qAO: ${p.source}")}}
                if(gateSeen.size>500)gateSeen.remove(gateSeen.keys.first())
            }
        }
    }
    private fun updateMessages(){while(messages.size>50)messages.remove(messages.keys.first());msgList.text=messages.values.joinToString("\n"){"${it.recipient} [${it.id}] ${it.state} • încercări ${it.attempts}"}}
    private fun append(s:String){if(::log.isInitialized)log.text=(log.text.toString()+"\n"+s).takeLast(40000)}
    private fun refreshStations(){
        count.text="${stations.size} stații • ${stations.values.count{it.position!=null}} cu poziție"
        updateMap()
        stationList.removeAllViews()
        val ownPos=ownMapPoint()?.pos;val x=ownPos?.lat;val y=ownPos?.lon
        stations.values.toList().takeLast(35).asReversed().forEach{s->
            val pos=s.position;val c=ui.card(stationList,AprsMapPoint.label(s.packet)+" • "+s.source)
            ui.put(c,ui.text(s.packet.info.take(240),12f))
            if(pos!=null){val dist=if(x!=null&&y!=null)" • %.1f km".format(AprsProtocol.distance(x,y,pos.lat,pos.lon))else ""
                ui.put(c,ui.text(String.format(Locale.US,"%.5f, %.5f",pos.lat,pos.lon)+dist,13f))
                ui.put(c,ui.button("Deschide poziția"){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("geo:${pos.lat},${pos.lon}?q=${pos.lat},${pos.lon}(${s.packet.source})")))}.onFailure{append("Aplicație hartă absentă")}})
            }
        }
    }
    private fun disconnectRf(){linkGen++;link?.close();link=null;if(::status.isInitialized)status.text="RF deconectat"}
    private fun disconnectIs(){isGen++;isLink?.close();isLink=null;if(::isStatus.isInitialized)isStatus.text="Internet deconectat"}
    private fun authorizeBluetooth(fn:()->Unit){
        val p=if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        permissions(p,fn)
    }
    private fun authorizeTracker(fn:()->Unit){
        val p=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=33)p.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions(p.toTypedArray(),fn)
    }
    private fun authorizeLocation(fn:()->Unit)=permissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),fn)
    private fun permissions(p:Array<String>,fn:()->Unit){if(p.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})fn()else{pending=fn;a.requestPermissions(p,7601)}}
    fun permissionResult(code:Int,results:IntArray){if(code==7601){val f=pending;pending=null;if(active&&results.isNotEmpty()&&results.all{it==PackageManager.PERMISSION_GRANTED})runCatching{f?.invoke()}.onFailure{append(it.message?:"Eroare")}else {append("Permisiune refuzată");if(::trackerStatus.isInitialized)trackerStatus.text="Permisiune refuzată"}}}
    private fun stopScan(){scan?.let{runCatching{scanner?.stopScan(it)}};scan=null;scanner=null}
    private fun scanBle(){
        stopScan();devices.clear();val adapt=a.getSystemService(BluetoothManager::class.java).adapter
        if(adapt==null||!adapt.isEnabled){status.text="Pornește Bluetooth";return}
        scanner=adapt.bluetoothLeScanner;val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,r:ScanResult){main.post{if(!active||scan!==this)return@post
                val d=r.device;val address=d.address
                if(address !in devices&&devices.size<60){devices[address]=d;devicePicker.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.values.map{"${it.name?: "BLE"} • ${it.address}"})}
            }}
            override fun onScanFailed(code:Int){main.post{status.text="Scanare BLE eșuată: $code"}}
        };scan=cb;scanner?.startScan(cb);status.text="Scanare BLE…";main.postDelayed({if(scan===cb){stopScan();status.text="${devices.size} dispozitive BLE"}},12000)
    }
    private fun startGpsLive(){
        cancelGps();val lm=a.getSystemService(LocationManager::class.java)
        val listener=object:LocationListener{
            override fun onLocationChanged(loc:Location){if(active){lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));lastGps=System.currentTimeMillis();updateMap()}}
            override fun onProviderEnabled(provider:String){}
            override fun onProviderDisabled(provider:String){lastGps=0}
            override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
        }
        liveLocation=listener;lastGps=0
        runCatching{lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,10000L,5f,listener,Looper.getMainLooper());trackGps.isChecked=true;append("GPS live pornit")}.onFailure{cancelGps();append("GPS: "+it.message)}
    }
    private fun gps(){
        cancelGps();val lm=a.getSystemService(LocationManager::class.java)
        val listener=object:LocationListener{
            override fun onLocationChanged(loc:Location){if(!active)return;lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));lastGps=System.currentTimeMillis();append("GPS ±${loc.accuracy.toInt()} m");updateMap();cancelGps()}
            override fun onProviderEnabled(provider:String){}
            override fun onProviderDisabled(provider:String){}
            override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
        };locationListener=listener
        runCatching{lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,listener,Looper.getMainLooper());append("Aștept GPS…")}.onFailure{append("GPS: "+it.message);cancelGps()}
        main.postDelayed({if(locationListener===listener){cancelGps();append("GPS timeout — introdu manual coordonatele")}},30000)
    }

    private fun pollTracker(){
        if(!::trackerStatus.isInitialized||!::log.isInitialized)return
        val st=AprsTrackerState
        val sent=if(st.lastQueuedAt>0)java.text.SimpleDateFormat("HH:mm:ss",Locale.getDefault()).format(java.util.Date(st.lastQueuedAt)) else "—"
        val status=if(st.active||st.starting)"${st.status} • ${st.gpsStatus} • "+(if(st.publish&&st.verified)if(st.lastQueuedAt>0)"Beacon: $sent (predat conexiunii)" else "Beacon: aștept GPS" else if(st.publish)"Beacon: aștept verificare" else "Beacon oprit")+" • mesaje: ${st.receivedMessages}" else st.status
        if(status!=lastTrackerStatus){lastTrackerStatus=status;trackerStatus.text="Tracker: $status"}
        if(st.active&&isLink==null)isStatus.text="Internet prin tracker" else if(!st.active&&isLink==null)isStatus.text="Internet deconectat"
        val events=st.eventsAfter(trackerCursor)
        if(events.isNotEmpty()){
            // Historical receive events update the map and journal without transmitting ACKs.
            events.forEach{e->receive(e.packet,false,e.time,false,e.time>=trackerResumeAt);trackerCursor=maxOf(trackerCursor,e.seq)}
            refreshStations()
        }else updateMap()
    }
    private fun ownMapPoint():AprsMapPoint?{
        val fix=AprsTrackerState.freshFix()
        if(fix!=null)return AprsMapPoint("own","Eu • GPS",AprsPosition(fix.latitude,fix.longitude,'/','>'),"GPS tracker",fix.time,true)
        if(!::lat.isInitialized||!::lon.isInitialized)return null
        val x=lat.text.toString().replace(',','.').toDoubleOrNull()?:return null
        val y=lon.text.toString().replace(',','.').toDoubleOrNull()?:return null
        if(!x.isFinite()||!y.isFinite()||x !in -90.0..90.0||y !in -180.0..180.0)return null
        return AprsMapPoint("own","Eu • poziție locală",AprsPosition(x,y,'/','>'),"Coordonate din modul",lastGps,true)
    }
    private fun mapPoints():List<AprsMapPoint>{
        val own=ownMapPoint()
        val values=stations.mapNotNull{(key,s)->s.position?.let{AprsMapPoint(key,AprsMapPoint.label(s.packet),it,s.source,s.positionAt)}}
        return if(own==null)values else values+own
    }
    private fun updateMap(){
        val view=mapView?:return;val points=mapPoints()
        view.setPoints(points)
        mapCaption?.text="${points.count{!it.own}} poziții recepționate • verde IS · portocaliu RF · albastru eu"
    }
    private fun showMap(){
        if(mapDialog?.isShowing==true)return
        val d=Dialog(a,android.R.style.Theme_Material_NoActionBar);mapDialog=d
        val layout=ui.col().apply{setBackgroundColor(ui.bg);setPadding(ui.dp(10),ui.dp(10),ui.dp(10),ui.dp(8))}
        val header=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
        header.addView(ui.text("Hartă APRS",22f,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(ui.button("Închide"){d.dismiss()},LinearLayout.LayoutParams(-2,-2))
        ui.put(layout,header,5)
        mapCaption=ui.text("",13f);ui.put(layout,mapCaption!!,4)
        val selected=ui.text("Apasă un punct pentru indicativ, coordonate și ultima poziție.",13f)
        val map=AprsMapView(a,{p->
            val time=if(p.time>0)java.text.SimpleDateFormat("dd.MM HH:mm:ss",Locale.getDefault()).format(java.util.Date(p.time)) else "—"
            val dist=ownMapPoint()?.takeUnless{p.own}?.let{String.format(Locale.US," · %.1f km",AprsProtocol.distance(it.pos.lat,it.pos.lon,p.pos.lat,p.pos.lon))}.orEmpty()
            selected.text=p.label+" • "+p.source+" • "+time+dist+"\n"+String.format(Locale.US,"%.5f, %.5f",p.pos.lat,p.pos.lon)+" • simbol "+p.pos.table+p.pos.symbol+"\n"+p.pos.comment.take(130)
        });mapView=map
        layout.addView(map,LinearLayout.LayoutParams(-1,0,1f))
        val controls=LinearLayout(a)
        controls.addView(ui.button("−"){map.zoomBy(-1)},LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(ui.button("+"){map.zoomBy(1)},LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(ui.button("Toate"){map.fit()},LinearLayout.LayoutParams(0,-2,1.4f))
        controls.addView(ui.button("Eu"){if(!map.centerOwn())Toast.makeText(a,"Preia GPS sau pornește trackerul",Toast.LENGTH_SHORT).show()},LinearLayout.LayoutParams(0,-2,1f))
        ui.put(layout,controls,3);ui.put(layout,selected,2)
        val attribution=ui.text("© OpenStreetMap contributors · harta online",12f).apply{setTextColor(ui.accent);setOnClickListener{
            runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.openstreetmap.org/copyright")))}
        }}
        ui.put(layout,attribution,0)
        d.setContentView(layout);d.setOnDismissListener{map.close();if(mapDialog===d){mapDialog=null;mapView=null;mapCaption=null}}
        d.show();d.window?.setLayout(-1,-1);updateMap()
    }
}
