import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.Obstacle
import ro.radioiot.propagation.core.Radio
import ro.radioiot.propagation.terrain.*
import java.io.*
import java.security.MessageDigest
import kotlin.math.*

class UrbanProfileTest {
    private val a=GeoPoint(.00015,.00010)
    private val b=GeoPoint(.00015,.00090)
    private fun dtm(missing:Boolean=false):UrbanDtmMosaic {
        val buffer=ByteArrayOutputStream()
        DataOutputStream(buffer).use {
            it.writeBytes("RPLDTM1\n");it.writeInt(20);it.writeInt(6)
            listOf(0.0,0.0,.001,.0003,5.0).forEach(it::writeDouble)
            listOf("Synthetic vertical datum","Synthetic DTM","Synthetic licence","a".repeat(64),"Test").forEach { s ->
                val data=s.toByteArray();it.writeShort(data.size);it.write(data)
            }
            repeat(120) { i -> it.writeFloat(if(missing && i==50) UrbanDtm.NO_DATA else 5f) }
        }
        val payload=buffer.toByteArray()
        val tile=UrbanDtm.read((payload+MessageDigest.getInstance("SHA-256").digest(payload)).inputStream())
        return UrbanDtmMosaic(listOf(tile),tile.datum)
    }
    private fun building(top:Double?=15.0,forest:Boolean=false,lo:Double=.000499,hi:Double=.000501):Obstacle {
        val ring=listOf(GeoPoint(.00012,lo),GeoPoint(.00012,hi),GeoPoint(.00018,hi),GeoPoint(.00018,lo),GeoPoint(.00012,lo))
        return Obstacle(listOf(ring),forest,5.0,top)
    }
    private fun calc(items:List<Obstacle>?=null,missing:Boolean=false,za:Double=15.0,zb:Double=15.0)=
        UrbanProfile.calculate(a,b,za,zb,433000000,dtm(missing),items)
    @Test fun clearTerrainAndSource() {
        val r=calc()
        assertFalse(r.gisProvided);assertEquals(0,r.unknownSamples);assertEquals(1,r.sources.size)
        assertEquals(0.0,r.knifeEdgeDb!!,0.0);assertTrue(r.minimumFresnelFraction!!>.6)
    }
    @Test fun narrowRoofAndKnifeEdge() {
        val r=calc(listOf(building()))
        assertEquals(1,r.buildingSpans);assertTrue(r.samples.any { it.hasBuilding && it.surfaceM==15.0 })
        assertTrue(r.minimumClearanceM!!<0)
        // grazing at the roof centre is about 6.03 dB, slight k-curvature correction.
        assertEquals(6.03,r.knifeEdgeDb!!,.02)
        assertTrue(r.gisProvided)
        assertEquals(1,r.multiEdge.hits.size)
        assertEquals(r.knifeEdgeDb!!,r.multiEdge.lossDb!!,.001)
    }
    @Test fun gapsAndUnknownHeightSuppressLoss() {
        for(r in listOf(calc(listOf(building(null))),calc(listOf(building(forest=true))),calc(missing=true))) {
            assertTrue(r.unknownSamples>0);assertNull(r.minimumClearanceM);assertNull(r.knifeEdgeDb)
        }
    }
    @Test fun endpointsAndSteepGeometrySuppressLoss() {
        assertNull(calc(za=4.0).knifeEdgeDb)
        assertNull(calc(za=40.0,zb=15.0).knifeEdgeDb)
        assertNull(calc(listOf(building(30.0))).knifeEdgeDb) // invalid small-angle approximation
    }
    @Test fun multipleFootprintsAndHole() {
        val r=calc(listOf(building(15.0,lo=.0003,hi=.00032),building(18.0,lo=.0006,hi=.00062)))
        assertEquals(2,r.buildingSpans);assertEquals(18.0,r.dominant!!.surfaceM!!,0.0)
        assertTrue(r.multiEdge.candidateCount>=2)
        assertEquals(ro.radioiot.propagation.core.MultiEdge.Status.UNKNOWN_PROFILE,calc(listOf(building(null))).multiEdge.status)
        assertNull(calc(listOf(building(null))).multiEdge.lossDb)
        assertEquals(ro.radioiot.propagation.core.MultiEdge.Status.ENDPOINT_BLOCKED,calc(za=4.0).multiEdge.status)
        val outer=building(15.0,lo=.0003,hi=.0007)
        val hole=building(15.0,lo=.0004,hi=.0006).rings.single()
        val gaps=calc(listOf(outer.copy(rings=outer.rings+listOf(hole))))
        assertEquals(2,gaps.buildingSpans)
        val middle=gaps.samples.minByOrNull { abs(it.distanceM-gaps.distanceM/2) }!!
        assertFalse(middle.hasBuilding)
    }
}
