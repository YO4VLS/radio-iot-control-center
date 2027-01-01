import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*

class PlannerGridTest {
    @Test fun tapRoundTrip() {
        for (center in listOf(GeoPoint(44.17672,28.65076), GeoPoint(-30.0,179.99))) {
            val grid = Grid(center,50000,500)
            for (i in 0..10) for (j in 0..10) {
                val x = i/10.0
                val y = j/10.0
                val (u,v) = grid.project(grid.unproject(x,y))
                assertEquals(x,u,1e-9)
                assertEquals(y,v,1e-9)
            }
            assertTrue(runCatching { grid.unproject(-.1,.5) }.isFailure)
        }
    }
}
