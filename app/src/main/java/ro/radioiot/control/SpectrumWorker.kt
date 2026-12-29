package ro.radioiot.control

import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.*

/** Only display work is skipped under load. The IQ reader always gets its buffer back immediately. */
internal class SpectrumWorker : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "RadioIoT-FFT").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1 }
    }
    private val busy = AtomicBoolean()
    private val iq = ByteArray(16384)
    private val fft = SdrFft(2048)
    private val powers = DoubleArray(2048)
    private val bins = FloatArray(2048)
    private data class Frame(val center: Long, val values: FloatArray)
    @Volatile private var latest: Frame? = null
    @Volatile var skipped = 0L
        private set
    @Volatile var maxComputeMs = 0L
        private set

    fun frame(center: Long) = latest?.takeIf { it.center == center }?.values

    /** Called by the DSP thread only, as is close(). Copy before returning the pooled IQ block. */
    fun offer(bytes: ByteArray, center: Long, hack: Boolean) {
        if (worker.isShutdown || bytes.size < iq.size || !busy.compareAndSet(false, true)) {
            skipped++
            return
        }
        bytes.copyInto(iq, endIndex = iq.size)
        worker.execute {
            try {
                val start = System.nanoTime()
                powers.fill(0.0)
                for (offset in iq.indices step 4096) {
                    fft.spectrumInto(iq, offset, bins)
                    for (i in bins.indices) powers[i] += 10.0.pow(bins[i] / 10.0)
                }
                // Published arrays may be retained by the waterfall or radiosonde search.
                val values = FloatArray(2048) { (10 * log10((powers[it] / 4).coerceAtLeast(1e-16))).toFloat() }
                if (hack) hideSpike(values)
                maxComputeMs = maxOf(maxComputeMs, (System.nanoTime() - start) / 1_000_000)
                latest = Frame(center, values)
            } finally {
                busy.set(false)
            }
        }
    }

    override fun close() { worker.shutdownNow() }

    companion object {
        fun intervalNs(interactive: Boolean, liveDecoder: Boolean) =
            if (interactive || liveDecoder) 80_000_000L else 500_000_000L
    }
}

/** The oscillator of a HackRF leaves a constant spike in the middle; on the picture it is replaced by its neighbours. */
internal fun hideSpike(v:FloatArray){val m=v.size/2;val a=v[m-4];val b=v[m+4];for(i in -3..3)v[m+i]=minOf(v[m+i],a+(b-a)*(i+4)/8)}
