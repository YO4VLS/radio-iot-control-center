package ro.radioiot.control

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*

/** Places kept on the phone: those of the owner, and the public list when the owner has downloaded it. */
class PlaceStore(private val c: Context) {
    companion object {
        const val API = "https://hearham.com/api/repeaters/v1"; const val TURKEY = "https://raw.githubusercontent.com/dikeckaan/turk-role-exporter/HEAD/backup.json"; const val TURKEY_PAGE = "https://github.com/dikeckaan/turk-role-exporter"
        private val lock = Any()
        fun target(p: RadioPlace) = LabTarget(LabTarget.Kind.POINT, p.title, listOfNotNull(p.name.takeIf { it.isNotBlank() && it != p.title }, p.listen?.let { Repeater.mhz(it) + " MHz" }, p.source).joinToString(" · "), p.lat, p.lon, p.listen, rough = if (p.source.startsWith("lista ANCOM")) 1.0 else 0.0)
    }
    private val own = File(c.filesDir, "places-mine.json"); private val world = File(c.filesDir, "places-world.tsv"); private val turkey = File(c.filesDir, "places-tr.json")
    class Mine(val places: List<RadioPlace>, val fixes: Map<String, RadioPlace>) { val replaced get() = fixes.keys }
    /** Entries of the public lists that the owner has corrected; [replaced] hides the original while the correction exists. */
    fun all(): Mine = synchronized(lock) { if (!own.exists()) return Mine(emptyList(), emptyMap()); val o = JSONObject(own.readText()); val a = o.optJSONArray("places"); val l = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { j -> RadioPlaces.of(j)?.let { it to j.optString("replaces") } } }
        Mine(l.map { it.first }, l.filter { it.second.isNotBlank() }.associate { it.second to it.first }) }
    fun mine(): List<RadioPlace> = runCatching { all().places }.getOrDefault(emptyList())
    /** Removes [drop], then adds [add]. An unreadable file is an error here, so that it is never overwritten. */
    fun change(drop: Set<String>, add: List<RadioPlace>, replaces: String = "") = synchronized(lock) {
        val old = LinkedHashMap<String, JSONObject>(); if (own.exists()) JSONObject(own.readText()).optJSONArray("places")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { j -> RadioPlaces.of(j)?.let { old[it.id] = j } } }
        val before = drop.firstNotNullOfOrNull { old[it]?.optString("replaces")?.takeIf(String::isNotBlank) }.orEmpty(); drop.forEach(old::remove)
        add.forEach { old[it.id] = RadioPlaces.json(it).apply { replaces.ifBlank { before }.takeIf(String::isNotBlank)?.let { r -> put("replaces", r) } } }; require(old.size <= 20_000) { "Prea multe locuri" }
        val t = File(own.path + ".tmp"); t.writeText(JSONObject().put("places", org.json.JSONArray(old.values)).toString()); check(t.renameTo(own)) { "Fișierul nu poate fi salvat" }
    }

    val worldDate: String? get() = world.takeIf { it.exists() }?.let { SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(Date(it.lastModified())) }
    fun forget() { world.delete(); turkey.delete() }
    val turkeyDate: String? get() = turkey.takeIf { it.exists() }?.let { SimpleDateFormat("dd.MM.yyyy", Locale.ROOT).format(Date(it.lastModified())) }
    fun turkey(): List<RadioPlace> { val d = turkeyDate ?: return emptyList(); return RadioPlaces.turkeyList(turkey.readText()).map { it.copy(dated = "descărcată $d") } }
    /** About 230 KB; mostly analogue repeaters, which the world list does not have for Turkey. */
    fun downloadTurkey(): Int { val s = PanelForm.download(TURKEY, 4_000_000); val n = RadioPlaces.turkeyList(s).size; require(n > 50) { "Lista primită este incompletă" }; val t = File(turkey.path + ".tmp"); t.writeText(s); check(t.renameTo(turkey)) { "Lista nu poate fi salvată" }; return n }
    fun world(): List<RadioPlace> { val d = worldDate ?: return emptyList(); return world.useLines { l -> l.mapNotNull { s -> val p = s.split('\t'); if (p.size != 10) null else runCatching { RadioPlaces.world(p[0], p[1], p[2], p[3].toDouble(), p[4].toDouble(), p[5].toLong(), p[6].toLong(), p[7], p[8], p[9] == "1") }.getOrNull()?.copy(dated = "descărcată $d") }.toList() } }
    /** About 10 MB; only when the owner asks. The file is read as it comes and replaces the old one when it is complete. */
    fun download(progress: (Int) -> Unit, stopped: () -> Boolean): Int {
        val h = URL(API).openConnection() as HttpURLConnection; try { h.connectTimeout = 12_000; h.readTimeout = 30_000; h.setRequestProperty("User-Agent", "RadioIoTControlCenter"); require(h.responseCode == 200) { "Serverul a răspuns cu ${h.responseCode}" }
            val counted = object : java.io.FilterInputStream(h.inputStream) { var sum = 0L
                override fun read(b: ByteArray, o: Int, l: Int): Int { if (stopped()) throw java.io.InterruptedIOException("Oprit"); val r = super.read(b, o, l); if (r > 0) sum += r; require(sum < 60_000_000) { "Răspuns prea mare" }; return r } }
            return receive(counted, progress)
        } finally { h.disconnect() }
    }
    internal fun receive(input: java.io.InputStream, progress: (Int) -> Unit): Int { val t = File(world.path + ".tmp"); var n = 0
        try { t.bufferedWriter().use { w -> JsonReader(input.bufferedReader()).use { r -> r.beginArray(); while (r.hasNext()) { val f = HashMap<String, String>(); r.beginObject(); while (r.hasNext()) { val k = r.nextName(); when (r.peek()) { JsonToken.STRING, JsonToken.NUMBER -> f[k] = r.nextString(); else -> r.skipValue() } }; r.endObject()
                fun s(k: String, m: Int) = RadioPlaces.clean(f[k].orEmpty(), m)
                val row = listOf(s("id", 12), s("callsign", 20), s("city", 60), s("latitude", 20), s("longitude", 20), s("frequency", 14), s("offset", 14).ifBlank { "0" }, s("encode", 12), s("mode", 20), s("operational", 2))
                if (n < 100_000 && row[3].toDoubleOrNull() != null && row[4].toDoubleOrNull() != null && row[5].toLongOrNull() != null && row[6].toLongOrNull() != null) { w.write(row.joinToString("\t")); w.write("\n"); if (++n % 1000 == 0) progress(n) } }; r.endArray() } }
            require(n > 1000) { "Lista primită este incompletă" }; check(t.renameTo(world)) { "Lista nu poate fi salvată" }; return n
        } finally { t.delete() }
    }
}
