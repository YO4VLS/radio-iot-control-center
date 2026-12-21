package ro.radioiot.control

import java.io.*
import java.net.*
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom
import java.util.zip.GZIPInputStream

/** Read-only identity hints. These never authenticate a host or infer hardware from a port alone. */
object NetworkIdentity {
    fun cleanName(s:String)=s.trim().trimEnd('.').take(120).filter{!it.isISOControl()}
    fun mac(s:String):String?{
        val x=s.trim().replace(":","").replace("-","").replace(".","").uppercase(Locale.ROOT)
        if(!x.matches(Regex("[0-9A-F]{12}"))||x=="000000000000"||x=="FFFFFFFFFFFF"||x.take(2).toInt(16) and 1!=0)return null
        return x.chunked(2).joinToString(":")
    }
    fun localMac(s:String)=mac(s)?.take(2)?.toInt(16)?.and(2)==2
    /** Legacy Android only, or an explicitly imported/trusted neighbour snapshot. */
    fun arpRows(lines:Sequence<String>):List<ServiceEvidence> = lines.mapNotNull{line->
        val p=line.trim().split(Regex("\\s+"));if(p.size<6)return@mapNotNull null
        val ip=LanDiscovery.ipValue(p[0])?:return@mapNotNull null
        if(!LanDiscovery.privateIp(ip)||p[2].removePrefix("0x").toIntOrNull(16)?.and(2)!=2)return@mapNotNull null
        val m=mac(p[3])?:return@mapNotNull null
        ServiceEvidence(p[0],"ARP","Vecin IPv4","Interfață "+p[5].take(24),mac=m)
    }.distinctBy{it.ip}.take(512).toList()

