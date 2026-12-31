package ro.radioiot.control

import java.util.ArrayDeque

/** How a packet reached the APRS-IS server: taken from the radio by [gate], after [digis] repeated it, or sent through the internet. [hidden]: the first digipeater did not write its callsign. */
data class AprsArrival(val radio: Boolean, val gate: String, val digis: List<String>, val hidden: Boolean = false)
/** One own packet and what is known about it. [watched]: the server was being read when it left. */
class AprsSent(val radio: Boolean, val call: String, val info: String, val at: Long, val watched: Boolean) {
    /** Digipeaters the own station heard repeating it. */
    var repeated = ""; internal set
    var arrival: AprsArrival? = null; internal set
    /** Milliseconds from sending to the server. */
    var took = 0L; internal set
    internal var told = false
    fun words(now: Long): String { val a = arrival
        return when {
            a != null -> "ajuns la server în ${(took + 500) / 1000} s" + if (!a.radio) "" else if (a.hidden) ", repetat de ${(listOf("un digipeater necunoscut") + a.digis).joinToString(" → ")}, preluat de iGate-ul ${a.gate}" else if (a.digis.isEmpty()) ", auzit direct de iGate-ul ${a.gate}" else ", repetat de ${a.digis.joinToString(" → ")}, preluat de iGate-ul ${a.gate}"
            repeated.isNotEmpty() -> "repetat de $repeated" + if (!watched) "; sosirea la server nu s-a putut verifica" else if (now - at < AprsProof.PATIENCE) "; aștept serverul" else "; la server nu a ajuns nicio copie"
            !watched -> "nu s-a putut verifica, fără legătură cu serverul"
            now - at < AprsProof.PATIENCE -> "aștept confirmarea serverului"
            else -> "neconfirmat de server"
        } }
}
/** Proof that own packets arrived. Absence of proof is reported as such, never as a failure of the radio. Pure; used on the main thread. */
class AprsProof {
    val list = ArrayDeque<AprsSent>()
    fun sent(radio: Boolean, call: String, info: String, now: Long, watched: Boolean) { list.addFirst(AprsSent(radio, call, info, now, watched)); while (list.size > KEEP) list.removeLast() }
    fun last(radio: Boolean) = list.firstOrNull { it.radio == radio }
    private fun match(p: AprsPacket, radio: Boolean, now: Long) = list.firstOrNull { it.radio == radio && it.call == p.source && it.info.trimEnd() == p.info.trimEnd() && now - it.at in 0..LATE }
    /** An own packet heard by the own station; it counts only when somebody repeated it. */
    fun air(p: AprsPacket, now: Long): AprsSent? { val used = used(p.path); if (used.isEmpty() && p.path.none { it.endsWith("*") }) return null; val s = match(p, true, now) ?: return null
        if (s.repeated.isEmpty()) s.repeated = used.firstOrNull() ?: "un digipeater necunoscut"; return s }
    /** An own packet shown by the server; returns what it confirms for the first time. */
    fun server(p: AprsPacket, now: Long): AprsSent? { val r = road(p) ?: return null; val s = match(p, r.radio, now) ?: return null; if (s.arrival != null) return null; s.arrival = r; s.took = now - s.at; return s }
    fun waiting(radio: Boolean, now: Long) = last(radio)?.let { it.watched && it.arrival == null && now - it.at < PATIENCE } == true
    fun words(radio: Boolean, now: Long) = last(radio)?.words(now).orEmpty()
    /** Confirmed packets and those that could be checked. */
    fun score(radio: Boolean): Pair<Int, Int> { val l = list.filter { it.radio == radio && (it.watched || it.arrival != null) }; return l.count { it.arrival != null } to l.size }
    enum class Net { SEND, WAIT, SKIP }
    companion object {
        const val KEEP = 40; const val PATIENCE = 60_000L; private const val LATE = 10 * 60_000L
        /** APRS-IS servers drop a second copy of the same text for 30 seconds; a little more for the way to the server. */
        const val HOLD = 35_000L
        private val alias = Regex("(WIDE|TRACE|RELAY)[0-9-]*")
        /** Stations that repeated a packet. Internet lines mark only the last one used, so everything before it was used too. */
        fun used(path: List<String>) = path.take(path.indexOfLast { it.endsWith("*") } + 1).map { it.removeSuffix("*") }.filter { !alias.matches(it) && it != "TCPIP" && it != "TCPXX" }
        /** Reads the q construct put by the server: qAC, qAU and qAX with TCPIP or TCPXX are internet packets, the others come from a gateway. */
        fun road(p: AprsPacket): AprsArrival? { val q = p.path.indexOfFirst { it.length == 3 && it.startsWith("qA") }; val gate = p.path.getOrNull(q + 1); if (q < 0 || gate == null) return null
            val before = p.path.take(q); val radio = p.path[q][2] !in "CUX" && before.none { it.startsWith("TCPIP") || it.startsWith("TCPXX") }
            return AprsArrival(radio, gate, if (radio) used(before) else emptyList(), radio && before.any { it.endsWith("*") } && alias.matches(before.first().removeSuffix("*"))) }
        /** With both ways in use the radio goes first and the internet completes it only when no gateway brought the packet. Times of the last sending, 0 for never. */
        fun net(due: Boolean, radioReady: Boolean, radioAt: Long, netAt: Long, confirmed: Boolean, now: Long) = when {
            !radioReady || radioAt <= netAt -> if (due) Net.SEND else Net.WAIT
            confirmed -> Net.SKIP
            now - radioAt < HOLD -> Net.WAIT
            else -> Net.SEND }
    }
}

