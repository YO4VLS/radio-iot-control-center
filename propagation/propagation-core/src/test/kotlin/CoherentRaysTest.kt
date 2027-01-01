import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*
import kotlin.math.*

class CoherentRaysTest {
    private val hz=433000000L
    private fun ray(d:Double,re:Double,im:Double=0.0)=CoherentRays.Ray(d,PolarizedReflection.Complex(re,im))
    @Test fun constructiveAndDestructive() {
        val single=-Radio.fspl(hz,100.0)
        val a=CoherentRays.calculate(hz,listOf(ray(100.0,1.0),ray(100.0,1.0)))!!
        assertEquals(single+3.010299956639812,a.incoherentGainDb,1e-10)
        assertEquals(single+6.020599913279624,a.nominalGainDb!!,1e-10)
        assertEquals(a.nominalGainDb!!,a.maximumGainDb,1e-10)
        assertNull(a.minimumGainDb)
        val b=CoherentRays.calculate(hz,listOf(ray(100.0,1.0),ray(100.0,-1.0)))!!
        assertEquals(a.incoherentGainDb,b.incoherentGainDb,1e-10)
        assertNull(b.nominalGainDb)
        assertNull(b.minimumGainDb)
        assertNull(CoherentRays.calculate(hz,listOf(ray(100.0,0.0),ray(101.0,0.0))))
        assertNull(a.nominalIfPrecise(null))
        assertNull(a.nominalIfPrecise(a.wavelengthM/8))
        assertEquals(a.nominalGainDb!!,a.nominalIfPrecise(a.wavelengthM/32)!!,1e-10)
    }
    @Test fun unequalPathsIndependentComplexCalculation() {
        val a=ray(170.1293625450939,.25650698060198257,-.03115177820363489)
        val b=ray(171.0,.13,.04)
        val r=CoherentRays.calculate(hz,listOf(a,b))!!
        assertEquals(-79.35887904055205,r.nominalGainDb!!,1e-9)
        assertEquals(-80.4949523041742,r.incoherentGainDb,1e-9)
        assertEquals(-77.88952887920986,r.maximumGainDb,1e-9)
        assertEquals(-87.99013508675266,r.minimumGainDb!!,1e-9)
        assertEquals(2.90413394891376,r.delaySpanNs,1e-9)
        assertEquals(1.1935623184193387,r.rmsDelayNs,1e-9)
        assertTrue(r.maximumGainDb>=r.nominalGainDb!!)
        assertTrue(r.minimumGainDb!!<=r.nominalGainDb!!)
        assertTrue(r.maximumGainDb>=r.incoherentGainDb)
        val reverse=CoherentRays.calculate(hz,listOf(b,a))!!
        assertEquals(r.nominalGainDb!!,reverse.nominalGainDb!!,1e-10)
        assertEquals(r.rmsDelayNs,reverse.rmsDelayNs,1e-10)
    }
    @Test fun limitsRejectInvalid() {
        assertTrue(runCatching{CoherentRays.calculate(hz,listOf(ray(100.0,1.0)))}.isFailure)
        assertTrue(runCatching{ray(2001.0,1.0)}.isFailure)
        assertTrue(runCatching{ray(100.0,1.1)}.isFailure)
    }
}
