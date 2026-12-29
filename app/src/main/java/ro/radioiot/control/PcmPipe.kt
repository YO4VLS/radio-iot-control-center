package ro.radioiot.control

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Single DSP producer and single AudioTrack consumer. Each block has exactly one owner. */
internal class PcmPipe {
    class Block {
        val samples = ShortArray(960)
        var size = 0
        var queuedNs = 0L
    }

    private val ready = ArrayBlockingQueue<Block>(12)
    private val spare = ArrayBlockingQueue<Block>(14).apply { repeat(14) { add(Block()) } }
    private var current = spare.remove()
    private var previousNs = 0L
    @Volatile var dropped = 0L; private set
    @Volatile var maxGapMs = 0L; private set
    @Volatile var maxWaitMs = 0L; private set
    @Volatile var maxWriteMs = 0L; private set
    @Volatile var maxDepth = 0; private set
    val depth get() = ready.size

    fun push(input: ShortArray, volume: Float): Double {
        var energy = 0.0
        for (sample in input) {
            val scaled = (sample * volume).toInt().toShort()
            val x = scaled / 32768.0
            energy += x * x
            current.samples[current.size++] = scaled
            if (current.size == current.samples.size) publish(false)
        }
        return energy
    }

    fun finish() { if (current.size > 0) publish(true) }

    private fun publish(tail: Boolean) {
        val now = System.nanoTime()
        if (previousNs != 0L) maxGapMs = maxOf(maxGapMs, (now - previousNs) / 1_000_000)
        previousNs = now
        current.queuedNs = now
        if (tail) {
            if (!ready.offer(current, 200, TimeUnit.MILLISECONDS)) {
                dropped += current.size
                current.size = 0
                return
            }
        } else if (!ready.offer(current)) {
            ready.poll()?.let { dropped += it.size; recycle(it) }
            ready.add(current)
        }
        maxDepth = maxOf(maxDepth, depth)
        current = spare.remove()
    }

    fun take(timeoutMs: Long): Block? = ready.poll(timeoutMs, TimeUnit.MILLISECONDS)?.also {
        maxWaitMs = maxOf(maxWaitMs, (System.nanoTime() - it.queuedNs) / 1_000_000)
    }

    fun wrote(elapsedNs: Long) { maxWriteMs = maxOf(maxWriteMs, elapsedNs / 1_000_000) }
    fun recycle(block: Block) { block.size = 0; spare.add(block) }
}
