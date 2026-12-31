package ro.radioiot.control

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.*

/** Dedicated bounded PCM writer: USB/DSP never silently discards a partial AudioTrack write. */
class SdrAudio(val channels:Int=1) : AutoCloseable {
    private val hz=48000
    private val layout=if(channels==2)AudioFormat.CHANNEL_OUT_STEREO else AudioFormat.CHANNEL_OUT_MONO
    private val buffer=AudioTrack.getMinBufferSize(hz,layout,AudioFormat.ENCODING_PCM_16BIT)
    private val baseFrames = maxOf(buffer * 3 / channels, 19200) / 2
    private val policy = PcmBufferPolicy(baseFrames)
    private fun buildTrack(frames: Int) = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(hz).setChannelMask(layout).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(frames * 2 * channels).setTransferMode(AudioTrack.MODE_STREAM).build()
    // Some devices cannot allocate the extra headroom. Fall back to the original request.
    private val track = try {
        buildTrack(baseFrames + PcmBufferPolicy.EXTRA_FRAMES).let {
            if (it.state == AudioTrack.STATE_INITIALIZED) it
            else { it.release(); buildTrack(baseFrames) }
        }
    } catch (_: UnsupportedOperationException) { buildTrack(baseFrames) }
    private var requestedFrames = 0
    @Volatile private var actualFrames = 0
    @Volatile private var pendingMs: Long? = null
    @Volatile private var resizeFailed = false
    private fun resize(target: Int) {
        if (requestedFrames == target) return
        requestedFrames = target
        val accepted = runCatching { track.setBufferSizeInFrames(target) }.getOrDefault(-1)
        resizeFailed = accepted <= 0
        actualFrames = if (accepted > 0) accepted else runCatching { track.bufferSizeInFrames }.getOrDefault(0)
    }

    private val pipe = PcmPipe(channels)
    @Volatile private var closed=false
    @Volatile private var failure:String?=null
    @Volatile var writtenFrames=0L;private set
    val droppedFrames get() = pipe.dropped
    /** Null when Android does not tell. */
    val underruns get() = runCatching { track.underrunCount }.getOrNull()
    val maxGapMs get() = pipe.maxGapMs
    @Volatile var levelDbfs=-120f;private set
    private val thread:Thread
    init {
        if(track.state!=AudioTrack.STATE_INITIALIZED){track.release();error("AudioTrack neinițializat")}
        resize(baseFrames)
        thread=Thread({
            try {
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
                // Prime the sink before playback; avoid initial underrun.
                var started=false
                var primed=0
                var nextSample = 0L
                while(!closed){
                    val b=pipe.take(150)?:continue
                    var at=0
                    while(at<b.size&&!closed){
                        val mode=if(started)AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING
                        val before=System.nanoTime()
                        val n=track.write(b.samples,at,b.size-at,mode)
                        pipe.wrote(System.nanoTime()-before)
                        check(n>=0){"AudioTrack write: $n"}
                        if(n==0){if(!started){track.play();started=true}else Thread.sleep(2);continue}
                        at+=n;writtenFrames+=n/channels;if(!started)primed+=n/channels
                    }
                    pipe.recycle(b)
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (!closed && started && now >= nextSample) {
                        nextSample = now + 1000
                        val count = runCatching { track.underrunCount }.getOrDefault(-1)
                        resize(policy.sample(now, count))
                        pendingMs = runCatching {
                            PcmBufferPolicy.pendingMs(writtenFrames, track.playbackHeadPosition, track.bufferCapacityInFrames)
                        }.getOrNull()
                    }
                    if(!started&&!closed&&primed>=5760){track.play();started=true}
                }
            }catch(e:Exception){if(!closed)failure=e.message?:"Redare audio eșuată"}
        },"RadioIoT-PCM").apply{isDaemon=true;start()}
    }
    /** For two channels [samples] is the half sum and [side] the half difference. */
    fun write(samples:ShortArray, volume:Float = 1f, side:ShortArray?=null){
        failure?.let{error(it)};if(closed||samples.isEmpty())return
        val energy=pipe.push(samples,side,volume)
        levelDbfs=(10*log10((energy/samples.size).coerceAtLeast(1e-12))).toFloat()
    }
    fun diagnostics()=(if(channels==2)"stereo • " else "")+"PCM ${"%.0f".format(levelDbfs)} dBFS • ${writtenFrames/48} ms trimise • pierderi $droppedFrames • underrun ${runCatching{track.underrunCount}.getOrNull()?:"indisponibil"}" +
        " • AudioTrack limită ${actualFrames.takeIf { it > 0 }?.let { "${it/48} ms" } ?: "indisponibilă"}" +
        (if (resizeFailed) " (reglaj indisponibil)" else "") +
        " • rest estimat ${pendingMs?.let { "$it ms" } ?: "indisponibil"}" +
        " • coadă ${pipe.depth}/12 (max ${pipe.maxDepth}) • maxime ms: interval PCM ${pipe.maxGapMs}, așteptare ${pipe.maxWaitMs}, scriere ${pipe.maxWriteMs}"
    fun finish(timeoutMillis:Long=2500){val deadline=System.currentTimeMillis()+timeoutMillis
        pipe.finish()
        while(pipe.depth>0&&!closed&&System.currentTimeMillis()<deadline)Thread.sleep(20)
    }
    override fun close(){if(closed)return;closed=true;runCatching{track.pause()};thread.interrupt();runCatching{thread.join(500)};runCatching{track.flush()};runCatching{track.release()}}
}
