package ro.radioiot.control
import kotlin.math.*

/** Manual alignment HF WEFAX from USB audio. Frequency modulation 1500 Hz black, 2300 Hz white.
 * The operator selects LPM, IOC and line start. Does not detect APT/phasing yet. */
object WeatherFax {
    data class Raster(val width:Int,val rows:Int,val pixels:IntArray)
    fun decode(p:ShortArray,rate:Int=48000,lpm:Int=120,ioc:Int=576,offsetMs:Double=0.0,ppm:Double=0.0,invert:Boolean=false):Raster{
        require(rate in 8000..96000&&lpm in listOf(60,90,120,240)&&ioc in listOf(288,576)&&offsetMs.isFinite()&&offsetMs>=0&&abs(ppm)<=5000)
        val line=rate*60.0/lpm*(1+ppm/1e6)
        val start=offsetMs*rate/1000;val rows=((p.size-start)/line).toInt().coerceIn(0,2000)
        require(rows>0){"Cel puțin o linie completă este necesară"}
        val width=(PI*ioc).roundToInt()
        val pixels=IntArray(width*rows)
        // Linear interpolation of positive crossings. Each period is a local tone estimate.
        var last=-1.0;var prev=-1.0;var search=start.toInt().coerceAtLeast(1)
        fun advance(at:Double){
            while(search<p.size&&last<at){
                val a=p[search-1].toInt();val b=p[search].toInt()
                if(a<0&&b>=0&&b>a){prev=last;last=search-1.0-a.toDouble()/(b-a)}
                search++
            }
        }
        for(r in 0 until rows){
            if(Thread.currentThread().isInterrupted)error("Anulat")
            for(x in 0 until width){
                val at=start+line*(r+(x+.5)/width)
                advance(at)
                val f=if(prev>=0&&last>prev&&abs(last-at)<rate/100.0)rate/(last-prev)else 1900.0
                var v=((f-1500)*255/800).roundToInt().coerceIn(0,255);if(invert)v=255-v
                pixels[r*width+x]=0xff000000.toInt() or (v shl 16) or (v shl 8) or v
            }
        }
        return Raster(width,rows,pixels)
    }
}
