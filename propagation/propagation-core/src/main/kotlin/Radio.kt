package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.*
import kotlin.math.*
import java.security.MessageDigest

object Radio : PropagationEngine {
    const val radius = 6371008.8
    private fun positive(x: Double) = x.also { require(it.isFinite() && it > 0) }
    fun dbm(w: Double) = 30 + 10 * log10(positive(w))
    fun dbi(dbd: Double) = dbd.also { require(it.isFinite()) } + 2.15
    fun fspl(hz: Long, m: Double) = 32.4478 + 20 * (log10(positive(hz.toDouble()) / 1e6) + log10(positive(m) / 1000))
    fun distance(a: GeoPoint, b: GeoPoint): Double {
        for (p in listOf(a,b)) {
            require(p.latitudeDeg in -90.0..90.0 && p.longitudeDeg in -180.0..180.0)
            p.horizontalAccuracyM?.let { require(it.isFinite() && it >= 0) }
        }
        val x = Math.toRadians(a.latitudeDeg)
        val y = Math.toRadians(b.latitudeDeg)
        val dl = Math.toRadians(Math.IEEEremainder(b.longitudeDeg-a.longitudeDeg,360.0))
        if (x == y && abs(a.latitudeDeg) == 90.0) return 0.0
        val h = sin((x-y)/2).pow(2) + cos(x)*cos(y)*sin(dl/2).pow(2)
        return 2*radius*asin(sqrt(h.coerceIn(0.0,1.0)))
    }
    fun fresnel(hz: Long, a: Double, b: Double) =
        sqrt(299792458.0/positive(hz.toDouble()) * positive(a)*positive(b)/(a+b))
    fun bulge(a: Double, b: Double, k: Double = 4.0/3) = positive(a)*positive(b)/(2*positive(k)*radius)
    fun eirp(s: RadioLinkSpec) = dbm(s.txPowerW) + s.tx.peakGainDbi - s.tx.feederLossDb

    override fun calculate(spec: RadioLinkSpec, options: ModelOptions, cancel: CancelToken): LinkResult {
        require(options == ModelOptions.FreeSpace)
        val digest = MessageDigest.getInstance("SHA-256").digest(spec.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        val origin = ModelProvenance(Model.FREE_SPACE,"0.1.0",null,null,null,digest)
        fun error(status: CellStatus) = LinkResult(status,null,null,null,listOf(status.name),origin)
        if (cancel.cancelled()) return error(CellStatus.CANCELLED)
        return try {
            with(spec) {
                for (t in listOf(tx,rx)) {
                    require(t.peakGainDbi.isFinite() && t.antennaProfileId == null)
                    require(t.azimuthDeg in 0.0..360.0 && t.elevationDeg in -90.0..90.0)
                    require(t.antennaHeightAglM >= 0 && t.antennaHeightAglM.isFinite())
                    require(t.feederLossDb >= 0 && t.feederLossDb.isFinite())
                }
                require(fadeMarginDb >= 0 && fadeMarginDb.isFinite() && additionalLossDb >= 0 && additionalLossDb.isFinite())
                val m = positive(distance(tx.point,rx.point))
                val loss = fspl(frequencyHz,m)
                val power = eirp(spec)-loss+rx.peakGainDbi-rx.feederLossDb-additionalLossDb
                val margin = rxSensitivityDbm?.let { power-it-fadeMarginDb }
                require(power.isFinite() && margin?.isFinite() != false)
                if (m < 10*299792458.0/frequencyHz) return error(CellStatus.OUTSIDE_MODEL)
                LinkResult(CellStatus.VALID,loss,power,margin,listOf("FAR_FIELD_ASSUMED","NO_TERRAIN"),origin)
            }
        } catch (_: IllegalArgumentException) { error(CellStatus.INVALID) }
    }
}
