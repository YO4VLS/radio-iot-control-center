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
    val minutes:Int,val symbol:String,val comment:String,val publish:Boolean,val smart:Boolean=false){
    fun validate(){
        require(AprsProtocol.validCall(call)&&call.any(Char::isDigit)&&call.any(Char::isLetter)){"Indicativ autorizat necesar"}
        require(host.isNotBlank()&&host.length<=253&&host.none{it.isWhitespace()||it=='/'||it=='@'}&&port in 1..65535){"Server/port invalid"}
        require(pass.matches(Regex("-1|[0-9]{1,6}"))&&(!publish||pass!="-1")){"Passcode propriu necesar pentru publicare"}
        require(filter.length<=200&&filter.none{it=='\r'||it=='\n'}){"Filtru invalid"}
        require(minutes in 2..60&&symbol.length==2){"Interval/simbol invalid"}
        AprsProtocol.beacon(0.0,0.0,symbol[0],symbol[1],comment)
    }
}
data class TrackerEvent(val seq:Long,val packet:AprsPacket,val time:Long)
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
    internal var service:AprsTrackerService?=null
    private var seq=0L
    private val recent=ArrayDeque<TrackerEvent>()
    private val messages=ArrayDeque<TrackerEvent>()
    private val positions=linkedMapOf<String,TrackerEvent>()
    internal fun begin(c:TrackerConfig){
        clearHistory();call=c.call;publish=c.publish;verified=false;lastQueuedAt=0;fix=null;gpsStatus="Aștept GPS"
        status="Conectare…";starting=false;active=true
    }
    fun clearHistory(){recent.clear();messages.clear();positions.clear();receivedMessages=0}
    internal fun record(p:AprsPacket){
        val e=TrackerEvent(++seq,p,System.currentTimeMillis())
        AprsWx.readings(p,e.time).forEach(WeatherData::add);recent.addLast(e);while(recent.size>500)recent.removeFirst()
        if(AprsMapPoint.deleted(p))positions.remove(AprsMapPoint.key(p))
        else if(AprsProtocol.position(p)!=null){
            val key=AprsMapPoint.key(p);positions.remove(key);positions[key]=e
            while(positions.size>200)positions.remove(positions.keys.first())
        }
        AprsProtocol.readMessage(p.info)?.takeIf{AprsProtocol.normalize(it.to)==call}?.let{m->
            messages.addLast(e);while(messages.size>60)messages.removeFirst()
            if(m.ack==null)receivedMessages++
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
        starting=true
        try{
            val i=Intent(context,AprsTrackerService::class.java).apply{
                action=AprsTrackerService.START
                putExtra("call",c.call);putExtra("host",c.host);putExtra("port",c.port);putExtra("pass",c.pass)
                putExtra("filter",c.filter);putExtra("minutes",c.minutes);putExtra("symbol",c.symbol)
                putExtra("comment",c.comment);putExtra("publish",c.publish);putExtra("smart",c.smart)
            }
            context.startForegroundService(i)
        }catch(e:Exception){starting=false;throw e}
    }
    fun stop(context:Context){context.stopService(Intent(context,AprsTrackerService::class.java));starting=false}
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
    private var generation=0
    private var nextConnect=0L
    private var retryDelay=15_000L
    private var lastBeacon=0L
    private var lastHeading:Double?=null
    private var lastNotification=""
    private var listening=false
    private val gps=object:LocationListener{
        override fun onLocationChanged(loc:Location){
            AprsTrackerState.fix=Location(loc)
            AprsTrackerState.gpsStatus=if(AprsTrackerState.freshFix()!=null)"GPS ±${loc.accuracy.toInt()} m" else "GPS imprecis/vechi"
        }
        override fun onProviderEnabled(provider:String){AprsTrackerState.gpsStatus="Aștept GPS"}
        override fun onProviderDisabled(provider:String){AprsTrackerState.fix=null;AprsTrackerState.gpsStatus="GPS dezactivat"}
        override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?){}
    }
    private val tick=object:Runnable{
        override fun run(){
            val c=config?:return
            val now=SystemClock.elapsedRealtime()
            if(link?.isClosed!=false&&now>=nextConnect)connect(c,now)
            AprsTrackerState.verified=link?.verified==true
            if(AprsTrackerState.freshFix()==null&&AprsTrackerState.gpsStatus.startsWith("GPS ±"))AprsTrackerState.gpsStatus="Aștept fix GPS recent"
            if(c.publish&&AprsTrackerState.verified){
                AprsTrackerState.freshFix()?.let{loc->
                    val speed=loc.speed.toDouble().takeIf{loc.hasSpeed()&&(!loc.hasSpeedAccuracy()||loc.speedAccuracyMetersPerSecond<=3f)}
                    val bearing=loc.bearing.toDouble().takeIf{loc.hasBearing()&&(!loc.hasBearingAccuracy()||loc.bearingAccuracyDegrees<=30f)}
                    val due=lastBeacon==0L||if(c.smart)SmartBeacon.due(now-lastBeacon,speed,bearing,lastHeading,c.minutes)else now-lastBeacon>=c.minutes*60000L
                    if(!due)return@let
                    val info=AprsProtocol.beacon(loc.latitude,loc.longitude,c.symbol[0],c.symbol[1],c.comment)
                    if(send(AprsPacket(c.call,"APZRIO",listOf("TCPIP*"),info))){
                        AprsTrackerState.lastQueuedAt=System.currentTimeMillis();lastBeacon=now;lastHeading=bearing
                    }
                }
            }
            updateNotification()
            main.postDelayed(this,3000)
        }
    }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        if(intent?.action==STOP){stopSelf();return START_NOT_STICKY}
        if(intent?.action!=START||config!=null){if(config==null)stopSelf();return START_NOT_STICKY}
        try{
            val c=TrackerConfig(intent.getStringExtra("call").orEmpty(),intent.getStringExtra("host").orEmpty(),
                intent.getIntExtra("port",0),intent.getStringExtra("pass").orEmpty(),intent.getStringExtra("filter").orEmpty(),
                intent.getIntExtra("minutes",0),intent.getStringExtra("symbol").orEmpty(),intent.getStringExtra("comment").orEmpty(),intent.getBooleanExtra("publish",false),intent.getBooleanExtra("smart",false))
            c.validate()
            require(checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED){"Permisiune GPS precis necesară"}
            val lm=getSystemService(LocationManager::class.java)
            require(lm.isProviderEnabled(LocationManager.GPS_PROVIDER)){"Activează GPS-ul telefonului"}
            config=c;AprsTrackerState.service=this;AprsTrackerState.begin(c)
            val manager=getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,"Tracker APRS-IS",NotificationManager.IMPORTANCE_LOW))
            val n=notification("Conectare APRS-IS…")
            if(Build.VERSION.SDK_INT>=29)startForeground(NOTIFICATION,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(NOTIFICATION,n)
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER,if(c.smart)5000L else 15000L,0f,gps,Looper.getMainLooper());listening=true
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
    internal fun send(p:AprsPacket):Boolean {
        val c=config?:return false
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
            .setContentTitle("Radio & IoT • tracker APRS-IS").setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message)).setContentIntent(open)
            .addAction(Notification.Action.Builder(applicationInfo.icon,"Oprește",stop).build())
            .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE).build()
    }
    private fun updateNotification(){
        val s=AprsTrackerState
        val message="${s.status} · ${s.gpsStatus} · "+(if(s.publish&&s.verified)"Beacon permis" else if(s.publish)"Beacon: aștept verificare" else "RX fără beacon")+" · mesaje ${s.receivedMessages}"
        if(message!=lastNotification){lastNotification=message;getSystemService(NotificationManager::class.java).notify(NOTIFICATION,notification(message))}
    }
    override fun onDestroy(){
        main.removeCallbacksAndMessages(null);generation++;link?.close();link=null;config=null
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
