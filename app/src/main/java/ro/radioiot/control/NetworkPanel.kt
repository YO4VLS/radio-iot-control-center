package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.net.ConnectivityManager
import android.net.Uri
import android.widget.*
import android.view.View
import android.text.TextWatcher
import android.text.Editable
import android.os.Build
import java.io.File
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

class NetworkPanel(private val activity:Activity,private val root:LinearLayout,private val onCount:(Int,String)->Unit={_,_->},private val onInventory:(String,String,String,String)->Unit={_,_,_,_->},private val haRows:()->List<ServiceEvidence> = {emptyList()}){
    private val ui=PanelUi(activity)
    private var pool:ExecutorService?=null
    private var mdns:MdnsDiscovery?=null
    private var mdnsThread:Thread?=null
    private var generation=0
    companion object { const val IMPORT_REQUEST=7945 }
    private var scanScope=""
    private var scanSite=""
    private var scanCompleted=false
    private val savedHistory=activity.getSharedPreferences("network-history-v1",Context.MODE_PRIVATE)
    private var search=""
    private var category=0
    private var vendorDb:MacVendorTable?=null
    private val savedLabels=activity.getSharedPreferences("network-labels",Context.MODE_PRIVATE)
    private var status:TextView?=null
    private var output:LinearLayout?=null
    private val hosts=linkedMapOf<String,FoundHost>()
    private val evidence=linkedMapOf<String,MutableList<ServiceEvidence>>()
    private val cards=hashMapOf<String,LinearLayout>()
    private val managed=ManagedDevices(activity)
    private var managedCard:LinearLayout?=null
    private fun networkKey()=ManagedDeviceRegistry.networkKey(scanSite,scanScope)
    fun refreshSavedCards(){managedCard?.let{managed.render(it,onChanged={refreshSavedCards()})};hosts.keys.toList().forEach{showHost(it)}}
    private val expanded=hashSetOf<String>()
    private val refreshTimes=hashMapOf<String,Long>()
    private val refreshing=hashSetOf<String>()
    private val handler=android.os.Handler(android.os.Looper.getMainLooper())
    private var watched:String?=null
    private val tick=object:Runnable{override fun run(){watched?.let{refreshHost(it,false);handler.postDelayed(this,30000)}}}
    private var detailPool=Executors.newFixedThreadPool(3)
    fun close(){watched=null;handler.removeCallbacks(tick);refreshing.clear();generation++;pool?.shutdownNow();pool=null;mdns?.close();mdns=null;scanning=false;mdnsThread?.interrupt();mdnsThread=null;detailPool.shutdownNow()}
    private val look=ScanViews(activity,ui)
    private var summary:LinearLayout?=null
    private var bar:ProgressBar?=null
    private var filterBox:LinearLayout?=null
    private var page=0
    private var scanning=false
    private var scanButton:Button?=null
    private val allowedScans=activity.getSharedPreferences("network-scan-ok",Context.MODE_PRIVATE)
    fun render(){
        ui.put(root,ui.text("Rețea",26f,true))
        val pages=listOf(ui.col(),ui.col(),ui.col());val tabs=ArrayList<Button>()
        fun open(i:Int){page=i;pages.forEachIndexed{n,p->p.visibility=if(n==i)View.VISIBLE else View.GONE};tabs.forEachIndexed{n,t->ui.mark(t,n==i)}}
        listOf("Dispozitive","Telefonul meu","Administrare").forEachIndexed{i,n->tabs+=ui.chip(n,i==page){open(i)}.apply{tag="net:tab:$i"}}
        ui.rows(root,tabs,3,10);pages.forEach{ui.put(root,it,0)}
        val addresses=runCatching{LanDiscovery.addresses()}.getOrDefault(emptyList())
        val cm=activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val phone=runCatching{InterfaceIdentity.phone(cm)}.getOrNull()
        val props=cm.getLinkProperties(cm.activeNetwork)
        val gateway=props?.routes?.firstOrNull{it.isDefaultRoute&&it.gateway is java.net.Inet4Address}?.gateway?.hostAddress
        val choices=LanChoices.list(activity,cm,addresses)
        val subnet=EditText(activity).apply{hint="192.168.1.0/24";setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT}
        choices.firstOrNull()?.let{subnet.setText(it.cidr)}

        // 1. Scan first: one button, progress and the result.
        val scan=ui.card(pages[0],"Ce este conectat în rețea")
        ui.put(scan,ui.text("IP telefon: "+(phone?.ip?.let{it+" • "+phone.kind}?:"indisponibil"),14f).apply{tag="net:phone";setTextIsSelectable(true)},4)
        ui.explained(scan,"Ce rețea scanez","Alege rețeaua în care se află aparatele căutate.\n\n• Wi-Fi: rețeaua la care este conectat telefonul, de obicei routerul de acasă.\n• Hotspotul acestui telefon: aparatele cărora le dai tu internet.\n• Cablu sau USB: rețeaua legată prin adaptor.\n\nAdresa de forma 192.168.1.0/24 înseamnă toate adresele de la 192.168.1.1 la 192.168.1.254. Nu trebuie să o scrii tu decât dacă vrei altă rețea.",14f)
        val chooser=ui.col();ui.put(scan,chooser,0);val where=ui.text("",14f,true).apply{tag="net:where"};ui.put(scan,where)
        fun showWhere(){val now=subnet.text.toString().trim();val pick=choices.firstOrNull{it.cidr==now}
            where.text=if(now.isBlank())"Nicio rețea Wi-Fi sau hotspot vizibilă. Pornește Wi-Fi sau hotspotul, ori scrie altă rețea." else "Scanez: "+(pick?.title?:"rețeaua scrisă de tine")+"\n$now"
            chooser.removeAllViews();choices.forEachIndexed{i,x->ui.put(chooser,ui.chip((if(x.cidr==now)"● " else "○ ")+x.title+"\n"+x.detail,x.cidr==now){if(scanning)Notice.makeText(activity,"Oprește întâi scanarea",Notice.LENGTH_SHORT).show() else subnet.setText(x.cidr)}.apply{tag="net:choice:$i";maxLines=4;gravity=android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL},4)}
            if(choices.any{it.rank==2}&&LanChoices.hotspot(activity).isBlank())ui.put(chooser,ui.button("Scrie numele hotspotului"){hotspotName()},4)
            if(choices.any{it.rank==0}&&LanChoices.ssid(activity).isBlank())ui.put(chooser,ui.text("Numele rețelei Wi-Fi apare după ce permiți locația, de exemplu din RF Analyzer → Wi-Fi.",12f),4)
            ui.put(chooser,ui.button("Altă rețea…"){val e=EditText(activity).apply{hint="192.168.1.0/24";setSingleLine(true);setText(now)};AlertDialog.Builder(activity).setTitle("Altă rețea").setMessage("Scrie începutul rețelei și /24, de exemplu 192.168.0.0/24. Se scanează doar rețele private, câte 254 de adrese.").setView(e).setNegativeButton("Renunță",null).setPositiveButton("Folosește"){_,_->runCatching{LanDiscovery.targets(e.text.toString())}.onSuccess{subnet.setText(e.text.toString().trim())}.onFailure{Notice.makeText(activity,it.message,Notice.LENGTH_LONG).show()}}.show()},6)};showWhere()
        subnet.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){}
            override fun afterTextChanged(s:Editable?)=showWhere()
        })
        val site=EditText(activity).apply{hint="ex. Acasă, Birou";setSingleLine(true);setText(savedLabels.getString("last-site",""))}
        val services=CheckBox(activity).apply{text="Verifică serviciile: web, SSH, video, imprimare, radio";isChecked=true}
        val discover=CheckBox(activity).apply{text="Întreabă dispozitivele cum se numesc (mDNS, NetBIOS, UPnP, ONVIF, Tapo, Tuya, Xiaomi)";isChecked=true}
        scanButton=ui.button("Scanează rețeaua",ButtonKind.PRIMARY){
            if(scanning){close();scanning=false;bar?.visibility=View.GONE;scanButton?.text="Scanează rețeaua";status?.text="Oprit • ${hosts.size} dispozitive găsite";return@button}
            val cidr=subnet.text.toString().trim();val mobile=addresses.any{it.name.startsWith("rmnet")&&LanDiscovery.suggested(it)==cidr}
            if(mobile){status?.text="Nu se scanează subrețeaua operatorului mobil.";return@button}
            val targets=try{LanDiscovery.targets(cidr)}catch(e:Exception){status?.text=e.message;return@button}
            scanSite=site.text.toString().trim().take(80);savedLabels.edit().putString("last-site",scanSite).apply()
            fun go(){
                val resolvers=(listOfNotNull(gateway)+props?.dnsServers.orEmpty().mapNotNull{it.hostAddress}).filter{LanDiscovery.ipValue(it)?.let{n->LanDiscovery.privateIp(n)}==true}.distinct().take(3)
                start(targets,if(services.isChecked)DeviceDiscovery.ports else intArrayOf(),discover.isChecked,gateway,cidr,resolvers)
            }
            val key="$scanSite|$cidr"
            if(allowedScans.getBoolean(key,false))go() else AlertDialog.Builder(activity).setTitle("Scanezi $cidr?").setMessage("Până la ${targets.size} adrese private. Continuă numai dacă rețeaua este a ta sau ai permisiune. Pentru această rețea și locație nu mai întreb.")
                .setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->allowedScans.edit().putBoolean(key,true).apply();go()}.show()
        }.apply{tag="net:scan"}
        ui.put(scan,scanButton!!,8);bar=look.progress();ui.put(scan,bar!!,4)
        if(scanning){bar?.visibility=View.VISIBLE;scanButton?.text="Oprește"}
        status=ui.text(if(hosts.isEmpty())"Durează de obicei sub un minut." else "Rezultatele ultimei scanări",14f);ui.put(scan,status!!,8)
        summary=ui.col();ui.put(scan,summary!!,0)

        // 2. Rarely needed choices stay folded.
        val tools=ui.foldCard(pages[0],"Opțiuni și unelte","net-tools","Ce întreb la scanare, istoric și liste din router, PC sau Home Assistant.")
        ui.labeled(tools,"Rețea (adresă/prefix)",subnet,"Se completează singură din alegerea de mai sus.")
        addresses.mapNotNull{a->val i=InterfaceIdentity.describe(cm,a.name);LanDiscovery.suggested(a)?.takeIf{i.lan||i.label.contains("hotspot posibil")}?.let{Triple(it,i.label,i.lan)}}.distinctBy{it.first}
            .let{l->ui.rows(tools,l.map{(cidr,label,lan)->ui.button(cidr+"\n"+label+if(lan)"" else " (neconfirmat)"){subnet.setText(cidr)}},2)}
        ui.labeled(tools,"Numele locației, pentru istoric și etichete",site,"Multe routere folosesc aceleași adrese. Un nume, de exemplu Acasă sau Birou, ține separate aparatele din rețele diferite.");ui.put(tools,services);ui.put(tools,discover)
        ui.rows(tools,listOf(
            ui.button("Istoric / compară"){historyDialog()},
            ui.button("Citește din router"){routerDialog(gateway)},
            ui.button("Importă listă PC / router"){chooseInventory()},
            ui.button("Completează din Home Assistant"){correlateHa()}),2)
        ui.put(tools,ui.text("Identificarea vine din nume, servicii și răspunsuri publice; nu este o garanție. Android 10 și mai nou ascunde adresele MAC ale altor dispozitive. Nu se încearcă parole.",12f))

        filterBox=ui.col().apply{visibility=View.GONE};ui.put(pages[0],filterBox!!,0)
        val query=EditText(activity).apply{hint="Caută: IP, nume, producător…";setSingleLine(true);setText(search)}
        query.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){search=s?.toString()?.trim().orEmpty();refilter()}
            override fun afterTextChanged(s:Editable?){}
        })
        ui.put(filterBox!!,query,4);val chips=ArrayList<Button>()
        listOf("Toate","Radio / SDR","Telefoane","Calculatoare","Casă și rețea","Necunoscute","Noi","Ale mele").forEachIndexed{i,n->chips+=ui.chip(n,i==category){category=i;chips.forEachIndexed{k,b->ui.mark(b,k==i)};refilter()}}
        ui.rows(filterBox!!,chips,3,4)
        output=ui.col();ui.put(pages[0],output!!,6)

        // 3. The phone's own interfaces, on their own page.
        ui.put(pages[1],ui.button("Actualizează"){rebuild()})
        val local=ui.card(pages[1],"Adresa telefonului")
        look.fact(local,"IP telefon",phone?.ip?.let{it+" • "+phone.kind}?:"indisponibil");look.fact(local,"IP în VPN",phone?.vpn.orEmpty());look.fact(local,"Router (gateway)",gateway.orEmpty())
        look.fact(local,"DNS",props?.dnsServers.orEmpty().joinToString("\n"){it.hostAddress?:"?"})
        if(addresses.isEmpty())ui.put(local,ui.text("Nicio interfață vizibilă. Pornește Wi-Fi sau hotspotul."))
        addresses.groupBy{it.name}.forEach{(name,ips)->
            val info=InterfaceIdentity.describe(cm,name);val title=choices.firstOrNull{x->ips.any{LanDiscovery.suggested(it)==x.cidr}}?.title;val c=ui.card(pages[1],title?:info.label)
            if(title!=null&&"Hotspot" in title){look.note(c,"Aparatele conectate aici primesc internet de la telefon.");ui.put(c,ui.button("Numele hotspotului"){hotspotName()},4)}
            look.fact(c,"Interfață",name+if(info.default)" • folosită acum" else "");ips.forEach{look.fact(c,"Adresă","${it.address}/${it.prefix}")}
            look.fact(c,"Gateway",info.gateway.toString());look.fact(c,"DNS",info.dns.toString());look.fact(c,"MTU",info.mtu?.toString().orEmpty());ui.put(c,ui.text(info.source,12f))
        }
        ui.put(pages[1],ui.button("ⓘ Cum citesc aceste date"){
            AlertDialog.Builder(activity).setTitle("Interfețe").setMessage("Wi-Fi client este confirmat prin Android, nu doar nume wlan. Hotspotul poate fi ascuns; swlan/ap este numai un indiciu. rmnet nu garantează LTE. VPN poate schimba ruta și DNS. Scanarea folosește ruta Android; nu ocolește VPN. Nu se selectează automat mobil, VPN sau interfețe virtuale.").setPositiveButton("Închide",null).show()
        })
        managedCard=ui.card(pages[2],"Administrare");managedCard?.let{managed.render(it,onChanged={refreshSavedCards()})}
        open(page);showSummary()
    }
    private fun correlateHa(){
        if(scanScope.isBlank()){status?.text="Scanează întâi rețeaua.";return}
        val allowed=LanDiscovery.targets(scanScope).toSet();val entries=haRows().filter{it.ip in allowed}
        var count=0;var conflict=0
        entries.groupBy{it.ip}.forEach{(ip,items)->
            val observed=evidence[ip].orEmpty().mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
            val imported=items.mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
            if(observed.isNotEmpty()&&imported.isNotEmpty()&&observed.intersect(imported).isEmpty())conflict++
            else{items.forEach{addEvidence(it)};showHost(ip);count++}
        }
        status?.text="HA: $count IP-uri corelate; $conflict conflicte MAC. Date cache, nu verificare live; selectează locația corectă.";showSummary()
    }
    private var known=SeenDevices();private val fresh=hashSetOf<String>()
    private fun item(ip:String):SeenDevices.Item{val h=hosts[ip]!!;val p=DeviceDiscovery.profile(h,evidence[ip].orEmpty());return SeenDevices.Item(ip,p.name,p.mac)}
    private fun mine(ip:String,p:DeviceProfile)=savedRecord(ip,p)!=null||label(ip,p).isNotBlank()
    /** Runs once per finished scan. The phone itself and imported entries are not discoveries. */
    private fun learn(){val key="net|"+networkKey();val now=System.currentTimeMillis();known=SeenDevices.load(activity,key);val first=known.empty
        val l=hosts.values.filter{it.reachability!="Telefonul meu"&&!it.reachability.contains("inventar",true)}.map{item(it.address)};known.learn(l,now);SeenDevices.save(activity,key,known)
        fresh.clear();if(!first)l.filter{known.fresh(it,now)}.forEach{fresh+=it.ip};hosts.keys.toList().forEach(::showHost);showSummary()
        if(first&&l.isNotEmpty())status?.append("\nAm reținut aparatele de acum. La scanările următoare marchez ce este nou.") else if(fresh.isNotEmpty())status?.append("\n${fresh.size} noi în ultimele 24 de ore")}
    private fun hotspotName(){val e=EditText(activity).apply{setSingleLine(true);setText(LanChoices.hotspot(activity))}
        AlertDialog.Builder(activity).setTitle("Numele hotspotului tău").setMessage("Android nu lasă aplicațiile să citească acest nume. Îl găsești în Setări → Conexiuni → Hotspot mobil. Scrie-l o dată, ca să îl recunoști aici.").setView(e).setNegativeButton("Renunță",null)
            .setNeutralButton("Deschide setările"){_,_->runCatching{activity.startActivity(Intent().setClassName("com.android.settings","com.android.settings.TetherSettings"))}.onFailure{runCatching{activity.startActivity(Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))}}}
            .setPositiveButton("Salvează"){_,_->savedLabels.edit().putString("hotspot-name",e.text.toString().trim().take(40)).apply();rebuild()}.show()}
    private fun rebuild(){val keep=hosts.keys.toList();if(!scanning)close();cards.clear();root.removeAllViews();render();keep.forEach{showHost(it)};showSummary()}
    private fun knownCount()=hosts.count{(ip,h)->val p=DeviceDiscovery.profile(h,evidence[ip].orEmpty());p.confidence !in setOf("Necunoscută","Scăzută")||label(ip,p).isNotBlank()}
    private fun showSummary(){
        val s=summary?:return;s.removeAllViews();filterBox?.visibility=if(hosts.isEmpty())View.GONE else View.VISIBLE
        if(hosts.isEmpty())return
        val known=knownCount();look.tiles(s,listOfNotNull("${hosts.size}" to "Găsite","$known" to "Identificate","${hosts.size-known}" to "De verificat",("${fresh.size}" to "Noi").takeIf{fresh.isNotEmpty()}))
    }
    private fun start(targets:List<String>,ports:IntArray,discover:Boolean,gateway:String?,cidr:String,resolvers:List<String>){
        close();detailPool=Executors.newFixedThreadPool(4);val gen=generation;val began=android.os.SystemClock.elapsedRealtime()
        scanCompleted=false;hosts.clear();evidence.clear();cards.clear();expanded.clear();fresh.clear();refreshTimes.clear();output?.removeAllViews();scanScope=cidr;onCount(0,scanScope)
        scanning=true;scanButton?.text="Oprește";bar?.apply{progress=0;visibility=View.VISIBLE};status?.text="Caut dispozitive…";showSummary()
        val own=runCatching{LanDiscovery.addresses().map{it.address}.toSet()}.getOrDefault(emptySet());val allowed=targets.toSet()
        // Many threads only wait for answers; two jobs per device run side by side.
        val exe=Executors.newFixedThreadPool(32);pool=exe
        val found=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val webSeen=java.util.Collections.synchronizedSet(mutableSetOf<String>())
        val jobs=java.util.concurrent.atomic.AtomicInteger();val finished=java.util.concurrent.atomic.AtomicInteger();val listening=java.util.concurrent.atomic.AtomicInteger()
        var swept=0f;var sweepDone=false
        fun ui(action:()->Unit)=activity.runOnUiThread{if(gen==generation)action()}
        fun update(){
            val done=sweepDone&&finished.get()>=jobs.get();val seconds=(android.os.SystemClock.elapsedRealtime()-began+500)/1000
            bar?.progress=(swept*650+350*finished.get()/maxOf(1,jobs.get())*swept).toInt()
            if(done&&!scanCompleted){scanCompleted=true;bar?.visibility=View.GONE}
            status?.text=when{!done->if(sweepDone)"Identific ${jobs.get()-finished.get()} răspunsuri…" else "Caut dispozitive… ${hosts.size} găsite"
                listening.get()>0->"Scanare terminată • mai ascult câteva secunde numele anunțate";else->"Gata în $seconds s • ${hosts.size} dispozitive"}
            if(done&&listening.get()<=0&&scanning){scanning=false;scanButton?.text="Scanează din nou";learn()}
            showSummary()
        }
        fun web(ip:String,port:Int)=if(webSeen.add("$ip:$port"))DeviceDiscovery.httpInfo(ip,port) else null
        fun give(e:ServiceEvidence?){if(e!=null)ui{addEvidence(e);showHost(e.ip)}}
        fun job(work:()->Unit){jobs.incrementAndGet();runCatching{exe.execute{try{work()}catch(_:Exception){}finally{finished.incrementAndGet();ui{update()}}}}.onFailure{finished.incrementAndGet()}}
        fun examine(ip:String,reach:String){
            if(!found.add(ip))return
            ui{val old=hosts[ip];hosts[ip]=if(old==null)FoundHost(ip,reach,emptyList()) else old.copy(reachability=if(reach.startsWith("Descoperit"))old.reachability else reach);showHost(ip);update()}
            if(ip in own){give(ServiceEvidence(ip,"Telefon local",Build.MODEL,"Android "+Build.VERSION.RELEASE,manufacturer=Build.MANUFACTURER,model=Build.MODEL,hostName=Build.MODEL));return}
            if(ports.isNotEmpty())job{
                val r=LanDiscovery.probe(ip,ports,700)
                if(r!=null){
                    ui{val old=hosts[ip];hosts[ip]=r.copy(ports=(old?.ports.orEmpty()+r.ports).distinct().sorted());showHost(ip)}
                    if(22 in r.ports)give(NetworkIdentity.ssh(ip))
                    r.ports.forEach{port->if(!Thread.currentThread().isInterrupted)give(when(port){in DeviceDiscovery.webPorts->web(ip,port);554,8554->DeviceDiscovery.rtsp(ip,port);else->null})}
                    if(80 in r.ports)give(IoTIdentity.shelly(ip))
                    if(discover){WebIdentity.read(ip,r.ports).forEach{give(it)};r.ports.filter{it in setOf(443,8443,8006)}.take(2).forEach{give(WebIdentity.tls(ip,it))}}
                }
            }
            if(discover)job{
                give(NetworkIdentity.netbios(ip));give(NetworkIdentity.reverse(ip,resolvers))
                QuietDevices.ask(ip).forEach{give(it);if(it.source=="SSDP"&&it.url.isNotBlank())describe(it,::give)}
                give(QuietDevices.ping(ip))
            }
        }
        if(gateway!=null&&gateway in allowed){give(ServiceEvidence(gateway,"Gateway","Ruta implicită IPv4", "Gateway indicat de Android"));examine(gateway,"Descoperit prin rută")}
        own.filter{it in allowed}.forEach{examine(it,"Telefonul meu")}
        runCatching{detailPool.execute{
            ModelNames.load(activity)
            val db=runCatching{IdentityDatabases.oui(activity)}.getOrNull()
            ui{vendorDb=db;hosts.keys.toList().forEach{enrichVendor(it);showHost(it)}}
        }}
        fun arp():List<ServiceEvidence> = if(Build.VERSION.SDK_INT<=28)runCatching{
            File("/proc/net/arp").useLines{NetworkIdentity.arpRows(it)}.filter{it.ip in allowed}
        }.getOrDefault(emptyList())else emptyList()
        if(discover){
            // A device may announce itself although it answers no connection attempt.
            val emit:(ServiceEvidence)->Unit={ev->give(ev);examine(ev.ip,"Descoperit prin ${ev.source}")
                if(ev.source=="SSDP"&&ev.url.isNotBlank())job{describe(ev,::give)}
                if(ports.isNotEmpty()&&ev.source=="mDNS"){
                    val radio=ev.name.lowercase(java.util.Locale.ROOT).trimEnd('.') in setOf("pi-star","wpsd","rolink","rolinkx","svxlink","mmdvm","zumspot","skybridge")
                    val port=when{
                        ev.detail.contains("_http._tcp",true)&&ev.port in DeviceDiscovery.webPorts->ev.port
                        ev.detail.contains("_https._tcp",true)&&ev.port in setOf(443,8443,8006)->ev.port
                        radio->80
                        else->0
                    }
                    if(port!=0&&"${ev.ip}:$port" !in webSeen)job{give(web(ev.ip,port))}
                }
            }
            val mine=own.firstOrNull{it in allowed}
            fun listen(work:()->Unit){listening.incrementAndGet();runCatching{exe.execute{try{work()}catch(_:Exception){}finally{listening.decrementAndGet();ui{update()}}}}.onFailure{listening.decrementAndGet()}}
            mdns=MdnsDiscovery(activity,allowed,emit).also{runCatching{it.start()}}
            listen{DeviceDiscovery.multicast(allowed,mine,emit)}
            listen{MdnsWire.discover(allowed,mine,{found.toList()},emit,12000)}
            listen{IoTIdentity.discover(allowed,mine,emit)}
            listen{QuietDevices.listenTuya(allowed,12000,emit)}
        }
        mdnsThread=Thread{runCatching{
            val stop={gen!=generation||Thread.currentThread().isInterrupted}
            var left=targets.filter{it !in own};var quiet=left.toSet();val total=maxOf(1,left.size)
            // One port at a time keeps "unused address" and "ignores us" apart; the second round catches devices that were asleep.
            for((round,port) in listOf(80,443).withIndex()){
                if(stop()||left.isEmpty())break
                val r=LanSweep.run(left,intArrayOf(port),3400,stop=stop,progress={n->ui{swept=(round+n.toFloat()/total).coerceAtMost(round+1f)/2;update()}}){ip,a->examine(ip,if(a==LanSweep.Answer.OPEN)"TCP activ" else "TCP refuzat")}
                left=left.filter{it !in r.alive};quiet=if(r.silenceMeansPresent)quiet.intersect(r.silent) else emptySet()
                // Through a VPN or another router nothing is reported unused, so the quiet addresses get a ping instead.
                if(round==1&&!r.silenceMeansPresent)r.silent.forEach{ip->job{if(!stop()&&runCatching{java.net.InetAddress.getByName(ip).isReachable(900)}.getOrDefault(false))examine(ip,"reachability")}}
            }
            if(!stop())quiet.forEach{examine(it,LanDiscovery.PRESENT)}
            ui{arp().forEach{addEvidence(it);showHost(it.ip)};swept=1f;sweepDone=true;update()}
        }.onFailure{ui{sweepDone=true;swept=1f;update()}}}.apply{isDaemon=true;name="lan-sweep"}.also{it.start()}
    }
    private val described=java.util.Collections.synchronizedSet(HashSet<String>())
    private fun describe(ev:ServiceEvidence,give:(ServiceEvidence?)->Unit){if(described.size<200&&described.add("$generation ${ev.url}"))give(DeviceDiscovery.description(ev))}
    private fun historyDialog(){
        if(scanSite.isBlank()||scanScope.isBlank()){AlertDialog.Builder(activity).setTitle("Istoric pe locație").setMessage("Introdu un nume de locație și pornește scanarea, pentru a nu amesteca rețele cu același interval IP.").setPositiveButton("OK",null).show();return}
        val key=scanSite+"|"+scanScope
        val old=NetworkHistory.decode(savedHistory.getString(key,"[]").orEmpty())
        val current=hosts.values.map{h->val p=DeviceDiscovery.profile(h,evidence[h.address].orEmpty());NetworkHistory.Device(h.address,p.mac,p.name,p.kind)}
        val comparison=old.lastOrNull()?.let{snap->
            val d=NetworkHistory.diff(snap.devices,current)
            buildString{
                append("Ultima salvare: "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snap.time))+" · "+snap.devices.size+" dispozitive\n")
                append("IP-uri noi: "+d.added.size+"; neobservate acum: "+d.missing.size+"; MAC diferit: "+d.changed.size+"; mutări candidate: "+d.moved.size+"\n")
                d.added.take(30).forEach{append("\n+ "+it.ip+" • "+it.name.ifBlank{it.kind})}
                d.missing.take(30).forEach{append("\n− "+it.ip+" • "+it.name.ifBlank{it.kind})}
                d.changed.take(20).forEach{append("\nMAC diferit "+it.first.ip+" • "+it.first.mac+" → "+it.second.mac)}
                d.moved.take(20).forEach{append("\nMAC comun • "+it.first.ip+" → "+it.second.ip)}
            }
        }?:"Nu există o scanare salvată pentru această locație."
        AlertDialog.Builder(activity).setTitle("$scanSite • $scanScope")
            .setMessage(comparison+"\n\nInstantanee locale: "+old.size+" / 8. Lipsa unui răspuns nu dovedește deconectarea. Nu se atribuie automat identități după IP. "+(if(scanCompleted)"Scanare TCP terminată." else "Scanare nefinalizată; salvarea este inactivă."))
            .setNegativeButton("Închide",null)
            .setNeutralButton("Vezi istoricul"){_,_->val lines=old.reversed().map{snap->java.text.DateFormat.getDateTimeInstance().format(java.util.Date(snap.time))+" • "+snap.devices.size+" dispozitive"}
                AlertDialog.Builder(activity).setTitle("Instantanee").setItems(lines.toTypedArray()){_,n->val snap=old.reversed()[n];AlertDialog.Builder(activity).setTitle(lines[n]).setMessage(snap.devices.joinToString("\n"){it.ip+" • "+it.name.ifBlank{it.kind}+" • "+it.mac}).setPositiveButton("Închide",null).show()}.setPositiveButton("Închide",null).show()}
            .apply{if(scanCompleted)setPositiveButton("Salvează acum"){_,_->savedHistory.edit().putString(key,NetworkHistory.encode(old+NetworkHistory.Snapshot(System.currentTimeMillis(),current))).apply();status?.text="Instantaneu salvat local • ${current.size} dispozitive"}}
            .show()
    }
    private fun enrichVendor(ip:String){
        val list=evidence[ip]?:return
        val db=vendorDb?:return
        val macs=list.filter{it.source!="MAC/OUI"}.mapNotNull{NetworkIdentity.mac(it.mac)}.distinct()
        for(mac in macs){
            val vendor=if(NetworkIdentity.localMac(mac))"MAC local / posibil randomizat" else db.lookup(mac).orEmpty()
            if(vendor.isNotBlank()&&list.none{it.source=="MAC/OUI"&&it.mac==mac})list.add(ServiceEvidence(ip,"MAC/OUI",vendor,"Furnizorul interfeței, nu modelul dispozitivului",mac=mac))
        }
    }
    private fun addEvidence(ev:ServiceEvidence){
        if(ev.ip !in hosts)hosts[ev.ip]=FoundHost(ev.ip,if(ev.source.endsWith("inventory"))"Inventar importat; online neconfirmat" else "Descoperit prin ${ev.source}",emptyList())
        val list=evidence.getOrPut(ev.ip){mutableListOf()};if(ev !in list&&list.size<140)list.add(ev)
        enrichVendor(ev.ip)
    }
    // Labels are explicitly local notes, not network evidence. A chosen site separates identical CIDRs.
    private val unsavedLabels=hashMapOf<String,String>()
    private fun labelKey(ip:String,p:DeviceProfile):String{
        val identity=if(p.mac.isNotBlank())"mac:"+p.mac else if(p.name.isNotBlank())"name:"+p.name.lowercase(java.util.Locale.ROOT) else "ip:"+ip
        return "$scanSite|$scanScope|$identity"
    }
    private fun savedRecord(ip:String,p:DeviceProfile)=managed.find(ip,networkKey(),scanSite,p.mac)
    private fun label(ip:String,p:DeviceProfile):String{
        val record=savedRecord(ip,p)
        if(record!=null)return record.name.ifBlank{record.observedName}
        val k=labelKey(ip,p)
        return if(scanSite.isBlank())unsavedLabels[k].orEmpty() else savedLabels.getString(k,"").orEmpty()
    }
    private fun manualKind(ip:String,p:DeviceProfile):String{
        val record=savedRecord(ip,p)
        if(record!=null)return ManagedDeviceRegistry.suggestedKind(record.name,record.kind,record.url)
        val k=labelKey(ip,p)+"|kind"
        return if(scanSite.isBlank())unsavedLabels[k].orEmpty() else savedLabels.getString(k,"").orEmpty()
    }
    private fun editLabel(ip:String,p:DeviceProfile,favorite:Boolean?=null){
        val host=hosts[ip]?:return
        val ev=evidence[ip].orEmpty()
        val record=savedRecord(ip,p)
        val name=DeviceCards.title(p,ev,label(ip,p),ip)
        val kind=manualKind(ip,p).ifBlank{record?.observedProduct?.takeIf{it.isNotBlank()}?.let{"Nod radio $it"}?:p.kind}
        val urls=DeviceCards.webUrls(host,ev)
        managed.edit(existing=record,name=name,kind=kind,url=record?.url?:urls.firstOrNull().orEmpty(),site=scanSite,
            boundIp=ip,network=networkKey(),mac=p.mac,favorite=favorite?:record?.favorite?:false,
            onChanged={refreshSavedCards()})
    }
    private fun filterMatches(ip:String,p:DeviceProfile):Boolean{
        val hay=(listOf(ip,p.name,p.kind,p.manufacturer,p.model,p.mac,p.macVendor,p.os,label(ip,p),manualKind(ip,p),savedRecord(ip,p)?.observedProduct.orEmpty())+p.peripherals+p.radioApps).joinToString(" ").lowercase(java.util.Locale.ROOT)
        if(search.isNotBlank()&&!hay.contains(search.lowercase(java.util.Locale.ROOT)))return false
        val k=manualKind(ip,p).ifBlank{p.kind}.lowercase(java.util.Locale.ROOT)
        return when(category){
            1->listOf("radio","sdr","mmdvm","rolink","wpsd","wires-x","wiresx","digirig","hri-200","fldigi","wsjt","rtl-sdr","meshcore","meshtastic","hamlib","pi-star","svxlink").any{it in hay}
            2->listOf("telefon","tablet","android","iphone","ipad").any{it in k}
            3->listOf("calculator","server","mini-computer","sbc","nas").any{it in k}
            4->listOf("router","gateway","priz","senzor","hub","camer","imprimant","multimedia","iot","televizor","contor","releu").any{it in k}
            5->p.confidence=="Necunoscută"
            6->ip in fresh
            7->mine(ip,p)
            else->true
        }
    }
    private fun refilter(){for((ip,c) in cards){val host=hosts[ip]?:continue;c.visibility=if(filterMatches(ip,DeviceDiscovery.profile(host,evidence[ip].orEmpty())))View.VISIBLE else View.GONE}}
    /** What the host offers, in plain words. */
    private fun services(ev:List<ServiceEvidence>,host:FoundHost)=(ev.filter{it.source=="mDNS"}.mapNotNull{Regex("_([a-z0-9-]+)\\._(?:tcp|udp)").find(it.detail)?.groupValues?.get(1)}.map{DeviceDiscovery.serviceNames[it]?:it}+host.ports.mapNotNull{DeviceDiscovery.portNames[it]}).distinct().take(14).joinToString()
    private val order=hashMapOf<String,Long>()
    private fun showHost(ip:String){
        val host=hosts[ip]?:return;onCount(hosts.size,scanScope);val ev=evidence[ip].orEmpty();val profile=DeviceDiscovery.profile(host,ev)
        val c=cards[ip]?:run{
            val parent=output?:return
            val item=ui.card(parent,ip).apply{tag="net:host:$ip"}
            cards[ip]=item;item
        }
        // My devices, then new ones, then the rest; numerical IPv4 order inside each group, independent of discovery timing.
        run{val parent=output?:return@run;val rank=(if(mine(ip,profile))0L else if(ip in fresh)1L else 2L).shl(33)+(LanDiscovery.ipValue(ip)?:0xffffffffL);order[ip]=rank
            val idx=cards.keys.count{it!=ip&&(order[it]?:Long.MAX_VALUE)<rank};if(parent.indexOfChild(c)!=idx){val lp=c.layoutParams;parent.removeView(c);parent.addView(c,idx.coerceAtMost(parent.childCount),lp)}}
        c.removeAllViews()
        val alias=label(ip,profile)
        val manualKind=manualKind(ip,profile)
        val title=DeviceCards.title(profile,ev,alias,ip)
        val record=savedRecord(ip,profile)
        val displayKind=manualKind.ifBlank{record?.observedProduct?.takeIf{it.isNotBlank()}?.let{"Nod radio $it"}?:profile.kind}
        val radio=ev.firstOrNull{it.deviceType in setOf("RoLink Spot","RoLinkX","SvxLink")}
        val subtitle=listOf(radio?.metrics?.get("Platformă")?:record?.observedFields?.get("Platformă").orEmpty(),displayKind.takeIf{profile.confidence!="Necunoscută"||manualKind.isNotBlank()||record!=null}?:"Încă neidentificat",profile.os).filter{it.isNotBlank()&&it!=title}.distinct().joinToString(" • ")
        val state=when{
            host.reachability=="Fără răspuns la ultima verificare"->"Neobservat la ultima verificare"
            host.reachability.contains("inventar",true)||host.reachability.contains("Router inventory",true)->"Din inventar, neconfirmat acum"
            host.reachability in setOf("TCP activ","TCP refuzat","reachability","NetBIOS activ")->"Online"
            host.reachability=="Telefonul meu"->"Acest telefon"
            host.reachability==LanDiscovery.PRESENT->"Conectat, dar tăcut"
            else->host.reachability
        }
        val open=ip in expanded
        val latency=ev.lastOrNull{it.source=="Ping"}?.detail.orEmpty()
        val row=look.row(c,DeviceCards.icon(displayKind),(if(mine(ip,profile))"✓ " else "")+title,subtitle,listOf((if(ip in fresh)"NOU" else ""),ip.takeIf{it !in title}.orEmpty(),state).filter{it.isNotBlank()}.joinToString(" • "),null,open){if(!expanded.add(ip))expanded.remove(ip);showHost(ip)}
        row.setOnLongClickListener{editLabel(ip,profile);true}
        c.visibility=if(filterMatches(ip,profile))View.VISIBLE else View.GONE
        if(!open)return
        fun line(label:String,value:String){
            if(value.isBlank())return
            val l=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.TOP}
            l.addView(ui.text(label,13f),LinearLayout.LayoutParams(0,-2,0.42f))
            l.addView(ui.text(value,14f,true).apply{gravity=android.view.Gravity.END;setTextIsSelectable(true)},LinearLayout.LayoutParams(0,-2,0.58f))
            ui.put(c,l,6)
        }
        if(profile.confidence in setOf("Necunoscută","Scăzută")&&alias.isBlank())look.note(c,DeviceExplain.unknown(host,ev))
        line("Adresă IP",ip);known.since(item(ip))?.let{line("Văzut prima dată",java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",java.util.Locale.ROOT).format(java.util.Date(it)))};line("Nume în rețea",profile.name.ifBlank{record?.observedHost.orEmpty()});line("Producător",profile.manufacturer)
        if(radio==null)line("Model",profile.model);line("Timp de răspuns",latency)
        val metrics=linkedMapOf<String,String>();ev.forEach{metrics.putAll(it.metrics)}
        val cachedRadio=radio==null&&record?.observedAt?.let{it>0}==true
        if(cachedRadio)record?.observedFields?.let{fields->fields.forEach{(key,value)->metrics.putIfAbsent(key,value)}}
        val highlight=setOf("Temperatură CPU","Încărcare sistem","Putere","Energie","Tensiune","Curent","Temperatură","Umiditate")
        metrics.filterKeys{it !in highlight&&it!="Platformă"}.forEach{(k,v)->line(k,v)}
        metrics.filterKeys{it in highlight}.entries.chunked(2).forEach{pair->
            val tiles=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL}
            pair.forEachIndexed{i,e->
                val tile=ui.col().apply{background=ui.shape(ui.bg,12);setPadding(ui.dp(11),ui.dp(10),ui.dp(11),ui.dp(8))}
                ui.put(tile,ui.text(e.key,12f),3);ui.put(tile,ui.text(e.value,20f,true),0)
                tiles.addView(tile,LinearLayout.LayoutParams(0,-2,1f).apply{if(i==0&&pair.size>1)rightMargin=ui.dp(8)})
            };ui.put(c,tiles,8)
        }
        line("Siguranța identificării",when{manualKind.isNotBlank()->"Tip editat manual • automat: "+profile.confidence;cachedRadio->"Dashboard salvat • date istorice";else->profile.confidence})
        if(metrics.isNotEmpty())ui.put(c,ui.text(if(cachedRadio)"Date RoLink salvate la "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record!!.observedAt))+" • nu sunt live" else "Date din răspunsuri observate • "+(refreshTimes[ip]?.let{java.text.DateFormat.getTimeInstance().format(java.util.Date(it))}?:"scanarea curentă"),11f),5)
        val urls=DeviceCards.webUrls(host,ev)
        val savedUrl=record?.url.orEmpty()
        if(savedUrl.isNotBlank())line("Administrare",savedUrl)
        if(savedUrl.isNotBlank()||urls.isNotEmpty())ui.put(c,ui.button("⚙  Administrare "+if(DeviceCards.icon(displayKind)=="radio")"nod" else "web"){
            if(savedUrl.isNotBlank())managed.open(record!!) else chooseAdmin(ip,title,displayKind,urls)
        },6)
        if(profile.kind.contains("Camer",true)||host.ports.any{it==554||it==8554})ui.put(c,ui.button("Video / profiluri RTSP și ONVIF"){details(ip)},6)
        val actions=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(ui.button(if(mine(ip,profile))"Redenumește" else "Este al meu • dă-i un nume"){editLabel(ip,profile)},LinearLayout.LayoutParams(0,-2,1f))
        actions.addView(ui.button(if(ip in refreshing)"Verific…" else "Actualizează"){refreshHost(ip,true)},LinearLayout.LayoutParams(0,-2,1f))
        ui.put(c,actions,5)
        run{
            line("MAC",profile.mac);line("Furnizor MAC",profile.macVendor);line("Sistem",profile.os);line("TCP",host.ports.joinToString().ifBlank{"neconfirmate"})
            line("Servicii",services(ev,host))
            if(profile.radioApps.isNotEmpty())line("Aplicații",profile.radioApps.joinToString())
            if(profile.peripherals.isNotEmpty())line("USB",profile.peripherals.take(6).joinToString())
            profile.reasons.firstOrNull()?.let{ui.put(c,ui.text(it,12f),4)}
            ui.put(c,ui.button(if(record?.favorite==true)"★ Favorit salvat" else "☆ Adaugă la favorite"){editLabel(ip,profile,true)},5)
            ui.put(c,ui.button(if(watched==ip)"Oprește monitorizarea" else "Monitorizează acest IP la 30 s"){
                handler.removeCallbacks(tick);watched=if(watched==ip)null else ip
                if(watched!=null)handler.post(tick)
                cards.keys.toList().forEach{showHost(it)}
            },5)
            val behind=BehindHost.parse(savedBehind.getString(networkKey()+"|"+ip,"").orEmpty())
            if(behind.isNotEmpty())line("În spatele lui (listă importată)",behind.take(40).joinToString("\n"){it.ip+" • "+(vendorDb?.lookup(it.mac)?.takeIf{v->v.isNotBlank()}?:it.mac)})
            ui.put(c,ui.button("Ce aparate ies în rețea prin el"){behindDialog(ip)}.apply{tag="net:behind"},5)
            ui.put(c,ui.button("Detalii, identificare și control"){details(ip)},0)
        }
    }
    private val savedBehind=activity.getSharedPreferences("network-behind-v1",Context.MODE_PRIVATE)
    /** A computer that shares its connection hides the devices behind it; only that computer can list them. */
    private fun behindDialog(ip:String){val box=ui.col().apply{setPadding(ui.dp(20),ui.dp(8),ui.dp(20),0)};val key=networkKey()+"|"+ip
        ui.put(box,ui.text("Un PC, un router sau o mașină virtuală poate da internet altor aparate. Din telefon se vede numai el; lista o știe doar acel calculator.\n\nPe calculatorul $ip deschide:\n• Windows: Command Prompt → arp -a\n• macOS: Terminal → arp -a\n• Linux: terminal → ip neigh\n\nCopiază tot textul și lipește-l aici.",14f),6)
        val e=EditText(activity).apply{minLines=5;gravity=android.view.Gravity.TOP;typeface=android.graphics.Typeface.MONOSPACE;textSize=12f;inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;setHorizontallyScrolling(true)};ui.put(box,e)
        AlertDialog.Builder(activity).setTitle("Aparate în spatele lui $ip").setView(ScrollView(activity).apply{addView(box)}).setNegativeButton("Renunță",null).setNeutralButton("Șterge lista"){_,_->savedBehind.edit().remove(key).apply();showHost(ip)}
            .setPositiveButton("Citește"){_,_->val scanned=runCatching{LanDiscovery.targets(scanScope).toSet()}.getOrDefault(emptySet());val(l,near)=BehindHost.split(BehindHost.parse(e.text.toString()),scanned,ip)
                savedBehind.edit().putString(key,BehindHost.encode(l)).apply();near.filter{it.ip in hosts}.forEach{addEvidence(ServiceEvidence(it.ip,"PC inventory","","Din lista calculatorului $ip",mac=it.mac))};hosts.keys.toList().forEach{showHost(it)}
                AlertDialog.Builder(activity).setTitle("Listă citită").setMessage(if(l.isEmpty()&&near.isEmpty())"Nu am găsit adrese în text." else "${l.size} aparate în spatele lui $ip."+(if(near.isEmpty())"" else "\n${near.size} sunt în rețeaua scanată; am folosit adresele lor MAC pentru identificare.")).setPositiveButton("OK",null).show()}.show()}
    private fun chooseAdmin(ip:String,name:String,kind:String,urls:List<String>){
        fun open(u:String){val p=hosts[ip]?.let{DeviceDiscovery.profile(it,evidence[ip].orEmpty())};managed.open(ManagedDevice("","", "",u,scanSite,ip,networkKey(),p?.mac.orEmpty(),false))}
        if(urls.size==1){open(urls.first());return}
        AlertDialog.Builder(activity).setTitle("Interfață • $ip").setItems(urls.toTypedArray()){_,n->open(urls[n])}.setNegativeButton("Renunță",null).show()
    }
    private fun refreshHost(ip:String,manual:Boolean){
        val host=hosts[ip]?:return
        if(!refreshing.add(ip))return
        val gen=generation
        if(detailPool.isShutdown)detailPool=Executors.newFixedThreadPool(3)
        val old=evidence[ip].orEmpty().toList()
        showHost(ip)
        detailPool.execute{
            val found=LanDiscovery.probe(ip,(host.ports+listOf(22,80,443,554,8123)).distinct().toIntArray(),300)
            val rows=mutableListOf<ServiceEvidence>()
            found?.ports?.filter{it in DeviceDiscovery.webPorts}?.forEach{port->DeviceDiscovery.httpInfo(ip,port)?.let{rows.add(it)}}
            if(found?.ports?.contains(80)==true)IoTIdentity.shelly(ip)?.let{rows.add(it)}
            if(found!=null)rows.addAll(WebIdentity.read(ip,found.ports))
            activity.runOnUiThread{
                if(gen!=generation)return@runOnUiThread
                refreshing.remove(ip)
                hosts[ip]=found?:host.copy(reachability="Fără răspuns la ultima verificare")
                // Replace observations only after a new successful fetch; remove stale live metrics when unavailable.
                val keep=old.filter{it.source!="HTTP"&&it.source!="Shelly"&&it.source!="Shelly Status"&&it.source!="Identitate web"}
                val identity=if(rows.none{it.source=="HTTP"})old.filter{it.source=="HTTP"}.map{it.copy(metrics=emptyMap())} else emptyList()
                evidence[ip]=(keep+identity+rows).distinct().toMutableList()
                refreshTimes[ip]=System.currentTimeMillis();enrichVendor(ip);showHost(ip);showSummary()
                if(manual)Notice.makeText(activity,if(found==null)"Fără răspuns; nu dovedește deconectarea" else "Actualizat $ip",Notice.LENGTH_SHORT).show()
            }
        }
    }
    private fun routerDialog(gateway:String?){
        if(scanScope.isBlank()){status?.text="Scanează întâi subrețeaua";return}
        val content=ui.col();val mode=Spinner(activity).apply{adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,listOf("Export local JSON/CSV (GET)","OpenWrt uhttpd ubus (HTTPS)"))};ui.put(content,mode)
        val url=EditText(activity).apply{hint="URL export / https://IP/ubus";setSingleLine();gateway?.let{setText("https://"+it+"/ubus")}};ui.put(content,url)
        val user=EditText(activity).apply{hint="Utilizator OpenWrt (opțional pentru export)";setSingleLine()};ui.put(content,user)
        val pass=EditText(activity).apply{hint="Parolă proprie OpenWrt";inputType=129;setSingleLine()};ui.put(content,pass)
        ui.put(content,ui.text("Doar citire. Export: ip,mac,hostname sau JSON clients/devices/dhcp_leases. OpenWrt: cont cu ACL luci-rpc getDHCPLeases; certificat HTTPS valid, fără dezactivarea verificării. Deco: import export sau corelare HA, nu API proprietar direct."))
        AlertDialog.Builder(activity).setTitle("Inventar router propriu").setView(content).setNegativeButton("Renunță",null).setPositiveButton("Citește"){_,_->
            val source=url.text.toString();val u=user.text.toString();val p=pass.text.toString();pass.text.clear();val openWrt=mode.selectedItemPosition==1
            val allowed=LanDiscovery.targets(scanScope).toSet();val gen=generation
            if(detailPool.isShutdown)detailPool=Executors.newFixedThreadPool(3);status?.text="Citesc inventarul routerului…"
            detailPool.execute{
                val r=runCatching{if(openWrt)RouterRead.openWrt(source,u,p,allowed)else RouterRead.readExport(source,allowed)}
                activity.runOnUiThread{if(gen==generation)r.onSuccess{entries->
                    var added=0;var conflict=0
                    for((ip,items) in entries.groupBy{it.ip}){
                        val observed=evidence[ip].orEmpty().filter{!it.source.endsWith("inventory")&&it.source!="MAC/OUI"}.mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
                        val given=items.mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
                        if(observed.isNotEmpty()&&given.isNotEmpty()&&observed.intersect(given).isEmpty())conflict++ else {items.forEach{addEvidence(it)};showHost(ip);added++}
                    }
                    status?.text="Router: $added dispozitive corelate; $conflict conflicte MAC. Lease DHCP nu confirmă că sunt online."
                }.onFailure{status?.text="Citire refuzată/eșuată: "+it.message}}
            }
        }.show()
    }
    private fun chooseInventory(){
        if(scanScope.isBlank()){Notice.makeText(activity,"Scanează întâi subrețeaua dorită.",Notice.LENGTH_LONG).show();return}
        AlertDialog.Builder(activity).setTitle("Import inventar local")
            .setMessage("Inventar PC: rulează utilitarul Radio & IoT pe PC/Linux și importă radioiot-host.tsv. Listă router: CSV cu antet ip,mac,hostname. Se adaugă ca informații importate, NU ca răspuns live. Nu se transmit date în afara telefonului.")
            .setNegativeButton("Renunță",null).setPositiveButton("Selectează fișier"){_,_->
                activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},IMPORT_REQUEST)
            }.show()
    }
    fun fileResult(result:Int,data:Intent?){
        val uri=data?.data?:return;if(result!=Activity.RESULT_OK||scanScope.isBlank())return
        val allowed=LanDiscovery.targets(scanScope).toSet()
        val gen=generation;if(detailPool.isShutdown)detailPool=Executors.newFixedThreadPool(3)
        detailPool.execute{
            val resultData=runCatching{
                val text=activity.contentResolver.openInputStream(uri)?.use{input->
                    val out=ByteArrayOutputStream();val b=ByteArray(8192)
                    while(true){val n=input.read(b);if(n<0)break;if(n==0)continue;require(out.size()+n<=512000){"Fișier prea mare"};out.write(b,0,n)}
                    out.toString("UTF-8")
                }?:error("Fișier indisponibil")
                if(text.trimStart('﻿').startsWith("RADIOIOT-HOSTS/1"))HostInventory.parse(text,allowed) else if(text.trimStart().startsWith("{")||text.trimStart().startsWith("["))RouterRead.parseJson(text,allowed) else HostInventory.parseRouter(text,allowed)
            }
            activity.runOnUiThread{if(gen==generation){
                resultData.onSuccess{entries->
                    var conflicts=0;var added=0
                    for((ip,items) in entries.groupBy{it.ip}){
                        val liveMacs=evidence[ip].orEmpty().filter{!it.source.endsWith("inventory")&&it.source!="MAC/OUI"}.mapNotNull{NetworkIdentity.mac(it.mac)}.distinct()
                        val given=items.mapNotNull{NetworkIdentity.mac(it.mac)}.distinct()
                        if(liveMacs.isNotEmpty()&&given.isNotEmpty()&&liveMacs.none{it in given}){conflicts++;continue}
                        items.forEach{addEvidence(it)};showHost(ip);added++
                    }
                    Notice.makeText(activity,"Inventar importat: $added dispozitive"+if(conflicts>0)" • $conflicts IP-uri cu MAC nepotrivit, omise" else "",Notice.LENGTH_LONG).show()
                }.onFailure{Notice.makeText(activity,"Import: "+it.message,Notice.LENGTH_LONG).show()}
            }}
        }
    }
    private fun launch(uri:String){runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(uri)))}.onFailure{Notice.makeText(activity,"Nu există aplicație pentru acest URL",Notice.LENGTH_LONG).show()}}
    private fun copy(s:String){(activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("RadioIoT",s));Notice.makeText(activity,"Copiat",Notice.LENGTH_SHORT).show()}
    private fun details(ip:String){
        val host=hosts[ip]?:return;val ev=evidence[ip].orEmpty().toList();val p=DeviceDiscovery.profile(host,ev)
        val content=ui.col().apply{setPadding(ui.dp(16),ui.dp(8),ui.dp(16),ui.dp(8))}
        ui.put(content,ui.text(p.kind,20f,true))
        ui.put(content,ui.text("Producător: "+p.manufacturer.ifBlank{"Necunoscut"}+"\nModel: "+p.model.ifBlank{"Neidentificat"}+"\nÎncredere: "+p.confidence,15f))
        if(p.name.isNotBlank())ui.put(content,ui.text("Nume: "+p.name,15f))
        if(p.os.isNotBlank())ui.put(content,ui.text("Sistem: "+p.os,14f))
        if(p.mac.isNotBlank())ui.put(content,ui.text("MAC: "+p.mac+" • "+p.macVendor.ifBlank{"Furnizor neidentificat"},14f))
        if(p.peripherals.isNotEmpty())ui.put(content,ui.text("USB conectate conform inventarului importat:\n"+p.peripherals.joinToString("\n"),14f))
        if(p.radioApps.isNotEmpty())ui.put(content,ui.text("Aplicații radio conform inventarului:\n"+p.radioApps.joinToString("\n"),14f))
        ui.put(content,ui.button("Etichetă proprie / redenumește"){editLabel(ip,p)})
        ui.put(content,ui.button("Adaugă în inventar"){onInventory(label(ip,p).ifBlank{p.name.ifBlank{p.model.ifBlank{p.kind}}},p.kind,ip,"MAC: "+p.mac+" • TCP: "+host.ports.joinToString()+" • "+p.confidence)})
        p.reasons.forEach{ui.put(content,ui.text("✓ "+it,13f))}
        if(p.evidence.isNotEmpty())ui.put(content,ui.button("Răspunsuri tehnice ("+p.evidence.size+")"){
            val raw=ui.text(p.evidence.joinToString("\n\n"),13f).apply{setTextIsSelectable(true);setPadding(ui.dp(16),ui.dp(10),ui.dp(16),ui.dp(10))}
            AlertDialog.Builder(activity).setTitle("Dovezi • "+ip).setView(ScrollView(activity).apply{addView(raw)}).setPositiveButton("Închide",null).show()
        })
        p.actions.forEach{ui.put(content,ui.text("• $it",14f))}
        val log=ui.text("",13f);ui.put(content,log)
        val gen=generation
        fun work(action:()->String){if(detailPool.isShutdown)detailPool=Executors.newFixedThreadPool(3);log.text="Verific…";detailPool.execute{val r=runCatching{action()}.getOrElse{it.message?:"Eroare"};activity.runOnUiThread{if(gen==generation)log.text=r}}}
        ui.put(content,ui.button("Copiază IP"){copy(ip)})
        ui.put(content,ui.button("Ping / latență (3 încercări)"){work{
            (1..3).joinToString("\n"){val t=System.nanoTime();val r=java.net.InetAddress.getByName(ip).isReachable(1000);"#$it ${if(r)"${(System.nanoTime()-t)/1000000} ms (reachability)" else "fără răspuns"}"}
        }})
        val web=(host.ports.filter{it in DeviceDiscovery.webPorts}.map{"${if(it==443||it==8443||it==8006)"https" else "http"}://$ip:$it/"}+ev.filter{it.source=="HTTP"}.map{it.url}).distinct()
        val custom=savedRecord(ip,p);if(custom?.url?.isNotBlank()==true)ui.put(content,ui.button("Administrare salvată • "+custom.url){managed.open(custom)})
        web.mapNotNull{DeviceCards.safeEndpoint(it)}.distinct().forEach{u->ui.put(content,ui.button("Administrare $u"){managed.open(ManagedDevice("","","",u,scanSite,ip,networkKey(),p.mac,false))})}
        val ssdp=ev.filter{it.source=="SSDP"&&it.url.isNotBlank()}
        if(ssdp.isNotEmpty())ui.put(content,ui.button("Citește descrierea UPnP (model / producător)"){work{
            val items=ssdp.distinctBy{it.url}.take(4).mapNotNull{DeviceDiscovery.description(it)}
            activity.runOnUiThread{if(gen==generation){items.forEach{addEvidence(it)};showHost(ip)}}
            items.joinToString("\n"){it.name+" • "+it.detail}.ifBlank{"Descriere indisponibilă"}
        }})
        val onvif=ev.firstOrNull{it.source=="ONVIF"&&it.url.isNotBlank()}
        if(onvif!=null){
            val credentials=ui.col()
            val user=EditText(activity).apply{hint="Utilizator ONVIF (opțional)";setSingleLine(true)}
            val pass=EditText(activity).apply{hint="Parolă ONVIF";inputType=android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD;setSingleLine(true)}
            ui.put(credentials,user);ui.put(credentials,pass)
            ui.put(content,ui.button("ONVIF • model, firmware, profiluri și URL video"){
                (credentials.parent as? android.view.ViewGroup)?.removeView(credentials)
                AlertDialog.Builder(activity).setTitle("Citire ONVIF • fără schimbări").setMessage("Folosește contul propriu, opțional. WS-Security UsernameToken; rețeaua HTTP nu este criptată.").setView(credentials).setNegativeButton("Renunță",null).setPositiveButton("Citește"){_,_->
                    val u=user.text.toString();val pw=pass.text.toString();pass.text.clear();work{
                        val found=DeviceDiscovery.onvifDetails(onvif,u,pw)
                        activity.runOnUiThread{if(gen==generation){found.forEach{addEvidence(it)};showHost(ip)}}
                        found.joinToString("\n"){it.name+" • "+it.detail+" "+if(it.source=="ONVIF Stream")it.url else ""}.ifBlank{"Niciun rezultat (autentificare/protocol incompatibil)"}
                    }
                }.show()
            })
        }
        ev.filter{it.source=="ONVIF Stream"}.distinctBy{it.url}.forEach{e->ui.put(content,ui.button("Deschide profil ${e.name}"){launch(e.url)});ui.put(content,ui.button("Copiază URL ${e.name}"){copy(e.url)})}
        if(host.ports.any{it==554||it==8554}||ev.any{it.source.startsWith("ONVIF")||it.source.startsWith("RTSP")}||p.kind.contains("Cameră")){
        val rtspPort=(host.ports.firstOrNull{it==554||it==8554}?:ev.firstOrNull{it.source.startsWith("RTSP")}?.port?:554)
        val path=EditText(activity).apply{hint="Cale RTSP exactă, ex. /stream1";setText("/");setSingleLine(true)}
        val port=EditText(activity).apply{setText(rtspPort.toString());inputType=android.text.InputType.TYPE_CLASS_NUMBER}
        ui.put(content,ui.text("Video • introdu calea documentată a fluxului (fără parole)",14f,true));ui.put(content,port);ui.put(content,path)
        ui.put(content,ui.button("Verifică fluxul prin RTSP DESCRIBE"){
            val po=port.text.toString().toIntOrNull();val pa=path.text.toString()
            if(po !in 1..65535||!pa.startsWith("/")||pa.any{it.isWhitespace()}){log.text="Port/cale invalidă";return@button}
            work{val r=DeviceDiscovery.rtsp(ip,po!!,pa,true)
                if(r!=null)activity.runOnUiThread{if(gen==generation){addEvidence(r);showHost(ip)}}
                r?.let{it.name+"\n"+it.detail}?: "Niciun răspuns RTSP valid"
            }
        })
        ui.put(content,ui.button("Deschide în player video"){val po=port.text.toString().toIntOrNull();val pa=path.text.toString();if(po in 1..65535&&pa.startsWith("/")&&!pa.any{it.isWhitespace()})launch("rtsp://$ip:$po$pa")})
        }
        ui.put(content,ui.button("Copiază raport"){copy("$ip\n${p.kind}\nProducător: ${p.manufacturer}\nModel: ${p.model}\nNume: ${p.name}\nMAC: ${p.mac}\nOUI: ${p.macVendor}\nSistem: ${p.os}\nÎncredere: ${p.confidence}\n"+p.reasons.joinToString("\n")+"\n"+p.evidence.joinToString("\n")+"\n"+p.actions.joinToString("\n"))})
        val scroll=ScrollView(activity).apply{addView(content)}
        AlertDialog.Builder(activity).setTitle("Dispozitiv $ip").setView(scroll).setPositiveButton("Închide",null).show()
    }
}

