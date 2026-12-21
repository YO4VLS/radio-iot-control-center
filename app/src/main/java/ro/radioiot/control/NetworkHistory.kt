package ro.radioiot.control
import org.json.JSONArray
import org.json.JSONObject

/** Explicit per-site historical snapshot. Missing response never means offline.
 * IP matches are location observations, not proof of persistent identity. */
object NetworkHistory{
    data class Device(val ip:String,val mac:String,val name:String,val kind:String)
    data class Snapshot(val time:Long,val devices:List<Device>)
    data class Changes(val added:List<Device>,val missing:List<Device>,val changed:List<Pair<Device,Device>>,val moved:List<Pair<Device,Device>>)
    fun diff(old:List<Device>,current:List<Device>):Changes{
        val a=old.associateBy{it.ip};val b=current.associateBy{it.ip}
        val added=current.filter{it.ip !in a};val missing=old.filter{it.ip !in b}
        val changed=current.mapNotNull{v->val prev=a[v.ip]?:return@mapNotNull null
            val x=NetworkIdentity.mac(prev.mac);val y=NetworkIdentity.mac(v.mac)
            if(x!=null&&y!=null&&x!=y)prev to v else null}
        // A public MAC unique within each snapshot is evidence of an IP change,
        // not definitive identification; locally administered addresses excluded.
        fun unique(list:List<Device>)=list.mapNotNull{d->NetworkIdentity.mac(d.mac)?.takeIf{!NetworkIdentity.localMac(it)}?.let{it to d}}.groupBy({it.first},{it.second}).filterValues{it.size==1}.mapValues{it.value.first()}
        val prior=unique(old);val now=unique(current)
        val moved=now.mapNotNull{(mac,v)->prior[mac]?.takeIf{it.ip!=v.ip}?.let{it to v}}
        return Changes(added,missing,changed,moved)
    }
    fun encode(snapshots:List<Snapshot>):String=JSONArray().apply{
        snapshots.takeLast(8).forEach{s->put(JSONObject().put("time",s.time).put("devices",JSONArray().apply{s.devices.take(254).forEach{d->
            put(JSONObject().put("ip",d.ip).put("mac",d.mac).put("name",d.name.take(150)).put("kind",d.kind.take(150)))
        }}))}
    }.toString()
    fun decode(text:String):List<Snapshot>{
        if(text.length>1_000_000)return emptyList()
        val a=runCatching{JSONArray(text)}.getOrDefault(JSONArray())
        return (maxOf(0,a.length()-8) until a.length()).mapNotNull{i->
            val o=a.optJSONObject(i)?:return@mapNotNull null;val d=o.optJSONArray("devices")?:return@mapNotNull null
            Snapshot(o.optLong("time"),(0 until minOf(254,d.length())).mapNotNull{j->
                val v=d.optJSONObject(j)?:return@mapNotNull null;val ip=v.optString("ip")
                if(LanDiscovery.ipValue(ip)==null)null else Device(ip,NetworkIdentity.mac(v.optString("mac")).orEmpty(),v.optString("name").take(150),v.optString("kind").take(150))
            })
        }
    }
}
