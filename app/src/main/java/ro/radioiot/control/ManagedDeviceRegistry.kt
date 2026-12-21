package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/** Stable local user profiles. The favorite flag only controls visibility on Home. */
data class ManagedDevice(
    val id:String,val name:String,val kind:String,val url:String,val site:String,
    val boundIp:String="",val network:String="",val mac:String="",val favorite:Boolean=true,
    val observedName:String="",val observedProduct:String="",val observedAt:Long=0,
    val observedFields:Map<String,String> = emptyMap(),val observedHost:String=""
)
object ManagedDeviceRegistry {
    fun host(url:String)=runCatching{URI(url).host.orEmpty()}.getOrDefault("")
    fun networkKey(site:String,cidr:String):String{
        val parts=cidr.trim().split('/')
        val ip=parts.firstOrNull()?.let{LanDiscovery.ipValue(it)}
        val n=parts.getOrNull(1)?.toIntOrNull()?.takeIf{it in 0..32}
        val normalized=if(ip!=null&&n!=null)"${LanDiscovery.ipString(ip and LanDiscovery.mask(n))}/$n" else cidr.trim()
        return site.trim().lowercase(Locale.ROOT)+"|"+normalized
    }
    fun find(items:List<ManagedDevice>,ip:String,network:String,site:String,mac:String):ManagedDevice?{
        val normalized=NetworkIdentity.mac(mac).orEmpty()
        fun compatible(d:ManagedDevice)=normalized.isBlank()||d.mac.isBlank()||normalized.equals(d.mac,true)
        val scoped=items.filter{it.network==network&&it.boundIp==ip}
        // Never attach a legacy fallback if we know this IP has a conflicting MAC.
        if(scoped.isNotEmpty())return scoped.lastOrNull{compatible(it)}
        // A unique MAC on the same scan scope can track an address change; do not
        // open a previous IP endpoint until the user checks it or the URL is rewritten.
        if(normalized.isNotBlank()){
            val matching=items.filter{it.network==network&&it.mac.equals(normalized,true)}
            if(matching.size==1){
                val d=matching.first()
                val updatedUrl=runCatching{
                    val uri=URI(d.url);if(uri.host==d.boundIp&&d.boundIp.isNotBlank())
                        URI(uri.scheme,null,ip,uri.port,uri.path,null,null).toASCIIString() else d.url
                }.getOrDefault(d.url)
                return d.copy(boundIp=ip,url=updatedUrl)
            }
        }
        // v0.21 favorite: only URL and site were stored. Recover exact matching IP.
        val legacy=items.filter{it.network.isBlank()&&it.boundIp.isBlank()&&host(it.url)==ip&&
            it.site.trim().equals(site.trim(),true)&&compatible(it)}
        return legacy.lastOrNull()?.copy(boundIp=ip,network=network,mac=normalized)
    }
    fun suggestedKind(name:String,kind:String,url:String):String{
        val text=(name+" "+kind).lowercase(Locale.ROOT)
        val path=runCatching{URI(url).path.orEmpty().lowercase(Locale.ROOT)}.getOrDefault("")
        val generic=kind.isBlank()||kind.contains("probabil",true)||kind.contains("necunoscut",true)||kind.contains("server Linux",true)
        if(generic&&("rolink" in text||"svxlink" in text||path=="/rolink"||path.startsWith("/rolink/")))
            return "Nod RoLink / SvxLink"
        return kind
    }
    fun upsert(items:List<ManagedDevice>,item:ManagedDevice):List<ManagedDevice>{
        val list=items.toMutableList()
        val at=list.indexOfFirst{it.id==item.id}
        if(at>=0)list[at]=item else list.add(item)
        return list
    }
    fun decode(raw:String):List<ManagedDevice> = runCatching{
        val data=JSONArray(raw)
        (0 until data.length()).mapNotNull{n->
            val o=data.optJSONObject(n)?:return@mapNotNull null
            val url=o.optString("url")
            if(url.isNotBlank()&&DeviceCards.safeEndpoint(url)==null)return@mapNotNull null
            val m=o.optJSONObject("observedFields")
            val fields=m?.keys()?.asSequence()?.associateWith{m.optString(it)}.orEmpty()
            ManagedDevice(o.optString("id"),o.optString("name"),o.optString("kind"),url,o.optString("site"),
                o.optString("boundIp"),o.optString("network"),o.optString("mac"),o.optBoolean("favorite",true),
                o.optString("observedName"),o.optString("observedProduct"),o.optLong("observedAt"),fields,o.optString("observedHost"))
        }
    }.getOrDefault(emptyList())
    fun encode(items:List<ManagedDevice>):String{
        val j=JSONArray()
        items.forEach{d->j.put(JSONObject().put("id",d.id).put("name",d.name).put("kind",d.kind).put("url",d.url).put("site",d.site)
            .put("boundIp",d.boundIp).put("network",d.network).put("mac",d.mac).put("favorite",d.favorite)
            .put("observedName",d.observedName).put("observedProduct",d.observedProduct).put("observedAt",d.observedAt)
            .put("observedFields",JSONObject(d.observedFields)).put("observedHost",d.observedHost))}
        return j.toString()
    }
}
