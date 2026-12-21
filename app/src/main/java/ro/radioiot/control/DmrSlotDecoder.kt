package ro.radioiot.control

import kotlin.math.*

/** ETSI TS 102 361-1, Golay (20,8) B.3.1. Slot type is split around the 48-bit sync.
 * RX metadata only. No payload, voice, privacy handling, or time slot inference. */
object DmrSlotDecoder {
    data class Word(val value:Int,val errors:Int)
    data class Burst(val timeMs:Long,val source:String,val color:Int,val type:Int,val errors:Int,val inverted:Boolean,val call:DmrLinkControl.Call?=null) {
        val label get()=types.getOrElse(type){"Tip $type (rezervat)"}
    }
    private val types=listOf("PI Header","Voice LC Header","Terminator LC","CSBK","MBC Header","MBC Continuation","Data Header","Rate 1/2 Data","Rate 3/4 Data","Idle","Rate 1 Data","Unified Single Block Data")
    fun encode(value:Int):Int{
        require(value in 0..255)
        val message=value shl 11;var remainder=message
        for(i in 18 downTo 11)if((remainder and (1 shl i))!=0)remainder=remainder xor (0xc75 shl (i-11))
        val code=message or remainder
        return (code shl 1) or (Integer.bitCount(code) and 1)
    }
    private val codes=IntArray(256){encode(it)}
    fun decode(word:Int):Word?{
        if(word !in 0..0xfffff)return null
        var distance=4;var best=-1
        for(i in codes.indices){val d=Integer.bitCount(word xor codes[i]);if(d<distance){distance=d;best=i}else if(d==distance)best=-1}
        return if(best>=0&&distance<=3)Word(best,distance)else null
    }
    private val syncs=mapOf(0xDFF57D75DF5DL to "BS",0xD5D7F77FD757L to "MS")
    /** Input discriminator 48 kHz. Search 10 sample phases with explicitly selected polarity;
     * estimate four frequency levels from known outer sync symbols. Require exact sync
     * AND a valid Golay word. Deduplicate timing estimates across phases. */
    fun scan(pcm:ShortArray,inverted:Boolean=false):List<Burst>{
        if(pcm.size<340)return emptyList()
        val out=ArrayList<Burst>()
        for(phase in 0..9){
            val symbols=DoubleArray((pcm.size-phase)/10){i->(2..7).sumOf{pcm[phase+i*10+it].toDouble()}/6.0}
            var mean=0.0;var bits=0L
            for(i in symbols.indices){
                val x=symbols[i];mean+=.002*(x-mean)
                bits=((bits shl 2) or (if(x>=mean)1L else 3L)) and 0xffffffffffffL
                val start=i-23
                if(start<5||i+5>=symbols.size)continue
                run {val inv=inverted
                    val sync=if(inv)bits xor 0xaaaaaaaaaaaaL else bits
                    val role=syncs[sync]?:return@run
                    var pos=0.0;var neg=0.0;var np=0;var nn=0
                    for(k in 0..23){
                        val dibit=((sync shr (46-2*k)) and 3L).toInt()
                        val y=symbols[start+k]*(if(inv)-1 else 1)
                        if(dibit==1){pos+=y;np++}else{neg+=y;nn++}
                    }
                    if(np==0||nn==0)return@run
                    pos/=np;neg/=nn
                    val amplitude=(pos-neg)/2
                    if(amplitude<90)return@run
                    val center=(pos+neg)/2
                    fun dibit(idx:Int):Int{
                        val z=(symbols[idx]*(if(inv)-1 else 1)-center)/amplitude
                        return when{z>2.0/3->1;z>=0->0;z>=-2.0/3->2;else->3}
                    }
                    var word=0
                    for(k in start-5 until start)word=(word shl 2) or dibit(k)
                    for(k in i+1..i+5)word=(word shl 2) or dibit(k)
                    val w=decode(word)?:return@run
                    val t=(phase+start*10)*1000L/48000
                    val type=w.value and 15
                    val call=if(type in 1..2&&start>=54&&i+54<symbols.size){
                        val raw=BooleanArray(196)
                        var bit=0
                        fun add(d:Int){raw[bit++]=(d and 2)!=0;raw[bit++]=(d and 1)!=0}
                        for(k in start-54 until start-5)add(dibit(k))
                        for(k in i+6..i+54)add(dibit(k))
                        DmrLinkControl.bptc(raw)?.let{DmrLinkControl.parse(it,type)}
                    }else null
                    val b=Burst(t,role,w.value shr 4,type,w.errors,inv,call)
                    val old=out.indexOfFirst{abs(it.timeMs-b.timeMs)<5}
                    if(old<0)out.add(b) else if((b.call!=null&&out[old].call==null)||(b.call==out[old].call&&b.errors<out[old].errors))out[old]=b
                    if(out.size>=2000)return out.sortedBy{it.timeMs}
                }
            }
        }
        return out.sortedBy{it.timeMs}
    }
}
