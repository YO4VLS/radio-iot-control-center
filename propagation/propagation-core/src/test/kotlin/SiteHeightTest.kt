package ro.radioiot.propagation.core

import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint

class SiteHeightTest {
    private fun p(y:Double,x:Double)=GeoPoint(y,x)
    private fun square(a:Double,b:Double) = listOf(p(a,a),p(a,b),p(b,b),p(b,a),p(a,a))
    @Test fun footprintAndCourtyard() {
        val block=Obstacle(listOf(square(0.0,1.0),square(.4,.6)),false)
        assertTrue(SiteHeight.contains(p(.2,.2),block))
        assertFalse(SiteHeight.contains(p(.5,.5),block))
        assertFalse(SiteHeight.contains(p(1.1,.2),block))
        assertTrue(SiteHeight.contains(p(0.0,.2),block))
        assertEquals(1,SiteHeight.buildings(p(.2,.2),listOf(block,block.copy(forest=true),block.copy(classified=false))).size)
    }
    @Test fun dsmDoesNotDoubleCountRoof() {
        val dsm=SiteHeight.Roof(36.0,32.0,3.0,68.0)
        assertEquals(71.0,dsm.amslM,0.0)
        assertEquals(35.0,dsm.groundAglM,0.0)
        assertEquals(3.0,dsm.modelAglM,0.0)
        assertEquals(35.0,dsm.copy(surfaceM=36.0).modelAglM,0.0)
        assertFalse(dsm.copy(surfaceM=72.0).usableByItm)
    }
}
