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

class RfPanel(private val activity:Activity,private val root:LinearLayout,private val onBleCount:(Int)->Unit={}){
    private val ui=PanelUi(activity)
    private val handler=Handler(Looper.getMainLooper())
    private var tab=0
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
    private var wifiPage=0
    private val bleSeen=linkedMapOf<String,BleSeen>()
    private val bleDevices=hashMapOf<String,android.bluetooth.BluetoothDevice>()
    private val bleOpen=hashSetOf<String>()
    private var bleReader:BleInfoReader?=null
    private var hideUnknown=false
    @Volatile private var vendors:MacVendorTable?=null
    private val wifi get()=activity.applicationContext.getSystemService(WifiManager::class.java)
    fun close(){generation++;pending=false;stopOperations();handler.removeCallbacksAndMessages(null)}
    fun pause(){generation++;stopOperations();handler.removeCallbacksAndMessages(null);status?.text="Scanare oprită"}
    private fun stopOperations(){
        receiver?.let{runCatching{activity.unregisterReceiver(it)}};receiver=null
        bleReader?.close();bleReader=null
        callback?.let{cb->runCatching{scanner?.stopScan(cb)}};callback=null;scanner=null
    }
    fun render(initialTab:Int=0){
        ui.put(root,ui.text("RF Analyzer",26f,true))
        ui.put(root,ui.text("Date raportate de radiourile interne Android. Nu sunt eșantioane RF/IQ.",13f))
        Thread{ModelNames.load(activity);val db=runCatching{IdentityDatabases.oui(activity)}.getOrNull();activity.runOnUiThread{vendors=db;if(tab==0)showWifi() else if(tab==1)showBle()}}.start()
        val row=LinearLayout(activity)
        listOf("Wi-Fi","BLE","4G / 5G").forEachIndexed{i,name->row.addView(ui.button(name){switch(i)},LinearLayout.LayoutParams(0,-2,1f))}
        ui.put(root,row);content=ui.col();ui.put(root,content!!);switch(initialTab.coerceIn(0,2))
    }
    private fun switch(i:Int){
        close();tab=i;val c=content?:return;c.removeAllViews()
        ui.put(c,ui.text(when(i){0->"Rețele Wi-Fi • canale și RSSI";1->"Bluetooth LE • advertising";else->"Celule mobile • semnal și benzi"},18f,true))
        status=ui.text("Apasă pentru citire",14f);ui.put(c,status!!)
        ui.put(c,ui.button(when(i){0->"Scanează Wi-Fi";1->"Scanează BLE (30 s)";else->"Actualizează celule"}){authorize()})
        if(i==1){ui.put(c,ui.button("Oprește"){pause()});ui.put(c,CheckBox(activity).apply{text="Ascunde dispozitivele neidentificate";setTextColor(ui.fg);isChecked=hideUnknown;setOnCheckedChangeListener{_,v->hideUnknown=v;showBle()}})}
        if(i==0){val bands=LinearLayout(activity);listOf(2,5,6).forEach{b->bands.addView(ui.button("$b GHz"){band=b;wifiPage=0;showWifi()},LinearLayout.LayoutParams(0,-2,1f))};ui.put(c,bands)}
        results=ui.col();ui.put(c,results!!)
        ui.put(c,ui.text(when(i){0->"Grafic estimativ din frecvențele și lățimile canalelor Wi-Fi, nu analizor de spectru brut. Android limitează rata scanărilor; pornește locația.";1->"Identifică după numele, producătorul și serviciile anunțate. „Citește modelul” se conectează o singură dată, doar la apăsare, și citește informațiile publice. Adresele pot fi aleatorii; nu citește comunicații Bluetooth clasice sau criptate.";else->"Informațiile depind de modem, operator și Android. Nu permite demodulare GSM/LTE/NR sau acces la conversații."},13f))
        if(i==0)showWifi()
    }
    private fun permissions():Array<String> = if(tab==1&&Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
    private fun authorize(){
        val missing=permissions().filter{activity.checkSelfPermission(it)!=PackageManager.PERMISSION_GRANTED}
        if(missing.isNotEmpty()){pending=true;activity.requestPermissions(permissions(),7401)}else start()
    }
    fun permissionResult(code:Int){if(code!=7401||!pending)return;pending=false
        if(permissions().all{activity.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})start()else status?.text="Permisiune refuzată. Activează permisiunile din setările aplicației."
    }
    private fun start(){generation++;stopOperations();handler.removeCallbacksAndMessages(null);try{when(tab){0->scanWifi();1->scanBle();else->scanCell()}}catch(e:Exception){status?.text="Indisponibil: "+(e.message?:e.javaClass.simpleName)}}
    @Suppress("DEPRECATION")
    private fun scanWifi(){
        val gen=generation
        wifiPage=0;wifiRows=wifi.scanResults;showWifi()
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
    private fun showWifi(){
        if(tab!=0)return;val out=results?:return;out.removeAllViews()
        val rows=wifiRows.filter{bandOf(it.frequency)==band}.distinctBy{it.BSSID}.sortedWith(compareByDescending<ScanResult>{it.level}.thenBy{it.BSSID})
        val pages=maxOf(1,(rows.size+19)/20);wifiPage=wifiPage.coerceIn(0,pages-1)
        val page=rows.drop(wifiPage*20).take(20)
        ui.put(out,ui.text("$band GHz • "+rows.size+" puncte de acces",16f,true))
        if(pages>1){
            val nav=LinearLayout(activity)
            nav.addView(ui.button("◀ Anterior"){wifiPage--;showWifi()}.apply{isEnabled=wifiPage>0},LinearLayout.LayoutParams(0,-2,1f))
            nav.addView(ui.button("Următor ▶"){wifiPage++;showWifi()}.apply{isEnabled=wifiPage<pages-1},LinearLayout.LayoutParams(0,-2,1f))
            ui.put(out,nav,4);ui.put(out,ui.text("Grafic "+(wifiPage+1)+" / "+pages+" • până la 20 rețele",13f))
        }
        if(band==2&&rows.isNotEmpty()){
            val ranking=DiagnosticMath.channels24(rows.map{r->DiagnosticMath.AccessPoint(r.centerFreq0.takeIf{it>0}?:r.frequency,width(r),r.level)})
            val info=ranking.joinToString(" · "){"CH "+it.first+" ("+"%.1f".format(it.second)+")"}
            ui.put(out,ui.button("Canal sugerat (20 MHz): "+ranking.first().first+"  ⓘ"){
                android.app.AlertDialog.Builder(activity).setTitle("Canale Wi-Fi 2,4 GHz").setMessage("Scor relativ de suprapunere ponderat după puterea semnalului; mai mic este mai favorabil.\n"+info+"\nNu măsoară ocuparea reală sau interferența non-Wi-Fi. Verifică rezultatul după schimbare.").setPositiveButton("Închide",null).show()
            })
        }
        val graph=WifiGraph(activity,page,band);out.addView(graph,LinearLayout.LayoutParams(-1,ui.dp(225)))
        for((i,r) in page.withIndex()){
            val c=ui.card(out,"#"+(i+1)+"  "+r.SSID.ifBlank{"SSID ascuns"})
            val swatch=android.graphics.drawable.GradientDrawable().apply{setColor(WifiPalette.color(i));cornerRadius=ui.dp(3).toFloat();setBounds(0,0,ui.dp(18),ui.dp(18))}
            (c.getChildAt(0) as? TextView)?.apply{
                setCompoundDrawablesRelative(swatch,null,null,null);compoundDrawablePadding=ui.dp(10)
                contentDescription=text.toString()+", culoare identică cu graficul"
            }
            ui.put(c,ui.text("${r.level} dBm • canal ${channel(r.frequency)} • ${r.frequency} MHz • ${width(r)} MHz • ⓘ").apply{setOnClickListener{
                android.app.AlertDialog.Builder(activity).setTitle("Parametri Wi-Fi").setMessage("RSSI: nivel recepționat în dBm; mai aproape de 0 = mai puternic.\nCanal: indexul frecvenței primare.\nMHz: frecvență centrală a canalului primar.\nLățime canal: spectrul nominal ocupat, nu debitul real.\nBSSID: adresa punctului de acces.\nCapabilități: autentificare și protocoale anunțate; nu audit de securitate.").setPositiveButton("Închide",null).show()
            }})
            val wps=if(Build.VERSION.SDK_INT>=30)r.informationElements.filter{it.id==221}.firstNotNullOfOrNull{e->runCatching{val b=e.getBytes();WifiIdentity.wps(ByteArray(b.remaining()).also{x->b.get(x)})}.getOrNull()?.takeIf{it.isNotEmpty()}}.orEmpty() else emptyMap()
            val vendor=if(NetworkIdentity.localMac(r.BSSID))"" else vendors?.lookup(r.BSSID).orEmpty()
            val what=listOf(WifiIdentity.product(wps),wps["nume"].orEmpty(),vendor).filter{it.isNotBlank()}.distinct()
            ui.put(c,ui.text(what.firstOrNull()?.let{WifiIdentity.kind(r.SSID,r.BSSID)+" • "+it}?:WifiIdentity.kind(r.SSID,r.BSSID),15f,true))
            val standard=if(Build.VERSION.SDK_INT>=30)when(r.wifiStandard){ScanResult.WIFI_STANDARD_11N->"Wi-Fi 4";ScanResult.WIFI_STANDARD_11AC->"Wi-Fi 5";ScanResult.WIFI_STANDARD_11AX->"Wi-Fi 6";8->"Wi-Fi 7";1->"Wi-Fi vechi (a/b/g)";else->""} else ""
            ui.put(c,ui.text(listOf(standard,"Securitate: "+WifiIdentity.security(r.capabilities),BleAds.near(r.level)).filter{it.isNotBlank()}.joinToString(" • ")+if(what.size>1)"\n"+what.drop(1).joinToString(" • ") else "",13f))
            val seconds=((SystemClock.elapsedRealtimeNanos()/1000-r.timestamp)/1000000).coerceAtLeast(0)
            ui.put(c,ui.text("${r.BSSID} • acum ${seconds}s\n${r.capabilities}",12f))
        }
    }
    private fun scanBle(){
        val gen=generation;bleSeen.clear();bleDevices.clear();bleOpen.clear();showBle();val adapter=activity.getSystemService(BluetoothManager::class.java)?.adapter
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
        status?.text="Scanez BLE timp de 30 de secunde…"
        handler.postDelayed({if(gen==generation){stopOperations();showBle();onBleCount(bleSeen.size);status?.text="Gata • ${bleSeen.size} dispozitive • ${bleSeen.values.count{BleAds.identify(it).confidence!="Necunoscută"}} identificate"}},30000)
    }
    private fun merge(s:BleSeen,r:android.bluetooth.le.ScanResult){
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
            if(error==null){bleSeen[addr]?.details=info;showBle()}else{button.isEnabled=true;button.text="Citește modelul";Toast.makeText(activity,error,Toast.LENGTH_LONG).show()}
        }.also{it.start()}
    }
    private fun showBle(){
        if(tab!=1)return
        val out=results?:return;out.removeAllViews()
        val rows=bleSeen.values.map{it to BleAds.identify(it)}
        if(rows.isEmpty())return
        val groups=rows.groupingBy{it.second.kind}.eachCount().entries.sortedByDescending{it.value}
        ui.put(out,ui.text(groups.take(8).joinToString(" • "){"${it.value} × ${it.key}"},13f))
        val order=mapOf("Ridicată" to 0,"Medie" to 1,"Scăzută" to 2)
        for((s,hint) in rows.filter{!hideUnknown||it.second.confidence!="Necunoscută"||it.first.details.isNotEmpty()}.sortedWith(compareBy<Pair<BleSeen,TypeHint>>{order[it.second.confidence]?:3}.thenByDescending{it.first.best}).take(120)){
            val addr=s.address
            s.data[0xfcd2]?.let{WeatherData.bthome(s.name.ifBlank{addr},it,s.at)}
            val read=listOf(s.details["Producător"].orEmpty(),s.details["Model"].orEmpty()).filter{it.isNotBlank()}.joinToString(" ")
            val title=s.name.ifBlank{s.details["Nume"].orEmpty()}.ifBlank{read}.ifBlank{hint.model}.ifBlank{hint.kind}
            val c=ui.card(out,title)
            if(title!=hint.kind)ui.put(c,ui.text(hint.kind,16f,true))
            listOf(hint.model,read).filter{it.isNotBlank()&&it!=title}.distinct().forEach{ui.put(c,ui.text("Model: $it",15f))}
            val manufacturers=s.company.keys.mapNotNull{IdentityDatabases.companies(activity)[it]}.distinct()
            if(manufacturers.isNotEmpty())ui.put(c,ui.text("Producător anunțat: "+manufacturers.joinToString(),13f))
            s.company[0x004c]?.let{BleAds.podsBattery(it)}?.let{ui.put(c,ui.text("Baterie: $it",13f))}
            val more=s.details.filterKeys{it !in setOf("Producător","Model","Nume")}
            if(more.isNotEmpty())ui.put(c,ui.text(more.entries.joinToString(" • "){it.key+": "+it.value},13f))
            ui.put(c,ui.text("Încredere: "+hint.confidence+" • "+hint.reason,13f))
            ui.put(c,ui.text("${s.rssi} dBm • ${BleAds.near(s.rssi)} • $addr",13f))
            if(s.connectable&&s.details.isEmpty())ui.put(c,ui.button("Citește modelul"){}.also{b->b.setOnClickListener{readModel(addr,b)}},5)
            val technical=ui.col().apply{visibility=if(addr in bleOpen)View.VISIBLE else View.GONE}
            ui.put(c,ui.button("Detalii advertising"){if(!bleOpen.add(addr))bleOpen.remove(addr);technical.visibility=if(addr in bleOpen)View.VISIBLE else View.GONE},5)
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
    }
    @Suppress("DEPRECATION")
    private fun scanCell(){
        val tm=activity.getSystemService(TelephonyManager::class.java)?:throw IllegalStateException("Modem indisponibil")
        showCells(tm.allCellInfo.orEmpty());status?.text="Ultimele celule disponibile (cache)"
        if(Build.VERSION.SDK_INT>=29){val gen=generation
            tm.requestCellInfoUpdate(activity.mainExecutor,object:TelephonyManager.CellInfoCallback(){
                override fun onCellInfo(list:MutableList<CellInfo>){if(gen==generation){showCells(list);status?.text="Răspuns modem • poate conține date cache"}}
                override fun onError(errorCode:Int,detail:Throwable?){if(gen==generation)status?.text="Actualizare modem indisponibilă ($errorCode); cache păstrat"}
            })
        }
    }
    private fun metric(v:Int)=if(v==Int.MAX_VALUE)"—" else v.toString()
    private fun showCells(cells:List<CellInfo>){
        val out=results?:return;out.removeAllViews()
        if(cells.isEmpty())ui.put(out,ui.text("Nicio celulă disponibilă. Verifică locația, SIM-ul și permisiunile."))
        for(cell in cells.sortedByDescending{it.isRegistered}){
            val tech=when{cell is CellInfoLte->"4G LTE";cell is CellInfoGsm->"2G GSM";cell is CellInfoWcdma->"3G UMTS";Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->"5G NR";else->cell.javaClass.simpleName.removePrefix("CellInfo")}
            val operator=if(Build.VERSION.SDK_INT<28)null else when{cell is CellInfoLte->cell.cellIdentity.operatorAlphaLong;cell is CellInfoGsm->cell.cellIdentity.operatorAlphaLong;cell is CellInfoWcdma->cell.cellIdentity.operatorAlphaLong;Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->cell.cellIdentity.operatorAlphaLong;else->null}?.toString()?.takeIf{it.isNotBlank()}
            val c=ui.card(out,"${if(cell.isRegistered)"Activă" else "Vecină"} • $tech"+(operator?.let{" • $it"}?:""))
            val info=when{
                cell is CellInfoLte->{val id=cell.cellIdentity;val s=cell.cellSignalStrength
                    "CID ${metric(id.ci)} • PCI ${metric(id.pci)} • TAC ${metric(id.tac)}\nEARFCN ${metric(id.earfcn)} • benzi ${if(Build.VERSION.SDK_INT>=30)id.bands.joinToString().ifBlank{"—"} else "—"}\nRSRP ${metric(s.rsrp)} dBm • RSRQ ${metric(s.rsrq)} dB • RSSNR ${metric(s.rssnr)} dB\nSemnal ${metric(s.dbm)} dBm"}
                Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->{val id=cell.cellIdentity as CellIdentityNr;val s=cell.cellSignalStrength as CellSignalStrengthNr
                    "NCI ${if(id.nci==Long.MAX_VALUE)"—" else id.nci} • PCI ${metric(id.pci)} • TAC ${metric(id.tac)}\nNRARFCN ${metric(id.nrarfcn)} • benzi ${if(Build.VERSION.SDK_INT>=30)id.bands.joinToString().ifBlank{"—"} else "—"}\nSS-RSRP ${metric(s.ssRsrp)} dBm • SS-RSRQ ${metric(s.ssRsrq)} dB • SS-SINR ${metric(s.ssSinr)} dB"}
                cell is CellInfoGsm->"CID ${metric(cell.cellIdentity.cid)} • ARFCN ${metric(cell.cellIdentity.arfcn)} • ${metric(cell.cellSignalStrength.dbm)} dBm"
                cell is CellInfoWcdma->"CID ${metric(cell.cellIdentity.cid)} • UARFCN ${metric(cell.cellIdentity.uarfcn)} • ${metric(cell.cellSignalStrength.dbm)} dBm"
                else->"Tip raportat de modem; detalii indisponibile"
            }
            ui.put(c,ui.text(info,13f))
        }
    }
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

