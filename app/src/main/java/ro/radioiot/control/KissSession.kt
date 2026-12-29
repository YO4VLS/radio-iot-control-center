package ro.radioiot.control

/** Main-thread tracker policy. Count the delay from failure, even after a long handshake. */
internal class KissRetry(firstAt: Long) {
    private var due = firstAt
    private var delay = 15_000L
    private var connecting = false
    private var established = false

    fun startIfDue(now: Long, closed: Boolean, ready: Boolean): Boolean {
        if (!closed) {
            if (ready) {
                established = true
                delay = 15_000L
            }
            return false
        }
        if (connecting) {
            due = now + if (established) 5_000L else delay
            if (!established) delay = (delay * 2).coerceAtMost(120_000L)
            connecting = false
            established = false
        }
        if (now < due) return false
        connecting = true
        // Suppress repeated callbacks until the link has been created or failed.
        return true
    }
}

/** Match a local BLE write callback to the final fragment of a single submission. */
internal class BleWrites {
    data class Fragment(val bytes: ByteArray, val last: Boolean)
    private val pending = ArrayDeque<Fragment>()
    private var active: Fragment? = null

    fun enqueue(data: ByteArray): Boolean {
        if (data.isEmpty() || pending.size > 200) return false
        for (start in data.indices step 20) {
            val end = minOf(start + 20, data.size)
            pending.add(Fragment(data.copyOfRange(start, end), end == data.size))
        }
        return true
    }

    fun begin(): ByteArray? {
        if (active != null) return null
        active = pending.removeFirstOrNull()
        return active?.bytes
    }

    fun complete(): Boolean? {
        val last = active?.last ?: return null
        active = null
        return last
    }

    fun clear() { pending.clear(); active = null }
}
