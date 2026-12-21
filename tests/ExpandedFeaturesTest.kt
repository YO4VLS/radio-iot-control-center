package ro.radioiot.control
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*
fun main(){
    check(InterfaceIdentity.nameHint("rmnet1").contains("probabile"))
    check(InterfaceIdentity.nameHint("swlan0").contains("posibil"))
    check(BleIdentity.classify("L430C_09FF",byteArrayOf(),emptySet(),emptySet()).kind.contains("Iluminat"))
    check(BleIdentity.classify("",byteArrayOf(),emptySet(),setOf(6)).confidence=="Necunoscută")
    val f=WeatherData.normalize("test","s","temperature",68.0,"°F",100)!!
    check(abs(f.value-20)<.0001)
    check(WeatherData.normalize("test","s","humidity",120.0,"%",100)==null)
    check(WeatherData.normalize("test","s","pressure",101325.0,"Pa",100)!!.value==1013.25)
    WeatherData.clear();WeatherData.bthome("t",byteArrayOf(0x40,2,0xd0.toByte(),7,3,0x88.toByte(),0x13))
    check(WeatherData.latest().any{it.kind=="Temperatură"&&it.value==20.0})
    check(WeatherData.latest().any{it.kind=="Umiditate"&&it.value==50.0})
    val key="ab".repeat(32);val msg=MeshCoreProtocol.direct(key,"test",123456L)
    check(msg.size==17&&msg[0].toInt()==2&&MeshCoreProtocol.u32(msg,3)==123456L&&MeshCoreProtocol.hex(msg.copyOfRange(7,13))=="ab".repeat(6))
    val contact=ByteArray(148);contact[0]=3;contact[33]=1;contact[35]=2;"TEST".toByteArray().copyInto(contact,100)
    ByteBuffer.wrap(contact).order(ByteOrder.LITTLE_ENDIAN).putInt(132,12345).putInt(136,44_000_000).putInt(140,28_000_000)
    check(MeshCoreProtocol.contact(contact)?.let{it.name=="TEST"&&it.hops==2&&it.latitude==44.0}==true)
    check(MeshCoreProtocol.contact(ByteArray(8))==null)
    val d=MeshCoreProtocol.channel(0,"Hi",42)
    check(d[0].toInt()==3&&MeshCoreProtocol.u32(d,3)==42L)
    val wave=ArrayList<Short>();var phase=0.0;var exact=0.0
    fun tone(hz:Double,ms:Double){exact+=ms*48;val end=exact.roundToInt();while(wave.size<end){wave.add((sin(phase)*16000).toInt().toShort());phase=(phase+2*PI*hz/48000)%(2*PI)}}
    // synthetic VIS Martin M1 then 3 scanlines with red, green, blue.
    tone(1900.0,300.0);tone(1200.0,10.0);tone(1900.0,300.0);tone(1200.0,30.0)
    val vis=44;for(i in 0..6)tone(if(vis and (1 shl i)!=0)1100.0 else 1300.0,30.0)
    tone(if(Integer.bitCount(vis)%2==1)1100.0 else 1300.0,30.0);tone(1200.0,30.0)
    repeat(4){tone(1200.0,4.862);tone(1500.0,.572);tone(1500.0,146.432);tone(1500.0,.572);tone(1500.0,146.432);tone(1500.0,.572);tone(2300.0,146.432);tone(1500.0,.572)}
    val img=SstvRx.decode(wave.toShortArray(),48000,null)
    check(img.mode.vis==44&&img.rows>=2){"SSTV rows ${img.rows}"}
    val pixel=img.pixels[160+320];check((pixel shr 16 and 255)>200&&(pixel shr 8 and 255)<35&&(pixel and 255)<35){"SSTV pixel ${pixel.toUInt().toString(16)}"}
    RadioAudioTap.start(1);RadioAudioTap.feed(shortArrayOf(1,2,3));check(RadioAudioTap.stop().contentEquals(shortArrayOf(1,2,3)))
    println("ExpandedFeaturesTest OK: mesh frames, weather, BLE hints, SSTV VIS + pixels, audio fan-out")
}
