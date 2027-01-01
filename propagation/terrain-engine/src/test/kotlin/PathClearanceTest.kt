import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.terrain.*

class PathClearanceTest {
    @Test fun obstruction() {
        val s = Section(doubleArrayOf(0.0,12.0,9.0,0.0),DoubleArray(4){10.0},
            doubleArrayOf(10.0,7.0,7.0,10.0),DoubleArray(4){13.0})
        val c = s.assess(3000.0)
        assertEquals(-2.0,c.losM,0.0)
        assertEquals(-40.0,c.fresnelPercent,.00001)
        assertEquals(1000.0,c.bottleneckM,.00001)
        assertEquals(15.0,c.raiseRxM,.00001)
    }
    @Test fun raiseToSixtyPercent() {
        val terrain = doubleArrayOf(0.0,5.0,13.0,1.0,0.0)
        fun checkAt(h:Double) = section(terrain,4000.0,433000000,10.0,h).assess(4000.0)
        val required = checkAt(2.0).raiseRxM
        assertTrue(required>0)
        assertEquals(60.0,checkAt(2.0+required).fresnelPercent,.000001)
    }
}
