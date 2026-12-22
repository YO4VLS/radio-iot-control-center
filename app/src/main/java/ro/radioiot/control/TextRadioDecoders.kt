package ro.radioiot.control

import kotlin.math.*

/** PCM decoder backends; input 48 kHz mono. FT8/4 processing is performed by bundled C DSP. */
object NativeFt8 {
    private val loaded=runCatching{System.loadLibrary("radio_ftx")}.isSuccess
    private external fun decodeSlot(samples:ShortArray,ft4:Boolean):String?
    fun decode(pcm:ShortArray,ft4:Boolean,offsetMs:Double,progress:(Int,Int)->Unit):String {
        check(loaded){"Biblioteca FT8/FT4 indisponibilă pentru ABI"}
        require(offsetMs in 0.0..15000.0)
        val start=(offsetMs*48).toInt().coerceAtMost(pcm.size)
        // Four-sample average before 4:1 decimation; baseband is already audio-limited.
        val p=ShortArray((pcm.size-start)/4){i->val j=start+4*i;((pcm[j].toInt()+pcm[j+1]+pcm[j+2]+pcm[j+3])/4).toShort()}
        val block=if(ft4)90000 else 180000
        val frames=(p.size+block-1)/block
        val out=StringBuilder()
        for(i in 0 until frames){
            if(Thread.currentThread().isInterrupted)break
            val n=min(p.size-i*block,block)
            if(n<if(ft4)55000 else 145000)break
            val result=decodeSlot(p.copyOfRange(i*block,i*block+n),ft4)?:error("Eroare DSP FT8/FT4")
            if(result.isNotBlank())out.append("Slot +%.1f s\n".format(offsetMs/1000+i*block/12000.0)).append(result)
            progress(i+1,frames)
        }
        return out.toString().ifBlank{"Niciun mesaj cu CRC valid. Folosește USB, audio 200–3000 Hz și captură aliniată la slot (15 / 7,5 s UTC)."}
    }
}

