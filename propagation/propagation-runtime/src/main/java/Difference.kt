package ro.radioiot.propagationlab

import android.graphics.Bitmap
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.Grid
import ro.radioiot.propagation.ui.Scenario
import java.util.Locale

internal class Difference(private val a: Scenario, private val b: Scenario, private val delta: DoubleArray) {
    val grid=Grid(GeoPoint(a.link.getValue("txLat").toDouble(),a.link.getValue("txLon").toDouble()),
        a.params.getValue("radius").toInt(),a.params.getValue("step").toInt())
    val legend="Nord sus • B − A • pas ${grid.stepM} m\nTurcoaz ≥ +3 dB • albastru > +0,5 dB\nAlb ±0,5 dB • portocaliu < −0,5 dB • roz ≤ −3 dB\nGri fără date comune • gol în afara domeniului"
    val image: Bitmap
    init {
        val colors=IntArray(delta.size) { i ->
            when {
                grid.range(i)<=1000 || grid.range(i)>grid.radiusM -> 0
                delta[i].isNaN() -> 0xff687483
                delta[i]>=3 -> 0xff2bd4b2
                delta[i]>0.5 -> 0xff478cec
                delta[i]<=-3 -> 0xffde497a
                delta[i]<-0.5 -> 0xfff5ac51
                else -> 0xffedf2fa
            }.toInt()
        }
        val side=grid.side*(800/grid.side)
        image=Bitmap.createScaledBitmap(Bitmap.createBitmap(colors,grid.side,grid.side,Bitmap.Config.ARGB_8888),side,side,false)
    }
    fun inspect(x: Float,y: Float): String {
        fun index(f: Float)=(f*grid.side).toInt().coerceIn(0,grid.side-1)
        val i=index(y)*grid.side+index(x)
        if (grid.range(i)<=1000 || grid.range(i)>grid.radiusM) return "În afara domeniului ITM"
        if (delta[i].isNaN()) return "Fără date comune"
        val p=grid.point(i)
        return String.format(Locale.ROOT,"%.5f°, %.5f° • B − A %+.2f dB\nA %.2f %s • B %.2f %s\nAvertismente A 0x%x • B 0x%x",
            p.latitudeDeg,p.longitudeDeg,delta[i],a.measurements.values[i],a.measurements.unit,
            b.measurements.values[i],b.measurements.unit,a.measurements.flags[i],b.measurements.flags[i])
    }
}
