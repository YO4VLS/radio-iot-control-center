package ro.radioiot.propagationlab

import android.util.JsonReader
import android.util.JsonToken
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONObject
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Pattern
import ro.radioiot.propagation.terrain.Grid

private const val LIMIT = 2*1024*1024
private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256")
    .digest(bytes).joinToString("") { "%02x".format(it) }

internal fun encodeBackup(payload: String): ByteArray {
    val body=payload.toByteArray()
    require(body.size<=LIMIT)
    return JSONObject().put("format","rpl-itm-v1").put("sha256",digest(body))
        .put("project",payload).toString().toByteArray()
}

// Reject duplicate keys, oversized arrays and deep nesting before building a JSON tree.
private fun checkedJson(text: String): JSONObject {
    JsonReader(text.reader()).use { reader ->
        var budget=82000
        fun consume(depth: Int) {
            require(depth<=3 && --budget>=0)
            when(reader.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val keys=mutableSetOf<String>()
                    reader.beginObject()
                    while(reader.hasNext()) {
                        val key=reader.nextName()
                        require(key.length<=64 && keys.size<100 && keys.add(key))
                        consume(depth+1)
                    }
                    reader.endObject()
                }
                JsonToken.BEGIN_ARRAY -> {
                    reader.beginArray()
                    var n=0
                    while(reader.hasNext()) {
                        require(++n<=40401)
                        consume(depth+1)
                    }
                    reader.endArray()
                }
                JsonToken.NUMBER -> require(reader.nextDouble().isFinite())
                JsonToken.NULL -> reader.nextNull()
                JsonToken.STRING -> reader.nextString()
                JsonToken.BOOLEAN -> reader.nextBoolean()
                else -> error("Invalid JSON")
            }
        }
        consume(0)
        require(reader.peek()==JsonToken.END_DOCUMENT)
    }
    return JSONObject(text)
}

internal fun decodeBackup(input: InputStream): JSONObject {
    val buf=ByteArray(2*LIMIT+1)
    var n=0
    while(n<buf.size) {
        val got=input.read(buf,n,buf.size-n)
        if(got<0) break
        require(got>0)
        n+=got
    }
    require(n<buf.size)
    val envelope=checkedJson(buf.decodeToString(0,n,throwOnInvalidSequence=true))
    require(envelope.get("format")=="rpl-itm-v1")
    val payload=envelope.get("project") as String
    val bytes=payload.toByteArray()
    require(bytes.size<=LIMIT && digest(bytes)==envelope.get("sha256"))
    return checkedJson(payload)
}

internal fun validateTransfer(p: Project) {
    val s=p.scenario
    val m=s.measurements
    require(p.name.isNotBlank() && p.name.length<=60 && p.name.none { it.isISOControl() })
    require(s.summary.length<=4096 && s.terrain.size in 1..64)
    val hash=Regex("[0-9a-f]{64}")
    val hgt=Regex("[NS][0-9]{2}[EW][0-9]{3}[.]HGT")
    require(s.terrain.all { hgt.matches(it.key) && hash.matches(it.value) })
    val fields=setOf("frequencyHz","txPowerW","additionalLossDb","fadeMarginDb","rxSensitivityDbm",
        "txLat","txLon","txAglM","txGainDbi","txLossDb","rxLat","rxLon","rxAglM","rxGainDbi","rxLossDb")
    require(s.link.keys==fields)
    val direction=s.params.getValue("direction")
    require(direction in setOf("up","down","both") && (s.map || direction=="down"))
    val slots=listOf("downTx","downRx","returnTx","returnRx")
    for (key in slots) {
        val csv=s.params[key+"Csv"] ?: continue
        Pattern.csv(csv)
        require(s.params.getValue(key+"Hz").toLong()>0)
    }
    require(s.params.keys.containsAll(listOf("eps","sigma","n","pol","climate","time","location","situation","mode")))
    for ((key,v) in s.link + s.params) {
        if (key=="direction" || slots.any { key==it+"Csv" }) continue
        require(v.length<=80 && (v.isBlank() || v.toDouble().isFinite()))
    }
    fun point(prefix: String): GeoPoint {
        val lat=s.link.getValue(prefix+"Lat").toDouble()
        val lon=s.link.getValue(prefix+"Lon").toDouble()
        require(lat in -90.0..90.0 && lon in -180.0..180.0)
        return GeoPoint(lat,lon)
    }
    val roofKeys=listOf("roofGroundM","roofBuildingM","roofMastM","roofSurfaceM")
    if(roofKeys.any { it in s.params }) {
        require(s.map && roofKeys.all { it in s.params })
        val roof=ro.radioiot.propagation.core.SiteHeight.Roof(
            s.params.getValue(roofKeys[0]).toDouble(),s.params.getValue(roofKeys[1]).toDouble(),
            s.params.getValue(roofKeys[2]).toDouble(),s.params.getValue(roofKeys[3]).toDouble())
        require(roof.usableByItm && kotlin.math.abs(roof.modelAglM-s.link.getValue("txAglM").toDouble())<1e-8)
    }
    val tx=point("tx")
    if (s.map) {
        val grid=Grid(tx,s.params.getValue("radius").toInt(),s.params.getValue("step").toInt())
        require(grid.side*grid.side==m.values.size)
        val threshold=if(direction=="up") s.params["uprxSensitivityDbm"] else s.link["rxSensitivityDbm"]
        require(m.unit==if(threshold.isNullOrBlank()) "dBm" else "dB")
        if (direction=="both") require(m.unit=="dB" && !s.params["uprxSensitivityDbm"].isNullOrBlank())
        for (i in m.values.indices) if (m.values[i]!=null)
            require(grid.range(i)>1000 && grid.range(i)<=grid.radiusM)
    } else {
        point("rx")
        require(m.values.size==1 && m.values.first()!=null && m.unit=="dBm")
    }
    ro.radioiot.propagation.core.Catalog.validate(s.link,s.params,s.map)
    require(m.flags.all { it in 0L..32767L })
    require(m.values.all { it==null || kotlin.math.abs(it)<1e9 })
}
