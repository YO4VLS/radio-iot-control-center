package ro.radioiot.control
import kotlin.math.*
fun main(){
    // Type 1 position report at a known point, transported as HDLC bytes LSB first.
    val b=ByteArray(21)
    fun put(at:Int,n:Int,v:Long){for(i in 0 until n){val bit=(v ushr (n-1-i)) and 1;val pos=at+i;b[pos/8]=(b[pos/8].toInt() or (bit.toInt() shl (7-pos%8))).toByte()}}
    put(0,6,1);put(8,30,264123456);put(50,10,123);put(61,28,(28.65*600000).roundToLong());put(89,27,(44.17*600000).roundToLong());put(116,12,1234)
    check(AisDecoder.parse(b)?.contains("264123456")==true)
    check(AisDecoder.parse(b.copyOf(20)) == null)
    check(AisDecoder.parse(b.copyOf(22)) == null)
    fun typed(type: Int, bytes: Int) = b.copyOf(bytes).also { it[0] = (type shl 2).toByte() }
    for (type in listOf(0, 29, 63)) check(AisDecoder.parse(typed(type, 21)) == null)
    for ((type, size) in listOf(5 to 53, 18 to 21, 19 to 39)) {
        val frame = typed(type, size).also { it.fill(0, 5) }
        check(AisDecoder.parse(frame) != null)
        check(AisDecoder.parse(frame.copyOf(size - 1)) == null)
    }
    check(AisDecoder.parse(typed(24, 20)) != null)
    check(AisDecoder.parse(typed(24, 21)) != null)
    check(AisDecoder.parse(typed(24, 20).also { it[4] = 1 }) == null)
    check(AisDecoder.parse(typed(24, 21).also { it[4] = 2 }) == null)
    check(AisDecoder.parse(typed(8, 21))!!.contains("doar antet"))
    check(AisDecoder.parse(typed(28, 21))!!.contains("doar antet"))
    val first = aisJournal("test", 161975000, "rtl-native", 0)
    val next = aisJournal("test", 420050000, "hack", 1000)
    check("161975000 Hz NFM" in first && "RTL-SDR USB" in first && "AIS 1" in first)
    check("420050000 Hz NFM" in next && "neconfirmată" in next && "00:00:01Z" in next)
    check("AIS 2" in aisJournal("test", 162025000, "tcp", 2))
    val original = b.copyOf()
    put(116,12,3601)
    check(AisDecoder.parse(b) == null)
    original.copyInto(b)
    var crc=0xffff;for(v in b)for(i in 0..7){val mix=(crc xor (v.toInt() ushr i)) and 1;crc=crc ushr 1;if(mix!=0)crc=crc xor 0x8408}
    crc=crc xor 0xffff
    fun receive(fcs: Int): List<String> {
        val bits=mutableListOf<Int>();fun flag(){for(i in 0..7)bits.add((0x7e ushr i) and 1)}
        repeat(8){flag();val data=b+byteArrayOf(fcs.toByte(),(fcs ushr 8).toByte());var ones=0
            data.forEach{v->for(i in 0..7){val bit=(v.toInt() ushr i) and 1;bits.add(bit);ones=if(bit==1)ones+1 else 0;if(ones==5){bits.add(0);ones=0}}};flag()}
        var sign=1.0;val levels=DoubleArray(bits.size){i->if(bits[i]==0)sign=-sign;sign}
        val found=mutableListOf<String>();val d=AisDecoder{found.add(it)}
        for(i in 0 until levels.size*5){val v=levels[i/5];d.feed(v*.48,48000.0)}
        return found
    }
    check(receive(crc xor 1).isEmpty())
    val found = receive(crc)
    check(found.any{it.contains("264123456")&&it.contains("44.17000")}){found}
    println("PASS AIS NRZI HDLC CRC and position: ${found.first()}")
}
