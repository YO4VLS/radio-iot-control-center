package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

/** Written traffic for emergency nets. Fields follow the general message form (ICS-213); text is plain ASCII so any mode can carry it. */
data class EmMessage(val number: Int, val time: Long, val priority: String, val from: String, val to: String, val subject: String, val body: String, val exercise: Boolean) {
    fun text(): String { val head = if (exercise) "EXERCITIU EXERCITIU EXERCITIU\n" else ""
        return TxSignals.ascii(head + "NR $number $priority ${EmComm.utc(time)}\nDE LA: $from\nCATRE: $to\nSUBIECT: $subject\n$body\nCUVINTE: ${words()}\n" + if (exercise) "EXERCITIU" else "SFARSIT MESAJ") }
    /** Word count of the body, the usual check for relayed traffic. */
    fun words() = body.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
}
data class NetEntry(val time: Long, val call: String, val status: String, val place: String, val note: String)

object EmComm {
    val priorities = listOf("RUTINA", "PRIORITAR", "URGENT")
    val templates = linkedMapOf(
        "Mesaj liber" to ("" to ""),
        "Raport de situație" to ("Raport de situatie" to "Loc:\nOra observarii:\nCe s-a intamplat:\nPersoane afectate:\nDrumuri / acces:\nElectricitate / apa / telefon:\nNecesar:"),
        "Cerere de resurse" to ("Cerere de resurse" to "Ce este necesar:\nCantitate:\nUnde:\nPana la ora:\nPersoana de contact:"),
        "Starea stației" to ("Starea statiei" to "Operator:\nLoc:\nBenzi / moduri disponibile:\nAlimentare / autonomie:\nDisponibil pana la:"),
        "Sunt bine" to ("Stare persoana" to "Numele:\nSunt in siguranta la:\nMesaj pentru:\nTelefon destinatar:")
    )
    private fun f(p: String) = SimpleDateFormat(p, Locale.ROOT).apply { timeZone = TimeZone.getTimeZone("UTC") }
    fun utc(t: Long): String = f("yyyy-MM-dd HHmm").format(Date(t)) + "Z"
    fun create(number: Int, now: Long, priority: String, from: String, to: String, subject: String, body: String, exercise: Boolean): EmMessage {
        require(priority in priorities); require(from.isNotBlank() && to.isNotBlank()) { "Completează expeditorul și destinatarul" }; require(body.isNotBlank()) { "Mesajul este gol" }; require(body.length <= 4000) { "Mesaj prea lung (maximum 4000 de caractere)" }
        return EmMessage(number, now, priority, from.trim(), to.trim(), subject.trim(), body.trim(), exercise)
    }
    /** APRS message text parts of at most 67 characters, numbered, split at spaces. */
    fun aprsParts(s: String): List<String> { val words = TxSignals.ascii(s).replace(Regex("[|~{\\s]+"), " ").trim().split(' ').flatMap { it.chunked(58) }; val out = ArrayList<StringBuilder>()
        for (w in words) if (out.isEmpty() || out.last().length + 1 + w.length > 60) out.add(StringBuilder(w)) else out.last().append(' ').append(w)
        require(out.size <= 99) { "Prea lung pentru APRS" }; return if (out.size == 1) listOf(out[0].toString()) else out.mapIndexed { i, b -> "${i + 1}/${out.size} $b" } }
    fun netCsv(log: List<NetEntry>) = "UTC,Indicativ,Stare,Loc,Nota\r\n" + log.joinToString("") { e -> listOf(utc(e.time), e.call, e.status, e.place, e.note).joinToString(",") { "\"" + it.replace("\"", "\"\"").let { v -> if (v.firstOrNull() in listOf('=', '+', '-', '@')) "'$v" else v } + "\"" } + "\r\n" }
}
class EmStore(private val file: File) {
    fun load(): Pair<List<EmMessage>, List<NetEntry>> { if (!file.exists()) return emptyList<EmMessage>() to emptyList(); val o = JSONObject(file.readText()); val m = o.getJSONArray("messages"); val n = o.getJSONArray("net")
        return (0 until m.length()).map { m.getJSONObject(it).run { EmMessage(getInt("n"), getLong("t"), getString("p"), getString("f"), getString("to"), getString("s"), getString("b"), getBoolean("x")) } } to
            (0 until n.length()).map { n.getJSONObject(it).run { NetEntry(getLong("t"), getString("c"), getString("s"), getString("l"), getString("n")) } } }
    fun save(messages: List<EmMessage>, net: List<NetEntry>) { val o = JSONObject().put("messages", JSONArray(messages.map { JSONObject().put("n", it.number).put("t", it.time).put("p", it.priority).put("f", it.from).put("to", it.to).put("s", it.subject).put("b", it.body).put("x", it.exercise) }))
            .put("net", JSONArray(net.map { JSONObject().put("t", it.time).put("c", it.call).put("s", it.status).put("l", it.place).put("n", it.note) }))
        file.parentFile?.mkdirs(); val next = File(file.path + ".new"); next.writeText(o.toString()); check(next.renameTo(file)) { "Fișierul nu poate fi înlocuit" } }
}

