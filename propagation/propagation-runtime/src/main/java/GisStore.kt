package ro.radioiot.propagationlab

import android.util.AtomicFile
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest

/** Private, bounded copy of user-selected GeoJSON. No content URI or remote request
 * is needed after import. A failed parse or write preserves the previous batch. */
internal class GisStore(file:File) {
    private val atomic=AtomicFile(file)
    private val magic=0x52504c47
    private val max=1048576
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)

    @Synchronized fun replace(count:Int,open:(Int)->InputStream):LocalMap {
        require(count in 1..LocalMap.MAX_FILES)
        val data=List(count) { i ->
            open(i).use { stream ->
                val out=java.io.ByteArrayOutputStream()
                val buf=ByteArray(8192)
                while(true) {
                    if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
                    val n=stream.read(buf)
                    if(n<0) break
                    require(n>0 && out.size()+n<=max)
                    out.write(buf,0,n)
                }
                out.toByteArray()
            }
        }
        val parsed=LocalMap.readBatch(count) { data[it].inputStream() }
        val target=atomic.startWrite()
        try {
            val out=DataOutputStream(target)
            out.writeInt(magic);out.writeInt(count)
            for(bytes in data) {
                out.writeInt(bytes.size);out.write(hash(bytes));out.write(bytes)
            }
            out.flush()
            atomic.finishWrite(target)
        } catch(e:Exception) {
            atomic.failWrite(target);throw e
        }
        return parsed
    }

    @Synchronized fun restore():LocalMap? {
        val raw=try { atomic.openRead() } catch(_:FileNotFoundException) { return null }
        val data=DataInputStream(raw).use { input ->
            require(input.readInt()==magic)
            val count=input.readInt()
            require(count in 1..LocalMap.MAX_FILES)
            List(count) {
                val n=input.readInt()
                require(n in 1..max)
                val expected=ByteArray(32).also(input::readFully)
                val bytes=ByteArray(n).also(input::readFully)
                require(MessageDigest.isEqual(expected,hash(bytes))) { "GIS_SHA" }
                bytes
            }.also { require(input.read()==-1) }
        }
        return LocalMap.readBatch(data.size) { data[it].inputStream() }
    }

    @Synchronized fun clear() { atomic.delete() }
}
