package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.*
import android.hardware.usb.*
import android.net.Uri
import android.os.Build
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.widget.*
import java.util.concurrent.Executors

/** Explicit image selection, pre-hash, identify removable USB disk, type confirmation, verify whole image. */
class SdImagePanel(private val a:Activity,private val parent:LinearLayout){
    companion object{const val REQUEST=7827}
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor();private val manager=a.getSystemService(UsbManager::class.java)
    @Volatile private var active=true;@Volatile private var cancelled=false;@Volatile private var writer:UsbSdWriter?=null
    private var receiver:BroadcastReceiver?=null;private var pending:(()->Unit)?=null;private var busy=false
    val working get()=active&&busy
    private var selectedUri:Uri?=null;private var img:MassStorageBot.Image?=null;private var fileName=""
    private lateinit var status:TextView
    private val action=a.packageName+".SD_USB"
    fun close(){active=false;cancelled=true;pending=null;runCatching{writer?.close()};pool.shutdownNow();receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null}
    private fun show(t:String){a.runOnUiThread{if(active)status.text=t}}
    private fun noMountedRemovable(){val sm=a.getSystemService(StorageManager::class.java);require(sm.storageVolumes.none{it.isRemovable&&it.state in listOf("mounted","mounted_ro","checking")}){"Demontează toate mediile de stocare removibile din Android. Nu forțez accesul."}}
    fun render(){val c=ui.card(parent,"X6100 / SD • scrie imagine brută")
        ui.put(c,ui.text("EXPERIMENTAL: numai cititor microSD USB OTG cu Mass Storage BOT și un singur LUN, card demontat din Android. Scrierea distruge partițiile și datele cardului. Folosește un card de test, alimentare stabilă și imaginea oficială .img dezarhivată.",13f))
        status=ui.text("Selectează fișierul IMG local");ui.put(c,status)
        ui.put(c,ui.button("Selectează și verifică IMG") {if(!busy)a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},REQUEST)})
        val hash=EditText(a).apply{hint="SHA-256 publicat (opțional, 64 hex)";setSingleLine()};ui.put(c,hash)
        receiver=object:BroadcastReceiver(){override fun onReceive(context:Context?,intent:Intent?){if(intent?.action==action){val p=pending;pending=null;p?.invoke()}}}
        if(Build.VERSION.SDK_INT>=33)a.registerReceiver(receiver,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED)else a.registerReceiver(receiver,IntentFilter(action))
        ui.put(c,ui.button("Identifică și scrie cardul OTG"){
            if(busy||pending!=null)return@button
            val image=img?:run{status.text="Verifică întâi imaginea";return@button};val uri=selectedUri?:return@button
            val expected=hash.text.toString().trim();if(expected.isNotEmpty()&&!expected.equals(image.sha,true)){status.text="SHA-256 nu corespunde";return@button}
            val d=manager.deviceList.values.filter{UsbSdWriter.candidates(it).isNotEmpty()}.singleOrNull()?:run{status.text="Conectează exact un cititor USB Mass Storage BOT";return@button}
            fun identify(){if(!manager.hasPermission(d)){status.text="Permisiune USB refuzată";return};busy=true;cancelled=false
                pool.execute{try{noMountedRemovable();val medium=UsbSdWriter.open(manager,d).use{it.medium()};require(image.bytes<=medium.bytes&&image.bytes%medium.block==0L){"Imaginea nu încape sau nu este aliniată"}
                    a.runOnUiThread{if(!active)return@runOnUiThread
                        val entry=EditText(a).apply{hint="Scrie exact STERGE";setSingleLine()}
                        AlertDialog.Builder(a).setTitle("Ștergere date pe cardul USB").setMessage("${medium.name} • ${medium.bytes} octeți • ${d.deviceName}\nFișier $fileName (${image.bytes} octeți). Confirmă că ai backup și că acesta este cardul ales.")
                            .setView(entry).setNegativeButton("Anulează"){_,_->busy=false}.setOnCancelListener{busy=false}.setPositiveButton("SCRIE"){_,_->if(entry.text.toString()!="STERGE"){busy=false;status.text="Confirmare incorectă";return@setPositiveButton}
                                pool.execute{try{noMountedRemovable();check(manager.deviceList[d.deviceName]?.deviceId==d.deviceId){"Dispozitiv schimbat"}
                                    UsbSdWriter.open(manager,d).use{w->writer=w;val input=a.contentResolver.openInputStream(uri)?:error("Imagine indisponibilă");var previous=0L;input.use{w.writeAndVerify(it,image,medium,{active&&!cancelled}){phase,done,total->val now=System.nanoTime();if(now-previous>300_000_000L||done==total){previous=now;show("$phase • ${done*100/total}%")}}};show("Scriere completă • SHA-256 verificat. Scoate cititorul și testează cardul.")}
                                }catch(e:Exception){show("Oprit: ${e.message}. Cardul poate fi incomplet.")}finally{writer=null;a.runOnUiThread{busy=false}}}
                            }.show()
                    }
                }catch(e:Exception){show("Verificare USB: ${e.message}");a.runOnUiThread{busy=false}}}
            }
            if(manager.hasPermission(d))identify()else{pending={identify()};manager.requestPermission(d,PendingIntent.getBroadcast(a,7828,Intent(action).setPackage(a.packageName),PendingIntent.FLAG_UPDATE_CURRENT or if(Build.VERSION.SDK_INT>=31)PendingIntent.FLAG_MUTABLE else 0))}
        })
        ui.put(c,ui.button("Anulează operația"){cancelled=true;status.text="Anulare solicitată. Dacă scrierea începuse, cardul poate fi incomplet."})
    }
    fun fileResult(result:Int,data:Intent?){val uri=data?.data?:return;if(result!=Activity.RESULT_OK||busy)return;busy=true;cancelled=false;img=null;selectedUri=null;show("Calculez SHA-256…")
        pool.execute{try{val name=a.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use{if(it.moveToFirst())it.getString(0)else ""}.orEmpty();require(name.endsWith(".img",ignoreCase=true)){"Alege imagine brută .img, nu ZIP"}
            val input=a.contentResolver.openInputStream(uri)?:error("Fișier indisponibil");var last=0L;val inspected=input.use{MassStorageBot.inspect(it,{active&&!cancelled}){n->if(n-last>=64*1024*1024L){last=n;show("Citire: ${n/1048576} MiB")}}}
            a.runOnUiThread{if(active){img=inspected;selectedUri=uri;fileName=name;status.text="$name • ${inspected.bytes} octeți\nSHA-256 ${inspected.sha}"}}
        }catch(e:Exception){show("Imagine: ${e.message}")}finally{a.runOnUiThread{busy=false}}}
    }
}
