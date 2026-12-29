package ro.radioiot.control

import kotlin.math.*

/** The detector as it was until 0.71, kept here only to prove that the faster one gives the same results. */
private class AdsbReference(private val emit:(String)->Unit){
    private var tail=FloatArray(0);private var last=mutableMapOf<String,Long>()
    fun feed(iq:ByteArray){
        val mag=FloatArray(tail.size+iq.size/2);tail.copyInto(mag)
        for(i in iq.indices step 2){val a=(iq[i].toInt() and 255)-127.5f;val b=(iq[i+1].toInt() and 255)-127.5f;mag[tail.size+i/2]=a*a+b*b}
        var i=0;val needed=290
        fun power(start:Double,end:Double):Double{var p=0.0;var w=0.0;for(j in floor(start).toInt() until ceil(end).toInt()){val f=min(end,j+1.0)-max(start,j.toDouble());if(f>0){p+=mag[j]*f;w+=f}};return p/w}
        while(i+needed<mag.size){
            val a=mag[i].toDouble()+mag[i+2]+mag[i+8]+mag[i+11];val b=mag[i+4].toDouble()+mag[i+6]+mag[i+14]+mag[i+17]
            if(a>max(1200.0,b*2.7)){
                for(offset in listOf(0.0,.4,.8)){
                    val start=i+offset
                    val hi=listOf(0.0,1.0,3.5,4.5).sumOf{power(start+it*2.4,start+(it+.5)*2.4)}
                    val lo=listOf(2.0,2.5,5.5,6.5).sumOf{power(start+it*2.4,start+(it+.5)*2.4)}
                    if(hi<lo*2.5)continue
                    val data=ByteArray(14);for(bit in 0 until 112){val t=start+(8+bit)*2.4;val one=power(t,t+1.2)>power(t+1.2,t+2.4);if(one)data[bit/8]=(data[bit/8].toInt() or (1 shl (7-bit%8))).toByte()}
                    val text=ModeS.decode(data)?:continue;val now=System.nanoTime();if(last.size>200)last.clear();if(now-(last[text]?:0)>2_000_000_000){last[text]=now;emit(text)};i+=270;break
                }
            };i++
        }
        tail=mag.copyOfRange(i,mag.size)
    }
}

object AdsbSpeedV72Test {
    /** A valid DF17 or DF18 frame with random content. */
    private fun frame(r: java.util.Random, df: Int): ByteArray {
        val b = ByteArray(14); r.nextBytes(b); b[0] = (df shl 3 or 5).toByte(); b[4] = ((1 + r.nextInt(22)) shl 3 or 3).toByte()
        b[11] = 0; b[12] = 0; b[13] = 0; val c = ModeS.crc(b); b[11] = (c shr 16).toByte(); b[12] = (c shr 8).toByte(); b[13] = c.toByte(); return b
    }
    @JvmStatic fun main(args: Array<String>) {
        val r = java.util.Random(72); val n = 1_200_000 // half a second at 2.4 MS/s
        val level = FloatArray(n)
        repeat(250) { k ->
            val b = frame(r, if (k % 9 == 0) 11 else 17 + k % 2); val start = 2000 + k * 4700 + r.nextDouble(); val amp = 14f + r.nextInt(90)
            fun pulse(us: Double, long: Double) { for (j in floor((us * 2.4) + start).toInt()..ceil((us + long) * 2.4 + start).toInt()) { val f = min((us + long) * 2.4 + start, j + 1.0) - max(us * 2.4 + start, j.toDouble()); if (f > 0) level[j] += (amp * f).toFloat() } }
            for (p in listOf(0.0, 1.0, 3.5, 4.5)) pulse(p, .5)
            for (bit in 0 until 112) pulse(8 + bit + if (b[bit / 8].toInt() shr (7 - bit % 8) and 1 == 1) 0.0 else .5, .5)
        }
        val iq = ByteArray(2 * n); for (i in 0 until n) { val a = r.nextDouble() * 2 * PI
            iq[2 * i] = (127.5 + level[i] * cos(a) + r.nextGaussian() * 6).roundToInt().coerceIn(0, 255).toByte(); iq[2 * i + 1] = (127.5 + level[i] * sin(a) + r.nextGaussian() * 6).roundToInt().coerceIn(0, 255).toByte() }
        val blocks = (0 until iq.size / 16384).map { iq.copyOfRange(it * 16384, (it + 1) * 16384) }
        val old = ArrayList<String>(); val new = ArrayList<String>()
        val a = AdsbReference { old += it }; val b = AdsbDecoder { new += it }
        val t0 = System.nanoTime(); blocks.forEach(a::feed); val t1 = System.nanoTime(); blocks.forEach(b::feed); val t2 = System.nanoTime()
        check(old.size > 80) { "The signal of the test is not decoded: ${old.size}" }
        check(old == new) { "Different results: ${old.size} and ${new.size}" }
        println("PASS: ADS-B, ${new.size} equal frames, before %.0f ms, now %.0f ms for 500 ms".format((t1 - t0) / 1e6, (t2 - t1) / 1e6))
    }
}
