import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.*

class RepeaterTest {
    @Test fun independent() {
        val a = Terminal(GeoPoint(0.0,0.0),10.0,0.0,0.0)
        val b = a.copy(point=GeoPoint(0.0,0.1))
        val down = RadioLinkSpec(a,b,439000000,25.0,-110.0)
        val up = RadioLinkSpec(b,a,431400000,5.0,-95.0)
        val pair = repeater(down,up){false}
        assertEquals(pair.up.marginDb,pair.bothDb)
        assertTrue(pair.down.marginDb!! > pair.bothDb!!)
        assertNull(repeater(down,up.copy(rxSensitivityDbm=null)){false}.bothDb)
        assertEquals(-124.03,noiseThresholdDbm(125000.0,6.0,-7.0),0.02)
    }
    @Test fun wrap() {
        val p = Pattern.csv("azimuthDeg,relativeDb\n0,0\n180,-20\n360,0")
        assertEquals(6.0,p.gain(6.0,360.0,0.0),0.0)
        assertEquals(-14.0,p.gain(6.0,0.0,180.0),0.0)
        assertEquals(-4.0,p.gain(6.0,270.0,0.0),0.0)
    }
    @Test fun headings() {
        val a = GeoPoint(0.0,179.9)
        val b = GeoPoint(0.0,-179.9)
        assertEquals(90.0,bearingDeg(a,b),1e-8)
        assertEquals(270.0,bearingDeg(b,a),1e-8)
        val p = Pattern.csv("azimuthDeg,relativeDb\n0,0\n90,-5\n180,-20\n270,-5")
        val cuts = Cuts(OrientedCut(p,90.0),OrientedCut(p,270.0))
        assertEquals(0.0,cuts.correction(a,b),1e-8)
        assertEquals(-40.0,cuts.correction(b,a),1e-8)
        assertEquals(42.42906,bearingDeg(GeoPoint(50.0,0.0),GeoPoint(50.0,110.0)),0.01)
    }
    @Test fun rejectInvalid() {
        for (body in listOf("0,0\n90,-5","0,0\n180,-10\n360,-1","0,0\n180,1","0,0\n180,NaN")) {
            assertTrue(runCatching { Pattern.csv("azimuthDeg,relativeDb\n"+body) }.isFailure)
        }
    }
}
