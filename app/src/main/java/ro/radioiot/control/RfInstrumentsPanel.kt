package ro.radioiot.control

import android.app.Activity
import android.app.PendingIntent
import android.content.*
import android.graphics.*
import android.hardware.usb.*
import android.os.Build
import android.view.View
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.*

/** Read-only snapshot of USB CDC instrument traces. Never sends flash, output mode or calibration commands. */
object InstrumentTrace {
    data class Data(val hz:List<Double>,val values:List<Double>,val label:String)
    private fun rows(text:String,n:Int):List<List<Double>> = text.lineSequence().mapNotNull{line->
        val parts=line.trim().split(Regex("\\s+"));if(parts.size!=n)return@mapNotNull null
        val v=parts.mapNotNull{it.toDoubleOrNull()};if(v.size==n&&v.all{it.isFinite()})v else null
    }.take(2001).toList()
    fun parse(freq:String,trace:String,kind:Int):Data {
        val hz=rows(freq,1).map{it[0]};val v=rows(trace,2)
        require(hz.size in 2..2000&&v.size==hz.size&&hz.all{it>=0&&it<=100_000_000_000.0}&&hz.zipWithNext().all{it.first<=it.second}&&hz.last()>hz.first()){"Număr / frecvențe incompatibile în răspuns"}
        val values=v.map{(re,im)->when(kind){
            0->{val m=hypot(re,im);if(m>=1.0)100.0 else ((1+m)/(1-m)).coerceAtMost(100.0)}
            1,2->20*log10(hypot(re,im).coerceAtLeast(1e-8))
            else->{require(abs(im)<1e-5&&re in -250.0..100.0){"Format tinySA neașteptat"};re}
        }}
        return Data(hz,values,listOf("SWR (limită afișare 100)","S11 dB","S21 dB","Nivel dBm (tinySA)")[kind])
    }
}
class InstrumentPlot(a:Activity):View(a){
    var data:InstrumentTrace.Data?=null;set(v){field=v;invalidate()}
    private val p=Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c:Canvas){
        c.drawColor(AppTheme.palette.surface);val x=data?:return
        val d=resources.displayMetrics.density;val l=56*d;val r=width-12*d;val t=35*d;val b=height-36*d
        if(r<=l||b<=t)return
        val lo=x.values.minOrNull()?:return;val hi=x.values.maxOrNull()?:return;val minY=if(hi-lo<.001)lo-1 else lo;val maxY=if(hi-lo<.001)hi+1 else hi
        fun txt(s:String,x:Float,y:Float){p.style=Paint.Style.FILL;p.color=AppTheme.palette.muted;p.textSize=11*d;c.drawText(s,x,y,p)}
        txt(x.label,l,18*d)
        for(i in 0..4){val y=t+(b-t)*i/4;p.color=AppTheme.palette.stroke;c.drawLine(l,y,r,y,p);txt("%.1f".format(maxY-(maxY-minY)*i/4),3*d,y+4*d)}
        val path=Path();x.values.forEachIndexed{i,v->val cx=l+(r-l)*((x.hz[i]-x.hz.first())/(x.hz.last()-x.hz.first())).toFloat();val cy=b-(b-t)*((v-minY)/(maxY-minY)).toFloat();if(i==0)path.moveTo(cx,cy)else path.lineTo(cx,cy)}
        p.style=Paint.Style.STROKE;p.strokeWidth=2*d;p.color=AppTheme.palette.accent;c.drawPath(path,p)
        txt("%.3f MHz".format(x.hz.first()/1e6),l,height-9*d);val last="%.3f MHz".format(x.hz.last()/1e6);txt(last,r-p.measureText(last),height-9*d)
    }
}
class RfInstrumentsPanel(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor();private val manager=a.getSystemService(UsbManager::class.java)
    private var receiver:BroadcastReceiver?=null;private var pending:UsbDevice?=null;private var pendingKind=0
    @Volatile private var active=true;@Volatile private var port:UsbBinaryPort?=null
    private var busy=false;private val action=a.packageName+".RF_INSTRUMENT_USB"
    private lateinit var status:TextView;private lateinit var plot:InstrumentPlot;private var data:InstrumentTrace.Data?=null
    fun close(){active=false;pending=null;runCatching{port?.close()};pool.shutdownNow();receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null}
    private fun command(p:UsbBinaryPort,cmd:String):String{
        check(active&&!Thread.currentThread().isInterrupted){"Anulat"};p.write((cmd+"\r").toByteArray(Charsets.US_ASCII));val s=StringBuilder();val deadline=System.nanoTime()+5_000_000_000L
        while(System.nanoTime()<deadline&&active){val bytes=p.read(200);s.append(bytes.toString(Charsets.US_ASCII));require(s.length<=160000){"Răspuns prea mare"};val end=s.indexOf("ch>");if(end>=0)return s.substring(0,end)}
        error("Instrumentul nu a răspuns cu promptul ch>")
    }
    private fun job(d:UsbDevice,kind:Int){
        if(busy||!active)return;busy=true;status.text="Citesc datele instrumentului…";data=null;plot.data=null
        pool.execute{
            try{UsbBinaryPort.open(manager,d,115200).use{p->port=p
                command(p,"") // synchronize with shell prompt
                val f=command(p,"frequencies");val tr=command(p,if(kind==2)"data 1" else if(kind==3)"data 2" else "data 0")
                val result=InstrumentTrace.parse(f,tr,kind)
                val check=InstrumentTrace.parse(command(p,"frequencies"),tr,kind);require(result.hz==check.hz){"Sweep modificat în timpul citirii"}
                a.runOnUiThread{if(active){data=result;plot.data=result;val best=if(kind==0||kind==1)result.values.indices.minByOrNull{result.values[it]}!! else result.values.indices.maxByOrNull{result.values[it]}!!
                    status.text="${result.hz.size} puncte • ${result.label}\nExtrem: %.3f MHz • %.2f".format(result.hz[best]/1e6,result.values[best])}}
            }}catch(e:Exception){a.runOnUiThread{if(active)status.text="Citire eșuată: "+e.message}}finally{port=null;a.runOnUiThread{busy=false}}
        }
    }
    fun render(){
        val c=ui.card(root,"Instrumente RF • NanoVNA / tinySA")
        ui.put(c,ui.text("Conectează prin OTG, selectează dispozitivul și tipul de trasă. Compatibil experimental cu shell USB CDC NanoVNA-H/H4 și tinySA. Configurează și calibrează instrumentul pe ecranul său înainte de citire; nu se trimite comenzi de emisie sau calibrare.",13f))
        val devices=manager.deviceList.values.filter{d->(0 until d.interfaceCount).any{d.getInterface(it).interfaceClass==UsbConstants.USB_CLASS_CDC_DATA}}
        val picker=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB CDC"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(c,picker)
        val type=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("NanoVNA • SWR","NanoVNA • S11 dB","NanoVNA • S21 dB","tinySA • trace măsurat dBm"))};ui.put(c,type)
        status=ui.text(if(devices.isEmpty())"Niciun instrument CDC detectat. Reconectează și redeschide modulul." else "Pregătit");ui.put(c,status)
        plot=InstrumentPlot(a);c.addView(plot,LinearLayout.LayoutParams(-1,ui.dp(250)))
        receiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==action){val d=pending?:return;pending=null;if(manager.hasPermission(d))job(d,pendingKind)else status.text="Acces USB refuzat"}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action))
        ui.put(c,ui.button("Citește trasă netransformată de aparat"){
            val d=devices.getOrNull(picker.selectedItemPosition)?:return@button;val kind=type.selectedItemPosition
            if(busy||pending!=null)return@button
            if(manager.hasPermission(d))job(d,kind)else{pending=d;pendingKind=kind;manager.requestPermission(d,PendingIntent.getBroadcast(a,7751,Intent(action).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))}
        })
        ui.put(c,ui.button("Copiază trasă CSV"){
            val v=data?:return@button
            val csv=buildString{append("frequency_hz,value\n");v.hz.indices.forEach{append(v.hz[it]);append(',');append(v.values[it]);append('\n')}}
            (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(v.label,csv));status.text="Trasă copiată • "+v.label
        })
        ui.put(c,ui.text("Nu este un analizor calibrat de sine stătător. Afișează măsurătorile aparatului extern; rezultatele depind de calibrarea acestuia, portul folosit și firmware. Verifică unitatea tinySA pe aparat.",12f))
    }
}
