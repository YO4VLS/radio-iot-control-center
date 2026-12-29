package ro.radioiot.control

import kotlin.math.*

object SpectrumWorkerTest {
    @JvmStatic fun main(args: Array<String>) {
        check(SpectrumWorker.intervalNs(true, false) == 80_000_000L)
        check(SpectrumWorker.intervalNs(false, true) == 80_000_000L)
        check(SpectrumWorker.intervalNs(false, false) == 500_000_000L)
        val iq = ByteArray(16384) { ((it * 73 + it / 7) % 256).toByte() }
        val fft = SdrFft(2048)
        val reference = (0 until 4).map { fft.spectrum(iq, it * 4096) }
        val worker = SpectrumWorker()
        fun waitFor(center: Long): FloatArray {
            val end = System.nanoTime() + 5_000_000_000L
            while (System.nanoTime() < end) {
                if (center == 3L) worker.offer(iq, center, true)
                worker.frame(center)?.let { return it }
                Thread.sleep(2)
            }
            error("FFT timeout")
        }
        worker.use {
            worker.offer(ByteArray(16), 1, false)
            check(worker.skipped == 1L)
            worker.offer(iq, 2, false)
            iq.fill(0)
            val first = waitFor(2)
            check(worker.frame(3) == null)
            for (i in first.indices) {
                val power = reference.sumOf { 10.0.pow(it[i] / 10.0) } / 4
                check(first[i] == (10 * log10(power.coerceAtLeast(1e-16))).toFloat())
            }
            val saved = first.copyOf()
            // The producer can continue immediately even while the worker is busy.
            repeat(1000) { worker.offer(iq, 3, true) }
            val second = waitFor(3)
            check(first.contentEquals(saved) && second !== first && worker.frame(2) == null)
        }
    }
}
