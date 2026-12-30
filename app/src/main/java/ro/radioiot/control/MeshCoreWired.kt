package ro.radioiot.control

import java.io.Closeable
import java.net.Socket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import android.content.Context
import android.bluetooth.*
import android.os.Handler
import android.os.Looper
import java.util.UUID

/** Companion UART/TCP framing; supports split/coalesced chunks and bounded lengths. */
class MeshCoreFramer(private val markers:Set<Int>){
    private var marker=0;private var header=0;private var len=0;private var pos=0;private var buf=ByteArray(0)
    fun feed(bytes:ByteArray,emit:(ByteArray)->Unit){
        for(byte in bytes){
            val u=byte.toInt() and 255
            when(header){
                0->if(u in markers){marker=u;header=1}
                1->{len=u;header=2}
                2->{len=len or (u shl 8);if(len in 1..512){buf=ByteArray(len);pos=0;header=3}else header=0}
                3->{buf[pos++]=byte;if(pos==len){val out=buf;header=0;emit(out)}}
            }
        }
    }
    companion object{
        fun frame(payload:ByteArray):ByteArray{
            require(payload.size in 1..512);return byteArrayOf(0x3c,payload.size.toByte(),(payload.size shr 8).toByte())+payload
        }
    }
}
interface CompanionWire:Closeable{fun read():ByteArray;fun write(b:ByteArray)}
class CompanionTcp(private val socket:Socket):CompanionWire{
    override fun read():ByteArray{val b=ByteArray(2048);val n=try{socket.getInputStream().read(b)}catch(_:SocketTimeoutException){0};check(n>=0){"Server a închis sesiunea"};return b.copyOf(n)}
    override fun write(b:ByteArray){socket.getOutputStream().write(b);socket.getOutputStream().flush()}
    override fun close(){socket.close()}
}
class CompanionUsb(private val port:UsbBinaryPort):CompanionWire{
    override fun read()=port.read(200)
    override fun write(b:ByteArray)=port.write(b)
    override fun close()=port.close()
}

/** Transport of one node. Callbacks arrive on the main thread and stop after [close]. */
interface MeshLink:Closeable{fun send(b:ByteArray)}
class MeshEvents(val up:()->Unit,val frame:(ByteArray)->Unit,val status:(String)->Unit,val down:(String)->Unit)

/** USB serial or TCP, framed, on its own thread. */
class MeshWireLink(private val markers:Set<Int>,private val open:()->CompanionWire,private val ev:MeshEvents):MeshLink{
    private val main=Handler(Looper.getMainLooper());private val q=LinkedBlockingQueue<ByteArray>(50);@Volatile private var closed=false;@Volatile private var wire:CompanionWire?=null
    private fun post(f:()->Unit)=main.post{if(!closed)f()}
    private val thread=Thread{
        try{val w=open();wire=w;if(closed){w.close();return@Thread};post(ev.up);val framer=MeshCoreFramer(markers)
            while(!closed){q.poll()?.let{w.write(MeshCoreFramer.frame(it))};framer.feed(w.read()){b->post{ev.frame(b)}}}
        }catch(e:Exception){if(!closed)AppLog.problem("MESHCORE","legătură prin cablu sau rețea: ${e.javaClass.simpleName} ${e.message.orEmpty()}");post{ev.down(e.message?:"Legătura s-a întrerupt")}}finally{runCatching{wire?.close()}}
    }.also{it.start()}
    override fun send(b:ByteArray){if(!q.offer(b))post{ev.status("Coada este plină")}}
    override fun close(){closed=true;q.clear();thread.interrupt();runCatching{wire?.close()}}
}

/** Nordic UART service over BLE. Nothing is written until the notifications are active. */
@Suppress("DEPRECATION","MissingPermission")
class MeshBleLink(a:Context,device:BluetoothDevice,private val ev:MeshEvents):MeshLink{
    companion object{
        val SERVICE:UUID=UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        private val RX=UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        private val TX=UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        private val CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val main=Handler(Looper.getMainLooper());private var closed=false;private var mtu=23;private var ready=false;private var writing=false
    private val q=ArrayDeque<ByteArray>();private var incoming:BluetoothGattCharacteristic?=null;private var gatt:BluetoothGatt?=null
    private fun post(f:()->Unit){main.post{if(!closed)f()}}
    private fun fail(s:String){if(closed)return;close();ev.down(s)}
    private val cb=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(b:BluetoothGatt,s:Int,state:Int)=post{
            if(s!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED)fail("Legătura Bluetooth s-a întrerupt (cod $s)")
            else if(state==BluetoothProfile.STATE_CONNECTED){ev.status("Pregătesc legătura…");if(!b.requestMtu(247))b.discoverServices()}}
        override fun onMtuChanged(b:BluetoothGatt,size:Int,s:Int)=post{if(s==0)mtu=size;AppLog.note("MESHCORE","Bluetooth: MTU $mtu, cod $s");b.discoverServices()}
        override fun onServicesDiscovered(b:BluetoothGatt,s:Int)=post{
            val service=b.getService(SERVICE);incoming=service?.getCharacteristic(RX);val out=service?.getCharacteristic(TX);val desc=out?.getDescriptor(CCCD)
            if(s!=0||incoming==null||out==null||desc==null||!b.setCharacteristicNotification(out,true))fail("Dispozitivul nu are serviciul MeshCore")
            else{desc.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;if(!b.writeDescriptor(desc))fail("Nu pot porni notificările")}}
        override fun onDescriptorWrite(b:BluetoothGatt,desc:BluetoothGattDescriptor,s:Int)=post{AppLog.note("MESHCORE","Bluetooth: pornire notificări, cod $s");if(s!=0)fail("Asociere refuzată. Verifică PIN-ul nodului.") else{ready=true;ev.up()}}
        override fun onCharacteristicWrite(b:BluetoothGatt,ch:BluetoothGattCharacteristic,s:Int)=post{writing=false;if(s!=0)fail("Scriere Bluetooth eșuată ($s)") else pump()}
        @Deprecated("Deprecated in Java") override fun onCharacteristicChanged(b:BluetoothGatt,ch:BluetoothGattCharacteristic){val data=ch.value?.copyOf()?:return;post{ev.frame(data)}}
    }
    private val held=DeviceUse.take(device,"MeshCore")
    init{try{gatt=device.connectGatt(a,false,cb,BluetoothDevice.TRANSPORT_LE)}catch(e:Exception){held.close();throw e}}
    private fun pump(){
        if(writing||!ready||q.isEmpty())return;val b=gatt?:return;val ch=incoming?:return;val data=q.removeFirst()
        if(data.size>mtu-3){ev.status("Mesaj mai mare decât permite legătura ($mtu)");return}
        writing=true;ch.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;ch.value=data;if(!b.writeCharacteristic(ch)){writing=false;fail("Scriere Bluetooth refuzată")}
    }
    override fun send(b:ByteArray){if(q.size<30){q.addLast(b);pump()}}
    override fun close(){closed=true;q.clear();gatt?.let{runCatching{it.disconnect();it.close()}};gatt=null;held.close()}
}
