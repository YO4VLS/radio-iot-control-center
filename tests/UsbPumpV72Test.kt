package ro.radioiot.control

/** Queued USB transfers over a simulated host. No Android and no receiver. */
object UsbPumpV72Test {
    /** Finishes the transfers in order and fills them with a running counter. */
    private class Host(val limit: Int = 1 shl 20, val room: Int = 100) : UsbQueue {
        val line = ArrayDeque<Pair<Int, Int>>(); val data = HashMap<Int, ByteArray>(); var next = 0; var dead = false; var gone = false; var ready = Int.MAX_VALUE; val cancelled = HashSet<Int>(); var closed = false; var least = Int.MAX_VALUE; var early = false
        override fun submit(slot: Int, size: Int): Boolean { check(line.none { it.first == slot }) { "Slot $slot queued twice" }; if (size > limit || line.size >= room || gone) return false; line += slot to size; return true }
        override fun await(ms: Long): UsbQueue.Done? {
            least = minOf(least, line.size); if (gone) error("gone"); val (s, n) = line.firstOrNull() ?: return null
            if (s in cancelled) { line.removeFirst(); cancelled -= s; return UsbQueue.Done(s, 0) }
            if (ready == 0) return null; if (ready != Int.MAX_VALUE) ready--
            line.removeFirst(); if (dead) { dead = false; return UsbQueue.Done(s, 0) }
            data[s] = ByteArray(n) { (next++ / 2 % 251).toByte() }; return UsbQueue.Done(s, n) }
        override fun cancel(slot: Int) { cancelled += slot }
        override fun copy(slot: Int, at: Int, to: ByteArray, off: Int, n: Int) { data[slot]!!.copyInto(to, off, at, at + n) }
        override fun close() { early = line.isNotEmpty(); closed = true }
    }
    private fun full(p: UsbPump, b: ByteArray) { var at = 0; while (at < b.size) { val n = p.read(b, at, b.size - at, 10); check(n > 0) { "read $n" }; at += n } }

    @JvmStatic fun main(args: Array<String>) {
        // The order survives reads that do not match the transfers, and the host never runs dry.
        val h = Host(); val p = UsbPump(h); check(p.start(131072) && p.size == 131072 && p.waiting == 8); var want = 0; val r = java.util.Random(3)
        repeat(400) { val b = ByteArray(1 + r.nextInt(70000)); full(p, b); for (x in b) check(x == (want++ / 2 % 251).toByte()) { "Order at $want" } }
        check(h.least >= 7 && p.waiting >= 7) { "Only ${h.least} transfers were waiting" }
        // Moving the receiver drops only what had arrived.
        h.ready = 5; p.flush(); check(h.ready == 0 && p.waiting == 8); h.ready = Int.MAX_VALUE; val fresh = h.next; val b = ByteArray(2); full(p, b); check(b[0] == (fresh / 2 % 251).toByte())
        // Nothing in time is not an error; an empty transfer is.
        full(p, ByteArray(131070)); h.ready = 0; check(p.read(b, 0, 2, 1) == 0); h.ready = Int.MAX_VALUE; h.dead = true; check(p.read(b, 0, 2, 1) == -1)
        p.stop(); check(h.line.isEmpty()) { "Transfers left: ${h.line}" }; check(p.start(131072) && p.read(b, 0, 2, 1) == 2)
        p.close(); check(h.closed && !h.early) { "Closed with transfers waiting" }
        // Phones with little memory for USB.
        Host(limit = 32768).let { x -> val q = UsbPump(x); check(q.start(131072) && q.size == 32768 && q.waiting == 32) }
        Host(room = 3).let { x -> val q = UsbPump(x); check(q.start(131072) && q.waiting == 3); full(q, ByteArray(500_000)) }
        Host(room = 1).let { x -> check(!UsbPump(x).start(131072) && x.line.isEmpty()) }; Host(limit = 100).let { check(!UsbPump(it).start(131072)) }
        // Unplugged while reading: an exception, and closing does not wait forever.
        Host().let { x -> val q = UsbPump(x); q.start(16384); x.gone = true; check(runCatching { q.read(b, 0, 2, 1) }.isFailure); val t = System.nanoTime(); q.close(); check(System.nanoTime() - t < 2e9 && x.closed) }
        check(UsbPump.sizeFor(2_400_000, 131072) == 32768 && UsbPump.sizeFor(8_000_000, 131072) == 65536 && UsbPump.sizeFor(20_000_000, 131072) == 131072 && UsbPump.sizeFor(20_000_000, 16384) == 16384 && UsbPump.sizeFor(250_000, 131072) == 16384) { "Sizes" }
        println("PASS: queued USB transfers, order, retune, small phones, failure and close")
    }
}
