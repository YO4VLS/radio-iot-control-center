package ro.radioiot.control

import kotlin.math.abs
fun main(){
    val hz="frequencies\r\n1000000\r\n2000000\r\nch>"
    val s11="data 0\r\n0 0\r\n0.5 0\r\nch>"
    check(InstrumentTrace.parse(hz,s11,0).values==listOf(1.0,3.0))
    check(abs(InstrumentTrace.parse(hz,s11,1).values[1]+6.020599913)<1e-8)
    check(InstrumentTrace.parse(hz,"data 2\n-88.2 0\n-45 0\nch>",3).values==listOf(-88.2,-45.0))
    check(runCatching{InstrumentTrace.parse(hz,"0 0",0)}.isFailure)
    check(runCatching{InstrumentTrace.parse("2000000\n1000000",s11,0)}.isFailure)
    check(runCatching{InstrumentTrace.parse(hz,"NaN 0\n0.5 0",0)}.isFailure)
    check(HackRfRx.le(0x12345678).contentEquals(byteArrayOf(0x78,0x56,0x34,0x12)))
    println("PASS: NanoVNA SWR/S11, tinySA trace, invalid data and HackRF byte order")
}
