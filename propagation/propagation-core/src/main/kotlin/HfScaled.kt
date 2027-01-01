package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Observed scaled parameters only. M(3000)F2 * foF2 is a standard 3000 km
 * single-hop reference, NOT a forecast or a value for an arbitrary route. */
data class ScaledF2(val utc:Instant,val foF2MHz:Double?,val m3000F2:Double?,val quality:Quality) {
    enum class Quality { MANUAL, AUTO, UNKNOWN }
    init {
        require(foF2MHz==null || foF2MHz in .1..30.0)
        require(m3000F2==null || m3000F2 in 1.0..10.0)
        require(foF2MHz!=null || m3000F2!=null)
    }
    val muf3000MHz get()=if(foF2MHz!=null && m3000F2!=null)foF2MHz*m3000F2 else null
}
data class ScaledF2Series(val source:String,val licence:String,val day:LocalDate,val station:GeoPoint,
                          val rows:List<ScaledF2>,val sha256:String)
object ScaledF2Reader {
    private const val LIMIT=128*1024
    fun read(input:InputStream):ScaledF2Series {
        val buf=ByteArray(LIMIT+1);var size=0
        while(size<buf.size) {
            val n=input.read(buf,size,buf.size-size)
            if(n<0)break
            require(n>0);size+=n
        }
        require(size in 1..LIMIT)
        val lines=buf.decodeToString(0,size,throwOnInvalidSequence=true).replace("\r\n","\n").removeSuffix("\n").split('\n')
        require(lines.size in 7..150 && lines[0]=="RPLHFSCALED1" &&
            lines[5]=="utc,fof2_mhz,m3000f2,quality")
        fun field(i:Int,prefix:String,max:Int):String {
            require(lines[i].startsWith(prefix+"\t"))
            return lines[i].substring(prefix.length+1).also{require(it.isNotBlank() && it.length<=max && it.none{c->c.isISOControl()})}
        }
        val source=field(1,"SOURCE",160);val licence=field(2,"LICENCE",512)
        val dayText=field(3,"DAY",10)
        require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(dayText))
        val day=LocalDate.parse(dayText)
        require(day.toString()==dayText)
        val signed=Regex("-?[0-9]+(?:\\.[0-9]+)?")
        val coords=field(4,"STATION",64).split(',')
        require(coords.size==2 && coords.all{signed.matches(it)})
        val station=GeoPoint(coords[0].toDouble(),coords[1].toDouble())
        require(station.latitudeDeg in -90.0..90.0 && station.longitudeDeg in -180.0..180.0)
        val time=Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
        val decimal=Regex("[0-9]+(?:\\.[0-9]+)?")
        fun parse(s:String):Double?=if(s.isEmpty())null else s.toDouble().also{require(decimal.matches(s) && it.isFinite())}
        val rows=lines.drop(6).map{line->
            val c=line.split(',')
            require(c.size==4 && time.matches(c[0]))
            val utc=Instant.parse(c[0])
            require(utc.toString()==c[0] && utc.atOffset(ZoneOffset.UTC).toLocalDate()==day)
            ScaledF2(utc,parse(c[1]),parse(c[2]),when(c[3]){
                "manual"->ScaledF2.Quality.MANUAL
                "auto"->ScaledF2.Quality.AUTO
                "unknown"->ScaledF2.Quality.UNKNOWN
                else->throw IllegalArgumentException("quality")
            })
        }
        require(rows.size in 1..144 && rows.zipWithNext().all{(a,b)->a.utc<b.utc})
        val hash=MessageDigest.getInstance("SHA-256").apply{update(buf,0,size)}.digest().joinToString(""){"%02x".format(it)}
        return ScaledF2Series(source,licence,day,station,rows,hash)
    }
}
