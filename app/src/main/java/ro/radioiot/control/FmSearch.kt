package ro.radioiot.control

import android.content.Context
import kotlin.math.*

data class FmStation(val hz: Long, val db: Float, val name: String = "")

/** Finds FM broadcast stations in the spectra received while the band moves; pure calculation. */
class FmScan {
    companion object {
        const val LOW = 87_500_000L; const val HIGH = 108_000_000L; const val RASTER = 100_000L
        /** Signal of a broadcast above the noise of the same picture, dB. */
        const val MARGIN = 9f
        /** Centres that cover the whole band using only the flat part of each picture. */
        fun centers(rate: Int): List<Long> { val use = (rate * .7).toLong(); val n = ceil((HIGH - LOW).toDouble() / use).toInt()
            return List(n) { LOW + (HIGH - LOW) * (2L * it + 1) / (2L * n) } }
        fun format(l: List<FmStation>) = l.joinToString("\n") { "${it.hz}|${it.db.roundToInt()}|${it.name.replace(Regex("[\r\n|]+"), " ").trim()}" }
        fun parse(s: String) = s.lines().mapNotNull { line -> val p = line.split('|', limit = 3); val hz = p[0].toLongOrNull()?.takeIf { it in LOW..HIGH }
            if (hz == null || p.size < 3) null else FmStation(hz, p[1].toFloatOrNull() ?: 0f, p[2]) }.take(300)
        /** Station name in a text of [RdsDecoder]; empty until all its parts were received. */
        fun name(rds: String) = rds.lineSequence().first().substringAfter(" • ", "").trim()
    }
    private class Channel(val db: Float, val off: Long)
    private val found = HashMap<Long, Channel>()

    /** [frames] are pictures of the same band in dBFS; their powers are averaged. */
    fun add(frames: List<FloatArray>, center: Long, rate: Int) {
        val n = frames.firstOrNull()?.size ?: return; val p = DoubleArray(n)
        frames.filter { it.size == n }.forEach { f -> for (i in p.indices) p[i] += 10.0.pow(f[i] / 10.0) }
        val per = rate.toDouble() / n; val low = center - rate / 2.0
        // The receiver leaves a line in the middle; it is replaced by what is beside it.
        val mid = n / 2; val near = min(p[mid - 6], p[mid + 6]); for (i in mid - 3..mid + 3) p[i] = min(p[i], near)
        val used = p.copyOfRange((n * .1).toInt(), (n * .9).toInt()).also { it.sort() }; val floor = max(used[used.size / 10], 1e-16)
        var hz = ceil((center - rate * .38) / RASTER).toLong() * RASTER
        while (hz <= center + rate * .38) {
            if (hz in LOW..HIGH) {
                val a = ((hz - 75_000 - low) / per).roundToInt().coerceIn(0, n - 1); val b = ((hz + 75_000 - low) / per).roundToInt().coerceIn(a, n - 1)
                val part = (a..b).sumOf { p[it] } / (b - a + 1)
                // A carrier without modulation or an interference is only a few kilohertz wide.
                val wide = (a..b).count { p[it] > floor * 4 }
                val db = if (wide * per < 40_000) 0f else (10 * log10(part / floor)).toFloat(); val off = abs(hz - center)
                if (found[hz]?.let { it.off <= off } != true) found[hz] = Channel(db, off)
            }
            hz += RASTER
        }
    }
    /** Channels stronger than their neighbours; two stations are at least 200 kHz apart. */
    fun stations(): List<FmStation> {
        val taken = ArrayList<FmStation>()
        found.entries.filter { it.value.db >= MARGIN }.sortedByDescending { it.value.db }.forEach { (hz, c) ->
            val beside = max(found[hz - RASTER]?.db ?: 0f, found[hz + RASTER]?.db ?: 0f)
            // The slope of a strong neighbour is not a station of its own.
            if (c.db >= beside && taken.none { abs(it.hz - hz) < 2 * RASTER } && taken.none { abs(it.hz - hz) <= 3 * RASTER && it.db - c.db > 25 }) taken += FmStation(hz, c.db)
        }
        return taken.sortedBy { it.hz }
    }
}

/** Runs the search with the receiver that is already on. */
object FmSearch : BandRun("Căutare oprită.") {
    private const val PICTURES = 5; private const val PATIENCE = 4_000L; private const val NAME_MS = 7_000L
    var stations: List<FmStation> = emptyList(); private set
    private var loaded = false

    fun load(c: Context) { if (loaded) return; loaded = true; stations = FmScan.parse(prefs(c).getString("fmStations", "").orEmpty()) }
    private fun prefs(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    private fun save(c: Context, l: List<FmStation>) { stations = l; prefs(c).edit().putString("fmStations", FmScan.format(l)).apply() }
    /** Null when it can start, otherwise what is missing. */
    fun refusal() = missing(1_000_000, "Alege cel puțin 1 MHz la Receptor → Reglaje fine.")

    fun scan(app: Context) {
        if (refusal() != null) return; val context = app.applicationContext; begin("Caut posturi FM…"); val mark = token
        val base = before!!; val scan = FmScan(); val centers = FmScan.centers(base.rate); var missed = 0
        fun step(n: Int) {
            if (n == centers.size) { val l = scan.stations(); val old = stations.associate { it.hz to it.name }; save(context, l.map { it.copy(name = old[it.hz].orEmpty()) })
                end(if (missed == centers.size) "Nu a venit nicio imagine de la receptor." else (if (l.isEmpty()) "Niciun post găsit. Verifică antena și sensibilitatea." else "Posturi găsite: ${l.size}.") + (if (missed > 0) " Părți de bandă fără imagine: $missed." else "")); return }
            if (n > 0 && !mine()) return
            status = "Caut posturi FM: ${n + 1} din ${centers.size}"; val at = centers[n]
            if (!go(base.copy(hz = at, center = at, mode = RxMode.SPECTRUM, adsb = false, ook = false, ais = false, aprs = false, dtmf = false, rds = false, live = LiveMode.OFF))) return
            // The gain needs a moment to follow the new band.
            pictures(at, PICTURES, 250, PATIENCE, mark) { frames -> if (frames.isEmpty()) missed++ else scan.add(frames, at, base.rate); step(n + 1) }
        }
        step(0)
    }

    /** Listens to each station for its RDS name; a weak one stays without a name. */
    fun names(app: Context) {
        if (refusal() != null || stations.isEmpty()) return; val context = app.applicationContext; begin("Citesc numele…"); val mark = token
        val base = before!!; val todo = stations.filter { it.name.isEmpty() }.ifEmpty { stations }; var got = 0
        fun step(n: Int) {
            if (n == todo.size) { end("Nume citite: $got din ${todo.size}."); return }
            if (n > 0 && !mine()) return
            val hz = todo[n].hz; status = "Citesc numele: ${n + 1} din ${todo.size}"
            if (!go(base.copy(hz = hz, center = hz - base.rate / 8, mode = RxMode.WFM, rds = true, adsb = false, ook = false, ais = false, aprs = false, dtmf = false, live = LiveMode.OFF))) return
            val start = now()
            fun look() {
                if (!mine()) return; val s = SdrPlayback.snapshot; val name = if (now() - start > 700 && s.tuned == hz) FmScan.name(s.rds) else ""
                if (name.isNotEmpty()) { got++; save(context, stations.map { if (it.hz == hz) it.copy(name = name) else it }); step(n + 1) }
                else if (now() - start > NAME_MS) step(n + 1) else later(150, mark, ::look)
            }
            later(150, mark, ::look)
        }
        step(0)
    }
}
