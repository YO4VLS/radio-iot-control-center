package ro.radioiot.control
import kotlin.math.*
fun main(){
    // independently append CRC by polynomial long division.
    fun word(data:Int,offset:Int):Int{
        val raw=data shl 10
        var check=raw
        for(i in 25 downTo 10)if(check and (1 shl i)!=0)check=check xor (0x5b9 shl (i-10))
        return raw or (check xor offset)
    }
    val bits=mutableListOf<Int>()
    fun group(a:Int,b:Int,c:Int,d:Int){
        intArrayOf(a,b,c,d).forEachIndexed{i,v->val w=word(v,RdsDecoder.OFFSETS[i]);for(k in 25 downTo 0)bits.add((w ushr k) and 1)}
    }
    repeat(5){
        val ps="TEST FM "
        for(n in 0..3)group(0xCAFE,n,0,ps[2*n].code*256+ps[2*n+1].code)
        group(0xCAFE,0x2000,0x4845,0x4c4c);group(0xCAFE,0x2001,0x4f0d,0x2020)
    }
    val received=mutableListOf<String>();val rds=RdsDecoder{received.add(it)}
    var sign=1;val rate=320000.0
    val random=java.util.Random(27)
    var prev=-1
    val levels=DoubleArray(bits.size){i->if(bits[i]==1)sign=-sign;sign.toDouble()}
    // MPX with independent audio, pilot, RDS carrier phase and small noise.
    for(i in 0 until ((bits.size-1)*rate/1187.5).toInt()){
        val t=i/rate;val x=t*1187.5;val bit=x.toInt()
        val bp=levels[bit]*if(x-bit<.5)1.0 else -1.0
        val m=.04*bp*cos(2*PI*57000*t+.37)+.35*sin(2*PI*1000*t)+.06*cos(2*PI*19000*t)+random.nextGaussian()*.003
        rds.feed(m,rate)
    }
    check(received.any{it.contains("TEST FM")&&it.contains("HELLO")}){received.takeLast(15)}
    println("PASS RDS CRC-valid PI, PS and RadioText: "+received.last())
}
