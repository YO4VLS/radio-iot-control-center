package ro.radioiot.control

import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbRequest
import java.nio.ByteBuffer
import java.util.concurrent.TimeoutException

/** Transfers that wait in the USB host. A small interface, so that the logic is tested without a phone. */
internal interface UsbQueue {
    class Done(val slot: Int, val bytes: Int)
    fun submit(slot: Int, size: Int): Boolean
    /** The next finished transfer, null when none finished in time. An exception means that the device is gone. */
    fun await(ms: Long): Done?
    fun cancel(slot: Int)
    fun copy(slot: Int, at: Int, to: ByteArray, off: Int, n: Int)
    fun close()
}

/**
 * Keeps several transfers queued, so that the receiver always has where to put its samples while the application works.
 * Finished transfers come back in the order in which they were queued. One thread only.
 */
internal class UsbPump(private val q: UsbQueue) {
    private val pending = BooleanArray(MAX_SLOTS)
    private var slot = -1
    private var at = 0
    private var have = 0
    var size = 0
        private set
    val waiting get() = pending.count { it }

    /** Tries smaller transfers when the phone refuses the large ones. False when not even two can wait. */
    fun start(largest: Int): Boolean {
        stop()
        var n = largest
        while (n >= SMALLEST) {
            val count = minOf(TOTAL / n, MAX_SLOTS)
            for (i in 0 until count) if (q.submit(i, n)) pending[i] = true else break
            if (waiting >= 2) { size = n; return true }
            stop(); n /= 2
        }
        return false
    }

    /** Bytes read, 0 when nothing came in time, -1 when the stream is broken and has to be started again. */
    fun read(b: ByteArray, off: Int, len: Int, timeoutMs: Long): Int {
        if (slot < 0) {
            if (waiting == 0) return -1
            val d = q.await(timeoutMs) ?: return 0
            pending[d.slot] = false
            // Android does not tell the error of a transfer; the receiver itself never sends an empty one.
            if (d.bytes <= 0) return -1
            slot = d.slot; at = 0; have = d.bytes
        }
        val n = minOf(len, have - at)
        q.copy(slot, at, b, off, n); at += n
        if (at == have) again()
        return n
    }
    private fun again() { val s = slot; slot = -1; pending[s] = q.submit(s, size) }

    /** Throws away what has already arrived, after the receiver was moved. The transfers go on. */
    fun flush() {
        if (slot >= 0) again()
        repeat(MAX_SLOTS) { val d = q.await(0) ?: return; pending[d.slot] = false; if (d.bytes <= 0) return; pending[d.slot] = q.submit(d.slot, size) }
    }

    /** Every transfer must come back before the connection is closed. */
    fun stop() {
        slot = -1
        for (i in pending.indices) if (pending[i]) runCatching { q.cancel(i) }
        var silent = 0
        while (waiting > 0 && silent < 5) { val d = runCatching { q.await(100) }.getOrNull(); if (d == null) silent++ else pending[d.slot] = false }
        pending.fill(false)
    }
    fun close() { stop(); q.close() }

    companion object {
        const val MAX_SLOTS = 32
        const val SMALLEST = 16384
        /** The same amount as libhackrf. */
        const val TOTAL = 1 shl 20
        /** About 8 ms of samples per transfer: rare enough for the phone, short enough for the sound. */
        fun sizeFor(rate: Int, largest: Int): Int { var n = SMALLEST; while (n * 2 <= largest && n * 2 <= rate * 2L * 8 / 1000) n *= 2; return n }
    }
}

internal class AndroidUsbQueue(private val c: UsbDeviceConnection, private val e: UsbEndpoint) : UsbQueue {
    private val requests = arrayOfNulls<UsbRequest>(UsbPump.MAX_SLOTS)
    private val buffers = arrayOfNulls<ByteBuffer>(UsbPump.MAX_SLOTS)
    override fun submit(slot: Int, size: Int): Boolean {
        val r = requests[slot] ?: UsbRequest().let { if (!it.initialize(c, e)) { it.close(); return false }; it.clientData = slot; requests[slot] = it; it }
        val b = buffers[slot]?.takeIf { it.capacity() >= size } ?: ByteBuffer.allocateDirect(size).also { buffers[slot] = it }
        b.clear(); b.limit(size)
        return runCatching { r.queue(b) }.getOrDefault(false)
    }
    override fun await(ms: Long): UsbQueue.Done? {
        val r = try { c.requestWait(ms) } catch (_: TimeoutException) { return null }
        val s = checkNotNull(r) { "transfer USB întrerupt" }.clientData as Int
        return UsbQueue.Done(s, buffers[s]!!.position())
    }
    override fun cancel(slot: Int) { requests[slot]?.cancel() }
    override fun copy(slot: Int, at: Int, to: ByteArray, off: Int, n: Int) { val b = buffers[slot]!!; b.position(at); b.get(to, off, n) }
    override fun close() { for (i in requests.indices) { requests[i]?.close(); requests[i] = null; buffers[i] = null } }
}
