package ro.radioiot.control
import java.net.ServerSocket
fun main(){
    check(LanDiscovery.ipValue("192.168.1.1")==3232235777L)
    check(LanDiscovery.ipValue("1.2.3.256")==null)
    check(LanDiscovery.ipString(3232235777L)=="192.168.1.1")
    val targets=LanDiscovery.targets("192.168.43.1/24")
    check(targets.size==254&&targets.first()=="192.168.43.1"&&targets.last()=="192.168.43.254")
    check(LanDiscovery.targets("172.31.10.6/30")==listOf("172.31.10.5","172.31.10.6"))
    check(LanDiscovery.targets("10.0.0.1/24").size==254)
    check(LanDiscovery.targets("169.254.0.1/24").size==254)
    for(cidr in listOf("8.8.8.8/24","172.32.0.1/24","192.168.0.0/16","192.168.1.1/32"))check(runCatching{LanDiscovery.targets(cidr)}.isFailure)
    check(LanDiscovery.suggested(LocalAddress("ap0","192.168.189.43",24))=="192.168.189.0/24")
    ServerSocket(0).use{server->
        val r=LanDiscovery.probe("127.0.0.1",intArrayOf(server.localPort),500)
        check(r?.ports==listOf(server.localPort))
    }
    println("LAN tests passed")
}
