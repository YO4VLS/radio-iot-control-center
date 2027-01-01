import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.MultiEdge
import kotlin.math.*

class MultiEdgeTest {
    private val hz=433000000L
    @Test fun noEdgesAndClearEdges() {
        assertEquals(0.0,MultiEdge.calculate(1000.0,30.0,30.0,hz,emptyList()).lossDb!!,0.0)
        assertEquals(0.0,MultiEdge.calculate(1000.0,30.0,30.0,hz,listOf(MultiEdge.Edge(500.0,5.0))).lossDb!!,0.0)
    }
    @Test fun grazingAndTwoIndependentEdges() {
        val single=MultiEdge.calculate(1000.0,30.0,30.0,hz,listOf(MultiEdge.Edge(500.0,30.0)))
        assertEquals(6.049, single.lossDb!!,.02)
        val r=MultiEdge.calculate(1000.0,30.0,30.0,hz,listOf(MultiEdge.Edge(300.0,40.0),MultiEdge.Edge(700.0,39.0)))
        assertEquals(MultiEdge.Status.OK,r.status)
        assertEquals(2,r.hits.size)
        assertEquals(300.0,r.hits[0].distanceM,0.0)
        // Independent formula in docs, includes 4/3 Earth curvature once.
        assertEquals(26.18295817846476, r.lossDb!!,1e-8)
        assertEquals(1,r.hits[1].depth)
        assertEquals(r.hits.sumOf{it.lossDb},r.lossDb!!,0.0)
        val rev=MultiEdge.calculate(1000.0,30.0,30.0,hz,listOf(MultiEdge.Edge(300.0,39.0),MultiEdge.Edge(700.0,40.0)))
        assertEquals(r.lossDb!!,rev.lossDb!!,1e-8)
    }
    @Test fun refuseSteepOrOversizedAndInvalidInput() {
        assertEquals(MultiEdge.Status.GEOMETRY,MultiEdge.calculate(100.0,10.0,10.0,hz,listOf(MultiEdge.Edge(1.0,50.0))).status)
        assertNull(MultiEdge.calculate(100.0,10.0,10.0,hz,listOf(MultiEdge.Edge(1.0,50.0))).lossDb)
        val many=(1..513).map{MultiEdge.Edge(it.toDouble(),20.0)}
        assertEquals(MultiEdge.Status.LIMIT,MultiEdge.calculate(1000.0,30.0,30.0,hz,many).status)
        assertTrue(runCatching{MultiEdge.calculate(100.0,10.0,10.0,hz,listOf(MultiEdge.Edge(0.0,30.0)))}.isFailure)
        assertTrue(runCatching{MultiEdge.calculate(100.0,10.0,10.0,hz,listOf(MultiEdge.Edge(30.0,Double.NaN)))}.isFailure)
    }
}
