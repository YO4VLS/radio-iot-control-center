package ro.radioiot.control
import android.app.*
import android.content.*
import android.hardware.usb.*
import android.os.Build
import android.widget.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors

class UsbSerialPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val manager=a.getSystemService(UsbManager::class.java)
    private val pool=Executors.newCachedThreadPool();private var receiver:BroadcastReceiver?=null
    @Volatile private var conn:UsbDeviceConnection?=null
    @Volatile private var generation=0
    @Volatile private var endpoint:UsbEndpoint?=null
    private var pending=false
    private val action="ro.radioiot.control.USB_SERIAL_PERMISSION"
    fun close(){generation++;pending=false;runCatching{conn?.close()};conn=null;endpoint=null;receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null;pool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("USB Serial / ESP32",26f,true))
        val c=ui.card(root,"Port serial • 8N1")
        val devices=manager.deviceList.values.toList()
        val spinner=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(c,spinner)
        val baud=EditText(a).apply{setText("115200");inputType=android.text.InputType.TYPE_CLASS_NUMBER};ui.put(c,baud)
        val state=ui.text("Neconectat");ui.put(c,state)
        val log=ui.text("",13f).apply{setTextIsSelectable(true)}
        fun connect(d:UsbDevice,b:Int){
            val gen=++generation;runCatching{conn?.close()};conn=null;endpoint=null
            pool.execute{
                var local:UsbDeviceConnection?=null
                try{
                    val interfaces=(0 until d.interfaceCount).map{d.getInterface(it)}
                    val data=interfaces.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}?:interfaces.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_VENDOR_SPEC&&d.vendorId==0x10c4}
                        ?:error("Driver indisponibil: sunt implementate CDC ACM și CP210x")
                    val ctrl=interfaces.firstOrNull{it.interfaceClass==UsbConstants.USB_CLASS_COMM}
                    val eps=(0 until data.endpointCount).map{data.getEndpoint(it)}
                    val input=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_IN}?:error("Endpoint IN absent")
                    val out=eps.firstOrNull{it.type==UsbConstants.USB_ENDPOINT_XFER_BULK&&it.direction==UsbConstants.USB_DIR_OUT}?:error("Endpoint OUT absent")
                    val s=manager.openDevice(d)?:error("Permisiune USB absentă");local=s
                    check(s.claimInterface(data,true)){"Claim interface eșuat"}
                    if(ctrl!=null&&ctrl.id!=data.id)check(s.claimInterface(ctrl,true)){"Interfață control indisponibilă"}
                    if(ctrl!=null){
                        val line=ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN).putInt(b).put(0).put(0).put(8).array()
                        check(s.controlTransfer(0x21,0x20,0,ctrl.id,line,7,1000)==7){"CDC set line coding eșuat"}
                        s.controlTransfer(0x21,0x22,3,ctrl.id,null,0,1000)
                    }else if(d.vendorId==0x10c4){
                        check(s.controlTransfer(0x41,0,1,data.id,null,0,1000)>=0){"CP210x enable eșuat"}
                        val line=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(b).array()
                        check(s.controlTransfer(0x41,0x1e,0,data.id,line,4,1000)==4){"CP210x baud eșuat"}
                        check(s.controlTransfer(0x41,3,0x0800,data.id,null,0,1000)>=0){"CP210x 8N1 eșuat"}
                    }
                    if(gen!=generation)return@execute
                    conn=s;endpoint=out;a.runOnUiThread{if(gen==generation)state.text="Conectat $b baud"}
                    val buffer=ByteArray(4096)
                    while(gen==generation){val n=s.bulkTransfer(input,buffer,buffer.size,250)
                        if(n>0){val text=String(buffer,0,n,Charsets.UTF_8);a.runOnUiThread{if(gen==generation)log.text=(log.text.toString()+text).takeLast(30000)}}
                        else if(!manager.deviceList.containsKey(d.deviceName))break
                    }
                }catch(e:Exception){a.runOnUiThread{if(gen==generation)state.text="USB: "+e.message}}
                finally{runCatching{local?.close()};if(gen==generation){conn=null;endpoint=null}}
            }
        }
        receiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){
            if(intent?.action!=action||!pending)return;pending=false
            @Suppress("DEPRECATION") val d=intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
            val b=baud.text.toString().toIntOrNull()
            if(d!=null&&manager.hasPermission(d)&&b!=null&&b in 1200..2000000)connect(d,b)else state.text="Permisiune USB refuzată"
        }}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action))
        ui.put(c,ui.button("Conectează"){val d=devices.getOrNull(spinner.selectedItemPosition);val b=baud.text.toString().toIntOrNull()
            if(d==null||b==null||b !in 1200..2000000){state.text="Conectează dispozitivul OTG, redeschide modulul și verifică baud";return@button}
            if(manager.hasPermission(d))connect(d,b)else{pending=true;val intent=Intent(action).setPackage(a.packageName);manager.requestPermission(d,PendingIntent.getBroadcast(a,2190,intent,PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0)))}
        })
        ui.put(c,ui.button("Deconectează"){generation++;runCatching{conn?.close()};conn=null;endpoint=null;state.text="Deconectat"})
        val command=EditText(a).apply{hint="Comandă text (terminată cu LF)"};ui.put(c,command)
        ui.put(c,ui.button("Trimite"){val bytes=(command.text.toString()+"\n").toByteArray();val s=conn;val ep=endpoint
            if(s==null||ep==null){state.text="Neconectat";return@button};pool.execute{val n=runCatching{s.bulkTransfer(ep,bytes,bytes.size,1000)}.getOrDefault(-1);a.runOnUiThread{state.text="Trimis $n/${bytes.size} octeți"}}})
        val scroll=ScrollView(a).apply{addView(log)};c.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(260)))
        ui.put(root,ui.text("CDC ACM și CP210x: experimental. Nu scrie firmware. Nu conectează direct RS-232 la UART TTL. Pentru ESP32 / Heltec, folosește portul consolei și bootloaderul specific plăcii.",13f))
    }
}
