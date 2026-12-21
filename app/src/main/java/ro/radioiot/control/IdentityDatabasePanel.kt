package ro.radioiot.control
import android.app.Activity
import android.content.Intent
import android.content.Context
import android.widget.*
import java.io.*
import java.security.MessageDigest
import java.util.concurrent.Executors

object IdentityDatabases{
    private fun file(c:Context,name:String)=File(c.filesDir,"identity-"+name)
    fun oui(c:Context):MacVendorTable=runCatching{file(c,"oui").inputStream().use(MacVendorTable::read)}.getOrElse{c.assets.open("ieee_mac_vendors.tsv.gz").use(MacVendorTable::read)}
    private val baseline=mapOf(0x0006 to "Microsoft",0x000a to "Qualcomm Technologies International",0x000f to "Broadcom",0x004c to "Apple",0x0059 to "Nordic Semiconductor",0x0075 to "Samsung Electronics",0x00e0 to "Google",0x0157 to "Xiaomi",0x02e5 to "Espressif",0x0499 to "Ruuvi Innovations")
    @Volatile private var cached:Map<Int,String>?=null
    fun companies(c:Context)=cached?:runCatching{file(c,"ble").inputStream().use(::readCompanies)}.getOrElse{runCatching{c.assets.open("ble_companies.tsv").use(::readCompanies)}.getOrDefault(baseline)}.also{cached=it}
    @Volatile private var serviceNames:Map<String,String>?=null
    fun service(c:Context,uuid:String):String?{
        val names=serviceNames?:runCatching{c.assets.open("ble_services.tsv").bufferedReader().useLines{lines->lines.filter{!it.startsWith("#")&&it.contains('\t')}.associate{it.substringBefore('\t') to it.substringAfter('\t')}}}.getOrDefault(emptyMap()).also{serviceNames=it}
        val key=uuid.lowercase(java.util.Locale.ROOT);return names[key]?:BleIdentity.shortUuid(key)?.let{names["%04x".format(it)]}
    }
    fun readCompanies(input:InputStream):Map<Int,String>{
        val out=linkedMapOf<Int,String>()
        input.bufferedReader(Charsets.UTF_8).useLines{lines->lines.take(10001).forEach{line->
            if(!line.startsWith("#")&&line.isNotBlank()){
                val f=line.split('\t',limit=2);require(f.size==2&&f[0].matches(Regex("[0-9a-fA-F]{4}"))&&f[1].length in 1..160&&f[1].none{it.isISOControl()}){"Rând BLE invalid"}
                require(out.put(f[0].toInt(16),f[1])==null){"ID duplicat"}
            }
        }};require(out.size in 10..10000);return out
    }
    fun updateCompanies(c:Context):Pair<Int,String>{
        val url=java.net.URL("https://raw.githubusercontent.com/nordicsemi/bluetooth-numbers-database/master/v1/company_ids.json")
        val conn=url.openConnection() as javax.net.ssl.HttpsURLConnection
        val bytes=try{conn.connectTimeout=10000;conn.readTimeout=10000;conn.instanceFollowRedirects=false;require(conn.responseCode==200){"HTTP "+conn.responseCode}
            conn.inputStream.use{inp->val out=ByteArrayOutputStream();val buffer=ByteArray(8192);while(true){val n=inp.read(buffer);if(n<0)break;require(out.size()+n<=2_000_000);out.write(buffer,0,n)};out.toByteArray()}
        }finally{conn.disconnect()}
        val data=org.json.JSONArray(bytes.toString(Charsets.UTF_8));require(data.length() in 3000..10000){"Bază incompletă"}
        val out=StringBuilder("# Nordic Bluetooth Numbers Database • HTTPS\n")
        for(i in 0 until data.length()){val r=data.getJSONObject(i);val code=r.getInt("code");require(code in 0..65535);val name=r.getString("name").trim().replace(Regex("\\s+")," ");out.append("%04X".format(code)).append('\t').append(name).append('\n')}
        val payload=out.toString().toByteArray(Charsets.UTF_8);val sha=MessageDigest.getInstance("SHA-256").digest(payload).joinToString(""){"%02x".format(it.toInt() and 255)}
        return replace(c,"ble",payload,sha) to sha
    }
    fun reset(c:Context,name:String){require(name in listOf("oui","ble"));file(c,name).delete();file(c,name+".previous").delete();cached=null}
    fun rollback(c:Context,name:String):Boolean{
        require(name in listOf("oui","ble"));val prev=file(c,name+".previous");if(!prev.exists())return false
        val live=file(c,name);if(!prev.renameTo(live))return false;cached=null;return true
    }
    fun info(c:Context,name:String)=file(c,name).let{if(it.exists())"Import local • "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it.lastModified())) else "Baza inclusă"}
    fun replace(c:Context,name:String,bytes:ByteArray,expected:String):Int{
        require(name in listOf("oui","ble"));require(bytes.size in 1..12_000_000)
        val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
        require(hash.equals(expected,true)){"SHA-256 diferit; nimic nu a fost actualizat"}
        val size=if(name=="oui")MacVendorTable.read(bytes.inputStream()).size.also{require(it>=10000){"Bază OUI incompletă"}} else readCompanies(bytes.inputStream()).size
        val live=file(c,name);val prev=file(c,name+".previous");val tmp=file(c,name+".tmp");tmp.outputStream().use{it.write(bytes);it.fd.sync()}
        if(live.exists()){live.copyTo(prev,overwrite=true)}
        check(tmp.renameTo(live)){"Nu pot actualiza atomic fișierul"};cached=null;return size
    }
}
class IdentityDatabasePanel(private val a:Activity,private val root:LinearLayout){
    companion object{const val IMPORT=7955}
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor();private var active=true
    private var name="oui";private var expected="";private lateinit var status:TextView
    fun close(){active=false;pool.shutdownNow()}
    fun render(){
        ui.put(root,ui.text("Baze de date",26f,true))
        val c=ui.card(root,"Actualizare independentă de APK")
        status=ui.text("OUI: "+IdentityDatabases.info(a,"oui")+"\nBLE: "+IdentityDatabases.info(a,"ble"));ui.put(c,status)
        ui.put(c,ui.text("Importă numai un pachet de la o sursă verificată separat. OUI: TSV gzip prefix TAB organizație (6/7/9 hex). BLE: TSV cu identificator hex pe 4 caractere TAB companie. Verificarea SHA-256 necesită hash-ul de încredere al fișierului; nu confirmă singură autorul. Baza inițială rămâne în APK."))
        val hash=EditText(a).apply{hint="SHA-256 de la sursă";setSingleLine()};ui.put(c,hash)
        fun select(k:String){val h=hash.text.toString().trim();if(!h.matches(Regex("[0-9a-fA-F]{64}"))){status.text="Introdu SHA-256 de la sursa verificată";return};name=k;expected=h;a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},IMPORT)}
        ui.put(c,ui.button("Import IEEE OUI gzip"){select("oui")});ui.put(c,ui.button("Import Bluetooth Company IDs"){select("ble")})
        ui.put(c,ui.button("Actualizează Company IDs BLE online"){status.text="Descarc baza publică Nordic prin HTTPS…";pool.execute{
            val r=runCatching{IdentityDatabases.updateCompanies(a)}
            a.runOnUiThread{if(active)status.text=r.fold({"Actualizat: ${it.first} companii\nSHA-256 local: ${it.second}\nRescanează BLE."},{"Actualizare eșuată; baza precedentă rămâne: "+it.message})}
        }})
        ui.put(c,ui.text("Online: HTTPS GitHub, sursă Nordic fixă, verificare structurală; hash calculat local, nu semnătură de editor. Nu trimite inventarul rețelei."))
        for(k in listOf("oui","ble")){
            ui.put(c,ui.button("Revino la versiunea anterioară $k"){status.text=if(IdentityDatabases.rollback(a,k))"Restaurat $k" else "Nicio versiune anterioară"})
            ui.put(c,ui.button("Resetează la baza inclusă $k"){android.app.AlertDialog.Builder(a).setTitle("Resetezi baza $k?").setNegativeButton("Renunță",null).setPositiveButton("Resetează"){_,_->IdentityDatabases.reset(a,k);status.text="Baza inclusă activă"}.show()})
        }
        listOf("IEEE Registration Authority" to "https://standards.ieee.org/products-programs/regauth/","Bluetooth SIG Assigned Numbers" to "https://www.bluetooth.com/specifications/assigned-numbers/").forEach{(n,u)->ui.put(c,ui.button(n){a.startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(u)))})}
    }
    fun fileResult(result:Int,data:Intent?){val uri=data?.data?:return;if(result!=Activity.RESULT_OK||!active)return
        val k=name;val hash=expected;status.text="Validez pachetul…";pool.execute{
            val r=runCatching{val bytes=a.contentResolver.openInputStream(uri)?.use{inp->val out=ByteArrayOutputStream();val b=ByteArray(8192);while(true){val n=inp.read(b);if(n<0)break;require(out.size()+n<=12_000_000);out.write(b,0,n)};out.toByteArray()}?:error("Fișier indisponibil");IdentityDatabases.replace(a,k,bytes,hash)}
            a.runOnUiThread{if(active)status.text=r.fold({"Actualizat: $it înregistrări. Rescanează."},{"Import refuzat: "+it.message})}
        }
    }
}
