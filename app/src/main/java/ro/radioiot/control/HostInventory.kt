package ro.radioiot.control

/** User-imported snapshots, never mistaken for a live or authenticated network response. */
object HostInventory {
    private fun cell(s:String)=s.trim().take(180).filter{!it.isISOControl()}
    private fun allowedIp(ip:String,allowed:Set<String>)=ip in allowed&&LanDiscovery.ipValue(ip)?.let{LanDiscovery.privateIp(it)}==true
    /** Format RADIOIOT-HOSTS/1, tab separated. USB and APP records require a matching HOST record. */
    fun parse(text:String,allowed:Set<String>):List<ServiceEvidence>{
        require(text.length<=512000){"Inventar prea mare"}
        val rows=text.trimStart('\uFEFF').lineSequence().filter{it.isNotBlank()}.take(2001).map{it.split('\t').map(::cell)}.toList()
        require(rows.size<=2000&&rows.firstOrNull()?.firstOrNull()=="RADIOIOT-HOSTS/1"){"Format inventar necunoscut"}
        val hosts=rows.drop(1).filter{it.size>=5&&it[0]=="HOST"&&allowedIp(it[1],allowed)}.distinctBy{it[1]}
        val out=mutableListOf<ServiceEvidence>()
        for(r in hosts){
            val ip=r[1];val name=r[2];val os=r[3]
            val m=NetworkIdentity.mac(r[4]).orEmpty()
            val model=r.getOrElse(5){""}
            out.add(ServiceEvidence(ip,"Host inventory",name,"Inventar PC importat manual • "+os,manufacturer="",model=model,deviceType=os,hostName=name,mac=m))
            for(rec in rows.drop(1).filter{it.size>=3&&it[1]==ip}.take(80)){
                when(rec[0]){
                    "USB"->{
                        val product=rec[2];val id=rec.getOrElse(3){""};val vendor=rec.getOrElse(4){""}
                        if(id.isNotBlank()&&!id.matches(Regex("(?i)[0-9a-f]{4}:[0-9a-f]{4}")))continue
                        val hint=usbHint(product,id,vendor)
                        out.add(ServiceEvidence(ip,"USB inventory",hint.ifBlank{product.ifBlank{"USB "+id}},listOfNotNull(product.takeIf{it.isNotBlank()},id.takeIf{it.isNotBlank()}?.let{"VID:PID $it"},vendor.takeIf{it.isNotBlank()},"Snapshot importat, nu stare live").joinToString(" • ")))
                    }
                    "APP"->{val app=rec[2];if(app.isNotBlank())out.add(ServiceEvidence(ip,"App inventory",app,"Proces radio raportat în snapshot; nu confirmă accesoriul USB"))}
                }
            }
        }
        require(out.isNotEmpty()){"Inventarul nu conține un PC din subrețeaua scanată"}
        return out.distinct()
    }
    fun usbHint(product:String,id:String,vendor:String):String{
        val s=(product+" "+vendor).lowercase(java.util.Locale.ROOT)
        return when{
            "digirig" in s->"Digirig"
            "hri-200" in s||"hri 200" in s->"Yaesu HRI-200"
            "hackrf" in s||id.equals("1d50:6089",true)->"HackRF One / compatibil"
            "rtl-sdr" in s||"rtl2832" in s||Regex("[0-9a-fA-F]{4}:[0-9a-fA-F]{4}").matches(id)&&SdrCatalog.isRtl(id.take(4).toInt(16),id.takeLast(4).toInt(16))->"RTL-SDR / RTL2832U (versiune neconfirmată)"
            Regex("[0-9a-fA-F]{4}:[0-9a-fA-F]{4}").matches(id)&&SdrCatalog.find(id.take(4).toInt(16),id.takeLast(4).toInt(16))!=null->SdrCatalog.find(id.take(4).toInt(16),id.takeLast(4).toInt(16))!!.name
            "nanovna" in s->"NanoVNA"
            "tinysa" in s->"tinySA"
            "yaesu" in s->"Yaesu • "+product
            "kenwood" in s->"Kenwood • "+product
            "icom" in s->"Icom • "+product
            "silicon labs" in s||"cp210" in s||id.equals("10c4:ea60",true)->"Adaptor serial CP210x (nu identifică singur Digirig)"
            "cm108" in s||"cm119" in s||"c-media" in s->"Interfață audio USB C-Media (model radio neconfirmat)"
            "ch340" in s||"ch341" in s||id.equals("1a86:7523",true)->"Adaptor serial CH340/CH341"
            "ftdi" in s||id.equals("0403:6001",true)->"Adaptor serial FTDI"
            else->""
        }
    }
    /** Simple router list import. Header required: ip,mac,hostname. CSV, TSV or semicolon. */
    fun parseRouter(text:String,allowed:Set<String>):List<ServiceEvidence>{
        require(text.length<=512000){"Fișier prea mare"}
        val lines=text.trimStart('\uFEFF').lineSequence().filter{it.isNotBlank()}.take(2001).toList()
        require(lines.size in 2..2000)
        val delim=if('\t' in lines[0])'\t' else if(';' in lines[0])';' else ','
        fun row(s:String):List<String>{
            val out=mutableListOf<String>();val b=StringBuilder();var quoted=false;var i=0
            while(i<s.length){val c=s[i++];when{
                c=='"'&&quoted&&i<s.length&&s[i]=='"'->{b.append('"');i++}
                c=='"'->quoted=!quoted
                c==delim&&!quoted->{out.add(cell(b.toString()));b.setLength(0)}
                else->b.append(c)
            }}
            require(!quoted){"CSV invalid"};out.add(cell(b.toString()));return out
        }
        val header=row(lines[0]).map{it.lowercase(java.util.Locale.ROOT)}
        val ipCol=header.indexOf("ip");val macCol=header.indexOf("mac");val nameCol=header.indexOf("hostname")
        require(ipCol>=0&&macCol>=0&&nameCol>=0){"Antet obligatoriu: ip,mac,hostname"}
        val out=lines.drop(1).mapNotNull{line->
            val r=row(line);val ip=r.getOrElse(ipCol){""};if(!allowedIp(ip,allowed))return@mapNotNull null
            val mac=NetworkIdentity.mac(r.getOrElse(macCol){""}).orEmpty();val n=r.getOrElse(nameCol){""}
            if(mac.isBlank()&&n.isBlank())return@mapNotNull null
            ServiceEvidence(ip,"Router inventory",n.ifBlank{"Client router"},"Listă router importată manual; IP/MAC nu sunt confirmate live",hostName=n,mac=mac)
        }.distinctBy{it.ip}
        require(out.isNotEmpty()){"Niciun client din subrețeaua scanată"}
        return out
    }
}
