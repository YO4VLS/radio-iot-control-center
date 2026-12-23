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

class AprsPanel(private val a:Activity,private val root:LinearLayout,private val satellites:()->Unit={}){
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
    private lateinit var log:TextView;private lateinit var to:EditText;private lateinit var msgList:TextView;private lateinit var incomingList:TextView
    private lateinit var profile:Spinner;private lateinit var way:Spinner;private var setup:AprsSetupCard?=null;private var iss:AprsIssCard?=null;private var locator:StationLocator?=null
    private lateinit var identity:TextView;private lateinit var noCall:Button;private lateinit var cfgToggle:Button
    private val stateViews=mutableMapOf<String,TextView>()
    private var openSettings:(Boolean)->Unit={};private var openTab:(Int)->Unit={};private var saveConnection:()->Unit={}
    private val wide get()=DesktopLayout.wide(a.resources.configuration.screenWidthDp*100/AppTheme.scale)
    private var inlineMap:AprsMapView?=null
    private var filter=AprsFilter()
    private var selectedKey:String?=null
    /** Shared with the tracker service and kept between sessions. */
    private val book=AprsStore.book
    private val trails get()=book.trails
    private class StationList(val count:TextView,val list:LinearLayout,val chips:List<Button>)
    private val stationLists=mutableListOf<StationList>()
    private var refreshPending=false
    private lateinit var lat:EditText;private lateinit var lon:EditText;private lateinit var symbol:EditText;private lateinit var comment:EditText;private lateinit var interval:EditText
    private lateinit var route:Spinner
    private lateinit var trackerStatus:TextView
    private lateinit var tncLine:TextView
    /** Last TNC connected by the user. The key is excluded from backups because it holds a device or network address. */
    private var tnc:Tnc?=Tnc.parse(prefs.getString("tncAddress",null))
    private var trackerCursor=0L
    private var trackerResumeAt=System.currentTimeMillis()
    private var mapDialog:Dialog?=null
    private var mapView:AprsMapView?=null
    private var lastTrackerStatus=""
    private var setFilter:(String)->Unit={}
    private val trackerPoll=object:Runnable{
        override fun run(){if(!active)return;pollTracker();main.postDelayed(this,1500)}
    }
    private val stations get()=book.stations
    private val messages get()=book.outgoing
    private val receivedIds=linkedMapOf<String,Long>()
    private val gateSeen=linkedMapOf<String,Long>()
    private var serial=(System.currentTimeMillis()%90000).toInt();private var periodic=false
    private val ticker=object:Runnable{override fun run(){
        if(!active||!periodic)return
        runCatching{beacon(false)}.onFailure{append("Beacon periodic oprit: "+it.message);periodic=false}
        if(periodic)main.postDelayed(this,((interval.text.toString().toLongOrNull()?:5).coerceIn(2,60))*60000)
    }}
    fun close(){active=false;iss?.close();iss=null;setup=null;inlineMap?.close();inlineMap=null;stationLists.clear();mapDialog?.dismiss();mapDialog=null;pause();main.removeCallbacksAndMessages(null);usbReceiver?.let{runCatching{a.unregisterReceiver(it)}};usbReceiver=null;usbPending=null}
    fun pause(){locator?.stop();periodic=false;main.removeCallbacks(trackerPoll);main.removeCallbacks(ticker);stopScan();disconnectRf();disconnectIs();cancelGps();if(::tx.isInitialized)tx.isChecked=false;if(::retry.isInitialized)retry.isChecked=false;if(::igate.isInitialized)igate.isChecked=false;AprsStore.flush()}
    fun resume(){if(active){trackerResumeAt=System.currentTimeMillis();main.removeCallbacks(trackerPoll);main.post(trackerPoll)}}
    private fun cancelGps(){liveLocation?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};liveLocation=null;locationListener?.let{runCatching{a.getSystemService(LocationManager::class.java).removeUpdates(it)}};locationListener=null}
    private fun field(h:String,v:String="",secret:Boolean=false)=EditText(a).apply{hint=h;setText(v);setSingleLine(true);if(secret)inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD}
    private fun spinner(values:List<String>)=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,values)}
    private fun check(label:String)=CheckBox(a).apply{text=label;isChecked=false}
    private fun save(){prefs.edit().putString("call",call.text.toString()).putString("path",path.text.toString()).putString("symbol",symbol.text.toString()).putString("comment",comment.text.toString()).putString("interval",interval.text.toString()).apply()}
    private fun own():String=AprsProtocol.normalize(call.text.toString()).also{require(AprsProtocol.validCall(it)&&it.any(Char::isDigit)&&it.any(Char::isLetter)){"Introdu indicativul tău autorizat"}}
    private fun remember(t:Tnc){tnc=t;prefs.edit().putString("tncAddress",t.store()).apply();showTnc()}
    private fun showTnc(){if(::tncLine.isInitialized)tncLine.text=tnc?.let{"TNC: ${it.name} • ${it.kind.label}"}?:"Niciun TNC ales. Conectează-l o dată din Setări și conexiuni → TNC RF."}
    /** A TNC accepts one connection; while the tracker owns it, the screen must not open another. */
    private fun rfBusy():Boolean{val busy=AprsTrackerState.rf&&(AprsTrackerState.active||AprsTrackerState.starting);if(busy)status.text="TNC-ul este folosit de tracker. Oprește trackerul pentru o conexiune separată.";return busy}
    private fun rfPath()=AprsPath.parse(path.text.toString()).also{require(it.size<=8&&it.all{p->AprsProtocol.validCall(p)}){"Path RF invalid"}}
    fun render(){
        AprsStore.open(a)
        val top=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
        val names=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
        names.addView(ui.text("APRS",26f,true));identity=ui.text("",13f);names.addView(identity)
        top.addView(names,LinearLayout.LayoutParams(0,-2,1f))
        val page=ui.col();val settings=ui.col().apply{visibility=View.GONE}
        ui.put(settings,CheckBox(a).apply{tag="aprs:all";text="Arată toate setările, inclusiv cele pentru celălalt mod";setTextColor(ui.fg);isChecked=prefs.getBoolean("allSettings",false);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("allSettings",v).apply();showUse()}},8)
        cfgToggle=ui.button("⚙ Setări și conexiuni"){openSettings(settings.visibility!=View.VISIBLE)}.apply{tag="aprs:settings"}
        top.addView(cfgToggle,LinearLayout.LayoutParams(-2,-2));ui.put(root,top,8)
        openSettings={v->
            settings.visibility=if(v)View.VISIBLE else View.GONE;page.visibility=if(v)View.GONE else View.VISIBLE
            cfgToggle.text=if(v)"Înapoi la hartă" else "⚙ Setări și conexiuni"
            if(!v){save();saveConnection();showIdentity();updateMap()}
        }
        val guide=AprsSetupCard(a,ui,{pick->chooseSymbol(pick)},{ok,fail->authorizeLocation{
            locator?.stop();locator=StationLocator(a,{l,_->if(active)ok(l.latitude,l.longitude)},{why->if(active)fail(why)}).also{it.start()}}},{locator?.stop();showIdentity()},::finishSetup);setup=guide
        ui.put(root,guide.view,0)
        useCard(root)
        ui.put(root,page,0);ui.put(root,settings,0)
        (page as? ResponsiveColumn)?.apply{lead=1.75f;maxColumns=2}

        // Map first: status, positions and tracker control are the daily functions.
        val mapCard=ui.card(page,"Hartă")
        val states=listOf("Internet","RF","GPS","Emisie RF").map{n->
            val box=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(ui.dp(4),0,ui.dp(8),0)}
            box.addView(ui.text(n,11f));val v=ui.text("—",13f,true).apply{maxLines=2};box.addView(v);stateViews[n]=v;box
        }
        ui.rows(mapCard,states,if(wide)4 else 2,6)
        noCall=ui.button("Configurează APRS pas cu pas"){startSetup()}.apply{tag="aprs:setup"};ui.put(mapCard,noCall,6)
        val inline=mapSurface(prefs.getBoolean("mapOnline",false),false);inlineMap=inline.second
        val screenDp=a.resources.configuration.screenHeightDp*100/AppTheme.scale
        mapCard.addView(inline.first,LinearLayout.LayoutParams(-1,ui.dp(if(wide)(screenDp-330).coerceIn(300,1000) else (screenDp-420).coerceIn(260,480))).apply{bottomMargin=ui.dp(8)})
        ui.put(mapCard,ui.button("Hartă APRS pe tot ecranul • OpenStreetMap"){showMap()}.apply{tag="aprs:map"},4)

        val operating=ui.card(page,"Tracker")
        profile=spinner(listOf("România • mobil RF","România • fix RF","Europa / Internet","ISS VHF • 145.825 MHz","ISS UHF • 437.825 MHz"))
        val actions=ui.col();ui.put(operating,actions,0)
        ui.labeled(operating,"Profil: unde și cum ești auzit",profile,"Profilul completează singur calea pachetelor și cât de des se trimite poziția.\n\n• Mobil: cale lungă, la 5 minute, pentru mașină sau mers.\n• Fix: cale scurtă, la 15 minute, pentru acasă.\n• Internet: fără radio.\n• ISS: calea ARISS; frecvența o pui tu în stație.\n\nAplicarea nu pornește nicio emisie.")
        ui.put(operating,ui.button("Aplică profilul"){
            applyProfile(profile.selectedItemPosition)
        })
        profile.setSelection(prefs.getInt("profile",0).coerceIn(0,4))
        val cfg=ui.card(settings,"Stația proprie")
        ui.put(cfg,ui.button("Reia configurarea pas cu pas"){openSettings(false);startSetup()}.apply{tag="aprs:setup:again"})
        call=field("Indicativ-SSID",prefs.getString("call","")?:"")
        path=field("Path RF (ex. WIDE1-1,WIDE2-1)",prefs.getString("path","WIDE1-1,WIDE2-1")?:"")
        ui.labeled(cfg,"Indicativul meu, cu SSID",call,"Indicativul tău și un număr care deosebește stațiile tale, de exemplu -9 pentru mașină, -7 pentru stația de mână, -5 pentru telefon. Sunt convenții.");ui.labeled(cfg,"Calea pachetelor prin radio",path,"Spune câte repetoare APRS pot retransmite pachetul. WIDE1-1,WIDE2-1 pentru mobil; WIDE1-1 pentru stație fixă; ARISS pentru ISS. O cale mai lungă aglomerează frecvența. La internet nu contează.")
        val internet=ui.card(settings,"Internet (APRS-IS)").also{internetCard=it}
        isStatus=ui.text("Internet deconectat");ui.put(internet,isStatus)
        val ih=field("Server",prefs.getString("isHost","euro.aprs2.net")?:"euro.aprs2.net");val ip=field("Port",prefs.getString("isPort","14580")?:"14580");val pass=field("Passcode propriu (-1 RX)","-1",true);val filter=field("Filtru server",prefs.getString("isFilter","r/44.45/28.55/100")?:"r/44.45/28.55/100")
        ui.labeled(internet,"Server",ih,"Calculatorul prin care primești stațiile. euro.aprs2.net alege automat un server din Europa.");ui.labeled(internet,"Port",ip,"14580 este portul obișnuit, cu filtru. Schimbă-l numai dacă serverul cere altul.")
        ui.labeled(internet,"Passcode (-1 = doar primesc)",pass,"Un număr legat de indicativul tău, cerut de rețeaua APRS ca să poți trimite prin internet. Cu -1 vezi stațiile, dar nu trimiți nimic. Nu se salvează; îl scrii la fiecare sesiune.")
        ui.labeled(internet,"Ce zonă primesc (filtru)",filter,"r/45.0/25.0/100 înseamnă stațiile aflate la cel mult 100 km de punctul 45.0 N, 25.0 E. O zonă mare aduce mult trafic.")
        fun saveInternet(){prefs.edit().putString("isHost",ih.text.toString()).putString("isPort",ip.text.toString()).putString("isFilter",filter.text.toString()).apply()}
        saveConnection=::saveInternet;setFilter={filter.setText(it)}
        trackerStatus=ui.text("Tracker în fundal: oprit",14f,true);ui.put(actions,trackerStatus)
        way=spinner(listOf("Internet (APRS-IS)","Radio (TNC KISS)")).apply{tag="aprs:tracker:way";setSelection(prefs.getInt("trackerWay",0).coerceIn(0,1))}
        ui.labeled(actions,"Trackerul folosește",way,"Trackerul merge și cu ecranul stins. Prin internet ajunge pe hartă fără stație radio. Prin radio folosește stația sau TNC-ul conectat și este auzit de stațiile din jur.")
        tncLine=ui.text("",13f).apply{tag="aprs:tracker:tnc"};ui.put(actions,tncLine)
        val publish=check("");ui.put(actions,publish)
        val smart=check("Trimite inteligent: mai des la viteză și în viraje, mai rar când stai (SmartBeaconing)");ui.put(actions,smart)
        val go=ui.button(""){
            runCatching{
                val rf=if(way.selectedItemPosition==1)TrackerRf(tnc?:error("Conectează întâi TNC-ul o dată, din Setări și conexiuni → TNC RF"),rfPath(),prefs.getInt("profile",0)==1) else null
                val c=TrackerConfig(own(),ih.text.toString().trim(),ip.text.toString().toIntOrNull()?:0,pass.text.toString(),filter.text.toString(),
                    interval.text.toString().toIntOrNull()?:0,symbol.text.toString(),comment.text.toString(),publish.isChecked,smart.isChecked,rf)
                c.validate()
                AlertDialog.Builder(a).setTitle(if(rf!=null)"Pornești trackerul prin radio?" else "Pornești trackerul APRS-IS?")
                    .setMessage(if(rf!=null)(if(c.publish)"Stația va emite automat poziția ta, prin ${rf.tnc.name}, inclusiv cu ecranul stins și după reconectarea TNC-ului.\n\nIndicativ: ${c.call}\nCale: ${rf.path.joinToString(",").ifBlank{"direct"}}\nInterval: "+(if(c.smart)"adaptiv, între 1 și ${c.minutes} minute" else "${c.minutes} minute")+"\n\nFrecvența este cea setată în radio; aplicația nu o poate verifica. Confirmi că ai autorizație pentru ea. Permisiunea este valabilă numai până oprești trackerul, de aici sau din notificare."
                            else "Recepție APRS prin ${rf.tnc.name} și GPS local, fără nicio emisie, inclusiv cu ecranul stins. Oprești trackerul de aici sau din notificare.")
                        else if(c.publish)"Poziția GPS va fi publicată periodic și poate apărea pe aprs.fi, inclusiv cu ecranul stins. Passcode-ul APRS-IS este transmis prin TCP necriptat. Oprești trackerul din notificare. Nu emite RF."
                        else "Recepție APRS-IS și GPS local, fără beacon automat. Poți continua să recepționezi pachete cu ecranul stins. Oprești trackerul din notificare. Nu emite RF.")
                    .setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->
                        authorizeTracker(rf?.tnc?.kind){
                            runCatching{
                                save();saveInternet();periodic=false;main.removeCallbacks(ticker)
                                if(rf!=null){stopScan();disconnectRf();tx.isChecked=false;route.setSelection(0)} else {disconnectIs();igate.isChecked=false;route.setSelection(1)}
                                AprsTrackerState.start(a,c);pollTracker()
                            }.onFailure{trackerStatus.text=it.message?:"Tracker indisponibil"}
                        }
                    }.show()
            }.onFailure{trackerStatus.text=it.message?:"Configurare invalidă"}
        }.apply{tag="aprs:tracker:start"};ui.put(actions,go)
        fun showWay(){val rf=way.selectedItemPosition==1
            publish.text=if(rf)"Emite poziția GPS periodic prin radio" else "Publică poziția GPS periodic (APRS-IS)"
            go.text=if(rf)"▶ Pornește trackerul prin radio" else "▶ Pornește trackerul APRS-IS";tncLine.visibility=if(rf)View.VISIBLE else View.GONE;showTnc()}
        way.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){}
            override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long){if(prefs.getInt("trackerWay",0)!=i){prefs.edit().putInt("trackerWay",i).apply();publish.isChecked=false};showWay()}}
        showWay()
        ui.put(actions,ui.button("■ Oprește trackerul"){AprsTrackerState.stop(a);pollTracker()})
        ui.put(internet,ui.text("Conexiunea de mai jos ține cât este deschis ecranul APRS. Pentru fundal folosește trackerul. Conectarea nu trimite poziția ta.",12f))
        ui.put(internet,ui.button("Conectează la internet"){connectInternet?.invoke()})
        ui.put(internet,ui.button("Deconectează de la internet"){disconnectIs()})
        connectInternet={
            runCatching{val me=own();val h=ih.text.toString().trim();val po=ip.text.toString().toInt();val pw=pass.text.toString();val f=filter.text.toString()
                require(AprsTrackerState.rf||!AprsTrackerState.active&&!AprsTrackerState.starting){"Trackerul rulează deja. Folosește conexiunea trackerului."};require(po in 1..65535&&h.isNotBlank())
                save();saveInternet();route.setSelection(1);disconnectIs();val gen=isGen;val l=AprsIsLink({p->main.post{if(active&&gen==isGen)receive(p,false)}},{s->AppLog.event(a,"APRS-IS",s);main.post{if(active&&gen==isGen)isStatus.text=s}});isLink=l;l.connect(h,po,me,pw,f)
            }.onFailure{isStatus.text=it.message;Toast.makeText(a,it.message?:"Conectare nereușită",Toast.LENGTH_LONG).show()}
        }
        igate=check("Trimite pe internet ce aud prin radio (iGate, doar recepție)").apply{setOnCheckedChangeListener{_,checked->if(checked)AlertDialog.Builder(a).setTitle("Activezi iGate public?").setMessage("Pachetele RF recepționate pot fi vizibile pe internet. Necesită cont APRS-IS verificat. Nu retransmite Internet → RF.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(internet,igate)
        val tracking=ui.card(settings,"Beacon și poziție")
        route=spinner(listOf("Radio (stație sau TNC)","Internet (APRS-IS)"));route.setSelection(1);ui.labeled(tracking,"Trimit poziția și mesajele prin",route,"Internet: ajung pe hărți precum aprs.fi. Radio: le transmite stația ta și le aud stațiile din jur. Se aplică la „Trimite poziția acum” și la mesaje.")
        lat=field("Latitudine",prefs.getString("fixLat","").orEmpty());lon=field("Longitudine",prefs.getString("fixLon","").orEmpty());symbol=field("Tabel + simbol (ex. / > fără spațiu)",prefs.getString("symbol","/>")?:"/>")
        comment=field("Comentariu ASCII ≤43",prefs.getString("comment","RadioIoT")?:"RadioIoT")
        interval=field("Interval minute (2–60)",prefs.getString("interval","5")?:"5");
        ui.labeled(tracking,"Latitudine",lat,"Poziția pentru o stație fixă. Se poate lua din GPS cu butonul de mai jos.");ui.labeled(tracking,"Longitudine",lon);ui.labeled(tracking,"Simbolul de pe hartă",symbol,"Două caractere care aleg pictograma. Folosește butonul „Alege simbolul din listă”.")
        ui.labeled(tracking,"Comentariu public",comment,"Text scurt văzut de toți, cel mult 43 de caractere, fără diacritice.");ui.labeled(tracking,"Trimite poziția la fiecare (minute, 2–60)",interval,"Fix: 15–30 de minute. Mobil: 5 minute. Mai des aglomerează frecvența.")
        ui.put(tracking,ui.button("Alege simbolul din listă"){chooseSymbol()}.apply{tag="aprs:symbol"})
        ui.put(tracking,ui.button("Ia poziția din GPS"){authorizeLocation{gps()}})
        trackGps=check("Folosește poziția GPS de moment la trimiterea periodică")
        ui.put(tracking,trackGps)
        ui.put(tracking,ui.button("Urmărește poziția GPS"){authorizeLocation{startGpsLive()}})
        ui.put(tracking,ui.button("Trimite poziția acum"){confirm("Publici poziția APRS?"){beacon(false)}})
        ui.put(tracking,ui.button("Trimite poziția periodic, cât este deschis ecranul"){confirm("Activezi beacon periodic cât timp modulul este deschis?"){
            require(!AprsTrackerState.active||AprsTrackerState.rf!=(route.selectedItemPosition==0)){"Trackerul rulează deja pe această rută"};require((interval.text.toString().toLongOrNull()?:0) in 2L..60L){"Interval invalid"};beacon(false);periodic=true;main.removeCallbacks(ticker);main.postDelayed(ticker,interval.text.toString().toLong()*60000);append("Beacon periodic pornit")
        }})
        ui.put(tracking,ui.button("Oprește trimiterea periodică"){periodic=false;main.removeCallbacks(ticker);append("Beacon periodic oprit")})
        val radio=ui.card(settings,"Stație radio sau TNC").also{radioCard=it}
        ui.explained(radio,"Ce este KISS TNC","TNC-ul transformă sunetul radio în pachete de date. Multe stații îl au încorporat și îl oferă prin Bluetooth, USB sau rețea, într-un format numit KISS. Aplicația trimite și primește pachete; frecvența și puterea le alegi din stație.",14f)
        ui.put(radio,ui.text("Radtel RT-950 Pro cu firmware Ferrite: MENU 058: Bluetooth; MENU 053: KISS; MENU 0921: Bluetooth ON. MENU 054: frecvență APRS (ex. 144.800 MHz). Firmware original: păstrează RX-only.",13f))
        status=ui.text("RF deconectat");ui.put(radio,status)
        tx=check("Permite emisia radio în această sesiune").apply{setOnCheckedChangeListener{_,checked->if(checked)AlertDialog.Builder(a).setTitle("Autorizezi transmisia RF?").setMessage("Folosește propriul indicativ și frecvența autorizată. Original Radtel poate accepta cadre fără a emite. Confirmă că radio are firmware cu TX KISS.").setNegativeButton("Nu"){_,_->isChecked=false}.setPositiveButton("Da, permit TX",null).setOnCancelListener{isChecked=false}.show()}}
        ui.put(radio,tx)
        devicePicker=spinner(listOf("Scanează dispozitivele BLE"));ui.put(radio,devicePicker)
        ui.put(radio,ui.button("1. Caută stația prin Bluetooth (12 s)"){authorizeBluetooth{scanBle()}})
        ui.put(radio,ui.button("2. Conectează stația aleasă"){authorizeBluetooth{
            if(rfBusy())return@authorizeBluetooth
            val d=devices.values.toList().getOrNull(devicePicker.selectedItemPosition)
            if(d==null){status.text="Selectează radio din scanare";return@authorizeBluetooth}
            stopScan();disconnectRf();val gen=linkGen;val parser=parser(gen)
            link=BleKissLink(a,{b->synchronized(parser){parser.feed(b)}},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.connect(d)};remember(Tnc(TncKind.BLE,d.address,0,d.name?:"TNC Bluetooth"))
        }})
        ui.put(radio,ui.button("Alt TNC Bluetooth, deja asociat în Android (SPP)"){authorizeBluetooth{
            if(rfBusy())return@authorizeBluetooth
            val bonded=a.getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList().orEmpty()
            if(bonded.isEmpty()){status.text="Asociază TNC SPP în setările Android";return@authorizeBluetooth}
            AlertDialog.Builder(a).setTitle("Alege TNC SPP").setItems(bonded.map{"${it.name?:it.address} • ${it.address}"}.toTypedArray()){_,which->
                stopScan();disconnectRf();val gen=linkGen;val p=parser(gen);link=StreamKissLink({b->p.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.classic(bonded[which])};remember(Tnc(TncKind.SPP,bonded[which].address,0,bonded[which].name?:"TNC Bluetooth"))
            }.show()
        }})
        val host=field("Host KISS TCP","127.0.0.1");val port=field("Port","14580");ui.labeled(radio,"TNC prin rețea: adresa",host,"Pentru un TNC software pe PC, de exemplu Direwolf. Scrie IP-ul calculatorului; Direwolf folosește de obicei portul KISS 8001.");ui.labeled(radio,"TNC prin rețea: portul",port)
        ui.put(radio,ui.button("Conectează TNC-ul din rețea"){val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
            if(h.isBlank()||p==null||p !in 1..65535){status.text="Host/port invalid";return@button}
            if(rfBusy())return@button
            stopScan();disconnectRf();val gen=linkGen;val parser=parser(gen);link=StreamKissLink({b->parser.feed(b)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.tcp(h,p)};remember(Tnc(TncKind.TCP,h,p,"KISS TCP"))
        })
        val usb=a.getSystemService(android.hardware.usb.UsbManager::class.java)
        val usbAction="ro.radioiot.control.APRS_USB"
        usbReceiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==usbAction){val f=usbPending;usbPending=null;f?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(usbReceiver,IntentFilter(usbAction),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(usbReceiver,IntentFilter(usbAction))
        val baud=field("Baud USB KISS","115200");ui.labeled(radio,"Viteza portului USB (baud)",baud,"Trebuie să fie aceeași ca în TNC. Valori uzuale: 9600, 57600, 115200.")
        ui.put(radio,ui.button("Conectează TNC prin cablu USB"){
            val devices=usb.deviceList.values.toList();val b=baud.text.toString().toIntOrNull()
            if(devices.isEmpty()||b==null||b !in 1200..2000000){status.text="USB/baud invalid";return@button}
            AlertDialog.Builder(a).setTitle("Alege port USB TNC").setItems(devices.map{it.productName?:it.deviceName}.toTypedArray()){_,i->
                val d=devices[i]
                fun connect(){if(!active||rfBusy())return;stopScan();disconnectRf();val gen=linkGen;val p=parser(gen);link=UsbKissLink({bytes->p.feed(bytes)},{s->main.post{if(active&&gen==linkGen)status.text=s}}).also{it.open(usb,d,b)};remember(Tnc(TncKind.USB,"${d.vendorId}:${d.productId}",b,d.productName?:"TNC USB"))}
                if(usb.hasPermission(d))connect()else{usbPending={if(usb.hasPermission(d))connect()else status.text="USB refuzat"};usb.requestPermission(d,PendingIntent.getBroadcast(a,7613,Intent(usbAction).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0)))}
            }.show()
        })
        ui.put(radio,ui.button("Bridge alternativ nicsure (dacă BLE direct nu merge)"){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/nicsure/RT950Pro-BTLE-TCP-Bridge/releases")))}})
        ui.put(radio,ui.button("Deconectează stația"){disconnectRf()})
        val data=ui.card(page,"Activitate")
        val tabBar=LinearLayout(a);ui.put(data,tabBar,8)
        val heard=ui.col();val chat=ui.col();val journal=ui.col()
        val tabs=listOf("Stații" to heard,"Mesaje" to chat,"Jurnal" to journal);val tabButtons=mutableListOf<Button>()
        openTab={i->tabs.forEachIndexed{k,(_,v)->v.visibility=if(k==i)View.VISIBLE else View.GONE};tabButtons.forEachIndexed{k,b->ui.mark(b,k==i)}}
        tabs.forEachIndexed{i,(n,v)->tabButtons.add(ui.chip(n){openTab(i)}.apply{tag="aprs:tab:$n"});tabBar.addView(tabButtons[i],LinearLayout.LayoutParams(0,-2,1f));ui.put(data,v,0)}
        to=field("Destinatar (indicativ-SSID)");val text=field("Mesaj ASCII max. 67 caractere");ui.put(chat,to);ui.put(chat,text)
        retry=check("Repetă mesajul dacă nu este confirmat (de cel mult 3 ori, la 60 s)");ui.put(chat,retry)
        autoAck=check("Confirmă automat mesajele primite pentru mine (emite un răspuns)");ui.put(chat,autoAck)
        ui.put(chat,ui.button("Trimite mesajul"){confirm("Trimiți mesaj APRS?"){
            val dest=AprsProtocol.normalize(to.text.toString());do serial++ while((serial%100000).toString() in messages);val id=(serial%100000).toString();val rf=route.selectedItemPosition==0
            val p=packet(AprsProtocol.message(dest,text.text.toString(),id),rf);require(send(p,rf)){"Conexiune absentă sau TX nepermis"}
            messages[id]=AprsOutgoing(p,dest,id,rf,"Predat conexiunii; ACK așteptat");updateMessages();if(retry.isChecked)scheduleRetry(id)
        }})
        ui.put(chat,ui.button("Retrimite ultimul mesaj neconfirmat"){val m=messages.values.lastOrNull{it.open};if(m==null){Toast.makeText(a,"Niciun mesaj în așteptare",Toast.LENGTH_SHORT).show();return@button}
            confirm("Retrimiți către ${m.recipient}, din ${stamp.format(java.util.Date(m.at))}: „${said(m)}”?"){
            require(m.attempts<4){"Maximum 4 încercări"};require(send(m.packet,m.rf)){"Conexiune indisponibilă"};m.attempts++;updateMessages()
        }})
        ui.put(chat,ui.text("Mesaje trimise",15f,true),4)
        msgList=ui.text("Niciun mesaj trimis",13f).apply{setTextIsSelectable(true)};ui.put(chat,msgList)
        ui.put(chat,ui.text("Mesaje recepționate",15f,true),4)
        incomingList=ui.text("Niciun mesaj recepționat",13f).apply{setTextIsSelectable(true)};ui.put(chat,incomingList)
        stationPanel(heard)
        log=ui.text("",12f).apply{setTextIsSelectable(true)};val sc=ScrollView(a).apply{addView(log)};journal.addView(sc,LinearLayout.LayoutParams(-1,ui.dp(240)))
        ui.put(journal,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("APRS",log.text))})
        ui.rows(journal,listOf(ui.button("Exportă traseul meu (GPX)"){export(AprsExport.GPX)}.apply{tag="aprs:gpx"},ui.button("Exportă mesajele (CSV)"){export(AprsExport.CSV)}.apply{tag="aprs:csv"}),2)
        ui.put(journal,ui.button("Șterge jurnalul și istoricul"){AlertDialog.Builder(a).setTitle("Ștergi istoricul APRS?").setMessage("Se șterg stațiile, traseele, mesajele și traseul tău, inclusiv cele salvate din sesiunile anterioare.").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->log.text="";AprsTrackerState.clearHistory();AprsStore.clear();updateMessages();updateIncoming();refreshStations()}.show()})
        ui.put(journal,check("Păstrează stațiile, traseele și mesajele între sesiuni").apply{tag="aprs:keep";isChecked=prefs.getBoolean("keepHistory",true);setOnCheckedChangeListener{_,on->AprsStore.keep(a,on)}})
        ui.put(journal,ui.text("Istoricul, inclusiv traseul tău GPS din timpul trackerului, rămâne numai pe acest telefon și nu intră în copia de siguranță. Stațiile și traseele se păstrează 7 zile, mesajele 30 de zile.",12f))
        updateMessages();updateIncoming()
        iss=AprsIssCard(a,ui,page,book,{ownMapPoint()?.pos?.let{it.lat to it.lon}?:a.getSharedPreferences("radio_iot",Context.MODE_PRIVATE).getString("hamLocator","").orEmpty().takeIf{HamMath.validLocator(it)}?.let{HamMath.center(it)}},
            {AprsProtocol.normalize(call.text.toString())},{i->profile.setSelection(i);applyProfile(i)},satellites)
        ui.put(page,ui.text("RX/TX KISS, ACK, beacon și iGate RX necesită verificare pe radio. Trackerul de fundal folosește internetul sau TNC-ul radio, la alegere; conexiunile, iGate și beacon-ul din modul se opresc la ieșire. Un beacon predat TNC-ului este confirmat numai când îl repetă un digipeater. ACK automat doar cât modulul e deschis. Harta de bază necesită internet.",13f))
        openTab(0);showIdentity();refreshStations();resume()
        // First use: offered on the screen, never as a blocking window.
        if(call.text.isBlank())startSetup()
    }
    private var internetCard:LinearLayout?=null;private var radioCard:LinearLayout?=null;private var connectInternet:(()->Unit)?=null;private val useChips=ArrayList<Button>();private var useText:TextView?=null;private var useAction:Button?=null
    private fun use()=prefs.getInt("use",if(prefs.getInt("trackerWay",0)==0)0 else 1).coerceIn(0,2)
    /** The first choice on the screen: with or without a radio. Everything else follows from it. */
    private fun useCard(page:LinearLayout){
        val c=ui.card(page,"Cum folosesc APRS")
        listOf("Doar telefonul\nprin internet","Stație Radtel\nprin Bluetooth","Altă stație\nsau TNC KISS").forEachIndexed{i,n->useChips+=ui.chip(n,i==use()){chooseUse(i)}.apply{tag="aprs:use:$i";maxLines=3}}
        ui.rows(c,useChips,if(a.resources.configuration.screenWidthDp<340)1 else 3,8)
        useText=ui.text("",14f).apply{tag="aprs:use:text"};ui.put(c,useText!!,8)
        useAction=ui.button("",ButtonKind.PRIMARY){if(use()==0)connectInternet?.invoke() else{openSettings(true);radioCard?.let{r->r.post{r.requestRectangleOnScreen(android.graphics.Rect(0,0,r.width,ui.dp(400)),true)}}}}.apply{tag="aprs:use:go"};ui.put(c,useAction!!,2)
        c.post{showUse()}
    }
    private fun chooseUse(i:Int){
        prefs.edit().putInt("use",i).apply();val p=prefs.getInt("profile",0)
        // Only choices are changed; connections and the tracker keep running, and transmitting is never allowed from here.
        way.setSelection(if(i==0)0 else 1);profile.setSelection(if(i==0)2 else if(p==2)0 else p);applyProfile(profile.selectedItemPosition);showUse()
    }
    private fun showUse(){
        val u=use();useChips.forEachIndexed{i,b->ui.mark(b,i==u)};val all=prefs.getBoolean("allSettings",false)
        useText?.text=when(u){0->"Folosești numai telefonul și internetul. Nu se emite nimic prin radio. Vezi stațiile din zona ta, iar cu passcode poți trimite poziția și mesaje."
            1->"Folosești stația Radtel: telefonul vorbește cu ea prin Bluetooth, iar ea emite și recepționează prin radio. Cere firmware cu KISS, de exemplu Ferrite. Frecvența europeană: 144,800 MHz, setată în stație."
            else->"Folosești o altă stație sau un TNC care știe KISS, prin Bluetooth, cablu USB sau rețea. Emisia se face prin radio. Frecvența europeană: 144,800 MHz, setată în stație."}
        useAction?.text=if(u==0)"Conectează la internet" else if(u==1)"Conectează stația Radtel" else "Conectează stația sau TNC-ul"
        internetCard?.visibility=if(u==0||all||isLink!=null)View.VISIBLE else View.GONE;radioCard?.visibility=if(u!=0||all||link!=null)View.VISIBLE else View.GONE
    }
    private fun export(kind:Int){
        val gpx=kind==AprsExport.GPX
        if(if(gpx)book.ownTrack.isEmpty() else book.incoming.isEmpty()&&book.outgoing.isEmpty()){Toast.makeText(a,if(gpx)"Niciun traseu: se înregistrează cât timp trackerul rulează cu GPS" else "Niciun mesaj de exportat",Toast.LENGTH_LONG).show();return}
        val go={runCatching{a.startActivityForResult(AprsExport.intent(kind),kind)}.onFailure{Toast.makeText(a,"Nu există aplicație pentru salvarea fișierelor",Toast.LENGTH_LONG).show()};Unit}
        // Leaving the screen closes the connections opened here, as before; the background tracker is not affected.
        if(link==null&&isLink==null)go() else AlertDialog.Builder(a).setTitle("Exporți acum?").setMessage("Alegerea fișierului închide conexiunile deschise din acest ecran. Trackerul de fundal continuă.").setNegativeButton("Renunță",null).setPositiveButton("Continuă"){_,_->go()}.show()
    }
    private fun applyProfile(idx:Int){
        path.setText(AprsSetup.path(idx));interval.setText(if(idx==1)"15" else "5");route.setSelection(if(idx==2)1 else 0);tx.isChecked=false;save()
        prefs.edit().putInt("profile",idx).apply();showIdentity()
        Toast.makeText(a,if(idx>=3)"ARISS: verifică frecvența activă și acordă manual stația; TX oprit." else "Profil selectat; acordul RF rămâne manual.",Toast.LENGTH_LONG).show()
    }
    private fun startSetup(){
        val y=lat.text.toString().replace(',','.').toDoubleOrNull();val x=lon.text.toString().replace(',','.').toDoubleOrNull()
        setup?.open(call.text.toString().trim(),prefs.getInt("profile",0),symbol.text.toString(),comment.text.toString(),if(y!=null&&x!=null)y to x else null)
        noCall.visibility=View.GONE
    }
    /** Saves the answers. Transmit permission, passcode, tracker and iGate are not touched, except that transmit permission is withdrawn. */
    private fun finishSetup(s:AprsSetup){
        locator?.stop();call.setText(s.call);symbol.setText(s.symbol);comment.setText(s.comment);profile.setSelection(s.profile)
        s.position?.let{(y,x)->val la=String.format(Locale.US,"%.5f",y);val lo=String.format(Locale.US,"%.5f",x);lat.setText(la);lon.setText(lo);prefs.edit().putString("fixLat",la).putString("fixLon",lo).apply()}
        if(s.position==null){lat.setText("");lon.setText("");prefs.edit().remove("fixLat").remove("fixLon").apply()}
        prefs.edit().putInt("use",if(s.internet)0 else use().coerceAtLeast(1)).apply()
        s.filter?.let{setFilter(it)};way.setSelection(if(s.internet)0 else 1);applyProfile(s.profile);showUse();saveConnection();updateMap()
    }
    private fun confirm(title:String,fn:()->Unit){AlertDialog.Builder(a).setTitle(title).setMessage("APRS nu este privat: datele pot fi retransmise și publicate.").setNegativeButton("Renunță",null).setPositiveButton("Confirm"){_,_->runCatching(fn).onFailure{append("Eroare: "+it.message)}}.show()}
    private fun packet(info:String,rf:Boolean)=AprsPacket(own(),"APZRIO",if(rf)rfPath() else listOf("TCPIP*"),info)
    private fun send(p:AprsPacket,rf:Boolean):Boolean{
        save()
        val ok=if(rf){
            // The tracker owns the TNC and carries its own session permission.
            if(AprsTrackerState.active&&AprsTrackerState.rf)return AprsTrackerState.send(p).also{if(it)append("TX KISS prin tracker (RF neconfirmat): "+p.line())}
            if(!tx.isChecked)return false
            val raw=AprsProtocol.encode(p)
            // Limits for small handheld TNCs; conservative maximum.
            require(raw.size<=180){"Cadru prea mare pentru profilul portabil"}
            link?.send(KissDecoder.encode(raw))==true
        }else if(AprsTrackerState.active&&!AprsTrackerState.rf)AprsTrackerState.send(p) else isLink?.send(p.line())==true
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
        val trackerFix=if(AprsTrackerState.active&&AprsTrackerState.rf==(route.selectedItemPosition==0))AprsTrackerState.freshFix()?:error("Trackerul așteaptă GPS recent") else null
        if(trackerFix==null&&trackGps.isChecked)require(liveLocation!=null&&System.currentTimeMillis()-lastGps<120000){"Pornește GPS live și așteaptă o poziție recentă"}
        val x=trackerFix?.latitude?:lat.text.toString().replace(',','.').toDoubleOrNull()?:error("Latitudine lipsă");val y=trackerFix?.longitude?:lon.text.toString().replace(',','.').toDoubleOrNull()?:error("Longitudine lipsă")
        val sym=symbol.text.toString();require(sym.length==2){"Alege două caractere simbol"}
        val rf=route.selectedItemPosition==0;require(send(packet(AprsProtocol.beacon(x,y,sym[0],sym[1],comment.text.toString()),rf),rf)){"Conexiune absentă sau TX nepermis"}
    }
    private fun parser(gen:Int)=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(active&&gen==linkGen)receive(p,true)}}}
    private fun receive(p:AprsPacket,rf:Boolean,at:Long=System.currentTimeMillis(),refresh:Boolean=true,autoActions:Boolean=true){
        append("RX ${if(rf)"RF" else "IS"} "+p.line())
        if(autoActions)AprsWx.readings(p,at).forEach(WeatherData::add);AprsWx.telemetry(p.info)?.let{append("Telemetrie: "+it)}
        book.add(p,rf,at,runCatching{own()}.getOrNull());AprsStore.changed()
        if(refresh)refreshStations()
        if(AprsMapPoint.deleted(p))return
        val m=AprsProtocol.readMessage(p.info)
        val me=runCatching{own()}.getOrNull()
        if(m!=null&&me!=null&&AprsProtocol.normalize(m.to)==me){
            if(m.ack!=null)updateMessages()
            else{append("MESAJ de la ${p.source}: ${m.text}");updateIncoming()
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
    private val stamp=java.text.SimpleDateFormat("dd.MM HH:mm",Locale.getDefault())
    private fun updateMessages(){while(messages.size>50)messages.remove(messages.keys.first());AprsStore.changed()
        msgList.text=messages.values.reversed().joinToString("\n"){"${stamp.format(java.util.Date(it.at))} • ${it.recipient} • ${said(it)}\n    ${it.state} • încercări ${it.attempts}"}.ifBlank{"Niciun mesaj trimis"}}
    private fun said(m:AprsOutgoing)=AprsProtocol.readMessage(m.packet.info)?.text.orEmpty()
    private fun updateIncoming(){incomingList.text=book.incoming.values.sortedByDescending{it.at}.joinToString("\n"){"${stamp.format(java.util.Date(it.at))} • ${it.from} • ${it.text}"}.ifBlank{"Niciun mesaj recepționat"}}
    private fun append(s:String){if(::log.isInitialized)log.text=(log.text.toString()+"\n"+s).takeLast(40000)}
    /** Several packets can arrive at once; the lists are rebuilt at most about three times per second. */
    private fun refreshStations(){
        if(refreshPending||!active)return;refreshPending=true
        main.postDelayed({refreshPending=false;if(active){updateMap();stationLists.toList().forEach(::fillStations)}},300)
    }
    private fun visibleStations():List<Pair<String,AprsStation>>{
        val now=System.currentTimeMillis();val me=ownMapPoint()?.pos
        return stations.entries.filter{(_,s)->filter.matches(AprsMapPoint.label(s.packet),s.position,s.source,s.time,now,me)}.map{it.key to it.value}.asReversed()
    }
    private fun fillStations(target:StationList){
        val now=System.currentTimeMillis();val me=ownMapPoint()?.pos;val shown=visibleStations()
        target.count.text=(if(filter.active)"${shown.size} din ${stations.size} stații" else "${stations.size} stații")+" • ${shown.count{it.second.position!=null}} cu poziție"+
            if(filter.maxKm!=null&&me==null)" • distanța nu se poate filtra fără poziția proprie" else ""
        target.list.removeAllViews()
        if(shown.isEmpty())ui.put(target.list,ui.text(if(stations.isEmpty())"Nicio stație încă. Pornește trackerul sau conectează un TNC." else "Nicio stație nu corespunde filtrelor.",14f))
        shown.take(60).forEach{(key,s)->
            val pos=s.position
            val row=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setPadding(ui.dp(12),ui.dp(9),ui.dp(12),ui.dp(9));isClickable=true;isFocusable=true
                background=ui.ripple(if(key==selectedKey)ui.accentSoft else ui.surface2,14,if(key==selectedKey)ui.accent else null);setOnClickListener{select(key,true)}}
            val line=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL}
            if(pos!=null)line.addView(AprsGlyphView(a,pos.table,pos.symbol,if(s.source=="RF")0xffffbd5b.toInt() else 0xff25b987.toInt()),LinearLayout.LayoutParams(ui.dp(32),ui.dp(32)).apply{marginEnd=ui.dp(10)})
            val texts=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};line.addView(texts,LinearLayout.LayoutParams(0,-2,1f));row.addView(line)
            val head=LinearLayout(a)
            head.addView(ui.text(AprsMapPoint.label(s.packet),15f,true),LinearLayout.LayoutParams(0,-2,1f))
            head.addView(ui.text(s.source+" • "+AprsGeo.age(s.time,now),12f));texts.addView(head)
            texts.addView(ui.text(if(pos==null)"Fără poziție" else AprsSymbols.name(pos.table,pos.symbol)+(if(me!=null)" • "+AprsGeo.relation(me,pos) else ""),13f))
            ui.put(target.list,row,6)
        }
        if(shown.size>60)ui.put(target.list,ui.text("Sunt afișate cele mai recente 60. Folosește căutarea sau filtrele pentru restul.",12f))
    }
    private fun chooseSymbol(pick:(String)->Unit={symbol.setText(it);save();updateMap()}){
        val l=AprsSymbols.common
        val list=ListView(a).apply{adapter=object:BaseAdapter(){
            override fun getCount()=l.size;override fun getItem(i:Int)=l[i];override fun getItemId(i:Int)=i.toLong()
            override fun getView(i:Int,old:View?,parent:android.view.ViewGroup?)=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(8))
                addView(AprsGlyphView(a,l[i][0],l[i][1],0xff64a9ff.toInt()),LinearLayout.LayoutParams(ui.dp(36),ui.dp(36)).apply{marginEnd=ui.dp(14)});addView(ui.text(AprsSymbols.name(l[i][0],l[i][1])+"   "+l[i],16f))}}}
        val d=AlertDialog.Builder(a).setTitle("Simbolul meu APRS").setView(list).setNegativeButton("Închide",null).create();list.setOnItemClickListener{_,_,i,_->pick(l[i]);d.dismiss()};d.show()
    }
    private fun stationPanel(parent:LinearLayout){
        val search=field("Caută indicativ sau comentariu",filter.query).apply{addTextChangedListener(object:android.text.TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,n:Int){}
            override fun onTextChanged(s:CharSequence?,st:Int,b:Int,n:Int){}
            override fun afterTextChanged(s:android.text.Editable?){val q=s?.toString().orEmpty();if(q!=filter.query){filter=filter.copy(query=q);refreshStations()}}
        })};ui.put(parent,search,4)
        fun pick(title:String,names:List<String>,apply:(Int)->Unit){AlertDialog.Builder(a).setTitle(title).setItems(names.toTypedArray()){_,i->apply(i);refreshStations();labelChips()}.show()}
        val ages=listOf(null,30,60,360);val distances=listOf(null,10,25,50,100,250)
        val chips=listOf(
            ui.chip(""){pick("Sursă",listOf("Toate","RF","Internet (IS)")){filter=filter.copy(source=listOf(null,"RF","IS")[it])}},
            ui.chip(""){pick("Tip stație",AprsCategory.entries.map{it.label.replaceFirstChar(Char::uppercase)}){filter=filter.copy(category=AprsCategory.entries[it])}},
            ui.chip(""){pick("Ultima recepție",listOf("Oricând","Ultimele 30 minute","Ultima oră","Ultimele 6 ore")){filter=filter.copy(maxAgeMinutes=ages[it])}},
            ui.chip(""){pick("Distanță față de mine",listOf("Oricare")+distances.drop(1).map{"Până la $it km"}){filter=filter.copy(maxKm=distances[it])}})
        ui.rows(parent,chips,2,0)
        val count=ui.text("",13f);ui.put(parent,count,6);val list=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};ui.put(parent,list,4)
        val item=StationList(count,list,chips);stationLists.add(item);labelChips();fillStations(item)
    }
    private fun labelChips()=stationLists.forEach{t->
        val f=filter
        listOf("Sursă: ${f.source?:"toate"}" to (f.source!=null),"Tip: ${f.category.label}" to (f.category!=AprsCategory.ALL),
            "Vechime: ${f.maxAgeMinutes?.let{if(it<60)"$it min" else "${it/60} h"}?:"oricare"}" to (f.maxAgeMinutes!=null),"Distanță: ${f.maxKm?.let{"$it km"}?:"oricare"}" to (f.maxKm!=null))
            .forEachIndexed{i,(n,on)->t.chips[i].text=n;ui.mark(t.chips[i],on)}
    }
    private fun select(key:String,details:Boolean){
        selectedKey=key;inlineMap?.show(key);mapView?.show(key);refreshStations()
        if(details)stationDetails(key)
    }
    private fun stationDetails(key:String){
        val s=stations[key]?:return;val pos=s.position;val now=System.currentTimeMillis()
        val time=java.text.SimpleDateFormat("dd.MM HH:mm:ss",Locale.getDefault())
        val lines=mutableListOf("Sursă: ${if(s.source=="RF")"radio (RF)" else "internet (APRS-IS)"}","Ultimul pachet: ${time.format(java.util.Date(s.time))} (${AprsGeo.age(s.time,now)})")
        if(pos!=null){
            lines+="Tip: "+AprsSymbols.name(pos.table,pos.symbol)
            lines+=String.format(Locale.US,"Poziție: %.5f, %.5f",pos.lat,pos.lon)+" • "+AprsGeo.age(s.positionAt,now)
            ownMapPoint()?.let{lines+="Față de mine: "+AprsGeo.relation(it.pos,pos)}
            if(pos.speedKnots!=null)lines+="Viteză: ${Math.round(pos.speedKnots*1.852)} km/h"+(pos.course?.let{" • curs $it°"}?:"")
            trails[key]?.takeIf{it.size>1}?.let{lines+="Traseu observat: ${it.size} poziții"}
            if(pos.comment.isNotBlank())lines+="Comentariu: "+pos.comment.take(160)
        }
        lines+="Traseu pachet: "+s.packet.path.joinToString(" → ").ifBlank{"direct"};lines+="Pachet: "+s.packet.info.take(240)
        val b=AlertDialog.Builder(a).setTitle(AprsMapPoint.label(s.packet)).setMessage(lines.joinToString("\n\n")).setNegativeButton("Închide",null)
            .setPositiveButton("Scrie mesaj"){_,_->mapDialog?.dismiss();openSettings(false);openTab(1);to.setText(s.packet.source);to.requestFocus()}
        if(pos!=null)b.setNeutralButton("Altă hartă"){_,_->runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("geo:${pos.lat},${pos.lon}?q=${pos.lat},${pos.lon}(${Uri.encode(s.packet.source)})")))}.onFailure{Toast.makeText(a,"Aplicație de hărți absentă",Toast.LENGTH_SHORT).show()}}
        b.show()
    }
    private fun showIdentity(){
        val own=AprsProtocol.normalize(call.text.toString());val profiles=listOf("mobil RF","fix RF","Internet","ISS VHF","ISS UHF")
        identity.text=if(own.isBlank())"Indicativ necompletat" else own+" • "+profiles[prefs.getInt("profile",0).coerceIn(0,4)]
        noCall.visibility=if(own.isBlank())View.VISIBLE else View.GONE
    }
    private fun updateStates(){
        fun set(n:String,v:String,good:Boolean?=null){stateViews[n]?.let{if(it.text.toString()!=v)it.text=v;it.setTextColor(when(good){true->AppTheme.palette.good;false->AppTheme.palette.warn;else->ui.fg})}}
        val t=AprsTrackerState
        when{
            t.active&&!t.rf&&t.publish->set("Internet",if(t.verified)"Tracker, publică poziția" else "Tracker, aștept verificare",t.verified)
            t.active&&!t.rf->set("Internet",if(t.status.contains("RX-only"))"Tracker, recepție" else t.status,if(t.status.contains("RX-only"))true else null)
            isLink?.verified==true->set("Internet","Conectat, verificat",true)
            isLink!=null->set("Internet",isStatus.text.toString())
            else->set("Internet","Deconectat")
        }
        if(t.active&&t.rf)set("RF",if(t.heardAt>0)"Repetat de ${t.heardVia}" else t.status,if(t.heardAt>0)true else null) else set("RF",if(link==null)"Deconectat" else status.text.toString())
        set("GPS",when{t.active->t.gpsStatus;liveLocation!=null->if(System.currentTimeMillis()-lastGps<120000)"Activ în modul" else "Aștept poziția";ownMapPoint()!=null->"Poziție manuală";else->"Oprit"},if(t.freshFix()!=null)true else null)
        (t.active&&t.rf&&t.publish).let{auto->set("Emisie RF",if(auto)"Automată, prin tracker" else if(tx.isChecked)"Permisă" else "Blocată",if(auto||tx.isChecked)false else null)}
    }
    private fun disconnectRf(){linkGen++;link?.close();link=null;if(::status.isInitialized)status.text="RF deconectat"}
    private fun disconnectIs(){isGen++;isLink?.close();isLink=null;if(::isStatus.isInitialized)isStatus.text="Internet deconectat"}
    private fun authorizeBluetooth(fn:()->Unit){
        val p=if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT)else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        permissions(p,fn)
    }
    private fun authorizeTracker(kind:TncKind?,fn:()->Unit){
        val p=mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION)
        if(Build.VERSION.SDK_INT>=33)p.add(Manifest.permission.POST_NOTIFICATIONS)
        if(Build.VERSION.SDK_INT>=31&&(kind==TncKind.BLE||kind==TncKind.SPP))p.add(Manifest.permission.BLUETOOTH_CONNECT)
        permissions(p.toTypedArray(),fn)
    }
    private fun authorizeLocation(fn:()->Unit)=permissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,Manifest.permission.ACCESS_COARSE_LOCATION),fn)
    private fun permissions(p:Array<String>,fn:()->Unit){if(p.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})fn()else{pending=fn;a.requestPermissions(p,7601)}}
    fun permissionResult(code:Int,results:IntArray){if(code==7601){val f=pending;pending=null;if(active&&results.isNotEmpty()&&results.all{it==PackageManager.PERMISSION_GRANTED})runCatching{f?.invoke()}.onFailure{append(it.message?:"Eroare")}else {setup?.message("Permisiunea nu a fost acordată. Poți scrie locatorul manual.");append("Permisiune refuzată");if(::trackerStatus.isInitialized)trackerStatus.text="Permisiune refuzată"}}}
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
        val status=if(st.active||st.starting)"${st.status} • ${st.gpsStatus} • "+(if(st.publish&&st.verified)if(st.lastQueuedAt>0)"Beacon: $sent (predat ${if(st.rf)"TNC-ului" else "conexiunii"})" else "Beacon: aștept GPS" else if(st.publish)(if(st.rf)"Beacon: aștept TNC-ul" else "Beacon: aștept verificare") else "Beacon oprit")+(if(st.heardAt>0)" • repetat de ${st.heardVia}" else "")+" • mesaje: ${st.receivedMessages}" else st.status
        if(status!=lastTrackerStatus){lastTrackerStatus=status;trackerStatus.text="Tracker: $status"}
        if(st.active&&!st.rf&&isLink==null)isStatus.text="Internet prin tracker" else if((!st.active||st.rf)&&isLink==null)isStatus.text="Internet deconectat"
        updateStates();iss?.tick()
        val events=st.eventsAfter(trackerCursor)
        if(events.isNotEmpty()){
            // Historical receive events update the map and journal without transmitting ACKs.
            events.forEach{e->receive(e.packet,e.rf,e.time,false,e.time>=trackerResumeAt);trackerCursor=maxOf(trackerCursor,e.seq)}
            refreshStations()
        }else updateMap()
    }
    private fun mySymbol(i:Int,other:Char)=if(::symbol.isInitialized)symbol.text.getOrNull(i)?:other else other
    private fun ownMapPoint():AprsMapPoint?{
        val fix=AprsTrackerState.freshFix()
        if(fix!=null)return AprsMapPoint("own","Eu • GPS",AprsPosition(fix.latitude,fix.longitude,mySymbol(0,'/'),mySymbol(1,'>')),"GPS tracker",fix.time,true,book.own)
        if(!::lat.isInitialized||!::lon.isInitialized)return null
        val x=lat.text.toString().replace(',','.').toDoubleOrNull()?:return null
        val y=lon.text.toString().replace(',','.').toDoubleOrNull()?:return null
        if(!x.isFinite()||!y.isFinite()||x !in -90.0..90.0||y !in -180.0..180.0)return null
        return AprsMapPoint("own","Eu • poziție locală",AprsPosition(x,y,mySymbol(0,'/'),mySymbol(1,'>')),"Coordonate din modul",lastGps,true,book.own)
    }
    private fun mapPoints():List<AprsMapPoint>{
        val own=ownMapPoint()
        val values=visibleStations().asReversed().mapNotNull{(key,s)->s.position?.let{AprsMapPoint(key,AprsMapPoint.label(s.packet),it,s.source,s.positionAt,trail=trails[key].orEmpty())}}
        return if(own==null)values else values+own
    }
    private fun updateMap(){val points=mapPoints();inlineMap?.setPoints(points);mapView?.setPoints(points)}
    /** Map with overlaid controls. Tiles are requested only after the user has asked for the online map. */
    private fun mapSurface(online:Boolean,full:Boolean):Pair<FrameLayout,AprsMapView>{
        val frame=FrameLayout(a).apply{clipToOutline=true;background=ui.shape(ui.surface2,if(full)0 else 16)}
        val map=AprsMapView(a,{p->if(p.own)Toast.makeText(a,"Poziția ta • ${p.source}",Toast.LENGTH_SHORT).show() else select(p.key,true)},online)
        frame.addView(map,FrameLayout.LayoutParams(-1,-1))
        val tools=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL}
        fun tool(label:String,name:String,op:()->Unit){tools.addView(Button(a).apply{
            text=label;isAllCaps=false;textSize=(if(label.length>1)13f else 20f)*AppTheme.scale/100f;setTextColor(ui.fg);contentDescription=name;tooltipText=name
            background=ui.ripple(ui.surface,14,ui.muted);stateListAnimator=null;minWidth=0;minimumWidth=0;minHeight=0;minimumHeight=0;setPadding(0,0,0,0)
            setOnClickListener{ui.action("Hartă APRS",op)}
        },LinearLayout.LayoutParams(ui.dp(52),ui.dp(48)).apply{bottomMargin=ui.dp(6)})}
        tool("+","Mărește"){map.zoomBy(1)};tool("−","Micșorează"){map.zoomBy(-1)};tool("Toate","Toate stațiile"){map.fit()}
        tool("Eu","Poziția mea"){if(!map.centerOwn())Toast.makeText(a,"Preia GPS din Setări sau pornește trackerul",Toast.LENGTH_SHORT).show()}
        frame.addView(tools,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.END or android.view.Gravity.TOP).apply{setMargins(0,ui.dp(8),ui.dp(8),0)})
        frame.addView(ui.text("Verde: internet • Portocaliu: RF • Albastru: eu",11f).apply{setTextColor(ui.fg);background=ui.shape(ui.surface,10);setPadding(ui.dp(8),ui.dp(4),ui.dp(8),ui.dp(4))},
            FrameLayout.LayoutParams(-2,-2,android.view.Gravity.START or android.view.Gravity.TOP).apply{setMargins(ui.dp(8),ui.dp(8),ui.dp(68),0)})
        if(!online){
            lateinit var load:Button
            load=ui.button("Încarcă harta online",ButtonKind.PRIMARY){
                AlertDialog.Builder(a).setTitle("Încarci harta OpenStreetMap?").setMessage("Aplicația va descărca de la OpenStreetMap imaginile zonei afișate, deci serverul vede zona și adresa IP. Poziția ta nu este publicată în APRS. Alegerea se păstrează.")
                    .setNegativeButton("Renunță",null).setPositiveButton("Încarcă"){_,_->prefs.edit().putBoolean("mapOnline",true).apply();map.online=true;load.visibility=View.GONE}.show()
            }
            frame.addView(load,FrameLayout.LayoutParams(-2,-2,android.view.Gravity.START or android.view.Gravity.BOTTOM).apply{setMargins(ui.dp(8),0,0,ui.dp(46))})
        }
        return frame to map
    }
    private fun showMap(){
        if(mapDialog?.isShowing==true)return
        val d=Dialog(a,if(AppTheme.palette.light)android.R.style.Theme_Material_Light_NoActionBar else android.R.style.Theme_Material_NoActionBar);mapDialog=d
        val layout=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(ui.bg);isFocusableInTouchMode=true}
        val header=LinearLayout(a).apply{gravity=android.view.Gravity.CENTER_VERTICAL;setPadding(ui.dp(14),ui.dp(4),ui.dp(8),ui.dp(4))}
        header.addView(ui.text("Hartă APRS",20f,true),LinearLayout.LayoutParams(0,-2,1f))
        header.addView(ui.button("Închide"){d.dismiss()},LinearLayout.LayoutParams(-2,-2));layout.addView(header)
        val surface=mapSurface(true,true);val map=surface.second;mapView=map
        val scroll=ScrollView(a).apply{val inner=ui.col().apply{setPadding(ui.dp(14),0,ui.dp(14),ui.dp(12))};addView(inner);stationPanel(inner)}
        val list=stationLists.last()
        val attribution=ui.text("© OpenStreetMap contributors",12f).apply{setTextColor(ui.accent);setPadding(ui.dp(14),ui.dp(4),ui.dp(14),ui.dp(6));setOnClickListener{
            runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://www.openstreetmap.org/copyright")))}
        }}
        if(wide){
            val row=LinearLayout(a);row.addView(surface.first,LinearLayout.LayoutParams(0,-1,1f))
            val side=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL};side.addView(scroll,LinearLayout.LayoutParams(-1,0,1f));side.addView(attribution)
            row.addView(side,LinearLayout.LayoutParams(ui.dp(380),-1));layout.addView(row,LinearLayout.LayoutParams(-1,0,1f))
        }else{
            layout.addView(surface.first,LinearLayout.LayoutParams(-1,0,1f))
            // Sheet: drag the handle, or tap it to open and close.
            val closed=0;val open=ui.dp((a.resources.configuration.screenHeightDp*100/AppTheme.scale*45/100).coerceAtLeast(180));val most=ui.dp((a.resources.configuration.screenHeightDp*100/AppTheme.scale*70/100).coerceAtLeast(220))
            val handle=LinearLayout(a).apply{orientation=LinearLayout.VERTICAL;gravity=android.view.Gravity.CENTER;setPadding(0,ui.dp(8),0,ui.dp(8));isClickable=true;isFocusable=true;contentDescription="Listă stații: trage sau apasă pentru a deschide ori închide"}
            handle.addView(View(a).apply{background=ui.shape(ui.muted,3)},LinearLayout.LayoutParams(ui.dp(44),ui.dp(5)));handle.addView(ui.text("Stații și filtre",13f,true).apply{gravity=android.view.Gravity.CENTER;setPadding(0,ui.dp(6),0,0)},LinearLayout.LayoutParams(-2,-2))
            fun size(h:Int){scroll.layoutParams=scroll.layoutParams.apply{height=h.coerceIn(closed,most)}}
            handle.setOnClickListener{size(if(scroll.height>ui.dp(40))closed else open)}
            var startY=0f;var startH=0;var moved=false
            handle.setOnTouchListener{v,e->
                when(e.actionMasked){
                    android.view.MotionEvent.ACTION_DOWN->{startY=e.rawY;startH=scroll.height;moved=false}
                    android.view.MotionEvent.ACTION_MOVE->{if(Math.abs(e.rawY-startY)>ui.dp(6))moved=true;if(moved)size(startH+(startY-e.rawY).toInt())}
                    android.view.MotionEvent.ACTION_UP->if(!moved)v.performClick()
                };true
            }
            layout.addView(handle,LinearLayout.LayoutParams(-1,-2));layout.addView(scroll,LinearLayout.LayoutParams(-1,open));layout.addView(attribution)
        }
        d.setContentView(layout);layout.requestFocus();d.setOnDismissListener{map.close();stationLists.remove(list);if(mapDialog===d){mapDialog=null;mapView=null}}
        d.window?.let{w->if(Build.VERSION.SDK_INT>=30){
            w.setDecorFitsSystemWindows(false)
            layout.setOnApplyWindowInsetsListener{v,i->val b=i.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout() or android.view.WindowInsets.Type.ime());v.setPadding(b.left,b.top,b.right,b.bottom);i}
        }}
        d.show();d.window?.setLayout(-1,-1);updateMap();selectedKey?.let{map.show(it)}
    }
}