object TextRadioDecoders{
    private fun energy(p:ShortArray,from:Int,to:Int,hz:Double):Double{
        val end=min(to,p.size);if(from<0||from>=end)return 0.0
        val c=2*cos(2*PI*hz/48000);var s1=0.0;var s2=0.0
        for(i in from until end){val s=p[i]+c*s1-s2;s2=s1;s1=s}
        return max(0.0,s1*s1+s2*s2-c*s1*s2)
    }
    internal val morse="A:.- B:-... C:-.-. D:-.. E:. F:..-. G:--. H:.... I:.. J:.--- K:-.- L:.-.. M:-- N:-. O:--- P:.--. Q:--.- R:.-. S:... T:- U:..- V:...- W:.-- X:-..- Y:-.-- Z:--.. 0:----- 1:.---- 2:..--- 3:...-- 4:....- 5:..... 6:-.... 7:--... 8:---.. 9:----. /:-..-. ?:..--.. .:.-.-.- ,:--..--".split(" ").associate{it.substringAfter(':') to it.substringBefore(':')}
    fun cw(p:ShortArray,hz:Double,wpm:Double):String{
        require(hz in 350.0..1500.0&&wpm in 5.0..45.0)
        val frame=480;val dot=120.0/wpm // 10 ms frames
        val n=p.size/frame;if(n<2)return ""
        val a=DoubleArray(n){i->sqrt(energy(p,i*frame,(i+1)*frame,hz))/frame}
        val sorted=a.sortedArray();val high=sorted[(n*9/10).coerceAtMost(n-1)];val low=sorted[n/10]
        if(high<20)return ""
        val threshold=max(high*0.23,low*2.5).coerceAtMost(high*.7)
        val marks=BooleanArray(n){a[it]>=threshold}
        for(i in 1 until n-1)if(marks[i-1]==marks[i+1])marks[i]=marks[i-1]
        val out=StringBuilder();val code=StringBuilder()
        fun flush(){if(code.isNotEmpty()){out.append(morse[code.toString()]?:"?");code.clear()}}
        var s=0
        while(s<n){
            val on=marks[s];var e=s+1;while(e<n&&marks[e]==on)e++
            val len=(e-s)/dot
            if(on&&len>=.45){code.append(if(len<2)'.' else '-');if(code.length>7)flush()}
            if(!on&&len>=2.1){flush();if(len>=5.2&&out.isNotEmpty()&&out.last()!=' ')out.append(' ')}
            s=e
        }
        flush();return out.toString().trim()
    }
    internal val letters=arrayOf("","E","\n","A"," ","S","I","U","\r","D","R","J","N","F","C","K","T","Z","L","W","H","Y","P","Q","O","B","G","","M","X","V","")
    internal val figures=arrayOf("","3","\n","-"," ","'","8","7","\r","$","4","\u0007",",","!",":","(","5","\"",
        ")", "2","#","6","0","1","9","?","&","",".","/",";","")
    fun rtty(p:ShortArray,mark:Double,space:Double,baud:Double,reverse:Boolean):String{
        require(mark in 300.0..3400.0&&space in 300.0..3400.0&&abs(mark-space)>=85&&baud in 40.0..100.0)
        val symbol=48000/baud;val step=(symbol/10).roundToInt();val window=(symbol*.82).toInt()
        val bit=BooleanArray(p.size/step){i->
            val mid=i*step;val a=energy(p,max(0,mid-window/2),mid+window/2,mark);val b=energy(p,max(0,mid-window/2),mid+window/2,space)
            (a>b) xor reverse
        }
        val tick=symbol/step;val out=StringBuilder();var figs=false;var i=1
        fun get(x:Double)=bit.getOrNull(x.roundToInt())?:false
        while(i+8*tick<bit.size){
            if(bit[i-1]&&!bit[i]&&!get(i+tick*.5)&&get(i+6.5*tick)){
                var c=0;for(k in 0..4)if(get(i+(1.5+k)*tick))c=c or (1 shl k)
                when(c){27->figs=true;31->figs=false;else->out.append((if(figs)figures[c]else letters[c]).replace("\u0007",""))}
                i+=(6.5*tick).toInt()
            }else i++
        }
        return out.toString().trim()
    }
    data class Sync(val timeMs:Long,val label:String,val errors:Int,val inverted:Boolean)
    private val dmr=mapOf(0x755FD7DF75F7L to "DMR BS voce",0xDFF57D75DF5DL to "DMR BS date",0x7F7D5DD57DFDL to "DMR MS voce",0xD5D7F77FD757L to "DMR MS date")
    /** 48 kHz discriminator PCM, 4800 dibit/s. Only sync words, NOT decoded payload or speech. */
    fun dmrSync(p:ShortArray):List<Sync>{
        if(p.size<480)return emptyList()
        val found=ArrayList<Sync>();val mask=0xffffffffffffL;val delay=10
        for(phase in 0 until delay){
            var bits=0L;var count=0;var mean=0.0;var power=0.0
            for(i in phase until p.size-delay step delay){
                var acc=0.0;for(k in 2..7)acc+=p[i+k]/6.0
                mean+=.001*(acc-mean);val x=acc-mean
                power+=.005*(abs(x)-power)
                // Frame sync uses only outer +/-3 symbols, so sign determines sync dibit 01 / 11.
                bits=((bits shl 2) or (if(x>=0)1L else 3L)) and mask;count++
                if(count<24||power<100)continue
                for((key,label) in dmr){
                    val d=java.lang.Long.bitCount(bits xor key)
                    if(d==0){
                        val t=(i-230)*1000L/48000
                        if(found.none{abs(it.timeMs-t)<10&&it.label==label})found.add(Sync(t,label,d,false))
                        if(found.size>=2000)return found.sortedBy{it.timeMs}
                    }
                }
            }
        }
        return found.sortedBy{it.timeMs}
    }
}

object NativeAcars{
    private val loaded=runCatching{System.loadLibrary("radio_acars")}.isSuccess
    private external fun decodePcm(pcm:ShortArray):String?
    fun decode(p:ShortArray):String{
        check(loaded){"Biblioteca ACARS indisponibilă pentru ABI"}
        val audio=AudioWav.resample(p,48000,12500)
        return decodePcm(audio)?.ifBlank{"Niciun cadru ACARS cu CRC și paritate valide. Folosește audio AM 1200/2400 Hz, nefiltrat excesiv."}?:error("Eroare decodare ACARS")
    }
}
