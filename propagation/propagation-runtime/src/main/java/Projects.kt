package ro.radioiot.propagationlab

import org.json.JSONArray
import org.json.JSONObject
import ro.radioiot.propagation.runtime.PropagationRuntime
import ro.radioiot.propagation.ui.Measurements
import ro.radioiot.propagation.ui.Scenario
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import java.util.UUID

internal data class Project(val id: String,val name: String,val time: Long,val scenario: Scenario,val imported: Boolean=false)

internal class Projects(private val root: File) {
    companion object {
        private const val ENGINE = "NTIA-62168e686e8af4a234cf3f8067d80b543a5d52ef-TLS-grid-v1"
        private const val SIZE = 2*1024*1024
    }
    private fun file(id: String): File {
        require(UUID.fromString(id).toString()==id)
        return File(root,"$id.json")
    }
    fun ids(): List<String> = root.listFiles().orEmpty().filter { it.extension=="json" }
        .sortedByDescending { it.lastModified() }.map { it.nameWithoutExtension }

    fun save(title: String,s: Scenario): String {
        require(title.isNotBlank() && title.length<=60 && title.none { it.isISOControl() })
        require(s.terrain.isNotEmpty() && ids().size<24)
        val m=s.measurements
        require(m.values.size in 1..40401 && m.flags.size==m.values.size)
        val obj=JSONObject().put("schemaVersion",1).put("model","ITM_P2P").put("engine",ENGINE)
            .put("app",PropagationRuntime.VERSION).put("time",System.currentTimeMillis()).put("name",title)
            .put("link",JSONObject(s.link)).put("params",JSONObject(s.params))
            .put("map",s.map).put("terrain",JSONObject(s.terrain)).put("summary",s.summary)
            .put("unit",m.unit).put("values",JSONArray(m.values.map { it ?: JSONObject.NULL }))
            .put("flags",JSONArray(m.flags))
        return write(obj)
    }

    private fun write(obj: JSONObject): String {
        require(ids().size<24)
        val bytes=obj.toString().toByteArray()
        require(bytes.size<=SIZE)
        check(root.isDirectory || root.mkdirs())
        val id=UUID.randomUUID().toString()
        val tmp=File.createTempFile("project",".tmp",root)
        try {
            tmp.outputStream().use { it.write(bytes); it.fd.sync() }
            Files.move(tmp.toPath(),file(id).toPath(),StandardCopyOption.ATOMIC_MOVE)
        } finally { tmp.delete() }
        return id
    }

    private fun json(id: String): JSONObject {
        val src=file(id)
        require(src.length() in 1..SIZE.toLong())
        return checked(JSONObject(src.readText()))
    }
    private fun checked(obj: JSONObject): JSONObject {
        require(obj.get("schemaVersion")==1 && obj.getString("model")=="ITM_P2P" && obj.getString("engine")==ENGINE)
        return obj
    }
    fun label(id: String): String {
        val obj=json(id)
        return (if (obj.optBoolean("imported")) "[Import] " else "")+obj.getString("name")+" • "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(obj.getLong("time")))
    }
    fun load(id: String): Project = decode(id,json(id))

    fun export(id: String): ByteArray = encodeBackup(json(id).toString())

    fun importCopy(input: java.io.InputStream): String {
        val obj=checked(decodeBackup(input))
        val project=decode("",obj)
        validateTransfer(project)
        return write(obj.put("imported",true))
    }

    private fun decode(id: String,obj: JSONObject): Project {
        fun strings(key: String): Map<String,String> {
            val data=obj.getJSONObject(key)
            return data.keys().asSequence().associateWith { data.get(it) as String }
        }
        val raw=obj.getJSONArray("values")
        val flags=obj.getJSONArray("flags")
        require(raw.length() in 1..40401 && flags.length()==raw.length())
        val data=Measurements(obj.getString("unit"),
            List(raw.length()) { if (raw.isNull(it)) null else raw.getDouble(it).also { x->require(x.isFinite()) } },
            List(flags.length()) { flags.getLong(it) })
        return Project(id,obj.getString("name"),obj.getLong("time"),
            Scenario(strings("link"),strings("params"),obj.getBoolean("map"),strings("terrain"),data,obj.getString("summary")),obj.optBoolean("imported"))
    }
    fun delete(id: String) { check(file(id).delete()) }
}

internal fun compareProjects(a: Scenario,b: Scenario, onGrid: ((DoubleArray)->Unit)? = null): String {
    val first=a.measurements
    val second=b.measurements
    fun same(k: String) = a.link.getValue(k).toDouble()==b.link.getValue(k).toDouble()
    if (a.map!=b.map || a.params["direction"]!=b.params["direction"] || first.unit!=second.unit)
        return "Selectează același tip de calcul, sens și unitate."
    if (a.terrain!=b.terrain) return "Colecțiile HGT diferă. Recalculează cu aceleași dale."
    if (!same("txLat") || !same("txLon") || (!a.map && (!same("rxLat") || !same("rxLon"))))
        return "Pozițiile diferă. Selectează aceleași puncte."
    if (first.values.size!=second.values.size || (a.map && listOf("radius","step").any {
            a.params.getValue(it).toInt()!=b.params.getValue(it).toInt() }))
        return "Grile diferite. Folosește aceeași rază și același pas."
    val deltas=DoubleArray(first.values.size) { Double.NaN }
    var count=0
    var warned=0
    var sum=0.0
    var min=Double.POSITIVE_INFINITY
    var max=Double.NEGATIVE_INFINITY
    var positiveA=0
    var positiveB=0
    for (i in first.values.indices) {
        val x=first.values[i] ?: continue
        val y=second.values[i] ?: continue
        val delta=y-x
        require(delta.isFinite())
        deltas[i]=delta
        count++
        sum+=delta
        min=minOf(min,delta)
        max=maxOf(max,delta)
        if (x>=0) positiveA++
        if (y>=0) positiveB++
        if (first.flags[i]!=0L || second.flags[i]!=0L) warned++
    }
    if (count==0) return "Niciun punct valid comun."
    if (a.map) onGrid?.invoke(deltas)
    fun fmt(x: Double)=String.format(Locale.ROOT,"%+.2f",x)
    val metric=if (first.unit=="dBm") "Putere RX" else "Marjă"
    return buildString {
        append("$metric • B − A\n")
        if (a.map) {
            append("Medie ${fmt(sum/count)} dB • min ${fmt(min)} • max ${fmt(max)}\n")
            append("$count celule valide comune • $warned cu avertismente")
            if (first.unit=="dB") append("\nMarjă ≥0 dB • A $positiveA/$count • B $positiveB/$count")
        } else {
            append("${fmt(sum)} dB\nA ${fmt(first.values.first()!!)} dBm • B ${fmt(second.values.first()!!)} dBm")
            if (warned>0) append("\nExistă avertismente ITM.")
        }
    }
}
