import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Balcony
import ro.radioiot.propagation.core.Balcony.Hit

class BalconyTest {
    private val rx = GeoPoint(0.0,0.0)
    private val b = Balcony(0.0,1.0,1.0,2.0,1.5,1.0,2.5,100.0)
    private fun ray(x:Double,z:Double=101.5) = b.sight(rx,GeoPoint(.001,x),z)
    @Test fun angles() {
        assertEquals(315.0,b.start,1e-8)
        assertEquals(108.434949,b.sweep,1e-5)
        assertEquals(Hit.CLEAR,ray(0.0).hit)
        assertEquals(-26.565051,ray(0.0).low!!,.00001)
        assertEquals(45.0,ray(0.0).high!!,.00001)
        assertEquals(Hit.LEFT,ray(-.0015).hit)
        assertEquals(Hit.CLEAR,ray(.0015).hit)
        assertEquals(Hit.RIGHT,ray(.003).hit)
        assertEquals(Hit.BACK,b.sight(rx,GeoPoint(-.001,0.0),100.0).hit)
        assertEquals(Hit.CLEAR,b.copy(facing=359.0).sight(rx,GeoPoint(.001,0.0),101.5).hit)
    }
    @Test fun vertical() {
        assertEquals(Hit.SILL,ray(0.0,0.0).hit)
        assertEquals(Hit.CEILING,ray(0.0,300.0).hit)
        assertEquals(Hit.BEFORE,b.copy(depth=20.0).sight(rx,GeoPoint(.0001,0.0),101.5).hit)
        assertTrue(runCatching { b.copy(depth=0.0) }.isFailure)
        assertTrue(runCatching { b.copy(antenna=2.5) }.isFailure)
        assertTrue(runCatching { b.copy(sill=Double.NaN) }.isFailure)
    }
}
