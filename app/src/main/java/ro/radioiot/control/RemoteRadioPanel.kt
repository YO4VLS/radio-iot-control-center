package ro.radioiot.control

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.View
import android.widget.*
import java.net.Socket
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** Hamlib rigctld client. One explicit user command per socket. No implicit TX.
 * Audio can use a separate user-configured HTTP(S) receive stream. */
class RemoteRadioPanel(private val a:Activity,private val root:LinearLayout,private val fixedSlot:Int?=null){
    private val ui=PanelUi(a);private val pool=Executors.newSingleThreadExecutor()
    private val prefs=a.getSharedPreferences("radio_iot",0)
    @Volatile private var active=true
    private val title get()=if(slot==0)"Yaesu FT-857" else "Xiegu X6100"
    private fun mine()=SoundSession.now?.let{it.stream&&it.title==title}==true
    private var sock:Socket?=null
    private var slot=fixedSlot?:0
    private val watch get()=RigWatch.slots[slot]
    private val hands=android.os.Handler(android.os.Looper.getMainLooper())
    private var pending:(()->Unit)?=null
    private val action get()=a.packageName+".RIG_USB$slot"
    private var receiver:BroadcastReceiver?=null
    fun close(){active=false;hands.removeCallbacksAndMessages(null);RigWatch.slots.forEach{if(it===watch)it.release()};watch.changed=null;pending=null;receiver?.let{runCatching{a.unregisterReceiver(it)}};receiver=null;runCatching{sock?.close()};pool.shutdownNow();SoundSession.leave(this)}
    private fun cable()=SoundSession.play(a,SoundSession.Sound(SoundSession.CABLE,title,"Stații la distanță",true))
    fun permissionResult(code:Int){if(active&&code==7950+slot){if(RigVoice.allowed(a))cable() else Notice.makeText(a,"Fără permisiunea pentru microfon nu pot asculta placa de sunet a stației",Notice.LENGTH_LONG).show()}}
    private fun stopAudio(){if(mine()&&SoundSession.active)SoundSession.stop()}
    fun render(){
        ui.put(root,ui.text(if(fixedSlot==null)"Stații la distanță" else if(slot==0)"Yaesu FT-857" else "Xiegu X6100",24f,true))
        val selector=if(fixedSlot==null)ui.card(root,"Selectează stația") else ui.col()
        val radio=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Yaesu FT-857","Xiegu X6100"))}
        ui.put(selector,radio)
        val look=ui.card(root,"Starea stației")
        val change=ui.card(root,"Schimbă frecvența și modul")
        val air=ui.card(root,"Emisie (PTT)")
        val c=ui.card(root,"Control CAT prin Hamlib")
        val host=EditText(a).apply{hint="IP / hostname Tailscale sau LAN";setSingleLine()}
        val port=EditText(a).apply{hint="Port rigctld";inputType=2;setSingleLine()}
        val freq=EditText(a).apply{hint="Frecvență MHz";inputType=8194;setSingleLine()}
        val mode=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("USB","LSB","AM","FM","CW","CWR"))}
        val audioUrl=EditText(a).apply{hint="URL flux audio RX (opțional)";setSingleLine()}
        val status=ui.text("Neconectat");ui.put(c,status)
        fun save(){prefs.edit().putString("rigHost$slot",host.text.toString()).putString("rigPort$slot",port.text.toString()).putString("rigAudio$slot",audioUrl.text.toString()).apply()}
        fun load(){host.setText(prefs.getString("rigHost$slot",""));port.setText(prefs.getString("rigPort$slot","4532"));audioUrl.setText(prefs.getString("rigAudio$slot",""))}
        load();val showWatch=stateCard(look,change,air,host,port){save()}
        if(fixedSlot==null)radio.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:android.widget.AdapterView<*>?){}
            override fun onItemSelected(parent:android.widget.AdapterView<*>?,v:android.view.View?,p:Int,id:Long){if(p!=slot){save();stopAudio();watch.changed=null;slot=p;load();status.text="Neconectat";showWatch()}}
        }
        listOf(freq,mode).forEach{ui.put(c,it)}
        fun request(command:String, lines:Int=1, onResult:(List<String>)->Unit){
            val h=host.text.toString().trim();val p=port.text.toString().toIntOrNull()
            if(h.isBlank()){status.text="Scrie adresa stației: IP-ul sau numele calculatorului cu rigctld.";return}
            if(p==null||p !in 1..65535){status.text="Portul trebuie să fie un număr între 1 și 65535; de obicei 4532.";return}
            save();status.text="Interoghez rigctld…";val chosen=slot
            pool.execute{
                try{
                    val reply=Socket().use{s->
                        sock=s;s.connect(InetSocketAddress(h,p),3500);s.soTimeout=3500
                        s.getOutputStream().bufferedWriter().apply{write(command+"\n");flush()}
                        val r=s.getInputStream().bufferedReader()
                        val list=mutableListOf<String>()
                        repeat(lines){val line=r.readLine()?:error("Răspuns incomplet");list.add(line);if(line.startsWith("RPRT")&&line!="RPRT 0")error(line)}
                        list
                    }
                    a.runOnUiThread{if(active&&slot==chosen){status.text="CAT: "+reply.joinToString(" • ");onResult(reply)}}
                }catch(e:Exception){a.runOnUiThread{if(active&&slot==chosen)status.text="CAT: "+e.message}}
                finally{sock=null}
            }
        }
        ui.put(c,ui.button("Citește frecvența"){request("f"){it.firstOrNull()?.toLongOrNull()?.let{v->freq.setText(java.lang.String.format(java.util.Locale.US,"%.6f",v/1e6))}}})
        ui.put(c,ui.button("Citește modul"){request("m",2){val n=listOf("USB","LSB","AM","FM","CW","CWR").indexOf(it.first());if(n>=0)mode.setSelection(n)}})
        ui.put(c,ui.button("Aplică frecvența"){val mhz=freq.text.toString().replace(',','.').toDoubleOrNull();if(mhz==null||!mhz.isFinite()||mhz !in .03..1000.0){status.text="Frecvență invalidă"}else request("F "+(mhz*1e6).toLong()) {}})
        ui.put(c,ui.button("Aplică modul"){request("M "+mode.selectedItem.toString()+" 0") {}})
        ui.put(c,ui.button("Citește S-meter"){request("l STRENGTH") {}})
        ui.put(c,ui.button("Citește SWR (dacă rigctld suportă)"){request("l SWR"){}})
        ui.put(c,ui.text("Instalează rigctld pe calculatorul conectat prin CAT. Acces numai LAN/Tailscale; rigctld nu autentifică în mod implicit. Comenzile depind de model și firmware. Butoanele de aici nu pornesc emisia.",12f))
        val audio=ui.card(root,"Audio RX")
        ui.put(audio,audioUrl);val heard=ui.text("",14f,true);ui.put(audio,heard)
        fun show(){heard.text=if(mine())SoundSession.why.ifEmpty{SoundSession.stage.text} else "Oprit"}
        SoundSession.watch(this){if(active)show()};show()
        ui.put(audio,ui.button("Ascultă fluxul RX"){
            val u=audioUrl.text.toString().trim();if(!u.startsWith("http://")&&!u.startsWith("https://")){status.text="URL audio HTTP(S) necesar";return@button}
            save()
            SoundSession.play(a,SoundSession.Sound(u,title,"Stații la distanță",true))
        })
        ui.put(audio,ui.button("Ascultă prin cablul USB"){if(RigVoice.allowed(a))cable() else a.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO),7950+slot)}.apply{tag="rig:cable:$slot"})
        ui.put(audio,ui.button("Oprește audio"){stopAudio()})
        ui.put(audio,ui.text("Prin rețea, necesită un server audio separat; stația și rigctld nu furnizează automat sunet prin TCP.",12f))
        ui.put(audio,ui.text("Prin cablu, stația sau interfața ei trebuie să aibă placă de sunet USB. Android tratează placa drept microfon, de aceea cere permisiunea; sunetul nu este înregistrat. Oprește VOX pe stație: alte sunete ale telefonului pot ajunge în ea.",12f))
    }
    /** What the station reports, about twice a second. Returns the redraw for a changed slot. */
    private fun stateCard(card:LinearLayout,change:LinearLayout,air:LinearLayout,host:EditText,port:EditText,save:()->Unit):()->Unit{
        val hz=ui.text("",30f,true,raw=true).apply{tag="rig:hz:$slot"};val mode=ui.text("",16f,true).apply{tag="rig:mode:$slot"}
        val meter=ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal).apply{max=100};val signal=ui.text("",14f)
        val state=ui.text("",14f).apply{tag="rig:state:$slot"}
        listOf(hz,mode,meter,signal,state).forEach{ui.put(card,it)}
        ui.put(card,ui.text("Legătura cu stația",12f));val link=Spinner(a).apply{tag="rig:link:$slot"};ui.put(card,link);ui.put(card,host);ui.put(card,port)
        val baudText=ui.text("Viteza CAT, ca în meniul stației",12f);val baud=Spinner(a);val portText=ui.text("Portul serial al stației",12f);val which=Spinner(a).apply{adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Automat","Primul port","Al doilea port"))}
        listOf(baudText,baud,portText,which).forEach{ui.put(card,it)}
        var links=RigLink.of(slot);fun chosen()=links[link.selectedItemPosition.coerceIn(links.indices)]
        fun fit(){val k=chosen();val net=if(k.usb)View.GONE else View.VISIBLE;host.visibility=net;port.visibility=net
            val speed=if(k.usb&&k.bauds.size>1)View.VISIBLE else View.GONE;baudText.visibility=speed;baud.visibility=speed
            baud.adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,k.bauds);baud.setSelection(k.bauds.indexOf(prefs.getInt("rigBaud${k.name}",k.bauds[0])).coerceAtLeast(0))
            val two=if(k.lastPort)View.VISIBLE else View.GONE;portText.visibility=two;which.visibility=two}
        link.onItemSelectedListener=object:AdapterView.OnItemSelectedListener{override fun onNothingSelected(p:AdapterView<*>?){};override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long){prefs.edit().putString("rigLink$slot",chosen().name).apply();fit()}}
        fun start(){val k=chosen()
            if(!k.usb){val h=host.text.toString().trim();val n=port.text.toString().toIntOrNull()
                if(h.isBlank()){state.text="Scrie adresa stației: IP-ul sau numele calculatorului cu rigctld.";return}
                if(n==null||n !in 1..65535){state.text="Portul trebuie să fie un număr între 1 și 65535; de obicei 4532.";return}
                save();watch.start(k,RigWatch.net(h,n));return}
            val b=k.bauds[baud.selectedItemPosition.coerceIn(k.bauds.indices)];prefs.edit().putInt("rigBaud${k.name}",b).apply();val p=if(k.lastPort)which.selectedItemPosition else 0
            val m=a.getSystemService(UsbManager::class.java);val all=m.deviceList.values.filter{UsbBinaryPort.supported(it)}
            if(all.isEmpty()){state.text="Telefonul nu vede nicio stație pe USB. Folosește un adaptor OTG și pornește stația.";return}
            fun go(d:UsbDevice)=watch.start(k,RigWatch.usb(a,d,k,b,p))
            fun take(d:UsbDevice){if(m.hasPermission(d)){go(d);return};pending={if(m.hasPermission(d))go(d) else state.text="Accesul la USB nu a fost permis."}
                if(receiver==null){val r=object:BroadcastReceiver(){override fun onReceive(x:Context?,i:Intent?){if(i?.action!=action||!active)return;val f=pending;pending=null;f?.invoke()}};receiver=r
                    if(Build.VERSION.SDK_INT>=33)a.registerReceiver(r,IntentFilter(action),Context.RECEIVER_NOT_EXPORTED) else @Suppress("UnspecifiedRegisterReceiverFlag") a.registerReceiver(r,IntentFilter(action))}
                UsbAccess.request(a,m,d,7940+slot,action)}
            if(all.size==1)take(all[0]) else TrDialog(a).setTitle("Care este stația?").setItems(all.map{"${it.productName?:"USB"} (%04X:%04X)".format(it.vendorId,it.productId)}.toTypedArray()){_,i->if(active)take(all[i])}.show()}
        val go=ui.button("Urmărește starea",ButtonKind.PRIMARY){start()}.apply{tag="rig:start:$slot"};val stop=ui.button("Oprește urmărirea"){watch.stop()}.apply{tag="rig:stop:$slot"};ui.put(card,go);ui.put(card,stop)
        ui.put(card,ui.text("Aici aplicația numai întreabă stația. Nivelul este cel arătat de stație, nu o măsurătoare. Neverificat pe stații reale.",12f))
        val allow=TrCheck(a).apply{text="Permit schimbarea frecvenței și a modului, pentru această legătură";minHeight=ui.dp(48);tag="rig:allow:$slot"};ui.put(change,allow)
        val want=EditText(a).apply{hint="Frecvență MHz";inputType=8194;setSingleLine();tag="rig:want:$slot"};ui.put(change,want)
        val wantMode=Spinner(a).apply{tag="rig:wantmode:$slot"};ui.put(change,wantMode);var offered=emptyList<String>()
        val send=ui.button("Trimite la stație",ButtonKind.PRIMARY){val t=want.text.toString().trim().replace(',','.');val f=if(t.isEmpty())null else t.toDoubleOrNull()?.takeIf{it.isFinite()&&it>0&&it<100000}?.let{Math.round(it*1e6)};val m=offered.getOrNull(wantMode.selectedItemPosition-1)
            if(t.isNotEmpty()&&f==null)Notice.makeText(a,"Frecvență invalidă",Notice.LENGTH_LONG).show() else if(f==null&&m==null)Notice.makeText(a,"Scrie o frecvență sau alege un mod",Notice.LENGTH_LONG).show() else watch.set(f,m)}.apply{tag="rig:send:$slot"};ui.put(change,send)
        val steps=listOf(100L to "100 Hz",1000L to "1 kHz",5000L to "5 kHz",12500L to "12,5 kHz",25000L to "25 kHz");val step=Spinner(a).apply{adapter=ArrayAdapter(a,android.R.layout.simple_spinner_dropdown_item,steps.map{it.second});setSelection(1)}
        fun move(up:Boolean){val s=watch.now;val d=steps[step.selectedItemPosition.coerceIn(steps.indices)].first;val to=(s?.hz?:0)+if(up)d else -d;if(s==null||to>0)watch.set(to,null)}
        ui.put(change,ui.text("Pas",12f));ui.put(change,step);val moves=listOf(ui.button("− Pas"){move(false)}.apply{tag="rig:down:$slot"},ui.button("+ Pas"){move(true)}.apply{tag="rig:up:$slot"});ui.rows(change,moves,2)
        val answer=ui.text("",14f,true).apply{tag="rig:answer:$slot"};ui.put(change,answer)
        ui.put(change,ui.text("Stația primește comanda o singură dată, apoi aplicația îi recitește starea. Nimic nu se schimbă cât timp stația emite. Aplicația nu verifică dacă ai voie să emiți pe frecvența aleasă.",12f))
        val alarm=ui.text("",17f,true).apply{tag="rig:alarm:$slot";setTextColor(android.graphics.Color.rgb(255,90,90))};ui.put(air,alarm)
        val seen=ui.button("Am văzut că stația nu mai emite"){watch.dismiss()}.apply{tag="rig:dismiss:$slot"};ui.put(air,seen)
        val allowAir=TrCheck(a).apply{text="Permit emisia, pentru această legătură";minHeight=ui.dp(48);tag="rig:allowair:$slot"};ui.put(air,allowAir)
        val ptt=ui.button("Ține apăsat pentru emisie",ButtonKind.DANGER){}.apply{tag="rig:ptt:$slot";minHeight=ui.dp(84)};ui.put(air,ptt)
        // The button counts as held only while this window has the focus.
        val held=object:Runnable{override fun run(){if(!active||!ptt.isPressed||!ptt.isAttachedToWindow||!ptt.hasWindowFocus()){ptt.isPressed=false;watch.release();return};watch.hold();hands.postDelayed(this,200)}}
        @android.annotation.SuppressLint("ClickableViewAccessibility") val touch=View.OnTouchListener{v,e->when(e.actionMasked){
            android.view.MotionEvent.ACTION_DOWN->if(v.isEnabled){v.parent?.requestDisallowInterceptTouchEvent(true);v.isPressed=true;watch.press();hands.removeCallbacks(held);hands.post(held)}
            android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL->{v.isPressed=false;hands.removeCallbacks(held);watch.release()}};true}
        ptt.setOnTouchListener(touch)
        val airState=ui.text("",15f,true).apply{tag="rig:air:$slot"};ui.put(air,airState)
        ui.put(air,ui.text("Vocea vine din microfonul stației. Emisia ține cât apeși, cel mult 3 minute, și se oprește când pleci din pagină. Dacă legătura cade în timpul emisiei, aplicația nu mai poate opri stația: activează limita de timp (TOT) din meniul ei, dacă o are, și rămâi lângă ea. Neverificat pe stații reale.",12f))
        var drawing=false
        allowAir.setOnCheckedChangeListener{_,on->if(!drawing){if(!on)watch.allowAir(false) else {drawing=true;allowAir.isChecked=false;drawing=false
            TrDialog(a).setTitle("Permiți emisia?").setMessage("Butonul va pune stația pe emisie pe frecvența și cu puterea setate în ea. Verifică antena sau sarcina artificială, frecvența și dreptul tău de a emite acolo.").setNegativeButton("Renunță",null).setPositiveButton("Permit emisia"){_,_->if(active)watch.allowAir(true)}.show()}}}
        allow.setOnCheckedChangeListener{_,on->if(!drawing)watch.allow(on)}
        fun draw(){val w=watch;val s=w.now;drawing=true;allow.isEnabled=w.live;allow.isChecked=w.allowed;allowAir.isEnabled=w.live;allowAir.isChecked=w.airAllowed;drawing=false;ptt.isEnabled=w.airAllowed&&(s!=null||w.onAir)&&w.alarm.isEmpty();ptt.alpha=if(ptt.isEnabled)1f else .4f;airState.text=if(w.onAir)"EMISIE" else w.airText;alarm.text=w.alarm;val bad=if(w.alarm.isEmpty())View.GONE else View.VISIBLE;alarm.visibility=bad;seen.visibility=bad
            (listOf(want,wantMode,send,step)+moves).forEach{it.isEnabled=w.allowed&&s!=null;it.alpha=if(it.isEnabled)1f else .4f}
            if(w.modes!=offered){offered=w.modes;wantMode.adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,listOf("Modul rămâne neschimbat")+offered)};answer.text=w.answer;hz.text=s?.let{RigState.mhz(it.hz)}?:"—";mode.text=s?.let{it.mode+when(it.sending){true->" • EMISIE";false->" • recepție";else->""}}.orEmpty()
            meter.progress=s?.bar?:0;meter.visibility=if(s?.bar!=null)View.VISIBLE else View.GONE
            signal.text=when{s==null->"";s.swr!=null->"SWR %.1f".format(java.util.Locale.ROOT,s.swr);s.swrNeedle!=null->"SWR: acul la ${s.swrNeedle}% din scală";s.db!=null->"Semnal ${s.signal}";s.needle!=null->"Semnal: acul la ${s.needle}% din scală";else->"Stația nu raportează semnalul"}
            state.text=w.state;go.visibility=if(w.live)View.GONE else View.VISIBLE;stop.visibility=if(w.live)View.VISIBLE else View.GONE}
        fun bind(){links=RigLink.of(slot);link.adapter=TrAdapter(a,android.R.layout.simple_spinner_dropdown_item,links.map{it.title});link.setSelection(links.indexOfFirst{it.name==prefs.getString("rigLink$slot",null)}.coerceAtLeast(0));fit();watch.changed={if(active)draw()};draw()}
        bind();return ::bind
    }
}
