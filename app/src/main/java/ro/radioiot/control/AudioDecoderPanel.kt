package ro.radioiot.control
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.*
import android.os.Handler
import android.os.Looper
import android.widget.*
import java.util.concurrent.Executors
import kotlin.math.*

/** Record or import a sound, then decode it without another step. [tune] opens the SDR receiver on a frequency. */
class AudioDecoderPanel(private val a:Activity,private val root:LinearLayout,private val footer:LinearLayout,private val tune:(Long,RxMode)->Unit){
    companion object{const val WAV=7952;const val PNG=7953;const val MIC=7954}
    private val ui=PanelUi(a);private val main=Handler(Looper.getMainLooper());private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var active=true;@Volatile private var mic:AudioRecord?=null
    private enum class Phase{IDLE,LISTEN,DECODE}
    private var phase=Phase.IDLE;private val running get()=phase!=Phase.IDLE;private var sdrCapture=false;private var selected=ShortArray(0);private var bitmap:Bitmap?=null
    private lateinit var state:TextView;private lateinit var mode:Spinner;private var kind=0;private var source=0
    private val prefs=a.getSharedPreferences("decoder",Activity.MODE_PRIVATE);private val parts=AprsPage(a,ui)
    private lateinit var main1:Button;private lateinit var progress:ProgressBar;private lateinit var kindRow:LinearLayout;private lateinit var kindList:LinearLayout;private lateinit var where:TextView;private lateinit var places:LinearLayout;private lateinit var sourceRow:LinearLayout;private lateinit var sourceList:LinearLayout;private lateinit var tuning:LinearLayout
    private lateinit var resultCard:LinearLayout;private lateinit var resultTitle:TextView;private lateinit var resultText:TextView;private lateinit var save:Button;private lateinit var copy:Button;private lateinit var again:Button
    private lateinit var picture:ImageView;private lateinit var saved:TextView
    private lateinit var tone:EditText;private lateinit var speed:EditText;private lateinit var space:EditText;private lateinit var reverse:CheckBox;private lateinit var offset:EditText;private lateinit var ppm:EditText;private lateinit var seconds:EditText
    private lateinit var fields:LinearLayout;private lateinit var durationNote:TextView;private lateinit var netBox:LinearLayout;private lateinit var port:EditText;private lateinit var stereo:CheckBox;private lateinit var address:EditText;private lateinit var micTest:Button
    private data class Source(val key:String,val name:String,val note:String,val device:AudioDeviceInfo?=null,val input:AudioInput?=null)
    private var sources=listOf<Source>();private var chosen:String?=null;@Volatile private var remote=false
    private val am=a.getSystemService(AudioManager::class.java)
    private val watcher=object:AudioDeviceCallback(){override fun onAudioDevicesAdded(l:Array<out AudioDeviceInfo>?)=listSources();override fun onAudioDevicesRemoved(l:Array<out AudioDeviceInfo>?)=listSources()}
    private fun cancel(){remote=false;mic?.let{runCatching{it.stop()}};if(sdrCapture){RadioAudioTap.stop();sdrCapture=false};phase=Phase.IDLE}
    fun pause(){if(running&&(sdrCapture||mic!=null||remote))stop()}
    fun close(){active=false;runCatching{am?.unregisterAudioDeviceCallback(watcher)};cancel();worker.shutdownNow();main.removeCallbacksAndMessages(null)}
    fun permissionResult(code:Int){if(active&&code==MIC){if(a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)record()else state.text="Fără permisiunea de înregistrare nu pot asculta microfonul, cablul sau Bluetooth-ul."}}
    private fun edit(h:String,v:String)=EditText(a).apply{hint=h;setText(v);setSingleLine()}
    private fun <T:android.view.View> T.pick(f:(Int)->Unit):T{(this as Spinner).onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){};override fun onItemSelected(p:AdapterView<*>?,v:android.view.View?,i:Int,id:Long)=f(i)};return this}
    private fun list(l:List<String>)=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,l)
    private fun show(v:android.view.View,on:Boolean){v.visibility=if(on)android.view.View.VISIBLE else android.view.View.GONE}
    private fun enter(p:Phase,total:Int=0){
        phase=p;if(!::main1.isInitialized||!active)return
        main1.text=when(p){Phase.IDLE->"●  Ascultă și decodează";Phase.LISTEN->"■  Oprește și decodează";Phase.DECODE->"Decodez…"};main1.isEnabled=p!=Phase.DECODE;main1.alpha=if(p==Phase.DECODE).55f else 1f
        show(progress,p!=Phase.IDLE);progress.isIndeterminate=p==Phase.DECODE||total<=0;if(total>0){progress.max=total;progress.progress=0}
        if(p!=Phase.IDLE)show(resultCard,false)
    }
    /** The current choice; a tap opens the list under it. */
    private fun choice(key:String,list:LinearLayout)=parts.line().apply{
        tag=key;isClickable=true;isFocusable=true;minimumHeight=ui.dp(62);background=ui.ripple(ui.surface2,16);setPadding(ui.dp(14),ui.dp(9),ui.dp(12),ui.dp(9))
        addView(ModuleIcon(a,"wave",ui.accent),LinearLayout.LayoutParams(ui.dp(26),ui.dp(26)).apply{marginEnd=ui.dp(14)})
        addView(parts.column().apply{addView(ui.text("",16.5f,true).apply{tag="$key:name"});addView(ui.text("",13f).apply{tag="$key:note";maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})},LinearLayout.LayoutParams(0,-2,1f))
        addView(ui.text("Schimbă ▾",13.5f,true).apply{setTextColor(ui.accent);setPadding(ui.dp(8),0,0,0)})
        setOnClickListener{if(!running)show(list,list.visibility!=android.view.View.VISIBLE)}
    }
    private fun fill(row:LinearLayout,key:String,icon:String,name:String,note:String){(row.getChildAt(0) as ModuleIcon).kind=icon;row.findViewWithTag<TextView>("$key:name").text=name;row.findViewWithTag<TextView>("$key:note").text=note;row.contentDescription="$name. $note. Schimbă"}
    fun render(){
        ui.put(root,ui.text("Receptoare / Decodoare",24f,true),10)
        kind=SignalGuide.of(runCatching{prefs.getInt("kind",0)}.getOrDefault(0)).index
        resultCard=CardLayout(a).apply{tag="dec:result";background=ui.shape(ui.surface,20,ui.accent);setPadding(ui.dp(16),ui.dp(14),ui.dp(16),ui.dp(12))}
        resultTitle=ui.text("",18f,true).apply{tag="dec:result:title"};ui.put(resultCard,resultTitle,6)
        picture=ImageView(a).apply{adjustViewBounds=true;contentDescription="Imaginea decodată"};ui.put(resultCard,picture,6)
        resultText=ui.text("",14.5f).apply{tag="dec:result:text";setTextColor(ui.fg);setTextIsSelectable(true)};ui.put(resultCard,resultText,10)
        save=ui.button("Salvează imaginea",ButtonKind.PRIMARY){if(bitmap!=null)a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="image/png";putExtra(Intent.EXTRA_TITLE,(if(kind==10)"WEFAX-" else "SSTV-")+System.currentTimeMillis()+".png")},PNG)}.apply{tag="dec:save"}
        copy=ui.button("Copiază textul",ButtonKind.NORMAL){(a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Decodare",resultText.text));Notice.makeText(a,"Copiat",Notice.LENGTH_SHORT).show()}.apply{tag="dec:copy"}
        again=ui.button("Decodează din nou",ButtonKind.NORMAL){decode()}.apply{tag="dec:run"}
        for(b in listOf(save,copy,again))ui.put(resultCard,b,2)
        saved=ui.text("",13f).apply{tag="dec:saved"};ui.put(resultCard,saved,2)
        ui.put(resultCard,ui.text("Poți schimba semnalul sau reglajele și decoda din nou același sunet, fără altă înregistrare.",12f),0);ui.put(root,resultCard,14);show(resultCard,false)
        val what=ui.card(root,"Ce semnal auzi")
        kindList=parts.column().apply{tag="dec:signals"};show(kindList,false);kindRow=choice("dec:kind",kindList);ui.put(what,kindRow,8);ui.put(what,kindList,4)
        for((title,l) in SignalGuide.groups){ui.put(kindList,ui.text(title,13f,true).apply{setTextColor(ui.muted);setPadding(ui.dp(4),ui.dp(6),0,0)},6)
            for(x in l)ui.put(kindList,parts.option(x.icon,x.name,x.plain,"dec:kind:${x.index}"){choose(x.index)},6)}
        where=ui.text("",13.5f).apply{tag="dec:where"};ui.put(what,where,4);places=ui.col();ui.put(what,places,0)

        mode=Spinner(a).apply{adapter=list(listOf("SSTV • recunoaștere automată")+SstvRx.modes.map{it.label})}
        offset=edit("","0");ppm=edit("","0");tone=edit("","700");speed=edit("","20");space=edit("","2295");reverse=TrCheck(a).apply{setTextColor(ui.fg)}
        val from=ui.card(root,"De unde vine sunetul")
        sourceList=parts.column().apply{tag="dec:sources"};show(sourceList,false);sourceRow=choice("dec:source",sourceList);ui.put(from,sourceRow,8);ui.put(from,sourceList,4)
        netBox=ui.col();ui.put(from,netBox,0);port=edit("","${UdpAudio.PORT}");stereo=TrCheck(a).apply{text="Sunet stereo";setTextColor(ui.fg)};address=edit("https://exemplu/flux.mp3","")
        micTest=ui.button("Compară microfoanele telefonului"){testMics()}.apply{tag="dec:mics"};ui.put(from,micTest,2)
        ui.put(from,ui.button("Importă audio",ButtonKind.NORMAL){if(!running)a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},WAV)}.apply{tag="dec:import"},2)
        ui.put(from,ui.text("Ai deja o înregistrare? Merg WAV, MP3, M4A, OGG, FLAC și altele. Se folosesc primele 320 de secunde.",12f),0)
        // The button and what happens now stay in view under the page.
        footer.removeAllViews()
        main1=ui.button("",ButtonKind.PRIMARY){when(phase){Phase.IDLE->record();Phase.LISTEN->stop();Phase.DECODE->{}}}.apply{tag="dec:record";minHeight=ui.dp(60);minimumHeight=ui.dp(60);textSize=16f*AppTheme.scale/100f};
        progress=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply{tag="dec:progress";progressTintList=android.content.res.ColorStateList.valueOf(ui.accent);indeterminateTintList=progressTintList};ui.put(footer,progress,0)
        state=ui.text("La final, decodarea pornește singură.",14f).apply{tag="dec:state";setTextIsSelectable(true);setPadding(ui.dp(4),0,ui.dp(4),0)};ui.put(footer,LimitedScroll(a,30).apply{addView(state)},4);ui.put(footer,main1,0);footer.visibility=android.view.View.VISIBLE

        val go=ui.card(root,"Cât ascult")
        seconds=edit("","150").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER;tag="dec:seconds"}
        ui.labeled(go,"Durata înregistrării, în secunde (cel mult 320)",seconds,"Cât timp ascultă aplicația înainte să se oprească singură. Se propune automat după semnalul ales. Poți opri mai devreme; partea înregistrată rămâne bună.")
        ui.rows(go,listOf("30 s" to 30,"1 min" to 60,"2½ min" to 150,"5 min" to 300).map{(n,v)->ui.chip(n){seconds.setText("$v")}.apply{tag="dec:time:$v"}},4,2)
        durationNote=ui.text("",12f).apply{tag="dec:time:note"};ui.put(go,durationNote,8)
        fields=ui.foldCard(root,"Reglaje","decoder-fields","Aplicația merge cu valorile propuse. Schimbă-le numai dacă rezultatul este greșit.");tuning=fields.parent as LinearLayout;fields=ui.col().also{ui.put(fields,it,0)}
        val about=ui.foldCard(root,"Despre decodoare","decoder-info")
        ui.put(about,ui.text("SSTV ISS: 145,800 MHz FM, la evenimente anunțate.\n\nFT8/FT4: USB, 200–3000 Hz; corecția startului indică începutul primului interval UTC.\n\nDMR: cere sunet de discriminator la 48 kHz. Se arată Color Code și tipul de burst validate Golay, plus candidați de sincronizare; TG/ID numai după verificarea codurilor de control. Slotul apare la repetoare și în modul direct TS1/TS2. Fără voce.\n\nC4FM (System Fusion): același sunet de discriminator. Se arată indicativele, DG-ID și felul transmisiei, numai cu CRC corect. Polaritatea se găsește singură. Fără voce.\n\nP25 faza 1: același sunet; se arată numai codul rețelei (NAC) și tipul cadrului.\n\nWEFAX: USB, linii pe minut, IOC și aliniere manuală, fără APT automat.\n\nACARS: audio AM, MSK 2400 bps, control strict; doar recepții autorizate.\n\nWAV sau FLAC sunt cele mai potrivite pentru import; compresia MP3 strică semnalele digitale fine.\n\nTETRA și C4FM nu sunt implementate."))
        mode.pick{suggest()}
        enter(Phase.IDLE);choose(kind);listSources();am?.registerAudioDeviceCallback(watcher,main)
    }
    private fun choose(k:Int){
        kind=k;prefs.edit().putInt("kind",k).apply();val s=SignalGuide.of(k);fill(kindRow,"dec:kind",s.icon,s.name,s.plain);show(kindList,false)
        for(x in SignalGuide.all)kindList.findViewWithTag<LinearLayout>("dec:kind:${x.index}")?.let{parts.mark(it,x.index==k)}
        where.text=s.where+if(s.places.isEmpty())"" else "\nAcordează receptorul SDR din aplicație:"
        places.removeAllViews();if(s.places.isNotEmpty())ui.rows(places,s.places.map{p->ui.chip(p.name){tune(p.hz,p.mode)}.apply{tag="dec:tune:${p.hz}"}},2,2)
        showFields(k);show(tuning,s.settings);suggest()
    }
    private fun showFields(k:Int){
        fields.removeAllViews()
        fun f(n:String,v:android.view.View,h:String)=ui.labeled(fields,n,v,h)
        when(k){5->{tone.setText("");speed.setText("")};6->{tone.setText("2125");speed.setText("45.45");space.setText("2295")};9->tone.setText("1000");10->{speed.setText("120");space.setText("576")}}
        if(k==0)f("Modul imaginii",mode,"Lasă automat: imaginea își anunță singură modul la început. Alege manual numai dacă ai pierdut începutul.")
        if(k==5)f("Tonul Morse (Hz)",tone,"Lasă gol: aplicația găsește singură tonul între 300 și 1300 Hz. Scrie o valoare numai dacă se aud mai multe stații și vrei una anume.")
        if(k==9)f("Tonul PSK31 (Hz)",tone,"Poziția semnalului în spectrul audio, citită din waterfall-ul receptorului.")
        if(k==6)f("Ton Mark (Hz)",tone,"Primul dintre cele două tonuri RTTY. Radioamatorii folosesc de obicei 2125 Hz.")
        if(k==6)f("Ton Space (Hz)",space,"Al doilea ton. La radioamatori este cu 170 Hz mai sus: 2295 Hz.")
        if(k==5)f("Viteza (cuvinte pe minut)",speed,"Lasă gol: viteza se măsoară singură, între 5 și 50. Scrie o valoare numai la semnale foarte slabe.")
        if(k==6)f("Viteza (baud)",speed,"La radioamatori 45,45; la stațiile meteo 50.")
        if(k==10)f("Viteza (linii pe minut)",speed,"De obicei 120. Alte valori: 60, 90, 240.")
        if(k==10)f("Formatul hărții (IOC)",space,"De obicei 576; unele stații folosesc 288.")
        if(k==0||k==3||k==4||k==10)f("Corecția începutului (milisecunde)",offset,if(k==3||k==4)"Unde începe primul interval de emisie în înregistrare. Lasă 0 dacă ai pornit la începutul intervalului." else "Mută imaginea stânga–dreapta dacă marginea ei apare la mijloc. Lasă 0 la prima încercare.")
        if(k==0||k==10)f("Corecția înclinării (ppm)",ppm,"Îndreaptă imaginea dacă liniile verticale ies înclinate. Lasă 0 la prima încercare; încearcă pași de 50.")
        if(k==6||k==7||k==10){reverse.text=when(k){7->"Inversează polaritatea";10->"Inversează alb/negru";else->"Inversează Mark / Space"};ui.put(fields,reverse)}
    }
    private fun suggest(){val k=kind;val m=SstvRx.modes.getOrNull(mode.selectedItemPosition-1);val s=CaptureTime.seconds(k,m);seconds.setText("$s");durationNote.text=("Propus: ${CaptureTime.words(s)}. "+CaptureTime.note(k,m)).trim()}
    private fun listSources(){
        if(!active||!::sourceRow.isInitialized)return
        val l=AudioInputs.describe(am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()).filter{it.second.useful};val best=AudioInputs.recommended(l.map{it.second})
        val order=l.indices.sortedByDescending{it==best}
        sources=order.map{i->val(d,n)=l[i];Source("in:${d.id}",n.name+if(i==best)" • recomandat" else "",n.note,d,n)}+
            Source("sdr","Receptorul SDR din aplicație","Pornește întâi recepția în ecranul SDR, apoi revino aici. Fără pierderi și fără zgomot din cameră.")+
            Source("udp","Program de pe PC, prin rețea (UDP)","GQRX: butonul UDP din fereastra audio. SDR++: modulul Network Sink, UDP. Trimite către IP-ul telefonului, 48 kHz.")+
            Source("url","Flux audio de pe internet","Adresa directă a unui flux sau fișier audio, nu pagina web a unui WebSDR.")
        // A receiver that already plays is the source the user means, unless another one was chosen.
        source=sources.indexOfFirst{it.key==chosen}.also{if(it<0)chosen=null}.let{if(it>=0)it else if(SdrPlayback.snapshot.active)sources.indexOfFirst{x->x.key=="sdr"} else 0}
        sourceList.removeAllViews()
        sources.forEachIndexed{i,x->ui.put(sourceList,parts.option(icon(x),x.name,x.note,"dec:source:$i"){source=i;chosen=x.key;show(sourceList,false);showSource(x)},6)}
        ui.put(sourceList,ui.text("Lista se actualizează singură când conectezi sau scoți ceva. O stație apare aici prin Bluetooth numai dacă trimite sunet, ca o cască; legătura de date (KISS, programare) nu conține sunet.",12f),8)
        showSource(sources[source])
        micTest.visibility=if(l.count{it.first.type==AudioDeviceInfo.TYPE_BUILTIN_MIC}>1)android.view.View.VISIBLE else android.view.View.GONE
    }
    private fun icon(s:Source)=when{s.key=="sdr"->"wave";s.key=="udp"->"network";s.key=="url"->"globe";s.device?.type==AudioDeviceInfo.TYPE_BUILTIN_MIC->"mic";s.input?.bluetooth==true->"headset";else->"plug"}
    private fun showSource(s:Source){fill(sourceRow,"dec:source",icon(s),s.name,s.note);sources.indices.forEach{i->sourceList.findViewWithTag<LinearLayout>("dec:source:$i")?.let{parts.mark(it,i==source)}};netBox.removeAllViews()
        if(s.key=="udp"){ui.labeled(netBox,"Portul pe care ascult",port,"Același număr ca în programul de pe PC. Implicit 7355. Se acceptă numai sunet din rețeaua locală.");ui.put(netBox,stereo,4)}
        if(s.key=="url")ui.labeled(netBox,"Adresa fluxului",address)}
    private fun granted()=a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    private fun length()=seconds.text.toString().toIntOrNull()?.coerceIn(1,320)?:150
    private fun record(){
        if(running)return;show(kindList,false);show(sourceList,false)
        val s=sources.getOrNull(source)?:return;val n=length();if(seconds.text.toString()!="$n")seconds.setText("$n")
        when(s.key){"sdr"->startSdr(n);"udp"->startRemote(n,"Aștept sunet pe portul ${port.text}…"){going,tell->UdpAudio.capture(port.text.toString().toIntOrNull()?:0,n,stereo.isChecked,going){k,who->tell(if(who.isBlank())"Aștept sunet pe portul ${port.text}…" else "Primesc de la $who • $k / $n s")}}
            "url"->{val u=address.text.toString().trim();if(!u.startsWith("http://")&&!u.startsWith("https://")){state.text="Scrie o adresă care începe cu https:// sau http://";return}
                startRemote(n,"Deschid fluxul…"){going,tell->val x=MediaExtractor();try{x.setDataSource(u);AudioImport.decode(x,n){k->tell("Flux audio • $k / $n s");going()}}finally{x.release()}}}
            else->if(granted())startMic(s,n) else a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC)}
    }
    private fun captured(s:ShortArray,extra:String=""){selected=s;state.text=if(s.isEmpty())"Nu am primit niciun sunet." else "Înregistrare de %.0f s".format(s.size/48000.0)+extra+".";if(s.isNotEmpty())decode() else enter(Phase.IDLE)}
    private fun startSdr(n:Int){
        if(!SdrPlayback.snapshot.active){state.text="Receptorul SDR este oprit. Pornește-l din ecranul SDR, apoi revino aici.";return}
        RadioAudioTap.start(n);sdrCapture=true;enter(Phase.LISTEN,n);state.text="Aștept sunet din SDR…"
        val poll=object:Runnable{override fun run(){if(!active||!sdrCapture)return;val count=RadioAudioTap.size();progress.progress=count/48000;state.text="Ascult receptorul SDR • %.0f / %d s".format(count/48000.0,n)
            if(count>=n*48000||RadioAudioTap.interrupted()||!SdrPlayback.snapshot.active)stop()else main.postDelayed(this,500)}};main.post(poll)
    }
    private fun startRemote(n:Int,first:String,work:(()->Boolean,(String)->Unit)->ShortArray){
        enter(Phase.LISTEN);remote=true;state.text=first
        worker.execute{val r=runCatching{work({active&&remote}){t->a.runOnUiThread{if(active&&remote)state.text=t}}}
            a.runOnUiThread{remote=false;enter(Phase.IDLE);if(active)r.onSuccess{captured(it)}.onFailure{state.text="Sursa nu poate fi citită: "+(it.message?:"eroare necunoscută")}}}
    }
    private fun stop(){if(sdrCapture){val broken=RadioAudioTap.interrupted();val s=RadioAudioTap.stop();sdrCapture=false;enter(Phase.IDLE);captured(s,if(broken)", oprită din cauza pierderii de semnal USB" else "")}
        else if(remote){remote=false;state.text="Opresc…"} else mic?.let{runCatching{it.stop()}}}
    /** A Bluetooth radio or headset sends sound only after Android opens the voice link; returns what closes it again. */
    @Suppress("DEPRECATION")
    private fun openBluetooth():()->Unit{val m=am?:return{}
        if(android.os.Build.VERSION.SDK_INT>=31){val d=m.availableCommunicationDevices.firstOrNull{it.type==AudioDeviceInfo.TYPE_BLUETOOTH_SCO||it.type==AudioDeviceInfo.TYPE_BLE_HEADSET}?:error("Stația nu oferă o legătură de voce Bluetooth");require(m.setCommunicationDevice(d)){"Android a refuzat legătura de voce Bluetooth"};Thread.sleep(1500);return{m.clearCommunicationDevice()}}
        m.startBluetoothSco();for(i in 0 until 40){if(m.isBluetoothScoOn)break;Thread.sleep(100)};return{m.stopBluetoothSco()}}
    @Suppress("MissingPermission")
    private fun open(d:AudioDeviceInfo?):AudioRecord{
        val min=AudioRecord.getMinBufferSize(48000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);require(min>0){"Intrare audio indisponibilă"}
        // Calls-style noise reduction would damage data tones, so the least processed source is used.
        val raw=am?.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED)=="true"
        for(src in listOfNotNull(MediaRecorder.AudioSource.UNPROCESSED.takeIf{raw},MediaRecorder.AudioSource.VOICE_RECOGNITION,MediaRecorder.AudioSource.DEFAULT)){
            val r=runCatching{AudioRecord(src,48000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,max(16384,min))}.getOrNull()?:continue
            if(r.state==AudioRecord.STATE_INITIALIZED&&(d==null||r.setPreferredDevice(d)))return r;r.release()}
        error("Android a refuzat această intrare")
    }
    private fun routed(r:AudioRecord)=r.routedDevice?.let{d->AudioInputs.describe(am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()).firstOrNull{it.first.id==d.id}?.second?.name}?:"intrare neconfirmată"
    private fun startMic(s:Source,n:Int){
        enter(Phase.LISTEN,n);state.text="Deschid: ${s.input?.name}…";val kindIndex=kind;var capture:ShortArray?=null
        worker.execute{
            var rec:AudioRecord?=null;var closeLink:()->Unit={}
            try{
                if(s.input?.bluetooth==true)closeLink=openBluetooth()
                val r=open(s.device);rec=r;mic=r;r.startRecording();if(!active)return@execute
                val out=ShortArray(n*48000);val morse=if(kindIndex==5)StringBuilder() else null;val cw=morse?.let{b->CwDecoder{b.append(it)}};var pos=0;val temp=ShortArray(4096);var tick=0;var peak=0
                while(active&&r.recordingState==AudioRecord.RECORDSTATE_RECORDING&&pos<out.size){
                    val k=r.read(temp,0,min(temp.size,out.size-pos));if(k<=0)break;temp.copyInto(out,pos,0,k);pos+=k;cw?.feed(temp.copyOf(k));for(i in 0 until k)peak=max(peak,abs(temp[i].toInt()))
                    if(pos-tick>=48000){tick=pos;val done=pos/48000;val label="Ascult • %d / %d s\nDin: %s\nNivel: %s".format(done,n,routed(r),level(peak))+(cw?.let{"\n\n"+it.status()+"\n"+morse.toString().takeLast(300)}?:"");peak=0;a.runOnUiThread{if(active&&phase==Phase.LISTEN){state.text=label;progress.progress=done}}}
                }
                capture=out.copyOf(pos)
            }catch(e:Exception){a.runOnUiThread{if(active)state.text="Nu pot înregistra: "+(e.message?:"intrare indisponibilă")}}
            finally{rec?.let{runCatching{it.stop()};it.release()};runCatching(closeLink);mic=null;a.runOnUiThread{enter(Phase.IDLE);if(active)capture?.let{captured(it)}}}
        }
    }
    private fun level(peak:Int)=if(peak>=32000)"prea tare, micșorează volumul" else if(peak>=3000)"bun" else if(peak>=300)"încet, mărește volumul" else "aproape nimic"
    /** Two seconds from each built-in microphone while the radio plays; one microphone is used because two hear the sound at slightly different moments. */
    private fun testMics(){
        if(running)return;if(!granted()){a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC);return}
        val l=sources.filter{it.device?.type==AudioDeviceInfo.TYPE_BUILTIN_MIC};enter(Phase.DECODE);main1.text="Compar microfoanele…";state.text="Lasă stația să se audă. Ascult fiecare microfon câte 2 secunde…"
        worker.execute{
            val r=l.map{s->s to runCatching{val rec=open(s.device);mic=rec;try{rec.startRecording();val b=ShortArray(4096);var sum=0.0;var n=0;var skip=24000
                while(active&&n<96000){val k=rec.read(b,0,b.size);if(k<=0)break;if(skip>0){skip-=k;continue};for(i in 0 until k)sum+=b[i].toDouble()*b[i];n+=k}
                if(n==0||rec.routedDevice?.id!=s.device?.id)null else 20*log10(sqrt(sum/n).coerceAtLeast(1.0)/32768)}finally{runCatching{rec.stop()};rec.release();mic=null}}.getOrNull()}
            a.runOnUiThread{enter(Phase.IDLE);if(!active)return@runOnUiThread;val ok=r.filter{it.second!=null};val best=ok.maxByOrNull{it.second!!}
                if(best==null||ok.size<2)state.text="Telefonul nu permite alegerea separată a microfoanelor. Folosește varianta recomandată și ține partea de jos a telefonului spre difuzor."
                else{chosen=best.first.key;listSources();state.text=ok.joinToString("\n"){"${it.first.input?.name}: %.0f dB".format(it.second)}+"\n\nAm ales: ${best.first.input?.name}, care aude mai tare în poziția de acum. Nu le combin: sunetul ajunge la ele în momente puțin diferite și semnalele digitale se strică."}}
        }
    }
    fun fileResult(request:Int,result:Int,data:Intent?){
        val uri=data?.data?:return;if(result!=Activity.RESULT_OK||!active)return
        if(request==PNG){val b=bitmap?:return;worker.execute{val r=runCatching{a.contentResolver.openOutputStream(uri)?.use{require(b.compress(Bitmap.CompressFormat.PNG,100,it))}?:error("Fișier indisponibil")};a.runOnUiThread{if(active)state.text=if(r.isSuccess)"Imaginea a fost salvată" else "Salvare eșuată"}}}
        if(request==WAV&&!running){enter(Phase.DECODE);state.text="Citesc fișierul audio…";worker.execute{val r=runCatching{AudioImport.read(a,uri)}
            a.runOnUiThread{enter(Phase.IDLE);if(active)r.onSuccess{captured(it," din fișier")}.onFailure{state.text="Fișierul nu poate fi citit: "+(it.message?:"format neacceptat")}}}}
    }
    private fun decode(){
        if(running||selected.isEmpty()){if(!running)state.text="Înregistrează sau importă întâi un sunet.";return}
        val samples=selected;val k=kind;val m=SstvRx.modes.getOrNull(mode.selectedItemPosition-1)
        val shift=offset.text.toString().toDoubleOrNull()?:0.0;val corr=ppm.text.toString().toDoubleOrNull()?:0.0
        val hz=tone.text.toString().toDoubleOrNull()?:700.0;val baud=speed.text.toString().toDoubleOrNull()?:20.0
        val spaceHz=space.text.toString().toDoubleOrNull()?:2295.0;val rev=reverse.isChecked
        enter(Phase.DECODE);val heard=state.text;var shown:(()->Unit)?=null
        worker.execute{
            try{
                if(k==0){
                    val image=SstvRx.decode(samples,48000,m,shift,corr){n,total->a.runOnUiThread{if(active)state.text="SSTV $n/$total linii"}}
                    val b=Bitmap.createBitmap(image.pixels,image.mode.width,image.mode.height,Bitmap.Config.ARGB_8888)
                    shown={result(k,"${image.mode.label} • ${image.rows} din ${image.mode.height} linii",b,samples)}
                }else if(k==10){
                    val image=WeatherFax.decode(samples,lpm=baud.toInt(),ioc=spaceHz.toInt(),offsetMs=shift,ppm=corr,invert=rev)
                    val b=Bitmap.createBitmap(image.pixels,image.width,image.rows,Bitmap.Config.ARGB_8888)
                    shown={result(k,"${image.width} × ${image.rows} puncte. Aliniezi imaginea din „Reglaje”.",b,samples)}
                }else if(k>=3){
                    val result=when(k){
                        3,4->{val own=a.getSharedPreferences("radio_iot",Activity.MODE_PRIVATE).getString("hamLocator","").orEmpty();val now=System.currentTimeMillis()
                            NativeFt8.decode(samples,k==4,shift){x,n->a.runOnUiThread{if(active)state.text="FT slot $x/$n"}}.lineSequence().joinToString("\n"){l->DigiStore.parse(l,if(k==4)"FT4" else "FT8",now,0)?.let{DigiStore.line(it,own)}?:l}}
                        5->{val t=tone.text.toString().replace(',','.').toDoubleOrNull();val w=speed.text.toString().replace(',','.').toDoubleOrNull();if(t!=null)require(t in 200.0..2500.0){"Tonul trebuie să fie între 200 și 2500 Hz"};if(w!=null)require(w in 5.0..60.0){"Viteza trebuie să fie între 5 și 60 de cuvinte pe minut"}
                            val(text,d)=CwDecoder.All.text(samples,t,w);if(text.isBlank())"Niciun text Morse. "+d.status() else d.status()+"\n\n"+text}
                        6->TextRadioDecoders.rtty(samples,hz,spaceHz,baud,rev)
                        7->{val dmr=DmrSlotDecoder.read(samples,rev);val bursts=dmr.bursts
                            if(bursts.isNotEmpty()||dmr.voices.isNotEmpty())(DmrText.voices(dmr.voices,0,DmrAliases(),bursts)+bursts.map{"%.3f s • %s • %sCC %d • %s • Golay corecții %d".format(it.timeMs/1000.0,it.source,DmrText.slot(it.slot),it.color,it.label,it.errors)+(it.call?.let{c->" • "+DmrText.call(c)}?:"")}).joinToString("\n")
                            else TextRadioDecoders.dmrSync(samples).joinToString("\n"){"%.3f s • %s • candidat sync, fără CC confirmat".format(it.timeMs/1000.0,it.label)}}
                        12->YsfCalls().feed(YsfDecoder.read(samples),10_000).joinToString("\n")
                        13->P25Decoder.lines(P25Decoder.read(samples)).joinToString("\n")
                        8->NativeAcars.decode(samples)
                        9->Psk31.decode(samples,hz).let{if(it.text.isBlank())"Niciun text PSK31 (ton / nivel / acord)" else "%.0f%% coerență, abatere %.2f Hz\n%s".format(it.coherence*100,it.offsetHz,it.text)}
                        11->WsprRx.decodeAudio(samples){x,n->a.runOnUiThread{if(active)state.text="WSPR: partea $x din $n"}}.joinToString("\n"){WsprRx.line(it,0,a.getSharedPreferences("radio_iot",Activity.MODE_PRIVATE).getString("hamLocator","").orEmpty())}.ifBlank{"Nicio stație WSPR. Captura trebuie să cuprindă toate cele 111 s ale unei emisii, cu tonuri între 1400 și 1600 Hz."}
                        else->"Mod indisponibil"
                    }
                    shown={result(k,result.take(24000),null,samples)}
                }else{val out=StringBuilder();val emit:(String)->Unit={if(out.length<24000)out.append(it).append('\n')}
                    val aprs=if(k==1)AfskAprs(emit=emit)else null;val dtmf=if(k==2)DtmfDecoder(emit)else null
                    for(i in samples.indices step 48000){if(!active||Thread.currentThread().isInterrupted)break;val p=samples.copyOfRange(i,min(i+48000,samples.size));aprs?.feed(p);dtmf?.feed(p)}
                    shown={result(k,out.toString().trim(),null,samples)}
                }
            }catch(e:Exception){shown={result(k,"Nici o decodare: "+(e.message?:e.javaClass.simpleName),null,samples)}}
            finally{a.runOnUiThread{enter(Phase.IDLE);if(active){state.text=heard;shown?.invoke()}}}
        }
    }
    /** Decoders say "Nici…" when they found nothing; then the user gets advice instead of an empty card. */
    private fun result(k:Int,text:String,image:Bitmap?,samples:ShortArray){
        val s=SignalGuide.of(k);val none=image==null&&(text.isBlank()||text.startsWith("Nici"));bitmap=image
        resultTitle.text=if(none)"${s.name}: nu am găsit nimic" else "${s.name} • "+java.text.SimpleDateFormat("HH:mm",java.util.Locale.ROOT).format(java.util.Date())
        val peak=if(none)samples.maxOf{abs(it.toInt())} else 0
        resultText.text=if(none)(if(text.isBlank())"" else text+"\n\n")+"Ce poți încerca:\n"+SignalGuide.advice(s,peak,samples.size/48000.0,CaptureTime.seconds(k,null)) else text
        picture.setImageBitmap(image);show(picture,image!=null);show(save,image!=null);show(copy,!none&&image==null);show(resultCard,true)
        if(!none&&Library.auto(a)){val app=a.applicationContext;val keep=image!=null&&k==0&&Library.sound(a);worker.execute{val r=runCatching{val title=s.name;if(image!=null)Library.picture(app,title,image) else Library.text(app,title,text);if(keep)Library.sound(app,title,samples)}
            a.runOnUiThread{if(active)saved.text=r.fold({"Salvat în „Înregistrări și spațiu”."},{"Nesalvat: ${it.message}"})}}} else saved.text=""
        (root.parent as? ScrollView)?.let{x->x.post{x.smoothScrollTo(0,0)}}
    }
}
