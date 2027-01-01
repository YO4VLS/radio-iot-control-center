import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import ro.radioiot.propagation.api.GeoPoint
import ro.radioiot.propagation.terrain.*
import java.io.File

class RegionsTest {
    @get:Rule val folder = TemporaryFolder()
    private fun source(name: String, height: Int) = name to {
        ByteArray(1201*1201*2) { if (it%2==0) 0 else height.toByte() }.inputStream()
    }
    @Test fun seamAndRestart() {
        val root = folder.newFolder()
        val store = Regions(root)
        val a = source("N00E000.hgt",10)
        val b = source("N00E001.hgt",20)
        store.add(listOf(a,b)) { _,_-> }
        val both = Regions(root).restore()!!
        fun value(t: Region,x: Double) = t.elevation(GeoPoint(0.5,x)).elevationM
        assertEquals(10.0,value(both,0.999)!!,0.0001)
        assertEquals(20.0,value(both,1.0)!!,0.0001)
        assertEquals(2,store.add(listOf(b)){_,_->}.tiles.size)
        assertTrue(runCatching { store.add(listOf(source("N00E000.hgt",30))){_,_->} }.isFailure)
        val first = store.remove("N00E001.HGT")!!
        assertEquals(10.0,value(first,1.0)!!,0.0001)
        assertNull(value(first,1.1))
        assertEquals(20.0,value(both,1.1)!!,0.0001)
        assertNull(store.remove("N00E000.HGT"))
        assertNull(Regions(root).restore())
    }

    @Test fun rollbackAndChecksum() {
        val root = folder.newFolder()
        val store = Regions(root)
        store.add(listOf(source("N00E179.hgt",1))){_,_->}
        val bad = "N01E000.hgt" to { byteArrayOf(2).inputStream() }
        assertTrue(runCatching { store.add(listOf(source("N00W180.hgt",2),bad)){ _,_-> } }.isFailure)
        assertEquals(1,store.restore()!!.tiles.size)
        assertTrue(runCatching { store.add(listOf(source("../N00E001.hgt",3))){_,_->} }.isFailure)
        val region = store.add(listOf(source("N00W180.hgt",2))){_,_->}
        assertEquals(2.0,region.elevation(GeoPoint(0.0,180.0)).elevationM!!,0.0)
        val file = root.listFiles()!!.first { it.extension=="bin" }
        java.io.RandomAccessFile(file,"rw").use { it.writeByte(9) }
        assertTrue(runCatching { Regions(root).restore() }.exceptionOrNull() is DamagedTiles)
        assertTrue(runCatching { store.add(listOf(source("N01E001.hgt",5))){_,_->} }.exceptionOrNull() is DamagedTiles)
        store.add(listOf(source("N00E179.hgt",1),source("N00W180.hgt",2))){_,_->}
        assertEquals(2,Regions(root).restore()!!.tiles.size)
    }

    @Test fun capacityAndRestart() {
        val root = folder.newFolder()
        val store = Regions(root)
        val data = ByteArray(1201*1201*2)
        val files = List(65) { i -> "N00E"+i.toString().padStart(3,'0')+".HGT" to { data.inputStream() } }
        store.add(files.take(16)){_,_->}
        val active = Regions(root).add(files.subList(16,64)){_,_->}
        assertEquals(64,active.capacity)
        assertEquals(10,Regions.capacity(3601))
        assertEquals(64,active.hashes.size)
        val failure = runCatching { store.add(files.takeLast(1)){_,_->} }
        assertEquals("CAPACITY",failure.exceptionOrNull()?.message)
        assertEquals(active.hashes,Regions(root).restore()!!.hashes)
    }
}
