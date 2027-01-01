package ro.radioiot.propagation.terrain

import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint

class CoverageContoursTest {
    private val g=Grid(GeoPoint(44.0,28.0),3000,500)
    private fun index(row:Int,col:Int)=row*g.side+col

    @Test fun oneCellAgainstKnownAndMissingNeighbors() {
        val row=g.half-3;val col=g.half
        val values=MutableList<Double?>(g.side*g.side){null}
        values[index(row,col)]=0.0
        values[index(row,col-1)]=-1.0
        val edges=CoverageContours.edges(g,values,0.0)
        assertEquals(4,edges.size)
        assertEquals(1,edges.count { it.kind==BoundaryKind.LOWER })
        assertEquals(3,edges.count { it.kind==BoundaryKind.LIMIT })
        values[index(row,col+1)]=5.0
        assertEquals(6,CoverageContours.edges(g,values,0.0).size)
    }
    @Test fun exclusionsAndEmpty() {
        val values=MutableList<Double?>(g.side*g.side){null}
        values[index(g.half,g.half)]=100.0
        values[0]=100.0
        assertTrue(CoverageContours.edges(g,values,0.0).isEmpty())
        assertTrue(CoverageContours.edges(g,List(values.size){-1.0},0.0).isEmpty())
        assertTrue(runCatching { CoverageContours.edges(g,values,Double.NaN) }.isFailure)
    }
    @Test fun antimeridianSplit() {
        for((a,b) in listOf(179.9 to -179.9,-179.9 to 179.9)) {
            val parts=CoverageContours.split(CoverageEdge(GeoPoint(10.0,a),GeoPoint(11.0,b),BoundaryKind.LOWER))
            assertEquals(2,parts.size)
            assertEquals(10.5,parts.first().second.latitudeDeg,1e-8)
            assertEquals(parts.first().second.longitudeDeg,-parts.last().first.longitudeDeg,0.0)
            assertTrue(parts.all { kotlin.math.abs(it.first.longitudeDeg-it.second.longitudeDeg)<=180 })
        }
    }
}
