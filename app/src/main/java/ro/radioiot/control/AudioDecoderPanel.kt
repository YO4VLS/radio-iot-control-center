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

class AudioDecoderPanel(private val a:Activity,private val root:LinearLayout){
    companion object{const val WAV=7952;const val PNG=7953;const val MIC=7954}
    private val ui=PanelUi(a);private val main=Handler(Looper.getMainLooper());private val worker=Executors.newSingleThreadExecutor()
    @Volatile private var active=true;@Volatile private var mic:AudioRecord?=null
    private var running=false;private var sdrCapture=false;private var selected=ShortArray(0);private var bitmap:Bitmap?=null
    private lateinit var state:TextView;private lateinit var mode:Spinner;private lateinit var kind:Spinner;private lateinit var devices:Spinner;private lateinit var picture:ImageView
    private lateinit var tone:EditText;private lateinit var speed:EditText;private lateinit var space:EditText;private lateinit var reverse:CheckBox;private lateinit var offset:EditText;private lateinit var ppm:EditText;private lateinit var seconds:EditText
    private lateinit var fields:LinearLayout;private lateinit var durationNote:TextView;private lateinit var sourceNote:TextView;private lateinit var netBox:LinearLayout;private lateinit var port:EditText;private lateinit var stereo:CheckBox;private lateinit var address:EditText;private lateinit var micTest:Button
    private data class Source(val key:String,val name:String,val note:String,val device:AudioDeviceInfo?=null,val input:AudioInput?=null)
    private var sources=listOf<Source>();private var chosen:String?=null;@Volatile private var remote=false
    private val am=a.getSystemService(AudioManager::class.java)
    private val watcher=object:AudioDeviceCallback(){override fun onAudioDevicesAdded(l:Array<out AudioDeviceInfo>?)=listSources();override fun onAudioDevicesRemoved(l:Array<out AudioDeviceInfo>?)=listSources()}
    private fun cancel(){remote=false;mic?.let{runCatching{it.stop()}};if(sdrCapture){RadioAudioTap.stop();sdrCapture=false};running=false}
    fun pause(){if(running&&(sdrCapture||mic!=null||remote))stop()}
    fun close(){active=false;runCatching{am?.unregisterAudioDeviceCallback(watcher)};cancel();worker.shutdownNow();main.removeCallbacksAndMessages(null)}
    fun permissionResult(code:Int){if(active&&code==MIC){if(a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)record()else state.text="Fără permisiunea de înregistrare nu pot asculta microfonul, cablul sau Bluetooth-ul."}}
    private fun edit(h:String,v:String)=EditText(a).apply{hint=h;setText(v);setSingleLine()}
    private val signals=listOf("SSTV imagine","APRS AX.25 AFSK 1200","DTMF","FT8 • USB","FT4 • USB","CW Morse","RTTY ITA2","DMR • Color Code / Slot Type / LC","ACARS • AM MSK","BPSK31 • USB 31,25 baud","WEFAX • HF USB","WSPR • USB, minimum 111 s")
    private fun <T:android.view.View> T.pick(f:(Int)->Unit):T{(this as Spinner).onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){};override fun onItemSelected(p:AdapterView<*>?,v:android.view.View?,i:Int,id:Long)=f(i)};return this}
    private fun list(l:List<String>)=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,l)
    fun render(){
        ui.put(root,ui.text("Receptoare / Decodoare",26f,true))
        val what=ui.card(root,"1. Ce semnal asculți")
        kind=Spinner(a).apply{tag="dec:kind";adapter=list(signals)};ui.labeled(what,"Tipul semnalului",kind)
        fields=ui.col();ui.put(what,fields,0)
        mode=Spinner(a).apply{adapter=list(listOf("SSTV • recunoaștere automată")+SstvRx.modes.map{it.label})}
        offset=edit("","0");ppm=edit("","0");tone=edit("","700");speed=edit("","20");space=edit("","2295");reverse=CheckBox(a).apply{setTextColor(ui.fg)}

        val from=ui.card(root,"2. De unde vine sunetul")
        devices=Spinner(a).apply{tag="dec:source"};ui.labeled(from,"Sursa",devices,"Lista se actualizează singură când conectezi sau scoți ceva. Un cablu USB sau audio dă cel mai curat semnal; apoi Bluetooth; microfonul prinde și zgomotul din cameră.\n\nO stație apare aici prin Bluetooth numai dacă trimite sunet, ca o cască. Legătura Bluetooth de date (KISS, programare) nu conține sunet.")
        sourceNote=ui.text("",13f).apply{tag="dec:source:note"};ui.put(from,sourceNote,6)
        netBox=ui.col();ui.put(from,netBox,0);port=edit("","${UdpAudio.PORT}");stereo=CheckBox(a).apply{text="Sunet stereo";setTextColor(ui.fg)};address=edit("https://exemplu/flux.mp3","")
        micTest=ui.button("Compară microfoanele telefonului"){testMics()}.apply{tag="dec:mics"};ui.put(from,micTest)
        seconds=edit("","150").apply{inputType=android.text.InputType.TYPE_CLASS_NUMBER;tag="dec:seconds"}
        ui.labeled(from,"Durata înregistrării, în secunde (cel mult 320)",seconds,"Cât timp ascultă aplicația înainte să se oprească singură. Se propune automat după semnalul ales. Poți opri mai devreme; partea înregistrată rămâne bună.")
        ui.rows(from,listOf("30 s" to 30,"1 min" to 60,"2½ min" to 150,"5 min" to 300).map{(n,v)->ui.chip(n){seconds.setText("$v")}.apply{tag="dec:time:$v"}},4,2)
        durationNote=ui.text("",12f).apply{tag="dec:time:note"};ui.put(from,durationNote,6)
        ui.rows(from,listOf(ui.button("Înregistrează",ButtonKind.PRIMARY){record()}.apply{tag="dec:record"},ui.button("Oprește"){stop()}),2)
        ui.put(from,ui.button("Importă audio"){if(!running)a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},WAV)}.apply{tag="dec:import"},2)
        ui.put(from,ui.text("WAV, MP3, M4A, OGG, FLAC și alte formate pe care le citește telefonul. Din fișierele lungi se folosesc primele 320 de secunde. WAV sau FLAC sunt cele mai potrivite; compresia MP3 strică semnalele digitale fine.",12f))

        val c=ui.card(root,"3. Rezultat")
        state=ui.text("Nicio înregistrare").apply{tag="dec:state";setTextIsSelectable(true)};ui.put(c,state)
        ui.put(c,ui.button("Decodează",ButtonKind.PRIMARY){decode()}.apply{tag="dec:run"})
        picture=ImageView(a).apply{adjustViewBounds=true};ui.put(c,picture)
        ui.put(c,ui.button("Salvează imaginea (PNG)",ButtonKind.NORMAL){if(bitmap!=null)a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="image/png";putExtra(Intent.EXTRA_TITLE,"SSTV-"+System.currentTimeMillis()+".png")},PNG)})
        val about=ui.foldCard(root,"Despre decodoare","decoder-info")
        ui.put(about,ui.text("SSTV ISS: 145,800 MHz FM, la evenimente anunțate.\n\nFT8/FT4: USB, 200–3000 Hz; corecția startului indică începutul primului interval UTC.\n\nDMR: cere sunet de discriminator la 48 kHz. Se arată Color Code și tipul de burst validate Golay, plus candidați de sincronizare; TG/ID numai după verificare RS. Fără voce.\n\nWEFAX: USB, linii pe minut, IOC și aliniere manuală, fără APT automat.\n\nACARS: audio AM, MSK 2400 bps, control strict; doar recepții autorizate.\n\nTETRA și C4FM nu sunt implementate."))
        kind.pick{showFields(it);suggest()};mode.pick{suggest()};devices.pick{i->sources.getOrNull(i)?.let{s->if(s.key!=(chosen?:sources.firstOrNull()?.key))chosen=s.key;showSource(s)}}
        showFields(0);suggest();listSources();am?.registerAudioDeviceCallback(watcher,main)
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
    private fun suggest(){val k=kind.selectedItemPosition.coerceAtLeast(0);val m=SstvRx.modes.getOrNull(mode.selectedItemPosition-1);val s=CaptureTime.seconds(k,m);seconds.setText("$s");durationNote.text=("Propus: ${CaptureTime.words(s)}. "+CaptureTime.note(k,m)).trim()}
    private fun listSources(){
        if(!active||!::devices.isInitialized)return
        val l=AudioInputs.describe(am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()).filter{it.second.useful};val best=AudioInputs.recommended(l.map{it.second})
        val order=l.indices.sortedByDescending{it==best}
        sources=order.map{i->val(d,n)=l[i];Source("in:${d.id}",n.name+if(i==best)" • recomandat" else "",n.note,d,n)}+
            Source("sdr","Receptorul SDR din aplicație","Pornește întâi recepția în ecranul SDR, apoi revino aici. Fără pierderi și fără zgomot din cameră.")+
            Source("udp","Program de pe PC, prin rețea (UDP)","GQRX: butonul UDP din fereastra audio. SDR++: modulul Network Sink, UDP. Trimite către IP-ul telefonului, 48 kHz.")+
            Source("url","Flux audio de pe internet","Adresa directă a unui flux sau fișier audio, nu pagina web a unui WebSDR.")
        val at=sources.indexOfFirst{it.key==chosen}.also{if(it<0)chosen=null}.coerceAtLeast(0)
        devices.adapter=list(sources.map{it.name});devices.setSelection(at);showSource(sources[at])
        micTest.visibility=if(l.count{it.first.type==AudioDeviceInfo.TYPE_BUILTIN_MIC}>1)android.view.View.VISIBLE else android.view.View.GONE
    }
    private fun showSource(s:Source){sourceNote.text=s.note;netBox.removeAllViews()
        if(s.key=="udp"){ui.labeled(netBox,"Portul pe care ascult",port,"Același număr ca în programul de pe PC. Implicit 7355. Se acceptă numai sunet din rețeaua locală.");ui.put(netBox,stereo,4)}
        if(s.key=="url")ui.labeled(netBox,"Adresa fluxului",address)}
    private fun granted()=a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED
    private fun length()=seconds.text.toString().toIntOrNull()?.coerceIn(1,320)?:150
    private fun record(){
        if(running){state.text="Înregistrez deja. Apasă „Oprește” dacă vrei să termini.";return}
        val s=sources.getOrNull(devices.selectedItemPosition)?:return;val n=length();if(seconds.text.toString()!="$n")seconds.setText("$n")
        when(s.key){"sdr"->startSdr(n);"udp"->startRemote(n,"Aștept sunet pe portul ${port.text}…"){going,tell->UdpAudio.capture(port.text.toString().toIntOrNull()?:0,n,stereo.isChecked,going){k,who->tell(if(who.isBlank())"Aștept sunet pe portul ${port.text}…" else "Primesc de la $who • $k / $n s")}}
            "url"->{val u=address.text.toString().trim();if(!u.startsWith("http://")&&!u.startsWith("https://")){state.text="Scrie o adresă care începe cu https:// sau http://";return}
                startRemote(n,"Deschid fluxul…"){going,tell->val x=MediaExtractor();try{x.setDataSource(u);AudioImport.decode(x,n){k->tell("Flux audio • $k / $n s");going()}}finally{x.release()}}}
            else->if(granted())startMic(s,n) else a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC)}
    }
    private fun captured(s:ShortArray,extra:String=""){selected=s;state.text=if(s.isEmpty())"Nu am primit niciun sunet." else "Înregistrare de %.1f s".format(s.size/48000.0)+extra+". Apasă „Decodează”."}
    private fun startSdr(n:Int){
        if(!SdrPlayback.snapshot.active){state.text="Receptorul SDR este oprit. Pornește-l din ecranul SDR, apoi revino aici.";return}
        RadioAudioTap.start(n);sdrCapture=true;running=true;state.text="Aștept sunet din SDR…"
        val poll=object:Runnable{override fun run(){if(!active||!sdrCapture)return;val count=RadioAudioTap.size();state.text="SDR: %.0f / %d s".format(count/48000.0,n)
            if(count>=n*48000||RadioAudioTap.interrupted()||!SdrPlayback.snapshot.active)stop()else main.postDelayed(this,500)}};main.post(poll)
    }
    private fun startRemote(n:Int,first:String,work:(()->Boolean,(String)->Unit)->ShortArray){
        running=true;remote=true;state.text=first
        worker.execute{val r=runCatching{work({active&&remote}){t->a.runOnUiThread{if(active&&remote)state.text=t}}}
            a.runOnUiThread{remote=false;running=false;if(active)r.onSuccess{captured(it)}.onFailure{state.text="Sursa nu poate fi citită: "+(it.message?:"eroare necunoscută")}}}
    }
    private fun stop(){if(sdrCapture){val broken=RadioAudioTap.interrupted();val s=RadioAudioTap.stop();sdrCapture=false;running=false;captured(s,if(broken)", oprită din cauza pierderii de semnal USB" else "")}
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
        running=true;state.text="Deschid: ${s.input?.name}…";val kindIndex=kind.selectedItemPosition
        worker.execute{
            var rec:AudioRecord?=null;var closeLink:()->Unit={}
            try{
                if(s.input?.bluetooth==true)closeLink=openBluetooth()
                val r=open(s.device);rec=r;mic=r;r.startRecording();if(!active)return@execute
                val out=ShortArray(n*48000);val morse=if(kindIndex==5)StringBuilder() else null;val cw=morse?.let{b->CwDecoder{b.append(it)}};var pos=0;val temp=ShortArray(4096);var tick=0;var peak=0
                while(active&&r.recordingState==AudioRecord.RECORDSTATE_RECORDING&&pos<out.size){
                    val k=r.read(temp,0,min(temp.size,out.size-pos));if(k<=0)break;temp.copyInto(out,pos,0,k);pos+=k;cw?.feed(temp.copyOf(k));for(i in 0 until k)peak=max(peak,abs(temp[i].toInt()))
                    if(pos-tick>=48000){tick=pos;val label="Înregistrez %d / %d s\nDin: %s\nNivel: %s".format(pos/48000,n,routed(r),level(peak))+(cw?.let{"\n\n"+it.status()+"\n"+morse.toString().takeLast(300)}?:"");peak=0;a.runOnUiThread{if(active)state.text=label}}
                }
                val capture=out.copyOf(pos);a.runOnUiThread{if(active)captured(capture)}
            }catch(e:Exception){a.runOnUiThread{if(active)state.text="Nu pot înregistra: "+(e.message?:"intrare indisponibilă")}}
            finally{rec?.let{runCatching{it.stop()};it.release()};runCatching(closeLink);mic=null;a.runOnUiThread{running=false}}
        }
    }
    private fun level(peak:Int)=if(peak>=32000)"prea tare, micșorează volumul" else if(peak>=3000)"bun" else if(peak>=300)"încet, mărește volumul" else "aproape nimic"
    /** Two seconds from each built-in microphone while the radio plays; one microphone is used because two hear the sound at slightly different moments. */
    private fun testMics(){
        if(running)return;if(!granted()){a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC);return}
        val l=sources.filter{it.device?.type==AudioDeviceInfo.TYPE_BUILTIN_MIC};running=true;state.text="Lasă stația să se audă. Ascult fiecare microfon câte 2 secunde…"
        worker.execute{
            val r=l.map{s->s to runCatching{val rec=open(s.device);mic=rec;try{rec.startRecording();val b=ShortArray(4096);var sum=0.0;var n=0;var skip=24000
                while(active&&n<96000){val k=rec.read(b,0,b.size);if(k<=0)break;if(skip>0){skip-=k;continue};for(i in 0 until k)sum+=b[i].toDouble()*b[i];n+=k}
                if(n==0||rec.routedDevice?.id!=s.device?.id)null else 20*log10(sqrt(sum/n).coerceAtLeast(1.0)/32768)}finally{runCatching{rec.stop()};rec.release();mic=null}}.getOrNull()}
            a.runOnUiThread{running=false;if(!active)return@runOnUiThread;val ok=r.filter{it.second!=null};val best=ok.maxByOrNull{it.second!!}
                if(best==null||ok.size<2)state.text="Telefonul nu permite alegerea separată a microfoanelor. Folosește varianta recomandată și ține partea de jos a telefonului spre difuzor."
                else{chosen=best.first.key;listSources();state.text=ok.joinToString("\n"){"${it.first.input?.name}: %.0f dB".format(it.second)}+"\n\nAm ales: ${best.first.input?.name}, care aude mai tare în poziția de acum. Nu le combin: sunetul ajunge la ele în momente puțin diferite și semnalele digitale se strică."}}
        }
    }
    fun fileResult(request:Int,result:Int,data:Intent?){
        val uri=data?.data?:return;if(result!=Activity.RESULT_OK||!active)return
        if(request==PNG){val b=bitmap?:return;worker.execute{val r=runCatching{a.contentResolver.openOutputStream(uri)?.use{require(b.compress(Bitmap.CompressFormat.PNG,100,it))}?:error("Fișier indisponibil")};a.runOnUiThread{if(active)state.text=if(r.isSuccess)"PNG salvat" else "Salvare eșuată"}}}
        if(request==WAV&&!running){running=true;state.text="Citesc fișierul audio…";worker.execute{val r=runCatching{AudioImport.read(a,uri)}
            a.runOnUiThread{running=false;if(active)r.onSuccess{captured(it," din fișier")}.onFailure{state.text="Fișierul nu poate fi citit: "+(it.message?:"format neacceptat")}}}}
    }
    private fun decode(){
        if(running||selected.isEmpty()){state.text=if(running)"Așteaptă sau oprește înregistrarea." else "Înregistrează sau importă întâi un sunet.";return}
        val samples=selected;val k=kind.selectedItemPosition;val m=SstvRx.modes.getOrNull(mode.selectedItemPosition-1)
        val shift=offset.text.toString().toDoubleOrNull()?:0.0;val corr=ppm.text.toString().toDoubleOrNull()?:0.0
        val hz=tone.text.toString().toDoubleOrNull()?:700.0;val baud=speed.text.toString().toDoubleOrNull()?:20.0
        val spaceHz=space.text.toString().toDoubleOrNull()?:2295.0;val rev=reverse.isChecked
        running=true;state.text="Decodez…"
        worker.execute{
            try{
                if(k==0){
                    val image=SstvRx.decode(samples,48000,m,shift,corr){n,total->a.runOnUiThread{if(active)state.text="SSTV $n/$total linii"}}
                    val b=Bitmap.createBitmap(image.pixels,image.mode.width,image.mode.height,Bitmap.Config.ARGB_8888)
                    a.runOnUiThread{if(active){bitmap=b;picture.setImageBitmap(b);state.text="${image.mode.label}: ${image.rows}/${image.mode.height} linii • start %.1f ms".format(image.offset)}}
                }else if(k==10){
                    val image=WeatherFax.decode(samples,lpm=baud.toInt(),ioc=spaceHz.toInt(),offsetMs=shift,ppm=corr,invert=rev)
                    val b=Bitmap.createBitmap(image.pixels,image.width,image.rows,Bitmap.Config.ARGB_8888)
                    a.runOnUiThread{if(active){bitmap=b;picture.setImageBitmap(b);state.text="WEFAX • ${image.width} × ${image.rows} • aliniere manuală"}}
                }else if(k>=3){
                    val result=when(k){
                        3,4->{val own=a.getSharedPreferences("radio_iot",Activity.MODE_PRIVATE).getString("hamLocator","").orEmpty();val now=System.currentTimeMillis()
                            NativeFt8.decode(samples,k==4,shift){x,n->a.runOnUiThread{if(active)state.text="FT slot $x/$n"}}.lineSequence().joinToString("\n"){l->DigiStore.parse(l,if(k==4)"FT4" else "FT8",now,0)?.let{DigiStore.line(it,own)}?:l}}
                        5->{val t=tone.text.toString().replace(',','.').toDoubleOrNull();val w=speed.text.toString().replace(',','.').toDoubleOrNull();if(t!=null)require(t in 200.0..2500.0){"Tonul trebuie să fie între 200 și 2500 Hz"};if(w!=null)require(w in 5.0..60.0){"Viteza trebuie să fie între 5 și 60 de cuvinte pe minut"}
                            val(text,d)=CwDecoder.All.text(samples,t,w);if(text.isBlank())"Niciun text Morse. "+d.status() else d.status()+"\n\n"+text}
                        6->TextRadioDecoders.rtty(samples,hz,spaceHz,baud,rev)
                        7->{val bursts=DmrSlotDecoder.scan(samples,rev);if(bursts.isNotEmpty())bursts.joinToString("\n"){"%.3f s • %s • CC %d • %s • Golay corecții %d".format(it.timeMs/1000.0,it.source,it.color,it.label,it.errors)+ (it.call?.let{c->" • ID ${c.sourceId} → ${if(c.group)"TG" else "ID"} ${c.destinationId} • ${if(c.privacy)"privacy semnalată" else "LC standard"}"}?:"")}
                            else TextRadioDecoders.dmrSync(samples).joinToString("\n"){"%.3f s • %s • candidat sync, fără CC confirmat".format(it.timeMs/1000.0,it.label)}}
                        8->NativeAcars.decode(samples)
                        9->Psk31.decode(samples,hz).let{if(it.text.isBlank())"Niciun text PSK31 (ton / nivel / acord)" else "%.0f%% coerență, abatere %.2f Hz\n%s".format(it.coherence*100,it.offsetHz,it.text)}
                        11->WsprRx.decodeAudio(samples){x,n->a.runOnUiThread{if(active)state.text="WSPR: partea $x din $n"}}.joinToString("\n"){WsprRx.line(it,0,a.getSharedPreferences("radio_iot",Activity.MODE_PRIVATE).getString("hamLocator","").orEmpty())}.ifBlank{"Nicio stație WSPR. Captura trebuie să cuprindă toate cele 111 s ale unei emisii, cu tonuri între 1400 și 1600 Hz."}
                        else->"Mod indisponibil"
                    }
                    a.runOnUiThread{if(active)state.text=result.take(24000).ifBlank{"Niciun rezultat detectat"}}
                }else{val out=StringBuilder();val emit:(String)->Unit={if(out.length<24000)out.append(it).append('\n')}
                    val aprs=if(k==1)AfskAprs(emit)else null;val dtmf=if(k==2)DtmfDecoder(emit)else null
                    for(i in samples.indices step 48000){if(!active||Thread.currentThread().isInterrupted)break;val p=samples.copyOfRange(i,min(i+48000,samples.size));aprs?.feed(p);dtmf?.feed(p)}
                    a.runOnUiThread{if(active)state.text=out.toString().ifBlank{"Niciun cadru / ton detectat"}}
                }
            }catch(e:Exception){a.runOnUiThread{if(active)state.text="Decodare: "+e.message}}
            finally{a.runOnUiThread{running=false}}
        }
    }
}
