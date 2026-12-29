package ro.radioiot.control

object KissSessionTest {
    @JvmStatic fun main(args: Array<String>) {
        val retry = KissRetry(1500L)
        check(!retry.startIfDue(1499, true, false))
        check(retry.startIfDue(1500, true, false))
        var now = 1500L
        for (pause in listOf(15_000, 30_000, 60_000, 120_000, 120_000)) {
            // A long connection attempt must not consume the subsequent cooldown.
            now += 45_000
            check(!retry.startIfDue(now, false, false))
            check(!retry.startIfDue(now, true, false))
            now += pause
            check(!retry.startIfDue(now - 1, true, false))
            check(retry.startIfDue(now, true, false))
        }
        check(!retry.startIfDue(now, false, true))
        check(!retry.startIfDue(now, true, false))
        check(!retry.startIfDue(now + 4999, true, false))
        check(retry.startIfDue(now + 5000, true, false))
        check(!retry.startIfDue(now + 5000, true, false))
        check(retry.startIfDue(now + 20000, true, false))

        val q = BleWrites()
        check(!q.enqueue(byteArrayOf()))
        check(q.complete() == null)
        val frames = listOf(1, 19, 20, 21, 40, 41, 180).map { size -> ByteArray(size) { it.toByte() } }
        frames.forEach { check(q.enqueue(it)) }
        for (frame in frames) {
            for (at in frame.indices step 20) {
                val end = minOf(frame.size, at + 20)
                check(checkNotNull(q.begin()).contentEquals(frame.copyOfRange(at, end)))
                check(q.begin() == null)
                check(q.complete() == (end == frame.size))
                check(q.complete() == null)
            }
        }
        check(q.begin() == null)
        check(q.enqueue(ByteArray(41)))
        check(q.begin() != null)
        q.clear()
        check(q.complete() == null && q.begin() == null)
        println("KISS retry, fragmentation and disconnect checks passed")
    }
}
