package ro.radioiot.control
import android.net.nsd.*
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.net.wifi.WifiManager

/**
 * Android NSD may expose an unmodifiable ArrayMap whose EntrySet.toArray()
 * throws UnsupportedOperationException. Iterate entries directly; Kotlin take()
 * on a Collection can otherwise copy it through ArrayList(Collection).
 * Keep TXT output bounded and allow valueless TXT keys.
 */
fun formatMdnsTxt(attributes: Map<String, ByteArray?>): String {
    val result = StringBuilder()
    var count = 0
    for (entry in attributes.entries) {
        if (count >= 12) break
        if (count > 0) result.append(" • ")
        result.append(entry.key.take(100))
        val value = entry.value
        if (value != null) {
            result.append('=').append(value.toString(Charsets.UTF_8).take(100))
        }
        count++
    }
    return result.toString()
}

@Suppress("DEPRECATION")
class MdnsDiscovery(private val context:Context,private val allowed:Set<String>,private val emit:(ServiceEvidence)->Unit){
    private val manager=context.getSystemService(NsdManager::class.java)
    private val handler=Handler(Looper.getMainLooper())
    private val listeners=mutableListOf<NsdManager.DiscoveryListener>()
    private val queue=ArrayDeque<NsdServiceInfo>()
    private val seen=hashSetOf<String>()
    private var active=false;private var busy=false
    private var lock:WifiManager.MulticastLock?=null
    fun start(){
        active=true
        lock=runCatching{context.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("radioiot-discovery").apply{setReferenceCounted(false);acquire()}}.getOrNull()
        for(type in listOf("_shelly._tcp.","_http._tcp.","_https._tcp.","_rtsp._tcp.","_home-assistant._tcp.","_esphomelib._tcp.","_mqtt._tcp.","_ipp._tcp.","_googlecast._tcp.","_ssh._tcp.","_smb._tcp.","_meshcop._udp.","_airplay._tcp.")){
            val listener=object:NsdManager.DiscoveryListener{
                override fun onDiscoveryStarted(t:String){}
                override fun onDiscoveryStopped(t:String){}
                override fun onStartDiscoveryFailed(t:String,error:Int){runCatching{manager.stopServiceDiscovery(this)}}
                override fun onStopDiscoveryFailed(t:String,error:Int){}
                override fun onServiceLost(s:NsdServiceInfo){}
                override fun onServiceFound(s:NsdServiceInfo){handler.post{
                    if(active&&seen.size<100&&seen.add(s.serviceName+"|"+s.serviceType)){queue.add(s);resolveNext()}
                }}
            }
            if(runCatching{manager.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,listener)}.isSuccess)listeners.add(listener)
        }
        handler.postDelayed({close()},12000)
    }
    private fun resolveNext(){
        if(!active||busy||queue.isEmpty())return;busy=true;val s=queue.removeFirst()
        val r=object:NsdManager.ResolveListener{
            override fun onResolveFailed(info:NsdServiceInfo,error:Int){handler.post{busy=false;resolveNext()}}
            override fun onServiceResolved(info:NsdServiceInfo){handler.post{
                busy=false;if(!active)return@post
                try {
                    val ip=info.host?.hostAddress
                    if(ip!=null&&ip in allowed){
                        // Faulty TXT metadata must not hide a discovered service.
                        val txt=try { formatMdnsTxt(info.attributes) }
                        catch(e:Exception) { CrashJournal.record(context,"mDNS TXT",e); "" }
                        val detail=if(txt.isBlank()) info.serviceType else "${info.serviceType} • $txt"
                        var manufacturer="";var model=""
                        // Iterate directly, including when Android returns an ArrayMap entry set.
                        try {
                            for(entry in info.attributes.entries){
                                val v=entry.value?.toString(Charsets.UTF_8)?.take(160)?.trim().orEmpty()
                                when(entry.key.lowercase(java.util.Locale.ROOT)){
                                    "manufacturer","vendor"->if(manufacturer.isBlank())manufacturer=v
                                    "model","modelname","md"->if(model.isBlank())model=v
                                }
                            }
                        } catch(_:Exception) {}
                        emit(ServiceEvidence(ip,"mDNS",info.serviceName,detail,info.port,manufacturer=manufacturer,model=model,deviceType=info.serviceType))
                    }
                } catch(e:Exception) {
                    CrashJournal.record(context,"mDNS — rezolvare serviciu",e)
                } finally {
                    resolveNext()
                }
            }}
        }
        if(runCatching{manager.resolveService(s,r)}.isFailure){busy=false;handler.post{resolveNext()}}
    }
    fun close(){active=false;handler.removeCallbacksAndMessages(null);listeners.forEach{runCatching{manager.stopServiceDiscovery(it)}};listeners.clear();queue.clear();lock?.let{runCatching{it.release()}};lock=null}
}