/** Continuous tone coded squelch detection on demodulated NFM audio. */
class CtcssDetector(private val found: (String) -> Unit) {
    private val rate = 2000.0; private val buffer = DoubleArray(2000); private var fill = 0; private var sum = 0.0; private var count = 0; private var last: Double? = null; private var candidate: Double? = null
    /** Tone heard now, or null; it is confirmed after about two seconds. */
    val current get() = last
    fun feed(p: ShortArray) { for (v in p) { sum += v; if (++count == 24) { buffer[fill++] = sum / 24; sum = 0.0; count = 0; if (fill == buffer.size) { analyse(); fill = 0 } } } }
    private fun analyse() {
        val mean = buffer.average(); fun level(hz: Double): Double { var a = 0.0; var b = 0.0; for (i in buffer.indices) { val w = .5 - .5 * kotlin.math.cos(2 * Math.PI * i / (buffer.size - 1)); val x = (buffer[i] - mean) * w; a += x * kotlin.math.cos(2 * Math.PI * hz * i / rate); b += x * kotlin.math.sin(2 * Math.PI * hz * i / rate) }; return kotlin.math.hypot(a, b) / buffer.size }
        val all = TxSignals.ctcss.map { it to level(it) }.sortedByDescending { it.second }; val (hz, top) = all[0]
        // Neighbouring tones leak into each other in a one-second window, so noise is taken from the median.
        val tone = hz.takeIf { top > 8 && top > all[all.size / 2].second * 8 }
        if (tone != null && tone == candidate && tone != last) { last = tone; found("CTCSS %.1f Hz".format(Locale.US, tone)) }
        if (tone == null && candidate == null) last = null
        candidate = tone
    }
}

/** Settings and logs in one readable JSON file. Passwords, tokens and network inventories are never included. */
object AppBackup {
    const val FORMAT = "radio-iot-backup"
    val stores = listOf("radio_iot", "aprs_settings", "radio_channels", "weather-corrections")
    private val secret = Regex("pass|token|secret|auth|cookie|credential|parol|pin$|^code$|key$", RegexOption.IGNORE_CASE)
    private val network = Regex("host|url|ip$|address|mac$", RegexOption.IGNORE_CASE)
    private val inventories = setOf("devices", "items", "records", "homeOrder")
    fun allowed(key: String) = key !in inventories && !secret.containsMatchIn(key) && !network.containsMatchIn(key)
    private fun safeValue(v: Any?) = !(v is String && Regex("(?i)bearer |eyJ[A-Za-z0-9_-]{10,}|://[^/\\s]*:[^/\\s]*@").containsMatchIn(v))
    fun write(version: String, now: Long, prefs: Map<String, Map<String, *>>, files: Map<String, String>): String {
        val p = JSONObject(); prefs.forEach { (store, values) -> val s = JSONObject(); values.forEach { (k, v) -> if (allowed(k) && safeValue(v)) when (v) { is Boolean -> s.put(k, JSONArray().put("b").put(v)); is Int -> s.put(k, JSONArray().put("i").put(v)); is Long -> s.put(k, JSONArray().put("l").put(v.toString())); is Float -> s.put(k, JSONArray().put("f").put(v.toString())); is String -> s.put(k, JSONArray().put("s").put(v)) } }; p.put(store, s) }
        return JSONObject().put("format", FORMAT).put("schema", 1).put("app", version).put("created", now).put("prefs", p).put("files", JSONObject(files)).toString(1)
    }
    class Content(val app: String, val created: Long, val prefs: Map<String, Map<String, Any>>, val files: Map<String, String>)
    fun read(text: String, knownFiles: Set<String>): Content {
        val o = runCatching { JSONObject(text) }.getOrElse { error("Fișierul nu este o copie de siguranță a aplicației") }; require(o.optString("format") == FORMAT) { "Fișierul nu este o copie de siguranță a aplicației" }; require(o.optInt("schema") == 1) { "Copie creată cu o versiune mai nouă a aplicației" }
        val p = o.getJSONObject("prefs"); val f = o.getJSONObject("files")
        val prefs = stores.filter { p.has(it) }.associateWith { store -> val s = p.getJSONObject(store); s.keys().asSequence().filter { allowed(it) }.associateWith { k -> val a = s.getJSONArray(k); val value: Any = when (a.getString(0)) { "b" -> a.getBoolean(1); "i" -> a.getInt(1); "l" -> a.getString(1).toLong(); "f" -> a.getString(1).toFloat(); "s" -> a.getString(1); else -> error("Valoare necunoscută: $k") }; value } }
        return Content(o.optString("app"), o.optLong("created"), prefs, knownFiles.filter { f.has(it) }.associateWith { f.getString(it) })
    }
}
