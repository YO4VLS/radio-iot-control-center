package ro.radioiot.propagation.terrain

import ro.radioiot.propagation.api.GeoPoint
import org.junit.Assert.*
import org.junit.Test

class WebTileGridTest {
    @Test fun mercatorRoundTripAndDetail() {
        val p=GeoPoint(44.17672,28.65076)
        val (x,y)=WebTileGrid.xy(19,p)
        val q=WebTileGrid.point(19,x,y)
        assertEquals(p.latitudeDeg,q.latitudeDeg,1e-10)
        assertEquals(p.longitudeDeg,q.longitudeDeg,1e-10)
        val grid=Grid(p,5000,250)
        val city=WebTileGrid.visible(grid,0.0,0.0,1.0,1.0,384,20)
        val roof=WebTileGrid.visible(grid,.498,.498,.502,.502,384,20)
        assertTrue(city.isNotEmpty() && roof.isNotEmpty())
        assertTrue(roof.first().z>city.first().z)
        assertTrue(roof.size<=25)
        val t=roof.first()
        val geo=t.point(.5,.5)
        val (gx,gy)=grid.project(geo)
        if(gx in 0.0..1.0 && gy in 0.0..1.0) {
            val back=grid.unproject(gx,gy)
            assertEquals(geo.latitudeDeg,back.latitudeDeg,1e-7)
            assertEquals(geo.longitudeDeg,back.longitudeDeg,1e-7)
        }
    }
    @Test fun antimeridian() {
        val g=Grid(GeoPoint(44.0,179.999),5000,250)
        val tiles=WebTileGrid.visible(g,0.0,0.0,1.0,1.0,384,19)
        assertTrue(tiles.isNotEmpty() && tiles.size<=25)
        assertTrue(tiles.any { it.wrappedX==0 })
        assertTrue(tiles.all { it.wrappedX in 0 until it.count })
    }
}
