package ro.radioiot.control

import java.net.URI
import java.util.Locale

/** Public, read-only dashboard observations. No inferred telemetry. */
object DeviceCards {
    fun clean(s:String):String=s.replace(Regex("(?is)<!--.*?-->|<(script|style|template|noscript)\\b[^>]*>.*?</\\1\\s*>")," ")
        .replace(Regex("<[^>]*>")," ").replace("&nbsp;"," ",true).replace("&#160;"," ").replace("&deg;","°",true)
        .replace("&amp;","&").replace(Regex("\\s+")," ").trim()
    private fun rx(s:String)=Regex(s,RegexOption.IGNORE_CASE)
    data class Radio(val product:String,val fields:Map<String,String>,val hostname:String,val title:String)
    fun radio(html:String,url:String=""):Radio?{
        val raw=html.take(49152).replace(Regex("(?is)<!--.*?-->|<(script|style|template|noscript)\\b[^>]*>.*?</\\1\\s*>")," ")
        val plain=clean(raw)
        val title=rx("<title\\b[^>]*>([^<]{1,200})</title>").find(raw)?.groupValues?.get(1)?.let(::clean).orEmpty()
        val heading=Regex("<h[1-3]\\b[^>]*>(.*?)</h[1-3]\\s*>",setOf(RegexOption.IGNORE_CASE,RegexOption.DOT_MATCHES_ALL)).findAll(raw).map{clean(it.groupValues[1])}.joinToString(" ")
        val meta=rx("<meta\\b[^>]*content\\s*=\\s*[\"']RoLinkX Dashboard[\"']").containsMatchIn(raw)
        return parseRadio(title,heading,plain,url,meta)
    }
    fun radioRendered(title:String,text:String,url:String):Radio?=
        parseRadio(title.take(200),"",text.take(49152).replace(Regex("\\s+")," ").trim(),url,false)
    private fun parseRadio(title:String,heading:String,plain:String,url:String,meta:Boolean):Radio?{
        val branded=title+" "+heading
        val path=runCatching{URI(url).path.orEmpty().lowercase(Locale.ROOT)}.getOrDefault("")
        val knownPath=path=="/rolink"||path.startsWith("/rolink/")
        val spotTitle=rx("^\\s*RoLink[ _-]*Spot\\b").containsMatchIn(title)
        val spot=rx("\\bRoLink[ _-]*Spot\\b").containsMatchIn(branded)||rx("\\bRoLink[ _-]*Spot\\b").containsMatchIn(plain)
        val svx=rx("\\bSvx[ _-]*Link\\b").containsMatchIn(plain+" "+branded)
        val x=rx("\\bRoLinkX\\s+Dashboard\\b").containsMatchIn(branded)
        val dash=rx("\\bSvxLink\\s+(?:Dashboard|Status)\\b").containsMatchIn(branded)
        val nav=listOf("Status","Control","Config","Info").count{rx("\\b"+it+"\\b").containsMatchIn(plain)}
        val fieldsPresent=listOf("Indicativ|Callsign","Frecven[țt][ăa]|Frequency","Talkgroup|Reflector","Simplex|Duplex","CPU|Hostname").count{rx("\\b(?:$it)\\b").containsMatchIn(plain)}
        val nameRo=rx("\\bRoLink(?:X)?\\b").containsMatchIn(branded+" "+plain)
        val product=when{
            spotTitle && (knownPath||svx||nav>=2||fieldsPresent>=2)->"RoLink Spot"
            spot && (svx||nav>=3||fieldsPresent>=3) && (rx("RoLink[ _-]*Spot").containsMatchIn(branded)||nav>=3||knownPath)->"RoLink Spot"
            x && (svx||meta||knownPath||nav>=2)->"RoLinkX"
            dash && (nav>=2||fieldsPresent>=1||knownPath)->"SvxLink"
            knownPath && nameRo && (svx||nav>=3||fieldsPresent>=3)->"RoLink Spot"
            knownPath && svx && (nav>=2||fieldsPresent>=2)->"SvxLink"
            else->return null
        }
        fun field(labels:String,value:String)=rx("(?<![A-Za-z0-9])(?:$labels)\\s*[:=–-]?\\s*($value)").find(plain)?.groupValues?.get(1)?.trim().orEmpty()
        val fields=linkedMapOf<String,String>()
        fun add(k:String,v:String){if(v.isNotBlank())fields[k]=v.take(80)}
        val call=field("Call[ _-]*sign|Indicativ","[A-Z0-9]{1,3}[0-9][A-Z]{1,5}(?:[-/][A-Z0-9]{1,5})?\\b").ifBlank{
            rx("\\b(?:YO|YP|YR|YQ)[0-9][A-Z]{1,5}\\b").find(branded)?.value.orEmpty()}
        add("Indicativ",call.uppercase(Locale.ROOT))
        val frequency=field("Frecven[țt][ăa]|(?:RX |TX )?Frequency|Freq\\.?","[0-9]{2,4}[.,][0-9]{1,6}\\s*(?:MHz|kHz)?\\b")
        add("Frecvență",frequency)
        add("Mod",field("Mod(?:e)?|Node mode","Simplex|Duplex|Repeater|Repetor"))
        add("Talkgroup",field("Talk\\s*group|TG|Reflector TG|Active TG","(?:TG\\s*)?[0-9]{1,8}\\b"))
        add("Reflector",field("Reflector(?: host)?","[A-Za-z0-9.-]+\\.[A-Za-z0-9.-]+"))
        add("SvxLink",field("SvxLink(?:[ _-]*(?:status|service))?","running|stopped|active|inactive|online|offline|failed|pornit|oprit"))
        add("Temperatură CPU",field("(?:CPU[ _-]*(?:Temperature|Temp\\.?)|Temperatur[ăa]\\s*CPU|Temp(?:erature)?[ _-]*CPU)","-?[0-9]{1,3}(?:[.,][0-9]+)?\\s*°?\\s*C\\b"))
        add("Încărcare sistem",field("(?:CPU[ _-]*(?:Load|Usage)|System[ _-]*Load|Load CPU|[ÎI]nc[ăa]rcare(?: sistem)?)","[0-9]{1,3}(?:[.,][0-9]+)?\\s*%"))
        add("Memorie",field("(?:RAM|Memory)(?: usage)?","[0-9]{1,3}(?:[.,][0-9]+)?\\s*%"))
        add("Versiune",field("(?:Version|Versiune)","(?:v|RS)?[0-9]+(?:[.-][0-9A-Za-z]+)*"))
        add("Platformă",rx("\\b(?:Orange\\s*Pi|Raspberry\\s*Pi)\\s+(?:Zero\\s*[23]?|[2345](?:\\s*Model\\s*[AB])?)\\b").find(plain)?.value.orEmpty())
        val host=field("Hostname|Host name|Nume gazd[ăa]","[A-Za-z0-9][A-Za-z0-9._-]{0,62}\\b")
        return Radio(product,fields,host,product+call.takeIf{it.isNotBlank()}?.let{" – "+it.uppercase(Locale.ROOT)}.orEmpty())
    }
    fun evidence(ip:String,port:Int,url:String,html:String):ServiceEvidence?{
        val r=radio(html,url)?:return null
        return ServiceEvidence(ip,"HTTP",r.title,"Semnături dashboard "+r.product,port,url,model=r.product,deviceType=r.product,hostName=r.hostname,metrics=r.fields)
    }
    fun radioAuthEvidence(ip:String,port:Int,url:String,realm:String):ServiceEvidence?{
        val path=runCatching{URI(url).path.orEmpty().lowercase(Locale.ROOT)}.getOrDefault("")
        val branded=rx("\\b(?:RoLink(?:[ _-]*Spot|X)?|SvxLink)\\b").containsMatchIn(realm)
        if(!branded || !(path=="/rolink"||path.startsWith("/rolink/")||rx("\\b(?:RoLink[ _-]*Spot|SvxLink)\\b").containsMatchIn(realm)))return null
        return ServiceEvidence(ip,"HTTP","RoLink / SvxLink (autentificare)","Realm HTTP specific • identificare probabilă; autentificare necesară",port,url,model="RoLink / SvxLink",deviceType="RoLink Auth")
    }
    fun origin(raw:String):String?=runCatching{
        val u=URI(raw);val scheme=u.scheme.lowercase(Locale.ROOT);require(scheme in setOf("http","https")&&u.host!=null&&u.userInfo==null&&u.port in -1..65535)
        val port=if(u.port>0)u.port else if(scheme=="https")443 else 80
        "$scheme://"+u.host.lowercase(Locale.ROOT)+":$port"
    }.getOrNull()
    fun safeEndpoint(raw:String):String?=runCatching{
        val u=URI(raw.trim());require(origin(raw.trim())!=null&&u.rawQuery==null&&u.rawFragment==null)
        val ip=LanDiscovery.ipValue(u.host)
        // Private IPv4 and Tailscale CGNAT; explicit local/magic DNS names also allowed.
        require(ip?.let{LanDiscovery.privateIp(it)||it ushr 22==0x191L}==true || (ip==null && (u.host.endsWith(".local",true)||u.host.endsWith(".ts.net",true)||!u.host.contains('.'))))
        u.toASCIIString()
    }.getOrNull()
    fun title(p:DeviceProfile,ev:List<ServiceEvidence>,alias:String,ip:String):String{
        val radio=ev.firstOrNull{it.source=="HTTP"&&it.deviceType in setOf("RoLink Spot","RoLinkX","SvxLink","RoLink Auth")}
        return alias.ifBlank{radio?.name.orEmpty().ifBlank{
            listOf(p.manufacturer,p.model).filter{it.isNotBlank()}.distinct().let{parts->if(parts.size==2&&parts[1].contains(parts[0],true))parts[1] else parts.joinToString(" ")}
                .ifBlank{p.name.ifBlank{if(p.confidence=="Necunoscută")"Dispozitiv $ip" else p.kind}}
        }}
    }
    fun icon(kind:String):String{
        val k=kind.lowercase(Locale.ROOT)
        return when{
            listOf("radio","svxlink","rolink","sdr","mmdvm","meshcore","meshtastic","pi-star","wpsd","dire wolf").any{it in k}->"radio"
            listOf("camer","video","nvr","onvif").any{it in k}->"camera"
            listOf("priz","releu","contor","întrerupător").any{it in k}->"plug"
            listOf("router","gateway","mesh","broker").any{it in k}->"router"
            listOf("telefon","tablet").any{it in k}->"phone"
            listOf("server","calculator","mini-computer","nas").any{it in k}->"server"
            "home assistant" in k->"home"
            "senzor" in k->"wave"
            "imprimant" in k->"printer"
            else->"iot"
        }
    }
    fun webUrls(host:FoundHost,ev:List<ServiceEvidence>):List<String>{
        val detected=ev.filter{it.source=="HTTP"}.sortedByDescending{it.deviceType.isNotBlank()}.map{it.url}
        return (detected+host.ports.filter{it in DeviceDiscovery.webPorts}.map{"${if(it in setOf(443,8443,8006))"https" else "http"}://${host.address}:$it/"} ).mapNotNull{safeEndpoint(it)}.distinctBy{origin(it)+runCatching{URI(it).path.ifEmpty{"/"}}.getOrDefault("/")}
    }
    fun safeRedirect(from:String,next:String,ip:String):String?=runCatching{
        val resolved=URI(from).resolve(next)
        require(resolved.host==ip&&resolved.userInfo==null&&resolved.rawQuery==null&&resolved.rawFragment==null&&resolved.scheme in setOf("http","https"))
        // Only same origin or upgrading default HTTP to HTTPS on the same host.
        require(origin(from)==origin(resolved.toString())||(URI(from).scheme=="http"&&resolved.scheme=="https"&&resolved.port in listOf(-1,443)))
        val p=resolved.path.orEmpty().lowercase(Locale.ROOT)
        require(!Regex("(?:logout|reboot|shutdown|restart|delete|reset|action|command|control|config)").containsMatchIn(p))
        resolved.toString()
    }.getOrNull()
}
