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
class MqttClient(private val status:(String)->Unit,private val message:(String,String)->Unit,private val bytes:((String,ByteArray,Boolean)->Unit)?=null){
    @Volatile private var socket:Socket?=null
    @Volatile private var ready=false
    /** The session is over and will not be opened again by itself. */
    @Volatile var ended=false;private set
    @Volatile private var cancelled=false
    private var id=0
    private val subs=linkedMapOf<String,Int>()
    private val pending=linkedMapOf<Int,Int>()
    private val incoming=linkedMapOf<Int,Pair<String,String>>()
    private fun idBytes(n:Int)=byteArrayOf((n shr 8).toByte(),n.toByte())
    private fun readId(b:ByteArray,off:Int=0):Int{
        require(off>=0&&off+2<=b.size){"Identificator MQTT absent"}
        return (((b[off].toInt() and 255) shl 8) or (b[off+1].toInt() and 255)).also{require(it!=0)}
    }
    private fun nextId():Int{
        require(pending.size<128){"Prea multe pachete MQTT neconfirmate"}
        do{id=id%65535+1}while(id in pending)
        return id
    }
    @Synchronized private fun send(p:ByteArray){val s=socket?:error("Neconectat");s.getOutputStream().write(p);s.getOutputStream().flush()}
    private fun subPacket(topic:String,qos:Int){
        val n=nextId();pending[n]=9
        send(MqttWire.packet(0x82,idBytes(n)+MqttWire.utf(topic)+byteArrayOf(qos.toByte())))
    }
    @Synchronized private fun startSession(){
        ready=true
        for((topic,qos) in subs)subPacket(topic,qos)
    }
    @Synchronized private fun endSession():Int{
        ready=false;val uncertain=pending.values.count{it!=9};pending.clear();incoming.clear();return uncertain
    }
    /** Clean session. Optional reconnect re-subscribes but NEVER replays an unconfirmed control command. */
    fun run(host:String,port:Int,tls:Boolean,user:String,pass:String,reconnect:Boolean=false){
        var delay=1000L
        while(!cancelled){
            try{
                val base=Socket();socket=base;check(!cancelled);NetDelay.connect(base,"MQTT",host,port,4000);base.soTimeout=5000
                if(tls){val s=(SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(base,host,port,true) as SSLSocket;s.sslParameters=s.sslParameters.apply{endpointIdentificationAlgorithm="HTTPS"};socket=s;s.startHandshake()}
                val s=socket?:return;send(MqttWire.connect(user,pass));val input=s.getInputStream()
                val ack=MqttWire.read(input);require(ack.first==0x20&&ack.second.size==2&&ack.second[1].toInt()==0){"CONNACK refuzat: ${ack.second.lastOrNull()}"}
                startSession();delay=1000L;status("Conectat MQTT 3.1.1 • sesiune curată")
                var lastPing=System.nanoTime();var ping=0L;s.soTimeout=1000
                while(ready&&!cancelled){
                    val head=try{input.read()}catch(_:SocketTimeoutException){-2}
                    if(head==-1)error("Brokerul a închis conexiunea")
                    if(head>=0){
                        s.soTimeout=5000;val (h,b)=MqttWire.read(input,head);s.soTimeout=1000
                        if(h==0xd0){require(b.isEmpty());if(ping>0)NetDelay.reply("MQTT",(System.nanoTime()-ping)/1e6);ping=0}
                        else handle(h,b)
                    }
                    val now=System.nanoTime()
                    if(ping>0&&now-ping>10_000_000_000L)error("PINGRESP absent")
                    if(ping==0L&&now-lastPing>15_000_000_000L){send(byteArrayOf(0xc0.toByte(),0));lastPing=now;ping=now}
                }
            }catch(e:Exception){if(!cancelled)status("MQTT: "+(e.message?:e.javaClass.simpleName))}
            finally{val n=endSession();runCatching{socket?.close()};socket=null;if(n>0&&!cancelled)status("$n publicări fără confirmare; nu se retrimit automat")}
            if(cancelled||!reconnect)break
            status("Reconectare în ${delay/1000} s • abonamentele vor fi refăcute")
            try{Thread.sleep(delay)}catch(_:InterruptedException){break};delay=(delay*2).coerceAtMost(30000)
        }
        ended=true;if(!cancelled)status("MQTT deconectat")
    }
    @Synchronized private fun handle(h:Int,b:ByteArray){
        when(h shr 4){
            3->{
                require(b.size>=2)
                val n=((b[0].toInt() and 255) shl 8) or (b[1].toInt() and 255)
                val qos=(h shr 1) and 3
                require(n>0&&qos in 0..2&&2+n+(if(qos==0)0 else 2)<=b.size)
                val topic=String(b,2,n,Charsets.UTF_8);val off=2+n+(if(qos==0)0 else 2)
                if(bytes!=null&&qos==0){bytes.invoke(topic,b.copyOfRange(off,b.size),h and 1!=0);return}
                val msg=String(b,off,b.size-off,Charsets.UTF_8).take(8192)
                when(qos){
                    0->message(topic,msg)
                    1->{val pid=readId(b,2+n);message(topic,msg);send(MqttWire.packet(0x40,idBytes(pid)))}
                    2->{val pid=readId(b,2+n);require(pid in incoming||incoming.size<128){"Prea multe publicări QoS 2"}
                        incoming.putIfAbsent(pid,topic to msg);send(MqttWire.packet(0x50,idBytes(pid)))}
                }
            }
            4,5,7->{
                require(b.size==2);val pid=readId(b)
                when(h shr 4){
                    4->if(pending[pid]==4){pending.remove(pid);status("PUBACK • QoS 1 confirmat #$pid")}
                    5->if(pending[pid]==5||pending[pid]==7){pending[pid]=7;send(MqttWire.packet(0x62,idBytes(pid)))}
                    7->if(pending[pid]==7){pending.remove(pid);status("PUBCOMP • QoS 2 confirmat #$pid")}
                }
            }
            6->{require(h==0x62&&b.size==2);val pid=readId(b);incoming.remove(pid)?.let{message(it.first,it.second)};send(MqttWire.packet(0x70,idBytes(pid)))}
            9->{require(b.size==3);val pid=readId(b);if(pending.remove(pid)==9){val granted=b[2].toInt() and 255;status(if(granted in 0..2)"Abonare acceptată (QoS $granted)" else "Abonare refuzată")}}
        }
    }
    @Synchronized fun subscribe(topic:String,qos:Int=0){check(ready);require(topic.isNotBlank()&&qos in 0..2&&topic.length<=1024);require(topic in subs||subs.size<64){"Maxim 64 abonamente"};subPacket(topic,qos);subs[topic]=qos}
    @Synchronized fun publish(topic:String,payload:String,qos:Int=0){
        check(ready);require(topic.isNotBlank()&&!topic.contains('#')&&!topic.contains('+')&&qos in 0..2&&payload.toByteArray().size<=65536)
        val pid=if(qos==0)0 else nextId();if(qos>0)pending[pid]=if(qos==1)4 else 5
        send(MqttWire.packet(0x30 or (qos shl 1),MqttWire.utf(topic)+(if(qos==0)byteArrayOf()else idBytes(pid))+payload.toByteArray(Charsets.UTF_8)))
        status(if(qos==0)"Publicat QoS 0 • fără confirmare" else "Aștept confirmare QoS $qos #$pid")
    }
    @Synchronized fun publishBytes(topic:String,payload:ByteArray,kept:Boolean){check(ready);require(topic.isNotBlank()&&!topic.contains('#')&&!topic.contains('+')&&payload.size<=65536);send(MqttWire.packet(0x30 or (if(kept)1 else 0),MqttWire.utf(topic)+payload))}
    fun close(){cancelled=true;ready=false;runCatching{socket?.close()}}
}
