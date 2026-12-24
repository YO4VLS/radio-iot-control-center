package ro.radioiot.control

import kotlin.math.log10
import kotlin.math.pow

/** Airtime of the 2.4 GHz band, one slot per MHz from 2400 to 2483, from HackRF spectra. Levels are relative (dBFS), not dBm. */
class Band24 {
    companion object {
        const val SLOTS = 84; const val RATE = 20_000_000; const val SIZE = 1024; const val STEP = 14
        /** Six windows of 14 MHz: the flat part of a 20 MS/s capture. */
        val centers: List<Long> = (0 until SLOTS / STEP).map { (2400 + it * STEP + STEP / 2) * 1_000_000L }
        const val ABOVE = 7f; private const val DEAD = -140f; private const val KEEP = .85f
        fun wifiCenter(channel: Int) = 2407 + 5 * channel
        val bleAdvertising = linkedMapOf(37 to 2402, 38 to 2426, 39 to 2480)
        fun word(share: Float) = when { share < .03f -> "liber"; share < .12f -> "puțin folosit"; share < .35f -> "ocupat"; else -> "foarte ocupat" }
    }
    private val busy = FloatArray(SLOTS); private val top = FloatArray(SLOTS) { -160f }; private val floors = FloatArray(centers.size) { Float.NaN }
    private val narrow = FloatArray(centers.size); private val wide = FloatArray(centers.size); private val visits = IntArray(centers.size)
    val duty: FloatArray get() = busy.copyOf()
    val peak: FloatArray get() = top.copyOf()
    /** Level above the noise in the most recent visit, for the waterfall. */
    val last = FloatArray(SLOTS)
    val ready get() = visits.all { it > 0 }
    var overload = false; private set
    private var clippedWindows = 0f

    /** Slot levels of one spectrum: mean power of the bins of each MHz; the DC bins are left out. */
    private fun levels(s: FloatArray): FloatArray { val perMhz = SIZE / (RATE / 1e6)
        return FloatArray(STEP) { k -> val from = (SIZE / 2 + (k - STEP / 2) * perMhz).toInt(); val to = (SIZE / 2 + (k + 1 - STEP / 2) * perMhz).toInt(); var sum = 0.0; var n = 0
            for (i in from until to) if (i !in SIZE / 2 - 3..SIZE / 2 + 3) { sum += 10.0.pow(s[i] / 10.0); n++ }
            (10 * log10((sum / n).coerceAtLeast(1e-16))).toFloat() } }

    /** Adds the spectra captured on window [index]; [clipped] is the share of samples at the limit of the converter. */
    fun add(index: Int, spectra: List<FloatArray>, clipped: Double = 0.0) {
        val rows = spectra.map { require(it.size == SIZE); levels(it) }.filter { r -> r.all { it > DEAD } }; if (rows.isEmpty()) return
        clippedWindows = clippedWindows * .9f + if (clipped > .002) .1f else 0f; overload = clippedWindows > .15f
        val sorted = rows.flatMap { it.asList() }.sorted(); val quiet = sorted[sorted.size / 10]
        // The noise is the quietest moment heard; it rises slowly so that a gain change is followed.
        floors[index] = if (floors[index].isNaN()) quiet else minOf(quiet, floors[index] + .02f)
        val floor = minOf(floors[index], floors.filter { !it.isNaN() }.min() + 5f)
        val hits = IntArray(STEP); var few = 0; var many = 0; val high = FloatArray(STEP) { -160f }
        for (r in rows) { var run = 0; var longest = 0
            for (k in 0 until STEP) { if (r[k] > high[k]) high[k] = r[k]; if (r[k] > floor + ABOVE) { hits[k]++; run++; longest = maxOf(longest, run) } else run = 0 }
            if (longest in 1..3) few++ else if (longest >= 8) many++ }
        val first = visits[index]++ == 0; val keep = if (first) 0f else KEEP
        for (k in 0 until STEP) { val slot = index * STEP + k
            busy[slot] = busy[slot] * keep + hits[k] / rows.size.toFloat() * (1 - keep)
            top[slot] = if (first) high[k] else maxOf(high[k], top[slot] - .15f); last[slot] = (high[k] - floor).coerceAtLeast(0f) }
        narrow[index] = narrow[index] * keep + few / rows.size.toFloat() * (1 - keep); wide[index] = wide[index] * keep + many / rows.size.toFloat() * (1 - keep)
    }
    private fun share(from: Int, to: Int): Float { var s = 0f; var n = 0; for (f in from..to) if (f - 2400 in 0 until SLOTS) { s += busy[f - 2400]; n++ }; return if (n == 0) 0f else s / n }
    /** Share of time when the 1 MHz slots of the Bluetooth band (2402–2480) are in use, averaged over the band. */
    fun bluetoothBand() = share(2402, 2480)
    /** Bluetooth Classic hops over 79 channels; it can work around the busy ones. */
    fun freeBluetoothChannels() = (2402..2480).count { busy[it - 2400] < .1f }
    fun wifi(channel: Int) = wifiCenter(channel).let { share(it - 8, it + 8) }
    fun advertising(channel: Int) = share(bleAdvertising.getValue(channel), bleAdvertising.getValue(channel))
    /** Short, narrow bursts look like Bluetooth, Zigbee or remote controls; wide ones look like Wi-Fi. A shape, not an identification. */
    fun narrowShare() = narrow.average().toFloat(); fun wideShare() = wide.average().toFloat()
    fun verdict(): String = "Banda este ${word(bluetoothBand()).let { if (it.endsWith("t") || it.endsWith("r")) it + "ă" else it }}: semnal în ${percent(bluetoothBand())} din timp, în medie pe canal. ${freeBluetoothChannels()} din 79 de canale Bluetooth sunt aproape libere."
    fun percent(v: Float) = if (v > 0 && v < .01f) "sub 1%" else "${(v * 100 + .5f).toInt()}%"
}
