import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ro.radioiot.propagation.terrain.WorkspaceArchive
import java.io.*
import java.util.concurrent.CancellationException

class WorkspaceArchiveTest {
    @get:Rule val folder=TemporaryFolder()
    private val project="project/00000000-0000-0000-0000-000000000001.json"
    private val gis="gis/layers.bin"
    private fun source(key:String,bytes:ByteArray)=WorkspaceArchive.Source(key,bytes.size.toLong()){bytes.inputStream()}
    private fun archive(vararg entries:WorkspaceArchive.Source)=ByteArrayOutputStream().also {
        WorkspaceArchive.write(entries.toList(),it)
    }.toByteArray()
    @Test fun streamRoundTrip() {
        val terrain=ByteArray(1201*1201*2) { (it%251).toByte() }
        val data=archive(source(project,"test".toByteArray()),source("hgt/N44E028.HGT",terrain))
        val stage=folder.newFolder()
        val records=WorkspaceArchive.read(data.inputStream(),stage)
        assertEquals(listOf(project,"hgt/N44E028.HGT"),records.map{it.key})
        assertArrayEquals("test".toByteArray(),records[0].file.readBytes())
        assertArrayEquals(terrain,records[1].file.readBytes())
        assertTrue(records.all { it.file.parentFile==stage })
    }
    @Test fun tamperingTruncationAndTrailingBytesAreRejected() {
        val good=archive(source(project,ByteArray(16){7}))
        for(bad in listOf(good.copyOf(good.size-1),good+0.toByte(),
            good.clone().apply { this[size-33]=(this[size-33].toInt() xor 1).toByte() },
            good.clone().apply { this[25]=(this[25].toInt() xor 1).toByte() })) {
            val stage=folder.newFolder()
            assertTrue(runCatching{ WorkspaceArchive.read(bad.inputStream(),stage) }.isFailure)
            assertTrue(stage.listFiles()!!.isEmpty())
        }
    }
    @Test fun traversalAndDuplicateAndDeclaredLimits() {
        for(key in listOf("../secret","project/../../secret","hgt/N44E028.HGT/evil","gis/other.bin","dtm/../../x")) {
            assertTrue(runCatching{ archive(source(key,byteArrayOf(1))) }.isFailure)
        }
        assertTrue(runCatching { archive(source(gis,byteArrayOf(1)),source(gis,byteArrayOf(2))) }.isFailure)
        assertTrue(runCatching { archive(WorkspaceArchive.Source(project,5L*1024*1024){error("must preflight")}) }.isFailure)
        assertTrue(runCatching { archive(source("hgt/N44E028.HGT",byteArrayOf(1))) }.isFailure)
    }
    @Test fun shortOrLongInputRejected() {
        for(n in listOf(1L,3L)) {
            assertTrue(runCatching { archive(WorkspaceArchive.Source(gis,n){byteArrayOf(1,2).inputStream()}) }.isFailure)
        }
    }
    @Test fun cancellationAndStageIsolation() {
        val data=archive(source(gis,ByteArray(200000)))
        val stage=folder.newFolder();var checks=0
        val result=runCatching { WorkspaceArchive.read(data.inputStream(),stage){++checks>2} }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertTrue(stage.listFiles()!!.isEmpty())
        val sentinel=File(stage,"keep").apply{writeText("original")}
        assertTrue(runCatching{WorkspaceArchive.read(data.inputStream(),stage)}.isFailure)
        assertEquals("original",sentinel.readText())
        assertTrue(runCatching{WorkspaceArchive.write(listOf(source(gis,byteArrayOf(1))),ByteArrayOutputStream()){true}}.exceptionOrNull() is CancellationException)
    }
    @Test fun rejectOversizedCountBeforeExtraction() {
        val raw=ByteArrayOutputStream().also{ DataOutputStream(it).apply{write("RPLBACKUP1\n".toByteArray());writeInt(Int.MAX_VALUE)} }.toByteArray()
        val stage=folder.newFolder()
        assertTrue(runCatching{WorkspaceArchive.read(raw.inputStream(),stage)}.isFailure)
        assertTrue(stage.listFiles()!!.isEmpty())
    }
}
