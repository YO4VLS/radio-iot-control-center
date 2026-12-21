package ro.radioiot.control
import kotlin.math.*
fun main(){
    // Mix an off-centre 1000 Hz NFM tone and interfering carrier down to audio.
    for(rate in listOf(2048000,8000000,10000000,20000000)){
        val offset=rate/8.0;val rx=SdrDemodulator(rate,RxMode.NFM,offset);var phase=0.0;var j=0;val pcm=ArrayList<Short>();val start=System.nanoTime();val frames=ceil(rate*.22/16384).toInt()
        repeat(frames){val b=ByteArray(32768);for(i in 0 until 16384){val t=j++.toDouble()/rate;phase+=2*PI*(offset+2500*sin(2*PI*1000*t))/rate;val x=.38*cos(phase)+.2*cos(2*PI*-offset*t);val y=.38*sin(phase)+.2*sin(2*PI*-offset*t);b[2*i]=(127.5+x*127.5).roundToInt().toByte();b[2*i+1]=(127.5+y*127.5).roundToInt().toByte()};pcm.addAll(rx.process(b,.6f).toList())}
        var r=0.0;var im=0.0;val tail=pcm.drop(4800).take(4800);tail.forEachIndexed{i,v->r+=v*cos(2*PI*1000*i/48000);im+=v*sin(2*PI*1000*i/48000)};val amp=hypot(r,im)*2/tail.size/32768
        check(abs(pcm.size-j*48000.0/rate)<4);check(amp>.08){"$rate offset audio amplitude=$amp"};println("PASS off-centre NFM $rate, PCM=$amp; ${(j/((System.nanoTime()-start)/1e9)/1e6)} MS/s including signal generation")
    }
    val low=430000000L;val high=440000000L;val rate=8000000;val s=RfSweep(low,high,rate);RfSweep.plan(low,high,rate).forEach{s.add(it,FloatArray(1024){-50f})};check(s.frame().all{it==-50f}){"Sweep has gaps"};println("PASS RF sweep overlap")
}
