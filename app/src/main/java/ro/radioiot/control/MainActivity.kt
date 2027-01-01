package ro.radioiot.control

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.text.InputType
import android.view.View
import android.view.DragEvent
import android.view.Gravity
import android.view.KeyEvent
import android.content.ClipData
import android.content.ClipboardManager
import android.view.WindowInsets
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/** Stable module IDs and defensive handling of removed/added modules. */
object HomeOrder {
    fun normalize(defaults:List<String>,saved:List<String>):List<String> =
        (saved.filter{it in defaults}.distinct()+defaults).distinct()
    fun move(order:List<String>,from:String,to:String):List<String>{
        val at=order.indexOf(to)
        if(from==to||at<0||from !in order)return order
        return order.toMutableList().apply{remove(from);add(at,from)}
    }
}
class MainActivity : Activity() {
    private val ui by lazy { PanelUi(this) }
    private val bg get() = ui.bg
    private val panel get() = ui.surface
    private val accent get() = ui.accent
    private val fg get() = ui.fg
    private val muted get() = ui.muted
    private val worker = Executors.newCachedThreadPool()
    private val prefs by lazy { getSharedPreferences("radio_iot", MODE_PRIVATE) }
    private lateinit var body: LinearLayout
    private var screen = "Acasă"
    private data class Module(val name:String, val description:String, val icon:String)
    private data class Group(val name:String, val icon:String, val modules:List<Module>)
    private val groups = listOf(
        Group("Radio", "radio", listOf(
            Module("APRS","KISS Bluetooth / USB / TCP și APRS-IS","pin"),
            Module("Mesh","MeshCore și Meshtastic la un loc: mesaje, noduri, hartă","mesh"),
            Module("MeshCore Companion","Mesaje, contacte, canale, hartă, locația mea","mesh"),
            Module("Meshtastic","Mesaje, noduri, canale, hartă","mesh"),
            Module("SDR","Spectru, waterfall și audio","wave"),
            Module("Receptoare / Decodoare","SSTV, FT8/4, ACARS, APRS și moduri audio","bars"),
            Module("RF Analyzer","Wi-Fi, Bluetooth, 4G/5G, drone, NFC, 2,4 GHz","signal"),
            Module("SDR Online","Receptoare publice și favorite","globe"),
            Module("RoLink Live","Ultimele transmisii • status oficial","headset"),
            Module("Stații la distanță","FT-857 și X6100 • CAT / audio RX","radio"),
            Module("Radio Manager","CAT Yaesu, canale CSV, UV-K5","gear"),
            Module("Caută indicativ","Unde este, cine îl aude, legături, QRZ, HamQTH, aprs.fi","search"),
            Module("Unelte radioamator","Jurnal QSO / ADIF, locator, calcule RF","list"),
            Module("Emisie HackRF","Voce, CW, APRS, SSTV, FT8, WSPR, RTTY, PSK31","mic"),
            Module("Antenna & Propagation Lab","Busolă, teren, diagrama antenei","globe"),
            Module("Simulare acoperire","Până unde ajunge un repetor, pe relief","signal"),
            Module("Hartă radio","Repetoare, stații, SDR, locuri","map"),
            Module("Sateliți și QO-100","Treceri, Doppler, uplink și downlink","satellite"),
            Module("FT8, WSPR și CW","Cine se aude, distanță și direcție","chat"),
            Module("NAVTEX și hărți meteo","Avize pentru navigație și hărți WEFAX","layers"),
            Module("Spectru panoramic","Benzi întregi pe un grafic: TV, DAB, 8–300 MHz","radio"),
            Module("Radiosonde","Baloane meteo: poziție, altitudine, aterizare","balloon"),
            Module("Nave și avioane","AIS și ADS-B prin receptorul tău: hartă și detalii","map"),
            Module("HF și propagare","Balize, linia gri, frecvențe, buletin NOAA","sun"),
            Module("Propagare live","Cine pe cine aude acum, DX Cluster","globe"),
            Module("EmComm și VARA","Mesaje de urgență, evidența rețelei, modem VARA","alert")
        )),
        Group("Rețea", "network", listOf(
            Module("Rețea","Descoperă IP-uri, servicii și camere LAN","network"),
            Module("Administrare dispozitive","Favorite, pagini web și autentificare","iot")
        )),
        Group("IoT", "iot", listOf(
            Module("Home Assistant","Două locații · entități și stări","home"),
            Module("MQTT","Broker, rtl_433 și topicuri MeshCore","iot"),
            Module("Meteo","Prognoză MET Norway, stații și senzori","sun"),
            Module("IoT utilitare","ADS-B și ESPHome","iot")
        )),
        Group("Instrumente", "more", listOf(
            Module("Echipamente","Inventar local și notițe","inventory"),
            Module("Coduri QR","Scanează etichete, Wi-Fi și MeshCore; creează coduri","qr"),
            Module("Diagnostic SDR","Ce receptor ai, dacă merge și ce poți face cu el","search"),
            Module("USB Analyzer","Ce ai pe USB, stickuri și SSD-uri, verificarea plăcilor Raspberry Pi, Orange Pi și ESP","usb"),
            Module("USB Serial","Consolă CDC ACM / CP210x","terminal"),
            Module("Consolă TCP","Terminal pentru MeshCore și alte servere","terminal"),
            Module("Firmware","Catalog, descărcări și ESP32-S3","chip"),
            Module("Instrumente RF","NanoVNA / tinySA • trase USB","signal"),
            Module("Baze de date","Import / verificare / rollback IEEE și BLE","server"),
            Module("Diagnostic telefon","4G/5G, Wi-Fi, GPS, senzori, baterie și rețea","phone"),
            Module("Diagnostice","Jurnal beta: probleme, verificări, raport","diagnostic"),
            Module("Plan dezvoltare","Limitele actuale și funcțiile viitoare","more")
        ))
    )
    private val widthDp get() = resources.configuration.screenWidthDp * 100 / AppTheme.scale
    private val wide get() = DesktopLayout.wide(widthDp)
    /** A window with a mouse and usually without the system Back button. */
    private val desk get() = wide||AppTheme.desktop
    private val sidebarCollapsed get() = DesktopLayout.menuKey(widthDp).let{k->runCatching{prefs.getBoolean(k,widthDp<DesktopLayout.ROOMY)}.getOrDefault(false)}
    /** Room beside the menu, for the page and for the module that may stand next to it. */
    private val areaDp get() = widthDp - 28 - (if(wide&&!full)16 + 18 + (if(sidebarCollapsed)66 else 232) else 0)
    private val sideShare get()=runCatching{prefs.getInt("sideShare",SideLayout.SHARE)}.getOrDefault(SideLayout.SHARE)
    private val sideShown get()=SideLayout.shown(prefs.getString("side",null),sideTabs,screen,wide,areaDp)
    private val sideTabs get()=SideLayout.tabs(prefs.getString("sideTabs",null)?:prefs.getString("side",null))
    private val contentDp get() = areaDp - (if(sideShown!=null)SideLayout.width(areaDp,sideShare)+SideLayout.GRIP else 0)
    /** Modules open beside the page, also those behind the one in front. */
    private val panes=LinkedHashMap<String,SidePane>()
    private var sideBox:LinearLayout?=null
    private fun groupPage(group:Group) = "group:" + group.name
    private fun currentGroup() = groups.firstOrNull { screen == groupPage(it) || it.modules.any { m -> m.name == screen } }
    private var identityDbPanel:IdentityDatabasePanel?=null
    private var remotePanel2:RemoteRadioPanel?=null
    private var hamPanel:HamToolsPanel?=null
    private var txPanel:TxPanel?=null
    private var satPanel:SatPanel?=null
    private var passPanel:PassPanel?=null
    private var libraryPanel:LibraryPanel?=null
    private var hfPanel:HfPanel?=null
    private var labPanel:LabPanel?=null
    private var mapPanel:RadioMapPanel?=null
    private var coveragePanel:CoveragePanel?=null
    private var trafficPanel:TrafficPanel?=null
    private var trafficSays:TextView?=null
    private var propPanel:PropPanel?=null
    private var digiPanel:DigiPanel?=null
    private var marinePanel:MarinePanel?=null
    private var panoPanel:PanoPanel?=null
    private var sondePanel:SondePanel?=null
    private var emPanel:EmPanel?=null
    private var backupPanel:BackupPanel?=null;private var settingsPanel:SettingsPanel?=null
    private val LOG_OUT=7963
    private val resourcePanel by lazy { ResourcePanel(this, ui) }
    private var txStatus:TextView?=null
    private var audioDecoder:AudioDecoderPanel?=null
    private var meshPanel:MeshCorePanel?=null
    private var meshtasticPanel:MeshtasticPanel?=null
    private var meshPage:MeshPage?=null
    private var diagnosticPhone:PhoneDiagnosticsPanel?=null
    private var rfPanel:RfPanel?=null
    private var networkPanel:NetworkPanel?=null
    private var mqttPanel:MqttPanel?=null
    private var serialPanel:UsbSerialPanel?=null
    private var toolsPanel:LocalToolsPanel?=null
    private var aprsPanel:AprsPanel?=null
    private var firmwareIdent:FirmwareIdentPanel?=null
    private var firmwarePanel:FirmwarePanel?=null
    private var sdImagePanel:SdImagePanel?=null
    private var firmwareCatalog:FirmwareCatalog?=null
    private var onlinePanel:OnlineRadioPanel?=null
    private var remotePanel:RemoteRadioPanel?=null
    private var instrumentsPanel:RfInstrumentsPanel?=null
    private var radioManagerPanel:RadioManagerPanel?=null
    private var decodeAprs=false
    private var decodeAdsb=false
    private var decodeOok=false
    private var decoderLog:TextView?=null
    private var records = JSONArray()
    private var haPanel:HaPanel?=null
    private data class ScanSummary(val count:Int,val scope:String,val at:Long)
    private var lanSummary:ScanSummary?=null
    private var bleSummary:ScanSummary?=null
    private val meshcoreMessageAt get()=MqttSession.meshcoreAt
    private var rfInitialTab=0
    private data class MetricViews(val container:LinearLayout,val label:String,val value:TextView,val detail:TextView)
    private val dashboardMetrics=mutableMapOf<String,MetricViews>()
    private var homeLive:HomeLive?=null
    private val dashboardHandler=Handler(Looper.getMainLooper())
    private var dashboardResumed=false
    private val dashboardTicker=object:Runnable{
        override fun run(){
            if(!dashboardResumed||homeLive==null)return
            refreshDashboard()
            dashboardHandler.postDelayed(this,PowerMode.now(this@MainActivity).homeMs)
        }
    }
    private val goodStatus get()=AppTheme.palette.good
    private val attentionStatus get()=AppTheme.palette.warn
    private var tcpPanel:TcpPanel?=null
    @Volatile private var sdrGeneration = 0
    @Volatile private var hackRx:HackRfRx?=null
    @Volatile private var sdrIsSweep=false
    @Volatile private var sdrLastAudio:SdrAudio?=null
    private var sdrDisplay:TextView?=null
    private var sdrLevel:TextView?=null
    private var sdrShown=439075000L
    private lateinit var footer:LinearLayout
    private var exportCapture:SdrCapture?=null
    private var decodeDtmf=false
    private var decodeRds=false
    private var decodeAis=false
    private var liveMode=LiveMode.OFF
    @Volatile private var txToken=0L
    @Volatile private var txActive=false
    private var snapWfm=true
    private var player:Button?=null
    private var rdsLabel:TextView?=null
    private var lastSdrId=-1L
    private var lastSdrActive=false
    private var lastFrame:FloatArray?=null
    private var lastSdrSource="auto"
    private val sdrPollHandler=Handler(Looper.getMainLooper())
    private val sdrPoll=object:Runnable{override fun run(){
        if(!dashboardResumed||screen!="SDR")return
        refreshSdr()
        sdrPollHandler.postDelayed(this,sdrPace)
    }}
    private fun startSdrPoll(){sdrPollHandler.removeCallbacks(sdrPoll);sdrPace=PowerMode.now(this).screenMs;if(dashboardResumed&&screen=="SDR")sdrPollHandler.post(sdrPoll)}
    private var sdrPace=80L;private var sdrTick=0
    private var sdrDevices:(()->Unit)?=null
    private var sdrSync:(()->Unit)?=null
    private var typing=false
    private var sdrStepSays:(()->Unit)?=null
    private var sdrBar:SdrLevelBar?=null
    /** Filter width and station search on the open page. */
    private var sdrExtra:(()->Unit)?=null
    private var soundButton:LinearLayout?=null;private var soundIcon:ModuleIcon?=null
    private fun refreshSdr(){
        val state=SdrPlayback.snapshot;val c=state.config;val on=state.active&&c!=null
        if(on&&c!=null){
            if(lastSdrId!=state.id){sdrView?.reset(c.center,c.rate,c.title);lastFrame=null;lastSdrId=state.id}
            if(state.frame!==lastFrame){state.frame?.let{sdrView?.frame(it,state.frameCenter)};lastFrame=state.frame}
            sdrView?.tune(SdrPlayback.tuned);sdrView?.mode=c.mode;showFrequency(SdrPlayback.tuned)
            sdrPlain(state);sdrActionStatus?.text=state.status;decoderLog?.let{val t=state.journal.trim().lines().takeLast(40).asReversed().joinToString("\n").ifEmpty{NOTHING_YET};if(it.text.toString()!=t)it.text=t};sayTraffic()
        }else if(lastSdrActive&&!sdrDemo&&!sdrIsSweep)sdrMessage(state.status)
        val running=on||sdrDemo||sdrIsSweep
        player?.let{val t=if(running)"■ Oprește" else "▶ Pornește";if(it.text.toString()!=t){it.text=t;sdrView?.hint=if(running)"" else "Apasă ▶ Pornește"}}
        soundButton?.let{val t=if(on&&state.playing)"Sunet pornit" else "Sunet oprit";if(it.contentDescription!=t){it.contentDescription=t;soundIcon?.kind=if(on&&state.playing)"sound" else "mute"};val use=on&&c?.mode!=RxMode.SPECTRUM;if(it.isEnabled!=use){it.isEnabled=use;it.alpha=if(use)1f else .45f}}
        lastSdrActive=state.active;sdrBar?.show(if(on)state.level else null,SdrPlayback.squelch)
        val band=SdrBands.at(sdrShown)?.name;val level=listOfNotNull("MHz",band,(if(on)state.level else null)?.let{String.format(Locale.US,"%.0f dBFS",it)},
            if(on&&c?.mode==RxMode.WFM&&state.stereo)"stereo" else null,if(on&&c?.mode==RxMode.NFM)state.tone?.let{String.format(Locale.US,"ton %.1f Hz",it)} else null,if(on&&c?.mode==RxMode.NFM)SdrPlayback.toneFilter?.takeIf{it!=state.tone}?.let{String.format(Locale.US,"aștept tonul %.1f",it)} else null).joinToString(" · ")
        sdrLevel?.let{if(it.text.toString()!=level)it.text=level}
        if(sdrTick++%12==0)sdrDevices?.invoke()
        sdrView?.let{it.channel=SdrFilter.of(it.mode,SdrPlayback.filters)};sdrExtra?.invoke()
    }
    /** One line that says what happens and, when nothing is heard, why. */
    private fun sdrPlain(state:SdrSnapshot){
        val c=state.config?:return;val first=state.status.lineSequence().first()
        val s=if("flux" !in first)first else when{
            state.overload&&state.rf!=null->state.rf
            state.rds.isNotBlank()->state.rds
            c.mode==RxMode.SPECTRUM&&BandRun.says!=null->BandRun.says!!
            c.mode==RxMode.SPECTRUM->if(c.adsb||c.ook)"Decodez. Rezultatele sunt la Decodoare." else "Numai spectru. Alege un mod ca să auzi."
            c.mode==RxMode.NFM_DATA->"Mod pentru decodoare. Rezultatele sunt la Decodoare."
            BandRun.says!=null->BandRun.says!!
            !state.playing->"Recepția merge, sunetul este oprit."
            sdrMuted()->"Volumul telefonului este la zero."
            SdrPlayback.squelch>-100f&&(state.level?:0f)<SdrPlayback.squelch->"Liniște: semnalul este sub pragul squelch."
            c.source=="hack"&&!c.hackAuto&&c.lna+c.vga<50->"Câștigul HackRF este mic. Bifează reglarea automată la Sunet."
            else->"Ascult ${SdrBands.modeName(c.mode)} cu ${c.title}"+(if(c.live!=LiveMode.OFF)" · ${c.live.name}" else "")}
        sdrStatus?.let{if(it.text.toString()!=s)it.text=s}
    }
    private fun sdrMuted()=(getSystemService(AUDIO_SERVICE) as android.media.AudioManager).getStreamVolume(android.media.AudioManager.STREAM_MUSIC)==0
    /** What the start button would use now: the owner's choice, otherwise the receiver that is plugged in. */
    private fun receiver():String?{
        val pick=prefString("sdrPick","auto");if(pick!="auto")return pick
        val l=(getSystemService(USB_SERVICE) as UsbManager).deviceList.values
        return when{l.any{HackRfRx.matches(it)}->"hack";l.any{RtlNativeRx.matches(it)}->if(RtlNativeRx.available)"rtl-native" else "rtl";sdrHost.isNotBlank()->"tcp";else->null}
    }
    private fun startReceiver(){
        AppLog.event(this,"SDR","Pornește apăsat · receptor ales: ${prefString("sdrPick","auto")} · folosesc: ${receiver()?:"niciunul"} · USB: ${LogTrail.usb(this)}")
        if(sdrIsSweep)stopLocalSdr()
        when(receiver()){
            "hack"->launchSdrUsb()
            "rtl-native"->launchRtlNative()
            "rtl"->launchRtlDriver(false)
            "tcp"->startSdr(false)
            "demo"->startSdr(true)
            else->usbNotice(if((getSystemService(USB_SERVICE) as UsbManager).deviceList.values.any{it.vendorId==0x1d50&&it.productId==0x6018})"PortaPack este în meniul lui. Alege HackRF pe ecranul lui, apoi apasă Pornește." else "Niciun receptor conectat. Leagă un HackRF sau RTL-SDR prin USB.")
        }
        refreshSdr()
    }
    private fun playerAction(){sdrSilent=false;if(SdrPlayback.snapshot.active||sdrDemo||sdrIsSweep)stopSdr() else startReceiver()}
    private var sweepPending:((android.hardware.usb.UsbDevice)->Unit)?=null
    private val usbLock=Any()
    /** Not remembered: the input amplifier is off again at every start of the app. */
    private var hackAmp=false
    private var hackLna=32
    private var hackVga=30
    private val rtlSmart get()=prefs.getBoolean("rtlSmart",false)
    private val hackAuto get()=prefs.getBoolean("hackAuto",true)
    private fun hackManual(l:Int,v:Int){hackLna=l;hackVga=v;prefs.edit().putInt("hackLna",l).putInt("hackVga",v).apply()}
    private var sdrActionStatus:TextView?=null
    private var sdrUsbReceiver:android.content.BroadcastReceiver?=null
    private var sdrUsbPending:android.hardware.usb.UsbDevice?=null
    private fun sdrMessage(message:String){LogTrail.step("SDR MESAJ",message);sdrStatus?.text=message;sdrActionStatus?.text=message}
    private var sdrDemo = false
    private var sdrHost = ""
    private var sdrPort = "1234"
    private var sdrFrequency = "439.075"
    private var sdrRate = 1
    private var rxMode = RxMode.NFM
    @Volatile private var rxVolume = .45f
    @Volatile private var rxSquelch = -100f
    private var sdrGain = ""
    private var sdrPpm = "0"
    private var sdrDirectQ = false
    private val usbRequest = 7134
    private val usbPort = 12345
    private var usbPending = false
    private var sdrView: SdrSpectrumView? = null
    private var sdrStatus: TextView? = null
    private val rates = intArrayOf(250000,1024000,2048000,2400000,8000000,10000000,20000000)
    private val sdrHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private fun dp(n:Int) = ui.dp(n)
    private fun prefString(key:String, fallback:String):String =
        runCatching { prefs.getString(key,fallback) ?: fallback }.getOrDefault(fallback)
    private val usbEvents = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            @Suppress("DEPRECATION")
            val dev = intent?.getParcelableExtra<android.hardware.usb.UsbDevice>(UsbManager.EXTRA_DEVICE) ?: return
            val kind = if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) "conectat" else "deconectat"
            AppLog.event(this@MainActivity, "USB", "$kind vid=%04x pid=%04x clasă=%d interfețe=%d nume=%s".format(
                dev.vendorId, dev.productId, dev.deviceClass, dev.interfaceCount, dev.deviceName))
            sdrDiagPanel?.list()
            val on=intent.action==UsbManager.ACTION_USB_DEVICE_ATTACHED;UsbHistory.note(this@MainActivity,on,dev);if(!on){DeviceUse.gone(dev);DiskJob.gone(dev.deviceName)};usbPage?.event(on,dev)
            if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) offerDiagnostic(dev.vendorId, dev.productId, dev.productName.orEmpty()) else { sdrOffer?.dismiss(); sdrOffer = null }
        }
    }
    private var sdrOffer: AlertDialog? = null
    /** A known receiver was plugged in: say what it is, on any page. Stays silent while a receiver is in use, because that one may be reconnecting. */
    internal fun offerDiagnostic(vid: Int, pid: Int, product: String): AlertDialog? {
        val m = SdrCatalog.find(vid, pid, product) ?: return null
        if (isFinishing || isDestroyed || screen == "Diagnostic SDR" || SdrDiag.running || sdrDiagBusy() != null) return null
        sdrOffer?.dismiss()
        val text = m.about + (if (m.spans.isEmpty()) "" else "\n\nAcoperire declarată: " + m.spans.joinToString(" și ")) + if (m.test == SdrTest.NONE) "" else "\n\nTestul citește aparatul și îți spune dacă merge și ce poți face cu el. Durează cam un minut."
        return TrDialog(this).setTitle(m.name).setMessage(text).setNegativeButton("Nu acum", null)
            .setPositiveButton(if (m.test == SdrTest.NONE) "Ce pot face cu el" else "Testează") { _, _ -> navigate("Diagnostic SDR"); sdrDiagPanel?.begin(vid, pid) }.show().also { sdrOffer = it }
    }
    override fun onSaveInstanceState(outState: Bundle) {
        resourcePanel.pending?.let { outState.putString("resources.export", it) }
        super.onSaveInstanceState(outState)
    }
    override fun onCreate(savedInstanceState:Bundle?) {
        runCatching{AppTheme.apply(this)}
        super.onCreate(savedInstanceState)
        savedInstanceState?.getString("resources.export")?.let { resourcePanel.pending = it }
        AppLog.deviceHeader(this);AppLog.event(this,"USB","la pornire: ${LogTrail.usb(this)}")
        SatAlerts.refresh(this);runCatching{Station.migrate(this)};runCatching{UsbHistory.rename(this)};runCatching{WeatherUpdates.keep(this)}
        val usbFilter = android.content.IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED); addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(usbEvents, usbFilter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(usbEvents, usbFilter)
        try {
            WeatherData.initialize(this)
            records = runCatching { JSONArray(prefString("devices","[]")) }.getOrDefault(JSONArray())
            sdrHost = prefString("sdrHost","")
            sdrPort = prefString("sdrPort","1234")
            sdrFrequency = prefString("sdrFrequency","439.075")
            sdrRate = runCatching { prefs.getInt("sdrRate",1) }.getOrDefault(1).coerceIn(0,rates.lastIndex)
            rxMode = runCatching { RxMode.valueOf(prefString("rxMode","NFM")) }.getOrDefault(RxMode.NFM)
            sdrGain = prefString("sdrGain","");hackLna=prefs.getInt("hackLna",32);hackVga=prefs.getInt("hackVga",30)
            sdrPpm = prefString("sdrPpm","0")
            lastSdrSource=prefString("sdrSource","auto");decodeRds=prefs.getBoolean("sdrRds",false);snapWfm=prefs.getBoolean("sdrSnapWfm",true)
            rxVolume=prefs.getFloat("sdrVolume",.45f);rxSquelch=prefs.getFloat("sdrSquelch",-100f)
            if(intent?.getBooleanExtra("open_sdr",false)==true)screen="SDR"
            if(SdrPlayback.snapshot.active){sdrFrequency=String.format(Locale.US,"%.6f",SdrPlayback.tuned/1e6);rxVolume=SdrPlayback.volume;rxSquelch=SdrPlayback.squelch}
            // Start on the dashboard unless the user opened the APRS tracker notification.
            if(intent?.getBooleanExtra("open_aprs",false)==true)screen="APRS"
            alertTarget(intent)?.let{screen=it}
            if(intent?.hasExtra("open_sat")==true){openSat(intent);screen="Sateliți și QO-100"}
            if(intent?.data?.host=="ha-auth"){screen="Home Assistant";val u=intent.data!!;intent.data=null;if(!HaSession.answer(u))HaSession.failed(HaSession.slot,"Sesiune OAuth absentă. Reia autentificarea.")}
            draw()
            window.decorView.post{ui.action("Poziție"){OwnPlace.first(this,ownPlace)}}
        } catch(e:Exception) {
            CrashJournal.record(this,"Pornire",e)
            showRecovery()
        }
    }
    /** Only screens that alerts really use may be opened from a notification. */
    private fun alertTarget(i:android.content.Intent?):String?{val t=i?.getStringExtra("open_module")?:return null;i.removeExtra("open_module");return t.takeIf{n->n=="USB Analyzer"||AlertKind.entries.any{it.open==n}}}
    private fun openSat(i:android.content.Intent){val id=i.getIntExtra("open_sat",0);if(id>0)prefs.edit().putInt("satId",id).putBoolean("satGeo",false).apply();i.removeExtra("open_sat")}
    override fun onNewIntent(intent:android.content.Intent){
        super.onNewIntent(intent);setIntent(intent)
        if(intent.getBooleanExtra("open_aprs",false))navigate("APRS")
        if(intent.getBooleanExtra("open_sdr",false))navigate("SDR")
        alertTarget(intent)?.let{navigate(it)}
        if(intent.hasExtra("open_sat")){openSat(intent);navigate("Sateliți și QO-100")}
        // The callback is taken out of the Intent so that its code is not used again.
        if(intent.data?.host=="ha-auth"){val u=intent.data!!;intent.data=null;if(HaSession.answer(u)){screen="Home Assistant";draw()}}
    }
    override fun onConfigurationChanged(newConfig:Configuration) {
        super.onConfigurationChanged(newConfig)
        val was=drawnFor;val now=windowFacts()
        val work=busyWriting
        val step=if(was==null)PageKeep.Step.ALL else PageKeep.step(screen,!module(screen),was.style!=now.style,was.shape!=now.shape,was.size!=now.size,work)
        if(step!=PageKeep.Step.NOTHING)AppLog.event(this,"FEREASTRĂ","$screen: ${now.size} • ${if(step==PageKeep.Step.ALL)"pagină refăcută" else "pagină păstrată"}")
        when(step){
            PageKeep.Step.NOTHING->drawnFor=now
            PageKeep.Step.FRAME->reframe()
            PageKeep.Step.ALL->{
                val typed=if(::body.isInitialized)PageKeep.texts(body)else emptyList();val y=scrolled();draw()
                runCatching{PageKeep.restore(body,typed)};(body.parent as? ScrollView)?.let{s->s.post{s.scrollTo(0,y)}}
            }
        }
    }
    private class WindowFacts(val style:String,val shape:String,val size:String)
    private var drawnFor:WindowFacts?=null
    private fun windowFacts():WindowFacts{val c=resources.configuration;return WindowFacts("${c.densityDpi} ${c.uiMode} ${AppTheme.isDesktop(this)}","$wide $desk $full ${wide&&sidebarCollapsed} ${wide&&SideLayout.fits(areaDp)} ${sideShown?.let{"$it $areaDp"}}","${c.screenWidthDp} × ${c.screenHeightDp} dp")}
    private var pageContent:LinearLayout?=null
    /** New header and menu for the new window, around the page as it is: its connections, fields and work go on. */
    private fun reframe(){
        val focus=currentFocus
        try{PageKeep.moving=true;drawShell(true)}catch(e:Exception){PageKeep.moving=false;CrashJournal.record(this,"Fereastră",e);draw();return}finally{PageKeep.moving=false}
        if(focus is android.widget.EditText&&focus.isAttachedToWindow)focus.requestFocus()
    }
    private fun safeClose(area:String, close:()->Unit) {
        try { close() } catch(e:Exception) { CrashJournal.record(this,area,e) }
    }
    private val ownPlace by lazy{OwnPlace.Follower(this)}
    private var sdrDiagPanel:SdrDiagPanel?=null
    private var usbPage:UsbPage?=null
    /** The receiver can serve one task at a time. */
    private fun sdrDiagBusy()=when{LinkTest.running->"Oprește mai întâi testul de legătură USB";txActive->"Oprește mai întâi emisia";SdrPlayback.snapshot.active||sdrIsSweep->"Oprește mai întâi recepția din SDR";else->null}
    private fun closePanels() {
        UsbAccess.end(this)
        safeClose("Diagnostic SDR"){sdrDiagPanel?.close()};sdrDiagPanel=null
        safeClose("USB Analyzer"){usbPage?.close()};usbPage=null
        safeClose("Baze de date"){identityDbPanel?.close()};identityDbPanel=null
        safeClose("Decodoare audio"){audioDecoder?.close()};audioDecoder=null
        safeClose("MeshCore"){meshPanel?.close()};meshPanel=null;safeClose("Meshtastic"){meshtasticPanel?.close()};meshtasticPanel=null;safeClose("Mesh"){meshPage?.close()};meshPage=null
        dashboardHandler.removeCallbacks(dashboardTicker);dashboardMetrics.clear()
        safeClose("Acasă"){homeLive?.close()};homeLive=null;homePage=null;homeClock=null
        safeClose("Diagnostic telefon"){diagnosticPhone?.close()};diagnosticPhone=null
        safeClose("Home Assistant"){haPanel?.close()};haPanel=null
        safeClose("APRS — închidere"){aprsPanel?.close()};aprsPanel=null
        safeClose("Firmware — închidere"){firmwareIdent?.close();firmwareIdent=null;firmwarePanel?.close();firmwareCatalog?.close();sdImagePanel?.close();sdImagePanel=null};firmwarePanel=null;firmwareCatalog=null
        safeClose("SDR online"){onlinePanel?.close()};onlinePanel=null
        safeClose("Radio la distanță"){remotePanel?.close();remotePanel2?.close()};remotePanel=null;remotePanel2=null
        safeClose("Unelte radioamator"){hamPanel?.close()};hamPanel=null;txStatus=null
        safeClose("Emisie HackRF"){txPanel?.close()};txPanel=null
        safeClose("Trecere"){passPanel?.close()};passPanel=null;safeClose("Înregistrări"){libraryPanel?.close()};libraryPanel=null;safeClose("Sateliți"){satPanel?.close()};satPanel=null
        safeClose("HF"){hfPanel?.close()};hfPanel=null
        safeClose("Laborator"){labPanel?.close()};labPanel=null;safeClose("Hartă radio"){mapPanel?.close()};mapPanel=null;safeClose("Simulare acoperire"){coveragePanel?.close()};coveragePanel=null;safeClose("Nave și avioane"){trafficPanel?.close()};trafficPanel=null;safeClose("Propagare live"){propPanel?.close()};propPanel=null
        safeClose("FT8"){digiPanel?.close()};digiPanel=null
        safeClose("NAVTEX"){marinePanel?.close()};marinePanel=null
        safeClose("Panoramic"){panoPanel?.close()};panoPanel=null
        safeClose("Radiosonde"){sondePanel?.close()};sondePanel=null
        safeClose("EmComm"){emPanel?.close()};emPanel=null;backupPanel=null;settingsPanel?.close();settingsPanel=null
        safeClose("Radio Manager"){radioManagerPanel?.close()};radioManagerPanel=null
        safeClose("Instrumente RF"){instrumentsPanel?.close()};instrumentsPanel=null
        safeClose("RF — închidere"){rfPanel?.shutdown()};rfPanel=null
        safeClose("Rețea — închidere"){networkPanel?.close()};networkPanel=null
        safeClose("MQTT — închidere"){mqttPanel?.close()};mqttPanel=null
        safeClose("USB Serial — închidere"){serialPanel?.close()};serialPanel=null
        safeClose("IoT — închidere"){toolsPanel?.close()};toolsPanel=null
        safeClose("SDR — închidere"){stopLocalSdr();sdrPollHandler.removeCallbacks(sdrPoll);sdrUsbReceiver?.let{unregisterReceiver(it)};sdrUsbReceiver=null;sdrUsbPending=null;sweepPending=null};sdrView=null;sdrDevices=null;sdrSync=null;sdrStepSays=null;sdrBar=null;sdrExtra=null;soundButton=null;soundIcon=null;sdrStatus=null;sdrActionStatus=null;decoderLog=null;trafficSays=null;player=null;rdsLabel=null;sdrDisplay=null;sdrLevel=null;lastSdrId=-1L;lastFrame=null
        safeClose("Consolă TCP"){tcpPanel?.close()};tcpPanel=null
    }
    override fun onResume() {
        super.onResume();HaSession.overview={refreshDashboard()}
        dashboardHandler.removeCallbacks(linkTicker);dashboardHandler.post(linkTicker)
        dashboardResumed=true;BetaWatch.foreground(this,true);ownPlace.resume();settingsPanel?.showFollow()
        sideShown?.let{panes[it]?.awake(true)};startDashboardTicker();aprsPanel?.resume();satPanel?.resume();passPanel?.resume();labPanel?.resume();meshPanel?.resume();meshtasticPanel?.resume();meshPage?.resume();rfPanel?.resume();diagnosticPhone?.resume();networkPanel?.refreshSavedCards();startSdrPoll()
    }
    override fun onStop() {
        CodeScanner.close();HaSession.overview=null
        BetaWatch.foreground(this,false)
        WeatherData.flush()
        dashboardHandler.removeCallbacks(linkTicker)
        dashboardResumed=false;ownPlace.pause();homeLive?.pause()
        safeClose("Audio decoder — pauză"){audioDecoder?.pause()}
        panes.values.forEach{it.awake(false)}
        safeClose("MeshCore — pauză"){meshPanel?.pause()};safeClose("Meshtastic — pauză"){meshtasticPanel?.pause()};safeClose("Mesh — pauză"){meshPage?.pause()}
        dashboardHandler.removeCallbacks(dashboardTicker)
        safeClose("APRS — pauză"){aprsPanel?.pause()}
        safeClose("Diagnostic telefon — pauză"){diagnosticPhone?.pause()}
        safeClose("Laborator — pauză"){labPanel?.pause()}
        safeClose("Trecere — pauză"){passPanel?.pause()}
        safeClose("Emisie HackRF — pauză"){txPanel?.pause()}
        safeClose("RF — pauză"){rfPanel?.pause()}
        safeClose("Rețea — pauză"){networkPanel?.close()}
        safeClose("SDR — pauză"){sdrPollHandler.removeCallbacks(sdrPoll);if(!usbPending && sdrUsbPending==null)stopLocalSdr()}
        super.onStop()
    }
    override fun onDestroy() {
        runCatching{unregisterReceiver(usbEvents)}
        LinkList.close();closePanels();panes.values.forEach{it.close()};panes.clear()
        // Turning into another theme or language makes the window again; the connections go on.
        if(!isChangingConfigurations){Sessions.closeAll();LinkBook.clear()}
        // Signed out with the application, but not when Android closes the window while the browser asks for the sign-in.
        if(isFinishing)HaSession.clear()
        worker.shutdownNow()
        super.onDestroy()
    }
    @Deprecated("Back navigation")
    override fun dispatchKeyEvent(e:android.view.KeyEvent):Boolean=passPanel?.key(e)==true||super.dispatchKeyEvent(e)
    override fun onBackPressed() {if(full)setFull(false) else stepBack()}
    private fun stepBack() {
        // First inside the module, then along the path that led here, and only then out of the application.
        if(aprsPanel?.back()==true||meshPanel?.back()==true||meshtasticPanel?.back()==true||meshPage?.back()==true)return
        val last=path.back(screen,scrolled())
        if(last==null){if(screen=="Acasă")super.onBackPressed() else navigate("Acasă")}
        else reopen(last,"înapoi")
    }
    private fun scrolled()=if(::body.isInitialized)(body.parent as? ScrollView)?.scrollY?:0 else 0
    private fun reopen(p:Pair<String,Int>,how:String){screen=p.first;AppLog.event(this,"NAV","$how: "+screen);draw();(body.parent as? ScrollView)?.let{s->s.post{s.scrollTo(0,p.second)}}}
    /** The buttons on the screen and the keyboard never close the application; only the system Back does. */
    private fun goBack(){if(screen!="Acasă"||path.canBack)stepBack()}
    private fun goForward(){path.forward(screen,scrolled())?.let{reopen(it,"înainte")}}
    /** Keys that no field has used: the usual ones of a desktop. */
    override fun onKeyDown(code:Int,e:KeyEvent):Boolean{
        val page=if(::body.isInitialized)body.parent as? ScrollView else null
        when{
            e.isAltPressed&&code==KeyEvent.KEYCODE_DPAD_LEFT->goBack()
            e.isAltPressed&&code==KeyEvent.KEYCODE_DPAD_RIGHT||code==KeyEvent.KEYCODE_FORWARD->goForward()
            code==KeyEvent.KEYCODE_ESCAPE->{val f=currentFocus;if(f is EditText){f.clearFocus();getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(f.windowToken,0)} else if(full)setFull(false) else goBack()}
            code==KeyEvent.KEYCODE_F1->showKeys()
            code==KeyEvent.KEYCODE_F11&&wide->setFull(!full)
            code==KeyEvent.KEYCODE_PAGE_DOWN&&page!=null->page.pageScroll(View.FOCUS_DOWN)
            code==KeyEvent.KEYCODE_PAGE_UP&&page!=null->page.pageScroll(View.FOCUS_UP)
            code==KeyEvent.KEYCODE_MOVE_HOME&&page!=null->page.smoothScrollTo(0,0)
            code==KeyEvent.KEYCODE_MOVE_END&&page!=null->page.smoothScrollTo(0,body.height)
            else->return super.onKeyDown(code,e)
        }
        return true
    }
    private val keys=listOf("Alt + ←  sau  Esc" to "Înapoi","Alt + →" to "Înainte","F11" to "Ecran complet","Page Up, Page Down, Home, End" to "Derulează pagina","Tab, Enter" to "Treci la următorul buton și apasă-l","Clic dreapta" to "Meniu cu Înapoi, Acasă și altele","F1" to "Această listă")
    private var shortcuts:Map<String,Shortcuts.Press>?=null
    private fun shortcutKnown(id:String)=if(id.startsWith(Shortcuts.MODULE))module(id.removePrefix(Shortcuts.MODULE)) else id.startsWith(Shortcuts.SPACE)&&SideLayout.workspaces.any{it.id==id.removePrefix(Shortcuts.SPACE)}
    private fun shortcutMap()=shortcuts?:Shortcuts.read(prefs.getString(Shortcuts.PREF,null),::shortcutKnown).also{shortcuts=it}
    private fun showKeys(){ShortcutList(this,keys,groups.map{it.name},groups.flatMap{it.modules}.map{it.name},::shortcutMap){m->prefs.edit().apply{if(m==null)remove(Shortcuts.PREF) else putString(Shortcuts.PREF,Shortcuts.store(m))}.apply();shortcuts=null}.show()}
    /** False when the command has no meaning in this window. */
    private fun shortcut(id:String):Boolean{
        when{
            id=="search"->searchModules();id=="home"->navigate("Acasă");id=="settings"->navigate("Setări")
            id=="menu"->if(wide)toggleSidebar() else return false
            id=="side"->if(wide&&SideLayout.fits(areaDp)){if(sideShown!=null)setSide(null) else setSide(prefs.getString("sideLast",null)?.takeIf{it!=screen}?:SideLayout.STATE)} else return false
            id.startsWith("group:")->navigate(groupPage(groups.getOrNull(id.removePrefix("group:").toIntOrNull()?:-1)?:return false))
            id.startsWith(Shortcuts.MODULE)->navigate(id.removePrefix(Shortcuts.MODULE))
            id.startsWith(Shortcuts.SPACE)->{val w=SideLayout.workspaces.firstOrNull{it.id==id.removePrefix(Shortcuts.SPACE)};if(w==null||!wide||!SideLayout.fits(areaDp))return false;useWorkspace(w)}
            else->return false
        };return true
    }
    /** A file or an image is being written, or the application transmits. */
    private val busyWriting get()=firmwarePanel?.working==true||sdImagePanel?.working==true||radioManagerPanel?.working==true||DiskJob.writing||txPanel?.transmitting==true
    private fun dropped(u:android.net.Uri){
        if(busyWriting){Notice.makeText(this,"O scriere sau o emisie este în curs. Trage fișierul după ce se termină.",Notice.LENGTH_LONG).show();return}
        FileDrop.ask(this,FileDrop.name(this,u),listOfNotNull(screen,sideShown)){g->
            if(busyWriting)return@ask
            AppLog.event(this,"FIȘIER","tras în ${g.module}");if(screen!=g.module&&sideShown!=g.module)navigate(g.module)
            onActivityResult(g.code,RESULT_OK,android.content.Intent().setData(u))}
    }
    private fun col() = ui.col()
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun shape(color:Int, radius:Int=16) = ui.shape(color,radius)
    private fun text(value:String, size:Float=15f, color:Int=fg, bold:Boolean=false):TextView = StatusText(this).apply {
        this.text=value; textSize=size*AppTheme.scale/100f; setTextColor(color); if(bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL); setLineSpacing(dp(2).toFloat(),1f)
    }
    private fun put(parent:LinearLayout, view:View, gap:Int=10) {
        ui.put(parent,view,gap)
    }
    private fun button(value:String, onTap:()->Unit) = ui.button(value,onTap)
    private fun edit(hintValue:String, value:String="", secret:Boolean=false) = EditText(this).apply {
        hint=hintValue; setText(value); setTextColor(fg); setHintTextColor(muted); textSize=15f*AppTheme.scale/100f; setSingleLine(true)
        inputType=if(secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
    }
    private fun card(parent:LinearLayout, title:String, detail:String?=null):LinearLayout {
        val c=CardLayout(this).apply { background=ui.shape(panel,20,ui.stroke); setPadding(dp(16),dp(16),dp(16),dp(12)) }
        put(c,text(title,18f,fg,true).also(c::foldBy),6)
        if(detail!=null) put(c,text(detail,14f,muted),8)
        put(parent,c,14); return c
    }
    private fun title(name:String, desc:String) { put(body,text(name,28f,fg,true),5); put(body,text(desc,14f,muted),18) }
    private val path=ScreenPath()
    private var linkCaption:TextView?=null;private var linkTitle="";private var linksShown=-1
    /** The line under the name of the application says how many connections are open; a touch shows them. */
    private val linkTicker=object:Runnable{override fun run(){showLinks();playerBar?.refresh();dashboardHandler.postDelayed(this,if(SdrPlayback.snapshot.active||SoundSession.active)1000 else 2000)}}
    private var playerBar:PlayerBar?=null
    private fun showLinks(){
        val v=linkCaption?:return;val n=LinkList.count(this);if(n==linksShown)return;linksShown=n
        v.text=if(n==0)Tr.of(linkTitle) else if(wide)"${Tr.of(linkTitle)}  •  ${Tr.of(LinkList.caption(n))}" else Tr.of(LinkList.caption(n));v.setTextColor(if(n==0)muted else accent)
    }
    private fun navigate(name:String) { if(screen!=name){path.leave(screen,scrolled(),name,desk);AppLog.event(this,"NAV",name);screen=name;draw()} }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<String>,grantResults:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        permissions.forEachIndexed{i,p->AppLog.event(this,"PERMISIUNE",p.substringAfterLast('.')+if(grantResults.getOrNull(i)==android.content.pm.PackageManager.PERMISSION_GRANTED)": acordată" else ": refuzată")}
        ui.action("Permisiune poziție"){OwnPlace.permissionResult(this,ownPlace,requestCode)}
        ui.action("Permisiuni audio decoder"){audioDecoder?.permissionResult(requestCode)}
        ui.action("Permisiune cameră"){CodeScanner.permissionResult(this,requestCode)}
        ui.action("Permisiuni Meshtastic"){meshtasticPanel?.permissionResult(requestCode);meshPage?.permissionResult(requestCode)}
        panes.values.toList().forEach{it.permissionResult(requestCode)}
        ui.action("Permisiuni MeshCore"){meshPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni diagnostic"){diagnosticPhone?.permissionResult(requestCode)}
        ui.action("Permisiuni stație"){remotePanel?.permissionResult(requestCode);remotePanel2?.permissionResult(requestCode)}
        ui.action("Permisiuni emisie"){txPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni RF"){rfPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni setări"){settingsPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni trecere"){passPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni sateliți"){satPanel?.permissionResult(requestCode)};ui.action("Permisiuni HF"){hfPanel?.permissionResult(requestCode)};ui.action("Permisiuni laborator"){labPanel?.permissionResult(requestCode)};ui.action("Permisiuni hartă radio"){mapPanel?.permissionResult(requestCode)};ui.action("Permisiuni propagare"){propPanel?.permissionResult(requestCode)}
        ui.action("Permisiuni APRS"){aprsPanel?.permissionResult(requestCode,grantResults)}
    }
    private fun navItem(label:String, icon:String, active:Boolean, horizontal:Boolean, destination:String): LinearLayout {
        val c = LinearLayout(this).apply {
            orientation = if(horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = if(horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
            background = ui.ripple(if(active) ui.accentSoft else Color.TRANSPARENT,14)
            setPadding(dp(if(horizontal)12 else 1),dp(9),dp(if(horizontal)12 else 1),dp(9))
            minimumHeight=dp(54);isClickable=true;isFocusable=true
            contentDescription=label;tag="nav:$destination";pointerIcon=hand;isSelected=active;tooltipText=label
            setOnClickListener{navigate(destination)}
        }
        val iconView=ModuleIcon(this,icon,if(active)accent else muted)
        c.addView(iconView,LinearLayout.LayoutParams(dp(23),dp(23)).apply {
            if(horizontal)rightMargin=dp(11) else bottomMargin=dp(3)
        })
        c.addView(text(label,if(horizontal)14f else 11f,if(active)accent else muted,active).apply {
            gravity=if(horizontal) Gravity.CENTER_VERTICAL else Gravity.CENTER
            maxLines=2
            // Five labels must fit side by side on a phone at any interface size.
            if(!horizontal)textSize=if(widthDp<340)10f else 11f
        },LinearLayout.LayoutParams(if(horizontal)0 else -1,-2,if(horizontal)1f else 0f))
        return c
    }
    private val hand get()=android.view.PointerIcon.getSystemIcon(this,android.view.PointerIcon.TYPE_HAND)
    private fun iconButton(label:String,icon:String,tag:String,active:Boolean=false,showLabel:Boolean=false,tap:()->Unit)=LinearLayout(this).apply{
        gravity=Gravity.CENTER;background=ui.ripple(if(active)ui.accentSoft else if(showLabel)panel else Color.TRANSPARENT,14,if(showLabel)ui.stroke else null)
        isClickable=true;isFocusable=true;contentDescription=label;tooltipText=label;this.tag=tag;isSelected=active;pointerIcon=hand
        val color=if(active)accent else muted
        addView(ModuleIcon(this@MainActivity,icon,color),LinearLayout.LayoutParams(dp(22),dp(22)))
        if(showLabel){setPadding(dp(14),0,dp(16),0);addView(text(label,14f,if(active)accent else fg).apply{setPadding(dp(8),0,0,0)})}
        setOnClickListener{ui.action(label,tap)}
    }
    private fun lookup(call:String){CallLookup(this,{key->navigate("APRS");aprsPanel?.showOnMap(key)},{to->navigate("APRS");aprsPanel?.write(to)}).open(call,true)}
    private val menuRight get()=prefs.getBoolean("menuRight",false)
    private fun menuGroups()=HomeOrder.normalize(groups.map{it.name},MenuOrder.read(this,"menuGroups")).mapNotNull{n->groups.firstOrNull{it.name==n}}
    private fun menuModules(g:Group)=HomeOrder.normalize(g.modules.map{it.name},MenuOrder.read(this,"menuOrder")).mapNotNull{n->g.modules.firstOrNull{it.name==n}}
    /** Right click, or a long press, on an entry of the side menu. */
    private fun menuOn(v:View,name:String,key:String,order:()->List<String>){
        fun show():Boolean{
            val m=PopupMenu(this,v)
            fun item(s:String,f:()->Unit)=m.menu.add(Tr.of(s)).setOnMenuItemClickListener{ui.action("Meniu",f);true}
            fun go(by:Int){val all=MenuOrder.read(this,key);val mine=MenuOrder.step(order(),name,by);MenuOrder.write(this,key,all.filter{it !in mine}+mine);draw()}
            if(key=="menuOrder")item("Deschide"){navigate(name)}
            if(key=="menuOrder"&&name in SideLayout.modules&&name!=screen&&SideLayout.fits(areaDp))item("Deschide alături"){setSide(name)}
            item("Mută mai sus"){go(-1)};item("Mută mai jos"){go(1)};item("Mută primul"){go(-1000)};item("Mută ultimul"){go(1000)}
            item(if(menuRight)"Meniul în stânga" else "Meniul în dreapta"){prefs.edit().putBoolean("menuRight",!menuRight).apply();draw()}
            item(if(sidebarCollapsed)"Extinde meniul" else "Restrânge meniul"){toggleSidebar()}
            m.show();return true
        }
        v.isContextClickable=true;v.setOnContextClickListener{show()};v.setOnLongClickListener{show()}
    }
    /** A right click that no control has used. */
    override fun onGenericMotionEvent(event:android.view.MotionEvent):Boolean{
        if(event.actionMasked!=android.view.MotionEvent.ACTION_BUTTON_PRESS||event.actionButton!=android.view.MotionEvent.BUTTON_SECONDARY)return super.onGenericMotionEvent(event)
        val top=window.decorView as? FrameLayout?:return false
        val spot=View(this);top.addView(spot,FrameLayout.LayoutParams(1,1).apply{leftMargin=event.x.toInt();topMargin=event.y.toInt()})
        val m=PopupMenu(this,spot);fun item(s:String,f:()->Unit)=m.menu.add(Tr.of(s)).setOnMenuItemClickListener{ui.action("Meniu",f);true}
        if(full)item("Ieși din ecranul complet"){setFull(false)} else if(wide)item("Ecran complet"){setFull(true)}
        item("Înapoi"){goBack()};if(path.canForward)item("Înainte"){goForward()};item("Acasă"){navigate("Acasă")};item("Caută un modul sau un indicativ"){searchModules()};item("Notează o problemă"){reportProblem()};item("Copiază tot jurnalul"){copyDiagnostics()}
        if(wide)item(if(menuRight)"Meniul în stânga" else "Meniul în dreapta"){prefs.edit().putBoolean("menuRight",!menuRight).apply();draw()}
        item("Taste și mouse"){showKeys()};item("Accesibilitate și setări"){navigate("Setări")}
        m.setOnDismissListener{top.removeView(spot)};spot.post{runCatching{m.show()}.onFailure{top.removeView(spot)}};return true
    }
    private fun toggleSidebar(){prefs.edit().putBoolean(DesktopLayout.menuKey(widthDp),!sidebarCollapsed).apply();draw()}
    private fun searchModules(){
        val all=groups.flatMap{g->g.modules.map{it to g.name}}.map{(m,g)->m.name to "$g ${m.description}"+if(m.name=="Sateliți și QO-100")" q100 qo100 es'hail" else ""}+("Setări" to "temă culoare aspect accesibilitate contrast stângaci baterie performanță consum DeX mărime indicativ locator stația mea ppm alerte permisiuni copie")
        fun plain(s:String)=java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT)
        var shown=all.map{it.first};val seek="Caută indicativul "
        val names=ArrayAdapter(this,android.R.layout.simple_list_item_1,shown.toMutableList())
        val field=edit("Funcție sau indicativ, de exemplu: hartă, YO4VLS");val list=ListView(this).apply{adapter=names}
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(8),dp(20),0);addView(field);addView(list,LinearLayout.LayoutParams(-1,dp(320)))}
        val dialog=TrDialog(this).setTitle("Caută un modul sau un indicativ").setView(box).setNegativeButton("Închide",null).create()
        fun open(i:Int){shown.getOrNull(i)?.let{dialog.dismiss();if(it.startsWith(seek))lookup(it.removePrefix(seek)) else navigate(it)}}
        list.setOnItemClickListener{_,_,i,_->open(i)}
        watch(field){q->shown=(if(CallLookup.looksLike(q))listOf(seek+AprsProtocol.normalize(q)) else emptyList())+all.filter{(n,d)->plain(q).trim() in plain("$n $d")}.map{it.first};names.clear();names.addAll(shown)}
        field.setOnEditorActionListener{_,_,_->open(0);true}
        dialog.show();field.requestFocus()
    }
    /** Ctrl shortcuts for DeX and tablets with a keyboard; focused text fields keep their own shortcuts. */
    override fun onKeyShortcut(keyCode:Int,event:KeyEvent):Boolean {
        if(event.isCtrlPressed&&!event.isAltPressed){
            Shortcuts.find(shortcutMap(),keyCode,event.isShiftPressed)?.let{if(shortcut(it))return true}
        }
        return super.onKeyShortcut(keyCode,event)
    }
    private fun draw() {
        AppLog.screen=screen;val start=android.os.SystemClock.elapsedRealtime()
        closePanels()
        try {
            AppTheme.apply(this);AppTheme.window(this)
            drawShell()
            val ms=android.os.SystemClock.elapsedRealtime()-start;if(ms>700)AppLog.event(this,"LENT","$screen: desenat în $ms ms")
        } catch(e:Exception) {
            CrashJournal.record(this,"Interfață",e)
            showRecovery()
        }
    }
    /** Closes the side modules that are no longer wanted, before the page is drawn, and makes the one in front. A module never stands both beside the page and as the page. */
    private fun placeSide(){
        val name=sideShown;val open=if(name==null)emptyList() else sideTabs
        val face="${AppTheme.palette.hashCode()} ${AppTheme.scale} ${AppTheme.bold} ${Tr.english} ${resources.displayMetrics.density}"
        panes.values.toList().forEach{if(it.name !in open||it.name==screen||it.face!=face){panes.remove(it.name);it.close()} else it.detach()}
        SideLayout.room=if(name==null)null else contentDp
        if(name!=null&&name !in panes)panes[name]=SidePane(this,name,face,paneHost)
        panes.values.forEach{it.awake(it.name==name)}
    }
    /** A page that is already open is drawn again, so that it shows the conversation chosen in the side module. */
    private val paneHost by lazy{PaneHost({if(it==screen)draw() else navigate(it)},::lookup,{key->navigate("APRS");aprsPanel?.showOnMap(key)},{to->navigate("APRS");aprsPanel?.write(to)},::listenOn,ownInventory)}
    private fun fillSide(box:LinearLayout){
        val name=sideShown?:return;box.removeAllViews()
        box.addView(SideHead(this,sideTabs.filter{it!=screen},name,{setSide(it)},::closeTab,::navigate,::sideMenu){setSide(null)}.view,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
        panes[name]?.let{box.addView(it.view,LinearLayout.LayoutParams(-1,0,1f))}
    }
    private fun addSide(frame:LinearLayout){
        sideBox=null;if(sideShown==null)return;val unit=resources.displayMetrics.density*AppTheme.scale/100f;val area=areaDp
        val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;tag="side:box"};fillSide(box);sideBox=box
        frame.addView(SideGrip(this,unit,area,box,sideShare,accent){p->prefs.edit().putInt("sideShare",p).apply();val was=SideLayout.split(true);SideLayout.room=contentDp;if(!module(screen)||screen=="SDR"&&SideLayout.split(true)!=was)draw()},LinearLayout.LayoutParams(dp(SideLayout.GRIP),-1))
        frame.addView(box,LinearLayout.LayoutParams(dp(SideLayout.width(area,sideShare)),-1))
    }
    /** Opens [name] in front, or closes the panel; the list of open modules is kept for the next time. The open page stays as it is. */
    private fun setSide(name:String?,share:Int?=null,tabs:List<String> =if(name==null)sideTabs else SideLayout.open(sideTabs,name)){
        val had=sideShown!=null&&sideBox!=null
        prefs.edit().apply{putString("sideTabs",SideLayout.store(tabs));if(name==null)remove("side") else {putString("side",name);putString("sideLast",name)};share?.let{putInt("sideShare",it)}}.apply()
        AppLog.event(this,"PANOU",name?:"închis")
        // Another module in the same place: nothing else is touched.
        val box=sideBox;if(had&&share==null&&sideShown!=null&&box!=null){placeSide();fillSide(box);drawnFor=windowFacts();return}
        // The receiver belongs to a service and goes on while its page is arranged again.
        if(module(screen)&&screen!="SDR")reframe() else draw()
    }
    private fun closeTab(name:String){val next=SideLayout.after(sideTabs.filter{it!=screen},name);setSide(next,tabs=sideTabs-name)}
    private fun workspace():Workspace?=SideLayout.workspaces.firstOrNull{it.id==prefs.getString("workspace",null)}
    private fun sideMenu(){
        val now=workspace()
        SideMenu.show(this,screen,sideShown,now,now!=null&&prefs.contains("workspace:${now.id}"),::useWorkspace,{setSide(it)},
            {now?.let{w->sideShown?.let{s->val page=screen.takeIf(::module)?:w.main;val all=(listOf(s)+sideTabs).distinct()-page
                if(all.isNotEmpty())prefs.edit().putString("workspace:${w.id}",w.copy(main=page,sides=all,share=sideShare).store()).apply()}};Notice.makeText(this,"Aranjarea a fost păstrată",Notice.LENGTH_SHORT).show()},
            {now?.let{w->prefs.edit().remove("workspace:${w.id}").apply();useWorkspace(w)}})
    }
    private fun useWorkspace(w:Workspace){
        val x=SideLayout.read(w,prefs.getString("workspace:${w.id}",null),::module);prefs.edit().putString("workspace",w.id).apply()
        if(screen==x.main)setSide(x.side,x.share,x.sides) else {
            prefs.edit().putString("side",x.side).putString("sideLast",x.side).putString("sideTabs",SideLayout.store(x.sides)).putInt("sideShare",x.share).apply();navigate(x.main)}
    }
    /** The page and the module beside it take the whole screen. Only for wide windows; it is not remembered. */
    private var full=false
    private var barsHidden=false
    private fun setFull(on:Boolean){
        if(on==full||on&&!wide)return;full=on;AppLog.event(this,"FEREASTRĂ",if(on)"ecran complet" else "ecran normal")
        if(module(screen)&&screen!="SDR")reframe() else draw()
        if(on)Notice.makeText(this,"Ieși din ecranul complet cu Înapoi, Esc sau F11",Notice.LENGTH_LONG).show()
    }
    private fun systemBars(hide:Boolean){
        if(android.os.Build.VERSION.SDK_INT>=30)window.insetsController?.let{c->if(hide){c.systemBarsBehavior=android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE;c.hide(WindowInsets.Type.systemBars())} else c.show(WindowInsets.Type.systemBars())}
        else if(hide)window.addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN) else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)
    }
    private fun finishShell(root:LinearLayout,frame:LinearLayout,menuBar:Pair<View,LinearLayout.LayoutParams>?){
        if(menuRight)menuBar?.let{(v,p)->frame.addView(v,p)}
        if(!wide) {
            val nav=row().apply {background=ui.shape(panel,18,ui.stroke);setPadding(dp(5),dp(4),dp(5),dp(4))}
            (listOf(navItem("Acasă","home",screen=="Acasă",false,"Acasă"))+groups.map{g->navItem(g.name,g.icon,currentGroup()==g,false,groupPage(g))}).let{if(AppTheme.leftHand)it.reversed() else it}.forEach{nav.addView(it,LinearLayout.LayoutParams(0,-2,1f))}
            frame.addView(nav,LinearLayout.LayoutParams(-1,-2))
        }
        root.addView(frame,LinearLayout.LayoutParams(-1,0,1f));Tr.dress(root);setContentView(root);if(!typing){typing=true;TypeRule.watch(window.decorView)};root.requestApplyInsets()
    }
    private fun drawShell(keep:Boolean=false) {
        if(!wide)full=false;if(full!=barsHidden){barsHidden=full;systemBars(full)}
        drawnFor=windowFacts();placeSide()
        // The title of the window and of its entry in the task bar.
        title=if(screen=="Acasă")"Radio & IoT" else "$screen · Radio & IoT"
        val root=DropRoot(this,accent,::dropped).apply { orientation=LinearLayout.VERTICAL;setBackgroundColor(bg);setPadding(dp(14),dp(12),dp(14),dp(10)) }
        if(android.os.Build.VERSION.SDK_INT>=30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { v,i ->
                val b=i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left+dp(14),b.top+dp(10),b.right+dp(14),b.bottom+dp(8));i
            }
        }
        val header=row().apply{gravity=Gravity.CENTER_VERTICAL}
        val logo=ModuleIcon(this,"radio",accent).apply {
            background=shape(ui.accentSoft,13);setPadding(dp(9),dp(9),dp(9),dp(9))
        }
        // The phone header keeps its size so that the name always fits next to the tools.
        val logoSize=if(wide)dp(46) else ((if(resources.configuration.screenWidthDp<400)34 else 42)*resources.displayMetrics.density).toInt()
        if(desk){
            fun way(label:String,icon:String,tag:String,on:Boolean,tap:()->Unit)=header.addView(iconButton(label,icon,tag,false,false,tap).apply{isEnabled=on;alpha=if(on)1f else .35f},LinearLayout.LayoutParams(dp(44),dp(48)).apply{rightMargin=dp(4)})
            way("Înapoi","back","action:back",screen!="Acasă"||path.canBack){goBack()};if(wide)way("Înainte","next","action:forward",path.canForward){goForward()}
        }
        header.addView(logo,LinearLayout.LayoutParams(logoSize,logoSize).apply{rightMargin=logoSize/4})
        val brand=col()
        put(brand,text("Radio & IoT",if(wide)22f else 20f,fg,true).apply{maxLines=1;if(!wide)textSize=20f},0)
        put(brand,text(if(wide)(if(screen=="Acasă")"CONTROL CENTER • BETA" else listOfNotNull(currentGroup()?.name?.takeIf{it!=screen},screen).joinToString("  ›  ")) else "BETA ${appVersion(this)}",10f,muted,true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;if(!wide)textSize=10f else if(screen!="Acasă"){textSize=12.5f*AppTheme.scale/100f;tag="where"};letterSpacing=if(wide&&screen!="Acasă").02f else .12f},0)
        linkCaption=brand.getChildAt(1) as? TextView;linkTitle=linkCaption?.text?.toString().orEmpty();linksShown=-1;showLinks()
        listOf(logo,brand).forEach{v->v.isClickable=true;v.pointerIcon=hand;v.tooltipText="Conexiuni";v.setOnClickListener{LinkList.show(this,screen,::navigate)}}
        logo.contentDescription="Conexiuni";logo.tag="action:links";logo.isFocusable=true;brand.gravity=Gravity.CENTER_VERTICAL;brand.minimumHeight=dp(48)
        header.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
        if(wide)header.addView(iconButton(if(sidebarCollapsed)"Extinde meniul" else "Restrânge meniul","menu","action:sidebar"){toggleSidebar()},0,LinearLayout.LayoutParams(dp(48),dp(48)).apply{rightMargin=dp(8)})
        // Names beside the icons only where they leave room for the title.
        val named=wide&&widthDp>=DesktopLayout.NAMED
        fun tool(label:String,icon:String,tag:String,active:Boolean,tap:()->Unit){
            header.addView(iconButton(label,icon,tag,active,named,tap),LinearLayout.LayoutParams(if(named)-2 else dp(46).coerceAtMost((48*resources.displayMetrics.density).toInt()),dp(48)).apply{leftMargin=dp(if(wide)8 else 2)})
        }
        if(wide&&SideLayout.fits(areaDp))tool("Panou alăturat","split","action:side",sideShown!=null){sideMenu()}
        if(wide)header.addView(iconButton("Ecran complet","full","action:full",false,false){setFull(true)},LinearLayout.LayoutParams(dp(46),dp(48)).apply{leftMargin=dp(8)})
        tool("Caută","search","action:search",false){searchModules()}
        tool("Notează","note","action:note",false){reportProblem()}
        tool("Jurnal","diagnostic","nav:Diagnostice",screen=="Diagnostice"){navigate("Diagnostice")}
        tool("Setări","gear","nav:Setări",screen=="Setări"){navigate("Setări")}
        if(wide)tool("Închide","power","action:exit",false){exitApp()}
        // For a left hand the tools stand before the name.
        if(AppTheme.leftHand&&!wide){val tools=(0 until header.childCount).map{header.getChildAt(it)}.filter{it.tag!=null};tools.forEachIndexed{i,v->header.removeView(v);header.addView(v,i)}}
        if(!full)put(root,header,12)
        var menuBar:Pair<View,LinearLayout.LayoutParams>?=null
        val frame=if(wide)row() else LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        if(wide&&!full) {
            val collapsed=sidebarCollapsed
            fun side(label:String,icon:String,active:Boolean,destination:String)=navItem(if(collapsed)"" else label,icon,active,true,destination).apply{contentDescription=label;tooltipText=label;minimumHeight=dp(44)}
            val nav=col().apply{background=ui.shape(panel,20,ui.stroke);setPadding(dp(8),dp(10),dp(8),dp(10))}
            put(nav,side("Acasă","home",screen=="Acasă","Acasă"),4)
            menuGroups().forEach { group ->
                if(collapsed)put(nav,View(this).apply{setBackgroundColor(ui.stroke);minimumHeight=dp(1)},6)
                else put(nav,text(group.name.uppercase(),11f,muted,true).apply{setPadding(dp(12),dp(12),dp(4),dp(4));letterSpacing=.08f;tag="menu:group:${group.name}";menuOn(this,group.name,"menuGroups"){menuGroups().map{it.name}}},2)
                menuModules(group).forEach { m -> put(nav,side(m.name,m.icon,screen==m.name,m.name).apply{menuOn(this,m.name,"menuOrder"){menuModules(group).map{it.name}}},2) }
            }
            val sidebar=ScrollView(this).apply{isFillViewport=true;isVerticalScrollBarEnabled=false;addView(nav)}
            menuBar=sidebar to LinearLayout.LayoutParams(dp(if(collapsed)66 else 232),-1).apply{if(menuRight)leftMargin=dp(18) else rightMargin=dp(18)}
            if(!menuRight)menuBar?.let{(v,p)->frame.addView(v,p)}
        }
        val kept=pageContent.takeIf{keep}
        if(kept!=null){
            (kept.parent as? android.view.ViewGroup)?.removeView(kept);body.setPadding(dp(if(wide)4 else 0),dp(6),dp(if(wide)12 else 0),dp(18))
            frame.addView(kept,if(wide)LinearLayout.LayoutParams(0,-1,1f)else LinearLayout.LayoutParams(-1,0,1f));addSide(frame);finishShell(root,frame,menuBar);return
        }
        body=col().apply {setPadding(dp(if(wide)4 else 0),dp(6),dp(if(wide)12 else 0),dp(18))}
        val scroll=ScrollView(this).apply{isFillViewport=true;addView(body);isVerticalScrollBarEnabled=desk;isScrollbarFadingEnabled=true;scrollBarStyle=View.SCROLLBARS_OUTSIDE_OVERLAY}
        // Module controls that must stay visible while the page scrolls.
        footer=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE;setPadding(0,dp(4),0,dp(4))}
        val content=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(scroll,LinearLayout.LayoutParams(-1,0,1f));addView(footer,LinearLayout.LayoutParams(-1,-2))}
        // The SDR page has its own controls. Everywhere else the running receiver stays at hand.
        pageContent=content
        playerBar=if(screen=="SDR")null else PlayerBar(this,ui,::navigate).also{content.addView(it.view,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4);bottomMargin=dp(6)});it.refresh()}
        frame.addView(content,if(wide)LinearLayout.LayoutParams(0,-1,1f)else LinearLayout.LayoutParams(-1,0,1f));addSide(frame)
        finishShell(root,frame,menuBar)
        try {
            when(screen) {
                "Acasă" -> home()
                "Administrare dispozitive" -> ManagedDevices(this).render(body)
                "Echipamente" -> devices()
                "Coduri QR" -> CodesPanel(this,body,ownInventory).render()
                "Diagnostic SDR" -> sdrDiagPanel=SdrDiagPanel(this,body,{sdrDiagBusy()},{navigate(it)}).also{it.render()}
                "Consolă TCP" -> tcpPanel=TcpPanel(this,body).also{it.render()}
                "Home Assistant" -> haPanel=HaPanel(this,body){draw()}.also{it.render()}
                "USB Analyzer" -> usbPage=UsbPage(this,body,{sdrDiagBusy()},{navigate(it)},::keepUsb).also{it.render()}
                "SDR" -> sdr()
                "Receptoare / Decodoare" -> {audioDecoder=AudioDecoderPanel(this,body,footer,::listenOn);audioDecoder?.render()}
                "RF Analyzer" -> {
                    rfPanel=RfPanel(this,body,{count->bleSummary=ScanSummary(count,"BLE",System.currentTimeMillis())},ownInventory){next->stopSdr();requestHackRf(next)}
                    rfPanel?.render(rfInitialTab);rfInitialTab=0
                }
                "Rețea" -> {
                    networkPanel=NetworkPanel(this,body,{count,scope->lanSummary=ScanSummary(count,scope,System.currentTimeMillis())},{name,kind,address,notes->offerInventory(name,kind,address,notes)},{HaSession.inventory()})
                    networkPanel?.render()
                }
                "Mesh" -> {meshPage=MeshPage(this,body,go=::navigate);meshPage?.render()}
                "Meshtastic" -> {meshtasticPanel=MeshtasticPanel(this,body,footer);meshtasticPanel?.render()}
                "MeshCore Companion" -> {meshPanel=MeshCorePanel(this,body,footer,ownInventory);meshPanel?.render()}
                "APRS" -> {aprsPanel=AprsPanel(this,body,{navigate("Sateliți și QO-100")},::aprsReceiver,::prepareTx);aprsPanel?.render()}
                "Firmware" -> {firmwareIdent=FirmwareIdentPanel(this,body,::navigate);firmwareIdent?.render();firmwareCatalog=FirmwareCatalog(this,body);firmwareCatalog?.render();firmwarePanel=FirmwarePanel(this,body);firmwarePanel?.render();sdImagePanel=SdImagePanel(this,body);sdImagePanel?.render()}
                "SDR Online" -> {onlinePanel=OnlineRadioPanel(this,body);onlinePanel?.render()}
                "RoLink Live" -> {onlinePanel=OnlineRadioPanel(this,body);onlinePanel?.render(true)}
                "Stații la distanță" -> {remotePanel=RemoteRadioPanel(this,body,0);remotePanel?.render();remotePanel2=RemoteRadioPanel(this,body,1);remotePanel2?.render()}
                "Radio Manager" -> {radioManagerPanel=RadioManagerPanel(this,body);radioManagerPanel?.render()}
                "Caută indicativ" -> CallPage(this,body,::lookup).render()
                "Unelte radioamator" -> {hamPanel=HamToolsPanel(this,body,::listenOn,::navigate);hamPanel?.render()}
                "Emisie HackRF" -> {txPanel=TxPanel(this,body,footer,::requestHackRf,::stopLocalSdr);txPanel?.render()}
                "Antenna & Propagation Lab" -> {labPanel=LabPanel(this,body,footer,::listenOn,::navigate);labPanel?.render()}
                "Simulare acoperire" -> {coveragePanel=CoveragePanel(this,body);coveragePanel?.render()}
                "Hartă radio" -> {mapPanel=RadioMapPanel(this,body,::listenOn,::navigate);mapPanel?.render()}
                "Nave și avioane" -> {trafficPanel=TrafficPanel(this,body,::trafficReceiver);trafficPanel?.render()}
                "Sateliți și QO-100" -> {satPanel=SatPanel(this,body,footer,::listenOn,::prepareTx,::navigate);satPanel?.render()}
                "Ascultă trecerea" -> {passPanel=PassPanel(this,body,footer,::passReceiver,::navigate);passPanel?.render()}
                "Înregistrări și spațiu" -> {libraryPanel=LibraryPanel(this,body);libraryPanel?.render()}
                "NAVTEX și hărți meteo" -> {marinePanel=MarinePanel(this,body,::livePreset,::navigate);marinePanel?.render()}
                "FT8, WSPR și CW" -> {digiPanel=DigiPanel(this,body,::livePreset);digiPanel?.render()}
                "Spectru panoramic" -> {panoPanel=PanoPanel(this,body,::panoReceiver,::listenOn);panoPanel?.render()}
                "Radiosonde" -> {sondePanel=SondePanel(this,body,{livePreset(it,LiveMode.RS41)},{navigate("SDR")});sondePanel?.render()}
                "Propagare live" -> {propPanel=PropPanel(this,body,::listenOn,::decodeOn,::navigate,::lookup);propPanel?.render()}
                "HF și propagare" -> {hfPanel=HfPanel(this,body,footer,::listenOn,::decodeOn,::prepareTx,::navigate);hfPanel?.render()}
                "EmComm și VARA" -> {emPanel=EmPanel(this,body,::prepareTx);emPanel?.render()}
                "Instrumente RF" -> {instrumentsPanel=RfInstrumentsPanel(this,body);instrumentsPanel?.render()}
                "MQTT" -> {mqttPanel=MqttPanel(this,body);mqttPanel?.render()}
                "USB Serial" -> {serialPanel=UsbSerialPanel(this,body);serialPanel?.render()}
                "Meteo" -> WeatherPanel(this,body,{
                    val n=HaSession.readAll{prefString("haUrl$it","")}
                    Notice.makeText(this,if(n>0)"Citire HA solicitată. Apasă Actualizează afișarea după câteva secunde." else "Configurează mai întâi Home Assistant L1/L2.",Notice.LENGTH_LONG).show()
                },{hz->sensorPreset(hz)}).render()
                "IoT utilitare" -> {toolsPanel=LocalToolsPanel(this,body);toolsPanel?.render()}
                "Diagnostic telefon" -> {diagnosticPhone=PhoneDiagnosticsPanel(this,body,{openRf(0)},{openRf(1)});diagnosticPhone?.render()}
                "Baze de date" -> {identityDbPanel=IdentityDatabasePanel(this,body);identityDbPanel?.render()}
                "Diagnostice" -> diagnostics()
                "Setări" -> {
                    title("Setări","Pentru toată aplicația. Schimbările se păstrează imediat.")
                    val set=SettingsPanel(this,body){OwnPlace.ask(this,ownPlace)};settingsPanel=set;set.header();set.section("Limba"){set.language()}
                    put(body,button("Închide aplicația complet"){exitApp()}.apply{tag="set:exit"},8)
                    set.section("Stația mea"){set.station()};set.section("Radio"){set.radio()};set.section("Aspect"){}
                    ThemeSettingsPanel(this,body){
                        val y=(body.parent as? ScrollView)?.scrollY?:0
                        draw()
                        (body.parent as? ScrollView)?.let{s->s.post{s.scrollTo(0,y)}}
                    }.render()
                    fun again(){val y=(body.parent as? ScrollView)?.scrollY?:0;draw();(body.parent as? ScrollView)?.let{x->x.post{x.scrollTo(0,y)}}}
                    val comfort=ComfortPanel(this,body,::again);set.section("Accesibilitate"){comfort.access()};set.section("Consum"){comfort.power()}
                    set.section("Alerte"){AlertsCard(this,body,AlertKind.entries,false).render()}
                    set.section("Permisiuni"){set.permissions()}
                    set.section("Spațiu"){val c=ui.card(body,"Spațiu și înregistrări");put(c,text("Vezi cât ocupă aplicația și ștergi ce nu mai îți trebuie.",13f,muted),6);put(c,button("Deschide"){navigate("Înregistrări și spațiu")}.apply{tag="set:library"})}
                    set.section("Copii"){backupPanel=BackupPanel(this,body){recreate()};backupPanel?.render()}
                }
                "Plan dezvoltare" -> roadmap()
                else -> currentGroup()?.let{groupOverview(it)} ?: home()
            }
            Tr.dress(body)
            if(screen !in setOf("SDR","APRS","Receptoare / Decodoare","Sateliți și QO-100","HF și propagare","Antenna & Propagation Lab","Hartă radio","Propagare live")&&module(screen)&&body.childCount>1&&CardLayout.all(body).size>2)body.addView(foldAll(),1,LinearLayout.LayoutParams(-1,-2))
        } catch(e:Exception) {
            CrashJournal.record(this,"Modul: $screen",e)
            closePanels();body.removeAllViews()
            // Pages such as SDR and APRS rearrange this area; it returns to a plain scrolling page.
            (scroll.parent as? android.view.ViewGroup)?.removeView(scroll);content.removeAllViews();content.orientation=LinearLayout.VERTICAL;scroll.visibility=View.VISIBLE;content.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
            title("Modul indisponibil","Celelalte module pot fi folosite. Detaliile sunt în jurnalul local.")
            put(body,button("Încearcă din nou"){draw()})
            put(body,button("Deschide diagnostice"){navigate("Diagnostice")})
            put(body,button("Înapoi la Acasă"){navigate("Acasă")})
        }
    }
    private fun module(name:String)=name=="Setări"||name=="Diagnostice"||groups.any{g->g.modules.any{it.name==name}}
    /** One tap closes or opens every card of the page. */
    private fun foldAll():View{
        lateinit var b:TextView
        fun open()=CardLayout.all(body).any{!it.state()}
        fun label(){b.text=if(open())"Restrânge toate cardurile" else "Deschide toate cardurile"}
        b=text("",13f,accent,true).apply{tag="cards:all";gravity=Gravity.CENTER_VERTICAL or Gravity.END;minHeight=dp(40);setPadding(dp(8),0,dp(8),0);isClickable=true;isFocusable=true
            setOnClickListener{val v=open();CardLayout.all(body).forEach{it.fold(v)};label()}}
        b.post{label()};label();return b
    }
    private fun showRecovery() {
        closePanels();panes.values.forEach{it.close()};panes.clear()
        val r=col().apply{setBackgroundColor(bg);setPadding(dp(24),dp(60),dp(24),dp(24))}
        put(r,text("Radio & IoT • recuperare",24f,fg,true))
        put(r,text("Interfața nu a putut fi inițializată. Jurnalul se păstrează local.",15f,muted))
        put(r,button("Copiază jurnal"){copyDiagnostics()})
        put(r,button("Reîncearcă"){screen="Acasă";draw()})
        setContentView(r)
    }
    /** Reads and anonymizes about a megabyte, so it is never called on the main thread by the screens. */
    private fun diagnosticsText():String {
        val problems=AppLog.problems(this)
        return listOf("Radio & IoT ${appVersion(this)} beta · Android SDK ${android.os.Build.VERSION.SDK_INT} · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · ecran ${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp} dp",
            "--- probleme în această versiune ---",problems.joinToString("\n"){p->"${p.last} | ${p.area} | ${p.text}"+if(p.times>1)" (×${p.times})" else ""}.ifBlank{"Nicio problemă notată."},
            "--- verificarea telefonului ---",SelfCheck.run(this).joinToString("\n"){it.line},
            "--- erori ---",CrashJournal.read(this).ifBlank{"Nicio eroare înregistrată."},
            "--- evenimente (cele mai noi primele) ---",AppLog.newestFirst(AppLog.anonymous(AppLog.all(this))).ifBlank{"Jurnal de evenimente gol."}).joinToString("\n")
    }
    private fun withDiagnostics(use:(String)->Unit) {
        Thread{val r=runCatching{diagnosticsText()};runOnUiThread{if(!isDestroyed)r.onSuccess(use).onFailure{CrashJournal.record(this,"Raport beta",it);Notice.makeText(this,"Raportul nu a putut fi creat",Notice.LENGTH_LONG).show()}}}.start()
    }
    /** What the owner saw, in their own words, placed in the log at the right moment. */
    private fun reportProblem() {
        val field=EditText(this).apply{hint="De exemplu: sunetul s-a oprit după un minut";minLines=3;gravity=Gravity.TOP;tag="log:words"}
        TrDialog(this).setTitle("Notează o problemă sau o idee").setMessage("Ecranul: $screen. Scrie ce ai făcut și ce s-a întâmplat sau ce ai vrea să fie altfel. Rămâne în jurnalul de pe telefon până îl trimiți tu.").setView(field).setNegativeButton("Renunță",null)
            .setPositiveButton("Adaugă în jurnal"){_,_->val s=field.text.toString().trim();if(s.isNotEmpty()){AppLog.problem(AppLog.MINE,"$screen: "+s.take(500));if(screen=="Diagnostice")draw() else Notice.makeText(this,"Notat în jurnal",Notice.LENGTH_SHORT).show()}}.show()
    }
    private fun shareDiagnostics() = withDiagnostics{full->
        startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(android.content.Intent.EXTRA_SUBJECT, "Jurnal Radio & IoT ${appVersion(this@MainActivity)}"); putExtra(android.content.Intent.EXTRA_TEXT, AppLog.forClipboard(full))
        }, "Trimite jurnalul"))
    }
    private fun copyDiagnostics() = withDiagnostics{full->
        val text=AppLog.forClipboard(full)
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Radio & IoT — diagnostice",text))
        Notice.makeText(this,if(text==full)"Tot jurnalul a fost copiat (${full.lines().size} linii)" else "Jurnal prea mare: copiate cele mai noi linii. Salvează-l ca fișier pentru tot.",Notice.LENGTH_LONG).show()
    }
    private fun saveDiagnostics() = startActivityForResult(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("text/plain")
        .putExtra(android.content.Intent.EXTRA_TITLE,"jurnal-radio-iot-${java.text.SimpleDateFormat("yyyyMMdd-HHmm",Locale.ROOT).format(java.util.Date())}.txt"),LOG_OUT)
    private fun diagnostics() {
        title("Jurnal beta","Versiune ${appVersion(this)} beta. Jurnalul rămâne pe telefon; îl trimiți numai tu.")
        ui.rows(body,listOf(ui.button("Copiază tot jurnalul",ButtonKind.PRIMARY){copyDiagnostics()}.apply{tag="log:copy"},ui.button("Șterge tot jurnalul",ButtonKind.NORMAL){clearLog()}.apply{tag="log:clear"}),2,10)
        val problems=AppLog.problems(this);val errors=CrashJournal.read(this)
        val s=card(body,if(problems.isEmpty())"Nicio problemă notată în această versiune" else if(problems.size==1)"O problemă în această versiune" else "${problems.size} feluri de probleme în această versiune")
        fun forget(p:AppLog.Problem)=TrDialog(this).setTitle(if(p.area==AppLog.MINE)"Ștergi nota?" else "Ștergi problema?").setMessage(p.text.take(200)).setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->AppLog.forget(this,p);draw()}.show()
        val (mine,found)=problems.partition{it.area==AppLog.MINE}
        (mine+found.take(8)).forEachIndexed{i,p->val line=row().apply{gravity=Gravity.TOP};val words=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
            line.addView(words,LinearLayout.LayoutParams(0,-2,1f));line.addView(ui.chip("✕"){forget(p)}.apply{contentDescription="Șterge";tag="log:forget:$i"},LinearLayout.LayoutParams(dp(48),dp(48)));put(s,line,2)
            put(words,text(p.area+(if(p.times>1)" • de ${p.times} ori" else "")+" • "+p.last.take(16),12f,AppTheme.palette.warn,true),2);put(words,text(p.text.substringBefore(" [").take(260),14f,fg).apply{setTextIsSelectable(true)},8)}
        if(found.size>8)put(s,text("Restul de ${found.size-8} sunt în raport.",12f,muted),6)
        put(s,button("Notează o problemă"){reportProblem()}.apply{tag="log:report"},4)
        put(s,ui.button("Trimite raportul",ButtonKind.PRIMARY){shareDiagnostics()},4)
        put(s,ui.button("Salvează ca fișier",ButtonKind.NORMAL){saveDiagnostics()})
        put(s,text("Parolele, pozițiile, adresele MAC, IP și e-mail sunt mascate. Raportul poate conține indicative, nume de dispozitive și ce scrii tu; citește-l înainte de a-l trimite.",12f,muted),0)
        val check=card(body,"Verificarea telefonului");val state=text("Verific…",14f,muted).apply{tag="log:check"};put(check,state,4)
        Thread{val r=runCatching{SelfCheck.run(applicationContext)};runOnUiThread{if(state.isAttachedToWindow)r.onSuccess{l->check.removeView(state);l.sortedByDescending{it.state}.forEach{i->put(check,text(i.line,14f,when(i.state){SelfCheck.State.OK->muted;SelfCheck.State.NOTE->fg;else->AppTheme.palette.danger}).apply{tag="log:check:"+i.name},4)}}.onFailure{state.text="Verificarea a eșuat: ${it.javaClass.simpleName}"}}}.start()
        ui.put(body,ui.button("Toate conexiunile"){LinkList.show(this,screen,::navigate)}.apply{tag="diag:links:open"},8)
        DiagCenter(this,ui,{(0..1).filter{prefString("haUrl$it","").isNotBlank()}.map{i->Triple("Home Assistant ${i+1}",HaSession.sites[i].data?.let{HaReport.of(it)},if(HaSession.sites[i].checkedAt>0&&HaSession.sites[i].data==null)HaSession.sites[i].status else null)}}){text,kind->resourcePanel.save(text,"istoric-radio-iot.$kind","application/json")}.render(body)
        resourcePanel.render(body)
        val events=card(body,"Evenimente")
        put(events,text("Ultimele 120 de linii: pornire, închideri, internet, USB, SDR, MeshCore, pagini web, navigare. „!” înseamnă problemă.",12f,muted))
        put(events,text(AppLog.tail(this,120).ifBlank{"Nu există evenimente înregistrate."},12f,muted).apply{typeface=Typeface.MONOSPACE;setTextIsSelectable(true)})
        val c=card(body,"Erori tehnice")
        put(c,text(errors.ifBlank{"Nu există erori înregistrate."},13f,muted).apply {typeface=Typeface.MONOSPACE;setTextIsSelectable(true)})
    }
    private fun clearLog(){TrDialog(this).setTitle("Ștergi tot jurnalul?").setMessage("Se șterg problemele, notele tale, evenimentele și erorile tehnice. Istoricul din Diagnostice rămâne. Copiază întâi jurnalul, dacă îți mai trebuie.").setNegativeButton("Renunță",null)
        .setPositiveButton("Șterge"){_,_->CrashJournal.clear(this);AppLog.clear(this);AppLog.deviceHeader(this);draw();Notice.makeText(this,"Jurnal șters. De aici începe proba nouă.",Notice.LENGTH_LONG).show()}.show()}
    private var homePage:HomePage?=null
    private fun openCards():Pair<HomePage,HomeLive>{val p=HomePage(this,ui,::navigate);homePage=p;return p to HomeLive(this,ui).also{homeLive=it}}
    private fun groupOverview(g:Group) {
        put(body,text(g.name,26f,fg,true),10)
        val (page,live)=openCards();put(body,page.now,0)
        val byName=g.modules.associateBy{it.name}
        for((name,list) in HomePlan.sections(g.name,g.modules.map{it.name}))page.section(body,name,list.map{byName.getValue(it).let{m->page.row(m.name,m.description,m.icon,live)}},HomePlan.rows(contentDp))
        refreshDashboard();startDashboardTicker()
    }
    private fun homeIds():List<String> {
        // Cards with live information come first until the user arranges them.
        val defaults=(listOf("RoLink Live","SDR","APRS","Rețea","RF Analyzer","SDR Online","Home Assistant","Sateliți și QO-100","HF și propagare")+groups.flatMap{it.modules}.map{it.name}).distinct()-HomePlan.WEATHER
        val saved=runCatching{val j=JSONArray(prefString("homeOrder","[]"));(0 until j.length()).map{j.optString(it)}}.getOrDefault(emptyList())
        return HomeOrder.normalize(defaults,saved)
    }
    private fun saveHomeIds(ids:List<String>){prefs.edit().putString("homeOrder",JSONArray(ids).toString()).apply()}
    private fun homeTiles(grid:LinearLayout){
        grid.removeAllViews();homeLive?.clear()
        val byId=groups.flatMap{it.modules}.associateBy{it.name}
        val ids=homeIds()
        val columns=HomePlan.columns(contentDp,wide)
        val page=homePage?:return;val live=homeLive?:return
        val scroll=body.parent as? ScrollView
        var direction=0
        val autoScroll=object:Runnable{
            override fun run(){if(direction==0||screen!="Acasă"||!grid.isAttachedToWindow)return
                scroll?.scrollBy(0,dp(9)*direction);grid.postDelayed(this,35)
            }
        }
        fun stopScroll(){direction=0;grid.removeCallbacks(autoScroll)}
        fun scrollAt(v:View,y:Float){
            val sc=scroll?:return
            val vPos=IntArray(2);val scPos=IntArray(2);v.getLocationOnScreen(vPos);sc.getLocationOnScreen(scPos)
            val offset=vPos[1]+y-scPos[1];val margin=minOf(dp(80),sc.height/4)
            val next=when{offset<margin->-1;offset>sc.height-margin->1;else->0}
            if(next!=direction){stopScroll();direction=next;if(next!=0)grid.post(autoScroll)}
        }
        fun move(from:String,target:String){
            val order=homeIds()
            val updated=HomeOrder.move(order,from,target)
            if(order!=updated){saveHomeIds(updated);grid.post{if(screen=="Acasă"&&grid.isAttachedToWindow)homeTiles(grid)}}
        }
        fun moveDialog(from:String){
            val order=homeIds()
            val options=order.mapIndexed{i,id->(i+1).toString()+". "+id}.toTypedArray()
            TrDialog(this).setTitle("Mută "+from+" la poziția…").setItems(options){_,index->move(from,order[index])}.setNegativeButton("Renunță",null).show()
        }
        grid.setOnDragListener{v,event->
            when(event.action){
                DragEvent.ACTION_DRAG_STARTED->(event.localState as? String)?.let{it in ids}==true
                DragEvent.ACTION_DRAG_LOCATION->{scrollAt(v,event.y);true}
                DragEvent.ACTION_DRAG_EXITED,DragEvent.ACTION_DRAG_ENDED->{stopScroll();true}
                else->true
            }
        }
        fun movable(tile:LinearLayout,m:Module)=tile.apply{
            contentDescription="${m.name}. ${m.description}. Ține apăsat pentru mutare"
            setOnLongClickListener{v->
                val started=runCatching{v.startDragAndDrop(ClipData.newPlainText("Card",m.name),View.DragShadowBuilder(v),m.name,0)}.getOrDefault(false)
                if(!started)moveDialog(m.name)
                true
            }
            setOnDragListener{v,event->
                when(event.action){
                    DragEvent.ACTION_DRAG_STARTED->(event.localState as? String)?.let{it in ids}==true
                    DragEvent.ACTION_DRAG_ENTERED->{if(event.localState!=m.name)v.alpha=.60f;true}
                    DragEvent.ACTION_DRAG_LOCATION->{scrollAt(v,event.y);true}
                    DragEvent.ACTION_DRAG_EXITED->{v.alpha=1f;true}
                    DragEvent.ACTION_DROP->{v.alpha=1f;stopScroll();(event.localState as? String)?.let{move(it,m.name)};true}
                    DragEvent.ACTION_DRAG_ENDED->{v.alpha=1f;stopScroll();true}
                    else->true
                }
            }
        }
        val modules=ids.mapNotNull{byId[it]};val large=HomePlan.large(columns)
        put(grid,row().apply{gravity=Gravity.CENTER_VERTICAL
            addView(text("Modulele mele",17f,fg,true),LinearLayout.LayoutParams(0,-2,1f))
            addView(text("Aranjează",14f,accent,true).apply{tag="home:arrange";gravity=Gravity.CENTER;minHeight=dp(44);setPadding(dp(12),0,dp(8),0);isClickable=true;isFocusable=true;background=ui.ripple(Color.TRANSPARENT,12);setOnClickListener{arrange(grid)}})},2)
        modules.take(large).chunked(columns).forEach{entries->
            val row=row().apply{gravity=Gravity.TOP}
            entries.forEachIndexed{i,m->row.addView(movable(page.tile(m.name,m.description,m.icon,live),m),LinearLayout.LayoutParams(0,-1,1f).apply{if(i!=columns-1)rightMargin=dp(10)})}
            repeat(columns-entries.size){row.addView(View(this),LinearLayout.LayoutParams(0,1,1f).apply{if(it!=columns-entries.size-1)rightMargin=dp(10)})}
            put(grid,row,10)
        }
        val rest=modules.drop(large)
        val more=ui.foldCard(grid,"Celelalte module (${rest.size})","home-rest","Primele $large din listă sunt cardurile mari. Ține apăsat pe un modul și trage-l unde vrei sau folosește „Aranjează”.")
        page.rows(more,rest.map{movable(page.row(it.name,it.description,it.icon,live),it)},HomePlan.rows(contentDp))
    }
    private fun arrange(grid:LinearLayout){
        val ids=homeIds()
        TrDialog(this).setTitle("Alege cardul de mutat").setItems(ids.toTypedArray()){_,which->
            val from=ids[which]
            TrDialog(this).setTitle("Poziția nouă pentru "+from).setItems(ids.mapIndexed{i,id->(i+1).toString()+". "+id}.toTypedArray()){_,target->
                saveHomeIds(HomeOrder.move(ids,from,ids[target]));homeTiles(grid)
            }.setNegativeButton("Renunță",null).show()
        }.setNegativeButton("Renunță",null).setNeutralButton("Ordine inițială"){_,_->prefs.edit().remove("homeOrder").apply();homeTiles(grid)}.show()
    }
    private fun dashboardMetric(label:String,id:String,tap:()->Unit):LinearLayout {
        val c=col().apply{
            background=ui.ripple(ui.surface2,14)
            setPadding(dp(11),dp(8),dp(9),dp(8))
            minimumHeight=dp(66);isClickable=true;isFocusable=true;tag="status:$id"
            setOnClickListener{tap()}
        }
        put(c,text(label,12f,muted,true),1)
        val value=text("—",15f,fg,true).apply{fontFeatureSettings="tnum"};val detail=text("",12f,muted)
        put(c,value,1);put(c,detail,0)
        dashboardMetrics[id]=MetricViews(c,label,value,detail)
        return c
    }
    private val metricValues=HashMap<String,Pair<String,String>>()
    private fun metric(id:String,value:String,detail:String="",color:Int=fg){
        metricValues[id]=value to detail
        dashboardMetrics[id]?.let{v->
            if(v.value.text.toString()!=value)v.value.text=value
            if(v.value.currentTextColor!=color)v.value.setTextColor(color)
            if(v.detail.text.toString()!=detail)v.detail.text=detail
            v.container.contentDescription=listOf(v.label,value,detail).filter{it.isNotBlank()}.joinToString(", ")
            v.detail.visibility=if(detail.isBlank())View.GONE else View.VISIBLE
        }
    }
    private fun checkedTime(at:Long)=SimpleDateFormat("dd.MM HH:mm",Locale.getDefault()).format(Date(at))
    private var phoneAddress:PhoneAddress?=null
    private fun startDashboardTicker(){
        dashboardHandler.removeCallbacks(dashboardTicker)
        if(homeLive!=null&&dashboardResumed){dashboardHandler.post(dashboardTicker);homeLive?.resume()}
    }
    @Suppress("DEPRECATION")
    private fun refreshDashboard(){
        if(homeLive==null)return
        homeClock?.let{val now=System.currentTimeMillis();it.first.text=HomePlan.date(now);it.second.text=HomePlan.clock(now)}
        // Read OS-reported network and USB state only; no automatic LAN or BLE scans.
        runCatching {
            val cm=getSystemService(ConnectivityManager::class.java)
            val wm=applicationContext.getSystemService(WifiManager::class.java)
            val active=cm?.activeNetwork
            val wifiNetwork=cm?.allNetworks?.firstOrNull{n->
                cm?.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
            }
            val connected=wifiNetwork!=null || active?.let{cm?.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)}==true
            val info=if(connected)runCatching{wm?.connectionInfo}.getOrNull() else null
            val ssid=info?.ssid?.trim('"')?.takeUnless{it.isBlank()||it.equals("<unknown ssid>",true)}
            val rssi=info?.rssi?.takeIf{it in -126..-1}
            val wifiDetail=if(connected){
                listOfNotNull(rssi?.let{"$it dBm"},if(ssid==null)"pentru nume, permite Locația" else null).joinToString(" · ").ifBlank{"fără măsurare"}
            }else if(wm?.isWifiEnabled==true)"Nicio rețea asociată" else "Wi-Fi oprit"
            metric("wifi",if(connected)ssid?:"Conectat" else "Neconectat",wifiDetail,if(connected)goodStatus else fg)
            val phone=cm?.let(InterfaceIdentity::phone);phoneAddress=phone
            metric("ip",phone?.ip?:"Indisponibil",listOfNotNull(phone?.kind?.takeIf{it.isNotBlank()},phone?.vpn?.let{"VPN $it"}).joinToString(" · "))
        }.onFailure{
            metric("wifi","Indisponibil","Verifică permisiunile")
            phoneAddress=null;metric("ip","Indisponibil","Verifică rețeaua")
        }
        fun scan(id:String,data:ScanSummary?){
            if(data==null)metric(id,"Nescanat","Apasă pentru scanare")
            else metric(id,"${data.count} găsite","Ultima scanare · ${checkedTime(data.at)}\n${data.scope}")
        }
        scan("lan",lanSummary);scan("ble",bleSummary)
        metric("inventory","${records.length()} disp.","Inventar salvat")
        for(i in 0..1){
            val site=HaSession.sites[i];val result=site.status
            val id="ha${i+1}"
            when{
                result.startsWith("Se citesc")->metric(id,"Se verifică…","Citire REST",attentionStatus)
                site.checkedAt>0L->metric(id,if(site.data!=null)"${site.data!!.length()} entități" else "Citire eșuată","Ultima verificare · ${checkedTime(site.checkedAt)}",if(site.data==null)attentionStatus else fg)
                prefString("haUrl$i","").isBlank()->metric(id,"Neconfigurat","Apasă pentru configurare")
                else->metric(id,"Neverificat","Apasă pentru citire REST")
            }
        }
        // Existing lifecycle stops these sessions on leaving their module. Never show a
        // simulated or historical connection as active, especially for RF transmission.
        val tracker=AprsTrackerState
        if(tracker.active||tracker.starting){
            metric("aprs",if(tracker.rf&&tracker.net)(if(tracker.verified(true)&&tracker.verified(false))"Internet și radio" else if(tracker.verified(true))"Radio conectat" else if(tracker.verified(false))"Internet conectat" else "Tracker, mă conectez") else if(tracker.rf)(if(tracker.verified)"TNC conectat" else "Tracker radio") else if(tracker.verified)"APRS-IS verificat" else if(tracker.status=="APRS-IS RX-only")"APRS-IS RX" else "Tracker activ",
                tracker.gpsStatus+" · "+(if(tracker.heardAt>0)"Repetat de ${tracker.heardVia}" else if(tracker.publish&&tracker.verified)(if(tracker.rf)"Emisie permisă" else "Beacon permis") else if(tracker.publish)(if(tracker.rf)"Aștept TNC-ul" else "Beacon: aștept verificare") else "Fără beacon"),if(tracker.verified||tracker.status=="APRS-IS RX-only")goodStatus else attentionStatus)
        }else metric("aprs","Oprit","Tracker / TNC")
        val ss=SdrPlayback.snapshot;metric("sdr",if(ss.active)if(ss.playing)"Player activ" else "RX activ" else "Oprit",if(ss.active)"%.4f MHz • ${ss.config?.title}".format(ss.tuned/1e6) else "Recepție SDR")
        val tcpConnected=TcpSession.connected;val tcpStatus=TcpSession.status
        metric("tcp",if(tcpConnected)"Conectat" else if(tcpStatus.startsWith("Conectare"))"Conectare…" else "Neconectat",
            if(tcpConnected)tcpStatus.removePrefix("Conectat la ") else "Terminal text",if(tcpConnected)goodStatus else fg)
        val mesh=MeshHub.slots.filter{it.loaded}
        if(mesh.isNotEmpty())metric("meshcore",mesh.joinToString(" • "){it.node.self?.name.orEmpty().ifBlank{"Nod conectat"}},mesh.sumOf{it.node.unread.values.sum()}.let{if(it==0)"Conectat, niciun mesaj nou" else if(it==1)"Un mesaj necitit" else "$it mesaje necitite"},goodStatus)
        else if(meshcoreMessageAt>0)metric("meshcore","Mesaj MQTT primit","Ultimul topic meshcore/ · ${checkedTime(meshcoreMessageAt)}")
        else metric("meshcore","Neverificat","Acces prin MQTT / terminal")
        val usbCount=runCatching{getSystemService(UsbManager::class.java)?.deviceList?.size?:0}.getOrNull()
        metric("usb",usbCount?.let{"$it disp."}?:"Indisponibil","USB OTG")
        refreshCards(usbCount?:0)
    }
    /** The same facts as in the session card, shortened for the module cards. */
    private fun refreshCards(usbCount:Int){
        val live=homeLive?:return
        fun v(id:String):String=metricValues[id]?.first.orEmpty()
        fun d(id:String):String=metricValues[id]?.second.orEmpty()
        val ss=SdrPlayback.snapshot
        homePage?.now(listOfNotNull(
            if(ss.active)NowItem("SDR","%.4f MHz · ${ss.config?.title}".format(Locale.ROOT,ss.tuned/1e6)+if(ss.playing)"" else " · fără sunet"){SdrPlayback.stop(this);dashboardHandler.postDelayed({refreshDashboard()},400)} else null,
            if(AprsTrackerState.active)NowItem("APRS",v("aprs")+" · "+AprsTrackerState.gpsStatus) else null,
            if(MeshHub.slots.any{it.loaded})NowItem("MeshCore Companion",v("meshcore")+" · "+d("meshcore")) else null,
            MeshtasticHub.slots.filter{it.loaded}.takeIf{it.isNotEmpty()}?.let{l->NowItem("Meshtastic",l.joinToString(", "){it.node.peers[it.node.me]?.title.orEmpty()}+" · "+l.sumOf{it.node.unread.values.sum()}.let{if(it>0)"$it noi" else "conectat"})}))
        live.show("SDR",if(ss.active)"%.4f MHz • ${ss.config?.title}".format(Locale.ROOT,ss.tuned/1e6) else "Oprit",if(ss.active)goodStatus else muted)
        val aprs=AprsTrackerState.active;live.show("APRS",if(aprs)v("aprs")+" • "+AprsTrackerState.gpsStatus else "Oprit",if(aprs)goodStatus else muted)
        live.show("RF Analyzer",listOf(v("wifi"),d("wifi").takeIf{"dBm" in it}.orEmpty(),bleSummary?.let{"${it.count} Bluetooth"}.orEmpty()).filter{it.isNotBlank()}.joinToString(" • "))
        val ph=phoneAddress;live.show("Rețea",listOfNotNull(if(ph?.ip==null)"Fără rețea" else "IP telefon: ${ph.ip}"+(if(ph.kind=="date mobile")" (date mobile)" else ""),ph?.vpn?.let{"VPN: $it"},lanSummary?.let{"${it.count} dispozitive"}).joinToString("\n"),if(ph?.ip==null)muted else fg)
        val ha=(0..1).mapNotNull{i->if(prefString("haUrl$i","").isBlank())null else "L${i+1}: "+(HaSession.sites[i].data?.let{"${it.length()} entități"}?:if(HaSession.sites[i].checkedAt>0)"citire eșuată" else "neverificat")}
        live.show("Home Assistant",ha.joinToString(" • ").ifBlank{"Neconfigurat"},if(ha.isEmpty())muted else fg)
        live.show("Consolă TCP",v("tcp"),if(v("tcp")=="Conectat")goodStatus else muted)
        live.show("MeshCore Companion",if(meshcoreMessageAt>0)"Ultimul mesaj ${checkedTime(meshcoreMessageAt)}" else "")
        live.show("Echipamente","${records.length()} în inventar");live.show("USB Analyzer",if(usbCount==0)"Nimic conectat" else "$usbCount conectate",if(usbCount==0)muted else goodStatus)
        val hack=runCatching{getSystemService(UsbManager::class.java)?.deviceList?.values?.any{HackRfRx.matches(it)}==true}.getOrDefault(false)
        live.show("Emisie HackRF",if(hack)"HackRF conectat" else "HackRF neconectat",if(hack)goodStatus else muted)
    }
    private fun openRf(tab:Int){rfInitialTab=tab;navigate("RF Analyzer")}
    private fun openHa(slot:Int){HaSession.slot=slot;navigate("Home Assistant")}
    /** Closing asks first; firmware and card writing are named, because stopping them can leave a device unusable. */
    private fun exitApp() = AppExit.ask(this,
        writing = { firmwarePanel?.working == true || sdImagePanel?.working == true },
        transmitting = { txActive || txPanel?.transmitting == true })
    private var homeClock:Pair<TextView,TextView>?=null
    private fun home(){
        val date=text("",20f,fg,true).apply{tag="home:date"};val clock=text("",13f,muted).apply{tag="home:clock";fontFeatureSettings="tnum"};homeClock=date to clock
        put(body,row().apply{gravity=Gravity.CENTER_VERTICAL
            addView(LinearLayout(this@MainActivity).apply{orientation=LinearLayout.VERTICAL;addView(date);addView(clock)},LinearLayout.LayoutParams(0,-2,1f))
            if(!wide)addView(iconButton("Închide","power","action:exit",false,resources.displayMetrics.widthPixels>=dp(300)){exitApp()},LinearLayout.LayoutParams(-2,dp(44)).apply{leftMargin=dp(8)})},10)
        if(CrashJournal.read(this).isNotBlank())put(body,button("Există erori în jurnal • vezi jurnalul beta"){navigate("Diagnostice")},10)
        val (page,live)=openCards();put(body,page.now,0);put(body,page.weather(live),8);WhereCard(this,ui,body,::navigate){OwnPlace.ask(this,ownPlace)}
        val grid=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;tag="home:grid"};put(body,grid,4);homeTiles(grid)
        val state=ui.foldCard(body,"Starea sesiunii","home-session",open=true)
        val metrics=listOf(
            dashboardMetric("Wi-Fi","wifi"){openRf(0)},
            dashboardMetric("IP telefon","ip"){navigate("Rețea")},
            dashboardMetric("Dispozitive IP","lan"){navigate("Rețea")},
            dashboardMetric("Bluetooth LE","ble"){openRf(1)},
            dashboardMetric("Home Assistant L1","ha1"){openHa(0)},
            dashboardMetric("Home Assistant L2","ha2"){openHa(1)},
            dashboardMetric("APRS / TNC","aprs"){navigate("APRS")},
            dashboardMetric("SDR","sdr"){navigate("SDR")},
            dashboardMetric("Consolă TCP","tcp"){navigate("Consolă TCP")},
            dashboardMetric("MeshCore","meshcore"){
                TrDialog(this).setTitle("MeshCore").setItems(arrayOf("MeshCore Companion","Consolă TCP — terminal text","MQTT — topicuri MeshCore")){_,i->
                    navigate(when(i){0->"MeshCore Companion";1->"Consolă TCP";else->"MQTT"})
                }.setNegativeButton("Renunță",null).show()
            },
            dashboardMetric("USB OTG","usb"){navigate("USB Analyzer")},
            dashboardMetric("Inventar","inventory"){navigate("Echipamente")}
        )
        val columns=HomePlan.columns(contentDp/DesktopLayout.columns(contentDp),wide)
        metrics.chunked(columns).forEach{items->
            val row=row().apply{gravity=Gravity.TOP}
            items.forEachIndexed{i,v->row.addView(v,LinearLayout.LayoutParams(0,-1,1f).apply{if(i!=columns-1)rightMargin=dp(7)})}
            repeat(columns-items.size){row.addView(View(this),LinearLayout.LayoutParams(0,1,1f))}
            put(state,row,7)
        }
        refreshDashboard();startDashboardTicker()
        val favorites=card(body,"Favorite IP");ManagedDevices(this).render(favorites,true)
        val official=ui.foldCard(body,"RoLink • pagina oficială","home-rolink","Pagina oficială afișează ultimele transmisii.")
        put(official,button("Încarcă informațiile live aici"){
            official.removeAllViews()
            onlinePanel?.close();onlinePanel=OnlineRadioPanel(this,official);onlinePanel?.render(true,true)
        })
        put(body,text("v${appVersion(this)} · Date locale · Accesul la echipamente este la cerere",12f,muted),0)
    }
    private fun offerInventory(name:String,type:String,address:String,notes:String){
        OwnDialog.show(this,ownInventory,"Adaugă la dispozitivele mele",name,type,address,notes){}
    }
    private val ownInventory=object:OwnInventory{
        private fun at(address:String)=(0 until records.length()).firstOrNull{records.optJSONObject(it)?.optString("address").equals(address,true)}
        override fun name(address:String)=at(address)?.let{records.optJSONObject(it)?.optString("name")}?.takeIf{it.isNotBlank()}
        override fun save(name:String,type:String,address:String,notes:String){val i=at(address);val d=(if(i==null)JSONObject().put("location","Neatribuit").put("notes",notes) else records.getJSONObject(i)).put("name",name).put("type",type).put("address",address);if(i==null)records.put(d);saveDevices();Notice.makeText(this@MainActivity,"Salvat în dispozitivele mele",Notice.LENGTH_SHORT).show()}
        override fun remove(address:String){at(address)?.let{records.remove(it);saveDevices()}}
    }
    private fun saveDevices(){prefs.edit().putString("devices",records.toString()).apply()}
    private fun devices(){
        title("Echipamente","Inventar stocat pe telefon. Adaugă detalii, firmware și adrese.")
        put(body,button("+ Adaugă echipament"){deviceDialog(-1)},6)
        put(body,button("Scanează eticheta"){CodeScanner.open(this){CodeActions.show(this,ownInventory,it)}},12)
        if(records.length()==0) put(body,text("Inventarul este gol. Adaugă primul echipament.",15f,muted))
        for(i in 0 until records.length()){
            val d=records.optJSONObject(i)?:continue
            val c=card(body,d.optString("name"),listOf(d.optString("type"),d.optString("address"),d.optString("location"),d.optString("serial"),d.optString("firmware"),d.optString("notes")).filter{it.isNotBlank()}.joinToString(" • "))
            val r=row();r.addView(button("Editează"){deviceDialog(i)},LinearLayout.LayoutParams(0,-2,1f));r.addView(button("Șterge"){TrDialog(this).setTitle("Ștergi echipamentul?").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->records.remove(i);saveDevices();draw()}.show()},LinearLayout.LayoutParams(0,-2,1f));put(c,r,0)
        }
    }
    private fun deviceDialog(index:Int){
        val existing=if(index>=0) records.getJSONObject(index) else JSONObject()
        val form=col().apply{setPadding(dp(20),dp(6),dp(20),dp(6))}
        val name=edit("Nume",existing.optString("name"));val type=edit("Tip / model",existing.optString("type"))
        val address=edit("Adresă / frecvență / port",existing.optString("address"));val notes=edit("Firmware / notițe",existing.optString("notes"))
        val location=edit("Locație L1 / L2 / mobil",existing.optString("location"));val serial=edit("Serie",existing.optString("serial"));val firmware=edit("Versiune firmware",existing.optString("firmware"))
        listOf(name,type,address,location,serial,firmware,notes).forEach{put(form,it)}
        val dialog=TrDialog(this).setTitle(if(index<0) "Echipament nou" else "Editează").setView(form).setNegativeButton("Renunță",null).setPositiveButton("Salvează",null).create()
        dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
            if(name.text.isBlank()){name.error="Introdu numele";return@setOnClickListener}
            val d=JSONObject().put("name",name.text.toString()).put("type",type.text.toString()).put("address",address.text.toString()).put("notes",notes.text.toString()).put("location",location.text.toString()).put("serial",serial.text.toString()).put("firmware",firmware.text.toString())
            if(index<0)records.put(d) else records.put(index,d);saveDevices();dialog.dismiss();draw()
        }};dialog.show()
    }
    private fun watch(e:EditText,f:(String)->Unit){e.addTextChangedListener(object:android.text.TextWatcher{
        override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
        override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){f(s.toString())}
        override fun afterTextChanged(s:android.text.Editable?){}
    })}
    private fun keepUsb(d:android.hardware.usb.UsbDevice){val id="%04X:%04X".format(d.vendorId,d.productId);offerInventory(d.productName?:"USB $id","USB","USB $id",d.manufacturerName?:"")}
    private fun stopLocalSdr(){
        sdrGeneration++;txToken++;txActive=false;sdrDemo=false;sdrIsSweep=false;sdrHandler.removeCallbacksAndMessages(null)
        val audio=sdrLastAudio;sdrLastAudio=null;if(audio!=null)runCatching{worker.execute{runCatching{audio.close()}}}
        val hr=hackRx;hackRx=null;if(hr!=null)runCatching{worker.execute{runCatching{hr.close()}}}
    }
    private fun stopSdr(){
        stopLocalSdr();SdrPlayback.stop(this);sdrMessage("Oprit");refreshSdr()
    }
    /** Receiver values for another frequency or mode. The band stays where it is while the frequency is inside it. */
    private fun shape(c:SdrConfig,hz:Long,mode:RxMode,center:Long?=null):SdrConfig{
        val adsb=decodeAdsb&&c.rate==2_400_000&&kotlin.math.abs(hz-1_090_000_000L)<1000;val limits=SdrTuning.limits(c.source)
        val offset=(mode!=RxMode.SPECTRUM||decodeOok&&c.rate>=1_000_000)&&!adsb&&(c.source=="hack"||c.source=="rtl-native"&&hz>=25_000_000L);val low=c.source=="rtl-native"&&hz<25_000_000L&&mode==RxMode.USB&&liveMode.tone>0
        val keep=SdrTuning.inBand(hz,c.center,c.rate)&&!(adsb&&hz!=c.center)&&!SdrTuning.recentres(c.source,hz,c.center,c.mode,mode)&&!(low&&kotlin.math.abs(hz-c.center)<20_000)
        // The middle of the band has a spike of its own; a narrow data signal must not sit on it.
        val at=center?:if(keep)c.center else if(low)hz+c.rate/8 else SdrTuning.center(hz,c.rate,offset).coerceIn(limits.first,limits.last)
        return c.copy(hz=hz.coerceIn(at-(c.rate*.36).toLong(),at+(c.rate*.36).toLong()),center=at,mode=mode,dab=false,adsb=adsb,ook=decodeOok,aprs=decodeAprs&&mode==RxMode.NFM,ais=decodeAis&&mode==RxMode.NFM,dtmf=decodeDtmf,rds=decodeRds,
            live=if(liveMode.required==mode)liveMode else LiveMode.OFF,lna=hackLna,vga=hackVga,hackAuto=hackAuto,hackAmp=hackAmp,rtlSmart=rtlSmart,gain=if(sdrGain.isBlank())null else sdrGain.replace(',','.').toDoubleOrNull()?.let{(it*10).toInt()}?:c.gain,
            direct=if(sdrDirectQ&&hz<24_000_000)2 else null,volume=rxVolume,squelch=rxSquelch)
    }
    /** Brings the running receiver to [n]; it is started again only when the change cannot be made on the way. */
    private fun applySdr(n:SdrConfig){
        val s=SdrPlayback.snapshot;val c=s.config?:return
        if(n.hz !in SdrTuning.limits(n.source)){Notice.makeText(this,"${SdrTuning.mhz(n.hz)} MHz nu poate fi recepționat cu ${c.title}.",Notice.LENGTH_LONG).show();return}
        if(n.center!=c.center&&SdrPlayback.capture?.stopped==false)Notice.makeText(this,"Înregistrarea s-a încheiat la mutarea benzii.",Notice.LENGTH_LONG).show()
        if(n!=c&&!SdrPlayback.change(n)){
            if(c.source=="rtl"){Notice.makeText(this,"Cu driverul extern, oprește și pornește recepția pentru această schimbare.",Notice.LENGTH_LONG).show();return}
            SdrPlayback.start(this,n,quiet=!s.playing&&c.mode!=RxMode.SPECTRUM)
        }
        rxMode=n.mode;sdrView?.let{if(n.center!=c.center)it.follow(n.center,n.hz);it.tune(n.hz);it.mode=n.mode};showFrequency(n.hz);remember(n.hz);refreshSdr();sdrSync?.invoke()
    }
    private fun remember(hz:Long){sdrFrequency=SdrTuning.mhz(hz);prefs.edit().putString("sdrFrequency",sdrFrequency).putString("rxMode",rxMode.name).apply()}
    private var sdrBand:String?=null
    /** Mode usual in a band, offered once when the frequency enters it; a choice made inside the band is kept. */
    private fun bandMode(hz:Long):RxMode?{
        val b=SdrBands.at(hz);val before=sdrBand;sdrBand=b?.name
        return if(b==null||b.name==before||!prefs.getBoolean("sdrAuto",true)||liveMode!=LiveMode.OFF||decodeOok||decodeAdsb)null else b.mode
    }
    private fun tuneTo(hz:Long,mode:RxMode?=null){
        // The decoder of radiosondes works only in their band; elsewhere the usual mode of the place comes back.
        val left=mode==null&&hz !in 400_000_000L..406_100_000L&&liveMode==LiveMode.RS41;if(left)liveMode=LiveMode.OFF
        val m=mode?:if(left)SdrBands.at(hz)?.mode?:RxMode.NFM else bandMode(hz);if(mode!=null||left)sdrBand=SdrBands.at(hz)?.name
        val state=SdrPlayback.snapshot;val c=state.config
        if(state.active&&c!=null){applySdr(shape(c,hz,m?:c.mode));return}
        if(m!=null)rxMode=m
        sdrView?.let{it.tune(hz);it.mode=rxMode;if(!sdrDemo&&!sdrIsSweep)it.reset(hz,rates[sdrRate],"")};showFrequency(hz);remember(hz);sdrSync?.invoke();refreshSdr()
    }
    private var shiftAt=0L
    /** Moves the band while the finger is still on the graph; the listened frequency stays while it is inside. */
    private fun shiftBand(center:Long,last:Boolean):Boolean{
        if(sdrDemo||sdrIsSweep){if(last)Notice.makeText(this,"Banda se poate muta la recepție, nu în DEMO sau în timpul scanării.",Notice.LENGTH_LONG).show();return false}
        val s=SdrPlayback.snapshot;val c=s.config
        if(!s.active||c==null){if(last)tuneTo(SdrBands.snap(center.coerceIn(1_000_000L,SdrTuning.MAX_HZ),rxMode));return true}
        val now=android.os.SystemClock.elapsedRealtime();if(!last&&now-shiftAt<120)return true
        shiftAt=now;val l=SdrTuning.limits(c.source);val to=center.coerceIn(l.first,l.last)
        val hz=SdrTuning.follow(SdrPlayback.tuned,c.center,to,c.rate,SdrTuning.defaultStep(c.mode).toLong()).coerceIn(l.first,l.last);val m=bandMode(hz)?:c.mode
        val n=shape(c,hz,m,to);if(n!=c&&!SdrPlayback.change(n))SdrPlayback.start(this,n,quiet=!s.playing&&c.mode!=RxMode.SPECTRUM)
        rxMode=m;sdrView?.tune(n.hz);showFrequency(n.hz);if(last){remember(n.hz);sdrSync?.invoke()};return true
    }
    /** Frequency, mode and sample rate in one step, whether the receiver runs or not; starts it when one is connected. */
    private fun listen(hz:Long,mode:RxMode,rate:Int?=null){
        val s=SdrPlayback.snapshot;val c=s.config;if(rate!=null)sdrRate=rate
        if(s.active&&c!=null&&c.source!="rtl"){sdrBand=SdrBands.at(hz)?.name;applySdr(shape(if(rate!=null&&c.rate!=rates[rate])c.copy(rate=rates[rate],center=1) else c,hz,mode))}
        else{if(s.active)stopSdr();tuneTo(hz,mode);if(receiver()!=null)startReceiver() else sdrMessage("Pregătit. Leagă receptorul și apasă Pornește.")}
        sdrSync?.invoke()
    }
    private fun showFrequency(hz:Long){
        sdrShown=hz;val s=SdrTuning.display(hz)
        sdrDisplay?.let{if(it.text.toString()!=s){it.text=s;it.contentDescription="Frecvență ${SdrTuning.mhz(hz)} MHz. Apasă pentru introducere."}}
        sdrStepSays?.invoke()
    }
    private fun askFrequency(){
        val field=edit("MHz, de exemplu 145.500",SdrTuning.mhz(sdrShown).trimEnd('0').trimEnd('.')).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL;selectAll()}
        val box=LinearLayout(this).apply{setPadding(dp(22),dp(8),dp(22),0);addView(field,LinearLayout.LayoutParams(-1,-2))}
        TrDialog(this).setTitle("Frecvență (MHz)").setView(box).setNegativeButton("Renunță",null).setPositiveButton("Acordă"){_,_->
            val hz=SdrTuning.parse(field.text.toString())
            if(hz==null)Notice.makeText(this,"Frecvență invalidă (0,001–6000 MHz)",Notice.LENGTH_LONG).show() else tuneTo(hz)
        }.show()
    }
    private fun sdr(){
        val side=SideLayout.split(wide||resources.configuration.screenWidthDp>resources.configuration.screenHeightDp)
        // A receiver that already runs, also one started from another page, decides what the controls show.
        SdrPlayback.snapshot.takeIf{it.active}?.config?.let{c->rxMode=c.mode;liveMode=c.live;decodeAprs=c.aprs;decodeAdsb=c.adsb;decodeOok=c.ook;decodeAis=c.ais;decodeDtmf=c.dtmf;sdrFrequency=SdrTuning.mhz(SdrPlayback.tuned);rates.indexOf(c.rate).takeIf{it>=0}?.let{sdrRate=it}}
        val here=if(SdrPlayback.snapshot.active)SdrPlayback.tuned else SdrTuning.parse(sdrFrequency)?:439075000L
        sdrShown=here;sdrBand=SdrBands.at(here)?.name;lastSdrId=-1
        val steps=SdrTuning.steps
        fun chosenStep()=prefs.getInt("sdrStep:"+SdrTuning.stepKey(sdrShown,rxMode),0).takeIf{it in steps}
        fun step()=SdrTuning.step(sdrShown,rxMode){prefs.getInt("sdrStep:$it",0)}
        val view=SdrSpectrumView(this);sdrView=view;view.reset(here,rates[sdrRate],"");view.mode=rxMode;view.hint="Apasă ▶ Pornește"

        // The graph takes all the space that is not needed by the controls; the page itself no longer scrolls.
        val scroll=body.parent as ScrollView;val content=scroll.parent as LinearLayout;content.removeView(scroll);content.removeView(footer)
        scroll.addOnLayoutChangeListener{v,l,t,r,b,_,_,_,_->v.clipBounds=Rect(0,0,r-l,b-t)}
        view.fall=prefs.getFloat("sdrFall",.32f);view.onFall={prefs.edit().putFloat("sdrFall",it).apply();sdrSync?.invoke()}
        sdrStatus=text("",12f,Color.WHITE).apply{tag="sdr:status";setPadding(dp(14),dp(4),dp(14),dp(4));maxLines=if(resources.configuration.screenHeightDp<700)1 else 2;ellipsize=android.text.TextUtils.TruncateAt.END}
        var memOpen:()->Unit={};var memQuick:()->Unit={}
        // The message has its own line, so that it never covers the signals.
        val graph=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setBackgroundColor(Color.rgb(7,11,24));
            addView(sdrStatus,LinearLayout.LayoutParams(-1,-2))
            // Saved frequencies and one-tap saving, over the upper corner of the graph, so that its height stays.
            addView(android.widget.FrameLayout(this@MainActivity).apply{addView(view,android.widget.FrameLayout.LayoutParams(-1,-1))
                fun small(s:String,name:String,key:String,f:()->Unit)=ui.chip(s){f()}.apply{contentDescription=name;tooltipText=name;tag=key;alpha=.85f;minHeight=dp(40);minimumHeight=dp(40);setPadding(dp(12),0,dp(12),0)}
                addView(LinearLayout(this@MainActivity).apply{addView(small("★ Memorii","Alege o frecvență salvată","sdr:mem:open"){memOpen()},LinearLayout.LayoutParams(-2,dp(44)));addView(small("+ ★","Salvează frecvența de acum","sdr:mem:quick"){memQuick()},LinearLayout.LayoutParams(-2,dp(44)))},android.widget.FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.END))},LinearLayout.LayoutParams(-1,0,1f))}
        val panel=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        if(side){content.orientation=LinearLayout.HORIZONTAL
            graph.background=ui.shape(Color.rgb(7,11,24),16);graph.clipToOutline=true
            content.addView(graph,LinearLayout.LayoutParams(0,-1,1f).apply{rightMargin=dp(14)});content.addView(panel,LinearLayout.LayoutParams(minOf(dp(400),(resources.displayMetrics.widthPixels*.42f).toInt()),-1))
        }else{
            // From one edge of the screen to the other.
            var p:android.view.ViewParent?=content;while(p is android.view.ViewGroup&&p.id!=android.R.id.content){p.clipChildren=false;p.clipToPadding=false;p=p.parent}
            content.addView(graph,LinearLayout.LayoutParams(-1,0,1f).apply{leftMargin=-dp(14);rightMargin=-dp(14)});content.addView(panel,LinearLayout.LayoutParams(-1,-2))
        }
        val dial=row().apply{gravity=Gravity.CENTER_VERTICAL}
        /** One step for a tap, a continuous move while the button is held. */
        fun stepper(sign:String,up:Boolean,name:String,key:String)=ui.chip(sign){tuneTo(SdrTuning.move(sdrShown,step(),up))}.apply{contentDescription=name;tag=key;textSize=22f
            setOnLongClickListener{b->sdrHandler.post(object:Runnable{override fun run(){if(!b.isPressed||screen!="SDR")return;tuneTo(SdrTuning.move(sdrShown,step(),up));sdrHandler.postDelayed(this,90)}});true}}
        dial.addView(stepper("−",false,"Scade frecvența cu un pas. Ține apăsat pentru mers continuu.","sdr:down"),LinearLayout.LayoutParams(dp(58),dp(56)))
        val center=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;isClickable=true;isFocusable=true;tag="sdr:frequency"
            background=ui.ripple(Color.TRANSPARENT,14);setPadding(0,dp(2),0,dp(4));setOnClickListener{ui.action("Frecvență SDR"){askFrequency()}}}
        sdrDisplay=text("",32f,fg,true).apply{typeface=Typeface.create("sans-serif-condensed",Typeface.BOLD);fontFeatureSettings="tnum";maxLines=1;gravity=Gravity.CENTER}
        center.addView(sdrDisplay)
        // The wheel of a mouse turns the digit under the pointer; beside the digits it moves by one step.
        center.setOnGenericMotionListener{_,e->
            val v=if(e.actionMasked==android.view.MotionEvent.ACTION_SCROLL)e.getAxisValue(android.view.MotionEvent.AXIS_VSCROLL) else 0f
            if(v==0f)false else{val d=sdrDisplay!!;val x=e.x-d.left;val s=d.text.toString()
                val place=if(x<d.compoundPaddingLeft||x>d.width-d.compoundPaddingRight)null else d.layout?.let{l->val t=x-d.totalPaddingLeft;s.indices.firstOrNull{i->t>=l.getPrimaryHorizontal(i)&&t<(if(i+1<s.length)l.getPrimaryHorizontal(i+1) else l.getLineRight(0))}}?.let{SdrTuning.place(s,it)}
                tuneTo(if(place!=null)SdrTuning.turn(sdrShown,place,v>0) else SdrTuning.move(sdrShown,step(),v>0));true}}
        sdrLevel=text("MHz",12f,muted).apply{gravity=Gravity.CENTER;fontFeatureSettings="tnum";maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END};center.addView(sdrLevel)
        sdrBar=SdrLevelBar(this);center.addView(sdrBar,LinearLayout.LayoutParams(-1,dp(5)).apply{topMargin=dp(3);leftMargin=dp(10);rightMargin=dp(10)})
        dial.addView(center,LinearLayout.LayoutParams(0,-2,1f))
        dial.addView(stepper("+",true,"Crește frecvența cu un pas. Ține apăsat pentru mers continuu.","sdr:up"),LinearLayout.LayoutParams(dp(58),dp(56)))
        put(panel,dial,2)
        // A short screen has no room for one more row above the graph: there the step stands first among the buttons under the frequency.
        val tight=!side&&resources.configuration.screenHeightDp<700
        // The step of − and +, next to them: it follows the band until another one is chosen for that band.
        val stepChip=ui.chip(""){
            val key=SdrTuning.stepKey(sdrShown,rxMode);val auto=SdrTuning.autoStep(sdrShown,rxMode)
            TrDialog(this).setTitle("Pasul butoanelor − și +").setSingleChoiceItems((listOf("Automat: ${SdrTuning.stepLabel(auto)}")+steps.map{SdrTuning.stepLabel(it)}).toTypedArray(),steps.indexOf(chosenStep()?:0)+1){d,i->
                prefs.edit().apply{if(i==0)remove("sdrStep:$key") else putInt("sdrStep:$key",steps[i-1])}.apply();sdrStepSays?.invoke();d.dismiss()}.setNegativeButton("Renunță",null).show()
        }.apply{tag="sdr:step"}
        sdrStepSays={val s=if(tight)"Pas\n${SdrTuning.stepLabel(step())}" else "Pas ${SdrTuning.stepLabel(step())}"+(if(chosenStep()==null)" • automat" else " • ales")+(SdrBands.at(sdrShown)?.let{" • ${it.name}"}?:"");if(stepChip.text.toString()!=s)stepChip.text=s}
        if(!tight)put(panel,stepChip,2)

        val modeChips=linkedMapOf<RxMode,Button>();lateinit var modeButton:Button
        fun setMode(m:RxMode){
            if(liveMode.required!=null&&liveMode.required!=m){Notice.makeText(this,"Decodorul ${liveMode.name} s-a oprit: are nevoie de ${SdrBands.modeName(liveMode.required!!)}.",Notice.LENGTH_LONG).show();liveMode=LiveMode.OFF}
            rxMode=m;view.mode=m;val s=SdrPlayback.snapshot;val c=s.config
            if(s.active&&c!=null)applySdr(shape(c,SdrPlayback.tuned,m)) else{remember(sdrShown);sdrSync?.invoke()}
        }
        fun applyDecoders(){val s=SdrPlayback.snapshot;val c=s.config;if(s.active&&c!=null)applySdr(shape(c,SdrPlayback.tuned,c.mode))}
        view.onTune={hz->tuneTo(if(snapWfm)SdrBands.snap(hz,rxMode) else hz)}
        view.onShift={to,last->shiftBand(to,last)}
        view.onStep={up->tuneTo(SdrTuning.move(sdrShown,step(),up))}
        SdrPlayback.filters=SdrFilter.parse(prefString("sdrFilters",""));SdrPlayback.stereo=prefs.getBoolean("sdrStereo",true)
        /** A filter for the mode on the screen; null brings back the usual one. */
        fun useFilter(r:IntRange?,keep:Boolean=true){val m=view.mode
            SdrPlayback.filters=if(r==null||r==SdrBands.channel(m))SdrPlayback.filters-m else SdrPlayback.filters+(m to r)
            view.channel=SdrFilter.of(m,SdrPlayback.filters);sdrExtra?.invoke();if(keep)prefs.edit().putString("sdrFilters",SdrFilter.format(SdrPlayback.filters)).apply()}
        view.channel=SdrFilter.of(rxMode,SdrPlayback.filters)
        view.onEdge={upper,to,last->SdrFilter.drag(view.mode,view.channel,upper,to)?.let{useFilter(it,last)}}

        val controls=row()
        player=ui.button("▶ Pornește",ButtonKind.PRIMARY){playerAction()}.apply{tag="sdr:play";maxLines=1;setPadding(dp(4),dp(10),dp(4),dp(10))}
        modeButton=ui.chip(SdrBands.modeName(rxMode)){
            val l=RxMode.values();TrDialog(this).setTitle("Ce fel de semnal asculți?").setItems(l.map{SdrBands.modeName(it)+"\n"+SdrBands.explain(it)}.toTypedArray()){_,i->ui.action("Mod SDR"){setMode(l[i])}}.setNegativeButton("Renunță",null).show()
        }.apply{tag="sdr:mode";contentDescription="Mod de recepție"}
        soundIcon=ModuleIcon(this,"mute",fg);soundButton=LinearLayout(this).apply{gravity=Gravity.CENTER;tag="sdr:sound";isClickable=true;isFocusable=true;background=android.graphics.drawable.InsetDrawable(ui.ripple(ui.surface2,14),dp(3),dp(2),dp(3),dp(2))
            addView(soundIcon,LinearLayout.LayoutParams(dp(23),dp(23)));setOnClickListener{ui.action("Sunet SDR"){SdrPlayback.toggle();refreshSdr()}}}
        if(tight)controls.addView(stepChip.apply{setPadding(dp(2),dp(4),dp(2),dp(4));maxLines=2},LinearLayout.LayoutParams(0,-1,1.2f))
        controls.addView(player,LinearLayout.LayoutParams(0,-1,1.7f));controls.addView(modeButton,LinearLayout.LayoutParams(0,-1,1.2f));controls.addView(soundButton,LinearLayout.LayoutParams(0,-1,.7f))
        put(panel,controls,2)

        // Tabs: one tap opens a page of settings, a second one gives the whole screen back to the graph.
        val names=listOf("Benzi" to "star","Sunet" to "sound","Decodoare" to "wave","Receptor" to "usb","Mai multe" to "more")
        val tabs=names.map{ui.col()};val heads=row().apply{background=ui.shape(this@MainActivity.panel,14,ui.stroke);setPadding(dp(3),dp(3),dp(3),dp(3))};val shown=ArrayList<LinearLayout>()
        fun showTab(n:Int){
            prefs.edit().putInt("sdrPage",n).apply()
            tabs.forEachIndexed{i,t->t.visibility=if(i==n)View.VISIBLE else View.GONE}
            shown.forEachIndexed{i,h->h.isSelected=i==n;h.background=ui.ripple(if(i==n)ui.accentSoft else Color.TRANSPARENT,12);(h.getChildAt(0) as ModuleIcon).tint(if(i==n)accent else muted);(h.getChildAt(1) as TextView).setTextColor(if(i==n)accent else muted)}
            scroll.visibility=if(n<0)View.GONE else View.VISIBLE;scroll.scrollTo(0,0)
        }
        names.forEachIndexed{i,(n,icon)->val h=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.CENTER;isClickable=true;isFocusable=true;minimumHeight=dp(48);tag="sdr:tab:$n";contentDescription=n
                setOnClickListener{val open=isSelected;showTab(if(open&&!side)-1 else i)}}
            h.addView(ModuleIcon(this,icon,muted),LinearLayout.LayoutParams(dp(20),dp(20)));h.addView(text(n,10f,muted).apply{maxLines=1;gravity=Gravity.CENTER});shown+=h;heads.addView(h,LinearLayout.LayoutParams(0,-2,1f))}
        put(panel,heads,4)
        if(side)panel.addView(scroll,LinearLayout.LayoutParams(-1,0,1f)) else content.addView(scroll,LinearLayout.LayoutParams(-1,0,if(resources.configuration.screenHeightDp<700).6f else .85f)) // short screens keep a readable graph
        body.setPadding(0,dp(6),0,dp(10));(body as? ResponsiveColumn)?.maxColumns=1;tabs.forEach{put(body,it,0)}

        fun control(parent:LinearLayout,label:String,min:Int,max:Int,value:Int,show:(Int)->String,change:(Int)->Unit){
            val caption=text("$label: ${show(value)}",13f,muted);put(parent,caption,0)
            val bar=SeekBar(this).apply{this.max=max-min;progress=value-min;contentDescription=label;setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onStartTrackingTouch(b:SeekBar?){}
                override fun onStopTrackingTouch(b:SeekBar?){}
                override fun onProgressChanged(b:SeekBar?,p:Int,byUser:Boolean){val v=p+min;caption.text="$label: ${show(v)}";change(v)}
            })};put(parent,bar)
        }

        // 1. Receiver
        val source=card(tabs[3],"Receptor")
        val found=text("",14f,muted).apply{tag="sdr:found"};put(source,found,4)
        sdrDevices={
            val l=(getSystemService(USB_SERVICE) as UsbManager).deviceList.values;val n=l.mapNotNull{when{HackRfRx.matches(it)->"HackRF";RtlNativeRx.matches(it)->SdrCatalog.find(it.vendorId,it.productId,it.productName.orEmpty())?.let{_->"RTL-SDR"}?:"RTL-SDR";it.vendorId==0x1d50&&it.productId==0x6018->"PortaPack în meniul lui (alege HackRF pe ecranul lui)";else->null}}
            val t=if(n.isEmpty())"Niciun receptor USB conectat acum." else "Conectat: "+n.joinToString();if(found.text.toString()!=t){found.text=t;found.setTextColor(if(n.isEmpty())muted else goodStatus)}
        }
        val picks=linkedMapOf("auto" to "Automat","hack" to "HackRF","rtl-native" to "RTL-SDR","tcp" to "Rețea (RTL-TCP)","rtl" to "Driver extern","demo" to "DEMO").filterKeys{it!="rtl-native"||RtlNativeRx.available};val pickChips=LinkedHashMap<String,Button>()
        picks.forEach{(k,n)->pickChips[k]=ui.chip(n,prefString("sdrPick","auto")==k){prefs.edit().putString("sdrPick",k).apply();pickChips.forEach{(x,b)->ui.mark(b,x==k)};if(k=="tcp"&&sdrHost.isBlank())showTab(4);if(SdrPlayback.snapshot.active||sdrDemo)stopSdr()}.apply{tag="sdr:source:$k"}}
        ui.rows(source,pickChips.values.toList(),3,4)
        put(source,text("„Automat” folosește receptorul legat prin USB. DEMO arată semnale simulate, fără receptor.",12f,muted),4)
        val adv=ui.foldCard(tabs[3],"Reglaje fine","sdr:adv")
        val rate=Spinner(this).apply{
            adapter=TrAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("0,25 MHz (RTL-SDR)","1 MHz (RTL-SDR)","2 MHz","2,4 MHz","8 MHz (HackRF)","10 MHz (HackRF)","20 MHz (HackRF)"));setSelection(sdrRate)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,v:View?,position:Int,id:Long){if(position==sdrRate)return;sdrRate=position
                    val s=SdrPlayback.snapshot;val c=s.config;if(s.active&&c!=null&&c.rate!=rates[position]&&(if(c.source=="hack")position>=2 else position<=3))applySdr(shape(c.copy(rate=rates[position],center=1),SdrPlayback.tuned,c.mode))}
            }
        };ui.labeled(adv,"Cât spectru se vede deodată",rate,"O bandă mai lată arată mai multe semnale, dar cere mai mult de la telefon. HackRF pornește de la 2 MHz, RTL-SDR merge până la 2,4 MHz.")
        val ppm=edit("0",sdrPpm).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED};watch(ppm){sdrPpm=it};ui.labeled(adv,"Corecție PPM pentru RTL-SDR",ppm)
        val hackPpm=edit("0",prefString("hackPpm","0")).apply{inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED or InputType.TYPE_NUMBER_FLAG_DECIMAL;tag="sdr:hackppm"};watch(hackPpm){prefs.edit().putString("hackPpm",it.trim()).apply()};ui.labeled(adv,"Corecție PPM pentru HackRF (recepție și emisie)",hackPpm)
        put(adv,button("Calibrează cu un semnal cunoscut"){PpmCalibration(this){v,hack->if(hack)hackPpm.setText(String.format(java.util.Locale.US,"%.2f",v)) else ppm.setText(Math.round(v).toString())}.ask()}.apply{tag="sdr:calibrate"},4)
        put(adv,TrCheck(this).apply{text="Unde scurte prin intrarea directă (RTL-SDR V3, nu V4)";isChecked=sdrDirectQ;setOnCheckedChangeListener{_,v->sdrDirectQ=v}})
        put(adv,button("Diagnostic SDR"){navigate("Diagnostic SDR")},4)
        put(adv,button("Test audio 1 kHz (fără receptor)"){playSdrTone()},4)
        val tech=ui.foldCard(tabs[3],"Detalii tehnice","sdr:tech");sdrActionStatus=text(SdrPlayback.snapshot.status,13f,muted).apply{setTextIsSelectable(true)};put(tech,sdrActionStatus!!)

        // 2. Listening
        val hear=card(tabs[1],"Sunet")
        control(hear,"Volum",0,100,(rxVolume*100).toInt(),{"$it%"}){rxVolume=it/100f;SdrPlayback.volume=rxVolume;prefs.edit().putFloat("sdrVolume",rxVolume).apply()}
        val squelchAt=hear.childCount
        control(hear,"Squelch (oprește foșnetul)",-100,-20,rxSquelch.toInt(),{if(it==-100)"oprit" else "$it dBFS"}){rxSquelch=it.toFloat();SdrPlayback.squelch=rxSquelch;prefs.edit().putFloat("sdrSquelch",rxSquelch).apply()}
        val squelchBar=hear.getChildAt(squelchAt+1) as SeekBar
        ui.rows(hear,listOf(ui.chip("Reglează acum"){val l=SdrPlayback.snapshot.takeIf{it.active}?.level;if(l==null)Notice.makeText(this,"Pornește recepția pe o frecvență liberă, apoi apasă din nou.",Notice.LENGTH_LONG).show() else squelchBar.progress=(kotlin.math.ceil(l+5.0).toInt()+100).coerceIn(1,80)}.apply{tag="sdr:squelch:auto"},ui.chip("Squelch oprit"){squelchBar.progress=0}),2,2)
        put(hear,button("Sari la cel mai puternic semnal"){view.peakInView()?.let{(hz,_)->view.onTune?.invoke(hz)}?:Notice.makeText(this,"Pornește întâi recepția.",Notice.LENGTH_LONG).show()}.apply{tag="sdr:peak"},4)
        put(hear,text("„Reglează acum” pune pragul puțin peste zgomot. Apasă-l când nu vorbește nimeni. Pragul apare galben pe bara de semnal.",12f,muted),6)
        // Width of the filter: ready-made ones here, any other by dragging its edges on the graph.
        val width=card(tabs[1],"Filtru");val widthSays=text("",14f).apply{tag="sdr:filter"};put(width,widthSays,2)
        val widthChips=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};put(width,widthChips,0);val widthButtons=ArrayList<Pair<Button,IntRange>>();var widthFor:RxMode?=null
        val widthNote=text("",12f,muted);put(width,widthNote,4)
        put(width,TrCheck(this).apply{text="Stereo la posturile FM";tag="sdr:stereo";isChecked=SdrPlayback.stereo;setOnCheckedChangeListener{_,v->SdrPlayback.stereo=v;prefs.edit().putBoolean("sdrStereo",v).apply()}},2)
        put(width,text("La un post slab, sunetul trece treptat pe mono, ca să nu fâșâie.",12f,muted),4)
        fun showWidth(){val m=view.mode;val now=SdrFilter.of(m,SdrPlayback.filters);val fixed=SdrFilter.limits(m)==null
            if(widthFor!=m){widthFor=m;widthChips.removeAllViews();widthButtons.clear()
                SdrFilter.presets(m).forEachIndexed{i,(n,r)->widthButtons+=ui.chip(n){useFilter(r)}.apply{tag="sdr:filter:$i"} to r}
                ui.rows(widthChips,widthButtons.map{it.first},2,2)
                widthNote.text=if(fixed)"În acest mod filtrul este fix." else "Pentru altă lățime, mărește graficul cu două degete și trage de marginile galbene ale filtrului. Cu APRS, AIS sau un decodor pornit se folosește filtrul obișnuit."}
            val t=if(fixed)SdrBands.modeName(m) else "${SdrBands.modeName(m)}: ${SdrFilter.label(m,now)}";if(widthSays.text.toString()!=t)widthSays.text=t
            widthButtons.forEach{(b,r)->if(b.isSelected!=(r==now))ui.mark(b,r==now)}}
        val gains=card(tabs[1],"Sensibilitate")
        fun hackGain(){val s=SdrPlayback.snapshot;val c=s.config;if(s.active&&c!=null)SdrPlayback.change(c.copy(lna=hackLna,vga=hackVga,hackAuto=hackAuto,hackAmp=hackAmp,rtlSmart=rtlSmart,gain=if(sdrGain.isBlank())null else ((sdrGain.toDoubleOrNull()?:0.0)*10).toInt()))}
        val rtlGain=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL};val rtlSlider=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=if(sdrGain.isBlank())View.GONE else View.VISIBLE}
        val rtlFollow=TrCheck(this).apply{text="După nivelul semnalului (experimental, numai prin USB)";tag="sdr:gain:smart";isChecked=rtlSmart;visibility=if(sdrGain.isBlank())View.VISIBLE else View.GONE;setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("rtlSmart",v).apply();hackGain()}}
        put(rtlGain,TrCheck(this).apply{text="RTL-SDR: reglare automată";tag="sdr:gain:auto";isChecked=sdrGain.isBlank();setOnCheckedChangeListener{_,v->sdrGain=if(v)"" else "30";rtlSlider.visibility=if(v)View.GONE else View.VISIBLE;rtlFollow.visibility=if(v)View.VISIBLE else View.GONE;prefs.edit().putString("sdrGain",sdrGain).apply();hackGain()}},2);put(rtlGain,rtlFollow,2)
        control(rtlSlider,"RTL-SDR",0,50,sdrGain.replace(',','.').toDoubleOrNull()?.toInt()?.coerceIn(0,50)?:30,{"$it dB"}){sdrGain="$it";prefs.edit().putString("sdrGain",sdrGain).apply();hackGain()};put(rtlGain,rtlSlider,0);put(gains,rtlGain,2)
        val hackSliders=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=if(hackAuto)View.GONE else View.VISIBLE}
        control(hackSliders,"HackRF, intrare (LNA)",0,5,hackLna/8,{"${it*8} dB"}){hackManual(it*8,hackVga);hackGain()}
        control(hackSliders,"HackRF, ieșire (VGA)",0,31,hackVga/2,{"${it*2} dB"}){hackManual(hackLna,it*2);hackGain()}
        put(gains,TrCheck(this).apply{text="HackRF: reglare automată";tag="sdr:hack:auto";isChecked=hackAuto;setOnCheckedChangeListener{_,v->
            // By hand, start from what the automatic control found.
            val now=SdrPlayback.hackGain;prefs.edit().putBoolean("hackAuto",v).apply()
            if(!v&&now!=null){(hackSliders.getChildAt(1) as SeekBar).progress=now.first/8;(hackSliders.getChildAt(3) as SeekBar).progress=now.second/2}
            hackSliders.visibility=if(v)View.GONE else View.VISIBLE;hackGain()}},2);put(gains,hackSliders,0)
        put(gains,TrCheck(this).apply{text="HackRF: amplificator de intrare (+11 dB)";tag="sdr:hack:amp";isChecked=hackAmp;setOnCheckedChangeListener{_,v->
            if(!v){if(hackAmp){hackAmp=false;hackGain()}}
            else if(!hackAmp){isChecked=false;val box=this
                TrDialog(this@MainActivity).setTitle("Pornești amplificatorul de intrare?").setMessage("Ajută la semnale slabe. Un semnal puternic, peste −5 dBm, poate strica definitiv intrarea HackRF-ului. Nu îl folosi lângă o stație care emite sau cu o antenă de emisie. Se oprește singur la repornirea aplicației.").setNegativeButton("Nu",null).setPositiveButton("Pornește"){_,_->hackAmp=true;box.isChecked=true;hackGain()}.show()}}},2)
        put(gains,text("Mai mult nu înseamnă mereu mai bine. Dacă apar semnale false peste tot, micșorează.",12f,muted),2)
        val kindOf=ui.foldCard(tabs[1],"Fel de semnal","sdr:kinds")
        ui.rows(kindOf,RxMode.values().map{m->ui.chip(SdrBands.modeName(m),m==rxMode){setMode(m)}.also{modeChips[m]=it;it.tag="sdr:mode:${m.name}"}},4,2)
        val explain=text("",12f,muted);put(kindOf,explain,4)
        put(kindOf,TrCheck(this).apply{text="Alege singur modul potrivit benzii";tag="sdr:auto";isChecked=prefs.getBoolean("sdrAuto",true);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean("sdrAuto",v).apply()}},2)
        val tone=ui.foldCard(tabs[1],"Acord și ton","sdr:tone")
        put(tone,TrCheck(this).apply{text="La atingerea graficului, potrivește pe canal";isChecked=snapWfm;setOnCheckedChangeListener{_,v->snapWfm=v;prefs.edit().putBoolean("sdrSnapWfm",v).apply()}})
        val tones=listOf("Orice emisie")+TxSignals.ctcss.map{"%.1f Hz".format(Locale.US,it)}
        SdrPlayback.toneFilter=prefs.getFloat("sdrTone",0f).toDouble().let{v->TxSignals.ctcss.firstOrNull{kotlin.math.abs(it-v)<.05}}
        ui.labeled(tone,"Ascult numai emisiile cu tonul CTCSS (NFM)",PanelForm(this,ui).spinner(tones,SdrPlayback.toneFilter?.let{TxSignals.ctcss.indexOf(it)+1}?:0){i->SdrPlayback.toneFilter=TxSignals.ctcss.getOrNull(i-1);prefs.edit().putFloat("sdrTone",(SdrPlayback.toneFilter?:0.0).toFloat()).apply()}.apply{tag="sdr:tone"},
            "Oprește sunetul până când se aude tonul ales. Tonul este recunoscut după aproximativ două secunde, deci începutul emisiei nu se aude. Tonul auzit apare lângă nivel, sus.")

        // 3. Decoders
        val got=card(tabs[2],"Primite");decoderLog=text(NOTHING_YET,13f,accent).apply{setTextIsSelectable(true);tag="sdr:results"};trafficSays=text("",14f).apply{tag="sdr:traffic"};sayTraffic()
        // The texts scroll in a window of fixed height, so that the buttons under them stay in place.
        val heardBox=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;addView(decoderLog);addView(trafficSays)}
        got.addView(object:ScrollView(this){override fun onInterceptTouchEvent(e:android.view.MotionEvent):Boolean{if(e.actionMasked==android.view.MotionEvent.ACTION_DOWN&&(canScrollVertically(1)||canScrollVertically(-1)))parent.requestDisallowInterceptTouchEvent(true);return super.onInterceptTouchEvent(e)}}.apply{tag="sdr:results:box";addView(heardBox)},LinearLayout.LayoutParams(-1,dp(170)).apply{bottomMargin=dp(6)})
        ui.rows(got,listOf(ui.chip("Avioane\npe hartă"){TrafficPanel.ships=false;navigate("Nave și avioane")}.apply{tag="sdr:map:planes"},ui.chip("Nave\npe hartă"){TrafficPanel.ships=true;navigate("Nave și avioane")}.apply{tag="sdr:map:ships"},ui.chip("APRS\npe hartă"){navigate("APRS")}.apply{tag="sdr:map:aprs"}),3,2)
        ui.rows(got,listOf(ui.chip("Copiază tot"){val t=SdrPlayback.snapshot.journal.trim();if(t.isEmpty())Notice.makeText(this,"Încă nu este nimic de copiat.",Notice.LENGTH_SHORT).show() else{(getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Decodoare",t));Notice.makeText(this,"Copiat.",Notice.LENGTH_SHORT).show()}}.apply{tag="sdr:results:copy"},ui.chip("Golește lista"){SdrPlayback.clearJournal();heardSince=System.currentTimeMillis();sayTraffic();decoderLog?.text=NOTHING_YET}.apply{tag="sdr:results:clear"}),2,0)
        probeCard(tabs[2])
        val dec=card(tabs[2],"Ce vrei să primești?")
        fun preset(hz:Long,mode:RxMode,rate:Int?=null,set:()->Unit){decodeAprs=false;decodeAdsb=false;decodeOok=false;decodeAis=false;liveMode=LiveMode.OFF;set();listen(hz,mode,rate)}
        ui.rows(dec,listOf(
            ui.chip("APRS\n144,800"){preset(144_800_000L,RxMode.NFM){decodeAprs=true}}.apply{tag="sdr:preset:aprs"},
            ui.chip("Avioane\nADS-B 1090"){preset(1_090_000_000L,RxMode.SPECTRUM,3){decodeAdsb=true}}.apply{tag="sdr:preset:adsb"},
            ui.chip("Nave\nAIS 161,975"){preset(161_975_000L,RxMode.NFM){decodeAis=true}},ui.chip("Nave\nAIS 162,025"){preset(162_025_000L,RxMode.NFM){decodeAis=true}},
            ui.chip("Senzori\n433,92"){preset(433_920_000L,RxMode.SPECTRUM,3){decodeOok=true}},ui.chip("Senzori\n868,3"){preset(868_300_000L,RxMode.SPECTRUM,3){decodeOok=true}},
            ui.chip("FT8, WSPR\nși CW"){navigate("FT8, WSPR și CW")},ui.chip("Radiosonde\npe hartă"){navigate("Radiosonde")},ui.chip("Imagini\nSSTV"){navigate("Receptoare / Decodoare")},ui.chip("NAVTEX\nși WEFAX"){navigate("NAVTEX și hărți meteo")}),3,2)
        put(dec,text("O atingere alege frecvența și decodorul și pornește receptorul legat.",12f,muted),4)
        val now=ui.foldCard(tabs[2],"Decodoare pe frecvența curentă","sdr:dec","Alege ce să recunoască aplicația pe frecvența pe care ești. Se aplică imediat.")
        val livePicker=Spinner(this).apply{
            adapter=TrAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,LiveMode.values().map{it.label})
            setSelection(liveMode.ordinal)
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
                override fun onNothingSelected(parent:AdapterView<*>?){}
                override fun onItemSelected(parent:AdapterView<*>?,v:View?,position:Int,id:Long){
                    val chosen=LiveMode.values()[position];if(chosen==liveMode)return
                    liveMode=chosen;chosen.required?.let{setMode(it)}?:applyDecoders()
                }
            }
        };put(now,livePicker)
        val checks=ArrayList<Pair<CheckBox,()->Boolean>>()
        fun decoder(label:String,get:()->Boolean,set:(Boolean)->Unit){val b=TrCheck(this).apply{text=label;isChecked=get();setOnClickListener{set((it as CheckBox).isChecked);applyDecoders()}};checks+=b to get;put(now,b,2)}
        decoder("RDS: numele postului (WFM, experimental)",{decodeRds}){decodeRds=it;prefs.edit().putBoolean("sdrRds",it).apply()}
        decoder("AIS 9600: nave (NFM, experimental)",{decodeAis}){decodeAis=it}
        decoder("Taste DTMF (NFM, WFM, AM) și ton CTCSS (NFM)",{decodeDtmf}){decodeDtmf=it}
        decoder("APRS AFSK 1200 (NFM)",{decodeAprs}){decodeAprs=it}
        decoder("ADS-B: numai pe 1090 MHz, cu 2,4 MHz bandă",{decodeAdsb}){decodeAdsb=it}
        decoder("Senzori meteo și telecomenzi (433 și 868 MHz)",{decodeOok}){decodeOok=it}
        put(now,text("FT8, FT4 și WSPR au nevoie de ora exactă a telefonului. WSPR arată stațiile o dată la 2 minute. DMR și C4FM: numai date despre convorbire, fără voce.",12f,muted))

        // 4. Memories
        val go=card(tabs[0],"Unde mergi?")
        val bandChips=SdrBands.quick.map{b->b to ui.chip(b.name){liveMode=LiveMode.OFF;decodeOok=false;decodeAdsb=false;tuneTo(b.start,b.mode)}.apply{tag="sdr:goto:${b.name}";contentDescription="${b.name}, ${SdrTuning.mhz(b.low)}–${SdrTuning.mhz(b.high)} MHz"}}
        ui.rows(go,bandChips.map{it.second},3,2);put(go,button("Scriu eu frecvența"){askFrequency()}.apply{tag="sdr:write"},4)
        // FM broadcast stations found by the receiver itself.
        put(tabs[0],ui.button("Spectru panoramic: TV, DAB, benzi întregi",ButtonKind.NORMAL){navigate("Spectru panoramic")}.apply{tag="sdr:pano"},8)
        FmSearch.load(this);val fm=card(tabs[0],"Posturi FM");val fmSays=text("",13f,muted).apply{tag="sdr:fm:says"}
        val fmFind=ui.chip("Caută posturi"){if(FmSearch.status!=null)FmSearch.stop() else FmSearch.refusal()?.let{Notice.makeText(this,it,Notice.LENGTH_LONG).show()}?:FmSearch.scan(this);refreshSdr()}.apply{tag="sdr:fm:find"}
        val fmNames=ui.chip("Citește numele"){FmSearch.refusal()?.let{Notice.makeText(this,it,Notice.LENGTH_LONG).show()}?:FmSearch.names(this);refreshSdr()}.apply{tag="sdr:fm:names"}
        ui.rows(fm,listOf(fmFind,fmNames),2,2);put(fm,fmSays,2);val fmList=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;tag="sdr:fm:list"};put(fm,fmList,0);var fmShown:List<FmStation>?=null
        fun showFm(){val run=FmSearch.status;val l=FmSearch.stations
            val t=run?:FmSearch.result.ifEmpty{if(l.isEmpty())"Trece prin toată banda 87,5–108 MHz în aproximativ zece secunde, fără sunet." else "Posturi păstrate: ${l.size}. Atinge unul ca să îl asculți."};if(fmSays.text.toString()!=t)fmSays.text=t
            val w=if(run!=null)"Oprește căutarea" else "Caută posturi";if(fmFind.text.toString()!=w)fmFind.text=w
            fmNames.visibility=if(l.isEmpty()||run!=null)View.GONE else View.VISIBLE
            if(fmShown!=l){fmShown=l;fmList.removeAllViews();ui.rows(fmList,l.map{s->ui.chip("%.1f".format(Locale.US,s.hz/1e6)+"\n"+s.name.ifEmpty{"${s.db.toInt()} dB"}){FmSearch.stop();liveMode=LiveMode.OFF;decodeOok=false;decodeAdsb=false;tuneTo(s.hz,RxMode.WFM)}.apply{tag="sdr:fm:${s.hz}"}},3,2)}}
        sdrExtra={showWidth();showFm()};sdrExtra?.invoke()
        val mem=card(tabs[0],"Memorii")
        fun recall(m:SdrMemory)=tuneTo(m.hz,m.mode)
        val memList=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        var memories=SdrMemory.parse(prefString("sdrMemories",""))
        fun showMemories(){
            memList.removeAllViews();view.marks=memories.map{it.hz to it.name}
            if(memories.isEmpty())put(memList,text("Nicio memorie. Acordă o frecvență și salveaz-o aici.",13f,muted),4)
            memories.forEach{m->
                val line=row().apply{isBaselineAligned=false}
                line.addView(ui.chip("${m.name}\n${SdrTuning.display(m.hz)} ${m.mode.name}"){recall(m)},LinearLayout.LayoutParams(0,-2,1f))
                line.addView(ui.chip("✕"){
                    TrDialog(this).setTitle("Ștergi memoria ${m.name}?").setNegativeButton("Renunță",null).setPositiveButton("Șterge"){_,_->
                        memories=memories-m;prefs.edit().putString("sdrMemories",SdrMemory.format(memories)).apply();showMemories()}.show()
                }.apply{contentDescription="Șterge memoria ${m.name}"},LinearLayout.LayoutParams(dp(54),-1))
                put(memList,line,2)
            }
        }
        put(mem,button("Salvează frecvența curentă"){
            val hz=sdrShown;val chosen=rxMode;val field=edit("Nume, de exemplu repetor local","")
            val box=LinearLayout(this).apply{setPadding(dp(22),dp(8),dp(22),0);addView(field,LinearLayout.LayoutParams(-1,-2))}
            TrDialog(this).setTitle("${SdrTuning.mhz(hz)} MHz · ${chosen.name}").setView(box).setNegativeButton("Renunță",null).setPositiveButton("Salvează"){_,_->
                memories=SdrMemory.add(memories,SdrMemory(field.text.toString().trim().ifBlank{SdrTuning.display(hz)},hz,chosen))
                prefs.edit().putString("sdrMemories",SdrMemory.format(memories)).apply();showMemories()
            }.show()
        }.apply{tag="sdr:mem:save"},4)
        memOpen={val now=if(SdrPlayback.snapshot.active)SdrPlayback.tuned else sdrShown
            if(memories.isEmpty())Notice.makeText(this,"Nicio memorie încă. „+ ★” salvează frecvența de acum.",Notice.LENGTH_LONG).show()
            else TrDialog(this).setTitle("Memorii").setSingleChoiceItems(memories.map{"${it.name}\n${SdrTuning.display(it.hz)} ${SdrBands.modeName(it.mode)}"}.toTypedArray(),memories.indexOfFirst{it.hz==now}){d,i->d.dismiss();ui.action("Memorii SDR"){recall(memories[i])}}.setNegativeButton("Renunță",null).show()}
        memQuick={val hz=sdrShown;val chosen=rxMode;val old=memories.firstOrNull{it.hz==hz&&it.mode==chosen}
            if(old!=null)Notice.makeText(this,"Este deja salvată: ${old.name}",Notice.LENGTH_SHORT).show()
            else{val n=SdrMemory.quickName(hz);memories=SdrMemory.add(memories,SdrMemory(n,hz,chosen));prefs.edit().putString("sdrMemories",SdrMemory.format(memories)).apply();showMemories();Notice.makeText(this,"Salvată: $n",Notice.LENGTH_SHORT).show()}}
        put(mem,memList,0);showMemories();view.onMark={i->memories.getOrNull(i)?.let(::recall)}
        put(mem,text("Memoriile aflate în banda recepționată apar cu verde pe spectru. Atinge numele ca să treci pe frecvența și modul lor.",12f,muted),0)

        // 5. Display
        val look=ui.foldCard(tabs[4],"Spectru și cascadă","sdr:look",open=true)
        val fallAt=look.childCount;control(look,"Înălțimea cascadei",0,70,(view.fall*100).toInt(),{if(it<6)"ascunsă" else "$it%"}){view.fall=it/100f;prefs.edit().putFloat("sdrFall",view.fall).apply()};val fallBar=(look.getChildAt(fallAt+1) as SeekBar).apply{tag="sdr:fall"}
        lateinit var hold:Button;lateinit var average:Button
        hold=ui.chip("Ține maximele"){view.peakHold=!view.peakHold;ui.mark(hold,view.peakHold)}
        average=ui.chip("Netezește",prefs.getBoolean("sdrAverage",false)){view.average=!view.average;prefs.edit().putBoolean("sdrAverage",view.average).apply();ui.mark(average,view.average)};view.average=prefs.getBoolean("sdrAverage",false)
        ui.rows(look,listOf(ui.chip("Zoom −"){view.zoom(.5f)},ui.chip("Zoom +"){view.zoom(2f)},ui.chip("Toată banda"){view.resetZoom()},hold,average,
            ui.chip("La cel mai tare"){view.peakInView()?.let{(hz,_)->view.onTune?.invoke(hz)}}),3,2)
        val range=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;visibility=View.GONE};var rangeLow=-85;var rangeHigh=-20
        put(look,TrCheck(this).apply{text="Culori și scară automate";tag="sdr:scale:auto";isChecked=true;setOnCheckedChangeListener{_,v->view.autoScale=v;range.visibility=if(v)View.GONE else View.VISIBLE;if(!v)view.scale.set(rangeLow.toFloat(),rangeHigh.toFloat())}},2)
        control(range,"Nivelul de jos",-120,-40,rangeLow,{"$it dBFS"}){rangeLow=it;view.scale.set(rangeLow.toFloat(),rangeHigh.toFloat());view.invalidate()}
        control(range,"Nivelul de sus",-60,0,rangeHigh,{"$it dBFS"}){rangeHigh=it;view.scale.set(rangeLow.toFloat(),rangeHigh.toFloat());view.invalidate()};put(look,range,2)
        fun shift(by:Long){val to=(SdrPlayback.snapshot.takeIf{it.active}?.config?.center?:sdrShown)+by;if(shiftBand(to,true))view.place(to)}
        fun width()=(SdrPlayback.snapshot.config?.takeIf{SdrPlayback.snapshot.active}?.rate?:rates[sdrRate])*7L/10
        put(look,text("Mută spectrul",13f,muted),2)
        ui.rows(look,listOf(ui.chip("◀ 10 MHz"){shift(-10_000_000L)}.apply{tag="sdr:band:-10"},ui.chip("◀ Bandă"){shift(-width())}.apply{contentDescription="Mută spectrul spre frecvențe mai mici"},ui.chip("Bandă ▶"){shift(width())}.apply{contentDescription="Mută spectrul spre frecvențe mai mari";tag="sdr:band:+"},ui.chip("10 MHz ▶"){shift(10_000_000L)}.apply{tag="sdr:band:+10"}),4,2)
        put(look,text("Atinge un semnal ca să îl asculți. Trage graficul stânga sau dreapta ca să mergi mai departe în bandă. Depărtează două degete ca să mărești. "+(if(wide)"Rotița mouse-ului mărește, săgețile schimbă frecvența. " else "")+"Atinge frecvența ca să o scrii.",12f,muted),2)

        // 6. The rest
        val rec=ui.foldCard(tabs[4],"Înregistrare pentru decodoare","sdr:rec","PCM WAV 48 kHz mono (maxim 60 s) sau I/Q unsigned 8 bit (maxim 32 MiB). Nu trimite automat datele altor aplicații.")
        val recState=text("",13f,muted).apply{tag="sdr:rec:state"};val recGo=button(if(RxRecorder.active)"Oprește înregistrarea lungă" else "Înregistrează fără limită de timp"){}
        fun recShow(){recGo.text=if(RxRecorder.active)"Oprește înregistrarea lungă" else "Înregistrează fără limită de timp";recState.text=if(RxRecorder.active)"Se înregistrează în „Înregistrări și spațiu”." else RxRecorder.last}
        recGo.setOnClickListener{ui.action("Înregistrare"){if(RxRecorder.active)RxRecorder.stop() else if(!SdrPlayback.snapshot.active||SdrPlayback.snapshot.config?.mode==RxMode.SPECTRUM)sdrMessage("Pornește recepția audio întâi") else RxRecorder.start(this,"SDR ${SdrTuning.mhz(SdrPlayback.tuned)} ${SdrPlayback.mode.name}")};recGo.postDelayed({recShow()},400)};recShow();put(rec,recGo.apply{tag="sdr:rec:long"});put(rec,recState,2)
        put(rec,TrCheck(this).apply{text="Prinde și salvează singur imaginile SSTV";tag="sdr:sstv:auto";setTextColor(fg);isChecked=SstvAuto.on;minHeight=dp(48);setOnCheckedChangeListener{_,on->SstvAuto.set(this@MainActivity,on)}},2)
        put(rec,button("Deschide înregistrările"){navigate("Înregistrări și spațiu")})
        put(rec,button("Înregistrează audio WAV"){if(!SdrPlayback.record(false)){sdrMessage("Pornește recepția audio întâi")}else{Notice.makeText(this,"Înregistrare audio pornită",Notice.LENGTH_SHORT).show()}})
        put(rec,button("Înregistrează I/Q brut"){if(!SdrPlayback.record(true)){sdrMessage("Pornește receptorul întâi")}else{Notice.makeText(this,"Înregistrare I/Q pornită",Notice.LENGTH_SHORT).show()}})
        put(rec,button("Oprește înregistrarea și exportă"){val r=SdrPlayback.capture;if(r==null||r.size()==0){sdrMessage("Nicio înregistrare");return@button};r.stop();exportCapture=r;startActivityForResult(android.content.Intent(android.content.Intent.ACTION_CREATE_DOCUMENT).apply{type=if(r.iq)"application/octet-stream" else "audio/wav";addCategory(android.content.Intent.CATEGORY_OPENABLE);putExtra(android.content.Intent.EXTRA_TITLE,r.name())},7861)})
        val sweep=ui.foldCard(tabs[4],"Analizor RF • scanare HackRF","sdr:sweep","Scanare pe ferestre suprapuse, maxim relativ dBFS; nu dBm calibrat și nu recepție audio în timpul scanării.")
        val sweepStart=edit("De la MHz", "430");val sweepEnd=edit("Până la MHz", "440");put(sweep,sweepStart);put(sweep,sweepEnd)
        put(sweep,button("Scanează intervalul HackRF"){
            val a=sweepStart.text.toString().replace(',','.').toDoubleOrNull();val b=sweepEnd.text.toString().replace(',','.').toDoubleOrNull()
            if(a==null||b==null||!a.isFinite()||!b.isFinite()||a<1||b>6000||b<=a||b-a>1000){sdrMessage("Interval valid 1–6000 MHz, maxim 1000 MHz pe scanare");return@button}
            showTab(-1);stopSdr();requestHackRf{device->startSweep(device,(a*1e6).toLong(),(b*1e6).toLong())}
        })
        put(sweep,text("Trecerile se repetă până apeși Oprește. Fiecare trecere completă adaugă un rând în cascadă.",12f,muted),2)
        put(sweep,button("Oprește scanarea / recepția"){stopSdr()})
        val tcp=ui.foldCard(tabs[4],"RTL-TCP și driver extern","sdr:tcp")
        val host=edit("IP sau hostname",sdrHost);watch(host){sdrHost=it}
        val port=edit("1234",sdrPort).apply{inputType=InputType.TYPE_CLASS_NUMBER};watch(port){sdrPort=it}
        ui.labeled(tcp,"Server RTL-TCP (IP sau hostname)",host);ui.labeled(tcp,"Port",port)
        put(tcp,button("Conectează RTL-TCP"){startSdr(false)})
        val rtlVersion=runCatching{packageManager.getPackageInfo("marto.rtl_tcp_andro",0).versionName}.getOrNull()
        put(tcp,text(if(rtlVersion!=null)"SDR Driver instalat: $rtlVersion • V4 necesită o versiune actualizată" else "SDR Driver nu este detectat; instalează-l pentru RTL-SDR",12f,muted))
        put(tcp,button("Instalează SDR Driver"){try{startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://play.google.com/store/apps/details?id=marto.rtl_tcp_andro")))}catch(_:Exception){sdrStatus?.text="Nu se poate deschide magazinul"}})
        val tx=ui.foldCard(tabs[4],"HackRF • test TX pe banc (experimental)","sdr:tx","Numai sarcină artificială 50 Ω, fără antenă. 0.5 s de semnal I/Q, gain TX 0 dB, amplificator și bias oprite. Nu există validare hardware a opririi RF.")
        val txFreq=edit("MHz în banda autorizată","");put(tx,txFreq)
        val txOk=TrCheck(this).apply{text="Am conectat sarcină artificială 50 Ω și verific autorizarea frecvenței."};put(tx,txOk)
        fun txMessage(m:String){txStatus?.text=m;sdrMessage(m);AppLog.event(this,"TX",m)}
        put(tx,button("Test TX 0,5 s • confirmare"){
            val blocked=when{!txOk.isChecked->"Bifează mai întâi confirmarea sarcinii artificiale.";SdrPlayback.snapshot.active||sdrIsSweep->"Oprește mai întâi recepția sau scanarea (Stop RX).";txActive->"Un test TX rulează deja.";(getSystemService(USB_SERVICE) as UsbManager).deviceList.values.none{HackRfRx.matches(it)}->"HackRF nedetectat. Pe PortaPack alege întâi HackRF în meniul lui.";else->null}
            if(blocked!=null){txMessage(blocked);return@button}
            val hz=(txFreq.text.toString().replace(',','.').toDoubleOrNull()?.times(1e6))?.let{Math.round(it)}
            if(hz==null||!HackRfTxTest.frequencyOk(hz)){txMessage("Frecvență de test invalidă. Permis: 144,1–145,9 sau 430,1–439,9 MHz.");return@button}
            TrDialog(this).setTitle("Test TX HackRF").setMessage("Fără antenă. Test RF scurt, experimental. Nu părăsi ecranul în timpul testului.").setNegativeButton("Renunță",null).setPositiveButton("Pornește testul"){_,_->
                requestHackRf{device->
                    if(!dashboardResumed||screen!="SDR"||SdrPlayback.snapshot.active){txMessage("Test anulat");return@requestHackRf}
                    val token=++txToken;txActive=true;txMessage("Test TX pornit: ${SdrTuning.mhz(hz)} MHz, FM cu ton 1 kHz, gain 0 dB")
                    worker.execute{
                        val at=System.nanoTime()
                        val result=runCatching{HackRfTxTest.transmit(getSystemService(USB_SERVICE) as UsbManager,device,hz,FreqCorrection.parse(prefString("hackPpm","0"))?:0.0,{txToken==token&&txActive}){}}
                        val ms=(System.nanoTime()-at)/1_000_000
                        val message=result.fold({"${if(it>=HackRfTxTest.MAX_SAMPLES)"Test TX terminat" else "Test TX oprit înainte de final"}: $it eșantioane acceptate prin USB în $ms ms; comandă IDLE trimisă. Nivelul RF nu este măsurat."},{"TX eșuat după $ms ms: ${it.message}"})
                        AppLog.event(this,"TX",message)
                        runOnUiThread{if(txToken==token){txStatus?.text=message;sdrMessage(message)}}
                        if(txToken==token)txActive=false
                    }
                }
            }.show()
        }.apply{tag="sdr:tx:start"})
        put(tx,button("Oprește test TX"){txToken++;txActive=false;txMessage("Oprire TX solicitată")})
        txStatus=text("Test neefectuat",14f,accent).apply{tag="sdr:tx:status"};put(tx,txStatus!!)
        put(tx,text("Semnalul este intenționat foarte slab: verifică-l pe un receptor aflat lângă HackRF, în NFM, unde se aude un ton scurt de 1 kHz. PortaPack afișează frecvența oscilatorului, cu 10 kHz sub cea emisă.",12f,muted),0)
        val ext=ui.foldCard(tabs[4],"Decodoare externe / stație de recepție","sdr:ext","APRS, ADS-B, OOK, DTMF, RDS și AIS experimental sunt locale. FT8/FT4, ACARS, DMR și C4FM (metadate) pot rula live. Alte moduri au decodoare din captură sau necesită un backend separat.")
        listOf("SSTV • Robot36 (WAV)" to "https://f-droid.org/packages/xdsopl.robot36/","AIS • AIS-catcher" to "https://github.com/jvde-github/AIS-catcher","ACARS • acarsdec" to "https://github.com/TLeconte/acarsdec","DMR/P25/NXDN • DSD-FME" to "https://github.com/lwvmobile/dsd-fme","FT8/WSPR • WSJT-X" to "https://wsjt.sourceforge.io/","SSTV / NAVTEX / PSK • fldigi" to "https://sourceforge.net/projects/fldigi/").forEach{(n,u)->put(ext,button(n){startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(u)))})}
        put(tabs[4],button("Deschide Receptoare / Decodoare • SSTV"){navigate("Receptoare / Decodoare")})
        put(tabs[4],text("Nivelurile sunt relative (dBFS), nu dBm calibrați. WFM este mono. Fără voce digitală DMR, C4FM sau DAB. La HackRF, linia fixă din mijlocul benzii este ascunsă pe grafic.",12f,muted))

        sdrSync={
            sdrStepSays?.invoke()
            bandChips.forEach{(b,v)->ui.mark(v,SdrBands.at(sdrShown)?.name==b.name)};if(fallBar.progress!=(view.fall*100).toInt())fallBar.progress=(view.fall*100).toInt()
            modeChips.forEach{(k,b)->ui.mark(b,k==rxMode)};modeButton.text=SdrBands.modeName(rxMode);explain.text=SdrBands.explain(rxMode);checks.forEach{(b,get)->b.isChecked=get()}
            if(livePicker.selectedItemPosition!=liveMode.ordinal)livePicker.setSelection(liveMode.ordinal);if(rate.selectedItemPosition!=sdrRate)rate.setSelection(sdrRate)
        }
        showTab(prefs.getInt("sdrPage",0).coerceIn(if(side)0 else -1,tabs.lastIndex))
        view.tune(here);showFrequency(here);sdrSync?.invoke();sdrStatus?.text=if(SdrPlayback.snapshot.config!=null&&!SdrPlayback.snapshot.active&&SdrPlayback.snapshot.status!="Oprit")SdrPlayback.snapshot.status else ""
        refreshSdr();startSdrPoll()
    }
    /** Wireless weather sensors: opens the receiver on their frequency. */
    private fun sensorPreset(hz:Long){navigate("SDR");decodeAprs=false;decodeAdsb=false;decodeAis=false;decodeOok=true;liveMode=LiveMode.OFF;listen(hz,RxMode.SPECTRUM,3)}
    /** Live decoder of another page: the receiver is tuned while that page stays open; without a receiver the SDR page explains what is missing. */
    private fun livePreset(hz:Long,live:LiveMode){
        if(!SdrPlayback.snapshot.active&&receiver()==null)navigate("SDR")
        decodeAprs=false;decodeAdsb=false;decodeAis=false;decodeOok=false;decodeDtmf=false;liveMode=live
        listen(hz,live.required?:rxMode,if(live==LiveMode.RS41)3 else null)
    }
    private fun listenOn(hz:Long,mode:RxMode){
        if(hz !in 1_000_000L..6_000_000_000L){Notice.makeText(this,"Frecvență în afara receptorului. Pentru 10 GHz folosește un LNB.",Notice.LENGTH_LONG).show();return}
        navigate("SDR");liveMode=LiveMode.OFF;decodeOok=false;decodeAdsb=false;listen(hz,mode)
    }
    /** Measures the signal on the tuned frequency and says what it could be. */
    private fun probeCard(tab:LinearLayout){
        val c=card(tab,"Ce semnal este?");val says=text("Măsoară circa trei secunde semnalul pe care ești acordat: lățime, modulație, ritm. Nu decodează conținutul.",14f).apply{tag="sdr:probe:says";setTextIsSelectable(true)};val found=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
        lateinit var go:Button;var mine:SignalProbe?=null
        fun finish(){mine?.close();if(SdrPlayback.probe===mine)SdrPlayback.probe=null;mine=null;go.text="Analizează semnalul"}
        fun use(r:SignalReport,g:SignalGuess){
            if(g.live!=null){livePreset(r.center,g.live);return}
            if(g.extra=="dab"){navigate("Spectru panoramic");return}
            decodeAprs=g.extra=="aprs";decodeAis=g.extra=="ais";decodeOok=g.extra=="ook";decodeAdsb=g.extra=="adsb";liveMode=LiveMode.OFF
            // Single sideband starts at the edge of the signal, not in its middle.
            val hz=when(g.mode){RxMode.USB->if(r.kind==SignalKind.CARRIER)r.center-700 else r.center-r.width/2-300;RxMode.LSB->r.center+r.width/2+300;else->r.center}
            listen(hz,g.mode!!,if(g.extra=="ook"||g.extra=="adsb")3 else null)
        }
        fun show(r:SignalReport){
            says.text=SignalCatalog.lines(r).joinToString("\n");found.removeAllViews();val l=SignalCatalog.guesses(r)
            l.forEachIndexed{i,g->put(found,text("${g.name} • ${SignalCatalog.sure(g.sure)}",15f).apply{typeface=android.graphics.Typeface.DEFAULT_BOLD;tag="sdr:probe:guess:$i"},0);put(found,text(g.why,13f,muted),2)
                if(g.live!=null||g.mode!=null||g.extra=="dab")put(found,ui.button(if(g.extra=="dab")"Deschide scannerul DAB" else if(g.live!=null||g.extra.isNotEmpty())"Pornește decodorul" else "Ascultă în ${SdrBands.modeName(g.mode!!)}",ButtonKind.NORMAL){use(r,g)}.apply{tag="sdr:probe:use:$i"},6)}
            if(l.isEmpty()&&r.kind!=SignalKind.NONE)put(found,text("Nu seamănă cu nimic din listă. Măsurătorile de mai sus rămân valabile.",13f,muted),4)
            AppLog.note("SDR","analiză semnal ${PanoScan.mhz(r.center,4)} MHz: ${r.kind.name}, ${r.width} Hz, ${r.symbols} simb/s, ${r.snr.toInt()} dB"+(l.firstOrNull()?.let{" • ${it.name} (${SignalCatalog.sure(it.sure)})"}?:""))
        }
        fun look(until:Long){
            val p=mine?:return;if(!go.isAttachedToWindow){finish();return}
            val r=p.report
            if(r!=null){finish();show(r);return}
            val bad=p.error?:if(!SdrPlayback.snapshot.active)"Receptorul s-a oprit." else if(System.currentTimeMillis()>until)"Măsurarea nu s-a terminat. Telefonul nu ține pasul cu banda aleasă sau ai schimbat frecvența." else null
            if(bad!=null){finish();says.text=bad;return}
            says.text="Măsor… ${p.progress}%";go.postDelayed({look(until)},150)
        }
        go=ui.button("Analizează semnalul",ButtonKind.PRIMARY){
            if(mine!=null){finish();says.text="Analiză oprită."}
            else{val s=SdrPlayback.snapshot;val f=s.config
                if(!s.active||f==null)says.text="Pornește întâi recepția și acordează receptorul pe semnal."
                else if(SdrPlayback.searching)says.text="Oprește întâi căutarea sau scanarea."
                else{found.removeAllViews();val p=SignalProbe(f.rate,f.center,SdrPlayback.tuned);mine=p;SdrPlayback.probe=p;go.text="■ Oprește analiza";look(System.currentTimeMillis()+15_000)}}
        }.apply{tag="sdr:probe"}
        put(c,says,4);put(c,go,4);put(c,found,0)
    }
    /** The receiver page with a live decoder already chosen. */
    private fun decodeOn(hz:Long,live:LiveMode){prefs.edit().putInt("sdrPage",2).apply();navigate("SDR");livePreset(hz,live)}
    /** Receives APRS with the connected receiver while its page stays open. Returns what is missing, or null. */
    private fun aprsReceiver(on:Boolean):String?{
        if(!on){stopSdr();return null}
        if(receiver()==null)return "Niciun receptor conectat. Leagă un HackRF, un PortaPack în modul HackRF sau un RTL-SDR prin USB."
        if(SdrDiag.running)return "Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l."
        decodeAprs=true;decodeAdsb=false;decodeAis=false;decodeOok=false;decodeDtmf=false;liveMode=LiveMode.OFF;sdrSilent=!SdrPlayback.snapshot.active
        listen(SdrAprs.HZ,RxMode.NFM);return null
    }
    /** Ships or aircraft with the connected receiver while their page stays open. Returns what is missing, or null. */
    private fun trafficReceiver(on:Boolean,ships:Boolean):String?{
        if(!on){stopSdr();return null}
        if(receiver()==null)return "Niciun receptor conectat. Leagă un HackRF, un PortaPack în modul HackRF sau un RTL-SDR prin USB."
        if(SdrDiag.running)return "Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l."
        decodeAprs=false;decodeAdsb=!ships;decodeAis=ships;decodeOok=false;decodeDtmf=false;liveMode=LiveMode.OFF;sdrSilent=!SdrPlayback.snapshot.active
        if(ships)listen(161_975_000L,RxMode.NFM) else listen(1_090_000_000L,RxMode.SPECTRUM,3);return null
    }
    /** The last ships and aircraft in words, above the technical journal. */
    private var heardSince=0L
    private fun sayTraffic(){val v=trafficSays?:return;val s=Traffic.book.recent(5,System.currentTimeMillis()).filter{it.last>heardSince}.joinToString("\n"){(if(it.ship)"Navă" else "Avion")+" • ${it.title} • "+Traffic.line(it)};if(v.text.toString()!=s)v.text=s;v.visibility=if(s.isEmpty())View.GONE else View.VISIBLE}
    /** Starts the receiver without sound and with a band wide enough for the panoramic scan. */
    private fun panoReceiver():String?{
        if(receiver()==null)return "Niciun receptor conectat. Leagă un HackRF sau un RTL-SDR prin USB."
        if(SdrDiag.running)return "Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l."
        decodeAprs=false;decodeAdsb=false;decodeAis=false;decodeOok=false;decodeDtmf=false;liveMode=LiveMode.OFF;sdrSilent=true
        listen(sdrShown,RxMode.SPECTRUM,if(rates[sdrRate]<PanoSearch.RATE)3 else null);return null
    }
    /** The receiver for a satellite pass; the page stays open. Returns what is missing, or null. */
    private fun passReceiver(on:Boolean,hz:Long,mode:RxMode):String?{
        if(!on){stopSdr();return null}
        if(receiver()==null)return "Niciun receptor conectat. Leagă un HackRF sau un RTL-SDR prin USB."
        if(SdrDiag.running)return "Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l."
        decodeAprs=false;decodeAdsb=false;decodeAis=false;decodeOok=false;decodeDtmf=false;liveMode=LiveMode.OFF;sdrSilent=false
        listen(hz,mode);return null
    }
    /** The next start only decodes: the noise of an empty packet channel is not played. */
    private var sdrSilent=false
    private val NOTHING_YET="Încă nimic. Rezultatele apar aici imediat ce sunt recunoscute."
    private fun prepareTx(d:TxDraft){TxPanel.draft=d;navigate("Emisie HackRF")}
    private fun usbNotice(s:String){sdrMessage(s);if(screen!="SDR"&&txPanel==null&&rfPanel==null)Notice.makeText(this,s,Notice.LENGTH_LONG).show();txPanel?.notice(s);rfPanel?.notice(s)}
    private fun requestHackRf(next:(android.hardware.usb.UsbDevice)->Unit)=requestSdrUsb(false,next)
    private fun requestSdrUsb(rtl:Boolean,next:(android.hardware.usb.UsbDevice)->Unit){
        if(SdrDiag.running){usbNotice("Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l.");return}
        val manager=getSystemService(USB_SERVICE) as UsbManager
        val devices=manager.deviceList.values.filter{if(rtl)RtlNativeRx.matches(it)else HackRfRx.matches(it)}
        val label=if(rtl)"RTL-SDR" else "HackRF"
        if(devices.size!=1){usbNotice(if(devices.isEmpty()&&!rtl&&manager.deviceList.values.any{it.vendorId==0x1d50&&it.productId==0x6018})"Dispozitiv 1D50:6018 detectat. Dacă este PortaPack, alege HackRF în meniul lui, apoi încearcă din nou." else if(devices.isEmpty())"Leagă $label prin USB, cu adaptor OTG" else "Conectează un singur $label");return}
        val d=devices.first();val origin=screen
        if(manager.hasPermission(d)){next(d);return}
        val action=packageName+".SDR_USB"
        sdrUsbReceiver?.let{runCatching{unregisterReceiver(it)}}
        val receiver=object:android.content.BroadcastReceiver(){override fun onReceive(c:android.content.Context?,i:android.content.Intent?){
            if(i?.action!=action || sdrUsbPending!=d)return
            sdrUsbPending=null;val f=sweepPending;sweepPending=null
            if(manager.hasPermission(d)&&screen==origin)f?.invoke(d)else{usbNotice("Acces USB $label refuzat");txStatus?.text="Acces USB $label refuzat"}
        }}
        sdrUsbReceiver=receiver
        if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(receiver,android.content.IntentFilter(action),android.content.Context.RECEIVER_NOT_EXPORTED)else registerReceiver(receiver,android.content.IntentFilter(action))
        sweepPending=next;sdrUsbPending=d;usbNotice("Aștept permisiunea USB $label…")
        try{UsbAccess.request(this, manager, d, 7135, action)}catch(e:Exception){sdrUsbPending=null;sweepPending=null;usbNotice("USB: ${e.message}")}
    }
    private fun launchSdrUsb(){
        stopLocalSdr()
        if(rates[sdrRate]<2000000)sdrRate=3
        requestHackRf{d->startSdr(false,true,d)}
    }
    private fun launchRtlNative(){
        if(!RtlNativeRx.available){sdrMessage("Driver integrat indisponibil; selectează SDR Driver.");return}
        if(sdrRate>3)sdrRate=3
        stopLocalSdr()
        requestSdrUsb(true){d->startSdr(false,true,d)}
    }
    private fun launchRtlDriver(allowHack:Boolean){
        stopSdr()
        val manager=getSystemService(USB_SERVICE) as UsbManager
        val candidates=manager.deviceList.values.filter{RtlNativeRx.matches(it)||(allowHack&&HackRfRx.matches(it))}
        if(candidates.isEmpty()){sdrMessage("Niciun RTL-SDR${if(allowHack)" / HackRF" else ""} detectat");return}
        if(candidates.size>1){sdrMessage("Deconectează celelalte receptoare USB înainte de a porni driverul");return}
        val hack=HackRfRx.matches(candidates.first())
        if(!hack&&sdrRate>3){sdrMessage("RTL-SDR: selectează 1.024 / 2.048 / 2.4 MS/s");return}
        if(hack&&sdrRate>3){sdrMessage("Pentru HackRF la 8–20 MS/s folosește driverul nativ dedicat");return}
        sdrMessage("Pornesc SDR Driver oficial…")
        val args="iqsrc://-a 127.0.0.1 -p $usbPort -s ${rates[sdrRate]}"
        val intent=android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse(args)).setPackage("marto.rtl_tcp_andro")
        try{usbPending=true;startActivityForResult(intent,usbRequest)}catch(e:Exception){usbPending=false;sdrMessage("Driver indisponibil. Instalează SDR Driver actualizat (V3/V4) din Google Play.")}
    }
    private fun playSdrTone(){
        stopSdr();val current=sdrGeneration;sdrMessage("Test audio: ton sinusoidal 1 kHz · fără RF · volum setat în modul")
        worker.execute{var audio:SdrAudio?=null;try{
            audio=SdrAudio();sdrLastAudio=audio
            repeat(80){block->if(current!=sdrGeneration)return@execute;val pcm=ShortArray(960){i->(kotlin.math.sin(2*Math.PI*1000*(block*960+i)/48000.0)*10000*rxVolume).toInt().toShort()};audio.write(pcm);Thread.sleep(20)}
            audio.finish();val result=audio.diagnostics();runOnUiThread{if(current==sdrGeneration)sdrMessage("Test terminat • $result")}
        }catch(e:Exception){runOnUiThread{if(current==sdrGeneration)sdrMessage("Test audio: ${e.message}")}}finally{audio?.close();if(sdrLastAudio===audio)sdrLastAudio=null}}
    }
    private fun startSweep(device:android.hardware.usb.UsbDevice,low:Long,high:Long){
        stopSdr();val current=sdrGeneration;sdrIsSweep=true
        val rate=8000000;val plan=RfSweep.plan(low,high,rate);val lna=if(hackAuto)32 else hackLna;val vga=if(hackAuto)30 else hackVga
        sdrView?.reset((low+high)/2,(high-low).toInt(),"HackRF SWEEP · dBFS relativ");refreshSdr()
        worker.execute{var rx:HackRfRx?=null;try{
            val manager=getSystemService(USB_SERVICE) as UsbManager;val bytes=ByteArray(32768);val fft=SdrFft();var passes=0
            val hr=synchronized(usbLock){hackRx?.close();HackRfRx.open(manager,device,plan[0],rate,lna,vga,user="scanarea SDR").also{hackRx=it;rx=it}};val input=java.io.DataInputStream(hr)
            // Passes repeat until the owner stops them. Only a complete pass becomes a line of the waterfall.
            while(current==sdrGeneration){
                val data=RfSweep(low,high,rate)
                plan.forEachIndexed{index,hz->
                    if(current!=sdrGeneration)return@execute
                    // Samples of the previous window are still on the way after the receiver moved.
                    hr.retune(hz);repeat(8){input.readFully(bytes)};input.readFully(bytes)
                    val maxima=FloatArray(1024){-160f};for(offset in bytes.indices step 2048){val s=fft.spectrum(bytes,offset);for(i in s.indices)maxima[i]=maxOf(maxima[i],s[i])}
                    data.add(hz,maxima);val done=index==plan.lastIndex
                    if(done||passes==0){val frame=data.frame();if(done)passes++;val n=passes
                        runOnUiThread{if(current==sdrGeneration){sdrView?.frame(frame,row=done);sdrMessage(if(n==0)"Scanez ${index+1} din ${plan.size} • ${SdrTuning.mhz(hz)} MHz" else "Scanare HackRF • $n treceri • nivel relativ, fără sunet")}}}
                }
            }
        }catch(e:Exception){runOnUiThread{if(current==sdrGeneration){sdrIsSweep=false;sdrMessage("Scanare oprită: ${e.message}");refreshSdr()}}}
        finally{rx?.let{it.close();if(hackRx===it)hackRx=null}}}
    }
    @Deprecated("Driver uses activity result contract")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:android.content.Intent?){
        super.onActivityResult(requestCode,resultCode,data)
        if(requestCode==7861){val r=exportCapture;exportCapture=null;val dest=data?.data;if(resultCode==RESULT_OK&&r!=null&&dest!=null){worker.execute{try{contentResolver.openOutputStream(dest)?.use{r.write(it)}?:error("Fișier indisponibil");runOnUiThread{Notice.makeText(this,"Înregistrare salvată",Notice.LENGTH_LONG).show()}}catch(e:Exception){runOnUiThread{Notice.makeText(this,"Export: ${e.message}",Notice.LENGTH_LONG).show()}}}};return}
        if(requestCode==SdrDiagPanel.REPORT||requestCode==SdrDiagPanel.EEPROM){if(resultCode==RESULT_OK)data?.data?.let{SdrDiagPanel.fileResult(this,it)};return}
        if(requestCode==CodeScanner.PICTURE){CodeScanner.fileResult(this,resultCode==RESULT_OK,data?.data);return}
        if(requestCode==HardwareReport.OUT){if(resultCode==RESULT_OK)data?.data?.let{HardwareReport.save(this,it)};return}
        if(requestCode==LibraryPanel.SAVE){if(resultCode==RESULT_OK)data?.data?.let{LibraryPanel.fileResult(this,it)};return}
        if (requestCode == ResourcePanel.OUT) {
            resourcePanel.complete(if (resultCode == RESULT_OK) data?.data else null)
            return
        }
        if(requestCode==LOG_OUT){val dest=data?.data;if(resultCode==RESULT_OK&&dest!=null){worker.execute{
            val r=runCatching{val content=diagnosticsText();contentResolver.openOutputStream(dest,"wt")?.use{it.write(content.toByteArray())}?:error("Fișier indisponibil")}
            runOnUiThread{Notice.makeText(this,r.fold({"Jurnal salvat"},{"Jurnal nesalvat: ${it.message}"}),Notice.LENGTH_LONG).show()}}};return}
        if(requestCode==HamToolsPanel.ADIF_IN||requestCode==HamToolsPanel.ADIF_OUT){ui.action("Fișier ADIF"){hamPanel?.fileResult(requestCode,resultCode,data)};return}
        if(requestCode==TxPanel.IMAGE||requestCode==TxPanel.WAV){ui.action("Fișier emisie"){txPanel?.fileResult(requestCode,resultCode,data)};return}
        if(requestCode==SignalSurvey.PDF||requestCode==SignalSurvey.CSV){ui.action("Raport semnal"){rfPanel?.fileResult(resultCode,data)};return}
        if(requestCode==RadioMapPanel.IN||requestCode==RadioMapPanel.OUT){ui.action("Fișier hartă radio"){mapPanel?.fileResult(requestCode,resultCode,data)};panes.values.toList().forEach{it.fileResult(requestCode,resultCode,data)};return}
        if(requestCode==LabPanel.CSV){ui.action("Diagrama antenei"){labPanel?.fileResult(resultCode,data)};return}
        if(requestCode==SatPanel.IMPORT){ui.action("Elemente orbitale"){satPanel?.fileResult(resultCode,data)};return}
        if(requestCode==SondeExport.GPX){if(resultCode==RESULT_OK)data?.data?.let{SondeExport.save(this,it)};return}
        if(requestCode==AprsExport.GPX||requestCode==AprsExport.CSV||requestCode==AprsExport.REACH){if(resultCode==RESULT_OK)data?.data?.let{AprsExport.save(this,requestCode,it)};return}
        if(requestCode==EmPanel.NET_OUT){ui.action("Export EmComm"){emPanel?.fileResult(resultCode,data)};return}
        if(requestCode==BackupPanel.OUT||requestCode==BackupPanel.IN){ui.action("Copie de siguranță"){backupPanel?.fileResult(requestCode,resultCode,data)};return}
        if(requestCode==IdentityDatabasePanel.IMPORT){identityDbPanel?.fileResult(resultCode,data);return}
        if(requestCode==AudioDecoderPanel.WAV||requestCode==AudioDecoderPanel.PNG){audioDecoder?.fileResult(requestCode,resultCode,data);return}
        if(requestCode in RadioManagerPanel.requests){ui.action("Fișier Radio Manager"){radioManagerPanel?.fileResult(requestCode,resultCode,data)};return}
        if(requestCode==NetworkPanel.IMPORT_REQUEST){ui.action("Import inventar rețea"){networkPanel?.fileResult(resultCode,data)};return}
        if(requestCode==SdImagePanel.REQUEST){ui.action("Selectare imagine SD"){sdImagePanel?.fileResult(resultCode,data)};return}
        if(requestCode==FirmwareIdentPanel.PICK){ui.action("Identificare firmware"){firmwareIdent?.fileResult(resultCode,data)};return}
        if(requestCode==FirmwarePanel.FILE_REQUEST){ui.action("Selectare firmware"){firmwarePanel?.fileResult(resultCode,data)};return}
        if(requestCode!=usbRequest)return
        val pending=usbPending;usbPending=false
        if(!pending)return
        if(resultCode==RESULT_OK) startSdr(false,true)
        else sdrMessage(data?.getStringExtra("detailed_exception_message") ?: "Driverul extern nu a pornit. La Receptor alege „Automat”: HackRF și RTL-SDR merg fără altă aplicație.")
    }
    private fun startSdr(demo:Boolean,local:Boolean=false,native:android.hardware.usb.UsbDevice?=null){
        if(txActive){sdrMessage("Oprește testul TX mai întâi");return}
        if(native!=null&&SdrDiag.running){sdrMessage("Diagnosticul SDR folosește receptorul. Așteaptă finalul sau oprește-l.");return}
        val isHack=native!=null&&HackRfRx.matches(native)
        val isRtl=native!=null&&RtlNativeRx.matches(native)
        val mhz=sdrFrequency.replace(',','.').toDoubleOrNull()
        if(mhz==null||!mhz.isFinite()||mhz<0.001||mhz>(if(isHack)6000.0 else if(isRtl)2200.0 else 4294.967)){sdrMessage("Frecvență invalidă");return}
        val hz=(mhz*1e6).toLong();val sampleRate=rates[sdrRate];val port=if(local)usbPort else sdrPort.toIntOrNull();val host=if(local)"127.0.0.1" else sdrHost.trim()
        if(!demo&&!isHack&&sdrRate>3){sdrMessage("Rată disponibilă doar cu HackRF");return}
        if(!demo&&(host.isBlank()||port==null||port !in 1..65535)){sdrMessage("Introdu un IP și port valid");return}
        val gain=if(sdrGain.isBlank())null else sdrGain.replace(',','.').toDoubleOrNull()
        val ppm=sdrPpm.toIntOrNull()
        if(!demo&&!isHack&&((sdrGain.isNotBlank()&&(gain==null||!gain.isFinite()||gain !in -10.0..60.0))||ppm==null||ppm !in -200..200)){sdrMessage("Gain sau PPM invalid");return}
        val hackPpm=FreqCorrection.parse(prefString("hackPpm","0"))
        if(!demo&&isHack&&hackPpm==null){sdrMessage("Corecția HackRF trebuie să fie între -100 și 100 PPM");return}
        val dtmf=decodeDtmf;val ook=decodeOok;val aprs=decodeAprs&&rxMode==RxMode.NFM;val adsb=decodeAdsb&&sampleRate==2400000&&kotlin.math.abs(mhz-1090.0)<0.001;val mode=rxMode;if(!demo&&liveMode.required!=null&&liveMode.required!=mode){Notice.makeText(this,"Decodorul „${liveMode.label}” s-a oprit: cere modul ${liveMode.required}.",Notice.LENGTH_LONG).show();liveMode=LiveMode.OFF};val direct=if(sdrDirectQ&&hz<24000000L)2 else null
        stopLocalSdr();if(demo)SdrPlayback.stop(this);decoderLog?.text=NOTHING_YET;val current=sdrGeneration
        val center=if(isRtl&&!isHack&&hz<25000000L&&mode==RxMode.USB&&liveMode.tone>0)hz+sampleRate/8 else SdrTuning.center(hz,sampleRate,(mode!=RxMode.SPECTRUM||ook&&sampleRate>=1000000)&&!adsb&&(isHack||isRtl&&hz>=25000000L)).let{if(isHack)it.coerceIn(1000000L,6000000000L) else it}
        prefs.edit().putString("sdrHost",sdrHost).putString("sdrPort",sdrPort).putString("sdrFrequency",sdrFrequency).putInt("sdrRate",sdrRate).putString("rxMode",mode.name).putString("sdrGain",sdrGain).putString("sdrPpm",sdrPpm).apply()
        sdrView?.reset(center,sampleRate,if(demo)"DEMO · SEMNAL SIMULAT" else if(isHack)"HackRF USB" else if(isRtl)"RTL-SDR USB" else if(local)"SDR Driver" else "RTL-TCP")
        sdrView?.tune(hz)
        if(demo){
            sdrDemo=true;sdrMessage("DEMO: date simulate, nu recepție radio");refreshSdr()
            val fft=SdrFft();val random=java.util.Random(43)
            val iq=ByteArray(2048);var phase=0.0
            val task=object:Runnable{override fun run(){
                if(!sdrDemo||sdrGeneration!=current)return
                for(i in 0 until 1024){
                    val p=2*Math.PI*i/1024;val a=0.47+0.07*kotlin.math.sin(phase)
                    val x=a*kotlin.math.cos(p*112)+0.16*kotlin.math.cos(-p*183)+random.nextGaussian()*0.10
                    val y=a*kotlin.math.sin(p*112)+0.16*kotlin.math.sin(-p*183)+random.nextGaussian()*0.10
                    iq[i*2]=(127.5+x*127.5).toInt().coerceIn(0,255).toByte();iq[i*2+1]=(127.5+y*127.5).toInt().coerceIn(0,255).toByte()
                }
                phase+=0.1;sdrView?.frame(fft.spectrum(iq));sdrHandler.postDelayed(this,100)
            }};sdrHandler.post(task);return
        }
        val source=if(isHack)"hack" else if(isRtl)"rtl-native" else if(local)"rtl" else "tcp"
        lastSdrSource=source;prefs.edit().putString("sdrSource",source).apply()
        val config=SdrConfig(source,native?.deviceName,host,port!!,hz,center,sampleRate,mode,gain?.let{(it*10).toInt()},ppm?:0,direct,
            hackLna,hackVga,aprs,adsb,ook,dtmf,decodeRds,rxVolume,rxSquelch,decodeAis&&mode==RxMode.NFM,liveMode,hackPpm?:0.0,hackAuto,hackAmp,rtlSmart)
        try{
            SdrPlayback.start(this,config,quiet=sdrSilent);sdrSilent=false
            sdrMessage("Pornesc receptorul…")
            if(android.os.Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED&&!prefs.getBoolean("sdrNotifyAsked",false)){
                prefs.edit().putBoolean("sdrNotifyAsked",true).apply()
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),7704)
            }
        }catch(e:Exception){sdrMessage("Serviciu SDR: ${e.message}")}
        startSdrPoll()
    }
    private fun roadmap(){
        title("Plan dezvoltare","v${appVersion(this)} • vezi ce este disponibil, experimental și încă lipsă.")
        listOf(
          "În test" to "Meteo HA/MQTT/BLE/CSV; APRS cu profiluri; două sesiuni BLE MeshCore; SSTV Robot36/72, Scottie, Martin/PD și WEFAX manual din PCM; două panouri CAT/audio RX; import baze OUI/BLE; interfețe și corelare HA.",
          "Emisie, sateliți, EmComm" to "HackRF TX, treceri SGP4 cu alerte, transpondere liniare cu acord legat, QO-100, HF, mesaje și client VARA sunt noi și netestate pe echipamente. Rămân: SDP4, ARDOP și Winlink.",
          "Hardware" to "RTL V3/V4, HackRF USB, audio, player în fundal, CAT, GATT, USB serial, microSD și firmware: test fizic obligatoriu înainte de declararea compatibilității.",
          "Scanări noi" to "Bluetooth Classic, drone Remote ID, citire NFC, ocuparea benzii de 2,4 GHz cu HackRF și indiciul de bruiaj GPS sunt noi și netestate pe echipamente. Cititorul de coduri QR și de bare este nou.",
          "Decodoare rămase" to "TETRA/NXDN, P25 faza 2 și identități/D-STAR/M17/dPMR, DMR voce și date (CC, slot, ID, grup și nume decodate), DAB/DRM, sateliți, NAVTEX/rtl_433 nativ. ACARS și FT8/FT4 au decodare live experimentală; CW, RTTY și BPSK31 din captură. WEFAX manual, fără APT automat.",
          "MeshCore / APRS" to "Companion BLE/USB/TCP cu mesaje, canale, hartă, telemetrie și locația telefonului; bridge, Telegram, camere cu parolă și administrarea la distanță a repetoarelor rămân. Trackerul APRS prin radio în fundal este nou, de testat cu TNC real. Istoricul de stații, trasee și mesaje se păstrează între sesiuni; iGate bidirecțional rămâne. Configurarea pas cu pas și trecerile ISS sunt în ecranul APRS.",
          "Radio / Firmware" to "Programarea universală, flash pe alte modele, recovery și instalarea firmware automat nu sunt implementate. Verifică fiecare revizie. Control TX/PTT al stațiilor la distanță nu este activat.",
          "Rețea / IoT" to "API routere proprietare, baze oficiale complete cu actualizare automată, monitorizare automată / SSH, player video și control IoT extins rămân. Importul HA nu este scanare live.",
          "SDR Online / Instrumente" to "Client IQ pentru alte protocoale, VFO virtuale, calibrare și control instrumente: rămân în backlog."
        ).forEach{card(body,it.first,it.second)}
    }
}
