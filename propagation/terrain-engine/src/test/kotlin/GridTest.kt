import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio
import ro.radioiot.propagation.terrain.*

class GridTest {
    private val grid = Grid(GeoPoint(0.0,179.999),2000,1000)
    @Test fun geodesic() {
        assertTrue(grid.point(2).latitudeDeg>0)
        assertTrue(grid.point(14).longitudeDeg<0)
        val points = mutableSetOf<Int>()
        grid.visit({false},{_,total->assertEquals(8,total)}) { i,p ->
            assertEquals(grid.range(i),Radio.distance(grid.origin,p),1e-5)
            points += i
        }
        assertEquals(setOf(2,6,8,10,14,16,18,22),points)
    }
    @Test(expected=java.util.concurrent.CancellationException::class)
    fun cancel() { grid.visit({true},{_,_->}) { _,_->fail() } }
    @Test fun ridge() {
        val heights = doubleArrayOf(0.0,0.0,0.0)
        val flat = section(heights,10000.0,145000000,50.0,50.0)
        assertEquals(5.39,flat.clearanceM,0.02)
        assertEquals(0.0,heights[1],0.0)
        heights[1] = 10.0
        assertTrue(section(heights,10000.0,145000000,50.0,50.0).clearanceM<0)
    }
    @Test fun projectedCenters() {
        for (center in listOf(GeoPoint(44.0,28.0),GeoPoint(-55.0,-179.999),GeoPoint(89.98,60.0))) {
            val g = Grid(center,5050,500)
            for (i in 0 until g.side*g.side) {
                val (x,y) = g.project(g.point(i))
                assertEquals((i%g.side+0.5)/g.side,x,1e-6)
                assertEquals((i/g.side+0.5)/g.side,y,1e-6)
            }
        }
    }
}
