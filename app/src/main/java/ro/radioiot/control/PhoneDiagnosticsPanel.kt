package ro.radioiot.control

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.hardware.*
import android.location.*
import android.media.*
import android.net.*
import android.net.wifi.WifiManager
import android.os.*
import android.telephony.*
import android.view.Gravity
import android.view.View
import android.widget.*
import java.net.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Foreground measurements with explicit controls and no invented measurements. */
@Suppress("DEPRECATION")
class PhoneDiagnosticsPanel(private val a:Activity,private val root:LinearLayout,
                            private val wifiAnalyzer:()->Unit,private val bleAnalyzer:()->Unit) {
    private val ui=PanelUi(a)
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newFixedThreadPool(3)
    private val sensors by lazy{a.getSystemService(SensorManager::class.java)}
    private val location by lazy{a.getSystemService(LocationManager::class.java)}
    private lateinit var page:LinearLayout
    private var tab=0
    @Volatile private var active=false
    private var closed=false
    @Volatile private var generation=0
    private var pending=0
    private var graph:DiagnosticTrend?=null
    private var graphKey=""
    private var graphTitle:TextView?=null
    private val data=linkedMapOf<String,TextView>()
    private val labels=linkedMapOf<String,String>()
    private val recent=linkedMapOf<String,ArrayDeque<DiagnosticTrend.Point>>()
    private val sensorValues=mutableMapOf<Int,FloatArray>()
    private var cellsCard:LinearLayout?=null
    private var cellBusy=false
    private var cellSource:List<CellInfo> = emptyList()
    private var locationEnabled=false
    private var fix:Location?=null
    private var gnss:GnssStatus?=null
    private var environmentAuto=false
    private var autoFields:List<EditText> = emptyList()
    private var lastCellTime=Long.MIN_VALUE
    private var cellsSignature=""
    private var networkBusy=false
    @Volatile private var networkRun=0
    @Volatile private var mic:AudioRecord?=null
    @Volatile private var micRms:Double?=null
    private var micWanted=false
    private var micGeneration=0
    @Volatile private var netProcess:java.lang.Process?=null
    private val tabs=listOf("Mobil 4G/5G","Wi-Fi","GPS / GNSS","Senzori","Baterie","Dispozitiv","Umiditate","Zgomot","Rețea")
    private val tabButtons=mutableListOf<Button>()
    private fun fmt(v:Double?,unit:String="",digits:Int=1):String =
        if(v==null||!v.isFinite())"Indisponibil" else String.format(Locale.getDefault(),"%.${digits}f",v)+(if(unit.isBlank())"" else " $unit")
    private fun int(v:Int,unit:String="")=if(v==Int.MAX_VALUE||v==Int.MIN_VALUE)"Indisponibil" else "$v"+if(unit.isBlank())"" else " $unit"
    private fun help(name:String,description:String,value:String)=AlertDialog.Builder(a).setTitle(name).setMessage("$value\n\n$description").setPositiveButton("Închide",null).show()
    private fun metric(p:LinearLayout,key:String,name:String,description:String,initial:String="Indisponibil"):TextView {
        val line=LinearLayout(a).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,ui.dp(5),0,ui.dp(5));minimumHeight=ui.dp(46);background=ui.ripple(ui.surface,8)}
        val nameV=ui.text(name,14f).apply{setTextColor(ui.muted)}
        val value=ui.text(initial,15f,true).apply{gravity=Gravity.END;setTextColor(ui.fg)}
        line.addView(nameV,LinearLayout.LayoutParams(0,-2,1f));line.addView(value,LinearLayout.LayoutParams(0,-2,1.2f))
        val icon=ui.text("ⓘ",20f,true).apply{setTextColor(ui.accent);gravity=Gravity.CENTER}
        line.addView(icon,LinearLayout.LayoutParams(ui.dp(36),ui.dp(42)))
        line.contentDescription="$name. Atinge pentru explicații."
        line.setOnClickListener{help(name,description,value.text.toString())}
        ui.put(p,line,1);p.addView(View(a).apply{setBackgroundColor(ui.stroke)},LinearLayout.LayoutParams(-1,ui.dp(1)))
        data[key]=value;labels[key]=name;return value
    }
    private fun set(key:String,value:String){data[key]?.text=value}
    private fun msg(parent:LinearLayout,s:String)=ui.put(parent,ui.text(s,13f))
    private fun request(code:Int,vararg permissions:String):Boolean {
        if(permissions.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})return true
        pending=code;a.requestPermissions(permissions,code);return false
    }
    private fun fine()=a.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
    fun permissionResult(code:Int){if(code!=pending)return;pending=0
        when(code){7510->{if(fine()){if(tab==0)refreshCells(true);if(tab==2){locationEnabled=true;startGnss()};if(tab==1)updateWifi()}}
            7511->{if(tab==7&&a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED){micWanted=true;startMic()}}}
    }
    fun render(){
        ui.put(root,ui.text("Diagnostic telefon",26f,true),4)
        msg(root,"Măsurători locale · atinge orice rând pentru explicații. Locația și microfonul sunt folosite la cerere.")
        ui.put(root,ui.button("Raport hardware",ButtonKind.PRIMARY){HardwareReport.open(a)}.apply{tag="hw:open"},4)
        msg(root,"Listează interfețele telefonului și stația încorporată, dacă există. Numai citire, fără root, IMEI, conturi sau adrese MAC.")
        for(group in tabs.indices.chunked(3)){
            val row=LinearLayout(a)
            group.forEach{i->val b=ui.button(tabs[i]){select(i)};tabButtons.add(b);row.addView(b,LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=ui.dp(3)})}
            ui.put(root,row,4)
        }
        page=ui.col();ui.put(root,page)
        select(0);resume()
    }
    private fun select(i:Int){
        stopPage();tab=i;generation++;data.clear();labels.clear();recent.clear();graph=null;graphKey="";graphTitle=null;cellsCard=null;cellsSignature="";lastCellTime=Long.MIN_VALUE;fix=null;gnss=null;environmentAuto=false;autoFields=emptyList()
        page.removeAllViews()
        tabButtons.forEachIndexed{j,b->b.isSelected=j==i;b.setTextColor(if(j==i)ui.accent else ui.fg);b.background=ui.ripple(if(j==i)ui.accentSoft else ui.surface2,12,ui.stroke)}
        when(i){0->cellPage();1->wifiPage();2->gpsPage();3->sensorPage();4->batteryPage();5->devicePage();6->humidityPage();7->noisePage();8->networkPage()}
        ui.put(page,ui.button("Copiază raportul acestei pagini"){val report=report();(a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(tabs[tab],report));Notice.makeText(a,"Raport copiat",Notice.LENGTH_SHORT).show()})
        ui.put(page,ui.button("Partajează raportul"){a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report()),"Raport diagnostic"))})
        ui.put(page,ui.button("Salvează PDF / imprimare"){DiagnosticPrint.print(a,report(),tabs[tab])})
        if(active)startPage()
    }
    private fun report()=buildString{append("Radio & IoT · ").append(tabs[tab]).append(" · ").append(java.util.Date()).append("\n")
        data.forEach{(key,value)->append(if(key.startsWith("cell.")) "Celulă "+((key.split(".").getOrNull(1)?.toIntOrNull()?:0)+1)+" · "+(labels[key]?:key) else labels[key]?:key).append(": ").append(value.text).append("\n")}}
    private val tick=object:Runnable{override fun run(){if(!active||closed)return
        runCatching{when(tab){0->refreshCells(false);1->updateWifi();2->updateGps();3->updateSensors();4->updateBattery();5->updateDevice();6->updateHumidityAuto();7->updateNoise();8->updateNetwork()}}.onFailure{CrashJournal.record(a,"Diagnostic "+tabs[tab],it)}
        main.postDelayed(this,2000)
    }}
    fun resume(){if(closed||active)return;active=true;startPage();main.removeCallbacks(tick);main.post(tick)}
    fun pause(){active=false;main.removeCallbacks(tick);stopPage();generation++;if(tab==2){fix=null;gnss=null;listOf("lat","lon","alt","msl","accuracy","vertical","speed","bearing","fixAge","sat","cn0","constellation").forEach{set(it,"Indisponibil")};set("gps","Oprit · pornește din nou")};if(tab==7)set("noise","Oprit")}
    fun close(){pause();closed=true;main.removeCallbacksAndMessages(null);worker.shutdownNow()}
    private fun startPage(){
        when(tab){0->refreshCells(false);1->updateWifi();2->if(locationEnabled&&fine())startGnss();3->startSensors(false);4->updateBattery();5->updateDevice();6->if(environmentAuto)startSensors(true);7->if(micWanted)startMic();8->updateNetwork()}
    }
    private fun stopPage(){
        runCatching{sensors?.unregisterListener(sensorListener)};sensorValues.clear()
        runCatching{location?.removeUpdates(locListener)};runCatching{location?.unregisterGnssStatusCallback(gnssCallback)};runCatching{location?.unregisterGnssMeasurementsCallback(measures)}
        stopMic();micWanted=false;locationEnabled=false;networkRun++;netProcess?.destroy();netProcess=null;networkBusy=false;cellBusy=false
    }
    private fun trend(p:LinearLayout,key:String,name:String,lo:Double?,hi:Double?,unit:String){
        graphTitle=ui.text(name,14f,true);ui.put(p,graphTitle!!,4)
        graph=DiagnosticTrend(a,lo,hi,unit);p.addView(graph,LinearLayout.LayoutParams(-1,ui.dp(170)))
        graphKey=key;graph?.points=recent[key]?.toList().orEmpty()
    }
    private fun chooseTrend(key:String,title:String,lo:Double?,hi:Double?,unit:String){
        graphKey=key;graphTitle?.text=title;graph?.apply{bounds(lo,hi,unit);points=recent[key]?.toList().orEmpty()}
    }
    private fun sample(key:String,v:Double?,time:Long=SystemClock.elapsedRealtime()){
        val list=recent.getOrPut(key){ArrayDeque()}
        if(list.lastOrNull()?.time==time)return
        list.addLast(DiagnosticTrend.Point(time,v?.takeIf{it.isFinite()}))
        while(list.size>180||list.firstOrNull()?.let{time-it.time>180000}==true)list.removeFirst()
        if(graphKey==key)graph?.points=list.toList()
    }

    private fun cellPage(){
        val p=ui.card(page,"Radio celulară")
        msg(p,"Date de la modem; disponibilitatea 5G NSA, celule vecine și CQI depinde de telefon și operator.")
        ui.put(p,ui.button("Permite locația / actualizează celule"){if(request(7510,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))refreshCells(true)})
        metric(p,"operator","Operator","Numele rețelei mobile raportat de modem; nu identifică poziția antenei.")
        metric(p,"tech","Tehnologie","Tipul celulei de serviciu raportate (GSM, WCDMA, LTE, NR); 5G NSA poate avea o ancoră LTE.")
        metric(p,"rsrp","RSRP / SS-RSRP","Puterea semnalului de referință, în dBm. Orientativ LTE: peste −90 foarte bun, −90…−105 utilizabil, sub −115 slab. Pragurile diferă la NR.")
        metric(p,"rsrq","RSRQ / SS-RSRQ","Calitatea semnalului de referință în dB, influențată de încărcare și interferențe. La LTE circa −10 dB sau mai bine este bun; sub −15 dB poate fi slab.")
        metric(p,"sinr","RSSNR / SS-SINR","Raport semnal la zgomot (și interferență, conform metricii), în dB. Peste 20 este favorabil, în jur de 0 dificil. Nu este viteză internet.")
        metric(p,"level","Nivel modem","Scară Android 0–4; pragurile pot fi configurate de operator.")
        metric(p,"cellAge","Vechime","Timpul de la eșantionul modemului, nu de la redesenarea aplicației.")
        val row=LinearLayout(a)
        listOf("RSRP","RSRQ","SINR").forEachIndexed{i,n->row.addView(ui.button(n){when(i){0->chooseTrend("rsrp","RSRP (dBm)",-140.0,-40.0,"dBm");1->chooseTrend("rsrq","RSRQ (dB)",-45.0,20.0,"dB");else->chooseTrend("sinr","RSSNR / SINR (dB)",-30.0,50.0,"dB")}},LinearLayout.LayoutParams(0,-2,1f))}
        ui.put(p,row);trend(p,"rsrp","RSRP (dBm)",-140.0,-40.0,"dBm")
        cellsCard=ui.card(page,"Celule înregistrate și vecine")
        msg(cellsCard!!,"Aștept informații de la modem.")
    }
    private fun refreshCells(force:Boolean){
        if(!active||tab!=0)return
        if(!fine()){set("tech","Necesită locație precisă");return}
        if(cellBusy&&!force)return
        val tm=a.getSystemService(TelephonyManager::class.java)?:return
        set("operator",runCatching{tm.networkOperatorName}.getOrNull()?.ifBlank{"Necunoscut"}?:"Necunoscut")
        val gen=generation
        if(force&&Build.VERSION.SDK_INT>=29){runCatching{tm.requestCellInfoUpdate(a.mainExecutor,object:TelephonyManager.CellInfoCallback(){
            override fun onCellInfo(list:MutableList<CellInfo>){if(gen==generation&&active){cellSource=list;displayCells(list)}}
            override fun onError(errorCode:Int,detail:Throwable?){if(gen==generation)set("cellAge","Actualizare refuzată; cache")}
        })}}
        if(cellBusy)return
        cellBusy=true
        worker.execute{val result=runCatching{tm.allCellInfo.orEmpty()};main.post{
            if(gen==generation&&active){cellBusy=false
                result.onSuccess{cellSource=it;displayCells(it)}.onFailure{set("tech","Citire modem indisponibilă")}}
        }}
    }
    private fun displayCells(cells:List<CellInfo>){
        val registered=cells.filter{it.isRegistered}
        val cell=if(Build.VERSION.SDK_INT>=29)registered.firstOrNull{it is CellInfoNr}?:registered.firstOrNull() else registered.firstOrNull()
        fun clearSignal(){listOf("rsrp","rsrq","sinr","level","cellAge").forEach{set(it,"Indisponibil")}}
        if(cell==null){clearSignal();set("tech","Nicio celulă înregistrată")}
        else {
            var r:Int?=null;var q:Int?=null;var s:Int?=null;var level:Int?=null
            when{
                cell is CellInfoLte->{val st=cell.cellSignalStrength;r=st.rsrp;q=st.rsrq;s=st.rssnr;level=st.level}
                Build.VERSION.SDK_INT>=29&&cell is CellInfoNr->{val st=cell.cellSignalStrength as CellSignalStrengthNr;r=st.ssRsrp;q=st.ssRsrq;s=st.ssSinr;level=st.level}
                cell is CellInfoGsm->{level=cell.cellSignalStrength.level}
                cell is CellInfoWcdma->{level=cell.cellSignalStrength.level}
            }
            set("tech",cell.javaClass.simpleName.removePrefix("CellInfo"))
            set("rsrp",r?.let{int(it,"dBm")}?: "Indisponibil");set("rsrq",q?.let{int(it,"dB")}?: "Indisponibil");set("sinr",s?.let{int(it,"dB")}?: "Indisponibil");set("level",level?.let{"$it / 4"}?:"Indisponibil")
            val t=if(Build.VERSION.SDK_INT>=30)cell.timestampMillis else cell.timeStamp/1000000
            val age=SystemClock.elapsedRealtime()-t
            set("cellAge",if(age>=0&&t>0)"${age/1000} s" else "Indisponibil")
            if(t>0&&t!=lastCellTime){lastCellTime=t
                listOf("rsrp" to r,"rsrq" to q,"sinr" to s).forEach{(k,v)->sample(k,v?.takeUnless{it==Int.MAX_VALUE}?.toDouble(),t)}
            }
        }
        val signature=cells.take(25).joinToString("|"){it.toString().substringBefore("mTimeStamp")}
        val card=cellsCard?:return
        // Keep stable rows on cached reads.
        if(signature==cellsSignature)return;cellsSignature=signature
        while(card.childCount>1)card.removeViewAt(1)
        data.keys.filter{it.startsWith("cell.")}.toList().forEach{data.remove(it);labels.remove(it)}
        if(cells.isEmpty()){msg(card,"Niciun rezultat. Verifică SIM, locația și permisiunea.");return}
        cells.sortedByDescending{it.isRegistered}.take(25).forEachIndexed{i,c->
            val p=ui.card(card,(if(c.isRegistered)"Serviciu" else "Vecină")+" · "+c.javaClass.simpleName.removePrefix("CellInfo"))
            fun v(n:String,desc:String,value:String){metric(p,"cell.$i.$n",n,desc,value)}
            fun signal(st:CellSignalStrength){v("dBm","Puterea raportată de tehnologia celulei. LTE/NR folosesc de obicei RSRP; GSM folosește RSSI.",int(st.dbm,"dBm"));v("ASU","Scară specifică tehnologiei, nu dBm și nu comparabilă direct între standarde.",int(st.asuLevel));v("Nivel","Nivel semnal Android 0–4.",int(st.level))}
            if(c is CellInfoLte){val id=c.cellIdentity;val st=c.cellSignalStrength;signal(st)
                v("MCC/MNC","Cod țară și cod operator mobil.",if(Build.VERSION.SDK_INT>=28)(id.mccString?:"—")+"/"+(id.mncString?:"—") else int(id.mcc)+"/"+int(id.mnc))
                v("CID","Identificator celulă LTE (ECI).",int(id.ci));v("PCI","Identitate fizică locală, reutilizată între site-uri.",int(id.pci));v("TAC","Codul ariei de urmărire a mobilității.",int(id.tac));v("EARFCN","Număr canal radio LTE, nu frecvență MHz.",int(id.earfcn))
                if(Build.VERSION.SDK_INT>=30)v("Bandă","Benzile LTE raportate de modem.",id.bands.joinToString().ifBlank{"Indisponibil"})
                v("RSRP","Puterea de referință LTE.",int(st.rsrp,"dBm"));v("RSRQ","Calitatea de referință LTE.",int(st.rsrq,"dB"));v("RSSNR","Raport semnal-zgomot de referință LTE.",int(st.rssnr,"dB"));v("CQI","Indicator calitate canal (0–15), folosit la adaptarea modulației.",int(st.cqi));v("TA","Timing advance LTE: ajustare sincronizare uplink în trepte. Nu este măsurare GPS.",int(st.timingAdvance))
                v("Distanță TA","Estimare radială idealizată TA × 78,125 m; multipath și cuantizarea pot produce erori mari.",fmt(DiagnosticMath.lteDistance(st.timingAdvance),"m",0))
                if(Build.VERSION.SDK_INT>=28)v("Lățime canal","Lățime de bandă LTE în kHz.",int(id.bandwidth,"kHz"))
            }else if(Build.VERSION.SDK_INT>=29&&c is CellInfoNr){val id=c.cellIdentity as CellIdentityNr;val st=c.cellSignalStrength as CellSignalStrengthNr;signal(st)
                v("MCC/MNC","Cod țară și operator.",(id.mccString?:"—")+"/"+(id.mncString?:"—"))
                v("NCI","Identificator celulă 5G NR.",if(id.nci==Long.MAX_VALUE)"Indisponibil" else id.nci.toString());v("PCI","Identitatea fizică NR, reutilizabilă.",int(id.pci));v("TAC","Arie de urmărire mobilă.",int(id.tac));v("NRARFCN","Numărul canalului radio NR.",int(id.nrarfcn))
                if(Build.VERSION.SDK_INT>=30)v("Bandă","Benzile NR raportate de modem.",id.bands.joinToString().ifBlank{"Indisponibil"})
                v("SS-RSRP","Putere semnal sincronizare NR.",int(st.ssRsrp,"dBm"));v("SS-RSRQ","Calitate semnal sincronizare NR.",int(st.ssRsrq,"dB"));v("SS-SINR","Raport semnal la interferențe și zgomot NR.",int(st.ssSinr,"dB"))
                v("CSI-RSRP","Putere măsurată pe semnalul CSI-RS, dacă este raportată.",int(st.csiRsrp,"dBm"));v("CSI-RSRQ","Calitate CSI-RS.",int(st.csiRsrq,"dB"));v("CSI-SINR","Raport semnal/interferențe/zgomot CSI-RS.",int(st.csiSinr,"dB"))
            }else if(c is CellInfoGsm){signal(c.cellSignalStrength);v("CID","Identificator celulă GSM.",int(c.cellIdentity.cid));v("ARFCN","Număr canal GSM.",int(c.cellIdentity.arfcn));v("LAC","Cod arie locație GSM.",int(c.cellIdentity.lac))}
            else if(c is CellInfoWcdma){signal(c.cellSignalStrength);v("CID","Identificator celulă UMTS.",int(c.cellIdentity.cid));v("UARFCN","Număr canal UMTS.",int(c.cellIdentity.uarfcn));v("PSC","Cod de scrambling primar.",int(c.cellIdentity.psc))}
            else msg(p,"Detaliile acestei tehnologii nu sunt implementate.")
        }
    }

    private fun wifiPage(){
        val p=ui.card(page,"Conexiune Wi-Fi")
        ui.put(p,ui.button("Permite citirea SSID / BSSID"){if(request(7510,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))updateWifi()})
        metric(p,"ssid","SSID","Numele rețelei Wi-Fi conectate, nu un identificator unic.")
        metric(p,"bssid","BSSID","Adresa MAC a AP-ului conectat. În mesh identifică nodul radio; poate fi ascunsă de Android.")
        metric(p,"rssi","RSSI","Nivel semnal în dBm. −50 foarte bun, −67 bun, sub −75 slab orientativ. Nu poate determina exact distanța.")
        metric(p,"quality","Calitate","Interpretare orientativă a RSSI; congestia, interferența și rata de erori nu sunt măsurate.")
        metric(p,"freq","Frecvență","Frecvența primară în MHz a conexiunii Wi-Fi.")
        metric(p,"channel","Canal","Numărul canalului primar calculat din frecvență.")
        metric(p,"standard","Standard","Generația 802.11 raportată de Android (Wi-Fi 4/5/6/7).")
        metric(p,"tx","Viteză link TX","Rata fizică negociată de emisie în Mbps; nu este debitul internet.")
        metric(p,"rx","Viteză link RX","Rata fizică negociată de recepție în Mbps; nu este debitul internet.")
        metric(p,"security","Securitate","Tipul autentificării raportat de Android. Nu certifică absența atacurilor.")
        trend(p,"rssi","RSSI · ultimele 3 minute",-100.0,-20.0,"dBm")
        ui.put(page,ui.button("Analiză canale / hotspot-uri",wifiAnalyzer))
        ui.put(page,ui.button("Scanare dispozitive Bluetooth LE",bleAnalyzer))
    }
    private fun updateWifi(){
        val w=a.applicationContext.getSystemService(WifiManager::class.java)?:return
        val i=runCatching{w.connectionInfo}.getOrNull()?:return
        if(!w.isWifiEnabled||i.frequency<=0||i.rssi<=-127){listOf("ssid","bssid","rssi","quality","freq","channel","standard","tx","rx","security").forEach{set(it,"Indisponibil")};sample("rssi",null);return}
        set("ssid",i.ssid?.takeUnless{it==WifiManager.UNKNOWN_SSID}?.trim('"')?:"Ascuns / fără permisiune")
        set("bssid",i.bssid?.takeUnless{it=="02:00:00:00:00:00"}?:"Ascuns / fără permisiune")
        val r=i.rssi.takeIf{it in -126..0};set("rssi",r?.let{"$it dBm"}?:"Indisponibil");set("quality",r?.let{DiagnosticMath.rssiQuality(it)}?:"Indisponibil");sample("rssi",r?.toDouble())
        set("freq",i.frequency.takeIf{it>0}?.let{"$it MHz"}?:"Indisponibil");set("channel",RfPanel.channel(i.frequency).takeIf{it>0}?.toString()?:"Indisponibil")
        if(Build.VERSION.SDK_INT>=30)set("standard",when(i.wifiStandard){1->"Legacy";4->"Wi-Fi 4 (802.11n)";5->"Wi-Fi 5 (802.11ac)";6->"Wi-Fi 6 / 6E (802.11ax)";7->"802.11ad";8->"Wi-Fi 7 (802.11be)";else->"Indisponibil"})
        set("tx",(if(Build.VERSION.SDK_INT>=29)i.txLinkSpeedMbps else i.linkSpeed).takeIf{it>0}?.let{"$it Mbps"}?:"Indisponibil")
        if(Build.VERSION.SDK_INT>=29)set("rx",i.rxLinkSpeedMbps.takeIf{it>0}?.let{"$it Mbps"}?:"Indisponibil")
        if(Build.VERSION.SDK_INT>=31)set("security",when(i.currentSecurityType){
            android.net.wifi.WifiInfo.SECURITY_TYPE_OPEN->"Deschis"
            android.net.wifi.WifiInfo.SECURITY_TYPE_WEP->"WEP"
            android.net.wifi.WifiInfo.SECURITY_TYPE_PSK->"WPA/WPA2 Personal"
            android.net.wifi.WifiInfo.SECURITY_TYPE_EAP->"WPA/WPA2 Enterprise"
            android.net.wifi.WifiInfo.SECURITY_TYPE_SAE->"WPA3 SAE"
            android.net.wifi.WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE_192_BIT->"WPA3 Enterprise 192-bit"
            android.net.wifi.WifiInfo.SECURITY_TYPE_OWE->"OWE"
            android.net.wifi.WifiInfo.SECURITY_TYPE_WAPI_PSK->"WAPI PSK"
            android.net.wifi.WifiInfo.SECURITY_TYPE_WAPI_CERT->"WAPI CERT"
            android.net.wifi.WifiInfo.SECURITY_TYPE_EAP_WPA3_ENTERPRISE->"WPA3 Enterprise"
            else->"Indisponibil / alt tip (${i.currentSecurityType})"})

    }

    private val locListener=object:LocationListener{
        override fun onLocationChanged(l:Location){fix=l;if(active&&tab==2)updateGps()}
        override fun onProviderEnabled(provider:String){}
        override fun onProviderDisabled(provider:String){fix=null}
        override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
    }
    private val guard=GnssGuard();private var guardText:TextView?=null
    @Volatile private var agc:Double?=null
    @Suppress("DEPRECATION")
    private val measures=object:GnssMeasurementsEvent.Callback(){override fun onGnssMeasurementsReceived(e:GnssMeasurementsEvent){
        val l=if(Build.VERSION.SDK_INT>=33)e.gnssAutomaticGainControls.map{it.levelDb} else e.measurements.filter{it.hasAutomaticGainControlLevelDb()}.map{it.automaticGainControlLevelDb}
        agc=l.takeIf{it.isNotEmpty()}?.average()}}
    private fun showGuard(){guardText?.text=guard.text();guardText?.setTextColor(if(guard.state==GnssGuard.State.DROP||guard.state==GnssGuard.State.SUSPECT)AppTheme.palette.warn else ui.fg)}
    private val gnssCallback=object:GnssStatus.Callback(){override fun onSatelliteStatusChanged(s:GnssStatus){gnss=s
        val before=guard.state;val now=guard.add(SystemClock.elapsedRealtime(),(0 until s.satelliteCount).map{s.getCn0DbHz(it).toDouble()},agc)
        if(now!=before&&(now==GnssGuard.State.DROP||now==GnssGuard.State.SUSPECT))AppLog.note("GPS",if(now==GnssGuard.State.SUSPECT)"Indiciu de bruiaj: semnal -${guard.drop.toInt()} dB, câștig -${guard.agcDrop?.toInt()} dB" else "Semnal scăzut brusc cu ${guard.drop.toInt()} dB")
        showGuard()}}
    private fun gpsPage(){
        val p=ui.card(page,"Poziție și sateliți GNSS")
        ui.put(p,ui.button("Pornește GPS"){if(request(7510,Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION))startGnss()})
        msg(p,"Datele rămân pe telefon până când alegi să copiezi sau să partajezi raportul.")
        ui.put(p,ui.text("Indiciu de bruiaj GPS",16f,true),4);guardText=ui.text("Pornește GPS pentru a urmări semnalul.",14f).apply{tag="gnss:guard"};ui.put(p,guardText!!,4)
        msg(p,"Urmărește semnalul numai cât este deschisă pagina. O scădere bruscă poate veni și de la un acoperiș, un tunel sau mâna pusă peste antenă.")
        metric(p,"agc","Câștig receptor (AGC)","Cât amplifică receptorul GNSS, în dB. O scădere bruscă odată cu scăderea semnalului sugerează o interferență puternică. Unele telefoane nu raportează valoarea.")
        metric(p,"gps","Stare","Receptorul GNSS trebuie activat și poate necesita vedere spre cer.")
        metric(p,"lat","Latitudine","Coordonată geografică WGS84 în grade, nord pozitiv.")
        metric(p,"lon","Longitudine","Coordonată geografică WGS84 în grade, est pozitiv.")
        metric(p,"alt","Altitudine elipsoid","Înălțime raportată față de elipsoidul WGS84, nu neapărat nivelul mării.")
        metric(p,"msl","Altitudine MSL","Altitudine față de nivel mediu al mării, dacă sistemul o furnizează (API 34+).")
        metric(p,"accuracy","Precizie orizontală","Rază de incertitudine estimată de Android (aprox. 68% încredere), nu eroare garantată.")
        metric(p,"vertical","Precizie verticală","Incertitudine verticală estimată (aprox. 68% încredere).")
        metric(p,"speed","Viteză","Viteză raportată de receptor, convertită din m/s în km/h.")
        metric(p,"bearing","Direcție deplasare","Direcția vitezei față de nord real; nu orientarea telefonului.")
        metric(p,"fixAge","Vechime fix","Secunde de la ultima poziție GNSS.")
        metric(p,"sat","Sateliți folosiți/văzuți","Număr folosiți la calculul fixului și număr raportați de GNSS.")
        metric(p,"cn0","C/N₀ mediu","Raport purtătoare/densitate zgomot în dB-Hz; orientativ peste 35 este favorabil, depinde de constelație.")
        metric(p,"constellation","Constelații","Număr de sateliți raportați pentru GPS, Galileo, GLONASS, BeiDou și alte sisteme.")
        trend(p,"cn0","C/N₀ mediu",0.0,60.0,"dB-Hz")
    }
    private fun startGnss(){
        if(!fine()||!active||tab!=2)return
        runCatching{location?.removeUpdates(locListener);location?.unregisterGnssStatusCallback(gnssCallback)
            if(location?.isProviderEnabled(LocationManager.GPS_PROVIDER)!=true){set("gps","GPS dezactivat");return}
            guard.reset();agc=null;showGuard();runCatching{location?.unregisterGnssMeasurementsCallback(measures);location?.registerGnssMeasurementsCallback(measures,main)}
            location?.requestLocationUpdates(LocationManager.GPS_PROVIDER,1000,0f,locListener,Looper.getMainLooper());location?.registerGnssStatusCallback(gnssCallback,main);locationEnabled=true;set("gps","Aștept fix")
        }.onFailure{set("gps","Indisponibil: ${it.javaClass.simpleName}")}
    }
    private fun updateGps(){
        if(!locationEnabled)return
        val l=fix
        if(l!=null){set("gps","Fix disponibil");set("lat",fmt(l.latitude,"°",6));set("lon",fmt(l.longitude,"°",6));set("alt",fmt(l.altitude.takeIf{l.hasAltitude()},"m"))
            if(Build.VERSION.SDK_INT>=34)set("msl",fmt(if(l.hasMslAltitude())l.mslAltitudeMeters else null,"m"))
            set("accuracy",fmt(l.accuracy.toDouble().takeIf{l.hasAccuracy()},"m"));set("vertical",fmt(l.verticalAccuracyMeters.toDouble().takeIf{l.hasVerticalAccuracy()},"m"))
            set("speed",fmt(l.speed.toDouble().takeIf{l.hasSpeed()}?.times(3.6),"km/h"));set("bearing",fmt(l.bearing.toDouble().takeIf{l.hasBearing()},"°"));set("fixAge",fmt((SystemClock.elapsedRealtimeNanos()-l.elapsedRealtimeNanos)/1e9,"s"))
        }
        gnss?.let{s->val n=s.satelliteCount;val sats=(0 until n).toList();set("sat","${sats.count{s.usedInFix(it)}} / $n")
            val cn=sats.map{s.getCn0DbHz(it).toDouble()}.filter{it>0}.average().takeIf{it.isFinite()};set("cn0",fmt(cn,"dB-Hz"));sample("cn0",cn)
            set("agc",fmt(agc,"dB"))
            val counts=sats.groupingBy{when(s.getConstellationType(it)){1->"GPS";2->"SBAS";3->"GLONASS";4->"QZSS";5->"BeiDou";6->"Galileo";7->"NavIC";else->"Altele"}}.eachCount()
            set("constellation",counts.entries.joinToString(" · "){"${it.key}: ${it.value}"}.ifBlank{"Indisponibil"})
        }
    }

    private data class SensorDef(val type:Int,val key:String,val name:String,val unit:String,val help:String,val vector:Boolean=false)
    private val defs=listOf(
        SensorDef(Sensor.TYPE_MAGNETIC_FIELD,"mag","Câmp magnetic","µT","Magnitudinea vectorului magnetic măsurat pe trei axe. Câmpul terestru are tipic ordinul zecilor de µT; magneții, metalele și electronica pot distorsiona. Nu este detector de radiații RF.",true),
        SensorDef(Sensor.TYPE_ACCELEROMETER,"acc","Accelerație","m/s²","Accelerația totală, incluzând gravitația; în repaus magnitudinea este aproximativ 9,81 m/s².",true),
        SensorDef(Sensor.TYPE_GYROSCOPE,"gyro","Giroscop","rad/s","Viteza unghiulară pe axele telefonului.",true),
        SensorDef(Sensor.TYPE_LIGHT,"light","Iluminare","lx","Iluminare incidentă la senzor în lux. Poziția și geometria influențează citirea."),
        SensorDef(Sensor.TYPE_PROXIMITY,"prox","Proximitate","cm","Distanță sau stare apropiat/depărtat; multe telefoane au doar două valori."),
        SensorDef(Sensor.TYPE_PRESSURE,"pressure","Presiune atmosferică","hPa","Presiunea locală la altitudinea telefonului, nu presiunea redusă la nivelul mării."),
        SensorDef(Sensor.TYPE_AMBIENT_TEMPERATURE,"temp","Temperatură aer","°C","Temperatura ambientală de la senzor dedicat; nu temperatura bateriei sau procesorului."),
        SensorDef(Sensor.TYPE_RELATIVE_HUMIDITY,"rh","Umiditate relativă","%","Raportul dintre presiunea vaporilor de apă și cea la saturație, la temperatura curentă."),
        SensorDef(Sensor.TYPE_LINEAR_ACCELERATION,"linear","Accelerație liniară","m/s²","Accelerația estimată fără gravitație.",true),
        SensorDef(Sensor.TYPE_GRAVITY,"gravity","Gravitație","m/s²","Vectorul gravitației estimat de sistem.",true))
    private val sensorListener=object:SensorEventListener{
        override fun onSensorChanged(e:SensorEvent){sensorValues[e.sensor.type]=e.values.copyOf()}
        override fun onAccuracyChanged(s:Sensor?,accuracy:Int){}
    }
    private fun startSensors(env:Boolean){
        runCatching{sensors?.unregisterListener(sensorListener)}
        defs.filter{!env||it.type in listOf(Sensor.TYPE_PRESSURE,Sensor.TYPE_AMBIENT_TEMPERATURE,Sensor.TYPE_RELATIVE_HUMIDITY)}.forEach{d->
            sensors?.getDefaultSensor(d.type)?.let{s->runCatching{sensors?.registerListener(sensorListener,s,SensorManager.SENSOR_DELAY_UI)}}
        }
    }
    private fun sensorPage(){
        val p=ui.card(page,"Senzori în timp real")
        msg(p,"Alege un senzor pentru grafic. Atinge rândul pentru unități și explicație.")
        val picker=Spinner(a)
        picker.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,defs.map{it.name})
        picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){val d=defs[position];chooseTrend(d.key,d.name,null,null,d.unit)}
        }
        ui.put(p,picker);trend(p,"mag","Câmp magnetic",null,null,"µT")
        for(d in defs)metric(p,d.key,d.name,d.help,if(sensors?.getDefaultSensor(d.type)==null)"Senzor absent" else "Aștept citire")
        metric(p,"axes","Magnetic X/Y/Z","Componentele câmpului pe axele dispozitivului în µT; nu direcții geografice.")
        val list=ui.card(page,"Inventar senzori Android")
        val all=sensors?.getSensorList(Sensor.TYPE_ALL).orEmpty().distinctBy{it.name+"|"+it.vendor}
        all.forEachIndexed{i,s->
            metric(list,"sensor.$i",s.name,"Senzor Android • tip ${s.stringType}. Domeniu maxim ${s.maximumRange}; rezoluție ${s.resolution}; consum declarat ${s.power} mA. Unitățile depind de tip.",s.vendor)
        }
    }
    private fun updateSensors(){
        defs.forEach{d->val values=sensorValues[d.type];val has=sensors?.getDefaultSensor(d.type)!=null
            val v=values?.let{if(d.vector&&it.size>=3)DiagnosticMath.magnitude(it[0].toDouble(),it[1].toDouble(),it[2].toDouble()) else it.firstOrNull()?.toDouble()}
            set(d.key,if(has)fmt(v,d.unit,2) else "Senzor absent");sample(d.key,v)
        }
        set("axes",sensorValues[Sensor.TYPE_MAGNETIC_FIELD]?.takeIf{it.size>=3}?.take(3)?.joinToString(" / "){fmt(it.toDouble(),digits=1)}?.plus(" µT")?:"Indisponibil")
    }
    private fun batteryPage(){
        val p=ui.card(page,"Baterie și încărcare")
        metric(p,"battery","Nivel","Procentul de energie rămasă raportat de sistem; nu starea de uzură.")
        metric(p,"status","Stare","Încărcare, descărcare, plină sau neîncărcată conform Android.")
        metric(p,"plug","Sursă","Tipul alimentării raportat: USB, AC, wireless sau dock.")
        metric(p,"current","Curent instantaneu","Curent net la baterie, mA. Pozitiv = încărcare, negativ = descărcare, conform Android. Nu este curentul la USB.")
        metric(p,"avgCurrent","Curent mediu","Curent mediu net raportat de circuitul de monitorizare, cu fereastră dependentă de hardware.")
        metric(p,"voltage","Tensiune","Tensiunea la bornele bateriei în V; diferă de tensiunea USB.")
        metric(p,"power","Putere netă estimată","Tensiune baterie × curent net, în W. Nu măsoară consumul total al telefonului sau puterea la încărcător.")
        metric(p,"charge","Sarcină rămasă","Contor sarcină de la Android, convertit din µAh în mAh; nu capacitatea nominală.")
        metric(p,"energy","Energie rămasă","Contor energetic Android în nWh convertit în Wh; multe dispozitive nu raportează.")
        metric(p,"batteryTemp","Temperatură baterie","Temperatura raportată de baterie, nu a camerei.")
        metric(p,"health","Sănătate raportată","Stare de siguranță/eroare, nu procentul capacității rămase.")
        metric(p,"chemistry","Tehnologie","Chimia bateriei raportată de sistem.")
        metric(p,"cycles","Cicluri","Număr de cicluri raportat de Android 14+ dacă hardware îl oferă.")
        val row=LinearLayout(a);listOf("Curent","Putere","Temperatură").forEachIndexed{i,n->row.addView(ui.button(n){when(i){0->chooseTrend("current","Curent baterie",null,null,"mA");1->chooseTrend("power","Putere baterie",null,null,"W");else->chooseTrend("batteryTemp","Temperatură baterie",null,null,"°C")}},LinearLayout.LayoutParams(0,-2,1f))};ui.put(p,row)
        trend(p,"current","Curent net",null,null,"mA")
    }
    private fun updateBattery(){
        val bm=a.getSystemService(BatteryManager::class.java)?:return
        val b=a.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))?:return
        fun prop(id:Int)=bm.getIntProperty(id).takeUnless{it==Int.MIN_VALUE}?.toDouble()
        val level=b.getIntExtra(BatteryManager.EXTRA_LEVEL,-1);val scale=b.getIntExtra(BatteryManager.EXTRA_SCALE,-1)
        val current=prop(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)?.div(1000)
        val avg=prop(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)?.div(1000)
        val volts=b.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1).takeIf{it>0}?.div(1000.0)
        val power=if(current!=null&&volts!=null)current*volts/1000 else null
        val temp=b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,Int.MIN_VALUE).takeUnless{it==Int.MIN_VALUE}?.div(10.0)
        set("battery",fmt(if(level>=0&&scale>0)100.0*level/scale else null,"%",0))
        set("status",when(b.getIntExtra(BatteryManager.EXTRA_STATUS,-1)){2->"Încarcă";3->"Descarcă";4->"Nu încarcă";5->"Plină";else->"Indisponibil"})
        set("plug",when(b.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1)){0->"Neconectat";1->"AC";2->"USB";4->"Wireless";8->"Dock";else->"Indisponibil"})
        set("current",fmt(current,"mA",0));set("avgCurrent",fmt(avg,"mA",0));set("voltage",fmt(volts,"V",3));set("power",fmt(power,"W",2))
        set("charge",fmt(prop(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)?.takeIf{it>=0}?.div(1000),"mAh",0))
        set("energy",fmt(bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER).takeIf{it>=0}?.div(1e9),"Wh",3))
        set("batteryTemp",fmt(temp,"°C"));set("health",when(b.getIntExtra(BatteryManager.EXTRA_HEALTH,-1)){2->"Bună";3->"Supraîncălzire";4->"Defectă";5->"Supratensiune";6->"Eroare nespecificată";7->"Rece";else->"Indisponibil"});set("chemistry",b.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY)?:"Indisponibil")
        if(Build.VERSION.SDK_INT>=34)set("cycles",b.getIntExtra(BatteryManager.EXTRA_CYCLE_COUNT,-1).takeIf{it>=0}?.toString()?:"Indisponibil")
        sample("current",current);sample("power",power);sample("batteryTemp",temp)
    }
    private fun devicePage(){
        val p=ui.card(page,"Identitate și resurse")
        metric(p,"model","Producător / model","Identificator hardware public, fără IMEI sau număr de serie.",Build.MANUFACTURER+" "+Build.MODEL)
        metric(p,"hardware","Hardware","Platforma raportată de sistem.",Build.HARDWARE)
        metric(p,"soc","SoC","Modelul SoC raportat de Android 12+, dacă este disponibil.",if(Build.VERSION.SDK_INT>=31)Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL else "Indisponibil")
        metric(p,"arch","ABI","Arhitecturile binare suportate de sistem.",Build.SUPPORTED_ABIS.joinToString())
        metric(p,"cores","Procesoare logice","Număr accesibil JVM; poate varia conform restricțiilor sistemului.",Runtime.getRuntime().availableProcessors().toString())
        metric(p,"android","Android","Versiunea sistemului și nivelul API.",Build.VERSION.RELEASE+" / API "+Build.VERSION.SDK_INT)
        metric(p,"patch","Patch securitate","Data patch-ului de securitate raportată de producător.",Build.VERSION.SECURITY_PATCH)
        metric(p,"ram","RAM totală","Memoria RAM utilizabilă de sistem, poate fi mai mică decât cea instalată.")
        metric(p,"ramFree","RAM disponibilă","RAM disponibilă estimativ, inclusiv unele cache-uri recuperabile.")
        metric(p,"disk","Stocare totală","Capacitatea partiției de date interne, nu capacitatea comercială brută.")
        metric(p,"diskFree","Stocare disponibilă","Spațiu disponibil aplicațiilor pe partiția de date.")
        metric(p,"screen","Rezoluție fereastră","Dimensiunile afișajului accesibil aplicației în pixeli; pot varia în DeX.")
        metric(p,"dp","Dimensiune logică","Dimensiuni în dp, unitate Android independentă de densitate.")
        metric(p,"density","Densitate logică","DPI configurat de Android, nu neapărat densitatea fizică a panoului.")
        metric(p,"refresh","Refresh ecran","Rata de reîmprospătare raportată pentru afișajul curent.")
        metric(p,"uptime","Timp pornit","Timp de la boot inclusiv perioade de repaus.")
        updateDevice()
    }
    private fun updateDevice(){
        val mem=ActivityManager.MemoryInfo();a.getSystemService(ActivityManager::class.java)?.getMemoryInfo(mem)
        fun gb(v:Long)=fmt(v/1073741824.0,"GiB",2)
        set("ram",gb(mem.totalMem));set("ramFree",gb(mem.availMem));val fs=StatFs(Environment.getDataDirectory().path);set("disk",gb(fs.totalBytes));set("diskFree",gb(fs.availableBytes))
        val dm=a.resources.displayMetrics;set("screen","${dm.widthPixels} × ${dm.heightPixels} px");set("dp","${a.resources.configuration.screenWidthDp} × ${a.resources.configuration.screenHeightDp} dp");set("density","${dm.densityDpi} dpi")
        set("refresh",fmt(a.windowManager.defaultDisplay.refreshRate.toDouble(),"Hz"));set("uptime",fmt(SystemClock.elapsedRealtime()/3600000.0,"h"))
    }
    private fun humidityPage(){
        val p=ui.card(page,"Calculator psihrometric")
        msg(p,"Introdu valori măsurate. Formula Magnus (apă lichidă) este aproximativă, în intervalul −45…60 °C.")
        val labels=listOf("Temperatură aer (°C)","Umiditate relativă (%)","Presiune locală (hPa)")
        val fields=labels.mapIndexed{i,label->ui.put(p,ui.text(label,14f,true),2);EditText(a).apply{hint=label;inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or android.text.InputType.TYPE_NUMBER_FLAG_SIGNED;setSingleLine(true);if(i==2)setText("1013.25");ui.put(p,this)}}
        autoFields=fields
        val has= listOf(Sensor.TYPE_AMBIENT_TEMPERATURE,Sensor.TYPE_RELATIVE_HUMIDITY,Sensor.TYPE_PRESSURE).all{sensors?.getDefaultSensor(it)!=null}
        val auto=Switch(a).apply{text="Preia automat de la senzori";isEnabled=has;setOnCheckedChangeListener{_,checked->environmentAuto=checked
            fields.forEach{it.isEnabled=!checked}
            if(checked){fields.forEach{it.setText("")};startSensors(true)}else runCatching{sensors?.unregisterListener(sensorListener)}
        }};ui.put(p,auto)
        if(!has)msg(p,"Unul sau mai mulți senzori lipsesc; introdu manual date de la stația meteo. 1013,25 hPa este doar o valoare de referință modificabilă.")
        ui.put(p,ui.button("Calculează"){calculateHumidity()})
        metric(p,"input","Parametri folosiți","Temperatură, RH și presiune introduse sau citite de la senzori; nu măsurători dacă sunt introduse manual.")
        metric(p,"dew","Punct de rouă","Temperatura la care aerul atinge saturația la aceeași cantitate de vapori. Pentru RH=0 nu există valoare finită.")
        metric(p,"abs","Umiditate absolută","Masă de vapori de apă per volum de aer (g/m³).")
        metric(p,"saturation","Presiune saturație","Presiunea de vapori la saturație, estimată la temperatura dată, în Pa.")
        metric(p,"vapour","Presiune parțială vapori","Presiunea efectivă a vaporilor de apă, RH × presiunea de saturație.")
        metric(p,"ratio","Raport amestec","Grame vapori pe kilogram aer uscat, calculat folosind presiunea atmosferică.")
        fields.forEach{it.addTextChangedListener(object:android.text.TextWatcher{override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){if(!environmentAuto)calculateHumidity()};override fun afterTextChanged(s:android.text.Editable?){}})}
    }
    private fun updateHumidityAuto(){
        if(!environmentAuto)return
        val types=listOf(Sensor.TYPE_AMBIENT_TEMPERATURE,Sensor.TYPE_RELATIVE_HUMIDITY,Sensor.TYPE_PRESSURE)
        if(types.any{sensorValues[it]?.firstOrNull()==null})return
        autoFields.forEachIndexed{i,f->f.setText(String.format(Locale.US,"%.2f",sensorValues[types[i]]!!.first()))};calculateHumidity()
    }
    private fun calculateHumidity(){
        val vals=autoFields.map{it.text.toString().trim().replace(',','.').toDoubleOrNull()}
        val r=if(vals.all{it!=null})DiagnosticMath.humidity(vals[0]!!,vals[1]!!,vals[2]!!) else null
        if(r==null){set("input","Date lipsă sau în afara intervalului");listOf("dew","abs","saturation","vapour","ratio").forEach{set(it,"Indisponibil")};return}
        set("input",fmt(vals[0],"°C")+" / "+fmt(vals[1],"%")+" / "+fmt(vals[2],"hPa"));set("dew",fmt(r.dewPoint,"°C"));set("abs",fmt(r.absolute,"g/m³",2));set("saturation",fmt(r.saturationPa,"Pa"));set("vapour",fmt(r.vapourPa,"Pa"));set("ratio",fmt(r.mixing,"g/kg",2))
    }
    private fun noisePage(){
        val p=ui.card(page,"Nivel audio relativ")
        msg(p,"Microfonul nu este sonometru calibrat. Valoarea dBFS este relativă la domeniul digital, nu dB SPL / dBA. Nu se salvează audio.")
        ui.put(p,ui.button("Pornește microfonul"){micWanted=true;if(request(7511,Manifest.permission.RECORD_AUDIO))startMic()})
        ui.put(p,ui.button("Oprește microfonul"){micWanted=false;stopMic();set("noise","Oprit")})
        metric(p,"noise","Nivel RMS","20 × log10(RMS / 32768) pentru PCM 16 biți, în dBFS. 0 reprezintă maximul digital; procesarea automată a microfonului poate modifica nivelul.")
        trend(p,"noise","Nivel relativ", -100.0,0.0,"dBFS")
    }
    private fun startMic(){
        if(!active||tab!=7||mic!=null||a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)return
        val rate=16000;val min=AudioRecord.getMinBufferSize(rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
        if(min<=0){set("noise","Microfon indisponibil");return}
        val rec=runCatching{AudioRecord(MediaRecorder.AudioSource.MIC,rate,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,maxOf(min,6400))}.getOrNull()
        if(rec==null||rec.state!=AudioRecord.STATE_INITIALIZED){rec?.release();set("noise","Microfon indisponibil");return}
        try{rec.startRecording()}catch(e:Exception){rec.release();set("noise","Microfon indisponibil");return}
        mic=rec;val gen=++micGeneration;micRms=null
        worker.execute{
            try{val buf=ShortArray(3200);while(mic===rec&&!Thread.currentThread().isInterrupted){
                val n=rec.read(buf,0,buf.size)
                if(n<=0)break
                var sq=0.0;for(i in 0 until n){val v=buf[i].toDouble();sq+=v*v}
                if(mic===rec)micRms=DiagnosticMath.dbfs(sq,n)
            }}catch(_:Exception){}finally{
                runCatching{rec.stop()};runCatching{rec.release()};main.post{if(gen==micGeneration){mic=null;micRms=null;if(tab==7&&active)set("noise","Microfon oprit")}}
            }
        }
        set("noise","Pornit…")
    }
    private fun stopMic(){val old=mic;mic=null;micGeneration++;micRms=null;runCatching{old?.stop()}}
    private fun updateNoise(){if(mic==null)return;val v=micRms;set("noise",fmt(v,"dBFS"));sample("noise",v)}
    private fun networkPage(){
        val p=ui.card(page,"Stare rețea")
        metric(p,"connection","Transport","Tipul rețelei active pentru aplicație (Wi-Fi, mobil, Ethernet sau VPN).")
        metric(p,"validated","Internet validat","Rezultatul verificării conectivității Android. Nu garantează acces la toate serverele.")
        metric(p,"portal","Portal captiv","Android a detectat o posibilă pagină de autentificare; absența flagului nu dovedește siguranța.")
        metric(p,"ip","Adrese IP","Adresele locale și prefixele interfeței active; nu adresa IP publică.")
        metric(p,"gateway","Gateway","Rutele implicite raportate pentru interfața activă.")
        metric(p,"dns","DNS","Serverele DNS configurate. Nu dovedește că DNS-ul este legitim sau nemodificat.")
        metric(p,"privateDns","DNS privat","Android raportează dacă DNS privat este activ; dacă este disponibil și numele serverului.")
        metric(p,"mtu","MTU","Dimensiunea maximă a pachetului IP pe interfață, în octeți.")
        val t=ui.card(page,"Teste la cerere")
        msg(t,"Alege gazda ta sau un serviciu pentru care ai permisiune. Testele folosesc rețeaua activă. Nu verifică automat phishing, ARP spoofing sau MITM.")
        val input=EditText(a).apply{hint="Gazdă / IP (ex. routerul tău)";setSingleLine(true)};ui.put(t,input)
        ui.put(t,ui.button("ⓘ Ce înseamnă rezultatul?"){help("Teste de rețea","Rezolvarea DNS, ping ICMP, traseu sau timp HTTPS. Un timeout nu dovedește că o destinație este offline.",data["test"]?.text.toString())});labels["test"]="Rezultat test";data["test"]=ui.text("Aștept test",13f).apply{setTextIsSelectable(true);typeface=Typeface.MONOSPACE};ui.put(t,data["test"]!!)
        ui.put(t,ui.button("Ping · 4 pachete"){runNetwork("ping",input.text.toString())})
        ui.put(t,ui.button("Traceroute · maximum 15 hopuri"){runNetwork("trace",input.text.toString())})
        ui.put(t,ui.button("Rezolvare DNS"){runNetwork("dns",input.text.toString())})
        ui.put(t,ui.button("Timp HTTPS / răspuns server"){runNetwork("https",input.text.toString())})
        ui.put(t,ui.button("Oprește testul"){networkRun++;netProcess?.destroy();networkBusy=false;set("test","Oprit")})
    }
    private fun updateNetwork(){
        val cm=a.getSystemService(ConnectivityManager::class.java)?:return
        val n=cm.activeNetwork;val cp=cm.getNetworkCapabilities(n);val lp=cm.getLinkProperties(n)
        set("connection",listOf(NetworkCapabilities.TRANSPORT_WIFI to "Wi-Fi",NetworkCapabilities.TRANSPORT_CELLULAR to "Mobil",NetworkCapabilities.TRANSPORT_ETHERNET to "Ethernet",NetworkCapabilities.TRANSPORT_VPN to "VPN").filter{cp?.hasTransport(it.first)==true}.joinToString{it.second}.ifBlank{"Indisponibil"})
        set("validated",cp?.let{if(it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))"Da" else "Nu / necunoscut"}?:"Indisponibil");set("portal",cp?.let{if(it.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL))"Detectat" else "Nedetectat"}?:"Indisponibil")
        set("ip",lp?.linkAddresses?.joinToString("\n")?:"Indisponibil");set("gateway",lp?.routes?.filter{it.isDefaultRoute}?.mapNotNull{it.gateway?.hostAddress}?.joinToString("\n")?.ifBlank{"Indisponibil"}?:"Indisponibil")
        set("dns",lp?.dnsServers?.mapNotNull{it.hostAddress}?.joinToString("\n")?:"Indisponibil")
        if(Build.VERSION.SDK_INT>=28)set("privateDns",lp?.let{if(it.isPrivateDnsActive)"Activ "+(it.privateDnsServerName?:"") else "Neactiv / necunoscut"}?:"Indisponibil")
        set("mtu",lp?.mtu?.takeIf{it>0}?.toString()?:"Indisponibil")
    }
    private fun runNetwork(kind:String,raw:String){
        val host=raw.trim()
        if(host.isBlank()||host.length>253||!host.matches(Regex("[a-zA-Z0-9._:-]+"))||host.startsWith("-")||host.startsWith(".")){set("test","Introdu IP sau nume DNS, fără URL.");return}
        if(networkBusy){set("test","Un test rulează deja");return}
        val gen=generation;val run=++networkRun;networkBusy=true;set("test","Test în curs…")
        worker.execute{
            val result=runCatching{
                when(kind){
                    "dns"->{val start=SystemClock.elapsedRealtime();val addresses=InetAddress.getAllByName(host);"${SystemClock.elapsedRealtime()-start} ms\n"+addresses.joinToString("\n"){it.hostAddress.orEmpty()}}
                    "https"->{val start=SystemClock.elapsedRealtime();val c=URL("https://"+(if(host.contains(':'))"[$host]" else host)).openConnection() as javax.net.ssl.HttpsURLConnection
                        try{c.connectTimeout=5000;c.readTimeout=5000;c.instanceFollowRedirects=false;c.requestMethod="HEAD";val code=c.responseCode;"HTTP $code · ${SystemClock.elapsedRealtime()-start} ms\nTLS validat de Android; nu este test de debit."}finally{c.disconnect()}}
                    else->{
                        val ping="/system/bin/ping"
                        val trace="/system/bin/traceroute"
                        fun command(args:List<String>,millis:Long):String {
                            if(gen!=generation||run!=networkRun||!active)return "Oprit"
                            val p=ProcessBuilder(args).redirectErrorStream(true).start()
                            netProcess=p
                            try {
                                if(gen!=generation||run!=networkRun||!active){p.destroy();return "Oprit"}
                                val out=StringBuilder();val deadline=SystemClock.elapsedRealtime()+millis
                                p.inputStream.bufferedReader().use{r->while(SystemClock.elapsedRealtime()<deadline&&!Thread.currentThread().isInterrupted&&gen==generation&&run==networkRun){
                                    while(r.ready()){val line=r.readLine()?:break;if(out.length<8000)out.appendLine(line)}
                                    if(!p.isAlive)break;Thread.sleep(80)
                                }}
                                if(p.isAlive){p.destroy();out.appendLine("Limită de timp atinsă")}
                                return out.toString().ifBlank{"Niciun răspuns"}
                            }finally{p.destroy();if(netProcess===p)netProcess=null}
                        }
                        if(kind=="ping") {
                            if(!java.io.File(ping).canExecute()) "Utilitarul ping nu este furnizat de Android."
                            else command(listOf(ping,"-c","4","-W","2",host),15000)
                        } else if(java.io.File(trace).canExecute())command(listOf(trace,"-n","-m","15","-w","2",host),40000)
                        else if(java.io.File(ping).canExecute()) {
                            val target=InetAddress.getAllByName(host).firstOrNull{it is Inet4Address}?.hostAddress
                                ?:return@runCatching "Traceroute ICMP de rezervă necesită o adresă IPv4."
                            val out=StringBuilder("Traseu ICMP TTL · $target\n")
                            for(ttl in 1..15){
                                if(run!=networkRun||gen!=generation||!active)break
                                val response=command(listOf(ping,"-n","-c","1","-W","1","-t",ttl.toString(),target),2500)
                                if(response.contains("invalid option",true)||response.contains("Usage:",true)||response.contains("unknown option",true)||response.contains("invalid argument",true))return@runCatching "Acest Android nu oferă traceroute și ping nu acceptă TTL."
                                val lines=response.lineSequence().filter{it.contains("from ",true)&&!it.startsWith("PING",true)}.toList()
                                val detail=lines.firstOrNull()?.trim()?: "* (fără răspuns)"
                                out.appendLine("$ttl  $detail")
                                val partial=out.toString()
                                main.post{if(gen==generation&&run==networkRun&&active)set("test",partial)}
                                if(lines.any{it.contains("bytes from",true)&&it.contains("time=",true)})break
                            }
                            out.toString()
                        } else "Traceroute și ping indisponibile pe acest Android."
                    }
                }
            }.getOrElse{"Indisponibil: "+(it.message?:it.javaClass.simpleName)}
            main.post{if(gen==generation&&run==networkRun&&active){networkBusy=false;set("test",result)}}
        }
    }
}

