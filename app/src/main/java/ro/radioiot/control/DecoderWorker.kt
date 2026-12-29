package ro.radioiot.control

import java.util.concurrent.ArrayBlockingQueue

/**
 * Runs decoders on their own thread. The DSP thread, which also makes the sound, only hands over a block and never waits.
 * When the decoders are too slow whole blocks are skipped and counted, then the decoders start again,
 * because half a frame joined with another one is not a frame.
 *
 * [copy] receives an array that is free again, or null, and returns the block that the worker may keep.
 */
internal class DecoderWorker<T : Any>(
    name: String, capacity: Int, private val failed: (Exception) -> Unit, private val copy: (T, T?) -> T = { block, _ -> block }
) : AutoCloseable {
    /** One uninterrupted piece of signal; another piece needs new decoders. */
    private class Run<T>(val build: () -> List<(T) -> Unit>)
    private class Job<T>(val run: Run<T>, val block: T)

    private val queue = ArrayBlockingQueue<Job<T>>(capacity)
    private val spare = ArrayBlockingQueue<T>(capacity + 1)
    private var run: Run<T>? = null
    private var gap = false
    @Volatile private var closed = false
    /** Blocks that did not reach the decoders. */
    @Volatile var skipped = 0L
        private set

    private val thread = Thread({
        var current: Run<T>? = null
        var decoders = emptyList<(T) -> Unit>()
        while (!closed) {
            val job = try { queue.take() } catch (_: InterruptedException) { break }
            try {
                if (job.run !== current) { current = job.run; decoders = emptyList(); decoders = job.run.build() }
                for (d in decoders) d(job.block)
            } catch (e: Exception) {
                // Reception and sound go on; the decoders wait for the next change of the settings or of the frequency.
                decoders = emptyList()
                if (!closed) failed(e)
            }
            spare.offer(job.block)
        }
    }, name).apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }

    /** DSP thread only, as [offer]. Blocks already handed over are still decoded by the previous decoders. Null means no decoders. */
    fun use(build: (() -> List<(T) -> Unit>)?) { run = build?.let { Run(it) }; gap = false }

    fun offer(block: T) {
        val now = run ?: return
        if (closed) return
        // The DSP thread is the only producer, so a free place cannot disappear.
        if (queue.remainingCapacity() == 0) { skipped++; gap = true; return }
        val next = if (gap) Run(now.build).also { run = it; gap = false } else now
        queue.add(Job(next, copy(block, spare.poll())))
    }

    override fun close() { closed = true; thread.interrupt(); queue.clear() }
}
