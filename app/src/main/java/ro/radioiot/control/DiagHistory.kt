package ro.radioiot.control

import org.json.JSONArray
import org.json.JSONObject

/** One measurement. [cpuMs], [lost] and [underruns] only grow; the interval between two points gives the rate. */
internal data class DiagPoint(
    val at: Long, val cpuMs: Long, val powerMw: Int? = null, val battery: Int? = null, val charging: Boolean = false,
    val tempTenths: Int? = null, val thermal: Int? = null, val flowPct: Double? = null, val lost: Long = 0, val underruns: Long = 0
)

internal object DiagPower {
    /**
     * Power drawn from the battery by the whole phone, not by the application alone. Android documents microamperes, but some
     * phones report milliamperes; a phone that is awake never draws under 6 mA, so small numbers can only be milliamperes.
     */
    fun mw(raw: Int?, mv: Int?, charging: Boolean): Int? {
        if (charging || raw == null || raw == Int.MIN_VALUE || raw == 0 || mv == null || mv !in 2500..25_000) return null
        val size = kotlin.math.abs(raw.toLong()); val ma = if (size <= 6000) size else size / 1000
        return if (ma in 5..15_000) (ma * mv / 1000).toInt() else null
    }
}

/** Points in time order. When it is full, every second one is dropped, so a long session keeps its whole length. */
internal class DiagTrack(private val limit: Int = 720) {
    private val list = ArrayList<DiagPoint>()
    val points: List<DiagPoint> get() = list
    fun add(p: DiagPoint) {
        if (list.isNotEmpty() && p.at <= list.last().at) return
        list += p
        if (list.size > limit) { val keep = list.filterIndexed { i, _ -> i % 2 == 0 || i == list.lastIndex }; list.clear(); list += keep }
    }
    fun clear() = list.clear()
}

internal class DiagSeries(val at: LongArray, val value: DoubleArray) {
    val size get() = at.size
    companion object {
        fun of(l: List<DiagPoint>, f: (DiagPoint) -> Double?): DiagSeries { val k = l.mapNotNull { p -> f(p)?.takeIf { it.isFinite() }?.let { p.at to it } }; return DiagSeries(LongArray(k.size) { k[it].first }, DoubleArray(k.size) { k[it].second }) }
        /** Percent of one core used between two points. */
        fun cpu(l: List<DiagPoint>): DiagSeries { val k = l.zipWithNext().filter { (a, b) -> b.cpuMs >= a.cpuMs && b.at > a.at }; return DiagSeries(LongArray(k.size) { k[it].second.at }, DoubleArray(k.size) { k[it].let { (a, b) -> (b.cpuMs - a.cpuMs) * 100.0 / (b.at - a.at) } }) }
    }
}

/** Summary of one working session. Numbers and the kind of equipment only: no frequency, place, call sign or address. */
internal data class DiagSession(
    val start: Long, val seconds: Long, val what: String, val cpu: Double?, val powerMw: Int?, val batteryUsed: Int?, val charged: Boolean,
    val tempMax: Int?, val thermalMax: Int?, val flowPct: Double?, val lost: Long, val underruns: Long
) {
    /** Energy of the whole phone during the session, in watt-hours. */
    val wh get() = powerMw?.let { it * seconds / 3.6e6 }
    fun text() = listOfNotNull(
        DiagText.duration(seconds), cpu?.let { "CPU ${DiagText.n(it, 0)}%" }, powerMw?.let { "putere medie ${DiagText.n(it / 1000.0, 1)} W" }, wh?.let { "energie ${DiagText.n(it, 1)} Wh" },
        if (charged) "la încărcat" else batteryUsed?.takeIf { it > 0 }?.let { "baterie −$it%" }, tempMax?.let { "maxim ${DiagText.n(it / 10.0, 1)} °C" },
        flowPct?.let { "flux ${DiagText.n(it, 1)}%" }, if (flowPct != null) "underrun $underruns" else null, if (flowPct != null) "IQ pierdute $lost" else null).joinToString(" • ")
    fun json(): JSONObject = JSONObject().put("start", start).put("seconds", seconds).put("what", what).put("cpu", cpu ?: JSONObject.NULL).put("power_mw", powerMw ?: JSONObject.NULL).put("battery_used", batteryUsed ?: JSONObject.NULL)
        .put("charged", charged).put("temp_max", tempMax ?: JSONObject.NULL).put("thermal_max", thermalMax ?: JSONObject.NULL).put("flow_pct", flowPct ?: JSONObject.NULL).put("iq_lost", lost).put("underruns", underruns)

    companion object {
        /** Null for less than a minute: too short to say anything. */
        fun of(start: Long, what: String, l: List<DiagPoint>): DiagSession? {
            if (l.size < 2) return null; val a = l.first(); val b = l.last(); val ms = b.at - a.at; if (ms < 60_000) return null
            val power = l.mapNotNull { it.powerMw }; val flow = l.mapNotNull { it.flowPct }; val charged = l.any { it.charging }
            return DiagSession(start, ms / 1000, what, (b.cpuMs - a.cpuMs).takeIf { it >= 0 }?.let { it * 100.0 / ms }, power.takeIf { it.size * 2 >= l.size }?.average()?.toInt(),
                if (a.battery != null && b.battery != null && !charged) maxOf(0, a.battery - b.battery) else null, charged, l.mapNotNull { it.tempTenths }.maxOrNull(), l.mapNotNull { it.thermal }.maxOrNull(),
                flow.takeIf { it.isNotEmpty() }?.average(), b.lost - a.lost, b.underruns - a.underruns)
        }
        fun parse(o: JSONObject): DiagSession { fun d(k: String) = if (o.isNull(k)) null else o.getDouble(k)
            fun i(k: String) = if (o.isNull(k)) null else o.getInt(k)
            return DiagSession(o.getLong("start"), o.getLong("seconds"), o.getString("what"), d("cpu"), i("power_mw"), i("battery_used"), o.optBoolean("charged"), i("temp_max"), i("thermal_max"), d("flow_pct"), o.optLong("iq_lost"), o.optLong("underruns")) }
        const val KEEP = 100
        fun encode(l: List<DiagSession>): String = JSONArray().also { a -> l.takeLast(KEEP).forEach { a.put(it.json()) } }.toString()
        /** A damaged entry is dropped, the others stay. */
        fun decode(s: String): List<DiagSession> { val a = runCatching { JSONArray(s) }.getOrNull() ?: return emptyList(); return (0 until a.length()).mapNotNull { runCatching { parse(a.getJSONObject(it)) }.getOrNull() } }
    }
}

