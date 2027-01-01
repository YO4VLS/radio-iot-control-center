import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*
import kotlin.math.*

class HfPathAssessmentTest {
    @Test fun equatorControlsAndExplicitRadius() {
        val a=GeoPoint(0.0,0.0);val b=GeoPoint(0.0,4.0);val s=GeoPoint(0.0,2.0)
        val r=HfPathAssessment.assess(a,b,s,100.0)
        assertEquals(444.7803209341316,r.distanceKm,1e-8)
        assertEquals(2.0,r.modes[0].controls.single().midpoint.longitudeDeg,1e-9)
        assertEquals(0.0,r.modes[0].controls.single().separationKm,1e-8)
        assertTrue(r.modes[0].withinRadius)
        assertFalse(r.modes[1].withinRadius)
        assertEquals(111.1950802335329,r.modes[1].controls[0].separationKm,1e-8)
        assertEquals(listOf(1.0,3.0),r.modes[1].controls.map{round(it.midpoint.longitudeDeg*1e8)/1e8})
        assertTrue(HfPathAssessment.assess(b,a,s,112.0).modes[1].withinRadius)
    }
    @Test fun antimeridianAndInvalid() {
        val a=GeoPoint(0.0,179.0);val b=GeoPoint(0.0,-179.0)
        val r=HfPathAssessment.assess(a,b,GeoPoint(0.0,180.0),10.0)
        assertEquals(222.3901604670658,r.distanceKm,1e-8)
        assertEquals(180.0,abs(r.modes[0].controls.single().midpoint.longitudeDeg),1e-8)
        assertTrue(r.modes[0].withinRadius)
        for(p in listOf(GeoPoint(0.0,0.0),GeoPoint(0.0,180.0))){
            assertTrue(runCatching{HfPathAssessment.assess(GeoPoint(0.0,0.0),p,a,100.0)}.isFailure)
        }
    }
    @Test fun geographicSeriesWithholdsUnsupportedModes() {
        val text="RPLIONOTIME2\nSOURCE\tSynthetic station\nLICENCE\tSynthetic test only\nDAY\t2026-01-01\nSTATION\t0,2\nutc,frequency_mhz,virtual_height_km\n2026-01-01T00:00:00Z,5,300\n"
        val series=IonoSeriesReader.read(text.byteInputStream())
        assertEquals(GeoPoint(0.0,2.0),series.station)
        assertTrue(runCatching{HfSeries.calculate(series,500.0,0.0)}.isFailure)
        val result=HfSeries.calculateForPath(series,GeoPoint(0.0,0.0),GeoPoint(0.0,4.0),100.0,0.0)
        assertTrue(result.assessment!!.modes[0].withinRadius)
        assertFalse(result.assessment!!.modes[1].withinRadius)
        assertNotNull(result.epochs.first().modes[0].maximum)
        assertNull(result.epochs.first().modes[1].maximum)
        assertTrue(runCatching{IonoSeriesReader.read(text.replace("STATION\t0,2","STATION\t91,2").byteInputStream())}.isFailure)
        val signed=IonoSeriesReader.read(text.replace("STATION\t0,2","STATION\t-12.5,-179.9").byteInputStream())
        assertEquals(GeoPoint(-12.5,-179.9),signed.station)
    }
}
