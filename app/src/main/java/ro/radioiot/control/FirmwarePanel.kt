package ro.radioiot.control
import android.app.*
import android.content.*
import android.hardware.usb.*
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.*
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class FirmwarePanel(private val a:Activity,private val root:LinearLayout){
    companion object{const val FILE_REQUEST=7611}
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor();private val manager=a.getSystemService(UsbManager::class.java)
    private var active=true;private var busy=false
    val working get()=active&&busy;private var image:ByteArray?=null;private var receiver:BroadcastReceiver?=null
    private var pending:(()->Unit)?=null;@Volatile private var session:UsbBinaryPort?=null
    private lateinit var log:TextView;private lateinit var file:TextView
    private val action="ro.radioiot.control.ESP_USB"
    fun close(){active=false;pending=null;runCatching{session?.close()};pool.shutdownNow();receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null}
    private fun status(s:String){a.runOnUiThread{if(active)log.text=s}}
    private fun link(url:String){runCatching{a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}}
    fun render(){
        ui.put(root,ui.text("Firmware • ESP32-S3",26f,true))
        val c=ui.card(root,"Analizează fișier local")
        file=ui.text("Niciun fișier");ui.put(c,file)
        ui.put(c,ui.button("Selectează BIN / BTF / firmware"){a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},FILE_REQUEST)})
        val esp=ui.card(root,"ESP32-S3 / Heltec V3 • USB OTG")
        ui.put(esp,ui.text("Experimental: numai imagine aplicație ESP32-S3 și partiție existentă. NU bootloader, firmware complet/fuzionat, Secure Boot sau flash criptat. Verifică layout-ul și backup-ul înainte de scriere. Intră manual în ROM bootloader (BOOT + RESET conform plăcii).",13f))
        val devices=manager.deviceList.values.toList();val picker=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(esp,picker)
        val offset=EditText(a).apply{hint="Offset partiție documentat, hex (ex. 0x10000)";setSingleLine(true)}
        val size=EditText(a).apply{hint="Capacitate fizică flash în MiB";inputType=android.text.InputType.TYPE_CLASS_NUMBER}
        val part=EditText(a).apply{hint="Dimensiune partiție aplicație în hex";setSingleLine(true)}
        listOf(offset,size,part).forEach{ui.put(esp,it)}
        val confirm=CheckBox(a).apply{text="Am backup și am verificat layout-ul, modelul și revizia plăcii"};ui.put(esp,confirm)
        log=ui.text("Pregătit",13f).apply{setTextIsSelectable(true)};ui.put(esp,log)
        receiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==action){val p=pending;pending=null;p?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action))
        fun authorized(d:UsbDevice,fn:()->Unit){
            if(manager.hasPermission(d))fn()else{pending={if(manager.hasPermission(d))fn()else status("USB refuzat")};manager.requestPermission(d,PendingIntent.getBroadcast(a,7612,Intent(action).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))}
        }
        fun job(d:UsbDevice,fn:(EspRom)->Unit){
            if(!active||busy){status("Operațiune deja în curs");return};busy=true
            status("Conectare ROM…")
            pool.execute{try{UsbBinaryPort.open(manager,d,115200).use{p->session=p;fn(EspRom(p::read,p::write))}}catch(e:Exception){status("Oprit: "+e.message)}finally{session=null;a.runOnUiThread{busy=false}}}
        }
        ui.put(esp,ui.button("Detectează cip (fără scriere)"){val d=devices.getOrNull(picker.selectedItemPosition)
            if(d==null){status("Conectează USB și redeschide modulul");return@button}
            authorized(d){job(d){r->r.sync();val chip=r.security();status("ROM răspunde. Chip ID $chip ${if(chip==9)"ESP32-S3" else "neacceptat la scriere"}. Protecții active neacceptate.")}}
        })
        ui.put(esp,ui.button("Scrie aplicație ESP32-S3 • experimental"){
            runCatching{
                val d=devices.getOrNull(picker.selectedItemPosition)?:error("USB absent")
                val b=image?:error("Selectează imaginea")
                require(confirm.isChecked){"Confirmă backup și layout"}
                require(EspImage.validate(b)==9){"Doar ESP32-S3"}
                val off=offset.text.toString().removePrefix("0x").toInt(16);val cap=size.text.toString().toInt();val partition=part.text.toString().removePrefix("0x").toInt(16)
                require(cap in listOf(4,8,16,32)&&off>=0x10000&&off%4096==0&&partition>0&&partition%4096==0&&b.size<=partition&&off.toLong()+partition<=cap*1048576L){"Verifică offset/capacitate/partiție"}
                AlertDialog.Builder(a).setTitle("Scriere distructivă în partiția aplicație").setMessage("Offset 0x%X, %d octeți. Poate bloca placa dacă partiția/revizia nu corespunde. Nu scoate cablul. Nu reporni dacă MD5 eșuează.".format(off,b.size)).setNegativeButton("Renunță",null).setPositiveButton("Scrie"){_,_->authorized(d){job(d){r->r.flashS3(b,off,cap*1048576,::status)}}}.show()
            }.onFailure{status(it.message?:"Validare eșuată")}
        })
        val radio=ui.card(root,"Firmware radio • surse oficiale")
        ui.put(radio,ui.text("Verificarea SHA-256 nu dovedește compatibilitatea. Scrierea Ferrite/RT-880/WaveX nu este activată: protocoale și backup/calibrare specifice. Folosește utilitarul oficial, fără conversii BTF experimentale.",13f))
        ui.put(radio,ui.button("Ferrite Console web • canale / setări BLE"){link("https://console.ferritefw.dev/")})
        ui.put(radio,ui.button("Ferrite Console și procedură backup"){link("https://ferritefw.dev/download/")})
        ui.put(radio,ui.button("Documentație esptool"){link("https://docs.espressif.com/projects/esptool/en/latest/esp32s3/")})
    }
    fun fileResult(code:Int,data:Intent?){
        val uri=data?.data?:return;if(code!=Activity.RESULT_OK)return
        image=null;file.text="Citesc și calculez SHA-256…"
        pool.execute{
            try{
                val name=a.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else null}?:"Firmware"
                val b=a.contentResolver.openInputStream(uri)?.use{input->val out=ByteArrayOutputStream();val temp=ByteArray(8192);while(true){val n=input.read(temp);if(n<0)break;require(out.size()+n<=16*1024*1024){"Maximum 16 MiB"};out.write(temp,0,n)};out.toByteArray()}?:error("Fișier indisponibil")
                val result=runCatching{EspImage.validate(b)};if(result.getOrNull()==9)image=b
                val caption="$name • ${b.size} octeți\nSHA-256 ${EspImage.hash(b)}\n"+(result.getOrNull()?.let{"Imagine ESP, chip ID $it, checksum valid"}?: "Format ESP neconfirmat: ${result.exceptionOrNull()?.message}")
                a.runOnUiThread{if(active)file.text=caption}
            }catch(e:Exception){a.runOnUiThread{if(active)file.text="Fișier: "+e.message}}
        }
    }
}