internal object DiagText {
    fun n(v: Double, digits: Int) = "%.${digits}f".format(java.util.Locale.ROOT, v).replace('.', ',')
    fun duration(s: Long) = when { s < 60 -> "$s s"; s < 3600 -> "${s / 60} min"; else -> "${s / 3600} h ${s % 3600 / 60} min" }
}

/** What Home Assistant answered at the last reading. No names and no states leave this object. */
internal class HaReport(val total: Int, val unavailable: Int, val unknown: Int, val worst: List<Pair<String, Int>>) {
    fun text() = "$total entități • $unavailable indisponibile • $unknown necunoscute" + if (worst.isEmpty()) "" else "\nIndisponibile pe tipuri: " + worst.joinToString(", ") { "${it.first} ${it.second}" }
    companion object {
        fun of(a: JSONArray): HaReport { var gone = 0; var unknown = 0; val by = HashMap<String, Int>()
            for (i in 0 until a.length()) { val o = a.optJSONObject(i) ?: continue; when (o.optString("state")) { "unavailable" -> { gone++; by.merge(o.optString("entity_id").substringBefore('.'), 1, Int::plus) }; "unknown" -> unknown++ } }
            return HaReport(a.length(), gone, unknown, by.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(5).map { it.key to it.value }) }
        /** Why a reading failed, without the address. */
        fun fault(e: Throwable): String { val all = generateSequence(e) { it.cause }.take(5).toList(); val code = Regex("HTTP (\\d{3})").find(e.message.orEmpty())?.groupValues?.get(1)?.toInt()
            return when {
                code == 401 -> "Autentificare respinsă (401). Creează alt token sau conectează din nou OAuth."
                code == 403 -> "Acces refuzat (403). Verifică dacă Home Assistant a blocat adresa telefonului după încercări greșite."
                code == 404 -> "Adresa răspunde, dar nu este API-ul Home Assistant (404)."
                code != null && code >= 500 -> "Serverul are o problemă sau pornește acum ($code)."
                code != null -> "Răspuns neașteptat de la server ($code)."
                all.any { it is javax.net.ssl.SSLException || it is java.security.cert.CertificateException } -> "Certificatul TLS nu este acceptat de telefon."
                all.any { it is java.net.UnknownHostException } -> "Numele serverului nu este găsit. Verifică adresa și DNS-ul."
                all.any { it is java.net.SocketTimeoutException } -> "Serverul nu a răspuns la timp. Verifică rețeaua sau VPN-ul."
                all.any { it is java.net.ConnectException || it is java.net.NoRouteToHostException } -> "Serverul nu acceptă conexiunea. Verifică portul și rețeaua."
                else -> "Verifică adresa, TLS și autentificarea."
            } }
    }
}

/** Everything the rules look at, besides the points. */
internal class DiagState(
    val sdr: Boolean = false, val rf: String? = null, val cause: String? = null, val online: Boolean? = null, val needsNet: Boolean = false, val signal: Int? = null, val radioLost: Boolean = false,
    val ha: List<Pair<String, HaReport?>> = emptyList(), val haFaults: List<String> = emptyList(), val meshSearching: Int = 0, val meshBattery: List<Int> = emptyList()
)

