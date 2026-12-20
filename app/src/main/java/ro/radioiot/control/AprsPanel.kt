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
    private lateinit var log:TextView;private lateinit var stationList:LinearLayout;private lateinit var msgList:TextView;private lateinit var count:TextView
    private lateinit var lat:EditText;private lateinit var lon:EditText;private lateinit var symbol:EditText;private lateinit var comment:EditText;private lateinit var interval:EditText
    private lateinit var route:Spinner;private lateinit var plot:AprsPlot
    private val stations=linkedMapOf<String,Station>()
    private val messages=linkedMapOf<String,Outgoing>()
    private val receivedIds=linkedMapOf<String,Long>()
    private val gateSeen=linkedMapOf<String,Long>()
    private var serial=(System.currentTimeMillis()%90000).toInt();private var periodic=false
    private data class Station(val packet:AprsPacket,val position:AprsPosition?,val source:String,val time:Long)
    private data class Outgoing(val packet:AprsPacket,val recipient:String,val id:String,val rf:Boolean,var state:String,var attempts:Int=1)
    private val ticker=object:Runnable{override fun run(){
        if(!active||!periodic)return
        runCatching{beacon(false)}.onFailure{append("Beacon periodic oprit: "+it.message);periodic=false}
        if(periodic)main.postDelayed(this,((interval.text.toString().toLongOrNull()?:5).coerceIn(2,60))*60000)
    }}
    fun close(){active=false;pause();main.removeCallbacksAndMessages(null);usbReceiver?.let{runCatching{a.unregisterReceiver(it)}};usbReceiver=null;usbPending=null}
    fun pause(){periodic=false;main.removeCallbacks(ticker);stopScan();disconnectRf();disconnectIs();cancelGps();if(::tx.isInitialized)tx.isChecked=false;if(::retry.isInitialized)retry.isChecked=false;if(::igate.isInitialized)igate.isChecked=false}
    private fun cancelGps(){liveLocation?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};liveLocation=null;locationListener?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};locationListener=null}
    private fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
    private fun spinner(values:List<String>)=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,values)}
    private fun check(label:String)=CheckBox(a).apply{text=label;isChecked=false}
    private fun save(){prefs.edit().putString("call",call.text.toString()).putString("path",path.text.toString()).putString("symbol",symbol.text.toString()).putString("comment",comment.text.toString()).apply()}
    private fun own():String=AprsProtocol.normalize(call.text.toString()).also{require(AprsProtocol.validCall(it)&&it.any(Char::isDigit)&&it.any(Char::isLetter)){"Introdu indicativul tău autorizat"}}
    private fun rfPath()=path.text.toString().split(',').map{AprsProtocol.normalize(it)}.filter{it.isNotBlank()}.also{require(it.size<=8&&it.all{p->AprsProtocol.validCall(p)}){"Path RF invalid"}}
    fun render(){
        ui.put(root,ui.text("APRS • KISS TNC",26f,true))
        val cfg=ui.card(root,"Stația proprie")
        call=field("Indicativ-SSID",prefs.getString("call","")?:"")
        path=field("Path RF (ex. WIDE1-1,WIDE2-1)",prefs.getString("path","WIDE1-1,WIDE2-1")?:"")
        ui.put(cfg,call);ui.put(cfg,path)
        ui.put(cfg,ui.text("Radtel RT-950 Pro Ferrite: MENU 058: Bluetooth; MENU 053: KISS; MENU 0921: Bluetooth ON. MENU 054: frecvență APRS (ex. 144.800 MHz). Firmware original: păstrează RX-only.",13f))
        val radio=ui.card(root,"TNC RF")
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
        val internet=ui.card(root,"APRS-IS • opțional")
        isStatus=ui.text("Internet deconectat");ui.put(internet,isStatus)
        val ih=field("Server","rotate.aprs2.net");val ip=field("Port","14580");val pass=field("Passcode propriu (-1 RX)","-1",true);val filter=field("Filtru server","r/44.45/28.55/100")
        listOf(ih,ip,pass,filter).forEach{ui.put(internet,it)}
        ui.put(internet,ui.button("Conectează APRS-IS"){
            runCatching{val me=own();val h=ih.text.toString().trim();val po=ip.text.toString().toInt();val pw=pass.text.toString();val f=filter.text.toString()
                require(po in 1..65535&&h.isNotBlank())
                save();disconnectIs();val gen=isGen;val l=AprsIsLink({p->main.post{if(active&&gen==isGen)receive(p,false)}},{s->main.post{if(active&&gen==isGen)isStatus.text=s}});isLink=l;l.connect(h,po,me,pw,f)
            }.onFailure{isStatus.text=it.message}
        })
        ui.put(internet,ui.button("Deconectează APRS-IS"){disconnectIs()})
        igate=check("iGate numai RX: retransmite RF → APRS-IS (qAO)").apply{setOnCheckedChangeListener{_,checked->if(checked)AlertDialog.Builder(a).setTitle("Activezi iGate public?").setMessage("Pachetele RF recepționate pot fi vizibile pe internet. Necesită cont APRS-IS verificat. Nu retransmite Internet → RF.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(internet,igate)
        val tracking=ui.card(root,"Beacon și poziție")
        route=spinner(listOf("RF (TNC KISS)","Internet APRS-IS"));ui.put(tracking,route)
        lat=field("Latitudine");lon=field("Longitudine");symbol=field("Tabel + simbol (ex. / > fără spațiu)",prefs.getString("symbol","/>")?:"/>")
        comment=field("Comentariu ASCII ≤43",prefs.getString("comment","RadioIoT")?:"RadioIoT")
        interval=field("Interval minute (2–60)","5");listOf(lat,lon,symbol,comment,interval).forEach{ui.put(tracking,it)}
        ui.put(tracking,ui.button("Preia GPS telefon"){authorizeLocation{gps()}})
        trackGps=check("Actualizează GPS pentru beacon periodic (prezent în modul)")
        ui.put(tracking,trackGps)
        ui.put(tracking,ui.button("Pornește GPS live"){authorizeLocation{startGpsLive()}})
        ui.put(tracking,ui.button("Trimite beacon acum"){confirm("Publici poziția APRS?"){beacon(false)}})
        ui.put(tracking,ui.button("Pornește beacon periodic"){confirm("Activezi beacon periodic cât timp modulul este deschis?"){
            require((interval.text.toString().toLongOrNull()?:0) in 2L..60L){"Interval invalid"};beacon(false);periodic=true;main.removeCallbacks(ticker);main.postDelayed(ticker,interval.text.toString().toLong()*60000);append("Beacon periodic pornit")
        }})
        ui.put(tracking,ui.button("Oprește beacon periodic"){periodic=false;main.removeCallbacks(ticker);append("Beacon periodic oprit")})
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
        msgList=ui.text("",13f).apply{setTextIsSelectable(true)};ui.put(chat,msgList)
        val heard=ui.card(root,"Stații recepționate • poziții")
        count=ui.text("0 stații");ui.put(heard,count)
        plot=AprsPlot(a);heard.addView(plot,LinearLayout.LayoutParams(-1,ui.dp(240)))
        stationList=ui.col();ui.put(heard,stationList)
        val journal=ui.card(root,"Jurnal pachete RF / IS")
        log=ui.text("",12f).apply{setTextIsSelectable(true)};val sc=ScrollView(a).apply{addView(log)};journal.addView(sc,LinearLayout.LayoutParams(-1,ui.dp(240)))
        ui.put(journal,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APRS",log.text))})
        ui.put(journal,ui.button("Șterge jurnal și stații"){log.text="";stations.clear();refreshStations()})
        ui.put(root,ui.text("RX/TX KISS, ACK, beacon și iGate RX necesită verificare pe radio. Fără digipeater automat sau Internet→RF, fără servicii de fundal. Harta este o reprezentare offline a coordonatelor; poți deschide fiecare punct în aplicația de hartă.",13f))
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
        }else isLink?.send(p.line())==true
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
        if(trackGps.isChecked)require(liveLocation!=null&&System.currentTimeMillis()-lastGps<120000){"Pornește GPS live și așteaptă o poziție recentă"}
        val x=lat.text.toString().replace(',','.').toDoubleOrNull()?:error("Latitudine lipsă");val y=lon.text.toString().replace(',','.').toDoubleOrNull()?:error("Longitudine lipsă")
        val sym=symbol.text.toString();require(sym.length==2){"Alege două caractere simbol"}
        val rf=route.selectedItemPosition==0;require(send(packet(AprsProtocol.beacon(x,y,sym[0],sym[1],comment.text.toString()),rf),rf)){"Conexiune absentă sau TX nepermis"}
    }
    private fun parser(gen:Int)=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(active&&gen==linkGen)receive(p,true)}}}
    private fun receive(p:AprsPacket,rf:Boolean){
        append("RX ${if(rf)"RF" else "IS"} "+p.line())
        val old=stations[p.source];val pos=AprsProtocol.position(p)
        stations.remove(p.source);stations[p.source]=Station(p,pos?:old?.position,if(rf)"RF" else "IS",System.currentTimeMillis())
        while(stations.size>200)stations.remove(stations.keys.first())
        refreshStations()
        val m=AprsProtocol.readMessage(p.info)
        val me=runCatching{own()}.getOrNull()
        if(m!=null&&me!=null&&AprsProtocol.normalize(m.to)==me){
            if(m.ack!=null){messages[m.ack]?.takeIf{it.recipient==p.source}?.let{it.state=if(m.rejection)"REJ primit" else "ACK primit de la ${p.source}";updateMessages()}}
            else{append("MESAJ de la ${p.source}: ${m.text}")
                if(autoAck.isChecked&&m.id!=null){
                    val key=p.source+":"+m.id+":"+rf;val now=System.currentTimeMillis()
                    if(now-(receivedIds[key]?:0)>30_000){runCatching{if(send(packet(AprsProtocol.ack(p.source,m.id),rf),rf))receivedIds[key]=now};if(receivedIds.size>200)receivedIds.remove(receivedIds.keys.first())}
                }
            }
        }
        if(rf&&igate.isChecked&&me!=null&&isLink?.verified==true){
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
        plot.points=stations.mapNotNull{(k,v)->v.position?.let{k to it}};plot.invalidate()
        stationList.removeAllViews()
        val x=lat.text.toString().toDoubleOrNull();val y=lon.text.toString().toDoubleOrNull()
        stations.values.toList().takeLast(35).asReversed().forEach{s->
            val pos=s.position;val c=ui.card(stationList,s.packet.source+" • "+s.source)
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
    private fun authorizeLocation(fn:()->Unit)=permissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),fn)
    private fun permissions(p:Array<String>,fn:()->Unit){if(p.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})fn()else{pending=fn;a.requestPermissions(p,7601)}}
    fun permissionResult(code:Int,results:IntArray){if(code==7601){val f=pending;pending=null;if(results.isNotEmpty()&&results.all{it==PackageManager.PERMISSION_GRANTED})runCatching{f?.invoke()}.onFailure{append(it.message?:"Eroare")}else append("Permisiune refuzată")}}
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
            override fun onLocationChanged(loc:Location){if(active){lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));lastGps=System.currentTimeMillis()}}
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
            override fun onLocationChanged(loc:Location){if(!active)return;lat.setText(String.format(Locale.US,"%.6f",loc.latitude));lon.setText(String.format(Locale.US,"%.6f",loc.longitude));append("GPS ±${loc.accuracy.toInt()} m");cancelGps()}
            override fun onProviderEnabled(provider:String){}
            override fun onProviderDisabled(provider:String){}
            override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
        };locationListener=listener
        runCatching{lm.requestSingleUpdate(LocationManager.GPS_PROVIDER,listener,Looper.getMainLooper());append("Aștept GPS…")}.onFailure{append("GPS: "+it.message);cancelGps()}
        main.postDelayed({if(locationListener===listener){cancelGps();append("GPS timeout — introdu manual coordonatele")}},30000)
    }
}
private class AprsPlot(context:Context):View(context){
    var points:List<Pair<String,AprsPosition>> = emptyList();private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        c.drawColor(0xff102733.toInt())
        p.color=0xff405d6b.toInt();p.strokeWidth=1f
        for(i in 1..4){c.drawLine(width*i/5f,0f,width*i/5f,height.toFloat(),p);c.drawLine(0f,height*i/5f,width.toFloat(),height*i/5f,p)}
        p.textSize=22f;p.color=Color.LTGRAY
        if(points.isEmpty()){c.drawText("Nicio poziție APRS",12f,34f,p);return}
        val minLat=points.minOf{it.second.lat}-.02;val maxLat=points.maxOf{it.second.lat}+.02;val minLon=points.minOf{it.second.lon}-.02;val maxLon=points.maxOf{it.second.lon}+.02
        points.takeLast(100).forEach{(n,v)->val x=(20+(width-60)*(v.lon-minLon)/(maxLon-minLon)).toFloat();val y=(20+(height-50)*(maxLat-v.lat)/(maxLat-minLat)).toFloat()
            p.color=0xff65dfc4.toInt();c.drawCircle(x,y,5f,p);p.color=Color.WHITE;c.drawText(n,x+7,y-4,p)
        }
    }
}
