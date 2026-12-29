package ro.radioiot.control

import kotlin.math.*

/** AIS 9600 bps: NFM discriminator -> 48 kHz -> parallel symbol timing -> NRZI -> HDLC.
 * Only CRC-valid packets are emitted. Experimental single-channel receiver, not navigational equipment.
 */
class AisDecoder(private val emit:(String)->Unit){
    private val ring=DoubleArray(5);private var samples=0;private var sum=0.0
    private var clock=0.0;private var old=0.0;private var dc=0.0
    private val timing=Array(5){Phase()}
    private var lastPacket="";private var lastAt=0L
    fun feed(value:Double,rate:Double){
        if(rate<48000)return
        // Remove slow carrier offset; do not apply speech deemphasis or the voice lowpass.
        dc+=(value-dc)*.0004
        val v=value-dc
        val before=clock;clock+=48000
        if(clock>=rate){val f=((rate-before)/48000).coerceIn(0.0,1.0);clock-=rate;sample(old+(v-old)*f)}
        old=v
    }
    private fun sample(s:Double){
        val idx=samples%5;sum+=s-ring[idx];ring[idx]=s;samples=(samples+1) and 0x7fffffff
        timing[idx].symbol(sum>=0)
    }
    private inner class Phase{
        var previous=false;var seen=false;var shift=0;var started=false;var count=0
        val raw=IntArray(2048)
        fun symbol(sign:Boolean){
            if(!seen){seen=true;previous=sign;return}
            val bit=if(sign==previous)1 else 0;previous=sign
            shift=((shift shl 1) or bit) and 255
            if(started){if(count>=raw.size){started=false;count=0}else raw[count++]=bit}
            if(shift==0x7e){
                if(started&&count>=8+16+16)decode(raw,count-8)
                started=true;count=0
            }
        }
    }
    private fun decode(raw:IntArray,len:Int){
        var ones=0;val bits=IntArray(len);var n=0
        for(i in 0 until len){
            val bit=raw[i]
            if(ones==5){if(bit!=0)return;ones=0;continue}
            bits[n++]=bit;ones=if(bit==1)ones+1 else 0
        }
        if(n%8!=0||n<40)return
        var crc=0xffff
        for(i in 0 until n){val mix=(crc xor bits[i]) and 1;crc=crc ushr 1;if(mix!=0)crc=crc xor 0x8408}
        if(crc!=0xf0b8)return
        val bytes=ByteArray(n/8-2)
        for(i in 0 until bytes.size*8)bytes[i/8]=(bytes[i/8].toInt() or (bits[i] shl (i%8))).toByte()
        val message=parse(bytes)?:return
        val now=System.nanoTime();if(message!=lastPacket||now-lastAt>1_000_000_000L){lastPacket=message;lastAt=now;emit(message)}
    }
    companion object{
        fun parse(b:ByteArray):String?{
            fun get(at:Int,len:Int):Long{require(at+len<=b.size*8);var v=0L;for(i in at until at+len)v=(v shl 1) or ((b[i/8].toInt() ushr (7-i%8)) and 1).toLong();return v}
            fun signed(at:Int,len:Int):Long{val v=get(at,len);return if(v and (1L shl(len-1))!=0L)v-(1L shl len)else v}
            fun field(at:Int,len:Int):String{
                return (0 until len/6).map{val v=get(at+it*6,6).toInt();if(v<32)(v+64).toChar()else v.toChar()}.joinToString("").trim(' ','@')}
            return runCatching{
                val type=get(0,6).toInt();val mmsi=get(8,30);require(mmsi in 100000000..999999999)
                require(type in 1..28)
                val label="AIS tip $type • MMSI $mmsi"
                // Only interpret fields for layouts whose length we can check.
                val lengthsOk = when (type) {
                    1, 2, 3, 18 -> b.size == 21
                    19 -> b.size == 39
                    5 -> b.size == 53
                    24 -> when (get(38, 2)) {
                        0L -> b.size == 20 || b.size == 21
                        1L -> b.size == 21
                        else -> false
                    }
                    else -> return@runCatching "$label • doar antet, structură neverificată"
                }
                require(lengthsOk)
                when(type){
                    1,2,3,18,19->{
                        val pos=if(type==18||type==19)57 else 61;val lon=signed(pos,28)/600000.0;val lat=signed(pos+28,27)/600000.0
                        val speed=get(if(type==18||type==19)46 else 50,10);val course=get(pos+55,12)
                        require(course <= 3600)
                        require(abs(lat) <= 90 || lat == 91.0)
                        require(abs(lon) <= 180 || lon == 181.0)
                        label+(if(abs(lat)<=90&&abs(lon)<=180)" • %.5f, %.5f".format(java.util.Locale.US,lat,lon)else " • poziție indisponibilă")+
                            (if(speed<1023)" • %.1f kn".format(speed/10.0)else "")+(if(course<3600)" • %.1f°".format(course/10.0)else "")
                    }
                    5->label+" • "+field(112,120)
                    24->if(get(38,2)==0L)label+" • "+field(40,120)else label
                    else->label
                }
            }.getOrNull()
        }
    }
}

/** Context of the IQ block completing an HDLC frame, never the current UI selection. */
internal fun aisJournal(message: String, hz: Long, source: String, blockEndMs: Long): String {
    val channel = when (hz) {
        161_975_000L -> "AIS 1"
        162_025_000L -> "AIS 2"
        else -> "acord nestandard, recepție AIS neconfirmată"
    }
    val receiver = when (source) {
        "rtl-native" -> "RTL-SDR USB"
        "hack" -> "HackRF USB"
        "rtl" -> "rtl_tcp local"
        "tcp" -> "rtl_tcp"
        else -> "SDR"
    }
    return "${java.time.Instant.ofEpochMilli(blockEndMs)} • $receiver • $hz Hz NFM • $channel • CRC valid • $message"
}
