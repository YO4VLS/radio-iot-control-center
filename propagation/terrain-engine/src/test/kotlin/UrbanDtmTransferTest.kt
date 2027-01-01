import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ro.radioiot.propagation.terrain.UrbanDtmTransfer
import java.io.*
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class UrbanDtmTransferTest {
    @get:Rule val folder=TemporaryFolder()
    private fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b)
    private fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
    private val body=ByteArray(128) { (it%17).toByte() }.let { it+sha(it) }
    private val entry=UrbanDtmTransfer.Entry(body.takeLast(32).toByteArray().hex(),sha(body).hex(),body.size.toLong(),
        UrbanDtmTransfer.address("https://example.test/region.rpldtm"))
    private fun manifest(vararg rows:String)=("RPLDTM-MANIFEST1\n"+rows.joinToString("\n")+"\n").byteInputStream()
    private fun row(e:UrbanDtmTransfer.Entry=entry)="${e.packageSha}\t${e.fileSha}\t${e.bytes}\t${e.url}"
    private class Stub(url:URL,private val body:ByteArray,private val size:Long,private val status:Int=200,
                       private val encoding:String?=null):HttpURLConnection(url) {
        var opened=false;var closed=false
        override fun connect() {}
        override fun disconnect() { closed=true }
        override fun usingProxy()=false
        override fun getResponseCode()=status
        override fun getContentLengthLong()=size
        override fun getContentEncoding()=encoding
        override fun getInputStream():InputStream { opened=true;return body.inputStream() }
    }
    @Test fun manifestLimitsAndOnlyHttps() {
        val parsed=UrbanDtmTransfer.parse(manifest(row())).single()
        assertEquals(entry.packageSha,parsed.packageSha);assertEquals(entry.fileSha,parsed.fileSha)
        assertEquals(entry.bytes,parsed.bytes);assertEquals(entry.url.toExternalForm(),parsed.url.toExternalForm())
        for(bad in listOf("http://example.test/x.rpldtm","https://u:p@example.test/x.rpldtm","https://example.test/x.rpldtm?token=1",
            "https://example.test/x.rpldtm#fragment","https://example.test/x.zip","file:///x.rpldtm")) {
            assertTrue(runCatching { UrbanDtmTransfer.address(bad) }.isFailure)
        }
        assertTrue(runCatching { UrbanDtmTransfer.parse(manifest(row(),row())) }.isFailure)
        assertTrue(runCatching { UrbanDtmTransfer.parse(manifest(row(entry.copy(bytes=99999999)))) }.isFailure)
        assertTrue(runCatching { UrbanDtmTransfer.parse(manifest(row().replace(entry.fileSha,"z".repeat(64)))) }.isFailure)
    }
    @Test fun exactBytesThenInstallAndCleanup() {
        val cache=folder.newFolder();val stub=Stub(entry.url,body,-1)
        var received=0L
        val result=UrbanDtmTransfer.receive(entry,cache,{false},{received=it},{ file ->
            assertArrayEquals(body,file.readBytes());"installed"
        }) { stub }
        assertEquals("installed",result);assertEquals(entry.bytes,received)
        assertTrue(stub.closed);assertFalse(stub.instanceFollowRedirects);assertTrue(cache.listFiles()!!.isEmpty())
    }
    @Test fun refusalDoesNotCallInstaller() {
        val cache=folder.newFolder()
        val altered=body.clone().apply { this[0]=42 }
        for(stub in listOf(Stub(entry.url,body,entry.bytes,302),Stub(entry.url,body,entry.bytes+1),Stub(entry.url,body,entry.bytes,encoding="gzip"),
            Stub(entry.url,altered,entry.bytes),Stub(entry.url,body.copyOf(body.size-1),-1),Stub(entry.url,body+1.toByte(),-1))) {
            val failure=runCatching { UrbanDtmTransfer.receive(entry,cache,{false},{},{ error("installer must not run") }) { stub } }
            assertTrue(failure.isFailure && failure.exceptionOrNull() !is IllegalStateException)
            assertTrue(stub.closed);assertTrue(cache.listFiles()!!.isEmpty())
        }
        val wrong=entry.copy(packageSha="0".repeat(64))
        val stub=Stub(entry.url,body,entry.bytes)
        var installed=false
        assertTrue(runCatching { UrbanDtmTransfer.receive(wrong,cache,{false},{},{ installed=true }) { stub } }.isFailure)
        assertFalse(installed);assertTrue(cache.listFiles()!!.isEmpty())
    }
    @Test fun cancelledBeforeConnectionOrInstall() {
        val cache=folder.newFolder()
        var connected=false
        val result=runCatching { UrbanDtmTransfer.receive(entry,cache,{true},{},{ fail("unexpected install") }) { connected=true;Stub(entry.url,body,entry.bytes) } }
        assertTrue(result.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertFalse(connected);assertTrue(cache.listFiles()!!.isEmpty())
        var cancelled=false;var installed=false
        val stub=Stub(entry.url,body,entry.bytes)
        val after=runCatching { UrbanDtmTransfer.receive(entry,cache,{cancelled},{cancelled=true},{installed=true}) { stub } }
        assertTrue(after.exceptionOrNull() is java.util.concurrent.CancellationException)
        assertFalse(installed);assertTrue(stub.closed);assertTrue(cache.listFiles()!!.isEmpty())
    }
    @Test fun crossLanguagePacketValidatesAfterTransport() {
        val fixture=generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .map { File(it,"propagation-runtime/src/androidTest/assets/urban-dtm-synthetic.b64") }.first { it.isFile }
        val packet=java.util.Base64.getMimeDecoder().decode(fixture.readBytes())
        val e=UrbanDtmTransfer.Entry(packet.takeLast(32).toByteArray().hex(),sha(packet).hex(),packet.size.toLong(),entry.url)
        val cache=folder.newFolder();val stub=Stub(entry.url,packet,packet.size.toLong())
        val dtm=UrbanDtmTransfer.receive(e,cache,{false},{},{ f -> f.inputStream().use { ro.radioiot.propagation.terrain.UrbanDtm.read(it) } }) { stub }
        assertEquals(e.packageSha,dtm.sha);assertEquals("Synthetic vertical datum",dtm.datum)
        assertEquals(20.0,dtm.elevation(ro.radioiot.propagation.api.GeoPoint(44.17,28.65)).elevationM!!,1e-8)
    }
}
