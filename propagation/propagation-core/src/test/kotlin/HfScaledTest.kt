import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*

class HfScaledTest {
    private val source="RPLHFSCALED1\nSOURCE\tSynthetic station\nLICENCE\tSynthetic only\nDAY\t2026-01-01\nSTATION\t44,28\nutc,fof2_mhz,m3000f2,quality\n2026-01-01T00:00:00Z,5.2,2.85,manual\n2026-01-01T06:00:00Z,4.1,,auto\n2026-01-01T12:00:00Z,,3.1,unknown\n"
    @Test fun referenceOnlyAndMissing() {
        val series=ScaledF2Reader.read(source.byteInputStream())
        assertEquals(3,series.rows.size)
        assertEquals(44.0,series.station.latitudeDeg,0.0)
        assertEquals(14.82,series.rows[0].muf3000MHz!!,1e-10)
        assertEquals(ScaledF2.Quality.MANUAL,series.rows[0].quality)
        assertNull(series.rows[1].muf3000MHz)
        assertNull(series.rows[2].muf3000MHz)
        assertEquals(64,series.sha256.length)
    }
    @Test fun rejectInvalid() {
        for(bad in listOf(
            source.replace("5.2,2.85","NaN,2.85"),source.replace("5.2,2.85","5.2,0.5"),
            source.replace("5.2,2.85",","),source.replace("5.2,2.85,manual","5.2,2.85,verified"),
            source.replace("T12:00:00Z","T00:00:00Z"),source.replace("2026-01-01T12","2026-01-02T12"),
            source.replace("STATION\t44,28","STATION\t91,28"),source.replace("LICENCE\tSynthetic only","LICENCE\t"),source+"\n"
        ))assertTrue(runCatching{ScaledF2Reader.read(bad.byteInputStream())}.isFailure)
    }
}
