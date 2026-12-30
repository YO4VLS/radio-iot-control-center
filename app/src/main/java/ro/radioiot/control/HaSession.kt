package ro.radioiot.control

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Two Home Assistant servers: who is signed in, what was read last and the commands the owner confirmed.
 * Tokens stay in memory only and are used only for the address they were given for. Nothing is read by itself.
 * State changes on the main thread; a late answer for an address or token changed meanwhile is dropped.
 */
object HaSession {
    class Site internal constructor() {
        var token = ""; internal set
        var session: HaOAuth.Session? = null; internal set
        var data: JSONArray? = null; internal set
        var status = "Neverificat"; internal set
        var checkedAt = 0L; internal set
        internal var request = 0
    }
    val sites = List(2) { Site() }
    /** The location shown by the page. */
    var slot = 0
    var pending: HaOAuth.Pending? = null; private set
    /** The page and the overview; each is set only while visible. */
    var changed: ((Int) -> Unit)? = null
    var overview: (() -> Unit)? = null
    internal var received: (Int, JSONArray) -> Unit = { i, d -> WeatherData.ha(i, d) }
    val domains = setOf("light", "switch", "fan", "input_boolean")
    private val entity = Regex("[a-z_]+\\.[a-z0-9_]+")
    fun canSwitch(id: String) = id.substringBefore('.') in domains && id.matches(entity)

    private fun tell(i: Int, s: String) { sites[i].status = s; changed?.invoke(i); overview?.invoke() }
    /** Another address, another token or a sign-out: nothing of the old one may be used again. */
    private fun forget(i: Int) { val s = sites[i]; s.request++; s.checkedAt = 0; s.data = null; s.session = null; if (pending?.slot == i) pending = null; tell(i, "Neverificat") }
    fun address(i: Int) { sites[i].token = ""; forget(i) }
    fun token(i: Int, t: String) { if (sites[i].token == t) return; sites[i].token = t; forget(i) }
    fun signOut(i: Int) { sites[i].token = ""; forget(i) }
    fun clear() { sites.indices.forEach(::signOut); pending = null }

    fun begin(i: Int, base: String, scheme: String): HaOAuth.Pending = HaOAuth.pending(i, base, scheme).also { pending = it }
    fun failed(i: Int, why: String) { pending = null; tell(i, why) }
    /** The answer of the browser. True when it belongs to the sign-in started here; its code is used once. */
    fun answer(uri: Uri): Boolean { val p = pending ?: return false; val code = runCatching { HaOAuth.callback(p, uri) }.getOrNull() ?: return false; pending = null; slot = p.slot
        work(p.slot, "Autorizare OAuth…", { "Autorizare eșuată. Verifică serverul și clientul OAuth." }, { HaOAuth.exchange(p, code) }) { s -> sites[p.slot].token = ""; sites[p.slot].session = s; tell(p.slot, "OAuth conectat"); read(p.slot, p.base) }; return true }

    private fun <T> work(i: Int, now: String, fault: (Exception) -> String, job: () -> T, done: (T) -> Unit) { val s = sites[i]; val r = ++s.request; tell(i, now)
        Sessions.pool.execute { try { val v = job(); Sessions.post { if (r == s.request) done(v) } } catch (e: Exception) { Sessions.post { if (r == s.request) { s.data = null; s.checkedAt = System.currentTimeMillis(); tell(i, fault(e)) } } } } }
    private fun fresh(s: HaOAuth.Session?) = if (s != null && s.expiresAt - System.currentTimeMillis() < 30000) HaOAuth.refresh(s) else s
    fun ready(i: Int, base: String) = sites[i].session?.base == base || sites[i].token.isNotBlank()