    private fun u16(b:ByteArray,o:Int):Int {require(o>=0&&o+2<=b.size);return ((b[o].toInt() and 255) shl 8) or (b[o+1].toInt() and 255)}
    private fun put16(o:OutputStream,v:Int){o.write((v ushr 8) and 255);o.write(v and 255)}
    private fun query(id:Int,labels:List<String>,type:Int):ByteArray{
        val o=ByteArrayOutputStream();put16(o,id);put16(o,0x0100);put16(o,1);repeat(3){put16(o,0)}
        labels.forEach{val b=it.toByteArray(Charsets.US_ASCII);require(b.size in 1..63);o.write(b.size);o.write(b)}
        o.write(0);put16(o,type);put16(o,1);return o.toByteArray()
    }
    /** RFC 1002 wildcard node-status query, not SMB authentication. */
    fun nbQuery(id:Int):ByteArray{
        val raw=ByteArray(16);raw[0]=42
        val encoded=buildString{raw.forEach{val u=it.toInt() and 255;append(('A'.code+(u ushr 4)).toChar());append(('A'.code+(u and 15)).toChar())}}
        return query(id,listOf(encoded),0x21).also{it[2]=0;it[3]=0}
    }
    private data class WireName(val text:String,val next:Int)
    private fun wireName(b:ByteArray,start:Int):WireName{
        var p=start;var end=-1;var length=0;val seen=hashSetOf<Int>();val labels=mutableListOf<String>()
        while(true){
            require(p in b.indices&&seen.add(p)&&seen.size<=128)
            val n=b[p].toInt() and 255
            if(n==0){if(end<0)end=p+1;return WireName(labels.joinToString("."),end)}
            if(n and 0xc0==0xc0){require(p+1<b.size);if(end<0)end=p+2;p=((n and 63) shl 8) or (b[p+1].toInt() and 255);continue}
            require(n in 1..63&&p+1+n<=b.size)
            val label=String(b,p+1,n,Charsets.US_ASCII);require(label.all{it.code in 33..126})
            length+=n+1;require(length<=254);labels.add(label);p+=n+1
        }
    }
    private data class Answer(val owner:String,val type:Int,val cls:Int,val offset:Int,val length:Int)
    private fun answers(b:ByteArray,id:Int):List<Answer>{
        require(b.size in 12..4096&&u16(b,0)==id)
        val flags=u16(b,2);require(flags and 0x8000!=0&&flags and 0x780f==0&&flags and 0x0200==0)
        val q=u16(b,4);val a=u16(b,6);require(q<=4&&a<=64)
        var p=12;repeat(q){p=wireName(b,p).next+4;require(p<=b.size)}
        val out=mutableListOf<Answer>();repeat(a){
            val n=wireName(b,p);p=n.next;require(p+10<=b.size)
            val type=u16(b,p);val cls=u16(b,p+2);val len=u16(b,p+8);p+=10;require(p+len<=b.size)
            out.add(Answer(n.text,type,cls,p,len));p+=len
        };return out
    }
    fun parseNbstat(ip:String,b:ByteArray,id:Int):ServiceEvidence?=runCatching{
        val a=answers(b,id).firstOrNull{it.type==0x21&&it.cls==1}?:return null
        require(a.length>=1)
        val count=b[a.offset].toInt() and 255;require(count in 1..64&&1+count*18<=a.length)
        data class NbName(val n:String,val suffix:Int,val group:Boolean)
        val names=(0 until count).mapNotNull{i->
            val o=a.offset+1+i*18;val name=String(b,o,15,Charsets.US_ASCII).trim(' ','\u0000')
            if(name.isBlank()||!name.all{it.code in 33..126}||name.startsWith("__"))null
            else NbName(name,b[o+15].toInt() and 255,u16(b,o+16) and 0x8000!=0)
        }
        val host=names.firstOrNull{!it.group&&it.suffix==0}?:names.firstOrNull{!it.group&&it.suffix==0x20}?:return null
        val group=names.firstOrNull{it.group&&it.suffix==0}?.n.orEmpty()
        val p=a.offset+1+count*18
        val m=if(p+6<=a.offset+a.length)mac((p until p+6).joinToString(""){String.format(Locale.ROOT,"%02X",b[it].toInt() and 255)}).orEmpty() else ""
        val fileServer=names.any{!it.group&&it.suffix==0x20}
        ServiceEvidence(ip,"NetBIOS",cleanName(host.n),listOfNotNull("NBSTAT",group.takeIf{it.isNotBlank()}?.let{"Grup $it"},if(fileServer)"Server de fișiere SMB/Samba" else null).joinToString(" • "),137,hostName=cleanName(host.n),mac=m)
    }.getOrNull()
    fun ptrQuery(ip:String,id:Int):ByteArray{
        require(LanDiscovery.ipValue(ip)!=null);return query(id,ip.split('.').reversed()+listOf("in-addr","arpa"),12)
    }
    fun parsePtr(ip:String,b:ByteArray,id:Int):ServiceEvidence?=runCatching{
        val expected=ip.split('.').reversed().joinToString(".")+".in-addr.arpa"
        val a=answers(b,id).firstOrNull{it.type==12&&it.cls==1&&it.owner.equals(expected,true)}?:return null
        val n=wireName(b,a.offset);require(n.next==a.offset+a.length)
        val name=cleanName(n.text);if(name.isBlank()||name==ip)return null
        ServiceEvidence(ip,"DNS PTR",name,"Nume rezolvat de DNS local",hostName=name)
    }.getOrNull()
    private fun udp(ip:String,port:Int,request:ByteArray,timeout:Int):ByteArray?=runCatching{
        require(LanDiscovery.ipValue(ip)?.let{LanDiscovery.privateIp(it)}==true)
        DatagramSocket().use{s->
            s.connect(InetAddress.getByName(ip),port);s.soTimeout=timeout
            s.send(DatagramPacket(request,request.size));val b=ByteArray(4096);val p=DatagramPacket(b,b.size);s.receive(p);b.copyOf(p.length)
        }
    }.getOrNull()
    fun netbios(ip:String):ServiceEvidence?{
        val id=ThreadLocalRandom.current().nextInt(65536)
        return udp(ip,137,nbQuery(id),350)?.let{parseNbstat(ip,it,id)}
    }
    fun reverse(ip:String,resolvers:List<String>):ServiceEvidence?{
        val id=ThreadLocalRandom.current().nextInt(65536)
        for(dns in resolvers.distinct().take(2))udp(dns,53,ptrQuery(ip,id),400)?.let{parsePtr(ip,it,id)}?.let{return it}
        return null
    }
    /** Passive SSH server greeting, no login/no command. */
    fun ssh(ip:String):ServiceEvidence?=runCatching{
        require(LanDiscovery.ipValue(ip)?.let{LanDiscovery.privateIp(it)}==true)
        Socket().use{s->
            s.connect(InetSocketAddress(ip,22),350);s.soTimeout=500
            val out=ByteArrayOutputStream();val start=System.nanoTime();val input=s.getInputStream()
            while(out.size()<512&&System.nanoTime()-start<600_000_000L){val n=input.read();if(n<0||n==10)break;out.write(n)}
            val banner=out.toString("US-ASCII").trim().take(180)
            if(!banner.startsWith("SSH-"))return null
            ServiceEvidence(ip,"SSH",banner,"Banner server SSH (fără autentificare)",22)
        }
    }.getOrNull()

