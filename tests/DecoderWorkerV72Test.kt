package ro.radioiot.control

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Decoders on their own thread, the samples that never arrived and the reason of the breaks in the sound. */
object DecoderWorkerV72Test {
    private fun until(what: String, done: () -> Boolean) { val end = System.nanoTime() + 5_000_000_000L; while (!done()) { check(System.nanoTime() < end) { "Timeout: $what" }; Thread.sleep(1) } }

    private fun order() {
        val seen = java.util.Collections.synchronizedList(ArrayList<Int>()); val threads = java.util.Collections.synchronizedSet(HashSet<String>())
        DecoderWorker<ByteArray>("test-order", 64, { throw it }) { b, free -> (free ?: ByteArray(b.size)).also { b.copyInto(it) } }.use { w ->
            val pooled = ByteArray(4)
            w.offer(pooled) // no decoders yet: not an error and not a loss
            w.use { listOf({ b -> threads += Thread.currentThread().name; seen += b[0].toInt() }) }
            repeat(1000) { i -> while (seen.size < i - 40) Thread.yield(); pooled.fill((i % 100).toByte()); w.offer(pooled) }
            pooled.fill(-1); until("all blocks") { seen.size == 1000 }
            check(seen == List(1000) { it % 100 } && w.skipped == 0L && threads == setOf("test-order")) { "Order, copy or thread" }
            // The settings change: blocks handed over before still go to the old decoder.
            val a = ArrayList<Int>(); val b = java.util.Collections.synchronizedList(ArrayList<Int>())
            w.use { listOf({ x -> a += x[0].toInt() }) }; pooled.fill(1); w.offer(pooled); w.use { listOf({ x -> b += x[0].toInt() }) }; pooled.fill(2); w.offer(pooled)
            until("change") { b.size == 1 }; check(a == listOf(1) && b == listOf(2)) { "$a $b" }
            w.use(null); w.offer(pooled); Thread.sleep(20); check(b.size == 1 && w.skipped == 0L)
        }
    }

    private fun slow() {
        val hold = CountDownLatch(1); val entered = CountDownLatch(1); val built = java.util.concurrent.atomic.AtomicInteger(); val got = java.util.Collections.synchronizedList(ArrayList<Pair<Int, Int>>())
        DecoderWorker<ShortArray>("test-slow", 4, { throw it }).use { w ->
            w.use { val n = built.incrementAndGet(); listOf({ b -> entered.countDown(); hold.await(); got += n to b[0].toInt() }) }
            w.offer(shortArrayOf(0)); check(entered.await(5, TimeUnit.SECONDS))
            val t = System.nanoTime(); for (i in 1..20) w.offer(shortArrayOf(i.toShort())); val ms = (System.nanoTime() - t) / 1e6
            check(ms < 500 && w.skipped == 16L) { "The DSP thread waited $ms ms, skipped ${w.skipped}" }
            hold.countDown(); until("queue") { got.size == 5 }; w.offer(shortArrayOf(21)); until("after the gap") { got.size == 6 }
            check(got == listOf(1 to 0, 1 to 1, 1 to 2, 1 to 3, 1 to 4, 2 to 21)) { "A new decoder must start after a gap: $got" }
        }
    }

    private fun broken() {
        val errors = java.util.Collections.synchronizedList(ArrayList<String>()); val good = java.util.concurrent.atomic.AtomicInteger()
        DecoderWorker<ShortArray>("test-broken", 8, { errors += it.message.orEmpty() }).use { w ->
            w.use { listOf({ _ -> error("spart") }) }; repeat(3) { w.offer(shortArrayOf(1)) }; until("error") { errors.isNotEmpty() }
            w.use { listOf({ _ -> good.incrementAndGet() }) }; w.offer(shortArrayOf(1)); until("next decoder") { good.get() == 1 }; check(errors == listOf("spart")) { "$errors" }
        }
    }

    /** The same radio packet decoded on the DSP thread and on the worker. */
    private fun aprs() {
        val p = AprsPacket("N0CALL", "APZRIO", listOf("WIDE1-1"), ">test 0.72"); val pcm = TxSignals.afsk1200(AprsProtocol.encode(p)).let { f -> ShortArray(f.size) { (f[it] * 20000).toInt().toShort() } }; val direct = ArrayList<String>(); val far = java.util.Collections.synchronizedList(ArrayList<String>())
        val pieces = (pcm.indices step 192).map { pcm.copyOfRange(it, minOf(it + 192, pcm.size)) } + List(20) { ShortArray(192) }
        val d = AfskAprs { direct += it }; pieces.forEach(d::feed); check(direct.size == 1) { "Test packet not decoded: $direct" }
        DecoderWorker<ShortArray>("test-aprs", pieces.size, { throw it }).use { w -> w.use { listOf(AfskAprs { far += it }::feed) }; pieces.forEach(w::offer); until("packet") { far.size == 1 }; check(far == direct) }
    }

    private fun clock() {
        val s = 1_000_000_000L
        fun run(rate: Int, real: Double, seconds: Int, pauseAt: Int = -1): SampleClock { val c = SampleClock(rate); val n = 8192; val step = n / real * 1e9; var t = 5.0 * s; for (i in 0 until (seconds * real / n).toInt()) { if (i == pauseAt) { c.pause(); t += 20.0 * s }; c.add(n, t.toLong()); t += step }; return c }
        check(run(2_048_000, 2_048_000.0, 20).missingPpm == null) { "Too early" }
        check(kotlin.math.abs(run(2_048_000, 2_048_000.0, 60).missingPpm!!) < 1) { "Complete" }
        check(kotlin.math.abs(run(2_048_000, 2_048_000 * .99, 60).missingPpm!! - 10_000) < 5) { "One percent" }
        check(kotlin.math.abs(run(250_000, 250_000 * 1.00005, 60).missingPpm!! + 50) < 5) { "Crystal" }
        // A move of the receiver or a new connection is not a loss.
        check(kotlin.math.abs(run(2_048_000, 2_048_000.0, 60, 5000).missingPpm!!) < 1) { "Pause" }
        check(SampleClock.text(null) == "se măsoară" && SampleClock.text(12_000.0).let { it.startsWith("lipsesc 1") && it.endsWith("20%") } && "complet" in SampleClock.text(-90.0) && "peste" in SampleClock.text(-900.0))
    }

    private fun cause() {
        check(UnderrunCause.of(0, 5, 9000.0, 900) == null) { "No break, no reason" }
        check("procesare" in UnderrunCause.of(3, 1, 9000.0, 900)!!); check("nu se poate" in UnderrunCause.of(3, 0, null, 900)!!)
        check("prea puține" in UnderrunCause.of(3, 0, 9000.0, 900)!!); check("900 ms" in UnderrunCause.of(3, 0, 40.0, 900)!!); check("Android" in UnderrunCause.of(3, 0, 40.0, 30)!!)
    }

    @JvmStatic fun main(args: Array<String>) { order(); slow(); broken(); aprs(); clock(); cause(); println("PASS: decoder threads, missing samples and probable cause") }
}
