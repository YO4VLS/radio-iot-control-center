package ro.radioiot.control
import kotlin.math.*

/** Conservative adaptive beacon policy for an explicitly started tracker.
 * Turn trigger is suppressed at low speed; uses monotonic elapsed time. */
object SmartBeacon{
    fun due(elapsedMs:Long,speedMps:Double?,heading:Double?,lastHeading:Double?,slowMinutes:Int):Boolean{
        val slow=slowMinutes.coerceIn(2,60)*60.0
        val speed=speedMps?.takeIf{it.isFinite()&&it>=0}?.times(3.6)?:0.0
        val interval=when{speed<8->slow;speed>=100->min(90.0,slow);else->(90*100/speed).coerceIn(min(90.0,slow),slow)}
        if(elapsedMs>=interval*1000)return true
        if(elapsedMs<60_000||speed<15||heading==null||lastHeading==null||!heading.isFinite()||!lastHeading.isFinite())return false
        val delta=abs(((heading-lastHeading+540)%360)-180)
        return delta>=min(120.0,30+400/speed)
    }
}
object AprsWx{
    data class Data(val temperatureC:Double?,val humidity:Double?,val pressureHpa:Double?,val windMps:Double?,val gustMps:Double?,val rainHourMm:Double?,val rain24Mm:Double?,
        /** Where the wind comes from; null when the station does not report it. */ val windDirection:Int?=null,val rainMidnightMm:Double?=null,val sunWm2:Int?=null,val note:String="")
    fun parse(p:AprsPacket):Data?{
        val pos=AprsProtocol.position(p)
        val payload=when{
            pos?.symbol=='_'->pos.comment
            p.info.startsWith("_")&&p.info.length>=9&&p.info.substring(1,9).all(Char::isDigit)->p.info.drop(9)
            else->return null
        }
        // Only a weather data prefix, not arbitrary comment numbers. Fields may be absent.
        var s=payload;var wind:Double?=null;var from:Int?=null
        val course=Regex("^([0-9.]{3})/([0-9.]{3})").find(s)
        if(course!=null){wind=course.groupValues[2].toIntOrNull()?.times(.44704);from=course.groupValues[1].toIntOrNull();s=s.drop(7)}
        val fields=mutableMapOf<Char,Int>()
        val width=mapOf('c' to 3,'s' to 3,'g' to 3,'t' to 3,'r' to 3,'p' to 3,'P' to 3,'h' to 2,'b' to 5,'L' to 3,'l' to 3)
        while(s.isNotEmpty()){
            val tag=s[0];val w=width[tag]?:break
            if(s.length<w+1)break
            val v=s.substring(1,w+1)
            if(v.any{!it.isDigit()&&it!='.'&&it!='-'})break
            v.toIntOrNull()?.let{fields[tag]=it};s=s.drop(w+1)
        }
        // Without a position c and s are the wind; after a position s means snow.
        if(pos==null){from=fields['c'];wind=fields['s']?.takeIf{it in 0..999}?.times(.44704)}
        val result=Data(fields['t']?.let{(it-32)*5/9.0}?.takeIf{it in -100.0..100.0},
            fields['h']?.takeIf{it in 0..99}?.let{if(it==0)100.0 else it.toDouble()},
            fields['b']?.div(10.0)?.takeIf{it in 100.0..1200.0},wind,fields['g']?.takeIf{it>=0}?.times(.44704),
            fields['r']?.takeIf{it>=0}?.times(.254),fields['p']?.takeIf{it>=0}?.times(.254),
            from?.takeIf{it in 1..360},fields['P']?.takeIf{it>=0}?.times(.254),fields['L']?.takeIf{it>=0}?:fields['l']?.takeIf{it>=0}?.plus(1000),AprsText.show(s).trim())
        return result.takeIf{it.windDirection!=null||it.temperatureC!=null||it.humidity!=null||it.pressureHpa!=null||it.windMps!=null||it.gustMps!=null||it.rainHourMm!=null||it.rain24Mm!=null}
    }
    fun readings(p:AprsPacket,at:Long):List<WeatherReading>{
        val d=parse(p)?:return emptyList()
        // Local reception time, not guaranteed sensor measurement time.
        val who=AprsMapPoint.label(p)
        val src="APRS WX (timp RX)"
        return listOfNotNull(
            d.temperatureC?.let{WeatherReading(src,who,"Temperatură",it,"°C",at)},
            d.humidity?.let{WeatherReading(src,who,"Umiditate",it,"%",at)},
            d.pressureHpa?.let{WeatherReading(src,who+" • nivelul mării","Presiune",it,"hPa",at)},
            d.windMps?.let{WeatherReading(src,who+" • mediu","Vânt",it,"m/s",at)},
            d.gustMps?.let{WeatherReading(src,who+" • rafală","Vânt",it,"m/s",at)},
            d.rainHourMm?.let{WeatherReading(src,who+" • 1h","Precipitații",it,"mm",at)},
            d.rain24Mm?.let{WeatherReading(src,who+" • 24h","Precipitații",it,"mm",at)}
        )
    }
    fun telemetry(info:String):String?{
        val m=Regex("^T#(\\d{3}|MIC),([0-9]{1,3}),([0-9]{1,3}),([0-9]{1,3}),([0-9]{1,3}),([0-9]{1,3}),([01]{8}).*$").matchEntire(info)?:return null
        val values=(2..6).map{m.groupValues[it].toInt()}
        if(values.any{it>255})return null
        return "T#${m.groupValues[1]} • A1…A5 "+values.joinToString("/")+" • D1…D8 "+m.groupValues[7]+" (brut, fără EQNS)"
    }
}
