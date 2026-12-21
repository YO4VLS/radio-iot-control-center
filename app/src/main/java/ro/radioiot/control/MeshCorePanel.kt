package ro.radioiot.control
import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.*
import android.widget.*
import java.util.UUID

/** Two independent explicit BLE GATT sessions. No automatic RF commands on discovery. */
class MeshCorePanel(private val a:Activity,private val root:LinearLayout){
    companion object{
        const val PERMISSION=7951
        private val SERVICE=UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        private val RX=UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        private val TX=UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        private val CCCD=UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
    private val ui=PanelUi(a);private val main=Handler(Looper.getMainLooper());private var active=true
    private var scan:ScanCallback?=null;private var scanner:BluetoothLeScanner?=null
    private val found=linkedMapOf<String,BluetoothDevice>();private val slots=mutableListOf<Session>()
    private lateinit var scanStatus:TextView;private var wired:MeshCoreWired?=null
    private val perms get()=if(Build.VERSION.SDK_INT>=31)arrayOf(Manifest.permission.BLUETOOTH_SCAN,Manifest.permission.BLUETOOTH_CONNECT) else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    fun pause(){stopScan();slots.forEach{it.close()};wired?.pause()}
    fun close(){wired?.close();wired=null;active=false;stopScan();slots.forEach{it.close()};main.removeCallbacksAndMessages(null)}
    private fun stopScan(){scan?.let{runCatching{scanner?.stopScan(it)}};scan=null;scanner=null}
    fun permissionResult(code:Int){if(code==PERMISSION&&active&&perms.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})startScan()else if(code==PERMISSION&&active)scanStatus.text="Permisiuni BLE refuzate"}
    private fun scan(){if(perms.all{a.checkSelfPermission(it)==PackageManager.PERMISSION_GRANTED})startScan()else a.requestPermissions(perms,PERMISSION)}
    private fun startScan(){
        stopScan();found.clear();slots.forEach{it.updateDevices()}
        scanner=a.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner?:run{scanStatus.text="Pornește Bluetooth";return}
        val cb=object:ScanCallback(){
            override fun onScanResult(type:Int,r:ScanResult){main.post{if(active&&scan===this){val d=r.device;found[d.address]=d;slots.forEach{it.updateDevices()};scanStatus.text="${found.size} dispozitive cu NUS (MeshCore neconfirmat)"}}}
            override fun onScanFailed(errorCode:Int){main.post{if(active)scanStatus.text="Scanare BLE eșuată $errorCode"}}
        };scan=cb
        scanner?.startScan(listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()),ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),cb)
        scanStatus.text="Scanare 15 s • UUID NUS"
        main.postDelayed({if(scan===cb){stopScan();scanStatus.text="${found.size} candidați; alege Companion-ul tău."}},15000)
    }
    fun render(){
        ui.put(root,ui.text("MeshCore Companion",26f,true))
        val top=ui.card(root,"Conectare BLE • experimental")
        ui.put(top,ui.text("Două sesiuni independente. Alege numai dispozitivele proprii; NUS nu dovedește MeshCore. Trimiterea se confirmă explicit. Nu se modifică parametrii radio la conectare."))
        scanStatus=ui.text("Nicio scanare");ui.put(top,scanStatus);ui.put(top,ui.button("Scanează Companion BLE"){scan()})
        ui.put(top,ui.button("Oprește scanarea"){stopScan()})
        for(i in 1..2)slots.add(Session(i));wired=MeshCoreWired(a,root).also{it.render()}
    }
    private inner class Session(index:Int){
        private val c=ui.card(root,"Companion $index")
        private val picker=Spinner(a);private var addresses=listOf<String>()
        private val status=ui.text("Deconectat");private val log=ui.text("").apply{setTextIsSelectable(true)}
        private val contacts=linkedMapOf<String,MeshCoreProtocol.Contact>();private val contactPicker=Spinner(a);private var keys=listOf<String>()
        private val text=EditText(a).apply{hint="Mesaj (UTF-8)"}
        private val channel=EditText(a).apply{hint="Canal (index)";setText("0");inputType=2}
        private var gatt:BluetoothGatt?=null;private var incoming:BluetoothGattCharacteristic?=null;private var ready=false;private var verified=false
        private var queryReceived=false;private var mtu=23;private val q=ArrayDeque<ByteArray>();private var writing=false
        private var linkedAddress:String?=null;private var gen=0
        init{
            ui.put(c,picker);updateDevices();ui.put(c,status)
            ui.put(c,ui.button("Conectează"){val addr=addresses.getOrNull(picker.selectedItemPosition)?:return@button;val d=found[addr]?:return@button
                if(slots.any{it!==this&&it.linkedAddress==addr}){status.text="Același Companion este deja alocat celeilalte sesiuni";return@button}
                stopScan();connect(d)})
            ui.put(c,ui.button("Deconectează"){close()})
            ui.put(c,ui.button("Sincronizează contacte"){if(verified){contacts.clear();updateContacts();enqueue(byteArrayOf(4))}})
            ui.put(c,ui.button("Citește mesaje din coadă"){if(verified)enqueue(byteArrayOf(10))})
            ui.put(c,ui.button("Baterie / stocare"){if(verified)enqueue(byteArrayOf(20))})
            ui.put(c,contactPicker);updateContacts();ui.put(c,text)
            ui.put(c,ui.button("Trimite mesaj direct"){val k=keys.getOrNull(contactPicker.selectedItemPosition)?:return@button
                val msg=text.text.toString();confirm("Mesaj direct",msg){enqueue(MeshCoreProtocol.direct(k,msg,System.currentTimeMillis()/1000))}
            });ui.put(c,channel)
            ui.put(c,ui.button("Trimite în canal"){val idx=channel.text.toString().toIntOrNull()?:return@button;val msg=text.text.toString();confirm("Mesaj canal $idx",msg){enqueue(MeshCoreProtocol.channel(idx,msg,System.currentTimeMillis()/1000))}})
            ui.put(c,ui.button("Copiază jurnal"){(a.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("MeshCore",log.text))})
            ui.put(c,ui.button("Șterge jurnal"){log.text=""})
            val scr=ScrollView(a).apply{addView(log)};c.addView(scr,LinearLayout.LayoutParams(-1,ui.dp(250)))
        }
        fun updateDevices(){
            val old=addresses.getOrNull(picker.selectedItemPosition);addresses=found.keys.toList()
            picker.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,addresses.map{addr->runCatching{found[addr]?.name}.getOrNull().orEmpty().ifBlank{"NUS"}+" • "+addr}.ifEmpty{listOf("Scanează întâi")})
            old?.let{addresses.indexOf(it).takeIf{n->n>=0}?.let(picker::setSelection)}
        }
        private fun updateContacts(){keys=contacts.keys.toList();contactPicker.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,contacts.values.map{it.name+" • "+it.key.take(12)+" • hop "+it.hops}.ifEmpty{listOf("Niciun contact")})}
        private fun append(s:String){log.text=(log.text.toString()+"\n"+s).takeLast(30000)}
        private fun confirm(title:String,msg:String,fn:()->Unit){if(!verified){status.text="Handshake MeshCore necesar";return}
            AlertDialog.Builder(a).setTitle(title).setMessage("Transmiți prin stația ta, cu parametrii ei actuali?\n"+msg.take(200)).setNegativeButton("Renunță",null).setPositiveButton("Trimite"){_,_->runCatching(fn).onFailure{status.text=it.message}}.show()
        }
        fun close(){gen++;ready=false;verified=false;queryReceived=false;writing=false;q.clear();incoming=null;linkedAddress=null;gatt?.let{runCatching{it.disconnect();it.close()}};gatt=null;status.text="Deconectat"}
        @Suppress("DEPRECATION")
        private fun connect(d:BluetoothDevice){
            close();linkedAddress=d.address;val g=gen;status.text="Conectare GATT…";mtu=23
            val cb=object:BluetoothGattCallback(){
                override fun onConnectionStateChange(b:BluetoothGatt,s:Int,state:Int){main.post{if(g!=gen||!active)return@post
                    if(s!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED){close();status.text="GATT deconectat ($s)"}else if(state==BluetoothProfile.STATE_CONNECTED){status.text="Negociere MTU…";if(!b.requestMtu(247))b.discoverServices()}
                }}
                override fun onMtuChanged(b:BluetoothGatt,size:Int,s:Int){main.post{if(g==gen&&active){if(s==0)mtu=size;b.discoverServices()}}}
                override fun onServicesDiscovered(b:BluetoothGatt,s:Int){main.post{if(g!=gen||!active)return@post
                    val service=b.getService(SERVICE);incoming=service?.getCharacteristic(RX);val out=service?.getCharacteristic(TX);val desc=out?.getDescriptor(CCCD)
                    if(s!=0||incoming==null||out==null||desc==null||!b.setCharacteristicNotification(out,true)){close();status.text="NUS incompatibil";return@post}
                    desc.value=BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE;if(!b.writeDescriptor(desc)){close();status.text="Nu pot activa notificări"}
                }}
                override fun onDescriptorWrite(b:BluetoothGatt,desc:BluetoothGattDescriptor,s:Int){main.post{if(g==gen&&active){if(s!=0){close();status.text="Notificări refuzate"}else{ready=true;status.text="NUS conectat; verificare MeshCore…";enqueue(MeshCoreProtocol.query());enqueue(MeshCoreProtocol.start())}}}}
                override fun onCharacteristicWrite(b:BluetoothGatt,ch:BluetoothGattCharacteristic,s:Int){main.post{if(g==gen&&active){writing=false;if(s!=0){q.clear();status.text="Scriere BLE eșuată ($s)"}else pump()}}}
                override fun onCharacteristicChanged(b:BluetoothGatt,ch:BluetoothGattCharacteristic){val data=ch.value?.copyOf()?:return;main.post{if(g==gen&&active)frame(data)}}
            }
            gatt=d.connectGatt(a,false,cb,BluetoothDevice.TRANSPORT_LE)
            main.postDelayed({if(gen==g&&!verified){close();status.text="Handshake absent; dispozitivul poate să nu fie MeshCore sau PIN neconfirmat"}},20000)
        }
        @Suppress("DEPRECATION")
        private fun pump(){if(writing||!ready||q.isEmpty())return;val b=gatt?:return;val ch=incoming?:return;val data=q.removeFirst()
            if(data.size>mtu-3){status.text="Cadru depășește MTU negociat: "+mtu;q.clear();return}
            writing=true;ch.writeType=BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT;ch.value=data
            if(!b.writeCharacteristic(ch)){writing=false;q.clear();status.text="Scriere BLE refuzată"}
        }
        private fun enqueue(b:ByteArray){if(!ready){status.text="Neconectat";return};if(q.size<30){q.addLast(b);pump()}}
        private fun frame(b:ByteArray){
            if(b.isEmpty())return
            when(b[0].toInt() and 255){
                13->if(b.size>=2){queryReceived=true;append("Versiune protocol "+(b[1].toInt() and 255))}
                5->if(queryReceived&&b.size>=58){verified=true;status.text="MeshCore conectat • "+MeshCoreProtocol.str(b,58)+" • "+MeshCoreProtocol.u32(b,48)/1000.0+" kHz";enqueue(byteArrayOf(4));enqueue(byteArrayOf(10))}
                2->if(b.size>=5)append("Contacte așteptate: "+MeshCoreProtocol.u32(b,1))
                3,0x8a->MeshCoreProtocol.contact(b)?.let{if(contacts.size<1000||it.key in contacts){contacts[it.key]=it;updateContacts()}}
                4->append("Sincronizare contacte terminată: "+contacts.size)
                7,8,16,17->{MeshCoreProtocol.received(b)?.let{append(it)};if(verified)enqueue(byteArrayOf(10))}
                10->append("Coada de mesaje goală")
                0x83->if(verified)enqueue(byteArrayOf(10))
                6->append("Acceptat pentru trimitere de firmware; livrare neconfirmată")
                0x82->if(b.size>=9)append("ACK primit • "+MeshCoreProtocol.hex(b.copyOfRange(1,5))+" • "+MeshCoreProtocol.u32(b,5)+" ms")
                12->if(b.size>=3)append("Baterie: "+((b[1].toInt() and 255) or ((b[2].toInt() and 255) shl 8))+" mV")
                0->append("OK firmware");1->append("Firmware a refuzat comanda")
            }
        }
    }
}
