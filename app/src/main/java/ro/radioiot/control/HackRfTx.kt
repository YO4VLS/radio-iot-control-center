package ro.radioiot.control

import android.hardware.usb.*
import android.os.Build
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** HackRF transmitter for the amateur bands. The caller has already obtained the operator's confirmation.
 * [next] returns 48 kHz audio blocks and null at the end. TX stops on end, [active] = false, timeout or any USB error;
 * IDLE is always requested, but the RF state itself cannot be read back from the device.
 */
object HackRfTx {
    const val MAX_VGA = 47
    const val MAX_SECONDS = 600
    data class Plan(val hz: Long, val modulation: TxModulation, val vga: Int, val amp: Boolean, val maxSeconds: Int, val tone: Double? = null, val voice: Boolean = false, val deviation: Double = 2500.0, val ppm: Double = 0.0, val sat: SatTrack? = null) {
        /** Lowest and highest Doppler offset from [now] to the end of the longest transmission, including the wait for a digital interval. */
        fun drift(now: Long): ClosedFloatingPointRange<Double> { val s = sat ?: return 0.0..0.0; val v = (0..maxSeconds + 130 step 5).map { s.transmit(now + it * 1000L, hz) }; return v.min() - 50..v.max() + 50 }
        /** Reason this plan must not be sent, or null. */
        fun refusal(now: Long = System.currentTimeMillis()): String? = when {
            !ppm.isFinite() || kotlin.math.abs(ppm) > FreqCorrection.LIMIT -> "Corecție PPM invalidă."
            vga !in 0..MAX_VGA -> "Gain TX în afara intervalului 0–47 dB."
            maxSeconds !in 1..MAX_SECONDS -> "Durata maximă trebuie să fie între 1 și $MAX_SECONDS secunde."
            deviation !in 1000.0..5000.0 -> "Deviație FM între 1 și 5 kHz."
            else -> TxModulator.occupied(modulation, deviation).let { val d = drift(now); if (d.start < -200_000 || d.endInclusive > 200_000) "Corecție Doppler nerealistă." else HamBands.refusal(hz + it.first + kotlin.math.floor(d.start).toLong(), hz + it.last + kotlin.math.ceil(d.endInclusive).toLong()) }
        }
    }

