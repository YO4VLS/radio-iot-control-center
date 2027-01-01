package ro.radioiot.propagation.terrain

import java.io.*
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import javax.net.ssl.HttpsURLConnection

/** Local, user-authorized manifest. Hashes provide integrity, not trust or licensing. */
object UrbanDtmTransfer {
    const val MAX_ENTRIES=8
    const val MAX_TOTAL=32L*1024*1024
    private const val MAGIC="RPLDTM-MANIFEST1"
    private val hash=Regex("[0-9a-f]{64}")
    data class Entry(val packageSha:String,val fileSha:String,val bytes:Long,val url:URL)
    fun address(raw:String):URL {
        require(raw.length in 1..2048 && raw==raw.trim()) { "DTM_URL" }
        val uri=URI(raw)
        require(uri.scheme.equals("https",ignoreCase=true) && uri.host!=null && uri.rawUserInfo==null &&
            uri.rawQuery==null && uri.rawFragment==null && uri.rawPath.endsWith(".rpldtm",ignoreCase=true)) { "DTM_URL" }
        return uri.toURL()
    }
    fun parse(input:InputStream):List<Entry> {
        val bytes=ByteArrayOutputStream();val buf=ByteArray(4096)
        while(true) {
            val n=input.read(buf);if(n<0) break
            require(n>0 && bytes.size()+n<=32768) { "DTM_MANIFEST" }
            bytes.write(buf,0,n)
        }
        val text=bytes.toByteArray().decodeToString(throwOnInvalidSequence=true)
        val lines=text.replace("\r\n","\n").removeSuffix("\n").split('\n')
        require(lines.firstOrNull()==MAGIC && lines.size in 2..MAX_ENTRIES+1) { "DTM_MANIFEST" }
        val entries=lines.drop(1).map { line ->
            val parts=line.split('\t');require(parts.size==4 && hash.matches(parts[0]) && hash.matches(parts[1]) &&
                Regex("[1-9][0-9]{0,8}").matches(parts[2])) { "DTM_MANIFEST" }
            val size=parts[2].toLong();require(size in 128..UrbanDtm.MAX_BYTES.toLong()) { "DTM_MANIFEST" }
            Entry(parts[0],parts[1],size,address(parts[3]))
        }
        require(entries.sumOf { it.bytes }<=MAX_TOTAL && entries.map { it.packageSha }.distinct().size==entries.size &&
            entries.map { it.url.toExternalForm() }.distinct().size==entries.size) { "DTM_MANIFEST" }
        return entries
    }
    /** Runs only after explicit user consent; no background discovery or location request. */
    fun <T> download(entry:Entry,cache:File,cancel:()->Boolean,progress:(Long)->Unit,install:(File)->T):T =
        receive(entry,cache,cancel,progress,install) { it.openConnection() as HttpsURLConnection }

    internal fun <T> receive(entry:Entry,cache:File,cancel:()->Boolean,progress:(Long)->Unit,install:(File)->T,
                             connect:(URL)->HttpURLConnection):T {
        require(address(entry.url.toExternalForm()).toExternalForm()==entry.url.toExternalForm() &&
            hash.matches(entry.packageSha) && hash.matches(entry.fileSha) && entry.bytes in 128..UrbanDtm.MAX_BYTES.toLong())
        val deadline=System.nanoTime()+java.util.concurrent.TimeUnit.MINUTES.toNanos(5)
        fun checkCancelled() {
            if(cancel() || Thread.currentThread().isInterrupted) throw CancellationException()
            require(System.nanoTime()-deadline<0) { "DTM_NETWORK_TIMEOUT" }
        }
        checkCancelled()
        require(cache.isDirectory || cache.mkdirs())
        val temp=File.createTempFile("rpl-dtm-",".part",cache)
        try {
            val conn=connect(entry.url)
            try {
                conn.instanceFollowRedirects=false;conn.connectTimeout=15000;conn.readTimeout=15000
                conn.useCaches=false;conn.requestMethod="GET"
                conn.setRequestProperty("Accept","application/octet-stream")
                conn.setRequestProperty("Accept-Encoding","identity")
                require(conn.responseCode==HttpURLConnection.HTTP_OK) { "DTM_NETWORK" }
                require(conn.contentEncoding==null || conn.contentEncoding.equals("identity",true)) { "DTM_NETWORK" }
                val declared=conn.contentLengthLong
                require(declared<0 || declared==entry.bytes) { "DTM_SIZE" }
                checkCancelled()
                val digest=MessageDigest.getInstance("SHA-256");var seen=0L;var last=0L
                conn.inputStream.use { input -> temp.outputStream().use { out ->
                    val buf=ByteArray(65536)
                    while(true) {
                        checkCancelled()
                        val n=input.read(buf);if(n<0) break
                        require(n>0 && seen+n<=entry.bytes) { "DTM_SIZE" }
                        digest.update(buf,0,n);out.write(buf,0,n);seen+=n
                        if(seen-last>=262144L) { last=seen;progress(seen) }
                    }
                } }
                require(seen==entry.bytes) { "DTM_SIZE" }
                require(digest.digest().hex()==entry.fileSha) { "DTM_FILE_SHA" }
                // The verified whole-file hash also covers the internal SHA trailer.
                // UrbanDtm.read then validates the complete packet before installation.
                val tail=ByteArray(32)
                RandomAccessFile(temp,"r").use { file -> file.seek(seen-32);file.readFully(tail) }
                require(tail.hex()==entry.packageSha) { "DTM_PACKAGE_SHA" }
                progress(seen)
            } finally { conn.disconnect() }
            checkCancelled()
            return install(temp)
        } finally { temp.delete() }
    }
    private fun ByteArray.hex()=joinToString("") { "%02x".format(it) }
}
