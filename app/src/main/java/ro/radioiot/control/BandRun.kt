package ro.radioiot.control

import android.os.Handler
import android.os.Looper

/** A task that moves the running receiver through a band. It does not depend on a page and always gives the receiver and the sound back. */
abstract class BandRun(private val stopped: String) {
    companion object { /** The task that has the receiver now. */ @Volatile var current: BandRun? = null; private set
        val says: String? get() = current?.status }
    private val main by lazy { Handler(Looper.getMainLooper()) }
    /** Null when nothing runs. */
    @Volatile var status: String? = null; protected set
    /** Why the last run stopped, or what it found. */
    @Volatile var result = ""; protected set
    protected var token = 0; private set
    protected var before: SdrConfig? = null; private set
    private var last: SdrConfig? = null; private var heard = false
    protected fun now() = android.os.SystemClock.elapsedRealtime()

    /** What is missing before the receiver can be moved, or null. */
    protected fun missing(rate: Int, words: String): String? { val s = SdrPlayback.snapshot; val c = s.config
        return if (current != null) "Căutarea este deja pornită." else if (!s.active || c == null) "Pornește întâi recepția." else if (c.source == "rtl") "Driverul extern nu poate muta banda în timpul recepției. Folosește receptorul prin USB sau rețeaua."
        else if (c.rate < rate) words else if (SdrPlayback.capture?.stopped == false) "Oprește întâi înregistrarea." else null }
    protected fun begin(text: String) { val c = SdrPlayback.snapshot.config!!; before = c.copy(hz = SdrPlayback.tuned); last = null; heard = SdrPlayback.playing; token++; result = ""; status = text; current = this; SdrPlayback.searching = true }
    protected open fun ended() {}
    protected fun end(text: String, back: Boolean = true) {
        val c = before; before = null; last = null; token++; status = null; result = text; current = null; SdrPlayback.searching = false
        if (back && c != null && SdrPlayback.snapshot.active) { SdrPlayback.change(c); if (SdrPlayback.playing && !heard) SdrPlayback.toggle() }
        ended()
    }
    fun stop() { if (status != null) end(stopped) }
    /** False when the receiver stopped or somebody else tuned it; the task then ends and leaves it as it is. */
    protected fun mine(): Boolean { val s = SdrPlayback.snapshot; val l = last
        if (!s.active) { end("Receptorul s-a oprit.", false); return false }
        if (l != null && (SdrPlayback.tuned != l.hz || s.config != l)) { end("$stopped Ai schimbat frecvența sau reglajele.", false); return false }
        return true }
    protected fun go(c: SdrConfig): Boolean { if (SdrPlayback.change(c)) { last = c; return true }; end("Receptorul nu a primit frecvența nouă."); return false }
    protected fun later(ms: Long, mark: Int, f: () -> Unit) { main.postDelayed({ if (mark == token) f() }, ms) }
    /** Collects [want] pictures of the band around [at]; fewer when the receiver is slow. */
    protected fun pictures(at: Long, want: Int, settle: Long, patience: Long, mark: Int, done: (List<FloatArray>) -> Unit) {
        val frames = ArrayList<FloatArray>(); val start = now()
        fun look() {
            if (!mine()) return; val s = SdrPlayback.snapshot; val f = s.frame
            if (f != null && s.frameCenter == at && now() - start > settle && frames.none { it === f }) frames += f
            if (frames.size >= want || now() - start > patience) done(frames) else later(30, mark, ::look)
        }
        later(30, mark, ::look)
    }
}
