import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.LocalPath

class LocalPathTest {
    private fun path(mhz:Long,edge: LocalPath.Edge?=null, trees:Double=0.0,wall:Double=0.0) =
        LocalPath.estimate(mhz*1000000,500.0,10.0,10.0,30.0,0.0,edge,trees,wall)
    @Test fun directAndGrazing() {
        val clear = path(433)
        assertEquals(-49.157,clear.levelDbm,.01)
        assertEquals(9.303,clear.fresnelM,.01)
        val grazing = path(433,LocalPath.Edge(250.0,9.9963212))
        assertEquals(6.033,grazing.diffractionDb,.002)
        assertEquals(clear.levelDbm-11,path(433,null,7.0,4.0).levelDbm,1e-8)
        val roof = LocalPath.Edge(250.0,18.0)
        assertTrue(path(868,roof).diffractionDb>path(144,roof).diffractionDb)
        assertEquals(0.0,path(868,LocalPath.Edge(250.0,1.0)).diffractionDb,0.0)
    }
    @Test fun limitsAndAir() {
        for (x in listOf(0.0,500.0,1.0,Double.NaN))
            assertTrue(runCatching { path(433,LocalPath.Edge(x,40.0)) }.isFailure)
        assertTrue(runCatching { path(433,null,-1.0) }.isFailure)
        val air = LocalPath.estimate(125000000,10000.0,10000.0,0.0,30.0,0.0,null,0.0,0.0)
        assertEquals(14146.3,air.rangeM,0.2)
        assertTrue(air.angleDeg < -45)
    }
}
