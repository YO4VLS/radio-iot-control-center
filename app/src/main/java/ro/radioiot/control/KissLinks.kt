package ro.radioiot.control
import android.bluetooth.*
import android.content.Context
import android.os.*
import java.net.*
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ArrayBlockingQueue

/** [ready] = frames can be exchanged; [canSend] = the TNC also accepts frames for transmission. */
interface KissLink{val ready:Boolean;val canSend:Boolean;val isClosed:Boolean;fun send(data:ByteArray):Boolean;fun close()}
class StreamKissLink(private val onData:(ByteArray)->Unit,private val status:(String)->Unit):KissLink{
    private val worker=Executors.newCachedThreadPool();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var closed=false;@Volatile private var out:java.io.OutputStream?=null
    @Volatile private var socket:java.io.Closeable?=null
    override val ready get()=out!=null&&!closed
    override val canSend get()=ready
    override val isClosed get()=closed
    fun tcp(host:String,port:Int){
        worker.execute{try{val s=Socket();socket=s;check(!closed);s.connect(InetSocketAddress(host,port),5000);s.tcpNoDelay=true;s.keepAlive=true;run(s.getInputStream(),s.getOutputStream())}catch(e:Exception){if(!closed)status("KISS TCP: ${e.message}")}finally{close()}}
    }
    fun classic(device:BluetoothDevice){
        worker.execute{try{val s=device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"));socket=s;check(!closed);s.connect();run(s.inputStream,s.outputStream)}catch(e:Exception){if(!closed)status("SPP: ${e.message}")}finally{close()}}
    }
    private fun run(input:java.io.InputStream,output:java.io.OutputStream){
        if(closed)return;out=output;status("KISS conectat")
        val b=ByteArray(4096);while(!closed){val n=input.read(b);if(n<0)break;if(n>0)onData(b.copyOf(n))}
        if(!closed)status("KISS deconectat")
    }
    override fun send(data:ByteArray):Boolean{
        val dest=out?:return false;if(closed)return false
        return runCatching{writer.execute{try{dest.write(data);dest.flush();status("Cadru predat TNC (RF neconfirmat)")}catch(e:Exception){status("KISS scriere eșuată");close()}};true}.getOrDefault(false)
    }
    override fun close(){closed=true;out=null;runCatching{socket?.close()};worker.shutdownNow();writer.shutdownNow()}
}
@Suppress("DEPRECATION")
class BleKissLink(private val context:Context,private val onData:(ByteArray)->Unit,private val status:(String)->Unit):KissLink{
    private val handler=Handler(Looper.getMainLooper())
    private var gatt:BluetoothGatt?=null
    private var tx:BluetoothGattCharacteristic?=null
    private var rx:BluetoothGattCharacteristic?=null
    override var ready=false;private set
    private var closed=false;private var writing=false
    override val canSend get()=ready&&tx!=null
    override val isClosed get()=closed
    private val queue=ArrayDeque<ByteArray>()
    private val cccd=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private fun uuid(s:String)=UUID.fromString(s)
    private val timeout=Runnable{fail("BLE timeout")}
    fun connect(device:BluetoothDevice){
        closed=false;status("Conectare BLE…")
        try{gatt=device.connectGatt(context,false,callback,BluetoothDevice.TRANSPORT_LE);handler.postDelayed(timeout,15000)}catch(e:Exception){fail(e.message?:"BLE indisponibil")}
    }
    private fun fail(msg:String){if(!closed){status(msg);close()}}
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,code:Int,newState:Int){handler.post{
            if(closed)return@post
            if(code==BluetoothGatt.GATT_SUCCESS&&newState==BluetoothProfile.STATE_CONNECTED){if(!g.discoverServices())fail("Descoperire servicii eșuată")}
            else if(newState==BluetoothProfile.STATE_DISCONNECTED||code!=0)fail("BLE deconectat ($code)")
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,code:Int){handler.post{
            if(closed)return@post;if(code!=0){fail("Servicii BLE indisponibile");return@post}
            // RT-950 Pro FFE0/FFE1; Nordic UART service as a second known KISS transport.
            val f=g.getService(uuid("0000ffe0-0000-1000-8000-00805f9b34fb"))
            val ch=f?.getCharacteristic(uuid("0000ffe1-0000-1000-8000-00805f9b34fb"))
            val n=g.getService(uuid("6e400001-b5a3-f393-e0a9-e50e24dcca9e"))
            val notify=ch?:n?.getCharacteristic(uuid("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))
            val write=ch?:n?.getCharacteristic(uuid("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))
            if(notify==null){fail("Serviciul KISS FFE0/FFE1 sau NUS nu a fost găsit");return@post}
            rx=notify;tx=write?.takeIf{it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0}
            if(!g.setCharacteristicNotification(notify,true)){fail("Abonare notificări eșuată");return@post}
            val desc=notify.getDescriptor(cccd);if(desc==null){fail("Descriptor CCCD absent");return@post}
            val bytes=if(notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0)BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            val ok=if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(desc,bytes)==BluetoothStatusCodes.SUCCESS else{desc.value=bytes;g.writeDescriptor(desc)}
            if(!ok)fail("Scriere CCCD eșuată")
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,code:Int){handler.post{
            if(closed)return@post;if(code!=0){fail("Abonare BLE refuzată");return@post};handler.removeCallbacks(timeout);ready=true;status(if(tx!=null)"BLE KISS conectat (TX la alegere)" else "BLE KISS conectat RX-only")
        }}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){if(c.uuid==rx?.uuid&&!closed)onData(value.copyOf())}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){if(Build.VERSION.SDK_INT<33&&c.uuid==rx?.uuid&&!closed)onData(c.value?.copyOf()?:byteArrayOf())}
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,code:Int){handler.post{
            if(closed)return@post;handler.removeCallbacks(timeout)
            if(code!=0){fail("Scriere BLE eșuată ($code)");return@post}
            writing=false;writeNext()
        }}
    }
    override fun send(data:ByteArray):Boolean{
        if(!ready||closed||tx==null||queue.size>200)return false
        // Default GATT MTU 23 => 20 payload bytes. Serialize writes.
        for(i in data.indices step 20)queue.add(data.copyOfRange(i,minOf(i+20,data.size)))
        writeNext();return true
    }
    private fun writeNext(){
        if(closed||writing||queue.isEmpty())return
        val g=gatt?:return;val c=tx?:return;val b=queue.removeFirst()
        val type=if(c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE!=0)BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        writing=true
        val ok=if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,b,type)==BluetoothStatusCodes.SUCCESS else{c.writeType=type;c.value=b;g.writeCharacteristic(c)}
        if(!ok){fail("GATT: scriere neacceptată");return}
        handler.postDelayed(timeout,5000)
    }
    override fun close(){closed=true;ready=false;handler.removeCallbacksAndMessages(null);queue.clear();runCatching{gatt?.disconnect()};runCatching{gatt?.close()};gatt=null}
}
class UsbKissLink(private val onData:(ByteArray)->Unit,private val status:(String)->Unit):KissLink{
    private val pool=Executors.newCachedThreadPool();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var closed=false;@Volatile private var port:UsbBinaryPort?=null
    override val ready get()=port!=null&&!closed
    override val canSend get()=ready
    override val isClosed get()=closed
    fun open(manager:android.hardware.usb.UsbManager,d:android.hardware.usb.UsbDevice,baud:Int){
        pool.execute{try{UsbBinaryPort.open(manager,d,baud).use{p->if(closed)return@execute;port=p;status("USB KISS conectat");while(!closed){val b=p.read();if(b.isNotEmpty())onData(b)}}}catch(e:Exception){if(!closed)status("USB KISS: ${e.message}")}finally{port=null;close()}}
    }
    override fun send(data:ByteArray):Boolean{val p=port?:return false;if(closed)return false;return runCatching{writer.execute{runCatching{p.write(data)}.onFailure{status("USB KISS TX eșuat");close()}};true}.getOrDefault(false)}
    override fun close(){closed=true;runCatching{port?.close()};port=null;pool.shutdownNow();writer.shutdownNow()}
}
