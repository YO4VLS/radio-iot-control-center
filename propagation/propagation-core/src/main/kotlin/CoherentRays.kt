package ro.radioiot.propagation.core

import kotlin.math.*

/** Narrowband, same-source, modeled-ray-only superposition. All gains are
 * assumed common and direction-independent within the selected ray set.
 * Never a coverage model and never added to ITM. No statistical channel claim. */
object CoherentRays {
    private const val C=299792458.0
    data class Ray(val pathM:Double,val transfer:PolarizedReflection.Complex) {
        init { require(pathM in 10.0..2000.0 && transfer.power<=1.0+1e-10) }
    }
    data class Component(val delayNs:Double,val amplitude:Double,val powerGainDb:Double?,val relativePhaseDeg:Double?)
    data class Result(val hz:Long,val wavelengthM:Double,val components:List<Component>,
                      val incoherentGainDb:Double,val nominalGainDb:Double?,val minimumGainDb:Double?,val maximumGainDb:Double,
                      val delaySpanNs:Double,val rmsDelayNs:Double) {
        /** Input is a declared bound on relative path error, not known accuracy.
         * Suppress displayed nominal phase where geometry error > lambda/16. */
        fun nominalIfPrecise(relativeErrorM:Double?):Double? {
            if(relativeErrorM==null || !relativeErrorM.isFinite() || relativeErrorM<0 || relativeErrorM>wavelengthM/16)return null
            return nominalGainDb
        }
    }
    fun calculate(hz:Long,rays:List<Ray>):Result? {
        require(hz in 20000000L..2000000000L && rays.size in 2..100)
        val wavelength=C/hz
        val first=rays.minOf{it.pathM}
        val values=rays.map{ray->
            val dt=(ray.pathM-first)/C*1e9
            val spread=10.0.pow(-Radio.fspl(hz,ray.pathM)/20)
            // Phase only relative to the shortest modeled ray. This removes a
            // common rotation without changing power; reduce modulo a cycle.
            val phase=-2*PI*Math.IEEEremainder((ray.pathM-first)/wavelength,1.0)
            val h=ray.transfer*PolarizedReflection.Complex(cos(phase),sin(phase))*spread
            dt to h
        }
        val scale=values.maxOf{it.second.magnitude}
        if(scale==0.0)return null
        val normal=values.map{(delay,h)-> delay to (h*(1/scale))}
        val a=normal.map{it.second.magnitude}
        val p=a.map{it*it}
        val sumA=a.sum();val sumP=p.sum()
        val mean=normal.indices.sumOf{normal[it].first*p[it]}/sumP
        val rms=sqrt(normal.indices.sumOf{(normal[it].first-mean).pow(2)*p[it]}/sumP)
        val vector=normal.fold(PolarizedReflection.Complex.ZERO){acc,x->acc+x.second}
        val minA=max(0.0,2*a.maxOrNull()!!-sumA)
        val base=20*log10(scale)
        // Finite precision: report no finite dB for an exact or numerical null.
        fun amplitudeDb(x:Double):Double?=if(x>sumA*1e-12)base+20*log10(x)else null
        val components=values.mapIndexed{i,(delay,h)->
            Component(delay,h.magnitude,amplitudeDb(a[i]),h.phaseDeg?.takeIf{a[i]>sumA*1e-12})
        }
        return Result(hz,wavelength,components,base+10*log10(sumP),amplitudeDb(vector.magnitude),
            amplitudeDb(minA),base+20*log10(sumA),values.maxOf{it.first}-values.minOf{it.first},rms)
    }
}
