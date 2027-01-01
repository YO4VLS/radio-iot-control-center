package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.*

object Maidenhead {
    fun center(locator:String):GeoPoint {
        val s = locator.trim().uppercase(java.util.Locale.ROOT)
        require(Regex("[A-R]{2}[0-9]{2}([A-X]{2})?").matches(s))
        fun axis(i:Int):Double {
            val sub = if (s.length==4) .5 else ((s[i+4]-'A')+.5)/24
            return 10*(s[i]-'A')+s[i+2].digitToInt()+sub
        }
        return GeoPoint(axis(1)-90,axis(0)*2-180)
    }
    fun locator(p:GeoPoint):String {
        require(p.latitudeDeg>=-90 && p.latitudeDeg<90 && p.longitudeDeg>=-180 && p.longitudeDeg<180)
        val x = ((p.longitudeDeg+180)*12).toInt().coerceAtMost(4319)
        val y = ((p.latitudeDeg+90)*24).toInt().coerceAtMost(4319)
        return "${'A'+x/240}${'A'+y/240}${x/24%10}${y/24%10}${'a'+x%24}${'a'+y%24}"
    }
}

object Planning {
    private fun positive(n:Double) = n.also { require(it.isFinite() && it>0) }
    fun coax(lengthM:Double,dbPer100M:Double):Double {
        require(lengthM>=0 && dbPer100M>=0)
        return (lengthM/100*dbPer100M).also { require(it.isFinite()) }
    }
    fun horizonM(a:Double,b:Double):Double {
        val r = Radio.radius*4/3
        fun arc(h:Double) = r*acos(r/(r+positive(h)))
        return arc(a)+arc(b)
    }
    data class Ground(val lossDb:Double,val crossoverM:Double,val friis:Boolean)
    fun twoRay(hz:Long,d:Double,tx:Double,rx:Double):Ground {
        require(hz>0 && positive(d)>=max(positive(tx),positive(rx)))
        val wavelength = 299792458.0/hz
        require(d>=3*wavelength)
        val cross = 4*PI*tx*rx/wavelength
        val loss = if (d<cross) Radio.fspl(hz,d) else 40*log10(d)-20*log10(tx*rx)
        require(loss.isFinite() && cross.isFinite())
        return Ground(loss,cross,d<cross)
    }
    // COST-231 Hata, small / medium city, C = 0 dB.
    fun cost231(mhz:Double,km:Double,baseM:Double,mobileM:Double):Double {
        require(mhz in 1500.0..2000.0 && km in 1.0..20.0)
        require(baseM in 30.0..200.0 && mobileM in 1.0..10.0)
        val f = log10(mhz)
        val b = log10(baseM)
        val mobile = (1.1*f-.7)*mobileM-1.56*f+.8
        return 46.3+33.9*f-13.82*b-mobile+(44.9-6.55*b)*log10(km)
    }
}
