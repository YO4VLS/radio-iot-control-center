package ro.radioiot.control

import android.app.Activity
import android.app.Instrumentation
import android.net.nsd.NsdServiceInfo
import android.util.ArrayMap
import java.util.Collections
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** No radio, credentials or hardware are needed: every module must open offline. */
class SmokeInstrumentation : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }
    private fun find(view:View,predicate:(View)->Boolean):View? {
        if(predicate(view))return view
        if(view is ViewGroup)for(i in 0 until view.childCount) {
            find(view.getChildAt(i),predicate)?.let{return it}
        }
        return null
    }
    private fun testMdnsTxt() {
        // Mirrors the unmodifiable ArrayMap returned by NsdServiceInfo on Android.
        val entries = ArrayMap<String, ByteArray?>()
        repeat(15) { entries["a$it"] = ("v$it").toByteArray(Charsets.UTF_8) }
        val bounded = formatMdnsTxt(Collections.unmodifiableMap(entries))
        check(bounded.split(" • ").size == 12) { "Expected 12 bounded TXT items: $bounded" }
        check(bounded.split(" • ").all { it.matches(Regex("a[0-9]+=v[0-9]+")) })
        check(formatMdnsTxt(emptyMap()).isEmpty())
        check(formatMdnsTxt(linkedMapOf("flag" to null, "model" to "test".toByteArray())) == "flag • model=test")
        check(formatMdnsTxt(mapOf("long" to ByteArray(150) { 65 })).substringAfter('=').length == 100)
        // Exercise Android's actual NSD TXT map, not only the mock representation.
        val service = NsdServiceInfo()
        service.setAttribute("model", "Test")
        service.setAttribute("vendor", "RadioIoT")
        val actual = formatMdnsTxt(service.attributes)
        check(actual.contains("model=Test") && actual.contains("vendor=RadioIoT")) { "Actual NSD TXT map failed" }
    }
    private fun testDeviceIdentity(){
        val ip="192.168.1.1"
        val router=DeviceDiscovery.ssdp(ip,"HTTP/1.1 200 OK\r\nST: urn:schemas-upnp-org:device:InternetGatewayDevice:1\r\nSERVER: MERCUSYS/MERCUSYS UPnP/1.1 MiniUPnPd/1.8\r\n")!!
        fun profile(e:ServiceEvidence,vararg ports:Int)=DeviceDiscovery.profile(FoundHost(e.ip,"TCP",ports.toList()),listOf(e))
        val r=profile(router,80)
        check(r.kind=="Router / gateway"&&r.manufacturer=="MERCUSYS"&&r.confidence=="Ridicată"&&r.model.isBlank()){r.toString()}
        check(profile(ServiceEvidence(ip,"Gateway","Default route")).kind=="Router / gateway")
        val unknown=profile(ServiceEvidence(ip,"SSDP","upnp:rootdevice","TP-Link"),80,6668)
        check(unknown.kind.startsWith("Tip necunoscut"))
        check(profile(ServiceEvidence(ip,"TCP","Open port"),554).confidence=="Scăzută")
        val plug=IoTIdentity.parseTpLink(ip,20002,byteArrayOf(2)+ByteArray(15)+"""{"result":{"device_type":"SMART.TAPOPLUG","device_model":"P110","ip":"192.168.1.1"}}""".toByteArray())!!
        check(profile(plug).kind.startsWith("Priză")&&profile(plug).model=="P110"){profile(plug).toString()}
        val camera=ServiceEvidence(ip,"TP-Link","C220","SMART.TAPO.IPCAMERA",manufacturer="TP-Link (Tapo)",model="C220",deviceType="SMART.TAPO.IPCAMERA")
        check(profile(camera).kind.startsWith("Cameră"))
        check(profile(ServiceEvidence(ip,"mDNS","Tapo H500","_http._tcp.")).kind=="Hub smart home")
        val meter=IoTIdentity.parseShelly(ip,"""{"gen":3,"app":"EM","model":"S3EM-002CXCEU","id":"shellyemg3-1234"}""")!!
        check(profile(meter).kind=="Contor energie"){profile(meter).toString()}
        val shellyPlug=IoTIdentity.parseShelly(ip,"""{"type":"SHPLG-S","fw":"2023","mac":"112233445566"}""")!!
        check(profile(shellyPlug).kind=="Priză inteligentă"){profile(shellyPlug).toString()}
        check(IoTIdentity.parseShelly(ip,"""{"model":"Other","gen":3}""")==null)
        check(profile(ServiceEvidence(ip,"ONVIF","Camera","NetworkVideoTransmitter"),554).kind.contains("ONVIF"))
        check(profile(ServiceEvidence(ip,"mDNS","Laser","_ipp._tcp.")).kind.startsWith("Imprimantă"))
    }
    private fun testNewIdentity(){
        fun ble(raw:ByteArray=byteArrayOf(),name:String="",ids:Set<Int> = emptySet(),data:ByteArray?=null,companies:Set<Int> = emptySet())=
            BleIdentity.classify(name,raw,ids,companies,data)
        check(ble(byteArrayOf(3,0x19,0x81.toByte(),7)).kind=="Priză inteligentă")
        check(ble(byteArrayOf(3,0x19,0x43,5)).kind=="Senzor de temperatură")
        check(ble(byteArrayOf(3,0x19,0xc1.toByte(),3)).kind=="Tastatură")
        check(ble(byteArrayOf(3,0x19,0x41,9)).kind=="Căști Bluetooth")
        check(ble(byteArrayOf(30,0x19,1)).confidence=="Necunoscută")
        check(ble(ids=setOf(0x181a)).kind=="Senzor de mediu")
        check(ble(ids=setOf(0xfcd2),data=byteArrayOf(0x40,0x01,0x64,0x02,0xc4.toByte(),0x09,0x03,0xbf.toByte(),0x13)).kind.contains("temperatură / umiditate"))
        check(ble(ids=setOf(0xfcd2),data=byteArrayOf(0x41,0x02,0,0)).kind=="Dispozitiv IoT BTHome")
        check(ble(companies=setOf(0x004c)).confidence=="Necunoscută")
        check(ble(name="Shelly BLU DoorWindow").kind.contains("contact"))
        check(BleIdentity.shortUuid("0000181a-0000-1000-8000-00805f9b34fb")==0x181a)
        check(BleIdentity.shortUuid("0000181a-0000-1000-8000-00805f9b34fa")==null)
        val ip="192.168.1.3"
        fun profile(name:String,detail:String="",model:String="",source:String="mDNS")=DeviceDiscovery.profile(FoundHost(ip,"TCP",emptyList()),listOf(ServiceEvidence(ip,source,name,detail,model=model)))
        check(profile("Tapo T110").kind.contains("contact"))
        check(profile("Tapo T315").kind.contains("umiditate"))
        check(profile("Tapo T100").kind.contains("mișcare"))
        check(profile("Tapo P300").kind=="Multipriză inteligentă")
        check(profile("Shelly PlusHT",source="Shelly").kind.contains("umiditate"))
        check(profile("Accessory","_hap._tcp. • ci=7").kind=="Priză inteligentă")
        check(profile("Accessory","_hap._tcp. • ci=10").kind=="Senzor")
        check(profile("Matter device","_matterc._udp. • DT=266").kind=="Priză inteligentă")
        check(profile("Matter device","_matterc._udp. • DT=770").kind=="Senzor de temperatură")
        check(profile("eWeLink_123","_ewelink._tcp. • type=switch").kind.contains("Releu"))
        check(profile("Generic","_http._tcp. • ci=7").kind.startsWith("Tip necunoscut"))
        check((0 until 20).map{WifiPalette.color(it)}.distinct().size==20)
        check(HomeOrder.normalize(listOf("A","B","C"),listOf("C","Z","C","A"))==listOf("C","A","B"))
        check(HomeOrder.move(listOf("A","B","C"),"A","C")==listOf("B","C","A"))
        check(HomeOrder.move(listOf("A","B","C"),"C","A")==listOf("C","A","B"))
    }
    override fun onStart() {
        var activity:Activity?=null
        val report=Bundle()
        try {
            testMdnsTxt()
            testDeviceIdentity()
            testNewIdentity()
            val homePrefs=targetContext.getSharedPreferences("radio_iot",0)
            homePrefs.edit().putString("homeOrder", "[\"SDR\",\"APRS\"]").commit()
            val intent=Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val a=startActivitySync(intent);activity=a
            val modules=listOf("APRS","SDR","RF Analyzer","Consolă TCP","Rețea","Home Assistant","MQTT","AI / IoT",
                "Echipamente","USB diagnostic","USB Serial","Firmware","Diagnostice","Plan dezvoltare")
            fun viewRoot()=a.window.decorView
            fun assertHealthy(){
                check(find(viewRoot()){it is TextView && (it.text.toString()=="Modul indisponibil" || it.text.toString().startsWith("Radio & IoT • recuperare"))}==null){"Module or startup fallback rendered"}
            }
            fun click(tag:String) {
                runOnMainSync {
                    val v=find(viewRoot()){it.tag==tag}?:error("Missing navigation: $tag")
                    check(v.performClick()){"Unable to click $tag"}
                    assertHealthy()
                }
                waitForIdleSync()
            }
            runOnMainSync {
                assertHealthy()
                check(find(viewRoot()){it is TextView && it.text.toString()=="Panou de control"}!=null){"Launch dashboard missing"}
                val first=find(viewRoot()){it.tag?.toString()?.startsWith("module:")==true}
                check(first?.tag=="module:SDR"&&first?.isLongClickable==true){"Reordered dashboard did not load or long press is unavailable"}
            }
            // The dashboard exposes actual shortcuts, not decorative indicators.
            runOnMainSync{
                listOf("wifi","ip","lan","ble","ha1","ha2","aprs","sdr","tcp","meshcore","usb","inventory").forEach{id->
                    val tile=find(viewRoot()){it.tag=="status:$id"}
                    check(tile?.isClickable==true){"Missing clickable dashboard metric: $id"}
                }
            }
            click("status:ble")
            runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString().startsWith("Bluetooth LE • advertising")}!=null){"BLE shortcut did not select BLE"}}
            click("nav:Acasă")
            click("status:ha2")
            runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString()=="● Locația 2"}!=null){"HA shortcut selected wrong location"}}
            click("nav:Acasă")
            for(id in listOf("wifi","ip","lan","ha1","aprs","sdr","tcp","usb","inventory")){
                click("status:$id");click("nav:Acasă")
            }
            for(m in modules) {
                click("module:$m")
                click("nav:Acasă")
            }
            // Navigation through the compact category pages (wide layouts open modules directly).
            if(a.resources.configuration.screenWidthDp<760){
                click("nav:group:Radio");click("module:APRS");click("nav:Acasă")
                click("nav:group:Rețea");click("module:Rețea");click("nav:Acasă")
                click("nav:group:IoT");click("module:Home Assistant");click("nav:Acasă")
                click("nav:group:Instrumente");click("module:USB diagnostic");click("nav:Acasă")
            }
            homePrefs.edit().remove("homeOrder").commit()
            report.putString("stream","\nPASS: BLE and IoT device types, Wi-Fi palette and persistent home order\nPASS: mDNS TXT iteration (ArrayMap and actual NSD attributes)\nPASS: device identity classification and IoT discovery parsing\nPASS: dashboard status shortcuts\nPASS: dashboard and all 14 offline modules; width ${a.resources.configuration.screenWidthDp}dp\n")
            finish(Activity.RESULT_OK,report)
        } catch(t:Throwable) {
            report.putString("stream","\nFAIL: ${t.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED,report)
        } finally {
            activity?.let{a->runCatching{runOnMainSync{a.finish()}}}
        }
    }
}

