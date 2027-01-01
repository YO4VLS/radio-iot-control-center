package ro.radioiot.propagation.terrain

import org.junit.Test
import org.junit.Assert.*
import ro.radioiot.propagation.api.GeoPoint
import kotlin.math.abs

class OsmViewportTest {
    @Test fun exactPinAndCursorAnchor() {
        val grid=Grid(GeoPoint(44.17672,28.65076),5000,250)
        val v=OsmViewport.fit(grid,1000,700,1.0)
        val target=GeoPoint(44.171309,28.642819)
        val (x,y)=v.screen(target)
        val zoom=v.scaled(v.world*7,x,y)
        val p=zoom.point(x,y)
        assertEquals(target.latitudeDeg,p.latitudeDeg,1e-10)
        assertEquals(target.longitudeDeg,p.longitudeDeg,1e-10)
        val (tx,ty)=grid.project(target)
        val q=grid.unproject(tx,ty)
        assertEquals(target.latitudeDeg,q.latitudeDeg,1e-9)
        assertEquals(target.longitudeDeg,q.longitudeDeg,1e-9)
    }
    @Test fun tilesAndGeographicOverlayUseSamePixels() {
        val view=OsmViewport(.58,.36,256.0*(1 shl 12),768,512)
        val visible=view.visible(12)
        assertTrue(visible.isNotEmpty())
        for(tile in visible) {
            val b=view.tileBounds(tile)
            val (x,y)=view.screen(tile.point(.5,.5))
            assertEquals((b[0]+b[2])/2,x,1e-6)
            assertEquals((b[1]+b[3])/2,y,1e-6)
        }
    }
    @Test fun antimeridianAndPan() {
        val v=OsmViewport(.9999,.5,256.0*(1 shl 10),800,600)
        val p=GeoPoint(0.0,-179.99)
        val (x,y)=v.screen(p)
        assertTrue(abs(x-400)<100)
        assertEquals(p.longitudeDeg,v.point(x,y).longitudeDeg,1e-9)
        assertTrue(v.visible(10).any { it.x!=it.wrappedX })
        val moved=v.translated(75.0,20.0)
        assertEquals(x-75,moved.screen(p).first,1e-6)
    }
}
