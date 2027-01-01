import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ro.radioiot.propagation.terrain.*
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class ReliefPackTest {
    @get:Rule val folder=TemporaryFolder()
    private val address=ReliefDownload.url("https://example.test/dobrogea-v1.zip")

    private class Stub(url:URL,private val body:()->InputStream,private val size:Long,
                       private val status:Int=200):HttpURLConnection(url) {
        var opened=false
        var disconnected=false
        override fun connect() {}
        override fun disconnect() { disconnected=true }
        override fun usingProxy()=false
        override fun getResponseCode()=status
        override fun getContentLengthLong()=size
        override fun getContentEncoding():String?=null
        override fun getInputStream():InputStream { opened=true;return body() }
    }

    @Test fun onlyExplicitHttpsZip() {
        for(value in listOf("http://example.test/x.zip","https://u:p@example.test/x.zip",
            "https://example.test/x.zip?q=token","https://example.test/x.zip#frag",
            "file:///x.zip","https://example.test/x.tif"," https://example.test/x.zip",
            "https:/x.zip")) {
            assertTrue(value,runCatching { ReliefDownload.url(value) }.isFailure)
        }
        assertEquals("example.test",address.host)
        assertEquals(49,ReliefPack.values().flatMap { it.hashes.keys }.distinct().size)
    }

    @Test fun badStatusAndHashLeaveOriginalUntouched() {
        val store=Regions(folder.newFolder())
        val cache=folder.newFolder()
        val data=ByteArray(ReliefPack.TILE_BYTES)
        val old=store.add(listOf("N00E000.HGT" to { data.inputStream() })){_,_->}.hashes
        val redirect=Stub(address,{ error("no redirect body") },2,302)
        assertTrue(runCatching {
            ReliefDownload.transfer(address,ReliefPack.DOBROGEA,cache,store,{_,_->},{_,_->}) { redirect }
        }.isFailure)
        assertFalse(redirect.opened)
        assertFalse(redirect.instanceFollowRedirects)
        assertTrue(redirect.disconnected)
        val corrupt=Stub(address,{ byteArrayOf(1,2).inputStream() },2)
        assertTrue(runCatching {
            ReliefDownload.transfer(address,ReliefPack.DOBROGEA,cache,store,{_,_->},{_,_->}) { corrupt }
        }.isFailure)
        assertTrue(corrupt.disconnected)
        assertEquals(old,store.restore()!!.hashes)
        assertTrue(cache.listFiles()!!.isEmpty())
        val oversize=Stub(address,{ error("no large body") },Long.MAX_VALUE)
        assertTrue(runCatching {
            ReliefDownload.transfer(address,ReliefPack.DOBROGEA,cache,store,{_,_->},{_,_->}) { oversize }
        }.isFailure)
        assertFalse(oversize.opened)
        assertTrue(runCatching {
            ReliefPack.activate(setOf(ReliefPack.DOBROGEA),store,{ data.inputStream() }) { _,_-> }
        }.isFailure)
        assertEquals(old,store.restore()!!.hashes)
    }

    @Test fun exactExistingArchiveTransport() {
        val root=generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it,"offline/dobrogea-v1.zip").isFile }
        val archive=File(root,"offline/dobrogea-v1.zip")
        val store=Regions(folder.newFolder())
        val cache=folder.newFolder()
        var received=0L
        val stub=Stub(address,{ archive.inputStream() },archive.length())
        val installed=ReliefDownload.transfer(address,ReliefPack.DOBROGEA,cache,store,{_,_->},{n,total ->
            assertEquals(archive.length(),requireNotNull(total))
            assertTrue(n>=received)
            received=n
        }) { stub }
        assertEquals(archive.length(),received)
        assertTrue(stub.disconnected)
        assertEquals(Dobrogea.hashes,installed.hashes)
        assertEquals(installed.hashes,store.restore()!!.hashes)
        assertTrue(cache.listFiles()!!.isEmpty())
    }
}
