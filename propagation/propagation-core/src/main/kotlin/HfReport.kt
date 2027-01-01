package ro.radioiot.propagation.core

import java.io.InputStream
import java.security.MessageDigest
import kotlin.math.abs

data class HfHour(val utc: Int, val mufMHz: Double, val snr: Int, val reliability: Double)
data class HfBand(val mhz: Double, val hours: List<HfHour>)
data class HfReport(val version: String, val month: Int, val year: Int, val ssn: Double,
                    val bands: List<HfBand>, val sha256: String)

// External VOACAP P2P text, one circuit and a full day. No model execution.
object HfReader {
    private val spaces = Regex("\\s+")
    private val decimal = Regex("-?[0-9]+(?:\\.[0-9]*)?")
    private fun number(s: String): Double {
        require(decimal.matches(s))
        return s.toDouble().also { require(it.isFinite()) }
    }

    fun read(input: InputStream): HfReport {
        val buf = ByteArray(512*1024+1)
        var size = 0
        while (size<buf.size) {
            val n = input.read(buf,size,buf.size-size)
            if (n<0) break
            require(n>0)
            size+=n
        }
        require(size in 1 until buf.size)
        val lines = buf.decodeToString(0,size,throwOnInvalidSequence=true).lineSequence()
            .filter { it.isNotBlank() }.onEach { require(it.length<=256) }.take(4097).toList()
        require(lines.size in 1..4096)
        fun card(name: String) = lines.single { it.trimStart().startsWith("$name ") }.trim().split(spaces)
        val version = lines.single { it.trim().startsWith("VOACAP   VERSION ") }.trim().split(spaces).last()
        require(version.matches(Regex("[0-9.]+[A-Z]?")))
        require(lines.last().trim().split(spaces)==listOf("*****END","OF","RUN*****","VOACAP",version))
        require(card("METHOD").drop(1)==listOf("30","0"))
        require(card("TIME").drop(1)==listOf("1","24","1","1"))
        card("CIRCUIT")
        val date = card("MONTH")
        require(date.size==3)
        val year = date[1].toInt()
        val month = number(date[2])
        require(year in 1..9999 && month in 1.0..12.0 && month==month.toInt().toDouble())
        val ssn = number(card("SUNSPOT").drop(1).single())
        require(ssn>=0)
        val frequencies = lines.single { it.startsWith(" FREQUENCY ") }.trimEnd()
        require(frequencies.length==66)
        fun field(row: String, i: Int) = row.substring(1+i*5,6+i*5).trim()
        val mhz = (2..12).map { number(field(frequencies,it)) }
        val active = mhz.indices.filter { mhz[it]!=0.0 }
        require(active.isNotEmpty() && active.map { mhz[it] }.distinct().size==active.size)
        require(active.all { mhz[it] in 2.0..30.0 })
        val hours = List(11) { mutableListOf<HfHour>() }
        val rows = lines.filter { it.trimEnd().substringAfterLast(' ') in setOf("FREQ","SNR","REL") }
        require(rows.size==72)
        for (h in 1..24) {
            val (freq,snr,rel) = rows.subList(3*h-3,3*h)
            require(freq.substring(66).trim()=="FREQ" && snr.substring(66).trim()=="SNR" && rel.substring(66).trim()=="REL")
            require(number(field(freq,0))==h.toDouble())
            val muf = number(field(freq,1))
            require(muf>0)
            // Column 1 is the moving MUF, not a requested frequency.
            for (i in mhz.indices) {
                val slot = i+2
                require(abs(number(field(freq,slot))-mhz[i])<=0.050001)
                val s = field(snr,slot)
                val r = field(rel,slot)
                if (mhz[i]==0.0) {
                    require(s=="-" && r=="-")
                    continue
                }
                val probability = number(r)
                require(probability in 0.0..1.0)
                hours[i].add(HfHour(h,muf,s.toInt(),probability))
            }
        }
        val hash = MessageDigest.getInstance("SHA-256").apply { update(buf,0,size) }
            .digest().joinToString("") { "%02x".format(it) }
        return HfReport(version,month.toInt(),year,ssn,active.map { HfBand(mhz[it],hours[it]) },hash)
    }
}
