import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*
import java.io.File

class RealDtmImportTest {
    @Test fun auditedPublicCrop() {
        val path=System.getenv("RPL_REAL_DTM")
        assumeTrue("Live QA only; no real data in ordinary deterministic tests",!path.isNullOrBlank())
        val p=File(requireNotNull(path))
        val tile=p.inputStream().use(UrbanDtm::read)
        assertEquals("NAVD88 (metres)",tile.datum)
        assertTrue(tile.source.contains("USGS 3DEP 1m"))
        assertTrue(tile.licence.contains("Public domain"))
        assertTrue(tile.nativeCellM in 1.0..1.01)
        val a=GeoPoint(tile.south+(tile.north-tile.south)*.4,tile.west+(tile.east-tile.west)*.4)
        val b=GeoPoint(tile.south+(tile.north-tile.south)*.6,tile.west+(tile.east-tile.west)*.6)
        val mosaic=UrbanDtmMosaic(listOf(tile),tile.datum)
        val h1=mosaic.elevation(a).elevationM
        val h2=mosaic.elevation(b).elevationM
        val valid= (0 until tile.rows).sumOf { row ->
            (0 until tile.cols).count { col ->
                tile.elevation(GeoPoint(tile.north-(row+.5)*tile.dy,tile.west+(col+.5)*tile.dx)).elevationM!=null
            }
        }
        assertTrue(valid>=.9*tile.rows*tile.cols)
        // Exercise terrain integration where both terminals have valid samples, without a
        // manufactured building or claiming that this predicts an actual RF observation.
        if(h1!=null && h2!=null) {
            val result=UrbanProfile.calculate(a,b,h1+10,h2+10,433000000,mosaic,null)
            assertFalse(result.gisProvided)
            assertTrue(result.sources.contains("DTM:"+tile.sha))
        }
    }
}
