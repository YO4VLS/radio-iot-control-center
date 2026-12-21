package ro.radioiot.control
import kotlin.math.*
// Varicode mapping derived from fldigi (Dave Freese W1HKJ, GPL-3.0-or-later).
// Full source and upstream license in native/psk31.
object Psk31{
    private val codes=listOf("1010101011","1011011011","1011101101","1101110111","1011101011","1101011111","1011101111","1011111101","1011111111","11101111","11101","1101101111","1011011101","11111","1101110101","1110101011","1011110111","1011110101","1110101101","1110101111","1101011011","1101101011","1101101101","1101010111","1101111011","1101111101","1110110111","1101010101","1101011101","1110111011","1011111011","1101111111","1","111111111","101011111","111110101","111011011","1011010101","1010111011","101111111","11111011","11110111","101101111","111011111","1110101","110101","1010111","110101111","10110111","10111101","11101101","11111111","101110111","101011011","101101011","110101101","110101011","110110111","11110101","110111101","111101101","1010101","111010111","1010101111","1010111101","1111101","11101011","10101101","10110101","1110111","11011011","11111101","101010101","1111111","111111101","101111101","11010111","10111011","11011101","10101011","11010101","111011101","10101111","1101111","1101101","101010111","110110101","101011101","101110101","101111011","1010101101","111110111","111101111","111111011","1010111111","101101101","1011011111","1011","1011111","101111","101101","11","111101","1011011","101011","1101","111101011","10111111","11011","111011","1111","111","111111","110111111","10101","10111","101","110111","1111011","1101011","11011111","1011101","111010101","1010110111","110111011","1010110101","1011010111","1110110101")
    private val reverse=codes.withIndex().associate{it.value to it.index.toChar()}
    fun encodeAsciiForTest(s:String)=s.map{codes[it.code]}.joinToString("00")+"00"
    data class Result(val text:String,val coherence:Double,val offsetHz:Double)
    fun decode(p:ShortArray,hz:Double):Result{
        require(hz in 350.0..2800.0)
        // Baseband at 6 kHz, 192 samples per 31.25 baud symbol.
        val n=p.size/8;val re=DoubleArray(n+1);val im=DoubleArray(n+1)
        val delta=2*PI*hz/48000;val cd=cos(delta);val sd=sin(delta);var c=1.0;var s=0.0
        for(i in 0 until n){var a=0.0;var b=0.0;for(k in 0..7){val v=p[8*i+k]/32768.0;a+=v*c;b+=v*s;val next=c*cd-s*sd;s=s*cd+c*sd;c=next}
            re[i+1]=re[i]+a;im[i+1]=im[i]+b}
        val symbol=192;var best=Result("",0.0,0.0);var bestScore=0.0
        // Search symbol timing; differential phase removes arbitrary carrier phase.
        for(phase in 0 until symbol step 16){
            if(Thread.currentThread().isInterrupted)break
            val nr=(n-phase)/symbol;if(nr<12)continue
            val ar=DoubleArray(nr);val ai=DoubleArray(nr)
            for(i in 0 until nr){val mid=phase+i*symbol+symbol/2;val l=mid-64;val r=mid+64;ar[i]=re[r]-re[l];ai[i]=im[r]-im[l]}
            val amp=DoubleArray(nr){hypot(ar[it],ai[it])};val sorted=amp.sortedArray();val high=sorted[(nr*8/10).coerceAtMost(nr-1)]
            if(high<2)continue
            val threshold=high*.22
            var x=0.0;var y=0.0;var count=0
            for(i in 1 until nr)if(amp[i]>=threshold&&amp[i-1]>=threshold){
                val dr=(ar[i]*ar[i-1]+ai[i]*ai[i-1])/(amp[i]*amp[i-1]);val di=(ai[i]*ar[i-1]-ar[i]*ai[i-1])/(amp[i]*amp[i-1])
                x+=dr*dr-di*di;y+=2*dr*di;count++
            }
            if(count<10)continue
            val quality=hypot(x,y)/count;if(quality<.72)continue
            val angle=atan2(y,x)/2;val co=cos(angle);val si=sin(angle);val offset=angle*31.25/(2*PI)
            var word=StringBuilder();val out=StringBuilder();var good=0;var bad=0;var zero=false
            for(i in 1 until nr){
                if(amp[i]<threshold||amp[i-1]<threshold){word.clear();zero=false;continue}
                val dr=ar[i]*ar[i-1]+ai[i]*ai[i-1];val di=ai[i]*ar[i-1]-ar[i]*ai[i-1]
                val bit=dr*co+di*si>0
                if(bit){if(zero&&word.isNotEmpty())word.append('0');zero=false;word.append('1')}
                else if(zero){if(word.isNotEmpty()){val ch=reverse[word.toString()];if(ch!=null&&(!ch.isISOControl()||ch=='\n'||ch=='\r')){out.append(ch);good++}else bad++;word.clear()}}
                else zero=true
                if(word.length>16){word.clear();bad++}
            }
            val score=quality*(good-2.0*bad).coerceAtLeast(0.0)
            if(good>=3&&score>bestScore){bestScore=score;best=Result(out.toString().trim(),quality,-offset)}
        }
        return best
    }
}
