package ro.radioiot.control

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper

/** Discovers HA's advertised DNS-SD service; never contacts or authenticates automatically. */
@Suppress("DEPRECATION")
class HaDiscovery(private val c:Context,private val onFound:(String,String)->Unit,private val done:()->Unit){
    private val manager=c.getSystemService(NsdManager::class.java)
    private val handler=Handler(Looper.getMainLooper())
    private val queue=ArrayDeque<NsdServiceInfo>();private val seen=hashSetOf<String>()
    private var active=false;private var busy=false
    private var lock:WifiManager.MulticastLock?=null
    private val listener=object:NsdManager.DiscoveryListener{
        override fun onDiscoveryStarted(type:String){}
        override fun onDiscoveryStopped(type:String){}
        override fun onStartDiscoveryFailed(type:String,error:Int){handler.post{close();done()}}
        override fun onStopDiscoveryFailed(type:String,error:Int){}
        override fun onServiceLost(service:NsdServiceInfo){}
        override fun onServiceFound(service:NsdServiceInfo){handler.post{if(active&&seen.size<20&&seen.add(service.serviceName)){queue.add(service);next()}}}
    }
    fun start(){
        active=true;lock=runCatching{c.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("HA-discovery").apply{setReferenceCounted(false);acquire()}}.getOrNull()
        try{manager.discoverServices("_home-assistant._tcp.",NsdManager.PROTOCOL_DNS_SD,listener);handler.postDelayed({close();done()},12000)}catch(e:Exception){close();done()}
    }
    private fun next(){if(!active||busy||queue.isEmpty())return;busy=true
        try{manager.resolveService(queue.removeFirst(),object:NsdManager.ResolveListener{
            override fun onResolveFailed(info:NsdServiceInfo,error:Int){handler.post{busy=false;next()}}
            override fun onServiceResolved(info:NsdServiceInfo){handler.post{
                busy=false;if(active){
                    val ip=info.host?.hostAddress
                    val address=if(ip!=null&&info.port in 1..65535){if(ip.contains(':'))"http://[${ip.substringBefore('%')}]:${info.port}" else "http://$ip:${info.port}"}else null
                    if(address!=null)onFound(info.serviceName,address)
                    next()
                }
            }}
        })}catch(e:Exception){busy=false;handler.post{next()}}
    }
    fun close(){if(!active)return;active=false;handler.removeCallbacksAndMessages(null);runCatching{manager.stopServiceDiscovery(listener)};runCatching{lock?.release()};lock=null;queue.clear()}
}
