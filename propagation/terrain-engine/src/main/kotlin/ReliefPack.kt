package ro.radioiot.propagation.terrain

import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.net.HttpURLConnection
import javax.net.ssl.HttpsURLConnection
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** The five already audited packages; no downloaded manifest can change their expected bytes. */
enum class ReliefPack(val label:String,val archive:String,val hashes:Map<String,String>,val preview:String,val maxBytes:Int) {
    DOBROGEA("Dobrogea","dobrogea-v1.zip",Dobrogea.hashes,"N44E028.HGT",6*1024*1024),
    MUNTENIA("Muntenia centrală","muntenia-v1.zip",Muntenia.hashes,"N44E026.HGT",6*1024*1024),
    MOLDOVA("Moldova","moldova-v1.zip",Moldova.hashes,"N47E027.HGT",6*1024*1024),
    ARDEAL("Ardeal","ardeal-v1.zip",Ardeal.hashes,"N46E023.HGT",6638738),
    EXTENSION("Extensie România","romania-ext-v1.zip",RomaniaExtension.hashes,"N45E021.HGT",RomaniaExtension.SIZE);

    fun install(input:InputStream,cache:File,store:Regions,progress:(Int,Int)->Unit):Region = when(this) {
        DOBROGEA -> Dobrogea.install(input,cache,store,progress)
        MUNTENIA -> Muntenia.install(input,cache,store,progress)
        MOLDOVA -> Moldova.install(input,cache,store,progress)
        ARDEAL -> Ardeal.install(input,cache,store,progress)
        EXTENSION -> RomaniaExtension.install(input,cache,store,progress)
    }

    companion object {
        const val TILE_BYTES=1201*1201*2
        /** Existing private terrain is unchanged on any mismatch or cancellation. */
        fun activate(packs:Set<ReliefPack>,store:Regions,open:(String)->InputStream,progress:(Int,Int)->Unit):Region {
            require(packs.isNotEmpty())
            val selected = packs.flatMap { it.hashes.entries }.associate { it.key to it.value }.toSortedMap()
            return store.add(selected.map { (name,expected) ->
                name to {
                    val bytes=ByteArray(TILE_BYTES)
                    val sha=MessageDigest.getInstance("SHA-256")
                    open(name).use { input ->
                        var n=0
                        while(n<bytes.size) {
                            if(Thread.currentThread().isInterrupted) throw CancellationException()
                            val count=input.read(bytes,n,bytes.size-n)
                            require(count>0) { "PACK" }
                            sha.update(bytes,n,count);n+=count
                        }
                        require(input.read()==-1) { "PACK" }
                    }
                    require(sha.digest().joinToString("") { "%02x".format(it) }==expected) { "PACK" }
                    bytes.inputStream()
                }
            },progress)
        }
    }
}

/** Explicit, one-shot HTTPS transport for the exact audited ZIP; no automatic location lookup,
 * cookies, redirects, authorization headers, saved credentials or trust-policy override. */
object ReliefDownload {
    fun url(raw:String):URL {
        require(raw.length in 1..2048 && raw==raw.trim()) { "URL" }
        val uri=try { URI(raw) } catch (_:Exception) { throw IllegalArgumentException("URL") }
        require(uri.scheme.equals("https",ignoreCase=true) && uri.host!=null &&
            uri.rawUserInfo==null && uri.rawQuery==null && uri.rawFragment==null &&
            uri.rawPath.isNotEmpty() && uri.rawPath.endsWith(".zip",ignoreCase=true)) { "URL" }
        return uri.toURL()
    }

    fun install(raw:String,pack:ReliefPack,cache:File,store:Regions,
                progress:(Int,Int)->Unit,downloadProgress:(Long,Long?)->Unit):Region =
        transfer(url(raw),pack,cache,store,progress,downloadProgress) { address ->
            address.openConnection() as HttpsURLConnection
        }

    internal fun transfer(address:URL,pack:ReliefPack,cache:File,store:Regions,
                          progress:(Int,Int)->Unit,downloadProgress:(Long,Long?)->Unit,
                          connect:(URL)->HttpURLConnection):Region {
        require(address.protocol.equals("https",ignoreCase=true))
        val conn=connect(address)
        try {
            conn.instanceFollowRedirects=false
            conn.connectTimeout=15000
            conn.readTimeout=15000
            conn.useCaches=false
            conn.requestMethod="GET"
            conn.setRequestProperty("Accept","application/zip, application/octet-stream")
            conn.setRequestProperty("Accept-Encoding","identity")
            // No redirect, even to another HTTPS host.
            require(conn.responseCode==HttpURLConnection.HTTP_OK) { "NETWORK" }
            val encoding=conn.contentEncoding
            require(encoding==null || encoding.equals("identity",ignoreCase=true)) { "NETWORK" }
            val length=conn.contentLengthLong.takeIf { it>=0 }
            require(length==null || length in 1..pack.maxBytes.toLong()) { "PACK" }
            conn.inputStream.use { input ->
                var bytes=0L
                var last=-262144L
                val stream=object:java.io.FilterInputStream(input) {
                    fun count(n:Int) {
                        if(n<0) {
                            require(length==null || length==bytes) { "NETWORK" }
                            downloadProgress(bytes,length)
                            return
                        }
                        if(Thread.currentThread().isInterrupted) throw CancellationException()
                        bytes+=n
                        require(bytes<=pack.maxBytes) { "PACK" }
                        if(bytes-last>=262144L) { last=bytes;downloadProgress(bytes,length) }
                    }
                    override fun read():Int {
                        val value=`in`.read();count(if(value<0) -1 else 1);return value
                    }
                    override fun read(b:ByteArray,off:Int,len:Int):Int {
                        val n=`in`.read(b,off,len);count(n);return n
                    }
                }
                return pack.install(stream,cache,store,progress)
            }
        } finally { conn.disconnect() }
    }
}
