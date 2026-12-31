package ro.radioiot.control

import kotlin.math.*

/** AIS 9600 bps: NFM discriminator -> 48 kHz -> parallel symbol timing -> NRZI -> HDLC.
 * Only CRC-valid packets are emitted. Experimental single-channel receiver, not navigational equipment.
 */
class AisDecoder(private val news:(TrafficNews)->Unit={},private val emit:(String)->Unit){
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
        // Phases next to each other often read the same packet; it counts once.
        val now=System.nanoTime();if(message!=lastPacket||now-lastAt>1_000_000_000L){lastPacket=message;lastAt=now;AisWords.read(bytes)?.let(news);emit(message)}
    }
    companion object{
        /** One line for the journal. A type without a verified layout tells only who transmitted; a damaged one gives nothing. */
        fun parse(b:ByteArray):String?{
            val mmsi=AisWords.mmsi(b)?:return null;val type=AisWords.type(b);val label="AIS tip $type • MMSI $mmsi"
            if(type !in AisWords.known)return "$label • doar antet, structură neverificată"
            val words=AisWords.line(AisWords.read(b)?:return null);return if(words.isEmpty())label else "$label • $words"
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
