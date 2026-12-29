package ro.radioiot.control

import android.content.Context
import org.json.JSONObject
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.*

/** Weather forecast, not an actual thermometer measurement. Missing values remain null. */
data class MetPoint(
    val time:Long,val temp:Double?,val humidity:Double?,val pressure:Double?,val wind:Double?,
    val direction:Double?,val gust:Double?,val cloud:Double?,val symbol:String,
    val precipitation:Double?,val precipHours:Int,val probability:Double?
)
data class MetData(val updated:Long,val points:List<MetPoint>)
data class MetDay(val date:LocalDate,val low:Double?,val high:Double?,val symbol:String,val precipitation:Double?,val coveredHours:Double)
object MetMath {
    /** Round to approx. kilometre resolution; not a precise phone address. */
    fun coords(lat:Double,lon:Double):Pair<String,String>{
        require(lat.isFinite()&&lon.isFinite()&&lat in -90.0..90.0&&lon in -180.0..180.0){"Coordonate invalide"}
        return String.format(Locale.US,"%.2f",lat) to String.format(Locale.US,"%.2f",lon)
    }
    fun nearest(points:List<MetPoint>,now:Long):MetPoint?=points.minByOrNull{abs(it.time-now)}
    fun upcoming(points:List<MetPoint>,now:Long,hours:Int)=points.filter{it.time>=now-1800000&&it.time<=now+hours*3600000L}
    /** Aggregate only nonoverlapping periods within each local calendar day. */
    fun days(points:List<MetPoint>,now:Long,zone:ZoneId):List<MetDay>{
        val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return points.sortedBy{it.time}.filter{it.time>=now-1800000}.groupBy{Instant.ofEpochMilli(it.time).atZone(zone).toLocalDate()}
            .filterKeys{!it.isBefore(today)}.entries.take(7).map{(date,items)->
                val temperatures=items.mapNotNull{it.temp}
                val noon=date.atTime(12,0).atZone(zone).toInstant().toEpochMilli()
                val representative=items.filter{it.symbol.isNotBlank()}.minByOrNull{abs(it.time-noon)}
                val start=date.atStartOfDay(zone).toInstant().toEpochMilli()
                val end=date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                var covered=0.0;var amount=0.0;var lastEnd=start
                for(p in items){val to=p.time+p.precipHours*3600000L
                    if(p.precipitation!=null&&p.precipHours>0&&p.time>=lastEnd&&p.time>=start&&to<=end){covered+=p.precipHours;amount+=p.precipitation;lastEnd=to}
                }
                MetDay(date,temperatures.minOrNull(),temperatures.maxOrNull(),representative?.symbol.orEmpty(),amount.takeIf{covered>0},covered)
            }
    }
    fun direction(degrees:Double?):String {
        if(degrees==null||!degrees.isFinite())return "—"
        val names=listOf("N","NE","E","SE","S","SV","V","NV")
        return names[((degrees/45+0.5).toInt()%8+8)%8]+" "+degrees.roundToInt()+"°"
    }
    fun label(symbol:String):String=when{
        symbol.startsWith("clearsky")->"Senin"
        symbol.startsWith("fair")->"Mai mult senin"
        symbol.startsWith("partlycloudy")->"Parțial noros"
        symbol.startsWith("cloudy")->"Noros"
        symbol.contains("thunder")->"Furtună cu descărcări"
        symbol.contains("sleet")->"Lapoviță"
        symbol.contains("snow")->"Ninsoare"
        symbol.contains("rainshowers")->"Averse de ploaie"
        symbol.contains("rain")->"Ploaie"
        symbol.startsWith("fog")->"Ceață"
        else->"Condiții indisponibile"
    }
}
object MetParser{
    fun parse(body:String):MetData{
        require(body.length<=3_000_000)
        val p=JSONObject(body).getJSONObject("properties");val meta=p.getJSONObject("meta")
        val units=meta.getJSONObject("units")
        require(units.optString("air_temperature")=="celsius"){"Unitate MET necunoscută"}
        val updated=Instant.parse(meta.getString("updated_at")).toEpochMilli()
        val a=p.getJSONArray("timeseries");require(a.length() in 1..500)
        val rows=ArrayList<MetPoint>()
        for(i in 0 until a.length()){
            val v=a.getJSONObject(i);val t=Instant.parse(v.getString("time")).toEpochMilli();val data=v.getJSONObject("data")
            val instant=data.getJSONObject("instant").getJSONObject("details")
            fun value(j:JSONObject?,key:String,low:Double,high:Double)=j?.optDouble(key)?.takeIf{it.isFinite()&&it in low..high}
            val nextTime=if(i+1<a.length())Instant.parse(a.getJSONObject(i+1).getString("time")).toEpochMilli() else t
            val periodHours=((nextTime-t)/3600000L).toInt().takeIf{it in listOf(1,6,12)&&nextTime-t==it*3600000L}?:0
            val exact=if(periodHours>0)data.optJSONObject("next_${periodHours}_hours") else null
            val summary=exact?:data.optJSONObject("next_1_hours")?:data.optJSONObject("next_6_hours")?:data.optJSONObject("next_12_hours")
            rows.add(MetPoint(t,value(instant,"air_temperature",-100.0,70.0),value(instant,"relative_humidity",0.0,100.0),
                value(instant,"air_pressure_at_sea_level",800.0,1200.0),value(instant,"wind_speed",0.0,150.0),
                value(instant,"wind_from_direction",0.0,360.0),value(instant,"wind_speed_of_gust",0.0,180.0),
                value(instant,"cloud_area_fraction",0.0,100.0),summary?.optJSONObject("summary")?.optString("symbol_code").orEmpty().take(80),
                value(exact?.optJSONObject("details"),"precipitation_amount",0.0,1000.0),periodHours,
                value(exact?.optJSONObject("details"),"probability_of_precipitation",0.0,100.0)))
        }
        require(rows.zipWithNext().all{it.first.time<it.second.time}&&rows.any{it.temp!=null}){"Seria meteo invalidă"}
        return MetData(updated,rows)
    }
}
/** Private, bounded per-location disk cache. Refresh obeys Expires and Last-Modified. */
object MetClient{
    data class Cache(val data:MetData,val retrieved:Long,val expires:Long,val label:String,val deprecated:Boolean)
    private data class Stored(val raw:String,val retrieved:Long,val expires:Long,val modified:String,val deprecated:Boolean)
    private const val endpoint="https://api.met.no/weatherapi/locationforecast/2.0/complete"
    private const val ua="RadioIoTControlCenter/0.20 (https://github.com/YO4VLS/radio-iot-control-center)"
    private fun file(c:Context,lat:String,lon:String)=File(c.cacheDir,"met-v2-${lat}_${lon}.json")
    private fun load(f:File):Stored?=runCatching{
        if(!f.isFile||f.length()>3_200_000)return null
        val j=JSONObject(f.readText());Stored(j.getString("raw"),j.getLong("retrieved"),j.getLong("expires"),j.optString("modified"),j.optBoolean("deprecated"))
    }.getOrNull()
    private fun save(f:File,s:Stored){
        val j=JSONObject().put("raw",s.raw).put("retrieved",s.retrieved).put("expires",s.expires).put("modified",s.modified).put("deprecated",s.deprecated)
        val tmp=File(f.parentFile,f.name+".tmp");tmp.outputStream().use{it.write(j.toString().toByteArray(Charsets.UTF_8));it.fd.sync()};check(tmp.renameTo(f))
        // Cache at most five distinct locations.
        f.parentFile?.listFiles()?.filter{it.name.startsWith("met-v2-")&&it.name.endsWith(".json")}?.sortedByDescending{it.lastModified()}?.drop(5)?.forEach{it.delete()}
    }
    private fun present(s:Stored,label:String)=Cache(MetParser.parse(s.raw),s.retrieved,s.expires,label,s.deprecated)
    fun cached(c:Context,lat:String,lon:String):Cache?=load(file(c,lat,lon))?.let{runCatching{present(it,"Cache local")}.getOrNull()}
    /** Background bookkeeping needs only the expiry of a still-valid file, not the hourly data. */
    fun validUntil(c: Context, lat: String, lon: String, now: Long): Long? {
        require(MetMath.coords(lat.toDouble(), lon.toDouble()) == (lat to lon))
        return load(file(c,lat,lon))?.expires?.takeIf { it > now }
    }
    @Synchronized fun fetch(c:Context,lat:String,lon:String):Cache{
        require(MetMath.coords(lat.toDouble(),lon.toDouble())==(lat to lon))
        val prefs = MetPlace.prefs(c)
        fun checkPlace() {
            val current = MetPlace.read(prefs)
            check(MetPlace.accepted(prefs) && current?.lat == lat && current.lon == lon) {
                "Locul prognozei sau acordul s-a schimbat"
            }
        }
        checkPlace()
        val f=file(c,lat,lon);val previous=load(f);val now=System.currentTimeMillis()
        if(previous!=null&&previous.expires>now)return present(previous,"Cache valabil")
        val throttle=c.getSharedPreferences("met-throttle",Context.MODE_PRIVATE)
        val retryAt=throttle.getLong("retry-at",0L)
        if(now<retryAt){val old=previous?.let{present(it,"Cache • așteaptă înainte de reîncercare")};return old?:error("Reîncearcă după "+DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(retryAt).atZone(ZoneId.systemDefault())))}
        throttle.edit().putLong("retry-at",now+60_000).apply()
        try{
            var url=URL("$endpoint?lat=$lat&lon=$lon")
            var attempts=0
            while(true){
                checkPlace()
                val conn=url.openConnection() as HttpsURLConnection
                try{
                    conn.connectTimeout=10000;conn.readTimeout=15000;conn.instanceFollowRedirects=false
                    conn.setRequestProperty("User-Agent",ua);conn.setRequestProperty("Accept","application/json")
                    conn.setRequestProperty("Accept-Encoding","gzip, deflate")
                    previous?.modified?.takeIf{it.isNotBlank()}?.let{conn.setRequestProperty("If-Modified-Since",it)}
                    val code=conn.responseCode
                    if(code in listOf(301,302,307,308)){
                        val next=URL(url,conn.getHeaderField("Location")?:error("Redirect fără adresă"))
                        require(++attempts<=2&&next.protocol=="https"&&next.host=="api.met.no"){"Redirect refuzat"};url=next;continue
                    }
                    val date=System.currentTimeMillis()
                    val exp=conn.getHeaderFieldDate("Expires",-1)
                    val expires=MetTiming.expires(date,exp,conn.getHeaderField("Cache-Control").orEmpty())
                    if(code==304&&previous!=null){
                        val s=previous.copy(retrieved=date,expires=expires);checkPlace();save(f,s);AppLog.event(c,"METEO","Prognoză confirmată de server, valabilă până la "+WeatherUpdates.time(expires,date));return present(s,"Cache reconfirmat MET")
                    }
                    if(code==429||code==503){
                        val retry=MetTiming.retry(date,conn.getHeaderField("Retry-After"))
                        throttle.edit().putLong("retry-at",retry).apply()
                    }
                    require(code==200||code==203){"MET HTTP $code"}
                    val raw=conn.inputStream.use{input->
                        val stream=when(conn.contentEncoding?.lowercase(Locale.ROOT)){"gzip"->GZIPInputStream(input);"deflate"->InflaterInputStream(input);else->input}
                        stream.use{ins->val out=ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=ins.read(b);if(n<0)break;require(out.size()+n<=2_800_000){"Răspuns MET prea mare"};out.write(b,0,n)};out.toString("UTF-8")}
                    }
                    val data=MetParser.parse(raw)
                    val s=Stored(raw,date,expires,conn.getHeaderField("Last-Modified").orEmpty(),code==203);checkPlace();save(f,s)
                    AppLog.event(c,"METEO","Prognoză descărcată: ${data.points.size} momente, valabilă până la "+WeatherUpdates.time(expires,date))
                    return Cache(data,date,expires,"Actualizat online",code==203)
                }finally{conn.disconnect()}
            }
        }catch(e:Exception){checkPlace();val why=WeatherUpdates.reason(e);AppLog.problem("METEO","Prognoza nu s-a putut descărca: $why");return previous?.let{present(it,"Cache vechi • $why")}?:throw java.io.IOException(why,e)}
    }
}
