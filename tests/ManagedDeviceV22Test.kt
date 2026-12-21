package ro.radioiot.control

object ManagedDeviceV22Test {
    @JvmStatic fun main(args:Array<String>){
        val ip="192.168.68.58"
        val mac="02:11:22:33:44:55"
        val scope=ManagedDeviceRegistry.networkKey("","192.168.68.99/24")
        check(scope=="|192.168.68.0/24")
        val url="http://$ip/rolink/"
        val legacy="""[{"id":"old","name":"Nod RoLink","kind":"Calculator / server Linux (probabil)","url":"$url","site":""}]"""
        val items=ManagedDeviceRegistry.decode(legacy)
        val old=ManagedDeviceRegistry.find(items,ip,scope,"",mac)!!
        check(old.name=="Nod RoLink"&&old.url==url&&old.favorite&&old.boundIp==ip&&old.network==scope)
        check(ManagedDeviceRegistry.suggestedKind(old.name,old.kind,old.url)=="Nod RoLink / SvxLink")
        val edited=old.copy(name="RoLink Spot – YO4VLS",kind="Nod radio SvxLink",url="http://$ip/rolink/index.php",site="Acasă",favorite=false)
        val saved=ManagedDeviceRegistry.decode(ManagedDeviceRegistry.encode(ManagedDeviceRegistry.upsert(items,edited)))
        check(saved.size==1)
        val resolved=ManagedDeviceRegistry.find(saved,ip,scope,"",mac)!!
        check(resolved==edited)
        check(ManagedDeviceRegistry.find(saved,ip,scope,"","")==edited)
        check(ManagedDeviceRegistry.find(saved,ip,scope,"","00:11:22:33:44:55")==null)
        check(ManagedDeviceRegistry.find(saved,ip,ManagedDeviceRegistry.networkKey("Locația 2","192.168.68.0/24"),"Locația 2",mac)==null)
        check(ManagedDeviceRegistry.find(saved,"192.168.68.59",scope,"","")==null)
        check(ManagedDeviceRegistry.find(saved,ip,scope,"",mac)?.favorite==false)
        val updated=edited.copy(favorite=true,name="Nodul meu",observedName="RoLink Spot – YO4VLS",observedProduct="RoLink Spot",observedFields=mapOf("Mod" to "Simplex"),observedAt=1234)
        val after=ManagedDeviceRegistry.decode(ManagedDeviceRegistry.encode(ManagedDeviceRegistry.upsert(saved,updated)))
        check(after.size==1&&after.first()==updated)
        val obs=DeviceCards.radioRendered("RoLink Spot RS1","Status Control Config Info\nCallsign YO4VLS\nSvxLink Running\nFrequency 432.500 MHz\nCPU Temp 24.8°C",url)!!
        check(obs.product=="RoLink Spot"&&obs.title=="RoLink Spot – YO4VLS")
        check(obs.fields["Frecvență"]=="432.500 MHz"&&obs.fields["Temperatură CPU"]=="24.8°C")
        check(DeviceCards.radio("<title>RoLink Spot RS1</title>",url)?.product=="RoLink Spot")
        check(DeviceCards.radio("<title>Apache2 Debian Default Page</title>",url)==null)
        check(DeviceCards.radio("<title>Linux</title><script>RoLink Spot SvxLink Control Status Config Info</script>",url)==null)
        check(DeviceCards.radioAuthEvidence(ip,80,url,"Basic realm=\"RoLink Spot RS1\"")?.deviceType=="RoLink Auth")
        check(DeviceCards.radioAuthEvidence(ip,80,url,"Basic realm=\"Restricted\"")==null)
        check(DeviceCards.safeEndpoint("http://$ip/rolink/")==url)
        println("PASS v0.22: migration, persistent name/type/URL, favorite independent, site/MAC conflict, roundtrip, rendered RS1 signatures, auth realm, false positives")
    }
}
