package ro.radioiot.control

import android.content.Context

data class PanoBand(val name: String, val low: Long, val high: Long, val channels: List<WideChannel> = emptyList())

/** Repeats passes over a wide band with the receiver that is already on, also while another page is open or the screen is off. */
object PanoSearch : DabRun("Scanare oprită.") {
    val DAB = PanoBand("DAB, 174–240 MHz", 174_000_000, 240_160_000, PanoScan.dab)
    val TV = PanoBand("TV, 470–694 MHz", 469_800_000, 694_200_000, PanoScan.tv)
    const val RATE = 2_000_000
    var band: PanoBand? = null; private set
    var scan: PanoScan? = null; private set
    /** Complete passes, parts measured since the start and length of the last pass in seconds. */
    var passes = 0; private set
    var parts = 0L; private set
    var seconds = 0L; private set
    var found: List<WideFound> = emptyList(); private set
    var wide: List<WideSignal> = emptyList(); private set
    private var watch: DabWatch? = null
    /** When each block was last examined, so that a pass is not delayed by the same ones every time. */
    private val asked = HashMap<String, Long>()
    private fun prefs(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
    fun history(c: Context) = watch ?: DabWatch(prefs(c).getString("dabWatch", "").orEmpty()).also { watch = it }
    fun forget(c: Context) { watch = DabWatch(); prefs(c).edit().remove("dabWatch").apply() }
    fun refusal() = missing(RATE, "Pentru scanarea panoramică alege cel puțin 2,4 MHz la Receptor → Reglaje fine.")

    fun start(app: Context, b: PanoBand, careful: Boolean) {
        if (refusal() != null) return; val c = app.applicationContext; begin("Scanez ${b.name}…"); val mark = token; val base = before!!; val s = PanoScan(b.low, b.high)
        band = b; scan = s; passes = 0; parts = 0; seconds = 0; found = emptyList(); wide = emptyList(); asked.clear()
        // One DAB block fits in one picture of a small receiver; its own centre gives the best measurement.
        val centers = if (b === DAB && base.rate in 2_350_000..4_000_000) PanoScan.dab.map { it.center } else PanoScan.plan(b.low, b.high, base.rate)
        // A gain that follows the signal would make steps in the picture, so it stays fixed during the scan.
        val hack = SdrPlayback.hackGain; val fixed = base.copy(mode = RxMode.SPECTRUM, adsb = false, ook = false, ais = false, aprs = false, dtmf = false, rds = false, live = LiveMode.OFF,
            gain = base.gain ?: if (base.source == "hack") null else 297, rtlSmart = false, lna = if (base.hackAuto) hack?.first ?: 32 else base.lna, vga = if (base.hackAuto) hack?.second ?: 30 else base.vga, hackAuto = false)
        val want = if (careful) 10 else 2; val settle = if (base.source.startsWith("rtl-native") || base.source == "hack") 120L else 300L; var began = now()
        fun step(n: Int) {
            if (n == centers.size) {
                if (s.missed == centers.size) { end("Nu a venit nicio imagine de la receptor."); return }
                passes++; seconds = (now() - began) / 1000; began = now(); found = s.channels(b.channels); wide = if (b.channels.isEmpty()) s.wide() else emptyList()
                fun again() { s.pass(careful); began = now(); step(0) }
                if (b !== DAB) { again(); return }
                val h = history(c); val fresh = h.pass(found, System.currentTimeMillis()); prefs(c).edit().putString("dabWatch", h.format()).apply()
                val check = found.map { it.channel }.filter { x -> asked[x.name].let { it == null || now() - it > 600_000 } }
                fun name(k: Int) {
                    if (k == check.size) { fresh.forEach { tell(c, it) }; again(); return }
                    if (!mine()) return; val ch = check[k]; asked[ch.name] = now(); status = "Citesc numele multiplexului pe blocul ${ch.name}…"
                    identify(fixed, ch, mark, 12_000) { x -> x?.ensemble?.let { keep(c, ch, it) }; name(k + 1) }
                }
                name(0); return
            }
            if (parts > 0 && !mine()) return
            status = "Scanez ${b.name}: partea ${n + 1} din ${centers.size}" + if (passes > 0) ", trecerea ${passes + 1}" else ""; val at = centers[n]
            if (!go(fixed.copy(hz = at, center = at))) return
            pictures(at, want, if (parts == 0L) 400 else settle, 4_000, mark) { l -> if (l.isEmpty()) s.missed++ else s.add(l, at, base.rate); parts++; step(n + 1) }
        }
        step(0)
    }
    private fun tell(c: Context, f: WideFound) { val at = PanoScan.mhz(f.channel.center); AppLog.note("DAB", "semnal nou în blocul ${f.channel.name}, ${f.db.toInt()} dB")
        val known = DabSearch.saved(c).firstOrNull { it.block == f.channel.name && System.currentTimeMillis() - it.last < 900_000 }?.ensemble
        AlertCenter.post(c, AlertKind.DAB, "dab", f.channel.name.hashCode() and 0xffff, if (known != null) "Multiplex DAB pe ${f.channel.name}: ${known.name.ifEmpty { known.code }}" else "Posibil multiplex DAB pe ${f.channel.name}",
            if (known != null) "$at MHz • ${DabBook.count(known.services.size)}" else "$at MHz, cu ${f.db.toInt()} dB peste marginea canalului. Recunoscut după formă, nedecodat.") }
}
