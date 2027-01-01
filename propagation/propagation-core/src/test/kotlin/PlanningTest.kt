import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*

class PlanningTest {
    @Test fun location() {
        assertEquals(GeoPoint(44.5,-71.0),Maidenhead.center("FN44"))
        for (code in listOf("FN44ig","KN44he","AA00aa","RR99xx"))
            assertEquals(code,Maidenhead.locator(Maidenhead.center(code)))
        assertTrue(runCatching { Maidenhead.center("KN44zz") }.isFailure)
    }
    @Test fun models() {
        assertEquals(136.19694766,Planning.cost231(1800.0,1.0,30.0,1.5),1e-6)
        assertTrue(runCatching { Planning.cost231(868.0,1.0,30.0,1.5) }.isFailure)
        val far = Planning.twoRay(433000000,1000.0,10.0,2.0)
        assertEquals(93.9794,far.lossDb,.0001)
        assertTrue(!far.friis && Planning.twoRay(433000000,100.0,10.0,2.0).friis)
        assertEquals(2.5,Planning.coax(25.0,10.0),1e-8)
        assertEquals(8243.6,Planning.horizonM(1.0,1.0),1.0)
    }
}