/** Second connection to APRS-IS, only for reading, that asks for the own packets: a server never returns them on the connection that sent them. Main thread only. */
object AprsCheck {
    val proof = AprsProof()
    private data class Place(val host: String, val port: Int, val call: String)
    private val owners = LinkedHashMap<Any, Place>(); private var open: Place? = null; private var link: AprsIsLink? = null; private var generation = 0; private var next = 0L; private var delay = 15_000L
    var ready = false; private set
    private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun on(c: android.content.Context) = c.getSharedPreferences("aprs_settings", 0).getBoolean("verify", true)
    fun want(owner: Any, host: String, port: Int, call: String) { if (host.isBlank() || port !in 1..65535 || !AprsProtocol.validCall(call)) return drop(owner); owners[owner] = Place(host, port, call); step() }
    fun drop(owner: Any) { if (owners.remove(owner) != null) step() }
    fun sent(radio: Boolean, p: AprsPacket) { proof.sent(radio, p.source, p.info, System.currentTimeMillis(), ready); proof.last(radio)?.let(AprsReach::sent) }
    /** An own packet that the station received back. */
    fun air(p: AprsPacket, at: Long) { proof.air(p, at)?.let(AprsReach::sent) }
    /** Besides the own packets, the positions of the gateways and digipeaters that heard them; servers send no history, so these come with their next beacon. */
    private var asked = ""; private fun filter(call: String) = "b/" + (listOf(call) + AprsReach.log.unknown()).joinToString("/")
    /** Called every few seconds by whoever needs the proof. */
    fun step() {
        val now = android.os.SystemClock.elapsedRealtime(); val to = owners.values.lastOrNull()
        if (to != open) { close(); open = to; next = 0; delay = 15_000L }
        if (to == null) return; if (link?.isClosed == false) { val f = filter(to.call); if (ready && f != asked) { asked = f; link?.ask(f) }; return }; if (now < next) { ready = false; return }
        close(); next = now + delay; delay = (delay * 2).coerceAtMost(120_000L); val gen = generation
        link = AprsIsLink({ p -> main.post { if (gen == generation) { AprsReach.packet(p, false, null, System.currentTimeMillis(), to.call); proof.server(p, System.currentTimeMillis())?.let { AprsReach.sent(it); AppLog.note("APRS", (if (it.radio) "Pachet radio " else "Pachet internet ") + it.words(System.currentTimeMillis())) } } } },
            { s -> main.post { if (gen == generation) { ready = link?.isClosed == false && (s == "APRS-IS RX-only" || s == "APRS-IS verificat"); if (ready) delay = 15_000L } } }).also { asked = filter(to.call); it.connect(to.host, to.port, to.call, "-1", asked) }
    }
    /** Writes once in the journal that a radio packet stayed without proof. */
    fun late() { val now = System.currentTimeMillis(); proof.last(true)?.let { if (!it.told && it.arrival == null && now - it.at >= AprsProof.PATIENCE) { it.told = true; AppLog.note("APRS", "Pachet radio " + it.words(now)) } } }
    private fun close() { generation++; ready = false; link?.close(); link = null }
}
