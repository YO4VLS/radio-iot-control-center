package ro.radioiot.control

import kotlin.math.*

private fun powerAt(pcm:List<Short>, hz:Int):Double {
    val n=pcm.size;var re=0.0;var im=0.0
    for(i in pcm.indices){val w=2*PI*i*hz/48000;re+=pcm[i]*cos(w);im+=pcm[i]*sin(w)}
    return hypot(re,im)*2/n/32767
}
fun main(){
    checkPcmPipe()
    for(rate in listOf(250000,1024000,2048000,2400000,8000000,10000000,20000000)) for(mode in listOf(RxMode.NFM,RxMode.WFM,RxMode.AM,RxMode.USB,RxMode.LSB)){
        val rx=SdrDemodulator(rate,mode)
        val audio=ArrayList<Short>();var phase=0.0;var j=0
        repeat(ceil(rate*.30/4096).toInt()){
            val iq=ByteArray(8192)
            for(i in 0 until 4096){
                val t=j++.toDouble()/rate;val tone=sin(2*PI*1000*t)
                var a=.5;var x:Double;var y:Double
                when(mode){
                    RxMode.NFM,RxMode.WFM->{phase+=2*PI*(if(mode==RxMode.NFM)2500 else 25000)*tone/rate;x=a*cos(phase);y=a*sin(phase)}
                    RxMode.AM->{a*=1+.55*tone;x=a;y=0.0}
                    RxMode.USB,RxMode.LSB->{val sign=if(mode==RxMode.USB)1 else -1;val w=2*PI*1000*sign*t;val opp=2*PI*1800*-sign*t;x=.42*cos(w)+.35*cos(opp);y=.42*sin(w)+.35*sin(opp)}
                    else->error("unexpected")
                }
                iq[2*i]=(127.5+x*127.5).roundToInt().coerceIn(0,255).toByte();iq[2*i+1]=(127.5+y*127.5).roundToInt().coerceIn(0,255).toByte()
            }
            audio.addAll(rx.process(iq,.6f).toList())
        }
        check(abs(audio.size-j*48000.0/rate)<4){"Wrong audio sample count ${audio.size}"}
        val tail=audio.drop(6000).take(4800)
        val tone=powerAt(tail,1000);val unwanted=powerAt(tail,1800)
        check(tone>.025){"$mode $rate: weak signal $tone"}
        check(tone>unwanted*8){"$mode $rate: unwanted $unwanted desired $tone"}
        println("PASS $mode $rate, tone amplitude=${"%.3f".format(tone)}, other=${"%.3f".format(unwanted)}")
        val silent=rx.process(ByteArray(8192){127.toByte()},volume=0f);check(silent.all{it==0.toShort()})
    }
}

internal fun checkPcmPipe() {
    val pipe = PcmPipe()
    val tone = ShortArray(960) { (it - 480).toShort() }
    // Thirty minutes of 48 kHz mono samples, virtual time.
    repeat(90_000) {
        pipe.push(tone, .5f)
        val b = checkNotNull(pipe.take(0))
        check(b.size == 960 && b.samples[0].toInt() == -240 && b.samples[959].toInt() == 239)
        pipe.recycle(b)
    }
    check(pipe.dropped == 0L && pipe.depth == 0)
    val held = ShortArray(960)
    pipe.push(held, 1f)
    val inFlight = checkNotNull(pipe.take(0))
    repeat(14) { held.fill(it.toShort()); pipe.push(held, 1f) }
    check(pipe.dropped == 1920L && pipe.depth == 12 && inFlight.samples.all { it.toInt() == 0 })
    pipe.recycle(inFlight)
    repeat(12) { i ->
        val b = checkNotNull(pipe.take(0))
        check(b.samples.all { it.toInt() == i + 2 })
        pipe.recycle(b)
    }
    pipe.push(shortArrayOf(123), 0f)
    pipe.finish()
    val last = checkNotNull(pipe.take(0))
    check(last.size == 1 && last.samples[0].toInt() == 0)
    pipe.recycle(last)
}
