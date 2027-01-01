package ro.radioiot.propagationlab

import android.util.AtomicFile
import ro.radioiot.propagation.terrain.UrbanDtm
import ro.radioiot.propagation.terrain.UrbanDtmMosaic
import ro.radioiot.propagation.terrain.UrbanDtmTransfer
import java.io.*

internal data class UrbanLibraryState(val tiles:List<UrbanDtm> = emptyList(),val damaged:List<String> = emptyList(),val bytes:Long=0) {
    val datums get()=tiles.map { it.datum }.distinct().sorted()
    fun mosaic(selected:String?):UrbanDtmMosaic? = (selected?.takeIf { it in datums } ?: datums.singleOrNull())
        ?.let { UrbanDtmMosaic(tiles,it) }
}

/** Bounded content-addressed private collection. Each crop is verified separately,
 * so a damaged crop does not invalidate the other regions. Old single-crop files
 * migrate only after the new copy is verified. No auto eviction. */
internal class UrbanDtmLibrary(private val dir:File,private val legacy:File?=null) {
    companion object {
        const val MAX_TILES=8
        const val MAX_BYTES=32L*1024*1024
        private val name=Regex("[0-9a-f]{64}\\.rpldtm")
    }
    private fun files():List<File> {
        if(!dir.exists()) return emptyList()
        require(dir.isDirectory)
        return requireNotNull(dir.listFiles()).map { it.name.removeSuffix(".bak") }
            .filter { name.matches(it) }.distinct().sorted().map { File(dir,it) }
    }
    private fun rawSize(f:File)=maxOf(f.length(),File(f.path+".bak").length())
    private fun load(f:File):UrbanDtm=AtomicFile(f).openRead().use { UrbanDtm.read(it) }.also {
        require(f.name==it.sha+".rpldtm") { "DTM_NAME" }
    }
    @Synchronized fun restore():UrbanLibraryState {
        val found=files();val tiles=mutableListOf<UrbanDtm>();val damaged=mutableListOf<String>()
        var accepted=0L
        for(f in found) {
            val size=rawSize(f)
            if(size !in 1..UrbanDtm.MAX_BYTES.toLong() || tiles.size>=MAX_TILES || accepted+size>MAX_BYTES) {
                damaged+=f.name;continue
            }
            val tile=runCatching { load(f) }.getOrNull()
            if(tile==null) damaged+=f.name else { tiles+=tile;accepted+=size }
        }
        return UrbanLibraryState(tiles.toList(),damaged.toList(),found.sumOf(::rawSize))
    }
    private fun packet(input:InputStream):ByteArray {
        val out=ByteArrayOutputStream();val buf=ByteArray(65536)
        while(true) {
            if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            val n=input.read(buf);if(n<0) break
            require(n>0 && out.size()+n<=UrbanDtm.MAX_BYTES)
            out.write(buf,0,n)
        }
        return out.toByteArray()
    }
    @Synchronized fun add(input:InputStream,expectedSha:String?=null):UrbanDtm {
        val bytes=packet(input)
        val tile=UrbanDtm.read(bytes.inputStream())
        require(expectedSha==null || tile.sha==expectedSha) { "DTM_PACKAGE_SHA" }
        require(dir.isDirectory || dir.mkdirs())
        val target=File(dir,tile.sha+".rpldtm")
        val found=files()
        if(target in found && runCatching { load(target).sha==tile.sha }.getOrDefault(false)) return tile
        require(found.count { it!=target }<MAX_TILES && found.filter { it!=target }.sumOf(::rawSize)+bytes.size<=MAX_BYTES) { "DTM_LIBRARY_LIMIT" }
        val atomic=AtomicFile(target);val output=atomic.startWrite()
        try { output.write(bytes);atomic.finishWrite(output) }
        catch(e:Exception) { atomic.failWrite(output);throw e }
        require(load(target).sha==tile.sha) { "DTM_WRITE" }
        return tile
    }
    /** A deduplicated download must match the complete manifest entry, not only its payload name. */
    @Synchronized fun matches(entry:UrbanDtmTransfer.Entry):Boolean {
        require(name.matches(entry.packageSha+".rpldtm"))
        val file=File(dir,entry.packageSha+".rpldtm")
        if(file !in files()) return false
        val tile=runCatching { load(file) }.getOrNull() ?: return false
        val digest=java.security.MessageDigest.getInstance("SHA-256")
        var bytes=0L
        AtomicFile(file).openRead().use { input ->
            val buf=ByteArray(65536)
            while(true) { val n=input.read(buf);if(n<0) break;require(n>0);digest.update(buf,0,n);bytes+=n }
        }
        require(tile.sha==entry.packageSha && bytes==entry.bytes && digest.digest().joinToString("") { "%02x".format(it) }==entry.fileSha) { "DTM_MANIFEST_HASH" }
        return true
    }
    @Synchronized fun delete(filename:String) {
        require(name.matches(filename))
        AtomicFile(File(dir,filename)).delete()
        require(files().none { it.name==filename })
    }
    @Synchronized fun migrateLegacy() {
        val old=legacy ?: return
        if(!old.exists() && !File(old.path+".bak").exists()) return
        AtomicFile(old).openRead().use { add(it) }
        // add() validates the new file or a deduplicated, verified existing copy.
        UrbanDtmStore(old).clear()
    }
}