/** Time-stamped samples, missing values break the line; no interpolation across unavailable samples. */
private class DiagnosticTrend(context:Context,private var lo:Double?,private var hi:Double?,private var unit:String):View(context){
    data class Point(val time:Long,val v:Double?)
    var points:List<Point> = emptyList();set(value){field=value;invalidate()}
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    fun bounds(low:Double?,high:Double?,u:String){lo=low;hi=high;unit=u;invalidate()}
    override fun onDraw(c:Canvas){
        val d=resources.displayMetrics.density;val left=52*d;val right=width-10*d;val top=16*d;val bottom=height-25*d
        if(right<=left||bottom<=top)return
        c.drawColor(AppTheme.palette.surface);val vs=points.mapNotNull{it.v}
        var low=lo?:vs.minOrNull()?:0.0;var high=hi?:vs.maxOrNull()?:1.0
        if(high-low<.0001){val pad=max(abs(high)*.1,1.0);low-=pad;high+=pad}
        p.textSize=10*d;p.strokeWidth=d;p.color=AppTheme.palette.muted
        c.drawText(unit,4*d,12*d,p)
        for(i in 0..4){val y=top+(bottom-top)*i/4;p.color=AppTheme.palette.stroke;c.drawLine(left,y,right,y,p);p.color=AppTheme.palette.muted
            val n=high-(high-low)*i/4;c.drawText(String.format(Locale.getDefault(),"%.1f",n),3*d,y+3*d,p)}
        val end=SystemClock.elapsedRealtime();val start=end-180000
        for(i in 0..3){val x=left+(right-left)*i/3;p.color=AppTheme.palette.stroke;c.drawLine(x,top,x,bottom,p);p.color=AppTheme.palette.muted;c.drawText("${180-i*60}s",x.coerceAtMost(right-20*d),height-6*d,p)}
        val path=Path();var open=false;p.color=AppTheme.palette.accent;p.strokeWidth=2*d
        for(pt in points){val v=pt.v
            if(v==null||pt.time<start){open=false;continue}
            val x=(left+(right-left)*(pt.time-start)/180000f).coerceIn(left,right);val y=(bottom-(bottom-top)*((v-low)/(high-low)).toFloat()).coerceIn(top,bottom)
            if(!open){path.moveTo(x,y);c.drawCircle(x,y,2*d,p);open=true}else path.lineTo(x,y)
        }
        p.style=Paint.Style.STROKE;c.drawPath(path,p);p.style=Paint.Style.FILL
        if(vs.isEmpty()){p.color=AppTheme.palette.muted;p.textSize=13*d;c.drawText("Aștept date reale",left+8*d,top+(bottom-top)/2,p)}
    }
}