    /** One reading of all states; false when nobody is signed in at this address. */
    fun read(i: Int, base: String): Boolean { if (!ready(i, base)) return false; val s = sites[i]; val manual = s.token.trim(); val session = s.session?.takeIf { it.base == base }; val u = URL(HaOAuth.origin(base) + "/api/states"); s.data = null
        work(i, "Se citesc entitățile…", { "Citirea a eșuat. " + HaReport.fault(it) }, {
            fun get(t: String): Pair<Int, JSONArray?> { val c = u.openConnection() as HttpURLConnection
                try { c.instanceFollowRedirects = false; c.connectTimeout = 8000; c.readTimeout = 12000; c.setRequestProperty("Authorization", "Bearer $t"); c.setRequestProperty("Accept", "application/json")
                    val code = c.responseCode; return code to if (code == 200) JSONArray(c.inputStream.bufferedReader().use { it.readText() }) else null } finally { c.disconnect() } }
            var now = fresh(session); var got = get(now?.access ?: manual); if (got.first == 401 && now != null) { now = HaOAuth.refresh(now); got = get(now.access) }
            now to (got.second ?: error("HTTP ${got.first}"))
        }) { (now, data) -> if (now != null) s.session = now; s.data = data; s.checkedAt = System.currentTimeMillis(); received(i, data); tell(i, "${data.length()} entități citite") }
        return true }
    /** Reads every location that is signed in; the count of readings started. */
    fun readAll(url: (Int) -> String) = sites.indices.count { i -> runCatching { HaOAuth.origin(url(i)) }.getOrNull()?.let { read(i, it) } == true }

    /** Only after the owner confirmed it on the page. The states are read again when the server accepted it. */
    fun switch(i: Int, base: String, id: String, on: Boolean, done: (Boolean) -> Unit) { require(canSwitch(id)) { "Entitate nepermisă" }; check(ready(i, base)) { "Autentifică Home Assistant." }
        val s = sites[i]; val r = s.request; val manual = s.token.trim(); val session = s.session?.takeIf { it.base == base }
        Sessions.pool.execute { val result = runCatching { val now = fresh(session); val c = URL("$base/api/services/${id.substringBefore('.')}/${if (on) "turn_on" else "turn_off"}").openConnection() as HttpURLConnection
            try { c.instanceFollowRedirects = false; c.requestMethod = "POST"; c.connectTimeout = 6000; c.readTimeout = 8000; c.doOutput = true; c.setRequestProperty("Authorization", "Bearer ${now?.access ?: manual}"); c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(JSONObject().put("entity_id", id).toString().toByteArray()) }; require(c.responseCode in 200..299) { "HTTP ${c.responseCode}" }; now } finally { c.disconnect() } }
            Sessions.post { if (result.isSuccess && r == s.request) { result.getOrNull()?.let { s.session = it }; read(i, base) }; done(result.isSuccess) } } }

    /** Addresses known by the servers, for the network page. */
    fun inventory(): List<ServiceEvidence> { val out = ArrayList<ServiceEvidence>()
        sites.forEachIndexed { slot, s -> val data = s.data ?: return@forEachIndexed
            for (i in 0 until data.length()) { val j = data.optJSONObject(i) ?: continue; val id = j.optString("entity_id"); val at = j.optJSONObject("attributes") ?: continue
                val ip = at.optString("ip").ifBlank { at.optString("ip_address") }; if (LanDiscovery.ipValue(ip) == null) continue
                val tracker = id.substringBefore('.') == "device_tracker"; val name = at.optString("host_name").ifBlank { at.optString("friendly_name", id) }; val mac = at.optString("mac").ifBlank { at.optString("mac_address") }; val unit = at.optString("unit_of_measurement"); val value = j.optString("state")
                val metric = when (at.optString("device_class")) { "power" -> "Putere"; "energy" -> "Energie"; "voltage" -> "Tensiune"; "current" -> "Curent"; "temperature" -> "Temperatură"; "humidity" -> "Umiditate"; "pressure" -> "Presiune"; else -> "" }
                val metrics = if (metric.isNotBlank() && value.toDoubleOrNull()?.isFinite() == true && unit.isNotBlank()) mapOf("HA L${slot + 1} • $metric • $name" to "$value $unit") else emptyMap()
                if (!tracker && metrics.isEmpty()) continue
                out += ServiceEvidence(ip, "Router inventory", name, "Date HA L${slot + 1} cache • ${j.optString("last_updated")} • $value", manufacturer = at.optString("manufacturer"), model = at.optString("model"), hostName = if (tracker) name else "", mac = mac, metrics = metrics) } }
        // Identical subnets at two sites: conflicting names/MACs not merged blindly.
        return out.groupBy { it.ip }.values.filter { rows -> rows.map { it.detail.substringBefore(" cache") }.distinct().size == 1 && rows.mapNotNull { NetworkIdentity.mac(it.mac) }.distinct().size <= 1 }.flatten() }
}
