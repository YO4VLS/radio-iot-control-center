import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.core.*
import kotlin.math.*

class DoubleReflectionTest {
    private fun xy(x:Double,y:Double)=Reflection.XY(x,y)
    private fun wall(y:Double)=Reflection.Wall(xy(-20.0,y),xy(140.0,y),0.0,45.0)
    private val t=xy(0.0,30.0);private val r=xy(120.0,30.0)
    @Test fun parallelWallsIndependentUnfoldingAndReciprocity() {
        val g=requireNotNull(DoubleReflection.geometry(t,r,10.0,22.0,wall(0.0),wall(60.0)))
        assertEquals(30.0,g.first.point.x,1e-10)
        assertEquals(90.0,g.second.point.x,1e-10)
        assertEquals(13.0,g.first.z,1e-10)
        assertEquals(19.0,g.second.z,1e-10)
        assertEquals(170.1293625450939,g.pathM,1e-10)
        assertEquals(.7053456158585983,g.first.cosIncidence,1e-10)
        assertEquals(g.first.cosIncidence,g.second.cosIncidence,1e-10)
        assertTrue(g.sharedPolarizationPlane);assertTrue(g.footprintFits(433000000));assertTrue(g.farFieldScreen(433000000))
        assertFalse(g.farFieldScreen(20000000))
        val loss=g.materialLossDb(433000000,DoubleReflection.Material(4.0,0.0),DoubleReflection.Material(5.0,.03),Reflection.Polarization.TE)
        assertEquals(12.708377564658715,loss!!,1e-10)
        assertEquals(30-Radio.fspl(433000000,g.pathM)-loss,DoubleReflection.levelDbm(433000000,g,30.0,0.0,loss),1e-10)
        val rev=requireNotNull(DoubleReflection.geometry(r,t,22.0,10.0,wall(60.0),wall(0.0)))
        assertEquals(g.pathM,rev.pathM,1e-10)
        assertEquals(g.first.point.x,rev.second.point.x,1e-10)
        assertEquals(loss,rev.materialLossDb(433000000,DoubleReflection.Material(5.0,.03),DoubleReflection.Material(4.0,0.0),Reflection.Polarization.TE)!!,1e-10)
    }
    @Test fun finiteWallsAndRotatedPlanes() {
        assertNull(DoubleReflection.geometry(t,r,10.0,22.0,wall(0.0),wall(60.0),160.0))
        assertNull(DoubleReflection.geometry(t,r,10.0,22.0,wall(0.0).copy(topM=12.0),wall(60.0)))
        assertNull(DoubleReflection.geometry(t,r,10.0,22.0,wall(0.0),wall(60.0).copy(b=xy(80.0,60.0))))
        assertNull(DoubleReflection.geometry(t,r,10.0,22.0,wall(0.0),wall(0.0)))
        val vertical=Reflection.Wall(xy(100.0,-20.0),xy(100.0,100.0),0.0,45.0)
        val g=requireNotNull(DoubleReflection.geometry(t,xy(20.0,60.0),10.0,22.0,wall(0.0),vertical))
        assertEquals(60.0,g.first.point.x,1e-8)
        assertEquals(20.0,g.second.point.y,1e-8)
        assertEquals(sqrt(180.0*180+90.0*90+12*12),g.pathM,1e-8)
        assertFalse(g.sharedPolarizationPlane)
        val mat=DoubleReflection.Material(4.0,0.0)
        assertNull(g.materialLossDb(433000000,mat,mat,Reflection.Polarization.TE))
        assertTrue(requireNotNull(DoubleReflection.geometry(t,xy(20.0,60.0),10.0,10.0,wall(0.0),vertical)).sharedPolarizationPlane)
    }
    @Test fun scanKnownBlockedAndMissing() {
        val scale=180/(PI*Radio.radius)
        fun p(x:Double,y:Double)=GeoPoint(y*scale,x*scale)
        fun block(x:Double,y:Double,w:Double,h:Double,base:Double?=0.0,top:Double?=45.0)=Obstacle(
            listOf(listOf(p(x,y),p(x+w,y),p(x+w,y+h),p(x,y+h),p(x,y))),false,base,top)
        val lower=block(-20.0,-20.0,160.0,20.0)
        val upper=block(-20.0,60.0,160.0,20.0)
        fun scan(extra:List<Obstacle>)=DoubleReflection.scan(p(0.0,30.0),p(120.0,30.0),10.0,22.0,listOf(lower,upper)+extra,300.0)
        fun ray(s:DoubleReflection.Scene)=s.candidates.single { abs(it.bounce1.latitudeDeg)<1e-10 && abs(it.bounce2.latitudeDeg-60*scale)<1e-10 }
        assertEquals(Reflection.Obstruction.NONE_REPORTED,ray(scan(emptyList())).obstruction)
        assertEquals(Reflection.Obstruction.VOLUME,ray(scan(listOf(block(10.0,15.0,5.0,10.0)))).legs[0])
        val unknown=scan(listOf(block(10.0,15.0,5.0,10.0,null,null)))
        assertEquals(1,unknown.unknownBuildings)
        assertEquals(Reflection.Obstruction.UNKNOWN_HEIGHT,ray(unknown).obstruction)
        assertEquals(0,DoubleReflection.scan(p(0.0,30.0),p(120.0,30.0),10.0,22.0,listOf(lower,upper.copy(top=null)),300.0).candidateCount)
    }
}
