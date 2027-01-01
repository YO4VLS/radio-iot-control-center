import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*
import java.io.File

class ClassifiedLazDtmTest {
    @Test fun realClass2PacketAndMissingCells() {
        val path=System.getenv("RPL_CLASSIFIED_DTM")
        val expectedPath=System.getenv("RPL_CLASSIFIED_EXPECTED")
        assumeTrue("Actual classified QA separate from deterministic suite",!path.isNullOrBlank() && !expectedPath.isNullOrBlank())
        val tile=File(requireNotNull(path)).inputStream().use(UrbanDtm::read)
        val lines=File(requireNotNull(expectedPath)).readLines()
        require(lines.size==13)
        val header=lines.first().split(',')
        assertEquals(5,header.size)
        assertEquals(header[0].toInt(),tile.cols)
        assertEquals(header[1].toInt(),tile.rows)
        assertEquals(header[3],tile.sha)
        assertEquals(header[4],tile.sourceSha)
        assertEquals(1.0,tile.nativeCellM,1e-10)
        assertTrue(tile.source.contains("NOAA"))
        assertTrue(tile.licence.contains("CC BY 4.0"))
        assertEquals("NAVD88 metres using GEOID18 (NOAA dataset metadata)",tile.datum)
        val mosaic=UrbanDtmMosaic(listOf(tile),tile.datum)
        var valid=0;var missing=0
        for(line in lines.drop(1)) {
            val (lat,lon,height)=line.split(',')
            val p=GeoPoint(lat.toDouble(),lon.toDouble())
            val result=mosaic.elevation(p)
            assertEquals(tile.datum,result.datum)
            if(height=="NODATA"){assertNull(result.elevationM);missing++}
            else {assertEquals(height.toDouble(),result.elevationM!!,1e-5);valid++}
        }
        assertEquals(6,valid);assertEquals(6,missing)
        var absent=0
        for(row in 0 until tile.rows)for(col in 0 until tile.cols){
            val p=GeoPoint(tile.north-(row+.5)*tile.dy,tile.west+(col+.5)*tile.dx)
            if(mosaic.elevation(p).elevationM==null)absent++
        }
        assertEquals(header[2].toInt(),absent)
        assertTrue(absent>0 && absent<tile.cols*tile.rows)
        val outside=GeoPoint(tile.north+tile.dy,(tile.west+tile.east)/2)
        assertNull(mosaic.elevation(outside).elevationM)
        // The runtime reads the exact packet and preserves voids; no RF accuracy claim.
    }
}
