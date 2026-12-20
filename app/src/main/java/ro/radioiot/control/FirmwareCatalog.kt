package ro.radioiot.control

import android.app.Activity
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Allowlisted release information and user-initiated downloads.
 * No downloaded binary is executed or flashed automatically. */
class FirmwareCatalog(private val a:Activity,private val root:LinearLayout){
    private data class Source(val name:String,val repo:String?,val page:String)
    private val sources=listOf(
        Source("X6100 OpenX6100","OpenX6100/x6100_gui","https://github.com/OpenX6100/x6100_gui/releases"),
        Source("X6100 1KO125","TheMurusTeam/x6100_gui","https://github.com/TheMurusTeam/x6100_gui/releases"),
        Source("X6100 IU1WXY","IU1WXY/X6100-IU1WXY","https://github.com/IU1WXY/X6100-IU1WXY/releases"),
        Source("Xiegu oficial",null,"https://xiegu.eu/downloads/"),
        Source("Radtel RT-950 Pro Ferrite","FerriteFW/ferrite","https://github.com/FerriteFW/ferrite/releases"),
        Source("Radtel RT-880 • Multi-UVTools",null,"https://spm81.github.io/Multi-UVTools/"),
        Source("Radtel RT-880 • nicFW flasher","nicsure/RT880-FlasherX","https://github.com/nicsure/RT880-FlasherX/releases"),
        Source("Quansheng UV-K5 • egzumer","egzumer/uv-k5-firmware-custom","https://github.com/egzumer/uv-k5-firmware-custom/releases"),
        Source("Baofeng DM-32 • WaveX","uv32-wavex/wavex-dm32","https://wavexradio.com/dm32/install"),
        Source("NanoVNA H/H4","hugen79/NanoVNA-H","https://github.com/hugen79/NanoVNA-H/releases"),
        Source("HackRF Mayhem","portapack-mayhem/mayhem-firmware","https://github.com/portapack-mayhem/mayhem-firmware/releases"),
        Source("HackRF firmware oficial","greatscottgadgets/hackrf","https://github.com/greatscottgadgets/hackrf/releases"),
        Source("Meshtastic","meshtastic/firmware","https://github.com/meshtastic/firmware/releases"),
        Source("MeshCore","meshcore-dev/MeshCore","https://github.com/meshcore-dev/MeshCore/releases"),
        Source("ESP32 esptool","espressif/esptool","https://github.com/espressif/esptool/releases"),
        Source("Yaesu oficial",null,"https://www.yaesu.com/"),
        Source("Baofeng oficial",null,"https://www.baofengradio.com/"),
        Source("Kenwood oficial",null,"https://www.kenwood.com/"),
        Source("Icom oficial",null,"https://www.icomjapan.com/support/firmware/"),
        Source("Alinco oficial",null,"https://www.alinco.com/"),
        Source("AnyTone oficial",null,"https://www.anytone.net/"),
        Source("STM32CubeProgrammer",null,"https://www.st.com/en/development-tools/stm32cubeprog.html"),
        Source("RP2040 / Pico",null,"https://www.raspberrypi.com/documentation/microcontrollers/"),
        Source("Motorola Solutions",null,"https://www.motorolasolutions.com/"),
        Source("tinySA",null,"https://tinysa.org/"))
    private val ui=PanelUi(a);private val exec=Executors.newSingleThreadExecutor()
    private val prefs=a.getSharedPreferences("firmware_catalog",0)
    private var seq=0
    @Volatile private var active=true
    fun close(){active=false;exec.shutdownNow()}
    private fun open(url:String){a.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url)))}
    fun render(){
        val c=ui.card(root,"Catalog firmware • GitHub și producători")
        val picker=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,sources.map{it.name});setSelection(prefs.getInt("source",0).coerceIn(0,sources.lastIndex))}
        ui.put(c,picker)
        val installed=EditText(a).apply{hint="Versiune instalată (opțional, exact tag)";setSingleLine()}
        installed.setText(prefs.getString("tag_"+picker.selectedItemPosition,""))
        ui.put(c,installed)
        val auto=CheckBox(a).apply{text="Verifică automat sursa GitHub selectată la deschiderea catalogului";isChecked=prefs.getBoolean("auto",false);setOnCheckedChangeListener{_,checked->prefs.edit().putBoolean("auto",checked).apply()}}
        ui.put(c,auto)
        val status=ui.text("Selectează un model");ui.put(c,status)
        val results=ui.col();ui.put(c,results)
        ui.put(c,ui.button("Deschide sursa"){open(sources[picker.selectedItemPosition].page)})
        val checkButton=ui.button("Verifică ultima versiune GitHub"){
            val index=picker.selectedItemPosition;val s=sources[index];val old=installed.text.toString().trim();val request=++seq
            prefs.edit().putInt("source",index).putString("tag_$index",old).apply()
            results.removeAllViews()
            if(s.repo==null){status.text="Verifică pagina oficială a producătorului";open(s.page);return@button}
            status.text="Citesc versiunea publică…"
            exec.execute{
                try{
                    val conn=URL("https://api.github.com/repos/"+s.repo+"/releases/latest").openConnection() as HttpURLConnection
                    val obj=try{conn.connectTimeout=6000;conn.readTimeout=10000;conn.setRequestProperty("Accept","application/vnd.github+json");conn.setRequestProperty("User-Agent","RadioIoTAndroid");check(conn.responseCode==200){"GitHub HTTP "+conn.responseCode};JSONObject(conn.inputStream.bufferedReader().use{it.readText()})}finally{conn.disconnect()}
                    val tag=obj.optString("tag_name","necunoscut")
                    a.runOnUiThread{if(active&&request==seq){
                        results.removeAllViews();status.text=s.name+" • "+tag+" • "+obj.optString("published_at").take(10)+if(old.isNotEmpty())if(old==tag)" • același tag" else " • tag diferit (verifică versiunea)" else ""
                        ui.put(results,ui.text(obj.optString("body").take(2500),13f))
                        val assets=obj.optJSONArray("assets")?:JSONArray()
                        for(i in 0 until minOf(assets.length(),25)){
                            val item=assets.optJSONObject(i)?:continue
                            val nm=item.optString("name");val u=item.optString("browser_download_url")
                            val digest=item.optString("digest")
                            if(nm.matches(Regex("[A-Za-z0-9._+() -]{1,160}"))&&u.startsWith("https://github.com/"+s.repo+"/releases/download/")){
                                ui.put(results,ui.text(nm+" • "+item.optLong("size")+" bytes"+if(digest.isNotBlank())"\n"+digest else "\nHash publicat: indisponibil",12f))
                                ui.put(results,ui.button("Descarcă "+nm){
                                    android.app.AlertDialog.Builder(a).setTitle("Descarcă firmware").setMessage("Verifică modelul, revizia hardware și hash-ul înainte de instalare. Fișierul nu va fi scris automat.")
                                        .setNegativeButton("Renunță",null).setPositiveButton("Descarcă"){_,_->
                                            runCatching{
                                                val req=DownloadManager.Request(Uri.parse(u)).setTitle(nm).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,nm)
                                                a.getSystemService(DownloadManager::class.java).enqueue(req);status.text="Descărcare solicitată"
                                            }.onFailure{status.text="Descărcare: "+it.message}
                                        }.show()
                                })
                            }
                        }
                    }}
                }catch(e:Exception){a.runOnUiThread{if(active&&request==seq)status.text="Verificare eșuată: "+e.message}}
            }
        }
        ui.put(c,checkButton)
        picker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,v:android.view.View?,position:Int,id:Long){seq++;results.removeAllViews();installed.setText(prefs.getString("tag_$position",""));prefs.edit().putInt("source",position).apply();status.text="Selectat: "+sources[position].name;if(auto.isChecked&&sources[position].repo!=null)checkButton.performClick()}
        }
        val q=EditText(a).apply{hint="Alt model (ex. TK11, DM-32, STM32)";setSingleLine()};ui.put(c,q)
        ui.put(c,ui.button("Caută proiecte firmware pe GitHub"){
            val query=q.text.toString().trim().ifBlank{sources[picker.selectedItemPosition].name}.take(100)
            val request=++seq;status.text="Caut proiecte…";results.removeAllViews()
            exec.execute{
                try{
                    val conn=URL("https://api.github.com/search/repositories?q="+Uri.encode(query+" firmware")+"&per_page=10&sort=updated").openConnection() as HttpURLConnection
                    val obj=try{conn.instanceFollowRedirects=false;conn.connectTimeout=6000;conn.readTimeout=10000;conn.setRequestProperty("Accept","application/vnd.github+json");conn.setRequestProperty("User-Agent","RadioIoTAndroid");check(conn.responseCode==200){"GitHub HTTP "+conn.responseCode};JSONObject(conn.inputStream.bufferedReader().use{it.readText()})}finally{conn.disconnect()}
                    val items=obj.optJSONArray("items")?:JSONArray()
                    a.runOnUiThread{if(active&&seq==request){status.text="${items.length()} proiecte • rezultate nevalidate";for(i in 0 until items.length()){
                        val item=items.optJSONObject(i)?:continue;val full=item.optString("full_name");if(!full.matches(Regex("[A-Za-z0-9._-]+/[A-Za-z0-9._-]+")))continue
                        ui.put(results,ui.text(full+" • "+item.optString("description").take(200),13f));ui.put(results,ui.button("Vezi sursa "+full){open("https://github.com/"+full)})
                    }}}
                }catch(e:Exception){a.runOnUiThread{if(active&&seq==request)status.text="Căutare indisponibilă: "+e.message}}
            }
        })
        ui.put(c,ui.text("Catalogul nu certifică compatibilitatea unei imagini. Instalare numai prin utilitarul specific modelului; scriere ESP32-S3 disponibilă separat. Card SD bootabil necesită un scriitor de imagini validat.",12f))
    }
}
