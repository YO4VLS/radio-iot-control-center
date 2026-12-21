package ro.radioiot.control
import kotlin.math.*
fun main(){
    val seq="0".repeat(32)+Psk31.encodeAsciiForTest("CQ YO TEST 73")+"0".repeat(24)
    val wave=ShortArray(seq.length*1536);var sign=1.0;var last=1.0
    for((i,bit) in seq.withIndex()){
        if(bit=='0')sign=-sign
        for(j in 0 until 1536){val amp=if(sign==last)sign else last*cos(PI*j/1536);val k=i*1536+j;wave[k]=(16000*amp*cos(2*PI*1001.8*k/48000)).toInt().toShort()}
        last=sign
    }
    val d=Psk31.decode(wave,1000.0);check("CQ YO TEST 73" in d.text){d.toString()}
    check(Psk31.decode(ShortArray(48000),1000.0).text.isEmpty())
    println("BPSK31 raised-cosine PCM + 1.8 Hz offset: "+d)
}
