package ro.radioiot.propagation.api

data class ElevationSample(val elevationM: Double?, val datum: String, val source: String)
sealed interface ModelOptions { object FreeSpace : ModelOptions }
fun interface CancelToken { fun cancelled(): Boolean }
interface HostAdapter {
    fun sites(): List<RepeaterSpec>
    fun selectedPoint(): GeoPoint?
    fun observations(): List<RfObservation>
}

data class GeoPoint(val latitudeDeg: Double, val longitudeDeg: Double,
                    val horizontalAccuracyM: Double? = null)
data class Terminal(val point: GeoPoint, val antennaHeightAglM: Double,
                    val peakGainDbi: Double, val feederLossDb: Double,
                    val azimuthDeg: Double = 0.0, val elevationDeg: Double = 0.0,
                    val antennaProfileId: String? = null)
data class RadioLinkSpec(val tx: Terminal, val rx: Terminal, val frequencyHz: Long,
                         val txPowerW: Double, val rxSensitivityDbm: Double?,
                         val additionalLossDb: Double = 0.0,
                         val fadeMarginDb: Double = 0.0)
enum class Model { FREE_SPACE, TERRAIN_DIFFRACTION, ITM_P2P, VOACAP }
enum class CellStatus { VALID, MISSING_TERRAIN, OUTSIDE_MODEL, INVALID, CANCELLED, ENGINE_ERROR }
data class ModelProvenance(val model: Model, val engineVersion: String,
                           val upstreamCommit: String?, val datasetId: String?,
                           val datasetVersion: String?, val paramsDigest: String)
data class LinkResult(val status: CellStatus, val lossDb: Double?,
                      val rxDbm: Double?, val marginDb: Double?,
                      val warnings: List<String>, val provenance: ModelProvenance)
data class RepeaterSpec(val id: String, val site: GeoPoint,
                        val downlinkHz: Long?, val uplinkHz: Long?,
                        val txPowerW: Double?, val antennaAglM: Double?,
                        val rxSensitivityDbm: Double?, val source: String?,
                        val observedAtEpochMs: Long?)
enum class ObservationSource { DIRECT_RF, INTERNET_RELAY, REMOTE_RF_REPORT, USER_ENTERED, UNKNOWN }
data class RfObservation(val point: GeoPoint, val utcEpochMs: Long,
                         val frequencyHz: Long?, val source: ObservationSource,
                         val rssiDbm: Double?, val snrDb: Double?, val relativeDbfs: Double?,
                         val txId: String?, val calibrated: Boolean)
interface TerrainProvider { fun elevation(point: GeoPoint): ElevationSample }
// ElevationSample includes elevation nullable, vertical datum, quality/source.
interface PropagationEngine {
    // Execute off main thread, never emit RF. Cancellation cooperative.
    fun calculate(spec: RadioLinkSpec, options: ModelOptions, cancel: CancelToken): LinkResult
}
