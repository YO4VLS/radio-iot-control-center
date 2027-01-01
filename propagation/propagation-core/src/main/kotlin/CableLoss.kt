package ro.radioiot.propagation.core

import kotlin.math.*

/** Attenuation at 20-25 °C as printed by the makers. Between two printed points the loss follows a power of the frequency;
 * outside them there is no value. Connectors, age and water add to it. */
enum class CableLoss(val label: String, val source: String, private vararg val points: Pair<Double,Double>) {
    RG58("RG-58 C/U","Lapp 2170000, nominal",50.0 to 12.0,100.0 to 17.0,200.0 to 24.0,400.0 to 33.0,1000.0 to 55.0),
    RG213("RG-213/U","SSB-Electronic, valori maxime",50.0 to 3.9,100.0 to 7.5,400.0 to 15.7,1000.0 to 29.5),
    LMR400("LMR-400","Times Microwave, tipic",30.0 to 2.2,50.0 to 2.9,150.0 to 5.0,220.0 to 6.1,450.0 to 8.9,900.0 to 12.8,1500.0 to 16.8,2000.0 to 19.6),
    ECOFLEX10("Ecoflex 10","SSB-Electronic / WiMo, tipic",144.0 to 4.66,432.0 to 8.46,1296.0 to 15.68);

    /** dB per 100 m, or null when the maker's table does not reach this frequency (1% tolerance at its ends). */
    fun per100m(hz: Long): Double? {
        val f = hz/1e6
        if (f < points.first().first*.99 || f > points.last().first*1.01) return null
        val i = points.indexOfFirst { it.first>=f }.let { if (it<0) points.lastIndex else it }.coerceAtLeast(1)
        val (f0,a0) = points[i-1]
        val (f1,a1) = points[i]
        return a0*(f/f0).pow(ln(a1/a0)/ln(f1/f0))
    }
    fun lossDb(hz: Long, lengthM: Double): Double? = per100m(hz)?.let { Planning.coax(lengthM,it) }
}
