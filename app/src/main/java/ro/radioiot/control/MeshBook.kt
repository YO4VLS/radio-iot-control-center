package ro.radioiot.control

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The band of a node, as people name it: 433 or 868, otherwise the frequency itself. */
object MeshBand {
    fun of(mhz: Double) = when { mhz <= 0 -> ""; mhz in 430.0..440.0 -> "433 MHz"; mhz in 863.0..870.0 -> "868 MHz"; mhz in 902.0..928.0 -> "915 MHz"; mhz >= 2000 -> "2,4 GHz"; else -> "${mhz.toInt()} MHz" }
    fun of(n: MeshNode) = of((n.self?.freqKhz ?: 0L) / 1000.0)
    /** The region decides, unless the owner of the node has written a frequency. */
    fun of(n: MtNode): String { val own = n.configs[n.me]?.get(6)?.let { PbIn(it).float(14) } ?: 0f; if (own > 0) return of(own.toDouble()); val s = MtSettings.regions.firstOrNull { it.first == n.region }?.second.orEmpty()
        return when { n.region == 0 -> "regiune nealeasă"; "2,4 GHz" in s -> "2,4 GHz"; "70 cm" in s -> "433 MHz"; "2 m" in s -> "144 MHz"; else -> Regex("(\\d{3}) MHz").find(s)?.let { of(it.groupValues[1].toDouble()) }.orEmpty() } }
}

/** One node the owner has connected before. [id] is the identity said by the node itself, so a new address does not make a new entry. */
data class MeshKnown(val kind: MeshKind, val id: String, val by: String, val place: String, val name: String, val band: String, val at: Long, val auto: Boolean = true)

/** The list of remembered nodes; pure, for tests. */
class MeshMemory {
    var all: List<MeshKnown> = emptyList(); private set
    /** The same node keeps its choice; another node that had this address loses it. */
    fun learn(k: MeshKnown): Boolean { val old = all.firstOrNull { it.kind == k.kind && it.id == k.id }; val new = k.copy(auto = old?.auto ?: k.auto); val rest = all.filter { !(it.kind == k.kind && it.id == k.id) && !(it.by == k.by && it.place == k.place && k.by != MeshBook.USB) }
        all = (listOf(new) + rest).sortedByDescending { it.at }.take(20); return old == null || old.copy(at = 0) != new.copy(at = 0) }
    fun forget(k: MeshKnown) { all = all.filter { it.kind != k.kind || it.id != k.id } }
    fun auto(k: MeshKnown, on: Boolean) { all = all.map { if (it.kind == k.kind && it.id == k.id) it.copy(auto = on) else it } }
    fun save(): String = JSONArray().also { a -> all.forEach { a.put(JSONObject().put("kind", it.kind.name).put("id", it.id).put("by", it.by).put("place", it.place).put("name", it.name).put("band", it.band).put("at", it.at).put("auto", it.auto)) } }.toString()
    fun load(s: String) { val a = runCatching { JSONArray(s) }.getOrNull() ?: return; all = (0 until a.length()).mapNotNull { i -> runCatching { val o = a.getJSONObject(i); MeshKnown(MeshKind.valueOf(o.getString("kind")), o.getString("id"), o.getString("by"), o.getString("place"), o.optString("name"), o.optString("band"), o.optLong("at"), o.optBoolean("auto", true)) }.getOrNull() } }
}

/** Remembers the nodes on this phone. Addresses stay here: they are never logged or sent. */
object MeshBook {
    const val BLE = "Bluetooth"; const val TCP = "TCP"; const val USB = "USB"
    private val memory = MeshMemory(); private var read = false
    /** Disconnected by the owner: left alone until the owner searches again or restarts the application. */
    private val held = HashSet<String>()
    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("mesh_known", Context.MODE_PRIVATE)
    private fun key(k: MeshKnown) = "${k.kind}${k.id}"
    fun all(c: Context): List<MeshKnown> { if (!read) { read = true; memory.load(prefs(c).getString("list", "").orEmpty()) }; return memory.all }
    private fun keep(c: Context) = prefs(c).edit().putString("list", memory.save()).apply()
    fun learn(c: Context, k: MeshKnown) { all(c); held -= key(k); if (memory.learn(k)) AppLog.note("MESH", "nod ținut minte: ${k.kind.title}, ${k.by}, ${k.band}"); keep(c) }
    fun forget(c: Context, k: MeshKnown) { all(c); memory.forget(k); keep(c) }
    fun auto(c: Context, k: MeshKnown, on: Boolean) { all(c); memory.auto(k, on); keep(c) }
    fun hold(kind: MeshKind, id: String) { held += "$kind$id" }
    fun release() = held.clear()
    fun busy(k: MeshKnown) = if (k.kind == MeshKind.CORE) MeshHub.slots.any { it.busy && (it.where == k.place || it.loaded && it.node.self?.key == k.id) } else MeshtasticHub.slots.any { it.busy && (it.where == k.place || it.loaded && MtFacts.id(it.node.me) == k.id) }
    /** Nodes to be connected without a tap: allowed by the owner, not connected now and reachable without a cable. */
    fun wanted(c: Context) = all(c).filter { it.auto && it.by != USB && key(it) !in held && !busy(it) }
}
