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
class StreamKissLink(private val onData:(ByteArray)->Unit,private val report:(String)->Unit):KissLink{
    private fun status(s:String){AppLog.note("KISS",s);report(s)}
    private val worker=Executors.newCachedThreadPool();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var closed=false;@Volatile private var out:java.io.OutputStream?=null
    @Volatile private var socket:java.io.Closeable?=null
    @Volatile private var held:DeviceUse.Hold?=null
    override val ready get()=out!=null&&!closed
    override val canSend get()=ready
    override val isClosed get()=closed
    fun tcp(host:String,port:Int){
        worker.execute{try{val s=Socket();socket=s;check(!closed);NetDelay.connect(s,"KISS TCP",host,port,5000);s.tcpNoDelay=true;s.keepAlive=true;run(s.getInputStream(),s.getOutputStream())}catch(e:Exception){if(!closed)status(KissText.tcp(host,port,e.message))}finally{close()}}
    }
    fun classic(device:BluetoothDevice){
        worker.execute{try{held=DeviceUse.take(device,"APRS");val s=device.createRfcommSocketToServiceRecord(UUID.fromString("00001101-0000-1000-8000-00805f9b34fb"));socket=s;check(!closed);s.connect();run(s.inputStream,s.outputStream)}catch(e:Exception){if(!closed)status("SPP: ${e.message}")}finally{close()}}
    }
    private fun run(input:java.io.InputStream,output:java.io.OutputStream){
        if(closed)return;out=output;status("KISS conectat")
        val b=ByteArray(4096);while(!closed){val n=input.read(b);if(n<0)break;if(n>0)onData(b.copyOf(n))}
        if(!closed)status("KISS deconectat")
    }
    override fun send(data:ByteArray):Boolean{
        val dest=out?:return false;if(closed)return false
        return runCatching{writer.execute{try{dest.write(data);dest.flush();status("Scriere KISS finalizată pe flux (RF neconfirmat)")}catch(e:Exception){status("KISS scriere eșuată");close()}};true}.getOrDefault(false)
    }
    override fun close(){closed=true;out=null;runCatching{socket?.close()};held?.close();worker.shutdownNow();writer.shutdownNow()}
}
@Suppress("DEPRECATION")
class BleKissLink(private val context:Context,private val onData:(ByteArray)->Unit,private val report:(String)->Unit):KissLink{
    private fun status(s:String){AppLog.note("KISS",s);report(s)}
    private val handler=Handler(Looper.getMainLooper())
    @Volatile private var gatt:BluetoothGatt?=null
    private var tx:BluetoothGattCharacteristic?=null
    @Volatile private var rx:BluetoothGattCharacteristic?=null
    override var ready=false;private set
    private var closed=false;private var writing=false
    override val canSend get()=ready&&tx!=null
    override val isClosed get()=closed
    private val queue=BleWrites()
    private var trackerManaged=false
    private val cccd=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private fun uuid(s:String)=UUID.fromString(s)
    private var target:BluetoothDevice?=null;private var attempt=0;private var held:DeviceUse.Hold?=null
    private val comeback=BleReturn();private var waiting=false;private var began=0L
    private val signal=BleSignal()
    /** Signal of a working connection, for the screen; null before the first measurement. */
    val signalText get()=if(ready)signal.text() else null
    private val measure=object:Runnable{override fun run(){if(closed||!ready)return;if(!writing)runCatching{gatt?.readRemoteRssi()};handler.postDelayed(this,SIGNAL_MS)}}
    private val timeout=Runnable{if(ready)fail("Stația nu mai răspunde la scriere") else if(waiting)retry("Stația nu a reapărut încă") else retry("Stația nu a răspuns în 15 secunde. Verifică Bluetooth-ul stației și apropie telefonul.")}
    fun connect(device:BluetoothDevice, managedByTracker:Boolean=false){trackerManaged=managedByTracker;closed=false;target=device;attempt=0;comeback.reset();held=try{DeviceUse.take(device,"APRS")}catch(e:DeviceBusy){fail(e.message!!);return};if(managedByTracker)search() else open()}
    /** Only for the tracker: it goes on until the station is back or the tracker stops. */
    private fun search(){
        val spent=if(began==0L)0L else SystemClock.elapsedRealtime()-began;val step=comeback.next(spent)
        handler.postDelayed({waiting=step.waiting;began=SystemClock.elapsedRealtime();open(step.limitMs)},step.pauseMs)
    }
    private fun open(limitMs:Long=BleReturn.DIRECT_MS){
        if(closed)return;val device=target?:return
        attempt++;status(if(waiting)"Aștept să reapară stația. Mă conectez singur când este în apropiere." else if(trackerManaged&&attempt>1)"Caut din nou stația…" else if(attempt==1)"Mă conectez la stație…" else "Mă conectez la stație, încercarea $attempt din $TRIES…")
        try{gatt=device.connectGatt(context,waiting,callback,BluetoothDevice.TRANSPORT_LE);if(gatt==null){fail("Bluetooth indisponibil");return};handler.postDelayed(timeout,limitMs)}catch(e:Exception){fail(e.message?:"Bluetooth indisponibil")}
    }
    /** Android often loses the first connection (code 133); a new one on a clean client usually succeeds. */
    private fun retry(why:String){
        if(closed)return;handler.removeCallbacks(timeout);runCatching{gatt?.disconnect()};runCatching{gatt?.close()};gatt=null
        if(trackerManaged){status(why);search();return}
        if(attempt>=TRIES){fail(why);return};AppLog.note("KISS","Încercarea $attempt: $why");handler.postDelayed({open()},900L*attempt)
    }
    private fun fail(msg:String){if(!closed){status(msg);close()}}
    private val callback=object:BluetoothGattCallback(){
        override fun onConnectionStateChange(g:BluetoothGatt,code:Int,newState:Int){handler.post{
            if(closed||g!==gatt)return@post
            if(code==BluetoothGatt.GATT_SUCCESS&&newState==BluetoothProfile.STATE_CONNECTED){waiting=false;handler.removeCallbacks(timeout);handler.postDelayed(timeout,BleReturn.DIRECT_MS);status("Conectat. Caut serviciul KISS…");if(!g.discoverServices())retry("Stația nu își arată serviciile")}
            else if(newState==BluetoothProfile.STATE_DISCONNECTED||code!=0)if(ready)fail(listOfNotNull("Legătura s-a întrerupt. "+KissText.gatt(code),BleSignal.hint(code,signal.last)).joinToString(" ")) else retry(KissText.gatt(code))
        }}
        override fun onServicesDiscovered(g:BluetoothGatt,code:Int){handler.post{
            if(closed||g!==gatt)return@post;if(code!=0){retry("Serviciile stației nu au putut fi citite (cod $code)");return@post}
            // RT-950 Pro FFE0/FFE1; Nordic UART service as a second known KISS transport.
            val f=g.getService(uuid("0000ffe0-0000-1000-8000-00805f9b34fb"))
            val ch=f?.getCharacteristic(uuid("0000ffe1-0000-1000-8000-00805f9b34fb"))
            val n=g.getService(uuid("6e400001-b5a3-f393-e0a9-e50e24dcca9e"))
            val notify=ch?:n?.getCharacteristic(uuid("6e400003-b5a3-f393-e0a9-e50e24dcca9e"))
            val write=ch?:n?.getCharacteristic(uuid("6e400002-b5a3-f393-e0a9-e50e24dcca9e"))
            if(notify==null){AppLog.note("KISS","Servicii găsite: "+g.services.joinToString{it.uuid.toString().take(8)});fail("Dispozitivul ales nu oferă KISS. Verifică dacă este stația ta și dacă modul KISS este activ în ea.");return@post}
            rx=notify;tx=write?.takeIf{it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)!=0}
            if(!g.setCharacteristicNotification(notify,true)){fail("Abonare notificări eșuată");return@post}
            val desc=notify.getDescriptor(cccd);if(desc==null){fail("Descriptor CCCD absent");return@post}
            val bytes=if(notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY!=0)BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            val ok=if(Build.VERSION.SDK_INT>=33)g.writeDescriptor(desc,bytes)==BluetoothStatusCodes.SUCCESS else{desc.value=bytes;g.writeDescriptor(desc)}
            if(!ok)fail("Scriere CCCD eșuată")
        }}
        override fun onDescriptorWrite(g:BluetoothGatt,d:BluetoothGattDescriptor,code:Int){handler.post{
            if(closed||g!==gatt)return@post;if(code!=0){retry("Stația a refuzat abonarea (cod $code)");return@post};handler.removeCallbacks(timeout);ready=true;status(if(tx!=null)"Stație conectată" else "Stație conectată, doar recepție");handler.postDelayed(measure,1000)
        }}
        override fun onReadRemoteRssi(g:BluetoothGatt,rssi:Int,code:Int){handler.post{
            if(closed||g!==gatt||code!=BluetoothGatt.GATT_SUCCESS)return@post
            // The log keeps the first value and each new minimum that is clearly lower, not every measurement.
            val before=signal.weakest;if(signal.add(rssi)&&(before==null||rssi<=before-5))AppLog.note("KISS","Semnal Bluetooth ${signal.text()}")
        }}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic,value:ByteArray){if(g===gatt&&c.uuid==rx?.uuid&&!closed)onData(value.copyOf())}
        override fun onCharacteristicChanged(g:BluetoothGatt,c:BluetoothGattCharacteristic){if(g===gatt&&Build.VERSION.SDK_INT<33&&c.uuid==rx?.uuid&&!closed)onData(c.value?.copyOf()?:byteArrayOf())}
        override fun onCharacteristicWrite(g:BluetoothGatt,c:BluetoothGattCharacteristic,code:Int){handler.post{
            if(closed || g !== gatt || c.uuid != tx?.uuid) return@post
            val last = queue.complete() ?: return@post
            handler.removeCallbacks(timeout)
            if(code!=0){fail("Scriere BLE eșuată ($code)");return@post}
            if(last) status("Scriere BLE finalizată local (RF neconfirmat)")
            handler.postDelayed({if(!closed && g === gatt){writing=false;writeNext()}},PACE_MS)
        }}
    }
    override fun send(data:ByteArray):Boolean{
        if(!ready||closed||tx==null||!queue.enqueue(data))return false
        writeNext()
        return !closed
    }
    private fun writeNext(){
        if(closed||writing)return
        val g=gatt?:return;val c=tx?:return;val b=queue.begin()?:return
        // RT-950 Pro: FFE1 feeds a 9600 baud serial line, so its own tools write without response, 20 bytes at a time, with a pause.
        val serial=c.uuid==uuid("0000ffe1-0000-1000-8000-00805f9b34fb")&&c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE!=0
        val type=if(!serial&&c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE!=0)BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        writing=true
        val ok=if(Build.VERSION.SDK_INT>=33)g.writeCharacteristic(c,b,type)==BluetoothStatusCodes.SUCCESS else{c.writeType=type;c.value=b;g.writeCharacteristic(c)}
        if(!ok){fail("GATT: scriere neacceptată");return}
        handler.postDelayed(timeout,5000)
    }
    override fun close(){closed=true;ready=false;handler.removeCallbacksAndMessages(null);queue.clear();runCatching{gatt?.disconnect()};runCatching{gatt?.close()};gatt=null;held?.close();held=null}
    private companion object{const val TRIES=3;const val PACE_MS=25L;const val SIGNAL_MS=15_000L}
}
class UsbKissLink(private val onData:(ByteArray)->Unit,private val report:(String)->Unit):KissLink{
    private fun status(s:String){AppLog.note("KISS",s);report(s)}
    private val pool=Executors.newCachedThreadPool();private val writer=Executors.newSingleThreadExecutor()
    @Volatile private var closed=false;@Volatile private var port:UsbBinaryPort?=null
    override val ready get()=port!=null&&!closed
    override val canSend get()=ready
    override val isClosed get()=closed
    fun open(manager:android.hardware.usb.UsbManager,d:android.hardware.usb.UsbDevice,baud:Int){
        pool.execute{try{UsbBinaryPort.open(manager,d,baud,user="APRS").use{p->if(closed)return@execute;port=p;status("USB KISS conectat");while(!closed){val b=p.read();if(b.isNotEmpty())onData(b)}}}catch(e:Exception){if(!closed)status("USB KISS: ${e.message}")}finally{port=null;close()}}
    }
    override fun send(data:ByteArray):Boolean{val p=port?:return false;if(closed)return false;return runCatching{writer.execute{runCatching{p.write(data)}.onSuccess{status("Scriere KISS USB finalizată local (RF neconfirmat)")}.onFailure{status("USB KISS TX eșuat");close()}};true}.getOrDefault(false)}
    override fun close(){closed=true;runCatching{port?.close()};port=null;pool.shutdownNow();writer.shutdownNow()}
}
