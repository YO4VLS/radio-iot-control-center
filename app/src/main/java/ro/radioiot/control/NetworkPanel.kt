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
    fun close(){watched=null;handler.removeCallbacks(tick);refreshing.clear();generation++;pool?.shutdownNow();pool=null;mdns?.close();mdns=null;mdnsThread?.interrupt();mdnsThread=null;detailPool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("Network Scanner",26f,true))
        ui.put(root,ui.button("Actualizează interfețele"){close();cards.clear();root.removeAllViews();render();hosts.keys.toList().forEach{showHost(it)}})
        val addresses=runCatching{LanDiscovery.addresses()}.getOrDefault(emptyList())
        val local=ui.card(root,"Adresele telefonului")
        val cm=activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val phone=runCatching{InterfaceIdentity.phone(cm)}.getOrNull()
        ui.put(local,ui.text("IP telefon: "+(phone?.ip?.let{it+" • "+phone.kind}?:"indisponibil"),19f,true).apply{tag="net:phone";setTextIsSelectable(true)})
        phone?.vpn?.let{ui.put(local,ui.text("IP în VPN: $it",14f).apply{setTextIsSelectable(true)})}
        val props=cm.getLinkProperties(cm.activeNetwork)
        val gateway=props?.routes?.firstOrNull{it.isDefaultRoute&&it.gateway is java.net.Inet4Address}?.gateway?.hostAddress
        if(gateway!=null)ui.put(local,ui.text("Gateway activ: $gateway"))
        props?.dnsServers?.takeIf{it.isNotEmpty()}?.let{ui.put(local,ui.text("DNS: "+it.joinToString{d->d.hostAddress?:"?"},13f))}
        val subnet=EditText(activity).apply{hint="192.168.1.0/24";setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT}
        addresses.groupBy{it.name}.forEach{(name,ips)->
            val info=InterfaceIdentity.describe(cm,name)
            ui.put(local,ui.text(info.label+" • "+name+if(info.default)" • implicită" else "",17f,true))
            ui.put(local,ui.text(info.source+" • gateway "+info.gateway+" • DNS "+info.dns+" • MTU "+(info.mtu?:"—"),12f))
            ips.forEach{a->
                val desc=ui.text("${a.address}/${a.prefix}",14f);desc.setTextIsSelectable(true);ui.put(local,desc,3)
                LanDiscovery.suggested(a)?.let{cidr->
                    if(info.lan||info.label.contains("hotspot posibil"))ui.put(local,ui.button("Selectează $cidr"+if(!info.lan)" (rol neconfirmat)" else ""){subnet.setText(cidr)},3)
                }
            }
        }
        if(addresses.isEmpty())ui.put(local,ui.text("Nicio interfață vizibilă. Pornește Wi-Fi sau hotspotul."))
        val preferred=addresses.firstOrNull{InterfaceIdentity.describe(cm,it.name).lan&&LanDiscovery.suggested(it)!=null}
        preferred?.let{subnet.setText(LanDiscovery.suggested(it))}
        ui.put(local,ui.button("ⓘ Interfețe și rutare"){
            AlertDialog.Builder(activity).setTitle("Interfețe").setMessage("Wi-Fi client este confirmat prin Android, nu doar nume wlan. Hotspotul poate fi ascuns; swlan/ap este numai un indiciu. rmnet nu garantează LTE. VPN poate schimba ruta și DNS. Scanarea folosește ruta Android; nu ocolește VPN. Nu se selectează automat mobil, VPN sau interfețe virtuale.").setPositiveButton("Închide",null).show()
        })
        managedCard=ui.card(root,"Administrare");managedCard?.let{managed.render(it,onChanged={refreshSavedCards()})}
        val scan=ui.card(root,"Descoperă și identifică")
        ui.put(scan,ui.text("Selectează interfața hotspot dacă este vizibilă sau introdu subrețeaua. Scanarea trimite solicitări de descoperire și citire doar către rețeaua locală autorizată.",13f))
        ui.put(scan,subnet)
        val site=EditText(activity).apply{hint="Locație (ex. Acasă, Mini PC, RPi)";setSingleLine(true);setText(savedLabels.getString("last-site",""))}
        ui.put(scan,site)
        val services=CheckBox(activity).apply{text="Porturi TCP uzuale + HTTP, RTSP, SSH și radio";isChecked=true};ui.put(scan,services)
        val discover=CheckBox(activity).apply{text="Descoperire mDNS, NetBIOS, DNS local, SSDP, ONVIF, Tapo/Kasa";isChecked=true};ui.put(scan,discover)
        ui.put(scan,ui.text("Bază offline IEEE, actualizabilă din Baze de date. Android modern poate ascunde MAC-urile; numele/serviciile și inventarul routerului completează identificarea.",12f))
        status=ui.text("Pregătit",14f);ui.put(scan,status!!)
        ui.put(scan,ui.button("Scanează"){val cidr=subnet.text.toString().trim();val mobile=addresses.any{it.name.startsWith("rmnet")&&LanDiscovery.suggested(it)==cidr}
            if(mobile){status?.text="Nu se scanează subrețeaua operatorului mobil.";return@button}
            val targets=try{LanDiscovery.targets(cidr)}catch(e:Exception){status?.text=e.message;return@button}
            AlertDialog.Builder(activity).setTitle("Scanezi $cidr?").setMessage("Până la ${targets.size} adrese private. Verifică dacă rețeaua îți aparține sau ai permisiune.").setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->run{
                scanSite=site.text.toString().trim().take(80);savedLabels.edit().putString("last-site",scanSite).apply()
                val resolvers=props?.dnsServers.orEmpty().mapNotNull{it.hostAddress}.filter{LanDiscovery.ipValue(it)?.let{n->LanDiscovery.privateIp(n)}==true}
                start(targets,if(services.isChecked)DeviceDiscovery.ports else intArrayOf(),discover.isChecked,gateway,cidr,resolvers)
            }}.show()
        })
        ui.put(scan,ui.button("Oprește"){close();status?.text="Oprit • ${hosts.size} dispozitive găsite"})
        ui.put(scan,ui.button("Corelează inventarul HA (L1 / L2)"){
            if(scanScope.isBlank()){status?.text="Scanează întâi subrețeaua.";return@button}
            val allowed=LanDiscovery.targets(scanScope).toSet();val entries=haRows().filter{it.ip in allowed}
            var count=0;var conflict=0
            entries.groupBy{it.ip}.forEach{(ip,items)->
                val observed=evidence[ip].orEmpty().mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
                val imported=items.mapNotNull{NetworkIdentity.mac(it.mac)}.toSet()
                if(observed.isNotEmpty()&&imported.isNotEmpty()&&observed.intersect(imported).isEmpty())conflict++
                else{items.forEach{addEvidence(it)};showHost(ip);count++}
            }
            status?.text="HA: $count IP-uri corelate; $conflict conflicte MAC. Date cache, nu verificare live; selectează locația corectă."
        })
        val filters=ui.card(root,"Filtrează dispozitivele")
        val query=EditText(activity).apply{hint="IP, nume, producător, MAC, radio…";setSingleLine(true)}
        ui.put(filters,query)
        query.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){search=s?.toString()?.trim().orEmpty();refilter()}
            override fun afterTextChanged(s:Editable?){}
        })
        val groups=listOf("Toate","Radio / SDR","Telefoane / tablete","Calculatoare / servere","Rețea / IoT / multimedia","Necunoscute")
        val group=Spinner(activity);group.adapter=ArrayAdapter(activity,android.R.layout.simple_spinner_dropdown_item,groups)
        group.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){category=position;refilter()}
        };ui.put(filters,group)
        ui.put(filters,ui.button("Istoric / compară scanarea"){historyDialog()})
        ui.put(filters,ui.button("Import inventar PC / router"){chooseInventory()})
        ui.put(filters,ui.button("Citește router / gateway direct"){routerDialog(gateway)})
        output=ui.card(root,"Rezultate")
        ui.put(root,ui.text("Identitatea provine din anunțuri și răspunsuri, nu este garantată. Portul deschis nu confirmă tipul; fluxurile autentificate nu sunt accesate fără permisiune. Android poate ascunde hotspotul.",13f))
    }
    private fun start(targets:List<String>,ports:IntArray,discover:Boolean,gateway:String?,cidr:String,resolvers:List<String>){
        close();detailPool=Executors.newFixedThreadPool(3);val gen=generation
        scanCompleted=false;hosts.clear();evidence.clear();cards.clear();expanded.clear();refreshTimes.clear();output?.removeAllViews();status?.text="Scanare 0/${targets.size}";scanScope=cidr;onCount(0,scanScope)
        val own=runCatching{LanDiscovery.addresses().map{it.address}.toSet()}.getOrDefault(emptySet());val allowed=targets.toSet()
        if(gateway!=null&&gateway in allowed){
            addEvidence(ServiceEvidence(gateway,"Gateway","Ruta implicită IPv4", "Gateway indicat de Android"));showHost(gateway)
        }
        var completed=0;val exe=Executors.newFixedThreadPool(20);pool=exe
        val found=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val webSeen=java.util.Collections.synchronizedSet(mutableSetOf<String>())
        fun web(ip:String,port:Int)=if(webSeen.add("$ip:$port"))DeviceDiscovery.httpInfo(ip,port) else null
        detailPool.execute{
            ModelNames.load(activity)
            val db=runCatching{IdentityDatabases.oui(activity)}.getOrNull()
            activity.runOnUiThread{if(gen==generation){vendorDb=db;hosts.keys.toList().forEach{enrichVendor(it);showHost(it)}}}
        }
        fun arp():List<ServiceEvidence> = if(Build.VERSION.SDK_INT<=28)runCatching{
            File("/proc/net/arp").useLines{NetworkIdentity.arpRows(it)}.filter{it.ip in allowed}
        }.getOrDefault(emptyList())else emptyList()
        if(discover){
            val descriptions=hashSetOf<String>()
            val emit:(ServiceEvidence)->Unit={ev->found.add(ev.ip);activity.runOnUiThread{if(gen==generation){
                addEvidence(ev);showHost(ev.ip)
                if(ev.source=="SSDP"&&ev.url.isNotBlank()&&descriptions.size<24&&descriptions.add(ev.url)&&!detailPool.isShutdown)detailPool.execute{
                    val info=DeviceDiscovery.description(ev)
                    if(info!=null)activity.runOnUiThread{if(gen==generation){addEvidence(info);showHost(info.ip)}}
                }
                // DNS-SD may find a host even when ICMP/TCP liveness failed.
                if(ports.isNotEmpty()&&ev.source=="mDNS"&&!detailPool.isShutdown){
                    val radio=ev.name.lowercase(java.util.Locale.ROOT).trimEnd('.') in setOf("pi-star","wpsd","rolink","rolinkx","svxlink","mmdvm","zumspot","skybridge")
                    val port=when{
                        ev.detail.contains("_http._tcp",true)&&ev.port in DeviceDiscovery.webPorts->ev.port
                        ev.detail.contains("_https._tcp",true)&&ev.port in setOf(443,8443,8006)->ev.port
                        radio->80
                        else->0
                    }
                    if(port!=0&&"${ev.ip}:$port" !in webSeen)detailPool.execute{
                        val result=web(ev.ip,port)
                        if(result!=null)activity.runOnUiThread{if(gen==generation){addEvidence(result);showHost(ev.ip)}}
                    }
                }
            }}}
            mdns=MdnsDiscovery(activity,allowed,emit).also{runCatching{it.start()}}
            exe.execute{runCatching{DeviceDiscovery.multicast(allowed,own.firstOrNull{it in allowed},emit)}}
            Thread{runCatching{MdnsWire.discover(allowed,own.firstOrNull{it in allowed},{found.toList()},emit)}}.apply{isDaemon=true;name="mdns-scan"}.also{mdnsThread=it}.start()
            exe.execute{runCatching{IoTIdentity.discover(allowed,own.firstOrNull{it in allowed},emit)}}
            exe.execute{arp().forEach{emit(it)}}
        }
        val quickSet=setOf(22,53,80,135,443,445,554,3389,1234,4532,1883,8123,8080,8008,8009,6053,631,9100,7000,62078)
        val quick=ports.filter{it in quickSet}.toIntArray()
        var phase=1;var expected=targets.size
        // Phones and battery devices often sleep through the first attempt, so silent addresses get a slower second one.
        fun submit(target:String,patient:Boolean){exe.execute{
            var result:FoundHost?=null
            val evs=mutableListOf<ServiceEvidence>()
            try{
                if(target in own){
                    result=FoundHost(target,"Telefonul meu",emptyList())
                    evs.add(ServiceEvidence(target,"Telefon local",Build.MODEL,"Android "+Build.VERSION.RELEASE,manufacturer=Build.MANUFACTURER,model=Build.MODEL,hostName=Build.MODEL))
                }else if(!Thread.currentThread().isInterrupted){
                    val first=LanDiscovery.probe(target,quick,if(patient)1000 else 350)
                    if(discover)NetworkIdentity.netbios(target)?.let{evs.add(it)}
                    if(first!=null||evs.isNotEmpty()){
                        found.add(target)
                        val rest=ports.filter{it !in quickSet}.toIntArray()
                        val extra=if(rest.isNotEmpty())LanDiscovery.probe(target,rest,if(patient)900 else 500)else null
                        result=FoundHost(target,first?.reachability?:extra?.reachability?:"NetBIOS activ",((first?.ports.orEmpty())+extra?.ports.orEmpty()).distinct().sorted())
                        if(discover)NetworkIdentity.reverse(target,resolvers)?.let{evs.add(it)}
                        if(22 in result.ports)NetworkIdentity.ssh(target)?.let{evs.add(it)}
                        result.ports.forEach{port->if(!Thread.currentThread().isInterrupted){
                            when(port){in DeviceDiscovery.webPorts->web(target,port);554,8554->DeviceDiscovery.rtsp(target,port);else->null}?.let{evs.add(it)}
                        }}
                        if(80 in result.ports)IoTIdentity.shelly(target)?.let{evs.add(it)}
                        if(discover&&ports.isNotEmpty()){
                            WebIdentity.read(target,result.ports).forEach{evs.add(it)}
                            result.ports.filter{it in setOf(443,8443,8006)}.take(2).forEach{port->WebIdentity.tls(target,port)?.let{evs.add(it)}}
                        }
                    }
                }
            }catch(_:Exception){}
            activity.runOnUiThread{
                if(gen!=generation)return@runOnUiThread
                val done=++completed
                if(result!=null){
                    val old=hosts[target]
                    hosts[target]=if(old==null)result!! else result!!.copy(ports=(old.ports+result!!.ports).distinct().sorted())
                }
                evs.forEach{addEvidence(it)}
                if(target in hosts)showHost(target)
                if(done==expected&&phase==1){
                    val silent=if(ports.isEmpty())emptyList() else targets.filter{it !in hosts||(hosts[it]?.ports.isNullOrEmpty()&&it !in own)}
                    phase=2
                    if(silent.isNotEmpty()&&!exe.isShutdown){completed=0;expected=silent.size;silent.forEach{submit(it,true)};exe.shutdown();status?.text="Verific din nou ${silent.size} adrese fără răspuns • ${hosts.size} găsite";return@runOnUiThread}
                    exe.shutdown()
                }
                if(done==expected&&discover&&!detailPool.isShutdown)detailPool.execute{
                    val entries=arp()
                    activity.runOnUiThread{if(gen==generation){entries.forEach{addEvidence(it);showHost(it.ip)}}}
                }
                if(done==expected)scanCompleted=true
                val known=hosts.count{(ip,h)->DeviceDiscovery.profile(h,evidence[ip].orEmpty()).confidence !in setOf("Necunoscută","Scăzută")}
                status?.text=if(done==expected)"Gata • ${hosts.size} găsite • $known identificate" else "${if(phase==1)"Scanare" else "A doua verificare"} $done/$expected • ${hosts.size} găsite"
            }
        }}
        targets.forEach{submit(it,false)}
    }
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
            else->true
        }
    }
    private fun refilter(){for((ip,c) in cards){val host=hosts[ip]?:continue;c.visibility=if(filterMatches(ip,DeviceDiscovery.profile(host,evidence[ip].orEmpty())))View.VISIBLE else View.GONE}}
    /** What the host offers, in plain words. */
    private fun services(ev:List<ServiceEvidence>,host:FoundHost)=(ev.filter{it.source=="mDNS"}.mapNotNull{Regex("_([a-z0-9-]+)\\._(?:tcp|udp)").find(it.detail)?.groupValues?.get(1)}.map{DeviceDiscovery.serviceNames[it]?:it}+host.ports.mapNotNull{DeviceDiscovery.portNames[it]}).distinct().take(14).joinToString()
    private fun showHost(ip:String){
        val host=hosts[ip]?:return;onCount(hosts.size,scanScope);val ev=evidence[ip].orEmpty();val profile=DeviceDiscovery.profile(host,ev)
        val c=cards[ip]?:run{
            val parent=output?:return
            val item=ui.card(parent,ip)
            // Numerical IPv4 order, independent of discovery timing.
            val address=LanDiscovery.ipValue(ip)?:Long.MAX_VALUE
            val idx=cards.keys.count{(LanDiscovery.ipValue(it)?:Long.MAX_VALUE)<address}
            val lp=item.layoutParams;parent.removeView(item);parent.addView(item,idx.coerceAtMost(parent.childCount),lp);cards[ip]=item;item
        }
        c.removeAllViews()
        val alias=label(ip,profile)
        val manualKind=manualKind(ip,profile)
        val title=DeviceCards.title(profile,ev,alias,ip)
        val record=savedRecord(ip,profile)
        val displayKind=manualKind.ifBlank{record?.observedProduct?.takeIf{it.isNotBlank()}?.let{"Nod radio $it"}?:profile.kind}
        val row=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.CENTER_VERTICAL}
        val icon=ModuleIcon(activity,DeviceCards.icon(displayKind),ui.accent).apply{background=ui.shape(ui.accentSoft,13);setPadding(ui.dp(10),ui.dp(10),ui.dp(10),ui.dp(10))}
        row.addView(icon,LinearLayout.LayoutParams(ui.dp(52),ui.dp(52)).apply{rightMargin=ui.dp(12)})
        val header=ui.col()
        ui.put(header,ui.text(title,19f,true),2)
        val radio=ev.firstOrNull{it.deviceType in setOf("RoLink Spot","RoLinkX","SvxLink")}
        val subtitle=listOf(radio?.metrics?.get("Platformă")?:record?.observedFields?.get("Platformă").orEmpty(),displayKind,profile.os).filter{it.isNotBlank()&&it!=title}.distinct().joinToString(" • ")
        if(subtitle.isNotBlank())ui.put(header,ui.text(subtitle,13f),3)
        val state=when{
            host.reachability=="Fără răspuns la ultima verificare"->"● Neobservat la ultima verificare"
            host.reachability.contains("inventar",true)||host.reachability.contains("Router inventory",true)->"◌ Inventar • disponibilitate neconfirmată"
            host.reachability in setOf("TCP activ","TCP refuzat","reachability","Telefonul meu","NetBIOS activ")->"● Online observat"
            else->"● "+host.reachability
        }
        ui.put(header,ui.text(state,12f,true).apply{setTextColor(if(state.startsWith("● Online"))ui.accent else ui.muted)},0)
        row.addView(header,LinearLayout.LayoutParams(0,-2,1f));ui.put(c,row,12)
        row.setOnClickListener{if(!expanded.add(ip))expanded.remove(ip);showHost(ip)}
        row.setOnLongClickListener{editLabel(ip,profile);true}
        fun line(label:String,value:String){
            if(value.isBlank())return
            val l=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=android.view.Gravity.TOP}
            l.addView(ui.text(label,13f),LinearLayout.LayoutParams(0,-2,0.42f))
            l.addView(ui.text(value,14f,true).apply{gravity=android.view.Gravity.END;setTextIsSelectable(true)},LinearLayout.LayoutParams(0,-2,0.58f))
            ui.put(c,l,6)
        }
        val divider=View(activity).apply{setBackgroundColor(ui.stroke)}
        c.addView(divider,LinearLayout.LayoutParams(-1,ui.dp(1)).apply{bottomMargin=ui.dp(10)})
        line("Adresă IP",ip);line("Hostname",profile.name.ifBlank{record?.observedHost.orEmpty()});line("Producător",profile.manufacturer)
        if(radio==null)line("Model",profile.model)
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
        line("Identificare",when{manualKind.isNotBlank()->"Tip editat manual • automat: "+profile.confidence;cachedRadio->"Dashboard salvat • date istorice";else->profile.confidence})
        if(metrics.isNotEmpty())ui.put(c,ui.text(if(cachedRadio)"Date RoLink salvate la "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(record!!.observedAt))+" • nu sunt live" else "Date din răspunsuri observate • "+(refreshTimes[ip]?.let{java.text.DateFormat.getTimeInstance().format(java.util.Date(it))}?:"scanarea curentă"),11f),5)
        val urls=DeviceCards.webUrls(host,ev)
        val savedUrl=record?.url.orEmpty()
        if(savedUrl.isNotBlank())line("Administrare",savedUrl)
        if(savedUrl.isNotBlank()||urls.isNotEmpty())ui.put(c,ui.button("⚙  Administrare "+if(DeviceCards.icon(displayKind)=="radio")"nod" else "web"){
            if(savedUrl.isNotBlank())managed.open(record!!) else chooseAdmin(ip,title,displayKind,urls)
        },6)
        else ui.put(c,ui.button("Configurează administrarea"){editLabel(ip,profile)},6)
        if(profile.kind.contains("Camer",true)||host.ports.any{it==554||it==8554})ui.put(c,ui.button("Video / profiluri RTSP și ONVIF"){details(ip)},6)
        val actions=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL}
        actions.addView(ui.button(if(ip in expanded)"Restrânge" else "Extinde"){if(!expanded.add(ip))expanded.remove(ip);showHost(ip)},LinearLayout.LayoutParams(0,-2,1f).apply{rightMargin=ui.dp(6)})
        actions.addView(ui.button(if(ip in refreshing)"Verific…" else "Actualizează"){refreshHost(ip,true)},LinearLayout.LayoutParams(0,-2,1f))
        ui.put(c,actions,5)
        if(ip in expanded){
            line("MAC",profile.mac);line("Furnizor MAC",profile.macVendor);line("Sistem",profile.os);line("TCP",host.ports.joinToString().ifBlank{"neconfirmate"})
            line("Servicii",services(ev,host))
            if(profile.radioApps.isNotEmpty())line("Aplicații",profile.radioApps.joinToString())
            if(profile.peripherals.isNotEmpty())line("USB",profile.peripherals.take(6).joinToString())
            profile.reasons.firstOrNull()?.let{ui.put(c,ui.text(it,12f),4)}
            ui.put(c,ui.button("Editează nume, tip, adresă și favorite"){editLabel(ip,profile)},5)
            ui.put(c,ui.button(if(record?.favorite==true)"★ Favorit salvat" else "☆ Adaugă la favorite"){editLabel(ip,profile,true)},5)
            ui.put(c,ui.button(if(watched==ip)"Oprește monitorizarea" else "Monitorizează acest IP la 30 s"){
                handler.removeCallbacks(tick);watched=if(watched==ip)null else ip
                if(watched!=null)handler.post(tick)
                cards.keys.toList().forEach{showHost(it)}
            },5)
            ui.put(c,ui.button("Detalii, identificare și control"){details(ip)},0)
        }
        c.visibility=if(filterMatches(ip,profile))View.VISIBLE else View.GONE
    }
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
                refreshTimes[ip]=System.currentTimeMillis();enrichVendor(ip);showHost(ip)
                if(manual)Toast.makeText(activity,if(found==null)"Fără răspuns; nu dovedește deconectarea" else "Actualizat $ip",Toast.LENGTH_SHORT).show()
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
        if(scanScope.isBlank()){Toast.makeText(activity,"Scanează întâi subrețeaua dorită.",Toast.LENGTH_LONG).show();return}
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
                    Toast.makeText(activity,"Inventar importat: $added dispozitive"+if(conflicts>0)" • $conflicts IP-uri cu MAC nepotrivit, omise" else "",Toast.LENGTH_LONG).show()
                }.onFailure{Toast.makeText(activity,"Import: "+it.message,Toast.LENGTH_LONG).show()}
            }}
        }
    }
    private fun launch(uri:String){runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(uri)))}.onFailure{Toast.makeText(activity,"Nu există aplicație pentru acest URL",Toast.LENGTH_LONG).show()}}
    private fun copy(s:String){(activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("RadioIoT",s));Toast.makeText(activity,"Copiat",Toast.LENGTH_SHORT).show()}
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

