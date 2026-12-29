package ro.radioiot.control

/** 48 kHz mono. Called by the writer about once per second, never by the rendering UI. */
internal class PcmBufferPolicy(private val base: Int) {
    private var lastCount = -1
    private var lastEvent: Long? = null
    private var lastChange: Long? = null
    var target = base
        private set

    fun sample(nowMs: Long, count: Int): Int {
        if (count < 0) return target
        if (lastCount < 0 || count < lastCount) {
            lastCount = count
            lastEvent = null
            lastChange = nowMs
            return target
        }
        val added = count - lastCount
        lastCount = count
        val sinceChange = nowMs - (lastChange ?: nowMs)
        if (added > 0) {
            val repeated = added >= 2 || lastEvent?.let { nowMs - it <= 10_000 } == true
            lastEvent = nowMs
            if (repeated && sinceChange >= 5_000) {
                target = minOf(base + EXTRA_FRAMES, target + 1920)
                lastChange = nowMs
            }
        } else if (target > base && sinceChange >= 60_000 && nowMs - (lastEvent ?: 0L) >= 60_000) {
            target = maxOf(base, target - 960)
            lastChange = nowMs
        }
        return target
    }

    companion object {
        const val EXTRA_FRAMES = 5760 // at most 120 ms above the original buffer limit

        /** AudioTrack exposes a wrapping unsigned 32-bit playback head. */
        fun pendingMs(written: Long, head: Int, capacity: Int): Long? {
            val frames = (written - head.toLong()) and 0xffffffffL
            return if (frames <= capacity) frames / 48 else null
        }
    }
}
