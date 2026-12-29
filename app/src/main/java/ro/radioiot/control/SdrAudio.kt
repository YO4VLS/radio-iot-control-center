package ro.radioiot.control

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.*

/** Dedicated bounded PCM writer: USB/DSP never silently discards a partial AudioTrack write. */
class SdrAudio : AutoCloseable {
    private val hz=48000
    private val buffer=AudioTrack.getMinBufferSize(hz,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
    private val track=AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(buffer*3,19200)).setTransferMode(AudioTrack.MODE_STREAM).build()
    private val pipe = PcmPipe()
    @Volatile private var closed=false
    @Volatile private var failure:String?=null
    @Volatile var writtenFrames=0L;private set
    val droppedFrames get() = pipe.dropped
    @Volatile var levelDbfs=-120f;private set
    private val thread:Thread
    init {
        if(track.state!=AudioTrack.STATE_INITIALIZED){track.release();error("AudioTrack neinițializat")}
        thread=Thread({
            try {
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) }
                // Prime the sink before playback; avoid initial underrun.
                var started=false
                var primed=0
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
                        at+=n;writtenFrames+=n;primed+=n
                    }
                    pipe.recycle(b)
                    if(!started&&!closed&&primed>=5760){track.play();started=true}
                }
            }catch(e:Exception){if(!closed)failure=e.message?:"Redare audio eșuată"}
        },"RadioIoT-PCM").apply{isDaemon=true;start()}
    }
    fun write(samples:ShortArray, volume:Float = 1f){
        failure?.let{error(it)};if(closed||samples.isEmpty())return
        val energy=pipe.push(samples,volume)
        levelDbfs=(10*log10((energy/samples.size).coerceAtLeast(1e-12))).toFloat()
    }
    fun diagnostics()="PCM ${"%.0f".format(levelDbfs)} dBFS • ${writtenFrames/48} ms trimise • pierderi $droppedFrames • underrun ${runCatching{track.underrunCount}.getOrNull()?:"indisponibil"}" +
        " • coadă ${pipe.depth}/12 (max ${pipe.maxDepth}) • maxime ms: interval PCM ${pipe.maxGapMs}, așteptare ${pipe.maxWaitMs}, scriere ${pipe.maxWriteMs}"
    fun finish(timeoutMillis:Long=2500){val deadline=System.currentTimeMillis()+timeoutMillis
        pipe.finish()
        while(pipe.depth>0&&!closed&&System.currentTimeMillis()<deadline)Thread.sleep(20)
    }
    override fun close(){if(closed)return;closed=true;runCatching{track.pause()};thread.interrupt();runCatching{thread.join(500)};runCatching{track.flush()};runCatching{track.release()}}
}
