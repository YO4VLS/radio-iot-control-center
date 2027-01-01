import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*

class FieldSurveyTest {
    @Test fun gate() {
        val g = Grid(GeoPoint(44.0,28.0),3000,500)
        val i = 3*g.side+g.half
        val p = g.point(i)
        val row = "1700000000000,APRS,DIRECT_RF,${p.latitudeDeg},${p.longitudeDeg},144800000,-90,8,true"
        val data = listOf(FieldSurvey.header,row,row.replace("-90","-98"),row.replace("true","false"),
            row.replace("DIRECT_RF","INTERNET_RELAY"),row.replace("144800000","433000000")).joinToString("\n")
        val v = FieldSurvey.compare(g,144800000L,List(g.side*g.side){ if (it==i) -95.0 else null },
            List(g.side*g.side){0L},FieldSurvey.csv(data.byteInputStream()))
        assertEquals(2,v.pairs.size)
        assertEquals(3,v.excluded.size)
        assertEquals(1.0,v.bias,0.0)
        assertEquals(4.0,v.mae,0.0)
        assertEquals(5.0,v.p90!!,0.0)
        assertTrue(runCatching { FieldSurvey.csv(data.replace("-90","NaN").byteInputStream()) }.isFailure)
    }
}
