package ro.radioiot.control

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanSettings
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.net.wifi.*
import android.os.*
import android.telephony.*
import android.view.View
import android.widget.*
import java.util.UUID
import java.nio.ByteBuffer
import kotlin.math.*

class RfPanel(private val activity:Activity,private val root:LinearLayout,private val onBleCount:(Int)->Unit={},private val inventory:OwnInventory=OwnInventory.None,private val hackRf:((android.hardware.usb.UsbDevice)->Unit)->Unit={}){
    private var page:RfPage?=null
    private var bt:BtRadio?=null
    fun notice(s:String){page?.notice(s)}
    private var survey:SignalSurveyCard?=null
    fun fileResult(result:Int,data:Intent?){survey?.fileResult(result,data)}
    private var bleKnown=SeenDevices()
    private val ui=PanelUi(activity)
    private val handler=Handler(Looper.getMainLooper())
    private var tab=0
    private val tabs=ArrayList<Button>()
    private var pending=false
    private var generation=0
    private var receiver:BroadcastReceiver?=null
    private var scanner:BluetoothLeScanner?=null
    private var callback:ScanCallback?=null
    private var content:LinearLayout?=null
    private var status:TextView?=null
    private var results:LinearLayout?=null
    private var wifiRows:List<ScanResult> = emptyList()
    private var band=2
    private val bleSeen=linkedMapOf<String,BleSeen>()
    private val bleDevices=hashMapOf<String,android.bluetooth.BluetoothDevice>()
    private val bleOpen=hashSetOf<String>()
    private val bleTech=hashSetOf<String>()
    private var bleReader:BleInfoReader?=null
    private var hideUnknown=false
    private var cellLive=false;private var cellGauge:CellGauge?=null;private var cellGraph:CellHistory?=null;private var cellTitle:TextView?=null;private var cellWords:TextView?=null;private var cellList:LinearLayout?=null
    private var cellShown:List<CellReading>?=null;private var cellKey="";private val cellTrail=ArrayList<Pair<Long,Int>>()
    @Volatile private var vendors:MacVendorTable?=null
    private val wifi get()=activity.applicationContext.getSystemService(WifiManager::class.java)
    /** Signal reading continues when the screen comes back; other scans wait for the button. */
    fun resume(){page?.resume();if(tab==1&&content!=null)showBle();if(cellLive&&tab==2&&status!=null)start()}
    private var dead=false
    fun shutdown(){dead=true;close();survey?.close();survey=null}
    fun close(){page?.close();page=null;bt?.close();bt=null;cellLive=false;generation++;pending=false;stopOperations();handler.removeCallbacksAndMessages(null)}
    fun pause(){page?.let{it.pause();return};generation++;stopOperations();handler.removeCallbacksAndMessages(null);status?.text="Scanare oprită"}
    private fun stopOperations(){
        receiver?.let{runCatching{activity.unregisterReceiver(it)}};receiver=null
        bleReader?.close();bleReader=null;bt?.stop()
        callback?.let{cb->runCatching{scanner?.stopScan(cb)}};callback=null;scanner=null
    }
    fun render(initialTab:Int=0){
        ui.put(root,ui.text("RF Analyzer",26f,true))
        ui.put(root,ui.text("Date raportate de radiourile telefonului. Pagina 2,4 GHz folosește un HackRF conectat prin USB.",13f))
        Thread{ModelNames.load(activity);val db=runCatching{IdentityDatabases.oui(activity)}.getOrNull();activity.runOnUiThread{vendors=db;if(tab==0)showWifi() else if(tab==1)showBle()}}.start()
        tabs.clear();ui.rows(root,listOf("Wi-Fi","Bluetooth","4G / 5G","Drone","NFC","2,4 GHz").mapIndexed{i,name->ui.chip(name){switch(i)}.also{it.tag="rf:tab:$i";tabs+=it}},3,6)
        content=ui.col();ui.put(root,content!!);switch(initialTab.coerceIn(0,5))
    }
    private fun switch(i:Int){
        close();survey?.close();survey=null;tab=i;tabs.forEachIndexed{n,b->ui.mark(b,n==i)};cellGauge=null;cellShown=null;val c=content?:return;c.removeAllViews()
        if(i>2){status=null;results=null;page=when(i){3->DronePanel(activity,ui,::authorize);4->NfcPanel(activity,ui);else->Band24Panel(activity,ui,hackRf)}.also{it.render(c)};return}
        ui.put(c,ui.text(when(i){0->"Rețele Wi-Fi din jur";1->"Dispozitive Bluetooth • Classic și BLE";else->"Semnal mobil 4G / 5G"},18f,true))
        status=ui.text("Apasă pentru citire",14f);ui.put(c,status!!)
        val scanNow=ui.button(when(i){0->"Scanează Wi-Fi";1->"Caută (30 s)";else->"Citește semnalul"},ButtonKind.PRIMARY){authorize()}
        if(i==1)ui.rows(c,listOf(scanNow,ui.button("Oprește"){pause()}),2,6) else ui.put(c,scanNow)
        if(i==1){ui.put(c,CheckBox(activity).apply{text="Ascunde dispozitivele neidentificate";setTextColor(ui.fg);isChecked=hideUnknown;setOnCheckedChangeListener{_,v->hideUnknown=v;showBle()}})}
        linkBox=null;if(i==0){linkBox=ui.col();ui.put(c,linkBox!!,0);showLink();follow()}
        results=ui.col();ui.put(c,results!!)
        if(i==2)survey=SignalSurveyCard(activity,ui,c)
        ui.put(c,ui.text(when(i){0->"Grafic estimativ din frecvențele și lățimile canalelor Wi-Fi, nu analizor de spectru brut. Android limitează rata scanărilor; pornește locația.";1->"Bluetooth Classic răspunde la căutare numai dacă dispozitivul este vizibil, de obicei în modul de asociere. Căștile sau boxele conectate la alt telefon apar numai dacă se anunță și prin BLE. Adresele BLE pot fi aleatorii. „Citește modelul” se conectează o singură dată, doar la apăsare. Aplicația nu ascultă comunicațiile altora.";else->"Informațiile depind de modem, operator și Android. Nu permite demodulare GSM/LTE/NR sau acces la conversații."},13f))
        if(i==0)showWifi();if(i==1)showBle()
        if(i==2){if(permissions().all{activity.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})start()
            else status?.text="Apasă „Citește semnalul” și permite locația. Android o cere pentru datele despre antenele mobile; ecranul acesta nu trimite poziția nicăieri."}
    }
    private fun permissions():Array<String> = if((tab==1||tab==3)&&Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun authorize(){
        val missing=permissions().filter{activity.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
        if(missing.isNotEmpty()){pending=true;activity.requestPermissions(permissions(),7401)}else start()
    }
    fun permissionResult(code:Int){if(code!=7401||!pending)return;pending=false
        if(permissions().all{activity.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})start()else "Permisiune refuzată. Activează permisiunile din setările aplicației.".let{page?.notice(it);status?.text=it}
    }
    private fun start(){generation++;stopOperations();handler.removeCallbacksAndMessages(null);page?.let{it.start();return};try{when(tab){0->scanWifi();1->scanBle();else->scanCell()}}catch(e:Exception){status?.text="Indisponibil: "+(e.message?:e.javaClass.simpleName)}}
    @Suppress("DEPRECATION")
    private fun scanWifi(){
        val gen=generation
        wifiRows=wifi.scanResults;follow();showWifi()
        receiver=object:BroadcastReceiver(){override fun onReceive(c:Context?,intent:Intent?){if(gen!=generation)return
            try{wifiRows=wifi.scanResults;showWifi();status?.text=if(intent?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED,false)==true)"Rezultate actualizate" else "Rezultate din cache (scanare limitată)"}catch(e:Exception){status?.text=e.message}
            stopOperations()
        }}
        val filter=IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if(Build.VERSION.SDK_INT>=33)activity.registerReceiver(receiver,filter,Context.RECEIVER_EXPORTED)else activity.registerReceiver(receiver,filter)
        val accepted=wifi.startScan();status?.text=if(accepted)"Scanare solicitată; afișez cache-ul până la răspuns" else "Scanare refuzată/limitată; afișez cache-ul"
        handler.postDelayed({if(gen==generation){stopOperations();status?.text="Ultimele rezultate disponibile (cache)" }},12000)
    }
    private fun bandOf(f:Int)=when(f){in 2400..2500->2;in 4900..5924->5;in 5925..7125->6;else->0}
    private val look=ScanViews(activity,ui)
    private val wifiOpen=hashSetOf<String>()
    private var linkBox:LinearLayout?=null
    private fun element(r:ScanResult,id:Int)=if(Build.VERSION.SDK_INT>=30)r.informationElements.filter{it.id==id}.mapNotNull{e->runCatching{val b=e.getBytes();ByteArray(b.remaining()).also{x->b.get(x)}}.getOrNull()} else emptyList()
    private fun ap(r:ScanResult)=WifiAdvice.Ap(r.SSID.orEmpty(),r.BSSID.orEmpty(),r.frequency,r.centerFreq0.takeIf{it>0}?:r.frequency,width(r),r.level,r.capabilities.orEmpty(),element(r,11).firstNotNullOfOrNull{WifiAdvice.load(it)})
    private fun standard(r:ScanResult)=if(Build.VERSION.SDK_INT>=30)when(r.wifiStandard){ScanResult.WIFI_STANDARD_11N->"Wi-Fi 4";ScanResult.WIFI_STANDARD_11AC->"Wi-Fi 5";ScanResult.WIFI_STANDARD_11AX->"Wi-Fi 6";8->"Wi-Fi 7";1->"Wi-Fi vechi (a/b/g)";else->""} else ""
    @Suppress("DEPRECATION")
    private fun link()=runCatching{wifi.connectionInfo}.getOrNull()?.takeIf{it.networkId!=-1&&it.rssi>-127}
    /** The connection in use, refreshed every two seconds while this page is open: walking around shows where the signal is weak. */
    @Suppress("DEPRECATION")
    private fun showLink(){
        val box=linkBox?:return;box.removeAllViews();val i=link()?:return
        val name=i.ssid.orEmpty().trim('"').takeIf{it.isNotBlank()&&it!="<unknown ssid>"}?:"rețeaua curentă"
        val c=ui.card(box,"Conectat la $name");val r=LinearLayout(activity).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
        r.addView(ui.text("${i.rssi} dBm",26f,true),LinearLayout.LayoutParams(0,-2,1f));r.addView(look.signal(WifiAdvice.level(i.rssi),WifiAdvice.word(i.rssi)));ui.put(c,r,4)
        look.note(c,WifiAdvice.word(i.rssi)+": "+WifiAdvice.use(i.rssi)+". Plimbă-te prin casă și urmărește valoarea.")
        val speed=if(Build.VERSION.SDK_INT>=29)"${i.rxLinkSpeedMbps.coerceAtLeast(0)} ↓ / ${i.txLinkSpeedMbps.coerceAtLeast(0)} ↑ Mbps" else "${i.linkSpeed} Mbps"
        if(speed.any{it in '1'..'9'})look.fact(c,"Viteza legăturii cu routerul",speed);look.fact(c,"Bandă și canal","${bandLabel(bandOf(i.frequency))} • canal ${channel(i.frequency)}")
    }
    private fun bandLabel(b:Int)=when(b){2->"2,4 GHz";5->"5 GHz";6->"6 GHz";else->"altă bandă"}
    private fun follow(){val gen=generation;handler.postDelayed(object:Runnable{override fun run(){if(gen!=generation||tab!=0)return;showLink();handler.postDelayed(this,2000)}},2000)}
    private fun showWifi(){
        if(tab!=0)return;val out=results?:return;out.removeAllViews()
        val all=wifiRows.filter{bandOf(it.frequency)!=0}.distinctBy{it.BSSID};if(all.isEmpty())return
        val results=all.associateBy{it.BSSID.orEmpty()};val aps=all.map{ap(it)};val current=link()?.bssid.orEmpty()
        val own=aps.firstOrNull{it.bssid.equals(current,true)}
        val groups=WifiAdvice.group(aps);val mixed=WifiAdvice.mixed(aps)
        look.tiles(out,listOf("${groups.size}" to "Rețele","${aps.size}" to "Puncte de acces","${groups.count{g->g.any{WifiAdvice.serious(it)}}}" to "Nesigure"))
        // The answer first: which channel is worth using in each band that was heard.
        val advice=ui.card(out,"Ce canal să folosești")
        for(b in listOf(2,5,6)){val here=aps.filter{bandOf(it.freq)==b};if(here.isEmpty())continue
            look.note(advice,bandLabel(b)+": "+WifiAdvice.channelAdvice(b,here,own?.let{o->if(bandOf(o.freq)==b)o else here.filter{it.ssid.isNotBlank()&&it.ssid==o.ssid}.maxByOrNull{it.dbm}}))}
        ui.put(advice,ui.button("ⓘ Cum calculez"){
            val text=listOf(2,5,6).mapNotNull{b->val here=aps.filter{bandOf(it.freq)==b};if(here.isEmpty())null else bandLabel(b)+": "+WifiAdvice.rank(b,here,own?.ssid.orEmpty()).joinToString(" · "){"canal ${it.label} ("+"%.0f".format(it.score)+")"}}.joinToString("\n")
            android.app.AlertDialog.Builder(activity).setTitle("Alegerea canalului").setMessage("Adun suprapunerea cu rețelele vecine, ținând cont de puterea lor. Mai mic este mai bine. Rețeaua ta nu intră în calcul.\n\n$text\n\nNu măsor interferențele care nu sunt Wi-Fi. La 5 GHz, canalele de la 52 în sus cer detecție radar. Canalul se schimbă din setările routerului.").setPositiveButton("Închide",null).show()
        },0)
        val present=listOf(2,5,6).filter{b->aps.any{bandOf(it.freq)==b}};if(band !in present)band=present.first()
        val shown=all.filter{bandOf(it.frequency)==band}.sortedWith(compareByDescending<ScanResult>{it.level}.thenBy{it.BSSID}).take(20)
        val chart=ui.card(out,"Harta canalelor");ui.rows(chart,present.map{b->ui.chip(bandLabel(b),b==band){band=b;showWifi()}},3,6)
        chart.addView(WifiGraph(activity,shown,band),LinearLayout.LayoutParams(-1,ui.dp(225)))
        look.note(chart,"Fiecare curbă este un punct de acces: mai înaltă înseamnă semnal mai puternic, suprapusă înseamnă canal împărțit. Numerele sunt cele din listă.")
        ui.put(out,ui.text("Rețele găsite",18f,true),6);val colors=shown.mapIndexed{i,r->r.BSSID.orEmpty() to i}.toMap()
        for(g in groups.take(80)){
            val top=g[0];val key=top.ssid.ifBlank{top.bssid};val r=results[top.bssid]?:continue;val mine=g.any{it.bssid.equals(current,true)};val open=key in wifiOpen
            val wps=element(r,221).firstNotNullOfOrNull{WifiIdentity.wps(it).takeIf{m->m.isNotEmpty()}}.orEmpty()
            val vendor=if(NetworkIdentity.localMac(top.bssid))"" else vendors?.lookup(top.bssid).orEmpty()
            val product=listOf(WifiIdentity.product(wps),wps["nume"].orEmpty(),vendor).filter{it.isNotBlank()}.distinct()
            val bands=g.map{bandOf(it.freq)}.distinct().sorted().joinToString(" + "){bandLabel(it)}
            val number=g.mapNotNull{colors[it.bssid]}.minOrNull()?.let{"#${it+1} • "}.orEmpty()
            val c=ui.card(out,top.ssid);c.removeAllViews()
            val security=WifiIdentity.security(top.caps);val type=WifiIdentity.kind(top.ssid,top.bssid)
            look.row(c,if("telefon" in type)"phone" else if("ESP" in type||"Shelly" in type)"iot" else "router",(if(mine)"✓ " else "")+top.ssid.ifBlank{"Rețea ascunsă"},product.firstOrNull()?:type,
                number+bands+(if(g.size>1)" • ${g.size} puncte" else "")+" • "+(if(g.any{WifiAdvice.serious(it)})"⚠ " else "")+security,look.signal(WifiAdvice.level(top.dbm),"${top.dbm} dBm"),open){if(!wifiOpen.add(key))wifiOpen.remove(key);showWifi()}
            if(!open)continue
            look.note(c,"Semnal "+WifiAdvice.word(top.dbm).lowercase()+": "+WifiAdvice.use(top.dbm)+".")
            g.mapNotNull{WifiAdvice.risk(it)}.distinct().forEach{look.note(c,"⚠ $it",AppTheme.palette.warn)}
            if(top.ssid in mixed)look.note(c,"⚠ Același nume apare și cu parolă, și fără. Poate fi un repetor configurat greșit sau o copie a rețelei; verifică înainte de conectare.",AppTheme.palette.danger)
            look.fact(c,"Tip",type);look.fact(c,"Echipament",product.joinToString("\n"));look.fact(c,"Securitate",security)
            for(a in g.take(12)){val x=results[a.bssid]?:continue
                val seconds=((SystemClock.elapsedRealtimeNanos()/1000-x.timestamp)/1000000).coerceAtLeast(0)
                val box=ui.col().apply{background=ui.shape(ui.surface2,12);setPadding(ui.dp(12),ui.dp(8),ui.dp(12),ui.dp(4))}
                colors[a.bssid]?.let{i->look.fact(box,"În grafic","#${i+1}")}
                look.fact(box,bandLabel(bandOf(a.freq)),"canal ${channel(a.freq)} • ${a.width} MHz");look.fact(box,"Semnal","${a.dbm} dBm • ${BleAds.near(a.dbm)}");look.fact(box,"Generație",standard(x))
                a.load?.let{look.fact(box,"Raportat de router","${it.clients} clienți • canal ocupat ${it.busyPercent}%")}
                look.fact(box,"Adresă (BSSID)",a.bssid);look.fact(box,"Văzut","acum $seconds s");ui.put(box,ui.text(a.caps,11f),2);ui.put(c,box,8)}
        }
    }
    private fun scanBle(){
        val gen=generation;bleSeen.clear();bleDevices.clear();bleOpen.clear();bleKnown=SeenDevices.load(activity,"ble");showBle();val adapter=activity.getSystemService(BluetoothManager::class.java)?.adapter
        if(adapter==null||!adapter.isEnabled){status?.text="Bluetooth este oprit sau indisponibil";return}
        scanner=adapter.bluetoothLeScanner?:throw IllegalStateException("Scanner BLE indisponibil")
        var dirty=false
        val refresh=Runnable{dirty=false;if(gen==generation)showBle()}
        callback=object:ScanCallback(){
            override fun onScanResult(type:Int,r:android.bluetooth.le.ScanResult){if(gen!=generation)return
                val addr=r.device.address;if(bleSeen.size>=300&&addr !in bleSeen)return
                merge(bleSeen.getOrPut(addr){BleSeen(addr)},r);bleDevices[addr]=r.device
                onBleCount(bleSeen.size)
                if(!dirty){dirty=true;handler.postDelayed(refresh,1200)}
            }
            override fun onScanFailed(errorCode:Int){if(gen==generation){status?.text="Scanare BLE eșuată: $errorCode";generation++;stopOperations();handler.removeCallbacksAndMessages(null)}}
        }
        val settings=ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
        // Bluetooth 5 devices may use only extended advertising, which the default settings hide.
        if(adapter.isLeExtendedAdvertisingSupported)settings.setLegacy(false).setPhy(ScanSettings.PHY_LE_ALL_SUPPORTED)
        scanner!!.startScan(null,settings.build(),callback!!)
        val classic=radio().discover();AppLog.note("BLUETOOTH","Scanare pornită • Classic ${if(classic)"da" else "nu"}")
        status?.text=if(classic)"Caut Bluetooth Classic și BLE timp de 30 de secunde…" else "Caut numai BLE timp de 30 de secunde…"
        handler.postDelayed({if(gen==generation){stopOperations();learnBle();showBle();onBleCount(bleSeen.size);val lora=bleSeen.values.map{BleAds.identify(it).kind}.filter{"Meshtastic" in it||"MeshCore" in it}.groupingBy{it}.eachCount();if(lora.isNotEmpty())AppLog.note("MESH",lora.entries.joinToString{"${it.key}: ${it.value} auzite"});AppLog.note("BLUETOOTH","Scanare gata • ${bleSeen.size} găsite, ${bleSeen.values.count{it.classic}} Classic");status?.text="Gata • ${bleSeen.size} dispozitive • ${bleSeen.values.count{BleAds.identify(it).confidence!="Necunoscută"}} identificate"}},30000)
    }
    private fun radio()=bt?:BtRadio(activity,{d,rssi,name->
        val known=d.address in bleSeen;if(callback!=null&&(known||bleSeen.size<300)){val s=bleSeen.getOrPut(d.address){BleSeen(d.address)};bt?.let{r->if(r.classic(d))s.classic=true;if(r.le(d))s.le=true;r.deviceClass(d)?.let{s.deviceClass=it}}
            if(rssi in -126..20){s.rssi=rssi;s.best=max(s.best,rssi)};s.at=System.currentTimeMillis();name.filter{!it.isISOControl()}.takeIf{it.isNotBlank()}?.let{s.name=it.take(60)};onBleCount(bleSeen.size);soon()}
    },{soon()}).also{bt=it}
    private var queuedAt=0L
    private var checking=false
    private fun soon(){val now=SystemClock.elapsedRealtime();if(now-queuedAt<600)return;queuedAt=now;handler.postDelayed({val r=bt
        if(tab==1&&r!=null){if(checking&&!r.checking){checking=false;status?.text="Verificare gata"};showBle()}},620)}
    private fun checkPaired(){
        if(!radio().allowed()){authorize();return}
        if(callback!=null)pause();val n=radio().check();checking=n>0;status?.text=if(n==0)"Niciun dispozitiv asociat de verificat. Cele care folosesc numai BLE se verifică prin „Caută”." else "Întreb pe rând $n dispozitive, până la 8 secunde fiecare…"
    }
    private fun merge(s:BleSeen,r:android.bluetooth.le.ScanResult){
        s.le=true
        s.rssi=r.rssi;s.best=max(s.best,r.rssi);s.packets++;s.connectable=s.connectable||r.isConnectable
        s.at=System.currentTimeMillis()-((SystemClock.elapsedRealtimeNanos()-r.timestampNanos)/1000000).coerceAtLeast(0)
        val rec=r.scanRecord;(rec?.deviceName?:runCatching{r.device.name}.getOrNull())?.filter{!it.isISOControl()}?.takeIf{it.isNotBlank()}?.let{s.name=it.take(60)}
        if(rec==null)return
        s.raw=rec.bytes?:ByteArray(0)
        rec.serviceUuids?.forEach{val u=it.toString();s.uuids.add(u);BleIdentity.shortUuid(u)?.let{n->s.services.add(n)}}
        rec.serviceData.forEach{(k,v)->s.uuids.add(k.toString());BleIdentity.shortUuid(k.toString())?.let{n->s.services.add(n);s.data[n]=v}}
        val md=rec.manufacturerSpecificData;for(i in 0 until md.size()){
            // Apple devices alternate short messages; keep the one that identifies best.
            val id=md.keyAt(i);val v=md.valueAt(i);val old=s.company[id]
            if(id==0x004c&&old!=null&&BleAds.apple(old)?.confidence=="Ridicată"&&BleAds.apple(v)?.confidence!="Ridicată")continue
            s.company[id]=v
        }
    }
    private fun hex(b:ByteArray)=b.take(128).joinToString(" "){ "%02X".format(it.toInt() and 255) }
    private fun readModel(addr:String,button:Button){
        val device=bleDevices[addr]?:return
        if(callback!=null)pause()
        bleReader?.close();button.isEnabled=false;button.text="Citesc…"
        bleReader=BleInfoReader(activity,device){info,error->
            bleReader=null
            if(error==null){bleSeen[addr]?.details=info;showBle()}else{button.isEnabled=true;button.text="Citește modelul";Notice.makeText(activity,error,Notice.LENGTH_LONG).show()}
        }.also{it.start()}
    }
    private fun fixed(s:BleSeen)=SeenDevices.lasting(s.address,!NetworkIdentity.localMac(s.address)&&!vendors?.lookup(s.address).isNullOrBlank())
    private fun seen(s:BleSeen)=SeenDevices.Item("","",s.address)
    private fun learnBle(){bleKnown.learn(bleSeen.values.filter(::fixed).map(::seen),System.currentTimeMillis());SeenDevices.save(activity,"ble",bleKnown)}
    private fun bleIcon(kind:String):String{val k=kind.lowercase();return when{
        listOf("telefon","iphone","tablet","ceas","brățar").any{it in k}->"phone";listOf("stație radio","tnc","lora","meshtastic","meshcore").any{it in k}->"radio";listOf("calculator","laptop","mac").any{it in k}->"server"
        listOf("temperatur","mediu","co₂","aer","ritm","umiditate").any{it in k}->"wave";listOf("etichet","airtag","baliz").any{it in k}->"pin";"camer" in k||"video" in k->"camera";"priz" in k||"energie" in k||"baterie" in k->"plug";"imprimant" in k->"printer";else->"iot"}}
    private fun showBle(){
        if(tab!=1||dead)return
        val out=results?:return;out.removeAllViews()
        val radio=radio();if(content!=null)radio.open();val on=radio.connected();val paired=radio.paired()
        val pairedRows=paired.map{d->(bleSeen[d.address]?:BleSeen(d.address)).also{s->if(s.name.isBlank())s.name=radio.name(d);if(radio.classic(d))s.classic=true;if(radio.le(d))s.le=true;if(s.deviceClass==null)s.deviceClass=radio.deviceClass(d)} to radio.presence(d,on,bleSeen[d.address]!=null)}
        val rows=bleSeen.values.map{it to BleAds.identify(it)}
        if(rows.isEmpty()&&paired.isEmpty()){if(!radio.allowed())look.note(out,"Apasă „Caută” și permite accesul la Bluetooth. Apoi apar aici și dispozitivele asociate cu telefonul.");return}
        val known=rows.count{it.second.confidence!="Necunoscută"};val close=rows.count{it.first.rssi>=-70}
        val now=System.currentTimeMillis();val pairedSet=paired.map{it.address}.toSet();val mine=(rows.map{it.first.address}+pairedSet).distinct().mapNotNull{r->inventory.name(r)?.let{r to it}}.toMap();val fresh=rows.filter{fixed(it.first)&&it.first.address !in mine&&it.first.address !in pairedSet&&bleKnown.fresh(seen(it.first),now)}.map{it.first.address}.toSet()
        look.tiles(out,listOf("${rows.size}" to "Găsite","$known" to "Identificate","${(mine.keys+pairedSet).size}" to "Ale mele",(if(fresh.isEmpty())"$close" else "${fresh.size}") to if(fresh.isEmpty())"Aproape" else "Noi"))
        val groups=rows.filter{it.second.confidence!="Necunoscută"}.groupingBy{it.second.kind}.eachCount().entries.sortedByDescending{it.value}
        val groupText=groups.take(6).joinToString(" • "){"${it.value} × ${it.key}"}
        val sure=mapOf("Ridicată" to "sigur","Medie" to "probabil","Scăzută" to "posibil")
        fun device(s:BleSeen,hint:TypeHint,presence:BtClassic.Presence?){
            val addr=s.address
            s.data[0xfcd2]?.let{WeatherData.bthome(s.name.ifBlank{addr},it,s.at)}
            val read=listOf(s.details["Producător"].orEmpty(),s.details["Model"].orEmpty()).filter{it.isNotBlank()}.joinToString(" ")
            val manufacturers=s.company.keys.mapNotNull{IdentityDatabases.companies(activity)[it]}.distinct()
            // A fixed address starts with the code of the company that made the radio chip.
            val chip=if(NetworkIdentity.localMac(addr))"" else vendors?.lookup(addr).orEmpty();val unknown=hint.confidence=="Necunoscută"
            val service=if(unknown)s.uuids.firstNotNullOfOrNull{IdentityDatabases.service(activity,it)}.orEmpty() else ""
            val maker=manufacturers.firstOrNull()?:chip
            val kind=if(!unknown)hint.kind else if(maker.isNotBlank())"Dispozitiv $maker" else if(service.isNotBlank())"Dispozitiv cu serviciul $service" else "Dispozitiv necunoscut"
            val title=mine[addr]?:s.name.ifBlank{s.details["Nume"].orEmpty()}.ifBlank{read}.ifBlank{hint.model}.ifBlank{kind}
            val open=addr in bleOpen;val values=BleValues.read(s);val c=ui.card(out,title);c.removeAllViews()
            val heard=s.rssi> -127;val level=when{s.rssi>= -55->4;s.rssi>= -70->3;s.rssi>= -85->2;else->1}
            look.row(c,bleIcon(kind),(if(addr in mine)"✓ " else "")+title,kind,(if(presence!=null)presence.word+" • " else if(addr in mine)"Al meu • " else if(addr in fresh)"NOU • " else "")+BtClassic.radio(s.classic,s.le)+" • "+(if(values.isEmpty())(sure[hint.confidence]?.let{"Identificat: $it"}?:"Tip nedeclarat") else values.entries.take(2).joinToString(" • "){it.value}),if(heard)look.signal(level,BleAds.near(s.rssi).removePrefix("la ")) else null,open){if(!bleOpen.add(addr))bleOpen.remove(addr);showBle()}
            if(!open)return
            if(presence==BtClassic.Presence.SILENT)look.note(c,"Nu a răspuns. Poate fi oprit, departe, în repaus sau ocupat cu alt telefon.")
            if(values.isNotEmpty())look.values(c,values)
            ui.put(c,ui.button(if(addr in mine)"Redenumește sau scoate din ale mele" else "Este al meu • dă-i un nume"){OwnDialog.show(activity,inventory,"Dispozitivul meu Bluetooth",title,kind,addr,listOf(hint.model,maker).filter{it.isNotBlank()}.distinct().joinToString(" • "),
                if(fixed(s))"" else "Adresa pare să se schimbe periodic. Dacă dispozitivul nu mai este recunoscut mai târziu, adaugă-l din nou."){showBle()}}.apply{tag="ble:own"},5)
            bleKnown.since(seen(s))?.let{look.fact(c,"Văzut prima dată",java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",java.util.Locale.ROOT).format(java.util.Date(it)))}
            if(unknown)look.note(c,"Nu spune ce este."+(if(s.connectable)" Poți încerca „Citește modelul” dacă este al tău." else "")+" Multe telefoane și accesorii ascund intenționat tipul și își schimbă adresa la câteva minute.")
            look.fact(c,"Model",listOf(hint.model,read).filter{it.isNotBlank()}.distinct().joinToString("\n"))
            look.fact(c,"Producător anunțat",manufacturers.joinToString());look.fact(c,"Producătorul cipului",chip)
            look.fact(c,"Baterie",s.company[0x004c]?.let{BleAds.podsBattery(it)}.orEmpty())
            s.details.filterKeys{it !in setOf("Producător","Model","Nume")}.forEach{(k,v)->look.fact(c,k,v)}
            look.fact(c,"De ce cred asta",hint.reason);look.fact(c,"Tip de legătură",BtClassic.radio(s.classic,s.le));if(heard)look.fact(c,"Semnal","${s.rssi} dBm • ${BleAds.near(s.rssi)}");look.fact(c,"Adresă",addr)
            if(s.connectable&&s.details.isEmpty())ui.put(c,ui.button("Citește modelul"){}.also{b->b.setOnClickListener{readModel(addr,b)}},5)
            val technical=ui.col().apply{visibility=if(addr in bleTech)View.VISIBLE else View.GONE}
            ui.put(c,ui.button("Date tehnice"){if(!bleTech.add(addr))bleTech.remove(addr);technical.visibility=if(addr in bleTech)View.VISIBLE else View.GONE},5)
            ui.put(c,technical)
            for((id,data) in s.company){
                ui.put(technical,ui.text("Manufacturer 0x%04X: %s".format(id,hex(data)),12f))
                if(id==0x004c&&data.size>=23&&data[0]==2.toByte()&&data[1]==0x15.toByte()){
                    val b=ByteBuffer.wrap(data,2,21);val uuid=UUID(b.long,b.long);val major=b.short.toInt() and 65535;val minor=b.short.toInt() and 65535
                    ui.put(technical,ui.text("iBeacon: $uuid • major $major • minor $minor • Tx ${b.get()} dBm",13f))
                }
            }
            for((id,data) in s.data){
                ui.put(technical,ui.text("Service 0x%04X: %s".format(id,hex(data)),12f))
                if(id==0xfeaa&&data.isNotEmpty()){
                    when(data[0].toInt() and 255){
                        0->if(data.size>=18)ui.put(technical,ui.text("Eddystone UID • namespace ${hex(data.copyOfRange(2,12))} • ID ${hex(data.copyOfRange(12,18))}",12f))
                        0x20->if(data.size>=14&&data[1]==0.toByte()){
                            val b=ByteBuffer.wrap(data);b.position(2);val mv=b.short.toInt() and 65535;val raw=b.short.toInt();ui.put(technical,ui.text("Eddystone TLM • ${mv} mV • temperatură ${if(raw==-32768)"—" else "%.2f °C".format(raw/256.0)}",13f))
                        }
                    }
                }
            }
            if(s.uuids.isNotEmpty())ui.put(technical,ui.text("Servicii UUID: "+s.uuids.joinToString("\n"){u->u+(IdentityDatabases.service(activity,u)?.let{" • "+it}?:"")},12f))
            ui.put(technical,ui.text("Pachete: ${s.packets} • HEX: "+hex(s.raw),12f))
        }
        if(paired.isNotEmpty()){
            ui.put(out,ui.text("Ale mele • asociate cu telefonul",18f,true).apply{tag="bt:paired"},6)
            ui.put(out,ui.button(if(radio.checking)"Verific… mai sunt ${radio.left}" else "Verifică dacă sunt aproape"){checkPaired()}.apply{isEnabled=!radio.checking;tag="bt:check"},4)
            look.note(out,"Verificarea durează până la 8 secunde pentru fiecare dispozitiv neconectat și poate întrerupe scurt sunetul Bluetooth. Android arată conexiunile audio și BLE; o tastatură sau un TNC conectat poate apărea „neverificat”.")
            pairedRows.sortedWith(compareBy<Pair<BleSeen,BtClassic.Presence>>{it.second.ordinal}.thenByDescending{it.first.best}.thenBy{it.first.name}).forEach{device(it.first,BleAds.identify(it.first),it.second)}
        }
        val around=rows.filter{it.first.address !in pairedSet}.filter{!hideUnknown||it.second.confidence!="Necunoscută"||it.first.details.isNotEmpty()||it.first.address in mine}.sortedWith(compareBy<Pair<BleSeen,TypeHint>>{it.first.address !in mine}.thenByDescending{it.first.best}.thenBy{it.first.address}).take(120)
        if(rows.isNotEmpty()){ui.put(out,ui.text("În jur",18f,true),6);if(groupText.isNotBlank())look.note(out,groupText);look.note(out,"Întâi cele din inventarul meu, apoi cele mai apropiate. Distanța este estimată din puterea semnalului.")}
        around.forEach{device(it.first,it.second,null)}
    }
    @Suppress("DEPRECATION")
    private fun scanCell(){
        val tm=activity.getSystemService(TelephonyManager::class.java)?:throw IllegalStateException("Modem indisponibil")
        cellLive=true;val gen=generation
        showCells(tm.allCellInfo.orEmpty())
        val poll=object:Runnable{override fun run(){if(gen!=generation)return
            try{if(Build.VERSION.SDK_INT>=29)tm.requestCellInfoUpdate(activity.mainExecutor,object:TelephonyManager.CellInfoCallback(){
                override fun onCellInfo(list:MutableList<CellInfo>){if(gen==generation)showCells(list)}
                override fun onError(errorCode:Int,detail:Throwable?){if(gen==generation)status?.text="Modemul nu a răspuns acum • păstrez ultimele date"}
            }) else showCells(tm.allCellInfo.orEmpty())}catch(e:Exception){status?.text="Indisponibil: "+(e.message?:e.javaClass.simpleName);return}
            handler.postDelayed(this,5000)
        }}
        poll.run()
    }
    private fun known(v:Int)=v.takeIf{it!=Int.MAX_VALUE}
    /** Neighbour cells have no identity in the modem; Android then gives 0 or "unavailable", which are not values. */
    private fun reading(cell:CellInfo):CellReading?{
        val r=basic(cell)?:return null;val x=linkedMapOf<String,String>();var plmn=""
        fun code(a:String?,b:String?)=if(a.isNullOrBlank()||b.isNullOrBlank())"" else "$a-$b"
        when{
            cell is CellInfoLte->{val i=cell.cellIdentity;val s=cell.cellSignalStrength
                if(Build.VERSION.SDK_INT>=28){plmn=code(i.mccString,i.mncString);known(i.bandwidth)?.takeIf{it>0}?.let{x["Lățime canal"]="${it/1000.0} MHz".replace(".0 "," ")}}
                if(Build.VERSION.SDK_INT>=29)known(s.rssi)?.takeIf{it in -113..-51}?.let{x["Putere totală (RSSI)"]="$it dBm"}
                if(r.active)known(s.cqi)?.takeIf{it in 1..15}?.let{x["Calitate raportată antenei (CQI)"]="$it din 15"}
                if(Build.VERSION.SDK_INT>=30)i.additionalPlmns.takeIf{it.isNotEmpty()}?.let{l->x["Rețele pe aceeași antenă"]=l.map{CellExplain.network(CellExplain.plmn(it))}.filter{it.isNotBlank()}.joinToString()}}
            Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->{val i=cell.cellIdentity as CellIdentityNr;plmn=code(i.mccString,i.mncString)
                if(Build.VERSION.SDK_INT>=30)i.additionalPlmns.takeIf{it.isNotEmpty()}?.let{l->x["Rețele pe aceeași antenă"]=l.map{CellExplain.network(CellExplain.plmn(it))}.filter{it.isNotBlank()}.joinToString()}}
            cell is CellInfoGsm->{if(Build.VERSION.SDK_INT>=28)plmn=code(cell.cellIdentity.mccString,cell.cellIdentity.mncString);known(cell.cellIdentity.bsic)?.let{x["BSIC"]="$it"}}
            cell is CellInfoWcdma->{if(Build.VERSION.SDK_INT>=28)plmn=code(cell.cellIdentity.mccString,cell.cellIdentity.mncString);if(Build.VERSION.SDK_INT>=30)known(cell.cellSignalStrength.ecNo)?.takeIf{it in -24..1}?.let{x["Calitate (Ec/No)"]="$it dB"}}
        }
        return r.copy(plmn=plmn,extra=x.filterValues{it.isNotBlank()})
    }
    private fun basic(cell:CellInfo):CellReading?{
        val on=cell.isRegistered;val at=if(Build.VERSION.SDK_INT>=30)cell.timestampMillis else @Suppress("DEPRECATION") (cell.timeStamp/1000000)
        fun op(i:CellIdentity)=if(Build.VERSION.SDK_INT<28)"" else i.operatorAlphaLong?.toString().orEmpty().trim()
        return when{
            cell is CellInfoLte->{val i=cell.cellIdentity;val s=cell.cellSignalStrength;val id=known(i.ci)?.takeIf{it>0}
                CellReading("4G LTE",on,op(i),known(s.rsrp)?.takeIf{it in -140..-43},known(s.rsrq)?.takeIf{it in -34..3},known(s.rssnr)?.takeIf{it in -20..30&&(on||it!=0)},
                    if(Build.VERSION.SDK_INT>=30)i.bands.firstOrNull() else null,known(i.earfcn),known(i.pci),id?.toLong(),known(i.tac)?.takeIf{on||it>0},known(s.timingAdvance)?.takeIf{on},at)}
            Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->{val i=cell.cellIdentity as CellIdentityNr;val s=cell.cellSignalStrength as CellSignalStrengthNr
                CellReading("5G NR",on,op(i),known(s.ssRsrp)?.takeIf{it in -156..-31},known(s.ssRsrq)?.takeIf{it in -43..20},known(s.ssSinr)?.takeIf{it in -23..40&&(on||it!=0)},
                    if(Build.VERSION.SDK_INT>=30)i.bands.firstOrNull() else null,known(i.nrarfcn),known(i.pci),i.nci.takeIf{it!=Long.MAX_VALUE&&it>0},known(i.tac)?.takeIf{on||it>0},null,at)}
            cell is CellInfoGsm->{val i=cell.cellIdentity;CellReading("2G GSM",on,op(i),known(cell.cellSignalStrength.dbm)?.takeIf{it<0},null,null,null,known(i.arfcn),null,known(i.cid)?.takeIf{it>0}?.toLong(),known(i.lac)?.takeIf{it>0},null,at)}
            cell is CellInfoWcdma->{val i=cell.cellIdentity;CellReading("3G UMTS",on,op(i),known(cell.cellSignalStrength.dbm)?.takeIf{it<0},null,null,null,known(i.uarfcn),known(i.psc),known(i.cid)?.takeIf{it>0}?.toLong(),known(i.lac)?.takeIf{it>0},null,at)}
            else->null
        }
    }
    private fun showCells(cells:List<CellInfo>)=showReadings(cells.mapNotNull(::reading),SystemClock.elapsedRealtime())
    internal fun showReadings(rows:List<CellReading>,now:Long){
        val out=results?:return;if(tab!=2)return
        survey?.feed(rows)
        val p=CellExplain.primary(rows)
        if(p==null){out.removeAllViews();cellGauge=null;cellShown=null;cellTrail.clear()
            ui.put(out,ui.text(if(rows.isEmpty())"Nicio celulă disponibilă. Verifică locația, SIM-ul și permisiunile." else "Modemul nu raportează o celulă activă cu semnal măsurat."));return}
        status?.text="Se actualizează singur la 5 secunde"+(((now-p.at)/1000).takeIf{p.at>0&&it>=10}?.let{" • măsurat acum $it s"}?:"")
        val key=p.tech+"|"+p.operator;if(key!=cellKey){cellKey=key;cellTrail.clear()}
        if(cellTrail.lastOrNull()?.first!=p.at)cellTrail.add(p.at to p.dbm!!);cellTrail.removeAll{now-it.first>CellHistory.SPAN}
        if(cellGauge==null){
            out.removeAllViews();val c=ui.card(out,"");cellTitle=c.getChildAt(0) as TextView
            cellGauge=CellGauge(activity,ui).also{ui.put(c,it,4)};cellWords=ui.text("",15f).also{it.tag="cell:words";ui.put(c,it,8)}
            ui.put(c,ui.text("Semnalul în ultimele 3 minute (dBm)",13f,true),2);cellGraph=CellHistory(activity,ui).also{ui.put(c,it,4)}
            cellList=ui.col().also{ui.put(out,it,0)}
        }
        cellTitle?.text=CellExplain.connected(p.tech,registered(),p.operator)
        cellGauge?.show(p.tech,p.dbm);cellGraph?.show(p.tech,cellTrail.toList(),now)
        val level=CellExplain.level(p.tech,p.dbm!!)
        cellWords?.text=listOfNotNull(CellExplain.meaning(level),CellExplain.quality(p)?.let{(if(p.sinr!=null)"Semnal: " else "Calitate: ")+it},
            CellExplain.band(p).takeIf{it.isNotBlank()}?.let{"Banda: $it"+(CellExplain.bandMeaning(p)?.let{m->" — $m"}?:"")},
            CellExplain.distance(p)?.let{"Distanța până la antenă: $it (estimare)"},inventory.name(CellExplain.key(p))?.let{"Antena: $it"}?:CellExplain.site(p)?.let{"Antena: $it"}).joinToString("\n")
        val same=rows.map{it.copy(at=0)};if(same==cellShown)return;cellShown=same
        val list=cellList?:return;list.removeAllViews()
        networkCard(list,p)
        val near=ui.card(list,"Antene și celule în jur");ui.put(near,ui.text(CellExplain.counts(rows),15f,true).apply{tag="cell:counts"},4);ui.put(near,ui.text(CellExplain.neighbours(p,rows),14f),8)
        ui.explained(near,"De ce nu văd toate rețelele 2G, 3G și 4G","Modemul raportează celulele pe care le urmărește pentru SIM-ul tău, din orice generație. Android nu lasă o aplicație obișnuită să pornească o căutare completă sau să treacă telefonul pe 2G ori 3G.\n\nPoți face asta din setările Android: alege „doar 2G” sau „3G/2G” la modul rețelei și revino aici, ori folosește „Selectare manuală” ca să vezi toți operatorii. Revino apoi la modul automat.")
        ui.put(near,ui.button("Deschide setările rețelei mobile"){val s=listOf(android.provider.Settings.ACTION_NETWORK_OPERATOR_SETTINGS,android.provider.Settings.ACTION_DATA_ROAMING_SETTINGS,android.provider.Settings.ACTION_WIRELESS_SETTINGS);if(s.none{runCatching{activity.startActivity(Intent(it))}.isSuccess})Notice.makeText(activity,"Caută „Rețele mobile” în setările Android",Notice.LENGTH_LONG).show()})
        for(c in rows.filter{it!==p&&it.dbm!=null}.sortedWith(compareByDescending<CellReading>{it.active}.thenByDescending{it.dbm}).take(30)){
            ui.put(near,ui.text(listOf(inventory.name(CellExplain.key(c))?.let{"✓ $it"}.orEmpty(),if(c.active)"Conectat și aici" else "",c.tech,c.operator.ifBlank{CellExplain.network(c.plmn)}.let{if(it.isBlank())"" else "anunțată ca $it"},CellExplain.band(c),c.pci?.let{"celula $it"}.orEmpty()).filter{it.isNotBlank()}.joinToString(" • "),14f,true),2)
            ui.put(near,CellBar(activity,ui,c.tech,c.dbm!!),2);ui.put(near,ui.text("${c.dbm} dBm • ${CellExplain.word(CellExplain.level(c.tech,c.dbm))} • atinge pentru nume",13f).apply{minHeight=ui.dp(40);isClickable=true;isFocusable=true;setOnClickListener{nameCell(c)}},6)
        }
        val help=ui.foldCard(list,"Ce înseamnă valorile","cell-help")
        ui.put(help,ui.text("Puterea (dBm): cu cât este mai aproape de zero, cu atât semnalul este mai puternic; -80 este mult mai bun decât -110.\nCalitatea: cât de curat este semnalul. Un semnal puternic, dar cu zgomot, poate da internet lent.\nBanda: frecvențele joase ajung mai departe, cele înalte pot duce mai multe date.\nViteza reală depinde și de câți utilizatori sunt pe aceeași antenă; telefonul nu poate măsura asta.\nPragurile „bun” sau „slab” sunt orientative și diferă între producători și operatori.",13f))
        val tech=ui.foldCard(list,"Date tehnice","cell-tech")
        for(c in rows)ui.put(tech,ui.text((if(c.active)"Activă" else "Vecină")+" • ${c.tech}\n"+details(c),12f).apply{setTextIsSelectable(true)})
    }
    private fun nameCell(c:CellReading)=OwnDialog.show(activity,inventory,"Dă un nume antenei",CellExplain.site(c)?.let{"Antena $it"}?:"Celula ${c.pci?:"?"}","Celulă ${c.tech}",CellExplain.key(c),listOf(c.operator,CellExplain.band(c),CellExplain.identity(c)).filter{it.isNotBlank()}.joinToString(" • "),
        if(c.id==null)"Celula vecină nu își spune identitatea; numele se leagă de canal și de numărul PCI, care se pot repeta în altă zonă." else ""){cellShown=null}
    /** Network that serves the phone, which may differ from the name sent by a shared antenna. */
    private fun registered():String{val tm=activity.getSystemService(TelephonyManager::class.java)?:return "";return tm.networkOperatorName.orEmpty().ifBlank{CellExplain.network(CellExplain.plmn(tm.networkOperator.orEmpty()))}}
    private fun networkCard(list:LinearLayout,p:CellReading){
        val tm=activity.getSystemService(TelephonyManager::class.java);val n=ui.card(list,"Rețeaua și antena ta");val sim=tm?.simOperatorName.orEmpty()
        look.fact(n,"SIM",sim);look.fact(n,"Telefonul este înregistrat în",listOf(tm?.networkOperatorName.orEmpty(),CellExplain.plmn(tm?.networkOperator.orEmpty())).filter{it.isNotBlank()}.joinToString(" • "));look.fact(n,"Celula se anunță",listOf(p.operator,CellExplain.network(p.plmn)).filter{it.isNotBlank()}.distinct().joinToString(" • "))
        look.fact(n,"Roaming",if(tm?.isNetworkRoaming==true)"da" else "nu");look.fact(n,"Frecvență",CellExplain.frequency(p.tech,p.channel)?.let{"%.1f MHz".format(java.util.Locale.ROOT,it)}.orEmpty());p.extra.forEach{(k,v)->look.fact(n,k,v)}
        CellExplain.mismatch(sim,p.operator.ifBlank{CellExplain.network(p.plmn)},tm?.isNetworkRoaming==true,if(tm==null)1 else if(Build.VERSION.SDK_INT>=30)tm.activeModemCount else @Suppress("DEPRECATION") tm.phoneCount,p.extra["Rețele pe aceeași antenă"].orEmpty(),registered())?.let{look.note(n,it,AppTheme.palette.warn).tag="cell:mismatch"}
        ui.put(n,ui.button("Dă un nume acestei antene"){nameCell(p)}.apply{tag="cell:name"},2)
    }
    private fun details(c:CellReading):String{val lte=c.tech.startsWith("4G");val nr=c.tech.startsWith("5G")
        fun v(name:String,x:Any?,unit:String="")=x?.let{"$name $it$unit"}
        return listOfNotNull(v(if(nr)"SS-RSRP" else if(lte)"RSRP" else "Semnal",c.dbm," dBm"),v(if(nr)"SS-RSRQ" else "RSRQ",c.rsrq," dB"),v(if(nr)"SS-SINR" else "RSSNR",c.sinr," dB"),
            v(if(nr)"NRARFCN" else if(lte)"EARFCN" else if(c.tech.startsWith("3G"))"UARFCN" else "ARFCN",c.channel),CellExplain.frequency(c.tech,c.channel)?.let{"%.1f MHz".format(java.util.Locale.ROOT,it)},v("bandă",c.band),
            v(if(c.tech.startsWith("3G"))"PSC" else "PCI",c.pci),v(if(nr)"NCI" else "CID",c.id),v(if(lte||nr)"TAC" else "LAC",c.tac),v("TA",c.ta),v("PLMN",c.plmn.ifBlank{null}),c.extra.entries.joinToString(" • "){"${it.key} ${it.value}"}.ifBlank{null}).joinToString(" • ")}
    companion object{
        fun channel(f:Int)=when(f){2484->14;5935->2;in 2412..2472->(f-2407)/5;in 4900..4999->(f-4000)/5;in 5000..5924->(f-5000)/5;in 5955..7115->(f-5950)/5;else->0}
        fun width(r:android.net.wifi.ScanResult)=when(r.channelWidth){1->40;2->80;3->160;4->160;5->320;else->20}
    }
}
object WifiPalette {
    private val colors=longArrayOf(0xff65dfc4,0xffe7b65b,0xff72a9eb,0xffdc83c0,0xffaed66f,0xffff8c69,0xffb799ff,0xff58ccef,0xffffdd70,0xfff38ea3,0xff90df88,0xffc7c7ff,0xffefac75,0xff41b6a6,0xfff9bbeb,0xff9bc3ff,0xffd5ec83,0xffff776f,0xff9bdbff,0xffdfb8a0)
    fun color(index:Int)=AppTheme.series(colors[index.coerceIn(0,colors.lastIndex)].toInt())
}
private class WifiGraph(context:Context,private val rows:List<android.net.wifi.ScanResult>,private val band:Int):View(context){
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        val left=42f;val right=width-12f;val top=16f;val bottom=height-30f
        val lo=when(band){2->2400f;5->4900f;else->5925f};val hi=when(band){2->2500f;5->5925f;else->7125f}
        fun x(f:Float)=left+(f-lo)/(hi-lo)*(right-left)
        fun y(db:Float)=bottom-((db+100f)/80f).coerceIn(0f,1f)*(bottom-top)
        p.color=AppTheme.palette.surface2;c.drawRect(left,top,right,bottom,p)
        p.textSize=21f
        for(db in -100..-20 step 20){p.color=AppTheme.palette.stroke;c.drawLine(left,y(db.toFloat()),right,y(db.toFloat()),p);p.color=AppTheme.palette.muted;c.drawText("$db",0f,y(db.toFloat()),p)}
        c.save();c.clipRect(left,top,right,bottom)
        rows.forEachIndexed{i,r->
            val mid=if(r.centerFreq0>0)r.centerFreq0 else r.frequency
            val half=if(r.channelWidth==4)40f else RfPanel.width(r)/2f
            val mids=if(r.channelWidth==4&&r.centerFreq1>0)listOf(mid,r.centerFreq1)else listOf(mid)
            mids.forEach{m->val a=x(m-half);val b=x(m+half);val peak=y(r.level.toFloat())
                val path=Path().apply{moveTo(a,bottom);quadTo(x(m.toFloat()),2*peak-bottom,b,bottom)}
                p.color=WifiPalette.color(i);p.style=Paint.Style.STROKE;p.strokeWidth=3f;c.drawPath(path,p);p.style=Paint.Style.FILL
                if(m==mid){val label=(i+1).toString();p.textSize=18f;c.drawText(label,(x(m.toFloat())-p.measureText(label)/2+(i%3-1)*7).coerceIn(left,right-p.measureText(label)),(peak-4).coerceAtLeast(top+18),p)}
            }
        };c.restore();p.textSize=21f;p.color=AppTheme.palette.muted;c.drawText("${lo.toInt()} MHz",left,bottom+23,p);val end="${hi.toInt()} MHz";c.drawText(end,right-p.measureText(end),bottom+23,p)
    }
}

