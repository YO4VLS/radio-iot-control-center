package ro.radioiot.control

import java.io.Closeable
import java.net.Socket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.os.Build
import android.widget.*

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
private interface CompanionWire:Closeable{fun read():ByteArray;fun write(b:ByteArray)}
private class CompanionTcp(private val socket:Socket):CompanionWire{
    override fun read():ByteArray{val b=ByteArray(2048);val n=try{socket.getInputStream().read(b)}catch(_:SocketTimeoutException){0};check(n>=0){"Server a închis sesiunea"};return b.copyOf(n)}
    override fun write(b:ByteArray){socket.getOutputStream().write(b);socket.getOutputStream().flush()}
    override fun close(){socket.close()}
}
private class CompanionUsb(private val port:UsbBinaryPort):CompanionWire{
    override fun read()=port.read(200)
    override fun write(b:ByteArray)=port.write(b)
    override fun close()=port.close()
}

class MeshCoreWired(private val a:Activity,private val root:LinearLayout){
    private val ui=PanelUi(a);private val manager=a.getSystemService(UsbManager::class.java)
    private var active=true;private var pending:(()->Unit)?=null;private var registered=false
    private val action=a.packageName+".MESHCORE_USB"
    private val sessions=mutableListOf<Session>()
    private val receiver=object:BroadcastReceiver(){override fun onReceive(c:Context?,i:Intent?){if(i?.action==action){val p=pending;pending=null;p?.invoke()}}}
    fun render(){
        val info=ui.card(root,"MeshCore • USB serial / TCP")
        ui.put(info,ui.text("Două sesiuni independente. USB: firmware Companion serial, 115200 baud. TCP: Companion/meshcore-proxy, host și port configurate. TCP nu este MQTT și nu este criptat; folosește exclusiv conexiune proprie de încredere, de ex. LAN sau Tailscale."))
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action));registered=true
        for(i in 1..2)sessions.add(Session(i))
    }
    fun pause(){sessions.forEach{it.abort()}}
    fun close(){active=false;pending=null;sessions.forEach{it.abort()};if(registered)runCatching{a.unregisterReceiver(receiver)};registered=false}
    private inner class Session(index:Int){
        private val c=ui.card(root,"Companion USB/TCP $index")
        private val mode=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("TCP / meshcore-proxy","USB serial"))}
        private val host=EditText(a).apply{hint="IP / hostname propriu";setSingleLine()}
        private val port=EditText(a).apply{hint="Port TCP configurat";inputType=2}
        private val usb=Spinner(a);private var devices=listOf<UsbDevice>();private var usbKey:Int?=null
        private val status=ui.text("Deconectat");private val log=ui.text("").apply{setTextIsSelectable(true)}
        private val contact=Spinner(a);private val contacts=linkedMapOf<String,MeshCoreProtocol.Contact>();private var keys=listOf<String>()
        private val input=EditText(a).apply{hint="Mesaj"}
        private val channel=EditText(a).apply{hint="Index canal";setText("0");inputType=2}
        @Volatile private var token=0;@Volatile private var wire:CompanionWire?=null;@Volatile private var thread:Thread?=null
        private var connected=false;private val q=LinkedBlockingQueue<ByteArray>(50)
        init{
            ui.put(c,mode);ui.put(c,host);ui.put(c,port);ui.put(c,usb);refresh()
            ui.put(c,ui.button("Actualizează dispozitive USB"){refresh()});ui.put(c,status)
            ui.put(c,ui.button("Conectează") { connect() });ui.put(c,ui.button("Deconectează"){abort()})
            ui.put(c,ui.button("Contacte"){if(connected){contacts.clear();update();enqueue(byteArrayOf(4))}})
            ui.put(c,ui.button("Mesaje în așteptare"){if(connected)enqueue(byteArrayOf(10))})
            ui.put(c,ui.button("Baterie / stocare"){if(connected)enqueue(byteArrayOf(20))})
            ui.put(c,contact);update();ui.put(c,input)
            ui.put(c,ui.button("Trimite direct"){val key=keys.getOrNull(contact.selectedItemPosition)?:return@button;val msg=input.text.toString();confirm(msg){MeshCoreProtocol.direct(key,msg,System.currentTimeMillis()/1000)}})
            ui.put(c,channel);ui.put(c,ui.button("Trimite canal"){val n=channel.text.toString().toIntOrNull()?:return@button;val msg=input.text.toString();confirm(msg){MeshCoreProtocol.channel(n,msg,System.currentTimeMillis()/1000)}})
            ui.put(c,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("MeshCore",log.text))})
            val scroll=ScrollView(a).apply{addView(log)};c.addView(scroll,LinearLayout.LayoutParams(-1,ui.dp(200)))
        }
        private fun refresh(){devices=manager?.deviceList?.values?.filter(UsbBinaryPort::supported).orEmpty();usb.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{(it.productName?:"USB")+" %04X:%04X".format(it.vendorId,it.productId)}.ifEmpty{listOf("Niciun serial USB")})}
        private fun update(){keys=contacts.keys.toList();contact.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,contacts.values.map{it.name+" • "+it.key.take(12)+" • hop "+it.hops}.ifEmpty{listOf("Niciun contact")})}
        private fun append(s:String){log.text=(log.text.toString()+"\n"+s).takeLast(30000)}
        private fun confirm(msg:String,frame:()->ByteArray){if(!connected){status.text="Handshake necesar";return}
            AlertDialog.Builder(a).setTitle("Confirmă trimiterea MeshCore").setMessage(msg.take(200)).setNegativeButton("Renunță",null).setPositiveButton("Trimite"){_,_->runCatching{enqueue(frame())}.onFailure{status.text=it.message}}.show()}
        private fun enqueue(p:ByteArray){if(!q.offer(p))status.text="Coada este plină"}
        fun abort(){token++;connected=false;usbKey=null;q.clear();thread?.interrupt();thread=null;runCatching{wire?.close()};wire=null;status.text="Deconectat"}
        private fun connect(){
            abort()
            if(mode.selectedItemPosition==0){
                val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
                if(h.isBlank()||p==null||p !in 1..65535){status.text="Introdu IP/host și port valid";return}
                begin(setOf(0x3c,0x3e)){val s=Socket();try{s.connect(InetSocketAddress(h,p),5000);s.soTimeout=200;CompanionTcp(s)}catch(e:Exception){s.close();throw e}}
            }else{
                val dev=devices.getOrNull(usb.selectedItemPosition)?:return
                val m=manager?:return
                if(sessions.any{it!==this&&it.usbKey==dev.deviceId}){status.text="Același USB este deja alocat";return}
                if(pending!=null){status.text="Așteaptă permisiunea USB";return}
                fun open(){if(!active)return;if(!m.hasPermission(dev)){status.text="Permisiune USB refuzată";return};usbKey=dev.deviceId;begin(setOf(0x3e)){CompanionUsb(UsbBinaryPort.open(m,dev,115200))}}
                if(m.hasPermission(dev))open()else{pending={open()};m.requestPermission(dev,PendingIntent.getBroadcast(a,7958,Intent(action).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or (if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0)))}
            }
        }
        private fun begin(markers:Set<Int>,open:()->CompanionWire){
            val gen=++token;connected=false;contacts.clear();update();q.clear();status.text="Conectare…"
            val task=Thread{
                var link:CompanionWire?=null
                try{
                    link=open();if(Thread.currentThread().isInterrupted||gen!=token)return@Thread
                    wire=link;val framer=MeshCoreFramer(markers);var verified=false;var versionSeen=false
                    link.write(MeshCoreFramer.frame(MeshCoreProtocol.query()));link.write(MeshCoreFramer.frame(MeshCoreProtocol.start()))
                    val deadline=System.nanoTime()+15_000_000_000L
                    while(!Thread.currentThread().isInterrupted&&gen==token){
                        if(!verified&&System.nanoTime()>deadline)error("Handshake MeshCore absent")
                        if(verified)q.poll()?.let{link.write(MeshCoreFramer.frame(it))}
                        framer.feed(link.read()){b->
                            val code=b[0].toInt() and 255
                            if(code==13&&b.size>=2)versionSeen=true
                            if(code==5&&b.size>=58&&versionSeen&&!verified){verified=true;q.offer(byteArrayOf(4));q.offer(byteArrayOf(10))}
                            if(verified&&code in listOf(7,8,16,17,0x83))q.offer(byteArrayOf(10))
                            val ok=verified
                            a.runOnUiThread{if(active&&gen==token){connected=ok;handle(b,ok)}}
                        }
                    }
                }catch(e:Exception){a.runOnUiThread{if(active&&gen==token)status.text="MeshCore: "+e.message}}
                finally{runCatching{link?.close()};a.runOnUiThread{if(active&&gen==token){wire=null;thread=null;usbKey=null;connected=false}}}
            }
            thread=task;task.start()
        }
        private fun handle(b:ByteArray,ok:Boolean){
            when(b[0].toInt() and 255){
                13->if(b.size>=2)append("Protocol "+(b[1].toInt() and 255))
                5->if(ok&&b.size>=58)status.text="MeshCore conectat • "+MeshCoreProtocol.str(b,58)+" • "+MeshCoreProtocol.u32(b,48)/1000.0+" kHz"
                3,0x8a->MeshCoreProtocol.contact(b)?.let{if(contacts.size<1000||it.key in contacts){contacts[it.key]=it;update()}}
                4->append("Contacte: "+contacts.size)
                7,8,16,17->MeshCoreProtocol.received(b)?.let(::append)
                6->append("Mesaj acceptat de firmware; livrare neconfirmată")
                10->append("Coada goală")
                0x82->if(b.size>=9)append("ACK • "+MeshCoreProtocol.u32(b,5)+" ms")
                12->if(b.size>=3)append("Baterie "+((b[1].toInt() and 255) or ((b[2].toInt() and 255) shl 8))+" mV")
                1->append("Comandă refuzată")
            }
        }
    }
}
