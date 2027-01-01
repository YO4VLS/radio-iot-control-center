import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.terrain.*
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicIntegerArray

class CoverageLevelsTest {
    @Test fun stepsFollowTheThreshold() {
        // With the reference sensitivity of -120 dBm the steps are -100, -105, -112 and -120 dBm.
        assertEquals(listOf(0,1,1,2,2,3,3,null),listOf(-100.0,-100.1,-105.0,-105.1,-112.0,-112.1,-120.0,-120.1).map { CoverageLevels.of(it,"dBm") })
        assertEquals(listOf(0,1,2,3,null),listOf(20.0,15.0,8.0,0.0,-.1).map { CoverageLevels.of(it,"dB") })
        assertTrue(runCatching { CoverageLevels.floor("W") }.isFailure && runCatching { CoverageLevels.of(Double.NaN,"dB") }.isFailure)
    }
    @Test fun radiusLimit() {
        assertEquals(201,Grid(GeoPoint(44.5,28.0),80000,800).side)
        assertTrue(runCatching { Grid(GeoPoint(44.5,28.0),80001,900) }.isFailure)
        assertTrue(runCatching { Grid(GeoPoint(44.5,28.0),80000,790) }.isFailure)
    }
    @Test fun workersVisitEveryCellOnce() {
        val grid=Grid(GeoPoint(44.5,28.0),20000,250)
        val seen=AtomicIntegerArray(grid.side*grid.side);val single=IntArray(grid.side*grid.side)
        val caller=Thread.currentThread();val steps=ArrayList<Pair<Int,Int>>()
        grid.visit({ false },{ _,_ -> }) { i,_ -> single[i]++ }
        grid.visit({ false },{ n,all -> assertSame(caller,Thread.currentThread());steps.add(n to all) },4) { i,p -> assertEquals(grid.point(i),p);seen.incrementAndGet(i) }
        assertArrayEquals(single,IntArray(single.size) { seen.get(it) })
        assertEquals(single.sum() to single.sum(),steps.last())
    }
    @Test fun workersStopAndReportFailures() {
        val grid=Grid(GeoPoint(44.5,28.0),20000,250)
        assertTrue(runCatching { grid.visit({ false },{ _,_ -> },4) { i,_ -> if(i%7==0) throw UnsupportedOperationException("x") } }.exceptionOrNull() is UnsupportedOperationException)
        var stop=false
        assertTrue(runCatching { grid.visit({ stop },{ n,_ -> if(n>0) stop=true },4) { _,_ -> Thread.sleep(1) } }.exceptionOrNull() is CancellationException)
    }
    @Test fun outlineSkipsSmallPatches() {
        val grid=Grid(GeoPoint(44.5,28.0),5000,250);val n=grid.side
        val values=(0 until n*n).map<Int,Double?> { if(it%n<n/2) 10.0 else -10.0 }.toMutableList()
        val spot=(n/2)*n+n-5;values[spot]=10.0
        val all=CoverageContours.edges(grid,values,0.0);val main=CoverageContours.edges(grid,values,0.0,40)
        assertEquals(4,all.size-main.size)
        assertTrue(all.containsAll(main) && main.any { it.kind==BoundaryKind.LOWER })
    }
    @Test fun openSeaIsZeroAndOtherGapsStayUnknown() {
        val flat=ByteArray(1201*1201*2)
        // The shared edge is void in the tile, as in the packed relief; a void inland stays unknown.
        for(row in 0..1200) { flat[2*(row*1201+1200)]=0x80.toByte() }
        flat[2*(600*1201+600)]=0x80.toByte()
        val region=Region(listOf(Hgt.read("N43E028.HGT",flat.inputStream())),emptyMap(),BundledRelief.SEA)
        assertEquals(0.0,region.elevation(GeoPoint(43.5,29.5)).elevationM!!,0.0)
        assertEquals(0.0,region.elevation(GeoPoint(43.25,28.9999)).elevationM!!,0.0)
        assertNull(region.elevation(GeoPoint(43.5,28.5)).elevationM)
        assertNull(region.elevation(GeoPoint(43.5,27.5)).elevationM)
        assertNull(Region(listOf(Hgt.read("N43E028.HGT",flat.inputStream())),emptyMap()).elevation(GeoPoint(43.25,28.9999)).elevationM)
        assertNull(Region(listOf(Hgt.read("N43E028.HGT",flat.inputStream())),emptyMap()).elevation(GeoPoint(43.5,29.5)).elevationM)
    }
}
