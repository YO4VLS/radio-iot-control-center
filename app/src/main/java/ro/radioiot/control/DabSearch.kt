package ro.radioiot.control

import android.content.Context

/** A task that can stop on a DAB block and read which multiplex it is. */
abstract class DabRun(stopped: String) : BandRun(stopped) {
    /** Waits on [ch] for the names of the multiplex; gives up quickly when there is no DAB frame. */
    protected fun identify(c: SdrConfig, ch: WideChannel, mark: Int, patience: Long, done: (DabState?) -> Unit) {
        DabBook.clear()
        if (!go(c.copy(hz = ch.center, center = ch.center, mode = RxMode.SPECTRUM, dab = true, adsb = false, ook = false, ais = false, aprs = false, dtmf = false, rds = false, live = LiveMode.OFF))) return
        val start = now(); var news = start; var seen: DabEnsemble? = null
        fun look() {
            if (!mine()) return; val s = DabBook.at(ch.center); val e = s?.ensemble; val t = now(); if (e != seen) { seen = e; news = t }
            val none = s == null && t - start > 4_000 || s != null && s.frames == 0 && (s.tries >= 5 || t - start > 4_000)
            if (none || t - start > patience || e != null && e.complete && t - news > 2_500) done(s) else later(200, mark, ::look)
        }
        later(200, mark, ::look)
    }
    protected fun keep(c: Context, ch: WideChannel, e: DabEnsemble) { val p = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE)
        p.edit().putString("dabBook", DabBook.add(p.getString("dabBook", "").orEmpty(), ch.name, e, System.currentTimeMillis())).apply() }
}

/** Goes through DAB blocks one by one and keeps the names of the multiplexes. */
object DabSearch : DabRun("Căutare DAB oprită.") {
    fun saved(c: Context) = DabBook.parse(c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE).getString("dabBook", "").orEmpty())
    fun forget(c: Context) = c.getSharedPreferences("radio_iot", Context.MODE_PRIVATE).edit().remove("dabBook").apply()
    fun refusal() = missing(PanoSearch.RATE, "Pentru DAB alege cel puțin 2,4 MHz la Receptor → Reglaje fine.")
    /** The block being read, or null. */
    var at: WideChannel? = null; private set
    override fun ended() { at = null }

    fun start(app: Context, blocks: List<WideChannel>) {
        if (refusal() != null || blocks.isEmpty()) return; val c = app.applicationContext; val one = blocks.size == 1; begin(if (one) "Ascult blocul ${blocks[0].name}…" else "Caut multiplexuri DAB…"); val mark = token; val base = before!!; var found = 0; var weak = 0
        fun step(n: Int) {
            if (n == blocks.size) { end(if (found > 0) (if (one) "Multiplex identificat: blocul ${blocks[0].name}." else "Multiplexuri identificate: $found.") else if (weak > 0) "Am găsit semnal DAB, dar prea slab ca să citesc numele." else if (one) "Niciun semnal DAB pe blocul ${blocks[0].name}." else "Niciun multiplex DAB în cele ${blocks.size} de blocuri."); return }
            if (n > 0 && !mine()) return; val ch = blocks[n]; at = ch; status = if (one) "Ascult blocul ${ch.name}…" else "Caut DAB: blocul ${ch.name}, ${n + 1} din ${blocks.size}" + if (found > 0) ", găsite $found" else ""
            identify(base, ch, mark, if (one) 25_000 else 12_000) { s -> val e = s?.ensemble
                if (e != null) { found++; keep(c, ch, e); AppLog.note("DAB", "bloc ${ch.name}: multiplex ${e.code}, ${DabBook.count(e.services.size)}, calitate ${s.quality}%, semnal/zgomot ${s.snr.toInt()} dB, abatere ${s.offset} Hz") }
                else if (s != null && s.frames > 2) { weak++; AppLog.note("DAB", "bloc ${ch.name}: cadru DAB găsit, fără date corecte, semnal/zgomot ${s.snr.toInt()} dB") }
                step(n + 1) }
        }
        step(0)
    }
}
