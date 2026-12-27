package ro.radioiot.control

/** Merge only the inner 60% of each FFT, dropping its DC bin and avoiding filter edges. */
class RfSweep(val low:Long,val high:Long,val rate:Int){
    private val bins=FloatArray(1024){-160f}
    companion object{
        fun plan(low:Long,high:Long,rate:Int):List<Long>{
            require(low in 1000000..6000000000L && high in low+1..6000000000L && rate>=2000000 && high-low<=1000000000)
            val stride=(rate*.25).toLong();val centers=mutableListOf<Long>();var c=(low+stride/2).coerceAtMost(high)
            while(true){centers.add(c);if(c+stride/2>=high)break;c=(c+stride).coerceAtMost(high)}
            // A second half-window offset covers the excluded DC bins and fills overlap gaps.
            if(centers.size==1)centers.add((centers[0]-stride/4).coerceAtLeast(1000000))
            return centers
        }
    }
    fun add(center:Long,fft:FloatArray){require(fft.size==1024)
        for(i in 0..1023){val hz=low+(high-low)*i/1023.0;val index=((hz-center)/rate*1024+512).toInt()
            if(index in 205..819&&index !in 510..514)bins[i]=maxOf(bins[i],fft[index])
        }
    }
    /** Parts not measured yet are drawn at the lowest measured level, so that they do not stretch the scale. */
    fun frame():FloatArray{val low=bins.filter{it>-159f}.minOrNull()?:-160f;return FloatArray(bins.size){if(bins[it]>-159f)bins[it] else low}}
}
