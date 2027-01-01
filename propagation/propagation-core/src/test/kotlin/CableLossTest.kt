import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.CableLoss

class CableLossTest {
    @Test fun printedPointsAndBetween() {
        assertEquals(8.9,CableLoss.LMR400.per100m(450_000_000)!!,1e-9)
        assertEquals(4.66,CableLoss.ECOFLEX10.per100m(144_000_000)!!,1e-9)
        assertEquals(55.0,CableLoss.RG58.per100m(1_000_000_000)!!,1e-9)
        // The maker's own formula for LMR-400, 0.122290·√f + 0.000260·f in dB/100 ft, at a frequency absent from the table.
        val formula=(0.122290*Math.sqrt(300.0)+0.000260*300)/.3048
        assertEquals(formula,CableLoss.LMR400.per100m(300_000_000)!!,.15)
        assertEquals(.89,CableLoss.LMR400.lossDb(450_000_000,10.0)!!,1e-9)
    }
    @Test fun noValueOutsideTheTable() {
        assertNull(CableLoss.RG213.per100m(1_296_000_000));assertNull(CableLoss.ECOFLEX10.per100m(50_000_000))
        assertNotNull(CableLoss.ECOFLEX10.per100m(1_298_000_000))
        for (c in CableLoss.entries) { var last=0.0
            for (mhz in 20..2000) c.per100m(mhz*1_000_000L)?.let { assertTrue("${c.label} $mhz",it>last);last=it } }
    }
}
