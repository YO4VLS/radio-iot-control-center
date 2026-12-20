package ro.radioiot.control
import java.io.*
import java.net.*
import javax.net.ssl.*
import java.util.UUID

object MqttWire{
    fun utf(s:String):ByteArray{val b=s.toByteArray(Charsets.UTF_8);require(b.size<=65535&&!s.contains('\u0000'));return byteArrayOf((b.size shr 8).toByte(),b.size.toByte())+b}
    fun packet(header:Int,body:ByteArray):ByteArray{require(body.size<=1048576);var n=body.size;val out=ByteArrayOutputStream();out.write(header);do{var b=n%128;n/=128;if(n>0)b=b or 128;out.write(b)}while(n>0);out.write(body);return out.toByteArray()}
    fun read(input:InputStream,head:Int=input.read()):Pair<Int,ByteArray>{require(head>=0){"Conexiune închisă"};var size=0;var factor=1;for(i in 0..3){val b=input.read();require(b>=0);size+=(b and 127)*factor;require(size<=1048576);if(b and 128==0){val out=ByteArray(size);DataInputStream(input).readFully(out);return head to out};factor*=128};error("Pachet MQTT invalid")}
    fun connect(user:String,pass:String):ByteArray{
        require(user.isNotBlank()||pass.isEmpty())
        var flags=2;if(user.isNotBlank())flags=flags or 128;if(pass.isNotEmpty())flags=flags or 64
        val body=utf("MQTT")+byteArrayOf(4,flags.toByte(),0,30)+utf("RadioIoT-"+UUID.randomUUID().toString().take(12))+(if(user.isNotBlank())utf(user)else byteArrayOf())+(if(pass.isNotEmpty())utf(pass)else byteArrayOf())
        return packet(0x10,body)
    }
}
class MqttClient(private val status:(String)->Unit,private val message:(String,String)->Unit){
    @Volatile private var socket:Socket?=null
    @Volatile private var ready=false
    @Volatile private var cancelled=false
    private var id=0
    @Synchronized private fun send(p:ByteArray){val s=socket?:error("Neconectat");s.getOutputStream().write(p);s.getOutputStream().flush()}
    fun run(host:String,port:Int,tls:Boolean,user:String,pass:String){
        try{
            if(cancelled)return
            val base=Socket();socket=base;check(!cancelled);base.connect(InetSocketAddress(host,port),4000);base.soTimeout=5000
            if(tls){val s=(SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(base,host,port,true) as SSLSocket;s.sslParameters=s.sslParameters.apply{endpointIdentificationAlgorithm="HTTPS"};socket=s;s.startHandshake()}
            val s=socket?:return;send(MqttWire.connect(user,pass));val input=s.getInputStream()
            val ack=MqttWire.read(input);require(ack.first==0x20&&ack.second.size==2&&ack.second[1].toInt()==0){"CONNACK refuzat: ${ack.second.lastOrNull()}"};ready=true;status("Conectat MQTT 3.1.1")
            var lastPing=System.nanoTime();s.soTimeout=1000
            while(ready&&!cancelled){
                val head=try{input.read()}catch(_:SocketTimeoutException){-2}
                if(head==-1)break
                if(head>=0){
                    s.soTimeout=5000;val (h,b)=MqttWire.read(input,head);s.soTimeout=1000
                    when(h shr 4){
                        3->{if(b.size>=2){val n=((b[0].toInt() and 255) shl 8) or (b[1].toInt() and 255);val qos=(h shr 1) and 3;val off=2+n+if(qos>0)2 else 0
                            if(off<=b.size){message(b.copyOfRange(2,2+n).toString(Charsets.UTF_8),b.copyOfRange(off,b.size).toString(Charsets.UTF_8).take(8192));if(qos==1)send(MqttWire.packet(0x40,b.copyOfRange(2+n,4+n)))}
                        }}
                        9->status(if(b.lastOrNull()==0.toByte())"Abonare acceptată (QoS 0)" else "Abonare refuzată")
                    }
                }
                if(System.nanoTime()-lastPing>15_000_000_000L){send(byteArrayOf(0xc0.toByte(),0));lastPing=System.nanoTime()}
            }
        }catch(e:Exception){if(!cancelled)status("MQTT: "+(e.message?:e.javaClass.simpleName))}
        finally{ready=false;runCatching{socket?.close()};socket=null;if(!cancelled)status("MQTT deconectat")}
    }
    @Synchronized fun subscribe(topic:String){check(ready);require(topic.isNotBlank());id=(id%65535)+1;send(MqttWire.packet(0x82,byteArrayOf((id shr 8).toByte(),id.toByte())+MqttWire.utf(topic)+byteArrayOf(0)))}
    fun publish(topic:String,payload:String){check(ready);require(topic.isNotBlank()&&!topic.contains('#')&&!topic.contains('+'));send(MqttWire.packet(0x30,MqttWire.utf(topic)+payload.toByteArray(Charsets.UTF_8)))}
    fun close(){cancelled=true;ready=false;runCatching{socket?.close()}}
}
