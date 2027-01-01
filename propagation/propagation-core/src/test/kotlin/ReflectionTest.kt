import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*
import kotlin.math.*

class ReflectionTest {
    private val t=Reflection.XY(0.0,30.0)
    private val r=Reflection.XY(80.0,30.0)
    private val wall=Reflection.Wall(Reflection.XY(-20.0,0.0),Reflection.XY(100.0,0.0),0.0,40.0)
    @Test fun imageAndReciprocity() {
        val g=requireNotNull(Reflection.geometry(t,r,10.0,20.0,wall))
        assertEquals(40.0,g.bounce.x,1e-9)
        assertEquals(0.0,g.bounce.y,1e-9)
        assertEquals(15.0,g.bounceZ,1e-9)
        assertEquals(sqrt(80.0*80+60.0*60+100),g.pathM,1e-9)
        assertEquals(30.0/sqrt(2525.0),g.cosIncidence,1e-9)
        val rev=requireNotNull(Reflection.geometry(r,t,20.0,10.0,wall.copy(a=wall.b,b=wall.a)))
        assertEquals(g.bounce.x,rev.bounce.x,1e-9)
        assertEquals(g.bounceZ,rev.bounceZ,1e-9)
        assertEquals(g.pathM,rev.pathM,1e-9)
        assertTrue(g.footprintFits(433000000))
        assertTrue(g.farFieldScreen(433000000))
        assertFalse(g.farFieldScreen(20000000))
        assertFalse(g.copy(edgeClearanceM=0.1).footprintFits(433000000))
    }
    @Test fun finiteWallsAndNearField() {
        assertNull(Reflection.geometry(t,Reflection.XY(80.0,-30.0),10.0,20.0,wall))
        assertNull(Reflection.geometry(t,r,10.0,20.0,wall.copy(topM=14.9)))
        assertNull(Reflection.geometry(t,r,10.0,20.0,wall.copy(b=Reflection.XY(39.9,0.0))))
        assertNull(Reflection.geometry(t,Reflection.XY(2000.0,30.0),10.0,10.0,wall))
        assertNull(Reflection.geometry(Reflection.XY(0.0,1.0),Reflection.XY(0.0,1.0),10.0,10.0,wall))
    }
    @Test fun materialAnalytic() {
        val hz=433000000L
        fun p(c:Double,e:Double,s:Double,pol:Reflection.Polarization)=Reflection.powerFraction(hz,c,e,s,pol)
        for(pol in Reflection.Polarization.values()) {
            assertEquals(1.0/9,p(1.0,4.0,0.0,pol),1e-12)
            assertEquals(0.0,p(1.0,1.0,0.0,pol),1e-12)
        }
        assertEquals(0.0,p(1/sqrt(5.0),4.0,0.0,Reflection.Polarization.TM),1e-12)
        assertEquals(0.36,p(1/sqrt(5.0),4.0,0.0,Reflection.Polarization.TE),1e-12)
        // Independent Python complex-arithmetic reference at nonzero conductivity.
        assertEquals(0.3838609174883307,p(.5,5.0,.03,Reflection.Polarization.TE),1e-12)
        assertEquals(0.01274907093591728,p(.5,5.0,.03,Reflection.Polarization.TM),1e-12)
        assertNull(Reflection.lossDb(0.0))
        assertEquals(3.01029995664,Reflection.lossDb(.5)!!,1e-10)
    }
    @Test fun scanObstructionsAndNoHeight() {
        val scale=180/(PI*Radio.radius)
        fun point(x:Double,y:Double)=GeoPoint(y*scale,x*scale)
        fun block(x:Double,y:Double,w:Double,h:Double,base:Double?,top:Double?)=Obstacle(
            listOf(listOf(point(x,y),point(x+w,y),point(x+w,y+h),point(x,y+h),point(x,y))),false,base,top)
        val tx=point(0.0,30.0); val rx=point(80.0,30.0)
        val facade=block(-20.0,-20.0,120.0,20.0,0.0,40.0)
        fun result(other:List<Obstacle>)=Reflection.scan(tx,rx,10.0,20.0,listOf(facade)+other)
        fun selected(scene:Reflection.Scene)=scene.candidates.single { abs(it.bounce.latitudeDeg)<1e-10 }
        assertEquals(Reflection.Obstruction.NONE_REPORTED,selected(result(emptyList())).obstruction)
        assertEquals(Reflection.Obstruction.VOLUME,selected(result(listOf(block(15.0,10.0,10.0,8.0,0.0,40.0)))).obstruction)
        val unknown=result(listOf(block(15.0,10.0,10.0,8.0,null,null)))
        assertEquals(1,unknown.unknownBuildings)
        assertEquals(Reflection.Obstruction.UNKNOWN_HEIGHT,selected(unknown).obstruction)
        assertTrue(Reflection.scan(tx,rx,10.0,20.0,listOf(facade.copy(base=null))).candidates.isEmpty())
        val g=selected(result(emptyList())).geometry
        assertEquals(30-Radio.fspl(433000000,g.pathM)-6,Reflection.levelDbm(433000000,g,30.0,0.0,6.0),1e-10)
    }
}
