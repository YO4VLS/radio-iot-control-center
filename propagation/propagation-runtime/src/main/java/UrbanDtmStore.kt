package ro.radioiot.propagationlab

import android.util.AtomicFile
import ro.radioiot.propagation.terrain.UrbanDtm
import java.io.*

/** Only one local DTM; a corrupt candidate never replaces the previous copy. */
internal class UrbanDtmStore(file:File) {
    private val atomic=AtomicFile(file)
    @Synchronized fun replace(stream:InputStream):UrbanDtm {
        val out=ByteArrayOutputStream()
        val buffer=ByteArray(65536)
        while(true) {
            if(Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            val n=stream.read(buffer)
            if(n<0) break
            require(n>0 && out.size()+n<=UrbanDtm.MAX_BYTES)
            out.write(buffer,0,n)
        }
        val bytes=out.toByteArray()
        val parsed=UrbanDtm.read(bytes.inputStream())
        val target=atomic.startWrite()
        try {
            target.write(bytes)
            atomic.finishWrite(target)
        } catch(e:Exception) {
            atomic.failWrite(target);throw e
        }
        require(restore()?.sha==parsed.sha) { "DTM_WRITE" }
        return parsed
    }
    @Synchronized fun restore():UrbanDtm? {
        val raw=try { atomic.openRead() } catch(_:FileNotFoundException) { return null }
        return raw.use { UrbanDtm.read(it) }
    }
    @Synchronized fun clear() { atomic.delete() }
}
