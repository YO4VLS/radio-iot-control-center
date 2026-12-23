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
    val minutes:Int,val symbol:String,val comment:String,val publish:Boolean,val smart:Boolean=false,val rf:TrackerRf?=null){
    fun validate(){
        require(AprsProtocol.validCall(call)&&call.any(Char::isDigit)&&call.any(Char::isLetter)){"Indicativ autorizat necesar"}
        require(minutes in 2..60&&symbol.length==2){"Interval/simbol invalid"}
        val info=AprsProtocol.beacon(0.0,0.0,symbol[0],symbol[1],comment)
        if(rf!=null){
            rf.tnc.validate();AprsPath.refusal(rf.path)?.let{throw IllegalArgumentException(it)}
            require(!rf.fixed||minutes>=10){"Stație fixă: interval de cel puțin 10 minute"}
            require(AprsProtocol.encode(AprsPacket(call,"APZRIO",rf.path,info)).size<=180){"Cadru prea mare pentru TNC portabil"}
            return
        }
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
    var status="Oprit";internal set
    var gpsStatus="GPS oprit";internal set
    var verified=false;internal set
    var call="";internal set
    var publish=false;internal set
    var fix:Location?=null;internal set
    var lastQueuedAt=0L;internal set
    var receivedMessages=0;internal set
    /** The session uses a radio TNC instead of the internet. */
    var rf=false;internal set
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
        clearHistory();call=c.call;rf=c.rf!=null;heardVia="";heardAt=0;publish=c.publish;verified=false;lastQueuedAt=0;fix=null;gpsStatus="Aștept GPS"
        status="Conectare…";starting=false;active=true
    }
    fun clearHistory(){recent.clear();messages.clear();positions.clear();receivedMessages=0}
    internal fun record(p:AprsPacket,radio:Boolean=false){
        if(radio&&p.source==call){val via=AprsPath.digipeater(p)?:return;heardVia=via;heardAt=System.currentTimeMillis()}
        val e=TrackerEvent(++seq,p,System.currentTimeMillis(),radio)
        AprsStore.book.add(p,radio,e.time,call);AprsStore.changed()
        AprsWx.readings(p,e.time).forEach(WeatherData::add);recent.addLast(e);while(recent.size>500)recent.removeFirst()
        if(AprsMapPoint.deleted(p))positions.remove(AprsMapPoint.key(p))
        else if(AprsProtocol.position(p)!=null){
            val key=AprsMapPoint.key(p);positions.remove(key);positions[key]=e
            while(positions.size>200)positions.remove(positions.keys.first())
        }
        AprsProtocol.readMessage(p.info)?.takeIf{AprsProtocol.normalize(it.to)==call}?.let{m->
            messages.addLast(e);while(messages.size>60)messages.removeFirst()
            if(m.ack==null){receivedMessages++
                // A station repeats a message until it is confirmed; the same text is announced once.
                service?.let{s->if(announced.add(p.source+"|"+(m.id?:m.text))){if(announced.size>200)announced.remove(announced.first());AlertCenter.post(s,AlertKind.APRS,"aprs",p.source.hashCode(),"Mesaj APRS de la ${p.source}",m.text)}}}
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
        c.rf?.tnc?.takeIf{it.kind==TncKind.USB}?.let{t->require(trackerUsb(context,t)!=null){"Conectează întâi TNC-ul USB din Setări și conexiuni și permite accesul"}}
        starting=true
        try{
            val i=Intent(context,AprsTrackerService::class.java).apply{
                action=AprsTrackerService.START
                putExtra("call",c.call);putExtra("host",c.host);putExtra("port",c.port);putExtra("pass",c.pass)
                putExtra("filter",c.filter);putExtra("minutes",c.minutes);putExtra("symbol",c.symbol)
                putExtra("comment",c.comment);putExtra("publish",c.publish);putExtra("smart",c.smart)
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
    private var kissReady=false
    private var wake:PowerManager.WakeLock?=null
    private lateinit var schedule:BeaconSchedule
    private var generation=0
    private var nextConnect=0L
    private var retryDelay=15_000L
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
        if(c.rf!=null){
            val ready=kiss?.ready==true
            if(ready&&!kissReady){retryDelay=15_000L;nextConnect=now+5_000L;schedule.connected(now)}
            if(!ready&&kissReady){AppLog.event(this,"APRS","TNC deconectat: ${AprsTrackerState.status}");nextConnect=now+5_000L}
            kissReady=ready
            if(c.rf.tnc.kind==TncKind.USB&&ready&&trackerUsb(this,c.rf.tnc)==null)kiss?.close()
            if(kiss?.isClosed!=false&&now>=nextConnect)connectRf(c.rf,now)
            AprsTrackerState.verified=ready&&kiss?.canSend==true
        }else{
            if(link?.isClosed!=false&&now>=nextConnect)connect(c,now)
            val ok=link?.verified==true
            if(ok&&!kissReady)schedule.connected(now)
            kissReady=ok;AprsTrackerState.verified=ok
        }
        if(AprsTrackerState.freshFix()==null&&AprsTrackerState.gpsStatus.startsWith("GPS ±"))AprsTrackerState.gpsStatus="Aștept fix GPS recent"
        if(c.publish&&AprsTrackerState.verified)AprsTrackerState.freshFix()?.let{loc->
            val speed=loc.speed.toDouble().takeIf{loc.hasSpeed()&&(!loc.hasSpeedAccuracy()||loc.speedAccuracyMetersPerSecond<=3f)}
            val bearing=loc.bearing.toDouble().takeIf{loc.hasBearing()&&(!loc.hasBearingAccuracy()||loc.bearingAccuracyDegrees<=30f)}
            if(!schedule.due(now,speed,bearing))return@let
            val info=AprsProtocol.beacon(loc.latitude,loc.longitude,c.symbol[0],c.symbol[1],c.comment)
            if(send(AprsPacket(c.call,"APZRIO",c.rf?.path?:listOf("TCPIP*"),info))){
                AprsTrackerState.lastQueuedAt=System.currentTimeMillis();schedule.sent(now,bearing)
                if(c.rf!=null)AppLog.event(this,"APRS","Beacon predat TNC (emisie neconfirmată)")
            }
        }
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
                intent.getStringExtra("tnc")?.let{TrackerRf(Tnc.parse(it)?:error("TNC invalid"),AprsPath.parse(intent.getStringExtra("path").orEmpty()),intent.getBooleanExtra("fixed",false))})
            c.validate()
            require(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED){"Permisiune GPS precis necesară"}
            val lm=getSystemService(LocationManager::class.java)
            require(lm.isProviderEnabled(LocationManager.GPS_PROVIDER)){"Activează GPS-ul telefonului"}
            AprsStore.open(this);schedule=BeaconSchedule(c.minutes,c.smart);config=c;AprsTrackerState.service=this;AprsTrackerState.begin(c)
            val manager=getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Tracker APRS",NotificationManager.IMPORTANCE_LOW))
            val n=notification(if(c.rf!=null)"Conectare TNC…" else "Conectare APRS-IS…")
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or
                (if(c.rf!=null&&c.rf.tnc.kind!=TncKind.TCP)ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0))
            else startForeground(NOTIFICATION,n)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,if(c.smart)5000L else 15000L,0f,gps,Looper.getMainLooper());listening=true
            if(c.rf!=null){
                // The radio link has to be served between GPS positions too; released when the tracker stops.
                @Suppress("WakelockTimeout") run{wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"RadioIoT:aprs").apply{setReferenceCounted(false);acquire()}}
                // The TNC accepts one connection; the screen has just released it.
                nextConnect=SystemClock.elapsedRealtime()+1_500L
            }
            main.post(tick)
        }catch(e:Exception){
            AprsTrackerState.status="Tracker indisponibil: "+(e.message?:e.javaClass.simpleName)
            AprsTrackerState.starting=false;stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun connect(c:TrackerConfig,now:Long){
        link?.close();val gen=++generation
        AprsTrackerState.status="Conectare / reconectare…";AprsTrackerState.verified=false
        nextConnect=now+retryDelay;retryDelay=(retryDelay*2).coerceAtMost(120_000L)
        val l=AprsIsLink({p->main.post{if(gen==generation&&config!=null)AprsTrackerState.record(p)}},
            {s->main.post{if(gen==generation&&config!=null){
                AprsTrackerState.status=s
                AprsTrackerState.verified=link?.verified==true
                if(s=="APRS-IS verificat"||s=="APRS-IS RX-only"){retryDelay=15_000L;nextConnect=SystemClock.elapsedRealtime()+15_000L}
            }}})
        link=l;l.connect(c.host,c.port,c.call,c.pass,c.filter)
    }
    private fun connectRf(rf:TrackerRf,now:Long){
        kiss?.close();val gen=++generation;kissReady=false
        AprsTrackerState.status="Conectare ${rf.tnc.name}…";AprsTrackerState.verified=false
        nextConnect=now+retryDelay;retryDelay=(retryDelay*2).coerceAtMost(120_000L)
        val decoder=KissDecoder{cmd,frame->if(cmd and 15==0)AprsProtocol.decode(frame)?.let{p->main.post{if(gen==generation&&config!=null)AprsTrackerState.record(p,true)}}}
        val data:(ByteArray)->Unit={b->synchronized(decoder){decoder.feed(b)}}
        val say:(String)->Unit={s->main.post{if(gen==generation&&config!=null)AprsTrackerState.status=s}}
        try{
            kiss=when(rf.tnc.kind){
                TncKind.TCP->StreamKissLink(data,say).also{it.tcp(rf.tnc.target,rf.tnc.port)}
                TncKind.USB->{val d=trackerUsb(this,rf.tnc)?:error("TNC USB absent; reconectează-l și pornește din nou trackerul");UsbKissLink(data,say).also{it.open(getSystemService(android.hardware.usb.UsbManager::class.java),d,rf.tnc.port)}}
                else->{
                    val adapter=getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.takeIf{it.isEnabled}?:error("Bluetooth oprit")
                    val d=adapter.getRemoteDevice(rf.tnc.target.uppercase(Locale.ROOT))
                    if(rf.tnc.kind==TncKind.BLE)BleKissLink(this,data,say).also{it.connect(d)} else StreamKissLink(data,say).also{it.classic(d)}
                }
            }
        }catch(e:Exception){kiss=null;AprsTrackerState.status=e.message?:"TNC indisponibil"}
    }
    internal fun send(p:AprsPacket):Boolean {
        val c=config?:return false
        if(c.rf!=null){
            // Only our own packets, only on the confirmed path, only when transmission was allowed for this session.
            if(!c.publish||p.source!=c.call||p.path!=c.rf.path)return false
            val raw=AprsProtocol.encode(p);if(raw.size>180)return false
            return kiss?.takeIf{it.canSend}?.send(KissDecoder.encode(raw))==true
        }
        // Explicit Internet-only path; no RF or iGate forwarding from the tracker.
        if(p.source!=c.call||p.path!=listOf("TCPIP*"))return false
        return link?.send(p.line())==true
    }
    private fun notification(message:String):Notification{
        val open=PendingIntent.getActivity(this,7614,Intent(this,MainActivity::class.java).apply{
            putExtra("open_aprs",true);addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        },PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop=PendingIntent.getService(this,7615,Intent(this,AprsTrackerService::class.java).setAction(STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this,CHANNEL).setSmallIcon(applicationInfo.icon)
            .setContentTitle(if(config?.rf!=null)"Radio & IoT • tracker APRS radio" else "Radio & IoT • tracker APRS-IS").setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message)).setContentIntent(open)
            .addAction(Notification.Action.Builder(applicationInfo.icon,"Oprește",stop).build())
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }
    private fun updateNotification(){
        val s=AprsTrackerState
        val message="${s.status} · ${s.gpsStatus} · "+(if(s.publish&&s.verified)(if(s.rf)"Emisie permisă" else "Beacon permis") else if(s.publish)(if(s.rf)"Aștept TNC-ul" else "Beacon: aștept verificare") else "RX fără beacon")+(if(s.heardAt>0)" · repetat de ${s.heardVia}" else "")+" · mesaje ${s.receivedMessages}"
        if(message!=lastNotification){lastNotification=message;getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(message))}
    }
    override fun onDestroy(){
        main.removeCallbacksAndMessages(null);generation++;link?.close();link=null;kiss?.close();kiss=null;config=null
        AprsStore.flush();wake?.let{runCatching{it.release()}};wake=null
        if(listening)runCatching{getSystemService(LocationManager::class.java).removeUpdates(gps)}
        if(AprsTrackerState.service===this){
            AprsTrackerState.service=null;AprsTrackerState.active=false;AprsTrackerState.verified=false;AprsTrackerState.fix=null
            AprsTrackerState.gpsStatus="GPS oprit"
            if(!AprsTrackerState.status.startsWith("Tracker indisponibil"))AprsTrackerState.status="Oprit"
        }
        AprsTrackerState.starting=false
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
