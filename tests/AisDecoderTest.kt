package ro.radioiot.control
import kotlin.math.*
fun main(){
    // Type 1 position report at a known point, transported as HDLC bytes LSB first.
    val b=ByteArray(21)
    fun put(at:Int,n:Int,v:Long){for(i in 0 until n){val bit=(v ushr (n-1-i)) and 1;val pos=at+i;b[pos/8]=(b[pos/8].toInt() or (bit.toInt() shl (7-pos%8))).toByte()}}
    put(0,6,1);put(8,30,264123456);put(50,10,123);put(61,28,(28.65*600000).roundToLong());put(89,27,(44.17*600000).roundToLong());put(116,12,1234)
    check(AisDecoder.parse(b)?.contains("264123456")==true)
    var crc=0xffff;for(v in b)for(i in 0..7){val mix=(crc xor (v.toInt() ushr i)) and 1;crc=crc ushr 1;if(mix!=0)crc=crc xor 0x8408}
    crc=crc xor 0xffff
    val bits=mutableListOf<Int>();fun flag(){for(i in 0..7)bits.add((0x7e ushr i) and 1)}
    repeat(8){flag();val data=b+byteArrayOf(crc.toByte(),(crc ushr 8).toByte());var ones=0
        data.forEach{v->for(i in 0..7){val bit=(v.toInt() ushr i) and 1;bits.add(bit);ones=if(bit==1)ones+1 else 0;if(ones==5){bits.add(0);ones=0}}};flag()}
    var sign=1.0;val levels=DoubleArray(bits.size){i->if(bits[i]==0)sign=-sign;sign}
    val found=mutableListOf<String>();val d=AisDecoder{found.add(it)}
    for(i in 0 until levels.size*5){val v=levels[i/5];d.feed(v*.48,48000.0)}
    check(found.any{it.contains("264123456")&&it.contains("44.17000")}){found}
    println("PASS AIS NRZI HDLC CRC and position: ${found.first()}")
}
