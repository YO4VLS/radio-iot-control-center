package ro.radioiot.control

import java.net.*
import java.io.*
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

data class ServiceEvidence(val ip:String,val source:String,val name:String,val detail:String="",val port:Int=0,val url:String="")
data class DeviceProfile(val kind:String,val evidence:List<String>,val actions:List<String>)
object DeviceDiscovery {
    val ports=intArrayOf(21,22,23,53,80,81,443,445,554,631,1234,1880,1883,2049,5000,5001,5555,6053,6668,8000,8008,8009,8080,8123,8443,8554,8883,9000,9100,32400)
    val webPorts=setOf(80,81,443,1880,5000,8000,8008,8080,8123,8443,9000,32400)
    fun sameHostUrl(raw:String,ip:String):URL?=runCatching{
        val u=URL(raw);require(u.protocol in listOf("http","https")&&u.host==ip&&u.userInfo==null&&u.port in -1..65535);u
    }.getOrNull()
    fun headers(s:String):Map<String,String> = s.lineSequence().drop(1).mapNotNull{val i=it.indexOf(':');if(i<1)null else it.substring(0,i).trim().lowercase(Locale.ROOT) to it.substring(i+1).trim().take(500)}.toMap()
    private fun bounded(input:InputStream,max:Int):ByteArray {
        val out=ByteArrayOutputStream();val b=ByteArray(4096);while(out.size()<max){val n=input.read(b,0,minOf(b.size,max-out.size()));if(n<=0)break;out.write(b,0,n)};return out.toByteArray()
    }
    private fun xml(bytes:ByteArray):Element?=runCatching {
        require(bytes.size<=65536 && !bytes.toString(Charsets.UTF_8).contains("<!DOCTYPE",true) && !bytes.toString(Charsets.UTF_8).contains("<!ENTITY",true))
        val f=DocumentBuilderFactory.newInstance();f.isNamespaceAware=true
        runCatching{f.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true)}
        runCatching{f.setFeature("http://xml.org/sax/features/external-general-entities",false)}
        runCatching{f.setFeature("http://xml.org/sax/features/external-parameter-entities",false)}
        f.newDocumentBuilder().parse(org.xml.sax.InputSource(StringReader(bytes.toString(Charsets.UTF_8)))).documentElement
    }.getOrNull()
    private fun tag(e:Element,name:String)=e.getElementsByTagNameNS("*",name).item(0)?.textContent?.trim()?.take(500).orEmpty()
    fun ssdp(ip:String,data:String):ServiceEvidence?{
        if(!data.startsWith("HTTP/1.1 200",true))return null
        val h=headers(data);val location=h["location"]?.let{sameHostUrl(it,ip)}
        return ServiceEvidence(ip,"SSDP",h["st"]?:h["usn"]?:"UPnP",listOfNotNull(h["server"],h["usn"]).joinToString(" • "),location?.port?.takeIf{it>0}?:0,location?.toString().orEmpty())
    }
    fun onvif(ip:String,bytes:ByteArray):ServiceEvidence?{
        val e=xml(bytes)?:return null;val x=tag(e,"XAddrs");val types=tag(e,"Types");val scopes=tag(e,"Scopes")
        if(x.isBlank()||(!types.contains("NetworkVideoTransmitter",true)&&!types.contains("Device",true)&&!scopes.contains("onvif",true)))return null
        val url=x.split(Regex("\\s+")).firstNotNullOfOrNull{sameHostUrl(it,ip)}
        val friendly=scopes.split(" ").firstOrNull{it.contains("/name/")}?.substringAfter("/name/")?.let{runCatching{URLDecoder.decode(it,"UTF-8")}.getOrDefault(it)}
        return ServiceEvidence(ip,"ONVIF",friendly?:"Dispozitiv ONVIF","Tip: $types • $scopes",url?.port?.takeIf{it>0}?:0,url?.toString().orEmpty())
    }
    fun multicast(allowed:Set<String>,local:String?,emit:(ServiceEvidence)->Unit){
        val id=UUID.randomUUID()
        val probe="""<?xml version="1.0" encoding="UTF-8"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:a="http://schemas.xmlsoap.org/ws/2004/08/addressing" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery"><s:Header><a:MessageID>urn:uuid:$id</a:MessageID><a:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</a:To><a:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</a:Action></s:Header><s:Body><d:Probe/></s:Body></s:Envelope>"""
        DatagramSocket(null).use{socket->
            socket.bind(InetSocketAddress(if(local==null)InetAddress.getByName("0.0.0.0")else InetAddress.getByName(local),0));socket.soTimeout=400
            val group=InetAddress.getByName("239.255.255.250")
            val ssdpRequest="M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: ssdp:all\r\n\r\n"
            listOf(1900 to ssdpRequest,3702 to probe).forEach{(port,msg)->val b=msg.toByteArray();socket.send(DatagramPacket(b,b.size,group,port))}
            val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);val seen=hashSetOf<ServiceEvidence>()
            while(System.nanoTime()<end&&!Thread.currentThread().isInterrupted){
                val p=DatagramPacket(ByteArray(16384),16384);try{socket.receive(p)}catch(_:SocketTimeoutException){continue}
                val ip=p.address.hostAddress?:continue;if(ip !in allowed)continue
                val b=p.data.copyOfRange(0,p.length)
                val ev=if(b.toString(Charsets.UTF_8).startsWith("HTTP/"))ssdp(ip,b.toString(Charsets.UTF_8))else onvif(ip,b)
                if(ev!=null&&seen.size<200&&seen.add(ev))emit(ev)
            }
        }
    }
    fun httpInfo(ip:String,port:Int):ServiceEvidence?=runCatching{
        val url=URL("${if(port==443||port==8443)"https" else "http"}://$ip:$port/")
        val c=url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{
            c.connectTimeout=850;c.readTimeout=850;c.instanceFollowRedirects=false;c.requestMethod="GET";c.setRequestProperty("User-Agent","RadioIoT/0.5")
            val code=c.responseCode
            val mime=c.contentType.orEmpty().take(200)
            val title=if(code in 200..299&&mime.contains("html",true))c.inputStream.use{Regex("<title[^>]*>([^<]{1,200})</title>",RegexOption.IGNORE_CASE).find(bounded(it,16384).toString(Charsets.UTF_8))?.groupValues?.get(1)?.trim().orEmpty()}else ""
            val name=title.ifBlank{c.getHeaderField("Server")?.take(100)?:"HTTP"}
            ServiceEvidence(ip,"HTTP",name,"HTTP $code • $mime • ${c.getHeaderField("Server").orEmpty().take(100)}",port,url.toString())
        }finally{c.disconnect()}
    }.getOrNull()
    fun description(ev:ServiceEvidence):ServiceEvidence?=runCatching{
        require(ev.source=="SSDP");val url=sameHostUrl(ev.url,ev.ip)?:return null
        val c=url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{c.connectTimeout=1000;c.readTimeout=1000;c.instanceFollowRedirects=false;require(c.responseCode==200)
            val e=xml(c.inputStream.use{bounded(it,65536)})?:return null
            ServiceEvidence(ev.ip,"UPnP XML",tag(e,"friendlyName").ifBlank{"UPnP"},listOf("Producător: "+tag(e,"manufacturer"),"Model: "+tag(e,"modelName"),"Tip: "+tag(e,"deviceType"),"Servicii: "+(0 until e.getElementsByTagNameNS("*","serviceType").length).take(16).joinToString{e.getElementsByTagNameNS("*","serviceType").item(it).textContent.take(120)}).joinToString(" • "),ev.port,ev.url)
        }finally{c.disconnect()}
    }.getOrNull()
    fun rtsp(ip:String,port:Int,path:String="/",describe:Boolean=false):ServiceEvidence?=runCatching{
        require(path.startsWith("/")&&!path.any{it=='\r'||it=='\n'||it==' '})
        val uri="rtsp://$ip:$port$path"
        Socket().use{s->s.connect(InetSocketAddress(ip,port),900);s.soTimeout=1200
            val cmd=if(describe)"DESCRIBE" else "OPTIONS"
            s.getOutputStream().write("$cmd $uri RTSP/1.0\r\nCSeq: 1\r\nUser-Agent: RadioIoT/0.5\r\nAccept: application/sdp\r\n\r\n".toByteArray())
            val input=s.getInputStream();val out=ByteArrayOutputStream()
            while(out.size()<8192){val b=input.read();if(b==-1)break;out.write(b);val a=out.toByteArray();if(a.size>=4&&a.takeLast(4)==listOf<Byte>(13,10,13,10))break}
            val head=out.toString("UTF-8");require(head.startsWith("RTSP/"))
            val h=headers(head);val size=h["content-length"]?.toIntOrNull()?.coerceIn(0,16384)?:0
            val body=if(describe&&size>0)DataInputStream(input).let{val b=ByteArray(size);it.readFully(b);b.toString(Charsets.UTF_8)}else ""
            val video=body.lineSequence().any{it.startsWith("m=video ")}
            ServiceEvidence(ip,if(video)"RTSP video" else "RTSP",if(video)"Flux video SDP confirmat" else head.lineSequence().first().take(100),(h["public"].orEmpty()+" "+body.take(2000)).trim(),port,uri)
        }
    }.getOrNull()
    private fun esc(s:String)=s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;").replace("'","&apos;")
    private fun soap(url:URL,body:String,user:String,password:String):Element?=runCatching{
        val header=if(user.isBlank())"" else {
            val nonce=ByteArray(20).also{java.security.SecureRandom().nextBytes(it)}
            val created=java.time.Instant.now().toString()
            val hash=java.security.MessageDigest.getInstance("SHA-1").digest(nonce+created.toByteArray()+password.toByteArray())
            val base=java.util.Base64.getEncoder()
            """<s:Header><wsse:Security s:mustUnderstand="1" xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd" xmlns:wsu="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd"><wsse:UsernameToken><wsse:Username>${esc(user)}</wsse:Username><wsse:Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">${base.encodeToString(hash)}</wsse:Password><wsse:Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">${base.encodeToString(nonce)}</wsse:Nonce><wsu:Created>$created</wsu:Created></wsse:UsernameToken></wsse:Security></s:Header>"""
        }
        val payload="""<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:tds="http://www.onvif.org/ver10/device/wsdl" xmlns:trt="http://www.onvif.org/ver10/media/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema">$header<s:Body>$body</s:Body></s:Envelope>"""
        val c=url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{
            c.connectTimeout=1600;c.readTimeout=2000;c.instanceFollowRedirects=false;c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/soap+xml; charset=utf-8");c.outputStream.use{it.write(payload.toByteArray())}
            if(c.responseCode !in 200..299) return null
            xml(c.inputStream.use{bounded(it,65536)})
        }finally{c.disconnect()}
    }.getOrNull()
    fun onvifDetails(ev:ServiceEvidence,user:String,password:String):List<ServiceEvidence>{
        val url=sameHostUrl(ev.url,ev.ip)?:return emptyList();val out=mutableListOf<ServiceEvidence>()
        val info=soap(url,"<tds:GetDeviceInformation/>",user,password)
        if(info!=null){
            val manufacturer=tag(info,"Manufacturer");val model=tag(info,"Model")
            if(manufacturer.isNotBlank()||model.isNotBlank())out.add(ServiceEvidence(ev.ip,"ONVIF Info","$manufacturer $model","Firmware: "+tag(info,"FirmwareVersion"),url.port,url.toString()))
        }
        val caps=soap(url,"<tds:GetCapabilities><tds:Category>Media</tds:Category></tds:GetCapabilities>",user,password)
        val media=caps?.getElementsByTagNameNS("*","Media")?.item(0) as? Element
        val mediaUrl=media?.let{sameHostUrl(tag(it,"XAddr"),ev.ip)}?:return out
        val profiles=soap(mediaUrl,"<trt:GetProfiles/>",user,password)?:return out
        val nodes=profiles.getElementsByTagNameNS("*","Profiles")
        for(i in 0 until minOf(nodes.length,4)){
            val profile=nodes.item(i) as? Element?:continue;val token=profile.getAttribute("token");if(token.isBlank())continue
            val result=soap(mediaUrl,"<trt:GetStreamUri><trt:StreamSetup><tt:Stream>RTP-Unicast</tt:Stream><tt:Transport><tt:Protocol>RTSP</tt:Protocol></tt:Transport></trt:StreamSetup><trt:ProfileToken>${esc(token)}</trt:ProfileToken></trt:GetStreamUri>",user,password)?:continue
            val uri=tag(result,"Uri");val safe=runCatching{val u=URI(uri);u.scheme=="rtsp"&&u.host==ev.ip&&u.userInfo==null}.getOrDefault(false)
            if(safe)out.add(ServiceEvidence(ev.ip,"ONVIF Stream",tag(profile,"Name").ifBlank{"Profil $i"},"URL RTSP anunțat (nu este confirmată redarea)",URI(uri).port.takeIf{it>0}?:554,uri))
        };return out
    }
    fun profile(host:FoundHost,ev:List<ServiceEvidence>):DeviceProfile{
        val all=ev.joinToString(" "){it.source+" "+it.name+" "+it.detail}.lowercase(Locale.ROOT)
        val kinds=mutableListOf<String>();val actions=linkedSetOf<String>()
        if("home assistant" in all||"_home-assistant" in all){kinds+="Home Assistant (anunț/identitate)";actions+="Deschide interfața HA sau clientul HA din aplicație."}
        if(ev.any{it.source=="RTSP video"})kinds+="Flux video confirmat prin SDP"
        else if(ev.any{it.source=="ONVIF"&&it.detail.contains("NetworkVideoTransmitter",true)})kinds+="Cameră / encoder ONVIF anunțat"
        else if(ev.any{it.source=="RTSP"}||host.ports.any{it==554||it==8554})kinds+="Posibil server video / RTSP"
        if(host.ports.any{it==554||it==8554}||ev.any{it.source=="ONVIF"||it.source.startsWith("RTSP")})actions+="Verifică URL-ul RTSP exact și autentificarea din manual; deschide în player."
        if("mediarenderer" in all||"_googlecast" in all){kinds+="Dispozitiv multimedia anunțat";actions+="Folosește aplicația de casting sau control UPnP compatibil."}
        if("printer" in all||"_ipp" in all||"_pdl-datastream" in all){kinds+="Imprimantă anunțată";actions+="Configurare IPP / serviciul de imprimare Android."}
        if("_esphomelib" in all||"esphome" in all){kinds+="ESPHome anunțat";actions+="Adaugă integrarea ESPHome în HA; cheia API poate fi necesară."}
        if("_meshcop" in all){kinds+="Thread Border Router anunțat";actions+="Folosește integrarea Thread / Matter autorizată."}
        if(host.ports.any{it==1883||it==8883}||"_mqtt" in all){kinds+="Posibil broker MQTT";actions+="Conectează clientul MQTT cu credențialele proprii."}
        if(6053 in host.ports)actions+="Port API ESPHome posibil; confirmă în HA înainte de control."
        if(1880 in host.ports)actions+="Posibil Node-RED; verifică interfața web."
        if(6668 in host.ports)actions+="Posibil protocol Tuya LAN; necesită ID/cheie proprie."
        if(22 in host.ports)actions+="SSH cu utilizatorul și cheia/parola proprie."
        if(445 in host.ports)actions+="Posibil SMB; folosește un client de fișiere autorizat."
        if(1234 in host.ports)actions+="Posibil RTL-TCP; protocolul trebuie confirmat."
        if(host.ports.any{it in webPorts}||ev.any{it.source=="HTTP"})actions+="Deschide interfața web; autentificare dacă este cerută."
        return DeviceProfile(kinds.joinToString(" • ").ifBlank{"Tip necunoscut – informații insuficiente"},ev.map{"${it.source}: ${it.name} • ${it.detail}"},actions.toList())
    }
}
