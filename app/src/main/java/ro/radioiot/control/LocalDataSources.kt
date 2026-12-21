package ro.radioiot.control

import java.net.HttpURLConnection
import java.net.URL
import java.net.Proxy
import java.io.ByteArrayOutputStream
import org.json.JSONObject
import org.json.JSONArray
import java.util.Locale

/** Deliberately limited local imports; no redirects, no public IPs, no credential guessing. */
object LocalReadHttp{
    fun url(raw:String):URL{
        val u=URL(raw.trim());require(u.protocol in listOf("http","https")&&u.userInfo==null&&u.ref==null)
        val ip=LanDiscovery.ipValue(u.host);require(ip!=null&&LanDiscovery.privateIp(ip)){"Introdu IPv4 privată explicită; fără domeniu/redirect"}
        return u
    }
    fun request(url:URL,body:String?=null,token:String?=null):String{
        val u=url(url.toString());require(token==null||u.protocol=="https"){"Token permis numai pe HTTPS"}
        val c=u.openConnection(Proxy.NO_PROXY) as HttpURLConnection
        try{
            c.connectTimeout=7000;c.readTimeout=7000;c.instanceFollowRedirects=false
            c.setRequestProperty("Accept","application/json, text/csv, text/plain")
            token?.let{c.setRequestProperty("Authorization","Bearer "+it)}
            if(body!=null){require(u.protocol=="https"){"Autentificare numai HTTPS cu certificat valid"};c.requestMethod="POST";c.doOutput=true;c.setRequestProperty("Content-Type","application/json");c.outputStream.use{it.write(body.toByteArray(Charsets.UTF_8))}}
            require(c.responseCode==200){"HTTP "+c.responseCode}
            return c.inputStream.use{input->val out=ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=input.read(b);if(n<0)break;require(out.size()+n<=512000){"Răspuns prea mare"};out.write(b,0,n)};out.toString("UTF-8")}
        }finally{c.disconnect()}
    }
}
object RouterRead{
    fun parseJson(raw:String,allowed:Set<String>):List<ServiceEvidence>{
        val trimmed=raw.trim()
        val a=if(trimmed.startsWith("["))JSONArray(trimmed) else JSONObject(trimmed).let{it.optJSONArray("dhcp_leases")?:it.optJSONArray("clients")?:it.optJSONArray("devices")?:error("Lipsește lista clients/devices/dhcp_leases")}
        require(a.length()<=2000){"Prea multe intrări"}
        val out=mutableListOf<ServiceEvidence>()
        for(i in 0 until a.length()){
            val j=a.optJSONObject(i)?:continue
            val ip=j.optString("ip").ifBlank{j.optString("ipaddr")}.ifBlank{j.optString("ip_address")}
            if(ip !in allowed)continue
            val name=j.optString("hostname").ifBlank{j.optString("name")}.take(120).filterNot{it.isISOControl()}
            val m=NetworkIdentity.mac(j.optString("mac").ifBlank{j.optString("macaddr")}.ifBlank{j.optString("mac_address")}).orEmpty()
            if(name.isBlank()&&m.isBlank())continue
            val detail=listOf("Router: listă raportată (DHCP nu confirmă online)",j.optString("expires").takeIf{it.isNotBlank()}?.let{"lease $it s"}).filterNotNull().joinToString(" • ")
            out.add(ServiceEvidence(ip,"Router inventory",name.ifBlank{"Client router"},detail,hostName=name,mac=m))
        }
        require(out.isNotEmpty()){"Niciun client în subrețeaua selectată"}
        return out.distinct()
    }
    fun readExport(url:String,allowed:Set<String>):List<ServiceEvidence>{
        val s=LocalReadHttp.request(LocalReadHttp.url(url))
        return if(s.trimStart().startsWith("{")||s.trimStart().startsWith("["))parseJson(s,allowed) else HostInventory.parseRouter(s,allowed)
    }
    fun openWrt(raw:String,user:String,password:String,allowed:Set<String>):List<ServiceEvidence>{
        val u=LocalReadHttp.url(raw);require(u.protocol=="https"&&u.path=="/ubus"){"HTTPS /ubus, certificat valid, cont propriu"}
        require(user.isNotBlank()&&password.isNotBlank())
        fun call(session:String,service:String,method:String,args:JSONObject):JSONObject{
            val req=JSONObject().put("jsonrpc","2.0").put("id",1).put("method","call").put("params",JSONArray().put(session).put(service).put(method).put(args))
            val res=JSONObject(LocalReadHttp.request(u,req.toString())).optJSONArray("result")?:error("Răspuns ubus invalid")
            require(res.optInt(0,-1)==0){"Comandă ubus refuzată (ACL / autentificare)"}
            return res.optJSONObject(1)?:JSONObject()
        }
        val login=call("00000000000000000000000000000000","session","login",JSONObject().put("username",user).put("password",password))
        val session=login.optString("ubus_rpc_session");require(session.matches(Regex("[a-fA-F0-9]{32}"))){"Sesiune neașteptată"}
        try{return parseJson(call(session,"luci-rpc","getDHCPLeases",JSONObject()).toString(),allowed)}
        finally{runCatching{call(session,"session","destroy",JSONObject().put("ubus_rpc_session",session))}}
    }
}
object EcowittRead{
    fun parse(raw:String,id:String,at:Long=0L):List<WeatherReading>{
        val j=JSONObject(raw);val out=mutableListOf<WeatherReading>()
        fun add(suffix:String,key:String,raw:String,unit:String){
            val num=Regex("[-+]?[0-9]+(?:[.,][0-9]+)?").find(raw)?.value?.replace(',','.')?.toDoubleOrNull()?:return
            val u=unit.trim().ifBlank{raw.substringAfter(Regex("[-+]?[0-9]+(?:[.,][0-9]+)?").find(raw)!!.value).trim()}
            WeatherData.normalize("Ecowitt local",id+" "+suffix,key,num,u,at)?.let{out.add(it)}
        }
        val list=j.optJSONArray("common_list")
        if(list!=null)for(i in 0 until list.length()){
            val r=list.optJSONObject(i)?:continue;val v=r.optString("val");val u=r.optString("unit")
            when(r.optString("id").lowercase(Locale.ROOT)){
                "0x01"->add("interior","temperature",v,u)
                "0x02"->add("exterior","temperature",v,u)
                "0x06"->add("interior","humidity",v,u)
                "0x07"->add("exterior","humidity",v,u)
                "0x08"->add("stație (absolută)","pressure",v,u)
                "0x09"->add("stație (nivelul mării)","pressure",v,u)
                "0x0b"->add("exterior","wind_speed",v,u)
                "0x0c"->add("rafală","wind_gust",v,u)
                "0x10"->add("azi","rain",v,u)
            }
        }
        // Known structured WH25 fields; displayed units are taken from the device, never guessed.
        val indoor=j.optJSONArray("wh25")
        if(indoor!=null)for(i in 0 until indoor.length()){
            val r=indoor.optJSONObject(i)?:continue
            for((field,kind,label) in listOf(Triple("intemp","temperature","interior"),Triple("inhumi","humidity","interior"),Triple("abs","pressure","stație (absolută)"),Triple("rel","pressure","stație (nivelul mării)"))){
                val v=r.optString(field);if(v.isNotBlank())add(label,kind,v,"")
            }
        }
        require(out.isNotEmpty()){"Nicio măsurătoare cunoscută cu unitate explicită"}
        return out.distinctBy{it.id+"|"+it.kind}
    }
    fun read(ip:String):List<WeatherReading>{
        val u=LocalReadHttp.url("http://"+ip.trim()+"/get_livedata_info")
        return parse(LocalReadHttp.request(u),u.host,0)
    }
}
