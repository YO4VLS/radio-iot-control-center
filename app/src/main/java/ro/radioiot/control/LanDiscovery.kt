package ro.radioiot.control

import java.net.InetAddress
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.InetSocketAddress
import java.net.Socket
import java.net.ConnectException

data class LocalAddress(val name:String,val address:String,val prefix:Int)
data class FoundHost(val address:String,val reachability:String,val ports:List<Int>)
object LanDiscovery {
    fun ipValue(s:String):Long?{
        val p=s.trim().split('.');if(p.size!=4)return null
        var n=0L
        for(x in p){if(x.isEmpty()||x.any{!it.isDigit()})return null;val v=x.toIntOrNull()?:return null;if(v !in 0..255)return null;n=(n shl 8) or v.toLong()}
        return n
    }
    fun ipString(n:Long)=listOf(24,16,8,0).joinToString("."){((n shr it) and 255).toString()}
    fun mask(prefix:Int):Long {require(prefix in 0..32);return if(prefix==0)0 else (0xffffffffL shl (32-prefix)) and 0xffffffffL}
    fun privateIp(n:Long)=n ushr 24==10L || n ushr 20==0xac1L || n ushr 16==0xc0a8L || n ushr 16==0xa9feL
    fun addresses():List<LocalAddress>{
        val list=ArrayList<LocalAddress>()
        for(net in java.util.Collections.list(NetworkInterface.getNetworkInterfaces()?:return emptyList())){
            if(!net.isUp||net.isLoopback)continue
            for(a in net.interfaceAddresses){val v=a.address;if(v is Inet4Address||v is java.net.Inet6Address)list.add(LocalAddress(net.name,v.hostAddress?:continue,a.networkPrefixLength.toInt()))}
        }
        return list
    }
    /** At most 254 hosts, private IPv4 only. /31 and /32 are excluded for discovery. */
    fun targets(cidr:String):List<String>{
        val p=cidr.trim().split('/');require(p.size==2){"Folosește IP/prefix (ex. 192.168.1.0/24)"}
        val n=ipValue(p[0])?:throw IllegalArgumentException("IPv4 invalid")
        val prefix=p[1].toIntOrNull()?:throw IllegalArgumentException("Prefix invalid")
        require(prefix in 24..30){"Scanează câte o subrețea /24…/30"}
        val m=mask(prefix);val start=n and m;val end=start or (m xor 0xffffffffL)
        require(privateIp(start)&&privateIp(end)){"Doar IPv4 privat sau link-local"}
        return ((start+1) until end).map{ipString(it)}
    }
    fun suggested(a:LocalAddress):String?{
        val n=ipValue(a.address)?:return null;if(!privateIp(n)||a.prefix !in 1..30)return null
        val p=maxOf(24,a.prefix);return "${ipString(n and mask(p))}/$p"
    }
    /** Normal TCP connection attempts; no authentication, service requests or payloads. */
    fun probe(address:String,ports:IntArray,timeout:Int=250):FoundHost?{
        val ip=InetAddress.getByName(address)
        val reachable=runCatching{ip.isReachable(timeout)}.getOrDefault(false)
        var refused=false;val open=ArrayList<Int>()
        for(port in ports){
            if(Thread.currentThread().isInterrupted)return null
            try{Socket().use{it.connect(InetSocketAddress(ip,port),timeout);open.add(port)}}
            catch(e:ConnectException){if(e.message?.contains("refused",ignoreCase=true)==true||e.message?.contains("ECONNREFUSED",ignoreCase=true)==true)refused=true}
            catch(_:Exception){}
        }
        return if(reachable||open.isNotEmpty()||refused)FoundHost(address,if(reachable)"reachability" else if(open.isNotEmpty())"TCP activ" else "TCP refuzat",open) else null
    }
}
