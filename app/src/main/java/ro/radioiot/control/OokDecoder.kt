package ro.radioiot.control
import kotlin.math.*
/** RX-only OOK pulse classifier; generic 24-bit PWM and timing diagnostics, not the rtl_433 library. */
object OokPwm{
    fun decode(pulses:List<Pair<Int,Int>>):Int?{
        if(pulses.size!=24)return null;val short=pulses.map{min(it.first,it.second)}.sorted()[12]
        if(short !in 180..750)return null
        var data=0
        for((h,l) in pulses){val a=h.toDouble()/short;val b=l.toDouble()/short
            val bit=when{a in .65..1.45&&b in 2.1..4.5->0;a in 2.1..4.5&&b in .65..1.45->1;else->return null}
            data=(data shl 1) or bit
        };return data
    }
}
class OokDecoder(private val rate:Int,private val threshold:Double,private val emit:(String)->Unit){
    private var power=0.0;private var high=false;private var elapsed=0;private var highUs=0;private val pulses=ArrayList<Pair<Int,Int>>()
    private var last:Int?=null;private var repeats=0;private var emitted=0L
    fun feed(iq:ByteArray){
        for(i in iq.indices step 2){
            val a=(iq[i].toInt() and 255)-127.5;val b=(iq[i+1].toInt() and 255)-127.5
            power+=.12*((a*a+b*b)/(127.5*127.5)-power)
            val h=if(high)power>threshold*.65 else power>threshold
            if(h==high){elapsed=(elapsed+1).coerceAtMost(rate);continue}
            val us=(elapsed*1000000.0/rate).roundToInt();elapsed=1;high=h
            if(!h)highUs=us
            else{
                if(us>2500){
                    val packet=if(pulses.size==24)pulses.toList()else emptyList()
                    val code=OokPwm.decode(packet)
                    if(code!=null){if(last==code)repeats++ else{last=code;repeats=1}
                        if(repeats>=2&&System.nanoTime()-emitted>1_000_000_000){emitted=System.nanoTime();emit("OOK PWM generic 24b • 0x%06X • repetat %d (fără CRC)".format(code,repeats))}
                    }else if(pulses.size in 8..80&&System.nanoTime()-emitted>3_000_000_000L){emitted=System.nanoTime();emit("OOK impulsuri μs: "+pulses.take(40).joinToString{"${it.first}/${it.second}"})}
                    pulses.clear()
                }else if(highUs>80&&pulses.size<80)pulses.add(highUs to us)
                else if(pulses.size>=80)pulses.clear()
            }
        }
    }
}
