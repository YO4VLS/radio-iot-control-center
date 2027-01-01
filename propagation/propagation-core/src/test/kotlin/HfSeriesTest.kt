import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*
import java.time.Instant

class HfSeriesTest {
    private val source="RPLIONOTIME1\nSOURCE\tSynthetic station\nLICENCE\tSynthetic test only\nDAY\t2026-01-01\nutc,frequency_mhz,virtual_height_km\n2026-01-01T00:00:00Z,4,250\n2026-01-01T00:00:00Z,5,300\n2026-01-01T12:15:00Z,6,350\n2026-01-01T23:59:59Z,5,300\n"
    @Test fun distinctObservationsAndNoSyntheticHours() {
        val series=IonoSeriesReader.read(source.byteInputStream())
        assertEquals(3,series.epochs.size)
        assertEquals(64,series.sha256.length)
        val result=HfSeries.calculate(series,1000.0,0.0)
        assertEquals(3,result.epochs.size)
        assertEquals(listOf(2,1,1),result.epochs.map{it.samples})
        assertEquals(Instant.parse("2026-01-01T12:15:00Z"),result.epochs[1].utc)
        assertEquals(9.2767811013423,result.epochs[0].modes.first().maximum!!.obliqueMHz,1e-10)
        assertEquals(result.epochs[0].modes.first().maximum!!.obliqueMHz,result.epochs[2].modes.first().maximum!!.obliqueMHz,1e-10)
        assertEquals(HfLocal.ray(1000.0,1,IonoSample(6.0,350.0))!!.obliqueMHz,result.epochs[1].modes.first().maximum!!.obliqueMHz,1e-10)
        assertNull(HfSeries.calculate(series,1000.0,89.0).epochs.first().modes.first().maximum)
    }
    @Test fun strictFormatAndTimes() {
        for(bad in listOf(
            source.replace("2026-01-01T23:59:59Z","2026-01-02T00:00:00Z"),
            source.replace("2026-01-01T23:59:59Z","2026-01-01T00:00:00Z"),
            source.replace("00:00:00Z,5,300","00:00:00Z,4,300"),
            source.replace("12:15:00Z,6,350","12:15:00Z,6,NaN"),
            source.replace("LICENCE\tSynthetic test only","LICENCE\t"),
            source.replace("2026-01-01T12:15:00Z","2026-01-01T12:15:00+00:00"),
            source+"\n")) {
            assertTrue(runCatching { IonoSeriesReader.read(bad.byteInputStream()) }.isFailure)
        }
    }
    @Test fun epochLimit() {
        val header=source.substringBefore("2026-01-01T00:00:00Z")
        val text=header+(0..96).joinToString("\n") { i ->
            "2026-01-01T%02d:%02d:00Z,5,300".format(java.util.Locale.ROOT,i/60,i%60)
        }
        assertTrue(runCatching { IonoSeriesReader.read(text.byteInputStream()) }.isFailure)
    }
}
