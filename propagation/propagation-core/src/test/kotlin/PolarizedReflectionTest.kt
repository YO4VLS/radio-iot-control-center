import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.core.*
import kotlin.math.*

class PolarizedReflectionTest {
    private val hz=433000000L
    private val v=PolarizedReflection.Axis(0.0,90.0)
    private fun vec(x:Double,y:Double,z:Double)=PolarizedReflection.Vec3(x,y,z)
    @Test fun fresnelComplexAndScalarParity() {
        val a=PolarizedReflection.Material(4.0,0.0)
        val f=PolarizedReflection.coefficients(hz,1.0,a)
        assertEquals(-1.0/3,f.te.re,1e-12);assertEquals(1.0/3,f.tm.re,1e-12)
        assertEquals(0.0,f.te.im,1e-12)
        for(c in listOf(.05,.2,.5,.9,1.0)) {
            val lossy=PolarizedReflection.Material(5.0,.03)
            val x=PolarizedReflection.coefficients(hz,c,lossy)
            assertEquals(Reflection.powerFraction(hz,c,5.0,.03,Reflection.Polarization.TE),x.te.power,1e-12)
            assertEquals(Reflection.powerFraction(hz,c,5.0,.03,Reflection.Polarization.TM),x.tm.power,1e-12)
        }
    }
    @Test fun normalIncidenceBasisAndNoReflection() {
        val material=PolarizedReflection.Material(4.0,0.0)
        val dirs=listOf(vec(0.0,1.0,0.0),vec(0.0,-1.0,0.0))
        val h=PolarizedReflection.Axis(90.0,0.0)
        for(a in listOf(v,h,PolarizedReflection.Axis(90.0,45.0))) {
            val result=PolarizedReflection.transfer(hz,dirs,listOf(material),a,a)!!
            assertEquals(-1.0/3,result.transfer.re,1e-12)
            assertEquals(1.0/9,result.outgoingPower,1e-12)
        }
        val cross=PolarizedReflection.transfer(hz,dirs,listOf(material),v,h)!!
        assertEquals(0.0,cross.receivedFraction,1e-24);assertNull(cross.lossDb)
        assertNull(PolarizedReflection.transfer(hz,dirs,listOf(material),PolarizedReflection.Axis(0.0,0.0),v))
        val direct=PolarizedReflection.transfer(hz,listOf(vec(0.0,1.0,0.0)),emptyList(),v,v)!!
        assertEquals(1.0,direct.receivedFraction,1e-12)
    }
    @Test fun nonParallelTiltedWallsIndependentComplexReference() {
        fun xy(x:Double,y:Double)=Reflection.XY(x,y)
        val a=Reflection.Wall(xy(-20.0,0.0),xy(140.0,0.0),0.0,45.0)
        val b=Reflection.Wall(xy(100.0,-20.0),xy(100.0,100.0),0.0,45.0)
        val g=requireNotNull(DoubleReflection.geometry(xy(0.0,30.0),xy(20.0,60.0),10.0,22.0,a,b))
        assertFalse(g.sharedPolarizationPlane)
        val mat1=DoubleReflection.Material(4.0,0.0);val mat2=DoubleReflection.Material(5.0,.03)
        assertNull(g.materialLossDb(hz,mat1,mat2,Reflection.Polarization.TE))
        val result=g.vectorTransfer(hz,mat1,mat2,v,v)!!
        assertEquals(.25650698060198257,result.transfer.re,1e-10)
        assertEquals(-.03115177820363489,result.transfer.im,1e-10)
        assertEquals(.06676626438279432,result.receivedFraction,1e-10)
        assertEquals(11.754429221538786,result.lossDb!!,1e-10)
        assertEquals(-6.924439906374518,result.transfer.phaseDeg!!,1e-9)
        val rev=requireNotNull(DoubleReflection.geometry(xy(20.0,60.0),xy(0.0,30.0),22.0,10.0,b,a))
        val reversed=rev.vectorTransfer(hz,mat2,mat1,v,v)!!
        assertEquals(result.transfer.re,reversed.transfer.re,1e-10)
        assertEquals(result.transfer.im,reversed.transfer.im,1e-10)
    }
    @Test fun horizontalSharedPlaneAndZeroMaterial() {
        fun xy(x:Double,y:Double)=Reflection.XY(x,y)
        val a=Reflection.Wall(xy(-20.0,0.0),xy(140.0,0.0),0.0,45.0)
        val b=Reflection.Wall(xy(-20.0,60.0),xy(140.0,60.0),0.0,45.0)
        val g=requireNotNull(DoubleReflection.geometry(xy(0.0,30.0),xy(120.0,30.0),20.0,20.0,a,b))
        val m=DoubleReflection.Material(5.0,.03)
        val x=g.vectorTransfer(hz,m,m,v,v)!!
        assertEquals(g.materialLossDb(hz,m,m,Reflection.Polarization.TE)!!,x.lossDb!!,1e-10)
        assertNull(g.vectorTransfer(hz,DoubleReflection.Material(1.0,0.0),m,v,v)!!.lossDb)
    }
}
