package ro.radioiot.control

import java.net.ServerSocket
import kotlin.concurrent.thread

/** Public dashboard snippets based on Pi-Star_DV_Dash structure, synthetic only. */
fun main(){
    val ip="192.168.1.248"
    val url="http://$ip:80/"
    val html="""<html><head><meta name="Description" content="Pi-Star Dashboard" />
      <title>YO0TEST - Digital Voice Dashboard</title></head>
      <body><div>Hostname: pi-star</div><div>Pi-Star:4.1.4 / Dashboard: 20210312</div>
      <h1>Pi-Star Digital Voice Dashboard for YO0TEST</h1>
      <table><tr><td>DMR ID</td><td>1234567</td></tr><tr><td>DMR CC</td><td>1</td></tr></table></body></html>"""
    val e=DeviceDiscovery.piStarEvidence(ip,80,url,html)!!
    check(e.model=="Pi-Star 4.1.4")
    check(e.detail.contains("Hostname pi-star"))
    check(e.deviceType=="Pi-Star DMR" && e.detail.contains("DMR ID 1234567") && e.detail.contains("Color Code 1"))
    val host=FoundHost(ip,"TCP",listOf(22,80,445))
    val mdns=ServiceEvidence(ip,"mDNS","PI-STAR","._smb._tcp",445)
    val mdnsProfile=DeviceDiscovery.profile(host,listOf(mdns))
    check(mdnsProfile.kind=="Nod radio digital / Pi-Star (probabil)")
    check(mdnsProfile.confidence=="Medie"&&mdnsProfile.model=="Pi-Star (identitate mDNS)"&&mdnsProfile.manufacturer.isBlank())
    check(!DeviceDiscovery.profile(host,listOf(mdns.copy(name="PI-STAR-BACKUP"))).kind.contains("Pi-Star"))
    check(!DeviceDiscovery.profile(host,listOf(mdns.copy(name="Generic NAS"))).kind.contains("Pi-Star"))
    val p=DeviceDiscovery.profile(host,listOf(mdns,e))
    check(p.kind=="Nod radio digital DMR / Pi-Star" && p.confidence=="Ridicată" && p.model=="Pi-Star 4.1.4")
    val noDmr=DeviceDiscovery.piStarEvidence(ip,80,url,html.substringBefore("<table>"))!!
    check(noDmr.deviceType=="Pi-Star")
    val generic="""<title>Digital Voice Dashboard</title><p>Documentation mentions Pi-Star and DMR.</p>"""
    check(DeviceDiscovery.piStarEvidence(ip,80,url,generic)==null)
    check(DeviceDiscovery.piStarEvidence(ip,80,url,"<h1>Pi-Star guide</h1>")==null)
    check(DeviceDiscovery.piStarEvidence(ip,80,url,"<p>Pi-Star:4.1.4 / Dashboard: 20210312</p>")==null)
    check(DeviceDiscovery.piStarEvidence(ip,80,url,"<h1>Pi-Star guide</h1><p>Pi-Star:4.1.4</p>")==null)
    ServerSocket(0).use { server->
        val worker=thread {
            server.accept().use { socket->
                val reader=socket.getInputStream().bufferedReader()
                while(reader.readLine()?.isNotEmpty()==true){}
                val b=html.toByteArray()
                val out=socket.getOutputStream()
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
                out.write(b)
            }
        }
        check(DeviceDiscovery.httpInfo("127.0.0.1",server.localPort)?.deviceType=="Pi-Star DMR")
        worker.join()
    }
    println("PASS Pi-Star dashboard, DMR fields, generic false positives")
}
