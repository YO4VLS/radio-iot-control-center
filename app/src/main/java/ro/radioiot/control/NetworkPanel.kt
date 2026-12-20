package ro.radioiot.control
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.net.ConnectivityManager
import android.widget.*
import android.graphics.Color
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService

class NetworkPanel(private val activity:Activity,private val root:LinearLayout){
    private val ui=PanelUi(activity)
    private var pool:ExecutorService?=null
    private var generation=0
    private var status:TextView?=null
    private var output:LinearLayout?=null
    private var found=0
    private val ports=intArrayOf(22,80,443,445,554,1234,1883,8000,8080,8123)
    fun close(){generation++;pool?.shutdownNow();pool=null}
    fun render(){
        ui.put(root,ui.text("Network Scanner",26f,true))
        ui.put(root,ui.button("Actualizează interfețele"){close();root.removeAllViews();render()})
        val addresses=runCatching{LanDiscovery.addresses()}.getOrDefault(emptyList())
        val local=ui.card(root,"Adresele telefonului")
        val cm=activity.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val props=cm.getLinkProperties(cm.activeNetwork)
        val gateway=props?.routes?.firstOrNull{it.isDefaultRoute&&it.gateway is java.net.Inet4Address}?.gateway?.hostAddress
        if(gateway!=null)ui.put(local,ui.text("Gateway activ: $gateway"))
        props?.dnsServers?.takeIf{it.isNotEmpty()}?.let{ui.put(local,ui.text("DNS: "+it.joinToString{d->d.hostAddress?:"?"},13f))}
        val subnet=EditText(activity).apply{hint="192.168.1.0/24";setSingleLine(true);inputType=android.text.InputType.TYPE_CLASS_TEXT}
        addresses.forEach{a->
            val desc=ui.text("${a.name} • ${a.address}/${a.prefix}",14f);desc.setTextIsSelectable(true);ui.put(local,desc,3)
            LanDiscovery.suggested(a)?.let{cidr->ui.put(local,ui.button("Selectează $cidr"){subnet.setText(cidr)},3)}
        }
        if(addresses.isEmpty())ui.put(local,ui.text("Nicio interfață vizibilă. Pornește Wi-Fi sau hotspotul."))
        val preferred=addresses.firstOrNull{it.name==props?.interfaceName&&LanDiscovery.suggested(it)!=null}?:addresses.firstOrNull{LanDiscovery.suggested(it)!=null}
        preferred?.let{subnet.setText(LanDiscovery.suggested(it))}
        val scan=ui.card(root,"Descoperă dispozitive")
        ui.put(scan,ui.text("Pentru hotspot selectează interfața locală (ap / wlan / swlan, dacă este vizibilă). Dacă nu apare, verifică IP-ul gateway de pe un client conectat și introdu subrețeaua. Doar rețele proprii sau autorizate.",13f))
        ui.put(scan,subnet)
        val services=CheckBox(activity).apply{text="Verifică porturi uzuale (10), fără autentificare";isChecked=true};ui.put(scan,services)
        status=ui.text("Pregătit",14f);ui.put(scan,status!!)
        ui.put(scan,ui.button("Scanează"){val cidr=subnet.text.toString();val targets=try{LanDiscovery.targets(cidr)}catch(e:Exception){status?.text=e.message;return@button}
            AlertDialog.Builder(activity).setTitle("Scanezi $cidr?").setMessage("Până la ${targets.size} adrese private. Verifică dacă rețeaua îți aparține sau ai permisiune.").setNegativeButton("Renunță",null).setPositiveButton("Pornește"){_,_->start(targets,if(services.isChecked)ports else intArrayOf())}.show()
        })
        ui.put(scan,ui.button("Oprește"){close();status?.text="Oprit • $found dispozitive găsite"})
        output=ui.card(root,"Rezultate")
        ui.put(root,ui.text("Un dispozitiv fără răspuns poate fi conectat, dar izolat sau blocat de firewall. Android poate ascunde interfața hotspot și lista clienților DHCP.",13f))
    }
    private fun start(targets:List<String>,ports:IntArray){
        close();val gen=generation;found=0;output?.removeAllViews();status?.text="Scanare 0/${targets.size}"
        val own=runCatching{LanDiscovery.addresses().map{it.address}.toSet()}.getOrDefault(emptySet())
        var completed=0;val exe=Executors.newFixedThreadPool(16);pool=exe
        for(target in targets)exe.execute{
            val result=if(target in own)FoundHost(target,"Telefonul meu",emptyList()) else LanDiscovery.probe(target,ports)
            activity.runOnUiThread{
                if(gen!=generation)return@runOnUiThread
                val done=++completed
                if(result!=null){found++
                    val c=ui.card(output?:return@runOnUiThread,result.address);ui.put(c,ui.text(result.reachability,13f))
                    if(result.ports.isNotEmpty())ui.put(c,ui.text("TCP deschise: "+result.ports.joinToString(", "),13f))
                }
                status?.text="${if(done==targets.size)"Gata" else "Scanare"} $done/${targets.size} • $found găsite"
            }
        }
        exe.shutdown()
    }
}
