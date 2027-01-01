import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*

class HfLocalTest {
    private val trace="RPLIONO1\nSOURCE\tSynthetic trace, not an observation\nUTC\t2026-01-01T12:00:00Z\nfrequency_mhz,virtual_height_km\n4,250\n5,300\n6,450\n"
    @Test fun verticalTraceParsing() {
        val t=IonoTraceReader.read(trace.byteInputStream())
        assertEquals(3,t.samples.size)
        assertEquals(300.0,t.samples[1].virtualHeightKm,0.0)
        assertEquals(64,t.sha256.length)
        for(bad in listOf(trace.replace("5,300","4,300"),trace.replace("5,300","5,NaN"),
            trace.replace("5,300","5,30"),trace.replace("2026-01-01","2026-02-31"),
            trace.replace("Z\n","+02:00\n"),trace+"\n",trace.replace("4,250","4,250,1"))) {
            assertTrue(runCatching{IonoTraceReader.read(bad.byteInputStream())}.isFailure)
        }
    }
    @Test fun sphericalGeometryBenchmark() {
        val ray=HfLocal.ray(1000.0,1,IonoSample(5.0,300.0))!!
        assertEquals(9.2767811013423,ray.obliqueMHz,1e-10)
        assertEquals(28.11763199784485,ray.elevationDeg,1e-10)
        assertEquals(1185.9810200044,ray.virtualPathKm,1e-9)
        assertEquals(5.0,ray.obliqueMHz*kotlin.math.cos(Math.toRadians(ray.incidenceDeg)),1e-10)
    }
    @Test fun nvisApproachesVerticalFrequency() {
        val ray=HfLocal.ray(1.0,1,IonoSample(5.0,300.0))!!
        assertEquals(5.0,ray.obliqueMHz,1e-5)
        assertTrue(ray.elevationDeg>89.8)
    }
    @Test fun horizonAndMinimumElevation() {
        val sample=IonoSample(5.0,300.0)
        assertNull(HfLocal.ray(5000.0,1,sample))
        assertNotNull(HfLocal.ray(5000.0,2,sample))
        assertNull(HfLocal.ray(1000.0,1,sample,30.0))
        assertNotNull(HfLocal.ray(1000.0,2,sample,30.0))
    }
    @Test fun envelopeUsesWholeTraceNotOnlyFoF2() {
        val samples=listOf(IonoSample(4.0,150.0),IonoSample(5.0,900.0))
        val mode=HfLocal.modes(900.0,samples,2).first()
        assertEquals(2,mode.eligibleSamples)
        assertEquals(samples.first(),mode.maximum!!.sample)
        val two=HfLocal.ray(900.0,2,samples.first())!!
        assertEquals(2,two.hops)
        assertEquals(HfLocal.ray(450.0,1,samples.first())!!.virtualPathKm*2,two.virtualPathKm,1e-10)
    }
    @Test fun inputLimits() {
        for(distance in listOf(0.0,Double.NaN,30000.0))
            assertTrue(runCatching{HfLocal.modes(distance,listOf(IonoSample(4.0,200.0)))}.isFailure)
        assertTrue(runCatching{HfLocal.ray(100.0,1,IonoSample(50.0,300.0))}.isFailure)
        assertTrue(runCatching{HfLocal.modes(100.0,emptyList())}.isFailure)
    }
}
