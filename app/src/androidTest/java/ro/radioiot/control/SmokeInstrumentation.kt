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
    /** A failed check on the UI thread must reach the report instead of killing the process without a reason. */
    override fun runOnMainSync(runner:Runnable) {
        var failure:Throwable?=null
        super.runOnMainSync{try{runner.run()}catch(t:Throwable){failure=t}}
        failure?.let{throw it}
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
    private fun testAprsMapAndTracker(a:Activity){
        val config=TrackerConfig("N0CALL","127.0.0.1",14580,"-1","r/44.45/28.55/100",5,"/>","Test",false)
        config.validate()
        check(runCatching{config.copy(publish=true).validate()}.isFailure){"RX-only tracker must not publish"}
        check(AprsIsLink.loginVerified("# logresp N0CALL verified, server test","N0CALL"))
        check(!AprsIsLink.loginVerified("# logresp N0CALL unverified, server test","N0CALL"))
        check(!AprsIsLink.loginVerified("# logresp N1CALL verified, server test","N0CALL"))
        check(kotlin.math.abs(AprsMercator.lat(AprsMercator.y(44.45))-44.45)<1e-8)
        check(kotlin.math.abs(AprsMercator.lon(AprsMercator.x(28.55))-28.55)<1e-8)
        check(kotlin.math.abs(AprsMercator.diff(.99,.01)+.02)<1e-8)
        runOnMainSync{
            val map=AprsMapView(a,online=false)
            val p=AprsMapPoint("own","Test",AprsPosition(44.45,28.55,'/','>'),"GPS",1,true)
            map.layout(0,0,800,500);map.setPoints(listOf(p));check(map.centerOwn());map.fit();map.zoomBy(1)
            val bitmap=android.graphics.Bitmap.createBitmap(800,500,android.graphics.Bitmap.Config.ARGB_8888)
            map.draw(android.graphics.Canvas(bitmap));map.close();bitmap.recycle()
        }
        // Real Android foreground-service lifecycle using a local mock APRS-IS feed.
        // No real server, passcode, GPS publication, or map tile request is used.
        val pkg=targetContext.packageName
        uiAutomation.grantRuntimePermission(pkg,android.Manifest.permission.ACCESS_COARSE_LOCATION)
        uiAutomation.grantRuntimePermission(pkg,android.Manifest.permission.ACCESS_FINE_LOCATION)
        if(android.os.Build.VERSION.SDK_INT>=33)uiAutomation.grantRuntimePermission(pkg,android.Manifest.permission.POST_NOTIFICATIONS)
        val server=java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))
        server.soTimeout=15000
        val accepted=java.util.concurrent.atomic.AtomicBoolean(false)
        val unexpected=java.util.concurrent.atomic.AtomicBoolean(false)
        val thread=Thread{
            runCatching{server.accept().use{sock->
                sock.soTimeout=5000
                val out=sock.getOutputStream().bufferedWriter()
                val input=sock.getInputStream().bufferedReader()
                out.write("# mock APRS-IS\r\n");out.flush()
                accepted.set(input.readLine()?.startsWith("user N0CALL pass -1 ")==true)
                out.write("# logresp N0CALL unverified, server test\r\nN1CALL>APRS:!4427.00N/02833.00E>Local test\r\n");out.flush()
                val extra=runCatching{input.readLine()}.getOrNull()
                if(extra!=null&&!extra.startsWith("#"))unexpected.set(true)
            }}
        }.apply{isDaemon=true;start()}
        try{
            runOnMainSync{
                AprsTrackerState.start(a,config.copy(port=server.localPort))
            }
            var ready=false
            for(i in 0..59){
                Thread.sleep(250)
                runOnMainSync{ready=AprsTrackerState.active&&AprsTrackerState.status=="APRS-IS RX-only"&&AprsTrackerState.eventsAfter(0).any{it.packet.source=="N1CALL"}}
                if(ready)break
            }
            check(ready&&accepted.get()){"Tracker did not receive local mock packet: "+AprsTrackerState.status}
            runOnMainSync{
                val home=find(a.window.decorView){it.tag=="nav:Acasă"};home?.performClick()
                check(AprsTrackerState.active&&!AprsTrackerState.verified){"Tracker not active / RX-only"}
                AprsTrackerState.stop(a)
            }
            thread.join(6000)
            check(!unexpected.get()){"RX-only tracker transmitted an unexpected packet"}
            var stopped=false
            for(i in 0..19){Thread.sleep(100);runOnMainSync{stopped=!AprsTrackerState.active};if(stopped)break}
            check(stopped){"Tracker did not stop"}
        }finally{
            runOnMainSync{AprsTrackerState.stop(a);AprsTrackerState.clearHistory()};server.close()
        }
    }
    /** Radio tracker against a local KISS server that stands in for the TNC: no radio, no real position. */
    private fun testRadioTracker(a:Activity){
        val server=java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"));server.soTimeout=20000
        val frames=java.util.concurrent.LinkedBlockingQueue<AprsPacket>();val links=java.util.concurrent.atomic.AtomicInteger();val current=java.util.concurrent.atomic.AtomicReference<java.net.Socket>();val ended=java.util.concurrent.atomic.AtomicBoolean(false)
        fun frame(p:AprsPacket)=KissDecoder.encode(AprsProtocol.encode(p))
        val thread=Thread{runCatching{while(true){val sock=server.accept();current.set(sock);links.incrementAndGet()
            runCatching{sock.getOutputStream().write(frame(AprsPacket("N1CALL","APRS",listOf("WIDE1-1"),"!4427.00N/02833.00E>Local")));sock.getOutputStream().flush()
                val d=KissDecoder{_,f->AprsProtocol.decode(f)?.let{p->frames.add(p);sock.getOutputStream().write(frame(p.copy(path=listOf("N1DIG*","WIDE1*","WIDE2-1"))))}}
                val b=ByteArray(512);while(true){val n=sock.getInputStream().read(b);if(n<0)break;d.feed(b.copyOf(n))}};ended.set(true)}}}.apply{isDaemon=true;start()}
        val rf=TrackerRf(Tnc(TncKind.TCP,"127.0.0.1",server.localPort,"TNC test"),listOf("WIDE1-1","WIDE2-1"))
        val config=TrackerConfig("N0CALL","",0,"","",5,"/>","Test",false,false,rf)
        fun fix()=runOnMainSync{AprsTrackerState.fix=android.location.Location("test").apply{latitude=45.0;longitude=25.0;accuracy=10f;time=System.currentTimeMillis();elapsedRealtimeNanos=android.os.SystemClock.elapsedRealtimeNanos()}}
        fun until(what:String,seconds:Int,ok:()->Boolean){for(i in 0 until seconds*5){Thread.sleep(200);var r=false;runOnMainSync{r=ok()};if(r)return};error("Radio tracker: $what; ${AprsTrackerState.status}")}
        try{
            // Receive only: nothing may leave, not even a message from another screen.
            runOnMainSync{AprsTrackerState.start(a,config)};until("no reception",15){AprsTrackerState.verified&&AprsTrackerState.eventsAfter(0).any{it.rf&&it.packet.source=="N1CALL"}}
            fix();Thread.sleep(3500);runOnMainSync{check(!AprsTrackerState.send(AprsPacket("N0CALL","APZRIO",rf.path,">x"))){"Receive-only tracker accepted a packet"}}
            check(frames.isEmpty()){"Receive-only tracker transmitted"}
            runOnMainSync{AprsTrackerState.stop(a)};until("no stop",5){!AprsTrackerState.active}
            // Allowed session: one beacon, proof from the digipeater, no extra beacon after a lost link.
            ended.set(false);val before=links.get();runOnMainSync{AprsTrackerState.start(a,config.copy(publish=true))};until("no link",15){AprsTrackerState.verified};fix()
            val p=frames.poll(8,java.util.concurrent.TimeUnit.SECONDS);check(p!=null&&p.source=="N0CALL"&&p.path==rf.path&&AprsProtocol.position(p)!=null){"Beacon frame: $p"}
            until("digipeater not reported",5){AprsTrackerState.heardVia=="N1DIG"}
            current.get().close();until("no reconnection",25){links.get()>=before+2&&AprsTrackerState.verified};fix();Thread.sleep(4000);check(frames.isEmpty()){"Beacon caused by reconnection"}
            ended.set(false);runOnMainSync{AprsTrackerState.stop(a)};until("connection left open",6){ended.get()&&!AprsTrackerState.active};check(frames.isEmpty()){"Beacon after stop"}
            // v0.72.1: one session moves from the internet to the radio and back, without stopping and without extra positions.
            val lines=java.util.concurrent.LinkedBlockingQueue<String>();val logins=java.util.concurrent.atomic.AtomicInteger();val isServer=java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"));isServer.soTimeout=60000
            Thread{runCatching{while(true){val sock=isServer.accept();runCatching{val i=sock.getInputStream().bufferedReader();sock.getOutputStream().write("# mock\r\n".toByteArray());i.readLine();logins.incrementAndGet();sock.getOutputStream().write("# logresp N0CALL verified, server test\r\n".toByteArray());while(true)lines.add(i.readLine()?:break)}}}}.apply{isDaemon=true;start()}
            try{
                val net=config.copy(host="127.0.0.1",port=isServer.localPort,pass="1",publish=true,rf=null,net=true)
                runOnMainSync{AprsTrackerState.start(a,net)};until("no internet",15){AprsTrackerState.verified(false)};fix()
                check(lines.poll(8,java.util.concurrent.TimeUnit.SECONDS)?.contains("TCPIP*")==true){"No internet beacon"};runOnMainSync{check(AprsTrackerState.route==AprsRoute.NET&&AprsTrackerState.sentAt(false)>0&&!AprsTrackerState.txAllowed(config))}
                ended.set(false);runOnMainSync{AprsTrackerState.move(config.copy(publish=true));check(AprsTrackerState.active&&AprsTrackerState.route==AprsRoute.RADIO)};until("no radio after move",15){AprsTrackerState.verified(true)};fix()
                val q=frames.poll(8,java.util.concurrent.TimeUnit.SECONDS);check(q!=null&&q.path==rf.path){"No radio beacon after move"};check(lines.isEmpty()){"Internet still used"}
                runOnMainSync{AprsTrackerState.move(net);check(AprsTrackerState.active&&AprsTrackerState.txAllowed(config))};until("no internet after return",15){AprsTrackerState.verified(false)&&logins.get()==2};until("radio left open",6){ended.get()}
                fix();Thread.sleep(3500);check(lines.isEmpty()&&frames.isEmpty()){"Extra position after return"}
                runOnMainSync{AprsTrackerState.stop(a)};until("no stop after move",5){!AprsTrackerState.active}
            }finally{isServer.close()}
            // v0.76: the server shows the own radio packet with its digipeater and gateway; the application reads it on a second, receive-only connection.
            val asked=java.util.concurrent.LinkedBlockingQueue<String>();val proofServer=java.net.ServerSocket(0,2,java.net.InetAddress.getByName("127.0.0.1"))
            Thread{runCatching{while(true){val sock=proofServer.accept();Thread{runCatching{val i=sock.getInputStream().bufferedReader();val o=sock.getOutputStream();o.write("# mock\r\n".toByteArray());asked.add(i.readLine());o.write("# logresp N0CALL unverified, server test\r\n".toByteArray())
                while(true){val f=frames.poll(20,java.util.concurrent.TimeUnit.SECONDS)?:break;Thread.sleep(1000);o.write((f.copy(path=listOf("N1DIG*","WIDE2-1","qAR","N1GATE")).line()+"\r\n").toByteArray());check(i.readLine()=="#filter b/N0CALL/N1DIG");val q=AprsProtocol.position(f)!!;/* The emulator may have its own GPS position. */o.write("N1DIG>APRS,TCPIP*,qAC,T2TEST:${AprsProtocol.beacon(q.lat+.2,q.lon,'/','#')}\r\n".toByteArray())}}}.apply{isDaemon=true;start()}}}}.apply{isDaemon=true;start()}
            try{
                frames.clear();runOnMainSync{AprsReach.clear();AprsTrackerState.start(a,config.copy(host="127.0.0.1",port=proofServer.localPort,publish=true,watch=true))};until("no proof connection",15){AprsTrackerState.verified(true)&&AprsCheck.ready};fix()
                until("radio packet not confirmed",15){AprsCheck.proof.last(true)?.arrival?.let{it.radio&&it.gate=="N1GATE"&&it.digis==listOf("N1DIG")}==true}
                var reach="";runCatching{until("receiver not located",15){reach="${AprsReach.log.best()} ${AprsReach.log.shots}";AprsReach.log.best()?.let{it.call=="N1DIG"&&it.km in 22.0..22.5}==true}}.onFailure{error("Receiver not located: $reach")}
                check(asked.poll()?.let{"pass -1" in it&&"filter b/N0CALL" in it}==true){"Proof connection login"}
                runOnMainSync{AprsTrackerState.stop(a)};until("proof connection left open",6){!AprsTrackerState.active&&!AprsCheck.ready}
            }finally{proofServer.close()}
            // What the tracker heard is on disk after it stopped, and can be read back.
            val saved=java.io.File(a.filesDir,"aprs/history.json");until("history not saved",8){saved.exists()&&runCatching{AprsBook().apply{read(saved.readText())}.stations.containsKey("N1CALL")}.getOrDefault(false)}
            runOnMainSync{AprsStore.clear()};until("history not erased",5){!saved.exists()}
        }finally{runOnMainSync{AprsTrackerState.stop(a);AprsTrackerState.clearHistory()};server.close()}
    }
    /** Local RTL0 source; verify RX ownership is independent of navigation and Activity stop. */
    private fun testSdrBackground(a:Activity){
        val moved=java.util.concurrent.atomic.AtomicLong();val clients=java.util.concurrent.atomic.AtomicInteger()
        val server=java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"))
        val mock=Thread({
            // Moving the band must reach the open connection as a command, not as a second client.
            while(!server.isClosed)runCatching{server.accept().use{sock->
                clients.incrementAndGet()
                Thread{runCatching{val input=java.io.DataInputStream(sock.getInputStream());while(true){val c=input.readByte().toInt();val v=input.readInt().toLong() and 0xffffffffL;if(c==1)moved.set(v)}}}.apply{isDaemon=true;start()}
                val out=sock.getOutputStream();out.write(byteArrayOf(82,84,76,48)+ByteArray(8));out.flush()
                val block=ByteArray(16384){i->(128+if(i%2==0)60 else 0).toByte()}
                while(!sock.isClosed){out.write(block);out.flush();Thread.sleep(33)}
            }}
        },"mock-rtl0").apply{isDaemon=true;start()}
        try{
            runOnMainSync{
                find(a.window.decorView){it.tag=="nav:Acasă"}?.performClick()
                find(a.window.decorView){it.tag=="module:SDR"}?.performClick()
                check((find(a.window.decorView){it.tag=="sdr:play"} as? TextView)?.text?.contains("Pornește")==true){"Start button near spectrum absent"}
                SdrPlayback.start(a,SdrConfig("tcp",null,"127.0.0.1",server.localPort,98500000,98500000,250000,RxMode.NFM,null,0,null,0,0,true,true,true,true,false,.35f,-100f))
            }
            fun until(condition:()->Boolean){repeat(60){if(condition())return;Thread.sleep(100)};error("SDR condition timed out: "+SdrPlayback.snapshot.status)}
            until{SdrPlayback.snapshot.active&&SdrPlayback.snapshot.frame!=null}
            val first=SdrPlayback.snapshot.id
            // Every decoder runs on its own thread and the flow from the receiver is measured.
            check("Flux de la receptor" in SdrPlayback.snapshot.status){"Receiver flow missing: "+SdrPlayback.snapshot.status}
            check(Thread.getAllStackTraces().keys.map{it.name}.containsAll(listOf("RadioIoT-decode-IQ","RadioIoT-decode-PCM"))){"Decoder threads missing"}
            runOnMainSync{repeat(2){find(a.window.decorView){it.tag=="sdr:band:+10"}!!.performClick()}}
            until{SdrPlayback.snapshot.let{it.active&&it.frame!=null&&it.config?.center==118500000L&&it.frameCenter==118500000L}}
            check(SdrPlayback.snapshot.id==first&&clients.get()==1&&moved.get()==118500000L){"Reception was interrupted by the move: clients ${clients.get()}, command ${moved.get()}"}
            // Another mode and a decoder also reach the running receiver.
            runOnMainSync{find(a.window.decorView){it.tag=="sdr:mode:AM"}!!.performClick()};until{SdrPlayback.snapshot.config?.mode==RxMode.AM&&SdrPlayback.snapshot.level!=null}
            check(SdrPlayback.snapshot.id==first&&(find(a.window.decorView){it.tag=="sdr:play"} as TextView).text.contains("Oprește")){"Mode change restarted the receiver"}
            check(SdrTuning.inBand(SdrPlayback.tuned,118500000L,250000)){"Tuned outside the moved band: ${SdrPlayback.tuned}"}
            // v0.76: a filter reaches the running receiver, stereo is asked for in WFM, and a slow receiver refuses the station search.
            runOnMainSync{find(a.window.decorView){it.tag=="sdr:filter:2"}!!.performClick();check(SdrPlayback.filters[RxMode.AM]== -3_500..3_500){"Filter not chosen: ${SdrPlayback.filters}"};check((find(a.window.decorView){it.tag=="sdr:filter"} as TextView).text.contains("7 kHz")){"Filter width not shown"}
                find(a.window.decorView){it.tag=="sdr:filter:0"}!!.performClick();check(SdrPlayback.filters.isEmpty()){"Usual filter not restored"}
                find(a.window.decorView){it.tag=="sdr:fm:find"}!!.performClick();check(FmSearch.status==null&&!SdrPlayback.searching){"Search started on a narrow band"}
                check(PanoSearch.refusal()!=null){"Panoramic scan accepted a narrow band"}
                // One tap saves the frequency; the wheel turns a digit.
                find(a.window.decorView){it.tag=="sdr:mem:quick"}!!.performClick();check(a.getSharedPreferences("radio_iot",0).getString("sdrMemories","").orEmpty().isNotBlank()){"Quick memory not saved"}}
            val id=SdrPlayback.snapshot.id
            runOnMainSync{if(SdrPlayback.snapshot.playing)SdrPlayback.toggle();find(a.window.decorView){it.tag=="nav:Acasă"}?.performClick()}
            check(SdrPlayback.snapshot.active&&SdrPlayback.snapshot.id==id){"Navigation stopped SDR"}
            // The player bar follows the receiver on another page: sound on and off, the reception goes on.
            fun bar(t:String)=find(a.window.decorView){it.tag==t}
            until{bar("player:bar")?.isShown==true};runOnMainSync{bar("player:sound")!!.performClick()};until{SdrPlayback.snapshot.playing}
            runOnMainSync{bar("player:sound")!!.performClick()};until{!SdrPlayback.snapshot.playing};check(SdrPlayback.snapshot.active&&SdrPlayback.snapshot.id==id){"Player bar stopped SDR"}
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                runOnMainSync { checkNotNull(find(a.window.decorView) { it.tag == "action:exit" }).performClick() }
                waitForIdleSync()
                runOnMainSync {
                    val choice = android.view.inspector.WindowInspector.getGlobalWindowViews()
                        .firstNotNullOfOrNull { w -> find(w) { it.tag == "exit:background" } }
                    checkNotNull(choice).performClick()
                }
                until { !a.hasWindowFocus() && !a.isFinishing }
            } else runOnMainSync { a.moveTaskToBack(true) }
            Thread.sleep(800)
            val old=SdrPlayback.snapshot.frame
            until{SdrPlayback.snapshot.active&&SdrPlayback.snapshot.id==id&&SdrPlayback.snapshot.frame!==old}
            runOnMainSync{bar("player:stop")!!.performClick()}
            until{!SdrPlayback.snapshot.active&&bar("player:bar")?.isShown!=true}
        }finally{runOnMainSync{SdrPlayback.stop(a)};server.close()}
    }
    override fun onStart() {
        var activity:Activity?=null
        val report=Bundle()
        try {
            testMdnsTxt()
            testDeviceIdentity()
            testNewIdentity()
            val trace=InstrumentTrace.parse("frequencies\n1000000\n2000000\n", "data 0\n0 0\n0.5 0\n",0)
            check(trace.values==listOf(1.0,3.0))
            check(runCatching{InstrumentTrace.parse("1000000\n2000000","0 0",0)}.isFailure)
            val auth=HaOAuth.pending(0,"https://example.invalid:8123","ro.radioiot.control")
            val redirect=android.net.Uri.parse(auth.redirect).buildUpon().appendQueryParameter("code","fake").appendQueryParameter("state",auth.state).build()
            check(HaOAuth.callback(auth,redirect)=="fake")
            check(runCatching{HaOAuth.callback(auth,redirect.buildUpon().appendQueryParameter("state","wrong").build())}.isFailure)
            check(HaOAuth.authorize(auth).getQueryParameter("code_challenge_method")=="S256")
            // Android compiles patterns with ICU: a received APRS message used to close the application here.
            check(AprsProtocol.readMessage(":N0CALL   :ack12}AB")?.ack=="12"&&AprsProtocol.readMessage(":N0CALL   :rej7")?.rejection==true)
            AprsProtocol.readMessage(":N0CALL   :Salut{34}")!!.let{check(it.id=="34"&&it.text=="Salut"){"APRS message: $it"}}
            check(HostNames.match("LGwebOSTV")?.maker=="LG"&&BleValues.byName("ATC_112233")!=null&&QuietDevices.parsePing("ttl=64 time=1.5 ms")?.ttl==64)
            // The sweep depends on how this Android version words connection failures.
            java.net.ServerSocket(0,5,java.net.InetAddress.getByName("127.0.0.1")).use{srv->val closed=java.net.ServerSocket(0).use{it.localPort}
                val open=LanSweep.run(listOf("127.0.0.1"),intArrayOf(srv.localPort),1500).alive["127.0.0.1"];val refused=LanSweep.run(listOf("127.0.0.1"),intArrayOf(closed),1500).alive["127.0.0.1"]
                check(open==LanSweep.Answer.OPEN&&refused==LanSweep.Answer.REFUSED){"Sweep on Android: open=$open refused=$refused"}}
            check(HackRfRx.le(0x12345678).contentEquals(byteArrayOf(0x78,0x56,0x34,0x12)))
            val homePrefs=targetContext.getSharedPreferences("radio_iot",0)
            homePrefs.edit().putString("homeOrder", "[\"SDR\",\"APRS\"]").putBoolean("satGpsAsked",true).putBoolean("placeAsked",true).putBoolean("satGps",false).putBoolean("satAuto",false).commit()
            val intent=Intent(targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val a=startActivitySync(intent);activity=a
            val modules=listOf("Unelte radioamator","APRS","SDR","RF Analyzer","Consolă TCP","Rețea","Home Assistant","MQTT","IoT utilitare","Meteo","Mesh","MeshCore Companion","Meshtastic","Receptoare / Decodoare","Baze de date",
                "Echipamente","USB Analyzer","USB Serial","Firmware","Diagnostice","Plan dezvoltare","SDR Online","RoLink Live","Stații la distanță","Instrumente RF","Radio Manager",
                "Emisie HackRF","Antenna & Propagation Lab","Simulare acoperire","Hartă radio","Sateliți și QO-100","HF și propagare","Propagare live","EmComm și VARA","FT8, WSPR și CW","NAVTEX și hărți meteo","Spectru panoramic","Radiosonde","Coduri QR","Diagnostic SDR")
            fun viewRoot()=a.window.decorView
            fun windows()=if(android.os.Build.VERSION.SDK_INT>=29)android.view.inspector.WindowInspector.getGlobalWindowViews() else listOf(viewRoot())
            fun assertHealthy(){
                check(find(viewRoot()){it is TextView && (it.text.toString()=="Modul indisponibil" || it.text.toString().startsWith("Radio & IoT • recuperare"))}==null){"Module or startup fallback rendered"}
            }
            // A check box without its own click listener answers false to performClick although it changes.
            fun tick(tag:String){runOnMainSync{val x=find(viewRoot()){it.tag==tag} as? android.widget.CheckBox?:error("Missing check box: $tag");val was=x.isChecked;x.performClick();check(x.isChecked!=was){"Check box did not change: $tag"};assertHealthy()};waitForIdleSync()}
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
                check((find(viewRoot()){it.tag=="home:clock"} as? TextView)?.text?.contains("UTC ")==true&&find(viewRoot()){it.tag=="module:Meteo"}?.isShown==true){"Launch dashboard missing"}
                val first=find(find(viewRoot()){it.tag=="home:grid"}!!){it.tag?.toString()?.startsWith("module:")==true}
                check(first?.tag=="module:SDR"&&first?.isLongClickable==true){"Reordered dashboard did not load or long press is unavailable"}
                // Module cards come before the session card and carry their live line.
                val order=ArrayList<String>();fun walk(v:View){v.tag?.toString()?.let{order.add(it)};if(v is ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i))};walk(viewRoot())
                check(order.indexOf("module:SDR") in 0 until order.indexOf("status:wifi")){"Session card precedes the module cards"}
                for(id in listOf("Meteo","RoLink Live","SDR","Rețea"))check("live:$id" in order){"Missing live line: $id"}
            }
            // The modules after the large cards wait in one card, which opens and closes.
            runOnMainSync{fun rest()=find(viewRoot()){it.tag=="module:Plan dezvoltare"}!!.isShown
                val fold=find(viewRoot()){it.tag=="fold:home-rest"}!!;if(rest())fold.performClick();check(!rest()&&find(viewRoot()){it.tag=="module:APRS"}!!.isShown){"Large cards"}
                fold.performClick();check(rest()){"Other modules did not open"};fold.performClick();check(!rest())}
            // The dashboard exposes actual shortcuts, not decorative indicators.
            runOnMainSync{
                listOf("wifi","ip","lan","ble","ha1","ha2","aprs","sdr","tcp","meshcore","usb","inventory").forEach{id->
                    val tile=find(viewRoot()){it.tag=="status:$id"}
                    check(tile?.isClickable==true){"Missing clickable dashboard metric: $id"}
                }
            }
            click("status:ble")
            runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString().startsWith("Dispozitive Bluetooth")}!=null){"BLE shortcut did not select BLE"}}
            // Without the location permission the mobile tab says what is needed.
            fun mobileTab():String{
                runOnMainSync{check((find(viewRoot()){it is android.widget.Button&&it.text.toString()=="4G / 5G"}?:error("Missing 4G / 5G tab")).performClick())}
                waitForIdleSync();var seen=""
                runOnMainSync{assertHealthy();val gauge=find(viewRoot()){it.tag=="cell:gauge"}
                    val note=find(viewRoot()){it is TextView&&(it.text.startsWith("Nicio celulă")||it.text.startsWith("Modemul nu raportează o celulă")||it.text.startsWith("Indisponibil")||"permite locația" in it.text)}
                    seen=(gauge?.contentDescription?:(note as? TextView)?.text)?.toString().orEmpty()}
                return seen
            }
            val allowed=a.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED
            mobileTab().let{check(if(allowed)it.isNotBlank()&&"permite locația" !in it else "permite locația" in it){"Mobile tab, location allowed=$allowed: $it"}}
            // The added scans open without a permission, a tag, a HackRF or a drone, and say what they need.
            for((page,text) in listOf(3 to "Remote ID",4 to "NFC",5 to "HackRF")){click("rf:tab:$page")
                runOnMainSync{assertHealthy();check(find(viewRoot()){it is TextView&&text in it.text}!=null){"RF page $page is empty"}
                    if(page==4)check((find(viewRoot()){it.tag=="nfc:status"} as TextView).text.isNotBlank()){"NFC state missing"}}}
            click("rf:tab:3");runOnMainSync{check((find(viewRoot()){it.tag=="drone:state"} as TextView).text.toString()=="Căutare oprită"){"Drone search state"};check(find(viewRoot()){it is TextView&&"nu poate găsi drone militare" in it.text}!=null){"Drone guide"}};click("rf:tab:5")
            click("band24:start");runOnMainSync{val t=(find(viewRoot()){it.tag=="band24:status"} as TextView).text.toString();check("HackRF" in t){"Missing HackRF message: $t"}}
            click("rf:tab:1")
            click("nav:Acasă")
            // The phone's own address is named on the card and on the network screen, and the two agree.
            var shown="";runOnMainSync{shown=(find(viewRoot()){it.tag=="live:Rețea"} as TextView).text.toString()}
            check(shown.startsWith("IP telefon: ")||shown=="Fără rețea"){"Network card: $shown"}
            click("status:ip")
            runOnMainSync{val own=(find(viewRoot()){it.tag=="net:phone"} as? TextView)?.text?.toString().orEmpty()
                check(own.startsWith("IP telefon: ")){"Phone address missing on the network screen"}
                if(shown.startsWith("IP telefon: "))check(shown.removePrefix("IP telefon: ").substringBefore('\n').substringBefore(' ')==own.removePrefix("IP telefon: ").substringBefore(' ')){"Card and screen differ: $shown / $own"}}
            // Network: the scan is on the first page and the phone's interfaces open on their own page.
            runOnMainSync{fun shown(tag:String)=find(viewRoot()){it.tag==tag}?.isShown
                check(shown("net:scan")==true&&shown("net:phone")==true){"Scan is not on the first network page"}
                find(viewRoot()){it.tag=="net:tab:1"}!!.performClick();check(shown("net:scan")==false&&find(viewRoot()){it is TextView&&it.text.toString()=="Adresa telefonului"}?.isShown==true){"Phone interfaces page did not open"}
                find(viewRoot()){it.tag=="net:tab:0"}!!.performClick();check(shown("net:scan")==true)}
            click("nav:Acasă")
            click("status:ha2")
            runOnMainSync{check(HaSession.slot==1&&find(viewRoot()){it.tag=="ha:slot:1"}?.isSelected==true&&find(viewRoot()){it.tag=="ha:slot:0"}?.isSelected==false&&find(viewRoot()){it is TextView&&it !is android.widget.Button&&it.text.toString()=="Locația 2"}!=null){"HA shortcut selected wrong location"}}
            click("nav:Acasă")
            for(id in listOf("wifi","ip","lan","ha1","aprs","sdr","tcp","usb","inventory")){
                click("status:$id");click("nav:Acasă")
            }
            for(m in modules) {
                click("module:$m")
                if(m=="SDR Online")runOnMainSync{check(find(viewRoot()){it.tag=="sdr:list"}!=null){"Receiver list missing"}
                    // The receiver page opens on the whole screen and returns to its card; nothing answers at this local address.
                    (find(viewRoot()){it.tag=="sdr:url"} as android.widget.EditText).setText("http://127.0.0.1:9/");check(find(viewRoot()){it.tag=="sdr:open"}!!.performClick())
                    fun part(o:Any,n:String)=o.javaClass.getDeclaredField(n).let{f->f.isAccessible=true;f.get(o)}
                    val p=part(a,"onlinePanel")!!
                    val d=(part(p,"full") as? android.app.Dialog)?:error("Receiver did not open on the whole screen");val page=d.window!!.decorView
                    check(d.isShowing&&find(page){it.tag=="sdr:bar"}!=null&&find(page){it is android.webkit.WebView}!=null){"Receiver page incomplete"}
                    (find(page){it is android.widget.Button&&it.text.toString()=="Listă"}!!).performClick()}
                if(m=="SDR Online"){waitForIdleSync();runOnMainSync{check(find(viewRoot()){it is android.webkit.WebView}!=null&&find(viewRoot()){it.tag=="sdr:playing"}?.visibility==View.VISIBLE){"Receiver page lost after closing"};assertHealthy()}
                    // Stop and start are the same button, in the card and above the page.
                    fun word()=(find(viewRoot()){it.tag=="sdr:toggle"} as android.widget.Button).text.toString()
                    fun full()=a.javaClass.getDeclaredField("onlinePanel").let{f->f.isAccessible=true;f.get(a)}!!.let{p->p.javaClass.getDeclaredField("full").let{f->f.isAccessible=true;f.get(p)}} as? android.app.Dialog
                    runOnMainSync{check("Oprește" in word()){word()}};click("sdr:toggle");runOnMainSync{check("Pornește" in word()&&find(viewRoot()){it.tag=="sdr:playing"}?.visibility==View.GONE){"Receiver not stopped: ${word()}"}}
                    click("sdr:toggle");runOnMainSync{val d=full()?:error("Receiver did not start again");val page=d.window!!.decorView;val b=find(page){it.tag=="sdr:bar:toggle"} as android.widget.Button
                        check("Oprește" in b.text){b.text};b.performClick();check("Pornește" in b.text&&d.isShowing){"Stop closed the page"};b.performClick();check("Oprește" in b.text);b.performClick();d.dismiss()}
                    waitForIdleSync();runOnMainSync{check("Pornește" in word());assertHealthy()}}
                if(m=="MeshCore Companion")runOnMainSync{for(i in 2 downTo 0)check((find(viewRoot()){it.tag=="mesh:link:$i"}?:error("MeshCore link $i missing")).performClick())
                    assertHealthy();check(find(viewRoot()){it.tag=="mesh:background"}!=null&&!MeshHub.background){"MeshCore background switch"};check((find(viewRoot()){it.tag=="mesh:status"} as? TextView)?.text?.contains("Neconectat")==true&&find(viewRoot()){it.tag=="mesh:scan"}?.isClickable==true){"MeshCore connection page"}}
                click("nav:Acasă")
            }
            // Back follows the way the user came, first inside the module and only then to the previous screen.
            fun back(){runOnMainSync{@Suppress("DEPRECATION") a.onBackPressed();assertHealthy()};waitForIdleSync()}
            fun set(tag:String,s:String)=runOnMainSync{(find(viewRoot()){it.tag==tag} as TextView).text=s}
            fun sdrShows(s:String)=(find(viewRoot()){it.tag=="sdr:frequency"} as? ViewGroup)?.let{(it.getChildAt(0) as TextView).text.startsWith(s)}==true
            fun shows(tag:String,s:String)=runOnMainSync{val x=(find(viewRoot()){it.tag==tag} as TextView).text.toString();check(s in x){"$tag shows: $x"}}
            fun waitFor(what:String,ok:()->Boolean){for(i in 0 until 160){var good=false;runOnMainSync{good=ok()};if(good)return;Thread.sleep(250)};error(what)}
            click("nav:Setări");click("nav:Diagnostice");back()
            runOnMainSync{check(find(viewRoot()){it.tag?.toString()?.startsWith("alert:")==true}!=null){"Back did not return to the settings"}}
            back();runOnMainSync{check(find(viewRoot()){it.tag=="module:APRS"}!=null){"Back did not return home"}}
            click("module:APRS");click("aprs:tab:Setări");click("aprs:set:more");back();runOnMainSync{check(find(viewRoot()){it.tag=="aprs:set:more"}?.isShown==true){"Back left the APRS settings at once"}};back()
            runOnMainSync{check(find(viewRoot()){it.tag=="aprs:map"}?.isShown==true){"Back left APRS instead of its settings"}}
            click("nav:Acasă")
            // A weather object of an airport is shown in words, with the right characters.
            runOnMainSync{val p=AprsPacket("TEST1","APRS",emptyList(),";LRTC     *230630z4503.77N/02842.87E_171/010g...t036h00b10180T:2"+String("°C".toByteArray(),Charsets.ISO_8859_1))
                val now=System.currentTimeMillis();val v=AprsStationSheet(a,PanelUi(a)).view(AprsStation(p,AprsProtocol.position(p),"IS",now,now),null,0)
                check((find(v){it.tag=="aprs:sheet:title"} as TextView).text.contains("Tulcea")&&(find(v){it.tag=="aprs:sheet:words"} as TextView).text.toString()=="T:2°C"&&find(v){it.tag=="aprs:sheet:weather"}!=null){"Station sheet"}}
            // Navigation through the compact category pages (wide layouts open modules directly).
            if(a.resources.configuration.screenWidthDp<760){
                click("nav:group:Radio");click("module:APRS");click("nav:Acasă")
                click("nav:group:Rețea");click("module:Rețea");click("nav:Acasă")
                click("nav:group:IoT");click("module:Home Assistant");click("nav:Acasă")
                click("nav:group:Instrumente");click("module:USB Analyzer");click("nav:Acasă")
            }
            // Ships and aircraft: one simulated of each, on the map page, without a receiver.
            Traffic.book.add(TrafficNews(false,"4A0001","TEST01","avion mare",'^',45.0,25.0,430.0,90.0,35000,facts=listOf("Altitudine" to "35000 ft (10668 m)")),1_090_000_000L,System.currentTimeMillis())
            Traffic.book.add(TrafficNews(true,"264000001","TESTNAVA","cargou",'s',44.1,28.7,9.5,90.0,facts=listOf("Destinație" to "TEST")),162_025_000L,System.currentTimeMillis())
            click("module:Nave și avioane");waitFor("aircraft row"){find(viewRoot()){it.tag=="traffic:row:4A0001"}!=null}
            click("traffic:row:4A0001");waitFor("aircraft card"){(find(viewRoot()){it.tag=="traffic:name"} as? TextView)?.text?.toString()=="TEST01"}
            click("traffic:ships");waitFor("ship row"){find(viewRoot()){it.tag=="traffic:row:264000001"}!=null&&find(viewRoot()){it.tag=="traffic:row:4A0001"}==null}
            click("traffic:row:264000001");waitFor("ship card"){(find(viewRoot()){it.tag=="traffic:name"} as? TextView)?.text?.toString()=="TESTNAVA"}
            click("traffic:clear");waitFor("empty list"){find(viewRoot()){it.tag=="traffic:row:264000001"}==null}
            // The size button of the map works in both directions.
            fun tall()=find(viewRoot()){it.tag=="traffic:map"}!!.height
            val small=tall();click("map:size");waitFor("larger map"){tall()>small};click("map:size");waitFor("smaller map"){tall()==small}
            runOnMainSync{Traffic.book.clear(false);TrafficPanel.ships=false};click("nav:Acasă")
            // The coverage simulator opens on its own screen with the colours of the application, and closes back into it.
            click("module:Simulare acoperire")
            run{val watch=addMonitor("ro.radioiot.propagationlab.LabActivity",null,false)
                try{click("cover:open");val lab=watch.waitForActivityWithTimeout(20000)?:error("Coverage simulator did not open")
                    check(ro.radioiot.propagation.runtime.PropagationRuntime.host?.palette()?.canvas==AppTheme.palette.bg){"Simulator colours"}
                    // The engine is packed for this processor and gives a loss for a synthetic flat profile.
                    val loss=ro.radioiot.propagation.itm.Itm.predict(ro.radioiot.propagation.itm.TlsOptions(30.0,2.0,15.0,0.008,301.0,439.0,1,5,50.0,50.0,50.0,12),100.0,DoubleArray(31)).basicLossDb
                    check(loss!=null&&loss in 60.0..250.0){"ITM on the phone: $loss"}
                    runOnMainSync{lab.finish()};waitForIdleSync()}finally{removeMonitor(watch)}}
            waitFor("coverage page"){find(viewRoot()){it.tag=="cover:open"}?.isShown==true};click("nav:Acasă")
            // Panoramic scan without a receiver: the page opens, explains what is missing and shows a simulated DAB history.
            click("module:Spectru panoramic");click("pano:band:1");click("pano:dab:all");waitFor("DAB answer"){(find(viewRoot()){it.tag=="pano:dab:says"} as? TextView)?.text?.isNotBlank()==true};runOnMainSync{check(DabSearch.status==null){"DAB search started without a receiver"}};click("pano:band:6");click("pano:band:0");click("pano:start")
            waitFor("panoramic status"){(find(viewRoot()){it.tag=="pano:status"} as? TextView)?.text?.isNotBlank()==true};runOnMainSync{check(PanoSearch.status==null){"Scan started without a receiver"}};click("nav:Acasă")
            // Receiver: visible fixed controls, channel steps and mode choice, without hardware.
            click("module:SDR")
            runOnMainSync{
                fun shown()=(find(viewRoot()){it.tag=="sdr:frequency"} as ViewGroup).let{(it.getChildAt(0) as TextView).text.toString()}
                check((find(viewRoot()){it.tag=="sdr:step"} as TextView).text.startsWith("Pas")){"SDR step button"}
                val before=shown();find(viewRoot()){it.tag=="sdr:up"}!!.performClick();check(shown()!=before){"SDR step did not change $before"}
                find(viewRoot()){it.tag=="sdr:down"}!!.performClick()
                check((find(viewRoot()){it.tag=="sdr:tone"} as android.widget.Spinner).count==TxSignals.ctcss.size+1){"CTCSS filter list"}
                val wfm=find(viewRoot()){it.tag=="sdr:mode:WFM"}!!;wfm.performClick();check(wfm.isSelected){"SDR mode not selected"}
                find(viewRoot()){it.tag=="sdr:mode:NFM"}!!.performClick()
                val play=find(viewRoot()){it.tag=="sdr:play"}!!
                check(play.isShown&&play.getGlobalVisibleRect(android.graphics.Rect())){"SDR controls are not on screen"}
            }
            // Every settings page opens; a second tap on a phone gives its space to the graph.
            for(k in listOf("Benzi","Sunet","Decodoare","Receptor","Mai multe")){var open=false;runOnMainSync{open=find(viewRoot()){it.tag=="sdr:tab:$k"}!!.isSelected};if(!open)click("sdr:tab:$k");runOnMainSync{check(find(viewRoot()){it.tag=="sdr:tab:$k"}!!.isSelected){"SDR page $k"};val g=find(viewRoot()){it is SdrSpectrumView}!!;check(g.isShown&&g.height>120*a.resources.displayMetrics.density){"Graph is too small beside $k: ${g.height}"}}}
            // The usual mode of a band is chosen on entering it; a preset without a receiver only prepares the frequency.
            click("sdr:tab:Decodoare");click("sdr:probe");shows("sdr:probe:says","Pornește întâi recepția");runOnMainSync{check(SdrPlayback.probe==null){"Analysis started without a receiver"}};click("sdr:preset:aprs");runOnMainSync{check(sdrShows("144.800")&&find(viewRoot()){it.tag=="sdr:mode:NFM"}!!.isSelected&&!SdrPlayback.snapshot.active){"APRS preset"}}
            // v0.59: a band of the first page is one touch away, and the waterfall keeps the height chosen by the owner.
            click("sdr:tab:Benzi");click("sdr:goto:Aviație");runOnMainSync{check(find(viewRoot()){it.tag=="sdr:mode:AM"}!!.isSelected&&find(viewRoot()){it.tag=="sdr:goto:Aviație"}!!.isSelected){"Band page"}}
            runOnMainSync{(find(viewRoot()){it.tag=="sdr:fall"} as android.widget.SeekBar).progress=50;check((find(viewRoot()){it is SdrSpectrumView} as SdrSpectrumView).fall==.5f){"Waterfall height"};(find(viewRoot()){it.tag=="sdr:fall"} as android.widget.SeekBar).progress=32}
            click("sdr:tab:Mai multe")
            for(k in listOf("tcp","sweep","tx","rec","ext"))click("fold:sdr:$k")
            // Without the dummy-load confirmation nothing is sent and the reason is shown next to the button.
            click("sdr:tx:start")
            runOnMainSync{check((find(viewRoot()){it.tag=="sdr:tx:status"} as TextView).text.startsWith("Bifează")){"TX refusal is not shown"}}
            for(k in listOf("tcp","sweep","tx","rec","ext"))click("fold:sdr:$k")
            // Contact log: one entry saved through the interface and read back from storage.
            val qsoDir=java.io.File(a.filesDir,"qso");qsoDir.deleteRecursively()
            click("nav:Acasă");click("module:Unelte radioamator");Thread.sleep(500)
            runOnMainSync{(find(viewRoot()){it.tag=="qso:call"} as TextView).text="N0CALL";(find(viewRoot()){it.tag=="qso:freq"} as TextView).text="145.500"}
            click("qso:save");Thread.sleep(800)
            check(QsoStore(java.io.File(qsoDir,"log.adi")).load().single().call=="N0CALL"){"QSO not saved"}
            for(k in listOf("power","antenna","link","convert"))click("fold:ham:$k")
            // Antenna types and conversions answer while typing; one tap closes and reopens every card.
            runOnMainSync{(find(viewRoot()){it.tag=="ham:ant:type"} as android.widget.Spinner).setSelection(HamAntenna.Type.DELTA.ordinal)};waitForIdleSync();set("ham:ant:freq","7.1");shows("ham:ant:out","43,10 m")
            set("ham:conv:value","30");runOnMainSync{check(find(find(viewRoot()){it.tag=="ham:conv:out"}!!){it is TextView&&it.text.contains("S9+")}!=null){"Conversions"}}
            click("cards:all");runOnMainSync{check(CardLayout.all(viewRoot()).all{it.state()}){"Cards still open"};check(CardLayout.all(viewRoot()).maxOf{it.height}<200*a.resources.displayMetrics.density){"Folded card height"}};shows("cards:all","Deschide");click("cards:all");runOnMainSync{check(CardLayout.all(viewRoot()).none{it.state()}){"Cards still closed"}}
            // Left folded: the steps below open the cards they need.
            click("cards:all")
            // Repeater list from the package, band plan answer and the tone table.
            for(k in listOf("repeaters","plan","ctcss"))click("fold:ham:$k")
            waitFor("repeater list"){(find(viewRoot()){it.tag=="ham:rep:count"} as TextView).text.contains("stații")}
            // v0.58: an expired entry is found by its town, whatever the band filter; the tone and the network are in the line.
            fun repText()=(find(viewRoot()){it is android.widget.Button&&it.text.contains("YO3KRL-2")} as? TextView)?.text?.toString().orEmpty()
            runOnMainSync{(find(viewRoot()){it.tag=="ham:rep:find"} as TextView).text="agigea"};waitFor("Agigea repeater"){repText().let{"439,025" in it&&"ton 103,5" in it&&"expirată în listă" in it}};runOnMainSync{(find(viewRoot()){it.tag=="ham:rep:find"} as TextView).text=""}
            // The repeater map shows one marker per place and goes back to the list.
            click("ham:rep:asmap");runOnMainSync{check(find(viewRoot()){it is AprsMapView&&it.isShown}!=null){"Repeater map"};assertHealthy()};click("ham:rep:aslist");runOnMainSync{check(find(viewRoot()){it is AprsMapView&&it.isShown}==null){"Repeater list again"}}
            runOnMainSync{(find(viewRoot()){it.tag=="ham:plan:freq"} as TextView).text="145,500"};click("ham:plan:ask")
            runOnMainSync{val x=(find(viewRoot()){it.tag=="ham:plan:answer"} as TextView).text;check("apel FM" in x){"Band plan shows: $x"};check(find(viewRoot()){it.tag=="ham:ctcss:now"}!=null){"CTCSS card missing"}}
            for(k in listOf("repeaters","plan","ctcss"))click("fold:ham:$k")
            qsoDir.deleteRecursively()
            // Transmitter: every guard answers before USB is touched; the emulator has no HackRF.
            for(k in TxKind.entries){TxPanel.draft=TxDraft(145_500_000,k);click("nav:Acasă");click("module:Emisie HackRF")}
            TxPanel.draft=TxDraft(145_500_000,TxKind.CW,text="TEST");click("nav:Acasă");click("module:Emisie HackRF")
            click("tx:start");shows("tx:status","Bifează")
            click("tx:kind:VOICE");shows("tx:start","Ține apăsat");click("tx:kind:CW");shows("tx:start","Emite Morse")
            runOnMainSync{val x=find(viewRoot()){it.tag=="tx:arm"} as android.widget.CheckBox;x.performClick();check(x.isChecked){"Confirmation not checked"}}
            set("tx:call","");click("tx:start");shows("tx:status","indicativul")
            set("tx:call","N0CALL");set("tx:freq","100.0");click("tx:start");shows("tx:status","benzile de radioamatori")
            set("tx:freq","145.5");click("tx:start");shows("tx:status","HackRF nedetectat");click("tx:stop")
            // A wrong oscillator correction blocks transmission; a satellite draft shows its Doppler offset.
            homePrefs.edit().putString("hackPpm","900").commit();click("tx:start");shows("tx:status","PPM");homePrefs.edit().remove("hackPpm").commit()
            val orbit=OrbitData.parse("ISS (ZARYA)\n1 25544U 98067A   08264.51782528 -.00002182  00000-0 -11606-4 0  2927\n2 25544  51.6416 247.4627 0006703 130.5360 325.0288 15.72125391563537").first()
            TxPanel.draft=TxDraft(145_990_000,TxKind.VOICE,sat=SatTrack("ISS",145_800_000,Sgp4(orbit),45.0,25.0));click("nav:Acasă");click("module:Emisie HackRF");Thread.sleep(1200);shows("tx:drift","Elevație")
            homePrefs.edit().remove("hamCall").remove("txFreq").commit()
            // The compass prefers the position of the phone to the saved locator, so the expected direction is worked out for the place it shows.
            fun qoAimed():Boolean{fun t(x:String)=(find(viewRoot()){it.tag==x} as? TextView)?.text?.toString().orEmpty()
                val at=Regex("Locul tău: ([A-R]{2}[0-9]{2}[A-X]{0,2})",RegexOption.IGNORE_CASE).find(t("lab:place"))?.groupValues?.get(1)?:return false;val shown=Regex("elevație (-?[0-9]+)°").find(t("lab:facts"))?.groupValues?.get(1)?.toInt()?:return false
                val (y,x)=HamMath.center(at.uppercase());return kotlin.math.abs(SatMath.geo(y,x,SatMath.QO100_LON).elevation-shown)<=1}
            homePrefs.edit().putBoolean("satGps",true).commit();click("nav:Acasă");click("module:Sateliți și QO-100");set("sat:locator","KN34");click("sat:view:qo");shows("sat:qo100","elevație");set("sat:qo:down","10489.700");shows("sat:qo:out","2400,200 MHz");shows("sat:listen","QO-100");shows("sat:qo:aim","Îndreaptă antena");shows("sat:online","online");click("sat:online:more");runOnMainSync{check(find(viewRoot()){it.contentDescription?.toString()?.startsWith("Ascultă QO-100")==true}!=null){"QO-100 receivers not listed"}};click("nav:Acasă");click("module:Sateliți și QO-100");click("sat:qo:aim");waitFor("QO-100 in the compass"){qoAimed()};shows("lab:target","QO-100");set("lab:search","q100");click("lab:pick:QO-100");shows("lab:facts","Azimut");click("nav:Acasă");click("module:Sateliți și QO-100");click("sat:view:pass")
            runOnMainSync{check((find(viewRoot()){it.tag=="sat:auto"} as android.widget.CheckBox).isChecked.not()){"Manual locator did not switch off GPS"}}
            // Linear transponder: tuning one direction moves the other; the transmitter opens with the linked uplink.
            val satDir=java.io.File(a.filesDir,"satellites");satDir.mkdirs();java.io.File(satDir,"gp.csv").writeText(OrbitData.format(listOf(orbit.copy(id=44909,name="RS-44",epochMs=System.currentTimeMillis()))))
            homePrefs.edit().putInt("satId",44909).putBoolean("satAuto",false).putBoolean("satGps",false).commit();click("nav:Acasă");click("module:Sateliți și QO-100");Thread.sleep(800)
            // The page names the next pass, lists the known satellites and draws a pass chosen from the list.
            waitFor("satellite passes"){find(viewRoot()){it.tag=="sat:pass:1"}!=null};shows("sat:detail","urcă la");shows("sat:listen","RS-44");shows("sat:name","RS-44")
            click("sat:choose");waitFor("satellite list"){find(viewRoot()){it.tag=="sat:pick:44909"}?.isShown==true};click("sat:choose")
            click("sat:pass:1");shows("sat:detail","Trecerea aleasă");runOnMainSync{check("dispare spre" in find(viewRoot()){it.tag=="sat:sky"}!!.contentDescription)};click("sat:pass:0");shows("sat:under","Deasupra")
            click("sat:use:single");shows("sat:listen","Alege frecvența");click("sat:use:linear");shows("sat:listen","USB")
            shows("sat:lin:dial","LSB");val dialBefore=homePrefs.getLong("satDial:44909",0);click("sat:lin:1000");check(homePrefs.getLong("satDial:44909",0)!=dialBefore){"Transponder dial did not move"}
            // The pass page moves a simulated station; the talk button appears only after the owner allows it.
            val rigSeen=java.util.Collections.synchronizedList(ArrayList<String>());val rigServer=java.net.ServerSocket(0,4,java.net.InetAddress.getByName("127.0.0.1"))
            Thread{while(true){val k=try{rigServer.accept()}catch(e:Exception){break};runCatching{val r=k.getInputStream().bufferedReader();while(true){val l=r.readLine()?:break;rigSeen+=l;k.getOutputStream().write((when(l.trim()){"f"->"145500000\n";"m"->"FM\n15000\n";else->"RPRT 0\n"}).toByteArray());k.getOutputStream().flush()}};runCatching{k.close()}}}.start()
            homePrefs.edit().putInt("satRig",RigModel.HAMLIB.ordinal).putString("satRigHost","127.0.0.1").putString("satRigPort","${rigServer.localPort}").putBoolean("fold:pass-rig",true).commit()
            click("sat:pass");shows("pass:head","RS-44");shows("pass:listen","Pornește receptorul");click("pass:rig");waitFor("simulated station"){(find(viewRoot()){it.tag=="pass:rig:state"} as TextView).text.startsWith("Conectat")}
            waitFor("station frequency"){rigSeen.any{it.startsWith("F ")}};runOnMainSync{check(find(viewRoot()){it.tag=="pass:ptt"}?.isShown==false){"Talk button without agreement"}};click("nav:Acasă")
            waitFor("station restored"){rigSeen.contains("F 145500000")};check(rigSeen.none{it=="T 1"}){"Transmission without the talk button"};runCatching{rigServer.close()};homePrefs.edit().remove("satRig").remove("satRigHost").remove("satRigPort").commit()
            // The state of a simulated station is followed also from another page, and nothing but questions reaches it.
            run{val asked=java.util.Collections.synchronizedSet(HashSet<String>());val keyed=java.util.concurrent.atomic.AtomicBoolean();val dial=java.util.concurrent.atomic.AtomicReference("145500000");val server=java.net.ServerSocket(0,4,java.net.InetAddress.getByName("127.0.0.1"));val old=listOf("rigHost0","rigPort0","rigLink0").associateWith{homePrefs.getString(it,null)}
                Thread{while(true){val k=try{server.accept()}catch(e:Exception){break};Thread{runCatching{val r=k.getInputStream().bufferedReader();while(true){val l=r.readLine()?:break;asked+=l;if(l.startsWith("T ")){keyed.set(l=="T 1");k.getOutputStream().write("RPRT 0\n".toByteArray());continue};if(l.startsWith("F ")){dial.set(l.drop(2));k.getOutputStream().write("RPRT 0\n".toByteArray());continue};k.getOutputStream().write((when(l){"f"->"${dial.get()}\n";"m"->"FM\n15000\n";"t"->if(keyed.get())"1\n" else "0\n";"l STRENGTH"->"0\n";"l SWR"->"1.1\n";else->"RPRT -1\n"}).toByteArray());k.getOutputStream().flush()}};runCatching{k.close()}}.start()}}.start()
                homePrefs.edit().putString("rigHost0","127.0.0.1").putString("rigPort0","${server.localPort}").remove("rigLink0").commit();click("nav:Acasă");click("module:Stații la distanță");waitFor("remote stations"){find(viewRoot()){it.tag=="rig:start:0"}!=null}
                click("rig:start:0");waitFor("station state"){(find(viewRoot()){it.tag=="rig:hz:0"} as? TextView)?.text?.toString()=="145.500.000"};click("nav:Acasă");Thread.sleep(600);runOnMainSync{check(RigWatch.slots[0].now?.db==0&&!RigWatch.slots[1].live){"State lost with the page"};RigWatch.slots[0].stop();check(!RigWatch.slots[0].live)}
                check(asked.toSet()==setOf("f","m","t","l STRENGTH")){"Station was asked $asked"}
                // The frequency changes only after the agreement, and the station is read again.
                click("module:Stații la distanță");click("rig:start:0");waitFor("station again"){RigWatch.slots[0].now!=null};runOnMainSync{check(find(viewRoot()){it.tag=="rig:up:0"}?.isEnabled==false){"Setting without agreement"}};tick("rig:allow:0");click("rig:up:0")
                waitFor("frequency confirmed"){(find(viewRoot()){it.tag=="rig:hz:0"} as? TextView)?.text?.toString()=="145.501.000"&&RigWatch.slots[0].answer.startsWith("Confirmat")};check(asked.toSet()==setOf("f","m","t","l STRENGTH","F 145501000")){"Station was asked $asked"}
                // The simulated station is keyed only after the question, only while the button is held, and also released when the page is left.
                fun air(what:String,ok:()->Boolean){try{waitFor(what,ok)}catch(e:IllegalStateException){val w=RigWatch.slots[0];var seen="";runOnMainSync{val v=find(viewRoot()){it.tag=="rig:ptt:0"};seen="pressed ${v?.isPressed}, enabled ${v?.isEnabled}, focus ${v?.hasWindowFocus()}, live ${w.live}, allowed ${w.airAllowed}, on air ${w.onAir}, keyed ${keyed.get()}, state ${w.state}, says ${w.airText}, alarm ${w.alarm}, asked $asked"};error("$what: $seen")}}
                fun finger(action:Int)=runOnMainSync{val v=find(viewRoot()){it.tag=="rig:ptt:0"}!!;val t=android.os.SystemClock.uptimeMillis();android.view.MotionEvent.obtain(t,t,action,5f,5f,0).let{e->v.dispatchTouchEvent(e);e.recycle()}}
                finger(0);Thread.sleep(500);finger(1);check(asked.none{it.startsWith("T ")}){"Transmission without agreement"}
                runOnMainSync{find(viewRoot()){it.tag=="rig:allowair:0"}!!.performClick()};waitFor("transmit question"){windows().any{w->find(w){(it as? TextView)?.text?.toString()=="Permit emisia"&&it.id==android.R.id.button1}!=null}};check(!RigWatch.slots[0].airAllowed)
                // The focus moves later than the window appears; answering before that would leave a late loss of focus, which rightly releases the key.
                try{waitFor("focus on the transmit question"){!viewRoot().hasWindowFocus()&&windows().any{w->w.hasWindowFocus()&&find(w){it.id==android.R.id.button1}!=null}}}catch(e:IllegalStateException){
                    // Another window, such as a system message about a slow application, may hold the focus; the report names it.
                    val held=runCatching{android.os.ParcelFileDescriptor.AutoCloseInputStream(uiAutomation.executeShellCommand("dumpsys window")).bufferedReader().readLines().filter{"mCurrentFocus" in it||"mFocusedApp" in it||"Not Responding" in it}.map{it.trim()}.distinct().take(8)}.getOrElse{listOf("unknown: $it")}
                    var own="";runOnMainSync{own="page ${viewRoot().hasWindowFocus()}, windows ${windows().map{it.hasWindowFocus()}}"};error("${e.message}: $own, system $held")}
                runOnMainSync{windows().firstNotNullOf{w->find(w){it.id==android.R.id.button1}}.performClick()}
                waitFor("button after the question"){find(viewRoot()){it.tag=="rig:ptt:0"}!!.let{it.isEnabled&&it.hasWindowFocus()}};finger(0);air("on the air"){keyed.get()&&RigWatch.slots[0].onAir};finger(1);air("released"){!keyed.get()&&!RigWatch.slots[0].onAir}
                finger(0);air("on the air again"){RigWatch.slots[0].onAir};click("nav:Acasă");air("released with the page"){!keyed.get()};click("module:Stații la distanță");runOnMainSync{RigWatch.slots[0].stop()};click("nav:Acasă")
                runCatching{server.close()};homePrefs.edit().apply{old.forEach{(k,v)->if(v==null)remove(k) else putString(k,v)}}.commit()}
            // A channel is made, checked for a model, exported with every CHIRP value, deleted and brought back; nothing needs a cable.
            run{val store=targetContext.getSharedPreferences("radio_channels",0);val before=listOf("csv","csvUndo","target").associateWith{store.getString(it,null)};store.edit().clear().commit()
                fun inside(tag:String)=windows().firstNotNullOfOrNull{w->find(w){it.tag==tag}}
                fun type(tag:String,s:String)=runOnMainSync{(inside(tag) as TextView).text=s}
                fun press(id:Int,what:String){waitFor(what){windows().any{w->w!==viewRoot()&&find(w){it.id==id}!=null}};runOnMainSync{windows().filter{it!==viewRoot()}.firstNotNullOf{w->find(w){it.id==id}}.performClick()};waitForIdleSync()}
                click("nav:Acasă");click("module:Radio Manager");waitFor("empty plan"){(find(viewRoot()){it.tag=="mem:summary"} as? TextView)?.text?.startsWith("0 ")==true};click("mem:new");waitFor("channel form"){inside("mem:freq")!=null}
                type("mem:name","Repetor lung");type("mem:freq","abc");runOnMainSync{check((inside("mem:issues") as TextView).text.startsWith("⛔")){"Bad frequency accepted"}};press(android.R.id.button1,"save");runOnMainSync{check(inside("mem:freq")!=null&&!store.contains("csv")){"Form closed with an error"}}
                type("mem:freq","439,075");runOnMainSync{(inside("mem:duplex") as android.widget.Spinner).setSelection(1);(inside("mem:tone") as android.widget.Spinner).setSelection(1)};type("mem:offset","7.6");waitFor("tone shown"){inside("mem:rtone")?.isShown==true&&inside("mem:rxdtcs")?.isShown==false};press(android.R.id.button1,"save again")
                waitFor("channel in the list"){find(viewRoot()){it.tag=="mem:row:1"}!=null&&inside("mem:freq")==null};val c=ChannelCsv.import(store.getString("csv","")!!).single();check(c.hz==439_075_000L&&c.offset==7_600_000L&&c.duplex=="-"&&MemoryPlan.tone(c)==("CTCSS 88.5" to "")){"Saved $c"}
                runOnMainSync{(find(viewRoot()){it.tag=="mem:target"} as android.widget.Spinner).setSelection(1)};waitFor("limits of the model"){(find(viewRoot()){it.tag=="mem:summary"} as TextView).text.let{"1 cu erori" in it}};click("mem:check");waitFor("report"){inside("mem:report")!=null};press(android.R.id.button3,"short names");waitFor("short name"){ChannelCsv.import(store.getString("csv","")!!).single().name=="Repetor"}
                click("mem:undo");runOnMainSync{check(ChannelCsv.import(store.getString("csv","")!!).single().name=="Repetor lung"){"Undo"}}
                // A saved copy of a station's memory reaches the plan only after the question; without a cable nothing is read.
                fun state()=(find(viewRoot()){it.tag=="clone:state"} as TextView).text.toString()
                click("clone:read");click("clone:plan");runOnMainSync{check("Citește" in state()){state()};check("tasta C " in (find(viewRoot()){it.tag=="clone:steps"} as TextView).text)}
                val image=ByteArray(7341).also{b->b[0x4a9]=1;b[0x4c4]=1;byteArrayOf(0x85.toByte(),0,0,0,4,0,8,0,0,0,0,0,2,0x9d.toByte(),0xf9.toByte(),0xac.toByte(),0,0,0,0).copyInto(b,0x4df);"CLONA   ".toByteArray().copyInto(b,0x4df+20)};val copy=java.io.File(a.cacheDir,"smoke-clone.bin").apply{writeBytes(image)}
                runOnMainSync{val f=MainActivity::class.java.getDeclaredField("radioManagerPanel").apply{isAccessible=true};(f.get(a) as RadioManagerPanel).fileResult(RadioManagerPanel.CLONE_IN,Activity.RESULT_OK,Intent().setData(android.net.Uri.fromFile(copy)))}
                press(android.R.id.button1,"question before the plan");runOnMainSync{val x=ChannelCsv.import(store.getString("csv","")!!).single();check(x.name=="CLONA"&&x.hz==439_075_000L&&MemoryPlan.tone(x).first=="CTCSS 88.5"&&"FT-857" in state()){"From the copy: $x"}};copy.delete()
                // One repeater found by its call sign joins the plan with its shift and tone.
                click("mem:repeaters");waitFor("repeater list"){(inside("rep:count") as? TextView)?.text?.contains("din")==true};type("rep:search","YO3KRL-1 constanta");if((inside("rep:far") as View).isEnabled)runOnMainSync{(inside("rep:far") as android.widget.Spinner).setSelection(3)}
                waitFor("search"){(inside("rep:count") as? TextView)?.text?.toString()?.endsWith("din 1")==true};runOnMainSync{(inside("rep:all") as View).performClick()};waitFor("one repeater"){(inside("rep:count") as? TextView)?.text?.toString()=="1 alese din 1"};press(android.R.id.button1,"add the repeater");waitFor("repeater in the plan"){ChannelCsv.import(store.getString("csv","")!!).any{it.name=="YO3KRL-1"&&it.hz==439_075_000L&&it.duplex=="-"&&it.offset==7_600_000L&&MemoryPlan.tone(it).first=="CTCSS 173.8"}}
                click("nav:Acasă");store.edit().clear().apply{before.forEach{(k,v)->if(v!=null)putString(k,v)}}.commit()}
            // Without a USB sound card the phone's own microphone is not used instead.
            runOnMainSync{SoundSession.play(targetContext,SoundSession.Sound(SoundSession.CABLE,"Proba smoke","Stații la distanță",true))};waitFor("cable sound refused"){SoundSession.stage==SoundSession.Stage.FAILED};runOnMainSync{check("placa de sunet" in SoundSession.why){SoundSession.why};SoundSession.stop();LinkBook.drop(SoundSession)}
            // A long recording is written to disk, listed, and deleted only after the question is confirmed.
            Library.items(targetContext).forEach{it.file.delete()};RxRecorder.start(targetContext,"Proba smoke");repeat(4){RxRecorder.feed(ShortArray(48000){i->(i%200*50).toShort()})};Thread.sleep(500);RxRecorder.stop();waitFor("recording closed"){RxRecorder.last.startsWith("Înregistrare oprită")}
            check(Library.items(targetContext).single().size==44L+4*96000){"Recording size"};click("nav:Setări");click("set:library");waitFor("recordings"){find(viewRoot()){it.tag=="lib:item:0"}!=null};click("lib:item:0");shows("lib:play","Ascultă")
            // A recording stays at hand on another page, where it can be stopped.
            click("lib:play");waitFor("Recording does not play"){SoundSession.stage==SoundSession.Stage.PLAY};runOnMainSync{SoundSession.pause()}
            click("nav:Acasă");waitFor("Audio bar missing on another page"){find(viewRoot()){it.tag=="audio:bar"}?.isShown==true};click("audio:stop");runOnMainSync{check(!SoundSession.active){"Recording not stopped from the bar"}}
            click("nav:Setări");click("set:library");waitFor("recordings again"){find(viewRoot()){it.tag=="lib:item:0"}!=null};click("lib:item:0");shows("lib:play","Ascultă");click("lib:delete")
            waitFor("delete question"){windows().any{w->find(w){(it as? TextView)?.text?.toString()=="Șterge"&&it.id==android.R.id.button1}!=null}};check(Library.items(targetContext).size==1){"Deleted without agreement"};runOnMainSync{windows().firstNotNullOf{w->find(w){it.id==android.R.id.button1}}.performClick()}
            waitFor("recording deleted"){Library.items(targetContext).isEmpty()};waitFor("empty list"){find(viewRoot()){it.tag=="lib:empty"}!=null};click("nav:Acasă")
            // A simulated Meshtastic node: connecting reads it and transmits nothing.
            val meshServer=java.net.ServerSocket(0);val meshSeen=java.util.Collections.synchronizedList(ArrayList<PbIn>())
            Thread{val k=try{meshServer.accept()}catch(e:Exception){return@Thread};runCatching{val o=k.getOutputStream();val framer=MtFramer();val b=ByteArray(600)
                fun put(m:PbOut){o.write(MtFramer.frame(m.done()));o.flush()}
                while(true){val n=k.getInputStream().read(b);if(n<0)break;framer.feed(b.copyOf(n)){x->val m=PbIn(x);meshSeen+=m;if(m.has(3)){put(PbOut().msg(3,PbOut().int(1,1000)));put(PbOut().msg(4,PbOut().int(1,2000).msg(2,PbOut().data(2,"Nod Test".toByteArray()))));put(PbOut().msg(5,PbOut().msg(6,PbOut().int(1,1).int(7,3).int(8,3).int(9,1))));put(PbOut().msg(10,PbOut().msg(2,PbOut().data(2,byteArrayOf(1))).int(3,1)));put(PbOut().int(7,m.int(3)))}}}};runCatching{k.close()}}.start()
            targetContext.getSharedPreferences("meshtastic",0).edit().putInt("way",2).putString("host","127.0.0.1").putString("port","${meshServer.localPort}").commit()
            click("module:Meshtastic");click("mt:tcp");waitFor("Meshtastic node"){find(viewRoot()){it.tag=="mt:me"}!=null};shows("mt:me","Europa, 868 MHz");click("mt:tab:1");waitFor("Meshtastic peers"){find(viewRoot()){it.tag=="mt:peer:!000007d0"}!=null}
            click("mt:settings");click("mt:sec:6");waitFor("Meshtastic settings"){find(viewRoot()){it.tag=="mt:save"}!=null};shows("mt:f:6:8","3");click("mt:back");click("mt:back")
            click("nav:Acasă");click("module:Mesh");waitFor("common page"){find(viewRoot()){it.tag=="mx:node:mt0"}!=null};click("mx:tab:1");click("mx:tab:2");click("mx:node:mt0");click("mt:tab:0");click("mt:settings");check(MeshBook.all(targetContext).any{it.kind==MeshKind.TASTIC&&it.band=="868 MHz"}){"node not remembered"};click("mt:drop");waitFor("Meshtastic closed"){find(viewRoot()){it.tag=="mt:status"}!=null};check(meshSeen.none{it.has(1)}){"Transmission without the owner"};runCatching{meshServer.close()};targetContext.getSharedPreferences("meshtastic",0).edit().clear().commit();click("nav:Acasă");click("module:Sateliți și QO-100")
            val upLink=LinearBand.known(44909)!!.up(homePrefs.getLong("satDial:44909",0));shows("sat:lin:dial",SdrTuning.mhz(upLink));click("sat:lin:tx");shows("tx:freq",SdrTuning.mhz(upLink))
            runOnMainSync{val x=find(viewRoot()){it.tag=="tx:arm"} as android.widget.CheckBox;x.performClick()
                // Voice is push-to-talk by touch; the short-press option makes the button react to a click.
                find(viewRoot()){it is android.widget.CheckBox&&it.text.startsWith("PTT prin")}!!.performClick()};set("tx:call","N0CALL");set("tx:freq","145.900");click("tx:start");shows("tx:status","banda transponderului");click("tx:stop")
            // Pass alert: the next pass is announced once, through the same path as the alarm. It is taken from the orbit the application reads,
            // and not from the limit of 5 degrees, where a few seconds decide whether the pass counts.
            if(android.os.Build.VERSION.SDK_INT>=33)uiAutomation.grantRuntimePermission(a.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
            val clock=System.currentTimeMillis();val place=HamMath.center("KN34");val pass=SatMath.passes(Sgp4(OrbitData.parse(java.io.File(satDir,"gp.csv").readText()).first{it.id==44909}),clock,36,place.first,place.second,5.0).first{it.start>clock+60_000&&it.maxElevation>8}
            homePrefs.edit().putString("satAlerts","44909").putInt("satAlertMin",5).putBoolean("satAlertQuiet",false).putInt("satAlertLead",((pass.start-clock)/60_000+3).toInt()).remove("satNotified").commit()
            repeat(2){val done=java.util.concurrent.CountDownLatch(1);SatAlerts.refresh(a){done.countDown()};check(done.await(20,java.util.concurrent.TimeUnit.SECONDS)){"Alert calculation did not finish"}};Thread.sleep(500)
            val notes=a.getSystemService(android.app.NotificationManager::class.java);val posted=notes.activeNotifications.filter{it.tag=="sat"};check(posted.size==1&&posted[0].notification.extras.getString("android.title")?.startsWith("RS-44")==true){"Pass alert: ${posted.size}"};notes.cancel("sat",44909)
            homePrefs.edit().putInt("satAlertLead",10).commit();click("nav:Acasă");click("module:Sateliți și QO-100");
            // The line is calculated in the background; it must still name the satellite in the end.
            for(i in 0 until 60){var ready=false;runOnMainSync{ready=(find(viewRoot()){it.tag=="sat:alert:next"} as TextView).text.contains("RS-44")};if(ready)break;Thread.sleep(250)}
            shows("sat:alert:next","RS-44");shows("sat:alert:exact",if(SatAlerts.exact(a))"exactă" else "aproximativă")
            homePrefs.edit().remove("satAlerts").remove("satAlertMin").remove("satAlertQuiet").remove("satAlertLead").remove("satNotified").commit();SatAlerts.refresh(a)
            satDir.deleteRecursively();homePrefs.edit().remove("satId").remove("satDial:44909").remove("hamCall").remove("txFreq").putBoolean("satGps",false).commit()
            click("nav:Acasă");click("module:Sateliți și QO-100")
            set("sat:locator","");click("nav:Acasă");click("module:HF și propagare");shows("hf:clock","UTC");click("hf:band:20 m");shows("hf:listen","14,285");click("hf:use:ft8");shows("hf:listen","FT8 · 14,074");click("hf:band:30 m");shows("hf:listen","30 m · FT8 · 10,136")
            homePrefs.edit().putString("hamLocator","KN25").commit()
            click("nav:Acasă");click("module:Antenna & Propagation Lab");Thread.sleep(1500);set("lab:search","45.0000, 26.0000");click("lab:pick:45.0000, 26.0000");shows("lab:facts","azimut");click("lab:tab:2");click("lab:go");shows("lab:state","receptorul SDR");click("lab:tab:1");shows("lab:way","45.0000");click("lab:tab:0")
            // v0.54: own places on the radio map, and the way from a place to the antenna page.
            val placeFile=java.io.File(a.filesDir,"places-mine.json");placeFile.delete();PlaceStore(a).change(emptySet(),RadioPlaces.read("name,call,lat,lon,listen_mhz\nPunct test,N0CALL,45.7,25.9,145.5").places)
            fun until(tag:String,text:String){for(i in 0 until 60){var ok=false;runOnMainSync{ok=(find(viewRoot()){it.tag==tag} as? TextView)?.text?.contains(text)==true};if(ok)return;Thread.sleep(250)};shows(tag,text)}
            click("nav:Acasă");click("module:Hartă radio");set("rmap:search","N0CALL");until("rmap:total","Un loc");click("rmap:row:N0CALL");shows("rmap:details","145,500");click("rmap:path");until("lab:way","N0CALL");placeFile.delete()
            // v0.55: reception reports from a stored answer; the pause between requests keeps the test away from the network.
            val propPrefs=a.getSharedPreferences("prop-live",android.content.Context.MODE_PRIVATE);val propFile=java.io.File(a.cacheDir,"prop-area.xml");val propNow=System.currentTimeMillis()
            propFile.writeText("<receptionReports>"+(0..1).joinToString(""){"<receptionReport receiverCallsign=\"N0CALL\" receiverLocator=\"KN25aa\" senderCallsign=\"K1TEST\" senderLocator=\"FN42\" frequency=\"14075200\" flowStartSeconds=\"${propNow/1000-60*it}\" mode=\"FT8\" senderDXCC=\"United States\" sNR=\"-9\" />"}+"</receptionReports>")
            click("nav:Acasă");click("module:Propagare live");shows("prop:consent","pskreporter.info");propPrefs.edit().putBoolean("accepted",true).putLong("tried:false",propNow).putLong("at:false",propNow).putString("who:false","KN25").commit()
            click("nav:Acasă");click("module:Propagare live");until("prop:best","20 m");click("prop:row:K1TEST");shows("prop:details","14,0752 MHz");click("prop:tab:2");shows("prop:dx:about","numai citește");click("prop:tab:0")
            // v0.56: a watched callsign from the stored answer gives one notification, and the background check stops with the switch.
            homePrefs.edit().putBoolean("fold:prop-alerts",true).commit();propPrefs.edit().putLong("tried:false",System.currentTimeMillis()).putLong("tried:high",System.currentTimeMillis()).commit();click("nav:Acasă");click("module:Propagare live");set("prop:al:calls","K1TEST");click("prop:al:on");waitFor("Propagation alert"){(find(viewRoot()){it.tag=="prop:al:last"} as? TextView)?.text?.contains("K1TEST pe 20 m")==true}
            val propNotes=a.getSystemService(android.app.NotificationManager::class.java);var propSeen=0;for(i in 0 until 20){propSeen=propNotes.activeNotifications.count{it.tag=="prop"};if(propSeen>0)break;Thread.sleep(250)};check(propSeen==1){"Propagation alerts: $propSeen"}
            val propJobs=a.getSystemService(android.app.job.JobScheduler::class.java);check(propJobs.getPendingJob(PropWatch.JOB)?.isPersisted==true){"Propagation job"};click("prop:al:on");check(propJobs.getPendingJob(PropWatch.JOB)==null&&!PropWatch.enabled(a)){"Propagation job still active"};propNotes.cancelAll()
            homePrefs.edit().remove("fold:prop-alerts").commit();propPrefs.edit().clear().commit();propFile.delete()
            homePrefs.edit().putBoolean("fold:ham:design",true).putBoolean("fold:ham:eirp",true).commit();click("nav:Acasă");click("module:Unelte radioamator");shows("ham:des:out","Reflector");shows("ham:eirp:out","EIRP");homePrefs.edit().remove("fold:ham:design").remove("fold:ham:eirp").commit()
            homePrefs.edit().remove("hamLocator").commit()
            val emDir=java.io.File(a.filesDir,"emcomm");emDir.deleteRecursively()
            click("nav:Acasă");click("module:EmComm și VARA");Thread.sleep(500);set("em:net:call","N0CALL");click("em:net:add");Thread.sleep(800)
            check(EmStore(java.io.File(emDir,"log.json")).load().second.single().call=="N0CALL"){"Net entry not saved"};emDir.deleteRecursively()
            // v0.35: group pages carry live lines; the decoder proposes a time; alerts have a silent and a sounding channel.
            // A wide window has the side menu instead of the bottom buttons; there the page opens with Ctrl+1.
            var bottom=false;runOnMainSync{bottom=find(viewRoot()){it.tag=="nav:group:Radio"}!=null}
            if(bottom)click("nav:group:Radio") else{runOnMainSync{check(a.onKeyShortcut(android.view.KeyEvent.KEYCODE_1,android.view.KeyEvent(0,0,android.view.KeyEvent.ACTION_DOWN,android.view.KeyEvent.KEYCODE_1,0,android.view.KeyEvent.META_CTRL_ON))){"Ctrl+1 not handled"};assertHealthy()};waitForIdleSync()}
            runOnMainSync{for(id in listOf("RoLink Live","HF și propagare","SDR"))check(find(viewRoot()){it.tag=="live:$id"}!=null){"Radio page lacks the live line of $id"}};shows("live:HF și propagare","14,100")
            click("module:Receptoare / Decodoare");Thread.sleep(400);shows("dec:seconds","150");shows("dec:import","Importă audio")
            runOnMainSync{fun one(tag:String)=find(viewRoot()){it.tag==tag}?:error("Missing $tag")
                check(!one("dec:sources").isShown);one("dec:source").performClick();val names=(0..20).mapNotNull{i->find(viewRoot()){it.tag=="dec:source:$i"}?.contentDescription?.toString()};check(one("dec:sources").isShown&&names.any{"SDR" in it}&&names.none{"tip " in it}){"Audio sources: $names"}
                one("dec:source").performClick();check(!one("dec:sources").isShown&&!one("dec:result").isShown)
                one("dec:kind").performClick();check(one("dec:signals").isShown&&(0..13).all{i->find(viewRoot()){it.tag=="dec:kind:$i"}!=null});one("dec:kind:11").performClick();check(!one("dec:signals").isShown)}
            shows("dec:seconds","130");shows("dec:kind:name","WSPR")
            // An imported sound is decoded without another step; silence ends with advice, tones with their digits.
            fun import(kind:Int,pcm:ShortArray){val f=java.io.File(a.cacheDir,"smoke.wav");java.io.DataOutputStream(f.outputStream().buffered()).use{o->fun i4(v:Int){o.writeInt(Integer.reverseBytes(v))};fun i2(v:Int){o.writeShort(java.lang.Short.reverseBytes(v.toShort()).toInt())}
                o.writeBytes("RIFF");i4(36+pcm.size*2);o.writeBytes("WAVEfmt ");i4(16);i2(1);i2(1);i4(48000);i4(96000);i2(2);i2(16);o.writeBytes("data");i4(pcm.size*2);pcm.forEach{i2(it.toInt())}}
                runOnMainSync{find(viewRoot()){it.tag=="dec:kind:$kind"}!!.performClick();val p=a.javaClass.getDeclaredField("audioDecoder").apply{isAccessible=true}.get(a) as AudioDecoderPanel
                    p.fileResult(AudioDecoderPanel.WAV,Activity.RESULT_OK,Intent().setData(android.net.Uri.fromFile(f)))}
                waitFor("decoded sound"){find(viewRoot()){it.tag=="dec:result"}?.isShown==true};f.delete()}
            import(2,ShortArray(96000));shows("dec:result:title","nu am găsit nimic");shows("dec:result:text","aproape mut")
            import(2,ShortArray(48000){i->if(i in 9600..28800)(8000*kotlin.math.sin(2*Math.PI*770*i/48000)+8000*kotlin.math.sin(2*Math.PI*1336*i/48000)).toInt().toShort() else 0});shows("dec:result:text","5");click("dec:kind:0")
            click("dec:time:60");shows("dec:seconds","60")
            val tone=ShortArray(48000){(9000*kotlin.math.sin(2*Math.PI*1000*it/48000)).toInt().toShort()};val m4a=java.io.File(a.cacheDir,"smoke.m4a");encodeM4a(tone,m4a);val back=AudioImport.read(a,android.net.Uri.fromFile(m4a));m4a.delete()
            check(back.size in 40000..56000&&back.copyOfRange(16000,32000).let{x->(1 until x.size).count{x[it-1]<0&&x[it]>=0}} in 330..337){"Compressed audio: ${back.size} samples"}
            click("nav:Acasă");click("nav:Setări");click("alert:wx_wind:1");check(AlertCenter.mode(a,AlertKind.WIND)==1);check(AlertCenter.post(a,AlertKind.WIND,"smoke",1,"Probă","Probă"));click("alert:wx_wind:0");check(!AlertCenter.post(a,AlertKind.WIND,"smoke",2,"Probă","Probă"))
            check(notes.getNotificationChannel("wx_wind_silent")?.importance==android.app.NotificationManager.IMPORTANCE_LOW){"Silent channel"};notes.cancel("smoke",1);click("alert:wx_wind:2")
            check(notes.getNotificationChannel(AlertCenter.channel(a,AlertKind.WIND,2))?.importance==android.app.NotificationManager.IMPORTANCE_HIGH){"Sound channel"}
            val jobs=a.getSystemService(android.app.job.JobScheduler::class.java);WeatherAlerts.enable(a,true);check(jobs.getPendingJob(WeatherAlerts.JOB)?.isPersisted==true){"Weather job"};WeatherAlerts.enable(a,false);check(jobs.getPendingJob(WeatherAlerts.JOB)==null){"Weather job still active"}
            val sample=SignalSample(System.currentTimeMillis(),"Pod","4G LTE","Exemplu","B3 • 1800 MHz",-90,-10,12,"celula 1",null,null);val pdf=SignalSurvey.pdf(SignalSurvey.report(List(400){sample.copy(place="Loc ${it%60}")},SignalSurvey.Header("Telefon","SIM","Rețea","","",false),System.currentTimeMillis()));check(String(pdf,0,5,Charsets.US_ASCII)=="%PDF-"&&pdf.size>3000){"PDF ${pdf.size}"}
            click("nav:Acasă");click("module:APRS");click("aprs:tab:Setări");click("aprs:use:1");shows("aprs:use:text","Bluetooth");shows("aprs:use:go","Radtel");click("aprs:use:0");shows("aprs:use:text","Nu se emite nimic");check(!AprsTrackerState.active)
            // v0.59: packets of the receiver appear in the APRS page; without a HackRF nothing can be sent and nothing starts.
            click("aprs:use:3");shows("aprs:use:text","144,800");shows("aprs:use:go","Ascultă APRS");click("aprs:use:go");check(!SdrPlayback.snapshot.active)
            SdrAprs.add(AprsProtocol.encode(AprsPacket("N7TEST-5","APZRIO",emptyList(),"!4400.00N/02800.00E>proba SDR")));waitFor("SDR packet"){AprsStore.book.stations.values.any{it.packet.source=="N7TEST-5"&&it.source=="RF"}};click("aprs:use:0");runOnMainSync{AprsStore.clear()}
            a.getSharedPreferences("aprs_settings",0).edit().clear().commit()
            click("nav:Acasă");click("module:APRS")
            // The guided setup opens first and leaves at a touch of any tab; only the chosen tab is visible.
            fun seen(tag:String)=find(viewRoot()){it.tag==tag}?.isShown==true
            runOnMainSync{check(seen("aprs:setup:next")&&!seen("aprs:map")||a.resources.configuration.screenWidthDp>a.resources.configuration.screenHeightDp){"Guided setup"}}
            for((t,inside) in listOf("Mesaje" to "aprs:to","Agendă" to "aprs:find:call","Setări" to "aprs:set:me","Stații" to "aprs:list","Hartă" to "aprs:link")){click("aprs:tab:$t");runOnMainSync{check(seen(inside)&&!seen("aprs:setup:next")&&find(viewRoot()){it.tag=="aprs:tab:$t"}!!.isSelected){"APRS tab $t"}}}
            // The built-in map is ready without internet; shortcuts, callsign book and search.
            waitFor("built-in map"){BaseMap.data!=null}
            click("aprs:tab:Agendă");set("aprs:find:call","N0CALL");AprsBuddies.save(a,listOf(AprsBuddy("N0CALL","Smoke",true)))
            var sheet:android.app.AlertDialog?=null;runOnMainSync{sheet=CallLookup(a).open("N0CALL")};waitForIdleSync();runOnMainSync{val v=sheet!!.window!!.decorView;check((find(v){it.tag=="call:follow"} as TextView).text=="Nu mai urmări"){"Followed callsign"};sheet!!.dismiss()}
            // A link from aprs.fi follows its station and takes the length of the track; a callsign without a number lists every station.
            runOnMainSync{sheet=CallLookup(a).open("https://aprs.fi/#!call=a%2FN1CALL-7&timerange=3600&tail=3600")};waitForIdleSync()
            runOnMainSync{val v=sheet!!.window!!.decorView;check((find(v){it.tag=="call:follow"} as TextView).text=="Nu mai urmări"&&AprsTrack.hours(a)==1&&AprsBuddies.load(a).single{it.call=="N1CALL-7"}.follow){"Link from aprs.fi"};sheet!!.dismiss()
                check(CallLookup(a).open("https://aprs.fi/page/api")==null){"Link without a station"};AprsTrack.keepHours(a,AprsTrack.USUAL);AprsBuddies.save(a,listOf(AprsBuddy("N0CALL","Smoke",true)))
                val box=android.widget.LinearLayout(a).apply{orientation=android.widget.LinearLayout.VERTICAL};var asked="";val net=CallNetView(a,PanelUi(a),box,"N0CALL",{},{}){asked=it};val t=System.currentTimeMillis()
                net.places(box,listOf("N0CALL-7","N0CALL").mapIndexed{i,n->CallNet.Place(n,45.0+i,25.0,t-i*60_000L,null,null,"","/>","")});find(box){it.tag=="call:station:N0CALL-7"}!!.performClick()
                check(asked=="N0CALL-7"&&find(box){it.tag=="call:station:N0CALL"}!=null){"Stations of a callsign: $asked"};net.close()}
            click("aprs:tab:Mesaje");set("aprs:to","N0CALL");shows("aprs:to:state","neauzit")
            // A received message: counted on the tab, read when its conversation opens; the counter follows the text; nothing is sent without a callsign.
            val talkAt=System.currentTimeMillis()+1000;runOnMainSync{AprsStore.book.add(AprsPacket("N0CALL","APRS",emptyList(),":N1CALL-9 :Salut{7"),false,talkAt,"N1CALL-9");AprsStore.book.add(AprsPacket("N0CALL","APRS",emptyList(),"!4427.00N/02833.00E>Test"),false,System.currentTimeMillis(),null)}
            waitFor("unread message"){(find(viewRoot()){it.tag=="aprs:badge:Mesaje"} as TextView).let{it.isShown&&it.text.toString()=="1"}}
            Thread.sleep(1200);click("aprs:talk:N0CALL");runOnMainSync{check(seen("aprs:talk:text")&&!seen("aprs:badge:Mesaje")){"Conversation"}};shows("aprs:talk:name","N0CALL")
            set("aprs:talk:text","Mulțumesc");shows("aprs:talk:count","9/67");back();runOnMainSync{check(seen("aprs:to")&&!seen("aprs:talk:text")){"Back to the conversations"}}
            // A station of the list opens its card next to the map.
            click("aprs:tab:Stații");waitFor("station in the list"){find(viewRoot()){it.tag=="aprs:station:N0CALL"}?.isShown==true};click("aprs:station:N0CALL");waitFor("station card"){seen("aprs:sheet:write")&&seen("aprs:map")};shows("aprs:sheet:name","N0CALL")
            click("aprs:sheet:close");runOnMainSync{check(seen("aprs:link")&&!seen("aprs:sheet:write")){"Station card still open"};AprsStore.clear()}
            click("aprs:setup")
            // Guided setup: refuses an example callsign, saves only at the end, starts nothing.
            val aprsPrefs=a.getSharedPreferences("aprs_settings",0);check(aprsPrefs.getString("call","").isNullOrBlank()){"APRS callsign already set"}
            click("aprs:setup:next");set("aprs:setup:call","N0CALL");click("aprs:setup:next");shows("aprs:setup:note","exemplu")
            set("aprs:setup:call","N1CALL");click("aprs:setup:next");click("aprs:setup:next");set("aprs:setup:place","KN34AB");click("aprs:setup:next");shows("aprs:setup:summary","N1CALL-9")
            check(aprsPrefs.getString("call","").isNullOrBlank()){"Setup saved too early"};click("aprs:setup:next")
            check(aprsPrefs.getString("call","")=="N1CALL-9"&&aprsPrefs.getString("path","")=="WIDE1-1,WIDE2-1"&&!AprsTrackerState.active){"Setup result: ${aprsPrefs.all.keys}"}
            check(aprsPrefs.getInt("use",-1)>=1&&aprsPrefs.getInt("trackerWay",-1)==AprsRoute.RADIO){"Setup left the old way"}
            // ISS card: without a satellite list it says so; the profile changes only the path.
            for(i in 0 until 40){var ready=false;runOnMainSync{ready=(find(viewRoot()){it.tag=="aprs:iss:next"} as TextView).text.contains("lista de sateliți")};if(ready)break;Thread.sleep(250)}
            // Passcode vault on the real Android Keystore, two-sided tracker choice, AMSAT reports with or without internet.
            val vault=AprsPasscode(a);check(vault.keep("N0CALL-7","12345")&&vault.load("N0CALL-9")=="12345"&&vault.load("N1CALL")==null){"Passcode vault"}
            check(a.getSharedPreferences("aprs-secret",0).all.values.none{"12345" in it.toString()}){"Passcode is readable"};vault.forget();check(!vault.kept("N0CALL"))
            runOnMainSync{check((find(viewRoot()){it.tag=="aprs:tracker:way"} as android.widget.Spinner).count==3){"Tracker ways"};check(!vault.kept("N1CALL")&&a.getSharedPreferences("aprs-secret",0).all.isEmpty()){"Passcode kept before it was given"}}
            waitFor("ISS reports neither shown nor explained"){(find(viewRoot()){it.tag=="aprs:iss:status"} as TextView).text.let{"APRS 437,825" in it||"nu pot fi citite" in it}}
            shows("aprs:iss:next","lista de sateliți");click("aprs:iss:uhf");check(aprsPrefs.getString("path","")=="ARISS"){"ISS profile"}
            click("nav:Acasă");aprsPrefs.edit().clear().commit();click("module:APRS")
            // Nothing recorded yet: export must explain it instead of opening a file picker over the test.
            runOnMainSync{AprsStore.clear()};click("aprs:tab:Setări");click("aprs:set:more");runOnMainSync{check(seen("aprs:gpx")){"APRS export hidden"}};click("aprs:gpx");click("aprs:csv")
            val gpxFile=java.io.File(a.cacheDir,"smoke.gpx");runOnMainSync{AprsStore.book.move(45.0,25.0,5f,System.currentTimeMillis()-60_000);AprsStore.book.move(45.1,25.0,5f,System.currentTimeMillis());AprsExport.save(a,AprsExport.GPX,android.net.Uri.fromFile(gpxFile));AprsStore.clear()}
            for(i in 0 until 40){if(gpxFile.exists()&&gpxFile.readText().endsWith("</gpx>\n"))break;Thread.sleep(100)};check(gpxFile.readText().split("<trkpt").size==3){"GPX export is incomplete"};gpxFile.delete()
            // Radio weather sensors: heard first, shown among the readings only after the user's choice; the preset does not start reception.
            WeatherChoice.radio(SensorFrame("Smoke",7,1,true,true,20.5,50.0),System.currentTimeMillis())
            click("nav:Acasă");click("module:Meteo");
            // No built-in place: the page asks for the phone's position or a town.
            shows("met:place","Prognoza din locul tău");shows("met:go","Folosește poziția mea");check(MetPlace.read(MetPlace.prefs(a))==null){"Built-in forecast place"}
            // v0.60: the background update needs the agreement for MET, runs every 30 minutes and ends with it.
            run{val s=a.getSystemService(android.app.job.JobScheduler::class.java);val p=MetPlace.prefs(a);WeatherUpdates.enable(a,true);check(s.getPendingJob(WeatherUpdates.JOB)==null){"Background forecast without agreement"}
                p.edit().putBoolean("accepted",true).putBoolean("gpsOk",true).commit();WeatherUpdates.keep(a);check(s.getPendingJob(WeatherUpdates.JOB)?.let{it.isPersisted&&it.intervalMillis==1_800_000L}==true){"Background forecast job"}
                WeatherUpdates.enable(a,false);check(s.getPendingJob(WeatherUpdates.JOB)==null){"Background forecast still scheduled"};p.edit().clear().commit()}
            MetPlace.prefs(a).edit().putBoolean("auto",false).putString("name","Anchorage").putString("lat","61.22").putString("lon","-149.90").commit();check(MetPlace.read(MetPlace.prefs(a))?.name=="Anchorage");MetPlace.prefs(a).edit().clear().commit()
            waitFor("radio sensor heard"){find(viewRoot()){it is TextView&&it.text.toString()=="Smoke / 7 / canal 1"}!=null}
            check(WeatherData.latest().none{it.source=="Radio"}){"Radio sensor used without a choice"}
            runOnMainSync{check((find(viewRoot()){it is android.widget.Button&&it.text.toString()=="Este al meu"}?:error("Missing sensor choice")).performClick())};waitForIdleSync()
            check(WeatherChoice.isMine("Smoke / 7 / canal 1"));WeatherChoice.setMine("Smoke / 7 / canal 1",false)
            click("weather-868");runOnMainSync{assertHealthy();check(sdrShows("868.3")){"Sensor preset frequency"};check(!SdrPlayback.snapshot.active)}
            // FT8: the native library must find a station 18 dB weaker and 30 Hz beside a strong one; a single pass misses it.
            run{val strong=Ft8Encoder.audio("CQ DL1ABC JO62",false,1000.0);val weak=Ft8Encoder.audio("YO4XYZ PA3ABC JO21",false,1030.0);val noise=java.util.Random(1)
                val slot=ShortArray(720000){i->val k=i-24000;(12000*(strong.getOrElse(k){0f})+1500*(weak.getOrElse(k){0f})+500*noise.nextGaussian()).toInt().coerceIn(-32768,32767).toShort()}
                val began=System.currentTimeMillis();val text=NativeFt8.decode(slot,false,0.0){_,_->};android.util.Log.i("RadioIoT-smoke","FT8 slot in ${System.currentTimeMillis()-began} ms")
                val got=text.lines().mapNotNull{DigiStore.parse(it,"FT8",System.currentTimeMillis(),14_074_000L)};check(got.map{it.from}.toSet()==setOf("DL1ABC","PA3ABC")){"FT8 passes: $text"};got.forEach{DigiStore.add(it)}}
            targetContext.getSharedPreferences("radio_iot",0).edit().putInt("digiMode",0).putInt("digiSort",0).commit()
            click("nav:Acasă");click("module:FT8, WSPR și CW");runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString()=="DL1ABC  CQ"}!=null){"FT8 station list"}}
            click("digi:CW");runOnMainSync{check(find(viewRoot()){it.tag=="digi:cw"}!=null){"CW text"}};waitForIdleSync()
            runOnMainSync{check((find(viewRoot()){it.tag=="digi:band:28060000"}?.height?:0)>30*a.resources.displayMetrics.density){"The last, incomplete button row is hidden"}};click("digi:view:channel");click("digi:view:band");click("digi:band:14060000")
            runOnMainSync{assertHealthy();check(sdrShows("14.06")){"CW preset frequency"};check(!SdrPlayback.snapshot.active);DigiStore.clear()}
            // Ships: a stored bulletin is listed, a finished chart is saved, moved and shown; the presets only prepare the receiver.
            NavStore.clear();click("nav:Acasă");click("module:NAVTEX și hărți meteo");click("marine:mode:0");NavStore.add(NavMessage(System.currentTimeMillis(),518_000,"J","B","07","GALE WARNING",true))
            waitFor("NAVTEX message"){find(viewRoot()){it.tag=="nav:msg:0"}!=null};shows("marine:status","Receptorul este oprit");click("nav:clear");runOnMainSync{check(find(viewRoot()){it.tag=="nav:empty"}!=null){"Bulletins were not deleted"}}
            click("marine:mode:1");run{val before=Library.items(targetContext).map{it.file}.toSet();FaxStore.open(targetContext);val f=FaxImage(1810,120,576);repeat(80){y->f.line(ByteArray(1810){x->(if(x<450)0 else 255).toByte()})};f.whole=true;FaxStore.done(f,7_880_000)
                var made:java.io.File?=null;waitFor("Chart file"){made=Library.items(targetContext).map{it.file}.firstOrNull{it !in before&&it.length()>0};made!=null};Thread.sleep(300);fun left()=android.graphics.BitmapFactory.decodeFile(made!!.path)?.let{b->b.width==1810&&b.getPixel(400,10) and 255==255}
                check(left()==false){"Chart was not saved"};click("fax:left");click("fax:left");waitFor("Moved chart"){left()==true};made!!.delete()}
            click("fax:tune:7880000");runOnMainSync{assertHealthy();check(sdrShows("7.88")){"Chart preset frequency"};check(!SdrPlayback.snapshot.active)}
            // Firmware: a file is recognised and compared with a device that answered; the card has nothing that writes.
            run{val f=java.io.File(targetContext.cacheDir,"smoke.uf2");val b=java.nio.ByteBuffer.allocate(512).order(java.nio.ByteOrder.LITTLE_ENDIAN);for((at,v) in listOf(0 to 0x0a324655L,4 to 0x9e5d5157L,8 to 0x2000L,12 to 0x26000L,16 to 256L,24 to 1L,28 to 0xada52840L,508 to 0x0ab16f30L))b.putInt(at,v.toInt());f.writeBytes(b.array())
                FirmwareKnown.clear();FirmwareKnown.keep("smoke",FirmwareSeen("Heltec V3","ESP32-S3","1.0","test"));click("nav:Acasă");click("module:Firmware")
                runOnMainSync{val p=a.javaClass.getDeclaredField("firmwareIdent").let{x->x.isAccessible=true;x.get(a)} as FirmwareIdentPanel;p.fileResult(android.app.Activity.RESULT_OK,Intent().setData(android.net.Uri.fromFile(f)))}
                waitFor("Firmware file"){find(viewRoot()){it.tag=="fw:title"}!=null};shows("fw:title","UF2");shows("fw:fit:0","Nu se potrivește");runOnMainSync(::assertHealthy);FirmwareKnown.clear();f.delete()}
            // Codes: a code made by the application is read back from its picture; the scanner opens and closes with or without a camera.
            click("nav:Acasă");click("module:Coduri QR");set("code:text","https://example.org/etichetă");click("code:make")
            waitFor("code picture"){windows().any{w->find(w){it.tag=="code:image"&&it.isShown}!=null}}
            runOnMainSync{val v=windows().firstNotNullOf{w->find(w){it.tag=="code:image"}} as android.widget.ImageView;val b=(v.drawable as android.graphics.drawable.BitmapDrawable).bitmap;val p=IntArray(b.width*b.height);b.getPixels(p,0,b.width,0,0,b.width,b.height)
                check(Codes.picture(p,b.width,b.height)?.text=="https://example.org/etichetă"){"Code read back"}}
            sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            if(android.os.Build.VERSION.SDK_INT>=28){uiAutomation.grantRuntimePermission(a.packageName,android.Manifest.permission.CAMERA)
                click("code:scan");waitFor("scanner or picture chooser"){CodeScanner.view!=null||!a.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY)}
                Thread.sleep(2500);runOnMainSync{CodeScanner.close();assertHealthy()};waitFor("scanner closed"){CodeScanner.view==null}}
            // Receiver diagnostics: the page works without a receiver, explains an old chip and shows a stored result. No USB device is opened.
            runOnMainSync{val codes=listOf(HardwareReport.OUT,CodeScanner.PICTURE,SignalSurvey.PDF,SignalSurvey.CSV,SdrDiagPanel.REPORT,SdrDiagPanel.EEPROM,SondeExport.GPX,AprsExport.GPX,AprsExport.CSV,EmPanel.NET_OUT,BackupPanel.OUT,BackupPanel.IN,SatPanel.IMPORT,TxPanel.IMAGE,TxPanel.WAV,HamToolsPanel.ADIF_IN,HamToolsPanel.ADIF_OUT,AudioDecoderPanel.WAV,AudioDecoderPanel.PNG,IdentityDatabasePanel.IMPORT)
                check(codes.toSet().size==codes.size){"Two pages wait for files with the same request code"};check(RtlNativeRx.available){"Native RTL library"}}
            // Plugging in a known receiver is announced on any page; an unknown device and the page itself stay silent.
            click("nav:Acasă");runOnMainSync{val main=a as MainActivity
                check(main.offerDiagnostic(0x0ccd,0x00d7,"")?.isShowing==true){"Receiver announcement"};main.offerDiagnostic(0x0ccd,0x00d7,"")!!.dismiss()
                check(main.offerDiagnostic(0x046d,0xc31c,"Keyboard")==null){"Announcement for an unknown device"}}
            click("module:Diagnostic SDR");runOnMainSync{check((a as MainActivity).offerDiagnostic(0x0ccd,0x00d7,"")==null){"Announcement over the page"}}
            click("nav:Acasă");click("module:Diagnostic SDR");click("sdrdiag:chip:0");runOnMainSync{check((find(viewRoot()){it.tag=="sdrdiag:manual"} as? android.view.ViewGroup)?.childCount?:0>5){"Old chip explanation"};(find(viewRoot()){it.tag=="sdrdiag:model"} as android.widget.Spinner).let{s->s.setSelection((0 until s.count).first{i->s.getItemAtPosition(i).toString().startsWith("Hauppauge WinTV 133559")})}};waitForIdleSync()
            runOnMainSync{check(find(viewRoot()){it is TextView&&"MSi001" in it.text}!=null){"Model explanation"}
                SdrDiag.result=SdrMeasure(SdrCatalog.find(0x0bda,0x2838)!!,"0bda:2838","Realtek","RTL2838UHIDIR","00000001",3,Eeprom(ByteArray(256){-1}),true,true,listOf(100.0 to 2),stream=SdrMeasure.Stream(24_000_000,0,5000,2_400_000))}
            click("nav:Acasă");click("module:Diagnostic SDR");runOnMainSync{check(find(viewRoot()){it.tag=="sdrdiag:result"&&it.isShown}!=null){"Diagnosis result"};check(find(viewRoot()){it.tag=="sdrdiag:report"}!=null);SdrDiag.result=null;assertHealthy()}
            // USB Analyzer: opens without a device; a disk kept in memory shows its partition and the typed confirmation. Nothing real is written.
            click("nav:Acasă");click("module:USB Analyzer");runOnMainSync{check(find(viewRoot()){it.tag=="usb:title"}!=null){"USB page"};assertHealthy()}
            // Remembering devices is off until asked for, and the part that Android looks for follows the switch.
            // A check box changes on a click but reports it as not handled, so its state is what is checked.
            fun tick(){runOnMainSync{(find(viewRoot()){it.tag=="usb:remember"}?:error("USB remember missing")).performClick()};waitForIdleSync()}
            check(!UsbAccess.remembers(targetContext)){"USB remember must start off"};click("usb:tab0");tick();check(UsbAccess.remembers(targetContext)&&targetContext.packageManager.queryIntentActivities(android.content.Intent(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED),android.content.pm.PackageManager.GET_META_DATA).any{it.activityInfo.packageName==targetContext.packageName&&it.activityInfo.loadXmlMetaData(targetContext.packageManager,android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED)!=null}){"USB remember part"};tick();check(!UsbAccess.remembers(targetContext))
            runOnMainSync{assertHealthy()};check(DiskJob.settle(60)){"Pending writes cannot be finished by the application"};click("usb:tab2");click("usb:tab1");runOnMainSync{check(find(viewRoot()){it.tag=="disk:list"}!=null){"External disks"}
                val disk=object:Blocks(){override val block=512;override val count=2_000_000L;val mem=HashMap<Long,ByteArray>();override fun read(lba:Long,n:Int)=ByteArray(n*512).also{o->for(i in 0 until n)mem[lba+i]?.copyInto(o,i*512)};override fun write(lba:Long,data:ByteArray){for(i in 0 until data.size/512)mem[lba+i]=data.copyOfRange(i*512,i*512+512)}}
                for(k in DiskFormat.Kind.entries)DiskFormat.run(disk,k,"Probă",1);val map=DiskReader.map(disk);val p=map.parts.single();check(p.fs==FsKind.EXFAT&&p.label=="Probă"){"Formatted on Android: ${p.fs} ${p.label}"}
                DiskJob.preview(UsbDisk.Slot(0,"Test disk",true,512,disk.count,false,0,""),map,mapOf(1 to VolumeChecker.check(disk.part(p.start,p.count),p.fs)),emptyList())}
            waitForIdleSync();runOnMainSync{for(t in listOf("disk:open","disk:part","disk:erase","disk:quick","disk:eject","disk:release"))check(find(viewRoot()){it.tag==t}!=null){t}};click("disk:format");waitFor("Typed confirmation before formatting"){windows().any{w->find(w){it.tag=="disk:confirm"}!=null}}
            runOnMainSync{val w=windows().first{w->find(w){it.tag=="disk:confirm"}!=null};find(w){it.id==android.R.id.button2}!!.performClick();check(!DiskJob.running)};waitForIdleSync()
            click("disk:release");runOnMainSync{check(find(viewRoot()){it.tag=="disk:list"}!=null){"Disk given back"};assertHealthy()}
            // A long reading goes on from another page, in its own service, and its result waits on the page. No disk is used.
            val reading=java.util.concurrent.atomic.AtomicBoolean(true);runOnMainSync{DiskJob.rehearse(a){reading.get()}}
            waitFor("Disk task in the background"){DiskJob.background};click("nav:Acasă");Thread.sleep(500);check(DiskJob.background&&DiskJob.leaving){"Disk task stopped with its page"}
            reading.set(false);waitFor("Disk task ended"){!DiskJob.running&&DiskService.instance==null};click("module:USB Analyzer");click("usb:tab1");runOnMainSync{check(find(viewRoot()){it.tag=="disk:kept"}!=null){"Kept disk result"};assertHealthy()}
            // Board check: every family opens, a stored network report is shown and the SSH algorithms used on Android exist. Nothing is contacted.
            click("usb:tab3");for(f in listOf("ORANGE","ESP","PICO","OTHER","RASPBERRY")){click("board:family:$f");waitForIdleSync();runOnMainSync{check(find(viewRoot()){it.tag=="board:wait"}!=null){"Waiting for a board: $f"};assertHealthy()}}
            click("board:identify");waitForIdleSync();runOnMainSync{check(find(viewRoot()){it is android.widget.TextView&&it.text.contains("RESET")}!=null){"Nothing on USB is explained"};assertHealthy()}
            runOnMainSync{check(find(viewRoot()){it.tag=="board:password"}!=null&&find(viewRoot()){it.tag=="board:check"}!=null){"Network test"}}
            // The SSH client starts a real handshake with a local socket; its offer must contain algorithms every current OpenSSH accepts.
            java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use{server->val offer=java.util.concurrent.CompletableFuture<String>()
                Thread{runCatching{server.accept().use{c->c.soTimeout=10_000;c.getOutputStream().write("SSH-2.0-Smoke\r\n".toByteArray());c.getOutputStream().flush();val got=java.io.ByteArrayOutputStream();val b=ByteArray(4096)
                    while("hmac-sha2-256" !in got.toString("ISO-8859-1")){val n=c.getInputStream().read(b);if(n<0)break;got.write(b,0,n)};got.toString("ISO-8859-1")}}.onSuccess{offer.complete(it)}.onFailure{offer.completeExceptionally(it)}}.start()
                val end=runCatching{BoardSsh("127.0.0.1",server.localPort,"smoke","smoke".toByteArray(),null).run("true",5)};check(end.isFailure){"SSH without a server"}
                val text=offer.get(15,java.util.concurrent.TimeUnit.SECONDS);for(k in listOf("ecdh-sha2-nistp256","ecdsa-sha2-nistp256","rsa-sha2-512","aes128-ctr","hmac-sha2-256"))check(k in text){"SSH offer without $k: ${end.exceptionOrNull()}"};check("smoke" !in text){"Password before the board was accepted"}}
            // Radiosonde: a stored track is listed and drawn; the preset only prepares the receiver.
            runOnMainSync{for(i in 0..8)SondeStore.record(SondeFrame("SMOKE123",i,lat=45.0+i*.01,lon=26.0,alt=9000.0+i*100),System.currentTimeMillis()-60_000+i*5000,402_700_000L)}
            click("nav:Acasă");click("module:Radiosonde");runOnMainSync{check(find(viewRoot()){it.tag=="sonde:SMOKE123"}!=null){"Radiosonde card"};check(find(viewRoot()){it is AprsMapView&&it.isShown}!=null){"Radiosonde map"};SondeStore.clear(a)}
            // A falling sonde gets a landing estimate and can be exported.
            runOnMainSync{for(i in 0..40)SondeStore.record(SondeFrame("SMOKEDFM",i,lat=45.0+i*.001,lon=26.0+i*.001,alt=9000.0-i*60,type="DFM-09"),System.currentTimeMillis()-205_000+i*5000,402_700_000L)}
            click("nav:Acasă");click("module:Radiosonde");runOnMainSync{val c=find(viewRoot()){it.tag=="sonde:SMOKEDFM"}?:error("DFM card");check(c.findViewWithTag<View>("sonde:land:SMOKEDFM")!=null){"Landing estimate"};SondeStore.clear(a)}
            click("sonde:prepare");runOnMainSync{assertHealthy();check(sdrShows("402.7")){"Radiosonde preset frequency"};check(!SdrPlayback.snapshot.active)}
            click("nav:Acasă");click("module:Diagnostice")
            runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString().contains("| NAV |")}!=null){"Event log content is not shown"}}
            runOnMainSync{val c=find(viewRoot()){it.tag=="log:copy"}!!;val first=IntArray(2);c.getLocationOnScreen(first);val p=IntArray(2);find(viewRoot()){it.tag=="log:check:Scriere fișiere"}?.getLocationOnScreen(p);check(p[1]==0||first[1]<p[1]){"The copy button is not first"}}
            click("log:copy")
            runOnMainSync{check(find(viewRoot()){it.tag=="log:clear"}?.isShown==true){"Clear button missing"}}
            // Beta log: a failure shown on the screen, the owner's words and a frozen screen must all be found again in the report.
            waitFor("Phone check did not finish"){find(viewRoot()){it.tag=="log:check:Scriere fișiere"}?.let{(it as TextView).text.startsWith("✓")}==true}
            // A turn of the screen keeps the page: the same field, its text and the connection made on it.
            run{val me=Any();var on=true;click("nav:Acasă");click("module:MQTT");fun host()=find(viewRoot()){it is android.widget.EditText&&it.hint?.toString()=="IP / nume broker"} as android.widget.EditText?
                val field=host()!!;val tall=a.resources.configuration.let{it.screenHeightDp>it.screenWidthDp};fun isTall()=a.resources.configuration.let{it.screenHeightDp>it.screenWidthDp}
                runOnMainSync{field.setText("broker.proba");LinkBook.put(me,Link("turn","Probă","MQTT",{""},{on},{on=false},null))}
                try{for(r in listOf(android.app.UiAutomation.ROTATION_FREEZE_90,android.app.UiAutomation.ROTATION_FREEZE_0)){val want=if(r==android.app.UiAutomation.ROTATION_FREEZE_90)!tall else tall
                    uiAutomation.setRotation(r);waitFor("Screen did not turn"){isTall()==want};waitForIdleSync()
                    runOnMainSync{assertHealthy();check(host()===field&&field.text.toString()=="broker.proba"){"The page was lost when the screen turned"};check(find(viewRoot()){it.tag=="nav:Acasă"}!=null){"Menu missing after the turn"}}}
                }finally{uiAutomation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE);runOnMainSync{LinkBook.drop(me)}}
                waitForIdleSync();click("nav:Acasă");click("module:Diagnostice")}
            // The window of an opened Fold: menu at the bottom, cards side by side, every page opens; then the owner's own choice.
            if(a.resources.configuration.screenWidthDp==1280){
                fun size(w:Int,h:Int){uiAutomation.executeShellCommand("wm size ${w}x$h").use{android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()};waitFor("Window did not become $w dp"){a.resources.configuration.screenWidthDp==w};waitForIdleSync()}
                fun columns()=run{var n=0;runOnMainSync{val x=HashSet<Int>();fun walk(v:android.view.View){if(v is CardLayout&&v.isShown){val p=IntArray(2);v.getLocationOnScreen(p);x+=p[0]} else if(v is android.view.ViewGroup)for(i in 0 until v.childCount)walk(v.getChildAt(i))};walk(viewRoot());n=x.size};n}
                try{size(690,829);runOnMainSync{check(find(viewRoot()){it.tag=="action:sidebar"}==null){"Side menu on a Fold"}}
                    for(m in modules){click("nav:Acasă");click("module:$m")}
                    click("nav:Acasă");click("module:MQTT");check(columns()==2){"Columns on a Fold: ${columns()}"}
                    click("nav:Setări");click("layout:phone");click("nav:Acasă");click("module:MQTT");check(columns()==1){"Phone layout not applied"}
                    click("nav:Setări");click("layout:desktop");runOnMainSync{check(find(viewRoot()){it.tag=="action:sidebar"}!=null){"Desktop layout not applied"}};click("layout:auto")
                }finally{homePrefs.edit().remove("layoutChoice").remove("layoutChoiceDesktop").commit();size(1280,800)}
                click("nav:Acasă");click("module:Diagnostice")}
            // v0.74: a module beside the page. It stays while the page changes, hides when it is the page itself, and never appears on a phone.
            if(a.resources.configuration.screenWidthDp==1280)try{
                fun part(tag:String)=find(viewRoot()){it.tag==tag}
                fun name()=(part("side:name") as? TextView)?.text?.toString()
                fun menu(tag:String){click("action:side");waitFor("Workspace window"){windows().any{w->find(w){it.tag==tag}!=null}};runOnMainSync{windows().firstNotNullOf{w->find(w){it.tag==tag}}.performClick()};waitForIdleSync()}
                click("nav:Acasă");click("module:Meteo");runOnMainSync{check(part("side:pane")==null){"Side module without being asked for"}}
                val page=run{var v:android.view.View?=null;runOnMainSync{v=find(viewRoot()){it is CardLayout}};v!!}
                menu("side:pick:MQTT");runOnMainSync{check(name()=="MQTT"&&page.isAttachedToWindow){"Side module or page lost"}}
                val pane=run{var v:android.view.View?=null;runOnMainSync{v=part("side:pane")};v!!}
                fun box()=part("side:box")!!.layoutParams.width
                click("nav:Acasă");click("module:Consolă TCP");runOnMainSync{check(part("side:pane")===pane){"Side module made again"}}
                // The module follows the pointer, and stops where the page or the module itself would become too narrow.
                fun drag(by:Float)=run{var w=0;runOnMainSync{val g=part("side:grip")!!;val t=android.os.SystemClock.uptimeMillis();fun move(act:Int,x:Float){val e=android.view.MotionEvent.obtain(t,t,act,x,300f,0);g.dispatchTouchEvent(e);e.recycle()};move(0,600f);move(2,600f+by);move(1,600f+by);w=box()};w}
                val first=run{var w=0;runOnMainSync{w=box()};w};val less=drag(40f);check(less==first-40){"Width $first -> $less"}
                val least=drag(500f);check(least==SideLayout.SIDE){"Narrowest module: $least"};val most=drag(-500f)
                check(most>first&&most==SideLayout.limit(986,2000)){"Widest module: $most"}
                click("nav:Acasă");click("module:MQTT");runOnMainSync{check(part("side:pane")==null){"The same module twice"}};click("nav:Acasă");runOnMainSync{check(name()=="MQTT"){"Side module does not come back"}}
                // Tabs: another module comes in front, the first one waits as it was; closing the front one brings its neighbour.
                menu("side:pick:Consolă TCP");runOnMainSync{check(name()=="Consolă TCP"&&part("side:tab:MQTT")!=null){"Tabs: ${name()}"}};val behind=run{var v:android.view.View?=null;click("side:tab:MQTT");runOnMainSync{v=part("side:pane")};v!!}
                click("side:tab:Consolă TCP");click("side:tab:MQTT");runOnMainSync{check(name()=="MQTT"&&part("side:pane")===behind){"A waiting module was made again"}};click("side:shut");runOnMainSync{check(name()=="Consolă TCP"&&part("side:tab:MQTT")==null){"Tab not closed: ${name()}"}}
                // Full screen keeps the page and the module; Back returns to the usual window first.
                click("module:Meteo");val whole=run{var v:android.view.View?=null;runOnMainSync{v=find(viewRoot()){it is CardLayout}};v!!};click("action:full");runOnMainSync{check(part("nav:Setări")==null&&part("action:sidebar")==null&&whole.isAttachedToWindow&&name()=="Consolă TCP"){"Full screen"}}
                runOnMainSync{@Suppress("DEPRECATION")a.onBackPressed()};waitForIdleSync();runOnMainSync{check(part("nav:Setări")!=null&&whole.isAttachedToWindow){"Back did not leave full screen in the same page"}};click("nav:Acasă")
                for(w in SideLayout.workspaces){menu("side:space:${w.id}");runOnMainSync{assertHealthy();check(name()==w.side&&w.sides.drop(1).all{part("side:tab:$it")!=null}){"Workspace ${w.id}: ${name()}"}}}
                // A key chosen by the owner opens a module; the usual one that lost its key no longer answers. The list is shown and closes.
                fun ctrl(code:Int,shift:Int=0)=run{var r=false;runOnMainSync{r=a.onKeyShortcut(code,android.view.KeyEvent(0,0,0,code,0,android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON or shift))};waitForIdleSync();r}
                try{runOnMainSync{a.onKeyDown(android.view.KeyEvent.KEYCODE_F1,android.view.KeyEvent(0,android.view.KeyEvent.KEYCODE_F1))};waitFor("Key list"){windows().any{w->find(w){it.tag=="keys:search"}!=null}}
                    runOnMainSync{windows().firstNotNullOf{w->find(w){it.tag=="keys:side"}}.performClick()};waitFor("Key question"){windows().any{w->find(w){it.tag=="keys:note"}!=null}}
                    val t=android.os.SystemClock.uptimeMillis();runOnMainSync{windows().first{w->find(w){it.tag=="keys:note"}!=null}.dispatchKeyEvent(android.view.KeyEvent(t,t,0,android.view.KeyEvent.KEYCODE_K,0,android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_CTRL_LEFT_ON))}
                    waitFor("New key not kept"){homePrefs.getString(Shortcuts.PREF,null)=="side=${android.view.KeyEvent.KEYCODE_K}"}
                    val shown=part("side:pane")!=null;check(ctrl(android.view.KeyEvent.KEYCODE_K)){"New key not used"};runOnMainSync{check((part("side:pane")!=null)!=shown){"New key did nothing"}};check(!ctrl(android.view.KeyEvent.KEYCODE_D)){"Old key still used"};ctrl(android.view.KeyEvent.KEYCODE_K)
                    // Its own button, not the Back key: after the question closes, the focus may still be on its way to this window.
                    runOnMainSync{windows().first{w->find(w){it.tag=="keys:list"}!=null}.findViewById<android.view.View>(android.R.id.button1).performClick()};waitFor("Key list not closed"){windows().none{w->find(w){it.tag=="keys:list"}!=null}}
                }finally{homePrefs.edit().remove(Shortcuts.PREF).commit()}
                // APRS beside a page shows what the receiver heard while the APRS page is closed, and opens that page at the station.
                click("side:close");click("nav:Acasă");click("module:Meteo");menu("side:pick:APRS")
                val heard=AprsPacket("N0CALL-11","APRS",emptyList(),"!4430.00N/02606.00E>proba")
                try{runOnMainSync{SdrAprs.store(a,SdrAprs.add(AprsProtocol.encode(heard))!!)};waitFor("Station from the receiver missing beside the page"){part("watch:heard:N0CALL-11")!=null}
                    for(m in listOf("Hartă radio","Mesh","MeshCore Companion")){menu("side:pick:$m");runOnMainSync{assertHealthy();check(name()==m&&part("side:pane").let{v->find(v!!){it is TextView&&it.text.toString().contains("nu a putut fi afișat")}==null}){"Side module $m: ${name()}"}}}
                    runOnMainSync{check(MeshHub.visible&&MeshHub.slots.none{it.busy}&&!SdrPlayback.snapshot.active){"A side module started something by itself"}}
                    click("side:tab:APRS");runOnMainSync{check(!MeshHub.visible){"Hidden nodes counted as visible"}};click("watch:heard:N0CALL-11")
                    runOnMainSync{assertHealthy();check(name()!="APRS"&&find(viewRoot()){it.tag=="watch:state"}==null){"APRS both as page and beside it"}}
                }finally{runOnMainSync{AprsStore.book.stations.remove("N0CALL-11");AprsStore.book.trails.remove("N0CALL-11")}}
                click("nav:Acasă");click("side:close");runOnMainSync{check(part("side:pane")==null){"Side module not closed"}}
            }finally{homePrefs.edit().remove("side").remove("sideTabs").remove("sideLast").remove("sideShare").remove("workspace").commit();click("nav:Acasă");click("module:Diagnostice")}
            // Home Assistant reads from a server on the phone; the answer arrives on another page and the filter stays.
            run{val server=java.net.ServerSocket(0,4,java.net.InetAddress.getByName("127.0.0.1"));val old=homePrefs.getString("haUrl0",null);val gate=java.util.concurrent.CountDownLatch(1)
                Thread{runCatching{while(true)server.accept().use{x->val r=x.getInputStream().bufferedReader();while(!r.readLine().isNullOrEmpty())Unit;gate.await(10,java.util.concurrent.TimeUnit.SECONDS)
                    val b="""[{"entity_id":"sensor.proba","state":"21","attributes":{"friendly_name":"Senzor probă","unit_of_measurement":"°C"}},{"entity_id":"sun.sun","state":"up","attributes":{}}]""".toByteArray()
                    x.getOutputStream().apply{write("HTTP/1.1 200 OK\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray());write(b);flush()}}}}.apply{isDaemon=true}.start()
                try{runOnMainSync{HaSession.slot=0};click("nav:Acasă");click("module:Home Assistant");val base="http://127.0.0.1:${server.localPort}"
                    runOnMainSync{(find(viewRoot()){it.tag=="ha:url"} as android.widget.EditText).setText(base);(find(viewRoot()){it.tag=="ha:token"} as android.widget.EditText).setText("proba");check(HaSession.read(0,base))}
                    click("nav:Acasă");gate.countDown();waitFor("Home Assistant did not answer on another page"){HaSession.sites[0].data?.length()==2}
                    click("module:Home Assistant");fun count()=run{var n=0;runOnMainSync{n=(find(viewRoot()){it.tag=="ha:list"} as android.view.ViewGroup).let{l->(0 until l.childCount).count{l.getChildAt(it) is CardLayout}}};n}
                    check(count()==2){"Entities: ${count()}"};runOnMainSync{(find(viewRoot()){it.tag=="ha:filter"} as android.widget.EditText).setText("proba")};check(count()==1){"Filter: ${count()}"}
                    runOnMainSync{(find(viewRoot()){it.tag=="ha:url"} as android.widget.EditText).setText("");check(HaSession.sites[0].token.isEmpty()&&HaSession.sites[0].data==null){"Token kept for another address"}}
                }finally{gate.countDown();server.close();runOnMainSync{HaSession.clear()};homePrefs.edit().apply{if(old==null)remove("haUrl0")else putString("haUrl0",old)}.commit()}
                click("nav:Acasă");click("module:Diagnostice")}
            // The TCP console stays connected on another page and shows there what came meanwhile.
            run{val server=java.net.ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1"));val peer=java.util.concurrent.atomic.AtomicReference<java.net.Socket?>()
                Thread{runCatching{peer.set(server.accept())}}.apply{isDaemon=true}.start()
                try{click("nav:Acasă");click("module:Consolă TCP")
                    runOnMainSync{(find(viewRoot()){it.tag=="tcp:host"} as android.widget.EditText).setText("127.0.0.1");(find(viewRoot()){it.tag=="tcp:port"} as android.widget.EditText).setText(server.localPort.toString())};click("tcp:on")
                    waitFor("TCP console did not connect"){TcpSession.connected&&TcpSession.status.startsWith("Conectat la")&&peer.get()!=null}
                    click("nav:Acasă");peer.get()!!.getOutputStream().apply{write("intre pagini\n".toByteArray());flush()};waitFor("TCP console closed with its page"){TcpSession.live&&"intre pagini" in TcpSession.log.toString()}
                    click("module:Consolă TCP");runOnMainSync{check("intre pagini" in (find(viewRoot()){it.tag=="tcp:log"} as TextView).text){"Console text missing on return"};TcpSession.disconnect();check(!TcpSession.live)}
                }finally{runCatching{peer.get()?.close()};server.close();homePrefs.edit().remove("tcpHost").remove("tcpPort").commit()}
                click("nav:Acasă");click("module:Diagnostice")}
            // The list of connections opens over the page; one is stopped and opened again from it.
            run{var on=true;val me=Any();runOnMainSync{LinkBook.put(me,Link("smoke","Conexiune de probă","MQTT",{if(on)"Conectat" else "Deconectat"},{on},{on=false},{on=true}))}
                click("action:links");fun row(t:String)=windows().firstNotNullOfOrNull{w->find(w){it.tag==t}}
                fun tap(t:String){waitFor("Connection list: $t"){row(t)!=null};runOnMainSync{row(t)!!.performClick()};waitForIdleSync()}
                tap("links:stop:smoke");check(!on){"Connection not stopped from the list"};tap("links:again:smoke");check(on){"Connection not opened again from the list"}
                waitFor("Connection count not shown"){find(viewRoot()){it is TextView&&it.text.toString().contains(LinkList.caption(1))}!=null}
                runOnMainSync{LinkBook.drop(me);LinkList.close()};waitForIdleSync()}
            waitFor("Diagnostic measurements missing"){DiagMonitor.live.points.size>=2&&listOf("diag:advice","diag:charts","diag:links","diag:history").all{t->find(viewRoot()){it.tag==t}!=null}}
            waitFor("Process resource snapshot missing"){find(viewRoot()){it.tag=="resources:values"}?.let{(it as TextView).text.contains("Timp CPU proces")}==true}
            AppLog.newVersion();AppLog.screen="SDR";runOnMainSync{Notice.makeText(a,"Operația a eșuat pentru 192.168.4.23",Notice.LENGTH_SHORT)}
            AppLog.problem("SEMNALAT DE TINE","test automat");runOnMainSync{Thread.sleep(4500)}
            waitFor("Frozen screen was not logged"){AppLog.problems(a).any{it.area=="BLOCAJ"&&"SmokeInstrumentation" in it.text}}
            val noted=AppLog.problems(a);check(noted.any{it.area=="ECRAN"&&it.text.endsWith("*.*.*.23")}&&noted.any{it.area=="SEMNALAT DE TINE"}){"Problems are missing from the log"}
            // A start without a receiver must say in the log what was pressed, what was looked for and what the phone sees on USB.
            run{val p=a.getSharedPreferences("radio_iot",0);val pick=p.getString("sdrPick",null);p.edit().putString("sdrPick","hack").commit()
                click("nav:Acasă");click("module:SDR");click("sdr:play");waitFor("Missing receiver was not logged"){AppLog.problems(a).any{it.area=="ECRAN"&&"HackRF prin USB" in it.text}}
                val l=AppLog.newestFirst(AppLog.all(a)).lines();val start=l.indexOfFirst{"Pornește apăsat" in it&&"USB: " in it};val tap=l.indexOfFirst{"| APĂSAT | SDR: " in it}
                check(start>=0&&tap>start){"SDR start trail: $start, $tap"};p.edit().putString("sdrPick",pick).commit()}
            click("nav:Acasă");click("nav:Diagnostice")
            runOnMainSync{check(find(viewRoot()){it is TextView&&it.text.toString().contains("test automat")}!=null){"Problems are not shown"}}
            // v0.61: home place and mode, the card on the home page and the nearest repeaters, for a public place in the city centre.
            homePrefs.edit().putString("hamLocator","KN34BK").putString("homeLocator","KN44HE").putBoolean("satGps",false).commit();click("nav:Acasă");shows("where:title","KN34BK • pus manual")
            click("where:qth:0");shows("where:title","KN44HE • Acasă");check(OwnPlace.mode(a)==PlaceMode.HOME&&Station.locator(a)=="KN44HE"){"Home mode"}
            waitFor("Place card without sun and repeater"){(find(viewRoot()){it.tag=="where:about"} as TextView).text.contains("Apus")&&(find(viewRoot()){it.tag=="where:repeater"} as TextView).text.contains("MHz")}
            runOnMainSync{check(find(viewRoot()){it.tag=="where:portable"}?.isShown==true&&find(viewRoot()){it.tag=="where:add"}?.isShown==true){"Portable repeaters and new place buttons"}}
            click("where:repeater");waitFor("Nearest repeaters"){(find(viewRoot()){it.tag=="ham:near:list"} as? ViewGroup)?.childCount==5}
            runOnMainSync{assertHealthy();(find(viewRoot()){it.tag=="ham:near:list"} as ViewGroup).getChildAt(0).performClick()};waitFor("Repeater details"){windows().any{w->find(w){it.tag=="ham:rep:details"}!=null}}
            runOnMainSync{val w=windows().first{w->find(w){it.tag=="ham:rep:details"}!=null};find(w){it.id==android.R.id.button2}!!.performClick()}
            // A second place: a wrong locator keeps the window open, a good one becomes a choice; then it is deleted.
            click("nav:Setări");click("set:qth:add");fun qth():View?{return windows().firstOrNull{w->find(w){it.tag=="qth:name"}!=null}};waitFor("Place window"){qth()!=null}
            fun fill(n:String,v:String){runOnMainSync{val w=qth()!!;(find(w){it.tag=="qth:name"} as android.widget.EditText).setText(n);(find(w){it.tag=="qth:locator"} as android.widget.EditText).setText(v);find(w){it.id==android.R.id.button1}!!.performClick()};waitForIdleSync()}
            fill("Test","kn3");runOnMainSync{check((find(qth()!!){it.tag=="qth:note"} as TextView).text.contains("6 sau 8")){"Wrong locator accepted"}};fill("Test","kn34bk12");waitFor("Place window did not close"){qth()==null}
            check(OwnPlace.qths(a).map{it.locator}==listOf("KN44HE","KN34BK12")&&OwnPlace.home(a)=="KN44HE"){"Places: ${OwnPlace.qths(a)}"}
            click("set:mode:qth:1");check(OwnPlace.mode(a)==PlaceMode.HOME&&Station.locator(a)=="KN34BK12"){"Fixed place"}
            click("set:mode:ROAD");check(OwnPlace.mode(a)==PlaceMode.ROAD)
            // Following the phone needs the position, so the question opens when it is not allowed yet; the second run already has the permission.
            run{fun asking()=windows().firstOrNull{w->find(w){it is TextView&&it.text.toString()=="Folosești poziția telefonului?"}!=null}
                if(StationLocator.allowed(a))runOnMainSync{check(asking()==null){"Position asked although it is allowed"}}
                else{waitFor("Road mode did not ask for the position"){asking()!=null};runOnMainSync{find(asking()!!){it.id==android.R.id.button2}!!.performClick()};waitFor("Position question did not close"){asking()==null}}}
            click("nav:Acasă");homePrefs.edit().remove("homeLocator").remove("qths").remove("placeRoad").remove("hamLocator").putBoolean("satGps",false).commit()
            // The note button works from any page, and one note can be deleted without the others.
            click("nav:Acasă");click("action:note");waitFor("Note window did not open"){windows().any{w->find(w){it.tag=="log:words"}!=null}}
            runOnMainSync{val w=windows().first{w->find(w){it.tag=="log:words"}!=null};(find(w){it.tag=="log:words"} as android.widget.EditText).setText("notă de șters");find(w){it.id==android.R.id.button1}!!.performClick()}
            waitFor("Note was not saved"){AppLog.problems(a).any{it.text=="Acasă: notă de șters"}}
            AppLog.forget(a,AppLog.problems(a).first{it.text=="Acasă: notă de șters"})
            check(AppLog.problems(a).let{l->l.none{"notă de șters" in it.text}&&l.any{"test automat" in it.text}}&&"notă de șters" !in AppLog.all(a)){"Deleting one note"}
            // Hardware report: complete on any phone, without a radio and without permissions.
            click("nav:Acasă");click("module:Diagnostic telefon");click("hw:open")
            waitFor("Hardware report was not created"){windows().any{w->(find(w){it.tag=="hw:text"} as? TextView)?.text?.contains("--- funcții declarate de Android ---")==true}}
            runOnMainSync{val w=windows().first{w->find(w){it.tag=="hw:text"}!=null};val t=(find(w){it.tag=="hw:text"} as TextView).text.toString()
                for(x in listOf("--- senzori ---","--- porturi seriale interne ---","Nu am găsit"))check(x in t){"Hardware report without $x: ${t.take(1500)}"}
                find(w){it.id==android.R.id.button2}!!.performClick()}
            // Closing completely asks first; cancelling keeps the screen. Confirming would end this test process.
            click("nav:Acasă");click("action:exit");waitFor("Exit window did not open"){windows().any{w->find(w){it is TextView&&it.text.toString()=="Închizi aplicația complet?"}!=null}}
            runOnMainSync{val w=windows().first{w->find(w){it is TextView&&it.text.toString()=="Închizi aplicația complet?"}!=null}
                check(find(w){it.tag=="exit:background"}!=null && find(w){it.tag=="exit:stop"}!=null){"Exit choices missing"}
                find(w){it.id==android.R.id.button2}!!.performClick();check(!a.isFinishing){"Cancel closed the application"}}
            // Station data are entered once and reach the other modules.
            click("nav:Setări");set("set:call","n1call");set("set:locator","kn34ab")
            check(homePrefs.getString("hamCall","")=="N1CALL"&&homePrefs.getString("hamLocator","")=="KN34AB"&&aprsPrefs.getString("call","").orEmpty().startsWith("N1CALL")){"Station data"}
            check(!OwnPlace.following(a)){"A typed locator must not follow the phone"}
            for(n in listOf("Permisiuni","Stația mea"))click("set:go:$n")
            // v0.60: one question for the position; refusing leaves every service off, agreeing covers the services it names.
            run{val asks=OwnPlace.Follower(a);fun window(t:String)=windows().firstOrNull{w->find(w){it is TextView&&it.text.toString()==t}!=null}
                fun press(t:String,id:Int){waitFor("Window \"$t\" did not open"){window(t)!=null};runOnMainSync{find(window(t)!!){it.id==id}!!.performClick()};waitForIdleSync()}
                val q="Folosești poziția telefonului?";homePrefs.edit().putBoolean("placeAsked",false).commit();MetPlace.prefs(a).edit().clear().commit();HfLive.accept(a,false);PropStore.accept(a,false)
                runOnMainSync{OwnPlace.first(a,asks)};press(q,android.R.id.button2);waitFor("Answer not kept"){OwnPlace.asked(a)}
                check(!MetPlace.accepted(MetPlace.prefs(a))&&!HfLive.accepted(a)&&!PropStore.accepted(a)&&!OwnPlace.following(a)){"Services on after refusal"}
                // Android's own window is outside this process, so the permission is given here before agreeing. The second run on the wide screen already has both.
                for(p in StationLocator.permissions.reversed())uiAutomation.grantRuntimePermission(a.packageName,p);waitFor("Location permission"){StationLocator.allowed(a)};val always=OwnPlace.always(a)
                runOnMainSync{OwnPlace.first(a,asks);check(window(q)==null){"Position asked twice"};OwnPlace.ask(a,asks)};press(q,android.R.id.button1)
                waitFor("Agreement not applied"){MetPlace.accepted(MetPlace.prefs(a))&&WeatherUpdates.on(a)&&HfLive.accepted(a)&&PropStore.accepted(a)&&OwnPlace.following(a)}
                val jobs=a.getSystemService(android.app.job.JobScheduler::class.java);check(jobs.getPendingJob(WeatherUpdates.JOB)!=null){"Background update not scheduled"}
                if(!always){press("Și cu aplicația închisă?",android.R.id.button2);check(!OwnPlace.background(a)){"Background position without permission"}
                    uiAutomation.grantRuntimePermission(a.packageName,"android.permission.ACCESS_BACKGROUND_LOCATION");waitFor("Background position"){OwnPlace.background(a)}}
                WeatherUpdates.enable(a,false);check(!OwnPlace.needed(a)&&jobs.getPendingJob(WeatherUpdates.JOB)==null){"Position read without need"}
                MetPlace.prefs(a).edit().clear().commit();HfLive.accept(a,false);PropStore.accept(a,false);homePrefs.edit().putBoolean("satGps",false).putString("hamLocator","KN34AB").commit()}
            click("nav:Acasă");click("module:APRS");click("aprs:use:1");shows("aprs:path","WIDE1-1");shows("aprs:use:now","Neconectat");check(!AprsTrackerState.active);aprsPrefs.edit().clear().commit()
            click("nav:Acasă")
            // Every theme, accent and size must apply immediately, persist and keep modules reachable.
            click("nav:Setări")
            for(x in ThemeAccent.entries.reversed())click("accent:${x.id}")
            for(x in ThemeMode.entries.reversed()){
                click("theme:${x.id}")
                check(homePrefs.getString("themeMode",null)==x.id){"Theme not saved: ${x.id}"}
                if(!AppTheme.desktop&&x!=ThemeMode.AUTO)check(AppTheme.palette==AppTheme.resolve(x,ThemeAccent.MINT,true,false,true)){"Theme not applied: ${x.id}"}
                click("nav:Acasă");click("module:SDR");click("nav:Setări")
            }
            for(n in AppTheme.scales){click("scale:$n");check(AppTheme.scale==n){"Interface size not applied: $n"};click("nav:Acasă");runOnMainSync{check((find(viewRoot()){it.tag=="nav:MQTT"}!=null)!=(find(viewRoot()){it.tag=="nav:group:Radio"}!=null)){"No menu, or two, at $n"}};click("nav:Setări")}
            // The largest text may leave too little room for the side menu; the pages must then be reachable from the bottom.
            click("nav:Acasă");click("nav:Setări");click("scale:100");check(AppTheme.scale==100)
            // Accessibility and power: every choice is applied at once and undone.
            tick("comfort:strongContrast");check(AppTheme.palette.outlines&&AppTheme.palette.muted==AppTheme.palette.fg){"High contrast"};tick("comfort:strongContrast")
            tick("comfort:boldText");check(AppTheme.bold);tick("comfort:boldText");tick("comfort:leftHand");check(AppTheme.leftHand)
            runOnMainSync{val home=find(viewRoot()){it.tag=="nav:Acasă"};val set=find(viewRoot()){it.tag=="action:settings"||it.tag=="nav:Setări"};check(home!=null||set!=null){"Left-handed page"}}
            click("nav:Acasă");click("nav:Setări");tick("comfort:leftHand");check(!AppTheme.leftHand)
            for(m in PowerMode.entries.reversed()){click("power:${m.id}");check(PowerMode.now(a)==m){"Power mode ${m.id}"}};click("power:normal")
            if(a.resources.configuration.screenWidthDp>=760){
                fun x():Int{val p=IntArray(2);runOnMainSync{find(viewRoot()){it.tag=="nav:MQTT"}!!.getLocationOnScreen(p)};return p[0]}
                val left=x();tick("comfort:menuRight");check(x()>left+300){"Menu did not move to the right"};tick("comfort:menuRight");check(x()==left)
            }
            // Callsign page: a wrong callsign asks nothing from the internet.
            click("nav:Acasă");click("module:Caută indicativ");runOnMainSync{assertHealthy();check(find(viewRoot()){it.tag=="call:key:hamqth"}!=null&&find(viewRoot()){it.tag=="call:field"}!=null){"Callsign page"}};click("call:go");runOnMainSync(::assertHealthy)
            // The QRZ account is kept encrypted, shown without the password and deleted completely.
            run{val k=QrzAccount(targetContext);k.forget();k.user="n0call";k.password="secret-test";k.session="key-test";check(QrzAccount(targetContext).let{it.kept&&it.password=="secret-test"&&it.session=="key-test"}){"QRZ account was not kept"}
                check(targetContext.getSharedPreferences("call-keys",0).all.values.none{"secret" in it.toString()||"n0call" in it.toString()}){"QRZ account in clear"};click("nav:Acasă");click("module:Caută indicativ");shows("call:qrz:state","cont pus");click("call:qrz:forget");check(!k.kept&&k.password.isEmpty()&&k.session.isEmpty()){"QRZ account was not deleted"};shows("call:qrz:state","QRZ.com")}
            click("nav:Setări")
            homePrefs.edit().remove("powerMode").remove("themeMode").remove("themeAccent").remove("uiScale").remove("uiScaleDesktop").commit()
            click("nav:Acasă")
            if(a.resources.configuration.screenWidthDp>=760){
                click("action:sidebar");click("nav:MQTT");click("action:sidebar");click("nav:Acasă")
            }
            click("status:aprs")
            runOnMainSync {
                check(find(viewRoot()){it.tag=="aprs:map"}?.isClickable==true){"APRS map action missing"}
                check(find(viewRoot()){it.tag=="aprs:tracker:start"&&it is TextView&&it.text.toString()=="▶ Pornește urmărirea"}!=null){"Tracker action missing"}
            }
            testAprsMapAndTracker(a)
            testRadioTracker(a)
            // v0.72.1: choosing another way takes the running tracker along. Listening only, against closed local ports: nothing is sent.
            val moving=a.getSharedPreferences("aprs_settings",0);moving.edit().clear().putString("call","N1CALL-9").putString("path","WIDE1-1").putInt("profile",0).putString("isHost","127.0.0.1").putString("isPort","9").putString("tncAddress",Tnc(TncKind.TCP,"127.0.0.1",9,"TNC test").store()).commit()
            click("nav:Acasă");click("module:APRS")
            // v0.76: "only the phone" was kept together with an older radio way, and the tracker then looked for the station.
            click("nav:Acasă");moving.edit().putInt("use",0).putInt("trackerWay",1).commit();click("module:APRS")
            runOnMainSync{check(moving.getInt("trackerWay",-1)==AprsRoute.NET&&(find(viewRoot()){it.tag=="aprs:tracker:way"} as android.widget.Spinner).selectedItemPosition==AprsRoute.NET){"The old radio way was kept"}}
            // The same setting changed in the list takes the card along.
            click("aprs:tab:Setări");click("aprs:set:position");runOnMainSync{(find(viewRoot()){it.tag=="aprs:tracker:way"} as android.widget.Spinner).setSelection(1)};waitFor("Card follows the list"){moving.getInt("use",-1)==1&&moving.getInt("trackerWay",-1)==1}
            click("aprs:back:position");click("aprs:set:reach");shows("aprs:reach","CINE M-A AUZIT")
            // A setup is written by the owner and stays chosen.
            fun rigBox()=windows().firstOrNull{w->find(w){it.tag=="aprs:rig:name"}!=null}
            click("aprs:rig:add");waitFor("Setup form"){rigBox()!=null}
            runOnMainSync{val w=rigBox()!!;(find(w){it.tag=="aprs:rig:name"} as TextView).text="Nagoya 771";(find(w){it.tag=="aprs:rig:watts"} as TextView).text="0,5";find(w){it.id==android.R.id.button1}!!.performClick()};waitForIdleSync();shows("aprs:rig","Nagoya 771 · 0,5 W")
            runOnMainSync{check(AprsReach.rig=="Nagoya 771 · 0,5 W"&&moving.getString("rigNow","")==AprsReach.rig){"Setup not chosen"};AprsReach.use(a,"")};click("aprs:back:reach")
            // Coverage: a heard and a silent place, then the answer under the map for the place that was touched.
            val coverAt=System.currentTimeMillis();runOnMainSync{val l=AprsReach.log;l.shots+=AprsShot(coverAt-900_000,44.1,23.1,true,"N1GATE","N1GATE");for(i in 1..3)l.shots+=AprsShot(coverAt-900_000+i,44.2,23.1,true)}
            // On a wide window the main map stays beside the settings, so the one of this page is taken by its frame.
            fun coverMap()=find(find(viewRoot()){it.tag=="aprs:cover:map"}!!){it is AprsMapView} as AprsMapView
            click("aprs:set:cover");shows("aprs:cover","Neauzite: 1");click("aprs:cover:size:3")
            runOnMainSync{val m=coverMap();check(m.areas.any{it.has(44.1,23.1)&&it.yes>=1}){"Heard place is missing"};m.tap!!(44.1,23.1)};shows("aprs:cover:cell","N1GATE")
            runOnMainSync{(coverMap()).tap!!(10.0,10.0)};shows("aprs:cover:cell","netestat")
            runOnMainSync{AprsReach.log.shots.removeAll{it.lat==44.1||it.lat==44.2}};click("aprs:back:cover")
            click("aprs:set:trend");shows("aprs:trend","Încă niciuna.");click("aprs:trend:1");shows("aprs:trend","Încă niciuna.");click("aprs:back:trend");click("aprs:use:0");waitFor("Way follows the card"){moving.getInt("use",-1)==0&&moving.getInt("trackerWay",-1)==0};click("nav:Acasă");moving.edit().putString("path","WIDE1-1").putInt("profile",0).commit();click("module:APRS")
            runOnMainSync{AprsTrackerState.start(a,TrackerConfig("N1CALL-9","127.0.0.1",9,"-1","",5,"/>","Test",false))};waitFor("Tracker start"){AprsTrackerState.active}
            click("aprs:tab:Setări");click("aprs:use:2");waitFor("Move to the radio"){AprsTrackerState.active&&AprsTrackerState.route==AprsRoute.RADIO&&!AprsTrackerState.publish};check(moving.getInt("use",-1)==2)
            click("aprs:use:0");waitFor("Move to the internet"){AprsTrackerState.active&&AprsTrackerState.route==AprsRoute.NET};click("aprs:use:2");waitFor("Back to the radio"){AprsTrackerState.route==AprsRoute.RADIO};check(moving.getString("path","")=="WIDE1-1"){"Radio path lost"}
            // With the position allowed on the internet, the radio must ask first, and a refusal changes nothing.
            runOnMainSync{AprsTrackerState.stop(a)};waitFor("Tracker stop"){!AprsTrackerState.active};click("aprs:use:0");runOnMainSync{AprsTrackerState.start(a,TrackerConfig("N1CALL-9","127.0.0.1",9,"1","",5,"/>","Test",true))};waitFor("Second start"){AprsTrackerState.active}
            click("aprs:use:2")
            fun question()=windows().firstOrNull{w->find(w){it is TextView&&it.text.toString()=="Emiți poziția prin radio?"}!=null}
            waitFor("No question before transmitting"){question()!=null};runOnMainSync{find(question()!!){it.id==android.R.id.button2}!!.performClick()};waitForIdleSync();check(AprsTrackerState.route==AprsRoute.NET&&moving.getInt("use",-1)==0){"Refused move changed the way"}
            runOnMainSync{AprsTrackerState.stop(a)};waitFor("Second stop"){!AprsTrackerState.active};runOnMainSync{AprsStore.clear()}
            moving.edit().clear().commit()
            // The tracker test granted the location: now the tab must read the modem by itself.
            click("nav:Acasă");click("status:wifi")
            val mobile=mobileTab();check(mobile.isNotBlank()&&"permite locația" !in mobile){"Mobile tab with location allowed: $mobile"}
            android.util.Log.i("RadioIoT","Mobile signal on emulator: $mobile")
            click("nav:Acasă")
            // English: every kind of page is built with translated texts, nothing stored changes, then Romanian comes back.
            fun shows(s:String)=find(viewRoot()){(it as? TextView)?.text?.toString()==s}!=null
            val langPrefs=a.getSharedPreferences(AppTheme.PREFS,0)
            click("nav:Setări");runOnMainSync{check(find(viewRoot()){it.tag=="set:lang:en"}!=null&&find(viewRoot()){it.tag=="set:lang:ro"}!=null){"Language choice"};langPrefs.edit().putString(Tr.PREF,"en").commit();Tr.apply(a);check(Tr.english){"English dictionary not loaded"}}
            try{
                click("nav:Acasă");click("nav:Setări");runOnMainSync{check(shows("My callsign")&&!shows("Indicativul meu")){"Settings are not in English"}}
                for(m in listOf("USB Analyzer","Hartă radio","APRS","Meteo","Sateliți și QO-100","SDR","MeshCore Companion","Rețea","Unelte radioamator","HF și propagare","Antenna & Propagation Lab")){click("nav:Acasă");click("module:$m");runOnMainSync{assertHealthy()}}
                // On a wide window: Back and Forward, as on a desktop.
                val back=find(viewRoot()){it.tag=="action:back"};if(back!=null){click("nav:Acasă");click("module:Meteo");click("action:back");runOnMainSync{check(find(viewRoot()){it.tag=="module:Meteo"}!=null){"Back does not return Home"}};click("action:forward");runOnMainSync{check(find(viewRoot()){it.tag=="module:Meteo"}==null){"Forward does not return to the page"};assertHealthy()}}
            }finally{runOnMainSync{langPrefs.edit().putString(Tr.PREF,"ro").commit();Tr.apply(a)}}
            click("nav:Acasă");click("nav:Setări");runOnMainSync{check(shows("Indicativul meu")){"Romanian does not come back"}};click("nav:Acasă")
            testSdrBackground(a)
            homePrefs.edit().remove("homeOrder").commit()
            report.putString("stream","\nPASS: BLE and IoT device types, Wi-Fi palette and persistent home order\nPASS: mDNS TXT iteration (ArrayMap and actual NSD attributes)\nPASS: device identity classification and IoT discovery parsing\nPASS: APRS map projection and foreground RX tracker (local mock)\nPASS: dashboard status shortcuts\nPASS: APRS message patterns, address sweep and network pages on Android\nPASS: OAuth state, RF trace parser and HackRF byte order\nPASS: SDR foreground receiver across Activity stop (local mock)\nPASS: SDR controls, APRS pages and event log content\nPASS: amateur radio tools, QSO log and TX refusal\nPASS: themes, accents, interface sizes and side menu\nPASS: dashboard and all 39 modules; width ${a.resources.configuration.screenWidthDp}dp\n")
            finish(Activity.RESULT_OK,report)
        } catch(t:Throwable) {
            report.putString("stream","\nFAIL: ${t.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED,report)
        } finally {
            activity?.let{a->runCatching{runOnMainSync{a.finish()}}}
        }
    }
    /** AAC in an MP4 container made on the device, to prove that import is not limited to WAV. */
    private fun encodeM4a(pcm:ShortArray,out:java.io.File){
        val f=android.media.MediaFormat.createAudioFormat("audio/mp4a-latm",48000,1).apply{setInteger(android.media.MediaFormat.KEY_BIT_RATE,128000);setInteger(android.media.MediaFormat.KEY_AAC_PROFILE,2)}
        val c=android.media.MediaCodec.createEncoderByType("audio/mp4a-latm");c.configure(f,null,null,android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);c.start();val m=android.media.MediaMuxer(out.path,0);var track=-1;var pos=0;var fed=false;val info=android.media.MediaCodec.BufferInfo()
        while(true){
            if(!fed){val i=c.dequeueInputBuffer(5000);if(i>=0){val b=c.getInputBuffer(i)!!.order(java.nio.ByteOrder.LITTLE_ENDIAN);val n=minOf(b.capacity()/2,pcm.size-pos);for(k in 0 until n)b.putShort(pcm[pos+k]);c.queueInputBuffer(i,0,n*2,pos*1_000_000L/48000,if(n==0)android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0);pos+=n;fed=n==0}}
            val o=c.dequeueOutputBuffer(info,5000)
            if(o==android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){track=m.addTrack(c.outputFormat);m.start()} else if(o>=0){if(info.size>0&&info.flags and android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG==0)m.writeSampleData(track,c.getOutputBuffer(o)!!,info);c.releaseOutputBuffer(o,false);if(info.flags and android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM!=0)break}
        }
        c.stop();c.release();m.stop();m.release()
    }
}

