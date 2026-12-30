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
    @Volatile private var conn:UsbBinaryPort?=null
    @Volatile private var generation=0
    private var pending=false
    private val action="ro.radioiot.control.USB_SERIAL_PERMISSION"
    fun close(){LinkBook.drop(this);generation++;pending=false;runCatching{conn?.close()};conn=null;receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null;pool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("USB Serial / ESP32",26f,true))
        val c=ui.card(root,"Port serial • 8N1")
        val devices=manager.deviceList.values.toList()
        val spinner=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(c,spinner)
        val baud=EditText(a).apply{setText("115200");inputType=android.text.InputType.TYPE_CLASS_NUMBER};ui.put(c,baud)
        val state=ui.text("Neconectat");ui.put(c,state)
        val log=ui.text("",13f).apply{setTextIsSelectable(true)}
        fun connect(d:UsbDevice,b:Int){
            val gen=++generation;runCatching{conn?.close()};conn=null
            pool.execute{
                var local:UsbBinaryPort?=null
                try{
                    val s=UsbBinaryPort.open(manager,d,b,user="terminalul serial");local=s
                    if(gen!=generation)return@execute
                    conn=s;a.runOnUiThread{if(gen==generation)state.text="Conectat $b baud"}
                    while(gen==generation){val bytes=s.read(250)
                        if(bytes.isNotEmpty()){val text=String(bytes,Charsets.UTF_8);a.runOnUiThread{if(gen==generation)log.text=(log.text.toString()+text).takeLast(30000)}}
                        else if(!manager.deviceList.containsKey(d.deviceName))break
                    }
                }catch(e:Exception){a.runOnUiThread{if(gen==generation)state.text="USB: "+e.message}}
                finally{runCatching{local?.close()};if(gen==generation){conn=null}}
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
            if(manager.hasPermission(d))connect(d,b)else{pending=true;UsbAccess.request(a, manager, d, 2190, action)}
        })
        fun leave(){generation++;runCatching{conn?.close()};conn=null;state.text="Deconectat"}
        LinkBook.put(this,Link("serial","Terminal serial USB","USB Serial",{state.text.toString()},{conn!=null},{leave()},null))
        ui.put(c,ui.button("Deconectează"){leave()})
        val command=EditText(a).apply{hint="Comandă text (terminată cu LF)"};ui.put(c,command)
        ui.put(c,ui.button("Trimite"){val bytes=(command.text.toString()+"\n").toByteArray();val s=conn
            if(s==null){state.text="Neconectat";return@button};pool.execute{val result=runCatching{s.write(bytes)};a.runOnUiThread{state.text=if(result.isSuccess)"Trimis ${bytes.size} octeți" else "Eroare USB: ${result.exceptionOrNull()?.message}"}}})
        val scroll=ScrollView(a).apply{addView(log)};c.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(260)))
        ui.put(root,ui.text("CDC ACM, CP210x, FT232R și CH340: experimental. Nu scrie firmware. Nu conectează direct RS-232 la UART TTL. Pentru ESP32 / Heltec, folosește portul consolei și bootloaderul specific plăcii.",13f))
    }
}
