package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import java.io.InputStream
import kotlin.math.*

data class FieldSample(val service:String,val observation:RfObservation)
data class Residual(val sample:FieldSample,val estimate:Double,val delta:Double,val offsetM:Double,val flags:Long)
data class Validation(val pairs:List<Residual>,val excluded:Map<String,Int>) {
    val bias get() = pairs.map { it.delta }.average()
    val mae get() = pairs.map { abs(it.delta) }.average()
    val p90 get() = pairs.map { abs(it.delta) }.sorted().getOrNull(ceil(.9*pairs.size).toInt()-1)
}

object FieldSurvey {
    const val header = "utc_ms,service,source,latitude,longitude,frequency_hz,rssi_dbm,snr_db,calibrated"
    fun csv(input:InputStream):List<FieldSample> {
        val buf = ByteArray(1048577)
        var size = 0
        while (size<buf.size) {
            val n = input.read(buf,size,buf.size-size)
            if (n<0) break
            require(n>0)
            size+=n
        }
        require(size<buf.size)
        val rows = buf.decodeToString(0,size,throwOnInvalidSequence=true).removePrefix("\uFEFF").lineSequence().iterator()
        require(rows.next()==header)
        val samples = mutableListOf<FieldSample>()
        for (row in rows) {
            if (row.isBlank()) continue
            require(row.length<=256 && samples.size<10000)
            val v = row.split(',')
            require(v.size==9 && v[1] in setOf("APRS","MeshCore","Meshtastic","SDR","Other"))
            fun number(i:Int) = v[i].toDouble().also { require(it.isFinite()) }
            val p = GeoPoint(number(3),number(4))
            Radio.distance(p,p)
            val utc = v[0].toLong()
            val hz = v[5].toLong()
            val rssi = if (v[6].isBlank()) null else number(6)
            val snr = if (v[7].isBlank()) null else number(7)
            require(utc>0 && hz>0 && (rssi!=null || snr!=null))
            samples.add(FieldSample(v[1],RfObservation(p,utc,hz,ObservationSource.valueOf(v[2]),
                rssi,snr,null,null,v[8].toBooleanStrict())))
        }
        require(samples.isNotEmpty())
        return samples
    }

    fun compare(grid:Grid,hz:Long,levels:List<Double?>,flags:List<Long>,samples:List<FieldSample>):Validation {
        require(levels.size==grid.side*grid.side && flags.size==levels.size)
        val excluded = linkedMapOf<String,Int>()
        val pairs = mutableListOf<Residual>()
        fun skip(key:String) { excluded[key] = (excluded[key] ?: 0)+1 }
        for (sample in samples) {
            val o = sample.observation
            val rssi = o.rssiDbm
            if (o.source!=ObservationSource.DIRECT_RF) { skip("source");continue }
            if (!o.calibrated || rssi==null) { skip("calibration");continue }
            if (o.frequencyHz!=hz) { skip("frequency");continue }
            val d = Radio.distance(grid.origin,o.point)
            if (d<=1000 || d>grid.radiusM) { skip("range");continue }
            val i = grid.sampleIndex(o.point)
            if (i==null) { skip("range");continue }
            val level = levels[i]
            if (level==null) { skip("data");continue }
            require((rssi-level).isFinite())
            pairs.add(Residual(sample,level,rssi-level,Radio.distance(grid.point(i),o.point),flags[i]))
        }
        return Validation(pairs,excluded)
    }
}
