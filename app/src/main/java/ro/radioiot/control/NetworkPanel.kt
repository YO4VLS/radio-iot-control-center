package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.net.ConnectivityManager
import android.net.Uri
import android.widget.*
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

class NetworkPanel(private val activity:Activity,private val root:LinearLayout,private val onCount:(Int,String)->Unit={_,_->},private val onInventory:(String,String,String,String)->Unit={_,_,_,_->}){
    private val ui=PanelUi(activity)
    private var pool:ExecutorService?=null
    private var mdns:MdnsDiscovery?=null
    private var generation=0
    private var scanScope=""
    private var status:TextView?=null
    private var output:LinearLayout?=null
    private val hosts=linkedMapOf<String,FoundHost>()
    private val evidence=linkedMapOf<String,MutableList<ServiceEvidence>>()
    private val cards=hashMapOf<String,LinearLayout>()
    private var detailPool=Executors.newFixedThreadPool(3)
    fun close(){generation++;pool?.shutdownNow();pool=null;mdns?.close();mdns=null;detailPool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("Network Scanner",26f,true))
        ui.put(root,ui.button("Actualizează interfețele"){close();root.removeAllViews();render()})
        val addresses=runCatching{LanDiscovery.addresses()}.getOrDefault(emptyList())
        val local=ui.card(root,"Adresele telefonului")
        val cm=activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val props=cm.getLinkProperties(cm.activeNetwork)
        val gateway=props?.routes?.firstOrNull{it.isDefaultRoute&&it.gateway is java.net.Inet4Address}?.gateway?.hostAddress
        if(gateway!=null)ui.put(local,ui.text("Gateway activ: $gateway"))
        props?.dnsServers?.takeIf{it.isNotEmpty()}?.let{ui.put(local,ui.text("DNS: "+it.joinToString{d->d.hostAddress?:"?"},13f))}
        val subnet=EditText(activity).apply{hint="192.168.1.0/24";setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT}
        addresses.forEach{a->
            val desc=ui.text("${a.name} • ${a.address}/${a.prefix}",14f);desc.setTextIsSelectable(true);ui.put(local,desc,3)
            LanDiscovery.suggested(a)?.let{cidr->ui.put(local,ui.button("Selectează $cidr"){subnet.setText(cidr)},3)}
        }
        if(addresses.isEmpty())ui.put(local,ui.text("Nicio interfață vizibilă. Pornește Wi-Fi sau hotspotul."))
        val preferred=addresses.firstOrNull{it.name==props?.interfaceName&&LanDiscovery.suggested(it)!=null}?:addresses.firstOrNull{LanDiscovery.suggested(it)!=null}
        preferred?.let{subnet.setText(LanDiscovery.suggested(it))}
        val scan=ui.card(root,"Descoperă și identifică")
        ui.put(scan,ui.text("Selectează interfața hotspot dacă este vizibilă sau introdu subrețeaua. Scanarea trimite solicitări de descoperire și citire doar către rețeaua locală autorizată.",13f))
        ui.put(scan,subnet)
        val services=CheckBox(activity).apply{text="Porturi TCP uzuale + HTTP / RTSP / Shelly";isChecked=true};ui.put(scan,services)
        val discover=CheckBox(activity).apply{text="Descoperire mDNS, SSDP, ONVIF, Tapo/Kasa";isChecked=true};ui.put(scan,discover)
        status=ui.text("Pregătit",14f);ui.put(scan,status!!)
        ui.put(scan,ui.button("Scanează"){val cidr=subnet.text.toString();val targets=try{LanDiscovery.targets(cidr)}catch(e:Exception){status?.text=e.message;return@button}
            AlertDialog.Builder(activity).setTitle("Scanezi $cidr?").setMessage("Până la ${targets.size} adrese private. Verifică dacă rețeaua îți aparține sau ai permisiune.").setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->start(targets,if(services.isChecked)DeviceDiscovery.ports else intArrayOf(),discover.isChecked,gateway,cidr)}.show()
        })
        ui.put(scan,ui.button("Oprește"){close();status?.text="Oprit • ${hosts.size} dispozitive găsite"})
        output=ui.card(root,"Rezultate")
        ui.put(root,ui.text("Identitatea provine din anunțuri și răspunsuri, nu este garantată. Portul deschis nu confirmă tipul; fluxurile autentificate nu sunt accesate fără permisiune. Android poate ascunde hotspotul.",13f))
    }
    private fun start(targets:List<String>,ports:IntArray,discover:Boolean,gateway:String?,cidr:String){
        close();detailPool=Executors.newFixedThreadPool(3);val gen=generation
        hosts.clear();evidence.clear();cards.clear();output?.removeAllViews();status?.text="Scanare 0/${targets.size}";scanScope=cidr;onCount(0,scanScope)
        val own=runCatching{LanDiscovery.addresses().map{it.address}.toSet()}.getOrDefault(emptySet());val allowed=targets.toSet()
        if(gateway!=null&&gateway in allowed){
            addEvidence(ServiceEvidence(gateway,"Gateway","Ruta implicită IPv4", "Gateway indicat de Android"));showHost(gateway)
        }
        var completed=0;val exe=Executors.newFixedThreadPool(20);pool=exe
        if(discover){
            val descriptions=hashSetOf<String>()
            val emit:(ServiceEvidence)->Unit={ev->activity.runOnUiThread{if(gen==generation){
                addEvidence(ev);showHost(ev.ip)
                if(ev.source=="SSDP"&&ev.url.isNotBlank()&&descriptions.size<24&&descriptions.add(ev.url)&&!detailPool.isShutdown)detailPool.execute{
                    val info=DeviceDiscovery.description(ev)
                    if(info!=null)activity.runOnUiThread{if(gen==generation){addEvidence(info);showHost(info.ip)}}
                }
            }}}
            mdns=MdnsDiscovery(activity,allowed,emit).also{runCatching{it.start()}}
            exe.execute{runCatching{DeviceDiscovery.multicast(allowed,own.firstOrNull{it in allowed},emit)}}
            exe.execute{runCatching{IoTIdentity.discover(allowed,own.firstOrNull{it in allowed},emit)}}
        }
        for(target in targets)exe.execute{
            val result=if(target in own)FoundHost(target,"Telefonul meu",emptyList()) else LanDiscovery.probe(target,ports,200)
            activity.runOnUiThread{
                if(gen!=generation)return@runOnUiThread
                val done=++completed
                if(result!=null){hosts[target]=result;showHost(target)}
                status?.text="${if(done==targets.size)"Gata TCP" else "Scanare"} $done/${targets.size} • ${hosts.size} găsite"
            }
            if(result!=null&&target !in own&&!Thread.currentThread().isInterrupted){
                val evs=result.ports.mapNotNull{port->when(port){in DeviceDiscovery.webPorts->DeviceDiscovery.httpInfo(target,port);554,8554->DeviceDiscovery.rtsp(target,port);else->null}}.toMutableList()
                if(80 in result.ports)IoTIdentity.shelly(target)?.let{evs.add(it)}
                if(evs.isNotEmpty())activity.runOnUiThread{if(gen==generation){evs.forEach{addEvidence(it)};showHost(target)}}
            }
        }
        exe.shutdown()
    }
    private fun addEvidence(ev:ServiceEvidence){
        if(ev.ip !in hosts)hosts[ev.ip]=FoundHost(ev.ip,"Descoperit prin ${ev.source}",emptyList())
        val list=evidence.getOrPut(ev.ip){mutableListOf()};if(ev !in list&&list.size<50)list.add(ev)
    }
    private fun showHost(ip:String){
        val host=hosts[ip]?:return;onCount(hosts.size,scanScope);val ev=evidence[ip].orEmpty();val profile=DeviceDiscovery.profile(host,ev)
        val c=cards.getOrPut(ip){ui.card(output?:return,ip)};c.removeAllViews()
        ui.put(c,ui.text(profile.kind,18f,true));ui.put(c,ui.text(ip+" • "+host.reachability,13f))
        ui.put(c,ui.text(listOf(profile.manufacturer,profile.model).filter{it.isNotBlank()}.joinToString(" • ").ifBlank{"Producător / model neidentificat"},15f,true))
        ui.put(c,ui.text("Încredere: "+profile.confidence+(profile.reasons.firstOrNull()?.let{" • "+it}?:""),13f))
        ui.put(c,ui.text("TCP: "+host.ports.joinToString().ifBlank{"neconfirmate"},13f))
        ui.put(c,ui.button("Detalii, video și control"){details(ip)})
        ui.put(c,ui.button("Adaugă în inventar"){onInventory(listOf(profile.manufacturer,profile.model).filter{it.isNotBlank()}.joinToString(" ").ifBlank{profile.kind},profile.kind,ip,"TCP: "+host.ports.joinToString()+" • "+profile.confidence)})
    }
    private fun launch(uri:String){runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(uri)))}.onFailure{Toast.makeText(activity,"Nu există aplicație pentru acest URL",Toast.LENGTH_LONG).show()}}
    private fun copy(s:String){(activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("RadioIoT",s));Toast.makeText(activity,"Copiat",Toast.LENGTH_SHORT).show()}
    private fun details(ip:String){
        val host=hosts[ip]?:return;val ev=evidence[ip].orEmpty().toList();val p=DeviceDiscovery.profile(host,ev)
        val content=ui.col().apply{setPadding(ui.dp(16),ui.dp(8),ui.dp(16),ui.dp(8))}
        ui.put(content,ui.text(p.kind,20f,true))
        ui.put(content,ui.text("Producător: "+p.manufacturer.ifBlank{"Necunoscut"}+"\nModel: "+p.model.ifBlank{"Neidentificat"}+"\nÎncredere: "+p.confidence,15f))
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
        val web=(host.ports.filter{it in DeviceDiscovery.webPorts}.map{"${if(it==443||it==8443)"https" else "http"}://$ip:$it/"}+ev.filter{it.source=="HTTP"}.map{it.url}).distinct()
        web.forEach{u->ui.put(content,ui.button("Deschide $u"){launch(u)})}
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
        ui.put(content,ui.button("Copiază raport"){copy("$ip\n${p.kind}\nProducător: ${p.manufacturer}\nModel: ${p.model}\nÎncredere: ${p.confidence}\n"+p.reasons.joinToString("\n")+"\n"+p.evidence.joinToString("\n")+"\n"+p.actions.joinToString("\n"))})
        val scroll=ScrollView(activity).apply{addView(content)}
        AlertDialog.Builder(activity).setTitle("Dispozitiv $ip").setView(scroll).setPositiveButton("Închide",null).show()
    }
}

