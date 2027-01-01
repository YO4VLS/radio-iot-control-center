import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*

class FieldCalibrationTest {
    private val grid=Grid(GeoPoint(44.0,28.0),3000,500)
    private val cells=(0 until grid.side*grid.side).filter { grid.range(it) in 1250.0..2500.0 }
    private val levels=List<Double?>(grid.side*grid.side){ -100.0 }
    private val flags=List(grid.side*grid.side){0L}
    private fun observations(indices:List<Int>,corrections:List<Double>,flag:List<Long> = flags,extra:String=""):Validation {
        val csv=FieldSurvey.header+"\n"+indices.zip(corrections).mapIndexed { i,(index,delta) ->
            val p=grid.point(cells[index])
            "170000000${i.toString().padStart(4,'0')},SDR,DIRECT_RF,${p.latitudeDeg},${p.longitudeDeg},439000000,${-100.0+delta},8,true"
        }.joinToString("\n")+extra
        return FieldSurvey.compare(grid,439000000L,levels,flag,FieldSurvey.csv(csv.byteInputStream()))
    }
    @Test fun robustOffsetAndIndependentValidation() {
        val train=observations((0..4).toList()+List(7){0}, listOf(4.0,4.0,5.0,6.0,8.0)+List(7){20.0})
        // One heavily sampled cell has median 20; each of the five cells counts only once.
        val test=observations((5..9).toList(),listOf(4.0,5.0,6.0,7.0,8.0))
        val r=FieldCalibration.fit(grid,train,test)
        assertEquals(6.0,r.offsetDb,1e-9)
        assertEquals(5,r.trainingCells)
        assertEquals(12,r.trainingSamples)
        assertEquals(6.0,r.before.mae,1e-9)
        assertEquals(1.2,r.after.mae,1e-9)
        assertEquals(8.0,r.before.p90,1e-9)
        assertEquals(2.0,r.after.p90,1e-9)
        assertTrue(r.accepted)
        assertEquals(listOf(-94.0,null,null),FieldCalibration.corrected(r,listOf(-100.0,null,-100.0),listOf(0L,0L,1L)))
    }
    @Test fun refusesLeakageAndInsufficientCells() {
        val train=observations((0..4).toList(),List(5){6.0})
        val same=observations((4..8).toList(),List(5){6.0})
        assertTrue(runCatching { FieldCalibration.fit(grid,train,same) }.exceptionOrNull() is FieldCalibration.Overlapping)
        val warned=flags.toMutableList().apply { set(cells[5],1L) }
        val test=observations((5..9).toList(),List(5){6.0},warned)
        assertTrue(runCatching { FieldCalibration.fit(grid,train,test) }.exceptionOrNull() is FieldCalibration.Insufficient)
        val harm=FieldCalibration.fit(grid,train,observations((5..9).toList(),List(5){-3.0}))
        assertFalse(harm.accepted)
        assertTrue(runCatching { FieldCalibration.corrected(harm,levels,flags) }.isFailure)
    }
}
