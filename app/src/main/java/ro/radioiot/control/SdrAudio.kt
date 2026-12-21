package ro.radioiot.control

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Dedicated bounded PCM writer: USB/DSP never silently discards a partial AudioTrack write. */
class SdrAudio : AutoCloseable {
    private val hz=48000
    private val buffer=AudioTrack.getMinBufferSize(hz,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
    private val track=AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(buffer*3,19200)).setTransferMode(AudioTrack.MODE_STREAM).build()
    private val queue=ArrayBlockingQueue<ShortArray>(12)
    private var pending=ShortArray(960);private var filled=0
    @Volatile private var closed=false
    @Volatile private var failure:String?=null
    @Volatile var writtenFrames=0L;private set
    @Volatile var droppedFrames=0L;private set
    @Volatile var levelDbfs=-120f;private set
    private val thread:Thread
    init {
        if(track.state!=AudioTrack.STATE_INITIALIZED){track.release();error("AudioTrack neinițializat")}
        thread=Thread({
            try {
                // Prime the sink before playback; avoid initial underrun.
                var started=false
                var primed=0
                while(!closed){
                    val b=queue.poll(150,TimeUnit.MILLISECONDS)?:continue
                    var at=0
                    while(at<b.size&&!closed){
                        val mode=if(started)AudioTrack.WRITE_BLOCKING else AudioTrack.WRITE_NON_BLOCKING
                        val n=track.write(b,at,b.size-at,mode)
                        check(n>=0){"AudioTrack write: $n"}
                        if(n==0){if(!started){track.play();started=true}else Thread.sleep(2);continue}
                        at+=n;writtenFrames+=n;primed+=n
                    }
                    if(!started&&!closed&&primed>=5760){track.play();started=true}
                }
            }catch(e:Exception){if(!closed)failure=e.message?:"Redare audio eșuată"}
        },"RadioIoT-PCM").apply{isDaemon=true;start()}
    }
    fun write(samples:ShortArray){
        failure?.let{error(it)};if(closed||samples.isEmpty())return
        var energy=0.0;for(v in samples){val x=v/32768.0;energy+=x*x};levelDbfs=(10*log10((energy/samples.size).coerceAtLeast(1e-12))).toFloat()
        var at=0
        while(at<samples.size){val n=minOf(pending.size-filled,samples.size-at);System.arraycopy(samples,at,pending,filled,n);filled+=n;at+=n
            if(filled==pending.size){val b=pending;pending=ShortArray(960);filled=0
                if(!queue.offer(b)){droppedFrames+=queue.poll()?.size?:0;if(!queue.offer(b))droppedFrames+=b.size}
            }
        }
    }
    fun diagnostics()="PCM ${"%.0f".format(levelDbfs)} dBFS • ${writtenFrames/48} ms trimise • pierderi $droppedFrames • underrun ${runCatching{track.underrunCount}.getOrDefault(-1)}"
    fun finish(timeoutMillis:Long=2500){val deadline=System.currentTimeMillis()+timeoutMillis
        if(filled>0){val tail=pending.copyOf(filled);filled=0;if(!queue.offer(tail,200,TimeUnit.MILLISECONDS))droppedFrames+=tail.size}
        while(queue.isNotEmpty()&&!closed&&System.currentTimeMillis()<deadline)Thread.sleep(20)
    }
    override fun close(){if(closed)return;closed=true;runCatching{track.pause()};thread.interrupt();runCatching{thread.join(500)};runCatching{track.flush()};runCatching{track.release()};queue.clear()}
}
