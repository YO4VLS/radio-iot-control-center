package ro.radioiot.propagation.terrain

import java.io.*
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/**
 * Portable, uncompressed, bounded stream. The final SHA-256 covers the header,
 * record names, lengths and data. It detects corruption, not authenticity.
 * No record name ever becomes a filesystem path during extraction.
 */
object WorkspaceArchive {
    private val magic="RPLBACKUP1\n".toByteArray(Charsets.US_ASCII)
    private const val MIB=1024L*1024
    const val MAX_BYTES=400*MIB
    const val MAX_ENTRIES=97
    enum class Kind(val maxCount:Int) { PROJECT(24), HGT(64), GIS(1), DTM(8) }
    data class Source(val key:String,val bytes:Long,val open:()->InputStream)
    data class Record(val key:String,val file:File) {
        val kind get()=kindOf(key)
        val name get()=key.substringAfter('/')
    }
    fun kindOf(key:String):Kind = when {
        Regex("project/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json").matches(key)->Kind.PROJECT
        Regex("hgt/[NS][0-9]{2}[EW][0-9]{3}\\.HGT").matches(key)->Kind.HGT
        key=="gis/layers.bin"->Kind.GIS
        Regex("dtm/[0-9a-f]{64}\\.rpldtm").matches(key)->Kind.DTM
        else->throw IllegalArgumentException("BACKUP_KEY")
    }
    private fun length(kind:Kind,n:Long) {
        require(when(kind) {
            Kind.PROJECT -> n in 1L..4*MIB
            Kind.HGT -> n==1201L*1201*2 || n==3601L*3601*2
            Kind.GIS -> n in 1..4*MIB+152
            Kind.DTM -> n in 128..UrbanDtm.MAX_BYTES.toLong()
        }) { "BACKUP_SIZE" }
    }
    private class Limits {
        private val keys=mutableSetOf<String>()
        private val counts=mutableMapOf<Kind,Int>()
        private val sizes=mutableMapOf<Kind,Long>()
        private var total=0L
        fun add(key:String,n:Long) {
            val kind=kindOf(key);length(kind,n)
            require(keys.add(key) && keys.size<=MAX_ENTRIES) { "BACKUP_DUPLICATE" }
            val count=counts.getOrDefault(kind,0)+1
            require(count<=kind.maxCount) { "BACKUP_LIMIT" }
            counts[kind]=count
            val sum=sizes.getOrDefault(kind,0L)+n
            require(kind!=Kind.DTM || sum<=32*MIB) { "BACKUP_LIMIT" }
            require(kind!=Kind.HGT || sum<=Regions.LIMIT) { "BACKUP_LIMIT" }
            sizes[kind]=sum;total+=n
            require(total<=MAX_BYTES) { "BACKUP_LIMIT" }
        }
    }
    private fun cancelCheck(cancel:()->Boolean) {
        if(cancel() || Thread.currentThread().isInterrupted) throw CancellationException()
    }
    private fun copy(input:InputStream,out:OutputStream,n:Long,cancel:()->Boolean) {
        var rest=n
        val buf=ByteArray(65536)
        while(rest>0) {
            cancelCheck(cancel)
            val read=input.read(buf,0,minOf(rest,buf.size.toLong()).toInt())
            require(read>0) { "BACKUP_TRUNCATED" }
            out.write(buf,0,read);rest-=read
        }
    }
    fun write(entries:List<Source>,output:OutputStream,cancel:()->Boolean={false}) {
        require(entries.size in 1..MAX_ENTRIES) { "BACKUP_EMPTY" }
        val limits=Limits();entries.forEach { limits.add(it.key,it.bytes) }
        val digest=MessageDigest.getInstance("SHA-256")
        val hashing=DigestOutputStream(output,digest)
        val out=DataOutputStream(hashing)
        out.write(magic);out.writeInt(entries.size)
        for(entry in entries) {
            cancelCheck(cancel)
            val key=entry.key.toByteArray(Charsets.US_ASCII)
            require(key.size in 1..100)
            out.writeByte(key.size);out.write(key);out.writeLong(entry.bytes)
            entry.open().use { source ->
                copy(source,out,entry.bytes,cancel)
                require(source.read()==-1) { "BACKUP_SIZE" }
            }
        }
        cancelCheck(cancel)
        hashing.on(false);out.write(digest.digest());out.flush()
    }

    /** Caller supplies a NEW private staging directory. Any failure removes only files created here. */
    fun read(input:InputStream,staging:File,cancel:()->Boolean={false}):List<Record> {
        require(staging.isDirectory && staging.listFiles()?.isEmpty()==true)
        val created=mutableListOf<File>()
        try {
            val digest=MessageDigest.getInstance("SHA-256")
            val hashing=DigestInputStream(input,digest)
            val src=DataInputStream(hashing)
            require(ByteArray(magic.size).also(src::readFully).contentEquals(magic)) { "BACKUP_FORMAT" }
            val count=src.readInt()
            require(count in 1..MAX_ENTRIES) { "BACKUP_LIMIT" }
            val limits=Limits()
            val records=List(count) { i ->
                cancelCheck(cancel)
                val size=src.readUnsignedByte()
                require(size in 1..100)
                val key=ByteArray(size).also(src::readFully).toString(Charsets.US_ASCII)
                val bytes=src.readLong();limits.add(key,bytes)
                val file=File(staging,"record-$i")
                require(file.createNewFile())
                created+=file
                file.outputStream().use { out -> copy(src,out,bytes,cancel);out.fd.sync() }
                Record(key,file)
            }
            cancelCheck(cancel)
            hashing.on(false)
            val expected=ByteArray(32).also(src::readFully)
            require(MessageDigest.isEqual(expected,digest.digest()) && src.read()==-1) { "BACKUP_SHA" }
            return records
        } catch(e:Exception) {
            created.forEach { it.delete() }
            throw e
        }
    }
}
