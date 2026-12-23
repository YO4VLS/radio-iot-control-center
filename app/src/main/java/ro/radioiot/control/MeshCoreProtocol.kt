package ro.radioiot.control
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** MeshCore Companion Radio Protocol, LE UART frame boundaries. Protocol 3 subset. */
object MeshCoreProtocol {
    data class Contact(val key:String,val type:Int,val name:String,val hops:Int,val last:Long,val latitude:Double,val longitude:Double)
    fun hex(b:ByteArray)=b.joinToString(""){String.format(Locale.US,"%02x",it.toInt() and 255)}
    fun u32(b:ByteArray,off:Int)=ByteBuffer.wrap(b,off,4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
    fun i32(b:ByteArray,off:Int)=ByteBuffer.wrap(b,off,4).order(ByteOrder.LITTLE_ENDIAN).int
    fun str(b:ByteArray,from:Int,to:Int=b.size)=b.copyOfRange(from,to).takeWhile{it!=0.toByte()}.toByteArray().toString(Charsets.UTF_8)
    fun start()=byteArrayOf(1,3,0,0,0,0,0,0)+"RadioIoT".toByteArray()
    fun query()=byteArrayOf(22,3)
    fun direct(key:String,text:String,now:Long):ByteArray {
        require(key.matches(Regex("[0-9a-fA-F]{64}")))
        val b=text.toByteArray(Charsets.UTF_8);require(b.size in 1..160&&!text.contains('\u0000'))
        return byteArrayOf(2,0,0)+ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(now.toInt()).array()+key.take(12).chunked(2).map{it.toInt(16).toByte()}.toByteArray()+b
    }
    fun channel(index:Int,text:String,now:Long):ByteArray{
        // Conservative bound; firmware also accounts for own advert name.
        val b=text.toByteArray(Charsets.UTF_8);require(index in 0..255&&b.size in 1..110&&!text.contains('\u0000'))
        return byteArrayOf(3,0,index.toByte())+ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(now.toInt()).array()+b
    }
    fun contact(b:ByteArray):Contact?{
        if(b.size<148||(b[0].toInt() and 255) !in listOf(3,0x8a))return null
        return Contact(hex(b.copyOfRange(1,33)),b[33].toInt() and 255,str(b,100,132),(b[35].toInt() and 255).let{if(it==255)-1 else it and 63},u32(b,132),i32(b,136)/1e6,i32(b,140)/1e6)
    }
    fun received(b:ByteArray):String?{
        if(b.isEmpty())return null
        val code=b[0].toInt() and 255;val v3=code==16||code==17;val o=if(v3)4 else 1
        val direct=code==7||code==16
        if(!direct&&code!=8&&code!=17)return null
        val n=if(direct)6 else 1;val off=o+n
        if(b.size<off+6)return null
        val who=if(direct)"Contact "+hex(b.copyOfRange(o,o+n)) else "Canal "+(b[o].toInt() and 255)
        val hops=(b[off].toInt() and 255).let{if(it==255)it else it and 63};val time=u32(b,off+2)
        return "$who • "+(if(hops==255)"direct" else "$hops hop-uri")+(if(v3)" • SNR "+b[1].toInt()/4.0+" dB" else "")+" • "+java.time.Instant.ofEpochSecond(time)+"\n"+str(b,off+6)
    }
}
