import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*

class OverlapTest {
    @Test fun shifted() {
        val a = Grid(GeoPoint(44.0,28.0),5000,500)
        val middle = a.side*a.side/2
        val b = Grid(a.point(middle+1),4000,250)
        fun layer(grid:Grid,value:Double?) = MarginGrid(grid,List(grid.side*grid.side){value},List(grid.side*grid.side){0L})
        val outside = middle-10
        val common = middle+5
        val one = layer(a,0.0)
        val two = layer(b,2.0)
        val negative = layer(a,-1.0)
        val other = layer(b,-.01)
        val both = Overlap(listOf(one,two))
        assertEquals(2,both.count[common])
        assertEquals(-1,both.count[outside])
        assertEquals(-2,both.count[middle])
        assertEquals(1,Overlap(listOf(one,other)).count[common])
        assertEquals(0,Overlap(listOf(negative,other)).count[common])
        assertEquals(-1,Overlap(listOf(negative,other,layer(a,null))).count[common])
        assertEquals(2,Overlap(listOf(one,two,negative,other)).count[common])
    }
}
