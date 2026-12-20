package ro.radioiot.control
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.io.ByteArrayOutputStream

object EspImage{
    fun hash(b:ByteArray,algo:String="SHA-256")=MessageDigest.getInstance(algo).digest(b).joinToString(""){"%02x".format(it.toInt() and 255)}
    fun u32(b:ByteArray,i:Int)=ByteBuffer.wrap(b,i,4).order(ByteOrder.LITTLE_ENDIAN).int
    fun chip(b:ByteArray):Int?=if(b.size>=24&&(b[0].toInt() and 255)==0xe9)(b[12].toInt() and 255) or ((b[13].toInt() and 255) shl 8)else null
    fun validate(b:ByteArray):Int{
        val chip=chip(b)?:error("Nu este imagine ESP validă")
        val n=b[1].toInt() and 255;require(n in 1..16);var i=24;var checksum=0xef
        repeat(n){require(i<=b.size-8);val len=u32(b,i+4);i+=8;require(len>=0&&len<=b.size-i);for(j in i until i+len)checksum=checksum xor (b[j].toInt() and 255);i+=len}
        val check=(i or 15);require(check<b.size&&b[check].toInt() and 255==checksum){"Checksum ESP invalid"}
        if(b[23].toInt()==1){require(check+33<=b.size);require(MessageDigest.getInstance("SHA-256").digest(b.copyOfRange(0,check+1)).contentEquals(b.copyOfRange(check+1,check+33))){"Digest SHA-256 imagine invalid"};require(b.size==check+33){"Imagine concatenată/semnată/partiție neacceptată"}}
        else require(b.size==check+1){"Imagine concatenată sau format necunoscut"}
        return chip
    }
}
class EspRom(private val read:(Int)->ByteArray,private val write:(ByteArray)->Unit){
    private val frames=java.util.ArrayDeque<ByteArray>()
    private val parser=KissDecoder{cmd,b->frames.add(byteArrayOf(cmd.toByte())+b)}
    private fun words(vararg x:Int)=ByteBuffer.allocate(x.size*4).order(ByteOrder.LITTLE_ENDIAN).apply{x.forEach{putInt(it)}}.array()
    fun command(op:Int,data:ByteArray,checksum:Int=0,timeoutMs:Int=4000):ByteArray{
        frames.clear()
        val h=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put(0).put(op.toByte()).putShort(data.size.toShort()).putInt(checksum).array()
        write(KissDecoder.encode(h.copyOfRange(1,h.size)+data,0))
        val end=System.nanoTime()+timeoutMs*1000000L
        while(System.nanoTime()<end){
            if(Thread.currentThread().isInterrupted)error("Operațiune întreruptă")
            if(frames.isEmpty()){parser.feed(read(200));continue}
            val r=frames.removeFirst();if(r.size<12||r[0].toInt()!=1||(r[1].toInt() and 255)!=op)continue
            val len=(r[2].toInt() and 255) or ((r[3].toInt() and 255) shl 8);require(len>=4&&r.size==8+len){"Răspuns ROM invalid"}
            require(r[r.size-4].toInt()==0&&r[r.size-3].toInt()==0){"ROM a refuzat comanda 0x%02X".format(op)}
            return r.copyOfRange(8,r.size-4)
        };error("ROM timeout 0x%02X".format(op))
    }
    fun sync(){command(8,byteArrayOf(7,7,0x12,0x20)+ByteArray(32){0x55},timeoutMs=5000)}
    fun security():Int{
        val r=command(0x14,byteArrayOf());require(r.size==20){"Tip ESP neconfirmat sau ROM incompatibil"}
        val flags=EspImage.u32(r,0);val counter=r[4].toInt() and 255
        require(flags and 5==0&&Integer.bitCount(counter)%2==0){"Secure Boot / Secure Download / Flash Encryption: scriere blocată"}
        return EspImage.u32(r,12)
    }
    /** S3 single app image only, existing partition address and capacity must be independently verified by user. */
    fun flashS3(image:ByteArray,offset:Int,flashSize:Int,progress:(String)->Unit){
        require(EspImage.validate(image)==9){"Doar imagine ESP32-S3"}
        require(image[14].toInt()==0&&image[15].toInt()==0&&image[16].toInt()==0&&((image[17].toInt() and 255) or ((image[18].toInt() and 255) shl 8)) in listOf(0,65535)){"Imagine cu limită de revizie: folosește esptool oficial"}
        require(offset>=0x10000&&offset%4096==0&&offset.toLong()+((image.size+4095)/4096)*4096L<=flashSize){"Offset/dimensiune flash invalidă"}
        sync();require(security()==9){"Cipul conectat nu este ESP32-S3"}
        command(0x0d,words(0,0));command(0x0b,words(0,flashSize,65536,4096,256,0xffff))
        val block=1024;val count=(image.size+block-1)/block
        progress("Ștergere regiune aplicație…")
        command(2,words(image.size,count,block,offset,0),timeoutMs=120000)
        for(i in 0 until count){val b=ByteArray(block){0xff.toByte()};image.copyInto(b,0,i*block,minOf((i+1)*block,image.size));var sum=0xef;for(v in b)sum=sum xor (v.toInt() and 255)
            command(3,words(block,i,0,0)+b,sum,10000);if(i%16==0||i==count-1)progress("Scriere ${i+1}/$count")
        }
        progress("Verific MD5 flash…")
        val md5=command(0x13,words(offset,image.size,0,0),timeoutMs=120000).toString(Charsets.US_ASCII).trim()
        require(md5.equals(EspImage.hash(image,"MD5"),true)){"MD5 flash diferit; nu reporni înainte de recuperare"}
        // Stay in ROM until user manually resets the board.
        progress("MD5 verificat. Poți reporni manual placa.")
    }
}
