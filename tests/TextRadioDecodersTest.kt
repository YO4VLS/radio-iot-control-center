package ro.radioiot.control
import kotlin.math.*
fun main(){
    val pcm=ArrayList<Short>();var phase=0.0
    fun audio(hz:Double,ms:Double){repeat((ms*48).roundToInt()){phase+=2*PI*hz/48000;pcm.add(if(hz==0.0)0 else (12000*sin(phase)).toInt().toShort())}}
    audio(0.0,300.0)
    for((i,letter) in listOf("...","---","...").withIndex()){
        for((j,c) in letter.withIndex()){audio(700.0,if(c=='.')60.0 else 180.0);if(j<letter.lastIndex)audio(0.0,60.0)}
        if(i<2)audio(0.0,180.0)
    }
    audio(0.0,400.0);check(TextRadioDecoders.cw(pcm.toShortArray(),700.0,20.0)=="SOS")
    pcm.clear();phase=0.0
    val bit=1000/45.45
    fun r(b:Boolean,n:Double=1.0)=audio(if(b)2125.0 else 2295.0,bit*n)
    r(true,5.0)
    for(c in intArrayOf(31,20,1,18,18,24)){r(false);for(i in 0..4)r((c and (1 shl i))!=0);r(true,1.5)}
    r(true,5.0)
    val decoded=TextRadioDecoders.rtty(pcm.toShortArray(),2125.0,2295.0,45.45,false)
    check(decoded=="HELLO"){decoded}
    val d=0x755FD7DF75F7L;val wave=ShortArray(1000)
    for(i in 0 until 24){val symbol=(d shr (46-2*i)) and 3L;for(k in 0..9)wave[500+i*10+k]=if(symbol==1L)15000 else -15000}
    check(TextRadioDecoders.dmrSync(wave).any{it.label=="DMR BS voce"&&it.errors==0})
    check(TextRadioDecoders.dmrSync(ShortArray(20000)).isEmpty())
    println("CW SOS, RTTY HELLO, DMR sync/silence: OK")
}
