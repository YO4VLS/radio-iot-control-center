package ro.radioiot.control
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

/** WAV PCM 16-bit decoder and linear resampler; bounded memory. */
object AudioWav {
    fun read(input:InputStream):Pair<ShortArray,Int>{
        val d=java.io.DataInputStream(input);val hdr=ByteArray(12);d.readFully(hdr)
        require(String(hdr,0,4)=="RIFF"&&String(hdr,8,4)=="WAVE"){"Fișierul nu este WAV RIFF"}
        var rate=0;var channels=0;var format=0;var depth=0
        repeat(128){
            val id=ByteArray(4);d.readFully(id);val n=Integer.reverseBytes(d.readInt());require(n in 0..64_000_000){"Chunk WAV invalid/prea mare"}
            when(String(id)){
                "fmt "->{require(n in 16..4096);val f=ByteArray(n);d.readFully(f);val b=ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN);format=b.short.toInt();channels=b.short.toInt();rate=b.int;b.int;b.short;depth=b.short.toInt()}
                "data"->{require(format==1&&depth==16&&channels in 1..2&&rate in 8000..96000){"Numai WAV PCM16, mono/stereo, 8–96 kHz"}
                    require(n%(channels*2)==0&&n/(channels*2)<=rate*320){"Maxim 320 s pe captură"}
                    val raw=ByteArray(n);d.readFully(raw);val b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
                    return ShortArray(n/(channels*2)){var v=b.short.toInt();if(channels==2)v=(v+b.short.toInt())/2;v.toShort()} to rate}
                else->{require(n<=1024*1024){"Chunk necunoscut prea mare"};var left=n;while(left>0){val x=d.skipBytes(left);if(x<=0){d.readByte();left--}else left-=x}}
            }
            if(n%2!=0)d.readByte()
        };error("WAV fără date")
    }
    fun resample(p:ShortArray,rate:Int,to:Int=48000):ShortArray{
        require(rate in 8000..96000&&to in 8000..96000)
        if(rate==to)return p
        val n=(p.size.toLong()*to/rate).coerceAtMost(15_360_000).toInt()
        return ShortArray(n){i->val x=i.toDouble()*rate/to;val j=x.toInt().coerceAtMost(p.lastIndex);val k=min(j+1,p.lastIndex);(p[j]*(1-(x-j))+p[k]*(x-j)).roundToInt().toShort()}
    }
}
object SstvRx {
    data class Mode(val label:String,val vis:Int,val width:Int,val height:Int,val sync:Double,val porch:Double,val scan:Double,val type:Int,val sep:Double=0.0){
        val pair get()=type==1
        val lineMs get()=when(type){1->sync+porch+4*scan;2->150.0;3->300.0;4->sync+3*scan+3*sep;else->sync+porch+3*scan+3*sep}
    }
    val modes=listOf(
        Mode("Robot 36",8,320,240,9.0,3.0,88.0,2),
        Mode("Robot 72",12,320,240,9.0,3.0,138.0,3),
        Mode("Scottie S1",60,320,256,9.0,1.5,138.240,4,1.5),
        Mode("Scottie S2",56,320,256,9.0,1.5,88.064,4,1.5),
        Mode("Scottie DX",76,320,256,9.0,1.5,345.600,4,1.5),
        Mode("Martin M1",44,320,256,4.862,.572,146.432,0,.572),
        Mode("Martin M2",40,320,256,4.862,.572,73.216,0,.572),
        Mode("PD50",93,320,256,20.0,2.08,91.520,1),
        Mode("PD90",99,320,256,20.0,2.08,170.240,1),
        Mode("PD120 • ISS",95,640,496,20.0,2.08,121.600,1),
        Mode("PD160",98,512,400,20.0,2.08,195.584,1),
        Mode("PD180",96,640,496,20.0,2.08,183.040,1),
        Mode("PD240",97,640,496,20.0,2.08,244.480,1),
        Mode("PD290",94,800,616,20.0,2.08,228.800,1)
    )
    data class Image(val mode:Mode,val pixels:IntArray,val rows:Int,val offset:Double)
    // Estimate frequency from positive-going zero crossings with linear interpolation.
    private class Tone(val pcm:ShortArray,val rate:Int){
        private val cross=DoubleArray(pcm.size/2+1);private var count=0
        init{for(i in 1 until pcm.size){val a=pcm[i-1].toInt();val b=pcm[i].toInt();if(a<0&&b>=0&&b>a){cross[count++]=i-1.0-a.toDouble()/(b-a)}}}
        fun at(ms:Double,span:Double=1.2):Double{
            val x=ms*rate/1000;var lo=0;var hi=count
            while(lo<hi){val mid=(lo+hi)/2;if(cross[mid]<x)lo=mid+1 else hi=mid}
            if(lo<=0||lo>=count)return 0.0
            val radius=span*rate/2000;var a=lo-1;var b=lo
            while(a>0&&cross[a-1]>=x-radius)a--
            while(b+1<count&&cross[b+1]<=x+radius)b++
            val f=rate*(b-a)/(cross[b]-cross[a]);return if(f in 300.0..3500.0)f else 0.0
        }
        fun isTone(ms:Double,hz:Double)=abs(at(ms,6.0)-hz)<100
    }
    private fun vis(t:Tone,total:Double):Pair<Mode,Double>?{
        // VIS starts at a 30 ms 1200 Hz start bit following the second 1900 Hz leader.
        fun match(ms:Double):Mode?{
            if(!(t.isTone(ms-35,1900.0)&&t.isTone(ms-15,1900.0)&&t.isTone(ms+12,1200.0)&&t.isTone(ms+23,1200.0)&&t.isTone(ms+285,1200.0)))return null
            var bits=0;var parity=0
            for(i in 0..7){val f=t.at(ms+45+30*i,14.0);val bit=when{abs(f-1100)<95->1;abs(f-1300)<95->0;else->return null};if(i<7)bits=bits or (bit shl i);parity=parity xor bit}
            return if(parity==0)modes.find{it.vis==bits}else null
        }
        var ms=300.0
        while(ms+300<min(total,120_000.0)){
            val m=match(ms)
            if(m!=null){
                // The header matches over several milliseconds; its middle is the start bit. Using the first match put the picture up to 10 ms early.
                var first=ms;var last=ms
                while(first>300&&match(first-.5)==m)first-=.5
                while(last<ms+30&&match(last+.5)==m)last+=.5
                return m to ((first+last)/2+300)
            };ms+=3
        };return null
    }
    /** Mode and start of the picture, milliseconds, when the sound contains a complete header. */
    fun header(pcm:ShortArray,rate:Int)=vis(Tone(pcm,rate),pcm.size*1000.0/rate)
    fun decode(pcm:ShortArray,rate:Int,manual:Mode?,shiftMs:Double=0.0,correctionPpm:Double=0.0,progress:(Int,Int)->Unit={_,_->}):Image{
        require(pcm.size>=rate/2&&rate in 8000..96000&&shiftMs in -1000.0..1000.0&&abs(correctionPpm)<=5000)
        val t=Tone(pcm,rate);val total=pcm.size*1000.0/rate;val v=vis(t,total)
        val m=manual?:v?.first?:error("VIS compatibil absent. Alege modul manual și o captură care conține începutul imaginii.")
        val scale=1+correctionPpm/1e6
        var start=(v?.second?:0.0)+shiftMs
        if(v==null){var found=false;var x=max(0.0,start)
            while(x<min(total,30_000.0)){if(t.isTone(x+m.sync*.45,1200.0)&&t.isTone(x+m.sync*.7,1200.0)&&t.at(x+m.sync+m.porch+2)>1400){start=x;found=true;break};x+=max(.5,m.sync/5)}
            require(found){"Sincronizare 1200 Hz absentă"}
        }
        // Scottie first line starts with a one-off sync; recurring sync is BEFORE red.
        if(m.type==4)start+=m.sync*scale
        val pixels=IntArray(m.width*m.height){0xff202020.toInt()}
        fun channel(s:Double,d:Double,width:Int=m.width)=IntArray(width){i->val f=t.at(s+(i+.5)*d/width,min(1.0,max(.25,d/width*2)));(((f-1500)*255/800).roundToInt()).coerceIn(0,255)}
        fun rgb(r:Int,g:Int,b:Int)=0xff000000.toInt() or (r.coerceIn(0,255) shl 16) or (g.coerceIn(0,255) shl 8) or b.coerceIn(0,255)
        fun yuv(y:Int,cr:Int,cb:Int):Int{
            val yy=1.164*(y-16);val r=cr-128;val b=cb-128
            return rgb((yy+1.596*r).roundToInt(),(yy-.813*r-.392*b).roundToInt(),(yy+2.017*b).roundToInt())
        }
        var rows=0;var next=start
        for(i in 0 until m.height step if(m.pair||m.type==2)2 else 1){
            if(Thread.currentThread().isInterrupted)error("Anulat")
            val lines=if(m.type==2)2 else 1
            if(next+m.lineMs*lines*scale>total)break
            // Seek nearest valid sync around predicted line start, bounded to avoid jumping lines.
            var best=next;var score=Double.MAX_VALUE
            for(j in -10..10){val x=next+j*.5;if(x<0)continue;val syncOffset=if(m.type==4)2*(m.sep+m.scan)else 0.0;val diff=abs(t.at(x+(syncOffset+m.sync*.5)*scale,min(m.sync*.45,5.0))-1200)+abs(j)*2
                if(diff<score){score=diff;best=x}}
            if(score<110)next=best
            val off=next+(m.sync+m.porch)*scale;val dt=m.scan*scale
            when(m.type){
                0->{val g=channel(off,dt);val b=channel(off+dt+m.sep*scale,dt);val r=channel(off+2*(dt+m.sep*scale),dt)
                    for(x in 0 until m.width)pixels[i*m.width+x]=rgb(r[x],g[x],b[x]);rows=i+1}
                1->{val y=channel(off,dt);val cr=channel(off+dt,dt);val cb=channel(off+2*dt,dt);val y2=channel(off+3*dt,dt)
                    for(x in 0 until m.width){pixels[i*m.width+x]=yuv(y[x],cr[x],cb[x]);pixels[(i+1)*m.width+x]=yuv(y2[x],cr[x],cb[x])};rows=i+2}
                3->{val y=channel(off,dt);val cr=channel(off+(m.scan+6)*scale,69*scale);val cb=channel(off+(m.scan+81)*scale,69*scale)
                    for(x in 0 until m.width)pixels[i*m.width+x]=yuv(y[x],cr[x],cb[x]);rows=i+1}
                4->{val g=channel(next+m.sep*scale,dt);val b=channel(next+(2*m.sep+m.scan)*scale,dt);val r=channel(next+(3*m.sep+2*m.scan+m.sync)*scale,dt)
                    for(x in 0 until m.width)pixels[i*m.width+x]=rgb(r[x],g[x],b[x]);rows=i+1}
                else->{val y=channel(off,dt);val cr=channel(off+94*scale,44*scale);val y2=channel(off+150*scale,dt);val cb=channel(off+244*scale,44*scale)
                    for(x in 0 until m.width){pixels[i*m.width+x]=yuv(y[x],cr[x],cb[x]);pixels[(i+1)*m.width+x]=yuv(y2[x],cr[x],cb[x])};rows=i+2}
            }
            next+=m.lineMs*lines*scale
            if(rows%8==0)progress(rows,m.height)
        }
        require(rows>0){"Date insuficiente după sincronizare"}
        return Image(m,pixels,rows,start)
    }
}
/** Safe PCM capture shared with the foreground SDR receiver; no decoder runs on USB thread. */
object RadioAudioTap {
    private val lock=Any();private var buffer:ShortArray?=null;private var pos=0;private var broken=false
    fun start(seconds:Int){synchronized(lock){buffer=ShortArray(seconds.coerceIn(1,320)*48000);pos=0;broken=false}}
    fun discontinuity(){synchronized(lock){if(buffer!=null)broken=true}}
    fun interrupted()=synchronized(lock){broken}
    fun feed(pcm:ShortArray){synchronized(lock){val b=buffer?:return;if(broken)return;val n=min(pcm.size,b.size-pos);if(n>0){pcm.copyInto(b,pos,0,n);pos+=n}}}
    fun size()=synchronized(lock){pos}
    fun stop()=synchronized(lock){val b=buffer?.copyOf(pos)?:ShortArray(0);buffer=null;pos=0;b}
}
