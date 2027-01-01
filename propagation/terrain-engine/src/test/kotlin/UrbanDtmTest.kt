import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.UrbanDtm
import ro.radioiot.propagation.terrain.UrbanDtmMosaic
import java.io.*
import java.security.MessageDigest

class UrbanDtmTest {
    private fun pack(values:FloatArray,cols:Int=4,rows:Int=4,west:Double=0.0,east:Double=.0004,datum:String="Synthetic vertical datum",native:Double=5.0):ByteArray {
        val raw=ByteArrayOutputStream()
        DataOutputStream(raw).use { o ->
            o.writeBytes("RPLDTM1\n")
            o.writeInt(cols);o.writeInt(rows)
            for(v in listOf(west,0.0,east,.0004,native)) o.writeDouble(v)
            for(value in listOf(datum,"Synthetic DTM","Synthetic licence","a".repeat(64),"Synthetic converter")) {
                val b=value.toByteArray();o.writeShort(b.size);o.write(b)
            }
            values.forEach(o::writeFloat)
        }
        val payload=raw.toByteArray()
        return payload+MessageDigest.getInstance("SHA-256").digest(payload)
    }
    private fun load(values:FloatArray)=UrbanDtm.read(pack(values).inputStream())
    @Test fun pixelCentresAndNodata() {
        val data=FloatArray(16) { i -> (i+10).toFloat() }
        val dtm=load(data)
        assertEquals(10.0,dtm.elevation(GeoPoint(.00035,.00005)).elevationM!!,1e-8)
        assertEquals(25.0,dtm.elevation(GeoPoint(.00005,.00035)).elevationM!!,1e-8)
        assertEquals(12.5,dtm.elevation(GeoPoint(.0003,.0001)).elevationM!!,1e-8)
        assertNull(dtm.elevation(GeoPoint(0.0,0.0)).elevationM)
        data[1]=UrbanDtm.NO_DATA
        val missing=load(data)
        assertEquals(10.0,missing.elevation(GeoPoint(.00035,.00005)).elevationM!!,1e-8)
        assertNull(missing.elevation(GeoPoint(.0003,.0001)).elevationM)
        assertEquals("Synthetic vertical datum",dtm.elevation(GeoPoint(.0003,.0001)).datum)
    }
    @Test fun rejectDamageAndInvalidValues() {
        val bytes=pack(FloatArray(16) { 20f })
        val damaged=bytes.clone().apply { this[size-33]=(this[size-33].toInt() xor 1).toByte() }
        for(bad in listOf(damaged,bytes.copyOf(bytes.size-1),pack(FloatArray(16) { Float.NaN }),
            pack(FloatArray(16) { UrbanDtm.NO_DATA }),pack(FloatArray(16) { 20f },5,4))) {
            assertTrue(runCatching { UrbanDtm.read(bad.inputStream()) }.isFailure)
        }
    }
    @Test fun terrainScreen() {
        val dtm=load(FloatArray(16) { 5f })
        val a=GeoPoint(.00015,.00005);val b=GeoPoint(.00015,.00035)
        val clear=dtm.screen(a,b,10.0,10.0)
        assertEquals(0,clear.missing)
        assertEquals(5.0,clear.minimumM!!,0.001)
        assertTrue(dtm.screen(a,b,4.0,4.0).minimumM!!<0)
        val hole=load(FloatArray(16) { i -> if(i==9) UrbanDtm.NO_DATA else 5f })
        assertNull(hole.screen(a,b,10.0,10.0).minimumM)
        assertTrue(hole.screen(a,b,10.0,10.0).missing>0)
    }
    @Test fun mosaicTraversesTwoOverlappingCrops() {
        val first=load(FloatArray(16){5f})
        val second=UrbanDtm.read(pack(FloatArray(16){6f},west=.0002,east=.0006).inputStream())
        val mosaic=UrbanDtmMosaic(listOf(second,first,first),first.datum)
        assertEquals(2,mosaic.tiles.size)
        val a=GeoPoint(.00015,.00005);val b=GeoPoint(.00015,.00055)
        assertEquals(5.0,mosaic.elevation(a).elevationM!!,1e-8)
        assertEquals(6.0,mosaic.elevation(b).elevationM!!,1e-8)
        val screen=mosaic.screen(a,b,10.0,10.0)
        assertEquals(0,screen.missing)
        assertTrue(screen.minimumM!!>3.99)
        assertEquals(setOf("DTM:${first.sha}","DTM:${second.sha}"),screen.sources)
        assertNull(mosaic.elevation(GeoPoint(.00015,.0006)).elevationM)
    }
    @Test fun priorityAndNoDataAreExplicit() {
        val coarse=UrbanDtm.read(pack(FloatArray(16){10f},native=10.0).inputStream())
        val fine=UrbanDtm.read(pack(FloatArray(64){i -> if(i==34) UrbanDtm.NO_DATA else 20f},8,8).inputStream())
        val mosaic=UrbanDtmMosaic(listOf(coarse,fine),coarse.datum)
        val valid=GeoPoint(.000325,.000125);val missing=GeoPoint(.000175,.000125)
        assertEquals(fine.sha,mosaic.tileAt(valid)?.sha)
        assertEquals(20.0,mosaic.elevation(valid).elevationM!!,1e-8)
        assertNull(mosaic.elevation(missing).elevationM)
        assertEquals("DTM:${fine.sha}",mosaic.elevation(missing).source)
        assertEquals(mosaic.tileAt(valid)?.sha,UrbanDtmMosaic(listOf(fine,coarse),coarse.datum).tileAt(valid)?.sha)
    }
    @Test fun incompatibleDatumAndGapRemainUnknown() {
        val first=load(FloatArray(16){5f})
        val incompatible=UrbanDtm.read(pack(FloatArray(16){50f},west=.0004,east=.0008,datum="Other datum").inputStream())
        val active=UrbanDtmMosaic(listOf(first,incompatible),first.datum)
        val a=GeoPoint(.00015,.00005);val b=GeoPoint(.00015,.00065)
        assertEquals(1,active.tiles.size)
        assertNull(active.elevation(b).elevationM)
        assertNull(active.screen(a,b,100.0,100.0).minimumM)
        assertTrue(active.screen(a,b,100.0,100.0).missing>0)
        assertEquals(50.0,UrbanDtmMosaic(listOf(first,incompatible),incompatible.datum).elevation(b).elevationM!!,1e-8)
        assertTrue(runCatching { UrbanDtmMosaic(listOf(first),"Unknown") }.isFailure)
    }
}
