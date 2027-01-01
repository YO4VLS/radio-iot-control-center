package ro.radioiot.propagation.itm

data class TlsOptions(
    val txAglM: Double, val rxAglM: Double, val permittivity: Double,
    val conductivitySm: Double, val refractivity: Double, val frequencyMHz: Double,
    val polarization: Int, val climate: Int, val timePct: Double,
    val locationPct: Double, val situationPct: Double, val variability: Int
)
data class Prediction(val code: Int, val flags: Long, val basicLossDb: Double?)

object Itm {
    init { System.loadLibrary("rpl_itm") }
    private external fun tls(settings: DoubleArray, profile: DoubleArray): DoubleArray

    /** Raw uniformly spaced elevations, including both endpoints. No curvature correction. */
    fun predict(options: TlsOptions, spacingM: Double, samplesM: DoubleArray): Prediction {
        require(samplesM.size in 3..10001)
        val profile = DoubleArray(samplesM.size+2)
        profile[0] = (samplesM.size-1).toDouble()
        profile[1] = spacingM
        samplesM.copyInto(profile,2)
        val x = with(options) {
            doubleArrayOf(txAglM,rxAglM,permittivity,conductivitySm,refractivity,
                frequencyMHz,polarization.toDouble(),climate.toDouble(),timePct,
                locationPct,situationPct,variability.toDouble())
        }
        val result = tls(x,profile)
        val code = result[0].toInt()
        return Prediction(code,result[1].toLong(),result[2].takeIf { code == 0 || code == 1 })
    }
}
