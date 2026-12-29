package ro.radioiot.control

import java.io.IOException
import java.net.*

/**
 * Times of the TCP connections that the modules open anyway; nothing extra is sent. Opening a connection takes about one way there and back
 * (SYN, then SYN-ACK), with the search of the name counted apart. Keeps only the name of the service, never the address.
 */
internal object NetDelay {
    class Row(val name: String, val last: Double?, val median: Double?, val opened: Int, val failed: Int, val reply: Double?, val pause: Double?) {
        fun text() = listOfNotNull(median?.let { "deschidere ${ms(it)}" + if (opened > 1) " (mediană din $opened)" else "" }, reply?.let { "răspuns ${ms(it)}" }, pause?.let { "cea mai lungă pauză în flux ${ms(it)}" }, if (failed > 0) "nereușite $failed din ultimele ${opened + failed}" else null).joinToString(" • ")
    }
    private class Track { val open = ArrayDeque<Double?>(); val reply = ArrayDeque<Double>(); val pauses = ArrayDeque<Pair<Long, Double>>() }
    private const val KEEP = 20; private const val PAUSE_MS = 60_000L
    private val tracks = LinkedHashMap<String, Track>()
    fun ms(v: Double) = if (v < 10) "${DiagText.n(v, 1)} ms" else "${DiagText.n(v, 0)} ms"
    private fun <T> ArrayDeque<T>.put(v: T) { addLast(v); while (size > KEEP) removeFirst() }
    private fun of(name: String) = tracks.getOrPut(name) { Track() }

    /** In place of [Socket.connect]. An attempt stopped by the owner is not a failure. */
    fun connect(s: Socket, name: String, host: String, port: Int, timeout: Int) {
        val to = InetSocketAddress(host, port); val start = System.nanoTime()
        try { s.connect(to, timeout) } catch (e: IOException) { if (lost(e)) opened(name, null); throw e }
        opened(name, (System.nanoTime() - start) / 1e6)
    }
    fun lost(e: IOException) = e is ConnectException || e is SocketTimeoutException || e is NoRouteToHostException || e is UnknownHostException
    @Synchronized fun opened(name: String, ms: Double?) = of(name).open.put(ms)
    /** Answer of the service itself, for the protocols that have such a question. */
    @Synchronized fun reply(name: String, ms: Double) = of(name).reply.put(ms)
    /** How much longer than its own duration a piece of a continuous stream took to arrive. One value a second is kept, the worst one. */
    @Synchronized fun pause(name: String, ms: Double, now: Long) { val l = of(name).pauses; val last = l.lastOrNull(); if (last != null && now - last.first < 1000) { if (ms > last.second) l[l.size - 1] = last.first to ms } else l.addLast(now to maxOf(0.0, ms)); while (l.isNotEmpty() && now - l.first().first > PAUSE_MS) l.removeFirst() }
    @Synchronized fun rows(now: Long): List<Row> = tracks.map { (n, t) -> val good = t.open.filterNotNull()
        Row(n, t.open.lastOrNull(), MeshHealth.median(good), good.size, t.open.size - good.size, MeshHealth.median(t.reply.takeLast(5)), t.pauses.filter { now - it.first <= PAUSE_MS }.maxOfOrNull { it.second }) }
    @Synchronized fun clear() = tracks.clear()

    fun advice(l: List<Row>): List<Finding> { val f = ArrayList<Finding>()
        for (r in l) {
            if (r.last == null && r.failed >= 3) f += Finding(Level.CHECK, "${r.name}: ${r.failed} conexiuni TCP nereușite", "Verifică dacă serviciul este pornit, adresa, portul și Tailscale, dacă îl folosești.")
            else if (r.opened >= 3 && r.median!! >= 300) f += Finding(Level.INFO, "${r.name}: conexiune lentă, ${ms(r.median)}", "Comenzile răspund cu întârziere. Compară pe Wi-Fi și pe date mobile.")
            if (r.pause != null && r.pause >= 500) f += Finding(Level.CHECK, "${r.name}: pauze de ${ms(r.pause)} în flux", "Rețeaua nu livrează regulat, deci sunetul se poate întrerupe. Folosește Wi-Fi de 5 GHz sau o rată mai mică.")
        }
        return f }

    /** Result of a test asked by the owner. [ms] has null for a failed attempt. */
    class Probe(val name: Double, val ms: List<Double?>) {
        val good = ms.filterNotNull()
        /** Mean change from one attempt to the next. */
        val jitter = good.zipWithNext { a, b -> kotlin.math.abs(b - a) }.let { if (it.isEmpty()) null else it.average() }
        fun text() = if (good.isEmpty()) "Nicio conexiune reușită din ${ms.size}" else "Conexiuni reușite: ${good.size} din ${ms.size} • minim ${ms(good.min())} • mediană ${ms(MeshHealth.median(good)!!)} • maxim ${ms(good.max())}" + (jitter?.let { " • variație ${ms(it)}" } ?: "") + " • căutarea numelui ${ms(name)}"
    }
    /** Opens and closes [count] connections, one after another. Sends nothing. */
    fun probe(host: String, port: Int, count: Int = 8, gap: Long = 250, timeout: Int = 3000, go: () -> Boolean = { true }): Probe {
        val t = System.nanoTime(); val a = InetAddress.getByName(host); val name = (System.nanoTime() - t) / 1e6; val l = ArrayList<Double?>()
        for (i in 0 until count) { if (!go()) break; if (i > 0) Thread.sleep(gap)
            l += try { Socket().use { s -> val b = System.nanoTime(); s.connect(InetSocketAddress(a, port), timeout); (System.nanoTime() - b) / 1e6 } } catch (e: IOException) { null }
            if (l.size == 3 && l.all { it == null }) break }
        return Probe(name, l)
    }
}
