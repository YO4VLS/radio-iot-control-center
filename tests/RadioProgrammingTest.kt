package ro.radioiot.control
fun main(){
    check(YaesuCat.tune(14234560L).contentEquals(byteArrayOf(1,0x42,0x34,0x56,1)))
    check(YaesuCat.parse(byteArrayOf(1,0x42,0x34,0x56,1))==CatStatus(14234560,"USB"))
    check(runCatching{YaesuCat.parse(byteArrayOf(1,0x42,0x3f,0x56,1))}.isFailure)
    check(SerialDivisor.ftdi(9600)==0x4138&&SerialDivisor.ftdi(4800)==625&&SerialDivisor.ftdi(38400)==0xc04e)
    val c=RadioChannel(1,"Repetor, \"test\"",439075000,"NFM","-",7600000,"text\nlinia 2",mapOf("Tone" to "Tone","rToneFreq" to "88.5"))
    val csv=ChannelCsv.export(listOf(c));val rows=ChannelCsv.import(csv)
    check(rows.single().name==c.name&&rows.single().hz==c.hz&&rows.single().fields["rToneFreq"]=="88.5"&&rows.single().comment==c.comment)
    check(K5Protocol.crc("123456789".toByteArray())==0x31c3)
    val payload=byteArrayOf(0x15,5,4,0,1,2,3,4)
    val encoded=K5Protocol.frame(payload)
    val wire=object:RadioWire{var at=0;override fun write(data:ByteArray){};override fun read(timeout:Int):ByteArray{val end=minOf(at+3,encoded.size);return encoded.copyOfRange(at,end).also{at=end}}}
    check(K5Protocol.read(SerialFrames(wire)).contentEquals(payload))
    check(K5Protocol.channelRegion(0,128)&&K5Protocol.channelRegion(0x1bc0,16)&&!K5Protocol.channelRegion(0x1d00,16)&&!K5Protocol.channelRegion(0xc70,32))
    val b=ByteArray(0xe600);val bb=java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN);bb.putInt(0,0x20002000);bb.putInt(4,0x101); "2.01.23".toByteArray().copyInto(b,8192)
    val fw=K5Firmware.inspect(b);check(fw.version=="2.01.23"&&K5Firmware.page(fw,0).size==272)
    check(runCatching{K5Firmware.inspect(ByteArray(0xe600))}.isFailure&&runCatching{K5Firmware.page(fw,0xf000)}.isFailure)
    println("PASS CAT BCD, USB divisors, CHIRP CSV, UV-K5 framing, protected regions, RAW firmware boundaries")
}
