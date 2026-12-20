package ro.radioiot.control
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque

fun main(){
    val p=AprsPacket("YO4VLS-9","APZRIO",listOf("WIDE1-1","WIDE2-1"),AprsProtocol.beacon(44.45,28.55,'/','>',"test"))
    check(AprsProtocol.decode(AprsProtocol.encode(p))==p)
    val raw=AprsProtocol.encode(p);val frames=mutableListOf<ByteArray>()
    val d=KissDecoder{c,b->check(c==0);frames.add(b)}
    val k=KissDecoder.encode(raw+byteArrayOf(0xc0.toByte(),0xdb.toByte()))
    k.forEach{d.feed(byteArrayOf(it))};check(frames.single().contentEquals(raw+byteArrayOf(0xc0.toByte(),0xdb.toByte())))
    d.feed(byteArrayOf(0xc0.toByte(),0,0xdb.toByte(),0x11,0xc0.toByte()));check(frames.size==1)
    val pos=AprsProtocol.position(p)!!;check(kotlin.math.abs(pos.lat-44.45)<.00001&&kotlin.math.abs(pos.lon-28.55)<.00001)
    check(AprsProtocol.position(p.copy(info=AprsProtocol.beacon(-35.5,-120.25)))?.lon==-120.25)
    check(AprsProtocol.parse(p.line())==p)
    val m=AprsProtocol.readMessage(AprsProtocol.message("YO4VLS-9","hello","42"))!!
    check(m.to=="YO4VLS-9"&&m.text=="hello"&&m.id=="42")
    check(AprsProtocol.readMessage(AprsProtocol.ack("YO4VLS-9","42"))?.ack=="42")
    check(AprsProtocol.gate(p,"YO4VLS-10")!!.contains(",qAO,YO4VLS-10:"))
    check(AprsProtocol.gate(p.copy(path=listOf("NOGATE")),"YO4VLS-10")==null)
    check(AprsProtocol.gate(p.copy(info="}thirdparty"),"YO4VLS-10")==null)
    val bits=0x123456;val pulse=(23 downTo 0).map{if(bits shr it and 1==1)1200 to 400 else 400 to 1200}
    check(OokPwm.decode(pulse)==bits)
    val image=ByteArray(48)
    image[0]=0xe9.toByte();image[1]=1;image[12]=9
    ByteBuffer.wrap(image,28,4).order(ByteOrder.LITTLE_ENDIAN).putInt(4)
    image[32]=1;image[33]=2;image[34]=3;image[35]=4;image[47]=(0xef xor 1 xor 2 xor 3 xor 4).toByte()
    check(EspImage.validate(image)==9)
    val bad=image.clone();bad[32]=0;check(runCatching{EspImage.validate(bad)}.isFailure)
    val replies=ArrayDeque<ByteArray>();val operations=mutableListOf<Int>()
    // Mock ROM exchange, verify safe sequence, chip/security checks and final MD5.
    val romParser=KissDecoder{dir,data->
        check(dir==0);val op=data[0].toInt() and 255;operations.add(op)
        val body=when(op){
            0x14->ByteArray(20).apply{this[12]=9}
            0x13->EspImage.hash(image,"MD5").toByteArray()
            else->byteArrayOf()
        }+ByteArray(4)
        val h=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put(1).put(op.toByte()).putShort(body.size.toShort()).putInt(0).array()
        replies.add(KissDecoder.encode(h.copyOfRange(1,h.size)+body,1))
    }
    val rom=EspRom({replies.poll()?:byteArrayOf()},{romParser.feed(it)})
    rom.flashS3(image,0x10000,4*1024*1024){}
    check(operations==listOf(8,0x14,0x0d,0x0b,2,3,0x13))
    println("APRS AX.25, fragmented KISS, messaging, beacon, gate filters, OOK and simulated ESP ROM/MD5 passed")
}
