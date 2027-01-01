package ro.radioiot.control
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

enum class LiveMode(val label:String,val required:RxMode?){
    OFF("Oprit",null), FT8("FT8 • USB • slot UTC",RxMode.USB),FT4("FT4 • USB • slot UTC",RxMode.USB),
    ACARS("ACARS • AM",RxMode.AM),DMR("DMR • discriminator (metadate)",RxMode.NFM_DATA),C4FM("C4FM / System Fusion • discriminator (metadate)",RxMode.NFM_DATA),
    P25("P25 faza 1 • discriminator (rețea și tip)",RxMode.NFM_DATA),
    WSPR("WSPR • USB • interval de 2 minute",RxMode.USB),
    CW("Telegrafie (CW) • ton și viteză automate",RxMode.USB),RS41("Radiosonde • RS41, M10, M20, DFM",RxMode.NFM_DATA),
    NAVTEX("NAVTEX • buletine pentru navigație",RxMode.USB),WEFAX("WEFAX • hărți meteo",RxMode.USB);
    /** Continuous modes are read as a stream instead of separate slots. */
    val stream get()=this==CW||this==RS41||this==NAVTEX||this==WEFAX
    /** The tuned frequency is the middle of these signals; the receiver sits this much lower, so that they are heard as a tone. */
    val tone get()=when(this){CW->CW_TONE;NAVTEX->1000.0;WEFAX->1900.0;else->0.0}
    companion object{
        /** In CW the tuned frequency is the carrier; the receiver sits this much lower, so that it is heard as a tone. */
        const val CW_TONE=700.0
    }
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
class LiveRadioDecoder(private val mode:LiveMode,private val locator:String=""):AutoCloseable{
    private class Job(val pcm:ShortArray,val time:Long,val epoch:Long,val re:FloatArray?=null,val im:FloatArray?=null)
    /** Dial frequency, used to print the radio frequency of WSPR stations. */
    @Volatile var dial=0L
    private val queue=ArrayBlockingQueue<Job>(if(mode.stream)8 else 1)
    private val output=ArrayBlockingQueue<String>(32)
    private val generation=AtomicLong()
    private val drops=AtomicLong()
    @Volatile private var closed=false
    private fun windows():PcmWindows{
        val span=when(mode){LiveMode.FT8->720000;LiveMode.FT4->360000;LiveMode.ACARS->480000;LiveMode.CW,LiveMode.RS41,LiveMode.NAVTEX,LiveMode.WEFAX->24000;else->48000}
        val overlap=when(mode){LiveMode.ACARS->48000;LiveMode.DMR->14400 /* a whole voice superframe with its CACH, 260 ms */;LiveMode.C4FM->6000 /* a whole frame of 100 ms */;LiveMode.P25->1200;else->0}
        val slot=when(mode){LiveMode.FT8->15000L;LiveMode.FT4->7500L;else->0L}
        return PcmWindows(span,overlap,slot){pcm,time->
            submit(Job(pcm,time,generation.get()))
        }
    }
    private fun submit(job:Job){if(!queue.offer(job)){queue.poll();drops.incrementAndGet();queue.offer(job)}}
    private fun slots()=if(mode==LiveMode.WSPR)WsprWindows{re,im,time->submit(Job(ShortArray(0),time,generation.get(),re,im))}else null
    private var wspr=slots()
    private var assembler=windows()
    private var cw:CwDecoder?=null;private var sonde:SondeDecoder?=null;private val sondes=ArrayList<SondeFrame>()
    private var sitor:SitorB?=null;private var fax:FaxWatch?=null;private val sent=ArrayList<String>()
    private val bulletin=NavReader({System.currentTimeMillis()}){NavStore.add(it);sent+=listOf(it.code,NavGuide.station(it.station,it.hz).orEmpty(),NavGuide.kind(it.kind)).filter{x->x.isNotEmpty()}.joinToString(" • ")}
    /** What was received until now is kept when the receiver moves or stops. */
    private fun endStreams(){bulletin.end();sitor=null;fax?.let{it.finish();if(FaxStore.watch===it)FaxStore.watch=null};fax=null;NavStore.text="";NavStore.heard=false}
    private val aliases=DmrAliases();private val fusion=YsfCalls()
    @Volatile private var detail=""
    private fun stream(job:Job):String{
        if(mode==LiveMode.CW){
            val d=cw?:CwDecoder{DigiStore.cw(it)}.also{cw=it};d.feed(job.pcm);detail=d.status()+DigiStore.cwText().takeLast(70).let{if(it.isBlank())"" else "\n…$it"};return ""
        }
        if(mode==LiveMode.NAVTEX){
            val d=sitor?:SitorB(lost={bulletin.end()}){bulletin.put(it)}.also{sitor=it;bulletin.hz=dial};d.feed(job.pcm);NavStore.text=bulletin.now;NavStore.heard=d.locked
            detail=if(d.locked)"primesc • …${bulletin.now.takeLast(40).replace('\n',' ')}" else "aștept un semnal";return sent.joinToString("\n").also{sent.clear()}
        }
        if(mode==LiveMode.WEFAX){
            val d=fax?:run{val hz=dial;FaxWatch{FaxStore.done(it,hz)}}.also{fax=it;FaxStore.order=0;FaxStore.watch=it}
            when(FaxStore.order){1->d.now();2->d.finish()};FaxStore.order=0;d.feed(job.pcm);detail=d.state.label+(d.image?.let{" • ${it.rows} linii"}?:"");return ""
        }
        val d=sonde?:SondeDecoder{sondes+=it}.also{sonde=it};d.feed(job.pcm)
        val l=sondes.toList();sondes.clear();for(f in l)SondeStore.record(f,job.time,dial);detail="cadre ${d.frames} • respinse ${d.failed}"
        // One line in the log every ten frames is enough; the page shows every frame.
        return l.filter{it.number%10==0}.joinToString("\n"){it.line()}
    }
    private val thread=Thread({
        var lastEpoch=-1L;var recent=linkedMapOf<String,Long>()
        while(!closed){
            val job=try{queue.take()}catch(_:InterruptedException){break}
            if(job.epoch!=lastEpoch){recent.clear();aliases.clear();fusion.clear();lastEpoch=job.epoch;cw?.finish();cw=null;sonde=null;if(mode==LiveMode.NAVTEX||mode==LiveMode.WEFAX)endStreams()}
            try{
                val result=when(mode){
                    LiveMode.FT8,LiveMode.FT4->NativeFt8.decode(job.pcm,mode==LiveMode.FT4,0.0){_,_->}.takeUnless{it.startsWith("Niciun mesaj")}.orEmpty()
                        .lineSequence().mapNotNull{l->DigiStore.parse(l,mode.name,job.time,dial)?.let{DigiStore.line(DigiStore.add(it),locator)}}.joinToString("\n")
                    LiveMode.ACARS->NativeAcars.decode(job.pcm).takeUnless{it.startsWith("Niciun cadru")}.orEmpty()
                    LiveMode.DMR->DmrSlotDecoder.read(job.pcm).let{r->(r.bursts.map{b->
                        "${DmrText.slot(b.slot)}CC ${b.color} • ${b.label} • Golay ${b.errors}"+(b.call?.let{" • "+DmrText.call(it)}?:"")
                    }+DmrText.voices(r.voices,job.time,aliases,r.bursts)).joinToString("\n")}
                    LiveMode.C4FM->fusion.feed(YsfDecoder.read(job.pcm),job.time).joinToString("\n")
                    LiveMode.P25->P25Decoder.lines(P25Decoder.read(job.pcm)).joinToString("\n")
                    LiveMode.WSPR->{val hz=dial;WsprRx.decode(job.re!!,job.im!!).joinToString("\n"){DigiStore.add(DigiSpot(job.time,"WSPR",hz,it.audioHz,it.snr,it.dt,it.message,it.message.substringBefore(' ').trim('<','>'),"",it.grid,it.message.substringAfterLast(' ').toIntOrNull()));WsprRx.line(it,hz,locator)}.ifBlank{"Nicio stație decodată"}}
                    LiveMode.CW,LiveMode.RS41,LiveMode.NAVTEX,LiveMode.WEFAX->stream(job)
                    else->""
                }
                if(job.epoch!=generation.get()||closed)continue
                val lines=result.lineSequence().filter{it.isNotBlank()}.distinct().filter{line->
                    if(mode==LiveMode.DMR||mode==LiveMode.C4FM||mode==LiveMode.P25||mode==LiveMode.ACARS){
                        val old=recent.put(line,job.time);while(recent.size>300)recent.remove(recent.keys.first())
                        old==null||job.time-old>8000
                    }else true
                }.joinToString("\n")
                if(lines.isNotBlank())publish("${mode.name} • ${java.time.Instant.ofEpochMilli(job.time)} (estimat)\n$lines")
            }catch(e:Exception){if(!closed)publish("${mode.name}: ${e.message}")}
        }
        if(mode==LiveMode.NAVTEX||mode==LiveMode.WEFAX)endStreams()
    },"RadioIoT-live-decode").apply{isDaemon=true;start()}
    private fun publish(s:String){if(!output.offer(s.take(8000))){output.poll();output.offer(s.take(8000))}}
    fun feed(pcm:ShortArray,endMs:Long){if(!closed)wspr?.feed(pcm,endMs)?:assembler.feed(pcm,endMs)}
    fun reset(){generation.incrementAndGet();queue.clear();output.clear();assembler=windows();wspr=slots()}
    fun drain(emit:(String)->Unit){while(true)emit(output.poll()?:break)}
    fun status()=if(mode==LiveMode.WSPR)"WSPR live • rezultate după fiecare interval, la minut par • intervale pierdute ${drops.get()}" else if(mode.stream)"${when(mode){LiveMode.CW->"CW";LiveMode.NAVTEX->"NAVTEX";LiveMode.WEFAX->"WEFAX";else->"Radiosonde"}} live • $detail"+(if(drops.get()>0)" • pierdute ${drops.get()}" else "") else "${mode.name} live • ferestre pierdute ${drops.get()}"
    override fun close(){closed=true;generation.incrementAndGet();queue.clear();thread.interrupt()}
}
