import org.junit.Assert.*
import org.junit.Test
import ro.radioiot.propagation.api.*
import ro.radioiot.propagation.terrain.*
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicIntegerArray

class CoverageLevelsTest {
    @Test fun stepsFollowTheThreshold() {
        assertEquals(listOf(0,1,1,2,2,3,3,4,4,null),listOf(-73.0,-73.1,-93.0,-93.1,-105.0,-105.1,-113.0,-113.1,-120.0,-120.1).map { CoverageLevels.of(it,"dBm") })
        assertEquals(listOf("S9","S9+20","S7","S4","S0","S9"),listOf(-93.0,-73.0,-105.0,-120.0,-170.0).map { CoverageLevels.sMeter(it,145_000_000) }+CoverageLevels.sMeter(-73.0,28_000_000))
        assertEquals(listOf(0,1,2,3,4,null),listOf(47.0,27.0,15.0,7.0,0.0,-.1).map { CoverageLevels.of(it,"dB") })
        assertTrue(runCatching { CoverageLevels.floor("W") }.isFailure && runCatching { CoverageLevels.of(Double.NaN,"dB") }.isFailure)
    }
    @Test fun radiusLimit() {
        assertEquals(201,Grid(GeoPoint(44.5,28.0),150000,1500).side)
        assertTrue(runCatching { Grid(GeoPoint(44.5,28.0),150001,1600) }.isFailure)
        assertTrue(runCatching { Grid(GeoPoint(44.5,28.0),150000,1480) }.isFailure)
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
    @Test fun hillIsFoundWhereItStands() {
        val flat=DoubleArray(101);assertNull(obstruction(flat,10000.0,100.0,10.0))
        val hill=flat.copyOf().also { it[45]=80.0;it[60]=20.0 }
        val o=obstruction(hill,10000.0,30.0,1.5)!!
        assertEquals(4500.0,o.distanceM,1e-6)
        // Line at 4.5 km: 30-28.5*.45 m; bulge 4.5*5.5/(2*4/3*6371) km.
        assertEquals(80+1.4568-17.175,o.aboveLineM,.01)
    }
    @Test fun stretchesFollowTheDirection() {
        val g=Grid(GeoPoint(45.0,25.0),10000,100);val n=g.side
        // East: strong to 4.7 km, weak to 6 km, then nothing. One odd cell does not make a stretch.
        val v=List<Double?>(n*n) { i -> val d=(i%n-g.half)*100; if(d==3000) -119.0 else if(d in 1..4700) -80.0 else if(d in 1..6000) -110.0 else -130.0 }
        val s=g.along(v,"dBm",90.0)
        assertEquals(listOf(1,3,null),s.map { it.level })
        assertEquals(4700.0,s[0].toM,100.0);assertEquals(6000.0,s[1].toM,100.0);assertEquals(10000.0,s[2].toM,1.0)
        assertEquals(0.0,g.usualReach(v,"dBm",6),0.0);assertEquals(6000.0,g.usualReach(v,"dBm",2,1.0),100.0)
        // A solid disc of 4 km and one covered place at 9 km.
        val disc=List<Double?>(n*n) { i -> if(g.range(i)<=1000) null else if(g.range(i)<=4000 || i==g.half*n+g.half+90) -90.0 else -140.0 }
        assertEquals(4200.0,g.mainZone(disc,"dBm"),200.0);assertEquals(0.0,g.mainZone(disc.map { it?.let { -140.0 } },"dBm"),0.0)
        assertEquals(listOf(0,1,2,6,0),listOf(10.0,45.0,90.0,-90.0,359.0).map { sector(it) })
        assertEquals(90.0,bearing(GeoPoint(0.0,10.0),GeoPoint(0.0,11.0)),1e-9)
    }
    @Test fun fastProfileMatchesTheExactOne() {
        fun tile(name:String,seed:Int):Hgt { val b=ByteArray(1201*1201*2)
            for(r in 0..1200) for(c in 0..1200) { val h=(600+400*Math.sin((r+seed)/37.0)*Math.cos(c/29.0)).toInt();b[2*(r*1201+c)]=(h shr 8).toByte();b[2*(r*1201+c)+1]=h.toByte() }
            return Hgt.read(name,b.inputStream()) }
        val region=Region(listOf(tile("N45E024.HGT",0),tile("N45E025.HGT",5),tile("N46E024.HGT",9),tile("N46E025.HGT",3)),emptyMap())
        val a=GeoPoint(45.3,24.2)
        for(b in listOf(GeoPoint(46.7,25.8),GeoPoint(45.31,25.9),GeoPoint(46.4,24.2),GeoPoint(45.0,24.0))) {
            val n=(ro.radioiot.propagation.core.Radio.distance(a,b)/90).toInt()
            val exact=profile(region,a,b,n) { false };val fast=profileHeights(region,a,b,n) { false }!!
            for(i in 0..n) assertEquals(exact[i].elevationM!!,fast[i],.1)
        }
        assertNull(profileHeights(region,a,GeoPoint(45.3,26.5),500) { false })
    }
}
