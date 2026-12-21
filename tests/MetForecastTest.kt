package ro.radioiot.control
import java.time.*
fun main(){
    val zone=ZoneId.of("Europe/Bucharest");val day=LocalDate.of(2026,12,21)
    val start=day.atStartOfDay(zone).toInstant().toEpochMilli()
    fun point(hour:Int,temp:Double?,mm:Double?,period:Int)=MetPoint(start+hour*3600000L,temp,80.0,1012.0,3.0,90.0,null,50.0,"partlycloudy_day",mm,period,null)
    val p=listOf(point(0,4.0,0.2,1),point(1,3.0,0.4,1),point(2,2.0,0.0,6),point(8,10.0,1.2,6),point(14,8.0,1.0,6),point(20,5.0,2.0,6),point(26,3.0,.8,6))
    val d=MetMath.days(p,start,zone)
    check(d.size==2);check(d.first().low==2.0&&d.first().high==10.0)
    check(kotlin.math.abs(d.first().precipitation!!-2.8)<.001);check(d.first().coveredHours==20.0)
    check(MetMath.coords(44.483,28.650)==("44.48" to "28.65"));check(MetMath.nearest(p,start+2*3600000)==p[2])
    check(MetMath.label("heavysnowshowers_day")=="Ninsoare")
    println("MET: approximate coords, Romanian timezone, missing data and nonoverlapping precipitation aggregation OK")
}