    /** Seconds of signal accepted by the USB endpoint. */
    fun run(manager: UsbManager, d: UsbDevice, plan: Plan, active: () -> Boolean, next: () -> FloatArray?, progress: (Double) -> Unit): Double {
        plan.refusal()?.let { error(it) }
        require(HackRfRx.matches(d) && manager.hasPermission(d)) { "HackRF USB indisponibil" }
        val f = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { i -> (0 until i.endpointCount).any { i.getEndpoint(it).address == 0x02 && i.getEndpoint(it).type == UsbConstants.USB_ENDPOINT_XFER_BULK } } ?: error("Endpoint TX HackRF absent")
        val ep = (0 until f.endpointCount).map { f.getEndpoint(it) }.first { it.address == 0x02 }
        val held = DeviceUse.take(d, "emisia cu HackRF"); val c = try { manager.openDevice(d) ?: error("USB indisponibil") } catch (e: Exception) { held.close(); throw e }
        val queue = ArrayBlockingQueue<ByteArray>(12); val end = ByteArray(0)
        var claimed = false; var producer: Thread? = null; var failure: Throwable? = null; var stopped = false
        fun out(req: Int, v: Int = 0, i: Int = 0, bytes: ByteArray? = null) { val n = bytes?.size ?: 0; check(c.controlTransfer(0x40, req, v, i, bytes, n, 700) == n) { "HackRF TX: control $req" } }
        val chunk = if (Build.VERSION.SDK_INT >= 28) 65536 else 16384
        try {
            check(c.claimInterface(f, false)) { "HackRF ocupat; oprește recepția înainte" }; claimed = true
            out(1, 0); out(17, 0); out(23, 0)
            out(6, bytes = HackRfRx.le(TxModulator.RATE, 1)); val filter = 1750000; out(7, filter and 65535, filter ushr 16)
            val lo = FreqCorrection.command(plan.hz, plan.ppm); out(16, bytes = HackRfRx.le((lo / 1000000).toInt(), (lo % 1000000).toInt()))
            val reply = ByteArray(1); check(c.controlTransfer(0xc0, 21, 0, plan.vga, reply, 1, 700) == 1 && reply[0].toInt() != 0) { "Gain TX ${plan.vga} dB neconfirmat de HackRF" }
            producer = Thread({
                try {
                    // The first sample leaves the antenna about 0.1 s later; Doppler then follows the sample clock, not the queue.
                    val born = System.currentTimeMillis() + 100; val range = plan.drift(born)
                    val modulator = TxModulator(plan.modulation, plan.deviation, plan.tone, plan.voice, plan.sat?.let { s -> { t: Double -> s.transmit(born + (t * 1000).toLong(), plan.hz).coerceIn(range) } }); var run = true
                    while (run && !stopped) { val a = next(); val data = if (a == null) { run = false; modulator.process(FloatArray(480)) } else modulator.process(a)
                        while (!stopped && !queue.offer(data, 100, TimeUnit.MILLISECONDS)) { } }
                } catch (e: Throwable) { failure = e }
                while (!stopped && !queue.offer(end, 100, TimeUnit.MILLISECONDS)) { }
            }, "RadioIoT-TX").apply { isDaemon = true; start() }
            // A few blocks in reserve before the carrier appears; live audio needs about 80 ms for that.
            val ready = System.nanoTime() + 5_000_000_000L
            while (queue.size < 4 && end !in queue && active()) { check(System.nanoTime() < ready) { "Sursa audio nu livrează date" }; Thread.sleep(5) }
            if (!active()) return 0.0
            if (plan.amp) out(17, 1)
            var sent = 0L; val limit = plan.maxSeconds.toLong() * TxModulator.RATE * 2
            val deadline = System.nanoTime() + (plan.maxSeconds + 3) * 1_000_000_000L
            out(1, 2)
            val blocks = TxBlocks(chunk) { b -> val at = System.nanoTime(); var n = c.bulkTransfer(ep, b, b.size, 1000)
                // Refused at once and entirely: the phone has no memory for one large transfer. The same block goes in small pieces.
                if (n < 0 && b.size > 16384 && System.nanoTime() - at < 100_000_000L) { n = 0; while (n < b.size) { val k = c.bulkTransfer(ep, b, n, 16384, 1000); if (k != 16384) break; n += k } }
                check(n == b.size) { "Transfer TX incomplet ($n din ${b.size} octeți)" }; sent += n }
            while (active() && sent < limit && System.nanoTime() < deadline) {
                val data = queue.poll(300, TimeUnit.MILLISECONDS); if (data == null) { failure?.let { throw it }; error("Sursa audio s-a întrerupt") }
                if (data === end) { failure?.let { throw it }; break }
                blocks.write(data, active); progress(sent / 2.0 / TxModulator.RATE)
            }
            val seconds = sent / 2.0 / TxModulator.RATE
            // Push the last samples through the device buffer; on an operator stop go idle at once.
            if (active()) blocks.finish(98304)
            return seconds
        } finally {
            stopped = true; var idle: Throwable? = null
            if (claimed) { idle = runCatching { out(1, 0) }.exceptionOrNull(); runCatching { out(17, 0) }; runCatching { c.releaseInterface(f) } }
            c.close(); held.close(); queue.clear(); producer?.let { it.interrupt(); runCatching { it.join(500) } }
            if (idle != null) error("Comanda IDLE neconfirmată. Deconectează HackRF acum.")
        }
    }
}

/** The device consumes whole 16 KiB buffers; a short USB packet would shift I and Q, so only full blocks are sent. */
class TxBlocks(size: Int, private val send: (ByteArray) -> Unit) {
    init { require(size % 16384 == 0) }
    private val block = ByteArray(size); private var at = 0
    fun write(data: ByteArray, active: () -> Boolean = { true }) { var from = 0
        while (from < data.size && active()) { val n = minOf(block.size - at, data.size - from); data.copyInto(block, at, from, from + n); at += n; from += n; if (at == block.size) { at = 0; send(block) } } }
    /** Pads with silence: at least [tail] zero bytes follow the signal. */
    fun finish(tail: Int) { write(ByteArray(tail)); if (at > 0) write(ByteArray(block.size - at)) }
}
