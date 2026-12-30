package ro.radioiot.control
import android.app.*
import android.content.*
import android.hardware.usb.*
import android.os.Build
import android.widget.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

class UsbSerialPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val manager=a.getSystemService(UsbManager::class.java)
    private var receiver:BroadcastReceiver?=null;private var closed=false
    private var pending=false
    private val action="ro.radioiot.control.USB_SERIAL_PERMISSION"
    fun close(){closed=true;SerialSession.changed=null;pending=false;receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null}
    fun render(){
        ui.put(root,ui.text("USB Serial / ESP32",26f,true))
        val c=ui.card(root,"Port serial • 8N1")
        val devices=manager.deviceList.values.toList()
        val spinner=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(c,spinner)
        val baud=EditText(a).apply{setText(SerialSession.baud.toString());inputType=android.text.InputType.TYPE_CLASS_NUMBER};ui.put(c,baud)
        val state=ui.text("").apply{tag="serial:state"};ui.put(c,state)
        val log=ui.text("",13f).apply{setTextIsSelectable(true)}
        fun connect(d:UsbDevice,b:Int)=SerialSession.connect(manager,d,b)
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
        ui.put(c,ui.button("Deconectează"){SerialSession.disconnect()})
        val command=EditText(a).apply{hint="Comandă text (terminată cu LF)"};ui.put(c,command)
        ui.put(c,ui.button("Trimite"){SerialSession.send(command.text.toString())})
        val scroll=ScrollView(a).apply{addView(log)};c.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(260)))
        ui.put(root,ui.text("CDC ACM, CP210x, FT232R și CH340: experimental. Nu scrie firmware. Nu conectează direct RS-232 la UART TTL. Pentru ESP32 / Heltec, folosește portul consolei și bootloaderul specific plăcii. Terminalul rămâne conectat și în alte pagini; deconectează-l înainte de a folosi portul în alt modul.",13f))
        var drawn=""
        fun draw(){state.text=SerialSession.state;val s=SerialSession.log.toString();if(s!=drawn){drawn=s;log.text=s}}
        SerialSession.changed={if(!closed)draw()};draw()
    }
}
