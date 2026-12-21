package ro.radioiot.control
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

enum class LiveMode(val label:String,val required:RxMode?){
    OFF("Oprit",null), FT8("FT8 • USB • slot UTC",RxMode.USB),FT4("FT4 • USB • slot UTC",RxMode.USB),
    ACARS("ACARS • AM",RxMode.AM),DMR("DMR • discriminator (metadate)",RxMode.NFM_DATA)
}
/** Assembles bounded PCM windows without blocking the IQ thread. UTC is estimated
 * from the first source-block timestamp and sample count, not hardware timestamps. */
class PcmWindows(private val size:Int,private val overlap:Int,private val utcPeriodMs:Long=0,private val emit:(ShortArray,Long)->Unit){
    private var data=ShortArray(size);private var filled=0;private var skip=-1
    private var start=0L
    init{require(size>0&&overlap in 0 until size&&utcPeriodMs>=0)}
    fun feed(pcm:ShortArray,endMs:Long){
        if(pcm.isEmpty())return
        if(skip<0){
            val first=endMs-pcm.size*1000L/48000
            val target=if(utcPeriodMs>0)first+(utcPeriodMs-Math.floorMod(first,utcPeriodMs))%utcPeriodMs else first
            start=target;skip=((target-first)*48).toInt()
        }
        var at=min(skip,pcm.size);skip-=at
        while(at<pcm.size){
            val n=min(size-filled,pcm.size-at)
            pcm.copyInto(data,filled,at,at+n);filled+=n;at+=n
            if(filled==size){
                val done=data;data=ShortArray(size)
                if(overlap>0)done.copyInto(data,0,size-overlap,size)
                filled=overlap;emit(done,start);start+=(size-overlap)*1000L/48000
            }
        }
    }
}
class LiveRadioDecoder(private val mode:LiveMode):AutoCloseable{
    private data class Job(val pcm:ShortArray,val time:Long,val epoch:Long)
    private val queue=ArrayBlockingQueue<Job>(1)
    private val output=ArrayBlockingQueue<String>(32)
    private val generation=AtomicLong()
    private val drops=AtomicLong()
    @Volatile private var closed=false
    private fun windows():PcmWindows{
        val span=when(mode){LiveMode.FT8->720000;LiveMode.FT4->360000;LiveMode.ACARS->480000;else->48000}
        val overlap=when(mode){LiveMode.ACARS->48000;LiveMode.DMR->4800;else->0}
        val slot=when(mode){LiveMode.FT8->15000L;LiveMode.FT4->7500L;else->0L}
        return PcmWindows(span,overlap,slot){pcm,time->
            val job=Job(pcm,time,generation.get())
            if(!queue.offer(job)){queue.poll();drops.incrementAndGet();queue.offer(job)}
        }
    }
    private var assembler=windows()
    private val thread=Thread({
        var lastEpoch=-1L;var recent=linkedMapOf<String,Long>()
        while(!closed){
            val job=try{queue.take()}catch(_:InterruptedException){break}
            if(job.epoch!=lastEpoch){recent.clear();lastEpoch=job.epoch}
            try{
                val result=when(mode){
                    LiveMode.FT8,LiveMode.FT4->NativeFt8.decode(job.pcm,mode==LiveMode.FT4,0.0){_,_->}.takeUnless{it.startsWith("Niciun mesaj")}.orEmpty()
                    LiveMode.ACARS->NativeAcars.decode(job.pcm).takeUnless{it.startsWith("Niciun cadru")}.orEmpty()
                    LiveMode.DMR->DmrSlotDecoder.scan(job.pcm).joinToString("\n"){b->
                        "CC ${b.color} • ${b.label} • Golay ${b.errors}"+(b.call?.let{" • ID ${it.sourceId} → ${if(it.group)"TG" else "ID"} ${it.destinationId}"}?:"")
                    }
                    else->""
                }
                if(job.epoch!=generation.get()||closed)continue
                val lines=result.lineSequence().filter{it.isNotBlank()}.distinct().filter{line->
                    if(mode==LiveMode.DMR||mode==LiveMode.ACARS){
                        val old=recent.put(line,job.time);while(recent.size>300)recent.remove(recent.keys.first())
                        old==null||job.time-old>8000
                    }else true
                }.joinToString("\n")
                if(lines.isNotBlank())publish("${mode.name} • ${java.time.Instant.ofEpochMilli(job.time)} (estimat)\n$lines")
            }catch(e:Exception){if(!closed)publish("${mode.name}: ${e.message}")}
        }
    },"RadioIoT-live-decode").apply{isDaemon=true;start()}
    private fun publish(s:String){if(!output.offer(s.take(8000))){output.poll();output.offer(s.take(8000))}}
    fun feed(pcm:ShortArray,endMs:Long){if(!closed)assembler.feed(pcm,endMs)}
    fun reset(){generation.incrementAndGet();queue.clear();output.clear();assembler=windows()}
    fun drain(emit:(String)->Unit){while(true)emit(output.poll()?:break)}
    fun status()="${mode.name} live • ferestre pierdute ${drops.get()}"
    override fun close(){closed=true;generation.incrementAndGet();queue.clear();thread.interrupt()}
}
