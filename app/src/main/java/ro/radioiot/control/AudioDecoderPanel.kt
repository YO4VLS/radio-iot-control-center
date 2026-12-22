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
    private var inputs=listOf<AudioDeviceInfo>()
    private fun cancel(){mic?.let{runCatching{it.stop()}};if(sdrCapture){RadioAudioTap.stop();sdrCapture=false};running=false}
    fun pause(){if(running&&(sdrCapture||mic!=null))stop()}
    fun close(){active=false;cancel();worker.shutdownNow();main.removeCallbacksAndMessages(null)}
    fun permissionResult(code:Int){if(active&&code==MIC){if(a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)startMic()else state.text="Microfon refuzat"}}
    private fun edit(h:String,v:String)=EditText(a).apply{hint=h;setText(v);setSingleLine()}
    fun render(){
        ui.put(root,ui.text("Receptoare / Decodoare",26f,true))
        val c=ui.card(root,"Sursă audio • experimental RX")
        state=ui.text("Nicio captură");ui.put(c,state)
        ui.put(c,ui.button("Importă WAV PCM16"){if(!running)a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply{type="*/*";addCategory(Intent.CATEGORY_OPENABLE)},WAV)})
        val am=a.getSystemService(AudioManager::class.java)
        inputs=am?.getDevices(AudioManager.GET_DEVICES_INPUTS)?.toList().orEmpty()
        devices=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Intrare implicită Android")+inputs.map{it.productName.toString()+" • tip "+it.type})};ui.put(c,devices)
        seconds=edit("Durata capturii, secunde","150");ui.put(c,seconds)
        ui.put(c,ui.button("Înregistrează intrare telefon / USB / Bluetooth"){if(!running){if(a.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED)startMic()else a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO),MIC)}})
        ui.put(c,ui.button("Capturează PCM din SDR activ (Player opțional)"){if(running)return@button
            val n=seconds.text.toString().toIntOrNull()?.coerceIn(1,320)?:150
            RadioAudioTap.start(n);sdrCapture=true;running=true;state.text="Captură PCM SDR; aștept mostre. Pornește receptorul înainte de a deschide acest modul."
            val poll=object:Runnable{override fun run(){if(!active||!sdrCapture)return;val count=RadioAudioTap.size();state.text="SDR PCM: %.1f / %d s".format(count/48000.0,n)
                if(count>=n*48000||RadioAudioTap.interrupted()||!SdrPlayback.snapshot.active)stop()else main.postDelayed(this,500)}};main.post(poll)
        })
        ui.put(c,ui.button("Oprește captură / finalizează"){stop()})
        ui.put(c,ui.text("SSTV ISS: 145,800 MHz FM pentru evenimente anunțate. Pentru radio extern selectează o intrare audio reală (USB Audio, microfon sau Bluetooth dacă intrarea este expusă). GATT/SPP/KISS nu înseamnă audio."))
        val decoder=ui.card(root,"Decodoare audio")
        kind=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("SSTV imagine","APRS AX.25 AFSK 1200","DTMF","FT8 • USB","FT4 • USB","CW Morse","RTTY ITA2","DMR • Color Code / Slot Type / LC","ACARS • AM MSK","BPSK31 • USB 31,25 baud","WEFAX • HF USB","WSPR • USB, minimum 111 s"))};ui.put(decoder,kind)
        mode=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("SSTV • VIS automat")+SstvRx.modes.map{it.label})};ui.put(decoder,mode)
        offset=edit("Corecție start ms","0");ppm=edit("Slant/corecție ceas ppm","0");ui.put(decoder,offset);ui.put(decoder,ppm)
        tone=edit("Ton CW / Mark RTTY / PSK31 (Hz)","700");speed=edit("CW WPM / RTTY baud","20");space=edit("Space RTTY (Hz)","2295")
        ui.put(decoder,tone);ui.put(decoder,speed);ui.put(decoder,space);reverse=CheckBox(a).apply{text="Inversează Mark / Space"};ui.put(decoder,reverse)
        kind.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,view:android.view.View?,pos:Int,id:Long){
                val v=android.view.View.VISIBLE;val g=android.view.View.GONE
                mode.visibility=if(pos==0)v else g;ppm.visibility=if(pos==0||pos==10)v else g;offset.visibility=if(pos==0||pos==3||pos==4||pos==10)v else g
                tone.visibility=if(pos==5||pos==6||pos==9)v else g;speed.visibility=if(pos==5||pos==6||pos==10)v else g;space.visibility=if(pos==6||pos==10)v else g;reverse.visibility=if(pos==6||pos==7||pos==10)v else g;reverse.text=when(pos){7->"Inversează polaritatea discriminatorului";10->"Inversează alb/negru";else->"Inversează Mark / Space"}
                if(pos==10){speed.setText("120");space.setText("576");speed.hint="Linii/minut (60/90/120/240)";space.hint="IOC (288/576)"}else{speed.hint="CW WPM / RTTY baud";space.hint="Space RTTY (Hz)"};if(pos==5){tone.setText("700");speed.setText("20")};if(pos==9)tone.setText("1000");if(pos==6){tone.setText("2125");speed.setText("45.45")}
            }
        }
        ui.put(decoder,ui.button("Decodează captura"){decode()})
        picture=ImageView(a).apply{adjustViewBounds=true};ui.put(decoder,picture)
        ui.put(decoder,ui.button("Salvează imagine PNG"){if(bitmap!=null)a.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply{type="image/png";putExtra(Intent.EXTRA_TITLE,"SSTV-"+System.currentTimeMillis()+".png")},PNG)})
        ui.put(decoder,ui.text("Decodare la finalul capturii. FT8/FT4: USB 200–3000 Hz; corecția startului indică începutul primului slot UTC. CW: ton/WPM. RTTY: Mark/Space/baud și polaritate. DMR: Color Code și tip de burst validate Golay, plus candidați sync. Necesită discriminator 48 kHz; LC standard: TG/ID numai după verificare RS; fără voce sau slot temporal. WEFAX: USB, LPM/IOC și aliniere manuală în ms; corecție ppm, fără APT automat. ACARS: audio AM, MSK 2400 bps, CRC/paritate stricte, doar recepții autorizate. TETRA/C4FM rămân neimplementate."))
    }
    private fun stop(){if(sdrCapture){val broken=RadioAudioTap.interrupted();selected=RadioAudioTap.stop();sdrCapture=false;running=false;state.text="Captură SDR: %.1f s. Apasă Decodează.".format(selected.size/48000.0)+(if(broken)" • oprită din cauza pierderii de IQ" else "")}
        else mic?.let{runCatching{it.stop()}}}
    @Suppress("MissingPermission")
    private fun startMic(){
        if(running)return
        val n=seconds.text.toString().toIntOrNull()?.coerceIn(1,320)?:150
        val preferred=inputs.getOrNull(devices.selectedItemPosition-1)
        running=true
        worker.execute{
            var rec:AudioRecord?=null
            try{
                val min=AudioRecord.getMinBufferSize(48000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);require(min>0)
                val r=AudioRecord(MediaRecorder.AudioSource.DEFAULT,48000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,max(8192,min));rec=r;mic=r;require(r.state==AudioRecord.STATE_INITIALIZED)
                if(preferred!=null)require(r.setPreferredDevice(preferred)){"Rută audio refuzată"}
                r.startRecording()
                val out=ShortArray(n*48000);var pos=0;val temp=ShortArray(4096);var tick=0
                while(active&&r.recordingState==AudioRecord.RECORDSTATE_RECORDING&&pos<out.size){
                    val k=r.read(temp,0,min(temp.size,out.size-pos));if(k<=0)break;temp.copyInto(out,pos,0,k);pos+=k
                    if(pos-tick>=48000){tick=pos;val route=r.routedDevice?.productName?.toString()?:"necunoscut";val label="Captură %.1f s • ".format(pos/48000.0)+route;a.runOnUiThread{if(active)state.text=label}}
                }
                val capture=out.copyOf(pos);a.runOnUiThread{if(active){selected=capture;state.text="Captură %.1f s; Decodează".format(capture.size/48000.0)}}
            }catch(e:Exception){a.runOnUiThread{if(active)state.text="Audio: "+(e.message?:"indisponibil")}}
            finally{rec?.let{runCatching{it.stop();it.release()}};mic=null;a.runOnUiThread{running=false}}
        }
    }
    fun fileResult(request:Int,result:Int,data:Intent?){
        val uri=data?.data?:return;if(result!=Activity.RESULT_OK||!active)return
        if(request==PNG){val b=bitmap?:return;worker.execute{val r=runCatching{a.contentResolver.openOutputStream(uri)?.use{require(b.compress(Bitmap.CompressFormat.PNG,100,it))}?:error("Fișier indisponibil")};a.runOnUiThread{if(active)state.text=if(r.isSuccess)"PNG salvat" else "Salvare eșuată"}}}
        if(request==WAV&&!running){running=true;state.text="Import WAV…";worker.execute{val r=runCatching{val(p,rate)=a.contentResolver.openInputStream(uri)?.use(AudioWav::read)?:error("Fișier indisponibil");AudioWav.resample(p,rate)}
            a.runOnUiThread{running=false;if(active)r.onSuccess{selected=it;state.text="WAV importat: %.1f s".format(it.size/48000.0)}.onFailure{state.text="WAV: "+it.message}}}}
    }
    private fun decode(){
        if(running||selected.isEmpty()){state.text="Oprește captură și selectează audio real";return}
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
                        3,4->NativeFt8.decode(samples,k==4,shift){x,n->a.runOnUiThread{if(active)state.text="FT slot $x/$n"}}
                        5->TextRadioDecoders.cw(samples,hz,baud)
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
