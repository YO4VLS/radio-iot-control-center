package ro.radioiot.propagation.itm

import android.app.Instrumentation
import android.os.Bundle
import kotlin.math.abs

class GoldenRunner : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }
    private fun rows(file: String) = context.assets.open(file).bufferedReader().use { it.readLines() }
    private fun parse(line: String) = line.split(',').map { it.trim().toDouble() }.toDoubleArray()

    override fun onStart() {
        val output = Bundle()
        try {
            val cases = rows("p2p.csv").drop(1).filter { it.isNotBlank() }
            val terrain = rows("pfls.csv").filter { it.isNotBlank() }
            check(cases.size==5 && terrain.size==5)
            val flags = longArrayOf(0,1024,0,0,1536)
            cases.forEachIndexed { i,line ->
                val x = parse(line)
                val p = parse(terrain[i])
                check(p[0]==(p.size-3).toDouble())
                val h = p.copyOfRange(2,p.size)
                val opts = TlsOptions(x[0],x[1],x[2],x[3],x[4],x[5],x[6].toInt(),x[7].toInt(),x[8],x[9],x[10],x[11].toInt())
                val result = Itm.predict(opts,p[1],h)
                output.putString("vector$i",result.toString())
                check(result.flags==flags[i] && result.code==(if (flags[i]==0L) 0 else 1))
                check(abs(requireNotNull(result.basicLossDb)-x[12]) <= 0.1)
                val invalid = Itm.predict(opts.copy(frequencyMHz=1.0),p[1],h)
                check(invalid.code==1009 && invalid.basicLossDb==null)
                check(runCatching { Itm.predict(opts,Double.NaN,h) }.exceptionOrNull() is IllegalArgumentException)
                h[0] = -32768.0
                check(runCatching { Itm.predict(opts,p[1],h) }.exceptionOrNull() is IllegalArgumentException)
            }
            output.putString("golden","NTIA_5_PASS")
            finish(-1,output)
        } catch (e: Throwable) {
            output.putString("error",e.stackTraceToString())
            finish(0,output)
        }
    }
}
