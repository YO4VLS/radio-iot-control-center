package ro.radioiot.control

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer

/** One recording or one audio stream, heard also after its page closes. Android's audio focus keeps it from playing over the SDR receiver. */
object SoundSession {
    /** [source] is the path of a recording or the address of a stream; [page] is where it was started. */
    class Sound(val source: String, val title: String, val page: String, val stream: Boolean)
    enum class Stage(val text: String) { OFF("Oprit"), WAIT("Se conectează…"), PLAY("Se aude"), PAUSE("Pauză"), FAILED("Nu se poate reda") }
    /** Source of the sound of a station on the USB cable. */
    const val CABLE = "cable"
    var now: Sound? = null; private set
    /** Why the last sound could not be played, when known. */
    var why = ""; private set
    private var cable: CableSound? = null; private var app: Context? = null; private val main by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    var stage = Stage.OFF; private set
    val active get() = stage == Stage.WAIT || stage == Stage.PLAY || stage == Stage.PAUSE
    private val watchers = LinkedHashMap<Any, () -> Unit>(); private var player: MediaPlayer? = null; private var focus: AudioFocusRequest? = null; private var manager: AudioManager? = null
    /** The page that shows it; taken out when the page closes. */
    fun watch(owner: Any, f: () -> Unit) { watchers[owner] = f }
    fun leave(owner: Any) { watchers.remove(owner) }
    fun plays(source: String) = active && now?.source == source
    private fun turn(s: Stage) { stage = s; watchers.values.toList().forEach { it() } }

    fun play(c: Context, s: Sound) { val app = c.applicationContext; release(); now = s; why = ""; this.app = app
        if (s.stream) LinkBook.put(this, Link("sound", "Audio • ${s.title}", s.page, { stage.text }, { active }, { stop() }, { play(app, s) })) else LinkBook.drop(this)
        manager = app.getSystemService(AudioManager::class.java); if (s.source == CABLE) { turn(Stage.WAIT); start(); return }
        val m = MediaPlayer(); player = m
        try { m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()); m.setDataSource(s.source)
            m.setOnPreparedListener { if (player === m) start() }; m.setOnCompletionListener { if (player === m) stop() }
            m.setOnErrorListener { _, what, extra -> if (player === m) { AppLog.note("AUDIO", "redare oprită: cod $what/$extra"); release(); turn(Stage.FAILED) }; true }
            turn(Stage.WAIT); m.prepareAsync()
        } catch (e: Exception) { AppLog.note("AUDIO", "redare imposibilă: ${e.javaClass.simpleName}"); release(); turn(Stage.FAILED) } }
    private fun start() { val wired = now?.source == CABLE; val m = player; if (m == null && !wired) return; val a = manager ?: return
        val f = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener({ change -> moved(change) }, android.os.Handler(android.os.Looper.getMainLooper())).build().also { focus = it }
        if (a.requestAudioFocus(f) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { AppLog.note("AUDIO", "Android nu a acordat focusul audio"); turn(Stage.PAUSE); return }
        if (wired) { val x = app ?: return; cable?.close(); lateinit var me: CableSound; fun later(f: () -> Unit) = main.post { if (cable === me) f() }
            turn(Stage.WAIT); me = CableSound(x, { later { turn(Stage.PLAY) } }) { e -> later { AppLog.note("AUDIO", "sunetul stației: $e"); release(); why = e; turn(Stage.FAILED) } }; cable = me; return }
        m?.start(); turn(Stage.PLAY) }
    /** Paused only until Android gives the sound back. */
    private var waiting = false
    private fun moved(change: Int) { when (SoundFocus.of(change, stage == Stage.PLAY, waiting)) { SoundFocus.WAIT -> { pause(); waiting = true }; SoundFocus.RESUME -> { waiting = false; if (stage == Stage.PAUSE) start() }; SoundFocus.STOP -> pause(); SoundFocus.NOTHING -> {} } }
    fun pause() { waiting = false; if (stage == Stage.PLAY) { runCatching { player?.pause() }; cable?.close(); cable = null; turn(Stage.PAUSE) } }
    fun toggle() { if (stage == Stage.PLAY) pause() else if (stage == Stage.PAUSE) { waiting = false; start() } }
    fun stop() { release(); turn(Stage.OFF) }
    private fun release() { waiting = false; cable?.close(); cable = null; val m = player; player = null; runCatching { m?.release() }; focus?.let { manager?.abandonAudioFocusRequest(it) }; focus = null; stage = Stage.OFF }
}
