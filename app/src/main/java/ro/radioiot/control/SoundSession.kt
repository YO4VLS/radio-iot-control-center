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
    var now: Sound? = null; private set
    var stage = Stage.OFF; private set
    val active get() = stage == Stage.WAIT || stage == Stage.PLAY || stage == Stage.PAUSE
    private val watchers = LinkedHashMap<Any, () -> Unit>(); private var player: MediaPlayer? = null; private var focus: AudioFocusRequest? = null; private var manager: AudioManager? = null
    /** The page that shows it; taken out when the page closes. */
    fun watch(owner: Any, f: () -> Unit) { watchers[owner] = f }
    fun leave(owner: Any) { watchers.remove(owner) }
    fun plays(source: String) = active && now?.source == source
    private fun turn(s: Stage) { stage = s; watchers.values.toList().forEach { it() } }

    fun play(c: Context, s: Sound) { val app = c.applicationContext; release(); now = s
        if (s.stream) LinkBook.put(this, Link("sound", "Audio • ${s.title}", s.page, { stage.text }, { active }, { stop() }, { play(app, s) })) else LinkBook.drop(this)
        val m = MediaPlayer(); player = m; manager = app.getSystemService(AudioManager::class.java)
        try { m.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()); m.setDataSource(s.source)
            m.setOnPreparedListener { if (player === m) start() }; m.setOnCompletionListener { if (player === m) stop() }
            m.setOnErrorListener { _, what, extra -> if (player === m) { AppLog.note("AUDIO", "redare oprită: cod $what/$extra"); release(); turn(Stage.FAILED) }; true }
            turn(Stage.WAIT); m.prepareAsync()
        } catch (e: Exception) { AppLog.note("AUDIO", "redare imposibilă: ${e.javaClass.simpleName}"); release(); turn(Stage.FAILED) } }
    private fun start() { val m = player ?: return; val a = manager ?: return
        val f = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change -> if (change < 0) pause() }, android.os.Handler(android.os.Looper.getMainLooper())).build().also { focus = it }
        if (a.requestAudioFocus(f) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { AppLog.note("AUDIO", "Android nu a acordat focusul audio"); turn(Stage.PAUSE); return }
        m.start(); turn(Stage.PLAY) }
    fun pause() { if (stage == Stage.PLAY) { runCatching { player?.pause() }; turn(Stage.PAUSE) } }
    fun toggle() { if (stage == Stage.PLAY) pause() else if (stage == Stage.PAUSE) start() }
    fun stop() { release(); turn(Stage.OFF) }
    private fun release() { val m = player; player = null; runCatching { m?.release() }; focus?.let { manager?.abandonAudioFocusRequest(it) }; focus = null; stage = Stage.OFF }
}
