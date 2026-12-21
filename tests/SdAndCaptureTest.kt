package ro.radioiot.control
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
fun main(){
    val c=MassStorageBot.cbw(17,MassStorageBot.rw(0x28,257,8),4096,true)
    check(c.size==31&&String(c,0,4)=="USBC"&&c[12]==0x80.toByte()&&c[15]==0x28.toByte())
    val csw=ByteBuffer.allocate(13).order(ByteOrder.LITTLE_ENDIAN).putInt(0x53425355).putInt(17).putInt(0).put(0).array()
    MassStorageBot.validateCsw(csw,17);check(runCatching{MassStorageBot.validateCsw(csw,18)}.isFailure)
    val raw=ByteArray(1024);raw[510]=0x55;raw[511]=0xaa.toByte()
    val info=MassStorageBot.inspect(ByteArrayInputStream(raw),{true},{})
    check(info.bytes==1024L&&info.sha.length==64)
    check(runCatching{MassStorageBot.inspect(ByteArrayInputStream(ByteArray(1024)),{true},{})}.isFailure)
    val cap=SdrCapture(false,100000000,8000000);cap.pcm(shortArrayOf(-100,0,100));val out=ByteArrayOutputStream();cap.write(out)
    val wav=out.toByteArray();check(String(wav,0,4)=="RIFF"&&String(wav,36,4)=="data"&&wav.size==50)
    check(ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).getInt(40)==6)
    val events=mutableListOf<String>();val d=DtmfDecoder{events.add(it)}
    d.feed(ShortArray(4800){i->(6000*(sin(2*PI*770*i/48000)+sin(2*PI*1336*i/48000))).toInt().toShort()})
    d.feed(ShortArray(4800));d.feed(ShortArray(4800){i->(6000*(sin(2*PI*941*i/48000)+sin(2*PI*1477*i/48000))).toInt().toShort()})
    check(events==listOf("DTMF: 5","DTMF: #")){events}
    println("BOT framing, invalid CSW, raw image inspection, WAV and DTMF passed")
}