/** Local rules. Each one names the measurement it comes from. */
internal object DiagAdvice {
    private const val RECENT_MS = 120_000L
    fun of(l: List<DiagPoint>, s: DiagState): List<Finding> { val f = ArrayList<Finding>(); val last = l.lastOrNull(); val near = if (last == null) emptyList() else l.filter { last.at - it.at <= RECENT_MS }
        val lost = if (near.size > 1) near.last().lost - near.first().lost else 0; val breaks = if (near.size > 1) near.last().underruns - near.first().underruns else 0
        val cpu = DiagSeries.cpu(near).value.takeIf { it.isNotEmpty() }?.average(); val flow = near.mapNotNull { it.flowPct }.takeIf { it.size >= 3 }?.average()
        if ((last?.thermal ?: 0) >= 3) f += Finding(Level.BAD, "Telefonul este supraîncălzit", "Android raportează starea termică ${last!!.thermal} din 6 și încetinește procesorul. Oprește recepția sau micșorează rata și lasă-l să se răcească.")
        else if ((last?.tempTenths ?: 0) >= 430) f += Finding(Level.CHECK, "Baterie caldă: ${DiagText.n(last!!.tempTenths!! / 10.0, 1)} °C", "Scoate husa, ferește telefonul de soare și evită încărcarea în timpul recepției.")
        if (s.sdr) {
            s.rf?.let { f += Finding(Level.CHECK, "Nivelul semnalului SDR nu este potrivit", it) }
            if (flow != null && flow < 98) f += Finding(Level.CHECK, "Receptorul trimite numai ${DiagText.n(flow, 1)}% din flux", "Media ultimelor două minute. Încearcă alt cablu, conectare fără hub sau o rată mai mică.")
            if (lost > 0) f += Finding(Level.CHECK, "Telefonul nu ține pasul cu receptorul", "$lost eșantioane IQ aruncate în ultimele două minute. Micșorează rata sau oprește decodoarele de care nu ai nevoie.")
            if (breaks > 0) f += Finding(Level.CHECK, "Întreruperi de sunet: $breaks în ultimele două minute", s.cause?.let { "Cauză probabilă: $it." } ?: "Cauza nu se poate stabili încă.")
        }
        if (cpu != null && cpu > 150) f += Finding(Level.INFO, "Procesor foarte folosit: ${DiagText.n(cpu, 0)}% dintr-un nucleu", "Bateria se consumă mai repede. O rată mai mică sau mai puține decodoare ajută.")
        if (last?.battery != null && last.battery <= 15 && !last.charging) f += Finding(Level.CHECK, "Baterie ${last.battery}%", "Stickul SDR conectat este alimentat tot din telefon.")
        if (s.needsNet && s.online == false) f += Finding(Level.CHECK, "Fără internet confirmat", "Android nu confirmă accesul la internet, deci APRS-IS nu poate funcționa.")
        if (s.signal != null && s.signal < -85) f += Finding(Level.CHECK, "Semnal Bluetooth slab: ${s.signal} dBm", "Apropie telefonul de stație înainte să se piardă legătura.")
        if (s.radioLost) f += Finding(Level.CHECK, "Trackerul nu are legătură cu stația", "Verifică dacă stația este pornită și în modul KISS. Trackerul o caută în continuare.")
        s.haFaults.forEach { f += Finding(Level.CHECK, "Home Assistant nu a putut fi citit", it) }
        s.ha.forEach { (name, r) -> if (r != null && r.total > 0 && r.unavailable * 5 >= r.total) f += Finding(Level.CHECK, "$name: ${r.unavailable} din ${r.total} entități indisponibile", "Verifică în Home Assistant integrările cu cele mai multe: ${r.worst.joinToString(", ") { it.first }}.") }
        if (s.meshSearching > 0) f += Finding(Level.CHECK, "Nod mesh pierdut", "Aplicația îl caută din nou. Verifică alimentarea nodului și distanța.")
        s.meshBattery.filter { it in 1..20 }.forEach { f += Finding(Level.CHECK, "Baterie slabă la un nod mesh: ≈$it%", "Valoare estimată din tensiunea raportată de nod.") }
        if (f.none { it.level == Level.CHECK || it.level == Level.BAD }) f.add(0, if (near.size < 3) Finding(Level.INFO, "Se adună măsurători", "Primele recomandări apar după câteva zeci de secunde.") else Finding(Level.GOOD, "Nicio problemă în măsurătorile recente", "Se verifică temperatura, procesorul, bateria și legăturile active."))
        return f.sortedByDescending { it.level.ordinal } }
}
