package ro.radioiot.control

import java.net.*
import java.io.*
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

data class ServiceEvidence(val ip:String,val source:String,val name:String,val detail:String="",val port:Int=0,val url:String="",val manufacturer:String="",val model:String="",val deviceType:String="",val hostName:String="",val mac:String="",val metrics:Map<String,String> = emptyMap())
data class DeviceProfile(val kind:String,val evidence:List<String>,val actions:List<String>,val manufacturer:String="",val model:String="",val confidence:String="Necunoscută",val reasons:List<String> = emptyList(),val name:String="",val mac:String="",val macVendor:String="",val os:String="",val peripherals:List<String> = emptyList(),val radioApps:List<String> = emptyList())
object DeviceDiscovery {
    val ports=intArrayOf(21,22,23,53,80,81,135,139,443,445,502,515,548,554,631,1400,1234,1880,1883,2049,3000,3389,4531,4532,4533,5000,5001,5555,5357,6053,6668,7000,7125,8000,8001,8006,8008,8009,8060,8073,8080,8081,8096,8123,8291,8443,8554,8883,9000,9100,12345,32400,62078)
    val webPorts=setOf(80,81,443,1880,3000,5000,8000,8006,8008,8073,8080,8081,8096,8123,8443,9000,32400)
    val portNames=mapOf(21 to "FTP",22 to "SSH",23 to "Telnet",53 to "DNS",80 to "web",135 to "Windows RPC",443 to "web securizat",445 to "partajare fișiere",502 to "Modbus",515 to "imprimare",548 to "partajare Apple",554 to "video RTSP",631 to "imprimare IPP",1234 to "RTL-TCP",1400 to "Sonos",1883 to "MQTT",3389 to "desktop la distanță",5357 to "servicii Windows",6053 to "ESPHome",7000 to "AirPlay",8001 to "Samsung TV",8009 to "Google Cast",8060 to "Roku",8123 to "Home Assistant",8291 to "MikroTik WinBox",8883 to "MQTT securizat",9100 to "imprimare directă",32400 to "Plex",62078 to "sincronizare iPhone/iPad")
    val serviceNames=mapOf("http" to "web","https" to "web securizat","ssh" to "SSH","sftp-ssh" to "SSH","smb" to "partajare fișiere","ipp" to "imprimare IPP","googlecast" to "Google Cast","airplay" to "AirPlay","raop" to "AirPlay audio","hap" to "HomeKit","matter" to "Matter","mqtt" to "MQTT","spotify-connect" to "Spotify Connect","esphomelib" to "ESPHome","device-info" to "informații model","companion-link" to "Apple Companion","workstation" to "calculator Linux","uscan" to "scanare documente","home-assistant" to "Home Assistant")
    private val mdnsKinds=listOf(Triple("_androidtvremote2.","Televizor / box Android TV",90),Triple("_amzn-wplay.","Amazon Fire TV",90),Triple("_viziocast.","Televizor Vizio",92),Triple("_sonos.","Boxă Sonos",96),Triple("_soundtouch.","Boxă Bose SoundTouch",95),Triple("_heos-audio.","Echipament audio Denon / Marantz",92),Triple("_hue.","Hub de iluminat Philips Hue",97),Triple("_elg.","Lampă Elgato",92),Triple("_wled.","Iluminat inteligent WLED",97),Triple("_kiwisdr.","Receptor SDR / KiwiSDR",96),Triple("_axis-video.","Cameră IP Axis",96),
        Triple("_plexmediasvr.","Server multimedia Plex",90),Triple("_octoprint.","Server imprimantă 3D OctoPrint",92),Triple("_miio.","Dispozitiv Xiaomi / Mijia",84),Triple("_nvstream.","Calculator cu streaming de jocuri",80),Triple("_apple-mobdev2.","iPhone / iPad",82),Triple("_adb-tls-connect.","Dispozitiv Android",78),Triple("_workstation.","Calculator Linux",72),Triple("_companion-link.","Dispozitiv Apple",62),Triple("_rdlink.","Dispozitiv Apple",62),Triple("_spotify-connect.","Echipament audio cu Spotify",60),Triple("_scanner.","Scanner / imprimantă",84),Triple("_uscan.","Scanner / imprimantă",84))
    private val appleKinds=listOf("iPhone" to "Telefon Apple iPhone","iPad" to "Tabletă Apple iPad","AppleTV" to "Apple TV","AudioAccessory" to "Boxă Apple HomePod","AirPort" to "Router Apple AirPort","Watch" to "Apple Watch","MacBook" to "Laptop Apple Mac","iMac" to "Calculator Apple Mac","Macmini" to "Calculator Apple Mac","MacPro" to "Calculator Apple Mac","Mac" to "Calculator Apple Mac")
    fun sameHostUrl(raw:String,ip:String):URL?=runCatching{
        val u=URL(raw);require(u.protocol in listOf("http","https")&&u.host==ip&&u.userInfo==null&&u.port in -1..65535);u
    }.getOrNull()
    fun headers(s:String):Map<String,String> = s.lineSequence().drop(1).mapNotNull{val i=it.indexOf(':');if(i<1)null else it.substring(0,i).trim().lowercase(Locale.ROOT) to it.substring(i+1).trim().take(500)}.toMap()
    private fun bounded(input:InputStream,max:Int):ByteArray {
        val out=ByteArrayOutputStream();val b=ByteArray(4096);while(out.size()<max){val n=input.read(b,0,minOf(b.size,max-out.size()));if(n<=0)break;out.write(b,0,n)};return out.toByteArray()
    }
    // Keep an incomplete but useful prefix when a device sends HTML slowly.
    private fun dashboardPrefix(input:InputStream):String{
        val out=ByteArrayOutputStream();val b=ByteArray(4096)
        val deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(1500)
        while(out.size()<49152&&System.nanoTime()<deadline&&!Thread.currentThread().isInterrupted){
            val n=try{input.read(b,0,minOf(b.size,49152-out.size()))}catch(_:SocketTimeoutException){break}
            if(n<=0)break
            out.write(b,0,n)
        }
        return out.toString("UTF-8")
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
    /** Pi-Star's public dashboard exposes its identity in meta tags/header,
     * even if the HTML title only contains the callsign. No login or scripts. */
    fun piStarEvidence(ip:String,port:Int,url:String,html:String):ServiceEvidence?{
        val raw=html.take(49152)
        val plain=raw.replace(Regex("""<!--.*?-->""",RegexOption.DOT_MATCHES_ALL)," ")
            .replace(Regex("""<(script|style)\b[^>]*>.*?</\1\s*>""",setOf(RegexOption.DOT_MATCHES_ALL,RegexOption.IGNORE_CASE))," ")
            .replace(Regex("""<[^>]*>""")," ").replace("&nbsp;"," ",true).replace(Regex("""\s+""")," ").trim()
        val meta=Regex("""<meta\b[^>]*>""",RegexOption.IGNORE_CASE).findAll(raw).any{m->
            Regex("""\bname\s*=\s*["']description["']""",RegexOption.IGNORE_CASE).containsMatchIn(m.value)&&
            Regex("""\bcontent\s*=\s*["']Pi-Star Dashboard["']""",RegexOption.IGNORE_CASE).containsMatchIn(m.value)
        }
        val version=Regex("""\bPi-Star\s*[:–-]\s*(?:v\s*)?(\d+(?:\.\d+){1,3}(?:[-+][A-Za-z0-9.]+)?)\b""",RegexOption.IGNORE_CASE)
            .find(plain)?.groupValues?.get(1).orEmpty()
        val heading=Regex("""<h1\b[^>]*>\s*Pi-Star\s+Digital\s+Voice\s+Dashboard\b""",RegexOption.IGNORE_CASE).containsMatchIn(raw)
        val mmdvm=Regex("""/mmdvmhost/(?:lh|localtx|radioinfo|modes)\.php\b""",RegexOption.IGNORE_CASE).containsMatchIn(raw)
        // Require independent dashboard markers. Mere mentions of Pi-Star or DMR are insufficient.
        if(listOf(meta,version.isNotBlank(),heading,mmdvm).count{it}<2 || !(meta||heading||version.isNotBlank()))return null
        val hostname=Regex("""\bHostname\s*:\s*([A-Za-z0-9][A-Za-z0-9._-]{0,62})(?=\s|$)""",RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1).orEmpty()
        val dmrId=Regex("""\bDMR\s+ID\s*:?\s*(\d{6,9})(?!\d)""",RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1).orEmpty()
        val cc=Regex("""\bDMR\s+CC\s*:?\s*(1[0-5]|[0-9])(?!\d)""",RegexOption.IGNORE_CASE).find(plain)?.groupValues?.get(1).orEmpty()
        val dmrConfigured=dmrId.isNotBlank()&&cc.isNotBlank()
        val kind=if(dmrConfigured)"Pi-Star DMR" else "Pi-Star"
        val detail=listOfNotNull("Semnături dashboard Pi-Star",version.takeIf{it.isNotBlank()}?.let{"Versiune $it"},
            hostname.takeIf{it.isNotBlank()}?.let{"Hostname $it"},dmrId.takeIf{it.isNotBlank()}?.let{"DMR ID $it"},
            cc.takeIf{it.isNotBlank()}?.let{"Color Code $it"}).joinToString(" • ")
        return ServiceEvidence(ip,"HTTP",kind,detail,port,url,model=listOf("Pi-Star",version).filter{it.isNotBlank()}.joinToString(" "),deviceType=kind,hostName=hostname)
    }
    /** Public dashboard signatures read from upstream structures; no admin endpoints or JS. */
    fun radioWebEvidence(ip:String,port:Int,url:String,html:String):ServiceEvidence?{
        val raw=html.take(49152)
        val plain=raw.replace(Regex("""<[^>]*>""")," ").replace("&nbsp;"," ",true).replace(Regex("""\s+""")," ").trim()
        val title=Regex("""<title\b[^>]*>([^<]{1,200})</title>""",RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)?.trim().orEmpty()
        fun rx(pattern:String)=Regex(pattern,RegexOption.IGNORE_CASE)
        val roMeta=rx("""<meta\b[^>]*content\s*=\s*["']RoLinkX Dashboard["'][^>]*>""").containsMatchIn(raw)
        val roTitle=title.startsWith("RoLinkX Dashboard",true)
        val wHeading=rx("""<h1\b[^>]*>\s*WPSD\b""").containsMatchIn(raw)
        val wMarker=rx("""(?:WPSD Update|/mmdvmhost/|/admin/update\.php)""").containsMatchIn(raw)
        val role=when{
            roMeta&&roTitle->"RoLinkX"
            wHeading&&wMarker->"WPSD"
            else->return null
        }
        val host=if(role=="RoLinkX")title.substringAfter(" - ","").trim().take(80) else ""
        val dmr=rx("""\bDMR\s+ID\s*:?\s*(\d{6,9})(?!\d)""").find(plain)?.groupValues?.get(1).orEmpty()
        val cc=rx("""\bDMR\s+CC\s*:?\s*(1[0-5]|[0-9])(?!\d)""").find(plain)?.groupValues?.get(1).orEmpty()
        val type=if(role=="WPSD"&&dmr.isNotBlank()&&cc.isNotBlank())"WPSD DMR" else role
        val detail=listOfNotNull("Semnături dashboard "+role,host.takeIf{it.isNotBlank()}?.let{"Hostname $it"},dmr.takeIf{it.isNotBlank()}?.let{"DMR ID $it"},cc.takeIf{it.isNotBlank()}?.let{"Color Code $it"}).joinToString(" • ")
        return ServiceEvidence(ip,"HTTP",type,detail,port,url,model=role,deviceType=type,hostName=host)
    }
    fun httpInfo(ip:String,port:Int):ServiceEvidence? {
        val root="${if(port in setOf(443,8443,8006))"https" else "http"}://$ip:$port/"
        fun read(initial:String):ServiceEvidence?=runCatching{
            var raw=initial
            repeat(3){
                val url=sameHostUrl(raw,ip)?:return null
                val c=url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
                try{
                    c.connectTimeout=if(raw.contains("/rolink"))1800 else 850;c.readTimeout=if(raw.contains("/rolink"))1800 else 850;c.instanceFollowRedirects=false;c.requestMethod="GET";c.setRequestProperty("User-Agent","RadioIoT/0.22")
                    c.setRequestProperty("Accept","text/html,application/xhtml+xml,*/*;q=0.5")
                    val code=c.responseCode
                    if(code in 300..399){
                        raw=DeviceCards.safeRedirect(raw,c.getHeaderField("Location").orEmpty(),ip)?:return ServiceEvidence(ip,"HTTP","HTTP","Redirecționare neinspectată • HTTP $code",port,raw)
                        return@repeat
                    }
                    val mime=c.contentType.orEmpty().take(200)
                    if(code==401)DeviceCards.radioAuthEvidence(ip,port,raw,c.getHeaderField("WWW-Authenticate").orEmpty())?.let{return it}
                    val isHtml=mime.contains("html",true)||mime.isBlank()||mime.startsWith("text/",true)
                    val html=if(code in 200..299&&isHtml)c.inputStream.use{dashboardPrefix(it)}else ""
                    DeviceCards.evidence(ip,port,raw,html)?.let{return it}
                    radioWebEvidence(ip,port,raw,html)?.let{return it}
                    piStarEvidence(ip,port,raw,html)?.let{return it}
                    val title=Regex("<title[^>]*>([^<]{1,200})</title>",RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.trim().orEmpty()
                    val name=title.ifBlank{c.getHeaderField("Server")?.take(100)?:"HTTP"}
                    return ServiceEvidence(ip,"HTTP",name,"HTTP $code • $mime"+(if(code==401)" • Autentificare necesară" else "")+(c.getHeaderField("Server")?.take(60)?.let{" • Server: "+it}?:"")+(WebIdentity.signature("","",html)?.let{" • "+it.product}?:""),port,raw)
                }finally{c.disconnect()}
            }
            null
        }.getOrNull()
        val base=read(root)
        if(base?.deviceType?.isNotBlank()==true)return base
        // Known status page: GET only, no admin/control/config endpoints.
        if(port in setOf(80,81,443,8080,8443)&&!Thread.currentThread().isInterrupted){
            val spot=read(root+"rolink/")
            if(spot?.deviceType in setOf("RoLink Spot","RoLinkX","SvxLink","RoLink Auth"))return spot
            // Some dashboard versions expose the index directly, rather than a directory default.
            if(spot?.detail?.contains("HTTP 404")==true||spot?.detail?.contains("HTTP 403")==true){
                val index=read(root+"rolink/index.php")
                if(index?.deviceType in setOf("RoLink Spot","RoLinkX","SvxLink","RoLink Auth"))return index
            }
        }
        return base
    }
    fun description(ev:ServiceEvidence):ServiceEvidence?=runCatching{
        require(ev.source=="SSDP");val url=sameHostUrl(ev.url,ev.ip)?:return null
        val c=url.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{c.connectTimeout=1000;c.readTimeout=1000;c.instanceFollowRedirects=false;require(c.responseCode==200)
            val e=xml(c.inputStream.use{bounded(it,65536)})?:return null
            ServiceEvidence(ev.ip,"UPnP XML",tag(e,"friendlyName").ifBlank{"UPnP"},listOf("Producător: "+tag(e,"manufacturer"),"Model: "+tag(e,"modelName"),"Tip: "+tag(e,"deviceType"),"Servicii: "+(0 until e.getElementsByTagNameNS("*","serviceType").length).take(16).joinToString{e.getElementsByTagNameNS("*","serviceType").item(it).textContent.take(120)}).joinToString(" • "),ev.port,ev.url,tag(e,"manufacturer"),tag(e,"modelName"),tag(e,"deviceType"))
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
            if(manufacturer.isNotBlank()||model.isNotBlank())out.add(ServiceEvidence(ev.ip,"ONVIF Info","$manufacturer $model","Firmware: "+tag(info,"FirmwareVersion"),url.port,url.toString(),manufacturer,model))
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
    /** Device announcements are evidence, not cryptographic proof; port numbers alone are hints. */
    fun profile(host:FoundHost,ev:List<ServiceEvidence>):DeviceProfile{
        fun norm(s:String)=s.lowercase(Locale.ROOT)
        fun text(e:ServiceEvidence)=norm(listOf(e.source,e.name,e.detail,e.deviceType,e.model).joinToString(" "))
        val all=ev.joinToString(" "){text(it)}
        data class Candidate(val kind:String,val score:Int,val reason:String)
        val candidates=mutableListOf<Candidate>()
        fun match(kind:String,score:Int,reason:String){candidates.add(Candidate(kind,score,reason))}
        val actions=linkedSetOf<String>()
        val protocols=ev.filter{it.source in setOf("SSDP","UPnP XML","mDNS","TP-Link","Shelly","ONVIF","ONVIF Info","Identitate web","WiZ","Xiaomi miIO")}
        val protocolText=protocols.joinToString(" "){text(it)}
        val manufacturers=linkedMapOf("mercusys" to "MERCUSYS","tp-link" to "TP-Link","tapo" to "TP-Link (Tapo)","kasa" to "TP-Link (Kasa)","shelly" to "Shelly","synology" to "Synology","qnap" to "QNAP","hikvision" to "Hikvision","dahua" to "Dahua","reolink" to "Reolink","ubiquiti" to "Ubiquiti","mikrotik" to "MikroTik","asus" to "ASUS","d-link" to "D-Link","netgear" to "NETGEAR","brother" to "Brother","canon" to "Canon","epson" to "Epson","samsung" to "Samsung","sonos" to "Sonos","apple" to "Apple","google" to "Google")
        var manufacturer=ev.firstOrNull{it.manufacturer.isNotBlank()}?.manufacturer?:manufacturers.entries.firstOrNull{(k,_)->Regex("""(?<![a-z0-9])"""+Regex.escape(k)+"""(?![a-z0-9])""").containsMatchIn(protocolText)}?.value.orEmpty()
        var model=ev.firstOrNull{it.model.isNotBlank()}?.model.orEmpty()
        val identityHints=NetworkIdentity.hints(host,ev)
        identityHints.forEach{match(it.kind,it.score,it.reason)}
        for(v in ev.filter{it.source=="MAC/OUI"}){
            val n=norm(v.name)
            when{
                "espressif" in n->match("Echipament IoT / modul ESP (posibil)",58,"Furnizorul interfeței MAC: "+v.name)
                "raspberry pi" in n->match("Mini-computer / placă Raspberry Pi (posibil)",60,"Furnizorul interfeței MAC: "+v.name)
                listOf("hikvision","dahua","reolink").any{it in n}&&host.ports.any{it==554||it==8554}->match("Cameră / NVR (probabil)",78,"Furnizor video și serviciu RTSP posibil")
                listOf("brother","epson","canon").any{it in n}&&host.ports.any{it==631||it==9100}->match("Imprimantă (probabil)",79,"Furnizor și port specific imprimantei")
                "sonos" in n->match("Echipament audio Sonos (posibil)",65,"Furnizorul interfeței MAC: "+v.name)
            }
        }
        if(host.reachability=="Telefonul meu")match("Telefonul meu (Android)",100,"Adresă a interfeței proprii")
        if(ev.any{it.source=="Gateway"})match("Router / gateway",100,"Ruta implicită IPv4 a telefonului")
        if(ev.any{it.source in setOf("SSDP","UPnP XML")&&listOf("internetgatewaydevice","wanconnectiondevice","wanipconnection","wanpppconnection","wancommoninterfaceconfig").any{k->k in text(it)}})
            match("Router / gateway",100,"UPnP Internet Gateway / serviciu WAN")
        for(e in protocols){
            val t=text(e)
            val dt=norm(e.deviceType)
            val m=norm(e.model)
            if("tapo" in t||("tp-link" in t&&m.isNotBlank())){
                IdentityHints.tapo(e.model.ifBlank{e.name+" "+e.detail})?.let{hint->
                    if(model.isBlank())model=hint.model
                    if(manufacturer.isBlank())manufacturer="TP-Link (Tapo)"
                    match(hint.kind,if(e.model.isNotBlank())100 else 89,hint.reason)
                }
            }
            if(e.source=="Shelly"||"_shelly._tcp" in t||"shelly" in t)
                IdentityHints.shelly(e.name+" "+e.model+" "+e.deviceType)?.let{match(it.kind,if(e.source=="Shelly")99 else 94,it.reason)}
            if(e.source=="mDNS"){
                // Pi-Star announces its hostname as a DNS-SD instance, including through SMB.
                // The exact name is a useful identity hint, not proof of hardware or enabled RF modes.
                val instance=norm(e.name.trim().trimEnd('.'))
                if(instance=="pi-star"||instance=="pi-star.local"){
                    match("Nod radio digital / Pi-Star (probabil)",88,"Nume anunțat prin mDNS: "+e.name)
                    if(model.isBlank())model="Pi-Star (identitate mDNS)"
                    actions+="Deschide dashboard-ul Pi-Star pentru confirmarea versiunii și modului radio."
                }
                fun txt(key:String)=Regex("""(?:^|[\s•])"""+Regex.escape(key)+"""=([a-z0-9]+)(?=$|[\s•])""",RegexOption.IGNORE_CASE).find(t)?.groupValues?.get(1)
                if("_hap._tcp" in t){
                    val ci=txt("ci")?.toIntOrNull()
                    ci?.let{IdentityHints.homeKit(it)}?.let{match(it,96,"Categorie HomeKit ci="+ci)}
                    match("Accesoriu HomeKit",75,"Serviciu HomeKit fără categorie cunoscută")
                }
                if("_matterc._udp" in t||"_matter._tcp" in t){
                    val raw=txt("dt")
                    val id=raw?.let{if(it.startsWith("0x"))it.drop(2).toIntOrNull(16)else it.toIntOrNull()}
                    id?.let{IdentityHints.matter(it)}?.let{match(it,96,"Tip Matter DT="+id)}
                    match("Dispozitiv Matter",75,"Serviciu Matter fără tip cunoscut")
                }
                if("_ewelink._tcp" in t){
                    val type=txt("type")
                    val kind=when(type){
                        "plug","socket"->"Priză inteligentă"
                        "switch","multiswitch","dimmer"->"Releu / întrerupător inteligent"
                        "sensor","th"->"Senzor / controler de temperatură"
                        "light","bulb"->"Iluminat inteligent"
                        "fan"->"Ventilator inteligent"
                        else->"Dispozitiv eWeLink / Sonoff"
                    }
                    match(kind,if(type in setOf("plug","socket","switch","multiswitch","dimmer","sensor","th","light","bulb","fan"))91 else 75,"Serviciu eWeLink; tip "+(type?:"nedeclarat"))
                }
                if("_esphomelib" in t){
                    val name=norm(e.name)
                    val hint=when{
                        Regex("""(?:^|[-_ ])(?:temperature|temperatura|thermometer|temp)(?:$|[-_ ])""").containsMatchIn(name)->"Senzor de temperatură ESPHome"
                        Regex("""(?:^|[-_ ])(?:humidity|umiditate)(?:$|[-_ ])""").containsMatchIn(name)->"Senzor de umiditate ESPHome"
                        Regex("""(?:^|[-_ ])(?:motion|pir)(?:$|[-_ ])""").containsMatchIn(name)->"Senzor de mișcare ESPHome"
                        Regex("""(?:^|[-_ ])(?:relay|releu)(?:$|[-_ ])""").containsMatchIn(name)->"Releu ESPHome"
                        Regex("""(?:^|[-_ ])(?:plug|priza)(?:$|[-_ ])""").containsMatchIn(name)->"Priză ESPHome"
                        else->null
                    }
                    if(hint!=null)match(hint,89,"Nume anunțat ESPHome; tip probabil")
                }
            }
            if(e.source=="TP-Link"){
                when {
                    dt.endsWith(".plug")||dt.endsWith(".smartplug")||dt.endsWith(".tapoplug")||dt.endsWith(".kasaplug")||dt=="plug" -> match("Priză inteligentă",100,"TP-Link: tip de dispozitiv plug")
                    dt.endsWith(".bulb")||dt.endsWith(".tapobulb")||dt.endsWith(".kasabulb")||dt.endsWith(".lightstrip")||dt=="bulb" -> match("Iluminat inteligent",100,"TP-Link: tip de dispozitiv iluminat")
                    dt.endsWith(".ipcamera")||dt.endsWith(".camera")||dt.endsWith(".doorbell") -> match("Cameră IP / sonerie video",100,"TP-Link: familie video")
                    dt.endsWith(".hub")||dt.endsWith(".tapohub")||dt.endsWith(".kasahub") -> match("Hub smart home",100,"TP-Link: familie hub")
                    dt.endsWith(".switch")||dt.endsWith(".taposwitch")||dt.endsWith(".kasaswitch") -> match("Întrerupător inteligent",100,"TP-Link: familie switch")
                    dt.endsWith(".sensor")||dt.endsWith(".taposensor") -> match("Senzor inteligent",95,"TP-Link: familie sensor")
                }
                if(Regex("""^(?:hs100|hs103|hs105|hs110|hs300|kp100|kp105|kp115|kp125|kp303|ep10|ep25)(?:\b|\()""").containsMatchIn(m))match("Priză inteligentă / multipriză",98,"Model Kasa identificat")
                if(Regex("""^(?:hs200|hs210|hs220|ks200|ks205|ks220)(?:\b|\()""").containsMatchIn(m))match("Întrerupător inteligent",98,"Model Kasa identificat")
            }
            if(("mercusys" in t||"tp-link" in t||"deco" in t)&&
                Regex("""(?<![a-z0-9])(?:deco[ _-]+(?:x|m|be|xe|s|e)[0-9]+[a-z]*|mr[0-9]+(?:be|g|x)|archer[ _-]+[a-z0-9]+)(?![a-z0-9])""").containsMatchIn(t))
                match("Router / punct de acces Mesh",90,"Model de echipament Wi-Fi anunțat")
            if(e.source=="Shelly"||"_shelly._tcp" in t||"shelly" in t){
                val compact=norm(e.name+" "+e.model+" "+e.deviceType).replace(Regex("[^a-z0-9 ]"),"")
                when{
                    Regex("""(?:shelly|plus|pro)?plug|shplg|splug""").containsMatchIn(compact)->match("Priză inteligentă",98,"Identitate Shelly Plug")
                    Regex("""(?:shelly|pro)?[34]?em(?:mini|50|3|g[234]|gen[234]|$| )|shem|she3m|energy meter""").containsMatchIn(compact)->match("Contor energie",98,"Identitate Shelly EM / 3EM")
                    Regex("""shsw|shdm|shelly(?:plus|pro)?[124]|(?:plus|pro)[124](?:pm)?|[12]pmmini|relay|dimmer""").containsMatchIn(compact)->match("Releu / întrerupător inteligent",95,"Identitate Shelly releu / dimmer")
                    else->match("Dispozitiv Shelly IoT",80,"Serviciu sau identitate Shelly")
                }
            }
        }
        for(e in ev.filter{it.source=="HTTP"}){
            val n=norm(e.name)
            if(e.deviceType in setOf("Pi-Star","Pi-Star DMR")){
                match(if(e.deviceType=="Pi-Star DMR")"Nod radio digital DMR / Pi-Star" else "Nod radio digital / Pi-Star (MMDVM)",98,"Identitate Pi-Star confirmată prin semnături HTML distincte")
                if(model.isBlank())model=e.model.ifBlank{"Pi-Star"}
                actions+="Deschide dashboard-ul Pi-Star. Pentru configurare folosește autentificarea proprie."
            }
            when(e.deviceType){
                "WPSD","WPSD DMR"->{match(if(e.deviceType=="WPSD DMR")"Nod radio digital DMR / WPSD" else "Nod radio digital / WPSD (MMDVM)",98,"Semnături dashboard WPSD");if(model.isBlank())model=e.model;actions+="Deschide dashboard-ul WPSD."}
                "RoLink Auth"->{match("Nod radio RoLink / SvxLink (probabil)",84,"Realm HTTP specific; necesită autentificare");if(model.isBlank())model=e.model}
                "RoLinkX","RoLink Spot","SvxLink"->{match("Nod radio RoLink / SVXLink",98,"Semnături dashboard "+e.deviceType);if(model.isBlank())model=e.deviceType;actions+="Deschide dashboard-ul RoLink. Comenzile radio necesită confirmare manuală."}
            }
            val webHints=listOf(
                Triple("dire wolf","TNC / APRS Dire Wolf","Dire Wolf"),Triple("meshcore","Nod / gateway MeshCore","MeshCore"),Triple("meshtastic","Nod / gateway Meshtastic","Meshtastic"),Triple("openwebrx","Receptor SDR / OpenWebRX","OpenWebRX"),Triple("kiwisdr","Receptor SDR / KiwiSDR","KiwiSDR"),
                Triple("svxlink dashboard","Nod radio / SVXLink","SVXLink"),Triple("proxmox virtual environment","Server de virtualizare Proxmox","Proxmox VE"),
                Triple("synology diskstation","NAS / stocare Synology","DiskStation"),Triple("qnap","NAS / stocare QNAP (probabil)","QNAP"),
                Triple("openwrt","Router / OpenWrt (probabil)","OpenWrt"),Triple("mikrotik routeros","Router MikroTik","RouterOS"),
                Triple("frigate","Server NVR Frigate (probabil)","Frigate"),Triple("node-red","Server automatizări Node-RED","Node-RED"),
                Triple("octoprint","Server imprimantă 3D OctoPrint","OctoPrint"),Triple("pi-hole","Server DNS Pi-hole","Pi-hole"),
                Triple("unifi network","Controler rețea UniFi","UniFi Network"),Triple("grafana","Server monitorizare Grafana","Grafana"),
                Triple("jellyfin","Server multimedia Jellyfin","Jellyfin"))
            for((token,kind,label) in webHints)if(n==token||n.startsWith(token+" ")||n.startsWith(token+" -")||n.endsWith(" - "+token)){
                match(kind,85,"Titlu HTTP specific: "+e.name);if(model.isBlank())model=label
            }
            if("tapo" in n)IdentityHints.tapo(n)?.let{hint->if(model.isBlank())model=hint.model;if(manufacturer.isBlank())manufacturer="TP-Link (Tapo)";match(hint.kind,80,"Titlu HTTP: "+hint.reason)}
            if("shelly" in n)IdentityHints.shelly(n)?.let{if(manufacturer.isBlank())manufacturer="Shelly";match(it.kind,80,"Titlu HTTP: "+it.reason)}
        }
        for(e in ev){
            when(e.source){
                "Identitate web"->{val hub=norm(e.model);match(when{e.deviceType!="Dispozitiv Google Cast"->e.deviceType;"hub" in hub->"Ecran inteligent Google";Regex("mini|home|audio").containsMatchIn(hub)->"Boxă inteligentă Google";else->"Dispozitiv Google Cast"},99,"Identitate publică citită din dispozitiv: "+e.detail)}
                "HTTP"->WebIdentity.signature(e.name,e.detail)?.let{match(it.kind,84,"Pagina web se prezintă ca „"+e.name.take(60)+"”");if(model.isBlank())model=it.product}
                "Certificat TLS"->if(e.deviceType.isNotBlank())match(e.deviceType,82,"Certificat emis pentru "+e.name)
                "mDNS"->{
                    val t=norm(e.deviceType+" "+e.detail)
                    mdnsKinds.filter{it.first in t}.forEach{match(it.second,it.third,"Serviciu anunțat "+it.first.trim('.','_'))}
                    if("_googlecast." in t){val m=norm(e.model);if("hub" in m)match("Ecran inteligent Google",94,"Model Google Cast") else if(Regex("mini|nest audio|google home").containsMatchIn(m))match("Boxă inteligentă Google",94,"Model Google Cast")}
                    appleKinds.firstOrNull{(k,_)->Regex("^"+k+"[A-Za-z]*[0-9]+,[0-9]+$").matches(e.model)}?.let{match(it.second,97,"Model Apple anunțat: "+e.model);if(manufacturer.isBlank())manufacturer="Apple"}
                }
            }
        }
        for(e in ev.filter{it.source in setOf("Xiaomi miIO","WiZ","Tuya")})match(e.deviceType,if(e.source=="WiZ")96 else 86,"Răspuns propriu: "+e.detail)
        for(e in ev.filter{it.source in setOf("mDNS","NetBIOS","DNS PTR","Router inventory","UPnP XML")})for(n in listOf(e.hostName,e.name).filter{it.isNotBlank()}.distinct())
            HostNames.match(n)?.let{m->match(m.kind,m.score,"Nume anunțat: "+n);if(manufacturer.isBlank())manufacturer=m.maker}
        // The initial TTL depends on the system: 128 is usual for Windows, 255 for network equipment. Some small modules use them too.
        ev.firstOrNull{it.source=="Ping"}?.name?.substringAfter("TTL ")?.toIntOrNull()?.let{ttl->when(ttl){in 65..128->match("Calculator Windows (posibil)",45,"TTL "+ttl+", obișnuit la Windows");in 129..255->match("Echipament de rețea sau modul IoT (posibil)",40,"TTL "+ttl+", obișnuit la echipamente de rețea")}}
        if(62078 in host.ports)match("iPhone / iPad",80,"Port de sincronizare Apple 62078 deschis")
        if(8291 in host.ports)match("Router MikroTik",78,"Port WinBox 8291 deschis")
        if(5357 in host.ports||(135 in host.ports&&445 in host.ports))match("Calculator Windows (probabil)",72,"Servicii Windows deschise")
        if(9100 in host.ports||515 in host.ports)match("Imprimantă (probabil)",70,"Port de imprimare deschis")
        if(502 in host.ports)match("Invertor / controler Modbus (posibil)",45,"Port Modbus TCP; nu este citit")
        if("home assistant" in all||"_home-assistant._tcp" in all){match("Home Assistant",90,"Identitate / serviciu Home Assistant");actions+="Deschide interfața HA sau clientul HA din aplicație."}
        if(ev.any{it.source=="ONVIF"&&(it.detail.contains("NetworkVideoTransmitter",true)||it.detail.contains("/type/video_encoder",true))}||ev.any{it.source=="ONVIF Stream"})match("Cameră / encoder ONVIF",96,"Anunț ONVIF video")
        if(ev.any{it.source=="RTSP video"})match("Server video / cameră IP",93,"Flux video confirmat prin SDP")
        if(ev.any{it.source=="RTSP"}||host.ports.any{it==554||it==8554})match("Posibil server RTSP",35,"Port sau răspuns RTSP; nu confirmă o cameră")
        if(ev.any{it.source=="ONVIF"})match("Dispozitiv ONVIF",70,"Anunț ONVIF fără rol video explicit")
        if(host.ports.any{it==554||it==8554}||ev.any{it.source=="ONVIF"||it.source.startsWith("RTSP")})actions+="Verifică URL-ul RTSP exact și autentificarea din manual; deschide în player."
        if("mediarenderer" in protocolText||"_googlecast" in protocolText||"_airplay" in protocolText){match("Dispozitiv multimedia / TV",85,"Serviciu casting / UPnP MediaRenderer");actions+="Folosește aplicația de casting sau control UPnP compatibil."}
        if("mediaserver" in protocolText)match("Server multimedia",85,"UPnP MediaServer")
        if("_ipp" in protocolText||"_pdl-datastream" in protocolText||"device:printer:" in protocolText){match("Imprimantă / server de imprimare",92,"Serviciu IPP sau UPnP Printer");actions+="Configurare IPP / serviciul de imprimare Android."}
        if(("synology" in protocolText||"qnap" in protocolText)&&("_smb" in protocolText||445 in host.ports||"nas" in protocolText))match("NAS / server de stocare",88,"Producător NAS și serviciu de fișiere")
        if("_esphomelib" in all||"esphome" in protocolText){match("Dispozitiv ESPHome",88,"Serviciu ESPHome");actions+="Adaugă integrarea ESPHome în HA; cheia API poate fi necesară."}
        if("_meshcop" in protocolText){match("Router de frontieră Thread",85,"Serviciu MeshCoP");actions+="Folosește integrarea Thread / Matter autorizată."}
        if("_mqtt" in protocolText){match("Broker MQTT",85,"Serviciu MQTT anunțat");actions+="Conectează clientul MQTT cu credențialele proprii."}
        else if(host.ports.any{it==1883||it==8883}){match("Posibil broker MQTT",35,"Port MQTT uzual");actions+="Conectează clientul MQTT cu credențialele proprii."}
        if("device:binarylight:" in protocolText||"device:dimmablelight:" in protocolText)match("Iluminat inteligent",90,"Tip UPnP de iluminat")
        if("device:smartplug:" in protocolText)match("Priză inteligentă",90,"Tip UPnP SmartPlug")
        if("device:motionsensor:" in protocolText)match("Senzor de mișcare",90,"Tip UPnP MotionSensor")
        if("device:temperaturesensor:" in protocolText)match("Senzor de temperatură",90,"Tip UPnP TemperatureSensor")
        if("device:sensor:" in protocolText)match("Senzor inteligent",85,"Tip UPnP Sensor")
        if(6053 in host.ports)actions+="Port API ESPHome posibil; confirmă în HA înainte de control."
        if(1880 in host.ports)actions+="Posibil Node-RED; verifică interfața web."
        if(6668 in host.ports)actions+="Posibil protocol Tuya LAN; necesită ID/cheie proprie."
        if(22 in host.ports)actions+="SSH cu utilizatorul și cheia/parola proprie."
        if(445 in host.ports)actions+="Posibil SMB; folosește un client de fișiere autorizat."
        if(1234 in host.ports)actions+="Posibil RTL-TCP; conectează receptorul doar manual (poate fi ocupat)."
        if(4532 in host.ports){match("Posibil server control stație Hamlib",35,"Port uzual rigctld; nu confirmă serviciul");actions+="Posibil Hamlib rigctld. Nu sunt trimise automat comenzi radio."}
        if(4533 in host.ports)actions+="Posibil Hamlib rotctld; nu sunt trimise comenzi rotor."
        if(12345 in host.ports)actions+="Posibil FLRig sau alt serviciu; portul singur nu identifică programul."
        if(host.ports.any{it in webPorts}||ev.any{it.source=="HTTP"})actions+="Deschide interfața web; autentificare dacă este cerută."
        val primary=candidates.maxByOrNull{it.score}
        val chosenHint=identityHints.filter{it.kind==primary?.kind}.maxByOrNull{it.score}
        if(model.isBlank()&&chosenHint!=null)model=chosenHint.model
        ModelNames.table?.friendly(model)?.let{n->if(manufacturer.isBlank())manufacturer=if(ModelNames.table?.apple(model)!=null)"Apple" else n.substringBefore(' ');
            if(candidates.none{it.score>=80}&&ModelNames.table?.phone(model)!=null)match("Telefon / tabletă Android",80,"Model anunțat: "+model);model="$n ($model)"}
        val opaque=Regex("[0-9a-fA-F-]{20,}")
        val name=ev.firstOrNull{it.hostName.isNotBlank()&&!opaque.matches(it.hostName)}?.hostName
            ?:ev.firstOrNull{it.source in setOf("DNS PTR","NetBIOS","mDNS","UPnP XML")&&it.name.isNotBlank()}?.name.orEmpty()
        val macs=ev.filter{it.source!="MAC/OUI"}.mapNotNull{NetworkIdentity.mac(it.mac)}.distinct()
        val mac=macs.singleOrNull().orEmpty()
        val macVendor=if(mac.isBlank())"" else ev.firstOrNull{it.source=="MAC/OUI"&&NetworkIdentity.mac(it.mac)==mac}?.name.orEmpty()
        val os=if(host.reachability=="Telefonul meu")"Android" else chosenHint?.os.orEmpty().ifBlank{identityHints.firstOrNull{it.os.isNotBlank()}?.os.orEmpty()}
        if(manufacturer.isBlank()&&chosenHint!=null){
            manufacturer=when{
                chosenHint.kind.startsWith("Telefon Samsung")||chosenHint.kind.startsWith("Tabletă Samsung")||chosenHint.kind.startsWith("Ceas Samsung")->"Samsung (model anunțat)"
                chosenHint.kind.startsWith("Telefon Apple")||chosenHint.kind.startsWith("Tabletă Apple")||chosenHint.kind.startsWith("Calculator Apple")->"Apple (nume/model anunțat)"
                else->""
            }
        }
        val peripherals=ev.filter{it.source=="USB inventory"}.map{it.name}.distinct()
        val radioApps=ev.filter{it.source=="App inventory"}.map{it.name}.distinct()
        val confidence=when{primary==null->"Necunoscută";primary.score>=95->"Ridicată";primary.score>=70->"Medie";else->"Scăzută"}
        val reasons=candidates.sortedByDescending{it.score}.map{it.reason}.distinct().take(5)
        return DeviceProfile(primary?.kind?:"Tip necunoscut – informații insuficiente",ev.map{it.source+": "+it.name+" • "+it.detail},actions.toList(),manufacturer,model,confidence,reasons,name,mac,macVendor,os,peripherals,radioApps)
    }
}

