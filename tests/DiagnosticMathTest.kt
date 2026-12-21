package ro.radioiot.control
import kotlin.math.abs
fun main(){
    val h=DiagnosticMath.humidity(20.0,50.0,1013.25)!!
    check(abs(h.dewPoint!!-9.26)<.15)
    check(abs(h.absolute-8.64)<.1)
    check(abs(h.vapourPa-1166)<5)
    check(abs(h.mixing-7.24)<.1)
    check(DiagnosticMath.humidity(0.0,100.0,1013.25)!!.absolute in 4.8..4.9)
    check(DiagnosticMath.humidity(20.0,0.0,1013.25)!!.dewPoint==null)
    check(DiagnosticMath.humidity(20.0,101.0,1013.25)==null)
    check(DiagnosticMath.humidity(Double.NaN,50.0,1013.25)==null)
    check(DiagnosticMath.lteDistance(3)==234.375)
    check(DiagnosticMath.lteDistance(Int.MAX_VALUE)==null)
    check(abs(DiagnosticMath.dbfs(32768.0*32768,1)!!)<.01)
    check(abs(DiagnosticMath.dbfs(16384.0*16384,1)!!+6.0206)<.01)
    check(DiagnosticMath.dbfs(0.0,1)!! < -90)
    check(DiagnosticMath.channels24(listOf(DiagnosticMath.AccessPoint(2412,20,-30))).first().first!=1)
    println("DiagnosticMathTest OK")
}
