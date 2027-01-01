import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.core.Radio as R

class RadioTest {
    private val tx = Terminal(GeoPoint(0.0,0.0),30.0,6.0,2.0)
    private val rx = Terminal(GeoPoint(0.0,0.08993203637),2.0,0.0,0.5)
    private val spec = RadioLinkSpec(tx,rx,439000000,25.0,-110.0)
    private fun run(s: RadioLinkSpec) = R.calculate(s,ModelOptions.FreeSpace) { false }
    private fun near(a: Double,b: Double) = assertEquals(a,b,0.02)

    @Test fun vectors() {
        near(30.0,R.dbm(1.0))
        near(43.9794,R.dbm(25.0))
        near(2.15,R.dbi(0.0))
        near(95.67,R.fspl(145000000,10000.0))
        near(105.30,R.fspl(439000000,10000.0))
        near(111.22,R.fspl(868000000,10000.0))
        near(6.0206,R.fspl(878000000,10000.0)-R.fspl(439000000,10000.0))
        near(6.0206,R.fspl(439000000,20000.0)-R.fspl(439000000,10000.0))
        near(3.0103,R.dbm(2.0)-R.dbm(1.0))
        near(71.9,R.fresnel(145000000,5000.0,5000.0))
        near(1.47,R.bulge(5000.0,5000.0))
    }
    @Test fun budget() {
        near(-57.82,run(spec).rxDbm!!)
        near(52.18,run(spec).marginDb!!)
        near(42.18,run(spec.copy(fadeMarginDb=10.0)).marginDb!!)
        assertNull(run(spec.copy(rxSensitivityDbm=null)).marginDb)
    }
    @Test fun bounds() {
        near(222390.16,R.distance(GeoPoint(0.0,179.0),GeoPoint(0.0,-179.0)))
        near(0.0,R.distance(GeoPoint(90.0,5.0),GeoPoint(90.0,15.0)))
        for (s in listOf(spec.copy(rx=tx),spec.copy(txPowerW=0.0),spec.copy(frequencyHz=-1),
            spec.copy(txPowerW=Double.NaN),spec.copy(additionalLossDb=-1.0))) assertEquals(CellStatus.INVALID,run(s).status)
        assertEquals(CellStatus.CANCELLED,R.calculate(spec,ModelOptions.FreeSpace){ true }.status)
    }
}
