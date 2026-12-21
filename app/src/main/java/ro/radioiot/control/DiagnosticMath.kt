package ro.radioiot.control

import kotlin.math.*

/** Environmental values in SI units; Magnus approximation over liquid water. */
object DiagnosticMath {
    data class Humidity(val dewPoint:Double?,val saturationPa:Double,val vapourPa:Double,val absolute:Double,val mixing:Double)
    fun humidity(c:Double,rh:Double,hpa:Double):Humidity? {
        if(!c.isFinite()||!rh.isFinite()||!hpa.isFinite()||c !in -45.0..60.0||rh !in 0.0..100.0||hpa !in 300.0..1100.0)return null
        val g=17.62*c/(243.12+c)
        val es=611.2*exp(g);val e=es*rh/100.0;val p=hpa*100
        if(e>=p)return null
        val a=if(rh==0.0)null else ln(rh/100)+g
        return Humidity(a?.let{243.12*it/(17.62-it)},es,e,1000*e/(461.5*(273.15+c)),1000*.622*e/(p-e))
    }
    fun magnitude(x:Double,y:Double,z:Double)=sqrt(x*x+y*y+z*z)
    fun dbfs(sumSquares:Double,n:Int):Double? = if(n<=0||!sumSquares.isFinite()||sumSquares<0)null else 20*log10(max(1.0/32768,sqrt(sumSquares/n)/32768))
    fun rssiQuality(v:Int)=when{v>=-50->"Foarte puternic";v>=-67->"Bun";v>=-75->"Moderat";else->"Slab"}
    fun lteDistance(ta:Int):Double?=if(ta in 0..1282)ta*78.125 else null
    data class AccessPoint(val center:Int,val width:Int,val dbm:Int)
    /** Relative overlap score of 20 MHz candidates; NOT measured interference or throughput. */
    fun channels24(aps:List<AccessPoint>):List<Pair<Int,Double>> = listOf(1,6,11).map{ch->
        val f=2407+ch*5
        ch to aps.sumOf{a->val w=a.width.coerceAtLeast(20);val overlap=(min(f+10.0,a.center+w/2.0)-max(f-10.0,a.center-w/2.0)).coerceAtLeast(0.0)/20
            overlap*10.0.pow((a.dbm.coerceIn(-120,-10)+100)/10.0)}
    }.sortedWith(compareBy<Pair<Int,Double>>{it.second}.thenBy{it.first})
}
