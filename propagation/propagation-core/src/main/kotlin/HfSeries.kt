package ro.radioiot.propagation.core

import ro.radioiot.propagation.api.GeoPoint
import java.io.InputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI

/** One station/UTC day, with separate observed ordinary-wave traces. No interpolation
 * in time, no inference at missing times and no statistical solar/climate model. */
data class IonoEpoch(val utc:Instant,val samples:List<IonoSample>)
data class IonoSeries(val source:String,val licence:String,val day:LocalDate,
                      val epochs:List<IonoEpoch>,val sha256:String,val station:GeoPoint?=null)

object IonoSeriesReader {
    private const val LIMIT=1024*1024
    fun read(input:InputStream):IonoSeries {
        val buf=ByteArray(LIMIT+1);var size=0
        while(size<buf.size) {
            val n=input.read(buf,size,buf.size-size)
            if(n<0)break
            require(n>0);size+=n
        }
        require(size in 1..LIMIT)
        val lines=buf.decodeToString(0,size,throwOnInvalidSequence=true).replace("\r\n","\n").removeSuffix("\n").split('\n')
        require(lines.size in 6..49158 && lines[0] in listOf("RPLIONOTIME1","RPLIONOTIME2"))
        val located=lines[0]=="RPLIONOTIME2"
        val header=if(located)5 else 4
        require(lines.size>header+1 && lines[header]=="utc,frequency_mhz,virtual_height_km")
        fun field(i:Int,prefix:String,max:Int):String {
            require(lines[i].startsWith(prefix+"\t"))
            return lines[i].substring(prefix.length+1).also {
                require(it.isNotBlank() && it.length<=max && it.none { c->c.isISOControl() })
            }
        }
        val source=field(1,"SOURCE",160);val licence=field(2,"LICENCE",512)
        val dayText=field(3,"DAY",10)
        require(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").matches(dayText))
        val station=if(located) {
            val c=field(4,"STATION",64).split(',')
            val signed=Regex("-?[0-9]+(?:\\.[0-9]+)?")
            require(c.size==2 && c.all{signed.matches(it)})
            GeoPoint(c[0].toDouble(),c[1].toDouble()).also{
                require(it.latitudeDeg in -90.0..90.0 && it.longitudeDeg in -180.0..180.0)
            }
        } else null
        val day=LocalDate.parse(dayText)
        require(day.toString()==dayText)
        val timestamp=Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z")
        val decimal=Regex("[0-9]+(?:\\.[0-9]+)?")
        val epochs=mutableListOf<IonoEpoch>()
        var time:Instant?=null
        var points=mutableListOf<IonoSample>()
        fun finish() {
            if(time!=null) {
                HfLocal.validate(points)
                epochs.add(IonoEpoch(time!!,points.toList()))
                require(epochs.size<=96)
                points=mutableListOf()
            }
        }
        for(line in lines.drop(header+1)) {
            val c=line.split(',')
            require(c.size==3 && timestamp.matches(c[0]) && decimal.matches(c[1]) && decimal.matches(c[2]))
            val utc=Instant.parse(c[0])
            require(utc.toString()==c[0] && utc.atOffset(ZoneOffset.UTC).toLocalDate()==day)
            if(utc!=time) {
                require(time==null || utc.isAfter(time))
                finish();time=utc
            }
            require(points.size<512)
            val point=IonoSample(c[1].toDouble(),c[2].toDouble())
            require(point.frequencyMHz in .1..30.0 && point.virtualHeightKm in 70.0..1000.0 &&
                (points.isEmpty() || points.last().frequencyMHz<point.frequencyMHz))
            points.add(point)
        }
        finish()
        require(epochs.isNotEmpty())
        val hash=MessageDigest.getInstance("SHA-256").apply { update(buf,0,size) }.digest().joinToString("") { "%02x".format(it) }
        return IonoSeries(source,licence,day,epochs.toList(),hash,station)
    }
}

object HfSeries {
    data class EpochResult(val utc:Instant,val samples:Int,val modes:List<HfLocal.Mode>)
    data class Result(val day:LocalDate,val source:String,val licence:String,val sha256:String,
                      val distanceKm:Double,val minimumElevationDeg:Double,val epochs:List<EpochResult>,
                      val assessment:HfPathAssessment.Result?=null)
    fun calculateForPath(series:IonoSeries,tx:GeoPoint,rx:GeoPoint,radiusKm:Double,minimumElevationDeg:Double):Result {
        val assessment=HfPathAssessment.assess(tx,rx,requireNotNull(series.station),radiusKm)
        val base=calculateGeometry(series,assessment.distanceKm,minimumElevationDeg)
        val epochs=base.epochs.map{epoch->
            epoch.copy(modes=epoch.modes.map{mode->
                if(assessment.modes[mode.hops-1].withinRadius)mode else HfLocal.Mode(mode.hops,0,null)
            })
        }
        return base.copy(epochs=epochs,assessment=assessment)
    }
    fun calculate(series:IonoSeries,distanceKm:Double,minimumElevationDeg:Double):Result {
        require(series.station==null){"Use geographical path for RPLIONOTIME2"}
        return calculateGeometry(series,distanceKm,minimumElevationDeg)
    }
    private fun calculateGeometry(series:IonoSeries,distanceKm:Double,minimumElevationDeg:Double):Result {
        require(series.epochs.size in 1..96 && series.epochs.zipWithNext().all { (a,b)->a.utc<b.utc } &&
            series.epochs.all { it.utc.atOffset(ZoneOffset.UTC).toLocalDate()==series.day })
        require(distanceKm in 1.0..PI*6371.0088 && minimumElevationDeg in 0.0..89.9)
        val results=series.epochs.map { epoch ->
            if(Thread.currentThread().isInterrupted)throw java.util.concurrent.CancellationException()
            EpochResult(epoch.utc,epoch.samples.size,HfLocal.modes(distanceKm,epoch.samples,6,minimumElevationDeg))
        }
        return Result(series.day,series.source,series.licence,series.sha256,distanceKm,minimumElevationDeg,results)
    }
}
