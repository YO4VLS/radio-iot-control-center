import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*

class UrbanTest {
    @Test fun median() {
        for ((f,l) in listOf(433.0 to 118.11942,868.0 to 125.99339,900.0 to 126.40329))
            assertEquals(l,Hata.medianLoss(f,1.0,30.0,1.5,Hata.Area.CITY),.0001)
        for (f in listOf(125.0,144.8,1501.0))
            assertTrue(runCatching { Hata.medianLoss(f,1.0,30.0,1.5,Hata.Area.CITY) }.isFailure)
        assertTrue(runCatching { Hata.medianLoss(433.0,.9,30.0,1.5,Hata.Area.OPEN) }.isFailure)
    }
    @Test fun courtyard() {
        val tx = GeoPoint(0.0,0.0)
        val rx = GeoPoint(0.0,.01)
        fun ring(a:Double,b:Double) = listOf(GeoPoint(-.001,a),GeoPoint(.001,a),GeoPoint(.001,b),GeoPoint(-.001,b),GeoPoint(-.001,a))
        val block = Obstacle(listOf(ring(.002,.008),ring(.004,.006)),false,0.0,15.0)
        fun hit(z:Double,w:Double=z,o:Obstacle=block) = DirectRay.trace(tx,rx,z,w,listOf(o,o))
        assertEquals(444.78,hit(10.0).intersectM,.01)
        assertEquals(0.0,hit(20.0).intersectM,.01)
        assertEquals(222.39,hit(5.0,25.0).intersectM,.01)
        assertEquals(444.78,hit(5.0,o=block.copy(top=null)).unknownM,.01)
    }
}
