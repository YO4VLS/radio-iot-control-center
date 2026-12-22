package ro.radioiot.control

import java.net.InetAddress
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.InetSocketAddress
import java.net.ConnectException
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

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
    const val PRESENT="Prezent, fără răspuns"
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
    /** Normal TCP connection attempts, several ports at once; no authentication, service requests or payloads.
     * A refused connection also proves that the host is there. */
    fun probe(address:String,ports:IntArray,timeout:Int=250):FoundHost?{
        val ip=InetAddress.getByName(address)
        val reachable=runCatching{ip.isReachable(timeout)}.getOrDefault(false)
        var refused=false;val open=java.util.TreeSet<Int>()
        fun failed(e:Exception){val m=e.message.orEmpty();if(e is ConnectException&&(m.contains("refused",true)||m.contains("ECONNREFUSED",true)))refused=true}
        for(part in ports.toList().chunked(32)){
            if(Thread.currentThread().isInterrupted)return null
            val channels=ArrayList<SocketChannel>()
            try{Selector.open().use{sel->
                for(port in part){
                    val ch=runCatching{SocketChannel.open()}.getOrNull()?:continue
                    channels.add(ch)
                    try{ch.configureBlocking(false);if(ch.connect(InetSocketAddress(ip,port)))open.add(port) else ch.register(sel,SelectionKey.OP_CONNECT,port)}catch(e:Exception){failed(e);runCatching{ch.close()}}
                }
                val end=System.nanoTime()+timeout*1_000_000L
                while(sel.keys().any{it.isValid}){
                    val left=(end-System.nanoTime())/1_000_000;if(left<=0||Thread.currentThread().isInterrupted)break
                    sel.select(left);val it=sel.selectedKeys().iterator()
                    while(it.hasNext()){val k=it.next();it.remove();val ch=k.channel() as SocketChannel
                        try{if(ch.finishConnect())open.add(k.attachment() as Int)}catch(e:Exception){failed(e)}
                        k.cancel();runCatching{ch.close()}
                    }
                }
            }}catch(_:java.io.IOException){}finally{channels.forEach{runCatching{it.close()}}}
        }
        return if(reachable||open.isNotEmpty()||refused)FoundHost(address,if(reachable)"reachability" else if(open.isNotEmpty())"TCP activ" else "TCP refuzat",open.toList()) else null
    }
}
