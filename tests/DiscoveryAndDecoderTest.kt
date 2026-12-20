package ro.radioiot.control
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.math.*
fun main(){
    val ip="192.168.1.2"
    val ev=DeviceDiscovery.ssdp(ip,"HTTP/1.1 200 OK\r\nLOCATION: http://192.168.1.2:80/device.xml\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\nSERVER: Test\r\n")!!
    check(ev.url.endsWith("/device.xml"))
    check(DeviceDiscovery.sameHostUrl("http://8.8.8.8/",ip)==null)
    check(DeviceDiscovery.sameHostUrl("http://user:pass@192.168.1.2/",ip)==null)
    val onvif=DeviceDiscovery.onvif(ip,"""<d:ProbeMatch xmlns:d="urn:discovery"><d:Types>dn:NetworkVideoTransmitter</d:Types><d:Scopes>onvif://www.onvif.org/name/TestCamera</d:Scopes><d:XAddrs>http://192.168.1.2/onvif/device_service</d:XAddrs></d:ProbeMatch>""".toByteArray())!!
    check(onvif.name=="TestCamera")
    check(DeviceDiscovery.onvif(ip,"<!DOCTYPE test [<!ENTITY x SYSTEM 'file:///etc/passwd'>]><test>&x;</test>".toByteArray())==null)
    check(DeviceDiscovery.profile(FoundHost(ip,"TCP",listOf(554)),listOf(onvif)).kind.contains("ONVIF"))
    ServerSocket(0).use{server->
        val worker=thread{server.accept().use{s->val reader=s.getInputStream().bufferedReader();while(reader.readLine()?.isNotEmpty()==true){};val body="v=0\r\nm=video 0 RTP/AVP 96\r\n";s.getOutputStream().write(("RTSP/1.0 200 OK\r\nCSeq: 1\r\nContent-Type: application/sdp\r\nContent-Length: ${body.length}\r\n\r\n"+body).toByteArray())}}
        val r=DeviceDiscovery.rtsp("127.0.0.1",server.localPort,"/test",true)
        check(r?.source=="RTSP video");worker.join()
    }
    val wire=MqttWire.packet(0x30,ByteArray(350){it.toByte()});val (h,body)=MqttWire.read(wire.inputStream());check(h==0x30&&body.size==350)
    check(MqttWire.read(MqttWire.connect("user","pw").inputStream()).first==0x10)
    val msg="8D40621D58C382D690C8AC2863A7".chunked(2).map{it.toInt(16).toByte()}.toByteArray()
    check(ModeS.crc(msg)==0);check(ModeS.decode(msg)?.contains("40621D")==true)
    val bad=msg.clone();bad[5]=(bad[5].toInt() xor 1).toByte();check(ModeS.decode(bad)==null)
    // Synthetic 2.4 MS/s ADS-B Manchester pulse train, split across buffers.
    val signal=ByteArray(900){128.toByte()}
    for(i in 0 until 360){
        val t=i/2.4-10
        val pulse=if(t<0)false else if(t<8) listOf(0.0,1.0,3.5,4.5).any{t>=it&&t<it+0.5} else if(t<120){val v=t-8;val bit=floor(v).toInt();val one=(msg[bit/8].toInt() shr (7-bit%8)) and 1==1;(v-bit<.5)==one}else false
        if(pulse)signal[2*i]=240.toByte()
    }
    val decoded=mutableListOf<String>();val adsb=AdsbDecoder{decoded.add(it)};adsb.feed(signal.copyOfRange(0,200));adsb.feed(signal.copyOfRange(200,signal.size))
    check(decoded.any{it.contains("40621D")})
    println("ADS-B synthetic detector: ${decoded.size} frames")
    fun addr(s:String,last:Boolean):ByteArray=s.padEnd(6).map{(it.code shl 1).toByte()}.toByteArray()+byteArrayOf((0x60 or if(last)1 else 0).toByte())
    val payload=addr("APRS",false)+addr("YO4VLS",true)+byteArrayOf(3,0xf0.toByte())+"test".toByteArray()
    val fcs=Ax25.crc(payload) xor 0xffff;val frame=payload+byteArrayOf(fcs.toByte(),(fcs shr 8).toByte())
    var ones=0;val bits=mutableListOf<Int>();for(b in frame)for(i in 0..7){val v=(b.toInt() shr i) and 1;bits.add(v);if(v==1){ones++;if(ones==5){bits.add(0);ones=0}}else ones=0}
    check(Ax25.frame(bits)?.contentEquals(frame)==true);check(Ax25.text(frame)=="YO4VLS>APRS:test")
    val flag=listOf(0,1,1,1,1,1,1,0);val raw=List(12){flag}.flatten()+bits+flag+flag
    var tone=0;var phase=0.0;val pcm=mutableListOf<Short>()
    for(bit in raw){if(bit==0)tone=1-tone;repeat(40){phase+=2*PI*(if(tone==1)1200 else 2200)/48000;pcm.add((sin(phase)*10000).toInt().toShort())}}
    val aprs=mutableListOf<String>();AfskAprs{aprs.add(it)}.feed(pcm.toShortArray());check(aprs.contains("YO4VLS>APRS:test"))
    println("Discovery, RTSP, MQTT framing, Mode-S CRC, APRS synthetic tests passed")
}
