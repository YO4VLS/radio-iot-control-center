package ro.radioiot.control

import android.app.*
import android.content.*
import android.hardware.usb.*
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import android.widget.*
import java.util.concurrent.Executors
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** Explicit per-model programming; no generic flash and no PTT. */
class RadioManagerPanel(private val a:Activity,private val root:LinearLayout){
    companion object{const val CSV_IN=7931;const val CSV_OUT=7932;const val BACKUP_OUT=7933;const val BACKUP_IN=7934;const val FLASH_IN=7935;const val CLONE_OUT=7937;const val CLONE_IN=7938;val requests=(CSV_IN..FLASH_IN)+CLONE_OUT+CLONE_IN}
    private val ui=PanelUi(a);private val manager=a.getSystemService(UsbManager::class.java)
    private val pool=Executors.newSingleThreadExecutor()
    private val action=a.packageName+".RADIO_MANAGER_USB"
    @Volatile private var active=true;@Volatile private var port:UsbBinaryPort?=null
    private var receiver:BroadcastReceiver?=null;private var pending:(()->Unit)?=null;private var busy=false
    private val plan=MemoryEditor(a,{b,n->export=b;file(CSV_OUT,"text/csv",n)},{file(CSV_IN,"*/*")}){if(active)status.text=it}
    private var backup:ByteArray?=null;private var backupSaved=false;private var restored:ByteArray?=null;private var firmwareImage:K5Firmware.Image?=null;private var k5version=""
    private var connectionProfile=""
    private var clone:YaesuClone.Image?=null;private var cloneSaved=false;@Volatile private var cloning=false;private lateinit var cloneState:TextView
    private lateinit var status:TextView
    private var export:ByteArray?=null
    private fun msg(s:String){a.runOnUiThread{if(active)status.text=s}}
    val working get()=active&&busy
    fun close(){active=false;pending=null;runCatching{port?.close()};port=null;pool.shutdownNow();receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null;a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
    private fun task(label:String,fn:()->Unit){
        if(busy){status.text="Operație în curs";return};busy=true;status.text=label
        pool.execute{try{fn()}catch(e:Exception){msg("$label: ${e.message}")}finally{a.runOnUiThread{busy=false;if(active)a.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}}}
    }
    private fun frames(expected:String):SerialFrames{
        require(connectionProfile==expected){"Conectează profilul corespunzător"}
        val p=port?:error("Port USB neconectat")
        return SerialFrames(object:RadioWire{override fun write(data:ByteArray)=p.write(data);override fun read(timeout:Int)=p.read(timeout)})
    }
    private fun stock(v:String)=v.matches(Regex("(k5_|app_)?2\\.01\\.[0-9]{2}"))
    private fun file(request:Int,type:String,filename:String?=null){
        val i=Intent(if(filename==null)Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply{
            this.type=type;addCategory(Intent.CATEGORY_OPENABLE);if(filename!=null)putExtra(Intent.EXTRA_TITLE,filename)
        };a.startActivityForResult(i,request)
    }
    fun render(){
        val cc=ui.card(root,"Radio Manager • USB OTG")
        ui.put(cc,ui.text("CAT Yaesu FT-857 / FT-897; Quansheng UV-K5 original: backup, listă canale, editare selectivă și RAW firmware test. Nu emite, nu modifică limite RF sau calibrarea.",13f))
        val devices=manager.deviceList.values.filter{UsbBinaryPort.supported(it)}
        val d=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,devices.map{"${it.productName?:"USB"} %04X:%04X".format(it.vendorId,it.productId)})};ui.put(cc,d)
        val profiles=listOf("Yaesu FT-857 / FT-897 • CAT 8N2","Quansheng UV-K5 original • 38400 8N1","Yaesu FT-857 / FT-817 • CLONE 9600 8N1")
        val profile=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,profiles)};ui.put(cc,profile)
        val baud=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("4800","9600","38400","115200"))};ui.put(cc,baud)
        ui.put(cc,ui.text("Yaesu: CAT RATE (meniul 019) și CAT/LIN/TUN = CAT. Cablu CAT dedicat, nu RS-232 direct în TTL. Nu utiliza cablu cu RTS/DTR legate la PTT.",12f))
        status=ui.text("Conectează cablul potrivit modelului");ui.put(cc,status)
        receiver=object:BroadcastReceiver(){override fun onReceive(c:Context?,i:Intent?){if(i?.action==action){val p=pending;pending=null;p?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action))
        ui.put(cc,ui.button("Conectează cablu USB"){if(busy||pending!=null)return@button
            val dev=devices.getOrNull(d.selectedItemPosition)?:run{status.text="Conectează adaptorul și redeschide modulul";return@button}
            val p=listOf("yaesu","k5","clone")[profile.selectedItemPosition.coerceAtLeast(0)];val speed=if(p=="k5")38400 else if(p=="clone")9600 else baud.selectedItem.toString().toInt()
            fun connect(){if(!manager.hasPermission(dev)){status.text="USB refuzat";return}
                task("Conectare…"){port?.close();port=null;connectionProfile="";backup=null;backupSaved=false;restored=null;k5version=""
                    val opened=UsbBinaryPort.open(manager,dev,speed,if(p=="yaesu")2 else 1,"Radio Manager");if(!active){opened.close();return@task};port=opened;connectionProfile=p;msg("USB conectat • $speed baud • $p")}}
            if(manager.hasPermission(dev))connect()else{pending={connect()};UsbAccess.request(a, manager, dev, 7936, action)}
        })
        ui.put(cc,ui.button("Deconectează"){if(!busy){port?.close();port=null;connectionProfile="";backup=null;backupSaved=false;status.text="Deconectat"}})
        val cat=ui.card(root,"CAT • FT-857 / FT-897")
        val catFreq=EditText(a).apply{hint="MHz";setText("145.50000");inputType=android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL};ui.put(cat,catFreq)
        val catModes=YaesuCat.modes.keys.toList()
        val catMode=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,catModes);setSelection(catModes.indexOf("FM"))};ui.put(cat,catMode)
        fun show(s:CatStatus){a.runOnUiThread{if(active){catFreq.setText(String.format(Locale.US,"%.5f",s.hz/1e6));catMode.setSelection(catModes.indexOf(s.mode));status.text="CAT verificat: %.5f MHz • ${s.mode}".format(s.hz/1e6)}}}
        ui.put(cat,ui.button("Citește VFO și mod"){task("Citesc CAT…"){show(YaesuCat.status(frames("yaesu")))}})
        ui.put(cat,ui.button("Aplică frecvența și modul (VFO)"){val hz=PanelForm.mhz(catFreq.text.toString())?:run{status.text="Scrie frecvența în MHz";return@button};val m=catMode.selectedItem.toString()
            task("Setez VFO…"){show(YaesuCat.apply(frames("yaesu"),hz,m))}
        })
        ui.put(cat,ui.button("Acordă VFO la canalul ales"){val c=plan.chosen?:run{status.text="Atinge întâi un canal din planul de mai jos";return@button};val m=c.mode
            if(m !in catModes){status.text="Mod incompatibil CAT";return@button};task("Acord CAT…"){show(YaesuCat.apply(frames("yaesu"),c.hz,m))}
        })
        plan.render(root)
        cloneCard()
        val k5=ui.card(root,"Quansheng UV-K5 original • canale și backup")
        ui.put(k5,ui.text("Citește EEPROM completă 8192 octeți, exportă canale și salvează backup înainte de modificare. Scriere numai în zonele canalelor, nu setări, blocări sau calibrare. Doar firmware OEM 2.01.xx; alte variante rămân nevalidate.",13f))
        ui.put(k5,ui.button("Citește EEPROM și extrage canale"){task("Citesc UV-K5…"){val s=frames("k5");val fw=K5Protocol.hello(s);FirmwareKnown.keep("k5",FirmwareSeen("Stație UV-K5",FirmwareFile.K5,fw,"citit prin cablu"));require(stock(fw)){"Firmware nevalidat: $fw"}
            val b=K5Protocol.backup(s,{active}){n->if(n%1024==0)msg("EEPROM ${n*100/8192}%")}
            val list=K5Protocol.channels(b);a.runOnUiThread{if(active){k5version=fw;backup=b;backupSaved=false;plan.replace(list,"$fw • ${list.size} canale • SHA-256 ${K5Protocol.sha(b)}\nPlanul dinainte se aduce înapoi cu „Anulează ultima schimbare”.")}}
        }})
        ui.put(k5,ui.button("Salvează backup EEPROM BIN"){val b=backup?:run{status.text="Citește EEPROM întâi";return@button};export=b.copyOf();file(BACKUP_OUT,"application/octet-stream","UVK5_EEPROM_${k5version.replace('/','_')}.bin")})
        ui.put(k5,ui.button("Scrie canalul ales în UV-K5"){val c=plan.chosen?:run{status.text="Atinge întâi un canal din planul de mai sus";return@button};val b=backup?:run{status.text="Citește și salvează EEPROM întâi";return@button}
            require(backupSaved&&stock(k5version)){"Salvează backup-ul mai întâi"}
            require(c.number in 1..200&&c.name.length<=10&&c.name.all{it.code in 32..126}&&c.mode in listOf("FM","NFM","AM","NAM")&&c.duplex!="split"&&c.hz%10L==0L&&c.offset%10L==0L){"Canal UV-K5 incompatibil"}
            val old=K5Protocol.channels(b).firstOrNull{it.number==c.number}?:error("Această versiune editează numai canale deja existente")
            // Limit changes to same amateur band and preserve tone/settings; prevent accidental out-of-band TX config.
            fun band(h:Long)=if(h in 144000000..146000000)1 else if(h in 430000000..440000000)2 else 0
            require(band(c.hz)!=0&&band(c.hz)==band(old.hz)){"Editează numai canale radioamator în aceeași bandă 144–146 / 430–440 MHz"}
            val tx=when(c.duplex){"+"->c.hz+c.offset;"-"->c.hz-c.offset;"off"->0;else->c.hz}
            require(tx==0L||band(tx)==band(c.hz)){"Frecvență TX în afara benzii"}
            TrDialog(a).setTitle("Scrie canal ${c.number} în stație").setMessage("Verifică frecvența, decalajul și modul. Tonul, puterea și pasul din plan NU se scriu; rămân cele din stație. Nu se trimite PTT. Backup salvat.").setNegativeButton("Renunță",null).setPositiveButton("Scrie și verifică"){_,_->
                task("Scriu canalul…"){val s=frames("k5");require(K5Protocol.hello(s)==k5version){"Firmware schimbat"}
                    val at=(c.number-1)*16;val oldRaw=K5Protocol.readBlock(s,at,16);require(oldRaw.contentEquals(b.copyOfRange(at,at+16))){"Canalul s-a modificat; recitește EEPROM"}
                    val raw=oldRaw.copyOf();val x=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);x.putInt(0,(c.hz/10).toInt());x.putInt(4,(if(c.duplex=="off")c.hz else if(c.duplex.isEmpty())0 else c.offset).div(10).toInt())
                    raw[11]=((raw[11].toInt() and 0xec) or (if(c.mode=="AM"||c.mode=="NAM")0x10 else 0) or when(c.duplex){"+"->1;"-","off"->2;else->0}).toByte()
                    raw[12]=((raw[12].toInt() and 0xfd) or if(c.mode=="NFM"||c.mode=="NAM")2 else 0).toByte()
                    val atName=0xf50+at;val tag=ByteArray(16);c.name.padEnd(10,' ').toByteArray(Charsets.US_ASCII).copyInto(tag)
                    K5Protocol.writeChannelBlock(s,at,raw);K5Protocol.writeChannelBlock(s,atName,tag)
                    raw.copyInto(b,at);tag.copyInto(b,atName);msg("Canal ${c.number} scris și verificat. Tonurile neschimbate.")
                }
            }.show()
        })
        ui.put(k5,ui.button("Alege backup BIN pentru restaurare canale"){file(BACKUP_IN,"*/*")})
        ui.put(k5,ui.button("Restaurează numai canalele din backup"){val src=restored?:run{status.text="Alege backup BIN";return@button}
            require(backupSaved&&backup!=null&&stock(k5version)){"Citește și salvează backup curent mai întâi"}
            val entry=EditText(a).apply{hint="Scrie RESTAUREAZA"}
            TrDialog(a).setTitle("Restaurare experimentală • 200 canale").setMessage("Numai un backup din același model și firmware. Zonele de calibrare și setările globale sunt protejate.").setView(entry).setNegativeButton("Anulează",null).setPositiveButton("Restaurare"){_,_->if(entry.text.toString()!="RESTAUREAZA"){status.text="Anulat";return@setPositiveButton}
                task("Restaurez…"){val s=frames("k5");require(K5Protocol.hello(s)==k5version);val original=backup!!
                    var written=0;for(range in listOf(0 until 0xc80,0xf50 until 0x1bd0,0xd60 until 0xe28)){
                        var at=range.first;while(at<=range.last){check(active){"Oprit"};val n=minOf(128,range.last-at+1);val next=src.copyOfRange(at,at+n);val actual=K5Protocol.readBlock(s,at,n)
                            require(actual.contentEquals(original.copyOfRange(at,at+n))){"EEPROM schimbată; recitește backup"}
                            if(!next.contentEquals(actual)){K5Protocol.writeChannelBlock(s,at,next);next.copyInto(original,at);written++};at+=n
                        }
                    };msg("Restaurare: $written blocuri scrise și verificate.");a.runOnUiThread{if(active)plan.replace(K5Protocol.channels(original),"Restaurare: $written blocuri scrise și verificate.")}
                }
            }.show()
        })
        val fl=ui.card(root,"Firmware UV-K5 • RAW original")
        ui.put(fl,ui.text("EXPERIMENTAL, fără test hardware. Doar UV-K5 original DP32G030 și RAW OEM 2.01.xx, dezarhivat/decriptat de sursă. Nu folosi fișiere .bin criptate, firmware K5 V2/V3, TK11 sau clone. Bootloaderul nu permite readback; se verifică ACK pe fiecare pagină. O întrerupere poate bloca stația.",13f))
        ui.put(fl,ui.button("Alege și verifică imagine RAW"){file(FLASH_IN,"*/*")})
        val hash=EditText(a).apply{hint="SHA-256 de la sursă (64 hex)";setSingleLine()};ui.put(fl,hash)
        ui.put(fl,ui.button("Instalează firmware RAW (test)"){val image=firmwareImage?:run{status.text="Alege imaginea RAW";return@button}
            require(hash.text.toString().trim().equals(image.sha,true)){"Hash publicat trebuie să corespundă exact"}
            require(backupSaved){"Salvează mai întâi backup EEPROM în modul normal"}
            val entry=EditText(a).apply{hint="Scrie UVK5 ORIGINAL"}
            TrDialog(a).setTitle("Flash UV-K5 • risc de blocare").setMessage("Versiune ${image.version}. Verifică modelul și hash-ul. Pune stația în bootloader manual, menține alimentarea și cablul, nu închide ecranul. Scriere maxim 0xF000, fără bootloader.").setView(entry).setNegativeButton("Renunță",null).setPositiveButton("Instalează"){_,_->if(entry.text.toString()!="UVK5 ORIGINAL"){status.text="Anulat";return@setPositiveButton}
                a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                task("Aștept bootloader…"){val s=frames("k5");K5Firmware.flash(s,image,{active}){n->if(n%2048==0||n==image.bytes.size)msg("Firmware ${n*100/image.bytes.size}% • ACK")};msg("Toate paginile confirmate. Fără readback; repornește manual și verifică stația.")}
            }.show()
        })
    }
    private fun cloneCard(){
        val card=ui.card(root,"Yaesu • citește memoriile (CLONE)")
        ui.put(card,ui.text("Stația își trimite toată memoria, iar telefonul doar confirmă blocurile primite. De aici nu se poate scrie în stație.",13f))
        val steps=ui.text("",13f).apply{tag="clone:steps"};val families=YaesuClone.Family.values()
        val family=PanelForm(a,ui).spinner(families.map{it.label},0){i->val f=families[i];steps.text="1. Oprește stația și leagă cablul la mufa ${if(f==YaesuClone.Family.FT857)"CAT/LINEAR" else "ACC"}.\n2. Mai sus alege profilul CLONE și conectează cablul USB.\n3. Pornește stația ținând apăsate MODE < și MODE >. Pe ecran apare CLONE MODE.\n4. Apasă „Citește memoria” aici, apoi tasta ${f.send} pe stație, în cel mult 90 de secunde.\n\nNu apăsa tasta ${f.receive}: pune stația să aștepte date."}.apply{tag="clone:family"}
        ui.put(card,family);ui.put(card,steps);cloneState=ui.text("Nicio memorie citită",13f,true).apply{tag="clone:state"};ui.put(card,cloneState)
        ui.put(card,ui.button("Citește memoria"){if(busy){status.text="Operație în curs";return@button};if(connectionProfile!="clone"){cloneState.text="Conectează întâi cablul cu profilul CLONE";return@button}
            val p=port?:run{cloneState.text="Port USB neconectat";return@button};val f=families[family.selectedItemPosition];cloning=true;cloneState.text="Aștept stația: apasă tasta ${f.send}";a.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            task("Citesc memoria stației…"){val wire=object:RadioWire{override fun write(data:ByteArray)=p.write(data);override fun read(timeout:Int)=p.read(timeout)}
                try{val im=YaesuClone.read(wire,f,active={active&&cloning}){n,_->a.runOnUiThread{if(active)cloneState.text="Am primit $n blocuri"}};a.runOnUiThread{if(active){status.text="Memoria stației a fost citită";took(im,false);saveClone()}}}
                catch(e:Exception){a.runOnUiThread{if(active)cloneState.text="Citire oprită. ${e.message}"};throw e}finally{cloning=false}}
        }.apply{tag="clone:read"})
        ui.put(card,ui.button("Oprește citirea"){cloning=false})
        ui.put(card,ui.button("Salvează copia BIN"){saveClone()}.apply{tag="clone:save"})
        ui.put(card,ui.button("Pune canalele în plan"){toPlan()}.apply{tag="clone:plan"})
        ui.put(card,ui.button("Deschide o copie BIN sau IMG"){file(CLONE_IN,"*/*")})
    }
    private fun took(im:YaesuClone.Image,saved:Boolean){clone=im;cloneSaved=saved;val n=YaesuClone.channels(im).channels.size;cloneState.text="${im.model.label} • $n canale • ${im.bytes.size} octeți"}
    private fun saveClone(){val im=clone?:run{cloneState.text="Citește întâi memoria stației";return};export=im.bytes.copyOf();file(CLONE_OUT,"application/octet-stream","Yaesu_${im.model.label.filter{it.isLetterOrDigit()||it=='-'}}_${java.text.SimpleDateFormat("yyyyMMdd_HHmm",Locale.US).format(java.util.Date())}.bin")}
    private fun toPlan(){val im=clone?:run{cloneState.text="Citește întâi memoria stației";return};if(!cloneSaved){cloneState.text="Salvează întâi copia BIN";return};plan.offer(YaesuClone.channels(im),im.model.label)}
    fun fileResult(request:Int,result:Int,data:Intent?){
        val uri=data?.data?:return;if(result!=Activity.RESULT_OK||!active)return
        if(request in listOf(CSV_OUT,BACKUP_OUT,CLONE_OUT)){
            val b=export?:return;export=null;task("Salvez…"){a.contentResolver.openOutputStream(uri)?.use{it.write(b)}?:error("Fișier indisponibil");a.runOnUiThread{if(active){if(request==BACKUP_OUT)backupSaved=true;status.text="Salvat • ${b.size} octeți";if(request==CLONE_OUT&&clone?.bytes?.contentEquals(b)==true){cloneSaved=true;toPlan()}}}};return
        }
        task("Citesc fișier…"){
            val limit=when(request){CSV_IN->1024*1024;BACKUP_IN->8192;CLONE_IN->16384;else->K5Firmware.LIMIT}
            val input=a.contentResolver.openInputStream(uri)?:error("Fișier indisponibil")
            val b=input.use{stream->val out=java.io.ByteArrayOutputStream();val temp=ByteArray(8192);while(true){val n=stream.read(temp);if(n<0)break;if(n==0)continue;require(out.size()+n<=limit){"Fișier prea mare"};out.write(temp,0,n)};out.toByteArray()}
            when(request){
                CSV_IN->{val c=ChannelCsv.read(b.toString(Charsets.UTF_8));a.runOnUiThread{if(active)plan.offer(c)}}
                BACKUP_IN->{require(b.size==8192);a.runOnUiThread{if(active){restored=b;status.text="Backup ales • SHA-256 ${K5Protocol.sha(b)}"}}}
                CLONE_IN->{val im=YaesuClone.open(YaesuClone.strip(b))?:error("nu este o copie FT-857, FT-817 sau FT-818");a.runOnUiThread{if(active){status.text="Copie deschisă";took(im,true);toPlan()}}}
                FLASH_IN->{val image=K5Firmware.inspect(b);a.runOnUiThread{if(active){firmwareImage=image;status.text="RAW ${image.version} • ${b.size} octeți\nSHA-256 ${image.sha}"}}}
            }
        }
    }
}
