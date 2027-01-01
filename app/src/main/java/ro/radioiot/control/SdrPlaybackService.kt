package ro.radioiot.control

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbManager
import android.media.*
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.*
import java.io.DataInputStream
import java.io.Serializable
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.*

/** Immutable receiver configuration; only an explicit user action can start RX. */
data class SdrConfig(
    val source:String,val deviceName:String?,val host:String,val port:Int,val hz:Long,val center:Long,val rate:Int,
    val mode:RxMode,val gain:Int?,val ppm:Int,val direct:Int?,val lna:Int,val vga:Int,
    val aprs:Boolean,val adsb:Boolean,val ook:Boolean,val dtmf:Boolean,val rds:Boolean,
    val volume:Float,val squelch:Float,val ais:Boolean=false,val live:LiveMode=LiveMode.OFF,val hackPpm:Double=0.0,
    /** HackRF gain follows the signal; [lna] and [vga] are then not used. */
    val hackAuto:Boolean=false,
    /** HackRF input amplifier, only when the owner asked for it. */
    val hackAmp:Boolean=false,
    /** RTL-SDR gain follows the samples instead of the automatic mode of the tuner; only without a fixed [gain]. */
    val rtlSmart:Boolean=false,
    /** Reads the names of a DAB multiplex centred in the band; used only by [DabRun]. */
    val dab:Boolean=false
):Serializable{
    /** True when [o] needs the same open receiver: only values that can be changed on the way differ. */
    fun sameStream(o:SdrConfig)=copy(hz=o.hz,center=o.center,mode=o.mode,gain=o.gain,lna=o.lna,vga=o.vga,hackAuto=o.hackAuto,hackAmp=o.hackAmp,rtlSmart=o.rtlSmart,aprs=o.aprs,adsb=o.adsb,ook=o.ook,dtmf=o.dtmf,rds=o.rds,volume=o.volume,squelch=o.squelch,ais=o.ais,live=o.live,dab=o.dab)==o
    /** The gain is set by [RtlGain]. */
    internal val follows get()=rtlSmart&&gain==null&&source=="rtl-native"&&(direct?:0)==0
    /** What the decoders depend on; another value builds them again. */
    internal val decoders get()=listOf(aprs,adsb,ook,dtmf,rds,ais,live,dab)
    val title:String get()=when(source){"hack"->"HackRF USB";"rtl"->"SDR Driver";"rtl-native"->"RTL-SDR USB";else->"RTL-TCP"}
}
data class SdrSnapshot(
    val id:Long=0,val config:SdrConfig?=null,val active:Boolean=false,val playing:Boolean=false,
    val tuned:Long=0,val status:String="Oprit",val frame:FloatArray?=null,val journal:String="",val rds:String="",
    /** Measured samples per second and samples dropped since the start. */
    val flow:Double=0.0,val lost:Long=0,
    /** Breaks of the player since it started and their probable cause. */
    val underruns:Int?=null,val cause:String?=null,
    /** What to do about a signal that fills or does not reach the converter, and what the decoders gave. */
    val rf:String?=null,val overload:Boolean=false,val decoded:String="",
    /** CTCSS tone heard now in NFM, Hz. */
    val tone:Double?=null,
    /** Band shown by [frame]; it differs from the wanted one for a moment after a move. */
    val frameCenter:Long=0,
    /** Power in the received channel, dBFS. */
    val level:Float?=null,
    /** An FM broadcast is heard in stereo now. */
    val stereo:Boolean=false
)
object SdrPlayback {
    @Volatile var snapshot=SdrSnapshot();internal set
    /** Automatic HackRF gain in use now, LNA and VGA in dB. */
    @Volatile var hackGain:Pair<Int,Int>?=null;internal set
    @Volatile internal var instance:SdrPlaybackService?=null
    @Volatile var capture:SdrCapture?=null
    /** Satellite whose Doppler shift is applied inside the receiver; stays active when its screen is closed. */
    @Volatile var track:SatTrack?=null
    @Volatile var meter:FrequencyMeter?=null
    /** The analysis of one signal, while it runs. */
    @Volatile var probe:SignalProbe?=null
    @Volatile var volume=.45f
    @Volatile var squelch=-100f
    /** In NFM only a transmission with this CTCSS tone is heard; null lets everything through. */
    @Volatile var toneFilter:Double?=null
    /** Channel filters chosen by the user, for each mode; the others are the usual ones. */
    @Volatile var filters:Map<RxMode,IntRange> =emptyMap()
    /** Stereo for FM broadcasts, when their pilot is good enough. */
    @Volatile var stereo=true
    /** Asks the receiver to forget the decoded texts. */
    @Volatile internal var wipe=false
    fun clearJournal(){wipe=true;snapshot=snapshot.copy(journal="")}
    /** Set while [FmSearch] moves the receiver: the loudspeaker is silent. */
    @Volatile internal var searching=false
    @Volatile internal var tuned=0L
    @Volatile internal var mode=RxMode.SPECTRUM
    @Volatile internal var playing=false
    private val ids=AtomicLong()
    internal fun id()=ids.incrementAndGet()
    fun start(context:Context,c:SdrConfig,quiet:Boolean=false){
        require(c.rate in 250000..20000000&&c.hz>0&&c.center>0) { "Configurație SDR invalidă: rată ${c.rate}, frecvență ${c.hz}, centru ${c.center}" }
        context.startForegroundService(Intent(context,SdrPlaybackService::class.java).setAction(SdrPlaybackService.START).putExtra("config",c).putExtra("quiet",quiet))
    }
    fun stop(context:Context){
        if(instance!=null)instance?.stopReceiver("Oprit") else context.stopService(Intent(context,SdrPlaybackService::class.java))
    }
    fun toggle(){instance?.setPlayer(!playing)}
    fun tune(hz:Long):Long{
        val c=snapshot.config?:return hz
        if(!snapshot.active)return hz
        val h=hz.coerceIn(c.center-(c.rate*.36).toLong(),c.center+(c.rate*.36).toLong())
        tuned=h;return h
    }
    /** Applies another frequency, band, mode, gain or decoder without stopping the receiver. False when it has to be started again. */
    fun change(c:SdrConfig):Boolean{
        val s=snapshot;val old=s.config?:return false;val service=instance?:return false
        if(!s.active||!old.sameStream(c))return false
        val sound=old.mode==RxMode.SPECTRUM&&c.mode!=RxMode.SPECTRUM&&c.mode!=RxMode.NFM_DATA
        if(c.mode==RxMode.SPECTRUM)service.setPlayer(false)
        tuned=c.hz;mode=c.mode;snapshot=snapshot.copy(config=c,tuned=c.hz,tone=null)
        service.apply(c)
        if(old.mode!=c.mode){AppLog.event(service,"SDR","mod ${old.mode.name} → ${c.mode.name}");if(old.mode==RxMode.SPECTRUM||c.mode==RxMode.SPECTRUM)service.retype(c.mode)}
        if(sound)service.setPlayer(true)
        return true
    }
    fun record(iq:Boolean):Boolean{
        val s=snapshot;val c=s.config?:return false
        if(!s.active||(!iq&&c.mode==RxMode.SPECTRUM))return false
        capture?.stop();capture=SdrCapture(iq,c.center,c.rate);return true
    }
}

