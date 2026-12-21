package ro.radioiot.control
import kotlin.math.*
fun main(){
    val bits=mutableListOf<Int>()
    val offsets=intArrayOf(0xfc,0x198,0x168,0x1b4)
    fun group(vararg data:Int){
        data.forEachIndexed{i,d->
            val source=d shl 10
            var check=source
            for(j in 25 downTo 10)if(check and (1 shl j)!=0)check=check xor (0x5b9 shl (j-10))
            val w=source or (check xor offsets[i]);for(k in 25 downTo 0)bits.add((w ushr k) and 1)
        }
    }
    repeat(4){val ps="RADIO IO";for(n in 0..3)group(0xABCD,n,0,ps[2*n].code*256+ps[2*n+1].code)}
    var sign=1;val coded=DoubleArray(bits.size){i->if(bits[i]==1)sign=-sign;sign.toDouble()}
    for(rate in intArrayOf(1024000,8000000)){
        val found=mutableListOf<String>();val rds=RdsDecoder{found.add(it)}
        val offset=rate/8.0
        val d=SdrDemodulator(rate,RxMode.WFM,offset,rds)
        val chunk=ByteArray(65536);var phase=0.0;var sample=0
        val total=((bits.size-1).toDouble()*rate/1187.5).toInt()
        while(sample+chunk.size/2<total){
            for(i in 0 until chunk.size/2){
                val t=sample.toDouble()/rate;val x=t*1187.5;val bit=x.toInt()
                val bp=coded[bit]*if(x-bit<.5)1.0 else -1.0
                val mpx=.05*bp*cos(2*PI*57000*t+.37)+.35*sin(2*PI*1000*t)+.06*cos(2*PI*19000*t)
                phase+=2*PI*(offset+75000*mpx)/rate
                if(phase>2*PI)phase-=2*PI
                chunk[i*2]=(127.5+100*cos(phase)).roundToInt().coerceIn(0,255).toByte()
                chunk[i*2+1]=(127.5+100*sin(phase)).roundToInt().coerceIn(0,255).toByte()
                sample++
            }
            d.process(chunk)
        }
        check(found.any{it.contains("RADIO IO")}){"$rate $found"}
        println("PASS RDS through WFM IQ at $rate: ${found.last()}")
    }
}