    data class Hint(val kind:String,val score:Int,val reason:String,val model:String="",val os:String="")
    private fun rx(s:String)=Regex(s,RegexOption.IGNORE_CASE)
    /** Names and advertised services are weighted hints, not proof of a specific device. */
    fun hints(host:FoundHost,ev:List<ServiceEvidence>):List<Hint>{
        val out=mutableListOf<Hint>()
        fun add(kind:String,score:Int,why:String,model:String="",os:String=""){out.add(Hint(kind,score,why,model,os))}
        val named=ev.filter{it.source in setOf("mDNS","NetBIOS","DNS PTR","UPnP XML","Host inventory","Router inventory")}
        for(e in named){
            val name=cleanName(e.hostName.ifBlank{e.name})
            val n=name.lowercase(Locale.ROOT).removeSuffix(".local").removeSuffix(".lan").removeSuffix(".home")
            val t=(e.name+" "+e.detail+" "+e.deviceType+" "+e.model).lowercase(Locale.ROOT)
            val origin=e.source+": "+name
            val hardwareModel=e.model.ifBlank{""}
            IdentityHints.tapo("tapo "+n)?.takeIf{rx("^(h110|p110|p100|l430c|l510|l530)(?:[-_ ].*)?$").matches(n)}?.let{add(it.kind+" TP-Link Tapo (probabil)",84,"Nume model • "+origin,it.model)}
            if(rx("^lg[_-]smart[_-]laundry.*").matches(n))add("Mașină de spălat LG (probabil)",88,"Nume model • "+origin)
            if(rx("^s[0-9]{2}[- ]fe(?:[-_ ].*)?$").matches(n))add("Telefon Samsung Galaxy (probabil)",84,"Nume model • "+origin)

            if(e.source=="Host inventory"){
                if(e.deviceType.contains("Windows",true))add("Calculator Windows • inventar importat",94,"Inventar PC furnizat de utilizator",e.model,e.deviceType)
                else if(e.deviceType.contains("Linux",true))add("Calculator / server Linux • inventar importat",94,"Inventar PC furnizat de utilizator",e.model,e.deviceType)
                else if(e.deviceType.contains("macOS",true))add("Calculator Mac • inventar importat",94,"Inventar PC furnizat de utilizator",e.model,e.deviceType)
            }
            when {
                n=="wpsd"||n=="zumspot"||n=="skybridge"||n=="dvmega-cast"||n=="dvmega-euronode" -> add("Nod radio digital / WPSD (probabil)",88,"Nume specific WPSD • "+origin,"WPSD (nume anunțat)")
                n=="rolink"||n=="rolinkx"||rx("^rolink[-_][a-z0-9]{1,20}$").matches(n)->add("Nod radio RoLink (probabil)",88,"Nume specific RoLink • "+origin,"RoLink (nume anunțat)")
                n=="svxlink"||rx("^svxlink[-_][a-z0-9]{1,20}$").matches(n)->add("Nod radio / SVXLink (probabil)",86,"Nume specific SVXLink • "+origin,"SVXLink")
                n=="mmdvm"||rx("^mmdvm[-_][a-z0-9]{1,20}$").matches(n)->add("Hotspot / repetor MMDVM (probabil)",86,"Nume specific MMDVM • "+origin,"MMDVM")
                n=="pi-star"->add("Nod radio digital / Pi-Star (probabil)",88,"Nume specific Pi-Star • "+origin,"Pi-Star (identitate mDNS/DNS)")
                n=="wires-x"||n=="wiresx"||rx("^wires[-_]?x[-_][a-z0-9]{1,20}$").matches(n)->add("Calculator / nod WIRES-X (probabil)",86,"Nume specific WIRES-X • "+origin,"WIRES-X; HRI neconfirmat")
                n=="rtl-sdr"||n=="rtlsdr"||n=="rtl-tcp"||n=="sdrplay"||n=="openwebrx"||n=="kiwisdr"->add("Server SDR / receptor radio (probabil)",85,"Nume de serviciu SDR • "+origin,name)
                n=="meshcore"||n.startsWith("meshcore-")->add("Nod / gateway MeshCore (probabil)",85,"Nume MeshCore • "+origin,"MeshCore")
                n=="meshtastic"||n.startsWith("meshtastic-")->add("Nod / gateway Meshtastic (probabil)",85,"Nume Meshtastic • "+origin,"Meshtastic")
            }
            // Explicit names/models only; generic Apple/Samsung vendor or open SMB does not imply phone/Windows.
            val sm=rx("(?<![a-z0-9])SM-[A-Z][0-9]{3,4}[A-Z0-9]{0,4}(?![a-z0-9])").find(name+" "+hardwareModel)?.value
            val appleTablet=rx("(?<![a-z0-9])ipad(?:[0-9]+,[0-9]+)?(?![a-z0-9])").containsMatchIn(name+" "+hardwareModel)
            val iPhone=rx("(?<![a-z0-9])iphone(?:[0-9]+,[0-9]+)?(?![a-z0-9])").containsMatchIn(name+" "+hardwareModel)
            if(appleTablet)add("Tabletă Apple iPad (probabil)",91,"Nume/model iPad • "+origin,hardwareModel.ifBlank{"iPad"},"iPadOS")
            else if(iPhone)add("Telefon Apple iPhone (probabil)",91,"Nume/model iPhone • "+origin,hardwareModel.ifBlank{"iPhone"},"iOS")
            else if(rx("(?<![a-z0-9])(?:macbook|imac|mac[- ]?mini|mac[- ]?studio|mac[- ]?pro)(?![a-z0-9])").containsMatchIn(name+" "+hardwareModel))
                add("Calculator Apple Mac (probabil)",91,"Nume/model Mac • "+origin,hardwareModel.ifBlank{name},"macOS")
            else if(sm!=null){
                val tablet=sm.startsWith("SM-T",true)||sm.startsWith("SM-X",true)
                val watch=sm.startsWith("SM-R",true)||sm.startsWith("SM-L",true)
                val phone=sm.take(4).uppercase(Locale.ROOT) in setOf("SM-S","SM-A","SM-G","SM-F","SM-M","SM-N","SM-J","SM-E")
                if(tablet)add("Tabletă Samsung Galaxy (probabil)",90,"Model anunțat "+sm,sm,"Android")
                else if(phone)add("Telefon Samsung Galaxy (probabil)",90,"Model anunțat "+sm,sm,"Android")
                else if(watch)add("Ceas Samsung Galaxy (probabil)",88,"Model anunțat "+sm,sm)
            }else if(rx("^(?:android-[a-f0-9]{4,}|(?:google[-_ ]?)?pixel[-_ ]?[0-9]+(?:[-_ ]?(?:pro|xl|a|fold))?|galaxy[-_ ]?[sam][0-9]+[a-z0-9_-]*|redmi[-_ ](?:note[-_ ])?[0-9]+.*|oneplus[-_ ][0-9]+.*)$" ).matches(n))
                add("Telefon / dispozitiv Android (probabil)",85,"Nume specific Android • "+origin,name,"Android")
            if(rx("^(?:desktop|laptop|win)-[a-z0-9-]{2,}$").matches(n))
                add("Calculator Windows (probabil)",90,"Nume tipic Windows • "+origin,"","Windows")
            else if(rx("(^|[-_ ])(?:pc|laptop|notebook|workstation)([-_ ]|$)").containsMatchIn(n))
                add("Calculator (probabil)",79,"Nume tipic calculator • "+origin)
            if(n=="raspberrypi"||n.startsWith("raspberrypi-")||n=="orangepi"||n.startsWith("orangepi-"))
                add("Mini-computer / SBC (probabil)",83,"Nume de placă SBC • "+origin,name,"Linux probabil")
            if(e.source=="mDNS"){
                if("_androidtvremote2._tcp" in t||"_androidtvremote._tcp" in t)add("Televizor / box Android TV",94,"Serviciu Android TV Remote • "+origin,hardwareModel,"Android TV")
                else if("_adb-tls-connect._tcp" in t||"_adb-tls-pairing._tcp" in t)add("Dispozitiv Android",88,"Serviciu Android Debug Bridge anunțat; fără conectare",hardwareModel,"Android")
                if("_workstation._tcp" in t)add("Calculator / server (probabil)",78,"Serviciu workstation anunțat")
                if("_raop._tcp" in t||"_airplay._tcp" in t)add("Dispozitiv audio/video AirPlay",74,"Serviciu AirPlay/RAOP")
                if("_companion-link._tcp" in t||"_device-info._tcp" in t)add("Dispozitiv Apple compatibil Bonjour (probabil)",72,"Serviciu Apple; modelul depinde de datele TXT")
            }
        }
        for(e in ev.filter{it.source=="SSH"}){
            if(e.name.contains("OpenSSH_for_Windows",true))add("Calculator / server Windows",91,"Banner OpenSSH pentru Windows","","Windows")
            else if(rx("OpenSSH.*(?:Debian|Ubuntu|Raspbian|Alpine)").containsMatchIn(e.name))add("Calculator / server Linux (probabil)",80,"Banner OpenSSH cu distribuție Linux","","Linux")
        }
        if(3389 in host.ports&&ev.any{it.source=="NetBIOS"})add("Calculator / server Windows (probabil)",83,"NetBIOS și port RDP; Samba/proxy nu sunt excluse","","Windows probabil")
        else if(ev.any{it.source=="NetBIOS"})add("Calculator / server SMB (probabil)",72,"Răspuns NetBIOS; poate fi Windows, Linux/Samba sau NAS")
        if(host.ports.containsAll(listOf(135,445))&&!host.ports.contains(3389))add("Posibil calculator / server Windows",65,"Combinație RPC și SMB; sistem neconfirmat","","Windows posibil")
        if(host.ports.containsAll(listOf(135,445,3389)))add("Calculator / server Windows (probabil)",76,"Combinație RPC/SMB/RDP; fără confirmare de sistem","","Windows probabil")
        return out
    }
}

/** Offline IEEE MA-L / MA-M / MA-S lookup, longest assigned prefix first. */
class MacVendorTable private constructor(private val entries:Map<String,String>){
    val size:Int get()=entries.size
    fun lookup(value:String):String?{
        val clean=NetworkIdentity.mac(value)?:return null
        if(NetworkIdentity.localMac(clean))return null
        val x=clean.replace(":","")
        return listOf(9,7,6).firstNotNullOfOrNull{entries[x.take(it)]}
    }
    companion object {
        fun read(input:InputStream):MacVendorTable {
            val entries=HashMap<String,String>()
            GZIPInputStream(input).bufferedReader(Charsets.UTF_8).use{r->
                var n=0
                while(true){val line=r.readLine()?:break;require(++n<=150000)
                    if(line.startsWith("#"))continue
                    val p=line.split('\t',limit=2);if(p.size==2&&p[0].matches(Regex("[0-9A-F]{6}|[0-9A-F]{7}|[0-9A-F]{9}"))&&p[1].length in 1..250)entries[p[0]]=p[1]
                }
            };return MacVendorTable(entries)
        }
    }
}
