package ro.radioiot.control

object DeviceCardsV21Test {
    @JvmStatic fun main(args:Array<String>){
        val html="""<html><title>RoLink Spot - YO4VLS</title><h1>RoLink Spot</h1><nav>Status Control Config Info</nav>
            <table><tr><th>Hostname</th><td>orangepizero</td></tr><tr><th>Frecvență</th><td>432.500 MHz</td></tr>
            <tr><th>Mode</th><td>Simplex</td></tr><tr><th>Talkgroup</th><td>TG226</td></tr><tr><th>SvxLink</th><td>Running</td></tr>
            <tr><th>CPU Temperature</th><td>24,8 &deg;C</td></tr><tr><th>CPU Load</th><td>8%</td></tr>
            <tr><th>Platform</th><td>Orange Pi Zero</td></tr></table></html>"""
        val ip="192.168.68.58"
        val ev=DeviceCards.evidence(ip,80,"http://$ip/rolink/",html)!!
        check(ev.name=="RoLink Spot – YO4VLS")
        check(ev.hostName=="orangepizero")
        check(ev.metrics["Frecvență"]=="432.500 MHz")
        check(ev.metrics["Temperatură CPU"]=="24,8 °C")
        check(ev.metrics["Încărcare sistem"]=="8%")
        check(ev.metrics["Talkgroup"]=="TG226")
        val host=FoundHost(ip,"TCP activ",listOf(22,80))
        val profile=DeviceDiscovery.profile(host,listOf(ev))
        check(profile.kind.contains("RoLink")&&profile.confidence=="Ridicată")
        check(DeviceCards.title(profile,listOf(ev),"",ip)=="RoLink Spot – YO4VLS")
        check(DeviceCards.webUrls(host,listOf(ev)).first()=="http://$ip/rolink/")
        check(DeviceCards.radio("<title>Blog</title><p>RoLink Spot and SvxLink</p>")==null)
        val missing=DeviceCards.radio("<title>RoLink Spot</title><p>SvxLink</p>")!!
        check(missing.fields.isEmpty())
        check(DeviceCards.safeRedirect("http://$ip/","/rolink/",ip)=="http://$ip/rolink/")
        check(DeviceCards.safeRedirect("http://$ip/","http://192.168.68.99/rolink/",ip)==null)
        check(DeviceCards.safeRedirect("http://$ip/","/reboot",ip)==null)
        check(DeviceCards.safeEndpoint("http://user:pass@$ip/")==null)
        check(DeviceCards.safeEndpoint("http://$ip/?token=x")==null)
        check(DeviceCards.safeEndpoint("https://8.8.8.8/")==null)
        check(DeviceCards.safeEndpoint("https://100.64.10.2/")!=null)
        check(DeviceCards.safeEndpoint("https://node.example.ts.net/")!=null)
        check(DeviceCards.origin("https://node.local/rolink/")=="https://node.local:443")
        val s=IoTIdentity.shellyMetrics("""{"switch:0":{"apower":42.6,"voltage":230,"current":0.19,"output":true,"aenergy":{"total":123},"temperature":{"tC":30.2}}}""",2)
        check(s["Putere"]=="42.60 W"&&s["Releu"]=="Pornit"&&s["Energie totală"]=="123.00 Wh")
        check(IoTIdentity.shellyMetrics("""{"switch:0":{"apower":null}}""",2).isEmpty())
        println("PASS RoLink Spot identity, telemetry, safe URLs, false positive rejection, Shelly read-only status")
    }
}