/** Status text: exception type, message and up to three ro.radioiot frames, innermost first. */
internal fun sdrErrorText(e:Throwable):String{
    val frames=e.stackTrace.filter{it.className.startsWith("ro.radioiot.control")}.take(3)
    val where=frames.joinToString(" <- "){"${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}"}
    return "${e::class.java.simpleName}: ${e.message?:"sem detalii"} [$where]"
}

/** Service owns USB/TCP, DSP and PCM; no Activity or View reference is retained. */
class SdrPlaybackService:Service(){
    companion object{
        const val START="ro.radioiot.control.SDR_START"
        private const val TOGGLE="ro.radioiot.control.SDR_TOGGLE"
        private const val STOP="ro.radioiot.control.SDR_STOP"
        private const val CHANNEL="sdr_receiver"
        private const val NOTE=7701
        /** How often a HackRF is asked about its own losses. */
        private const val BOARD_NS=5_000_000_000L
        private val executor=Executors.newSingleThreadExecutor{r->Thread(r,"RadioIoT-DSP")}
    }
    private val main=Handler(Looper.getMainLooper())
    private var current:Receiver?=null
    private var wake:PowerManager.WakeLock?=null
    private var session:MediaSession?=null
    private var focus:AudioFocusRequest?=null
    /** Silent only until Android gives the sound back. */
    private var waiting=false
    private var foreground=false
    private var ticks=0
    private val audioManager by lazy{getSystemService(AudioManager::class.java)}
    private val manager by lazy{getSystemService(NotificationManager::class.java)}
    private val usb by lazy{getSystemService(UsbManager::class.java)}
    private val noisy=object:BroadcastReceiver(){override fun onReceive(c:Context?,i:Intent?){
        if(i?.action==AudioManager.ACTION_AUDIO_BECOMING_NOISY)setPlayer(false)
        if(i?.action==UsbManager.ACTION_USB_DEVICE_DETACHED){
            @Suppress("DEPRECATION") val dev=i.getParcelableExtra<android.hardware.usb.UsbDevice>(UsbManager.EXTRA_DEVICE)
            if(dev!=null&&dev.deviceName==current?.config?.deviceName)stopReceiver("Receptorul USB a fost deconectat")
        }
    }}
    private val tick=object:Runnable{override fun run(){
        if(current==null)return
        // The measured flow once after the start and then every five minutes shows whether reception really works.
        if(ticks==4||ticks>0&&ticks%150==0)AppLog.event(this@SdrPlaybackService,"SDR","stare după ${ticks*2} s: "+SdrPlayback.snapshot.status.lines().joinToString(" · ")+(if(SdrPlayback.playing)" · volum media ${audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)}/${audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}" else " · audio oprit"))
        ticks++;watch()
        updateNotification();main.postDelayed(this,2000)
    }}
    private var lostBefore=0L;private var bad=0
    /** A reception that runs but brings nothing useful must leave a trace too. Two readings in a row, so that a change of frequency does not count. */
    private fun watch(){
        val s=SdrPlayback.snapshot;val c=s.config?:return;if(ticks<4){lostBefore=s.lost;bad=0;return}
        val lost=(s.lost-lostBefore)/(c.rate*2.0);lostBefore=s.lost
        val why=LogTrail.reception(s.flow,c.rate,lost,s.playing,audioManager.getStreamVolume(AudioManager.STREAM_MUSIC))
        if(why==null)bad=0 else if(++bad>=2)AppLog.problem("SDR","$why · ${c.title}")
    }
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onCreate(){
        super.onCreate();SdrPlayback.instance=this
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Radio SDR • recepție",NotificationManager.IMPORTANCE_LOW))
        val filter=IntentFilter().apply{addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY);addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)}
        if(Build.VERSION.SDK_INT>=33)registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED)else registerReceiver(noisy,filter)
        session=MediaSession(this,"RadioIoT-SDR").apply{
            setCallback(object:MediaSession.Callback(){
                override fun onPlay(){if(!PassPanel.headset())setPlayer(true)}
                override fun onPause(){if(!PassPanel.headset())setPlayer(false)}
                override fun onStop(){stopReceiver("Oprit")}
            },main);isActive=true
        }
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int{
        when(intent?.action){
            STOP->{stopReceiver("Oprit");return START_NOT_STICKY}
            TOGGLE->{if(current!=null)setPlayer(!SdrPlayback.playing)else stopSelf();return START_NOT_STICKY}
            START->Unit
            else->{if(current==null)stopSelf();return START_NOT_STICKY}
        }
        try{
            @Suppress("DEPRECATION") val c=intent.getSerializableExtra("config") as? SdrConfig?:error("Configurație absentă")
            current?.cancel();SdrPlayback.capture?.stop()
            releaseFocus()
            AppLog.event(this,"SDR","pornire ${c.title} · ${c.mode.name} · ${c.hz} Hz · rată ${c.rate} · centru ${c.center} Hz"+(if(c.source=="hack")" · câștig "+(if(c.hackAuto)"automat" else "LNA ${c.lna} + VGA ${c.vga} dB")+(if(c.hackAmp)" + amplificator" else "") else ""))
            val r=Receiver(SdrPlayback.id(),c);current=r
            SdrPlayback.volume=c.volume;SdrPlayback.squelch=c.squelch;SdrPlayback.tuned=c.hz;SdrPlayback.mode=c.mode;SdrPlayback.playing=false
            SdrPlayback.snapshot=SdrSnapshot(r.id,c,true,false,c.hz,"Pornesc receptorul…")
            // Start the foreground service BEFORE opening USB or requesting audio focus.
            val notification=notification()
            if(Build.VERSION.SDK_INT>=29){
                startForeground(NOTE,notification,types(c.mode))
            }else startForeground(NOTE,notification)
            foreground=true
            if(wake?.isHeld!=true)wake=getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"RadioIoT:SDR").apply{setReferenceCounted(false);acquire()}
            if(c.mode!=RxMode.SPECTRUM&&c.mode!=RxMode.NFM_DATA&&!intent.getBooleanExtra("quiet",false))setPlayer(true)
            executor.execute{r.run()}
            ticks=0;
            main.removeCallbacks(tick);main.post(tick)
        }catch(e:Exception){android.util.Log.e("RadioIoT-SDR","Pornire receptor eșuată",e);stopReceiver("Serviciu SDR: ${sdrErrorText(e)}")}
        return START_NOT_STICKY
    }
    /** Sound needs another type of foreground service than the spectrum alone. */
    internal fun retype(m:RxMode){
        if(!foreground||Build.VERSION.SDK_INT<29)return
        runCatching{startForeground(NOTE,notification(),types(m))}.onFailure{AppLog.problem("SDR","tip serviciu: ${it.message}")}
    }
    @android.annotation.TargetApi(29) private fun types(m:RxMode)=ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or (if(m!=RxMode.SPECTRUM)ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
    private fun releaseFocus(){focus?.let{audioManager.abandonAudioFocusRequest(it)};focus=null}
    internal fun apply(c:SdrConfig){current?.config=c}
    private fun soundMoved(change:Int){
        when(SoundFocus.of(change,SdrPlayback.playing,waiting)){
            SoundFocus.WAIT->{waiting=true;AppLog.event(this,"SDR","sunet întrerupt de altă aplicație; revine singur");hear(false)}
            SoundFocus.RESUME->{waiting=false;if(current!=null&&SdrPlayback.mode!=RxMode.SPECTRUM){AppLog.event(this,"SDR","sunetul a revenit");hear(true)}else releaseFocus()}
            SoundFocus.STOP->{AppLog.event(this,"SDR","altă aplicație a preluat sunetul");setPlayer(false)}
            SoundFocus.NOTHING->{}
        }
    }
    private fun hear(on:Boolean){SdrPlayback.playing=on;SdrPlayback.snapshot=SdrPlayback.snapshot.copy(playing=on);updateNotification()}
    internal fun setPlayer(on:Boolean){
        val r=current?:return
        if(!on&&waiting){waiting=false;releaseFocus()}
        if(SdrPlayback.mode==RxMode.SPECTRUM)return
        if(on==SdrPlayback.playing)return
        if(on){
            releaseFocus();waiting=false;var asked:AudioFocusRequest?=null
            val req=AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setOnAudioFocusChangeListener({change->if(focus===asked)soundMoved(change)},main).build()
            if(audioManager.requestAudioFocus(req)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){
                SdrPlayback.snapshot=SdrPlayback.snapshot.copy(status="Android nu a acordat focusul audio; încearcă Player.");AppLog.problem("SDR","Android nu a acordat focusul audio");return
            }
            asked=req;focus=req;SdrPlayback.playing=true
        }else{SdrPlayback.playing=false;releaseFocus()}
        SdrPlayback.snapshot=SdrPlayback.snapshot.copy(playing=SdrPlayback.playing)
        updateNotification()
    }
    private fun notification():Notification{
        val s=SdrPlayback.snapshot
        val open=PendingIntent.getActivity(this,7701,Intent(this,MainActivity::class.java).apply{putExtra("open_sdr",true);addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)},PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        fun action(a:String,code:Int)=PendingIntent.getService(this,code,Intent(this,SdrPlaybackService::class.java).setAction(a),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val label="${s.config?.title?:"SDR"} • %.4f MHz • ${s.config?.mode?.name?:""}".format(s.tuned/1e6)
        val b=Notification.Builder(this,CHANNEL).setSmallIcon(applicationInfo.icon).setContentTitle(Tr.of(label))
            .setContentText(Tr.of(if(s.playing)"Player activ · recepție în fundal" else "Recepție activă · audio oprit"))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
        val analog=s.config?.mode!=RxMode.SPECTRUM
        if(analog)b.addAction(Notification.Action.Builder(if(s.playing)android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,if(s.playing)"Pauză" else "Redă",action(TOGGLE,7702)).build())
        b.addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,"Oprește RX",action(STOP,7703)).build())
        if(analog)session?.let{ms->
            ms.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE,label).putString(MediaMetadata.METADATA_KEY_ARTIST,"Radio & IoT SDR").build())
            ms.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP).setState(if(s.playing)PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,PlaybackState.PLAYBACK_POSITION_UNKNOWN,if(s.playing)1f else 0f).build())
            b.setStyle(Notification.MediaStyle().setMediaSession(ms.sessionToken).setShowActionsInCompactView(0,1))
        }
        return b.build()
    }
    private fun updateNotification(){if(foreground&&current!=null)runCatching{manager.notify(NOTE,notification())}}
    internal fun stopReceiver(message:String){
        val r=current;current=null;r?.cancel()
        // The last measured flow, losses, level and audio state explain a silent or broken reception.
        val last=SdrPlayback.snapshot.takeIf{r!=null&&it.active}?.status?.lines()?.joinToString(" · ")?.takeIf{it!=message}?.let{" • ultima stare: $it"}.orEmpty()
        SdrPlayback.capture?.stop();RxRecorder.stop();SstvAuto.cut();SdrPlayback.playing=false;waiting=false;releaseFocus()
        SdrPlayback.snapshot=SdrPlayback.snapshot.copy(active=false,playing=false,status=message)
        if(message=="Oprit")AppLog.event(this,"SDR","oprit: $message$last") else AppLog.problem("SDR","oprit: $message$last")
        main.removeCallbacks(tick)
        if(wake?.isHeld==true)wake?.release();wake=null
        if(foreground){stopForeground(STOP_FOREGROUND_REMOVE);foreground=false}
        stopSelf()
    }
    override fun onDestroy(){
        if(SdrPlayback.instance===this){
            current?.cancel();current=null;SdrPlayback.capture?.stop();RxRecorder.stop();SstvAuto.cut();SdrPlayback.playing=false
            SdrPlayback.snapshot=SdrPlayback.snapshot.copy(active=false,playing=false)
            SdrPlayback.instance=null
        }
        releaseFocus();main.removeCallbacksAndMessages(null);if(wake?.isHeld==true)wake?.release();wake=null
        runCatching{unregisterReceiver(noisy)};session?.release();session=null
        super.onDestroy()
    }
    private fun publish(r:Receiver,transform:(SdrSnapshot)->SdrSnapshot){
        main.post{if(current===r)SdrPlayback.snapshot=transform(SdrPlayback.snapshot)}
    }

    /** Bounded IQ queue: USB reading is independent of CPU-heavy FFT/demodulation.
     * On overflow drop oldest chunks and reset DSP at the discontinuity rather than block the USB endpoint.
     */
    private data class Block(val data:ByteArray,val seq:Long,val endMs:Long,val center:Long)
    private inner class Receiver(val id:Long,start:SdrConfig){
        /** What is wanted now; the reading thread brings the receiver there between two blocks. */
        @Volatile var config=start
        @Volatile private var canceled=false
        @Volatile private var socket:Socket?=null
        @Volatile private var native:HackRfRx?=null
        @Volatile private var ended:String?=null
        @Volatile private var readerStatus="Inițializare USB/TCP…"
        private val clock=SampleClock(config.rate)
        @Volatile private var singleReads=false
        @Volatile private var boardLost=0L
        /** Gain asked by [RtlGain], tenths of dB. */
        @Volatile private var rtlNow:Int?=null
        @Volatile private var boardKnown=false
        private val total=AtomicLong();private val dropped=AtomicLong();private val reconnects=AtomicLong()
        private val size=if(config.rate>=8000000)65536 else 16384
        private val queue=ArrayBlockingQueue<Block>(48)
        private val pool=iqBlockPool(50,size)
        private val started=System.nanoTime()
        fun cancel(){canceled=true;runCatching{socket?.close()}}
        private fun read(){
            // The value of THREAD_PRIORITY_AUDIO: the display and the decoders may wait, the samples may not.
            runCatching{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)}
            var seq=0L;var attempts=0;var breaks=0L;var nextBoard=0L;var shortBefore:Long?=null;val auto=HackGain();val smart=RtlGain()
            while(!canceled){
                val begin=System.nanoTime();var at=config
                var s:Socket?=null;var h:HackRfRx?=null;var rtl:RtlNativeRx?=null
                try{
                    val input=if(config.source=="hack"){
                        val d=usb.deviceList[at.deviceName]?:error("HackRF deconectat")
                        require(usb.hasPermission(d)){"Permisiune USB absentă"}
                        h=HackRfRx.open(usb,d,at.center,at.rate,if(at.hackAuto)auto.lna else at.lna,if(at.hackAuto)auto.vga else at.vga,at.hackPpm,queued=true);native=h;shortBefore=h.shortfalls();nextBoard=System.nanoTime()+BOARD_NS;breaks=0L;if(at.hackAmp)h.amplifier(true);SdrPlayback.hackGain=if(at.hackAuto)auto.lna to auto.vga else null
                        DataInputStream(h)
                    }else if(config.source=="rtl-native"){
                        val d=usb.deviceList[config.deviceName]?:error("RTL-SDR deconectat")
                        rtl=RtlNativeRx.open(usb,d,at.center,at.rate,if(at.follows)smart.total else at.gain,at.ppm,at.direct);rtlNow=if(at.follows)smart.total else null
                        readerStatus=rtl.description
                        DataInputStream(rtl)
                    }else{
                        s=Socket();socket=s
                        RtlTcp.connect(s,at.host,at.port,at.center,at.rate,at.gain,at.ppm,at.direct)
                    }
                    if(rtl==null)readerStatus="Conectat"
                    while(!canceled){
                        val want=config
                        if(want!==at){
                            val before=at;at=want
                            if(want.hackAmp!=before.hackAmp)h?.amplifier(want.hackAmp)
                            if(want.gain!=before.gain||want.rtlSmart!=before.rtlSmart||want.lna!=before.lna||want.vga!=before.vga||want.hackAuto!=before.hackAuto){if(want.hackAuto){h?.gains(auto.lna,auto.vga);SdrPlayback.hackGain=auto.lna to auto.vga}else{h?.gains(want.lna,want.vga);SdrPlayback.hackGain=null};rtl?.gain(if(want.follows)smart.total else want.gain);rtlNow=if(rtl!=null&&want.follows)smart.total else null;s?.let{RtlTcp.gain(it,want.gain)}}
                            if(want.center!=before.center){
                                if(h!=null)h.retune(FreqCorrection.command(want.center,want.hackPpm)) else if(rtl!=null)rtl.retune(want.center) else s?.let{RtlTcp.tune(it,want.center)}
                                // Samples already on the way still belong to the old band.
                                var left=want.rate*2L*(if(s!=null)150 else 25)/1000;val waste=ByteArray(size)
                                while(left>0&&!canceled){input.readFully(waste);left-=size}
                                rtl?.checkLate();clock.pause()
                            }
                        }
                        val b=pool.poll()?:queue.poll()?.let{dropped.addAndGet(it.data.size/2L);it.data}?:ByteArray(size)
                        val asked=System.nanoTime()
                        try{input.readFully(b);if(s!=null)NetDelay.pause("RTL-TCP",(System.nanoTime()-asked)/1e6-b.size*500.0/at.rate,android.os.SystemClock.elapsedRealtime())}catch(e:Exception){pool.offer(b);throw e}
                        if(h!=null&&at.hackAuto&&auto.feed(b,at.rate)){h.gains(auto.lna,auto.vga);SdrPlayback.hackGain=auto.lna to auto.vga}
                        if(rtl!=null&&at.follows&&smart.feed(b,at.rate)){rtl.gain(smart.total);rtlNow=smart.total}
                        if(rtl!=null){val before=rtl.late;if(rtl.checkLate()){dropped.addAndGet(rtl.late-before);seq++};singleReads=!rtl.continuous}
                        if(h!=null){
                            if(h.breaks!=breaks){breaks=h.breaks;seq++};singleReads=!h.continuous
                            // The board itself counts the moments when it had no place for its samples.
                            val old=shortBefore
                            if(old!=null&&System.nanoTime()>=nextBoard){val v=h.shortfalls();if(v!=null&&v>old)boardLost+=v-old;shortBefore=v;boardKnown=v!=null;nextBoard=System.nanoTime()+BOARD_NS}
                        }
                        total.addAndGet(b.size/2L);clock.add(b.size/2,System.nanoTime())
                        val block=Block(b,++seq,System.currentTimeMillis(),at.center)
                        if(!queue.offer(block)){queue.poll()?.let{dropped.addAndGet(it.data.size/2L);pool.offer(it.data)}
                            if(!queue.offer(block)){dropped.addAndGet(b.size/2L);pool.offer(b)}}
                    }
                }catch(e:Exception){
                    if(canceled)break
                    clock.pause()
                    if(System.nanoTime()-begin>30_000_000_000L)attempts=0
                    attempts++;seq++
                    if(config.source in listOf("hack","rtl-native")&&usb.deviceList[config.deviceName]?.let{usb.hasPermission(it)}!=true){ended="${config.title} deconectat / fără permisiune";break}
                    if(attempts>3){ended="Eroare ${config.title}: ${e.message} (3 încercări de reconectare)";break}
                    reconnects.incrementAndGet();readerStatus="Reconectare ${attempts}/3: ${e.message}";AppLog.event(this@SdrPlaybackService,"SDR","reconectare: ${e.message}")
                    while(true){val old=queue.poll()?:break;dropped.addAndGet(old.data.size/2L);pool.offer(old.data)}
                    publish(this){it.copy(status=readerStatus)}
                }finally{runCatching{h?.close()};native=null;runCatching{rtl?.close()};runCatching{s?.close()};socket=null}
                if(!canceled)Thread.sleep(350L*attempts.coerceAtLeast(1))
            }
        }
        fun run(){
            if(canceled)return
            DiagMonitor.wake(this@SdrPlaybackService)
            val reader=Thread({try{read()}catch(e:Exception){if(!canceled)ended=e.message?:"Eroare citire"}},"RadioIoT-IQ").apply{isDaemon=true;start()}
            runCatching{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)}
            var mode=config.mode
            var audio:SdrAudio?=null;var lostBeforeAudio=0L
            // One consistent set of values for the whole processing of a block.
            var config=this.config;var center=config.center
            fun newLive()=if(config.live!=LiveMode.OFF&&config.live.required==mode)LiveRadioDecoder(config.live,getSharedPreferences("radio_iot",MODE_PRIVATE).getString("hamLocator","").orEmpty()).also{it.dial=config.hz;if(config.live==LiveMode.RS41)SondeStore.load(this@SdrPlaybackService);if(config.live==LiveMode.NAVTEX)NavStore.load(java.io.File(filesDir,"navtex.tsv"));if(config.live==LiveMode.WEFAX)FaxStore.open(this@SdrPlaybackService)} else null
            var live=newLive()
            val spectrum = SpectrumWorker()
            // Texts from the decoder threads; only the DSP thread changes the journal.
            val heardTexts=java.util.concurrent.ConcurrentLinkedQueue<String>()
            val decoded=DecoderLog(config.source);val guard=IqGuard();var warned=false
            val decoderFailed:(Exception)->Unit={heardTexts.add("Decodor oprit: ${sdrErrorText(it)}");AppLog.problem("SDR","decodor oprit: ${sdrErrorText(it)}")}
            val iqDecoders=DecoderWorker<ByteArray>("RadioIoT-decode-IQ",48,decoderFailed){b,free->(free?:ByteArray(b.size)).also{b.copyInto(it)}}
            // The demodulator gives a new array for each block and nobody changes it.
            val pcmDecoders=DecoderWorker<ShortArray>("RadioIoT-decode-PCM",250,decoderFailed)
            val power = getSystemService(PowerManager::class.java)
            var nextDisplayCheck = 0L
            var interactive = true
            try{
                var tuned=config.hz;var lastSeq=0L;var lastDraw=0L;var nextStats=0L;var journal="";var rdsText="";var rateAt=started;var rateCount=0L;var ms=0.0
                var text="";var got="";var nextText=0L;var textHz=0L;var textMode=mode
                val emit:(String)->Unit={message->journal=(journal+"\n"+message).takeLast(32000)}
                var rds=if(config.rds&&mode==RxMode.WFM)RdsDecoder{rdsText=it}else null
                var blockEndMs = 0L
                fun newAis() = if(config.ais && mode == RxMode.NFM) AisDecoder({ Traffic.book.add(it, tuned, System.currentTimeMillis()) }) { message ->
                    decoded.count("AIS",blockEndMs);emit(aisJournal(message, tuned, config.source, blockEndMs))
                } else null
                var ais = newAis()
                // Decoders were tuned for the usual filter; a narrower one is only for the ear.
                fun chosen()=if(config.ais||config.aprs||config.live!=LiveMode.OFF)null else SdrPlayback.filters[mode]
                var filter=chosen();var wide=SdrPlayback.stereo
                fun newDemod()=if(mode==RxMode.SPECTRUM)null else SdrDemodulator(config.rate,mode,(tuned-center).toDouble()-(if(mode==RxMode.USB)config.live.tone else 0.0),rds,ais,wide,filter)
                var demod=newDemod()
                fun newCtcss()=if(mode==RxMode.NFM)CtcssDetector{if(config.dtmf)emit(it)} else null
                var ctcss=newCtcss()
                // The settings are read here, on the DSP thread; the decoders are made on their own thread.
                fun newDecoders(){
                    val c=config;val m=mode;val hz=tuned
                    fun texts(kind:String,check:String=""):(String)->Unit={heardTexts.add(decoded.line(kind,check,it,hz,m.name,System.currentTimeMillis()))}
                    val offset=(tuned-center).toDouble()
                    val aprs=c.aprs&&m==RxMode.NFM;val dtmf=c.dtmf&&m!=RxMode.SPECTRUM;val sondes=c.live==LiveMode.RS41&&c.live.required==m
                    pcmDecoders.use(if(!aprs&&!dtmf&&!sondes)null else{{buildList<(ShortArray)->Unit>{
                        if(aprs)add(AfskAprs({f->SdrAprs.add(f)?.let{h->main.post{SdrAprs.store(this@SdrPlaybackService,h)}}},texts("APRS","CRC valid").let{say->{raw:String->say(Traffic.aprs(raw))}})::feed)
                        if(dtmf)add(DtmfDecoder(texts("DTMF"))::feed)
                        // Writes at most every 20 seconds; the list can be long.
                        if(sondes)add{SondeStore.save(this@SdrPlaybackService,System.currentTimeMillis())}
                    }}})
                    // The two AIS channels are 50 kHz apart; the second one is received here, from the same samples.
                    val twin=if(c.ais&&m==RxMode.NFM)when(hz){161_975_000L->162_025_000L;162_025_000L->161_975_000L;else->null}?.takeIf{abs(it-center)<c.rate*.4} else null
                    val twinOffset=((twin?:0L)-center).toDouble()
                    if(c.adsb)Traffic.book.here=LabPanel.fixed?:Station.locator(this@SdrPlaybackService).takeIf{HamMath.validLocator(it)}?.let(HamMath::center)
                    iqDecoders.use(if(!c.adsb&&!c.ook&&!c.dab&&twin==null)null else{{buildList<(ByteArray)->Unit>{
                        if(twin!=null){val other=AisDecoder({Traffic.book.add(it,twin,System.currentTimeMillis())}){message->System.currentTimeMillis().let{decoded.count("AIS",it);heardTexts.add(aisJournal(message,twin,c.source,it))}}
                            val radio=SdrDemodulator(c.rate,RxMode.NFM,twinOffset,null,other);add{radio.process(it,1f)}}
                        if(c.dab&&hz==center&&c.rate>=PanoSearch.RATE)add(DabDecoder(c.rate){DabBook.put(hz,it)}::feed)
                        if(c.adsb)add(AdsbDecoder({Traffic.book.add(it,1_090_000_000L,System.currentTimeMillis())},texts("ADS-B","CRC valid"))::feed)
                        if(c.ook){
                            add(OokDecoder(c.rate,.01,texts("OOK").let{say->{code:String->say("telecomandă sau senzor cu protocol necunoscut • $code")}})::feed)
                            val sensorTexts=texts("Senzor")
                            val sensors=WeatherRadio(c.rate,offset){f->sensorTexts(f.line());WeatherChoice.radio(f,System.currentTimeMillis())}
                            add{sensors.feed(it)}
                        }
                    }}})
                }
                newDecoders()
                var nextShift=0L;var shift=0.0
                while(!canceled){
                    if(!SdrPlayback.playing&&audio!=null){audio.close();audio=null}
                    val block=queue.poll(200,TimeUnit.MILLISECONDS)
                    if(block==null){if(ended!=null)break
                        publish(this){it.copy(status=readerStatus)};continue}
                    try{
                        blockEndMs = block.endMs
                        val bytes=block.data
                        // A frequency outside this block waits for the receiver, which is on its way there.
                        val newTune=SdrPlayback.tuned.let{if(abs(it-block.center)<config.rate*.45)it else if(block.center!=center)block.center else tuned};val newMode=SdrPlayback.mode;val wanted=this.config
                        if(newTune!=tuned||newMode!=mode||block.center!=center||wanted.decoders!=config.decoders||lastSeq!=0L&&block.seq!=lastSeq+1){
                            val other=wanted.live!=config.live;config=wanted;center=block.center
                            tuned=newTune;mode=newMode;
                            if(other){live?.close();live=null};if(live==null)live=newLive()
                            rds=if(config.rds&&mode==RxMode.WFM)RdsDecoder{rdsText=it}else null;rdsText=""
                            ais=newAis();filter=chosen();wide=SdrPlayback.stereo;demod=newDemod();ctcss=newCtcss();newDecoders()
                            live?.dial=tuned;live?.reset();nextShift=0L;SdrPlayback.meter?.reset();SdrPlayback.probe?.reset();SdrPlayback.capture?.stop();RadioAudioTap.discontinuity();SstvAuto.cut()
                        }
                        lastSeq=block.seq
                        val asks=chosen()
                        if(wide!=SdrPlayback.stereo&&mode==RxMode.WFM||asks!=filter&&(asks==null||filter==null)){filter=asks;wide=SdrPlayback.stereo;demod=newDemod();demod?.shift(shift)}
                        else if(asks!=filter&&asks!=null){filter=asks;demod?.width(asks)}
                        SdrPlayback.capture?.iq(bytes);SdrPlayback.meter?.feed(bytes);SdrPlayback.probe?.feed(bytes);guard.feed(bytes,config.rate)
                        if(!warned&&guard.overSeconds>=5){warned=true;AppLog.problem("SDR","suprasarcină RF: convertorul receptorului este plin")}
                        if(System.nanoTime()>=nextShift){nextShift=System.nanoTime()+100_000_000L;shift=SdrPlayback.track?.receive(System.currentTimeMillis(),tuned)?:0.0;demod?.shift(shift)}
                        if(demod!=null){
                            // A squelch would cut weak signals out of these decoders.
                            val pcm=demod.process(bytes,1f,if(config.live.tone>0&&mode==RxMode.USB)-200f else SdrPlayback.squelch);pcmDecoders.offer(pcm);ctcss?.feed(pcm)
                            // Only the loudspeaker is silenced; decoders and recordings keep the whole signal.
                            val only=SdrPlayback.toneFilter;val hushed=only!=null&&ctcss!=null&&ctcss?.current!=only
                            RadioAudioTap.feed(pcm);AudioScope.feed(pcm);SdrPlayback.capture?.pcm(pcm);if(RxRecorder.active)RxRecorder.feed(pcm.copyOf());if(SstvAuto.on&&mode!=RxMode.WFM)SstvAuto.feed(pcm.copyOf());if(config.live.required==mode){live?.feed(pcm,block.endMs);live?.drain{emit(decoded.slot(config.live.name,it,tuned,System.currentTimeMillis()))}}
                            if(SdrPlayback.playing){
                                try{val lanes=if(demod.side!=null)2 else 1;if(audio!=null&&audio.channels!=lanes){audio.close();audio=null};if(audio==null){audio=SdrAudio(lanes);lostBeforeAudio=dropped.get()};val v=if(hushed||SdrPlayback.searching)0f else SdrPlayback.volume;audio.write(pcm,v,demod.side)}
                                catch(e:Exception){audio?.close();audio=null;main.post{if(current===this){setPlayer(false);SdrPlayback.snapshot=SdrPlayback.snapshot.copy(status="Audio: ${e.message}")}}}
                            }
                        }
                        iqDecoders.offer(bytes)
                        if(SdrPlayback.wipe){SdrPlayback.wipe=false;journal=""}
                        while(true)emit(heardTexts.poll()?:break)
                        val now=System.nanoTime()
                        if(now >= nextDisplayCheck) {
                            interactive = power.isInteractive
                            nextDisplayCheck = now + 500_000_000L
                        }
                        val interval = SpectrumWorker.intervalNs(interactive, config.live != LiveMode.OFF)
                        if(now-lastDraw >= interval) {
                            lastDraw = now
                            spectrum.offer(bytes, block.center, config.source == "hack")
                        }
                        if(now>=nextStats){
                            nextStats=now+interval
                            if(now-rateAt>=1_000_000_000L){val samples=total.get();ms=(samples-rateCount)/((now-rateAt)/1e9)/1e6;rateCount=samples;rateAt=now}
                            val db=demod?.powerDbfs;val breaks=audio?.underruns;val cause=audio?.let{a->UnderrunCause.of(breaks?:0,dropped.get()-lostBeforeAudio,clock.missingPpm,a.maxGapMs)}
                            val now2=this.config;val rf=IqGuard.advice(guard.state,now2.source,if(now2.source=="hack")now2.hackAuto else now2.gain==null,now2.hackAmp)
                            // The picture moves 12 times a second; nobody reads texts that fast, and building them costs battery.
                            if(now>=nextText||tuned!=textHz||mode!=textMode){nextText=now+500_000_000L;textHz=tuned;textMode=mode;got=decoded.summary(System.currentTimeMillis())
                            val stats=audio?.let{a->a.diagnostics()+(cause?.let{"\nCauză probabilă a întreruperilor: $it"}?:"")}?:"Player oprit"
                            val late=iqDecoders.skipped+pcmDecoders.skipped
                            val status="${if(config.source=="rtl-native"&&readerStatus.startsWith("RTL-SDR"))readerStatus.substringBefore(" • ") else config.title} · ${mode.name} · %.6f MHz · flux %.2f / %.2f MS/s".format(tuned/1e6,ms,config.rate/1e6)+
                                "\nIQ pierdute ${dropped.get()} • reconectări ${reconnects.get()} • FFT max ${spectrum.maxComputeMs} ms, afișări omise ${spectrum.skipped}"+
                                "\nFlux de la receptor: ${SampleClock.text(clock.missingPpm)}"+(if(boardKnown)" • goluri raportate de placă $boardLost" else "")+(if(singleReads)" • telefonul permite un singur transfer USB odată" else "")+(if(late>0)" • blocuri nedecodate $late (telefon prea lent)" else "")+(if(db!=null)"\nRF %.1f dBFS • $stats".format(db)else " • spectru")+
                                (if(this.config.source=="hack")" • "+(SdrPlayback.hackGain?.let{"câștig automat LNA ${it.first} + VGA ${it.second} dB"}?:"câștig LNA ${this.config.lna} + VGA ${this.config.vga} dB")+(if(this.config.hackAmp)" + amplificator" else "")else "")+
                                (if(SdrPlayback.capture?.stopped==true)"\nCaptură oprită (limită, Stop sau întrerupere)" else "")
                            val extra="\nNivel IQ %.0f dBFS".format(guard.level)+(rtlNow?.let{" • câștig după semnal %.1f dB".format(it/10.0)}?:"")+(if(guard.overSeconds>0)" • suprasarcină ${guard.overSeconds} s" else "")+(rf?.let{"\n$it"}?:"")+(if(got.isEmpty())"" else "\nDecodate: $got")
                            val follow=SdrPlayback.track?.let{t->if(shift!=0.0)"\nDoppler ${t.name}: %+.0f Hz".format(shift) else ""}.orEmpty()
                            text=status+extra+follow+(live?.let{"\n"+it.status()}?:"")}
                            val at=block.center;val f=spectrum.frame(at);val j=journal;val rd=rdsText;val hz=tuned;val heard=ctcss?.current
                            publish(this){it.copy(tuned=hz,status=text,frame=f,frameCenter=at,level=db,journal=j,rds=rd,tone=heard,playing=SdrPlayback.playing,flow=ms*1e6,lost=dropped.get(),underruns=breaks,cause=cause,rf=rf,overload=guard.state==IqGuard.State.OVERLOAD,decoded=got,stereo=demod?.hasStereo==true)}
                        }
                    }finally{pool.offer(block.data)}
                }
            }catch(e:Exception){android.util.Log.e("RadioIoT-SDR","Bucla DSP a eșuat",e);if(!canceled)ended="SDR: ${sdrErrorText(e)}"}
            finally{decoded.totals().let{if(it.isNotEmpty())AppLog.event(this@SdrPlaybackService,"SDR","decodate: $it")};spectrum.close();iqDecoders.close();pcmDecoders.close();live?.close();if(config.live==LiveMode.RS41)SondeStore.save(this@SdrPlaybackService,System.currentTimeMillis(),true);canceled=true;runCatching{socket?.close()};reader.interrupt();runCatching{reader.join(3500)};runCatching{audio?.close()}
                val reason=ended?:"Recepție oprită"
                main.post{if(current===this)stopReceiver(reason)}
            }
        }
    }
}
