package ro.radioiot.control

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import java.util.ArrayDeque
import java.util.Locale

/** Session credentials are only ever retained in memory; no boot or implicit restart. */
data class TrackerConfig(val call:String,val host:String,val port:Int,val pass:String,val filter:String,
    val minutes:Int,val symbol:String,val comment:String,val publish:Boolean,val smart:Boolean=false,val rf:TrackerRf?=null,
    /** Internet side; together with [rf] both run at the same time, each with its own connection and schedule. */
    val net:Boolean=rf==null,
    /** Reads the server on a second connection to learn whether own packets arrived; see [AprsCheck]. */
    val watch:Boolean=false,
    /** The asked area, without the followed callsigns; [filter] holds both. */
    val zone:String=""){
    fun validate(){
        require(AprsProtocol.validCall(call)&&call.any(Char::isDigit)&&call.any(Char::isLetter)){"Indicativ autorizat necesar"}
        require(minutes in 2..60&&symbol.length==2){"Interval/simbol invalid"}
        require(net||rf!=null){"Alege internetul, stația radio sau ambele"}
        val info=AprsProtocol.beacon(0.0,0.0,symbol[0],symbol[1],comment)
        if(rf!=null){
            rf.tnc.validate();AprsPath.refusal(rf.path)?.let{throw IllegalArgumentException(it)}
            require(!rf.fixed||minutes>=10){"Stație fixă: interval de cel puțin 10 minute"}
            require(AprsProtocol.encode(AprsPacket(call,"APZRIO",rf.path,info)).size<=180){"Cadru prea mare pentru TNC portabil"}
        }
        if(!net)return
        require(host.isNotBlank()&&host.length<=253&&host.none{it.isWhitespace()||it=='/'||it=='@'}&&port in 1..65535){"Server/port invalid"}
        require(pass.matches(Regex("-1|[0-9]{1,6}"))&&(!publish||pass!="-1")){"Passcode propriu necesar pentru publicare"}
        require(filter.length<=200&&filter.none{it=='\r'||it=='\n'}){"Filtru invalid"}
    }
}
data class TrackerEvent(val seq:Long,val packet:AprsPacket,val time:Long,val rf:Boolean=false)
object AprsTrackerState {
    // All mutation and consumption occur on Android's main looper.
    var active=false;internal set
    var starting=false;internal set
    /** State outside a session, or before the first connection. */
    private var general="Oprit"
    private val sides=arrayOf("Conectare…","Conectare…");private val oks=BooleanArray(2)
    private fun side(radio:Boolean)=if(radio)1 else 0
    var status:String get()=when{!active->general;rf&&net->"Internet: ${sides[0]} • Radio: ${sides[1]}";else->sides[side(rf)]}
        internal set(v){general=v}
    fun status(radio:Boolean)=if(active&&(if(radio)rf else net))sides[side(radio)] else "Oprit"
    internal fun status(radio:Boolean,s:String){sides[side(radio)]=s}
    fun verified(radio:Boolean)=active&&oks[side(radio)]
    internal fun verified(radio:Boolean,v:Boolean){oks[side(radio)]=v}
    var gpsStatus="GPS oprit";internal set
    /** At least one side can send. */
    val verified get()=active&&(oks[0]||oks[1])
    var call="";internal set
    var publish=false;internal set
    var fix:Location?=null;internal set
    /** Last packet handed over, by way: internet, radio. */
    private val sentAt=LongArray(2)
    fun sentAt(radio:Boolean)=sentAt[side(radio)]
    internal fun sent(radio:Boolean){sentAt[side(radio)]=System.currentTimeMillis()}
    val lastQueuedAt get()=maxOf(sentAt[0],sentAt[1])
    /** The owner chose to send the position when the session began; listening on one way does not change it. */
    var wanted=false;private set
    /** What transmitting was allowed for in this session, see [AprsRoute.allowed]. */
    private var txFor=""
    fun txAllowed(c:TrackerConfig)=active&&txFor.isNotEmpty()&&txFor==AprsRoute.allowed(c)
    val route get()=AprsRoute.of(rf,net)
    var receivedMessages=0;internal set
    /** Bluetooth signal of the radio, when it is connected that way. */
    val signal get()=if(active)service?.signal() else null
    /** The session uses a radio TNC. */
    var rf=false;internal set
    /** The session uses the internet; it may use both. */
    var net=false;internal set
    /** Every running side is receive-only. */
    val receiveOnly get()=active&&net&&sides[0].contains("RX-only")
    /** Digipeater that repeated our own beacon: the only proof of transmission available to the app. */
    var heardVia="";internal set
    var heardAt=0L;internal set
    internal var service:AprsTrackerService?=null
    private var seq=0L
    private val recent=ArrayDeque<TrackerEvent>()
    private val announced=linkedSetOf<String>()
    private val messages=ArrayDeque<TrackerEvent>()
    private val positions=linkedMapOf<String,TrackerEvent>()
    internal fun begin(c:TrackerConfig){
        clearHistory();call=c.call;rf=c.rf!=null;net=c.net;heardVia="";heardAt=0;publish=c.publish;sides.fill("Conectare…");oks.fill(false);sentAt.fill(0);wanted=c.publish;txFor=if(c.publish)AprsRoute.allowed(c) else "";fix=null;gpsStatus="Aștept GPS"
        starting=false;active=true
    }
    /** Moves the running session to the way in [c], without stopping it: position, stations and messages stay. */
    fun move(c:TrackerConfig){c.validate();val s=service;require(active&&s!=null){"Urmărirea nu rulează"};s.move(c)}
    /** A callsign followed or released takes effect at once, without a new connection. */
    fun follow(l:List<AprsBuddy>){if(active&&net)service?.follow(l)}
    internal fun moved(c:TrackerConfig,freshNet:Boolean,freshRadio:Boolean){
        rf=c.rf!=null;net=c.net;publish=c.publish;if(c.publish&&c.rf!=null)txFor=AprsRoute.allowed(c)
        if(freshNet){sides[0]="Conectare…";oks[0]=false};if(freshRadio){sides[1]="Conectare…";oks[1]=false};if(!rf){heardVia="";heardAt=0}
    }
    fun clearHistory(){recent.clear();messages.clear();positions.clear();receivedMessages=0}
    internal fun record(p:AprsPacket,radio:Boolean=false){
        if(radio&&p.source==call){AprsCheck.air(p,System.currentTimeMillis());val via=AprsPath.digipeater(p)?:return;heardVia=via;heardAt=System.currentTimeMillis()}
        val e=TrackerEvent(++seq,p,System.currentTimeMillis(),radio)
        AprsStore.book.add(p,radio,e.time,call);AprsReach.packet(p,radio,freshFix()?.let{it.latitude to it.longitude},e.time,call);AprsStore.changed();service?.let{AprsBuddies.heard(it,p,radio,e.time)}
        AprsWx.readings(p,e.time).forEach(WeatherData::add);recent.addLast(e);while(recent.size>500)recent.removeFirst()
        if(AprsMapPoint.deleted(p))positions.remove(AprsMapPoint.key(p))
        else if(AprsProtocol.position(p)!=null){
            val key=AprsMapPoint.key(p);positions.remove(key);positions[key]=e
            while(positions.size>200)positions.remove(positions.keys.first())
        }
        AprsProtocol.readMessage(p.info)?.takeIf{AprsProtocol.normalize(it.to)==call}?.let{m->
            messages.addLast(e);while(messages.size>60)messages.removeFirst()
            // A station repeats a message until it is confirmed, and both sides may bring it; it is counted and announced once.
            if(m.ack==null&&announced.add(p.source+"|"+(m.id?:m.text))){receivedMessages++;if(announced.size>200)announced.remove(announced.first())
                service?.let{s->AlertCenter.post(s,AlertKind.APRS,"aprs",p.source.hashCode(),"Mesaj APRS de la ${p.source}",m.text)}}
        }
    }
    fun eventsAfter(after:Long):List<TrackerEvent> =
        (positions.values+messages+recent).filter{it.seq>after}.distinctBy{it.seq}.sortedBy{it.seq}
    fun send(p:AprsPacket):Boolean=active&&p.source==call&&service?.send(p)==true
    fun freshFix():Location?=fix?.takeIf{it.hasAccuracy()&&it.accuracy<=100f&&
        (SystemClock.elapsedRealtimeNanos()-it.elapsedRealtimeNanos) in 0L..120_000_000_000L}
    fun start(context:Context,c:TrackerConfig){
        c.validate();require(!active&&!starting){"Trackerul rulează deja"}
        require(context.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)){"Activează GPS-ul telefonului"}
        require(context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED){"Permite GPS precis"}
        c.rf?.tnc?.takeIf{it.kind==TncKind.USB}?.let{t->require(trackerUsb(context,t)!=null){"Conectează întâi TNC-ul USB din APRS → Setări și permite accesul"}}
        starting=true;rf=c.rf!=null;net=c.net
        try{
            val i=Intent(context,AprsTrackerService::class.java).apply{
                action=AprsTrackerService.START
                putExtra("call",c.call);putExtra("host",c.host);putExtra("port",c.port);putExtra("pass",c.pass)
                putExtra("filter",c.filter);putExtra("minutes",c.minutes);putExtra("symbol",c.symbol)
                putExtra("comment",c.comment);putExtra("publish",c.publish);putExtra("smart",c.smart);putExtra("net",c.net);putExtra("watch",c.watch);putExtra("zone",c.zone)
                c.rf?.let{putExtra("tnc",it.tnc.store());putExtra("path",it.path.joinToString(","));putExtra("fixed",it.fixed)}
            }
            context.startForegroundService(i)
        }catch(e:Exception){starting=false;throw e}
    }
    fun stop(context:Context){context.stopService(Intent(context,AprsTrackerService::class.java));starting=false}
}
/** USB TNC that is attached and already allowed by the user. */
internal fun trackerUsb(context:Context,t:Tnc):android.hardware.usb.UsbDevice?{
    val m=context.getSystemService(android.hardware.usb.UsbManager::class.java)
    return m.deviceList.values.firstOrNull{"${it.vendorId}:${it.productId}"==t.target&&m.hasPermission(it)}
}
class AprsTrackerService:Service(){
    companion object{
        const val START="ro.radioiot.control.TRACKER_START"
        private const val STOP="ro.radioiot.control.TRACKER_STOP"
        private const val CHANNEL="aprs_tracker"
        private const val NOTIFICATION=7614
    }
    private val main=Handler(Looper.getMainLooper())
    private var config:TrackerConfig?=null
    private var link:AprsIsLink?=null
    private var kiss:KissLink?=null
    /** One connection with its own retries and beacon schedule. */
    private class Side(c:TrackerConfig,var next:Long){val kissRetry=KissRetry(next);var generation=0;var delay=15_000L;var ready=false;var schedule=BeaconSchedule(c.minutes,c.smart)
        fun retry(now:Long){next=now+delay;delay=(delay*2).coerceAtMost(120_000L)}}
    private var net:Side?=null;private var radio:Side?=null
    /** Kept after a way is left, for the case when it is used again. */
    private var netSent:BeaconSchedule?=null;private var radioSent:BeaconSchedule?=null
    /** Last position given to the station. */
    private var byRadio:AprsSent?=null
    private var wake:PowerManager.WakeLock?=null
    private var lastNotification=""
    private var listening=false
    private val gps=object:LocationListener{
        override fun onLocationChanged(loc:Location){
            AprsTrackerState.fix=Location(loc)
            if(AprsTrackerState.freshFix()!=null&&AprsStore.book.move(loc.latitude,loc.longitude,loc.accuracy,System.currentTimeMillis()))AprsStore.changed()
            AprsTrackerState.gpsStatus=if(AprsTrackerState.freshFix()!=null)"GPS ±${loc.accuracy.toInt()} m" else "GPS imprecis/vechi"
            step()
        }
        override fun onProviderEnabled(provider:String){AprsTrackerState.gpsStatus="Aștept GPS"}
        override fun onProviderDisabled(provider:String){AprsTrackerState.fix=null;AprsTrackerState.gpsStatus="GPS dezactivat"}
        override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
    }
    private val tick=object:Runnable{override fun run(){if(config==null)return;step();main.postDelayed(this,3000)}}
    /** Runs every 3 s and on every GPS position, so that beacons stay on time with the screen off. */
    private fun step(){
        val c=config?:return
        val now=SystemClock.elapsedRealtime()
        if(c.watch&&c.publish){AprsCheck.want(this,c.host,c.port,c.call);AprsCheck.late()} else AprsCheck.drop(this)
        val r=radio
        if(c.rf!=null&&r!=null){
            val ready=kiss?.ready==true
            if(ready&&!r.ready){r.schedule.connected(now)}
            if(!ready&&r.ready){AppLog.event(this,"APRS","TNC deconectat: ${AprsTrackerState.status(true)}")}
            r.ready=ready
            if(c.rf.tnc.kind==TncKind.USB&&ready&&trackerUsb(this,c.rf.tnc)==null)kiss?.close()
            // Android forgets a waiting connection when Bluetooth is switched off, without a word to the application.
            if(c.rf.tnc.kind==TncKind.BLE&&kiss?.isClosed==false&&getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.isEnabled!=true){kiss?.close();AprsTrackerState.status(true,"Bluetooth oprit")}
            if(r.kissRetry.startIfDue(now,kiss?.isClosed!=false,ready))connectRf(c.rf,r)
            AprsTrackerState.verified(true,ready&&kiss?.canSend==true)
        }
        net?.let{n->
            if(link?.isClosed!=false&&now>=n.next)connect(c,n,now)
            val ok=link?.verified==true
            if(ok&&!n.ready)n.schedule.connected(now)
            n.ready=ok;AprsTrackerState.verified(false,ok)
        }
        if(AprsTrackerState.freshFix()==null&&AprsTrackerState.gpsStatus.startsWith("GPS ±"))AprsTrackerState.gpsStatus="Aștept fix GPS recent"
        if(c.publish)AprsTrackerState.freshFix()?.let{loc->for(onRadio in listOf(true,false)){val side=(if(onRadio)radio else net)?:continue
            if(!AprsTrackerState.verified(onRadio))continue
            val speed=loc.speed.toDouble().takeIf{loc.hasSpeed()&&(!loc.hasSpeedAccuracy()||loc.speedAccuracyMetersPerSecond<=3f)}
            val bearing=loc.bearing.toDouble().takeIf{loc.hasBearing()&&(!loc.hasBearingAccuracy()||loc.bearingAccuracyDegrees<=30f)}
            val due=side.schedule.due(now,speed,bearing)
            // With both ways and the check on, the radio goes first; the internet sends only what no gateway brought.
            if(!onRadio&&c.watch&&c.rf!=null)when(AprsProof.net(due,AprsTrackerState.verified(true),AprsTrackerState.sentAt(true),AprsTrackerState.sentAt(false),byRadio?.arrival!=null,System.currentTimeMillis())){
                AprsProof.Net.WAIT->continue
                AprsProof.Net.SKIP->{side.schedule.sent(now,bearing);continue}
                AprsProof.Net.SEND->{}
            } else if(!due)continue
            val info=AprsProtocol.beacon(loc.latitude,loc.longitude,c.symbol[0],c.symbol[1],c.comment)
            if(send(AprsPacket(c.call,"APZRIO",if(onRadio)c.rf!!.path else listOf("TCPIP*"),info))){
                AprsTrackerState.sent(onRadio);side.schedule.sent(now,bearing);if(onRadio)byRadio=AprsCheck.proof.last(true)
                if(onRadio)AppLog.event(this,"APRS","Beacon pus în coada KISS (scriere și RF neconfirmate)")
            }
        }}
        updateNotification()
    }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==STOP){stopSelf();return START_NOT_STICKY}
        if(intent?.action!=START||config!=null){if(config==null)stopSelf();return START_NOT_STICKY}
        try{
            val c=TrackerConfig(intent.getStringExtra("call").orEmpty(),intent.getStringExtra("host").orEmpty(),
                intent.getIntExtra("port",0),intent.getStringExtra("pass").orEmpty(),intent.getStringExtra("filter").orEmpty(),
                intent.getIntExtra("minutes",0),intent.getStringExtra("symbol").orEmpty(),intent.getStringExtra("comment").orEmpty(),intent.getBooleanExtra("publish",false),intent.getBooleanExtra("smart",false),
                intent.getStringExtra("tnc")?.let{TrackerRf(Tnc.parse(it)?:error("TNC invalid"),AprsPath.parse(intent.getStringExtra("path").orEmpty()),intent.getBooleanExtra("fixed",false))},intent.getBooleanExtra("net",false),intent.getBooleanExtra("watch",false),intent.getStringExtra("zone").orEmpty())
            c.validate()
            require(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED){"Permisiune GPS precis necesară"}
            val lm=getSystemService(LocationManager::class.java)
            require(lm.isProviderEnabled(LocationManager.GPS_PROVIDER)){"Activează GPS-ul telefonului"}
            AprsStore.open(this);/* The TNC accepts one connection and the screen has just released it, so the radio waits a little. */net=if(c.net)Side(c,0L) else null;radio=if(c.rf!=null)Side(c,SystemClock.elapsedRealtime()+1_500L) else null;config=c;AprsTrackerState.service=this;AprsTrackerState.begin(c);DiagMonitor.wake(this)
            val manager=getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Tracker APRS",NotificationManager.IMPORTANCE_LOW))
            val n=notification(if(c.rf!=null&&c.net)"Conectare internet și TNC…" else if(c.rf!=null)"Conectare TNC…" else "Conectare APRS-IS…")
            foreground(c,n)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,if(c.smart)5000L else PowerMode.now(this).gpsMs,0f,gps,Looper.getMainLooper());listening=true
            stayAwake(c.rf!=null)
            main.post(tick)
        }catch(e:Exception){
            AprsTrackerState.status="Tracker indisponibil: "+(e.message?:e.javaClass.simpleName)
            AprsTrackerState.starting=false;stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun foreground(c:TrackerConfig,n:Notification){
        if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
            (if(c.rf!=null&&c.rf.tnc.kind!=TncKind.TCP)ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0))
        else startForeground(NOTIFICATION,n)
    }
    /** The radio link has to be served between GPS positions too; released when the radio is no longer used. */
    private fun stayAwake(on:Boolean){
        if(on&&wake==null)@Suppress("WakelockTimeout") run{wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"RadioIoT:aprs").apply{setReferenceCounted(false);acquire()}}
        else if(!on){wake?.let{runCatching{it.release()}};wake=null}
    }
    internal fun move(c:TrackerConfig){
        val old=config?:error("Urmărirea nu rulează");require(c.call==old.call){"Indicativul s-a schimbat. Oprește urmărirea și pornește-o din nou."}
        // First what Android may refuse; until here nothing has changed.
        foreground(c,notification("Schimb calea…"));lastNotification=""
        val sameNet=net!=null&&c.net&&c.host==old.host&&c.port==old.port&&c.pass==old.pass;val sameRadio=radio!=null&&c.rf?.tnc==old.rf?.tnc
        net?.let{netSent=it.schedule};radio?.let{radioSent=it.schedule}
        if(!sameNet){net?.let{it.generation++};link?.close();link=null;net=if(c.net)Side(c,0L) else null}
        // The screen may have just released the station.
        if(!sameRadio){radio?.let{it.generation++};kiss?.close();kiss=null;radio=if(c.rf!=null)Side(c,SystemClock.elapsedRealtime()+1_500L) else null}
        net?.schedule=BeaconSchedule(c.minutes,c.smart).follow(netSent);radio?.schedule=BeaconSchedule(c.minutes,c.smart).follow(radioSent)
        config=c;stayAwake(c.rf!=null);AprsTrackerState.moved(c,!sameNet,!sameRadio);AppLog.event(this,"APRS","Cale schimbată: ${AprsRoute.title(AprsTrackerState.route)}");step()
    }
    internal fun follow(l:List<AprsBuddy>){val c=config?:return;val f=AprsBuddies.filter(c.zone,l);if(!c.net||f==c.filter)return
        // Without an area the last callsign leaves nothing to ask for; the server then keeps the old filter until the next connection.
        config=c.copy(filter=f);if(f.isNotBlank())link?.ask(f)
    }
    private fun connect(c:TrackerConfig,side:Side,now:Long){
        link?.close();val gen=++side.generation
        AprsTrackerState.status(false,"Conectare / reconectare…");AprsTrackerState.verified(false,false)
        side.retry(now)
        val l=AprsIsLink({p->main.post{if(gen==side.generation&&config!=null)AprsTrackerState.record(p)}},
            {s->main.post{if(gen==side.generation&&config!=null){
                AprsTrackerState.status(false,s)
                AprsTrackerState.verified(false,link?.verified==true)
                if(s=="APRS-IS verificat"||s=="APRS-IS RX-only"){side.delay=15_000L;side.next=SystemClock.elapsedRealtime()+15_000L}
            }}})
        link=l;l.connect(c.host,c.port,c.call,c.pass,c.filter)
    }
    private fun connectRf(rf:TrackerRf,side:Side){
        kiss?.close();val gen=++side.generation;side.ready=false
        AprsTrackerState.status(true,"Conectare ${rf.tnc.name}…");AprsTrackerState.verified(true,false)
        val decoder=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(gen==side.generation&&config!=null)AprsTrackerState.record(p,true)}}}
        val data:(ByteArray)->Unit={b->synchronized(decoder){decoder.feed(b)}}
        val say:(String)->Unit={s->main.post{if(gen==side.generation&&config!=null)AprsTrackerState.status(true,s)}}
        try{
            kiss=when(rf.tnc.kind){
                TncKind.TCP->StreamKissLink(data,say).also{it.tcp(rf.tnc.target,rf.tnc.port)}
                TncKind.USB->{val d=trackerUsb(this,rf.tnc)?:error("TNC USB absent; reconectează-l și pornește din nou trackerul");UsbKissLink(data,say).also{it.open(getSystemService(android.hardware.usb.UsbManager::class.java),d,rf.tnc.port)}}
                else->{
                    val adapter=getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.takeIf{it.isEnabled}?:error("Bluetooth oprit")
                    val d=adapter.getRemoteDevice(rf.tnc.target.uppercase(Locale.ROOT))
                    if(rf.tnc.kind==TncKind.BLE)BleKissLink(this,data,say).also{it.connect(d,managedByTracker=true)} else StreamKissLink(data,say).also{it.classic(d)}
                }
            }
        }catch(e:Exception){kiss=null;AprsTrackerState.status(true,e.message?:"TNC indisponibil")}
    }
    internal fun signal():String?=(kiss as? BleKissLink)?.signalText
    internal fun send(p:AprsPacket):Boolean {
        val c=config?:return false
        if(p.source!=c.call)return false
        if(p.path!=listOf("TCPIP*")){
            // Only our own packets, only on the confirmed path, only when transmission was allowed for this session.
            if(c.rf==null||!c.publish||p.path!=c.rf.path)return false
            val raw=AprsProtocol.encode(p);if(raw.size>180)return false
            return (kiss?.takeIf{it.canSend}?.send(KissDecoder.encode(raw))==true).also{if(it)AprsCheck.sent(true,p)}
        }
        // Explicit Internet-only path; no RF or iGate forwarding from the tracker.
        if(!c.net)return false
        return (link?.send(p.line())==true).also{if(it)AprsCheck.sent(false,p)}
    }
    private fun notification(message:String):Notification{
        val open=PendingIntent.getActivity(this,7614,Intent(this,MainActivity::class.java).apply{
            putExtra("open_aprs",true);addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,7615,Intent(this,AprsTrackerService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(applicationInfo.icon)
            .setContentTitle(Tr.of(if(config?.rf!=null&&config?.net==true)"Radio & IoT • tracker APRS internet și radio" else if(config?.rf!=null)"Radio & IoT • tracker APRS radio" else "Radio & IoT • tracker APRS-IS")).setContentText(Tr.of(message))
            .setStyle(Notification.BigTextStyle().bigText(message)).setContentIntent(open)
            .addAction(Notification.Action.Builder(applicationInfo.icon,"Oprește",stop).build())
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }
    private fun updateNotification(){
        val s=AprsTrackerState
        val message="${s.status} · ${s.gpsStatus} · "+(if(s.publish&&s.verified)(if(s.rf&&s.net)"Beacon și emisie permise" else if(s.rf)"Emisie permisă" else "Beacon permis") else if(s.publish)(if(s.rf)"Aștept TNC-ul" else "Beacon: aștept verificare") else "RX fără beacon")+(if(config?.watch==true&&s.publish&&s.lastQueuedAt>0)AprsCheck.proof.words(s.rf,System.currentTimeMillis()).let{if(it.isEmpty())"" else " · $it"} else if(s.heardAt>0)" · repetat de ${s.heardVia}" else "")+" · mesaje ${s.receivedMessages}"
        if(message!=lastNotification){lastNotification=message;getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(message))}
    }
    override fun onDestroy(){
        main.removeCallbacksAndMessages(null);net?.let{it.generation++};radio?.let{it.generation++};link?.close();link=null;kiss?.close();kiss=null;config=null;AprsCheck.drop(this)
        AprsStore.flush();wake?.let{runCatching{it.release()}};wake=null
        if(listening)runCatching{getSystemService(LocationManager::class.java).removeUpdates(gps)}
        if(AprsTrackerState.service===this){
            AprsTrackerState.service=null;AprsTrackerState.active=false;AprsTrackerState.fix=null
            AprsTrackerState.gpsStatus="GPS oprit"
            if(!AprsTrackerState.status.startsWith("Tracker indisponibil"))AprsTrackerState.status="Oprit"
        }
        AprsTrackerState.starting=false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
