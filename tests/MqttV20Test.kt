package ro.radioiot.control
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
fun main(){
    val server=ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"));server.soTimeout=5000
    val error=AtomicReference<Throwable?>();val ready=CountDownLatch(1);val done=CountDownLatch(1)
    val messages=mutableListOf<Pair<String,String>>()
    val broker=Thread{
        try{server.accept().use{s->s.soTimeout=5000;val i=s.getInputStream();val o=s.getOutputStream()
            fun send(h:Int,b:ByteArray){o.write(MqttWire.packet(h,b));o.flush()}
            check(MqttWire.read(i).first==0x10);send(0x20,byteArrayOf(0,0))
            val sub=MqttWire.read(i);check(sub.first==0x82&&sub.second.last()==2.toByte());send(0x90,sub.second.copyOfRange(0,2)+2.toByte())
            val q1=MqttWire.read(i);check(q1.first==0x32);val offset=2+"a".length
            send(0x40,q1.second.copyOfRange(offset,offset+2))
            val q2=MqttWire.read(i);check(q2.first==0x34);val id=q2.second.copyOfRange(offset,offset+2)
            send(0x50,id);val rel=MqttWire.read(i);check(rel.first==0x62&&rel.second.contentEquals(id));send(0x70,id)
            val payload=MqttWire.utf("rx")+byteArrayOf(0,9)+"data".toByteArray()
            send(0x34,payload);check(MqttWire.read(i).first==0x50)
            send(0x3c,payload);check(MqttWire.read(i).first==0x50)
            send(0x62,byteArrayOf(0,9));check(MqttWire.read(i).first==0x70)
            send(0x62,byteArrayOf(0,9));check(MqttWire.read(i).first==0x70)
        }}catch(t:Throwable){error.set(t)}finally{done.countDown()}
    }.apply{isDaemon=true;start()}
    val client=MqttClient({if(it.startsWith("Conectat"))ready.countDown()},{topic,msg->synchronized(messages){messages.add(topic to msg)}})
    val thread=Thread{client.run("127.0.0.1",server.localPort,false,"","")}.apply{isDaemon=true;start()}
    try{check(ready.await(5,TimeUnit.SECONDS));client.subscribe("rx",2);client.publish("a","one",1);client.publish("a","two",2);check(done.await(6,TimeUnit.SECONDS));error.get()?.let{throw it};synchronized(messages){check(messages==listOf("rx" to "data"))}}finally{client.close();server.close();thread.join(2000);broker.join(2000)}
    println("MQTT real loopback: QoS1 PUBACK, QoS2 complete, duplicate delivery suppression: OK")
}
