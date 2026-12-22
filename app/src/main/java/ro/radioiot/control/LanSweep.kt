package ro.radioiot.control

import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

/**
 * Finds out which addresses are in use by opening many ordinary TCP connections at once from one thread.
 * No data is sent. Besides "open" and "refused", the way the system gives up is informative on the local link:
 * an unused address ends with "no route to host" because nobody answers ARP, while a device that only ignores
 * the connection stays pending. That reveals phones and sensors that keep every port closed and silent.
 */
object LanSweep {
    enum class Answer { OPEN, REFUSED, ABSENT, SILENT }
    /** [silent] did not answer but nothing said that the address is unused. */
    class Result(val alive: Map<String, Answer>, val absent: Set<String>, val silent: Set<String>) {
        /** Behind a VPN or a router every address looks pending, so silence means something only if other addresses were reported unused. */
        val silenceMeansPresent get() = absent.isNotEmpty() && silent.size <= (alive.size + absent.size + silent.size) / 2
    }
    private class Attempt(val ip: String, val channel: SocketChannel, val end: Long)

    /** [found] is called once per address with its first answer, on the calling thread; the result holds the best one. [progress] receives the number of addresses with a verdict. */
    fun run(hosts: List<String>, ports: IntArray, timeoutMs: Int, inFlight: Int = 512, stop: () -> Boolean = { false }, progress: (Int) -> Unit = {}, found: (String, Answer) -> Unit = { _, _ -> }): Result {
        val alive = LinkedHashMap<String, Answer>(); val absent = LinkedHashSet<String>(); val left = HashMap<String, Int>()
        hosts.forEach { left[it] = ports.size }
        val queue = ArrayDeque<Pair<String, Int>>(); ports.forEach { p -> hosts.forEach { queue.add(it to p) } }
        var limit = inFlight; var told = -1; var next = 0L
        Selector.open().use { sel ->
            // Attempts share one timeout, so the oldest is always first.
            val running = ArrayDeque<Attempt>()
            fun done(ip: String) = ip in alive || ip in absent
            // A refused port must not hide an open one on the same device, whichever answer is read first.
            fun settled(ip: String) = alive[ip] == Answer.OPEN || ip in absent
            fun finish(ip: String, a: Answer) { left[ip] = (left[ip] ?: 1) - 1
                if (a == Answer.OPEN || a == Answer.REFUSED) { if (ip !in alive) { absent.remove(ip); alive[ip] = a; found(ip, a) } else if (a == Answer.OPEN) alive[ip] = a } else if (a == Answer.ABSENT && ip !in alive) absent.add(ip) }
            fun failed(ip: String, e: Exception) { val m = e.message.orEmpty(); when {
                m.contains("refused", true) -> finish(ip, Answer.REFUSED)
                e is java.net.NoRouteToHostException || m.contains("EHOSTUNREACH") || m.contains("No route to host", true) || m.contains("Host is unreachable", true) -> finish(ip, Answer.ABSENT)
                else -> finish(ip, Answer.SILENT) } }
            fun close(c: SocketChannel) { runCatching { c.close() } }
            try {
                while ((queue.isNotEmpty() || running.isNotEmpty()) && !stop() && !Thread.currentThread().isInterrupted) {
                    // Small steps: Wi-Fi drops part of a large burst of ARP requests, and Linux reports at most about 50 unreachable addresses at once.
                    var burst = if (System.nanoTime() >= next) 10 else 0; if (burst > 0) next = System.nanoTime() + 14_000_000L
                    while (burst > 0 && queue.isNotEmpty() && running.size < limit) {
                        val (ip, port) = queue.removeFirst(); if (settled(ip)) continue
                        val c = try { SocketChannel.open() } catch (_: java.io.IOException) { queue.addFirst(ip to port); limit = maxOf(16, running.size); break }
                        burst--
                        try { c.configureBlocking(false)
                            if (c.connect(InetSocketAddress(InetAddress.getByName(ip), port))) { finish(ip, Answer.OPEN); close(c) }
                            else { val a = Attempt(ip, c, System.nanoTime() + timeoutMs * 1_000_000L); c.register(sel, SelectionKey.OP_CONNECT, a); running.add(a) }
                        } catch (e: Exception) { failed(ip, e); close(c) }
                    }
                    sel.select(if (queue.isNotEmpty() && running.size < limit) 5L else 60L)
                    val keys = sel.selectedKeys().iterator()
                    while (keys.hasNext()) { val k = keys.next(); keys.remove(); val a = k.attachment() as Attempt
                        try { if (a.channel.finishConnect()) finish(a.ip, Answer.OPEN) } catch (e: Exception) { failed(a.ip, e) }
                        k.cancel(); close(a.channel) }
                    val now = System.nanoTime()
                    // Closed attempts leave the queue from the front; an open port or an unused address ends the other ports.
                    val it = running.iterator()
                    while (it.hasNext()) { val a = it.next()
                        if (!a.channel.isOpen) it.remove()
                        else if (settled(a.ip)) { close(a.channel); it.remove() }
                        else if (now - a.end > 0) { finish(a.ip, Answer.SILENT); close(a.channel); it.remove() } }
                    val n = hosts.count { h -> done(h) || (left[h] ?: 0) <= 0 }; if (n != told) { told = n; progress(n) }
                }
            } finally { running.forEach { close(it.channel) } }
        }
        return Result(alive, absent, hosts.filter { it !in alive && it !in absent }.toSet())
    }
}
