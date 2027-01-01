import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*

class BalconyScanTest {
    private val rx = GeoPoint(0.0,0.0)
    private val b = Balcony(0.0,1.0,1.5,1.5,1.5,1.0,3.0,100.0)
    @Test fun visibility() {
        for (x in listOf(-.002,0.0,.002)) for (z in listOf(0.0,101.5,500.0)) {
            val tx = GeoPoint(.001,x)
            val scan = BalconyScan(b,rx,tx,z)
            assertEquals(b.sight(rx,tx,z).hit,scan.evaluate(scan.current).hit)
        }
        val rear = BalconyScan(b,rx,GeoPoint(-.001,0.0),100.0)
        assertNull(rear.best(.5))
        assertTrue(runCatching { rear.grid(0.0) }.isFailure)
    }
    @Test fun fixedTarget() {
        val scan = BalconyScan(b,rx,GeoPoint(.001,0.0),101.5)
        assertEquals(49,scan.grid(1.0).size)
        assertEquals(.5,scan.evaluate(scan.current).margin!!,.001)
        assertTrue(scan.best(1.0)!!.margin!!>.9)
        val side = BalconyScan(b,rx,GeoPoint(.001,.002),101.5)
        assertEquals(Balcony.Hit.RIGHT,side.evaluate(side.current).hit)
        assertEquals(Balcony.Hit.CLEAR,side.evaluate(side.current.copy(depth=.2)).hit)
        assertEquals(Balcony.Hit.CLEAR,side.evaluate(side.current.copy(left=.3)).hit)
    }
}
