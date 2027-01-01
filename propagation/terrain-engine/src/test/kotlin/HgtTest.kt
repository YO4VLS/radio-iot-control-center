import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.terrain.*
import java.nio.ByteBuffer

class HgtTest {
    @Test fun tiles() {
        for (n in listOf(1201,3601)) {
            val bytes = ByteBuffer.allocate(2*n*n).putShort(-10).putShort(10).putShort(-32768).array()
            val tile = Hgt.read("S01E179.hgt",bytes.inputStream())
            fun h(lon: Double) = tile.elevation(GeoPoint(0.0,lon)).elevationM
            assertEquals(-10.0,h(179.0)!!,0.0)
            assertEquals(0.0,h(179.0+0.5/(n-1))!!,1e-6)
            assertNull(h(179.0+1.5/(n-1)))
            assertEquals(0.0,h(-180.0)!!,0.0)
            assertNull(h(178.0))
            val line = profile(tile,GeoPoint(0.0,179.0),GeoPoint(0.0,180.0),10){false}
            assertEquals(11,line.size)
            assertEquals(-10.0,line.first().elevationM!!,0.0)
        }
    }
    @Test(expected=java.io.EOFException::class)
    fun truncated() { Hgt.read("N10E010.hgt",byteArrayOf(1).inputStream()) }
}
