package ro.radioiot.control
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

data class InterfaceDescription(val label:String,val source:String,val default:Boolean,val gateway:String,val dns:String,val mtu:Int?,val lan:Boolean)
/** The phone's own address in the local network, and separately the VPN one. */
data class PhoneAddress(val ip:String?,val kind:String,val vpn:String?)
data class PhoneNetwork(val wifi:Boolean,val ethernet:Boolean,val mobile:Boolean,val vpn:Boolean,val active:Boolean,val addresses:List<java.net.InetAddress>)
object InterfaceIdentity {
    /** Android marks a VPN with the transport under it too, so a VPN over Wi-Fi also says "Wi-Fi" and must be told apart. */
    fun phone(l:List<PhoneNetwork>):PhoneAddress{
        fun ip(n:PhoneNetwork?)=n?.addresses?.let{a->a.firstOrNull{it is java.net.Inet4Address}?:a.firstOrNull{!it.isLinkLocalAddress}}?.hostAddress?.substringBefore('%')
        val own=l.filter{!it.vpn&&ip(it)!=null};val n=own.firstOrNull{it.wifi}?:own.firstOrNull{it.ethernet}?:own.firstOrNull{it.active}?:own.firstOrNull()
        return PhoneAddress(ip(n),when{n==null->"";n.wifi->"Wi-Fi";n.ethernet->"Ethernet";n.mobile->"date mobile";else->"rețea activă"},ip(l.firstOrNull{it.vpn&&ip(it)!=null}))
    }
    @Suppress("DEPRECATION")
    fun phone(cm:ConnectivityManager):PhoneAddress=phone(cm.allNetworks.mapNotNull{n->val c=cm.getNetworkCapabilities(n)?:return@mapNotNull null;val p=cm.getLinkProperties(n)?:return@mapNotNull null
        PhoneNetwork(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),c.hasTransport(NetworkCapabilities.TRANSPORT_VPN),n==cm.activeNetwork,p.linkAddresses.map{it.address})})
    fun nameHint(name:String):String=when{
        name=="lo"->"Loopback"
        name.startsWith("dummy")->"Virtuală sistem"
        name.startsWith("tun")||name.startsWith("wg")->"VPN probabil"
        name.startsWith("rmnet")||name.startsWith("ccmni")||name.startsWith("pdp")->"Date mobile probabile"
        name.startsWith("swlan")||name.startsWith("ap")||name.startsWith("softap")->"Wi-Fi secundar / hotspot posibil"
        name.startsWith("wlan")->"Wi-Fi probabil (rol neconfirmat)"
        name.startsWith("eth")||name.startsWith("usb")->"Ethernet / USB posibil"
        else->"Interfață necunoscută"
    }
    fun describe(cm:ConnectivityManager,name:String):InterfaceDescription{
        val pairs=cm.allNetworks.mapNotNull{n->cm.getLinkProperties(n)?.takeIf{it.interfaceName==name}?.let{Triple(n,it,cm.getNetworkCapabilities(n))}}
        val pair=pairs.firstOrNull{it.first==cm.activeNetwork}?:pairs.firstOrNull()
        if(pair==null)return InterfaceDescription(nameHint(name),"Euristică nume; neconfirmat",false,"—","—",null,false)
        val(n,lp,c)=pair
        val label=when{
            c?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true->"VPN"
            c?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true->"Wi-Fi client"
            c?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)==true->"Date mobile (RAT în Diagnostic telefon)"
            c?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)==true->"Ethernet"
            c?.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH)==true->"Bluetooth PAN"
            else->nameHint(name)
        }
        return InterfaceDescription(label,"Android NetworkCapabilities",n==cm.activeNetwork,lp.routes.firstOrNull{it.isDefaultRoute}?.gateway?.hostAddress?:"—",lp.dnsServers.joinToString{it.hostAddress?:"?"}.ifBlank{"—"},lp.mtu.takeIf{it>0},label=="Wi-Fi client"||label=="Ethernet"||label=="Bluetooth PAN")
    }
}
